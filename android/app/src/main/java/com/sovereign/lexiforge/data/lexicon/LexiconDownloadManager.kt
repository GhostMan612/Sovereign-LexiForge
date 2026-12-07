// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import com.sovereign.lexiforge.ai.ConnectivityObserver
import com.sovereign.lexiforge.ai.DeviceSpecInspector
import com.sovereign.lexiforge.ai.HttpClients
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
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

/** App-scoped lexicon download progress, so sheet/splash dismissal never kills a job. */
sealed interface LexiconDownloadState {
    data object Idle : LexiconDownloadState
    data class Downloading(val tier: LexiconTier, val progress: Float) : LexiconDownloadState
    data class Done(val tier: LexiconTier, val file: File) : LexiconDownloadState
    data object Cancelled : LexiconDownloadState
    data class Failed(val message: String) : LexiconDownloadState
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
    private val client: OkHttpClient = HttpClients.lexicon(),
    private val freeStorageMb: (File) -> Long = { dir ->
        runCatching { DeviceSpecInspector.freeStorageMb(dir) }
            .getOrElse { dir.usableSpace / (1024L * 1024L) }
    },
    private val tierSpecs: Map<LexiconTier, LexiconSourceSpec> = emptyMap(),
    private val downloadScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /**
     * R6: synchronous connectivity pre-flight (see [ConnectivityObserver.isOnlineNow]).
     * Fails fast offline instead of paying the 30 s connect timeout. Defaults
     * to ungated so existing callers/tests that inject their own client keep
     * working; the app wires the real observer.
     */
    private val connectivityCheck: () -> Boolean = { true },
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

        /**
         * MC-8 (MC-m13): startup sweep for stale temp files. Deletes the
         * lexicon download temps (`lexicon.db.gz.download`,
         * `lexicon.db.download`, `lexicon.db.tmp` — the bundled-seed temp
         * in `LexiconRepository.installBundledSeed`) and crashed persona
         * writes (persona-dir `*.tmp` files — `PersonaMemoryStore` deletes its
         * `.tmp` in `finally`, but process death leaves it). Called once
         * from `LexiForgeApp` startup, before any manager is constructed:
         * the old sweeps lived in manager `init` blocks and only ran when
         * that manager was (lazily) built, so a never-opened screen meant
         * a never-swept temp. Returns the number of files removed.
         * Deliberately narrow: `.part` resume state is NEVER swept (see
         * `ModelDownloadManager` init), and real files (`lexicon.db`,
         * `memory.md`) are never touched.
         */
        fun sweepStaleTempFiles(filesDir: File): Int {
            var removed = 0
            listOf("lexicon.db.gz.download", "lexicon.db.download", "lexicon.db.tmp").forEach { name ->
                if (File(filesDir, name).delete()) removed++
            }
            File(filesDir, "persona").listFiles()
                ?.filter { it.isFile && it.name.endsWith(".tmp", ignoreCase = true) }
                ?.forEach { if (it.delete()) removed++ }
            return removed
        }
    }

    private val downloadLock = Mutex()

    private val _state = MutableStateFlow<LexiconDownloadState>(LexiconDownloadState.Idle)
    val state: StateFlow<LexiconDownloadState> = _state.asStateFlow()

    // SW-j4: the in-flight download, retained so a second start coalesces
    // onto it instead of confusing the shared state with a second job.
    // Guarded by jobLock: downloadAsync/cancel run on the UI thread while
    // the job's publish/finally run on IO.
    private val jobLock = Any()
    private var currentJob: Job? = null
    private var currentTier: LexiconTier? = null

    /**
     * Starts a download on the app-scoped job; survives sheet dismissal and rotation.
     *
     * SW-j4: if a download is already in flight, the existing [Job] is returned
     * (coalescing either tier) and no second download starts. All `_state`
     * publishes go through [publishIfCurrent], so a cancelled/finishing job
     * can never clobber a newer job's `Downloading`/`Done`.
     */
    fun downloadAsync(tier: LexiconTier): Job {
        synchronized(jobLock) {
            currentJob?.takeIf { it.isActive }?.let { return it }
            val job = downloadScope.launch {
                val self = coroutineContext[Job]!!
                publishIfCurrent(self, LexiconDownloadState.Downloading(tier, 0f))
                try {
                    val result = downloadLexicon(tier) { progress ->
                        publishIfCurrent(self, LexiconDownloadState.Downloading(tier, progress))
                    }
                    publishIfCurrent(
                        self,
                        result.fold(
                            onSuccess = { LexiconDownloadState.Done(tier, it) },
                            onFailure = { LexiconDownloadState.Failed(it.message ?: "download failed") },
                        ),
                    )
                } catch (error: CancellationException) {
                    publishIfCurrent(self, LexiconDownloadState.Cancelled)
                    throw error
                } finally {
                    synchronized(jobLock) {
                        if (currentJob === self) {
                            currentJob = null
                            currentTier = null
                        }
                    }
                }
            }
            currentJob = job
            currentTier = tier
            return job
        }
    }

    /** Publishes [state] only if [job] is still the in-flight download. */
    private fun publishIfCurrent(job: Job, state: LexiconDownloadState) {
        synchronized(jobLock) {
            if (currentJob === job) _state.value = state
        }
    }

    /**
     * SW-j5: cancels the in-flight lexicon download, if any.
     * Mirrors `ModelDownloadManager.cancel()`. The cancelled job publishes
     * `Cancelled` itself (via [publishIfCurrent]) once its `CancellationException`
     * surfaces; partial `.download` files are deleted by the failure path in
     * `downloadSpec`. A no-op when nothing is downloading.
     */
    fun cancel() {
        val job = synchronized(jobLock) { currentJob } ?: return
        if (!job.isActive) return
        job.cancel()
    }

    /** One-shot: clears a terminal [LexiconDownloadState.Done] so reopening UI never replays it. */
    fun consumeDone() {
        if (_state.value is LexiconDownloadState.Done) _state.value = LexiconDownloadState.Idle
    }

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
                // R6: fail fast offline — before the storage check spends
                // time and before any socket pays the connect timeout.
                if (!connectivityCheck()) {
                    error("You're offline. Check your connection and try the download again.")
                }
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
                    // MC-8 (MC-m12): cap the expanded DB at the tier's own
                    // free-space gate — a legitimate expanded DB fits
                    // inside it (the gate sizes the whole install), so a
                    // bomb that crosses it is definitionally uninstallable.
                    maxExpandedBytes = spec.requiredFreeMb * 1024L * 1024L,
                )
                compressedTemp.delete()
                // The repository opens this with the same bundled FTS5 driver used
                // at startup; never validate a release DB with the OEM SQLite.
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
