package dev.omalauncher.ui.home

import dev.omalauncher.appwidgets.NativeWidgetRecord
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.NativeWidgetItem
import dev.omalauncher.widgets.Shortcut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PagerPagesTest {
    @Test fun pageRemovalNamesFoldersAndWidgetsSeparatelyFromLooseApps() {
        val widget = NativeWidgetItem(NativeWidgetRecord("clock", 1, "example/.Clock", 0, "Clock"), 2, 1 to 1)
        val folder = Folder("work", 2, listOf(Shortcut("mail", 2, "Mail"), Shortcut("maps", 2, "Maps")), "Work")
        fun summary(vararg items: HomeItem) = pageSummary(items.toList(), { it ?: "Folder" }, { "apps=$it" })
        assertEquals("Clock, Work (apps=2), apps=1", summary(widget, folder, Shortcut("chat", 2, "Chat")))
        assertEquals("Folder (apps=2)", summary(folder.copy(name = null)))
        assertEquals("", summary())
    }

    @Test fun bothAddAnEmptyPageAtEachEnd() {
        assertEquals(listOf(0, 1, 2, 3), pagerPages(listOf(1, 2), lastEmpty = false, emptyPageLeft = true, emptyPageRight = true))
    }

    @Test fun anEmptyLastPageIsTheOneAfter() {
        assertEquals(listOf(0, 1, 2), pagerPages(listOf(1, 2), lastEmpty = true, emptyPageLeft = true, emptyPageRight = true))
    }

    @Test fun theFacePageGoesLeftOfTheLeftmostFace() {
        assertEquals(listOf(-2, -1, 0, 1, 2), pagerPages(listOf(-1, 0, 1), lastEmpty = false, emptyPageLeft = true, emptyPageRight = true, firstIsFace = true))
    }

    @Test fun aLeftTilePageDoesNotPrependAnotherEmptyLeftPage() {
        assertEquals(listOf(0, 1, 2), pagerPages(listOf(0, 1), lastEmpty = false, emptyPageLeft = true, emptyPageRight = true, firstIsFace = false))
        assertEquals(listOf(0, 1), pagerPages(listOf(0, 1), lastEmpty = true, emptyPageLeft = true, emptyPageRight = true, firstIsFace = false))
        assertEquals(listOf(-1, 0, 1), pagerPages(listOf(0, 1), lastEmpty = true, emptyPageLeft = true, emptyPageRight = false, firstIsFace = true))
    }

    @Test fun twoPageSlotsKeepLeftPagesSeparateFromHome() {
        assertEquals(listOf(listOf(0), listOf(1, 2)), slotsOf(listOf(0, 1, 2), per = 2) { false })
        assertEquals(listOf(listOf(-1, 0), listOf(1, 2)), slotsOf(listOf(-1, 0, 1, 2), per = 2) { false })
        assertEquals(listOf(listOf(0)), slotsOf(listOf(0), per = 2) { false })
        assertEquals(listOf(listOf(1, 2)), slotsOf(listOf(1), per = 2) { false })
    }

    @Test fun barStaysVisibleOnLeftGridPageAndSlidesAwayOnlyForFaces() {
        assertEquals(0f, barShift(listOf(false, false, false), 0f))
        assertEquals(0f, barShift(listOf(false, false, false), 0.5f))
        assertEquals(1f, barShift(listOf(true, false), 0f))
        assertEquals(0.5f, barShift(listOf(true, false), 0.5f))
    }

    @Test fun withoutEitherOnlyHomesOwnPages() {
        assertEquals(listOf(1, 2), pagerPages(listOf(1, 2), lastEmpty = false, emptyPageLeft = false, emptyPageRight = false))
        assertEquals(listOf(0, 1), pagerPages(listOf(0, 1), lastEmpty = false, emptyPageLeft = false, emptyPageRight = false))
    }

    @Test fun carryingAddsOnlyThePageAfterTheLast() {
        assertEquals(listOf(1, 2, 3), pagerPages(listOf(1, 2), lastEmpty = false, emptyPageLeft = false, emptyPageRight = true))
    }

    @Test fun anEmptyHomeKeepsItsOnePage() {
        assertEquals(listOf(1), pagerPages(listOf(1), lastEmpty = true, emptyPageLeft = false, emptyPageRight = false))
    }

    @Test fun homeIsTheNamedPageOrTheNextOneAfterIt() {
        assertEquals(1, homePageIn(listOf(-1, 0, 1, 2), 1))
        assertEquals(0, homePageIn(listOf(-1, 0, 1, 2), 0))
        assertEquals(2, homePageIn(listOf(0, 2, 3), 1))
        assertEquals(-1, homePageIn(listOf(-1, 0, 1), -5))
    }

    @Test fun homeBeyondThePagesIsTheLastOne() {
        assertEquals(2, homePageIn(listOf(1, 2), 9))
        assertEquals(0, homePageIn(listOf(-1, 0), 1))
    }

    @Test fun pageInviteNeverShowsBehindAgentDeck() {
        assertFalse(shouldShowPageInvite(page = 1, hasVisibleItems = false, carrying = false, emptyPageRight = true, deckHere = true))
        assertFalse(shouldShowPageInvite(page = 1, hasVisibleItems = false, carrying = false, emptyPageRight = false, deckHere = true))
    }

    @Test fun pageInviteStaysAvailableWithoutDeckAndStaysHiddenOnLeftPage() {
        assertTrue(shouldShowPageInvite(page = 1, hasVisibleItems = false, carrying = false, emptyPageRight = false, deckHere = false))
        assertTrue(shouldShowPageInvite(page = 2, hasVisibleItems = false, carrying = false, emptyPageRight = true, deckHere = false))
        assertFalse(shouldShowPageInvite(page = 2, hasVisibleItems = false, carrying = false, emptyPageRight = false, deckHere = false))
        assertFalse(shouldShowPageInvite(page = 0, hasVisibleItems = false, carrying = false, emptyPageRight = true, deckHere = false))
        assertFalse(shouldShowPageInvite(page = 1, hasVisibleItems = true, carrying = false, emptyPageRight = true, deckHere = false))
        assertFalse(shouldShowPageInvite(page = 1, hasVisibleItems = false, carrying = true, emptyPageRight = true, deckHere = false))
    }
}
