package dev.omalauncher.digitalassistant.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.RectF
import android.os.Build
import android.os.PowerManager
import android.view.DisplayCutout
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.core.content.ContextCompat
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.util.lerp
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import dev.omalauncher.voice.live.CallSurface
import dev.omalauncher.voice.live.PetrCall
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.omalauncher.Runtime
import dev.omalauncher.digitalassistant.physics.ActivationRipple
import dev.omalauncher.digitalassistant.physics.CameraCatch
import dev.omalauncher.digitalassistant.physics.PrilivMotion
import dev.omalauncher.digitalassistant.physics.ContourOp
import dev.omalauncher.digitalassistant.physics.DragSnapshot
import dev.omalauncher.digitalassistant.physics.GestureOutcome
import dev.omalauncher.digitalassistant.physics.GooseGestureClassifier
import dev.omalauncher.digitalassistant.physics.GooseLiquidGeometry
import dev.omalauncher.digitalassistant.physics.UnifiedDropGeometry
import dev.omalauncher.digitalassistant.physics.GooseMotionController
import dev.omalauncher.digitalassistant.physics.GooseNeckMotion
import dev.omalauncher.digitalassistant.physics.NeckTrick
import dev.omalauncher.digitalassistant.physics.PerimeterSample
import dev.omalauncher.digitalassistant.physics.PerimeterTrack
import dev.omalauncher.digitalassistant.physics.PerimeterGlide
import dev.omalauncher.digitalassistant.physics.PerimeterWall
import dev.omalauncher.digitalassistant.physics.UpperThrow
import dev.omalauncher.digitalassistant.physics.PointF2
import dev.omalauncher.digitalassistant.physics.ScreenCornerRadii
import dev.omalauncher.digitalassistant.physics.Spring1D
import dev.omalauncher.digitalassistant.state.DeckStage
import dev.omalauncher.digitalassistant.vis.hasOtherHome
import dev.omalauncher.digitalassistant.vis.otherHomeActive
import dev.omalauncher.digitalassistant.state.AssistantController
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.ui.GooseFacePainter.drawLedWhiteNeckPetr
import dev.omalauncher.digitalassistant.ui.GooseFacePainter.drawLiquidPanel
import dev.omalauncher.digitalassistant.vis.IntRectBounds
import dev.omalauncher.digitalassistant.vis.VisKeyboardConnection
import dev.omalauncher.digitalassistant.vis.VisKeyboardPolicy
import dev.omalauncher.digitalassistant.vis.VisTouchPolicy
import dev.omalauncher.digitalassistant.vis.VisTouchRegion
import dev.omalauncher.digitalassistant.vis.imeHidden
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.home.DeckImageGalleryContent
import dev.omalauncher.ui.home.resolveDeckImageFile
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.voice.AgentTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
private fun rememberPowerSaver(context: Context): Boolean {
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var saving by remember(power) { mutableStateOf(power?.isPowerSaveMode == true) }
    DisposableEffect(context, power) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                saving = power?.isPowerSaveMode == true
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        saving = power?.isPowerSaveMode == true
        onDispose { context.unregisterReceiver(receiver) }
    }
    return saving
}

internal class AssistantStageState {
    var preview by mutableStateOf<android.graphics.Bitmap?>(null)

    val physics = GooseStagePhysics()
    var activation = 0L
    var pocketSize = IntSize.Zero
    var bottomHeight = 0
    var origin = DeckOrigin()
    var composerHeight = 0
    private var current: AssistantHistory? = null

    fun history(tab: AgentTab?): AssistantHistory =
        current?.takeIf { it.tab === tab && it.epoch == tab?.chat?.epoch }
            ?: AssistantHistory(tab).also { current = it }
}

internal class GooseStagePhysics {
    var initialized = false
    var hx = 0f
    var hy = 0f
    var tx = 0f
    var ty = 0f
    var vx = 0f
    var vy = 0f
    var sRoot = 0f
    val glide = PerimeterGlide()
    var anchorWall = PerimeterWall.Bottom
    var targetWall = PerimeterWall.Bottom
    val bottomMorph = GooseMotionController.BottomMorph()
    var grabX = 0f
    var grabY = 0f
    var facing = -1f
    var worldRotRad = 0f
    var impactWave = 0f
    var morphWave = 0.65f
    var wavePhase = 0f
    var catchSec = 1f
    var catchStrength = 0f
    var revealedResult: String? = null
    var dragWave = 0f
    var smoothPull = 0f
    var smoothInten = 0.65f
    var timeSec = 0f
    var lastFrameNanos = 0L
    var dragging = false
    var flyingToDock = false
    var flightAge = 0f
    var arrivalAge = 0f
    var arrival = 0f
    var upperThrow: UpperThrow? = null
    var dismissing = false
    var dragOutwardProg = 0f
    var dragMovedPx = 0f
    var fingerX = 0f
    var fingerY = 0f
    var activeSnapshot: DragSnapshot? = null

    val clip = Path()
    val beakWave = BeakWave(clip)
    var fullFrame: CallFold? = null
    var voiceEnv = 0f
    var sleepMorph = 0f
    var sideIdleElapsedSec = 0f
    var beakPulse = 0f
    var landingSquashSec = 10f
    var headShakeSec = 10f
    var wakeElapsedSec = 10f
    var doneElapsedSec = 10f
    var pokeElapsedSec = 10f
    var pokeCombo = 0
    val neckMotion = GooseNeckMotion()
    val face = PetrExpression()

    val midLagX = Spring1D(0f, stiffness = 140f, damping = 10.5f)
    val midLagY = Spring1D(0f, stiffness = 140f, damping = 10.5f)
    val depthSp = Spring1D(0f, stiffness = 220f, damping = 14f)
    val spanSp = Spring1D(GooseLiquidGeometry.SIDE_IDLE_SPAN_DP, stiffness = 160f, damping = 14f)
    val pocketSp = Spring1D(0f, stiffness = 210f, damping = 25f)
    val botBarSp = Spring1D(0f, stiffness = 290f, damping = 26f)
    val crownRotSp = Spring1D(0f, stiffness = 130f, damping = 9.5f)
    val crownYSp = Spring1D(0f, stiffness = 200f, damping = 11.5f)
    val ripple = ActivationRipple()

    var lastMainOps by mutableStateOf<List<ContourOp>>(emptyList(), referentialEqualityPolicy())
    var fixedSide: DockEdge? = null
    var fixedRail = false
    var fixedWidth = 0f
    var fixedCardOffset by mutableFloatStateOf(0f)
    var fixedCardOverhang = 0f
    var fixedCardHeight = 0f
    var fixedHeight = 0f
    var fixedY = 0f
    var fixedViewport = 0f
    var fixedDensity = 0f

    fun startRipple(density: Float) {
        ripple.trigger(originS = sRoot, amplitudePx = 15f * density)
    }

    fun resetCallPose() {
        ripple.stop()
        fullFrame = null
        beakWave.fold = null
        dismissing = false
        dragging = false
        flyingToDock = false
        activeSnapshot = null
        bottomMorph.settle(false)
        arrival = 0f
        arrivalAge = 0f
        dragOutwardProg = 0f
        upperThrow = null
        initialized = false
        lastFrameNanos = 0L
        lastMainOps = emptyList()
        fixedSide = null
        clip.reset()
        pocketSp.snap(0f)
    }
}

private const val WAKE_BURST_SEC = 1.25f
private const val DONE_BURST_SEC = 2.2f
private const val POKE_BURST_SEC = 0.95f
private const val SIDE_SLEEP_PARK_SEC = 5.0f

