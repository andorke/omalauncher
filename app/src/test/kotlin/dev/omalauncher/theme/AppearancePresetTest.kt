package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class AppearancePresetTest {
    @Test fun roundTripOmarchyToNothingAndBackRestoresPriorSettings() {
        val before =
            Style()
                .with(Style.THEME, "tokyo-night")
                .with(Style.APP_TILES, true)
                .with(Style.CORNER_SCALE, 0.5)
                .with(Style.MONOCHROME_ICONS, false)
        val (nothing, snap) = AppearancePreset.toNothing(before, isLight = false)
        assertEquals("nothing", nothing[Style.APPEARANCE])
        assertEquals("nothing-dark", nothing[Style.THEME])
        assertEquals(false, nothing[Style.APP_TILES])
        assertEquals("system", nothing[Style.ACCENT_SOURCE])
        assertEquals(true, nothing[Style.MONOCHROME_ICONS])
        assertEquals(1.0, nothing[Style.CORNER_SCALE], 0.001)
        assertEquals(1.0, nothing[Style.TILE_BORDER_WIDTH], 0.001)

        val (nothingLight, _) = AppearancePreset.toNothing(before, isLight = true)
        assertEquals("nothing-light", nothingLight[Style.THEME])

        val restored = AppearancePreset.toOmarchy(nothing, snap)
        assertEquals("omarchy", restored[Style.APPEARANCE])
        assertEquals("tokyo-night", restored[Style.THEME])
        assertEquals(true, restored[Style.APP_TILES])
        assertEquals(0.5, restored[Style.CORNER_SCALE], 0.001)
        assertEquals(false, restored[Style.MONOCHROME_ICONS])
    }
}
