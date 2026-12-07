# REPO_STATE — Sovereign-LexiForge (updated 7 Dec 2026)

Offline Android etymology app (Kotlin, GGUF local-AI engine, ETL-built
lexicon). State as of 7 Dec 2026, after the full recursive reconciliation
(Glenn, 6 Dec ~18:30 CST: "fully reconcile, fix as much as you can, merge
green PRs, spec the rest; code work, not docs-only").

## Head
- **Main:** `1f78dccf` — "Merge pull request #156 from
  GhostMan612/p12-turbine-flow-sequences" (7 Dec 2026, 00:30 CST).
- **Default branch:** `main`. Main CI (etl-tests + android-unit-tests)
  green on the head.

## Reconciliation run (6–7 Dec 2026, under the standing mandate)
Main `b567d13` → `1f78dccf`. All merges CI-green on the PR head and
MERGEABLE/CLEAN, squash-merged with expectedHeadSha pinned, branches
pruned after confirmation. Full ledger in the reconciliation handoff;
heads below are merge commits.

- **Wave 1 remainder (resume coordinator + W1/W2):** #83 TQ-P10+QVV-P1
  (`6d514f26`), #89 GX-P1+Q1–Q3 (`fcf54f13`), #90 D3 spec (`cbc76240`),
  #91 closed unmerged (superseded by #83; branch pruned), #93 S13 spec
  (`cc600f27`), #95 LA-P2 (`37959082`), #96 LC-P1 (`da886df7`), #97
  Q4/Q5/Q6 specs (`deb81611`), #98 handbook index conformed to the raw
  union (`b567d13`, Glenn's call), #86 TQ-P1 Robolectric spike
  (`57fef990` — verdict doc now records PASS, correcting #78's
  Room 2.6.1 FAIL), #87 MC-2 envelope (`fdb13397`), #92 R1+R6
  (`4850649f`), #94 PF-2 (`94a417ee`).
- **Staged pushes (W3):** #99 LC-P9 pyphen election LGPL-2.1-or-later
  (`08a38671`, recommendation adopted), #101 PB-P2 release.yml spec
  (`cff36862`), #102 OE-P5 (`df6a2377`), #103 MB-P3 (`eeedefb3`),
  #104 OE-P1 spec + MB-P7 (`23e132bf`), #105 MB-P1 (`114840e9`),
  #106 MB-P2 (`0c7ed536`), #107 R2 StrictMode/trim/LeakCanary
  (`15764aa7`).
- **Build wave (B1/B1b, B2/B2b, B3):** #108 S1 (`a85237c2`), #109 PF-3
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

## Current pins (verified on main)
- Room **2.8.5**, Kotlin **2.2.10**, KSP **2.2.10-2.0.2**,
  `versionName` **0.2.0-alpha**, targetSdk 35, minSdk 26.
- `docs/handbooks/README.md` conformed to the raw union (PR #98; 21
  `##` sections). FLV-P1 markers intact.
- `android/app/schemas/1.json` still does NOT exist on main
  (exportSchema=true is on; K6 laptop step open).
- Main still NOT branch-protected (404 re-verified 7 Dec 2026).

## Open pull requests: 2 — both DRAFT
| PR | What | State |
|----|------|-------|
| #100 | LV-P1 license & SBOM gate (staging doc) | CI green on head `2714b7df`; gated on Glenn's D3 call (adoption order) + browser/laptop apply of the workflow file |
| #145 | Jetpack Compose 10-Pack Masterbook (handbook placement) | Open draft, another chat's work |

## Open issues: 0
No open issues.

## What remains (pointers, not a re-audit)
- **Glenn's decisions (no recommendation on record):** LC-D1 PRO tier
  disposition (most consequential — gates LC-P2 and any commercial
  distribution); D3 LV-P1 adoption order; OE-D5 phonetics-dedupe
  rebuild/re-release (Option A recommended); R2 onStop-release of the
  GGUF engine (Option A recommended); BG-D1 vehicle pick (evaluation
  recommends UDT); BG-P6 durable half (K6 gate + reboot-survival call);
  SE-T2 D7 (commission a fresh SE-T2 track or explicitly defer —
  never re-create the removed track); MM-P1 + AU-P1 ratification.
- **Laptop / local-model spec:** `audit-2026-12-04/laptop-reconciliation-spec-2026-12-05.md`
  §10 (7 Dec 2026 addendum) — device legs, laptop-only builds, and
  workflow applies. Device legs include GGUF D1–D9, #58 §2.1 native
  assemble/device check, K6 `schemas/1.json` commit + Moto G PRAGMA
  read, AU-P2 legs, BG-P1 shedding ladder, BG-P3 device leg, S9 first
  smoke.sh + am-kill runs.
- **Next wave's backlog:** the deep-audit standing-findings long tail
  (W4 re-verification queue,
  `~/workspace/lexiforge-p3/recon-2026-12-06/w4-reverification/REVERIFICATION-QUEUE.md`,
  624 lines; 345 open minors in scope C2 + 66 open plans in §5, all
  with file:line evidence on main `b567d13`). Audits #24–#30 were not
  individually re-verified in this run. `etl/push_model.py:178` has
  the same `chmod 666` defect class SW-l2 fixed in `push_lexicon.py`.
- **Known staleness:** `etl/test_query_plans.py` SQL snapshots omit
  KG-P1's `path`/`instr()` cycle guard (header says so); syncing is
  optional future work.
