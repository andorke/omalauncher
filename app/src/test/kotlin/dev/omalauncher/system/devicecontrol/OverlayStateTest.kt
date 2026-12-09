package dev.omalauncher.system.devicecontrol

import dev.omalauncher.system.devicecontrol.overlay.BubbleSnap
import dev.omalauncher.system.devicecontrol.overlay.DismissTarget
import dev.omalauncher.system.devicecontrol.overlay.DismissTargetZone
import dev.omalauncher.system.devicecontrol.overlay.GeminiEdgeShaders
import dev.omalauncher.system.devicecontrol.overlay.OverlayHostPlanner
import dev.omalauncher.system.devicecontrol.overlay.VirtualScreenLaunchOverlayView
import dev.omalauncher.system.devicecontrol.overlay.VirtualScreenLaunchTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OverlayStateTest {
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
    fun edgeSnapChoosesNearestSideAndClampsY() {
        val (left, y) =
            BubbleSnap.compute(
                currentX = 120f,
                currentY = 9999f,
                bubbleW = 140,
                bubbleH = 320,
                screenW = 1080,
                screenH = 2400,
                marginPx = 16,
            )
        assertTrue(left)
        assertTrue(y in 0f..2080f)

        val rightSnap =
            BubbleSnap.compute(
                currentX = 820f,
                currentY = -50f,
                bubbleW = 140,
                bubbleH = 320,
                screenW = 1080,
                screenH = 2400,
                marginPx = 16,
                topInsetPx = 120,
                bottomInsetPx = 80,
            )
        assertFalse(rightSnap.left)
        assertEquals(924f, rightSnap.x, 0.5f)
        assertEquals(120f, rightSnap.y, 0.5f)
        assertEquals(0f, rightSnap.yFraction, 0.001f)

        val restored =
            BubbleSnap.positionFor(
                left = false,
                yFraction = 0.5f,
                bubbleW = 140,
                bubbleH = 320,
                screenW = 1080,
                screenH = 2400,
                marginPx = 16,
                topInsetPx = 120,
                bottomInsetPx = 80,
            )
        assertEquals(924, restored.first)
        assertEquals(1060, restored.second)
    }

    @Test
    fun virtualScreenLaunchTimelineSamplesAllFourPhasesCleanly() {
        val start = VirtualScreenLaunchTimeline.sample(0L)
        assertEquals(1, start.phase)
        assertEquals(0f, start.edgeTraceProgress, 0.001f)
        assertFalse(start.twinVisible)
        assertFalse(start.tapVisible)
        assertEquals(0f, start.captionAlpha, 0.001f)
        assertFalse(start.finished)

        val midPhase1 = VirtualScreenLaunchTimeline.sample(250L)
        assertEquals(1, midPhase1.phase)
        assertTrue(midPhase1.edgeTraceProgress in 0.2f..0.99f)
        assertTrue(midPhase1.sweepAlpha > 0.1f)
        assertFalse(midPhase1.twinVisible)
        assertEquals(0f, midPhase1.captionAlpha, 0.001f)

        val midPhase2 = VirtualScreenLaunchTimeline.sample(750L)
        assertEquals(2, midPhase2.phase)
        assertEquals(1f, midPhase2.edgeTraceProgress, 0.001f)
        assertTrue(midPhase2.twinVisible)
        assertTrue(midPhase2.twinScale in 0.35f..0.95f)
        assertTrue(midPhase2.twinRotationY in -15f..-1f)
        assertTrue(midPhase2.twinRotationZ in 0.2f..2.9f)
        assertTrue(midPhase2.twinShiftXFraction > 0f)
        assertTrue(midPhase2.twinShiftYFraction < 0f)
        assertEquals(0f, midPhase2.captionAlpha, 0.001f)

        val phase3 = VirtualScreenLaunchTimeline.sample(1425L)
        assertEquals(3, phase3.phase)
        assertTrue(phase3.twinVisible)
        assertEquals(0.30f, phase3.twinScale, 0.01f)
        assertEquals(-16f, phase3.twinRotationY, 0.1f)
        assertEquals(3f, phase3.twinRotationZ, 0.1f)
        assertEquals(1f, phase3.twinAlpha, 0.01f)
        assertEquals(0f, phase3.captionAlpha, 0.001f)
        assertTrue(phase3.tapVisible)
        assertTrue(phase3.tapPulseProgress in 0.4f..0.6f)

        val phase4 = VirtualScreenLaunchTimeline.sample(2050L)
        assertEquals(4, phase4.phase)
        assertTrue(phase4.twinScale in 0.16f..0.29f)
        assertTrue(phase4.twinAlpha in 0.05f..0.95f)
        assertEquals(0f, phase4.captionAlpha, 0.001f)
        assertTrue(phase4.twinShiftYFraction < -0.24f)
        assertFalse(phase4.finished)

        val done = VirtualScreenLaunchTimeline.sample(VirtualScreenLaunchTimeline.TOTAL_DURATION_MS)
        assertTrue(done.finished)
        assertEquals(0f, done.twinAlpha, 0.001f)
        assertEquals(0f, done.captionAlpha, 0.001f)
        assertEquals(0f, done.edgeGlowAlpha, 0.001f)
        assertEquals(0.16f, done.twinScale, 0.01f)

        assertEquals(
            "купи молоко в самокате",
            VirtualScreenLaunchOverlayView.normalizeLaunchGoal("  купи   молоко\nв самокате  "),
        )
        assertEquals("", VirtualScreenLaunchOverlayView.normalizeLaunchGoal("   \n\t "))
    }

    @Test
    fun overlayHostPlannerSeparatesMainAndVirtualAndFocusability() {
        val planner = OverlayHostPlanner()

        val vdStart =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.Invocation,
                ),
            )
        assertTrue(vdStart.triggerVirtualLaunch)
        assertFalse(vdStart.mountMainEdge)
        assertFalse(vdStart.mountBubble)
        assertFalse(vdStart.mountConfirm)

        val vdProcessing =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.Processing,
                    step = 2,
                ),
            )
        assertFalse(vdProcessing.triggerVirtualLaunch)
        assertFalse(vdProcessing.mountMainEdge)
        assertTrue(vdProcessing.mountBubble)
        assertFalse(vdProcessing.mountConfirm)

        val vdViewerOpen =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.Processing,
                    step = 2,
                ),
                viewerVisible = true,
            )
        assertFalse(vdViewerOpen.mountBubble)

        val vdDismissed =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.Processing,
                    step = 2,
                ),
                bubbleDismissed = true,
            )
        assertFalse(vdDismissed.mountBubble)

        val vdHeld =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.AwaitingUser,
                    heldForChat = true,
                    step = 2,
                ),
            )
        assertFalse(vdHeld.triggerVirtualLaunch)
        assertFalse(vdHeld.cancelVirtualLaunch)
        assertFalse(vdHeld.mountMainEdge)
        assertTrue(vdHeld.mountBubble)

        val vdResumedFromHold =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.Processing,
                    heldForChat = false,
                    step = 0,
                ),
            )
        assertFalse(vdResumedFromHold.triggerVirtualLaunch)
        assertFalse(vdResumedFromHold.mountMainEdge)

        val vdRestartConflated =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.Invocation,
                    step = 0,
                ),
            )
        assertTrue(vdRestartConflated.triggerVirtualLaunch)
        assertFalse(vdRestartConflated.mountMainEdge)

        val vdExit =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.Exit,
                ),
            )
        assertTrue(vdExit.cancelVirtualLaunch)
        assertFalse(vdExit.triggerVirtualLaunch)

        val mainActive =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Main,
                    phase = OverlayPhase.Processing,
                    step = 1,
                ),
            )
        assertTrue(mainActive.mountMainEdge)
        assertTrue(mainActive.mountBubble)
        assertFalse(mainActive.mountConfirm)
        assertFalse(mainActive.confirmFocusable)

        val mainApproval =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Main,
                    phase = OverlayPhase.AwaitingUser,
                    pendingApproval = PendingApproval("w1", "Pay 349", "ru.samokat.app", isVirtual = false),
                ),
            )
        assertTrue(mainApproval.mountMainEdge)
        assertFalse(mainApproval.mountBubble)
        assertTrue(mainApproval.mountConfirm)
        assertFalse(mainApproval.confirmFocusable)

        val mainQuestion =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Main,
                    phase = OverlayPhase.AwaitingUser,
                    pendingQuestion = PendingQuestion("w2", "Which apartment?"),
                ),
            )
        assertTrue(mainQuestion.mountMainEdge)
        assertFalse(mainQuestion.mountBubble)
        assertTrue(mainQuestion.mountConfirm)
        assertTrue(mainQuestion.confirmFocusable)

        val mainExit =
            planner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Main,
                    phase = OverlayPhase.Exit,
                ),
            )
        assertFalse(mainExit.mountBubble)
        assertFalse(mainExit.mountConfirm)
        assertTrue(mainExit.fadeOutMainEdge)
    }

    @Test
    fun dismissTargetZoneDetectsHideStopAndMiss() {
        val density = 3f
        val (hideCenter, stopCenter) = DismissTargetZone.centers(1080, 2400, density, 80)
        val hitHide = DismissTargetZone.hitTest(hideCenter.first, hideCenter.second, 1080, 2400, density, 80)
        assertEquals(DismissTarget.Hide, hitHide.target)
        val hitStop = DismissTargetZone.hitTest(stopCenter.first, stopCenter.second, 1080, 2400, density, 80)
        assertEquals(DismissTarget.Stop, hitStop.target)
        val miss = DismissTargetZone.hitTest(540f, 1200f, 1080, 2400, density, 80)
        assertEquals(DismissTarget.None, miss.target)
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
}
