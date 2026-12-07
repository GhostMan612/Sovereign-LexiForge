# Baseline Profile + Macrobenchmark cold-start runbook (PF-5)

Plan: PF-5 (perf audit §plan table, finding PF-M3). Code merged as the
`:macrobenchmark` module + the `:app` `benchmark` build type; this doc is
the device side, which cannot run on this VM or in CI.

## What exists now

- `:macrobenchmark` (`android/macrobenchmark/`, `com.android.test` module):
  - `BaselineProfileGenerator` — collects the startup profile
    (`startActivityAndWait()` only; the cold-start CUJ).
  - `StartupBenchmark` — cold-start TTID, twice per run: without a profile
    (`CompilationMode.DEFAULT`) and with one
    (`CompilationMode.BaselineProfile`). Before `baseline-prof.txt`
    exists the second test runs without a profile — that first pair IS the
    baseline.
- `:app` `benchmark` build type: a copy of `release` (minified,
  non-debuggable, shrink on), signed with the debug key so it installs.
  The macrobenchmark module targets this variant. The `release` build
  type itself keeps no signing config — the P2/GD-P2 signing route is
  still Glenn's call.
- `:app` has the `androidx.baselineprofile` plugin + a
  `baselineProfile(project(":macrobenchmark"))` dependency, and
  `ProfilerInstaller` 1.3.1 (Macrobenchmark docs: target app needs 1.3+).
  `<profileable android:shell="true"/>` was already on main (PF-1).

## Generate the profile (device: Moto G, API 36)

Profile generation needs a rooted device or a connected device on API 33+;
the Moto G (API 36) qualifies without root. From `android/` with the
device connected:

```sh
./gradlew :app:generateBaselineProfile
```

At the end of the task the profile is copied to
`app/src/main/baseline-prof.txt`. **Commit it** (it is a build input from
then on — AGP applies it to release builds automatically). Never
hand-write or fabricate one: a profile that was not generated from the
journey is worse than none, it silently mis-compiles hot code.

Then re-run the benchmark to see the improvement:

```sh
./gradlew :macrobenchmark:connectedBenchmarkAndroidTest
```

Results land in
`macrobenchmark/build/outputs/connected_android_test_additional_output/`
as `*-benchmarkData.json`. Record the run in
`docs/qa/runs/<date>_<sha>.json` (QA D15: one JSON per run,
`pass|fail|flaky|quarantined`) with the two `timeToInitialDisplayMs`
medians (none vs baseline-profile). No threshold is set yet — measure
first, then ratchet per PR (PF-7 ratchet rule, TQ-P9); do NOT impose a
global gate on the first measurement.

## P2 status (why this is not yet fully closed)

PF-5 is sequenced after Kotlin P2 (a minified release must exist before
profiling it). What P2 still owes: the CI release job + the signing
route (GD-P2). What this PR already supplies instead: the `benchmark`
build type IS a minified release-shaped variant, built locally, so the
first profile can be generated on the laptop now. The CI release job
remains open — when it lands, re-generate the profile from a CI-built
release and compare.

## CI limitation (stated, not hidden)

CI's android job runs only `./gradlew :app:testDebugUnitTest`. That job
evaluates every module's build script at configuration time, so a syntax
or reference break in `:macrobenchmark/build.gradle.kts`,
`settings.gradle.kts`, or the version catalog fails CI — but it does NOT
compile `:macrobenchmark`'s Kotlin sources and it cannot run the
generator or the benchmark (no device on the runner). Same limitation as
PF-7's `:microbenchmark`. Laptop check before relying on this module:

```sh
./gradlew :macrobenchmark:assembleBenchmark
./gradlew :macrobenchmark:connectedBenchmarkAndroidTest   # device needed
```

## Notes

- Time to full display (TTFD) is NOT measured: `reportFullyDrawn` is not
  wired yet (PF-6, unbuilt), so `timeToFullDisplayMs` would equal TTID.
  PF-6 adds the TTFD leg; the benchmark then gains a full-display assert.
- Extend the generator's `profileBlock` with further CUJs (dossier open,
  lexicon query) only when those journeys are profiled deliberately.
  Do not pad the startup profile with journeys nobody measured.
- `baselineProfile.automaticGenerationDuringBuild` is deliberately NOT
  enabled: it would make every release build require a device.
