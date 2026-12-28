package dev.omalauncher.digitalassistant.physics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

object GooseMotionController {
    const val DRAG_ABOVE_FINGER_DP = 86f
    const val DRAG_LIFT_RAMP_DP = 32f
    const val DISMISS_DURATION_MS = 270
    const val HEAD_SHAKE_DURATION_SEC = 0.28f
    const val LANDING_SQUASH_DURATION_SEC = 0.34f
    const val SIDE_IDLE_SLEEP_DELAY_SEC = 1.5f
    const val MAX_DRAG_ROT_RAD = 0.68f

    internal fun travelSeconds(lastNanos: Long, now: Long): Float =
        if (lastNanos == 0L) 1f / 60f else ((now - lastNanos) * 1e-9f).coerceIn(.001f, 1f / 15f)

    fun dragHeadTarget(
        fingerX: Float,
        fingerY: Float,
        snapshot: DragSnapshot,
        dragMovedPx: Float = Float.POSITIVE_INFINITY,
        preferRight: Boolean = fingerX < snapshot.width / 2f,
        arcAtTop: Boolean = false,
    ): PointF2 {
        val d = snapshot.density.coerceAtLeast(1f)
        val ramp = (dragMovedPx / (DRAG_LIFT_RAMP_DP * d)).coerceIn(0f, 1f)
        val lift = DRAG_ABOVE_FINGER_DP * d * ramp * ramp * (3f - 2f * ramp)
        val minY = snapshot.topInsetPx + 38f * d
        val y = (fingerY - lift).coerceAtLeast(minY)
        val edge = minOf(36f * d, snapshot.width / 2f)
        val maxX = snapshot.width - edge
        val up = (fingerY - minY).coerceIn(0f, lift)
        val sideways = sqrt((lift * lift - up * up).coerceAtLeast(0f))
        if (arcAtTop && sideways > 0f) {
            val position = ((fingerX - edge) / (maxX - edge).coerceAtLeast(1f)).coerceIn(0f, 1f)
            val x = fingerX + (1f - 2f * position) * sideways
            val across = 4f * position * (1f - position)
            val arc = (lift - abs(y - fingerY)).coerceAtLeast(0f)
            return PointF2(x.coerceIn(edge, maxX), y + across * arc)
        }
        val right = when {
            fingerX + sideways > maxX -> false
            fingerX - sideways < edge -> true
            else -> preferRight
        }
        val x = fingerX + if (right) sideways else -sideways
        return PointF2(x.coerceIn(edge, maxX), y)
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
        neckDx: Float = 0f,
        neckDy: Float = 0f,
    ): Pair<Float, Float> {
        val d = density.coerceAtLeast(1f)
        val vecX = dx * 0.35f + vx * 0.14f
        val vecY = dy * 0.35f + vy * 0.14f
        val absX = abs(vecX)
        val absY = abs(vecY)
        val nextFacing = when {
            abs(neckDx) > maxOf(8f * d, abs(neckDy) * 0.45f) -> if (neckDx > 0f) -1f else 1f
            absX > 18f * d && absX > absY * 0.42f -> if (vecX >= 0f) 1f else -1f
            else -> currentFacing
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

    internal class BottomMorph {
        private var phase = 0f
        val progress get() = phase * phase * (3f - 2f * phase)

        fun settle(bottom: Boolean) {
            phase = if (bottom) 1f else 0f
        }

        fun step(landing: Boolean, seconds: Float) {
            val duration = if (landing) .34f else -.21f
            phase = (phase + seconds / duration).coerceIn(0f, 1f)
        }
    }

    fun sideArrival(elapsed: Float, distanceDp: Float): Float {
        val time = (elapsed / .18f).coerceIn(0f, 1f)
        val position = (1f - distanceDp / 80f).coerceIn(0f, 1f)
        val t = minOf(time, position)
        return t * t * (3f - 2f * t)
    }

    fun landingSquashScale(elapsedSec: Float): Pair<Float, Float> {
        if (elapsedSec < 0f || elapsedSec >= LANDING_SQUASH_DURATION_SEC) return 1f to 1f
        val t = elapsedSec / LANDING_SQUASH_DURATION_SEC
        val pulse = 16f * t * t * (1f - t) * (1f - t)
        return (1f - .035f * pulse) to (1f + .022f * pulse)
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

    fun dismissOpacity(progress: Float): Float {
        val p = ((progress - .8f) * 5f).coerceIn(0f, 1f)
        return 1f - p * p * (3f - 2f * p)
    }

    internal fun dismissTravel(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return p * p * (2.5f - 1.5f * p)
    }

    internal data class Retraction(val root: PerimeterSample, val x: Float, val y: Float, val pitch: Float)

    internal fun retract(root: PerimeterSample, x: Float, y: Float, cell: Float, progress: Float): Retraction {
        val travel = dismissTravel(progress)
        if (travel == 0f) return Retraction(root, x, y, 0f)
        val pulse = 4f * travel * (1f - travel)
        val bend = 2.6f * cell * pulse
        val depth = 14f * cell * travel
        val base = root.copy(x = root.x - root.nx * depth, y = root.y - root.ny * depth)
        val across = travel + .25f * pulse
        val along = (x - root.x) * root.nx + (y - root.y) * root.ny
        val offset = ((x - root.x) * root.tx + (y - root.y) * root.ty) * (1f - across) + bend
        return Retraction(
            base,
            base.x + root.nx * along * (1f - travel) + root.tx * offset,
            base.y + root.ny * along * (1f - travel) + root.ty * offset,
            .24f * pulse,
        )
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
