# Sovereign LexiForge Roadmap

## Completed (`0.1.0-alpha`)

- [x] **WO-001**: Deep-etymology 17-table `schema.sql`, streaming `build_lexicon.py`, 196 KB seed DB, and 933,629-word full offline `lexicon.db` (763.4 MB, ~1 ms lookups).
- [x] **WO-002**: Activity-scoped `DossierViewModel`, `EtymologyViewModel`, `StudioViewModel`, and `AiVoiceViewModel` with zero hardcoded strings.
- [x] **WO-003**: Interactive pan/zoom Etymology Canvas with downward recursive `findRootCousins` bloom + draggable Mind Map Canvas with Bezier edges and quick-spawn dialog.
- [x] **WO-004**: 8-tool ReAct `AiOrchestrator`, `<15 ms` `FastPathRouter`, Sound-It-Out syllable-synced TTS, and `AudioFocus` ducking.
- [x] **WO-005**: Procedural manifest-driven visual/audio asset packs (`2cb7af8`) + Settings Sheet (`4263789`).
- [x] **WO-006**: Native `arm64-v8a` `llama.cpp` JNI runtime (`a41b06f`) + 20,000-conversation validated QLoRA dataset (`26,073` tool calls).

## Next Sprint (`0.2.0-beta` — Polish & Smart On-Device AI)

- [ ] **WO-007 — Chrome Cleanup & Splash Screen**:
  - Remove top-bar `SFX` and `Ambient` toggle chips; strip looping BGM from `SoundscapeManager` so audio stays crisp UI/haptic juice (with a quiet mute switch inside Settings).
  - Add `ui/splash/SplashOverlay.kt` showcasing `emblem_lexiforge_crest` during cold-start DB/model warm-up.
- [ ] **WO-008 — Device Spec Inspector & Smart GGUF Downloader**:
  - Implement `ai/DeviceSpecInspector.kt` (RAM via `ActivityManager.MemoryInfo`, free storage via `StatFs`, ABI & CPU features via `/proc/cpuinfo`) to auto-select `LITE` (`0.5B` ≤4 GB RAM), `BALANCED` (`1.5B` 5–7 GB RAM), or `PRO` (`3B` 8+ GB RAM) tiers and auto-tune `nCtx` / `nThreads`.
  - Implement `ai/ModelCatalog.kt` + `ai/ModelDownloadManager.kt` for 1-tap resumable HTTPS GGUF download & delete inside Settings, then run live airplane-mode GGUF voice QA on Moto G.
- [ ] **WO-009 — Mobile-Slim Lexicon Release Profile**:
  - Add `--mobile-slim` filter to `etl/build_lexicon.py` targeting `<100 MB` gzipped for GitHub Releases distribution and lower-storage devices (e.g., Blu B160V).

## Future (`1.0.0`)

- [ ] **WO-010 — Fine-Tuned LexiForge QLoRA Model**: Train `Qwen2.5-1.5B-Instruct` on `etl/lora_lexiforge_v1.jsonl` (`etl/train_qlora.py`), export `Q4_K_M` GGUF, and benchmark tool accuracy vs. base weights.
- [ ] **WO-011 — In-House Asset Mastery Swap**: Replace procedural placeholders with final **Godot 4 Asset Vault** SVGs/splash art and **Toxic Creationz Studio** mastered `.ogg` UI clicks.
- [ ] **WO-012 — Tier-2 Neural Voice (Optional)**: Drop-in `Sherpa-ONNX` (Moonshine STT + Piper/Kokoro TTS) behind `VoiceInputEngine` and `VoiceOutputEngine` for studio-grade offline voice.
