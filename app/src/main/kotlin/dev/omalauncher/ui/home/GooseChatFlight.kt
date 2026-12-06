package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.min
import kotlin.math.ceil
import kotlin.math.sin

internal const val GOOSE_KICK_APPROACH_START_MS = 1080f
internal const val GOOSE_CHAT_KICK_CONTACT_MS = 1500f
internal const val GOOSE_KICK_READ_START_MS = GOOSE_CHAT_KICK_CONTACT_MS + 180f
internal const val GOOSE_KICK_READ_END_MS = GOOSE_KICK_READ_START_MS + 1100f
internal const val GOOSE_KICK_RETRACT_END_MS = GOOSE_KICK_READ_END_MS + 260f
internal const val GOOSE_CHAT_RETURN_START_MS = GOOSE_KICK_RETRACT_END_MS + 80f
internal const val GOOSE_CHAT_RETURN_MS = 2600f
internal const val GOOSE_CHAT_LIFT_MS = GOOSE_CHAT_RETURN_START_MS + GOOSE_CHAT_RETURN_MS
internal const val GOOSE_CHAT_FOLD_MS = 1490f
internal const val GOOSE_CHAT_LIFT_FLAT_MS = 486f
internal const val GOOSE_CHAT_REDIRECT_MS = 690f
internal const val GOOSE_CHAT_REBASE_MS = 365f

internal fun gooseKickReferenceMs(ms: Float): Float = when {
    ms <= GOOSE_KICK_APPROACH_START_MS -> ms
    ms < GOOSE_CHAT_KICK_CONTACT_MS -> 1080f + (ms - 1080f) / 420f * 112.8f
    ms <= GOOSE_KICK_READ_END_MS -> 1192.8f
    ms < GOOSE_KICK_RETRACT_END_MS -> 1340f + (ms - GOOSE_KICK_READ_END_MS) / 260f * 130f
    ms < GOOSE_CHAT_RETURN_START_MS -> 1470f + ms - GOOSE_KICK_RETRACT_END_MS
    else -> 1550f + ms - GOOSE_CHAT_RETURN_START_MS
}

internal fun gooseTattooReadWaitMs(ms: Float, retargetedAt: Float = Float.NEGATIVE_INFINITY): Long =
    if (ms >= GOOSE_KICK_READ_START_MS && ms < GOOSE_KICK_READ_END_MS && ms - retargetedAt >= GOOSE_CHAT_REBASE_MS) {
        ceil(GOOSE_KICK_READ_END_MS - ms).toLong()
    } else 0L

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
internal data class GooseChatLayer(val offset: Offset, val scale: Float)

internal fun gooseChatViewport(square: Rect, deck: Size): GooseChatViewport? {
    if (square.width <= 1f || deck.width <= 1f || deck.height <= 1f) return null
    val target = Offset(deck.width / 2f, deck.height * .53f) - square.center
    if (target.y <= square.height * .55f) return null
    if (deck.width < square.width * 2.6f || deck.height < square.height * 2.5f) return null
    val scale = min(deck.width * .50f, deck.height * .49f) / square.width
    return GooseChatViewport(target, deck.width, scale.coerceIn(1f, 2.85f), square.center, square.width, deck.height)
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

    val base = if (to3d && elapsed >= GOOSE_CHAT_RETURN_START_MS) {
        gooseReturnPortalPose(elapsed, viewport)?.layer ?: GooseChatLayer(Offset.Zero, 1f)
    } else gooseChatOutLayer(viewport, elapsed, to3d)
    if (from == null) return base
    val keep = 1f - gooseEase(elapsed - startedAt, 0f, 365f)
    return GooseChatLayer(base.offset + (from.offset - base.offset) * keep, base.scale + (from.scale - base.scale) * keep)
}

internal fun gooseChatOutLayer(viewport: GooseChatViewport, elapsed: Float, to3d: Boolean): GooseChatLayer {
    val reference = if (to3d) gooseKickReferenceMs(elapsed) else elapsed
    val brake = ((reference - 1340f) / 210f).coerceIn(0f, 1f)
    val sample = if (to3d && reference > 1340f) 1340f + 210f * (brake + brake * brake - brake * brake * brake) else reference
    val p = if (to3d) gooseChatPhase(sample) else (elapsed / GOOSE_CHAT_FOLD_MS).coerceIn(0f, 1f)
    val arrive = if (to3d) .555f else .49f
    val launch = .05f
    val land = .985f
    val sign = if (to3d) 1f else -1f
    val target = viewport.target
    val first = Offset(sign * -.105f * viewport.width, target.y * .215f)
    val bank = Offset(sign * -.31f * viewport.width, target.y * .65f)
    val home = Offset(sign * .283f * viewport.width, target.y * .325f)
    val centerSpeed = .55f
    var offset = if (p < arrive) {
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
    var scale = 1f + (viewport.scale - 1f) * travel
    if (to3d) {
        val hold = gooseEase(reference, 780f, 1000f) * (1f - gooseEase(reference, 1340f, 1530f))
        offset += (viewport.target - offset) * hold
        scale += (viewport.scale - scale) * hold
    }
    return GooseChatLayer(offset, scale)
}

internal fun gooseArc(a: Offset, b: Offset, c: Offset, d: Offset, p: Float): Offset {
    val k = 1f - p
    return a * (k * k * k) + b * (3f * k * k * p) + c * (3f * k * p * p) + d * (p * p * p)
}
