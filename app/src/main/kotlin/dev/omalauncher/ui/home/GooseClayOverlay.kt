package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private val CLAY_MOTE_COLORS = arrayOf(
    Color(0xFFFBBF24),
    Color(0xFFFDE047),
    Color(0xFFA855F7),
    Color(0xFFFFFBEB),
)

internal fun gooseClayAssemblyTimeSec(elapsedSec: Float): Float =
    if (elapsedSec < GOOSE_CLAY_TO2D_DUST_SEC) {
        0f
    } else {
        0.76f + (elapsedSec - GOOSE_CLAY_TO2D_DUST_SEC) * 0.90f
    }

internal fun computeGooseClayStageRect(deckWidth: Float, deckHeight: Float, centerYRatio: Float): Rect {
    val stageSize = min(deckWidth * 0.84f, deckHeight * 0.44f).coerceIn(180f, 360f * (deckWidth / 400f).coerceAtLeast(1f))
    val cx = deckWidth * 0.5f
    val cy = deckHeight * centerYRatio
    return Rect(cx - stageSize * 0.5f, cy - stageSize * 0.5f, cx + stageSize * 0.5f, cy + stageSize * 0.5f)
}

internal fun computeGooseClaySnapBadgeAnchor(deckWidth: Float, deckHeight: Float): Offset {
    val stage = computeGooseClayStageRect(deckWidth, deckHeight, 0.48f)
    return Offset(
        x = stage.center.x + stage.width * 0.133f,
        y = stage.center.y - stage.height * 0.038f,
    )
}

internal fun DrawScope.drawGooseClayTo3dOverlay(
    sample: GooseClayTo3dSample,
    tileBounds: Rect,
    deckHeight: Float,
    flatFrame: ByteArray,
    colors: Array<Color>,
) {
    val stage = computeGooseClayStageRect(size.width, deckHeight, 0.45f)
    if (sample.showLedFlight && sample.ledFlightAlpha > 0.01f && tileBounds.width > 1f) {
        val fly = sample.ledFlightProgress
        val insetPx = 3f * density
        val n = GooseKingFrames.SIZE
        val srcInner = (min(tileBounds.width, tileBounds.height) - insetPx * 2f).coerceAtLeast(1f)
        val srcCell = srcInner / n
        val srcLeft = tileBounds.left + (tileBounds.width - srcCell * n) * 0.5f
        val srcTop = tileBounds.top + (tileBounds.height - srcCell * n) * 0.5f

        val dstCx = stage.left + stage.width * 0.481f
        val dstCy = stage.top + stage.height * 0.524f
        val dstCell = min(stage.width * 0.440f / 16f, stage.height * 0.446f / 19f)
        val curCell = srcCell + (dstCell - srcCell) * fly
        val dot = curCell * 0.84f
        val trailStrength = sin(fly * PI.toFloat()).coerceAtLeast(0f) * sample.ledFlightAlpha
        val bloomFactor = fly * 0.30f

        for (gy in 0 until n) {
            val row = gy * n
            val sy = srcTop + (gy + 0.5f) * srcCell
            val dy = dstCy + (gy + 0.5f - 12.5f) * dstCell
            val y = sy + (dy - sy) * fly
            val ty1 = sy + (dy - sy) * (fly - 0.055f).coerceAtLeast(0f)
            for (gx in 0 until n) {
                val code = flatFrame[row + gx]
                if (code == GooseKingFrames.OFF) continue
                val sx = srcLeft + (gx + 0.5f) * srcCell
                val dx = dstCx + (gx + 0.5f - 11.0f) * dstCell
                val x = sx + (dx - sx) * fly
                val r = (dot * if (code == GooseKingFrames.DIM) 0.45f else 0.50f).coerceAtLeast(1.2f)
                val col = colors[code.toInt()]
                if (trailStrength > 0.06f) {
                    val tx1 = sx + (dx - sx) * (fly - 0.055f).coerceAtLeast(0f)
                    drawCircle(
                        color = col.copy(alpha = trailStrength * 0.16f),
                        radius = r * 0.92f,
                        center = Offset(tx1, ty1),
                    )
                }
                val glowAlpha = if (code >= GooseKingFrames.SIGNAL) {
                    (0.27f + bloomFactor * 0.45f) * sample.ledFlightAlpha
                } else {
                    bloomFactor * 0.72f * sample.ledFlightAlpha
                }
                if (glowAlpha > 0.02f) {
                    drawCircle(
                        color = col.copy(alpha = glowAlpha),
                        radius = r * (1.42f + fly * 0.18f),
                        center = Offset(x, y),
                    )
                }
                drawCircle(
                    color = col.copy(alpha = sample.ledFlightAlpha),
                    radius = r,
                    center = Offset(x, y),
                )
            }
        }
    }

    val impact = sample.impactProgress
    if (sample.showV1 && impact != null) {
        val spread = gooseEase(impact, 0f, 0.86f)
        val fade = (1f - impact) * (1f - impact)
        val unit = stage.width * 0.62f
        val rx = unit * (0.24f + 0.32f * spread)
        val ry = rx * 0.86f
        val icx = stage.center.x - stage.width * 0.18f
        val icy = stage.center.y + stage.height * 0.03f
        drawArc(
            color = Color(0xFFFFDBA7).copy(alpha = 0.76f * fade),
            startAngle = 145f,
            sweepAngle = 145f,
            useCenter = false,
            topLeft = Offset(icx - rx, icy - ry),
            size = Size(rx * 2f, ry * 2f),
            style = Stroke(width = 3.2f * density, cap = StrokeCap.Round),
        )
        drawArc(
            color = Color(0xFFFF9453).copy(alpha = 0.56f * fade),
            startAngle = 20f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = Offset(icx - rx * 0.92f, icy - ry * 0.92f),
            size = Size(rx * 1.84f, ry * 1.84f),
            style = Stroke(width = 2.4f * density, cap = StrokeCap.Round),
        )
    }
}

