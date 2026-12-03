# 01 — Data Engine & Offline ETL Reference

## Full Database Metrics (`etl/lexicon.db` — Local Build)

Built locally via `python etl/fetch_and_build_full.py` from Kaikki English Wiktionary (`534 MB` `.jsonl.gz`), CMU Pronouncing Dictionary (`cmudict.dict`), Open English WordNet (`oewn:2024`), and `wordfreq`. The full desktop `etl/lexicon.db` and `etl/lexicon.db.gz` are gitignored local build outputs (not committed or attached to GitHub Releases); see [desktop query evidence](benchmarks/lexicon_queries.md) for the recorded local snapshot:

| Table / Asset | Local Build Count | Purpose |
| :--- | ---: | :--- |
| `words` | **933,629** | Core lemmas, POS, IPA, syllable text/count, stress pattern, frequency rank, first era |
| `senses` | **1,219,495** | Ordered definitions, register tags (`archaic`, `poetic`, `slang`), usage examples |
| `phonetics` | **129,958** | ARPAbet + pre-computed `rhyme_key_primary`, `rhyme_key_tail`, `vowel_skeleton`, `tail_vowels`, `onset` |
| `ontology_edges` | **2,768,479** | `SYN`, `ANT`, `HYPER`, `HYPO`, `MERO`, `DERIVED` semantic links (OEWN + Wiktionary) |
| `etymology_nodes` | **557,462** | Historical ancestor & modern English nodes with `lang_code`, `era_label`, `gloss`, `word_id` |
| `etymology_edges` | **145,061** | Directed `child_id -> parent_id` edges (`inh`, `bor`, `der`, `cog`, `calque`) |
| `morphemes` | **91,891** | Prefix, root, and suffix Lego blocks (`word_morphemes` join table) |
| `doublet_pairs` | **19,033** | Etymological doublets sharing one ancient root (e.g., *fragile* ↔ *frail*, *guard* ↔ *ward*) |
| `pie_roots` | **0** *(2026-11-30 build)* | The English Kaikki dump contains no top-level `ine-pro` entries; `finalize_db()` now backfills `pie_roots` from glossed `ine-pro` `etymology_nodes` on rebuilds. The seed has 11 curated PIE lineages. |
| `lexicon_fts` | **933,629** | FTS5 virtual table (`porter unicode61`) for BM25 + frequency-ranked reverse-dictionary search |
| `word_morphemes` | **559,621** | Word-to-morpheme links |
| `db_meta` | **3** | Build timestamp, schema version, word count |

- **Uncompressed Full DB:** `777.1 MB` (`777,101,312` bytes, gitignored; gzipped release archive `lexicon.db.gz` is `322,615,004` bytes / `322.6 MB` decimal, SHA-256 `a8f56afd452e993c774aa375fce607c479a3293b8b458124d9755ecd88a7ec35`, attached to `v0.2.0-alpha`). Rebuilt with the 3-tier `syllable_text` waterfall (`106,872/107,393` = `99.5%` of phonetic words) and `pie_roots` backfill (`797` PIE roots): 933,629 words, 1,219,495 senses, 557,462 etymology nodes.
- **Query Evidence:** [Real desktop SQLite output](benchmarks/lexicon_queries.md) (one sequential pass, uncontrolled OS/cache state). Rhyme searches can take tens/hundreds of milliseconds or more; this does not establish Android/FastPathRouter latency.
- **Schema:** 12 relations (11 tables + 1 FTS5 virtual table), excluding SQLite/FTS implementation shadow tables.
- **Bundled Seed DB:** `android/app/src/main/assets/lexicon.db` (68 words / `196 KB`, including `vigilant`, built by `etl/build_seed_db.py`).
- **Published Release Downloads:** Settings supports both `LexiconTier.SLIM` (`lexicon_slim.db.gz`, 175,679 words, `137,961,983` bytes gzip, SHA-256 `dc84583e49f8e084e80bde3c9a791e3b8712c239f4b3ab1fc0d8bfd28fe12c83`, `600 MB` free-space precheck) and `LexiconTier.FULL` (`lexicon.db.gz`, 933,629 words, `322,615,004` bytes gzip, SHA-256 `a8f56afd452e993c774aa375fce607c479a3293b8b458124d9755ecd88a7ec35`, `1,200 MB` free-space precheck) from `v0.2.0-alpha`, both pinned in `LexiconDownloadManager`. `syllable_text` covers 106,872/107,393 (99.51%) of words with phonetics.
- **Ingestion limits:** Lemmas longer than 45 characters are skipped and senses are capped at eight per word. Etymology edges are only explicit parsed links; disconnected word/ancestor nodes explain why node counts exceed edges.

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

# Run the ETL regression checks
python -m pytest etl -q
```
