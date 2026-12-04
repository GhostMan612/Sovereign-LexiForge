# 02 — On-Board AI Runtime, Voice Loop & QLoRA Pipeline

## 1. Native On-Device GGUF Runtime (`llama.cpp` JNI)

- **Location:** `android/app/src/main/cpp/`
- **Pinned Engine:** `llama.cpp` `v1.0.0-b12359-b1b770d` via CMake `FetchContent` (NDK 27, CMake 3.22).
- **ABI:** `arm64-v8a` only (matches Moto G 2025 and modern Android devices; avoids 32-bit FP16 intrinsic failures).
- **Packaged Libraries:** `liblexiforge_llama.so`, `libllama.so`, `libggml*.so`, `libc++_shared.so`.
- **Inference Defaults:** CPU-only (`n_gpu_layers = 0`), device-tier `nCtx` (`1024` LITE / `2048` BALANCED & PRO), `nThreads = (cores / 2).coerceIn(2, 4)`, `maxTokens = 192`, `temp = 0.2`, `top_p = 0.9`, `min_p = 0.05`, stopping on end-of-generation tokens and `<|im_end|>`. A static system-prefix KV cache keeps the persona + tool signature KV across turns: Turn 1 encodes the full prefix + suffix (cold prefill), Turn 2+ only re-encodes the turn suffix at the cached prefix position (`llama_memory_seq_rm` trims stale suffix KV, then decodes suffix at `pos = cachedPrefixLen`). A 30 s generation deadline returns partial output; it excludes model loading and prefill and is checked between decode steps. Native Debug builds force `-O3` to avoid the previously observed multi-minute `-O0` prefill.
- **Kotlin Integration (`LocalGgufLlmProvider.kt`)**: Splits prompts into a static `buildSystemPrefix(tools)` (persona + compact 1-line tool signatures like `lookup_word(lemma)`, `find_rhymes(word, syllables?)`, plus the `<tool_call>{"name":"...","args":{...}}</tool_call>` format rule) and a dynamic `buildTurnSuffix(prompt, toolContextJson)` (user prompt + grounded JSON context). Runs on `Dispatchers.Default`, exposes `isLoading` state (`Generating on-device…`), parses `<tool_call>{...}</tool_call>` blocks into `LlmResponse.toolCalls`, and calls `nativeClose()` on engine switch or app termination. `OpenAiCompatibleLlmProvider` keeps full JSON Schema for cloud mode.
- **Cache Safety:** The prefix is stable for the same allowed tool set (including tool ordering/description changes). Changed tools, model/context rebuilds, decode failures and `nativeClose()` invalidate it. The suffix is tokenized without an extra BOS. Only actual token counts are decoded; output space is reserved, and oversized requests are rejected rather than truncating the system prefix or grounded context. `args` and legacy `arguments` tool-call keys are both accepted.
- **Timing:** `LexiForgeLlama` reports `cache_hit`, prefix/suffix/decoded token counts, `prefix_ms`, `suffix_ms`, total prefill `total_ms`, and generation `tok/s`. Decode work is synchronized before taking timings. Cold total prefill includes prefix encoding; warm total prefill does not.

## 2. Two-Speed Routing & 11-Tool ReAct Loop

1. **`FastPathRouter.kt` (Zero LLM)**: Handles direct commands (`define X`, `sound out X`, `pronounce X`, `rhymes with X`) directly against `LexiconRepository` and `VoiceOutputEngine`. No device-wide latency bound has been established.
2. **`AiOrchestrator.kt` (Bounded ReAct Loop)**: Runs up to 3 hops on-device (`ONBOARD_GGUF`) or 4 in cloud mode (max 4 tool calls/hop), injects grounded JSON tool results back into context, and forces a final no-tool spoken answer when the hop budget is reached.
3. **`LexiconToolRegistry.kt` (11 Grounded Tools)** — counting rule: one `ToolSpec` in `toolSpecs()` is one tool (11 total). Reachability in the default `OFFLINE_FAST_PATH` mode: 5 tools are reachable via fast-path intents (`lookup_word`, `find_rhymes`, `get_ontology`, `get_etymology`, `speak_word`); 5 ToolSpecs are LLM-only (`trace_etymology`, `find_root_cousins`, `reverse_search`, `pin_to_mindmap`, `open_word`); `remember_preference` is split — its ToolSpec form is LLM-only, but the same save is reachable in the fast path via a "remember that…" utterance (`FastPathRouter.kt`).
   - `lookup_word`, `find_rhymes`, `get_ontology`, `trace_etymology`, `get_etymology`, `find_root_cousins`, `reverse_search` (read `lexicon.db`)
   - `pin_to_mindmap` (writes `studio.db` via `StudioDao`, auto-creating seed map + edges)
   - `speak_word` (triggers normal or Sound-It-Out TTS)
   - `open_word` (emits `NavigationEvent` to jump directly to Dossier or Root Map)
   - `remember_preference` (saves an explicitly stated creative style preference via `PersonaMemoryStore`)

