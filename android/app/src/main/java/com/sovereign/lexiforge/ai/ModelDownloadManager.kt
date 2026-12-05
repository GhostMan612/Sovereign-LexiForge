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
    data object Cancelled : DownloadState
    data class Failed(val message: String) : DownloadState
}

/** Streaming GGUF downloader with progress, cancel, atomic install and delete. */
class ModelDownloadManager internal constructor(
    private val context: Context,
    private val client: OkHttpClient = defaultClient(),
    private val freeStorageMb: (File) -> Long = DeviceSpecInspector::freeStorageMb,
    private val expectedBytesForTier: (GgufTier) -> Long = { it.expectedBytes },
) {
    constructor(context: Context) : this(context, defaultClient())

    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    @Volatile private var currentCall: Call? = null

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
            _state.value = DownloadState.Failed(
                "Need ${requiredFreeMb} MB free for ${tier.label}; only ${freeMb} MB available.",
            )
            return
        }
        currentCall?.cancel()
        currentCall = null
        // Each call owns its temp file, so late cancellation cannot delete a newer download.
        val temporary = File.createTempFile("${tier.fileName}.", ".tmp", modelDir)
        val target = File(modelDir, tier.fileName)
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
                    val expected = if (declaredLength > 0L) declaredLength else tierBytes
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

    private fun publish(call: Call, state: DownloadState) = synchronized(this) {
        if (currentCall === call) _state.value = state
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
        val removed = File(modelDir, fileName).takeIf { it.exists() }?.delete() ?: false
        if (removed) _state.value = DownloadState.Idle
        return removed
    }

    private companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
    }
}
