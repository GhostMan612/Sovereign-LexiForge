// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai.download
import org.junit.runner.RunWith

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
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
 * P4 (REA auto-copy): JVM tests for the download controller — dedupe,
 * pause/resume/retry/cancel, reattach. The runner is the inline scheduler
 * (the engine runs as a child of the test's backgroundScope), so no
 * WorkManager / JobService / Robolectric is involved. The controller's `io`
 * dispatcher is Unconfined so no real thread hop escapes virtual time.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class DownloadControllerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dao = FakeDownloadRecordDao()
    private val runs = DownloadRuns()
    private val content = ByteArray(256) { (it * 7 % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(content)
        .joinToString("") { "%02x".format(it) }
    private val idCounter = AtomicInteger(0)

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

    private fun request(
        destination: File,
        url: String = "https://example.com/file.bin",
    ) = DownloadController.StartRequest(
        url = url,
        destination = destination.absolutePath,
        kind = DownloadRecord.KIND_MODEL,
        label = "TEST",
        ownerKey = "LITE",
        expectedBytes = content.size.toLong(),
        expectedSha256 = sha,
        authToken = null,
        priority = 0,
        networkType = DownloadNetworkType.ANY,
        progressIntervalMs = 1_000L,
    )

    private fun row(
        id: String,
        destination: File,
        status: DownloadStatus,
        createdAt: Long = 1L,
        failureUnreported: Boolean = false,
    ) = DownloadRecord(
        id = id,
        url = "https://example.com/file.bin",
        destination = destination.absolutePath,
        kind = DownloadRecord.KIND_MODEL,
        label = "TEST",
        ownerKey = "LITE",
        totalBytes = content.size.toLong(),
        downloadedBytes = 0,
        status = status,
        priority = 0,
        networkType = DownloadNetworkType.ANY,
        createdAt = createdAt,
        failureUnreported = failureUnreported,
    )

    @Test
    fun `start downloads and completes`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        val id = ctrl.start(request(dest))
        runCurrent()
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload(id)!!.status)
        assertEquals(1, server.requests)
    }

    @Test
    fun `second start for the same destination coalesces onto the same row`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        val first = ctrl.start(request(dest))
        val second = ctrl.start(request(dest))
        assertEquals(first, second)
        runCurrent()
        assertEquals(1, dao.byDestination(dest.absolutePath).size)
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(1, server.requests)
    }

    @Test
    fun `start with a different url reuses the row and restarts`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        val first = ctrl.start(request(dest, url = "https://example.com/a.bin"))
        val second = ctrl.start(request(dest, url = "https://example.com/b.bin"))
        assertEquals(first, second)
        assertEquals("https://example.com/b.bin", dao.getDownload(first)!!.url)
        runCurrent()
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload(first)!!.status)
    }

    @Test
    fun `pause before the runner starts keeps the row paused and resume completes`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        val id = ctrl.start(request(dest))
        ctrl.pause(id)
        runCurrent()
        assertEquals(DownloadStatus.PAUSED, dao.getDownload(id)!!.status)
        assertEquals(0, server.requests)
        assertFalse(dest.exists())
        ctrl.resume(id)
        runCurrent()
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload(id)!!.status)
        assertEquals(1, server.requests)
    }

    @Test
    fun `fresh start keeps a stale part as resume state`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val part = File(dest.absolutePath + ".part")
        part.writeBytes(content.copyOfRange(0, 128))
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        val id = ctrl.start(request(dest))
        runCurrent()
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload(id)!!.status)
        // The tail came from a 206 resume, not a fresh 200: exactly one
        // request, and it carried the resume Range. (start used to delete
        // the part on every fresh row, so a pre-written half-part was
        // silently re-downloaded from zero.)
        assertEquals(1, server.requests)
        assertEquals(listOf("bytes=128-"), server.seenRanges)
    }

    @Test
    fun `cancel deletes the part and marks the row cancelled`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val part = File(dest.absolutePath + ".part")
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        val id = ctrl.start(request(dest))
        // Write a part after start: start keeps any on-disk part as resume
        // state (it only deletes the part when a reused row's URL changed),
        // so this one stands in for a prefix the engine wrote.
        part.writeBytes(content.copyOfRange(0, 128))
        ctrl.cancel(id)
        runCurrent()
        assertFalse(part.exists())
        assertEquals(DownloadStatus.CANCELLED, dao.getDownload(id)!!.status)
        assertEquals(0, server.requests)
    }

    @Test
    fun `cancel and deleteRecord clear the durable stop mark`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        val id = ctrl.start(request(dest))
        runs.stop(id)
        assertTrue(runs.isStopped(id))
        ctrl.cancel(id)
        assertEquals(DownloadStatus.CANCELLED, dao.getDownload(id)!!.status)
        assertFalse(runs.isStopped(id))

        val dest2 = tempFolder.newFile("file2.bin").also { it.delete() }
        val id2 = ctrl.start(request(dest2))
        runs.stop(id2)
        assertTrue(runs.isStopped(id2))
        ctrl.deleteRecord(id2)
        assertEquals(null, dao.getDownload(id2))
        assertFalse(runs.isStopped(id2))
    }

    @Test
    fun `retry after a failure requeues and completes`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val server = FakeRangeServer(content, failFirst = 1, failCode = 404)
        val ctrl = controller(server)
        val id = ctrl.start(request(dest))
        runCurrent()
        assertEquals(DownloadStatus.FAILED, dao.getDownload(id)!!.status)
        assertTrue(dao.getDownload(id)!!.failureUnreported)
        server.failFirst = 0
        ctrl.retry(id)
        runCurrent()
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload(id)!!.status)
        assertEquals(2, server.requests)
    }

    @Test
    fun `reattachAll returns unreported failures and reschedules live rows`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        val failedDest = tempFolder.newFile("failed.bin").also { it.delete() }
        dao.insertDownload(row("failed-1", failedDest, DownloadStatus.FAILED, failureUnreported = true))
        dao.insertDownload(row("live-1", dest, DownloadStatus.QUEUED))
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        val result = ctrl.reattachAll(DownloadRecord.KIND_MODEL)
        assertEquals(listOf("failed-1"), result.failedUnreported.map { it.id })
        assertEquals(listOf("live-1"), result.live.map { it.id })
        runCurrent()
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload("live-1")!!.status)
        ctrl.onFailedEmitted("failed-1")
        assertFalse(dao.getDownload("failed-1")!!.failureUnreported)
    }

    @Test
    fun `reattachAll reports an unreported failure exactly once`() = runTest {
        // Q5 double-notification guard (QuickDic's finishedDownloadIds):
        // a FAILED row is surfaced once, then marked reported, so a later
        // reattach never reports it again.
        val failedDest = tempFolder.newFile("failed.bin").also { it.delete() }
        dao.insertDownload(row("failed-1", failedDest, DownloadStatus.FAILED, failureUnreported = true))
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        val first = ctrl.reattachAll(DownloadRecord.KIND_MODEL)
        assertEquals(listOf("failed-1"), first.failedUnreported.map { it.id })
        ctrl.onFailedEmitted("failed-1")
        val second = ctrl.reattachAll(DownloadRecord.KIND_MODEL)
        assertTrue(second.failedUnreported.isEmpty())
        assertFalse(dao.getDownload("failed-1")!!.failureUnreported)
    }

    @Test
    fun `active returns the newest live row per destination and retires the older`() = runTest {
        val dest = tempFolder.newFile("file.bin").also { it.delete() }
        dao.insertDownload(row("old-1", dest, DownloadStatus.QUEUED, createdAt = 1L))
        dao.insertDownload(row("new-1", dest, DownloadStatus.QUEUED, createdAt = 2L))
        val server = FakeRangeServer(content)
        val ctrl = controller(server)
        val active = ctrl.active()
        assertEquals(listOf("new-1"), active.map { it.id })
        assertEquals(DownloadStatus.CANCELLED, dao.getDownload("old-1")!!.status)
    }
}
