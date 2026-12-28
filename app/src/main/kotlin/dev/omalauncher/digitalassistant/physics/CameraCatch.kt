package dev.omalauncher.digitalassistant.physics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

internal data class CameraJump(
    val x: Float,
    val y: Float,
    val cell: Float,
    val direction: Float,
    val phase: Float,
    val reveal: Float,
    val stunt: CallFlightPose? = null,
) {
    fun neckBase(edge: PointF2): PointF2 {
        val blend = (reveal * 3f).coerceIn(0f, 1f)
        return PointF2(edge.x + (x - edge.x) * blend, edge.y + (y - edge.y) * blend)
    }
}

class CameraCatch(
    val cx: Float,
    val cy: Float,
    val radius: Float,
    private val reduceMotion: Boolean,
    val wide: Boolean = false,
) {
    private var previous = Float.NaN
    private var lastTime = Float.NEGATIVE_INFINITY
    private var hitTime = Float.NEGATIVE_INFINITY
    private var impulse = 0f
    private var armed = true
    private var entrySide = 0f
    private var progress = 0f
    internal var jump: CameraJump? = null
        private set
    var flinch = 0f
        private set
    var contact = 0f
        private set
    var angle = 0f
        private set

    internal fun headStep(dx: Float, y: Float, density: Float, dt: Float): Float {
        val proximity = smooth((cy + radius + 98f * density - y) / (28f * density))
        if (reduceMotion || wide || proximity == 0f) return dx
        val limit = 1240f * density * dt
        return dx + (dx.coerceIn(-limit, limit) - dx) * proximity
    }

    internal fun rootSpeed(distance: Float, speed: Float, dt: Float): Float {
        if (reduceMotion || wide || dt <= 0f) return speed
        val gap = (abs(distance) - 2.2f * radius).coerceAtLeast(0f)
        if (gap > 0f && distance * speed >= 0f) return speed
        val resistance = smooth((2.2f - abs(distance) / radius) / 0.9f)
        val limit = radius * (14f - 2f * resistance) + gap / dt
        return speed.coerceIn(-limit, limit)
    }

    internal fun reset() {
        previous = Float.NaN
        entrySide = 0f
        progress = 0f
        armed = true
        jump = null
        flinch = 0f
        contact = 0f
        hitTime = Float.NEGATIVE_INFINITY
    }

    internal fun followEdge(s: Float, length: Float, cell: Float, time: Float) {
        val gap = PerimeterTrack.shortestPerimDelta(cx, s, length)
        val approach = min(length * .2f, 4f * (radius + 2.85f * cell))
        if (abs(gap) > approach) {
            if (previous.isFinite()) reset()
            return
        }
        travel(cx + gap, cell, time)
    }

    internal fun travel(x: Float, cell: Float, time: Float) {
        if (reduceMotion || wide) return
        val offset = (x - cx) / (radius + 2.85f * cell)
        val before = previous
        val elapsed = time - lastTime
        val dt = if (before.isFinite()) elapsed.coerceIn(0f, .08f) else 1f / 60f
        if (dt == 0f) return
        previous = offset
        lastTime = time
        val crossed = elapsed <= .12f && before * offset < 0f
        if (armed && before.isFinite() && (abs(offset) < 1f || crossed)) {
            impulse = ((offset - before) / (dt * 13f)).coerceIn(-1f, 1f)
            hitTime = time
            armed = false
        } else if (abs(offset) > 1.6f && time - hitTime > .28f) armed = true
        flinch = abs(impulse) * smooth(1f - abs(time - hitTime - .065f) / .065f)
        contact = smooth((1.5f - abs(offset)) / .55f)
        angle = (offset / .58f).coerceIn(-1f, 1f) * (PI.toFloat() / 2f)
        if (entrySide == 0f) {
            if (abs(offset) > 1.5f && !crossed) return
            entrySide = when {
                before.isFinite() && before != 0f -> sign(before)
                offset != 0f -> sign(offset)
                else -> -1f
            }
        }
        val goal = (.5f - offset * entrySide / 3.6f).coerceIn(0f, 1f)
        progress += (goal - progress).coerceIn(-dt * 4.2f, dt * 4.2f)
        if (progress >= .999f || progress <= .001f) {
            entrySide = 0f
            progress = 0f
            jump = null
            return
        }
        val phase = progress
        val direction = -entrySide
        val run = ((phase - .18f) / .57f).coerceIn(0f, 1f)
        val reveal = smooth(phase / .2f) * smooth((1f - phase) / .25f)
        val unit = min(cell, radius * .24f)
        val stride = sin(PI.toFloat() * run)
        val balance = .28f * sin(time * 4f) * stride
        val chest = cy + radius + (8.5f + balance + .7f * abs(sin(phase * 4f * PI.toFloat()))) * unit
        val anchor = -1.5f * unit + (chest + 1.5f * unit) * reveal
        val footX = cx + direction * (phase * 2f - 1f) * (radius + 9f * unit)
        jump = CameraJump(footX + direction * 4f * unit * stride, anchor - (1f - stride) * radius * .24f * reveal,
            unit, direction, phase, reveal)
    }

    internal fun bend(x: FloatArray, y: FloatArray, cell: Float, time: Float): Boolean {
        val clearance = radius + 2.85f * cell
        val end = y.lastIndex
        if (jump != null || y[0] > cy || y[end] <= cy + clearance) return false
        val offset = (neckX(x, y, cy) - cx) / clearance
        val age = time - hitTime
        val touch = smooth((1.5f - abs(offset)) / .55f)
        if (touch == 0f && age > .3f) return false
        val side = if (offset >= 0f) 1f else -1f
        val start = y[0]
        val height = y[end] - start
        for (j in 1 until end) {
            val u = (y[j] - start) / height
            val fromCamera = y[j] - cy
            val t = (fromCamera / clearance).coerceIn(-1.5f, 1.5f)
            val extent = clearance * (1f - .43f * t * t).coerceAtLeast(0f)
            val displacement = (extent - (x[j] - cx) * side).coerceAtLeast(0f)
            val weight = smooth((1.5f - abs(t)) / .5f)
            x[j] += side * displacement * weight
            if (age < 0.3f && fromCamera > clearance) {
                val pulse = smooth(1f - abs((age - u * 0.18f) / 0.085f))
                val envelope = smooth((fromCamera - clearance) / clearance) * sin(PI.toFloat() * u)
                x[j] -= impulse * pulse * cell * 2.4f * envelope
            }
        }
        return true
    }

    private fun neckX(x: FloatArray, y: FloatArray, height: Float): Float {
        var i = 1
        while (i < y.lastIndex && y[i] < height) i++
        val t = (height - y[i - 1]) / (y[i] - y[i - 1]).coerceAtLeast(0.001f)
        return x[i - 1] + (x[i] - x[i - 1]) * t
    }

    private fun smooth(value: Float): Float {
        val u = value.coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }
}
