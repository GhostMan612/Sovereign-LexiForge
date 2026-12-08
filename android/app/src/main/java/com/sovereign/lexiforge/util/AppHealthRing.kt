// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * PB-m6: the local health ring — crash-count, ANR-stall, and startup-timing
 * persistence. Everything here is on-device only: no crash SDK, no upload,
 * no data leaves the phone (PB-M5's reporting decision is Glenn's, not
 * this ring's). The ring is the feed a future reporting choice would read.
 *
 * - Crashes: a default uncaught-exception handler records the crash
 *   (count + wall-clock timestamp) with a SYNCHRONOUS commit — the
 *   process is dying, so apply() might never flush — then chains to the
 *   previous handler, so the system's crash behaviour is unchanged.
 * - ANR stalls: a daemon watchdog thread posts a heartbeat to the main
 *   looper every second; if the main thread has not answered for
 *   [ANR_THRESHOLD_MS] (the platform ANR threshold, 5 s), one stall is
 *   recorded (count + timestamp). One stall is one record, however long
 *   it lasts — the thread does not re-record every second of the same
 *   stall.
 * - Startup: each onCreate records its duration (count, last, max).
 *
 * The watchdog is skipped under Robolectric: a paused test looper never
 * answers the heartbeat, so every second would false-positive a stall.
 * [isTestEnvironment] detects the test runtime by class presence; on a
 * real device the class is absent and the watchdog starts.
 */
class AppHealthRing(
    private val prefs: SharedPreferences,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val elapsedMs: () -> Long = SystemClock::elapsedRealtime,
) {
    data class HealthSnapshot(
        val crashCount: Int,
        val lastCrashAtMs: Long,
        val anrStallCount: Int,
        val lastAnrAtMs: Long,
        val startupCount: Int,
        val lastStartupMs: Long,
        val maxStartupMs: Long,
    )

    fun snapshot(): HealthSnapshot = HealthSnapshot(
        crashCount = prefs.getInt(KEY_CRASH_COUNT, 0),
        lastCrashAtMs = prefs.getLong(KEY_LAST_CRASH_AT, 0L),
        anrStallCount = prefs.getInt(KEY_ANR_COUNT, 0),
        lastAnrAtMs = prefs.getLong(KEY_LAST_ANR_AT, 0L),
        startupCount = prefs.getInt(KEY_STARTUP_COUNT, 0),
        lastStartupMs = prefs.getLong(KEY_LAST_STARTUP_MS, 0L),
        maxStartupMs = prefs.getLong(KEY_MAX_STARTUP_MS, 0L),
    )

    fun recordCrash() {
        // commit(), not apply(): this runs on a dying process.
        prefs.edit()
            .putInt(KEY_CRASH_COUNT, prefs.getInt(KEY_CRASH_COUNT, 0) + 1)
            .putLong(KEY_LAST_CRASH_AT, clockMs())
            .commit()
    }

    fun recordAnrStall(stalledForMs: Long) {
        prefs.edit()
            .putInt(KEY_ANR_COUNT, prefs.getInt(KEY_ANR_COUNT, 0) + 1)
            .putLong(KEY_LAST_ANR_AT, clockMs())
            .commit()
        Log.w(TAG, "main thread stalled ${stalledForMs}ms (threshold ${ANR_THRESHOLD_MS}ms)")
    }

    fun recordStartup(durationMs: Long) {
        // apply() is fine here: the process is alive and the write is not
        // load-bearing for the current launch.
        prefs.edit()
            .putInt(KEY_STARTUP_COUNT, prefs.getInt(KEY_STARTUP_COUNT, 0) + 1)
            .putLong(KEY_LAST_STARTUP_MS, durationMs)
            .putLong(KEY_MAX_STARTUP_MS, maxOf(prefs.getLong(KEY_MAX_STARTUP_MS, 0L), durationMs))
            .apply()
    }

    /**
     * Installs the crash handler. Chains to whatever handler was installed
     * before (the system's, which terminates the process); if there was
     * none, terminates explicitly — a replacement handler must never
     * swallow a fatal crash and leave a half-dead process running.
     */
    fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { recordCrash() }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    /** Pure stall predicate, unit-tested: stalled once the main thread has not answered for [thresholdMs]. */
    fun isStalled(lastResponseMs: Long, nowMs: Long, thresholdMs: Long = ANR_THRESHOLD_MS): Boolean =
        nowMs - lastResponseMs >= thresholdMs

    /**
     * Starts the watchdog thread. Returns the thread (daemon — it never
     * holds the process alive), or null when skipped under test. The
     * caller owns the [mainHandler]; defaults to the real main looper.
     */
    fun startAnrWatchdogIfAllowed(
        mainHandler: Handler = Handler(Looper.getMainLooper()),
        thresholdMs: Long = ANR_THRESHOLD_MS,
        checkIntervalMs: Long = ANR_CHECK_INTERVAL_MS,
    ): Thread? {
        if (isTestEnvironment()) return null
        val lastResponse = AtomicLong(elapsedMs())
        // The elapsed time the current stall began at, or -1 when the main
        // thread is answering. A second field tracks whether this stall was
        // already recorded, so one long stall is one record.
        val stallStart = AtomicLong(-1L)
        val recordedStallStart = AtomicLong(-1L)
        return thread(name = "lexiforge-anr-watchdog", isDaemon = true) {
            while (true) {
                mainHandler.post { lastResponse.set(elapsedMs()) }
                try {
                    Thread.sleep(checkIntervalMs)
                } catch (_: InterruptedException) {
                    return@thread
                }
                val now = elapsedMs()
                val last = lastResponse.get()
                if (isStalled(last, now, thresholdMs)) {
                    if (stallStart.compareAndSet(-1L, last)) {
                        // First sighting of this stall: record once, now.
                        // A later check sees the same stallStart and skips
                        // re-recording; recovery resets both fields. The
                        // false-positive bar is the threshold itself: a
                        // scheduling wobble would need to delay the
                        // heartbeat by ~4 s (threshold minus interval)
                        // to trip it, not a sub-second jitter.
                        recordedStallStart.set(last)
                        runCatching { recordAnrStall(now - last) }
                    }
                } else {
                    stallStart.set(-1L)
                    recordedStallStart.set(-1L)
                }
            }
        }
    }

    fun isTestEnvironment(): Boolean = runCatching {
        Class.forName("org.robolectric.Robolectric")
        true
    }.getOrDefault(false)

    companion object {
        const val PREFS_NAME = "app_health"
        const val ANR_THRESHOLD_MS = 5_000L
        const val ANR_CHECK_INTERVAL_MS = 1_000L
        private const val TAG = "LexiForgeHealth"
        private const val KEY_CRASH_COUNT = "crash_count"
        private const val KEY_LAST_CRASH_AT = "last_crash_at_ms"
        private const val KEY_ANR_COUNT = "anr_stall_count"
        private const val KEY_LAST_ANR_AT = "last_anr_at_ms"
        private const val KEY_STARTUP_COUNT = "startup_count"
        private const val KEY_LAST_STARTUP_MS = "last_startup_ms"
        private const val KEY_MAX_STARTUP_MS = "max_startup_ms"
    }
}

/** Convenience constructor for the app: the health prefs live in the default store. */
fun AppHealthRing(context: Context): AppHealthRing =
    AppHealthRing(context.getSharedPreferences(AppHealthRing.PREFS_NAME, Context.MODE_PRIVATE))
