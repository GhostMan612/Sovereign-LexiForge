// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class ThermalGuardTest {
    @Test fun `bandFor maps the audit ladder`() {
        assertEquals(ThermalGuard.Band.UNKNOWN, ThermalGuard.bandFor(Float.NaN))
        assertEquals(ThermalGuard.Band.NONE, ThermalGuard.bandFor(0.0f))
        assertEquals(ThermalGuard.Band.NONE, ThermalGuard.bandFor(0.69f))
        assertEquals(ThermalGuard.Band.MODERATE, ThermalGuard.bandFor(0.70f))
        assertEquals(ThermalGuard.Band.MODERATE, ThermalGuard.bandFor(0.84f))
        assertEquals(ThermalGuard.Band.SEVERE, ThermalGuard.bandFor(0.85f))
        assertEquals(ThermalGuard.Band.SEVERE, ThermalGuard.bandFor(1.0f))
        assertEquals(ThermalGuard.Band.CRITICAL, ThermalGuard.bandFor(1.01f))
    }

    @Test fun `poll samples immediately then every ten seconds and logs NaN as unavailable`() = runTest {
        val readings = mutableListOf(0.2f, Float.NaN, 0.9f)
        val logs = mutableListOf<String>()
        val guard = ThermalGuard(
            powerManager = null,
            scope = backgroundScope,
            readHeadroom = { readings.removeAt(0) },
            onLog = { logs += it },
        )
        guard.start()
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()
        guard.stop()
        assertEquals(
            listOf(
                "thermal headroom=0.2 band=NONE",
                "thermal headroom unavailable (NaN) — device may not support getThermalHeadroom or it was polled too often",
                "thermal headroom=0.9 band=SEVERE",
            ),
            logs,
        )
    }

    @Test fun `start is idempotent and stop halts polling`() = runTest {
        var samples = 0
        val guard = ThermalGuard(
            powerManager = null,
            scope = backgroundScope,
            readHeadroom = { samples++; 0.1f },
            onLog = {},
        )
        guard.start()
        guard.start()
        runCurrent()
        advanceTimeBy(25_000)
        runCurrent()
        guard.stop()
        advanceTimeBy(30_000)
        runCurrent()
        // Immediate sample + 10 s + 20 s; nothing after stop.
        assertEquals(3, samples)
    }
}
