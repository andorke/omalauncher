package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

internal const val THANOS_ASH_FLAKE_COUNT = 260

internal data class ThanosLedSample(
    val x: Float,
    val y: Float,
    val startX: Float,
    val startY: Float,
    val zone: Int,
    val rotRad: Float,
    val sizeScale: Float,
    val aspect: Float,
    val shardMix: Float,
    val colorMix: Float,
)

internal class ThanosAshFlake(
    val sx: Float,
    val sy: Float,
    val wave: Float,
    val sideSign: Float,
    val driftX: Float,
    val driftY: Float,
    val birthSec: Float,
    val lifeSec: Float,
    val size: Float,
    val rot: Float,
    val spin: Float,
    val aspect: Float,
    val color: Color,
    val isEmber: Boolean,
    val isFront: Boolean,
    val pullToSquare: Boolean,
    val txNorm: Float,
    val tyNorm: Float,
)

private val V4_BODY_ZONE_OFFSET = intArrayOf(0, 12, 28, 42, 58, 74, 96)

internal val V4_BODY_SILHOUETTE_XY = floatArrayOf(
    0.406f, 0.181f, 0.493f, 0.188f, 0.455f, 0.181f, 0.503f, 0.229f, 0.451f, 0.146f, 0.462f, 0.142f,
    0.490f, 0.229f, 0.486f, 0.188f, 0.503f, 0.236f, 0.535f, 0.240f, 0.483f, 0.163f, 0.399f, 0.174f,
    0.677f, 0.576f, 0.663f, 0.524f, 0.628f, 0.406f, 0.677f, 0.458f, 0.667f, 0.521f, 0.615f, 0.340f,
    0.632f, 0.319f, 0.747f, 0.389f, 0.625f, 0.333f, 0.688f, 0.354f, 0.701f, 0.493f, 0.729f, 0.531f,
    0.688f, 0.441f, 0.649f, 0.524f, 0.691f, 0.372f, 0.656f, 0.497f, 0.479f, 0.778f, 0.556f, 0.750f,
    0.434f, 0.823f, 0.392f, 0.733f, 0.413f, 0.729f, 0.365f, 0.788f, 0.521f, 0.781f, 0.524f, 0.806f,
    0.573f, 0.792f, 0.396f, 0.698f, 0.455f, 0.767f, 0.413f, 0.736f, 0.417f, 0.757f, 0.410f, 0.722f,
    0.399f, 0.281f, 0.500f, 0.351f, 0.535f, 0.365f, 0.413f, 0.365f, 0.483f, 0.267f, 0.451f, 0.267f,
    0.497f, 0.365f, 0.483f, 0.299f, 0.455f, 0.306f, 0.569f, 0.312f, 0.431f, 0.316f, 0.517f, 0.302f,
    0.424f, 0.257f, 0.531f, 0.333f, 0.538f, 0.392f, 0.413f, 0.288f, 0.413f, 0.625f, 0.403f, 0.528f,
    0.368f, 0.517f, 0.361f, 0.590f, 0.365f, 0.514f, 0.340f, 0.528f, 0.385f, 0.667f, 0.420f, 0.587f,
    0.368f, 0.653f, 0.431f, 0.660f, 0.333f, 0.569f, 0.399f, 0.559f, 0.378f, 0.576f, 0.392f, 0.465f,
    0.413f, 0.653f, 0.306f, 0.576f, 0.688f, 0.302f, 0.573f, 0.587f, 0.587f, 0.309f, 0.465f, 0.628f,
    0.677f, 0.288f, 0.531f, 0.448f, 0.438f, 0.431f, 0.573f, 0.549f, 0.476f, 0.632f, 0.455f, 0.403f,
    0.521f, 0.556f, 0.531f, 0.677f, 0.559f, 0.576f, 0.448f, 0.552f, 0.486f, 0.604f, 0.531f, 0.663f,
    0.528f, 0.420f, 0.531f, 0.649f, 0.448f, 0.618f, 0.444f, 0.562f, 0.552f, 0.559f, 0.465f, 0.531f,
)

