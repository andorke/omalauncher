package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.min
import kotlin.math.sin

internal const val GOOSE_CHAT_LIFT_MS = 2125f
internal const val GOOSE_CHAT_FOLD_MS = 1490f
internal const val GOOSE_CHAT_LIFT_FLAT_MS = 486f
internal const val GOOSE_CHAT_KICK_CONTACT_MS = 1192.8f
internal const val GOOSE_CHAT_REDIRECT_MS = 690f

internal enum class GooseModeRoute { Morph, Snap, RewindSnap }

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
)
internal data class GooseChatLayer(val offset: Offset, val scale: Float)

internal fun gooseChatViewport(square: Rect, deck: Size): GooseChatViewport? {
    if (square.width <= 1f || deck.width <= 1f || deck.height <= 1f) return null
    val target = Offset(deck.width / 2f, deck.height * .53f) - square.center
    if (target.y <= square.height * .55f) return null
    val scale = min(deck.width * .55f, deck.height * .49f) / square.width
    return GooseChatViewport(target, deck.width, scale.coerceIn(1f, 2.85f), square.center, square.width)
}

internal fun gooseFlightDim(elapsed: Float, duration: Float, fromAlpha: Float = 0f): Float {
    if (duration <= 0f || elapsed >= duration) return 0f
    val enter = gooseEase(elapsed, 0f, min(180f, duration * .3f))
    val leave = 1f - gooseEase(elapsed, duration * .78f, duration)
    return (fromAlpha + (.54f - fromAlpha) * enter).coerceIn(0f, .54f) * leave
}

internal fun gooseRebaseLayer(layer: GooseChatLayer, before: GooseChatViewport, after: GooseChatViewport) =
    GooseChatLayer(layer.offset + before.origin - after.origin, layer.scale * before.tileSize / after.tileSize)

internal fun gooseChatPhase(ms: Float): Float {
    val entry = (ms / 817.8f).coerceIn(0f, 1f)
    val exit = ((ms - 1567.8f) / 557.2f).coerceIn(0f, 1f)
    val clock = ms + 90f * entry * (2f - entry) + 65f * exit * exit
    return ((clock - 240f * gooseEase(clock, 907.8f, 1657.8f)) / 2040f).coerceIn(0f, 1f)
}

internal fun gooseChatFoldVolume(ms: Float, duration: Float): Float =
    1f - gooseEase(ms, duration * .31f, duration * .665f)

internal fun gooseChatLayer(
    viewport: GooseChatViewport,
    elapsed: Float,
    to3d: Boolean,
    from: GooseChatLayer? = null,
    startedAt: Float = 0f,
): GooseChatLayer {
    if (!to3d && from != null) {
        if (elapsed <= 0f) return from
        if (elapsed >= GOOSE_CHAT_REDIRECT_MS) return GooseChatLayer(Offset.Zero, 1f)
        val t = gooseEase(elapsed, 0f, GOOSE_CHAT_REDIRECT_MS)
        val sweep = sin(t * kotlin.math.PI.toFloat()) * from.offset.y.coerceAtLeast(0f) * .10f
        return GooseChatLayer(from.offset * (1f - t) + Offset(sweep, 0f), 1f + (from.scale - 1f) * (1f - t))
    }

    val p = if (to3d) gooseChatPhase(elapsed) else (elapsed / GOOSE_CHAT_FOLD_MS).coerceIn(0f, 1f)
    val arrive = if (to3d) .555f else .49f
    val launch = .05f
    val land = .985f
    val sign = if (to3d) 1f else -1f
    val target = viewport.target
    val first = Offset(sign * -.105f * viewport.width, target.y * .215f)
    val bank = Offset(sign * -.31f * viewport.width, target.y * .65f)
    val home = Offset(sign * .283f * viewport.width, target.y * .325f)
    val centerSpeed = .55f
    val offset = if (p < arrive) {
        val t = ((p - launch) / (arrive - launch)).coerceIn(0f, 1f)
        val u = gooseEase(t, 0f, 1f) - centerSpeed * t * t * (1f - t)
        gooseArc(Offset.Zero, first, bank, target, u)
    } else {
        val t = ((p - arrive) / (land - arrive)).coerceIn(0f, 1f)
        val u = gooseEase(t, 0f, 1f) + centerSpeed * t * (1f - t) * (1f - t)
        val follow = target + (target - bank) * ((land - arrive) / (arrive - launch))
        gooseArc(target, follow, home, Offset.Zero, u)
    }
    val travel = gooseEase(p, launch, .455f) * (1f - gooseEase(p, .566f, .975f))
    val scale = 1f + (viewport.scale - 1f) * travel
    if (from == null) return GooseChatLayer(offset, scale)
    val keep = 1f - gooseEase(elapsed - startedAt, 0f, 365f)
    return GooseChatLayer(offset + (from.offset - offset) * keep, scale + (from.scale - scale) * keep)
}

private fun gooseArc(a: Offset, b: Offset, c: Offset, d: Offset, p: Float): Offset {
    val k = 1f - p
    return a * (k * k * k) + b * (3f * k * k * p) + c * (3f * k * p * p) + d * (p * p * p)
}
