// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.mindmap
import org.junit.runner.RunWith

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LyricSyllableCounterTest {
    @Test fun `dictionary syllables are not word counts`() {
        val counts = mapOf("melancholy" to 4, "petrichor" to 3)
        assertEquals(LyricSyllableCounter.Count(7), LyricSyllableCounter.count("melancholy petrichor") { counts[it] })
    }

    @Test fun `unknown words are explicitly marked estimated`() {
        val result = LyricSyllableCounter.count("mystery moon") { if (it == "moon") 1 else null }
        assertTrue(result.total > 2)
        assertEquals(1, result.estimatedWords)
    }

    @Test fun `countBulk calls the bulk lookup once with distinct words`() {
        var calls = 0
        var seen: List<String>? = null
        val counts = mapOf("melancholy" to 4, "petrichor" to 3)
        val result = LyricSyllableCounter.countBulk("melancholy petrichor melancholy") {
            calls++
            seen = it
            counts
        }
        assertEquals(1, calls)
        assertEquals(listOf("melancholy", "petrichor"), seen)
        assertEquals(LyricSyllableCounter.Count(11), result)
    }

    @Test fun `countBulk estimates unknown words and counts them`() {
        val result = LyricSyllableCounter.countBulk("mystery moon") {
            mapOf("moon" to 1)
        }
        assertTrue(result.total > 2)
        assertEquals(1, result.estimatedWords)
    }

    @Test fun `countBulk on empty text never calls the lookup`() {
        var calls = 0
        val result = LyricSyllableCounter.countBulk("   ") {
            calls++
            emptyMap()
        }
        assertEquals(0, calls)
        assertEquals(LyricSyllableCounter.Count(0), result)
    }

    @Test fun `lookup normalization ignores Turkish locale`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(3, LyricSyllableCounter.count("VIGILANT!") { if (it == "vigilant") 3 else null }.total)
        } finally {
            Locale.setDefault(original)
        }
    }
}
