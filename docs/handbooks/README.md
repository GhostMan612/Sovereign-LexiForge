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

- `sql_sqlite_complete_masterbook_2_1837.pdf` — SQL / SQLite Complete 10-Pack Masterbook, all 10 packs, 21 pp (SQL Core & Query Model; Relational Design & Normal Forms; Indexes & Query Planning; SQLite File Format & PRAGMAs; Transactions & WAL; FTS5 & Triggers; Window Functions & CTEs; Migration & Backup Strategies; Performance Testing & Observability; Master Index & Visual Gallery)

Fit here: Pack 3 (lexicon FTS5 + indexes, findRootCousins CTE), Pack 4 (journal_mode, WAL vs DELETE, the LexiconRepository validator), Pack 5 (lexicon download's atomic replace — .bak rename + quick_check), Pack 8 (Room migration infra — K6: Room v1, exportSchema=false, zero migrations). Caveat: the book's Pack 7 window-function recipes are minSdk-safe only via the bundled SQLite 3.50.1 (SQLite 3.25+ window functions; framework SQLite at minSdk 26 is 3.18 — ROW_NUMBER() rewrite is unsafe on the Studio path). Verified repo facts: sqlite-bundled 2.6.2 / SQLite 3.50.1 (not the 3.46.0 the audit says — 3.50.1 verified from the published AAR); etl/schema.sql has NO indexes (the shipped lexicon gets 12 from finalize_db at build_lexicon.py:803–814); lexicon validator enforces journal_mode="delete", quick_check ok, schema_version "2"; Room DB: version 1, exportSchema=false, no Callback, no openHelperFactory, no Migration objects.

Decisions for Glenn: D1 ETL schema (types vs JSONB — the book's nodes/edges/JSONB is a migration), D2 findRootCousins LIMIT, D3 Studio Room migration infra (K6), X-M1 backup/export intent, SQ-P1 build.

Working notes (tuned to this repo): `~/workspace/research_notes/sql-sqlite-master-handbook-notes.md` (1,103 lines) on Phoenix's side.

## Testing / QA Complete 10-Pack Masterbook

- `testing_qa_complete_masterbook_v1_2.pdf` — Testing / QA Complete 10-Pack Masterbook, all 10 packs, 21 pp (Pyramid, Fixtures & Fakes; pytest: Fixtures, Mock, Async; JVM & Android Testing; UI & Snapshot Testing; API & Contract Testing; Load & Chaos Testing; Flaky Test Management; Mutation & Coverage; Quality Gates & CI; Master Index & Visual Gallery)

Fit here, first: Pack 8 (Test Plan — 273 @Test across 32 files, the book's 34-row device-result template, and the 19-method StudioDao zero-coverage finding), Pack 2 (pytest fixtures), Pack 4 (Robolectric/Robolectric tests), Pack 7 (flakes — two real-time-bounded tests + two un-injected nondeterminism sources), Pack 9 (mutation + coverage — 8 critical guards with no killing test, no branch ratchet, zero property tests, zero goldens), Pack 10 (deterministic quality gates: lintVitalRelease + assembleRelease, no main-branch protection). Caveat: the book's Pack 4 is 12 pp of the 21 — Java-heavy; the 20-row decoder's JUnit assertions are still Python-prints in Packs 1–3, and the 21 pp are really 10 pp + two 5-page galleries.

### v1.1

- Pack 9, page 1, right-column callout QA-M14 Rotation — thin but real: ActivityScenario.recreate() + StateRestorationTester, all four APIs verified real; no example test body, no CI placement, no named screens, no decoder row, placed on Pack 9 rather than Pack 3. Pack 9, page 1, left-column callout QA-M15 Physical-Device Result Format — six fields: device_model, android_api, git_sha, cold_start_ms, peak_rss_mb, pass/fail evidence; thin: no timestamp, no test/suite name, no storage location, no example JSON. DROPPED: 24-hour quarantine SLA → workspace rule D13; DROPPED: Test-Data Builders → workspace rule D14. UNCHANGED: Pack 3 §4 still tag-pinned @v4; --cov-fail-under=80 still in all three printings; Pack 10 decoder still 20 rows. NOTE: book QA-M14 ≠ audit-#5 QA-M14 — number collision; book QA-M14 is Rotation (= TQ-M7 / audit-#5 QA-M16), book QA-M15 is the device-result format (= TQ-M18 / audit-#5 QA-M15). Never bare "QA-M14"/"QA-M15".

Working notes (tuned to this repo): `~/workspace/research_notes/qa-master-handbook-notes.md` (2,061 lines incl. v1.1 + v1.2 sections) on Phoenix's side.

### v1.2

- Pack 9, page 1, right-column book QA-M15 callout revised: the v1.2 book now prints the FULL device-result format — 8 fields {timestamp_utc, suite_name, device_model, android_api, git_sha, cold_start_ms, peak_rss_mb, status} stored at docs/qa/device_results.json. Closes QV-D1's two extensions in substance, but C2's "FIXED" is overstated → fixed with qualifications: suite_name narrows QV-D1's test_or_suite_name to suites only; status has no enum; storage is a single accumulating file, against QV-D1/QV-P2's one-file-per-run in docs/device-results/ on both shape and path; still omits cadence, operator field, per-leg breakdown, required-vs-optional, example values/types. New minor QVV-m1: v1.2 drops v1.1's "every hardware smoke run" cadence phrase — cadence now LESS specified. C4 partially restored ("24 h" exactly once, in the revised callout; standalone Quarantine Policy callout NOT restored — D13 remains authority for red builds generally). C5 still dropped (test-data builders; D14 standing practice). C6 still wrong (@v4 pins byte-identical). C7 still wrong (--cov-fail-under=80 in all three places, all line-wrapped). C10 fair (title "Full QA-M14/QA-M15" with only M15 changed; 21 pp, 1,601,566 B, version marker only in metadata). TQ-M18 stands Major (recorded 4 of 34 / unrecorded 30 of 34; no existing device record matches the v1.2 format). QV-D1 narrowed (~70% absorbed by the book; status enum, file shape, cross-link survive); QV-D2 stands; QV-D3 stands with improved premise; D13/D14 stand. Plans: QVV-P1 (device-result log at the book path, folds into TQ-P10) + QVV-P2 (PR #42 body note) first → QVV-P4 (test-data builders) → QVV-P3 (quarantine process, after QV-D3 names owner) → QVV-P5 (two decoder rows, book-side ask). Decisions: D15 — adopt the v1.2 field list verbatim AND the book's single-file path as printed, status enum pass | fail | flaky | quarantined, one-file-per-run reserved for hub/vault (coordinator decision; QVV-T2's one-file-per-run dissent recorded); D16 — cite the book for the 24h flake SLA only, D13 remains authority generally; D17 — delta-track scope statement adopted. NOTE: closeout QA D15 (6 Dec 2026) OVERRIDES this coordinator D15 — one JSON file per QA run at docs/qa/runs/<date>_<sha>.json, status pass|fail|flaky|quarantined. QVV-P1's scope moves to the per-run path.

## Android Security Hardening Complete 10-Pack Masterbook

- `android_security_hardening_complete_masterbook_3_lky8.pdf` — Android Security Hardening Complete 10-Pack Masterbook, all 10 packs, 21 pp (Android Security Model; Crypto & Keystore; App Signing & Play Integrity; Network Security (TLS/Cert Pinning); Input Validation & Injection; Android Privacy & Permissions; Secure Storage & Data Protection; Android Pentesting & Threat Modeling; CI/CD Security & SBOM; Master Index & Visual Gallery)

Fit here: Pack 2 (LexiForge KeystoreApiKeyStore — AES/GCM, correct as built), Pack 4 (zero TLS pinning on any of the three OkHttp clients), Pack 6 (K1: NDK r27, no hardening flags, 16 KB unproven), Pack 7 (studio.db plaintext user data — SQLCipher is a Glenn decision), Pack 1 (no FLAG_SECURE, no tapjacking controls), Pack 5 (lexicon content reaches the LLM system prompt with only a label separating data from instructions — AiOrchestrator.buildToolContext():233–248). Caveat: the book's Pack 5 `finally { passphraseBytes.fill(0) }` snippet is a trap on a SupportFactory — it reproduces IndiOSINT's confirmed SEC-H3 bug (clearing the passphrase array before the Room passphrase factory is invoked). Do not paste onto a SupportFactory.

Decisions for Glenn: D1 K1 (16 KB ELF alignment — now dated 1 Feb 2027); D2 TLS pinning adoption; D3 HTTPS enforcement shape for LAN Ollama; D4 SQLCipher for studio.db; D5 SE-P8 plan gate; D6 Play Integrity adoption; D7 fresh SE-T2 security track (commission or explicitly defer — the build/hygiene/security track of the 1 Dec deep audit v2 and the SE-T2 track of this audit were both removed by safety classifiers; do NOT re-create them).

Working notes (tuned to this repo): `~/workspace/research_notes/android-sec-master-handbook-notes.md` (1,914 lines) on Phoenix's side.

## Play Billing & Store Release Complete 10-Pack Masterbook

- `play_billing_release_complete_masterbook_4_eitb.pdf` — Play Billing & Store Release Complete 10-Pack Masterbook, all 10 packs, 21 pp (Play Billing Library & Subscriptions; Play Integrity API; Asset Delivery (PAD); Play Console Release Management; Signing & App Bundles; Privacy, Data Safety & Policy; Store Listing & ASO; Testing Tracks & Staged Rollouts; Release Automation & CI/CD; Master Index & Visual Gallery)

Fit here: Pack 1 (no billing surface in the repo — 303-file enumeration, zero BILLING permission in the manifest), Pack 2 (Play Integrity inapplicable — no server-side verifier), Pack 3 (PAD limits — Google's current limits: 1.5 GB/pack, 4 GB install-time, 30 GB on-demand/fast-follow, 100 packs, 34 GB total; BALANCED fits one pack, PRO fits a 2-pack split; the book's 512 MB figure is the superseded 2020 AAB limit), Pack 5 (signing — nothing anywhere; .gitignore guards verified present), Pack 6 (no crash reporting anywhere — zero Firebase/Crashlytics/Sentry/Bugsnag hits), Pack 9 (no release.yml; CI runs ONLY ./gradlew :app:testDebugUnitTest — no assembleRelease, no lint, no 16 KB gate). The repo cannot ship to Play yet, on five independent legs (PB-M1–M5).

Corrections, verified in code: versionCode 1 + versionName 0.1.0-alpha (stale, no derivation scheme); targetSdk 35 is already blocked from Play updates (API 36 gate live since 31 Aug 2026); Kotlin 2.0.21 → 2.2+ bump scope fully pinnable; GGUF tier "PRO" naming collision vs a future commercial Pro edition; closed-test 12-tester/14-day rule unplannable until Glenn's Play account type is confirmed (unverifiable-from-repo).

Decisions for Glenn: D2 signing route, D3 release.yml adoption order, D4 versionCode scheme, D5 targetSdk 36 (now priced), D6 Kotlin bump, D9/D10 backend, D11 monetization shape (still genuinely open — the single most consequential open decision), D12 Pack 9 gate fix-then-land; new PB-D1 (NDK r28 vs stay r27), PB-D2 (crash reporter choice), PB-D3 (ROW_NUMBER rewrite adopt-or-keep), PB-D4 (Play account type).

Working notes (tuned to this repo): `~/workspace/research_notes/play-billing-release-master-handbook-notes.md` (338 lines) on Phoenix's side.

## OSINT / Entity Resolution / GEDCOM Complete 10-Pack Masterbook

- `osint_entity_resolution_gedcom_complete_masterbook_v1_1_7_z4yp.pdf` — OSINT / Entity Resolution / GEDCOM Complete 10-Pack Masterbook, all 10 packs, 21 pp (OSINT Fundamentals & OSINT Model; Entity Resolution & Record Linkage; Names, Dates & Fuzzy Matching; Data Provenance & Verification; Graph & Network Analysis; GEDCOM & Genealogy Data Models; Privacy & Legal Considerations; OSINT Tooling & Automation; Case Studies & Worked Examples; Master Index & Visual Gallery)

Fit here: Pack 2 (OE-M1 — 14,017 exact-duplicate phonetics rows, 10.8% of the shipped table; the ETL appends the same word_id once per Kaikki entry while INSERT OR IGNORE collapses only the words row), Pack 3 (OE-M2 — 1,264 hyphen-fold collision groups ship as separate headwords), Pack 8 (PF-M15 — findRootCousins CTE, no cycle guard, no LIMIT; the book's instr(path,…) guard is right, its depth <3 is wrong — keep depth 10), Pack 4 (OE-M4 — shipped lexicon provenance unrecorded; db_meta carries only built_at / schema_version / word_count), Pack 6 (GEDCOM — zero hits repo-wide, verified absent, not a gap). Best news: the rhyme derivation is exactly correct — full recompute of all 129,958 stored rows vs parse_arpabet = 0 mismatches on all 7 fields. Caveat: the book's rhyme_tail equals shipped rhyme_key_primary (modulo digit-stripping), NOT rhyme_key_tail. Scope verdicts: Pack 2 (RDAP/CT/Wayback) and Pack 6 (GEDCOM) both zero hits repo-wide — verified absent, not gaps. Gate composition: ONE gate, not two — adopt TQ-M12/TQ-P5 (lemma-keyed Recall@5) alone.

### v1.1

- C1 FIXED, book-side, verified verbatim in the v1.1 PDF (p.7, Pack 4): hard-veto must-match gate on authoritative IDs with HARD_VETO_NON_MATCH. Caveats: (a) fires only when BOTH records carry an ID; (b) enrollment numbers never named (zero enrol hits); (c) weighted scoring formula GONE — thresholds only. C2 PARTIALLY FIXED, book-side (p.9, Pack 6): example now multi-FAMC/PEDI by construction (exactly two FAMCs, @F1@ birth + @F2@ adopted, PEDI birth/adopted/foster/sealing, "NEVER overwrite single father_id!"). Still open: book assumes an exporter exists (LexiForge N/A), unknown tags still dropped (IndiOSINT-reported), two FAMCs not three fathers, PEDI set ≠ Glenn's BIOLOGICAL/LEGAL/SOCIAL roles. Other changes verified exactly by full-text diff: raw pdftotext -layout diff = 219 lines; normalised diff = exactly three loci. Packs 1,2,3,5,7,8,9 + all templates text-identical. OV-M1 (NEW Major, IndiOSINT-side, REPORTED not code-verified): C23 "Termux escape" struck as written but split, not deleted — outbound shell-launch escape closed (isTermuxAvailable() hardcoded false, commit 2575092); inbound file-drop ingester LIVE (SovereignNodeService boots LocalTermuxIngester via launchFieldReturnLegPipeline:4846, polling plaintext JSON drops in <external>/sovereign_mantle/mesh/outbox/to_android/, sealing into the ledger; graph events session-gated, custody/parcel/blueprint lanes session-independent; skipped only without All-Files access). Federal book text says nothing about Termux (0 hits — verified); the split lives in Federal notes C13. LexiForge scope NONE (verified three ways). Settle outright via OV-P3 (IndiOSINT clone read — none exists on this VM). OV-m1 (NEW Minor, IndiOSINT-side): veto is one-directional — ID agreement is not a merge signal; fold into OE-P7 as three-state house rule. OV-m2 (NEW Minor, citation): OE-M1 ETL lines in audit #18 off by 2–3 — actual INSERT OR IGNORE INTO words at build_lexicon.py:543-547 (not:540-547), lemma_to_ids append at :550 (not:552), senses INSERT at:557 — verified all three by grep. PF-M15 stands unchanged. OE-M1/OE-M2 stand (phonetics counts re-run: 129,958 / 115,941 / 10,045 — exact match). Corrections: OV-C1 bundled SQLite 3.50.1 not 3.46.0; OV-C2 compare = 31 files not 30 (re-verified via compare API: 31). OV-P1 is ALREADY DONE: PR #48 already updated in place to v1.1 (head 0999859, MERGEABLE/CLEAN, retitled v1.1 Patched — verified via gh pr view); only the README append remains. Plans OV-P1–P3. Decisions OV-D1–D4.

Working notes (tuned to this repo): `~/workspace/research_notes/osint-entity-gedcom-master-handbook-notes.md` (574 lines, v1.1) on Phoenix's side.

## Offline Document Publishing Complete 10-Pack Masterbook

- `offline_document_publishing_complete_masterbook_3_h06h.pdf` — Offline Document Publishing Complete 10-Pack Masterbook, all 10 packs, 21 pp (Print Fundamentals & PDF; EPUB & Reflowable Formats; Typography & Layout; Images & Vector Graphics; Interactive Documents & Forms; Accessibility & Metadata; Document Automation & Templating; Offline Reading & Storage; Print Production & Prepress; Master Index & Visual Gallery)

Fit here: Pack 1 (PDF generation — the dossier export target), Pack 2 (EPUB — the second export target), Pack 3 (typography — the 10 OFL fonts wired into Theme.kt), Pack 8 (offline reading — the lexicon asset itself), Pack 9 (print production — the release .gz pipeline). Caveat: the book's Pack 9 is print-shop prepress, not software release — the fit is the release pipeline, not the press. Verified repo facts: zero document-export surface in the app (the 21 raw share|export|pdf|epub grep hits are all false positives); the seed asset is self-consistent (68 words / 74 senses, schema_version '2', word_count '68', built_at '2026-12-02T00:19:03Z' — CORRECTS the Dec-1 deep audit's "67 words, 73 senses" record); the 6 background webps are 768×1376 px (~128 DPI at 6×9") — screen-only.

Decisions for Glenn: DP-D1–D6 (incl. D6 export adoption — product decision, not a defect; first export: single-word dossier PDF, then EPUB, then a Root Map vector re-draw — NEVER a Canvas screenshot).

Working notes (tuned to this repo): `~/workspace/research_notes/offline-document-publishing-master-handbook-notes.md` (382 lines) on Phoenix's side.

