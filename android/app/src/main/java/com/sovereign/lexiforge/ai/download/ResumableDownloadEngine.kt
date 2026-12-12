// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): adapted from PocketPal AI's download package
// (github.com/a-ghorbani/pocketpal-ai @ f83a909, MIT License,
// Copyright (c) 2024 Asghar Ghorbani) — DownloadEngine.kt.
// The transport loop (adopt / Range+If-Range resume / 416 / restart-on-remote-
// change / exponential backoff / stall give-up / commit) is PocketPal's design.
// LexiForge adaptations — these are deliberate deviations, not omissions:
//  1. SHA-256 VERIFICATION ADDED (PocketPal has none, proven by grep).
//     The engine streams every byte through a [DownloadSink]; the default sink
//     accumulates the streaming SHA-256 (seeded from the resumed prefix, so a
//     resume is verified end-to-end with no second full-file pass — the
//     SW-k3 shape ModelDownloadManager already used) and verifies it plus the
//     GGUF header on the `.part` BEFORE commit. Nothing installs unverified:
//     a failed verify deletes the part. Adopted in-place files are verified
//     too (PocketPal's adopt() completes on length alone — LexiForge does not).
//  2. The expected size is a CATALOG PIN, not server-supplied. On restart
//     after a remote change the pin is KEPT (PocketPal resets totalBytes to 0):
//     a 200 whose Content-Length disagrees with the pin fails fast with
//     SIZE_MISMATCH instead of downloading a whole changed file.
//  3. No `x-linked-size` redirect header: LexiForge pins sizes in its catalog;
//     the server never supplies the expected size.
//  4. No android.util.Log: the engine is pure-JVM-testable (Log throws in
//     plain unit tests). Observability is the Room row (progress / error).
//  5. No global singleton: the host builds engines explicitly (testable).
//  6. `now` / `sleep` are injectable (fake clock in tests); the transfer runs
//     directly in the caller's coroutine (no Dispatchers.IO hop), so
//     runTest virtual time controls backoff/stall sleeps.
//  7. HTML content-type rejection on 200 is KEPT (an error page must never
//     install as a model/lexicon).
//  8. adopt() never mutates a mismatched destination file (see adopt()):
//     PocketPal's rename-to-`.part` / delete assumed a downloads-dir file,
//     but LexiForge's model destination IS the installed model — the old
//     adopt renamed it aside and a failed download then deleted it.

package com.sovereign.lexiforge.ai.download

import com.sovereign.lexiforge.data.lexicon.DownloadIntegrity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Receives the bytes of one download run, for verification.
 * The engine calls [onPrefix] once for a resumed prefix (before the tail is
 * written) and [onChunk] for every chunk written; [verify] runs on the
 * finished `.part` before commit and must throw on any failure.
 */
interface DownloadSink {
    fun onPrefix(bytes: ByteArray, offset: Int, length: Int) {}
    fun onChunk(bytes: ByteArray, offset: Int, length: Int) {}
    fun verify(file: File) {}
    fun reset() {}
}

/**
 * Default sink: streaming SHA-256 + GGUF header check (LexiForge D4).
 * The digest is fed by [onPrefix]/[onChunk]; [verify] uses the streamed
 * digest when it covers the whole file, and falls back to a full-file
 * re-read ([DownloadIntegrity.requireSha256]) when it does not — which is
 * the adopt path, where no bytes flowed through the engine.
 */
class Sha256DownloadSink(
    private val expectedSha256: String?,
    private val expectedBytes: Long,
    private val checkGguf: Boolean,
) : DownloadSink {
    private var streaming: DownloadIntegrity.StreamingSha256? =
        expectedSha256?.let { DownloadIntegrity.StreamingSha256() }
    private var fedBytes = 0L

    override fun onPrefix(bytes: ByteArray, offset: Int, length: Int) {
        streaming?.update(bytes, offset, length)
        fedBytes += length
    }

    override fun onChunk(bytes: ByteArray, offset: Int, length: Int) {
        streaming?.update(bytes, offset, length)
        fedBytes += length
    }

    override fun verify(file: File) {
        val sha = expectedSha256
        if (sha != null) {
            if (fedBytes == file.length() && file.length() > 0L) {
                streaming?.requireHex(sha)
            } else {
                DownloadIntegrity.requireSha256(file, sha)
            }
        }
        if (checkGguf) DownloadIntegrity.validateGguf(file, expectedBytes)
    }

    override fun reset() {
        streaming = expectedSha256?.let { DownloadIntegrity.StreamingSha256() }
        fedBytes = 0L
    }
}

