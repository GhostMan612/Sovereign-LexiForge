# REPO_STATE — Sovereign-LexiForge (updated 6 Dec 2026)

Offline Android etymology app (Kotlin, GGUF local-AI engine, ETL-built
lexicon). State as of 6 Dec 2026, after the Phase 2 handbook merge run
and the closeout merge (PR #68).

## Head
- **Main:** `30cee06` — "Merge pull request #68 from
  GhostMan612/docs/knowledge-base-2026-12-06" (6 Dec 2026).
  PR #68: closeout decisions + repo state snapshot (4 files).
- **Default branch:** `main`.

## Phase 2 merge run (6 Dec 2026, under the standing mandate)
Main `e3191d8` → `30cee06`. Merged, all CI-green on the PR head and
MERGEABLE/CLEAN, squash-merged, branches pruned after confirmation:
- #24 Kotlin Android 10-Pack (`7d69be8`), #32 Android Graphics +
  Git/CI-CD (`63a635b`), #33 QA (`0de251d`), #34 Performance Profiling
  (`4c195f1`), #35 MCP Servers (`0801f02`), #38 Gradle/NDK (`493538b`),
  #39 Audio (`d63b632`), #40 Offline KG (`c340eb3`), #41 SQL/SQLite
  (`9608a01`), #42 Testing/QA v1.2 (`8261e2f`), #43 Android Security
  (`ec3f595`), #47 Play Billing (`5bb7ce5`), #48 OSINT v1.1 (`548c1a4`),
  #49 Offline Doc Publishing (`87363a9`), #50 OSS Licensing v1.1
  (`09fbce0`), #51 Multimedia (`ce59ce9`), #52 MCP Tool Bridges
  (`8277444`), #53 Background v1.1 (`837237f`), #55 Flutter Play
  Billing v1.1 (`a93b9a7`), #56 Offline Backup (`0d58bed`), #68
  closeout (`30cee06`).
- Also merged in the same window, outside Phase 2: #69 shared GGUF
  model store (`.Sovereign_GGUFs`, `f08334e`) — merged by Glenn/another
  agent while Phase 2 was running; it touches code +
  `docs/shared-gguf-store-device-checks.md` only, no handbook README
  overlap.
- `docs/handbooks/README.md` is now the cumulative union of all 20
  merged handbooks (62,953 bytes, 20 `##` sections, blob `f321280…`,
  verified live on main; the Local AI section is absent — see #44
  below). The README sections for #42–#53 are audit-corrected
  transcriptions, not the raw placement texts: they drop known-false
  claims from the raw READMEs (e.g. the OSINT "4,638,845" figure, the
  SQL "24 pp" count). The raw mechanical union lives at
  `~/workspace/lexiforge-phase2/union-full.md` (67,292 bytes, all 21
  sections) — not on the repo. FLV-P1 markers verified present on main
  (live PAD limits table, BALANCED one pack / PRO 2-pack split, C9
  linked-token rule).

## Open pull requests: 1 — DRAFT
| PR | Handbook | State |
|----|----------|-------|
| #44 | Local AI 10-Pack | RED — CI failing on head `eb44f7e` |

#44 (Local AI 10-Pack, head `eb44f7e`): android-unit-tests fails 3/3
attempts on the same test — `LexiconDownloadManagerTest > cancel aborts
in-flight download...` (`LexiconDownloadManagerTest.kt:800`, 1 of 382
failed). The same test flaked once each on #33, #51, #53, #55, #56 and
passed on re-run; on #44 it failed three consecutive attempts, so the
PR stays open under the merge rule (red stays open). The failure is a
timing-sensitive cancel test, not a docs change — #44's rebase touches
only `docs/handbooks/README.md` + the Local AI PDF. Main CI itself
failed on the same test at `a93b9a7` (run 47693975891) — the flake is
in the current main tree, not PR-specific. Follow-up: quarantine or
harden the cancel test (TQ-M17 flake inventory), then re-run #44.

## Open issues: 0
No open issues.

## Key open decisions (from the audit program, NOT RECONCILED)
- **Masterbook closeout (6 Dec 2026)** — now on main at
  `docs/decisions/masterbook-closeout-2026-12-06.md`. Repo-relevant:
  Flutter D1/C9 (C9 parked until the D1 monetize product call),
  QA D15 (one JSON file per QA run at
  `docs/qa/runs/<date>_<sha>.json`; status
  `pass | fail | flaky | quarantined`), Federal D11 short-load note.
- **Audits #4–#14 NOT RECONCILED**, no green light. Headlines:
  K1 16 KB alignment at risk (NDK r27; Play blocks API 35+ updates
  from 1 Feb 2027); SE-M1 native-code hardening; X-M1 uninstall
  destroys all user data, no export/backup; QA-M12 main not
  branch-protected; SQ-M1 `ROW_NUMBER()` unsafe on minSdk 26
  (SQLite 3.18, window functions need 3.25) — narrowed by audit #16:
  safe on the lexicon path via bundled SQLite 3.50.1, still unsafe
  on the Studio/Room path.
- **Audit #15 (Local AI 10-pack lens)** NOT RECONCILED — 0 blockers,
  5 majors / 12 minors. LA-M1 `n_threads=4` vs Dimensity 6300's
  2 performance cores — CLOSED by PR #67 (merged 6 Dec). LA-M2 no Range
  resume by design; LA-M3 free-space rule weaker than 1.5x.
- **Audit #16 (Offline Document Publishing lens)** NOT RECONCILED —
  0 blockers, 4 majors / 10 minors. DP-M1 release `.gz` written
  before verification, non-atomically; DP-M2 build writes directly
  to the final `.db` path; no `integrity_check` gate, no SHA-256
  manifest on the ETL output.
- **Audits #29/#30 (delta audits, 6 Dec 2026)** — on main as
  `docs/testing-qa-v12-delta-audit-2026-12-06.md` (#29)
  and `docs/flutter-play-billing-v11-delta-audit-2026-12-06.md` (#30).
- **SE-P1 closed by PR #54** — GGUF downloads now have SHA-256
  verification (ModelCatalog per-tier `expectedSha256`, enforced in
  ModelDownloadManager before the atomic move).
- **PR #36 (MC-1), #37 (PF-1), #23 (audio lifecycle)** — all merged
  6 Dec in the Phase 1 queue.
- **#58 §2.1 laptop leg STILL OWED** (assemble + Moto G device checks
  for the JNI cancel work; its native C++ was never compile-verified
  here or by CI).

## Live notes
- Local clone `~/workspace/sovereign-lexiforge-docs/voice-build/repo`
  stays at `e3191d8` (stale); remote main is `30cee06`. No fetch/pull
  was run for this update (no-fetch method; all state verified via
  the GitHub API).
- Main CI: run 47693975891 on `a93b9a7` FAILED (the cancel-test flake
  above); runs on `0d58bed` and `30cee06` were queued at update time.
  Main CI status is informational — PR merges proceed on PR-head green.

## Snapshot
- **Date:** 6 Dec 2026
- **Placed by:** PR "docs: update REPO_STATE.md post-Phase-2 merges",
  branch `docs/repo-state-post-phase2-2026-12-06`, off `origin/main`
  (`30cee06`).
