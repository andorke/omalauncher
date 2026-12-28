package dev.omalauncher.digitalassistant.vis

import android.content.pm.PackageManager
import android.view.WindowManager
import dev.omalauncher.digitalassistant.physics.PerimeterWall
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.DockEdge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DigitalAssistantVisTest {
    @Test fun onlyAnotherConfirmedHomeAllowsExpansion() {
        assertTrue(confirmedOtherHome("oma", false, "other", true))
        assertFalse(confirmedOtherHome("oma", true, "other", true))
        assertFalse(confirmedOtherHome("oma", false, "oma", true))
        assertFalse(confirmedOtherHome("oma", false, "android", false))
        assertFalse(confirmedOtherHome("oma", false, null, false))
    }

    @Test fun onlyTheSameActivationAndEdgeCanAcceptOneLaunch() {
        val state = AssistantOverlayState(visible = true, dock = DockEdge.Left, voiceSequence = 1)
        val launch = DeckLaunch()
        val id = requireNotNull(launch.begin(state))
        assertNull(launch.begin(state))
        assertFalse(launch.consume(null, state))
        assertFalse(launch.consume("stale", state))
        assertTrue(launch.consume(id, state.copy(inputText = "draft")))
        assertFalse(launch.consume(id, state))
        val moved = launch.begin(state)
        assertFalse(launch.consume(moved, state.copy(dock = DockEdge.Right)))
        val restarted = launch.begin(state)
        assertFalse(launch.consume(restarted, state.copy(voiceSequence = 2)))
        val expired = launch.begin(state)
        launch.cancel()
        val fresh = launch.begin(state)
        assertFalse(launch.consume(expired, state))
        assertTrue(launch.consume(fresh, state))
    }

    @Test fun automaticAndRepeatedPresentationsDoNotStartTheRuntime() {
        val policy = VisSessionLifecyclePolicy
        assertTrue(policy.startsRuntime(false, false, true, false))
        assertTrue(policy.startsRuntime(false, false, false, false))
        assertFalse(policy.startsRuntime(true, false, true, false))
        assertFalse(policy.startsRuntime(false, true, true, false))
        assertFalse(policy.startsRuntime(false, false, false, true))
    }

    @org.junit.Test
    fun aLockedScreenNeverAdmitsACommandEvenWhenDetectionContinues() {
        val options = dev.omalauncher.voice.VoiceOptions(area = dev.omalauncher.voice.WakeArea.Locked)
        assertTrue(options.area.listens(home = false, unlocked = false))
        val attempt = dev.omalauncher.voice.VoiceAttempt(options, dev.omalauncher.voice.VoiceSource.Assistant)
        assertFalse(attempt.accept(options, unlocked = false, matched = true))
        assertFalse(attempt.accept(options, unlocked = true, matched = true))
    }
    @Test
    fun anUpdateOnlyRefreshesOurSelectedUnboundService() {
        val default = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        val enabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        assertEquals(enabled, assistantRefreshState(selected = true, ready = false, state = default))
        assertEquals(default, assistantRefreshState(selected = true, ready = false, state = enabled))
        for (state in listOf(default, enabled)) {
            assertNull(assistantRefreshState(selected = true, ready = true, state = state))
            assertNull(assistantRefreshState(selected = false, ready = false, state = state))
        }
    }

    @Test
    fun assistantRefreshNeverEnablesADisabledService() {
        for (state in listOf(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED,
        )) {
            assertNull(assistantRefreshState(selected = true, ready = false, state = state))
        }
    }

    @Test
    fun outsideSwipesPassThroughInBothDocksEvenDuringTextInput() {
        val nonModal = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        assertEquals(0, VisTouchPolicy.sessionWindowFlags(hasRegion = false, focusable = false))
        assertEquals(
            nonModal or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            VisTouchPolicy.sessionWindowFlags(hasRegion = true, focusable = false),
        )
        assertEquals(
            nonModal or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            VisTouchPolicy.sessionWindowFlags(hasRegion = true, focusable = true),
        )
        assertEquals(nonModal, nonModal and VisTouchPolicy.SESSION_WINDOW_FLAGS)
    }

    @Test
    fun backGestureEdgesAreIncludedOnlyWhenFocused() {
        assertTrue(VisTouchPolicy.computeBackGestureEdges(1080, 2400, 72, 72, focused = false).isEmpty())
        val edges = VisTouchPolicy.computeBackGestureEdges(1080, 2400, 72, 64, focused = true)
        assertEquals(2, edges.size)
        assertEquals(IntRectBounds(0, 0, 72, 2400), edges[0])
        assertEquals(IntRectBounds(1016, 0, 1080, 2400), edges[1])
    }

    @Test
    fun sideGestureExclusionRespectsAndroidHeightCap() {
        assertNull(VisTouchPolicy.computeSideExclusionRect(PerimeterWall.Bottom, 700f, 1080, 2400, 3f))
        val rect = VisTouchPolicy.computeSideExclusionRect(PerimeterWall.Right, 900f, 1080, 2400, 3f)
        assertNotNull(rect)
        val heightDp = (rect!!.bottom - rect.top) / 3f
        assertTrue(heightDp <= VisTouchPolicy.MAX_SIDE_EXCLUSION_HEIGHT_DP + 1f)
        assertEquals(1080, rect.right)
    }

    @Test
    fun liveDeckMeasuresOncePerKeyboardDestinationAndReleasesRoomAtRest() {
        for (inset in listOf(0, 60, 170, 415, 420)) {
            assertEquals(420, VisKeyboardPolicy.layoutInset(inset, 0, 420))
            if (inset > 0) assertEquals(420, VisKeyboardPolicy.layoutInset(inset, 420, 0))
        }
        assertEquals(0, VisKeyboardPolicy.layoutInset(0, 420, 0))
        assertEquals(280, VisKeyboardPolicy.layoutInset(280, 420, 280))
        assertEquals(420, VisKeyboardPolicy.layoutInset(350, 280, 420))
        assertEquals(300, VisKeyboardPolicy.layoutInset(300, 0, 0))
    }

    @Test
    fun keyboardPolicyReportsHiddenOnlyWhenCurrentAndTargetAreZero() {
        assertTrue(VisKeyboardPolicy.imeHidden(0, 0))
        assertFalse(VisKeyboardPolicy.imeHidden(420, 0))
        assertFalse(VisKeyboardPolicy.imeHidden(0, 420))
    }

    @Test
    fun backgroundActivityClosingKeepsTheOtherVirtualScreensVisible() {
        assertFalse(VisSessionLifecyclePolicy.shouldHandleInvisible(focused = false, hasActiveScreens = true))
        assertTrue(VisSessionLifecyclePolicy.shouldHandleInvisible(focused = true, hasActiveScreens = true))
        assertTrue(VisSessionLifecyclePolicy.shouldHandleInvisible(focused = false, hasActiveScreens = false))
    }

    @Test
    fun closeSystemDialogsSkipsOnlyHiddenClosingOrSelfTriggeredEvents() {
        val policy = VisSessionLifecyclePolicy
        assertFalse(policy.shouldHandleCloseDialogs(false, false, 2000L, 1000L))
        assertFalse(policy.shouldHandleCloseDialogs(true, true, 2000L, 1000L))
        assertFalse(policy.shouldHandleCloseDialogs(true, false, 1349L, 1000L))
        assertTrue(policy.shouldHandleCloseDialogs(true, false, 1350L, 1000L))
    }

    @Test
    fun screenContextWatchdogClearsUnshownActivationAndFormatsPrompt() {
        var now = 1000L
        val capture = ScreenContextCapture { now }
        capture.beginActivation(launchId = 1L)
        capture.onAssistData("ru.yandex.maps", "Cafe de Flore", "https://yandex.ru/maps", "Столик у окна")
        assertTrue(capture.current?.hasData() == true)
        assertTrue(capture.current?.formatPromptNote()?.contains("Cafe de Flore") == true)

        assertTrue(capture.checkWatchdog(launchId = 1L))
        assertNull(capture.current)

        now = 2000L
        capture.beginActivation(launchId = 2L)
        capture.onAssistData("org.telegram.messenger", "Chat", null, "Привет")
        capture.onSurfaceShown(launchId = 2L)
        assertFalse(capture.checkWatchdog(launchId = 2L))
        assertNotNull(capture.current)
    }

    @Test
    fun manifestExportsVoiceInteractionSessionServiceWithSystemPermission() {
        val manifestFile = listOf(
            java.io.File("src/main/AndroidManifest.xml"),
            java.io.File("app/src/main/AndroidManifest.xml"),
        ).first { it.exists() }
        val xml = manifestFile.readText()
        val sessionBlock = xml.substringAfter(".digitalassistant.vis.OmalauncherVoiceInteractionSessionService")
            .substringBefore("</service>")
        assertTrue(sessionBlock.contains("""android:exported="true""""))
        assertTrue(sessionBlock.contains("""android:permission="android.permission.BIND_VOICE_INTERACTION""""))
        assertTrue(sessionBlock.contains("android.service.voice.VoiceInteractionSessionService"))
    }
}
