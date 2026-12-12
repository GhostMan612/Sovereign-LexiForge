// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class StartupTimingTest {
    @Test fun `fully drawn exactly when the splash is gone`() {
        assertTrue(StartupTiming.isFullyDrawn(showSplash = false))
        assertFalse(StartupTiming.isFullyDrawn(showSplash = true))
    }

    @Test fun `elapsed is the uptime difference`() {
        assertEquals(420L, StartupTiming.elapsedMs(1000L, 1420L))
        assertEquals(0L, StartupTiming.elapsedMs(1000L, 1000L))
    }

    @Test fun `elapsed never goes negative`() {
        assertEquals(0L, StartupTiming.elapsedMs(2000L, 1000L))
    }
}
