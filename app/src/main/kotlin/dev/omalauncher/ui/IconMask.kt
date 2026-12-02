package dev.omalauncher.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.nio.ByteBuffer
import java.util.WeakHashMap
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

fun iconMask(
    drawable: Drawable,
    size: Int,
): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val adaptive = drawable as? AdaptiveIconDrawable
    val mono = if (Build.VERSION.SDK_INT >= 33) adaptive?.monochrome else null
    val layer = mono ?: adaptive?.foreground
    if (layer != null) {
        // Adaptive layers are 108dp with a 72dp safe zone; scale so the safe zone fills the bitmap.
        val inset = size / 4
        layer.setBounds(-inset, -inset, size + inset, size + inset)
        layer.draw(canvas)
    } else {
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
    }
    if (mono == null) brightnessToAlpha(bmp)
    return bmp.extractAlpha().also { bmp.recycle() }
}

fun bitmapMask(source: Bitmap): Bitmap {
    val bmp = source.copy(Bitmap.Config.ARGB_8888, true)
    brightnessToAlpha(bmp)
    return bmp.extractAlpha().also { bmp.recycle() }
}

/** A black logo has no brightness to scale (Revolut's shortcuts: a black arrow on a white backdrop). */
private fun brightnessToAlpha(bmp: Bitmap) {
    val w = bmp.width
    val h = bmp.height
    val pixels = IntArray(w * h)
    bmp.getPixels(pixels, 0, w, 0, 0, w, h)
    val changed =
        when (PixelsNative.iconMask(pixels, BLACK_LOGO)) {
            1 -> true
            0 -> false
            else -> brightnessToAlpha(pixels)
        }
    if (changed) bmp.setPixels(pixels, 0, w, 0, 0, w, h)
}

/** cpp/pixels.c does the same. */
internal fun brightnessToAlpha(pixels: IntArray): Boolean {
    val values = IntArray(pixels.size)
    var max = 1
    for (i in pixels.indices) {
        val p = pixels[i]
        val lum = (0.3 * ((p shr 16) and 0xff) + 0.59 * ((p shr 8) and 0xff) + 0.11 * (p and 0xff)).toInt()
        val v = (p ushr 24) * lum / 255
        values[i] = v
        if (v > max) max = v
    }
    if (max < BLACK_LOGO) return false
    for (i in pixels.indices) pixels[i] = ((values[i] * 255 / max) shl 24) or 0xffffff
    return true
}

internal const val BLACK_LOGO = 16

fun dotMatrixMask(
    alpha: ByteArray,
    width: Int,
    height: Int,
    grid: Int = 11,
): ByteArray {
    val out = ByteArray(width * height)
    if (width <= 0 || height <= 0 || grid <= 0 || alpha.size < width * height) return out
    val cellW = width.toFloat() / grid
    val cellH = height.toFloat() / grid
    val step = min(cellW, cellH)
    for (gy in 0 until grid) {
        val y0 = (gy * cellH).toInt().coerceIn(0, height)
        val y1 = ((gy + 1) * cellH).toInt().coerceIn(y0 + 1, height)
        for (gx in 0 until grid) {
            val x0 = (gx * cellW).toInt().coerceIn(0, width)
            val x1 = ((gx + 1) * cellW).toInt().coerceIn(x0 + 1, width)
            var sum = 0
            var count = 0
            for (y in y0 until y1) {
                val row = y * width
                for (x in x0 until x1) {
                    sum += alpha[row + x].toInt() and 0xFF
                    count++
                }
            }
            val mean = if (count > 0) sum / count else 0
            if (mean < 48) continue
            val density = ((mean - 48) / 207f).coerceIn(0f, 1f)
            val radius = step * (0.20f + density * 0.16f)
            val aa = min(0.5f, step * 0.12f).coerceAtLeast(0.15f)
            val cx = (gx + 0.5f) * cellW
            val cy = (gy + 0.5f) * cellH
            for (y in y0 until y1) {
                val row = y * width
                for (x in x0 until x1) {
                    val d = hypot(x + 0.5f - cx, y + 0.5f - cy)
                    val coverage = ((radius + aa - d) / (2f * aa)).coerceIn(0f, 1f)
                    if (coverage > 0f) {
                        val v = (coverage * 255f).toInt().coerceIn(0, 255)
                        val prev = out[row + x].toInt() and 0xFF
                        out[row + x] = max(prev, v).toByte()
                    }
                }
            }
        }
    }
    return out
}

fun Bitmap.toDotMatrix(grid: Int = 11): Bitmap {
    val w = width
    val h = height
    val alpha = ByteArray(w * h)
    if (config == Bitmap.Config.ALPHA_8) {
        copyPixelsToBuffer(ByteBuffer.wrap(alpha))
    } else {
        val pixels = IntArray(w * h)
        getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) alpha[i] = (pixels[i] ushr 24).toByte()
    }
    val dotted = dotMatrixMask(alpha, w, h, grid)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
    out.copyPixelsFromBuffer(ByteBuffer.wrap(dotted))
    return out
}

object DotIconCache {
    private val cache = WeakHashMap<ImageBitmap, ImageBitmap>()

    fun get(source: ImageBitmap): ImageBitmap =
        synchronized(cache) {
            cache.getOrPut(source) { source.asAndroidBitmap().toDotMatrix().asImageBitmap() }
        }
}

fun applyDotIconLook(
    icon: ImageBitmap?,
    mono: Boolean,
): ImageBitmap? {
    if (icon == null || !mono || LauncherStyle.resolvedIconLook != IconLook.Dots) return icon
    return DotIconCache.get(icon)
}
