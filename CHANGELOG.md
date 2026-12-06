# Changelog

All notable verified milestones for **Sovereign LexiForge** (`0.1.0-alpha`).

## Docs Reconciliation — 2026-12-04 (branch `audit/docs-reconciliation`, audit findings M19, M20, m11; docs only)
- **Tool count — one rule, applied everywhere:** one `ToolSpec` in `LexiconToolRegistry.toolSpecs()` is one tool — **11 total** (`LexiconToolRegistry.kt:30-56`). 5 are reachable in the default `OFFLINE_FAST_PATH` mode via fast-path intents (`lookup_word`, `find_rhymes`, `get_ontology`, `get_etymology`, `speak_word`); 5 ToolSpecs are LLM-only (`trace_etymology`, `find_root_cousins`, `reverse_search`, `pin_to_mindmap`, `open_word`); `remember_preference` is split — its ToolSpec form is LLM-only, but the same save is reachable in the fast path via a "remember that…" utterance (`FastPathRouter.kt:64-80`). README, `docs/02_ONBOARD_AI_AND_VOICE.md`, `docs/03_VOICE_AND_ONBOARD_AI_LOOP.md`, `docs/01_MASTER_BLUEPRINT.md`, and `ARCHITECTURE.md` now use this rule.
- **Hop budget:** **3 hops on-device** (`ONBOARD_GGUF`) / **4 in cloud** (`LexiForgeApp.kt:132`); `maxTokens` is **192** (`LocalGgufLlmProvider.kt:103`). Earlier "2 hops / 128 tokens" figures were the pre-PR-#1 values.
- **QLoRA dataset:** **20,000 conversations / 23,618 validated tool calls** (counted from `lora_lexiforge_v1.jsonl`: 20,000 lines, 23,618 assistant `tool_calls`, all 23,618 paired with a matching `tool_call_id` reply). The `26,109` figure in older docs was the pre-rebuild run on the old DB.
- **`pie_roots`:** **797** in the shipped slim (read-only query against the release-check `lexicon.db`: `COUNT(*) FROM pie_roots` = 797, 175,679 words) and in the rebuilt full DB per `docs/releases/v0.2.0-alpha.md`. `docs/benchmarks/lexicon_queries.md` is marked as evidence of the superseded 2026-11-30 build (which genuinely had 0); its table is left intact.
- **Test totals:** **98 Python ETL tests collected** (fresh `python -m pytest etl -q --collect-only` run, 2026-12-06, main `af315c4`); **382 Android `@Test` annotations across 41 files, 381 active + 1 env-gated cloud test** (`CloudModeLiveTest`, gated on `LEXIFORGE_LIVE_CLOUD=1`; counted by grep at the same head, not run — no Android toolchain on this VM; hosted CI is the gate). `CONTRIBUTING.md` and `docs/05_DEVICE_QA_AND_RUNBOOK.md` updated.
- **History note — earlier counts were not wrong, they were older:** the "10 tools" and "32 ETL tests" in the 2026-12-02 entry below were correct at PR #1 (`remember_preference` arrived in PR #6; the 33rd ETL test, `test_reverse_search_dedupes_mixed_case_and_multi_pos`, arrived in PR #2). Historical CHANGELOG entries are left as written; this entry records the current totals.
- **ROADMAP WO-011 reworded (m11):** the shipped asset packs are real generated files, not placeholders — the item is now worded as a future-art swap.

## Adversarial Audit — Audio Lifecycle Minors (PR-O) — 2026-12-04 (branch `audit/audio-lifecycle-minors`, unmerged)
- Audio focus: transient loss now pauses the utterance and resumes it on gain (Sound It Out / read-aloud from the current syllable/line, plain replies from the start; flow bars still stop, they cannot pause mid-bar); permanent loss still stops. A denied focus request now surfaces an orb error instead of silently dropping the reply. Ducking re-applies volume to the remainder of a position-tracked utterance (plain replies have no mid-utterance position, so they keep their volume and the next utterance picks up the ducked volume).
- STT: `SpeechRecognizer.startListening()` is wrapped in `runCatching` and routed to `onError`; the error-11 offline→online retry now shows a transient "Reconnecting…" state in the orb.
- Sound It Out pacing scales with syllable length (~45 ms/letter over a 120 ms floor, 160–420 ms) instead of a fixed 180 ms gap; whether the on-device engine honours `playSilentUtterance` still needs a device check (Glenn-side). Dossier auto-read skips while the orb is speaking. SoundPool SFX are gated on audio-focus state (suppressed while another app holds focus). Spit Flow now starts the metronome unconditionally with exactly one restart, and the flow-bar anchor is captured after `onFlowStart`.
- Fast-path Sound It Out returns the word as its reply (orb no longer blank) and the view model arms the voice-done cue without re-speaking while the syllables are in flight. The Sound-It-Out rate slider persists on release (`onValueChangeFinished`) instead of every drag tick.
- Verification: Android JVM tests were **not run here** (no Android toolchain on this VM; hosted CI on the PR is the gate) — new tests for transient-loss pause/resume, duck remainder, focus-denial error, gap scaling, `startListening` throw, and the reconnecting state; brace-balance checked with a Kotlin-aware scanner only. No device verification yet (Glenn-side).

