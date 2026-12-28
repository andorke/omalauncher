package dev.omalauncher.ui.home.openui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferDraftTest {
    @Test fun parsesWholeAndFractionalAmountsWithoutRounding() {
        assertEquals(250050L, transferCents("2 500,50"))
        assertEquals(250050L, transferCents("2\u202f500.5"))
        assertEquals(1L, transferCents("0,01"))
        assertEquals(123000L, transferCents("1230"))
        listOf("", "0", "0,00", "-500", "22 35", "1.005", "1e3", "2,3.4", "500 ₽", "1,",
            "9".repeat(90), "+200", "100\n200").forEach { assertNull(it, transferCents(it)) }
    }

    @Test fun feeBelongsToTheQuotedAmount() {
        assertEquals(2500L, transferFee(250000, 25.0, 2500.0))
        assertEquals(0L, transferFee(250000, 0.0, 2500.0))
        assertNull(transferFee(270000, 25.0, 2500.0))
        assertNull(transferFee(250000, null, 2500.0))
        assertNull(transferFee(250000, -10.0, 2500.0))
        assertNull(transferFee(250000, 15.0, null))
        assertNull(transferFee(250000, 0.001, 2500.0))
    }

    @Test fun masksNumbersInTheSummary() {
        assertEquals("Анна •• 1234", transferLabel("Анна +7 (000) 000-12-34"))
        assertEquals("Карта •• 5678", transferLabel("Карта 0000 0000 0000 5678"))
        assertEquals("Мой счёт", transferLabel("Мой счёт"))
    }
}
