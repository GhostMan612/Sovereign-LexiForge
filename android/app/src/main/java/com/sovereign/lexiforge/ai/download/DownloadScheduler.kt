// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): adapted from PocketPal AI's download package
// (github.com/a-ghorbani/pocketpal-ai @ f83a909, MIT License,
// Copyright (c) 2024 Asghar Ghorbani) — DownloadScheduler.kt.
// VERIFIED (by reading the source, not assumed): BOTH paths are live.
// `schedule()` tries the API-34+ JobScheduler user-initiated job (UIDT)
// FIRST and falls back to WorkManager only when UIDT throws or returns
// non-SUCCESS; below API 34 it is WorkManager-only. The Moto G (API 36)
// therefore takes the UIDT path in production; WorkManager is the fallback
// and the pre-34 path.
// LexiForge adaptations:
// - No `androidx.concurrent.futures.await` (that needs the concurrent-futures
//   artifact): the ListenableFuture results are awaited with a blocking get()
//   on Dispatchers.IO instead — no new dependency.
// - `JobSchedulerUidt` is created lazily only on API 34+ (PocketPal builds it
//   eagerly as a default argument); the job id is masked non-negative.
// - No android.util.Log (see engine note — the row is the observability).

package com.sovereign.lexiforge.ai.download

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.annotation.RequiresApi
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** How a download run is started/stopped. Production: [DownloadScheduler]. Tests: an inline runner. */
interface RunnerScheduler {
    suspend fun schedule(
        downloadId: String,
        totalBytes: Long,
        progressIntervalMs: Long = DownloadWorker.DEFAULT_PROGRESS_INTERVAL,
    )

    suspend fun cancelRunners(downloadId: String)

    suspend fun hasRunner(downloadId: String): Boolean
}

interface UidtPort {
    fun schedule(job: JobInfo): Int
    fun cancel(jobId: Int)
    fun isPending(jobId: Int): Boolean
}

interface WorkPort {
    fun enqueue(downloadId: String, progressIntervalMs: Long)
    suspend fun cancel(downloadId: String)
    suspend fun hasUnfinished(downloadId: String): Boolean
}

class WorkManagerPort(context: Context) : WorkPort {
    private val workManager = WorkManager.getInstance(context)

    override fun enqueue(downloadId: String, progressIntervalMs: Long) {
        workManager.enqueueUniqueWork(
            DownloadScheduler.workName(downloadId),
            ExistingWorkPolicy.REPLACE,
            DownloadWorker.createWorkRequest(downloadId, progressIntervalMs),
        )
    }

    override suspend fun cancel(downloadId: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                workManager.cancelUniqueWork(DownloadScheduler.workName(downloadId))
                    .result.get(10, TimeUnit.SECONDS)
            }
        }
    }

    override suspend fun hasUnfinished(downloadId: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                workManager.getWorkInfosForUniqueWork(DownloadScheduler.workName(downloadId))
                    .get(10, TimeUnit.SECONDS)
                    .any { !it.state.isFinished }
            }.getOrDefault(false)
        }
}

@RequiresApi(34)
class JobSchedulerUidt(private val context: Context) : UidtPort {
    private val jobs: JobScheduler by lazy {
        context.getSystemService(JobScheduler::class.java).forNamespace(NAMESPACE)
    }

    override fun schedule(job: JobInfo): Int = jobs.schedule(job)

    override fun cancel(jobId: Int) = jobs.cancel(jobId)

    override fun isPending(jobId: Int): Boolean = jobs.getPendingJob(jobId) != null

    companion object {
        const val NAMESPACE = "downloads"
    }
}

class DownloadScheduler(
    private val context: Context,
    private val runs: DownloadRuns,
    private val work: WorkPort = WorkManagerPort(context),
    private val uidtFactory: () -> UidtPort? = {
        if (Build.VERSION.SDK_INT >= 34) JobSchedulerUidt(context) else null
    },
) : RunnerScheduler {

    /** Cached: the factory builds a new port per call, and the port holds a lazy JobScheduler. */
    private val uidt: UidtPort? by lazy { uidtFactory() }

    override suspend fun schedule(downloadId: String, totalBytes: Long, progressIntervalMs: Long) {
        cancelRunners(downloadId)
        if (Build.VERSION.SDK_INT >= 34 && scheduleUserInitiated(downloadId, totalBytes, progressIntervalMs)) {
            return
        }
        work.enqueue(downloadId, progressIntervalMs)
    }

    override suspend fun cancelRunners(downloadId: String) {
        runCatching { work.cancel(downloadId) }
        if (Build.VERSION.SDK_INT >= 34) uidt?.cancel(jobId(downloadId))
        // Turn 4: non-marking stop — schedule() calls cancelRunners before
        // scheduling the fresh run, and the marking stop() would poison it.
        // Only a user cancel marks (see DownloadRuns.stop).
        runs.stopSignals(downloadId)
    }

    override suspend fun hasRunner(downloadId: String): Boolean =
        runs.isActive(downloadId) ||
            (Build.VERSION.SDK_INT >= 34 && uidt?.isPending(jobId(downloadId)) == true) ||
            work.hasUnfinished(downloadId)

    @RequiresApi(34)
    private fun scheduleUserInitiated(downloadId: String, totalBytes: Long, progressIntervalMs: Long): Boolean {
        val port = uidt ?: return false
        val job = JobInfo.Builder(jobId(downloadId), ComponentName(context, DownloadJobService::class.java))
            .setUserInitiated(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setBackoffCriteria(UIDT_BACKOFF_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setExtras(
                PersistableBundle().apply {
                    putString(DownloadJobService.KEY_DOWNLOAD_ID, downloadId)
                    putLong(DownloadJobService.KEY_PROGRESS_INTERVAL, progressIntervalMs)
                },
            )
            .apply { if (totalBytes > 0) setEstimatedNetworkBytes(totalBytes, JobInfo.NETWORK_BYTES_UNKNOWN.toLong()) }
            .build()
        val result = try {
            port.schedule(job)
        } catch (_: Exception) {
            return false
        }
        return result == JobScheduler.RESULT_SUCCESS
    }

    companion object {
        private const val UIDT_BACKOFF_MS = 30_000L
        fun workName(downloadId: String) = "download_$downloadId"
        fun jobId(downloadId: String) = downloadId.hashCode() and Int.MAX_VALUE
    }
}