## Smart Voice Orb + Syllables — 2026-12-02 (branch `feat/smart-voice-orb-and-syllables`, unmerged)
- Smart voice orb: on-screen word context flows `MainActivity` → `AiVoiceViewModel` → `AiOrchestrator` → `FastPathRouter`, so "What rhymes would go with this word?" / "Where does this word come from?" / "Define this word" resolve against the word on screen. `FastPathRouter` now handles natural phrasings for rhymes, etymology/roots, definitions, synonyms/antonyms, and sound-out/pronounce, with `activeWord` fallback for "this"/"that"/"it".
- `LexiconToolRegistry` grew to 10 tools (`get_etymology`, `find_root_cousins` added; `lookup_word` now returns definition + etymology summary + morphemes + doublets; `trace_etymology` returns chain + summary). RAG-lite pre-retrieval grounds hop 0 before the model answers; the orchestrator domain guard never speaks an ungrounded refusal when the lexicon can answer, and auto-executes the matching tool (deterministic turn). `ToolContextBudget` trims tool context to 1000 chars on LITE (nCtx ≤ 1024) and 2600 on BALANCED/PRO. `maxHops` 2 → 3 onboard (cloud stays 4); `DEFAULT_MAX_TOKENS` 128 → 192.
- Model selection fix: the selected GGUF file is persisted in `AiSettings` (`selected_gguf_file`); the provider loads the selected model if installed, else the largest installed tier compatible with device RAM — never `models.first()`. Chips now come only from real tool results (hardcoded petrichor/sorrow/cordial fallback removed; "Try asking:" starter hints only before any turn).
- Syllables: `etl/build_lexicon.py` gained `extract_syllable_text` (Kaikki `hyphenations[].parts` → `sounds[].hyphenation` → legacy top-level → pyphen/orthographic backfill aligned to CMU `syllable_count`). Rebuilt full DB: 933,629 words; `syllable_text` covers **106,872/107,393 (99.51%)** of words with phonetics (target ≥ 85%); melancholy is `mel·an·chol·y` in-asset. `pie_roots` is 797 (was 0 shipped).
- The rebuild caught the rank cut dropping `petrichor` from the slim; explore-seed words are now pinned by `MOBILE_SLIM_KEEP_WORDS` (regression test included). Rebuilt slim verified locally first, then published as **`v0.2.0-alpha`**: 175,679 words, 137,961,983 bytes gzipped, expanded 346,021,888 bytes, SHA-256 `dc84583e49f8e084e80bde3c9a791e3b8712c239f4b3ab1fc0d8bfd28fe12c83`, `PRAGMA quick_check` ok; the live `releases/latest/download` URL re-fetched byte-for-byte (HTTP 200, SHA-256 match). `LexiconDownloadManager` pins the new byte length + SHA-256.
- QLoRA dataset regenerated on the rebuilt full DB (`--samples 20000 --seed 42`) and aligned to exact runtime tool strings with natural phrasings + refusal-avoidance examples: **20,000 conversations / 23,618 validated tool calls**, 100% valid JSON with matching tool_call_ids.
- App defense in depth: dossier syllables fall back to the whole lemma with a hint when data is genuinely empty; action buttons use `FlowRow` (Root Map no longer wraps vertically); `soundItOut` logs a warning on an empty list. The `soundItOut(emptyList())` unit test was **not** implemented as written — the engine constructs `TextToSpeech`/`AudioFocusRequest` in `init` and there is no Robolectric in test deps; the `Log.w` is verifiable only on device / via logcat.
- Verification: **32 Python ETL tests passed** (was 27 at `f565b64`; +5 this branch). Android JVM tests were **not run here** (no Android toolchain on this VM; hosted CI on the PR is the gate) — new/updated `FastPathRouterTest`, `AiOrchestratorTest`, `LexiconToolRegistryTest`, `LocalGgufLlmProviderTest`, `AiSettingsTest` included; brace-balance checked with a Kotlin-aware scanner only. No device verification yet (Glenn-side).

