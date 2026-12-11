package dev.omalauncher.digitalassistant.vis

import android.view.WindowManager
import dev.omalauncher.digitalassistant.physics.PerimeterWall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DigitalAssistantVisTest {
    @Test
    fun sessionWindowFlagsSwitchCleanlyBetweenPassThroughAndInput() {
        assertEquals(0, VisTouchPolicy.sessionWindowFlags(hasRegion = false, focusable = false))
        assertEquals(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            VisTouchPolicy.sessionWindowFlags(hasRegion = true, focusable = false),
        )
        assertEquals(
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            VisTouchPolicy.sessionWindowFlags(hasRegion = true, focusable = true),
        )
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
    fun keyboardPolicyReportsHiddenOnlyWhenCurrentAndTargetAreZero() {
        assertTrue(VisKeyboardPolicy.imeHidden(0, 0))
        assertFalse(VisKeyboardPolicy.imeHidden(420, 0))
        assertFalse(VisKeyboardPolicy.imeHidden(0, 420))
    }

    @Test
    fun closeSystemDialogsRespectsGuardsAndAlwaysOnPolicy() {
        assertEquals(
            CloseDialogsAction.Ignore,
            VisSessionLifecyclePolicy.decideCloseDialogs(
                windowShown = false,
                closing = false,
                nowUptimeMs = 1000L,
                shownAtUptimeMs = 100L,
                alwaysOn = true,
            ),
        )
        assertEquals(
            CloseDialogsAction.Ignore,
            VisSessionLifecyclePolicy.decideCloseDialogs(
                windowShown = true,
                closing = false,
                nowUptimeMs = 1200L,
                shownAtUptimeMs = 1000L,
                alwaysOn = true,
            ),
        )
        assertEquals(
            CloseDialogsAction.CollapseInputOnly,
            VisSessionLifecyclePolicy.decideCloseDialogs(
                windowShown = true,
                closing = false,
                nowUptimeMs = 2000L,
                shownAtUptimeMs = 1000L,
                alwaysOn = true,
            ),
        )
        assertEquals(
            CloseDialogsAction.HideSession,
            VisSessionLifecyclePolicy.decideCloseDialogs(
                windowShown = true,
                closing = false,
                nowUptimeMs = 2000L,
                shownAtUptimeMs = 1000L,
                alwaysOn = false,
            ),
        )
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
}
