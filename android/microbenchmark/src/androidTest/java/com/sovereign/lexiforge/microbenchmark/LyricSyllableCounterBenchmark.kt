// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.microbenchmark

import androidx.benchmark.junit4.BenchmarkRule
import androidx.benchmark.junit4.measureRepeated
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sovereign.lexiforge.ui.mindmap.LyricSyllableCounter
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PF-7: microbenchmarks for [LyricSyllableCounter], the first :benchmarkable
 * resident. Fixed lyric, no IO, no DB: the timed work is tokenize + map
 * lookup + vowel-group estimation. Run on a physical Moto G only:
 * `./gradlew :microbenchmark:connectedCheck` — see
 * docs/benchmarks/ratchet.md for the runbook and the ratchet rule.
 * Assertions run once, after the timed loop, per the library docs.
 */
@RunWith(AndroidJUnit4::class)
class LyricSyllableCounterBenchmark {

    @get:Rule
    val benchmarkRule = BenchmarkRule()

    companion object {
        // One 12-word line, repeated 8x: 96 words. Dictionary counts sum
        // to 18 per line (1+2+1+1+2+2+2+1+1+2+2+1), so the 8-line total
        // is 144 on both paths; the estimator agrees here by construction
        // (its per-word values match the dictionary for these words).
        private const val LINE =
            "the moonlight falls on silver water, shadows drift where silent rivers flow"
        private val LYRIC = List(8) { LINE }.joinToString(" ")
        private const val EXPECTED_TOTAL = 144
        private const val EXPECTED_WORDS = 96

        private val DICTIONARY = mapOf(
            "the" to 1,
            "moonlight" to 2,
            "falls" to 1,
            "on" to 1,
            "silver" to 2,
            "water" to 2,
            "shadows" to 2,
            "drift" to 1,
            "where" to 1,
            "silent" to 2,
            "rivers" to 2,
            "flow" to 1,
        )
    }

    @Test
    fun countBulk_dictionaryBacked() {
        var result: LyricSyllableCounter.Count? = null
        benchmarkRule.measureRepeated {
            result = LyricSyllableCounter.countBulk(LYRIC) { words ->
                words.associateWith { DICTIONARY[it] }
            }
        }
        check(result?.total == EXPECTED_TOTAL) { "total=${result?.total}" }
        check(result?.estimatedWords == 0) { "estimated=${result?.estimatedWords}" }
    }

    @Test
    fun countBulk_estimatedFallback() {
        var result: LyricSyllableCounter.Count? = null
        benchmarkRule.measureRepeated {
            result = LyricSyllableCounter.countBulk(LYRIC) { _ -> emptyMap() }
        }
        check(result?.total == EXPECTED_TOTAL) { "total=${result?.total}" }
        check(result?.estimatedWords == EXPECTED_WORDS) { "estimated=${result?.estimatedWords}" }
    }

    @Test
    fun count_perWordLookup() {
        var result: LyricSyllableCounter.Count? = null
        benchmarkRule.measureRepeated {
            result = LyricSyllableCounter.count(LYRIC) { DICTIONARY[it] }
        }
        check(result?.total == EXPECTED_TOTAL) { "total=${result?.total}" }
        check(result?.estimatedWords == 0) { "estimated=${result?.estimatedWords}" }
    }
}