## 3. Voice Loop & Sound-It-Out TTS

- **STT (`AndroidVoiceInputEngine`)**: Offline-preferred `SpeechRecognizer` with live partial transcripts and runtime `RECORD_AUDIO` permission handling in `MainActivity`.
- **TTS (`AndroidVoiceOutputEngine`)**: Queues speech via an `ArrayDeque` until `OnInitListener` reports ready. **Sound-It-Out** splits `syllable_text`, speaks at configurable `0.45x–0.80x` rate (`SettingsSheet` slider), ignores `pause_*`/`cpause_*` utterance markers to prevent flicker, and emits `activeSyllableIndex` to pulse syllable pills in sync.
- **AudioFocus & Barge-In**: Requests `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` during speech and cancels TTS immediately when the user taps Speak.

## 4. QLoRA Training Pipeline (`etl/generate_lora_dataset.py` + `etl/train_qlora.py`)

- **Deterministic Dataset (`etl/lora_lexiforge_v1.jsonl`, gitignored local build artifact):** Generated from `etl/lexicon.db` via `python etl/generate_lora_dataset.py --db etl/lexicon.db` (defaults: `--samples 20000 --seed 42`) and validated via `python etl/validate_lora_dataset.py` (`--expect 20000`): **20,000** multi-turn ChatML conversations containing **23,618** tool calls with 100% verified `tool_call_id` pairing (the pre-rebuild run on the old DB had `26,109` calls; the earlier unseeded run had `26,073` calls).
- **Training Prep**: Run `python etl/train_qlora.py --check-env` to inspect local CUDA/`peft`/`trl` availability and print the exact fine-tune, adapter merge, and `Q4_K_M` GGUF quantization commands for `Qwen2.5-1.5B-Instruct`.
- **Model Sideloading**: `python etl/push_model.py <path.gguf> --serial <SERIAL>` stages and copies the model into `files/models/` via `run-as`.

## 5. Device-Aware Model Picker (`ai/DeviceSpecInspector.kt`, `ModelCatalog.kt`, `ModelDownloadManager.kt`)

- `DeviceSpecInspector` reads `ActivityManager.MemoryInfo` (total/available RAM), `StatFs` free storage, `Build.SUPPORTED_ABIS`, CPU core count and `/proc/cpuinfo` features (`asimddp`, `fphp`).
- Tier mapping: **LITE** (≤4 GB RAM) → `Qwen2.5-0.5B-Instruct-Q4_K_M.gguf` (~491 MB, `nCtx=1024`); **BALANCED** (5–7 GB) → `Qwen2.5-1.5B-Instruct-Q4_K_M.gguf` (~1117 MB, `nCtx=2048`); **PRO** (8 GB+) → `Qwen2.5-3B-Instruct-Q4_K_M.gguf` (~2105 MB, `nCtx=2048`). Safe threads are `(cores / 2).coerceIn(2, 4)`.
- `ModelCatalog` holds verified HTTPS Hugging Face direct URLs; `ModelDownloadManager` streams to `<file>.tmp`, publishes `DownloadState` progress, supports cancel and delete, checks free storage first, and atomically renames to `.gguf`.
- Settings shows detected RAM/storage/ABI, highlights the recommended tier, and allows another tier or a sideloaded custom model.
