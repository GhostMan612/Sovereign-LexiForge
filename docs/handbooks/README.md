# Handbooks

Reference set handed over by Glenn, 4 Dec 2026. Keep in repo so any agent working the app can read the same source.

## Kotlin & Android Complete 10-Pack Masterbook

- `kotlin_android_complete_10_pack_masterbook_6_b7lf.pdf` — Kotlin & Android Complete 10-Pack Masterbook, all 10 packs, 25 pp (Core Kotlin/Coroutines/Flow; Architecture/Room/Hilt/WorkManager; Gradle/NDK/16KB/ADB; Networking/OkHttp/Offline-First Sync; Lifecycle/Process Death/SavedState/Navigation; Foreground Services/Notifications/Doze; Scoped Storage/MediaStore/SAF/DataStore; Performance/Memory/StrictMode/Baseline Profiles; Kotlin Testing/Turbine/Migrations/Compose UI QA; Visual Gallery/Decoder/Index)

This 10-pack SUPERSEDES the 4-pack set previously on this branch (master + 4 individual pack PDFs, removed in this commit). Packs 1–3 are unchanged from the 4-pack; Packs 4–9 are new; Pack 10 is the revised gallery.

New packs that matter most here: Pack 5 Lifecycle (orb/active-word state, am kill test, mic-permission launcher), Pack 6 FGS (Voice Orb microphone FGS; 6-hour quota pushes dataSync to WorkManager), Pack 8 Performance (cold start, GGUF native heap, LMK budget, StrictMode), Pack 9 Testing (M16 soundItOut, Turbine FakeLexiRepo, lexicon migration tests).

Working notes (tuned to this repo): `~/workspace/research_notes/kotlin-android-master-handbook-notes.md` (1,539 lines) on Phoenix's side, with a changelog at the top.

## Android Graphics Complete 10-Pack Masterbook + Git/CI-CD Master Handbook

- `android_graphics_complete_masterbook_17_vmh9.pdf` — Android Graphics Complete 10-Pack Masterbook, all 10 packs, 21 pp (Filament & .filamat PBR; Lottie & DotLottie; Compose Canvas, Path & AGSL; JankStats & FrameMetrics; Compose Layer & RenderEffect; Filament glTF, IBL & Picking; Compose Motion & Shared Elements; Surfaces, Vulkan & GLES; GPU Profiling & Screenshot QA; Master Index & Visual Gallery). This is the 10-pack EXPANSION of the original 4-pack (Packs 1–3 reproduced verbatim — footers still read "Pack 1 of 4"; Packs 4–9 new; Pack 10 revised).
- `git_cicd_master_handbook_2_xwvx.pdf` — Git / CI-CD Master Handbook, all 4 packs (unchanged).

Fit here, first: Pack 4 (JankStats & FrameMetrics — FIRST in-app frame measurement coverage in ANY set; G1-1 measurement: tag the route, read frameDurationOverrunNanos), Pack 5 (graphicsLayer/RenderEffect — G1-1 fix direction; PulsingHudBadge is the orb-ring shape ONCE the RMS signal exists — no pack creates the signal), Pack 3 §3.3 (drawText — G1-3 fix shape), Pack 7 (sharedElement Dossier morph, sharedBounds expanding node cards; springs already proven in the repo), Pack 9 (Paparazzi goldens for Mind Map/Root Map/orb, gfxinfo p95 on Release).

Verified repo facts (main 269d193, re-checked 5 Dec): G1-1 STILL LIVE (MindMapStudioScreen.kt:165 — drawWithCache reads state.nodes/edges, scale, pan, live drag; fresh Path() per edge inside the cache block; do not fix on theory — measure first). G1-2 STILL OPEN (onRmsChanged still an empty no-op, AndroidVoiceEngines.kt:132, m42 open; zero AGSL/RuntimeShader/ShaderBrush hits repo-wide; minSdk 26 so the gradient fallback is load-bearing). G1-3 STILL OPEN (StudioNodeCard per-node composables with offset { IntOffset… }, key(node.id); zero rememberTextMeasurer/drawText hits). T2 NEITHER STILL HOLDS (zero Filament/Lottie hits repo-wide; Packs 6+8 make the Filament path more buildable, but neither supplies the missing RMS signal and there is still no 16 KB proof path). Zero hits for the new packs anywhere (no JankStats/FrameMetrics/androidx.metrics, no RenderEffect/graphicsLayer, no sharedElement/SharedTransitionLayout, no Paparazzi/Roborazzi/Macrobenchmark, no AndroidExternalSurface/SurfaceView/TextureView).

