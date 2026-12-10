package dev.omalauncher.ui.home

import android.content.ComponentName
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Rect
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.apps.ShortcutRef
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderSessionTest {
    @Test
    fun openingFromIdleOpensWithHaptic() {
        val session = FolderSession()
        var haptics = 0
        val result = folderTapResultWithHaptic(session, HomeFolderRef("folder:a"), null) { haptics++ }
        assertEquals(FolderTapResult.Opened, result)
        assertEquals(1, haptics)
        assertEquals("folder:a", session.active?.ref?.key)
        assertEquals(FolderPhase.Opening, session.active?.phase)
        assertTrue(session.hasOpen)
        assertEquals(setOf("folder:a"), session.hiddenKeys())
    }

    @Test
    fun tapWhileOpeningOrOpenDismissesWithoutHapticAcrossBothKinds() {
        val session = FolderSession()
        var haptics = 0
        folderTapResultWithHaptic(session, HomeFolderRef("folder:a"), null) { haptics++ }
        val r1 = folderTapResultWithHaptic(session, DockFolderRef(0, "dock:0"), null) { haptics++ }
        assertEquals(FolderTapResult.Dismissed, r1)
        assertEquals(1, haptics)
        assertNull(session.active)
        assertEquals(1, session.closing.size)
        assertEquals("folder:a", session.closing.single().ref.key)
        assertEquals(FolderPhase.Closing, session.closing.single().phase)

        val r2 = folderTapResultWithHaptic(session, DockFolderRef(0, "dock:0"), null) { haptics++ }
        assertEquals(FolderTapResult.Opened, r2)
        assertEquals(2, haptics)
        val dockId = checkNotNull(session.active).id
        session.markOpened(dockId)
        assertEquals(FolderPhase.Open, session.active?.phase)

        val r3 = folderTapResultWithHaptic(session, HomeFolderRef("folder:b"), null) { haptics++ }
        assertEquals(FolderTapResult.Dismissed, r3)
        assertEquals(2, haptics)
        assertNull(session.active)
        assertEquals(2, session.closing.size)
        assertEquals("dock:0", session.closing.last().ref.key)
    }

    @Test
    fun tappingAnotherFolderWhileClosingOpensNewAndKeepsClosingPanel() {
        val session = FolderSession()
        session.tap(HomeFolderRef("folder:a"), null)
        session.dismiss()
        val closingA = session.closing.single()

        val r = session.tap(DockFolderRef(1, "dock:1"), null)
        assertEquals(FolderTapResult.Opened, r)
        assertEquals("dock:1", session.active?.ref?.key)
        assertEquals(1, session.closing.size)
        assertSame(closingA.id, session.closing.single().id)
        assertEquals(setOf("folder:a", "dock:1"), session.hiddenKeys())

        session.markClosed(closingA.id)
        assertTrue(session.closing.isEmpty())
        assertEquals("dock:1", session.active?.ref?.key)
        assertEquals(setOf("dock:1"), session.hiddenKeys())
    }

    @Test
    fun tappingSameClosingFolderReversesWithSameId() {
        val session = FolderSession()
        session.tap(DockFolderRef(0, "dock:0"), null)
        val originalId = checkNotNull(session.active).id
        session.dismiss()
        assertNull(session.active)
        assertSame(originalId, session.closing.single().id)

        val r = session.tap(DockFolderRef(0, "dock:0"), null)
        assertEquals(FolderTapResult.Opened, r)
        assertTrue(session.closing.isEmpty())
        assertSame(originalId, session.active?.id)
        assertEquals(FolderPhase.Opening, session.active?.phase)
    }

    @Test
    fun closingListSupportsUpToThreeConcurrentClosesAndClearsOverflow() {
        val session = FolderSession()
        val a = HomeFolderRef("folder:a")
        val b = DockFolderRef(0, "dock:0")
        val c = HomeFolderRef("folder:c")
        val d = DockFolderRef(1, "dock:1")

        session.tap(a, null)
        val idA = checkNotNull(session.active).id
        session.visual.report(idA, a.key, 0.7f)
        session.dismiss()

        session.tap(b, null)
        val idB = checkNotNull(session.active).id
        session.visual.report(idB, b.key, 0.6f)
        session.dismiss()

        session.tap(c, null)
        val idC = checkNotNull(session.active).id
        session.visual.report(idC, c.key, 0.5f)
        session.dismiss()

        assertEquals(listOf(a.key, b.key, c.key), session.closing.map { it.ref.key })
        assertTrue(session.visual.isBadgeHidden(a.key))

        session.tap(d, null)
        session.dismiss()

        assertEquals(listOf(b.key, c.key, d.key), session.closing.map { it.ref.key })
        assertFalse(session.visual.isBadgeHidden(a.key))
        assertEquals(0f, session.visual.progressOf(a.key), 1e-4f)

        session.tap(a, null)
        assertNotSame(idA, session.active?.id)
    }

    @Test
    fun restAnchorPreservedSeparateFromVisualAnchor() {
        val session = FolderSession()
        val visual = Rect(102f, 202f, 198f, 298f)
        val rest = Rect(100f, 200f, 200f, 300f)
        session.tap(DockFolderRef(0, "dock:0"), anchor = visual, restAnchor = rest)
        assertEquals(visual, session.active?.anchor)
        assertEquals(rest, session.active?.restAnchor)
    }

    @Test
    fun launcherCloseNowClearsOpenFoldersAndVisualLiftImmediately() {
        val state = LauncherState()
        state.folders.tap(HomeFolderRef("folder:x"), Rect(10f, 10f, 60f, 60f))
        val id = checkNotNull(state.folders.active).id
        state.folders.visual.report(id, "folder:x", 1f)
        assertEquals(1f, state.folders.visual.maxLift.floatValue, 1e-4f)
        assertTrue(state.folders.visual.isBadgeHidden("folder:x"))

        state.closeNow()

        assertFalse(state.folders.hasOpen)
        assertFalse(state.folders.hasVisible)
        assertEquals(0f, state.folders.visual.maxLift.floatValue, 1e-4f)
        assertFalse(state.folders.visual.isBadgeHidden("folder:x"))
    }

    @Test
    fun remapDockAfterRemovalUpdatesClosingKeysAndVisualSlots() {
        val session = FolderSession()
        session.tap(DockFolderRef(2, "dock:2"), Rect(300f, 900f, 348f, 948f))
        val id = checkNotNull(session.active).id
        session.visual.report(id, "dock:2", 0.8f)
        session.dismiss()

        session.remapDockAfterRemoval(removedIndex = 0)

        val remapped = session.closing.single()
        assertEquals(DockFolderRef(1, "dock:1"), remapped.ref)
        assertEquals(0f, session.visual.progressOf("dock:2"), 1e-4f)
        assertFalse(session.visual.isBadgeHidden("dock:2"))
        assertEquals(0.8f, session.visual.progressOf("dock:1"), 1e-4f)
        assertTrue(session.visual.isBadgeHidden("dock:1"))
    }

    @Test
    fun launchClearsActiveClosingAndLiftImmediately() {
        val session = FolderSession()
        session.tap(DockFolderRef(0, "dock:0"), null)
        session.startNaming()
        assertTrue(session.naming)
        val lift = mutableFloatStateOf(1f)
        session.closeAfterLaunch(lift)
        assertEquals(0f, lift.floatValue, 0f)
        assertNull(session.active)
        assertTrue(session.closing.isEmpty())
        assertFalse(session.naming)
        assertFalse(session.hasVisible)
    }

    @Test
    fun closeEmptyMarksRemovedAndDoesNotHideUnderlyingSlot() {
        val session = FolderSession()
        session.tap(DockFolderRef(0, "dock:0"), null)
        session.closeEmpty("dock:0")
        assertNull(session.active)
        assertEquals(1, session.closing.size)
        assertTrue(session.closing.single().removedEmpty)
        assertTrue(session.hiddenKeys().isEmpty())
    }

    @Test
    fun dockDropFilterAcceptsOnlyAndroidAppShortcuts() {
        val comp = ComponentName("com.example.app", "com.example.app.MainActivity")
        val androidApp = Shortcut("app:com.example.app/.MainActivity", 1, "App", component = comp)
        val workApp = Shortcut("app:com.example.app/.MainActivity@10", 1, "Work", component = comp, profile = 10L)
        val linux = Shortcut("linux:term", 1, "Term", linux = LinuxApp("Term", "term", true, "term", null, null))
        val owl = Shortcut("owl:clock.owl", 1, "Clock", owl = "clock.owl")
        val appShortcut = Shortcut("shortcut:s1", 1, "S1", androidShortcut = ShortcutRef("com.example.app", "s1"))
        val folder = Folder("folder:1", 1, listOf(androidApp), "F")

        assertTrue(dockFolderAccepts(androidApp))
        assertTrue(dockFolderAccepts(workApp))
        assertFalse(dockFolderAccepts(linux))
        assertFalse(dockFolderAccepts(owl))
        assertFalse(dockFolderAccepts(appShortcut))
        assertFalse(dockFolderAccepts(folder))
    }

    @Test
    fun dockAppKeyNormalizesShortAndFullComponentForms() {
        assertEquals(
            "com.example.app/.MainActivity",
            normalizeDockAppKey("com.example.app/com.example.app.MainActivity"),
        )
        assertEquals(
            normalizeDockAppKey("com.example.app/.MainActivity"),
            normalizeDockAppKey("com.example.app/com.example.app.MainActivity"),
        )
        assertEquals(
            "com.example.app/.MainActivity|10",
            normalizeDockAppKey("com.example.app/com.example.app.MainActivity|10"),
        )
        assertEquals(
            "com.example.app/other.pkg.Act",
            normalizeDockAppKey("com.example.app/other.pkg.Act"),
        )
    }
}