/** Thrown when the disk cannot hold the rest of a download (LA-P2, LA-m7). The `.part` prefix is intact, so the failure keeps it for resume. */
class DiskFullDuringDownload(message: String) : Exception(message)

class ResumableDownloadEngine(
    private val dao: DownloadRecordDao,
    private val runs: DownloadRuns,
    private val client: OkHttpClient,
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val now: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val openPart: (File, Boolean) -> OutputStream = { file, append -> FileOutputStream(file, append) },
    private val sinkFactory: (DownloadRecord) -> DownloadSink = { row ->
        Sha256DownloadSink(
            expectedSha256 = row.expectedSha256,
            expectedBytes = row.totalBytes,
            checkGguf = row.destination.endsWith(".gguf", ignoreCase = true),
        )
    },
    /**
     * Disk-full guard (LA-m7, carried from ModelDownloadManager): called with
     * the part file, bytes written, and expected total whenever [written]
     * crosses the next [spaceCheckIntervalBytes] boundary. Throw
     * [DiskFullDuringDownload] to fail the run — the part is KEPT for resume.
     * Null disables the mid-download check (the pre-flight free-space gate
     * still applies in the managers). Production passes
     * [defaultSpaceGuard]; tests pass a fake.
     */
    private val spaceGuard: ((part: File, written: Long, total: Long) -> Unit)? = null,
    private val spaceCheckIntervalBytes: Long = DEFAULT_SPACE_CHECK_INTERVAL_BYTES,
) {
    enum class Outcome { RESCHEDULE, DONE }

    private sealed interface End {
        data object Completed : End
        data object Superseded : End
        data object Stopped : End
        data class Failed(val error: String) : End
        data class GaveUp(val wroteBytes: Boolean) : End
    }

    private sealed interface Attempt {
        data class Finished(val end: End) : Attempt
        data object Transient : Attempt
        data object Restart : Attempt
    }

    suspend fun run(
        downloadId: String,
        signal: StopSignal,
        progressIntervalMs: Long,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Outcome {
        val destination = dao.getDownload(downloadId)?.destination ?: return Outcome.DONE
        return runs.withDestinationLock(destination) {
            if (dao.casStatus(downloadId, ENTRY_STATES, DownloadStatus.RUNNING) == 0) {
                return@withDestinationLock Outcome.DONE
            }
            val row = dao.getDownload(downloadId) ?: return@withDestinationLock Outcome.DONE
            val transfer = Transfer(row, signal, progressIntervalMs, onProgress)
            try {
                val end = transfer.run()
                withContext(NonCancellable) { finish(row, signal, end) }
            } catch (e: CancellationException) {
                signal.stop(user = false)
                withContext(NonCancellable) {
                    finish(row, signal, End.Stopped)
                }
                throw e
            }
        }
    }

    private suspend fun finish(row: DownloadRecord, signal: StopSignal, end: End): Outcome {
        val id = row.id
        fun keptBytes() = File(row.destination + PART_SUFFIX).let { if (it.exists()) it.length() else 0 }
        return when (end) {
            End.Completed -> {
                dao.casStatus(id, RUNNING, DownloadStatus.COMPLETED)
                Outcome.DONE
            }
            End.Superseded -> {
                dao.casStatus(id, RUNNING, DownloadStatus.CANCELLED)
                Outcome.DONE
            }
            End.Stopped -> if (signal.userStop) {
                dao.fail(id, STOPPED_ERROR, keptBytes())
                Outcome.DONE
            } else if (dao.casStatus(id, RUNNING, DownloadStatus.QUEUED) == 1) {
                Outcome.RESCHEDULE
            } else {
                Outcome.DONE
            }
            is End.Failed -> {
                dao.fail(id, end.error, keptBytes())
                Outcome.DONE
            }
            is End.GaveUp -> {
                val stalledRuns = if (end.wroteBytes) 0 else row.stalledRuns + 1
                if (stalledRuns >= DownloadRetryPolicy.MAX_STALLED_RUNS) {
                    dao.fail(id, DownloadRetryPolicy.STALLED_ERROR, keptBytes(), stalledRuns)
                    Outcome.DONE
                } else if (dao.endTransientRun(id, stalledRuns, DownloadStatus.QUEUED) == 1) {
                    Outcome.RESCHEDULE
                } else {
                    Outcome.DONE
                }
            }
        }
    }

    private inner class Transfer(
        private val row: DownloadRecord,
        private val signal: StopSignal,
        private val progressIntervalMs: Long,
        private val onProgress: (Long, Long) -> Unit,
    ) {
        private val file = File(row.destination)
        private val part = File(row.destination + PART_SUFFIX)
        private var etag = row.etag
        private var totalBytes = row.totalBytes
        private var lastByteAt = now()
        private var bytesWritten = 0L
        private val sink = sinkFactory(row)
        private var nextSpaceCheckAt = spaceCheckIntervalBytes

        suspend fun run(): End {
            adopt()?.let { return it }
            // Seed the streaming digest with the resumed prefix, so the final
            // hash covers the whole file, not just the tail (SW-k3 shape).
            val prefixLength = if (part.exists()) part.length() else 0L
            if (prefixLength > 0L) {
                try {
                    part.inputStream().use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            sink.onPrefix(buffer, 0, read)
                        }
                    }
                } catch (_: Exception) {
                    part.delete()
                    return End.Failed("Could not read resumed download")
                }
            }
            var restarted = false
            var transientFailures = 0
            var bytesAtLastFailure = 0L
            while (true) {
                if (signal.stopped) return End.Stopped
                when (val attempt = attempt(if (part.exists()) part.length() else 0L)) {
                    is Attempt.Finished -> return if (attempt.end == End.Completed) commit() else attempt.end
                    Attempt.Restart -> {
                        part.delete()
                        sink.reset()
                        if (restarted) return End.Failed(DownloadRetryPolicy.REMOTE_CHANGED_ERROR)
                        restarted = true
                        etag = null
                        // LexiForge deviation from PocketPal: the expected size is a
                        // catalog pin, not server-supplied — keep it. A 200 whose
                        // Content-Length disagrees with the pin fails fast below.
                    }
                    Attempt.Transient -> {
                        if (bytesWritten > bytesAtLastFailure) transientFailures = 0
                        bytesAtLastFailure = bytesWritten
                        if (DownloadRetryPolicy.shouldGiveUp(lastByteAt, now())) {
                            return End.GaveUp(bytesWritten > 0)
                        }
                        sleepUnlessStopped(DownloadRetryPolicy.backoffMs(transientFailures))
                        transientFailures++
                    }
                }
            }
        }

        /** Adopt an in-place file as the resume base — or complete from it when it already matches the pin. Unlike PocketPal, adoption VERIFIES: length alone never completes a download in LexiForge. And unlike PocketPal, adoption NEVER mutates a mismatched destination file: PocketPal's destination is a downloads-dir file, but LexiForge's model destination IS the installed model — renaming a partial there to the `.part` (or deleting a full-length file that fails verification) destroys the installed model whenever the download then fails. A mismatched file is simply left alone: the engine downloads fresh to the `.part`, and the commit replaces the destination only after verification. */
        private suspend fun adopt(): End? {
            // Durable-stop gate: a runner that registered after the user's
            // cancel starts stopped (DownloadRuns.register), and the copy
            // loop honours that at its head — adopt must too, or a complete
            // pre-existing file would commit ("adopted") after the cancel.
            if (signal.stopped) return End.Stopped
            if (part.exists() || !file.exists()) return null
            val newerCompleted = dao.byDestination(row.destination).any {
                it.id != row.id && it.status == DownloadStatus.COMPLETED && it.createdAt > row.createdAt
            }
            if (newerCompleted) return End.Superseded
            // No pin: the file cannot be verified as our download — leave
            // it and download fresh. The commit replaces it on success.
            if (row.totalBytes <= 0) return null
            if (file.length() == row.totalBytes) {
                try {
                    sink.verify(file)
                } catch (e: Exception) {
                    // Not our download (e.g. an installed model of another
                    // version): leave it alone and download fresh — the
                    // commit replaces it only after verification.
                    return null
                }
                dao.writeProgress(row.id, row.totalBytes, row.totalBytes)
                return End.Completed
            }
            // A partial at the destination is not our resume state
            // (partials live in the `.part` file): leave it and download
            // fresh. The commit replaces it with the verified download.
            return null
        }

        private suspend fun attempt(offset: Long): Attempt {
            val call = client.newCall(request(offset))
            signal.call = call
            if (signal.stopped) call.cancel()
            return try {
                call.execute().use { respond(it, offset) }
            } catch (e: SSLPeerUnverifiedException) {
                Attempt.Finished(if (signal.stopped) End.Stopped else End.Failed(e.message ?: "TLS peer not verified"))
            } catch (e: IOException) {
                if (signal.stopped) {
                    Attempt.Finished(End.Stopped)
                } else {
                    Attempt.Transient
                }
            } finally {
                signal.call = null
            }
        }

        private fun request(offset: Long): Request =
            Request.Builder()
                .url(row.url)
                .header("User-Agent", userAgent)
                .apply {
                    row.authToken?.let { header("Authorization", "Bearer $it") }
                    if (offset > 0) {
                        header("Range", "bytes=$offset-")
                        etag?.let { header("If-Range", it) }
                    }
                }
                .build()

        private suspend fun respond(response: Response, offset: Long): Attempt {
            val code = response.code
            return when {
                code == 200 -> {
                    if (isHtml(response)) {
                        return Attempt.Finished(End.Failed(DownloadRetryPolicy.NOT_MODEL_ERROR))
                    }
                    val declaredSize = response.body?.contentLength() ?: -1
                    // The catalog pin wins: a mismatched Content-Length is a hard
                    // failure, never a new expected size supplied by the server.
                    // Verification failure: the part is untrusted, delete it.
                    if (totalBytes > 0 && declaredSize > 0 && declaredSize != totalBytes) {
                        part.delete()
                        return Attempt.Finished(End.Failed(DownloadRetryPolicy.SIZE_MISMATCH_ERROR))
                    }
                    etag = DownloadRetryPolicy.strongEtag(response.header("ETag"))
                    if (totalBytes <= 0) totalBytes = declaredSize.takeIf { it > 0 } ?: 0
                    if (dao.writeValidators(row.id, etag, totalBytes, 0) == 0) return Attempt.Finished(End.Stopped)
                    // The server ignored Range and answered 200: restart from
                    // zero. The stale prefix is truncated by write(), so the
                    // digest must forget it too — otherwise the streamed hash
                    // covers bytes that are no longer in the file.
                    if (offset > 0) sink.reset()
                    write(response, append = false, start = 0)
                }
                code == 206 -> {
                    // LexiForge deviation from PocketPal: a Content-Range
                    // start/total mismatch FAILS FAST (delete the part) instead
                    // of restarting — pinned by ModelDownloadManagerTest
                    // ("Content-Range mismatch deletes the part"). Only a
                    // strong-ETag change (the remote file was replaced under
                    // us) restarts, once; a second change is REMOTE_CHANGED.
                    val responseEtag = DownloadRetryPolicy.strongEtag(response.header("ETag"))
                    if (etag != null && responseEtag != null && responseEtag != etag) return Attempt.Restart
                    try {
                        DownloadRetryPolicy.validateContentRange(response.header("Content-Range"), offset, totalBytes)
                    } catch (e: IllegalArgumentException) {
                        part.delete()
                        return Attempt.Finished(End.Failed(e.message ?: "Content-Range mismatch"))
                    }
                    val (_, total) = DownloadRetryPolicy.parseContentRange(response.header("Content-Range")) ?: (0L to 0L)
                    if ((etag == null && responseEtag != null) || (totalBytes <= 0 && total > 0)) {
                        etag = etag ?: responseEtag
                        if (totalBytes <= 0) totalBytes = total
                        if (dao.writeValidators(row.id, etag, totalBytes, offset) == 0) return Attempt.Finished(End.Stopped)
                    }
                    write(response, append = true, start = offset)
                }
                code == 416 -> {
                    val total = DownloadRetryPolicy.unsatisfiedRangeTotal(response.header("Content-Range"))
                    when (DownloadRetryPolicy.decide416(offset, totalBytes, total)) {
                        DownloadRetryPolicy.RangeUnsatisfiable.Complete -> {
                            totalBytes = offset
                            Attempt.Finished(End.Completed)
                        }
                        DownloadRetryPolicy.RangeUnsatisfiable.RestartFromZero -> Attempt.Restart
                    }
                }
                DownloadRetryPolicy.isTransient(code) -> Attempt.Transient
                DownloadRetryPolicy.isFatalClientError(code) -> Attempt.Finished(End.Failed("Client error: $code"))
                else -> Attempt.Finished(End.Failed("Unexpected response: $code"))
            }
        }

        private suspend fun write(response: Response, append: Boolean, start: Long): Attempt {
            val body = response.body ?: return Attempt.Transient
            file.parentFile?.mkdirs()
            nextSpaceCheckAt = start + spaceCheckIntervalBytes
            val raw = try {
                openPart(part, append)
            } catch (e: IOException) {
                return Attempt.Finished(End.Failed(storageError(e)))
            }
            val out = BufferedOutputStream(raw, BUFFER_SIZE)
            return try {
                val attempt = copy(body.byteStream(), out, start)
                if (attempt == Attempt.Finished(End.Completed)) storage { out.close() } else closeKeepingBytes(out, raw)
                attempt
            } catch (e: StorageFailure) {
                closeQuietly(raw)
                Attempt.Finished(End.Failed(storageError(e.error)))
            } catch (e: Throwable) {
                closeKeepingBytes(out, raw)
                throw e
            }
        }

        private suspend fun copy(input: InputStream, out: OutputStream, start: Long): Attempt {
            var written = start
            var lastProgressAt = now()
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                storage { out.write(buffer, 0, read) }
                sink.onChunk(buffer, 0, read)
                written += read
                bytesWritten += read
                lastByteAt = now()
                if (spaceGuard != null && written >= nextSpaceCheckAt) {
                    try {
                        spaceGuard(part, written, totalBytes)
                    } catch (e: DiskFullDuringDownload) {
                        // Disk-full keeps the prefix for resume (LA-m7): the
                        // run fails, the part stays.
                        return Attempt.Finished(End.Failed(e.message ?: "Disk filled during download"))
                    }
                    nextSpaceCheckAt = written + spaceCheckIntervalBytes
                }
                if (signal.stopped) return Attempt.Finished(End.Stopped)
                if (lastByteAt - lastProgressAt >= progressIntervalMs) {
                    lastProgressAt = lastByteAt
                    storage { out.flush() }
                    if (dao.writeProgress(row.id, written, totalBytes) == 0) return Attempt.Finished(End.Stopped)
                    onProgress(written, totalBytes)
                }
            }
            return Attempt.Finished(End.Completed)
        }

        /**
         * Commit: size check, then the sink's pre-commit verification on the `.part`, then rename into place.
         * A failed verify deletes the part — an unverified file never installs.
         *
         * Cancel gate (Turn 4 race fix): the copy loop checks [signal.stopped] after each chunk, but a stop
         * that lands after the last chunk's check — or while the file is being verified — must still not
         * install. The signal is checked here, before any install step, and again immediately before the
         * rename, so a download cancelled at any point up to the rename never commits. [End.Stopped] with a
         * non-user stop re-queues the row (the manager's async pause/cancel then moves it to
         * PAUSED/CANCELLED); the `.part` is kept either way.
         */
        private suspend fun commit(): End {
            if (signal.stopped) return End.Stopped
            val length = part.length()
            if (dao.writeProgress(row.id, length, totalBytes) == 0) return End.Stopped
            onProgress(length, totalBytes)
            if (totalBytes > 0 && length != totalBytes) {
                part.delete()
                return End.Failed(DownloadRetryPolicy.SIZE_MISMATCH_ERROR)
            }
            try {
                sink.verify(part)
            } catch (e: Exception) {
                part.delete()
                return End.Failed(e.message ?: "Verification failed")
            }
            if (signal.stopped) return End.Stopped
            try {
                moveReplacing(part, file)
            } catch (_: IOException) {
                return End.Failed("Could not move the finished download into place")
            }
            // Move-window recheck: a stop that lands during the move itself
            // must not leave the verified file installed under a row the
            // async pause/cancel is about to move to PAUSED/CANCELLED.
            // Remove the just-moved destination and report Stopped; the
            // next explicit start re-downloads (or re-adopts a surviving
            // pre-existing file, which adopt() never mutated before commit).
            if (signal.stopped) {
                file.delete()
                return End.Stopped
            }
            return End.Completed
        }

        // REPLACE_EXISTING atomic move (same shape as
        // LexiconRepository.moveAtomically): plain renameTo returns false
        // whenever the destination already exists on Windows, which left a
        // pre-existing bad/partial destination in place instead of replacing
        // it with the verified download.
        private fun moveReplacing(source: File, target: File) {
            try {
                Files.move(
                    source.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }

        private suspend fun sleepUnlessStopped(durationMs: Long) {
            var remaining = durationMs
            while (remaining > 0 && !signal.stopped) {
                val step = minOf(remaining, SLEEP_STEP_MS)
                sleep(step)
                remaining -= step
            }
        }
    }

    private fun isHtml(response: Response): Boolean =
        response.body?.contentType()?.let { it.type == "text" && it.subtype == "html" } == true

    private fun storageError(e: IOException) = "Could not write the download: ${e.message}"

    private class StorageFailure(val error: IOException) : Exception(error)

    private inline fun <T> storage(block: () -> T): T =
        try {
            block()
        } catch (e: IOException) {
            throw StorageFailure(e)
        }

    private fun closeKeepingBytes(out: OutputStream, raw: OutputStream) {
        try {
            out.close()
        } catch (e: IOException) {
            closeQuietly(raw)
        }
    }

    private fun closeQuietly(raw: OutputStream) {
        try {
            raw.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        const val PART_SUFFIX = ".part"
        const val STOPPED_ERROR = "Download stopped"
        const val DEFAULT_USER_AGENT = "LexiForge (com.sovereign.lexiforge)"
        const val DEFAULT_SPACE_CHECK_INTERVAL_BYTES = 256L * 1024 * 1024
        private const val SLEEP_STEP_MS = 250L
        private const val BUFFER_SIZE = 64 * 1024
        private val ENTRY_STATES = listOf(DownloadStatus.QUEUED.name, DownloadStatus.RUNNING.name)
        private val RUNNING = listOf(DownloadStatus.RUNNING.name)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()

        /** Production space guard (LA-m7): fail fast when the disk cannot hold the rest of the file. */
        fun defaultSpaceGuard(part: File, written: Long, total: Long) {
            val remaining = total - written
            if (remaining <= 0L) return
            val freeBytes = part.parentFile?.usableSpace ?: 0L
            if (freeBytes < remaining) {
                throw DiskFullDuringDownload(
                    "Disk filled during download: only ${freeBytes / 1_048_576L} MB free, " +
                        "${remaining / 1_048_576L} MB still to download.",
                )
            }
        }
    }
}