Corrections: the new 15-row decoder is NOT a superset of the 4-pack's 13-row decoder — 7 rows dropped (including the matc version-mismatch row — the single most important Filament survival rule — and the drawText/G1-3 row), 2 survive only in generalized form; both decoders and both rule lists are kept in the notes (§10.7 retains the full 4-pack 13-row decoder). Pack 4's version pin is stale — book prints metrics-performance:1.0.0-beta01; stable 1.0.0 released 8 Oct 2025. Pack 7's shared-element example has a real code bug as printed (itemId undefined — fixed to "card-$id" in the notes). Pack 9 pins no Paparazzi version (stable 1.3.5, Oct 2026); its adb commands hardcode Glenn's serial ZT4222BMWN and com.sovereign.lexiforge. Gaps closed: Gap 2 (RenderEffect/blur) by Pack 5; Gap 3 (no measurement) by Packs 4+9; Gap 4 (16 KB) partially. Still open: Gap 1 (no bitmap/EXIF content at all — no help for Vision/Tagger B2) and Gap 5 (no Canvas hit-testing/gesture topic, narrowed by Pack 7's drag example).

Working notes (tuned to this repo): `~/workspace/research_notes/android-gfx-master-handbook-notes.md` (757 → 1,697 lines) on Phoenix's side.

### Update — Git / CI-CD 10-Pack (Dec 2026)

The Git/CI-CD 4-pack PDF has been swapped for the Git / GitHub Actions Complete 10-Pack Masterbook (`git_github_actions_complete_masterbook_5_xshs.pdf`, 20 pp). The Android Graphics 10-Pack PDF is untouched. Packs 1–3 reproduced verbatim; Packs 4–9 new (Worktrees/Bisect/Clean Rebase; Supply-Chain & 40-Char SHA Pinning; Release Engineering & Attestations; Portability & Composite Actions; Rulesets/CODEOWNERS/PR Hygiene; .gitattributes/Hooks/Secret Purge); Pack 10 revised (20-row superset decoder — all 13 original rows preserved + 7 new).

Fit here: Pack 6 (release.yml — the direct answer to G3-4/G4-4; its R8 mapping.txt archive row closes the K2 gap), Pack 8 (LexiForge main is still NOT branch-protected — API 404, re-checked 5 Dec; no CODEOWNERS, no rulesets anywhere; "require branches to be up to date" would force rebases on every push during a wave — skip it in any ruleset adoption), Pack 5 (SHA pinning — LexiForge is tag-pinned, not SHA), Pack 4 (git bisect run is the tool for the 16fc9ba installedModels breakage), Pack 7 (the mawk/strtonum trap — the Gradle book's Pack 6 script is broken on ubuntu-latest's mawk; use python3). LexiForge ci.yml has since gained top-level permissions: { contents: read } but still has no concurrency/paths and still runs only testDebugUnitTest — and it has the same M7-shaped gap as the Tagger (pull_request: branches: [main] — non-main-base PRs get no CI there either). Pack 8 §2 names the token-scope limit IN THE BOOK ITSELF (first handbook to state it). Pack 8's draft-PR lifecycle command VIOLATES Glenn's Rule 11 (gh pr ready && gh pr merge --squash --delete-branch — the && does not save it).

Working notes: ~/workspace/research_notes/git-cicd-master-handbook-notes.md (595 → 1,320 lines) on Phoenix's side.

## QA Master Handbook

- `qa_master_handbook_5_wxwl.pdf` — Testing & QA master set, all 4 packs (test pyramid/unit/doubles, integration/contract/DB/API, E2E/Compose UI/ADB/CI gates, capstone)

Fit: K2 (CI never builds a minified release) → Pack 3 lintVitalRelease; K4/K5/K7 StateFlow gaps → Pack 2 Turbine; M16 soundItOut → Pack 1 Fake + observable outputs. Note: QA Pack 3 §4 YAML pins actions by tag (@v4), contradicting the Git/CI-CD notes' Pack 3 rule (full 40-char SHA pins) — resolved in favor of SHA pins. --cov-fail-under=80 is aspirational, not a drop-in — ratchet, don't impose. Template C and the YAML starter write .github/workflows/ci.yml — blocked from this VM (token scope), draft-from-here / Glenn-applies-it.

Working notes (tuned to this repo): `~/workspace/research_notes/qa-master-handbook-notes.md` on Phoenix's side.

Note: the Kotlin Android handbook set lives on sibling branch `docs/handbooks-kotlin-android-2026-12-04` (PR #24) and the Graphics + Git/CI-CD sets on `docs/handbooks-android-gfx-git-cicd-2026-12-04` (PR #32) — if any land together, the README.md files need a one-line merge.

## Performance Profiling Complete 10-Pack Masterbook

- `performance_profiling_complete_masterbook_7_mxry.pdf` — Performance Profiling Complete 10-Pack Masterbook, all 10 packs, 21 pp (Profiling Mindset/Metrics/Flamegraphs; Android Perfetto/Trace/Frame Jank; Android Startup & Baseline Profiles; Memory/GC/Native Heaps/Leaks; Real-Time C++ & Audio DSP/JUCE; Python/FastAPI/Async I/O; SQLite/Room/sqlite-vec; GPU/Compose/Shaders/Thermals; Benchmarks/Load Tests/CI Gates; Visual Gallery/Decoder/Index)

Fit here, first: Pack 2 Perfetto/Jank (G1-1 drawWithCache per-frame invalidation, G1-3 per-node composables), Pack 3 Startup/Baseline Profiles (cold start, GGUF load, no Baseline Profile, K2), Pack 4 Memory (GGUF 491 MB–2.1 GB, no onTrimMemory), Pack 7 SQLite/Room (933k-word lexicon, FTS5, K6 migration infra), Pack 8 GPU/Compose (orb AGSL glow Q2, Root Map drawText Q3), Pack 9 Benchmarks (Macrobenchmark + Microbenchmark lexicon parse). Caveats: the book's figures are unsourced ranges — guidance, not measurements for this app; JankStats/FrameMetrics are NOT covered (in-app frame measurement still has no source in any set); VACUUM is build-time only, never on-device against the shipped lexicon asset.

Working notes (tuned to this repo): `~/workspace/research_notes/performance-profiling-master-handbook-notes.md` on Phoenix's side.

## MCP Servers & Agent Orchestration Complete 10-Pack Masterbook

- `mcp_servers_agent_orchestration_complete_masterbook_8_vmad.pdf` — MCP Servers & Agent Orchestration Complete 10-Pack Masterbook, all 10 packs, 21 pp (MCP Architecture/JSON-RPC/Transports; Python FastMCP Servers; TypeScript MCP SDK; Tool Schema Design; Security/Sandboxing/Path Guards/Auth; Hybrid MCP + REST Bridges, DAW/Godot/Ollama; Multi-Agent Orchestration/State Machines/Handoffs; Context Management/RAG/Memory Hygiene; Testing/Debugging/Evaluating MCP Servers; Visual Gallery/Decoder/Index)

Fit here: Pack 6 (Ollama/GGUF bridge behind an MCP tool), Pack 4 (lexicon/voice tool schemas), Pack 9 (protocol + stdout-purity tests), Pack 5 (path jail for lexicon downloads). Caveat: Pack 2's FastMCP templates do not apply verbatim to Glenn's hand-rolled stdlib MCP servers (vault + overlay, protocol 2024-11-05) — migration target, not current code.

Working notes (tuned to this repo): `~/workspace/research_notes/mcp-servers-agent-orchestration-master-handbook-notes.md` on Phoenix's side.

## Android Gradle KTS / NDK / 16 KB Complete 10-Pack Masterbook

- `android_gradle_kts_ndk_16kb_complete_masterbook_13_4qnk.pdf` — Android Gradle KTS / NDK / 16 KB Complete 10-Pack Masterbook, all 10 packs, 21 pp (Gradle KTS & Version Catalogs; Build Types & Product Flavors; BOMs/KSP/Convention Plugins; R8 Shrinking & ProGuard Rules; Android NDK/CMake/ABIs; Play Store 16 KB Compliance; APK/AAB Signing & Bundletool; Build Speed & Cache Isolation; Android CI/CD & Release Gates; Master Index & Visual Gallery)

Fit here, first: Pack 6 (16 KB — K1: this repo is NDK r27, flag required, absent; Pack 10 Prompt 1 is the pre-written K1 work order), Pack 4 (R8 — K2: the release block exists, CI never builds it), Pack 9 (CI — K2 fix: assembleProRelease + 16 KB gate + mapping.txt archive), Pack 1 (no libs.versions.toml anywhere), Pack 3 (Room-heavy, KSP), Pack 7 (no Upload Key anywhere). Verified repo facts: ndkVersion "27.0.12077973", compileSdk/targetSdk 35, minSdk 26, arm64-v8a only, isMinifyEnabled = true + proguard-android-optimize but NO isShrinkResources, NO ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES, NO -Wl,-z,max-page-size=16384, versionName 0.1.0-alpha (stale); CI runs ONLY ./gradlew :app:testDebugUnitTest — no assembleRelease, no lint, no 16 KB gate, no mapping.txt archive.

Corrections: the Pack 6 CI script is BROKEN as written — strtonum() is a gawk extension; ubuntu-latest runners have mawk, which does not have it. Do not copy the script verbatim (call gawk explicitly, or compare the hex alignment string directly; it also only checks lib/arm64-v8a/*.so). The book corrects the Kotlin notes on NDK r28: r27 WITH the flag, or r28+ (default) — pass the flag explicitly on both until a readelf gate proves the default. Pack 9's workflow is tag-pinned (not SHA-pinned), has no paths: filter (docs-only pushes run the full Android build), and no concurrency: cancel-in-progress. The book never names the Play target-SDK deadline (API 36 since 31 Aug 2026; API 35+ updates blocked from 1 Feb 2027) — dated edge, K1's deadline.

Decisions for Glenn: D1 libs.versions.toml adoption; D2 NDK 16 KB flag adoption (K1, dated 1 Feb 2027); D3 CI builds the minified release (K2 — workflow changes are token-blocked, draft-from-here, Glenn applies); D5 free/pro flavors (product decision); D6 Upload Key & signing route (open from the Windows book D1).

Working notes (tuned to this repo): `~/workspace/research_notes/android-gradle-kts-ndk-16kb-master-handbook-notes.md` (1,142 lines) on Phoenix's side.

## Android Audio / Oboe / Whisper Complete 10-Pack Masterbook

- `android_audio_oboe_whisper_complete_masterbook_12_1mxg.pdf` — Android Audio / Oboe / Whisper Complete 10-Pack Masterbook, all 10 packs, 21 pp (Android Audio Stack & APIs; Oboe C++ Shell & Prefab; Disconnects/Buffers/XRuns; Lock-Free JNI Audio Bridges; Mic/AudioFocus/Foreground; Voice DSP/Resampling/VAD; On-Device whisper.cpp; Playback/Media3/Metronomes; Audio Testing/Latency/CI; Master Index & Visual Gallery)

Fit here: Pack 5 (orb's missing mic FGS — Android 14+ FGS microphone), Pack 6 (orb pre-processing: HPF + VAD front-end), Pack 8 (flow-engine metronome — verify sample-counted vs delay-based), Pack 9 (audio tests), Pack 1 (audio stack), Pack 3 light (BT rate-change rule). The book's examples name MemoirForge, not LexiForge — guidance transfers, package names don't.

Corrections, verified in code: LexiForge has NO AudioRecord, NO mic FGS — the voice path is platform STT only (SpeechRecognizer + TextToSpeech, AndroidVoiceEngines.kt, error-integer map incl. STT error 11 recovery). The manifest declares only RECORD_AUDIO + INTERNET — no FOREGROUND_SERVICE, no service. Native side is llama.cpp/GGUF only. Packs 5–6 are NEW WORK for the orb, not descriptions of it. Oboe pin 1.9.3 is stale — current is 1.11.2 (Nov 23, 2026).

Decisions for Glenn: D3 LexiForge mic FGS; D4 flow-engine metronome timing verification.

Working notes (tuned to this repo): `~/workspace/research_notes/android-audio-oboe-whisper-master-handbook-notes.md` (1,377 lines) on Phoenix's side.

## Offline Knowledge Graph / sqlite-vec / ETL Complete 10-Pack Masterbook

- `offline_kg_sqlite_vec_etl_complete_masterbook_16_f3cb.pdf` — Offline Knowledge Graph / sqlite-vec / ETL Complete 10-Pack Masterbook, all 10 packs, 21 pp (Single-File Graph + Vector DB; Graph Schema & Recursive CTEs; sqlite-vec Vector Search; Hybrid FTS5 + vec0 + Graph; Idempotent Python ETL; Embeddings/Chunking/Caching; Packaging Read-Only SQLite DBs; Android Prebuilt DB + sqlite-vec; ETL Testing & Golden QA; Master Index & Visual Gallery)

Fit here, first: Packs 3 + 4 + Prompt 2 — the full MC-M8 adoption spec (RAG is FTS5-only, sqlite-vec absent, no RRF; Prompt 2 is the pre-written MC-M8 work order). Packs 5 + 7 + Prompt 1 — the ETL (2-pass shape and DELETE + ANALYZE + VACUUM finalize already there; gaps are idempotent ON CONFLICT upserts, deterministic slugs, dead-letter rejects, the integrity_check gate, user_version, zstd packaging, SHA-256 manifest). Pack 2 — findRootCousins: CTE depth-capped at 10 with NO visited-path guard and NO LIMIT (LexiconRepository.kt:749 — PF-M15 confirmed in code; the book's instr(path,…) guard + LIMIT is the fix). Pack 8 — LexiconDownloadManager is the live version. Pack 9 — pytest suite exists; idempotency-x2 + Recall@5 are gaps.

Corrections, verified in code: the FTS5 sanitizer and tokenizer already match the book (lexicon_fts uses tokenize = 'porter unicode61', identical). The schema is typed tables, not the book's nodes/edges/JSONB — no JSONB, no WITHOUT ROWID, and etl/schema.sql has NO indexes at all beyond PKs and FTS5 (no reverse covering index on either edge table); the book's schema would be a migration. ETL already does half of Pack 7 (journal_mode=DELETE + ANALYZE + VACUUM at etl/build_lexicon.py:837–839, FTS5 rebuild at :795, db_meta schema_version '2' at :820–822). Pack 8's Kotlin snippet does NOT decompress the .zst it describes — do not paste verbatim. Dims must be 768d (or the hub's 256d truncated EmbeddingGemma), never the book's 384d MiniLM default. Pack 7's page_size=4096 is NOT the 16 KB ELF rule — do not conflate them. NOTE: sqlite-vec + RRF k=60 are already built in the Pathfinder hub (store.py + fusion.py) — do not propose adding them there; MC-M8 is a LexiForge item.

Decisions for Glenn: D1 adopt sqlite-vec + RRF or stay FTS5-only; D2 JSONB migration vs keep typed schema; D3 add the missing Pack 7 finalize steps to the ETL; D7 findRootCousins cycle guard + LIMIT.

Working notes (tuned to this repo): `~/workspace/research_notes/offline-kg-sqlite-vec-etl-master-handbook-notes.md` (1,338 lines) on Phoenix's side.

## SQL / SQLite Complete 10-Pack Masterbook

- `sql_sqlite_complete_masterbook_2_1837.pdf` — SQL / SQLite Complete 10-Pack Masterbook, all 10 packs, 24 pp (Core Queries, Joins, Grouping & CTEs; FTS5, JSONB, sqlite-vec & Graph CTEs; Indexing, WAL PRAGMAs, Migrations & Pitfalls; Window Functions & Keyset Pagination; Transactions, WAL & Lock Elimination; Schema Craft: STRICT & Triggers; Covering Indexes & EXPLAIN PLAN; Migrations, Backups & Recovery; Python, Room, Node & CI Gates; Schema Gallery & Master Index). This is the 10-pack EXPANSION of the original 4-pack (Packs 1–3 reproduced verbatim; Packs 4–9 new; Pack 10 revised — decoder is a TRUE superset, all 10 original rows preserved + 8 new, unlike the Graphics book's decoder regression).

Fit here, first: Pack 7 (the headline gap — etl/schema.sql has ZERO CREATE INDEX statements; no indexes at all beyond PKs and FTS5; the findRootCousins recursive join SCANs etymology_edges once per depth level). Pack 4 (findRootCousins top-1 rewrite — the query's hand-rolled arithmetic composite rank key MIN(depth*10^15 + …) should become ROW_NUMBER() OVER (PARTITION BY lemma_lower …), folded into the PF-M15 fix) + Pack 10 decoder (depth < N + LIMIT — the + LIMIT is new and correct) + Pack 9 cheat strip (bounded recursion, third restatement). Pack 6 (STRICT/WITHOUT ROWID for the ETL asset — NOT for Room-managed tables, which need Callback DDL). Pack 8 (K6 migration spec — 12-step atomic table rebuild). Pack 9 (ETL pytest plan gate; Room schema export needs D3 first — exportSchema = false today). Pack 3 (5-PRAGMA block correctly scoped to app-managed DBs, NOT the shipped asset).

Corrections, verified in code: findRootCousins (PF-M15) re-verified STILL LIVE at LexiconRepository.kt:749 (CTE depth-capped at 10, no visited-path guard, no LIMIT — the query ends ORDER BY rank_key ASC, lemma_lower ASC with no LIMIT). The 5-PRAGMA block does NOT apply to the shipped lexicon asset — LexiconRepository.kt:28 comments "No WAL/busy_timeout pragmas" and :43 confirms PRAGMA user_version is intentionally unused; the asset is journal_mode=DELETE so a download never orphans -wal/-shm sidecars. Do NOT "fix" the lexicon open path to add WAL. (The Studio DB, by contrast, sets none of the 5 PRAGMAs — plain Room.databaseBuilder(...).build(), no Callback — Pack 9's Room row is the fix shape.) The ETL does NOT use explicit BEGIN IMMEDIATE (no BEGIN IMMEDIATE and no isolation_level setting; relies on Python sqlite3's default implicit transactions with conn.commit() at phase boundaries) — the 4-pack notes' "already the shape of build_lexicon.py" is only half true. Pack 9's plan-gate test assertion is BROKEN as printed (asserts "SCAN" not in plan, but a covering-index scan prints as "SCAN … USING COVERING INDEX" — it rejects even the fastest scan form; same flaw in the Pack 10 decoder row). Pack 8's 12-step rebuild omits trigger/view re-creation (DROP TABLE also drops dependent triggers and views). Pack 10 Template 2 is the ready-made hostile-audit prompt for the next audit lens. The single-writer rule is now agreed by three books (KG book's WAL serialization note, Python Pack 7's SQLite WAL queue, this Pack 5) — house rule for any WAL-mode writer.

Decisions for Glenn: D1 ETL schema — add indexes (equality-first) + STRICT? (asset at db_meta v2 — a version decision); D2 findRootCousins — visited-path guard + LIMIT + ROW_NUMBER() rewrite; D3 Studio Room — migration infra (K6) via Pack 8's 12-step rebuild + exportSchema = true + MigrationTestHelper, plus WAL + busy_timeout Callback.

Working notes (tuned to this repo): `~/workspace/research_notes/sql-sqlite-master-handbook-notes.md` (297 → 1,103 lines) on Phoenix's side.

## Testing / QA Master Complete 10-Pack Masterbook

- `testing_qa_complete_masterbook_v1_2.pdf` — Testing / QA Master Complete 10-Pack Masterbook (v1.2 Patched: Full QA-M14 & QA-M15), all 10 packs, 21 pp (Test Pyramid, Unit Tests & Doubles; Integration, Contract, DB/API & Flow Testing; E2E, Compose UI, ADB Device QA & CI Gates; Property-Based Testing, Fuzzing & Mutation Testing; Snapshot, Visual Regression & Golden-File Testing; Async, Concurrency, Race-Condition & Stress Testing; AI, RAG & Agent Evaluation: Golden Sets & Recall@K; Performance, Load & Soak Testing; Flaky-Test Triage, Coverage Strategy & Quality CI; QA Strategy Gallery & Master Index). This is the 10-pack EXPANSION of the original 4-pack (Packs 1–3 reproduced verbatim; Packs 4–9 new; Pack 10 revised — 20-row superset decoder, all 13 original rows preserved + 7 new; the 4-pack's Top 8 Golden Rules and Templates A–C are NOT reprinted — retained in the notes §10.5/§10.6, still valid).

Fit here, first: Pack 2 (QA-M1/M2/M3 — "never mock SQL"; Pack 6 §2 adds debounce/cancel timelines), Pack 3 (QA-M11/M12/M13/M16/M17), Pack 5 (Paparazzi, QA-M13/14 visual half), Pack 6 (M4 serialisation half + debounce), Pack 7 (FTS5 Recall@5; MC-1 tool-call accuracy = ToolSpec schema test), Pack 8 (Macrobenchmark + JankStats + LeakCanary), Pack 4 (mutation audit first on critical guards — QA-M2's mock call-count tests are what a mutation run exposes: flip an operator inside a DAO query and the mock test still passes).

Corrections, verified in code: Pack 3 §4's starter is INSUFFICIENT for QA-M11 as the audit framed it (QA-M11 needs lintVitalRelease AND assembleRelease — the audit's correction: lintVitalRelease does NOT run R8; the starter runs lint only — do not copy it verbatim and claim QA-M11 closed). Internal contradiction resolved in favor of Pack 9 (Pack 3 §4 CI starter is tag-pinned @v4 while Pack 9 §2 template is SHA-pinned — both Pack 9 pins VERIFIED real: checkout v4.2.2, upload-artifact v4.6.2 19 Mar 2025; first CI template in any handbook SHA-pinned as printed; caveats: v4.6.2 predates the Dec 2025 punycode fix — v7 exists; template assumes uv while the hub has no uv.lock; no paths: filter, no concurrency:). Decoder is a strict superset — no regression. Remaining gaps with no source in any pack: rotation/config-change testing (QA-M14); device-result recording format (QA-M15 — a process gap, PR-template checkbox or log, not a test); Pack 5 pins no Paparazzi version (use 1.3.5 per the Graphics notes). Re-verified test state: zero Turbine hits, androidTest/ absent, @Test count 239 (matches audit #5), 2 CI jobs, zero Paparazzi/Roborazzi, zero Kotest.

Working notes (tuned to this repo): `~/workspace/research_notes/qa-master-handbook-notes.md` (627 → 1,611 lines) on Phoenix's side.

### v1.1 (5 Dec 2026) — Patched (QA-M14 & QA-M15)

Patch revision, not an expanded edition: still 21 pp, same Pack-10-first layout; the full-text diff is 43 lines with exactly ONE content change site (two callouts on Pack 9 p.1) plus one typographic re-flow. Title metadata names the patch scope ("v1.1 Patched: QA-M14 & QA-M15") but "v1.1"/"Patched" appear nowhere in the body text — the revision is identifiable only via the filename/metadata, hence the PR retitle.

- **C1 — QA-M14 (book) Rotation & Config-Change Resilience, NEW (gap FIXED in-book):** Pack 9 p.1 callout — `ActivityScenario.recreate()` + Compose `StateRestorationTester` survive rotation, dark-mode flips, and process death via `SavedStateHandle`/`rememberSaveable`, zero duplicate collectors. Caveats: a callout, not a section — no example test body, no CI placement, no decoder row (still 20 rows). Re-verified 5 Dec against LexiForge main 20a91db: zero hits — the gap is still open in code; the book now provides the pattern. (Book QA-M14 = rotation = TQ-M7 / audit-#5 QA-M16; keep the qualified form — audit #28 QV-C1.)
- **C2 — QA-M15 Physical-Device Result Format, NEW (gap FIXED in-book):** Pack 9 p.1 callout — record every hardware smoke run in a versioned table/JSON: `device_model`, `android_api`, `git_sha`, `cold_start_ms`, `peak_rss_mb`, pass/fail evidence. Caveats: no storage location, no example JSON, **no timestamp and no test/suite name** in the field list. Re-verified 5 Dec against main 20a91db: no device-results log exists yet. — Update 8 Dec 2026 (main 13974274): the log now exists — `docs/qa/README.md` + `docs/qa/runs/<date>_<sha>.json` per run (PR #83, Phase 3 override of the book's single-file shape); no run JSON recorded yet.
- **C4 REGRESSION — 24-hour quarantine SLA DROPPED:** v1's "Fix flakes within 24 hours or quarantine with a tracked issue" appears nowhere in v1.1. Carried as a workspace rule (D13), not book content.
- **C5 REGRESSION — test-data builders DROPPED:** v1's `make_user(role="admin")` factory pattern is gone entirely, no replacement. Sound pattern, already in use elsewhere — carried as standing practice (D14), not book content.
- **C6/C7 UNCHANGED (still wrong):** Pack 3 §4 YAML starter still tag-pins `actions/checkout@v4` / `actions/upload-artifact@v4` (resolve in favor of Pack 9's SHA-pinned template); `--cov-fail-under=80` still printed as a hard gate in three places — ratchet, don't impose.
- Everything else byte-identical (decoder, index, CI templates, Packs 1–8). **Lens: DELTA track, not a full re-audit.**

### v1.2 (6 Dec 2026) — Patched (Full QA-M14/QA-M15)

Patch revision, not an expanded edition: still 21 pp, same Pack-10-first layout; exactly ONE content change site (the Pack 9 p.1 QA-M15 callout, revised) plus the title-metadata bump. The v1.1 callouts were thin; v1.2 finishes the QA-M15 half.

- **C2 FIXED WITH QUALIFICATIONS — QA-M15 callout revised:** the Pack 9 p.1 callout now prints a storage path (`docs/qa/device_results.json`), adds `timestamp_utc` and `suite_name` to the field list, and prints the field list as a JSON object. The v1.1 caveats (no storage location, no timestamp, no test/suite name, no example JSON) are all closed in-book. Qualifications (audit #29 QVV-C1): `suite_name` narrows the book's `test_or_suite_name` to suite-only; the book's single-file shape (`docs/qa/device_results.json`) is NOT the adopted shape — QA D15 decides one JSON per run at `docs/qa/runs/<date>_<sha>.json` (PR #83, `docs/qa/README.md`); the book still prints no status enum or field types. Read "FIXED" as the format spec being complete, not the log existing in code.
- **C4 PARTIALLY RESTORED — 24-hour quarantine SLA:** the 24-hour rule is back, but for flakes only — the v1 wording ("Fix flakes within 24 hours or quarantine with a tracked issue") returns in narrowed form. Still carried as a workspace rule (D13) alongside the book text.
- **C5 STILL DROPPED — test-data builders:** `make_user(role="admin")` factory pattern still absent, no replacement. Carried as standing practice (D14), not book content.
- **C6/C7 STILL WRONG (unchanged):** Pack 3 §4 YAML starter still tag-pins `actions/checkout@v4` / `actions/upload-artifact@v4` (resolve in favor of Pack 9's SHA-pinned template); `--cov-fail-under=80` still printed as a hard gate — ratchet, don't impose.
- **C10 NEW — title overstates:** the "Full QA-M14/QA-M15" title claims more than the book delivers — QA-M14 is still only the v1.1 callout (no example test body, no CI placement, no decoder row), and the QA-M15 callout, while now complete as a format spec, has no example JSON row and no PR-template checkbox. Read the title as the patch scope, not as the gap being closed in code. — Update 8 Dec 2026 (main 13974274): the PR-template checkbox now exists (PR #83); the no-example-JSON-row half still stands.
- **New decisions D15–D17** (see notes §10.8): adopt the v1.2 device-results format as the Moto G smoke-run log (D15); keep the 24-hour flake rule as a workspace rule (D16); QA-M14 still needs a worked example test before it counts as closed (D17).
- Everything else byte-identical. **Lens: DELTA track, not a full re-audit.**

## Android Security Hardening Complete 10-Pack Masterbook

- `android_security_hardening_complete_masterbook_3_lky8.pdf` — Android Security Hardening Complete 10-Pack Masterbook, all 10 packs, 21 pp (Secrets, Keystore & Cryptography; Network, TLS, OkHttp & WebView; Manifest, IPC, Storage & Release; Biometrics, CryptoObject & StrongBox; SQLCipher, Scoped Storage & Privacy; Deep Links, Intent Redirection, Tapjacking & Providers; NDK Memory Safety, JNI & ELF; OAuth2 PKCE, Passkeys & Sessions; Security Testing, R8 & SHA CI; Threat Gallery & Master Index). This is the 10-pack EXPANSION of the original 4-pack (Packs 1–3 reproduced verbatim; Packs 4–9 new; Pack 10 revised — 20-row superset decoder, all 13 original rows preserved + 7 new; Top 8 Golden Rules retained).

Fit here: Pack 7 (the direct K1 hit — NDK Memory Safety, JNI & ELF; first 16 KB coverage in THIS set), Pack 9 (the direct K2 hit — Security Testing, R8 & SHA CI; its lintRelease assembleRelease step is the build half LexiForge CI lacks), Pack 3 (manifest belt-and-braces row), Pack 10 (threat gallery). Packs 4/5/6 are new scope (zero biometric/tapjacking/SQLCipher hits).

Corrections, verified in code: LexiForge manifest gaps (no usesCleartextTraffic="false" attribute, no dataExtractionRules; 1 activity; permissions INTERNET + RECORD_AUDIO only). CI runs only testDebugUnitTest (K2); isMinifyEnabled = true but no isShrinkResources; NDK r27, zero hardening flags (K1 — Pack 7's -Wl,-z,max-page-size=16384 is the exact fix flag, matching the Gradle book). Pack 9's CI template has the same two gaps as the Gradle book's Pack 9 (no paths:, no concurrency:); its checkout SHA (11bd7190…) is the real v4.2.2 SHA. Pack 4's Play Integrity + key attestation demand a server-side verifier Glenn's apps don't have (offline-first). Pack 5's finally { passphraseBytes.fill(0) } reproduces IndiOSINT's confirmed SEC-H3 bug — do NOT paste it onto a SupportFactory (Room opens connections lazily, SupportFactory retains the passphrase).

Working notes (tuned to this repo): `~/workspace/research_notes/android-sec-master-handbook-notes.md` (836 → 1,914 lines) on Phoenix's side.

## Play Billing & Store Release Engineering Complete 10-Pack Masterbook

- `play_billing_release_complete_masterbook_4_eitb.pdf` — Play Billing & Store Release Engineering Complete 10-Pack Masterbook, all 10 packs, 14 pp (Pack 10 sits first in the PDF file order, then Packs 1–9). Packs: 1 PBL 9.1 Core & Products; 2 Ack, Pending & Restore; 3 Offline Entitlements & Flavors; 4 Subscriptions & RTDN; 5 Play Integrity API; 6 App Signing & AAB Hygiene; 7 R8, Symbols & 16 KB / API 36; 8 Tracks, Vitals & Auto Backup; 9 Billing QA & Release CI; 10 Gallery, Decoder & Index (4 blueprints, 22-row decoder, 3 prompt templates, Top 8 Golden Rules).

Fit here: Pack 7 is the K1/K2 fix shape (R8, symbols, 16 KB / API 36); Pack 6 is the signing + AAB shape (no signingConfig anywhere in this repo). Corrections, verified in code: C3 — the book never states the billing-ktx Kotlin floor (2.2+). LexiForge Kotlin 2.0.21 (android/build.gradle.kts:3–4) is below it — adopting 9.1.0 forces a Kotlin bump. C5 — Feb 1, 2027 16 KB date VERIFIED against Google's official page-size guide — but Google has moved this date before (May 2025 said Nov 1, 2025), so re-check Play Console before release. C10 — versionCode is 1. C19 — the API 36 gate is ALREADY live, not upcoming (Aug 31, 2026 has passed). LexiForge at targetSdk 35 is already blocked from Play updates until it moves to 36. C11 — no release.yml in any repo's own workflows; no bundleRelease in any CI. C4 — Pack 9's CI gate is broken three ways, do not copy verbatim (fragment with no on:/jobs:/runs-on:; the Python assertion is a substring check on the whole readelf -l output — a correct gate parses every PT_LOAD's p_align; ./gradlew :app:bundleProRelease only exists in HuntingDog). C13 — Pack 4 (RTDN) and Pack 5 (Integrity server-decode) have no backend to run on; both backend halves are unimplementable until one exists. C12 — allowBackup="false" here (AndroidManifest.xml:11) — Pack 8's exclusion advice is moot here. Still holding: K1 16 KB alignment at risk (NDK r27, no max-page-size flag); K2 CI never builds minified release (CI runs only testDebugUnitTest); main NOT branch-protected (404 re-verified).

Decisions for Glenn: D2 signing route (upload key + CI secret vs Azure Trusted Signing ~$10/mo vs SignPath free for OSS — still open from Windows D1 / Gradle D6 / Git D2; no keystore exists anywhere); D3 release.yml adoption order (Atlas #10 first, or LexiForge K2, or HuntingDog — token-blocked, draft-from-here, Glenn applies); D5 targetSdk 36 for LexiForge/IndiOSINT/Atlas (already past the gate); D6 Kotlin bump to 2.2+ in three repos.

Working notes (tuned to this repo): `~/workspace/research_notes/play-billing-release-master-handbook-notes.md` (338 lines) on Phoenix's side.

## OSINT / Entity / GEDCOM Complete 10-Pack Masterbook

- `osint_entity_gedcom_complete_masterbook_5_2v44.pdf` — OSINT / Entity / GEDCOM Complete 10-Pack Masterbook, all 10 packs, 12 pp (1 pp per pack + 3 pp for Pack 10, which sits first in file order). Packs: 1 Polite Collection & SSRF; 2 Open Infra OSINT (RDAP, CT, Wayback); 3 Public Records & Normalization (NFKC, E.164, date bounds); 4 Entity Resolution (blocking, Jaro-Winkler, 3-tier bands); 5 Phonetics & CMUdict ARPAbet; 6 GEDCOM 5.5.1 & 7.0; 7 Provenance & Custody (claim-vs-fact, Admiralty A1–F6); 8 Link Graphs & Timelines (cycle-safe recursive CTE); 9 Privacy, Redaction & Golden ER CI Gates; 10 Gallery/Decoder/Index (4 blueprints, 22-row decoder, 3 prompt templates, Top 8 Golden Rules).

Fit here: Pack 5 (CMUdict/ARPAbet = the shipped phonetics table — the ETL ingests CMUdict, etl/build_lexicon.py:4,638,845; the phonetics table carries arpabet/rhyme_key_tail/etc.; etl/test_parse_arpabet.py exists — Pack 5's rhyme_tail IS the shape of the shipped table; VERIFIED CORRECT) + Pack 8 (the cycle-safe recursive CTE is the direct hit for LexiForge's findRootCousins, PF-M15, LexiconRepository.kt:749, no visited guard, no LIMIT) + Pack 3 (NFKC adjacent).

Working notes (tuned to this repo): `~/workspace/research_notes/osint-entity-gedcom-master-handbook-notes.md` (514 lines) on Phoenix's side.

### v1.1 (5 Dec 2026) — patched edition, replaces the v1 PDF above

- `osint_entity_resolution_gedcom_complete_masterbook_v1_1_7_z4yp.pdf` — OSINT Engineering, Entity Resolution & GEDCOM / Phonetics — Complete 10-Pack Masterbook (v1.1 Patched), 12 pp. Only Pack 4, Pack 6, and Pack 10's index/decoder changed; Packs 1, 2, 3, 5, 7, 8, 9 and all three prompt templates are text-identical to v1 (verified by full-text diff). Title/Subject/Author metadata now present (v1 had none).

C1 FIXED — Pack 4 now prescribes a hard-veto must-match gate on authoritative IDs (allotment/roll/patent #) BEFORE scoring: conflicting unique IDs return `HARD_VETO_NON_MATCH` — "Never treat unique IDs as a weighted scored field!" The two-Moseses case (Moses Al. 1331 vs Moses Al. 4357) is now protected by the book's own procedure, not just by the Rosetta guard in code (`RosettaAllotmentResolver.kt:152-156`). Caveats: the veto fires only when BOTH records carry an ID; enrollment numbers are not named; the weighted scoring formula was REMOVED (thresholds only now — any ER engine built from v1.1 needs its weights chosen, not copied).

C2 PARTIALLY FIXED — Pack 6's GEDCOM example is now multi-parent by construction: a list of (fam_xref, pedi) links per INDI, never a single parent column, PEDI birth/adopted/foster/sealing, "NEVER overwrite single father_id!" — matching how IndiOSINT's importer now stores PEDI (raw per-(indi,fam) map, `RecordImporter.kt:935,993-998`, role-mapped at `:1071+`). NOT fixed: the book still assumes an exporter exists (IndiOSINT has none — zero `exportGedcom`/`writeGedcom` hits) and still assumes unknown tags are preserved on import (they are dropped, counted in `skippedTags`); it shows TWO FAMCs, not the three-FAM-with-distinct-PEDI export shape for Glenn's triple-father contract (still a decision, D2); the book's PEDI set is not Glenn's role set (BIOLOGICAL/LEGAL/SOCIAL).

Still wrong in v1.1 (unchanged from v1): C3 sources still wrong (RDAP/CT/Wayback; no FamilySearch, BLM GLO, NARA, M595 — the records-OSINT pack still does not exist); C4 `normalize_name` bug unchanged ("José" → "jos" — do not paste verbatim); C5 ABT dates still collapse to ZERO_SEGMENT; C6 surname forms still split; C7 Pack 8 CTE still the direct hit for LexiForge's `findRootCousins` (PF-M15 — now `LexiconRepository.kt:812`, was `:749`; still depth-capped at 10, still no visited-path guard, still no LIMIT); C8 Admiralty vs ProvenanceGate unchanged; C9 100-year living filter still does not exist.

NEW correction from this re-verification — C23: the Termux-escape claim is STALE, do not carry it forward. `TermuxBridgeLauncher.isTermuxAvailable()` is hardcoded `false`; main commit 2575092 documents the escape was truly removed. The audit lens must drop the Termux-escape finding and re-verify any other Dec 2 finding against current main before re-filing.

Working notes (updated for v1.1): `~/workspace/research_notes/osint-entity-gedcom-master-handbook-notes.md` on Phoenix's side.

## Offline Document Publishing Complete 10-Pack Masterbook

- `offline_document_publishing_complete_masterbook_3_h06h.pdf` — Offline Document Publishing & Export (PDF, EPUB3, DOCX & Print) — Complete 10-Pack Masterbook, all 10 packs, 12 pp (A4; Pack 10 sits first in file order, 3 pp, then Packs 1–9 at 1 pp each). Unusually, it carries real Title/Subject metadata. Packs: 1 Canonical Manuscript AST (single-source block tree, DocBlock sealed interface, fan-out exporters, SHA-256 asset manifests); 2 Android PdfDocument (72 pt/in, StaticLayout pagination, 6×9", PrintManager, SAF); 3 CSS Paged Media & Engines (@page margin boxes, mirrored gutters, Chromium vs WeasyPrint vs Typst vs LaTeX); 4 EPUB 3.3 Packaging (uncompressed mimetype entry #1, container.xml, OPF manifest/spine, nav.xhtml); 5 OOXML .docx (5 XML parts, named styles, pure-ZIP mobile export, twips); 6 Trim, Bleed & Spine Math (6×9" trim, 0.125" bleed, KDP/Ingram spine formulas); 7 Fonts, 300 DPI & PDF/A (font subsetting audit, 300 DPI math, 100% K black, PDF/A-2b); 8 Metadata & Bookmarks (pypdf outline tree, front/back matter, cover art, ISBN-13 check digit); 9 Preflight & Golden CI (epubcheck, verapdf, atomic .tmp export, 500-page streaming); 10 Gallery, Decoder & Index (4 architectures, 22-row decoder, 4 agent prompts, 10 Golden Rules).

Fit here: zero document-export surface in the app, but the ETL is a publishing pipeline with Pack 9's exact gap. Zero share|export|pdf|epub hits under app/src. ETL finalize does PRAGMA journal_mode = DELETE (etl/build_lexicon.py:837) + ANALYZE (:838) + VACUUM (:839), db_meta schema_version '2' (:821), ships lexicon_slim.db.gz — with no integrity_check gate and no SHA-256 manifest.

Corrections: C2 — KDP spine calipers VERIFIED against KDP's own help page (white 0.002252", cream 0.002500", premium color 0.002347" — the book's dict matches KDP exactly). Omissions, not errors: standard color (0.002252") and groundwood (0.00235") are missing from the dict. Spine-text minimums also verified: KDP >79 pages, Ingram ≥48 pages. C10 — spec facts check out (mimetype b"application/epub+zip" is exactly 20 bytes; 6×9" = 8640 × 12960 twips; ISBN-13 check-digit formula standard; 5-part minimal DOCX package correct; dcterms:modified required by EPUB 3.3; PDF/A-2b allows JPEG2000/transparency; Chromium lacks string-set; Kotlin ZipEntry.STORED gotcha real; pypdf add_outline_item/add_metadata real). C9 — unsourced numbers ("200-page book under 1.5 MB" — no fixture named; the Pack 2 "(API 35–36)" label is framing — PdfDocument exists since API 19, StaticLayout.Builder since API 23).

Decisions for Glenn: D4 LexiForge — ETL golden-fixture CI (integrity_check + SHA-256 manifest)?; D5 LexiForge — etymology-map PDF/EPUB export, future capability or never?

Working notes (tuned to this repo): `~/workspace/research_notes/offline-document-publishing-master-handbook-notes.md` (382 lines) on Phoenix's side.

## OSS Licensing, Commercial Compliance & SBOM Governance Complete 10-Pack Masterbook

- `oss_licensing_compliance_sbom_complete_masterbook_v1_1.pdf` — Open-Source Licensing, Commercial Compliance & SBOM Governance — Complete 10-Pack Masterbook (v1.1 Patched), all 10 packs, 12 pp. Packs: 1 License Taxonomy; 2 Copyleft & Linking; 3 AI Model & Weight Terms; 4 Media, Fonts & Maps; 5 Android Attribution; 6 Polyglot Auditing; 7 SBOM Standards (2026); 8 Dual-License & NOTICE; 9 CI License & SBOM Gates; 10 Gallery, Decoder & Index (4 blueprints, 22-row decoder, 4 agent prompts, 10 Golden Rules).

Fit here (verified at main e3191d8, 5 Dec 2026; updated 8 Dec 2026 at main 13974274): STRONG. llama.cpp is fetched at configure time (FetchContent, `android/app/src/main/cpp/CMakeLists.txt:11-27`) and is now pinned by full SHA (PR #181; was GIT_TAG v1.0.0-b12359-b1b770d at placement), and its MIT LICENSE lives only in the build dir, not the repo — NOTICE + `THIRD_PARTY_LICENSES.md` + in-app licenses screen landed in PR #96 (LC-P1). The lexicon data is CC-BY-SA-derived (Kaikki Wiktionary + CMUdict + Open English WordNet) with no attribution surface in the app or the ETL. GGUF SHA-256 verification is wired since PR #54 (`ModelCatalog.expectedSha256` + `ModelDownloadManager` requireSha256; SE-M2 closed, pins re-verified live vs Hugging Face) — the remaining ML-BOM gap is the per-model manifest/license halves (LC-M7 narrowed, LC-P2). Root LICENSE is MIT.

Corrections: C1 — Pack 6 mislabels JUCE/Tracktion as AGPLv3; both are GPLv3/commercial dual (AGPL would trigger network-use disclosure; GPLv3 does not). **(v1.0 book — FIXED in v1.1; see v1.1 section below.)** C2 — Pack 9's CI workflow as printed violates Glenn's SHA-pin decision (`@v0` + `@master` pins) AND is a fragment (starts at `jobs:`, no `on:`/checkout/setup) — do not copy verbatim; re-pin to SHAs (checkout verified v4.2.2 SHA 11bd7190…). **(v1.0 book — PARTIALLY FIXED in v1.1; see v1.1 section below. Real SHAs resolved 6 Dec 2026 (audit #26 §5.1): checkout v4.2.2 `11bd71901bbe5b1630ceea73d27597364c9af683`, sbom-action v0.24.4 `dfcb83b97731532d72be422cbc51ee64adb6fd56`, trivy-action v0.36.0 `ed142fd0673e97e23eac54620cfb913e5ce36c25`, upload-artifact v7.0.2 `cf430e030ddbb5b0abf93d22962f4752f3646cd9` — re-check at apply time; never paste placeholders.)** C3 — Pack 9's `scanners: "license"` + `severity: "HIGH,CRITICAL"` combination is suspect (license findings ARE severity-graded by category — the defect is that UNKNOWN/NOASSERTION findings carry no HIGH/CRITICAL severity, so the filter drops exactly the tier the book claims to block). C4 — AboutLibraries 15.3.0 VERIFIED current (13 Oct 2026) but the book never states its toolchain floor (AGP 9 / Kotlin 2.4 / compileSdk 37; LexiForge is Kotlin 2.0.21, compileSdk 35). C13 — zero license/SBOM CI gates in ANY repo; no repo emits an SBOM on release. C18 — "CISA 2026 elements" is unsourced framing (CISA's SBOM guidance is 2021). C19 — Pack 2's IPC boundary does not dispose of Atlas #16 (the copied .proto schema files are the whole issue).

Decisions for Glenn: D1 Atlas #16 disposition (still needs qualified licensing review; the book adds Pack 2's shape but no new facts); D2 root LICENSE for IndiOSINT/TCS/Vision/Atlas; D3 Pack 9 gate adoption order + SHA re-pinning (token-blocked, draft-from-here); D5 LexiForge CC-BY-SA lexicon attribution + ML-BOM (model-card manifest per Pack 3 + SHA-256 for GGUF downloads, folds into SE-M2/K3); D8 AboutLibraries 15.3.0 adoption order + toolchain bumps; D10 SBOM-per-release (CycloneDX 1.7 + SHA256SUMS.txt) — Atlas #10 release job is the natural first; LC-D1 PRO-tier Qwen Research License disposition (PRO ships Qwen under a non-commercial research license — most consequential licensing decision in this book; Glenn's call); LC-D2 pyphen election (adopt or drop the hyphenation dependency — decision owed before LC-P2's manifest lands).

Working notes (tuned to this repo): `~/workspace/research_notes/oss-licensing-compliance-sbom-master-handbook-notes.md` on Phoenix's side.

### v1.1 (5 Dec 2026) — Patched

Exactly 4 change sites, all in Packs 6 and 9; Packs 1–5, 7, 8, 10 are text-identical (all 22 decoder rows, 4 prompts, 10 Golden Rules unchanged). No new content beyond the corrections.

- **C1 FIXED** — Pack 6 table + dual-license callout now read GPLv3, not AGPLv3, for JUCE/Tracktion ("GPLv3 (not AGPLv3—no SaaS network-use trigger)").
- **C2 PARTIALLY FIXED** — Pack 9's CI workflow now has `on: [pull_request, push]` and all three actions at `@<40-char-commit-sha>` placeholders with "(never @v4/@v0/@master!)" warnings. A placeholder is still not a pin — real SHAs must be resolved before the gate lands; still missing `name:`, `permissions:`, step names. Do not copy verbatim.
- **C5 PARTIALLY FIXED** — Pack 9's hard-block tier now reads "Fails PR (exempt own GPL-3.0 on GPLv3-by-design repos)" with an allowlist comment, but only as a parenthetical — no worked policy, no allowlist snippet; Pack 10's decoder row and Golden Rule 9 still read as unconditional "block GPL-*".
- **Still wrong:** C3 (`severity: "HIGH,CRITICAL"` retained verbatim next to `scanners: "license"`), C17 (Pack 8 Free+Pro muddled wording), C18 ("CISA 2026" unsourced framing), C6/C19 (Pack 2 clean-room text unchanged — Atlas #16 caution still needs attaching). All other v1 findings stand as filed.

New decisions: D11 (lens must resolve real 40-char SHAs + add `permissions:`/`name:` before the Pack 9 gate lands; never paste the placeholders), D12 (Tagger carve-out mechanism must be designed and reconciled with Pack 10's unconditional rows). Lens recommendation: DELTA track, not a full re-audit.

## Multimedia Tagging, Android MediaStore, FFmpeg & On-Device Speech / Whisper Complete 10-Pack Masterbook

- `multimedia_mediastore_ffmpeg_whisper_complete_masterbook_6_g07d.pdf` — Multimedia Tagging, Android MediaStore, FFmpeg & On-Device Speech / Whisper — Complete 10-Pack Masterbook, all 10 packs, 12 pp. Packs: 1 Audio Tag Formats; 2 EXIF, XMP & Privacy; 3 Scoped Storage & MediaStore; 4 Thumbnail Resilience; 5 FFmpeg & ffprobe LGPL; 6 On-Device Whisper & VAD; 7 Cancellation & Delivery; 8 Art, LUFS & Batch Safety; 9 Golden Fixtures & CI; 10 Gallery, Decoder & Index (4 blueprints, 22-row decoder, 4 agent prompts, 10 Golden Rules).

Fit here: narrow but real. LexiForge has still zero AudioRecord and zero mic foreground service (re-confirmed 5 Dec) — platform STT only, no mic FGS — so Packs 6–7 do not apply to shipped code. The LexiForge-relevant delivery spec is the Local AI book's Pack 8 downloader (Range resume + SHA-256 + 1.5x free-space check); this book's Pack 7 StatFs 2x check competes with it (E3 — Glenn's call, D5). Pack 9's synthetic-fixture pattern is the adjacent fit for the ETL. The book's Pack 4 thumbnail work order is Tagger B2's fix, not a LexiForge item.

Corrections: E1 — Golden Rule 10 is mis-numbered "0." in the book. E2 — NDK floor r28+ here vs r27+ in the audio book; cite the 16 KB flag (`-Wl,-z,max-page-size=16384`), not the version. E3 — StatFs disk check 2x here vs 1.5x in the Local AI book (for LexiForge's PRO model the gap is larger than the Tagger's 282 vs 212 MB). E4 — `detectPerformanceCoreCount()` is not a real Android API (pseudo-code; read /sys cpu topology, or hardcode 2 for the Dimensity 6300 — which is what LA-P1 does). E6 — the book's Q5_1 ~60 MB model pick is unverified against the FFmpegKit `whisper` filter. C-M7 — LexiForge: still zero AudioRecord, zero mic FGS.

Decisions for Glenn: D5 disk-space rule 2x (this book) vs 1.5x (Local AI Pack 8) — recommend 2x, fails safe; D6 FFmpegKit build policy per repo — Tagger = GPL build, all other apps = LGPL build (record as a standing rule).

Working notes (tuned to this repo): `~/workspace/research_notes/multimedia-mediastore-ffmpeg-whisper-master-handbook-notes.md` on Phoenix's side.

## MCP Servers, Local Tool Bridges & Multi-Agent Orchestration Complete 10-Pack Masterbook

- `mcp_tool_bridges_multiagent_complete_masterbook_3_5mtm.pdf` — MCP Servers, Local Tool Bridges & Multi-Agent Orchestration — Complete 10-Pack Masterbook, all 10 packs, 12 pp. Packs: 1 MCP Transports (2026); 2 Tools, Resources & Schemas; 3 Localhost Security; 4 Studio REST/MCP Bridges; 5 Multi-Agent Orchestration; 6 Context & Compaction; 7 Timeouts & Process Groups; 8 Injection & Sandboxing; 9 Inspector & Contract CI; 10 Gallery, Decoder & Index (4 blueprints, 22-row decoder, 4 agent prompts, Ten Golden Rules).

Fit here: Pack 6 — Ollama bridge + GGUF model calls behind an MCP tool — a proposal, not current code (zero `mcp` hits in the repo). Pack 2: lexicon/voice tool schemas. Pack 9: protocol + stdout-purity tests. MC-1 draft PR #36 (head `mcp/mc1-schema-hardening`) is OPEN, draft, checks etl-tests + android-unit-tests COMPLETED — merge is Glenn's call. Note: this is the SECOND MCP book in the program (set #21 was MCP Servers & Agent Orchestration); the 22-row decoder here is NOT a strict superset of set #21's 15-row decoder (dropped: Node/esbuild fast-boot, JSON Schema enum, tool consolidation 8–15, FTS5 + sqlite-vec RRF, stdout-purity CI test) — keep both decoders.

Corrections: 12.6 — the book's retry budget (3–5) contradicts Glenn's rule (2); Glenn's rule wins. 12.8 — the book is silent on SDK v2 (uses the v1-era `from mcp.server.fastmcp import FastMCP` spelling); set #21's §11.2 correction still stands. 12.13 — Golden Rule "0." is a typesetting bug for Rule 10. 12.5 — Pack 3's middleware has an IPv6 bug as printed (bracketed `[::1]` host splits wrong) — do not paste verbatim. 12.11 — the TS MCP server still has no spec in either book (this book is Python-only).

Decisions for Glenn: D9 stage.js timeout — add `AbortSignal.timeout()` to the `/map/generate` POST (hub-side, carried from the HTML book's C4); D10 retry budget — confirm Glenn's 2 stands over this book's 3–5 (recommend yes); D6 SDK v2 pin (TCS pins `mcp>=1.2.0,<2` — lift or stay on v1); D7 killpg adoption (`start_new_session` + `os.killpg()`); D8 council pilot operating rules (Pack 5 worktree rule + Pack 6 disk handoffs as written pilot rules).

Working notes (tuned to this repo): `~/workspace/research_notes/mcp-tool-bridges-multiagent-master-handbook-notes.md` on Phoenix's side.

## Android Background Work, Foreground Services, Sensors & Thermal / Core Affinity Complete 10-Pack Masterbook

- `android_background_sensors_thermal_complete_masterbook_1_gji9.pdf` — Android Background Work, Foreground Services, Sensors & Thermal / Core Affinity — Complete 10-Pack Masterbook, all 10 packs, 12 pp. Packs: 1 Background Execution Decision Tree (API 35–36); 2 Foreground Service Types, Permissions & 6-Hour Timeout; 3 WorkManager 2.12.0; 4 Location, Raw GNSS, Geofencing & Battery-Safe GPS; 5 Hardware Sensors: Rotation Vector, Compass & Barometer; 6 big.LITTLE CPU Topology & Performance-Core Threading; 7 Thermal Management: Headroom, API 36 Listeners & Shedding; 8 Doze Mode, Standby Buckets & Safe WakeLocks; 9 ADB Hardware Profiling, Perfetto & Background QA; 10 Gallery, Decoder & Index.

Fit here: narrow — Pack 6 ONLY. Zero `ForegroundService` / `WorkManager` / `SensorManager` / `WakeLock` / thermal / `PerformanceHint` / `onTimeout` / `LocationManager` hits in `app/src/main`; zero `<service>` in the manifest. Pack 6 IS the LA-M1 work order (audit #15): the book's P-core detector returns 2 on Glenn's phone — the same number LA-P1 plans to hardcode. The only adjacent touch is that GGUF model downloads are the WorkManager-shaped workload Packs 1/3 describe — but `ModelDownloadManager` is not WorkManager, and Pack 8's downloader adoption (Local AI D5) is a separate decision.

Corrections: C15 — **(v1.0 book; FIXED in v1.1 — see v1.1 section below; the present-tense wording here describes the v1.0 printing only.)** Pack 6 prints the LA-M1 fix WITH ONE TRAP: the snippet's fallback `(availableProcessors() / 2).coerceIn(1, 4)` IS the LA-M1 shape — if `cpuinfo_max_freq` is unreadable (SELinux on some devices), the detector silently falls back to the thing being fixed. The fallback must be 2, or must surface as a setting, never silent `(cores/2)`. And the test-lock must change either way: tests must never lock a single-device thread constant. C12 — the BOOT_COMPLETED blocklist in Pack 1 is incomplete (omits `dataSync`, `phoneCall`, `mediaProjection`; use Google's API 35 list). C13 — thermal poll rate is inconsistent in the book (0.2 Hz vs 1 Hz; safe rule: poll every 5–10 s with a NaN guard). C14 — API 36 headroom-listener level not independently confirmed. C18 — WorkManager 2.12.0 pin VERIFIED current (first version pin in any 10-pack that is current as printed). C19 — FGS 6-hour cap VERIFIED against Google's docs. C20 — Golden Rules numbering glitch (rule 10 printed as "0.").

Decisions for Glenn: D1 — LexiForge LA-M1: detector vs fixed 2? Pack 6's runtime P-core detector returns 2 on Glenn's phone — adopt the detector (bounded 1..4, fallback = 2, never `(cores/2)`) with a runtime setting bounded by detected P-cores, or keep the planned fixed 2? The test-lock must change either way.

Working notes (tuned to this repo): `~/workspace/research_notes/android-background-sensors-thermal-master-handbook-notes.md` on Phoenix's side.

### v1.1 (5 Dec 2026) — Patched

Updated to the v1.1 edition (`android_background_sensors_thermal_complete_masterbook_v1_1.pdf`, 12 pp, 1,431,565 B). The book changed in exactly two sites, both the same fix — C15 FIXED: the Pack 6 §6.1 P-core detector fallback now reads `return 2 // Safe fallback: NEVER cores/2 (returns 4 on 2P+6E SoCs!)`, and Pack 10 Prompt 1 now reads "(fallback = 2, never cores/2; counting cores ≥ 85% max clock, clamped 1..4)". Prompt 1 is now the detector half of the LA-M1 work order — it does NOT name the `DEFAULT_N_THREADS` 4→2 change, the `safeThreadsFor` deletion, or the benchmarks annotation (audit #27 §2). Everything else is content-identical (same 10 packs, 22-row decoder, 4 prompts, 10 Golden Rules). Still wrong in v1.1: C12 (BOOT_COMPLETED blocklist), C13 (thermal poll rate 0.2 Hz vs 1 Hz), C14 (API 36 headroom-listener level), C17 (85% threshold), C20 (Golden Rule 10 printed as "0."). Repo side still live at the time of placement: `DEFAULT_N_THREADS = 4` (LocalGgufLlmProvider.kt:129), `safeThreadsFor=(cores/2).coerceIn(2,4)` (DeviceSpecInspector.kt:56), test locks `safeThreadsFor(8) == 4`. — Update 8 Dec 2026 (main 13974274): LA-P1 has landed (PR #67) — freq-clustering detector with fallback 2, `DEFAULT_N_THREADS = 2`, `safeThreadsFor` deleted (zero code hits), stubbed-freq-table tests (2P+6E → 2, unreadable → fallback 2, single fast core → 1, cap 4). The repo-side lines above are now closed. New decisions: D11 (adopt the v1.1 detector exactly as printed, or keep LA-P1's fixed 2 — test-lock must change either way), D12 (delta track, not a full re-audit), D13 (in-place update of this PR). Lens: delta track — confirm the v1.1 detector as the LA-M1 implementation shape.

## Flutter Play Billing, RTDN Integrity & Play Asset Delivery — Complete 10-Pack Masterbook

- **Set:** #56 (Wave 4, book 1 of 5) — first book in the program written for Flutter billing.
- **File:** `flutter_play_billing_rtdn_integrity_pad_complete_masterbook_v1_1.pdf` (1,271,477 bytes, 12 pp, A4)
- **Pins:** `in_app_purchase: ^3.3.1`, `com.google.android.play:integrity:1.6.0`, `com.google.android.play:asset-delivery-ktx:2.3.0`
- **Notes:** `~/workspace/research_notes/flutter-play-billing-rtdn-integrity-pad-master-handbook-notes.md`

Closes the #1 gap from the 5 Dec matrix gap analysis (Flutter billing path — the
Play Billing book #42 was Kotlin-native throughout) plus the Play backend
RTDN/Integrity and Play Asset Delivery gaps.

### Fit — LexiForge (strongest fit)

LexiForge has **no billing surface at all** (zero `billing-ktx` / Integrity / PAD
hits in `android/`) — the book is a build spec, not a fix list. The PAD ceiling is
the headline, and it is decided by LexiForge's own tier numbers
(`GgufTier`, `ModelCatalog.kt`): **LITE 491 MB, BALANCED 1,117 MB, PRO 2,105 MB**.

**Live PAD limits** (Play Console Help, re-verified live 6 Dec 2026 —
https://support.google.com/googleplay/android-developer/answer/9859372):
**1.5 GB per pack; 4 GB install-time cumulative; 30 GB on-demand/fast-follow
cumulative; max 100 packs; 34 GB total compressed download size.** Sizes below
are in MB (decimal) as printed by `ModelCatalog.kt`; GGUF files are
near-incompressible, so raw ≈ compressed for the GGUF rows. Verdicts are
unit-robust (BALANCED fits one pack on either MB/MiB reading; PRO exceeds the
per-pack ceiling on either reading).

| Payload | Size (from code) | Live-limits verdict |
|---|---|---|
| LITE GGUF | 491,400,032 B (`ModelCatalog.kt:19`) | **One on-demand pack** (1,008.6 MB headroom) |
| BALANCED GGUF | 1,117,320,736 B (`ModelCatalog.kt:29`) | **One on-demand pack** (382.7 MB headroom) — **no split** |
| PRO GGUF | 2,104,932,768 B (`ModelCatalog.kt:39`) | **2-pack split** (~1,052.5 MB each); fits 30 GB cumulative — **PAD can carry PRO, split** |
| Slim lexicon `.gz` | 137,961,983 B (`LexiconDownloadManager.kt:101`) | One pack, install-time / fast-follow / on-demand |
| Full lexicon `.gz` | 322,615,004 B (`LexiconDownloadManager.kt:108`) | One pack, install-time / fast-follow / on-demand |
| Slim + full `.gz` | 460,576,987 B | **Fits install-time total (460.6 < 4,000 MB)** |

Plain language: LITE → one on-demand pack; BALANCED → one on-demand pack
(no split); PRO → 2-pack split on-demand, or stays on HTTP (split-cost
decision = audit #24 FL-D1, open); slim + full lexicon → install-time or
fast-follow under the 4 GB install-time cumulative.

> **Superseded book figures — do not use as the binding constraint.** The
> v1.1 book prints the 2020 PAD-guide ceilings (512 MB per pack, 2 GB
> all-packs total) and the v1.0 book printed a 1 GB install-time combined
> cap. No live Google page states 512 MB today, and the live install-time
> cumulative is 4 GB, not 1 GB. Whether the 512 MB / 2 GB figures still
> hold at the AAB/bundletool layer is an unverified hypothesis (audit #30
> §3): the live PAD guide no longer displays a "Download size limits"
> section, and Unity 6000's current docs generate single 1.5 GB packs
> validated against the Play Console limits alone. The table above uses
> the live Play Console numbers as binding.

**Prompt 4 is the downloader target:** migrate a model to PAD — under the
live limits in the table above it holds for all three tiers (LITE and
BALANCED each fit one on-demand pack; PRO needs a 2-pack split, or stays
on HTTP per FL-D1). The book itself still prints only the superseded 2020
ceilings (C1), so the live ceiling that decides this lives in this README,
not in the book. Prompt 1 (Flutter Play Billing + offline entitlement repository,
HMAC-signed `CachedEntitlement`, 14-day offline grace) is the billing work order;
Prompt 2 (idempotent RTDN backend) and Prompt 3 (Play Integrity 1.6.0 server gate)
have no backend to run on yet — same constraint as book #42's Packs 4–5.

### Decisions (D1–D5 in the notes)

- **D4 — LexiForge PAD: which payloads?** Slim lexicon → install-time/fast-follow;
  LITE → on-demand (one pack); BALANCED → on-demand (one pack, no split);
  PRO → 2-pack split on-demand or stays on HTTP. Or defer PAD until the
  downloader hardening (SE-P1 / LA-P2) lands. (Update 8 Dec 2026: the downloader hardening has since landed — GGUF SHA-256 in PR #54, Range resume in REA P4 #169 — so the remaining defer question is FL-D1's split cost vs delta-patching-only gain, not downloader readiness.)
- **D5** — Tagger Whisper: migrate to PAD or keep the HTTP downloader?
- Billing Library floor is 9.1.0 (deadline 31 Aug 2028; the 9.1.0 floor is
  stated here in the README/changelog, not in the book body — see C13/D12
  below). LexiForge already clears it (no billing surface at all yet; any
  future billing work targets 9.1.0+ from the start).

### v1.1 (6 Dec 2026) — Patched

Patch revision: the book's tier and ceiling numbers are now stated in-book, and the
Billing floor is restated for the next deadline. Pins re-verified live 6 Dec 2026 —
`in_app_purchase` 3.3.1, Play Integrity 1.6.0, `asset-delivery-ktx` 2.3.0 are all
still the latest. **Lens: DELTA track, not a full re-audit.**

- **D11 — LexiForge tier table (corrected under live limits, audit #30
  §5 — NOT the book's own table):** LITE → one on-demand pack; BALANCED →
  one on-demand pack (no split); PRO → 2-pack split on-demand (or stays on
  HTTP — split-cost decision = audit #24 FL-D1, open); slim + full lexicon
  (460.6 MB) → install-time / fast-follow under the **live 4 GB**
  install-time cumulative. The book never names LITE/BALANCED/PRO and
  prints none of the 491/1,117/2,105 MB figures — the table is this
  README's, built from `ModelCatalog.kt` under the live Play Console
  limits (1.5 GB/pack, 4 GB install-time, 30 GB on-demand/fast-follow,
  100 packs, 34 GB total). The v1.0 book's 1 GB install-time combined cap
  was dropped in v1.1 (C14) and is superseded by the live 4 GB figure —
  it is recorded here only as the superseded v1.0 figure, never as the
  current limit, and nothing in the book "restores" it.
- **C13/D12 — Billing 9.1.0 floor:** the next floor — Billing Library
  9.1.0, deadline 31 Aug 2028 — is stated here in the README/changelog,
  not in the book body (the book prints no 9.1.0 floor). LexiForge already
  clears it (no billing surface at all yet; any future billing work
  targets 9.1.0+ from the start).
- **C1 PARTIALLY FIXED — PAD ceilings now printed, but stale as the
  binding constraint:** the book prints the 2020 PAD-guide ceilings
  (512 MB per-pack, 2 GB all-packs total); the live Play Console limits
  (1.5 GB/pack, 4 GB install-time, 30 GB on-demand/fast-follow, 100
  packs, 34 GB total) are the binding constraint and are carried in the
  corrected table above. Until a v1.2 book prints the live numbers, this
  README is the only place the correct numbers live.
- **C3 PARTIALLY FIXED — filename corrected:** the Pack 8 example now prints
  `ggml-base.en.bin` (the actual filename). Still partial: the example still
  merges two apps' payloads into one pack (141 MB Whisper is Tagger's, 137 MB
  lexicon is LexiForge's) — read the numbers per app, not per pack.
- **C2 STILL WRONG:** the Billing floor is still never stated as a version
  requirement in the body text (the 9.1.0 floor above comes from the v1.1
  changelog, not from a Pack section) — attach the floor to every Pack 1
  citation.
- **C9 STILL WRONG in the book — and the seeded fix must NOT be copied
  literally:** the Pack 6 state machine still omits PENDING and
  PENDING_PURCHASE_CANCELED. The correct spec is the full 9-state
  `subscriptionsv2` map (audit #24 §4) with a fail-closed default:
  `PENDING` → OFF; `PENDING_PURCHASE_CANCELED` → resolve via
  `subscriptionsv2.get` on the `linkedPurchaseToken` first — if a linked
  token is present, the verdict comes from the linked subscription (a
  linked-token-ACTIVE upgrader stays ON); only a no-linked-token
  pending-cancel is unconditionally OFF; `UNSPECIFIED` → OFF. A blanket
  OFF on `PENDING_PURCHASE_CANCELED` wrongly revokes paying upgraders
  (audit #24 FL-M5). Test shape: 11 fixtures (9 states +
  linked-token-ACTIVE → ON via old token + no-linked-token → OFF).
  Spec-only until FL-D2 picks a monetization shape; folds into standing
  FL-P5 — do not open a second plan.
- **FL-P11 cross-references (audit #24, added 8 Dec 2026):** the six live release rows the #56 book's decoder dropped are carried by book #42 (Play Billing & Store Release Engineering, audit #17): signing / upload-key management (PB-m3), targetSdk 36 (PB-M2), the 16 KB ELF gate (PB-M1/PB-m8), `mapping.txt` + `debugSymbolLevel` (PB-m1), Play Vitals (PB-M5), and the `readelf` CI gate (PB-M3/PB-P2). Book #42's decoder is authoritative for release checks and #56's for Flutter billing-client checks — the two decoders are complementary, not competing; a reader who runs only #56's decoder would conclude the release surface is covered when all six gaps are still open. **SHA-pin rule:** any CI gate copied from a book must be re-pinned to real 40-char SHAs resolved at apply time and re-checked then — never paste `@v4`/`@v0`/`@master` or the books' placeholder SHAs. SHAs resolved 6 Dec 2026 for the license gate (audit #26 §5.1): checkout v4.2.2 `11bd71901bbe5b1630ceea73d27597364c9af683`, sbom-action v0.24.4 `dfcb83b97731532d72be422cbc51ee64adb6fd56`, trivy-action v0.36.0 `ed142fd0673e97e23eac54620cfb913e5ce36c25`, upload-artifact v7.0.2 `cf430e030ddbb5b0abf93d22962f4752f3646cd9`. The ELF gate lives in #42's Pack 9, not in this book. **Blueprint disambiguation:** "#42-C Signed AAB" is the release-signing blueprint; "#56-C Integrity gate" is the Play Integrity server-gate blueprint — different blueprints, different packs; never cite a blueprint by letter alone across books. **Decoder row 10 (sideload):** `isAvailable()` → graceful Free mode — mechanism absent; intent satisfied by default in a free-only app; add the branch only when a paid tier lands.

## Offline Backup, Restore, Encrypted Portability & Schema Migration — Complete 10-Pack Masterbook

- **Set:** #59 (Wave 4, book 4 of 5) — the X-M1 book.
- **File:** `offline_backup_restore_encrypted_portability_complete_masterbook.pdf` (1,299,748 bytes, 12 pp, A4)
- **Notes:** `~/workspace/research_notes/offline-backup-restore-portability-master-handbook-notes.md`

Closes matrix gap #8: backup, restore & data portability (LexiForge X-M1). The
book names LexiForge in its worked example (Pack 4 suggests the filename
`lexiforge-backup-2026-12-05.sbk`) — it is written for Glenn's repos, not generically.

### Fit — LexiForge (strongest fit)

**X-M1 confirmed live.** LexiForge has zero export/backup/restore primitive of any
kind: zero SAF hits, zero Argon2 hits, zero EncryptedSharedPreferences hits, zero
backup hits in app code. Studio DB is plaintext (SE-M3, stands). **Prompt 1 is the
X-M1 work order, verbatim** — `BackupRestoreManager` snapshotting Room/SQLite WAL
via VACUUM INTO + `PRAGMA quick_check`, packing referenced relative media (STORED)
+ `manifest.json` (SHA-256 digests, `db_schema_version`) over SAF, restoring via
staged Zip-Slip / SHA-256 verification, stale `-wal`/`-shm` deletion, Room migration
upcasting, automatic rollback.

- **The `allowBackup="false"` D2D finding (C2, verified, new):** `allowBackup="false"`
  does NOT stop device-to-device transfer on API 31+ — that needs
  `data_extraction_rules.xml`. LexiForge (targetSdk 35) had `allowBackup="false"` and
  no `data_extraction_rules.xml` / no `backup_rules.xml`, so D2D still transferred app
  data — **closed 8 Dec 2026 by PR #76 (BU-P1): both XML files now exist (exclude-everything, all nine domains in both sections), manifest-wired, `BackupRulesTest` green.** Before #76 it accidentally softened X-M1 on phone-to-phone moves (the plaintext
  `studio.db` would transfer) — uncontrolled and unverified, and it did nothing for
  uninstall (which wipes everything). The formal posture decision (exclude-everything as the standing default vs a deliberate backup posture) is still Glenn's call — the XML comment records the default as "until BU-D5 is decided" (D3/D5). MemoirForge has the complete "back up nothing" setup and is the
  model for Prompt 3.
- **Room v1 / `exportSchema=false` (C5):** `StudioDatabase.kt` is Room, version = 1,
  `exportSchema = false` at placement — **flipped to `true` in PR #78 (SQ-P1 + K6 + TQ-P1), so the schema-JSON half of Pack 9's discipline is now anchorable; `android/app/schemas/1.json` itself is still uncommitted (K6 laptop build)**. No migrations, no `fallbackToDestructiveMigration`. There
  is no migration history at all, so the first schema bump still crashes unless a
  Migration is added, and the missing schema JSON means Pack 9's golden-fixture
  discipline still has nothing to anchor to. The only rollback-shaped code in the
  app protects the bundled lexicon download (`lexicon.db.bak` atomic-move rollback),
  not user data — mind maps, nodes, edges, lyrics in `studio.db` have no equivalent.

### Corrections to the book (do not quote its numbers)

- **C1:** the book's size numbers are template values. LexiForge's bundled
  `lexicon.db` is 200,704 bytes (0.19 MB), not 137 MB; its GGUF models are
  491 / 1,117 / 2,105 MB, not "141 MB Whisper weights" (LexiForge has zero
  `whisper` hits). The advice direction (rebuildable assets in
  `noBackupFilesDir`, never in backups) is right; the numbers are invented.

## Local AI Complete 10-Pack Masterbook

- `local_ai_complete_masterbook_3_ib7k.pdf` — Local AI Complete 10-Pack Masterbook, all 10 packs, 24 pp. Packs 1–3 reproduced VERBATIM (same sections, numbers, examples; only visible change is a "KV Cache Preservation Rule" callout on Pack 3 p.1). All four 4-pack errors carried over unchanged: Ollama 11434 in the chooser, "nomic (384d)", "pin n_threads to your 4 performance cores", 3B "mobile sweet spot". Packs 4–9 NEW (2 pp each): 4 KV-Prefix Caching & Sessions; 5 Android NDK llama.cpp (atomic abort, single-slot JNI Mutex, onTrimMemory(), 16 KB ELF); 6 Structured Output & Speculative Decode; 7 Embeddings, VLMs & Rerankers; 8 Model Delivery & SHA-256 (Range resume, .part, atomic rename, 1.5x free-space check); 9 Benchmarking & CI (llama-bench -r 3 -o json, VmHWM, zero-GPU SHA-pinned CI gate). Pack 10 revised gallery: 4 blueprints rewritten; 18-row strict-superset decoder — all 10 original rows preserved + 8 new, no regression; tier chooser unchanged; 2 new templates (hardened Android JNI engine; hostile read-only audit).

Fit here: Pack 5 (Android NDK llama.cpp — K3 fix shape with Pack 8), Pack 8 (Model Delivery & SHA-256 — LexiForge ModelDownloadManager.kt:44 says a left-behind .tmp "is never resumable" — no Range resume, no visible SHA-256 gate, free-space rule sizeMb + 250 MB vs Pack 8's 1.5x), Pack 9 (benchmarking), Pack 4 (KV caching — LexiForge's GGUF engine). Pack 10 Template 1 is the engine work order.

Corrections: Pack 5 is wrong for Glenn's phone twice ("1B–4B on mid-range phones" + "n_threads typically 2–4": Dimensity 6300 has exactly 2 performance cores — 2× A76 + 6× A55 — so n_threads = 2; and Pack 5's "<1.2 GB peak RSS for 1B–3B" contradicts Pack 1's own 2.2 GB figure for 3B — the <1.2 GB budget only works for ~1.5B). Pack 8 is missing in LexiForge (the Tagger already built it — WhisperModel.isReady() SHA-256 + .part + installVerifiedPart). Pack 2 still shows 11434; 11450 wins (Pack 7 gets the port right). Pack 6 is GPU-shaped and one generation behind (example model qwen3:8b, not Qwen3.5; Latitude is CPU-only, -ngl 0).

Decisions for Glenn: D5 LexiForge downloader Pack 8 adoption (K3); D6 Pack 10 Template 1 as the LexiForge/Tagger engine work order; D10 llama-bench acceptance run on Moto G + Latitude (still unrun).

Working notes (tuned to this repo): `~/workspace/research_notes/local-ai-master-handbook-notes.md` (580 → 1,509 lines) on Phoenix's side.

## Jetpack Compose Complete 10-Pack Masterbook

- `00_Jetpack_Compose_Master_For_Dummies_Handbook_0_f9bk.pdf` — Jetpack Compose Master Handbook, all 10 packs, 63 pp (UI & Screen Architecture; Canvas HUDs, Maps & Audio/EQ; Motion, Gestures & AGSL Shaders; Architecture, StateFlow & Data; Testing, ADB QA & Release; Material 3 Theming & Adaptive; AI, Voice & Hardware Quick-Peek; Visual UI Wireframe Gallery; Full-Screen Archetypes Gallery; Master Index & Prompt-Builder)

Fit here: the entire UI is Compose, so this is the one set that covers the whole UI layer. Pack 1 (screen architecture — splash via installSplashScreen before super.onCreate, drawers/sheets, orbs), Pack 2 (Canvas HUDs — the drawWithCache golden rule, compass tape, map overlays; the Root Map / Mind Map Canvas is the first place to apply it), Pack 3 (motion, gestures, AGSL), Pack 4 (StateFlow/UDF — collectAsStateWithLifecycle, the side-effects matrix), Pack 5 (Compose UI tests, 16 KB, R8, Free/Pro flavors), Pack 6 (M3 theming — surface ladder, Red Night), Pack 7 (AI/voice/hardware quick-peek — GGUF, PTT, sensors), Packs 8–9 (wireframe + archetype galleries), Pack 10 (master index + prompt templates).

Corrections / gotchas that matter here: drawWithCache is the book's #1 Canvas rule — never allocate Path/Brush/Stroke inside Canvas{} on animated frames. collectAsState() is a background battery leak — always collectAsStateWithLifecycle(). AGSL RuntimeShader is API 33+ with a gradient fallback below. 16 KB alignment is a ship-blocker (zipalign -c -P 16). No overall Compose/BOM version is printed anywhere in the set.

Working notes (tuned to this repo): `~/workspace/knowledge/jetpack-compose-handbook-notes.md` (404 lines) on Phoenix's side.

## Expressive Neural TTS, Realtime Voice & Barge-In Complete 10-Pack Masterbook

- `expressive_neural_tts_realtime_voice_barge_in_complete_10_pack_masterbook.pdf` — Expressive Neural TTS, Realtime Voice & Barge-In Complete 10-Pack Masterbook, all 10 packs, 11 pp (NarrationEngine Interface & Provider Abstraction; Prosody, Natural Cadence & Emotion Tagging; Look-Ahead Pre-Fetch & Gapless Streaming; Realtime Voice Turns: WebSocket vs WebRTC; VAD, Acoustic Echo Cancellation & Barge-In; Media3, MediaSession & Lockscreen Controls; Multi-Character Voice Casting; Audio-to-Text Sync & Live Word Highlighting; Offline Degradation, Retries & Network Resilience; Voice QA Harness, Latency Benchmarks & Sign-Off)

Fit here: Tier-2 Sherpa-ONNX/Piper/Kokoro is specced but unbooked until now (LX-3). Pack 1 (NarrationEngine provider abstraction — the swappable Kotlin TTS/STS contract, PCM streaming, offline fallback) is the shape for the voice tier; Pack 5 (VAD/AEC/barge-in) and Pack 6 (Media3/MediaSession/lockscreen) cover the hands-free and playback paths; Pack 9 (offline degradation) matches the offline-first stance. Note: the book was written for SovereignStoryWeaver (its target repo) — the patterns transfer to LexiForge's voice tier, but the StoryWeaver-specific framing (Godot 4 Virtual Room, narrative AI) does not apply here.

## Python & API Complete 10-Pack Masterbook

- `python_api_complete_masterbook_10_pack.pdf` — Python & API Complete 10-Pack Masterbook (v1.1), all 10 packs, 24 pp (Routes, Pydantic v2 & Async Quick-Start; Auth, Databases, Streaming & Jobs; Testing, uv/ruff, MCP Tools & Pitfalls; SSE Streaming, Backpressure & Heartbeats; Advanced Asyncio & Offloading; Production API Security; Background Jobs, Idempotency & Queues; Resilient httpx & Ollama/LLM Bridges; Observability, Alembic & SHA-Pinned CI-CD; Visual Architecture Gallery, Prompt-Builder & 10-Pack Index)

Fit here: ~30 Python ETL files (etl/build_lexicon.py, schema.sql, fetch_and_build_full.py, slim_from_full.py, push_lexicon.py, push_model.py) with no book until now (LX-2). Pack 1 (FastAPI routes, Pydantic v2, async) and Pack 2 (auth, databases, streaming, background jobs) cover the ETL's shape; Pack 3 (testing, uv-ruff, MCP tools, pitfalls) is the test lens for the ETL pytest suite. Packs 4–9 add the production half the ETL doesn't yet have (SSE streaming, asyncio offloading, API security, background jobs, httpx/Ollama bridges, observability/Alembic). Replaces the 4-pack (PR #176) per Glenn's call, 8 Dec 2026 — the 4-pack PDF is removed in this PR. Note: a second complete file ("00 - Python 3.12+ & FastAPI Complete 10-Pack Masterbook (24 Pages).pdf") sits in the same Drive subfolder; it is an earlier variant of this same 10-pack (identical title block, 24 pp, 6 text hunks differ) and is NOT placed — redundant with this v1.1.

## Python Stdlib CLI & Subprocess Hardening Complete 10-Pack Masterbook

- `python_stdlib_cli_subprocess_complete_masterbook_10_pack.pdf` — Python Stdlib CLI & Subprocess Hardening Complete 10-Pack Masterbook, all 10 packs, 12 pp (Zero-Dependency CLI Architecture & argparse Subcommands; subprocess.run Hardening — Fixed argv, shell=False & Timeouts; Sanitized Environment Dicts & Popen Process Control; pathlib Path-Jailing, Symlink Defenses & Safe Traversal; Atomic JSON & File Writes — Zero Partial-Write Corruption; SHA-256 Integrity Verification & Streaming Hashing; Cross-Platform Windows & POSIX CLI Traps; Structured Logging, Stdout-Stderr Discipline & Exit Codes; unittest Mastery — Isolation, subTest, Mocks & Dual-OS CI; Visual Capstone, Architecture Gallery & Prompt-Builder)

Fit here: 36 Python ETL files with a real CLI/subprocess surface — subprocess in 14 files including a dedicated `etl/subprocess_util.py` plus `etl/test_no_unbounded_subprocess.py`, argparse in 13 files, `scripts/check_16kb.py`. Pack 2 (fixed argv, shell=False, timeouts) is the direct lens for `subprocess_util.py`; Pack 3 (sanitized env dicts, Popen control) for `push_lexicon.py` / `push_model.py`; Pack 4 (path-jailing, symlink defenses) for lexicon asset paths; Pack 1 (argparse subcommands) for the ETL CLI shape. Complements the Python & API 10-pack (API design) — this book covers the CLI/subprocess hardening half. Only the combined "00" file is placed; the 10 individual pack PDFs in the same Drive folder are not placed.
