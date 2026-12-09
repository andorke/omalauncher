package dev.omalauncher.system.devicecontrol.overlay

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import dev.omalauncher.system.PhoneControlService
import dev.omalauncher.system.devicecontrol.ApprovalOutcome
import dev.omalauncher.system.devicecontrol.DeviceControlSettings
import dev.omalauncher.system.devicecontrol.DeviceControlUiState
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.OverlayPhase
import dev.omalauncher.system.devicecontrol.virtualscreen.DisplaySpec
import dev.omalauncher.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class DeviceOverlayCallbacks(
    val onPause: (String?) -> Unit = {},
    val onResume: (String?) -> Unit = {},
    val onStop: (String?) -> Unit = {},
    val onStopAll: () -> Unit = {},
    val onApproval: (ApprovalOutcome, String?) -> Unit = { _, _ -> },
    val onAnswer: (String?, String?) -> Unit = { _, _ -> },
    val onOpenViewer: (String?) -> Unit = {},
    val onHandOff: (String?) -> Unit = {},
    val onOpenChat: () -> Unit = {},
    val onFocusSession: (String) -> Unit = {},
)

data class OverlayHostPlan(
    val mountMainEdge: Boolean,
    val fadeOutMainEdge: Boolean,
    val mountBubble: Boolean,
    val mountConfirm: Boolean,
    val confirmFocusable: Boolean,
    val triggerVirtualLaunch: Boolean,
    val cancelVirtualLaunch: Boolean,
    val pulseMultiVirtualAdded: Boolean = false,
)

class OverlayHostPlanner {
    private var virtualSessionActive = false
    private var previousVirtualCount = 0
    private var previousPhase = OverlayPhase.Idle
    private var mainEdgeActive = false

    fun plan(
        state: DeviceSessionUiState,
        viewerVisible: Boolean = false,
        bubbleDismissed: Boolean = false,
        launchAnimating: Boolean = false,
    ): OverlayHostPlan {
        val ui =
            if (state.active) {
                DeviceControlUiState(
                    sessions = listOf(state),
                    focusedSessionId = state.sessionId,
                    palette = state.palette,
                    paletteVersion = state.paletteVersion,
                )
            } else {
                DeviceControlUiState(
                    sessions = emptyList(),
                    focusedSessionId = null,
                    palette = state.palette,
                    paletteVersion = state.paletteVersion,
                )
            }
        return plan(ui, viewerVisible, bubbleDismissed, launchAnimating)
    }

    fun plan(
        ui: DeviceControlUiState,
        viewerVisible: Boolean = false,
        bubbleDismissed: Boolean = false,
        launchAnimating: Boolean = false,
    ): OverlayHostPlan {
        val virtuals = ui.virtualSessions
        val virtualCount = virtuals.size
        val isVirtualRunning = virtualCount > 0
        val main = ui.mainSession
        val isMainRunning = main != null
        val focused = ui.focused

        val triggerVirtualLaunch =
            isVirtualRunning &&
                !bubbleDismissed &&
                !viewerVisible &&
                (
                    !virtualSessionActive ||
                        (virtualCount == 1 && focused.mode == DisplayMode.Virtual && focused.phase == OverlayPhase.Invocation && previousPhase != OverlayPhase.Invocation)
                )
        val pulseMultiVirtualAdded =
            isVirtualRunning &&
                virtualSessionActive &&
                virtualCount > previousVirtualCount &&
                !triggerVirtualLaunch &&
                !bubbleDismissed &&
                !viewerVisible
        val cancelVirtualLaunch =
            virtualSessionActive && !isVirtualRunning
        virtualSessionActive = isVirtualRunning
        previousVirtualCount = virtualCount

        val hasMainCard = main != null && (main.pendingApproval != null || main.pendingQuestion != null)
        val mountMainEdge = isMainRunning
        val fadeOutMainEdge =
            !isMainRunning && mainEdgeActive && (focused.phase == OverlayPhase.Exit || !focused.active || focused.mode != DisplayMode.Main)
        val mountConfirm = isMainRunning && hasMainCard
        val confirmFocusable = mountConfirm && main.pendingQuestion != null
        val mountBubble =
            when {
                isMainRunning -> !hasMainCard && !bubbleDismissed
                isVirtualRunning -> !viewerVisible && !bubbleDismissed && !launchAnimating && !triggerVirtualLaunch
                else -> false
            }

        mainEdgeActive = mountMainEdge
        previousPhase = focused.phase

        return OverlayHostPlan(
            mountMainEdge = mountMainEdge,
            fadeOutMainEdge = fadeOutMainEdge,
            mountBubble = mountBubble,
            mountConfirm = mountConfirm,
            confirmFocusable = confirmFocusable,
            triggerVirtualLaunch = triggerVirtualLaunch,
            cancelVirtualLaunch = cancelVirtualLaunch,
            pulseMultiVirtualAdded = pulseMultiVirtualAdded,
        )
    }

