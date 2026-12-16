package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.homeItemsByPage
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class GooseDockTest {
    @Test fun cancellingACarryDiscardsTheTargetAndReturnsToTheSourcePage() {
        val state = LauncherState()
        val app = Shortcut("app", 2, "Drive")
        state.editing = app.key
        state.arrange.carry = Carry(app, 2, Cell(0, 0, 1, 1), Offset.Zero, CarrySource.Home(app.key), 64, 64)
        state.arrange.page = 3
        state.arrange.preview = Cell(1, 1, 1, 1)
        state.arrange.swapWith = "other"
        state.arrange.grouping = true
        state.cancelCarry()
        assertNull(state.arrange.carry)
        assertNull(state.arrange.preview)
        assertNull(state.arrange.swapWith)
        assertFalse(state.arrange.grouping)
        assertNull(state.editing)
        assertEquals(2, state.requestedPage)
        state.requestedPage = 4
        state.cancelCarry()
        assertEquals(4, state.requestedPage)
    }

    @Test fun iconsNeverSwapWithWidgets() {
        val app = Shortcut("app", 1, "Drive")
        val folder = Folder("work", 1, listOf(app))
        val terminal = WidgetItem(WidgetSpec(File("45-terminal.owl"), "Terminal", 2, 1, null, minSize = 2 to 2))
        assertFalse(canSwapHomeItems(app, terminal))
        assertFalse(canSwapHomeItems(folder, terminal))
        assertFalse(canSwapHomeItems(terminal, app))
        assertTrue(canSwapHomeItems(folder, app))
        assertTrue(canSwapHomeItems(terminal, WidgetItem(terminal.spec.onPage(3))))
    }

    @Test fun emptyHomePersists() {
        assertTrue(1 in homeItemsByPage(emptyList(), true))
        assertTrue(1 in homeItemsByPage(listOf(Shortcut("key", 2, "app")), true))
    }

    @Test fun firstWriteFoldersAndProfiles() {
        val dir = createTempDirectory().toFile()
        try {
            val dock = DockFoldersState(dir)
            assertEquals(5, dock.visibleSlots.size)
            assertTrue(dock.addApp(0, "x/.Main", "App"))
            assertTrue(dock.folders.single().single)
            assertFalse(dock.addApp(1, "x/x.Main", "App"))
            assertTrue(dock.addApp(1, "x/.Main|11", "App"))
            assertTrue(dock.transfer(1, 0, DockApp("x/.Main|11", "App")))
            assertFalse(dock.folders.single().single)
            assertEquals(2, dock.folders.single().apps.size)
            dock.rename(0, "  Work  ")
            dock.removeApp(0, 0)
            assertFalse(dock.folders.single().single)
            assertEquals("Work", dock.folders.single().name)
            assertTrue(dock.removeApp(0, 0))
            for (i in 0..4) assertTrue(dock.addApp(i, "x/.Main$i", "App"))
            assertFalse(dock.addApp(5, "x/.Extra", "App"))
            assertEquals(dock.folders, parseDockFolders(File(dir, "home/dock.json").readText()))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun unreadableEntriesAndExtraSlotsCannotBeOverwritten() {
        val dir = createTempDirectory().toFile()
        try {
            val dock = DockFoldersState(dir)
            val file = File(dir, "home/dock.json")
            file.parentFile!!.mkdirs()
            val mixed = """{"folders":[{"apps":[{},{"key":"x/.A"},{"key":"x/.B"}]}]}"""
            val six = (1..6).joinToString(",", """{"folders":[""", "]}") { """{"apps":[{"key":"x/.A$it"}]}""" }
            for (json in listOf(six, mixed)) {
                file.writeText(json)
                dock.folders = parseDockFolders(file.readText())
                assertEquals(if (json == six) 6 else 1, dock.folders.size)
                dock.removeAppByKey(0, dock.folders.first().apps.last().key)
                assertEquals(json, file.readText())
            }
            file.writeText("""{"folders":[]}""")
            dock.folders = parseDockFolders(file.readText())
            assertTrue(dock.addApp(0, "x/.A", "A"))
            assertTrue(dock.removeApp(0, 0))
            assertTrue(file.isFile)
            assertTrue(parseDockFolders(file.readText()).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun preserveLegacyAndFailedWrites() {
        val legacy = """{"folders":[{"name":"old","apps":[{"key":"x/.A"}]}]}"""
        assertFalse(parseDockFolders(legacy).single().single)
        val dir = createTempDirectory().toFile()
        try {
            val file = File(dir, "home/dock.json")
            file.parentFile!!.writeText("blocked")
            val dock = DockFoldersState(dir)
            assertFalse(dock.addApp(0, "x/.A", "A"))
            file.parentFile!!.delete()
            file.parentFile!!.mkdir()
            for (invalid in listOf("broken", """{"version":99,"folders":[]}""", legacy)) {
                file.writeText(invalid)
                assertFalse(dock.addApp(0, "x/.B", "B"))
                assertEquals(invalid, file.readText())
            }
            assertTrue(dock.folders.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
