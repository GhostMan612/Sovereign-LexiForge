// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util
import org.junit.runner.RunWith

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PF-1: PerfTrace must degrade to a plain block() call on the JVM.
 * android.os.Trace is a stub under unit tests and throws
 * RuntimeException ("Stub!") if called. Regression test for the 25
 * failures on PR #37's first CI run, all through ensureOpen()/dossier
 * paths that went through Trace.beginSection on the JVM.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class PerfTraceTest {

    @Test fun `tracing is unavailable on the JVM`() {
        assertFalse(PerfTrace.tracingAvailable)
    }

    @Test fun `section returns block value on JVM`() {
        assertEquals(42, PerfTrace.section("test.section") { 42 })
    }

    @Test fun `section runs block even when tracing is unavailable`() {
        var ran = false
        PerfTrace.section("test.section") { ran = true }
        assertTrue(ran)
    }

    @Test fun `sectionSuspend returns block value on JVM`() = runTest {
        assertEquals("ok", PerfTrace.sectionSuspend("test.suspend") { "ok" })
    }

    @Test fun `section rethrows block exceptions`() {
        try {
            PerfTrace.section("test.section") { throw IllegalStateException("boom") }
            throw AssertionError("expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
    }
}