    fun reset() {
        virtualSessionActive = false
        previousVirtualCount = 0
        previousPhase = OverlayPhase.Idle
        mainEdgeActive = false
    }
}

class DeviceOverlayHost(
    private val serviceProvider: () -> PhoneControlService?,
    private val settings: DeviceControlSettings,
    private val callbacks: DeviceOverlayCallbacks = DeviceOverlayCallbacks(),
    private val themeAccentProvider: () -> FloatArray = ::defaultThemeAccentRgb,
    private val framesForSession: (String) -> StateFlow<Bitmap?> = { MutableStateFlow<Bitmap?>(null).asStateFlow() },
    private val displaySpecForSession: (String) -> DisplaySpec? = { null },
    private val scope: CoroutineScope? = null,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val planner = OverlayHostPlanner()

    private val _bubbleHiddenInShade = MutableStateFlow(false)
    val bubbleHiddenInShade: StateFlow<Boolean> = _bubbleHiddenInShade.asStateFlow()

    private var ownedScope: CoroutineScope? = null
    private var activeScope: CoroutineScope? = null
    private var bindJob: Job? = null

    private var edgeWm: WindowManager? = null
    private var edgeContainer: FrameLayout? = null
    private var edgeOverlayView: GeminiEdgeOverlayView? = null
    private var actionIndicatorView: ActionIndicatorView? = null

    private var launchWm: WindowManager? = null
    private var launchOverlayView: VirtualScreenLaunchOverlayView? = null

    private var bubbleWm: WindowManager? = null
    private var bubbleView: ControlBubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var popoverWm: WindowManager? = null
    private var popoverView: OrbPopoverView? = null

    private var dismissWm: WindowManager? = null
    private var dismissView: BubbleDismissOverlayView? = null

    private var confirmWm: WindowManager? = null
    private var confirmView: ConfirmCardView? = null
    private var confirmParams: WindowManager.LayoutParams? = null
    private var confirmCurrentlyFocusable = false

    private var lastTapSeq = -1
    private var lastSwipeSeq = -1
    private var imeShownForQuestion = false
    private var viewerVisible = false
    private var bubbleDismissedForSession = false
    private var launchAnimating = false
    private var latestUi = DeviceControlUiState()

    @Volatile
    private var destroyed = false

    @Volatile
    private var currentMaskRect: Rect? = null

    val maskRect: Rect?
        get() = currentMaskRect?.let { Rect(it) }

    fun bind(
        scope: CoroutineScope,
        stateFlow: StateFlow<DeviceSessionUiState>,
    ) {
        bindJob?.cancel()
        activeScope = scope
        destroyed = false
        bindJob =
            scope.launch(Dispatchers.Main.immediate) {
                stateFlow.collect { state ->
                    if (!destroyed) {
                        val wrapped =
                            if (state.active) {
                                DeviceControlUiState(
                                    sessions = listOf(state),
                                    focusedSessionId = state.sessionId,
                                    palette = state.palette,
                                    paletteVersion = state.paletteVersion,
                                )
                            } else {
                                DeviceControlUiState(
                                    sessions = emptyList(),
                                    focusedSessionId = null,
                                    palette = state.palette,
                                    paletteVersion = state.paletteVersion,
                                )
                            }
                        applyStateOnMain(wrapped)
                    }
                }
            }
    }

    fun bindSessions(
        scope: CoroutineScope,
        sessionsFlow: StateFlow<DeviceControlUiState>,
    ) {
        bindJob?.cancel()
        activeScope = scope
        destroyed = false
        bindJob =
            scope.launch(Dispatchers.Main.immediate) {
                sessionsFlow.collect { ui ->
                    if (!destroyed) {
                        applyStateOnMain(ui)
                    }
                }
            }
    }

    fun showBubble() {
        runOnMain {
            if (destroyed) return@runOnMain
            bubbleDismissedForSession = false
            _bubbleHiddenInShade.value = false
            applyStateOnMain(latestUi)
        }
    }

    fun hideBubbleToShade() {
        runOnMain {
            if (destroyed) return@runOnMain
            bubbleDismissedForSession = true
            _bubbleHiddenInShade.value = true
            removePopoverWindow()
            removeDismissWindow()
            removeVirtualLaunchWindow()
            launchAnimating = false
            removeBubbleWindow()
        }
    }

    fun setViewerVisible(visible: Boolean) {
        runOnMain {
            if (destroyed || viewerVisible == visible) return@runOnMain
            viewerVisible = visible
            if (visible) {
                removePopoverWindow()
                removeDismissWindow()
            }
            applyStateOnMain(latestUi)
        }
    }

    fun destroy() {
        destroyed = true
        bindJob?.cancel()
        bindJob = null
        ownedScope?.cancel()
        ownedScope = null
        activeScope = null
        currentMaskRect = null
        runOnMain {
            planner.reset()
            viewerVisible = false
            bubbleDismissedForSession = false
            _bubbleHiddenInShade.value = false
            launchAnimating = false
            removePopoverWindow()
            removeDismissWindow()
            removeVirtualLaunchWindow()
            removeConfirmWindow()
            removeBubbleWindow()
            removeMainEdgeWindow()
            lastTapSeq = -1
            lastSwipeSeq = -1
            imeShownForQuestion = false
        }
    }

    private fun applyStateOnMain(ui: DeviceControlUiState) {
        latestUi = ui
        val focused = ui.focused
        if (!ui.hasActiveSession) {
            bubbleDismissedForSession = false
            _bubbleHiddenInShade.value = false
            launchAnimating = false
        }
        val plan =
            planner.plan(
                ui = ui,
                viewerVisible = viewerVisible,
                bubbleDismissed = bubbleDismissedForSession,
                launchAnimating = launchAnimating,
            )
        val accentRgb = runCatching { themeAccentProvider() }.getOrElse { defaultThemeAccentRgb() }

        if (plan.cancelVirtualLaunch || plan.mountMainEdge) {
            launchAnimating = false
            removeVirtualLaunchWindow()
        }

        if (plan.triggerVirtualLaunch) {
            removePopoverWindow()
            removeDismissWindow()
            removeConfirmWindow()
            removeBubbleWindow()
            removeMainEdgeWindow()
            launchAnimating = true
            showVirtualLaunchWindow(focused, accentRgb)
            return
        }

        launchOverlayView?.setPalette(focused.palette, accentRgb)
        launchOverlayView?.setGoal(focused.goal)

        val service = serviceProvider()
        if (service == null) {
            imeShownForQuestion = false
            removePopoverWindow()
            removeDismissWindow()
            removeConfirmWindow()
            removeBubbleWindow()
            removeMainEdgeWindow()
            return
        }

        val main = ui.mainSession
        if (plan.mountMainEdge && main != null) {
            ensureMainEdgeWindow(service)
            edgeOverlayView?.setOnExitFinishedListener(null)
            edgeOverlayView?.setPalette(main.palette, accentRgb)
            edgeOverlayView?.setPhase(main.phase)
            dispatchIndicators(main)

            if (plan.mountConfirm) {
                if (plan.confirmFocusable) {
                    if (!imeShownForQuestion) {
                        imeShownForQuestion = true
                        service.setSoftKeyboardHidden(false)
                    }
                } else if (imeShownForQuestion) {
                    imeShownForQuestion = false
                    if (main.phase != OverlayPhase.Manual && !main.paused) {
                        service.setSoftKeyboardHidden(true)
                    }
                }
                ensureConfirmWindow(service, plan.confirmFocusable)
                confirmView?.render(
                    approval = main.pendingApproval,
                    question = main.pendingQuestion,
                    showHandOff = main.pendingApproval?.isVirtual == true,
                )
            } else {
                if (imeShownForQuestion) {
                    imeShownForQuestion = false
                    if (main.phase != OverlayPhase.Manual && !main.paused) {
                        service.setSoftKeyboardHidden(true)
                    }
                }
                removeConfirmWindow()
            }
        } else {
            if (imeShownForQuestion) {
                imeShownForQuestion = false
                service.setSoftKeyboardHidden(false)
            }
            removeConfirmWindow()
            if (plan.fadeOutMainEdge) {
                actionIndicatorView?.clear()
                val edge = edgeOverlayView
                if (edge != null) {
                    edge.setOnExitFinishedListener {
                        removeMainEdgeWindow()
                    }
                    edge.setPhase(OverlayPhase.Exit)
                } else {
                    removeMainEdgeWindow()
                }
                lastTapSeq = -1
                lastSwipeSeq = -1
            } else if (!ui.hasActiveSession && edgeOverlayView == null) {
                lastTapSeq = -1
                lastSwipeSeq = -1
            }
        }

        if (plan.mountBubble) {
            val virtualCount = ui.virtualSessions.size.coerceAtLeast(1)
            ensureBubbleWindow(service, focused, virtualCount, accentRgb)
            bubbleView?.setPalette(focused.palette, accentRgb)
            bubbleView?.updateState(focused, virtualCount)
            bubbleView?.clampToVisibleBounds()
            if (plan.pulseMultiVirtualAdded) {
                bubbleView?.playMultiAddPulse()
            }
            popoverView?.setPalette(focused.palette, accentRgb)
            popoverView?.render(ui)
        } else {
            removePopoverWindow()
            removeDismissWindow()
            removeBubbleWindow()
        }
    }

    private fun dispatchIndicators(state: DeviceSessionUiState) {
        val indicator = actionIndicatorView ?: return
        val tap = state.lastTap
        if (tap == null) {
            lastTapSeq = -1
        } else if (tap.seq != lastTapSeq) {
            lastTapSeq = tap.seq
            indicator.showTap(tap.x.toFloat(), tap.y.toFloat(), tap.label, tap.isTyping)
        }
        val swipe = state.lastSwipe
        if (swipe == null) {
            lastSwipeSeq = -1
        } else if (swipe.seq != lastSwipeSeq) {
            lastSwipeSeq = swipe.seq
            indicator.showSwipe(
                swipe.x1.toFloat(),
                swipe.y1.toFloat(),
                swipe.x2.toFloat(),
                swipe.y2.toFloat(),
                swipe.label,
            )
        }
    }

    private fun ensureMainEdgeWindow(service: PhoneControlService) {
        if (edgeContainer != null) return
        val wm = service.getSystemService(WindowManager::class.java) ?: return
        val container = FrameLayout(service)
        val edge =
            GeminiEdgeOverlayView(service).apply {
                setIntensity(GeminiEdgeOverlayView.DEFAULT_INTENSITY)
                setOnExitFinishedListener(null)
            }
        val indicator = ActionIndicatorView(service)
        container.addView(edge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        container.addView(indicator, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val added = runCatching { wm.addView(container, nonTouchableFullscreenParams()); true }.getOrDefault(false)
        if (added) {
            edgeWm = wm
            edgeContainer = container
            edgeOverlayView = edge
            actionIndicatorView = indicator
        }
    }

    private fun removeMainEdgeWindow() {
        val view = edgeContainer
        val wm = edgeWm
        edgeOverlayView?.setOnExitFinishedListener(null)
        edgeOverlayView?.stopImmediately()
        actionIndicatorView?.clear()
        edgeContainer = null
        edgeOverlayView = null
        actionIndicatorView = null
        edgeWm = null
        if (view != null && wm != null) {
            runCatching { wm.removeViewImmediate(view) }
        }
    }

    private fun showVirtualLaunchWindow(
        state: DeviceSessionUiState,
        accentRgb: FloatArray,
    ) {
        removeVirtualLaunchWindow()
        val service = serviceProvider() ?: run {
            launchAnimating = false
            return
        }
        val wm = service.getSystemService(WindowManager::class.java) ?: run {
            launchAnimating = false
            return
        }
        val density = service.resources.displayMetrics.density
        val marginPx = (8f * density).roundToInt()
        val orbSize = (58f * density).roundToInt()
        val screen = screenBounds(service, wm)
        val (topInset, bottomInset) = verticalInsets(service, wm)
        val (orbX, orbY) =
            BubbleSnap.positionFor(
                left = settings.bubbleLeft,
                yFraction = settings.bubbleYFraction,
                bubbleW = orbSize,
                bubbleH = orbSize,
                screenW = screen.width(),
                screenH = screen.height(),
                marginPx = marginPx,
                topInsetPx = topInset.coerceAtLeast(marginPx),
                bottomInsetPx = bottomInset.coerceAtLeast(marginPx),
            )
        val launchView =
            VirtualScreenLaunchOverlayView(service).apply {
                setPalette(state.palette, accentRgb)
                setGoal(state.goal)
                setOrbAnchor(
                    centerX = orbX + orbSize * 0.5f,
                    centerY = orbY + orbSize * 0.5f,
                    radiusPx = 25f * density,
                )
            }
        val added = runCatching { wm.addView(launchView, nonTouchableFullscreenParams()); true }.getOrDefault(false)
        if (!added) {
            launchAnimating = false
            return
        }
        launchWm = wm
        launchOverlayView = launchView
        launchView.start {
            runOnMain {
                if (launchOverlayView === launchView) {
                    launchAnimating = false
                    if (!destroyed) {
                        applyStateOnMain(latestUi)
                    }
                    removeVirtualLaunchWindow()
                }
            }
        }
    }

    private fun removeVirtualLaunchWindow() {
        val view = launchOverlayView
        val wm = launchWm
        launchOverlayView = null
        launchWm = null
        if (view != null) {
            view.stopImmediately()
            if (wm != null) {
                runCatching { wm.removeViewImmediate(view) }
            }
        }
    }

    @SuppressLint("RtlHardcoded")
    private fun ensureBubbleWindow(
        service: PhoneControlService,
        state: DeviceSessionUiState,
        virtualCount: Int,
        accentRgb: FloatArray,
    ) {
        if (bubbleView != null) return
        val wm = service.getSystemService(WindowManager::class.java) ?: return
        val density = service.resources.displayMetrics.density
        val marginPx = (8f * density).roundToInt()
        val orbSize = (58f * density).roundToInt()
        val screen = screenBounds(service, wm)
        val (topInset, bottomInset) = verticalInsets(service, wm)
        val (initX, initY) =
            BubbleSnap.positionFor(
                left = settings.bubbleLeft,
                yFraction = settings.bubbleYFraction,
                bubbleW = orbSize,
                bubbleH = orbSize,
                screenW = screen.width(),
                screenH = screen.height(),
                marginPx = marginPx,
                topInsetPx = topInset.coerceAtLeast(marginPx),
                bottomInsetPx = bottomInset.coerceAtLeast(marginPx),
            )
        val params =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = initX
                y = initY
                applyCutoutMode(this)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    fitInsetsTypes = 0
                }
            }
        var createdView: ControlBubbleView? = null
        val view =
            ControlBubbleView(
                context = service,
                onTapToggle = { togglePopover(service) },
                onLongPressTogglePause = {
                    val cur = latestUi.focused
                    if (cur.paused || cur.phase == OverlayPhase.Manual) {
                        callbacks.onResume(cur.sessionId)
                    } else {
                        callbacks.onPause(cur.sessionId)
                    }
                },
                onDragStateChanged = { draggingNow, cx, cy ->
                    handleBubbleDrag(service, wm, draggingNow, cx, cy)
                },
                onDragReleasedOnTarget = { target ->
                    when (target) {
                        DismissTarget.Hide -> hideBubbleToShade()
                        DismissTarget.Stop -> {
                            removePopoverWindow()
                            removeDismissWindow()
                            callbacks.onStopAll()
                        }
                        DismissTarget.None -> Unit
                    }
                },
                onMoveWindow = { nx, ny ->
                    val p = bubbleParams
                    val targetWm = bubbleWm
                    val targetView = bubbleView
                    if (p != null && targetWm != null && targetView != null && targetView === createdView) {
                        p.x = nx
                        p.y = ny
                        runCatching { targetWm.updateViewLayout(targetView, p) }
                    }
                },
                onPositionCommitted = { left, yFraction ->
                    settings.saveBubblePosition(left, yFraction)
                },
                onMaskRectChanged = { rect ->
                    if (bubbleView === createdView) {
                        currentMaskRect = if (latestUi.mainSession != null) Rect(rect) else null
                    }
                },
                screenBoundsProvider = { screenBounds(service, wm) },
                verticalInsetsProvider = { verticalInsets(service, wm) },
            ).apply {
                setPalette(state.palette, accentRgb)
                updateState(state, virtualCount)
                setWindowPosition(
                    x = initX,
                    y = initY,
                    dockLeft = settings.bubbleLeft,
                    yFraction = settings.bubbleYFraction,
                )
            }
        createdView = view

        val added = runCatching { wm.addView(view, params); true }.getOrDefault(false)
        if (added) {
            bubbleWm = wm
            bubbleView = view
            bubbleParams = params
        }
    }

    private fun removeBubbleWindow() {
        val view = bubbleView
        val wm = bubbleWm
        bubbleView = null
        bubbleParams = null
        bubbleWm = null
        currentMaskRect = null
        if (view != null && wm != null) {
            runCatching { wm.removeViewImmediate(view) }
        }
    }

    @SuppressLint("RtlHardcoded")
    private fun togglePopover(service: PhoneControlService) {
        val existing = popoverView
        if (existing != null) {
            existing.collapseToOrb()
            return
        }
        val orb = bubbleView ?: return
        val wm = service.getSystemService(WindowManager::class.java) ?: return
        val density = service.resources.displayMetrics.density
        val screen = screenBounds(service, wm)
        val (topInset, bottomInset) = verticalInsets(service, wm)
        val orbW = orb.width.takeIf { it > 0 } ?: (58f * density).roundToInt()
        val orbH = orb.height.takeIf { it > 0 } ?: (58f * density).roundToInt()
        val orbRect =
            RectF(
                orb.currentWindowX.toFloat(),
                orb.currentWindowY.toFloat(),
                (orb.currentWindowX + orbW).toFloat(),
                (orb.currentWindowY + orbH).toFloat(),
            )
        val accentRgb = runCatching { themeAccentProvider() }.getOrElse { defaultThemeAccentRgb() }

        val params =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                applyCutoutMode(this)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    fitInsetsTypes = 0
                }
            }

        val view =
            OrbPopoverView(
                context = service,
                orbStartRect = orbRect,
                dockLeft = orb.isDockedLeft,
                screenW = screen.width(),
                screenH = screen.height(),
                topInset = topInset,
                bottomInset = bottomInset,
                onSelectSession = { sid -> callbacks.onFocusSession(sid) },
                onOpenViewer = { sid ->
                    removePopoverWindow()
                    callbacks.onOpenViewer(sid)
                },
                onPause = { sid -> callbacks.onPause(sid) },
                onResume = { sid -> callbacks.onResume(sid) },
                onHandOff = { sid ->
                    removePopoverWindow()
                    callbacks.onHandOff(sid)
                },
                onOpenChat = {
                    removePopoverWindow()
                    callbacks.onOpenChat()
                },
                onApprove = { outcome, sid ->
                    if (outcome == ApprovalOutcome.HandOffToMain) {
                        removePopoverWindow()
                    }
                    callbacks.onApproval(outcome, sid)
                },
                onHideToShade = { hideBubbleToShade() },
                onStop = { sid ->
                    if (latestUi.virtualSessions.size <= 1) {
                        removePopoverWindow()
                    }
                    callbacks.onStop(sid)
                },
                onStopAll = {
                    removePopoverWindow()
                    callbacks.onStopAll()
                },
                onCollapsed = {
                    removePopoverWindow()
                },
            ).apply {
                setPalette(latestUi.palette, accentRgb)
                val targetScope = activeScope
                if (targetScope != null) {
                    bind(targetScope, framesForSession, displaySpecForSession)
                }
                render(latestUi)
            }

        val added = runCatching { wm.addView(view, params); true }.getOrDefault(false)
        if (added) {
            popoverWm = wm
            popoverView = view
            orb.setExpanded(true)
            orb.visibility = View.INVISIBLE
            view.expandFromOrb()
        }
    }

    private fun removePopoverWindow() {
        val view = popoverView
        val wm = popoverWm
        popoverView = null
        popoverWm = null
        bubbleView?.let { orb ->
            orb.setExpanded(false)
            orb.visibility = View.VISIBLE
        }
        if (view != null) {
            view.release()
            if (wm != null) {
                runCatching { wm.removeViewImmediate(view) }
            }
        }
    }

    private fun handleBubbleDrag(
        service: PhoneControlService,
        wm: WindowManager,
        draggingNow: Boolean,
        centerX: Float,
        centerY: Float,
    ): DismissTargetHit {
        if (!draggingNow) {
            removeDismissWindow()
            return DismissTargetHit(DismissTarget.None)
        }
        if (popoverView != null) {
            removePopoverWindow()
        }
        val screen = screenBounds(service, wm)
        val (_, bottomInset) = systemBarVerticalInsets(service, wm)
        if (dismissView == null) {
            val view =
                BubbleDismissOverlayView(service).apply {
                    setBottomInset(bottomInset)
                }
            val added = runCatching { wm.addView(view, nonTouchableFullscreenParams()); true }.getOrDefault(false)
            if (added) {
                dismissWm = wm
                dismissView = view
                view.animateIn()
            }
        }
        val hit =
            DismissTargetZone.hitTest(
                orbCenterX = centerX,
                orbCenterY = centerY,
                screenW = screen.width(),
                screenH = screen.height(),
                density = service.resources.displayMetrics.density,
                bottomInsetPx = bottomInset,
            )
        dismissView?.setActiveTarget(hit.target)
        return hit
    }

    private fun removeDismissWindow() {
        val view = dismissView
        val wm = dismissWm
        dismissView = null
        dismissWm = null
        if (view != null) {
            view.stopImmediately()
            if (wm != null) {
                runCatching { wm.removeViewImmediate(view) }
            }
        }
    }

    private fun ensureConfirmWindow(
        service: PhoneControlService,
        focusable: Boolean,
    ) {
        val existingView = confirmView
        val existingParams = confirmParams
        val existingWm = confirmWm
        if (existingView != null && existingParams != null && existingWm != null) {
            if (confirmCurrentlyFocusable != focusable) {
                confirmCurrentlyFocusable = focusable
                existingParams.flags = confirmWindowFlags(focusable)
                existingParams.softInputMode = confirmSoftInputMode(focusable)
                runCatching { existingWm.updateViewLayout(existingView, existingParams) }
            }
            return
        }
        val wm = service.getSystemService(WindowManager::class.java) ?: return
        val params =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                confirmWindowFlags(focusable),
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                softInputMode = confirmSoftInputMode(focusable)
                applyCutoutMode(this)
            }
        val view =
            ConfirmCardView(
                context = service,
                onApproval = { outcome -> callbacks.onApproval(outcome, latestUi.mainSession?.sessionId) },
                onAnswer = { answer -> callbacks.onAnswer(answer, latestUi.mainSession?.sessionId) },
                onStop = { callbacks.onStop(latestUi.mainSession?.sessionId) },
            )
        val added = runCatching { wm.addView(view, params); true }.getOrDefault(false)
        if (added) {
            confirmWm = wm
            confirmView = view
            confirmParams = params
            confirmCurrentlyFocusable = focusable
        }
    }

    private fun removeConfirmWindow() {
        val view = confirmView
        val wm = confirmWm
        confirmView = null
        confirmParams = null
        confirmWm = null
        confirmCurrentlyFocusable = false
        if (view != null && wm != null) {
            runCatching { wm.removeViewImmediate(view) }
        }
    }

    private fun confirmWindowFlags(focusable: Boolean): Int =
        if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        }

    @Suppress("DEPRECATION")
    private fun confirmSoftInputMode(focusable: Boolean): Int =
        if (focusable) {
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        }

    private fun nonTouchableFullscreenParams(): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            applyCutoutMode(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }

    private fun applyCutoutMode(params: WindowManager.LayoutParams) {
        params.layoutInDisplayCutoutMode =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
    }

    private fun screenBounds(
        service: PhoneControlService,
        wm: WindowManager,
    ): Rect =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Rect(wm.currentWindowMetrics.bounds) }.getOrElse {
                val dm = service.resources.displayMetrics
                Rect(0, 0, dm.widthPixels, dm.heightPixels)
            }
        } else {
            val dm = service.resources.displayMetrics
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }

    private fun systemBarVerticalInsets(
        service: PhoneControlService,
        wm: WindowManager,
    ): Pair<Int, Int> {
        val density = service.resources.displayMetrics.density
        val fallbackTop = (40f * density).toInt()
        val fallbackBottom = (24f * density).toInt()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return runCatching {
                val insets = wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
                maxOf(insets.top, fallbackTop) to maxOf(insets.bottom, fallbackBottom)
            }.getOrDefault(fallbackTop to fallbackBottom)
        }
        return fallbackTop to fallbackBottom
    }

    private fun verticalInsets(
        service: PhoneControlService,
        wm: WindowManager,
    ): Pair<Int, Int> {
        val (top, baseBottom) = systemBarVerticalInsets(service, wm)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val imeBottom =
                runCatching {
                    wm.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.ime()).bottom
                }.getOrDefault(0)
            return top to maxOf(baseBottom, imeBottom)
        }
        return top to baseBottom
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        fun defaultThemeAccentRgb(): FloatArray =
            runCatching {
                val c = Palette.accent
                floatArrayOf(c.red, c.green, c.blue)
            }.getOrElse {
                floatArrayOf(0.478f, 0.635f, 0.969f)
            }
    }
}
