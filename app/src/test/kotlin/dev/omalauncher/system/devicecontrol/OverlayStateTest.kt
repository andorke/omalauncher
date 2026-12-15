package dev.omalauncher.system.devicecontrol

import dev.omalauncher.system.devicecontrol.overlay.GeminiEdgeShaders
import dev.omalauncher.system.devicecontrol.overlay.OverlayHostPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OverlayStateTest {
    @Test
    fun phoneAndSixVirtualScreensShareOneOrderedListWithoutCountingFinishedTasks() {
        val phone = DeviceSessionUiState(sessionId = "phone", active = true, mode = DisplayMode.Main, phase = OverlayPhase.Acting)
        val apps = (1..6).map { phone.copy(sessionId = "vd$it", mode = DisplayMode.Virtual) }
        val both = DeviceControlUiState(apps + phone + listOf(
            phone.copy(sessionId = "done", phase = OverlayPhase.Exit),
            apps.first().copy(sessionId = "hidden", active = false),
            apps.last().copy(sessionId = "idle", phase = OverlayPhase.Idle),
        ))
        assertEquals(listOf(phone) + apps, both.assistantScreens)
        assertEquals(apps, both.virtualSessions)
        assertEquals(phone, both.actionTarget("phone"))
        assertNull(both.actionTarget("done"))
        assertNull(both.actionTarget("idle"))
        assertNull(both.actionTarget("hidden"))
        assertEquals(apps, both.copy(sessions = apps).assistantScreens)
        val alone = both.copy(sessions = listOf(phone.copy(paused = true)))
        assertTrue(alone.hasActiveSession)
        assertTrue(alone.virtualSessions.isEmpty())
        assertEquals("phone", alone.assistantScreens.single().sessionId)
        val next = alone.copy(sessions = listOf(phone.copy(sessionId = "new")))
        assertNull(next.actionTarget("phone"))
        assertFalse(next.copy(sessions = emptyList()).hasActiveSession)
    }

    @Test
    fun agslShaderSourceDeclaresRequiredUniformsAndMain() {
        val src = GeminiEdgeShaders.AGSL_SOURCE
        listOf(
            "uRes",
            "uTime",
            "uBurstT",
            "uFade",
            "uWarm",
            "uBeamAmt",
            "uIntensity",
            "uCorners",
            "uC1",
            "uC2",
            "uC3",
            "uC4",
            "half4 main(",
            "sdRoundedBox",
            "neuralDots",
        ).forEach { token ->
            assertTrue("missing $token", token in src)
        }
        assertFalse("AGSL must not declare GLSL #version", "#version" in src)
        assertFalse("AGSL uses fragCoord, not gl_FragCoord", "gl_FragCoord" in src)
        assertFalse("descending smoothstep(bBlur, -0.05 is UB in SkSL", "smoothstep(bBlur, -0.05" in src)
        assertFalse("descending smoothstep(bBlur * 1.5, -0.04 is UB in SkSL", "smoothstep(bBlur * 1.5, -0.04" in src)
        assertFalse("descending smoothstep(sBlur, -0.025 is UB in SkSL", "smoothstep(sBlur, -0.025" in src)
        assertFalse("descending smoothstep(sBlur * 1.55, -0.025 is UB in SkSL", "smoothstep(sBlur * 1.55, -0.025" in src)
        assertFalse("smoothstep must never pass negative second edge", Regex("""smoothstep\([^,]+,\s*-""").containsMatchIn(src))
        assertTrue("AGSL must enforce premultiplied rgb <= outA", "clamp(col.rgb, 0.0, outA)" in src)
        assertTrue("AGSL must clamp wave mix factor", "clamp(auroraMask / max(waveA, 0.001), 0.0, 1.0)" in src)
        assertTrue("AGSL must guard atan(0, 0)", "atan(centered.y, centered.x + 1e-6)" in src)
    }

    @Test
    fun phaseTargetsMapEveryOverlayPhase() {
        val idle = GeminiEdgeShaders.targetsFor(OverlayPhase.Idle)
        assertEquals(0f, idle.fade, 0.001f)
        assertEquals(0f, idle.warm, 0.001f)
        assertEquals(0f, idle.beam, 0.001f)
        assertFalse(idle.triggerBurst)

        val invocation = GeminiEdgeShaders.targetsFor(OverlayPhase.Invocation)
        assertEquals(1f, invocation.fade, 0.001f)
        assertEquals(0f, invocation.warm, 0.001f)
        assertTrue(invocation.beam > 0f)
        assertTrue(invocation.triggerBurst)

        val processing = GeminiEdgeShaders.targetsFor(OverlayPhase.Processing)
        assertEquals(1f, processing.fade, 0.001f)
        assertEquals(0f, processing.warm, 0.001f)
        assertEquals(1f, processing.beam, 0.001f)

        val acting = GeminiEdgeShaders.targetsFor(OverlayPhase.Acting)
        assertEquals(1f, acting.fade, 0.001f)
        assertEquals(0f, acting.warm, 0.001f)
        assertTrue(acting.beam > 0.5f)

        val awaiting = GeminiEdgeShaders.targetsFor(OverlayPhase.AwaitingUser)
        assertEquals(1f, awaiting.fade, 0.001f)
        assertEquals(1f, awaiting.warm, 0.001f)

        val manual = GeminiEdgeShaders.targetsFor(OverlayPhase.Manual)
        assertTrue(manual.fade in 0.35f..0.55f)
        assertEquals(0f, manual.warm, 0.001f)

        val exit = GeminiEdgeShaders.targetsFor(OverlayPhase.Exit)
        assertEquals(0f, exit.fade, 0.001f)
        assertEquals(0f, exit.beam, 0.001f)
    }

    @Test
    fun paletteResolutionProducesValidAuroraAndThemeStops() {
        val aurora = GeminiEdgeShaders.resolvePalette(OverlayPalette.Aurora, floatArrayOf(1f, 0f, 0f))
        assertEquals(0.259f, aurora.c1[0], 0.01f)
        assertEquals(0.824f, aurora.c2[1], 0.01f)
        assertEquals(0.878f, aurora.c3[2], 0.01f)
        assertEquals(1.000f, aurora.c4[0], 0.01f)

        val theme = GeminiEdgeShaders.resolvePalette(OverlayPalette.Theme, floatArrayOf(0.48f, 0.64f, 0.97f))
        listOf(theme.c1, theme.c2, theme.c3, theme.c4).forEach { stop ->
            assertEquals(3, stop.size)
            stop.forEach { channel -> assertTrue(channel in 0f..1f) }
        }
        assertEquals(0.48f, theme.c1[0], 0.01f)

        val fallback = GeminiEdgeShaders.resolvePalette(OverlayPalette.Theme, floatArrayOf())
        listOf(fallback.c1, fallback.c2, fallback.c3, fallback.c4).forEach { stop ->
            assertEquals(3, stop.size)
            stop.forEach { channel -> assertTrue(channel in 0f..1f) }
        }
    }

    @Test
    fun screenContextExtractorPicksSafeTitlesAndTabsIgnoringSecrets() {
        val nodes =
            listOf(
                UiNode("n1", "ImageButton", "Назад", null, "com.app:id/back", ScreenBounds(16, 40, 80, 80), true, false, false, false),
                UiNode("n2", "EditText", "SecretPin1234", null, "com.app:id/pin", ScreenBounds(120, 40, 400, 80), true, true, false, true),
                UiNode("n3", "TextView", "Самокат", null, "com.app:id/brand", ScreenBounds(120, 40, 300, 72), false, false, false, false),
                UiNode("n4", "TextView", "Корзина", null, "com.app:id/toolbar_title", ScreenBounds(120, 44, 300, 72), false, false, false, false),
                UiNode("n5", "TextView", "14:35", null, null, ScreenBounds(10, 10, 90, 40), false, false, false, false),
            )
        assertEquals("Корзина", ScreenContextExtractor.extract(nodes, 2400, appLabel = "Самокат"))

        val bottomTabOnly =
            listOf(
                UiNode("t1", "TextView", "Поиск", null, null, ScreenBounds(20, 2200, 200, 90), true, false, false, false, checked = false),
                UiNode("t2", "TextView", "Заказы", null, null, ScreenBounds(320, 2200, 200, 90), true, false, false, false, checked = true),
            )
        assertEquals("Заказы", ScreenContextExtractor.extract(bottomTabOnly, 2400, appLabel = "Самокат"))

        val secretOnly =
            listOf(
                UiNode("p1", "EditText", "my-password", null, "com.app:id/title", ScreenBounds(40, 60, 400, 70), false, true, false, true),
            )
        assertEquals("", ScreenContextExtractor.extract(secretOnly, 2400, appLabel = "Банк"))
    }

    @Test
    fun allFifteenLocalesDefineIdenticalDeviceControlStringKeys() {
        val locales = listOf("", "ar", "de", "es", "fa", "fr", "in", "it", "ja", "pt", "ru", "tr", "uk", "vi", "zh")
        val entryRegex = Regex("""<string\s+name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        val placeholderRegex = Regex("""%\d+\$[ds]""")
        val baseFile = File("src/main/res/values/strings_device_control.xml")
        assertTrue("missing ${baseFile.path}", baseFile.isFile)
        val baseEntries = entryRegex.findAll(baseFile.readText()).associate { it.groupValues[1] to it.groupValues[2] }
        val expectedKeys = baseEntries.keys.toSortedSet()
        val expectedPlaceholders =
            baseEntries.mapValues { (_, value) ->
                placeholderRegex.findAll(value).map { it.value }.toSortedSet()
            }
        assertTrue("expected device control strings", expectedKeys.size >= 35)
        for (locale in locales.drop(1)) {
            val file = File("src/main/res/values-$locale/strings_device_control.xml")
            assertTrue("missing ${file.path}", file.isFile)
            val entries = entryRegex.findAll(file.readText()).associate { it.groupValues[1] to it.groupValues[2] }
            assertEquals("key mismatch in values-$locale", expectedKeys, entries.keys.toSortedSet())
            val placeholders =
                entries.mapValues { (_, value) ->
                    placeholderRegex.findAll(value).map { it.value }.toSortedSet()
                }
            assertEquals("placeholder mismatch in values-$locale", expectedPlaceholders, placeholders)
        }
    }

    @Test
    fun onlyUnlockedMainSessionsOwnWindows() {
        val planner = OverlayHostPlanner()
        val main = DeviceSessionUiState(sessionId = "main", active = true, mode = DisplayMode.Main, phase = OverlayPhase.Acting)
        val virtual = main.copy(sessionId = "v", mode = DisplayMode.Virtual)
        val ui = DeviceControlUiState(listOf(virtual), "v")
        assertFalse(planner.plan(ui).mountMainEdge)
        val both = ui.copy(sessions = listOf(virtual, main.copy(pendingQuestion = PendingQuestion("q", "Reply"))))
        val asking = planner.plan(both)
        assertTrue(asking.mountMainEdge)
        assertTrue(asking.mountConfirm)
        assertTrue(asking.confirmFocusable)
        val locked = planner.plan(both, screenLocked = true)
        assertFalse(locked.mountMainEdge)
        assertFalse(locked.mountConfirm)
        assertTrue(planner.plan(both).mountConfirm)
        assertTrue(planner.plan(ui).fadeOutMainEdge)
        assertFalse(planner.plan(ui).mountConfirm)
    }
}
