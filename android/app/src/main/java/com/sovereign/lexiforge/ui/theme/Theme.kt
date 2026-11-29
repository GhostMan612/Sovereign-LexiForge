package com.sovereign.lexiforge.ui.theme

import androidx.compose.material3.MaterialTheme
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

@Composable
fun SovereignLexiForgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LexiColorScheme, content = content)
}
