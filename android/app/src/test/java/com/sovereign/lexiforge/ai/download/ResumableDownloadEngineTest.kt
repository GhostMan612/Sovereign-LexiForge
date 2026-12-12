// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai.download
import org.junit.runner.RunWith

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/**
 * P4 (REA auto-copy): JVM tests for the resumable engine — resume, adopt,
 * 416, retry, dedupe, the SHA-256 gate, and the disk-full guard. The HTTP
 * layer is an interceptor (no sockets, no MockWebServer), so virtual time
 * controls the backoff sleeps. Destinations are `.bin` (checkGguf=false);
 * the GGUF-header half of the sink is covered by ModelDownloadManagerTest's
 * ggufBytes fixture. The stall give-up is covered at the policy level
 * (DownloadRetryPolicyTest) — an engine-level stall needs a body whose
 * read() blocks, which would block the test dispatcher.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class ResumableDownloadEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dao = FakeDownloadRecordDao()
    private val runs = DownloadRuns()
    private val content = ByteArray(256) { (it * 7 % 251).toByte() }
    private val sha = sha256Hex(content)

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun row(
        destination: File,
        status: DownloadStatus = DownloadStatus.QUEUED,
        downloadedBytes: Long = 0,
        totalBytes: Long = content.size.toLong(),
        etag: String? = null,
        expectedSha256: String? = sha,
    ) = DownloadRecord(
        id = "dl-1",
        url = "https://example.com/file.bin",
        destination = destination.absolutePath,
        kind = DownloadRecord.KIND_MODEL,
        label = "TEST",
        ownerKey = "LITE",
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        status = status,
        priority = 0,
        networkType = DownloadNetworkType.ANY,
        createdAt = 1L,
        etag = etag,
        expectedSha256 = expectedSha256,
    )

    private fun engine(
        server: FakeRangeServer,
        spaceGuard: ((File, Long, Long) -> Unit)? = null,
        spaceCheckIntervalBytes: Long = ResumableDownloadEngine.DEFAULT_SPACE_CHECK_INTERVAL_BYTES,
    ) = ResumableDownloadEngine(
        dao = dao,
        runs = runs,
        client = OkHttpClient.Builder().addInterceptor(server).build(),
        now = { 0L },
        spaceGuard = spaceGuard,
        spaceCheckIntervalBytes = spaceCheckIntervalBytes,
    )

    private suspend fun runEngine(engine: ResumableDownloadEngine): ResumableDownloadEngine.Outcome {
        val signal = runs.register("dl-1")
        try {
            return engine.run("dl-1", signal, progressIntervalMs = 1_000L)
        } finally {
            runs.unregister("dl-1", signal)
        }
    }

    @Test
    fun `200 full download completes and verifies SHA`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete() // the engine creates it; the file must not pre-exist
        val server = FakeRangeServer(content)
        dao.insertDownload(row(dest))
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        assertEquals(content.toList(), dest.readBytes().toList())
        assertFalse(File(dest.absolutePath + ".part").exists())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload("dl-1")!!.status)
        assertEquals(1, server.requests)
        assertEquals(listOf<String?>(null), server.seenRanges)
    }

    @Test
    fun `206 resume completes from a part and sends If-Range`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val part = File(dest.absolutePath + ".part")
        part.writeBytes(content.copyOfRange(0, 128))
        val server = FakeRangeServer(content)
        dao.insertDownload(row(dest, downloadedBytes = 128, etag = "\"v1\""))
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        assertEquals(content.toList(), dest.readBytes().toList())
        assertFalse(part.exists())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload("dl-1")!!.status)
        assertEquals(1, server.requests)
        assertEquals(listOf("bytes=128-"), server.seenRanges)
        assertEquals(listOf("\"v1\""), server.seenIfRange)
    }

    @Test
    fun `adopt completes from an in-place file without any request`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.writeBytes(content)
        val server = FakeRangeServer(content)
        dao.insertDownload(row(dest))
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        assertEquals(0, server.requests)
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload("dl-1")!!.status)
        assertEquals(content.toList(), dest.readBytes().toList())
    }

    @Test
    fun `adopt honours a durable stop mark and does not complete`() = runTest {
        // Cancel-intent residual: a runner registering after the user's stop
        // starts stopped (durable mark) — adopt must not complete from the
        // pre-existing verified file, or the cancel is silently outrun.
        val dest = tempFolder.newFile("file.bin")
        dest.writeBytes(content)
        val server = FakeRangeServer(content)
        dao.insertDownload(row(dest))
        runs.stop("dl-1")
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.RESCHEDULE, outcome)
        assertEquals(DownloadStatus.QUEUED, dao.getDownload("dl-1")!!.status)
        assertEquals(0, server.requests)
        assertEquals(content.toList(), dest.readBytes().toList())
    }

    @Test
    fun `adopt with a bad SHA downloads fresh and replaces the file`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.writeBytes(ByteArray(content.size) { 0x41 })
        val server = FakeRangeServer(content)
        dao.insertDownload(row(dest))
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        // The stale file is left alone until the verified download replaces
        // it — adopt never deletes a file the engine did not write (for the
        // model path the destination is the installed model, and deleting it
        // on a failed verify used to destroy the installed model).
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload("dl-1")!!.status)
        assertEquals(1, server.requests)
        assertEquals(listOf<String?>(null), server.seenRanges)
    }

    @Test
    fun `partial file at the destination is left alone and replaced on success`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.writeBytes(ByteArray(128) { 0x41 })
        val server = FakeRangeServer(content)
        dao.insertDownload(row(dest))
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        // A partial at the destination is not resume state (partials live
        // in the `.part` file): the engine downloads fresh and the commit
        // replaces it — it is never renamed aside or deleted first.
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload("dl-1")!!.status)
        assertEquals(1, server.requests)
        assertEquals(listOf<String?>(null), server.seenRanges)
    }

    @Test
    fun `416 with a complete part completes`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val part = File(dest.absolutePath + ".part")
        part.writeBytes(content)
        val server = FakeRangeServer(content)
        dao.insertDownload(row(dest, downloadedBytes = content.size.toLong(), etag = "\"v1\""))
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload("dl-1")!!.status)
        assertEquals(1, server.requests)
        assertEquals(listOf("bytes=256-"), server.seenRanges)
    }

    @Test
    fun `416 short of the total restarts from zero`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val part = File(dest.absolutePath + ".part")
        part.writeBytes(content.copyOfRange(0, 128))
        // The server rejects the mid-file Range with 416 (not just a Range
        // past the end): the engine must restart from zero.
        val server = FakeRangeServer(content, return416First = 1)
        dao.insertDownload(row(dest, downloadedBytes = 128, etag = "\"v1\""))
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload("dl-1")!!.status)
        assertEquals(2, server.requests)
        assertEquals(listOf("bytes=128-", null), server.seenRanges)
    }

    @Test
    fun `429 retries with backoff then completes`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val server = FakeRangeServer(content, failFirst = 1, failCode = 429)
        dao.insertDownload(row(dest))
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(2, server.requests)
    }

    @Test
    fun `connection drop retries then completes`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val server = FakeRangeServer(content, dropFirst = 2)
        dao.insertDownload(row(dest))
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        assertEquals(content.toList(), dest.readBytes().toList())
        assertEquals(3, server.requests)
    }

    @Test
    fun `404 fails fast with one request`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val server = FakeRangeServer(content, failFirst = 1, failCode = 404)
        dao.insertDownload(row(dest))
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        val after = dao.getDownload("dl-1")!!
        assertEquals(DownloadStatus.FAILED, after.status)
        assertTrue(after.error!!.contains("404"))
        assertEquals(1, server.requests)
    }

    @Test
    fun `HTML 200 fails as not-a-model`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val server = FakeRangeServer(content, contentType = "text/html")
        dao.insertDownload(row(dest))
        runEngine(engine(server))
        val after = dao.getDownload("dl-1")!!
        assertEquals(DownloadStatus.FAILED, after.status)
        assertEquals(DownloadRetryPolicy.NOT_MODEL_ERROR, after.error)
    }

    @Test
    fun `Content-Range mismatch deletes the part and fails`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val part = File(dest.absolutePath + ".part")
        part.writeBytes(content.copyOfRange(0, 128))
        // The server claims the range starts at 0 while we resumed at 128.
        val server = FakeRangeServer(content, contentRangeOverride = "bytes 0-255/256")
        dao.insertDownload(row(dest, downloadedBytes = 128, etag = "\"v1\""))
        runEngine(engine(server))
        assertFalse(part.exists())
        val after = dao.getDownload("dl-1")!!
        assertEquals(DownloadStatus.FAILED, after.status)
        assertNotNull(after.error)
    }

    @Test
    fun `SHA mismatch deletes the part and fails`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val server = FakeRangeServer(content)
        dao.insertDownload(row(dest, expectedSha256 = sha256Hex(ByteArray(4) { 1 })))
        runEngine(engine(server))
        assertFalse(File(dest.absolutePath + ".part").exists())
        val after = dao.getDownload("dl-1")!!
        assertEquals(DownloadStatus.FAILED, after.status)
        assertNotNull(after.error)
    }

    @Test
    fun `truncated body fails the size check and deletes the part`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val server = FakeRangeServer(content, truncateTo = 128)
        dao.insertDownload(row(dest))
        runEngine(engine(server))
        assertFalse(File(dest.absolutePath + ".part").exists())
        val after = dao.getDownload("dl-1")!!
        assertEquals(DownloadStatus.FAILED, after.status)
        assertEquals(DownloadRetryPolicy.SIZE_MISMATCH_ERROR, after.error)
    }

    @Test
    fun `disk-full guard fails the run but keeps the part`() = runTest {
        // The body must exceed one read, or the guard fires only after the
        // whole file is already in the part.
        val big = ByteArray(256 * 1024) { (it * 7 % 251).toByte() }
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val server = FakeRangeServer(big)
        val guard: (File, Long, Long) -> Unit = { _, written, _ ->
            if (written >= 8) throw DiskFullDuringDownload("Disk filled during download (test)")
        }
        dao.insertDownload(row(dest, totalBytes = big.size.toLong(), expectedSha256 = sha256Hex(big)))
        runEngine(engine(server, spaceGuard = guard, spaceCheckIntervalBytes = 4))
        val part = File(dest.absolutePath + ".part")
        assertTrue(part.exists())
        // The guard fires on the first read and the prefix is kept for
        // resume. The kept length is one stream read, not a fixed 64 KB:
        // Okio delivers its Buffer in 8 KB segments, so a read() returns
        // at most one segment even though the engine's buffer is 64 KB.
        // Pin the contract (a non-empty proper prefix of the body), not
        // the read size.
        assertTrue(part.length() in 1 until big.size.toLong())
        assertArrayEquals(big.copyOfRange(0, part.length().toInt()), part.readBytes())
        val after = dao.getDownload("dl-1")!!
        assertEquals(DownloadStatus.FAILED, after.status)
        assertTrue(after.error!!.contains("Disk filled during download"))
    }

    @Test
    fun `second run on a completed row is a no-op`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val server = FakeRangeServer(content)
        dao.insertDownload(row(dest))
        val eng = engine(server)
        runEngine(eng)
        assertEquals(1, server.requests)
        val outcome = runEngine(eng)
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        assertEquals(1, server.requests)
        assertEquals(DownloadStatus.COMPLETED, dao.getDownload("dl-1")!!.status)
    }

    @Test
    fun `run on a paused row is a no-op`() = runTest {
        val dest = tempFolder.newFile("file.bin")
        dest.delete()
        val server = FakeRangeServer(content)
        dao.insertDownload(row(dest, status = DownloadStatus.PAUSED))
        val outcome = runEngine(engine(server))
        assertEquals(ResumableDownloadEngine.Outcome.DONE, outcome)
        assertEquals(0, server.requests)
        assertEquals(DownloadStatus.PAUSED, dao.getDownload("dl-1")!!.status)
    }
}
