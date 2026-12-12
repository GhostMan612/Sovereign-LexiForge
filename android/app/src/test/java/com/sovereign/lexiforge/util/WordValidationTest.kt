// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util
import org.junit.runner.RunWith

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class WordValidationTest {
    @Test fun `plain words pass`() {
        assertTrue(WordValidation.isSingleWord("heart"))
        assertTrue(WordValidation.isSingleWord("vigilant"))
        assertTrue(WordValidation.isSingleWord("well-known"))
        assertTrue(WordValidation.isSingleWord("don't"))
        assertTrue(WordValidation.isSingleWord("café"))
        assertTrue(WordValidation.isSingleWord("naïve"))
    }

    @Test fun `sentences and crafted input fail`() {
        assertFalse(WordValidation.isSingleWord(""))
        assertFalse(WordValidation.isSingleWord("two words"))
        assertFalse(WordValidation.isSingleWord("speak this sentence aloud"))
        assertFalse(WordValidation.isSingleWord("word\nwith newline"))
        assertFalse(WordValidation.isSingleWord("word; DROP TABLE words"))
        assertFalse(WordValidation.isSingleWord("123"))
        assertFalse(WordValidation.isSingleWord("word!"))
        assertFalse(WordValidation.isSingleWord("-leading-hyphen"))
        assertFalse(WordValidation.isSingleWord("'leading-apostrophe"))
    }

    @Test fun `overlong input fails`() {
        assertFalse(WordValidation.isSingleWord("a".repeat(65)))
        assertTrue(WordValidation.isSingleWord("a".repeat(64)))
    }
}
