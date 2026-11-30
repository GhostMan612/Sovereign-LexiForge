package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * Downloads the full lexicon from a GitHub Release asset and replaces the local copy atomically.
 * The bundled seed DB is used until (and unless) a download is explicitly requested.
 *
 * Asset convention: https://github.com/<owner>/<repo>/releases/latest/download/lexicon.db.gz
 */
class LexiconDownloadManager(
    private val context: Context,
    private val assetUrl: String = DEFAULT_ASSET_URL,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(60, TimeUnit.SECONDS)
        .build(),
) {
    companion object {
        const val DEFAULT_ASSET_URL =
            "https://github.com/GhostMan612/Sovereign-LexiForge/releases/latest/download/lexicon.db.gz"
    }

    /** Downloads, decompresses and atomically swaps in lexicon.db. Never leaves a partial DB behind. */
    suspend fun downloadFullLexicon(onProgress: (Float) -> Unit = {}): Result<File> = withContext(Dispatchers.IO) {
        val target = File(context.filesDir, "lexicon.db")
        val temporary = File(context.filesDir, "lexicon.db.download")
        runCatching {
            val request = Request.Builder().url(assetUrl).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("Lexicon download failed: HTTP ${response.code}")
                val body = response.body ?: error("Lexicon download returned an empty body")
                val expected = body.contentLength().takeIf { it > 0 } ?: -1L
                val buffer = ByteArray(64 * 1024)
                var copied = 0L
                GZIPInputStream(body.byteStream()).use { gzip ->
                    temporary.outputStream().use { output ->
                        while (true) {
                            val read = gzip.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (expected > 0) {
                                onProgress((copied.toFloat() / expected.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                onProgress(1f)
            }
            replaceAtomically(temporary, target)
            target
        }.onFailure {
            temporary.delete()
        }
    }

    private fun replaceAtomically(source: File, target: File) {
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
}