internal fun DrawScope.drawGooseClayTo2dOverlay(
    sample: GooseClayTo2dSample,
    squareBounds: Rect,
    deckHeight: Float,
    assemblyPlan: List<ThanosAssemblyPixel>,
) {
    val stage = computeGooseClayStageRect(size.width, deckHeight, 0.48f)
    if (sample.snapped) {
        val age = sample.snapAgeSec
        val tip = computeGooseClaySnapBadgeAnchor(size.width, deckHeight)
        if (age in 0f..0.74f) {
            val p1 = age / 0.74f
            val e1 = 1f - (1f - p1).pow(3)
            val r1 = (12f + e1 * 185f) * (stage.width / 316f)
            drawCircle(
                color = Color(0xFFFDE047).copy(alpha = (1f - p1) * 0.90f),
                radius = r1,
                center = tip,
                style = Stroke(width = (3.2f * (1f - p1) + 0.8f) * density),
            )
        }
        if (age in 0f..0.60f) {
            val p2 = age / 0.60f
            val e2 = 1f - (1f - p2).pow(3)
            val r2 = (8f + e2 * 125f) * (stage.width / 316f)
            drawCircle(
                color = Color(0xFFA855F7).copy(alpha = (1f - p2) * 0.75f),
                radius = r2,
                center = tip,
                style = Stroke(width = (2.4f * (1f - p2) + 0.7f) * density),
            )
        }
        if (age in 0f..0.34f) {
            val fa = (1f - age / 0.34f).coerceIn(0f, 1f).pow(2) * 0.36f
            drawRect(Color(0xFFFFF7D6).copy(alpha = fa))
        }
    }

    if (sample.dustRelSec != null && squareBounds.width > 1f) {
        val assemblyElapsed = gooseClayAssemblyTimeSec(sample.elapsedSec)
        val pad = squareBounds.width * 0.04f
        val inner = squareBounds.width - pad * 2f
        val cell = inner / GooseKingFrames.SIZE
        val radiusScale = (stage.width / 316f).coerceAtLeast(0.8f)
        for (px in assemblyPlan) {
            val tx = squareBounds.left + pad + (px.gx + 0.5f) * cell
            val ty = squareBounds.top + pad + (px.gy + 0.5f) * cell
            if (px.isInFlight(assemblyElapsed)) {
                val u = px.flightFraction(assemblyElapsed)
                val ease = if (u < 0.5f) 2f * u * u else 1f - (-2f * u + 2f).pow(2) * 0.5f
                val nx = (px.gx - 11.5f) / 11.5f
                val ny = (px.gy - 11.5f) / 11.5f
                val sx = stage.center.x + nx * stage.width * 0.18f
                val sy = stage.center.y + stage.height * 0.03f + ny * stage.height * 0.21f
                val swirl = px.swirlMag * radiusScale * 0.72f
                val midX = (sx + tx) * 0.5f + px.swirlSign * swirl
                val midY = (sy + ty) * 0.5f - (16f * radiusScale + swirl * 0.35f)
                val inv = 1f - ease
                val x = inv * inv * sx + 2f * inv * ease * midX + ease * ease * tx
                val y = inv * inv * sy + 2f * inv * ease * midY + ease * ease * ty
                val rad = (1.6f + (1f - ease) * 2.0f) * density * 0.85f
                val col = CLAY_MOTE_COLORS[px.moteColorIdx and 3]
                drawCircle(col.copy(alpha = 0.28f), rad * 2.2f, Offset(x, y))
                drawCircle(col.copy(alpha = 0.96f), rad, Offset(x, y))
            } else if (px.isLanded(assemblyElapsed)) {
                val sparkAge = assemblyElapsed - px.landSec
                if (sparkAge in 0f..0.22f) {
                    val sp = sparkAge / 0.22f
                    drawCircle(
                        color = Color(0xFFFDE047).copy(alpha = (1f - sp) * 0.90f),
                        radius = cell * (0.45f + sp * 1.25f),
                        center = Offset(tx, ty),
                        style = Stroke(width = 1.2f * density),
                    )
                }
            }
        }
    }
}
