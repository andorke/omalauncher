package dev.omalauncher.digitalassistant.physics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class PointF2(
    val x: Float,
    val y: Float,
)

data class RectF2(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

sealed interface ContourOp {
    data class Move(val p: PointF2) : ContourOp
    data class Line(val p: PointF2) : ContourOp
    data class Cubic(val c1: PointF2, val c2: PointF2, val end: PointF2) : ContourOp
    data object Close : ContourOp
}

object GooseLiquidGeometry {
    private const val CIRCLE_KAPPA = 0.55228475f
    private const val FILLET_KAPPA = 0.58f

    fun raisedCosineSquared(u: Float): Float {
        if (u <= -1f || u >= 1f) return 0f
        val c = 0.5f + 0.5f * cos(u * PI).toFloat()
        return c * c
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
            val imp = impactWave * sin(abs(u) * 7.5f - timeSec * 14f) * env * (1f - abs(u) * 0.5f)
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
            val imp = impactWave * sin(abs(u) * 7.5f - timeSec * 14f) * env * (1f - abs(u) * 0.5f)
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
        steps: Int = 64,
    ): List<ContourOp> {
        val ops = ArrayList<ContourOp>(steps + 4)
        ops.add(ContourOp.Move(PointF2(-4f, height + 4f)))
        val sigma = (46f * scale).coerceAtLeast(12f)
        val domeHeight = 16f * scale
        for (i in 0..steps) {
            val x = (i.toFloat() / steps) * width
            val d = (x - gooseX) / sigma
            val dome = exp(-(d * d)) * domeHeight
            val rip = if (active) sin(x * 0.085f - timeSec * 9.5f) * 1.7f * voiceLevel else 0f
            ops.add(ContourOp.Line(PointF2(x, height - (barHeight + dome + rip))))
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
