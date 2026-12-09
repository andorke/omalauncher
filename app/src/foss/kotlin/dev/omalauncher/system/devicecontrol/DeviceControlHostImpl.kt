package dev.omalauncher.system.devicecontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.omalauncher.MainActivity
import dev.omalauncher.apps.AndroidAppCatalog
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
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFramePump
import dev.omalauncher.theme.ThemeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
) : DeviceControlHost {
    private val appContext = context.applicationContext ?: context
    private val settings = DeviceControlSettings(appContext)
    private val shotsDir = File(proot.runtimeDir, "phone/shots")
    private val virtualDisplayController = VirtualDisplayController(appContext, shizuku)
    private val virtualDisplayLauncher = VirtualDisplayLauncher(appContext, shizuku)
    private val framePump = VirtualScreenFramePump(virtualDisplayController, scope)
    private val manualInputMutex = Mutex()
    private val diagSeq = AtomicLong(0L)
    private val perception =
        ScreenPerception(
            serviceProvider = { PhoneControlService.current.get() },
            controllerProvider = { virtualDisplayController },
            framePumpProvider = { framePump },
        )
    private val actuator =
        DeviceActuator(
            context = appContext,
            serviceProvider = { PhoneControlService.current.get() },
            controllerProvider = { virtualDisplayController },
            launcherProvider = { virtualDisplayLauncher },
            framePumpProvider = { framePump },
            resolveAppPackage = ::resolveAppPackage,
        )

    private var overlayHostRef: DeviceOverlayHost? = null

    private val backend =
        AndroidSessionBackend(
            context = appContext,
            shotsDir = shotsDir,
            shizuku = shizuku,
            androidApps = androidApps,
            serviceProvider = { PhoneControlService.current.get() },
            virtualDisplayController = virtualDisplayController,
            framePump = framePump,
            perception = perception,
            actuator = actuator,
            maskRectProvider = { overlayHostRef?.maskRect },
        )

    private val session =
        DeviceControlSession(
            backend = backend,
            settings = settings,
            scope = scope,
            onMainSessionStart = onMainSessionStart,
            onMainSessionEnd = onMainSessionEnd,
        )

    private val mcpHandler = DeviceMcpHandler(session)

    private val overlayHost =
        DeviceOverlayHost(
            serviceProvider = { PhoneControlService.current.get() },
            settings = settings,
            callbacks =
                DeviceOverlayCallbacks(
                    onPause = session::onUserPause,
                    onResume = session::onUserResume,
                    onStop = session::onUserStop,
                    onApproval = session::onUserApproval,
                    onAnswer = session::onUserAnswer,
                    onOpenViewer = ::openViewer,
                    onHandOff = { scope.launch { session.handOffToMainAndAwait() } },
                    onOpenChat = ::openMainChat,
                ),
            framesFlow = framePump.frames,
            displaySpecProvider = { virtualDisplayController.displaySpec },
            scope = scope,
        )

    private val bridge =
        object : VdSessionBridge {
            override val state: StateFlow<DeviceSessionUiState>
                get() = session.uiState

            override val frames: StateFlow<Bitmap?>
                get() = framePump.frames

            override fun displaySpec(): DisplaySpec? = virtualDisplayController.displaySpec

            override fun onPause() = session.onUserPause()

            override fun onResume() = session.onUserResume()

            override fun onStop() = session.onUserStop()

            override suspend fun handOffToMainAndAwait() = session.handOffToMainAndAwait()

            override fun onApproval(outcome: ApprovalOutcome) = session.onUserApproval(outcome)

            override fun onAnswer(answer: String?) = session.onUserAnswer(answer)

            override suspend fun manualTap(
                x: Int,
                y: Int,
            ): Boolean =
                withContext(Dispatchers.IO) {
                    manualInputMutex.withLock {
                        virtualDisplayController.tap(x, y)
                    }
                }

            override suspend fun manualSwipe(
                x1: Int,
                y1: Int,
                x2: Int,
                y2: Int,
                durationMs: Long,
            ): Boolean =
                withContext(Dispatchers.IO) {
                    manualInputMutex.withLock {
                        virtualDisplayController.swipe(x1, y1, x2, y2, durationMs)
                    }
                }

            override suspend fun manualPasteText(text: String): Boolean =
                withContext(Dispatchers.IO) {
                    manualInputMutex.withLock {
                        virtualDisplayController.pasteText(text)
                    }
                }

            override suspend fun manualKey(keyCode: Int): Boolean =
                withContext(Dispatchers.IO) {
                    manualInputMutex.withLock {
                        virtualDisplayController.key(keyCode)
                    }
                }

            override fun setViewerVisible(visible: Boolean) = overlayHost.setViewerVisible(visible)

            override fun openChat() = openMainChat()

            override fun themeAccentRgb(): FloatArray = DeviceOverlayHost.defaultThemeAccentRgb()
        }

    private val screenOffReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    session.onScreenOff()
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
    private val serviceObserverJob: Job

    init {
        overlayHostRef = overlayHost
        overlayHost.bind(scope, session.uiState)
        VdSessionBridgeHolder.set(bridge)
        settings.registerOnChangeListener(palettePrefListener)
        ThemeStore.changeListeners.add(themeChangeListener)
        receiverRegistered =
            runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    screenOffReceiver,
                    IntentFilter(Intent.ACTION_SCREEN_OFF),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                true
            }.getOrDefault(false)
        serviceObserverJob =
            scope.launch(Dispatchers.Main.immediate) {
                session.uiState
                    .map { VdNotificationPlanner.plan(it).active }
                    .distinctUntilChanged()
                    .collect { active ->
                        VdSessionService.set(appContext, active)
                    }
            }
    }

    override val available: Boolean = true

    override val state: StateFlow<DeviceSessionUiState>
        get() = session.uiState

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

    override fun openViewer() {
        VdViewerActivity.open(appContext)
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
        var ownedDisplay = false
        try {
            if (session.hasActiveSession()) {
                return DiagnosticResult(
                    ok = false,
                    status = "busy",
                    detail = "device control session is active",
                )
            }
            ownedDisplay = true
            val createResult = virtualDisplayController.create()
            if (createResult.isFailure) {
                return DiagnosticResult(
                    ok = false,
                    status = "create_failed",
                    detail = createResult.exceptionOrNull()?.message ?: "failed to create virtual display",
                )
            }
            val displayId = createResult.getOrThrow()
            val spec = virtualDisplayController.displaySpec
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
                        val bmp = virtualDisplayController.imageReader?.let(VirtualDisplayCapture::capture) ?: return@withContext null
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
            return DiagnosticResult(
                ok = true,
                status = "ok",
                detail = "display #$displayId · $dims",
            )
        } finally {
            withContext(NonCancellable) {
                if (ownedDisplay) {
                    runCatching { virtualDisplayController.teardown(evacuate = false) }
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
        if (receiverRegistered) {
            receiverRegistered = false
            runCatching { appContext.unregisterReceiver(screenOffReceiver) }
        }
        VdSessionBridgeHolder.clear(bridge)
        VdSessionService.set(appContext, false)
        session.cancelActiveSession()
        overlayHost.destroy()
        runCatching { framePump.stop() }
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
