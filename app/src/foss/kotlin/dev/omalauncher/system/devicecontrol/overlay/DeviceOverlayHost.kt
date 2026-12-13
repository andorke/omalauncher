package dev.omalauncher.system.devicecontrol.overlay

import android.annotation.SuppressLint
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import dev.omalauncher.system.PhoneControlService
import dev.omalauncher.system.devicecontrol.ApprovalOutcome
import dev.omalauncher.system.devicecontrol.DeviceControlUiState
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.OverlayPhase
import dev.omalauncher.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class DeviceOverlayCallbacks(
    val onStop: (String) -> Unit,
    val onApproval: (ApprovalOutcome, String) -> Unit,
    val onAnswer: (String?, String) -> Unit,
)

data class OverlayHostPlan(
    val mountMainEdge: Boolean,
    val fadeOutMainEdge: Boolean,
    val mountConfirm: Boolean,
    val confirmFocusable: Boolean,
)

class OverlayHostPlanner {
    private var active = false

    fun plan(ui: DeviceControlUiState, screenLocked: Boolean = false): OverlayHostPlan {
        val main = ui.mainSession.takeUnless { screenLocked }
        val fade = active && main == null && !screenLocked
        active = main != null
        return OverlayHostPlan(
            mountMainEdge = active,
            fadeOutMainEdge = fade,
            mountConfirm = main?.pendingQuestion != null || main?.pendingApproval != null,
            confirmFocusable = main?.pendingQuestion != null,
        )
    }
}

class DeviceOverlayHost(
    private val serviceProvider: () -> PhoneControlService?,
    private val callbacks: DeviceOverlayCallbacks,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val planner = OverlayHostPlanner()
    private var confirmId: String? = null
    private var bindJob: Job? = null

    private var edgeWm: WindowManager? = null
    private var edgeContainer: FrameLayout? = null
    private var edgeOverlayView: GeminiEdgeOverlayView? = null
    private var actionIndicatorView: ActionIndicatorView? = null

    private var confirmWm: WindowManager? = null
    private var confirmView: ConfirmCardView? = null
    private var confirmParams: WindowManager.LayoutParams? = null
    private var confirmCurrentlyFocusable = false

    private var lastTapSeq = -1
    private var lastSwipeSeq = -1
    private var imeShownForQuestion = false

    fun bindSessions(
        scope: CoroutineScope,
        sessions: StateFlow<DeviceControlUiState>,
        locked: StateFlow<Boolean>,
    ) {
        bindJob?.cancel()
        bindJob = scope.launch(Dispatchers.Main.immediate) {
            combine(sessions, locked) { ui, isLocked -> ui to isLocked }
                .collect { (ui, isLocked) -> render(ui, isLocked) }
        }
    }

    fun destroy() {
        bindJob?.cancel()
        runOnMain {
            removeConfirmWindow()
            removeMainEdgeWindow()
        }
    }

    private fun render(ui: DeviceControlUiState, locked: Boolean) {
        val plan = planner.plan(ui, locked)
        val service = serviceProvider()
        if (locked || service == null) {
            imeShownForQuestion = false
            removeConfirmWindow()
            removeMainEdgeWindow()
            return
        }
        val accentRgb = defaultThemeAccentRgb()
        val main = ui.mainSession
        if (plan.mountMainEdge && main != null) {
            ensureMainEdgeWindow(service)
            edgeOverlayView?.setOnExitFinishedListener(null)
            edgeOverlayView?.setPalette(main.palette, accentRgb)
            edgeOverlayView?.setPhase(main.phase)
            dispatchIndicators(main)

            if (plan.mountConfirm) {
                if (confirmId != main.sessionId) removeConfirmWindow()
                confirmId = main.sessionId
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
                ensureConfirmWindow(service, plan.confirmFocusable, main.sessionId)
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

    private fun ensureConfirmWindow(
        service: PhoneControlService,
        focusable: Boolean,
        sessionId: String,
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
                onApproval = { outcome -> callbacks.onApproval(outcome, sessionId) },
                onAnswer = { answer -> callbacks.onAnswer(answer, sessionId) },
                onStop = { callbacks.onStop(sessionId) },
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
        confirmId = null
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
