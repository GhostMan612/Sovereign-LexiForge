// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): adapted from PocketPal AI's download package
// (github.com/a-ghorbani/pocketpal-ai @ f83a909, MIT License,
// Copyright (c) 2024 Asghar Ghorbani) — DownloadWorker.kt.
// The worker runs the TRANSPORT only (engine.run). The post-commit install
// (shared-folder copy, lexicon gunzip+swap) runs in the owning manager, which
// observes the row — so the worker never needs a LexiconRepository or a
// SharedGgufStore, and a dead process between transport-complete and install
// is repaired by reattach-on-launch. RESCHEDULE maps to Result.retry()
// (WorkManager's exponential backoff then applies on top of the engine's
// own in-run backoff).

package com.sovereign.lexiforge.ai.download

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.sovereign.lexiforge.ai.HttpClients
import java.util.concurrent.TimeUnit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkRequest
import androidx.work.workDataOf

class DownloadWorker @JvmOverloads constructor(
    context: Context,
    params: WorkerParameters,
    private val host: DownloadEngineHost = DownloadEngineHost.real(context),
    private val runs: DownloadRuns = DownloadRuns.process,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val downloadId = inputData.getString(KEY_DOWNLOAD_ID) ?: return Result.failure()
        val progressInterval = inputData.getLong(KEY_PROGRESS_INTERVAL, DEFAULT_PROGRESS_INTERVAL)
        Log.d(TAG, "Running download $downloadId (attempt $runAttemptCount)")
        val row = host.dao.getDownload(downloadId) ?: return Result.success()
        val engine = host.engine(clientFor(row))
        val signal = runs.register(downloadId)
        return try {
            when (engine.run(downloadId, signal, progressInterval)) {
                ResumableDownloadEngine.Outcome.RESCHEDULE -> Result.retry()
                ResumableDownloadEngine.Outcome.DONE -> Result.success()
            }
        } finally {
            runs.unregister(downloadId, signal)
        }
    }

    /** The lexicon client has the shorter read timeout; the model client the longer one. */
    private fun clientFor(row: DownloadRecord) =
        if (row.kind == DownloadRecord.KIND_LEXICON) HttpClients.lexicon() else HttpClients.model()

    companion object {
        private const val TAG = "DownloadWorker"
        const val KEY_DOWNLOAD_ID = "download_id"
        const val KEY_PROGRESS_INTERVAL = "progress_interval"
        const val DEFAULT_PROGRESS_INTERVAL = 1000L // 1 second default

        fun createWorkRequest(downloadId: String, progressInterval: Long = DEFAULT_PROGRESS_INTERVAL): OneTimeWorkRequest {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            return OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(constraints)
                .setInputData(
                    workDataOf(
                        KEY_DOWNLOAD_ID to downloadId,
                        KEY_PROGRESS_INTERVAL to progressInterval,
                    ),
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS,
                )
                .build()
        }
    }
}
