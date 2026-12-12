// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import com.sovereign.lexiforge.ai.ConnectivityObserver
import com.sovereign.lexiforge.ai.DeviceSpecInspector
import com.sovereign.lexiforge.ai.HttpClients
import com.sovereign.lexiforge.ai.download.DownloadController
import com.sovereign.lexiforge.ai.download.DownloadEngineHost
import com.sovereign.lexiforge.ai.download.DownloadNetworkType
import com.sovereign.lexiforge.ai.download.DownloadRecord
import com.sovereign.lexiforge.ai.download.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Immutable download specification for a lexicon archive. */
data class LexiconSourceSpec(
    val assetUrl: String,
    val expectedCompressedBytes: Long,
    val expectedSha256: String?,
    val requiredFreeMb: Long,
    /**
     * LC-m9: SHA-256 of the EXPANDED .db (not the .gz). The release
     * notes publish both hashes; the downloader used to pin only the
     * gzip hash, so a gzip that unpacked to a different DB passed.
     * Null means "no expanded-hash pin" — legacy specs and tests that
     * build specs without it keep working, and the check is skipped.
     */
    val expectedExpandedSha256: String? = null,
)

/** Selectable offline lexicon archives published on GitHub Releases. */
enum class LexiconTier(
    val displayName: String,
    val buttonLabel: String,
    val assetUrl: String,
    val expectedCompressedBytes: Long,
    val expectedSha256: String,
    val requiredFreeMb: Long,
    /** LC-m9: SHA-256 of the expanded .db — see [LexiconSourceSpec.expectedExpandedSha256]. */
    val expectedExpandedSha256: String,
) {
    SLIM(
        displayName = "Slim Lexicon",
        buttonLabel = "Download Slim (175k words · 138 MB)",
        assetUrl = LexiconDownloadManager.DEFAULT_SLIM_ASSET_URL,
        expectedCompressedBytes = LexiconDownloadManager.DEFAULT_SLIM_EXPECTED_BYTES,
        expectedSha256 = LexiconDownloadManager.DEFAULT_SLIM_EXPECTED_SHA256,
        requiredFreeMb = LexiconDownloadManager.SLIM_REQUIRED_FREE_MB,
        expectedExpandedSha256 = LexiconDownloadManager.DEFAULT_SLIM_EXPECTED_EXPANDED_SHA256,
    ),
    FULL(
        displayName = "Full Lexicon",
        buttonLabel = "Download Full (933k words · 323 MB)",
        assetUrl = LexiconDownloadManager.DEFAULT_FULL_ASSET_URL,
        expectedCompressedBytes = LexiconDownloadManager.DEFAULT_FULL_EXPECTED_BYTES,
        expectedSha256 = LexiconDownloadManager.DEFAULT_FULL_EXPECTED_SHA256,
        requiredFreeMb = LexiconDownloadManager.FULL_REQUIRED_FREE_MB,
        expectedExpandedSha256 = LexiconDownloadManager.DEFAULT_FULL_EXPECTED_EXPANDED_SHA256,
    );

    fun toSourceSpec(): LexiconSourceSpec = LexiconSourceSpec(
        assetUrl = assetUrl,
        expectedCompressedBytes = expectedCompressedBytes,
        expectedSha256 = expectedSha256,
        requiredFreeMb = requiredFreeMb,
        expectedExpandedSha256 = expectedExpandedSha256,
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
 * P4 (REA auto-copy, PocketPal MIT): the transport is the persistent resumable
 * engine behind [DownloadController] — Room-persisted rows, WorkManager / UIDT
 * background runs, reattach-on-launch, per-destination dedupe, pause/resume/retry,
 * 416 handling, restart-from-zero on remote change (one-restart cap), exponential
 * backoff, stall give-up after 120 s, max 5 stalled runs. The SHA-256 check now
 * streams inside the engine (no second full-file pass); the gunzip cap, the
 * SQLite validation, and the atomic swap with `.bak` rollback are unchanged.
 * Cancel deletes the partials (the old behaviour — lexicon cancel never
 * resumed); transport failure keeps the `.part` for resume via the FAILED row.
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
    /**
     * P4: persistent engine host seam. Null builds the real host lazily from
     * the app context (Room + WorkManager/UIDT scheduler). Tests inject a
     * host with a fake DAO and an inline scheduler that runs the engine as a
     * child of the manager's own scope. The scope is passed so the test
     * runner's lifecycle (not a leaked scope) owns the engine children.
     */
    private val engineHostFactory: ((Context, OkHttpClient, CoroutineScope) -> DownloadEngineHost)? = null,
) {
    companion object {
        /** Progress-report interval for engine runs started from this manager. */
        const val PROGRESS_INTERVAL_MS = 1000L

        const val DEFAULT_SLIM_ASSET_URL =
            "https://github.com/GhostMan612/Sovereign-LexiForge/releases/latest/download/lexicon_slim.db.gz"
        const val DEFAULT_SLIM_EXPECTED_BYTES = 165_382_020L
        const val DEFAULT_SLIM_EXPECTED_SHA256 =
            "567d3e798679801abca65913c5f5b67fed21f3f8304d22c30099ca724b1f1bca"
        /** LC-m9: SHA-256 of the expanded slim DB, as published in docs/releases/v0.2.0-alpha.md. */
        const val DEFAULT_SLIM_EXPECTED_EXPANDED_SHA256 =
            "d410394caab185abcfc72299a6e000c980f949ea1e0f88f72045fb88ab6149af"
        const val SLIM_REQUIRED_FREE_MB = 600L

        const val DEFAULT_FULL_ASSET_URL =
            "https://github.com/GhostMan612/Sovereign-LexiForge/releases/latest/download/lexicon.db.gz"
        const val DEFAULT_FULL_EXPECTED_BYTES = 361_238_273L
        const val DEFAULT_FULL_EXPECTED_SHA256 =
            "6ec01e19429cc87d0fe6f59e2c9ab8287e366a77d63fefd2a499c4c12293dab1"
        /** LC-m9: SHA-256 of the expanded full DB, as published in docs/releases/v0.2.0-alpha.md. */
        const val DEFAULT_FULL_EXPECTED_EXPANDED_SHA256 =
            "4c9d784015021a5cada7259de5f273becd8a317bc683219f53ec6d203924f0ac"
        const val FULL_REQUIRED_FREE_MB = 1200L

        /**
         * MC-8 (MC-m13): startup sweep for stale temp files. Deletes the
         * lexicon download temps (`lexicon.db.gz.download`,
         * `lexicon.db.download`, `lexicon.db.tmp` — the bundled-seed temp
         * in `LexiconRepository.installBundledSeed`). Persona temp files
         * are deliberately not swept (see below). Returns the number of
         * files removed.
         * Deliberately narrow: `.part` resume state is NEVER swept (see
         * `ModelDownloadManager` init), and real files (`lexicon.db`,
         * `memory.md`) are never touched. Persona temp files are deliberately
         * NOT swept either (X-m16 Option B): `PersonaMemoryStore` may be
         * mid-`atomicWrite` on an IO thread (deferred construction in
         * `LexiForgeApp`), and deleting its live `.tmp` makes the atomic
         * `Files.move` throw `NoSuchFileException`. A stale persona `.tmp`
         * is harmless — the next `atomicWrite` truncates/reuses the same
         * path and its `finally` cleans up its own temps.
         *
         * BG-P6: [keep] is the set of file names a durable download row still
         * references (see [reattachPending]). A kept file is never deleted:
         * after a reboot between transport commit and install, the COMPLETED
         * row's `.gz` is the only copy of the verified download, and the old
         * unconditional sweep destroyed it (device finding, BLU 12 Dec).
         * `lexicon.db.tmp` is always swept regardless of [keep] — it is the
         * bundled-seed temp, never resume state.
         */
        fun sweepStaleTempFiles(filesDir: File, keep: Set<String> = emptySet()): Int {
            var removed = 0
            // Bundled-seed temp: never resume state, always swept.
            if (File(filesDir, "lexicon.db.tmp").delete()) removed++
            listOf("lexicon.db.gz.download", "lexicon.db.download").forEach { name ->
                if (name !in keep && File(filesDir, name).delete()) removed++
            }
            return removed
        }

        /**
         * BG-P6: the bundled-seed temp is the only lexicon temp safe to sweep
         * synchronously at app startup. The download temps are swept by
         * [reattachPending] instead, with a keep-set read from durable rows,
         * so a completed-but-not-yet-installed download survives a reboot.
         */
        fun sweepBundledSeedTemp(filesDir: File): Boolean =
            File(filesDir, "lexicon.db.tmp").delete()

        /** BG-P6: statuses whose destination file a durable row still owns. */
        private val SWEEP_KEEP_STATUSES = setOf(
            DownloadStatus.QUEUED,
            DownloadStatus.RUNNING,
            DownloadStatus.PAUSED,
            DownloadStatus.COMPLETED,
        )
    }

    private val downloadLock = Mutex()

    private val _state = MutableStateFlow<LexiconDownloadState>(LexiconDownloadState.Idle)
    val state: StateFlow<LexiconDownloadState> = _state.asStateFlow()

    // P4: the persistent host + controller, built lazily so construction stays
    // cheap (and so unit tests that never download never touch Room).
    private val host: DownloadEngineHost by lazy {
        engineHostFactory?.invoke(context, client, downloadScope) ?: DownloadEngineHost.real(context)
    }
    private val controller: DownloadController by lazy { host.controller() }

    // SW-j4: the in-flight download, retained so a second start coalesces
    // onto it instead of confusing the shared state with a second job.
    // Guarded by jobLock: downloadAsync/cancel run on the UI thread while
    // the job's publish/finally run on IO.
    private val jobLock = Any()
    private var currentJob: Job? = null
    private var currentTier: LexiconTier? = null
    private var currentDownloadId: String? = null
    /**
     * Turn 4: a cancel() that lands while the download job is still starting
     * (row not yet published, so [currentDownloadId] is null) records the
     * cancel here instead of dropping it. The start callback in
     * [downloadSpec] honors it as soon as the row exists — before the runner
     * is scheduled. Guarded by [jobLock]; cleared on every explicit start in
     * [downloadAsync], so a stale flag can never cancel a fresh download.
     */
    private var cancelPending = false
    /**
     * Pause counterpart of [cancelPending]: a pause() that lands while the
     * job is still starting (row not yet published) records here and the
     * start callback in [downloadSpec] honors it as soon as the row exists,
     * before the runner is scheduled. Guarded by [jobLock]; cleared only
     * when a NEW job actually starts in [downloadAsync].
     */
    private var pausePending = false
    /** Row ids with a claiming observer. A foreground download may
     * co-observe a row a reattach observer claimed (see
     * [observeUntilTerminal]) — the claim only records who marks a
     * failure reported. */
    private val observedIds = mutableSetOf<String>()
    /** Reattach install jobs launched detached by [reattachPending].
     * Guarded by jobLock; cancel()/pause() cancel them so a reattach-driven
     * install cannot land after the user stopped the download. */
    private val reattachJobs = mutableSetOf<Job>()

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
            // Turn 4: a new generation starts with no pending cancel/pause
            // (see [cancelPending]/[pausePending] — a stop recorded for the
            // previous generation must not cancel this one). Cleared only
            // here, past the coalesce return above: clearing before it would
            // erase a pending stop recorded for the still-active job when a
            // second downloadAsync tap lands during its startup window.
            cancelPending = false
            pausePending = false
            // LAZY start: the job must be registered as current BEFORE its
            // body runs, or its first publish (via publishIfCurrent) would
            // be suppressed as "not current" on a fast (mock) client.
            val job = downloadScope.launch(start = CoroutineStart.LAZY) {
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
                            currentDownloadId = null
                        }
                    }
                }
            }
            currentJob = job
            currentTier = tier
            job.start()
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
     * Turn 4 cancel-race fix: stop the engine runner for [downloadId] SYNCHRONOUSLY, on the calling thread.
     * [cancel]/[pause] used to only launch the row cancel/pause in a separate coroutine, so a held response
     * arriving before that coroutine ran copied + committed, and the install then swapped in the new DB even
     * though the state already read Cancelled (LexiconDownloadManagerTest:1040 failed on the same family as
     * ModelDownloadManagerTest:791 on #208). [com.sovereign.lexiforge.ai.download.DownloadRuns.stop] sets the
     * live stop signal immediately, so the engine's copy loop and commit gate abort instead of installing.
     * The stop is durable: it marks the id, so a runner that registers afterwards starts stopped (a
     * point-in-time stop alone missed late registrants); the mark is cleared only by an explicit (re)start.
     * The async row transition still runs afterwards and lands the row in CANCELLED/PAUSED. A no-op when no
     * runner is registered. Callers only pass a non-null id, which implies the host is already built (the id
     * is set after [controller.start]).
     */
    private fun stopEngineNow(downloadId: String?) {
        if (downloadId == null) return
        host.runs.stop(downloadId)
    }

    /**
     * SW-j5: cancels the in-flight lexicon download, if any.
     * The partials are deleted (the old behaviour — a cancelled lexicon
     * download never resumed) and the row is CANCELLED. The cancelled job
     * publishes `Cancelled` itself (via [publishIfCurrent]) once its
     * `CancellationException` surfaces. A no-op when nothing is downloading.
     */
    fun cancel() {
        // Turn 4: read the id/job and record a pending cancel atomically
        // under jobLock — the start callback takes the same lock, so either
        // it runs first (id set, stop below) or this runs first (flag set,
        // callback honors it). A split read could miss both.
        val job: Job?
        val id: String?
        val reattachSnapshot: List<Job>
        synchronized(jobLock) {
            job = currentJob
            id = currentDownloadId
            if (id == null && job != null && job.isActive) cancelPending = true
            reattachSnapshot = reattachJobs.toList()
        }
        // Reattach installs are detached from the foreground job; cancel them
        // too so no reattach-driven swap lands after this cancel.
        reattachSnapshot.forEach { it.cancel() }
        if (job == null) return
        // Synchronous stop first: the async controller.cancel below may land after a held response arrives.
        stopEngineNow(id)
        if (id != null) {
            downloadScope.launch { runCatching { controller.cancel(id) } }
            // Synchronous part cleanup: the async controller.cancel above may
            // land after the caller re-checks the files. The destination is
            // fixed, so the part path is known without the row.
            File(context.filesDir, "lexicon.db.gz.download.part").delete()
        }
        if (!job.isActive) return
        job.cancel()
    }

    /** P4: pause the in-flight download — the `.part` is kept for resume via [resume]. */
    fun pause() {
        // Mirror [cancel]: read the id/job and record a pending pause
        // atomically under jobLock, so a pause during the startup window
        // (row not yet published) is honored by the start callback instead
        // of being dropped and leaving a QUEUED zombie row that resurrects
        // on the next reattach.
        val job: Job?
        val id: String?
        val reattachSnapshot: List<Job>
        synchronized(jobLock) {
            job = currentJob
            id = currentDownloadId
            if (id == null && job != null && job.isActive) pausePending = true
            reattachSnapshot = reattachJobs.toList()
        }
        reattachSnapshot.forEach { it.cancel() }
        if (job == null) return
        // Synchronous stop first, same race as [cancel].
        stopEngineNow(id)
        if (id != null) downloadScope.launch { runCatching { controller.pause(id) } }
        if (!job.isActive) return
        job.cancel()
    }

    /** P4: resume the last download (paused or failed) from its `.part`. A no-op when nothing was ever started. */
    fun resume() {
        val tier = synchronized(jobLock) { currentTier } ?: return
        if (synchronized(jobLock) { currentJob?.isActive == true }) return
        downloadAsync(tier)
    }

    /** P4: retry the last download after a failure, from its `.part`. A no-op when nothing was ever started. */
    fun retry() = resume()

    /** One-shot: clears a terminal [LexiconDownloadState.Done] so reopening UI never replays it. */
    fun consumeDone() {
        if (_state.value is LexiconDownloadState.Done) _state.value = LexiconDownloadState.Idle
    }

    init {
        // BG-P6: no unconditional temp deletes here. reattachPending first
        // sweeps the lexicon temps with a keep-set of files durable rows
        // still reference (so a reboot mid-install cannot destroy a verified
        // download), then resolves every live and COMPLETED row.
        // P4: reattach interrupted downloads (best-effort — Room may be
        // unavailable in unit-test contexts; a failure here must never break
        // construction).
        downloadScope.launch { runCatching { reattachPending() } }
    }

    /** Downloads, verifies, decompresses, validates and atomically swaps in the selected lexicon tier on IO. */
    suspend fun downloadLexicon(
        tier: LexiconTier,
        onProgress: (Float) -> Unit = {},
    ): Result<File> {
        val spec = tierSpecs[tier] ?: tier.toSourceSpec()
        return downloadSpec(label = tier.displayName, spec = spec, tier = tier, onProgress = onProgress)
    }

    private suspend fun downloadSpec(
        label: String,
        spec: LexiconSourceSpec,
        tier: LexiconTier,
        onProgress: (Float) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        downloadLock.withLock {
            val compressedTemp = File(context.filesDir, "lexicon.db.gz.download")
            val temporary = File(context.filesDir, "lexicon.db.download")
            // The gunzip temp is not resume state — drop a stale one. The
            // compressed destination is NOT deleted: the engine adopts it
            // (or resumes its `.part`) when a previous run left it behind.
            temporary.delete()
            // Set once the engine has committed the file; only then is the
            // compressed file deletable on failure (see onFailure below).
            var committed = false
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
                val jobContext = coroutineContext
                // P4: start (or reuse) the persistent row; the engine runs
                // the transport (Range resume, backoff, stall give-up) in a
                // background runner, and the SHA-256 streams inside it.
                val id = controller.start(
                    DownloadController.StartRequest(
                        url = spec.assetUrl,
                        destination = compressedTemp.absolutePath,
                        kind = DownloadRecord.KIND_LEXICON,
                        label = label,
                        ownerKey = tier.name,
                        expectedBytes = spec.expectedCompressedBytes,
                        expectedSha256 = spec.expectedSha256,
                        authToken = null,
                        priority = 0,
                        networkType = DownloadNetworkType.ANY,
                        progressIntervalMs = PROGRESS_INTERVAL_MS,
                    ),
                    // Turn 4: record the row id as soon as it exists — before
                    // the runner is scheduled — and honor a cancel that landed
                    // while the job was still starting (see [cancelPending]).
                    onRowReady = { rowId ->
                        synchronized(jobLock) {
                            currentDownloadId = rowId
                            if (cancelPending) {
                                cancelPending = false
                                stopEngineNow(rowId)
                                downloadScope.launch { runCatching { controller.cancel(rowId) } }
                            } else if (pausePending) {
                                pausePending = false
                                stopEngineNow(rowId)
                                downloadScope.launch { runCatching { controller.pause(rowId) } }
                            }
                        }
                    },
                )
                synchronized(jobLock) { currentDownloadId = id }
                val row = observeUntilTerminal(id) { downloaded, total ->
                    val ratio = if (total > 0) downloaded.toFloat() / total else 0f
                    onProgress((ratio * 0.85f).coerceIn(0f, 0.85f))
                    jobContext.ensureActive()
                }
                committed = true
                // The reattach observer may already have installed this row
                // (it consumes the `.gz`): a missing destination after a
                // COMPLETED row means the install already ran — the
                // installed DB is the result.
                if (!File(row.destination).exists()) {
                    return@runCatching File(context.filesDir, "lexicon.db")
                }
                // Transport complete and SHA-verified (the engine's sink
                // verified before commit). Install: gunzip + validate + swap.
                installCompressed(
                    compressedFile = File(row.destination),
                    spec = spec,
                    onProgress = onProgress,
                    checkActive = { jobContext.ensureActive() },
                )
            }.onFailure {
                // A failed install leaves an uninstallable compressed file
                // behind; a failed transport leaves the `.part` for resume
                // (the engine deletes it on verification failure). Only the
                // fixed temps are cleaned here — never the resume state —
                // and the compressed file only after commit (a preflight or
                // transport failure must NOT delete an adoptable `.gz` left
                // by an earlier completed run).
                if (it !is CancellationException && committed) {
                    compressedTemp.delete()
                }
                temporary.delete()
                if (it is CancellationException) throw it
            }
        }
    }

    /**
     * Observes one row until terminal. Progress maps to the 0–0.85 download
     * band; COMPLETED returns the row for install; FAILED throws with the
     * row's error; PAUSED/CANCELLED throw [CancellationException]. The
     * caller that claims the row runs the install; a second observer (a
     * foreground download racing the reattach observer) still waits for the
     * terminal row, and the caller then sees a missing destination and
     * returns the already-installed DB instead of installing twice.
     */
    private suspend fun observeUntilTerminal(
        id: String,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): DownloadRecord {
        val claimed = synchronized(jobLock) { observedIds.add(id) }
        try {
            var terminal: DownloadRecord? = null
            host.dao.observe(id).filterNotNull().takeWhile { row ->
                when (row.status) {
                    DownloadStatus.QUEUED, DownloadStatus.RUNNING -> {
                        onProgress(row.downloadedBytes, row.totalBytes)
                        true
                    }
                    else -> {
                        terminal = row
                        false
                    }
                }
            }.collect {}
            val row = terminal ?: error("Download $id ended without a terminal state")
            return when (row.status) {
                DownloadStatus.COMPLETED -> row
                DownloadStatus.FAILED -> {
                    if (claimed) controller.onFailedEmitted(id)
                    error(row.error ?: "download failed")
                }
                DownloadStatus.PAUSED, DownloadStatus.CANCELLED ->
                    throw CancellationException("Download cancelled")
                else -> error("Download $id ended in ${row.status}")
            }
        } finally {
            if (claimed) synchronized(jobLock) { observedIds.remove(id) }
        }
    }

    /**
     * Installs an already-downloaded + SHA-verified `.gz` (gunzip with the
     * expanded-size cap, SQLite validation, atomic swap with `.bak`
     * rollback). The compressed file is deleted after a successful gunzip;
     * the caller deletes it on failure.
     */
    private fun installCompressed(
        compressedFile: File,
        spec: LexiconSourceSpec,
        onProgress: (Float) -> Unit,
        checkActive: () -> Unit,
    ): File {
        val temporary = File(context.filesDir, "lexicon.db.download")
        DownloadIntegrity.gunzipFile(
            compressedFile = compressedFile,
            destination = temporary,
            onProgress = { ratio -> onProgress((0.85f + ratio * 0.13f).coerceIn(0.85f, 0.98f)) },
            checkActive = checkActive,
            // MC-8 (MC-m12): cap the expanded DB at the tier's own
            // free-space gate — a legitimate expanded DB fits
            // inside it (the gate sizes the whole install), so a
            // bomb that crosses it is definitionally uninstallable.
            maxExpandedBytes = spec.requiredFreeMb * 1024L * 1024L,
        )
        compressedFile.delete()
        // LC-m9: the gzip hash was already verified by the transport;
        // verify the EXPANDED bytes too, before validation/swap — a
        // gzip that unpacks to a different DB must not install. The
        // temp is deleted on mismatch so a failed install leaves no
        // uninstallable DB behind (the reattach path has no outer
        // cleanup for it; the foreground path's own delete is a no-op
        // after this one). Null pin = no check (legacy specs).
        spec.expectedExpandedSha256?.let { expected ->
            runCatching { DownloadIntegrity.requireSha256(temporary, expected) }.onFailure {
                temporary.delete()
                throw it
            }
        }
        // The repository opens this with the same bundled FTS5 driver used
        // at startup; never validate a release DB with the OEM SQLite.
        repository.validateDatabaseFile(temporary)
        onProgress(0.99f)
        checkActive()
        val installed = repository.replaceDatabase(temporary)
        onProgress(1f)
        return installed
    }

    /**
     * P4: reattach-on-launch. Live rows are rescheduled when no runner is
     * running and observed; COMPLETED rows are resolved explicitly (see
     * [installCompletedRow]); unreported FAILED rows surface once as
     * [LexiconDownloadState.Failed] — only when nothing else is in flight.
     * A foreground download for the same tier reuses the row and co-observes
     * it; the install is serialized by [downloadLock] and a second installer
     * re-checks the destination under the lock.
     */
    private suspend fun reattachPending() {
        // BG-P6: sweep the lexicon temps, but never a file a durable row
        // still references. A reboot between transport commit and install
        // leaves a COMPLETED row whose `.gz` is the only copy of the
        // verified download; the old unconditional sweep destroyed it and
        // orphaned the row (device finding, BLU 12 Dec). Rows are read
        // first, on this IO coroutine, before any reattach/install can
        // delete one. Best-effort: a sweep failure must never abort the
        // reattach.
        runCatching {
            val keep = host.dao.byKind(DownloadRecord.KIND_LEXICON)
                .filter { it.status in SWEEP_KEEP_STATUSES }
                .map { File(it.destination).name }
                .toSet()
            sweepStaleTempFiles(context.filesDir, keep)
        }
        // Q5: the stuck-download watchdog runs BEFORE the reattach
        // reschedule (see [DownloadController.sweepStuck]) — a QUEUED row
        // with no runner anywhere past the give-up is failed here, and a
        // row past the grace is nudged. It must run first, or reattachAll
        // would reschedule the stuck row and hide the stuck condition.
        // Surfaced + marked reported here so the reattachAll below does
        // not report the same row a second time (the double-notification
        // guard: a failure is reported once).
        controller.sweepStuck(DownloadRecord.KIND_LEXICON).forEach { row ->
            synchronized(jobLock) {
                if (currentJob?.isActive != true) {
                    _state.value = LexiconDownloadState.Failed(row.error ?: "download failed")
                }
            }
            controller.onFailedEmitted(row.id)
        }
        val result = controller.reattachAll(DownloadRecord.KIND_LEXICON)
        result.failedUnreported.forEach { row ->
            synchronized(jobLock) {
                if (currentJob?.isActive != true) {
                    _state.value = LexiconDownloadState.Failed(row.error ?: "download failed")
                }
            }
            controller.onFailedEmitted(row.id)
        }
        result.live.forEach { row -> launchReattachInstall(row.id) }
        // BG-P6: reattachAll does not surface COMPLETED rows, so a completed
        // download whose install was interrupted by process death would stay
        // COMPLETED forever (the device finding: UI stuck at
        // "Downloading Full… 0%"). Resolve them explicitly.
        host.dao.byKind(DownloadRecord.KIND_LEXICON)
            .filter { it.status == DownloadStatus.COMPLETED }
            .forEach { row -> launchReattachInstall(row.id) }
    }

    /**
     * BG-P6: launches a detached install pass for one row id, tracked in
     * [reattachJobs] so cancel()/pause() can stop it (a reattach-driven
     * install must not land after the user stopped the download).
     */
    private fun launchReattachInstall(id: String) {
        val launched = downloadScope.launch {
            val jobContext = coroutineContext
            runCatching { installCompletedRow(id, jobContext) }
        }
        synchronized(jobLock) { reattachJobs += launched }
        launched.invokeOnCompletion {
            synchronized(jobLock) { reattachJobs -= launched }
        }
    }

    /**
     * BG-P6: resolves one COMPLETED row. The row is deleted only when it is
     * truly resolved: after a successful install, when the destination is
     * already gone (the install consumes the `.gz`, so this is either an
     * already-installed row or an old sweep's loss), or when the row is
     * failed with a surfaced error. A missing destination must never leave a
     * COMPLETED orphan behind.
     */
    private suspend fun installCompletedRow(id: String, jobContext: CoroutineContext) {
        val row = host.dao.getDownload(id) ?: return
        if (row.status != DownloadStatus.COMPLETED) return
        val tier = runCatching { LexiconTier.valueOf(row.ownerKey) }.getOrNull()
        if (tier == null) {
            // A tier this build no longer offers can never install; resolve
            // the row instead of leaving it COMPLETED forever.
            controller.deleteRecord(id)
            return
        }
        val spec = tierSpecs[tier] ?: tier.toSourceSpec()
        val destination = File(row.destination)
        downloadLock.withLock {
            // Re-check under the lock: a foreground or reattach installer
            // may have consumed the file while this one waited.
            if (!destination.exists()) {
                controller.deleteRecord(id)
                return@withLock
            }
            try {
                installCompressed(
                    compressedFile = destination,
                    spec = spec,
                    onProgress = {},
                    // Real cancellation gate: a user cancel/pause cancels this
                    // tracked job, and the gunzip/swap machinery aborts
                    // instead of installing after the transport committed.
                    checkActive = { jobContext.ensureActive() },
                )
                controller.deleteRecord(id)
            } catch (e: CancellationException) {
                // User stop: keep the COMPLETED row and the verified file so
                // an explicit restart can adopt them (same as the model path).
                throw e
            } catch (e: Exception) {
                // Uninstallable file: drop it so a retry starts clean, fail
                // the row with the reason (surfaced once), and never leave it
                // COMPLETED with a dead destination.
                runCatching { destination.delete() }
                host.dao.casStatus(
                    id,
                    listOf(DownloadStatus.COMPLETED.name),
                    DownloadStatus.FAILED,
                    e.message,
                )
                synchronized(jobLock) {
                    if (currentJob?.isActive != true) {
                        _state.value = LexiconDownloadState.Failed(
                            e.message ?: "could not install the downloaded lexicon",
                        )
                    }
                }
                controller.onFailedEmitted(id)
            }
        }
    }
}
