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
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.state.DeckStage
import dev.omalauncher.digitalassistant.ui.AssistantStageState
import dev.omalauncher.digitalassistant.ui.AssistantScreenPreview
import dev.omalauncher.voice.live.CallScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.omalauncher.digitalassistant.ui.PetrFarewell
import dev.omalauncher.digitalassistant.ui.PetrFarewellLayer
import dev.omalauncher.digitalassistant.ui.farewell
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.LocalNothingSurfaceColors
import androidx.compose.material3.MaterialTheme
import dev.omalauncher.voice.live.PetrCall
import dev.omalauncher.voice.live.OpenAiVoice
import dev.omalauncher.voice.live.RealtimeVoiceEngine
import dev.omalauncher.voice.live.CallSurface
import dev.omalauncher.voice.live.mayCall
import dev.omalauncher.digitalassistant.ui.PetrCallScreen
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.voice.WakeHandoff
import dev.omalauncher.voice.WakeListening
import dev.omalauncher.voice.voiceUnlocked

internal class OmalauncherVoiceInteractionSession(
    @get:androidx.annotation.VisibleForTesting internal val service: OmalauncherVoiceInteractionSessionService,
) : VoiceInteractionSession(service) {
    private val runtime get() = (context.applicationContext as App).runtime
    private val controller get() = runtime.digitalAssistant
    private val mainHandler = Handler(Looper.getMainLooper())
    private val screenContext = ScreenContextCapture()
    private class Observation(
        val id: String, val owner: PetrCall, val activity: ActivityId?, flags: Int,
    ) {
        var prepared = flags and SHOW_WITH_SCREENSHOT != 0
        val data = ScreenRequest(!prepared || flags and SHOW_WITH_ASSIST != 0, true)
    }
    private var observation: Observation? = null

    private fun screenAllowed() = context.voiceUnlocked() && bridge?.locked == false &&
        controller.state.value.prefs.attachScreenContext && !runtime.deviceControl.viewerVisible.value

    private suspend fun readCurrentScreen(active: PetrCall, id: String, flags: Int = 0): CallScreen? {
        fun current() = active === call && !active.closed && windowShown && !closing && screenAllowed() &&
            deckActivity == null && !active.screensOpen && active.surface != CallSurface.Hidden
        if (!current()) return null
        observation?.data?.discard()
        stageState.preview = null
        val request = Observation(id, active, focusedActivity, flags)
        observation = request
        return try {
            if (!request.prepared && OmalauncherVoiceInteractionService.current()?.requestCallScreen(id) != true) return null
            val frame = request.data.receive() ?: return null
            if (!current() || observation !== request) return null
            val encoded = withContext(Dispatchers.Default) { CallScreen.encode(frame) } ?: return null
            if (!current() || observation !== request) return null
            if (encoded.jpeg != null) stageState.preview = frame.screenshot
            encoded
        } finally {
            if (observation === request) observation = null
        }
    }

    private fun clearObservation() {
        call?.invalidateScreen()
        if (call != null) stageState.preview = null
        observation?.data?.discard()
        observation = null
    }

    private fun invoked(active: PetrCall?, flags: Int) {
        stageState.preview = null
        if (active != null && screenAllowed()) {
            active.attachScreen { readCurrentScreen(active, java.util.UUID.randomUUID().toString(), flags) }
        }
    }

    private val touchRegion = VisTouchRegion(::onTouchRegionChanged)
    private var composeHost: VisComposeHost? = null
    private var bridge: AssistantAgentBridge? = null

    @get:androidx.annotation.VisibleForTesting
    internal var call by mutableStateOf<PetrCall?>(null)
        private set
    private var farewell by mutableStateOf<PetrFarewell?>(null)
    internal var directDeck = false
        private set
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
                if (intent.action == Intent.ACTION_SCREEN_OFF) hideForLock()
            }
        }

    private fun hideForLock() {
        farewell = null
        deckReturn = null
        clearObservation()
        call?.lostWindow()
        cleanupActiveResources()
        hide()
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
        runtime.voiceCalls.attach(this)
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
            val sideContent = androidx.compose.ui.graphics.rememberGraphicsLayer()
            farewell?.let { exit ->
                dev.omalauncher.ui.OmalauncherExpressiveTheme(assistant = true) {
                    PetrFarewellLayer(exit) {
                        if (farewell === exit) {
                            farewell = null
                            if (call == null && windowShown && !closing) hide()
                        }
                    }
                }
                return@createView
            }
            call?.let { active ->
                dev.omalauncher.ui.OmalauncherExpressiveTheme(assistant = true) {
                    when (active.surface) {
                        CallSurface.Hidden -> LaunchedEffect(active) {
                            stageState.physics.resetCallPose()
                            updateSideGestureExclusion(null)
                            touchRegion.callArea(android.graphics.Rect(), false)
                        }
                        CallSurface.Full -> {
                            PetrCallScreen(active, controller.state.collectAsState().value.prefs.hapticsEnabled,
                                touchRegion, runtime, stageState.physics)
                            AssistantScreenPreview(stageState, dev.omalauncher.ui.LocalReduceMotion.current)
                        }
                        else -> AssistantContent(activeBridge, sideContent, active)
                    }
                }
                return@createView
            }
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
                if (directDeck) LaunchedEffect(activeBridge.locked) { if (!activeBridge.locked) openDeck() }
                androidx.compose.runtime.key(stageState) { AssistantContent(activeBridge, sideContent) }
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
    @get:androidx.annotation.VisibleForTesting
    internal val showingDeck get() = deckActivity != null
    private data class DeckReturn(val request: Long, val surface: CallSurface, val screens: Boolean)
    private var returnSeq = 0L
    private var deckReturn: DeckReturn? = null
    private val deckRequest = DeckLaunch()
    private val expireRequest = Runnable { cancelDeckRequest() }

    private fun openDeck() {
        val service = OmalauncherVoiceInteractionService.current() ?: return
        if (!windowShown || closing || deckActivity != null ||
            !context.voiceUnlocked() || bridge?.locked != false || (!directDeck && !context.hasOtherHome())) return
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
        if (!windowShown || closing || !context.voiceUnlocked() || bridge?.locked != false || (!directDeck && !context.hasOtherHome())) return false
        controller.expandDeck(otherHome = true)
        if (controller.state.value.deck != DeckStage.Opening) return false
        stopWatchingActivities?.invoke()
        stopWatchingActivities = null
        if (call != null) bridge?.attach()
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

    internal fun showCallScreens(active: PetrCall) {
        if (call !== active || active.closed || closing || !context.mayCall()) return
        if (!runtime.deviceControl.sessionsState.value.hasActiveSession) return
        active.showScreens()
        val activity = deckActivity
        if (activity != null) closeDeck(activity)
        else if (!windowShown) restorePanel(active)
    }

    private fun restorePanel(active: PetrCall) {
        val owner = OmalauncherVoiceInteractionService.current() ?: return
        val ticket = DeckReturn(++returnSeq, active.surface, active.screensOpen)
        deckReturn = ticket
        owner.restoreCall(active.token, ticket.request)
    }

    private fun staleCallRequest(args: Bundle?): Boolean {
        val token = args?.getString(OmalauncherVoiceInteractionService.EXTRA_CALL)
        if (!token.isNullOrEmpty() && token != runtime.voiceCalls.current?.token) return true
        return args?.containsKey(OmalauncherVoiceInteractionService.EXTRA_RETURN) == true &&
            (token.isNullOrEmpty() || args.getLong(OmalauncherVoiceInteractionService.EXTRA_RETURN) != deckReturn?.request)
    }

    internal fun closeDeck(activity: AssistantDeckActivity) {
        if (deckActivity !== activity) return
        val live = call
        if (live != null && !closing) {
            if (!context.voiceUnlocked()) return hideForLock()
            deckActivity = null
            bridge?.detach()
            activity.closeWindow()
            directDeck = false
            controller.onSessionHidden()
            if (!context.mayCall()) live.stop() else if (!windowShown) restorePanel(live)
            return
        }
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
            AssistantDeckScreen(runtime, controller, stageState, activeBridge, activity.editorReady, directDeck, call)
        }
    }

    @Composable
    private fun AssistantContent(
        activeBridge: AssistantAgentBridge, sideContent: androidx.compose.ui.graphics.layer.GraphicsLayer,
        live: PetrCall? = null,
    ) {
        GooseAssistantStage(
            sideContent = sideContent,
            controller = controller,
            runtime = runtime,
            touchRegion = touchRegion,
            cornerRadiiProvider = ::currentCornerRadii,
            onConnectKeyboard = { if (deckActivity == null) setKeyboardFocus(it) },
            onHideKeyboard = ::hideKeyboard,
            onUpdateSideExclusion = ::updateSideGestureExclusion,
            onAskPrompt = { text, accepted ->
                if (live == null || live.typing && live.originTab === runtime.agentHub.activeTab) {
                    activeBridge.attach()
                    activeBridge.submitEditor(text, accepted = accepted)
                }
            },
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
            onDismissOverlay = { exit ->
                val closingPanel = controller.state.value.dismissal
                if (closingPanel != null && windowShown && !closing && call == null) {
                    if (closingPanel.byGesture && runtime.deviceControl.sessionsState.value.hasActiveSession) {
                        controller.screenGooseDismissed.value = true
                    }
                    if (exit == null || activeBridge.locked || !context.voiceUnlocked()) hide()
                    else {
                        activeBridge.stopListening()
                        activeBridge.revoke()
                        hideKeyboard()
                        updateSideGestureExclusion(null)
                        farewell = exit
                        touchRegion.callArea(android.graphics.Rect(), false)
                    }
                }
            },
            stageState = stageState,
            live = live,
            onCallHidden = { exit ->
                if (windowShown && !closing && live === call && live?.surface == CallSurface.Hidden &&
                    context.voiceUnlocked() && !activeBridge.locked) {
                    hideKeyboard()
                    farewell = exit
                }
            },
            onOpenDeck = ::openDeck,
        )
    }

    private var returnToDeck = false

    internal fun endCall(openDeck: Boolean = false) {
        returnToDeck = openDeck
        val reopen = openDeck && !windowShown && context.voiceUnlocked()
        call?.stop()
        if (reopen) OmalauncherVoiceInteractionService.current()?.openLocalDeck()
    }

    private fun systemEntry(args: Bundle?): Boolean =
        args?.containsKey(WakeListening.EXTRA) != true &&
            args?.getBoolean(OmalauncherVoiceInteractionService.EXTRA_LAUNCHER_SCREENS) != true &&
            args?.getBoolean(VisSessionLifecyclePolicy.EXTRA_RECAPTURE_CONTEXT) != true

    private fun showLocalDeck() {
        val active = bridge ?: return
        controller.onSystemActivate(ActivationTrigger.SystemAssist)
        controller.setMode(PresentationMode.Dialog)
        directDeck = true
        if (!active.locked) openDeck()
    }

    @androidx.annotation.VisibleForTesting
    internal fun startCall(expanded: Boolean, engine: RealtimeVoiceEngine, agents: dev.omalauncher.voice.live.CallAgent = runtime.liveAgent) {
        returnToDeck = false
        runtime.start()
        bridge?.stopListening()
        bridge?.revoke()
        runtime.speaker.stop()
        screenContext.clear()
        if (runtime.agents.loaded) runtime.agentHub.syncInstalled(runtime.voice.voiceAgents)
        runtime.voiceCalls.start(this, expanded, engine, agents)
    }

    internal fun callFinished(failed: Boolean) {
        val finished = call
        clearObservation()
        val leaving = farewell.takeIf { finished?.surface == CallSurface.Hidden && !failed &&
            windowShown && !closing && !returnToDeck && controller.state.value.prefs.voiceCall &&
            context.voiceUnlocked() && deckActivity == null && !runtime.deviceControl.viewerVisible.value }
        farewell = leaving
        call = null
        deckReturn = null
        cancelDeckRequest()
        touchRegion.clear()
        if (leaving != null) return
        if (deckActivity != null) {
            bridge?.attach()
            return
        }
        if (failed) android.widget.Toast.makeText(context, context.withAssistantLanguage().getString(R.string.petr_call_error), android.widget.Toast.LENGTH_LONG).show()
        if ((returnToDeck || !controller.state.value.prefs.voiceCall) && context.voiceUnlocked() && windowShown && !closing && OmalauncherVoiceInteractionService.current() != null) {
            runtime.start()
            bridge?.attach()
            showLocalDeck()
        } else if (windowShown) {
            val ending = finished?.ending
            val physics = stageState.physics
            if (finished != null && ending != null && !failed && !closing &&
                finished.surface in setOf(CallSurface.Tide, CallSurface.Side, CallSurface.Pocket) &&
                finished.pause.headCell > 0f && !physics.dismissing && !physics.dragging &&
                !runtime.deviceControl.viewerVisible.value && !dev.omalauncher.ui.isAnimatorScaleZero(context) &&
                !context.getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled
            ) {
                hideKeyboard()
                updateSideGestureExclusion(null)
                farewell = finished.pause.farewell(ending, finished.surface != CallSurface.Tide, finished.left, physics.clip)
                touchRegion.callArea(android.graphics.Rect(), false)
            } else hide()
        }
    }

    internal fun bindCall(active: PetrCall) {
        stageState = AssistantStageState()
        active.openDeck = {
            if (call === active && deckActivity == null && windowShown && !closing && context.mayCall()) {
                directDeck = true
                val edge = when (active.surface) {
                    CallSurface.Pocket, CallSurface.Side -> if (active.left) DockEdge.Left else DockEdge.Right
                    else -> DockEdge.Bottom
                }
                controller.prepareCallDeck(edge)
                openDeck()
            }
        }
        call = active
        active.readScreen = { id -> readCurrentScreen(active, id) }
    }

    internal fun unbindCall() {
        clearObservation()
        call?.let {
            it.openDeck = null
            it.readScreen = null
            it.hidePanel = null
        }
        call = null
    }

    internal fun restoreFromNotice(active: PetrCall) {
        if (call !== active || closing) return
        cancelDeckRequest()
        val activity = deckActivity
        if (activity != null) {
            active.screensOpen = false
            active.surface = CallSurface.Full
            closeDeck(activity)
        } else OmalauncherVoiceInteractionService.current()?.showCall(active.token)
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        if (staleCallRequest(args)) return
        val requested = args?.getString(OmalauncherVoiceInteractionService.EXTRA_CALL_OBSERVATION)
        if (requested != null) {
            observation?.takeIf { it.id == requested && it.owner === call }?.prepared = true
            return
        }
        clearObservation()
        runtime.voiceCalls.attach(this)
        val unlocked = context.voiceUnlocked()
        setUiEnabled(deckActivity == null && unlocked)
        if (!unlocked) {
            screenContext.clear()
            return
        }
        if (deckActivity != null) return
        if (call != null) {
            screenContext.clear()
            return
        }
        if (systemEntry(args) && (!windowShown || !controller.state.value.preserveInteraction)) {
            screenContext.beginActivation(++launchSeq)
            return
        }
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
        if (isRecapture) {
            screenContext.beginActivation(++launchSeq)
            stageState.preview = null
        } else {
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
        if (staleCallRequest(args)) {
            if (!windowShown) hide()
            return
        }
        if (!context.voiceUnlocked() && systemEntry(args) &&
            args?.containsKey(OmalauncherVoiceInteractionService.EXTRA_CALL_OBSERVATION) != true &&
            args?.containsKey(OmalauncherVoiceInteractionService.EXTRA_CALL) != true &&
            args?.containsKey(OmalauncherVoiceInteractionService.EXTRA_LOCAL_DECK) != true &&
            (showFlags == 0 || showFlags and (SHOW_SOURCE_ASSIST_GESTURE or SHOW_SOURCE_PUSH_TO_TALK) != 0) &&
            runtime.voiceCalls.keyguardAllowed()
        ) {
            hideForLock()
            OmalauncherVoiceInteractionService.current()?.onLaunchVoiceAssistFromKeyguard()
            return
        }
        if (call != null && !context.voiceUnlocked()) return hideForLock()
        if (args?.containsKey(OmalauncherVoiceInteractionService.EXTRA_CALL_OBSERVATION) == true) return
        if (deckActivity != null) {
            if (!context.voiceUnlocked()) cleanupActiveResources()
            hide()
            return
        }
        val fromWake = args?.getBoolean(OmalauncherVoiceInteractionService.EXTRA_WAKE_CALL) == true
        val expanded = !fromWake && args?.containsKey(OmalauncherVoiceInteractionService.EXTRA_CALL) == true
        val local = args?.getBoolean(OmalauncherVoiceInteractionService.EXTRA_LOCAL_DECK) == true
        if (call == null || systemEntry(args)) farewell = null
        call?.let { live ->
            if (local) {
                endCall()
                return
            }
            if (!systemEntry(args)) return
            windowShown = true
            closing = false
            configureHostWindow()
            composeHost?.onShow()
            shownAtUptimeMs = SystemClock.uptimeMillis()
            val restore = deckReturn.takeIf { args?.containsKey(OmalauncherVoiceInteractionService.EXTRA_RETURN) == true }
            deckReturn = null
            when {
                restore?.screens == true && runtime.deviceControl.sessionsState.value.hasActiveSession -> live.showScreens()
                restore != null -> live.surface = restore.surface
                expanded -> live.surface = CallSurface.Full
                live.surface == CallSurface.Hidden -> live.surface = CallSurface.Tide
            }
            composeHost?.requestLayout()
            if (!expanded && !fromWake) invoked(live, showFlags)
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
        val direct = systemEntry(args) && (!preserve || local || expanded) && bridge?.isListening != true
        val wantsCall = direct && !local && controller.state.value.prefs.usesVoiceCall(runtime.liveStore.configured.value)
        if (wantsCall && context.mayCall() && !dev.omalauncher.voice.Speech.busy()) {
            windowShown = true
            closing = false
            composeHost?.onShow()
            watchFirstFrame()
            startCall(expanded, OpenAiVoice())
            if (!expanded) {
                watchActivityChanges()
                invoked(call, showFlags)
            }
            return
        }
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
        if (!launcherScreens && !isRecapture && !expanded && !local && id == 0L) invoked(null, showFlags)
        if (direct) {
            if (wantsCall && bridge?.locked != true) {
                android.widget.Toast.makeText(context, context.withAssistantLanguage().getString(R.string.petr_call_error), android.widget.Toast.LENGTH_LONG).show()
            }
            showLocalDeck()
            return
        }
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
        if (!state.isFocused || deckActivity != null && !directDeck) return
        focusedActivity = state.activityId
        val request = observation
        if (request != null && request.prepared) {
            if (request.activity != null && request.activity != state.activityId || request.owner !== call || !screenAllowed()) {
                clearObservation()
                return
            }
            val structure = state.assistStructure
            val text = if (structure != null) {
                val snippet = extractAssistTextSnippet(structure, visibleOnly = true)
                val safe = dev.omalauncher.voice.live.safeData(snippet.orEmpty(), CapturedScreenContext.MAX_SNIPPET_CHARS)
                if (safe.isBlank()) null else CapturedScreenContext(
                    packageName = structure.activityComponent?.packageName, textSnippet = safe,
                ).formatPromptNote()
            } else null
            request.data.assist(text)
            return
        }
        if (call != null || bridge?.acceptsContext != true || !controller.state.value.prefs.attachScreenContext) return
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
        if (deckActivity != null && !directDeck || !screenAllowed()) return
        val request = observation
        if (request != null && request.prepared && request.owner === call) {
            request.data.image(screenshot)
        } else if (call == null && bridge?.acceptsContext == true) {
            screenContext.onScreenshot(screenshot)
            stageState.preview = screenshot?.takeUnless { it.isRecycled }
        }
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (farewell != null || runtime.deviceControl.viewerVisible.value) {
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
                if (focused) {
                    focusedActivity = null
                    stageState.preview = null
                    clearObservation()
                }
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
        call?.let { if (it.surface != CallSurface.Hidden && deckReturn == null) it.minimize(); return }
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
        if (farewell != null) return
        call?.let {
            it.back()
            return
        }
        val dispatcher = deckActivity?.onBackPressedDispatcher ?: composeHost?.onBackPressedDispatcher
        if (dispatcher != null && dispatcher.hasEnabledCallbacks()) {
            dispatcher.onBackPressed()
        } else {
            handleSystemNavigation()
        }
    }

    override fun onHide() {
        clearObservation()
        if (deckActivity == null) stageState.preview = null
        farewell = null
        if (call != null) {
            controller.windowDrawn.value = false
            windowShown = false
            composeHost?.onHide()
            if (deckActivity == null) call?.lostWindow() else deckActivity?.onPanelClosed()
        } else if (deckActivity == null) {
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
        farewell = null
        closing = true
        runtime.voiceCalls.detach(this)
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
                call?.let {
                    if (it.surface == CallSurface.Pocket || it.miniDeck) it.minimize()
                    return@outsideTouchListener
                }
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
        if (!windowShown || farewell != null) return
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
        closing = call == null
        directDeck = false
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
        if (runtime.voiceCalls.current == null) WakeListening.resume()
        runtime.speaker.stop()
        screenContext.clear()
        bridge?.onSessionHidden()
        composeHost?.onHide()
        controller.onSessionHidden()
    }

    private fun extractAssistTextSnippet(structure: AssistStructure?, visibleOnly: Boolean = false): String? {
        if (structure == null || structure.windowNodeCount == 0) return null
        val sb = StringBuilder()
        fun walk(node: AssistStructure.ViewNode?) {
            if (node == null || sb.length >= CapturedScreenContext.MAX_SNIPPET_CHARS) return
            if (visibleOnly && (node.visibility != android.view.View.VISIBLE || node.isAssistBlocked ||
                    node.inputType != android.text.InputType.TYPE_NULL || node.autofillHints?.isNotEmpty() == true)) return
            val text = (node.text ?: node.contentDescription?.takeIf { visibleOnly })?.toString()?.trim()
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
