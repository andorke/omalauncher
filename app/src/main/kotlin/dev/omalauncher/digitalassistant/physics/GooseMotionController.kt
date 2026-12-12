package dev.omalauncher.digitalassistant.physics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.sin

object GooseMotionController {
    const val DRAG_ABOVE_FINGER_DP = 34f
    const val DRAG_LIFT_RAMP_DP = 48f
    const val DISMISS_DURATION_SEC = 0.18f
    const val HEAD_SHAKE_DURATION_SEC = 0.28f
    const val LANDING_SQUASH_DURATION_SEC = 0.34f
    const val SIDE_IDLE_SLEEP_DELAY_SEC = 1.5f
    const val MAX_DRAG_ROT_RAD = 0.68f

    fun dragHeadTargetY(
        fingerY: Float,
        topInsetPx: Float,
        density: Float,
        dragMovedPx: Float = Float.POSITIVE_INFINITY,
    ): Float {
        val d = density.coerceAtLeast(1f)
        val minY = topInsetPx + 34f * d
        val blendStart = topInsetPx + 104f * d
        val topFactor = ((fingerY - minY) / (blendStart - minY)).coerceIn(0f, 1f)
        val smoothTop = topFactor * topFactor * (3f - 2f * topFactor)
        val ramp = if (dragMovedPx.isFinite()) (dragMovedPx / (DRAG_LIFT_RAMP_DP * d)).coerceIn(0f, 1f) else 1f
        val smoothRamp = ramp * ramp * (3f - 2f * ramp)
        val lifted = fingerY - DRAG_ABOVE_FINGER_DP * d * smoothTop * smoothRamp
        return lifted.coerceAtLeast(minY)
    }

    fun smoothPullEnergy(
        current: Float,
        target: Float,
        dt: Float,
    ): Float {
        val clampedDt = dt.coerceIn(0.001f, 0.05f)
        val tau = if (target > current) 0.24f else 0.40f
        val alpha = 1f - exp(-clampedDt / tau)
        return (current + (target - current) * alpha).coerceIn(0f, 1.5f)
    }

    fun smoothIntensity(
        current: Float,
        target: Float,
        dt: Float,
    ): Float {
        val clampedDt = dt.coerceIn(0.001f, 0.05f)
        val alpha = 1f - exp(-clampedDt / 0.28f)
        return (current + (target - current) * alpha).coerceIn(0f, 1f)
    }

    fun integrateWavePhase(
        currentPhase: Float,
        dt: Float,
        pullEnergy: Float,
    ): Float {
        val clampedDt = dt.coerceIn(0.001f, 0.05f)
        val speedMul = 0.78f + pullEnergy.coerceIn(0f, 1.5f) * 0.45f
        return currentPhase + clampedDt * speedMul
    }

    fun computeDragHeading(
        dx: Float,
        dy: Float,
        vx: Float,
        vy: Float,
        currentFacing: Float,
        density: Float,
    ): Pair<Float, Float> {
        val d = density.coerceAtLeast(1f)
        val vecX = dx * 0.35f + vx * 0.14f
        val vecY = dy * 0.35f + vy * 0.14f
        val absX = abs(vecX)
        val absY = abs(vecY)
        val nextFacing = if (absX > 18f * d && absX > absY * 0.42f) {
            if (vecX >= 0f) 1f else -1f
        } else {
            if (currentFacing >= 0f) 1f else -1f
        }
        val horizConf = ((absX - 4f * d) / (28f * d)).coerceIn(0f, 1f)
        val rawAngle = atan2(vecY.toDouble(), absX.coerceAtLeast(1f).toDouble()).toFloat() * nextFacing
        val targetRot = (rawAngle * horizConf).coerceIn(-MAX_DRAG_ROT_RAD, MAX_DRAG_ROT_RAD)
        return nextFacing to targetRot
    }

    fun approachAngle(
        currentRad: Float,
        targetRad: Float,
        dt: Float,
        tauSec: Float = 0.11f,
    ): Float {
        val clampedDt = dt.coerceIn(0.001f, 0.05f)
        val alpha = 1f - exp(-clampedDt / tauSec.coerceAtLeast(0.01f))
        return currentRad + (targetRad - currentRad) * alpha
    }

    fun computeGazeOffset(
        vx: Float,
        vy: Float,
        density: Float,
        maxShiftDp: Float = 2.8f,
    ): PointF2 {
        val d = density.coerceAtLeast(1f)
        val norm = 420f * d
        val gx = (vx / norm).coerceIn(-1f, 1f) * maxShiftDp * d
        val gy = (vy / norm).coerceIn(-1f, 1f) * (maxShiftDp * 0.65f) * d
        return PointF2(gx, gy)
    }

    fun landingSquashScale(elapsedSec: Float): Pair<Float, Float> {
        if (elapsedSec < 0f || elapsedSec >= LANDING_SQUASH_DURATION_SEC) return 1f to 1f
        val decay = exp(-elapsedSec * 9.5f)
        val wave = -sin(elapsedSec * 28f) * decay
        val depthScale = (1f + wave * 0.24f).coerceIn(0.78f, 1.24f)
        val spanScale = (1f - wave * 0.14f).coerceIn(0.86f, 1.16f)
        return depthScale to spanScale
    }

    fun headShakeOffsetX(
        elapsedSec: Float,
        density: Float,
    ): Float {
        if (elapsedSec < 0f || elapsedSec >= HEAD_SHAKE_DURATION_SEC) return 0f
        val d = density.coerceAtLeast(1f)
        val p = elapsedSec / HEAD_SHAKE_DURATION_SEC
        val env = 1f - p
        return sin(p * 4f * PI).toFloat() * 7f * d * env
    }

    fun voiceEnvelopeStep(
        current: Float,
        target: Float,
        dt: Float,
    ): Float {
        val rate = if (target > current) 18f else 7.5f
        val alpha = 1f - exp(-rate * dt.coerceIn(0.001f, 0.05f))
        return (current + (target - current) * alpha).coerceIn(0f, 1f)
    }

    fun approachValue(
        current: Float,
        target: Float,
        dt: Float,
        durationSec: Float = 0.22f,
    ): Float {
        val step = (dt.coerceIn(0.001f, 0.05f) / durationSec.coerceAtLeast(0.01f))
        val diff = target - current
        return if (abs(diff) <= step) target else current + if (diff > 0f) step else -step
    }

    fun dismissRetractScale(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return (1f - p * p * p).coerceIn(0f, 1f)
    }

    fun dragSpeedBeakOpen(
        speedPxPerSec: Float,
        density: Float,
    ): Float {
        val d = density.coerceAtLeast(1f)
        val excess = (speedPxPerSec / d - 420f).coerceAtLeast(0f)
        return (excess / 900f).coerceIn(0f, 0.55f)
    }
}
