// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import android.net.ConnectivityManager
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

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

/**
 * Streaming GGUF downloader with progress, cancel, atomic install and delete.
 *
 * P4 (REA auto-copy, PocketPal MIT): the transport is the persistent
 * resumable engine (ResumableDownloadEngine) behind [DownloadController] —
 * Room-persisted rows, WorkManager / UIDT background runs, reattach-on-launch,
 * per-destination dedupe, pause/resume/retry, 416 handling, restart-from-zero
 * on remote change (one-restart cap), exponential backoff (2 s → 30 s;
 * 408/429/5xx transient, 4xx fatal), stall give-up after 120 s, max 5 stalled
 * runs. This manager keeps its own shell: the metered gate, the free-space
 * gates, the connectivity pre-flight, the streaming SHA-256 verification
 * (SE-P1 — the engine's sink verifies before commit, with no second
 * full-file pass), the GGUF header check, and the shared-folder install.
 * Failure contract (unchanged): cancel / transport failure / disk-full keeps
 * the `.part` for resume; verification failure (length / SHA-256 / GGUF header
 * / Content-Length / Content-Range) deletes it — a prefix that fails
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
    /**
     * P4: persistent engine host seam. Null builds the real host lazily from
     * the app context (Room + WorkManager/UIDT scheduler). Tests inject a
     * host with a fake DAO and an inline scheduler that runs the engine as a
     * child of the manager's own scope. The scope is passed so the test
     * runner's lifecycle (not a leaked scope) owns the engine children.
     */
    private val engineHostFactory: ((Context, OkHttpClient, CoroutineScope) -> DownloadEngineHost)? = null,
    /** P4: scope for the row observer + reattach. Injectable for tests. */
    private val managerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    constructor(context: Context) : this(context, HttpClients.model())

    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    /** Tier confirmed on a metered connection, consumed by the next [download]/[downloadShared] start. */
    @Volatile private var meteredConfirmedTier: GgufTier? = null

    /**
     * LA-m9: cooperative-cancel latency. [cancel] stamps the request time;
     * [recordCancelLatency] stamps the completion when the in-flight job
     * actually ends (or immediately, when nothing was in flight) and keeps
     * the last measured latency here (-1 = no cancel measured yet). The
     * budget is 150 ms: the engine's copy loop polls the stop signal per
     * buffer, so a cancel that takes longer means the worker was stuck
     * somewhere the loop does not poll. The clock is
     * [System.currentTimeMillis] (not elapsedRealtime): the latency is a
     * diagnostic, and the monotonic clock throws in plain JVM unit tests
     * (android.jar stub), which would break every cancel test. Read by
     * tests and diagnostics; never user-facing.
     */
    @Volatile var lastCancelLatencyMs: Long = -1
        private set
    private val cancelRequestedAtMs = AtomicLong(0L)

    val modelDir: File get() = File(context.filesDir, "models").apply { mkdirs() }

    // P4: the persistent host + controller, built lazily so construction stays
    // cheap (and so unit tests that never download never touch Room).
    private val host: DownloadEngineHost by lazy {
        engineHostFactory?.invoke(context, client, managerScope) ?: DownloadEngineHost.real(context)
    }
    private val controller: DownloadController by lazy { host.controller() }

    // SW-j4 shape, adapted: the in-flight download, retained so a second start
    // coalesces onto it instead of confusing the shared state with a second job.
    // Guarded by jobLock. The observer job (not an OkHttp Call) is the
    // in-flight handle now — the transport runs in a worker / inline runner.
    private val jobLock = Any()
    private var currentJob: Job? = null
    private var currentDownloadId: String? = null
    private var currentTier: GgufTier? = null
    private var currentShared: Boolean = false
    /**
     * Turn 4: a cancel() that lands while the download job is still starting
     * (row not yet published, so [currentDownloadId] is null) records the
     * cancel here instead of dropping it. The start callback in [runDownload]
     * honors it as soon as the row exists — before the runner is scheduled.
     * Guarded by [jobLock]; cleared on every explicit start in
     * [downloadInternal], so a stale flag can never pause a fresh download.
     */
    private var cancelPending = false
    /** Row ids with a claiming observer. A foreground download may
     * co-observe a row a reattach observer claimed (see [observeRow]) —
     * the claim only records who runs the install's cleanup. */
    private val observedIds = mutableSetOf<String>()
    /** Reattach observer jobs/rows launched detached by [reattachPending].
     * Guarded by jobLock; a user cancel stops their runners and cancels the
     * observers so a reattach-driven install cannot land after the user
     * stopped the download (see [cancel]). */
    private val reattachJobs = mutableSetOf<Job>()
    private val reattachIds = mutableSetOf<String>()
    /** Per-row install mutex: a reattach observer and a foreground observer
     * may both reach COMPLETED for the same row; exactly one installs. */
    private val installLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    init {
        // A .tmp left behind means a previous process died mid-download
        // under the old random-suffix scheme; it is never resumable, so
        // sweep it. A .part is NEVER swept: it is the resume state (LA-P2),
        // and the end-to-end streaming SHA-256 makes a stale prefix safe —
        // it fails verification and is deleted instead of installing.
        modelDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".tmp", ignoreCase = true) }
            ?.forEach { it.delete() }
        // P4: reattach interrupted downloads (best-effort — Room may be
        // unavailable in unit-test contexts; a failure here must never break
        // construction).
        managerScope.launch { runCatching { reattachPending() } }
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

    private fun isInFlight(): Boolean = synchronized(jobLock) { currentJob?.isActive == true }

    /** Publishes [state] only if [job] is still the in-flight download. */
    private fun publishIfCurrent(job: Job, state: DownloadState) {
        synchronized(jobLock) {
            if (currentJob === job) _state.value = state
        }
    }

    /**
     * Turn 4 cancel-race fix: stop the engine runner for [downloadId] SYNCHRONOUSLY, on the calling thread.
     * [cancel] used to only launch the row pause in a separate coroutine, so a held response arriving before
     * that coroutine ran copied + committed — installing the file even though the state already read
     * Cancelled (ModelDownloadManagerTest:791 failed 3/3 on #208). [com.sovereign.lexiforge.ai.download.DownloadRuns.stop]
     * sets the live stop signal immediately, so the engine's copy loop and commit gate abort instead of
     * installing. The stop is durable: it marks the id, so a runner that registers afterwards starts
     * stopped (a point-in-time stop alone missed late registrants); the mark is cleared only by an explicit
     * (re)start. The async row transition (pause/cancel) still runs afterwards and lands the row in
     * PAUSED/CANCELLED. A no-op when no runner is registered. Callers only pass a non-null id, which implies
     * the host is already built (the id is set after [controller.start]).
     */
    private fun stopEngineNow(downloadId: String?) {
        if (downloadId == null) return
        host.runs.stop(downloadId)
    }

    @Synchronized
    fun download(tier: GgufTier, requiredFreeMb: Long = requiredFreeMbFor(tier)) {
        downloadInternal(tier, shared = false, requiredFreeMb)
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
        downloadInternal(tier, shared = true, requiredFreeMb)
    }

    private fun downloadInternal(tier: GgufTier, shared: Boolean, requiredFreeMb: Long) {
        // Turn 4: a new generation starts with no pending cancel (see
        // [cancelPending] — a cancel recorded for the previous generation
        // must not pause this one).
        synchronized(jobLock) { cancelPending = false }
        // R6: fail fast offline (SW-j10 shape: only publish when no download
        // is in flight, so a rejected second download never clobbers the
        // first one's Downloading state).
        if (!connectivityCheck()) {
            if (!isInFlight()) {
                _state.value = DownloadState.Failed(
                    "You're offline. Check your connection and try the download again.",
                )
            }
            return
        }
        if (shared) {
            val store = sharedStore
            if (store == null || !store.hasGrant()) {
                if (!isInFlight()) {
                    _state.value = DownloadState.Failed(
                        "Shared model folder is not set up. Choose a folder (Documents/.Sovereign_GGUFs) first — " +
                            "models are never downloaded privately.",
                    )
                }
                return
            }
            // SE-M2, fail-closed on the shared path: a tier without a catalog
            // SHA-256 pin never downloads. (The legacy path predates this and
            // skips the check when the pin is absent; the shared folder is
            // untrusted cross-app input, so the new path refuses instead.)
            if (expectedSha256ForTier(tier).isNullOrBlank()) {
                if (!isInFlight()) {
                    _state.value = DownloadState.Failed("No expected SHA-256 for ${tier.label} — refusing download")
                }
                return
            }
        }
        val freeMb = freeStorageMb(context.filesDir)
        if (freeMb < requiredFreeMb) {
            // Only publish the failure when no download is in flight: a
            // rejected second download must not clobber the first one's
            // Downloading state (SW-j10). The in-flight download is untouched.
            if (!isInFlight()) {
                _state.value = DownloadState.Failed(
                    "Need ${requiredFreeMb} MB free for ${tier.label}; only ${freeMb} MB available.",
                )
            }
            return
        }
        if (!meteredGate(tier)) return
        // Single-flight (old behaviour: starting a new download cancelled the
        // previous one). A different tier retires the in-flight download —
        // pause keeps its `.part` for resume. The same tier coalesces.
        synchronized(jobLock) {
            val active = currentJob?.takeIf { it.isActive }
            if (active != null && currentTier != tier) {
                stopEngineNow(currentDownloadId)
                currentDownloadId?.let { id -> managerScope.launch { runCatching { controller.pause(id) } } }
                active.cancel()
                currentJob = null
                currentDownloadId = null
            } else if (active != null) {
                return
            }
        }
        // Synchronous Downloading publish (old behaviour: the state is
        // Downloading before the first byte). The observer refines it with
        // the real resume offset and progress.
        val tierBytes = expectedBytesForTier(tier)
        val resumeFrom = partFileFor(tier, shared)
            .takeIf { it.exists() }
            ?.length()
            ?.takeIf { it in 1 until tierBytes }
            ?: 0L
        _state.value = DownloadState.Downloading(tier, resumeFrom, tierBytes)
        // LAZY start: the job must be registered as current BEFORE its body
        // runs, or its first publish (via publishIfCurrent) would be
        // suppressed as "not current" on a fast (mock) client.
        val job = managerScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]!!
            try {
                // Resume anything an earlier process left behind first.
                runCatching { reattachPending() }
                runDownload(tier, shared, self)
            } catch (error: CancellationException) {
                publishIfCurrent(self, DownloadState.Cancelled)
                throw error
            } finally {
                synchronized(jobLock) {
                    if (currentJob === self) {
                        currentJob = null
                        currentDownloadId = null
                    }
                }
                // LA-m9: the job has actually ended now — this is the
                // cooperative-cancel completion point, if a cancel was
                // requested. A normal completion leaves the request
                // timestamp at 0, so recordCancelLatency() no-ops.
                recordCancelLatency()
            }
        }
        synchronized(jobLock) {
            currentJob = job
            currentTier = tier
            currentShared = shared
        }
        job.start()
    }

    /** Destination + `.part` for one tier on one path (legacy models dir / shared cache dir). */
    private fun partFileFor(tier: GgufTier, shared: Boolean): File {
        val dir = if (shared) {
            File(context.cacheDir, "shared-gguf-downloads").apply { mkdirs() }
        } else {
            modelDir
        }
        return File(dir, "${tier.fileName}.part")
    }

    private fun destinationFor(tier: GgufTier, shared: Boolean): File {
        val dir = if (shared) {
            File(context.cacheDir, "shared-gguf-downloads").apply { mkdirs() }
        } else {
            modelDir
        }
        return File(dir, tier.fileName)
    }

    /**
     * P4: one download through the persistent engine. Starts (or reuses) the
     * Room row, then observes it until terminal: progress maps to
     * [DownloadState.Downloading], COMPLETED runs the post-commit install
     * (shared path only — the legacy path's install IS the engine commit),
     * FAILED/CANCELLED map to their states. The row is deleted after a
     * successful install, so reattach never installs twice.
     */
    private suspend fun runDownload(tier: GgufTier, shared: Boolean, job: Job) {
        // LA-P2: a pre-LA-P2 `<fileName>.tmp` is adopted so a cancelled
        // download from before the rename still resumes.
        if (shared) {
            val tempDir = File(context.cacheDir, "shared-gguf-downloads").apply { mkdirs() }
            val part = File(tempDir, "${tier.fileName}.part")
            val legacyTmp = File(tempDir, "${tier.fileName}.tmp")
            if (!part.exists() && legacyTmp.exists()) {
                runCatching { legacyTmp.renameTo(part) }
            }
        }
        val tierBytes = expectedBytesForTier(tier)
        val destination = destinationFor(tier, shared)
        val id = controller.start(
            DownloadController.StartRequest(
                url = tier.url,
                destination = destination.absolutePath,
                kind = DownloadRecord.KIND_MODEL,
                label = tier.label,
                ownerKey = tier.name,
                expectedBytes = tierBytes,
                expectedSha256 = expectedSha256ForTier(tier),
                authToken = null,
                priority = 0,
                networkType = DownloadNetworkType.ANY,
                progressIntervalMs = PROGRESS_INTERVAL_MS,
            ),
            // Turn 4: record the row id as soon as it exists — before the
            // runner is scheduled — and honor a cancel that landed while
            // the job was still starting (see [cancelPending]).
            onRowReady = { rowId ->
                synchronized(jobLock) {
                    currentDownloadId = rowId
                    if (cancelPending) {
                        cancelPending = false
                        stopEngineNow(rowId)
                        managerScope.launch { runCatching { controller.pause(rowId) } }
                    }
                }
            },
        )
        synchronized(jobLock) { currentDownloadId = id }
        observeRow(id, tier, shared, job)
    }

    /**
     * Observes one row until terminal. Progress publishes go through
     * [publishIfCurrent] (a reattached row's observer never clobbers the
     * foreground download's state); the post-commit install ALWAYS runs on
     * COMPLETED, whoever observes it. A foreground download that finds its
     * row already claimed by a reattach observer FOLLOWS it instead of
     * returning early — the install is serialized by a per-row mutex, so
     * exactly one observer installs and both publish the outcome. (An
     * early return here used to leave the state stuck on Downloading
     * whenever a reattach observer held the row.)
     */
    private suspend fun observeRow(id: String, tier: GgufTier, shared: Boolean, job: Job) {
        val claimed = synchronized(jobLock) { observedIds.add(id) }
        try {
            var terminal: DownloadRecord? = null
            host.dao.observe(id).filterNotNull().takeWhile { row ->
                when (row.status) {
                    DownloadStatus.QUEUED, DownloadStatus.RUNNING -> {
                        publishIfCurrent(
                            job,
                            DownloadState.Downloading(tier, row.downloadedBytes, row.totalBytes),
                        )
                        true
                    }
                    else -> {
                        terminal = row
                        false
                    }
                }
            }.collect {}
            val row = terminal ?: return
            when (row.status) {
                DownloadStatus.COMPLETED -> {
                    // Serialize the install across the claiming observer and
                    // any follower: the first installs + deletes the record,
                    // the second sees it gone and just publishes the outcome.
                    // installVerifiedFile is idempotent, so even a
                    // concurrent install is safe.
                    var installStopped = false
                    installLocks.getOrPut(id) { Mutex() }.withLock {
                        val current = host.dao.getDownload(id)
                        if (current != null && current.status == DownloadStatus.COMPLETED) {
                            // Cancel-after-commit gate: a user stop that lands
                            // after the transport CAS but before/during the
                            // install must not install. The COMPLETED row and
                            // the verified temp file stay for an explicit
                            // restart (the adopt path), untouched.
                            if (host.runs.isStopped(id)) {
                                installStopped = true
                            } else {
                                val observerContext = coroutineContext
                                try {
                                    if (shared) {
                                        val store = sharedStore
                                            ?: error("Shared model folder is not set up")
                                        val sha = current.expectedSha256
                                            ?: error("No expected SHA-256 for ${tier.label} — refusing download")
                                        store.installVerifiedFile(File(current.destination), tier, sha) {
                                            if (host.runs.isStopped(id)) {
                                                throw CancellationException("Download cancelled")
                                            }
                                            observerContext[Job]?.ensureActive()
                                        }
                                    }
                                    controller.deleteRecord(id)
                                } catch (e: CancellationException) {
                                    installStopped = true
                                    if (!coroutineContext.isActive) throw e
                                } catch (e: Exception) {
                                    // Install failed: the committed file is
                                    // uninstallable — delete it so a retry starts
                                    // clean, fail the row.
                                    runCatching { File(current.destination).delete() }
                                    host.dao.casStatus(
                                        id,
                                        listOf(DownloadStatus.COMPLETED.name),
                                        DownloadStatus.FAILED,
                                        e.message,
                                    )
                                }
                            }
                        }
                    }
                    val after = host.dao.getDownload(id)
                    if (installStopped) {
                        publishIfCurrent(job, DownloadState.Cancelled)
                    } else if (after == null) {
                        if (shared) publishIfCurrent(job, DownloadState.DoneShared(tier.fileName))
                        else publishIfCurrent(job, DownloadState.Done(File(row.destination)))
                    } else {
                        publishIfCurrent(
                            job,
                            DownloadState.Failed(after.error ?: "could not install into the shared folder"),
                        )
                    }
                }
                DownloadStatus.FAILED -> {
                    publishIfCurrent(job, DownloadState.Failed(row.error ?: "download failed"))
                    controller.onFailedEmitted(id)
                }
                DownloadStatus.PAUSED, DownloadStatus.CANCELLED -> {
                    publishIfCurrent(job, DownloadState.Cancelled)
                }
                else -> {}
            }
        } finally {
            if (claimed) synchronized(jobLock) { observedIds.remove(id) }
        }
    }

    /**
     * P4: reattach-on-launch. Live rows are rescheduled when no runner is
     * running (and observed, so a COMPLETED row still gets its install);
     * unreported FAILED rows surface once as [DownloadState.Failed] — only
     * when nothing else is in flight.
     */
    private suspend fun reattachPending() {
        // Q5: the stuck-download watchdog runs BEFORE the reattach
        // reschedule (see [DownloadController.sweepStuck]): a QUEUED row
        // with no runner anywhere past the give-up is failed here, and a
        // row past the grace is nudged. It must run first — reattachAll
        // would reschedule the stuck row and give it a runner, hiding the
        // stuck condition from the sweep. The failed rows are surfaced +
        // marked reported here, so the reattachAll below does not report
        // the same row a second time (the double-notification guard: a
        // failure is reported once).
        controller.sweepStuck(DownloadRecord.KIND_MODEL).forEach { row ->
            if (!isInFlight()) {
                _state.value = DownloadState.Failed(row.error ?: "download failed")
            }
            controller.onFailedEmitted(row.id)
        }
        val result = controller.reattachAll(DownloadRecord.KIND_MODEL)
        result.failedUnreported.forEach { row ->
            if (!isInFlight()) {
                _state.value = DownloadState.Failed(row.error ?: "download failed")
            }
            controller.onFailedEmitted(row.id)
        }
        result.live.forEach { row ->
            val tier = runCatching { GgufTier.valueOf(row.ownerKey) }.getOrNull() ?: return@forEach
            val shared = isSharedDestination(row.destination)
            val launched = managerScope.launch {
                val observerJob = coroutineContext[Job]!!
                runCatching { observeRow(row.id, tier, shared, observerJob) }
            }
            // Tracked so a user cancel can stop the runner + cancel this
            // detached observer (see [cancel]); otherwise a reattach install
            // could land after the user stopped the download.
            synchronized(jobLock) {
                reattachJobs += launched
                reattachIds += row.id
            }
            launched.invokeOnCompletion {
                synchronized(jobLock) {
                    reattachJobs -= launched
                    reattachIds -= row.id
                }
            }
        }
    }

    /** A destination under the shared-download cache dir belongs to the shared path; anything else is legacy. */
    private fun isSharedDestination(destination: String): Boolean {
        val sharedDir = runCatching { File(context.cacheDir, "shared-gguf-downloads") }.getOrNull()
            ?: return false
        return File(destination).parentFile == sharedDir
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
        if (!isInFlight()) {
            _state.value = DownloadState.MeteredConfirmationRequired(tier)
        }
        return false
    }

    /** One-shot: clears a terminal [DownloadState.Done] so reopening Settings never replays it. */
    @Synchronized
    fun consumeDone() {
        if (_state.value is DownloadState.Done || _state.value is DownloadState.DoneShared) {
            _state.value = DownloadState.Idle
        }
    }

    /**
     * P4: cancel the in-flight download. The row is PAUSED (not cancelled) —
     * the `.part` is kept for resume, exactly as the old `currentCall?.cancel()`
     * did. The state publishes Cancelled; [resume] restarts the same row.
     * The engine runner is stopped synchronously first (see [stopEngineNow]):
     * a held response arriving after cancel must not copy + commit the file.
     */
    @Synchronized
    fun cancel() {
        // LA-m9: stamp the request before anything else — the latency is
        // measured from here to the in-flight job actually ending.
        cancelRequestedAtMs.set(System.currentTimeMillis())
        // Turn 4: read the id/job and record a pending cancel atomically
        // under jobLock — the start callback takes the same lock, so either
        // it runs first (id set, stop below) or this runs first (flag set,
        // callback honors it). A split read could miss both.
        val id: String?
        val job: Job?
        val reattachJobsSnapshot: List<Job>
        val reattachIdsSnapshot: List<String>
        synchronized(jobLock) {
            id = currentDownloadId
            job = currentJob
            if (id == null && job != null && job.isActive) cancelPending = true
            reattachJobsSnapshot = reattachJobs.toList()
            reattachIdsSnapshot = reattachIds.toList()
        }
        if (id != null) stopEngineNow(id)
        // Reattach observers are detached from the foreground job: stop their
        // runners, pause their rows, and cancel the observers so no
        // reattach-driven install lands after this cancel.
        reattachIdsSnapshot.filter { it != id }.forEach { rid ->
            stopEngineNow(rid)
            managerScope.launch { runCatching { controller.pause(rid) } }
        }
        reattachJobsSnapshot.forEach { it.cancel() }
        if (id != null) managerScope.launch { runCatching { controller.pause(id) } }
        if (job == null || !job.isActive) {
            _state.value = DownloadState.Cancelled
            // Nothing in flight: the cancel completes here, not later.
            recordCancelLatency()
            return
        }
        // LA-m9: a job cancelled before its body ever ran has no finally
        // block to record the latency — record it when the job completes.
        // For a started job this is a no-op (the finally records first and
        // consumes the timestamp atomically).
        job.invokeOnCompletion { recordCancelLatency() }
        job.cancel()
        _state.value = DownloadState.Cancelled
    }

    /**
     * LA-m9: consume the pending cancel request and record how long the
     * cooperative cancel took. No-op when no cancel was requested (a
     * normal completion never fabricates a latency). Called from the
     * download job's finally block when the job actually ends, and
     * directly from [cancel] when nothing was in flight.
     */
    private fun recordCancelLatency() {
        val requestedAt = cancelRequestedAtMs.getAndSet(0L)
        if (requestedAt == 0L) return
        // No Log call here on purpose: android.util.Log throws in plain JVM
        // unit tests, and cancel() is exercised by them. The measurement
        // itself (lastCancelLatencyMs vs CANCEL_LATENCY_BUDGET_MS) is the
        // deliverable; diagnostics read the field.
        lastCancelLatencyMs = System.currentTimeMillis() - requestedAt
    }

    /** P4: pause the in-flight download (part kept, resumable via [resume]). Visible result is the same as [cancel]. */
    @Synchronized
    fun pause() = cancel()

    /** P4: resume the last download (paused or failed) from its `.part`. A no-op when nothing was ever started. */
    @Synchronized
    fun resume() {
        val tier = synchronized(jobLock) { currentTier } ?: return
        val shared = synchronized(jobLock) { currentShared }
        if (isInFlight()) return
        downloadInternal(tier, shared, requiredFreeMbFor(tier))
    }

    /** P4: retry the last download after a failure, from its `.part`. A no-op when nothing was ever started. */
    @Synchronized
    fun retry() = resume()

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
        val wasInFlightTarget = synchronized(jobLock) { currentTier?.fileName == fileName }
        if (wasInFlightTarget) {
            val id = synchronized(jobLock) { currentDownloadId }
            stopEngineNow(id)
            if (id != null) managerScope.launch { runCatching { controller.pause(id) } }
            synchronized(jobLock) {
                currentJob?.cancel()
                currentJob = null
                currentDownloadId = null
                currentTier = null
            }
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
        if (removed && !wasInFlightTarget && !isInFlight()) _state.value = DownloadState.Idle
        return removed
    }

    // Companion is visible (not private): requiredFreeMbFor is pinned by
    // ModelDownloadManagerTest (SPEC §7 table: LITE 982 / BALANCED 2,234 /
    // PRO 4,210 MB).
    companion object {
        /** Progress-report interval for engine runs started from this manager. */
        const val PROGRESS_INTERVAL_MS = 1000L

        /** LA-m9: cooperative-cancel latency budget — see [lastCancelLatencyMs]. */
        const val CANCEL_LATENCY_BUDGET_MS = 150L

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
