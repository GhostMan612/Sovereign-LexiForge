// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util
import org.junit.runner.RunWith

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class MemoryPressureLogTest {
    @Test fun `describeLevel names every trim level`() {
        assertEquals("TRIM_MEMORY_COMPLETE", MemoryPressureLog.describeLevel(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertEquals("TRIM_MEMORY_MODERATE", MemoryPressureLog.describeLevel(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertEquals("TRIM_MEMORY_BACKGROUND", MemoryPressureLog.describeLevel(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertEquals("TRIM_MEMORY_UI_HIDDEN", MemoryPressureLog.describeLevel(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertEquals("TRIM_MEMORY_RUNNING_CRITICAL", MemoryPressureLog.describeLevel(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertEquals("TRIM_MEMORY_RUNNING_LOW", MemoryPressureLog.describeLevel(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertEquals("TRIM_MEMORY_RUNNING_MODERATE", MemoryPressureLog.describeLevel(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertEquals("UNKNOWN(12345)", MemoryPressureLog.describeLevel(12345))
    }

    @Test fun `formatSnapshot renders MB figures and the low-memory flag`() {
        assertEquals(
            "avail=2048MB lowMemory=false nativeHeap=512MB",
            MemoryPressureLog.formatSnapshot(2048L * 1024 * 1024, false, 512L * 1024 * 1024),
        )
        assertEquals(
            "avail=128MB lowMemory=true nativeHeap=0MB",
            MemoryPressureLog.formatSnapshot(128L * 1024 * 1024, true, 0L),
        )
    }

    @Test fun `snapshot reads the ActivityManager and formats it`() {
        val manager = mockk<ActivityManager>()
        every { manager.getMemoryInfo(any()) } answers {
            val info = firstArg<ActivityManager.MemoryInfo>()
            info.availMem = 1024L * 1024 * 1024
            info.lowMemory = false
        }
        assertEquals(
            "avail=1024MB lowMemory=false nativeHeap=64MB",
            MemoryPressureLog.snapshot(manager, nativeHeapBytes = 64L * 1024 * 1024),
        )
    }

    @Test fun `snapshot without an ActivityManager says so`() {
        assertEquals("no ActivityManager", MemoryPressureLog.snapshot(null, nativeHeapBytes = 0L))
    }

    @Test fun `snapshot survives a throwing ActivityManager`() {
        val manager = mockk<ActivityManager>()
        every { manager.getMemoryInfo(any()) } throws RuntimeException("binder dead")
        assertTrue(MemoryPressureLog.snapshot(manager, nativeHeapBytes = 0L).startsWith("unavailable:"))
    }
}
