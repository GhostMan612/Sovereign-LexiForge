// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.sovereign.lexiforge.R

val LexiSerifFamily = FontFamily(
    Font(R.font.noto_serif_regular, FontWeight.Normal),
    Font(R.font.noto_serif_italic, FontWeight.Normal, FontStyle.Italic),
    Font(R.font.noto_serif_bold, FontWeight.Bold),
    Font(R.font.noto_serif_bold_italic, FontWeight.Bold, FontStyle.Italic),
)

val LexiSansFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

val LexiMonoFamily = FontFamily(
    Font(R.font.noto_sans_mono_regular, FontWeight.Normal),
    Font(R.font.noto_sans_mono_bold, FontWeight.Bold),
)

enum class AppBackgroundTheme(val label: String, @DrawableRes val drawableRes: Int?) {
    PURE_OBSIDIAN("Pure Obsidian", null),
    OBSIDIAN_PARCHMENT("Obsidian Parchment", R.drawable.bg_opt_obsidian_parchment),
    COSMIC_ROOTS("Cosmic Roots", R.drawable.bg_opt_cosmic_roots),
    MIDNIGHT_SOUNDWAVE("Midnight Soundwave", R.drawable.bg_opt_midnight_soundwave),
    VELVET_FILIGREE("Velvet Filigree", R.drawable.bg_menu_velvet_filigree),
}
