# System Architecture — Sovereign LexiForge

Sovereign LexiForge is engineered as a **strictly offline-first native Android application** with clear separation between immutable linguistic knowledge (`lexicon.db`), mutable user creative work (`studio.db`), and pluggable AI inference (`LlmProvider`).

## High-Level Topology

```mermaid
flowchart TB
    UI["Jetpack Compose UI (Dossier, Root Map, Mind Map, Voice Orb, Settings)"]
    VM["Activity-Scoped ViewModels (DossierVM, EtymologyVM, StudioVM, AiVoiceVM)"]
    FP["FastPathRouter (deterministic offline commands)"]
    ORCH["AiOrchestrator (Bounded ReAct: 3 hops local / 4 cloud)"]
    TOOLS["LexiconToolRegistry (11 Grounded Tools)"]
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

#### Lexicon journal mode: DELETE by design (audit m22, 2026-12-04)
The lexicon asset stays in **DELETE journal mode, read-only, with no WAL / `busy_timeout` pragmas** — benign by design, not an oversight. Verified at `main` @ `1f23eed`:
- The app opens the lexicon strictly read-only: `SQLiteDatabase.openDatabase(..., SQLiteDatabase.OPEN_READONLY)` (`LexiconRepository.kt:26`); candidate files are validated through the same read-only open (`validateDatabaseFile`, `:190-195`).
- The ETL builds the asset in a single-writer batch process and explicitly finishes in DELETE mode: `PRAGMA journal_mode = DELETE` in `finalize_db` (`etl/build_lexicon.py:837`), before `ANALYZE`/`VACUUM`. (The build uses `journal_mode = MEMORY` mid-build for speed, `:864` — the shipped file is DELETE.)
- There is no concurrent reader/writer contention to resolve, so WAL buys nothing and `busy_timeout` has nothing to time out on.
- `replaceDatabase()` (`LexiconRepository.kt:202-240`) swaps only `lexicon.db` ↔ `lexicon.db.bak` and rolls back by moving the `.bak` back; it never moves or deletes `-wal`/`-shm` sidecars. Switching the asset to WAL would orphan those sidecars on swap and on rollback.
- **Rule:** do not add pragmas to the lexicon connects "for completeness". `busy_timeout=5000` belongs in exactly two places, *if* they ever need it: (a) the ETL build connection, if a future build ever writes from more than one process (it does not today); (b) the Room `studio.db` connection, if Mind Map writes ever collide with reads — verify before adding.
- Correction to the audit's wording: the finding said "no foreign-key pragmas on any connect", but the ETL build connection *does* enable them — `etl/schema.sql:1` sets `PRAGMA foreign_keys = ON`, and the build executes `schema.sql` (`etl/build_lexicon.py:865`). The app's read-only opens do not set it, and do not need to: the app never writes to the lexicon. Future audits should cite this note instead of re-filing m22.

### 2. Native `llama.cpp` JNI Layer (`android/app/src/main/cpp/`)
- Targets **`arm64-v8a` only** (NDK 27, CMake 3.22, pinned `llama.cpp` `v1.0.0-b12359-b1b770d` via CMake `FetchContent`).
- Packages `liblexiforge_llama.so`, `libllama.so`, `libggml*.so`, and `libc++_shared.so` directly inside the APK.
- Caches model, context, and sampler per GGUF file path; executes strictly on `Dispatchers.Default` with CPU-only inference (`n_gpu_layers = 0`). `nCtx` is device-tier driven (`1024` LITE / `2048` BALANCED & PRO) and `nThreads = (cores / 2).coerceIn(2, 4)`; `maxTokens = 192`, `temp = 0.2`, `top_p = 0.9`, `min_p = 0.05`, with a 30 s generation budget checked between decode steps. A static system-prefix KV cache keeps persona + tool-signature KV across turns: Turn 1 encodes prefix + suffix (cold prefill), Turn 2+ only re-encodes the turn suffix at `pos = cachedPrefixLen` after `llama_memory_seq_rm` trims stale suffix KV.
- Releases native handles via `nativeClose()` on engine switch or teardown.
- `LocalGgufLlmProvider` sends a stable ChatML system block with one-line signatures and a separate user/tool-context suffix. Only system KV is reused; previous user text, tool results and generated tokens are removed before the next completion. A changed tool set, model/context rebuild, failed decode, or `nativeClose()` invalidates the prefix cache. Full JSON Schemas remain exclusive to the cloud provider.

### 3. Deterministic Grounding Over LLM Memory
The intended grounding path is `FastPathRouter` or `LexiconToolRegistry` (11 tools reading `lexicon.db` and writing `studio.db`). A model can still ignore tool instructions; this is not a factual-accuracy guarantee. GGUF uses at most 3 tool hops and cloud 4, each capped at 4 calls, followed by a no-tool final completion if needed. See the [measured SQL evidence](docs/benchmarks/lexicon_queries.md); no blanket FastPathRouter latency guarantee is asserted.

### Settings, Downloads & Shared State
- Cloud fields are local drafts until Apply or an engine toggle. Rate-only changes persist and update TTS without calling `configureAi()` or unloading GGUF.
- API keys use Android Keystore AES-GCM with a fresh IV; ordinary preferences contain no new plaintext key. Successful legacy migration removes `boost_api_key`; a failed Keystore migration keeps the old value for recovery and surfaces an actionable warning.
- Lexicon queries hold a read lock for their entire cursor lifetime; invalidation holds the write lock. Dossier/etymology loaders cancel prior jobs before publishing results.
- Room's transactional `StudioDao.pinWord()` is shared by voice tools and UI. Lyrics are replaced transactionally and use dictionary syllable counts, with unknown-token estimates explicitly labeled.
- Downloads use connection/read timeouts, compressed-byte progress, length/header or SQLite quick-check/schema validation, and a final atomic move.

### 4. Reactive UI & State Persistence
- Activity-scoped ViewModels (`DossierViewModel`, `EtymologyViewModel`, `StudioViewModel`, `AiVoiceViewModel`) keep search results, bloomed root cousins, canvas coordinates, and lyric scratchpads intact across tab switches.
- Voice navigation events flow from `LexiconToolRegistry`'s `open_word` tool through an app-level `MutableSharedFlow<NavigationEvent>` collected by `MainActivity`.
