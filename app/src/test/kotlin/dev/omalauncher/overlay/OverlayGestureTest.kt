package dev.omalauncher.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayGestureTest {
    @Test
    fun rightwardDragPastTouchSlopStartsZeroJumpAndTracksOneToOne() {
        val tracker = OverlayDragTracker(touchSlop = 20f)
        tracker.down(100f, 300f)

        assertEquals(OverlayDragAction.None, tracker.move(115f, 302f, viewportWidthPx = 1000f))
        assertEquals(OverlayDragPhase.Tracking, tracker.phase)

        val started = tracker.move(125f, 304f, viewportWidthPx = 1000f)
        assertTrue(started is OverlayDragAction.Started)
        assertEquals(0.005f, (started as OverlayDragAction.Started).progress, 0.0001f)
        assertEquals(OverlayDragPhase.Dragging, tracker.phase)

        val moved = tracker.move(620f, 320f, viewportWidthPx = 1000f)
        assertEquals(OverlayDragAction.Moved(0.5f), moved)

        val clampedHigh = tracker.move(1500f, 320f, viewportWidthPx = 1000f)
        assertEquals(OverlayDragAction.Moved(1f), clampedHigh)

        val clampedLow = tracker.move(50f, 320f, viewportWidthPx = 1000f)
        assertEquals(OverlayDragAction.Moved(0f), clampedLow)

        assertEquals(OverlayDragAction.Ended, tracker.up())
        assertEquals(OverlayDragPhase.Idle, tracker.phase)
    }

    @Test
    fun leftwardDragRejectsSoHorizontalPagerHandlesNextPage() {
        val tracker = OverlayDragTracker(touchSlop = 20f)
        tracker.down(500f, 300f)

        assertEquals(OverlayDragAction.None, tracker.move(460f, 300f, viewportWidthPx = 1000f))
        assertEquals(OverlayDragPhase.Rejected, tracker.phase)
        assertEquals(OverlayDragAction.None, tracker.move(700f, 300f, viewportWidthPx = 1000f))
        assertEquals(OverlayDragAction.None, tracker.up())
    }

    @Test
    fun verticalDragRejectsSoWidgetScrollingAndDrawerAreUntouched() {
        val tracker = OverlayDragTracker(touchSlop = 20f)
        tracker.down(300f, 400f)

        assertEquals(OverlayDragAction.None, tracker.move(308f, 370f, viewportWidthPx = 1000f))
        assertEquals(OverlayDragPhase.Rejected, tracker.phase)
        assertEquals(OverlayDragAction.None, tracker.move(500f, 370f, viewportWidthPx = 1000f))
        assertEquals(OverlayDragAction.None, tracker.up())
    }

    @Test
    fun steepDiagonalDragRejectsUntilHorizontalDominates() {
        val tracker = OverlayDragTracker(touchSlop = 20f, horizontalBias = 1.2f)
        tracker.down(100f, 100f)

        assertEquals(OverlayDragAction.None, tracker.move(125f, 122f, viewportWidthPx = 1000f))
        assertEquals(OverlayDragPhase.Rejected, tracker.phase)
    }

    @Test
    fun cancelDuringDragEmitsEndedAndResetsPhase() {
        val tracker = OverlayDragTracker(touchSlop = 16f)
        tracker.down(50f, 100f)
        assertTrue(tracker.move(80f, 100f, viewportWidthPx = 1000f) is OverlayDragAction.Started)
        assertEquals(OverlayDragAction.Ended, tracker.cancel())
        assertEquals(OverlayDragPhase.Idle, tracker.phase)
        assertEquals(OverlayDragAction.None, tracker.cancel())
    }

    @Test
    fun rtlReversesDragDirectionAndWorkspaceTransform() {
        val tracker = OverlayDragTracker(touchSlop = 20f)
        tracker.down(900f, 300f)

        val started = tracker.move(860f, 300f, viewportWidthPx = 1000f, rtl = true)
        assertEquals(OverlayDragAction.Started(0.02f), started)
        assertEquals(OverlayDragAction.Moved(0.5f), tracker.move(380f, 300f, viewportWidthPx = 1000f, rtl = true))
        assertEquals(OverlayDragAction.Ended, tracker.up())

        val rtlTransform = overlayWorkspaceTransform(0.5f, 1000f, rtl = true)
        assertEquals(-500f, rtlTransform.translationX, 0.01f)
        assertEquals(0.015625f, rtlTransform.alpha, 0.0001f)
        assertEquals(0.125f, rtlTransform.scrimAlpha, 0.0001f)
    }

    @Test
    fun pixelLauncherWorkspaceTransformEndpointsMatchDecelerate3() {
        val atZero = overlayWorkspaceTransform(0f, 1080f)
        assertEquals(0f, atZero.translationX, 0.001f)
        assertEquals(1f, atZero.alpha, 0.001f)
        assertEquals(0f, atZero.scrimAlpha, 0.001f)

        val atOne = overlayWorkspaceTransform(1f, 1080f)
        assertEquals(1080f, atOne.translationX, 0.001f)
        assertEquals(0f, atOne.alpha, 0.001f)
        assertEquals(0.25f, atOne.scrimAlpha, 0.001f)
    }
}
