// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.mindmap

import java.util.Locale

/** Dictionary pronunciation counts first; unknown tokens have an explicitly estimated fallback. */
object LyricSyllableCounter {
    data class Count(val total: Int, val estimatedWords: Int = 0)

    fun count(text: String, lookup: (String) -> Int?): Count {
        var estimated = 0
        val total = Regex("""[\p{L}]+(?:['’][\p{L}]+)*""").findAll(text).sumOf { match ->
            val word = match.value.replace('’', '\'').lowercase(Locale.ROOT)
            lookup(word)?.takeIf { it > 0 } ?: run {
                estimated++
                val groups = Regex("[aeiouy]+").findAll(word).count()
                val silentE = if (word.length > 2 && word.endsWith("e") && !word.endsWith("le")) 1 else 0
                (groups - silentE).coerceAtLeast(1)
            }
        }
        return Count(total, estimated)
    }
}
