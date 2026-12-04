package dev.omalauncher.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class SystemAccentTest {
    @Test fun resolveSelectsMaterialYouOrAquaOrThemeOrOmarchy() {
        val myDark = SignalColors(Color(0xFFA6D5B0), Color(0xFFBFE6C7), Color(0x24A6D5B0))
        val myLight = SignalColors(Color(0xFF386A45), Color(0xFF295234), Color(0x1F386A45))
        val omarchy = Color(0xFF7AA2F7)

        assertEquals(
            omarchy,
            SystemAccent.resolve(false, false, "system", false, myDark, myLight, null, omarchy).signal,
        )
        assertEquals(
            myDark.signal,
            SystemAccent.resolve(true, false, "system", false, myDark, myLight, null, omarchy).signal,
        )
        assertEquals(
            myLight.signal,
            SystemAccent.resolve(true, true, "system", false, myDark, myLight, null, omarchy).signal,
        )
        assertEquals(
            SystemAccent.AQUA_DARK.signal,
            SystemAccent.resolve(true, false, "system", true, myDark, myLight, null, omarchy).signal,
        )
        assertEquals(
            SystemAccent.AQUA_DARK.signal,
            SystemAccent.resolve(true, false, "system", false, null, null, null, omarchy).signal,
        )
        assertEquals(
            SystemAccent.AQUA_LIGHT.signal,
            SystemAccent.resolve(true, true, "aqua", false, myDark, myLight, null, omarchy).signal,
        )
        val custom = Color(0xFF123456)
        assertEquals(
            custom,
            SystemAccent.resolve(true, false, "theme", false, myDark, myLight, custom, omarchy).signal,
        )
    }

    @Test fun presetsResolveInDarkAndLightAndDecodeInStyle() {
        val omarchy = Color(0xFF7AA2F7)
        for (preset in SystemAccent.PRESETS) {
            assertEquals(
                preset.dark.signal,
                SystemAccent.resolve(true, false, preset.id, false, null, null, null, omarchy).signal,
            )
            assertEquals(
                preset.light.signal,
                SystemAccent.resolve(true, true, preset.id, false, null, null, null, omarchy).signal,
            )
            val decoded = StyleFile.decode(mapOf(Style.ACCENT_SOURCE.key to preset.id))
            assertEquals(emptyList<String>(), decoded.problems)
            assertEquals(preset.id, decoded.style[Style.ACCENT_SOURCE])
        }
    }
}
