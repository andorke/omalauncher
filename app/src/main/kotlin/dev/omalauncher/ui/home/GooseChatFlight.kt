package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.min

internal enum class GooseModeRoute { Morph, Snap, RewindSnap }

internal fun GooseState.awakeForTransition() = if (this == GooseState.Off) GooseState.Ready else this

internal fun gooseModeRoute(from3d: Boolean, to3d: Boolean, snapping: Boolean, morphing: Boolean, animate: Boolean): GooseModeRoute {
    if (snapping) return if (to3d) GooseModeRoute.RewindSnap else GooseModeRoute.Snap
    return if (from3d && !to3d && animate && !morphing) GooseModeRoute.Snap else GooseModeRoute.Morph
}

internal data class GooseChatViewport(
    val target: Offset,
    val width: Float,
    val scale: Float,
    val origin: Offset = Offset.Zero,
    val tileSize: Float = 1f,
    val height: Float = 0f,
)

internal fun gooseChatViewport(square: Rect, deck: Size): GooseChatViewport? {
    if (square.width <= 1f || deck.width <= 1f || deck.height <= 1f) return null
    val target = Offset(deck.width / 2f, deck.height * .53f) - square.center
    if (target.y <= square.height * .55f) return null
    if (deck.width < square.width * 2.6f || deck.height < square.height * 2.5f) return null
    val scale = min(deck.width * .50f, deck.height * .49f) / square.width
    return GooseChatViewport(target, deck.width, scale.coerceIn(1f, 2.85f), square.center, square.width, deck.height)
}
