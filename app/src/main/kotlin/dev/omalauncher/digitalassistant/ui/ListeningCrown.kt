package dev.omalauncher.digitalassistant.ui

import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.Color
import dev.omalauncher.voice.live.VoiceBands
import kotlin.math.*
import kotlin.random.Random

internal enum class CrownMove {
    Taffy, Hiccup;

    companion object {
        fun pick(ticket: Int) = if (ticket == 0) Hiccup else Taffy
    }
}

internal class ListeningCrown {
    var move: CrownMove? = null
        private set
    var open = 0f
        private set
    private var speed = 0f
    private var grace = 0f
    private val peaks = FloatArray(3)
    private var energy = 0f
    private var bounce = 0f
    private var follow = 0f
    private var centerX = 0f
    private var centerY = 0f
    private var ceiling = 0f
    private var floor = 0f
    private var space = 0f
    private var density = 1f
    private var pitch = 0f
    private var side = 1f
    private var anchorX = 0f
    private var anchorY = 0f
    private var launchX = 0f
    private var launchY = 0f
    private var lean = 0f
    private var unit = 0f
    private var approach = 0f
    private var time = 0f
    private var pinch = 0f
    private var top = 0f
    private var bottom = 0f
    val xy = FloatArray(26)
    var count = 0
        private set

    val grip get() = if (move == CrownMove.Hiccup) pulse(open, .575f, .20f) else 0f
    val flick get() = if (move == CrownMove.Hiccup) pulse(open, .388f, .13f) else 0f

    fun begin(choice: CrownMove) {
        if (move == null) move = choice
        grace = .31f
    }

    fun reset(keepMove: Boolean = false) {
        if (!keepMove) move = null
        speed = 0f
        open = 0f
        grace = 0f
        count = 0
        peaks.fill(0f)
        energy = 0f
        bounce = 0f
        follow = 0f
    }

    fun step(seconds: Float, speaking: Boolean, busy: Boolean, bands: VoiceBands?, amplitude: Float = 0f) {
        val dt = seconds.coerceIn(0f, .05f)
        val active = speaking && !busy
        if (active) {
            if (move == null) begin(CrownMove.pick(Random.nextInt(5)))
            grace = .31f
        } else grace = if (busy) 0f else (grace - dt).coerceAtLeast(0f)
        if (move == null) return
        val velocity = when {
            grace > 0f -> 1.86f
            busy -> -5.6f
            else -> -1.24f
        }
        speed += (velocity - speed) * (1f - exp(-dt * if (busy) 32f else 17f))
        open = (open + dt * speed).coerceIn(0f, 1f)
        if (open == 1f && speed > 0f) speed = 0f
        if (open == 0f && grace == 0f) {
            reset()
            return
        }
        for (i in peaks.indices) {
            val value = if (!active) 0f else if (bands == null) amplitude else when (i) {
                0 -> bands.low
                1 -> bands.mid
                else -> bands.high
            }
            peaks[i] += (value - peaks[i]) * (1f - exp(-dt * if (value > peaks[i]) 31f else 9.5f))
        }
        energy = maxOf(peaks[0], peaks[1], peaks[2])
        bounce += (energy - bounce) * (1f - exp(-dt * 14f))
        follow += (bounce - follow) * (1f - exp(-dt * 8f))
    }

    fun place(mid: Float, top: Float, span: Float, height: Float, d: Float, lane: androidx.compose.ui.geometry.Rect? = null) {
        centerX = mid
        centerY = lane?.center?.y ?: (top + min(54f * d, height * .337f))
        density = d
        ceiling = top + 8f * d
        floor = min(top + height - 71f * d, lane?.bottom ?: Float.MAX_VALUE)
        space = min(span * .405f, 138f * d)
        pitch = minOf(10.65f * d, span / 31f, (height - 82f * d) / 5.7f).coerceAtLeast(1f)
    }

    fun prepare(t: Float, dir: Float, beakX: Float, beakY: Float, cell: Float) {
        count = 0
        top = Float.POSITIVE_INFINITY
        bottom = Float.NEGATIVE_INFINITY
        time = t
        side = -dir
        val hiccup = move == CrownMove.Hiccup
        val hit = (energy - bounce).coerceAtLeast(0f)
        val swing = if (hiccup) bounce * sin(t * 9.7f) else peaks[2] - peaks[0]
        anchorX = centerX + side * density * (1.7f * sin(t * 1.69f) + swing * 9f)
        anchorY = centerY + density * (1.4f * sin(t * 2.48f) +
            if (hiccup) 10f * hit - 13f * bounce - 11f * (bounce - follow) else 3f * follow - 4f * energy)
        lean = .044f * sin(t * 3.13f) + swing * (if (hiccup) .36f else .17f)
        unit = cell
        approach = smooth(open, .06f, .51f)
        pinch = smooth(open, .645f, .94f)
        launchX = beakX
        launchY = beakY - 2.45f * cell
    }

