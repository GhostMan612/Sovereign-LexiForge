// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import com.sovereign.lexiforge.data.lexicon.DownloadIntegrity
import com.sovereign.lexiforge.data.lexicon.DownloadIntegrityTest
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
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

    private fun awaitTerminal(manager: ModelDownloadManager): DownloadState = runBlocking {
        withTimeout(5_000L) {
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
            context = context,
            client = blockingClient(valid, valid.size.toLong(), gate),
            freeStorageMb = { freeMb.get() },
            expectedBytesForTier = { valid.size.toLong() },
            expectedSha256ForTier = { sha256Hex(valid) },
        )
    }

    private fun awaitDownloading(manager: ModelDownloadManager) = runBlocking {
        withTimeout(5_000L) { manager.state.first { it is DownloadState.Downloading } }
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

    @Test fun `deleting the in-flight target cancels it and stays Cancelled, not Idle`() {
        val filesDir = temporary.newFolder("model_delete_inflight")
        val valid = DownloadIntegrityTest.ggufBytes(version = 3, tensorCount = 5L, kvCount = 9L, extraBytes = 40)
        val gate = CountDownLatch(1)
        val manager = inFlightManager(filesDir, valid, gate, AtomicLong(10_000L))
        manager.download(GgufTier.LITE, requiredFreeMb = 1)
        awaitDownloading(manager)

        // The target file was never installed (only a .tmp exists), so
        // delete() correctly reports false for the removal — the point here
        // is the cancellation, not the return value.
        manager.delete(GgufTier.LITE.fileName)
        assertTrue(manager.state.value is DownloadState.Cancelled)

        gate.countDown()
        // Let the cancelled call settle; the state must not flip to Idle/Done.
        repeat(10) {
            assertTrue(manager.state.value is DownloadState.Cancelled)
            Thread.sleep(50)
        }
        assertFalse(File(filesDir, "models/${GgufTier.LITE.fileName}").exists())
    }
}
