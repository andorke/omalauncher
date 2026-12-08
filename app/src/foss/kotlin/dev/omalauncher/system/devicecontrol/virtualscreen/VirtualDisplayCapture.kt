package dev.omalauncher.system.devicecontrol.virtualscreen

import android.graphics.Bitmap
import android.media.ImageReader

object VirtualDisplayCapture {
    private const val SAMPLE_GRID = 128
    private const val BLACK_CHANNEL_THRESHOLD = 8

    fun capture(reader: ImageReader): Bitmap? {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return null
        var full: Bitmap? = null
        return try {
            val width = image.width
            val height = image.height
            if (width <= 0 || height <= 0) return null
            val planes = image.planes
            if (planes.isEmpty()) return null
            val plane = planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            if (pixelStride <= 0) return null
            val rowPadding = rowStride - pixelStride * width
            if (rowPadding < 0) return null
            val stridePixels = width + rowPadding / pixelStride
            if (stridePixels < width) return null
            val buffer = plane.buffer
            buffer.rewind()
            full = Bitmap.createBitmap(stridePixels, height, Bitmap.Config.ARGB_8888)
            full.copyPixelsFromBuffer(buffer)
            if (stridePixels == width) {
                val direct = full
                full = null
                direct
            } else {
                Bitmap.createBitmap(full, 0, 0, width, height)
            }
        } catch (_: Throwable) {
            null
        } finally {
            full?.recycle()
            runCatching { image.close() }
        }
    }

    fun isBlackPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): Boolean {
        if (width <= 0 || height <= 0 || pixels.isEmpty()) return true
        val cols = minOf(SAMPLE_GRID, width)
        val rows = minOf(SAMPLE_GRID, height)
        for (gy in 0 until rows) {
            val y = (gy * height) / rows
            val rowOffset = y * width
            for (gx in 0 until cols) {
                val x = (gx * width) / cols
                val idx = rowOffset + x
                if (idx in pixels.indices) {
                    val argb = pixels[idx]
                    val r = (argb ushr 16) and 0xFF
                    val g = (argb ushr 8) and 0xFF
                    val b = argb and 0xFF
                    if (r > BLACK_CHANNEL_THRESHOLD || g > BLACK_CHANNEL_THRESHOLD || b > BLACK_CHANNEL_THRESHOLD) {
                        return false
                    }
                }
            }
        }
        return true
    }

    fun isBlack(bitmap: Bitmap): Boolean {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return true
        val w = bitmap.width
        val h = bitmap.height
        val rows = minOf(SAMPLE_GRID, h)
        val row = IntArray(w)
        for (gy in 0 until rows) {
            val y = (gy * h) / rows
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            if (!isBlackPixels(row, w, 1)) return false
        }
        return true
    }
}
