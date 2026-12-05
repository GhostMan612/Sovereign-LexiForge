# Performance Profiling Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 4 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `performance_profiling_complete_masterbook_7_mxry.pdf` — Performance Profiling Complete 10-Pack Masterbook, all 10 packs, 21 pp (Profiling Mindset/Metrics/Flamegraphs; Android Perfetto/Trace/Frame Jank; Android Startup & Baseline Profiles; Memory/GC/Native Heaps/Leaks; Real-Time C++ & Audio DSP/JUCE; Python/FastAPI/Async I/O; SQLite/Room/sqlite-vec; GPU/Compose/Shaders/Thermals; Benchmarks/Load Tests/CI Gates; Visual Gallery/Decoder/Index)

Fit here, first: Pack 2 Perfetto/Jank (G1-1 drawWithCache per-frame invalidation, G1-3 per-node composables), Pack 3 Startup/Baseline Profiles (cold start, GGUF load, no Baseline Profile, K2), Pack 4 Memory (GGUF 491 MB–2.1 GB, no onTrimMemory), Pack 7 SQLite/Room (933k-word lexicon, FTS5, K6 migration infra), Pack 8 GPU/Compose (orb AGSL glow Q2, Root Map drawText Q3), Pack 9 Benchmarks (Macrobenchmark + Microbenchmark lexicon parse). Caveats: the book's figures are unsourced ranges — guidance, not measurements for this app; JankStats/FrameMetrics are NOT covered (in-app frame measurement still has no source in any set); VACUUM is build-time only, never on-device against the shipped lexicon asset.

Working notes (tuned to this repo): `~/workspace/research_notes/performance-profiling-master-handbook-notes.md` on Phoenix's side.
