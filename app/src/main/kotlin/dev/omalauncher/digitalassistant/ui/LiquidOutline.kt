package dev.omalauncher.digitalassistant.ui

import android.graphics.PathMeasure
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asAndroidPath
import dev.omalauncher.digitalassistant.physics.ContourOp
import kotlin.math.roundToInt

internal class LiquidOutline {
    val wave = Path()
    private val union = Path()
    private val rounded = Path()
    private val measure = PathMeasure()
    private val point = FloatArray(2)
    private var samples = FloatArray(1024)

    private var cached: List<ContourOp>? = null
    private var cachedDensity = 0f

    fun join(body: Path, density: Float, stretched: Boolean, contour: List<ContourOp>?): Path {
        val stable = if (wave.isEmpty && !stretched) contour else null
        if (stable != null && stable === cached && density == cachedDensity) return rounded
        cached = null
        val outline = when {
            wave.isEmpty -> body
            body.isEmpty -> wave
            union.op(wave, body, PathOperation.Union) -> union
            else -> return body
        }
        rounded.reset()
        rounded.fillType = PathFillType.EvenOdd
        measure.setPath(outline.asAndroidPath(), true)
        do {
            val length = measure.length
            if (length <= 0f) continue
            val count = (length / (11f * density)).roundToInt().coerceAtLeast(8)
            if (samples.size < count * 2) samples = FloatArray(count * 2)
            val step = length / count
            for (i in 0 until count) {
                measure.getPosTan(i * step, point, null)
                samples[i * 2] = point[0]
                samples[i * 2 + 1] = point[1]
            }
            fun control(i: Int, axis: Int): Float {
                val a = ((i + count - 1) % count) * 2 + axis
                val b = i * 2 + axis
                val c = ((i + 1) % count) * 2 + axis
                if (!stretched) return (samples[a] + samples[b] * 2f + samples[c]) * 0.25f
                val left = ((i + count - 2) % count) * 2 + axis
                val right = ((i + 2) % count) * 2 + axis
                return (samples[left] + 2f * (samples[a] + samples[b] + samples[c]) + samples[right]) * 0.125f
            }
            var x = control(count - 1, 0)
            var y = control(count - 1, 1)
            for (i in 0..count) {
                val nextX = control(i % count, 0)
                val nextY = control(i % count, 1)
                val midX = (x + nextX) * 0.5f
                val midY = (y + nextY) * 0.5f
                if (i == 0) rounded.moveTo(midX, midY) else rounded.quadraticTo(x, y, midX, midY)
                x = nextX
                y = nextY
            }
            rounded.close()
        } while (measure.nextContour())
        cached = stable
        cachedDensity = density
        return rounded
    }
}
