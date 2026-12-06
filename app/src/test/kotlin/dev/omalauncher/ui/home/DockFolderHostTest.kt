package dev.omalauncher.ui.home

import androidx.compose.runtime.mutableFloatStateOf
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
}
