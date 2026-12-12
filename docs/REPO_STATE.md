# REPO_STATE — Sovereign-LexiForge (updated 12 Dec 2026)

Offline Android etymology app (Kotlin, GGUF local-AI engine, ETL-built
lexicon). State as of 12 Dec 2026, after the post-Turn-5 session
(8–12 Dec) and the 12 Dec decision grill (15 calls recorded in
`docs/decisions/grill-decisions-2026-12-12.md`).

## Head
- **Main:** `006e3306` — "fix(studio): run PRAGMA block via query() in
  Room onOpen (device crash loop) (#241)" (12 Dec 2026). This refresh
  commit sits directly on top; per the Turn-5 convention it names its
  parent head.
- **Default branch:** `main`. Main CI green on the head with all three
  jobs (`etl-tests`, `android-unit-tests`, `android-build-and-lint`
  since #232).

## Reconciliation runs (6–8 Dec 2026, under the standing mandate)
Main `b567d13` → `1f78dccf` (6–7 Dec) → `efb3940d` (#178 Python 10-pack
swap) → `06cd7b06` (Turn 1) → `b6b31158` (Turn 2) → `7c5e9e2c` (#191
REPO_STATE refresh, Turn 2 end) → `850ed573` (#190 OkHttp pinning,
merged by the parent between turns) → `13974274` (Turn 3) →
`d60d97ad` (Turn 4). All merges
CI-green on the PR head and MERGEABLE/CLEAN, squash-merged with the
head pinned, branches pruned after confirmation. Heads below are merge
commits. The full Turn-4 log was re-verified live against main on
8 Dec ~08:51 CST; every merge commit below matches the live log.

- **Wave 1 remainder (resume coordinator + W1/W2, 6–7 Dec):** #83 TQ-P10+QVV-P1
  (`6d514f26`), #89 GX-P1+Q1–Q3 (`fcf54f13`), #90 D3 spec (`cbc76240`),
  #91 closed unmerged (superseded by #83; branch pruned), #93 S13 spec
  (`cc600f27`), #95 LA-P2 (`37959082`), #96 LC-P1 (`da886df7`), #97
  Q4/Q5/Q6 specs (`deb81611`), #98 handbook index conformed to the raw
  union (`b567d13`, Glenn's call), #86 TQ-P1 Robolectric spike
  (`57fef990` — verdict doc now records PASS, correcting #78's
  Room 2.6.1 FAIL), #87 MC-2 envelope (`fdb13397`), #92 R1+R6
  (`4850649f`), #94 PF-2 (`94a417ee`).
- **Staged pushes (W3, 6–7 Dec):** #99 LC-P9 pyphen election LGPL-2.1-or-later
  (`08a38671`, recommendation adopted), #101 PB-P2 release.yml spec
  (`cff36862`), #102 OE-P5 (`df6a2377`), #103 MB-P3 (`eeedefb3`),
  #104 OE-P1 spec + MB-P7 (`23e132bf`), #105 MB-P1 (`114840e9`),
  #106 MB-P2 (`0c7ed536`), #107 R2 StrictMode/trim/LeakCanary
  (`15764aa7`).
- **Build wave (B1/B1b, B2/B2b, B3, 6–7 Dec):** #108 S1 (`a85237c2`), #109 PF-3
  (`141be791`), #110 MC-5 design doc (`1924207d`), #111 R3 spec
  (`27c5b369`), #112 P13 spec (`dc3faf25`), #113 PF-8 (`57e8172e`),
  #114 P15 note (`6967fe06`), #115 R4 runbook (`98e7eb66`), #116 SW-l2
  (`f3928f3f`), #117 MM-P1 (`87c73c88`), #118 AU-P1/P15 (`038652c6`),
  #119 BG-P2 evaluation (`a5f59626`), #120 SW-k5 (`232d5ca9`), #121
  BG-P6 (`e0f2ee21`), #122 P10 (`2bd5d649`), #123 PF-4 (`7c5da7d6`),
  #124 BG-P5 (`88a37515`), #125 PF-6 (`39c904f1`), #126 PF-9
  (`076b97f2`), #127 AU-P2 (`e34d1030`), #128 BG-P1 (`5a64f191`),
  #129 SW-D2 (`a4bce729`), #130 P4 (`c01ccbd4`), #131 PF-7
  (`9da7655e`), #132 S2 (`723e422d`), #133 S3 (`ccac982a`), #134 R8
  (`2860ef57`), #135 S4 (`27de9034`), #136 S5 (`d0058731`), #137 S6
  (`c9d26f79`), #138 BG-P3 (`7b43e254`), #139 PF-5 (`eb34b4f7`),
  #140 S7 (`70c994ef`), #141 S9 (`cbccd0d5`), #142 S12 (`62cd55cd`),
  #143 R7 (`b42c8b91`), #146 P5 (`afe9d891`), #148 P11 (`30290b56`),
  #149 P7 (`0811d14a`), #150 MC-3 (`3c24414c`), #151 MC-6 (`9fda1fa2`),
  #152 MC-4 (`a9bcdf37`), #153 MC-9 (`3d4f32d8`), #154 MC-8
  (`97942132`), #155 P9 first half (`b69454e2`), #156 P12 Turbine
  (`1f78dccf`).
- **Outside this reconciliation (Glenn / another chat):** #144 GGUF
  shared-store parent → internal-storage root (`40d20500`), #147
  revert to Documents (`7db32d48`, canonical per Glenn's reversal);
  shared GGUF store is Documents/.Sovereign_GGUFs.
- **Handbooks + pins (8 Dec):** #175 Expressive Neural TTS 10-pack
  (`a65c6edc`), #176 Python & API 4-pack (`cec198ac`), #177 Gradle/NDK
  pins (`eb4b7a7a`), #178 Python 10-pack swap, 4-pack removed
  (`efb3940d` — second complete file on Drive is an earlier variant,
  redundant, stays on Drive only).
- **Fleet-order Turn 1 (8 Dec):** #174 splash Layers 1+2 (`9bf9d50e`
  — red CI was the ModelDownloadManagerTest cancel-race flake, re-ran
  failed jobs once, green), #179 4-file root foundation
  soul/intent/memory/brain (`767e95f3`, 553 lines), #180 Python Stdlib
  CLI & Subprocess 10-pack (`06cd7b06`, Brain verdict NEED-NEW,
  hash-verified).
- **Fleet-order Turn 2 (8 Dec):** #183 SE-P2 spec, CMake half landed
  (`c7a6215e`), #181 llama.cpp pinned by full commit SHA b1b770d9
  (`461298e5`), #182 cloud max_tokens 192 (`2d9ca502`), #184 GX-P2 /
  GX-M9 decoder correction folded into CONTRIBUTING (`1b819719`),
  #185 C2 bulk-backlog triage, 342 rows in 23 batches (`89022d89`),
  #188 push_model staged copy 0600 (`ff89a4c4`), #189 PRAGMA optimize
  planner-stats test (`b6b31158` — the code fix was already on main;
  test-only PR), #191 REPO_STATE refresh to b6b31158 (`7c5e9e2c`).
- **Between turns (parent):** #190 T1-1 + T1-8 OkHttp pinning
  (MODERN_TLS + SPKI) + product User-Agent (`850ed573`).
- **Fleet-order Turn 3 (8 Dec) — 19 merges:** #192 SE-P2 spec one-liner,
  SHA pin recorded as landed in #181 (`4500c5e5`); #186 JVM shuffle
  spec S12 (`fa3a5577`); #187 DataStore migration + https
  (`670d57d2` — took a v2 fix: drop the settings file from
  FileStorage's `activeFiles` set under its own lock before nulling
  the singleton); #193 C2-B03 LexiconRepository read-path
  (`707c4bee`); #194 C2-B10 graphics/audio chunk 1 (`bd2a21b8`);
  #195 C2-B02 build_lexicon.py hardening (`8cf3aae0`); #196 C2-B14
  perf/mcp chunk 1 (`5ef7dc1f`); #197 C2-B04 schema shape
  (`978b5848`); #199 C2-B06 docs corrections (`d40644af`); #200
  C2-B12 qa chunk 1 (`e35128bb`); #201 C2-B17 e-kg-sql chunk 2
  (`5ad81aae` — Kotlin plan test removed, plan pinned in Python:
  EXPLAIN QUERY PLAN is unreliable under Robolectric); #202 C2-B15
  perf/mcp chunk 2 (`92838b98`); #203 C2-B13 qa chunk 2
  (`4166070f`); #204 C2-B16 e-kg-sql chunk 1 (`5ecdbeae`); #205
  C2-B18 git/playbilling chunk 1 (`905f9173`); #218 C2-B19
  security/localai chunk 1 (`adadbf7d`); #219 C2-B20
  security/localai chunk 2 (`23901847`); #220 C2-B21 docpub/osint
  chunk 1 (`abc0a652`); #221 C2-B09 mic FGS + lyric flush
  (`13974274` — mic FGS behaviour is device-gated: CI compiles it,
  backgrounded-capture survival needs a Moto G leg).
- **Fleet-order Turn 4 (8 Dec) — 8 merges:** #217 documentfile
  1.0.1→1.1.0 (`27c257d5`); #214 core-splashscreen 1.0.1→1.2.0
  (`5a128fdb`); #216 coroutines 1.9.0→1.11.0 (`32e05a1e`); #222
  REPO_STATE refresh to 13974274 (`ffb69e27`); #225 audits #24–#30
  README corrections — stale claims + FL-P11 cross-refs (`83c5c929`);
  #226 QV-P4 test-data builders, shared LexiconTestFixtures
  (`5875695e`); #224 cancel-race fix — Cancelled made terminal,
  synchronous engine stop on cancel + commit gate (`4331b410`); #208
  C2-B22 licensing + multimedia chunk 1, rebased onto main 4331b410
  (`d60d97ad` — rebase resolved one adjacent-line conflict in
  build_lexicon.py as the verbatim union; CI 48084352529 green first
  try on the rebased head). Dependabot 3 merged / 9 held / 0
  blind-merged at Turn-4 end. The cancel race that forced re-runs
  across Turns 1–3 is FIXED by #224 (see below); residuals for the
  laptop crew: Lexicon pause() startup race, cancel during the single
  renameTo syscall, pre-cancel commit via reattach observer, one mark
  leak.
- **Post-Turn-5 session (8–12 Dec):** #228 CI Python 3.11→3.12 + #210
  numpy 2.5.5 merged; #230 Logseq backlinks (L3); #233 splash-theme
  revert; #234 license attributions; #232 H7 `android-build-and-lint`
  job (assembleDebug incl. native CMake/llama.cpp FetchContent build,
  lintDebug, assembleDebugAndroidTest, lint artifact upload) — its
  local pre-flight immediately found two real breakages unit-test-only
  CI had merged green: `CMakeLists.txt` unparseable since the LC-P7
  SPDX sweep (#88, `//` comments) and 6 lint errors (fixed:
  RUN_USER_INITIATED_JOBS, `tools:targetApi`, targeted NewApi
  suppressions); #235 download cancel-intent residuals (lexicon
  pausePending, adopt stop gate, move-window recheck, install-phase
  checkActive gates, reattach tracking, stop-mark leak); #236
  SharedGgufStore staged publish + capped index reads + writeIndex
  restore; #237 mic FGS REMOVED under ratified foreground-only scope
  (P15 note addendum — the service leaked after every turn and
  `onPause` defeated it anyway); #238/#240 CI flake hardening
  (awaitTerminal 5s→30s; Robolectric android-all pre-warm via the
  Google Maven mirror after repo1 HTTP 429 killed a main run); #239
  lexicon scan batch (indexed fan-out range net replacing the
  UPPER-LIKE scan, clamped limits, quarantine `invalidateLocked`, NFC
  gaps across app/Studio/ETL); #231 Windows parity (engine
  `Files.move` replace, ETL utf-8 + close-before-unlink in prod
  builders, Room `schemas/1.json` committed — identity hash
  `99fdb916…` identical to Dec 5 across the Room 2.6.1→2.8.5 bump);
  #241 studio PRAGMA callback crash-loop found by WO-3 device
  verification (execSQL on row-returning pragmas; Robolectric shadows
  masked it) — first device installs of post-Dec-5 code: Moto + BLU
  launch/splash/backlinks/voice/settings/download end-to-end verified,
  all user data preserved (BLU lexicon now Slim 175,679 words via the
  download smoke test).
- **Decision grill (12 Dec 2026, Glenn):** 15 calls recorded in
  `docs/decisions/grill-decisions-2026-12-12.md` — LC-D1 PRO shelved
  (catalog kept, `offered=false`, never offered in-app); GGUF catalog
  canonical (spec §1 loses); D3/LV-P1 mandatory at first release;
  D5 assume CC-BY-SA binds the derived lexicon; R2 release engine on
  stop (lazy reload); lexicon callTimeout stays none, model client
  gets one + device verification; BG-D1 keep resumable engine; BG-P6
  reboot-survival leg on Moto; signing via GitHub Secrets + Play upload
  keystore; PB-P2 spec'd release gate adopted; AGP 9.x/Gradle 9.6 in
  the next spare cycle (dedicated WO); S12 Route A shuffle; KG D1
  sqlite-vec adopted as a spike-first WO; SE-M3 key-custody design
  first (build deferred); KG-M8 cap 1.2 GB expanded full; SE-T2 D7
  explicitly deferred/closed; D11 free + donations (no billing
  surface); device legs one Moto session per group, WO-driven.
- **Turn 3, verified already-closed / no-PR (no PR):** B08 (0 rows
  buildable; 15 closed on live main) and B11 (0 rows buildable; 6
  closed; GX-m15 16 KB gate wiring is B05, workflow-scope). B01
  handbook-notes done as Drive-side edits, no PR.
- **Turn 3, not placeable as specified:** T1-7 callTimeout — the live
  download clients live in HttpClients.kt (R1 consolidation); the
  lexicon no-callTimeout is a deliberate documented decision
  (reversing it is Glenn's call); the model-client callTimeout was
  declined by the W1 worker (interplay with DownloadRetryPolicy stall
  accounting unverifiable from the VM).
- **C2 bulk backlog — program closed except one PR:** 342 rows →
  17 batch PRs merged, B08/B11 legitimately no-PR, #198 open
  unbuildable, #208 merged in Turn 4 (see Turn-4 table above).
  B05 (ci.yml, 31 rows) is workflow-scope — Glenn's browser/laptop
  apply, not a VM PR.

## Current pins (verified on live main 006e3306, 12 Dec 2026)
- Room **2.8.5**, Kotlin **2.2.10**, KSP **2.2.10-2.0.2**,
  AGP **9.5.3**, Gradle **9.9.4**, Compose BOM **2025.01.00**, NDK **27.0.12077973**,
  coroutines **1.11.0** (bumped 1.9.0→1.11.0 by #216, Turn 4),
  `versionName` **0.2.0-alpha**, targetSdk 35, minSdk 26, versionCode 1
  (`android/gradle/libs.versions.toml`, `android/app/build.gradle.kts`).
- `docs/handbooks/` holds **26 PDFs + README.md** (27 files, verified
  via the live tree).
  llama.cpp pinned by full commit SHA `b1b770d90d94cad9e9ea5b993bdbc383a522fb28`
  (`CMakeLists.txt:19`); fetch-shape proof is the laptop assembleDebug leg.
- `android/app/schemas/1.json` COMMITTED on main since #231 (identity hash
  `99fdb9161e89dd9578c7c2027e68ef65` at `006e3306` — identical to the Dec 5
  generated hash across the Room 2.6.1→2.8.5 bump; K6 commit half done,
  MigrationTestHelper/upgrade test still owed before any v2 bump).
- Main still NOT branch-protected (404, verified live 8 Dec 2026).
- GGUF canonical: Documents/.Sovereign_GGUFs (verified Turn 1, no drift,
  D1–D14 all spot-checked). Open decision: catalog still lists Qwen2.5
  tiers (LITE 0.5B / BALANCED 1.5B / PRO 3B) while spec §1 says
  Qwen3.5-0.8B + LFM3-1.7B only, no 3B — options: keep catalog +
  clarify §1 / swap catalog (needs verified URLs + SHA pins) / keep
  catalog but never offer PRO; recommendation 1 or 3.
- **Brain re-check (Turn 4, verified live 8 Dec):**
  NEEDS-UPDATE, zero placements. Drive 65 items = 64 sets + 1 zip,
  byte-identical to Turn 1. 38 Drive sets not on main; none belongs.
  LX-5 pins closed (see above). LX-4a CI half still open (ci.yml now also runs `android-build-and-lint` since #232 but still no `check_16kb` step; workflow-scope). QA D15 ledger adopted as spec in
  `docs/qa/README.md`, still unpopulated (`docs/qa/runs/` holds only
  `.gitkeep`). Local AI book still stale, held (Ollama 11434 vs 11450,
  nomic 384d vs 768d, n_threads 4 vs 2; no corrected version on Drive).
  Testing/QA v1.2 still stale, held (prescribes the single
  accumulating `device_results.json`, superseded by D15; no v1.3 on
  Drive). Top recommendations: Drive rebuilds of Local AI and
  Testing/QA, then re-place; LX-4a `check_16kb` CI step via browser.
- **Top CI blocker — RESOLVED in Turn 4:** the
  ModelDownloadManagerTest / LexiconDownloadManagerTest cancel race —
  the post-sleep stability re-check (ModelDownloadManagerTest.kt:791)
  where an arriving response resurrects the download out of
  Cancelled — is FIXED by #224 (4331b410, merged Turn 4): synchronous
  engine stop checked in commit() before verify and before renameTo,
  durable stop marks cleared only by explicit restart, onRowReady
  callback + cancelPending flag, sleep-free regression test. It had
  forced re-runs on #174, #186, #187, #190, #194, #197, #200, #203,
  #205, and #208. Residuals for the laptop crew: Lexicon pause()
  startup race, cancel during the single renameTo syscall, pre-cancel
  commit via reattach observer, one mark leak.

## Open pull requests: 2 (verified live 12 Dec 2026)
| PR | What | State |
|----|------|-------|
| #223 | Spec: Robolectric-safe approach for X-m16 startup persona I/O off Main (decision-grade) | Draft, head `a0220e9e`. Root cause corrected: file race, not Robolectric incompatibility (sweepStaleTempFiles deletes persona/*.tmp mid-atomicWrite → NoSuchFileException → onCreate throws). The 8 Dec audit proved the non-deferred main path never hits it today (sweep runs sequentially before first store touch) — the hazard is latent if deferred construction lands without removing the sweep. Options A lazy-after-startup holder, B remove the race + re-apply deferred pattern RECOMMENDED, C measure and close. Glenn's call. NOT merged. |
| #100 | LV-P1 license & SBOM gate (staging doc) | Draft, head `2714b7df`. CI green on head at last check; gated on Glenn's D3 call (adoption order) + browser/laptop apply of the workflow file. Do not touch. |

Closed since Turn 5: #215 merged (benchmark 1.5.0); Dependabot
#206/#207/#209/#211/#213 merged 8 Dec (after branch updates; #211 needed a
local ci.yml conflict resolution), #210 merged behind #228's Python 3.12
bump, #212 closed-deferred (AGP 9.x/Gradle 9.6 → dedicated major-upgrade
PR); #198 closed 12 Dec (broken deferred pattern, superseded by #223);
#165 closed 12 Dec (superseded by main REPO_STATE refreshes). Merged
8–12 Dec also: #228, #230, #232, #233, #234, #235, #236, #237, #238, #239,
#240, #241 (see Post-Turn-5 session above).

## Open issues: 0
No open issues (verified live — the issues endpoint returns only the
open PRs, no non-PR issues).

## What remains (pointers, not a re-audit)
- **Glenn's decisions (no recommendation on record unless noted):**
  LC-D1 DECIDED 12 Dec: PRO shelved (offered=false), catalog kept; D3 DECIDED: LV-P1 gate mandatory at first release (advisory until then); OE-D5
  phonetics-dedupe rebuild/re-release (Option A recommended); R2
  onStop-release of the GGUF engine (Option A recommended); BG-D1 DECIDED: keep resumable engine; BG-P6 DECIDED: reboot-survival leg on Moto (WO); SE-T2 D7 DECIDED: explicitly deferred/closed;
  MM-P1 ratification (AU-P1 DONE: foreground-only ratified, mic FGS removed #237); GGUF catalog DECIDED canonical (spec §1 loses); lexicon callTimeout DECIDED keep-none; model callTimeout DECIDED add + device-verify; JVM shuffle DECIDED Route A; D2 signing DECIDED GitHub Secrets + Play upload keystore; D5 DECIDED assume share-alike binds (no counsel); D8 AboutLibraries order; D10 SBOM-per-release (mandatory at first release per D3); D11 DECIDED free + donations (PB-P9/P10 stay gated); KG D1 DECIDED adopt-as-spike;
  SW-D1/D2/D3, OE-M3, R6, S7, MC-9, P13, R3
  (ratify only, built); PF-M11 onStop release (R2 spec — Glenn's
  decision); D3 Room migration infra for the NEXT version bump (v1 schema JSON committed #231, hash unchanged across Room 2.6.1→2.8.5; MigrationTestHelper/upgrade test still owed); KG-M8 DECIDED 1.2 GB expanded-full cap; SE-M3 DECIDED design-first (custody doc before any SQLCipher build); PB-P2 DECIDED adopt spec'd gate (release.yml WO); PB-D1/PB-D2/PB-D4; AGP 9.x DECIDED next spare cycle (dedicated WO, #212 closed-deferred). R2 DECIDED release-on-stop (lazy reload).
- **Post-Turn-5 queue status (12 Dec):** DONE — #215 merged; Dependabot
  #206–#213 resolved (#210 behind #228's Python 3.12; #212
  closed-deferred); #198/#165 closed as superseded. Remaining:
  WO-5 X-m16 (Glenn's pick from #223; spec recommends Option B);
  WO-6 OE-D5 DONE (#244/#245, assets re-pinned); WO-7 workflow applies DONE (#246); macrobenchmark 1.5 migration DONE (#247); decision grill DONE (docs/decisions/grill-decisions-2026-12-12.md). Unblocked next WOs: R2 onStop release, model callTimeout + device leg, signing/release.yml, AGP 9 dedicated upgrade, S12 shuffle, sqlite-vec spike, SE-M3 custody design, remaining device legs. Audits #24–#30
  sweep DONE in Turn 4 (#225; #25 BU-M1 still open; #29 4 items moot —
  D15 resolved by #83's Phase 3 override, do not relitigate; Tier-3
  specs in turn-4/audits-24-30/TRIAGE-24-30.md).
- **Laptop / local-model spec:** `audit-2026-12-04/laptop-reconciliation-spec-2026-12-05.md`
  §10 (7 Dec 2026 addendum) — device legs, laptop-only builds, and
  workflow applies. Device legs scheduling DECIDED 12 Dec (one Moto session per group, WO-driven; BG-P6 reboot leg included). Done: #58 §2.1 native assemble/device check (H7 #232 +
  WO-3 device verification 12 Dec), K6 `schemas/1.json` commit (#231)
  + Moto G PRAGMA read (WO-3 — found and fixed the studio PRAGMA
  crash-loop #241), mic FGS leg MOOT (service removed #237). Still
  open: GGUF D1–D9, AU-P2 legs, BG-P1 shedding ladder, BG-P3 device
  leg, S9 first smoke.sh + am-kill runs. 
  Workflow applies remaining (Glenn's browser / workflow-scoped token, or
  an authorized PR per the H7 precedent): the GC-P1 trigger fix
  (`docs/specs/gc-p1-ci-trigger.patch`, applies cleanly), the weekly
  asset-pin check from the untracked `.github/workflows/ci-workflow.patch`
  (its assemble/lint half was subsumed by H7 #232), the SE-P2 16 KB
  readelf gate (LX-4a CI half), the B05 ci.yml remainder (31 rows), and
  GX-m15 16 KB gate wiring.
- **Next wave's backlog:** the C2 bulk backlog (342 rows, 128 major /
  209 minor / 5 process) grouped into 20 file-first batch PRs in
  `docs/triage/c2-bulk-backlog-2026-12-08.md`; the W4
  re-verification queue
  (`~/workspace/lexiforge-p3/recon-2026-12-06/w4-reverification/REVERIFICATION-QUEUE.md`,
  624 lines) is the source. Audits #24–#30 were not individually
  re-verified. `etl/test_query_plans.py` SQL snapshots omit KG-P1's
  `path`/`instr()` cycle guard by design (header says so).
