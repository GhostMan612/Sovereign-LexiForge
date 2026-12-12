// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import android.os.PerformanceHintManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class InferenceHintSessionTest {
    @Test fun `begin creates a session for the calling thread and close closes it`() {
        val manager = mockk<PerformanceHintManager>()
        val session = mockk<PerformanceHintManager.Session>(relaxed = true)
        every { manager.createHintSession(any(), any()) } returns session
        val hints = InferenceHintSession(
            manager,
            apiLevel = 31,
            threadIdProvider = { 1234 },
        )
        assertSame(session, hints.begin())
        verify { manager.createHintSession(match { it.contentEquals(intArrayOf(1234)) }, 50_000_000L) }
        hints.reportActualWorkDuration(42_000_000L)
        verify { session.reportActualWorkDuration(42_000_000L) }
        hints.updateTargetWorkDuration(40_000_000L)
        verify { session.updateTargetWorkDuration(40_000_000L) }
        hints.close()
        verify { session.close() }
    }

    @Test fun `begin returns null and report close are no-ops when the manager is null`() {
        val hints = InferenceHintSession(null, apiLevel = 31, threadIdProvider = { 1234 })
        assertNull(hints.begin())
        hints.reportActualWorkDuration(1L) // no-op, no crash
        hints.updateTargetWorkDuration(1L) // no-op, no crash
        hints.close() // no-op, no crash
    }

    @Test fun `begin returns null below API 31 without touching the manager`() {
        val manager = mockk<PerformanceHintManager>()
        val hints = InferenceHintSession(manager, apiLevel = 30, threadIdProvider = { 1234 })
        assertNull(hints.begin())
        verify(exactly = 0) { manager.createHintSession(any(), any()) }
    }

    @Test fun `creation failure returns null and is logged, not thrown`() {
        val manager = mockk<PerformanceHintManager>()
        every { manager.createHintSession(any(), any()) } throws IllegalStateException("no session")
        val logs = mutableListOf<String>()
        val hints = InferenceHintSession(
            manager,
            apiLevel = 31,
            threadIdProvider = { 7 },
            onLog = { logs += it },
        )
        assertNull(hints.begin())
        assertEquals(1, logs.size)
        assertTrue(logs[0].contains("ADPF hint session creation failed"))
    }
}
