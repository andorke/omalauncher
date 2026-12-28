package dev.omalauncher.ui.home.openui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceSummaryTest {
    @Test fun changingTheFareOrBaggageNeedsItsOwnDecision() {
        val fare = priceQuote("Вечер", 5600.0, "₽", 6000.0, 5900.0)!!
        val bag = priceQuote("Вечер", 6500.0, "₽", 6000.0, 6800.0)!!
        assertEquals(400.0, fare.balance(""), 0.0)
        assertEquals(-500.0, bag.balance(""), 0.0)
        assertEquals(5600.0, fare.total(fare.review), 0.0)
        assertEquals(5900.0, fare.total(fare.accepted), 0.0)
        assertEquals(100.0, fare.balance(fare.accepted), 0.0)
        assertEquals(6500.0, bag.total(fare.accepted), 0.0)
        assertFalse(bag.review == fare.review)
        val changed = priceQuote("Вечер", 5600.0, "₽", 6000.0, 6300.0)!!
        assertEquals(5600.0, changed.total(fare.accepted), 0.0)
        assertEquals(5600.0, fare.total(""), 0.0)
    }

    @Test fun missingOrInvalidValuesCannotProduceAnUpdate() {
        assertNull(priceQuote("X", -0.01, "₽", null, 2.0))
        assertNull(priceQuote("X", Double.NaN, "₽", null, 2.0))
        assertNull(priceQuote("X", 1.0, "", null, 2.0))
        assertNull(priceQuote("X", 1.0, "₽", null, Double.POSITIVE_INFINITY))
        assertNull(priceQuote("X", 1.0, "₽", -20.0, null))
        assertFalse(priceQuote("X", 0.1 + 0.2, "₽", null, 0.3)!!.changed)
        assertTrue(priceQuote("X", 10.0, "₽", 0.0, 0.0)!!.changed)
        assertFalse(priceQuote("X", 10.0, "₽", null, null)!!.changed)
    }
}
