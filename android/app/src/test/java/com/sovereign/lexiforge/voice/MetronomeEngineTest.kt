// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.voice
import org.junit.runner.RunWith

import app.cash.turbine.test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class MetronomeEngineTest {
    @Test fun `tap uses rolling average of only the last four taps`() {
        val taps = TapTempo()
        assertNull(taps.tap(0))
        assertEquals(120, taps.tap(500))
        assertEquals(120, taps.tap(1_000))
        assertEquals(120, taps.tap(1_500))
        assertEquals(90, taps.tap(2_500)) // 2000ms across the last three intervals
        assertNull(taps.tap(5_000))
    }

    @Test fun `tap clamps fast slow and nonmonotonic input`() {
        val taps = TapTempo()
        taps.tap(0)
        assertEquals(180, taps.tap(100))
        assertNull(taps.tap(100))
        assertEquals(60, taps.tap(1_600))
        assertNull(taps.tap(1_500))
    }

    @Test fun `absolute deadlines do not accumulate tick callback overhead`() = runTest {
        var overhead = 0L
        val ticks = mutableListOf<Pair<Long, Int>>()
        val engine = MetronomeEngine(
            onTick = { beat -> ticks += (testScheduler.currentTime + overhead) to beat; overhead += 17 },
            clock = { testScheduler.currentTime + overhead },
            scope = backgroundScope,
        )
        assertEquals(92, engine.bpm.value)
        engine.setBpm(60)
        engine.start()
        runCurrent()
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(listOf(0L, 1_000L, 2_000L, 3_000L, 4_000L), ticks.map { it.first })
        assertEquals(listOf(0, 1, 2, 3, 0), ticks.map { it.second })
        assertEquals(listOf(true, false, false, false, true), ticks.map { it.second == 0 })
        engine.stop()
        assertFalse(engine.isRunning.value)
        assertEquals(-1, engine.currentBeat.value)
        advanceTimeBy(3_000)
        assertEquals(5, ticks.size)
    }

    @Test fun `tick log carries pulse beat and timestamp per tick`() = runTest {
        val logs = mutableListOf<String>()
        val engine = MetronomeEngine(
            onTick = {},
            clock = { testScheduler.currentTime },
            scope = backgroundScope,
            onDebugLog = { logs += it },
        )
        engine.setBpm(60)
        engine.start()
        runCurrent()
        advanceTimeBy(2_500)
        runCurrent()
        val ticks = logs.filter { it.startsWith("metronome tick ") }
        assertEquals(listOf(0L, 1_000L, 2_000L), ticks.map { it.substringAfter(" t=").substringBefore(" ").toLong() })
        assertEquals(listOf(0L, 1L, 2L), ticks.map { it.substringAfter("pulse=").substringBefore(" ").toLong() })
        assertEquals(listOf(0, 1, 2), ticks.map { it.substringAfter("beat=").substringBefore(" ").toInt() })
        assertTrue(ticks.all { it.contains("periodMs=1000") })
        // AU-M5: every tick carries its schedule error vs the audio clock.
        assertTrue(ticks.all { it.contains("driftMs=") })
        assertEquals(listOf(0L, 0L, 0L), ticks.map { it.substringAfter("driftMs=").toLong() })
        engine.stop()
    }

    @Test fun `stalls skip missed pulses and bpm changes restart on downbeat`() = runTest {
        var offset = 0L
        val beats = mutableListOf<Int>()
        lateinit var engine: MetronomeEngine
        engine = MetronomeEngine(
            // AU-M5: the beat arrives with the tick; the test reads it
            // from the callback, not from currentBeat (which the engine
            // now sets only after onTick returns).
            onTick = { beat -> beats += beat },
            clock = { testScheduler.currentTime + offset },
            scope = backgroundScope,
        )
        // P12: the BPM clamp sequence as an ordered stream (92 default ->
        // 60 -> 180), not sampled .value reads. The tick assertions below
        // still read the beat list the onTick callback accumulates, and
        // the final currentBeat check stays a .value read (single state).
        engine.bpm.test {
            assertEquals(92, awaitItem())
            engine.setBpm(20)
            assertEquals(60, awaitItem())
            engine.start()
            runCurrent()
            offset = 2_000
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(listOf(0, 3), beats)
            engine.setBpm(300)
            runCurrent()
            assertEquals(180, awaitItem())
            assertEquals(0, beats.last())
            engine.release()
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(-1, engine.currentBeat.value)
    }
}
