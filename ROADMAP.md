# Sovereign LexiForge Roadmap

## Completed (`0.1.0-alpha`)

- [x] **WO-001**: Deep-etymology 12-relation schema (11 tables + 1 FTS5 virtual table), streaming `build_lexicon.py`, 68-word / 196 KB seed DB, and 933,629-word full offline `lexicon.db` (763.4 MB at completion; the v0.2.0-alpha rebuild is 777.1 MB — see [query evidence](docs/benchmarks/lexicon_queries.md) and `docs/releases/v0.2.0-alpha.md`).
- [x] **WO-002**: Activity-scoped `DossierViewModel`, `EtymologyViewModel`, `StudioViewModel`, and `AiVoiceViewModel` with zero hardcoded lexicon data (UI copy is not yet fully localized).
- [x] **WO-003**: Interactive pan/zoom Etymology Canvas with downward recursive `findRootCousins` bloom + draggable Mind Map Canvas with Bezier edges and quick-spawn dialog.
- [x] **WO-004**: 8-tool ReAct `AiOrchestrator` (2 GGUF / 4 cloud tool hops plus a final no-tool completion), deterministic `FastPathRouter`, Sound-It-Out syllable-synced TTS, and `AudioFocus` ducking. (Counts at completion; the registry is now 11 tools with 3 onboard hops — see `docs/02_ONBOARD_AI_AND_VOICE.md` §2.)
- [x] **WO-005**: Procedural manifest-driven visual/audio asset packs (`2cb7af8`) + Settings Sheet (`4263789`).
- [x] **WO-006**: Native `arm64-v8a` `llama.cpp` JNI runtime (`24c875e`) + reproducible 20,000-conversation QLoRA dataset generator (`--samples 20000 --seed 42`, `26,109` validated tool calls locally at the time; the dataset has since been regenerated on the rebuilt DB at `23,618` tool calls — see `docs/02_ONBOARD_AI_AND_VOICE.md` §4; `.jsonl` gitignored).

- [x] **WO-007 — Chrome Cleanup & Splash Screen** (`d953e99`): top bar reduced to the Settings gear only; `SoundscapeManager` is SFX-only with a UI Sound Effects switch in Settings; `SplashOverlay.kt` shows the crest and fades after the lexicon is ready.
- [x] **WO-008 — Device Spec Inspector & Smart GGUF Downloader** (`d953e99`): RAM/storage/ABI/CPU detection maps to LITE/BALANCED/PRO tiers and auto-tunes `nCtx`/`nThreads`; `ModelCatalog.kt` + `ModelDownloadManager.kt` provide verified HF URLs, progress, cancel, atomic install, and delete.
- [x] **WO-009 — Mobile-Slim Lexicon Release Profile**: `build_lexicon.py --mobile-slim` + `slim_from_full.py` keep the top 80k ranked lemmas plus all CMU words — 175,679 words, 343.7 MB uncompressed / 142.3 MB gzipped at v0.1.0-alpha (the v0.2.0-alpha rebuild is 346.0 MB uncompressed / 138.0 MB gzipped — see `docs/releases/v0.2.0-alpha.md`; the `<100 MB` stretch goal was not reached).

## Next Sprint (`0.2.0-beta` — Validation & Distribution)

- [ ] Run live airplane-mode GGUF voice QA on the Moto G once a real Q4_K_M model is sideloaded.
- [x] Publish `lexicon_slim.db.gz` to GitHub Releases for lower-storage devices: [`v0.1.0-alpha`](https://github.com/GhostMan612/Sovereign-LexiForge/releases/tag/v0.1.0-alpha), 142,288,059 bytes, public latest-download URL verified HTTP 200 on 2026-12-01.

## Future (`1.0.0`)

- [ ] **WO-010 — Fine-Tuned LexiForge QLoRA Model**: Train `Qwen2.5-1.5B-Instruct` on `etl/lora_lexiforge_v1.jsonl` (`etl/train_qlora.py`), export `Q4_K_M` GGUF, and benchmark tool accuracy vs. base weights.
- [ ] **WO-011 — In-House Asset Mastery Swap**: Swap the shipped generated asset packs for final **Godot 4 Asset Vault** SVGs/splash art and **Toxic Creationz Studio** mastered `.ogg` UI clicks. (Future-art swap only: the current packs are real generated files, not placeholders — the manifests match `res/drawable/` and `res/raw/` exactly. The old "replace procedural placeholders" wording overstated the state of the shipped assets.)
- [ ] **WO-012 — Tier-2 Neural Voice (Optional)**: Drop-in `Sherpa-ONNX` (Moonshine STT + Piper/Kokoro TTS) behind `VoiceInputEngine` and `VoiceOutputEngine` for studio-grade offline voice.
