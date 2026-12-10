package dev.omalauncher.ui.home

import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DockFolderHostTest {
    @Test fun tapOnAnotherFolderOnlyClosesTheCurrentOneAndAClosingOneYieldsToTheNext() {
        val first = DockFolderRef(0, "dock:0")
        val second = DockFolderRef(1, "dock:1")
        val session = FolderSession()
        assertEquals(FolderTapResult.Opened, session.tap(first, null))
        assertEquals(FolderTapResult.Dismissed, session.tap(second, null))
        val closing = session.closing.single()
        assertEquals(FolderPhase.Closing, closing.phase)
        assertEquals(first.key, closing.ref.key)
        assertEquals(FolderTapResult.Opened, session.tap(second, null))
        assertEquals(second.key, session.active?.ref?.key)
        assertEquals(FolderPhase.Opening, session.active?.phase)
        session.markClosed(closing.id)
        assertEquals(second.key, session.active?.ref?.key)
        assertEquals(FolderPhase.Opening, session.active?.phase)
    }

    @Test fun aFolderInEitherLocationBlocksTheOtherUntilItIsClosing() {
        val state = LauncherState()
        assertEquals(FolderTapResult.Opened, state.folders.tap(HomeFolderRef("folder:1"), null))
        assertEquals(FolderTapResult.Dismissed, state.folders.tap(DockFolderRef(0, "dock:0"), null))
        assertNull(state.folders.active)
        assertEquals(1, state.folders.closing.size)
        assertEquals(FolderTapResult.Opened, state.folders.tap(DockFolderRef(0, "dock:0"), null))
        assertEquals("dock:0", state.folders.active?.ref?.key)
    }

    @Test fun launchClosesThePanelWithoutWaitingForAFrame() {
        val first = DockFolderRef(0, "dock:0")
        val session = FolderSession()
        session.tap(first, null)
        session.startNaming()
        assertTrue(session.naming)
        assertEquals(setOf(first.key), session.hiddenKeys())

        val lift = mutableFloatStateOf(1f)
        session.closeAfterLaunch(lift)

        assertEquals(0f, lift.floatValue, 0f)
        assertNull(session.active)
        assertFalse(session.naming)
        assertTrue(session.hiddenKeys().isEmpty())
    }

    @Test fun shiftDockBoundsAfterRemovalKeepsRemainingIndicesAligned() {
        val r0 = Rect(10f, 900f, 58f, 948f)
        val r1 = Rect(110f, 900f, 158f, 948f)
        val r2 = Rect(210f, 900f, 258f, 948f)
        val bounds = linkedMapOf("dock:0" to r0, "dock:1" to r1, "dock:2" to r2)

        shiftDockBoundsAfterRemoval(bounds, removedIndex = 0)

        assertEquals(mapOf("dock:0" to r1, "dock:1" to r2), bounds)
    }

    @Test fun canOpenFolderBlocksDuringOverlayOrDrawerAndAllowsDismiss() {
        val state = LauncherState()
        assertTrue(canOpenFolder(state))

        state.overlayOpen = true
        assertFalse(canOpenFolder(state))

        state.overlayOpen = false
        state.folders.tap(HomeFolderRef("folder:a"), null)
        state.overlayOpen = true
        assertTrue(canOpenFolder(state))
    }

    @Test fun dockSlotCentersMatchFiveColumnGridAndPageIndicatorInterpolates() {
        val centers = dockSlotCentersPx(widthPx = 1080, edgePx = 24, gapPx = 16, slots = 5)
        assertEquals(5, centers.size)
        assertEquals(121, centers[0])
        assertEquals(540, centers[2])
        assertEquals(959, centers[4])
        assertEquals(14f, pageIndicatorDotWidthDp(index = 1, position = 1f), 0.001f)
        assertEquals(4f, pageIndicatorDotWidthDp(index = 0, position = 1f), 0.001f)
        assertEquals(9f, pageIndicatorDotWidthDp(index = 0, position = 0.5f), 0.001f)
        assertEquals(9f, pageIndicatorDotWidthDp(index = 1, position = 0.5f), 0.001f)
    }
}
