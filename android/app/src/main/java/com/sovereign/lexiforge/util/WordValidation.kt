// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util

/**
 * Single-word validation, shared by the two places that accept a word
 * from an untrusted source (SE-m9, SE-m10):
 *
 * - the `speak_word` tool argument, which the model supplies — without
 *   this the model could make the device speak arbitrary text;
 * - the `word` launch extra, which any app can send to the exported
 *   MainActivity.
 *
 * A word is one token: Unicode letters with embedded apostrophes or
 * hyphens, at most [MAX_WORD_LENGTH] characters. No spaces (so no
 * sentence can pass), no digits, no punctuation, no control characters.
 * The bound covers the longest English words (~45 chars) with room for
 * compounds; anything longer is not a word this app speaks or opens.
 */
object WordValidation {
    const val MAX_WORD_LENGTH = 64

    private val SINGLE_WORD = Regex("""^[\p{L}][\p{L}'’\-]{0,63}$""")

    fun isSingleWord(word: String): Boolean =
        word.length <= MAX_WORD_LENGTH && SINGLE_WORD.matches(word)
}
