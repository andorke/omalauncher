package dev.omalauncher.overlay

import kotlin.math.abs

enum class OverlayDragPhase {
    Idle,
    Tracking,
    Dragging,
    Rejected,
}

sealed interface OverlayDragAction {
    data object None : OverlayDragAction

    data class Started(val progress: Float) : OverlayDragAction

    data class Moved(val progress: Float) : OverlayDragAction

    data object Ended : OverlayDragAction
}

data class OverlayWorkspaceTransform(
    val translationX: Float,
    val alpha: Float,
    val scrimAlpha: Float,
)

fun decelerate3(t: Float): Float {
    val clamped = t.coerceIn(0f, 1f)
    val inv = 1f - clamped
    val inv3 = inv * inv * inv
    return 1f - inv3 * inv3
}

fun overlayWorkspaceTransform(
    progress: Float,
    widthPx: Float,
    rtl: Boolean = false,
): OverlayWorkspaceTransform {
    val clamped = progress.coerceIn(0f, 1f)
    val alpha = 1f - decelerate3(clamped)
    val shift = widthPx.coerceAtLeast(0f) * clamped
    return OverlayWorkspaceTransform(
        translationX = if (rtl) -shift else shift,
        alpha = alpha,
        scrimAlpha = clamped * 0.25f,
    )
}

class OverlayDragTracker(
    private val touchSlop: Float,
    private val horizontalBias: Float = 1.2f,
) {
    var phase: OverlayDragPhase = OverlayDragPhase.Idle
        private set

    private var downX = 0f
    private var downY = 0f
    private var dragOriginX = 0f

    fun down(
        x: Float,
        y: Float,
    ) {
        downX = x
        downY = y
        dragOriginX = x
        phase = OverlayDragPhase.Tracking
    }

    fun move(
        x: Float,
        y: Float,
        viewportWidthPx: Float,
        rtl: Boolean = false,
    ): OverlayDragAction {
        if (phase == OverlayDragPhase.Idle || phase == OverlayDragPhase.Rejected) {
            return OverlayDragAction.None
        }
        val dx = x - downX
        val dy = y - downY
        val absDx = abs(dx)
        val absDy = abs(dy)
        val towardsOverlay = if (rtl) -dx else dx
        if (phase == OverlayDragPhase.Tracking) {
            if (absDy > touchSlop && absDy >= absDx) {
                phase = OverlayDragPhase.Rejected
                return OverlayDragAction.None
            }
            if (absDx > touchSlop) {
                if (towardsOverlay > touchSlop && towardsOverlay > absDy * horizontalBias) {
                    dragOriginX = if (rtl) downX - touchSlop else downX + touchSlop
                    phase = OverlayDragPhase.Dragging
                    return OverlayDragAction.Started(progressFor(x, viewportWidthPx, rtl))
                }
                phase = OverlayDragPhase.Rejected
                return OverlayDragAction.None
            }
            return OverlayDragAction.None
        }
        return OverlayDragAction.Moved(progressFor(x, viewportWidthPx, rtl))
    }

    fun up(): OverlayDragAction = finish()

    fun cancel(): OverlayDragAction = finish()

    private fun finish(): OverlayDragAction {
        val wasDragging = phase == OverlayDragPhase.Dragging
        phase = OverlayDragPhase.Idle
        return if (wasDragging) OverlayDragAction.Ended else OverlayDragAction.None
    }

    private fun progressFor(
        x: Float,
        viewportWidthPx: Float,
        rtl: Boolean,
    ): Float {
        if (viewportWidthPx <= 0f) return 0f
        val dragPx = (if (rtl) dragOriginX - x else x - dragOriginX).coerceAtLeast(0f)
        return (dragPx / viewportWidthPx).coerceIn(0f, 1f)
    }
}
