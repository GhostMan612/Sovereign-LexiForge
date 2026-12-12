// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai.download
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** P4 (REA auto-copy): pure-JVM tests for the retry/stall/416/Content-Range decisions. */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class DownloadRetryPolicyTest {

    @Test
    fun `transient codes are 408, 429 and 5xx`() {
        assertTrue(DownloadRetryPolicy.isTransient(408))
        assertTrue(DownloadRetryPolicy.isTransient(429))
        assertTrue(DownloadRetryPolicy.isTransient(500))
        assertTrue(DownloadRetryPolicy.isTransient(502))
        assertTrue(DownloadRetryPolicy.isTransient(503))
        assertTrue(DownloadRetryPolicy.isTransient(599))
        assertFalse(DownloadRetryPolicy.isTransient(400))
        assertFalse(DownloadRetryPolicy.isTransient(404))
        assertFalse(DownloadRetryPolicy.isTransient(200))
    }

    @Test
    fun `fatal client errors are 4xx except the transient ones`() {
        assertTrue(DownloadRetryPolicy.isFatalClientError(400))
        assertTrue(DownloadRetryPolicy.isFatalClientError(404))
        assertTrue(DownloadRetryPolicy.isFatalClientError(416))
        assertFalse(DownloadRetryPolicy.isFatalClientError(408))
        assertFalse(DownloadRetryPolicy.isFatalClientError(429))
        assertFalse(DownloadRetryPolicy.isFatalClientError(500))
        assertFalse(DownloadRetryPolicy.isFatalClientError(200))
    }

    @Test
    fun `backoff doubles from 2s and caps at 30s`() {
        assertEquals(2_000L, DownloadRetryPolicy.backoffMs(0))
        assertEquals(4_000L, DownloadRetryPolicy.backoffMs(1))
        assertEquals(8_000L, DownloadRetryPolicy.backoffMs(2))
        assertEquals(16_000L, DownloadRetryPolicy.backoffMs(3))
        assertEquals(30_000L, DownloadRetryPolicy.backoffMs(4))
        assertEquals(30_000L, DownloadRetryPolicy.backoffMs(10))
        assertEquals(30_000L, DownloadRetryPolicy.backoffMs(100))
    }

    @Test
    fun `stall give-up fires only after 120s with no bytes`() {
        assertFalse(DownloadRetryPolicy.shouldGiveUp(0L, 119_999L))
        assertTrue(DownloadRetryPolicy.shouldGiveUp(0L, 120_000L))
        assertTrue(DownloadRetryPolicy.shouldGiveUp(1_000L, 121_000L))
        assertFalse(DownloadRetryPolicy.shouldGiveUp(1_000L, 120_999L))
    }

    @Test
    fun `416 completes when the offset already equals the total`() {
        assertEquals(
            DownloadRetryPolicy.RangeUnsatisfiable.Complete,
            DownloadRetryPolicy.decide416(offset = 100L, totalBytes = 100L, headerTotal = 100L),
        )
        // The header total agrees even when the row has no pin yet.
        assertEquals(
            DownloadRetryPolicy.RangeUnsatisfiable.Complete,
            DownloadRetryPolicy.decide416(offset = 100L, totalBytes = 0L, headerTotal = 100L),
        )
    }

    @Test
    fun `416 restarts from zero when the offset is short of the total`() {
        assertEquals(
            DownloadRetryPolicy.RangeUnsatisfiable.RestartFromZero,
            DownloadRetryPolicy.decide416(offset = 50L, totalBytes = 100L, headerTotal = 100L),
        )
        assertEquals(
            DownloadRetryPolicy.RangeUnsatisfiable.RestartFromZero,
            DownloadRetryPolicy.decide416(offset = 50L, totalBytes = 100L, headerTotal = null),
        )
    }

    @Test
    fun `weak ETags are discarded, strong ones kept`() {
        assertEquals("\"abc\"", DownloadRetryPolicy.strongEtag("\"abc\""))
        assertNull(DownloadRetryPolicy.strongEtag("W/\"abc\""))
        assertNull(DownloadRetryPolicy.strongEtag(null))
    }

    @Test
    fun `Content-Range validation accepts a matching range and rejects the rest`() {
        // Happy path: start and total both match the resume.
        DownloadRetryPolicy.validateContentRange("bytes 50-99/100", resumeFrom = 50L, totalBytes = 100L)
        // Start mismatch fails fast (LexiForge deviation from PocketPal).
        assertThrows(IllegalArgumentException::class.java) {
            DownloadRetryPolicy.validateContentRange("bytes 0-99/100", resumeFrom = 50L, totalBytes = 100L)
        }
        // Total mismatch fails fast too.
        assertThrows(IllegalArgumentException::class.java) {
            DownloadRetryPolicy.validateContentRange("bytes 50-99/200", resumeFrom = 50L, totalBytes = 100L)
        }
        // Unparseable fails fast.
        assertThrows(IllegalArgumentException::class.java) {
            DownloadRetryPolicy.validateContentRange("garbage", resumeFrom = 50L, totalBytes = 100L)
        }
        // Absent header is lenient (Content-Length + SHA-256 still protect).
        DownloadRetryPolicy.validateContentRange(null, resumeFrom = 50L, totalBytes = 100L)
    }

    @Test
    fun `unsatisfied-range total parses the 416 header`() {
        assertEquals(100L, DownloadRetryPolicy.unsatisfiedRangeTotal("bytes */100"))
        assertNull(DownloadRetryPolicy.unsatisfiedRangeTotal("bytes 0-99/100"))
        assertNull(DownloadRetryPolicy.unsatisfiedRangeTotal(null))
    }

    @Test
    fun `max stalled runs is 5`() {
        assertEquals(5, DownloadRetryPolicy.MAX_STALLED_RUNS)
    }
}