internal val V4_EDGE_SILHOUETTE_XY = floatArrayOf(
    0.330f, 0.479f, 0.358f, 0.469f, 0.389f, 0.458f, 0.413f, 0.441f, 0.420f, 0.410f, 0.420f, 0.378f,
    0.403f, 0.347f, 0.413f, 0.354f, 0.389f, 0.292f, 0.410f, 0.260f, 0.413f, 0.243f, 0.410f, 0.226f,
    0.399f, 0.167f, 0.417f, 0.156f, 0.444f, 0.163f, 0.451f, 0.135f, 0.472f, 0.153f, 0.493f, 0.146f,
    0.510f, 0.163f, 0.514f, 0.153f, 0.528f, 0.215f, 0.542f, 0.247f, 0.556f, 0.271f, 0.569f, 0.288f,
    0.559f, 0.354f, 0.597f, 0.306f, 0.545f, 0.410f, 0.625f, 0.302f, 0.653f, 0.274f, 0.674f, 0.274f,
    0.705f, 0.278f, 0.729f, 0.274f, 0.753f, 0.299f, 0.774f, 0.323f, 0.799f, 0.354f, 0.809f, 0.385f,
    0.812f, 0.413f, 0.812f, 0.441f, 0.792f, 0.469f, 0.781f, 0.493f, 0.757f, 0.507f, 0.733f, 0.528f,
    0.722f, 0.556f, 0.712f, 0.576f, 0.681f, 0.590f, 0.649f, 0.590f, 0.618f, 0.597f, 0.597f, 0.625f,
    0.576f, 0.653f, 0.556f, 0.674f, 0.552f, 0.677f, 0.566f, 0.760f, 0.542f, 0.684f, 0.542f, 0.743f,
    0.531f, 0.705f, 0.542f, 0.819f, 0.521f, 0.812f, 0.493f, 0.812f, 0.486f, 0.708f, 0.476f, 0.788f,
    0.479f, 0.715f, 0.472f, 0.767f, 0.472f, 0.736f, 0.458f, 0.812f, 0.451f, 0.816f, 0.451f, 0.757f,
    0.455f, 0.698f, 0.417f, 0.833f, 0.441f, 0.694f, 0.427f, 0.722f, 0.382f, 0.819f, 0.358f, 0.812f,
    0.378f, 0.743f, 0.354f, 0.788f, 0.389f, 0.712f, 0.354f, 0.771f, 0.378f, 0.681f, 0.354f, 0.660f,
    0.326f, 0.646f, 0.306f, 0.625f, 0.288f, 0.601f, 0.281f, 0.569f, 0.292f, 0.538f, 0.306f, 0.507f,
)

private val COLOR_THANOS_EMBER = Color(0xFFFDE047)
private val COLOR_THANOS_BEAK = Color(0xFFFB923C)
private val COLOR_THANOS_GOLD = Color(0xFFF5B95B)
private val COLOR_THANOS_CREAM = Color(0xFFFFF3CF)
private val COLOR_THANOS_SAND = Color(0xFFD6A468)
private val COLOR_THANOS_ASH = Color(0xFFB8946E)

private val COLOR_LED_FG = Color(0xFFF6F7FA)
private val COLOR_LED_DIM = Color(0xFF7A8394)
private val COLOR_LED_ERROR = Color(0xFFE85D5D)
private val COLOR_LED_CROWN = Color(0xFFFFD04A)
private val COLOR_LED_BEAK = Color(0xFFFF7E29)

internal val THANOS_ASH_FLAKES: Array<ThanosAshFlake> = buildThanosAshFlakes()

