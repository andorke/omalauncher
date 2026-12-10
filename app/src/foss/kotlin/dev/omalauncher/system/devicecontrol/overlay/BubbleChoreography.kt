package dev.omalauncher.system.devicecontrol.overlay

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class BubbleIdlePose(
    val outwardDp: Float,
    val scaleX: Float,
    val scaleY: Float,
    val meniscus: Float,
)

data class BubbleMeniscusChord(
    val edgeX: Float,
    val halfHeight: Float,
)

data class BubbleThrowPlan(
    val dockLeft: Boolean,
    val targetX: Float,
    val targetY: Float,
    val yFraction: Float,
    val immediateTuck: Boolean,
)

data class BubbleDockGuideState(
    val visible: Boolean = false,
    val dockLeft: Boolean = false,
    val centerY: Float = 0f,
    val proximity: Float = 0f,
    val impact: Float = 0f,
)

class BubbleSpring1D(
    var value: Float = 0f,
    var velocity: Float = 0f,
    var target: Float = 0f,
) {
    fun snap(next: Float) {
        value = next
        target = next
        velocity = 0f
    }

    fun step(
        dtSec: Float,
        dampingRatio: Float,
        stiffness: Float,
        positionEps: Float = 0.002f,
        velocityEps: Float = 0.01f,
    ): Boolean {
        val dt = dtSec.coerceIn(0.0005f, 0.04f)
        val subSteps = if (dt > 0.012f) 2 else 1
        val subDt = dt / subSteps
        val damping = 2f * dampingRatio * sqrt(stiffness)
        repeat(subSteps) {
            val displacement = value - target
            val accel = -stiffness * displacement - damping * velocity
            velocity += accel * subDt
            value += velocity * subDt
        }
        if (abs(value - target) <= positionEps && abs(velocity) <= velocityEps) {
            value = target
            velocity = 0f
            return true
        }
        return false
    }
}

class BubbleDragVelocity(
    private val maxIdleBeforeReleaseMs: Long = MAX_IDLE_BEFORE_RELEASE_MS,
) {
    private var lastX = 0f
    private var lastY = 0f
    private var lastTimeMs = 0L
    private var hasSample = false
    private var vxPxPerSec = 0f
    private var vyPxPerSec = 0f

    fun reset(
        x: Float,
        y: Float,
        timeMs: Long,
    ) {
        lastX = x
        lastY = y
        lastTimeMs = timeMs
        hasSample = true
        vxPxPerSec = 0f
        vyPxPerSec = 0f
    }

    fun addSample(
        x: Float,
        y: Float,
        timeMs: Long,
    ) {
        if (!hasSample) {
            reset(x, y, timeMs)
            return
        }
        val dtMs = timeMs - lastTimeMs
        if (dtMs <= 0L) return
        val dtSec = (dtMs / 1000f).coerceAtLeast(0.001f)
        val instVx = (x - lastX) / dtSec
        val instVy = (y - lastY) / dtSec
        if (dtMs > maxIdleBeforeReleaseMs) {
            vxPxPerSec = instVx
            vyPxPerSec = instVy
        } else {
            vxPxPerSec = vxPxPerSec * 0.35f + instVx * 0.65f
            vyPxPerSec = vyPxPerSec * 0.35f + instVy * 0.65f
        }
        lastX = x
        lastY = y
        lastTimeMs = timeMs
    }

    fun releaseVelocity(releaseTimeMs: Long): Pair<Float, Float> {
        if (!hasSample) return 0f to 0f
        if (releaseTimeMs - lastTimeMs > maxIdleBeforeReleaseMs) {
            return 0f to 0f
        }
        return vxPxPerSec to vyPxPerSec
    }

    companion object {
        const val MAX_IDLE_BEFORE_RELEASE_MS = 80L
    }
}

