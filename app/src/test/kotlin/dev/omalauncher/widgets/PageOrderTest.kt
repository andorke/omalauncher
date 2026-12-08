package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageOrderTest {
    @Test fun removingAnotherPageKeepsLeftPageLeftOfHome() {
        assertEquals(listOf(0, 1), arrangedPageNumbers(listOf(0, 1)) { false })
        assertEquals(listOf(1, 2), arrangedPageNumbers(listOf(1, 2)) { false })
        assertEquals(listOf(-1, 0, 1), arrangedPageNumbers(listOf(-1, 0, 1)) { false })
    }

    @Test fun draggingAPageBeforeOrAfterHomeUpdatesRelativeNumbers() {
        assertEquals(listOf(0, 1), arrangedPageNumbers(listOf(2, 1)) { false })
        assertEquals(listOf(1, 2), arrangedPageNumbers(listOf(1, 0)) { false })
        assertEquals(listOf(-1, 0, 1), arrangedPageNumbers(listOf(0, 2, 1)) { false })
        assertEquals(listOf(0, 1, 2), arrangedPageNumbers(listOf(2, 1, 0)) { false })
    }

    @Test fun removingHomePromotesNextRightTilePageWithoutMovingLeftPageToHome() {
        assertEquals(listOf(0, 1), arrangedPageNumbers(listOf(0, 2)) { false })
    }

    @Test fun legacyFaceOnlyPagesStayNonPositive() {
        assertEquals(listOf(-1, 0), arrangedPageNumbers(listOf(-1, 0)) { true })
        assertEquals(listOf(0, 1), arrangedPageNumbers(listOf(1, 2)) { it == 1 })
    }

    @Test fun startupLoadDoesNotShiftLeftTilePageIntoHome() {
        assertFalse(shouldArrangePagesOnLoad(listOf(0, 1)) { false })
        assertFalse(shouldArrangePagesOnLoad(listOf(-1, 0, 1, 2)) { false })
        assertFalse(shouldArrangePagesOnLoad(listOf(1, 3)) { false })
        assertFalse(shouldArrangePagesOnLoad(listOf(-1, 0)) { true })
        assertTrue(shouldArrangePagesOnLoad(listOf(2, 3)) { false })
        assertTrue(shouldArrangePagesOnLoad(listOf(1, 2)) { it == 1 })
    }
}
