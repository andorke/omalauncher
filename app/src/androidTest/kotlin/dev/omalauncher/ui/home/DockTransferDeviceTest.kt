package dev.omalauncher.ui.home

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.Shortcuts
import dev.omalauncher.widgets.WidgetLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DockTransferDeviceTest {
    @Test fun failedRemovalRollsBackAndRetryKeepsTheUnfoldedPage() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = kotlin.io.path.createTempDirectory(app.cacheDir.toPath(), "dock-test").toFile()
        val context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(dir.name + name, mode)
        }
        try {
            val dock = DockFoldersState(dir)
            val file = File(dir, "home/dock.json")
            file.parentFile!!.mkdirs()
            val damaged = """{"folders":[{"apps":[{},{"key":"x/.A"},{"key":"x/.B"}]}]}"""
            file.writeText(damaged)
            dock.folders = parseDockFolders(damaged)
            val item = dock.folders.single().toHomeFolder().apps.first()
            fun shortcuts() = Shortcuts(context, WidgetLayout(context).apply { show(Screen.UNFOLDED) })
            fun transfer() = shortcuts().takeFromDock(item, 3) { dock.removeAppByKey(0, "x/.A") != DockRemoval.Failed }
            assertNull(transfer())
            assertEquals(damaged, file.readText())
            assertTrue(shortcuts().items.isEmpty())
            assertFalse(WidgetLayout(context).has(Screen.UNFOLDED))
            file.writeText(damaged.replace("{},", ""))
            val moved = requireNotNull(transfer())
            val grid = shortcuts().onGrid()
            assertEquals(3, findPinLocation(grid, dock.folders, moved.key, "x/.A")?.page)
            assertEquals("x/.B", parseDockFolders(file.readText()).single().apps.single().key)
            assertTrue(dock.addApp(0, "x/.A", "A"))
            assertNull(shortcuts().takeFromDock(item, 4) { error("Existing shortcut must be preserved") })
            assertEquals(grid, shortcuts().onGrid())
            assertTrue(dock.contains("x/.A"))
        } finally {
            app.deleteSharedPreferences(dir.name + "widget_grid")
            app.deleteSharedPreferences(dir.name + "shortcuts")
            dir.deleteRecursively()
        }
    }
}
