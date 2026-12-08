// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

// PB-m6: the local health ring. The watchdog thread loop itself is thin
// and timing-sensitive, so it is not driven here — the stall predicate
// and the persistence are. The crash-handler test restores the previous
// handler in tearDown so no test handler leaks into other tests.
@RunWith(RobolectricTestRunner::class)
class AppHealthRingTest {

    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var ring: AppHealthRing
    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    private var clockMs = 1_000_000L

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        prefs = context.getSharedPreferences("test_app_health", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        ring = AppHealthRing(prefs, clockMs = { clockMs })
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
    }

    @Test fun `snapshot starts at zero`() {
        val snapshot = ring.snapshot()
        assertEquals(0, snapshot.crashCount)
        assertEquals(0, snapshot.anrStallCount)
        assertEquals(0, snapshot.startupCount)
        assertEquals(0L, snapshot.lastCrashAtMs)
        assertEquals(0L, snapshot.maxStartupMs)
    }

    @Test fun `recordCrash increments count and stamps the clock`() {
        ring.recordCrash()
        clockMs += 5_000L
        ring.recordCrash()
        val snapshot = ring.snapshot()
        assertEquals(2, snapshot.crashCount)
        assertEquals(1_005_000L, snapshot.lastCrashAtMs)
    }

    @Test fun `recordAnrStall increments count and stamps the clock`() {
        ring.recordAnrStall(6_200L)
        assertEquals(1, ring.snapshot().anrStallCount)
        assertEquals(1_000_000L, ring.snapshot().lastAnrAtMs)
    }

    @Test fun `recordStartup counts launches and keeps the max`() {
        ring.recordStartup(80L)
        ring.recordStartup(140L)
        ring.recordStartup(60L)
        val snapshot = ring.snapshot()
        assertEquals(3, snapshot.startupCount)
        assertEquals(60L, snapshot.lastStartupMs)
        assertEquals(140L, snapshot.maxStartupMs)
    }

    @Test fun `stall predicate trips at the threshold, not before`() {
        assertFalse(ring.isStalled(lastResponseMs = 0L, nowMs = 4_999L))
        assertTrue(ring.isStalled(lastResponseMs = 0L, nowMs = 5_000L))
        assertTrue(ring.isStalled(lastResponseMs = 0L, nowMs = 9_999L))
    }

    @Test fun `installed crash handler records and chains to the previous handler`() {
        var chained = false
        previousHandler = Thread.UncaughtExceptionHandler { _, _ -> chained = true }
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        ring.installCrashHandler()
        Thread.getDefaultUncaughtExceptionHandler()!!
            .uncaughtException(Thread.currentThread(), RuntimeException("boom"))
        assertEquals(1, ring.snapshot().crashCount)
        assertTrue(chained)
    }

    @Test fun `watchdog is skipped under Robolectric`() {
        assertTrue(ring.isTestEnvironment())
        assertEquals(null, ring.startAnrWatchdogIfAllowed())
    }
}