private fun DisplayCutout.topCamera(width: Float, density: Float, reduceMotion: Boolean): CameraCatch? {
    val bounds = RectF(boundingRectTop)
    if (bounds.isEmpty) return null
    if (bounds.width() > min(80f * density, width * .28f)) {
        return CameraCatch(bounds.centerX(), bounds.bottom, bounds.width() * .5f, reduceMotion, wide = true)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        cutoutPath?.let { path ->
            val shape = RectF()
            path.computeBounds(shape, true)
            if (shape.intersects(bounds.left, bounds.top, bounds.right, bounds.bottom) &&
                shape.width() <= bounds.width() + density && shape.height() <= bounds.height() + density
            ) {
                bounds.set(shape)
            }
        }
    }
    val radius = min(bounds.width(), bounds.height()) * 0.5f
    if (radius < 2f * density) return null
    return CameraCatch(bounds.centerX(), bounds.centerY(), radius, reduceMotion)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GooseAssistantStage(
    controller: AssistantController,
    runtime: Runtime,
    touchRegion: VisTouchRegion,
    cornerRadiiProvider: () -> ScreenCornerRadii,
    onConnectKeyboard: (Boolean) -> Unit,
    onHideKeyboard: () -> Unit,
    onUpdateSideExclusion: (IntRectBounds?) -> Unit,
    onAskPrompt: (String, () -> Unit) -> Unit,
    onStartListening: () -> Unit,
    onStopAction: () -> Unit,
    onStopListening: () -> Unit,
    onFinishListening: () -> Unit,
    onEditListening: () -> Unit,
    onSaveListening: () -> Unit,
    onApprove: (allow: Boolean, always: Boolean) -> Unit,
    onChoiceSelected: (String) -> Unit,
    onSendQueuedNow: (String) -> Unit,
    onRemoveQueued: (String) -> Unit,
    onResumeQueue: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissOverlay: (PetrFarewell?) -> Unit,
    deviceControl: DeviceControlHost = runtime.deviceControl,
    activeTab: AgentTab? = runtime.agentHub.activeTab,
    stageState: AssistantStageState = remember { AssistantStageState() },
    sideContent: GraphicsLayer? = null,
    live: PetrCall? = null,
    onCallHidden: (PetrFarewell) -> Unit = {},
    onOpenDeck: () -> Unit,
) {
    val signal = controller.state.collectAsState()
    val overlay by remember(controller) {
        derivedStateOf {
            val current = signal.value
            if (current.voiceAmplitude == 0f) current else current.copy(voiceAmplitude = 0f)
        }
    }
    val showHideAnimation by rememberUpdatedState(onCallHidden)
    val state = if (live == null) overlay.presentation() else overlay.copy(
        visible = true, dismissal = null, screenCoilsOpen = false, inputRequested = live.typing,
        dock = when {
            live.surface == CallSurface.Tide -> DockEdge.Bottom
            live.left -> DockEdge.Left
            else -> DockEdge.Right
        },
        lastSideEdge = if (live.left) DockEdge.Left else DockEdge.Right,
        dockYFraction = live.sideY, sideMinimized = live.surface == CallSurface.Side,
        mode = PresentationMode.Listening, agentThinking = live.working,
        content = dev.omalauncher.digitalassistant.state.AssistantContent(),
    )
    var dictationDeck by remember(state.voiceSequence, state.mode, state.dock, state.activationSeq, live) { mutableStateOf(false) }
    val miniDeck = live?.miniDeck ?: dictationDeck
    val density = LocalDensity.current
    val view = LocalView.current
    val powerSaver = rememberPowerSaver(view.context)
    val screenViewer by deviceControl.viewerVisible.collectAsState()
    val reduceMotion = LocalReduceMotion.current || remember(view, state.activationSeq) {
        dev.omalauncher.ui.isAnimatorScaleZero(view.context) ||
            view.context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
    }
    val otherHome = otherHomeActive(state.visible, state.activationSeq)
    val historyTab = if (live == null) activeTab else live.originTab
    LaunchedEffect(live, activeTab, historyTab, screenViewer) {
        if (live != null && (activeTab !== historyTab || screenViewer)) live.typeInDeck(false)
    }
    val history = remember(stageState, historyTab, historyTab?.chat?.epoch) { stageState.history(historyTab) }
    val latestHistory by rememberUpdatedState(history)
    val selected = history.gallery
    val gallery = selected?.takeIf { live == null && state.visible && !state.dismissRequested && !state.sideMinimized && !screenViewer }
    val viewerVisible = screenViewer || gallery != null
    LaunchedEffect(screenViewer, selected, gallery, history) {
        view.requestLayout()
        if (viewerVisible && state.inputRequested) controller.requestTextInput(false)
        if (selected != null && gallery == null) {
            history.closeGallery()
        } else if (gallery != null) {
            if (state.mode == PresentationMode.Listening) onSaveListening()
        }
    }
    val ime = WindowInsets.ime
    val imeTarget = WindowInsets.imeAnimationTarget
    val imeSource = WindowInsets.imeAnimationSource
    val imeBottomPx by remember(ime, density) { derivedStateOf { ime.getBottom(density) } }
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
    val liveKeyboard = remember(ime, imeSource, imeTarget, density, navBarBottomPx) {
        derivedStateOf {
            PrilivMotion.keyboardFrame(
                imeBottomPx, imeSource.getBottom(density), imeTarget.getBottom(density), navBarBottomPx.roundToInt(),
            )
        }
    }

    val keyboard by if (state.dismissRequested) remember { mutableStateOf(liveKeyboard.value) } else liveKeyboard
    val phys = stageState.physics
    var frameTick by remember { mutableLongStateOf(0L) }
    val panelY by remember { derivedStateOf { frameTick; phys.hy } }
    val panelOpen by remember { derivedStateOf { frameTick; phys.pocketSp.value.coerceIn(0f, 1f) } }
    val barHeight by remember { derivedStateOf { frameTick; phys.botBarSp.value } }

    var lastDoneSeq by remember { mutableLongStateOf(0L) }
    var motionImpulse by remember { mutableLongStateOf(0L) }
    var initializedUi by remember { mutableStateOf(phys.initialized) }
    var draggingUi by remember { mutableStateOf(false) }
    var flyingUi by remember { mutableStateOf(false) }
    var dismissingUi by remember { mutableStateOf(false) }
    var bottomContentHeightPx by remember { mutableIntStateOf(stageState.bottomHeight) }
    var composerHeightPx by remember { mutableIntStateOf(stageState.composerHeight) }
    var prevMicDenied by remember { mutableStateOf(state.content.micDenied) }

    val sessions by deviceControl.sessionsState.collectAsState()
    val screens = remember(sessions) { sessions.assistantScreens }
    val coilsOpen = live?.screensOpen ?: state.screenCoilsOpen
    var previewId by remember { mutableStateOf<String?>(null) }
    var hintId by remember { mutableStateOf<String?>(null) }
    val screenIds = remember(screens) { screens.map { it.sessionId } }
    var previousIds by remember { mutableStateOf(emptyList<String>()) }
    val atEdge = state.isSideDocked && screens.isNotEmpty() &&
        (live != null || state.mode != PresentationMode.Stealth && state.mode != PresentationMode.Listening)
    val coils = atEdge && coilsOpen && state.showsSidePocket
    val compact = atEdge && !state.showsSidePocket
    val launcherDock = state.launcherDock
    LaunchedEffect(launcherDock, screens.isEmpty()) {
        if (live != null) {
            if (screens.isEmpty()) live.screensOpen = false
        } else if (screens.isEmpty() && (launcherDock || coilsOpen)) controller.onScreensFinished(coilsOpen)
    }
    val preview = screens.firstOrNull { it.sessionId == previewId }
    val hint = screens.firstOrNull { it.sessionId == hintId }
    val rail = compact || coils
    val latestRail by rememberUpdatedState(rail)
    val latestCoils by rememberUpdatedState(coils)
    val openCoils: () -> Unit = {
        if (live == null) controller.openScreenCoils() else live.showScreens()
    }
    val closeCoils: () -> Unit = {
        hintId = null
        previewId = null
        if (live == null) controller.closeScreenCoils() else live.screensOpen = false
    }
    LaunchedEffect(coils, screenIds, state.showsSidePocket) {
        if (!coils) {
            hintId = null
            previewId = null
        } else if (previewId != null && preview == null) {
            val next = screens.adjacentScreen(previewId, previousIds)
            previewId = next?.sessionId
            next?.let { deviceControl.focusSession(it.sessionId) }
        }
        previousIds = screenIds
    }
    val screenPulse = remember { Animatable(1f) }
    var screenError by remember(live != null) { mutableStateOf<String?>(null) }
    LaunchedEffect(screenError) {
        if (screenError != null) {
            delay(3200)
            screenError = null
        }
    }
    var pulseStart by remember { mutableStateOf(0f) }
    val latestScreens by rememberUpdatedState(screenIds)
    val motionDisabled by rememberUpdatedState(reduceMotion)
    LaunchedEffect(deviceControl, live != null) {
        if (live != null) return@LaunchedEffect
        deviceControl.screenResults.collect { result ->
            if (!phys.initialized || !controller.state.value.visible || !latestRail) return@collect
            if (result.success) {
                val slot = latestScreens.indexOf(result.id).coerceAtLeast(0)
                pulseStart = (CoilLayout.head + CoilLayout.pitch * (slot + .5f)) * density.density
                if (!motionDisabled) {
                    screenPulse.snapTo(0f)
                    screenPulse.animateTo(1f, tween(245))
                    phys.doneElapsedSec = 0f
                    phys.beakPulse = .92f
                    phys.crownYSp.impulse(-85f * density.density)
                    phys.impactWave = max(phys.impactWave, 5f * density.density)
                }
            } else {
                if (!motionDisabled) phys.headShakeSec = 0f
                screenError = result.summary.takeIf { it.isNotBlank() }
            }
            motionImpulse++
        }
    }
    val latestState by rememberUpdatedState(state)
    val latestNavBottom by rememberUpdatedState(navBarBottomPx)
    val latestStatusTop by rememberUpdatedState(statusBarTopPx)
    val latestBottomContentHeight by rememberUpdatedState(bottomContentHeightPx)
    val latestReduceMotion by rememberUpdatedState(reduceMotion)
    val latestOnDismiss by rememberUpdatedState(onDismissOverlay)
    val ledScratch = remember { LedDotScratch() }
    val drawnPose = live?.pause ?: remember(state.activationSeq) { PetrPause() }
    val arrival = live?.pause?.arrival
    DisposableEffect(arrival) {
        onDispose { arrival?.cancel() }
    }

    fun lastPose(): PetrFarewell? {
        if (reduceMotion || viewerVisible || drawnPose.headCell <= 0f || ledScratch.lastPanel.isEmpty) return null
        return drawnPose.farewell(CrownCatch.entries.random(), state.isSideDocked,
            state.dock == DockEdge.Left, ledScratch.lastPanel, ledScratch.liquid.wave)
    }

    if (live != null) {
        val hide by rememberUpdatedState {
            val exit = lastPose()
            live.surface = CallSurface.Hidden
            onUpdateSideExclusion(null)
            touchRegion.callArea(android.graphics.Rect(), false)
            phys.resetCallPose()
            if (exit != null) showHideAnimation(exit)
        }
        DisposableEffect(live) {
            val dismiss: () -> Unit = { hide() }
            live.hidePanel = dismiss
            onDispose {
                if (live.hidePanel === dismiss) live.hidePanel = null
                drawnPose.controls = null
            }
        }
    }

    LaunchedEffect(state.dismissal, live) {
        if (state.dismissRequested) {
            if (controller.state.value.dismissal !== state.dismissal) return@LaunchedEffect
            phys.dismissing = true
            dismissingUi = true
            onUpdateSideExclusion(null)
            val retreat = !state.sideMinimized || state.dismissal?.byGesture == true
            val exit = if (retreat) lastPose() else null
            touchRegion.callArea(android.graphics.Rect(), false)
            latestOnDismiss(exit)
        } else if (phys.dismissing) {
            phys.dismissing = false
            phys.dragging = false
            phys.flyingToDock = false
            phys.dragOutwardProg = 0f
            phys.activeSnapshot = null
            phys.bottomMorph.settle(false)
            phys.arrival = 0f
            phys.arrivalAge = 0f
            phys.upperThrow = null
            draggingUi = false
            flyingUi = false
            dismissingUi = false
            frameTick++
        }
    }

    fun changeDock(edge: DockEdge, yFraction: Float = latestState.dockYFraction) {
        arrival?.cancel()
        dictationDeck = false
        if (live == null) controller.onDockChanged(edge, yFraction)
        else if (edge == DockEdge.Bottom) live.surface = CallSurface.Tide
        else {
            live.left = edge == DockEdge.Left
            live.sideY = yFraction.coerceIn(.1f, .9f)
            live.minimize()
        }
    }

    fun toggleSidePocket() {
        if (live != null) {
            if (latestCoils) return closeCoils()
            live.surface = when {
                live.surface == CallSurface.Side -> CallSurface.Pocket
                live.surface == CallSurface.Pocket -> CallSurface.Side
                else -> CallSurface.Full
            }
        } else if (latestCoils) {
            closeCoils()
        } else if (latestState.showsSidePocket) {
            controller.onOutsideTouch()
            onStopListening()
        } else {
            controller.openSidePocket()
        }
    }

    fun toggleMiniDeck() {
        if (latestCoils) return closeCoils()
        if (live != null) live.toggleMiniDeck() else dictationDeck = !dictationDeck
    }

    BackHandler(enabled = !viewerVisible && (coils || miniDeck || state.inputRequested || state.mode == PresentationMode.Dialog)) {
        if (live?.typing == true) {
            live.typeInDeck(false)
        } else if (coils && previewId != null) {
            previewId = null
        } else if (coils) {
            closeCoils()
        } else if (miniDeck) {
            toggleMiniDeck()
        } else if (state.inputRequested) {
            controller.requestTextInput(false)
        } else {
            controller.onOutsideTouch()
        }
    }

    val keyboardConnected = VisKeyboardConnection(
        requested = state.inputRequested,
        connect = onConnectKeyboard,
        hide = onHideKeyboard,
        hidden = { imeHidden(ime, imeTarget, density) },
    )

    val latestKeyboardConnected by rememberUpdatedState(keyboardConnected)
    val imeVisible by rememberUpdatedState(live != null && state.inputRequested && WindowInsets.isImeVisible)
    LaunchedEffect(state.inputRequested, state.inputRequestSeq, keyboardConnected, density, live) {
        if (state.inputRequested) {
            if (imeBottomPx > 0) withFrameNanos { }
            snapshotFlow { imeVisible || imeBottomPx > 0 && imeTarget.getBottom(density) > 0 }.first { it }
            snapshotFlow { !imeVisible && imeHidden(ime, imeTarget, density) }.first { it }
            val current = controller.state.value
            if (live != null) live.typeInDeck(false)
            else if (current.deck == DeckStage.Compact && current.inputRequestSeq == state.inputRequestSeq) {
                controller.requestTextInput(false)
            }
        } else if (live == null && !keyboardConnected) {
            snapshotFlow { imeBottomPx > 0 && imeTarget.getBottom(density) > 0 }
                .collect { controller.onHostImeChanged(it) }
        }
    }

    LaunchedEffect(state.content.micDenied) {
        if (state.content.micDenied && !prevMicDenied && !reduceMotion) {
            phys.headShakeSec = 0f
            phys.crownYSp.impulse(-65f * density.density)
            motionImpulse++
            frameTick++
        }
        prevMicDenied = state.content.micDenied
    }

    val reaction = when {
        live != null -> when {
            live.pending != null -> NeckTrick.Periscope
            live.emotion == GooseEmotion.Error -> NeckTrick.DoubleTake
            live.emotion == GooseEmotion.Done -> NeckTrick.FigureEight
            live.working -> NeckTrick.Ripple
            live.emotion == GooseEmotion.Wake -> NeckTrick.Accordion
            else -> null
        }
        state.content.agentError != null || state.content.micDenied || state.content.agentUnavailable -> NeckTrick.DoubleTake
        state.mode == PresentationMode.Approval -> NeckTrick.Periscope
        state.mode == PresentationMode.Working -> NeckTrick.Ripple
        state.mode == PresentationMode.Listening -> NeckTrick.Accordion
        else -> null
    }
    LaunchedEffect(reaction) {
        if (reaction == null || !state.visible || !phys.initialized || reduceMotion || phys.pokeElapsedSec < POKE_BURST_SEC ||
            phys.dragging || phys.flyingToDock || phys.dismissing) {
            return@LaunchedEffect
        }
        phys.neckMotion.play(reaction)
        if (reaction == NeckTrick.DoubleTake) phys.headShakeSec = 0f
        if (live?.emotion == GooseEmotion.Done) {
            phys.crownYSp.impulse(-110f * density.density)
            phys.beakPulse = .72f
            phys.impactWave = max(phys.impactWave, 10f * density.density)
        }
        motionImpulse++
    }

    LaunchedEffect(state.turnDoneSeq) {
        if (live == null && state.turnDoneSeq > lastDoneSeq && phys.initialized && !reduceMotion) {
            lastDoneSeq = state.turnDoneSeq
            if (reaction == NeckTrick.DoubleTake || state.dismissRequested) return@LaunchedEffect
            drawnPose.replyEnded()
            phys.neckMotion.play(NeckTrick.FigureEight)
            phys.doneElapsedSec = 0f
            phys.crownYSp.impulse(-110f * density.density)
            phys.impactWave = max(phys.impactWave, 10f * density.density)
            phys.beakPulse = 0.72f
            motionImpulse++
            frameTick++
        }
    }

    val stage = if (state.dock == DockEdge.Bottom) {
        Modifier.offset { IntOffset(0, liveKeyboard.value.offsetPx) }
    } else {
        Modifier
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize().then(stage).graphicsLayer {
        alpha = if (viewerVisible || state.dismissRequested && reduceMotion) 0f else 1f
    }.then(if (viewerVisible) Modifier.clearAndSetSemantics {} else Modifier)) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val d = density.density.coerceAtLeast(1f)
        val source = remember(live) {
            phys.fullFrame?.takeIf { it.token == live?.token && it.fits(widthPx, heightPx) }
        }
        val moving by remember(source) { derivedStateOf { source?.active == true } }
        val fold = source?.takeIf { moving && !reduceMotion && !viewerVisible && it.fits(widthPx, heightPx) }
        DisposableEffect(phys, fold) {
            phys.fullFrame = null
            phys.beakWave.fold = fold
            onDispose { phys.beakWave.fold = null }
        }
        LaunchedEffect(fold, initializedUi) {
            if (fold == null) {
                source?.progress = 1f
            } else if (initializedUi) {
                phys.timeSec = fold.time
                animate(0f, 1f, animationSpec = tween(520, easing = LinearEasing)) { progress, _ ->
                    fold.progress = progress
                }
            }
        }
        val perimLen = PerimeterTrack.length(widthPx, heightPx)
        val cutout = if (draggingUi || flyingUi) view.rootWindowInsets?.displayCutout else null
        val camera = remember(cutout, widthPx, d, reduceMotion) {
            cutout?.topCamera(widthPx, d, reduceMotion)
        }
        val latestCamera by rememberUpdatedState(camera)
        fun bottomHeight(nav: Float, content: Int = 0) =
            nav + PrilivMotion.bottomBodyDp(heightPx / d, nav / d, content / d) * d

        fun bottomPose(barHeight: Float, nav: Float): PrilivMotion.BottomPose {
            val body = (barHeight - nav) / d
            return PrilivMotion.bottomPose(widthPx / d, body, body - 32f, keyboard)
        }

        val keyboardMoving by remember(ime, imeTarget, density) {
            derivedStateOf { imeBottomPx != imeTarget.getBottom(density) }
        }
        val keyboardVisible by remember(ime, density) { derivedStateOf { imeBottomPx > 0 } }
        val keyboardLayoutKey = if (reduceMotion) imeBottomPx else if (keyboardVisible) 1 else 0
        val atRest = state.visible && initializedUi && !reduceMotion && !draggingUi && !flyingUi &&
            !dismissingUi && !state.inputRequested && !keyboardVisible && !viewerVisible && !rail &&
            !state.agentThinking && state.content.approval == null && state.content.agentError == null &&
            state.content.deviceControlBanner?.active != true &&
            (state.mode == PresentationMode.Idle ||
                state.mode == PresentationMode.Dialog && !state.isSideDocked)
        val latestRest by rememberUpdatedState(atRest)
        LaunchedEffect(atRest, state.dock, state.activationSeq) {
            if (!atRest) return@LaunchedEffect
            while (true) {
                val pause = kotlin.random.Random.nextLong(3400L, 7501L)
                delay(if (phys.sleepMorph > .5f) pause + 1800L else pause)
                if (phys.neckMotion.active || phys.pokeElapsedSec < POKE_BURST_SEC || phys.doneElapsedSec < DONE_BURST_SEC) continue
                phys.face.startIdle().trick?.let { phys.neckMotion.playIdle(it) }
                motionImpulse++
            }
        }

        LaunchedEffect(widthPx, heightPx, navBarBottomPx) {
            if (!phys.initialized && widthPx > 1f && heightPx > 1f) {
                val initDock = state.dock
                val effectiveNav = if (state.isSideDocked && imeBottomPx > 0) 0f else navBarBottomPx
                val minDockY = (statusBarTopPx + 104f * d).coerceAtLeast(104f * d)
                val maxDockY = (heightPx - effectiveNav - 125f * d).coerceAtLeast(minDockY)
                val dockY = (state.dockYFraction * heightPx).coerceIn(minDockY, maxDockY)
                val baseBottomBar = bottomHeight(effectiveNav)
                val pose = bottomPose(baseBottomBar, effectiveNav)
                phys.hx = when (initDock) {
                    DockEdge.Bottom -> pose.headX * d
                    DockEdge.Left -> GooseLiquidGeometry.SIDE_IDLE_REACH_DP * d
                    DockEdge.Right -> widthPx - GooseLiquidGeometry.SIDE_IDLE_REACH_DP * d
                }
                phys.hy = if (initDock == DockEdge.Bottom) {
                    heightPx - effectiveNav - pose.lift * d
                } else {
                    dockY
                }
                phys.tx = phys.hx
                phys.ty = phys.hy
                phys.anchorWall = initDock.toPerimeterWall()
                phys.targetWall = phys.anchorWall
                phys.sRoot = PerimeterTrack.wallToPerimeterS(phys.anchorWall, phys.hx, phys.hy, widthPx, heightPx)
                phys.spanSp.snap(GooseLiquidGeometry.SIDE_IDLE_SPAN_DP * d)
                if (reduceMotion || fold != null || live != null && state.isSideDocked) {
                    phys.depthSp.snap(GooseLiquidGeometry.SIDE_IDLE_DEPTH_DP * d)
                    phys.botBarSp.snap(if (initDock == DockEdge.Bottom) baseBottomBar else 0f)
                } else {
                    phys.depthSp.snap(10f * d)
                    phys.botBarSp.snap(if (initDock == DockEdge.Bottom) 14f * d else 0f)
                    phys.wakeElapsedSec = 0f
                    phys.beakPulse = 0.72f
                    phys.impactWave = 12f * d
                    phys.morphWave = 1f
                    phys.smoothInten = 0.9f
                }
                phys.initialized = true
                initializedUi = true
                frameTick++
            }
        }

        LaunchedEffect(state.activationSeq, initializedUi) {
            if (state.activationSeq > stageState.activation && phys.initialized) {
                phys.lastFrameNanos = 0L
                stageState.activation = state.activationSeq
                phys.sideIdleElapsedSec = 0f
                phys.wakeElapsedSec = if (reduceMotion) WAKE_BURST_SEC else 0f
                phys.morphWave = if (reduceMotion) 0f else 1f
                motionImpulse++
                if (!reduceMotion) {
                    phys.neckMotion.play(NeckTrick.Periscope)
                    if (state.prefs.activationRipple && (live == null || state.isSideDocked)) phys.startRipple(d)
                    phys.impactWave = 12f * d
                    phys.beakPulse = 0.76f
                    phys.catchSec = 0f
                    phys.catchStrength = 0.72f
                    delay(42L)
                    if (state.prefs.hapticsEnabled) {
                        repeat(3) {
                            if (phys.dragging || phys.flyingToDock || phys.dismissing) return@LaunchedEffect
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            delay(45L)
                        }
                    }
                }
                frameTick++
            }
        }

        val reading = miniDeck || history.showSideHistory(state)
        val waveEnabled = live != null && miniDeck && !live.closed && !reduceMotion && !rail
        val speaking = waveEnabled && live?.audible == true
        var holdWave by remember(live, waveEnabled, live?.playbackGeneration) { mutableStateOf(false) }
        LaunchedEffect(waveEnabled, speaking, live?.hearing, live?.playbackGeneration) {
            if (holdWave && !speaking && live?.hearing != true) delay(300)
            holdWave = speaking
        }
        val reserveWave = waveEnabled && (speaking || holdWave)

        val maxPocketWidth = min(widthPx * 0.92f, 368f * d)
        val layoutInset by remember(ime, imeSource, imeTarget, density, live, rail) {
            derivedStateOf {
                if (live == null || rail) imeBottomPx else VisKeyboardPolicy.layoutInset(
                    imeBottomPx, imeSource.getBottom(density), imeTarget.getBottom(density),
                )
            }
        }
        val safeHeight = (heightPx - statusBarTopPx - max(navBarBottomPx, layoutInset.toFloat()) - 16f * d).coerceAtLeast(0f)
        val maxPocketHeight = PrilivMotion.sideHeightLimit(
            heightPx, statusBarTopPx, max(navBarBottomPx, layoutInset.toFloat()), d,
        )
        val contentLimit = PrilivMotion.bottomContentLimitDp(heightPx / d, navBarBottomPx / d)
        val bottomLimit = if (live?.miniDeck == true) {
            min(contentLimit, (safeHeight / d - 34f).coerceAtLeast(0f))
        } else contentLimit
        val bottomAdjustment by rememberUpdatedState(when {
            live?.miniDeck != true || state.isSideDocked -> 0f
            reserveWave -> (bottomLimit * d - bottomContentHeightPx).coerceIn(0f, 62f * d)
            else -> -14f * d
        })
        var pocketSize by remember(state.dock) { mutableStateOf(stageState.pocketSize) }
        var miniHeight by remember(state.dock) { mutableIntStateOf(0) }
        androidx.compose.runtime.SideEffect {
            stageState.pocketSize = pocketSize
            stageState.bottomHeight = bottomContentHeightPx
            stageState.composerHeight = composerHeightPx
        }
        val wideRail = coils && (preview != null || hint != null || screenError != null)
        val targetWidth = when {
            compact && launcherDock -> min(CoilLayout.railWidth * d, maxPocketWidth)
            rail -> CoilLayout.panelWidth(compact, wideRail, maxPocketWidth / d) * d
            else -> pocketSize.width.toFloat().coerceIn(min(148f * d, maxPocketWidth), maxPocketWidth)
        }
        val voicePanel = live != null || state.mode == PresentationMode.Listening
        val speaker = runtime.speaker
        val readingAloud = speaker.speaking && !voicePanel
        val showingReply = readingAloud && !state.sideMinimized && !state.inputRequested &&
            (!state.isSideDocked || state.showsSidePocket) && !rail
        val voiceOwner = when {
            live != null -> live
            voicePanel -> controller
            showingReply -> speaker.readout
            else -> null
        }
        val reducedLevel = if (!reduceMotion) 0f else when {
            voicePanel -> signal.value.voiceAmplitude
            showingReply && speaker.edgeSpeaking -> speaker.amplitude
            else -> 0f
        }
        val allowExpansion = state.canExpandWhileTyping(keyboardConnected)
        val deckAvailable = !state.sideMinimized && !rail && otherHome && allowExpansion && !voicePanel && !state.launcherDock
        val waveArrow by animateFloatAsState(
            if (deckAvailable && !state.isSideDocked) 1f else 0f,
            animationSpec = tween(if (reduceMotion) 0 else 150),
            label = "waveExpand",
        )
        val sideActionHeight by animateFloatAsState(
            targetValue = if (deckAvailable) 48f * d else 0f,
            animationSpec = tween(if (reduceMotion) 0 else 180),
            label = "sideActionHeight",
        )

        val pocketMinDp = when {
            !state.showsSidePocket -> 92f
            voicePanel -> 158f
            deckAvailable && (state.mode == PresentationMode.Working || state.mode == PresentationMode.Approval) -> 206f
            else -> 164f
        }
        val upper = statusBarTopPx / d + 8f
        val lower = (heightPx - max(navBarBottomPx, layoutInset.toFloat())) / d - 8f
        val restY = PrilivMotion.sideCenter(state.dockYFraction, heightPx - layoutInset, layoutInset.toFloat(),
            statusBarTopPx, (navBarBottomPx - layoutInset).coerceAtLeast(0f), 0f, d)
        val targetHeight = when {
            compact -> min(maxPocketHeight, CoilLayout.compactHeight * d)
            coils -> min(safeHeight, CoilLayout.height(screens.size, wideRail) * d)
            !state.showsSidePocket -> min(maxPocketHeight, pocketMinDp * d)
            else -> {
                val visibleHeight = pocketSize.height - if (voicePanel && !miniDeck) miniHeight else 0
                visibleHeight.toFloat().coerceIn(min(pocketMinDp * d, maxPocketHeight), maxPocketHeight)
            }
        }
        val targetCardHeight = if (!wideRail) 0f else if (hint != null || screenError != null) 158f * d else 262f * d
        val cardIndex = screens.indexOfFirst { it.sessionId == (hintId ?: previewId) }
        val cardTravel = ((targetHeight - targetCardHeight) * .5f - 72f * d).coerceAtLeast(0f)
        val cardTarget = if (!wideRail || cardIndex < 0 || targetHeight < CoilLayout.height(screens.size, false) * d) 0f else {
            ((CoilLayout.head + CoilLayout.pitch * (cardIndex + .5f)) * d - targetHeight * .5f).coerceIn(-cardTravel, cardTravel)
        }
        val showChat = state.isSideDocked && state.showsSidePocket && !rail
        val sideWave = if (showChat && reserveWave) (maxPocketHeight - targetHeight).coerceIn(0f, 54f * d) else 0f
        val target = PocketFrame(
            targetWidth, targetHeight + sideWave, targetCardHeight, cardTarget,
            if (wideRail) (targetWidth - CoilLayout.railWidth * d).coerceAtLeast(0f) else 0f,
            if (coils) 1f else 0f, if (compact) 1f else 0f, if (showChat) 1f else 0f, sideWave,
        )
        val animation = pocketMotion(target, reduceMotion)
        val motion by animation
        val heightLimit by rememberUpdatedState(safeHeight)
        val widthLimit by rememberUpdatedState(maxPocketWidth)
        val pocketHeight by remember(animation) { derivedStateOf { min(motion.height, heightLimit) } }
        val pocketWidth by remember(animation) { derivedStateOf { min(motion.width, widthLimit) } }
        val deckDock = state.dock
        val expand: () -> Unit = {
            val cur = controller.state.value
            if (otherHome && cur.dock == deckDock && !phys.dragging && !phys.flyingToDock && !phys.dismissing) {
                if (cur.canExpandWhileTyping(latestKeyboardConnected) && view.context.hasOtherHome()) {
                    stageState.origin = DeckOrigin(
                        panelY / heightPx, pocketWidth / widthPx, pocketHeight / heightPx, barHeight / heightPx,
                        imeBottom = imeBottomPx,
                    )
                    onOpenDeck()
                }
            }
        }
        val cardHeight by remember(animation) { derivedStateOf { min(motion.cardHeight, pocketHeight) } }
        val cardOffset by remember(animation) { derivedStateOf { motion.cardOffset } }
        val railOrigin by rememberUpdatedState(restY / d - GooseLiquidGeometry.SIDE_HEAD_LIFT_DP)
        val railLimit by rememberUpdatedState(lower)
        val railTop by remember(animation, upper, d) {
            derivedStateOf { CoilLayout.top(railOrigin, upper, railLimit, panelHeight = pocketHeight / d, expansion = motion.coils) * d }
        }

        fun sideExtension(open: Float = phys.pocketSp.value) = lerp(
            PrilivMotion.sideExtension(pocketHeight, open, d),
            CoilLayout.extension(pocketHeight / d) * d * open.coerceIn(0f, 1f),
            motion.rail,
        )

        fun sideHeadLift() =
            (GooseLiquidGeometry.SIDE_HEAD_LIFT_DP + phys.pocketSp.value.coerceIn(0f, 1f) * 4f) * d + sideExtension()

        fun sideActionTop() = pocketHeight * 0.5f - sideActionHeight

        fun sideRootY() = phys.hy + lerp(
            PrilivMotion.sideRoot(phys.pocketSp.value, sideExtension(), sideActionTop(), d),
            CoilLayout.rootOffset(pocketHeight / d) * d,
            motion.rail,
        )

        fun sideCenter(): Float {
            val inset = imeBottomPx.toFloat()
            val center = PrilivMotion.sideCenter(
                fraction = latestState.dockYFraction - .5f * motion.wave / heightPx,
                available = heightPx - inset,
                keyboard = inset,
                top = latestStatusTop,
                bottom = (latestNavBottom - inset).coerceAtLeast(0f),
                panelHeight = pocketHeight * phys.pocketSp.value.coerceIn(0f, 1f),
                density = d,
            )
            return lerp(center, railTop + sideHeadLift() + 60f * d, motion.rail)
        }

        LaunchedEffect(
            state.deck,
            live,
            state.content.micDenied || state.content.agentError != null,
            motionImpulse,
            voiceOwner,
            state.voiceSequence,
            history,
            reducedLevel,
            viewerVisible,
            gallery,
            rail,
            coils,
            keyboardMoving,
            reading,
            target,
            initializedUi,
            state.visible,
            state.activationSeq,
            draggingUi,
            keyboardLayoutKey,
            keyboardConnected,
            composerHeightPx,
            reduceMotion,
            state.dock,
            state.mode,
            state.agentThinking,
            state.dockYFraction,
            state.inputRequested,
            state.imeOpenInHostApp,
            bottomContentHeightPx,
            dismissingUi,
            widthPx,
            heightPx,
            navBarBottomPx,
        ) {
            if (!phys.initialized || !state.visible || viewerVisible) {
                if (!state.visible || viewerVisible) arrival?.cancel()
                if (gallery != null) {
                    touchRegion.expandFullScreen(widthPx.roundToInt(), heightPx.roundToInt(), focusable = true)
                }
                phys.beakWave.reset()
                phys.voiceEnv = 0f
                return@LaunchedEffect
            }
            while (true) {
                val lastNanos = phys.lastFrameNanos
                val now = withFrameNanos { it }
                if (phys.dismissing || live?.closed == true || live?.surface == CallSurface.Hidden) break
                val frameSeconds = GooseMotionController.travelSeconds(lastNanos, now)
                val dt = frameSeconds.coerceAtMost(.033f)
                phys.lastFrameNanos = now
                phys.timeSec += frameSeconds

                val cur = latestState
                if (live == null && phys.flyingToDock && cur.dock != controller.state.value.dock) continue
                val curReduce = latestReduceMotion
                val curImeBottom = imeBottomPx
                val kbOpen = curImeBottom > 0
                val curNavBottom = if (kbOpen && cur.isSideDocked) 0f else latestNavBottom
                val desiredDockY = sideCenter()

                var neckInFlight = phys.dragging || phys.flyingToDock
                phys.neckMotion.step(frameSeconds, enabled = !latestRail && !curReduce && !neckInFlight,
                    allowIdle = latestRest, sleeping = phys.sleepMorph > .5f)
                val sideIdle = !latestRail && !neckInFlight && cur.isSideDocked && cur.mode == PresentationMode.Idle
                phys.sideIdleElapsedSec = if (sideIdle) phys.sideIdleElapsedSec + dt else 0f
                val sleep = sideIdle && (curReduce || phys.sideIdleElapsedSec >= GooseMotionController.SIDE_IDLE_SLEEP_DELAY_SEC)
                val sleepTarget = if (sleep) 1f else 0f
                phys.sleepMorph = if (curReduce) sleepTarget else GooseMotionController.approachValue(
                    phys.sleepMorph, sleepTarget, dt, durationSec = if (sleep) 0.30f else 0.11f,
                )
                phys.dragWave = if (curReduce) 0f else GooseMotionController.approachValue(
                    phys.dragWave, if (neckInFlight) 1f else 0f, dt, durationSec = 0.10f,
                )
                val voiceMotion = showingReply || cur.mode == PresentationMode.Listening || cur.mode == PresentationMode.Speaking
                val activeMotion = voiceMotion ||
                    (cur.mode == PresentationMode.Working && !latestRail) ||
                    neckInFlight
                val tgtMorph = when {
                    curReduce -> 0f
                    cur.mode == PresentationMode.Stealth -> 0f
                    neckInFlight -> 0.85f
                    activeMotion -> 0.65f
                    else -> 0f
                }
                phys.morphWave = GooseMotionController.approachValue(phys.morphWave, tgtMorph, dt, durationSec = 0.35f)
                val perimeterTarget = if (voiceMotion && !neckInFlight) 0f else tgtMorph
                phys.smoothInten = GooseMotionController.smoothIntensity(phys.smoothInten, perimeterTarget, dt)

                val rootForEnergy = PerimeterTrack.sampleSmoothRoot(phys.sRoot, widthPx, heightPx, 36f * d)
                val stretchDistPx = hypot((phys.hx - rootForEnergy.x).toDouble(), (phys.hy - rootForEnergy.y).toDouble()).toFloat()
                val curSpeedPx = hypot(phys.vx.toDouble(), phys.vy.toDouble()).toFloat()
                val rawPullTarget = when {
                    curReduce -> 0f
                    neckInFlight -> ((stretchDistPx / (170f * d)) + (curSpeedPx / (1100f * d))).coerceIn(0f, 1.35f)
                    cur.mode == PresentationMode.Working -> 0.35f
                    cur.mode == PresentationMode.Listening || cur.mode == PresentationMode.Speaking -> 0.20f + phys.voiceEnv * 0.32f
                    else -> 0f
                }
                phys.smoothPull = GooseMotionController.smoothPullEnergy(phys.smoothPull, rawPullTarget, dt)
                if (!curReduce) {
                    phys.wavePhase = GooseMotionController.integrateWavePhase(phys.wavePhase, frameSeconds, phys.smoothPull)
                }

                val restBar = bottomHeight(curNavBottom, latestBottomContentHeight + bottomAdjustment.roundToInt())
                val typingBar = if (live?.miniDeck == true) {
                    val available = heightPx - curImeBottom - latestStatusTop - 8f * d + curNavBottom
                    min(restBar, available.coerceAtLeast(curNavBottom))
                } else max(112f * d, composerHeightPx + 36f * d) + curNavBottom
                val bottom = cur.dock == DockEdge.Bottom
                val morph = phys.bottomMorph
                if (curReduce || !neckInFlight) morph.settle(false)
                else if (phys.dragging || !bottom) morph.step(false, frameSeconds)
                val tgtBotBar = when {
                    bottom -> keyboard.blend(restBar, typingBar)
                    morph.progress > 0f -> phys.botBarSp.value
                    else -> 0f
                }

                if (!phys.dragging) {
                    when (cur.dock) {
                        DockEdge.Bottom -> {
                            val liveBobX = if (!curReduce && (cur.mode == PresentationMode.Listening || cur.mode == PresentationMode.Speaking)) {
                                sin(phys.timeSec * 4.2f) * 2.0f * d
                            } else {
                                0f
                            }
                            val liveBobY = if (!curReduce && activeMotion) sin(phys.timeSec * 2.3f) * 1.1f * d else 0f
                            val barRef = when {
                                neckInFlight || keyboardMoving -> tgtBotBar
                                else -> phys.botBarSp.value
                            }
                            val pose = bottomPose(barRef, curNavBottom)
                            phys.tx = pose.headX * d - liveBobX
                            phys.ty = heightPx - curNavBottom - pose.lift * d + liveBobY
                            phys.facing = -1f
                        }
                        DockEdge.Right -> {
                            val reach = if (cur.mode == PresentationMode.Stealth) 8f else lerp(GooseLiquidGeometry.sideReach(phys.sleepMorph), CoilLayout.railWidth * .5f - 3f, motion.coils)
                            val sleepDrop = phys.sleepMorph * 3.2f * d
                            phys.tx = widthPx - reach * d
                            phys.ty = desiredDockY + sleepDrop
                            phys.facing = -1f
                        }
                        DockEdge.Left -> {
                            val reach = if (cur.mode == PresentationMode.Stealth) 8f else lerp(GooseLiquidGeometry.sideReach(phys.sleepMorph), CoilLayout.railWidth * .5f - 3f, motion.coils)
                            val sleepDrop = phys.sleepMorph * 3.2f * d
                            phys.tx = reach * d
                            phys.ty = desiredDockY + sleepDrop
                            phys.facing = 1f
                        }
                    }
                    phys.worldRotRad = GooseMotionController.approachAngle(phys.worldRotRad, 0f, dt, tauSec = 0.14f)
                } else {
                    val root = PerimeterTrack.sampleSmoothRoot(phys.sRoot, widthPx, heightPx, 36f * d)
                    val (nextFacing, targetRot) = GooseMotionController.computeDragHeading(
                        dx = phys.tx - phys.hx,
                        dy = phys.ty - phys.hy,
                        vx = phys.vx,
                        vy = phys.vy,
                        currentFacing = phys.facing,
                        density = d,
                        neckDx = root.x - phys.hx,
                        neckDy = root.y - phys.hy,
                    )
                    phys.facing = nextFacing
                    phys.worldRotRad = GooseMotionController.approachAngle(phys.worldRotRad, targetRot, dt, tauSec = 0.10f)
                }

                val drag = phys.activeSnapshot
                phys.targetWall = when {
                    !phys.dragging -> cur.dock.toPerimeterWall()
                    drag != null && GooseGestureClassifier.pullingThroughBottom(drag, phys.fingerX, phys.fingerY) -> PerimeterWall.Bottom
                    else -> PerimeterTrack.resolveAnchorWall(
                        phys.fingerX, phys.fingerY, widthPx, heightPx, phys.targetWall,
                        drag?.originWall,
                        drag?.pullSnapY ?: (heightPx - max(tgtBotBar + 24f * d, 136f * d)),
                        topBand = latestStatusTop + 112f * d,
                        sideMargin = 36f * d,
                        camera = latestCamera,
                    )
                }
                val sideDeparture = phys.flyingToDock && !bottom && morph.progress > 0f
                val wall = if (morph.progress > 0f) PerimeterWall.Bottom else phys.targetWall
                val goalY = if (phys.flyingToDock && cur.isSideDocked) phys.ty - sideHeadLift() else phys.ty
                val aimX = if (phys.dragging) phys.fingerX else phys.tx
                val rootX = if (morph.progress > 0f) {
                    val corners = cornerRadiiProvider()
                    val limit = min(widthPx, heightPx) * .45f
                    aimX.coerceIn(min(corners.bottomLeft, limit), widthPx - min(corners.bottomRight, limit))
                } else aimX
                val goalS = PerimeterTrack.wallToPerimeterS(
                    wall, rootX,
                    if (phys.dragging) phys.fingerY else goalY,
                    widthPx, heightPx, 0f, 0f,
                )
                if (neckInFlight) {
                    if (phys.flyingToDock && phys.flightAge == 0f && cur.isSideDocked && !curReduce) {
                        val root = PerimeterTrack.edgePoint(phys.glide.tip, widthPx, heightPx, cornerRadiiProvider())
                        phys.upperThrow = UpperThrow.start(
                            phys.glide.tip, goalS, widthPx, heightPx, root, latestCamera?.jump, phys.hx, phys.hy,
                        )
                    }
                    if (curReduce) phys.glide.begin(goalS) else {
                        phys.glide.advance(goalS, perimLen, d, frameSeconds, latestCamera)
                    }
                    phys.sRoot = phys.glide.tip
                    val tip = PerimeterTrack.samplePerimeter(phys.glide.tip, widthPx, heightPx)
                    phys.anchorWall = tip.wall
                    latestCamera?.followEdge(phys.glide.tip, perimLen, 3.15f * d, phys.timeSec)
                } else {
                    phys.anchorWall = wall
                    phys.sRoot = goalS
                }

                if (phys.dragging) {
                    phys.arrival = if (curReduce || phys.anchorWall != cur.dock.toPerimeterWall()) 0f
                        else GooseMotionController.approachValue(phys.arrival, 0f, frameSeconds, durationSec = .10f)
                    val follow = if (curReduce) 1f else 1f - exp(-frameSeconds / 0.026f)
                    val grab = if (drag == null) 0f else morph.progress
                    val targetX = lerp(phys.tx, phys.grabX + phys.fingerX, grab)
                    val targetY = lerp(phys.ty, phys.grabY + phys.fingerY, grab)
                    val dx = (targetX - phys.hx) * follow
                    phys.vx = (latestCamera?.headStep(dx, targetY, d, frameSeconds) ?: dx) / frameSeconds
                    val speedLimit = if (curReduce) Float.MAX_VALUE else 2150f * d
                    phys.vx = phys.vx.coerceIn(-speedLimit, speedLimit)
                    phys.vy = ((targetY - phys.hy) * follow / frameSeconds).coerceIn(-speedLimit, speedLimit)
                    phys.hx += phys.vx * frameSeconds
                    phys.hy += phys.vy * frameSeconds
                } else if (phys.flyingToDock) {
                    val held = phys.upperThrow?.head(
                        PerimeterTrack.edgePoint(phys.glide.tip, widthPx, heightPx, cornerRadiiProvider()),
                        latestCamera?.jump, widthPx, heightPx, d, phys.flightAge + frameSeconds,
                        wall, phys.glide.arrived(goalS, perimLen, d),
                    )
                    if (held != null) {
                        phys.vx = (held.x - phys.hx) / frameSeconds
                        phys.vy = (held.y - phys.hy) / frameSeconds
                        phys.hx = held.x
                        phys.hy = held.y
                    } else {
                        if (phys.upperThrow != null) {
                            phys.upperThrow = null
                            phys.flightAge = 0f
                        }
                        val tip = PerimeterTrack.sampleSmoothRoot(phys.glide.tip, widthPx, heightPx, 90f * d)
                        val remaining = abs(PerimeterTrack.shortestPerimDelta(phys.glide.tip, goalS, perimLen))
                        val along = (remaining / (78f * d)).coerceIn(0f, 1f)
                        val follow = if (sideDeparture) 1f else along * along * (3f - 2f * along)
                        val lens = latestCamera
                        val clearTop = if (lens != null && !lens.wide) lens.cy + lens.radius + 68f * d else latestStatusTop + 38f * d
                        val pathX = (tip.x + tip.nx * 38f * d).coerceIn(32f * d, widthPx - 32f * d)
                        val pathY = (tip.y + tip.ny * 38f * d).coerceIn(clearTop, heightPx - 40f * d)
                        val rate = 1f - exp(-frameSeconds * 22f)
                        val dx = (phys.tx + (pathX - phys.tx) * follow - phys.hx) * rate
                        val dy = (goalY + (pathY - goalY) * follow - phys.hy) * rate
                        val limit = 1850f * d * frameSeconds
                        phys.vx = dx.coerceIn(-limit, limit) / frameSeconds
                        phys.vy = dy.coerceIn(-limit, limit) / frameSeconds
                        phys.hx += phys.vx * frameSeconds
                        phys.hy += phys.vy * frameSeconds
                    }
                    phys.flightAge += frameSeconds
                } else {
                    val pStiff = if (curReduce) 420f else 165f
                    val pDamp = if (curReduce) 42f else 14.5f
                    phys.vx += ((phys.tx - phys.hx) * pStiff - phys.vx * pDamp) * dt
                    phys.hx += phys.vx * dt
                    if (cur.isSideDocked) {
                        phys.vy = 0f
                        phys.hy = phys.ty
                    } else {
                        phys.vy += ((phys.ty - phys.hy) * pStiff - phys.vy * pDamp) * dt
                        phys.hy += phys.vy * dt
                    }
                }

                if (phys.flyingToDock) {
                    val distToTarget = hypot(phys.hx - phys.tx, phys.hy - goalY)
                    val side = cur.isSideDocked && cur.mode != PresentationMode.Stealth
                    val remaining = abs(PerimeterTrack.shortestPerimDelta(phys.glide.tip, goalS, perimLen))
                    val gap = max(distToTarget, remaining) / d
                    val approaching = side && morph.progress == 0f && phys.anchorWall == wall && phys.upperThrow == null && gap < 80f
                    if (bottom && !curReduce && (morph.progress > 0f || phys.anchorWall == wall && gap < 100f)) {
                        morph.step(true, frameSeconds)
                    }
                    phys.arrivalAge = if (approaching) phys.arrivalAge + frameSeconds else 0f
                    phys.arrival = GooseMotionController.sideArrival(phys.arrivalAge, gap)
                    val reached = if (side) {
                        phys.arrival >= .999f && gap <= .25f
                    } else {
                        (!bottom || morph.progress >= 1f) && distToTarget <= 1.5f * d && phys.glide.arrived(goalS, perimLen, d)
                    }
                    if (curReduce || reached) {
                        phys.hy = phys.ty
                        phys.vx = 0f
                        phys.vy = 0f
                        phys.flyingToDock = false
                        phys.arrival = 0f
                        phys.arrivalAge = 0f
                        morph.settle(false)
                        neckInFlight = false
                        flyingUi = false
                        if (!curReduce) {
                            phys.landingSquashSec = 0f
                            phys.crownYSp.impulse(-56f * d)
                            if (bottom) phys.impactWave = 2f * d
                        }
                        if (cur.prefs.hapticsEnabled) {
                            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        }
                    }
                }

                phys.midLagX.step((-phys.vx * 0.06f).coerceIn(-32f * d, 32f * d), dt)
                phys.midLagY.step((-phys.vy * 0.06f).coerceIn(-32f * d, 32f * d), dt)
                val targetCrownRot = when {
                    phys.dragging || phys.flyingToDock -> (-phys.vx * 0.00085f / d).coerceIn(-0.38f, 0.38f)
                    cur.mode == PresentationMode.Working && !curReduce -> sin(phys.timeSec * 5.2f) * 0.09f
                    cur.isSideDocked && phys.sleepMorph > 0.5f -> if (cur.dock == DockEdge.Right) -0.18f else 0.18f
                    else -> 0f
                }
                val elapsed = phys.catchSec
                phys.catchSec = if (curReduce || neckInFlight) 1f else (elapsed + dt).coerceAtMost(1f)
                if (elapsed < 0.124f && phys.catchSec >= 0.124f && phys.catchSec < 1f) {
                    phys.crownYSp.impulse(-112f * phys.catchStrength * d)
                    phys.crownRotSp.impulse(-1.85f * phys.catchStrength)
                }
                phys.crownRotSp.step(targetCrownRot, dt)
                phys.crownYSp.step(0f, dt)
                phys.impactWave *= 0.055f.pow(dt)
                phys.beakPulse *= 0.015f.pow(dt)
                if (phys.landingSquashSec < GooseMotionController.LANDING_SQUASH_DURATION_SEC) {
                    phys.landingSquashSec += dt
                }
                if (phys.headShakeSec < GooseMotionController.HEAD_SHAKE_DURATION_SEC) {
                    phys.headShakeSec += dt
                }
                if (phys.wakeElapsedSec < WAKE_BURST_SEC) {
                    phys.wakeElapsedSec += dt
                }
                if (phys.doneElapsedSec < DONE_BURST_SEC) {
                    phys.doneElapsedSec += dt
                }
                if (phys.pokeElapsedSec < POKE_BURST_SEC) {
                    phys.pokeElapsedSec += dt
                }
                phys.ripple.step(dt)

                val input = controller.state.value
                val activeInput = voicePanel && input.presentationMode == PresentationMode.Listening &&
                    cur.voiceSequence == input.voiceSequence
                val playing = showingReply && speaker.speaking && speaker.readout === voiceOwner
                val audible = input.visible && !input.dismissRequested && (activeInput || playing)
                phys.voiceEnv = if (live != null) phys.beakWave.stepCall(
                    now / 1_000_000L, live,
                    !neckInFlight && !latestRail && !keyboardMoving && (!cur.sideMinimized || source?.active == true), curReduce,
                ) else phys.beakWave.step(
                    now = System.nanoTime() / 1_000_000L,
                    owner = if (audible) voiceOwner else null,
                    conversation = latestHistory,
                    sequence = cur.voiceSequence,
                    reading = playing,
                    measured = activeInput || speaker.edgeSpeaking,
                    amplitude = when {
                        curReduce -> reducedLevel
                        activeInput -> input.voiceAmplitude
                        playing -> speaker.playbackLevel()
                        else -> 0f
                    },
                    words = speaker.words,
                    expanded = !neckInFlight && !latestRail && !keyboardMoving && !cur.inputRequested &&
                        !cur.sideMinimized && !cur.imeOpenInHostApp && !kbOpen,
                    reduced = curReduce,
                    input = if (activeInput) controller.voiceLevels else null,
                )
                val hearing = live?.hearing ?: drawnPose.followAssistant(
                    activeInput && !cur.sideMinimized, input.voiceAmplitude, playing || cur.mode == PresentationMode.Speaking,
                )
                val emotion = GooseEmotionResolver.resolve(
                    mode = cur.mode,
                    isSideDocked = cur.isSideDocked,
                    neckInFlight = neckInFlight,
                    outwardDismissProg = phys.dragOutwardProg,
                    sleepMorph = phys.sleepMorph,
                    micDenied = cur.content.micDenied || cur.content.agentError != null || cur.content.agentUnavailable,
                    agentThinking = cur.showsThinking && cur.content.activeToolStep?.running != true,
                    wakeActive = phys.wakeElapsedSec < WAKE_BURST_SEC,
                    doneActive = phys.doneElapsedSec < DONE_BURST_SEC,
                    pokeActive = phys.pokeElapsedSec < POKE_BURST_SEC,
                    pokeCombo = phys.pokeCombo,
                    inputRequested = cur.inputRequested,
                    call = live?.emotion ?: when {
                        cur.sideMinimized -> null
                        cur.content.agentError != null || cur.content.agentUnavailable -> GooseEmotion.Error
                        playing -> GooseEmotion.Speak
                        else -> null
                    },
                )

                val span = if (cur.isSideDocked) pocketWidth else widthPx
                if (!neckInFlight) drawnPose.width = min(span, 460f * d)
                val room = if (cur.isSideDocked) pocketHeight else phys.botBarSp.value - curNavBottom
                val welcome = live?.welcoming == true && !cur.isSideDocked
                val listening = if (live == null) {
                    activeInput && emotion == GooseEmotion.Listen
                } else {
                    live.ready && live.emotion == GooseEmotion.Listen || welcome && live.emotion == GooseEmotion.Wake
                }
                val occupied = reading || live?.screensOpen == true || cur.inputRequested ||
                    live == null && cur.imeOpenInHostApp
                val wasArriving = arrival?.active == true
                arrival?.frame(now, cur.dock, widthPx, heightPx, d,
                    !curReduce && !occupied && !latestRail && !kbOpen && !neckInFlight &&
                        !phys.dismissing && source == null && !cur.dismissRequested)
                if (!wasArriving && arrival?.active == true && !arrival.side && cur.prefs.activationRipple) phys.startRipple(d)
                val hasRoom = source?.active != true && !occupied && !latestRail && !cur.sideMinimized && !kbOpen &&
                    !neckInFlight && !phys.dismissing && span >= 234f * d && room >= 135f * d
                val busy = if (live == null) !listening || playing else live.closed || live.muted || live.audible ||
                    live.working || live.pending != null || live.status != 0
                val crown = drawnPose.crown
                if (!hasRoom || curReduce || live?.closed == true || viewerVisible) {
                    crown.reset(keepMove = !curReduce && hearing && !busy && !viewerVisible && !occupied && !phys.dismissing)
                } else {
                    val mid = when (cur.dock) {
                        DockEdge.Left -> span * .5f
                        DockEdge.Right -> widthPx - span * .5f
                        DockEdge.Bottom -> widthPx * .5f
                    }
                    val top = if (cur.isSideDocked) phys.hy - room * .5f else heightPx - phys.botBarSp.value
                    val lane = if (live == null && activeInput) phys.beakWave.inputBounds() else null
                    crown.place(mid, top, span, room, d, lane)
                    crown.step(frameSeconds, live?.ready != false && hearing, busy, live?.microphone?.bands, input.voiceAmplitude)
                }
                val empty = live != null || cur.content.liveTranscript.isBlank()
                drawnPose.step(frameSeconds, listening && empty && !hearing && !busy && hasRoom, curReduce, welcome)
                phys.face.step(emotion, dt, latestRest && phys.pokeElapsedSec >= POKE_BURST_SEC &&
                    phys.doneElapsedSec >= DONE_BURST_SEC, curReduce, phys.flyingToDock, phys.landingSquashSec,
                    attentive = hearing, level = phys.voiceEnv, live = live, pause = drawnPose)
                val (squashDepth, squashSpan) = if (curReduce) 1f to 1f else GooseMotionController.landingSquashScale(phys.landingSquashSec)

                val baseDepth = when {
                    cur.dock == DockEdge.Bottom -> GooseLiquidGeometry.SIDE_IDLE_DEPTH_DP * d
                    cur.mode == PresentationMode.Stealth -> 14f * d
                    else -> GooseLiquidGeometry.sideDepth(phys.sleepMorph) * d
                }
                val baseSpan = when {
                    cur.dock == DockEdge.Bottom -> GooseLiquidGeometry.SIDE_IDLE_SPAN_DP * d
                    cur.mode == PresentationMode.Stealth -> 42f * d
                    else -> GooseLiquidGeometry.SIDE_IDLE_SPAN_DP * d
                }
                val tgtDepth = baseDepth * squashDepth
                val tgtSpan = baseSpan * squashSpan
                val tgtPocket = if (!neckInFlight && (cur.showsSidePocket || latestRail)) 1f else 0f

                if (curReduce) {
                    phys.depthSp.snap(tgtDepth)
                    phys.spanSp.snap(tgtSpan)
                    phys.pocketSp.snap(tgtPocket)
                    phys.botBarSp.snap(tgtBotBar)
                } else {
                    phys.depthSp.step(tgtDepth, dt)
                    phys.spanSp.step(tgtSpan, dt)
                    if (phys.pocketSp.isSettled(tgtPocket, .001f, .01f)) {
                        phys.pocketSp.snap(tgtPocket)
                    } else {
                        val steps = if (dt > .02f) 3 else 2
                        repeat(steps) { phys.pocketSp.step(tgtPocket, dt / steps) }
                        if (tgtPocket == 0f && phys.pocketSp.value < 0f) phys.pocketSp.snap(0f)
                    }
                    if (keyboardMoving && cur.dock == DockEdge.Bottom && !neckInFlight) {
                        phys.botBarSp.snap(tgtBotBar)
                    } else {
                        phys.botBarSp.step(tgtBotBar, dt)
                    }
                }

                val fixed = cur.isSideDocked && cur.mode != PresentationMode.Stealth &&
                    !neckInFlight && phys.pocketSp.value >= 1f
                val cached = fixed && phys.fixedSide == cur.dock && phys.fixedRail == latestRail && phys.fixedY == desiredDockY &&
                    phys.fixedWidth == pocketWidth && phys.fixedHeight == pocketHeight &&
                    phys.fixedCardOffset == cardOffset && phys.fixedCardHeight == cardHeight && phys.fixedCardOverhang == motion.cardOverhang &&
                    phys.fixedViewport == widthPx && phys.fixedDensity == d
                if (!cached && !neckInFlight) {
                    phys.lastMainOps = computeMainContourOps(phys, cur, widthPx, heightPx, d, desiredDockY, pocketWidth, pocketHeight, cardHeight, cardOffset, motion.cardOverhang)
                    phys.fixedSide = if (fixed) cur.dock else null
                    phys.fixedRail = latestRail
                    phys.fixedY = desiredDockY
                    phys.fixedWidth = pocketWidth
                    phys.fixedHeight = pocketHeight
                    phys.fixedCardOffset = cardOffset
                    phys.fixedCardHeight = cardHeight
                    phys.fixedCardOverhang = motion.cardOverhang
                    phys.fixedViewport = widthPx
                    phys.fixedDensity = d
                    GooseFacePainter.fillPath(phys.lastMainOps, phys.clip)
                }
                val ops = phys.lastMainOps
                if (source?.active == true) {
                    touchRegion.expandFullScreen(widthPx.roundToInt(), heightPx.roundToInt(), false)
                } else if (phys.flyingToDock) {
                    touchRegion.followHead(phys.hx, phys.hy, 48f * d)
                } else if (!neckInFlight) {
                    touchRegion.updateFromOps(
                        ops = ops,
                        trackShape = latestCoils || motion.coils > 0f,
                        width = widthPx.roundToInt(),
                        height = heightPx.roundToInt(),
                        marginPx = if (cur.isSideDocked) 6f * d else 5f * d,
                        focusable = latestKeyboardConnected,
                        offsetY = if (cur.dock == DockEdge.Bottom) keyboard.offsetPx else 0,
                    )
                }
                if (curReduce && !neckInFlight) {
                    phys.hx = phys.tx
                    phys.hy = phys.ty
                    phys.crownYSp.snap(0f)
                    phys.crownRotSp.snap(0f)
                    frameTick++
                    break
                }

                if (!activeMotion && !keyboardMoving) {
                    val waitingForSleep = sideIdle && phys.sideIdleElapsedSec < SIDE_SLEEP_PARK_SEC
                    val settledNow = !waitingForSleep && !phys.neckMotion.active &&
                        drawnPose.amount == 0f && drawnPose.crown.open == 0f &&
                        !phys.face.animating &&
                        motion == target &&
                        phys.catchSec >= 1f &&
                        phys.botBarSp.isSettled(tgtBotBar) &&
                        !phys.ripple.active &&
                        phys.landingSquashSec >= GooseMotionController.LANDING_SQUASH_DURATION_SEC &&
                        phys.headShakeSec >= GooseMotionController.HEAD_SHAKE_DURATION_SEC &&
                        phys.wakeElapsedSec >= WAKE_BURST_SEC &&
                        phys.doneElapsedSec >= DONE_BURST_SEC &&
                        phys.pokeElapsedSec >= POKE_BURST_SEC &&
                        abs(phys.impactWave) < 0.2f &&
                        phys.smoothInten < 0.015f &&
                        phys.smoothPull < 0.015f &&
                        abs(phys.hx - phys.tx) < 0.5f &&
                        abs(phys.hy - phys.ty) < 0.5f &&
                        phys.depthSp.isSettled(tgtDepth) &&
                        phys.pocketSp.isSettled(tgtPocket, 0.01f, 0.05f) &&
                        phys.crownYSp.isSettled(0f)

                    if (settledNow) {
                        frameTick++
                        if (cur.isSideDocked) {
                            phys.lastFrameNanos = 0L
                            break
                        }
                        delay(20L)
                        continue
                    }
                }
                frameTick++
            }
        }

        LaunchedEffect(
            initializedUi,
            viewerVisible,
            state.dock,
            state.mode,
            state.inputRequested,
            state.dockYFraction,
            draggingUi,
            flyingUi,
            dismissingUi,
            bottomContentHeightPx,
            widthPx,
            heightPx,
            navBarBottomPx,
            keyboardLayoutKey,
        ) {
            if (viewerVisible) {
                onUpdateSideExclusion(null)
                return@LaunchedEffect
            }
            if (!phys.initialized || phys.dragging || phys.flyingToDock || phys.dismissing) return@LaunchedEffect
            snapshotFlow {
                if (state.isSideDocked) (panelY - sideExtension(panelOpen)).roundToInt() else 0
            }.collect { y ->
                onUpdateSideExclusion(
                    VisTouchPolicy.computeSideExclusionRect(
                        edge = state.dock.toPerimeterWall(),
                        centerY = y.toFloat(),
                        width = widthPx.roundToInt(),
                        height = heightPx.roundToInt(),
                        density = d,
                    ),
                )
            }
        }

        val inputState = state.copy(
            inputText = activeTab?.assistantDraft ?: state.inputText,
        )
        val changeInput: (String) -> Unit = { text ->
            if (activeTab != null) activeTab.assistantDraft = text else controller.updateInputText(text)
        }
        val submitInput: (String) -> Unit = { text ->
            onAskPrompt(text) {
                val current = controller.state.value
                if (live != null && latestHistory === history) live.typeInDeck(false)
                else if (latestHistory === history && current.inputRequested && current.deck == DeckStage.Compact &&
                    current.inputRequestSeq == state.inputRequestSeq && current.activationSeq == state.activationSeq &&
                    current.visible && !current.dismissRequested
                ) controller.requestTextInput(false)
            }
        }
        val bodyReveal = remember { Animatable(1f) }
        val speechClearance by animateFloatAsState(
            targetValue = if (showingReply) 1f else 0f,
            animationSpec = tween(if (reduceMotion) 0 else 180),
            label = "speechClearance",
        )
        val replySpace = with(phys.beakWave) {
            Modifier.replySpace { if (voicePanel) 0f else speechClearance }
        }
        var lastVoicePanel by remember { mutableStateOf(voicePanel) }
        val leaving = dismissingUi || state.dismissRequested || state.sideMinimized
        LaunchedEffect(voicePanel, reduceMotion, leaving) {
            if (lastVoicePanel != voicePanel && !reduceMotion && !leaving) {
                lastVoicePanel = voicePanel
                bodyReveal.snapTo(.65f)
                bodyReveal.animateTo(1f, tween(180))
            } else {
                lastVoicePanel = voicePanel
                bodyReveal.snapTo(1f)
            }
        }

        val colors = LocalNothingSurfaceColors.current

        val showBottomContent = initializedUi && !draggingUi && !flyingUi && state.showsBottomBlackSpace
        val contentReveal by animateFloatAsState(
            targetValue = if (showBottomContent) 1f else 0f,
            animationSpec = if (reduceMotion) tween(0) else spring(dampingRatio = 0.82f, stiffness = 420f),
            label = "bottomContentReveal",
        )
        fun bottomAlpha(): Float {
            val lift = if (draggingUi) {
                frameTick
                ((phys.bottomMorph.progress - .7f) / .3f).coerceIn(0f, 1f)
            } else 1f
            return contentReveal * bodyReveal.value * lift
        }
        val sidePocketReveal by remember(animation, leaving, rail) {
            derivedStateOf {
                when {
                    !initializedUi || draggingUi || flyingUi -> 0f
                    leaving && !rail -> panelOpen
                    else -> motion.chat
                }
            }
        }
        val railVisible by remember(animation) { derivedStateOf { motion.rail > 0f } }

        val showExpand = !leaving && deckAvailable &&
            (showChat && sidePocketReveal > .95f || showBottomContent && contentReveal > .95f && waveArrow > 0f)
        @Composable
        fun WithMiniDeck(side: Boolean, controls: @Composable () -> Unit) {
            if (!voicePanel) {
                controls()
                return
            }
            val progress = animateFloatAsState(
                if (miniDeck) 1f else 0f, tween(if (reduceMotion) 0 else if (miniDeck) 230 else 130),
                label = "miniDeckReveal",
            )
            val retain by remember { derivedStateOf { progress.value > 0f } }
            val panel = if (side && live != null) {
                val width = callPocketContentWidth((maxPocketWidth / d).dp, miniDeck || retain)
                Modifier.widthIn(max = width).fillMaxWidth()
            } else Modifier
            Column(
                modifier = panel,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (miniDeck || retain && (side || live != null)) {
                    DisposableEffect(side) { onDispose { if (side) miniHeight = 0 } }
                    val lane = if (live != null) phys.beakWave.lane else Modifier
                    val padding = if (side) Modifier else Modifier.absolutePadding(left = 12.dp, right = PrilivMotion.BOTTOM_RAIL_DP.dp + if (live == null) 0.dp else 6.dp)
                    Box(
                        Modifier.weight(1f, fill = false).heightIn(max = 262.dp).fillMaxWidth()
                            .onSizeChanged { if (side) miniHeight = it.height }
                            .then(padding).then(lane)
                            .graphicsLayer {
                                val open = if (side && live != null) {
                                    val controlsHeight = (pocketSize.height - miniHeight).coerceAtLeast(0)
                                    val room = (pocketHeight - controlsHeight) / size.height.coerceAtLeast(1f)
                                    min(progress.value, ((room - .4f) / .56f).coerceIn(0f, 1f))
                                } else progress.value
                                alpha = open
                                translationY = (1f - open) * 10f * d
                            }
                            .pocketActions(miniDeck)
                            .padding(bottom = 6.dp).clipToBounds(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (history.entries.isEmpty()) {
                            androidx.compose.material3.Text(
                                stringResource(dev.omalauncher.R.string.deck_empty_title),
                                modifier = Modifier.padding(vertical = 22.dp),
                                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            AssistantHistoryList(history, runtime, onOpenSettings, pocket = side)
                        }
                    }
                }
                if (live != null && miniDeck && live.typing && historyTab != null && activeTab === historyTab) {
                    val margin = if (side) Modifier else Modifier.absolutePadding(left = 12.dp, right = PrilivMotion.BOTTOM_RAIL_DP.dp)
                    Column(margin.padding(bottom = 6.dp)) {
                        CompactPromptComposerRow(
                            runtime, history, deviceControl, inputState.copy(mode = PresentationMode.Idle),
                            changeInput, submitInput, live::typeInDeck, {}, {}, fillPocket = true, textOnly = true,
                        )
                    }
                }
                controls()
            }
        }

        fun singleTap(cur: AssistantOverlayState) {
            if (live != null) toggleSidePocket() else if (cur.dock == DockEdge.Bottom) {
                if (!latestReduceMotion) {
                    phys.pokeCombo = (phys.pokeCombo % NeckTrick.entries.size) + 1
                    phys.neckMotion.play(NeckTrick.entries[phys.pokeCombo - 1])
                    phys.pokeElapsedSec = 0f
                }
                motionImpulse++
                phys.crownYSp.impulse(-95f * d)
                phys.beakPulse = 0.88f
                phys.impactWave = max(phys.impactWave, 10f * d)
                if (cur.prefs.hapticsEnabled) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                if (cur.mode == PresentationMode.Idle || cur.mode == PresentationMode.Dialog && !cur.inputRequested) {
                    onStartListening()
                }
                frameTick++
            } else {
                toggleSidePocket()
            }
        }

        fun flyToSide(edge: DockEdge, y: Float, vx: Float, vy: Float) {
            val reach = GooseLiquidGeometry.SIDE_IDLE_REACH_DP * d
            phys.tx = if (edge == DockEdge.Right) widthPx - reach else reach
            phys.ty = y
            phys.vx = vx * .55f
            phys.vy = vy * .55f
            phys.flyingToDock = !latestReduceMotion
            flyingUi = phys.flyingToDock
            changeDock(edge, y / heightPx)
        }

        val outsideEnabled = live != null && !live.closed && live.surface == CallSurface.Tide &&
            !miniDeck && !live.typing && !coils && !viewerVisible && !draggingUi && !flyingUi &&
            !dismissingUi && !state.dismissRequested && !keyboardVisible
        val gestures = WindowInsets.systemGestures
        val layout = LocalLayoutDirection.current
        val outside = if (outsideEnabled) android.graphics.Rect(
            gestures.getLeft(density, layout),
            max(gestures.getTop(density), statusBarTopPx.roundToInt()),
            widthPx.roundToInt() - gestures.getRight(density, layout),
            heightPx.roundToInt() - max(gestures.getBottom(density), navBarBottomPx.roundToInt()),
        ) else null
        androidx.compose.runtime.DisposableEffect(touchRegion, outside) {
            touchRegion.watchOutside(outside)
            onDispose { touchRegion.watchOutside(null) }
        }
        val tuckRight by rememberUpdatedState<() -> Unit>({
            if (live != null && !live.closed && outsideEnabled && live.surface == CallSurface.Tide &&
                !phys.dragging && !phys.flyingToDock && !phys.dismissing) {
                if (live.pause.headCell > 0f && live.pause.amount > 0f) {
                    phys.hx = live.pause.headX
                    phys.hy = live.pause.headY
                }
                live.pause.clearPose()
                phys.lastFrameNanos = 0L
                phys.flightAge = 0f
                phys.upperThrow = null
                phys.bottomMorph.settle(!latestReduceMotion)
                phys.glide.begin(phys.sRoot)
                val top = minOf(heightPx / 2f, latestStatusTop + 104f * d)
                val bottom = max(top, heightPx - latestNavBottom - 104f * d)
                flyToSide(DockEdge.Right, (live.sideY * heightPx).coerceIn(top, bottom), phys.vx, phys.vy)
            }
        })
        val tap by rememberUpdatedState(::singleTap)
        val doubleTap by rememberUpdatedState(::toggleMiniDeck)
        StageBody(
            modifier = Modifier
                .fillMaxSize()
                .callActions(live, voicePanel, miniDeck, ::toggleSidePocket, ::toggleMiniDeck, tuckRight.takeIf { outsideEnabled })
                .pointerInput(widthPx, heightPx, state.dismissRequested, drawnPose, voicePanel, state.voiceSequence, state.dock, rail) {
                    if (state.dismissRequested) return@pointerInput
                    val taps = CoroutineScope(currentCoroutineContext())
                    val timeout = viewConfiguration.doubleTapTimeoutMillis
                    val slop = android.view.ViewConfiguration.get(view.context).scaledDoubleTapSlop
                    var pendingTap: Job? = null
                    var previousUp = 0L
                    var previousPoint = Offset.Zero
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        fun outsideAt(point: Offset) = touchRegion.outsidePanel(point.x.roundToInt(), point.y.roundToInt())
                        if (live != null && outsideAt(down.position)) {
                            pendingTap?.cancel()
                            down.consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val next = event.changes.singleOrNull() ?: return@awaitEachGesture
                                if (next.id != down.id || next.isConsumed || !outsideAt(next.position) ||
                                    (next.position - down.position).getDistance() > viewConfiguration.touchSlop ||
                                    next.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
                                ) return@awaitEachGesture
                                next.consume()
                                if (!next.pressed) {
                                    tuckRight()
                                    return@awaitEachGesture
                                }
                            }
                        }
                        val second = pendingTap?.isActive == true &&
                            down.uptimeMillis - previousUp in viewConfiguration.doubleTapMinTimeMillis..timeout &&
                            (down.position - previousPoint).getDistance() <= slop
                        pendingTap?.cancel()
                        pendingTap = null
                        if (!phys.flyingToDock && latestRail && down.position.y >= phys.hy - pocketHeight * .5f + CoilLayout.head * d) return@awaitEachGesture
                        val cur = latestState
                        val curNav = if (imeBottomPx > 0 && cur.isSideDocked) 0f else latestNavBottom
                        val curTop = latestStatusTop
                        val onPose = drawnPose.hit(down.position.x, down.position.y, d)
                        val inPetrZone = onPose || when (cur.dock) {
                            DockEdge.Bottom -> down.position.x >= widthPx - PrilivMotion.BOTTOM_RAIL_DP * d
                            DockEdge.Right -> down.position.x >= widthPx - 70f * d
                            DockEdge.Left -> down.position.x <= 70f * d
                        }
                        val catchable = phys.flyingToDock && hypot(down.position.x - phys.hx, down.position.y - phys.hy) <= 48f * d
                        if (!inPetrZone && !catchable) {
                            return@awaitEachGesture
                        }

                        val snap = DragSnapshot(
                            pointerId = down.id.value,
                            originWall = cur.dock.toPerimeterWall(),
                            startX = down.position.x,
                            startY = down.position.y,
                            startTimeMs = System.currentTimeMillis(),
                            width = widthPx,
                            height = heightPx,
                            density = d,
                            pullSnapY = heightPx - (curNav + 150f * d),
                            topInsetPx = curTop,
                        )
                        val lens = view.rootWindowInsets?.displayCutout?.topCamera(widthPx, d, latestReduceMotion)
                        val headBounds = if (lens == null || lens.wide) snap else {
                            snap.copy(topInsetPx = max(curTop, lens.cy + lens.radius + 32f * d))
                        }
                        val touchSlopPx = 10f * d
                        var startedDrag = false
                        var lastX = down.position.x.coerceIn(14f * d, widthPx - 14f * d)
                        var lastY = down.position.y.coerceIn(curTop + 28f * d, heightPx - 14f * d)
                        var prevX = lastX
                        var prevY = lastY
                        var prevTimeMs = snap.startTimeMs
                        var releaseVx = 0f
                        var releaseVy = 0f
                        var anyChildConsumed = down.isConsumed
                        var releasedAt = 0L

                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.size > 1) anyChildConsumed = true
                            val change = event.changes.firstOrNull { it.id.value == snap.pointerId } ?: break
                            val nowMs = System.currentTimeMillis()
                            if (change.isConsumed) anyChildConsumed = true
                            val nx = change.position.x.coerceIn(10f * d, widthPx - 10f * d)
                            val ny = change.position.y.coerceIn(curTop + 24f * d, heightPx - 10f * d)
                            if (!change.pressed) {
                                releasedAt = change.uptimeMillis
                                lastX = nx
                                lastY = ny
                                if (startedDrag || live == null && !onPose || anyChildConsumed ||
                                    (change.position - down.position).getDistance() < touchSlopPx) break
                            }
                            if (!startedDrag) {
                                val moved = hypot((nx - snap.startX).toDouble(), (ny - snap.startY).toDouble()).toFloat()
                                if (moved >= touchSlopPx) {
                                    startedDrag = true
                                    arrival?.cancel()
                                    phys.activeSnapshot = snap
                                    if (cur.isSideDocked && !phys.flyingToDock) {
                                        phys.sRoot = PerimeterTrack.wallToPerimeterS(
                                            snap.originWall, phys.hx, sideRootY(), widthPx, heightPx,
                                        )
                                        phys.hy -= sideHeadLift()
                                    }
                                    if (onPose || !phys.flyingToDock && drawnPose.amount > 0f) {
                                        phys.hx = drawnPose.headX
                                        phys.hy = drawnPose.headY
                                    }
                                    phys.grabX = phys.hx - snap.startX
                                    phys.grabY = phys.hy - snap.startY
                                    phys.targetWall = phys.anchorWall
                                    if (!phys.flyingToDock) {
                                        phys.bottomMorph.settle(cur.dock == DockEdge.Bottom && !latestReduceMotion)
                                        if (cur.isSideDocked && !latestReduceMotion) phys.arrival = 1f
                                        phys.lastFrameNanos = 0L
                                        phys.glide.begin(phys.sRoot)
                                        latestCamera?.reset()
                                    }
                                    phys.upperThrow = null
                                    phys.dragging = true
                                    phys.flyingToDock = false
                                    phys.arrivalAge = 0f
                                    phys.dragOutwardProg = 0f
                                    phys.dragMovedPx = moved
                                    draggingUi = true
                                    flyingUi = false
                                    motionImpulse++
                                    phys.crownYSp.impulse(-85f * d)
                                    touchRegion.expandFullScreen(
                                        width = widthPx.roundToInt(),
                                        height = heightPx.roundToInt(),
                                        focusable = latestKeyboardConnected,
                                    )
                                }
                            }
                            if (startedDrag) {
                                val dtMs = (nowMs - prevTimeMs).coerceAtLeast(8L)
                                releaseVx = ((nx - prevX) / (dtMs / 1000f)).coerceIn(-1700f * d, 1700f * d)
                                releaseVy = ((ny - prevY) / (dtMs / 1000f)).coerceIn(-1700f * d, 1700f * d)
                                prevX = nx
                                prevY = ny
                                prevTimeMs = nowMs

                                val moved = hypot((nx - snap.startX).toDouble(), (ny - snap.startY).toDouble()).toFloat()
                                phys.dragMovedPx = max(phys.dragMovedPx, moved)
                                phys.dragOutwardProg = GooseGestureClassifier.outwardDismissProgress(snap, nx, ny)
                                val target = GooseMotionController.dragHeadTarget(
                                    nx, ny, headBounds, phys.dragMovedPx,
                                    arcAtTop = true,
                                )
                                phys.fingerX = nx
                                phys.fingerY = ny
                                phys.tx = target.x
                                phys.ty = target.y
                            }
                            lastX = nx
                            lastY = ny
                            if (!change.pressed) break
                        }

                        if (!startedDrag) {
                            if (!anyChildConsumed && releasedAt > 0) {
                                when {
                                    !voicePanel || latestCoils -> tap(latestState)
                                    second -> doubleTap()
                                    else -> {
                                        previousUp = releasedAt
                                        previousPoint = down.position
                                        pendingTap = taps.launch {
                                            delay(timeout)
                                            if (!phys.dragging && !phys.dismissing && !latestState.dismissRequested &&
                                                live?.closed != true) tap(latestState)
                                        }
                                    }
                                }
                            }
                            return@awaitEachGesture
                        }

                        val curAfter = latestState
                        val outcome = GooseGestureClassifier.classifyRelease(
                            snapshot = snap,
                            endX = lastX,
                            endY = lastY,
                            endTimeMs = System.currentTimeMillis(),
                            kbOpen = imeBottomPx > 0,
                            kbTopY = if (curAfter.isSideDocked) heightPx else heightPx - latestNavBottom,
                            lastSideEdge = curAfter.lastSideEdge.toPerimeterWall(),
                            anchor = phys.targetWall,
                        )
                        if (outcome != GestureOutcome.Dismiss || live != null) {
                            phys.dragging = false
                            phys.upperThrow = null
                            phys.flightAge = 0f
                            phys.dragOutwardProg = 0f
                            phys.activeSnapshot = null
                            draggingUi = false
                        }
                        when (outcome) {
                            GestureOutcome.Dismiss -> {
                                if (curAfter.prefs.hapticsEnabled) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                }
                                if (live == null) {
                                    controller.onDismissGesture()
                                } else {
                                    live.hide()
                                    if (live.surface != CallSurface.Hidden) live.minimize()
                                }
                            }
                            GestureOutcome.TapToggle -> toggleSidePocket()
                            GestureOutcome.OpenBottomDialog -> {
                                if (live != null) live.surface = CallSurface.Full else controller.setMode(PresentationMode.Dialog)
                            }
                            is GestureOutcome.SnapToSide -> {
                                val targetEdge = DockEdge.fromPerimeterWall(outcome.edge)
                                flyToSide(targetEdge, outcome.targetY, releaseVx, releaseVy)
                                if (curAfter.inputRequested) controller.requestTextInput(false)
                                if (live == null && curAfter.mode == PresentationMode.Idle && latestHistory.entries.isNotEmpty()) {
                                    controller.setMode(PresentationMode.Dialog)
                                }
                            }
                            GestureOutcome.SnapToBottom -> {
                                val barTarget = bottomHeight(curNav)
                                val pose = bottomPose(barTarget, curNav)
                                phys.tx = pose.headX * d
                                phys.ty = heightPx - curNav - pose.lift * d
                                phys.vx = releaseVx * 0.55f
                                phys.vy = releaseVy * 0.55f
                                val shouldFly = !latestReduceMotion
                                phys.flyingToDock = shouldFly
                                flyingUi = shouldFly
                                changeDock(DockEdge.Bottom)
                                if (curAfter.inputRequested) controller.requestTextInput(false)
                            }
                            is GestureOutcome.StayOnSide -> {
                                val targetEdge = DockEdge.fromPerimeterWall(outcome.edge)
                                phys.tx = if (targetEdge == DockEdge.Right) widthPx - GooseLiquidGeometry.SIDE_IDLE_REACH_DP * d else GooseLiquidGeometry.SIDE_IDLE_REACH_DP * d
                                phys.ty = outcome.targetY
                                phys.vx = releaseVx * 0.55f
                                phys.vy = releaseVy * 0.55f
                                val shouldFly = !latestReduceMotion
                                phys.flyingToDock = shouldFly
                                flyingUi = shouldFly
                                changeDock(
                                    edge = targetEdge,
                                    yFraction = outcome.targetY / heightPx,
                                )
                            }
                        }
                        frameTick++
                    }
                },
        ) {
            val navigationFade = remember(live, navBarBottomPx, d, colors.deckFill) {
                if (live == null || navBarBottomPx < 40f * d) null
                else Brush.verticalGradient(
                    0f to colors.deckFill.copy(alpha = 0f), .45f to colors.deckFill.copy(alpha = .85f),
                    1f to colors.deckFill, endY = navBarBottomPx,
                )
            }
            Canvas(modifier = Modifier.fillMaxSize().then(phys.beakWave.canvas).graphicsLayer()) {
                frameTick
                if (!phys.initialized) {
                    if (fold != null && live != null) {
                        drawRect(colors.backdrop)
                        val dir = fold.root.nx
                        val wave = phys.beakWave
                        drawLedWhiteNeckPetr(
                            fold.root, fold.x, fold.y, fold.cell, dir, fold.time, live.emotion, phys.face, colors, true, false,
                            wave.callLevel, wave.callLevel, 0f, fold.pose.pitch * .6f, dir * .4f, -.15f,
                            fold.cell * sin(fold.time * 2f), 0f, ledScratch, neckPose = fold.pose, anchorHead = true, wave = wave,
                        )
                    }
                    return@Canvas
                }
                val cur = latestState
                val t = if (latestReduceMotion) 0f else phys.timeSec
                val working = live?.working ?: (cur.mode == PresentationMode.Working && cur.content.agentError == null)
                val pending = live?.pending != null || cur.mode == PresentationMode.Approval
                val pulse = working && !latestReduceMotion && !pending
                val hold = pending || latestReduceMotion && working
                val voice = phys.voiceEnv.coerceIn(0f, 1f)
                val neckInFlight = phys.dragging || phys.flyingToDock

                val morphPath = ledScratch.liquid.wave
                morphPath.reset()
                if (!latestReduceMotion && (phys.smoothInten > 0.01f || phys.ripple.active)) {
                    val corners = cornerRadiiProvider()
                    val focusU = phys.sRoot / perimLen
                    val morphOps = GooseLiquidGeometry.buildLocalLiquidAnchorPerimeter(
                        width = widthPx,
                        height = heightPx,
                        corners = corners,
                        focusU = focusU,
                        intensity = phys.smoothInten,
                        pullEnergy = phys.smoothPull,
                        wavePhase = phys.wavePhase,
                        density = d,
                        ripple = if (phys.ripple.active) phys.ripple else null,
                        drag = phys.dragWave,
                        steps = GooseLiquidGeometry.waveSteps(powerSaver),
                    )
                    if (morphOps.isNotEmpty()) {
                        GooseFacePainter.fillPath(morphOps, morphPath, evenOdd = true)
                    }
                }

                if (fold != null) {
                    val side = cur.isSideDocked
                    val target = Offset(phys.hx, phys.hy - if (side) sideHeadLift() else 0f)
                    fold.shade(this, target, !side, cur.dock == DockEdge.Left, colors.backdrop)
                }
                if (!neckInFlight) {
                    drawLiquidPanel(ledScratch, colors.deckFill, body = phys.clip, contour = phys.lastMainOps)
                }

                val speed = hypot(phys.vx.toDouble(), phys.vy.toDouble()).toFloat()
                val gaze = if (neckInFlight) {
                    GooseMotionController.computeGazeOffset(phys.vx, phys.vy, d, maxShiftDp = 1.6f)
                } else {
                    PointF2(0f, 0f)
                }
                val shakeX = GooseMotionController.headShakeOffsetX(phys.headShakeSec, d)
                val age = phys.catchSec
                val look = PrilivMotion.look(age) * phys.catchStrength
                val nod = PrilivMotion.head(age) * phys.catchStrength * d
                val neck = PrilivMotion.head(age - 0.046f) * phys.catchStrength * d
                val speakingBeak = if (!neckInFlight && !latestReduceMotion) voice else 0f
                val speedBeak = if (neckInFlight && phys.dragOutwardProg < 0.45f) {
                    GooseMotionController.dragSpeedBeakOpen(speed, d)
                } else {
                    0f
                }
                val beakOpen = max(max(speakingBeak, phys.beakPulse), speedBeak)
                val emotion = phys.face.emotion

                if (neckInFlight) {
                    val bottom = phys.bottomMorph.progress
                    val root = PerimeterTrack.edgePoint(phys.glide.tip, widthPx, heightPx, cornerRadiiProvider())
                    val shrink = 1f - phys.dragOutwardProg * 0.22f
                    val arrival = if (bottom > 0f) bottom else if (cur.isSideDocked) phys.arrival else 0f
                    val pose = if (bottom > 0f) bottomPose(phys.botBarSp.value, latestNavBottom) else null
                    val landing = if (pose != null) {
                        val dock = bottomRoot(pose, d, heightPx, keyboard, speechClearance)
                        DockLanding(bottom, dock) { drop ->
                            bottomContour(phys, cur, widthPx, heightPx, d, drop, bottom)
                        }
                    } else if (arrival > 0f) {
                        val center = phys.hy + sideHeadLift()
                        val right = cur.dock == DockEdge.Right
                        val dock = root.copy(
                            x = if (right) widthPx + 5f * d else -5f * d,
                            y = center + PrilivMotion.sideRoot(0f, 0f, sideActionTop(), d),
                        )
                        DockLanding(arrival, dock) { drop ->
                            GooseLiquidGeometry.buildSeamlessSideMorph(
                                widthPx, cur.dock.toPerimeterWall(), center, 0f,
                                phys.depthSp.value, phys.spanSp.value, pocketWidth, pocketHeight, d,
                                active = cur.mode == PresentationMode.Speaking || cur.mode == PresentationMode.Listening ||
                                    cur.mode == PresentationMode.Working,
                                timeSec = t, impactWave = phys.impactWave, fromDrop = drop, arrival = arrival,
                            )
                        }
                    } else null
                    drawLedWhiteNeckPetr(
                        root = root,
                        pause = drawnPose,
                        headX = phys.hx + shakeX,
                        headY = phys.hy,
                        cell = lerp(3.15f, pose?.cell ?: GooseLiquidGeometry.SIDE_IDLE_CELL_DP, arrival) * d * shrink,
                        dir = phys.facing,
                        timeSec = t,
                        emotion = emotion,
                        expression = phys.face,
                        colors = colors,
                        inBlackBg = false,
                        compact = false,
                        voiceLevel = voice,
                        beakOpenAmount = beakOpen,
                        wave = if (voiceOwner != null && !viewerVisible) phys.beakWave else null,
                        crownYOffsetPx = phys.crownYSp.value * lerp(.25f, if (pose != null) .22f else .18f, arrival),
                        crownRotRad = phys.crownRotSp.value,
                        gazeX = gaze.x / d,
                        gazeY = gaze.y / d,
                        midLagX = phys.midLagX.value,
                        midLagY = phys.midLagY.value,
                        scratch = ledScratch,
                        workingPulse = pulse,
                        holdingPulse = hold,
                        worldRotRad = phys.worldRotRad * (1f - arrival),
                        landing = landing,
                        camera = camera,
                    )
                } else if (cur.dock == DockEdge.Bottom) {
                    val pose = bottomPose(phys.botBarSp.value, latestNavBottom)
                    val headY = heightPx - latestNavBottom - pose.lift * d
                    val cell = pose.cell * d
                    val root = bottomRoot(pose, d, heightPx, keyboard, speechClearance)
                    val targetX = phys.hx + shakeX - nod * 4f + keyboard.progress * 10f * d * speechClearance
                    val targetY = headY + ((phys.hy - phys.ty) * 0.35f).coerceIn(-3f * d, 12f * d) - nod * 5.5f
                    drawLedWhiteNeckPetr(
                        root = fold?.anchor(root) ?: root,
                        pause = drawnPose,
                        headX = fold?.headX(targetX) ?: targetX,
                        headY = fold?.headY(targetY) ?: targetY,
                        cell = fold?.dot(cell) ?: cell,
                        dir = -1f,
                        timeSec = t,
                        emotion = emotion,
                        expression = phys.face,
                        colors = colors,
                        inBlackBg = true,
                        compact = keyboard.progress > 0.8f,
                        voiceLevel = voice,
                        beakOpenAmount = beakOpen,
                        wave = if (voiceOwner != null && !viewerVisible) phys.beakWave else null,
                        crownYOffsetPx = phys.crownYSp.value * 0.22f,
                        crownRotRad = phys.crownRotSp.value,
                        gazeX = -1.45f * look,
                        gazeY = -0.84f * look,
                        midLagX = phys.midLagX.value * 0.5f - shakeX * 0.55f + neck * 3f,
                        midLagY = phys.midLagY.value * 0.45f - neck * 2f,
                        scratch = ledScratch,
                        workingPulse = pulse,
                        holdingPulse = hold,
                        neckPose = fold?.neck(phys.neckMotion.pose) ?: phys.neckMotion.pose,
                    )
                    if (navigationFade != null) {
                        translate(top = heightPx - latestNavBottom) {
                            drawRect(navigationFade, size = Size(widthPx, latestNavBottom))
                        }
                    }
                } else if (cur.isSideDocked) {
                    val depth = max(12f * d, phys.depthSp.value)
                    if (cur.mode != PresentationMode.Stealth && depth > 20f * d) {
                        val right = cur.dock == DockEdge.Right
                        val dir = if (right) -1f else 1f
                        val opened = phys.pocketSp.value.coerceIn(0f, 1f)
                        val root = PerimeterSample(
                            x = if (right) widthPx + 5f * d else -5f * d,
                            y = sideRootY(),
                            nx = dir,
                            ny = 0f,
                            tx = 0f,
                            ty = if (right) 1f else -1f,
                            wall = if (right) PerimeterWall.Right else PerimeterWall.Left,
                        )
                        val cell = (GooseLiquidGeometry.SIDE_IDLE_CELL_DP + 0.25f * opened) * d
                        val targetX = phys.hx + shakeX + (opened * 3f * d + nod * 3.5f) * dir
                        val targetY = phys.hy - sideHeadLift() - nod * 2.8f
                        drawLedWhiteNeckPetr(
                            root = fold?.anchor(root) ?: root,
                            pause = drawnPose,
                            headX = fold?.headX(targetX) ?: targetX,
                            headY = fold?.headY(targetY) ?: targetY,
                            cell = fold?.dot(cell) ?: cell,
                            dir = dir,
                            timeSec = t,
                            emotion = emotion,
                            expression = phys.face,
                            colors = colors,
                            inBlackBg = true,
                            compact = true,
                            voiceLevel = voice,
                            beakOpenAmount = beakOpen,
                            wave = if (voiceOwner != null && !viewerVisible) phys.beakWave else null,
                            crownYOffsetPx = phys.crownYSp.value * 0.18f,
                            crownRotRad = phys.crownRotSp.value,
                            gazeX = lerp(1.3f * look, .3f, motion.coils) * dir,
                            gazeY = lerp(-.3f * look, .95f, motion.coils),
                            midLagX = phys.midLagX.value * 0.35f - shakeX * 0.45f,
                            midLagY = phys.midLagY.value * 0.35f,
                            scratch = ledScratch,
                            workingPulse = pulse,
                            holdingPulse = hold,
                            neckPose = fold?.neck(phys.neckMotion.pose) ?: phys.neckMotion.pose,
                            coilArrival = motion.coils,
                            coilJoin = if (motion.coils > 0f) Offset(
                                if (right) widthPx - CoilLayout.railWidth * .5f * d else CoilLayout.railWidth * .5f * d,
                                phys.hy - pocketHeight * .5f + CoilLayout.head * d,
                            ) else null,
                        )
                        if (screenPulse.value < 1f) {
                            val remaining = 1f - screenPulse.value
                            val top = phys.hy - pocketHeight * .5f
                            val from = min(top + pulseStart, phys.hy + pocketHeight * .5f - 18f * d)
                            val end = phys.hy - sideHeadLift() + 8f*d
                            val pt = Offset(phys.hx, end + (from - end) * remaining)
                            drawCircle(colors.signal.copy(alpha = .28f), 11f*d, pt)
                            drawCircle(colors.signal, 4f*d, pt)
                        }
                    }
                }
            }

            if (state.isSideDocked && !draggingUi && !dismissingUi) {
                val exclH = VisTouchPolicy.MAX_SIDE_EXCLUSION_HEIGHT_DP
                val exclW = VisTouchPolicy.SIDE_EXCLUSION_WIDTH_DP
                Box(
                    modifier = Modifier
                        .align(if (state.dock == DockEdge.Right) Alignment.TopEnd else Alignment.TopStart)
                        .offset {
                            val topPx = (panelY - sideExtension(panelOpen) - exclH * 0.5f * d).roundToInt()
                            IntOffset(0, topPx.coerceIn(0, (heightPx - exclH * d).roundToInt().coerceAtLeast(0)))
                        }
                        .width(exclW.dp)
                        .height(exclH.dp)
                        .systemGestureExclusion(),
                )
            }

            val voiceHint = Modifier.graphicsLayer {
                frameTick
                alpha = (1f - drawnPose.amount * 3f).coerceIn(0f, 1f)
            }
            StageBody(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (fold == null) Modifier else Modifier.graphicsLayer {
                        alpha = fold.arrival
                        translationY = (1f - fold.arrival) * 14f * d
                    })
                    .drawWithContent {
                        val ops = phys.lastMainOps
                        val lifting = draggingUi && state.dock == DockEdge.Bottom && bottomAlpha() > 0f
                        drawnPose.controls = null
                        if (ops.isNotEmpty() && (lifting || !draggingUi && !flyingUi)) {
                            val insideWave = state.dock == DockEdge.Bottom && !dismissingUi &&
                                imeBottomPx == 0 && bottomContentHeightPx > 0 &&
                                barHeight >= navBarBottomPx + max(132f * d, bottomContentHeightPx + 20f * d) &&
                                abs(phys.impactWave) < d
                            if (sideContent != null && state.isSideDocked && showChat && !reduceMotion &&
                                !miniDeck && !rail && !keyboardVisible && !state.inputRequested && !viewerVisible) {
                                sideContent.record {
                                    clipPath(phys.clip) { this@drawWithContent.drawContent() }
                                }
                                drawnPose.controls = sideContent
                                drawLayer(sideContent)
                            } else if (insideWave) {
                                drawContent()
                            } else {
                                clipPath(phys.clip) { this@drawWithContent.drawContent() }
                            }
                        }
                    },
            ) {
                if (state.isSideDocked && screens.isNotEmpty() && (rail || railVisible) && !draggingUi && !flyingUi && !dismissingUi) {
                    val right = state.dock == DockEdge.Right
                    val edge = if (right) AbsoluteAlignment.TopRight else AbsoluteAlignment.TopLeft
                    val panel = Modifier.align(edge)
                        .offset {
                            IntOffset(0, (panelY - pocketHeight * .5f).roundToInt())
                        }
                        .width((pocketWidth / d).dp)
                        .height((pocketHeight / d).dp)
                        .graphicsLayer {
                            alpha = panelOpen
                        }
                    if (live == null) Box(panel) {
                        Box(Modifier.align(edge).width(CoilLayout.railWidth.dp).padding(top = 8.dp), contentAlignment = Alignment.Center) {
                            PetrBadge(Modifier.graphicsLayer {
                                alpha = motion.rail
                            })
                        }
                    }
                    if (coils || motion.coils > 0f) {
                        CoilPanel(
                            host = deviceControl, screens = screens, preview = preview.takeIf { coils },
                            hint = hint.takeIf { coils }, error = screenError.takeIf { coils },
                            right = right, reduced = reduceMotion || viewerVisible, height = pocketHeight / d,
                            cardOffsetPx = {
                                phys.fixedCardOffset.roundToInt()
                            },
                            cardHeight = cardHeight / d,
                            onSelect = { id ->
                                if (deviceControl.sessionsState.value.actionTarget(id) != null) {
                                    if (previewId == id) previewId = null else {
                                        previewId = id
                                        deviceControl.focusSession(id)
                                    }
                                }
                            },
                            onHint = { hintId = it },
                            modifier = panel.pocketActions(coils).graphicsLayer {
                                alpha = ((motion.coils - .25f) / .75f).coerceIn(0f, 1f)
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(
                                    if (right) 1f else 0f, (CoilLayout.head * d / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f),
                                )
                                scaleY = .8f + .2f * motion.coils
                            },
                        )
                    }
                    if (compact || motion.compact > 0f) {
                        Box(panel, contentAlignment = Alignment.TopCenter) {
                            EdgeScreens(
                                screens = screens, waiting = screens.any { it.needsResponse }, reduced = reduceMotion || viewerVisible, open = openCoils,
                                iconOnly = launcherDock,
                                modifier = Modifier.offset { IntOffset(0, (CoilLayout.counterTop(pocketHeight / d) * d).roundToInt()) }
                                    .padding(horizontal = 10.dp)
                                    .width(if (launcherDock) CoilLayout.buttonHeight.dp else (CoilLayout.compactWidth - 20).dp)
                                    .height(CoilLayout.buttonHeight.dp)
                                    .pocketActions(compact)
                                    .graphicsLayer {
                                        alpha = ((motion.compact - .45f) / .55f).coerceIn(0f, 1f)
                                        scaleX = .72f + .28f * motion.compact
                                        scaleY = scaleX
                                    },
                            )
                        }
                    }
                }
                if (state.isSideDocked && (showChat || sidePocketReveal > 0.02f)) {
                    var lastOpen by remember(history, state.dock) { mutableStateOf(inputState) }
                    if (showChat) SideEffect { lastOpen = inputState }
                    val pocketState = if (state.sideMinimized) lastOpen.copy(inputRequested = false) else inputState
                    val align = if (state.dock == DockEdge.Right) AbsoluteAlignment.TopRight else AbsoluteAlignment.TopLeft
                    val inset = if (pocketState.mode == PresentationMode.Listening) (maxPocketWidth / d - 220f).coerceIn(8f, 22f).dp else 22.dp
                    Box(
                        modifier = Modifier
                            .align(align)
                            .offset {
                                val bodyHeight = pocketSize.height.toFloat()
                                val top = panelY + min(pocketHeight, bodyHeight + motion.wave) * 0.5f - bodyHeight
                                IntOffset(0, top.roundToInt())
                            }
                            .graphicsLayer {
                                val reveal = min(sidePocketReveal, panelOpen)
                                alpha = reveal * bodyReveal.value
                                translationY = (1f - bodyReveal.value) * 6f * d
                                translationX = (if (state.dock == DockEdge.Right) 1f else -1f) * (1f - reveal) * 24f * d
                            }
                            .widthIn(max = (maxPocketWidth / d).dp)
                            .heightIn(max = (maxPocketHeight / d).dp)
                            .pocketActions(showChat)
                            .onSizeChanged { pocketSize = it }
                            .drawWithContent {
                                if (live != null) clipRect(top = (size.height - pocketHeight + 4f * d).coerceAtLeast(0f)) {
                                    this@drawWithContent.drawContent()
                                } else drawContent()
                            }
                            .absolutePadding(
                                left = if (state.dock == DockEdge.Left) 70.dp else inset,
                                right = if (state.dock == DockEdge.Right) 70.dp else inset,
                                top = 14.dp,
                                bottom = 10.dp,
                            )
                            .clipToBounds()
                            .then(replySpace),
                        contentAlignment = if (state.dock == DockEdge.Right) Alignment.CenterEnd else Alignment.CenterStart,
                    ) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                            WithMiniDeck(side = true) {
                                if (live != null) CallPanel(live, runtime, true, state.prefs.hapticsEnabled, openCoils, phys.beakWave.takeUnless { miniDeck })
                                else SidePocketContent(
                                    onShowScreens = openCoils,
                                    maxWidth = (maxPocketWidth / d - 92f).dp,
                                    onOpenSettings = onOpenSettings,
                                    history = history,
                                    runtime = runtime,
                                    state = pocketState,
                                    voiceLane = phys.beakWave.lane,
                                    voiceHint = voiceHint,
                                    onEditVoice = onEditListening,
                                    onFinishListening = onFinishListening,
                                    onInputChanged = changeInput,
                                    onSubmitInput = submitInput,
                                    onRequestInput = controller::requestTextInput,
                                    onStartListening = onStartListening,
                                    onChoiceSelected = { choice ->
                                        if (controller.state.value.content.approval === state.content.approval) onChoiceSelected(choice)
                                    },
                                    onStop = if (voicePanel) onSaveListening else onStopAction,
                                    onApprove = { allow, always ->
                                        if (controller.state.value.content.approval === state.content.approval) onApprove(allow, always)
                                    },
                                )
                            }
                        }
                    }
                    if (live == null && state.mode != PresentationMode.Listening && !rail) {
                        PetrBadge(
                            Modifier
                                .align(align)
                                .offset {
                                    IntOffset(0, (panelY - sideExtension(panelOpen) - 58f * d).roundToInt())
                                }
                                .absolutePadding(left = 4.dp, right = 4.dp)
                                .widthIn(max = 62.dp)
                                .graphicsLayer { alpha = sidePocketReveal * bodyReveal.value },
                        )
                    }
                }

                if (!state.isSideDocked && contentReveal > 0.02f) {
                    val navBottomDp = (navBarBottomPx / d).dp
                    if (live == null) Box(
                        modifier = Modifier
                            .align(AbsoluteAlignment.BottomRight)
                            .offset {
                                val pose = bottomPose(barHeight, latestNavBottom)
                                IntOffset(0, -(latestNavBottom + (pose.lift + pose.cell * 8.6f + 4f) * d).roundToInt())
                            }
                            .width(PrilivMotion.BOTTOM_RAIL_DP.dp)
                            .padding(horizontal = 5.dp)
                            .graphicsLayer { alpha = if (voicePanel) 0f else bottomAlpha() },
                        contentAlignment = Alignment.Center,
                    ) {
                        PetrBadge(Modifier)
                    }
                    val maxOverlayContentDp = bottomLimit.dp

                    Box(
                        modifier = Modifier
                            .align(AbsoluteAlignment.BottomLeft)
                            .graphicsLayer {
                                alpha = bottomAlpha()
                                translationY = (1f - alpha) * 12f * d
                            }
                            .absolutePadding(
                                left = if (voicePanel) 0.dp else 12.dp,
                                right = if (voicePanel) 0.dp else PrilivMotion.BOTTOM_RAIL_DP.dp,
                                bottom = navBottomDp + 10.dp,
                            )
                            .heightIn(max = maxOverlayContentDp)
                            .clipToBounds()
                            .onSizeChanged { measured ->
                                if (measured.height > 0 && measured.height != bottomContentHeightPx) {
                                    bottomContentHeightPx = measured.height
                                }
                            }
                            .padding(top = when {
                                live == null -> (36f * waveArrow).dp
                                miniDeck -> 0.dp
                                maxOverlayContentDp >= 174.dp -> 66.dp
                                else -> 36.dp
                            })
                            .then(replySpace),
                    ) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                            WithMiniDeck(side = false) {
                                if (live != null) Box(Modifier.fillMaxWidth().absolutePadding(right = 74.dp)
                                    .padding(horizontal = 3.dp).padding(bottom = if (miniDeck) 6.dp else 20.dp), contentAlignment = Alignment.Center) {
                                    CallPanel(live, runtime, false, state.prefs.hapticsEnabled, openCoils, phys.beakWave.takeUnless { miniDeck })
                                } else BottomBlackSpaceContent(
                                    history = history,
                                    onShowScreens = openCoils,
                                    runtime = runtime,
                                    onImpulse = { id, selection ->
                                        if (!reduceMotion && (selection || id != phys.revealedResult)) {
                                            phys.revealedResult = id
                                            phys.catchSec = 0f
                                            phys.catchStrength = if (selection) 0.58f else 1f
                                            motionImpulse++
                                            frameTick++
                                        }
                                    },
                                    state = inputState,
                                    keyboardProgress = { keyboard.progress },
                                    onComposerHeightChanged = { composerHeightPx = it },
                                    voiceLane = phys.beakWave.lane,
                                    voiceHint = voiceHint,
                                    onEditVoice = onEditListening,
                                    onFinishListening = onFinishListening,
                                    onInputChanged = changeInput,
                                    onSubmitInput = submitInput,
                                    onRequestInput = controller::requestTextInput,
                                    onStartListening = onStartListening,
                                    onStop = if (voicePanel) onSaveListening else onStopAction,
                                    onApprove = { allow, always ->
                                        if (controller.state.value.content.approval === state.content.approval) onApprove(allow, always)
                                    },
                                    onChoiceSelected = { choice ->
                                        if (controller.state.value.content.approval === state.content.approval) onChoiceSelected(choice)
                                    },
                                    onSendQueuedNow = onSendQueuedNow,
                                    onRemoveQueued = onRemoveQueued,
                                    onResumeQueue = onResumeQueue,
                                    onOpenSettings = onOpenSettings,
                                )
                            }
                        }
                    }
                }
            }
            if (showExpand) {
                val side = state.isSideDocked
                val room = hasDeckArrowRoom(side, pocketHeight / d)
                if (room) {
                    val startX = when {
                        state.dock == DockEdge.Right -> widthPx - 57f * d
                        else -> 9f * d
                    }
                    val startY = if (side) panelY + sideActionTop()
                        else heightPx - barHeight + 13f * d
                    androidx.compose.runtime.key(state.dock) {
                        SideExpandButton(
                            modifier = Modifier.align(AbsoluteAlignment.TopLeft)
                                .absoluteOffset { IntOffset(startX.roundToInt(), startY.roundToInt()) }
                                .graphicsLayer { alpha = if (side) 1f else waveArrow },
                            expanded = false,
                            onExpand = expand,
                        )
                    }
                }
            }
        }
        if (fold != null && live != null) {
            FullCallChrome(live, runtime, false, fold.short, with(density) { fold.top.toDp() },
                with(density) { fold.controls.toDp() },
                Modifier.clearAndSetSemantics {}.graphicsLayer {
                    alpha = fold.chrome
                    scaleX = .85f + .15f * fold.chrome
                    scaleY = scaleX
                    translationX = (if (live.left) -1 else 1) * (1f - fold.chrome) * 24f * d
                },
            )
            Box(Modifier.fillMaxSize().pointerInput(fold) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            })
        }
    }
    if (!viewerVisible && !dismissingUi) AssistantScreenPreview(stageState, reduceMotion)
    if (gallery != null) {
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { history.closeGallery() }
        androidx.compose.runtime.key(gallery) {
            androidx.compose.runtime.CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                DeckImageGalleryContent(
                    session = gallery.session,
                    resolveLocalFile = { resolveDeckImageFile(runtime, it, gallery.cwd) },
                    onDismiss = history::closeGallery,
                )
            }
        }
    }
}

