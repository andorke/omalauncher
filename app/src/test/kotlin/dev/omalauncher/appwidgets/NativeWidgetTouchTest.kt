package dev.omalauncher.appwidgets

import org.junit.Assert.*
import org.junit.Test

class NativeWidgetTouchTest {
    private val touch = NativeWidgetTouch(12f)

    @Test fun aTapDoesNotReserveScrollingForTheWidget() {
        touch.down(100f, 200f)
        touch.move(105f, 207f)
        assertEquals(NativeWidgetTouchTarget.Undecided, touch.target)
    }

    @Test fun horizontalMovementInEitherDirectionBelongsToPages() {
        for (x in listOf(70f, 130f)) {
            touch.down(100f, 200f)
            touch.move(x, 205f)
            assertEquals(NativeWidgetTouchTarget.Pages, touch.target)
            assertFalse(touch.hold())
        }
    }

    @Test fun verticalMovementInEitherDirectionStaysInsideTheWidget() {
        for (y in listOf(170f, 230f)) {
            touch.down(100f, 200f)
            touch.move(105f, y)
            assertEquals(NativeWidgetTouchTarget.Widget, touch.target)
            assertFalse(touch.hold())
        }
    }

    @Test fun theFirstDirectionWinsEvenIfTheFingerChangesDirection() {
        touch.down(0f, 0f)
        touch.move(15f, 8f)
        touch.move(16f, 90f)
        assertEquals(NativeWidgetTouchTarget.Pages, touch.target)
        touch.down(0f, 0f)
        touch.move(8f, 15f)
        touch.move(90f, 16f)
        assertEquals(NativeWidgetTouchTarget.Widget, touch.target)
    }

    @Test fun holdingEditsOnceAndNeverStartsScrolling() {
        touch.down(100f, 200f)
        assertTrue(touch.hold())
        assertFalse(touch.hold())
        touch.move(200f, 300f)
        assertEquals(NativeWidgetTouchTarget.Editing, touch.target)
    }

    @Test fun cancellationPreventsAHoldAndTheNextTouchStartsFresh() {
        touch.down(0f, 0f)
        touch.cancel()
        assertFalse(touch.hold())
        touch.move(100f, 0f)
        assertEquals(NativeWidgetTouchTarget.Cancelled, touch.target)
        touch.down(0f, 0f)
        assertEquals(NativeWidgetTouchTarget.Undecided, touch.target)
        assertTrue(touch.hold())
    }
}
