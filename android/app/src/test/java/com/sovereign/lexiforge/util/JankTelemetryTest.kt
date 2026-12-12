package com.sovereign.lexiforge.util

import com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner
import org.junit.runner.RunWith
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * GX-P1: JVM coverage for the [JankTelemetry] ring buffer — the one half of
 * the JankStats wiring that is testable without a device. The listener
 * itself (JankStats / FrameMetrics) is device-only.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class JankTelemetryTest {

    @Test fun `empty telemetry reports zero frames and zero percentiles`() {
        val telemetry = JankTelemetry()
        assertEquals(0, telemetry.frameCount())
        assertEquals(0f, telemetry.p95TotalMs(), 0f)
        assertEquals(0f, telemetry.p99TotalMs(), 0f)
        assertEquals(0, telemetry.jankCount(8.3f))
    }

    @Test fun `p95 and p99 follow the recorded totals`() {
        val telemetry = JankTelemetry()
        // 100 frames: 1..100 ms. p95 = 95, p99 = 99 (nearest-rank).
        for (ms in 1..100) {
            telemetry.recordFrame(ms.toFloat(), 0f, 0f, 0f)
        }
        assertEquals(100, telemetry.frameCount())
        assertEquals(95f, telemetry.p95TotalMs(), 0f)
        assertEquals(99f, telemetry.p99TotalMs(), 0f)
    }

    @Test fun `jank count uses the panel-rate budget, not 16_6`() {
        val telemetry = JankTelemetry()
        // A 12 ms frame passes the book's 16.6 ms threshold and still drops
        // a VSYNC on the 120 Hz Moto G (GX-M4: budget 8.3 ms).
        telemetry.recordFrame(5f, 0f, 0f, 0f)
        telemetry.recordFrame(12f, 0f, 0f, 0f)
        telemetry.recordFrame(20f, 0f, 0f, 0f)
        assertEquals(2, telemetry.jankCount(8.3f))
        assertEquals(1, telemetry.jankCount(16.6f))
    }

    @Test fun `ring is bounded and overwrites the oldest frames`() {
        val telemetry = JankTelemetry(capacity = 4)
        for (ms in 1..6) {
            telemetry.recordFrame(ms.toFloat(), 0f, 0f, 0f)
        }
        // Only the last 4 frames survive: 3, 4, 5, 6.
        assertEquals(4, telemetry.frameCount())
        assertEquals(6f, telemetry.p95TotalMs(), 0f)
        assertEquals(1, telemetry.jankCount(5.5f))
    }

    @Test fun `bucket means average the recorded splits`() {
        val telemetry = JankTelemetry()
        telemetry.recordBuckets(1f, 2f, 3f, 4f, 5f, 6f)
        telemetry.recordBuckets(3f, 4f, 5f, 6f, 7f, 8f)
        val means = telemetry.bucketMeans()
        assertEquals(2f, means[JankTelemetry.BUCKET_INPUT], 0f)
        assertEquals(3f, means[JankTelemetry.BUCKET_LAYOUT], 0f)
        assertEquals(4f, means[JankTelemetry.BUCKET_DRAW], 0f)
        assertEquals(5f, means[JankTelemetry.BUCKET_SYNC], 0f)
        assertEquals(6f, means[JankTelemetry.BUCKET_COMMAND_ISSUE], 0f)
        assertEquals(7f, means[JankTelemetry.BUCKET_GPU], 0f)
    }

    @Test fun `reset clears frames and buckets`() {
        val telemetry = JankTelemetry()
        telemetry.recordFrame(10f, 0f, 0f, 0f)
        telemetry.recordBuckets(1f, 1f, 1f, 1f, 1f, 1f)
        telemetry.reset()
        assertEquals(0, telemetry.frameCount())
        assertEquals(0f, telemetry.p95TotalMs(), 0f)
        telemetry.bucketMeans().forEach { assertEquals(0f, it, 0f) }
    }
}
