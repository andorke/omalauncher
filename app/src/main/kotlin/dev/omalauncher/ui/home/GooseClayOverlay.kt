package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

internal fun gooseClayAssemblyTimeSec(elapsedSec: Float): Float =
    if (elapsedSec < GOOSE_CLAY_TO2D_DUST_SEC) {
        0f
    } else {
        0.76f + (elapsedSec - GOOSE_CLAY_TO2D_DUST_SEC) * 0.90f
    }

internal fun computeGooseClayStageRect(deckWidth: Float, deckHeight: Float, centerYRatio: Float, tileBottom: Float): Rect {
    val width = deckWidth.coerceAtLeast(1f)
    val height = deckHeight.coerceAtLeast(1f)
    val top = tileBottom.coerceIn(0f, height - 1f)
    val stageSize = min(width * 0.84f, height * 0.44f).coerceIn(180f, 360f * (width / 400f).coerceAtLeast(1f))
        .coerceAtMost(min(width, height - top))
    val cx = width * 0.5f
    val cy = (height * centerYRatio).coerceAtLeast(top + stageSize * 0.5f)
    return Rect(cx - stageSize * 0.5f, cy - stageSize * 0.5f, cx + stageSize * 0.5f, cy + stageSize * 0.5f)
}

internal fun computeGooseClaySnapBadgeAnchor(deckWidth: Float, deckHeight: Float, tileBottom: Float): Offset {
    val stage = computeGooseClayStageRect(deckWidth, deckHeight, 0.48f, tileBottom)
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
    val stage = computeGooseClayStageRect(size.width, deckHeight, 0.45f, tileBounds.bottom)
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

internal fun DrawScope.drawGooseClayTo2dBackOverlay(
    sample: GooseClayTo2dSample,
    squareBounds: Rect,
    deckHeight: Float,
    flakePath: Path = Path(),
) {
    val stage = computeGooseClayStageRect(size.width, deckHeight, 0.48f, squareBounds.bottom)
    if (sample.snapped) {
        drawThanosEnvelopingAura(
            stage = stage,
            snapAgeSec = sample.snapAgeSec,
            dustRelSec = sample.dustRelSec,
        )
    }
    val dustT = sample.dustRelSec
    if (dustT != null) {
        drawThanosAmbientAshLayer(
            dustT = dustT,
            stage = stage,
            squareBounds = squareBounds,
            frontPass = false,
            flakePath = flakePath,
        )
    }
}

internal fun DrawScope.drawGooseClayTo2dOverlay(
    sample: GooseClayTo2dSample,
    squareBounds: Rect,
    deckHeight: Float,
    assemblyPlan: List<ThanosAssemblyPixel>,
    accent: Color = Color(0xFFE56B55),
    flakePath: Path = Path(),
    poseBuf: FloatArray = FloatArray(10),
) {
    val stage = computeGooseClayStageRect(size.width, deckHeight, 0.48f, squareBounds.bottom)
    if (sample.snapped) {
        val age = sample.snapAgeSec
        val tip = computeGooseClaySnapBadgeAnchor(size.width, deckHeight, squareBounds.bottom)
        if (age in 0f..0.65f) {
            val p = age / 0.65f
            val e = 1f - (1f - p).pow(3)
            val stageScale = stage.width / 248f
            val ringRadius = (10f + e * 135f) * stageScale
            drawCircle(
                color = Color(0xFFFDE047).copy(alpha = (1f - p) * 0.72f),
                radius = ringRadius,
                center = tip,
                style = Stroke(width = (2.4f * (1f - p) + 0.6f) * density),
            )
            val glowRadius = (120f * stageScale).coerceAtLeast(1f)
            val glowAlpha = (1f - p).pow(2) * 0.34f
            if (glowAlpha > 0.005f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to Color(0xFFFFF8DC).copy(alpha = glowAlpha),
                        0.45f to Color(0xFFFBBF24).copy(alpha = glowAlpha * 0.38f),
                        1.0f to Color.Transparent,
                        center = tip,
                        radius = glowRadius,
                    ),
                    radius = glowRadius,
                    center = tip,
                )
            }
        }
    }

    val dustT = sample.dustRelSec
    if (dustT != null) {
        drawThanosAmbientAshLayer(
            dustT = dustT,
            stage = stage,
            squareBounds = squareBounds,
            frontPass = true,
            flakePath = flakePath,
        )
    }

    if (dustT != null && squareBounds.width > 1f) {
        val assemblyElapsed = gooseClayAssemblyTimeSec(sample.elapsedSec)
        val pad = min(3f * density, squareBounds.width * 0.08f)
        val inner = (squareBounds.width - pad * 2f).coerceAtLeast(1f)
        val cell = inner / GooseKingFrames.SIZE
        val spreadScale = min(stage.width / 248f, size.width / 360f).coerceAtLeast(0.75f)
        val grainScale = (size.width / 360f).coerceAtLeast(0.85f)
        for (px in assemblyPlan) {
            val tx = squareBounds.left + pad + (px.gx + 0.5f) * cell
            val ty = squareBounds.top + pad + (px.gy + 0.5f) * cell
            if (px.isInFlight(assemblyElapsed)) {
                val u = px.flightFraction(assemblyElapsed)
                fillInfinityDriftLedPose(
                    gx = px.gx,
                    gy = px.gy,
                    code = px.code,
                    rawU = u,
                    dustT = dustT,
                    stage = stage,
                    targetX = tx,
                    targetY = ty,
                    spreadScale = spreadScale,
                    out = poseBuf,
                )
                val dotRadius = (cell * if (px.code == GooseKingFrames.DIM) 0.37f else 0.43f).coerceAtLeast(1.2f)
                drawThanosLedFlightFlake(
                    path = flakePath,
                    x = poseBuf[0],
                    y = poseBuf[1],
                    sizePx = poseBuf[6] * grainScale,
                    rotRad = poseBuf[5],
                    aspect = poseBuf[7],
                    shardMix = poseBuf[8],
                    colorMix = poseBuf[9],
                    moteColor = thanosLedMoteColor(px.gx, px.gy, px.code),
                    ledColor = thanosLedTargetColor(px.code, accent),
                    dotRadiusPx = dotRadius,
                )
            } else if (px.isLanded(assemblyElapsed)) {
                val sparkAge = assemblyElapsed - px.landSec
                if (sparkAge in 0f..0.24f) {
                    val sp = sparkAge / 0.24f
                    drawCircle(
                        color = Color(0xFFFDE047).copy(alpha = (1f - sp) * 0.78f),
                        radius = cell * (0.45f + sp * 1.15f),
                        center = Offset(tx, ty),
                        style = Stroke(width = 1.0f * density),
                    )
                }
            }
        }
    }
}
