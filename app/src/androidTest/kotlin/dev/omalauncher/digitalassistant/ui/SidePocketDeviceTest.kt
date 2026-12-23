package dev.omalauncher.digitalassistant.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.os.Trace
import android.service.voice.VoiceInteractionSession
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.collectAsState
import dev.omalauncher.digitalassistant.bridge.AssistantAgentBridge
import dev.omalauncher.digitalassistant.vis.ScreenContextCapture
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.App
import dev.omalauncher.MainActivity
import dev.omalauncher.R
import dev.omalauncher.digitalassistant.physics.ScreenCornerRadii
import dev.omalauncher.digitalassistant.state.ActivationTrigger
import dev.omalauncher.digitalassistant.state.AssistantController
import dev.omalauncher.digitalassistant.state.AssistantPrefsStore
import dev.omalauncher.digitalassistant.state.DeckStage
import dev.omalauncher.digitalassistant.state.DeviceControlBanner
import dev.omalauncher.digitalassistant.vis.hasOtherHome
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.vis.VisTouchRegion
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.system.devicecontrol.DeviceControlUiState
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.OverlayPhase
import dev.omalauncher.ui.OmalauncherExpressiveTheme
import dev.omalauncher.ui.home.LauncherState
import dev.omalauncher.ui.home.MessageReadKey
import dev.omalauncher.ui.home.PromptBar
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.Engines
import dev.omalauncher.voice.OutputEngine
import dev.omalauncher.voice.Speaker
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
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
                phase = OverlayPhase.Processing, currentAppLabel = "Task $it", heldForChat = it == 1)
        })
        var opened: String? = null
        val host = object : DeviceControlHost by runtime.deviceControl {
            override fun openViewer(sessionId: String?) { opened = sessionId }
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
                            onOpenDeck = { controller.expandDeck(true) },
                            onAskPrompt = { _, _ -> }, onStartListening = {}, onStopAction = {}, onStopListening = {},
                            onFinishListening = {}, onEditListening = {}, onSaveListening = {},
                            onApprove = { _, _ -> }, onChoiceSelected = {}, onSendQueuedNow = {}, onRemoveQueued = {},
                            onResumeQueue = {}, onOpenSettings = {}, onDismissOverlay = {},
                            deviceControl = host,
                        )
                    }
                }
            }
            awaitHeight { it > 390 }
            val automation = instrumentation.uiAutomation
            automation.waitForIdle(320, 4000)
            val screen = awaitNode("Task 1") { it.contentDescription?.contains("Task 1") == true }
            val button = generateSequence(screen) { it.parent }.first { it.isClickable }
            assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            awaitHeight { widths.last() > 270 }
            automation.waitForIdle(320, 4000)
            val waiting = context.getString(R.string.device_control_waiting_frame)
            val preview = awaitNode("held screen preview") { it.text?.toString() == waiting }
            val frame = generateSequence(preview) { it.parent }.first { it.isClickable }
            assertTrue(frame.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.runOnMainSync {
                assertTrue("Opened $opened", opened == "task1")
                assertTrue(controller.state.value.screenCoilsOpen)
                assertTrue(host.sessionsState.value.actionTarget("task1")?.heldForChat == true)
            }
            automation.waitForIdle(400, 4000)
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

    private fun withAssistantStage(
        tab: AgentTab? = null,
        region: VisTouchRegion = VisTouchRegion { _, _ -> },
        submit: (String, () -> Unit) -> Unit = { _, _ -> },
        stage: AssistantStageState = AssistantStageState(),
        check: (AssistantController, Speaker) -> Unit,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val runtime = (context.applicationContext as App).runtime
        val prefs = File(context.cacheDir, "pocket-test-" + SystemClock.uptimeMillis())
        val controller = AssistantController(AssistantPrefsStore(prefs))
        val bridge = AssistantAgentBridge(context, runtime, controller, ScreenContextCapture()) { false }
        try {
            instrumentation.runOnMainSync {
                controller.onDockChanged(DockEdge.Bottom)
                controller.onSystemActivate(ActivationTrigger.VoiceWake)
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        if (controller.state.collectAsState().value.deck != DeckStage.Compact) {
                            AssistantDeckScreen(runtime, controller, stage, bridge, editorReady = true)
                        } else GooseAssistantStage(
                            controller, runtime, region, { ScreenCornerRadii.uniform(0f) },
                            onConnectKeyboard = {},
                            onHideKeyboard = {
                                androidx.core.view.WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                                    .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
                            },
                            onUpdateSideExclusion = {},
                            stageState = stage,
                            onOpenDeck = {
                                region.clear()
                                bridge.attach()
                                controller.expandDeck(true)
                            },
                            onAskPrompt = submit, onStartListening = {}, onStopAction = {}, onStopListening = {},
                            onFinishListening = {}, onEditListening = {}, onSaveListening = {},
                            onApprove = { _, _ -> }, onChoiceSelected = {}, onSendQueuedNow = {}, onRemoveQueued = {},
                            onResumeQueue = {}, onOpenSettings = {}, onDismissOverlay = {},
                            activeTab = tab ?: runtime.agentHub.activeTab,
                        )
                    }
                }
            }
            check(controller, runtime.speaker)
        } finally {
            instrumentation.runOnMainSync {
                bridge.detach()
                activity.finish()
            }
            prefs.delete()
        }
    }

    private fun awaitNode(name: String, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null || match(node)) return node
            for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
            return null
        }
        val end = SystemClock.uptimeMillis() + 5000
        do {
            find(automation.rootInActiveWindow)?.let { return it }
            SystemClock.sleep(80)
        } while (SystemClock.uptimeMillis() < end)
        error("Missing $name")
    }

    @Test fun oneDictationSurvivesMovingBetweenTheSideAndBottomAndCanBeUndone() {
        val inst = InstrumentationRegistry.getInstrumentation()
        lateinit var tab: AgentTab
        inst.runOnMainSync { tab = checkNotNull((inst.targetContext.applicationContext as App).runtime.agentHub.activeTab) }
        val original = tab.assistantDraft
        val home = tab.draft
        val stage = AssistantStageState()
        val undo = inst.targetContext.getString(R.string.editor_key_undo)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var calls = 0
        try {
            withAssistantStage(tab, stage = stage) { controller, _ ->
                inst.runOnMainSync {
                    controller.onDockChanged(DockEdge.Right, .4f)
                    controller.setMode(PresentationMode.Dialog)
                    tab.assistantDraft = "слово эээ привет"
                    stage.history(tab).dictation.start(scope, dev.omalauncher.voice.DictationDraft("слово", 5, 5),
                        "эээ привет", { it == tab.assistantDraft }, { tab.assistantDraft = it }) {
                        calls++
                        gate.await()
                        "привет"
                    }
                }
                awaitNode("original at side") { it.isEditable && it.text?.toString() == "слово эээ привет" }
                inst.runOnMainSync {
                    controller.onDockChanged(DockEdge.Bottom)
                    gate.complete(Unit)
                }
                awaitNode("corrected at bottom") { it.isEditable && it.text?.toString() == "слово привет" }
                awaitNode("undo at bottom") { it.contentDescription?.toString() == undo }
                inst.runOnMainSync { controller.onDockChanged(DockEdge.Left, .55f) }
                awaitNode("corrected at side") { it.isEditable && it.text?.toString() == "слово привет" }
                inst.runOnMainSync { assertTrue(stage.history(tab).dictation.canUndo) }
                var rect = Rect()
                awaitNode("undo at side") {
                    if (it.contentDescription?.toString() != undo || !it.isVisibleToUser) return@awaitNode false
                    val next = Rect().also(it::getBoundsInScreen)
                    val stable = rect == next && !next.isEmpty
                    rect = next
                    stable
                }
                val tap = inst.uiAutomation.executeShellCommand("input tap ${rect.centerX()} ${rect.centerY()}")
                android.os.ParcelFileDescriptor.AutoCloseInputStream(tap).use { it.readBytes() }
                awaitNode("raw dictation restored") { it.isEditable && it.text?.toString() == "слово эээ привет" }
                assertEquals(1, calls)
                assertEquals(home, tab.draft)
            }
        } finally {
            inst.runOnMainSync {
                stage.history(tab).dictation.cancel()
                tab.assistantDraft = original
            }
        }
    }

    @Test fun activeScreensAllowTypingAndOnlyTheCurrentAcceptedSendClosesTheKeyboard() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val automation = inst.uiAutomation
        val send = context.getString(R.string.voice_send)
        lateinit var tab: AgentTab
        inst.runOnMainSync { tab = checkNotNull((context.applicationContext as App).runtime.agentHub.activeTab) }
        val original = tab.assistantDraft
        var accepted: (() -> Unit)? = null
        fun tap(name: String, match: (AccessibilityNodeInfo) -> Boolean) {
            var rect = Rect()
            awaitNode(name) {
                if (!it.isVisibleToUser || !match(it)) return@awaitNode false
                val next = Rect().also(it::getBoundsInScreen)
                val stable = rect == next && !next.isEmpty
                rect = next
                stable
            }
            val press = automation.executeShellCommand("input tap ${rect.centerX()} ${rect.centerY()}")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(press).use { it.readBytes() }
        }
        try {
            withAssistantStage(tab, submit = { text, done -> if (text == tab.assistantDraft) accepted = done }) { controller, _ ->
                for (edge in listOf(DockEdge.Right, DockEdge.Left, DockEdge.Bottom)) {
                    inst.runOnMainSync {
                        controller.onDockChanged(edge, .38f)
                        controller.setMode(PresentationMode.Working)
                        controller.updateDeviceControlBanner(DeviceControlBanner("step", true, 3))
                        tab.assistantDraft = "draft"
                        accepted = null
                    }
                    automation.waitForIdle(400, 4000)
                    tap("input on $edge") {
                        val rect = Rect().also(it::getBoundsInScreen)
                        val bottom = rect.centerY() > context.resources.displayMetrics.heightPixels * .8f
                        it.isEditable && !it.isFocused && bottom == (edge == DockEdge.Bottom)
                    }
                    awaitNode("focus on $edge") { it.isEditable && it.isFocused }
                    assertTrue("No keyboard request on $edge", controller.state.value.inputRequested)
                    automation.waitForIdle(350, 4000)
                    inst.sendKeyDownUpSync(KeyEvent.KEYCODE_X)
                    inst.runOnMainSync {
                        assertTrue("Lost first key on $edge", tab.assistantDraft.contains("x", ignoreCase = true))
                    }
                    awaitNode("typed draft on $edge") { it.isEditable && it.isFocused && it.text?.length == 6 }
                    automation.waitForIdle(300, 4000)
                    tap("send on $edge") { it.contentDescription?.toString() == send }
                    automation.waitForIdle(280, 3000)
                    inst.runOnMainSync {
                        val stale = checkNotNull(accepted) { "First send missing on $edge" }
                        assertTrue(controller.state.value.inputRequested && tab.assistantDraft.length == 6)
                        controller.requestTextInput(false)
                        controller.requestTextInput(true)
                        stale()
                        assertTrue(controller.state.value.inputRequested)
                        accepted = null
                    }
                    awaitNode("typed draft on $edge") { it.isEditable && it.isFocused && it.text?.length == 6 }
                    automation.waitForIdle(300, 4000)
                    tap("send on $edge") { it.contentDescription?.toString() == send }
                    automation.waitForIdle(280, 3000)
                    inst.runOnMainSync {
                        checkNotNull(accepted) { "Second send missing on $edge" }.invoke()
                        assertTrue(!controller.state.value.inputRequested)
                    }
                    awaitNode("blur on $edge") { it.isEditable && !it.isFocused }
                    automation.waitForIdle(300, 4000)
                }
            }
        } finally {
            inst.runOnMainSync { tab.assistantDraft = original }
        }
    }

    @Test fun expandAndCollapseKeepTheChatAtItsOriginalEdge() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext.applicationContext
        val automation = inst.uiAutomation
        var focused = false
        val region = VisTouchRegion { _, focusable -> focused = focusable }
        val insets = VoiceInteractionSession.Insets()
        lateinit var tab: AgentTab
        inst.runOnMainSync { tab = checkNotNull((context as App).runtime.agentHub.activeTab) }
        val external = context.hasOtherHome()
        fun findNode(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (node == null || matches(node)) return node
                for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
                return null
            }
            return find(automation.rootInActiveWindow)
        }
        fun button(label: Int) = findNode { it.contentDescription?.toString() == context.getString(label) }
        fun tap(label: Int) {
            val end = SystemClock.uptimeMillis() + 5000
            do {
                val node = button(label)
                if (node != null) {
                    val bounds = Rect().also(node::getBoundsInScreen)
                    val screen = Rect().also { automation.rootInActiveWindow?.getBoundsInScreen(it) }
                    if (!bounds.isEmpty && screen.contains(bounds)) {
                        if (label == R.string.deck_expand && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                        val tap = automation.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}")
                        android.os.ParcelFileDescriptor.AutoCloseInputStream(tap).use { it.readBytes() }
                        return
                    }
                }
                SystemClock.sleep(80)
            } while (SystemClock.uptimeMillis() < end)
            error("Missing " + context.getString(label))
        }
        tab.chat.onUserPrompt("Освободи место на телефоне")
        tab.chat.onText("Старые видео занимают 7 ГБ. Удалить их?")
        tab.chat.onDone(null, false)
        tab.assistantDraft = "draft"
        tab.draft = "home"
        tab.sessionTitle = "Сравнение цен"
        withAssistantStage(tab, region) { controller, _ ->
            fun awaitStage(stage: DeckStage, expectFocus: Boolean? = null) {
                val end = SystemClock.uptimeMillis() + 5000
                do {
                    var reached = false
                    inst.runOnMainSync {
                        reached = controller.state.value.deck == stage &&
                            (stage == DeckStage.Full || region.applyTo(insets) && !insets.touchableRegion.contains(1, 1)) &&
                            (expectFocus == null || focused == expectFocus)
                    }
                    if (reached) return
                    SystemClock.sleep(32)
                } while (SystemClock.uptimeMillis() < end)
                error("Expected $stage focus=$expectFocus, got ${controller.state.value.deck} focus=$focused ${insets.touchableRegion.bounds}")
            }
            for (edge in listOf(DockEdge.Bottom, DockEdge.Left, DockEdge.Right)) {
                inst.runOnMainSync {
                    controller.onDockChanged(edge, .52f)
                    controller.setMode(PresentationMode.Dialog)
                    controller.openSidePocket()
                    controller.requestTextInput(external)
                }
                SystemClock.sleep(1100)
                if (external) {
                    if (edge == DockEdge.Bottom) {
                        assertTrue("No expand while typing", button(R.string.deck_expand) == null)
                        inst.runOnMainSync { controller.requestTextInput(false) }
                    }
                    tap(R.string.deck_expand)
                    awaitStage(DeckStage.Full)
                    inst.runOnMainSync {
                        if (edge == DockEdge.Bottom) controller.requestTextInput(true)
                        else assertTrue("$edge lost input on expand", controller.state.value.inputRequested)
                    }
                    inst.waitForIdleSync()
                    assertTrue(findNode { it.text?.toString() == "Сравнение цен" } == null)
                    if (edge == DockEdge.Bottom) {
                        tap(R.string.home_settings)
                        val end = SystemClock.uptimeMillis() + 5000
                        while (findNode { it.text?.toString() == context.getString(R.string.settings_title) } == null) {
                            check(SystemClock.uptimeMillis() < end) { "Settings did not open" }
                            SystemClock.sleep(80)
                        }
                        automation.waitForIdle(400, 3500)
                        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                    }
                    tap(R.string.deck_collapse)
                } else {
                    automation.waitForIdle(320, 4000)
                    assertTrue("Unexpected expand on $edge", button(R.string.deck_expand) == null)
                    assertTrue("Unexpected dock switch on $edge", button(R.string.digital_assistant_open_chat) == null)
                }
                awaitStage(DeckStage.Compact)
                inst.runOnMainSync {
                    if (external) assertTrue("$edge retained keyboard after close", !controller.state.value.inputRequested)
                    controller.requestTextInput(false)
                    assertTrue(controller.state.value.dock == edge)
                    assertTrue(tab.assistantDraft == "draft")
                    assertTrue(tab.draft == "home")
                }
                awaitStage(DeckStage.Compact, expectFocus = false)
            }
        }
    }

    private fun controlBounds(label: String): Rect {
        var bounds = Rect()
        awaitNode(label) {
            if (!it.isVisibleToUser || it.text?.toString() != label && it.contentDescription?.toString() != label) return@awaitNode false
            val next = Rect().also(it::getBoundsInScreen)
            val stable = bounds == next && !next.isEmpty
            bounds = next
            stable
        }
        return bounds
    }

    private fun press(label: String, hold: Boolean = false) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val bounds = controlBounds(label)
        val xy = "${bounds.centerX()} ${bounds.centerY()}"
        val command = if (hold) "input swipe $xy $xy 700" else "input tap $xy"
        android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
    }

    @Test fun homeSendUsesTheActiveDraftAfterTheDeckAppears() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        lateinit var runtime: dev.omalauncher.Runtime
        inst.runOnMainSync { runtime = (context.applicationContext as App).runtime }
        org.junit.Assume.assumeFalse(runtime.bootstrap.rootfsReady)
        val activity = inst.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val state = LauncherState()
        val tab = checkNotNull(runtime.agentHub.activeTab)
        val original = tab.draft
        val actions = mutableListOf<SettingsPage>()
        try {
            inst.runOnMainSync {
                state.onSettings = { page, _ -> actions.add(page) }
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                            PromptBar(runtime, state)
                        }
                    }
                }
            }
            awaitNode("empty home search") { it.isEditable }
            inst.runOnMainSync {
                tab.draft = "current deck draft"
                state.agentDeckActive = true
            }
            awaitNode("current draft") { it.isEditable && it.text?.toString() == tab.draft }
            inst.runOnMainSync { runtime.speaker.speak("Reading a longer message while the composer has an unsent draft.") }
            press(context.getString(R.string.deck_action_stop_speak))
            inst.uiAutomation.waitForIdle(400, 4000)
            press(context.getString(R.string.voice_send))
            inst.waitForIdleSync()
            inst.runOnMainSync {
                assertTrue(!runtime.speaker.speaking)
                assertTrue(actions == listOf(SettingsPage.Linux))
                assertTrue(tab.draft == "current deck draft" && state.query.isEmpty())
            }
        } finally {
            inst.runOnMainSync {
                runtime.speaker.stop()
                tab.draft = original
                activity.finish()
            }
        }
    }

    @Test fun stopReadoutOnDownAndIgnoreReleaseDuringAnotherMessage() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val automation = inst.uiAutomation
        val stop = inst.targetContext.getString(R.string.deck_action_stop_speak)
        val tab = AgentTab("agy", "agy", "ACP", "/root")
        tab.chat.onUserPrompt("Read this.")
        tab.chat.onText("A message to read aloud.")
        tab.chat.onDone(null, false)
        tab.assistantDraft = "still editing"
        val local = Engines(output = OutputEngine.Vits3, language = "ru")
            .takeIf { it.tts(inst.targetContext, java.util.Locale("ru")) != null }
        val text = if (local != null) "Я здесь. Слышу тебя. Что делаем дальше? ".repeat(3)
            else "Keep reading this message until the user stops playback. ".repeat(4)
        withAssistantStage(tab) { controller, speaker ->
            try {
                for (edge in listOf(DockEdge.Right, DockEdge.Left, DockEdge.Bottom)) {
                    inst.runOnMainSync {
                        controller.onDockChanged(edge, .5f)
                        controller.setMode(PresentationMode.Dialog)
                        controller.openSidePocket()
                    }
                    automation.waitForIdle(400, 4000)
                    inst.runOnMainSync {
                        if (local == null) speaker.speak(text) else speaker.speakWith(text, local)
                    }
                    if (local != null) awaitPlayback(speaker, edge)
                    fun button() = awaitNode("readout control on $edge") {
                        it.isVisibleToUser && it.contentDescription?.toString() == stop
                    }
                    button()
                    automation.waitForIdle(250, 2000)
                    val bounds = controlBounds(stop)
                    val now = SystemClock.uptimeMillis()
                    fun touch(action: Int) {
                        val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
                        event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                        try {
                            check(automation.injectInputEvent(event, true))
                        } finally {
                            event.recycle()
                        }
                    }
                    touch(MotionEvent.ACTION_DOWN)
                    try {
                        inst.runOnMainSync {
                            assertTrue("Still reading while pressed on $edge", !speaker.speaking && speaker.readout == null)
                            assertTrue(speaker.playbackLevel() == 0f)
                            speaker.speak(text)
                        }
                        button()
                    } finally {
                        touch(MotionEvent.ACTION_UP)
                    }
                    inst.runOnMainSync { assertTrue("Release stopped the next message on $edge", speaker.speaking) }
                    val action = generateSequence(button()) { it.parent }.first { it.isClickable }
                    assertTrue(action.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    awaitNode("draft after accessible stop on $edge") { it.isEditable && !speaker.speaking }
                    inst.runOnMainSync { assertTrue(tab.assistantDraft == "still editing") }
                }
            } finally {
                inst.runOnMainSync { speaker.stop() }
            }
        }
    }

    @Test fun readMessageFromPocketAndStopWithoutChangingDrafts() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val automation = inst.uiAutomation
        val speak = context.getString(R.string.deck_action_speak)
        val stop = context.getString(R.string.deck_action_stop_speak)
        val tab = AgentTab("agy", "agy", "ACP", "/root")
        val question = "Read this message all the way to the end please."
        val answer = "This is a longer answer to test the playback controls in the composer."
        tab.chat.onUserPrompt(question)
        tab.chat.onText(answer)
        tab.chat.onDone(null, false)
        tab.draft = "home"
        tab.assistantDraft = "draft"
        withAssistantStage(tab) { controller, speaker ->
            try {
                inst.runOnMainSync {
                    controller.onDockChanged(DockEdge.Right, .5f)
                    controller.setMode(PresentationMode.Dialog)
                    controller.openSidePocket()
                }
                automation.waitForIdle(400, 4000)
                for (message in tab.chat.state.messages) {
                    press(message.text, hold = true)
                    press(speak)
                    val owner = MessageReadKey(tab.bin, tab.chat.epoch, message.id)
                    awaitNode("reading " + message.role) {
                        it.contentDescription?.toString() == stop && speaker.speaking && speaker.deckId == owner
                    }
                }
                press(stop)
                awaitNode("draft after stop") { it.isEditable && !speaker.speaking }
                inst.runOnMainSync {
                    assertTrue(speaker.readout == null)
                    assertTrue(tab.draft == "home" && tab.assistantDraft == "draft")
                }
            } finally {
                inst.runOnMainSync { speaker.stop() }
            }
        }
    }

    @Test fun galleryOpensOverEachDockAndReturnsToTheSameDraft() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext.applicationContext
        val automation = inst.uiAutomation
        val close = context.getString(R.string.deck_image_close)
        val region = VisTouchRegion { _, _ -> }
        val insets = VoiceInteractionSession.Insets()
        val tab = AgentTab("agy", "agy", "ACP", "/root")
        val photo = File.createTempFile("gallery", ".png", context.cacheDir)
        val second = File.createTempFile("gallery", ".png", context.cacheDir)
        fun bounds(label: String): Rect {
            fun find(node: AccessibilityNodeInfo?): Rect? {
                if (node == null) return null
                if (node.text?.toString() == label || node.contentDescription?.toString() == label) {
                    val rect = Rect().also(node::getBoundsInScreen)
                    if (!rect.isEmpty) return rect
                }
                for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
                return null
            }
            val end = SystemClock.uptimeMillis() + 5000
            do {
                find(automation.rootInActiveWindow)?.let { return it }
                SystemClock.sleep(60)
            } while (SystemClock.uptimeMillis() < end)
            error("Missing $label")
        }
        fun input(command: String) {
            val result = automation.executeShellCommand("input $command")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(result).use { it.readBytes() }
        }
        fun tap(rect: Rect) = input("tap ${rect.centerX()} ${rect.centerY()}")
        try {
            val bitmap = Bitmap.createBitmap(32, 16, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.RED)
            photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.eraseColor(android.graphics.Color.BLUE)
            second.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            tab.assistantDraft = "draft"
            withAssistantStage(tab, region) { controller, _ ->
                for (edge in listOf(DockEdge.Left, DockEdge.Right, DockEdge.Bottom)) {
                    inst.runOnMainSync {
                        tab.chat.reset()
                        if (edge == DockEdge.Right) {
                            tab.chat.onUserPrompt("", imagePaths = listOf(photo.absolutePath))
                        } else {
                            tab.chat.onUserPrompt("photo")
                            tab.chat.onText("![sample](${photo.absolutePath})")
                            if (edge == DockEdge.Bottom) tab.chat.onText(" ![second](${second.absolutePath})")
                        }
                        tab.chat.onDone(null, false)
                        controller.onDockChanged(edge, .5f)
                        controller.setMode(PresentationMode.Dialog)
                        controller.openSidePocket()
                        if (edge == DockEdge.Left) controller.requestTextInput(true)
                    }
                    SystemClock.sleep(950)
                    tap(bounds(if (edge == DockEdge.Right) photo.name else "sample"))
                    val button = bounds(close)
                    inst.runOnMainSync {
                        assertTrue("$edge fullscreen", region.applyTo(insets) && insets.touchableRegion.contains(1, 1))
                        assertTrue(!controller.state.value.inputRequested)
                    }
                    val screen = insets.touchableRegion.bounds
                    val x = screen.centerX()
                    val y = screen.centerY()
                    when (edge) {
                        DockEdge.Left -> {
                            automation.waitForIdle(300, 3500)
                            repeat(2) {
                                val now = SystemClock.uptimeMillis()
                                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                                    val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, x.toFloat(), y.toFloat(), 0)
                                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                                    check(automation.injectInputEvent(event, false))
                                    event.recycle()
                                }
                                SystemClock.sleep(80)
                            }
                            input("swipe $x ${y / 2} $x ${y * 3 / 2} 250")
                            bounds(close)
                            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                        }
                        DockEdge.Right -> tap(button)
                        DockEdge.Bottom -> {
                            input("swipe ${x * 7 / 4} $y ${x / 4} $y 250")
                            bounds("2 / 2")
                            input("swipe $x ${y / 2} $x ${y * 3 / 2} 250")
                        }
                    }
                    bounds("draft")
                    val end = SystemClock.uptimeMillis() + 5000
                    var restored = false
                    do {
                        inst.runOnMainSync { restored = region.applyTo(insets) && !insets.touchableRegion.contains(1, 1) }
                        if (!restored) SystemClock.sleep(32)
                    } while (!restored && SystemClock.uptimeMillis() < end)
                    inst.runOnMainSync {
                        assertTrue("$edge closed", restored)
                        assertTrue(controller.state.value.visible && controller.state.value.dock == edge)
                        assertTrue(tab.assistantDraft == "draft")
                    }
                }
            }
        } finally {
            photo.delete()
            second.delete()
        }
    }

    @Test fun voiceAccentsLeaveOnlyTheTranscriptReadable() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val phrase = "Петь, ты тут?"
        withAssistantStage { controller, _ ->
            for (edge in listOf(DockEdge.Bottom, DockEdge.Left, DockEdge.Right)) {
                instrumentation.runOnMainSync {
                    controller.onDockChanged(edge, .5f)
                    controller.setMode(PresentationMode.Listening)
                    controller.updateVoiceInput(0f, phrase)
                }
                SystemClock.sleep(if (edge == DockEdge.Bottom) 1750 else 900)
                val onset = SystemClock.uptimeMillis()
                for ((offset, level) in listOf(0 to .9f, 105 to 0f, 232 to .88f, 350 to 0f, 2220 to .86f)) {
                    SystemClock.sleep((onset + offset - SystemClock.uptimeMillis()).coerceAtLeast(0L))
                    instrumentation.runOnMainSync { controller.updateVoiceInput(level, phrase) }
                }
                SystemClock.sleep(800)
                val spoken = mutableListOf<String>()
                fun collect(node: AccessibilityNodeInfo?) {
                    if (node == null) return
                    node.text?.let { spoken.add(it.toString()) }
                    node.contentDescription?.let { spoken.add(it.toString()) }
                    for (i in 0 until node.childCount) collect(node.getChild(i))
                }
                collect(automation.rootInActiveWindow)
                assertTrue("$edge $spoken", spoken.any { phrase in it })
                assertTrue(spoken.none { it in listOf("ГА", "ГАГА", "АРРР") })
                instrumentation.runOnMainSync {
                    controller.endVoiceInput()
                    controller.updateVoiceInput(.96f, "late")
                    assertTrue(controller.state.value.voiceAmplitude == 0f)
                    controller.setMode(PresentationMode.Listening)
                }
            }
            instrumentation.runOnMainSync { controller.endVoiceInput() }
            assertTrue(controller.state.value.content.liveTranscript.isEmpty())
        }
    }

    private fun awaitPlayback(speaker: Speaker, edge: DockEdge) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val end = SystemClock.uptimeMillis() + 15000
        var peak = 0f
        while (peak < .05f && SystemClock.uptimeMillis() < end) {
            instrumentation.runOnMainSync { peak = maxOf(peak, speaker.playbackLevel()) }
            SystemClock.sleep(24)
        }
        assertTrue("No audio on $edge", peak >= .05f)
    }

    @Test fun stoppingPlaybackAndStartingDictationDoesNotCarryThePreviousLevel() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val engines = Engines(output = OutputEngine.Vits3, language = "ru")
        org.junit.Assume.assumeNotNull(engines.tts(instrumentation.targetContext, java.util.Locale("ru")))
        withAssistantStage { controller, speaker ->
            val answer = "Я здесь. Слышу тебя. Что делаем дальше?"
            try {
                for (edge in listOf(DockEdge.Bottom, DockEdge.Right, DockEdge.Left)) {
                    instrumentation.runOnMainSync {
                        controller.onDockChanged(edge, .5f)
                        controller.endVoiceInput()
                        controller.updateContent { it.copy(body = answer) }
                        controller.setMode(PresentationMode.Speaking)
                        speaker.speakWith(answer.repeat(3), engines, reply = true)
                    }
                    awaitPlayback(speaker, edge)
                    SystemClock.sleep(1600)
                    instrumentation.runOnMainSync {
                        speaker.stop()
                        controller.setMode(PresentationMode.Listening)
                        controller.updateVoiceInput(0f, "Петь?")
                    }
                    SystemClock.sleep(450)
                    assertTrue(!speaker.speaking && speaker.playbackLevel() == 0f)
                    assertTrue(controller.state.value.content.liveTranscript == "Петь?")
                }
            } finally {
                instrumentation.runOnMainSync { speaker.stop() }
            }
        }
    }
}
