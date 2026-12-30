package dev.omalauncher.digitalassistant.ui

import android.graphics.Path
import android.graphics.PathMeasure
import android.os.SystemClock
import dev.omalauncher.digitalassistant.physics.NeckSample
import dev.omalauncher.digitalassistant.physics.PerimeterSample
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.geometry.Size
import kotlin.math.*
import kotlin.random.Random

internal enum class PausePose(val x: Float, val y: Float, val size: Float, val angle: Float) {
    Stretch(78f, 65f, 1.07f, .08f),
    Close(162f, 75f, 1.55f, -.16f),
    Spring(77f, 64f, .96f, .03f),
    Eight(64f, 63f, .97f, -.08f),
    Nest(154f, 39f, 1f, -.17f),
}

internal class PetrNeck(val dots: Array<LedPoints>, val cell: Float)

internal class PetrPause(
    private val random: Random = Random.Default,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val order = PausePose.entries.toMutableList()
    private var next = order.size
    private var quiet = 0f
    private var wait = 1.5f
    private var welcomed = false
    private var idleAfterReply = 0L
    private val velocity = FloatArray(order.size)
    val weight = FloatArray(order.size)
    var target: PausePose? = null
        private set
    var amount = 0f
        private set
    var originX = 0f
        private set
    var originY = 0f
        private set
    var headX = 0f
    var headY = 0f
    var headAngle = 0f
    var facing = -1f
    var headCell = 0f
    var width = 0f
    var turn = 0f
    var quietInk = 0f
    var neck: Array<LedPoints>? = null
    var neckCell = 0f
    var releaseRoot: PerimeterSample? = null
    var lagX = 0f
    var lagY = 0f
    var edgeInset = 0f
    var viewport = Size.Unspecified
    var controls: GraphicsLayer? = null
    val crown = ListeningCrown()
    val arrival = CrownArrival()
    val visibleCrown = VisibleCrown()

    fun snapshot() = neck?.let { points -> PetrNeck(Array(points.size) { points[it].snapshot() }, neckCell) }

    private fun resetTarget() {
        target = null
        quiet = 0f
        wait = 1.5f
    }

    private var heardUntil = 0L
    private var wasSpeaking = false

    fun followAssistant(listening: Boolean, amplitude: Float, speaking: Boolean): Boolean {
        if (wasSpeaking && !speaking) replyEnded()
        wasSpeaking = speaking
        if (!listening) {
            heardUntil = 0L
            return false
        }
        val time = now()
        if (amplitude >= .12f) heardUntil = time + 190L
        return time < heardUntil
    }

    fun replyEnded() {
        idleAfterReply = now() + 4_000L
        resetTarget()
    }

    fun clearPose() {
        visibleCrown.clear()
        weight.fill(0f)
        velocity.fill(0f)
        amount = 0f
        resetTarget()
    }

    fun step(dt: Float, eligible: Boolean, reduced: Boolean, welcome: Boolean = false) {
        if (reduced) {
            arrival.cancel()
            crown.reset()
            clearPose()
            return
        }
        if (!eligible) {
            resetTarget()
        } else {
            quiet += dt
            val arrive = welcome && !welcomed
            if ((arrive || quiet >= wait) && (idleAfterReply == 0L || now() >= idleAfterReply)) {
                idleAfterReply = 0L
                if (next == order.size) {
                    val last = order.last()
                    order.shuffle(random)
                    if (order.first() == last) order.add(order.removeAt(0))
                    next = 0
                }
                if (arrive) {
                    val close = order.indexOf(PausePose.Close)
                    order[close] = order[next]
                    order[next] = PausePose.Close
                }
                welcomed = true
                target = order[next++]
                quiet = 0f
                wait = 13f + random.nextFloat() * 6f
            }
        }
        approach(target, dt)
    }

    internal fun approach(pose: PausePose?, dt: Float) {
        val speed = when {
            pose != null -> 7.6f
            crown.move != null -> 12f
            else -> 21f
        }
        val decay = exp(-speed * dt)
        amount = 0f
        for (i in weight.indices) {
            val end = if (pose?.ordinal == i) 1f else 0f
            val error = weight[i] - end
            val impulse = velocity[i] + speed * error
            velocity[i] = (velocity[i] - impulse * speed * dt) * decay
            weight[i] = (end + (error + impulse * dt) * decay).coerceIn(0f, 1f)
            if (abs(weight[i] - end) < .0002f && abs(velocity[i]) < .003f) {
                weight[i] = end
                velocity[i] = 0f
            }
            amount += weight[i]
        }
    }

    fun hit(x: Float, y: Float, density: Float) =
        amount > .002f && hypot(x - headX, y - headY) <= max(36f * density, headCell * 7f)

    fun moveHead(x: Float, y: Float, cell: Float, angle: Float, dir: Float, t: Float, held: Boolean = false) {
        originX = x
        originY = y
        headX = x
        headY = y
        headAngle = angle
        facing = dir
        headCell = cell
        for (pose in PausePose.entries) {
            val w = weight[pose.ordinal]
            if (w == 0f) continue
            val breath = sin(t * 1.65f)
            val sway = if (pose == PausePose.Stretch) 15f else 4f
            headX += w * dir * width * (304f - pose.x + sway * breath) / 360f
            headY += w * ((pose.y - 65f) * min(width / 360f, cell * .204f) + .55f * cell * cos(t * 1.97f))
            headCell += w * cell * (pose.size - 1f + if (pose == PausePose.Close) .065f * breath else 0f)
            headAngle += w * dir * (pose.angle + .056f * breath)
        }
        if (held) {
            originX -= headX - x
            originY -= headY - y
            headX = x
            headY = y
        }
    }
}

