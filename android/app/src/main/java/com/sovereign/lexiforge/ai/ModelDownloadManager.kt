// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import android.net.ConnectivityManager
import com.sovereign.lexiforge.ai.HttpClients
import com.sovereign.lexiforge.data.lexicon.DownloadIntegrity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Downloading(val tier: GgufTier, val bytes: Long, val total: Long) : DownloadState
    data class Done(val file: File) : DownloadState
    /** A download that landed in the shared folder (spec §7) — there is no java.io.File for it. */
    data class DoneShared(val fileName: String) : DownloadState
    data object Cancelled : DownloadState
    data class Failed(val message: String) : DownloadState
    /**
     * LA-P2 (LA-m6): the download is paused on a metered connection until
     * the user confirms. See [ModelDownloadManager.confirmMeteredDownload].
     */
    data class MeteredConfirmationRequired(val tier: GgufTier) : DownloadState
}

/** Thrown when the disk cannot hold the rest of a download (LA-P2, LA-m7). The `.part` prefix is intact, so the failure keeps it for resume. */
private class DiskFullDuringDownload(message: String) : Exception(message)

/**
 * Streaming GGUF downloader with progress, cancel, atomic install and delete.
 *
 * LA-P2 (Pack 8 resumable download): both paths ([download] and
 * [downloadShared]) resume from a deterministic `<fileName>.part` sibling
 * via HTTP `Range` (206 append, 200 restarts cleanly, `Content-Range`
 * validated when present), verify the streaming SHA-256 against the
 * catalog pin (SE-P1) with no second full-file pass, require 2× the
 * model size MB free before starting (spec §7 D6 gate — temp download
 * + copy into the shared folder), re-check free space every 256 MB
 * written, and prompt before starting on a metered connection. Failure
 * contract: cancel / transport failure / disk-full keeps the `.part`
 * for resume; verification failure (length / SHA-256 / GGUF header /
 * Content-Length / Content-Range) deletes it — a prefix that fails
 * verification is untrusted as a resume base.
 */
