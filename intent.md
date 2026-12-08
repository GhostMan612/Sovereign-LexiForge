<!-- Genesis: new file, 8 Dec 2026 — Sovereign-LexiForge repo-root cognitive file, 4-file protocol (Vision-Engine PR #47 pilot pattern). -->
# intent.md — Sovereign-LexiForge

**What this file is.** Sovereign-LexiForge's repo-root cognitive file
under the 4-file Cognitive Root Protocol. The north star, the locked
decisions, the active work, and the explicit non-goals. Updated per
milestone or Glenn decision lock; finished phases move to history, not
to the bin. Distinct from the Codex Brain skill and from the
Drive/SQLite Codex store. If this file disagrees with a decision file
in `docs/decisions/`, the decision file's dated Glenn call wins.

## North star

Finish the offline lexical studio. A word app an agent can verify
end to end: the lexicon builds deterministically from sources, search
is fast and correct on-device, the etymology graph traces real
ancestry, the GGUF engine answers grounded in the lexicon, and
nothing ships on a claim the gates did not prove.

## Where the product stands (verified live 8 Dec 2026 ~02:33 CST)

- Main: `efb3940d` — "docs(handbooks): replace Python 4-pack with
  10-pack (v1.1) (#178)". Main CI green on the head (`etl-tests` +
  `android-unit-tests`, both success).
- Reconciliation complete: main `b567d13` → `1f78dccf` (6–7 Dec, Glenn
  6 Dec ~18:30 CST: "fully reconcile, fix as much as you can, merge
  green PRs, spec the rest; code work, not docs-only"), then the
  post-reconciliation wave through #178.
- REA auto-copy landed (Glenn, 7 Dec ~14:37 CST): search Q1/Q3/Q4,
  W1–W8 (Wikipedia offline cache, dossier Section model, load state,
  save-queue, list ordering, offline-availability predicate), P4
  PocketPal resumable downloads, Q5 QuickDic download hardening —
  merged as #160–#173. Permissive only, attribution kept.
- GGUF hardened path (D9–D13, #158) + D14 missing-model scan + 2×
  free-space gate (#159) merged. Scan-in-place closed (Glenn, 7 Dec
  ~16:44 CST).
- Handbooks: 25 PDFs on main, 24 `##` sections in
  `docs/handbooks/README.md` (the Android Graphics section covers
  two books). Latest: Python & API 10-Pack (#178), Expressive Neural
  TTS 10-Pack (#175), Jetpack Compose 10-Pack (#145).
- Open PRs (3, all drafts — do not touch without a fresh live check):
  #174 splash layers 1+2 (mergeable, CI unstable — `android-unit-
  tests` queued at check time); #165 state handoff (DO NOT MERGE —
  snapshot for laptop agents, base `37f9cd65` stale); #100 LV-P1
  license & SBOM gate staging doc (mergeable clean, CI green, gated
  on Glenn's D3 call).
- `docs/REPO_STATE.md` on main is STALE: it names `1f78dccf` (7 Dec);
  live main is `efb3940d`. Refresh owed. `docs/state/` lives only on
  PR #165's branch (do not merge) — its `REPO_STATE.md` names
  `37f9cd65`, also stale now.

## Locked decisions

- **GGUF store — `Documents/.Sovereign_GGUFs` via SAF, never storage
  root.** Canonical for ALL Sovereign Android apps (Glenn, 6 Dec
  2026, reversal #147; re-confirmed by the scan-in-place closure,
  7 Dec ~16:44 CST). LexiForge has live GGUF surface; the rule is
  active here, not recorded-for-later.
- **QA D15 — one JSON file per QA run** at
  `docs/qa/runs/<date>_<sha>.json`; status `pass | fail | flaky |
  quarantined`. Settled by Glenn, 6 Dec 2026
  (`docs/decisions/masterbook-closeout-2026-12-06.md`).
- **Auto-merge order (Glenn, 7 Dec 2026 ~17:17 CST):** merge only
  after CI is verified green on the PR head AND the PR is
  MERGEABLE/CLEAN; mark drafts ready first; squash-merge; prune the
  branch only after confirming the merge, as a separate step, never
  chained; red stays open. Applies to handbook and knowledge-base
  draft PRs too.
- **LC-P9 — `pyphen` elected LGPL-2.1-or-later** (PR #99).
- **Flutter D1/C9 — parked.** C9 stays parked until the D1 product
  call — which Flutter apps, if any, to monetize. LexiForge is a
  Kotlin app with a Play Billing handbook; no monetization decision
  has been made. Nothing in billing proceeds past docs until D1.
- **Standing mandate (Glenn, 6 Dec ~10:29 CST):** merge, fix all,
  fully implement real code work, keep the repos updated always;
  spec anything you cannot do from the VM — do not guess.

## Active work

- **Splash (#174):** layers 1+2 (launcher theme + SplashScreen
  theme with the crest). Layer 3 (SplashOverlay) already on main.
  Laptop gate: `./gradlew :app:assembleDebug` + cold-start check on
  the Moto G (API 36).
- **Device / laptop legs** (`docs/state/` laptop spec §10, PR #165):
  GGUF D1–D9 + T1/T2/T7, #58 §2.1 native assemble/device check, K6
  `android/app/schemas/1.json` commit + Moto G PRAGMA read (the file
  still does not exist on main), AU-P2 legs, BG-P1 shedding ladder,
  BG-P3 device leg, S9 first `smoke.sh` + am-kill runs.
- **Next wave's backlog:** the deep-audit standing-findings long tail
  (W4 re-verification queue, 624 lines; 345 open minors in scope C2
  + 66 open plans in §5 — evidence on main `b567d13`, re-read
  against current main before acting). The queue lives in the
  workspace, not in the repo.
- **REPO_STATE refresh owed:** main's copy names `1f78dccf`; the
  #165 copy names `37f9cd65`; live main is `efb3940d`.

## Explicit non-goals

- No PRO tier, no commercial distribution, no billing surface until
  LC-D1 is decided. The Play Billing handbook closes a knowledge
  gap, not a product gap.
- No cloud-first anything. The optional TLS-only cloud AI engine
  stays optional; offline is the product.
- No LV-P1 gate landing until D3 (adoption order) is decided and
  Glenn applies the workflow from his browser/laptop — the token
  cannot push `.github/workflows/*`.
- No re-freeze or re-release of the phonetics-dedupe work until
  OE-D5 is decided (Option A recommended: rebuild/re-release).
- No onStop-release of the GGUF engine until R2 is decided
  (Option A recommended).
- No new REA copies without live license verification and
  attribution; GPL/AGPL stays clean-room spec only.
