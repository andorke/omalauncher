package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GooseIdleMotionTest {
    @Test fun sleepingAndSettledPosesOnlyBreatheWithLongPauses() {
        val schedule = GooseIdleSchedule(23, breathingOnly = true)
        repeat(12) {
            val event = schedule.next()
            assertEquals(GooseIdleGesture.Breathe, event.gesture)
            assertTrue(event.waitMs in 6_000L..10_000L)
        }
    }

    @Test fun idleScheduleHasRealPausesAndDeterministicGestures() {
        val first = GooseIdleSchedule(17)
        val second = GooseIdleSchedule(17)
        val seen = mutableSetOf<GooseIdleGesture>()
        repeat(40) {
            val event = first.next()
            assertEquals(event, second.next())
            assertTrue(event.waitMs >= 450L)
            seen += event.gesture
        }
        assertEquals(GooseIdleGesture.entries.toSet(), seen)
    }

    @Test fun everyGestureReturnsToRestWithoutOvershootingTheEyes() {
        for (gesture in GooseIdleGesture.entries) {
            val event = GooseIdleEvent(gesture, 1_000L)
            assertEquals(GooseIdlePose(), sampleGooseIdle(event, 0f))
            assertEquals(GooseIdlePose(), sampleGooseIdle(event, event.durationMs.toFloat()))
            for (step in 0..20) {
                assertTrue(sampleGooseIdle(event, event.durationMs * step / 20f).eyeOpen in 0f..1f)
            }
        }
    }
}
