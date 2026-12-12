<!-- Genesis: new file, 8 Dec 2026 — Sovereign-LexiForge repo-root cognitive file, 4-file protocol (Vision-Engine PR #47 pilot pattern). -->
# memory.md — Sovereign-LexiForge

**What this file is.** Sovereign-LexiForge's repo-root cognitive file
under the 4-file Cognitive Root Protocol. A compact snapshot of
verified state: main SHA, the merge wave, open decisions, hardware
quirks, post-mortems. Updated post-merge or on a milestone — not on
every PR. Distinct from the Codex Brain skill and from the
Drive/SQLite Codex store. If this file disagrees with a decision file
in `docs/decisions/`, the decision file's dated Glenn call wins.

**Snapshot date:** 8 Dec 2026. Main verified live ~02:33 CST.

**For changing state, read `docs/state/README.md`** (PR #165 —
draft, do not merge; its `REPO_STATE.md` names `37f9cd65`, stale)
and `docs/REPO_STATE.md` on main (names `1f78dccf`, stale — refresh
owed). Open-PR states, CI results, and the decision list go stale
within hours; they live there, not here. This file carries only the
slow-moving facts.

## Verified main

- Main: `efb3940d` — "docs(handbooks): replace Python 4-pack with
  10-pack (v1.1) (#178)", merged 8 Dec 2026 ~02:27 CST under the
  standing auto-merge order. Main CI green on the head.
- 554 paths on main (recursive API tree, 8 Dec 2026). 25 handbook
  PDFs + `README.md` (24 `##` sections).
- Pins verified live on main `efb3940d`
  (`android/gradle/libs.versions.toml`): Room **2.8.5**, Kotlin
  **2.2.10**, KSP **2.2.10-2.0.2**, AGP **9.5.3** (Gradle 9.9.4),
  Compose BOM
  **2025.01.00**; `versionName` **0.2.0-alpha**, targetSdk 35,
  minSdk 26 (per `docs/REPO_STATE.md` on main — re-verify before
  citing in a gate, it was verified on `83246c76`).
- `android/app/schemas/1.json` still does NOT exist on main
  (exportSchema=true is on; K6 laptop step open).
- Main still NOT branch-protected (404 re-verified 7 Dec 2026, per
  the #165 handoff — re-verify before citing).

## The merge wave (verified live 8 Dec 2026)

- **Reconciliation (6–7 Dec):** main `b567d13` → `1f78dccf`, ~70
  PRs (#83–#156): Wave 1 remainder, staged pushes W3, build wave
  B1/B1b/B2/B2b/B3. Full ledger in `docs/REPO_STATE.md` on main
  (stale head, ledger itself still accurate for that range).
- **Post-reconciliation (7–8 Dec):** #157 REPO_STATE refresh
  (`0a57ee49`); #158 GGUF hardened D9–D13 (`708d2f90`); #159 D14
  (`42a6aff3`); #145 Compose handbook (`83246c76`); #160 REA W5 +
  #161 REA W3; #162 search Q4; #163 REA W4; #164 REA W6; #166 REA
  Q1 QuickDic ETL; #167 search Q3; #168 search W7; #169 REA P4
  PocketPal; #170 REA Q5; #171–#173 REA W1/W2/W8; #175 TTS 10-Pack;
  #176 Python & API 4-Pack; #177 Gradle/NDK pins refresh (LX-5);
  #178 Python 10-Pack swap (v1.1).
- **GGUF reversal:** #144 moved the shared-store parent to
  internal-storage root (`40d20500`); #147 reverted to Documents
  (`7db32d48`) on Glenn's call, 6 Dec 2026.
- **Closed unmerged:** #91 (superseded by #83; branch pruned).
- Open PRs: #174 splash (mergeable, CI unstable), #165 state
  handoff (do not merge), #100 LV-P1 (mergeable clean, CI green,
  D3-gated). Open issues: 0.

## Test counts (UNVERIFIED — do not cite in a gate)

- No test counts were verified live for this snapshot. CI on main
  is two jobs (`etl-tests`, `android-unit-tests`, both success on
  `efb3940d`). Per-test totals, device evidence, and the Moto G
  smoke state live in `docs/qa/` and the laptop spec (§10, PR
  #165). Re-verify before citing any number.
- CI is Python + Android-unit only (`.github/workflows/ci.yml`).
  It never runs a device. A green CI run on a Kotlin PR proves the
  unit half only — the laptop Gradle/device gates are the
  acceptance authority for that code.

## Open audit items (Dec-4/5 program)

- Deep audit (5 Dec 2026): **0 blockers, 7 majors, 30 minors**
  (`docs/state/adversarial-deep-audit-2026-12-05.md`, PR #165).
- 7 Dec sweep: **0 BLOCKER / 1 MAJOR / 5 MINOR** (LX-1..LX-6),
  audited main `0a57ee49` — stale; re-check against current main
  before acting. LX-2 (Python API book missing) was open at sweep
  time; the Python 10-Pack has since landed (#178) — re-verify.
- W4 re-verification queue (624 lines, 345 open minors + 66 open
  plans, evidence on `b567d13`) lives in the workspace, not the
  repo. Audits #24–#30 were not individually re-verified in the
  7 Dec run.
- Known open defect class: `etl/push_model.py:178` has the same
  `chmod 666` defect class SW-l2 fixed in `push_lexicon.py`
  (per the #165 `REPO_STATE.md` — re-verify on current main).

## Hardware quirks

- **Moto G 5G (2025, Android 16 / SDK 36)** — the requirement
  device. README records the app verified on it (0.1.0-alpha);
  device legs still open: K6 `schemas/1.json` + PRAGMA read, S9
  first `smoke.sh` + am-kill runs, GGUF T1/T2/T7.
- **BLU B160V** is Vision-Engine's device; no LexiForge device
  evidence on it is on record here — do not claim it.
- **This VM has no Java/Android SDK and no device.** Gradle/device
  gates cannot run here. Flutter 3.47.7 exists on the VM but this
  repo is Kotlin, not Flutter — it is not the gate for this repo.
- `/tmp` on this VM is wiped mid-task and nearly full — keep working
  files under `~/workspace/`, never `/tmp`.

## Post-mortems (durable lessons, earned the hard way)

1. **Never chain a branch delete after a merge.** 4 Dec 2026: a
   failed draft-PR merge was followed by the chained delete, which
   removed the PR's head branch and auto-closed the PR. Prune only
   after confirming the merge succeeded, as a separate step.
2. **Never merge on a fabricated padded SHA.** Merges were attempted
   with invented `--match-head-commit` SHAs; GitHub rejected them.
   Copy SHAs verbatim from tool output only.
3. **A stale claim survives in `docs/REPO_STATE.md`.** The 7 Dec
   refresh claimed "FLV-P1 markers intact" in the handbook README;
   live verification found 0 'FLV' hits. The #165 handoff corrected
   it. A claim in a state file is not verified until checked
   against the live tree — re-verify, don't re-quote.
4. **Handbook PRs collide on `docs/handbooks/README.md`.** Only the
   first merges cleanly; the rest need rebase + cumulative README
   handling. That is the known pattern, not a new problem.
5. **Draft PRs cannot merge via the API.** Mark ready first
   (`gh pr ready N`), then squash-merge.
6. **The root GGUF path was merged, then reversed.** #144 moved the
   shared store to the storage root; Glenn reversed it (#147) the
   same day. A merged PR is not a settled decision until Glenn
   confirms it — and a reversal is a decision, not a revert to
   re-litigate.
7. **Workflow files cannot be placed from this VM.** The token
   404s/403s on `.github/workflows/*`. The M18 CI patch and the
   LV-P1 workflow are Glenn's browser/laptop applies.

## Decisions still Glenn's (do not settle in a PR body)

- **LC-D1** — PRO tier disposition (most consequential — gates
  LC-P2 and any commercial distribution).
- **D3** — LV-P1 adoption order (Atlas #10 vs LexiForge K2 vs
  HuntingDog). Gates PR #100.
- **OE-D5** — phonetics-dedupe rebuild/re-release (Option A
  recommended). **R2** — onStop-release of the GGUF engine
  (Option A recommended). **BG-D1** — vehicle pick (evaluation
  recommends UDT). **BG-P6** — durable half (K6 gate +
  reboot-survival call). **SE-T2 D7** — commission a fresh SE-T2
  track or explicitly defer (never re-create the removed track).
  **MM-P1 + AU-P1** — ratification.
- **Spec values Glenn can change:** 30-day stale lease (D13),
  2× download free-space gate (D6/D14).
- Full list with options: `docs/state/` laptop spec §10 (PR #165)
  and `docs/decisions/` on main.

## Standing rules (pointers, not copies)

- Shared GGUF store: `Documents/.Sovereign_GGUFs` via SAF, never
  storage root; scan-in-place closed. LexiForge has live GGUF
  surface (D9–D14 merged).
- Merge rule: green CI on the head + MERGEABLE/CLEAN, drafts ready
  first, squash-merge, prune after confirming, red stays open.
  Standing mandate (6 Dec ~10:29 CST): merge, fix all, fully
  implement real code work, keep repos updated always; spec what
  the VM cannot do — do not guess.
- QA D15: one JSON file per run, `docs/qa/runs/<date>_<sha>.json`.
- REA: permissive-only copies with attribution; GPL/AGPL
  clean-room spec only; no decompiled code in the repo, ever.
- Execution-risk flag: if any exec trips it, stop that action
  cleanly — no retry, no route-around — and report exactly what
  tripped and the resume point.
