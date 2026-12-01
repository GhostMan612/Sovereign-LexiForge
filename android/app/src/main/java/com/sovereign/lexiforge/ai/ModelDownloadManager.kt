package com.sovereign.lexiforge.ai

import android.content.Context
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
class ModelDownloadManager(private val context: Context) {
    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private var currentCall: Call? = null

    val modelDir: File get() = File(context.filesDir, "models").apply { mkdirs() }

    init {
        // A .tmp left behind means a previous process died mid-download; it is never resumable.
        modelDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".tmp", ignoreCase = true) }
            ?.forEach { it.delete() }
    }

    fun installedModels(): List<Pair<String, Long>> =
        modelDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("gguf", ignoreCase = true) }
            ?.map { it.name to it.length() }
            ?.sortedBy { it.first }
            ?: emptyList()

    fun download(tier: GgufTier, requiredFreeMb: Long = tier.sizeMb + 250) {
        val freeMb = DeviceSpecInspector.freeStorageMb(context.filesDir)
        if (freeMb < requiredFreeMb) {
            _state.value = DownloadState.Failed(
                "Need ${requiredFreeMb} MB free for ${tier.label}; only ${freeMb} MB available.",
            )
            return
        }
        currentCall?.cancel()
        currentCall = null
        val temporary = File(modelDir, "${tier.fileName}.tmp")
        val target = File(modelDir, tier.fileName)
        _state.value = DownloadState.Downloading(tier, 0L, tier.sizeMb * MB)

        val request = Request.Builder().url(tier.url).get().build()
        val call = client.newCall(request)
        currentCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: java.io.IOException) {
                temporary.delete()
                if (!call.isCanceled()) _state.value = DownloadState.Failed(error.message ?: "download failed")
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!it.isSuccessful) {
                        temporary.delete()
                        _state.value = DownloadState.Failed("HTTP ${it.code}")
                        return
                    }
                    val body = it.body ?: run {
                        temporary.delete()
                        _state.value = DownloadState.Failed("empty response")
                        return
                    }
                    val expected = body.contentLength().takeIf { length -> length > 0 } ?: tier.sizeMb * MB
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
                                    _state.value = DownloadState.Downloading(tier, copied, expected)
                                }
                            }
                        }
                        if (call.isCanceled()) {
                            temporary.delete()
                            _state.value = DownloadState.Cancelled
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
                    } catch (error: Exception) {
                        temporary.delete()
                        if (call.isCanceled()) {
                            _state.value = DownloadState.Cancelled
                        } else {
                            _state.value = DownloadState.Failed(error.message ?: "download failed")
                        }
                    }
                }
            }
        })
    }

    fun cancel() {
        currentCall?.cancel()
        currentCall = null
        _state.value = DownloadState.Cancelled
    }

    fun delete(fileName: String): Boolean {
        val removed = File(modelDir, fileName).takeIf { it.exists() }?.delete() ?: false
        if (removed) _state.value = DownloadState.Idle
        return removed
    }

    private companion object {
        const val MB = 1024L * 1024L
    }
}
