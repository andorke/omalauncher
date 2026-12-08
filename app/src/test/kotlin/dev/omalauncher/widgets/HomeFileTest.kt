package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFileTest {
    @Test fun versionTwoKeepsAnEmptyHomeBeforeTheNativeWidgetPage() {
        val decoded = HomeFile.decode(Toml.parse("""
            version = 2
            [[page]]
            tiles = []
            [[page]]
            tiles = [ { native_widget = "android-widget:calendar", x = 0, y = 0, w = 3, h = 2 } ]
        """.trimIndent()), 5)
        assertEquals(2, decoded.layout.pages.size)
        assertEquals(listOf(1, 2), HomeFile.numbers(decoded.layout.pages))
        assertEquals(TilePage(emptyList()), decoded.layout.pages.first())
    }

    @Test fun versionThreeRoundTripsLeftTilePageBeforeAnEmptyHomePage() {
        val left = HomeLayout(
            5,
            listOf(
                TilePage(listOf(NativeWidgetTile("android-widget:weather", Cell(0, 0, 5, 2)), WidgetTile("clock.owl", Cell(0, 2, 2, 2)))),
                TilePage(emptyList(), home = true),
                TilePage(listOf(WidgetTile("60-owl.owl", Cell(0, 0, 5, 2)))),
            ),
        )
        val cover = HomeLayout(
            4,
            listOf(
                TilePage(listOf(NativeWidgetTile("android-widget:weather", Cell(0, 0, 4, 2)))),
                TilePage(emptyList(), home = true),
            ),
        )
        val unfolded = HomeLayout(
            10,
            listOf(
                TilePage(listOf(WidgetTile("clock.owl", Cell(0, 0, 4, 2)))),
                TilePage(listOf(WidgetTile("60-owl.owl", Cell(0, 0, 6, 2))), home = true),
            ),
        )
        val text = Toml.write(HomeFile.encode(emptyMap(), left, mapOf(Screen.COVER to cover, Screen.UNFOLDED to unfolded)), HomeFile.HEADER)
        val decoded = HomeFile.decode(Toml.parse(text), 5) { if (it == Screen.UNFOLDED) 10 else 5 }
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(left, decoded.layout)
        assertEquals(cover, decoded.screens[Screen.COVER])
        assertEquals(unfolded, decoded.screens[Screen.UNFOLDED])
        assertEquals(listOf(0, 1, 2), HomeFile.numbers(decoded.layout.pages))
        assertEquals(listOf(0, 1), HomeFile.numbers(decoded.screens.getValue(Screen.COVER).pages))
        assertEquals(listOf(0, 1), HomeFile.numbers(decoded.screens.getValue(Screen.UNFOLDED).pages))
    }

    @Test fun validatesHomeMarkerTypeAndDuplicates() {
        val text =
            """
            version = 3
            [[page]]
            home = "yes"
            tiles = [ { widget = "a.owl" } ]
            [[page]]
            home = true
            tiles = [ { widget = "b.owl" } ]
            [[page]]
            home = true
            tiles = [ { widget = "c.owl" } ]
            """.trimIndent()
        val decoded = HomeFile.decode(Toml.parse(text), 5)
        assertEquals(listOf(0, 1, 2), HomeFile.numbers(decoded.layout.pages))
        val problems = decoded.problems.joinToString("\n")
        assertTrue(problems, "page 1: home takes true or false" in problems)
        assertTrue(problems, "page 3: home is already set on an earlier page" in problems)
    }

    @Test fun nativeWidgetsAndLegacyTilesRoundTripAcrossScreens() {
        val layout = HomeLayout(5, listOf(TilePage(listOf(WidgetTile("clock.owl", Cell(0, 0, 2, 1)), AppTile("example", Cell(2, 0, 1, 1)), NativeWidgetTile("android-widget:one", Cell(0, 1, 5, 2))))))
        val cover = HomeLayout(3, listOf(TilePage(listOf(NativeWidgetTile("android-widget:one", Cell(0, 0, 3, 2))))))
        val encoded = HomeFile.encode(emptyMap(), layout, mapOf(Screen.COVER to cover))
        val decoded = HomeFile.decode(encoded, 5)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(cover, decoded.screens[Screen.COVER])
        assertEquals(layout.copy(pages = listOf(TilePage((layout.pages.single() as TilePage).tiles.map(::unsized)))), decoded.layout)
    }

    @Test fun nativeWidgetReferencesKeepTheirSizeAndLocalIdentity() {
        val source = Toml.parse("""
            version = 2
            columns = 5
            extra = "keep"
            [[page]]
            tiles = [ { native_widget = "android-widget:calendar", x = 1, y = 2, w = 3, h = 2 } ]
        """.trimIndent())
        val decoded = HomeFile.decode(source, 5)
        assertEquals(emptyList<String>(), decoded.problems)
        val encoded = HomeFile.encode(source, decoded.layout)
        val pages = encoded["page"] as List<*>
        val tiles = (pages.single() as Map<*, *>)["tiles"] as List<*>
        val tile = tiles.single() as Map<*, *>
        assertEquals("android-widget:calendar", tile["native_widget"])
        assertEquals(3.0, tile["w"])
        assertEquals(2.0, tile["h"])
        assertEquals("keep", encoded["extra"])
    }

    private val layout =
        HomeLayout(
            6,
            listOf(
                FacePage("terminal.owl"),
                TilePage(
                    listOf(
                        WidgetTile("50-memory.owl", Cell(0, 0, 3, 4)),
                        AppTile("org.mozilla.firefox", Cell(3, 0, 1, 1)),
                        FolderTile("Work", listOf("com.slack", "linux:foot"), Cell(4, 0, 1, 1)),
                        FolderTile(null, listOf("a", "b"), Cell(5, 0, 1, 1)),
                    ),
                ),
                TilePage(listOf(WidgetTile("60-owl.owl", Cell(0, 0, 6, 3)))),
            ),
        )

    @Test fun readsWhatItWrites() {
        val text = Toml.write(HomeFile.encode(emptyMap(), layout), HomeFile.HEADER)
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(layout.copy(pages = layout.pages.map { p -> if (p is TilePage) TilePage(p.tiles.map(::unsized)) else p }), decoded.layout)
    }

    private fun unsized(t: Tile) =
        when (t) {
            is WidgetTile -> t
            is NativeWidgetTile -> t
            is AppTile -> t.copy(cell = t.cell?.copy(w = 0, h = 0))
            is FolderTile -> t.copy(cell = t.cell?.copy(w = 0, h = 0))
        }

    @Test fun keepsKeysItDoesntKnow() {
        val table = Toml.parse("version = 1\nfuture = \"x\"\n[[page]]\nface = \"a.owl\"\n")
        assertEquals("x", HomeFile.encode(table, layout)["future"])
    }

    @Test fun writesAndReadsACoverSection() {
        val cover = HomeLayout(4, listOf(TilePage(listOf(WidgetTile("50-memory.owl", Cell(0, 0, 4, 3)), AppTile("org.mozilla.firefox", Cell(0, 3, 1, 1)))), TilePage(listOf(WidgetTile("60-owl.owl", null)))))
        val text = Toml.write(HomeFile.encode(emptyMap(), layout, mapOf(Screen.COVER to cover)), HomeFile.HEADER)
        val mainPages = text.lastIndexOf("[[page]]")
        val section = text.indexOf("[cover]\ncolumns = 4\n")
        assertTrue(text, section > mainPages && text.indexOf("[[cover.page]]", section) > section)
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(setOf(Screen.MAIN, Screen.COVER), decoded.screens.keys)
        assertEquals(decoded.layout, decoded.screens[Screen.MAIN])
        assertEquals(cover.copy(pages = cover.pages.map { p -> if (p is TilePage) TilePage(p.tiles.map(::unsized)) else p }), decoded.screens[Screen.COVER])
    }

    @Test fun writesAndReadsAnUnfoldedSectionOnItsOwnGrid() {
        val unfolded = HomeLayout(12, listOf(TilePage(listOf(WidgetTile("50-memory.owl", Cell(0, 0, 6, 4)), WidgetTile("60-owl.owl", Cell(6, 0, 6, 3))))))
        val cover = HomeLayout(6, listOf(TilePage(listOf(WidgetTile("60-owl.owl", Cell(0, 0, 6, 3))))))
        val text = Toml.write(HomeFile.encode(emptyMap(), layout, mapOf(Screen.COVER to cover, Screen.UNFOLDED to unfolded)), HomeFile.HEADER)
        assertTrue(text, text.contains("[unfolded]\ncolumns = 12\n") && text.contains("[[unfolded.page]]"))
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(unfolded, decoded.screens[Screen.UNFOLDED])
        assertEquals(cover, decoded.screens[Screen.COVER])
        val bare = HomeFile.decode(Toml.parse("[[page]]\nface = \"a.owl\"\n[[unfolded.page]]\ntiles = [ { widget = \"b.owl\", x = 6, y = 0, w = 6, h = 2 } ]\n"), 6) { if (it == Screen.UNFOLDED) 12 else 6 }
        assertEquals(12, bare.screens.getValue(Screen.UNFOLDED).columns)
        assertEquals(6, bare.layout.columns)
    }

    @Test fun aFileWithoutACoverSectionHasNoCoverLayout() {
        val decoded = HomeFile.decode(Toml.parse("[[page]]\nface = \"a.owl\"\n"), 6)
        assertEquals(setOf(Screen.MAIN), decoded.screens.keys)
        val bad = HomeFile.decode(Toml.parse("[[page]]\nface = \"a.owl\"\n[cover]\ncolumns = 0\n[[cover.page]]\nother = 1\n"), 6)
        assertEquals(setOf(Screen.MAIN, Screen.COVER), bad.screens.keys)
        assertEquals(6, bad.screens.getValue(Screen.COVER).columns)
        val problems = bad.problems.joinToString("\n")
        assertTrue(problems, "cover.columns:" in problems && "cover.page 1: other isn't a page's" in problems)
    }

    @Test fun numbersPagesFromTheFirstOfTiles() {
        assertEquals(listOf(-1, 0, 1, 2, 3), HomeFile.numbers(listOf(FacePage("a"), FacePage("b"), TilePage(emptyList()), FacePage("c"), TilePage(emptyList()))))
        assertEquals(listOf(1), HomeFile.numbers(listOf(TilePage(emptyList()))))
        assertEquals(listOf(-1, 0), HomeFile.numbers(listOf(FacePage("a"), FacePage("b"))))
    }

    @Test fun tilesWithoutAPlaceTakeTheFirstFreeSpot() {
        val decoded = HomeFile.decode(Toml.parse("[[page]]\ntiles = [ { widget = \"a.owl\" }, { app = \"b\", x = 2, y = 1 } ]\n"), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(TilePage(listOf(WidgetTile("a.owl", null), AppTile("b", Cell(2, 1, 0, 0)))), decoded.layout.pages.single())
    }

    @Test fun saysWhatItCouldntRead() {
        val text =
            """
            columns = 2.5
            [[page]]
            face = "a.owl"
            tiles = [ { widget = "b.owl", x = 1 }, { app = "c", widget = "d" }, { app = "" }, { widget = "e.owl", x = 0, y = 0, w = 0, h = 2 }, "f" ]
            other = 1
            """.trimIndent()
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(6, decoded.layout.columns)
        assertEquals(listOf(FacePage("a.owl"), TilePage(listOf(WidgetTile("b.owl", null), WidgetTile("e.owl", Cell(0, 0, 0, 0))))), decoded.layout.pages)
        val problems = decoded.problems.joinToString("\n")
        for (part in listOf("columns:", "other isn't a page's", "its tiles went on the next", "tile 1: x and y", "tile 2: a tile is one of", "tile 3: app takes", "tile 4: w takes", "tile 5: write a tile")) {
            assertTrue(problems, part in problems)
        }
    }

    @Test fun fiveColumnLayoutPreservesFifthColumnFolderWithoutDoubleRescale() {
        val text =
            """
            version = 1
            columns = 5
            [[page]]
            tiles = [
              { folder = "Работа", apps = ["a", "b"], x = 3, y = 1 },
              { folder = "Сбер", apps = ["c", "d"], x = 4, y = 1 }
            ]
            """.trimIndent()
        val decoded = HomeFile.decode(Toml.parse(text), 5)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(5, decoded.layout.columns)
        val tiles = (decoded.layout.pages.single() as TilePage).tiles.filterIsInstance<FolderTile>()
        val sber = tiles.first { it.name == "Сбер" }
        assertEquals(Cell(4, 1, 0, 0), sber.cell)
        assertEquals(Cell(4, 1, 1, 1), Cell(4, 1, 1, 1).rescaled(5, 5))
    }
}