object BubbleChoreography {
    const val ORB_FRAME_DP = 64f
    const val ORB_RADIUS_DP = 25f
    const val ORB_DIAMETER_DP = 50f
    const val EDGE_MARGIN_DP = 8f
    const val IDLE_VISIBLE_STRIP_DP = 28f
    const val IDLE_DEPTH_DP = EDGE_MARGIN_DP + ORB_DIAMETER_DP - IDLE_VISIBLE_STRIP_DP
    const val IDLE_SINK_DP = 1f
    const val REMINDER_POKE_DP = 6f
    const val REMINDER_SWELL = 0.04f
    const val WAKE_FLASH = 0.8f
    const val WAKE_FLASH_PEAK_MS = 110f
    const val MENISCUS_GLOW_DP = 7f

    const val PICKUP_COMPRESSION = 0.045f
    const val PICKUP_SPRING_DAMPING = 0.80f
    const val PICKUP_SPRING_STIFFNESS = 700f

    const val DRAG_LEAN_MAX_DX_DP = 32f
    const val DRAG_LEAN_DEG_PER_DP = 0.18f
    const val DRAG_LEAN_DAMPING = 0.78f
    const val DRAG_LEAN_STIFFNESS = 420f

    const val EDGE_PROJECTION_SEC = 0.12f
    const val VERTICAL_GLIDE_SEC = 0.10f
    const val MAX_THROW_SPEED_X_DP = 2400f
    const val MAX_THROW_SPEED_Y_DP = 1800f
    const val DOCK_SPRING_DAMPING = 0.55f
    const val DOCK_SPRING_STIFFNESS = 540f

    const val IMPACT_SQUASH_X = 0.10f
    const val IMPACT_STRETCH_Y = 0.06f
    const val IMPACT_SHIFT_DP = 1.5f
    const val DOCK_GUIDE_REACH_DP = 112f

    const val DISMISS_ENTER_RADIUS_DP = 74f
    const val DISMISS_ESCAPE_RADIUS_DP = 112f
    const val DISMISS_PULL_DAMPING = 0.82f
    const val DISMISS_PULL_STIFFNESS = 650f
    const val DISMISS_COLLAPSE_MS = 220L

    const val MANUAL_TUCK_OVERSHOOT_DP = 20f
    const val MANUAL_TUCK_FLICK_SPEED_DP = 460f
    const val MANUAL_TUCK_EDGE_BAND_DP = 44f

    const val IDLE_AFTER_MS = 12_000L
    const val IDLE_WITHDRAW_MS = 1_300L
    const val IDLE_REMINDER_MS = 1_600L
    const val IDLE_WAKE_MS = 520L
    val IDLE_REMINDER_PAUSES_MS = longArrayOf(60_000L, 120_000L, 300_000L)

    val IDLE_REST = BubbleIdlePose(0f, 1f, 1f, 0f)
    val IDLE_HIDDEN = BubbleIdlePose(IDLE_DEPTH_DP, 1f, 1f, 0f)

    fun dragLeanDegrees(
        dxPx: Float,
        density: Float,
    ): Float {
        if (density <= 0f) return 0f
        val dxDp = (dxPx / density).coerceIn(-DRAG_LEAN_MAX_DX_DP, DRAG_LEAN_MAX_DX_DP)
        return dxDp * DRAG_LEAN_DEG_PER_DP
    }

