// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): adapted from PocketPal AI's download package
// (github.com/a-ghorbani/pocketpal-ai @ f83a909, MIT License,
// Copyright (c) 2024 Asghar Ghorbani) — DownloadController.kt.
// Start / pause / resume / retry / cancel with per-destination dedupe: the
// newest live row for a destination wins, older live rows are retired, and a
// FAILED/PAUSED row is reused (its `.part` resumes) instead of starting over.
// LexiForge additions: `kind` / `label` / `ownerKey` / `expectedSha256` ride
// the start request into the row (the engine verifies the SHA); `reattachAll`
// (reattach-on-launch for one manager kind) replaces the single-id reattach.

package com.sovereign.lexiforge.ai.download

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class DownloadController(
    private val dao: DownloadRecordDao,
    private val runs: DownloadRuns,
    private val scheduler: RunnerScheduler,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    data class StartRequest(
        val url: String,
        val destination: String,
        val kind: String,
        val label: String,
        val ownerKey: String,
        val expectedBytes: Long,
        val expectedSha256: String?,
        val authToken: String?,
        val priority: Int,
        val networkType: DownloadNetworkType,
        val progressIntervalMs: Long,
    )

    suspend fun start(request: StartRequest, onRowReady: ((String) -> Unit)? = null): String = withContext(io) {
        runs.withStartLock(request.destination) { startLocked(request, onRowReady) }
    }

    private suspend fun startLocked(request: StartRequest, onRowReady: ((String) -> Unit)? = null): String {
        val rows = dao.byDestination(request.destination)
        val reusable = rows.firstOrNull { it.status in REUSABLE }
            ?.takeIf { dao.requeue(it.id, REUSABLE_NAMES) == 1 }
        val kept = reusable ?: insert(request)
        // Turn 4: an explicit (re)start clears any durable user stop for
        // this row, so the freshly scheduled runner registers unstopped.
        // This runs BEFORE onRowReady below: a cancel that lands after the
        // row is published must survive (its mark is for the new run).
        runs.clearStop(kept.id)
        // Turn 4: publish the row id to the caller BEFORE the runner is
        // scheduled. The manager records it here (not only after start()
        // returns) so a cancel() that lands while the start is still in
        // flight observes a tracked id instead of racing the job's startup
        // — the runner is scheduled only after this fires.
        onRowReady?.invoke(kept.id)
        // Only a reused row whose URL changed discards its `.part`: the
        // prefix belongs to a different file. A fresh row INHERITS any
        // `.part` on disk as resume state — deleting it here used to
        // destroy the resume prefix every fresh start (so a pre-written
        // half-part was silently re-downloaded from zero, and the
        // truncated / Content-Range tests saw Done instead of Failed).
        val deletePart = reusable != null && reusable.url != request.url
        if (reusable != null) {
            dao.setAuthToken(kept.id, request.authToken)
            if (deletePart) dao.resetResource(kept.id, request.url)
        }
        rows.filter { it.id != kept.id && it.status in LIVE }.forEach { retire(it) }
        if (deletePart) {
            scheduler.cancelRunners(kept.id)
            deletePart(request.destination)
        }
        scheduler.schedule(kept.id, if (deletePart) 0 else kept.totalBytes, request.progressIntervalMs)
        return kept.id
    }

    suspend fun pause(downloadId: String) = withContext(io) {
        dao.casStatus(downloadId, ACTIVE_NAMES, DownloadStatus.PAUSED)
        scheduler.cancelRunners(downloadId)
    }

    suspend fun resume(downloadId: String) = withContext(io) {
        if (dao.requeue(downloadId, listOf(DownloadStatus.PAUSED.name)) == 1) {
            // Explicit restart: clear any durable user stop (see [DownloadRuns.clearStop]).
            runs.clearStop(downloadId)
            scheduler.schedule(downloadId, dao.getDownload(downloadId)?.totalBytes ?: 0)
        }
    }

    suspend fun retry(downloadId: String) = withContext(io) {
        if (dao.requeue(downloadId, listOf(DownloadStatus.FAILED.name)) == 1) {
            // Explicit restart: clear any durable user stop (see [DownloadRuns.clearStop]).
            runs.clearStop(downloadId)
            scheduler.schedule(downloadId, dao.getDownload(downloadId)?.totalBytes ?: 0)
        }
    }

    /** Cancel and drop the resume state. LexiForge's managers do NOT use this for their cancel() — their cancel keeps the `.part` for resume, so they call [pause] instead. */
    suspend fun cancel(downloadId: String): Unit = withContext(io) {
        val row = dao.getDownload(downloadId) ?: return@withContext
        if (dao.casStatus(downloadId, REUSABLE_NAMES, DownloadStatus.CANCELLED, CANCELLED_ERROR) == 1) {
            scheduler.cancelRunners(downloadId)
            deletePart(row.destination)
            // Terminal row: the entry CAS refuses CANCELLED rows, so the
            // durable mark is no longer needed to stop late registrants —
            // clear it instead of leaking one entry per user cancel.
            runs.clearStop(downloadId)
        }
    }

    suspend fun active(): List<DownloadRecord> = withContext(io) {
        val all = dao.getAllDownloads().first()
        val newest = all.filter { it.status in LIVE }
            .groupBy { it.destination }
            .map { (_, rows) ->
                val sorted = rows.sortedByDescending { it.createdAt }
                sorted.drop(1).forEach { retire(it) }
                sorted.first()
            }
        val liveDestinations = newest.map { it.destination }.toSet()
        newest + all.filter {
            it.status == DownloadStatus.FAILED && it.failureUnreported && it.destination !in liveDestinations
        }
    }

    /** Reattach one row after a process restart: a live row with no runner is rescheduled; a superseded row is retired. Returns the row (or null). */
    suspend fun reattach(downloadId: String): DownloadRecord? = withContext(io) {
        val row = dao.getDownload(downloadId) ?: return@withContext null
        if (row.status !in ACTIVE) return@withContext row
        val newestLive = dao.byDestination(row.destination).firstOrNull { it.status in LIVE }
        when {
            newestLive == null -> {}
            newestLive.id != row.id -> retire(row)
            !scheduler.hasRunner(row.id) -> scheduler.schedule(row.id, row.totalBytes)
        }
        row
    }

    /**
     * Reattach-on-launch for one manager kind (MODEL or LEXICON): every live
     * row is reattached (a runner is scheduled when none is running), and
     * every unreported FAILED row is returned so the manager can surface it
     * once. Call once from the manager's init.
     */
    suspend fun reattachAll(kind: String): ReattachResult = withContext(io) {
        val rows = dao.byKind(kind)
        val live = mutableListOf<DownloadRecord>()
        val failed = mutableListOf<DownloadRecord>()
        for (row in rows) {
            when (row.status) {
                DownloadStatus.QUEUED, DownloadStatus.RUNNING, DownloadStatus.PAUSED -> {
                    reattach(row.id)?.let { live += it }
                }
                DownloadStatus.FAILED -> if (row.failureUnreported) failed += row
                else -> {}
            }
        }
        ReattachResult(live = live, failedUnreported = failed)
    }

    data class ReattachResult(
        val live: List<DownloadRecord>,
        val failedUnreported: List<DownloadRecord>,
    )

    suspend fun onFailedEmitted(downloadId: String) = withContext(io) { dao.markFailureReported(downloadId) }

    /**
     * Q5 (REA auto-copy): the stuck-download watchdog (QuickDic's
     * `checkStuckDownload`, adapted — see [StuckDownloadWatchdog]).
     * Sweeps the QUEUED rows of one kind: a row past the grace with no
     * runner anywhere is rescheduled (nudged), a row past the give-up
     * with no runner anywhere is FAILED with [StuckDownloadWatchdog.STUCK_ERROR]
     * and returned so the manager can surface it once. Returns the rows
     * failed by this sweep (empty when nothing was stuck). A failure here
     * never aborts the sweep: one row's scheduling failure must not hide
     * the next stuck row.
     *
     * The managers run this BEFORE [reattachAll] in their reattach pass:
     * reattach would reschedule the stuck row and give it a runner,
     * hiding the stuck condition from the sweep. The failed rows are
     * surfaced + marked reported before `reattachAll` runs, so the
     * reattach pass does not report the same row a second time (the
     * double-notification guard: a failure is reported once).
     */
    suspend fun sweepStuck(kind: String): List<DownloadRecord> = withContext(io) {
        val failed = mutableListOf<DownloadRecord>()
        for (row in dao.byKind(kind)) {
            if (row.status != DownloadStatus.QUEUED) continue
            when (StuckDownloadWatchdog.check(row, clock(), scheduler.hasRunner(row.id))) {
                StuckDownloadWatchdog.Action.Ok -> {}
                StuckDownloadWatchdog.Action.Reschedule -> runCatching {
                    scheduler.schedule(row.id, row.totalBytes)
                }
                StuckDownloadWatchdog.Action.Fail -> {
                    if (dao.casStatus(
                            row.id,
                            listOf(DownloadStatus.QUEUED.name),
                            DownloadStatus.FAILED,
                            StuckDownloadWatchdog.STUCK_ERROR,
                        ) == 1
                    ) {
                        dao.getDownload(row.id)?.let { failed += it }
                    }
                }
            }
        }
        failed
    }

    suspend fun deleteRecord(downloadId: String) = withContext(io) {
        dao.getDownload(downloadId)?.let { dao.deleteDownload(it) }
        // Row gone: clear any durable stop mark so it cannot leak (or poison
        // a future row that happens to reuse this id) — see [cancel].
        runs.clearStop(downloadId)
    }

    private suspend fun insert(request: StartRequest): DownloadRecord =
        DownloadRecord(
            id = newId(),
            url = request.url,
            destination = request.destination,
            kind = request.kind,
            label = request.label,
            ownerKey = request.ownerKey,
            totalBytes = request.expectedBytes,
            downloadedBytes = 0,
            status = DownloadStatus.QUEUED,
            priority = request.priority,
            networkType = request.networkType,
            createdAt = clock(),
            authToken = request.authToken,
            expectedSha256 = request.expectedSha256,
        ).also { dao.insertDownload(it) }

    private suspend fun retire(row: DownloadRecord) {
        dao.casStatus(row.id, LIVE_NAMES, DownloadStatus.CANCELLED)
        scheduler.cancelRunners(row.id)
        runs.clearStop(row.id)
    }

    private suspend fun deletePart(destination: String) {
        runs.withDestinationLock(destination) {
            File(destination + ResumableDownloadEngine.PART_SUFFIX).delete()
        }
    }

    companion object {
        const val CANCELLED_ERROR = "Download cancelled by user"
        private val ACTIVE = setOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING)
        private val LIVE = ACTIVE + DownloadStatus.PAUSED
        private val REUSABLE = LIVE + DownloadStatus.FAILED
        private val ACTIVE_NAMES = ACTIVE.map { it.name }
        private val LIVE_NAMES = LIVE.map { it.name }
        private val REUSABLE_NAMES = REUSABLE.map { it.name }
    }
}
