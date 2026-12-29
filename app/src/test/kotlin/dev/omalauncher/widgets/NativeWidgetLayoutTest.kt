package dev.omalauncher.widgets

import dev.omalauncher.appwidgets.NativeWidgetDimensions
import dev.omalauncher.appwidgets.NativeWidgetGrid
import dev.omalauncher.appwidgets.NativeWidgetRecord
import dev.omalauncher.appwidgets.nativeWidgetConflicts
import org.junit.Assert.*
import org.junit.Test

class NativeWidgetLayoutTest {
    @Test fun normalDeckBoundsMigrateIndependentlyOfWidgetCells() {
        val cells = org.json.JSONObject().put("a", "kept")
        val v1 = dev.omalauncher.upgrade.Versioned.write(1, org.json.JSONObject().put("cells", cells))
        val data = readLayout(v1)!!
        org.junit.Assert.assertEquals("kept", data.getJSONObject("cells").getString("a"))
        org.junit.Assert.assertNull(readDeckSize(data, Screen.MAIN))
        writeDeckSize(data, Screen.MAIN, Cell(1, 0, 4, 3))
        writeDeckSize(data, Screen.COVER, Cell(0, 0, 5, 4))
        org.junit.Assert.assertEquals(Cell(1, 0, 4, 3), readDeckSize(data, Screen.MAIN))
        writeDeckSize(data, Screen.MAIN, null)
        org.junit.Assert.assertNull(readDeckSize(data, Screen.MAIN))
        org.junit.Assert.assertEquals(Cell(0, 0, 5, 4), readDeckSize(data, Screen.COVER))
        data.put("deck_cover", org.json.JSONObject().put("w", -5))
        org.junit.Assert.assertNull(readDeckSize(data, Screen.COVER))
    }

    private val native = NativeWidgetItem(NativeWidgetRecord("android-widget:calendar", 1, "example/.Widget", 0, "Calendar"), 2, 3 to 2)

    @Test fun addingAWidgetOnTheNextPageKeepsTheAgentDeckHome() {
        val pages = homeItemsByPage(listOf(native), true)
        assertEquals(setOf(1, 2), pages.keys)
        assertTrue(pages.getValue(1).isEmpty())
        assertEquals(listOf(native), pages[2])
        assertEquals(setOf(2), homeItemsByPage(listOf(native), false).keys)
    }

    @Test fun placingAnyTileOnTheLeftPageKeepsAnEmptyHomePage() {
        val leftNative = native.copy(page = 0)
        val leftApp = Shortcut("app:left", 0, "Left")
        for (keepHome in listOf(false, true)) {
            val nativePages = homeItemsByPage(listOf(leftNative), keepHome)
            assertEquals(setOf(0, 1), nativePages.keys)
            assertEquals(listOf(leftNative), nativePages[0])
            assertTrue(nativePages.getValue(1).isEmpty())

            val appPages = homeItemsByPage(listOf(leftApp), keepHome)
            assertEquals(setOf(0, 1), appPages.keys)
            assertEquals(listOf(leftApp), appPages[0])
            assertTrue(appPages.getValue(1).isEmpty())
        }
    }

    @Test fun ordinaryAppsAndFoldersKeepTheirPagesBesideNativeWidgets() {
        val app = Shortcut("app:example", 1, "Example")
        val folder = Folder("folder:one", 3, listOf(app))
        val pages = homeItemsByPage(listOf(app, native, folder), true)
        assertEquals(listOf(app), pages[1])
        assertEquals(listOf(native), pages[2])
        assertEquals(listOf(folder), pages[3])
    }

    @Test fun legacyLayoutConflictsMoveOnlyTheOverlappingNativeCells() {
        val conflicts = nativeWidgetConflicts(listOf("calendar" to Cell(0, 0, 3, 2), "notes" to Cell(0, 2, 3, 2)), listOf(Cell(1, 0, 1, 1)))
        assertEquals(listOf("calendar"), conflicts)
        assertEquals(listOf("second"), nativeWidgetConflicts(listOf("first" to Cell(0, 0, 2, 2), "second" to Cell(1, 0, 2, 2)), emptyList()))
    }

    @Test fun fixedSizeNativeWidgetKeepsItsDimensionsWithoutResizeHandles() {
        val fixed = native.copy(dimensions = NativeWidgetDimensions(180, 160), grid = NativeWidgetGrid(5, 6, 60f, 80f))
        assertEquals(3 to 2, fixed.size)
        assertEquals(3 to 2, fixed.minSize)
        assertFalse(fixed.resizable)
    }
}
