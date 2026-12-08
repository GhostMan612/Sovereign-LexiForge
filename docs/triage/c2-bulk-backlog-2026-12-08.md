# W4 C2 bulk backlog — triage into buildable batches

**Date:** 8 Dec 2026 (Turn 2, T2-3). **Base:** main `06cd7b06` (re-verified live).
**Source:** W4 re-verification queue, Scope C2 (`REVERIFICATION-QUEUE.md`, evidence on main `b567d13`) + Turn-1 triage (`lexiforge-recon-2026-12-08/triage/TRIAGE.md`).
**What this is:** a triage doc only — no code. It groups the remaining C2 rows into batch PRs so they are filed as ~20 batch PRs, not ~340 one-line PRs.

## Method — what was sampled vs grouped

- **No C2 row was individually re-read.** All 342 remaining rows were grouped mechanically from the W4 table (row ID, status at `b567d13`, evidence first clause) plus the Turn-1 triage's named closes. Grouping key is the evidence file named in the W4 row, falling back to the W4 source track where the evidence names no file.
- **Sampled (re-checked this turn, not grouped blind):** the 11 named closes below (each verified against the merged PR's title, body, or file list); the Turn-1 triage's sampled highest-severity rows (LX-1, SE-m4, LA-m10, X-M4/MC-m17, `push_model.py`, SE-P2 doc) — those are Tier-1 items, not C2 rows, and are not counted here.
- **Severity** is derived from the row ID the way the W4 table uses it: `-M<n>` / bare uppercase code = major, `-m<n>` / bare lowercase code = minor, `-R/-C/-D<n>` = process (recommendation / correction / decision). It is the audit's severity, not a fresh judgement.
- **Case matters.** `GX-M1` ≠ `GX-m1`, `PF-M1` ≠ `PF-m1`, `K2` ≠ `k2`, `MC-M1` ≠ `MC-m1` — the W4 table carries both cases as distinct rows (cf. `SW-J1` vs `SW-j1` in Scope C1). Every close below was matched case-sensitively.

## Count reconciliation — the triage's `~200+` does not reproduce

| Step | Count |
|---|---|
| C2 rows in the W4 table (§4) | 393 |
| ALREADY-FIXED at `b567d13` (W4 table's own status column names the fixing PR) | 40 |
| STILL-OPEN at `b567d13` (345 open + 8 CHANGED) | 353 |
| Closed by name since `b567d13` (verified below) | 11 |
| **Remaining open** | **342** |
| of which major / minor / process | 128 / 209 / 5 |

The Turn-1 triage estimated "~200+ minors" remaining. That estimate does not reproduce from the W4 table + named closes, because ~30 of the ~40 IDs the triage listed as "closed by name since" were **already** in the 40 fixed at `b567d13` — the W4 table's own status column already credits them to a merged PR (e.g. `GX-M1/GX-M4/GX-m2/GX-m3/GX-m5` → #89, `PF-M1/PF-M2/PF-m5` → #37, `KG-M5/KG-m1/KG-m2/DP-M1/DP-M2` → #85, `MC-M1/MC-M3/MC-M9` → #36, `LA-M1` → #67, `LA-M2/LA-M3` → #95, `SE-m5/SE-m8` → #72, `M20` → #93, `SQ-M2` → #78, `k2` → #84, audio `m15/m17/m18/m29/m31/m34/m35/m36/m37/m38/m43` → #23). Subtracting those again double-counts them. The mechanical count is **342 remaining (209 minor)**; the `~200` figure is superseded by this table. Nothing was re-read to reach 342 — it is arithmetic on the W4 table plus the 11 verified closes.

## Named closes since `b567d13` (11, verified this turn)

| Row | Closed by | How verified |
|---|---|---|
| K1 | #79 | Substance: #79's title names GD-P1/GD-P2 and the W4 K1 evidence itself cites #79's page-size linker flags + 16 KB gate script as the fix |
| K6 | #78 | Title-named (`SQ-P1 + K6 + TQ-P1`) |
| PF-M12, PF-m10, PF-m11, PF-m12 | #94 | Title-named |
| LC-M8 | #122 | Title names `versionName 0.2.0-alpha` (triage line 30 agrees; triage line 15's "#99" attribution is wrong — #99 is LC-P9/pyphen) |
| MC-M2, MC-m3 | #87 | Title-named (`MC-M2, MC-m3`) |
| MC-m16 | #103 | PR body names it ("the MC-m16 timeout half is the same helper applied at the same call sites"); files touched match the W4 evidence files exactly |
| MC-m17 | #92 | Turn-1 triage live-verified on `efb3940d` (`OpenAiCompatibleLlmProvider.kt:108` returns `NetResult.HttpError`) |

**Not subtracted (and why):** `LC-M2` stays open — triage calls it "partial #88/#96" but neither PR title names LC-M2, so the row itself is not closed; it sits in C2-B16. `MB-M4` is not a C2 row at all (no such ID in §4); #105 is MB-P1, a §5 plan. `PF-M15` was already fixed at `b567d13` (W4 credits #85), so #94's naming of it adds nothing. `K2` stays open — #84 names lowercase `k2` (a different row, already fixed at `b567d13`); uppercase `K2` (CI never builds a minified release) is untouched by #84.

## Batches

22 buildable batches + 1 gated list. Batch size is capped at 20 rows; the five file-first batches (B01–B05) follow the triage's file axis, the long tail is chunked by W4 source track because per-file splitting below ~3 rows would recreate the one-line-PR problem this triage exists to avoid. Each batch = one PR, except B01 (notes edit, no PR) and B05 (Glenn browser apply, no VM PR) — so the backlog files as **20 PRs** (B02–B04, B06–B22).

### Batch size estimates

| Batch | Rows | Est. PRs | Est. size |
|---|---|---|---|
| C2-B01 | 16 | 0 (notes edit) | — |
| C2-B02 | 14 | 1 | S (≤5 files) |
| C2-B03 | 20 | 1 | M (one area) |
| C2-B04 | 13 | 1 | S (≤5 files) |
| C2-B05 | 31 | 0 (browser apply) | — |
| C2-B06 | 11 | 1 | S (≤5 files) |
| C2-B00 | 4 | 0 (listed, not work) | — |
| C2-B07 | 20 | 1 | M (one area) |
| C2-B08 | 20 | 1 | M (one area) |
| C2-B09 | 11 | 1 | S (≤5 files) |
| C2-B10 | 20 | 1 | M (one area) |
| C2-B11 | 7 | 1 | S (≤5 files) |
| C2-B12 | 20 | 1 | M (one area) |
| C2-B13 | 4 | 1 | S (≤5 files) |
| C2-B14 | 20 | 1 | M (one area) |
| C2-B15 | 16 | 1 | M (one area) |
| C2-B16 | 20 | 1 | M (one area) |
| C2-B17 | 3 | 1 | S (≤5 files) |
| C2-B18 | 15 | 1 | M (one area) |
| C2-B19 | 20 | 1 | M (one area) |
| C2-B20 | 9 | 1 | S (≤5 files) |
| C2-B21 | 11 | 1 | S (≤5 files) |
| C2-B22 | 17 | 1 | M (one area) |
| **Total buildable** | **338** | **20** | |

### C2-B01 — Handbook / notes corrections (no repo code)

- **Files:** *-master-handbook-notes.md (Drive-side notes, not repo files)
- **Severity:** major 3, minor 13
- **Fix shape:** Correct the handbook notes text (SHA, rule, decoder row, threshold) in the notes file; no repo change. Where a row cites a repo consequence, file it with the repo batch instead.
- **Note:** Handbook notes live outside the repo; these rows close by a notes edit, not a PR. Count verified mechanically from evidence text.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| k21 | minor | Kotlin/Room pins behind handbook examples — Track evidence at e3191d8: Kotlin `2.0.21` (`android/build.gradle.… |
| GX-M10 | major | GX-M10 Pack 6 production gaps carried forward: teardown snippet still incomplete; IBL loading code STILL never… |
| GX-M9 | major | GX-M9 Decoder regression: 10-pack 15-row decoder drops the single most important Filament survival rule — Trac… |
| GX-m12 | minor | GX-m12 Gap 1 (no bitmap/EXIF content) STILL OPEN; Gap 5 (no Canvas hit-testing/gesture topic) STILL OPEN, narr… |
| GX-m14 | minor | GX-m14 Lottie loses its gallery panel and its prompt in the 10-pack capstone — Track evidence at e3191d8: Hand… |
| GX-m4 | minor | GX-m4 Pack 4 version pin stale (`metrics-performance:1.0.0-beta01`; stable `1.0.0` released 8 Oct 2025) — Trac… |
| GX-m9 | minor | GX-m9 Pack 7 printed shared-element code has a real bug (`itemId` undefined in `ItemGrid` branch) — Track evid… |
| PF-m4 | minor | No JankStats / FrameMetrics — Track evidence at e3191d8: Zero hits (verified). Handbook gap stands (no handboo… |
| PF-m8 | minor | Threshold spread (15% / 20% / 20–25%) unreconciled — Track evidence at e3191d8: Process note; no ratchet lande… |
| GC-M4 | major | Pack 8 §1 lifecycle one-liner violates Rule 11 — Track evidence at e3191d8: Handbook text unchanged (notes fil… |
| GC-m10 | minor | Zero `.gitattributes` — Track evidence at e3191d8: `find . -name .gitattributes` (excl. `.git/`) returns nothi… |
| GC-m2 | minor | Handbook checkout SHA vs audit #4 live-resolved SHA disagree — Track evidence at e3191d8: Handbook notes §5.1 … |
| GC-m5 | minor | Book omits draft PRs, MERGEABLE/CLEAN, verify step — Track evidence at e3191d8: Handbook notes unchanged; omis… |
| GC-m8 | minor | Merge queues title-only in the pack — Track evidence at e3191d8: Handbook notes unchanged; no merge-queue conf… |
| OV-m1 | minor | v1.1 veto one-directional (handbook-correction grade) — Track evidence at e3191d8: Book-side; notes unchanged … |
| MM-m4 | minor | [Handbook-side] 22-row decoder is not a superset of either source decoder: 11 of 15 rows dropped from — Track … |

### C2-B02 — build_lexicon.py — ETL build hardening

- **Files:** etl/build_lexicon.py
- **Severity:** major 4, minor 10
- **Fix shape:** Same-file ETL fixes: PRAGMA/ANALYZE/optimize, journal/sync posture, executemany, idempotency (upsert/NFC), dead-letter; assert in test_pipeline.py.
- **Note:** PF-m12 (PRAGMA optimize) is the T1-9 twin — build once, close both.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| m28 | minor | two f-string SQL sites; implicit transactions — Track evidence at e3191d8: `etl/build_lexicon.py:769` still `c… |
| PF-M16 | major | ETL zero profiling; per-row executes — Track evidence at e3191d8: Zero `cProfile` / `py-spy` / `tracemalloc` i… |
| PF-m13 | minor | FTS5 duplication cost unmeasured — Track evidence at e3191d8: `lexicon_fts` still built at `etl/build_lexicon.… |
| DP-M3 | major | no rebuild determinism — Track evidence at e3191d8: `build_lexicon.py:820` stamps `db_meta.built_at` with `dat… |
| OE-M4 | major | shipped lexicon provenance unrecorded — Track evidence at e3191d8: `build_lexicon.py:820–822` still writes exa… |
| DP-m1 | minor | `db_meta` write ordering / provenance fragile — Track evidence at e3191d8: `build_lexicon.py:819–822` `word_co… |
| DP-m2 | minor | `schema_version` three duplicated literals — Track evidence at e3191d8: `'2'` in `build_lexicon.py:821`; `EXPE… |
| DP-m3 | minor | syllable-coverage target printed, never gated — Track evidence at e3191d8: `build_lexicon.py:469` docstring ta… |
| DP-m4 | minor | unbounded in-memory accumulators, no memory profile — Track evidence at e3191d8: `build_lexicon.py:497` `lemma… |
| OE-m1 | minor | vowelless/unmatched CMU lines dropped silently — Track evidence at e3191d8: `build_lexicon.py:655` (`if not wo… |
| OE-m2 | minor | syllable/stress from variant 0 only — Track evidence at e3191d8: `build_lexicon.py:677` (`if variant == 0: UPD… |
| OE-m4 | minor | no G2P / OOV fallback, 38.9% phonetics-less — Track evidence at e3191d8: `ingest_cmudict` (`build_lexicon.py:6… |
| OE-m7 | minor | query-time `LOWER()` ASCII-only vs Python Unicode fold — Track evidence at e3191d8: `findRootCousins` still co… |
| LC-M5 | major | Dataset provenance never reaches the artifact; two of three inputs unpinned — Track evidence at e3191d8: `etl/… |

### C2-B03 — LexiconRepository.kt — lexicon read-path hardening

- **Files:** android/app/src/main/java/com/sovereign/lexiforge/data/lexicon/LexiconRepository.kt
- **Severity:** major 6, minor 13, process 1
- **Fix shape:** Same-file Kotlin fixes: query rewrites (UNION ALL doublet, wordOfTheDay index), cache_size, cycle-guard/LIMIT follow-ups, atomic-install follow-ups.
- **Note:** KG-M1 cycle-guard half was closed by #85 (KG-P1); only the listed rows remain.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| K7 | major | lexicon has no reactive observation; tier swap leaves stale UI; `invalidate()` dead — Track evidence at e3191d… |
| M11 | major | schema versioning `db_meta`-only; bundled asset unvalidated — Narrowed by #59 (subset fingerprint) + #60 (quar… |
| X-m12 | minor | GGUF/lexicon in `filesDir`, not `getExternalFilesDir` — Track evidence at e3191d8: Zero `getExternalFilesDir` … |
| X-m13 | minor | bundled-asset first-run copy uses plain `renameTo` without fsync — Track evidence at e3191d8: `K/data/lexicon/… |
| k3 | minor | zero `@JvmInline` value classes; raw `Long` IDs — Track evidence at e3191d8: Zero `value class`/`@JvmInline` h… |
| m5 | minor | `LexiconRepository.invalidate()` dead — Track evidence at e3191d8: `K/data/lexicon/LexiconRepository.kt:265` d… |
| QA-M18 | major | no flaky-test quarantine process — Track evidence at e3191d8: Zero `quarantine`/`flaky`/`flake` process hits; … |
| QA-M5 | major | `invalidate()` has no reactive test/mechanism — Track evidence at e3191d8: `LexiconRepository.kt` still contai… |
| TQ-m10 | minor | FTS5 operator-injection invariant claimed in comment, no test — Track evidence at e3191d8: `LexiconRepository.… |
| MC-M6 | major | `find_rhymes` discards the PERFECT/TAIL/SLANT tier — Track evidence at e3191d8: Registry still `lexicon.findRh… |
| MC-M8 | major | RAG is FTS5-only; no `reverse_search` limit/cursor; caps inconsistent — Track evidence at e3191d8: sqlite-vec … |
| MC-m13 | minor | Stale-temp sweeping incomplete — Track evidence at e3191d8: `lexicon.db.tmp` referenced only at install time (… |
| PF-m15 | minor | Reverse-search fan-out bounded in practice — Track evidence at e3191d8: `reverseSearch` still `LexiconReposito… |
| PF-m9 | minor | Doublet `word_id_b` OR-branch scan — Track evidence at e3191d8: `LexiconRepository.kt:698-699`: `WHERE d.word_… |
| PB-R1 | process | SQ-M1 CHANGED, lexicon path only — Track evidence at e3191d8: `LexiconRepository.kt`: `findRootCousins` at `:8… |
| DP-m7 | minor | degraded-mode validation silently drops the FTS-population gate — Track evidence at e3191d8: `LexiconRepositor… |
| DP-m8 | minor | `reverseSearchLike` LIKE fallback is an unbounded senses scan — Track evidence at e3191d8: `LexiconRepository.… |
| H-SQ | minor | 1 — `findRootCousins` SEARCH not SCAN — Track evidence at e3191d8: Query text at `LexiconRepository.kt:888–923… |
| OE-m3 | minor | exact lookup normalization-form-sensitive — Track evidence at e3191d8: `lookupDossier` at `LexiconRepository.k… |
| LC-m11 | minor | Bundled seed `lexicon.db` has no hash/version sidecar — Track evidence at e3191d8: `.gitignore:21` exception s… |

### C2-B04 — schema.sql (+ Room/SQL follow-ups) — schema shape

- **Files:** etl/schema.sql, android/.../data/studio/StudioDatabase.kt
- **Severity:** major 3, minor 10
- **Fix shape:** Schema-only changes: STRICT / WITHOUT ROWID on junction tables, redundant-index removal, FTS5 content-shape decision note, user_version / db_meta keys.
- **Note:** SQ-m8/m9 are SQ-P7/D1-gated (Triage T2-3 note); do not build before that call.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| m19 | minor | FTS5 duplicates text, no sync triggers — Track evidence at e3191d8: `etl/schema.sql:106` still content-storing… |
| m23 | minor | no STRICT tables — Track evidence at e3191d8: Zero `STRICT` hits in `etl/schema.sql` (grep count 0). Wave-2 Sp… |
| TQ-m11 | minor | Pack 7 `expected_ids` must be lemma-keyed, not integer word_id — Track evidence at e3191d8: `etl/schema.sql:9`… |
| KG-M3 | major | vector sizing / no vec decision — Track evidence at e3191d8: Zero `vec0`/`load_extension`/`distance_metric`/`s… |
| KG-M4 | major | Prompt 2 not copy-ready (6 adaptations) — Track evidence at e3191d8: All six gaps intact: (1) FTS5 still conte… |
| KG-M6 | major | no SHA-256 manifest; no `user_version` — Track evidence at e3191d8: Zero `user_version` hits in `etl/*.py` + `… |
| KG-m6 | minor | FTS5 content-storing, not external-content — Track evidence at e3191d8: `schema.sql:106–110` unchanged (conten… |
| SQ-m2 | minor | `idx_etym_child` redundant with PK autoindex — Track evidence at e3191d8: `idx_etym_child(child_id)` still cre… |
| SQ-m8 | minor | no STRICT on any ETL table — Track evidence at e3191d8: Zero `STRICT` hits in `etl/schema.sql` and `etl/*.py` … |
| SQ-m9 | minor | WITHOUT ROWID not applied to four junction tables — Track evidence at e3191d8: Zero `WITHOUT ROWID` hits (same… |
| OE-m10 | minor | row-level source attribution only for ontology edges — Track evidence at e3191d8: `etl/schema.sql` untouched (… |
| TQ-m4 | minor | S1's JVM-`inMemoryDatabaseBuilder` premise unverified (no spike) — #78 spike ran at Room 2.6.1: FAIL recorded … |
| PF-m16 | minor | K6 migration leg unmeasured — Track evidence at e3191d8: No timing leg added; no migration files among #54's 3… |

### C2-B05 — ci.yml — CI/workflow hygiene (Glenn browser apply, NOT a VM PR)

- **Files:** .github/workflows/ci.yml
- **Severity:** major 21, minor 10
- **Fix shape:** Workflow edits (triggers, concurrency, paths filters, SHA pins, job additions, coverage ratchet, secret scan, failure artifacts) — applied by Glenn in the browser or with a workflow-scoped token; the VM token 403s on these paths.
- **Note:** Folds into the M18 / GC-P1 / S11 workflow apply (Triage T3-1). Do NOT open as a VM code PR; keep as the checklist for that apply.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| K2 | major | CI never builds a minified release; R8 unexercised — Track evidence at e3191d8: `.github/workflows/ci.yml` sti… |
| M18 | major | CI runs only unit tests — Track evidence at e3191d8: `.github/workflows/ci.yml` still 2 jobs only (`etl-tests`… |
| k9 | minor | no version catalog; versions hardcoded in 4 places — Track evidence at e3191d8: No `gradle/libs.versions.toml`… |
| G2 | major | 2 Filament would add a second native `.so` surface with no 16 KB proof path — Track evidence at e3191d8: Premi… |
| G3 | major | 1 No `concurrency` block — Track evidence at e3191d8: `.github/workflows/ci.yml` read in full (42 lines): no `… |
| GD-M2 | major | GD-M2 K2 re-check: CI still never builds a minified release; book's 16 KB gate script broken as written — Trac… |
| GD-M5 | major | GD-M5 No signing config, no Upload Key, no keystore, no `release.yml` — Track evidence at e3191d8: Zero `signi… |
| GD-M6 | major | GD-M6 Workflow shape: no concurrency, no paths filter, every action tag-pinned — Track evidence at e3191d8: `c… |
| GX-M3 | major | GX-M3 Debug-vs-Release rule cannot be met (CI never builds minified release; no `benchmark` build type; no `<p… |
| g3 | minor | 1 No artifact upload; next artifact defaults to 90-day retention — Track evidence at e3191d8: `ci.yml` — zero … |
| QA-M11 | major | no release-variant gate in CI — Track evidence at e3191d8: `.github/workflows/ci.yml` still 42 lines, 2 jobs (… |
| QA-M17 | major | no pre-tag device-smoke step — Track evidence at e3191d8: No `release.yml`, no tag-triggered workflow; `versio… |
| TQ-M16 | major | quality CI carries none of Pack 9's deterministic gates, preserves no failure artifacts — Track evidence at e3… |
| TQ-M4 | major | QA-M11 re-verified: no release-variant gate — Track evidence at e3191d8: `ci.yml` re-read in full: 42 lines, 2… |
| TQ-m6 | minor | CI: no concurrency block, no failure artifacts, no paths filter — Track evidence at e3191d8: `ci.yml` (full re… |
| PF-M7 | major | No CI perf gate — Track evidence at e3191d8: `.github/workflows/ci.yml` still exactly 2 jobs (`etl-tests` `:13… |
| SQ-m11 | minor | CI has no database gate of any kind — Track evidence at e3191d8: `.github/workflows/ci.yml` still 2 jobs (`etl… |
| GC-M1 | major | All 6 `uses:` tag-pinned, zero SHAs — Track evidence at e3191d8: `.github/workflows/ci.yml:16` `actions/checko… |
| GC-M2 | major | No `release.yml`; release fully manual, no signing — Track evidence at e3191d8: `.github/workflows/` contains … |
| GC-M5 | major | `main` unprotected; zero rulesets, zero CODEOWNERS — Track evidence at e3191d8: Protection GET → 404 "Branch n… |
| GC-M7 | major | ci.yml trigger gap: `pull_request: branches: [main]` — Track evidence at e3191d8: `.github/workflows/ci.yml:6–… |
| GC-M8 | major | Still no `concurrency` block — Track evidence at e3191d8: Zero `concurrency:` hits in `ci.yml:1–42` (full-file… |
| GC-M9 | major | Still no `paths:` filters — Track evidence at e3191d8: `ci.yml:3–7`, `push`/`pull_request` on `[main]` carry n… |
| PB-M2 | major | API 36 gate live; 35→36 is a toolchain cascade — Track evidence at e3191d8: `compileSdk = 35` (`:11`), `target… |
| PB-M3 | major | K2 STILL OPEN: CI never builds a release — Track evidence at e3191d8: `ci.yml` unchanged (42 lines, 2 jobs); o… |
| GC-m1 | minor | setup-gradle SHA still unresolved — Track evidence at e3191d8: Not re-resolved live per standing instruction (… |
| GC-m11 | minor | No leak-scan gate: CI or hook — Track evidence at e3191d8: No `.githooks/` directory; no pre-commit config; no… |
| GC-m3 | minor | No minified release, no `mapping.txt` archive — Track evidence at e3191d8: `ci.yml:41–42` still only `./gradle… |
| GC-m9 | minor | No `set -euo pipefail` in ci.yml; no `tee`/`set-output` trap — Track evidence at e3191d8: Zero `set -euo`, `se… |
| DP-m10 | minor | 16 KB CMake flag does not cover prebuilt bundled-SQLite `.so` — Track evidence at e3191d8: `build.gradle.kts` … |
| DP-m6 | minor | `report()` weak golden check; CI never builds a real lexicon — Track evidence at e3191d8: `fetch_and_build_ful… |

### C2-B06 — docs/ — in-repo doc corrections

- **Files:** docs/05_DEVICE_QA_AND_RUNBOOK.md, docs/*.md (see rows)
- **Severity:** major 9, minor 2
- **Fix shape:** Doc-only corrections: runbook gaps, README/CONTRIBUTING/CHANGELOG staleness, license-file notes. One docs PR.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| X-M5 | major | GGUF native heap vs 4 GB LMK rule: no RSS figure, no release path — Track evidence at e3191d8: No RSS/`meminfo… |
| X-M7 | major | no cold-start measurement; no <500 ms gate; first-run structurally over target — Track evidence at e3191d8: Ze… |
| X-M9 | major | no `am kill` process-death test; no run recorded — Track evidence at e3191d8: Zero `am kill` hits in `android/… |
| QA-M13 | major | no ADB smoke gate as script/CI step — Track evidence at e3191d8: Zero `connectedCheck`/`emulator`/`adb` in any… |
| TQ-M15 | major | no coverage measurement (severity raised from qa-m11) — Track evidence at e3191d8: Zero `jacoco`/`kover`/`cove… |
| TQ-M6 | major | QA-M13 re-verified: no ADB smoke gate / device E2E leg — Track evidence at e3191d8: Zero `androidTest/` dirs; … |
| PF-M3 | major | No Baseline Profile / Macrobenchmark — Track evidence at e3191d8: No `baseline-prof.txt`, no `benchmark/` modu… |
| GC-m6 | minor | No documented undo path or loop procedure in repo — Track evidence at e3191d8: Zero `revert`/`force-with-lease… |
| OE-M1 | major | 14,017 exact-duplicate rows in shipped `phonetics` — Track evidence at e3191d8: **Counts re-run read-only on `… |
| LC-M2 | major | No license governance: no NOTICE, no THIRD_PARTY file, zero SPDX headers, no AboutLibraries, no CI lic — Track… |
| LC-m5 | minor | Root MIT is fine; its communication is not — Track evidence at e3191d8: `README.md:10` / `CHANGELOG.md:51` one… |

### C2-B00 — Decision-gated / process rows — NOT buildable batches (listed, not work)

- **Files:** —
- **Severity:** process 4
- **Fix shape:** No code. Each row needs Glenn's call (or is a process note); this entry exists only so these rows are not silently dropped.
- **Note:** Kept out of the buildable count.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| PB-R2 | process | PR #45 closes no filed graphics minor — Track evidence at e3191d8: Historical statement about the `20a91db` de… |
| PB-R4 | process | Everything else in the delta: no finding changes — Track evidence at e3191d8: PR #54 file-by-file, in-slice it… |
| OV-C1 | process | bundled SQLite is 3.50.1, not 3.46.0 — Track evidence at e3191d8: `build.gradle.kts:88` still `sqlite-bundled:… |
| OV-C2 | process | `269d193...20a91db` compare is 31 files, not 30 — Track evidence at e3191d8: Historical correction; unaffected… |

### C2-B07 — a-kotlin — chunk 1 (20 rows)

- **Files:** LexiForgeApp.kt, OpenAiCompatibleLlmProvider.kt, MainActivity.kt, EtymologyViewModel.kt, AiSettings.kt, LexiconDownloadManager.kt
- **Severity:** major 12, minor 8
- **Fix shape:** Kotlin app hardening per row title: strings.xml extraction, splash/Coil, import path (SAF), leak/thermal listeners, Outbox/durable queue, ViewModel/state follow-ups. Split by file at build time; one PR per chunk.
- **Note:** Source track a-kotlin; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| K3 | major | lexicon download runs in a composition scope, no resume — Narrowed by #54 (app-scoped downloads) + #62 (Cancel… |
| K4 | major | no `SavedStateHandle` anywhere; process-death net unimplemented — Track evidence at e3191d8: Zero `SavedStateH… |
| K5 | major | sealed `UiState` gap (flat data classes + booleans) — Track evidence at e3191d8: All four VMs still flat: `K/a… |
| M15 | major | zero Compose UI tests — Track evidence at e3191d8: `android/app/src/` still contains only `main` and `test` (n… |
| M21 | major | 100+ hardcoded `Text` literals — Track evidence at e3191d8: `android/app/src/main/res/values/strings.xml` stil… |
| M23 | major | default AI is a deliberate stub — Track evidence at e3191d8: `K/ai/AiSettings.kt:8` defaults `engineMode` to `… |
| X-M1 | major | uninstall/device-switch silently destroys all user data; no export/backup — Track evidence at e3191d8: `androi… |
| X-M2 | major | no `onTrimMemory`/`onLowMemory`; GGUF engine never released on backgrounding — Track evidence at e3191d8: Zero… |
| X-M3 | major | no shared OkHttpClient; cloud client rebuilt on every Apply — Track evidence at e3191d8: Three independent `Ok… |
| X-M4 | major | no `NetResult`/`safeApiCall`; network errors untyped — Track evidence at e3191d8: Zero `NetResult`/`safeApiCal… |
| X-M6 | major | StrictMode entirely absent in debug — Track evidence at e3191d8: Zero `StrictMode` hits in `*.kt`/`*.kts`/`*.m… |
| X-M8 | major | no jank/frame measurement at all — Track evidence at e3191d8: Zero `dumpsys gfxinfo`/`framestats`/`JankStats`/… |
| X-m1 | minor | no Authenticator / 401 path — Track evidence at e3191d8: Zero `Authenticator`/`401`/`Unauthorized` hits in mai… |
| X-m10 | minor | Root Map selection/blooms + map viewports un-restorable — Track evidence at e3191d8: `selectedNode`/`bloomedCo… |
| X-m11 | minor | no import path for user-supplied files — Track evidence at e3191d8: Zero `OpenDocument`/`takePersistableUriPer… |
| X-m14 | minor | legacy API-key migration does up to three sync `commit()`s inside `load()` on Main — Track evidence at e3191d8… |
| X-m15 | minor | forward constraint on K3/P3 fix (`dataSync` FGS quota) — Track evidence at e3191d8: Planning-level, not a defe… |
| X-m16 | minor | new Main-thread I/O sites since audit #3 — Track evidence at e3191d8: `K/ai/PersonaMemoryStore.kt:24-35` `init… |
| X-m17 | minor | splash/loading art decodes full-size on Main; no Coil, no downsample — Track evidence at e3191d8: Zero `coil`/… |
| X-m18 | minor | no LeakCanary, no thermal listener — Track evidence at e3191d8: Zero `leakcanary`/`LeakCanary` hits; zero `add… |

### C2-B08 — a-kotlin — chunk 2 (20 rows)

- **Files:** LexiForgeApp.kt, MainActivity.kt, OpenAiCompatibleLlmProvider.kt, build.gradle.kt, EtymologyViewModelTest.kt, LexiconDownloadManager.kt
- **Severity:** minor 20
- **Fix shape:** Kotlin app hardening per row title: strings.xml extraction, splash/Coil, import path (SAF), leak/thermal listeners, Outbox/durable queue, ViewModel/state follow-ups. Split by file at build time; one PR per chunk.
- **Note:** Source track a-kotlin; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| X-m19 | minor | `MainDispatcherRule` absent; four hand-rolled copies, one diverging — Track evidence at e3191d8: Zero `MainDis… |
| X-m2 | minor | no connectivity observation — Track evidence at e3191d8: Zero `ConnectivityManager`/`NetworkCallback`/`NET_CAP… |
| X-m3 | minor | no Idempotency-Key on retrying POST — Track evidence at e3191d8: Zero `Idempotency` hits in main. `POST /chat/… |
| X-m4 | minor | timeout shape: lexicon 60 s stall-kill, no resume; cloud 180 s × 5 hops ≈ 15 min — Track evidence at e3191d8: … |
| X-m5 | minor | no Outbox-shaped mechanism / durable pending-sync queue — Track evidence at e3191d8: Zero `Outbox`/`outbox`/`s… |
| X-m6 | minor | `navigationEvents` collected with plain `.collect`, ignoring lifecycle — Track evidence at e3191d8: `K/MainAct… |
| X-m7 | minor | `tryEmit` return ignored; >8 buffered events drop silently — Track evidence at e3191d8: `K/LexiForgeApp.kt:124… |
| X-m8 | minor | no `BackHandler` / predictive-back — Track evidence at e3191d8: Zero `BackHandler`/`PredictiveBack`/`OnBackPre… |
| X-m9 | minor | unsaved persona drafts / settings draft fields die on rotation / process death — Track evidence at e3191d8: `K… |
| k1 | minor | no Hilt; manual DI, no scope enforcement — Track evidence at e3191d8: Zero `@HiltAndroidApp`/`@AndroidEntryPoi… |
| k10 | minor | R8 keep rules: blanket-kept packages + unprotected reflection path — Track evidence at e3191d8: `android/app/p… |
| k11 | minor | Room test layer missing: DAO SQL never runs against a real DB — Track evidence at e3191d8: New file `T/data/st… |
| k12 | minor | no Baseline Profile / Macrobenchmark — Track evidence at e3191d8: Zero `baseline-prof*` files; `android/settin… |
| k13 | minor | no Turbine; Flow testing hand-rolled — Track evidence at e3191d8: Zero `turbine`/`Turbine` hits in `android/ap… |
| k14 | minor | release buildType has no signing config — Track evidence at e3191d8: `android/app/build.gradle.kts:39` `releas… |
| k15 | minor | no `stateIn`/`WhileSubscribed`; one-shot effects via `SharedFlow(8)` — Track evidence at e3191d8: Zero `stateI… |
| k16 | minor | rotation loses UI chrome — Track evidence at e3191d8: `K/MainActivity.kt:172-175` still `remember` (not `remem… |
| k17 | minor | sequential independent loads; no `async`/`combine` — Track evidence at e3191d8: `K/ai/AiVoiceViewModel.kt:69` … |
| k18 | minor | N+1 lexicon lookups on etymology/lyric walks — Track evidence at e3191d8: `K/ui/mindmap/StudioViewModel.kt:215… |
| k20 | minor | main-thread file I/O at startup — Track evidence at e3191d8: `K/LexiForgeApp.kt:81` `val deviceSpec: DeviceSpe… |

### C2-B09 — a-kotlin — chunk 3 (11 rows)

- **Files:** AiSettings.kt, AndroidManifest.xml, ModelDownloadManager.kt, StudioViewModel.kt, StudioDatabase.kt, AndroidVoiceEngines.kt
- **Severity:** minor 11
- **Fix shape:** Kotlin app hardening per row title: strings.xml extraction, splash/Coil, import path (SAF), leak/thermal listeners, Outbox/durable queue, ViewModel/state follow-ups. Split by file at build time; one PR per chunk.
- **Note:** Source track a-kotlin; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| k4 | minor | settings in SharedPreferences; `save()` does sync `commit()` on Main — Track evidence at e3191d8: No DataStore… |
| k5 | minor | mic capture is not a typed ForegroundService — Track evidence at e3191d8: `android/app/src/main/AndroidManifes… |
| k6 | minor | GGUF download same WorkManager gap, milder — Track evidence at e3191d8: `K/ai/ModelDownloadManager.kt:47-51` i… |
| k7 | minor | ephemeral LLM turns never persisted to Room — Track evidence at e3191d8: Zero `AssistantTurn` hits in `K/data/… |
| k8 | minor | Studio lyrics have a 300 ms persist window — Track evidence at e3191d8: `K/ui/mindmap/StudioViewModel.kt:234` … |
| m27 | minor | Room `studio.db` v1: no migrations, no fallback — Track evidence at e3191d8: Same as K6: `K/data/studio/Studio… |
| m42 | minor | `onRmsChanged` empty; orb has no live mic RMS — Track evidence at e3191d8: `K/voice/AndroidVoiceEngines.kt:132… |
| m44 | minor | Mind Map drag may fight outer `verticalScroll` — Track evidence at e3191d8: `K/ui/mindmap/MindMapStudioScreen.… |
| m47 | minor | empty lineage shows bare seed node, no explanation — Track evidence at e3191d8: `K/ui/etymology/EtymologyViewM… |
| m49 | minor | PR #1 `pull_request` run arrived ~24 min late — Track evidence at e3191d8: No Actions queue history exists in … |
| m50 | minor | `material-icons-extended`, no Robolectric, `versionName` vs data version — Track evidence at e3191d8: `android… |

### C2-B10 — b-graphics-gradle-audio — chunk 1 (20 rows)

- **Files:** AndroidVoiceEngines.kt, MainActivity.kt, build.gradle.kt, EtymologyMapScreen.kt, MetronomeEngine.kt, MindMapStudioScreen.kt
- **Severity:** major 16, minor 4
- **Fix shape:** Audio/graphics/gradle batch: mic FGS scope (decision-gated rows excluded), capture-path/VAD, route-change handling, overdraw/JankStats measurement, Macrobenchmark/screenshot-test scaffolding, gradle pins.
- **Note:** Source track b-graphics-gradle-audio; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| AU-M1 | major | AU-M1 No mic FGS: background/screen-off listening impossible by design; FGS is new work, not a fix (Pack 5; k5… |
| AU-M2 | major | AU-M2 Capture path is a DSP dead-end: any VAD/HPF work replaces the voice path wholesale; ASR consumer undecid… |
| AU-M3 | major | AU-M3 Mic RMS still discarded: orb has no live mic signal (m42, re-verified — cited from audit #4 G1-2 / Q2) —… |
| AU-M4 | major | AU-M4 Metronome is delay-based, not sample-counted; ticker runs on Main.immediate with unmeasured SoundPool ti… |
| AU-M5 | major | AU-M5 Beat indicator follows the coroutine/UI clock, not the audio clock (Pack 8) — Track evidence at e3191d8:… |
| AU-M6 | major | AU-M6 Spit Flow bar stretches on long chunks; grid integrity unmeasured and untested (Pack 8) — Track evidence… |
| AU-M7 | major | AU-M7 No route-change handling: no `BECOMING_NOISY` receiver, no `AudioDeviceCallback`, no BT device managemen… |
| G1 | major | 1 Mind Map `drawWithCache` invalidates per gesture frame; fresh `Path()` per edge — Track evidence at e3191d8:… |
| G4 | major | 2 No documented undo path (`git revert`, never force-push main) — Track evidence at e3191d8: Zero hits for `re… |
| GD-M3 | major | GD-M3 R8 config incomplete (resource shrinking off, no debug symbols, blanket keeps, zero `@Keep`) — Track evi… |
| GD-M4 | major | GD-M4 No version catalog, no build-cache flags; versions hardcoded in 4 places, drift observable — Track evide… |
| GX-M2 | major | GX-M2 No screenshot tests, no Macrobenchmark module; Pack 9 pipeline 0-for-4 — Track evidence at e3191d8: Zero… |
| GX-M5 | major | GX-M5 G1-1 fix direction amended by Pack 5 (lambda `graphicsLayer` is an alternative placement, not a second f… |
| GX-M6 | major | GX-M6 G1-3 `drawText` fix shape, boundary pinned; label overlay unkeyed — Track evidence at e3191d8: Zero `dra… |
| GX-M7 | major | GX-M7 T2 NEITHER re-check: verdict stands on both legs — Track evidence at e3191d8: Leg 1: `AndroidVoiceEngine… |
| GX-M8 | major | GX-M8 Pack 7 shared-element fit: morph targets do not exist as built — Track evidence at e3191d8: Zero hits fo… |
| GX-m1 | minor | GX-m1 Overdraw unmeasured; code shape stacks 2–3 opaque full-screen layers — Track evidence at e3191d8: Layer … |
| GX-m10 | minor | GX-m10 Pack 7 reduce-motion claim UNVERIFIED; app reads `ANIMATOR_DURATION_SCALE` nowhere — Track evidence at … |
| GX-m11 | minor | GX-m11 Pack 8 surfaces fit check: nothing needs a `SurfaceView`/`TextureView`/Vulkan path — Track evidence at … |
| GX-m13 | minor | GX-m13 Springs proven at exactly one site; orb and splash still use fixed-duration tweens — Track evidence at … |

### C2-B11 — b-graphics-gradle-audio — chunk 2 (7 rows)

- **Files:** EtymologyMapScreen.kt, MainActivity.kt, AndroidVoiceEngines.kt
- **Severity:** minor 7
- **Fix shape:** Audio/graphics/gradle batch: mic FGS scope (decision-gated rows excluded), capture-path/VAD, route-change handling, overdraw/JankStats measurement, Macrobenchmark/screenshot-test scaffolding, gradle pins.
- **Note:** Source track b-graphics-gradle-audio; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| GX-m15 | minor | GX-m15 16 KB ELF gate row (decoder row 15) is the first 16 KB mention in this set — Gap 4 partially closed, ga… |
| GX-m6 | minor | GX-m6 NEW: Root Map Canvas allocates `listOf(50f, 100f, 150f, 200f)` on every frame — Track evidence at e3191d… |
| GX-m7 | minor | GX-m7 Pack 5 API absence: zero `RenderEffect` / blur / `graphicsLayer` / `rememberGraphicsLayer` / `clipToBoun… |
| GX-m8 | minor | GX-m8 `PulsingHudBadge` orb-ring shape is the rendering half only; RMS signal still does not exist — Track evi… |
| g1 | minor | 1 Root Map O(n²) parent lookup per frame, plain `Canvas{}` no cache — Track evidence at e3191d8: `EtymologyMap… |
| g2 | minor | 1 Orb Canvas allocates `Stroke(2f)` per draw frame — Track evidence at e3191d8: `MainActivity.kt:292` `style =… |
| g4 | minor | 1 Loop procedure itself undocumented in the repo — Track evidence at e3191d8: Nowhere recorded: draft→ready, M… |

### C2-B12 — c-qa — chunk 1 (20 rows)

- **Files:** FastPathRouterTest.kt, DossierViewModelTest.kt, StudioDatabase.kt, OpenAiCompatibleLlmProviderTest.kt, LexiconDownloadManagerTest.kt, AndroidVoiceInputEngineTest.kt
- **Severity:** major 16, minor 4
- **Fix shape:** QA/test-infra batch: Compose UI-test hooks, property/fuzz scaffolding, device/E2E legs (spec only where device-gated), branch-protection fold (see B05), audit-correction notes.
- **Note:** Source track c-qa; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| QA-M1 | major | zero Turbine / zero Flow-transition tests — Track evidence at e3191d8: Zero `turbine` hits repo-wide in `andro… |
| QA-M12 | major | `main` not branch-protected — Track evidence at e3191d8: Re-verified live in this sweep: one read-only `gh api… |
| QA-M14 | major | no device/emulator E2E leg — Track evidence at e3191d8: Zero `androidTest/` files, zero Compose-UI-test deps, … |
| QA-M3 | major | no migration infra, test-side — Track evidence at e3191d8: `StudioDatabase.kt:11` still `exportSchema = false`… |
| QA-M4 | major | cloud provider contract: happy path + M4 cancel only — Track evidence at e3191d8: `OpenAiCompatibleLlmProvider… |
| QA-M6 | major | lexicon download contract: integrity yes, HTTP shell no — Track evidence at e3191d8: `LexiconDownloadManagerTe… |
| QA-M7 | major | zero parametrized boundary matrices — Track evidence at e3191d8: Zero `@Parameterized`/`junit-jupiter` hits an… |
| QA-M9 | major | voice-input engine tail — Track evidence at e3191d8: `AndroidVoiceInputEngineTest.kt` still exactly **4** `@Te… |
| TQ-M10 | major | Pack 8 perf gates: zero Macrobenchmark / Baseline Profile / JankStats / LeakCanary; PF-1 unmerged pre — Track … |
| TQ-M11 | major | Pack 8 soak/load: zero soak; GGUF engine never released on backgrounding — Track evidence at e3191d8: Zero `k6… |
| TQ-M12 | major | no golden set, no Recall@K — Track evidence at e3191d8: Zero `*.jsonl` files; zero `recall`/`Recall@`/`expecte… |
| TQ-M13 | major | no tool-call accuracy / routing-refusal eval; MC-1 covers schema, not selection — Track evidence at e3191d8: M… |
| TQ-M14 | major | zero property-based tests, zero fuzzing — Track evidence at e3191d8: Zero `kotest`/`checkAll`/`Arb.`/`hypothes… |
| TQ-M5 | major | QA-M12 re-verified: `main` not branch-protected — Track evidence at e3191d8: Re-verified live in this sweep (o… |
| TQ-M8 | major | Pack 5 visual regression: zero Paparazzi/Roborazzi, zero goldens — Track evidence at e3191d8: Zero `paparazzi`… |
| TQ-M9 | major | Pack 3 Compose UI testing: zero Compose UI tests, zero stable hooks — Track evidence at e3191d8: Zero `createA… |
| TQ-m1 | minor | STT "reconnecting…" state: no production state, no test; downstream of unbuilt PR #23 — Track evidence at e319… |
| TQ-m12 | minor | audit correction: QA-M15's "git log … is empty" imprecise — Track evidence at e3191d8: At `269d193` the log ha… |
| TQ-m2 | minor | flat `UiState` contradictory combinations unpinned (K5 test side) — Track evidence at e3191d8: `DossierViewMod… |
| TQ-m3 | minor | `ModelDownloadManager` progress transitions unasserted (terminal-only `first{}`) — Track evidence at e3191d8: … |

### C2-B13 — c-qa — chunk 2 (4 rows)

- **Files:** release.yml, build.gradle.kt, requirements-dev.txt
- **Severity:** minor 4
- **Fix shape:** QA/test-infra batch: Compose UI-test hooks, property/fuzz scaffolding, device/E2E legs (spec only where device-gated), branch-protection fold (see B05), audit-correction notes.
- **Note:** Source track c-qa; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| TQ-m5 | minor | QA-M17: no pre-tag device-smoke step; no release.yml — Track evidence at e3191d8: No `release.yml`, no tag-tri… |
| TQ-m7 | minor | dead config: `testInstrumentationRunner` with no `androidTest/` dir — Track evidence at e3191d8: `android/app/… |
| TQ-m8 | minor | Pack 8 HTTP load shape has no in-repo target; p95 unmeasured — Track evidence at e3191d8: App still exposes no… |
| TQ-m9 | minor | no test-ordering/shuffle proof; Pack 9 `--randomly-seed=last` unusable as printed — Track evidence at e3191d8:… |

### C2-B14 — d-perf-mcp — chunk 1 (20 rows)

- **Files:** AiOrchestrator.kt, LexiconToolRegistry.kt, ModelDownloadManager.kt, FastPathRouter.kt, OpenAiCompatibleLlmProvider.kt, AiContracts.kt
- **Severity:** major 4, minor 16
- **Fix shape:** Perf/MCP batch: Microbenchmark module, @Immutable/@Stable, thermal listener, memory instrumentation, golden tool-selection evals, dispatcher error paths, secret scrubber, tool-spec overlap (pick rule).
- **Note:** Source track d-perf-mcp; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| MB-M1 | major | `isError`-style self-correction for 1 of 11 tools; malformed calls silently dropped on both providers — Track … |
| MB-M2 | major | MC-1's hardened schemas never reach the on-device provider — Track evidence at e3191d8: `parametersJson` still… |
| MB-m1 | minor | Download clients have no `callTimeout` — Track evidence at e3191d8: `ModelDownloadManager.defaultClient()` sti… |
| MB-m2 | minor | Stale manifest comment claims "LAN Ollama" Boost Mode — Track evidence at e3191d8: `AndroidManifest.xml:6` sti… |
| MB-m3 | minor | No upper bounds anywhere — Track evidence at e3191d8: No `maxLength` / `maximum` in any schema; `execute()` st… |
| MB-m4 | minor | Hop loop re-attempts failed calls beyond Glenn's budget of 2 — Track evidence at e3191d8: `maxHops = 4` (`AiOr… |
| MB-m5 | minor | No secret scrubber on tool output / prompt assembly — Track evidence at e3191d8: Zero `scrub` / `redact` hits … |
| MB-m6 | minor | ETL `subprocess.run` without timeout / process-group reap — Track evidence at e3191d8: Same 7 sites as MC-m16 … |
| MC-M4 | major | Etymology triple overlap; no pick rule — Track evidence at e3191d8: `lookup_word` / `trace_etymology` / `get_e… |
| MC-M5 | major | Reachability drift: 9 fast-path / 2 LLM-only; pin/open/reverse/remember bypass guard+prefetch — Track evidence… |
| MC-m1 | minor | Magic-string `speak_word` mode — Track evidence at e3191d8: Orchestrator dispatch unchanged (`AiOrchestrator.k… |
| MC-m10 | minor | `reverse_search` slice differs by path — Track evidence at e3191d8: Registry default 15 vs fast-path `take(5)`… |
| MC-m11 | minor | `ModelDownloadManager.delete()` raw-string path; guard admits `.` / `..` — Track evidence at e3191d8: The base… |
| MC-m12 | minor | Gunzip has no expanded-size cap — Track evidence at e3191d8: `DownloadIntegrity.gunzipFile` / `inflate` (`Down… |
| MC-m14 | minor | `remember_preference` has no code-level secret denylist — Track evidence at e3191d8: `PersonaMemoryStore.kt` n… |
| MC-m15 | minor | No golden tool-selection evals; no dispatcher error-path tests — Track evidence at e3191d8: #54 added tests (`… |
| MC-m2 | minor | Free-text `branch_type` stored verbatim — Track evidence at e3191d8: `pin_to_mindmap` still `call.args["branch… |
| MC-m4 | minor | `lookup_word` returns first sense only — Track evidence at e3191d8: Registry unchanged (`LexiconToolRegistry.k… |
| MC-m5 | minor | No schema validation; missing args → `""` → `not_found` — Track evidence at e3191d8: Registry still `call.args… |
| MC-m6 | minor | Dedup special-cased to `speak_word` only — Track evidence at e3191d8: Orchestrator dedup still `speak_word`-on… |

### C2-B15 — d-perf-mcp — chunk 2 (16 rows)

- **Files:** StudioViewModel.kt, OpenAiCompatibleLlmProvider.kt, MindMapStudioScreen.kt, SplashOverlay.kt, test_queries.py, WordDossierScreen.kt
- **Severity:** major 9, minor 7
- **Fix shape:** Perf/MCP batch: Microbenchmark module, @Immutable/@Stable, thermal listener, memory instrumentation, golden tool-selection evals, dispatcher error paths, secret scrubber, tool-spec overlap (pick rule).
- **Note:** Source track d-perf-mcp; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| MC-m7 | minor | ETL `generate_lora_dataset.py` mirrors runtime strings, no contract test — Track evidence at e3191d8: ETL file… |
| MC-m9 | minor | Cloud failures untyped `error("LLM HTTP …")`, uncaught at orchestrator — Track evidence at e3191d8: `OpenAiCom… |
| PF-M10 | major | G1-1/G1-3 present, unquantified — Track evidence at e3191d8: `drawWithCache` still at `MindMapStudioScreen.kt:… |
| PF-M11 | major | No memory instrumentation; GGUF never released on backgrounding — Track evidence at e3191d8: Zero `onTrimMemor… |
| PF-M13 | major | N+1 in `quickSpawn` ROOT_COUSINS — Track evidence at e3191d8: **Prime recheck — unchanged.** `StudioViewModel.… |
| PF-M14 | major | Lyric syllable counting = full `lookupDossier` per token — Track evidence at e3191d8: `StudioViewModel.kt:331-… |
| PF-M4 | major | No `ReportDrawnWhen`; splash unmeasured — Track evidence at e3191d8: Zero `ReportDrawnWhen` / `reportFullyDraw… |
| PF-M5 | major | No Microbenchmark module — Track evidence at e3191d8: Zero `@Benchmark` hits in `android/` (verified). |
| PF-M6 | major | No pytest-benchmark; single-pass ETL bench — Track evidence at e3191d8: `etl/test_queries.py:74-83` still sing… |
| PF-M8 | major | Zero `@Immutable` / `@Stable` — Track evidence at e3191d8: Zero `@Immutable` / `@Stable` hits in `android/app/… |
| PF-M9 | major | No thermal listener — Track evidence at e3191d8: Zero `PowerManager` / thermal hits in `android/app/src/main/`… |
| PF-m1 | minor | Dossier LazyRow has no `key` — Track evidence at e3191d8: `WordDossierScreen.kt:465-466`: `LazyRow { items(wor… |
| PF-m14 | minor | Studio `deleteEdgesForNode` OR-scan — Track evidence at e3191d8: `StudioDao.kt:117-118`: `DELETE FROM map_edge… |
| PF-m2 | minor | Zero `graphicsLayer` usage — Track evidence at e3191d8: Zero `graphicsLayer` hits in `android/app/src/main/` (… |
| PF-m3 | minor | No `derivedStateOf` — Track evidence at e3191d8: Zero `derivedStateOf` hits in `android/app/src/main/` (verifi… |
| PF-m7 | minor | Overdraw unmeasured — Track evidence at e3191d8: No measurement anywhere (verified by absence — PF-M1). |

### C2-B16 — e-kg-sql — chunk 1 (20 rows)

- **Files:** build.gradle.kt, test_pipeline.py, test_queries.py, DossierViewModel.kt, AiOrchestrator.kt, generate_lora_dataset.py
- **Severity:** major 7, minor 13
- **Fix shape:** KG/SQL batch: ETL idempotency (upsert/NFC/dead-letter), size gate + golden fixture, FTS5/external-content decision note, db_meta keys, query-plan fixes.
- **Note:** Source track e-kg-sql; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| KG-M1 | major | `findRootCousins`: no cycle guard, no LIMIT — Track evidence at e3191d8: `LR:883–951`; CTE `:888–896`, `WHERE … |
| KG-M7 | major | ETL not idempotent: no upserts, no NFC, no dead-letter — Track evidence at e3191d8: Zero `ON CONFLICT` hits in… |
| KG-M8 | major | no size gate; no golden fixture — Track evidence at e3191d8: No `fixtures/` directory anywhere in the repo (ve… |
| KG-M9 | major | 16 KB vec0.so flag absent (moot until D1) — Track evidence at e3191d8: `ndkVersion = "27.0.12077973"` (`build.… |
| KG-m10 | minor | LLM/fast-path `reverseSearch` uncancelled — Track evidence at e3191d8: Zero `flatMapLatest` hits in main sourc… |
| KG-m11 | minor | bundled-asset install uses plain `renameTo` — Track evidence at e3191d8: `installBundledSeed` extracted by #54… |
| KG-m12 | minor | context budget is truncation, not chunking; no embedding cache — Track evidence at e3191d8: `LITE_CONTEXT_BUDG… |
| KG-m3 | minor | ETL/test mirrors carry unguarded CTE — Track evidence at e3191d8: `etl/generate_lora_dataset.py:122–152` `root… |
| KG-m4 | minor | `reverse_search` caps inconsistent (15/15/8), no cursor — Track evidence at e3191d8: `reverseSearch(query, lim… |
| KG-m5 | minor | no `embedding_model`/`dims` lock in `db_meta` — Track evidence at e3191d8: `db_meta` keys unchanged (`BL:820–8… |
| KG-m7 | minor | per-row executes in ingest; two `executemany` sites — Track evidence at e3191d8: `executemany` still exactly t… |
| KG-m8 | minor | book cache-key separator defect — Track evidence at e3191d8: No embeddings exist (KG-M3), so no repo change fo… |
| KG-m9 | minor | `mmap_size`/`query_only`/`cache_size` absent on lexicon connection — Track evidence at e3191d8: Zero `mmap_siz… |
| SQ-M3 | major | Pack 8 "12-step" rebuild is 11 statements, omits trigger/view re-creation — Track evidence at e3191d8: Notes `… |
| SQ-M4 | major | no backup/export path for Studio DB — Track evidence at e3191d8: Zero `VACUUM INTO` hits repo-wide in main sou… |
| SQ-M5 | major | Pack 9 plan-gate assertion BROKEN as printed — Track evidence at e3191d8: Notes `:760` still print `assert "SC… |
| SQ-m10 | minor | lexicon read path sets no `cache_size` — Track evidence at e3191d8: Lexicon open still sets no `cache_size` (z… |
| SQ-m12 | minor | Room schema export `false`, no `schemas/`, zero migration-test coverage — Track evidence at e3191d8: `exportSc… |
| SQ-m3 | minor | doublet lookup full-scans 9,530 rows (OR defeats PK) — Track evidence at e3191d8: `WHERE d.word_id_a = ? OR d.… |
| SQ-m4 | minor | `wordOfTheDay` scans full covering index per cold launch — Track evidence at e3191d8: `wordOfTheDay` still at … |

### C2-B17 — e-kg-sql — chunk 2 (3 rows)

- **Files:** StudioDao.kt, build_seed_db.py, slim_from_full.py
- **Severity:** minor 3
- **Fix shape:** KG/SQL batch: ETL idempotency (upsert/NFC/dead-letter), size gate + golden fixture, FTS5/external-content decision note, db_meta keys, query-plan fixes.
- **Note:** Source track e-kg-sql; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| SQ-m5 | minor | Studio `map_edges` OR-delete has no usable index — Track evidence at e3191d8: `DELETE FROM map_edges WHERE src… |
| SQ-m6 | minor | ETL uses no explicit `BEGIN IMMEDIATE`, no `isolation_level` — Track evidence at e3191d8: Zero `BEGIN IMMEDIAT… |
| SQ-m7 | minor | build connection `journal_mode = MEMORY` + `synchronous = OFF`; crash leaves torn file — Track evidence at e31… |

### C2-B18 — f-git-playbilling — chunk 1 (15 rows)

- **Files:** build.gradle.kt, LexiForgeApp.kt, dependabot.yml, ModelCatalog.kt, keystore.pro, mapping.txt
- **Severity:** major 4, minor 11
- **Fix shape:** Git/CI/release batch (repo-side half; workflow half is B05): CODEOWNERS, .gitattributes, dependabot config, signing guardrails/key custody, Play closed-test planning note.
- **Note:** Source track f-git-playbilling; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| GC-M3 | major | No `dependabot.yml`, SHA pins would rot — Track evidence at e3191d8: `find . -name dependabot.yml` (excl. `.gi… |
| GC-m12 | minor | Secret-purge readiness: `filter-repo`/`gitleaks` not installed — Track evidence at e3191d8: `git filter-repo -… |
| GC-m4 | minor | Signing: no config, no secrets; Pack 3 `secrets.KEYSTORE` is a placeholder — Track evidence at e3191d8: Zero `… |
| GC-m7 | minor | CODEOWNERS absent — Track evidence at e3191d8: No CODEOWNERS file in any location. Committability probe (attem… |
| PB-M1 | major | K1 STILL OPEN: 16 KB half-fixed, unproven — Track evidence at e3191d8: `android/app/build.gradle.kts:30–31` fl… |
| PB-M4 | major | Kotlin 2.0.21 → 2.2+ bump scope fully pinnable — Track evidence at e3191d8: `android/build.gradle.kts:2–5`: AG… |
| PB-M5 | major | Zero crash reporting; Vitals thresholds have no feed — Track evidence at e3191d8: Zero `Crashlytics`/`Firebase… |
| PB-m1 | minor | Release block: minify on, everything else missing — Track evidence at e3191d8: `isMinifyEnabled = true` (`app/… |
| PB-m2 | minor | versionCode 1 + versionName 0.1.0-alpha, no derivation — Track evidence at e3191d8: `app/build.gradle.kts:18–1… |
| PB-m3 | minor | Signing: still nothing; guardrails exist, key does not — Track evidence at e3191d8: Zero `signingConfig`/`bund… |
| PB-m4 | minor | PR #46 flag comment over-claims coverage — Track evidence at e3191d8: `app/build.gradle.kts:30` comment still … |
| PB-m5 | minor | Naming collision: GGUF tier "PRO" vs future commercial Pro — Track evidence at e3191d8: `GgufTier.PRO` label `… |
| PB-m6 | minor | No ANR watchdog / startup timing / crash-count persistence — Track evidence at e3191d8: Zero relevant hits in … |
| PB-m7 | minor | Closed-test 12-tester/14-day rule unplannable until Play account type confirmed — Track evidence at e3191d8: *… |
| PB-m8 | minor | Decoder row 17 only partially met — Track evidence at e3191d8: CMake flag present (`build.gradle.kts:31`); exp… |

### C2-B19 — g-security-localai-bg — chunk 1 (20 rows)

- **Files:** LocalGgufLlmProvider.kt, ModelDownloadManager.kt, OpenAiCompatibleLlmProvider.kt, AiOrchestrator.kt, CMakeLists.txt, build.gradle.kt
- **Severity:** major 5, minor 15
- **Fix shape:** Security / local-AI / background batch: TLS pinning follow-ups (see T1-1), FLAG_SECURE, tapjacking, sampler/JNI follow-ups (LA-m1/m5/m11), download prompts, threshold validation (device-gated where noted).
- **Note:** Source track g-security-localai-bg; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| BG-M1 | major | Book snippet's fallback IS the LA-M1 shape; verbatim copy silently reintroduces the bug — #67 LA-P1 landed the… |
| BG-m1 | minor | 85% P-core threshold margin is thin (83.3% vs 85%) — Same as BG-M1: threshold unvalidated on-device. |
| BG-m2 | minor | Clamp floor diverges: book 1..4 vs LA-P1 2..4 — Track evidence at e3191d8: No detector built; Glenn's call (fl… |
| BG-m3 | minor | LA-P1's detection method superseded by the book's (freq clustering) — LA-P1 detector landed; freq-clustering r… |
| BG-m4 | minor | Offline-core undercount is safe-direction, no action — Track evidence at e3191d8: Record stands; no detector t… |
| LA-M4 | major | No benchmarking harness at all — Track evidence at e3191d8: Zero `llama-bench\ |
| LA-M5 | major | No sampler-enforced structured output; regex-parsed tool calls — Track evidence at e3191d8: Zero `response_for… |
| LA-m1 | minor | `n_batch = n_ctx` (up to 2048) vs Pack 5's 256–512 — Track evidence at e3191d8: `jni.cpp:94` — `cparams.n_batc… |
| LA-m10 | minor | Cloud path has no `max_tokens` cap — Track evidence at e3191d8: `OpenAiCompatibleLlmProvider.kt` not in #54: z… |
| LA-m11 | minor | No repeat_penalty / DRY sampler — Track evidence at e3191d8: `jni.cpp` sampler chain untouched by #54 (verifie… |
| LA-m12 | minor | Pack 7 has no surface (no embeddings/VLM/reranker) — Track evidence at e3191d8: Zero `embedding\ |
| LA-m2 | minor | Volatile telemetry at suffix token 0, suffix KV reuse ~dead — Track evidence at e3191d8: `LocalGgufLlmProvider… |
| LA-m3 | minor | No 75% compaction; overflow is a hard error — Track evidence at e3191d8: `jni.cpp:260` — hard-error string `"P… |
| LA-m4 | minor | ChatML tags hardcoded; GGUF chat template never read — Track evidence at e3191d8: `LocalGgufLlmProvider.kt:188… |
| LA-m5 | minor | No KV state save/restore; full cold prefill per process start — Track evidence at e3191d8: Zero `llama_state\ |
| LA-m6 | minor | No Wi-Fi / metered-network prompt before 0.5–2.1 GB download — Track evidence at e3191d8: Zero `wifi\ |
| LA-m7 | minor | Free-space check point-in-time only; no re-check during write — Track evidence at e3191d8: Only free-space rea… |
| LA-m9 | minor | Cooperative-cancel latency (< 150 ms) unmeasured/unmeasurable — Track evidence at e3191d8: `ModelDownloadManag… |
| SE-M1 | major | K1 16 KB ELF alignment at risk, real native code — Track evidence at e3191d8: `CMakeLists.txt` not in #54. `bu… |
| SE-M2 | major | SE-M2 / LA-M2 / LA-M3 — Track evidence at e3191d8: See §1/§2. |

### C2-B20 — g-security-localai-bg — chunk 2 (9 rows)

- **Files:** OpenAiCompatibleLlmProvider.kt, StudioDatabase.kt, MainActivity.kt, AiOrchestrator.kt, AiSettings.kt, LexiconToolRegistry.kt
- **Severity:** major 1, minor 8
- **Fix shape:** Security / local-AI / background batch: TLS pinning follow-ups (see T1-1), FLAG_SECURE, tapjacking, sampler/JNI follow-ups (LA-m1/m5/m11), download prompts, threshold validation (device-gated where noted).
- **Note:** Source track g-security-localai-bg; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| SE-M3 | major | Studio DB plaintext, no SQLCipher/export — Track evidence at e3191d8: `StudioDatabase.kt` not in #54: still pl… |
| SE-m1 | minor | No TLS pinning on any OkHttp client — Track evidence at e3191d8: Zero `CertificatePinner\ |
| SE-m10 | minor | `"word"` launch extra unauthenticated/unvalidated — Track evidence at e3191d8: `MainActivity.kt:118` — `intent… |
| SE-m11 | minor | Lexicon content in LLM system prompt, label-only separation — Track evidence at e3191d8: `AiOrchestrator.kt` +… |
| SE-m3 | minor | `FLAG_SECURE` zero coverage — Track evidence at e3191d8: Zero `FLAG_SECURE\ |
| SE-m4 | minor | llama.cpp tag-pinned, not SHA-pinned; prebuilt `libc++_shared.so` — Track evidence at e3191d8: `CMakeLists.txt… |
| SE-m6 | minor | HTTPS base-URL enforcement only in UI layer — Track evidence at e3191d8: `AiSettings.kt` not in #54: `save()` … |
| SE-m7 | minor | No tapjacking controls — Track evidence at e3191d8: Zero `filterTouchesWhenObscured\ |
| SE-m9 | minor | LLM can make device speak arbitrary text via `speak_word` — Track evidence at e3191d8: `LexiconToolRegistry.kt… |

### C2-B21 — h-docpub-osint — chunk 1 (11 rows)

- **Files:** fetch_and_build_full.py, WordDossierScreen.kt, SettingsSheet.kt, LexiForgeApp.kt, LexiconRepositoryDedupeTest.kt, EtymologyMapScreen.kt
- **Severity:** major 4, minor 7
- **Fix shape:** Doc-publishing / OSINT / ETL batch: slim-path equivalence test, hyphenation / NFKC hazards, source-attribution schema, fetcher hardening (User-Agent, receipt verification).
- **Note:** Source track h-docpub-osint; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| DP-M4 | major | input verification self-referential / bypassable — Track evidence at e3191d8: `fetch_and_build_full.py` receip… |
| DP-m5 | minor | two divergent slim paths, no equivalence test — Track evidence at e3191d8: Both paths untouched; no equivalenc… |
| DP-m9 | minor | no `sqlite_version()` probe — Track evidence at e3191d8: Zero `sqlite_version` hits repo-wide (`android/` + `e… |
| OE-M2 | major | hyphenation variants ship as separate words — Track evidence at e3191d8: Zero `jaro\ |
| OE-M5 | major | etymology presented as fact, no claim/fact distinction — Track evidence at e3191d8: `WordDossierScreen.kt` #54… |
| OE-m11 | minor | user-set `baseUrl` https-gated but feeds redirect-following POST client — Track evidence at e3191d8: `Settings… |
| OE-m5 | minor | NFKC-adoption hazard (43 live collision pairs) — Track evidence at e3191d8: No NFKC adopted anywhere (ETL unto… |
| OE-m6 | minor | JVM lexicon tests via sqlite-jdbc, not bundled driver — Track evidence at e3191d8: `LexiconRepositoryDedupeTes… |
| OE-m8 | minor | ETL fetcher `urllib` defaults — Track evidence at e3191d8: `fetch_and_build_full.py:47` `urlopen(url, timeout=… |
| OE-m9 | minor | no `User-Agent` on any OkHttp client — Track evidence at e3191d8: Zero `User-Agent |
| SQ-M1 | major | SQ-M1 (narrowed) — Track evidence at e3191d8: As §2.2 SQ-M1 row. |

### C2-B22 — i-licensing-multimedia — chunk 1 (17 rows)

- **Files:** build.gradle.kt, LexiconDownloadManager.kt, push_model.py, generate_visual_assets.py, ModelCatalog.kt, strings.xml
- **Severity:** major 4, minor 13
- **Fix shape:** Licensing / multimedia batch: CC-BY-SA attribution (in-app/in-ETL/in-DB), SBOM generation (folds into #100/D3), font/license records, pin/lockfile hygiene.
- **Note:** Source track i-licensing-multimedia; rows grouped by audit track (the W4 table's own grouping), not per-file — per-file splitting here would recreate one-line PRs.
- **Rows:**

| ID | Severity | Title (from W4 evidence first clause) |
|---|---|---|
| LC-M1 | major | PRO tier under Qwen Research License (non-commercial); no license, NOTICE, or commercial-use decision — Track … |
| LC-M3 | major | llama.cpp: MIT notice absent AND fetched by tag only — Track evidence at e3191d8: `android/app/src/main/cpp/CM… |
| LC-M4 | major | Lexicon CC-BY-SA attribution is release-notes-only; zero in-app, in-ETL, in-DB attribution — Track evidence at… |
| LC-M6 | major | No SBOM exists or is generated for any component or release — Track evidence at e3191d8: Zero `sbom\ |
| LC-m1 | minor | Fonts OFL wiring verified, but Noto versions unstated, "unmodified" unevidenced, RFN position unstated — Track… |
| LC-m10 | minor | `push_model.py` sideloads GGUF with zero verification — Track evidence at e3191d8: `etl/push_model.py` unchang… |
| LC-m12 | minor | `imageio-ffmpeg` ships an LGPL FFmpeg binary, build-host only, no `--enable-gpl` check — Track evidence at e31… |
| LC-m13 | minor | `wn` license UNVERIFIED — Track evidence at e3191d8: No license record added anywhere (verified). `wn` is not … |
| LC-m2 | minor | `org.json:json:20240303` POM declares Public Domain; jar-embedded LICENSE uninspected — Track evidence at e319… |
| LC-m3 | minor | Supplied visual bitmaps and SFX/visual assets have no provenance/license record — Track evidence at e3191d8: `… |
| LC-m4 | minor | Transitive dependency closure unverifiable from the repo — Track evidence at e3191d8: No lockfile, no version … |
| LC-m6 | minor | Dependency pins float: no lockfile, lower bounds only; QLoRA deps in no requirements file — Track evidence at … |
| LC-m7 | minor | Five Compose artifacts have BOM-resolved versions stated nowhere — Track evidence at e3191d8: `app/build.gradl… |
| LC-m8 | minor | App `versionName` drift: `"0.1.0-alpha"` vs `v0.2.0-alpha` releases — Track evidence at e3191d8: `android/app/… |
| LC-m9 | minor | Lexicon SHA pins are single-release hardcoded constants; expanded-DB hashes published but never checke — Track… |
| MM-m1 | minor | STT silently retries online after an offline failure; manifest INTERNET comment inaccurate for this pa — Track… |
| MM-m3 | minor | Lexicon downloader has no Range resume; 138–323 MB downloads restart from zero — Track evidence at e3191d8: `L… |

## Gating and sequencing notes (from the triage, not re-decided here)

- **DP-M3** determinism is DP-D1-gated; **SQ-m8/m9** STRICT/WITHOUT ROWID are SQ-P7/D1-gated — do not build those rows before the gate call (both sit in their file batches, flagged in the row titles).
- **B05 (ci.yml)** cannot be placed from the VM: the token 403s on `.github/workflows/*`. It is the checklist for the M18 / GC-P1 / S11 workflow apply (Triage T3-1), Glenn's browser or a workflow-scoped token.
- **B01 (handbook notes)** lives outside the repo; the notes file is Drive-side. Close those rows by a notes edit, not a PR.
- **B00** rows need Glenn's call (or are process notes). They are listed here so they are not silently dropped; they are not work.
- Rows whose W4 evidence says "evidence file touched … finding NOT named in any merged PR; re-check advised" need a line re-check at build time — the evidence is at `e3191d8`/`b567d13`, and main has moved since. That re-check is part of the batch PR, not of this triage.

## What this triage did NOT do

- Did not re-read any C2 row beyond the 11 named closes above.
- Did not verify any row against live main `06cd7b06` (evidence is at `b567d13`). A row's live status may have changed since — the batch builder re-checks the evidence line.
- Did not decide any decision-grade choice (DP-D1, SQ-P7/D1, BG-D1/D2, KG D1, and the B00 rows stay Glenn's).
- Audits #24–#30 were not in the W4 sweep and are not in this backlog (W4 §6).

## Sources

- W4 queue: `~/workspace/lexiforge-p3/recon-2026-12-06/w4-reverification/REVERIFICATION-QUEUE.md` §4 (393 rows).
- Turn-1 triage: `~/workspace/lexiforge-recon-2026-12-08/triage/TRIAGE.md` (T2-3, Counts, Decisions).
- Grouping script (mechanical, kept in the work dir, not the repo): `lexiforge-recon-2026-12-08/turn-2/w8-specs/parse_c2.py`, `batch_c2.py`.
