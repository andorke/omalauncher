package dev.omalauncher.digitalassistant.ui

import android.content.Intent
import dev.omalauncher.voice.live.*
import dev.omalauncher.ui.home.AgentDeckMode
import dev.omalauncher.ui.home.AgentDeckView
import org.json.JSONObject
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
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
import dev.omalauncher.digitalassistant.physics.PerimeterWall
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
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentModel
import dev.omalauncher.voice.AgentModelMenu
import dev.omalauncher.voice.AgentSessionHandle
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.AgentTabSpec
import dev.omalauncher.voice.Engines
import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.voice.OutputEngine
import dev.omalauncher.voice.Speaker
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Test

internal fun swipeGooseAway(call: PetrCall, edge: DockEdge, beforeRelease: () -> Unit = {}) {
    val inst = InstrumentationRegistry.getInstrumentation()
    val metrics = inst.targetContext.resources.displayMetrics
    val x = call.pause.headX
    val y = call.pause.headY
    val dx = when (edge) {
        DockEdge.Bottom -> 0f
        DockEdge.Right -> metrics.widthPixels - 3f - x
        DockEdge.Left -> 3f - x
    }
    val dy = if (edge == DockEdge.Bottom) 70f * metrics.density else 0f
    val start = SystemClock.uptimeMillis()
    for (frame in 0..10) {
        if (frame == 10) beforeRelease()
        val at = maxOf(start + frame * 32L, SystemClock.uptimeMillis())
        SystemClock.sleep((at - SystemClock.uptimeMillis()).coerceAtLeast(0))
        val action = when (frame) {
            0 -> MotionEvent.ACTION_DOWN
            10 -> MotionEvent.ACTION_UP
            else -> MotionEvent.ACTION_MOVE
        }
        val ev = MotionEvent.obtain(start, at, action, x + dx * frame / 10f, y + dy * frame / 10f, 0)
        try {
            ev.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            check(inst.uiAutomation.injectInputEvent(ev, frame == 10))
        } finally {
            ev.recycle()
        }
    }
    val deadline = SystemClock.uptimeMillis() + 1500
    while (call.surface != CallSurface.Hidden && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(16)
}

class SidePocketDeviceTest {
    private val strings by lazy {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        if (android.os.Build.VERSION.SDK_INT < 33) return@lazy ctx.resources
        val locales = ctx.getSystemService(android.app.LocaleManager::class.java).applicationLocales
        if (locales.isEmpty) ctx.resources
        else ctx.createConfigurationContext(android.content.res.Configuration().apply { setLocales(locales) }).resources
    }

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
            shot("coils-right")
            val screen = awaitNode("Task 1") { it.contentDescription?.contains("Task 1") == true }
            val button = generateSequence(screen) { it.parent }.first { it.isClickable }
            assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            awaitHeight { widths.last() > 270 }
            automation.waitForIdle(320, 4000)
            val waiting = strings.getString(R.string.device_control_waiting_frame)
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
            instrumentation.runOnMainSync { host.sessionsState.value = tasks(2) }
            awaitHeight { it < 480 }
            shot("coils-left")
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

    private class HeldFrame(val seconds: Float) {
        private val buffer = java.util.concurrent.ArrayBlockingQueue<Bitmap>(1)

        fun capture(window: android.view.Window) {
            val view = window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            android.view.PixelCopy.request(window, bitmap, { result ->
                check(result == android.view.PixelCopy.SUCCESS) { "PixelCopy failed: $result" }
                buffer.offer(bitmap)
            }, view.handler)
        }

        fun await() = checkNotNull(buffer.poll(5, java.util.concurrent.TimeUnit.SECONDS)) { "No frame at $seconds" }
    }

    private fun withAssistantStage(
        tab: AgentTab? = null,
        region: VisTouchRegion = VisTouchRegion { _, _ -> },
        submit: (String, () -> Unit) -> Unit = { _, _ -> },
        stage: AssistantStageState = AssistantStageState(),
        liveSession: (() -> PetrCall)? = null,
        directCallRipple: Boolean? = null,
        ending: androidx.compose.runtime.MutableState<PetrFarewell?>? = null,
        exitTime: androidx.compose.runtime.State<HeldFrame?>? = null,
        afterExit: () -> Unit = {},
        onDismiss: (PetrFarewell?) -> Unit = { ending?.value = it },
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
                if (directCallRipple == null) controller.onSystemActivate(ActivationTrigger.VoiceWake)
                else controller.updatePrefs { it.copy(activationRipple = directCallRipple) }
                val live = liveSession?.invoke()
                activity.setContent {
                    OmalauncherExpressiveTheme(assistant = live != null || ending != null) {
                        val sideContent = androidx.compose.ui.graphics.rememberGraphicsLayer()
                        val exit = ending?.value
                        val frame = exitTime?.value
                        if (exit != null && frame != null) {
                            val view = androidx.compose.ui.platform.LocalView.current
                            PetrFarewellFrame(exit) { frame.seconds }
                            androidx.compose.runtime.DisposableEffect(frame) {
                                val copy = Runnable { frame.capture(activity.window) }
                                view.viewTreeObserver.registerFrameCommitCallback(copy)
                                view.invalidate()
                                onDispose { view.viewTreeObserver.unregisterFrameCommitCallback(copy) }
                            }
                        } else if (exit != null) {
                            PetrFarewellLayer(exit, afterExit)
                        } else if (live?.surface == CallSurface.Full) {
                            PetrCallScreen(live, false, region, runtime, stage.physics)
                        } else if (live?.surface == CallSurface.Hidden) {
                            androidx.compose.runtime.LaunchedEffect(live) { region.callArea(Rect(), false) }
                        } else if (controller.state.collectAsState().value.deck != DeckStage.Compact) {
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
                            onResumeQueue = {}, onOpenSettings = {}, onDismissOverlay = onDismiss,
                            sideContent = sideContent,
                            activeTab = tab ?: runtime.agentHub.activeTab,
                            live = live,
                            onCallHidden = { ending?.value = it },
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

    private val android.app.Instrumentation.deckAutomation: android.app.UiAutomation
        get() = if (InstrumentationRegistry.getArguments().getString("petrTaskScreens") == "true")
            getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES) else uiAutomation

    private fun shot(name: String, waitMs: Long = 780) {
        val options = InstrumentationRegistry.getArguments()
        val capture = options.getString("snapshots") == "true"
        if (!capture && options.getString("poses") != "true") return
        SystemClock.sleep(waitMs)
        if (capture) saveFrame(name, InstrumentationRegistry.getInstrumentation().deckAutomation.takeScreenshot())
    }

    private fun saveFrame(name: String, frame: Bitmap) {
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "petr-$name.png").outputStream().use {
            frame.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        frame.recycle()
    }

    @Test fun livePocketsKeepOneEditorAndOneCall() = livePockets(false)

    @Test fun twoListeningCrownsReturnOnEveryEdge() = livePockets(true)

    @Test fun bottomMorphAndCornerHoldKeepOneCall() = livePockets(false, docks = true)

    @Test fun fullCallFoldsIntoTheCurrentAssistant() = livePockets(false, fold = true)

    @Test fun assembledCrownAndPadDescendTogetherOnEveryEdge() {
        val canvas = android.graphics.Canvas()
        val panel = android.graphics.Path()
        val wave = CrownWave()
        val visible = VisibleCrown()
        for (edge in DockEdge.entries) {
            val a = CrownArrival()
            val x = when (edge) {
                DockEdge.Bottom -> 925f
                DockEdge.Left -> 135f
                DockEdge.Right -> 945f
            }
            val y = if (edge == DockEdge.Bottom) 1840f else 1050f
            fun frame(ms: Int) = a.frame(ms * 1_000_000L, edge, 1080f, 2340f, 2.75f, true)
            frame(0)
            for (i in 0..12) {
                a.home[i * 2] = x + (i - 6) * 4f
                a.home[i * 2 + 1] = y + (i % 3 - 1) * 12f
            }
            val target = a.home.copyOf()
            for (ms in 2000..2712 step 8) {
                frame(ms)
                val shift = (540f - x) * ((ms - 2450) / 210f).coerceIn(0f, 1f)
                for (i in 0..12) {
                    target[i * 2] = a.home[i * 2] + shift
                    target[i * 2 + 1] = a.home[i * 2 + 1] + (ms - 2000) * .1f
                }
                visible.clear()
                wave.draw(a, canvas, panel, target, 11f, android.graphics.Color.YELLOW, 1f, visible)
                val crown = requireNotNull(visible.snapshot())
                val pad = requireNotNull(crown.pad)
                val gap = (crown.points[6].at - pad.center).getDistance()
                assertTrue("$edge at $ms ms, gap $gap", gap < .01f)
            }
        }
    }

    @Test fun arrivalFollowsEarlySpeech() = livePockets(false, entry = "speech")

    @Test fun bottomCallHasAnEdgeWaveWithoutPriorDictation() = livePockets(false, entry = "ripple")

    @Test fun bottomCallRespectsDisabledEdgeWave() = livePockets(false, entry = "rippleOff")

    @Test fun arrivalFromLeftLandsOnHead() = livePockets(false, entry = "left")

    @Test fun arrivalFromRightFollowsSpeech() = livePockets(false, entry = "right")

    @Test fun dragInterruptsArrival() = livePockets(false, entry = "drag")

    @Test fun closingInterruptsArrival() = livePockets(false, entry = "close")

    @Test fun hideDuringSplitOnRight() = livePockets(false, entry = "split")

    @Test fun hideWhileGatheringOnLeft() = livePockets(false, entry = "gather")

    @Test fun hideWhenDroppingTowardsTheVoice() = livePockets(false, entry = "fall")

    @Test fun hidingEitherSideRetainsTheLastFrameAndLeavesTheCallRunning() =
        livePockets(false, entry = "retreat")

    private fun livePockets(crowns: Boolean, docks: Boolean = false, fold: Boolean = false, entry: String? = null) {
        val inst = InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(android.os.Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("petrLive") == "true")
        val app = inst.targetContext.applicationContext as App
        lateinit var runtime: dev.omalauncher.Runtime
        inst.runOnMainSync { runtime = app.runtime }
        val store = runtime.liveStore
        val original = store.read()
        org.junit.Assume.assumeTrue(original.key.isBlank())
        lateinit var emit: (JSONObject) -> Unit
        val sent = mutableListOf<JSONObject>()
        lateinit var call: PetrCall
        val tone = ByteArray(960)
        var frameNumber = 0
        val transport = object : RealtimeVoiceEngine {
            override fun connect(profile: LiveProfile, home: File, event: (JSONObject) -> Unit, failure: () -> Unit) {
                emit = { data ->
                    if (data.optString("type") == "input_audio_buffer.speech_started") {
                        val sample = ByteArray(960) { if (it % 2 == 0) 0 else (18 * kotlin.math.sin(it * .035)).toInt().toByte() }
                        repeat(if (call.audible) 12 else 8) { call.input.offer(sample) }
                    }
                    event(data)
                }
                for (type in listOf("session.created", "session.updated")) {
                    event(JSONObject().put("type", type).put("session", JSONObject().put("model", REALTIME_MODEL)))
                }
            }
            override fun send(message: JSONObject) { sent += message }
            override fun input(bytes: ByteArray) {
                if (!crowns) return
                val phase = frameNumber++ * .22
                val strength = 1600 + 1300 * kotlin.math.sin(phase)
                for (i in 0 until 480) {
                    val sample = (strength * kotlin.math.sin(i * (.17 + .13 * kotlin.math.sin(phase * .54)))).toInt()
                    tone[i * 2] = sample.toByte()
                    tone[i * 2 + 1] = (sample shr 8).toByte()
                }
                call.microphone.accept(tone)
            }
            override fun close() = Unit
        }
        store.save(original.copy(key = "instrumentation", shareDeck = true))
        var finishes = 0
        inst.runOnMainSync { runtime.start() }
        val session = lazy { PetrCall(app, runtime, transport) { finishes++ } }
        try {
            val stage = AssistantStageState()
            val hiding = androidx.compose.runtime.mutableStateOf<PetrFarewell?>(null)
            val exitTime = androidx.compose.runtime.mutableStateOf<HeldFrame?>(null)
            val region = VisTouchRegion { _, _ -> }
            val insets = android.service.voice.VoiceInteractionSession.Insets()
            fun passesTouches() = region.applyTo(insets) && insets.touchableRegion.isEmpty
            val directRipple = when (entry) {
                "ripple" -> true
                "rippleOff" -> false
                else -> null
            }
            withAssistantStage(directCallRipple = directRipple, liveSession = {
                call = session.value
                call.start()
                if (entry == "left" || entry == "right" || entry == "split" || entry == "gather") {
                    call.left = entry == "left" || entry == "gather"
                    call.surface = CallSurface.Side
                }
                call
            }, stage = stage, region = region, ending = hiding, exitTime = exitTime, afterExit = { hiding.value = null }) { _, _ ->
                val end = SystemClock.uptimeMillis() + 20000
                while (!call.ready && !call.closed && SystemClock.uptimeMillis() < end) SystemClock.sleep(40)
                assertTrue("Call startup, closed=" + call.closed, call.ready)
                if (entry != null) {
                    val arrival = call.pause.arrival
                    fun waitForFrame(test: () -> Boolean) {
                        val until = SystemClock.uptimeMillis() + 4500
                        do {
                            var ok = false
                            inst.runOnMainSync { ok = test() }
                            if (ok) return
                            SystemClock.sleep(16)
                        } while (SystemClock.uptimeMillis() < until)
                        fail("Entry $entry at ${arrival.time}, active=${arrival.active}, ${call.surface}")
                    }
                    if (entry == "retreat") {
                        for (surface in listOf(CallSurface.Pocket, CallSurface.Side)) for (left in listOf(false, true)) {
                            inst.runOnMainSync {
                                call.left = left
                                call.surface = surface
                                call.background = true
                                call.backgroundAllowed = { false }
                            }
                            waitForFrame { call.pause.headCell > 0f && !arrival.active }
                            SystemClock.sleep(790)
                            inst.runOnMainSync {
                                call.toggleMiniDeck()
                                call.showScreens()
                                call.back()
                                assertFalse(call.screensOpen)
                                assertTrue(call.miniDeck)
                                call.typeInDeck(true)
                                if (call.typing) {
                                    call.back()
                                    assertFalse(call.typing)
                                    assertTrue(call.miniDeck)
                                }
                                call.back()
                                assertFalse(call.miniDeck)
                                call.hide()
                                assertEquals(surface, call.surface)
                                assertTrue(hiding.value == null)
                                call.backgroundAllowed = { true }
                                call.background = true
                                if (surface == CallSurface.Pocket) {
                                    exitTime.value = HeldFrame(0f)
                                    call.hide()
                                } else call.back()
                                assertEquals(CallSurface.Hidden, call.surface)
                                call.back()
                                assertEquals(CallSurface.Hidden, call.surface)
                            }
                            val exit = checkNotNull(hiding.value) { "Missing exit for $surface, left=$left" }
                            assertTrue(exit.side && exit.left == left && exit.neck != null && !exit.panel.isEmpty)
                            assertTrue(passesTouches() && !call.closed)
                            if (surface == CallSurface.Pocket) {
                                assertNotNull(exit.controls)
                                checkPanelTravel(exit, exitTime)
                                inst.runOnMainSync {
                                    hiding.value = null
                                    exitTime.value = null
                                }
                            } else assertNull(exit.controls)
                            waitForFrame { hiding.value == null }
                            assertTrue(passesTouches() && !call.closed && call.ready)
                        }
                        for (edge in listOf(DockEdge.Right, DockEdge.Left)) {
                            inst.runOnMainSync {
                                call.left = edge == DockEdge.Left
                                call.minimize()
                            }
                            waitForFrame { call.pause.headCell > 0f }
                            SystemClock.sleep(650)
                            swipeGooseAway(call, edge) { waitForFrame { call.pause.releaseRoot != null } }
                            waitForFrame { hiding.value != null }
                            val exit = checkNotNull(hiding.value)
                            assertNotNull(exit.released)
                            assertNull(exit.controls)
                            assertTrue(passesTouches() && !call.closed && call.surface == CallSurface.Hidden)
                            waitForFrame { hiding.value == null }
                        }
                        inst.runOnMainSync { call.minimize() }
                        waitForFrame {
                            call.pause.headCell > 0f && call.hidePanel != null && !stage.physics.clip.isEmpty
                        }
                        inst.runOnMainSync {
                            val size = call.pause.viewport
                            call.pause.viewport = androidx.compose.ui.geometry.Size(size.height, size.width)
                            call.hide()
                            assertNotNull(hiding.value)
                        }
                        val until = SystemClock.uptimeMillis() + 1500
                        waitForFrame { hiding.value == null }
                        assertTrue("Old window still animating", SystemClock.uptimeMillis() <= until)
                        inst.runOnMainSync {
                            call.minimize()
                            call.lostWindow()
                            assertEquals(CallSurface.Hidden, call.surface)
                            assertNull(hiding.value)
                            assertFalse(call.closed)
                            call.backgroundAllowed = { false }
                            call.lostWindow()
                            assertTrue(call.closed)
                        }
                        return@withAssistantStage
                    }
                    waitForFrame { arrival.airborne && call.pause.headCell > 0f }
                    when (entry) {
                        "drag" -> {
                            val start = SystemClock.uptimeMillis()
                            val x = call.pause.headX
                            val y = call.pause.headY
                            touch(start, MotionEvent.ACTION_DOWN, x, y)
                            repeat(5) { touch(start, MotionEvent.ACTION_MOVE, x, y - 28f * (it + 1)) }
                            waitForFrame { stage.physics.dragging && !arrival.active }
                            touch(start, MotionEvent.ACTION_UP, x, y - 140f)
                            assertFalse(call.closed)
                        }
                        "close" -> {
                            inst.runOnMainSync {
                                call.hangUp()
                                call.hangUp()
                                val exit = call.pause.farewell(checkNotNull(call.ending), false, false, stage.physics.clip)
                                assertNotNull(exit.handoff)
                                hiding.value = exit
                            }
                            waitForFrame { !arrival.active }
                            assertEquals(1, finishes)
                        }
                        "split", "gather", "fall" -> {
                            if (entry == "fall") inst.runOnMainSync {
                                emit(JSONObject().put("type", "input_audio_buffer.speech_started"))
                            }
                            val at = when (entry) {
                                "split" -> 1.17f
                                "gather" -> 1.76f
                                else -> 2.26f
                            }
                            waitForFrame { arrival.time >= at && call.pause.visibleCrown.snapshot() != null }
                            val first = HeldFrame(0f)
                            inst.runOnMainSync {
                                assertTrue(arrival.airborne)
                                val last = checkNotNull(call.pause.visibleCrown.snapshot())
                                call.background = true
                                call.backgroundAllowed = { true }
                                exitTime.value = first
                                call.hide()
                                val exit = checkNotNull(hiding.value)
                                call.hide()
                                assertSame(exit, hiding.value)
                                assertEquals(last.points, exit.handoff?.points)
                                assertEquals(last.pad, exit.handoff?.pad)
                                assertTrue(!arrival.active && !call.closed && passesTouches())
                            }
                            val handoff = checkNotNull(hiding.value?.handoff)
                            val pixels = first.await()
                            try {
                                val matches = handoff.points.count { point ->
                                    val pixel = pixels.getPixel(point.at.x.toInt(), point.at.y.toInt())
                                    (0..2).all { shift ->
                                        fun channel(color: Int) = color shr (shift * 8) and 255
                                        kotlin.math.abs(channel(point.color) - channel(pixel)) <= 38
                                    }
                                }
                                assertTrue("First frame $entry shows $matches of 13 dots", matches >= 11)
                            } finally {
                                pixels.recycle()
                            }
                            for (time in listOf(.25f, .52f)) {
                                val frame = HeldFrame(time)
                                inst.runOnMainSync { exitTime.value = frame }
                                frame.await().recycle()
                            }
                            inst.runOnMainSync {
                                exitTime.value = null
                                hiding.value = null
                                call.surface = CallSurface.Tide
                            }
                            waitForFrame { call.pause.headCell > 0f && call.hidePanel != null }
                            assertFalse(arrival.active)
                            assertEquals(0, finishes)
                        }
                        else -> {
                            val edge = when (entry) {
                                "left" -> DockEdge.Left
                                "right" -> DockEdge.Right
                                else -> DockEdge.Bottom
                            }
                            assertEquals(edge, arrival.edge)
                            if (directRipple != null) {
                                val ripple = stage.physics.ripple
                                assertEquals("Activation wave", directRipple, ripple.elapsedSec > 0f)
                                if (directRipple) assertEquals(15f * arrival.density, ripple.amplitudePx, .01f)
                            }
                            if (entry != "left") inst.runOnMainSync {
                                emit(JSONObject().put("type", "input_audio_buffer.speech_started"))
                            }
                            waitForFrame { arrival.time > 1.25f }
                            assertTrue(arrival.airborne)
                            shot("arrival", 0)
                            waitForFrame { !arrival.active }
                            assertTrue(arrival.time >= arrival.contact)
                            assertEquals(edge, arrival.edge)
                            assertFalse(call.closed)
                            shot("landed", 0)
                        }
                    }
                    return@withAssistantStage
                }
                if (fold) {
                    verifyFold(call, stage.physics)
                    return@withAssistantStage
                }
                if (docks) {
                    verifyDocks(call, stage.physics)
                    return@withAssistantStage
                }
                if (crowns) {
                    verifyCrowns(call, emit)
                    return@withAssistantStage
                }
                val keyboard = strings.getString(R.string.voice_type)
                val posesEnabled = InstrumentationRegistry.getArguments().getString("poses") == "true"
                val pcm by lazy {
                    java.util.Base64.getEncoder().encodeToString(ByteArray(384000) {
                        if (it % 2 == 0) 0 else (60 * kotlin.math.sin(it * .035)).toInt().toByte()
                    })
                }
                fun play(id: String): JSONObject {
                    val reply = JSONObject().put("id", id)
                    val audio = JSONObject().put("type", "response.output_audio.delta")
                        .put("response_id", id).put("item_id", "item-$id").put("delta", pcm)
                    inst.runOnMainSync {
                        emit(JSONObject().put("type", "input_audio_buffer.speech_started"))
                        emit(JSONObject().put("type", "input_audio_buffer.speech_stopped"))
                        emit(JSONObject().put("type", "input_audio_buffer.committed"))
                        val config = sent.last { it.optString("type") == "session.update" }
                        val instructions = config.getJSONObject("session").getString("instructions")
                        assertTrue("The updated session must see both turns", "Что там по задачам?" in instructions &&
                            "Две задачи уже закрыты" in instructions)
                        assertFalse("The draft must stay local", "Черновик" in instructions)
                        emit(JSONObject().put("type", "response.created").put("response", reply))
                        emit(audio)
                    }
                    val endAt = SystemClock.uptimeMillis() + 3500
                    var speaking = false
                    do {
                        inst.runOnMainSync { speaking = call.audible && call.pause.target == null }
                        if (!speaking) SystemClock.sleep(32)
                    } while (!speaking && SystemClock.uptimeMillis() < endAt)
                    assertTrue("Speech for $id", speaking)
                    return reply
                }
                fun interrupt(reply: JSONObject) {
                    inst.runOnMainSync {
                        assertTrue(call.audible)
                        emit(JSONObject().put("type", "input_audio_buffer.speech_started"))
                        assertFalse(call.audible)
                        emit(JSONObject().put("type", "response.done").put("response", reply))
                        emit(JSONObject().put("type", "input_audio_buffer.speech_stopped"))
                    }
                }
                fun keyboardBounds(): Rect = Rect().also { bounds ->
                    awaitNode("keyboard") {
                        it.contentDescription?.toString() == keyboard && it.refresh() && it.isVisibleToUser
                    }.getBoundsInScreen(bounds)
                }
                val tab = requireNotNull(call.originTab)
                val old = tab.assistantDraft
                try {
                    inst.runOnMainSync {
                        tab.chat.onUserPrompt("Что там по задачам?")
                        tab.chat.onText("Собрал список. Две задачи уже закрыты, ещё три можно перенести на завтра.")
                        tab.chat.onDone(null, false)
                        tab.assistantDraft = "Черновик"
                    }
                    if (posesEnabled) {
                        inst.runOnMainSync { call.surface = CallSurface.Full }
                        shot("listen-Full", 1250)
                        inst.runOnMainSync { call.mute() }
                        shot("muted-Full", 550)
                        inst.runOnMainSync { call.mute() }
                    }
                    for (edge in listOf(DockEdge.Bottom, DockEdge.Right, DockEdge.Left)) {
                        inst.runOnMainSync {
                            call.left = edge == DockEdge.Left
                            call.surface = if (edge == DockEdge.Bottom) CallSurface.Tide else CallSurface.Pocket
                        }
                        SystemClock.sleep(700)
                        shot("listen-$edge")
                        if (edge == DockEdge.Bottom && posesEnabled) {
                            inst.runOnMainSync {
                                assertEquals(PausePose.Close, call.pause.target)
                                assertTrue(call.pause.amount > .75f)
                            }
                        }
                        if (posesEnabled) {
                            SystemClock.sleep(2130)
                        } else {
                            val idleBy = SystemClock.uptimeMillis() + 4500
                            var resting = false
                            while (!resting && SystemClock.uptimeMillis() < idleBy) {
                                inst.runOnMainSync { resting = call.pause.target != null && call.pause.amount > .75f }
                                if (!resting) SystemClock.sleep(32)
                            }
                            assertTrue("Idle pose on $edge", resting)
                        }
                        shot("rest-$edge")
                        if (posesEnabled) {
                            val poses = mutableSetOf<PausePose>()
                            var previous: PausePose? = null
                            for (i in 1 until PausePose.entries.size * 2) {
                                val pose = requireNotNull(call.pause.target)
                                assertTrue("Consecutive $pose on $edge", previous != pose)
                                inst.runOnMainSync {
                                    assertTrue("Listening in $pose on $edge", call.pause.turn > .9f)
                                }
                                if (poses.add(pose)) shot("pose-$edge-$pose")
                                if (poses.size == PausePose.entries.size) break
                                previous = pose
                                inst.runOnMainSync { call.pause.step(22f, true, false) }
                            }
                            assertEquals(PausePose.entries.toSet(), poses)
                            val reply = play("voice-$edge")
                            shot("speak-$edge")
                            inst.runOnMainSync { assertTrue(call.pause.amount < .02f) }
                            if (edge == DockEdge.Bottom) {
                                inst.runOnMainSync { call.mute() }
                                shot("muted-answer", 430)
                                inst.runOnMainSync {
                                    assertTrue("Muting input preserves playback", call.audible && call.muted)
                                    call.mute()
                                }
                            }
                            if (edge == DockEdge.Right) {
                                inst.runOnMainSync { emit(JSONObject().put("type", "response.done").put("response", reply)) }
                            } else {
                                interrupt(reply)
                            }
                            val drainBy = SystemClock.elapsedRealtime() + 10_000
                            while (call.audible && SystemClock.elapsedRealtime() < drainBy) SystemClock.sleep(20)
                            assertFalse("Playback drained on $edge", call.audible)
                            val ended = SystemClock.elapsedRealtime()
                            SystemClock.sleep(3750)
                            inst.runOnMainSync { assertNull("Early idle on $edge", call.pause.target) }
                            while (call.pause.target == null && SystemClock.elapsedRealtime() < ended + 5200) {
                                SystemClock.sleep(20)
                            }
                            inst.runOnMainSync {
                                assertNotNull("Idle after reply on $edge", call.pause.target)
                                call.mute()
                            }
                            SystemClock.sleep(1750)
                            shot("muted-$edge")
                            inst.runOnMainSync {
                                assertTrue("Profile on $edge", call.pause.turn < .02f)
                                assertTrue("Muted on $edge", call.muted && call.pause.target == null)
                                call.mute()
                            }
                        }
                        val automation = inst.deckAutomation
                        if (posesEnabled) {
                            val listeningBy = SystemClock.uptimeMillis() + 3000
                            while (call.pause.turn < .9f && !call.closed && SystemClock.uptimeMillis() < listeningBy) SystemClock.sleep(32)
                            assertTrue("Listening after unmute on $edge", !call.closed && !call.muted && call.pause.turn > .85f)
                        }
                        val x = call.pause.headX
                        val y = call.pause.headY
                        val firstTap = SystemClock.uptimeMillis()
                        repeat(2) { tap ->
                            val down = firstTap + 112L * tap
                            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                                val at = if (action == MotionEvent.ACTION_DOWN) down else down + 30L
                                SystemClock.sleep((at - SystemClock.uptimeMillis()).coerceAtLeast(0))
                                val ev = MotionEvent.obtain(down, at, action, x, y, 0)
                                ev.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                                try {
                                    check(automation.injectInputEvent(ev, false))
                                } finally {
                                    ev.recycle()
                                }
                            }
                        }
                        val openBy = SystemClock.uptimeMillis() + 3000
                        while (!call.miniDeck && !call.closed && SystemClock.uptimeMillis() < openBy) SystemClock.sleep(32)
                        assertTrue("Double tap on $edge at ($x,$y), surface=" + call.surface + ", closed=" + call.closed, call.miniDeck)
                        awaitNode("keyboard after double tap $edge") { it.contentDescription?.toString() == keyboard }
                        inst.uiAutomation.waitForIdle(400, 4000)
                        shot("chat-$edge")
                        val root = inst.deckAutomation.rootInActiveWindow
                        val more = strings.getString(R.string.files_more)
                        val tasks = strings.getString(R.string.assistant_tasks_title)
                        fun checkMini(node: AccessibilityNodeInfo?) {
                            if (node == null) return
                            assertFalse(node.isVisibleToUser && node.contentDescription?.toString() == more)
                            assertFalse(node.isVisibleToUser && node.text?.toString() == tasks && node.isClickable)
                            for (i in 0 until node.childCount) checkMini(node.getChild(i))
                        }
                        checkMini(checkNotNull(root))
                        inst.runOnMainSync { call.showActivity(R.string.petr_status_search, 3500) }
                        val activity = awaitNode("plain activity $edge") {
                            it.isVisibleToUser && it.text?.toString() == strings.getString(R.string.petr_status_search)
                        }
                        assertFalse(activity.isClickable)
                        shot("activity-$edge", 320)
                        inst.runOnMainSync { call.showActivity(0, 0) }
                        inst.runOnMainSync { assertTrue(call.miniDeck && !call.closed) }
                        if (!posesEnabled) {
                            inst.runOnMainSync {
                                val id = "turn-$edge"
                                val response = JSONObject().put("id", "reply-$edge")
                                for (event in listOf("speech_started", "speech_stopped", "committed")) {
                                    emit(JSONObject().put("type", "input_audio_buffer.$event").put("item_id", id))
                                }
                                emit(JSONObject().put("type", "response.created").put("response", response))
                                emit(JSONObject().put("type", "response.done").put("response", response))
                            }
                        }
                        if (!posesEnabled && edge == DockEdge.Bottom) {
                            inst.runOnMainSync {
                                val journal = CallJournal()
                                journal.reserve("owner")
                                journal.owner("owner", "Что в плане?")
                                journal.reserve("petr")
                                journal.spoken("petr", "Сначала созвон.")
                                journal.ended()
                                CallReceipt(runtime.agentHub, CallOrigin(tab), java.util.UUID.randomUUID().toString(), "?", journal = journal)
                                    .end("Пётр · 00:17", "Обсудили день", false)
                            }
                            val recap = awaitNode("summary in mini deck") {
                                it.isVisibleToUser && it.text?.contains("Обсудили день") == true
                            }
                            press(recap.text.toString())
                            awaitNode("dialogue in mini deck") { it.isVisibleToUser && it.text?.toString() == "Сначала созвон." }
                            shot("mini-dialogue")
                            press(strings.getString(R.string.deck_image_close))
                            awaitNode("return to mini deck") { it.isVisibleToUser && it.text?.contains("Обсудили день") == true }
                            inst.runOnMainSync {
                                assertTrue("After recap, mini=" + call.miniDeck + ", closed=" + call.closed, call.miniDeck && !call.closed)
                            }
                        }
                        if (posesEnabled) {
                            val resting = call.pause.headY
                            val before = keyboardBounds()
                            val reply = play("mini-$edge")
                            SystemClock.sleep(750)
                            shot("reply-$edge", 0)
                            assertEquals("Stable controls on $edge", before, keyboardBounds())
                            inst.runOnMainSync {
                                assertTrue("Reading during reply on $edge", call.miniDeck && call.audible)
                                assertTrue("Wave space on $edge", call.pause.headY < resting - call.pause.headCell * 3f)
                                emit(JSONObject().put("type", "input_audio_buffer.speech_started"))
                                assertTrue("Immediate interruption on $edge", !call.audible)
                            }
                            SystemClock.sleep(950)
                            shot("hearing-$edge", 0)
                            inst.runOnMainSync {
                                assertTrue("Listening again on $edge", call.hearing && call.pause.turn > .95f)
                                assertTrue("Compact again on $edge", kotlin.math.abs(call.pause.headY - resting) < call.pause.headCell * 3f)
                                emit(JSONObject().put("type", "response.done").put("response", reply))
                                emit(JSONObject().put("type", "input_audio_buffer.speech_stopped"))
                            }
                        }
                        if (posesEnabled) {
                            val partial = play("opening-$edge")
                            SystemClock.sleep(92)
                            interrupt(partial)
                            SystemClock.sleep(104)
                        }
                        val next = if (posesEnabled) play("reversal-$edge") else null
                        val key = awaitNode("active keyboard on $edge") {
                            it.contentDescription?.toString() == keyboard && it.refresh() && it.isVisibleToUser && it.isClickable
                        }
                        assertTrue("Keyboard on $edge", key.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        inst.runOnMainSync { assertTrue("Typing on $edge", call.typing && call.miniDeck) }
                        awaitNode("composer $edge") { it.isEditable && it.isFocused }
                        if (InstrumentationRegistry.getArguments().getString("snapshots") == "true") {
                            SystemClock.sleep(1050)
                        }
                        if (next != null) {
                            inst.uiAutomation.waitForIdle(400, 4000)
                            shot("ime-reply-$edge", 220)
                            interrupt(next)
                            SystemClock.sleep(640)
                        }
                        shot("ime-$edge")
                        val bounds = Rect()
                        awaitNode("draft $edge") { it.isEditable && it.isFocused }.getBoundsInScreen(bounds)
                        assertTrue("Editor has no area $edge $bounds", bounds.width() > 0 && bounds.height() > 0)
                        inst.runOnMainSync { assertTrue(call.typing && call.miniDeck) }
                        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                        val closedBy = SystemClock.uptimeMillis() + 3500
                        while (call.typing && SystemClock.uptimeMillis() < closedBy) SystemClock.sleep(40)
                        inst.runOnMainSync { assertTrue("Back leaves chat $edge", !call.typing && call.miniDeck) }
                        assertFalse("Keyboard action restored on $edge", keyboardBounds().isEmpty)
                        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                        val returnedBy = SystemClock.uptimeMillis() + 3500
                        while (call.miniDeck && SystemClock.uptimeMillis() < returnedBy) SystemClock.sleep(40)
                        inst.runOnMainSync {
                            assertEquals("Черновик", tab.assistantDraft)
                            assertTrue("Second Back on $edge, closed=${call.closed}, mini=${call.miniDeck}, surface=${call.surface}", !call.closed && !call.miniDeck)
                        }
                        SystemClock.sleep(600)
                        if (edge == DockEdge.Bottom && !posesEnabled) {
                            val mid = inst.targetContext.resources.displayMetrics.widthPixels / 2
                            val y = inst.targetContext.resources.displayMetrics.heightPixels / 3
                            fun gesture(command: String) {
                                android.os.ParcelFileDescriptor.AutoCloseInputStream(
                                    inst.deckAutomation.executeShellCommand("input $command"),
                                ).use { it.readBytes() }
                            }
                            gesture("swipe $mid $y $mid ${y + 165} 200")
                            inst.runOnMainSync { assertEquals(CallSurface.Tide, call.surface) }
                            gesture("tap $mid $y")
                            SystemClock.sleep(950)
                            inst.runOnMainSync {
                                assertEquals(CallSurface.Side, call.surface)
                                assertFalse(call.left || call.closed)
                            }
                            shot("tucked-right")
                        }
                        if (posesEnabled) {
                            inst.runOnMainSync { call.background = true }
                            swipeGooseAway(call, edge)
                            inst.runOnMainSync {
                                assertEquals("Hidden on $edge", CallSurface.Hidden, call.surface)
                                assertTrue("Touch area on $edge", passesTouches())
                                val exit = requireNotNull(hiding.value)
                                assertEquals(edge != DockEdge.Bottom, exit.side)
                                assertEquals(edge == DockEdge.Left, exit.left)
                                assertTrue("Head on $edge", exit.cell > 0)
                                assertNotNull("Neck on $edge", exit.neck)
                                assertFalse("Panel on $edge", exit.panel.isEmpty)
                                assertTrue(!call.closed && call.ending == null && finishes == 0)
                            }
                            shot("hide-$edge", 1020)
                            val by = SystemClock.uptimeMillis() + 4000
                            while (hiding.value != null && SystemClock.uptimeMillis() < by) SystemClock.sleep(50)
                            inst.runOnMainSync {
                                assertTrue(hiding.value == null && !call.closed && passesTouches())
                                assertEquals(CallSurface.Hidden, call.surface)
                            }
                        }
                    }
                    inst.runOnMainSync {
                        call.hangUp()
                        val chosen = call.ending
                        call.hangUp()
                        assertTrue(chosen != null && call.ending == chosen)
                        assertEquals(1, finishes)
                    }
                } finally {
                    inst.runOnMainSync { tab.assistantDraft = old }
                }
            }
        } finally {
            if (session.isInitialized()) inst.runOnMainSync { session.value.stop() }
            store.save(original)
        }
    }

    private fun verifyFold(call: PetrCall, physics: GooseStagePhysics) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val capture = InstrumentationRegistry.getArguments().getString("snapshots") == "true"
        fun await(name: String, condition: () -> Boolean) {
            val end = SystemClock.uptimeMillis() + 5000
            while (SystemClock.uptimeMillis() < end) {
                var ready = false
                inst.runOnMainSync { ready = condition() }
                if (ready) return
                SystemClock.sleep(15)
            }
            error("Missing $name during ${call.surface}")
        }
        inst.runOnMainSync { call.mute() }
        for (target in listOf("right", "left", "bottom")) {
            inst.runOnMainSync { call.left = target == "left"; call.surface = CallSurface.Full }
            await("full") { physics.fullFrame != null }
            shot("fold-full-$target", 480)
            val frame = requireNotNull(physics.fullFrame)
            inst.runOnMainSync { if (target == "bottom") call.toggleMiniDeck() else call.minimize() }
            await("in transit") { frame.progress in .04f.. .87f && call.pause.headCell > 0f }
            val frames = mutableListOf<Bitmap>()
            if (capture) {
                while (frame.active && frames.size < 7) frames.add(inst.deckAutomation.takeScreenshot())
            }
            await("arrival") { !frame.active && physics.initialized && call.pause.headCell < frame.cell }
            frames.forEachIndexed { index, image -> saveFrame("fold-$target-$index", image) }
            shot("fold-end-$target", 320)
            inst.runOnMainSync {
                assertTrue(call.ready && !call.closed && call.muted)
                if (target == "bottom") {
                    assertTrue(call.miniDeck)
                    assertEquals(CallSurface.Tide, call.surface)
                } else {
                    assertEquals(CallSurface.Side, call.surface)
                    assertEquals(call.left, call.pause.headX < frame.size.width / 2)
                }
            }
        }
    }

    private fun verifyDocks(call: PetrCall, physics: GooseStagePhysics) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val metrics = inst.targetContext.resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        val d = metrics.density
        fun await(name: String, condition: () -> Boolean) {
            val end = SystemClock.uptimeMillis() + 5000
            do {
                var ready = false
                inst.runOnMainSync { ready = !call.closed && condition() }
                if (ready) return
                SystemClock.sleep(12)
            } while (SystemClock.uptimeMillis() < end)
            fail("$name " + call.surface + " drag=" + physics.dragging + " flight=" + physics.flyingToDock +
                " morph=" + physics.bottomMorph.progress + " anchor=" + physics.anchorWall +
                " head=" + physics.hx + " aim=" + physics.tx + " finger=" + physics.fingerX + " width=" + w)
        }
        fun down(): Long {
            val at = SystemClock.uptimeMillis()
            touch(at, MotionEvent.ACTION_DOWN, call.pause.headX, call.pause.headY)
            return at
        }
        inst.runOnMainSync { call.mute() }
        await("initial pose") { physics.initialized && call.pause.headCell > 0f && physics.timeSec > .7f }
        for (left in listOf(false, true)) {
            val edge = if (left) "left" else "right"
            val x = if (left) .16f * w else .84f * w
            val y = .86f * h
            inst.runOnMainSync {
                call.left = left
                call.sideY = .48f
                call.surface = CallSurface.Side
            }
            await("side") { kotlin.math.abs(call.pause.headY - h * .46f) < 70f * d &&
                (call.pause.headX < w * .5f) == left && !physics.flyingToDock }
            SystemClock.sleep(350)
            val hold = down()
            touch(hold, MotionEvent.ACTION_MOVE, x, y)
            await("corner hold") { physics.dragging && kotlin.math.abs(physics.hx - x) < 3f * d }
            val wall = if (left) PerimeterWall.Left else PerimeterWall.Right
            repeat(14) {
                inst.runOnMainSync { assertEquals(wall, physics.anchorWall) }
                SystemClock.sleep(20)
            }
            shot("corner-$edge", 0)
            touch(hold, MotionEvent.ACTION_UP, x, y)
            await("stay on edge") { !physics.dragging && !physics.flyingToDock && call.surface == CallSurface.Side }
            SystemClock.sleep(260)
            val land = down()
            touch(land, MotionEvent.ACTION_MOVE, w * .51f, y)
            await("pull to bottom") { physics.dragging && physics.anchorWall == PerimeterWall.Bottom }
            touch(land, MotionEvent.ACTION_UP, w * .51f, y)
            await("landing") { physics.flyingToDock && physics.bottomMorph.progress in .18f.. .87f }
            shot("landing-$edge", 0)
            await("bottom") { call.surface == CallSurface.Tide && !physics.flyingToDock }
            shot("docked-$edge", 380)
            val lift = down()
            val liftX = call.pause.headX
            val liftY = call.pause.headY - 30f * d
            touch(lift, MotionEvent.ACTION_MOVE, liftX, liftY)
            await("lift") { physics.dragging && physics.bottomMorph.progress in .12f.. .94f }
            shot("lifting-$edge", 0)
            touch(lift, MotionEvent.ACTION_MOVE, w - 42f * d, h * .48f)
            await("detached") { physics.dragging && physics.bottomMorph.progress == 0f }
            shot("detached-$edge", 0)
            touch(lift, MotionEvent.ACTION_UP, w - 42f * d, h * .48f)
            await("returned") { call.surface == CallSurface.Side && !physics.flyingToDock && !physics.dragging }
        }
        assertFalse(call.closed)
    }

    private fun touch(start: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
        try {
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            check(InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    private fun verifyCrowns(call: PetrCall, emit: (JSONObject) -> Unit) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val crown = call.pause.crown
        val metrics = inst.targetContext.resources.displayMetrics
        fun await(label: String, condition: () -> Boolean) {
            val end = SystemClock.uptimeMillis() + 5200
            do {
                var ready = false
                inst.runOnMainSync { ready = !call.closed && condition() }
                if (ready) return
                SystemClock.sleep(32)
            } while (SystemClock.uptimeMillis() < end)
            fail("$label closed=${call.closed} hearing=${call.hearing} open=${crown.open} move=${crown.move} pose=${call.pause.target} count=${crown.count} status=${call.status}")
        }
        fun signal(on: Boolean) {
            val type = if (on) "speech_started" else "speech_stopped"
            inst.runOnMainSync { emit(JSONObject().put("type", "input_audio_buffer.$type")) }
        }
        for (edge in listOf(DockEdge.Bottom, DockEdge.Right, DockEdge.Left)) {
            inst.runOnMainSync {
                call.left = edge == DockEdge.Left
                call.surface = if (edge == DockEdge.Bottom) CallSurface.Tide else CallSurface.Pocket
            }
            SystemClock.sleep(1000)
            for (pose in PausePose.entries) for (choice in CrownMove.entries) {
                val name = "c20-$edge-$pose-$choice"
                await("$name idle") { call.pause.target != null && !call.hearing }
                inst.runOnMainSync {
                    repeat(10) { if (call.pause.target != pose) call.pause.step(22f, true, false) }
                    assertEquals(pose, call.pause.target)
                }
                await("$name rest") { call.pause.amount > .92f && call.pause.target == pose }
                if (choice == CrownMove.Taffy) shot("$name-idle", 50)
                Trace.beginSection(name)
                try {
                    inst.runOnMainSync { crown.begin(choice) }
                    signal(true)
                    await("$name open") { call.hearing && crown.open == 1f && crown.count == 13 && call.pause.amount < .025f }
                    inst.runOnMainSync {
                        assertEquals(choice, crown.move)
                        for (i in 0 until 13) {
                            assertTrue("$name x", crown.xy[i * 2] in 0f..metrics.widthPixels.toFloat())
                            assertTrue("$name y", crown.xy[i * 2 + 1] in 0f..metrics.heightPixels.toFloat())
                        }
                    }
                    if (pose == PausePose.Close) shot("$name-open", 130)
                    signal(false)
                    await("$name return") { crown.open in .32f.. .56f }
                    if (pose == PausePose.Close) shot("$name-return", 0)
                    if (pose == PausePose.Eight) {
                        signal(true)
                        await("$name reverse") { call.hearing && crown.open == 1f }
                        assertEquals(choice, crown.move)
                        signal(false)
                    }
                    await("$name home") { crown.open == 0f && crown.move == null && !call.hearing }
                } finally {
                    Trace.endSection()
                }
            }
            signal(true)
            await("Listening before mute $edge") { crown.open == 1f }
            inst.runOnMainSync { call.mute() }
            await("Muted $edge") { call.muted && crown.move == null }
            inst.runOnMainSync { call.mute() }
            signal(true)
            await("Listening before deck $edge") { crown.open == 1f }
            inst.runOnMainSync { call.toggleMiniDeck() }
            await("Mini deck $edge") { call.miniDeck && crown.move == null }
            inst.runOnMainSync { call.toggleMiniDeck() }
            await("Resumed $edge") { !call.miniDeck && crown.open == 1f }
            signal(false)
            await("Idle again $edge") { crown.move == null && call.pause.target != null }
        }
        inst.runOnMainSync { crown.begin(CrownMove.Hiccup) }
        signal(true)
        await("Before moving") { crown.open == 1f }
        for (edge in listOf(DockEdge.Bottom, DockEdge.Right, DockEdge.Left)) {
            inst.runOnMainSync {
                call.left = edge == DockEdge.Left
                call.surface = if (edge == DockEdge.Bottom) CallSurface.Tide else CallSurface.Pocket
            }
            SystemClock.sleep(950)
            await("Still listening after moving to $edge") { crown.open == 1f && crown.count == 13 }
            assertEquals(CrownMove.Hiccup, crown.move)
        }
        signal(false)
        await("Before hiding") { crown.open in .36f.. .81f }
        inst.runOnMainSync {
            call.surface = CallSurface.Hidden
            assertNull(crown.move)
            call.surface = CallSurface.Full
            assertNull(crown.move)
            call.hangUp()
        }
        assertTrue(call.closed)
    }

    private fun checkPanelTravel(exit: PetrFarewell, clock: androidx.compose.runtime.MutableState<HeldFrame?>) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val bounds = exit.panel.getBounds()
        val width = exit.viewport.width
        val depth = if (exit.left) bounds.right else width - bounds.left
        val duration = sideDuration(depth, width)
        fun frame(step: Int): Bitmap {
            if (step == 0) return checkNotNull(clock.value).await()
            val request = HeldFrame(duration * step / 4f)
            inst.runOnMainSync { clock.value = request }
            return request.await()
        }
        val start = frame(0)
        try {
            for (step in 1..4) {
                val shot = frame(step)
                try {
                    val shift = sideRetreat(width, bounds, exit.left, duration * step / 4f).shift.toInt()
                    val top = bounds.center.y.toInt()
                    val bottom = (bounds.bottom - bounds.height * .096f).toInt()
                    var ink = 0
                    var matched = 0
                    var fill = 0
                    for (y in top until bottom step 3) for (x in 0 until shot.width step 3) {
                        val from = if (step == 4) x else x - shift
                        if (from !in 0 until start.width || from < bounds.left || from > bounds.right) continue
                        val source = start.getPixel(from, y)
                        val target = shot.getPixel(x, y)
                        val original = android.graphics.Color.green(source)
                        val current = android.graphics.Color.green(target)
                        if (original < 4 && current < 4 && android.graphics.Color.alpha(target) > 240) fill++
                        if (original > 85) {
                            ink++
                            if (current > 55) matched++
                        }
                    }
                    if (step < 4) assertTrue("No panel at $step, left=${exit.left}", fill > 60)
                    if (step <= 2) assertTrue("Controls at $step, left=${exit.left}, $matched/$ink", ink > 4 && matched * 2 > ink)
                    if (step == 4) assertTrue("Panel remained, left=${exit.left}", fill < 60)
                } finally {
                    shot.recycle()
                }
            }
        } finally {
            start.recycle()
        }
    }

    @Test fun dictationReleasesTouchesImmediatelyWhenMotionIsOff() {
        val inst = InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(android.os.Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("petrLive") == "true")
        org.junit.Assume.assumeTrue(dev.omalauncher.ui.isAnimatorScaleZero(inst.targetContext))
        val region = VisTouchRegion { _, _ -> }
        val events = java.util.concurrent.LinkedBlockingQueue<Boolean>()
        withAssistantStage(region = region, onDismiss = { events.offer(it == null) }) { controller, _ ->
            SystemClock.sleep(900)
            inst.runOnMainSync {
                controller.updateVoiceInput(.5f, "Текст")
                controller.onDismissGesture()
                controller.onDismissGesture()
                controller.endVoiceInput()
            }
            assertEquals(true, events.poll(2, java.util.concurrent.TimeUnit.SECONDS))
            val insets = VoiceInteractionSession.Insets()
            assertTrue(region.applyTo(insets) && insets.touchableRegion.isEmpty)
            assertTrue(events.isEmpty())
        }
    }

    @Test fun dictationDismissReturnsForItsCrownAndYieldsToNewSession() {
        val inst = InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(android.os.Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("petrLive") == "true")
        val ending = androidx.compose.runtime.mutableStateOf<PetrFarewell?>(null)
        val finished = java.util.concurrent.LinkedBlockingQueue<Int>()
        val region = VisTouchRegion { _, _ -> }
        withAssistantStage(region = region, ending = ending, afterExit = { finished.offer(1) }) { controller, _ ->
            fun activate(edge: DockEdge) {
                inst.runOnMainSync {
                    controller.onSystemActivate(ActivationTrigger.VoiceWake)
                    controller.onDockChanged(edge, .45f)
                    controller.updateVoiceInput(.5f, "Проверка черновика")
                    ending.value = null
                }
                SystemClock.sleep(1150)
                assertEquals(PresentationMode.Listening, controller.state.value.mode)
            }
            fun close(edge: DockEdge) {
                inst.runOnMainSync {
                    if (edge == DockEdge.Bottom) controller.onOutsideTouch() else controller.onDismissGesture()
                    controller.endVoiceInput()
                    controller.updateVoiceInput(1f, "Запоздалый результат")
                }
                val deadline = SystemClock.elapsedRealtime() + 1800
                while (ending.value == null && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(35)
                val exit = checkNotNull(ending.value) { edge.toString() }
                assertEquals(edge != DockEdge.Bottom, exit.side)
                assertEquals(edge == DockEdge.Left, exit.left)
                assertTrue(exit.cell > 0f && exit.neck != null && !exit.panel.isEmpty)
                assertTrue(controller.state.value.content.liveTranscript.isEmpty())
                val insets = VoiceInteractionSession.Insets()
                assertTrue(region.applyTo(insets) && insets.touchableRegion.isEmpty)
            }
            for (mode in listOf(PresentationMode.Dialog, PresentationMode.Working, PresentationMode.Speaking,
                PresentationMode.Approval, PresentationMode.Idle, PresentationMode.Stealth)) {
                val edge = if (mode.ordinal % 2 == 0) DockEdge.Bottom else DockEdge.Left
                inst.runOnMainSync {
                    controller.onSystemActivate(ActivationTrigger.VoiceWake)
                    controller.onDockChanged(edge, .45f)
                    controller.setMode(mode)
                    ending.value = null
                }
                SystemClock.sleep(720)
                assertEquals(mode, controller.state.value.mode)
                close(edge)
            }
            activate(DockEdge.Right)
            inst.runOnMainSync { controller.onOutsideTouch() }
            SystemClock.sleep(300)
            assertTrue(controller.state.value.sideMinimized && ending.value == null)
            activate(DockEdge.Bottom)
            close(DockEdge.Bottom)
            SystemClock.sleep(320)
            for (edge in listOf(DockEdge.Bottom, DockEdge.Right, DockEdge.Left)) {
                activate(edge)
                assertTrue(finished.isEmpty())
                close(edge)
                if (InstrumentationRegistry.getArguments().getString("snapshots") == "true") {
                    SystemClock.sleep(590)
                    val crown = inst.uiAutomation.takeScreenshot()
                    SystemClock.sleep(480)
                    val peek = inst.uiAutomation.takeScreenshot()
                    saveFrame("dict-crown-$edge", crown)
                    saveFrame("dict-peek-$edge", peek)
                }
                assertEquals(1, finished.poll(5, java.util.concurrent.TimeUnit.SECONDS))
                assertTrue(finished.isEmpty())
            }
        }
    }

    @Test fun bothCrownCatchesFinishOnAllThreeEdges() {
        val inst = InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(android.os.Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("petrLive") == "true")
        val ending = androidx.compose.runtime.mutableStateOf<PetrFarewell?>(null)
        val stage = AssistantStageState()
        val finished = java.util.concurrent.LinkedBlockingQueue<Int>()
        withAssistantStage(stage = stage, ending = ending, afterExit = { ending.value = null; finished.offer(1) }) { controller, _ ->
            val display = inst.targetContext.resources.displayMetrics
            val d = display.density
            val w = display.widthPixels.toFloat()
            val h = display.heightPixels.toFloat()
            for (edge in listOf(DockEdge.Bottom, DockEdge.Right, DockEdge.Left)) {
                val side = edge != DockEdge.Bottom
                val left = edge == DockEdge.Left
                for (kind in CrownCatch.entries) {
                    inst.runOnMainSync { controller.onDockChanged(edge) }
                    SystemClock.sleep(720)
                    inst.runOnMainSync {
                        ending.value = PetrFarewell(
                            kind, side, left, androidx.compose.ui.geometry.Offset(
                                if (left) 34f * d else w - 34f * d, if (side) h * .48f else h - 144f * d,
                            ), d * 4.5f, 0f, androidx.compose.ui.graphics.Path().apply { addPath(stage.physics.clip) },
                        )
                    }
                    if (InstrumentationRegistry.getArguments().getString("snapshots") == "true") {
                        SystemClock.sleep(600)
                        val crown = inst.uiAutomation.takeScreenshot()
                        SystemClock.sleep(360)
                        val peek = inst.uiAutomation.takeScreenshot()
                        SystemClock.sleep(if (kind == CrownCatch.Head) 570 else 710)
                        val caught = inst.uiAutomation.takeScreenshot()
                        saveFrame("crown-$edge-$kind", crown)
                        saveFrame("peek-$edge-$kind", peek)
                        saveFrame("end-$edge-$kind", caught)
                    }
                    assertEquals(1, finished.poll(5, java.util.concurrent.TimeUnit.SECONDS))
                    assertTrue(ending.value == null)
                }
            }
        }
    }

    @Test fun resizeNormalDeckWhileFullKeepsTheOriginalSize() {
        val inst = InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(android.os.Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("petrLive") == "true")
        val app = inst.targetContext.applicationContext as App
        lateinit var runtime: dev.omalauncher.Runtime
        inst.runOnMainSync { runtime = app.runtime }
        org.junit.Assume.assumeFalse(runtime.bootstrap.rootfsReady)
        val activity = inst.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val original = dev.omalauncher.ui.LauncherStyle.style
        val grid = runtime.widgets.layout
        val size = grid.deckSize
        val screen = grid.screen
        val strings = activity.resources
        try {
            inst.runOnMainSync {
                if (!runtime.launcherReady) runtime.finishWelcome()
                runtime.style.update { original.with(dev.omalauncher.theme.Style.APPEARANCE, "nothing")
                    .with(dev.omalauncher.theme.Style.AGENT_DECK, "on") }
            }
            val label = strings.getString(R.string.deck_resize)
            controlBounds(label)
            shot("resize-before", 600)
            val initial = controlBounds(label).centerY()
            press(label, hold = true)
            press("−")
            SystemClock.sleep(420)
            val resized = checkNotNull(grid.deckSize)
            assertEquals(resized, dev.omalauncher.widgets.WidgetLayout(app).deckSize)
            shot("resize-steps", 580)
            inst.deckAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            SystemClock.sleep(1000)
            val smaller = controlBounds(label).centerY()
            assertTrue(smaller < initial)
            press(strings.getString(R.string.deck_expand))
            shot("resize-full", 1800)
            if (android.os.Build.VERSION.SDK_INT >= 33) inst.deckAutomation.clearCache()
            press(strings.getString(R.string.deck_collapse))
            SystemClock.sleep(880)
            if (android.os.Build.VERSION.SDK_INT >= 33) inst.deckAutomation.clearCache()
            assertEquals(smaller, controlBounds(label).centerY())
            press(label, hold = true)
            press(strings.getString(R.string.deck_reset))
            SystemClock.sleep(420)
            assertEquals(initial, controlBounds(label).centerY())
            assertTrue(grid.deckSize == null)
        } finally {
            inst.runOnMainSync {
                grid.resizeDeck(screen, size, emptyList())
                runtime.style.update { original }
                activity.finish()
            }
        }
    }

    @Test fun taskControlsOnLauncherHome() {
        val inst = InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(android.os.Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("petrLive") == "true")
        val app = inst.targetContext.applicationContext as App
        lateinit var runtime: dev.omalauncher.Runtime
        inst.runOnMainSync { runtime = app.runtime }
        org.junit.Assume.assumeFalse(runtime.bootstrap.rootfsReady)
        val activity = inst.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val original = dev.omalauncher.ui.LauncherStyle.style
        val tasks = runtime.assistantTasks
        val background = tasks.uiState.settings.backgroundEnabled
        val notifications = tasks.uiState.settings.notificationsEnabled
        val task = "Проверить доставку"
        var id = ""
        val strings = activity.resources
        fun tap(action: Int) = press(strings.getString(action))
        try {
            inst.runOnMainSync {
                if (!runtime.launcherReady) runtime.finishWelcome()
                runtime.style.update { original.with(dev.omalauncher.theme.Style.APPEARANCE, "nothing")
                    .with(dev.omalauncher.theme.Style.AGENT_DECK, "on")
                    .with(dev.omalauncher.theme.Style.NOTHING_SURFACE, "oled")
                    .with(dev.omalauncher.theme.Style.THEME_MODE, "dark") }
                id = requireNotNull(tasks.createManualTask(task, task)).taskId
            }
            shot("home-ready", 3000)
            tap(R.string.files_more)
            shot("home-menu")
            tap(R.string.assistant_tasks_title)
            controlBounds(task)
            shot("home-tasks")
            tap(R.string.assistant_tasks_settings_heading)
            if (!background) tap(R.string.assistant_tasks_background_toggle)
            val power = requireNotNull(app.getSystemService(android.os.PowerManager::class.java))
            val exempt = power.isIgnoringBatteryOptimizations(app.packageName)
            controlBounds(strings.getString(if (exempt) R.string.assistant_tasks_battery_exempt else R.string.assistant_tasks_battery_settings))
            shot("home-battery")
            if (!exempt) {
                val automation = inst.deckAutomation
                fun changeExemption(prefix: String) {
                    val pipe = automation.executeShellCommand("cmd deviceidle whitelist $prefix${app.packageName}")
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe).use { it.readBytes() }
                }
                tap(R.string.assistant_tasks_battery_settings)
                awaitNode("battery settings") { it.packageName?.toString() == "com.android.settings" }
                try {
                    changeExemption("+")
                    val back = automation.executeShellCommand("input keyevent KEYCODE_BACK")
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(back).use { it.readBytes() }
                    controlBounds(strings.getString(R.string.assistant_tasks_battery_exempt))
                } finally {
                    changeExemption("-")
                }
            }
            if (!background) tap(R.string.assistant_tasks_background_toggle)
            tap(R.string.assistant_tasks_notifications_toggle)
            inst.runOnMainSync { assertEquals("Toggle by title", !notifications, tasks.uiState.settings.notificationsEnabled) }
            tap(R.string.device_control_back)
            press(task)
            tap(R.string.deck_explain)
            controlBounds(strings.getString(R.string.trace_export))
            tap(R.string.trace_export)
            controlBounds(strings.getString(R.string.trace_explain))
            inst.deckAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            controlBounds(strings.getString(R.string.trace_export))
            tap(R.string.files_cancel)
            tap(R.string.assistant_tasks_action_pause)
            controlBounds(strings.getString(R.string.assistant_tasks_action_resume))
            inst.runOnMainSync { assertEquals(dev.omalauncher.assistant.TaskStatus.Paused, tasks.uiState.tasks[id]?.status) }
            shot("home-paused")
            tap(R.string.assistant_tasks_action_resume)
            controlBounds(strings.getString(R.string.assistant_tasks_action_pause))
            inst.runOnMainSync { assertEquals(dev.omalauncher.assistant.TaskStatus.Ready, tasks.uiState.tasks[id]?.status) }
            tap(R.string.files_more)
            controlBounds(strings.getString(R.string.assistant_tasks_action_hide_card))
            shot("home-actions")
            tap(R.string.assistant_tasks_action_hide_card)
            controlBounds(strings.getString(R.string.assistant_tasks_close_cd))
            inst.runOnMainSync { assertEquals(true, tasks.uiState.presentations[id]?.hidden) }
            tap(R.string.assistant_tasks_close_cd)
            controlBounds(strings.getString(R.string.files_more))
        } finally {
            inst.runOnMainSync {
                if (id.isNotBlank()) tasks.deleteTask(id, forgetSuppression = true)
                if (tasks.uiState.settings.backgroundEnabled != background) tasks.setBackgroundEnabled(background, runtime.linuxRunning)
                if (tasks.uiState.settings.notificationsEnabled != notifications) tasks.setNotificationsEnabled(notifications)
                runtime.style.update { original }
                activity.finish()
            }
        }
    }

    @Test fun homeDeckHasOneMenuAboveTheConversation() {
        val inst = InstrumentationRegistry.getInstrumentation()
        org.junit.Assume.assumeTrue(android.os.Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("petrLive") == "true")
        val app = inst.targetContext.applicationContext as App
        lateinit var runtime: dev.omalauncher.Runtime
        inst.runOnMainSync { runtime = app.runtime }
        val activity = inst.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val fixture = File(runtime.proot.home, ".local/share/mise/shims/agy")
        val originalStyle = dev.omalauncher.ui.LauncherStyle.style
        val simulated = !runtime.bootstrap.rootfsReady && !fixture.exists() &&
            InstrumentationRegistry.getArguments().getString("snapshots") == "true"
        val store = runtime.liveStore
        val original = store.read()
        try {
            if (simulated) {
                fixture.parentFile?.mkdirs()
                check(fixture.createNewFile())
                runtime.agents.load()
            }
            val options = listOf(
                AgentModel("gemini-4-neon", "Gemini Neon"),
                AgentModel("gemini-4-carbon", "Gemini Carbon"),
                AgentModel("gemini-helium", "Gemini Helium"),
                AgentModel("gemini-4-hydrogen", "Gemini Hydrogen"),
                AgentModel("gemini-pro-orchestrator-neon", "Orchestrator (Neon)"),
                AgentModel("gemini-pro-orchestrator", "Orchestrator (Carbon)"),
                AgentModel("claude-opus-5-5", "Claude Opus 5.5"),
                AgentModel("claude-sonnet-5-5", "Claude Sonnet 5.5"),
            )
            var starts = 0
            val hub = if (!simulated) runtime.agentHub else AgentHub(
                listOf(AgentTabSpec("agy", "AGY", "ACP", "/")),
                launcher = { spec, resume, emit ->
                    assertEquals(null, spec.call)
                    assertEquals("restored", resume)
                    starts++
                    fun telemetry(model: AgentModel, request: Long? = null) = LinkEvent.Telemetry(
                        model = model.name, modelMenu = AgentModelMenu("model", model.id, options), modelRequest = request,
                    )
                    emit(listOf(LinkEvent.Ready, telemetry(options.first())))
                    object : AgentSessionHandle {
                        override fun sendPrompt(text: String) = error("Unexpected prompt")
                        override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = false
                        override fun sendQuestionAnswer(id: String, answer: String?) = Unit
                        override fun sendCancel() = Unit
                        override fun close() = Unit
                        override fun sendModel(configId: String, value: String, request: Long): Boolean {
                            assertEquals("model", configId)
                            emit(listOf(telemetry(options.single { it.id == value }, request)))
                            return true
                        }
                    }
                },
            )
            val mode = androidx.compose.runtime.mutableStateOf(AgentDeckMode.Split)
            inst.runOnMainSync {
                val tab = requireNotNull(hub.activeTab)
                if (simulated) {
                    dev.omalauncher.ui.LauncherStyle.style = originalStyle
                        .with(dev.omalauncher.theme.Style.APPEARANCE, "nothing")
                        .with(dev.omalauncher.theme.Style.NOTHING_SURFACE, "oled")
                        .with(dev.omalauncher.theme.Style.THEME_MODE, "dark")
                    tab.sessionId = "restored"
                    tab.model = options.first().name
                    tab.usageState = dev.omalauncher.voice.UsageQuotaState.QuotaWindow(2, null, null, 0.0, 0, 0, weeklyRemainingPercent = 98)
                }
                fun turn(question: String, reply: String) {
                    tab.chat.onUserPrompt(question, model = "Gemini Helium")
                    tab.chat.onText(reply)
                    tab.chat.onDone(null, false)
                }
                turn("здарова", "Здарова! Ты чего в 5 утра не спишь? Чем займёмся?")
                turn("чё там у меня по батареи", "Сейчас 29%, не на зарядке, энергосбережение выключено. Температура 34.8 °C, здоровье good, 116 циклов.")
                turn("чё жрет", "По факту за последние 17 ч 48 мин ушло 3 874 мАч (экран горел 7 ч 43 мин, телефон почти не спал — uptime 14 ч 21 мин).")
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        Box(Modifier.fillMaxSize().padding(6.dp, 60.dp)) {
                            val height = if (mode.value == AgentDeckMode.Split) 470.dp else 780.dp
                            Box(Modifier.heightIn(max = height)) {
                                AgentDeckView(runtime, hub, runtime.glance, mode.value, { mode.value = it }, {}, null)
                            }
                        }
                    }
                }
            }
            val menu = strings.getString(R.string.files_more)
            awaitNode("deck menu") { it.contentDescription?.toString() == menu }
            val label = dev.omalauncher.ui.LauncherStyle.mascotName.uppercase()
            fun checkBadge() {
                val bounds = Rect()
                awaitNode("centred mascot name") { it.text?.toString() == label && it.isVisibleToUser }
                    .getBoundsInScreen(bounds)
                assertTrue(!bounds.isEmpty)
                assertEquals(activity.window.decorView.width / 2f, bounds.exactCenterX(), 2f)
            }
            fun checkActions(size: String) {
                val toggle = controlBounds(size)
                val more = controlBounds(menu)
                assertTrue("Size $toggle before menu $more", toggle.right <= more.left)
                assertTrue("Menu $more at end", more.centerX() > activity.window.decorView.width * .8f)
            }
            fun toggleSize() {
                val expand = strings.getString(R.string.deck_expand)
                val collapse = strings.getString(R.string.deck_collapse)
                checkActions(expand)
                press(expand)
                checkActions(collapse)
                assertEquals(AgentDeckMode.Full, mode.value)
                checkBadge()
                press(collapse)
                awaitNode("expand after collapse") { it.contentDescription?.toString() == expand }
                assertEquals(AgentDeckMode.Split, mode.value)
                checkBadge()
            }
            checkBadge()
            shot("header")
            toggleSize()
            if (simulated && original.key.isBlank()) {
                store.save(original.copy(key = "instrumentation"))
                shot("header-enabled")
                checkActions(strings.getString(R.string.deck_expand))
                if (InstrumentationRegistry.getArguments().getString("deckScroll") == "true") {
                    val view = activity.window.decorView
                    val x = view.width / 2
                    fun scroll(from: Int, to: Int) {
                        val input = inst.deckAutomation.executeShellCommand("input swipe $x $from $x $to 460")
                        android.os.ParcelFileDescriptor.AutoCloseInputStream(input).use { it.readBytes() }
                    }
                    scroll(view.height / 3, view.height * 3 / 4)
                    shot("header-start")
                    val name = controlBounds(label)
                    val first = controlBounds("здарова")
                    assertTrue("First turn $first below name $name", first.top >= name.bottom)
                    scroll(view.height * 3 / 4, view.height / 3)
                    shot("header-scroll")
                    checkBadge()
                }
            }
            if (simulated && original.key.isBlank()) toggleSize()
            if (simulated) {
                val tasks = runtime.assistantTasks
                val a = java.util.UUID.randomUUID().toString()
                val b = java.util.UUID.randomUUID().toString()
                val budget = dev.omalauncher.assistant.RunBudget()
                val done = java.util.UUID.randomUUID().toString()
                val blocked = java.util.UUID.randomUUID().toString()
                val display = InstrumentationRegistry.getArguments().getString("petrTaskScreens") == "true"
                val host = runtime.deviceControl
                val client = dev.omalauncher.system.devicecontrol.taskDeviceClient(b)
                fun invoke(tool: String, args: JSONObject) = kotlinx.coroutines.runBlocking {
                    val request = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call")
                        .put("params", JSONObject().put("name", tool).put("arguments", args))
                    val output = dev.omalauncher.linux.PhoneBridge.handleDeviceMcp(host, listOf(client, "0", request.toString()))
                    requireNotNull(callDeviceResult(1, output.text)) {
                        val reply = JSONObject(output.text.substringAfter('\n'))
                        val body = reply.optJSONObject("result")?.optJSONArray("content")?.optJSONObject(0)?.optString("text")
                        val status = body?.let { JSONObject(it).optString("status") }
                        "$tool unavailable " + (status ?: reply.optJSONObject("error")?.optString("message")?.take(100))
                    }
                }
                try {
                    inst.runOnMainSync {
                        requireNotNull(tasks.beginCallTask(a, "Проверить маршрут до дома", "agy", budget))
                        requireNotNull(tasks.beginCallTask(b, "Собрать список на завтра", "codex", budget))
                    }
                    if (display) {
                        val args = JSONObject().put("goal", "Open Settings").put("mode", "virtual")
                        val sid = invoke("device_start", args).getString("session_id")
                        val target = JSONObject().put("session_id", sid).put("app", "com.android.settings")
                        assertEquals("ok", invoke("device_open", target).optString("status"))
                        assertEquals(b, host.sessionsState.value.actionTarget(sid)?.taskId)
                    }
                    fun openTasks(count: Int) {
                        press(menu)
                        val label = strings.getString(R.string.assistant_tasks_title)
                        val item = awaitNode("running tasks in menu: $count") {
                            it.isVisibleToUser && it.text?.contains(label) == true
                        }
                        val line = Rect().also { item.getBoundsInScreen(it) }
                        awaitNode("task count $count") {
                            it.isVisibleToUser && it.text?.contains(count.toString()) == true &&
                                Rect().also { box -> it.getBoundsInScreen(box) }.centerY() in line.top..line.bottom
                        }
                        press(item.text.toString())
                    }
                    shot("running")
                    val menuY = controlBounds(menu).centerY()
                    val closeTasks = strings.getString(R.string.assistant_tasks_close_cd)
                    val back = strings.getString(R.string.device_control_back)
                    val settings = strings.getString(R.string.assistant_tasks_settings_heading)
                    val stop = strings.getString(R.string.device_control_stop)
                    fun checkPage(backLabel: String) {
                        val button = controlBounds(backLabel)
                        assertTrue("Header $button below menu $menuY", button.centerY() <= menuY + button.height() / 2)
                        fun checkHidden(node: AccessibilityNodeInfo?) {
                            if (node == null) return
                            assertFalse(node.isVisibleToUser && (node.contentDescription?.toString() == menu || node.text?.toString() == label))
                            for (i in 0 until node.childCount) checkHidden(node.getChild(i))
                        }
                        checkHidden(inst.deckAutomation.rootInActiveWindow)
                    }
                    openTasks(2)
                    checkPage(closeTasks)
                    inst.runOnMainSync {
                        val completed = requireNotNull(tasks.beginCallTask(done, "Доставка куртки", "agy", budget))
                        val pending = requireNotNull(tasks.beginCallTask(blocked, "Часы работы мастерской", "agy", budget))
                        tasks.updateCallTask(completed, "Доставка куртки", dev.omalauncher.assistant.TaskStatus.Completed,
                            2, finding = "Продавец подтвердил отправку.")
                        tasks.updateCallTask(pending, "Часы работы мастерской", dev.omalauncher.assistant.TaskStatus.Blocked,
                            1, blocker = "Не удалось подтвердить часы работы.")
                    }
                    awaitNode("blocked preview") { it.isVisibleToUser && it.text?.contains("Не удалось подтвердить") == true }
                    awaitNode("result preview") { it.isVisibleToUser && it.text?.contains("Продавец подтвердил") == true }
                    shot("running-sheet")
                    press("Доставка куртки")
                    controlBounds(strings.getString(R.string.assistant_tasks_action_delete))
                    inst.runOnMainSync { assertTrue(tasks.uiState.presentations[done]?.seen == true) }
                    press(back)
                    press(settings)
                    awaitNode("settings page") { it.text?.toString() == strings.getString(R.string.assistant_tasks_background_toggle) }
                    shot("task-settings")
                    press(back)
                    press("Часы работы мастерской")
                    awaitNode("details") { it.isVisibleToUser && it.text?.toString() == strings.getString(R.string.assistant_tasks_action_pause) }
                    shot("task-blocked")
                    inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                    controlBounds(closeTasks)
                    inst.runOnMainSync {
                        tasks.deleteTask(done, forgetSuppression = true)
                        tasks.deleteTask(blocked, forgetSuppression = true)
                    }
                    if (display) {
                        val watch = strings.getString(R.string.device_control_notif_watch)
                        val node = awaitNode("watch task") { it.contentDescription?.startsWith(watch) == true && it.isVisibleToUser }
                        press(node.contentDescription.toString())
                        awaitNode("viewer stop") { it.contentDescription?.toString() == stop }
                        shot("running-viewer")
                        press(stop)
                    } else {
                        press("Собрать список на завтра")
                        controlBounds(stop)
                        shot("task-details")
                        press(stop)
                    }
                    awaitNode("one remaining") { it.text?.toString() == "Проверить маршрут до дома" && it.isVisibleToUser }
                    inst.waitForIdleSync()
                    inst.runOnMainSync {
                        val active = tasks.uiState.runs.filter { it.taskId in setOf(a, b) && it.isActive }
                        assertEquals(1, active.size)
                        assertEquals(a, active.single().taskId)
                    }
                    shot("running-one")
                    press(closeTasks)
                    checkBadge()
                    press(strings.getString(R.string.deck_expand))
                    openTasks(1)
                    checkPage(closeTasks)
                    shot("running-full")
                    press(closeTasks)
                    press(strings.getString(R.string.deck_collapse))
                    if (InstrumentationRegistry.getArguments().getString("petrExport") == "true") {
                        val trace = CallDiagnostics()
                        trace.record(0, "start", 0, 0, 0, 0, false, false, CallSurface.Tide)
                        trace.record(700, "played", 1, 1, 0, 25, false, false, CallSurface.Side)
                        trace.record(1200, "end", 1, 1, 0, 525, false, false, CallSurface.Side)
                        kotlinx.coroutines.runBlocking {
                            trace.finish(app.noBackupFilesDir, "test-local", dev.omalauncher.BuildConfig.VERSION_CODE,
                                android.os.Build.VERSION.SDK_INT).join()
                        }
                    }
                    inst.runOnMainSync {
                        val tab = requireNotNull(hub.activeTab)
                        val log = CallJournal()
                        log.reserve("u")
                        log.owner("u", "Как быстрее добраться домой?")
                        log.reserve("p")
                        log.action("search", "Проверил маршрут до дома")
                        log.spoken("p", "Пешком через парк. На автобусе сейчас дольше из-за пробок.")
                        log.ended()
                        log.action("after", "В пути 17 минут.")
                        CallReceipt(hub, CallOrigin(tab), "test-local", "?", journal = log)
                            .end("Гусь Пётр · 00:45", "Маршрут проверен", false)
                    }
                    val card = awaitNode("call recap") { it.isVisibleToUser && it.text?.contains("Маршрут проверен") == true }
                    val recap = card.text.toString()
                    val originalY = controlBounds(recap).centerY()
                    press(recap)
                    awaitNode("late result in call chat") { it.isVisibleToUser && it.text?.toString() == "В пути 17 минут." }
                    checkPage(strings.getString(R.string.deck_image_close))
                    assertTrue(controlBounds("Проверил маршрут до дома").top < controlBounds(strings.getString(R.string.petr_call_ended)).top)
                    assertTrue(controlBounds("В пути 17 минут.").top > controlBounds(strings.getString(R.string.petr_call_ended)).top)
                    shot("call-chat")
                    press(strings.getString(R.string.petr_export_title))
                    val include = strings.getString(R.string.petr_export_include)
                    controlBounds(include)
                    shot("diagnostics")
                    if (InstrumentationRegistry.getArguments().getString("petrExport") == "true") {
                        if (InstrumentationRegistry.getArguments().getString("petrInclude") == "true") press(include)
                        press(strings.getString(R.string.assistant_tasks_action_save))
                        val save = awaitNode("document picker") {
                            it.isVisibleToUser && it.viewIdResourceName == "android:id/button1" && it.isEnabled
                        }
                        assertTrue(save.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    } else {
                        press(strings.getString(R.string.files_cancel))
                    }
                    controlBounds(strings.getString(R.string.deck_image_close))
                    inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                    assertEquals(originalY.toFloat(), controlBounds(recap).exactCenterY(), 2f)
                    checkBadge()
                } finally {
                    if (display) kotlinx.coroutines.runBlocking { host.handleMcpClose(client) }
                    inst.runOnMainSync {
                        tasks.deleteTask(a, forgetSuppression = true)
                        tasks.deleteTask(b, forgetSuppression = true)
                        tasks.deleteTask(done, forgetSuppression = true)
                        tasks.deleteTask(blocked, forgetSuppression = true)
                    }
                }
            }
            press(menu)
            for (resource in listOf(R.string.assistant_tasks_title, R.string.deck_limits_title, R.string.deck_smartspace_title)) {
                awaitNode("menu item $resource") { it.text?.contains(strings.getString(resource)) == true }
            }
            shot("menu")
            if (simulated) {
                val modelLabel = strings.getString(R.string.deck_session_model)
                fun tapText(text: String) {
                    val bounds = Rect()
                    awaitNode(text) { it.text?.contains(text) == true && it.isVisibleToUser }.getBoundsInScreen(bounds)
                    val tap = inst.deckAutomation.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}")
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(tap).use { it.readBytes() }
                }
                inst.runOnMainSync { assertEquals(0, starts) }
                tapText(modelLabel)
                awaitNode("model options") { it.text?.toString() == options[2].name }
                shot("models")
                tapText(options[2].name)
                awaitNode("menu after choice") { it.contentDescription?.toString() == menu }
                inst.runOnMainSync {
                    val tab = requireNotNull(hub.activeTab)
                    assertEquals(options[2].name, tab.model)
                    assertEquals(null, tab.modelChange)
                    assertEquals("restored", tab.sessionId)
                    assertEquals(1, starts)
                }
                press(menu)
                awaitNode("confirmed model") { it.text?.contains(options[2].name) == true }
                tapText(strings.getString(R.string.deck_limits_title))
                val picker = awaitNode("model picker in usage") { node ->
                    node.isVisibleToUser && node.actionList.any {
                        it.id == AccessibilityNodeInfo.ACTION_CLICK && it.label?.toString() == modelLabel
                    }
                }
                assertTrue(picker.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitNode("other options in usage") { it.text?.toString() == options[1].name }
                inst.runOnMainSync { hub.closeAll() }
            }
        } finally {
            if (simulated) {
                inst.runOnMainSync { dev.omalauncher.ui.LauncherStyle.style = originalStyle }
                if (original.key.isBlank()) store.save(original)
                fixture.delete()
                runtime.agents.load()
            }
            inst.runOnMainSync { activity.finish() }
        }
    }

    private fun awaitNode(name: String, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val automation = InstrumentationRegistry.getInstrumentation().deckAutomation
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null || match(node)) return node
            for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
            return null
        }
        val end = SystemClock.uptimeMillis() + 20000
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
        val undo = strings.getString(R.string.editor_key_undo)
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
        val send = strings.getString(R.string.voice_send)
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
        fun button(label: Int) = findNode { it.contentDescription?.toString() == strings.getString(label) }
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
            error("Missing " + strings.getString(label))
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
                        while (findNode { it.text?.toString() == strings.getString(R.string.settings_title) } == null) {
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
            if (!it.refresh() || !it.isVisibleToUser) return@awaitNode false
            val next = Rect().also(it::getBoundsInScreen)
            val stable = bounds == next && !next.isEmpty
            bounds = next
            stable
        }
        return bounds
    }

    private fun press(label: String, hold: Boolean = false) {
        val automation = InstrumentationRegistry.getInstrumentation().deckAutomation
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
            press(strings.getString(R.string.deck_action_stop_speak))
            inst.uiAutomation.waitForIdle(400, 4000)
            press(strings.getString(R.string.voice_send))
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
        val stop = strings.getString(R.string.deck_action_stop_speak)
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
                    automation.waitForIdle(400, 4000)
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
                        val stoppedBy = SystemClock.uptimeMillis() + 500
                        while (speaker.speaking && SystemClock.uptimeMillis() < stoppedBy) SystemClock.sleep(16)
                        inst.runOnMainSync {
                            assertTrue("Still reading while pressed on $edge at $bounds", !speaker.speaking && speaker.readout == null)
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
        val speak = strings.getString(R.string.deck_action_speak)
        val stop = strings.getString(R.string.deck_action_stop_speak)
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
        val close = strings.getString(R.string.deck_image_close)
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

    @Test fun listeningAndWorkShareTheCallExpressionsInEveryPocket() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val stage = AssistantStageState()
        val face = stage.physics.face
        fun await(emotion: GooseEmotion, condition: () -> Boolean) {
            val until = SystemClock.uptimeMillis() + 5000
            do {
                var ready = false
                inst.runOnMainSync { ready = face.emotion == emotion && condition() }
                if (ready) return
                SystemClock.sleep(24)
            } while (SystemClock.uptimeMillis() < until)
            fail("Expected $emotion, got " + face.emotion)
        }
        withAssistantStage(stage = stage) { controller, _ ->
            for (edge in listOf(DockEdge.Bottom, DockEdge.Right, DockEdge.Left)) {
                inst.runOnMainSync {
                    controller.setMode(PresentationMode.Dialog)
                    controller.onSystemActivate(ActivationTrigger.VoiceWake)
                    controller.onDockChanged(edge, .5f)
                    controller.updateVoiceInput(0f, "")
                }
                await(GooseEmotion.Listen) { face.turn > .95f }
                shot("assistant-idle-$edge", 2550)
                inst.runOnMainSync { controller.updateVoiceInput(.75f, "") }
                await(GooseEmotion.Listen) { face.listeningNod > .25f }
                shot("assistant-heard-$edge", 650)
                inst.runOnMainSync { controller.updateVoiceInput(.62f, "Покажи список задач") }
                shot("assistant-words-$edge", 520)
                inst.runOnMainSync {
                    controller.endVoiceInput()
                    controller.setMode(PresentationMode.Working)
                }
                await(GooseEmotion.Work) { face.turn < .06f }
                shot("assistant-work-$edge", 280)
                inst.runOnMainSync { controller.setMode(PresentationMode.Approval) }
                await(GooseEmotion.Suspicious) { face.tilt > .18f }
            }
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
