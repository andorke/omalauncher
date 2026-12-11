package dev.omalauncher.digitalassistant.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import dev.omalauncher.digitalassistant.physics.ContourOp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

enum class GooseEyeMode {
    Sleep,
    Normal,
    Wide,
    Visor,
}

enum class GooseUnderIndicator {
    None,
    Speak,
    Work,
}

object GooseFacePainter {
    private val CrownGold = Color(0xFFFFD04A)
    private val BeakTop = Color(0xFFFF7E29)
    private val BeakBottom = Color(0xFFD65117)
    private val SleepStroke = Color(0xC2FFFFFF)
    private val DotInactive = Color(0x38FFFFFF)

    fun fillPath(ops: List<ContourOp>, target: Path) {
        target.reset()
        for (op in ops) {
            when (op) {
                is ContourOp.Move -> target.moveTo(op.p.x, op.p.y)
                is ContourOp.Line -> target.lineTo(op.p.x, op.p.y)
                is ContourOp.Cubic -> target.cubicTo(op.c1.x, op.c1.y, op.c2.x, op.c2.y, op.end.x, op.end.y)
                ContourOp.Close -> target.close()
            }
        }
    }

    fun DrawScope.drawGooseCrown(
        x: Float,
        y: Float,
        rotationRad: Float,
        sc: Float,
        scratch: Path,
    ) {
        val deg = (rotationRad * 180.0 / PI).toFloat()
        translate(left = x, top = y) {
            rotate(degrees = deg, pivot = Offset.Zero) {
                scale(scaleX = sc, scaleY = sc, pivot = Offset.Zero) {
                    scratch.reset()
                    scratch.moveTo(-9f, 3.5f)
                    scratch.lineTo(-10f, -4.5f)
                    scratch.lineTo(-3.5f, -1f)
                    scratch.lineTo(0f, -8f)
                    scratch.lineTo(3.5f, -1f)
                    scratch.lineTo(10f, -4.5f)
                    scratch.lineTo(9f, 3.5f)
                    scratch.close()
                    drawPath(scratch, Color.Black)
                    drawCircle(CrownGold, radius = 1.3f, center = Offset(-5.5f, -2.5f))
                    drawCircle(CrownGold, radius = 1.45f, center = Offset(0f, -4.8f))
                    drawCircle(CrownGold, radius = 1.3f, center = Offset(5.5f, -2.5f))
                }
            }
        }
    }

    fun DrawScope.drawGooseEyes(
        cx: Float,
        cy: Float,
        timeSec: Float,
        mode: GooseEyeMode,
        sc: Float,
        biasX: Float,
        accentColor: Color,
    ) {
        val bl = (timeSec + 0.8f) % 3.9f
        val blink = if (bl > 3.74f) sin(((bl - 3.74f) / 0.16f) * PI).toFloat() else 0f
        val ex = cx + biasX
        val ey = cy
        val sep = 13.5f * sc
        val rx = 3.5f * sc
        val ry = 6.7f * sc

        when (mode) {
            GooseEyeMode.Visor -> {
                val vw = 24f * sc
                val vh = 4.8f * sc
                drawRoundRect(
                    color = accentColor,
                    topLeft = Offset(ex - vw * 0.5f, ey - vh * 0.5f),
                    size = Size(vw, vh),
                    cornerRadius = CornerRadius(vh * 0.5f, vh * 0.5f),
                )
                val glintX = ex + sin(timeSec * 8.5f) * (vw * 0.32f)
                drawCircle(Color.White, radius = 1.45f * sc, center = Offset(glintX, ey))
            }
            GooseEyeMode.Sleep -> {
                val half = 3.2f * sc
                val stroke = 2.0f * sc
                drawLine(
                    color = SleepStroke,
                    start = Offset(ex - sep * 0.5f - half, ey),
                    end = Offset(ex - sep * 0.5f + half, ey),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = SleepStroke,
                    start = Offset(ex + sep * 0.5f - half, ey),
                    end = Offset(ex + sep * 0.5f + half, ey),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
            GooseEyeMode.Normal, GooseEyeMode.Wide -> {
                val sy = max(0.1f, (if (mode == GooseEyeMode.Wide) 1.22f else 1f) * (1f - blink * 0.92f))
                val eyR = ry * sy
                drawOval(
                    color = Color.White,
                    topLeft = Offset(ex - sep * 0.5f - rx, ey - eyR),
                    size = Size(rx * 2f, eyR * 2f),
                )
                drawOval(
                    color = Color.White,
                    topLeft = Offset(ex + sep * 0.5f - rx, ey - eyR),
                    size = Size(rx * 2f, eyR * 2f),
                )
            }
        }
    }

    fun DrawScope.drawGooseBeak(
        x: Float,
        y: Float,
        open: Float,
        sc: Float,
        dir: Float,
        scratch: Path,
    ) {
        translate(left = x, top = y) {
            scale(scaleX = sc * dir, scaleY = sc, pivot = Offset.Zero) {
                scratch.reset()
                scratch.moveTo(-2f, -3.4f)
                scratch.quadraticTo(9.5f, -4.8f - open * 2.8f, 16f, -1f - open * 4.2f)
                scratch.quadraticTo(8.5f, 1.2f - open, -2f, 1.2f)
                scratch.close()
                drawPath(scratch, BeakTop)

                scratch.reset()
                scratch.moveTo(-2f, 1.2f)
                scratch.quadraticTo(7.5f, 2f + open * 3.2f, 13f, 2f + open * 4.2f)
                scratch.quadraticTo(5.8f, 5f + open * 2.2f, -2f, 4.2f)
                scratch.close()
                drawPath(scratch, BeakBottom)
            }
        }
    }

    fun DrawScope.drawUnderIndicator(
        cx: Float,
        y: Float,
        mode: GooseUnderIndicator,
        timeSec: Float,
        voiceLevel: Float,
        accentColor: Color,
        sc: Float,
    ) {
        when (mode) {
            GooseUnderIndicator.None -> Unit
            GooseUnderIndicator.Speak -> {
                val n = 5
                val gap = 5.4f * sc
                val w = 2.4f * sc
                val x0 = cx - ((n - 1) * gap) * 0.5f
                val amp = voiceLevel.coerceIn(0.2f, 1f)
                for (i in 0 until n) {
                    val env = 1f - abs(i - 2) * 0.24f
                    val h = (2.6f + abs(sin(timeSec * 10.5f + i * 1.15f)) * 7.2f * amp * env) * sc
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(x0 + i * gap - w * 0.5f, y - h * 0.5f),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(w * 0.5f, w * 0.5f),
                    )
                }
            }
            GooseUnderIndicator.Work -> {
                val n = 5
                val gap = 5.8f * sc
                val x0 = cx - ((n - 1) * gap) * 0.5f
                val scan = (sin(timeSec * 5.2f) * 0.5f + 0.5f) * (n - 1)
                for (i in 0 until n) {
                    val d = max(0f, 1f - abs(i - scan) * 0.78f)
                    val col = if (d > 0.25f) accentColor else DotInactive
                    drawCircle(
                        color = col,
                        radius = (1.3f + d * 0.75f) * sc,
                        center = Offset(x0 + i * gap, y),
                    )
                }
            }
        }
    }
}
