package dev.omalauncher.system.devicecontrol

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class LumaSignature(
    private val cells: IntArray,
) {
    fun distance(other: LumaSignature): Int {
        if (cells.isEmpty() && other.cells.isEmpty()) return 0
        if (cells.isEmpty() || other.cells.isEmpty()) return MAX_LUMA
        val len = min(cells.size, other.cells.size)
        var total = 0
        for (i in 0 until len) {
            total += abs(cells[i] - other.cells[i])
        }
        return total / len
    }

    override fun equals(other: Any?): Boolean = other is LumaSignature && cells.contentEquals(other.cells)

    override fun hashCode(): Int = cells.contentHashCode()

    companion object {
        const val GRID_SIZE = 16
        private const val MAX_LUMA = 255

        fun fromArgb(
            pixels: IntArray,
            width: Int,
            height: Int,
        ): LumaSignature {
            val result = IntArray(GRID_SIZE * GRID_SIZE)
            if (width <= 0 || height <= 0 || pixels.isEmpty()) return LumaSignature(result)

            for (gy in 0 until GRID_SIZE) {
                val yStart = (gy * height) / GRID_SIZE
                val yEnd = max(yStart + 1, ((gy + 1) * height) / GRID_SIZE).coerceAtMost(height)
                val yStep = max(1, (yEnd - yStart) / 4)
                for (gx in 0 until GRID_SIZE) {
                    val xStart = (gx * width) / GRID_SIZE
                    val xEnd = max(xStart + 1, ((gx + 1) * width) / GRID_SIZE).coerceAtMost(width)
                    val xStep = max(1, (xEnd - xStart) / 4)

                    var sum = 0
                    var count = 0
                    var py = yStart.coerceIn(0, height - 1)
                    while (py < yEnd) {
                        val rowOffset = py * width
                        var px = xStart.coerceIn(0, width - 1)
                        while (px < xEnd) {
                            val idx = rowOffset + px
                            if (idx in pixels.indices) {
                                val argb = pixels[idx]
                                val r = (argb ushr 16) and 0xFF
                                val g = (argb ushr 8) and 0xFF
                                val b = argb and 0xFF
                                sum += (77 * r + 150 * g + 29 * b) ushr 8
                                count++
                            }
                            px += xStep
                        }
                        py += yStep
                    }
                    result[gy * GRID_SIZE + gx] = if (count > 0) sum / count else 0
                }
            }
            return LumaSignature(result)
        }
    }
}
