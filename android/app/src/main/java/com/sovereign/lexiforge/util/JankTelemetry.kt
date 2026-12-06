package com.sovereign.lexiforge.util

import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil

/**
 * GX-P1 (GX-M1, GX-m3): bounded ring buffer of per-frame durations for
 * p95/p99 reporting, fed by [JankStatsTracker].
 *
 * Pure Kotlin with no Android dependency, so the bounds and percentile math
 * are covered by JVM unit tests ([JankTelemetryTest]). The listener path
 * must never allocate on the UI thread: each record writes four floats into
 * pre-allocated arrays through one atomic index bump — no object is created
 * per frame. Percentiles copy the live window and sort the copy, so the
 * sort cost is paid only when a report is produced, never per frame.
 *
 * This is the frame-data half of the telemetry. It deliberately does NOT
 * reuse the `PersonaTelemetry` name: that symbol ([ai/PersonaMemoryStore])
 * is persona session data (bpm + flow pattern), not frame data.
 *
 * Capacity: 600 frames ≈ 5 s at 120 Hz / 10 s at 60 Hz — enough for one
 * gesture burst (a Mind Map drag/pinch) without unbounded growth.
 */
class JankTelemetry(private val capacity: Int = DEFAULT_CAPACITY) {

    companion object {
        const val DEFAULT_CAPACITY = 600

        /** §4.3 bucket slots in the [bucketMeans] array. */
        const val BUCKET_COUNT = 6
        const val BUCKET_INPUT = 0
        const val BUCKET_LAYOUT = 1
        const val BUCKET_DRAW = 2
        const val BUCKET_SYNC = 3
        const val BUCKET_COMMAND_ISSUE = 4
        const val BUCKET_GPU = 5
    }

    private val totals = FloatArray(capacity)
    private val cpu = FloatArray(capacity)
    private val gpu = FloatArray(capacity)
    private val overrun = FloatArray(capacity)
    private val writeIndex = AtomicInteger(0)

    /** Buckets from the FrameMetrics listener (§4.3 split); latest sample + running mean. */
    @Volatile
    private var bucketSums = FloatArray(BUCKET_COUNT)

    @Volatile
    private var bucketSamples = 0

    /** One frame. All durations in milliseconds. GPU is 0 on the JankStats
     *  path (FrameData has no GPU duration; the GPU bucket comes from
     *  FrameMetrics); overrun is 0 below API 31. */
    fun recordFrame(totalMs: Float, cpuMs: Float, gpuMs: Float, overrunMs: Float) {
        val slot = Math.floorMod(writeIndex.getAndIncrement(), capacity)
        totals[slot] = totalMs
        cpu[slot] = cpuMs
        gpu[slot] = gpuMs
        overrun[slot] = overrunMs
    }

    /** One FrameMetrics bucket split, in milliseconds. Overwrites the latest sample. */
    fun recordBuckets(
        inputMs: Float,
        layoutMs: Float,
        drawMs: Float,
        syncMs: Float,
        commandIssueMs: Float,
        gpuMs: Float,
    ) {
        val sums = bucketSums
        sums[BUCKET_INPUT] += inputMs
        sums[BUCKET_LAYOUT] += layoutMs
        sums[BUCKET_DRAW] += drawMs
        sums[BUCKET_SYNC] += syncMs
        sums[BUCKET_COMMAND_ISSUE] += commandIssueMs
        sums[BUCKET_GPU] += gpuMs
        bucketSamples++
    }

    /** Frames recorded since the last [reset] (capped at [capacity]). */
    fun frameCount(): Int = minOf(writeIndex.get(), capacity)

    /** Mean of each §4.3 bucket over the recorded samples, in milliseconds. */
    fun bucketMeans(): FloatArray {
        val n = bucketSamples.coerceAtLeast(1)
        val sums = bucketSums
        return FloatArray(BUCKET_COUNT) { sums[it] / n }
    }

    fun p95TotalMs(): Float = percentile(totals, 0.95f)

    fun p99TotalMs(): Float = percentile(totals, 0.99f)

    /** Frames whose total duration exceeded [budgetMs] (GX-M4: the panel-rate budget). */
    fun jankCount(budgetMs: Float): Int {
        val n = frameCount()
        var count = 0
        for (i in 0 until n) {
            if (totals[i] > budgetMs) count++
        }
        return count
    }

    fun reset() {
        writeIndex.set(0)
        bucketSums = FloatArray(BUCKET_COUNT)
        bucketSamples = 0
    }

    private fun percentile(source: FloatArray, p: Float): Float {
        val n = frameCount()
        if (n == 0) return 0f
        val copy = source.copyOfRange(0, n)
        copy.sort()
        val rank = ceil(p * n).toInt().coerceIn(1, n)
        return copy[rank - 1]
    }
}
