package dev.omalauncher.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.voice.Speech
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

internal fun dictationStrength(raw: Float): Float =
    if (raw.isFinite()) sqrt(((raw - .08f) * 2f).coerceIn(0f, 1f)) else 0f

internal fun advanceDictationLight(current: Float, target: Float, millis: Float): Float {
    val tau = if (target > current) 24f else 83f
    val next = target + (current - target) * exp(-millis.coerceIn(0f, 64f) / tau)
    return if (abs(next - target) < .004f) target else next
}

@Composable
internal fun Modifier.dictationGlow(speech: Speech, active: Boolean, accent: Color, surface: Color, shape: Shape): Modifier {
    val reduced = LocalReduceMotion.current
    val ready = active && !speech.preparing && speech.error == null
    val visibility = animateFloatAsState(
        targetValue = if (ready) 1f else 0f,
        animationSpec = if (reduced) snap() else tween(if (ready) 150 else 125),
        label = "dictationRim",
    )
    var light by remember(speech) { mutableFloatStateOf(0f) }
    var phase by remember(speech) { mutableFloatStateOf(0f) }
    LaunchedEffect(speech, ready, reduced) {
        if (!ready || reduced) return@LaunchedEffect
        light = 0f
        phase = 0f
        fun strength() = if (speech.pausing) 0f else dictationStrength(speech.level)
        while (true) {
            snapshotFlow { strength() }.first { it > 0f }
            var previous = withFrameNanos { it }
            do {
                val now = withFrameNanos { it }
                val dt = ((now - previous) / 1_000_000f).coerceAtMost(64f)
                previous = now
                light = advanceDictationLight(light, strength(), dt)
                phase += light * dt * .0044f
            } while (light > 0f)
        }
    }
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val clip = Path().apply { addOutline(outline) }
        val rim = Stroke(3.dp.toPx())
        val dark = surface.luminance() < .4f
        val cool = lerp(accent, if (dark) Color(0xFF916AFF) else Color(0xFF603AB5), .55f)
        val warm = if (dark) Color(0xFFFF9DBB) else Color(0xFFCA4379)
        val tip = if (dark) Color(0xFFFFEDE1) else Color(0xFF8A1D6A)
        fun plume(color: Color) = Brush.radialGradient(
            0f to color,
            .42f to color.copy(alpha = .64f),
            1f to color.copy(alpha = 0f),
            center = Offset.Zero,
            radius = 1f,
        )
        val veil = plume(cool)
        val rose = plume(warm)
        val glint = plume(tip)
        val origin = Offset(-1f, -1f)
        val bounds = Size(2f, 1f)
        val depth = minOf(12.dp.toPx(), size.height * .24f)
        onDrawWithContent {
            val alpha = visibility.value
            val power = if (reduced) 0f else light
            if (alpha > 0f && size.width > 0 && depth > 0f) {
                clipPath(clip) {
                    drawOutline(outline, accent, alpha = alpha * (if (reduced) 1f else .68f), style = rim)
                    if (power > 0f) {
                        val peak = size.width * (.5f + .115f * sin(phase))
                        val h = depth * (.28f + .72f * power)
                        val intensity = alpha * sqrt(power)
                        fun glow(brush: Brush, x: Float, width: Float, height: Float, strength: Float) {
                            withTransform({
                                translate(x, size.height)
                                scale(width, height, Offset.Zero)
                            }) {
                                drawRect(brush, origin, bounds, intensity * strength)
                            }
                        }
                        glow(veil, center.x, size.width * .55f, h, .8f)
                        glow(veil, center.x, size.width * .52f, h * .28f, 1f)
                        glow(rose, peak, size.width * (.15f + .09f * power), h * .9f, .94f)
                        glow(glint, peak, size.width * .115f, h * .45f, .97f)
                    }
                }
            }
            drawContent()
        }
    }
}
