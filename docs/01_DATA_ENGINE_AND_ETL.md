# 01 — Data Engine & Offline ETL Reference

## Verified Full Database Metrics (`etl/lexicon.db`)

Built via `python etl/fetch_and_build_full.py` from Kaikki English Wiktionary (`534 MB` `.jsonl.gz`), CMU Pronouncing Dictionary (`cmudict.dict`), Open English WordNet (`oewn:2024`), and `wordfreq`:

| Table / Asset | Verified Count | Purpose |
| :--- | ---: | :--- |
| `words` | **933,629** | Core lemmas, POS, IPA, syllable text/count, stress pattern, frequency rank, first era |
| `senses` | **1,219,495** | Ordered definitions, register tags (`archaic`, `poetic`, `slang`), usage examples |
| `phonetics` | **129,958** | ARPAbet + pre-computed `rhyme_key_primary`, `rhyme_key_tail`, `vowel_skeleton`, `tail_vowels`, `onset` |
| `ontology_edges` | **2,768,479** | `SYN`, `ANT`, `HYPER`, `HYPO`, `MERO`, `DERIVED` semantic links (OEWN + Wiktionary) |
| `etymology_nodes` | **557,462** | Historical ancestor & modern English nodes with `lang_code`, `era_label`, `gloss`, `word_id` |
| `etymology_edges` | **145,061** | Directed `child_id -> parent_id` edges (`inh`, `bor`, `der`, `cog`, `calque`) |
| `morphemes` | **91,891** | Prefix, root, and suffix Lego blocks (`word_morphemes` join table) |
| `doublet_pairs` | **19,033** | Etymological doublets sharing one ancient root (e.g., *fragile* ↔ *frail*, *guard* ↔ *ward*) |
| `pie_roots` | Populated | Proto-Indo-European root atlas (`*ḱḗr`, etc.) linked to `etymology_nodes` |
| `lexicon_fts` | Indexed | FTS5 virtual table (`porter unicode61`) for reverse-dictionary definition search |

- **Uncompressed Size:** `763.4 MB` (`763,396,096` bytes)
- **Gzipped Size:** `315.6 MB` (`etl/lexicon.db.gz`)
- **Query Latency:** `~1 ms` on-device across probe words (`vigilant`, `melancholy`, `petrichor`, `cordial`, `nostalgia`)
- **Bundled Seed DB:** `android/app/src/main/assets/lexicon.db` (`196 KB`, built by `etl/build_seed_db.py`) for instant out-of-the-box clones and CI tests.

## Pre-Computed Phonetic Keys

`parse_arpabet()` in `etl/build_lexicon.py` extracts:
- `rhyme_key_primary`: Last primary-stressed (`1`) vowel through end of word (digits stripped).
- `rhyme_key_tail`: Last primary (`1`) or secondary (`2`) stressed vowel through end (digits stripped)—matches songwriting/rap rhymes like *melancholy* ↔ *folly*.
- `tail_vowels`: Last 2 vowel phonemes for instant slant rhymes and assonance.
- `consonant_tail` & `onset`: Powers consonance and alliteration filtering.

## Key Recursive Etymology Queries

- **Upward Lineage (`LexiconRepository.traceEtymology`)**: Recursive CTE walking `etymology_edges.child_id -> parent_id` up to depth 10 to reach Latin, Greek, Old English, and PIE roots.
- **Downward Cousin Bloom (`LexiconRepository.findRootCousins`)**: Recursive CTE walking `etymology_edges.parent_id -> child_id` from any ancestor node, returning modern English descendants (`word_id IS NOT NULL`)—verified on PIE `*ḱḗr` returning `heart` and `cordial`.

## ETL Commands

```bash
# Full build (downloads corpora, builds lexicon.db + .gz, runs 5-word probe)
python etl/fetch_and_build_full.py

# Verify existing DB only
python etl/fetch_and_build_full.py --verify-only

# Rebuild 196 KB seed DB
python etl/build_seed_db.py

# Sideload full DB onto connected Android device (avoids /sdcard scoped-storage denials)
python etl/push_lexicon.py --serial ZT4222BMWN --db etl/lexicon.db

# Run all 14 ETL pytest checks
python -m pytest etl -q
```