class ModelDownloadManager internal constructor(
    private val context: Context,
    private val client: OkHttpClient = HttpClients.model(),
    private val freeStorageMb: (File) -> Long = DeviceSpecInspector::freeStorageMb,
    private val expectedBytesForTier: (GgufTier) -> Long = { it.expectedBytes },
    private val expectedSha256ForTier: (GgufTier) -> String? = { it.expectedSha256 },
    /** When set, [downloadShared] installs into the shared folder instead of the legacy private dir. */
    private val sharedStore: SharedGgufStore? = null,
    /**
     * R6: synchronous connectivity pre-flight (see [ConnectivityObserver.isOnlineNow]).
     * Fails fast offline instead of paying the 30 s connect timeout. Defaults
     * to ungated so existing callers/tests that inject their own client keep
     * working; the app wires the real observer.
     */
    private val connectivityCheck: () -> Boolean = { true },
    /** LA-P2 (LA-m6): true when the active network is metered. Defaults to the real ConnectivityManager check. */
    private val isNetworkMetered: () -> Boolean = { defaultMeteredCheck(context) },
    /** LA-P2 (LA-m7): free space is re-checked after every interval written. */
    private val spaceCheckIntervalBytes: Long = 256L * 1024 * 1024,
) {
    constructor(context: Context) : this(context, HttpClients.model())

    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    @Volatile private var currentCall: Call? = null
    @Volatile private var currentTargetName: String? = null

    /** Tier confirmed on a metered connection, consumed by the next [download]/[downloadShared] start. */
    @Volatile private var meteredConfirmedTier: GgufTier? = null

    val modelDir: File get() = File(context.filesDir, "models").apply { mkdirs() }

    init {
        // A .tmp left behind means a previous process died mid-download
        // under the old random-suffix scheme; it is never resumable, so
        // sweep it. A .part is NEVER swept: it is the resume state (LA-P2),
        // and the end-to-end streaming SHA-256 makes a stale prefix safe —
        // it fails verification and is deleted instead of installing.
        modelDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".tmp", ignoreCase = true) }
            ?.forEach { it.delete() }
    }

    // Restored 2026-12-04: PR-A (m2) deleted this as dead at 581c27a, but PR-G
    // (#16, merged first) wires it into the splash readiness gate
    // (SplashOverlay.checkSplashReadiness). It is the live path for listing
    // installed GGUF models; do not delete without rewiring that call site.
    fun installedModels(): List<Pair<String, Long>> =
        modelDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("gguf", ignoreCase = true) }
            ?.map { it.name to it.length() }
            ?.sortedBy { it.first }
            ?: emptyList()

    @Synchronized
    fun download(tier: GgufTier, requiredFreeMb: Long = requiredFreeMbFor(tier)) {
        // R6: fail fast offline (SW-j10 shape: only publish when no download
        // is in flight, so a rejected second download never clobbers the
        // first one's Downloading state).
        if (!connectivityCheck()) {
            if (currentCall == null) {
                _state.value = DownloadState.Failed(
                    "You're offline. Check your connection and try the download again.",
                )
            }
            return
        }
        val freeMb = freeStorageMb(context.filesDir)
        if (freeMb < requiredFreeMb) {
            // Only publish the failure when no download is in flight: a
            // rejected second download must not clobber the first one's
            // Downloading state (SW-j10). The in-flight download is untouched.
            if (currentCall == null) {
                _state.value = DownloadState.Failed(
                    "Need ${requiredFreeMb} MB free for ${tier.label}; only ${freeMb} MB available.",
                )
            }
            return
        }
        if (!meteredGate(tier)) return
        currentCall?.cancel()
        currentCall = null
        // LA-P2: deterministic `.part` sibling — the resume state. A `.part`
        // left by a cancelled download (or a killed process) resumes from
        // its length; a stale one at/past the expected size restarts from
        // zero. Note the narrow race: cancelling an in-flight download for
        // the same tier interrupts its read promptly, but a write already
        // issued may land after resolveResume measures the length. The
        // outcome is at worst a failed attempt (length/SHA gate deletes the
        // part); a corrupt install is impossible.
        val part = File(modelDir, "${tier.fileName}.part")
        val target = File(modelDir, tier.fileName)
        val tierBytes = expectedBytesForTier(tier)
        val resumeFrom = resolveResume(part, tierBytes)
        currentTargetName = tier.fileName
        _state.value = DownloadState.Downloading(tier, resumeFrom, tierBytes)

        val requestBuilder = Request.Builder().url(tier.url).header("Accept-Encoding", "identity")
        if (resumeFrom > 0L) requestBuilder.header("Range", "bytes=$resumeFrom-")
        val call = client.newCall(requestBuilder.get().build())
        currentCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: java.io.IOException) {
                // Transport failure: keep the .part — the next attempt resumes from it.
                if (!call.isCanceled()) publish(call, DownloadState.Failed(error.message ?: "download failed"))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    var startOffset = resumeFrom
                    // The server may ignore Range and answer 200: restart
                    // from zero instead of appending a full body after a
                    // prefix (that would corrupt the file and the hash).
                    if (startOffset > 0L && it.code != 206) {
                        part.delete()
                        startOffset = 0L
                    }
                    if (startOffset > 0L && it.code == 206) {
                        try {
                            validateContentRange(it.header("Content-Range"), startOffset, tierBytes)
                        } catch (e: IllegalArgumentException) {
                            part.delete()
                            publish(call, DownloadState.Failed(e.message ?: "Content-Range mismatch"))
                            return
                        }
                    }
                    if (!it.isSuccessful) {
                        if (startOffset == 0L) part.delete()
                        publish(call, DownloadState.Failed("HTTP ${it.code}"))
                        return
                    }
                    val body = it.body ?: run {
                        if (startOffset == 0L) part.delete()
                        publish(call, DownloadState.Failed("empty response"))
                        return
                    }
                    val declaredLength = body.contentLength()
                    val expectedRemaining = tierBytes - startOffset
                    // The pin wins: a mismatched Content-Length is a hard failure,
                    // never a new expected size supplied by the server itself.
                    if (declaredLength > 0L && declaredLength != expectedRemaining) {
                        part.delete()
                        publish(call, DownloadState.Failed("Unexpected Content-Length: $declaredLength, expected $expectedRemaining"))
                        return
                    }
                    // SW-k3: accumulate the SHA-256 as bytes are written, so
                    // verification needs no second full-file re-read.
                    val expectedSha = expectedSha256ForTier(tier)
                    val streamingSha = expectedSha?.let { DownloadIntegrity.StreamingSha256() }
                    // Seed the streaming digest with the resumed prefix so
                    // the final hash covers the whole file, not just the tail.
                    if (startOffset > 0L) {
                        try {
                            part.inputStream().use { input ->
                                val buffer = ByteArray(128 * 1024)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    streamingSha?.update(buffer, 0, read)
                                }
                            }
                        } catch (_: Exception) {
                            part.delete()
                            publish(call, DownloadState.Failed("Could not read resumed download"))
                            return
                        }
                    }
                    val buffer = ByteArray(128 * 1024)
                    var copied = startOffset
                    var nextSpaceCheckAt = copied + spaceCheckIntervalBytes
                    try {
                        body.byteStream().use { input ->
                            java.io.FileOutputStream(part, startOffset > 0L).use { output ->
                                while (true) {
                                    if (call.isCanceled()) break
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                    streamingSha?.update(buffer, 0, read)
                                    copied += read
                                    publish(call, DownloadState.Downloading(tier, copied, tierBytes))
                                    if (copied >= nextSpaceCheckAt) {
                                        checkSpaceOrThrow(copied, tierBytes)
                                        nextSpaceCheckAt = copied + spaceCheckIntervalBytes
                                    }
                                }
                            }
                        }
                        if (call.isCanceled()) {
                            // Keep the .part: the next attempt resumes from it.
                            publish(call, DownloadState.Cancelled)
                            return
                        }
                        DownloadIntegrity.requireLength(copied, tierBytes)
                        DownloadIntegrity.validateGguf(part, tierBytes)
                        // The streamed digest is compared here. No post-write
                        // requireSha256 fallback remains in this path: every
                        // byte that reaches the file passes through the write
                        // loop above, and a cancelled/failed download never
                        // reaches verification. (validateGguf still reads the
                        // 24-byte header; that is not a full-file pass.)
                        expectedSha?.let { sha -> streamingSha?.requireHex(sha) }
                        synchronized(this@ModelDownloadManager) {
                            if (currentCall !== call || call.isCanceled()) {
                                // Superseded by a newer download, or
                                // cancelled after verification: leave the
                                // .part alone — the newer download owns it,
                                // and a cancelled one resumes from it.
                                return
                            }
                            try {
                                Files.move(
                                    part.toPath(),
                                    target.toPath(),
                                    StandardCopyOption.REPLACE_EXISTING,
                                    StandardCopyOption.ATOMIC_MOVE,
                                )
                            } catch (_: AtomicMoveNotSupportedException) {
                                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                            }
                            _state.value = DownloadState.Done(target)
                            currentCall = null
                            currentTargetName = null
                        }
                    } catch (error: Exception) {
                        if (call.isCanceled()) {
                            // Keep the .part for resume; publish only when
                            // this call is still current (a superseding
                            // download owns the state otherwise).
                            publish(call, DownloadState.Cancelled)
                        } else when (error) {
                            // Transport failure or disk-full mid-write: the
                            // prefix is intact, keep it for resume.
                            is DiskFullDuringDownload, is java.io.IOException ->
                                publish(call, DownloadState.Failed(error.message ?: "download failed"))
                            // Verification failure (length / SHA-256 / GGUF):
                            // the prefix is untrusted, delete it.
                            else -> {
                                part.delete()
                                publish(call, DownloadState.Failed(error.message ?: "download failed"))
                            }
                        }
                    }
                }
            }
        })
    }

    /**
     * Shared-store download (spec §6, §7): streams to a cache `.part` with
     * HTTP Range resume where the host supports it, verifies the streaming
     * SHA-256 against the catalog pin (SE-M2 — same enforcement as the
     * legacy path), then installs into the shared folder via
     * [SharedGgufStore.installVerifiedFile] (copy + re-verify + index
     * entry). A cancelled download keeps its cache `.part` for resume; a
     * failed or mismatched download deletes it. A mismatched file never
     * reaches the shared folder. When no shared folder is set up this
     * fails loudly — it never silently falls back to a private download.
     */
    @Synchronized
    fun downloadShared(tier: GgufTier, requiredFreeMb: Long = requiredFreeMbFor(tier)) {
        val store = sharedStore
        if (store == null || !store.hasGrant()) {
            if (currentCall == null) {
                _state.value = DownloadState.Failed(
                    "Shared model folder is not set up. Choose a folder (Documents/.Sovereign_GGUFs) first — " +
                        "models are never downloaded privately.",
                )
            }
            return
        }
        // R6: fail fast offline (same SW-j10 shape as download()).
        if (!connectivityCheck()) {
            if (currentCall == null) {
                _state.value = DownloadState.Failed(
                    "You're offline. Check your connection and try the download again.",
                )
            }
            return
        }
        val freeMb = freeStorageMb(context.filesDir)
        if (freeMb < requiredFreeMb) {
            if (currentCall == null) {
                _state.value = DownloadState.Failed(
                    "Need ${requiredFreeMb} MB free for ${tier.label}; only ${freeMb} MB available.",
                )
            }
            return
        }
        if (!meteredGate(tier)) return
        currentCall?.cancel()
        currentCall = null
        val tempDir = File(context.cacheDir, "shared-gguf-downloads").apply { mkdirs() }
        // LA-P2: the resume temp is now `<fileName>.part`, same shape as the
        // legacy path. A pre-LA-P2 `<fileName>.tmp` is adopted so a
        // cancelled download from before the rename still resumes.
        val part = File(tempDir, "${tier.fileName}.part")
        val legacyTmp = File(tempDir, "${tier.fileName}.tmp")
        if (!part.exists() && legacyTmp.exists()) {
            runCatching { legacyTmp.renameTo(part) }
        }
        // Range resume: a cache .part left by a cancelled download resumes
        // from its length. A stale .part at or past the expected size
        // restarts from zero (it cannot be a valid prefix).
        val tierBytes = expectedBytesForTier(tier)
        val resumeFrom = resolveResume(part, tierBytes)
        currentTargetName = tier.fileName
        _state.value = DownloadState.Downloading(tier, resumeFrom, tierBytes)

        val requestBuilder = Request.Builder().url(tier.url).header("Accept-Encoding", "identity")
        if (resumeFrom > 0L) requestBuilder.header("Range", "bytes=$resumeFrom-")
        val call = client.newCall(requestBuilder.get().build())
        currentCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: java.io.IOException) {
                // Keep the part on a plain failure: the next attempt resumes
                // from it. Only a cancel or a hash/length failure deletes it.
                if (!call.isCanceled()) publish(call, DownloadState.Failed(error.message ?: "download failed"))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    // SE-M2, fail-closed on the shared path: a tier without
                    // a catalog SHA-256 pin never downloads. (The legacy
                    // path predates this and skips the check when the pin is
                    // absent; the shared folder is untrusted cross-app input,
                    // so the new path refuses instead.)
                    val expectedSha = expectedSha256ForTier(tier) ?: run {
                        publish(call, DownloadState.Failed("No expected SHA-256 for ${tier.label} — refusing download"))
                        return
                    }
                    val streamingSha = DownloadIntegrity.StreamingSha256()
                    var startOffset = resumeFrom
                    // The server may ignore Range and answer 200: restart
                    // from zero instead of appending a full body after a
                    // prefix (that would corrupt the file and the hash).
                    if (startOffset > 0L && it.code != 206) {
                        part.delete()
                        startOffset = 0L
                    }
                    if (startOffset > 0L && it.code == 206) {
                        try {
                            validateContentRange(it.header("Content-Range"), startOffset, tierBytes)
                        } catch (e: IllegalArgumentException) {
                            part.delete()
                            publish(call, DownloadState.Failed(e.message ?: "Content-Range mismatch"))
                            return
                        }
                    }
                    if (!it.isSuccessful) {
                        if (startOffset == 0L) part.delete()
                        publish(call, DownloadState.Failed("HTTP ${it.code}"))
                        return
                    }
                    val body = it.body ?: run {
                        if (startOffset == 0L) part.delete()
                        publish(call, DownloadState.Failed("empty response"))
                        return
                    }
                    val declaredLength = body.contentLength()
                    val expectedRemaining = tierBytes - startOffset
                    if (declaredLength > 0L && declaredLength != expectedRemaining) {
                        part.delete()
                        publish(call, DownloadState.Failed("Unexpected Content-Length: $declaredLength, expected $expectedRemaining"))
                        return
                    }
                    // Seed the streaming digest with the resumed prefix so
                    // the final hash covers the whole file, not just the tail.
                    if (startOffset > 0L) {
                        try {
                            part.inputStream().use { input ->
                                val buffer = ByteArray(128 * 1024)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    streamingSha.update(buffer, 0, read)
                                }
                            }
                        } catch (_: Exception) {
                            part.delete()
                            publish(call, DownloadState.Failed("Could not read resumed download"))
                            return
                        }
                    }
                    val buffer = ByteArray(128 * 1024)
                    var copied = startOffset
                    var nextSpaceCheckAt = copied + spaceCheckIntervalBytes
                    try {
                        body.byteStream().use { input ->
                            java.io.FileOutputStream(part, startOffset > 0L).use { output ->
                                while (true) {
                                    if (call.isCanceled()) break
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                    streamingSha.update(buffer, 0, read)
                                    copied += read
                                    publish(call, DownloadState.Downloading(tier, copied, tierBytes))
                                    if (copied >= nextSpaceCheckAt) {
                                        checkSpaceOrThrow(copied, tierBytes)
                                        nextSpaceCheckAt = copied + spaceCheckIntervalBytes
                                    }
                                }
                            }
                        }
                        if (call.isCanceled()) {
                            // Keep the part: the next attempt resumes from it.
                            publish(call, DownloadState.Cancelled)
                            return
                        }
                        DownloadIntegrity.requireLength(copied, tierBytes)
                        DownloadIntegrity.validateGguf(part, tierBytes)
                        streamingSha.requireHex(expectedSha)
                        synchronized(this@ModelDownloadManager) {
                            if (currentCall !== call || call.isCanceled()) return
                            try {
                                kotlinx.coroutines.runBlocking {
                                    store.installVerifiedFile(part, tier, expectedSha)
                                }
                            } catch (e: Exception) {
                                part.delete()
                                publish(call, DownloadState.Failed(e.message ?: "could not install into the shared folder"))
                                return
                            }
                            _state.value = DownloadState.DoneShared(tier.fileName)
                            currentCall = null
                            currentTargetName = null
                        }
                    } catch (error: Exception) {
                        if (call.isCanceled()) {
                            // Keep the part: the next attempt resumes from it.
                            publish(call, DownloadState.Cancelled)
                        } else when (error) {
                            // Transport failure or disk-full mid-write: the
                            // prefix is intact, keep it for resume.
                            is DiskFullDuringDownload, is java.io.IOException ->
                                publish(call, DownloadState.Failed(error.message ?: "download failed"))
                            // Verification failure (length / SHA-256 / GGUF):
                            // the prefix is untrusted, delete it.
                            else -> {
                                part.delete()
                                publish(call, DownloadState.Failed(error.message ?: "download failed"))
                            }
                        }
                    }
                }
            }
        })
    }

    /**
     * LA-P2 (LA-m6): confirm a download the metered gate paused, routing
     * the same way the Settings button does — shared folder when a grant
     * is held, legacy private dir otherwise. The confirmation is good for
     * one start; a later fresh download prompts again.
     */
    @Synchronized
    fun confirmMeteredDownload(tier: GgufTier) {
        meteredConfirmedTier = tier
        if (sharedStore?.hasGrant() == true) downloadShared(tier) else download(tier)
    }

    /** LA-P2 (LA-m6): dismiss a metered prompt without downloading. */
    @Synchronized
    fun dismissMeteredPrompt() {
        if (_state.value is DownloadState.MeteredConfirmationRequired) {
            meteredConfirmedTier = null
            _state.value = DownloadState.Idle
        }
    }

    /**
     * LA-P2 (LA-m6) / LA-D7: a metered connection pauses the download with
     * a prompt instead of starting it. Returns true when the caller may
     * proceed. The prompt is confirm-to-proceed, not a Wi-Fi-only default —
     * that default is decision LA-D7 and stays open.
     */
    private fun meteredGate(tier: GgufTier): Boolean {
        if (!isNetworkMetered()) return true
        if (meteredConfirmedTier == tier) {
            meteredConfirmedTier = null
            return true
        }
        // Only publish when no download is in flight (SW-j10): a metered
        // tap must not clobber an in-flight download's state.
        if (currentCall == null) {
            _state.value = DownloadState.MeteredConfirmationRequired(tier)
        }
        return false
    }

    /** LA-P2: resume offset for a `.part`, or 0 (deleting it) when it cannot be a valid prefix. */
    private fun resolveResume(part: File, tierBytes: Long): Long {
        if (!part.exists()) return 0L
        val length = part.length()
        if (length in 1 until tierBytes) return length
        // Empty, or at/past the expected size: a full-size .part that never
        // installed cannot be trusted without hashing it, and this path
        // verifies by streaming hash — restart from zero.
        part.delete()
        return 0L
    }

    /**
     * LA-P2: validate the `Content-Range` of a 206 response when present.
     * Shape: `bytes <start>-<end>/<total>` (total may be `*`). The start
     * must equal the resume offset and the total the pinned tier size;
     * anything else means the server is not serving the file we asked to
     * resume. Absent header: lenient — Content-Length + SHA still protect.
     */
    private fun validateContentRange(header: String?, resumeFrom: Long, tierBytes: Long) {
        if (header == null) return
        val match = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""").find(header.trim())
            ?: throw IllegalArgumentException("Unparseable Content-Range: $header")
        val (start, _, total) = match.destructured
        require(start.toLong() == resumeFrom) {
            "Content-Range start $start does not match resume offset $resumeFrom"
        }
        if (total != "*") {
            require(total.toLong() == tierBytes) {
                "Content-Range total $total does not match expected $tierBytes bytes"
            }
        }
    }

    /** LA-P2 (LA-m7): fail fast when the disk cannot hold the rest of the file. */
    private fun checkSpaceOrThrow(copied: Long, tierBytes: Long) {
        val remaining = tierBytes - copied
        if (remaining <= 0L) return
        val freeBytes = freeStorageMb(context.filesDir) * 1_048_576L
        if (freeBytes < remaining) {
            throw DiskFullDuringDownload(
                "Disk filled during download: only ${freeBytes / 1_048_576L} MB free, " +
                    "${remaining / 1_048_576L} MB still to download.",
            )
        }
    }

    private fun publish(call: Call, state: DownloadState) = synchronized(this) {
        if (currentCall === call) {
            _state.value = state
            if (state !is DownloadState.Downloading) currentTargetName = null
        }
    }

    /** One-shot: clears a terminal [DownloadState.Done] so reopening Settings never replays it. */
    @Synchronized
    fun consumeDone() {
        if (_state.value is DownloadState.Done || _state.value is DownloadState.DoneShared) {
            _state.value = DownloadState.Idle
        }
    }

    @Synchronized
    fun cancel() {
        currentCall?.cancel()
        currentCall = null
        _state.value = DownloadState.Cancelled
    }

    @Synchronized
    fun delete(fileName: String): Boolean {
        // MC-8 (MC-m11): the old name-equality guard admitted ".", ".."
        // and "" — File(".").name == "." — so delete("..") addressed the
        // parent of modelDir and delete("") addressed modelDir itself.
        // File.delete() on a non-empty dir no-ops, but an empty one
        // deletes. Reject all three outright, before anything else.
        // (The shared folder is safe without this: DocumentFile.findFile
        // only matches real children, and the isFile check in
        // SharedGgufStore.deleteSharedFile already excludes dirs.)
        require(fileName.isNotBlank() && fileName != "." && fileName != ".." &&
            File(fileName).name == fileName && !fileName.contains('\\')) { "Invalid model filename" }
        // Deleting the in-flight target must cancel its download first, or the
        // completion move would resurrect the just-deleted file.
        val wasInFlightTarget = currentTargetName == fileName
        if (wasInFlightTarget) {
            currentCall?.cancel()
            currentCall = null
            currentTargetName = null
            _state.value = DownloadState.Cancelled
            // A cancelled shared download keeps its cache .part for resume;
            // an explicit delete removes it too — the model is gone, period.
            // Only when a shared store is wired: the shared .part cannot
            // exist otherwise, and touching cacheDir here would break
            // callers whose Context only stubs filesDir
            // (ModelDownloadManagerTest mocks Context that way).
            if (sharedStore != null) {
                runCatching {
                    val dir = File(context.cacheDir, "shared-gguf-downloads")
                    File(dir, "$fileName.part").takeIf { it.exists() }?.delete()
                    // Pre-LA-P2 resume temp, in case the rename never ran.
                    File(dir, "$fileName.tmp").takeIf { it.exists() }?.delete()
                }
            }
        }
        // Shared folder first when a grant is held (a migrated or
        // shared-downloaded model lives there, not in filesDir).
        val store = sharedStore
        val removedShared = store != null && store.hasGrant() && store.deleteSharedFile(fileName)
        val removed = removedShared ||
            (File(modelDir, fileName).takeIf { it.exists() }?.delete() ?: false)
        // Never clobber another download's state (SW-j10): only go Idle when
        // nothing is in flight, and never overwrite the Cancelled just
        // published for the deleted in-flight target.
        if (removed && !wasInFlightTarget && currentCall == null) _state.value = DownloadState.Idle
        return removed
    }

    // Companion is visible (not private): requiredFreeMbFor is pinned by
    // ModelDownloadManagerTest (SPEC §7 table: LITE 982 / BALANCED 2,234 /
    // PRO 4,210 MB).
    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()

        /**
         * LA-P2 (LA-m6): the active network is metered (mobile data).
         * False on any failure (no ConnectivityManager, missing
         * permission, unit-test Context) — a download that cannot tell is
         * treated as unmetered rather than blocked.
         */
        fun defaultMeteredCheck(context: Context): Boolean = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.isActiveNetworkMetered ?: false
        }.getOrDefault(false)

        /**
         * SPEC §7 (D6) download free-space gate (Glenn's call, 7 Dec
         * 2026): free space must be ≥ 2× the model size before starting
         * — the temp download plus the copy into the shared folder.
         * Supersedes the LA-M3 rule `max(1.5x sizeMb, sizeMb + 250)`
         * (LITE 741 / BALANCED 1,676 / PRO 3,158 MB): the shared path
         * holds a full temp copy AND a full shared copy at install time,
         * so 1.5x under-provisions the peak. Spec value — Glenn can
         * change the 2× number; do NOT change it in a PR. LITE 982,
         * BALANCED 2,234, PRO 4,210 MB.
         */
        fun requiredFreeMbFor(tier: GgufTier): Long = tier.sizeMb * 2
    }
}
