package dev.omalauncher.digitalassistant.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp as mixColor
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.toSize
import dev.omalauncher.digitalassistant.physics.GooseMotionController
import dev.omalauncher.digitalassistant.physics.PerimeterSample
import dev.omalauncher.digitalassistant.physics.PerimeterWall
import dev.omalauncher.digitalassistant.ui.GooseFacePainter.drawLedWhiteNeckPetr
import dev.omalauncher.digitalassistant.ui.GooseFacePainter.drawLiquidPanel
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import kotlin.math.*

internal enum class CrownCatch(val contact: Float) { Head(1.57f), Bill(1.81f) }

private fun smooth(t: Float, begin: Float, end: Float): Float {
    val k = ((t - begin) / (end - begin)).coerceIn(0f, 1f)
    return k * k * (3f - 2f * k)
}

internal const val FAREWELL_SECONDS = 2.52f

internal data class SideRetreat(val shift: Float, val progress: Float)

internal fun sideDuration(depth: Float, width: Float) = .350f + .035f * (depth / width.coerceAtLeast(1f)).coerceIn(0f, 1f)

internal fun sideRetreat(width: Float, panel: Rect, left: Boolean, elapsed: Float): SideRetreat {
    val depth = (if (left) panel.right else width - panel.left).coerceIn(0f, width)
    val progress = (elapsed / sideDuration(depth, width)).coerceIn(0f, 1f)
    return SideRetreat((if (left) -depth else depth) * smooth(progress, 0f, 1f), progress)
}

internal fun farewellTime(elapsed: Float): Float =
    elapsed + .20f * smooth(elapsed, 0f, .8f) + .14f * smooth(elapsed, 2.05f, FAREWELL_SECONDS)

private fun bump(t: Float, at: Float, radius: Float): Float {
    val d = ((t - at) / radius).coerceIn(-1f, 1f)
    return (1f - d * d) * (1f - d * d)
}

internal data class ReleasedNeck(val root: PerimeterSample, val lagX: Float, val lagY: Float, val inset: Float, val wave: Path?)

internal class PetrFarewell(
    val catch: CrownCatch, val side: Boolean, val left: Boolean,
    val start: Offset, val cell: Float, val angle: Float, val panel: Path,
    val neck: PetrNeck? = null, val facing: Float = if (left) 1f else -1f, val turn: Float = 0f,
    val quietInk: Float = 0f,
    val released: ReleasedNeck? = null, val controls: GraphicsLayer? = null,
    val viewport: Size = Size.Unspecified,
    val handoff: CrownHandoff? = null,
)

private fun Path.copyForExit() = Path().also { copy ->
    copy.addPath(this)
    copy.fillType = fillType
}

internal fun PetrPause.farewell(kind: CrownCatch, side: Boolean, left: Boolean, panel: Path, wave: Path? = null) =
    PetrFarewell(kind, side, side && left, Offset(headX, headY), headCell, headAngle,
        panel.copyForExit(), snapshot(), facing, turn, quietInk,
        releaseRoot?.let { root ->
            ReleasedNeck(root, lagX, lagY, edgeInset, wave?.takeUnless { it.isEmpty }?.copyForExit())
        },
        controls.takeIf { side && releaseRoot == null }, viewport, visibleCrown.snapshot())

internal data class CrownSite(val at: Offset, val sign: Float, val cell: Float)

internal fun crownSite(kind: CrownCatch, side: Boolean, left: Boolean, origin: Offset, safe: Rect, cell: Float): CrownSite {
    val unit = minOf(cell, safe.width / 28f, safe.height / 33f)
    val bill = kind == CrownCatch.Bill
    val back = if (left) -1f else 1f
    val room = if (left) origin.x - safe.left else safe.right - origin.x
    val sign = if (!side && bill && room < 13f * unit) -back else back
    val behind = when {
        !bill -> 7f
        side -> 11.5f
        else -> 15f
    } * unit
    val ahead = (if (bill) 5f else 9f) * unit
    val x = (origin.x - back * .8f * unit).coerceIn(
        safe.left + if (sign > 0) ahead else behind,
        safe.right - if (sign > 0) behind else ahead,
    )
    val y = (origin.y - .7f * unit).coerceIn(safe.top + 10f * unit, safe.bottom - 21f * unit)
    return CrownSite(Offset(x, y), sign, unit)
}

