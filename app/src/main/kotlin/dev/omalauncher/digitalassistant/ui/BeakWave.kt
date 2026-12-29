package dev.omalauncher.digitalassistant.ui

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import dev.omalauncher.digitalassistant.state.VoiceInputLevels
import dev.omalauncher.ui.VoiceTrace
import dev.omalauncher.voice.live.CallSurface
import dev.omalauncher.voice.live.PetrCall
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private fun ease(value: Float): Float {
    val f = value.coerceIn(0f, 1f)
    return f * f * (3f - 2f * f)
}

internal fun callWaveLane(y: Float, controlsTop: Float, left: Float, right: Float, d: Float, fromSide: Boolean = false): Rect? {
    if (controlsTop - y < (if (fromSide) -36f else 10f) * d || right - left < 40f * d) return null
    val center = min(y, controlsTop - 27f * d)
    return Rect(left, center - 22f * d, right, center + 22f * d)
}

private const val MAX_WAVE_COLUMNS = 96
internal const val WAVE_BUCKET_FLOATS = ((MAX_WAVE_COLUMNS + 4) / 5) * 7 * 2

internal fun waveColumns(length: Float, density: Float, call: Boolean): Int =
    (length / density / 4.1f).roundToInt().coerceIn(4, if (call) MAX_WAVE_COLUMNS else 48)

internal fun callWaveLength(room: Float, density: Float) = (room - 5f * density).coerceAtLeast(0f)

internal class CallSpeechMotion {
    var bill = 0f
        private set
    var opacity = 0f
        private set

    fun reset() {
        bill = 0f
        opacity = 0f
    }

    fun step(dt: Float, playing: Boolean, energy: Float) {
        opacity = (opacity + if (playing) dt / 90f else -dt / 154f).coerceIn(0f, 1f)
        val target = if (playing) energy else 0f
        val tau = if (target > bill) 36f else 60f
        bill += (target - bill) * (1f - exp(-dt / tau))
        if (opacity == 0f) bill = 0f
    }
}

private const val OPACITY_STEPS = 12

internal class BeakWave(private val panel: androidx.compose.ui.graphics.Path? = null) {
    private val trace = VoiceTrace()
    private val speech = CallSpeechMotion()
    val callLevel get() = speech.bill
    private val rhythm = BeakRhythm()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val buckets = Array(OPACITY_STEPS * 5) { FloatArray(WAVE_BUCKET_FLOATS) }
    private val sizes = IntArray(buckets.size)
    private val ink = IntArray(5)
    private var stage: LayoutCoordinates? = null
    private var listeningLane: LayoutCoordinates? = null
    private var replyLane: LayoutCoordinates? = null
    private var replyInset = 0
    val canvas = Modifier.onGloballyPositioned { stage = it }
    val lane = Modifier.onGloballyPositioned { listeningLane = it }

    fun Modifier.replySpace(progress: () -> Float) = layout { measurable, constraints ->
        val body = measurable.measure(constraints)
        replyInset = min((80f * density * progress()).roundToInt(), constraints.maxHeight - body.height).coerceAtLeast(0)
        layout(body.width, body.height + replyInset) { body.place(0, replyInset) }
    }.onGloballyPositioned { replyLane = it }

    private var source: Any? = null
    private var tab: Any? = null
    private var session = 0L
    private var reply = false
    private var lastTime = -1L
    private var lastWord = 0
    private var wordAt = -1000L
    var fold: CallFold? = null
    private var extent = 0f
    private var still = false
    private var level = 0f
    private var laneVisible = false
    var nod = 0f
        private set
    var stretch = 0f
        private set
    var crown = 0f
        private set

    fun reset() {
        source = null
        laneVisible = false
        tab = null
        lastTime = -1L
        wordAt = -1000L
        trace.clear()
        speech.reset()
        rhythm.reset()
        extent = 0f
        level = 0f
        nod = 0f
        stretch = 0f
        crown = 0f
    }

