package com.sovereign.lexiforge.studio

import org.junit.Assert.*
import org.junit.Test

class FlowGridEngineTest {
    @Test fun `patterns validate exactly four counts in zero through six`() {
        listOf(listOf(2, 2), listOf(-1, 2, 2, 2), listOf(7, 1, 1, 1)).forEach {
            assertThrows(IllegalArgumentException::class.java) { FlowPattern("Invalid", it) }
        }
        assertEquals(listOf(0, 5, 6, 1), FlowPattern("Valid", listOf(0, 5, 6, 1)).beats)
    }

    @Test fun `preset encodings and custom persistence round trip`() {
        assertEquals(listOf("2-2-2-2", "3-3-3-3", "2-1-4-2", "1-1-4-4"), FlowPattern.PRESETS.map { it.encoded })
        assertEquals(FlowPattern.CHOPPER_SURGE, FlowPattern.fromEncoded("2-1-4-2"))
        assertEquals("0-6-5-1", FlowPattern.fromEncoded("0-6-5-1").encoded)
        listOf(null, "2-1-X-2", "2-1-4-2-3", "2-1-9-2").forEach {
            assertEquals(FlowPattern.CHOPPER_SURGE, FlowPattern.fromEncoded(it))
        }
    }

    @Test fun `pad targets cycle zero one two three four six zero`() {
        assertEquals(listOf(1, 2, 3, 4, 6, 0), listOf(0, 1, 2, 3, 4, 6).map(FlowPattern::nextTarget))
    }

    @Test fun `chopper slices nine monosyllables into locked beats`() {
        val result = FlowGridEngine.sliceLineToBeats("I move fast then I hit with pure gold", FlowPattern.CHOPPER_SURGE) { 1 }
        assertEquals(listOf("I move", "fast", "then I hit with", "pure gold"), result.slots.map { it.textChunk })
        assertEquals(listOf(0, 1, 2, 3), result.slots.map { it.index })
        assertEquals(9, result.totalSyllables)
        assertTrue(result.slots.all { it.status == BeatStatus.LOCKED })
    }

    @Test fun `whole words can overflow and no trailing words disappear`() {
        val counts = mapOf("vigilant" to 3, "rhythm" to 2)
        val result = FlowGridEngine.sliceLineToBeats("Vigilant, rhythm! one two three four five six seven eight nine", FlowPattern.BOOM_BAP) { counts[it] ?: 1 }
        assertEquals("Vigilant,", result.slots[0].textChunk)
        assertEquals(3, result.slots[0].actualSyllables)
        assertEquals(BeatStatus.OVER, result.slots[0].status)
        assertEquals(BeatStatus.OVER, result.slots[3].status)
        assertEquals(14, result.totalSyllables)
        assertTrue(result.slots.last().textChunk.endsWith("nine"))
    }

    @Test fun `rest under locked and over statuses remain distinct`() {
        val result = FlowGridEngine.sliceLineToBeats("one elephant", FlowPattern("Mixed", listOf(0, 1, 2, 2))) {
            if (it == "elephant") 3 else 1
        }
        assertEquals(listOf(BeatStatus.REST, BeatStatus.LOCKED, BeatStatus.OVER, BeatStatus.UNDER), result.slots.map { it.status })
        assertEquals("", result.slots.first().textChunk)
    }

    @Test fun `all rest pattern keeps excess visible rather than dropping text`() {
        val result = FlowGridEngine.sliceLineToBeats("keep every word", FlowPattern("Rest", listOf(0, 0, 0, 0))) { 1 }
        assertEquals(listOf(0, 0, 0, 3), result.slots.map { it.actualSyllables })
        assertEquals(BeatStatus.OVER, result.slots.last().status)
    }

    @Test fun `empty lines produce under and rest slots`() {
        val result = FlowGridEngine.sliceLineToBeats("  ", FlowPattern("Mixed", listOf(0, 1, 2, 0))) { error("No lookup expected") }
        assertEquals(listOf(BeatStatus.REST, BeatStatus.UNDER, BeatStatus.UNDER, BeatStatus.REST), result.slots.map { it.status })
    }

    @Test fun `rates are calibrated monotonic and clamped across all supported tempos`() {
        assertEquals(0.85f, FlowGridEngine.computeBeatRate(1, 92), 0.001f)
        assertTrue(FlowGridEngine.computeBeatRate(3, 92) in 1.35f..1.55f)
        assertTrue(FlowGridEngine.computeBeatRate(4, 92) in 1.75f..2.10f)
        for (bpm in 60..180) {
            val rates = (0..6).map { FlowGridEngine.computeBeatRate(it, bpm) }
            assertTrue(rates.all { it in 0.70f..2.20f })
            assertTrue(rates.zipWithNext().all { (a, b) -> a <= b })
        }
        for (target in 0..6) {
            assertTrue((60..180).map { FlowGridEngine.computeBeatRate(target, it) }.zipWithNext().all { (a, b) -> a <= b })
        }
        assertEquals(2.20f, FlowGridEngine.computeBeatRate(6, 999), 0f)
    }

    @Test fun `notation includes bpm pattern beat targets and rest markers`() {
        val pattern = FlowPattern.CHOPPER_SURGE
        val result = FlowGridEngine.sliceLineToBeats("I move fast", pattern) { 1 }
        assertEquals(
            "[BPM:92 | FLOW:2-1-4-2] [B1:2] I move | [B2:1] fast | [B3:4] (rest) | [B4:2] (rest)",
            FlowGridEngine.toSymbolicNotation(92, pattern, result),
        )
    }
}