private fun buildThanosAshFlakes(): Array<ThanosAshFlake> {
    var seed = 20261209
    fun nextFloat(): Float {
        seed += 0x6D2B79F5
        var t = (seed xor (seed ushr 15)) * (1 or seed)
        t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
        return ((t xor (t ushr 14)).toUInt().toDouble() / 4294967296.0).toFloat()
    }
    val bodyCount = V4_BODY_SILHOUETTE_XY.size / 2
    val edgeCount = V4_EDGE_SILHOUETTE_XY.size / 2
    return Array(THANOS_ASH_FLAKE_COUNT) { i ->
        val fromEdge = i % 3 != 0
        val table = if (fromEdge) V4_EDGE_SILHOUETTE_XY else V4_BODY_SILHOUETTE_XY
        val count = if (fromEdge) edgeCount else bodyCount
        val pick = (nextFloat() * count).toInt().coerceIn(0, count - 1)
        val jitter = if (fromEdge) 0.065f else 0.04f
        val sx = (table[pick * 2] + (nextFloat() - 0.5f) * jitter).coerceIn(0.08f, 0.92f)
        val sy = (table[pick * 2 + 1] + (nextFloat() - 0.5f) * jitter).coerceIn(0.06f, 0.94f)
        val wave = (((1f - sy) * 0.62f + sx * 0.38f - 0.10f) / 0.75f).coerceIn(0f, 1f)
        val ang = atan2(sy - 0.48f, sx - 0.50f) + (nextFloat() - 0.5f) * 1.05f
        val isEmber = nextFloat() < 0.28f
        val isAsh = nextFloat() < 0.38f
        val color = when {
            isEmber -> COLOR_THANOS_EMBER
            isAsh -> COLOR_THANOS_ASH
            else -> COLOR_THANOS_GOLD
        }
        val sideFlip = if (nextFloat() < 0.75f) 1f else -1f
        val sideSign = (if (sx < 0.50f) -1f else 1f) * sideFlip
        val driftX = cos(ang) * (0.20f + nextFloat() * 0.42f)
        val driftY = sin(ang) * (0.16f + nextFloat() * 0.34f) - 0.14f - nextFloat() * 0.22f
        val delay = nextFloat()
        val birthSec = 0.02f + wave * 0.54f + delay * 0.26f
        val lifeSec = 0.80f + nextFloat() * 0.62f
        val size = if (isEmber) 0.85f + nextFloat() * 1.15f else 1.15f + nextFloat() * 1.85f
        val rot = nextFloat() * (2f * PI.toFloat())
        val spin = (nextFloat() - 0.5f) * 10f
        val aspect = 0.35f + nextFloat() * 0.65f
        val pullToSquare = nextFloat() < 0.54f
        val txNorm = 0.18f + nextFloat() * 0.64f
        val tyNorm = 0.18f + nextFloat() * 0.64f
        ThanosAshFlake(
            sx = sx,
            sy = sy,
            wave = wave,
            sideSign = sideSign,
            driftX = driftX,
            driftY = driftY,
            birthSec = birthSec,
            lifeSec = lifeSec,
            size = size,
            rot = rot,
            spin = spin,
            aspect = aspect,
            color = color,
            isEmber = isEmber,
            isFront = i % 3 != 0,
            pullToSquare = pullToSquare,
            txNorm = txNorm,
            tyNorm = tyNorm,
        )
    }
}

private fun thanosHash01(gx: Int, gy: Int, code: Int, salt: Int): Float {
    var h = (gx * 73856093) xor (gy * 19349663) xor (code * 83492791) xor (salt * 2654435761L.toInt())
    h = (h xor (h ushr 16)) * 0x45D9F3B
    h = (h xor (h ushr 16)) * 0x45D9F3B
    h = h xor (h ushr 16)
    return (h and 0x7FFFFFFF).toFloat() / 2147483647f
}

internal fun thanosSmootherStep(edge0: Float, edge1: Float, x: Float): Float {
    val denom = (edge1 - edge0).coerceAtLeast(1e-5f)
    val u = ((x - edge0) / denom).coerceIn(0f, 1f)
    return u * u * u * (u * (u * 6f - 15f) + 10f)
}

