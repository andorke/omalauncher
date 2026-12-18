package dev.omalauncher.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NothingLookTokensTest {
    @Test fun resolveEffectiveLightFollowsSystemOnlyInNothingAuto() {
        assertFalse(resolveEffectiveLight(Appearance.Nothing, ThemeMode.Auto, paletteIsLight = true, systemDark = true))
        assertTrue(resolveEffectiveLight(Appearance.Nothing, ThemeMode.Auto, paletteIsLight = false, systemDark = false))
        assertFalse(resolveEffectiveLight(Appearance.Nothing, ThemeMode.Dark, paletteIsLight = true, systemDark = false))
        assertTrue(resolveEffectiveLight(Appearance.Nothing, ThemeMode.Light, paletteIsLight = false, systemDark = true))

        assertTrue(resolveEffectiveLight(Appearance.Omarchy, ThemeMode.Auto, paletteIsLight = true, systemDark = true))
        assertFalse(resolveEffectiveLight(Appearance.Omarchy, ThemeMode.Auto, paletteIsLight = false, systemDark = false))
        assertFalse(resolveEffectiveLight(Appearance.Omarchy, ThemeMode.Dark, paletteIsLight = true, systemDark = false))
        assertTrue(resolveEffectiveLight(Appearance.Omarchy, ThemeMode.Light, paletteIsLight = false, systemDark = true))
    }

    @Test fun monetSurfaceUsesSchemeContainersWithoutExtraTint() {
        val scheme = buildPaletteColorScheme(ThemePalette(emptyMap()), primary = Color(0xFFD71921), tertiary = Color(0xFFFF6B6B), isLight = false, isNothing = true)
        val monet = buildNothingSurfaceColors(scheme, NothingSurface.Monet, isLight = false)
        assertEquals(Color.Black, monet.backdrop)
        assertEquals(scheme.surfaceContainerLow, monet.deckFill)
        assertEquals(scheme.surfaceContainer, monet.cardFill)
        assertEquals(scheme.surfaceContainerHigh, monet.headerPillFill)
        assertEquals(scheme.primaryContainer, monet.userBubbleFill)
        assertEquals(scheme.surfaceContainerLowest, monet.drawerBg)
        assertTrue(monet.headerPillFill.alpha == 1f)
    }

    @Test fun assistantHasAnOpaqueBlackCanvasAndKeepsTheDeckAccents() {
        val scheme = buildPaletteColorScheme(ThemePalette(emptyMap()), Color(0xFF9AC5FF), Color(0xFFB7D8FF), isLight = false)
        for (surface in NothingSurface.entries) {
            val deck = buildNothingSurfaceColors(scheme, surface, isLight = false)
            val assistant = buildAssistantSurfaceColors(scheme, surface)
            assertFalse(assistant.isLight)
            assertEquals(Color.Black, assistant.backdrop)
            assertEquals(Color.Black, assistant.deckFill)
            assertEquals(Color.Black, assistant.dotBg)
            assertEquals(deck.cardFill, assistant.cardFill)
            assertEquals(deck.userBubbleFill, assistant.userBubbleFill)
            assertEquals(deck.signal, assistant.signal)
            assertFalse(deck.deckFill == Color.Black)
        }
    }

    @Test fun oledAndGlassSurfacesDifferDistinctlyInDarkAndLight() {
        val darkScheme = buildPaletteColorScheme(ThemePalette(emptyMap()), primary = Color(0xFF9AC5FF), tertiary = Color(0xFFB7D8FF), isLight = false, isNothing = true)
        val oledDark = buildNothingSurfaceColors(darkScheme, NothingSurface.Oled, isLight = false)
        val glassDark = buildNothingSurfaceColors(darkScheme, NothingSurface.Glass, isLight = false)

        assertEquals(Color.Black, oledDark.backdrop)
        assertEquals(Color.Black, oledDark.drawerBg)
        assertEquals(Color.Transparent, glassDark.backdrop)
        assertTrue(glassDark.deckFill.alpha < 0.85f)
        assertTrue(glassDark.drawerBg.alpha >= 0.90f)

        val lightScheme = buildPaletteColorScheme(ThemePalette(mapOf("mode" to "light")), primary = Color(0xFF2F6A3A), tertiary = Color(0xFF4F8A5A), isLight = true, isNothing = true)
        val oledLight = buildNothingSurfaceColors(lightScheme, NothingSurface.Oled, isLight = true)
        val glassLight = buildNothingSurfaceColors(lightScheme, NothingSurface.Glass, isLight = true)
        assertEquals(Color.White, oledLight.deckFill)
        assertEquals(Color.Transparent, glassLight.backdrop)
        assertTrue(glassLight.deckFill.alpha < 0.90f)
    }

    @Test fun concentricNothingTokensRadiiStayConsistent() {
        assertEquals(24.dp, NothingTokens.CardRadius)
        assertEquals(16.dp, NothingTokens.InnerRadius)
        assertEquals(16.dp, NothingTokens.BubbleRadius)
        assertEquals(999.dp, NothingTokens.PillRadius)
        assertEquals(999.dp, NothingTokens.ComposerRadius)
    }
}
