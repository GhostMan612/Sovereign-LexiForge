# R2 decision: GGUF release on background (X-M2) — spec for Glenn's call

Status: **decision needed — not built.** The code in this PR builds everything
in R2 except this one tradeoff; the `onStop` release below is specced here,
never settled in a PR body.

## What is already built (R2, this PR)

- Debug-only StrictMode (thread + VM policy, `penaltyLog`) in
  `LexiForgeApp.onCreate`, with the known startup I/O allowlisted for the
  `onCreate` slice only until P9/R9 moves it off Main.
- `debugImplementation leakcanary-android:2.14`.
- `LexiForgeApp.onTrimMemory`: at `TRIM_MEMORY_UI_HIDDEN`+ the cached
  lexicon handle + `cachedDailyPick` are dropped via
  `LexiconRepository.invalidate()` (re-opens lazily on next query); at
  severe pressure only (`TRIM_MEMORY_BACKGROUND`+ or
  `TRIM_MEMORY_RUNNING_CRITICAL`) the native GGUF engine is freed via the
  provider swapper's async close. The next turn reloads the model lazily —
  `jni.cpp` `ensure_engine()` reloads when `g_engine.model` is null — so
  the only cost is a slower next turn, and only when the system was already
  under severe pressure.

## The decision: release the GGUF engine in `MainActivity.onStop()`?

Today `MainActivity.onPause()` stops the metronome/STT/TTS but does **not**
release the model, and there is no `onStop` override at all. Background the
app mid-session on a 4 GB Moto G and the 491 MB–2.1 GB model stays resident
until the LMK kills the process — which, with no `SavedStateHandle` (P4),
also loses the session.

### Option A — Release in `onStop` (recommended)

Add `MainActivity.onStop()` → `app` closes the active provider (async, via
the existing `ProviderSwapper.closeActive()`); the next turn reloads lazily
through the existing load path.

- Pros: the backgrounded app stops holding 0.5–2 GB; the LMK is far less
  likely to kill it (and the session with it); matches Pack 8 §8.2/§8.4
  ("release GGUF buffers in `onStop` / `onTrimMemory`").
- Cons: every return to the app pays a full model reload on the next turn
  (seconds for LITE, longer for PRO); a user who backgrounds mid-turn and
  returns immediately feels it.
- Cost if wrong: one reload per return; no data loss either way.

### Option B — Foreground-only retention (deliberate)

Record that the model is intentionally retained while the process lives,
and rely on the `onTrimMemory` severe-pressure release (built above) plus
the LMK as the backstop.

- Pros: zero reload cost; next turn after a quick backgrounding is instant.
- Cons: the LMK-kill risk in X-M2 stays exactly as audited; on a 4 GB Moto
  G a backgrounded LexiForge is a prime kill candidate, and the kill loses
  the session (no `SavedStateHandle` until P4).

### Option C — Release on a delay (compromise)

`onStop` starts a timer (e.g. 5 minutes); release only if the app is still
backgrounded when it fires. Needs a small `Handler`/coroutine timer in the
app scope and a cancel on `onStart`.

- Pros: quick background-and-return stays instant; long backgrounding still
  frees the memory.
- Cons: more moving parts (timer lifecycle, process-death edge cases); the
  timer itself is a new thing to test.

## Recommendation

**Option A.** The reload cost is real but bounded (one load per return, and
the LITE tier on a 4 GB device is the common case), while the LMK-kill cost
is a lost session with no recovery until P4. The `onTrimMemory` release
already built covers the case where the system is actively dying; `onStop`
covers the case where the user simply left and the system gets around to
killing the process later — which is the common kill, and the one
`onTrimMemory` cannot see coming.

## Verification owed (Glenn-side, device)

`dumpsys meminfo com.sovereign.lexiforge` before/after backgrounding, with
the LITE model loaded and one onboard turn completed — the R5 measurement
leg. Until that capture exists, the RSS benefit is code-shape evidence only,
not a measured number. Do not invent the number.
