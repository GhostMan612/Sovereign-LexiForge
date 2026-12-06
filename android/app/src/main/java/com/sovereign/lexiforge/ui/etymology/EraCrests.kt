// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.etymology

import com.sovereign.lexiforge.R

/** Maps a Wiktionary language code to the matching Asset Vault era crest. */
fun eraCrestRes(langCode: String): Int = when (langCode) {
    "grc" -> R.drawable.crest_greek
    "la", "LL.", "ML." -> R.drawable.crest_latin
    "fro", "frm", "xno" -> R.drawable.crest_old_french
    "ang", "enm", "en" -> R.drawable.crest_old_english
    "non" -> R.drawable.crest_old_norse
    else -> R.drawable.crest_pie // Proto-Germanic / Proto-Italic / PIE / unknown
}