internal data class CrownFrame(
    val head: Offset, val angle: Float, val crown: Offset, val rotation: Float,
    val jaw: Float, val blink: Float, val lift: Float,
)

internal fun crownFrame(
    kind: CrownCatch, side: Boolean, seconds: Float, launch: Offset, tilt: Float, edgeDistance: Float = 0f,
): CrownFrame {
    val hat = kind == CrownCatch.Head
    val att = kind.contact
    val emerge = smooth(seconds, .79f, 1.1f)
    val grab = smooth(seconds, 1.14f, att)
    val lift = smooth(seconds, att, att + .32f)
    val nod = bump(seconds, att + .41f, .152f)
    val away = smooth(seconds, 2.25f, 2.84f)
    val seek = if (hat) bump(seconds, 1.32f, .22f) else bump(seconds, 1.42f, .2f)
    val scoop = side && !hat
    val alpha = when {
        hat -> .035f
        scoop -> .70f
        else -> -.17f
    }
    val anchor = if (hat) Offset(.5f, -3.4f) else Offset(-8.1f, .55f)
    fun socket(a: Float) = Offset(anchor.x * cos(a) - anchor.y * sin(a), anchor.x * sin(a) + anchor.y * cos(a))
    val target = -socket(alpha)
    val reach = max(if (side) 28f else 22f, edgeDistance + 8f)
    val outside = if (side) Offset(reach, if (scoop) 10.1f else 9f) else Offset(4f, reach)
    val peek = if (scoop) Offset(-1.6f, 9f)
        else Offset(if (side) 1.6f else .35f, if (hat) 10.5f else 11.5f)
    val head = target + outside * (1f - emerge) + peek * (emerge - grab) +
        Offset((if (side) max(32f, reach + 4f) else 2f) * away + seek * (if (scoop) -1.35f else .7f),
            (if (side) -2f else max(30f, reach + 6f)) * away - (if (hat) 5.6f else 4f) * lift + 1.14f * nod - 1.3f * seek)
    val look = when {
        hat -> -.16f
        scoop -> -.38f
        else -> .25f
    }
    val a = alpha + (if (hat) .12f else -.17f) * lift - .14f * nod +
        .12f * sin(PI.toFloat() * away) + look * (1f - grab)
    val drift = smooth(seconds, 0f, att)
    val floatUp = sin(PI.toFloat() * drift)
    val crown = if (seconds >= att) head + socket(a) else
        launch * (1f - drift) + Offset(-.4f, -.8f) * floatUp
    val endTilt = when {
        hat -> alpha
        scoop -> .21f
        else -> -.16f
    }
    val rotation = if (seconds < att) {
        tilt + (endTilt - tilt) * drift - .055f * floatUp
    } else if (hat) a - .075f * bump(seconds, att + .165f, .16f)
    else endTilt + .12f * sin((seconds - att) * 12f) * exp(-(seconds - att) * 2f) + .11f * away
    val jaw = if (hat) 0f else smooth(seconds, 1.22f, 1.58f) * (1f - smooth(seconds, 1.65f, 1.86f))
    return CrownFrame(head, a, crown, rotation, jaw, bump(seconds, att + .38f, .106f), lift)
}

@Composable
internal fun PetrFarewellLayer(exit: PetrFarewell, done: () -> Unit) {
    val reduced = LocalReduceMotion.current
    var elapsed by remember(exit) { mutableFloatStateOf(0f) }
    var resized by remember(exit) { mutableStateOf(false) }
    val finish by rememberUpdatedState(done)
    LaunchedEffect(exit, reduced, resized) {
        if (!reduced && !resized) {
            val first = withFrameNanos { it }
            while (elapsed < FAREWELL_SECONDS) {
                elapsed = withFrameNanos { ((it - first) / 1e9f).coerceAtMost(FAREWELL_SECONDS) }
            }
        }
        finish()
    }
    if (reduced || resized) return
    PetrFarewellFrame(exit, Modifier.onSizeChanged {
        if (exit.viewport != Size.Unspecified && it.toSize() != exit.viewport) resized = true
    }) { if (resized) FAREWELL_SECONDS else elapsed }
}