    fun point(column: Int, row: Int, homeX: Float, homeY: Float) {
        val hiccup = move == CrownMove.Hiccup
        val col = -column.toFloat()
        val p = if (hiccup) pinch else smooth(open - col * .025f * sin(open * PI.toFloat()), .105f, .882f)
        val tip = peaks[1 - column / 2]
        val press = energy - bounce
        val sx = 1f + .13f * bounce - .08f * energy + if (hiccup) .28f * press else 0f
        val sy = 1f + if (hiccup) .19f * (bounce - follow) - .32f * press else .14f * energy - .068f * follow
        val rise = if (hiccup) .39f * tip else 1.12f * tip
        val u = col * sx
        val v = (1f - row * (1f + .54f * rise)) * sy + (1f - col * col * .32f) * .14f * peaks[1]
        val x = anchorX + side * (u * cos(lean) - v * sin(lean)) * pitch
        val y = anchorY + (u * sin(lean) + v * cos(lean)) * pitch
        val index = count++ * 2
        if (hiccup) {
            val pinX = launchX + side * col * 1.38f * unit
            val pinY = launchY + (1f - row) * 1.38f * unit
            val toss = sin(PI.toFloat() * approach)
            xy[index] = blend(blend(homeX, pinX, approach), x, p) + side * (row - 1) * toss * density * 3f
            xy[index + 1] = blend(blend(homeY, pinY, approach), y, p) -
                (toss * 26f + sin(PI.toFloat() * p) * 11f) * density
        } else {
            val stretch = sin(PI.toFloat() * p)
            xy[index] = blend(homeX, x, p) - side * density * 10f * pulse(open, .885f, .115f)
            xy[index + 1] = blend(homeY, y, p) - density * (21f * stretch - 4f * pulse(open, .885f, .115f))
        }
        top = min(top, xy[index + 1])
        bottom = max(bottom, xy[index + 1])
    }

    val diameter get() = .844f * if (move == CrownMove.Hiccup)
        blend(unit * (1f + .38f * approach), pitch, pinch)
    else blend(unit, pitch, smooth(open, .105f, .882f))

    fun fit() {
        val dy = (max(0f, ceiling + diameter * .5f - top) - max(0f, bottom + diameter * .5f - floor)) *
            smooth(open, 0f, .22f)
        if (dy != 0f) for (j in 0 until count) xy[j * 2 + 1] += dy
    }

    private val bars = Array(palette.size * 3) { LedPoints(48) }

    fun draw(canvas: Canvas, paint: Paint, gold: Int, arrival: CrownArrival? = null) {
        fit()
        val visibility = if (arrival?.airborne == true) smooth(open, .02f, .38f)
            else smooth(open, .67f, .98f)
        if (visibility > 0f) {
            for (bucket in bars) bucket.clear()
            for (sign in -1..1 step 2) {
                val near = pitch * 2.95f
                val far = if (sign > 0) min(space, abs(launchX - anchorX) - 7f * density) else space
                val columns = (far - near) / (4.25f * density)
                for (n in 0 until ceil(columns).toInt()) {
                    val k = n / columns
                    val amp = energy * (1f - k) + follow * k
                    val osc = sin(time * 4.4f - k * 8.6f + sign)
                    val x = anchorX + side * sign * (near + n * 4.25f * density)
                    val delay = (arrival?.age ?: -1f) - k * .204f
                    val response = if (arrival == null || arrival.side) 0f else
                        sin(k * PI.toFloat()) * (9f * pulse(delay, .042f, .042f) - 5.8f * pulse(delay, .11f, .056f))
                    val y = blend(anchorY + pitch * .32f, centerY, k) + density * ((1.7f + 3f * amp) * osc + response)
                    val height = (.14f + amp * (3.4f + 1.6f * osc)) * (.63f + .37f * sin(k * PI.toFloat()))
                    val band = (k * palette.size).toInt()
                    val radius = ceil(height).toInt()
                    for (j in -radius..radius) {
                        val extent = min(1f, 1f + height - abs(j))
                        val coverage = min(columns - n, extent)
                        if (coverage < .12f) continue
                        val py = y + (j - j.toFloat().sign * (1f - extent) * .45f) * 4.15f * density
                        val ring = (coverage * 3f).toInt().coerceAtMost(2)
                        if (py in ceiling..floor) bars[band * 3 + ring].add(x, py)
                    }
                }
            }
            for (i in bars.indices) {
                val band = i / 3
                val size = .5f + .25f * (i % 3)
                val alpha = visibility * (.54f + .45f * energy) * (1f - .16f * band) * size
                bars[i].draw(canvas, paint, palette[band].copy(alpha = alpha), density * (3.12f - .26f * band) * size)
            }
        }
        if (arrival?.airborne == true) return
        paint.color = gold
        paint.strokeWidth = diameter
        canvas.drawPoints(if (arrival != null && arrival.time < CrownArrival.LIFT) arrival.home else xy, 0, count * 2, paint)
    }

    private fun pulse(x: Float, at: Float, range: Float): Float {
        val d = ((x - at) / range).coerceIn(-1f, 1f)
        val edge = 1f - d * d
        return edge * edge
    }

    private fun smooth(x: Float, a: Float, b: Float): Float {
        val q = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return q * q * (3f - 2f * q)
    }

    private fun blend(a: Float, b: Float, q: Float) = a + (b - a) * q

    private companion object {
        val palette = arrayOf(Color(0xffffb343), Color(0xffffda78), Color(0xffddd0e1), Color(0xffb5a5fa))
    }
}
