// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util

/**
 * PF-6: the pure timing half of the ReportDrawnWhen / splash-fade
 * measurement. TTFD (time to fully drawn) is defined as uptime from
 * process start ([android.os.Process.getStartUptimeMillis]) to the
 * moment the splash overlay is gone; the splash fade is the 420 ms
 * tween in [SplashOverlay]. Both are uptime-millis differences, clamped
 * at zero so a clock quirk never reports a negative duration. The
 * Compose wiring ([ReportDrawnWhen] in MainActivity, the fade timing in
 * SplashOverlay) calls these; the device numbers come from logcat (see
 * docs/05_DEVICE_QA_AND_RUNBOOK.md, "TTFD measurement").
 */
object StartupTiming {
    /** The frame is fully drawn once the splash overlay is gone. */
    fun isFullyDrawn(showSplash: Boolean): Boolean = !showSplash

    /** Elapsed uptime between two [android.os.SystemClock.uptimeMillis] readings. */
    fun elapsedMs(startUptimeMs: Long, endUptimeMs: Long): Long =
        (endUptimeMs - startUptimeMs).coerceAtLeast(0)
}