internal class PauseNeck {
    private val samples = 144
    private val paths = PausePose.entries.map { pose ->
        val path = Path()
        path.moveTo(pose.x + 2.6f, pose.y + 4.4f)
        when (pose) {
            PausePose.Stretch -> {
                path.cubicTo(83f, 126f, 180f, 69f, 232f, 69f)
                path.cubicTo(319f, 66f, 341f, 106f, 354f, 190f)
            }
            PausePose.Close -> path.cubicTo(192f, 134f, 311f, 51f, 347f, 191f)
            PausePose.Spring -> {
                path.cubicTo(81f, 115f, 148f, 114f, 148f, 70f)
                for (i in 0..2) {
                    val dx = 58f * i
                    path.cubicTo(148f + dx, 34f, 111f + dx, 34f, 111f + dx, 70f)
                    if (i < 2) path.cubicTo(111f + dx, 110f, 206f + dx, 110f, 206f + dx, 70f)
                }
                path.cubicTo(227f, 128f, 305f, 53f, 328f, 94f)
                path.cubicTo(344f, 117f, 344f, 142f, 350f, 189f)
            }
            PausePose.Eight -> {
                path.cubicTo(72f, 121f, 141f, 108f, 189f, 68f)
                path.cubicTo(275f, 1f, 317f, 114f, 252f, 95f)
                path.cubicTo(206f, 81f, 183f, 25f, 132f, 39f)
                path.cubicTo(58f, 57f, 138f, 111f, 238f, 114f)
                path.cubicTo(304f, 116f, 341f, 101f, 353f, 191f)
            }
            PausePose.Nest -> {
                path.cubicTo(161f, 75f, 216f, 55f, 224f, 70f)
                path.cubicTo(249f, 91f, 67f, 88f, 96f, 70f)
                path.cubicTo(111f, 61f, 132f, 61f, 158f, 61f)
                path.cubicTo(271f, 60f, 315f, 102f, 178f, 108f)
                path.cubicTo(51f, 114f, 11f, 81f, 120f, 81f)
                path.cubicTo(231f, 81f, 346f, 75f, 351f, 192f)
            }
        }
        val measure = PathMeasure(path, false)
        val point = FloatArray(2)
        FloatArray((samples + 1) * 2).also { pts ->
            for (i in 0..samples) {
                measure.getPosTan(measure.length * i / samples, point, null)
                pts[i * 2] = point[0]
                pts[i * 2 + 1] = point[1]
            }
        }
    }
    private val sinPhase = FloatArray(samples + 1) { sin(13f * it / samples) }
    private val cosPhase = FloatArray(samples + 1) { cos(13f * it / samples) }
    private val xs = FloatArray(samples + 1)
    private val ys = FloatArray(samples + 1)
    private val lengths = FloatArray(samples + 1)

    inline fun draw(
        rest: List<NeckSample>, state: PetrPause, dir: Float, cell: Float, x: Float, y: Float,
        t: Float, row: (Float, Float, Float, Float, Float) -> Unit,
    ) {
        if (rest.size < 2) return
        val w = state.width / 360f
        val h = min(w, cell * .204f)
        val tip = rest.last()
        val restWeight = 1f - state.amount
        if (restWeight == 0f) {
            xs.fill(0f)
            ys.fill(0f)
        } else {
            for (i in 0..samples) {
                val r = i.toFloat() / samples * rest.lastIndex
                val j = r.toInt().coerceAtMost(rest.lastIndex - 1)
                val a = rest[j]
                val b = rest[j + 1]
                xs[i] = (a.x + (b.x - a.x) * (r - j)) * restWeight
                ys[i] = (a.y + (b.y - a.y) * (r - j)) * restWeight
            }
        }
        val breath = sin(t * 1.65f)
        val waveX = cos(t * 1.97f)
        val waveY = sin(t * 1.97f)
        val rootOffset = tip.y - y - 47f * h
        for (pose in PausePose.entries) {
            val weight = state.weight[pose.ordinal]
            if (weight <= 0f) continue
            val path = paths[pose.ordinal]
            val height = path.last() - 112f
            val wave = if (pose == PausePose.Spring) 5f else 2f
            val sway = breath * if (pose == PausePose.Stretch) 15f else 4f
            for (i in 0..samples) {
                val u = path[i * 2]
                val v = path[i * 2 + 1]
                val pull = ((v - 112f) / height).coerceIn(0f, 1f)
                val ax = x + dir * w * (304f - u + sway * (1f - i.toFloat() / samples))
                val ay = y + h * (v - 65f + wave * (waveX * cosPhase[i] + waveY * sinPhase[i]))
                xs[i] += weight * (ax + (tip.x - ax) * pull)
                ys[i] += weight * (ay + rootOffset * pull - (v - 112f).coerceAtLeast(0f) * h)
            }
        }
        for (i in 1..samples) {
            val dx = xs[i] - xs[i - 1]
            val dy = ys[i] - ys[i - 1]
            lengths[i] = lengths[i - 1] + sqrt(dx * dx + dy * dy)
        }
        val count = ceil(lengths.last() / max(1.4f, cell * .96f)).toInt().coerceIn(2, 300)
        var j = 1
        for (i in 0..count) {
            val d = lengths.last() * i / count
            while (j < samples && lengths[j] < d) j++
            val step = (lengths[j] - lengths[j - 1]).coerceAtLeast(.001f)
            val dx = (xs[j] - xs[j - 1]) / step
            val dy = (ys[j] - ys[j - 1]) / step
            val along = d - lengths[j - 1]
            row(xs[j - 1] + dx * along, ys[j - 1] + dy * along, dy, -dx, 1f - i.toFloat() / count)
        }
    }
}
