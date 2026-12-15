package dev.omalauncher.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal fun Modifier.composerHeight(reduced: Boolean): Modifier =
    if (reduced) this else animateContentSize(
        animationSpec = spring(dampingRatio = .86f, stiffness = 510f),
        alignment = Alignment.BottomStart,
    )

internal class VoiceTrace {
    private val samples = FloatArray(48)
    private var head = 0
    private var carry = 0f
    private var energy = 0f

    fun clear() {
        samples.fill(0f)
        head = 0
        carry = 0f
        energy = 0f
    }

    fun push(raw: Float, milliseconds: Float) {
        val dt = milliseconds.coerceIn(0f, 80f)
        val level = if (raw.isFinite()) sqrt(((raw - .018f) / .982f).coerceIn(0f, 1f)) else 0f
        val tau = if (level > energy) 29f else 117f
        energy += (level - energy) * (1f - exp(-dt / tau))
        if (energy < .01f) energy = 0f
        carry += dt / 26f
        while (carry >= 1f) {
            head = (head + 1) % samples.size
            samples[head] = energy
            carry -= 1f
        }
    }

    fun sample(age: Float): Float {
        val t = (age - carry).coerceIn(0f, samples.size - 2f)
        val index = (head - t.toInt() + samples.size) % samples.size
        val newer = samples[index]
        val older = samples[(index + samples.size - 1) % samples.size]
        return if (age < 1f) energy else newer + (older - newer) * (t - t.toInt())
    }
}

@Composable
internal fun VoiceCrest(
    amplitude: () -> Float,
    color: Color,
    modifier: Modifier,
    fromRight: Boolean,
    compact: Boolean = false,
) {
    val latest by rememberUpdatedState(amplitude)
    val reduced = LocalReduceMotion.current
    val trace = remember(reduced) { VoiceTrace() }
    val frame = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(trace) {
        if (reduced) return@LaunchedEffect
        while (true) {
            snapshotFlow { latest() }.first { it > .018f }
            var previous = withFrameNanos { it }
            var silence = 0f
            while (silence < 1900f) {
                val now = withFrameNanos { it }
                val dt = (now - previous) / 1_000_000f
                if (dt < 15f) continue
                previous = now
                val value = latest()
                silence = if (value > .018f) 0f else silence + dt.coerceAtMost(80f)
                trace.push(value, dt)
                frame.floatValue += 1f
            }
        }
    }
    Canvas(modifier) {
        if (size.minDimension <= 0f) return@Canvas
        val count = (size.width / (if (compact) 4.dp else 5.dp).toPx()).roundToInt().coerceIn(5, 72)
        val step = size.width / count
        val radius = minOf(step * .31f, if (compact) 1.25.dp.toPx() else 1.65.dp.toPx())
        val layers = if (compact) 2 else 5
        val dy = (size.height * .5f - radius) / (layers + if (compact) 0f else 1.6f)
        val fixed = if (reduced) latest().coerceIn(0f, 1f) else 0f
        if (!reduced) frame.floatValue
        var peak = .5f
        var crest = 0
        for (i in 0 until count) {
            val t = i.toFloat() / (count - 1)
            val distance = abs(t - .5f) * 2f
            val strength = if (reduced) fixed * (1f - distance) else {
                val age = t * 43f
                val envelope = trace.sample(age) * .7f + trace.sample(age + 1.4f) * .3f
                envelope * (1f - t * t) * (.44f + .56f * (t * 13f).coerceAtMost(1f))
            }
            if (strength > peak) {
                peak = strength
                crest = i
            }
            val x = (i + .5f) * step
            val height = strength * layers
            val alpha = (.26f + strength * .95f).coerceAtMost(1f)
            for (j in -layers..layers) {
                val coverage = (height + 1f - abs(j)).coerceIn(0f, 1f)
                if (coverage == 0f) continue
                drawCircle(
                    if (strength > .65f && abs(j) >= height - .65f) Color.White else color,
                    radius * (.74f + .26f * coverage),
                    Offset(if (fromRight) size.width - x else x, center.y + j * dy),
                    alpha * coverage,
                )
            }
        }
        if (!compact && !reduced && peak > .5f) {
            val x = (crest + .5f) * step
            val y = center.y - (peak * layers + 1.2f) * dy
            for (i in -2..2) {
                drawCircle(Color(0xffffc34f), radius * .85f,
                    Offset((if (fromRight) size.width - x else x) + i * radius * 1.85f, y + abs(i % 2) * radius * 1.5f),
                    ((peak - .5f) * 4f).coerceAtMost(1f))
            }
        }
    }
}
