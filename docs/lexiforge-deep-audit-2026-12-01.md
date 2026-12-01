# Sovereign-LexiForge — Deep Repo Audit v2 (full code)

> Historical, read-only findings at `0e7c2d5`, preserved below. The requested remediation batch and its verification/residual limitations are tracked in [the follow-up record](lexiforge-audit-remediation-2026-12-01.md); this original verdict is not a claim about the remediated head.

**Repo:** GhostMan612/Sovereign-LexiForge (public)
**Audited:** 1 Dec 2026, 06:22–06:30 CST
**Head:** `0e7c2d5` ("Optimize GGUF prefill with compact prompts and static KV prefix caching")
**History:** 19 commits. Local clone `~/workspace/sovereign-lexiforge-docs/verify-clone`, clean, synced to `origin/main`.
**Method:** read-only, four parallel tracks (Android app, ETL/data engine, docs-vs-code reconciliation, build/hygiene/security). Nothing was built, no tests were executed, no device was touched — anything requiring a run is marked **assumed**, not verified. Spot-checks by the synthesizer confirmed the headline findings (no tags, stub default, 12-relation schema, 67-word seed without "vigilant", 60 s timeout + release URL, zero `bgm` references in Kotlin).

**Scope note:** the build/hygiene/security track's result was removed before delivery and was not re-run. Its ground is covered in part by the other three tracks (LICENSE, `.gitignore`, manifests, security claims, assets), which are cited below; anything resting only on that track is omitted rather than reconstructed.

## Verdict up front

**Substantially reconciled — not yet green.**

The 30 Nov audit's core complaint is gone: the code is in the repo now — 126 files, 39 Kotlin + 1 C++ file, 14 Python files, a real 17-table-claimed schema, real tests, a real seed DB, MIT LICENSE, `.gitignore`. The app is real and substantially wired as documented: native GGUF runtime, 8 grounded tools, bounded ReAct loop, read-only lexicon with FTS5 + recursive CTEs, Room studio DB, device-tier model downloads.

What blocks a green light now is smaller but real: **no CI at all**; the **full-lexicon download points at a release that does not exist**; the **default AI is a canned stub**; **Settings typing tears down the loaded model per keystroke**; **downloads have no integrity checks**; the **API key sits in plaintext prefs**; the **"17-table schema" claim is wrong** (12 relations); **~2.9 MB of BGM ships dead** after the WO-007 cleanup; and the **latency claims (~1 ms, <15 ms) are still unmeasured** in-repo. No app-breaking bug was found by reading; the two functional breakages are the dead download URL and the 60 s timeout on a 315 MB file.

## Inventory (verified)

- **Files:** 126 — 39 `.kt`, 17 `.md`, 14 `.xml`, 14 `.py`, 13 `.png`, 8 `.ogg`, 3 `.kts`, 2 `.json`, 2 `.properties`, 1 `.sql`, 1 `.cpp`, 1 `.db`, 1 `.jar`, 1 `.gitignore`, 1 `LICENSE`, 1 `gradlew`, 1 `.bat`, 2 `.gitkeep`
- **Lines:** Kotlin 4,357 (3,977 main + 380 test); C++ `jni.cpp` 268; Python 2,121; `android/` text total 4,883 lines
- **Tests:** 23 JVM `@Test` (11 `LocalGgufLlmProviderTest`, 3 `AiOrchestratorTest`, 4 `FastPathRouterTest`, 4 `DeviceSpecInspectorTest`, 1 env-gated `CloudModeLiveTest`) + 14 ETL pytest cases (12 `def test`, one parametrized ×3)
- **Branches:** `main` only. **Open PRs:** 0. **Open issues:** 0. **Tags/releases:** none (`git ls-remote --tags` empty). **CI:** none — no `.github/` directory.
- **Repo size:** 14 MB. Largest files: `bgm_studio_lofi.ogg` 1.75 MB, `bgm_title_ambient.ogg` 1.19 MB, `clean_chrome.png` 1.16 MB, seed `lexicon.db` 200,704 bytes.

