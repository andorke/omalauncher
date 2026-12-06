package dev.omalauncher.ui.home

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.min

internal const val GOOSE_SNAP_PORTAL_LEAD_SEC = .75f
internal const val GOOSE_SNAP_SCENE_CONTACT_SEC = GOOSE_SNAP_PORTAL_LEAD_SEC + THANOS_SNAP_MOMENT_SEC
internal const val GOOSE_SNAP_SCENE_DURATION_SEC = GOOSE_SNAP_PORTAL_LEAD_SEC + THANOS_SNAP_DURATION_SEC
internal const val GOOSE_SNAP_PORTAL_TRANSFER_SEC = .55f
internal const val GOOSE_SNAP_PORTAL_CLOSE_SEC = GOOSE_SNAP_SCENE_CONTACT_SEC + .119f

internal data class GooseSnapPortalPose(
    val goose: Offset,
    val door: Offset,
    val sourceOpen: Float,
    val destinationOpen: Float,
    val visibility: Float,
    val illumination: Float,
    val growth: Float,
    val scale: Float,
    val yaw: Float,
    val roll: Float,
)

internal fun gooseSnapTime(elapsedSec: Float): Float = (elapsedSec - GOOSE_SNAP_PORTAL_LEAD_SEC).coerceAtLeast(0f)

internal fun goosePortalSourceOpen(elapsed: Float): Float =
    gooseEase(elapsed, .022f, .210f) * (1f - gooseEase(elapsed, .481f, .705f))

internal fun goosePortalDestinationOpen(elapsed: Float): Float =
    gooseEase(elapsed, .42f, .711f) *
        (1f - gooseEase(elapsed, GOOSE_SNAP_SCENE_CONTACT_SEC - .268f, GOOSE_SNAP_PORTAL_CLOSE_SEC))

internal fun gooseSnapBackdrop(elapsed: Float): Float = maxOf(
    sampleThanosSnap(gooseSnapTime(elapsed)).dimAlpha,
    maxOf(goosePortalSourceOpen(elapsed), goosePortalDestinationOpen(elapsed)) * .39f,
)

internal fun gooseSnapPortalPose(elapsed: Float, square: Offset, focus: Offset, width: Float): GooseSnapPortalPose {
    val travelHeight = (focus.y - square.y).coerceAtLeast(1f)
    val door = focus + Offset(-.213f * width, -.16f * travelHeight)
    val pull = gooseEase(elapsed, .138f, GOOSE_SNAP_PORTAL_TRANSFER_SEC)
    val reveal = gooseEase(elapsed, GOOSE_SNAP_PORTAL_TRANSFER_SEC + .012f, .86f)
    val flight = gooseEase(elapsed, .606f, GOOSE_SNAP_SCENE_CONTACT_SEC - .245f)
    val fromSquare = elapsed < GOOSE_SNAP_PORTAL_TRANSFER_SEC
    val k = 1f - flight
    val first = focus + Offset(-.125f * width, -.49f * travelHeight)
    val second = focus + Offset(-.014f * width, -.24f * travelHeight)
    val trajectory = door * (k * k * k) + first * (3f * k * k * flight) +
        second * (3f * k * flight * flight) + focus * (flight * flight * flight)
    return GooseSnapPortalPose(
        goose = if (fromSquare) square + Offset(4f * pull, -.045f * travelHeight * pull) else trajectory,
        door = door,
        sourceOpen = goosePortalSourceOpen(elapsed),
        destinationOpen = goosePortalDestinationOpen(elapsed),
        visibility = if (fromSquare) 1f - pull else reveal,
        illumination = if (fromSquare) 1f - .74f * pull else .14f + .86f * gooseEase(elapsed, .594f, .94f),
        growth = if (fromSquare) 0f else reveal,
        scale = if (fromSquare) 1f - .69f * pull else .72f + .28f * reveal,
        yaw = if (fromSquare) 0f else .91f * (1f - flight),
        roll = if (fromSquare) -.27f * pull else -.42f * sin(flight * PI.toFloat()),
    )
}

