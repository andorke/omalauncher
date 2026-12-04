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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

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

internal val goosePortalShadow = Color(0xFF131A2B)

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
) {
    if (open <= .01f) return
    val ry = radius * (.29f + .71f * open)
    val rx = ry * (.08f + .58f * open)
    rotate(bank, center) {
        if (!front) {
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
        }
    }
}