## Old audit (30 Nov) — re-verdicts

| Finding | Then | Now |
|---|---|---|
| F1 docs-only repo / Quickstart cannot run | Critical | **RESOLVED** — 15 of 18 formerly-missing files exist; the 3 still absent are correctly absent (`local.properties` gitignored, full `lexicon.db` gitignored by design, `lora_lexiforge_v1.jsonl` gitignored/generated). `gradlew` exists, Gradle 8.9 pinned, seed DB real. Read-only caveat: nothing was executed. |
| F2 orphaned CHANGELOG SHAs | Critical | **RESOLVED** — `4263789`, `b50d4dc`, `2cb7af8` now exist; `a41b06f`, `4c10d2c`, `6e8a16c` were deliberately rewritten away in `845abd8` (CHANGELOG + ROADMAP only: `a41b06f`→`24c875e`, `4c10d2c`→`05963cc`, `6e8a16c`→`525ece6`); zero occurrences of the old SHAs remain. `b1b770d` is not a repo commit — it is part of the upstream llama.cpp tag `v1.0.0-b12359-b1b770d`, pinned in `cpp/CMakeLists.txt:16` via FetchContent. Pre-rewrite history is unrecoverable from this repo. |
| F3 no `.gitignore` | High | **RESOLVED** — exists and is adequate: `*.db` with the seed exception, `*.db.gz`, `*.gguf`, `*.onnx`, `*.jsonl`, `.cxx/`, `build/`, `local.properties`, `*.apk`. Only `.db` in the tree is the seed asset. |
| F4 no CI, no LICENSE | High | **PARTIALLY RESOLVED** — LICENSE resolved (MIT, Copyright 2026 Glenn Lee Clark IV / GhostMan612, added in `0e7c2d5`). CI still open: no workflows of any kind. |
| F5 20 "verified" claims, zero artifacts | High | **PARTIALLY RESOLVED** — see below. |
| F6 three soft spots | Medium | **STILL OPEN, verbatim** — README still "933,000" vs 933,629; CHANGELOG "3 tests (10 passed, 1 skipped)" now stale (suite is 23); `pie_roots`/`lexicon_fts` still words not counts. |
| F7 chrome direction reverses | Medium | **RESOLVED** — `d953e99` did WO-007/008 in code (Settings-gear-only top bar, SFX-only SoundscapeManager, SplashOverlay wired, DeviceSpecInspector/ModelCatalog/ModelDownloadManager added); ROADMAP marks both `[x]`. Except N2 below. |
| F8 security claims unverifiable (+ public serial) | Medium | **PARTIALLY RESOLVED** — checkable claims verify in code (see below); serial still published. |
| F9 version/copy-paste nits | Low | **RESOLVED** — NDK now pinned `27.0.12077973`, matching `build.gradle.kts`; no `27.x.y` remains. |
| F10 what was not wrong | — | **Still true** — all 11 README links resolve; 8-tool registry confirmed in code; WO-001–012 no gaps/duplicates. |

### F5 detail — what now has artifacts, what still does not

