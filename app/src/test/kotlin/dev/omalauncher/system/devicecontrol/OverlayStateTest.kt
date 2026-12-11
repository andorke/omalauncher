package dev.omalauncher.system.devicecontrol

import dev.omalauncher.system.devicecontrol.overlay.BubbleChoreography
import dev.omalauncher.system.devicecontrol.overlay.BubbleDragVelocity
import dev.omalauncher.system.devicecontrol.overlay.BubbleSnap
import dev.omalauncher.system.devicecontrol.overlay.DismissTarget
import dev.omalauncher.system.devicecontrol.overlay.DismissTargetZone
import dev.omalauncher.system.devicecontrol.overlay.GeminiEdgeShaders
import dev.omalauncher.system.devicecontrol.overlay.OrbCardLayout
import dev.omalauncher.system.devicecontrol.overlay.OrbSubtitlePolicy
import dev.omalauncher.system.devicecontrol.overlay.OrbSubtitleTone
import dev.omalauncher.system.devicecontrol.overlay.OverlayHostPlanner
import dev.omalauncher.system.devicecontrol.overlay.VirtualScreenLaunchOverlayView
import dev.omalauncher.system.devicecontrol.overlay.VirtualScreenLaunchTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun virtualScreenLaunchTimelineSamplesOrbBirthPhasesCleanly() {
        assertEquals(840L, VirtualScreenLaunchTimeline.TOTAL_DURATION_MS)

        val start = VirtualScreenLaunchTimeline.sample(0L)
        assertEquals(1, start.phase)
        assertEquals(0f, start.edgeTraceProgress, 0.001f)
        assertEquals(0f, start.orbAlpha, 0.001f)
        assertEquals(0f, start.haloAlpha, 0.001f)
        assertFalse(start.finished)

        val midPhase1 = VirtualScreenLaunchTimeline.sample(240L)
        assertEquals(1, midPhase1.phase)
        assertTrue(midPhase1.edgeTraceProgress in 0.5f..0.99f)
        assertTrue(midPhase1.edgeGlowAlpha > 0.4f)
        assertTrue(midPhase1.convergeProgress > 0.5f)
        assertTrue(midPhase1.orbAlpha > 0.1f)
        assertTrue(midPhase1.haloAlpha > 0.1f)
        assertFalse(midPhase1.finished)

        val peakOvershoot = VirtualScreenLaunchTimeline.sample(520L)
        assertEquals(2, peakOvershoot.phase)
        assertEquals(1f, peakOvershoot.edgeTraceProgress, 0.001f)
        assertEquals(1f, peakOvershoot.orbAlpha, 0.001f)
        assertTrue(peakOvershoot.orbScale > 1.0f)
        assertTrue(peakOvershoot.haloScale > 1.35f)
        assertTrue(peakOvershoot.edgeGlowAlpha < 0.75f)
        assertFalse(peakOvershoot.finished)

        val phase3 = VirtualScreenLaunchTimeline.sample(720L)
        assertEquals(3, phase3.phase)
        assertEquals(0f, phase3.edgeGlowAlpha, 0.001f)
        assertEquals(1.0f, phase3.orbScale, 0.001f)
        assertEquals(1.0f, phase3.orbAlpha, 0.001f)
        assertTrue(phase3.haloAlpha in 0.01f..0.22f)
        assertFalse(phase3.finished)

        val done = VirtualScreenLaunchTimeline.sample(VirtualScreenLaunchTimeline.TOTAL_DURATION_MS)
        assertTrue(done.finished)
        assertEquals(0f, done.orbAlpha, 0.001f)
        assertEquals(0f, done.haloAlpha, 0.001f)
        assertEquals(0f, done.edgeGlowAlpha, 0.001f)

        assertEquals(
            "купи молоко в самокате",
            VirtualScreenLaunchOverlayView.normalizeLaunchGoal("  купи   молоко\nв самокате  "),
        )
        assertEquals("", VirtualScreenLaunchOverlayView.normalizeLaunchGoal("   \n\t "))
    }

    @Test
    fun orbCardLayoutComputesAnchoredBoundsAndSmartCropOffset() {
        val rightCard =
            OrbCardLayout.computeCardBounds(
                orbCenterY = 1167f,
                dockLeft = false,
                screenW = 1080,
                screenH = 2400,
                topInset = 120,
                bottomInset = 80,
                cardW = 900f,
                cardH = 820f,
                marginPx = 24f,
            )
        assertEquals(156f, rightCard.left, 0.5f)
        assertEquals(1056f, rightCard.right, 0.5f)
        assertTrue(rightCard.top >= 144f)
        assertTrue(rightCard.bottom <= 2296f)

        val leftCard =
            OrbCardLayout.computeCardBounds(
                orbCenterY = 87f,
                dockLeft = true,
                screenW = 1080,
                screenH = 2400,
                topInset = 120,
                bottomInset = 80,
                cardW = 900f,
                cardH = 820f,
                marginPx = 24f,
            )
        assertEquals(24f, leftCard.left, 0.5f)
        assertEquals(144f, leftCard.top, 0.5f)

        assertEquals(0f, OrbCardLayout.computeSmartCropOffset(null, 2400, 1800f, 520f), 0.1f)
        assertEquals(0f, OrbCardLayout.computeSmartCropOffset(100f, 2400, 1800f, 520f), 0.1f)
        assertEquals(640f, OrbCardLayout.computeSmartCropOffset(1200f, 2400, 1800f, 520f), 0.5f)
        assertEquals(1280f, OrbCardLayout.computeSmartCropOffset(2390f, 2400, 1800f, 520f), 0.5f)
        assertEquals(0f, OrbCardLayout.computeSmartCropOffset(1200f, 2400, 400f, 520f), 0.1f)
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
    fun overlayHostPlannerPulsesInsteadOfRelaunchingWhenSecondVirtualDisplayAdded() {
        val planner = OverlayHostPlanner()
        val s1 =
            DeviceSessionUiState(
                sessionId = "s-1",
                displayId = 10,
                active = true,
                mode = DisplayMode.Virtual,
                phase = OverlayPhase.Invocation,
            )
        val first = planner.plan(DeviceControlUiState(sessions = listOf(s1), focusedSessionId = "s-1"))
        assertTrue(first.triggerVirtualLaunch)
        assertFalse(first.pulseMultiVirtualAdded)

        val s1Run = s1.copy(phase = OverlayPhase.Processing)
        val running = planner.plan(DeviceControlUiState(sessions = listOf(s1Run), focusedSessionId = "s-1"))
        assertFalse(running.triggerVirtualLaunch)
        assertFalse(running.pulseMultiVirtualAdded)
        assertTrue(running.mountBubble)

        val s2 =
            DeviceSessionUiState(
                sessionId = "s-2",
                displayId = 11,
                active = true,
                mode = DisplayMode.Virtual,
                phase = OverlayPhase.Invocation,
            )
        val second = planner.plan(DeviceControlUiState(sessions = listOf(s1Run, s2), focusedSessionId = "s-2"))
        assertFalse(second.triggerVirtualLaunch)
        assertTrue(second.pulseMultiVirtualAdded)
        assertTrue(second.mountBubble)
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

    @Test
    fun bubbleChoreographyVelocityCutoffThrowProjectionAndManualTuck() {
        val density = 3f
        val tracker = BubbleDragVelocity()
        tracker.reset(100f, 500f, 1_000L)
        tracker.addSample(220f, 510f, 1_020L)
        val (activeVx, _) = tracker.releaseVelocity(1_040L)
        assertTrue(activeVx > 1_000f)

        val (idleVx, idleVy) = tracker.releaseVelocity(1_150L)
        assertEquals(0f, idleVx, 0.001f)
        assertEquals(0f, idleVy, 0.001f)

        val throwRight =
            BubbleChoreography.planThrow(
                currentX = 320f,
                currentY = 1_000f,
                vxPxPerSec = 4_000f,
                vyPxPerSec = -600f,
                bubbleW = 192,
                bubbleH = 192,
                screenW = 1_080,
                screenH = 2_400,
                density = density,
                marginPx = 3,
                topInsetPx = 100,
                bottomInsetPx = 80,
            )
        assertFalse(throwRight.dockLeft)
        assertFalse(throwRight.immediateTuck)

        val manualTuckLeft =
            BubbleChoreography.planThrow(
                currentX = -70f,
                currentY = 1_000f,
                vxPxPerSec = -1_800f,
                vyPxPerSec = 0f,
                bubbleW = 192,
                bubbleH = 192,
                screenW = 1_080,
                screenH = 2_400,
                density = density,
                marginPx = 3,
                topInsetPx = 100,
                bottomInsetPx = 80,
            )
        assertTrue(manualTuckLeft.dockLeft)
        assertTrue(manualTuckLeft.immediateTuck)

        assertEquals(0f, BubbleChoreography.dockPressureFromOvershoot(20f, 3f, dockLeft = true, density = density), 0.001f)
        assertTrue(BubbleChoreography.dockPressureFromOvershoot(-15f, 3f, dockLeft = true, density = density) in 0.4f..0.6f)
    }

    @Test
    fun bubbleIdleDropPoseMeniscusAndWakeMatchChoreography() {
        val density = 3f
        val start = BubbleChoreography.idleWithdrawPose(0f)
        assertEquals(0f, start.outwardDp, 0.001f)
        assertEquals(1f, start.scaleX, 0.001f)
        assertEquals(0f, start.meniscus, 0.001f)

        val peak = BubbleChoreography.idleWithdrawPose(620f)
        assertTrue(peak.outwardDp > BubbleChoreography.IDLE_DEPTH_DP)
        assertEquals(0.87f, peak.scaleX, 0.02f)
        assertEquals(2f - peak.scaleX, peak.scaleY, 0.001f)
        assertTrue(peak.meniscus >= 0.9f)

        val chord =
            BubbleChoreography.meniscusChord(
                pose = peak,
                dockLeft = false,
                frameWidthPx = BubbleChoreography.ORB_FRAME_DP * density,
                sphereRadiusPx = BubbleChoreography.ORB_RADIUS_DP * density,
                edgeMarginPx = BubbleChoreography.EDGE_MARGIN_DP * density,
                density = density,
            )
        assertNotNull(chord)
        assertTrue(chord!!.halfHeight > 10f)

        val hidden = BubbleChoreography.idleWithdrawPose(BubbleChoreography.IDLE_WITHDRAW_MS.toFloat())
        assertEquals(BubbleChoreography.IDLE_DEPTH_DP, hidden.outwardDp, 0.001f)
        assertEquals(1f, hidden.scaleX, 0.001f)
        assertEquals(0f, hidden.meniscus, 0.001f)

        val peek = BubbleChoreography.idleReminderPose(800f)
        assertEquals(BubbleChoreography.IDLE_DEPTH_DP - BubbleChoreography.REMINDER_POKE_DP, peek.outwardDp, 0.05f)
        assertEquals(1f + BubbleChoreography.REMINDER_SWELL, peek.scaleX, 0.005f)
        assertEquals(0f, peek.meniscus, 0.001f)

        val wakeFlash = BubbleChoreography.idleWakePose(hidden, BubbleChoreography.WAKE_FLASH_PEAK_MS)
        assertTrue(wakeFlash.meniscus >= BubbleChoreography.WAKE_FLASH - 0.05f)

        val wakeDone = BubbleChoreography.idleWakePose(hidden, BubbleChoreography.IDLE_WAKE_MS.toFloat())
        assertEquals(BubbleChoreography.IDLE_REST, wakeDone)
        assertNull(
            BubbleChoreography.meniscusChord(
                pose = wakeDone,
                dockLeft = false,
                frameWidthPx = BubbleChoreography.ORB_FRAME_DP * density,
                sphereRadiusPx = BubbleChoreography.ORB_RADIUS_DP * density,
                edgeMarginPx = BubbleChoreography.EDGE_MARGIN_DP * density,
                density = density,
            ),
        )
    }

    @Test
    fun dismissTargetZoneUsesHysteresisEnterAndEscapeRadii() {
        val density = 3f
        val (_, stopCenter) = DismissTargetZone.centers(1_080, 2_400, density, 80)
        val midX = stopCenter.first + 92f * density
        val midY = stopCenter.second

        val entering = DismissTargetZone.hitTestWithHysteresis(midX, midY, DismissTarget.None, 1_080, 2_400, density, 80)
        assertEquals(DismissTarget.None, entering.target)

        val held = DismissTargetZone.hitTestWithHysteresis(midX, midY, DismissTarget.Stop, 1_080, 2_400, density, 80)
        assertEquals(DismissTarget.Stop, held.target)

        val escaped = DismissTargetZone.hitTestWithHysteresis(stopCenter.first + 130f * density, midY, DismissTarget.Stop, 1_080, 2_400, density, 80)
        assertEquals(DismissTarget.None, escaped.target)
    }

    @Test
    fun orbSubtitlePolicyHoldsConcreteActionAndResetsOnUrgentOrExpiry() {
        val policy = OrbSubtitlePolicy(holdDurationMs = 1_200L)
        val tapping =
            DeviceSessionUiState(
                sessionId = "s-1",
                active = true,
                mode = DisplayMode.Virtual,
                phase = OverlayPhase.Acting,
                actionKind = DeviceActionKind.Tapping,
                actionTarget = "В корзину",
            )
        val snap1 = policy.resolve(tapping, "нажимаю «В корзину»", nowMs = 1_000L)
        assertEquals("нажимаю «В корзину»", snap1.text)
        assertEquals(OrbSubtitleTone.Active, snap1.tone)

        val observing = tapping.copy(phase = OverlayPhase.Processing, actionKind = DeviceActionKind.Observing, actionTarget = "")
        val heldSnap = policy.resolve(observing, "читаю · Корзина", nowMs = 1_600L)
        assertEquals("нажимаю «В корзину»", heldSnap.text)

        val expiredSnap = policy.resolve(observing, "читаю · Корзина", nowMs = 2_300L)
        assertEquals("читаю · Корзина", expiredSnap.text)

        val approval = observing.copy(pendingApproval = PendingApproval("w1", "Оплатить", "ru.samokat.app", isVirtual = true))
        val urgentSnap = policy.resolve(approval, "действие: Оплатить", nowMs = 2_400L)
        assertEquals("действие: Оплатить", urgentSnap.text)
        assertEquals(OrbSubtitleTone.Attention, urgentSnap.tone)
    }

    @Test
    fun overlayHostPlannerHidesOverlaysWhileLockedAndRestoresWithoutReplayingLaunchOnUnlock() {
        val planner = OverlayHostPlanner()
        val s1 =
            DeviceSessionUiState(
                sessionId = "s-1",
                displayId = 10,
                active = true,
                mode = DisplayMode.Virtual,
                phase = OverlayPhase.Invocation,
            )
        val uiStart = DeviceControlUiState(sessions = listOf(s1), focusedSessionId = "s-1")
        val launched = planner.plan(uiStart, screenLocked = false)
        assertTrue(launched.triggerVirtualLaunch)

        val uiRun = DeviceControlUiState(sessions = listOf(s1.copy(phase = OverlayPhase.Processing)), focusedSessionId = "s-1")
        val unlockedRun = planner.plan(uiRun, screenLocked = false)
        assertTrue(unlockedRun.mountBubble)
        assertFalse(unlockedRun.triggerVirtualLaunch)

        val lockedRun = planner.plan(uiRun, screenLocked = true)
        assertFalse(lockedRun.mountBubble)
        assertFalse(lockedRun.mountMainEdge)
        assertFalse(lockedRun.mountConfirm)
        assertFalse(lockedRun.triggerVirtualLaunch)

        val unlockedAgain = planner.plan(uiRun, screenLocked = false)
        assertTrue(unlockedAgain.mountBubble)
        assertFalse(unlockedAgain.triggerVirtualLaunch)

        val coldPlanner = OverlayHostPlanner()
        val coldLocked = coldPlanner.plan(uiStart, screenLocked = true)
        assertFalse(coldLocked.triggerVirtualLaunch)
        assertFalse(coldLocked.mountBubble)

        val coldUnlocked = coldPlanner.plan(uiRun, screenLocked = false)
        assertTrue(coldUnlocked.mountBubble)
        assertFalse(coldUnlocked.triggerVirtualLaunch)
    }
}
