package dev.omalauncher.digitalassistant.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import dev.omalauncher.digitalassistant.state.DockEdge
import kotlin.math.*

internal class VisibleCrown {
    private val xy = FloatArray(26)
    private val radius = FloatArray(13)
    private val ink = IntArray(13)
    private var count = 0
    var pad: CrownPad? = null

    fun clear() {
        count = 0
        pad = null
    }

    fun add(x: Float, y: Float, r: Float, color: Int) {
        xy[count * 2] = x
        xy[count * 2 + 1] = y
        radius[count] = r
        ink[count++] = color
    }

    fun snapshot(): CrownHandoff? {
        if (count != radius.size) return null
        return CrownHandoff(List(count) { i ->
            CrownPoint(Offset(xy[i * 2], xy[i * 2 + 1]), radius[i], ink[i])
        }, pad)
    }
}

internal data class CrownPoint(val at: Offset, val radius: Float, val color: Int)
internal data class CrownPad(val center: Offset, val halfWidth: Float, val halfHeight: Float, val tilt: Float, val opacity: Float)

internal class CrownHandoff(val points: List<CrownPoint>, val pad: CrownPad?) {
    fun progress(elapsed: Float) = CrownArrival.settle(CrownArrival.fraction(elapsed, 0f, .52f)).coerceIn(0f, 1f)

    fun position(i: Int, destination: Offset, progress: Float): Offset {
        val from = points[i].at
        if (progress <= 0f) return from
        if (progress >= 1f) return destination
        return lerp(from, destination, progress)
    }
}

internal class CrownArrival {
    private var start: Long? = null
    private var finished = false
    var edge = DockEdge.Bottom
        private set
    var width = 0f
        private set
    var height = 0f
        private set
    var density = 1f
        private set
    var time = 0f
        private set
    var press = 0f
        private set
    var reach = 0f
        private set
    var fall = 0f
        private set
    val active get() = start != null && !finished
    val side get() = edge != DockEdge.Bottom
    val contact get() = 2.721f
    val age get() = time - contact
    val airborne get() = active && time >= LIFT && time < contact
    val maxPitch get() = minOf(width * .041f, height * .047f, density * 18f)
    val home = FloatArray(26)

    fun cancel() {
        finished = true
        press = 0f
        reach = 0f
        fall = 1f
    }

    fun frame(now: Long, dock: DockEdge, w: Float, h: Float, d: Float, enabled: Boolean) {
        if (finished) return
        if (!enabled || w < 220f * d || h < 300f * d) return cancel()
        val first = start
        if (first == null) {
            start = now
            width = w
            height = h
            density = d
            edge = dock
            return
        }
        if (width != w || height != h || density != d || edge != dock) return cancel()
        time = max(time, (now - first) / 1e9f)
        if (age >= .36f) return cancel()
        val q = fraction(time, FALL, contact)
        val braking = fraction(q, 1f - LANDING_FRACTION, 1f)
        val travel = (q - .5f * LANDING_FRACTION * braking * braking) / (1f - .5f * LANDING_FRACTION)
        fall = travel * (.125f + .875f * travel)
        val load = ease(time, .142f, .382f) * (1f - ease(time, .382f, .495f))
        val recoil = ease(time, .415f, .548f) * (1f - ease(time, .548f, .781f))
        val t = max(0f, age)
        press = .48f * load - .32f * recoil + 1.94f * exp(-12f * t) * sin(24f * t) * (1f - ease(t, .21f, .36f))
        reach = recoil + settle(fraction(age, -.25f, 0f)) * (1f - ease(age, 0f, .15f))
    }

    companion object {
        const val LIFT = .458f
        const val FALL = 1.705f
        private const val LANDING_FRACTION = .10f
        fun joinProgress(q: Float): Float {
            val tail = fraction(q, .46f, 1f)
            return q + tail * tail * (1f - q)
        }
        fun fraction(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)
        fun smooth(q: Float) = q * q * (3f - 2f * q)
        fun ease(t: Float, from: Float, to: Float) = smooth(fraction(t, from, to))
        fun settle(q: Float) = q * q * q * (10f + q * (-15f + 6f * q))
    }
}