**Backed now:**
- **GGUF prefill (head commit's claim):** `docs/benchmarks/moto_gguf_prefix.md` gives config (Moto G 2025, `qwen2.5-0.5b-instruct-q4_k_m.gguf`, `nCtx=1024`, `nThreads=4`), native log excerpts, APK SHA-256, prompts/replies, numbers matching the commit message exactly: cold prefill **4,595 ms** vs warm **945 ms**, **12.5 tok/s** both turns. It honestly caveats itself as a single observation, not an averaged/controlled benchmark. Screenshot `gguf_prefix_warm_moto.png` exists.
- **Test suites exist and match the claimed counts:** JVM 23 `@Test`, CHANGELOG "22 passed / 1 gated cloud test skipped" matches exactly (`CloudModeLiveTest` gates on `LEXIFORGE_LIVE_CLOUD=1` + URL env vars). ETL 14 collected, matching CHANGELOG. `validate_lora_dataset.py:49-58` checks `tool_call_id` matching.
- **Screenshots:** 12 PNGs under `docs/screenshots/`.

**Still no in-repo backing:**
- **~1 ms lookups:** `etl/test_queries.py` is a bench script whose own bar is "sub-10 ms" — 10× looser than "~1 ms" — and no stored bench output exists.
- **<15 ms FastPathRouter:** only a KDoc comment; `FastPathRouterTest` has no timing assertion; no `nanoTime`/`measureTime` anywhere in the app.
- **Lexicon counts and QLoRA dataset (20,000 / 26,073 / 100%):** full DB and `.jsonl` are absent by design, so counts are reproducible-in-principle but not verifiable in-repo.
- **"Verified in APK" assets:** drawables/OGGs exist in-tree; no APK is committed; screenshots are the only evidence.

### F8 detail — security claims now verify in code

`AndroidManifest.xml:10` `allowBackup="false"`; only `RECORD_AUDIO` + `INTERNET` permissions; `network_security_config.xml` `cleartextTrafficPermitted="false"`; `LexiconRepository` queries all use `?` bindings with FTS5 token-quoting; atomic swaps in `ModelDownloadManager` (`ATOMIC_MOVE`) and `LexiconDownloadManager` (`replaceAtomically`). **Still open:** Moto G serial `ZT4222BMWN` still published (now also in `docs/benchmarks/moto_gguf_prefix.md`). Low risk, irreversible, unchanged.

## New findings — Android app

### HIGH

- **A1 — Full-lexicon download points at a release that does not exist.** `LexiconDownloadManager.kt:30` defaults to `https://github.com/GhostMan612/Sovereign-LexiForge/releases/latest/download/lexicon.db.gz`. No tags exist, hence no releases. The Settings "Download / Upgrade Full Lexicon" button will fail with HTTP 404 until a release is published. Verified (spot-checked: `git ls-remote --tags` empty).
- **A2 — 60 s total timeout on a 315 MB download.** `LexiconDownloadManager.kt:25` sets OkHttp `callTimeout(60, SECONDS)` — total call time, not per-read. 315 MB in 60 s needs ~42 Mbit/s sustained; it will abort on most mobile/slow connections. `ModelDownloadManager` correctly uses only connect/read timeouts.
- **A3 — The default AI engine is a stub.** Default mode is `OFFLINE_FAST_PATH` (`AiSettings.kt:6`), mapped to `StubOfflineLlmProvider()` (`LexiForgeApp.kt:95`). That class (`AiContracts.kt:40-48`) returns one canned string for every utterance. Out of the box the "AI assistant" is a static message; real AI requires sideloading a GGUF or entering a cloud key. Honestly named in code, but the headline promise is not what a fresh install does. Verified (spot-checked).
- **A4 — Typing in Settings rebuilds the AI provider on every keystroke.** `SettingsSheet.kt:86-91` (`updateConfig` → `save` + `configureAi`) is called from `onValueChange` of the Base URL, Model, and API-key fields and the Sound-It-Out slider. `configureAi` (`LexiForgeApp.kt:79-104`) closes the active provider and rebuilds the orchestrator each time — in GGUF mode that calls `nativeClose()`, tearing down the loaded model per keystroke; the next turn pays a full model reload.
- **A5 — No integrity verification on downloads.** `ModelDownloadManager.kt:100-130` never compares downloaded bytes to expected/tier size and performs no checksum before the atomic move — a truncated download that ends cleanly installs as a corrupt GGUF. Same for the lexicon: no `PRAGMA integrity_check`, no `db_meta` check before swapping in; a corrupt DB makes `ensureOpen()` return null and the app silently degrades to empty results.
- **A6 — API key stored in plaintext SharedPreferences.** `AiSettings.kt:17,27,34` (`lexiforge_settings`, `MODE_PRIVATE`, key `boost_api_key`). `allowBackup=false` mitigates backup exfiltration, but the key is readable on a rooted device — same class as the Tagger SEC2 finding.

### MEDIUM

- **A7 — `invalidate()` races concurrent queries.** `LexiconRepository.kt:16-20` closes the DB under `@Synchronized`, but query methods are unsynchronized and hold the handle across queries. `SettingsSheet.kt:118` calls `invalidate()` after a lexicon download while `DossierViewModel` may be mid-load on `Dispatchers.IO` → `SQLiteDatabaseClosedException`, surfacing as a spurious "not found". Read, not reproduced.
- **A8 — Stale-result race in `DossierViewModel`.** `load()` launches a new coroutine per query with no `Job` tracking or cancellation; a slow load for an older word can finish after a newer one and overwrite the UI. Same pattern in `EtymologyViewModel.load`.
- **A9 — "Offline STT" is only a hint.** `EXTRA_PREFER_OFFLINE` is a preference, not a guarantee; no `isRecognitionAvailable()` check, no offline-pack management. On a device without a downloaded pack, recognition goes to Google's cloud — at odds with offline-first positioning.
- **A10 — Fresh install defines 67 words, and the demo word isn't one of them.** Seed lemmas verified by query: 67 common words (`melancholy`, `petrichor`, `cordial`, `fragile`, `heart`…). "vigilant" — the deep-link example and the docs' probe list — is **not** in the seed (spot-checked: count 0). A seed-only install fails the documented demo lookup.
- **A11 — Lexicon download progress is wrong.** Progress counts *decompressed* bytes against the *gzipped* `Content-Length`, so the bar hits 100% at ~41% of the transfer (763 MB / 315 MB), then `onProgress(1f)` is forced at the end.
- **A12 — "Zero hardcoded strings" is false.** `ROADMAP.md:6` claims WO-002 shipped "with zero hardcoded strings". `strings.xml` contains only `app_name`; 64 `Text("…")` literals counted in main Kotlin, plus hardcoded tab labels, error strings, and defaults like `"melancholy"` in 8 places.
- **A13 — `syllableCount` stores a word count.** `StudioViewModel.kt:164-171` sets `LyricLineEntity.syllableCount = line.split(whitespace).count()` — words, not syllables — while the UI badge shows a different vowel-group heuristic. Two different "syllable" numbers for the same lyrics; the persisted field is mislabeled.
- **A14 — Raw JNI error codes are spoken aloud as replies.** `jni.cpp:178-191` returns `"GGUF_LOAD_FAILED"`, `"GGUF_TOKENIZE_FAILED"`, etc. as plain strings; `parseGenerated` treats them as normal content and `AiVoiceViewModel.kt:107` speaks any non-blank reply via TTS. Only the context-overflow message is user-friendly.
- **A15 — ~2.9 MB of dead audio ships in the APK.** `bgm_studio_lofi.ogg` (1,747,898 B) and `bgm_title_ambient.ogg` (1,188,691 B) have zero references in code; `playVoiceWake()`/`playVoiceDone()` are likewise never called, so `sfx_voice_wake.ogg`/`sfx_voice_done.ogg` are also dead. All 6 SFX names are referenced; only 4 are ever played. Verified (spot-checked: 0 `bgm` matches in Kotlin).

### LOW (Android)

- **A16 — Dead code:** `StudioDao.observeMaps()` (never called); `SpeakMode` enum (never used); `LexiconRepository.searchPrefix()` (never called — no autocomplete); derived `bloomedCousins` StateFlow; redundant proguard line.
- **A17 — SoundPool first-play race:** `pool.play()` immediately after async `pool.load()` with no `OnLoadCompleteListener`; first play of each cue can silently drop.
- **A18 — Lyrics save is not transactional, empty lyrics go stale:** `clearLyrics()` then re-insert line-by-line with no transaction; `observeLyrics` only updates UI `if (lines.isNotEmpty())`, so an externally-cleared scratchpad keeps showing stale text.
- **A19 — Duplicated pin logic with a seed race:** `LexiconToolRegistry.kt:73-108` and `StudioViewModel.kt:89-110` implement the same seed-or-branch pin flow independently; two concurrent pins can both see `seed == null` and create duplicate seed nodes.
- **A20 — Quick-spawn keyed on UI label strings:** matches `"+ Rhymes"` / `"+ Synonyms"` / `"+ Root Cousins"` verbatim; renaming a label silently disables the action.
- **A21 — Splash dismisses even when the lexicon is not ready:** `ready = ok` but fades and calls `onDone()` regardless; on failure there is no error surface.
- **A22 — Duplicate work on startup:** `DossierViewModel` loads `"melancholy"` in `init` and again via the debounced query flow; `MainActivity` handles the `--es word` deep link twice. Idempotent, just redundant.
- **A23 — Etymology canvas nits:** selection ring double-scales; `layout()` recomputed 3+ times per composition. Cosmetic/perf only.
- **A24 — False lifecycle comments:** `AiVoiceViewModel` claims state "survives … process death" — ViewModels do not. `LexiForgeApp.onTerminate()` releases engines, but `Application.onTerminate()` is never called on production devices.
- **A25 — Locale-sensitive lowercasing:** 12 uses of `.lowercase()` with no `Locale` argument — on a Turkish-locale device, `I` → `ı` breaks `lemma_lower` lookups. Should be `lowercase(Locale.ROOT)`.
- **A26 — Fast-path is ASCII-only, and a label overpromises:** regexes `[a-z-]+` reject non-ASCII and apostrophe words (`café`, `o'clock`), which fall through to the LLM/stub. The dossier search field is labeled "Search LexiForge (or reverse-describe)" but only does exact lookup.
- **A27 — SQL string interpolation (safe in practice):** `LexiconRepository.kt:166` interpolates `$syllables` into SQL — safe only because the sole caller passes `toIntOrNull()` output; fragile if a future caller changes.
- **A28 — Small test/download nits:** `CloudModeLiveTest` asserts only `toolEvents.isNotEmpty()`; `ModelDownloadManager.delete()` builds a `File` with no sanitization (low risk: names come from the listed-models UI); `cancel()` state can be overwritten by a late callback.
- **A29 — Cosmetic:** `eraCrestRes` maps `"en"` to the Old English crest; `VoiceOrbOverlay` titles itself "(Offline Fast-Path + AI Tools)" even in stub mode.

### What verified as true in the Android code

Security claims hold (allowBackup, cleartext ban, parameterized queries, FTS5 quoting; no hardcoded secrets except the prefs key name `boost_api_key`). AI wiring matches docs: 8 tools exactly, ReAct bounded to 4 hops / max 4 calls per hop (GGUF mode maxHops=2), llama.cpp pinned `v1.0.0-b12359-b1b770d`, NDK 27.0.12077973, CMake 3.22.1, arm64-v8a only, SDKs 35/35/26, JNI names match the Kotlin externals, sampler `temp 0.2 / top_p 0.9 / min_p 0.05`, `nCtx 2048 / nThreads 4 / maxTokens 128` (docs/02 now also says 128 — the old 256 mismatch is fixed). Lexicon opened `OPEN_READONLY`, recursive CTEs depth-capped at 10, seed copied via temp-file + atomic rename. Voice: Sound-It-Out splits on `·` with 180 ms pauses and per-syllable ticks, AudioFocus ducking requested/abandoned correctly, rate clamped 0.45–0.80. Room: FK cascade on `mapId`, `@Upsert` on maps. Theme tokens match docs exactly. Test counts match refreshed docs. No TODO/FIXME/XXX/HACK comments (0); exactly one stub class.

## New findings — ETL / data engine

### HIGH

- **E1 — All full-DB metrics are still unverifiable from the repo.** None of the claimed counts (933,629 words; 1,219,495 senses; 129,958 phonetics; 2,768,479 ontology edges; 557,462 etymology nodes; 145,061 etymology edges; 91,891 morphemes; 19,033 doublets; 763.4 MB; 315.6 MB) appears anywhere in code as a constant or assertion. The only mechanism is `fetch_and_build_full.py:60-89` `report()`, which requires running the full build (534 MB Kaikki download, not run). Status: **assumed, not verified**. No contradiction found in code.

### MEDIUM

- **E2 — "17-table schema" is wrong.** `etl/schema.sql:1-111` defines 11 `CREATE TABLE` + 1 `CREATE VIRTUAL TABLE` (FTS5) = **12 objects**. Adding the 4 Room studio tables gives 16. No natural counting reaches 17. Claimed in `README.md:65`, `CHANGELOG.md:55`, `ROADMAP.md:5`; docs/01 body itself never says "17". Verified (spot-checked: 11 + 1).
- **E3 — QLoRA dataset file absent; filename drift across scripts.** `lora_lexiforge_v1.jsonl` does not exist in the repo (by design, `*.jsonl` gitignored). `train_qlora.py:65` defaults `--data` to `lora_lexiforge_v1.jsonl` (CWD-relative); `validate_lora_dataset.py:16` defaults to `etl/lora_lexiforge_v1.jsonl`; `generate_lora_dataset.py:23` defaults `--out` to `lora_training_data.jsonl`. Reproducing the dataset requires an explicit `--out lora_lexiforge_v1.jsonl`, which no doc states. Also, 20,000 conversations is not guaranteed by the generator with default `--samples 10000` (each word yields 1 etymology example plus an optional rhyme example only if ≥3 rhymes exist) — hitting exactly 20,000 requires every sampled word to yield both patterns. The numbers are arithmetically exactly consistent (13,927 one-call + 6,073 two-call = 20,000 / 26,073), suggesting a real run happened off-repo. Validator itself is sound (checks tool names against the 8-tool registry, enforces call/response `id` matching, `--expect 20000`).
- **E4 — `fetch_and_build_full.py --verify-only` crashes when the .gz is missing, and silently passes failing probes.** `report()` calls `GZ.stat()` unconditionally (`:65`), so `--verify-only` on a DB built directly by `build_lexicon.py` raises `FileNotFoundError` instead of reporting; probe failures print stderr but `report()` never propagates the nonzero return code, so the command exits 0 with failing probes.
- **E5 — `download()` reuses partial downloads with no checksum** (`fetch_and_build_full.py:33-36`): any non-empty file is reused. A truncated 534 MB Kaikki download would be silently reused and produce a short/corrupt build. No checksum, size, or resume logic.
- **E6 — `apply_mobile_slim` docstring promises neighbour-keeping the code does not do** (`build_lexicon.py:347-350` vs `:355-367`): docstring says keep top words "and their immediate ontology/doublet neighbours"; code keeps top-80,000 + all CMU words + `--keep-word` extras, then deletes edges touching removed words. No neighbour expansion exists. The ROADMAP slim figure (175,679 words) is consistent with the code, not the docstring — code is right, docstring is wrong.

### LOW (ETL)

- **E7 — `HOLO` relation type declared but never written:** `schema.sql:44` lists `HOLO`; `REL_MAP` has no `HOLO`; `ingest_oewn` writes only SYN/HYPER/HYPO/MERO/ANT. Dead enum value.
- **E8 — Audio generator is non-deterministic; visual generator is deterministic:** `generate_audio_assets.py:60,98` seeds RNG with `abs(hash(cue_id))` — Python string `hash()` is salted per process, so committed OGGs cannot be reproduced byte-identically. `generate_visual_assets.py:104` uses `random.Random(7)`. Manifests themselves check out (all 10 visual ids and 8 audio cues handled; 44.1 kHz, −3 dBFS peak, −16 LUFS BGM target all match).
- **E9 — `push_lexicon.py` leaves the staged copy on-device; `push_model.py` cleans up** (`rm -f` at `:39`). Both `chmod 666` the staged file (world-readable on device).
- **E10 — Hardcoded device serial as default, no secrets found:** `push_lexicon.py:18`, `push_model.py:11` default `--serial` to `ZT4222BMWN`; same serial in `train_qlora.py` docstring/commands. No passwords, keys, or tokens in scope.
- **E11 — Undocumented filters shape the claimed counts:** lemmas longer than 45 chars skipped (`:152`); senses capped at 8 per word (`:176`). Neither is mentioned in docs/01.
- **E12 — Minor robustness nits:** if `wordfreq` is missing, every `freq_rank` becomes 999999, making `--mobile-slim`'s top-80k pick arbitrary; `import wn` is lazy inside `ingest_oewn`, so a missing `wn` fails the build *after* Kaikki+CMU ingestion; `fetch_and_build_full.py:74` runs `wn download oewn:2024` with `check=False` — a failed download fails silently, then the build crashes; `train_qlora.py:15` docstring says `python convert_hf_to_gguf.py ...` but `:57` prints `python llama.cpp/convert_hf_to_gguf.py ...`; `build_seed_db.py:3` docstring says "~50 high-value words" but defines **67**; seed typo "A dark, warmstudy." (missing space).

### What checked out (verified, ETL)

Schema: all claimed tables/objects exist with claimed columns; extra unclaimed object `db_meta` used for `built_at`/`schema_version`/`word_count`. All 9 named scripts exist, complete, parse clean (plus unlisted `slim_from_full.py`, `validate_lora_dataset.py`). Flags match docs (`--verify-only`, `--mobile-slim`/`--keep-word`, `--serial`/`--db`); the old `--model` flag mismatch is gone — README and docs/02 both use the correct positional form matching `push_model.py:10`. Seed DB verified against the committed asset (read-only sqlite3): 200,704 bytes = **196.0 KB exactly**; 67 words, 73 senses, 67 phonetics, 38 ontology edges, 54 etymology nodes, 41 etymology edges, 11 pie_roots, 22 morphemes, 23 word_morphemes, 4 doublet_pairs, 67 FTS rows; `db_meta` `schema_version 2`, `word_count 67`, `built_at 2026-11-30T00:17:51Z`. Tests: 14 pytest cases, no skips/mocks, substantive assertions (rhyme-key math, recursive CTE lineage/cousins, FTS, ontology, morphemes/doublets); `test_queries.py` is a bench harness (0 test functions), correctly not counted. `.gitignore` compliance verified good (`git ls-tree`, `git check-ignore`). No stubs/TODOs in scope (one hit is the word "stubs" in prose). No `C:\` paths or backslash path-building in `etl/` (all `pathlib.Path`).

## New discrepancies — docs vs code (beyond the old audit)

- **N1 — "17-table schema" is wrong** (E2 above): 12 relations, claimed in three places.
- **N2 — BGM assets still ship dead after the WO-007 cleanup:** both OGGs in-tree, `manifests/tcs_audio_manifest.json:55-62` still lists them, `generate_audio_assets.py:92-147` still synthesizes BGM loops — while `SoundscapeManager` is SFX-only with zero `bgm_` references in code, and legacy `docs/05_ASSET_AND_AUDIO_MANIFESTS.md` says "Its BGM loop proposal was removed; only UI SFX ship today." Dead weight in the APK, contradicting the cleanup. (Same as A15.)
- **N3 — A named stub is the DEFAULT AI path** (A3 above): `StubOfflineLlmProvider`, provider name "On-Board Specialist (Stub)", returns canned text; fresh installs get it. Deliberate and documented in its KDoc, but the old audit's "no stubs" finding is now inverted — exactly one stub, and it is the default experience.
- **N4 — WO-002's "zero hardcoded strings" is false** (A12 above): 64 `Text("…")` literals; `strings.xml` holds only `app_name`.
- **N5 — Five legacy docs are correctly labeled but unindexed:** `docs/01_MASTER_BLUEPRINT.md`, `02_DATA_PIPELINE_AND_ETYMOLOGY.md`, `03_VOICE_AND_ONBOARD_AI_LOOP.md`, `04_UI_UX_CHROME_AND_JUICE.md`, `05_ASSET_AND_AUDIO_MANIFESTS.md` (all added in `0106a90`) each open with "Legacy planning document — superseded by…" — good hygiene — but none is linked from the README index. Minor. (The 03 legacy doc usefully records that the LAN Ollama Boost Mode proposal was removed in favor of TLS-only cloud + GGUF.)
- **N6 — CHANGELOG test-count lines read as contradictory:** `:10` "22 passed / 1 gated" vs `:18` "14 passed / 1 gated" are consistent only if you know the suite grew between the sections; the sections are undated. Minor wording fix.
- **N7 — WO-004's ReAct cap changed without an ARCHITECTURE update:** the cap is now 2 hops in `ONBOARD_GGUF` mode per CHANGELOG/`3fe0bb8`, while ARCHITECTURE still describes the older 4-hop loop. (Flagged by the docs track; not fully re-checked in this pass.)
- **N8 — WO-009 `--mobile-slim` exists** (`build_lexicon.py:433,455`, `slim_from_full.py` exists) but the claimed output (175,679 words, 343.7 MB / 142.3 MB gzipped) has no artifact in-repo and no release — though the roadmap honestly notes the <100 MB stretch goal "was not reached."

## WO-001–WO-012 vs the tree

- **WO-001 [x]** — schema, `build_lexicon.py`, seed DB, `LexiconDownloadManager` present. But see N1.
- **WO-002 [x]** — all four ViewModels exist. But see N4.
- **WO-003 [x]** — `EtymologyMapScreen.kt`, `MindMapStudioScreen.kt` present (behavior not deep-verified in this pass).
- **WO-004 [x]** — 8 tools present; FastPath present (timing unasserted); ReAct cap now 2 hops in GGUF mode (N7).
- **WO-005 [x]** — both manifests, both generators, all drawables/OGGs present.
- **WO-006 [x]** — JNI runtime, `push_model.py`, `train_qlora.py --check-env` present; dataset file absent by design.
- **WO-007 [x], WO-008 [x]** — verified in code (F7).
- **WO-009 [x]** — flag + slim script exist; output numbers unartifacted (N8).
- **WO-010/011/012 [ ] future** — consistent: no Sherpa/Moonshine/Piper/Kokoro code, no trained model, procedural assets still in place.

## What would close the remaining gaps

1. **Publish a release** (or change the URL) — A1 is the only thing that makes a documented user-facing button dead on arrival. While there, fix A2 (60 s total timeout → per-read timeouts) and A5 (checksums / `PRAGMA integrity_check` / `db_meta` check before swap), and fix A11's progress math.
2. **Add one CI workflow** running the two gates CONTRIBUTING mandates (14 ETL + 23 JVM) — F4's last open piece, and the only way the recorded "22 passed / 14 passed" numbers stay honest.
3. **Decide the stub's fate** (A3/N3): either keep it and say so in the README/Settings (fresh installs currently get canned text with no visible explanation that no model is configured), or make first-run setup prompt for a model. Related: debounce Settings saves so typing doesn't tear down the loaded model (A4).
4. **Fix the text errors:** "17-table" → 12 relations; README "933,000" → 933,629; reword `CHANGELOG.md:41`; give `pie_roots`/`lexicon_fts` real counts or drop the "Verified Count" pretense; document why edges ≪ nodes; date the CHANGELOG sections; fix the slim docstring (E6) and the seed docstring "~50" → 67.
5. **Remove or re-enable the BGM dead weight** (A15/N2): delete the two OGGs + manifest entries + generator path, or restore a BGM toggle. Same pass: remove the dead code in A16, fix the races in A7/A8/A19, and the locale lowercasing in A25.
6. **Measure the latency claims once and commit the output:** run `etl/test_queries.py` against a full DB and assert FastPath timing in `FastPathRouterTest` — otherwise ~1 ms / <15 ms remain assertions, not evidence. Also fix E4 (`--verify-only` crash / silent pass) and E5 (checksum partial downloads) before anyone re-runs a full build.
7. **Do not** treat a future green CI run as proof of the ~1 ms / <15 ms / 933,629 claims — those need a benchmark artifact and a full-DB build log committed alongside, not just passing unit tests.
