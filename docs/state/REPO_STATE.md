# REPO_STATE — Sovereign-LexiForge (updated 7 Dec 2026, handoff refresh)

Offline Android etymology app (Kotlin, GGUF local-AI engine, ETL-built
lexicon). State as of 7 Dec 2026, after the full recursive reconciliation
(Glenn, 6 Dec ~18:30 CST: "fully reconcile, fix as much as you can, merge
green PRs, spec the rest; code work, not docs-only"), the GGUF hardened
path + D14 + Compose handbook merges, and the first REA auto-copy merges
(#160/#161).

## Head
- **Main:** `37f9cd65` — "REA W5: Wikipedia article load state for the
  word dossier (#160)" (7 Dec 2026, ~18:48 CST).
- **Default branch:** `main`. Main CI (etl-tests + android-unit-tests)
  run 47958468638 in progress on this head at handoff time (conclusion
  null); last green main CI was run 47944173713 on `83246c76`.

## Reconciliation run (6–7 Dec 2026, under the standing mandate)
Main `b567d13` → `37f9cd65`. All merges CI-green on the PR head and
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
- **After the reconciliation (7 Dec 2026, this handoff's refresh):**
  #157 REPO_STATE refresh (`0a57ee49`), #158 GGUF hardened status quo
  D9–D13 (`708d2f90`), #159 D14 missing-model scan + 2× free-space
  gate (`42a6aff3`), #145 Jetpack Compose 10-Pack Masterbook
  (`83246c76`), #161 REA W3 Wikipedia save-queue (`2cae559f`),
  #160 REA W5 Wikipedia article load state (`37f9cd65`).

## Current pins (verified on main 83246c76; unchanged by #160/#161, which touch only Studio/dossier code)
- Room **2.8.5**, Kotlin **2.2.10**, KSP **2.2.10-2.0.2**,
  `versionName` **0.2.0-alpha**, targetSdk 35, minSdk 26.
- `docs/handbooks/README.md` now 22 `##` sections (21 from PR #98 +
  Compose, PR #145). Correction to the prior REPO_STATE: no literal
  'FLV-P1' marker string exists in the README (0 'FLV' hits on live
  main, verified 7 Dec 2026) — the prior 'FLV-P1 markers intact' claim
  does not verify. FLV-P1 itself (the PAD-numbers fix) was merged as
  PR #55; the Flutter Play Billing v1.1 book is placed as 1 of the 22
  sections.
- `android/app/schemas/1.json` still does NOT exist on main
  (exportSchema=true is on; K6 laptop step open).
- Main still NOT branch-protected (404 re-verified 7 Dec 2026).

## Open pull requests: 3 — all DRAFT
| PR | What | State |
|----|------|-------|
| #100 | LV-P1 license & SBOM gate (staging doc) | CI green on head `2714b7df`; gated on Glenn's D3 call (adoption order) + browser/laptop apply of the workflow file |
| #162 | search(Q4): cheapest-token-first multi-word search (QuickDic design, FTS5 adaptation) | Draft, head `f78fa7e3`; CI RED on head (android-unit-tests failure, etl-tests success) |
| #163 | REA W4: Studio list ordering — default sticky, accent-insensitive sort, touch (Wikipedia) | Draft, head `d4addd7d`; CI RED on head (android-unit-tests failure, etl-tests success); MERGEABLE/UNSTABLE |

## Open issues: 0
No open issues.

## REA (7 Dec 2026)
- Pass 1 (top 10 + first pass on PocketPal / Aard 2 / Dicio) and pass 2
  (top 12 deep, decomp ledger for Obsidian 1.15.1 + WordWeb 6.14) are
  complete; reports in `docs/state/` (this handoff). Nothing was copied
  into the repo by either pass.
- Auto-copy (Glenn, 7 Dec ~14:37 CST) is in flight: #161 (REA W3) and
  #160 (REA W5) MERGED 7 Dec ~18:48 CST; #162 (search Q4) and #163
  (REA W4) open, both CI red at handoff time. Permissive only,
  attribution kept; GPL/AGPL clean-room spec only; proprietary
  understanding-only. Green copies merge under the standing order
  (7 Dec ~17:17 CST).

## What remains (pointers, not a re-audit)
- **Glenn's decisions (no recommendation on record):** LC-D1 PRO tier
  disposition (most consequential — gates LC-P2 and any commercial
  distribution); D3 LV-P1 adoption order; OE-D5 phonetics-dedupe
  rebuild/re-release (Option A recommended); R2 onStop-release of the
  GGUF engine (Option A recommended); BG-D1 vehicle pick (evaluation
  recommends UDT); BG-P6 durable half (K6 gate + reboot-survival call);
  SE-T2 D7 (commission a fresh SE-T2 track or explicitly defer —
  never re-create the removed track); MM-P1 + AU-P1 ratification.
- **Decided since the last refresh:** scan-in-place GGUF picker CLOSED
  (Glenn, 7 Dec ~16:44 CST — keep the shared folder; PR #158 stands).
  Spec values Glenn can change: 30-day stale lease (D13), 2× download
  free-space gate (D6/D14).
- **Laptop / local-model spec:** `docs/state/laptop-reconciliation-spec-2026-12-05.md`
  §10 (7 Dec 2026 addendum) — device legs, laptop-only builds, and
  workflow applies. Device legs include GGUF D1–D9 + T1/T2/T7, #58 §2.1
  native assemble/device check, K6 `schemas/1.json` commit + Moto G
  PRAGMA read, AU-P2 legs, BG-P1 shedding ladder, BG-P3 device leg, S9
  first smoke.sh + am-kill runs.
- **Next wave's backlog:** the deep-audit standing-findings long tail
  (W4 re-verification queue, 624 lines; 345 open minors in scope C2 +
  66 open plans in §5, all with file:line evidence on main `b567d13`).
  The queue lives in the workspace
  (`~/workspace/lexiforge-p3/recon-2026-12-06/w4-reverification/REVERIFICATION-QUEUE.md`)
  and is NOT placed in this handoff (192 KB, evidence on a stale main —
  re-read against current main before acting). Audits #24–#30 were not
  individually re-verified in this run. `etl/push_model.py:178` has
  the same `chmod 666` defect class SW-l2 fixed in `push_lexicon.py`.
- **Known staleness:** `etl/test_query_plans.py` SQL snapshots omit
  KG-P1's `path`/`instr()` cycle guard (header says so); syncing is
  optional future work. The 7 Dec sweep (`docs/state/sweep-2026-12-07.md`)
  audited main `0a57ee49` — 5 merges behind this head (#158, #159,
  #145, #161, #160); re-check its findings LX-1..LX-6 against current
  main before acting on them.

## State handoff (this file's provenance)
Refreshed 7 Dec 2026 ~18:50 CST as part of the fleet state handoff
(Glenn, 7 Dec ~18:18 CST). Placed as `docs/state/REPO_STATE.md` in a
draft PR (do not merge) alongside the laptop spec, the deep audit, the
7 Dec sweep, the REA reports, and the GGUF completion notes. The
previous in-repo `docs/REPO_STATE.md` named main `1f78dccf` (6 commits
behind this head: #157, #158, #159, #145, #161, #160). No overlay
files exist for this repo.
