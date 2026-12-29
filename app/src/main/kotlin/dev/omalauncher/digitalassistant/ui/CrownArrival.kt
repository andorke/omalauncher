package dev.omalauncher.digitalassistant.ui

import dev.omalauncher.digitalassistant.state.DockEdge
import kotlin.math.*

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
        fall = q * (.055f + .945f * q)
        val load = ease(time, .142f, .382f) * (1f - ease(time, .382f, .495f))
        val recoil = ease(time, .415f, .548f) * (1f - ease(time, .548f, .781f))
        val t = max(0f, age)
        press = .48f * load - .32f * recoil + 1.94f * exp(-12f * t) * sin(24f * t) * (1f - ease(t, .21f, .36f))
        reach = recoil + settle(fraction(age, -.25f, 0f)) * (1f - ease(age, 0f, .15f))
    }

    companion object {
        const val LIFT = .458f
        const val FALL = 1.83f
        fun fraction(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)
        fun smooth(q: Float) = q * q * (3f - 2f * q)
        fun ease(t: Float, from: Float, to: Float) = smooth(fraction(t, from, to))
        fun settle(q: Float) = q * q * q * (10f + q * (-15f + 6f * q))
    }
}