@Composable
internal fun PetrFarewellFrame(exit: PetrFarewell, modifier: Modifier = Modifier, seconds: () -> Float) {
    val colors = LocalNothingSurfaceColors.current
    val scratch = remember(exit) { LedDotScratch() }
    val face = remember(exit) { PetrExpression(muted = exit.quietInk) }
    val bars = WindowInsets.statusBarsIgnoringVisibility.union(WindowInsets.navigationBarsIgnoringVisibility)
        .union(WindowInsets.displayCutout)
    Canvas(modifier.fillMaxSize()) {
        val elapsed = seconds()
        if (elapsed >= FAREWELL_SECONDS) return@Canvas
        val t = farewellTime(elapsed)
        val edgeSign = if (exit.left) -1f else 1f
        val angle = exit.angle
        val origin = exit.start + Offset(
            -.5f * exit.facing * cos(angle) + 3.4f * sin(angle),
            -.5f * exit.facing * sin(angle) - 3.4f * cos(angle),
        ) * exit.cell
        val safe = Rect(
            bars.getLeft(this, layoutDirection).toFloat(), bars.getTop(this).toFloat(),
            size.width - bars.getRight(this, layoutDirection), size.height - bars.getBottom(this),
        )
        if (safe.isEmpty) return@Canvas
        val (at, sign, u) = crownSite(exit.catch, exit.side, exit.left, origin, safe, density * if (exit.side) 4.82f else 5.16f)
        val launch = Offset(sign * (origin.x - at.x), origin.y - at.y) / u
        val distance = if (!exit.side) size.height - at.y else if (exit.left) at.x else size.width - at.x
        val frame = crownFrame(exit.catch, exit.side, t, launch, angle * sign, distance / u)
        fun screen(point: Offset) = at + Offset(point.x * sign * u, point.y * u)
        val bounds = exit.panel.getBounds()
        val side = if (exit.side) sideRetreat(size.width, bounds, exit.left, elapsed) else null
        val leaving = side?.progress ?: smooth(t, 0f, .57f)
        val drop = if (side != null) Offset(side.shift, 0f) else Offset(0f, (size.height - bounds.top + u * 12) * leaving)
        val crown = screen(frame.crown)
        val radius = exit.cell + (u - exit.cell) * smooth(t, .03f, .7f)
        val center = crown + Offset(sign * sin(frame.rotation), -cos(frame.rotation)) * radius
        val handoff = exit.handoff
        val joined = handoff?.progress(elapsed) ?: 1f
        scratch.liquid.wave.apply {
            reset()
            if (joined >= 1f) addOval(Rect(center, radius * 5.4f))
        }
        val leavingPanel = leaving < 1f
        val released = exit.released?.takeIf { leavingPanel }
        val recoil = released?.let {
            GooseMotionController.retract(it.root, exit.start.x, exit.start.y, exit.cell, leaving)
        }
        if (recoil != null && released.wave != null) {
            translate(recoil.root.x - released.root.x, recoil.root.y - released.root.y) {
                drawPath(released.wave, colors.deckFill, alpha = 1f - smooth(leaving, 0f, .8f))
            }
        }
        val head = when {
            recoil != null -> Offset(recoil.x, recoil.y)
            leavingPanel -> exit.start
            else -> screen(frame.head)
        }
        val depth = if (!exit.side) size.height - head.y else if (exit.left) head.x else size.width - head.x
        val returning = t > .79f && depth > -11f * u
        if (!returning && recoil == null) {
            scratch.casingPath.reset()
            if (leavingPanel) scratch.casingPath.addPath(exit.panel, drop)
            drawLiquidPanel(scratch, colors.deckFill, stretched = true)
        }
        val edge = if (exit.side) {
            val x = if (exit.left) -8f * u else size.width + 8f * u
            PerimeterSample(x, head.y + 9f * u, -edgeSign, 0f, 0f, edgeSign, if (exit.left) PerimeterWall.Left else PerimeterWall.Right)
        } else PerimeterSample(head.x + 7f * u, size.height + 8f * u, 0f, -1f, -1f, 0f, PerimeterWall.Bottom)
        if (leavingPanel || returning) {
            face.catching(frame, exit.catch, t, exit.turn * (1f - smooth(elapsed, 0f, .22f)))
            withTransform({
                if (leavingPanel && recoil == null) translate(drop.x, drop.y)
            }) {
                drawLedWhiteNeckPetr(
                    recoil?.root ?: edge, head.x, head.y, if (leavingPanel) exit.cell else u, if (leavingPanel) exit.facing else -sign,
                    t, GooseEmotion.Listen,
                    face, colors, leavingPanel && recoil == null, exit.side && recoil == null, 0f, frame.jaw, 0f, 0f, 0f, 0f,
                    (released?.lagX ?: 0f) * (1f - leaving), (released?.lagY ?: 0f) * (1f - leaving), scratch,
                    worldRotRad = if (leavingPanel) exit.angle + (recoil?.pitch ?: 0f) * exit.facing else sign * frame.angle,
                    edgeInsetPx = released?.inset ?: 0f,
                    anchorHead = true, drawCrown = false, exitingNeck = if (leavingPanel && recoil == null) exit.neck else null,
                )
            }
            if (leavingPanel) exit.controls?.let { layer ->
                translate(drop.x, drop.y) { drawLayer(layer) }
            }
        }
        if (handoff != null && joined < 1f) {
            drawReturningCrown(handoff, joined, center, radius, sign * frame.rotation, exit.facing, colors.deckFill, face)
        } else {
            withTransform({
                translate(crown.x, crown.y)
                scale(sign, 1f, Offset.Zero)
                rotate(frame.rotation * 57.29578f, Offset.Zero)
            }) {
                drawCrownDots(radius, t, exit.catch.contact, face)
            }
        }
    }
}