## Adversarial Audit Green-Light Closure — 2026-12-01
- Closed Blocker `B1` and download/locking faults (`D1–D4`, `K1–K2`, `D8`): `LexiconDownloadManager` verifies positive byte length and the pinned `v0.1.0-alpha` `lexicon_slim.db.gz` SHA-256 before decompression, validates `PRAGMA quick_check == "ok"`, `schema_version == "2"`, all 11 required tables, and `COUNT(*) FROM words == db_meta.word_count (> 0)`, and swaps via `LexiconRepository.replaceDatabase()` under `databaseLock.write` on `Dispatchers.IO` with `.bak` backup, post-swap smoke query, and automatic rollback.
- Hardened `ModelDownloadManager` + `DownloadIntegrity`: falls back to exact `GgufTier.expectedBytes` when `Content-Length < 0` and validates full 24-byte GGUF v2/v3 headers (magic, version, non-zero tensor & KV counts). Added real install-path JVM tests (`LexiconDownloadManagerTest` via `MockWebServer` + `sqlite-jdbc`, `ModelDownloadManagerTest`).
- Hardened Settings & key migration (`S1–S3`, `V6`): `AiSettings.loadApiKey()` skips migration if ciphertext already exists and verifies `apiKeys.read()` before deleting legacy plaintext; `SettingsSheet` dirty-checks AI edits to avoid no-op GGUF teardown and persists the SFX toggle across restarts.
- Fixed voice double-speak, lifecycle, splash gate, and Studio typing (`V1`, `V4–V5`, `K8–K9`, `G3–G4`, `R17`): removed `speakNormal` from `FastPathRouter` so `AiVoiceViewModel` speaks once, added utterance `Job` cancellation and `MainActivity.onPause()` cleanup, attached `OnAudioFocusChangeListener` + grant check to `AndroidVoiceOutputEngine`, gated `SplashOverlay` behind Retry on lexicon failure, replaced quick-spawn string matching with `enum class QuickSpawnAction`, and made Studio node+edge deletion transactional.
- Fixed ETL & docs (`E1–E6`, `R1`, `R4–R5`, `R16`): added BM25 + Zipf-ranked reverse search with `SYN` expansion in `LexiconRepository` and `etl/test_queries.py` (`'smell of rain'` now returns `petrichor` first in [full-DB evidence](docs/benchmarks/lexicon_queries.md)); backfilled `pie_roots` from glossed `ine-pro` `etymology_nodes` in `finalize_db()`; added `apply_mobile_slim` and missing-DB `--verify-only` tests; fixed seed `fire` syllable consistency and regenerated the 68-word bundled seed; aligned `generate_lora_dataset.py` defaults to `--samples 20000 --seed 42` (`26,109` validated tool calls locally); marked legacy latency targets superseded and clarified gitignored local-build artifacts.
- Verification: **27 Python ETL tests passed**, **54 Android JVM tests passed / 1 env-gated cloud test skipped**, `:app:assembleDebug` succeeded on JDK 17; verified single-speak and pause-stops-TTS live on BLU B160V (Android 14).

