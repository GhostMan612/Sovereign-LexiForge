// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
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
}

/** Streaming GGUF downloader with progress, cancel, atomic install and delete. */
class ModelDownloadManager internal constructor(
    private val context: Context,
    private val client: OkHttpClient = defaultClient(),
    private val freeStorageMb: (File) -> Long = DeviceSpecInspector::freeStorageMb,
    private val expectedBytesForTier: (GgufTier) -> Long = { it.expectedBytes },
    private val expectedSha256ForTier: (GgufTier) -> String? = { it.expectedSha256 },
    /** When set, [downloadShared] installs into the shared folder instead of the legacy private dir. */
    private val sharedStore: SharedGgufStore? = null,
) {
    constructor(context: Context) : this(context, defaultClient())

    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    @Volatile private var currentCall: Call? = null
    @Volatile private var currentTargetName: String? = null

    val modelDir: File get() = File(context.filesDir, "models").apply { mkdirs() }

    init {
        // A .tmp left behind means a previous process died mid-download; it is never resumable.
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
    fun download(tier: GgufTier, requiredFreeMb: Long = tier.sizeMb + 250) {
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
        currentCall?.cancel()
        currentCall = null
        // Each call owns its temp file, so late cancellation cannot delete a newer download.
        val temporary = File.createTempFile("${tier.fileName}.", ".tmp", modelDir)
        val target = File(modelDir, tier.fileName)
        currentTargetName = tier.fileName
        val tierBytes = expectedBytesForTier(tier)
        _state.value = DownloadState.Downloading(tier, 0L, tierBytes)

        val request = Request.Builder().url(tier.url).header("Accept-Encoding", "identity").get().build()
        val call = client.newCall(request)
        currentCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: java.io.IOException) {
                temporary.delete()
                if (!call.isCanceled()) publish(call, DownloadState.Failed(error.message ?: "download failed"))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!it.isSuccessful) {
                        temporary.delete()
                        publish(call, DownloadState.Failed("HTTP ${it.code}"))
                        return
                    }
                    val body = it.body ?: run {
                        temporary.delete()
                        publish(call, DownloadState.Failed("empty response"))
                        return
                    }
                    val declaredLength = body.contentLength()
                    // The pin wins: a mismatched Content-Length is a hard failure,
                    // never a new expected size supplied by the server itself.
                    if (declaredLength > 0L && declaredLength != tierBytes) {
                        temporary.delete()
                        publish(call, DownloadState.Failed("Unexpected Content-Length: $declaredLength, expected $tierBytes"))
                        return
                    }
                    val expected = tierBytes
                    // SW-k3: accumulate the SHA-256 as bytes are written, so
                    // verification needs no second full-file re-read.
                    val expectedSha = expectedSha256ForTier(tier)
                    val streamingSha = expectedSha?.let { DownloadIntegrity.StreamingSha256() }
                    val buffer = ByteArray(128 * 1024)
                    var copied = 0L
                    try {
                        body.byteStream().use { input ->
                            temporary.outputStream().use { output ->
                                while (true) {
                                    if (call.isCanceled()) break
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                    streamingSha?.update(buffer, 0, read)
                                    copied += read
                                    publish(call, DownloadState.Downloading(tier, copied, expected))
                                }
                            }
                        }
                        if (call.isCanceled()) {
                            temporary.delete()
                            publish(call, DownloadState.Cancelled)
                            return
                        }
                        DownloadIntegrity.requireLength(copied, expected)
                        DownloadIntegrity.validateGguf(temporary, expected)
                        // The streamed digest is compared here. No post-write
                        // requireSha256 fallback remains in this path: every
                        // byte that reaches the file passes through the write
                        // loop above, and a cancelled/failed download never
                        // reaches verification. (validateGguf still reads the
                        // 24-byte header; that is not a full-file pass.)
                        expectedSha?.let { sha -> streamingSha?.requireHex(sha) }
                        synchronized(this@ModelDownloadManager) {
                        if (currentCall !== call || call.isCanceled()) {
                            temporary.delete()
                            return
                        }
                        try {
                            Files.move(
                                temporary.toPath(),
                                target.toPath(),
                                StandardCopyOption.REPLACE_EXISTING,
                                StandardCopyOption.ATOMIC_MOVE,
                            )
                        } catch (_: AtomicMoveNotSupportedException) {
                            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        }
                        _state.value = DownloadState.Done(target)
                        currentCall = null
                        currentTargetName = null
                        }
                    } catch (error: Exception) {
                        temporary.delete()
                        if (call.isCanceled()) {
                            publish(call, DownloadState.Cancelled)
                        } else {
                            publish(call, DownloadState.Failed(error.message ?: "download failed"))
                        }
                    }
                }
            }
        })
    }

    /**
     * Shared-store download (spec §6, §7): streams to a cache `.tmp` with
     * HTTP Range resume where the host supports it, verifies the streaming
     * SHA-256 against the catalog pin (SE-M2 — same enforcement as the
     * legacy path), then installs into the shared folder via
     * [SharedGgufStore.installVerifiedFile] (copy + re-verify + index
     * entry). A cancelled download keeps its cache `.tmp` for resume; a
     * failed or mismatched download deletes it. A mismatched file never
     * reaches the shared folder. When no shared folder is set up this
     * fails loudly — it never silently falls back to a private download.
     */
    @Synchronized
    fun downloadShared(tier: GgufTier, requiredFreeMb: Long = tier.sizeMb + 250) {
        val store = sharedStore
        if (store == null || !store.hasGrant()) {
            if (currentCall == null) {
                _state.value = DownloadState.Failed(
                    "Shared model folder is not set up. Choose a folder (Documents recommended) first — " +
                        "models are never downloaded privately.",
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
        currentCall?.cancel()
        currentCall = null
        val tempDir = File(context.cacheDir, "shared-gguf-downloads").apply { mkdirs() }
        val temporary = File(tempDir, "${tier.fileName}.tmp")
        // Range resume: a cache .tmp left by a cancelled download resumes
        // from its length. A stale .tmp at or past the expected size
        // restarts from zero (it cannot be a valid prefix).
        val tierBytes = expectedBytesForTier(tier)
        var resumeFrom = 0L
        if (temporary.exists()) {
            resumeFrom = if (temporary.length() in 1 until tierBytes) temporary.length() else 0L
            if (resumeFrom == 0L) temporary.delete()
        }
        currentTargetName = tier.fileName
        _state.value = DownloadState.Downloading(tier, resumeFrom, tierBytes)

        val requestBuilder = Request.Builder().url(tier.url).header("Accept-Encoding", "identity")
        if (resumeFrom > 0L) requestBuilder.header("Range", "bytes=$resumeFrom-")
        val call = client.newCall(requestBuilder.get().build())
        currentCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: java.io.IOException) {
                // Keep the temp on a plain failure: the next attempt resumes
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
                        temporary.delete()
                        startOffset = 0L
                    }
                    if (!it.isSuccessful) {
                        publish(call, DownloadState.Failed("HTTP ${it.code}"))
                        return
                    }
                    val body = it.body ?: run {
                        publish(call, DownloadState.Failed("empty response"))
                        return
                    }
                    val declaredLength = body.contentLength()
                    val expectedRemaining = tierBytes - startOffset
                    if (declaredLength > 0L && declaredLength != expectedRemaining) {
                        temporary.delete()
                        publish(call, DownloadState.Failed("Unexpected Content-Length: $declaredLength, expected $expectedRemaining"))
                        return
                    }
                    // Seed the streaming digest with the resumed prefix so
                    // the final hash covers the whole file, not just the tail.
                    if (startOffset > 0L) {
                        try {
                            temporary.inputStream().use { input ->
                                val buffer = ByteArray(128 * 1024)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    streamingSha.update(buffer, 0, read)
                                }
                            }
                        } catch (_: Exception) {
                            temporary.delete()
                            publish(call, DownloadState.Failed("Could not read resumed download"))
                            return
                        }
                    }
                    val buffer = ByteArray(128 * 1024)
                    var copied = startOffset
                    try {
                        body.byteStream().use { input ->
                            java.io.FileOutputStream(temporary, startOffset > 0L).use { output ->
                                while (true) {
                                    if (call.isCanceled()) break
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                    streamingSha.update(buffer, 0, read)
                                    copied += read
                                    publish(call, DownloadState.Downloading(tier, copied, tierBytes))
                                }
                            }
                        }
                        if (call.isCanceled()) {
                            // Keep the temp: the next attempt resumes from it.
                            publish(call, DownloadState.Cancelled)
                            return
                        }
                        DownloadIntegrity.requireLength(copied, tierBytes)
                        DownloadIntegrity.validateGguf(temporary, tierBytes)
                        streamingSha.requireHex(expectedSha)
                        synchronized(this@ModelDownloadManager) {
                            if (currentCall !== call || call.isCanceled()) return
                            try {
                                kotlinx.coroutines.runBlocking {
                                    store.installVerifiedFile(temporary, tier, expectedSha)
                                }
                            } catch (e: Exception) {
                                temporary.delete()
                                publish(call, DownloadState.Failed(e.message ?: "could not install into the shared folder"))
                                return
                            }
                            _state.value = DownloadState.DoneShared(tier.fileName)
                            currentCall = null
                            currentTargetName = null
                        }
                    } catch (error: Exception) {
                        if (call.isCanceled()) {
                            publish(call, DownloadState.Cancelled)
                        } else {
                            temporary.delete()
                            publish(call, DownloadState.Failed(error.message ?: "download failed"))
                        }
                    }
                }
            }
        })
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
        require(File(fileName).name == fileName && !fileName.contains('\\')) { "Invalid model filename" }
        // Deleting the in-flight target must cancel its download first, or the
        // completion move would resurrect the just-deleted file.
        val wasInFlightTarget = currentTargetName == fileName
        if (wasInFlightTarget) {
            currentCall?.cancel()
            currentCall = null
            currentTargetName = null
            _state.value = DownloadState.Cancelled
            // A cancelled shared download keeps its cache .tmp for resume;
            // an explicit delete removes it too — the model is gone, period.
            // Only when a shared store is wired: the shared .tmp cannot
            // exist otherwise, and touching cacheDir here would break
            // callers whose Context only stubs filesDir
            // (ModelDownloadManagerTest mocks Context that way).
            if (sharedStore != null) {
                runCatching {
                    File(File(context.cacheDir, "shared-gguf-downloads"), "$fileName.tmp")
                        .takeIf { it.exists() }?.delete()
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

    private companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
    }
}