    fun planThrow(
        currentX: Float,
        currentY: Float,
        vxPxPerSec: Float,
        vyPxPerSec: Float,
        bubbleW: Int,
        bubbleH: Int,
        screenW: Int,
        screenH: Int,
        density: Float,
        marginPx: Int,
        topInsetPx: Int,
        bottomInsetPx: Int,
    ): BubbleThrowPlan {
        val maxVx = MAX_THROW_SPEED_X_DP * density
        val maxVy = MAX_THROW_SPEED_Y_DP * density
        val clampedVx = vxPxPerSec.coerceIn(-maxVx, maxVx)
        val clampedVy = vyPxPerSec.coerceIn(-maxVy, maxVy)

        val projectedX = currentX + clampedVx * EDGE_PROJECTION_SEC
        val projectedY = currentY + clampedVy * VERTICAL_GLIDE_SEC
        val snap =
            BubbleSnap.compute(
                currentX = projectedX,
                currentY = projectedY,
                bubbleW = bubbleW,
                bubbleH = bubbleH,
                screenW = screenW,
                screenH = screenH,
                marginPx = marginPx,
                topInsetPx = topInsetPx,
                bottomInsetPx = bottomInsetPx,
            )

        val leftEdgeX = marginPx.toFloat()
        val rightEdgeX = (screenW - bubbleW - marginPx).coerceAtLeast(marginPx).toFloat()
        val pushPx = MANUAL_TUCK_OVERSHOOT_DP * density
        val bandPx = MANUAL_TUCK_EDGE_BAND_DP * density
        val flickSpeedPx = MANUAL_TUCK_FLICK_SPEED_DP * density

        val pushedLeft = snap.left && (currentX <= leftEdgeX - pushPx || (currentX <= leftEdgeX + bandPx && clampedVx <= -flickSpeedPx))
        val pushedRight = !snap.left && (currentX >= rightEdgeX + pushPx || (currentX >= rightEdgeX - bandPx && clampedVx >= flickSpeedPx))

        return BubbleThrowPlan(
            dockLeft = snap.left,
            targetX = snap.x,
            targetY = snap.y,
            yFraction = snap.yFraction,
            immediateTuck = pushedLeft || pushedRight,
        )
    }

    fun dockPressureFromOvershoot(
        currentX: Float,
        targetX: Float,
        dockLeft: Boolean,
        density: Float,
    ): Float {
        if (density <= 0f) return 0f
        val excessPx = if (dockLeft) (targetX - currentX) else (currentX - targetX)
        if (excessPx <= 0f) return 0f
        val excessDp = excessPx / density
        return (excessDp / 12f).coerceIn(0f, 1f)
    }

    fun edgeGuideProximity(
        orbCenterX: Float,
        screenW: Int,
        density: Float,
    ): Pair<Boolean, Float> {
        if (screenW <= 0 || density <= 0f) return false to 0f
        val reachPx = DOCK_GUIDE_REACH_DP * density
        val distLeft = orbCenterX.coerceAtLeast(0f)
        val distRight = (screenW - orbCenterX).coerceAtLeast(0f)
        return if (distLeft <= distRight) {
            true to (1f - distLeft / reachPx).coerceIn(0f, 1f)
        } else {
            false to (1f - distRight / reachPx).coerceIn(0f, 1f)
        }
    }

    fun idleWithdrawPose(elapsedMs: Float): BubbleIdlePose {
        if (elapsedMs >= IDLE_WITHDRAW_MS) return IDLE_HIDDEN
        val squash = withdrawSquash.at(elapsedMs)
        return BubbleIdlePose(
            outwardDp = withdrawOutward.at(elapsedMs),
            scaleX = squash,
            scaleY = 2f - squash,
            meniscus = withdrawMeniscus.at(elapsedMs),
        )
    }

    fun idleReminderPose(elapsedMs: Float): BubbleIdlePose {
        if (elapsedMs >= IDLE_REMINDER_MS) return IDLE_HIDDEN
        val rise = reminderRise.at(elapsedMs)
        val swell = 1f + REMINDER_SWELL * rise
        return BubbleIdlePose(
            outwardDp = IDLE_DEPTH_DP - REMINDER_POKE_DP * rise,
            scaleX = swell,
            scaleY = swell,
            meniscus = 0f,
        )
    }