## Green-Light Audit Remediation — 2026-12-01
- Added push/PR CI gates for Python 3.11 ETL and JDK 17 Android tests, with pinned Android native tools and an executable Gradle wrapper.
- Cloud settings are drafts until Apply/engine toggle; Sound-It-Out rate changes no longer unload GGUF. API keys now use Android Keystore AES-GCM; the Moto G's existing key was migrated and its plaintext preference removed.
- Added model-setup guidance with Open Settings, voice wake/done SFX, native-error UI handling, SoundPool first-load readiness, locale-neutral lookups, read/write-locked lexicon invalidation, cancellable view-model loads, transactional shared pin/lyrics methods and dictionary-backed syllable counts.
- Removed both BGM assets (2,936,589 bytes); only six SFX remain. Regenerated the 68-word seed with `vigilant`.
- Lexicon downloads use per-read/connection timeouts, compressed-byte progress and gzip/length/SQLite/schema validation. GGUF downloads validate length and magic; late cancelled callbacks cannot overwrite a newer download's state.
- ETL now stages `.part` files, verifies length/gzip and cache receipts, tolerates a missing archive during verify-only, and returns failure on failed probes. Aligned QLoRA output names and corrected schema/data/latency claims.
- Final local verification: **21 ETL tests passed; 37 Android JVM tests passed / 1 cloud test skipped; debug APK built** (the final credential-recovery regression increased the initial 36 passing Android tests to 37). [Full query evidence](docs/benchmarks/lexicon_queries.md) records all 12 row counts, including `pie_roots=0`; no sub-millisecond device guarantee is claimed.
- Release asset preparation: `lexicon_slim.db.gz` is 142,288,059 bytes / 175,679 words and passed gzip CRC, expanded SHA-256 matching and SQLite `quick_check`. Publication/CI status is tracked in the [remediation record](docs/lexiforge-audit-remediation-2026-12-01.md).
- Published the validated asset under `v0.1.0-alpha`; the public latest-download URL returned HTTP 200 and GitHub's asset digest matched. Corrected CI Android setup to exclude the retired legacy `tools` package after the first hosted run exposed it.
- Hosted verification: [CI run 46659094022](https://github.com/GhostMan612/Sovereign-LexiForge/actions/runs/46659094022) passed both `etl-tests` and `android-unit-tests` on `7295313`. The latest-download endpoint was rechecked as HTTP 200.
- Added a credential-recovery guard: after failed migration, applying unrelated settings with a blank key draft preserves the recoverable saved key and warning instead of deleting it.

## Compact Local Prompts, Static KV Prefix & MIT License — 2026-11-30
- Replaced local JSON Schemas with eight compact tool signatures in a stable ChatML system prefix; user text and grounded tool context live in a separate turn suffix. Cloud tool schemas are unchanged.
- Added `nativeGenerateWithPrefix`: identical prefixes retain their sequence-0 KV positions, stale suffix/output KV is removed, and only the new suffix is decoded at the cached prefix length. Changed prefixes, model/context rebuilds, decode failures and `nativeClose()` invalidate the cache.
- Tokenization preserves exact token counts and adds special tokens only to the prefix. Decode batches use explicit positions and last-token logits; oversized input is rejected with output space reserved. The parser supports compact `args` and legacy `arguments`.
- Verified on Moto G 2025 (`ZT4222BMWN`): cold-prefix prefill **4,595 ms** (146 tokens) vs warm-prefix prefill **945 ms** (23 tokens), **12.5 tok/s** generation on both turns, same PID, both replies displayed and no detected native crash. This single-pair measurement is a **79.4%** prefill reduction, not a statistical benchmark. See [raw timing evidence](docs/benchmarks/moto_gguf_prefix.md).
- Verification: Android JVM tests **22 passed / 1 gated cloud test skipped**, `assembleDebug` successful; ETL tests **14 passed**.
- Added root `LICENSE`: MIT, copyright 2026 Glenn Lee Clark IV / GhostMan612. External data/model licenses remain separate.

## Chrome, Splash & Smart On-Device AI — 2026-11-30 (`d953e99`, `054b3b9`, `ec89e7c`)
- Removed top-bar `SFX`/`Ambient` chips; `SoundscapeManager` is now SFX-only with a single UI Sound Effects switch inside Settings.
- Added `ui/splash/SplashOverlay.kt`: crest + title, fades out after `LexiconRepository.isReady()`.
- Added `DeviceSpecInspector.kt` (RAM, available RAM, free storage, ABI, CPU cores/features) with LITE/BALANCED/PRO tier mapping and device-tuned `nCtx`/`nThreads` fed into `LocalGgufLlmProvider`.
- Added `ModelCatalog.kt` (verified HF Q4_K_M URLs, 491/1117/2105 MB) and `ModelDownloadManager.kt` (streaming progress `StateFlow`, cancel, free-storage guard, atomic rename, delete) with a compact Device & On-Device AI card in Settings.
- Added 4 JVM tests for tier selection and thread clamping. Verification: `testDebugUnitTest` 14 passed / 1 gated cloud test skipped; `assembleDebug` successful; Moto G top bar and Settings sheet verified via UI hierarchy dumps with zero text overlap.

### Live On-Device Inference — 2026-11-30
- Fixed the native Debug build compiling llama.cpp at `-O0`: `CMakeLists.txt` now forces `-O3 -g` for C/C++, taking the 0.5B model from ~1 token/s and multi-minute hangs to **11.6-11.7 tok/s** on the Moto G 2025.
- Added the missing `llama_sampler_init_dist` stage; without it `cur_p.selected` stayed `-1` and llama.cpp aborted with `SIGABRT` right after prefill.
- Added per-turn KV-cache clear + sampler reset, a 30 s hard generation deadline, and native `LexiForgeLlama` logs for load/prefill/token-rate.
- Lowered `maxTokens` to `128` and capped the ReAct loop at 2 hops in `ONBOARD_GGUF` mode (4 in cloud mode).
- Added a debug-only `ai_prompt` intent extra and `AiVoiceViewModel.submitText()` to exercise GGUF inference without microphone input.
- Verified live on Moto G 2025: prompt `"Write a single vivid sentence about petrichor and rain."` produced 32 tokens at 11.6 tok/s with a correct reply; screenshot `docs/screenshots/onboard_gguf_reply.png`.
- Verified Delete-refresh on Moto G: deleting a 2 MB dummy model removed the row immediately, deleted the file, and left the real 468 MB GGUF intact.

### Model Downloader Hardening — 2026-11-30
- Wrapped the streaming loop in `ModelDownloadManager` so a cancel or socket `IOException` always deletes the partial `.tmp`; previously the exception escaped `onResponse` and orphaned a 207 MB partial on-device.
- Purge stale `.tmp` files when the manager is created, clear `Done` state on `delete()`, and remove the deleted row from Settings immediately.
- Verified on Blu B160V: LITE download streams with live progress, cancel leaves no `.tmp`, the full 491,400,032-byte download atomically installs as `.gguf`, and Delete removes the installed file.

## [0.1.0-alpha] — 2026-11-29

### On-Device Native GGUF Runtime — 2026-11-29 (`24c875e`, `05963cc`)
- Added native `arm64-v8a` `llama.cpp` JNI module (`android/app/src/main/cpp/`, pinned `v1.0.0-b12359-b1b770d`, NDK 27, CMake 3.22).
- Implemented `LocalGgufLlmProvider` with ChatML prompt formatting, `<tool_call>` JSON parsing, `Dispatchers.Default` execution, and `nativeClose()` lifecycle management.
- Added `etl/push_model.py` for `/data/local/tmp` + `run-as` GGUF sideloading and `etl/train_qlora.py --check-env`.
- Revalidated 20,000-conversation QLoRA dataset (`26,073` tool calls, 100% matching `tool_call_id`s).
- At this historical milestone, added 3 JVM unit tests in `LocalGgufLlmProviderTest` (then 10 suite tests passed / 1 skipped; not the current suite total).

### Full Offline Lexicon ETL & Settings Sheet — 2026-11-29 (`4263789`, `b50d4dc`, `525ece6`)
- Added `etl/fetch_and_build_full.py` and `etl/push_lexicon.py` to download Kaikki, CMUdict, and OEWN and compile the full **763.4 MB** (`315.6 MB` gzipped) **933,629-word** `lexicon.db`.
- Sideloaded the 763.4 MB database on Moto G 2025 (`ZT4222BMWN`) and checked probe words (`vigilant`, `melancholy`, `petrichor`, `cordial`, `nostalgia`). The earlier ~1 ms claim had no retained timing evidence; see the later desktop benchmark instead.
- Added `ui/settings/SettingsSheet.kt` with live `db_meta` status, `LexiconDownloadManager` trigger, live AI Engine Mode switching (`AiSettings`), and `0.45x–0.80x` Sound-It-Out speed slider.
- Added `--es word <word>` activity deep-link for deterministic ADB UI verification.

### Visual Assets, Audio Cues & Interactive Chrome — 2026-11-29 (`2cb7af8`)
- Initially added manifest-driven procedural generators emitting adaptive launcher icons, 7 vector crests, parchment grain overlay, and 8 Vorbis OGG cues (the two BGM assets were removed on 2026-12-01; six SFX now ship).
- Wired `EraCrests.kt` onto Etymology Canvas nodes and ancestor cards; framed Etymology & Mind Map canvases with zero text overlap.
- Added Explore chips on Dossier lookup miss and animated breathing aura on the Voice Orb FAB.

### Core Scaffolding, Seed DB, Interactive Canvas & Tool Loop — 2026-11-29
- Implemented the 12-relation schema (11 tables + 1 FTS5 virtual table), streaming `build_lexicon.py`, 196 KB seed DB (`build_seed_db.py`), and `LexiconDownloadManager`.
- Built `DossierViewModel`, `EtymologyViewModel` (with downward recursive `findRootCousins` bloom), `StudioViewModel` (Room-backed draggable nodes, Bezier edges, quick-spawn dialog, persistent lyrics), and `AiVoiceViewModel`.
- Built `FastPathRouter`, bounded 4-hop `AiOrchestrator`, 8-tool `LexiconToolRegistry`, `OpenAiCompatibleLlmProvider`, and TTS readiness queue + lifecycle cleanup.
