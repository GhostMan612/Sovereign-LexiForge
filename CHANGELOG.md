# Changelog

All notable verified milestones for **Sovereign LexiForge** (`0.1.0-alpha`).

## Chrome, Splash & Smart On-Device AI (`a6d4ca9`, `39fe66a`, `0960c8c`)
- Removed top-bar `SFX`/`Ambient` chips; `SoundscapeManager` is now SFX-only with a single UI Sound Effects switch inside Settings.
- Added `ui/splash/SplashOverlay.kt`: crest + title, fades out after `LexiconRepository.isReady()`.
- Added `DeviceSpecInspector.kt` (RAM, available RAM, free storage, ABI, CPU cores/features) with LITE/BALANCED/PRO tier mapping and device-tuned `nCtx`/`nThreads` fed into `LocalGgufLlmProvider`.
- Added `ModelCatalog.kt` (verified HF Q4_K_M URLs, 491/1117/2105 MB) and `ModelDownloadManager.kt` (streaming progress `StateFlow`, cancel, free-storage guard, atomic rename, delete) with a compact Device & On-Device AI card in Settings.
- Added 4 JVM tests for tier selection and thread clamping. Verification: `testDebugUnitTest` 14 passed / 1 gated cloud test skipped; `assembleDebug` successful; Moto G top bar and Settings sheet verified via UI hierarchy dumps with zero text overlap.

## [0.1.0-alpha] — 2026-11-29

### On-Device Native GGUF Runtime (`a41b06f`, `4c10d2c`)
- Added native `arm64-v8a` `llama.cpp` JNI module (`android/app/src/main/cpp/`, pinned `v1.0.0-b12359-b1b770d`, NDK 27, CMake 3.22).
- Implemented `LocalGgufLlmProvider` with ChatML prompt formatting, `<tool_call>` JSON parsing, `Dispatchers.Default` execution, and `nativeClose()` lifecycle management.
- Added `etl/push_model.py` for `/data/local/tmp` + `run-as` GGUF sideloading and `etl/train_qlora.py --check-env`.
- Revalidated 20,000-conversation QLoRA dataset (`26,073` tool calls, 100% matching `tool_call_id`s).
- Added 3 JVM unit tests in `LocalGgufLlmProviderTest` (`10 passed, 1 skipped`).

### Full Offline Lexicon ETL & Settings Sheet (`4263789`, `b50d4dc`, `6e8a16c`)
- Added `etl/fetch_and_build_full.py` and `etl/push_lexicon.py` to download Kaikki, CMUdict, and OEWN and compile the full **763.4 MB** (`315.6 MB` gzipped) **933,629-word** `lexicon.db`.
- Sideloaded and verified the 763.4 MB database on Moto G 2025 (`ZT4222BMWN`) with ~1 ms lookups (`vigilant`, `melancholy`, `petrichor`, `cordial`, `nostalgia`).
- Added `ui/settings/SettingsSheet.kt` with live `db_meta` status, `LexiconDownloadManager` trigger, live AI Engine Mode switching (`AiSettings`), and `0.45x–0.80x` Sound-It-Out speed slider.
- Added `--es word <word>` activity deep-link for deterministic ADB UI verification.

### Visual Assets, Audio Cues & Interactive Chrome (`2cb7af8`)
- Added manifest-driven procedural generators (`etl/generate_visual_assets.py`, `etl/generate_audio_assets.py`) emitting adaptive launcher icons, 7 vector crests, parchment grain overlay, and 8 Vorbis OGG cues.
- Wired `EraCrests.kt` onto Etymology Canvas nodes and ancestor cards; framed Etymology & Mind Map canvases with zero text overlap.
- Added Explore chips on Dossier lookup miss and animated breathing aura on the Voice Orb FAB.

### Core Scaffolding, Seed DB, Interactive Canvas & Tool Loop
- Implemented 17-table `schema.sql`, streaming `build_lexicon.py`, 196 KB seed DB (`build_seed_db.py`), and `LexiconDownloadManager`.
- Built `DossierViewModel`, `EtymologyViewModel` (with downward recursive `findRootCousins` bloom), `StudioViewModel` (Room-backed draggable nodes, Bezier edges, quick-spawn dialog, persistent lyrics), and `AiVoiceViewModel`.
- Built `FastPathRouter`, bounded 4-hop `AiOrchestrator`, 8-tool `LexiconToolRegistry`, `OpenAiCompatibleLlmProvider`, and TTS readiness queue + lifecycle cleanup.
