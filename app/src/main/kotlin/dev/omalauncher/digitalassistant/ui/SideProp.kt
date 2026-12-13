package dev.omalauncher.digitalassistant.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
import dev.omalauncher.digitalassistant.state.PresentationMode
import kotlin.math.sin

internal enum class SideProp {
    Microphone, Lamp, Laptop, Question, Envelope;

    companion object {
        fun forState(mode: PresentationMode, thinking: Boolean, done: Boolean): SideProp? = when (mode) {
            PresentationMode.Listening -> Microphone
            PresentationMode.Working -> if (thinking) Lamp else Laptop
            PresentationMode.Approval -> Question
            PresentationMode.Speaking -> Envelope
            PresentationMode.Dialog -> if (done) Envelope else null
            else -> null
        }
    }
}

internal class SidePropMotion {
    data class Slot(val center: Float, val cell: Float)

    companion object {
        fun slot(lastDot: Float, floor: Float, d: Float): Slot {
            val radius = ((floor - lastDot) * 0.5f - 5.2f * d).coerceIn(0f, 22.5f * d)
            return Slot(floor - 5.2f * d - radius, radius / 10f)
        }
    }

    var reserve = 0f
        private set
    var shown: SideProp? = null
        private set
    var reveal = 0f
        private set

    fun step(target: SideProp?, dt: Float, reduced: Boolean) {
        if (reduced) {
            shown = target
            reveal = if (target == null) 0f else 1f
            reserve = reveal
            return
        }
        reserve = (reserve + dt * if (target != null) 7f else -5f).coerceIn(0f, 1f)
        if (shown == null) shown = target
        if (shown != target) {
            reveal = (reveal - dt / 0.13f).coerceAtLeast(0f)
            if (reveal == 0f) shown = target
        } else if (shown != null) {
            reveal = (reveal + dt / 0.27f).coerceAtMost(1f)
        }
    }
}

internal fun DrawScope.drawSideProp(
    motion: SidePropMotion,
    dir: Float,
    lastDot: Float,
    floor: Float,
    opened: Float,
    d: Float,
    time: Float,
    voice: Float,
    accent: Color,
) {
    val prop = motion.shown ?: return
    val slot = SidePropMotion.slot(lastDot, floor, d)
    val u = slot.cell
    if (u <= 0f) return
    val r = minOf(motion.reveal, ((opened - 0.45f) / 0.55f).coerceIn(0f, 1f))
    val open = r * r * (3f - 2f * r)
    val wave = sin(time * 5f)
    val x = (if (dir < 0f) size.width else 0f) + dir * (open * 56f - 23f) * d
    val y = slot.center + wave * 1.1f * d
    val gold = Color(0xFFFFC047)
    val white = Color(0xFFF9F7FF)
    val mint = Color(0xFF79EDBD)
    val signal = accent.takeIf { it.luminance() > 0.42f && it != Color.White } ?: Color(0xFFC5B5FF)
    fun bar(i: Int, j: Int, w: Int, h: Int, color: Color) {
        drawRect(color, Offset(x + (i - 7.5f) * u, y + (j - 6.5f) * u), Size(w * u, h * u))
    }
    fun led(i: Int, j: Int, color: Color) = bar(i, j, 1, 1, color)
    rotate((1f - open) * 28f * dir + wave * 3f, Offset(x, y)) {
        when (prop) {
            SideProp.Microphone -> {
                bar(5, 0, 5, 8, Color.Black)
                bar(6, 0, 3, 7, signal)
                bar(5, 1, 5, 5, signal)
                bar(6, 1, 1, 3, white)
                bar(3, 4, 1, 4, white)
                bar(11, 4, 1, 4, white)
                bar(4, 8, 7, 1, white)
                bar(7, 9, 1, 3, white)
                bar(5, 12, 5, 1, white)
                val level = (voice * 4f).toInt()
                if (level > 0) {
                    bar(1, 6 - level, 1, level * 2, mint)
                    bar(13, 6 - level, 1, level * 2, mint)
                }
            }
            SideProp.Lamp -> {
                val light = gold.copy(alpha = 0.8f + 0.2f * wave)
                bar(5, 2, 5, 6, light)
                bar(4, 3, 7, 4, light)
                bar(6, 7, 3, 3, gold)
                bar(5, 4, 1, 2, white)
                bar(6, 10, 3, 1, white)
                led(7, 11, white)
                val ray = if (wave > 0f) 1 else 0
                bar(1 - ray, 5, 2, 1, gold)
                bar(12 + ray, 5, 2, 1, gold)
                led(3 - ray, 1, gold)
                led(11 + ray, 1, gold)
                led(7, 0, white)
            }
            SideProp.Laptop -> {
                val lid = (8f * open).toInt()
                if (lid > 1) {
                    bar(1, 10 - lid, 13, lid, signal)
                    bar(2, 11 - lid, 11, lid - 1, Color.Black)
                }
                if (lid >= 7) {
                    led(3, 5, white)
                    led(4, 6, white)
                    led(3, 7, white)
                    bar(6, 6, 1 + (time * 7).toInt() % 5, 1, mint)
                    if (wave > 0f) led(11, 6, white)
                }
                bar(0, 10, 15, 2, white)
                bar(6, 10, 3, 1, signal)
            }
            SideProp.Question -> {
                bar(7, 9, 1, 4, white)
                bar(2, 0, 11, 10, gold)
                bar(1, 1, 13, 8, gold)
                bar(5, 2, 5, 1, Color.Black)
                led(5, 3, Color.Black)
                bar(9, 3, 1, 2, Color.Black)
                bar(7, 5, 2, 1, Color.Black)
                led(7, 6, Color.Black)
                led(7, 8, Color.Black)
            }
            SideProp.Envelope -> {
                bar(1, 3, 13, 9, mint)
                for (i in 0..5) {
                    led(i + 2, 4 + i, Color.Black)
                    led(12 - i, 4 + i, Color.Black)
                }
                bar(6, 7, 3, 2, white)
                bar(10, 1, 5, 1, gold)
                bar(12, 0, 1, 3, gold)
            }
        }
    }
}
