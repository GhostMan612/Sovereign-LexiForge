# Sovereign LexiForge

**An offline-first native Android lexical studio combining a 933,000-word dictionary, phonetic rhyme engine, semantic ontology, interactive Proto-Indo-European etymology graph, spatial poem/song mind-map canvas, voice assistant, and on-device `llama.cpp` AI runtime.**

- **App Name:** `Sovereign LexiForge`
- **Project / Shorthand Package ID:** `SovereignLexiForge`
- **Android Namespace / Application ID:** `com.sovereign.lexiforge` (`minSdk 26`, `targetSdk 35`, `arm64-v8a`)
- **Repository:** `https://github.com/GhostMan612/Sovereign-LexiForge` (branch `main`, local folder `Sovereign LexiForge`)
- **Current Release:** `0.1.0-alpha` (verified on Motorola Moto G 2025, Android 16 / SDK 36)
- **License:** [MIT](LICENSE) — copyright 2026 Glenn Lee Clark IV / GhostMan612. External datasets and model weights retain their own licenses.

## Highlights

- **Sub-Millisecond Offline Lexicon (`lexicon.db`)**: 933,629 words, 1,219,495 senses, 129,958 CMU phonetic entries, 2,768,479 ontology edges, 557,462 etymology nodes, 91,891 morphemes, and 19,033 etymological doublets resolving in ~1 ms with zero network access.
- **Interactive Etymology Root Map**: Pan/zoom Jetpack Compose `Canvas` tracing words backward through historical eras to Proto-Indo-European roots, with tap-to-bloom modern English cousin discovery (`*ḱḗr` → `heart`, `cordial`).
- **Poem & Song Mind Map Studio (`studio.db`)**: Room-persisted spatial canvas with draggable nodes, color-coded curved Bezier edges, long-press quick-spawn (`+ Rhymes`, `+ Synonyms`, `+ Root Cousins`), and a persistent lyric scratchpad with syllable counts and cadence playback.
- **On-Device GGUF AI + Voice Loop**: Native `arm64-v8a` `llama.cpp` JNI runtime (`liblexiforge_llama.so`) paired with an 8-tool grounded ReAct loop (`LexiconToolRegistry`), `<15 ms` offline `FastPathRouter`, Sound-It-Out syllable-synced TTS, and an optional TLS-only cloud AI engine.

## Quickstart

### 1. Clone & Open Android Project
```bash
git clone https://github.com/GhostMan612/Sovereign-LexiForge.git "Sovereign LexiForge"
cd "Sovereign LexiForge"
```
Configure `android/local.properties` with your Android SDK path (e.g., `sdk.dir=C:\android\sdk`), then run unit tests and build the debug APK:
```bash
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```
A curated 196 KB seed `lexicon.db` is bundled in `android/app/src/main/assets/lexicon.db` so fresh builds work immediately out of the box.

### 2. Build & Sideload the Full 933k-Word Lexicon
```bash
cd etl
python -m venv .venv
# Windows: .venv\Scripts\activate | Linux/macOS: source .venv/bin/activate
pip install -r requirements.txt -r requirements-dev.txt

# One-command corpus download, compile, gzip, and 5-word probe verification:
python fetch_and_build_full.py

# Sideload the 763 MB lexicon.db directly into app storage via ADB:
python push_lexicon.py --serial <DEVICE_SERIAL> --db lexicon.db

# Run ETL verification tests:
python -m pytest -q
```

### 3. Sideload an On-Device GGUF Model
```bash
python etl/push_model.py path/to/model-Q4_K_M.gguf --serial <DEVICE_SERIAL>
```
Open **Settings** in the app to confirm the detected model and switch AI Engine Mode to **On-Device GGUF**.

## Documentation Index

| Document | Scope |
| :--- | :--- |
| [ARCHITECTURE.md](ARCHITECTURE.md) | System topology, dual-DB isolation, threading, and native JNI architecture |
| [CHANGELOG.md](CHANGELOG.md) | Verified commit history and shipped milestones |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Environment setup (`C:\android`), test gates, and ADB workflow |
| [SECURITY.md](SECURITY.md) | Offline-first privacy guarantees, TLS-only cloud policy, SQLite hardening |
| [ROADMAP.md](ROADMAP.md) | Completed work orders and upcoming v1.0 milestones |
| [docs/01_DATA_ENGINE_AND_ETL.md](docs/01_DATA_ENGINE_AND_ETL.md) | Full 17-table schema, ETL pipeline, rhyme keys, recursive PIE CTEs |
| [docs/02_ONBOARD_AI_AND_VOICE.md](docs/02_ONBOARD_AI_AND_VOICE.md) | `llama.cpp` JNI runtime, 8-tool ReAct contract, voice loop, 20k QLoRA dataset |
| [docs/03_UI_UX_AND_CANVAS_SPEC.md](docs/03_UI_UX_AND_CANVAS_SPEC.md) | Design tokens, 4 surfaces, graph hit-testing, and UX polish rules |
| [docs/04_ASSET_AND_AUDIO_PIPELINE.md](docs/04_ASSET_AND_AUDIO_PIPELINE.md) | Godot 4 Asset Vault & Toxic Creationz Studio manifests + fallback generators |
| [docs/05_DEVICE_QA_AND_RUNBOOK.md](docs/05_DEVICE_QA_AND_RUNBOOK.md) | Moto G QA runbook, deep-link verification, logcat & troubleshooting |
