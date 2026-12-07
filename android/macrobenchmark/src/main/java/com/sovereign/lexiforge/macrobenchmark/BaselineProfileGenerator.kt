// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

// PF-5: Baseline Profile generator (PF-M3). Collects the startup profile
// for the critical user journey the cold-start leg measures: launch the
// app and wait for the first frame. Run on a device (Moto G, API 36):
//   ./gradlew :app:generateBaselineProfile
// The profile is copied to app/src/main/baseline-prof.txt at the end of
// the task — commit it; never hand-write one. A profile generated here
// only covers the classes the journey actually loads, so extend the
// profileBlock with further CUJs (dossier open, lexicon query) only when
// those journeys are profiled deliberately — do not pad it.
// Note: profile generation needs a rooted device or a connected device on
// API 33+; the Moto G (API 36) qualifies without root.

package com.sovereign.lexiforge.macrobenchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.startActivityAndWait
import org.junit.Rule
import org.junit.Test

class BaselineProfileGenerator {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun startup() = baselineProfileRule.collect(
        packageName = "com.sovereign.lexiforge",
        profileBlock = {
            startActivityAndWait()
        },
    )
}
