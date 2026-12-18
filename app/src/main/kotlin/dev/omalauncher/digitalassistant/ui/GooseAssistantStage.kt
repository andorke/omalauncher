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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.util.lerp
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import dev.omalauncher.digitalassistant.vis.VisTouchPolicy
import dev.omalauncher.digitalassistant.vis.VisTouchRegion
import dev.omalauncher.digitalassistant.vis.imeHidden
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.home.DeckImageGalleryContent
import dev.omalauncher.ui.home.resolveDeckImageFile
import dev.omalauncher.ui.SpeechActionSlot
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.voice.AgentTab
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
    val physics = GooseStagePhysics()
    var activation = 0L
    var pocketSize = IntSize.Zero
    var bottomHeight = 0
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
    var dismissProgress = 0f
    var dragOutwardProg = 0f
    var dragMovedPx = 0f
    var fingerX = 0f
    var fingerY = 0f
    var activeSnapshot: DragSnapshot? = null

    val beakWave = BeakWave()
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
    val clip = Path()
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
    onAskPrompt: (String) -> Unit,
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
    onDismissOverlay: () -> Unit,
    deviceControl: DeviceControlHost = runtime.deviceControl,
    activeTab: AgentTab? = runtime.agentHub.activeTab,
    stageState: AssistantStageState = remember { AssistantStageState() },
    onOpenDeck: () -> Unit,
    deckWindow: Boolean = false,
    editorReady: Boolean = true,
) {
    val signal = controller.state.collectAsState()
    val overlay by remember(controller) {
        derivedStateOf {
            val current = signal.value
            if (current.voiceAmplitude == 0f) current else current.copy(voiceAmplitude = 0f)
        }
    }
    val state = overlay.presentation()
    val density = LocalDensity.current
    val view = LocalView.current
    val powerSaver = rememberPowerSaver(view.context)
    val screenViewer by deviceControl.viewerVisible.collectAsState()
    val reduceMotion = LocalReduceMotion.current || remember(view, state.activationSeq) {
        dev.omalauncher.ui.isAnimatorScaleZero(view.context)
    }
    val otherHome = otherHomeActive(state.visible, state.activationSeq, confirmed = deckWindow)
    val inDeck = state.deck != DeckStage.Compact
    val inMotion = state.deck == DeckStage.Opening || state.deck == DeckStage.Closing
    val expansion = remember { Animatable(if (state.deck == DeckStage.Full) 1f else 0f) }
    fun deckProgress() = if (inDeck) expansion.value.coerceIn(0f, 1f) else 0f
    LaunchedEffect(otherHome, screenViewer, state.deck, reduceMotion) {
        val phase = state.deck
        if ((!otherHome || screenViewer) && (phase == DeckStage.Opening || phase == DeckStage.Full)) {
            controller.collapseDeck()
        } else if (phase == DeckStage.Compact) {
            expansion.snapTo(0f)
        } else if (inMotion) {
            val opening = phase == DeckStage.Opening
            val goal = if (opening) 1f else 0f
            if (reduceMotion || screenViewer) expansion.snapTo(goal)
            else expansion.animateTo(goal, spring(dampingRatio = 1f, stiffness = if (opening) 360f else 620f))
            controller.finishDeckTransition(phase, opening && view.context.hasOtherHome())
        }
    }
    val history = remember(stageState, activeTab, activeTab?.chat?.epoch) { stageState.history(activeTab) }
    LaunchedEffect(state.deck, screenViewer, history.gallery) {
        if (state.deck != DeckStage.Full || screenViewer || history.gallery != null) history.menu = null
    }
    val latestHistory by rememberUpdatedState(history)
    val selected = history.gallery
    val gallery = selected?.takeIf { state.visible && !state.dismissRequested && !state.sideMinimized && !screenViewer }
    val viewerVisible = screenViewer || gallery != null
    LaunchedEffect(screenViewer, selected, gallery, history) {
        view.requestLayout()
        if (selected != null && gallery == null) {
            history.closeGallery()
        } else if (gallery != null) {
            if (state.inputRequested) controller.requestTextInput(false)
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
    val coilsOpen = state.screenCoilsOpen
    var previewId by remember { mutableStateOf<String?>(null) }
    var hintId by remember { mutableStateOf<String?>(null) }
    val screenIds = remember(screens) { screens.map { it.sessionId } }
    var previousIds by remember { mutableStateOf(emptyList<String>()) }
    val atEdge = state.isSideDocked && screens.isNotEmpty() &&
        state.mode != PresentationMode.Stealth && state.mode != PresentationMode.Listening
    val coils = atEdge && coilsOpen && state.showsSidePocket
    val compact = atEdge && !state.showsSidePocket
    val launcherDock = state.launcherDock
    LaunchedEffect(launcherDock, screens.isEmpty()) {
        if (screens.isEmpty() && (launcherDock || coilsOpen)) controller.onScreensFinished(coilsOpen)
    }
    val preview = screens.firstOrNull { it.sessionId == previewId }
    val hint = screens.firstOrNull { it.sessionId == hintId }
    val rail = compact || coils
    val latestRail by rememberUpdatedState(rail)
    val latestCoils by rememberUpdatedState(coils)
    val openCoils: () -> Unit = {
        controller.requestTextInput(false)
        controller.onScreensStarted()
    }
    val closeCoils: () -> Unit = {
        hintId = null
        previewId = null
        controller.closeScreenCoils()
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
    var screenError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(screenError) {
        if (screenError != null) {
            delay(3200)
            screenError = null
        }
    }
    var pulseStart by remember { mutableStateOf(0f) }
    val latestScreens by rememberUpdatedState(screenIds)
    val motionDisabled by rememberUpdatedState(reduceMotion)
    LaunchedEffect(deviceControl) {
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

    LaunchedEffect(state.dismissRequested) {
        if (state.dismissRequested) {
            phys.dismissing = true
            phys.dismissProgress = if (reduceMotion) 1f else 0f
            dismissingUi = true
            onUpdateSideExclusion(null)
            if (!reduceMotion) {
                animate(0f, 1f, animationSpec = tween(GooseMotionController.DISMISS_DURATION_MS, easing = LinearEasing)) { progress, _ ->
                    phys.dismissProgress = progress
                    frameTick++
                }
            }
            if (controller.state.value.dismissRequested) {
                touchRegion.clear()
                latestOnDismiss()
            }
        } else if (phys.dismissing) {
            phys.dismissing = false
            phys.dismissProgress = 0f
            phys.dragging = false
            phys.flyingToDock = false
            phys.dragOutwardProg = 0f
            phys.activeSnapshot = null
            draggingUi = false
            flyingUi = false
            dismissingUi = false
            frameTick++
        }
    }

    fun toggleSidePocket() {
        if (latestCoils) {
            closeCoils()
        } else if (latestState.showsSidePocket) {
            controller.onOutsideTouch()
            onStopListening()
        } else {
            controller.openSidePocket()
        }
    }

    BackHandler(enabled = !viewerVisible && (inDeck || coils || state.inputRequested || state.mode == PresentationMode.Dialog)) {
        if (coils && previewId != null) {
            previewId = null
        } else if (coils) {
            closeCoils()
        } else if (state.inputRequested) {
            controller.requestTextInput(false)
        } else if (inDeck && state.mode == PresentationMode.Listening) {
            onSaveListening()
        } else if (inDeck) {
            controller.collapseDeck()
        } else {
            controller.onOutsideTouch()
        }
    }

    val keyboardConnected = VisKeyboardConnection(
        requested = state.inputRequested,
        connect = { onConnectKeyboard(it || controller.state.value.deck != DeckStage.Compact) },
        hide = onHideKeyboard,
        hidden = { imeHidden(ime, imeTarget, density) },
    )

    val latestKeyboardConnected by rememberUpdatedState(keyboardConnected)
    val openingEditor = !editorReady || deckWindow && state.deck == DeckStage.Opening
    LaunchedEffect(state.inputRequested, keyboardConnected, openingEditor) {
        if (state.inputRequested && !openingEditor) {
            snapshotFlow { imeBottomPx > 0 && (!deckWindow || imeTarget.getBottom(density) > 0) }.first { it }
            snapshotFlow { imeHidden(ime, imeTarget, density) }.first { it }
            if (deckWindow || controller.state.value.deck == DeckStage.Compact) controller.requestTextInput(false)
        } else if (!keyboardConnected) {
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
        state.mode == PresentationMode.Working -> NeckTrick.Ripple
        state.mode == PresentationMode.Listening -> NeckTrick.Accordion
        state.content.agentError != null -> NeckTrick.DoubleTake
        else -> null
    }
    LaunchedEffect(reaction) {
        if (reaction == null || !state.visible || !phys.initialized || reduceMotion || phys.pokeElapsedSec < POKE_BURST_SEC) {
            return@LaunchedEffect
        }
        phys.neckMotion.play(reaction)
        motionImpulse++
    }

    LaunchedEffect(state.turnDoneSeq) {
        if (state.turnDoneSeq > lastDoneSeq && phys.initialized && !reduceMotion) {
            lastDoneSeq = state.turnDoneSeq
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
        Modifier.offset { IntOffset(0, (liveKeyboard.value.offsetPx * (1f - deckProgress())).roundToInt()) }
    } else {
        Modifier
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize().then(stage).graphicsLayer {
        alpha = when {
            viewerVisible || state.dismissRequested && reduceMotion -> 0f
            dismissingUi -> {
                frameTick
                GooseMotionController.dismissOpacity(phys.dismissProgress)
            }
            deckWindow && state.deck == DeckStage.Closing -> (deckProgress() * 2.5f).coerceIn(0f, 1f)
            else -> 1f
        }
    }.then(if (viewerVisible) Modifier.clearAndSetSemantics {} else Modifier)) {
        val progress = deckProgress()
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val d = density.density.coerceAtLeast(1f)
        val deckTop = statusBarTopPx + 4f * d
        val deckBottom = max(navBarBottomPx, imeBottomPx.toFloat()) + 8f * d
        val space = (heightPx - deckTop - deckBottom).coerceAtLeast(1f)
        val idle = history.entries.isEmpty() && !state.showsThinking && state.content.approval == null &&
            state.content.body.isBlank() && state.content.activeToolStep == null && !state.inputRequested &&
            state.content.queuedPrompts.isEmpty() && state.mode != PresentationMode.Listening
        val large by animateFloatAsState(
            if (idle && space > 440f * d) 1f else 0f,
            animationSpec = if (reduceMotion) tween(0) else spring(dampingRatio = 1f, stiffness = 300f),
            label = "deckPortrait",
        )
        val small = if (widthPx < 340f * d || space < 400f * d) 44f else 68f
        val portraitSize = lerp(small, 112f, large)
        val portraitY = lerp((small / 2f + 5f) * d, space * .36f, large)
        val header = (portraitY + (portraitSize / 2 + 16f) * d).coerceAtMost(max(54f * d, space - 160f * d))
        val deckBodyHeight = (space - header).coerceAtLeast(1f)
        val deckDock = state.dock
        val expand = {
            val cur = controller.state.value
            if (otherHome && cur.dock == deckDock && !phys.dragging && !phys.flyingToDock && !phys.dismissing) {
                if (cur.canExpandWhileTyping(latestKeyboardConnected) && view.context.hasOtherHome()) {
                    onOpenDeck()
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
        val atRest = !inDeck && state.visible && initializedUi && !reduceMotion && !draggingUi && !flyingUi &&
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
                phys.sRoot = PerimeterTrack.wallToPerimeterS(phys.anchorWall, phys.hx, phys.hy, widthPx, heightPx)
                phys.spanSp.snap(GooseLiquidGeometry.SIDE_IDLE_SPAN_DP * d)
                if (reduceMotion) {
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
                    if (state.prefs.activationRipple) {
                        phys.ripple.trigger(
                            originS = phys.sRoot,
                            amplitudePx = 15f * d,
                            durationSec = ActivationRipple.DEFAULT_DURATION_SEC,
                        )
                    }
                    phys.impactWave = 12f * d
                    phys.beakPulse = 0.76f
                    phys.catchSec = 0f
                    phys.catchStrength = 0.72f
                    delay(42L)
                    if (state.prefs.hapticsEnabled) {
                        repeat(3) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            delay(45L)
                        }
                    }
                }
                frameTick++
            }
        }

        val reading = history.showSideHistory(state)
        val maxPocketWidth = min(widthPx * 0.92f, 368f * d)
        val safeHeight = (heightPx - statusBarTopPx - max(navBarBottomPx, imeBottomPx.toFloat()) - 16f * d).coerceAtLeast(0f)
        val maxPocketHeight = PrilivMotion.sideHeightLimit(
            heightPx, statusBarTopPx, max(navBarBottomPx, imeBottomPx.toFloat()), d,
        )
        var pocketSize by remember(state.dock) { mutableStateOf(stageState.pocketSize) }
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
        val voicePanel = state.mode == PresentationMode.Listening
        val speaker = runtime.speaker
        val readingAloud = speaker.speaking && !voicePanel
        val showingReply = readingAloud && !state.sideMinimized && !state.inputRequested &&
            (!state.isSideDocked || state.showsSidePocket) && !rail
        val voiceOwner = when {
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
        val deckAvailable = otherHome && allowExpansion && !state.sideMinimized && !rail && !voicePanel && !state.launcherDock
        val waveArrow by animateFloatAsState(
            if (deckAvailable && !state.isSideDocked) 1f else 0f,
            animationSpec = tween(if (reduceMotion) 0 else 150),
            label = "waveExpand",
        )
        val hasSideAction = !voicePanel && (readingAloud || otherHome || pocketSize.height > 136f * d)
        val pocketMinDp = when {
            !state.showsSidePocket -> 92f
            voicePanel -> 158f
            hasSideAction && (readingAloud || state.mode == PresentationMode.Working || state.mode == PresentationMode.Approval) -> 206f
            else -> 164f
        }
        val upper = statusBarTopPx / d + 8f
        val lower = (heightPx - max(navBarBottomPx, imeBottomPx.toFloat())) / d - 8f
        val restY = PrilivMotion.sideCenter(state.dockYFraction, heightPx - imeBottomPx, imeBottomPx.toFloat(),
            statusBarTopPx, (navBarBottomPx - imeBottomPx).coerceAtLeast(0f), 0f, d)
        val targetHeight = when {
            compact -> min(maxPocketHeight, CoilLayout.compactHeight * d)
            coils -> min(safeHeight, CoilLayout.height(screens.size, wideRail) * d)
            !state.showsSidePocket -> min(maxPocketHeight, pocketMinDp * d)
            else -> pocketSize.height.toFloat().coerceIn(min(pocketMinDp * d, maxPocketHeight), maxPocketHeight)
        }
        val targetCardHeight = if (!wideRail) 0f else if (hint != null || screenError != null) 158f * d else 262f * d
        val cardIndex = screens.indexOfFirst { it.sessionId == (hintId ?: previewId) }
        val cardTravel = ((targetHeight - targetCardHeight) * .5f - 72f * d).coerceAtLeast(0f)
        val cardTarget = if (!wideRail || cardIndex < 0 || targetHeight < CoilLayout.height(screens.size, false) * d) 0f else {
            ((CoilLayout.head + CoilLayout.pitch * (cardIndex + .5f)) * d - targetHeight * .5f).coerceIn(-cardTravel, cardTravel)
        }
        val showChat = state.isSideDocked && state.showsSidePocket && !rail
        val target = PocketFrame(
            targetWidth, targetHeight, targetCardHeight, cardTarget,
            if (wideRail) (targetWidth - CoilLayout.railWidth * d).coerceAtLeast(0f) else 0f,
            if (coils) 1f else 0f, if (compact) 1f else 0f, if (showChat) 1f else 0f,
        )
        val motion by rememberUpdatedState(pocketMotion(target, reduceMotion))
        val pocketHeight by rememberUpdatedState(min(motion.height, safeHeight))
        val pocketWidth by rememberUpdatedState(min(motion.width, maxPocketWidth))
        val cardHeight by rememberUpdatedState(min(motion.cardHeight, pocketHeight))
        val cardOffset by rememberUpdatedState(motion.cardOffset)
        val railTop by rememberUpdatedState(
            CoilLayout.top(restY / d - GooseLiquidGeometry.SIDE_HEAD_LIFT_DP, upper, lower,
                panelHeight = pocketHeight / d, expansion = motion.coils) * d,
        )

        fun sideExtension(open: Float = phys.pocketSp.value) = lerp(
            PrilivMotion.sideExtension(pocketHeight, open, d),
            CoilLayout.extension(pocketHeight / d) * d * open.coerceIn(0f, 1f),
            motion.rail,
        )

        fun sideHeadLift() =
            (GooseLiquidGeometry.SIDE_HEAD_LIFT_DP + phys.pocketSp.value.coerceIn(0f, 1f) * 4f) * d + sideExtension()

        val sideActionHeight by animateFloatAsState(
            targetValue = if (hasSideAction) 48f * d else 0f,
            animationSpec = tween(if (reduceMotion) 0 else 180),
            label = "sideActionHeight",
        )

        fun sideActionTop() = pocketHeight * 0.5f - sideActionHeight

        fun sideRootY() = phys.hy + lerp(
            PrilivMotion.sideRoot(phys.pocketSp.value, sideExtension(), sideActionTop(), d),
            CoilLayout.rootOffset(pocketHeight / d) * d,
            motion.rail,
        )

        fun sideCenter(): Float {
            val inset = imeBottomPx.toFloat()
            val center = PrilivMotion.sideCenter(
                fraction = latestState.dockYFraction,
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
                if (gallery != null) {
                    touchRegion.expandFullScreen(widthPx.roundToInt(), heightPx.roundToInt(), focusable = true)
                }
                phys.beakWave.reset()
                phys.voiceEnv = 0f
                return@LaunchedEffect
            }
            if (inDeck) touchRegion.expandFullScreen(widthPx.roundToInt(), heightPx.roundToInt(), focusable = true)
            while (true) {
                val lastNanos = phys.lastFrameNanos
                val now = withFrameNanos { it }
                if (phys.dismissing) break
                val frameSeconds = GooseMotionController.travelSeconds(lastNanos, now)
                val dt = frameSeconds.coerceAtMost(.033f)
                phys.lastFrameNanos = now
                phys.timeSec += frameSeconds

                val cur = latestState
                if (phys.flyingToDock && cur.dock != controller.state.value.dock) continue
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

                val restBar = bottomHeight(curNavBottom, latestBottomContentHeight)
                val typingBar = max(112f * d, composerHeightPx + 36f * d) + curNavBottom
                var tgtBotBar = when {
                    neckInFlight || cur.dock != DockEdge.Bottom -> 0f
                    else -> keyboard.blend(restBar, typingBar)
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
                                neckInFlight -> bottomHeight(curNavBottom)
                                keyboardMoving -> tgtBotBar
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
                val wall = when {
                    !phys.dragging -> cur.dock.toPerimeterWall()
                    drag != null && GooseGestureClassifier.pullingThroughBottom(drag, phys.fingerX, phys.fingerY) -> PerimeterWall.Bottom
                    else -> PerimeterTrack.resolveAnchorWall(
                        phys.fingerX, phys.fingerY, widthPx, heightPx, phys.anchorWall,
                        drag?.originWall,
                        drag?.pullSnapY ?: (heightPx - max(tgtBotBar + 24f * d, 136f * d)),
                        topBand = latestStatusTop + 112f * d,
                        sideMargin = 36f * d,
                        camera = latestCamera,
                    )
                }
                val prevWall = phys.anchorWall
                val goalY = if (phys.flyingToDock && cur.isSideDocked) phys.ty - sideHeadLift() else phys.ty
                val goalS = PerimeterTrack.wallToPerimeterS(
                    wall,
                    if (phys.dragging) phys.fingerX else phys.tx,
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
                    val dx = (phys.tx - phys.hx) * follow
                    phys.vx = (latestCamera?.headStep(dx, phys.ty, d, frameSeconds) ?: dx) / frameSeconds
                    val speedLimit = if (curReduce) Float.MAX_VALUE else 2150f * d
                    phys.vx = phys.vx.coerceIn(-speedLimit, speedLimit)
                    phys.vy = ((phys.ty - phys.hy) * follow / frameSeconds).coerceIn(-speedLimit, speedLimit)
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
                        val follow = along * along * (3f - 2f * along)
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
                    val approaching = side && phys.anchorWall == wall && phys.upperThrow == null && gap < 80f
                    phys.arrivalAge = if (approaching) phys.arrivalAge + frameSeconds else 0f
                    phys.arrival = GooseMotionController.sideArrival(phys.arrivalAge, gap)
                    val reached = if (side) {
                        phys.arrival >= .999f && gap <= .25f
                    } else {
                        distToTarget <= 1.5f * d && phys.glide.arrived(goalS, perimLen, d)
                    }
                    if (curReduce || reached) {
                        phys.hy = phys.ty
                        phys.vx = 0f
                        phys.vy = 0f
                        phys.flyingToDock = false
                        phys.arrival = 0f
                        phys.arrivalAge = 0f
                        neckInFlight = false
                        flyingUi = false
                        if (!curReduce) {
                            phys.landingSquashSec = 0f
                            phys.crownYSp.impulse((if (side) -56f else -135f) * d)
                            if (cur.dock == DockEdge.Bottom) {
                                phys.impactWave = 16f * d
                                tgtBotBar = bottomHeight(curNavBottom)
                                phys.botBarSp.snap(tgtBotBar)
                            }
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
                phys.voiceEnv = phys.beakWave.step(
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
                val emotion = GooseEmotionResolver.resolve(
                    mode = cur.mode,
                    isSideDocked = cur.isSideDocked,
                    neckInFlight = neckInFlight,
                    outwardDismissProg = phys.dragOutwardProg,
                    sleepMorph = phys.sleepMorph,
                    micDenied = cur.content.micDenied || cur.content.agentError != null,
                    agentThinking = cur.agentThinking,
                    wakeActive = phys.wakeElapsedSec < WAKE_BURST_SEC,
                    doneActive = phys.doneElapsedSec < DONE_BURST_SEC,
                    pokeActive = phys.pokeElapsedSec < POKE_BURST_SEC,
                    pokeCombo = phys.pokeCombo,
                    inputRequested = cur.inputRequested,
                )

                phys.face.step(emotion, dt, latestRest && phys.pokeElapsedSec >= POKE_BURST_SEC &&
                    phys.doneElapsedSec >= DONE_BURST_SEC, curReduce, phys.flyingToDock, phys.landingSquashSec)
                if (prevWall != phys.anchorWall) {
                    if (!curReduce) {
                        phys.crownYSp.impulse(-115f * d)
                        phys.impactWave = 12f * d
                    }
                    if (cur.prefs.hapticsEnabled) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }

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
                if (cur.deck != DeckStage.Full && !cached && !neckInFlight) {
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
                if (!inDeck && phys.flyingToDock) {
                    touchRegion.followHead(phys.hx, phys.hy, 48f * d)
                } else if (!inDeck && !neckInFlight) {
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
                        if (inDeck || cur.isSideDocked) {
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
            inDeck,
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
            if (viewerVisible || inDeck) {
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
            inputRequested = editorReady && state.inputRequested,
        )
        val changeInput: (String) -> Unit = { text ->
            if (activeTab != null) activeTab.assistantDraft = text else controller.updateInputText(text)
        }
        val submitInput: (String) -> Unit = { text ->
            controller.requestTextInput(false)
            onAskPrompt(text)
        }
        val bodyReveal = remember { Animatable(1f) }
        val stopReading = { runtime.voice.stopReading() }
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

        val panelExit = remember(dismissingUi, state.dock, widthPx, heightPx) {
            if (!dismissingUi || phys.dragging || phys.flyingToDock) Offset.Zero else {
                val bounds = phys.clip.getBounds()
                when (state.dock) {
                    DockEdge.Bottom -> Offset(0f, heightPx - bounds.top + d)
                    DockEdge.Left -> Offset(-bounds.right - d, 0f)
                    DockEdge.Right -> Offset(widthPx - bounds.left + d, 0f)
                }
            }
        }
        fun panelShift(): Offset {
            if (panelExit == Offset.Zero) return Offset.Zero
            frameTick
            val travel = GooseMotionController.dismissTravel(phys.dismissProgress)
            return panelExit * travel
        }

        val ledScratch = remember { LedDotScratch() }
        val colors = LocalNothingSurfaceColors.current

        val showBottomContent = initializedUi && !draggingUi && !flyingUi && state.showsBottomBlackSpace
        val contentReveal by animateFloatAsState(
            targetValue = if (showBottomContent) 1f else 0f,
            animationSpec = if (reduceMotion) tween(0) else spring(dampingRatio = 0.82f, stiffness = 420f),
            label = "bottomContentReveal",
        )
        val sidePocketReveal = when {
            !initializedUi || draggingUi || flyingUi -> 0f
            leaving && !rail -> panelOpen
            else -> motion.chat
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(widthPx, heightPx, inDeck, state.dismissRequested) {
                    if (inDeck || state.dismissRequested) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!phys.flyingToDock && latestRail && down.position.y >= phys.hy - pocketHeight * .5f + CoilLayout.head * d) return@awaitEachGesture
                        val cur = latestState
                        val curNav = if (imeBottomPx > 0 && cur.isSideDocked) 0f else latestNavBottom
                        val curTop = latestStatusTop
                        val inPetrZone = when (cur.dock) {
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

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id.value == snap.pointerId } ?: break
                            val nowMs = System.currentTimeMillis()
                            if (change.isConsumed) anyChildConsumed = true
                            val nx = change.position.x.coerceIn(10f * d, widthPx - 10f * d)
                            val ny = change.position.y.coerceIn(curTop + 24f * d, heightPx - 10f * d)
                            if (!change.pressed) {
                                lastX = nx
                                lastY = ny
                                break
                            }
                            if (!startedDrag) {
                                val moved = hypot((nx - snap.startX).toDouble(), (ny - snap.startY).toDouble()).toFloat()
                                if (moved >= touchSlopPx) {
                                    startedDrag = true
                                    phys.activeSnapshot = snap
                                    if (cur.isSideDocked && !phys.flyingToDock) {
                                        phys.sRoot = PerimeterTrack.wallToPerimeterS(
                                            snap.originWall, phys.hx, sideRootY(), widthPx, heightPx,
                                        )
                                        phys.hy -= sideHeadLift()
                                    }
                                    if (!phys.flyingToDock) {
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
                        }

                        if (!startedDrag) {
                            if (!anyChildConsumed) {
                                val curTap = latestState
                                if (curTap.dock == DockEdge.Bottom) {
                                    if (!latestReduceMotion) {
                                        phys.pokeCombo = (phys.pokeCombo % NeckTrick.entries.size) + 1
                                        phys.neckMotion.play(NeckTrick.entries[phys.pokeCombo - 1])
                                        phys.pokeElapsedSec = 0f
                                    }
                                    motionImpulse++
                                    phys.crownYSp.impulse(-95f * d)
                                    phys.beakPulse = 0.88f
                                    phys.impactWave = max(phys.impactWave, 10f * d)
                                    if (curTap.prefs.hapticsEnabled) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    if (curTap.mode == PresentationMode.Idle || curTap.mode == PresentationMode.Dialog && !curTap.inputRequested) {
                                        onStartListening()
                                    }
                                    frameTick++
                                } else {
                                    toggleSidePocket()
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
                        )
                        if (outcome != GestureOutcome.Dismiss) {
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
                                controller.onDismissGesture()
                            }
                            GestureOutcome.TapToggle -> toggleSidePocket()
                            GestureOutcome.OpenBottomDialog -> {
                                controller.setMode(PresentationMode.Dialog)
                            }
                            is GestureOutcome.SnapToSide -> {
                                val targetEdge = DockEdge.fromPerimeterWall(outcome.edge)
                                phys.tx = if (targetEdge == DockEdge.Right) widthPx - GooseLiquidGeometry.SIDE_IDLE_REACH_DP * d else GooseLiquidGeometry.SIDE_IDLE_REACH_DP * d
                                phys.ty = outcome.targetY
                                phys.vx = releaseVx * 0.55f
                                phys.vy = releaseVy * 0.55f
                                val shouldFly = !latestReduceMotion
                                phys.flyingToDock = shouldFly
                                flyingUi = shouldFly
                                controller.onDockChanged(
                                    edge = targetEdge,
                                    yFraction = outcome.targetY / heightPx,
                                )
                                if (curAfter.inputRequested) controller.requestTextInput(false)
                                if (curAfter.mode == PresentationMode.Idle && latestHistory.entries.isNotEmpty()) {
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
                                controller.onDockChanged(DockEdge.Bottom)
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
                                controller.onDockChanged(
                                    edge = targetEdge,
                                    yFraction = outcome.targetY / heightPx,
                                )
                            }
                        }
                        frameTick++
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize().then(phys.beakWave.canvas).graphicsLayer()) {
                frameTick
                if (!phys.initialized) return@Canvas
                val cur = latestState
                val t = if (latestReduceMotion) 0f else phys.timeSec
                val retreat = GooseMotionController.dismissTravel(phys.dismissProgress)
                val waveStrength = 1f - retreat
                val voice = phys.voiceEnv.coerceIn(0f, 1f)
                val neckInFlight = phys.dragging || phys.flyingToDock

                val morphPath = ledScratch.liquid.wave
                morphPath.reset()
                if (progress < 1f && !latestReduceMotion && (phys.smoothInten > 0.01f || phys.ripple.active)) {
                    val corners = cornerRadiiProvider()
                    val focusU = phys.sRoot / perimLen
                    val morphOps = GooseLiquidGeometry.buildLocalLiquidAnchorPerimeter(
                        width = widthPx,
                        height = heightPx,
                        corners = corners,
                        focusU = focusU,
                        intensity = phys.smoothInten * waveStrength,
                        pullEnergy = phys.smoothPull,
                        wavePhase = phys.wavePhase,
                        density = d,
                        ripple = if (phys.ripple.active) phys.ripple else null,
                        drag = phys.dragWave * waveStrength,
                        steps = GooseLiquidGeometry.waveSteps(powerSaver),
                    )
                    if (morphOps.isNotEmpty()) {
                        GooseFacePainter.fillPath(morphOps, morphPath, evenOdd = true)
                    }
                }

                if (!neckInFlight && progress < 1f) {
                    val shift = panelShift()
                    if (shift == Offset.Zero) {
                        drawLiquidPanel(ledScratch, colors.deckFill, body = phys.clip, contour = phys.lastMainOps)
                    } else {
                        ledScratch.casingPath.reset()
                        ledScratch.casingPath.addPath(phys.clip, shift)
                        drawLiquidPanel(ledScratch, colors.deckFill)
                    }
                }

                if (inDeck) {
                    drawDeckReveal(progress, cur.dock, phys.hy, pocketWidth, pocketHeight, phys.botBarSp.value, d, colors.deckFill)
                    if (progress >= .86f) return@Canvas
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
                    val corners = cornerRadiiProvider()
                    val root = PerimeterTrack.edgePoint(phys.glide.tip, widthPx, heightPx, corners)
                    val shrink = 1f - phys.dragOutwardProg * 0.22f
                    val arrival = if (cur.isSideDocked) phys.arrival * (1f - retreat) else 0f
                    val landing = if (arrival > 0f) {
                        val center = phys.hy + sideHeadLift()
                        val right = cur.dock == DockEdge.Right
                        val dock = root.copy(
                            x = if (right) widthPx + 5f * d else -5f * d,
                            y = center + PrilivMotion.sideRoot(0f, 0f, sideActionTop(), d),
                        )
                        SideLanding(arrival, dock) { drop ->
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
                        headX = phys.hx + shakeX,
                        headY = phys.hy,
                        cell = lerp(3.15f, GooseLiquidGeometry.SIDE_IDLE_CELL_DP, arrival) * d * shrink,
                        dir = phys.facing,
                        timeSec = t,
                        emotion = emotion,
                        expression = phys.face,
                        colors = colors,
                        inBlackBg = false,
                        compact = false,
                        voiceLevel = voice,
                        beakOpenAmount = beakOpen,
                        wave = if (voiceOwner != null && !inDeck && !viewerVisible) phys.beakWave else null,
                        crownYOffsetPx = phys.crownYSp.value * lerp(.25f, .18f, arrival),
                        crownRotRad = phys.crownRotSp.value,
                        gazeX = gaze.x / d,
                        gazeY = gaze.y / d,
                        midLagX = phys.midLagX.value,
                        midLagY = phys.midLagY.value,
                        scratch = ledScratch,
                        worldRotRad = phys.worldRotRad * (1f - arrival),
                        landing = landing,
                        dismissProgress = phys.dismissProgress,
                        camera = camera,
                    )
                } else if (cur.dock == DockEdge.Bottom) {
                    val pose = bottomPose(phys.botBarSp.value, latestNavBottom)
                    val headY = heightPx - latestNavBottom - pose.lift * d
                    val cell = pose.cell * d
                    val root = PerimeterSample(
                        x = (pose.rootX + keyboard.blend(16f, 4f) * speechClearance) * d,
                        y = heightPx + 5f * d,
                        nx = 0f,
                        ny = -1f,
                        tx = -1f,
                        ty = 0f,
                        wall = PerimeterWall.Bottom,
                    )
                    drawLedWhiteNeckPetr(
                        root = root.copy(x = lerp(root.x, widthPx / 2f, progress), y = lerp(root.y, deckTop + portraitY + 19f * d, progress)),
                        headX = lerp(phys.hx + shakeX - nod * 4f + keyboard.progress * 10f * d * speechClearance, widthPx / 2f, progress),
                        headY = lerp(headY + ((phys.hy - phys.ty) * 0.35f).coerceIn(-3f * d, 12f * d) - nod * 5.5f, deckTop + portraitY, progress),
                        cell = lerp(cell, 1.7f * d, progress),
                        dir = -1f,
                        timeSec = t,
                        emotion = emotion,
                        expression = phys.face,
                        colors = colors,
                        inBlackBg = true,
                        compact = keyboard.progress > 0.8f,
                        voiceLevel = voice,
                        beakOpenAmount = beakOpen,
                        wave = if (voiceOwner != null && !inDeck && !viewerVisible) phys.beakWave else null,
                        crownYOffsetPx = phys.crownYSp.value * 0.22f,
                        crownRotRad = phys.crownRotSp.value,
                        gazeX = -1.45f * look,
                        gazeY = -0.84f * look,
                        midLagX = phys.midLagX.value * 0.5f - shakeX * 0.55f + neck * 3f,
                        midLagY = phys.midLagY.value * 0.45f - neck * 2f,
                        scratch = ledScratch,
                        neckPose = phys.neckMotion.pose,
                        dismissProgress = phys.dismissProgress,
                    )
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
                        drawLedWhiteNeckPetr(
                            root = root.copy(x = lerp(root.x, widthPx / 2f, progress), y = lerp(root.y, deckTop + portraitY + 19f * d, progress),
                                nx = dir * (1f - progress), ny = -progress),
                            headX = lerp(phys.hx + shakeX + (opened * 3f * d + nod * 3.5f) * dir, widthPx / 2f, progress),
                            headY = lerp(phys.hy - sideHeadLift() - nod * 2.8f, deckTop + portraitY, progress),
                            cell = lerp(cell, 1.7f * d, progress),
                            dir = dir,
                            timeSec = t,
                            emotion = emotion,
                            expression = phys.face,
                            colors = colors,
                            inBlackBg = true,
                            compact = true,
                            voiceLevel = voice,
                            beakOpenAmount = beakOpen,
                            wave = if (voiceOwner != null && !inDeck && !viewerVisible) phys.beakWave else null,
                            crownYOffsetPx = phys.crownYSp.value * 0.18f,
                            crownRotRad = phys.crownRotSp.value,
                            gazeX = lerp(1.3f * look, .3f, motion.coils) * dir,
                            gazeY = lerp(-.3f * look, .95f, motion.coils),
                            midLagX = phys.midLagX.value * 0.35f - shakeX * 0.45f,
                            midLagY = phys.midLagY.value * 0.35f,
                            scratch = ledScratch,
                            neckPose = phys.neckMotion.pose,
                            dismissProgress = phys.dismissProgress,
                            coilArrival = motion.coils * (1f - retreat),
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

            if (inDeck && progress > .78f) {
                DeckSurface(
                    progress, portraitY,
                    Modifier.fillMaxSize().padding(horizontal = 5.dp)
                        .padding(top = (deckTop / d).dp, bottom = (deckBottom / d + 59f).dp),
                )
            }

            if (!inDeck && state.isSideDocked && !draggingUi && !dismissingUi) {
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

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val ops = phys.lastMainOps
                        if (inDeck) {
                            drawContent()
                        } else if (ops.isNotEmpty() && !draggingUi && !flyingUi) {
                            val insideWave = state.dock == DockEdge.Bottom && !dismissingUi &&
                                imeBottomPx == 0 && bottomContentHeightPx > 0 &&
                                barHeight >= navBarBottomPx + max(132f * d, bottomContentHeightPx + 20f * d) &&
                                abs(phys.impactWave) < d
                            if (insideWave) {
                                drawContent()
                            } else {
                                val shift = panelShift()
                                translate(shift.x, shift.y) {
                                    clipPath(phys.clip) {
                                        this@drawWithContent.drawContent()
                                    }
                                }
                            }
                        }
                    },
            ) {
                if (state.isSideDocked && screens.isNotEmpty() && (rail || motion.rail > 0f) && !draggingUi && !flyingUi && !dismissingUi) {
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
                    Box(panel) {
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
                            onChat = closeCoils,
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
                                val top = panelY + min(pocketHeight, bodyHeight) * 0.5f - bodyHeight
                                IntOffset(0, lerp(top, deckTop + header, progress).roundToInt())
                            }
                            .graphicsLayer {
                                val reveal = min(sidePocketReveal, panelOpen)
                                alpha = reveal * bodyReveal.value
                                translationY = (1f - bodyReveal.value) * 6f * d
                                translationX = (if (state.dock == DockEdge.Right) 1f else -1f) * (1f - reveal) * 24f * d
                            }
                            .then(
                                if (inDeck) Modifier
                                    .width((lerp(pocketSize.width.toFloat(), widthPx, progress) / d).dp)
                                    .height((lerp(pocketSize.height.toFloat(), deckBodyHeight, progress) / d).dp)
                                else Modifier.widthIn(max = (maxPocketWidth / d).dp)
                                    .heightIn(max = (maxPocketHeight / d).dp)
                            )
                            .pocketActions(showChat && !inMotion)
                            .onSizeChanged { if (!inDeck) pocketSize = it }
                            .absolutePadding(
                                left = lerp(if (state.dock == DockEdge.Left) 70f else inset.value, 10f, progress).dp,
                                right = lerp(if (state.dock == DockEdge.Right) 70f else inset.value, 10f, progress).dp,
                                top = (14f * (1f - progress)).dp,
                                bottom = (10f * (1f - progress)).dp,
                            )
                            .clipToBounds()
                            .then(if (inDeck) Modifier else replySpace),
                        contentAlignment = if (state.dock == DockEdge.Right) Alignment.CenterEnd else Alignment.CenterStart,
                    ) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                            SidePocketContent(
                                progress = progress,
                                onSendQueuedNow = onSendQueuedNow,
                                onRemoveQueued = onRemoveQueued,
                                onResumeQueue = onResumeQueue,
                                onShowScreens = openCoils,
                                maxWidth = (maxPocketWidth / d - 92f).dp,
                                onOpenSettings = onOpenSettings,
                                history = history,
                                runtime = runtime,
                                state = pocketState,
                                voiceLane = phys.beakWave.lane,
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
                    if (state.mode != PresentationMode.Listening && !rail) {
                        PetrBadge(
                            Modifier
                                .align(align)
                                .offset {
                                    IntOffset(0, (panelY - sideExtension(panelOpen) - 58f * d).roundToInt())
                                }
                                .absolutePadding(left = 4.dp, right = 4.dp)
                                .widthIn(max = 62.dp)
                                .graphicsLayer { alpha = sidePocketReveal * bodyReveal.value * (1f - progress) },
                        )
                    }
                    if (showChat && !voicePanel && !inDeck) {
                        val actionSlot = Modifier
                            .align(align)
                            .offset {
                                IntOffset(0, (panelY + sideActionTop()).roundToInt())
                            }
                            .absolutePadding(
                                left = if (state.dock == DockEdge.Left) 9.dp else 0.dp,
                                right = if (state.dock == DockEdge.Right) 9.dp else 0.dp,
                            )
                            .width(48.dp)
                            .graphicsLayer { alpha = sidePocketReveal }
                        SpeechActionSlot(readingAloud, stopReading, actionSlot) {
                            if (!otherHome && pocketSize.height > 136f * d) {
                                SideExpandButton(
                                    modifier = Modifier,
                                    onExpand = {
                                        if (!readingAloud && !view.context.hasOtherHome()) {
                                            controller.onDockChanged(DockEdge.Bottom)
                                            if (state.mode == PresentationMode.Idle) controller.setMode(PresentationMode.Dialog)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                if (!state.isSideDocked && contentReveal > 0.02f) {
                    val navBottomDp = (navBarBottomPx / d).dp
                    Box(
                        modifier = Modifier
                            .align(AbsoluteAlignment.BottomRight)
                            .offset {
                                val pose = bottomPose(barHeight, latestNavBottom)
                                IntOffset(0, -(latestNavBottom + (pose.lift + pose.cell * 8.6f + 4f) * d).roundToInt())
                            }
                            .width(PrilivMotion.BOTTOM_RAIL_DP.dp)
                            .padding(horizontal = 5.dp)
                            .graphicsLayer { alpha = if (voicePanel) 0f else contentReveal * bodyReveal.value * (1f - progress) },
                        contentAlignment = Alignment.Center,
                    ) {
                        PetrBadge(Modifier)
                    }
                    val maxOverlayContentDp = PrilivMotion.bottomContentLimitDp(heightPx / d, navBarBottomPx / d).dp

                    if (!voicePanel && !inDeck) {
                        val actionSlot = Modifier
                            .align(AbsoluteAlignment.BottomRight)
                            .absolutePadding(right = PrilivMotion.BOTTOM_RAIL_DP.dp - 48.dp, bottom = navBottomDp + 11.dp)
                            .graphicsLayer { alpha = contentReveal }
                        SpeechActionSlot(readingAloud, stopReading, actionSlot)
                    }
                    Box(
                        modifier = Modifier
                            .align(AbsoluteAlignment.BottomLeft)
                            .graphicsLayer {
                                alpha = contentReveal * bodyReveal.value
                                translationY = (1f - alpha) * 12f * d
                            }
                            .absolutePadding(
                                left = lerp(if (voicePanel) 0f else 12f, 10f, progress).dp,
                                right = lerp(if (voicePanel) 0f else PrilivMotion.BOTTOM_RAIL_DP, 10f, progress).dp,
                                bottom = lerp(navBottomDp.value + 10f, deckBottom / d, progress).dp,
                            )
                            .then(
                                if (inDeck) Modifier.height((lerp(bottomContentHeightPx.toFloat(), deckBodyHeight, progress) / d).dp)
                                else Modifier.heightIn(max = maxOverlayContentDp)
                            )
                            .clipToBounds()
                            .onSizeChanged { measured ->
                                if (!inDeck && measured.height > 0 && measured.height != bottomContentHeightPx) {
                                    bottomContentHeightPx = measured.height
                                }
                            }
                            .padding(top = (36f * waveArrow * (1f - progress)).dp)
                            .then(if (inDeck) Modifier else replySpace),
                    ) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                            BottomBlackSpaceContent(
                                progress = progress,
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
            if (inDeck || !leaving && deckAvailable && (showChat && sidePocketReveal > .95f || showBottomContent && contentReveal > .95f && waveArrow > 0f)) {
                val side = state.isSideDocked
                val sideSpeech = side && readingAloud
                val room = hasDeckArrowRoom(side, sideSpeech, pocketHeight / d)
                if (inDeck || room) {
                    val startX = if (state.dock == DockEdge.Right) widthPx - 57f * d else 9f * d
                    val startY = if (side) panelY + sideActionTop() - if (sideSpeech) 50f * d else 0f
                        else heightPx - barHeight + 13f * d
                    val endX = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 9f * d else widthPx - 57f * d
                    val arrow = Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset {
                        IntOffset(lerp(startX, endX, progress).roundToInt(), lerp(startY, deckTop, progress).roundToInt())
                    }
                    if (inDeck && progress > .5f) {
                        if (progress >= .86f) {
                            DeckPortrait(
                                runtime, history, portraitSize.dp, deckTop + portraitY, progress,
                                Modifier.align(Alignment.TopCenter),
                            )
                        }
                        AssistantDeckHeader(
                            runtime, history, progress, ((small + 8f) * (1f - large)).dp,
                            readingAloud, stopReading, onOpenSettings, onDismissOverlay,
                            modifier = Modifier.fillMaxSize().absolutePadding(top = (deckTop / d).dp, bottom = (deckBottom / d).dp),
                        )
                    }
                    if (!inMotion) {
                        androidx.compose.runtime.key(inDeck, state.dock, sideSpeech) {
                            SideExpandButton(
                                modifier = arrow.graphicsLayer {
                                    alpha = if (side || inDeck) 1f else waveArrow
                                },
                                expanded = inDeck,
                                onExpand = if (inDeck) controller::collapseDeck else expand,
                            )
                        }
                    } else {
                        Box(Modifier.fillMaxSize().pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        })
                        DeckArrows(arrow.graphicsLayer { alpha = if (allowExpansion) 1f else progress }, progress)
                    }
                }
            }
        }
    }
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
    if (state.dock == DockEdge.Bottom) {
        val barH = max(12f * d, phys.botBarSp.value)
        return GooseLiquidGeometry.buildBottomBlackSpace(
            width = widthPx,
            height = heightPx,
            gooseX = phys.hx,
            barHeight = barH,
            scale = d,
            timeSec = phys.wavePhase,
            voiceLevel = phys.voiceEnv,
            catchSec = phys.catchSec,
            catchStrength = phys.catchStrength,
            active = activeWave,
            activity = (phys.morphWave / 0.65f).coerceIn(0f, 1f),
            impactWave = phys.impactWave,
        )
    }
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
