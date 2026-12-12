// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai.download
import org.junit.runner.RunWith

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/**
 * Q5 (REA auto-copy): JVM tests for the stuck-download watchdog
 * (QuickDic's `checkStuckDownload`, adapted — see StuckDownloadWatchdog).
 * Pure decision matrix first, then the controller sweep that applies it.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class StuckDownloadWatchdogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dao = FakeDownloadRecordDao()
    private val runs = DownloadRuns()
    private val content = ByteArray(256) { (it * 7 % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(content)
        .joinToString("") { "%02x".format(it) }
    private val idCounter = AtomicInteger(0)

    private fun row(
        id: String,
        destination: File,
        status: DownloadStatus,
        kind: String = DownloadRecord.KIND_MODEL,
        createdAt: Long = 0L,
    ) = DownloadRecord(
        id = id,
        url = "https://example.com/file.bin",
        destination = destination.absolutePath,
        kind = kind,
        label = "TEST",
        ownerKey = "LITE",
        totalBytes = content.size.toLong(),
        downloadedBytes = 0,
        status = status,
        priority = 0,
        networkType = DownloadNetworkType.ANY,
        createdAt = createdAt,
        expectedSha256 = sha,
    )

    private fun TestScope.controller(server: FakeRangeServer): DownloadController {
        val client = OkHttpClient.Builder().addInterceptor(server).build()
        val scheduler = InlineRunnerScheduler(
            scope = backgroundScope,
            runs = runs,
            engineFactory = {
                ResumableDownloadEngine(
                    dao = dao,
                    runs = runs,
                    client = client,
                    now = { testScheduler.currentTime },
                )
            },
        )
        return DownloadController(
            dao = dao,
            runs = runs,
            scheduler = scheduler,
            clock = { testScheduler.currentTime },
            newId = { "id-${idCounter.incrementAndGet()}" },
            io = Dispatchers.Unconfined,
        )
    }

    // --- Pure decision matrix ---

    @Test
    fun `QUEUED with a runner is never stuck however old`() {
        val row = row("r1", tempFolder.newFile("a.bin"), DownloadStatus.QUEUED, createdAt = 0L)
        assertEquals(
            StuckDownloadWatchdog.Action.Ok,
            StuckDownloadWatchdog.check(row, nowMs = 10 * StuckDownloadWatchdog.GIVE_UP_MS, hasRunner = true),
        )
    }

    @Test
    fun `young QUEUED row without a runner is left alone`() {
        val row = row("r1", tempFolder.newFile("a.bin"), DownloadStatus.QUEUED, createdAt = 1_000L)
        assertEquals(
            StuckDownloadWatchdog.Action.Ok,
            StuckDownloadWatchdog.check(row, nowMs = 1_000L + StuckDownloadWatchdog.GRACE_MS - 1, hasRunner = false),
        )
    }

    @Test
    fun `QUEUED past the grace without a runner is rescheduled`() {
        val row = row("r1", tempFolder.newFile("a.bin"), DownloadStatus.QUEUED, createdAt = 1_000L)
        assertEquals(
            StuckDownloadWatchdog.Action.Reschedule,
            StuckDownloadWatchdog.check(row, nowMs = 1_000L + StuckDownloadWatchdog.GRACE_MS, hasRunner = false),
        )
    }

    @Test
    fun `QUEUED past the give-up without a runner fails`() {
        val row = row("r1", tempFolder.newFile("a.bin"), DownloadStatus.QUEUED, createdAt = 1_000L)
        assertEquals(
            StuckDownloadWatchdog.Action.Fail,
            StuckDownloadWatchdog.check(row, nowMs = 1_000L + StuckDownloadWatchdog.GIVE_UP_MS, hasRunner = false),
        )
    }

    @Test
    fun `non-QUEUED rows are never stuck`() {
        val dest = tempFolder.newFile("a.bin")
        for (status in listOf(
            DownloadStatus.RUNNING,
            DownloadStatus.PAUSED,
            DownloadStatus.FAILED,
            DownloadStatus.COMPLETED,
            DownloadStatus.CANCELLED,
        )) {
            val row = row("r-$status", dest, status, createdAt = 0L)
            assertEquals(
                "status $status must be Ok",
                StuckDownloadWatchdog.Action.Ok,
                StuckDownloadWatchdog.check(row, nowMs = 10 * StuckDownloadWatchdog.GIVE_UP_MS, hasRunner = false),
            )
        }
    }

    // --- Controller sweep ---

    @Test
    fun `sweep leaves a young QUEUED row alone`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        dao.insertDownload(row("s1", dest, DownloadStatus.QUEUED, createdAt = 0L))
        assertTrue(ctrl.sweepStuck(DownloadRecord.KIND_MODEL).isEmpty())
        assertEquals(DownloadStatus.QUEUED, dao.getDownload("s1")!!.status)
        assertEquals(0, server.requests)
    }

    @Test
    fun `sweep reschedules a QUEUED row past the grace`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        dao.insertDownload(row("s1", dest, DownloadStatus.QUEUED, createdAt = 0L))
        advanceTimeBy(StuckDownloadWatchdog.GRACE_MS + 1)
        assertTrue(ctrl.sweepStuck(DownloadRecord.KIND_MODEL).isEmpty())
        // The nudge scheduled the engine, which runs to completion.
        runCurrent()
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload("s1")!!.status)
        assertEquals(1, server.requests)
    }

    @Test
    fun `sweep fails a QUEUED row past the give-up with no runner`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        dao.insertDownload(row("s1", dest, DownloadStatus.QUEUED, createdAt = 0L))
        advanceTimeBy(StuckDownloadWatchdog.GIVE_UP_MS + 1)
        val failed = ctrl.sweepStuck(DownloadRecord.KIND_MODEL)
        assertEquals(listOf("s1"), failed.map { it.id })
        val after = dao.getDownload("s1")!!
        assertEquals(DownloadStatus.FAILED, after.status)
        assertEquals(StuckDownloadWatchdog.STUCK_ERROR, after.error)
        assertTrue(after.failureUnreported)
        // The engine never ran: nothing was downloaded.
        assertEquals(0, server.requests)
        assertFalse(dest.exists())
    }

    @Test
    fun `sweep ignores a QUEUED row of another kind`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        dao.insertDownload(
            row("s1", dest, DownloadStatus.QUEUED, kind = DownloadRecord.KIND_LEXICON, createdAt = 0L),
        )
        advanceTimeBy(StuckDownloadWatchdog.GIVE_UP_MS + 1)
        assertTrue(ctrl.sweepStuck(DownloadRecord.KIND_MODEL).isEmpty())
        assertEquals(DownloadStatus.QUEUED, dao.getDownload("s1")!!.status)
        assertEquals(0, server.requests)
    }

    @Test
    fun `sweep leaves an ancient PAUSED row alone`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        dao.insertDownload(row("s1", dest, DownloadStatus.PAUSED, createdAt = 0L))
        advanceTimeBy(StuckDownloadWatchdog.GIVE_UP_MS + 1)
        assertTrue(ctrl.sweepStuck(DownloadRecord.KIND_MODEL).isEmpty())
        assertEquals(DownloadStatus.PAUSED, dao.getDownload("s1")!!.status)
        assertEquals(0, server.requests)
    }
}
