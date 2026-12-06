package com.sovereign.lexiforge.util

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.metrics.performance.FrameDataApi24
import androidx.metrics.performance.FrameDataApi31
import androidx.metrics.performance.JankStats
import androidx.metrics.performance.PerformanceMetricsState

/**
 * GX-P1 (GX-M1, GX-M4, GX-m2, GX-m3, GX-m5): wires JankStats + a
 * FrameMetrics listener into the activity window and records every frame
 * into a bounded [JankTelemetry] ring buffer for p95/p99 reporting.
 *
 * Corrected pins and thresholds (handbook corrections H-GX-1, H-GX-6,
 * H-GX-8 — do not copy the book's snippets verbatim):
 * - Dependency is `androidx.metrics:metrics-performance:1.0.0` (stable,
 *   released 8 Oct 2025), not the book's `1.0.0-beta01`.
 * - The jank budget is read from the device's actual refresh rate at
 *   runtime (`1_000 / refreshRate` ms): **8.3 ms on the 120 Hz Moto G
 *   panel**, not the book's 16.6 ms. A 12 ms frame "passes" the book's
 *   threshold and still drops a VSYNC on this panel.
 * - `jankHeuristicMultiplier = 1.0f` (strict). The 2.0f default only flags
 *   frames over ~16.6 ms at 120 Hz — a two-frame miss.
 *
 * Threading: the JankStats listener runs on the main thread (Choreographer)
 * and only writes four floats into the ring buffer (no allocation, see
 * [JankTelemetry]). The FrameMetrics listener runs on a dedicated
 * [HandlerThread] (GX-m2 — never the Main Looper, decoder row 2) and
 * records the §4.3 bucket split (input/layout/draw/sync/command-issue/GPU).
 *
 * Tagging (GX-m2, GX-m5): navigation is tab-based, not NavHost-based, so
 * frames are tagged with the active [LexiTab] name (`putState("Screen",
 * tab)`). The tag is **removed** before the new one is written
 * (`removeState("Screen")` on every switch) — the book's
 * `DisposableEffect(route)` snippet elides the removal half, and a leaked
 * tag would attribute Dossier frames to the Mind Map bucket. A
 * gesture-active tag (`putState("Gesture", "active")`) is set while a
 * transform gesture is in progress and cleared 300 ms after the last
 * gesture event.
 *
 * Reporting folds into PF-1's runbook
 * (`docs/05_DEVICE_QA_AND_RUNBOOK.md`, "Frame & Trace Profiling") instead
 * of a second runbook: logcat tag `LexiForgeJank`, one summary line per
 * session (see [report]).
 *
 * Sequencing (GX-M3): wiring does not wait on P2's minified-release job —
 * JankStats tracks on a debug build for plumbing — but the numbers do.
 * A p95 read on a Debug build is not a measurement of the shipped app;
 * grade p95 only on the P2 release build, and every reported number is
 * labelled with its build variant and panel rate.
 */