private fun bottomRoot(
    pose: PrilivMotion.BottomPose, d: Float, heightPx: Float, keyboard: PrilivMotion.KeyboardFrame, speechClearance: Float,
) = PerimeterSample(
    x = (pose.rootX + keyboard.blend(16f, 4f) * speechClearance) * d,
    y = heightPx + 5f * d,
    nx = 0f, ny = -1f, tx = -1f, ty = 0f, wall = PerimeterWall.Bottom,
)

private fun bottomContour(
    phys: GooseStagePhysics, state: AssistantOverlayState, widthPx: Float, heightPx: Float, d: Float,
    drop: UnifiedDropGeometry? = null, arrival: Float = 1f,
) = GooseLiquidGeometry.buildBottomBlackSpace(
    width = widthPx,
    height = heightPx,
    gooseX = phys.hx,
    barHeight = max(12f * d, phys.botBarSp.value),
    scale = d,
    timeSec = phys.wavePhase,
    voiceLevel = phys.voiceEnv,
    catchSec = phys.catchSec,
    catchStrength = phys.catchStrength,
    active = state.mode == PresentationMode.Speaking || state.mode == PresentationMode.Listening || state.mode == PresentationMode.Working,
    activity = (phys.morphWave / 0.65f).coerceIn(0f, 1f),
    impactWave = phys.impactWave,
    fromDrop = drop,
    arrival = arrival,
)

