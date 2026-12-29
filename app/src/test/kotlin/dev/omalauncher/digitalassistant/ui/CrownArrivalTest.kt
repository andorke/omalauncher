package dev.omalauncher.digitalassistant.ui

import dev.omalauncher.digitalassistant.state.DockEdge
import org.junit.Assert.*
import org.junit.Test

class CrownArrivalTest {
    private val start = 3_540_000_000L

    private fun CrownArrival.at(ms: Int, edge: DockEdge = DockEdge.Bottom, w: Float = 400f, enabled: Boolean = true) {
        frame(start + ms * 1_000_000L, edge, w, 840f, 1f, enabled)
    }

    @Test fun fallingCrownSpeedsUpThenTransfersWeightExactlyOnce() {
        val a = CrownArrival()
        a.at(0)
        val heights = listOf(1940, 2220, 2500).map { a.at(it); a.fall }
        assertTrue(heights[2] - heights[1] > heights[1] - heights[0])
        assertEquals(79f, a.maxPitch * 4.84f, 1f)
        a.at(2721)
        assertFalse(a.airborne)
        assertEquals(1f, a.fall, .0001f)
        a.at(2761)
        assertTrue(a.press > .9f)
        a.at(2899)
        assertTrue(a.press in -.25f..0f)
        a.at(3090)
        assertFalse(a.active)
        a.at(3400)
        assertFalse(a.active)
    }

    @Test fun tossHasTimeToReadAndNoPauseAtTheTop() {
        for (edge in DockEdge.entries) {
            val a = CrownArrival()
            a.at(0, edge)
            a.at(320, edge)
            assertFalse(a.airborne)
            assertTrue(a.press > 0f)
            a.at(620, edge)
            assertTrue(a.airborne)
            assertTrue(a.reach > 0f)
            a.at(1920, edge)
            assertTrue(a.fall > 0f)
            a.at(2700, edge)
            assertTrue(a.airborne)
            a.at(2721, edge)
            assertFalse(a.airborne)
            a.at(2761, edge)
            assertTrue(a.press > 0f)
        }
    }

    @Test fun interruptionCannotReplayOrStrikeALaterTarget() {
        for (ms in listOf(0, 260, 850, 1310, 1480, 2000, 2721, 2890)) for (reason in 0..3) {
            val a = CrownArrival()
            a.at(0)
            a.at(ms)
            when (reason) {
                0 -> a.cancel()
                1 -> a.at(ms, enabled = false)
                2 -> a.at(ms, DockEdge.Right)
                else -> a.at(ms, w = 360f)
            }
            a.at(2900)
            assertFalse(a.active)
            assertEquals(0f, a.press)
            assertFalse(a.airborne)
        }
        val fresh = CrownArrival()
        fresh.at(0)
        fresh.at(1000)
        assertTrue(fresh.airborne)
        fresh.at(10_000)
        assertFalse(fresh.active)
    }

    @Test fun exactTargetsAfterFallAtEveryRefreshRate() {
        for (edge in listOf(DockEdge.Bottom, DockEdge.Left, DockEdge.Right)) for (hz in listOf(30, 60, 90, 120)) {
            val a = CrownArrival()
            var phase = 0f
            for (frame in 0..4 * hz) {
                a.at(frame * 1000 / hz, edge)
                assertTrue(a.fall >= phase)
                phase = a.fall
                if (a.time < .11f) assertEquals(0f, a.press)
                if (a.airborne) assertTrue(a.active)
            }
            assertEquals(1f, phase)
            assertFalse(a.active)
        }
    }
}
