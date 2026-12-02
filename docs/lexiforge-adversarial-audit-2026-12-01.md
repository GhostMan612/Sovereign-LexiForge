# Adversarial Deep Audit — Sovereign-LexiForge at `6d07bd2`

**Repo:** GhostMan612/Sovereign-LexiForge · **Head audited:** `6d07bd2` ("Preserve recoverable cloud keys when applying unrelated settings", 23 commits, main only, 0 open PRs/issues)
**Date:** 1 Dec 2026 · **Method:** three parallel read-only tracks (Android app; ETL/data engine; docs-vs-code reconciliation) against the local clone at `~/workspace/sovereign-lexiforge-docs/verify-clone` (synced, clean), plus the synthesizer's own spot-verification of headline claims and an independent download-and-inspect of the published release asset. No builds of the Android app (no toolchain on this VM), no device touched, nothing pushed or edited.
**Prior reports:** v1 docs-only audit 30 Nov 2026 (`lexiforge-deep-audit-2026-11-30.md`); v2 full-code audit 1 Dec 2026 at `0e7c2d5` (`lexiforge-deep-audit-2026-12-01.md`); remediation doc in-repo (`docs/lexiforge-audit-remediation-2026-12-01.md`).
**Scope exclusion (standing):** the build/hygiene/security track was NOT re-run. Its result was removed before delivery in the v2 audit and is not reconstructed here. Keystore findings below are presence/wiring only — no crypto-strength judgment, no secrets sweep, no manifest/permission review.

**Numbering note:** the three tracks used colliding prefixes (Track A concurrency `F-C*` vs Track C docs `F-C*`). This report renumbers everything into one scheme and notes the original label: **B1** blocker; **D** download, **S** settings/AI, **K** concurrency, **V** voice/audio, **G** general sweep (all Track A); **E** ETL/data (Track B `F-B*`); **R** docs-vs-code (Track C `F-C*`).

## Verdict: REMEDIATION LARGELY REAL — NOT GREEN

The remediation batch is real, not theater. The slim URL, per-read timeouts, capped progress, quick_check-before-swap, draft-then-apply Settings, Keystore wiring, cursor locking, transactional lyrics/pins, Locale.ROOT, the 68-word seed, BGM removal, and the SoundPool queue all survived genuine attempts to break them. The published slim asset checks out byte-for-byte against its claims (see §2).

But the adversarial pass found **1 blocker, 29 faults, and several remediation-doc claims that are false as stated**:

- **B1 (blocker):** the "schema check" before the atomic swap is presence-only. A wrong-but-openable DB installs and permanently destroys the good one, with no rollback.
- **Download integrity is thinner than claimed:** declared-length checks are vacuous when `Content-Length` is absent (D1), GGUF validation is 4 magic bytes (D2), no SHA-256 on either in-app download (D3), and no test covers either download manager's install path (D4).
- **Key migration has two loss branches** the doc does not admit: read-after-removal loses the key outright (S1); a stale legacy key can clobber a newer ciphertext (S2).
- **The swap bypasses the repository write lock** (K1) — invalidation waits for the lock, but the thing that changes the data does not.
- **The app speaks fast-path replies twice** (V1), TTS keeps speaking after backgrounding (V5), and the voice path has no job cancellation (K9).
- **The QLoRA 20,000-conversation dataset is not reproducible from the repo's own defaults** (E3/R1), and the full-DB counts remain self-asserted with the DB absent (R2).
- **Reverse search is unranked** in both the benchmark harness and production — the repo's own evidence returns `onding` for "smell of rain" while `petrichor` is never returned (E1).
- **`pie_roots=0` is structural, not a data gap:** the only ingestion path looks for PIE entries in an English-only dump, and no PIE source exists in the pipeline (E2).
- **`<15 ms` is still asserted in two legacy docs**, contradicting the remediation doc's own denial (R4); the 315.6 MB gzipped full-DB figure sits in a "Verified" table with no artifact (R5); the splash still dismisses on lexicon failure with no error surface (G3/R3); the device serial is now in **24 places** (R6).

No remediation-doc claim was found to be fabricated — every claim has real code behind it. The failures are in the *strength* of the claims: presence checks described as validation, function-level tests described as path coverage, and defaults described as reproducible. Until B1 is fixed, do not call this closed.

## 1. What survived the attack (verified)

- **CI + release (taken as given, re-confirmed by the parent):** run 46739956939 success on `6d07bd2` (etl-tests 21 passed, android-unit-tests pass); release v0.1.0-alpha published; download URL HTTP 200.
- **Download:** slim URL is the actual runtime URL (sole construction site); timeouts are connect/read only, no `callTimeout` on either path; progress counts compressed bytes, capped at 0.99, `1f` only after validation + swap; `quick_check` is a strict single-row `"ok"` before swap; pre-swap failures preserve the old DB.
- **Settings/AI:** per-keystroke teardown is gone (`configureAi` has exactly two call sites); rate-only saves skip `configureAi`; stub still the default but returns setup guidance with `requiresModelSetup`, fast-path commands retained, Open Settings wired; Keystore on both save and load paths, migration write-before-remove, no remaining plaintext `putString(KEY_API_KEY)`, blank-recovery guard exists with test.
- **Concurrency:** all 12 `rawQuery` sites inside read lock + `.use`; dossier/etymology load-path cancellation verified; single shared transactional `pinWord` for UI and tools; single repository instance; no deadlock or lock-order inversion found.
- **Audio:** BGM removal exact (2,936,589 bytes, zero `bgm`/`MediaPlayer` matches repo-wide); all six SFX loaded and played on reachable paths; SoundPool first-play queue verified; voice orb reachable.
- **ETL/data:** schema is 12 relations (11 tables + 1 FTS5), not 17; seed DB 68 words, `vigilant` present with 3 syllables, `quick_check` ok; SHA-256 download receipts verify cached corpora before reuse; `--verify-only` missing-archive and probe-failure bugs fixed; QLoRA filenames aligned; 21 ETL tests pass locally (run by Track B: 21 passed in 0.16 s).
- **Docs:** F1, F2, F3, F4, F6, F7, F9, F10 genuinely resolved; committed audit report is faithful to the original (same content + 2 accurate framing lines); benchmark file is honest desktop-only evidence; test counts independently reproduced (21 ETL = 18 `def test_*` + 3 parametrized; 38 JVM `@Test` = 37 runnable + 1 env-gated).

## 2. Independent release-asset verification (parent, not a track)

Track B and Track C both labeled the published slim asset UNTESTABLE-FROM-REPO because they did not download it. The parent did — downloaded `lexicon_slim.db.gz` from the live `releases/latest/download` URL into `~/workspace/sovereign-lexiforge-docs/release-check/` and inspected it:

| Claim (release notes) | Measured |
|---|---|
| Size 142,288,059 bytes | 142,288,059 bytes ✓ |
| SHA-256 `763252ae…fff7a2d` | exact match ✓ |
| Gzip valid | `gzip -t` ok ✓ |
| Expanded 343,715,840 bytes | 343,715,840 bytes ✓ |
| 175,679 words, schema version 2 | 175,679 words; `db_meta` `schema_version='2'`, `word_count='175679'`, `profile='mobile-slim'`, `built_at='2026-11-30T03:06:22Z'` ✓ |
| SQLite integrity | `PRAGMA quick_check` = `ok` ✓ |
| `lexicon_fts` 175,679 | 175,679 ✓ |
| Senses 337,628; phonetics 129,958 | measured 337,628 / 129,958 ✓ |
| `vigilant` present | present ✓ |
| `pie_roots` 0 | measured 0 ✓ (consistent with the admission) |

**The slim asset is VERIFIED, not untestable.** The full 933,629-word DB remains UNTESTABLE-FROM-REPO (absent by design, only a pasted report + SHA-256 `9c4de555…` with nothing to check it against). Note: `gzip -lv` shows the archive's internal name is `lexicon_slim.db`, not `lexicon.db`.

## 3. Blocker

