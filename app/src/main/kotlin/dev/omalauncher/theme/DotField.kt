package dev.omalauncher.theme

import android.graphics.Bitmap
import android.graphics.Paint
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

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
        if (ripples.any { nowNanos - it.startNanos > DotFieldGeometry.RIPPLE_DURATION_NS }) {
            ripples.removeAll { nowNanos - it.startNanos > DotFieldGeometry.RIPPLE_DURATION_NS }
        }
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

    internal fun buildCachedBitmap(
        widthPx: Int,
        heightPx: Int,
        spacingPx: Float,
        radiusPx: Float,
        bgArgb: Int,
        fgArgb: Int,
    ): ImageBitmap {
        val pad = ceil(spacingPx).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(widthPx + pad * 2, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(bgArgb)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = android.graphics.Color.red(fgArgb)
        val g = android.graphics.Color.green(fgArgb)
        val b = android.graphics.Color.blue(fgArgb)
        val wf = widthPx.toFloat().coerceAtLeast(1f)
        val hf = heightPx.toFloat().coerceAtLeast(1f)
        var y = spacingPx * 0.5f
        while (y < hf) {
            val ny = (y / hf).coerceIn(0f, 1f)
            var x = spacingPx * 0.5f
            while (x < bmp.width) {
                val nx = ((x - pad) / wf).coerceIn(0f, 1f)
                val a = (dotAlpha(nx, ny) * 255f).toInt().coerceIn(0, 255)
                paint.color = android.graphics.Color.argb(a, r, g, b)
                canvas.drawCircle(x, y, radiusPx, paint)
                x += spacingPx
            }
            y += spacingPx
        }
        return bmp.asImageBitmap()
    }
}

private data class DotFieldBitmapEntry(
    val bitmap: ImageBitmap,
    val pad: Int,
)

@Composable
fun DotFieldCanvas(
    xOffset: () -> Float,
    controller: DotFieldController,
    modifier: Modifier = Modifier,
    translucent: Boolean = false,
) {
    val surfaces = LocalNothingSurfaceColors.current
    val reduceMotion = LocalReduceMotion.current
    val sig = if (LauncherStyle.isNothing) surfaces.signal else LauncherStyle.signalColor
    val bg =
        if (LauncherStyle.isNothing) {
            if (translucent) surfaces.dotBg else surfaces.dotBg.copy(alpha = 1f)
        } else {
            val base = Palette.background
            if (translucent) base.copy(alpha = if (Palette.effectiveIsLight) 0.72f else 0.78f) else base
        }
    val fg = if (LauncherStyle.isNothing) surfaces.dotTint else Palette.foreground
    val agsl =
        remember {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching { DotFieldAgslRenderer() }.getOrNull()
            } else {
                null
            }
        }
    val density = LocalDensity.current
    var canvasW by remember { mutableIntStateOf(0) }
    var canvasH by remember { mutableIntStateOf(0) }
    var cachedBitmap by remember { mutableStateOf<DotFieldBitmapEntry?>(null) }
    val bgArgb = bg.toArgb()
    val fgArgb = fg.toArgb()
    LaunchedEffect(agsl == null, canvasW, canvasH, bgArgb, fgArgb, density) {
        if (agsl != null || canvasW <= 0 || canvasH <= 0) return@LaunchedEffect
        val spacing = with(density) { DotFieldGeometry.SPACING_DP.dp.toPx().coerceAtLeast(12f) }
        val baseRadius = with(density) { DotFieldGeometry.RADIUS_DP.dp.toPx().coerceAtLeast(1f) }
        val pad = ceil(spacing).toInt().coerceAtLeast(1)
        val bmp =
            withContext(Dispatchers.Default) {
                DotFieldGeometry.buildCachedBitmap(canvasW, canvasH, spacing, baseRadius, bgArgb, fgArgb)
            }
        cachedBitmap = DotFieldBitmapEntry(bmp, pad)
    }

    val frameNanos = remember { mutableLongStateOf(0L) }
    val animating = !reduceMotion && controller.activeRipples.isNotEmpty()
    LaunchedEffect(animating) {
        while (animating && controller.activeRipples.isNotEmpty()) {
            withFrameNanos {
                val now = System.nanoTime()
                controller.prune(now)
                frameNanos.longValue = now
            }
        }
    }
    Canvas(
        modifier
            .fillMaxSize()
            .onSizeChanged {
                canvasW = it.width
                canvasH = it.height
            },
    ) {
        val w = size.width.roundToInt()
        val h = size.height.roundToInt()
        if (w <= 0 || h <= 0) return@Canvas
        val spacing = DotFieldGeometry.SPACING_DP.dp.toPx().coerceAtLeast(12f)
        val baseRadius = DotFieldGeometry.RADIUS_DP.dp.toPx().coerceAtLeast(1f)
        val shift = (xOffset() - 0.5f) * spacing * 1.5f
        val modShift = ((shift % spacing) + spacing) % spacing
        val now = if (animating) frameNanos.longValue else 0L
        val ripples = if (animating) controller.activeRipples else emptyList()

        if (agsl != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            agsl.draw(this, spacing, baseRadius, modShift, bg, fg, sig, ripples, now)
            return@Canvas
        }

        val entry = cachedBitmap
        if (entry != null) {
            drawImage(entry.bitmap, dstOffset = IntOffset((-entry.pad + modShift).roundToInt(), 0))
        } else {
            drawRect(bg)
        }
        if (ripples.isEmpty()) return@Canvas
        val startX = spacing * 0.5f - spacing + modShift
        val maxDim = max(size.width, size.height)
        val bandWidth = maxDim * 0.12f
        for (rp in ripples) {
            val ageNs = now - rp.startNanos
            if (ageNs < 0L || ageNs >= DotFieldGeometry.RIPPLE_DURATION_NS) continue
            val progress = ageNs.toFloat() / DotFieldGeometry.RIPPLE_DURATION_NS
            val ox = rp.originX * size.width
            val oy = rp.originY * size.height
            val waveR = progress * maxDim * 1.45f
            val rMin = (waveR - bandWidth).coerceAtLeast(0f)
            val rMax = waveR + bandWidth
            val rMin2 = rMin * rMin
            val rMax2 = rMax * rMax
            val minRow = floor(((oy - rMax - spacing * 0.5f) / spacing).toDouble()).toInt().coerceAtLeast(0)
            val maxRow = ceil(((oy + rMax - spacing * 0.5f) / spacing).toDouble()).toInt()
            val minCol = floor(((ox - rMax - startX) / spacing).toDouble()).toInt().coerceAtLeast(0)
            val maxCol = ceil(((ox + rMax - startX) / spacing).toDouble()).toInt()
            val fade = (1f - progress).coerceIn(0f, 1f)
            for (row in minRow..maxRow) {
                val y = spacing * 0.5f + row * spacing
                if (y < 0f || y >= size.height) continue
                val dy = y - oy
                val dy2 = dy * dy
                if (dy2 > rMax2) continue
                for (col in minCol..maxCol) {
                    val x = startX + col * spacing
                    if (x < -spacing || x >= size.width + spacing) continue
                    val dx = x - ox
                    val d2 = dx * dx + dy2
                    if (d2 < rMin2 || d2 > rMax2) continue
                    val dist = sqrt(d2)
                    val boost = ((1f - abs(dist - waveR) / bandWidth).coerceIn(0f, 1f)) * fade
                    if (boost > 0.04f) {
                        val a = min(0.95f, 0.24f + boost * 0.72f)
                        drawCircle(sig.copy(alpha = a), baseRadius * (1f + boost * 0.85f), Offset(x, y))
                    }
                }
            }
        }
    }
}
