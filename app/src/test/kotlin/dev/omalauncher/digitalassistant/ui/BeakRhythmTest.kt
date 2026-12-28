package dev.omalauncher.digitalassistant.ui

import androidx.compose.ui.unit.dp
import dev.omalauncher.digitalassistant.state.VoiceInputLevels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeakRhythmTest {
    @Test fun pocketKeepsFourTargetsAndTheDeckGetsItsOwnWidth() {
        for (width in listOf(160, 198, 232, 320, 368, 680)) {
            val collapsed = callPocketContentWidth(width.dp, false)
            assertEquals(minOf(200, width).dp, collapsed)
            assertEquals(width.dp, callPocketContentWidth(width.dp, true))
            assertEquals(collapsed, callPocketContentWidth(width.dp, false))
        }
    }

    @Test fun callWaveStaysAboveControlsAndShrinksWhenThereIsNoRoom() {
        val lane = requireNotNull(callWaveLane(112f, 142f, 10f, 300f, 1f))
        assertTrue(lane.bottom <= 138f)
        assertTrue(lane.top < 112f)
        assertEquals(10f, lane.left, 0f)
        assertEquals(300f, lane.right, 0f)
        assertEquals(null, callWaveLane(156f, 142f, 10f, 300f, 1f))
        val raised = requireNotNull(callWaveLane(156f, 142f, 10f, 300f, 1f, fromSide = true))
        assertTrue(raised.bottom < 142f)
        assertEquals(null, callWaveLane(200f, 142f, 10f, 300f, 1f, fromSide = true))
        assertEquals(null, callWaveLane(112f, 142f, 20f, 30f, 1f))
    }

    @Test fun liveTrailReachesTheFreeEdgeAtEitherDensityAndStaysInsideItsBuffers() {
        assertEquals(287f, callWaveLength(292f, 1f), .01f)
        assertEquals(574f, callWaveLength(584f, 2f), .01f)
        assertEquals(0f, callWaveLength(-4f, 1f), 0f)
        assertEquals(0f, callWaveLength(2f, 1f), 0f)
        assertEquals(70, waveColumns(287f, 1f, true))
        assertEquals(48, waveColumns(287f, 1f, false))
        for (width in 1..2000) {
            val n = waveColumns(width.toFloat(), 1f, true)
            assertTrue(n in 4..96)
            val counts = IntArray(5)
            for (i in 0 until n) counts[i * counts.size / n]++
            assertTrue(counts.all { it * 7 * 2 <= WAVE_BUCKET_FLOATS })
        }
    }

    @Test fun mouthAndTrailIgnoreBriefGapsAndReleaseEvenlyAtDifferentFrameRates() {
        for (frame in listOf(8, 11, 16, 33)) {
            val motion = CallSpeechMotion()
            motion.step(frame.toFloat(), true, 1f)
            assertTrue(motion.bill > 0f && motion.bill < .69f)
            repeat(260 / frame) { motion.step(frame.toFloat(), true, 1f) }
            assertTrue(motion.bill > .99f)
            assertEquals(1f, motion.opacity, 0f)
            motion.step(32f, false, 0f)
            assertTrue(motion.bill in .5f.. .87f)
            assertTrue(motion.opacity > .7f)
            repeat(190 / frame) { motion.step(frame.toFloat(), false, 0f) }
            assertEquals(0f, motion.opacity, 0f)
            assertEquals(0f, motion.bill, 0f)
            motion.step(60f, true, 1f)
            motion.reset()
            assertEquals(0f, motion.bill, 0f)
            assertEquals(0f, motion.opacity, 0f)
        }
    }

    private val rhythm = BeakRhythm()

    private fun start() {
        rhythm.reset()
        rhythm.sample(0, 0f)
        rhythm.sample(90, 0f)
        rhythm.sample(100, .85f)
    }

    @Test fun pulsesUseElapsedTimeAndKeepTheFirstNodWhenTheNextOneLands() {
        for (frame in listOf(8, 16, 25, 33)) {
            rhythm.reset()
            for (ms in 0..800 step frame) {
                val high = ms in 100..215 || ms in 350..466
                rhythm.sample(ms.toLong(), if (high) .9f else 0f)
                if (ms in 320..445) assertEquals(BeakAccent.Single, rhythm.accent)
                if (ms in 580..800) assertEquals(BeakAccent.Double, rhythm.accent)
            }
            assertTrue(rhythm.firstAt < rhythm.secondAt)
        }
    }

    @Test fun aDroppedFrameDoesNotHideTheValleyOrReplayAStaleSession() {
        val levels = VoiceInputLevels()
        repeat(30) { levels.record(it.toLong(), .98f) }
        levels.record(40, 0f)
        levels.record(135, .94f)
        levels.record(242, .1f)
        levels.record(360, .8f)
        levels.record(463, .1f)
        levels.after(39) { at, raw -> rhythm.sample(at, raw) }
        rhythm.sample(535, .1f)
        assertEquals(BeakAccent.Double, rhythm.accent)
        rhythm.reset()
        levels.after(535) { _, _ -> error("stale input") }
        assertEquals(null, rhythm.accent)
    }

    @Test fun theFirstPeakMustBeShortAndSeparatedByARealValley() {
        for (duration in listOf(59, 60, 260, 261, 419)) {
            start()
            rhythm.sample(100L + duration, .12f)
            rhythm.sample(154L + duration, 0f)
            assertEquals(null, rhythm.accent)
            rhythm.sample(155L + duration, 0f)
            assertEquals(if (duration in 60..260) BeakAccent.Single else null, rhythm.accent)
        }
        start()
        rhythm.sample(204, 0f)
        rhythm.sample(252, .9f)
        rhythm.sample(315, 0f)
        rhythm.sample(374, 0f)
        assertEquals(BeakAccent.Single, rhythm.accent)
    }

    @Test fun doubleWindowAndLongSecondPulse() {
        for (interval in listOf(139, 140, 360, 361)) {
            start()
            rhythm.sample(170, 0f)
            rhythm.sample(225, 0f)
            rhythm.sample(100L + interval, .8f)
            rhythm.sample(180L + interval, 0f)
            rhythm.sample(240L + interval, 0f)
            assertEquals(if (interval in 140..360) BeakAccent.Double else BeakAccent.Single, rhythm.accent)
        }
        start()
        rhythm.sample(170, 0f)
        rhythm.sample(230, 0f)
        rhythm.sample(300, .9f)
        rhythm.sample(610, .9f)
        assertTrue(rhythm.accent != BeakAccent.Double)
        rhythm.sample(900, .9f)
        assertEquals(null, rhythm.accent)
    }

    @Test fun aLongNoteOnlyFiresOnceAndNeedsSilenceToRearm() {
        start()
        rhythm.sample(519, .89f)
        assertEquals(null, rhythm.accent)
        rhythm.sample(520, .89f)
        assertEquals(BeakAccent.Sustained, rhythm.accent)
        for (t in 600..3400 step 25) rhythm.sample(t.toLong(), .89f)
        assertEquals(null, rhythm.accent)
        rhythm.sample(3450, 0f)
        rhythm.sample(3700, .88f)
        rhythm.sample(3800, 0f)
        rhythm.sample(3860, 0f)
        assertEquals(BeakAccent.Single, rhythm.accent)
    }

    @Test fun silenceClicksNoiseAndInvalidSamplesAreNotAccents() {
        for (i in 0..100) rhythm.sample(i * 16L, .97f)
        assertEquals(null, rhythm.accent)
        for (level in listOf(.3f, .61f, Float.NaN, Float.POSITIVE_INFINITY)) {
            rhythm.reset()
            for (i in 0..100) rhythm.sample(i * 16L, if (i < 9) 0f else level)
            assertEquals(null, rhythm.accent)
        }
        start()
        rhythm.sample(156, 0f)
        rhythm.sample(300, 0f)
        assertEquals(null, rhythm.accent)
        start()
        rhythm.sample(200, 0f)
        rhythm.reset()
        rhythm.sample(320, 0f)
        assertEquals(null, rhythm.accent)
    }
}
