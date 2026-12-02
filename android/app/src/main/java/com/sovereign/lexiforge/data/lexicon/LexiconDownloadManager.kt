package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Downloads the mobile-slim lexicon from a GitHub Release asset, verifies its byte length,
 * SHA-256 digest, gzip integrity, and SQLite schema, and swaps it into LexiconRepository
 * under the repository write lock with automatic rollback on failure.
 *
 * Asset convention: https://github.com/<owner>/<repo>/releases/latest/download/lexicon_slim.db.gz
 */
class LexiconDownloadManager(
    private val context: Context,
    private val repository: LexiconRepository,
    private val assetUrl: String = DEFAULT_ASSET_URL,
    private val expectedCompressedBytes: Long = DEFAULT_EXPECTED_BYTES,
    private val expectedSha256: String? = DEFAULT_EXPECTED_SHA256,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build(),
) {
    companion object {
        const val DEFAULT_ASSET_URL =
            "https://github.com/GhostMan612/Sovereign-LexiForge/releases/latest/download/lexicon_slim.db.gz"
        const val DEFAULT_EXPECTED_BYTES = 137_961_983L
        const val DEFAULT_EXPECTED_SHA256 =
            "dc84583e49f8e084e80bde3c9a791e3b8712c239f4b3ab1fc0d8bfd28fe12c83"
    }

    private val downloadLock = Mutex()

    init {
        File(context.filesDir, "lexicon.db.gz.download").delete()
        File(context.filesDir, "lexicon.db.download").delete()
    }

    /** Downloads, verifies, decompresses, validates and atomically swaps in lexicon.db on IO. */
    suspend fun downloadFullLexicon(onProgress: (Float) -> Unit = {}): Result<File> = withContext(Dispatchers.IO) {
        downloadLock.withLock {
            val compressedTemp = File(context.filesDir, "lexicon.db.gz.download")
            val temporary = File(context.filesDir, "lexicon.db.download")
            compressedTemp.delete()
            temporary.delete()
            runCatching {
                val request = Request.Builder().url(assetUrl).header("Accept-Encoding", "identity").get().build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) error("Lexicon download failed: HTTP ${response.code}")
                    val body = response.body ?: error("Lexicon download returned an empty body")
                    val declaredLength = body.contentLength()
                    if (declaredLength > 0L && expectedCompressedBytes > 0L) {
                        require(declaredLength == expectedCompressedBytes) {
                            "Unexpected Content-Length: $declaredLength, expected $expectedCompressedBytes"
                        }
                    }
                    val requiredBytes = if (declaredLength > 0L) declaredLength else expectedCompressedBytes
                    require(requiredBytes > 0L) {
                        "Lexicon download missing Content-Length and expected byte size"
                    }
                    var copied = 0L
                    val buffer = ByteArray(64 * 1024)
                    body.byteStream().use { input ->
                        compressedTemp.outputStream().use { output ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                copied += read
                                onProgress(((copied.toFloat() / requiredBytes) * 0.85f).coerceIn(0f, 0.85f))
                            }
                            output.fd.sync()
                        }
                    }
                    DownloadIntegrity.requireLength(copied, requiredBytes)
                }
                if (!expectedSha256.isNullOrBlank()) {
                    DownloadIntegrity.requireSha256(compressedTemp, expectedSha256)
                }
                val jobContext = coroutineContext
                DownloadIntegrity.gunzipFile(
                    compressedFile = compressedTemp,
                    destination = temporary,
                    onProgress = { ratio -> onProgress((0.85f + ratio * 0.13f).coerceIn(0.85f, 0.98f)) },
                    checkActive = { jobContext.ensureActive() },
                )
                compressedTemp.delete()
                repository.validateDatabaseFile(temporary)
                onProgress(0.99f)
                coroutineContext.ensureActive()
                val installed = repository.replaceDatabase(temporary)
                onProgress(1f)
                installed
            }.onFailure {
                compressedTemp.delete()
                temporary.delete()
                if (it is CancellationException) throw it
            }
        }
    }
}
