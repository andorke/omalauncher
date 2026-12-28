package dev.omalauncher.digitalassistant.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.util.lerp
import dev.omalauncher.digitalassistant.physics.NeckPose
import dev.omalauncher.digitalassistant.physics.PerimeterSample
import dev.omalauncher.digitalassistant.physics.PerimeterWall
import kotlin.math.PI
import kotlin.math.sin

internal class CallFold(val token: String, val size: Size, val top: Float, val controls: Float, val short: Boolean) {
    lateinit var root: PerimeterSample
    var x = 0f
    var y = 0f
    var cell = 0f
    var pose = NeckPose.Rest
    var time = 0f
    var progress by mutableFloatStateOf(0f)
    val active get() = progress < 1f
    val chrome get() = 1f - ease(progress / .34f)
    val wave get() = 1f - ease(progress / .53f)
    val arrival get() = ease((progress - .55f) / .45f)
    private val travel get() = ease(progress / .92f)
    private val arc get() = sin(PI * travel).toFloat()

    fun fits(width: Float, height: Float) = size.width == width && size.height == height
    fun headX(to: Float) = lerp(x, to, travel)
    fun headY(to: Float) = lerp(y, to, travel) - cell * 4.2f * arc
    fun dot(to: Float) = lerp(cell, to, ease(progress / .85f)) * (1f + .055f * sin(PI * arrival).toFloat())
    fun neck(to: NeckPose): NeckPose {
        val blend = pose.blend(to, travel)
        return blend.copy(pitch = blend.pitch - .19f * arc + .09f * sin(PI * arrival).toFloat(), bend = blend.bend + arc * 1.8f)
    }

    fun anchor(to: PerimeterSample): PerimeterSample {
        val t = ease((progress - .04f) / .96f)
        if (to.wall == PerimeterWall.Bottom) {
            val x = lerp(root.x, to.x, ease((t - .34f) / .66f))
            val y = lerp(root.y, to.y, ease(t / .34f))
            return (if (t < .34f) root else to).copy(x = x, y = y)
        }
        return to.copy(x = lerp(root.x, to.x, t), y = lerp(root.y, to.y, t))
    }

    fun shade(scope: DrawScope, target: Offset, bottom: Boolean, left: Boolean, color: Color) {
        val p = ease((progress - .12f) / .88f)
        val d = scope.density
        val w = size.width
        val h = size.height
        val center = headY(target.y)
        val edge = headX(target.x)
        val gap = lerp(w * .65f, 18f * d, p)
        val half = lerp(h * .66f, 22f * d, p)
        val start = if (left || bottom) -80f * d else (edge - gap).coerceAtLeast(0f)
        val end = if (left && !bottom) (edge + gap).coerceAtMost(w) else w + 80f * d
        val upper = (center - half).coerceAtLeast(0f)
        val lower = if (bottom) h + 80f * d else (center + half).coerceAtMost(h)
        val radius = d * (56f * p + 26f * arc)
        scope.drawRoundRect(
            color.copy(alpha = color.alpha * (1f - ease((progress - .8f) / .2f))),
            Offset(start, upper), Size(end - start, lower - upper), CornerRadius(radius),
        )
    }

    private fun ease(value: Float): Float {
        val f = value.coerceIn(0f, 1f)
        return f * f * (3f - 2f * f)
    }
}
