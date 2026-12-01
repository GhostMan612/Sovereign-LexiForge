# System Architecture — Sovereign LexiForge

Sovereign LexiForge is engineered as a **strictly offline-first native Android application** with clear separation between immutable linguistic knowledge (`lexicon.db`), mutable user creative work (`studio.db`), and pluggable AI inference (`LlmProvider`).

## High-Level Topology

```mermaid
flowchart TB
    UI["Jetpack Compose UI (Dossier, Root Map, Mind Map, Voice Orb, Settings)"]
    VM["Activity-Scoped ViewModels (DossierVM, EtymologyVM, StudioVM, AiVoiceVM)"]
    FP["FastPathRouter (<15 ms offline commands)"]
    ORCH["AiOrchestrator (Bounded ReAct: 2 hops local / 4 cloud)"]
    TOOLS["LexiconToolRegistry (8 Grounded Tools)"]
    GGUF["LocalGgufLlmProvider (llama.cpp JNI arm64-v8a)"]
    CLOUD["OpenAiCompatibleLlmProvider (Optional TLS-only Hybrid)"]
    VOICE["Voice Engines (Offline STT + Syllable-Synced TTS + SoundscapeManager)"]
    LEXDB[("lexicon.db (Read-Only SQLite + FTS5, 933k words)")]
    STUDIODB[("studio.db (Room Read-Write User Studio)")]

    UI --> VM
    VM --> VOICE
    VM --> LEXDB
    VM --> STUDIODB
    VM --> ORCH
    ORCH --> FP
    ORCH --> GGUF
    ORCH --> CLOUD
    ORCH --> TOOLS
    FP --> LEXDB
    FP --> VOICE
    TOOLS --> LEXDB
    TOOLS --> STUDIODB
    TOOLS --> VOICE
```

## Core Design Principles

### 1. Dual-Database Isolation
- **`lexicon.db` (Read-Only SQLite)**: Pre-compiled on desktop and copied atomically into `context.filesDir/lexicon.db` (upgradable via `LexiconDownloadManager` or `etl/push_lexicon.py`). Opened strictly `OPEN_READONLY` behind synchronized initialization in `LexiconRepository`.
- **`studio.db` (Read-Write Room)**: Stores `mind_maps`, `map_nodes`, `map_edges`, and `lyric_lines`. Uses `@Upsert` on `mind_maps` so saving map metadata never triggers foreign-key cascade deletes on child nodes or lyrics.

### 2. Native `llama.cpp` JNI Layer (`android/app/src/main/cpp/`)
- Targets **`arm64-v8a` only** (NDK 27, CMake 3.22, pinned `llama.cpp` `v1.0.0-b12359-b1b770d` via CMake `FetchContent`).
- Packages `liblexiforge_llama.so`, `libllama.so`, `libggml*.so`, and `libc++_shared.so` directly inside the APK.
- Caches model, context, and sampler per GGUF file path; executes strictly on `Dispatchers.Default` with CPU-only inference (`n_gpu_layers = 0`). `nCtx` is device-tier driven (`1024` LITE / `2048` BALANCED & PRO) and `nThreads = (cores / 2).coerceIn(2, 4)`; `maxTokens = 128`, `temp = 0.2`, `top_p = 0.9`, `min_p = 0.05`, with a 30 s generation budget checked between decode steps. A static system-prefix KV cache keeps persona + tool-signature KV across turns: Turn 1 encodes prefix + suffix (cold prefill), Turn 2+ only re-encodes the turn suffix at `pos = cachedPrefixLen` after `llama_memory_seq_rm` trims stale suffix KV.
- Releases native handles via `nativeClose()` on engine switch or teardown.
- `LocalGgufLlmProvider` sends a stable ChatML system block with one-line signatures and a separate user/tool-context suffix. Only system KV is reused; previous user text, tool results and generated tokens are removed before the next completion. A changed tool set, model/context rebuild, failed decode, or `nativeClose()` invalidates the prefix cache. Full JSON Schemas remain exclusive to the cloud provider.

### 3. Deterministic Grounding Over LLM Memory
The AI layer never invents definitions, rhymes, or etymologies from model weights. Every factual query routes through either `FastPathRouter` (<15 ms) or `LexiconToolRegistry` (8 tools reading `lexicon.db` and writing `studio.db`), while the LLM synthesizes concise spoken replies and creative connections from real retrieved rows.

### 4. Reactive UI & State Persistence
- Activity-scoped ViewModels (`DossierViewModel`, `EtymologyViewModel`, `StudioViewModel`, `AiVoiceViewModel`) keep search results, bloomed root cousins, canvas coordinates, and lyric scratchpads intact across tab switches.
- Voice navigation events flow from `LexiconToolRegistry`'s `open_word` tool through an app-level `MutableSharedFlow<NavigationEvent>` collected by `MainActivity`.