private fun DrawScope.drawReturningCrown(
    handoff: CrownHandoff, q: Float, center: Offset, cell: Float, angle: Float, facing: Float, fill: Color, face: PetrExpression,
) {
    val pad = handoff.pad
    val start = pad?.center ?: handoff.points[6].at
    val at = lerp(start, center, q)
    val growth = if (pad == null) smooth(q, .52f, 1f) else q
    val w = (pad?.halfWidth ?: 0f) * (1f - growth) + cell * 5.4f * growth
    val h = (pad?.halfHeight ?: 0f) * (1f - growth) + cell * 5.4f * growth
    val alpha = (pad?.opacity ?: 0f) * (1f - growth) + growth
    if (alpha > 0f) withTransform({ rotate((pad?.tilt ?: 0f) * (1f - growth) * 57.29578f, at) }) {
        drawRoundRect(fill, at - Offset(w, h), Size(2f * w, 2f * h), CornerRadius(min(w, h)), alpha = alpha)
    }
    val gold = face.ink(Color(0xFFFFD04A))
    val dx = Offset(cos(angle), sin(angle)) * cell
    val dy = Offset(-dx.y, dx.x)
    var i = 0
    for (x in -2..2) for (y in 0..if (x % 2 == 0) 2 else 1) {
        val original = handoff.points[i]
        val pos = handoff.position(i++, center + dx * (facing * x) + dy * (1f - y), q)
        val color = mixColor(Color(original.color), gold, q)
        val r = original.radius * (1f - q) + cell * .422f * q
        if (pad == null) drawCircle(fill, r * 1.48f, pos, (1f - alpha) * smooth(q, 0f, .14f))
        drawCircle(color, r * 1.92f, pos, .13f * q)
        drawCircle(color, r, pos)
    }
}

private fun DrawScope.drawCrownDots(cell: Float, t: Float, contact: Float, face: PetrExpression) {
    val flash = bump(t, contact + .14f, .148f)
    for (x in -2..2) for (y in 0..if (x % 2 == 0) 2 else 1) {
        val center = Offset(x * cell, -y * cell)
        val gold = face.ink(if (y == 2 && abs(t - 1.1f - .09f * x) < .07f) Color.White else Color(0xFFFFD04A))
        drawCircle(gold, .81f * cell, center, .13f + flash * .24f)
        drawCircle(gold, .422f * cell, center)
    }
    if (flash > .01f) for (side in listOf(-1, 1)) {
        val center = Offset(side * 3.6f * cell, -1.6f * cell)
        val r = flash * cell
        for (i in 0..3) {
            val angle = i * 1.570796f + t * .7f
            drawLine(face.ink(Color(0xFFFFE69C)), center, center + Offset(cos(angle) * r, sin(angle) * r), r * .27f)
        }
    }
}
