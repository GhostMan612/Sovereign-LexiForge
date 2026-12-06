// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.mindmap

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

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
