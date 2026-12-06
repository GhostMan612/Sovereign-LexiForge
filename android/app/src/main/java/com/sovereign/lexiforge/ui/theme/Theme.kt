// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val ObsidianBg = Color(0xFF0B0D12)
val SlateSurface = Color(0xFF151923)
val HairlineBorder = Color(0xFF2A3142)
val LivingGold = Color(0xFFF2C14E)
val RhymeCyan = Color(0xFF38BDF8)
val SlantViolet = Color(0xFFA855F7)
val OntologyEmerald = Color(0xFF34D399)
val DoubletCoral = Color(0xFFFB7185)
val InkPrimary = Color(0xFFF3F5F9)
val InkMuted = Color(0xFF94A3B8)

private val LexiColorScheme = darkColorScheme(
    primary = LivingGold,
    secondary = RhymeCyan,
    tertiary = SlantViolet,
    background = ObsidianBg,
    surface = SlateSurface,
    onPrimary = ObsidianBg,
    onBackground = InkPrimary,
    onSurface = InkPrimary,
    outline = HairlineBorder,
)

/**
 * Asset Pack 13 font mapping: LexiSans (Inter) is the default body
 * face, LexiSerif (Noto Serif) carries display/headline/title text,
 * LexiMono (Noto Sans Mono) is for IPA, syllables and technical text
 * (applied directly at those call sites — see WordDossierScreen).
 */
private val LexiTypography = with(Typography()) {
    Typography(
        displayLarge = displayLarge.copy(fontFamily = LexiSerifFamily),
        displayMedium = displayMedium.copy(fontFamily = LexiSerifFamily),
        displaySmall = displaySmall.copy(fontFamily = LexiSerifFamily),
        headlineLarge = headlineLarge.copy(fontFamily = LexiSerifFamily),
        headlineMedium = headlineMedium.copy(fontFamily = LexiSerifFamily),
        headlineSmall = headlineSmall.copy(fontFamily = LexiSerifFamily),
        titleLarge = titleLarge.copy(fontFamily = LexiSerifFamily),
        titleMedium = titleMedium.copy(fontFamily = LexiSerifFamily),
        titleSmall = titleSmall.copy(fontFamily = LexiSerifFamily),
        bodyLarge = bodyLarge.copy(fontFamily = LexiSansFamily),
        bodyMedium = bodyMedium.copy(fontFamily = LexiSansFamily),
        bodySmall = bodySmall.copy(fontFamily = LexiSansFamily),
        labelLarge = labelLarge.copy(fontFamily = LexiSansFamily),
        labelMedium = labelMedium.copy(fontFamily = LexiSansFamily),
        labelSmall = labelSmall.copy(fontFamily = LexiSansFamily),
    )
}

@Composable
fun SovereignLexiForgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LexiColorScheme, typography = LexiTypography, content = content)
}