    fun idleWakePose(
        from: BubbleIdlePose,
        elapsedMs: Float,
    ): BubbleIdlePose {
        if (elapsedMs >= IDLE_WAKE_MS) return IDLE_REST
        val back = wakeReturn.at(elapsedMs)
        return BubbleIdlePose(
            outwardDp = lerp(from.outwardDp, 0f, back),
            scaleX = lerp(from.scaleX, 1f, back),
            scaleY = lerp(from.scaleY, 1f, back),
            meniscus = wakeMeniscus(from, elapsedMs),
        )
    }

    fun meniscusChord(
        pose: BubbleIdlePose,
        dockLeft: Boolean,
        frameWidthPx: Float,
        sphereRadiusPx: Float,
        edgeMarginPx: Float,
        density: Float,
    ): BubbleMeniscusChord? {
        if (pose.meniscus <= 0.001f || pose.scaleX <= 0.05f || sphereRadiusPx <= 0f) return null
        val outwardPx = pose.outwardDp * density
        val reach = (edgeMarginPx + sphereRadiusPx - outwardPx) / pose.scaleX
        if (abs(reach) >= sphereRadiusPx) return null
        val center = frameWidthPx * 0.5f
        val dir = if (dockLeft) -1f else 1f
        val halfHeight = sqrt((sphereRadiusPx * sphereRadiusPx - reach * reach).coerceAtLeast(0f))
        return BubbleMeniscusChord(
            edgeX = center + dir * reach,
            halfHeight = halfHeight,
        )
    }

    fun dockedOrbLeftForMargin(
        dockLeft: Boolean,
        screenW: Int,
        frameW: Int,
        edgeMarginPx: Int,
        sphereRadiusPx: Float,
    ): Float {
        val framePaddingX = (frameW * 0.5f - sphereRadiusPx).coerceAtLeast(0f)
        return if (dockLeft) {
            edgeMarginPx - framePaddingX
        } else {
            screenW - edgeMarginPx - frameW + framePaddingX
        }
    }

    private fun wakeMeniscus(
        from: BubbleIdlePose,
        elapsedMs: Float,
    ): Float {
        val crossesEdge = from.outwardDp > EDGE_MARGIN_DP
        val peak = if (crossesEdge) max(from.meniscus, WAKE_FLASH) else from.meniscus
        return KeyTrack(
            KeyFrame(0f, from.meniscus),
            KeyFrame(WAKE_FLASH_PEAK_MS, peak, BezierCurve(0.05f, 0.7f, 0.1f, 1f)),
            KeyFrame(IDLE_WAKE_MS.toFloat(), 0f, EaseInOutSineCurve),
        ).at(elapsedMs)
    }

    private fun lerp(
        a: Float,
        b: Float,
        t: Float,
    ): Float = a + (b - a) * t

    private fun interface SegmentCurve {
        fun at(
            fraction: Float,
            spanMs: Float,
        ): Float
    }

    private val LinearCurve = SegmentCurve { f, _ -> f }

    private val EaseInOutSineCurve = SegmentCurve { f, _ -> -(cos(Math.PI * f.coerceIn(0f, 1f)).toFloat() - 1f) * 0.5f }

    private class BezierCurve(
        private val x1: Float,
        private val y1: Float,
        private val x2: Float,
        private val y2: Float,
    ) : SegmentCurve {
        override fun at(
            fraction: Float,
            spanMs: Float,
        ): Float {
            val targetX = fraction.coerceIn(0f, 1f)
            if (targetX <= 0f) return 0f
            if (targetX >= 1f) return 1f
            var lo = 0f
            var hi = 1f
            var t = targetX
            repeat(12) {
                t = (lo + hi) * 0.5f
                val x = cubic(t, x1, x2)
                if (x < targetX) lo = t else hi = t
            }
            return cubic(t, y1, y2)
        }

        private fun cubic(
            t: Float,
            p1: Float,
            p2: Float,
        ): Float {
            val u = 1f - t
            return 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t
        }
    }

