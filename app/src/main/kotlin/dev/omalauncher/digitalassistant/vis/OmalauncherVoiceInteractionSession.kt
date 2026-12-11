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
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.voice.VoiceInteractionSession
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.omalauncher.App
import dev.omalauncher.digitalassistant.bridge.AssistantAgentBridge
import dev.omalauncher.digitalassistant.state.ActivationTrigger
import dev.omalauncher.digitalassistant.ui.GooseAssistantStage
import dev.omalauncher.system.hasPermission
import dev.omalauncher.voice.Speech

internal class OmalauncherVoiceInteractionSession(
    context: Context,
) : VoiceInteractionSession(context) {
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
            context = context,
            runtime = runtime,
            controller = controller,
            screenContext = screenContext,
            onRequestRecapture = { OmalauncherVoiceInteractionService.current()?.requestRecaptureScreenContext() == true },
        )
    }

    override fun onCreateContentView(): View {
        val host = composeHost ?: VisComposeHost(context).also { composeHost = it }
        val activeBridge = bridge ?: AssistantAgentBridge(
            context = context,
            runtime = runtime,
            controller = controller,
            screenContext = screenContext,
            onRequestRecapture = { OmalauncherVoiceInteractionService.current()?.requestRecaptureScreenContext() == true },
        ).also { bridge = it }

        return host.createView {
            GooseAssistantStage(
                controller = controller,
                runtime = runtime,
                touchRegion = touchRegion,
                onConnectKeyboard = ::setKeyboardFocus,
                onHideKeyboard = ::hideKeyboard,
                onUpdateSideExclusion = ::updateSideGestureExclusion,
                onAskPrompt = activeBridge::submitPrompt,
                onStartListening = activeBridge::startVoiceCapture,
                onStopAction = activeBridge::stopActiveTurn,
                onApprove = activeBridge::answerApproval,
                onChoiceSelected = activeBridge::selectChoice,
                onOpenSettings = activeBridge::openAssistantOrAgentSettings,
                onDismissOverlay = { hide() },
            )
        }
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        val isRecapture = args?.getBoolean(VisSessionLifecyclePolicy.EXTRA_RECAPTURE_CONTEXT, false) == true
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
        configureHostWindow()
        val isRecapture = args?.getBoolean(VisSessionLifecyclePolicy.EXTRA_RECAPTURE_CONTEXT, false) == true
        windowShown = true
        closing = false
        shownAtUptimeMs = SystemClock.uptimeMillis()
        screenContext.onSurfaceShown(launchSeq)
        composeHost?.onShow()
        bridge?.attach()

        if (!isRecapture) {
            val micGranted = context.hasPermission(Manifest.permission.RECORD_AUDIO)
            controller.onSystemActivate(
                trigger = ActivationTrigger.SystemAssist,
                micAvailable = micGranted,
            )
            if (micGranted) {
                bridge?.startVoiceCapture()
            }
        }
        composeHost?.requestLayout()
    }

    override fun onHandleAssist(state: AssistState) {
        super.onHandleAssist(state)
        if (!controller.state.value.prefs.attachScreenContext) return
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
        if (!controller.state.value.prefs.attachScreenContext) return
        screenContext.onScreenshot(screenshot)
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        touchRegion.applyTo(outInsets, currentBackEdges())
    }

    override fun onCloseSystemDialogs() {
        val action = VisSessionLifecyclePolicy.decideCloseDialogs(
            windowShown = windowShown,
            closing = closing,
            nowUptimeMs = SystemClock.uptimeMillis(),
            shownAtUptimeMs = shownAtUptimeMs,
            alwaysOn = controller.state.value.prefs.alwaysOn,
        )
        when (action) {
            CloseDialogsAction.Ignore -> Unit
            CloseDialogsAction.CollapseInputOnly -> {
                val hadInput = controller.state.value.inputRequested
                val handled = controller.onSystemNavigation()
                if (hadInput) hideKeyboard()
                if (!handled) super.onCloseSystemDialogs()
            }
            CloseDialogsAction.HideSession -> super.onCloseSystemDialogs()
        }
    }

    override fun onBackPressed() {
        val dispatcher = composeHost?.onBackPressedDispatcher
        if (dispatcher != null && dispatcher.hasEnabledCallbacks()) {
            dispatcher.onBackPressed()
        } else {
            super.onBackPressed()
        }
    }

    override fun onHide() {
        cleanupActiveResources()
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

    private fun configureHostWindow() {
        val hostWindow = window?.window ?: return
        hostWindow.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        hostWindow.setWindowAnimations(0)
        WindowCompat.setDecorFitsSystemWindows(hostWindow, false)
        hostWindow.decorView.setOnTouchListener(
            outsideTouchListener {
                if (controller.state.value.inputRequested) {
                    controller.requestTextInput(false)
                    hideKeyboard()
                }
            },
        )
    }

    private fun onTouchRegionChanged(hasRegion: Boolean, focusable: Boolean) {
        if (!windowShown) return
        val hostWindow = window?.window ?: return
        hostWindow.setFlags(
            VisTouchPolicy.sessionWindowFlags(hasRegion, focusable),
            VisTouchPolicy.SESSION_WINDOW_FLAGS,
        )
        composeHost?.requestLayout()
    }

    private fun setKeyboardFocus(focusable: Boolean) {
        if (!windowShown) return
        val hostWindow = window?.window ?: return
        hostWindow.setFlags(
            VisTouchPolicy.sessionWindowFlags(hasRegion = true, focusable = focusable),
            VisTouchPolicy.SESSION_WINDOW_FLAGS,
        )
        composeHost?.requestLayout()
    }

    private fun hideKeyboard() {
        val hostWindow = window?.window ?: return
        WindowInsetsControllerCompat(hostWindow, hostWindow.decorView)
            .hide(WindowInsetsCompat.Type.ime())
    }

    private fun currentBackEdges(): List<Rect> {
        val decor = window?.window?.decorView ?: return emptyList()
        val rootInsets = decor.rootWindowInsets ?: return emptyList()
        return backGestureEdges(
            insets = WindowInsetsCompat.toWindowInsetsCompat(rootInsets, decor),
            width = decor.width,
            height = decor.height,
            focused = decor.hasWindowFocus(),
        )
    }

    private fun updateSideGestureExclusion(rect: IntRectBounds?) {
        val decor = window?.window?.decorView ?: return
        decor.systemGestureExclusionRects = rect?.let { listOf(it.toAndroidRect()) } ?: emptyList()
    }

    private fun cleanupActiveResources() {
        closing = true
        windowShown = false
        mainHandler.removeCallbacksAndMessages(null)
        hideKeyboard()
        Speech.cancelActive()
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
