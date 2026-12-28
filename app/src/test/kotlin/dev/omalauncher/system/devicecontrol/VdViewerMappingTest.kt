package dev.omalauncher.system.devicecontrol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VdViewerMappingTest {
    @Test
    fun mirrorTapMapsLinearlyToVirtualDisplaySpec() {
        val (dx, dy) =
            VdCoordinateMapper.toDisplay(
                tapX = 540f,
                tapY = 1200f,
                viewW = 1080,
                viewH = 2400,
                displayW = 1280,
                displayH = 2856,
            )
        assertEquals(640, dx)
        assertEquals(1428, dy)
    }

    @Test
    fun linearMappingClampsEdgesAndHandlesInvalidDimensions() {
        assertEquals(0 to 0, VdCoordinateMapper.toDisplay(-20f, -10f, 1080, 2400, 1280, 2856))
        assertEquals(1279 to 2855, VdCoordinateMapper.toDisplay(1080f, 2400f, 1080, 2400, 1280, 2856))
        assertEquals(1279 to 2855, VdCoordinateMapper.toDisplay(5000f, 5000f, 1080, 2400, 1280, 2856))
        assertEquals(0 to 0, VdCoordinateMapper.toDisplay(100f, 100f, 0, 2400, 1280, 2856))
        assertEquals(0 to 0, VdCoordinateMapper.toDisplay(100f, 100f, 1080, 0, 1280, 2856))
        assertEquals(0 to 0, VdCoordinateMapper.toDisplay(100f, 100f, 1080, 2400, 0, 2856))
    }

    @Test
    fun fitRectCentersHorizontalLetterboxForTallDisplayInWideView() {
        val rect = VdCoordinateMapper.fitRect(viewW = 2000, viewH = 1000, displayW = 1000, displayH = 2000)
        assertEquals(750f, rect.left, 0.01f)
        assertEquals(0f, rect.top, 0.01f)
        assertEquals(500f, rect.width, 0.01f)
        assertEquals(1000f, rect.height, 0.01f)
    }

    @Test
    fun fitRectCentersVerticalLetterboxForWideDisplayInTallView() {
        val rect = VdCoordinateMapper.fitRect(viewW = 1000, viewH = 2000, displayW = 2000, displayH = 1000)
        assertEquals(0f, rect.left, 0.01f)
        assertEquals(750f, rect.top, 0.01f)
        assertEquals(1000f, rect.width, 0.01f)
        assertEquals(500f, rect.height, 0.01f)
    }

    @Test
    fun fittedTapMapsCenterAndRejectsLetterboxUnlessClamped() {
        val center =
            VdCoordinateMapper.toDisplayFitted(
                tapX = 1000f,
                tapY = 500f,
                viewW = 2000,
                viewH = 1000,
                displayW = 1000,
                displayH = 2000,
            )
        assertEquals(500 to 1000, center)

        val leftBar =
            VdCoordinateMapper.toDisplayFitted(
                tapX = 200f,
                tapY = 500f,
                viewW = 2000,
                viewH = 1000,
                displayW = 1000,
                displayH = 2000,
                clampOutside = false,
            )
        assertNull(leftBar)

        val leftBarClamped =
            VdCoordinateMapper.toDisplayFitted(
                tapX = 200f,
                tapY = 500f,
                viewW = 2000,
                viewH = 1000,
                displayW = 1000,
                displayH = 2000,
                clampOutside = true,
            )
        assertEquals(0 to 1000, leftBarClamped)

        val rightBarClamped =
            VdCoordinateMapper.toDisplayFitted(
                tapX = 1900f,
                tapY = 500f,
                viewW = 2000,
                viewH = 1000,
                displayW = 1000,
                displayH = 2000,
                clampOutside = true,
            )
        assertEquals(999 to 1000, rightBarClamped)

        val topBar =
            VdCoordinateMapper.toDisplayFitted(
                tapX = 500f,
                tapY = 100f,
                viewW = 1000,
                viewH = 2000,
                displayW = 2000,
                displayH = 1000,
                clampOutside = false,
            )
        assertNull(topBar)

        val bottomBarClamped =
            VdCoordinateMapper.toDisplayFitted(
                tapX = 500f,
                tapY = 1900f,
                viewW = 1000,
                viewH = 2000,
                displayW = 2000,
                displayH = 1000,
                clampOutside = true,
            )
        assertEquals(1000 to 999, bottomBarClamped)
    }

    @Test
    fun fittedViewRoundTripMatchesDisplayCoordinatesWithZeroDrift() {
        val cases =
            listOf(
                listOf(1080, 2400, 1280, 2856),
                listOf(2400, 1080, 1280, 2856),
                listOf(1080, 1920, 1440, 3120),
            )
        for (c in cases) {
            val viewW = c[0]
            val viewH = c[1]
            val displayW = c[2]
            val displayH = c[3]
            val rect = VdCoordinateMapper.fitRect(viewW, viewH, displayW, displayH)
            val points =
                listOf(
                    0 to 0,
                    displayW / 4 to displayH / 3,
                    displayW / 2 to displayH / 2,
                    (displayW * 3) / 4 to (displayH * 4) / 5,
                    displayW - 1 to displayH - 1,
                )
            for ((dx, dy) in points) {
                val mappedView = VdCoordinateMapper.toViewFitted(dx.toFloat(), dy.toFloat(), viewW, viewH, displayW, displayH)
                assertNotNull(mappedView)
                val (vx, vy) = mappedView!!
                assertTrue(rect.contains(vx, vy))
                val roundTrip = VdCoordinateMapper.toDisplayFitted(vx, vy, viewW, viewH, displayW, displayH)
                assertNotNull(roundTrip)
                val (rx, ry) = roundTrip!!
                assertTrue("x drift for ($dx,$dy) -> ($rx,$ry)", abs(dx - rx) <= 1)
                assertTrue("y drift for ($dx,$dy) -> ($rx,$ry)", abs(dy - ry) <= 1)
            }
        }
    }

    @Test
    fun notificationPlannerDistinguishesProgressPausedAndAlertStates() {
        assertFalse(VdNotificationPlanner.plan(DeviceSessionUiState()).active)
        assertFalse(
            VdNotificationPlanner.plan(
                DeviceSessionUiState(active = true, mode = DisplayMode.Main, phase = OverlayPhase.Processing),
            ).active,
        )
        assertFalse(
            VdNotificationPlanner.plan(
                DeviceSessionUiState(active = true, mode = DisplayMode.Virtual, phase = OverlayPhase.Exit),
            ).active,
        )

        val idlePlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(active = true, mode = DisplayMode.Virtual, phase = OverlayPhase.Invocation, step = 0),
            )
        assertTrue(idlePlan.active)
        assertEquals(VdNotificationKind.Idle, idlePlan.kind)
        assertNull(idlePlan.alertWaitId)

        val stepPlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(active = true, mode = DisplayMode.Virtual, phase = OverlayPhase.Processing, step = 4),
            )
        assertTrue(stepPlan.active)
        assertEquals(VdNotificationKind.Step, stepPlan.kind)
        assertEquals(4, stepPlan.step)
        assertNull(stepPlan.alertWaitId)

        val pausedPlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(active = true, mode = DisplayMode.Virtual, phase = OverlayPhase.Manual, paused = true, step = 3),
            )
        assertTrue(pausedPlan.active)
        assertEquals(VdNotificationKind.Paused, pausedPlan.kind)
        assertNull(pausedPlan.alertWaitId)

        val approval = PendingApproval(waitId = "w-1-1", label = "Pay $12", appPackage = "com.shop", isVirtual = true)
        val approvalPlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.AwaitingUser,
                    step = 5,
                    pendingApproval = approval,
                ),
            )
        assertTrue(approvalPlan.active)
        assertEquals(VdNotificationKind.Approval, approvalPlan.kind)
        assertEquals("w-1-1", approvalPlan.alertWaitId)

        val question = PendingQuestion(waitId = "w-1-2", question = "Which milk?")
        val questionPlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.AwaitingUser,
                    step = 6,
                    pendingQuestion = question,
                ),
            )
        assertTrue(questionPlan.active)
        assertEquals(VdNotificationKind.Question, questionPlan.kind)
        assertEquals("w-1-2", questionPlan.alertWaitId)

        val waitingChatPlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.AwaitingUser,
                    step = 3,
                    heldForChat = true,
                    heldQuestion = "Какое молоко?",
                    currentPackage = "ru.samokat.app",
                    currentAppLabel = "Самокат",
                ),
            )
        assertTrue(waitingChatPlan.active)
        assertEquals(VdNotificationKind.WaitingInChat, waitingChatPlan.kind)
        assertEquals("Какое молоко?", waitingChatPlan.heldQuestion)
        assertEquals("ru.samokat.app", waitingChatPlan.currentPackage)
        assertEquals("Самокат", waitingChatPlan.currentAppLabel)
        assertNull(waitingChatPlan.alertWaitId)
    }

    @Test
    fun notificationSyncPostsBeforeServiceStartWithoutDuplicateProgressAndCancelsAlertOnlyOnce() {
        val sync = VdNotificationSync()
        val step1 =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(active = true, mode = DisplayMode.Virtual, phase = OverlayPhase.Processing, step = 1),
            )
        assertEquals(
            VdNotificationOps(notifyProgress = true, notifyAlert = false, cancelAlert = false),
            sync.onPlan(step1),
        )
        assertEquals(
            VdNotificationOps(notifyProgress = false, notifyAlert = false, cancelAlert = false),
            sync.onPlan(step1),
        )

        val step2 =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(active = true, mode = DisplayMode.Virtual, phase = OverlayPhase.Processing, step = 2),
            )
        assertEquals(
            VdNotificationOps(notifyProgress = true, notifyAlert = false, cancelAlert = false),
            sync.onPlan(step2),
        )

        val approval = PendingApproval(waitId = "w-1", label = "Pay", appPackage = "com.shop", isVirtual = true)
        val approvalPlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.AwaitingUser,
                    step = 2,
                    pendingApproval = approval,
                ),
            )
        assertEquals(
            VdNotificationOps(notifyProgress = true, notifyAlert = true, cancelAlert = false),
            sync.onPlan(approvalPlan),
        )
        assertEquals(
            VdNotificationOps(notifyProgress = false, notifyAlert = false, cancelAlert = false),
            sync.onPlan(approvalPlan),
        )

        val step3 =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(active = true, mode = DisplayMode.Virtual, phase = OverlayPhase.Processing, step = 3),
            )
        assertEquals(
            VdNotificationOps(notifyProgress = true, notifyAlert = false, cancelAlert = true),
            sync.onPlan(step3),
        )

        val step4 =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(active = true, mode = DisplayMode.Virtual, phase = OverlayPhase.Processing, step = 4),
            )
        assertEquals(
            VdNotificationOps(notifyProgress = true, notifyAlert = false, cancelAlert = false),
            sync.onPlan(step4),
        )

        val freshSync = VdNotificationSync()
        assertEquals(
            VdNotificationOps(notifyProgress = true, notifyAlert = true, cancelAlert = false),
            freshSync.onPlan(approvalPlan),
        )
        freshSync.reset()
        assertTrue(freshSync.onPlan(step1).notifyProgress)
        assertFalse(freshSync.onPlan(step1).notifyProgress)
    }

    @Test
    fun pendingStopGuardPreventsStoppingWhileStartForegroundPending() {
        val guard = VdPendingStopGuard()
        assertTrue(guard.requestStart())
        guard.recordForegroundStarted()
        assertEquals(1, guard.pending)

        assertFalse(guard.requestStop())
        assertFalse(guard.wanted)
        assertFalse(guard.canStopNow())

        assertTrue(guard.onStartCommandConsumed())
        assertEquals(0, guard.pending)
        assertTrue(guard.canStopNow())

        assertTrue(guard.requestStop())
    }

    @Test
    fun progressModelBuildsSegmentedGeminiAndStateTracksWithinSystemLimit() {
        val idlePlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.Invocation,
                    step = 0,
                    maxSteps = 20,
                    goal = "Открыть Лавку",
                    palette = OverlayPalette.Aurora,
                ),
            )
        assertEquals("Открыть Лавку", idlePlan.goal)
        assertEquals(20, idlePlan.maxSteps)
        val idleModel = VdProgressModel.build(idlePlan, floatArrayOf(0.52f, 0.81f, 0.82f))
        assertTrue(idleModel.indeterminate)
        assertEquals(VdProgressModel.SEGMENT_COUNT, idleModel.segments.size)
        assertTrue(idleModel.segments.size <= 10)
        assertEquals("✦", idleModel.shortCriticalText)

        val stepPlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.Processing,
                    step = 5,
                    maxSteps = 20,
                    goal = "Купить молоко",
                    thought = "Яндекс Лавка",
                    palette = OverlayPalette.Aurora,
                ),
            )
        val stepModel = VdProgressModel.build(stepPlan, floatArrayOf(0.52f, 0.81f, 0.82f))
        assertFalse(stepModel.indeterminate)
        assertEquals(20, stepModel.progress)
        assertEquals(80, stepModel.maxProgress)
        assertEquals("✦", stepModel.shortCriticalText)
        assertEquals(3, stepModel.milestonePositions.size)
        assertTrue(stepModel.milestonePositions.all { it in 1 until stepModel.maxProgress })

        val multiStepModel = VdProgressModel.build(stepPlan.copy(activeCount = 2), floatArrayOf(0.52f, 0.81f, 0.82f))
        assertEquals("2×", multiStepModel.shortCriticalText)

        val approvalPlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.AwaitingUser,
                    step = 7,
                    maxSteps = 20,
                    pendingApproval = PendingApproval("w-1", "Оплатить", "ru.samokat", true),
                ),
            )
        val approvalModel = VdProgressModel.build(approvalPlan, floatArrayOf(0.52f, 0.81f, 0.82f))
        assertFalse(approvalModel.indeterminate)
        assertTrue(approvalModel.shortCriticalText.length <= 7)
        assertTrue(approvalModel.accentArgb != stepModel.accentArgb)

        val pausedPlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.Manual,
                    step = 3,
                    maxSteps = 20,
                    paused = true,
                ),
            )
        val pausedModel = VdProgressModel.build(pausedPlan, floatArrayOf(0.52f, 0.81f, 0.82f))
        assertTrue(pausedModel.shortCriticalText.length <= 7)
        assertEquals("⏸", pausedModel.shortCriticalText)
        assertTrue(pausedModel.accentArgb != stepModel.accentArgb)

        val waitingPlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.AwaitingUser,
                    step = 0,
                    maxSteps = 20,
                    heldForChat = true,
                    heldQuestion = "Какой вкус?",
                ),
            )
        val waitingModel = VdProgressModel.build(waitingPlan, floatArrayOf(0.52f, 0.81f, 0.82f))
        assertFalse(waitingModel.indeterminate)
        assertTrue(waitingModel.progress >= 12)
        assertEquals("?", waitingModel.shortCriticalText)
        assertEquals(approvalModel.accentArgb, waitingModel.accentArgb)

        val themePlan =
            VdNotificationPlanner.plan(
                DeviceSessionUiState(
                    active = true,
                    mode = DisplayMode.Virtual,
                    phase = OverlayPhase.Processing,
                    step = 1,
                    maxSteps = 20,
                    palette = OverlayPalette.Theme,
                ),
            )
        val themeModel = VdProgressModel.build(themePlan, floatArrayOf(0.9f, 0.3f, 0.2f))
        assertTrue(themeModel.progress >= 4)
        assertTrue(themeModel.accentArgb != stepModel.accentArgb)
    }

    @Test
    fun notificationTracksUrgentSessionEvenWhenAssistantIsClosed() {
        val s1 =
            DeviceSessionUiState(
                sessionId = "s-1",
                displayId = 10,
                active = true,
                mode = DisplayMode.Virtual,
                phase = OverlayPhase.Processing,
                currentAppLabel = "Самокат",
                screenContext = "Корзина",
            )
        val s2 =
            DeviceSessionUiState(
                sessionId = "s-2",
                displayId = 11,
                active = true,
                mode = DisplayMode.Virtual,
                phase = OverlayPhase.AwaitingUser,
                currentAppLabel = "Ozon",
                pendingApproval = PendingApproval("w-pay", "Оплатить", "ru.ozon.app", true),
            )
        val multiUi = DeviceControlUiState(sessions = listOf(s1, s2), focusedSessionId = "s-1")

        val voice = multiUi.copy(sessions = listOf(s1.copy(taskId = "work")))
        assertTrue(VdNotificationPlanner.plan(voice).quietProgress)
        assertFalse(VdNotificationPlanner.plan(voice, screenLocked = true).quietProgress)
        assertFalse(VdNotificationPlanner.plan(voice.copy(sessions = listOf(s1))).quietProgress)
        val question = VdNotificationPlanner.plan(multiUi.copy(sessions = listOf(s1, s2.copy(taskId = "question"))))
        assertTrue(question.quietProgress)
        assertTrue(VdNotificationSync().onPlan(question).notifyAlert)
        val quiet = VdNotificationPlanner.plan(multiUi, sideGooseVisible = true)
        val promoted = VdNotificationPlanner.plan(multiUi)
        assertTrue(quiet.quietProgress)
        assertFalse(promoted.quietProgress)
        assertFalse(VdNotificationPlanner.plan(multiUi, screenLocked = true, sideGooseVisible = true).quietProgress)
        val sync = VdNotificationSync()
        assertTrue(sync.onPlan(quiet).notifyAlert)
        val afterDismiss = sync.onPlan(promoted)
        assertTrue(afterDismiss.notifyProgress)
        assertFalse(afterDismiss.notifyAlert)
        assertFalse(sync.onPlan(promoted).notifyProgress)
        assertTrue(sync.onPlan(quiet).notifyProgress)
        assertTrue(promoted.active)
        assertEquals("s-2", multiUi.actionTarget("s-2")?.sessionId)
        assertEquals(null, multiUi.actionTarget(null))
        assertEquals(null, multiUi.actionTarget(""))
        assertEquals(null, multiUi.copy(sessions = listOf(s1)).actionTarget("s-2"))
        assertEquals(null, multiUi.copy(sessions = listOf(s1.copy(phase = OverlayPhase.Exit))).actionTarget("s-1"))

        val lockedUrgent = VdNotificationPlanner.plan(multiUi, screenLocked = true)
        assertTrue(lockedUrgent.active)
        assertEquals(VdNotificationKind.Approval, lockedUrgent.kind)
        assertEquals("s-2", lockedUrgent.sessionId)
        assertEquals(2, lockedUrgent.activeCount)
        assertEquals(listOf("Самокат"), lockedUrgent.otherApps)

        val refocused = multiUi.copy(focusedSessionId = "s-2")
        assertEquals("s-1", refocused.actionTarget("s-1")?.sessionId)

        val fallbackPlan =
            VdNotificationPlanner.plan(
                DeviceControlUiState(sessions = listOf(s1), focusedSessionId = "s-1"),
                screenLocked = false,
            )
        assertTrue(fallbackPlan.active)
        assertEquals("Корзина", fallbackPlan.screenContext)

        val lockedNonUrgent =
            VdNotificationPlanner.plan(
                DeviceControlUiState(
                    sessions =
                        listOf(
                            s1.copy(
                                step = 3,
                                actionKind = DeviceActionKind.Tapping,
                                actionTarget = "В корзину",
                            ),
                        ),
                    focusedSessionId = "s-1",
                ),
                screenLocked = true,
            )
        assertTrue(lockedNonUrgent.active)
        assertTrue(lockedNonUrgent.screenLocked)
        assertEquals(VdNotificationKind.Step, lockedNonUrgent.kind)
        assertEquals("Самокат", lockedNonUrgent.currentAppLabel)
        assertEquals("Корзина", lockedNonUrgent.screenContext)
        assertEquals(DeviceActionKind.Tapping, lockedNonUrgent.actionKind)
        assertEquals("В корзину", lockedNonUrgent.actionTarget)
    }

    @Test
    fun lockedPowerPolicyAndGuardTrackProgressThermalAndBatteryCaps() {
        val activeVd =
            DeviceSessionUiState(
                sessionId = "s-1",
                displayId = 12,
                active = true,
                mode = DisplayMode.Virtual,
                phase = OverlayPhase.Acting,
                step = 2,
                currentPackage = "ru.samokat.app",
                actionKind = DeviceActionKind.Tapping,
                actionTarget = "Молоко",
            )
        val pausedVd = activeVd.copy(sessionId = "s-2", paused = true, phase = OverlayPhase.Manual)
        val approvalVd = activeVd.copy(sessionId = "s-3", pendingApproval = PendingApproval("w1", "Оплатить", "ru.samokat.app", true))
        val mainOnly = activeVd.copy(sessionId = "s-4", mode = DisplayMode.Main)

        assertTrue(LockedSessionPowerPolicy.shouldHoldCpuWakeLock(DeviceControlUiState(sessions = listOf(activeVd)), screenLocked = true))
        assertFalse(LockedSessionPowerPolicy.shouldHoldCpuWakeLock(DeviceControlUiState(sessions = listOf(activeVd)), screenLocked = false))
        assertFalse(LockedSessionPowerPolicy.shouldHoldCpuWakeLock(DeviceControlUiState(sessions = listOf(pausedVd)), screenLocked = true))
        assertFalse(LockedSessionPowerPolicy.shouldHoldCpuWakeLock(DeviceControlUiState(sessions = listOf(approvalVd)), screenLocked = true))
        assertFalse(LockedSessionPowerPolicy.shouldHoldCpuWakeLock(DeviceControlUiState(sessions = listOf(mainOnly)), screenLocked = true))

        assertEquals(
            listOf("ru.samokat.app"),
            LockedSessionPowerPolicy.activeTargetPackages(DeviceControlUiState(sessions = listOf(activeVd, pausedVd, approvalVd))),
        )

        val fp1 = LockedSessionPowerPolicy.progressFingerprint(DeviceControlUiState(sessions = listOf(activeVd)))
        val fp2 = LockedSessionPowerPolicy.progressFingerprint(DeviceControlUiState(sessions = listOf(activeVd.copy(step = 3))))
        assertTrue(fp1.isNotEmpty() && fp1 != fp2)

        var nowMs = 1_000L
        val tracker = LockedPowerGuardTracker(hardCapMs = 60_000L, minBatteryPct = 5, clockMs = { nowMs })
        assertEquals(LockedPowerGuardDecision.Allow, tracker.evaluate(true, fp1, thermalStatus = 0, batteryPct = 40, charging = false))

        nowMs += 50_000L
        assertEquals(LockedPowerGuardDecision.Allow, tracker.evaluate(true, fp1, thermalStatus = 0, batteryPct = 40, charging = false))

        nowMs += 5_000L
        assertEquals(LockedPowerGuardDecision.Allow, tracker.evaluate(true, fp2, thermalStatus = 0, batteryPct = 40, charging = false))

        nowMs += 60_000L
        assertEquals(LockedPowerGuardDecision.HardCapExceeded, tracker.evaluate(true, fp2, thermalStatus = 0, batteryPct = 40, charging = false))

        assertEquals(LockedPowerGuardDecision.ThermalSevere, tracker.evaluate(true, fp2, thermalStatus = 4, batteryPct = 40, charging = true))
        assertEquals(LockedPowerGuardDecision.BatteryCritical, tracker.evaluate(true, fp2, thermalStatus = 0, batteryPct = 5, charging = false))
        assertEquals(LockedPowerGuardDecision.Allow, tracker.evaluate(true, "fp3", thermalStatus = 0, batteryPct = 5, charging = true))

        assertEquals(LockedPowerGuardDecision.Allow, tracker.evaluate(false, "", thermalStatus = 0, batteryPct = 50, charging = false))
        nowMs += 100_000L
        assertEquals(LockedPowerGuardDecision.Allow, tracker.evaluate(true, fp2, thermalStatus = 0, batteryPct = 50, charging = false))
    }
}
