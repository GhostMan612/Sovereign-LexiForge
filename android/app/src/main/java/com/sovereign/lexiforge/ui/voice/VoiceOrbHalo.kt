package com.sovereign.lexiforge.ui.voice

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.SlantViolet

/**
 * Q2 (G1-2, g2-1, g2-2): the Voice Orb halo, moved out of MainActivity
 * into `ui/voice/` (g2-2 — the overlay card already lived here, the halo
 * Canvas did not). The halo is the orb's *drawing*; `VoiceOrbOverlay` is
 * the transcript/reply/chips card. The misleading split is gone.
 *
 * All animated inputs are lambdas read inside Draw only, so the mic level
 * and the idle transition never trigger recomposition per frame:
 * - [level]: live mic level 0f..1f from `VoiceUiState.audioLevel` (the m42
 *   RMS signal, Q2 step 1). 0f when not listening.
 * - [halo]/[ring]: the idle `rememberInfiniteTransition` values, kept as
 *   the fallback/time driver when not listening.
 * - [isActive]: `isListening || speaking`.
 *
 * Glow (Pack 5 §5.2 shape, API-gated per audit #4 H7 — the
 * `RuntimeShader` failure below API 33 is a class-linkage error at load,
 * not a shader crash, so the guard is load-bearing):
 * - API 33+: [GLOW_AGSL] via `ShaderBrush` in `drawWithCache`, with the
 *   mic level as the `level` uniform. The shader is drawn as a full-size
 *   rect (its `fragCoord` is then unambiguously the canvas space), with
 *   the idle halo scale driving the falloff instead of the clip radius.
 * - Below 33: cached `Brush.radialGradient` fallback, drawn as a circle
 *   whose radius tracks the idle halo. Same visual, no `RuntimeShader`
 *   touched below API 33.
 *
 * g2-1: the ring `Stroke(2f)` is hoisted into the `drawWithCache` block —
 * it was previously allocated inside the draw block once per frame while
 * listening/speaking.
 */
private const val GLOW_AGSL = """
    uniform vec2 resolution;
    uniform float level;
    uniform float scale;
    uniform vec4 color;
    half4 main(vec2 fragCoord) {
        vec2 p = fragCoord / resolution - 0.5;
        float d = length(p) * 2.0 / scale;
        float pulse = 0.55 + 0.45 * level;
        float glow = smoothstep(1.0, 0.15, d) * pulse;
        return color * glow;
    }
"""

@Composable
fun VoiceOrbHalo(
    level: () -> Float,
    halo: () -> Float,
    ring: () -> Float,
    isActive: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    // Created once, guarded: RuntimeShader does not exist below API 33.
    val glowShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(GLOW_AGSL) }.getOrNull()
        } else {
            null
        }
    }
    Box(
        modifier.drawWithCache {
            // g2-1: ring stroke hoisted out of the per-frame draw.
            val ringStroke = Stroke(2f)
            // AGP 9 lint does not follow the remember-guarded null flow: the
            // explicit SDK check at each use site is the API-33 guard.
            val hasShader = glowShader != null &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            val glowBrush = if (hasShader) {
                ShaderBrush(glowShader!!)
            } else {
                Brush.radialGradient(
                    colors = listOf(SlantViolet.copy(alpha = 0.12f), Color.Transparent),
                    center = Offset(size.width / 2f, size.height / 2f),
                    radius = size.minDimension / 2f,
                )
            }
            onDrawWithContent {
                val lvl = level().coerceIn(0f, 1f)
                val h = halo()
                val center = Offset(size.width / 2f, size.height / 2f)
                if (hasShader) {
                    glowShader!!.setFloatUniform("resolution", size.width, size.height)
                    glowShader!!.setFloatUniform("level", lvl)
                    glowShader!!.setFloatUniform("scale", h)
                    glowShader!!.setFloatUniform(
                        "color",
                        SlantViolet.red,
                        SlantViolet.green,
                        SlantViolet.blue,
                        0.12f,
                    )
                    drawRect(brush = glowBrush, size = size)
                } else {
                    drawCircle(glowBrush, size.minDimension / 2f * h, center)
                }
                drawCircle(LivingGold.copy(alpha = 0.07f * h), size.minDimension / 2f * 0.68f * h, center)
                if (isActive()) {
                    val r = ring()
                    drawCircle(
                        SlantViolet.copy(alpha = (1f - r) * 0.6f),
                        size.minDimension / 2f * (0.55f + r * 0.45f),
                        center,
                        style = ringStroke,
                    )
                }
            }
        },
    )
}
