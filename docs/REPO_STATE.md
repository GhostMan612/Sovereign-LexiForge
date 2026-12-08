# REPO_STATE — Sovereign-LexiForge (updated 8 Dec 2026)

Offline Android etymology app (Kotlin, GGUF local-AI engine, ETL-built
lexicon). State as of 8 Dec 2026, after the fleet-order reconciliation
Turn 1 + Turn 2 (Glenn, 8 Dec ~02:18 CST: "fully reconcile, fix as much
as you can, merge green PRs, spec the rest; code work, not docs-only").

## Head
- **Main:** `b6b31158` — "Merge pull request #189 from
  GhostMan612/t1-9-pf-m12-finalize-planner-stats-test" (8 Dec 2026,
  ~04:10 CST).
- **Default branch:** `main`. Main CI (etl-tests + android-unit-tests)
  green on the head.

## Reconciliation runs (6–8 Dec 2026, under the standing mandate)
Main `b567d13` → `1f78dccf` (6–7 Dec) → `efb3940d` (#178 Python 10-pack
swap) → `06cd7b06` (Turn 1) → `b6b31158` (Turn 2). All merges CI-green
on the PR head and MERGEABLE/CLEAN, squash-merged with the head pinned,
branches pruned after confirmation. Heads below are merge commits.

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
  test-only PR).
- **Turn 2, verified already-closed on live main (no PR):** T1-6
  atomic move (installBundledSeed already uses Files.move
  ATOMIC_MOVE + validation; moveAtomically helper exists); T2-5
  test_query_plans header already records the KG-P1 omission by
  design.
- **Turn 2, not placeable as specified:** T1-7 callTimeout — the live
  download clients live in HttpClients.kt (R1 consolidation); the
  lexicon no-callTimeout is a deliberate documented decision
  (reversing it is Glenn's call); the model-client callTimeout was
  declined by the W1 worker (interplay with DownloadRetryPolicy stall
  accounting unverifiable from the VM).

## Current pins (verified on main)
- Room **2.8.5**, Kotlin **2.2.10**, KSP **2.2.10-2.0.2**,
  AGP **8.7.3**, Compose BOM **2025.01.00**, NDK **27.0.12077973**,
  `versionName` **0.2.0-alpha**, targetSdk 35, minSdk 26.
- `docs/handbooks/` holds **26 PDFs + README.md** (27 files).
  llama.cpp pinned by full commit SHA `b1b770d90d94cad9e9ea5b993bdbc383a522fb28`
  (`CMakeLists.txt:19`); fetch-shape proof is the laptop assembleDebug leg.
- `android/app/schemas/1.json` still does NOT exist on main
  (exportSchema=true is on; K6 laptop step open).
- Main still NOT branch-protected (404 re-verified 7 Dec 2026).
- GGUF canonical: Documents/.Sovereign_GGUFs (verified Turn 1, no drift,
  D1–D14 all spot-checked). Open decision: catalog still lists Qwen2.5
  tiers (LITE 0.5B / BALANCED 1.5B / PRO 3B) while spec §1 says
  Qwen3.5-0.8B + LFM3-1.7B only, no 3B — options: keep catalog +
  clarify §1 / swap catalog (needs verified URLs + SHA pins) / keep
  catalog but never offer PRO; recommendation 1 or 3.

## Open pull requests: 5 — all DRAFT
| PR | What | State |
|----|------|-------|
| #190 | T1-1 + T1-8: pin shared OkHttpClient (MODERN_TLS + SPKI) + product User-Agent | RED — android-unit-tests 847 tests, 1 failed: new `HttpClientsTest > certificate pinning fails closed on a mismatched cert`. Real failure in the PR's own test, not a flake; fix owed (Turn 3) |
| #187 | T1-3 + T1-10: AiSettings on Preferences DataStore, https enforced in save path | RED — android-unit-tests 847 tests, 9 failed: 5 AiSettingsTest (migration) + 4 BackgroundThemeSettingsTest. Real failures in the PR's own tests, not a flake; fix owed (Turn 3) |
| #186 | T2-4: JVM test-shuffle spec (S12) — workflow step first, JUnit 5 only on evidence | RED on attempt 1 (Room DAO infra failures on a docs-only PR — flake); failed jobs re-run once, in progress at last check |
| #165 | docs(state): VM state handoff — REPO_STATE refresh + audit/REA/GGUF state | Draft, do NOT merge (explicit instruction); its snapshot is stale (base `37f9cd65`) |
| #100 | LV-P1 license & SBOM gate (staging doc) | CI green on head `2714b7df`; gated on Glenn's D3 call (adoption order) + browser/laptop apply of the workflow file |

## Open issues: 0
No open issues.

## What remains (pointers, not a re-audit)
- **Glenn's decisions (no recommendation on record unless noted):**
  LC-D1 PRO tier disposition (most consequential — gates LC-P2 and any
  commercial distribution); D3 LV-P1 adoption order; OE-D5
  phonetics-dedupe rebuild/re-release (Option A recommended); R2
  onStop-release of the GGUF engine (Option A recommended); BG-D1
  vehicle pick (evaluation recommends UDT); BG-P6 durable half (K6
  gate + reboot-survival call); SE-T2 D7 (commission a fresh SE-T2
  track or explicitly defer — never re-create the removed track);
  MM-P1 + AU-P1 ratification; GGUF catalog vs spec §1 (recommendation
  1 or 3, see above); lexicon no-callTimeout rationale (keep vs
  reverse); model-client callTimeout (one-liner if wanted, with
  DownloadRetryPolicy verification owed).
- **Turn 2 follow-ups (VM-doable, Turn 3):** fix #187 (DataStore
  migration test failures) and #190 (fails-closed pinning test);
  re-check #186 re-run and merge if green + clean; one-line SE-P2
  spec update recording the llama.cpp SHA pin as landed in #181
  (the #183 doc says it "did not land" — true of #79, stale after
  #181); C2 bulk backlog — 342 rows in 23 batches per
  `docs/triage/c2-bulk-backlog-2026-12-08.md` (the Turn-1 "~200+"
  estimate double-counted closes W4 had already recorded).
- **Laptop / local-model spec:** `audit-2026-12-04/laptop-reconciliation-spec-2026-12-05.md`
  §10 (7 Dec 2026 addendum) — device legs, laptop-only builds, and
  workflow applies. Device legs include GGUF D1–D9, #58 §2.1 native
  assemble/device check, K6 `schemas/1.json` commit + Moto G PRAGMA
  read, AU-P2 legs, BG-P1 shedding ladder, BG-P3 device leg, S9 first
  smoke.sh + am-kill runs. Workflow applies (Glenn's browser /
  workflow-scoped token) remain the single biggest unblocker,
  including the GC-P1 trigger fix and the SE-P2 16 KB readelf gate
  (LX-4a CI half).
- **Next wave's backlog:** the C2 bulk backlog (342 rows, 128 major /
  209 minor / 5 process) grouped into 20 file-first batch PRs in
  `docs/triage/c2-bulk-backlog-2026-12-08.md`; the W4
  re-verification queue
  (`~/workspace/lexiforge-p3/recon-2026-12-06/w4-reverification/REVERIFICATION-QUEUE.md`,
  624 lines) is the source. Audits #24–#30 were not individually
  re-verified. `etl/test_query_plans.py` SQL snapshots omit KG-P1's
  `path`/`instr()` cycle guard by design (header says so).
