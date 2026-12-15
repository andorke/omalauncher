package dev.omalauncher.system.devicecontrol

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.os.UserManager
import android.view.Display
import androidx.core.content.ContextCompat
import dev.omalauncher.App
import dev.omalauncher.MainActivity
import dev.omalauncher.apps.AndroidAppCatalog
import dev.omalauncher.digitalassistant.vis.OmalauncherVoiceInteractionService
import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.linux.Proot
import dev.omalauncher.system.PhoneControlService
import dev.omalauncher.system.ShizukuContract
import dev.omalauncher.system.ShizukuHost
import dev.omalauncher.system.ShizukuState
import dev.omalauncher.system.devicecontrol.overlay.DeviceOverlayCallbacks
import dev.omalauncher.system.devicecontrol.overlay.DeviceOverlayHost
import dev.omalauncher.system.devicecontrol.virtualscreen.DisplaySpec
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayCapture
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayController
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayLauncher
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFramePumpPool
import dev.omalauncher.theme.ThemeStore
import dev.omalauncher.voice.voiceUnlocked
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class DeviceControlHostImpl(
    private val context: Context,
    private val proot: Proot,
    private val shizuku: ShizukuHost,
    private val androidApps: AndroidAppCatalog,
    private val scope: CoroutineScope,
    private val onMainSessionStart: () -> Unit = {},
    private val onMainSessionEnd: () -> Unit = {},
    private val onAllVirtualSessionsStoppedByUser: () -> Unit = {},
) : DeviceControlHost {
    private val appContext = context.applicationContext ?: context
    private val settings = DeviceControlSettings(appContext)
    private val shotsDir = File(proot.runtimeDir, "phone/shots")
    private val virtualDisplayController = VirtualDisplayController(appContext, shizuku)
    private val virtualDisplayLauncher = VirtualDisplayLauncher(appContext, shizuku)
    private val framePumpPool = VirtualScreenFramePumpPool(virtualDisplayController, scope)
    private val emptyFramesFlow = MutableStateFlow<Bitmap?>(null).asStateFlow()
    private val screenLockedFlow = MutableStateFlow(isDeviceLocked())
    private val manualInputMutex = Mutex()
    private val diagSeq = AtomicLong(0L)
    private val perception =
        ScreenPerception(
            serviceProvider = { PhoneControlService.current.get() },
            controllerProvider = { virtualDisplayController },
            framePumpPoolProvider = { framePumpPool },
        )
    private val actuator =
        DeviceActuator(
            context = appContext,
            serviceProvider = { PhoneControlService.current.get() },
            controllerProvider = { virtualDisplayController },
            launcherProvider = { virtualDisplayLauncher },
            framePumpPoolProvider = { framePumpPool },
            resolveAppPackage = ::resolveAppPackage,
        )


    private val backend =
        AndroidSessionBackend(
            context = appContext,
            shotsDir = shotsDir,
            shizuku = shizuku,
            androidApps = androidApps,
            serviceProvider = { PhoneControlService.current.get() },
            virtualDisplayController = virtualDisplayController,
            framePumpPool = framePumpPool,
            perception = perception,
            actuator = actuator,
            screenLockedProvider = ::isScreenLockedNow,
        )

    private val session =
        DeviceControlSession(
            backend = backend,
            settings = settings,
            scope = scope,
            onMainSessionStart = onMainSessionStart,
            onMainSessionEnd = onMainSessionEnd,
            onAllVirtualSessionsStoppedByUser = onAllVirtualSessionsStoppedByUser,
        )

    private val mcpHandler = DeviceMcpHandler(session)

    private val overlayHost =
        DeviceOverlayHost(
            serviceProvider = { PhoneControlService.current.get() },
            callbacks = DeviceOverlayCallbacks(
                onStop = { sid -> session.onUserStop(sid) },
                onApproval = { outcome, sid -> session.onUserApproval(outcome, sid) },
                onAnswer = { answer, sid -> session.onUserAnswer(answer, sid) },
            ),
        )

    private val mainNotification = MainSessionNotification(appContext)
    private val viewer = MutableStateFlow(false)
    override val automaticStepLabels: Boolean get() = settings.bubbleSubtitlesEnabled
    override val viewerVisible = viewer.asStateFlow()
    override val screenResults = session.screenResults

    private val bridge =
        object : VdSessionBridge {
            override val notifications = VdSessionNotifications(appContext)

            override val state: StateFlow<DeviceSessionUiState>
                get() = session.uiState

            override val sessionsState: StateFlow<DeviceControlUiState>
                get() = session.sessionsState

            override val screenLocked: StateFlow<Boolean>
                get() = screenLockedFlow.asStateFlow()

            override val frames: StateFlow<Bitmap?>
                get() = framesFlow(session.uiState.value.sessionId)

            override fun framesFlow(sessionId: String?): StateFlow<Bitmap?> =
                this@DeviceControlHostImpl.framesFlow(sessionId ?: session.uiState.value.sessionId)

            override fun displaySpec(): DisplaySpec? = displaySpecForSession(session.uiState.value.sessionId)

            override fun displaySpec(sessionId: String?): DisplaySpec? =
                displaySpecForSession(sessionId ?: session.uiState.value.sessionId)

            override fun onPause() = session.onUserPause()

            override fun onPause(sessionId: String?) = session.onUserPause(sessionId)

            override fun onResume() = session.onUserResume()

            override fun onResume(sessionId: String?) = session.onUserResume(sessionId)

            override fun onStop() = session.onUserStop()

            override fun onStop(sessionId: String?) = session.onUserStop(sessionId)


            override suspend fun handOffToMainAndAwait() = session.handOffToMainAndAwait()

            override suspend fun handOffToMainAndAwait(sessionId: String?) = session.handOffToMainAndAwait(sessionId)

            override fun onApproval(outcome: ApprovalOutcome) = session.onUserApproval(outcome)

            override fun onApproval(
                outcome: ApprovalOutcome,
                sessionId: String?,
            ) = session.onUserApproval(outcome, sessionId)

            override fun onAnswer(answer: String?) = session.onUserAnswer(answer)

            override fun onAnswer(
                answer: String?,
                sessionId: String?,
            ) = session.onUserAnswer(answer, sessionId)

            override fun focusSession(sessionId: String) = session.focusSession(sessionId)


            override suspend fun manualTap(
                x: Int,
                y: Int,
            ): Boolean = manualTap(null, x, y)

            override suspend fun manualTap(
                sessionId: String?,
                x: Int,
                y: Int,
            ): Boolean =
                withContext(Dispatchers.IO) {
                    val displayId = session.activeDisplayId(sessionId) ?: return@withContext false
                    manualInputMutex.withLock {
                        virtualDisplayController.tap(displayId, x, y)
                    }
                }

            override suspend fun manualSwipe(
                x1: Int,
                y1: Int,
                x2: Int,
                y2: Int,
                durationMs: Long,
            ): Boolean = manualSwipe(null, x1, y1, x2, y2, durationMs)

            override suspend fun manualSwipe(
                sessionId: String?,
                x1: Int,
                y1: Int,
                x2: Int,
                y2: Int,
                durationMs: Long,
            ): Boolean =
                withContext(Dispatchers.IO) {
                    val displayId = session.activeDisplayId(sessionId) ?: return@withContext false
                    manualInputMutex.withLock {
                        virtualDisplayController.swipe(displayId, x1, y1, x2, y2, durationMs)
                    }
                }

            override suspend fun manualPasteText(text: String): Boolean = manualPasteText(null, text)

            override suspend fun manualPasteText(
                sessionId: String?,
                text: String,
            ): Boolean =
                withContext(Dispatchers.IO) {
                    val displayId = session.activeDisplayId(sessionId) ?: return@withContext false
                    manualInputMutex.withLock {
                        virtualDisplayController.pasteText(displayId, text)
                    }
                }

            override suspend fun manualKey(keyCode: Int): Boolean = manualKey(null, keyCode)

            override suspend fun manualKey(
                sessionId: String?,
                keyCode: Int,
            ): Boolean =
                withContext(Dispatchers.IO) {
                    val displayId = session.activeDisplayId(sessionId) ?: return@withContext false
                    manualInputMutex.withLock {
                        virtualDisplayController.key(displayId, keyCode)
                    }
                }

            override fun setViewerVisible(visible: Boolean) {
                viewer.value = visible
            }

            override fun openChat() = openMainChat()

            override fun themeAccentRgb(): FloatArray = DeviceOverlayHost.defaultThemeAccentRgb()

            override fun onLockedSafetyPause(reason: String) {
                session.onLockedSafetyPause(reason)
            }

            override fun refreshLockedBackgroundPower(activePackages: List<String>) {
                scope.launch(Dispatchers.IO) {
                    virtualDisplayController.grantTempDozeWhitelist(appContext.packageName)
                    for (pkg in activePackages) {
                        virtualDisplayController.grantTempDozeWhitelist(pkg)
                    }
                }
            }

            override fun requestHandoffAfterUnlock(sessionId: String?) {
                if (!sessionId.isNullOrBlank()) {
                    session.focusSession(sessionId)
                }
                VdViewerActivity.open(appContext, sessionId = sessionId, handoffAfterUnlock = true)
            }
        }

    private val screenReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        screenLockedFlow.value = true
                        val allowLocked = settings.allowLockedVirtualScreen
                        session.onScreenOff(stopVirtual = !allowLocked)
                        if (allowLocked && session.sessionsState.value.virtualSessions.isNotEmpty()) {
                            scope.launch(Dispatchers.IO) {
                                virtualDisplayController.ensureAllDisplaysAwake()
                                virtualDisplayController.grantTempDozeWhitelist(appContext.packageName)
                            }
                        }
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        val locked = isDeviceLocked()
                        screenLockedFlow.value = locked
                        if (!locked) {
                            session.onUserUnlocked()
                        }
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        screenLockedFlow.value = false
                        session.onUserUnlocked()
                    }
                }
            }
        }

    private val palettePrefListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == DeviceControlSettings.KEY_OVERLAY_PALETTE) {
                session.refreshPalette()
            }
        }

    private val themeChangeListener: () -> Unit = {
        if (settings.overlayPalette == OverlayPalette.Theme) {
            session.refreshPalette()
        }
    }

    private val destroyed = AtomicBoolean(false)
    private var receiverRegistered = false
    private val sideGooseVisible = MutableStateFlow(false)

    private suspend fun watchScreenAssistant() {
        val app = appContext as? App ?: return
        val active = session.sessionsState.map { it.hasActiveSession }.distinctUntilChanged()
        active.collectLatest { running ->
            if (!running) return@collectLatest
            val controller = app.runtime.digitalAssistant
            if (app.voiceUnlocked()) screenLockedFlow.value = false
            try {
                coroutineScope {
                    launch {
                        val side = controller.state.map { it.visible && it.isSideDocked }.distinctUntilChanged()
                        combine(side, controller.windowDrawn, viewerVisible) { docked, drawn, viewer ->
                            !viewer && drawn && docked
                        }.collect { sideGooseVisible.value = it }
                    }
                    var presented = false
                    combine(screenLockedFlow, viewerVisible, OmalauncherVoiceInteractionService.ready, controller.screenGooseDismissed) {
                        locked, viewing, service, dismissed ->
                        if (viewing || locked || dismissed) null else service
                    }.distinctUntilChanged().collectLatest observe@{ service ->
                        bridge.notifications.checkProgress()
                        if (service == null) return@observe
                        val state = controller.state.first { !it.visible || it.canMoveForScreens }
                        if (!presented && state.visible) controller.onScreensStarted()
                        presented = true
                        controller.maintainScreenWindow {
                            if (viewer.value || !session.sessionsState.value.hasActiveSession ||
                                service !== OmalauncherVoiceInteractionService.current()
                            ) return@maintainScreenWindow false
                            if (app.voiceUnlocked()) {
                                android.util.Log.i("ScreenGoose", "Requesting session for active screens")
                                service.requestLauncherScreens()
                            }
                            true
                        }
                    }
                }
            } finally {
                sideGooseVisible.value = false
                controller.screenGooseDismissed.value = false
            }
        }
    }

    private val serviceObserverJob: Job

    init {
        overlayHost.bindSessions(scope, session.sessionsState, screenLockedFlow.asStateFlow())
        VdSessionBridgeHolder.set(bridge)
        settings.registerOnChangeListener(palettePrefListener)
        ThemeStore.changeListeners.add(themeChangeListener)
        receiverRegistered =
            runCatching {
                val filter =
                    IntentFilter().apply {
                        addAction(Intent.ACTION_SCREEN_OFF)
                        addAction(Intent.ACTION_SCREEN_ON)
                        addAction(Intent.ACTION_USER_PRESENT)
                    }
                ContextCompat.registerReceiver(
                    appContext,
                    screenReceiver,
                    filter,
                    ContextCompat.RECEIVER_EXPORTED,
                )
                true
            }.getOrDefault(false)
        serviceObserverJob =
            scope.launch(Dispatchers.Main.immediate) {
                launch { watchScreenAssistant() }
                mainNotification.clear()
                var running = false
                combine(session.sessionsState, screenLockedFlow, sideGooseVisible) { ui, locked, sideVisible ->
                    mainNotification.update(ui.mainSession)
                    VdNotificationPlanner.plan(ui, screenLocked = locked, sideGooseVisible = sideVisible)
                }.distinctUntilChanged().collect { plan ->
                    bridge.notifications.update(plan)
                    if (running != plan.active) {
                        running = plan.active
                        VdSessionService.set(appContext, running)
                    }
                }
            }
    }

    override val available: Boolean = true

    override val state: StateFlow<DeviceSessionUiState>
        get() = session.uiState

    override val sessionsState: StateFlow<DeviceControlUiState>
        get() = session.sessionsState

    override suspend fun handleMcp(
        clientPid: String,
        rawJson: String,
        readOnly: Boolean,
    ): String? = mcpHandler.handleLine(clientPid, rawJson, readOnly)

    override suspend fun handleMcpClose(clientPid: String) {
        mcpHandler.handleClose(clientPid)
    }

    override fun cancelActiveSession() {
        session.cancelActiveSession()
    }

    override fun stopAllSessions(expectedIds: Set<String>) {
        session.stopAllByUser(expectedIds)
    }

    override fun clearUserStopGuard() {
        session.clearUserStopGuard()
    }

    override fun openViewer() {
        openViewer(null)
    }

    override fun openViewer(sessionId: String?) {
        if (!sessionId.isNullOrBlank()) {
            session.focusSession(sessionId)
        }
        if (sessionId != null && sessionsState.value.actionTarget(sessionId) == null) return
        viewer.value = true
        if (!VdViewerActivity.open(appContext, sessionId)) viewer.value = false
    }

    override fun pauseSession(sessionId: String?) {
        session.onUserPause(sessionId)
    }

    override fun resumeSession(sessionId: String?) {
        session.onUserResume(sessionId)
    }

    override fun stopSession(sessionId: String?) {
        session.onUserStop(sessionId)
    }

    override fun focusSession(sessionId: String) {
        session.focusSession(sessionId)
    }

    override fun framesFlow(sessionId: String): StateFlow<Bitmap?> {
        val displayId = session.displayIdForSession(sessionId) ?: return emptyFramesFlow
        return framePumpPool.framesFlow(displayId)
    }

    override suspend fun canRunLockedVirtualScreen(): Boolean =
        checkLockedVirtualScreenReadiness(
            allowLocked = settings.allowLockedVirtualScreen,
            sdkInt = Build.VERSION.SDK_INT,
            displayMode = settings.displayMode,
            userUnlocked = isUserUnlocked(),
            awaitShizukuReady = { shizuku.awaitState() == ShizukuState.READY },
            isAccessibilityReady = { PhoneControlService.current.get() != null },
            enableAccessibilityViaShizuku = ::enableAccessibilityViaShizuku,
        )

    private suspend fun enableAccessibilityViaShizuku(): Boolean {
        val svcShort = "${appContext.packageName}/.system.PhoneControlService"
        val svcFull = "${appContext.packageName}/${PhoneControlService::class.java.name}"
        val cmd =
            "SVC='$svcShort'; FULL='$svcFull'; " +
                "CUR=\$(settings get secure enabled_accessibility_services | tr -d '\\r\\n'); " +
                "case \":\$CUR:\" in " +
                "*\":\$SVC:\"*|*\":\$FULL:\"*) ;; " +
                "\"::\"|\":null:\") settings put secure enabled_accessibility_services \"\$SVC\" ;; " +
                "*) settings put secure enabled_accessibility_services \"\$CUR:\$SVC\" ;; " +
                "esac; settings put secure accessibility_enabled 1"
        val answer = runCatching { shizuku.exec(cmd, timeoutMs = 5_000L) }.getOrNull() ?: return false
        val ok = answer as? PhoneBridge.Answer.Ok ?: return false
        val payload = ok.text.substringAfter('\n', "")
        return runCatching { JSONObject(payload).optInt("exitCode", -1) == 0 }.getOrDefault(false)
    }

    private fun isUserUnlocked(): Boolean =
        runCatching {
            val um = appContext.getSystemService(UserManager::class.java)
            um?.isUserUnlocked != false
        }.getOrDefault(true)

    private fun displaySpecForSession(sessionId: String): DisplaySpec? {
        val displayId = session.displayIdForSession(sessionId) ?: session.activeDisplayId()
        return displayId?.let { virtualDisplayController.displaySpec(it) } ?: virtualDisplayController.displaySpec
    }

    private fun isDeviceLocked(): Boolean =
        runCatching {
            val km = appContext.getSystemService(KeyguardManager::class.java)
            km?.isKeyguardLocked == true
        }.getOrDefault(false)

    private fun isDefaultDisplayOn(): Boolean =
        runCatching {
            val dm = appContext.getSystemService(DisplayManager::class.java)
            dm?.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_ON
        }.getOrDefault(false)

    private fun isScreenLockedNow(): Boolean {
        val keyguardLocked = isDeviceLocked()
        if (!keyguardLocked && isDefaultDisplayOn()) {
            if (screenLockedFlow.value) {
                screenLockedFlow.value = false
            }
            return false
        }
        return keyguardLocked || screenLockedFlow.value
    }

    private fun openMainChat() {
        val intent =
            Intent(appContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        runCatching { appContext.startActivity(intent) }
    }

    override suspend fun runDiagnostic(): DiagnosticResult {
        if (Build.VERSION.SDK_INT < DeviceControlSession.VIRTUAL_MIN_API_LEVEL) {
            return DiagnosticResult(
                ok = false,
                status = "unsupported_api",
                detail = "Android 13 (API 33) or higher is required",
            )
        }
        if (PhoneControlService.current.get() == null) {
            return DiagnosticResult(
                ok = false,
                status = "accessibility_disabled",
                detail = "accessibility service is not enabled",
            )
        }
        val shizukuState = shizuku.awaitState()
        if (shizukuState != ShizukuState.READY) {
            return DiagnosticResult(
                ok = false,
                status = "shizuku_unavailable",
                detail = ShizukuContract.denialMessage(shizukuState),
            )
        }
        val lockOwner = "$DIAGNOSTIC_LOCK_PREFIX-${diagSeq.incrementAndGet()}"
        if (!PhoneControlService.acquireSessionLock(lockOwner)) {
            return DiagnosticResult(
                ok = false,
                status = "busy",
                detail = "device control session is active",
            )
        }
        var createdDisplayId: Int? = null
        try {
            if (session.hasActiveSession()) {
                return DiagnosticResult(
                    ok = false,
                    status = "busy",
                    detail = "device control session is active",
                )
            }
            val createResult = virtualDisplayController.create()
            if (createResult.isFailure) {
                return DiagnosticResult(
                    ok = false,
                    status = "create_failed",
                    detail = createResult.exceptionOrNull()?.message ?: "failed to create virtual display",
                )
            }
            val displayId = createResult.getOrThrow()
            createdDisplayId = displayId
            val keepAwakeOk = virtualDisplayController.ensureDisplayAwake(displayId)
            val spec = virtualDisplayController.displaySpec(displayId)
            val launchResult = virtualDisplayLauncher.launchApp(DIAGNOSTIC_PACKAGE, displayId)
            if (launchResult.isFailure) {
                return DiagnosticResult(
                    ok = false,
                    status = "launch_failed",
                    detail = launchResult.exceptionOrNull()?.message ?: "failed to launch $DIAGNOSTIC_PACKAGE",
                )
            }
            val deadline = SystemClock.uptimeMillis() + DIAGNOSTIC_FRAME_TIMEOUT_MS
            var sawFrame = false
            var nonBlack = false
            var frameSize = ""
            while (SystemClock.uptimeMillis() < deadline) {
                val sample =
                    withContext(Dispatchers.IO) {
                        val bmp = virtualDisplayController.imageReader(displayId)?.let(VirtualDisplayCapture::capture) ?: return@withContext null
                        try {
                            DiagnosticFrameSample(
                                dims = "${bmp.width}x${bmp.height}",
                                isBlack = VirtualDisplayCapture.isBlack(bmp),
                            )
                        } finally {
                            bmp.recycle()
                        }
                    }
                if (sample != null) {
                    sawFrame = true
                    frameSize = sample.dims
                    if (!sample.isBlack) {
                        nonBlack = true
                        break
                    }
                }
                delay(DIAGNOSTIC_POLL_MS)
            }
            if (!nonBlack) {
                return DiagnosticResult(
                    ok = false,
                    status = if (sawFrame) "black_frame" else "no_frame",
                    detail =
                        if (sawFrame) {
                            "display #$displayId captured only black frames ($frameSize)"
                        } else {
                            "display #$displayId produced no frame within ${DIAGNOSTIC_FRAME_TIMEOUT_MS}ms"
                        },
                )
            }
            val dims = spec?.let { "${it.width}x${it.height}" } ?: frameSize
            val wakeSuffix = if (keepAwakeOk) " · keep-awake ok" else " · keep-awake fallback"
            return DiagnosticResult(
                ok = true,
                status = "ok",
                detail = "display #$displayId · $dims$wakeSuffix",
            )
        } finally {
            withContext(NonCancellable) {
                createdDisplayId?.let { id ->
                    runCatching { virtualDisplayController.teardown(id, evacuate = false) }
                }
                PhoneControlService.releaseSessionLock(lockOwner)
            }
        }
    }

    fun destroy() {
        if (!destroyed.compareAndSet(false, true)) return
        settings.unregisterOnChangeListener(palettePrefListener)
        ThemeStore.changeListeners.remove(themeChangeListener)
        serviceObserverJob.cancel()
        bridge.notifications.clear()
        mainNotification.clear()
        if (receiverRegistered) {
            receiverRegistered = false
            runCatching { appContext.unregisterReceiver(screenReceiver) }
        }
        VdSessionBridgeHolder.clear(bridge)
        VdSessionService.set(appContext, false)
        session.cancelActiveSession()
        overlayHost.destroy()
        runCatching { framePumpPool.stopAll() }
        virtualDisplayController.destroy()
    }

    private fun resolveAppPackage(query: String): String? {
        val needle = query.trim()
        if (needle.isEmpty()) return null
        val apps = runCatching { androidApps.apps.toList() }.getOrDefault(emptyList())
        apps.firstOrNull { it.component.packageName.equals(needle, ignoreCase = true) }?.let {
            return it.component.packageName
        }
        apps.firstOrNull { it.label.equals(needle, ignoreCase = true) }?.let {
            return it.component.packageName
        }
        apps.firstOrNull { it.label.contains(needle, ignoreCase = true) }?.let {
            return it.component.packageName
        }
        return null
    }

    private data class DiagnosticFrameSample(
        val dims: String,
        val isBlack: Boolean,
    )

    companion object {
        private const val DIAGNOSTIC_LOCK_PREFIX = "vd-diagnostic"
        private const val DIAGNOSTIC_PACKAGE = "com.android.settings"
        private const val DIAGNOSTIC_FRAME_TIMEOUT_MS = 3_000L
        private const val DIAGNOSTIC_POLL_MS = 150L
    }
}

internal suspend fun checkLockedVirtualScreenReadiness(
    allowLocked: Boolean,
    sdkInt: Int,
    displayMode: DisplayMode,
    userUnlocked: Boolean,
    awaitShizukuReady: suspend () -> Boolean,
    isAccessibilityReady: () -> Boolean,
    enableAccessibilityViaShizuku: suspend () -> Boolean,
    a11yPollAttempts: Int = 15,
    a11yPollDelayMs: Long = 100L,
    sleep: suspend (Long) -> Unit = { delay(it) },
): Boolean {
    if (!allowLocked) return false
    if (sdkInt < DeviceControlSession.VIRTUAL_MIN_API_LEVEL) return false
    if (displayMode == DisplayMode.Main) return false
    if (!userUnlocked) return false
    if (!awaitShizukuReady()) return false
    if (isAccessibilityReady()) return true
    if (!enableAccessibilityViaShizuku()) return false
    val attempts = a11yPollAttempts.coerceAtLeast(1)
    repeat(attempts) { attempt ->
        if (isAccessibilityReady()) return true
        if (attempt + 1 < attempts) {
            sleep(a11yPollDelayMs)
        }
    }
    return isAccessibilityReady()
}