class JankStatsTracker(
    private val telemetry: JankTelemetry = JankTelemetry(),
) {

    companion object {
        private const val TAG = "LexiForgeJank"
        private const val SCREEN_STATE_KEY = "Screen"
        private const val GESTURE_STATE_KEY = "Gesture"
        private const val GESTURE_ACTIVE_VALUE = "active"
        private const val GESTURE_CLEAR_DELAY_MS = 300L
        private const val NANOS_PER_MS = 1_000_000f
    }

    private var window: Window? = null
    private var jankStats: JankStats? = null
    private var metricsThread: HandlerThread? = null
    private var metricsHandler: Handler? = null
    private var frameMetricsListener: Window.OnFrameMetricsAvailableListener? = null

    /** Jank budget in ms, read from the panel refresh rate at attach time. */
    var budgetMs: Float = 16.7f
        private set

    /** Panel refresh rate in Hz, read from the display at attach time (0 if unknown). */
    var panelRefreshRateHz: Float = 0f
        private set

    /** Frames recorded so far this session. */
    fun frameCount(): Int = telemetry.frameCount()

    /**
     * Attach to the activity window. Call once from `onCreate`, after
     * `setContent` (the decor view must exist for the metrics holder).
     * Telemetry must never crash the app: any failure here disables
     * tracking and logs, it does not throw.
     */
    fun attach(window: Window) {
        this.window = window
        runCatching {
            val display = window.decorView.display
            panelRefreshRateHz = display?.refreshRate ?: 0f
            // GX-M4: 8.3 ms on the 120 Hz Moto G; fall back to the 60 Hz
            // budget when the rate is unknown (never assume the BLU rate).
            budgetMs = if (panelRefreshRateHz > 0f) 1_000f / panelRefreshRateHz else 16.7f

            val thread = HandlerThread("LexiForge-JankStats").also { it.start() }
            val handler = Handler(thread.looper)
            metricsThread = thread
            metricsHandler = handler

            val listener = Window.OnFrameMetricsAvailableListener { _, frameMetrics, _ ->
                telemetry.recordBuckets(
                    inputMs = frameMetrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) / NANOS_PER_MS,
                    layoutMs = frameMetrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / NANOS_PER_MS,
                    drawMs = frameMetrics.getMetric(FrameMetrics.DRAW_DURATION) / NANOS_PER_MS,
                    syncMs = frameMetrics.getMetric(FrameMetrics.SYNC_DURATION) / NANOS_PER_MS,
                    commandIssueMs = frameMetrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) / NANOS_PER_MS,
                    // GPU_DURATION is API 31+; the Moto G (API 36) reports it.
                    gpuMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        frameMetrics.getMetric(FrameMetrics.GPU_DURATION) / NANOS_PER_MS
                    } else {
                        0f
                    },
                )
            }
            frameMetricsListener = listener
            window.addOnFrameMetricsAvailableListener(listener, handler)

            jankStats = JankStats.createAndTrack(window) { frameData ->
                // FrameData (base) carries only frameDurationUiNanos;
                // frameDurationCpuNanos is Api24+ and
                // frameDurationTotalNanos / frameOverrunNanos are Api31+.
                // There is no GPU duration in JankStats at any level
                // (no frameDurationGpuNanos exists) — GPU is measured by
                // the FrameMetrics GPU_DURATION bucket (recordBuckets).
                val api24 = frameData as? FrameDataApi24
                val api31 = frameData as? FrameDataApi31
                telemetry.recordFrame(
                    totalMs = (api31?.frameDurationTotalNanos ?: frameData.frameDurationUiNanos) / NANOS_PER_MS,
                    cpuMs = (api24?.frameDurationCpuNanos ?: 0L) / NANOS_PER_MS,
                    gpuMs = 0f,
                    overrunMs = (api31?.frameOverrunNanos ?: 0L) / NANOS_PER_MS,
                )
            }.also {
                // Strict 1.0f: the 2.0f default only flags frames over
                // ~16.6 ms at 120 Hz — a two-frame miss (H-GX-8).
                it.jankHeuristicMultiplier = 1.0f
            }
            Log.d(TAG, "attached budgetMs=$budgetMs refreshRateHz=$panelRefreshRateHz")
        }.onFailure { error ->
            Log.w(TAG, "JankStats attach failed; frame telemetry disabled", error)
            detach()
        }
    }

    /**
     * Toggle tracking (the book's `isTrackingEnabled = true` in `onResume` /
     * `false` in `onPause` — GX-m2 creates the missing `onResume` half).
     */
    fun setTrackingEnabled(enabled: Boolean) {
        runCatching { jankStats?.isTrackingEnabled = enabled }
    }

    /**
     * Tag subsequent frames with the active screen. Removes the previous
     * tag first (GX-m5) so no tag survives a tab switch.
     */
    fun setScreen(screen: String) {
        val state = metricsState() ?: return
        runCatching {
            state.removeState(SCREEN_STATE_KEY)
            state.putState(SCREEN_STATE_KEY, screen)
        }
    }

    /**
     * Mark a transform gesture as in progress (called from the Mind Map /
     * Root Map gesture callbacks). The tag clears itself 300 ms after the
     * last gesture event, so a stale tag never attributes idle frames to a
     * gesture bucket.
     */
    fun markGestureActive() {
        val state = metricsState() ?: return
        val handler = metricsHandler ?: return
        runCatching {
            state.putState(GESTURE_STATE_KEY, GESTURE_ACTIVE_VALUE)
            handler.removeCallbacks(clearGestureRunnable)
            handler.postDelayed(clearGestureRunnable, GESTURE_CLEAR_DELAY_MS)
        }
    }

    /** One-line session summary for logcat (the reporting shape GX-P1 assumes). */
    fun report() {
        val n = telemetry.frameCount()
        if (n == 0) {
            Log.d(TAG, "no frames recorded this session")
            return
        }
        val means = telemetry.bucketMeans()
        Log.d(
            TAG,
            "session frames=$n p95TotalMs=${telemetry.p95TotalMs()} " +
                "p99TotalMs=${telemetry.p99TotalMs()} " +
                "jank>${budgetMs}ms=${telemetry.jankCount(budgetMs)} " +
                "budgetMs=$budgetMs refreshRateHz=$panelRefreshRateHz " +
                "bucketsMs input=${means[JankTelemetry.BUCKET_INPUT]} " +
                "layout=${means[JankTelemetry.BUCKET_LAYOUT]} " +
                "draw=${means[JankTelemetry.BUCKET_DRAW]} " +
                "sync=${means[JankTelemetry.BUCKET_SYNC]} " +
                "commandIssue=${means[JankTelemetry.BUCKET_COMMAND_ISSUE]} " +
                "gpu=${means[JankTelemetry.BUCKET_GPU]} " +
                "(debug build: plumbing only — grade p95 on the P2 release build)",
        )
    }

    /** Stop tracking, remove the listener and thread, clear all tags. */
    fun detach() {
        runCatching { metricsState()?.removeState(SCREEN_STATE_KEY) }
        runCatching { metricsState()?.removeState(GESTURE_STATE_KEY) }
        runCatching { jankStats?.isTrackingEnabled = false }
        jankStats = null
        val listener = frameMetricsListener
        val handler = metricsHandler
        if (listener != null && handler != null) {
            runCatching { window?.removeOnFrameMetricsAvailableListener(listener) }
        }
        frameMetricsListener = null
        handler?.removeCallbacks(clearGestureRunnable)
        metricsHandler = null
        metricsThread?.quitSafely()
        metricsThread = null
        window = null
    }

    private val clearGestureRunnable = Runnable {
        runCatching { metricsState()?.removeState(GESTURE_STATE_KEY) }
    }

    private fun metricsState(): PerformanceMetricsState? {
        val decorView = window?.decorView ?: return null
        // putState/removeState live on PerformanceMetricsState itself
        // (via Holder.state); there is no nested State type.
        return runCatching { PerformanceMetricsState.getHolderForHierarchy(decorView).state }.getOrNull()
    }
}
