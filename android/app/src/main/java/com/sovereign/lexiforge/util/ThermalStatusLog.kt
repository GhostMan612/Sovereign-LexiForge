// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util

import android.os.PowerManager

/**
 * PF-9: the thermal-listener half of the Compose-stability plan.
 *
 * Instrumentation only: [LexiForgeApp] registers a
 * `PowerManager.OnThermalStatusChangedListener` that logs every thermal
 * status change (`LexiForgeThermal` tag). No shedding, no throttling —
 * the shedding ladder is BG-P1's, and its calibrated thresholds still
 * need the LA-P8 device run. This log is what makes throttling visible
 * when BG-P1 lands, and what pairs a tok/s dip with a thermal cause in
 * the meantime.
 */
object ThermalStatusLog {
    fun describe(status: Int): String = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> "NONE"
        PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
        PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
        PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
        PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
        else -> "UNKNOWN($status)"
    }
}
