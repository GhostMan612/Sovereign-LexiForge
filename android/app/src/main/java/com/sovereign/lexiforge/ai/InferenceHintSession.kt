// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.annotation.SuppressLint
import android.os.Build
import android.os.PerformanceHintManager
import android.os.Process

/**
 * BG-P3: ADPF `PerformanceHintManager` hint session for the GGUF inference
 * loop. One session per generation: created around the native generate call
 * with the target duration set from the per-token time, closed when the turn
 * ends, with the actual work duration reported so ADPF can adapt.
 *
 * The target duration is an initial estimate, not a measurement: 50 ms
 * (≈ 20 tok/s) until LA-P8 measures the real per-token time on the Moto G,
 * at which point [updateTargetWorkDuration] replaces it without a call-site
 * change. Whether ADPF hints measurably change llama.cpp decode on the
 * Dimensity 6300 is unverifiable-from-repo until the device leg runs — the
 * Moto G tok/s comparison (hint vs no-hint) is BG-P3's verification, not
 * this class.
 *
 * The session covers the JNI calling thread only ([Process.myTid] at
 * [begin] time). llama.cpp's own worker threads are not visible from
 * Kotlin; covering them would need a JNI-side tid handoff, which is future
 * work, recorded here rather than silently assumed.
 *
 * Safe with a null [manager] (API < 31, or the service unavailable): every
 * call is a no-op and [begin] returns null. [apiLevel] is injectable so JVM
 * tests can exercise the session lifecycle (`Build.VERSION.SDK_INT` is 0
 * under JVM unit tests).
 */
class InferenceHintSession(
    private val manager: PerformanceHintManager?,
    private val targetWorkDurationNanos: Long = DEFAULT_TARGET_WORK_DURATION_NANOS,
    private val apiLevel: Int = Build.VERSION.SDK_INT,
    private val threadIdProvider: () -> Int = { Process.myTid() },
    private val onLog: (String) -> Unit = {},
) {
    private var session: PerformanceHintManager.Session? = null

    // @SuppressLint("NewApi") on the four methods below: the API-31 guard is
    // the injected [apiLevel] (defaulting to Build.VERSION.SDK_INT), which
    // lint cannot see through. begin() returns null below API 31 and session
    // stays null, so the other three no-op; construction is additionally
    // behind an SDK_INT >= S check in LexiForgeApp.
    /** Creates the hint session for the calling thread; null when ADPF is unavailable or creation fails. */
    @SuppressLint("NewApi")
    fun begin(): PerformanceHintManager.Session? {
        if (apiLevel < Build.VERSION_CODES.S) return null
        // Local copy: smart casts on the property do not survive into the
        // runCatching lambda below (same lesson as ThermalGuard).
        val pm = manager ?: return null
        if (session != null) return session
        val created = runCatching {
            pm.createHintSession(intArrayOf(threadIdProvider()), targetWorkDurationNanos)
        }.onFailure { error ->
            onLog("ADPF hint session creation failed: ${error.message}")
        }.getOrNull()
        session = created
        return created
    }

    /** Reports the measured duration of the completed unit of work (one generate call). No-op without a session. */
    @SuppressLint("NewApi")
    fun reportActualWorkDuration(actualDurationNanos: Long) {
        val s = session ?: return
        runCatching { s.reportActualWorkDuration(actualDurationNanos) }
    }

    /** Replaces the target duration (e.g. from a measured per-token time). No-op without a session. */
    @SuppressLint("NewApi")
    fun updateTargetWorkDuration(targetDurationNanos: Long) {
        val s = session ?: return
        runCatching { s.updateTargetWorkDuration(targetDurationNanos) }
    }

    /** Closes the session; safe to call without [begin]. */
    @SuppressLint("NewApi")
    fun close() {
        val s = session ?: return
        session = null
        runCatching { s.close() }
    }

    companion object {
        /**
         * Initial target for one decode step: 50 ms ≈ 20 tok/s on the Moto G
         * Dimensity 6300. A placeholder until LA-P8 measures the real
         * per-token time — recorded here, not asserted as a measurement.
         */
        const val DEFAULT_TARGET_WORK_DURATION_NANOS = 50_000_000L
    }
}