private fun curlPotential(px: Float, py: Float, t: Float): Float =
    sin(px * 4.2f + t * 1.6f) * cos(py * 3.7f - t * 1.1f) * 0.65f +
        sin(px * 2.1f - py * 2.9f + t * 0.9f) * 0.45f +
        cos(px * 7.5f + py * 6.3f + t * 2.1f) * 0.22f

internal fun infinityDriftCurlX(x: Float, y: Float, t: Float): Float {
    val eps = 0.015f
    return (curlPotential(x, y + eps, t) - curlPotential(x, y - eps, t)) / (2f * eps)
}

internal fun infinityDriftCurlY(x: Float, y: Float, t: Float): Float {
    val eps = 0.015f
    return -(curlPotential(x + eps, y, t) - curlPotential(x - eps, y, t)) / (2f * eps)
}

internal fun thanosZoneForLed(gx: Int, gy: Int, code: Byte): Int =
    when {
        code == GooseKingFrames.CROWN -> 0
        code == GooseKingFrames.BEAK && gy >= 17 -> 2
        code == GooseKingFrames.BEAK && gy < 12 -> 3
        gx <= 6 -> 4
        gx >= 11 && gy >= 11 -> 1
        gy < 10 -> 3
        else -> 5
    }

internal fun thanosLedTargetColor(code: Byte, accent: Color): Color =
    when (code) {
        GooseKingFrames.FG -> COLOR_LED_FG
        GooseKingFrames.DIM -> COLOR_LED_DIM
        GooseKingFrames.SIGNAL -> accent
        GooseKingFrames.ERROR -> COLOR_LED_ERROR
        GooseKingFrames.CROWN -> COLOR_LED_CROWN
        GooseKingFrames.BEAK -> COLOR_LED_BEAK
        else -> COLOR_LED_FG
    }

internal fun thanosLedMoteColor(gx: Int, gy: Int, code: Byte): Color =
    when (code) {
        GooseKingFrames.CROWN -> COLOR_THANOS_EMBER
        GooseKingFrames.BEAK -> COLOR_THANOS_BEAK
        else -> {
            val tone = thanosHash01(gx, gy, code.toInt(), 9)
            when {
                tone < 0.55f -> COLOR_THANOS_GOLD
                tone < 0.78f -> COLOR_THANOS_CREAM
                else -> COLOR_THANOS_SAND
            }
        }
    }

internal fun evaluateInfinityDriftLedSample(
    gx: Int,
    gy: Int,
    code: Byte,
    u: Float,
    dustT: Float,
    stage: Rect,
    targetX: Float,
    targetY: Float,
    spreadScale: Float,
): ThanosLedSample {
    val buf = FloatArray(10)
    fillInfinityDriftLedPose(gx, gy, code, u, dustT, stage, targetX, targetY, spreadScale, buf)
    return ThanosLedSample(
        x = buf[0],
        y = buf[1],
        startX = buf[2],
        startY = buf[3],
        zone = buf[4].toInt(),
        rotRad = buf[5],
        sizeScale = buf[6],
        aspect = buf[7],
        shardMix = buf[8],
        colorMix = buf[9],
    )
}

