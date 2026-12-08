// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): test-only [RunnerScheduler] that runs the engine as a
// CHILD of the calling coroutine (the test's backgroundScope), instead of in
// WorkManager / a JobService. The child relationship matters: the manager's
// row observer publishes Downloading while the engine blocks, and virtual
// time (runTest) controls the engine's backoff/stall sleeps. A synchronous
// scheduler would deadlock the observer tests.

package com.sovereign.lexiforge.ai.download

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class InlineRunnerScheduler(
    private val scope: CoroutineScope,
    private val runs: DownloadRuns,
    private val engineFactory: () -> ResumableDownloadEngine,
) : RunnerScheduler {
    private val jobs = mutableMapOf<String, Job>()

    override suspend fun schedule(
        downloadId: String,
        totalBytes: Long,
        progressIntervalMs: Long,
    ) {
        synchronized(jobs) {
            if (jobs[downloadId]?.isActive == true) return
        }
        val job = scope.launch {
            val signal = runs.register(downloadId)
            try {
                engineFactory().run(downloadId, signal, progressIntervalMs)
            } finally {
                runs.unregister(downloadId, signal)
            }
        }
        synchronized(jobs) { jobs[downloadId] = job }
    }

    override suspend fun cancelRunners(downloadId: String) {
        // Turn 4: non-marking stop — a scheduler stops the old runner as
        // part of starting a new one; the marking stop() would poison the
        // fresh run. Only a user cancel marks (see DownloadRuns.stop).
        runs.stopSignals(downloadId)
        val job = synchronized(jobs) { jobs.remove(downloadId) }
        job?.cancel()
    }

    override suspend fun hasRunner(downloadId: String): Boolean =
        synchronized(jobs) { jobs[downloadId]?.isActive == true }
}
