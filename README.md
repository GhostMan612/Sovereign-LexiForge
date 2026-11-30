# Sovereign LexiForge

**Offline-first native Android Dictionary, Thesaurus, Ontology, Deep Etymology Graph, Phonetic Rhyme Engine, and AI-Assisted Poem/Song Mind-Map Studio.**

- **App Name:** `Sovereign LexiForge`
- **Project / Shorthand Package ID:** `SovereignLexiForge`
- **Android Namespace / Application ID:** `com.sovereign.lexiforge` *(Android Gradle requires a dot-separated lowercase namespace; `rootProject.name` is set to `SovereignLexiForge`)*
- **Repository:** `https://github.com/GhostMan612/Sovereign-LexiForge`

## Directory Map

```text
Sovereign LexiForge/
├── docs/
│   ├── 01_MASTER_BLUEPRINT.md            # Full architecture + WO-001..WO-012 roadmap
│   ├── 02_DATA_PIPELINE_AND_ETYMOLOGY.md # Deep etymology (PIE, morphemes, doublets) + CMU rhymes
│   ├── 03_VOICE_AND_ONBOARD_AI_LOOP.md   # STT/TTS, Sound-It-Out, 8-tool contract, QLoRA pipeline
│   ├── 04_UI_UX_CHROME_AND_JUICE.md      # Obsidian Ink & Living Gold UI, Canvas physics, haptics
│   └── 05_ASSET_AND_AUDIO_MANIFESTS.md   # Drop-in specs for Godot 4 Asset Vault & TCS MCP
├── manifests/
│   ├── asset_vault_manifest.json         # Machine-readable visual asset spec
│   └── tcs_audio_manifest.json           # Machine-readable SFX/BGM spec
├── etl/
│   ├── requirements.txt
│   ├── schema.sql                        # Deep-etymology + phonetics + ontology + FTS5 SQLite schema
│   ├── build_lexicon.py                  # Streaming Kaikki + CMUdict + OEWN compiler
│   ├── test_queries.py                   # Offline SQLite verification harness
│   └── generate_lora_dataset.py          # Synthetic QLoRA dataset generator from lexicon.db
└── android/                              # Native Kotlin + Jetpack Compose project scaffold
```

## Quickstart

### 1. Initialize Git Repo
```bash
cd "Sovereign LexiForge"
git init
git branch -M main
git remote add origin https://github.com/GhostMan612/Sovereign-LexiForge.git
```

### 2. Build `lexicon.db` (Offline Data Pipeline)
```bash
cd etl
python -m venv .venv
# Windows: .venv\Scripts\activate | Linux/macOS: source .venv/bin/activate
pip install -r requirements.txt
python -m wn download oewn:2024

# Download Kaikki English Wiktionary JSONL (.gz) and CMUdict (cmudict.dict), then:
python build_lexicon.py \
    --kaikki raw/kaikki.org-dictionary-English.jsonl.gz \
    --cmudict raw/cmudict.dict \
    --schema schema.sql \
    --out ../android/app/src/main/assets/lexicon.db

# Verify sub-10ms queries:
python test_queries.py --db ../android/app/src/main/assets/lexicon.db
```

### 3. Generate QLoRA Training Data for the On-Board Specialist AI
```bash
python generate_lora_dataset.py \
    --db ../android/app/src/main/assets/lexicon.db \
    --out lora_training_data.jsonl \
    --samples 15000
```

### 4. Open Android Project
Open `Sovereign LexiForge/android` in Android Studio (Ladybug+ / AGP 8.7+, JDK 17) and sync Gradle. Drop generated assets from **Godot 4 Asset Vault** into `android/app/src/main/res/drawable/` and **Toxic Creationz Studio** `.ogg` files into `android/app/src/main/res/raw/`.

A compact **66-word seed `lexicon.db`** is committed at `android/app/src/main/assets/lexicon.db`, so a fresh clone has real senses, CMU phonetics/rhymes, ontology, morphemes, doublets and PIE lineages immediately. Rebuild it with:

```bash
cd etl
python build_seed_db.py
```

`LexiconDownloadManager` can atomically replace it with a full `lexicon.db.gz` from the repo's latest GitHub Release when you publish one.

### 5. Boost Mode (optional LAN Ollama / cloud endpoint)
Boost Mode is opt-in and disabled by default. Enable and point it at an OpenAI-compatible endpoint at build time:

```bash
./gradlew :app:assembleDebug -PboostMode=true \
  -PboostBaseUrl=http://10.0.2.2:11450/v1 -PboostModel=llama3.2:3b
```

Never commit an API key. `OpenAiCompatibleLlmProvider` accepts one at runtime via its constructor. Cloud endpoints require HTTPS; cleartext is permitted only for `10.0.2.2`/localhost in `res/xml/network_security_config.xml`.

### 6. ETL verification
```bash
cd etl
pip install -r requirements-dev.txt
python -m pytest -q
```

### 7. Full offline lexicon (150k+ words)
```bash
cd etl
python fetch_and_build_full.py            # downloads Kaikki + CMUdict + OEWN, builds lexicon.db + .gz
python push_lexicon.py --serial ZT4222BMWN # sideloads into the app's filesDir via run-as
```
`push_lexicon.py` stops the app, pushes `etl/lexicon.db` into `files/lexicon.db`, relaunches, and verifies. Corpora land in `etl/raw/` (gitignored). The in-app **Settings** sheet (gear icon in the top chrome) shows `db_meta` and can download/upgrade the full DB from a GitHub Release via `LexiconDownloadManager`, plus configure Boost Mode (base URL, model, optional API key) and Sound-It-Out speed without rebuilding.

### 8. Interaction notes
- **Etymology Root Map**: tap an ancestor to bloom/collapse its modern English descendants (downward CTE from any PIE/root node); tap a modern word to open its Dossier; long-press any node to pin it to the Mind Map. Sound cues and haptics are emitted for each action.
- **Mind Map Studio**: drag nodes to persist new `(x, y)` in `studio.db`, long-press for a grounded quick-spawn sheet (`+ Rhymes`, `+ Synonyms`, `+ Root Cousins`, `Speak`, `Delete`), and pinch/pan the canvas.
- **Voice**: `open_word` is the 8th tool — a voice command can navigate straight to a word's Dossier or Root Map via a navigation event flow.
- JVM unit tests for `FastPathRouter` and `AiOrchestrator` live under `android/app/src/test/java`.
