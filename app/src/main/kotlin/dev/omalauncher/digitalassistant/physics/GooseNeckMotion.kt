package dev.omalauncher.digitalassistant.physics

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class NeckPose(
    val reach: Float = 0f,
    val drop: Float = 0f,
    val pitch: Float = 0f,
    val bend: Float = 0f,
    val wave: Float = 0f,
    val fold: Float = 0f,
) {
    fun blend(other: NeckPose, t: Float): NeckPose {
        if (t >= 1f) return other
        fun mix(a: Float, b: Float) = a + (b - a) * t
        return NeckPose(
            mix(reach, other.reach), mix(drop, other.drop), mix(pitch, other.pitch),
            mix(bend, other.bend), mix(wave, other.wave), mix(fold, other.fold),
        )
    }

    companion object {
        val Rest = NeckPose()
    }
}

internal enum class NeckTrick(val seconds: Float) {
    Periscope(1.16f),
    Accordion(0.94f),
    Ripple(1.24f),
    FigureEight(1.30f),
    DoubleTake(0.96f),
    ;

    fun pose(progress: Float): NeckPose {
        if (progress <= 0f || progress >= 1f) return NeckPose.Rest
        val angle = 2f * PI.toFloat() * progress
        fun pulse(center: Float, radius: Float): Float {
            val x = ((progress - center) / radius).coerceIn(-1f, 1f)
            return (1f - x * x) * (1f - x * x)
        }
        val envelope = pulse(0.5f, 0.5f)
        return when (this) {
            Periscope -> {
                val tuck = pulse(0.21f, 0.21f)
                val rise = pulse(0.51f, 0.32f)
                val scan = pulse(0.48f, 0.20f) - pulse(0.75f, 0.25f)
                NeckPose(1.9f * scan - tuck, 4.1f * tuck - 1.15f * rise, -0.22f * rise + 0.15f * scan, 4.4f * tuck - 2f * scan, -3f * tuck)
            }
            Accordion -> {
                val squeeze = pulse(0.27f, 0.27f) + 0.55f * pulse(0.72f, 0.28f)
                val rebound = pulse(0.49f, 0.18f)
                NeckPose(-1.6f * squeeze, 5.2f * squeeze - rebound, 0.23f * squeeze - 0.18f * rebound, -squeeze, 1.7f * rebound, 3.5f * squeeze)
            }
            Ripple -> {
                val phase = angle * 1.45f
                val wave = envelope * sin(phase)
                val crest = envelope * cos(phase)
                NeckPose(-2f * wave, 1.25f * envelope + crest, 0.21f * crest, 0f, 3.6f * crest, -3.6f * wave)
            }
            FigureEight -> {
                val swing = sin(angle) * pulse(0.5f, 0.56f)
                val nod = sin(2f * angle) * envelope
                NeckPose(2.6f * swing, 1.3f * envelope + 2.5f * nod, 0.31f * swing, -5f * swing, 3.5f * nod)
            }
            DoubleTake -> {
                val jolt = pulse(0.22f, 0.22f) + 0.72f * pulse(0.58f, 0.17f)
                val snap = pulse(0.39f, 0.15f) + 0.48f * pulse(0.8f, 0.2f)
                NeckPose(1.65f * snap - 3.1f * jolt, 2.4f * snap - 0.8f * jolt, 0.28f * snap - 0.24f * jolt, 3.6f * jolt - 2.7f * snap, -3.6f * snap)
            }
        }
    }
}

internal data class CallFlightPose(
    val side: Float,
    val drop: Float,
    val neck: NeckPose,
    val roll: Float,
    val beat: Float,
    val flap: Float,
    val crownLift: Float,
    val crownX: Float,
    val crownSpin: Float,
    val backwards: Boolean,
)

internal enum class CallTrick(val seconds: Float, private val motion: NeckTrick) {
    Roll(1.83f, NeckTrick.Ripple),
    Spring(1.86f, NeckTrick.Accordion),
    Moonwalk(2.18f, NeckTrick.DoubleTake),
    Eight(2.28f, NeckTrick.FigureEight),
    Crown(2.07f, NeckTrick.Periscope);

    fun pose(progress: Float): CallFlightPose {
        val t = progress.coerceIn(0f, 1f)
        fun smooth(from: Float, to: Float): Float {
            val u = ((t - from) / (to - from)).coerceIn(0f, 1f)
            return u * u * (3f - 2f * u)
        }
        val step = smooth(0f, 1f)
        val arc = 4f * step * (1f - step)
        val angle = 2f * PI.toFloat() * t
        val wave = sin(2f * angle)
        val stride = if (this == Moonwalk) angle * 5f else angle * 2f
        val travel = 2f * step - 1f
        var side = travel * (.3f + .7f * travel * travel)
        var drop = 16f + 4f * arc
        var roll = 0f
        var lift = 1.4f * arc
        var drift = 0f
        var spin = 0f
        when (this) {
            Roll -> {
                drop += 4f * arc
                roll = 2f * PI.toFloat() * smooth(.22f, .78f)
            }
            Spring -> {
                val bounce = cos(2f * angle)
                drop += arc * (6f * bounce - 1f)
                roll = .4f * wave * arc
                lift = arc * (2f + 1.7f * bounce)
            }
            Moonwalk -> {
                side += .17f * arc * sin(3f * angle)
                drop += arc * (2.5f + 1.45f * cos(stride))
                roll = arc * (.34f + .18f * sin(stride))
            }
            Eight -> {
                val loop = smooth(.15f, .85f) * 2f * PI.toFloat()
                side = smooth(0f, .19f) - 1f + smooth(.81f, 1f) - .36f * sin(loop)
                drop += arc * 5.2f * sin(loop * 2f)
                roll = arc * .64f * cos(loop)
            }
            Crown -> {
                val toss = smooth(.11f, .89f)
                lift = 8f * 4f * toss * (1f - toss)
                drift = 8f * sin(2f * PI.toFloat() * toss) * arc
                spin = 4f * PI.toFloat() * toss
                drop += arc * 2.4f * cos(3f * angle)
            }
        }
        val neck = motion.pose(t).copy(reach = 0f, drop = 0f)
        return CallFlightPose(side, drop, neck, roll, stride, arc * (.55f - .45f * cos(3f * angle)),
            lift, drift, spin, this == Moonwalk)
    }
}

internal class GooseNeckMotion {
    private var idleIndex = 0
    private var idle = false
    private var trick = NeckTrick.Periscope
    private var elapsed = trick.seconds
    private var start = NeckPose.Rest
    var pose = NeckPose.Rest
        private set
    val active get() = elapsed < trick.seconds

    fun playIdle(next: NeckTrick? = null): Boolean {
        if (active) return false
        idleIndex = (idleIndex + 2) % NeckTrick.entries.size
        play(next ?: NeckTrick.entries[idleIndex])
        idle = true
        return true
    }

    fun play(next: NeckTrick) {
        idle = false
        start = pose
        trick = next
        elapsed = 0f
    }

    fun step(dt: Float, enabled: Boolean, allowIdle: Boolean = true, sleeping: Boolean = false) {
        if (!active) return
        elapsed = if (enabled && (!idle || allowIdle)) elapsed + dt * (if (idle) 0.79f else 1f) else trick.seconds
        val t = (elapsed / 0.14f).coerceAtMost(1f)
        val target = trick.pose(elapsed / trick.seconds)
        pose = start.blend(if (idle) NeckPose.Rest.blend(target, if (sleeping) .34f else .78f) else target, t * t * (3f - 2f * t))
    }
}
