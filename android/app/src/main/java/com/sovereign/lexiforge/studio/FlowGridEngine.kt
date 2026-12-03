package com.sovereign.lexiforge.studio

import java.util.Locale
import kotlin.math.sqrt

data class FlowPattern(val name: String, val beats: List<Int>) {
    init {
        require(name.isNotBlank())
        require(beats.size == 4 && beats.all { it in 0..6 }) { "Flow requires four targets in 0..6" }
    }

    val encoded: String get() = beats.joinToString("-")

    companion object {
        val BOOM_BAP = FlowPattern("Boom-Bap", listOf(2, 2, 2, 2))
        val TRIPLET = FlowPattern("Triplet", listOf(3, 3, 3, 3))
        val CHOPPER_SURGE = FlowPattern("Chopper", listOf(2, 1, 4, 2))
        val DOUBLE_TIME = FlowPattern("Double", listOf(1, 1, 4, 4))
        val PRESETS = listOf(BOOM_BAP, TRIPLET, CHOPPER_SURGE, DOUBLE_TIME)

        fun fromEncoded(encoded: String?): FlowPattern {
            val parts = encoded?.split("-") ?: return CHOPPER_SURGE
            val beats = parts.mapNotNull { it.toIntOrNull() }
            if (parts.size != 4 || beats.size != 4 || beats.any { it !in 0..6 }) {
                return CHOPPER_SURGE
            }
            return PRESETS.firstOrNull { it.beats == beats } ?: FlowPattern("Custom", beats)
        }

        fun nextTarget(current: Int): Int = listOf(0, 1, 2, 3, 4, 6).firstOrNull { it > current } ?: 0
    }
}

enum class BeatStatus { REST, UNDER, LOCKED, OVER }

data class BeatSlot(
    val index: Int,
    val targetSyllables: Int,
    val actualSyllables: Int,
    val textChunk: String,
    val status: BeatStatus,
)

data class FlowBarAnalysis(val slots: List<BeatSlot>) {
    val totalSyllables: Int get() = slots.sumOf { it.actualSyllables }
}

/** Whole words stay intact. Excess words are visible on beat 4, never silently discarded. */
object FlowGridEngine {
    fun sliceLineToBeats(line: String, pattern: FlowPattern, syllableLookup: (String) -> Int): FlowBarAnalysis {
        val words = Regex("""\S+""").findAll(line).map { match ->
            val text = match.value
            val lemma = text.trim { !it.isLetterOrDigit() && it != '\'' && it != '’' }
                .replace('’', '\'').lowercase(Locale.ROOT)
            text to if (lemma.isEmpty()) 0 else syllableLookup(lemma).coerceAtLeast(1)
        }.toList()
        var cursor = 0
        return FlowBarAnalysis(pattern.beats.mapIndexed { index, target ->
            val chunk = mutableListOf<String>()
            var actual = 0
            while (cursor < words.size && (index == 3 || (target > 0 && actual < target))) {
                val (word, syllables) = words[cursor++]
                chunk += word
                actual += syllables
            }
            val status = when {
                target == 0 && actual == 0 -> BeatStatus.REST
                actual < target -> BeatStatus.UNDER
                actual == target -> BeatStatus.LOCKED
                else -> BeatStatus.OVER
            }
            BeatSlot(index, target, actual, chunk.joinToString(" "), status)
        })
    }

    /** Calibrated around 92 BPM; TTS rates are pacing hints, not guaranteed word durations. */
    fun computeBeatRate(targetSyllables: Int, bpm: Int): Float {
        require(targetSyllables in 0..6)
        val base = floatArrayOf(0.70f, 0.85f, 1.10f, 1.45f, 1.90f, 2.05f, 2.20f)[targetSyllables]
        return (base * sqrt(bpm.coerceIn(60, 180) / 92f)).coerceIn(0.70f, 2.20f)
    }

    fun toSymbolicNotation(bpm: Int, pattern: FlowPattern, analysis: FlowBarAnalysis): String {
        require(analysis.slots.size == 4 && analysis.slots.map { it.targetSyllables } == pattern.beats)
        return "[BPM:${bpm.coerceIn(60, 180)} | FLOW:${pattern.encoded}] " +
            analysis.slots.joinToString(" | ") {
                "[B${it.index + 1}:${it.targetSyllables}] ${it.textChunk.ifBlank { "(rest)" }}"
            }
    }
}
