package dev.omalauncher.digitalassistant.vis

import android.Manifest
import android.app.assist.AssistStructure
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import androidx.core.view.doOnPreDraw
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.voice.VoiceInteractionSession
import android.view.RoundedCorner
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.omalauncher.App
import dev.omalauncher.R
import dev.omalauncher.digitalassistant.bridge.AssistantAgentBridge
import dev.omalauncher.digitalassistant.physics.ScreenCornerRadii
import dev.omalauncher.digitalassistant.state.ActivationTrigger
import dev.omalauncher.digitalassistant.ui.GooseAssistantStage
import dev.omalauncher.digitalassistant.ui.AssistantDeckScreen
import dev.omalauncher.system.hasPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import dev.omalauncher.digitalassistant.state.DeckStage
import dev.omalauncher.digitalassistant.ui.AssistantStageState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.LocalNothingSurfaceColors
import androidx.compose.material3.MaterialTheme
import dev.omalauncher.voice.WakeHandoff
import dev.omalauncher.voice.WakeListening
import dev.omalauncher.voice.voiceUnlocked

internal class OmalauncherVoiceInteractionSession(
    private val service: OmalauncherVoiceInteractionSessionService,
) : VoiceInteractionSession(service) {
    private val runtime get() = (context.applicationContext as App).runtime
    private val controller get() = runtime.digitalAssistant
    private val mainHandler = Handler(Looper.getMainLooper())
    private val screenContext = ScreenContextCapture()
    private val touchRegion = VisTouchRegion(::onTouchRegionChanged)
    private var composeHost: VisComposeHost? = null
    private var bridge: AssistantAgentBridge? = null

    private var windowShown = false
    private var closing = false
    private var shownAtUptimeMs = 0L
    private var launchSeq = 0L
    private var screenOffRegistered = false
    private var stopWatchingActivities: (() -> Unit)? = null
    private val wakeReceiver: (WakeHandoff) -> Unit = { handleWake(it, false) }
    private var wakeOnly = false
    private var focusedActivity: ActivityId? = null

    init {
        setTheme(R.style.Theme_Omalauncher_AssistantWindow)
    }

    private val screenOffReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) {
                    cleanupActiveResources()
                    hide()
                }
            }
        }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            context,
            screenOffReceiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        screenOffRegistered = true
        bridge = AssistantAgentBridge(
            context = service,
            runtime = runtime,
            controller = controller,
            screenContext = screenContext,
            dictationFor = { stageState.history(it).dictation },
            onRequestRecapture = { deckActivity == null && OmalauncherVoiceInteractionService.current()?.requestRecaptureScreenContext() == true },
        )
    }

    override fun onCreateContentView(): View {
        val hostContext = runCatching { window.context }.getOrDefault(context)
        val decor = hostWindow()?.decorView
        val host = composeHost ?: VisComposeHost(hostContext).also { composeHost = it }
        val activeBridge = bridge ?: AssistantAgentBridge(
            context = service,
            runtime = runtime,
            controller = controller,
            screenContext = screenContext,
            dictationFor = { stageState.history(it).dictation },
            onRequestRecapture = { deckActivity == null && OmalauncherVoiceInteractionService.current()?.requestRecaptureScreenContext() == true },
        ).also { bridge = it }

        decor?.viewTreeObserver?.addOnWindowFocusChangeListener { host.requestLayout() }
        return host.createView(decorView = decor) {
            if (deckActivity != null) return@createView
            val state = controller.state.collectAsState().value
            if (!state.visible) return@createView
            if (state.dismissRequested && activeBridge.locked) {
                LaunchedEffect(Unit) { hide() }
                return@createView
            }
            if (activeBridge.locked && !state.sideMinimized) {
                UnlockContent(activeBridge, Modifier.onSizeChanged { touchRegion.expandFullScreen(it.width, it.height, false) }) { hide() }
            } else {
                androidx.compose.runtime.LaunchedEffect(state.sideMinimized, state.dismissRequested) {
                    if (state.sideMinimized || state.dismissRequested) {
                        activeBridge.stopListening()
                        activeBridge.revoke()
                    }
                }
                androidx.compose.runtime.key(stageState) { AssistantContent(activeBridge) }
            }
        }
    }

    @Composable
    private fun UnlockContent(activeBridge: AssistantAgentBridge, modifier: Modifier, dismiss: () -> Unit) {
        Box(modifier.fillMaxSize().clickable { dismiss() }, contentAlignment = Alignment.BottomCenter) {
            Column(Modifier.fillMaxWidth().background(LocalNothingSurfaceColors.current.deckFill).navigationBarsPadding().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val hint = when {
                    activeBridge.prompt.isNotEmpty() -> stringResource(R.string.edge_prompt) + " · " + activeBridge.prompt
                    activeBridge.isListening -> stringResource(R.string.edge_live)
                    else -> activeBridge.denial ?: stringResource(R.string.edge_owner)
                }
                BasicText(hint, style = Mono.copy(color = MaterialTheme.colorScheme.onSurface))
                if (activeBridge.isListening) {
                    if (activeBridge.prompt.isEmpty()) {
                        BasicText(
                            stringResource(R.string.voice_send),
                            Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { activeBridge.finishListening() }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            style = Mono.copy(color = LocalNothingSurfaceColors.current.signal),
                        )
                    }
                    BasicText(
                        stringResource(R.string.voice_stop),
                        Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { activeBridge.stopListening() }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        style = Mono.copy(color = LocalNothingSurfaceColors.current.signal),
                    )
                } else {
                    BasicText(stringResource(R.string.edge_wake_start), Modifier.clickable { activeBridge.startVoiceCapture() }.padding(10.dp),
                        style = Mono.copy(color = LocalNothingSurfaceColors.current.signal))
                    BasicText(stringResource(R.string.edge_access), Modifier.clickable { activeBridge.requestManual() }.padding(10.dp),
                        style = Mono.copy(color = LocalNothingSurfaceColors.current.signal))
                }
            }
        }
    }

    private var stageState by mutableStateOf(AssistantStageState())
    private var deckActivity by mutableStateOf<AssistantDeckActivity?>(null)
    private val deckRequest = DeckLaunch()
    private val expireRequest = Runnable { cancelDeckRequest() }

    private fun openDeck() {
        val service = OmalauncherVoiceInteractionService.current() ?: return
        if (!windowShown || closing || deckActivity != null ||
            !context.voiceUnlocked() || bridge?.locked != false || !context.hasOtherHome()) return
        val id = deckRequest.begin(controller.state.value) ?: return
        service.deckSession = this
        mainHandler.postDelayed(expireRequest, 3000L)
        val intent = Intent(context, AssistantDeckActivity::class.java)
            .putExtra(AssistantDeckActivity.EXTRA_LAUNCH, id)
            .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        runCatching { startAssistantActivity(intent) }.onFailure { cancelDeckRequest() }
    }

    private fun cancelDeckRequest() {
        mainHandler.removeCallbacks(expireRequest)
        deckRequest.cancel()
        val service = OmalauncherVoiceInteractionService.current()
        if (service?.deckSession === this) service.deckSession = null
    }

    internal fun attachDeck(activity: AssistantDeckActivity, id: String?): Boolean {
        if (deckActivity != null || !deckRequest.consume(id, controller.state.value)) return false
        cancelDeckRequest()
        if (!windowShown || closing || !context.voiceUnlocked() || bridge?.locked != false || !context.hasOtherHome()) return false
        controller.expandDeck(otherHome = true)
        if (controller.state.value.deck != DeckStage.Opening) return false
        stopWatchingActivities?.invoke()
        stopWatchingActivities = null
        deckActivity = activity
        if (controller.state.value.inputRequested) activity.keepKeyboardOpen()
        touchRegion.clear()
        updateSideGestureExclusion(null)
        activity.onFirstFrame(hostWindow()?.decorView) {
            if (deckActivity === activity) hide()
        }
        return true
    }

    internal fun deckStopped(activity: AssistantDeckActivity) {
        if (runtime.agentHub.activeTab?.assistantPick == null) closeDeck(activity)
    }

    internal fun closeDeck(activity: AssistantDeckActivity) {
        if (deckActivity !== activity) return
        val wasShown = windowShown
        cleanupActiveResources()
        if (wasShown) hide()
    }

    @Composable
    internal fun DeckContent(activity: AssistantDeckActivity) {
        val state = controller.state.collectAsState().value
        if (deckActivity !== activity) return
        val activeBridge = bridge
        if (!state.visible || state.dismissRequested || activeBridge == null || !context.voiceUnlocked() ||
            state.deck == DeckStage.Compact
        ) {
            LaunchedEffect(activity) { closeDeck(activity) }
        } else if (activeBridge.locked) {
            UnlockContent(activeBridge, Modifier.background(LocalNothingSurfaceColors.current.backdrop.copy(alpha = 1f))) { closeDeck(activity) }
        } else {
            AssistantDeckScreen(runtime, controller, stageState, activeBridge, activity.editorReady)
        }
    }

    @Composable
    private fun AssistantContent(activeBridge: AssistantAgentBridge) {
        GooseAssistantStage(
            controller = controller,
            runtime = runtime,
            touchRegion = touchRegion,
            cornerRadiiProvider = ::currentCornerRadii,
            onConnectKeyboard = { if (deckActivity == null) setKeyboardFocus(it) },
            onHideKeyboard = ::hideKeyboard,
            onUpdateSideExclusion = ::updateSideGestureExclusion,
            onAskPrompt = activeBridge::submitEditor,
            onStartListening = activeBridge::startVoiceCapture,
            onStopAction = activeBridge::stopActiveTurn,
            onStopListening = { activeBridge.stopListening() },
            onFinishListening = activeBridge::finishListening,
            onEditListening = activeBridge::editListening,
            onSaveListening = activeBridge::saveListening,
            onApprove = activeBridge::answerApproval,
            onChoiceSelected = activeBridge::selectChoice,
            onSendQueuedNow = activeBridge::sendQueuedNow,
            onRemoveQueued = activeBridge::removeQueued,
            onResumeQueue = activeBridge::resumeQueue,
            onOpenSettings = { if (activeBridge.openAssistantOrAgentSettings()) hide() },
            onDismissOverlay = {
                if (controller.state.value.dismissal?.byGesture != false && runtime.deviceControl.sessionsState.value.hasActiveSession) {
                    controller.screenGooseDismissed.value = true
                }
                hide()
            },
            stageState = stageState,
            onOpenDeck = ::openDeck,
        )
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        setUiEnabled(deckActivity == null)
        if (deckActivity != null) return
        if (args?.getBoolean(OmalauncherVoiceInteractionService.EXTRA_LAUNCHER_SCREENS) == true) return
        val isRecapture = args?.getBoolean(VisSessionLifecyclePolicy.EXTRA_RECAPTURE_CONTEXT, false) == true
        if (!isRecapture && windowShown && controller.state.value.preserveInteraction) return
        if (!isRecapture && bridge?.isListening != true && args?.containsKey(WakeListening.EXTRA) != true) {
            dev.omalauncher.voice.asrTiming("show")
            bridge?.revoke()
            dev.omalauncher.voice.AssistantAsr.prepare(context)
        }
        if (!context.voiceUnlocked() || bridge?.locked == true) {
            screenContext.clear()
            return
        }
        if (!isRecapture) {
            closing = false
            launchSeq++
            val currentLaunch = launchSeq
            screenContext.beginActivation(currentLaunch)
            mainHandler.postDelayed(
                { screenContext.checkWatchdog(currentLaunch) },
                ScreenContextCapture.LAUNCH_DEADLINE_MS,
            )
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        if (deckActivity != null) {
            if (!context.voiceUnlocked()) cleanupActiveResources()
            hide()
            return
        }
        val launcherScreens = args?.getBoolean(OmalauncherVoiceInteractionService.EXTRA_LAUNCHER_SCREENS) == true
        if (launcherScreens) {
            if (windowShown && controller.windowDrawn.value) return
            if (controller.screenGooseDismissed.value || !context.voiceUnlocked() || runtime.deviceControl.viewerVisible.value ||
                !runtime.deviceControl.sessionsState.value.hasActiveSession
            ) {
                hide()
                return
            }
            if (windowShown) {
                watchFirstFrame()
                composeHost?.requestLayout()
                return
            }
            screenContext.clear()
            wakeOnly = false
            controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        }
        val id = args?.getLong(WakeListening.EXTRA, 0L) ?: 0L
        val request = WakeListening.pending
        if (!context.voiceUnlocked() || id != 0L && (request?.id != id || !request.current())) {
            if (request != null && request.id == id) WakeListening.cancel(request)
            if (!context.voiceUnlocked()) android.widget.Toast.makeText(context, R.string.edge_unlock, android.widget.Toast.LENGTH_LONG).show()
            if (!windowShown) hide()
            return
        }
        val fresh = !windowShown
        configureHostWindow()
        val isRecapture = args?.getBoolean(VisSessionLifecyclePolicy.EXTRA_RECAPTURE_CONTEXT, false) == true
        val preserve = !fresh && controller.state.value.preserveInteraction
        if (VisSessionLifecyclePolicy.startsRuntime(launcherScreens, isRecapture, fresh, preserve)) runtime.start()
        windowShown = true
        closing = false
        shownAtUptimeMs = SystemClock.uptimeMillis()
        watchActivityChanges()
        if (!launcherScreens && !preserve) screenContext.onSurfaceShown(launchSeq)
        composeHost?.onShow()
        watchFirstFrame()
        bridge?.attach()

        WakeListening.visible = wakeReceiver
        if (preserve && !isRecapture) {
            if (id != 0L && request != null) WakeListening.cancel(request)
            controller.onSystemActivate(ActivationTrigger.SystemAssist)
        } else if (id != 0L && request != null) {
            handleWake(request, fresh)
        } else if (!launcherScreens && !isRecapture && bridge?.isListening != true) {
            wakeOnly = false
            val micGranted = context.hasPermission(Manifest.permission.RECORD_AUDIO)
            controller.onSystemActivate(
                trigger = ActivationTrigger.SystemAssist,
                micAvailable = micGranted,
            )
            if (micGranted || bridge?.locked == true) {
                bridge?.startVoiceCapture()
            }
        }
        composeHost?.requestLayout()
    }

    private fun watchFirstFrame() {
        hostWindow()?.decorView?.doOnPreDraw { view ->
            if (windowShown && !closing && view.isShown) {
                if (controller.state.value.launcherDock) android.util.Log.i("ScreenGoose", "Window ready")
                controller.windowDrawn.value = true
            }
        }
    }

    private fun handleWake(request: WakeHandoff, fresh: Boolean) {
        val active = bridge
        if (active == null || closing || !windowShown || !request.current()) {
            WakeListening.cancel(request)
            return
        }
        if (!request.canAttach) return
        val previous = controller.state.value
        if (previous.preserveInteraction) {
            WakeListening.cancel(request)
            return
        }
        wakeOnly = fresh
        active.fromWake(request) {
            if (windowShown && !closing) {
                if (wakeOnly) hide() else if (previous.sideMinimized) controller.onOutsideTouch()
            }
        }
        composeHost?.requestLayout()
    }

    override fun onHandleAssist(state: AssistState) {
        super.onHandleAssist(state)
        if (deckActivity != null) return
        if (state.isFocused) focusedActivity = state.activityId
        if (bridge?.acceptsContext != true || !controller.state.value.prefs.attachScreenContext) return
        val pkg = state.assistData?.getString("package") ?: state.assistStructure?.activityComponent?.packageName
        val title = state.assistStructure?.takeIf { it.windowNodeCount > 0 }?.getWindowNodeAt(0)?.title?.toString()
        val webUri = state.assistContent?.webUri?.toString()
        val snippet = extractAssistTextSnippet(state.assistStructure)
        screenContext.onAssistData(
            packageName = pkg,
            title = title,
            webUri = webUri,
            textSnippet = snippet,
        )
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        super.onHandleScreenshot(screenshot)
        if (deckActivity != null) return
        if (bridge?.acceptsContext != true || !controller.state.value.prefs.attachScreenContext) return
        screenContext.onScreenshot(screenshot)
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (runtime.deviceControl.viewerVisible.value) {
            outInsets.contentInsets.setEmpty()
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            outInsets.touchableRegion.setEmpty()
        } else {
            touchRegion.applyTo(outInsets, currentBackEdges())
        }
    }

    private fun watchActivityChanges() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2 || stopWatchingActivities != null) return
        val callback = object : VisibleActivityCallback {
            override fun onInvisible(activityId: ActivityId) {
                val focused = activityId == focusedActivity
                if (focused) focusedActivity = null
                if (!VisSessionLifecyclePolicy.shouldHandleInvisible(
                        focused, runtime.deviceControl.sessionsState.value.hasActiveSession,
                    )
                ) {
                    if (focusedActivity == null) screenContext.clear()
                    return
                }
                handleSystemNavigation()
            }
        }
        registerVisibleActivityCallback(context.mainExecutor, callback)
        stopWatchingActivities = { unregisterVisibleActivityCallback(callback) }
    }

    private fun handleSystemNavigation() {
        if (!windowShown || closing || deckActivity != null || runtime.deviceControl.viewerVisible.value) return
        cancelDeckRequest()
        val state = controller.state.value
        if (!state.visible || state.dismissRequested) return
        screenContext.clear()
        if (state.isSideDocked && runtime.deviceControl.sessionsState.value.hasActiveSession) {
            controller.onOutsideTouch()
        } else controller.onSystemNavigation()
        bridge?.stopListening()
        bridge?.revoke()
        if (state.inputRequested) hideKeyboard()
    }

    override fun onCloseSystemDialogs() {
        val handle = VisSessionLifecyclePolicy.shouldHandleCloseDialogs(
            windowShown = windowShown,
            closing = closing,
            nowUptimeMs = SystemClock.uptimeMillis(),
            shownAtUptimeMs = shownAtUptimeMs,
        )
        if (handle) handleSystemNavigation()
    }

    override fun onTaskStarted(intent: Intent, taskId: Int) = handleSystemNavigation()

    override fun onTaskFinished(intent: Intent, taskId: Int) = handleSystemNavigation()

    override fun onBackPressed() {
        val dispatcher = deckActivity?.onBackPressedDispatcher ?: composeHost?.onBackPressedDispatcher
        if (dispatcher != null && dispatcher.hasEnabledCallbacks()) {
            dispatcher.onBackPressed()
        } else {
            handleSystemNavigation()
        }
    }

    override fun onHide() {
        if (deckActivity == null) {
            cleanupActiveResources()
        } else {
            windowShown = false
            deckActivity?.onPanelClosed()
            composeHost?.onHide()
            focusedActivity = null
        }
        super.onHide()
    }

    override fun onDestroy() {
        closing = true
        if (screenOffRegistered) {
            runCatching { context.unregisterReceiver(screenOffReceiver) }
            screenOffRegistered = false
        }
        cleanupActiveResources()
        bridge?.detach()
        bridge = null
        composeHost?.onDestroy()
        composeHost = null
        super.onDestroy()
    }

    private fun hostWindow(): Window? = runCatching { window?.window }.getOrNull()

    private fun currentCornerRadii(): ScreenCornerRadii {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val fallback = 36f * density
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return ScreenCornerRadii.uniform(fallback)
        }
        val insets = hostWindow()?.decorView?.rootWindowInsets ?: return ScreenCornerRadii.uniform(fallback)
        fun cornerPx(pos: Int): Float =
            insets.getRoundedCorner(pos)?.radius?.toFloat()?.coerceAtLeast(0f) ?: 0f
        return ScreenCornerRadii(
            topLeft = cornerPx(RoundedCorner.POSITION_TOP_LEFT),
            topRight = cornerPx(RoundedCorner.POSITION_TOP_RIGHT),
            bottomRight = cornerPx(RoundedCorner.POSITION_BOTTOM_RIGHT),
            bottomLeft = cornerPx(RoundedCorner.POSITION_BOTTOM_LEFT),
        )
    }

    private fun configureHostWindow() {
        val hostWindow = hostWindow() ?: return
        composeHost?.attachViewTreeOwners(hostWindow.decorView)
        hostWindow.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        hostWindow.setWindowAnimations(0)
        hostWindow.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        WindowCompat.setDecorFitsSystemWindows(hostWindow, false)
        hostWindow.decorView.setOnTouchListener(
            outsideTouchListener {
                val state = controller.state.value
                if (windowShown && state.deck == dev.omalauncher.digitalassistant.state.DeckStage.Compact && (state.showsBottomBlackSpace || state.showsSidePocket)) {
                    controller.onOutsideTouch()
                    bridge?.stopListening()
                }
            },
        )
    }

    private fun onTouchRegionChanged(
        hasRegion: Boolean,
        focusable: Boolean,
    ) {
        if (!windowShown) return
        val hostWindow = hostWindow() ?: return
        val flags = VisTouchPolicy.sessionWindowFlags(hasRegion, focusable)
        val mask = VisTouchPolicy.SESSION_WINDOW_FLAGS
        if ((hostWindow.attributes.flags and mask) != flags) hostWindow.setFlags(flags, mask)
        composeHost?.requestLayout()
    }

    private fun setKeyboardFocus(focusable: Boolean) {
        if (!windowShown) return
        val hostWindow = hostWindow() ?: return
        hostWindow.setFlags(
            VisTouchPolicy.sessionWindowFlags(
                hasRegion = true,
                focusable = focusable,
            ),
            VisTouchPolicy.SESSION_WINDOW_FLAGS,
        )
        composeHost?.requestLayout()
    }

    private fun hideKeyboard() {
        val hostWindow = hostWindow() ?: return
        WindowInsetsControllerCompat(hostWindow, hostWindow.decorView)
            .hide(WindowInsetsCompat.Type.ime())
    }

    private fun currentBackEdges(): List<Rect> {
        val decor = hostWindow()?.decorView ?: return emptyList()
        val rootInsets = decor.rootWindowInsets ?: return emptyList()
        return backGestureEdges(
            insets = WindowInsetsCompat.toWindowInsetsCompat(rootInsets, decor),
            width = decor.width,
            height = decor.height,
            focused = decor.hasWindowFocus(),
        )
    }

    private fun updateSideGestureExclusion(rect: IntRectBounds?) {
        val decor = hostWindow()?.decorView ?: return
        decor.systemGestureExclusionRects = rect?.let { listOf(it.toAndroidRect()) } ?: emptyList()
    }

    private fun cleanupActiveResources() {
        closing = true
        windowShown = false
        cancelDeckRequest()
        deckActivity?.closeWindow()
        deckActivity = null
        stageState = AssistantStageState()
        stopWatchingActivities?.invoke()
        stopWatchingActivities = null
        focusedActivity = null
        touchRegion.clear()
        mainHandler.removeCallbacksAndMessages(null)
        hideKeyboard()
        if (WakeListening.visible === wakeReceiver) WakeListening.visible = null
        bridge?.stopListening()
        WakeListening.resume()
        runtime.speaker.stop()
        screenContext.clear()
        bridge?.onSessionHidden()
        composeHost?.onHide()
        controller.onSessionHidden()
    }

    private fun extractAssistTextSnippet(structure: AssistStructure?): String? {
        if (structure == null || structure.windowNodeCount == 0) return null
        val sb = StringBuilder()
        fun walk(node: AssistStructure.ViewNode?) {
            if (node == null || sb.length >= CapturedScreenContext.MAX_SNIPPET_CHARS) return
            val text = node.text?.toString()?.trim()
            if (!text.isNullOrEmpty()) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(text)
            }
            for (i in 0 until node.childCount) {
                if (sb.length >= CapturedScreenContext.MAX_SNIPPET_CHARS) break
                walk(node.getChildAt(i))
            }
        }
        walk(structure.getWindowNodeAt(0).rootViewNode)
        return sb.toString().takeIf { it.isNotBlank() }
    }
}