internal fun fillInfinityDriftLedPose(
    gx: Int,
    gy: Int,
    code: Byte,
    rawU: Float,
    dustT: Float,
    stage: Rect,
    targetX: Float,
    targetY: Float,
    spreadScale: Float,
    out: FloatArray,
) {
    val u = rawU.coerceIn(0f, 1f)
    val ci = code.toInt()
    val zone = thanosZoneForLed(gx, gy, code)
    val startIdx = V4_BODY_ZONE_OFFSET[zone]
    val count = V4_BODY_ZONE_OFFSET[zone + 1] - startIdx
    val pick = startIdx + (thanosHash01(gx, gy, ci, 1) * count).toInt().coerceIn(0, count - 1)
    val sxNorm = (V4_BODY_SILHOUETTE_XY[pick * 2] + (thanosHash01(gx, gy, ci, 2) - 0.5f) * 0.035f).coerceIn(0.10f, 0.90f)
    val syNorm = (V4_BODY_SILHOUETTE_XY[pick * 2 + 1] + (thanosHash01(gx, gy, ci, 3) - 0.5f) * 0.035f).coerceIn(0.08f, 0.92f)
    val sx = stage.left + sxNorm * stage.width
    val sy = stage.top + syNorm * stage.height

    val ang = atan2(syNorm - 0.48f, sxNorm - 0.50f) + (thanosHash01(gx, gy, ci, 4) - 0.5f) * 0.85f
    val sideFlip = if (thanosHash01(gx, gy, ci, 5) < 0.78f) 1f else -1f
    val sideSign = (if (sxNorm < 0.48f) -1f else 1f) * sideFlip
    val driftMag = 0.18f + thanosHash01(gx, gy, ci, 6) * 0.34f
    val swirlMag = 45f + thanosHash01(gx, gy, ci, 7) * 95f

    val burst = sin((u / 0.52f).coerceIn(0f, 1f) * (PI.toFloat() * 0.5f)) * (1f - thanosSmootherStep(0.32f, 1.0f, u))
    val cxv = infinityDriftCurlX(sxNorm + u * 0.6f, syNorm - u * 0.5f, dustT)
    val cyv = infinityDriftCurlY(sxNorm + u * 0.6f, syNorm - u * 0.5f, dustT)
    val outX = (cos(ang) * 95f * driftMag + cxv * 32f) * spreadScale
    val outY = (sin(ang) * 72f * driftMag + cyv * 28f) * spreadScale
    val ease = thanosSmootherStep(0.08f, 1.0f, u)
    val arcSin = sin(ease * PI.toFloat())
    val arcX = sideSign * arcSin * (54f + swirlMag * 0.55f) * spreadScale
    val zoneArcY = when (zone) {
        0 -> -36f
        2 -> 32f
        else -> -10f
    }
    val arcY = zoneArcY * arcSin * spreadScale

    val x = sx + (targetX - sx) * ease + outX * burst + arcX * (1f - ease * 0.35f)
    val y = sy + (targetY - sy) * ease + outY * burst + arcY

    val flakeAng = thanosHash01(gx, gy, ci, 8) * (2f * PI.toFloat())
    val flakeSpin = (thanosHash01(gx, gy, ci, 10) - 0.5f) * 9.0f
    val flakeAspect = 0.45f + thanosHash01(gx, gy, ci, 11) * 0.55f
    val sizeScale = 1.05f + thanosHash01(gx, gy, ci, 12) * 1.35f
    val shardMix = 1f - thanosSmootherStep(0.62f, 0.96f, u)
    val colorMix = thanosSmootherStep(0.58f, 0.90f, u)

    out[0] = x
    out[1] = y
    out[2] = sx
    out[3] = sy
    out[4] = zone.toFloat()
    out[5] = flakeAng + u * flakeSpin
    out[6] = sizeScale
    out[7] = flakeAspect
    out[8] = shardMix
    out[9] = colorMix
}

internal fun countActiveThanosAshFlakes(dustT: Float, frontPass: Boolean): Int {
    if (dustT <= 0f || dustT >= 2.14f) return 0
    var active = 0
    for (flake in THANOS_ASH_FLAKES) {
        if (flake.isFront != frontPass) continue
        val age = dustT - flake.birthSec
        if (age > 0f && age < flake.lifeSec) active++
    }
    return active
}