internal enum class GooseReturnPhase { Enter, Hidden, Exit, Land }

internal data class GooseReturnGate(
    val center: Offset,
    val normal: Offset,
    val radius: Float,
    val bank: Float,
    val open: Float,
    val reaction: Float,
)

internal data class GooseReturnPortalPose(
    val layer: GooseChatLayer,
    val phase: GooseReturnPhase,
    val entryGate: GooseReturnGate,
    val exitGate: GooseReturnGate,
    val visibility: Float,
    val dim: Float,
    val yaw: Float,
    val pitch: Float,
    val roll: Float,
    val depth: Float,
    val revealPlane: Float,
    val elapsed: Float,
    val viewport: GooseChatViewport,
) {
    fun distance(point: Offset): Float {
        val delta = point - entryGate.center
        return delta.x * entryGate.normal.x + delta.y * entryGate.normal.y
    }

    fun opacity(point: Offset, radius: Float, z: Float): Float = when (phase) {
        GooseReturnPhase.Enter -> gooseEase(distance(point), -radius * .7f, radius * .7f + 2f)
        GooseReturnPhase.Hidden -> 0f
        else -> gooseEase(z - depth - revealPlane, -5f, 5f)
    }

    fun light(point: Offset, z: Float): Float = when (phase) {
        GooseReturnPhase.Enter -> (1f - gooseEase(abs(distance(point)), 0f, viewport.width * .052f)) * entryGate.open * .65f
        GooseReturnPhase.Hidden -> 0f
        else -> (1f - gooseEase(abs(z - depth - revealPlane), 1f, 24f)) * .65f
    }
}

private fun goosePortalBump(p: Float, start: Float, peak: Float, end: Float): Float =
    gooseEase(p, start, peak) * (1f - gooseEase(p, peak, end))

