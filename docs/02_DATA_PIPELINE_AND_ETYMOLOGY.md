> **Legacy planning document** — superseded by [01_DATA_ENGINE_AND_ETL.md](01_DATA_ENGINE_AND_ETL.md). Kept for historical context only.

# 02 — Offline Data Pipeline & Deep Etymology Architecture

## Open Source Inputs

1. **Kaikki.org English Wiktionary JSONL (`kaikki.org-dictionary-English.jsonl.gz`)**
   - Definitions, POS, IPA, hyphenation (`syllable_text`), usage tags (`archaic`, `poetic`, `slang`), structured `etymology_templates` (`inh`, `bor`, `der`, `cog`, `doublet`, `affix`, `prefix`, `suffix`), and `Reconstruction:Proto-Indo-European/*` entries.
2. **CMU Pronouncing Dictionary (`cmudict.dict`)**
   - ~134,000 English words in ARPAbet with lexical stress (`0`, `1`, `2`).
3. **Open English WordNet (`oewn:2024` via Python `wn`)**
   - Synsets and ontological pointers: `SYN`, `ANT`, `HYPER`, `HYPO`, `MERO`, `HOLO`.
4. **Word Frequency (`wordfreq` Zipf scale)**
   - Ranks common words ahead of archaic/obscure terms in rhyme & synonym results.

## Pre-Computed Phonetic Keys *(legacy target — see `benchmarks/lexicon_queries.md` for measured desktop timings)*

For every pronunciation variant in `phonetics`, `build_lexicon.py` computes:
- `rhyme_key_primary`: Phonemes from the last primary-stressed (`1`) vowel to end (stress digits stripped). Exact textbook rhymes.
- `rhyme_key_tail`: Phonemes from the last primary (`1`) *or* secondary (`2`) stressed vowel to end (digits stripped). Essential for songwriting/rap—matches *melancholy* (`AA2 L IY0`) with *folly* (`AA1 L IY0`).
- `vowel_skeleton`: All vowel phonemes in order (full multisyllabic assonance).
- `tail_vowels`: Last 2 vowel phonemes (instant slant rhymes & near-rhymes).
- `consonant_tail` & `onset`: Powers consonance and alliteration filters.

## Deep Etymology Extensions

Beyond simple `child -> parent` chains, `schema.sql` encodes four PhD-level linguistic tables:
- **`pie_roots`**: Dedicated Proto-Indo-European root atlas (`*ḱḗr` "heart", `*bʰer-` "to bear/carry") with semantic core and sound-shift notes.
- **`morphemes` + `word_morphemes`**: Prefix/root/suffix Lego blocks parsed from Wiktionary `affix`/`prefix`/`suffix`/`confix` templates so users see `[melan- "black"] + [-choly "bile"]`.
- **`doublet_pairs`**: Explicit links between etymological doublets (*fragile* ↔ *frail*, *guard* ↔ *ward*, *shirt* ↔ *skirt*, *host* ↔ *guest*).
- **`etymology_nodes.era_label`**: Normalized historical era (`Modern`, `Middle English`, `Old English`, `Old French`, `Classical Latin`, `Ancient Greek`, `Proto-Germanic`, `PIE`) powering the concentric time rings on the Etymology Canvas.