### B1 — "Schema check" is presence-only; a wrong-but-openable DB installs and destroys the good one, no rollback
`LexiconDownloadManager.kt:61-65` requires only that a `db_meta` row `schema_version` exists and is non-blank. No value comparison (no `== "2"`), no check that `words`/`senses`/`lexicon_fts` exist, no `word_count` check, no full `integrity_check`. A SQLite file containing only a `db_meta` table, or `schema_version="1"` / `"garbage"`, or a valid DB missing the lexicon tables, passes `quick_check` and swaps in via `REPLACE_EXISTING` (`:78-89`). No backup copy is kept anywhere. `LexiconRepository.ensureOpen()` then happily opens the bad file (it only fails on unopenable files), so the app silently degrades to empty results with recovery only via re-download or clearing app data. **[spot-verified by parent — I read the check and the swap; the check is exactly `moveToFirst() && !getString(0).isNullOrBlank()`.]** Breaks the remediation claim "schema checks before atomic swap" as a substantive gate (presence ≠ schema validation). Fix: assert the `schema_version` value, assert expected tables exist, assert `word_count` matches `SELECT COUNT(*) FROM words`, and/or keep the previous DB as a rollback copy until the new one serves one successful query.

## 4. Faults — download (Track A, `F-D*` → D*)

### D1 — Declared-length validation is vacuous when `Content-Length` is absent, on both paths (fault, high)
`DownloadIntegrity.kt:9`: `require(expected < 0 || actual == expected)`. `LexiconDownloadManager.kt:51` passes `body.contentLength()` straight through; `ModelDownloadManager.kt:115` passes `declaredLength` to `validateGguf` even though `:93` already computed a fallback `expected` (tier size) used for progress only. With chunked/absent `Content-Length`, a truncated GGUF with valid magic installs, and a member-boundary-truncated lexicon gzip is caught only by the gzip trailer + `quick_check` backstop. **[spot-verified]** Breaks "declared-length checks before atomic swap" as an unconditional guarantee.

### D2 — GGUF validation is 4 magic bytes; corrupt interior installs (fault)
`DownloadIntegrity.kt:12-19` checks length + first 4 bytes `GGUF` only — no version field, no header-structure parse, no size-vs-tier cross-check. A file with correct magic/length but corrupt body installs; failure is deferred to native load (gracefully messaged, `LocalGgufLlmProvider.kt:141-147`, but after a 0.5–2.1 GB download).

### D3 — No SHA-256 / authenticity check on either in-app download (fault)
Zero hash/checksum code in `android/app/src/main/`; neither manager compares against a pinned hash, and the release SHA-256 published in `docs/releases/v0.1.0-alpha.md` is never consumed by the app. The remediation doc admits this in Remaining Limits, so this contradicts the audit-v2 A5 aspiration, not the doc's literal claim — but it is the largest remaining integrity hole. ETL-side SHA-256 receipts never reach the app.

### D4 — No test covers either download manager's install path (fault)
Zero test files reference `LexiconDownloadManager`, `ModelDownloadManager`, or `downloadFullLexicon`. `DownloadIntegrityTest.kt` tests helpers in isolation only. Untested: validation actually running before the move in either manager; truncated gzip; corrupt CRC; unknown-length behavior; failure-leaves-old-DB-intact; GGUF rejection at install; cancellation. The remediation claim "GGUF length/magic validation has positive/negative tests" is true at function level and misleading at path level.

### D5 — GGUF load path validates nothing and ignores tier selection (fault)
`LocalGgufLlmProvider.kt:33-39` `detectedModels()` filters by `.gguf` extension only; `complete()` (`:54-68`) loads `models.first()` — alphabetical first, not the tier the user downloaded/selected (Settings tier choice only affects the download button). Any `.gguf` file placed in `files/models/` by another route is fed to native generation unvalidated. `LocalGgufLlmProvider` never calls `DownloadIntegrity`. Mitigation: native load failure surfaces as a friendly message (`:141-147`).

### D6 — Sideload scripts install with zero validation (fault, low)
`etl/push_lexicon.py` copies any file to `files/lexicon.db` with no `quick_check`; `etl/push_model.py` copies any `.gguf`-suffixed file with only an extension check. Developer-only paths, but in-repo install paths that bypass every gate in this audit. Also `LexiconRepository.kt:45-56` copies the bundled seed asset with no validation.

### D7 — Lexicon path has no free-space precheck and no decompressed-size cap (fault, low)
Unlike the GGUF path (`ModelDownloadManager.kt:57-63`, `requiredFreeMb = tier.sizeMb + 250`), the lexicon path checks nothing before downloading ~142 MB and inflating ~343 MB. A full disk fails late with `IOException` → temp deleted, old DB intact — safe but wasteful — and there is no cap on expanded size (gzip-bomb shape).

### D8 — Stale lexicon temp file never cleaned on startup (cosmetic)
`LexiconDownloadManager.kt:44` uses fixed `lexicon.db.download`, overwritten on next download but never deleted on startup (contrast `ModelDownloadManager.kt:41-46`, which deletes stale `.tmp` files in `init`). A process killed mid-download leaves up to ~343 MB until the next download.

### D9 — Progress silent/approximate when length unknown (cosmetic)
`DownloadIntegrity.kt:37` emits progress only if `expected > 0` (lexicon jumps 0% → 100%); GGUF falls back to nominal `tier.sizeMb * MB` (`ModelDownloadManager.kt:93`), a constant with no in-repo proof it equals the Hugging Face file's exact byte count.

## 5. Faults — Settings / AI (Track A, `F-S*` → S*)

### S1 — "Failed migration preserves the old plaintext" is false as an absolute claim (fault)
Trace `AiSettings.kt:19-33` `loadApiKey()`: if `write(legacy)` succeeds and the legacy removal commits (`:26`), and *then* `apiKeys.read()` (`:28`) throws (Keystore key invalidated, ciphertext unreadable), the `runCatching … getOrElse` catches it, sets `apiKeyError`, and returns `""`. The legacy plaintext is already gone and the ciphertext is unreadable: the key is unrecoverable, and the `save()` guard cannot help because there is nothing left to preserve. The remediation doc states the preservation unconditionally. The code preserves it only on the write-failure branch. No test covers it (mock `read()` always returns `"protected-key"`, `AiSettingsTest.kt:28`). **[spot-verified]** Not a blocker — recovery by re-entering the key exists — but the doc claim is wrong for this branch.

### S2 — Stale legacy can clobber a newer ciphertext (fault)
`loadApiKey()` migrates unconditionally whenever a legacy key is present (`AiSettings.kt:23-25`) — it never checks whether a ciphertext already exists. Reachable sequence: user applies a new key; `save()` writes the new ciphertext (`AiSettings.kt:52`) but the legacy-removal `commit()` fails (`:58-60`, `check` throws) — or the process dies between the two — leaving legacy "old" + ciphertext "new". The next `load()` overwrites the ciphertext with the stale legacy value and deletes the legacy key. The newer key is silently lost with no error. **[spot-verified]**

### S3 — No dirty-check; Apply and chip taps always rebuild (fault, low)
`SettingsSheet.kt:157` calls `updateConfig` unconditionally, even for the already-selected chip, and Apply (`:204`) re-runs it unconditionally. `updateConfig` always saves and calls `configureAi`, and `configureAi` (`LexiForgeApp.kt:81`) always runs `activeProvider?.close()` first — so tapping the selected chip or Apply twice tears down a loaded GGUF model (`nativeClose`) for a no-op change.

### S4 — Toggle persists half-typed drafts with no warning (fault, low)
Dismissing the sheet discards drafts, but tapping any engine chip applies them (`SettingsSheet.kt:91,97-98`). Matches the doc's "until Apply/engine toggle" wording, so intended — but there is no dirty indicator, so a stray chip tap silently persists a half-typed URL/key the user meant to discard.

### S5 — Toggle away from cloud silently persists an invalid draft URL (cosmetic/fault, low)
HTTPS validation (`SettingsSheet.kt:92-96`) runs only when the *applied* mode is `CLOUD_AI`. Toggling to Offline/GGUF with a malformed draft Base URL saves it without complaint; toggling back to cloud then fails validation with no explanation of when the bad value got in.

### S6 — Save + rebuild run synchronously on the Compose main thread (fault, low)
Chip/Apply `onClick` → blocking `commit()` plus a Keystore write, then `configureAi` closes the provider on the same thread. No `configureAi` failure path is reachable in practice (all three provider constructors are non-throwing), so save/configure divergence is theoretical, but main-thread disk + crypto + `nativeClose` is a real jank/ANR risk.

