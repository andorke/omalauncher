package dev.omalauncher.digitalassistant.physics

import kotlin.math.abs

class Spring1D(
    var value: Float = 0f,
    var velocity: Float = 0f,
    val stiffness: Float = 160f,
    val damping: Float = 15f,
) {
    fun step(target: Float, dtSec: Float): Float {
        val dt = dtSec.coerceIn(0f, MAX_DT_SEC)
        if (dt == 0f) return value
        velocity += ((target - value) * stiffness - velocity * damping) * dt
        value += velocity * dt
        return value
    }

    fun impulse(deltaVelocity: Float) {
        velocity += deltaVelocity
    }

    fun snap(to: Float) {
        value = to
        velocity = 0f
    }

    fun isSettled(
        target: Float,
        positionEps: Float = 0.08f,
        velocityEps: Float = 0.35f,
    ): Boolean = abs(target - value) <= positionEps && abs(velocity) <= velocityEps

    companion object {
        const val MAX_DT_SEC = 0.033f
    }
}

class Spring2D(
    x: Float = 0f,
    y: Float = 0f,
    stiffness: Float = 150f,
    damping: Float = 14.5f,
) {
    val x = Spring1D(value = x, stiffness = stiffness, damping = damping)
    val y = Spring1D(value = y, stiffness = stiffness, damping = damping)

    fun step(targetX: Float, targetY: Float, dtSec: Float) {
        x.step(targetX, dtSec)
        y.step(targetY, dtSec)
    }

    fun snap(toX: Float, toY: Float) {
        x.snap(toX)
        y.snap(toY)
    }

    fun isSettled(
        targetX: Float,
        targetY: Float,
        positionEps: Float = 0.15f,
        velocityEps: Float = 0.5f,
    ): Boolean = x.isSettled(targetX, positionEps, velocityEps) &&
        y.isSettled(targetY, positionEps, velocityEps)
}
