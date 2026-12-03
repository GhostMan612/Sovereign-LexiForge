package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import com.sovereign.lexiforge.ai.DeviceSpecInspector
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

/** Immutable download specification for a lexicon archive. */
data class LexiconSourceSpec(
    val assetUrl: String,
    val expectedCompressedBytes: Long,
    val expectedSha256: String?,
    val requiredFreeMb: Long,
)

/** Selectable offline lexicon archives published on GitHub Releases. */
enum class LexiconTier(
    val displayName: String,
    val buttonLabel: String,
    val assetUrl: String,
    val expectedCompressedBytes: Long,
    val expectedSha256: String,
    val requiredFreeMb: Long,
) {
    SLIM(
        displayName = "Slim Lexicon",
        buttonLabel = "Download Slim (175k words · 138 MB)",
        assetUrl = LexiconDownloadManager.DEFAULT_SLIM_ASSET_URL,
        expectedCompressedBytes = LexiconDownloadManager.DEFAULT_SLIM_EXPECTED_BYTES,
        expectedSha256 = LexiconDownloadManager.DEFAULT_SLIM_EXPECTED_SHA256,
        requiredFreeMb = LexiconDownloadManager.SLIM_REQUIRED_FREE_MB,
    ),
    FULL(
        displayName = "Full Lexicon",
        buttonLabel = "Download Full (933k words · 323 MB)",
        assetUrl = LexiconDownloadManager.DEFAULT_FULL_ASSET_URL,
        expectedCompressedBytes = LexiconDownloadManager.DEFAULT_FULL_EXPECTED_BYTES,
        expectedSha256 = LexiconDownloadManager.DEFAULT_FULL_EXPECTED_SHA256,
        requiredFreeMb = LexiconDownloadManager.FULL_REQUIRED_FREE_MB,
    );

    fun toSourceSpec(): LexiconSourceSpec = LexiconSourceSpec(
        assetUrl = assetUrl,
        expectedCompressedBytes = expectedCompressedBytes,
        expectedSha256 = expectedSha256,
        requiredFreeMb = requiredFreeMb,
    )
}

/**
 * Downloads either the mobile-slim or full offline lexicon from GitHub Release assets,
 * verifies free storage, byte length, SHA-256 digest, gzip integrity, and SQLite schema,
 * and swaps it into LexiconRepository under the repository write lock with automatic rollback.
 *
 * Asset conventions:
 * - Slim: https://github.com/<owner>/<repo>/releases/latest/download/lexicon_slim.db.gz
 * - Full: https://github.com/<owner>/<repo>/releases/latest/download/lexicon.db.gz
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
    private val freeStorageMb: (File) -> Long = { dir ->
        runCatching { DeviceSpecInspector.freeStorageMb(dir) }
            .getOrElse { dir.usableSpace / (1024L * 1024L) }
    },
    private val tierSpecs: Map<LexiconTier, LexiconSourceSpec> = emptyMap(),
) {
    companion object {
        const val DEFAULT_SLIM_ASSET_URL =
            "https://github.com/GhostMan612/Sovereign-LexiForge/releases/latest/download/lexicon_slim.db.gz"
        const val DEFAULT_SLIM_EXPECTED_BYTES = 137_961_983L
        const val DEFAULT_SLIM_EXPECTED_SHA256 =
            "dc84583e49f8e084e80bde3c9a791e3b8712c239f4b3ab1fc0d8bfd28fe12c83"
        const val SLIM_REQUIRED_FREE_MB = 600L

        const val DEFAULT_FULL_ASSET_URL =
            "https://github.com/GhostMan612/Sovereign-LexiForge/releases/latest/download/lexicon.db.gz"
        const val DEFAULT_FULL_EXPECTED_BYTES = 322_615_004L
        const val DEFAULT_FULL_EXPECTED_SHA256 =
            "a8f56afd452e993c774aa375fce607c479a3293b8b458124d9755ecd88a7ec35"
        const val FULL_REQUIRED_FREE_MB = 1200L

        const val DEFAULT_ASSET_URL = DEFAULT_SLIM_ASSET_URL
        const val DEFAULT_EXPECTED_BYTES = DEFAULT_SLIM_EXPECTED_BYTES
        const val DEFAULT_EXPECTED_SHA256 = DEFAULT_SLIM_EXPECTED_SHA256
    }

    private val downloadLock = Mutex()

    init {
        File(context.filesDir, "lexicon.db.gz.download").delete()
        File(context.filesDir, "lexicon.db.download").delete()
    }

    /** Downloads, verifies, decompresses, validates and atomically swaps in the selected lexicon tier on IO. */
    suspend fun downloadLexicon(
        tier: LexiconTier,
        onProgress: (Float) -> Unit = {},
    ): Result<File> {
        val spec = tierSpecs[tier] ?: tier.toSourceSpec()
        return downloadSpec(label = tier.displayName, spec = spec, onProgress = onProgress)
    }

    /** Legacy entrypoint that downloads the configured default/slim lexicon archive on IO. */
    suspend fun downloadFullLexicon(onProgress: (Float) -> Unit = {}): Result<File> =
        downloadSpec(
            label = LexiconTier.SLIM.displayName,
            spec = LexiconSourceSpec(
                assetUrl = assetUrl,
                expectedCompressedBytes = expectedCompressedBytes,
                expectedSha256 = expectedSha256,
                requiredFreeMb = SLIM_REQUIRED_FREE_MB,
            ),
            onProgress = onProgress,
        )

    private suspend fun downloadSpec(
        label: String,
        spec: LexiconSourceSpec,
        onProgress: (Float) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        downloadLock.withLock {
            val compressedTemp = File(context.filesDir, "lexicon.db.gz.download")
            val temporary = File(context.filesDir, "lexicon.db.download")
            compressedTemp.delete()
            temporary.delete()
            runCatching {
                val availableMb = freeStorageMb(context.filesDir)
                require(availableMb >= spec.requiredFreeMb) {
                    "Need at least ${spec.requiredFreeMb} MB free storage for $label (only $availableMb MB available)."
                }
                val request = Request.Builder().url(spec.assetUrl).header("Accept-Encoding", "identity").get().build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) error("Lexicon download failed: HTTP ${response.code}")
                    val body = response.body ?: error("Lexicon download returned an empty body")
                    val declaredLength = body.contentLength()
                    if (declaredLength > 0L && spec.expectedCompressedBytes > 0L) {
                        require(declaredLength == spec.expectedCompressedBytes) {
                            "Unexpected Content-Length: $declaredLength, expected ${spec.expectedCompressedBytes}"
                        }
                    }
                    val requiredBytes = if (declaredLength > 0L) declaredLength else spec.expectedCompressedBytes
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
                if (!spec.expectedSha256.isNullOrBlank()) {
                    DownloadIntegrity.requireSha256(compressedTemp, spec.expectedSha256)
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
