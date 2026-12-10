package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StyleTest {
    @Test fun parsesSectionsAndValues() {
        val t =
            Toml.parse(
                """
                # a comment
                version = 1
                theme = "nord" # trailing
                [home]
                gaps-in = 4.5
                tile-borders = false
                literal = 'literal \n'
                [status-bar]
                background = "#1a1b26"
                navigation-bar.opacity = 1
                """.trimIndent(),
            )
        assertEquals(1.0, t["version"])
        assertEquals("nord", t["theme"])
        assertEquals(4.5, t["home.gaps-in"])
        assertEquals(false, t["home.tile-borders"])
        assertEquals("literal \\n", t["home.literal"])
        assertEquals("#1a1b26", t["status-bar.background"])
        assertEquals(1.0, t["status-bar.navigation-bar.opacity"])
    }

    @Test fun reportsTheLineItCantRead() {
        for ((text, line) in listOf("a = 1\nb = nord" to 2, "[home\n" to 1, "a = [1, 2" to 1, "a = { b = 1" to 1, "a = 1\na = 2" to 2, "a = \"open" to 1, "\"my key\" = 1" to 1, "[\"a.b\"]" to 1)) {
            try {
                Toml.parse(text)
                fail("parsed: $text")
            } catch (e: Toml.Error) {
                assertEquals(text, line, e.line)
            }
        }
    }

    @Test fun writesWhatItReads() {
        val t = linkedMapOf<String, Any>("version" to 1.0, "theme" to "a \"b\"", "widgets.gaps-in" to 6.0, "corners.scale" to 0.5, "home.recent-apps" to false)
        val text = Toml.write(t)
        assertEquals(t, Toml.parse(text))
        assertTrue(text, "gaps-in = 6\n" in text)
        assertEquals(1, Regex("\\[home]").findAll(text).count())
    }

    @Test fun writesControlCharactersReadably() {
        val t = linkedMapOf<String, Any>("terminal.font" to "a\rb\u0001c\td\ne\\f\u007f")
        assertEquals(t, Toml.parse(Toml.write(t)))
        assertEquals("\u00e9", Toml.parse("a = \"\\u00e9\"")["a"])
    }

    @Test fun keepsUnknownKeysReadably() {
        val table = Toml.parse("version = 1\nfuture-thing = 1\n[future]\nnested.key = \"x\"\n")
        val text = Toml.write(StyleFile.encode(table, Style()))
        assertEquals(table, Toml.parse(text))
    }

    @Test fun defaultsFileReadsAsTheDefaults() {
        val decoded = StyleFile.decode(Toml.parse(StyleFile.defaultsText()))
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(Style(), decoded.style)
    }

    @Test fun badValuesKeepThePreviousOne() {
        val previous = Style().with(Style.GAPS_IN, 10.0)
        val t = linkedMapOf<String, Any>("widgets.gaps-in" to 99.0, "corners.scale" to "round", "status-bar.background" to "acent", "home.tiles" to true)
        val decoded = StyleFile.decode(t, previous)
        assertEquals(10.0, decoded.style[Style.GAPS_IN], 0.0)
        assertEquals(0.0, decoded.style[Style.CORNER_SCALE], 0.0)
        assertEquals(ColorSpec.THEME, decoded.style[Style.STATUS_BAR.background])
        assertEquals(4, decoded.problems.size)
        assertTrue(decoded.problems[0], decoded.problems[0].startsWith("widgets.gaps-in: takes a number from 0 to 24; keeping 10"))
        assertTrue(decoded.problems.last().startsWith("home.tiles: not a setting"))
    }

    @Test fun outOfPresetValuesAreFine() {
        val t = linkedMapOf<String, Any>("corners.scale" to 0.75, "terminal.text" to 13.0, "navigation-bar.border" to "none", "status-bar.background" to "Accent")
        val decoded = StyleFile.decode(t)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(0.75, decoded.style[Style.CORNER_SCALE], 0.0)
        assertEquals("accent", decoded.style[Style.STATUS_BAR.background])
        assertEquals(ColorSpec.NONE, decoded.style[Style.NAVIGATION_BAR.border])
    }

    @Test fun terminalIsFootUnlessPicked() {
        assertFalse(Style()[Style.TERMINAL_BUILT_IN])
        val decoded = StyleFile.decode(mapOf("terminal.built-in" to true))
        assertEquals(emptyList<String>(), decoded.problems)
        assertTrue(decoded.style[Style.TERMINAL_BUILT_IN])
        assertEquals(1, StyleFile.decode(mapOf("terminal.built-in" to "yes")).problems.size)
    }

    @Test fun keyboardButtonShowsUnlessHidden() {
        assertTrue(Style()[Style.KEYBOARD_BUTTON])
        val decoded = StyleFile.decode(mapOf("window.keyboard-button" to false))
        assertEquals(emptyList<String>(), decoded.problems)
        assertFalse(decoded.style[Style.KEYBOARD_BUTTON])
    }

    @Test fun eachBarHasItsOwnBorderWidth() {
        val decoded = StyleFile.decode(mapOf("status-bar.border-width" to 0.0, "navigation-bar.border-width" to 9.0))
        assertEquals(0.0, decoded.style[Style.STATUS_BAR.borderWidth], 0.0)
        assertEquals(2.0, decoded.style[Style.NAVIGATION_BAR.borderWidth], 0.0)
        assertEquals(listOf("navigation-bar.border-width"), decoded.problems.map { it.substringBefore(':') })
    }

    @Test fun gapsAndBordersReadApart() {
        val t = linkedMapOf<String, Any>("widgets.gaps-in" to 3.0, "widgets.gaps-out" to 20.0, "widgets.border-focused" to "#ff0000", "widgets.border-width" to 0.0)
        val decoded = StyleFile.decode(t)
        assertEquals(3.0, decoded.style[Style.GAPS_IN], 0.0)
        assertEquals(20.0, decoded.style[Style.GAPS_OUT], 0.0)
        assertEquals("#ff0000", decoded.style[Style.TILE_BORDER_FOCUSED])
        assertEquals(0.0, decoded.style[Style.TILE_BORDER_WIDTH], 0.0)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(2, StyleFile.decode(mapOf("widgets.border" to "none", "widgets.border-focused" to "none")).problems.size)
    }

    @Test fun columnsAreAWholeNumberFromFourToNine() {
        assertEquals(6, Style()[Style.COLUMNS])
        val five = Toml.parse("[home]\ncolumns = 5\n")
        assertEquals(5, StyleFile.decode(five).style[Style.COLUMNS])
        assertEquals("version = ${StyleFile.VERSION}\n\n[home]\ncolumns = 5\n", Toml.write(StyleFile.encode(five, Style().with(Style.COLUMNS, 5)), ""))
        for (bad in listOf(5.5, 3.0, 10.0)) {
            val decoded = StyleFile.decode(mapOf("home.columns" to bad), Style().with(Style.COLUMNS, 5))
            assertEquals(5, decoded.style[Style.COLUMNS])
            assertEquals(listOf("home.columns: takes a whole number from 4 to 9; keeping 5"), decoded.problems)
        }
    }

    @Test fun widgetsOpacityAndFrost() {
        // A file from before them: the glass as it always was, no frost.
        assertEquals(Style.GLASS, StyleFile.decode(Toml.parse("[widgets]\ngaps-in = 3\n")).style[Style.TILE_OPACITY], 0.0)
        assertEquals(false, Style()[Style.TILE_FROST])
        val t = Toml.parse("[widgets]\nopacity = 0.6\nfrost = true\n")
        val decoded = StyleFile.decode(t)
        assertEquals(0.6, decoded.style[Style.TILE_OPACITY], 0.0)
        assertEquals(true, decoded.style[Style.TILE_FROST])
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(1.0, StyleFile.decode(Toml.parse("[widgets]\nopacity = 1\n")).style[Style.TILE_OPACITY], 0.0)
        assertEquals("version = ${StyleFile.VERSION}\n\n[widgets]\nopacity = 0.6\nfrost = true\n", Toml.write(StyleFile.encode(t, decoded.style), ""))
        val previous = Style().with(Style.TILE_OPACITY, 0.7)
        val bad = StyleFile.decode(mapOf("widgets.opacity" to 1.5, "widgets.frost" to "yes"), previous)
        assertEquals(0.7, bad.style[Style.TILE_OPACITY], 0.0)
        assertEquals(false, bad.style[Style.TILE_FROST])
        assertEquals(listOf("widgets.opacity", "widgets.frost"), bad.problems.map { it.substringBefore(':') })
        assertEquals(Style.GLASS, decoded.style[Style.STATUS_BAR.opacity], 0.0)
    }

    @Test fun absentKeysAreDefaultsNotThePreviousValues() {
        val previous = Style().with(Style.GAPS_IN, 10.0)
        assertEquals(6.0, StyleFile.decode(emptyMap(), previous).style[Style.GAPS_IN], 0.0)
    }

    @Test fun encodesOnlyWhatDiffersAndKeepsUnknownKeys() {
        val table = linkedMapOf<String, Any>("version" to 1.0, "future.thing" to "x", "widgets.gaps-in" to 8.0)
        val style = Style().with(Style.GAPS_IN, 6.0).with(Style.TILE_BORDER_WIDTH, 0.0).with(Style.THEME, "nord")
        val out = StyleFile.encode(table, style)
        assertEquals(linkedMapOf<String, Any>("version" to 1.0, "future.thing" to "x", "theme" to "nord", "widgets.border-width" to 0.0), out)
    }

    @Test fun noChangeNoDifference() {
        val a = Style().with(Style.GAPS_IN, 6.0)
        assertEquals(Style(), a)
        assertEquals(setOf("widgets.gaps-in"), Style().with(Style.GAPS_IN, 7.0).changed(Style()))
        assertFalse(Style().with(Style.THEME, "nord") == Style())
    }

    @Test fun newerFilesAreReadAsTheyAre() {
        val t = linkedMapOf<String, Any>("version" to 9.0)
        StyleFile.migrate(t)
        assertEquals(9.0, t["version"])
        val none = linkedMapOf<String, Any>()
        StyleFile.migrate(none)
        assertEquals(StyleFile.VERSION.toDouble(), none["version"])
    }

    @Test fun versionsBelowOneReadAsTheFirst() {
        for (v in listOf(0.0, -3.0)) {
            val t = linkedMapOf<String, Any>("version" to v)
            StyleFile.migrate(t)
            assertEquals(StyleFile.VERSION.toDouble(), t["version"])
        }
    }

    @Test fun aMigrationPerVersion() {
        assertEquals(StyleFile.VERSION - 1, StyleFile.MIGRATIONS.size)
    }

    @Test fun retiresBothMascotSelectionsAndKeepsTheDimensionalMode() {
        for (model in listOf("led-spheres", "plush-agy")) {
            for (version in listOf("", "version = 1\n")) {
                val table = Toml.parse("${version}theme = \"nord\"\n[agent]\nmascot-3d = true\nmascot-model = \"$model\"\n")
                StyleFile.migrate(table)
                val decoded = StyleFile.decode(table)
                assertEquals(emptyList<String>(), decoded.problems)
                assertTrue(decoded.style[Style.MASCOT_3D])
                assertEquals("nord", decoded.style[Style.THEME])
                assertEquals(
                    mapOf("version" to StyleFile.VERSION.toDouble(), "theme" to "nord", "agent.mascot-3d" to true),
                    StyleFile.encode(table, decoded.style),
                )
            }
        }
    }

    @Test fun nothingStyleKeysRoundTripAndDefaultsHaveUniqueSections() {
        val parsed =
            StyleFile.decode(
                Toml.parse(
                    """
                    appearance = "nothing"
                    [accent]
                    source = "aqua"
                    [icons]
                    look = "dots"
                    [wallpaper]
                    pattern = "dots"
                    [widgets]
                    border-focused = "signal"
                    """.trimIndent(),
                ),
            )
        assertEquals(emptyList<String>(), parsed.problems)
        assertEquals("nothing", parsed.style[Style.APPEARANCE])
        assertEquals("aqua", parsed.style[Style.ACCENT_SOURCE])
        assertEquals("dots", parsed.style[Style.ICON_LOOK])
        assertEquals("dots", parsed.style[Style.WALLPAPER_PATTERN])
        assertEquals("signal", parsed.style[Style.TILE_BORDER_FOCUSED])

        val headers = StyleFile.defaultsText().lines().filter { it.startsWith("[") && it.endsWith("]") }
        assertEquals(headers.distinct(), headers)
    }

    @Test fun invalidChoiceReportsAllowedValues() {
        val parsed = StyleFile.decode(mapOf("appearance" to "glass"))
        assertEquals("omarchy", parsed.style[Style.APPEARANCE])
        assertEquals(1, parsed.problems.size)
        assertTrue(parsed.problems.single().contains("\"nothing\""))
    }

    @Test fun agentDeckKeysRoundTripAndDefaultsStayContiguous() {
        val parsed =
            StyleFile.decode(
                Toml.parse(
                    """
                    [agent]
                    deck = "on"
                    deck-mode = "full"
                    status-pos = "top"
                    """.trimIndent(),
                ),
            )
        assertEquals(emptyList<String>(), parsed.problems)
        assertEquals("on", parsed.style[Style.AGENT_DECK])
        assertEquals("full", parsed.style[Style.AGENT_DECK_MODE])
        assertEquals("top", parsed.style[Style.AGENT_DECK_STATUS_POS])

        val headers = StyleFile.defaultsText().lines().filter { it.startsWith("[") && it.endsWith("]") }
        assertEquals(headers.distinct(), headers)
    }

    @Test fun leftFeedDefaultsToAutoAndRoundTripsInHomeSection() {
        assertEquals("auto", Style()[Style.LEFT_FEED])
        val parsed = StyleFile.decode(Toml.parse("[home]\nleft-feed = \"com.amirzaidi.aidlbridge\"\n"))
        assertEquals(emptyList<String>(), parsed.problems)
        assertEquals("com.amirzaidi.aidlbridge", parsed.style[Style.LEFT_FEED])
        val off = StyleFile.decode(Toml.parse("[home]\nleft-feed = \"off\"\n"))
        assertEquals("off", off.style[Style.LEFT_FEED])
        val headers = StyleFile.defaultsText().lines().filter { it.startsWith("[") && it.endsWith("]") }
        assertEquals(headers.distinct(), headers)
    }

    @Test fun themeModeAndNothingSurfaceRoundTripWithUniqueSections() {
        assertEquals("auto", Style()[Style.THEME_MODE])
        assertEquals("monet", Style()[Style.NOTHING_SURFACE])
        val parsed =
            StyleFile.decode(
                Toml.parse(
                    """
                    [theme]
                    mode = "light"
                    [nothing]
                    surface = "glass"
                    """.trimIndent(),
                ),
            )
        assertEquals(emptyList<String>(), parsed.problems)
        assertEquals("light", parsed.style[Style.THEME_MODE])
        assertEquals("glass", parsed.style[Style.NOTHING_SURFACE])

        val bad = StyleFile.decode(mapOf("theme.mode" to "sepia", "nothing.surface" to "wood"))
        assertEquals("auto", bad.style[Style.THEME_MODE])
        assertEquals("monet", bad.style[Style.NOTHING_SURFACE])
        assertEquals(2, bad.problems.size)

        val headers = StyleFile.defaultsText().lines().filter { it.startsWith("[") && it.endsWith("]") }
        assertEquals(headers.distinct(), headers)
    }
}
