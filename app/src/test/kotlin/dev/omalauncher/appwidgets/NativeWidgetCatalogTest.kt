package dev.omalauncher.appwidgets

import org.junit.Assert.*
import org.junit.Test

class NativeWidgetCatalogTest {
    private val personal = NativeWidgetProvider("example/.Calendar", 0, "Calendar", "Agenda", NativeWidgetDimensions(60, 80))
    private val work = personal.copy(profile = 10)

    @Test fun packageFilterNeverMixesProfiles() {
        assertEquals(listOf(work), nativeWidgetProviders(listOf(personal, work), "", "example", 10))
        assertTrue(nativeWidgetProviders(listOf(personal), "", "other", 0).isEmpty())
    }

    @Test fun searchMatchesApplicationAndWidgetNames() {
        assertEquals(listOf(personal), nativeWidgetProviders(listOf(personal), "agen"))
        assertEquals(listOf(personal), nativeWidgetProviders(listOf(personal), "CALEN"))
        assertTrue(nativeWidgetProviders(listOf(personal), "missing").isEmpty())
    }

    @Test fun hiddenProvidersAreNotOfferedEvenFromApplicationMenu() {
        assertTrue(nativeWidgetProviders(listOf(personal.copy(visible = false)), "", "example", 0).isEmpty())
    }
}
