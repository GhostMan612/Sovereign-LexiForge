// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): adapted from PocketPal AI's download package
// (github.com/a-ghorbani/pocketpal-ai @ f83a909, MIT License,
// Copyright (c) 2024 Asghar Ghorbani) — DownloadRuns.kt, renamed for LexiForge
// (StopSignal / DownloadRuns). Unchanged in behaviour: per-destination mutexes
// serialize runs and starts for one destination, and the stop-signal registry
// lets a pause/cancel from the UI stop a runner in another component
// (WorkManager worker, UIDT job service) without shared mutable state.

package com.sovereign.lexiforge.ai.download

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import java.util.concurrent.ConcurrentHashMap

/** Cooperative stop for one engine run. `user` distinguishes a user pause/cancel (part kept, row PAUSED) from a system stop (row re-queued). */
class StopSignal {
    @Volatile
    var stopped = false
        private set

    @Volatile
    var userStop = false
        private set

    @Volatile
    var call: Call? = null

    fun stop(user: Boolean) {
        if (user) userStop = true
        stopped = true
        call?.cancel()
    }
}

/** In-process registry: one mutex per destination (runs + starts), one stop-signal set per download id. */
class DownloadRuns {
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val startLocks = ConcurrentHashMap<String, Mutex>()
    private val signals = ConcurrentHashMap<String, Set<StopSignal>>()
    /**
     * Turn 4 cancel-race fix: ids with a durable user stop (see [stop]).
     * A runner that registers for a marked id starts stopped, so a stop
     * issued before the runner exists still takes effect. Cleared only by
     * [clearStop] on an explicit (re)start. In-memory only: a process
     * restart starts with no marks, and a stopped row is PAUSED by then,
     * so the engine's entry CAS refuses it anyway.
     */
    private val stoppedIds = ConcurrentHashMap.newKeySet<String>()

    suspend fun <T> withDestinationLock(destination: String, block: suspend () -> T): T =
        locks.computeIfAbsent(destination) { Mutex() }.withLock { block() }

    suspend fun <T> withStartLock(destination: String, block: suspend () -> T): T =
        startLocks.computeIfAbsent(destination) { Mutex() }.withLock { block() }

    fun register(downloadId: String): StopSignal {
        val signal = StopSignal()
        // Turn 4 cancel-race fix: a runner that registers AFTER the user
        // cancelled must not run with a fresh, unstopped signal — the stop
        // is durable until an explicit (re)start clears it (see [stop] /
        // [clearStop]). Without this, a late-registered runner outran the
        // async row pause and committed the file after cancel.
        if (downloadId in stoppedIds) signal.stop(user = false)
        signals.merge(downloadId, setOf(signal)) { live, added -> live + added }
        return signal
    }

    fun unregister(downloadId: String, signal: StopSignal) {
        signals.computeIfPresent(downloadId) { _, live -> (live - signal).ifEmpty { null } }
    }

    /**
     * User stop for [downloadId]: marks the id stopped AND stops every live
     * signal. The mark is what makes the stop durable — a runner that
     * registers afterwards (see [register]) starts stopped, so the engine
     * aborts before copying or committing. The mark is cleared only by an
     * explicit (re)start ([clearStop], called from [DownloadController]
     * start/resume/retry) — never by a scheduler, a reattach, or a runner
     * finishing — so a cancelled download cannot resurrect itself.
     */
    fun stop(downloadId: String) {
        stoppedIds += downloadId
        stopSignals(downloadId)
    }

    /**
     * Stop the live signals for [downloadId] WITHOUT marking it stopped.
     * Used by the schedulers' `cancelRunners`: a scheduler stops the old
     * runner as part of starting a new one, and marking here would poison
     * the fresh run (production [DownloadScheduler.schedule] calls
     * `cancelRunners` before scheduling). Only a user cancel ([stop])
     * marks.
     */
    fun stopSignals(downloadId: String) {
        signals[downloadId]?.forEach { it.stop(user = false) }
    }

    /** Clear a durable stop when a download is explicitly (re)started for [downloadId]. */
    fun clearStop(downloadId: String) {
        stoppedIds -= downloadId
    }

    /** True while [downloadId] carries a durable user stop (see [stop]). Managers consult this after transport commit so a cancel that lands during the install phase still prevents the install. */
    fun isStopped(downloadId: String): Boolean = downloadId in stoppedIds

    fun isActive(downloadId: String): Boolean = !signals[downloadId].isNullOrEmpty()

    companion object {
        val process = DownloadRuns()
    }
}