    private class SpringSettleCurve(
        private val dampingRatio: Float,
        private val stiffness: Float,
    ) : SegmentCurve {
        override fun at(
            fraction: Float,
            spanMs: Float,
        ): Float {
            val f = fraction.coerceIn(0f, 1f)
            if (f <= 0f) return 0f
            if (f >= 1f) return 1f
            val endTravel = travelled(spanMs)
            return travelled(f * spanMs) + f * (1f - endTravel)
        }

        private fun travelled(ms: Float): Float {
            val t = (ms / 1000f).coerceAtLeast(0f)
            val wn = sqrt(stiffness.toDouble())
            val zeta = dampingRatio.toDouble()
            val y =
                if (zeta < 1.0) {
                    val wd = wn * sqrt(1.0 - zeta * zeta)
                    val env = exp(-zeta * wn * t)
                    1.0 - env * (cos(wd * t) + (zeta * wn / wd) * sin(wd * t))
                } else {
                    val env = exp(-wn * t)
                    1.0 - env * (1.0 + wn * t)
                }
            return y.toFloat()
        }
    }

    private class KeyFrame(
        val atMs: Float,
        val value: Float,
        val curve: SegmentCurve = LinearCurve,
    )

    private class KeyTrack(
        private vararg val keys: KeyFrame,
    ) {
        fun at(ms: Float): Float {
            if (ms <= keys.first().atMs) return keys.first().value
            if (ms >= keys.last().atMs) return keys.last().value
            var endIdx = 1
            while (endIdx < keys.size && ms > keys[endIdx].atMs) {
                endIdx++
            }
            val from = keys[endIdx - 1]
            val to = keys[endIdx]
            val span = (to.atMs - from.atMs).coerceAtLeast(0.001f)
            val frac = ((ms - from.atMs) / span).coerceIn(0f, 1f)
            return lerp(from.value, to.value, to.curve.at(frac, span))
        }
    }

    private val slideCurve = BezierCurve(0.45f, 0f, 0.25f, 1f)
    private val standardCurve = BezierCurve(0.2f, 0f, 0f, 1f)

    private val withdrawOutward =
        KeyTrack(
            KeyFrame(0f, 0f),
            KeyFrame(620f, IDLE_DEPTH_DP + IDLE_SINK_DP, slideCurve),
            KeyFrame(900f, IDLE_DEPTH_DP, SpringSettleCurve(dampingRatio = 0.5f, stiffness = 500f)),
        )

    private val withdrawSquash =
        KeyTrack(
            KeyFrame(0f, 1f),
            KeyFrame(300f, 0.97f, EaseInOutSineCurve),
            KeyFrame(620f, 0.87f, standardCurve),
            KeyFrame(IDLE_WITHDRAW_MS.toFloat(), 1f, SpringSettleCurve(dampingRatio = 0.26f, stiffness = 420f)),
        )

    private val withdrawMeniscus =
        KeyTrack(
            KeyFrame(0f, 0f),
            KeyFrame(360f, 0f),
            KeyFrame(620f, 0.95f, EaseInOutSineCurve),
            KeyFrame(900f, 0.35f, EaseInOutSineCurve),
            KeyFrame(IDLE_WITHDRAW_MS.toFloat(), 0f, EaseInOutSineCurve),
        )

    private val reminderRise =
        KeyTrack(
            KeyFrame(0f, 0f),
            KeyFrame(600f, 1f, EaseInOutSineCurve),
            KeyFrame(1000f, 1f),
            KeyFrame(IDLE_REMINDER_MS.toFloat(), 0f, EaseInOutSineCurve),
        )

    private val wakeReturn =
        KeyTrack(
            KeyFrame(0f, 0f),
            KeyFrame(IDLE_WAKE_MS.toFloat(), 1f, SpringSettleCurve(dampingRatio = DOCK_SPRING_DAMPING, stiffness = DOCK_SPRING_STIFFNESS)),
        )
}
