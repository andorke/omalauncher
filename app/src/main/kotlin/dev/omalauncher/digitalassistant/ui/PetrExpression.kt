package dev.omalauncher.digitalassistant.ui

import androidx.compose.ui.graphics.Color
import dev.omalauncher.R
import dev.omalauncher.digitalassistant.physics.NeckTrick
import dev.omalauncher.voice.live.PetrCall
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

internal fun petrInk(color: Color, muted: Float): Color {
    if (muted <= 0f) return color
    val gray = (.213f * color.red + .715f * color.green + .072f * color.blue) * .72f
    fun channel(value: Float) = if (muted >= 1f) gray else value + (gray - value) * muted
    return Color(channel(color.red), channel(color.green), channel(color.blue), color.alpha)
}

internal class PetrExpression(private val random: Random = Random.Default, muted: Float = 0f) {
    var quietInk = muted
        private set
    private var liveFrame = false
    fun ink(color: Color) = petrInk(color, quietInk)

    internal fun microphone(muted: Boolean, dt: Float, snap: Boolean) {
        val target = if (muted) 1f else 0f
        val step = if (snap) 1f else dt / .19f
        quietInk += (target - quietInk).coerceIn(-step, step)
    }

    private val order = IdleExpression.entries.toMutableList()
    private var next = order.size
    private var elapsed = 0f
    private var age = 0f
    var idle: IdleExpression? = null
        private set
    private var settle = 0f
    private var clock = 0f
    val orbitAngle get() = clock * 4f
    var courier = 1f
        private set
    private var sentAge = 0f
    val dispatch get() = if (sentAge <= 0f) -1f else 1f - sentAge / .68f
    private var attention = 0f
    var neck = EmotionNeckChoreography(0f, 0f, 0f, 0f, 0f)
        private set
    var crownTilt = 0f
        private set
    var crownRise = 0f
        private set
    var alert = 0f
        private set
    var turn = 0f
        private set
    var listeningNod = 0f
        private set
    private var wasHearing = false
    private var sinceNod = 1f
    var surprise = 0f
        private set
    var sent = 0f
        private set
    var pride = 0f
        private set
    var thought = 0f
        private set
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

    fun listen(dt: Float, listening: Boolean, hearing: Boolean, reduced: Boolean) {
        val target = if (listening) 1f else 0f
        val speed = if (listening) 9f else 16f
        turn += (target - turn) * if (reduced) 1f else 1f - exp(-speed * dt)
        if (hearing && !wasHearing && sinceNod >= .7f) sinceNod = 0f
        wasHearing = hearing
        sinceNod = if (reduced) 1f else sinceNod + dt
        listeningNod = if (sinceNod < .42f) {
            val dip = sin(PI.toFloat() * sinceNod / .42f)
            dip * dip * turn
        } else 0f
    }

    fun catching(frame: CrownFrame, kind: CrownCatch, t: Float, initialTurn: Float) {
        turn = initialTurn
        openness = 1f - frame.blink
        lookX = if (kind == CrownCatch.Bill) .32f else -.04f
        lookY = if (kind == CrownCatch.Head) -.38f + .35f * frame.lift else .17f - .21f * frame.lift
        smile = if (t > kind.contact) .9f else 0f
    }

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

