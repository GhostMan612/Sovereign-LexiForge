// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.os.Debug

/**
 * PF-4: the meminfo-logging half of the memory-instrumentation plan.
 *
 * The release half already landed with R2 ([LexiForgeApp.onTrimMemory]:
 * lexicon invalidate on UI_HIDDEN, GGUF close on severe pressure). This
 * object is the observability half: every trim event logs one line with
 * the level name plus a meminfo snapshot, so a before/after-backgrounding
 * comparison is a logcat grep instead of a fresh `adb shell dumpsys
 * meminfo` run. Log-only — no behaviour, no thresholds, no shedding.
 */
object MemoryPressureLog {
    fun describeLevel(level: Int): String = when (level) {
        ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> "TRIM_MEMORY_COMPLETE"
        ComponentCallbacks2.TRIM_MEMORY_MODERATE -> "TRIM_MEMORY_MODERATE"
        ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> "TRIM_MEMORY_BACKGROUND"
        ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> "TRIM_MEMORY_UI_HIDDEN"
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> "TRIM_MEMORY_RUNNING_CRITICAL"
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> "TRIM_MEMORY_RUNNING_LOW"
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> "TRIM_MEMORY_RUNNING_MODERATE"
        else -> "UNKNOWN($level)"
    }

    fun formatSnapshot(availMemBytes: Long, lowMemory: Boolean, nativeHeapBytes: Long): String =
        "avail=${availMemBytes / (1024 * 1024)}MB lowMemory=$lowMemory " +
            "nativeHeap=${nativeHeapBytes / (1024 * 1024)}MB"

    /**
     * One-line snapshot for the log. [nativeHeapBytes] defaults to the
     * live native heap — pass it explicitly in JVM tests, where
     * `Debug.getNativeHeapAllocatedSize()` is an android stub that throws.
     */
    fun snapshot(
        activityManager: ActivityManager?,
        nativeHeapBytes: Long = Debug.getNativeHeapAllocatedSize(),
    ): String {
        if (activityManager == null) return "no ActivityManager"
        return runCatching {
            val info = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(info)
            formatSnapshot(info.availMem, info.lowMemory, nativeHeapBytes)
        }.getOrElse { "unavailable: ${it.message}" }
    }
}
