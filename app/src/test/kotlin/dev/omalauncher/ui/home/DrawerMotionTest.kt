package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerMotionTest {
    @Test fun releasingAShortSlowDragReturnsToWhereItStarted() {
        assertTrue(drawerSettlesOpen(.88f, startedOpen = true, 0f, 800f))
        assertFalse(drawerSettlesOpen(.16f, startedOpen = false, 0f, 800f))
        assertFalse(drawerSettlesOpen(.6f, startedOpen = true, 0f, 800f))
        assertTrue(drawerSettlesOpen(.32f, startedOpen = false, 0f, 800f))
    }

    @Test fun flingingCanReverseAnUnfinishedSlide() {
        assertFalse(drawerSettlesOpen(.88f, startedOpen = true, 900f, 800f))
        assertTrue(drawerSettlesOpen(.16f, startedOpen = false, -900f, 800f))
    }

    @Test fun keyboardFollowsTheSamePixelsInBothDirectionsAndStopsAtSystemBounds() {
        assertEquals(550, drawerImeBottom(700, 150f, 58, 700))
        assertEquals(620, drawerImeBottom(700, 80f, 58, 700))
        assertEquals(58, drawerImeBottom(700, 940f, 58, 700))
        assertEquals(700, drawerImeBottom(700, -20f, 58, 700))
    }

    @Test fun conversationOnlyResizesWhenKeyboardReachesAnEndpoint() {
        assertEquals(0, deckMeasuredImeBottom(220, 0, 620))
        assertEquals(0, deckMeasuredImeBottom(619, 0, 620))
        assertEquals(620, deckMeasuredImeBottom(620, 0, 620))
        assertEquals(0, deckMeasuredImeBottom(510, 620, 0))
        assertEquals(0, deckMeasuredImeBottom(0, 620, 0))
    }

    @Test fun dockLeavesAndReturnsAlongOneCurveWithoutJumps() {
        assertEquals(0f, dockLeave(0f), 0f)
        assertEquals(1f, dockLeave(.45f), 0f)
        assertEquals(1f, dockLeave(1f), 0f)
        assertEquals(0f, dockLeave(-.2f), 0f)
        var previous = 0f
        for (i in 1..100) {
            val now = dockLeave(i / 100f)
            assertTrue(now >= previous)
            assertTrue(now - previous < .06f)
            previous = now
        }
    }

    @Test fun drawerBarActiveDoesNotFlipMidSwipe() {
        val state = LauncherState()
        state.drawerHeightPx = 1000f
        state.dragDrawerBy(-500f)
        assertTrue(state.drawerProgress > 0.35f)
        assertFalse(state.drawerBarActive)
    }
}
