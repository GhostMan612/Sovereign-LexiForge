// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * BG-P1, instrumentation-only half: polls the ADPF thermal headroom and
 * logs the band, so the LA-P8 threshold run can calibrate the shedding
 * ladder against real headroom + tok/s on the Moto G. No shedding here:
 * nothing in this class changes thread counts, defers turns, or halts
 * inference — the ladder (BG-D2) is queued behind the LA-P8 run.
 *
 * Semantics (Android Thermal API docs): `getThermalHeadroom` returns 0.0
 * (no throttling) to 1.0 (the SEVERE threshold), and may exceed 1.0; it
 * returns NaN when the device does not support it or when it is polled too
 * often. The poll interval is 10 s — the platform doc says not to call it
 * more than once every 10 s — rather than the audit's 5 s, for exactly that
 * reason; a NaN sample is logged as unavailable, never treated as a band.
 * The NONE/LIGHT split inside the audit's "< 0.70" range is not a headroom
 * number: it comes from the thermal-status listener, which reports the
 * platform's own status. The API 36 `OnThermalHeadroomChangedListener`
 * is deliberately not used (it needs the compileSdk 36 bump, H-BG-5).
 *
 * Started/stopped around a GGUF generation by [LocalGgufLlmProvider]; the
 * listener is registered on start and removed on stop. Safe to construct
 * with a null [PowerManager] (JVM tests, or a device without the API):
 * every sample is then NaN and only the listener is skipped.
 */
class ThermalGuard(
    private val powerManager: PowerManager?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val readHeadroom: () -> Float = {
        if (powerManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { powerManager.getThermalHeadroom(FORECAST_SECONDS) }.getOrDefault(Float.NaN)
        } else {
            Float.NaN
        }
    },
    private val onLog: (String) -> Unit = {},
) {
    /** Audit §BG-P1 ladder bands (uncalibrated — LA-P8 sets the thresholds). */
    enum class Band { NONE, LIGHT, MODERATE, SEVERE, CRITICAL, UNKNOWN }

    private var pollJob: Job? = null
    private var listener: PowerManager.OnThermalStatusChangedListener? = null

    /** Starts polling (one immediate sample, then every [POLL_INTERVAL_MS]) and the status listener. Idempotent. */
    fun start() {
        if (pollJob != null) return
        registerListener()
        pollJob = scope.launch {
            while (isActive) {
                sample()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    /** Stops polling and removes the status listener. */
    fun stop() {
        pollJob?.cancel()
        pollJob = null
        unregisterListener()
    }

    /** One headroom sample + log line; NaN is logged as unavailable, never banded. */
    internal fun sample() {
        val headroom = readHeadroom()
        val band = bandFor(headroom)
        if (headroom.isNaN()) {
            onLog(
                "thermal headroom unavailable (NaN) — device may not support " +
                    "getThermalHeadroom or it was polled too often",
            )
        } else {
            onLog("thermal headroom=$headroom band=$band")
        }
    }

    private fun registerListener() {
        // Local copy: smart casts on the property do not survive into the
        // runCatching lambda below.
        val pm = powerManager ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val l = PowerManager.OnThermalStatusChangedListener { status ->
            onLog("thermal status changed status=$status band=${bandForStatus(status)}")
        }
        listener = l
        runCatching { pm.addThermalStatusListener(l) }
            .onFailure { listener = null }
    }

    private fun unregisterListener() {
        val l = listener ?: return
        listener = null
        val pm = powerManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { pm.removeThermalStatusListener(l) }
        }
    }

    companion object {
        /** Forecast horizon for getThermalHeadroom, per the audit's Prompt 3 shape. */
        const val FORECAST_SECONDS = 10

        /** Poll cadence: the platform doc caps getThermalHeadroom at once per 10 s. */
        const val POLL_INTERVAL_MS = 10_000L

        /** The audit's ladder, applied to the headroom value. */
        fun bandFor(headroom: Float): Band = when {
            headroom.isNaN() -> Band.UNKNOWN
            headroom < 0.70f -> Band.NONE
            headroom < 0.85f -> Band.MODERATE
            headroom <= 1.00f -> Band.SEVERE
            else -> Band.CRITICAL
        }

        /** The platform's own thermal status, for the listener log lines. */
        fun bandForStatus(status: Int): Band = when (status) {
            PowerManager.THERMAL_STATUS_NONE -> Band.NONE
            PowerManager.THERMAL_STATUS_LIGHT -> Band.LIGHT
            PowerManager.THERMAL_STATUS_MODERATE -> Band.MODERATE
            PowerManager.THERMAL_STATUS_SEVERE -> Band.SEVERE
            else -> Band.CRITICAL
        }
    }
}
