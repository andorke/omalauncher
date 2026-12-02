package dev.omalauncher.theme

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Palette
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class DotRipple(
    val originX: Float,
    val originY: Float,
    val startNanos: Long,
)

class DotFieldController {
    private val ripples = mutableStateListOf<DotRipple>()

    val activeRipples: List<DotRipple> get() = ripples

    fun trigger(
        normX: Float,
        normY: Float,
    ) {
        val now = System.nanoTime()
        prune(now)
        ripples += DotRipple(normX.coerceIn(0f, 1f), normY.coerceIn(0f, 1f), now)
        while (ripples.size > 4) ripples.removeAt(0)
    }

    fun prune(nowNanos: Long) {
        ripples.removeAll { nowNanos - it.startNanos > DotFieldGeometry.RIPPLE_DURATION_NS }
    }
}

val LocalDotField = compositionLocalOf<DotFieldController?> { null }

object DotFieldGeometry {
    const val SPACING_DP = 18f
    const val RADIUS_DP = 1.25f
    const val RIPPLE_DURATION_NS = 560_000_000L

    fun dotAlpha(
        nx: Float,
        ny: Float,
    ): Float {
        val dx = (nx - 0.5f) * 2f
        val dy = (ny - 0.5f) * 2f
        val dist = hypot(dx, dy)
        return (0.21f - dist * 0.11f).coerceIn(0.06f, 0.22f)
    }

    fun rippleBoost(
        px: Float,
        py: Float,
        width: Float,
        height: Float,
        ripple: DotRipple,
        nowNanos: Long,
    ): Float {
        val ageNs = nowNanos - ripple.startNanos
        if (ageNs < 0L || ageNs >= RIPPLE_DURATION_NS) return 0f
        val progress = ageNs.toFloat() / RIPPLE_DURATION_NS
        val ox = ripple.originX * width
        val oy = ripple.originY * height
        val dist = hypot(px - ox, py - oy)
        val waveRadius = progress * max(width, height) * 1.45f
        val bandWidth = max(width, height) * 0.12f
        val band = (1f - abs(dist - waveRadius) / bandWidth).coerceIn(0f, 1f)
        val fade = (1f - progress).coerceIn(0f, 1f)
        return band * fade
    }

    fun drawOnAndroidCanvas(
        canvas: android.graphics.Canvas,
        bgArgb: Int,
        fgArgb: Int,
        density: Float,
        xOffset: Float,
    ) {
        val w = canvas.width.toFloat()
        val h = canvas.height.toFloat()
        canvas.drawColor(bgArgb)
        if (w <= 0f || h <= 0f) return
        val spacing = (SPACING_DP * density).coerceAtLeast(12f)
        val radius = (RADIUS_DP * density).coerceAtLeast(1f)
        val shift = ((xOffset - 0.5f) * spacing * 1.5f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = android.graphics.Color.red(fgArgb)
        val g = android.graphics.Color.green(fgArgb)
        val b = android.graphics.Color.blue(fgArgb)
        var y = spacing * 0.5f
        while (y < h) {
            val ny = y / h
            var x = spacing * 0.5f - spacing + ((shift % spacing) + spacing) % spacing
            while (x < w + spacing) {
                val a = (dotAlpha((x / w).coerceIn(0f, 1f), ny) * 255f).toInt().coerceIn(0, 255)
                paint.color = android.graphics.Color.argb(a, r, g, b)
                canvas.drawCircle(x, y, radius, paint)
                x += spacing
            }
            y += spacing
        }
    }
}

@Composable
fun DotFieldCanvas(
    xOffset: Float,
    controller: DotFieldController,
    modifier: Modifier = Modifier,
) {
    val bg = Palette.background
    val fg = Palette.foreground
    val sig = LauncherStyle.signalColor
    var frameNanos by androidx.compose.runtime.remember { mutableLongStateOf(0L) }
    val animating = controller.activeRipples.isNotEmpty()
    LaunchedEffect(animating) {
        while (controller.activeRipples.isNotEmpty()) {
            withFrameNanos {
                val now = System.nanoTime()
                controller.prune(now)
                frameNanos = now
            }
        }
    }
    Canvas(modifier.fillMaxSize()) {
        drawRect(bg)
        val spacing = DotFieldGeometry.SPACING_DP.dp.toPx().coerceAtLeast(12f)
        val baseRadius = DotFieldGeometry.RADIUS_DP.dp.toPx().coerceAtLeast(1f)
        val shift = (xOffset - 0.5f) * spacing * 1.5f
        val startX = spacing * 0.5f - spacing + ((shift % spacing) + spacing) % spacing
        val now = if (animating) frameNanos else 0L
        val ripples = if (animating) controller.activeRipples else emptyList()
        var y = spacing * 0.5f
        while (y < size.height) {
            val ny = (y / size.height).coerceIn(0f, 1f)
            var x = startX
            while (x < size.width + spacing) {
                val nx = (x / size.width).coerceIn(0f, 1f)
                var boost = 0f
                if (ripples.isNotEmpty()) {
                    for (rp in ripples) {
                        val b = DotFieldGeometry.rippleBoost(x, y, size.width, size.height, rp, now)
                        if (b > boost) boost = b
                    }
                }
                if (boost > 0.04f) {
                    val a = min(0.95f, 0.24f + boost * 0.72f)
                    drawCircle(sig.copy(alpha = a), baseRadius * (1f + boost * 0.85f), Offset(x, y))
                } else {
                    drawCircle(fg.copy(alpha = DotFieldGeometry.dotAlpha(nx, ny)), baseRadius, Offset(x, y))
                }
                x += spacing
            }
            y += spacing
        }
    }
}
