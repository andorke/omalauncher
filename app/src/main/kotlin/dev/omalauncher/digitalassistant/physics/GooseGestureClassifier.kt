package dev.omalauncher.digitalassistant.physics

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

data class DragSnapshot(
    val pointerId: Long,
    val originWall: PerimeterWall,
    val startX: Float,
    val startY: Float,
    val startTimeMs: Long,
    val width: Float,
    val height: Float,
    val density: Float,
    val pullSnapY: Float = height - 145f * density,
    val bottomDockY: Float = height * 0.75f,
    val sideEdgeZoneX: Float = width * 0.24f,
    val topInsetPx: Float = 0f,
)

sealed interface GestureOutcome {
    data object TapToggle : GestureOutcome
    data object OpenBottomDialog : GestureOutcome
    data class SnapToSide(val edge: PerimeterWall, val targetY: Float) : GestureOutcome
    data object SnapToBottom : GestureOutcome
    data class StayOnSide(val edge: PerimeterWall, val targetY: Float) : GestureOutcome
    data object Dismiss : GestureOutcome
}

object GooseGestureClassifier {
    internal fun pullingThroughBottom(snapshot: DragSnapshot, x: Float, y: Float): Boolean =
        snapshot.originWall == PerimeterWall.Bottom && y - snapshot.startY > abs(x - snapshot.startX)

    fun outwardDismissProgress(
        snapshot: DragSnapshot,
        x: Float,
        y: Float,
    ): Float {
        val d = snapshot.density.coerceAtLeast(1f)
        val dx = x - snapshot.startX
        val dy = y - snapshot.startY
        val w = snapshot.width
        return when (snapshot.originWall) {
            PerimeterWall.Bottom -> {
                if (dy <= 18f * d) 0f else ((dy - 18f * d) / (44f * d)).coerceIn(0f, 1f)
            }
            PerimeterWall.Right -> {
                val pushDx = (dx - 14f * d) / (30f * d)
                val edgeHug = if (dx > 4f * d) (16f * d - (w - x)) / (16f * d) else 0f
                max(pushDx, edgeHug).coerceIn(0f, 1f)
            }
            PerimeterWall.Left -> {
                val pushDx = (-dx - 14f * d) / (30f * d)
                val edgeHug = if (dx < -4f * d) (16f * d - x) / (16f * d) else 0f
                max(pushDx, edgeHug).coerceIn(0f, 1f)
            }
            PerimeterWall.Top -> 0f
        }
    }

    fun classifyRelease(
        snapshot: DragSnapshot,
        endX: Float,
        endY: Float,
        endTimeMs: Long,
        kbOpen: Boolean,
        kbTopY: Float,
        lastSideEdge: PerimeterWall,
    ): GestureOutcome {
        val d = snapshot.density.coerceAtLeast(1f)
        val dtSec = ((endTimeMs - snapshot.startTimeMs).coerceAtLeast(35L)) / 1000f
        val dx = endX - snapshot.startX
        val dy = endY - snapshot.startY
        val vx = dx / dtSec
        val vy = dy / dtSec
        val dragDist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val w = snapshot.width
        val h = snapshot.height
        val minDockY = (snapshot.topInsetPx + 104f * d).coerceAtLeast(104f * d)
        val maxDockY = if (kbOpen) (kbTopY - 44f * d).coerceAtLeast(minDockY) else (h - 125f * d).coerceAtLeast(minDockY)

        if (snapshot.originWall == PerimeterWall.Bottom) {
            if (dy >= 42f * d || (dy >= 24f * d && vy >= 200f * d)) {
                return GestureOutcome.Dismiss
            }
            val strongPull = endY <= snapshot.pullSnapY || dy <= -110f * d
            val fastFlickUp = dy <= -52f * d && vy <= -320f * d
            val sideFlick = abs(dx) >= 36f * d && abs(vx) >= 180f * d
            val nearSide = dragDist > 18f * d && (endX <= snapshot.sideEdgeZoneX || endX >= w - snapshot.sideEdgeZoneX)

            if (strongPull || fastFlickUp || sideFlick || nearSide) {
                val centered = abs(endX - w * 0.5f) < 12f * d
                val fallbackSide = if (lastSideEdge == PerimeterWall.Left) PerimeterWall.Left else PerimeterWall.Right
                val targetSide = when {
                    sideFlick -> if (dx > 0f) PerimeterWall.Right else PerimeterWall.Left
                    centered -> fallbackSide
                    else -> if (endX < w * 0.5f) PerimeterWall.Left else PerimeterWall.Right
                }
                val rawY = if (strongPull) endY else h * 0.44f
                return GestureOutcome.SnapToSide(
                    edge = targetSide,
                    targetY = rawY.coerceIn(minDockY, maxDockY),
                )
            }
            if (dy < -38f * d) return GestureOutcome.OpenBottomDialog
            if (abs(dx) < 12f * d && abs(dy) < 12f * d) return GestureOutcome.TapToggle
            return GestureOutcome.SnapToBottom
        }

        val pushedOffRight = snapshot.originWall == PerimeterWall.Right &&
            dragDist > 14f * d &&
            (dx >= 22f * d || (dx >= 12f * d && vx >= 180f * d) || (endX >= w - 14f * d && dx > 6f * d))
        val pushedOffLeft = snapshot.originWall == PerimeterWall.Left &&
            dragDist > 14f * d &&
            (dx <= -22f * d || (dx <= -12f * d && vx <= -180f * d) || (endX <= 14f * d && dx < -6f * d))
        if (pushedOffRight || pushedOffLeft) {
            return GestureOutcome.Dismiss
        }

        val inBottomDockZone = !kbOpen &&
            endY > snapshot.bottomDockY &&
            endX > w * 0.10f &&
            endX < w * 0.90f
        val fastSwipeDown = !kbOpen &&
            vy > 260f * d &&
            abs(vx) < 240f * d &&
            dy > 55f * d
        if (inBottomDockZone || fastSwipeDown) {
            return GestureOutcome.SnapToBottom
        }

        val targetSide = if (endX < w * 0.5f) PerimeterWall.Left else PerimeterWall.Right
        return GestureOutcome.StayOnSide(
            edge = targetSide,
            targetY = endY.coerceIn(minDockY, maxDockY),
        )
    }
}