### S7 — Recovery guard is stateful, not structural (fault, low, latent)
The guard depends on `apiKeyError != null` at `save()` time, and `apiKeyError` is reset to `null` at the top of every `loadApiKey()` (`AiSettings.kt:20`) and starts `null` on a fresh instance. Any caller that calls `save(blank)` without a preceding failed `load()` would call `apiKeys.write("")`, which deletes the ciphertext (`KeystoreApiKeyStore.kt:50-51`). Not reachable today (only `save()` caller is `SettingsSheet.kt:97`, which always loads first) — fragile by construction.

### S8 — `save()` is not atomic across the two prefs files (fault, low)
`apiKeys.write()` commits the secrets file before the settings edit commits (`AiSettings.kt:60`-adjacent). If the settings `commit()` fails, the keystore already holds the new key while mode/model/rate still hold old values — transient divergence, self-healing only on retry Apply. Same split-commit shape as S2.

### S9 — Corrupt stored mode silently becomes the stub (fault, low)
`load()` (`AiSettings.kt:36-39`): an unknown `KEY_MODE` string falls through `valueOf` → `getOrNull` → legacy-boost check → `OFFLINE_FAST_PATH`, with no error surfaced. A corrupted prefs value silently downgrades the user to the stub.

### S10 — Failed-load UI misleads (cosmetic)
After a failed load, the API-key field renders blank (`SettingsSheet.kt:68`, draft seeded from `config.apiKey == ""`) while a recoverable legacy key still exists; the only hint is the error text (`AiSettings.kt:30-31`, "Re-enter it and tap Apply"), which implies the key is lost when it is in fact preserved.

### Minor (cosmetic)
- `LEGACY_KEY_BOOST` effectively dead after first save (read in `load()`, never removed by `save()`; permanently shadowed once `KEY_MODE` is written).
- Stale "Boost Mode" terminology in a comment (`AiVoiceViewModel.kt:28`).
- Duplicated default literals `"https://api.openai.com/v1"` / `"gpt-4o-mini"` in `AiSettings.kt:76-77`, `OpenAiCompatibleLlmProvider.kt`, and `LexiForgeApp.kt:84-85` (drift risk).
- `selectedTier` (`SettingsSheet.kt`) not persisted, resets to recommended tier on reopen.
- Toggling to `ONBOARD_GGUF` with no model installed succeeds silently — failure surfaces only at the next utterance via the setup message + Open Settings button (handled, but zero immediate feedback).

### Tests — substantially real, with specific blind spots
`AiSettingsTest.kt` tests the real `AiSettings` class with mocked seams; the mocks can fail in the directions exercised. Blind spots: the real `KeystoreApiKeyStore` is never instantiated in any test (mock context returns the same `prefs` mock for any name, so a wrong-file bug could not be caught); S1/S2 branches untested; mock `commit()` always returns `true`; rate test's persistence assertion is vacuous w.r.t. `apply()`; no Compose/UI test drives the sheet-level toggle path; `AiOrchestratorTest`'s fast-path test uses a mocked router — it proves orchestrator ordering, not that the real `FastPathRouter` retains stub-path commands (that rests on code reading).

## 6. Faults — concurrency / data layer (Track A, `F-C*` → K*)

### K1 — Lexicon file swap bypasses the repository write lock; swap and invalidate decoupled with a stale-read window (fault)
`LexiconDownloadManager.kt:38` has its own `Mutex downloadLock` and `:42` holds it across download + validation + `replaceAtomically` at `:68`. It never acquires `LexiconRepository.databaseLock` and never calls `invalidate()`. The only `invalidate()` call is in `SettingsSheet.kt:130`, *after* `downloadFullLexicon` returns, in a separate coroutine. Consequence is bounded, not catastrophic: the swap is a rename, so an in-flight query's already-open handle keeps pointing at the old inode and does not crash (the original A7 `SQLiteDatabaseClosedException` mode is gone). But in the window, a new query acquiring the read lock sees `db?.isOpen == true` (`LexiconRepository.kt:44`) and reads the **stale** DB; and if the sheet is dismissed / the process dies between swap and invalidate, the new file sits on disk while the cached handle serves stale data until process restart. No test covers download→invalidate sequencing. **[spot-verified]** Breaks the remediation claim as written: *invalidation* waits for the write lock, but the *swap* — the thing that actually changes the data — does not wait for anything in the repository.

### K2 — `invalidate()` is called on the Main thread and can block the UI (fault)
`SettingsSheet.kt:118-131`: `rememberCoroutineScope()` is Main-dispatched; the `scope.launch { … app.lexiconRepo.invalidate() }` at `:130` has no `withContext(Dispatchers.IO)`. `invalidate()` blocks acquiring the write lock until every in-flight IO query (including depth-10 recursive CTEs in `traceEtymology`/`findRootCousins`) releases its read lock. A slow query on the full 933k-word DB therefore stalls Main — ANR risk. By contrast `refreshMeta()` and `SplashOverlay.kt:44` correctly use `withContext(Dispatchers.IO)`.

### K3 — Seed-copy `renameTo` also bypasses the write lock (fault, narrow)
`LexiconRepository.kt:45-54`: when `lexicon.db` is absent, `ensureOpen()` copies the asset to `lexicon.db.tmp` and `renameTo(dbFile)` (`:53`) while holding only the *read* lock. A concurrent download `Files.move` to the same path could interleave. Narrow — requires a download before first query, and the splash normally forces the seed copy first — but a second file-swap path outside the write lock.

### K4 — Lock regression test is genuine but narrow (fault, coverage)
`LexiconRepositoryLockTest.kt:12-58` does reproduce the race and does discriminate (mocked cursor blocks on a latch while holding the read lock; `invalidate()` asserted to time out; after release, `cursor.close()` and `database.close()` each exactly once). Under the old `@Synchronized`-only `invalidate()` it would fail. Limits: exercises only `readMeta()` (seven other query methods share the pattern but are untested); mock-based, so real-SQLite close-while-cursor-open behavior is unexercised; tests `invalidate()`, not the K1 swap path.

### K5 — `cancel()` without `join`, plus `runCatching` swallowing `CancellationException` (cosmetic/latent)
Neither ViewModel joins the cancelled job, so a cancelled job's blocking SQLite query still runs to completion on IO concurrently with its replacement (wasted work only — correctness saved by `ensureActive()`). Every fetch wraps the call as `runCatching { lexicon.… }` inside `withContext` (`DossierViewModel.kt:81,92,96`; `EtymologyViewModel.kt:62,70,87`), which catches `CancellationException` too. Harmless today (lexicon calls are blocking, never throw it; post-`withContext` `ensureActive()` is a second line of defence) — but if any lexicon call ever becomes suspending/cancellable, cancellation would be swallowed into a "not found"/empty result.

### K6 — Bloom can publish into a fresh load's state (fault, low)
`EtymologyViewModel.load()` cancels `bloomJob` (`:50`), but `toggleBloom()` (`:79-90`) does **not** cancel `loadJob`. A bloom started after `load()`'s cancel, for a node from the old seed, can complete after `load()`'s initial clear and its `ensureActive()` passes (it was never cancelled), inserting `bloomedCousins[node.id]` into the new seed's state. Node IDs are DB-stable so the entry is usually still meaningful, but a genuine cross-job stale publication the load-path checks do not cover.

### K7 — Duplicate loads: `selectWord` + debounce, and double deep-link (cosmetic)
`DossierViewModel.selectWord()` (`:60-66`) calls `load()` directly *and* sets `_query`, so the debounced collector (`:40-47`, 200 ms) fires `load()` again for the same word, cancelling the just-started job. `MainActivity.kt` also calls `dossierVm.selectWord(it)` twice for a deep link. Pre-existing (audit v2 A22), unchanged by the remediation. Wasted work, not a stale result.

### K8 — `deleteNode` is a non-transactional two-step write (fault, low)
`StudioViewModel.kt:107-113` calls `dao.deleteEdgesForNode(nodeId)` then `dao.deleteNode(nodeId)` (`StudioDao.kt:78-83`) with no `@Transaction` wrapper. A crash or interleaved `pinWord` between the two steps leaves orphan edges — and nothing prevents it, because `MapEdgeEntity` has a FK only on `mapId`, not on `srcNodeId`/`dstNodeId`. Same shape as the fixed lyrics case.

