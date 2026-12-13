package dev.omalauncher.digitalassistant.ui

import dev.omalauncher.digitalassistant.physics.NeckTrick
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

internal enum class IdleExpression(val seconds: Float, val trick: NeckTrick? = null) {
    Caught(1.16f),
    Chase(1.32f),
    DoubleTake(1.18f, NeckTrick.DoubleTake),
    Lookout(1.42f, NeckTrick.Periscope),
    Hiccup(1.14f, NeckTrick.Accordion),
    Sneeze(1.32f),
    Stretch(1.58f, NeckTrick.FigureEight),
    Proud(1.06f),
    NodOff(1.31f),
    Peek(.94f),
    Yawn(1.48f),
    Ripple(1.5f, NeckTrick.Ripple),
}

internal class PetrExpression(private val random: Random = Random.Default) {
    private val order = IdleExpression.entries.toMutableList()
    private var next = order.size
    private var elapsed = 0f
    private var age = 0f
    var idle: IdleExpression? = null
        private set
    private var settle = 0f
    val animating get() = idle != null || settle > 0f
    var emotion = GooseEmotion.Cool
        private set
    var openness = 1f
        private set
    var lookX = 0f
        private set
    var lookY = 0f
        private set
    var beak = 0f
        private set
    var tilt = 0f
        private set
    var brow = 0f
        private set
    var smile = 0f
        private set

    fun startIdle(): IdleExpression {
        if (next == order.size) {
            val last = order.last()
            order.shuffle(random)
            if (order.first() == last) order.add(order.removeAt(0))
            next = 0
        }
        elapsed = 0f
        return order[next++].also { idle = it }
    }

    fun step(base: GooseEmotion, dt: Float, allowIdle: Boolean, reduced: Boolean, flying: Boolean, landing: Float) {
        if (base != emotion) {
            age = 0f
            emotion = base
            settle = .20f
        }
        age += dt
        elapsed += dt
        settle -= dt
        if (idle != null && (!allowIdle || reduced || elapsed >= (idle?.seconds ?: 0f))) {
            idle = null
            settle = if (reduced) 0f else .2f
        }
        val scene = idle
        val phase = if (scene == null) 0f else elapsed / scene.seconds
        val angle = phase * 2f * PI.toFloat()
        val pulse = sin(angle * .5f)
        fun blink(at: Float, width: Float = .065f) = ((width - abs(phase - at)) / width).coerceIn(0f, 1f)
        val time = if (reduced) 0f else age
        val amount = if (reduced) 1f else 1f - exp(-dt * 24f)
        fun pose(eye: Float, x: Float = 0f, y: Float = 0f, bill: Float = 0f, pitch: Float = 0f, lid: Float = 0f, happy: Float = 0f) {
            openness += (eye.coerceIn(0f, 1.1f) - openness) * amount
            lookX += (x - lookX) * amount
            lookY += (y - lookY) * amount
            beak += (bill - beak) * amount
            tilt += (pitch - tilt) * amount
            brow += (lid - brow) * amount
            smile += (happy - smile) * amount
        }
        when (scene) {
            IdleExpression.Caught -> pose(if (phase < .53f) .56f else 1.1f, if (phase < .56f) .31f else -.09f, pitch = -.09f * pulse)
            IdleExpression.Chase -> pose(1f - blink(.76f), .31f * sin(angle), .22f * cos(angle), pitch = .11f * sin(angle))
            IdleExpression.DoubleTake -> pose(1f - blink(.45f), if (phase in .23f..0.56f) -.32f else .27f, lid = -.16f * pulse)
            IdleExpression.Lookout -> pose(.64f + pulse * .42f, .29f * sin(angle), -.19f, pitch = -.11f * pulse)
            IdleExpression.Hiccup -> pose(1f - blink(.3f, .14f), bill = blink(.37f, .19f), pitch = -.17f * blink(.4f, .18f))
            IdleExpression.Sneeze -> pose(1f - blink(.53f, .48f), bill = .72f * blink(.51f, .31f), pitch = -.15f * pulse, happy = blink(.72f, .24f))
            IdleExpression.Stretch -> pose(.87f, .25f * sin(angle), .18f * sin(angle * 2f), pitch = .06f * sin(angle))
            IdleExpression.Proud -> pose(1f - .51f * pulse, .15f, .25f, pitch = -.24f * pulse, lid = -.2f * pulse)
            IdleExpression.NodOff -> pose(if (phase < .67f) 1f - 2f * phase else 1.1f, y = .18f, pitch = if (phase < .67f) phase * .43f else -.06f)
            IdleExpression.Peek -> pose(.51f * pulse, .28f * pulse, lid = -.12f * pulse)
            IdleExpression.Yawn -> pose(1f - pulse * 1.28f, bill = pulse * pulse, pitch = -.22f * pulse, happy = pulse)
            IdleExpression.Ripple -> pose(1f - blink(.62f, .22f), y = .19f, pitch = .13f * sin(angle), happy = pulse)
            null -> when {
                flying -> pose(.55f, .28f, -.06f, .4f, lid = .26f)
                !reduced && landing < .14f -> pose(0f, happy = 1f)
                else -> when (base) {
                    GooseEmotion.Sleep -> pose(0f)
                    GooseEmotion.Wake -> pose(if (!reduced && (age in .05f..0.12f || age in .24f..0.3f)) 0f else 1.08f, .2f, .12f)
                    GooseEmotion.Listen -> pose(1.04f, .22f, .16f, pitch = .09f)
                    GooseEmotion.Think -> pose(.86f, .22f * sin(time * 2.4f), -.25f, pitch = -.1f, lid = -.12f)
                    GooseEmotion.Work -> pose(.68f, .21f * sin(time * 3f), .2f, lid = .16f)
                    GooseEmotion.Suspicious -> pose(.74f, .21f, .18f, pitch = -.09f, lid = -.33f)
                    GooseEmotion.Speak -> pose(.83f, .15f, happy = .3f)
                    GooseEmotion.Done, GooseEmotion.Love -> pose(0f, happy = 1f, pitch = .14f * sin(6f * time.coerceAtMost(.52f)))
                    GooseEmotion.Error -> pose(1.1f, y = -.07f, bill = if (time < .38f) .78f else .08f, lid = -.17f)
                    GooseEmotion.Shock -> pose(1.06f, .08f, .21f, .34f)
                    GooseEmotion.Rage -> pose(.64f, .18f, bill = .55f, lid = .43f)
                    GooseEmotion.Party -> pose(1f, .27f * cos(8f * time), -.24f * sin(8f * time), .34f)
                    GooseEmotion.Cool -> pose(.95f)
                }
            }
        }
    }
}
