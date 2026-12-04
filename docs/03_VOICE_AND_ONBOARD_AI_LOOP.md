> **Legacy planning document** — superseded by [02_ONBOARD_AI_AND_VOICE.md](02_ONBOARD_AI_AND_VOICE.md). Its LAN Ollama Boost Mode proposal was removed; the shipped hybrid option is TLS-only cloud AI plus on-device GGUF.

# 03 — Voice Loop & On-Board Specialist AI Architecture

## 1. Dual-Tier Voice Engines

Both STT and TTS sit behind Kotlin interfaces in `voice/VoiceContracts.kt`:
- **Tier 1 (Zero-Bloat MVP)**: Android `SpeechRecognizer` (`EXTRA_PREFER_OFFLINE = true`) + Android `TextToSpeech`. Ships immediately with 0 MB extra APK weight.
- **Tier 2 (Pro Offline Neural)**: Drop-in `Sherpa-ONNX` (Moonshine/Zipformer STT + Piper/Kokoro neural TTS) implementing the exact same interfaces.

### Sound-It-Out Mode
When the user taps **Sound It Out**, `AndroidVoiceOutputEngine` splits `words.syllable_text` (e.g. `mel·an·chol·y`), drops TTS rate to `0.55f`, queues each syllable with an utterance ID and a `180ms` silence break, and emits `SyllableTick(index)` via `StateFlow<Int>` so the Compose Hero Card pulses each syllable pill in gold in real time alongside `sfx_syllable_tick.ogg`.

### Beat-Friendly AudioFocus & Barge-In
- TTS requests `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`: background beats/music lower smoothly while the assistant speaks and restore automatically on completion.
- Tapping the Voice Orb while speaking immediately invokes `voiceOutput.stop()` (barge-in) and starts listening.

## 2. Two-Speed Routing

1. **Offline Fast-Path (`FastPathRouter.kt`; earlier latency target superseded)**: Intercepts direct commands (*"define X"*, *"sound out X"*, *"rhymes with X"*, *"roots of X"*) and hits `LexiconRepository` directly—zero LLM latency, works on airplane mode.
2. **AI Orchestrator (`AiOrchestrator.kt`, max 3 hops on-device / 4 in cloud)**: Handles nuanced, vibe-based, or creative requests (*"Give me a darker 2-syllable slant rhyme for hollow and pin the best two to my map"*).

## 3. The 11-Tool Grounded Contract (`LexiconToolRegistry.kt`)

Counting rule (see `docs/02_ONBOARD_AI_AND_VOICE.md` §2): one `ToolSpec` in `toolSpecs()` is one tool — 11 total. 5 are reachable in the default `OFFLINE_FAST_PATH` mode via fast-path intents (`lookup_word`, `find_rhymes`, `get_ontology`, `get_etymology`, `speak_word`); 5 ToolSpecs are LLM-only (`trace_etymology`, `find_root_cousins`, `reverse_search`, `pin_to_mindmap`, `open_word`); `remember_preference` is split — its ToolSpec form is LLM-only, but the same save is reachable in the fast path via a "remember that…" utterance.

| Tool Name | Source | Purpose |
| :--- | :--- | :--- |
| `lookup_word` | `lexicon.db` | Definitions, IPA, syllables, stress, morphemes, etymology summary |
| `find_rhymes` | `lexicon.db` | Perfect, tail, slant, or assonance rhymes with optional syllable filter |
| `get_ontology` | `lexicon.db` | `SYN`, `ANT`, `HYPER`, `HYPO`, `MERO` neighbors |
| `trace_etymology` | `lexicon.db` | Recursive lineage to PIE + doublets + modern English cousins |
| `get_etymology` | `lexicon.db` | Etymology summary, ancestor chain, morphemes and doublets in one result |
| `find_root_cousins` | `lexicon.db` | Modern English words sharing the word's deepest ancestor root |
| `reverse_search` | `lexicon.db` | FTS5 reverse-dictionary search across definitions |
| `pin_to_mindmap` | `studio.db` | Adds a word node + colored edge onto the active Poem/Song Mind Map |
| `speak_word` | `VoiceOutputEngine` | Pronounces or sounds out a word aloud |
| `open_word` | UI Nav State | Switches screen to Dossier, Rhymes, or Etymology Map |
| `remember_preference` | `PersonaMemoryStore` | Saves an explicitly stated creative style preference |

## 4. Training the On-Board Specialist AI (QLoRA)

- **Target Base Models**: Qwen2.5-1.5B-Instruct, Qwen2.5-3B-Instruct, Llama-3.2-3B-Instruct, or Gemma-3-1B-IT quantized to **Q4_K_M GGUF** (~0.9–1.8 GB).
- **Training Data (`etl/generate_lora_dataset.py`)**: Reads your own compiled `lexicon.db` and synthesizes ChatML/ShareGPT JSONL pairs covering:
  1. Strict JSON tool-call emission for all 11 tools.
  2. Spoken-first 2-sentence etymology storytelling grounded in retrieved `etymology_nodes`, `morphemes`, and `doublet_pairs`.
  3. Poetic slant-rhyme & metaphor selection from real CMU/WordNet candidates.
- **Runtime**: Plug `LocalGgufLlmProvider` (`llama.cpp` Android JNI) into `AiOrchestrator` as default, with `OpenAiCompatibleLlmProvider` (LAN Ollama on port 11450 or cloud API) as 1-tap **Boost Mode**.
