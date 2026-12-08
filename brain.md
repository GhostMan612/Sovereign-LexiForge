<!-- Genesis: new file, 8 Dec 2026 — Sovereign-LexiForge repo-root cognitive file, 4-file protocol (Vision-Engine PR #47 pilot pattern). -->
# brain.md — Sovereign-LexiForge

**What this file is.** Sovereign-LexiForge's repo-root cognitive file
under the 4-file Cognitive Root Protocol. A map, not an encyclopedia:
directory / module topology, entry points, commands, and typed links
to external knowledge. Pointers only — never inline full docs. Every
path in the on-main sections below was verified against main's tree
(`efb3940d`, 554 paths, 8 Dec 2026). Paths in open PRs are marked as
such and are NOT on main yet. Distinct from the Codex Brain skill and
from the Drive/SQLite Codex store. There is no `RULES.md` or
`AGENTS.md` on main — if one appears, it wins every conflict and
these files must be reconciled to it.

## Read order

`soul.md` → `intent.md` → `memory.md` → `brain.md`, before touching
code. (No `AGENTS.md` exists on main to carry the same instruction
yet — adding one is a follow-up, not part of this placement.)

## Topology (on main)

```
.                               # repo root
├── soul.md / intent.md / memory.md / brain.md
│                               # this protocol (this PR — not on main yet)
├── README.md / ARCHITECTURE.md / ROADMAP.md / CHANGELOG.md
├── LICENSE (MIT) / NOTICE / THIRD_PARTY_LICENSES.md
├── CONTRIBUTING.md / SECURITY.md
├── android/                    # Kotlin app — single :app module + benchmarks
│   ├── settings.gradle.kts     # rootProject SovereignLexiForge; include :app
│   ├── build.gradle.kts / gradle.properties / gradle/libs.versions.toml
│   ├── app/src/main/java/com/sovereign/lexiforge/
│   │                           # MainActivity.kt, LexiForgeApp.kt (+ app code)
│   ├── benchmarkable/ macrobenchmark/ microbenchmark/
│   └── perfetto-lexiforge.pbtxt
├── etl/                        # Python lexicon pipeline (see Modules)
├── docs/                       # blueprints 01–05, decisions/, handbooks/,
│                               # qa/, licensing/, releases/, benchmarks/,
│                               # REPO_STATE.md (STALE — names 1f78dccf)
├── docs/handbooks/             # 25 PDFs + README.md (24 ## sections)
├── docs/decisions/             # masterbook-closeout-2026-12-06.md + 16 more
├── docs/qa/                    # runs/ (D15 one-file-per-run), quarantine-log.md
├── manifests/                  # asset_vault_manifest.json, tcs_audio_manifest.json
├── scripts/check_16kb.py       # 16 KB page-size gate
├── tools/smoke.sh              # S9 device smoke (laptop/device leg)
└── .github/workflows/ci.yml    # etl-tests + android-unit-tests (Python + unit only)
```

## Modules

- `android/app` — the app. Entry:
  `android/app/src/main/java/com/sovereign/lexiforge/MainActivity.kt`
  (`installSplashScreen()` called in `onCreate` with a readiness
  gate; splash layers 1+2 in PR #174, layer 3 SplashOverlay on main).
  `LexiForgeApp.kt` — application entry. Room (`studio.db`,
  `lexicon.db`), Compose Canvas etymology map + Studio mind-map,
  GGUF engine (`liblexiforge_llama.so`, 11-tool ReAct loop,
  `FastPathRouter`), TTS voice loop.
- `android/benchmarkable` — pure-Kotlin hot paths (PF-7).
  `macrobenchmark/` + `microbenchmark/` — perf harnesses.
- `etl/` — Python pipeline. `build_lexicon.py` (full build),
  `build_seed_db.py` (68-word seed), `slim_from_full.py` (175,679-
  word slim), `fetch_and_build_full.py`, `push_lexicon.py` /
  `push_model.py` (device push; `push_model.py:178` has the same
  `chmod 666` defect class SW-l2 fixed in `push_lexicon.py` —
  re-verify on current main), `queries.py`, `schema.sql`,
  `generate_lora_dataset.py`, `generate_audio_assets.py`,
  `generate_visual_assets.py`, `test_*.py` (incl.
  `test_quickdic_etl.py`, `test_query_plans.py` — SQL snapshots
  omit KG-P1's `path`/`instr()` cycle guard by design, header says
  so; syncing is optional future work).
- `docs/` — `01_MASTER_BLUEPRINT.md`, `02_DATA_PIPELINE_AND_
  ETYMOLOGY.md`, `02_ONBOARD_AI_AND_VOICE.md`, `03_UI_UX_*`,
  `04_ASSET_AND_AUDIO_*`, `05_DEVICE_QA_AND_RUNBOOK.md`,
  `flow-engine-phase-1.md`, `phase3-graphics-cicd-q4-q6-specs.md`,
  `lexiforge-*-audit-2026-12-01.md` (Dec-1 audit corpus),
  `mind-body-soul.md`, `play-store/`, `releases/`,
  `screenshots/`, `assets-pack-13-manifest.json`.

## Entry points

- `android/app/src/main/java/com/sovereign/lexiforge/MainActivity.kt`
  — app entry, splash install + readiness gate.
- `etl/build_lexicon.py` — full lexicon build. `etl/build_seed_db.py`
  — seed DB. `etl/slim_from_full.py` — slim release.
- `etl/push_lexicon.py` / `etl/push_model.py` — push lexicon/model
  to device (see the `chmod 666` note above).
- `tools/smoke.sh` — device smoke (S9 leg; laptop/device only).
- `scripts/check_16kb.py` — 16 KB page-size gate.

## Commands (exact; laptop is the acceptance authority)

- ETL suite (runs on this VM): `pytest` in `etl/` — CI job
  `etl-tests`. Android unit tests: `./gradlew
  :app:testDebugUnitTest` from `android/` — CI job
  `android-unit-tests`. Both green on main `efb3940d`.
- Full gate (laptop, from `android/`): `./gradlew
  :app:testDebugUnitTest :app:assembleDebug` (README quickstart).
- Device smoke (laptop/device): `tools/smoke.sh` + am-kill runs
  (S9 leg, open).
- 16 KB gate: `scripts/check_16kb.py`.
- QA runs: one JSON file per run at
  `docs/qa/runs/<date>_<sha>.json` (D15).
- GitHub API data-route only from this VM (no git fetch/checkout):
  `gh api repos/GhostMan612/Sovereign-LexiForge/...`; verify blobs
  via the trees API `?recursive=1`; place PRs via blobs → tree →
  commit → ref → PR. Never `git add .` / `-A`, never force-push.

## Knowledge links (typed)

- **Handbooks on main** (`docs/handbooks/`, 25 PDFs + `README.md`,
  24 sections): Kotlin & Android 10-Pack; Jetpack Compose 10-Pack;
  Android Gradle KTS/NDK/16 KB; Android Graphics; Android Audio /
  Oboe / Whisper; Android Security Hardening; Local AI; MCP Servers
  & Agent Orchestration; MCP Tool Bridges; Offline KG / sqlite-vec /
  ETL; SQL/SQLite; Testing/QA v1.2; QA Master; Performance
  Profiling; Expressive Neural TTS 10-Pack; Python & API 10-Pack;
  Multimedia / MediaStore / FFmpeg / Whisper; Offline Document
  Publishing; Offline Backup / Encrypted Portability; OSINT / Entity
  / GEDCOM v1.1; OSS Licensing / SBOM v1.1; Play Billing & Release;
  Flutter Play Billing v1.1; Git/GitHub Actions.
- **Decisions** (`docs/decisions/`): `masterbook-closeout-
  2026-12-06.md` (QA D15, Geo D14, TS MCP D12, Godot D11, Federal
  D11, Flutter D1/C9) + 16 more (LC-P9 pyphen, MC-5 MCP bridge,
  MM-P1 FFmpeg build policy, OE-P1 phonetics dedupe, R2 GGUF
  release-on-background, R3 backup/export, P13 Hilt-vs-manual-DI,
  studio Room migration infra D3, and others).
- **Licensing** (`docs/licensing/`): LV-P1 staging doc lives in PR
  #100, not on main. `THIRD_PARTY_LICENSES.md` at root.
- **QA** (`docs/qa/`): `runs/`, `quarantine-log.md`,
  `quarantine-process.md`, `smoke-gate-checklist.md`,
  `jvm-room-spike.md` (TQ-P1 Robolectric spike — verdict PASS,
  correcting #78's Room 2.6.1 FAIL).
- **Drive — "coding cheat sheets" folder** (Google Drive, link only
  — do not move; the Codex Brain skill inventories it by path).
  PDFs are human reading; the canonical agent memory is Markdown.
- **Releases** (`docs/releases/`): data release `v0.2.0-alpha`
  (lexicon + QLoRA dataset, no APK); app `0.1.0-alpha`.

## Pending — in open PRs, NOT on main (do not cite as on-main paths)

- `docs/state/` — VM state handoff snapshot (README index, refreshed
  `REPO_STATE.md` naming `37f9cd65`, deep audit, 7 Dec sweep, REA
  pass 1 + pass 2, GGUF completion docs, M18 `ci-workflow.patch`).
  PR #165 (draft, DO NOT MERGE — base stale; sweep inside audited
  `0a57ee49`, 5+ merges behind live main; re-check LX-1..LX-6).
- `docs/licensing/lv-p1-license-sbom-gate-staging.md` — LV-P1 gate
  template. PR #100 (draft, mergeable clean, CI green, gated on
  Glenn's D3 call; the workflow itself applies via Glenn's
  browser/laptop).
- Splash layers 1+2 (theme + layer-list + guard test). PR #174
  (draft, mergeable, CI unstable at check time).

## The loop (why these files are not enough)

- These four files make the repo self-aware: identity, direction,
  record, map. They do not run anything. The loop comes from
  running: re-verify main's head + CI + open PRs live before every
  turn (`gh api`, never stale memory), land green+clean work under
  the standing merge rule, and refresh `docs/REPO_STATE.md` when
  the head moves. A foundation file that names a stale SHA is a
  pointer to refresh, not a fact to quote.
