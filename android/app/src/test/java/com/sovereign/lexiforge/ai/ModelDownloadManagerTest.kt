// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import android.content.Context
import com.sovereign.lexiforge.ai.download.DiskFullDuringDownload
import com.sovereign.lexiforge.ai.download.DownloadNetworkType
import com.sovereign.lexiforge.ai.download.DownloadRecord
import com.sovereign.lexiforge.ai.download.DownloadStatus
import com.sovereign.lexiforge.ai.download.DownloadRuns
import com.sovereign.lexiforge.ai.download.FakeDownloadRecordDao
import com.sovereign.lexiforge.ai.download.testEngineHostFactory
import com.sovereign.lexiforge.data.lexicon.DownloadIntegrity
import com.sovereign.lexiforge.data.lexicon.DownloadIntegrityTest
import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class ModelDownloadManagerTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun mockClient(bytes: ByteArray, contentLength: Long): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain -> responseWithBytes(chain.request(), bytes, contentLength) }
            .build()

    /** Same response as [mockClient], but only after [gate] opens — lets a
     * test hold a download in flight while it pokes at manager state. */
    private fun blockingClient(bytes: ByteArray, contentLength: Long, gate: CountDownLatch): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                assertTrue(gate.await(10, TimeUnit.SECONDS))
                responseWithBytes(chain.request(), bytes, contentLength)
            }
            .build()

    private fun responseWithBytes(request: okhttp3.Request, bytes: ByteArray, contentLength: Long): Response {
        val body = object : ResponseBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength(): Long = contentLength
            override fun source(): BufferedSource = Buffer().write(bytes)
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body)
            .build()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    // Event-driven awaits (StateFlow.first on the terminal predicate) with a
    // generous 30s ceiling: legit terminal arrival is milliseconds of
    // interceptor/MockWebServer work, so 5s only ever fired under runner
    // load (two distinct timeout flakes on 12 Dec). The bound still fails
    // fast and loud on a genuinely stuck download.
    private fun awaitTerminal(manager: ModelDownloadManager): DownloadState = runBlocking {
        withTimeout(30_000L) {
            manager.state.first { it is DownloadState.Done || it is DownloadState.Failed || it is DownloadState.Cancelled }
        }
    }

    @Test fun `corrupt GGUF header is rejected and existing model is preserved`() {
        val filesDir = temporary.newFolder("model_corrupt")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val modelsDir = File(filesDir, "models").apply { mkdirs() }
        val existing = File(modelsDir, GgufTier.LITE.fileName).apply {
            writeBytes(DownloadIntegrityTest.ggufBytes(version = 3, extraBytes = 8))
        }
        val originalBytes = existing.readBytes()

        val corruptBytes = DownloadIntegrityTest.ggufBytes(version = 1, extraBytes = 16)
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(corruptBytes, contentLength = corruptBytes.size.toLong()),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { corruptBytes.size.toLong() },
            expectedSha256ForTier = { sha256Hex(corruptBytes) },
        )

        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        val terminal = awaitTerminal(manager)
        assertTrue("Expected failure for bad GGUF version, got $terminal", terminal is DownloadState.Failed)
        assertArrayEquals(originalBytes, existing.readBytes())
        assertTrue(modelsDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test fun `absent Content-Length falls back to tier expectedBytes and rejects truncation`() {
        val filesDir = temporary.newFolder("model_unknown_len")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val fullValid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        val truncated = fullValid.copyOf(fullValid.size - 10)

        // Chunked/unknown Content-Length (-1) with truncated payload must be rejected against tier expectedBytes.
        val failingManager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(truncated, contentLength = -1L),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { fullValid.size.toLong() },
            expectedSha256ForTier = { sha256Hex(fullValid) },
        )
        failingManager.download(GgufTier.LITE, requiredFreeMb = 1)
        assertTrue(awaitTerminal(failingManager) is DownloadState.Failed)
        assertFalse(File(filesDir, "models/${GgufTier.LITE.fileName}").exists())

        // Chunked/unknown Content-Length (-1) with exact tier expectedBytes & valid header installs atomically.
        val okManager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(fullValid, contentLength = -1L),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { fullValid.size.toLong() },
            expectedSha256ForTier = { sha256Hex(fullValid) },
        )
        okManager.download(GgufTier.LITE, requiredFreeMb = 1)
        val terminal = awaitTerminal(okManager)
        assertTrue("Expected Done, got $terminal", terminal is DownloadState.Done)
        val installed = File(filesDir, "models/${GgufTier.LITE.fileName}")
        assertTrue(installed.exists())
        assertArrayEquals(fullValid, installed.readBytes())

        // Done is one-shot: consuming it returns the manager to Idle.
        okManager.consumeDone()
        assertTrue(okManager.state.value is DownloadState.Idle)
    }

    @Test fun `mismatched Content-Length is rejected against pinned tier bytes`() {
        val filesDir = temporary.newFolder("model_bad_len")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val valid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(valid, contentLength = valid.size + 10L),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { valid.size.toLong() },
            expectedSha256ForTier = { sha256Hex(valid) },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        assertTrue(awaitTerminal(manager) is DownloadState.Failed)
        assertFalse(File(filesDir, "models/${GgufTier.LITE.fileName}").exists())
    }

    @Test fun `tampered bytes are rejected even with valid header and length`() {
        val filesDir = temporary.newFolder("model_tampered")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val valid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        // Flip one payload byte past the 24-byte header: header and length
        // stay valid, so only the streamed SHA-256 can catch the tamper.
        val tampered = valid.copyOf().apply { this[30] = (this[30].toInt() xor 0xFF).toByte() }
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(tampered, contentLength = tampered.size.toLong()),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { valid.size.toLong() },
            expectedSha256ForTier = { sha256Hex(valid) },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        assertTrue(awaitTerminal(manager) is DownloadState.Failed)
        assertFalse(File(filesDir, "models/${GgufTier.LITE.fileName}").exists())
    }

    @Test fun `happy path verifies with the streamed hash and never re-reads the file`() {
        val filesDir = temporary.newFolder("model_streamed_hash")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        // Multi-chunk payload so the digest is fed across several write-loop iterations.
        val valid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 300_000)
        val pin = sha256Hex(valid)
        // Spy on DownloadIntegrity with original behaviour preserved: the
        // only thing asserted about it is that the post-write full-file
        // re-read (requireSha256) is never invoked on the happy path (SW-k3).
        // The test's own MessageDigest helper computes the expected hash, so
        // no test-side call to the spied object is needed.
        mockkObject(DownloadIntegrity)
        try {
            every { DownloadIntegrity.requireLength(any(), any()) } answers { callOriginal() }
            every { DownloadIntegrity.validateGguf(any(), any()) } answers { callOriginal() }
            every { DownloadIntegrity.requireSha256(any(), any()) } answers { callOriginal() }
            val manager = ModelDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = context,
                client = mockClient(valid, contentLength = valid.size.toLong()),
                freeStorageMb = { 10_000L },
                expectedBytesForTier = { valid.size.toLong() },
                expectedSha256ForTier = { pin },
            )
            manager.download(GgufTier.LITE, requiredFreeMb = 1)
            val terminal = awaitTerminal(manager)
            assertTrue("Expected Done, got $terminal", terminal is DownloadState.Done)
            val installed = File(filesDir, "models/${GgufTier.LITE.fileName}")
            assertTrue(installed.exists())
            // The streamed hash that gated the install equals the post-write
            // hash of the installed file: install would have failed otherwise.
            assertEquals(pin, sha256Hex(installed.readBytes()))
            verify(exactly = 0) { DownloadIntegrity.requireSha256(any(), any()) }
        } finally {
            unmockkObject(DownloadIntegrity)
        }
    }

    @Test fun `wrong SHA-256 is rejected even with correct size and header`() {
        val filesDir = temporary.newFolder("model_bad_sha")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val valid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(valid, contentLength = valid.size.toLong()),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { valid.size.toLong() },
            expectedSha256ForTier = { "0".repeat(64) },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        assertTrue(awaitTerminal(manager) is DownloadState.Failed)
        assertFalse(File(filesDir, "models/${GgufTier.LITE.fileName}").exists())
    }

    // -- SW-j10: terminal states belong to their own call/download --------

    private fun inFlightManager(
        filesDir: File,
        valid: ByteArray,
        gate: CountDownLatch,
        freeMb: AtomicLong,
    ): ModelDownloadManager {
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        return ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = blockingClient(valid, valid.size.toLong(), gate),
            freeStorageMb = { freeMb.get() },
            expectedBytesForTier = { valid.size.toLong() },
            expectedSha256ForTier = { sha256Hex(valid) },
        )
    }

    private fun awaitDownloading(manager: ModelDownloadManager) = runBlocking {
        withTimeout(30_000L) { manager.state.first { it is DownloadState.Downloading } }
    }

    @Test fun `insufficient space for a second download leaves the in-flight download state alone`() {
        val filesDir = temporary.newFolder("model_space_clobber")
        val valid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        val gate = CountDownLatch(1)
        val freeMb = AtomicLong(10_000L)
        val manager = inFlightManager(filesDir, valid, gate, freeMb)
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        awaitDownloading(manager)

        freeMb.set(0L)
        manager.download(GgufTier.BALANCED, requiredFreeMb = 1)
        assertTrue(manager.state.value is DownloadState.Downloading)

        gate.countDown()
        assertTrue(awaitTerminal(manager) is DownloadState.Done)
    }

    @Test fun `deleting an unrelated model leaves the in-flight download state alone`() {
        val filesDir = temporary.newFolder("model_delete_clobber")
        val valid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        val gate = CountDownLatch(1)
        val manager = inFlightManager(filesDir, valid, gate, AtomicLong(10_000L))
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        awaitDownloading(manager)

        File(manager.modelDir, "other.gguf").apply { writeBytes(valid) }
        assertTrue(manager.delete("other.gguf"))
        assertTrue(manager.state.value is DownloadState.Downloading)

        gate.countDown()
        assertTrue(awaitTerminal(manager) is DownloadState.Done)
    }

    @Test fun `delete rejects dot, dot-dot, empty, and path-shaped names`() {
        val filesDir = temporary.newFolder("model_delete_guard")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(ByteArray(0), 0L),
        )
        // Plant a real model first so a misdirected delete would have a target.
        File(manager.modelDir, "keep.gguf").apply { writeText("x") }
        listOf("", ".", "..", "a/b", "a\\b", "model.gguf/..").forEach { name ->
            assertThrows(IllegalArgumentException::class.java) { manager.delete(name) }
        }
        assertTrue(File(manager.modelDir, "keep.gguf").exists())
        assertTrue(manager.delete("keep.gguf"))
        assertFalse(File(manager.modelDir, "keep.gguf").exists())
    }

    // -- MB-P2: MockWebServer redirect-behaviour evidence for OE-M3 -------
    //
    // Tests only — no production-code change. Records what OkHttp 4.12.0
    // actually does, before any redirect fix is designed. The tier URL
    // is fixed to Hugging Face, so the request is rewritten to the
    // origin server by an application interceptor; everything below
    // that — OkHttp's redirect following, the manager's streaming
    // download and verification — is the real production path, with a
    // client configured exactly like defaultClient() (connect 30 s /
    // read 120 s). Application interceptors run once per call, so the
    // redirect follow-up is never re-rewritten.

    @Test fun `MB-P2 cross-host redirect is followed and carries no credentials`() {
        val filesDir = temporary.newFolder("model_redirect")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val valid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        val pin = sha256Hex(valid)
        MockWebServer().use { origin ->
            MockWebServer().use { target ->
                target.enqueue(MockResponse().setBody(Buffer().write(valid)))
                target.start()
                origin.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        MockResponse().setResponseCode(302)
                            .addHeader("Location", target.url("/model.gguf").toString())
                }
                origin.start()
                val client = OkHttpClient.Builder()
                    .connectTimeout(30, TimeUnit.SECONDS)
                    .readTimeout(120, TimeUnit.SECONDS)
                    .addInterceptor { chain ->
                        chain.proceed(
                            chain.request().newBuilder().url(origin.url("/model.gguf")).build(),
                        )
                    }
                    .build()
                val manager = ModelDownloadManager(
                    engineHostFactory = testEngineHostFactory(),
                    context = context,
                    client = client,
                    freeStorageMb = { 10_000L },
                    expectedBytesForTier = { valid.size.toLong() },
                    expectedSha256ForTier = { pin },
                )
                manager.download(GgufTier.LITE, requiredFreeMb = 1)
                val terminal = awaitTerminal(manager)
                // (a) the redirect was followed all the way through to a
                // verified install — the download consumed the target's
                // bytes, it did not fail at the redirect.
                assertTrue("Expected Done, got $terminal", terminal is DownloadState.Done)
                assertTrue(File(filesDir, "models/${GgufTier.LITE.fileName}").exists())
                assertEquals(1, origin.requestCount)
                assertEquals(1, target.requestCount)
                // (c) the model path sends no Authorization (or any
                // credential) at all, so nothing sensitive can leak
                // across the redirect to the unexpected host.
                assertNull(target.takeRequest().getHeader("Authorization"))
            }
        }
    }


    // -- LA-P2: Pack 8 resumable GGUF download --------------------------

    /**
     * Client that honours Range the way Hugging Face /resolve does
     * (verified live 6 Dec 2026: `206 Partial Content` with
     * `Content-Range: bytes <start>-<end>/<total>` across the redirect).
     * [dropTailBytes] truncates the served tail while still declaring the
     * full remaining length — a truncated stream.
     */
    private fun rangeClient(
        fullBytes: ByteArray,
        contentRangeOverride: String? = null,
        dropTailBytes: Int = 0,
    ): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val range = request.header("Range")
                if (range != null) {
                    val start = range.removePrefix("bytes=").removeSuffix("-").toLong()
                    val tail = fullBytes.copyOfRange(start.toInt(), fullBytes.size - dropTailBytes)
                    val body = object : ResponseBody() {
                        override fun contentType() = "application/octet-stream".toMediaType()
                        override fun contentLength() = (fullBytes.size - start).toLong()
                        override fun source(): BufferedSource = Buffer().write(tail)
                    }
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header(
                            "Content-Range",
                            contentRangeOverride ?: "bytes $start-${fullBytes.size - 1}/${fullBytes.size}",
                        )
                        .body(body)
                        .build()
                } else {
                    responseWithBytes(request, fullBytes, fullBytes.size.toLong())
                }
            }
            .build()

    private fun partFile(modelsDir: File, tier: GgufTier = GgufTier.LITE) =
        File(modelsDir, "${tier.fileName}.part")

    private fun awaitSharedTerminal(manager: ModelDownloadManager): DownloadState = runBlocking {
        withTimeout(30_000L) {
            manager.state.first {
                it is DownloadState.DoneShared || it is DownloadState.Failed || it is DownloadState.Cancelled
            }
        }
    }

    @Test fun `206 resume appends the tail and installs byte-identical`() {
        val filesDir = temporary.newFolder("model_resume_206")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val modelsDir = File(filesDir, "models").apply { mkdirs() }
        val full = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 300_000)
        val half = full.size / 2
        partFile(modelsDir).writeBytes(full.copyOfRange(0, half))
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = rangeClient(full),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { full.size.toLong() },
            expectedSha256ForTier = { sha256Hex(full) },
            isNetworkMetered = { false },
        )
        // No explicit requiredFreeMb: the SPEC §7 default (982 MB for LITE) applies.
        manager.download(GgufTier.LITE)
        val terminal = awaitTerminal(manager)
        assertTrue("Expected Done, got $terminal", terminal is DownloadState.Done)
        assertArrayEquals(full, File(modelsDir, GgufTier.LITE.fileName).readBytes())
        assertFalse(partFile(modelsDir).exists())
    }

    @Test fun `200 to a Range request restarts cleanly instead of corrupting`() {
        val filesDir = temporary.newFolder("model_resume_200")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val modelsDir = File(filesDir, "models").apply { mkdirs() }
        val full = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 300_000)
        // Stale prefix from a DIFFERENT payload: if it were appended to, the
        // install would be corrupt. The 200 must discard it and restart.
        val other = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 7L, kvCount = 3L, extraBytes = 300_000)
        partFile(modelsDir).writeBytes(other.copyOfRange(0, other.size / 2))
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(full, contentLength = full.size.toLong()),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { full.size.toLong() },
            expectedSha256ForTier = { sha256Hex(full) },
            isNetworkMetered = { false },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        val terminal = awaitTerminal(manager)
        assertTrue("Expected Done, got $terminal", terminal is DownloadState.Done)
        assertArrayEquals(full, File(modelsDir, GgufTier.LITE.fileName).readBytes())
        assertFalse(partFile(modelsDir).exists())
    }

    @Test fun `truncated resumed body is rejected and the part is deleted`() {
        val filesDir = temporary.newFolder("model_resume_truncated")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val modelsDir = File(filesDir, "models").apply { mkdirs() }
        val full = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 300_000)
        val half = full.size / 2
        partFile(modelsDir).writeBytes(full.copyOfRange(0, half))
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = rangeClient(full, dropTailBytes = 10),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { full.size.toLong() },
            expectedSha256ForTier = { sha256Hex(full) },
            isNetworkMetered = { false },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        assertTrue(awaitTerminal(manager) is DownloadState.Failed)
        assertFalse(partFile(modelsDir).exists())
        assertFalse(File(modelsDir, GgufTier.LITE.fileName).exists())
    }

    @Test fun `SHA mismatch deletes the part and preserves the existing model`() {
        val filesDir = temporary.newFolder("model_resume_bad_sha")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val modelsDir = File(filesDir, "models").apply { mkdirs() }
        val existing = File(modelsDir, GgufTier.LITE.fileName).apply {
            writeBytes(DownloadIntegrityTest.ggufBytes(version = 3, extraBytes = 8))
        }
        val originalBytes = existing.readBytes()
        val served = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        partFile(modelsDir).writeBytes(served.copyOfRange(0, served.size / 2))
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = rangeClient(served),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { served.size.toLong() },
            // Pin is for different bytes: header and length are valid, so
            // only the streamed SHA can catch this.
            expectedSha256ForTier = { sha256Hex(DownloadIntegrityTest.ggufBytes(version = 3, extraBytes = 8)) },
            isNetworkMetered = { false },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        assertTrue(awaitTerminal(manager) is DownloadState.Failed)
        assertArrayEquals(originalBytes, existing.readBytes())
        assertFalse(partFile(modelsDir).exists())
    }

    @Test fun `Content-Range mismatch deletes the part`() {
        val filesDir = temporary.newFolder("model_bad_content_range")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val modelsDir = File(filesDir, "models").apply { mkdirs() }
        val full = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 300_000)
        val half = full.size / 2
        partFile(modelsDir).writeBytes(full.copyOfRange(0, half))
        // 206 whose Content-Range claims to start at 0 while we resumed at half.
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = rangeClient(full, contentRangeOverride = "bytes 0-${full.size - 1}/${full.size}"),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { full.size.toLong() },
            expectedSha256ForTier = { sha256Hex(full) },
            isNetworkMetered = { false },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        assertTrue(awaitTerminal(manager) is DownloadState.Failed)
        assertFalse(partFile(modelsDir).exists())
        assertFalse(File(modelsDir, GgufTier.LITE.fileName).exists())
    }

    @Test fun `free-space rule is twice the model size per tier`() {
        // SPEC §7 (D6) gate, Glenn's call 7 Dec 2026 — supersedes the
        // LA-M3 `max(1.5x, sizeMb + 250)` table (LITE 741, BALANCED
        // 1,676, PRO 3,158): the shared path holds a full temp copy AND
        // a full shared copy at install time, so 1.5x under-provisions
        // the peak. LITE 982, BALANCED 2,234, PRO 4,210.
        assertEquals(982L, ModelDownloadManager.requiredFreeMbFor(GgufTier.LITE))
        assertEquals(2_234L, ModelDownloadManager.requiredFreeMbFor(GgufTier.BALANCED))
        assertEquals(4_210L, ModelDownloadManager.requiredFreeMbFor(GgufTier.PRO))
    }

    @Test fun `free-space default blocks below 982 MB for LITE and passes at 982`() {
        val filesDir = temporary.newFolder("model_space_boundary")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val valid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        val blocked = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(valid, contentLength = valid.size.toLong()),
            freeStorageMb = { 981L },
            expectedBytesForTier = { valid.size.toLong() },
            expectedSha256ForTier = { sha256Hex(valid) },
            isNetworkMetered = { false },
        )
        blocked.download(GgufTier.LITE)
        val failure = blocked.state.value
        assertTrue("Expected Failed, got $failure", failure is DownloadState.Failed)
        assertTrue((failure as DownloadState.Failed).message.contains("982"))

        val allowed = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(valid, contentLength = valid.size.toLong()),
            freeStorageMb = { 982L },
            expectedBytesForTier = { valid.size.toLong() },
            expectedSha256ForTier = { sha256Hex(valid) },
            isNetworkMetered = { false },
        )
        allowed.download(GgufTier.LITE)
        assertTrue(awaitTerminal(allowed) is DownloadState.Done)
    }

    @Test fun `disk filled mid-download fails fast with a distinct message and retains the part`() {
        val filesDir = temporary.newFolder("model_disk_full")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val modelsDir = File(filesDir, "models").apply { mkdirs() }
        val full = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 300_000)
        // P4: the mid-download disk-full check moved into the engine — the
        // test host's space guard throws (simulating a full disk) at the
        // first 1 KB check boundary, while the pre-flight stays ample.
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(
                spaceGuard = { _, _, _ -> throw DiskFullDuringDownload("Disk filled during download") },
                spaceCheckIntervalBytes = 1024L,
            ),
            context = context,
            client = mockClient(full, contentLength = full.size.toLong()),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { full.size.toLong() },
            expectedSha256ForTier = { sha256Hex(full) },
            isNetworkMetered = { false },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        val terminal = awaitTerminal(manager)
        assertTrue("Expected Failed, got $terminal", terminal is DownloadState.Failed)
        assertTrue((terminal as DownloadState.Failed).message.contains("Disk filled during download"))
        // The prefix is intact for resume: some bytes landed, not the whole file.
        val part = partFile(modelsDir)
        assertTrue(part.exists())
        assertTrue(part.length() in 1 until full.size.toLong())
        assertFalse(File(modelsDir, GgufTier.LITE.fileName).exists())
    }

    @Test fun `metered connection prompts and resumes after confirmation`() {
        val filesDir = temporary.newFolder("model_metered_confirm")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val valid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(valid, contentLength = valid.size.toLong()),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { valid.size.toLong() },
            expectedSha256ForTier = { sha256Hex(valid) },
            isNetworkMetered = { true },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        val prompt = runBlocking {
            withTimeout(30_000L) {
                manager.state.first { it is DownloadState.MeteredConfirmationRequired }
            }
        }
        assertEquals(GgufTier.LITE, (prompt as DownloadState.MeteredConfirmationRequired).tier)
        assertFalse(File(filesDir, "models/${GgufTier.LITE.fileName}").exists())
        manager.confirmMeteredDownload(GgufTier.LITE)
        assertTrue(awaitTerminal(manager) is DownloadState.Done)
    }

    @Test fun `metered dismiss returns to Idle without downloading`() {
        val filesDir = temporary.newFolder("model_metered_dismiss")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val valid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(valid, contentLength = valid.size.toLong()),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { valid.size.toLong() },
            expectedSha256ForTier = { sha256Hex(valid) },
            isNetworkMetered = { true },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        runBlocking {
            withTimeout(30_000L) {
                manager.state.first { it is DownloadState.MeteredConfirmationRequired }
            }
        }
        manager.dismissMeteredPrompt()
        assertTrue(manager.state.value is DownloadState.Idle)
        assertFalse(File(filesDir, "models/${GgufTier.LITE.fileName}").exists())
    }

    // R6: offline download fails fast without touching the network.
    @Test fun `offline download fails fast without touching the network`() {
        val filesDir = temporary.newFolder("model_offline")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = mockClient(ByteArray(0), 0),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { 10L },
            expectedSha256ForTier = { null },
            connectivityCheck = { false },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        val terminal = awaitTerminal(manager)
        assertTrue("expected Failed, got $terminal", terminal is DownloadState.Failed)
        assertTrue((terminal as DownloadState.Failed).message.contains("offline"))
    }

    private fun sharedManager(
        filesDir: File,
        cacheDir: File,
        client: OkHttpClient,
        full: ByteArray,
    ): ModelDownloadManager {
        val context = mockk<Context>().apply {
            every { this@apply.filesDir } returns filesDir
            every { this@apply.cacheDir } returns cacheDir
        }
        val store = mockk<SharedGgufStore>()
        every { store.hasGrant() } returns true
        coEvery { store.installVerifiedFile(any(), any(), any(), any()) } returns mockk()
        return ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = client,
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { full.size.toLong() },
            expectedSha256ForTier = { sha256Hex(full) },
            sharedStore = store,
            isNetworkMetered = { false },
        )
    }

    @Test fun `downloadShared resumes a part and installs via the store`() {
        val filesDir = temporary.newFolder("model_shared_resume")
        val cacheDir = temporary.newFolder("model_shared_cache")
        val full = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 300_000)
        val partDir = File(cacheDir, "shared-gguf-downloads").apply { mkdirs() }
        val part = File(partDir, "${GgufTier.LITE.fileName}.part")
        part.writeBytes(full.copyOfRange(0, full.size / 2))
        val manager = sharedManager(filesDir, cacheDir, rangeClient(full), full)
        manager.downloadShared(GgufTier.LITE)
        val terminal = awaitSharedTerminal(manager)
        assertTrue("Expected DoneShared, got $terminal", terminal is DownloadState.DoneShared)
        assertEquals(GgufTier.LITE.fileName, (terminal as DownloadState.DoneShared).fileName)
    }

    @Test fun `cancel during shared install keeps row completed and installs nothing`() {
        // Cancel-intent residual: transport commits (row COMPLETED), then the
        // install is gated mid-flight; the user cancels; the install must
        // abort via the checkActive gate instead of landing in the shared
        // folder, and the COMPLETED row + verified temp file stay for an
        // explicit restart.
        val filesDir = temporary.newFolder("model_shared_cancel_install")
        val cacheDir = temporary.newFolder("model_shared_cancel_cache")
        val full = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 300_000)
        val dao = FakeDownloadRecordDao()
        val runs = DownloadRuns()
        val installEntered = CountDownLatch(1)
        val releaseInstall = CountDownLatch(1)
        val installExited = CountDownLatch(1)
        val context = mockk<Context>().apply {
            every { this@apply.filesDir } returns filesDir
            every { this@apply.cacheDir } returns cacheDir
        }
        val store = mockk<SharedGgufStore>()
        every { store.hasGrant() } returns true
        coEvery { store.installVerifiedFile(any(), any(), any(), any()) } coAnswers {
            installEntered.countDown()
            try {
                releaseInstall.await(10, TimeUnit.SECONDS)
                val checkActive = arg<() -> Unit>(3)
                checkActive.invoke()
                mockk()
            } finally {
                installExited.countDown()
            }
        }
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(dao = dao, runs = runs),
            context = context,
            client = rangeClient(full),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { full.size.toLong() },
            expectedSha256ForTier = { sha256Hex(full) },
            sharedStore = store,
            isNetworkMetered = { false },
        )
        manager.downloadShared(GgufTier.LITE)
        assertTrue("install never entered", installEntered.await(10, TimeUnit.SECONDS))
        manager.cancel()
        releaseInstall.countDown()
        assertTrue("install never exited", installExited.await(10, TimeUnit.SECONDS))
        val terminal = awaitSharedTerminal(manager)
        assertTrue("Expected Cancelled, got $terminal", terminal is DownloadState.Cancelled)
        val row = runBlocking { dao.byKind(DownloadRecord.KIND_MODEL) }.single()
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertTrue("verified temp file must survive for an explicit restart", File(row.destination).exists())
    }

    @Test fun `downloadShared adopts a pre-LA-P2 tmp as the part`() {
        val filesDir = temporary.newFolder("model_shared_migrate")
        val cacheDir = temporary.newFolder("model_shared_migrate_cache")
        val full = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 300_000)
        val partDir = File(cacheDir, "shared-gguf-downloads").apply { mkdirs() }
        // Old name, no .part present: the rename must adopt it for resume.
        val legacyTmp = File(partDir, "${GgufTier.LITE.fileName}.tmp")
        legacyTmp.writeBytes(full.copyOfRange(0, full.size / 2))
        val manager = sharedManager(filesDir, cacheDir, rangeClient(full), full)
        manager.downloadShared(GgufTier.LITE)
        val terminal = awaitSharedTerminal(manager)
        assertTrue("Expected DoneShared, got $terminal", terminal is DownloadState.DoneShared)
        assertFalse(legacyTmp.exists())
    }

    // S6: cancel() during a held download leaves Cancelled state, installs
    // nothing, and the late response cannot resurrect it. Turn 4 race fix:
    // cancel() stops the engine runner synchronously and the engine's commit
    // is gated on the stop signal, so a held response arriving after cancel
    // can no longer copy + commit the file. The gate is released IMMEDIATELY
    // after cancel() below — with no suspension in between — so the test
    // reproduces the race shape: on the old code the async row pause had not
    // landed yet and the arriving response installed the file (line 791
    // failed 3/3 on #208); on the fixed code the synchronous stop has already
    // landed and nothing installs. The .part is deliberately NOT deleted
    // here: it is the resume state for the next attempt (LA-P2).
    @Test fun `cancel during a held download leaves Cancelled state and installs nothing`() {
        val filesDir = temporary.newFolder("model_cancel")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val modelsDir = File(filesDir, "models").apply { mkdirs() }
        val bytes = DownloadIntegrityTest.ggufBytes(version = 3, extraBytes = 8)
        val gate = CountDownLatch(1)
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = blockingClient(bytes, contentLength = bytes.size.toLong(), gate = gate),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { bytes.size.toLong() },
            expectedSha256ForTier = { sha256Hex(bytes) },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        // P12: the Downloading -> Cancelled transition as an ordered
        // stream. The post-sleep stability re-check below stays a .value
        // read — Turbine cannot assert "nothing changed" without a
        // timeout-based expectNoEvents, and the no-change is the point.
        runBlocking {
            manager.state.test {
                assertTrue(awaitItem() is DownloadState.Downloading)
                manager.cancel()
                // Release the held response at once: any suspension here
                // would give the async row pause time to land and hide
                // the race.
                gate.countDown()
                assertTrue(awaitItem() is DownloadState.Cancelled)
                cancelAndIgnoreRemainingEvents()
            }
        }
        // The held response has arrived: it must not resurrect the download.
        Thread.sleep(1000)
        assertTrue(manager.state.value is DownloadState.Cancelled)
        assertFalse(File(modelsDir, GgufTier.LITE.fileName).exists())
    }

    // Turn 4 race fix (regression): the same cancel-vs-held-response race,
    // with no sleep at all. The gate is released immediately after cancel()
    // (no suspension in between), and the test waits for the engine's row to
    // settle out of QUEUED/RUNNING instead of sleeping: the verdict then
    // depends on the ordering, not on a tuned delay. On the old code the row
    // settles COMPLETED and the file is installed; on the fixed code the
    // synchronous engine stop aborts the run, the row settles PAUSED, and the
    // state stays Cancelled with nothing installed. (A `.part` is kept only
    // if bytes were written before the pause landed; no `.part` assertion —
    // see the note at the end of the test.)
    // Precondition: the request must provably be in flight (arrived at the
    // interceptor, row RUNNING) before cancel() — cancelling on the
    // synchronously published Downloading state alone races the job's
    // startup, which is a different (narrower) race, not this one.
    @Test fun `cancel during a held download aborts the engine run instead of installing`() {
        val filesDir = temporary.newFolder("model_cancel_race")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val modelsDir = File(filesDir, "models").apply { mkdirs() }
        val bytes = DownloadIntegrityTest.ggufBytes(version = 3, extraBytes = 8)
        val gate = CountDownLatch(1)
        val arrived = CountDownLatch(1)
        val dao = FakeDownloadRecordDao()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                arrived.countDown()
                assertTrue(gate.await(10, TimeUnit.SECONDS))
                responseWithBytes(chain.request(), bytes, contentLength = bytes.size.toLong())
            }
            .build()
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(dao = dao),
            context = context,
            client = client,
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { bytes.size.toLong() },
            expectedSha256ForTier = { sha256Hex(bytes) },
        )
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        assertTrue(arrived.await(5, TimeUnit.SECONDS))
        runBlocking {
            withTimeout(30_000L) {
                dao.getAllDownloads().first { rows ->
                    rows.size == 1 && rows[0].status == DownloadStatus.RUNNING
                }
            }
        }
        manager.cancel()
        // No suspension between cancel() and the release: the async row
        // pause has had no chance to land — only the synchronous engine
        // stop (the fix) stands between the response and the install.
        gate.countDown()
        val settled = runBlocking {
            withTimeout(30_000L) {
                dao.getAllDownloads().first { rows ->
                    rows.isNotEmpty() && rows.all {
                        it.status != DownloadStatus.QUEUED && it.status != DownloadStatus.RUNNING
                    }
                }
            }
        }
        assertEquals(DownloadStatus.PAUSED, settled.single().status)
        assertTrue(manager.state.value is DownloadState.Cancelled)
        assertFalse(File(modelsDir, GgufTier.LITE.fileName).exists())
        // No `.part` assertion here on purpose: whether a part exists
        // depends on whether the engine reached write() before the pause
        // landed the row PAUSED (writeValidators then refuses a non-RUNNING
        // row and no bytes are ever written — nothing to resume, so no
        // part). Either outcome is correct; the invariants are the row
        // PAUSED, the state Cancelled, and nothing installed.
    }

    // C2-B19 (LA-m9): cancel() during a held download records the
    // cooperative-cancel latency (request to in-flight job actually
    // ending) instead of leaving it unmeasured. The Cancelled state
    // still publishes and nothing installs.
    @Test fun `cancel during a held download records the cancel latency`() {
        val filesDir = temporary.newFolder("model_cancel_latency")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        File(filesDir, "models").apply { mkdirs() }
        val bytes = DownloadIntegrityTest.ggufBytes(version = 3, extraBytes = 8)
        val gate = CountDownLatch(1)
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(),
            context = context,
            client = blockingClient(bytes, contentLength = bytes.size.toLong(), gate = gate),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { bytes.size.toLong() },
            expectedSha256ForTier = { sha256Hex(bytes) },
        )
        assertEquals(-1L, manager.lastCancelLatencyMs)
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        runBlocking {
            manager.state.test {
                assertTrue(awaitItem() is DownloadState.Downloading)
                manager.cancel()
                assertTrue(awaitItem() is DownloadState.Cancelled)
                cancelAndIgnoreRemainingEvents()
            }
        }
        gate.countDown()
        Thread.sleep(1000)
        assertTrue(manager.state.value is DownloadState.Cancelled)
        assertTrue("Expected a measured cancel latency, got ${manager.lastCancelLatencyMs}", manager.lastCancelLatencyMs >= 0L)
        assertFalse(File(filesDir, "models/${GgufTier.LITE.fileName}").exists())
    }

    // Q5: the stuck-download watchdog fires on launch for a QUEUED row with
    // no runner anywhere past the give-up — it fails with the stuck error
    // instead of spinning forever on a download that will never start.
    @Test fun `stuck QUEUED row with no runner fails on launch instead of spinning forever`() {
        val filesDir = temporary.newFolder("model_stuck_watchdog")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val modelsDir = File(filesDir, "models").apply { mkdirs() }
        val dao = FakeDownloadRecordDao()
        runBlocking {
            dao.insertDownload(
                DownloadRecord(
                    id = "stuck-1",
                    url = GgufTier.LITE.url,
                    destination = File(modelsDir, GgufTier.LITE.fileName).absolutePath,
                    kind = DownloadRecord.KIND_MODEL,
                    label = GgufTier.LITE.label,
                    ownerKey = GgufTier.LITE.name,
                    totalBytes = 1000L,
                    downloadedBytes = 0L,
                    status = DownloadStatus.QUEUED,
                    priority = 0,
                    networkType = DownloadNetworkType.ANY,
                    createdAt = 0L, // ancient: far past the watchdog give-up
                ),
            )
        }
        val manager = ModelDownloadManager(
            engineHostFactory = testEngineHostFactory(dao = dao),
            context = context,
            client = mockClient(ByteArray(0), contentLength = 0L),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { 1000L },
            expectedSha256ForTier = { null },
        )
        val terminal = awaitTerminal(manager)
        assertTrue("Expected Failed, got $terminal", terminal is DownloadState.Failed)
        assertTrue((terminal as DownloadState.Failed).message.contains("stuck"))
    }

    // Q5 double-notification guard, completion side: the row is deleted
    // after a successful install, so a second launch finds nothing left
    // to complete and must not notify again.
    @Test fun `a completed download is not notified again on a second launch`() {
        val filesDir = temporary.newFolder("model_double_notify")
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val full = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        val dao = FakeDownloadRecordDao()
        val factory = testEngineHostFactory(dao = dao)
        val first = ModelDownloadManager(
            engineHostFactory = factory,
            context = context,
            client = mockClient(full, contentLength = full.size.toLong()),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { full.size.toLong() },
            expectedSha256ForTier = { sha256Hex(full) },
        )
        first.download(GgufTier.LITE, requiredFreeMb = 1)
        assertTrue(awaitTerminal(first) is DownloadState.Done)
        // The row is gone after the install — there is nothing left to
        // complete a second time.
        runBlocking { assertTrue(dao.getAllDownloads().first().isEmpty()) }
        val second = ModelDownloadManager(
            engineHostFactory = factory,
            context = context,
            client = mockClient(full, contentLength = full.size.toLong()),
            freeStorageMb = { 10_000L },
            expectedBytesForTier = { full.size.toLong() },
            expectedSha256ForTier = { sha256Hex(full) },
        )
        runBlocking {
            delay(500)
            assertEquals(DownloadState.Idle, second.state.value)
        }
    }
}