    fun step(
        now: Long, owner: Any?, conversation: Any?, sequence: Long,
        reading: Boolean, measured: Boolean, amplitude: Float, words: Int,
        expanded: Boolean, reduced: Boolean, input: VoiceInputLevels?,
    ): Float {
        if (owner == null) {
            if (source != null) reset()
            return 0f
        }
        if (owner !== source || conversation !== tab || sequence != session || reading != reply ||
            reduced != still || now - lastTime > 500L || now < lastTime) {
            reset()
            source = owner
            tab = conversation
            session = sequence
            reply = reading
            still = reduced
            lastWord = words
        }
        val dt = if (lastTime < 0L) 16f else (now - lastTime).toFloat().coerceIn(0f, 80f)
        val previousTime = lastTime
        lastTime = now
        if (!measured && words > lastWord) wordAt = now
        lastWord = words
        level = when {
            !measured -> .31f * (1f - ease((now - wordAt) / 170f))
            amplitude.isFinite() -> amplitude.coerceIn(0f, 1f)
            else -> 0f
        }
        if (still) return 0f
        extent = if (expanded) min(1f, extent + dt / 160f) else max(0f, extent - dt / 90f)
        trace.push(level, dt)
        if (expanded && measured && laneVisible) {
            if (previousTime >= 0L) input?.after(previousTime) { at, raw -> rhythm.sample(at, raw) }
            rhythm.sample(now, amplitude)
        } else {
            rhythm.reset()
        }
        val age = (now - if (rhythm.accent == BeakAccent.Double) rhythm.secondAt else rhythm.firstAt).toFloat()
        val end = 1f - ease((now - rhythm.fadeAt) / 150f)
        val long = rhythm.accent == BeakAccent.Sustained
        nod = if (rhythm.accent != null && !long) ease(age / 68f) * (1f - ease((age - 68f) / 154f)) else 0f
        stretch = if (long) ease(age / 110f) * end else 0f
        crown = if (rhythm.accent != null) ease((age - 36f) / 80f) * (1f - ease((age - 116f) / 190f)) else 0f
        return trace.sample(0f)
    }

    fun stepCall(now: Long, call: PetrCall, expanded: Boolean, reduced: Boolean): Float {
        val playing = call.audible
        if (call.closed || reduced || !playing && (source !== call || session != call.playbackGeneration || speech.opacity == 0f)) {
            if (source != null) reset()
            return 0f
        }
        val dt = if (lastTime < 0L) 16f else (now - lastTime).toFloat().coerceIn(0f, 48f)
        val energy = step(
            now, call, call, call.playbackGeneration, reading = true, measured = true,
            amplitude = if (playing) call.level else 0f, words = 0, expanded = expanded, reduced = false, input = null,
        )
        speech.step(dt, playing, energy)
        return speech.bill
    }

    fun inputBounds(): Rect? {
        val root = stage?.takeIf { it.isAttached } ?: return null
        val slot = listeningLane?.takeIf { it.isAttached } ?: return null
        return root.localBoundingBoxOf(slot).takeUnless { it.isEmpty }
    }

    private fun laneBounds(scope: DrawScope, y: Float): Rect? {
        val live = source as? PetrCall
        if (live?.surface == CallSurface.Full || (fold?.wave ?: 0f) > 0f) {
            val d = scope.density
            return callWaveLane(y, scope.size.height, 18f * d, scope.size.width - 18f * d, d)
        }
        val root = stage?.takeIf { it.isAttached } ?: return null
        val slot = (if (reply && live == null) replyLane else listeningLane)?.takeIf { it.isAttached } ?: return null
        val bounds = root.localBoundingBoxOf(slot)
        if (live != null) {
            val edge = 16f * scope.density
            return if (live.surface == CallSurface.Tide) {
                callWaveLane(y, bounds.top, edge, scope.size.width - edge, scope.density, fromSide = true)
            } else callWaveLane(y, bounds.top, bounds.left, bounds.right, scope.density, fromSide = true)
        }
        if (!reply) return bounds
        return Rect(bounds.left, bounds.top - replyInset, bounds.right, bounds.top)
    }

    private fun wavePoint(x: Float, y: Float, tint: Int, alpha: Float) {
        val weight = (alpha * OPACITY_STEPS).roundToInt().coerceIn(0, OPACITY_STEPS)
        if (weight == 0) return
        val slot = tint * OPACITY_STEPS + weight - 1
        val bucket = buckets[slot]
        bucket[sizes[slot]++] = x
        bucket[sizes[slot]++] = y
    }