internal fun gooseReturnPortalPose(elapsedMs: Float, viewport: GooseChatViewport): GooseReturnPortalPose? {
    if (elapsedMs < GOOSE_CHAT_RETURN_START_MS || elapsedMs > GOOSE_CHAT_LIFT_MS) return null
    val p = ((elapsedMs - GOOSE_CHAT_RETURN_START_MS) / GOOSE_CHAT_RETURN_MS).coerceIn(0f, 1f)
    val entry = gooseChatOutLayer(viewport, GOOSE_CHAT_RETURN_START_MS, true)
    val unit = viewport.width / 560f
    val origin = viewport.origin
    val focus = origin + viewport.target
    val start = origin + entry.offset
    val travel = viewport.target.y
    val radius = minOf(viewport.tileSize * 1.02f, viewport.width * .22f, (viewport.height.takeIf { it > 0f } ?: viewport.width) * .32f)
    val door = (focus + Offset(-.213f * viewport.width, -.16f * travel)).let {
        Offset(it.x.coerceIn(radius * .85f, viewport.width - radius * .85f),
            if (viewport.height > radius * 2.5f) it.y.coerceIn(radius * 1.2f, viewport.height - radius * 1.2f) else it.y)
    }
    val normal = Offset(cos(-23f * PI.toFloat() / 180f), sin(-23f * PI.toFloat() / 180f))
    val edge = if (viewport.height > 0f) min(min(origin.x, viewport.width - origin.x), min(origin.y, viewport.height - origin.y)) else viewport.tileSize
    val smallRadius = min(viewport.tileSize * .61f, (edge * .94f).coerceAtLeast(8f))
    val big = GooseReturnGate(door, normal, radius, -23f,
        gooseEase(p, 0f, .14f) * (1f - gooseEase(p, .445f, .60f)), goosePortalBump(p, .18f, .33f, .49f))
    val small = GooseReturnGate(origin, Offset(cos(-12f * PI.toFloat() / 180f), sin(-12f * PI.toFloat() / 180f)), smallRadius, -12f,
        gooseEase(p, .405f, .555f) * (1f - gooseEase(p, .86f, 1f)), goosePortalBump(p, .54f, .69f, .87f))
    val phase = when {
        p < .49f -> GooseReturnPhase.Enter
        p < .535f -> GooseReturnPhase.Hidden
        p < .845f -> GooseReturnPhase.Exit
        else -> GooseReturnPhase.Land
    }
    val enter = gooseEase(p, .055f, .465f)
    val exit = gooseEase(p, .535f, .845f)
    val settle = goosePortalBump(p, .79f, .87f, .97f)
    val crossing = .58f
    val through = maxOf(142f * unit, radius * 1.25f)
    val point = when (phase) {
        GooseReturnPhase.Enter -> if (enter < crossing) {
            val tangent = normal * (through * crossing / (3f * (1f - crossing)))
            gooseArc(start, start + Offset(53f, -49f) * unit, door + tangent, door, enter / crossing)
        } else {
            door - normal * (through * (enter - crossing) / (1f - crossing))
        }
        GooseReturnPhase.Hidden -> origin
        else -> origin + small.normal * (smallRadius * .12f * settle) - Offset(0f, 5f * unit * settle)
    }
    val layer = if (p >= 1f) GooseChatLayer(Offset.Zero, 1f) else GooseChatLayer(point - origin,
        if (phase == GooseReturnPhase.Enter) entry.scale * (1f - .21f * enter) else 1f)
    val entering = phase == GooseReturnPhase.Enter
    return GooseReturnPortalPose(layer, phase, big, small, if (phase == GooseReturnPhase.Hidden) 0f else 1f,
        .54f * (1f - gooseEase(p, .83f, .995f)),
        if (entering) -1.22f * gooseEase(p, .04f, .31f) else -.42f + .52f * exit,
        if (entering) -.10f * enter else -.46f * (1f - exit),
        if (entering) -.91f * goosePortalBump(p, .065f, .37f, .53f) else -.19f * (1f - exit) + .025f * settle,
        if (entering) -36f * enter else -105f * (1f - exit),
        90f - 175f * exit, elapsedMs - GOOSE_CHAT_RETURN_START_MS, viewport)
}

internal fun gooseRebaseReturnPortal(previous: GooseReturnPortalPose, next: GooseReturnPortalPose, layer: GooseChatLayer, keep: Float): GooseReturnPortalPose {
    fun gate(a: GooseReturnGate, b: GooseReturnGate) = b.copy(
        center = b.center + (a.center - b.center) * keep,
        normal = b.normal + (a.normal - b.normal) * keep,
        radius = b.radius + (a.radius - b.radius) * keep,
    )
    return next.copy(layer = layer, entryGate = gate(previous.entryGate, next.entryGate), exitGate = gate(previous.exitGate, next.exitGate))
}

internal val goosePortalShadow = Color(0xFF131A2B)

private val portalDepthBrush = Brush.radialGradient(
    0f to Color(0xFF02040B), .42f to Color(0xFF0A1426),
    .73f to Color(0xFF203D62), .91f to Color(0xFF6D9AC8), 1f to Color.Transparent,
    center = Offset.Zero, radius = 1f,
)

internal fun DrawScope.drawGooseReturnPortals(pose: GooseReturnPortalPose, front: Boolean) {
    for (index in 0..1) {
        val gate = if (index == 0) pose.entryGate else pose.exitGate
        drawGoosePortal(gate.center, gate.radius * (1f + .035f * gate.reaction), gate.open,
            pose.elapsed / 1000f + index * .37f, gate.bank, front, 1f + gate.reaction * .16f)
    }
}

