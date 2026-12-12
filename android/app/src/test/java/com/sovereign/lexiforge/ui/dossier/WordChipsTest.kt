// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.dossier
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Test

/** SW-l13: the WordChips cap must be visible — the hidden remainder is counted. */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class WordChipsTest {
    @Test fun `no overflow at or below the cap`() {
        assertEquals(0, wordChipOverflowCount(0))
        assertEquals(0, wordChipOverflowCount(WORD_CHIP_CAP))
    }

    @Test fun `overflow counts the hidden remainder`() {
        assertEquals(1, wordChipOverflowCount(WORD_CHIP_CAP + 1))
        assertEquals(6, wordChipOverflowCount(WORD_CHIP_CAP + 6))
        assertEquals(76, wordChipOverflowCount(100))
    }

    @Test fun `custom cap is honoured`() {
        assertEquals(2, wordChipOverflowCount(12, cap = 10))
        assertEquals(0, wordChipOverflowCount(10, cap = 10))
    }
}