    fun draw(
        scope: DrawScope, x: Float, y: Float, dir: Float, cell: Float, cosR: Float, sinR: Float,
        beak: Color, crown: Color, signal: Color, listening: Float,
    ) {
        if (source == null) return
        val middle = if (reply) crown else signal
        if (ink[2] != middle.toArgb() || ink[4] != signal.toArgb()) {
            ink[0] = beak.toArgb()
            ink[1] = lerp(beak, middle, .5f).toArgb()
            ink[2] = middle.toArgb()
            ink[3] = lerp(middle, signal, .5f).toArgb()
            ink[4] = signal.toArgb()
        }
        val d = scope.density
        val bounds = if (extent > 0f) laneBounds(scope, y) else null
        val room = if (bounds == null) 0f else if (dir > 0f) bounds.right - x else x - bounds.left
        val clear = bounds != null && bounds.height > 32f * d && room > 34f * d &&
            y >= bounds.top - 37f * d && y <= bounds.bottom + (if (source is PetrCall) 42f else 14f) * d
        val call = source is PetrCall
        val transit = fold
        val ratio = when {
            transit != null && transit.wave > 0f -> transit.wave
            transit != null -> transit.arrival
            call -> 1f
            else -> ease(extent) * (1f - ease(listening * 1.65f))
        }
        val length = if (clear) callWaveLength(room, d) * ratio else 0f
        laneVisible = length >= 48f * d && extent > .92f
        if (still || length < 10f * d) {
            paint.strokeWidth = cell * .54f
            for (j in 0..2) {
                val step = dir * (j + .58f) * cell * .76f
                paint.color = ink[j]
                paint.alpha = if (call) {
                    ((90f + 165f * ease((speech.bill - j * .19f) / .32f)) * ease(speech.opacity)).roundToInt()
                } else if (level > j * .29f) 255 else 90
                scope.drawContext.canvas.nativeCanvas.drawPoint(x + step * cosR, y + step * sinR, paint)
            }
            return
        }
        val centerY = checkNotNull(bounds).center.y
        val span = waveColumns(length, d, call)
        val gap = if (call) max(4.1f * d, length / MAX_WAVE_COLUMNS) else length / span
        val height = min(5.15f * d, bounds.height * .113f)
        val accent = rhythm.accent
        val first = .16f + (lastTime - rhythm.firstAt) / 754f
        val second = .16f + (lastTime - rhythm.secondAt) / 754f
        val seconds = (lastTime % 60000L) * .001f
        var live = 0f
        for (i in 0..29 step 3) live = max(live, trace.sample(i.toFloat()) * (1f - ease((i - 22f) / 7f)))
        val shift = min(29f * d, length * .18f)
        val waveWidth = min(3.12f * d, gap * .79f)
        for (i in 0 until span) {
            val along = (i + .5f) * gap
            val f = if (call) along / length else i.toFloat() / (span - 1)
            val reveal = if (call) ease((extent * 1.12f - f) / .12f) * ease((length - along) / gap) else 1f
            if (reveal <= 0f) break
            val energy = trace.sample(f * 29f)
            val position = x + dir * along
            val progress = ease(along / shift)
            val center = y + (centerY - y) * progress + sinR * dir * along * (1f - progress)
            val beat = when (accent) {
                BeakAccent.Single -> ease(1f - abs(f - first) / .16f)
                BeakAccent.Double -> max(ease(1f - abs(f - first) / .16f), ease(1f - abs(f - second) / .16f))
                else -> 0f
            }
            val taper = ease(f / .15f) * (1f - ease((f - .8f) / .2f))
            val bend = sin(f * 14f - seconds * 7f) * (1.7f + stretch * 1.65f)
            val base = center + d * energy * taper * (bend - beat * 1.55f)
            val h = energy * taper * (3.15f + .5f * sin(f * 37f - seconds * 12f) + .5f * beat + .38f * stretch)
            val tint = i * ink.size / span
            val spine = if (i < 3) .58f else live * .44f
            wavePoint(position, base, tint, reveal * (spine + energy * 1.45f).coerceAtMost(1f))
            if (h < .08f) continue
            for (row in 1..3) {
                val weight = (h + 1f - row).coerceIn(0f, 1f)
                if (weight <= 0f) break
                val dy = row * height * (.72f + .28f * weight)
                wavePoint(position, base - dy, tint, weight * reveal)
                wavePoint(position, base + dy, tint, weight * reveal)
            }
        }
        paint.strokeWidth = waveWidth
        val callSource = source as? PetrCall
        val surface = callSource?.surface
        if (panel != null && (transit?.wave ?: 0f) == 0f && (surface == CallSurface.Pocket || surface == CallSurface.Side ||
                surface == CallSurface.Tide && callSource.miniDeck)) {
            scope.clipPath(panel) { drawTrail(this) }
        } else drawTrail(scope)
    }

    private fun drawTrail(scope: DrawScope) {
        val opacity = if (source is PetrCall) ease(speech.opacity) else 1f
        for (slot in buckets.indices) {
            if (sizes[slot] == 0) continue
            paint.color = ink[slot / OPACITY_STEPS]
            paint.alpha = ((slot % OPACITY_STEPS + 1) * (255f / OPACITY_STEPS) * opacity).roundToInt()
            scope.drawContext.canvas.nativeCanvas.drawPoints(buckets[slot], 0, sizes[slot], paint)
            sizes[slot] = 0
        }
    }
}