    fun step(
        base: GooseEmotion, dt: Float, allowIdle: Boolean, reduced: Boolean, flying: Boolean, landing: Float,
        attentive: Boolean = false, level: Float = 0f, live: PetrCall? = null,
    ) {
        microphone(live?.muted == true, dt, reduced || !liveFrame || live == null)
        liveFrame = live != null
        if (base != emotion) {
            age = 0f
            emotion = base
            settle = if (reduced) 0f else .38f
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
        val amount = if (reduced) 1f else 1f - exp(-dt * if (scene == null) 15f else 24f)
        val follow = if (reduced) 1f else 1f - exp(-dt * 12f)
        if (!reduced) clock += dt
        attention += ((if (attentive && !reduced) 1f else 0f) - attention) * follow
        thought += ((if (base == GooseEmotion.Think && !reduced) 1f else 0f) - thought) * follow
        val gesture = if (reduced) 0f else sin(clock * 2.45f)
        val incline = if (reduced) 0f else sin(clock * 1.65f)
        val listening = live != null && !live.muted && !live.closed && !flying &&
            (base == GooseEmotion.Listen || base == GooseEmotion.Wake) && (!live.working || attentive)
        listen(dt, listening, attentive && listening, reduced)
        val nod = if (live == null) attention * (.5f + .5f * gesture) else listeningNod
        val submitted = !reduced && live?.status == R.string.petr_call_submitted
        sentAge = if (submitted) sentAge + dt else 0f
        val uncertain = live?.status == R.string.petr_status_unverified && !attentive && base == GooseEmotion.Listen
        val sigh = if (base == GooseEmotion.Error && !reduced) sin(PI.toFloat() * (time / .9f).coerceIn(0f, 1f)) else 0f
        courier = if (reduced) 1f else .5f + .5f * cos(clock * 4.5f)
        val target = GooseFacePainter.emotionNeckChoreography(
            base, if (reduced) 0f else if (live != null && base == GooseEmotion.Done) time * .52f else clock, 1f, 1f, if (reduced) 0f else level, compact = false, inBlackBg = true,
        )
        fun approach(from: Float, to: Float) = from + (to - from) * follow
        neck = EmotionNeckChoreography(
            approach(neck.headDx, target.headDx + 1.15f * turn + .8f * attention),
            approach(neck.headDy, target.headDy + .65f * nod + (if (live != null) .85f * sigh else 0f)),
            approach(neck.pitchRad, target.pitchRad),
            approach(neck.midDx, target.midDx - attention * .9f),
            approach(neck.midDy, target.midDy + .6f * nod),
        )
        surprise = approach(surprise, if (!reduced && live?.surprised == true) 1f else 0f)
        sent = approach(sent, if (submitted) 1f else 0f)
        pride = approach(pride, if (!reduced && live != null && base == GooseEmotion.Done) 1f else 0f)
        crownTilt = approach(crownTilt, when (base) {
            GooseEmotion.Error -> if (live != null) .78f * sigh else if (reduced) 0f else sin(time * 11f) * .85f
            GooseEmotion.Sleep -> 1.25f
            GooseEmotion.Cool -> -.95f
            GooseEmotion.Think -> -.78f + .36f * gesture
            GooseEmotion.Listen -> if (uncertain) 0f else .27f * incline + nod * .34f
            GooseEmotion.Party -> sin(time * 11f) * .8f
            else -> 0f
        })
        crownRise = approach(crownRise, when (base) {
            GooseEmotion.Shock -> 1.4f - sin(time * 12f) * .35f
            GooseEmotion.Error -> if (live != null) -.34f * sigh else 1.1f - sin(time * 10f) * .35f
            GooseEmotion.Rage -> .7f - sin(time * 20f) * .3f
            GooseEmotion.Done -> if (live != null) sin(PI.toFloat() * time.coerceAtMost(1f)) else abs(sin(time * 7.2f - .45f)) * 1.2f
            GooseEmotion.Think -> .55f + .42f * gesture
            GooseEmotion.Listen -> if (uncertain) 0f else .36f * attention
            else -> 0f
        })
        alert = approach(alert, if (base == GooseEmotion.Rage || base == GooseEmotion.Error) 1f else 0f)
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
                live != null && surprise > .05f -> pose(1.1f, -.21f, -.12f, pitch = -.2f * surprise)
                uncertain -> pose(.48f, .32f, -.08f, lid = -.26f)
                live != null && base == GooseEmotion.Listen -> {
                    val nest = live.pause.weight[PausePose.Nest.ordinal]
                    val close = live.pause.weight[PausePose.Close.ordinal]
                    pose(1f - .98f * nest - close * (.24f + .18f * gesture), .06f * incline - .06f * close,
                        .03f + .1f * nod, pitch = .026f * incline - .188f * turn + .14f * nod)
                }
                live != null && base == GooseEmotion.Think ->
                    pose(.88f, .32f * cos(orbitAngle), -.23f + .12f * sin(orbitAngle), pitch = -.07f * incline)
                live != null && base == GooseEmotion.Work ->
                    pose(.76f, .28f * (1f - courier), .32f - .28f * courier, pitch = .1f * (1f - courier), lid = .14f)
                live != null && base == GooseEmotion.Error ->
                    pose(.78f * (1f - 1.5f * sigh).coerceAtLeast(0f), y = .18f, bill = .12f * sigh, pitch = .23f * sigh)
                live != null && base == GooseEmotion.Done -> pose(.25f, .16f, pitch = -.24f, happy = 1f)
                live != null && base == GooseEmotion.Suspicious -> pose(.84f, .19f, .12f, pitch = .27f, lid = -.18f)
                live != null && base == GooseEmotion.Speak -> pose(.91f, .14f, pitch = -.16f * level, happy = .3f)
                else -> when (base) {
                    GooseEmotion.Sleep -> pose(0f)
                    GooseEmotion.Wake -> pose(if (!reduced && (age in .05f..0.12f || age in .24f..0.3f)) 0f else 1.08f, .2f, .12f)
                    GooseEmotion.Listen -> pose(
                        1f + .08f * attention, .17f + .08f * incline, .08f + .1f * nod,
                        pitch = .045f + .09f * incline + .08f * nod, lid = -.09f * attention,
                    )
                    GooseEmotion.Think -> pose(
                        .85f + .08f * gesture, .24f * gesture, -.24f,
                        pitch = -.035f - .06f * incline, lid = -.16f + .07f * gesture,
                    )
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