internal fun DrawScope.drawThanosEnvelopingAura(
    stage: Rect,
    snapAgeSec: Float,
    dustRelSec: Float?,
) {
    val dustT = dustRelSec ?: ((snapAgeSec - 0.14f).coerceAtLeast(0f) * 0.45f)
    if (dustT <= 0.005f || dustT >= 1.90f) return
    val auraAlpha = thanosSmootherStep(0f, 0.30f, dustT) * (1f - thanosSmootherStep(1.15f, 1.90f, dustT)) * 0.22f
    if (auraAlpha <= 0.005f) return
    val radius = (stage.width * 0.62f).coerceAtLeast(1f)
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to COLOR_THANOS_GOLD.copy(alpha = auraAlpha),
            0.58f to Color(0xFFE56B55).copy(alpha = auraAlpha * 0.35f),
            1.0f to Color.Transparent,
            center = stage.center,
            radius = radius,
        ),
        radius = radius,
        center = stage.center,
    )
}

internal fun DrawScope.drawThanosAmbientAshLayer(
    dustT: Float,
    stage: Rect,
    squareBounds: Rect,
    frontPass: Boolean,
    flakePath: Path,
) {
    if (dustT <= 0f || dustT >= 2.14f) return
    val globalFade = 1f - thanosSmootherStep(1.86f, 2.14f, dustT)
    if (globalFade <= 0.01f) return
    val spreadScale = min(stage.width / 248f, size.width / 360f).coerceAtLeast(0.75f)
    val grainScale = (size.width / 360f).coerceAtLeast(0.85f)
    val hasSquare = squareBounds.width > 1f
    val pad = squareBounds.width * 0.04f
    val inner = (squareBounds.width - pad * 2f).coerceAtLeast(1f)
    val depthScale = if (frontPass) 1.0f else 0.78f
    val baseAlpha = (if (frontPass) 0.88f else 0.54f) * globalFade

    for (flake in THANOS_ASH_FLAKES) {
        if (flake.isFront != frontPass) continue
        val age = dustT - flake.birthSec
        if (age <= 0f || age >= flake.lifeSec) continue
        val u = age / flake.lifeSec
        val fadeIn = thanosSmootherStep(0f, 0.12f, u)
        val fadeOut = 1f - thanosSmootherStep(0.65f, 1.0f, u)
        val alpha = fadeIn * fadeOut * baseAlpha
        if (alpha <= 0.015f) continue

        val sx0 = stage.left + flake.sx * stage.width
        val sy0 = stage.top + flake.sy * stage.height
        val cxv = infinityDriftCurlX(flake.sx + u * 0.5f, flake.sy - u * 0.4f, dustT)
        val cyv = infinityDriftCurlY(flake.sx + u * 0.5f, flake.sy - u * 0.4f, dustT)
        val driftT = thanosSmootherStep(0f, 0.85f, u)
        val wx = sx0 + (flake.driftX * 115f + cxv * 38f) * spreadScale * driftT
        val wy = sy0 + (flake.driftY * 105f + cyv * 34f) * spreadScale * driftT
        val x: Float
        val y: Float
        if (flake.pullToSquare && hasSquare) {
            val pull = thanosSmootherStep(0.30f, 0.96f, u)
            val tx = squareBounds.left + pad + flake.txNorm * inner
            val ty = squareBounds.top + pad + flake.tyNorm * inner
            val arcX = flake.sideSign * sin(pull * PI.toFloat()) * 58f * spreadScale
            x = wx + (tx - wx) * pull + arcX
            y = wy + (ty - wy) * pull
        } else {
            x = wx
            y = wy
        }

        val sizePx = flake.size * depthScale * (1f - u * 0.28f) * grainScale
        drawThanosAshFlake(
            path = flakePath,
            x = x,
            y = y,
            sizePx = sizePx,
            rotRad = flake.rot + age * flake.spin,
            aspect = flake.aspect,
            color = flake.color,
            alpha = alpha,
            glow = flake.isEmber,
        )
    }
}

