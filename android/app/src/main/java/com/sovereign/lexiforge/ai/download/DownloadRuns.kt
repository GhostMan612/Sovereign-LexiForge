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

    suspend fun <T> withDestinationLock(destination: String, block: suspend () -> T): T =
        locks.computeIfAbsent(destination) { Mutex() }.withLock { block() }

    suspend fun <T> withStartLock(destination: String, block: suspend () -> T): T =
        startLocks.computeIfAbsent(destination) { Mutex() }.withLock { block() }

    fun register(downloadId: String): StopSignal {
        val signal = StopSignal()
        signals.merge(downloadId, setOf(signal)) { live, added -> live + added }
        return signal
    }

    fun unregister(downloadId: String, signal: StopSignal) {
        signals.computeIfPresent(downloadId) { _, live -> (live - signal).ifEmpty { null } }
    }

    fun stop(downloadId: String) {
        signals[downloadId]?.forEach { it.stop(user = false) }
    }

    fun isActive(downloadId: String): Boolean = !signals[downloadId].isNullOrEmpty()

    companion object {
        val process = DownloadRuns()
    }
}