private fun computeMainContourOps(
    phys: GooseStagePhysics,
    state: AssistantOverlayState,
    widthPx: Float,
    heightPx: Float,
    d: Float,
    dockY: Float,
    pocketWidth: Float,
    pocketHeight: Float,
    cardHeight: Float,
    cardOffset: Float,
    cardOverhang: Float,
): List<ContourOp> {
    val t = phys.timeSec
    val activeWave = state.mode == PresentationMode.Speaking || state.mode == PresentationMode.Listening || state.mode == PresentationMode.Working
    if (state.dock == DockEdge.Bottom) return bottomContour(phys, state, widthPx, heightPx, d)
    val side = state.dock.toPerimeterWall()
    val depth = max(8f * d, phys.depthSp.value)
    val morph = if (state.mode == PresentationMode.Stealth) 0f else phys.pocketSp.value.coerceIn(0f, 1f)
    if (cardHeight > 0f && cardOverhang > 0f && morph >= .99f) {
        return GooseLiquidGeometry.buildCoilPocket(
            widthPx, side, dockY, pocketWidth, pocketHeight, (pocketWidth - cardOverhang).coerceAtLeast(1f), cardHeight, cardOffset, d,
        )
    }
    return GooseLiquidGeometry.buildSeamlessSideMorph(
        width = widthPx,
        side = side,
        centerY = if (morph > 0.01f) dockY else phys.hy,
        morph = morph,
        depthIdle = depth,
        spanIdle = phys.spanSp.value,
        pocketWidth = pocketWidth,
        pocketHeight = pocketHeight,
        density = d,
        active = activeWave,
        timeSec = t,
        impactWave = phys.impactWave,
    )
}

@Composable
private fun Modifier.callActions(
    live: PetrCall?, voice: Boolean, mini: Boolean, open: () -> Unit, toggleDeck: () -> Unit, tuck: (() -> Unit)?,
): Modifier {
    if (!voice) return this
    val title = stringResource(if (live?.pending != null) dev.omalauncher.R.string.petr_call_question else dev.omalauncher.R.string.petr_call_title)
    val hide = stringResource(dev.omalauncher.R.string.petr_call_hide)
    val collapse = stringResource(dev.omalauncher.R.string.deck_collapse)
    val deck = stringResource(if (mini) dev.omalauncher.R.string.deck_collapse else dev.omalauncher.R.string.deck_expand)
    return semantics {
        if (live != null) {
            contentDescription = title
            onClick { open(); true }
        }
        customActions = buildList {
            add(CustomAccessibilityAction(deck) { toggleDeck(); true })
            if (tuck != null) add(CustomAccessibilityAction(collapse) { tuck(); true })
            if (live != null && live.background) add(CustomAccessibilityAction(hide) {
                live.hide()
                live.surface == CallSurface.Hidden
            })
        }
    }
}

@Composable
private fun StageBody(modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Box(modifier, content = content)
}
