# Device/emulator E2E leg (QA-M14)

**Date:** 8 Dec 2026 (Turn 3, C2-B12). **Base:** main `d40644af`.
**Status:** SPEC ONLY — no androidTest code, no device run. The leg cannot run
in CI: the `android-unit-tests` job has no emulator, and `:app` has no
`androidTest/` source set at all (only `:microbenchmark` does).

## What is already done (do not rebuild)

| Half | State on main `d40644af` | Evidence |
|---|---|---|
| Stable hooks | **Landed in C2-B12** | `MainActivity.kt`: `testTag("nav_dossier")`, `testTag("nav_etymology")`, `testTag("nav_mindmap")`, `testTag("voice_orb_fab")`, `testTag("settings_button")` |
| JVM unit suite | **Green in CI** | `:app:testDebugUnitTest` (unit + Robolectric legs) |
| ETL suite | **Green in CI** | `etl-tests` job, `pytest-randomly` shuffle gate (S12) |
| Macrobenchmark | **Landed** | `:macrobenchmark` module, `BaselineProfileGenerator` + `StartupBenchmark` (TQ-M10) |

## The gap

Zero `createAndroidComposeRule` / `createComposeRule` / `onNodeWithTag` /
`waitUntil` / `performClick` hits in `android/app/src`; zero espresso /
Maestro / UIAutomator deps; zero `androidTest/` files in `:app`. Nothing
exercises the composed UI end to end: tab navigation, the voice-orb open /
listen / dismiss path, the dossier search field, or the settings sheet.
The JVM suite proves the view models; it cannot prove the screens.

## The leg (device-gated — laptop / Moto G)

1. **Module + deps (laptop step, one PR):** add `androidTest/` to `:app`
   with `androidx.compose.ui:ui-test-junit4` (+ `ui-test-manifest`) and
   `androidx.test.ext:junit`; wire `testInstrumentationRunner` in
   `app/build.gradle.kts` (TQ-m7's dead runner is removed in C2-B13 — the
   leg re-adds it live, with the dir to match).
2. **First three tests (device-gated, in priority order):**
   - Tab navigation: `onNodeWithTag("nav_etymology").performClick()` shows
     the root map; `nav_dossier` returns; `nav_mindmap` opens the studio.
   - Voice orb: `voice_orb_fab` opens the overlay; the "Reconnecting…"
     state (TQ-m1) renders on error-11 retry; dismiss returns to the tab.
   - Settings: `settings_button` opens the sheet; Back dismisses it (R7).
3. **Runner:** Moto G (the fleet's device leg) or a local emulator with
   the same API level as CI's compile target; record the device + API in
   the run note. CI does not run this leg — there is no emulator in the
   `android-unit-tests` job, and adding one is a separate Glenn decision
   (wall time + runner cost).
4. **What it proves:** the composed screens honour the hooks and the
   view-model states the JVM suite already covers. A failure here that the
   JVM suite does not catch is a UI-wiring bug, not a logic bug — file it
   against the screen, not the view model.

## Out of scope / not decided here

- Whether the E2E leg ever gates CI (Glenn's call — needs an emulator in
  the workflow, which the token cannot add; see B05).
- Visual regression (TQ-M8: Paparazzi/Roborazzi goldens need laptop/device
  capture — a separate leg, not this one).
- The soak/load leg (TQ-M11: the GGUF release half landed as R2; the soak
  itself is still device-gated).

## Sources

- W4 QA-M14 / TQ-M9 rows (C2 bulk backlog); live re-check 8 Dec 2026:
  `createComposeRule` / `testTag` hits repo-wide are docs-only.
- `docs/decisions/jvm-test-shuffle-spec-2026-12-08.md` §2 (no emulator in CI).
