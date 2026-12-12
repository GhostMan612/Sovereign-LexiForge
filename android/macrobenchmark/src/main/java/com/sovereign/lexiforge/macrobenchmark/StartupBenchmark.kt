// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

// PF-5: Macrobenchmark cold-start leg (PF-M3). Measures time to initial
// display (TTID) on a COLD start, twice: once with no compilation
// (CompilationMode.DEFAULT) and once with the Baseline Profile applied
// (CompilationMode.Partial + BaselineProfileMode.UseIfAvailable; the
// benchmark-1.5 name for the pre-1.5 CompilationMode.BaselineProfile()).
// Before app/src/main/baseline-prof.txt
// exists the second test runs without a profile — that first pair IS the
// baseline; after the generator has produced the profile, the same pair
// shows the improvement. Run on a device (Moto G, API 36):
//   ./gradlew :macrobenchmark:connectedBenchmarkAndroidTest
// Results land in macrobenchmark/build/outputs/connected_android_test_
// additional_output/ as *-benchmarkData.json; record the run in
// docs/qa/runs/<date>_<sha>.json (QA D15 shape) and the runbook.
// Time to full display (TTFD) is NOT measured here: reportFullyDrawn is
// not wired yet (PF-6, unbuilt), so timeToFullDisplayMs would equal TTID.
// NOT run by CI — no device on the runner.

package com.sovereign.lexiforge.macrobenchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@LargeTest
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun startupCompilationNone() = benchmarkRule.measureRepeated(
        packageName = "com.sovereign.lexiforge",
        metrics = listOf(StartupTimingMetric()),
        compilationMode = CompilationMode.DEFAULT,
        startupMode = StartupMode.COLD,
        iterations = 5,
    ) {
        startActivityAndWait()
    }

    @Test
    fun startupCompilationBaselineProfiles() = benchmarkRule.measureRepeated(
        packageName = "com.sovereign.lexiforge",
        metrics = listOf(StartupTimingMetric()),
        compilationMode = CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.UseIfAvailable),
        startupMode = StartupMode.COLD,
        iterations = 5,
    ) {
        startActivityAndWait()
    }
}
