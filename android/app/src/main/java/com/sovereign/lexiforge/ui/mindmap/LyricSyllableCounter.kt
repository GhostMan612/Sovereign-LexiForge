// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.mindmap

import java.util.Locale

/** Dictionary pronunciation counts first; unknown tokens have an explicitly estimated fallback. */
object LyricSyllableCounter {
    data class Count(val total: Int, val estimatedWords: Int = 0)

    private val WORD_REGEX = Regex("""[\p{L}]+(?:['’][\p{L}]+)*""")
    private val VOWEL_GROUP_REGEX = Regex("[aeiouy]+")

    /**
     * PF-3: bulk variant of [count]. Extracts the lyric's words once,
     * calls [lookupBulk] a single time with the distinct words, then
     * counts from the returned map. The per-word [count] overload is the
     * N+1 this replaces (one dictionary lookup per word occurrence);
     * callers that already hold a bulk lookup must use this.
     */
    fun countBulk(text: String, lookupBulk: (List<String>) -> Map<String, Int?>): Count {
        val words = WORD_REGEX.findAll(text)
            .map { it.value.replace('\u2019', '\'').lowercase(Locale.ROOT) }
            .toList()
        val counts = if (words.isEmpty()) emptyMap() else lookupBulk(words.distinct())
        var estimated = 0
        val total = words.sumOf { word ->
            counts[word]?.takeIf { it > 0 } ?: run {
                estimated++
                estimate(word)
            }
        }
        return Count(total, estimated)
    }

    fun count(text: String, lookup: (String) -> Int?): Count =
        countBulk(text) { words -> words.associateWith { lookup(it) } }

    private fun estimate(word: String): Int {
        val groups = VOWEL_GROUP_REGEX.findAll(word).count()
        val silentE = if (word.length > 2 && word.endsWith("e") && !word.endsWith("le")) 1 else 0
        return (groups - silentE).coerceAtLeast(1)
    }
}