### K9 — Voice path has no job cancellation at all (fault, out of claimed scope)
`AiVoiceViewModel.kt:96-102` `submitText()` → `handleUtterance()` → `viewModelScope.launch(Dispatchers.IO)` at `:112`, with no `Job` field, no cancel, no `ensureActive()` before the `withContext(Dispatchers.Main)` state publish. Two rapid voice submissions run concurrently; the slower (older) one publishes its reply last. The remediation claim covers only dossier/etymology, so this does not contradict it — but it is the same A8 stale-result race, alive in the voice path. **[spot-verified]**

## 7. Faults — voice / audio (Track A, `F-A*` → V*)

### V1 — Fast-path replies are spoken twice (fault)
`FastPathRouter.kt:41,51` calls `voiceOutput.speakNormal(reply)` for rhyme/define turns, returns the same reply as `spokenReply`, and `AiVoiceViewModel.kt:133` then calls `speakNormal(turn.spokenReply)` again. `speakNormal` uses `QUEUE_FLUSH` (`AndroidVoiceEngines.kt:157`), so the second call cuts off and restarts the first — the user hears the reply start, abort, and restart. (The "sound out"/"pronounce" branch escapes this only because it returns an empty reply.) **[spot-verified by parent — I read both call sites.]** This is the one user-heard bug the remediation introduced/left in place.

### V2 — Pre-load double-play coalesces to one (fault, low)
`pending` is a single-slot map keyed by sound ID (`SoundscapeManager.kt:27,56`), so a second play before load completes overwrites the first (including a different `playNodeBloom` depth/rate). Only one play sounds.

### V3 — Cached `0` sound ID = permanently dead cue, silently (fault, low)
If `pool.load()` returns 0 (load failure), `loaded.getOrPut` caches that `0` (`SoundscapeManager.kt:50-53`); every later play sees `soundId == 0` and skips, never retrying. Same for a missing resource (`getIdentifier` returning 0). No log, no retry. Latent — UNTESTABLE-FROM-REPO for whether it ever triggers.

### V4 — Audio-focus request result ignored at all three request sites; no focus-change listener (fault)
`AndroidVoiceEngines.kt:78-84` builds `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`; requested in `speakNormal`/`soundItOut`/`speakCadence` (`:154,161,172`); the return value is ignored everywhere and the request has no `OnAudioFocusChangeListener` and no `setWillPauseWhenDucked`, so a focus loss mid-utterance (call, another app) is never observed — LexiForge keeps speaking over it.

### V5 — TTS never stopped on pause/background; only release path is dead code (fault)
`MainActivity.kt` has **no** `onPause`/`onStop`/`onDestroy` override at all. `AiVoiceViewModel.onCleared()` (`:140-143`) stops input/output but only when the ViewModel is destroyed. `LexiForgeApp.onTerminate()` (`:106-111`) releases provider, voice input/output, and soundscape — but `Application.onTerminate()` is never called on production devices (audit v2 A24, still true). Net effect: TTS keeps speaking when the user backgrounds the app. SFX are ≤350 ms so the practical impact there is nil. `SoundscapeManager` is an app singleton created once (`LexiForgeApp.kt:59`), never recreated, so this is a dead-release, not a growing leak.

### V6 — SFX toggle does not persist (fault, low)
`setSfxEnabled` only flips an in-memory `MutableStateFlow(true)` (`SoundscapeManager.kt:43-44,60-65`); `AiSettings.kt` has no SFX key (only `sound_it_out_rate`). Toggling SFX off in Settings resets to ON on every process restart. A user-facing setting that doesn't stick.

### V7 — `SpeakMode` enum still dead (cosmetic, pre-existing A16, not remediated)
`VoiceContracts.kt:5` defines `enum class SpeakMode { NORMAL, SOUND_IT_OUT, CADENCE }`; the only repo-wide hit is the definition itself.

### V8 — Stale BGM references in legacy docs (cosmetic)
`docs/01_MASTER_BLUEPRINT.md:27,41` and `docs/05_ASSET_AND_AUDIO_MANIFESTS.md:20,27-28` still name/spec the deleted BGM loops. Both files are header-labelled superseded/legacy, and 05's own header says the BGM proposal was removed — but the body still specifies the deleted loops. `CHANGELOG.md:9,63` mentions are legitimate historical removal records.

## 8. Faults — general sweep (Track A, `F-G*` → G*)

### G1 — Hardcoded strings: 65 literals, still zero `stringResource` (fault, medium-low)
65 `Text("…")` literals in main Kotlin (v2 counted 64); `strings.xml` still contains only `app_name`; zero `stringResource()` usages anywhere. Worst cases: all Settings labels (`SettingsSheet.kt:109-280`), all Studio labels (`MindMapStudioScreen.kt:96-275`), dossier labels (`WordDossierScreen.kt:78,89,142-147`, including the overpromising "Search LexiForge (or reverse-describe)"), voice-orb strings, tab labels, and 7 remaining `"melancholy"` default literals. **[spot-verified by parent — my own grep: 65 `Text("…")` literals, 0 `stringResource`.]** The remediation doc explicitly scopes "full localization … outside this batch," so this does not contradict a remediation claim — but the v2 "zero hardcoded strings" claim remains false in the code. Blocks any localization; no runtime breakage.

