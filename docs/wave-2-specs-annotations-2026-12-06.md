# Wave-2 specs — M15 refresh + §7 checklist annotations (2026-12-06)

Repo-side annotation record for `reconciliation-wave-2-specs.md` (audit
workspace, not checked into this repo). Verified against `main` @
`af315c4`. Closes QA audit #5 items qa-m19, qa-m22, qa-m26 (plan S13).

M15 itself re-verified still true at this head: zero Compose UI-test
dependencies, zero `testTag` / `createComposeRule` hits, no `androidTest/`
source set (`android/app/src/` holds only `main` and `test`).

## 1. Spec 1 (M15: Compose UI tests) — corrections

### 1.1 Six-screen line references are stale

The spec's "verified in `MainActivity.kt:248-304`" no longer resolves.
Current locations (`MainActivity.kt`):

| Screen | Spec said | Now |
|---|---|---|
| `WordDossierScreen` (DOSSIER tab) | :248-304 block | `:320` |
| `EtymologyMapScreen` (ETYMOLOGY tab) | :248-304 block | `:330` |
| `MindMapStudioScreen` (MINDMAP tab) | :248-304 block | `:339` |
| `VoiceOrbOverlay` (overlay) | `:281` | `:356` (`:281` is the FAB orb `Canvas`, not the overlay) |
| `SettingsSheet` (sheet) | `:300` | `:376` |
| `SplashOverlay` (splash) | `:304` | `:384` |

### 1.2 "After PR-G lands" is stale — the splash failure state exists

Spec 1 §1.2 (Splash row) conditions Retry + Download / dismiss-to-Settings
on "after PR-G lands". PR-G's failure path has landed: `SplashOverlay`
holds the failure in `rememberSaveable` state (`failed`, `failureKind`,
`failureMessage`) and renders Retry / Download / Open Settings on failure
(`SplashOverlay.kt`, failure branch). What is still unmet is only the
splash-test **precondition**, not the UI: `SplashOverlay` takes the real
`LexiForgeApp`, so there is still no fake readiness source for a UI test
(the spec's "fake readiness source" line stands). The other half the audit
flagged is also resolved: `#28`'s `onSplashGateEvaluated` param exists —
`MainActivity.kt:128` passes it, `SplashOverlay.kt:194` declares it, and
the system-splash keep-condition releases on the verdict (Ready or
Failed) before the Ready fade.

Correction: drop "after PR-G lands" from the Splash row. The row now reads:
"Loading state shows; failure state shows Retry *and* Download /
dismiss-to-Settings; success dismisses the overlay. Use a fake readiness
source — never a real download in a UI test."

### 1.3 Root Map "auto-fit scale node" does not exist

Spec 1 §1.2 (Root Map row) says to "assert on the auto-fit scale node
existing, not on pixel positions". There is no such node: `fitScale` is a
local `val` inside the private pure function `fitToContent`
(`EtymologyMapScreen.kt:119-130`), and the live zoom is `scale`,
`remember` state (`:167`). No `rootMapAutoFit` tag exists and none is
planned in §1.3's tag list beyond the canvas itself.

Correction: a UI test asserts on the `rootMapCanvas` tag (§1.3) that the
graph renders within canvas bounds; the fit math itself is covered by a
JVM unit test on `fitToContent` (pure function — no device needed), not
by asserting a scale node exists.

### 1.4 Settings theme picker — add the planned test

#22's Settings theme picker (`SettingsSheet.kt:138`
`selectedBackground`, `onBackgroundThemeChanged` callback) has no planned
test in Spec 1 §1.2 (Settings row). The picker is two halves:

- **JVM-coverable now:** the persistence round-trip —
  `AiSettings.loadBackgroundTheme()` / `saveBackgroundTheme()`
  (`AiSettings.kt:142-147`). A unit test asserting save-then-load returns
  the picked theme, and that an unknown stored value falls back to
  `PURE_OBSIDIAN`, belongs in the Settings test file.
- **Compose-leg only:** tapping a theme chip updates the selection and
  repaints (via `onBackgroundThemeChanged` → `MainActivity.kt:177-178`).
  That half waits on the Spec 1 UI-test leg, like the rest of the sheet.

## 2. Spec 7 (device-verification checklist) — per-item status

| § | Item | Status at `af315c4` |
|---|---|---|
| 7.1 | M2/M3 pre-fix run (before PR-BC merges) | **Stale — can no longer be observed.** The fix merged as PR #10 ("Fix orb grounding guard + speak dedup (M1, M2, M3, m32, m33, m13)", merged 2026-12-04). The pre-fix observation is unobtainable on current main. What is still owed is the **post-fix** device re-run against current main (8 runs: 2 utterances × 2 repeats × 2 devices), which has no recorded result. |
| 7.2 | m42 mic RMS | **Still current.** No code change since the spec; the check is owed as written. |
| 7.3 | m44 Mind Map vertical drag | **Still current.** No code change since the spec; the check is owed as written. |
| 7.4 | m35 Sound It Out pacing + highlighting | **Still owed, expectation updated.** The spec's note ("the uniform 180 ms gap is the *current* behaviour") is stale: gaps are now syllable-scaled — `pauseAfterSyllable` (`AndroidVoiceEngines.kt`: 120 ms + 45 ms/letter, clamped [160, 420]). The device check itself is unchanged (pills light in order, in sync, gaps audible), but it now verifies the scaled pacing, not the uniform gap. |
| 7.5 | M4 concurrent generation | **Still owed, expectation changed.** PR #26 ("fix(ai): M4 cancellable, serialised LLM generation (Kotlin side)", merged 2026-12-05) wired the Kotlin-side cancel (`cancelGeneration`, SW-K2 native cancel). The spec's pre-stop-flag expectation — "the second turn waits behind the first (up to ~30 s + prefill)" — no longer describes current main. Re-run owed with the new expectation: the second turn cancels the first and completes promptly; Home mid-generation still stops TTS with no stale-turn resume. |
| 7.6 | Audio-focus behaviour | **Still owed, now a post-fix verification.** PR #23 ("Audio lifecycle minors: focus pause/resume, ducking, STT + pacing", merged 2026-12-06) landed the focus pause/resume/ducking behaviour §7.6 exercises. The three legs (duck under music, notification pause-not-kill, call stops with no auto-resume) are now verifying #23's fix on-device, not first observations. |

## 3. Stale test-count claims (qa-m22) — corrected in this PR

- Runbook `docs/05_DEVICE_QA_AND_RUNBOOK.md`: "33 tests" → **98** ETL
  tests; "154 active, 1 gated; 155 @Test" → **381 active, 1 gated; 382
  @Test across 41 files**.
- `CHANGELOG.md` test-totals line: same correction, counted at
  `af315c4` (ETL by `pytest --collect-only`; Android by grep for `@Test`
  annotations; the 1 gated test is `CloudModeLiveTest`, `assumeTrue` on
  `LEXIFORGE_LIVE_CLOUD=1`).

Counts drift as the suite grows; the next PR that changes a count should
re-count at its head rather than copying these numbers.
