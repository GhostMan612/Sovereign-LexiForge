> **Legacy planning document** — superseded by [README.md](../README.md) and the current guides in this folder. Kept for historical roadmap context only.

# 01 — Sovereign LexiForge Master Blueprint

**App:** Sovereign LexiForge (`com.sovereign.lexiforge` / `SovereignLexiForge`)  
**Repo:** `https://github.com/GhostMan612/Sovereign-LexiForge`  
**Mission:** An offline-first native Android lexical instrument combining a deep dictionary, phonetic rhyme engine, semantic ontology, interactive Proto-Indo-European etymology graph, spatial poem/song mind-map studio, and a voice-driven on-board AI assistant.

## Core Architectural Pillars

1. **Dual-Database Isolation**
   - `lexicon.db` (Read-Only SQLite + FTS5): Pre-compiled on desktop from Kaikki Wiktionary, CMU Pronouncing Dictionary, Open English WordNet, and SUBTLEX/wordfreq. Sub-10ms queries for definitions, perfect/slant/multisyllabic rhymes, ontology edges, morphemes, doublets, and recursive PIE lineage.
   - `studio.db` (Read-Write Room DB): User-owned Poem/Song Mind Maps, spatial node coordinates, Bezier edges, lyric scratchpads, favorites, and lookup history. Completely decoupled so `lexicon.db` can be upgraded anytime without migrating user art.

2. **Two-Layer Offline Knowledge Loop**
   - **Deterministic Graph Layer (`lexicon.db`)**: Guarantees 100% factual definitions, exact ARPAbet syllable/stress counts, real rhymes, and grounded etymological chains.
   - **Specialist On-Board AI Layer (`LlmProvider`)**: A compact 1.5B–3B Q4_K_M GGUF model (QLoRA fine-tuned on synthetic pairs from `lexicon.db`) running locally via `llama.cpp` / MediaPipe LLM Inference. Never invents roots or rhymes—calls the 11 local SQLite/Studio tools and synthesizes vivid 2-sentence spoken explanations and poetic bridges. Includes a 1-tap **Boost Mode** for LAN Ollama or cloud OpenAI-compatible APIs.

3. **Hands-Free Voice & Sound-It-Out Engine**
   - `VoiceInputEngine` (Tier-1 offline Android `SpeechRecognizer` → Tier-2 `Sherpa-ONNX` / `whisper.cpp`).
   - `VoiceOutputEngine` (Tier-1 Android `TextToSpeech` → Tier-2 `Sherpa-ONNX` Piper/Kokoro neural TTS) featuring **Normal**, **Sound It Out** (0.55x syllable-by-syllable speech with live `SyllableTick` highlighting), and **Cadence Preview** for lyrics.
   - Beat-friendly `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` so background instrumentals duck cleanly while the assistant speaks.

4. **Obsidian Ink & Living Gold UX + In-House Juice**
   - Jetpack Compose Material 3 dark studio theme with semantic accent colors across every screen.
   - Interactive pan/zoom `Canvas` for both the **Etymology Root Map** and the **Poem/Song Mind Map**.
   - `SoundscapeManager` + `HapticJuice` wired to **Toxic Creationz Studio** SFX/BGM manifests and **Godot 4 Asset Vault** vector/icon manifests.

## Execution Roadmap (Work Orders)

| Work Order | Milestone | Deliverable / Exit Criteria |
| :--- | :--- | :--- |
| **WO-001** | ETL Pipeline & `lexicon.db` v1 | Run `build_lexicon.py` on Kaikki + CMUdict + OEWN; pass `test_queries.py` (<10ms rhymes & PIE CTE). |
| **WO-002** | Android Core & `LexiconRepository` | Copy/unpack `lexicon.db` on first launch; verify FTS5 prefix search + Word Dossier loading on device. |
| **WO-003** | Word Dossier UI + Sound-It-Out | Hero card, pulsing syllable pills, Meanings/Rhymes/Ontology/Roots tabs, syllable & stress filters. |
| **WO-004** | Voice Fast-Path & AudioFocus | Push-to-talk Voice Orb, deterministic offline fast-path commands *(earlier latency target superseded)*, TTS ducking over background beats. |
| **WO-005** | Etymology Root Map Canvas | Pan/zoom Compose Canvas, historical era rings, tap-to-bloom modern cousin words, long-press pin. |
| **WO-006** | Poem/Song Mind Map & `studio.db` | Room persistence, radial quick-spawn wheel, Bezier edges, slide-up Lyric Scratchpad with rhyme highlighting. |
| **WO-007** | AI Tool-Calling Orchestrator | Wire `LexiconToolRegistry` (11 tools) + OpenAI-compatible client (LAN Ollama / Cloud Boost test). |
| **WO-008** | On-Board GGUF Runtime & QLoRA | Run `generate_lora_dataset.py`, fine-tune 1.5B–3B adapter, integrate `llama.cpp` JNI `LocalGgufLlmProvider`. |
| **WO-009** | Asset Vault & TCS Audio Polish | Drop in Godot 4 Asset Vault SVGs/icons and Toxic Creationz Studio `.ogg` SFX/BGM; tune `SoundscapeManager`. |
| **WO-010** | Dual-Device QA & Release APK | Profile cold start, RAM ceiling, and 60fps Canvas pan/zoom on target mid-range Android devices. |