private val portalMist by lazy(LazyThreadSafetyMode.NONE) {
    val size = 72
    val pixels = IntArray(size * size) { i ->
        val x = i % size - (size - 1) * .5f
        val y = i / size - (size - 1) * .5f
        val falloff = 1f - gooseEase(hypot(x, y), 2f, size * .5f)
        val texture = .57f +
            .19f * sin(x * .21f + cos(y * .16f) * 2f) +
            .14f * cos(y * .26f + x * .11f) + .10f * sin((x - y) * .61f)
        ((falloff * texture * 235f).roundToInt().coerceIn(0, 255) shl 24) or 0x94B2D8
    }
    Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}

internal fun DrawScope.drawGoosePortal(
    center: Offset,
    radius: Float,
    open: Float,
    time: Float,
    bank: Float,
    front: Boolean = false,
    depth: Float = 0f,
) {
    if (open <= .01f) return
    val ry = radius * (.29f + .71f * open)
    val rx = ry * (.08f + .58f * open)
    rotate(bank, center) {
        if (!front) {
            if (depth > 0f) {
                withTransform({ translate(center.x, center.y); scale(rx, ry, Offset.Zero) }) {
                    drawCircle(portalDepthBrush, 1f, Offset.Zero, alpha = open * .94f)
                }
                for (band in 0..3) {
                    val shrink = 1f - band * .15f
                    val offset = Offset(-rx * band * .072f, ry * band * .018f)
                    drawArc(Color(0xFF8FBBE6).copy(alpha = open * (.13f - band * .021f)),
                        -115f + band * 17f + sin(time * 1.4f + band) * 5f, 242f - band * 19f, false,
                        center + offset - Offset(rx * shrink, ry * shrink), Size(rx * shrink * 2f, ry * shrink * 2f),
                        style = Stroke(ry * .018f, cap = StrokeCap.Round))
                }
            } else {
            drawOval(
                brush = Brush.radialGradient(
                    0f to Color(0xFF050812).copy(alpha = open * .94f),
                    .56f to Color(0xFF101A2C).copy(alpha = open * .86f),
                    .84f to Color(0xFF47739F).copy(alpha = open * .54f),
                    1f to Color.Transparent,
                    center = center,
                    radius = ry,
                ),
                topLeft = center - Offset(rx, ry),
                size = Size(rx * 2f, ry * 2f),
            )
            }
        }
        val wisps = if (front) 4 else 10
        for (i in 0 until wisps) {
            val angle = if (front) .28f + i * .63f + sin(time * 4f) * .18f else i * (PI.toFloat() * .2f) + time * 2.2f
            val rim = center + Offset(cos(angle) * rx, sin(angle) * ry) * (.79f + i % 3 * .091f)
            val r = ry * (.21f + i % 3 * .088f)
            drawImage(
                image = portalMist,
                dstOffset = IntOffset((rim.x - r).roundToInt(), (rim.y - r * 1.53f).roundToInt()),
                dstSize = IntSize((r * 2f).roundToInt().coerceAtLeast(1), (r * 3.06f).roundToInt().coerceAtLeast(1)),
                alpha = open * if (front) .24f else .50f,
            )
        }
        if (!front) {
            val line = Stroke(width = ry * .027f, cap = StrokeCap.Round)
            for (i in 0..2) {
                drawArc(
                    color = Color(0xFF9FC6F0).copy(alpha = open * (.24f - i * .046f)),
                    startAngle = (i * 129f + time * 57f) % 360f,
                    sweepAngle = 53f + i * 18f,
                    useCenter = false,
                    topLeft = center - Offset(rx, ry),
                    size = Size(rx * 2f, ry * 2f),
                    style = line,
                )
            }
        } else if (depth > 0f) {
            drawArc(Color(0xFFC1DDF3).copy(alpha = open * .62f), -78f, 156f, false,
                center - Offset(rx, ry), Size(rx * 2f, ry * 2f), style = Stroke(ry * .033f, cap = StrokeCap.Round))
        }
    }
}
