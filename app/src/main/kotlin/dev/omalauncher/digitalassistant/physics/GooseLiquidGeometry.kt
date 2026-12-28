package dev.omalauncher.digitalassistant.physics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

data class PointF2(
    val x: Float,
    val y: Float,
) {
    internal fun toward(other: PointF2, progress: Float) =
        PointF2(x + (other.x - x) * progress, y + (other.y - y) * progress)
}

data class RectF2(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

data class ScreenCornerRadii(
    val topLeft: Float,
    val topRight: Float,
    val bottomRight: Float,
    val bottomLeft: Float,
) {
    companion object {
        fun uniform(radiusPx: Float): ScreenCornerRadii {
            val r = radiusPx.coerceAtLeast(0f)
            return ScreenCornerRadii(r, r, r, r)
        }
    }
}

data class NeckSample(
    val x: Float,
    val y: Float,
    val nx: Float,
    val ny: Float,
    val u: Float,
    val widthScale: Float = 1f,
)

data class UnifiedDropGeometry(
    val ops: List<ContourOp>,
    val p0: PointF2,
    val p1: PointF2,
    val p2: PointF2,
    val p3: PointF2,
    val stretchNorm: Float,
)

sealed interface ContourOp {
    data class Move(val p: PointF2) : ContourOp
    data class Line(val p: PointF2) : ContourOp
    data class Cubic(val c1: PointF2, val c2: PointF2, val end: PointF2) : ContourOp
    data object Close : ContourOp
}

object GooseLiquidGeometry {
    private const val CIRCLE_KAPPA = 0.55228475f
    private const val FILLET_KAPPA = 0.62f
    const val SIDE_IDLE_DEPTH_DP = 65f
    const val SIDE_IDLE_SPAN_DP = 84f
    const val SIDE_IDLE_REACH_DP = 30f
    const val SIDE_IDLE_CELL_DP = 3.85f
    const val SIDE_HEAD_LIFT_DP = 5f
    const val SIDE_POCKET_WIDTH_DP = 276f
    const val SIDE_POCKET_HEIGHT_DP = 108f

    fun raisedCosineSquared(u: Float): Float {
        if (u <= -1f || u >= 1f) return 0f
        val c = 0.5f + 0.5f * cos(u * PI).toFloat()
        return c * c
    }

    fun sideReach(sleep: Float) = SIDE_IDLE_REACH_DP - 13f * sleep

    fun sideDepth(sleep: Float) = SIDE_IDLE_DEPTH_DP - 13f * sleep

    fun sideCushionEnvelope(u: Float): Float {
        if (u <= -1f || u >= 1f) return 0f
        val c = cos(u * PI * 0.5).toFloat().coerceAtLeast(0f)
        return c.pow(2.2f)
    }

    private fun evalCubicPoint(
        p0: PointF2,
        p1: PointF2,
        p2: PointF2,
        p3: PointF2,
        u: Float,
    ): PointF2 {
        val m = 1f - u
        val m2 = m * m
        val u2 = u * u
        return PointF2(
            x = m2 * m * p0.x + 3f * m2 * u * p1.x + 3f * m * u2 * p2.x + u2 * u * p3.x,
            y = m2 * m * p0.y + 3f * m2 * u * p1.y + 3f * m * u2 * p2.y + u2 * u * p3.y,
        )
    }

    private fun resamplePolylineUniform(
        dense: List<PointF2>,
        count: Int,
    ): Array<PointF2> {
        val n = count.coerceAtLeast(2)
        if (dense.size < 2) {
            val pt = dense.firstOrNull() ?: PointF2(0f, 0f)
            return Array(n + 1) { pt }
        }
        val acc = FloatArray(dense.size)
        for (i in 1 until dense.size) {
            val dx = (dense[i].x - dense[i - 1].x).toDouble()
            val dy = (dense[i].y - dense[i - 1].y).toDouble()
            acc[i] = acc[i - 1] + hypot(dx, dy).toFloat()
        }
        val total = acc[acc.lastIndex].coerceAtLeast(1e-4f)
        var j = 0
        return Array(n + 1) { i ->
            val target = (i.toFloat() / n) * total
            while (j < acc.lastIndex - 1 && acc[j + 1] < target) j++
            val segLen = (acc[j + 1] - acc[j]).coerceAtLeast(1e-5f)
            val a = ((target - acc[j]) / segLen).coerceIn(0f, 1f)
            PointF2(
                x = dense[j].x + (dense[j + 1].x - dense[j].x) * a,
                y = dense[j].y + (dense[j + 1].y - dense[j].y) * a,
            )
        }
    }

    private fun sampleSidePocketUniform(
        width: Float,
        side: PerimeterWall,
        centerY: Float,
        pocketWidth: Float,
        pocketHeight: Float,
        fillet: Float,
        steps: Int,
    ): Array<PointF2> {
        val r = min(fillet, min(pocketHeight * 0.5f, pocketWidth * 0.48f)).coerceAtLeast(4f)
        val yTop = centerY - pocketHeight * 0.5f
        val yBot = centerY + pocketHeight * 0.5f
        val reachF = min(fillet, max(12f, pocketWidth - r))
        val isRight = side == PerimeterWall.Right
        val edgeX = if (isRight) width + 0.5f else -0.5f
        val sign = if (isRight) -1f else 1f
        val innerX = edgeX + sign * pocketWidth
        val capX = innerX - sign * r
        val joinX = edgeX + sign * reachF
        val fk = FILLET_KAPPA
        val k = CIRCLE_KAPPA

        val dense = ArrayList<PointF2>(136)
        fun addCubic(p0: PointF2, p1: PointF2, p2: PointF2, p3: PointF2, sub: Int = 24) {
            for (i in 0 until sub) {
                dense.add(evalCubicPoint(p0, p1, p2, p3, i.toFloat() / sub))
            }
        }
        fun addLine(p0: PointF2, p1: PointF2, sub: Int = 12) {
            for (i in 0 until sub) {
                val u = i.toFloat() / sub
                dense.add(PointF2(p0.x + (p1.x - p0.x) * u, p0.y + (p1.y - p0.y) * u))
            }
        }

        addCubic(
            PointF2(edgeX, yTop - fillet),
            PointF2(edgeX, yTop - fillet * (1f - fk)),
            PointF2(edgeX + sign * reachF * (1f - fk), yTop),
            PointF2(joinX, yTop),
        )
        addLine(PointF2(joinX, yTop), PointF2(capX, yTop))
        addCubic(
            PointF2(capX, yTop),
            PointF2(capX + sign * r * k, yTop),
            PointF2(innerX, yTop + r * (1f - k)),
            PointF2(innerX, yTop + r),
        )
        addLine(PointF2(innerX, yTop + r), PointF2(innerX, yBot - r))
        addCubic(
            PointF2(innerX, yBot - r),
            PointF2(innerX, yBot - r * (1f - k)),
            PointF2(capX + sign * r * k, yBot),
            PointF2(capX, yBot),
        )
        addLine(PointF2(capX, yBot), PointF2(joinX, yBot))
        addCubic(
            PointF2(joinX, yBot),
            PointF2(edgeX + sign * reachF * (1f - fk), yBot),
            PointF2(edgeX, yBot + fillet * (1f - fk)),
            PointF2(edgeX, yBot + fillet),
        )
        dense.add(PointF2(edgeX, yBot + fillet))
        return resamplePolylineUniform(dense, steps)
    }

    fun buildCoilPocket(
        width: Float,
        side: PerimeterWall,
        centerY: Float,
        pocketWidth: Float,
        pocketHeight: Float,
        railWidth: Float,
        cardHeight: Float,
        cardOffset: Float,
        density: Float,
    ): List<ContourOp> {
        val half = pocketHeight * .5f
        val radius = minOf(36f * density, half * .45f, railWidth * .4f)
        val shoulder = ((pocketHeight - cardHeight - 2f * abs(cardOffset)) * .5f - radius).coerceIn(0f, radius)
        val fold = (shoulder / radius.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val neck = pocketWidth - max(0f, pocketWidth - railWidth) * fold
        val r = minOf((pocketWidth - neck) * .5f, 25f * density, shoulder)
        val join = minOf(38f * density, neck * .45f)
        val top = cardOffset - cardHeight * .5f
        val bottom = cardOffset + cardHeight * .5f
        fun p(x: Float, y: Float) = PointF2(if (side == PerimeterWall.Right) width - x else x, centerY + y)
        val ops = ArrayList<ContourOp>(20)
        fun line(x: Float, y: Float) { ops.add(ContourOp.Line(p(x, y))) }
        fun arc(x: Float, y: Float, toX: Float, toY: Float, vertical: Boolean) {
            val a = (toX - x) * CIRCLE_KAPPA
            val b = (toY - y) * CIRCLE_KAPPA
            val first = if (vertical) p(x, y + b) else p(x + a, y)
            val last = if (vertical) p(toX - a, toY) else p(toX, toY - b)
            ops.add(ContourOp.Cubic(first, last, p(toX, toY)))
        }
        ops.add(ContourOp.Move(p(-3f * density, -half - join)))
        line(0f, -half - join)
        arc(0f, -half - join, join, -half, true)
        line(neck - radius, -half)
        arc(neck - radius, -half, neck, -half + radius, false)
        if (r > .5f) {
            line(neck, top - r)
            arc(neck, top - r, neck + r, top, true)
            line(pocketWidth - r, top)
            arc(pocketWidth - r, top, pocketWidth, top + r, false)
            line(pocketWidth, bottom - r)
            arc(pocketWidth, bottom - r, pocketWidth - r, bottom, true)
            line(neck + r, bottom)
            arc(neck + r, bottom, neck, bottom + r, false)
        }
        line(neck, half - radius)
        arc(neck, half - radius, neck - radius, half, true)
        line(join, half)
        arc(join, half, 0f, half + join, false)
        line(-3f * density, half + join)
        ops.add(ContourOp.Close)
        return ops
    }

    fun buildSeamlessSideMorph(
        width: Float,
        side: PerimeterWall,
        centerY: Float,
        morph: Float,
        depthIdle: Float,
        spanIdle: Float,
        pocketWidth: Float,
        pocketHeight: Float,
        density: Float,
        active: Boolean = false,
        timeSec: Float = 0f,
        impactWave: Float = 0f,
        steps: Int = 84,
        fromDrop: UnifiedDropGeometry? = null,
        arrival: Float = 1f,
    ): List<ContourOp> {
        if (fromDrop != null && arrival <= 0f) return fromDrop.ops
        val m = morph.coerceIn(0f, 1f)
        val d = density.coerceAtLeast(1f)
        val isRight = side == PerimeterWall.Right
        val outerX = if (isRight) width + 4f * d else -4f * d
        val edgeX = if (isRight) width + 0.5f else -0.5f
        val sign = if (isRight) -1f else 1f

        fun cushionPoints(): Array<PointF2> {
            val rawCount = steps * 2
            val cushionRaw = ArrayList<PointF2>(rawCount + 1)
            for (i in 0..rawCount) {
                val u = (i.toFloat() / rawCount) * 2f - 1f
                val y = centerY + u * spanIdle
                val env = sideCushionEnvelope(u)
                val imp = impactWave * sin(u * u * 7.5f - timeSec * 14f) * env * (1f - u * u * 0.45f)
                val rip = if (active) sin(y * 0.06f / d - timeSec * 5.2f) * 1.2f * d * env else 0f
                val offset = max(0f, depthIdle * env + rip + imp)
                cushionRaw.add(PointF2(edgeX + sign * offset, y))
            }
            return resamplePolylineUniform(cushionRaw, steps)
        }

        val finalPts = if (m > 0.001f) {
            val pw = depthIdle + (pocketWidth - depthIdle) * m
            val basePh = depthIdle * 1.50f
            val ph = basePh + (pocketHeight - basePh) * m
            val fillet = (38f - 4f * m) * d
            val pocketPts = sampleSidePocketUniform(
                width = width,
                side = side,
                centerY = centerY,
                pocketWidth = pw,
                pocketHeight = ph,
                fillet = fillet,
                steps = steps,
            )
            if (m >= 0.32f) {
                pocketPts
            } else {
                val cushionPts = cushionPoints()
                val bRaw = m / 0.32f
                val blend = bRaw * bRaw * (3f - 2f * bRaw)
                Array(steps + 1) { i ->
                    PointF2(
                        x = cushionPts[i].x + (pocketPts[i].x - cushionPts[i].x) * blend,
                        y = cushionPts[i].y + (pocketPts[i].y - cushionPts[i].y) * blend,
                    )
                }
            }
        } else {
            cushionPoints()
        }

        if (fromDrop != null && arrival < 1f) {
            val arc = sampleDropEdge(fromDrop, steps)
            for (i in finalPts.indices) finalPts[i] = arc[i].toward(finalPts[i], arrival)
        }
        val ops = ArrayList<ContourOp>(steps + 5)
        ops.add(ContourOp.Move(PointF2(outerX, finalPts[0].y)))
        ops.add(ContourOp.Line(finalPts[0]))
        for (i in 1 until finalPts.size) {
            ops.add(ContourOp.Line(finalPts[i]))
        }
        ops.add(ContourOp.Line(PointF2(outerX, finalPts[finalPts.lastIndex].y)))
        ops.add(ContourOp.Close)
        return ops
    }

    fun buildSmoothSideWave(
        width: Float,
        side: PerimeterWall,
        centerY: Float,
        depth: Float,
        halfSpan: Float,
        timeSec: Float,
        active: Boolean,
        impactWave: Float = 0f,
        steps: Int = 60,
    ): List<ContourOp> {
        val ops = ArrayList<ContourOp>(steps + 5)
        val y0 = centerY - halfSpan
        val y1 = centerY + halfSpan
        val isRight = side == PerimeterWall.Right
        val outerX = if (isRight) width + 3f else -3f
        val edgeX = if (isRight) width + 0.2f else -0.2f
        val inwardSign = if (isRight) -1f else 1f

        ops.add(ContourOp.Move(PointF2(outerX, y0)))
        ops.add(ContourOp.Line(PointF2(edgeX, y0)))
        for (i in 0..steps) {
            val u = (i.toFloat() / steps) * 2f - 1f
            val y = centerY + u * halfSpan
            val env = raisedCosineSquared(u)
            val imp = impactWave * sin(u * u * 7.5f - timeSec * 14f) * env * (1f - u * u * 0.45f)
            val rip = if (active) sin(y * 0.11f - timeSec * 9f) * 1.45f * env else 0f
            val offset = max(0f, depth * env + rip + imp)
            ops.add(ContourOp.Line(PointF2(edgeX + inwardSign * offset, y)))
        }
        ops.add(ContourOp.Line(PointF2(outerX, y1)))
        ops.add(ContourOp.Close)
        return ops
    }

    fun buildSmoothBottomWave(
        height: Float,
        centerX: Float,
        depth: Float,
        halfSpan: Float,
        timeSec: Float,
        active: Boolean,
        impactWave: Float = 0f,
        steps: Int = 64,
    ): List<ContourOp> {
        val ops = ArrayList<ContourOp>(steps + 5)
        val x0 = centerX - halfSpan
        val x1 = centerX + halfSpan
        ops.add(ContourOp.Move(PointF2(x0, height + 3f)))
        ops.add(ContourOp.Line(PointF2(x0, height + 0.2f)))
        for (i in 0..steps) {
            val u = (i.toFloat() / steps) * 2f - 1f
            val x = centerX + u * halfSpan
            val env = raisedCosineSquared(u)
            val imp = impactWave * sin(u * u * 7.5f - timeSec * 14f) * env * (1f - u * u * 0.45f)
            val rip = if (active) sin(x * 0.10f - timeSec * 9f) * 1.4f * env else 0f
            val offset = max(0f, depth * env + rip + imp)
            ops.add(ContourOp.Line(PointF2(x, height + 0.2f - offset)))
        }
        ops.add(ContourOp.Line(PointF2(x1, height + 3f)))
        ops.add(ContourOp.Close)
        return ops
    }

    fun buildBottomBlackSpace(
        width: Float,
        height: Float,
        gooseX: Float,
        barHeight: Float,
        scale: Float,
        timeSec: Float,
        voiceLevel: Float,
        active: Boolean,
        impactWave: Float = 0f,
        steps: Int = 64,
        catchSec: Float = 1f,
        catchStrength: Float = 0f,
        activity: Float = if (active) 1f else 0f,
        fromDrop: UnifiedDropGeometry? = null,
        arrival: Float = 1f,
    ): List<ContourOp> {
        if (fromDrop != null && arrival <= 0f) return fromDrop.ops
        val arc = if (fromDrop != null && arrival < 1f) sampleDropEdge(fromDrop, steps, horizontal = true) else null
        val peak = arc?.indices?.minByOrNull { arc[it].y }?.coerceIn(1, steps - 1) ?: 0
        val ops = ArrayList<ContourOp>(steps + 4)
        ops.add(ContourOp.Move(PointF2(-4f, height + 4f)))
        val crest = PrilivMotion.progress(catchSec)
        val center = gooseX + (width * 0.92f - gooseX) * crest
        val lift = sin(crest * PI.toFloat()).coerceAtLeast(0f) * catchStrength * 8.5f * scale
        val sigma = max(width * 0.145f, 38f * scale)
        val domeHeight = 9.5f * scale
        val invScale = 1f / scale.coerceAtLeast(1f)
        for (i in 0..steps) {
            val x = when {
                arc == null -> (i.toFloat() / steps) * width
                i <= peak -> gooseX * i / peak
                else -> gooseX + (width - gooseX) * (i - peak) / (steps - peak)
            }
            val d = (x - gooseX) / sigma
            val env = exp(-(d * d))
            val distance = (x - center) / sigma
            val wave = if (lift > 0f) lift * (1f - 2f * distance * distance) * exp(-distance * distance) else 0f
            val dome = env * domeHeight + wave
            val imp = if (abs(impactWave) < 0.01f) 0f else impactWave * sin(d * d * 3.5f - timeSec * 14f) * exp(-d * d * 0.35f)
            val u = x * invScale
            val drift = 2.65f * sin(u * 0.034f - timeSec * 1.32f) + 1.35f * cos(u * 0.052f + timeSec * 0.81f)
            val live = sin(u * 0.026f - timeSec * 2.4f) * (1.8f + 1.2f * voiceLevel) +
                cos(u * 0.048f + timeSec * 1.6f)
            val rip = (drift + (live - drift) * activity) * scale
            val point = PointF2(x, height - max(2f, barHeight + dome + rip + imp))
            ops.add(ContourOp.Line(arc?.get(i)?.toward(point, arrival) ?: point))
        }
        ops.add(ContourOp.Line(PointF2(width + 4f, height + 4f)))
        ops.add(ContourOp.Close)
        return ops
    }

    fun buildUnifiedSidePocket(
        width: Float,
        side: PerimeterWall,
        centerY: Float,
        pocketWidth: Float,
        pocketHeight: Float,
        fillet: Float,
    ): List<ContourOp> {
        val r = min(pocketHeight * 0.5f, pocketWidth * 0.48f).coerceAtLeast(4f)
        val yTop = centerY - r
        val yBot = centerY + r
        val f = max(8f, min(fillet, max(8f, pocketWidth - r - 2f)))
        val k = CIRCLE_KAPPA
        val fk = FILLET_KAPPA

        return if (side == PerimeterWall.Right) {
            val innerX = width - pocketWidth
            val capX = innerX + r
            listOf(
                ContourOp.Move(PointF2(width + 3f, yTop - f)),
                ContourOp.Line(PointF2(width + 0.2f, yTop - f)),
                ContourOp.Cubic(
                    PointF2(width + 0.2f, yTop - f * (1f - fk)),
                    PointF2(width - f * (1f - fk), yTop),
                    PointF2(width - f, yTop),
                ),
                ContourOp.Line(PointF2(capX, yTop)),
                ContourOp.Cubic(
                    PointF2(capX - r * k, yTop),
                    PointF2(innerX, centerY - r * k),
                    PointF2(innerX, centerY),
                ),
                ContourOp.Cubic(
                    PointF2(innerX, centerY + r * k),
                    PointF2(capX - r * k, yBot),
                    PointF2(capX, yBot),
                ),
                ContourOp.Line(PointF2(width - f, yBot)),
                ContourOp.Cubic(
                    PointF2(width - f * (1f - fk), yBot),
                    PointF2(width + 0.2f, yBot + f * (1f - fk)),
                    PointF2(width + 0.2f, yBot + f),
                ),
                ContourOp.Line(PointF2(width + 3f, yBot + f)),
                ContourOp.Close,
            )
        } else {
            val innerX = pocketWidth
            val capX = innerX - r
            listOf(
                ContourOp.Move(PointF2(-3f, yTop - f)),
                ContourOp.Line(PointF2(-0.2f, yTop - f)),
                ContourOp.Cubic(
                    PointF2(-0.2f, yTop - f * (1f - fk)),
                    PointF2(f * (1f - fk), yTop),
                    PointF2(f, yTop),
                ),
                ContourOp.Line(PointF2(capX, yTop)),
                ContourOp.Cubic(
                    PointF2(capX + r * k, yTop),
                    PointF2(innerX, centerY - r * k),
                    PointF2(innerX, centerY),
                ),
                ContourOp.Cubic(
                    PointF2(innerX, centerY + r * k),
                    PointF2(capX + r * k, yBot),
                    PointF2(capX, yBot),
                ),
                ContourOp.Line(PointF2(f, yBot)),
                ContourOp.Cubic(
                    PointF2(f * (1f - fk), yBot),
                    PointF2(-0.2f, yBot + f * (1f - fk)),
                    PointF2(-0.2f, yBot + f),
                ),
                ContourOp.Line(PointF2(-3f, yBot + f)),
                ContourOp.Close,
            )
        }
    }

    fun buildLiquidSNeck(
        root: PerimeterSample,
        headX: Float,
        headY: Float,
        velocityX: Float,
        velocityY: Float,
        midLagX: Float,
        midLagY: Float,
        scale: Float,
    ): List<ContourOp> {
        val ax = root.x
        val ay = root.y
        val nx = root.nx
        val ny = root.ny
        val tx = root.tx
        val ty = root.ty
        val dx = headX - ax
        val dy = headY - ay
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
        val ux = dx / dist
        val uy = dy / dist
        var px = -uy
        var py = ux
        if (px * tx + py * ty < 0f) {
            px = -px
            py = -py
        }

        val speed = hypot(velocityX.toDouble(), velocityY.toDouble()).toFloat()
        val stretchAmt = min(0.18f, speed * 0.00024f + max(0f, dist - 80f * scale) * 0.0005f)
        val tipHalf = 17.5f * scale * (1f - stretchAmt * 0.42f)
        val tipExt = tipHalf * (1.18f + stretchAmt * 1.25f)
        val baseHalf = min(64f * scale, (46f + max(0f, 50f - dist / scale) * 0.28f) * scale)
        val midHalf = max(9.5f * scale, min(16.5f * scale, (17.5f - (dist / scale) * 0.022f) * scale))

        val bx1 = ax - tx * baseHalf
        val by1 = ay - ty * baseHalf
        val bx2 = ax + tx * baseHalf
        val by2 = ay + ty * baseHalf
        val ox1 = bx1 - nx * 4f
        val oy1 = by1 - ny * 4f
        val ox2 = bx2 - nx * 4f
        val oy2 = by2 - ny * 4f

        val hx1 = headX - px * tipHalf
        val hy1 = headY - py * tipHalf
        val hx2 = headX + px * tipHalf
        val hy2 = headY + py * tipHalf
        val cap1 = PointF2(hx1 + ux * tipExt, hy1 + uy * tipExt)
        val cap2 = PointF2(hx2 + ux * tipExt, hy2 + uy * tipExt)

        val baseTan = baseHalf * 0.64f
        val c1 = PointF2(ax - tx * (baseHalf - baseTan), ay - ty * (baseHalf - baseTan))
        val c4 = PointF2(ax + tx * (baseHalf - baseTan), ay + ty * (baseHalf - baseTan))

        val pullBack = min(dist * 0.46f, 72f * scale)
        val c2 = PointF2(headX - ux * pullBack - px * midHalf + midLagX, headY - uy * pullBack - py * midHalf + midLagY)
        val c3 = PointF2(headX - ux * pullBack + px * midHalf + midLagX, headY - uy * pullBack + py * midHalf + midLagY)

        return listOf(
            ContourOp.Move(PointF2(ox1, oy1)),
            ContourOp.Line(PointF2(bx1, by1)),
            ContourOp.Cubic(c1, c2, PointF2(hx1, hy1)),
            ContourOp.Cubic(cap1, cap2, PointF2(hx2, hy2)),
            ContourOp.Cubic(c3, c4, PointF2(bx2, by2)),
            ContourOp.Line(PointF2(ox2, oy2)),
            ContourOp.Close,
        )
    }

    fun sampleRoundedPerimeterC1(
        u: Float,
        width: Float,
        height: Float,
        corners: ScreenCornerRadii,
        inset: Float,
    ): PointF2 {
        val maxCorner = min(width, height) * 0.45f
        val rTL = corners.topLeft.coerceIn(0f, maxCorner)
        val rTR = corners.topRight.coerceIn(0f, maxCorner)
        val rBR = corners.bottomRight.coerceIn(0f, maxCorner)
        val rBL = corners.bottomLeft.coerceIn(0f, maxCorner)

        val topLen = (width - rTL - rTR).coerceAtLeast(0f)
        val rightLen = (height - rTR - rBR).coerceAtLeast(0f)
        val botLen = (width - rBR - rBL).coerceAtLeast(0f)
        val leftLen = (height - rBL - rTL).coerceAtLeast(0f)
        val halfPi = (PI * 0.5).toFloat()
        val arcTR = halfPi * rTR
        val arcBR = halfPi * rBR
        val arcBL = halfPi * rBL
        val arcTL = halfPi * rTL
        val total = (topLen + arcTR + rightLen + arcBR + botLen + arcBL + leftLen + arcTL).coerceAtLeast(1f)

        var s = (((u % 1f) + 1f) % 1f) * total
        val bx: Float
        val by: Float
        val nx: Float
        val ny: Float
        when {
            s < topLen -> {
                bx = rTL + s
                by = 0f
                nx = 0f
                ny = 1f
            }
            s < topLen + arcTR -> {
                val f = if (arcTR > 1e-4f) (s - topLen) / arcTR else 0f
                val a = -halfPi + f * halfPi
                bx = (width - rTR) + cos(a) * rTR
                by = rTR + sin(a) * rTR
                nx = -cos(a)
                ny = -sin(a)
            }
            s < topLen + arcTR + rightLen -> {
                val ds = s - topLen - arcTR
                bx = width
                by = rTR + ds
                nx = -1f
                ny = 0f
            }
            s < topLen + arcTR + rightLen + arcBR -> {
                val f = if (arcBR > 1e-4f) (s - topLen - arcTR - rightLen) / arcBR else 0f
                val a = f * halfPi
                bx = (width - rBR) + cos(a) * rBR
                by = (height - rBR) + sin(a) * rBR
                nx = -cos(a)
                ny = -sin(a)
            }
            s < topLen + arcTR + rightLen + arcBR + botLen -> {
                val ds = s - topLen - arcTR - rightLen - arcBR
                bx = (width - rBR) - ds
                by = height
                nx = 0f
                ny = -1f
            }
            s < topLen + arcTR + rightLen + arcBR + botLen + arcBL -> {
                val f = if (arcBL > 1e-4f) (s - topLen - arcTR - rightLen - arcBR - botLen) / arcBL else 0f
                val a = halfPi + f * halfPi
                bx = rBL + cos(a) * rBL
                by = (height - rBL) + sin(a) * rBL
                nx = -cos(a)
                ny = -sin(a)
            }
            s < topLen + arcTR + rightLen + arcBR + botLen + arcBL + leftLen -> {
                val ds = s - topLen - arcTR - rightLen - arcBR - botLen - arcBL
                bx = 0f
                by = (height - rBL) - ds
                nx = 1f
                ny = 0f
            }
            else -> {
                val rem = (s - topLen - arcTR - rightLen - arcBR - botLen - arcBL - leftLen).coerceAtLeast(0f)
                val f = if (arcTL > 1e-4f) (rem / arcTL).coerceIn(0f, 1f) else 0f
                val a = PI.toFloat() + f * halfPi
                bx = rTL + cos(a) * rTL
                by = rTL + sin(a) * rTL
                nx = -cos(a)
                ny = -sin(a)
            }
        }
        return PointF2(bx + nx * inset, by + ny * inset)
    }

    internal fun waveSteps(powerSaver: Boolean) = if (powerSaver) 112 else 168

    fun computeLocalAnchorInsets(
        width: Float,
        height: Float,
        corners: ScreenCornerRadii,
        focusU: Float,
        intensity: Float,
        pullEnergy: Float,
        wavePhase: Float,
        density: Float,
        ripple: ActivationRipple? = null,
        steps: Int = waveSteps(false),
        drag: Float = 0f,
    ): FloatArray {
        val raw = FloatArray(steps)
        val rippleActive = ripple?.active == true
        if (width <= 2f || height <= 2f) return raw
        if (intensity <= 0.01f && !rippleActive) return raw

        val d = density.coerceAtLeast(1f)
        val perimLen = PerimeterTrack.length(width, height)
        val minPosCorner = listOf(corners.topLeft, corners.topRight, corners.bottomRight, corners.bottomLeft)
            .filter { it > 0f }
            .minOrNull()
        val maxInsetByCorner = if (minPosCorner != null) minPosCorner * 0.56f else width * 0.082f
        val maxInset = min(maxInsetByCorner, min(width, height) * 0.082f).coerceAtLeast(4f * d)
        val scaleW = (width / (190f * d)).coerceIn(0.8f, 2.6f) * d
        val heightMul = 1f + pullEnergy.coerceIn(0f, 1.5f) * 0.65f
        val dragMix = drag.coerceIn(0f, 1f)
        val cycles = (perimLen / (212f * d)).roundToInt().coerceIn(5, 14)
        val phaseScale = (PI * 2.0 * cycles).toFloat()
        val fU = ((focusU % 1f) + 1f) % 1f

        for (i in 0 until steps) {
            val u = i.toFloat() / steps
            val rawDu = abs(u - fU)
            val du = min(rawDu, 1f - rawDu)
            val localEnv = exp(-((du / 0.20f) * (du / 0.20f)))
            val localWave = if (intensity > 0.01f && localEnv > 0.002f) {
                val w1 = (0.5f + 0.5f * sin(du * 22f - wavePhase * 2.8f)) * 5.2f * scaleW
                val w2 = (0.5f + 0.5f * cos(du * 13f + wavePhase * 1.9f)) * 2.8f * scaleW
                localEnv * (2.2f * scaleW + (w1 + w2) * heightMul) * intensity
            } else {
                0f
            }
            val rip = if (rippleActive) ripple.displacementAt(u * perimLen, perimLen) * (0.25f + 0.75f * localEnv) else 0f
            val moving = if (dragMix > 0.001f) {
                val along = (u * perimLen) % (width + height)
                val side = (min(along - width, width + height - along) / (52f * d)).coerceIn(0f, 1f)
                val crest = 0.5f + 0.5f * cos(u * phaseScale - wavePhase * 3.8f)
                val horizontal = d * (0.75f + 4.3f * crest * crest)
                val vertical = d * (1.5f + (10f + 5.2f * heightMul) * crest * crest) + localWave * 0.38f
                horizontal + (vertical - horizontal) * side * side * (3f - 2f * side)
            } else {
                localWave
            }
            raw[i] = (localWave + (moving - localWave) * dragMix + rip).coerceIn(0f, maxInset)
        }

        var cur = raw
        var nxt = FloatArray(steps)
        val resolution = steps.toFloat() / waveSteps(false)
        val passes = (3f * resolution * resolution).roundToInt().coerceIn(1, 3)
        repeat(passes) {
            for (i in 0 until steps) {
                val m2 = cur[(i - 2 + steps) % steps]
                val m1 = cur[(i - 1 + steps) % steps]
                val c0 = cur[i]
                val p1 = cur[(i + 1) % steps]
                val p2 = cur[(i + 2) % steps]
                nxt[i] = (m2 + 2f * m1 + 4f * c0 + 2f * p1 + p2) * 0.1f
            }
            val previous = cur
            cur = nxt
            nxt = previous
        }
        return cur
    }

    fun buildLocalLiquidAnchorPerimeter(
        width: Float,
        height: Float,
        corners: ScreenCornerRadii,
        focusU: Float,
        intensity: Float,
        pullEnergy: Float,
        wavePhase: Float,
        density: Float,
        ripple: ActivationRipple? = null,
        steps: Int = waveSteps(false),
        drag: Float = 0f,
    ): List<ContourOp> {
        val rippleActive = ripple?.active == true
        if (width <= 2f || height <= 2f) return emptyList()
        if (intensity <= 0.01f && !rippleActive) return emptyList()

        val insets = computeLocalAnchorInsets(
            width = width,
            height = height,
            corners = corners,
            focusU = focusU,
            intensity = intensity,
            pullEnergy = pullEnergy,
            wavePhase = wavePhase,
            density = density,
            ripple = ripple,
            steps = steps,
            drag = drag,
        )
        var peak = 0f
        for (v in insets) if (v > peak) peak = v
        if (peak <= 0.05f) return emptyList()

        val ops = ArrayList<ContourOp>(steps + 8)
        val bleed = 16f * density
        ops.add(ContourOp.Move(PointF2(-bleed, -bleed)))
        ops.add(ContourOp.Line(PointF2(width + bleed, -bleed)))
        ops.add(ContourOp.Line(PointF2(width + bleed, height + bleed)))
        ops.add(ContourOp.Line(PointF2(-bleed, height + bleed)))
        ops.add(ContourOp.Close)

        for (i in 0 until steps) {
            val pt = sampleRoundedPerimeterC1(i.toFloat() / steps, width, height, corners, insets[i])
            if (i == 0) ops.add(ContourOp.Move(pt)) else ops.add(ContourOp.Line(pt))
        }
        ops.add(ContourOp.Close)
        return ops
    }

    fun buildUnifiedObsidianDrop(
        root: PerimeterSample,
        headX: Float,
        headY: Float,
        rotRad: Float,
        midLagX: Float,
        midLagY: Float,
        cell: Float,
        edgeInsetPx: Float = 0f,
        camera: CameraCatch? = null,
    ): UnifiedDropGeometry {
        val cosR = cos(rotRad)
        val sinR = sin(rotRad)
        val rnLen = hypot(root.nx.toDouble(), root.ny.toDouble()).toFloat().coerceAtLeast(1e-4f)
        val rnx = root.nx / rnLen
        val rny = root.ny / rnLen
        val rtx = -rny
        val rty = rnx

        val headCx = headX - (-0.8f * cell) * sinR
        val headCy = headY + (-0.8f * cell) * cosR
        val edgeShift = max(0f, edgeInsetPx - 1.5f)
        val ax = root.x + rnx * edgeShift
        val ay = root.y + rny * edgeShift
        val ddx = headCx - ax
        val ddy = headCy - ay
        val hDist = hypot(ddx.toDouble(), ddy.toDouble()).toFloat().coerceAtLeast(1f)
        val stretchNorm = ((hDist - 12f * cell) / (44f * cell)).coerceIn(0f, 1f)

        var ux = ddx / hDist
        var uy = ddy / hDist
        val bx = ux - midLagX * 0.003f
        val by = uy - midLagY * 0.003f
        val bLen = hypot(bx.toDouble(), by.toDouble()).toFloat().coerceAtLeast(1e-4f)
        ux = bx / bLen
        uy = by / bLen
        val dotN = ux * rnx + uy * rny
        if (dotN < 0.16f) {
            val fix = 0.16f - dotN
            ux += rnx * fix
            uy += rny * fix
            val uLen = hypot(ux.toDouble(), uy.toDouble()).toFloat().coerceAtLeast(1e-4f)
            ux /= uLen
            uy /= uLen
        }
        val px = -uy
        val py = ux

        val tipR = 9.0f * cell
        val capExt = tipR * 1.3333f
        val baseHalf = ((38f - stretchNorm * 5f) * cell).coerceIn(28f * cell, 46f * cell)
        val baseTan = baseHalf * 0.56f
        val pullBack = min(hDist * 0.56f, (13f + stretchNorm * 10f) * cell)

        val bx1 = ax - rtx * baseHalf
        val by1 = ay - rty * baseHalf
        val bx2 = ax + rtx * baseHalf
        val by2 = ay + rty * baseHalf
        val outDepth = 16f + edgeInsetPx
        val ox1 = bx1 - rnx * outDepth
        val oy1 = by1 - rny * outDepth
        val ox2 = bx2 - rnx * outDepth
        val oy2 = by2 - rny * outDepth
        val c1 = PointF2(ax - rtx * (baseHalf - baseTan), ay - rty * (baseHalf - baseTan))
        val c4 = PointF2(ax + rtx * (baseHalf - baseTan), ay + rty * (baseHalf - baseTan))
        val hx1 = headCx - px * tipR
        val hy1 = headCy - py * tipR
        val hx2 = headCx + px * tipR
        val hy2 = headCy + py * tipR
        val c2 = PointF2(hx1 - ux * pullBack, hy1 - uy * pullBack)
        val c3 = PointF2(hx2 - ux * pullBack, hy2 - uy * pullBack)
        val cap1 = PointF2(hx1 + ux * capExt, hy1 + uy * capExt)
        val cap2 = PointF2(hx2 + ux * capExt, hy2 + uy * capExt)

        val ops = listOf(
            ContourOp.Move(PointF2(ox1, oy1)),
            ContourOp.Line(PointF2(bx1, by1)),
            ContourOp.Cubic(c1, c2, PointF2(hx1, hy1)),
            ContourOp.Cubic(cap1, cap2, PointF2(hx2, hy2)),
            ContourOp.Cubic(c3, c4, PointF2(bx2, by2)),
            ContourOp.Line(PointF2(ox2, oy2)),
            ContourOp.Close,
        )

        val edge = PointF2(root.x - rnx * 2f * cell, root.y - rny * 2f * cell)
        val p0 = camera?.jump?.neckBase(edge) ?: edge
        val p3 = PointF2(headCx, headCy)
        val dx = p3.x - p0.x
        val dy = p3.y - p0.y
        val span = hypot(dx, dy).coerceAtLeast(1f)
        val nx = -dy / span
        val ny = dx / span
        val curve = ((nx * rnx + ny * rny) * span * .1f + (nx * midLagX + ny * midLagY) * .28f)
            .coerceIn(-span * .075f, span * .075f)
        val p1 = PointF2(p0.x + dx / 3f + nx * curve, p0.y + dy / 3f + ny * curve)
        val p2 = PointF2(p3.x - dx / 3f + nx * curve, p3.y - dy / 3f + ny * curve)
        return UnifiedDropGeometry(ops = ops, p0 = p0, p1 = p1, p2 = p2, p3 = p3, stretchNorm = stretchNorm)
    }

    private fun sampleDropEdge(drop: UnifiedDropGeometry, steps: Int, horizontal: Boolean = false): Array<PointF2> {
        val arc = ArrayList<PointF2>(61)
        for (op in drop.ops) {
            when (op) {
                is ContourOp.Line -> if (arc.isEmpty()) arc.add(op.p)
                is ContourOp.Cubic -> {
                    val start = arc.last()
                    for (i in 1..20) arc.add(evalCubicPoint(start, op.c1, op.c2, op.end, i / 20f))
                }
                else -> Unit
            }
        }
        val reversed = if (horizontal) arc.first().x > arc.last().x else arc.first().y > arc.last().y
        if (reversed) arc.reverse()
        return resamplePolylineUniform(arc, steps)
    }

    private const val NECK_SEGMENTS = 44
    private val waist = FloatArray(NECK_SEGMENTS + 1) { i ->
        val u = i.toFloat() / NECK_SEGMENTS
        16f * u * u * (1f - u) * (1f - u)
    }
    private val wave = FloatArray(waist.size) { waist[it] * sin(3.0 * PI * it / NECK_SEGMENTS).toFloat() }
    private val fold = FloatArray(waist.size) { waist[it] * cos(3.0 * PI * it / NECK_SEGMENTS).toFloat() }

    fun sampleCubicNeckFromHead(
        p0: PointF2,
        p1: PointF2,
        p2: PointF2,
        p3: PointF2,
        cell: Float,
        startFromHeadPx: Float = 0f,
        stretchNorm: Float = 0f,
        pose: NeckPose = NeckPose.Rest,
        wall: PerimeterWall = PerimeterWall.Bottom,
        motionScale: Float = 1f,
        camera: CameraCatch? = null,
        timeSec: Float = 0f,
    ): List<NeckSample> {
        val bottom = wall == PerimeterWall.Bottom
        val bendX = cell * motionScale * when (wall) {
            PerimeterWall.Left -> 0.42f
            PerimeterWall.Right -> -0.42f
            else -> 1f
        }
        val bendY = if (bottom) 0f else cell * motionScale
        val rawN = NECK_SEGMENTS
        val rx = FloatArray(rawN + 1)
        val ry = FloatArray(rawN + 1)
        val rnx = FloatArray(rawN + 1)
        val rny = FloatArray(rawN + 1)
        val rs = FloatArray(rawN + 1)
        var totalLen = 0f
        for (i in 0..rawN) {
            val u = i.toFloat() / rawN
            val m = 1f - u
            val m2 = m * m
            val u2 = u * u
            rx[i] = m2 * m * p0.x + 3f * m2 * u * p1.x + 3f * m * u2 * p2.x + u2 * u * p3.x
            ry[i] = m2 * m * p0.y + 3f * m2 * u * p1.y + 3f * m * u2 * p2.y + u2 * u * p3.y
            if (pose !== NeckPose.Rest) {
                val offset = waist[i] * pose.bend + wave[i] * pose.wave + fold[i] * pose.fold
                val dx = bendX * offset
                val room = (rx[i] - 2.5f * cell).coerceAtLeast(0f)
                rx[i] += if (bottom && dx < -0.5f * room) -room * (1f + room / (4f * dx)) else dx
                ry[i] += bendY * offset
            }
        }
        val caught = camera?.bend(rx, ry, cell, timeSec) == true
        for (i in 0..rawN) {
            if (caught || (pose !== NeckPose.Rest && i != 0 && i != rawN)) {
                val before = (i - 1).coerceAtLeast(0)
                val after = (i + 1).coerceAtMost(rawN)
                val dx = rx[after] - rx[before]
                val dy = ry[after] - ry[before]
                val length = hypot(dx, dy).coerceAtLeast(1e-4f)
                rnx[i] = -dy / length
                rny[i] = dx / length
            } else {
                val u = i.toFloat() / rawN
                val m = 1f - u
                val m2 = m * m
                val u2 = u * u
                val tx = 3f * m2 * (p1.x - p0.x) + 6f * m * u * (p2.x - p1.x) + 3f * u2 * (p3.x - p2.x)
                val ty = 3f * m2 * (p1.y - p0.y) + 6f * m * u * (p2.y - p1.y) + 3f * u2 * (p3.y - p2.y)
                val tLen = hypot(tx, ty).coerceAtLeast(1e-4f)
                rnx[i] = -ty / tLen
                rny[i] = tx / tLen
            }
            if (i > 0) {
                totalLen += hypot((rx[i] - rx[i - 1]).toDouble(), (ry[i] - ry[i - 1]).toDouble()).toFloat()
            }
            rs[i] = totalLen
        }

        val startS = startFromHeadPx.coerceAtLeast(0f)
        val spacing = max(1.4f, cell * 0.96f)
        val span = totalLen - startS
        if (span < 0f) return emptyList()
        val intervals = ceil(span / spacing).toInt().coerceIn(1, 512)
        val pitch = max(spacing, span / intervals)
        val baseRows = min(10, intervals)
        val basePitch = (span - (intervals - baseRows) * pitch) / baseRows
        val out = ArrayList<NeckSample>(intervals + 1)
        var lo = rawN - 1
        for (row in 0..intervals) {
            val remaining = intervals - row
            val sCur = if (remaining < baseRows) remaining * basePitch else span - row * pitch
            while (lo > 0 && rs[lo] >= sCur) lo--
            val seg = (rs[lo + 1] - rs[lo]).coerceAtLeast(1e-4f)
            val f = ((sCur - rs[lo]) / seg).coerceIn(0f, 1f)
            val x = rx[lo] + (rx[lo + 1] - rx[lo]) * f
            val y = ry[lo] + (ry[lo + 1] - ry[lo]) * f
            val nx = rnx[lo] + (rnx[lo + 1] - rnx[lo]) * f
            val ny = rny[lo] + (rny[lo + 1] - rny[lo]) * f
            val u = if (totalLen > 1e-3f) sCur / totalLen else 0f
            val flareMul = if (u < 0.22f) 1f + (1f - u / 0.22f) * 0.28f else 1f
            val widthScale = (1f - stretchNorm.coerceIn(0f, 1f) * 0.10f) * flareMul
            out.add(NeckSample(x = x, y = y, nx = nx, ny = ny, u = u, widthScale = widthScale))
        }
        return out
    }

    fun buildRoundedPerimeterMorph(
        width: Float,
        height: Float,
        corners: ScreenCornerRadii,
        timeSec: Float,
        intensity: Float,
        density: Float,
        ripple: ActivationRipple? = null,
        steps: Int = 128,
    ): List<ContourOp> =
        buildLocalLiquidAnchorPerimeter(
            width = width,
            height = height,
            corners = corners,
            focusU = 0.72f,
            intensity = intensity,
            pullEnergy = 0f,
            wavePhase = timeSec,
            density = density,
            ripple = ripple,
            steps = steps,
        )

    fun neckControlPoints(
        root: PerimeterSample,
        headX: Float,
        headY: Float,
        midLagX: Float,
        midLagY: Float,
        cell: Float,
        dir: Float,
        inBlackBg: Boolean,
        rotRad: Float = 0f,
        eMidX: Float = 0f,
        eMidY: Float = 0f,
    ): Array<PointF2> {
        val cosR = cos(rotRad)
        val sinR = sin(rotRad)
        val jLocalX = -dir * 1.3f * cell
        val jLocalY = 1.45f * cell
        val endX = headX + jLocalX * cosR - jLocalY * sinR
        val endY = headY + jLocalX * sinR + jLocalY * cosR
        val dx = endX - root.x
        val dy = endY - root.y
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
        val p0 = PointF2(root.x - root.nx * 1.8f * cell, root.y - root.ny * 1.8f * cell)
        if (inBlackBg && root.wall == PerimeterWall.Bottom) {
            val reach = ((dist / cell.coerceAtLeast(1f) - 19f) / 14f).coerceIn(0f, 1f)
            val p1 = PointF2(
                root.x + dir * (8.5f * reach - 1.2f) * cell + (midLagX + eMidX) * 0.40f,
                root.y - dist * 0.47f + (midLagY + eMidY) * 0.35f,
            )
            val p2 = PointF2(
                endX - dir * (3.4f + 5.2f * reach) * cell + midLagX + eMidX,
                endY + dist * 0.20f + midLagY + eMidY,
            )
            return arrayOf(p0, p1, p2, PointF2(endX, endY))
        }
        if (inBlackBg && (root.wall == PerimeterWall.Left || root.wall == PerimeterWall.Right)) {
            val bend = ((-dy - 14f * cell) / 38f).coerceIn(0f, cell) * dir
            val p1 = PointF2(root.x + dx * 0.96f + eMidX + bend * 6f, root.y + midLagY)
            val p2 = PointF2(endX - dir * cell * 3.1f + midLagX - bend * 2f, endY - dy * 0.42f + eMidY)
            return arrayOf(p0, p1, p2, PointF2(endX, endY))
        }
        val pushOut = min(dist * 0.52f, (if (inBlackBg) 8.5f else 24f) * cell)
        val p1 = PointF2(
            root.x + root.nx * pushOut + (midLagX + eMidX) * 0.30f,
            root.y + root.ny * pushOut + (midLagY + eMidY) * 0.30f,
        )
        val pull = min(dist * 0.36f, 11f * cell)
        val p2 = PointF2(
            endX - (dx / dist) * pull - dir * (if (inBlackBg) 1.6f else 2.8f) * cell + (midLagX + eMidX) * 0.70f,
            endY - (dy / dist) * pull + (if (inBlackBg) 2.2f else 4.4f) * cell + (midLagY + eMidY) * 0.70f,
        )
        return arrayOf(p0, p1, p2, PointF2(endX, endY))
    }

    fun sampleCubicNeckRibbon(
        root: PerimeterSample,
        headX: Float,
        headY: Float,
        midLagX: Float,
        midLagY: Float,
        cell: Float,
        dir: Float,
        inBlackBg: Boolean,
    ): List<NeckSample> {
        val cp = neckControlPoints(root, headX, headY, midLagX, midLagY, cell, dir, inBlackBg)
        val p0 = cp[0]
        val p1 = cp[1]
        val p2 = cp[2]
        val p3 = cp[3]

        val rawN = 40
        val rx = FloatArray(rawN + 1)
        val ry = FloatArray(rawN + 1)
        val rtx = FloatArray(rawN + 1)
        val rty = FloatArray(rawN + 1)
        val rs = FloatArray(rawN + 1)
        var totalLen = 0f
        for (i in 0..rawN) {
            val u = i.toFloat() / rawN
            val m = 1f - u
            val m2 = m * m
            val u2 = u * u
            rx[i] = m2 * m * p0.x + 3f * m2 * u * p1.x + 3f * m * u2 * p2.x + u2 * u * p3.x
            ry[i] = m2 * m * p0.y + 3f * m2 * u * p1.y + 3f * m * u2 * p2.y + u2 * u * p3.y
            rtx[i] = 3f * m2 * (p1.x - p0.x) + 6f * m * u * (p2.x - p1.x) + 3f * u2 * (p3.x - p2.x)
            rty[i] = 3f * m2 * (p1.y - p0.y) + 6f * m * u * (p2.y - p1.y) + 3f * u2 * (p3.y - p2.y)
            if (i > 0) {
                totalLen += hypot((rx[i] - rx[i - 1]).toDouble(), (ry[i] - ry[i - 1]).toDouble()).toFloat()
            }
            rs[i] = totalLen
        }

        val stepPx = max(1.4f, cell * 0.96f)
        val count = (totalLen / stepPx).roundToInt().coerceIn(4, 78)
        val out = ArrayList<NeckSample>(count + 1)
        var sIdx = 1
        for (k in 0..count) {
            val targetS = (k.toFloat() / count) * totalLen
            while (sIdx < rawN && rs[sIdx] < targetS) sIdx++
            val prev = sIdx - 1
            val seg = max(1e-4f, rs[sIdx] - rs[prev])
            val f = ((targetS - rs[prev]) / seg).coerceIn(0f, 1f)
            val x = rx[prev] + (rx[sIdx] - rx[prev]) * f
            val y = ry[prev] + (ry[sIdx] - ry[prev]) * f
            val tx = rtx[prev] + (rtx[sIdx] - rtx[prev]) * f
            val ty = rty[prev] + (rty[sIdx] - rty[prev]) * f
            val tLen = hypot(tx.toDouble(), ty.toDouble()).toFloat().coerceAtLeast(1e-4f)
            val u = (prev + f) / rawN
            out.add(NeckSample(x = x, y = y, nx = -ty / tLen, ny = tx / tLen, u = u))
        }
        return out
    }

    fun buildLedCasingContour(
        root: PerimeterSample,
        headX: Float,
        headY: Float,
        midLagX: Float,
        midLagY: Float,
        cell: Float,
        dir: Float,
        steps: Int = 26,
    ): List<ContourOp> {
        val cp = neckControlPoints(root, headX, headY, midLagX, midLagY, cell, dir, inBlackBg = false)
        val p0 = cp[0]
        val p1 = cp[1]
        val p2 = cp[2]
        val p3 = cp[3]
        val left = ArrayList<PointF2>(steps + 1)
        val right = ArrayList<PointF2>(steps + 1)
        for (i in 0..steps) {
            val u = i.toFloat() / steps
            val m = 1f - u
            val m2 = m * m
            val u2 = u * u
            val x = m2 * m * p0.x + 3f * m2 * u * p1.x + 3f * m * u2 * p2.x + u2 * u * p3.x
            val y = m2 * m * p0.y + 3f * m2 * u * p1.y + 3f * m * u2 * p2.y + u2 * u * p3.y
            val tx = 3f * m2 * (p1.x - p0.x) + 6f * m * u * (p2.x - p1.x) + 3f * u2 * (p3.x - p2.x)
            val ty = 3f * m2 * (p1.y - p0.y) + 6f * m * u * (p2.y - p1.y) + 3f * u2 * (p3.y - p2.y)
            val tLen = hypot(tx.toDouble(), ty.toDouble()).toFloat().coerceAtLeast(1e-4f)
            val nx = -ty / tLen
            val ny = tx / tLen
            val flare = (1f - u).pow(2.7f) * 8.0f * cell
            val half = 2.95f * cell + flare
            left.add(PointF2(x + nx * half, y + ny * half))
            right.add(PointF2(x - nx * half, y - ny * half))
        }
        val ops = ArrayList<ContourOp>(steps * 2 + 4)
        ops.add(ContourOp.Move(left[0]))
        for (i in 1..steps) ops.add(ContourOp.Line(left[i]))
        for (i in steps downTo 0) ops.add(ContourOp.Line(right[i]))
        ops.add(ContourOp.Close)
        return ops
    }

    fun buildActivationPerimeterBands(
        width: Float,
        height: Float,
        ripple: ActivationRipple,
        stepsPerEdge: Int = 28,
    ): List<List<ContourOp>> {
        if (!ripple.active || width <= 0f || height <= 0f) return emptyList()
        val p = PerimeterTrack.length(width, height)
        val bands = ArrayList<List<ContourOp>>(4)

        val topOps = ArrayList<ContourOp>(stepsPerEdge + 4)
        topOps.add(ContourOp.Move(PointF2(-2f, -2f)))
        for (i in 0..stepsPerEdge) {
            val u = i.toFloat() / stepsPerEdge
            val x = u * width
            val d = ripple.displacementAt(x, p)
            topOps.add(ContourOp.Line(PointF2(x, d)))
        }
        topOps.add(ContourOp.Line(PointF2(width + 2f, -2f)))
        topOps.add(ContourOp.Close)
        bands.add(topOps)

        val rightOps = ArrayList<ContourOp>(stepsPerEdge + 4)
        rightOps.add(ContourOp.Move(PointF2(width + 2f, -2f)))
        for (i in 0..stepsPerEdge) {
            val u = i.toFloat() / stepsPerEdge
            val y = u * height
            val d = ripple.displacementAt(width + y, p)
            rightOps.add(ContourOp.Line(PointF2(width - d, y)))
        }
        rightOps.add(ContourOp.Line(PointF2(width + 2f, height + 2f)))
        rightOps.add(ContourOp.Close)
        bands.add(rightOps)

        val bottomOps = ArrayList<ContourOp>(stepsPerEdge + 4)
        bottomOps.add(ContourOp.Move(PointF2(width + 2f, height + 2f)))
        for (i in 0..stepsPerEdge) {
            val u = i.toFloat() / stepsPerEdge
            val x = width * (1f - u)
            val d = ripple.displacementAt(width + height + u * width, p)
            bottomOps.add(ContourOp.Line(PointF2(x, height - d)))
        }
        bottomOps.add(ContourOp.Line(PointF2(-2f, height + 2f)))
        bottomOps.add(ContourOp.Close)
        bands.add(bottomOps)

        val leftOps = ArrayList<ContourOp>(stepsPerEdge + 4)
        leftOps.add(ContourOp.Move(PointF2(-2f, height + 2f)))
        for (i in 0..stepsPerEdge) {
            val u = i.toFloat() / stepsPerEdge
            val y = height * (1f - u)
            val d = ripple.displacementAt(2f * width + height + u * height, p)
            leftOps.add(ContourOp.Line(PointF2(d, y)))
        }
        leftOps.add(ContourOp.Line(PointF2(-2f, -2f)))
        leftOps.add(ContourOp.Close)
        bands.add(leftOps)

        return bands
    }

    fun contourBounds(ops: List<ContourOp>, marginPx: Float = 0f): RectF2 {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        fun include(p: PointF2) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        for (op in ops) {
            when (op) {
                is ContourOp.Move -> include(op.p)
                is ContourOp.Line -> include(op.p)
                is ContourOp.Cubic -> {
                    include(op.c1)
                    include(op.c2)
                    include(op.end)
                }
                ContourOp.Close -> Unit
            }
        }
        if (minX > maxX || minY > maxY) return RectF2(0f, 0f, 0f, 0f)
        return RectF2(
            left = minX - marginPx,
            top = minY - marginPx,
            right = maxX + marginPx,
            bottom = maxY + marginPx,
        )
    }
}
