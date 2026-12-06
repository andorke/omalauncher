package dev.omalauncher.ui.home

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

internal enum class GooseIdleGesture(val durationMs: Long, val minimumPauseMs: Long, val maximumPauseMs: Long) {
    Blink(180L, 3_000L, 7_000L),
    LookAside(620L, 5_000L, 9_000L),
    HeadTilt(660L, 8_000L, 14_000L),
    Stretch(850L, 18_000L, 30_000L),
    Step(620L, 12_000L, 20_000L),
    Breathe(1_900L, 6_000L, 10_000L),
}

internal data class GooseIdleEvent(val gesture: GooseIdleGesture, val waitMs: Long, val doubleBlink: Boolean = false) {
    val durationMs: Long get() = gesture.durationMs * if (doubleBlink && gesture == GooseIdleGesture.Blink) 2 else 1
}

internal class GooseIdleSchedule(seed: Int, breathingOnly: Boolean = false) {
    private val random = Random(seed)
    private val gestures = if (breathingOnly) listOf(GooseIdleGesture.Breathe) else GooseIdleGesture.entries
    private val due = LongArray(gestures.size) { interval(gestures[it]) }
    private var now = 0L

    private fun interval(gesture: GooseIdleGesture): Long = random.nextLong(gesture.minimumPauseMs, gesture.maximumPauseMs + 1L)

    fun next(): GooseIdleEvent {
        val index = due.indices.minBy { due[it] }
        val gesture = gestures[index]
        val wait = (due[index] - now).coerceAtLeast(450L)
        val event = GooseIdleEvent(gesture, wait, gesture == GooseIdleGesture.Blink && random.nextInt(5) == 0)
        now += wait + event.durationMs
        due[index] = now + interval(gesture)
        for (i in due.indices) {
            if (due[i] <= now + 450L) due[i] = now + interval(gestures[i])
        }
        return event
    }
}

data class GooseIdlePose(
    val eyeOpen: Float = 1f,
    val lookX: Float = 0f,
    val lookY: Float = 0f,
    val headTilt: Float = 0f,
    val bodyLift: Float = 0f,
    val bodyShift: Float = 0f,
    val wing: Float = 0f,
    val leftFoot: Float = 0f,
    val rightFoot: Float = 0f,
    val breath: Float = 0f,
) {
    companion object { val Rest = GooseIdlePose() }
}

internal fun sampleGooseIdle(event: GooseIdleEvent, elapsedMs: Float): GooseIdlePose {
    val t = (elapsedMs / event.durationMs).coerceIn(0f, 1f)
    if (t <= 0f || t >= 1f) return GooseIdlePose.Rest
    val wave = sin(t * PI.toFloat())
    val amount = wave * wave
    return when (event.gesture) {
        GooseIdleGesture.Blink -> {
            val phase = if (event.doubleBlink) (t * 2f) % 1f else t
            val closed = gooseEase(phase, 0f, .38f) * (1f - gooseEase(phase, .56f, 1f))
            GooseIdlePose(eyeOpen = 1f - closed)
        }
        GooseIdleGesture.LookAside -> {
            val hold = gooseEase(t, 0f, .28f) * (1f - gooseEase(t, .66f, 1f))
            GooseIdlePose(lookX = .58f * hold, lookY = -.24f * hold, headTilt = -.06f * amount)
        }
        GooseIdleGesture.HeadTilt -> GooseIdlePose(headTilt = .19f * amount, lookX = -.16f * amount)
        GooseIdleGesture.Stretch -> GooseIdlePose(bodyLift = -4f * amount, wing = .8f * amount, headTilt = -.07f * amount)
        GooseIdleGesture.Step -> GooseIdlePose(
            bodyShift = sin(t * 2f * PI.toFloat()) * amount * 3f,
            leftFoot = sin((t * 2f).coerceAtMost(1f) * PI.toFloat()).coerceAtLeast(0f),
            rightFoot = sin(((t - .5f) * 2f).coerceAtLeast(0f) * PI.toFloat()).coerceAtLeast(0f),
        )
        GooseIdleGesture.Breathe -> GooseIdlePose(breath = amount)
    }
}
