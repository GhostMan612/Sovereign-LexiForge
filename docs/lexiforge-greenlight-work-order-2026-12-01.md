# Final Green-Light Work Order — Sovereign-LexiForge

**Source:** Glenn, 1 Dec 2026 (approved for execution).
**Closes:** `lexiforge-adversarial-audit-2026-12-01.md` at `6d07bd2`.
**Status:** Implemented and verified locally (**27 ETL pytest**, **54 Android JVM passed / 1 env-gated skipped**, `:app:assembleDebug` on JDK 17) and on BLU B160V (Android 14); tracked in `docs/lexiforge-audit-remediation-2026-12-01.md`.

```text
Work Order — Adversarial Audit Green-Light Closure (closing lexiforge-adversarial-audit-2026-12-01.md at 6d07bd2):

1. Blocker B1 + Download Integrity & Locking (B1, D1–D4, K1–K2):
   - `LexiconDownloadManager.kt` + `DownloadIntegrity.kt`:
     - Verify SHA-256 of the downloaded `lexicon_slim.db.gz` against the pinned `v0.1.0-alpha` release hash (`763252ae...`) before decompression, and require `Content-Length > 0` (or verify against expected byte length) so absent `Content-Length` never bypasses validation.
     - Before swap, validate the candidate SQLite DB strictly: `PRAGMA quick_check == "ok"`, `db_meta.schema_version == "2"`, all required tables exist (`words`, `senses`, `phonetics`, `ontology_edges`, `etymology_nodes`, `etymology_edges`, `morphemes`, `word_morphemes`, `doublet_pairs`, `lexicon_fts`), and `SELECT COUNT(*) FROM words` equals `db_meta.word_count` (> 0).
     - Perform the atomic file swap inside a `LexiconRepository.replaceDatabase(tempFile)` method guarded by `databaseLock.writeLock()`: close the open DB, back up the existing DB to `lexicon.db.bak`, move `tempFile` into place, open and run a 1-row smoke query, and roll back from `.bak` on any failure (deleting `.bak` on success). Call this strictly on `Dispatchers.IO`, never Main.
   - `ModelDownloadManager.kt`: Fall back to tier expected byte size when `Content-Length < 0`, parse the GGUF header (magic `"GGUF"`, valid version `2` or `3`, non-zero tensor/KV counts) instead of 4 bytes only.
   - Add real install-path JVM unit tests for both managers (wrong-schema SQLite rejected & old DB preserved, truncated gzip rejected, corrupt GGUF header rejected).

2. Settings Key Migration & No-Op Guard (S1, S2, S3, V6):
   - `AiSettings.kt`: In `loadApiKey()`, skip migration if a ciphertext already exists (prevents stale legacy from clobbering newer keys); when migrating, write ciphertext AND verify `apiKeys.read()` succeeds *before* removing the legacy plaintext key.
   - `SettingsSheet.kt`: Skip `save()`/`configureAi()` when the user taps an already-active engine chip or Apply with unchanged values (dirty-check) so loaded GGUF models aren't torn down on no-ops. Persist the SFX toggle in `AiSettings`.

3. Voice Double-Speak, Lifecycle & Splash Error Gate (V1, V4, V5, K9, G3, G4):
   - `FastPathRouter.kt` / `AiVoiceViewModel.kt`: Speak in exactly one place — remove `voiceOutput.speakNormal(...)` from `FastPathRouter` (keep `soundItOut` returning empty `spokenReply`) so `AiVoiceViewModel` owns all TTS playback without cutting off and restarting replies.
   - Add `Job` cancellation + `ensureActive()` to `AiVoiceViewModel.handleUtterance()`.
   - Stop TTS/STT in `MainActivity.onPause()`, and attach an `OnAudioFocusChangeListener` in `AndroidVoiceOutputEngine` to stop/duck on focus loss.
   - `SplashOverlay.kt`: If lexicon init fails, surface an error message + Retry button instead of dismissing silently into a broken app.
   - `MindMapStudioScreen.kt` / `StudioViewModel.kt`: Replace UI-label string matching in Quick-Spawn with a typed `enum class QuickSpawnAction`.

4. ETL Fixes: Ranked Reverse Search, PIE Roots, & QLoRA Reproducibility (E1, E2, E3, E4, E5, R1, R4, R5):
   - `LexiconRepository.kt:93` & `etl/test_queries.py:74`: Add `ORDER BY rank` (BM25) to `lexicon_fts` queries, add an ETL pytest asserting `'smell rain'` returns `petrichor` first, and re-capture `docs/benchmarks/lexicon_queries.md`.
   - `etl/build_lexicon.py`: Populate `pie_roots` during `finalize_db()` from `etymology_nodes WHERE lang_code = 'ine-pro'` (so PIE roots actually populate from the English Kaikki dump!) — or explicitly document if left for a separate PIE corpus. Add a test for `apply_mobile_slim` on a synthetic DB, guard `--verify-only` cleanly when `lexicon.db` is missing, and fix `fire` seed `syllable_text` / `syllable_count` consistency.
   - `etl/generate_lora_dataset.py`: Align default `--samples` to `20000` (matching `validate_lora_dataset.py --expect 20000`) and add a deterministic `--seed 42` for `random.shuffle`.
   - Docs polish: Remove the two remaining `<15 ms` assertions from legacy docs (or mark them superseded), move the unartifacted 315.6 MB full-gz figure out of the "Verified" table, and update `docs/lexiforge-audit-remediation-2026-12-01.md` Remaining Limits.

5. Verify:
   - Run `python -m pytest etl -q` and `./gradlew :app:testDebugUnitTest :app:assembleDebug`, push to `origin/main`, confirm GitHub Actions CI is green, and verify on Moto G (`ZT4222BMWN`) that fast-path voice speaks once and stops on backgrounding.
```

Once that batch lands and CI turns green, B1 is eliminated, `"smell of rain"` actually returns **`petrichor`**, fast-path voice stops double-speaking, and every remaining claim in the repo is backed by hard tests and artifacts.
