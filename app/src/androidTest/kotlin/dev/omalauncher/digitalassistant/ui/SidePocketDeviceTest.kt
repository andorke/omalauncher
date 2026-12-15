package dev.omalauncher.digitalassistant.ui

import android.content.Intent
import android.os.SystemClock
import android.os.Trace
import android.service.voice.VoiceInteractionSession
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.App
import dev.omalauncher.MainActivity
import dev.omalauncher.digitalassistant.physics.ScreenCornerRadii
import dev.omalauncher.digitalassistant.state.ActivationTrigger
import dev.omalauncher.digitalassistant.state.AssistantController
import dev.omalauncher.digitalassistant.state.AssistantPrefsStore
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.vis.VisTouchRegion
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.system.devicecontrol.DeviceControlUiState
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.OverlayPhase
import dev.omalauncher.ui.OmalauncherExpressiveTheme
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Test

class SidePocketDeviceTest {
    @Test fun collapseAndReverseKeepTheTouchableRegionInMotion() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val runtime = (context.applicationContext as App).runtime
        val prefs = File(context.cacheDir, "pocket-test-" + SystemClock.uptimeMillis())
        val controller = AssistantController(AssistantPrefsStore(prefs))
        fun tasks(count: Int) = DeviceControlUiState((1..count).map {
            DeviceSessionUiState("task$it", active = true, mode = DisplayMode.Virtual,
                phase = OverlayPhase.Processing, currentAppLabel = "Task $it")
        })
        val host = object : DeviceControlHost by runtime.deviceControl {
            override val sessionsState = MutableStateFlow(tasks(3))
            override fun focusSession(sessionId: String) = Unit
        }
        val insets = VoiceInteractionSession.Insets()
        val heights = mutableListOf<Int>()
        val widths = mutableListOf<Int>()
        val density = context.resources.displayMetrics.density
        var reverseOnNextCollapse = false
        lateinit var region: VisTouchRegion
        region = VisTouchRegion { _, _ ->
            if (region.applyTo(insets)) {
                val height = (insets.touchableRegion.bounds.height() / density).toInt()
                heights.add(height)
                widths.add((insets.touchableRegion.bounds.width() / density).toInt())
                if (reverseOnNextCollapse && height in 270..380) {
                    reverseOnNextCollapse = false
                    controller.onScreensStarted()
                }
            }
        }
        fun awaitHeight(predicate: (Int) -> Boolean) {
            val end = SystemClock.uptimeMillis() + 5000
            while (true) {
                var ready = false
                instrumentation.runOnMainSync { ready = heights.lastOrNull()?.let(predicate) == true }
                if (ready) return
                check(SystemClock.uptimeMillis() < end) { "Heights ${heights.takeLast(24)}" }
                SystemClock.sleep(16)
            }
        }
        try {
            instrumentation.runOnMainSync {
                controller.onDockChanged(DockEdge.Right, .4f)
                controller.onSystemActivate(ActivationTrigger.LauncherScreens)
                controller.setMode(PresentationMode.Idle)
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        GooseAssistantStage(
                            controller, runtime, region, { ScreenCornerRadii.uniform(0f) },
                            onConnectKeyboard = {}, onHideKeyboard = {}, onUpdateSideExclusion = {},
                            onAskPrompt = {}, onStartListening = {}, onStopAction = {}, onStopListening = {},
                            onFinishListening = {}, onEditListening = {}, onSaveListening = {},
                            onApprove = { _, _ -> }, onChoiceSelected = {}, onSendQueuedNow = {}, onRemoveQueued = {},
                            onResumeQueue = {}, onOpenFullDeck = {}, onOpenSettings = {}, onDismissOverlay = {},
                            deviceControl = host,
                        )
                    }
                }
            }
            awaitHeight { it > 390 }
            val automation = instrumentation.uiAutomation
            automation.waitForIdle(320, 4000)
            fun findScreen(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (node == null || node.contentDescription?.contains("Task 1") == true) return node
                for (i in 0 until node.childCount) findScreen(node.getChild(i))?.let { return it }
                return null
            }
            val screen = checkNotNull(findScreen(automation.rootInActiveWindow))
            val button = generateSequence(screen) { it.parent }.first { it.isClickable }
            assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            awaitHeight { widths.last() > 270 }
            SystemClock.sleep(370)
            Trace.beginSection("petrCollapse")
            try {
                instrumentation.runOnMainSync {
                    heights.clear()
                    widths.clear()
                    controller.onOutsideTouch()
                }
                awaitHeight { it < 270 }
                instrumentation.runOnMainSync {
                    assertTrue("Heights $heights", heights.distinct().size > 2)
                    assertTrue("Widths $widths", widths.any { it in 175..300 })
                    controller.onScreensStarted()
                }
                awaitHeight { it > 390 }
                instrumentation.runOnMainSync {
                    reverseOnNextCollapse = true
                    controller.onOutsideTouch()
                }
                awaitHeight { !reverseOnNextCollapse && it > 390 }
            } finally {
                Trace.endSection()
            }
            instrumentation.runOnMainSync {
                controller.onDockChanged(DockEdge.Left, .65f)
                host.sessionsState.value = tasks(6)
            }
            awaitHeight { it > 520 }
            instrumentation.runOnMainSync { host.sessionsState.value = tasks(1) }
            awaitHeight { it < 300 }
            instrumentation.runOnMainSync { controller.closeScreenCoils() }
            SystemClock.sleep(380)
            instrumentation.runOnMainSync { controller.onOutsideTouch() }
            awaitHeight { it < 270 }
            instrumentation.runOnMainSync { host.sessionsState.value = tasks(0) }
            instrumentation.waitForIdleSync()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            prefs.delete()
        }
    }
}