### G2 — Dead code only partly cleaned (cosmetic, PARTIAL on the v2 A16 cleanup)
Fixed: `bloomedCousins` now populated (`EtymologyViewModel.kt:81-89`) and rendered. Still dead: `StudioDao.observeMaps()` (`:42`, zero callers), `LexiconRepository.searchPrefix()` (`:64`, zero callers; no autocomplete exists), `SpeakMode` enum (see V7), `GgufTier.fromFileName()` (`ModelCatalog.kt:51-52`, zero callers), redundant proguard line (`app/proguard-rules.pro:3`, subsumed by line 2's `ai.**` keep). `ModelDownloadManager.installedModels()` (`:48-53`) also has zero callers (`SettingsSheet.kt:86` uses the duplicate `LocalGgufLlmProvider.modelInfo()` instead).

### G3 — Splash dismisses on lexicon failure with no error surface (fault, low, v2 A21 persists)
`SplashOverlay.kt:39-45`: `ready = ok` is recorded, but the fade and `onDone()` run unconditionally. If the lexicon fails to open, the splash still dismisses; the user lands on an app whose lookups silently return "not found." (Corroborated independently by Track C as R3.)

### G4 — Quick-spawn label coupling persists (fault, low-medium, v2 A20 persists)
`MindMapStudioScreen.kt:59` defines `QUICK_ACTIONS = listOf("+ Rhymes", "+ Synonyms", "+ Root Cousins", "Speak", "Delete")` and `StudioViewModel.kt:135-145` matches `"+ Rhymes"` / `"+ Synonyms"` / `"+ Root Cousins"` verbatim in a `when`. Renaming a label still silently disables the action (falls to `else -> emptyList()`).

### G5 — FastPath ASCII-only + overpromising search label persist (fault, low, v2 A26 persists)
All three `FastPathRouter` regexes are `[a-z-]+` — `café`, `o'clock`, any non-ASCII word falls through to the LLM/stub. The dossier search field is still labeled "Search LexiForge (or reverse-describe)" (`WordDossierScreen.kt:78`) but only does exact `lookupDossier` — `reverseSearch`'s only caller in the whole app is the LLM tool (`LexiconToolRegistry.kt:63`); the UI has no reverse-search path.

### G6 — `en` → Old English crest persists (cosmetic, v2 A29 persists)
`EraCrests.kt:9` maps `"en"` to `crest_old_english`.

### G7 — Syllable estimator is ASCII-only (cosmetic/fault, low)
Fallback regex `LyricSyllableCounter.kt:12` counts only ASCII `[aeiouy]+` groups, so accented words are undercounted — e.g. `café` estimates 1 syllable instead of 2. Only affects unknown (non-dictionary) words.

### G8 — Persisted syllable counts carry no "estimated" flag (fault, low, PARTIAL)
Unknown words fall to a vowel-group estimator and increment `estimatedWords`; the UI shows `"syllables (est.)"` (`MindMapStudioScreen.kt:245`). But persisted `LyricLineEntity.syllableCount` (`StudioEntities.kt:58`) is a bare `Int` — a consumer of persisted lines cannot tell a dictionary count from an estimate. "Explicitly estimated" holds for the UI badge only. Related caveat: UI counts are computed from the live lexicon at edit time while persisted per-line counts freeze at save time, so after a lexicon swap persisted counts are stale until the next lyric edit, and the UI badge does not recompute (the `observeLyrics` collector fires only on lyric changes); if a save fails after the UI was updated, the badge shows unsaved counts.

### G9 — One bare `uppercase()` survives (cosmetic)
`WordDossierScreen.kt:107` — `dossier.lemma.replaceFirstChar { it.uppercase() }` with no `Locale`. Display-only title-casing; on a Turkish-locale device a lemma starting with `i` renders `İ`. The only surviving bare case conversion in the app; everything else uses `Locale.ROOT`.

### G10 — JNI error-code regex requires a whole-string match (cosmetic)
`LocalGgufLlmProvider.kt:141-152` `parseGenerated` intercepts whole-string `GGUF_[A-Z_]+` matches and throws a user-friendly exception — but a code embedded in longer output would slip through as speakable text.

### Confirmed clean (general sweep)
- Transactional lyric replacement verified; dictionary syllable counts for persisted lines + UI totals verified (same function, same lookup), with the G8 staleness caveat.
- Turkish-locale test is real: `LyricSyllableCounterTest.kt:22-31` genuinely sets default locale to `tr-TR`.
- 68-word seed incl. `vigilant` verified (asset queried read-only: 68 words, `vigilant` `syllable_count = 3`, `db_meta` `word_count = 68`, zero `NULL` syllable counts).
- No stub behavior in FastPathRouter / LexiconToolRegistry / AiOrchestrator / DeviceSpecInspector / ModelCatalog. Orchestrator is a real bounded ReAct loop. `DeviceSpecInspector` reads real `ActivityManager`/`StatFs`/`/proc/cpuinfo`/`Build.SUPPORTED_ABIS`. `ModelCatalog` has three real Hugging Face GGUF URLs.
- JNI has no stubs: `jni.cpp` (268 lines) is a real llama.cpp engine; zero TODO/stub/dummy hits.
- Navigation: no dead destination found. Deep link handled twice (`MainActivity.kt:113` and `:155-158`) — idempotent, redundant (see K7).
- Grep sweep: zero `TODO` / `FIXME` / `XXX` / `HACK` / `placeholder` / `dummy` / `not implemented` in main Kotlin/C++/XML. Only `stub`/`Stub` hits are the deliberate `StubOfflineLlmProvider`.
- `EraCrests.kt`, `SplashOverlay.kt`, `Theme.kt`, `VoiceUiState.kt`, `LexiconModels.kt` all have real callers.

## 9. Faults — ETL / data engine (Track B, `F-B*` → E*)

### E1 — FTS reverse search is unranked in the harness AND in production (fault)
`etl/test_queries.py:73-74`: `SELECT word_id, lemma FROM lexicon_fts WHERE lexicon_fts MATCH 'smell rain' LIMIT 10` — no `ORDER BY rank` / `bm25()`. `LexiconRepository.kt:93`: identical unranked `MATCH ? LIMIT ?`. **[spot-verified]** FTS5 without `ORDER BY rank` returns rowid order, not relevance. The repo's own benchmark proves the consequence: **all five probe words return `onding` (word_id 319921) as the reverse-search answer for "smell of rain"** (`docs/benchmarks/lexicon_queries.md`), while `petrichor` — the word whose definition is the smell of rain — is never returned. The "reverse-dictionary search" feature works mechanically but returns arbitrary matches. This breaks the claim that the committed benchmark demonstrates a working reverse search; it demonstrates a working *unranked* one.

### E2 — `pie_roots=0` is structural, not a data gap (fault)
The only ingestion path is `etl/build_lexicon.py:131-146`: Kaikki entries with `lang_code == "ine-pro"` carrying a gloss. But the pipeline's only Kaikki source is the **English** dump (`etl/fetch_and_build_full.py:23-27` `SOURCES` — English Kaikki + CMUdict, nothing else). No PIE source is downloaded, and no code parses `Reconstruction:Proto-Indo-European/*` etymology templates (despite `docs/02` claiming those as inputs). The atlas can never populate as wired; the 0 is the deterministic output of the current pipeline, not an unlucky corpus. The admission is honest, but no doc or code states *why* it's 0 or what would fix it (a separate PIE dump or template parsing). Breaks the remediation's implicit framing of `pie_roots=0` as a known limitation rather than a dead feature.

### E3 — QLoRA 20k dataset not reproducible from defaults (fault)
All three scripts now agree on `lora_lexiforge_v1.jsonl` — drift fixed. **But:** the generator's default is `--samples 10000` (`generate_lora_dataset.py:25`), while the validator's default is `--expect 20000` (`validate_lora_dataset.py:17`). **[spot-verified]** The documented "20,000 conversations / 26,073 tool calls" (`docs/02_ONBOARD_AI_AND_VOICE.md`, `CHANGELOG.md:60`) is reproducible **only** with the undocumented flag `--samples 20000`. A default run produces 10,000 conversations and then *fails* the validator's default expectation. The 26,073-call arithmetic is internally consistent with 20,000 samples (each row yields exactly one conversation — pattern A with 1 call, or pattern B with 2 calls when ≥3 rhymes exist: 13,927×1 + 6,073×2 = 26,073), but there is **no dataset artifact and no validation log anywhere in the repo** — only the generator. Also `random.shuffle(rows)` (`:42`) is unseeded, so even a correct invocation isn't byte-reproducible. Label: UNTESTABLE-FROM-REPO + reproducibility fault. (Corroborated independently by Track C as R1.)

### E4 — `--verify-only` still crashes when `lexicon.db` is absent (cosmetic)
Raw `OperationalError` traceback at `fetch_and_build_full.py:83`, reproduced live. Exits nonzero, so not a silent pass. The `.gz`-missing and probe-failure fixes are real; this third missing-file case was never covered.

### E5 — Seed `fire` is internally inconsistent (cosmetic, data)
`words` row for `fire`: `syllable_text='fire'` (0 `·` separators → 1 syllable by the dot convention) but `syllable_count=2`. Mechanism: `syllable_text` comes from the hyphenation list `["fire"]` (`etl/build_seed_db.py:217`), while `syllable_count` comes from `parse_arpabet` counting vowel phonemes (`etl/build_lexicon.py:64`; `F AY1 ER0` → 2). Only 1 of 68 words mismatches (verified by query). Sound-It-Out splits on `·`, so `fire` displays as one chunk while pacing uses count 2. Standard dictionaries treat "fire" as 1 syllable; the ARPAbet-derived count is the outlier here.

### E6 — `wordfreq`-missing fallback is silent (cosmetic)
`etl/build_lexicon.py:440-441`: `except ImportError: freq_fn = lambda w: 999999` — no warning. Every `freq_rank` becomes identical, making the top-80k slim selection arbitrary (insertion order) and degrading rhyme/dataset ordering (`ORDER BY freq_rank`). Mitigated in practice by `etl/requirements.txt` pinning `wordfreq>=3.1.1` and CI installing it, but a local build without it silently produces a wrong slim DB. V2 E12 nit, unaddressed.

### E7 — Legacy doc still contradicts the repo's own benchmark (cosmetic)
`docs/02_DATA_PIPELINE_AND_ETYMOLOGY.md:16` header: "Pre-Computed Phonetic Keys (**Sub-2ms Rhymes**)" — directly contradicted by the committed evidence (rhymes 48.17–297.04 ms in the sequential pass, 4,377 ms in the disclosed concurrent run). Same doc's `:28` still describes `pie_roots` as a "Dedicated Proto-Indo-European root atlas" with no zero-rows caveat. Mitigating fact: the doc self-labels line 1 as "Legacy planning document — superseded by 01_DATA_ENGINE_AND_ETL.md. Kept for historical context only" and is not in the README documentation index. Cosmetic, but the remediation doc's "UI-vs-data wording corrected" claim is not literally true across the whole tree.

### Verified (ETL)
- Schema count, seed DB, download receipts, `--verify-only` fixes, QLoRA filename alignment, 21-test suite — all check out.
- Slim build: `etl/slim_from_full.py` copies the full DB, runs `apply_mobile_slim` (`etl/build_lexicon.py:343-385`), `finalize_db` rebuilds FTS from scratch, creates 12 indexes, refreshes `db_meta`. E6 docstring fixed ("No neighbour expansion is performed; edges touching removed words are dropped"). Code path VERIFIED; the published asset itself is now independently VERIFIED by the parent (§2).
- Integrity: `download()` reuses only on matching `.sha256` receipt; truncation rejected; `.gz` fully decompressed to validate CRC before promotion; partials deleted on exception; OEWN download now `check=True`. Limit: receipts are self-issued — no vendor-published hash is ever checked. Cache-integrity, not source authenticity.
- Tests: 21 passed in 0.16 s (run locally by Track B). Coverage genuine for the E5 fixes and the seed; **hole:** zero tests cover `apply_mobile_slim` / `slim_from_full.py` — the exact code path that produced the release asset. The FTS test only asserts MATCH `'earth'` returns `'earth'` among 5 hits — no ranking assertion, so it cannot catch E1. No test asserts `syllable_text`/`syllable_count` agreement, so it cannot catch E5.
- Full-DB counts: internally consistent, README's eight counts match the benchmark table exactly, and README/ROADMAP/CHANGELOG link the benchmark as evidence instead of asserting counts bare. But the full DB is gitignored and absent; no build log is committed. Reproducing the counts requires the 534 MB Kaikki download + OEWN + a full build. **UNTESTABLE-FROM-REPO.**

## 10. Faults — docs vs code (Track C, `F-C*` → R*)

### R1 — QLoRA 20,000-conversation dataset not reproducible with documented defaults (fault)
`docs/02:32`, `ROADMAP:11`, `CHANGELOG:52` assert 20,000 conversations / 26,073 tool calls / 100% `tool_call_id` pairing. Code: `etl/generate_lora_dataset.py:24` defaults `--samples 10000`; `:36-37,44-45,79` cap output at `args.samples` — a default run yields at most 10,000. `--samples 20000` appears in no doc (zero `samples` hits across README/CHANGELOG/ROADMAP/docs/01/docs/02/remediation doc). The file is absent by design (gitignored). Arithmetic is exactly consistent, suggesting a real off-repo run — but not reproducible from the repo as documented. Same finding as E3, reached independently. *Fix: document `--samples 20000` or withdraw the count; add dataset absence to Remaining Limits.*

### R2 — Full-DB count artifact is self-asserted; the DB is absent (fault)
`docs/benchmarks/lexicon_queries.md:6-8,21-32` reports all 12 counts, SHA-256 `9c4de555…`, 763,396,096 B — but `etl/lexicon.db` is not in the clone (gitignored by design); no way to check the SHA or re-run `report()`. Same for the slim expanded-DB SHA-256 `60fb1dd2…` in `docs/releases/v0.1.0-alpha.md` — now independently verified by the parent for the slim asset (§2), but the full-DB SHA remains checkable by no one without the DB. The remediation doc presents it as "[Committed full-DB output]" without noting the underlying DB is absent.

### R3 — Splash still dismisses when the lexicon is not ready; no error surface (fault, low)
`SplashOverlay.kt:44-49`: `ready = ok`, then fades and calls `onDone()` unconditionally regardless of `ok`. Same finding as G3, reached independently.

### R4 — `<15 ms` fast-path claim still asserted in-repo, contradicting the remediation doc's own denial (fault)
`docs/03_VOICE_AND_ONBOARD_AI_LOOP.md:20` "Offline Fast-Path (`FastPathRouter.kt`, <15ms)"; `docs/01_MASTER_BLUEPRINT.md:36` WO-004 "<15ms offline fast-path commands". **[spot-verified]** Remediation doc `:35` says "no device-wide `~1 ms` or `<15 ms` guarantee is asserted" — strictly false as written. Both files are labeled legacy at line 1 and current docs are correctly caveated, but the benchmark itself contradicts `<15 ms` for rhymes (48–297 ms desktop, `lexicon_queries.md:49,68,96,115`), and `docs/03:20` lists "rhymes with X" as a fast-path command. *Fix: delete `<15 ms` from both legacy files or add a "superseded latency claim" note; soften remediation `:35` to "in current docs."*

### R5 — 315.6 MB gzipped full-DB size asserted as "verified" with no in-repo evidence (fault)
`docs/01:23` "Gzipped Size: `315.6 MB`" inside a section titled "Verified Full Database Metrics"; repeated `CHANGELOG.md:57`. The benchmark file records only uncompressed bytes + SHA; no `.gz` artifact exists in-repo; the published release holds the slim archive (142,288,059 B), not a full 315.6 MB gz. Plausible (~41% compression) but unverifiable.

### R6 — Device serial `ZT4222BMWN` still published, now in more places (cosmetic, low; irreversible)
**[spot-verified: 24 occurrences in 10 files]** — `docs/benchmarks/moto_gguf_prefix.md:6`; `docs/01:56`; `docs/05:8,23,26,33,43,46,55,56,57,63,64,65`; `CHANGELOG.md:22,58`; `CONTRIBUTING.md:35`; `etl/push_lexicon.py:18`, `etl/push_model.py:11` (as `--serial` defaults); `etl/train_qlora.py:18,59`; audit report `:59,124`; and the remediation doc itself **adds one** (`:11`, A6 row).

### R7 — Dead code (v2 A16) partially survives (cosmetic)
`LexiconRepository.kt:64` `searchPrefix()` — zero callers; `StudioDao.kt:42` `observeMaps()` — zero callers; `VoiceContracts.kt:5` `SpeakMode` — zero usages. (Counter-point: `bloomedCousins` now genuinely used, `EtymologyMapScreen.kt:92-93,244,270`.) Same finding as G2, reached independently.

### R8 — `HOLO` declared, never written (v2 E7, cosmetic)
`etl/schema.sql:48` comment lists `HOLO`; `etl/build_lexicon.py:25` `REL_MAP` has no `HOLO`.

### R9 — `push_lexicon.py` still leaves the staged copy on-device (v2 E9, half-open, cosmetic)
`etl/push_lexicon.py:39-42` `chmod 666`, `run-as cp`, no `rm -f` (contrast `etl/push_model.py:39`, which does `rm -f`).

### R10 — `train_qlora.py` docstring vs printed command still contradict (v2 E12 remnant, cosmetic)
`:15` `python convert_hf_to_gguf.py …` vs `:57` `python llama.cpp/convert_hf_to_gguf.py …`.

### R11 — Quick-spawn still keyed on UI label strings (v2 A20, cosmetic)
`StudioViewModel.kt:127-131` matches `"+ Rhymes"` / `"+ Synonyms"` / `"+ Root Cousins"` verbatim against `MindMapStudioScreen.kt:59`. Same finding as G4.

### R12 — "Offline STT" label contradicts the STT caveat in the same repo (cosmetic)
`ARCHITECTURE.md:16` mermaid `VOICE["Voice Engines (Offline STT + …)"]` vs `SECURITY.md`/remediation doc (correct: `EXTRA_PREFER_OFFLINE` is a hint). Code: only `AndroidVoiceEngines.kt:57` `putExtra(EXTRA_PREFER_OFFLINE, true)`; no `isRecognitionAvailable()` anywhere (v2 A9, disclosed, not fixed).

### R13 — "Drop-In Assets (Verified in APK)" wording has no in-repo artifact (cosmetic)
`docs/04_ASSET_AND_AUDIO_PIPELINE.md:9`. The 10 drawables exist in `res/drawable/`, but no APK is committed.

### R14 — "Verified HF Q4_K_M URLs" untestable from the repo (cosmetic)
`CHANGELOG.md:30`, `ROADMAP.md:13`, `docs/02:40`; URLs exist in `ModelCatalog.kt:15,23,31` (sizes 491/1117/2105 MB as claimed) but HTTP 200 cannot be established from the repo.

### R15 — `LexiconDownloadManager` KDoc still says "full lexicon" while the default URL is the slim release (cosmetic)
`LexiconDownloadManager.kt:19-23` vs `:33-34`.

### R16 — `docs/01:24` mischaracterizes benchmark caveats as "cold/warm" (cosmetic)
Benchmark caveat is "one sequential pass, uncontrolled OS/cache state" (`lexicon_queries.md:10`); no cold/warm split exists there (that belongs to `docs/benchmarks/moto_gguf_prefix.md`).

### R17 — Double handling of the `--es word` deep link persists (v2 A22, partial, cosmetic)
`MainActivity.kt:98` and `:151` both call `dossierVm.selectWord(...)`; idempotent. Init-time double load is gone (`DossierViewModel.kt:46-56`).

### R18 — `onTerminate()` still releases engines in a callback never invoked on production devices (v2 A24, partial, cosmetic)
`LexiForgeApp.kt:106-111`. Counter-point: the false "survives process death" comment is fixed (`AiVoiceViewModel.kt:21` now says "(not process death)").

### Also confirmed fixed in code (Track C spot-checks)
A14 (native error codes mapped to friendly strings, `LocalGgufLlmProvider.kt:143-147`); A27 (`?` binding for syllable filter, `LexiconRepository.kt:184-186`); A28 (`ModelDownloadManager.delete()` validates filename, `:159-160`); A18 (transactional `replaceLyrics`); E8 (deterministic RNG seed from `sha256(cue_id)`, `generate_audio_assets.py:48`); E11 (ingestion caps documented); N4 ("zero hardcoded lexicon data", `ROADMAP:6`, with 65 `Text("…")` literals disclosed, not fixed). N5 legacy docs still unlinked from README.

### Committed audit report vs original — VERIFIED, no material difference
`diff` of the original v2 report vs repo `docs/lexiforge-deep-audit-2026-12-01.md` (added in `d1a5ddb`): same content + 2 added framing lines (committed copy lines 3–4: "Historical, read-only findings at `0e7c2d5`… this original verdict is not a claim about the remediated head", linking to the remediation doc). No passage removed or changed; no verdict, severity, or number altered. The addition is accurate and necessary.

### `docs/benchmarks/lexicon_queries.md` — honest, limited evidence
Captured `2026-12-01T13:27:09Z` from a local full `etl/lexicon.db` on Windows 11/AMD64/Python 3.14.6/SQLite 3.50.4; 763,396,096 B, SHA-256 `9c4de555…`, `built_at 2026-11-30T02:08:27Z`, `schema_version 2`, `word_count 933629`. One sequential pass, fresh connection per probe, uncontrolled cache, no flush, no statistical guarantee. Exact lookups 0.95–1.66 ms; rhymes 48–297 ms; concurrent-run `vigilant` rhyme 4,377.26 ms disclosed but excluded. Old sub-ms/sub-10-ms blanket claims explicitly withdrawn; "desktop SQLite timings, **not Android/FastPathRouter measurements**." What it does not prove: no Android/Moto G/FastPathRouter latency at all; no latency guarantee (n=1 per probe); counts not independently re-derivable (full DB absent — R2); the FTS probe is one identical query (`'smell of rain'` → `onding`) for all five words, and `petrichor` itself is never surfaced (weak FTS evidence, honestly reported — see E1); does not evidence the 315.6 MB gzipped size (R5). Citation audit: current docs cite it correctly everywhere checked — except the two legacy `<15 ms` assertions (R4) and the "cold/warm caveats" mislabel (R16).

## 11. v2 findings F1–F10 re-checked at `6d07bd2`

| Finding | Status | Evidence |
|---|---|---|
| F1 docs-only / Quickstart cannot run | Genuinely resolved | `android/gradlew` mode `100755`; seed `lexicon.db` present, 200,704 B, 68 words, `quick_check` ok |
| F2 orphaned CHANGELOG SHAs | Genuinely resolved | `a41b06f`/`4c10d2c`/`6e8a16c` occur only inside the audit report quoting its own history; zero in README/CHANGELOG/ROADMAP/code |
| F3 no `.gitignore` | Genuinely resolved | `.gitignore` present at root |
| F4 no CI, no LICENSE | Genuinely resolved (was partial) | `.github/workflows/ci.yml` exists (Python 3.11 ETL + JDK 17 Android, push/PR to main); `LICENSE` present |
| F5 20 "verified" claims, zero artifacts | Partially resolved (improved) | Counts now backed by committed benchmark; latency claims withdrawn. **Still unartifacted:** QLoRA 20,000/26,073 counts — `docs/02:32` asserts them while `etl/lora_lexiforge_v1.jsonl` is absent by design (gitignored) |
| F6 three soft spots | Genuinely resolved (was open verbatim) | `README.md:3` "933,629-word"; `README.md:14` full counts + benchmark pointer; `CHANGELOG.md:54` historical counts now dated; `docs/01:17-18` `pie_roots` 0, `lexicon_fts` 933,629 |
| F7 chrome direction reverses | Genuinely resolved | Settings-gear-only top bar: `MainActivity.kt:251-252` |
| F8 security claims + public serial | Partially resolved | Manifest/network-security claims still verify (`AndroidManifest.xml:5,7,11,12`; `network_security_config.xml:5`). **Serial still published — 24 occurrences in 10 files** (R6) |
| F9 version/copy-paste nits | Genuinely resolved | `build.gradle.kts:12` `ndkVersion = "27.0.12077973"` matches CI `ci.yml:34` |
| F10 what was not wrong | Still true | 8 `ToolSpec(` entries in `LexiconToolRegistry.kt:19-33`; all 7 README doc links resolve |

## 12. Remediation-doc claim ledger (consolidated)

| Claim | Verdict |
|---|---|
| Default slim-release URL | VERIFIED |
| Connect/read rather than whole-call deadline | VERIFIED |
| Compressed-byte progress capped below completion until validation | VERIFIED (silent/approximate when length unknown, D9) |
| Gzip check before atomic swap | VERIFIED (implicit — via `GZIPInputStream`; no explicit CRC code; CRC/truncation behavior UNTESTABLE-FROM-REPO) |
| Declared-length check before atomic swap | **CONTRADICTED as unconditional** (D1) |
| SQLite quick-check before atomic swap | VERIFIED |
| Schema checks before atomic swap | **CONTRADICTED as substantive** (B1) |
| GGUF length/magic validation with positive/negative tests | VERIFIED at function level; **CONTRADICTED at path level when length unknown** (D1, D2, D4) |
| No SHA-256 of the download | GAP CONFIRMED — not claimed by the doc for Android; admitted in its Remaining Limits (D3) |
| Cloud fields remain local drafts until Apply/engine toggle | VERIFIED |
| Rate-only saves update TTS without `configureAi()` | VERIFIED |
| Offline/no-model responses explain setup, retain fast-path commands, expose Open Settings | VERIFIED |
| Keystore AES-GCM, ciphertext-only secret prefs (wiring only) | VERIFIED |
| Successful legacy migration removes plaintext | VERIFIED |
| Failed migration preserves plaintext pending recovery | **CONTRADICTED as stated** (S1) |
| Blank recovery draft must not erase a recoverable key | VERIFIED (guard exists + test; fragile by construction, S7) |
| Unit tests cover migration order, failed migration, rate-only saves | VERIFIED with gaps (S1/S2 branches, commit-failure, sheet-level toggle untested) |
| Full cursor lifetimes protected by read locks | VERIFIED |
| Invalidation waits for the write lock (concurrency regression test) | VERIFIED for `invalidate()`; **CONTRADICTED as a swap guarantee** (K1) |
| Prior dossier/etymology jobs cancelled, cancellation checked before publishing state | VERIFIED for load paths (gaps K5, K6) |
| Shared Room transactional pin method for UI/tools | VERIFIED; duplicate-seed guarantee UNTESTABLE-FROM-REPO |
| Removed 2,936,589 bytes of BGM | VERIFIED |
| Six SFX remain; voice wake/done wired | VERIFIED with qualifications (done is conditional) |
| SoundPool queues first play until load completion | VERIFIED (failure modes V2, V3) |
| Transactional lyric replacement | VERIFIED |
| Dictionary syllable counts for persisted lines + UI totals | VERIFIED (staleness caveat, G8) |
| Unknown words explicitly estimated | VERIFIED for UI badge; PARTIAL for persisted rows (G8) |
| Lookup normalization uses `Locale.ROOT` + Turkish regression test | VERIFIED (one bare `uppercase()` remains, G9) |
| 68-word seed incl. three-syllable `vigilant` | VERIFIED |
| SHA-256 receipts verify cached corpora before reuse | VERIFIED (cache-integrity only; source authenticity UNTESTABLE — no vendor hash checked) |
| `--verify-only` tolerates missing archive; probe failures fail | VERIFIED (DB-missing case still crashes — E4) |
| QLoRA filename drift fixed | VERIFIED |
| Slim docstring (E6) corrected; slim profile matches release notes | VERIFIED (code path; published asset now independently VERIFIED, §2) |
| 21 ETL tests pass | VERIFIED (21 passed in 0.16 s, run locally) |
| 37 Android JVM tests pass, 1 gated | VERIFIED by count (38 `@Test` = 37 runnable + 1 env-gated); hosted run passed (parent) |
| Full-DB counts (933,629 words etc.) | UNTESTABLE-FROM-REPO (consistent internally, DB + build log absent) |
| 20,000-conversation / 26,073-call QLoRA dataset | UNTESTABLE-FROM-REPO + default-run contradiction (E3/R1) |
| `pie_roots=0` honestly admitted | VERIFIED as admission; **CONTRADICTED** as a fixable gap — structurally 0 by construction (E2) |
| Reverse-dictionary search works | **CONTRADICTED** as a relevance feature — unranked query returns `onding` for "smell of rain" (E1) |
| "Zero hardcoded strings" (v2) | **CONTRADICTED — still false** (65 literals, 0 `stringResource`; localization explicitly out of remediation scope) |
| Dead code fully cleaned (v2 A16) | PARTIAL — `bloomedCousins` fixed; `observeMaps`, `searchPrefix`, `SpeakMode`, `fromFileName`, redundant proguard line, `installedModels()` still dead |
| Splash dismisses on lexicon failure (A21) | **CONTRADICTED — persists** (G3/R3) |
| Quick-spawn label coupling (A20) | **CONTRADICTED — persists** (G4/R11) |
| FastPath ASCII-only + overpromising search label (A26) | **CONTRADICTED — persists** (G5) |
| `en` → Old English crest (A29) | **CONTRADICTED — persists** (G6) |

### Remaining-limits section: mostly honest, one material omission
Disclosed: latency (withdrawn, not measured), STT offline not a guarantee, localization, dead code (blanket line + A26 named), A6 authenticity caveat. Partially disclosed: full-DB counts (`pie_roots=0` only — nowhere does the doc note the full DB is absent from the repo, R2). **Not disclosed at all: the QLoRA dataset** — neither fixed nor disclosed, the most material omission (E3/R1). Not fixed and not individually named: E7/E9/E10, E12 remnant, N5, "Verified in APK" (R8, R9, R10, R13).

## 13. Still UNTESTABLE-FROM-REPO (needs a device / a run)

- The full 933,629-word DB and its SHA-256 `9c4de555…`; the 315.6 MB gzipped figure; the HF Q4_K_M URLs returning 200 (R14).
- Corrupt-CRC / truncated gzip through the real download path; a valid SQLite file with only `db_meta` + `schema_version="9"` through `downloadFullLexicon` (would confirm B1's blast radius live); a `GGUF`-magic file of correct declared length but corrupt body through `ModelDownloadManager.download`.
- Whether the release endpoint actually sends `Content-Length` (determines whether D1 is latent or live).
- Real Keystore round-trip on device (key creation, ciphertext decrypt after process death/reboot); whether per-Apply `nativeClose` teardown is user-visible (GGUF reload latency after Apply/chip tap).
- Actually hearing each SFX cue; first-play-after-cold-start queue behavior; confirming V1 double-speak by ear; SFX toggle surviving a restart (V6); TTS continuing after backgrounding (V5); focus-loss behavior (V4).
- Concurrent-pin stress test (N threads, fresh map, assert exactly one seed node, ~100×) to decide the duplicate-seed claim.
- Writer starvation / Main-thread ANR: sustained reader load while triggering a lexicon download from Settings (K2).
- Syllable counts against the full 933k-word DB (seed has zero `NULL` syllable counts; full-DB nulls would silently flip words to the estimator); Turkish-locale behavior on a real tr-TR device; `GGUF_*` mapping surfacing correctly with a missing/corrupt model.
- No unit test covers any SoundscapeManager/SoundPool behavior; no test covers either download manager's install path (D4).
- `assembleDebug` success, Moto G install, deep-link display, on-device key migration, "retained full on-device lexicon" — no in-repo artifact; the remediation doc is honest that the recovery guard was tested locally after the device disconnected, not reinstalled on-device.

## 14. Suggested fixes, in priority order

1. **B1:** assert `schema_version == "2"`, assert expected tables exist, assert `word_count` matches `SELECT COUNT(*) FROM words` before swap; keep the previous DB as a rollback copy until the new one serves one successful query. Add an install-path test with a valid-but-wrong DB.
2. **D1/D2/D4:** use the tier size as the expected length when `Content-Length` is absent (the value is already computed for progress); parse the GGUF header (version, counts) instead of 4 magic bytes; add install-path tests for both managers (truncated gzip, corrupt CRC, unknown length, failure-leaves-old-DB-intact).
3. **D3:** pin the release SHA-256 in the app and verify the downloaded file against it before swap; same for GGUF against the catalog's published hashes if any exist.
4. **S1/S2:** verify the ciphertext reads back *before* removing the legacy plaintext; skip migration when a ciphertext already exists; make `save()` atomic across the two prefs files (or document the split-commit window).
5. **K1/K2:** perform the swap under the repository write lock (or have the download manager call `invalidate()` itself under the lock); move `invalidate()` off Main (`withContext(Dispatchers.IO)`).
6. **V1:** speak in exactly one place — remove the `speakNormal` calls from `FastPathRouter` (the ViewModel owns speech) or return an empty `spokenReply` for fast-path turns.
7. **E1:** add `ORDER BY rank` to the FTS queries in `LexiconRepository.kt:93` and `etl/test_queries.py:74`, then re-capture the benchmark — "smell of rain" should return `petrichor`, not `onding`.
8. **E2:** either wire a real PIE source (separate Kaikki dump or `Reconstruction:Proto-Indo-European/*` template parsing) or remove the `pie_roots` atlas from the feature list; at minimum document *why* it's 0.
9. **E3/R1:** set `--samples` default to 20000 in `generate_lora_dataset.py` (or document the flag), seed the shuffle, commit the validator's output log, and add the dataset absence to Remaining Limits.
10. **R4/R5:** delete `<15 ms` from both legacy docs (or add a "superseded latency claim" note); soften remediation `:35` to "in current docs"; move the 315.6 MB figure out of the "Verified" table or attach its evidence.
11. **G3/R3:** gate the splash `onDone()` on lexicon readiness and surface the failure instead of dismissing into a broken app.
12. **K9/V5/V4:** add job cancellation to the voice path; stop TTS in `MainActivity.onPause()`; observe audio-focus loss.
13. **Tests:** add coverage for `apply_mobile_slim` on a synthetic DB; assert `syllable_count == dots+1` for every seed word; cover the S1/S2 migration branches and the download install paths.
14. **Cosmetic backlog:** serial occurrences (R6, irreversible — stop adding new ones), dead code (G2/R7), `HOLO` (R8), `push_lexicon.py` `rm -f` (R9), `train_qlora.py:15` docstring (R10), label-keyed quick-spawn (G4/R11), "Offline STT" label (R12), "Verified in APK" wording (R13), stale "full lexicon" KDoc (R15), "cold/warm" mislabel (R16), deep-link double handling (R17/K7), `onTerminate()` (R18), unindexed legacy docs (N5), `fire` syllable mismatch (E5), silent `wordfreq` fallback (E6), verify-only crash on missing DB (E4), SFX toggle persistence (V6), `deleteNode` transaction (K8), bloom stale publication (K6), bare `uppercase()` (G9), JNI regex whole-string match (G10), S3/S4/S5/S6/S7/S8/S9/S10 Settings hardening.
