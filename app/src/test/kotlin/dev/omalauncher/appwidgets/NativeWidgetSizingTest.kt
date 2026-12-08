package dev.omalauncher.appwidgets

import dev.omalauncher.widgets.Cell
import org.junit.Assert.*
import org.junit.Test

class NativeWidgetSizingTest {
    private val grid = NativeWidgetGrid(5, 6, 60f, 80f)

    @Test fun defaultSizeHonorsDpMinimumAndPaddingInsteadOfOnlyTargetCells() {
        val dimensions = NativeWidgetDimensions(150, 100, targetWidth = 2, targetHeight = 1)
        assertEquals(3 to 2, dimensions.initial(grid.copy(paddingWidth = 20f, paddingHeight = 20f)))
    }

    @Test fun oversizedWidgetDoesNotShrinkToFitTheGrid() {
        assertNull(NativeWidgetDimensions(400, 100).initial(grid))
    }

    @Test fun resizableWidgetClampsPreferredSizeToGridWhenMinimumFits() {
        val plaud = NativeWidgetDimensions(
            minWidth = 320,
            minHeight = 110,
            minResizeWidth = 180,
            minResizeHeight = 110,
            targetWidth = 5,
            targetHeight = 2,
            horizontal = true,
            vertical = true,
        )
        assertEquals(4 to 2, plaud.initial(NativeWidgetGrid(4, 7, 98f, 98f, 22f, 22f)))
        assertEquals(5 to 2, plaud.initial(NativeWidgetGrid(5, 7, 67f, 67f, 22f, 22f)))
        assertNull(plaud.copy(minResizeWidth = 360).initial(NativeWidgetGrid(5, 7, 67f, 67f, 22f, 22f)))
    }

    @Test fun resizingHonorsAllowedAxisAndMinimumMaximum() {
        val dimensions = NativeWidgetDimensions(120, 80, minResizeWidth = 60, maxResizeWidth = 180, horizontal = true)
        assertEquals(Cell(0, 0, 3, 2), dimensions.resize(Cell(0, 0, 2, 2), Cell(0, 0, 5, 4), grid))
        assertEquals(Cell(0, 0, 1, 2), dimensions.resize(Cell(0, 0, 2, 2), Cell(0, 0, 0, 1), grid))
    }

    @Test fun unspecifiedMaximumStillAllowsResizing() {
        val dimensions = NativeWidgetDimensions(60, 80, horizontal = true)
        assertEquals(Cell(0, 0, 5, 1), dimensions.resize(Cell(0, 0, 1, 1), Cell(0, 0, 5, 1), grid))
    }

    @Test fun placementSkipsFullAndFacePagesAndCreatesOneOnlyWhenNeeded() {
        val full = listOf(Cell(0, 0, 5, 6))
        assertEquals(NativeWidgetPlacement(3, Cell(0, 0, 2, 2)), nativeWidgetPlacement(1, listOf(1, 2, 3), 2 to 2, grid, { it == 2 }, { if (it == 1) full else emptyList() }))
        assertEquals(NativeWidgetPlacement(2, Cell(0, 0, 2, 2)), nativeWidgetPlacement(1, listOf(1), 2 to 2, grid, { false }, { full }))
    }

    @Test fun placementUsesTheFirstFreeRectangleInReadingOrder() {
        assertEquals(NativeWidgetPlacement(1, Cell(2, 0, 2, 2)), nativeWidgetPlacement(1, listOf(1), 2 to 2, grid, { false }, { listOf(Cell(0, 0, 2, 2)) }))
        assertNull(nativeWidgetPlacement(1, listOf(1), 6 to 1, grid, { false }, { emptyList() }))
    }

    @Test fun replacementKeepsItsOldCellOnlyWhenItIsStillFree() {
        val previous = NativeWidgetPlacement(1, Cell(2, 2, 2, 2))
        assertEquals(previous, nativeWidgetPlacement(1, listOf(1), 2 to 2, grid, { false }, { emptyList() }, previous))
        assertEquals(NativeWidgetPlacement(1, Cell(0, 0, 2, 2)), nativeWidgetPlacement(1, listOf(1), 2 to 2, grid, { false }, { listOf(previous.cell) }, previous))
    }

    @Test fun placementUsesEmptyAndPartiallyFilledLeftGridPage() {
        assertEquals(NativeWidgetPlacement(0, Cell(0, 0, 2, 2)), nativeWidgetPlacement(0, listOf(1), 2 to 2, grid, { false }, { emptyList() }))
        assertEquals(
            NativeWidgetPlacement(0, Cell(2, 0, 2, 2)),
            nativeWidgetPlacement(0, listOf(0, 1), 2 to 2, grid, { false }, { if (it == 0) listOf(Cell(0, 0, 2, 2)) else emptyList() }),
        )
    }

    @Test fun fullOrFaceLeftPageFallsForwardToNextGridPage() {
        val full = listOf(Cell(0, 0, 5, 6))
        assertEquals(
            NativeWidgetPlacement(1, Cell(0, 0, 2, 2)),
            nativeWidgetPlacement(0, listOf(0, 1), 2 to 2, grid, { false }, { if (it == 0) full else emptyList() }),
        )
        assertEquals(
            NativeWidgetPlacement(2, Cell(0, 0, 2, 2)),
            nativeWidgetPlacement(0, listOf(0, 1), 2 to 2, grid, { false }, { full }),
        )
        assertEquals(
            NativeWidgetPlacement(1, Cell(0, 0, 2, 2)),
            nativeWidgetPlacement(0, listOf(0, 1), 2 to 2, grid, { it == 0 }, { emptyList() }),
        )
    }

    @Test fun addingFromHomePageDoesNotPlaceBackOntoLeftPage() {
        val full = listOf(Cell(0, 0, 5, 6))
        assertEquals(
            NativeWidgetPlacement(2, Cell(0, 0, 2, 2)),
            nativeWidgetPlacement(1, listOf(0, 1), 2 to 2, grid, { false }, { if (it == 1) full else emptyList() }),
        )
    }
}