internal fun DrawScope.drawThanosLedFlightFlake(
    path: Path,
    x: Float,
    y: Float,
    sizePx: Float,
    rotRad: Float,
    aspect: Float,
    shardMix: Float,
    colorMix: Float,
    moteColor: Color,
    ledColor: Color,
    dotRadiusPx: Float,
) {
    val color = lerp(moteColor, ledColor, colorMix)
    if (shardMix > 0.15f) {
        val sz = dotRadiusPx + (sizePx - dotRadiusPx) * shardMix
        drawThanosAshFlake(
            path = path,
            x = x,
            y = y,
            sizePx = sz,
            rotRad = rotRad,
            aspect = aspect,
            color = color,
            alpha = 0.95f,
            glow = true,
        )
    } else {
        drawCircle(
            color = color.copy(alpha = 0.30f),
            radius = dotRadiusPx * 1.95f,
            center = Offset(x, y),
        )
        drawCircle(
            color = color.copy(alpha = 0.98f),
            radius = dotRadiusPx,
            center = Offset(x, y),
        )
    }
}

private fun DrawScope.drawThanosAshFlake(
    path: Path,
    x: Float,
    y: Float,
    sizePx: Float,
    rotRad: Float,
    aspect: Float,
    color: Color,
    alpha: Float,
    glow: Boolean,
) {
    if (alpha <= 0.015f || sizePx <= 0.2f) return
    if (glow) {
        drawCircle(
            color = color.copy(alpha = alpha * 0.16f),
            radius = sizePx * 1.55f,
            center = Offset(x, y),
        )
    }
    val c = cos(rotRad)
    val s = sin(rotRad)
    val w = sizePx * 1.15f
    val h = sizePx * aspect
    val x0 = -w
    val y0 = -h * 0.3f
    val x1 = w * 0.25f
    val y1 = -h
    val x2 = w
    val y2 = h * 0.35f
    val x3 = -w * 0.35f
    val y3 = h
    path.rewind()
    path.moveTo(x + x0 * c - y0 * s, y + x0 * s + y0 * c)
    path.lineTo(x + x1 * c - y1 * s, y + x1 * s + y1 * c)
    path.lineTo(x + x2 * c - y2 * s, y + x2 * s + y2 * c)
    path.lineTo(x + x3 * c - y3 * s, y + x3 * s + y3 * c)
    path.close()
    drawPath(path = path, color = color.copy(alpha = alpha))
}

data class ThanosAssemblyPixel(
    val gx: Int,
    val gy: Int,
    val code: Byte,
    val launchSec: Float,
    val flightDur: Float,
) {
    val landSec: Float get() = launchSec + flightDur

    fun isInFlight(elapsedSec: Float): Boolean = elapsedSec >= launchSec && elapsedSec < landSec

    fun isLanded(elapsedSec: Float): Boolean = elapsedSec >= landSec

    fun flightFraction(elapsedSec: Float): Float = ((elapsedSec - launchSec) / flightDur).coerceIn(0f, 1f)

    fun flashProgress(elapsedSec: Float): Float = ((elapsedSec - landSec) / 0.28f).coerceIn(0f, 1f)
}

internal fun buildThanosAssemblyPlan(frame: ByteArray): List<ThanosAssemblyPixel> {
    val n = GooseKingFrames.SIZE
    if (frame.size < n * n) return emptyList()
    val out = ArrayList<ThanosAssemblyPixel>(180)
    for (gy in 0 until n) {
        val row = gy * n
        for (gx in 0 until n) {
            val code = frame[row + gx]
            if (code == GooseKingFrames.OFF) continue
            val hash = thanosHash01(gx, gy, code.toInt(), 21)
            val jitter = thanosHash01(gx, gy, code.toInt(), 22)
            val wave = ((((n - 1 - gy).toFloat() / (n - 1)) * 0.62f + (gx.toFloat() / (n - 1)) * 0.38f)).coerceIn(0f, 1f)
            val flightDur = 0.68f + hash * 0.30f
            val rawLaunch = 0.80f + wave * 0.56f + jitter * 0.22f
            val launchSec = min(rawLaunch, 2.48f - flightDur).coerceAtLeast(0.82f)
            out +=
                ThanosAssemblyPixel(
                    gx = gx,
                    gy = gy,
                    code = code,
                    launchSec = launchSec,
                    flightDur = flightDur,
                )
        }
    }
    return out
}
