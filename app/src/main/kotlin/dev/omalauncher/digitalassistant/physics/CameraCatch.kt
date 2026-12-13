package dev.omalauncher.digitalassistant.physics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

internal data class CameraJump(
    val x: Float,
    val y: Float,
    val cell: Float,
    val direction: Float,
    val phase: Float,
    val edge: Float,
)

class CameraCatch(
    val cx: Float,
    val cy: Float,
    val radius: Float,
    private val reduceMotion: Boolean,
) {
    private var previous = Float.NaN
    private var lastTime = Float.NEGATIVE_INFINITY
    private var hitTime = Float.NEGATIVE_INFINITY
    private var impulse = 0f
    private var armed = true
    private var approachSide = 0f
    private var jumpTime = Float.NEGATIVE_INFINITY
    private var jumpDirection = 0f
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
        if (reduceMotion || proximity == 0f) return dx
        val limit = 1240f * density * dt
        return dx + (dx.coerceIn(-limit, limit) - dx) * proximity
    }

    internal fun rootSpeed(distance: Float, speed: Float, dt: Float): Float {
        if (reduceMotion || dt <= 0f) return speed
        val gap = (abs(distance) - 2.2f * radius).coerceAtLeast(0f)
        if (gap > 0f && distance * speed >= 0f) return speed
        val resistance = smooth((2.2f - abs(distance) / radius) / 0.9f)
        val limit = radius * (14f - 6f * resistance) + gap / dt
        return speed.coerceIn(-limit, limit)
    }

    internal fun bend(x: FloatArray, y: FloatArray, cell: Float, time: Float): Boolean {
        val clearance = radius + 2.85f * cell
        val end = y.lastIndex
        jump = null
        if (y[0] > cy || y[end] <= cy + clearance) {
            approachSide = 0f
            jumpTime = Float.NEGATIVE_INFINITY
            previous = Float.NaN
            contact = 0f
            flinch = 0f
            return false
        }
        val offset = (neckX(x, y, cy) - cx) / clearance
        val dt = time - lastTime
        if (!reduceMotion && dt > 0f) {
            if (approachSide * offset < -0.035f && dt <= 0.1f && time - jumpTime > 0.32f) {
                jumpTime = time
                jumpDirection = -approachSide
                approachSide = 0f
            }
            if (abs(offset) > 0.85f) approachSide = sign(offset)
            val crossed = previous * offset < 0f
            if (armed && previous.isFinite() && dt <= 0.1f && (abs(offset) < 1f || crossed)) {
                impulse = ((offset - previous) / (dt * 13f)).coerceIn(-1f, 1f)
                hitTime = time
                armed = false
            } else if (abs(offset) > 1.6f && time - hitTime > 0.28f) {
                armed = true
            }
            previous = offset
            lastTime = time
        }

        val age = time - hitTime
        flinch = abs(impulse) * smooth(1f - abs(age - 0.065f) / 0.065f)
        contact = smooth((1.5f - abs(offset)) / 0.55f)
        val phase = (time - jumpTime) / 0.32f
        if (contact == 0f && age > 0.3f && phase >= 1f) return false

        angle = (offset / 0.58f).coerceIn(-1f, 1f) * (PI.toFloat() / 2f)
        val hookX = cx + sin(angle) * clearance
        val hookY = cy + cos(angle) * clearance
        val start = y[0]
        val lift = (hookY - start) * smooth((1.1f - abs(offset)) / 0.52f)
        val height = y[end] - start
        val release = min(clearance * 2.8f, y[end] - cy)
        for (j in 0 until end) {
            val u = (y[j] - start) / height
            y[j] += lift * (1f - u)
            val fromCamera = y[j] - cy
            val weight = contact * smooth((release - fromCamera) / (release - clearance * 0.6f))
            x[j] += (hookX - x[j]) * weight
            if (abs(fromCamera) < clearance) {
                val dx = x[j] - cx
                val distance = hypot(dx, fromCamera)
                if (distance < clearance) {
                    val scale = clearance / distance.coerceAtLeast(0.001f)
                    x[j] = cx + dx * scale
                    y[j] = cy + fromCamera * scale
                }
            }
            if (age < 0.3f && fromCamera > clearance) {
                val pulse = smooth(1f - abs((age - u * 0.18f) / 0.085f))
                val envelope = smooth((fromCamera - clearance) / clearance) * sin(PI.toFloat() * u)
                x[j] -= impulse * pulse * cell * 2.4f * envelope
            }
        }
        if (phase < 1f) {
            val room = y[end] - 10f * cell - cy - radius
            val reveal = smooth(phase / 0.2f) * smooth((1f - phase) / 0.34f)
            val unit = min(cell, room / 18f)
            if (unit > 0.5f && reveal > 0f) {
                val arc = sin(PI.toFloat() * phase)
                val chest = cy + radius + (9.8f - 1.6f * arc) * unit
                val hidden = y[0] - 5f * unit
                val anchor = hidden + (chest - hidden) * reveal
                val shoulder = (anchor + 2.4f * unit).coerceAtLeast(y[0])
                jump = CameraJump(neckX(x, y, shoulder), anchor, unit, jumpDirection, phase, y[0])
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
