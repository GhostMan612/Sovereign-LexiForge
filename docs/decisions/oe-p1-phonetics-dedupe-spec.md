# OE-P1 — Phonetics dedupe + `UNIQUE(word_id, pron_variant)` + dead-letter counts

**Status: SPEC-ONLY — awaiting Glenn's decision OE-D5 (see §3). Do not build
until OE-D5 is decided.** This file is the build spec, so the work can start
the moment the decision lands. It settles nothing on Glenn's behalf.

Source: `osint-entity-gedcom-10pack-audit-2026-12-04.md` §8 (OE-P1, OE-T1 P1),
findings OE-M1 (Major) and OE-m1 (minor). Verified measurements below are
the audit's, re-checked by the coordinator at `20a91db`.

## 1. The problem

The shipped `phonetics` table violates the uniqueness its own
`(word_id, pron_variant)` key implies:

- `phonetics` totals **129,958 rows**; distinct `(word_id, pron_variant)`
  pairs number **115,941** — **14,017 duplicate rows** in **10,045 dup
  groups** (coordinator re-ran all three counts on the local slim copy,
  exact match).
- Cause: `etl/build_lexicon.py:552`
  (`lemma_to_ids.setdefault(lemma.lower(), []).append(word_id)`) appends
  without dedup, and `ingest_cmudict` inserts one phonetics row per list
  entry, so a word listed twice in the Kaikki lemma map gets its
  pronunciations written twice.
- `phonetics` has no `UNIQUE(word_id, pron_variant)` (`etl/schema.sql:32-44`).
- `senses` has the same shape of defect (excess duplicates; exact count in
  OE-M1) and no `UNIQUE(word_id, sense_order)`.
- Why it is masked today: `LexiconRepository.findRhymes` seeds with
  `LIMIT 1` and groups results by `lemma_lower` (`GROUP BY lemma_lower`),
  so duplicate rows do not surface as duplicate rhymes. But any `COUNT(*)`
  / per-pronunciation consumer, a future rhyme-count feature, or a second
  ingest pass on one connection reads the inflated table.
- Dead-letter half (OE-m1): `ingest_cmudict` drops lines with no matching
  lemma (50,423 of 135,166 CMUdict lines — expected, proper names Kaikki
  lacks) and 7 lines `parse_arpabet` rejects, with bare `continue`, no
  counter, no log. The 7 rejections are **correct behaviour, not a parser
  bug** (all seven are vowelless interjections — `fs`, `hm`/`hmm`/`hmmm`,
  `mm`, `sh`, `shh` — with no vowel there is no syllable count, no stress
  pattern, and no rhyme key to store). The finding is only that the drop
  is invisible: a future CMUdict refresh that silently drops real words
  would not be noticed.

Do **not** touch the rhyme derivation itself: the full recompute of all
129,958 phonetics rows against `parse_arpabet` found **0 mismatches on
all 7 fields**. OE-P5 (rhyme golden-fixture CI gate) guards the derivation
independently; this rebuild must keep OE-P5 green.

## 2. Build spec (for the builder, once OE-D5 lands)

**Scope:**

- `etl/build_lexicon.py:552` — dedupe the id list (append only if absent,
  or `dict.fromkeys` after `ingest_kaikki`).
- `etl/schema.sql` — schema v3: `UNIQUE(word_id, pron_variant)` on
  `phonetics`, `UNIQUE(word_id, sense_order)` on `senses`.
- `ingest_cmudict` — count + print skipped lines: no-lemma and
  parse-None, with the 7 known vowelless words as the first golden cases.

**Acceptance:**

- Rebuilt slim `phonetics` = **115,941 rows** (129,958 − 14,017); zero
  duplicate `(word_id, pron_variant)` groups; senses excess duplicates = 0.
- Skip counts printed on every build.
- `etl` tests green (run the `parse_arpabet` assertions plus a new dedupe
  test on a synthetic multi-entry Kaikki fixture); OE-P5's rhyme fixture
  still passes.
- All other per-table counts identical to the pre-PR build.

**Sequencing / dependencies:**

- Overlaps **KG-P13** (same schema-v3 change + dead-letter file) — **merge
  into KG-P13 or sequence immediately after it; do not build the same
  migration twice.** Check KG-P13's status at build time.
- Needs the **S7 migration-harness decision** for the schema bump
  (confirm at build time; it is a dependency, not a Glenn call in this spec).
- OE-P3 (variant-aware syllable counts) sequences after OE-P1; OE-P4
  (G2P) also sequences after OE-P1 and needs OE-D3 first.

## 3. The decision — OE-D5: rebuild / re-release the asset?

Rebuilding changes the released `lexicon_slim.db.gz` bytes and SHA — the
v0.2.0-alpha released asset would need a rebuild/re-release. That is
Glenn's call. Options:

| Option | What happens | Upside | Downside |
|---|---|---|---|
| **A. Rebuild + re-release now (recommended)** | Dedupe lands, the slim asset is rebuilt and re-released (patch release / asset refresh), SHA re-pinned wherever it is recorded | The shipped table stops violating its own uniqueness; `COUNT(*)` and per-pronunciation consumers read true counts; the fix is verifiable end-to-end | One re-release cycle for a single asset; downloaders re-fetch 138 MB |
| **B. Rebuild now, ship with the next release** | Dedupe lands in code + CI; the rebuilt asset ships on the next planned release, not as its own event | No out-of-cycle release; same code fix | The released asset stays inflated until the next release; the re-release still has to happen then |
| **C. Do not rebuild** | No dedupe; rely on the query-time `GROUP BY lemma_lower` masking that hides the duplicates today | Zero release churn | The defect stays in the shipped data; any new `COUNT(*)` / per-pronunciation consumer inherits it; a second ingest pass on one connection compounds it |

**Recommendation: Option A.** The defect is in shipped data, not just
code — the table violates the uniqueness its own key implies — and the
fix is small, deterministic, and fully verifiable (row counts before/after
are pinned in §2). Batching it (Option B) is the acceptable fallback if a
release is imminent anyway; Option C leaves a known-bad invariant in the
released asset for no benefit beyond avoiding one asset refresh.

**Flag in the PR body when built:** the rebuild changes the released
`lexicon_slim.db.gz` bytes/SHA — state the old and new SHA in the PR.
