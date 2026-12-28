package dev.omalauncher.system.devicecontrol

import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import dev.omalauncher.apps.AndroidAppCatalog
import dev.omalauncher.linux.Proot
import dev.omalauncher.system.PhoneControlService
import dev.omalauncher.system.ShizukuHost
import dev.omalauncher.system.ShizukuState
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayController
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFramePump
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFramePumpPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.UUID

data class InstalledAppSummary(
    val label: String,
    val packageName: String,
)

data class SessionStartResult(
    val ok: Boolean,
    val displayId: Int? = null,
    val screenWidth: Int = DeviceControlSession.DEFAULT_SCREEN_WIDTH,
    val screenHeight: Int = DeviceControlSession.DEFAULT_SCREEN_HEIGHT,
    val error: String? = null,
)

internal data class SessionTimings(
    val longPollMs: Long = DeviceControlSession.LONG_POLL_MS,
    val approvalTimeoutMs: Long = DeviceControlSession.APPROVAL_TIMEOUT_MS,
    val lockedWaitTimeoutMs: Long = DeviceControlSession.LOCKED_WAIT_TIMEOUT_MS,
    val idleTimeoutMs: Long = DeviceControlSession.IDLE_TIMEOUT_MS,
    val heldIdleTimeoutMs: Long = DeviceControlSession.HELD_IDLE_TIMEOUT_MS,
    val staleReclaimMs: Long = DeviceControlSession.STALE_RECLAIM_MS,
    val userStopBlockMs: Long = DeviceControlSession.USER_STOP_BLOCK_MS,
    val stuckThreshold: Int = DeviceControlSession.STUCK_THRESHOLD,
    val lumaChangeThreshold: Int = DeviceControlSession.LUMA_CHANGE_THRESHOLD,
    val repeatSwipeGapMs: Long = DeviceControlSession.REPEAT_SWIPE_GAP_MS,
)

interface SessionBackend {
    val sdkInt: Int

    suspend fun isShizukuReady(): Boolean

    fun isAccessibilityReady(): Boolean

    fun listInstalledApps(limit: Int): List<InstalledAppSummary>

    fun resolveAppLabel(packageName: String): String? = null

    suspend fun startSession(
        sessionId: String,
        mode: DisplayMode,
    ): SessionStartResult

    suspend fun observe(
        mode: DisplayMode,
        forceGrid: Boolean,
        seq: Int,
    ): CapturedObservation

    suspend fun observe(
        mode: DisplayMode,
        forceGrid: Boolean,
        seq: Int,
        displayId: Int?,
    ): CapturedObservation = observe(mode, forceGrid, seq)

    fun guestScreenshotPath(shotFile: File?): String?

    suspend fun tap(
        mode: DisplayMode,
        index: Int?,
        text: String?,
        x: Int?,
        y: Int?,
        scale: Float,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
        confirmSensitive: Boolean = true,
    ): ActResult

    suspend fun tap(
        mode: DisplayMode,
        index: Int?,
        text: String?,
        x: Int?,
        y: Int?,
        scale: Float,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
        confirmSensitive: Boolean = true,
        displayId: Int?,
    ): ActResult = tap(mode, index, text, x, y, scale, cachedNodes, screenWidth, screenHeight, confirmSensitive)

    suspend fun type(
        mode: DisplayMode,
        text: String,
        index: Int?,
        submit: Boolean,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
    ): ActResult

    suspend fun type(
        mode: DisplayMode,
        text: String,
        index: Int?,
        submit: Boolean,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
        displayId: Int?,
    ): ActResult = type(mode, text, index, submit, cachedNodes, screenWidth, screenHeight)

    suspend fun swipe(
        mode: DisplayMode,
        direction: String?,
        strength: String?,
        coords: IntArray?,
        scale: Float,
        screenWidth: Int,
        screenHeight: Int,
        escalateScroll: Boolean,
    ): ActResult

    suspend fun swipe(
        mode: DisplayMode,
        direction: String?,
        strength: String?,
        coords: IntArray?,
        scale: Float,
        screenWidth: Int,
        screenHeight: Int,
        escalateScroll: Boolean,
        displayId: Int?,
    ): ActResult = swipe(mode, direction, strength, coords, scale, screenWidth, screenHeight, escalateScroll)

    suspend fun key(
        mode: DisplayMode,
        key: String,
    ): ActResult

    suspend fun key(
        mode: DisplayMode,
        key: String,
        displayId: Int?,
    ): ActResult = key(mode, key)

    suspend fun open(
        mode: DisplayMode,
        app: String?,
        url: String?,
    ): ActResult

    suspend fun open(
        mode: DisplayMode,
        app: String?,
        url: String?,
        displayId: Int?,
    ): ActResult = open(mode, app, url)

    fun onManualPauseChanged(
        mode: DisplayMode,
        paused: Boolean,
    )

    fun isScreenLocked(): Boolean = false

    suspend fun setDisplayKeepAwake(
        displayId: Int?,
        awake: Boolean,
    ) {}

    suspend fun ensureDisplayAwake(displayId: Int?) {}

    suspend fun grantTempDozeWhitelist(packageName: String) {}

    suspend fun grantSelfDozeWhitelist() {}

    fun resetBlackFrameCounter(displayId: Int?) {}

    suspend fun teardown(
        sessionId: String,
        mode: DisplayMode,
        evacuate: Boolean,
    )

    suspend fun teardown(
        sessionId: String,
        mode: DisplayMode,
        evacuate: Boolean,
        displayId: Int?,
    ) = teardown(sessionId, mode, evacuate)
}

class AndroidSessionBackend(
    private val context: Context,
    private val shotsDir: File,
    private val shizuku: ShizukuHost,
    private val androidApps: AndroidAppCatalog,
    private val serviceProvider: () -> PhoneControlService?,
    private val virtualDisplayController: VirtualDisplayController,
    private val framePumpPool: VirtualScreenFramePumpPool,
    private val perception: ScreenPerception,
    private val actuator: DeviceActuator,
    private val maskRectProvider: () -> Rect? = { null },
    private val screenLockedProvider: () -> Boolean = { false },
    private val guestShotsPrefix: String = "${Proot.GUEST_RUNTIME_DIR}/phone/shots",
) : SessionBackend {
    override val sdkInt: Int
        get() = Build.VERSION.SDK_INT

    override suspend fun isShizukuReady(): Boolean = shizuku.awaitState() == ShizukuState.READY

    override fun isAccessibilityReady(): Boolean = serviceProvider() != null

    override fun listInstalledApps(limit: Int): List<InstalledAppSummary> =
        runCatching { androidApps.apps.toList() }
            .getOrDefault(emptyList())
            .distinctBy { it.component.packageName }
            .take(limit.coerceAtLeast(0))
            .map { InstalledAppSummary(label = it.label, packageName = it.component.packageName) }

    override fun resolveAppLabel(packageName: String): String? {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return null
        runCatching { androidApps.apps.toList() }
            .getOrDefault(emptyList())
            .firstOrNull { it.component.packageName == pkg }
            ?.label
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        return runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString().trim().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    override suspend fun startSession(
        sessionId: String,
        mode: DisplayMode,
    ): SessionStartResult {
        val lockAcquired =
            if (mode == DisplayMode.Virtual) {
                PhoneControlService.acquireVirtualSessionLock(sessionId)
            } else {
                PhoneControlService.acquireSessionLock(sessionId)
            }
        if (!lockAcquired) {
            return SessionStartResult(ok = false, error = "session lock busy")
        }
        var createdDisplayId: Int? = null
        var framePumpStarted = false
        var mainKeyboardHidden = false
        try {
            if (mode == DisplayMode.Virtual) {
                val created = virtualDisplayController.create()
                if (created.isFailure) {
                    PhoneControlService.releaseVirtualSessionLock(sessionId)
                    return SessionStartResult(
                        ok = false,
                        error = created.exceptionOrNull()?.message ?: "failed to create virtual display",
                    )
                }
                val displayId = created.getOrThrow()
                createdDisplayId = displayId
                val spec = virtualDisplayController.displaySpec(displayId) ?: virtualDisplayController.displaySpec
                perception.resetBlackFrameCounter(displayId)
                framePumpPool.start(displayId)
                framePumpStarted = true
                return SessionStartResult(
                    ok = true,
                    displayId = displayId,
                    screenWidth = spec?.width ?: DeviceControlSession.DEFAULT_SCREEN_WIDTH,
                    screenHeight = spec?.height ?: DeviceControlSession.DEFAULT_SCREEN_HEIGHT,
                )
            }
            val service = serviceProvider()
            if (service == null) {
                PhoneControlService.releaseSessionLock(sessionId)
                return SessionStartResult(ok = false, error = "accessibility service unavailable")
            }
            service.setSoftKeyboardHidden(true)
            mainKeyboardHidden = true
            val (width, height) = resolveMainDisplaySize(service)
            return SessionStartResult(
                ok = true,
                displayId = null,
                screenWidth = width,
                screenHeight = height,
            )
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                val id = createdDisplayId
                if (framePumpStarted && id != null) {
                    withContext(Dispatchers.IO) {
                        runCatching { framePumpPool.stop(id) }
                    }
                }
                if (id != null) {
                    runCatching { virtualDisplayController.teardown(id, evacuate = false) }
                    runCatching { perception.resetBlackFrameCounter(id) }
                }
                if (mainKeyboardHidden) {
                    runCatching { serviceProvider()?.setSoftKeyboardHidden(false) }
                }
                if (mode == DisplayMode.Virtual) {
                    PhoneControlService.releaseVirtualSessionLock(sessionId)
                } else {
                    PhoneControlService.releaseSessionLock(sessionId)
                }
            }
            throw t
        }
    }

    private fun resolveMainDisplaySize(service: PhoneControlService): Pair<Int, Int> {
        val dm = context.getSystemService(DisplayManager::class.java)
        val defaultDisplay = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        val displayMode = defaultDisplay?.mode
        val metrics = service.resources.displayMetrics ?: context.resources.displayMetrics
        val width = displayMode?.physicalWidth?.takeIf { it > 0 } ?: metrics.widthPixels.coerceAtLeast(1)
        val height = displayMode?.physicalHeight?.takeIf { it > 0 } ?: metrics.heightPixels.coerceAtLeast(1)
        return width to height
    }

    override suspend fun observe(
        mode: DisplayMode,
        forceGrid: Boolean,
        seq: Int,
    ): CapturedObservation = observe(mode, forceGrid, seq, displayId = null)

    override suspend fun observe(
        mode: DisplayMode,
        forceGrid: Boolean,
        seq: Int,
        displayId: Int?,
    ): CapturedObservation {
        val tag = displayId?.let { "d$it" } ?: "main"
        val shotFile = File(shotsDir, "obs-$tag-$seq.jpg")
        return if (mode == DisplayMode.Virtual) {
            perception.captureVirtual(forceGrid, shotFile, displayId, screenLocked = screenLockedProvider())
        } else {
            perception.captureMain(maskRectProvider(), forceGrid, shotFile)
        }
    }

    override fun guestScreenshotPath(shotFile: File?): String? =
        shotFile?.let { "$guestShotsPrefix/${it.name}" }

    override suspend fun tap(
        mode: DisplayMode,
        index: Int?,
        text: String?,
        x: Int?,
        y: Int?,
        scale: Float,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
        confirmSensitive: Boolean,
    ): ActResult = tap(mode, index, text, x, y, scale, cachedNodes, screenWidth, screenHeight, confirmSensitive, displayId = null)

    override suspend fun tap(
        mode: DisplayMode,
        index: Int?,
        text: String?,
        x: Int?,
        y: Int?,
        scale: Float,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
        confirmSensitive: Boolean,
        displayId: Int?,
    ): ActResult =
        actuator.tap(
            mode = mode,
            index = index,
            text = text,
            x = x,
            y = y,
            scale = scale,
            cachedNodes = cachedNodes,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            confirmSensitive = confirmSensitive,
            displayId = displayId,
        )

    override suspend fun type(
        mode: DisplayMode,
        text: String,
        index: Int?,
        submit: Boolean,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
    ): ActResult = type(mode, text, index, submit, cachedNodes, screenWidth, screenHeight, displayId = null)

    override suspend fun type(
        mode: DisplayMode,
        text: String,
        index: Int?,
        submit: Boolean,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
        displayId: Int?,
    ): ActResult =
        actuator.type(
            mode = mode,
            text = text,
            index = index,
            submit = submit,
            cachedNodes = cachedNodes,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            displayId = displayId,
        )

    override suspend fun swipe(
        mode: DisplayMode,
        direction: String?,
        strength: String?,
        coords: IntArray?,
        scale: Float,
        screenWidth: Int,
        screenHeight: Int,
        escalateScroll: Boolean,
    ): ActResult = swipe(mode, direction, strength, coords, scale, screenWidth, screenHeight, escalateScroll, displayId = null)

    override suspend fun swipe(
        mode: DisplayMode,
        direction: String?,
        strength: String?,
        coords: IntArray?,
        scale: Float,
        screenWidth: Int,
        screenHeight: Int,
        escalateScroll: Boolean,
        displayId: Int?,
    ): ActResult =
        actuator.swipe(
            mode = mode,
            direction = direction,
            strength = strength,
            coords = coords,
            scale = scale,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            escalateScroll = escalateScroll,
            displayId = displayId,
        )

    override suspend fun key(
        mode: DisplayMode,
        key: String,
    ): ActResult = key(mode, key, displayId = null)

    override suspend fun key(
        mode: DisplayMode,
        key: String,
        displayId: Int?,
    ): ActResult = actuator.key(mode, key, displayId)

    override suspend fun open(
        mode: DisplayMode,
        app: String?,
        url: String?,
    ): ActResult = open(mode, app, url, displayId = null)

    override suspend fun open(
        mode: DisplayMode,
        app: String?,
        url: String?,
        displayId: Int?,
    ): ActResult = actuator.open(mode, app, url, displayId)

    override fun onManualPauseChanged(
        mode: DisplayMode,
        paused: Boolean,
    ) {
        if (mode == DisplayMode.Main) {
            serviceProvider()?.setSoftKeyboardHidden(!paused)
        }
    }

    override fun isScreenLocked(): Boolean = screenLockedProvider()

    override suspend fun setDisplayKeepAwake(
        displayId: Int?,
        awake: Boolean,
    ) {
        val targetId = displayId ?: return
        runCatching { virtualDisplayController.setDisplayKeepAwake(targetId, awake) }
    }

    override suspend fun ensureDisplayAwake(displayId: Int?) {
        val targetId = displayId ?: return
        runCatching { virtualDisplayController.ensureDisplayAwake(targetId) }
    }

    override suspend fun grantTempDozeWhitelist(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        runCatching { virtualDisplayController.grantTempDozeWhitelist(pkg) }
    }

    override suspend fun grantSelfDozeWhitelist() {
        runCatching { virtualDisplayController.grantTempDozeWhitelist(context.packageName) }
    }

    override fun resetBlackFrameCounter(displayId: Int?) {
        runCatching { perception.resetBlackFrameCounter(displayId) }
    }

    override suspend fun teardown(
        sessionId: String,
        mode: DisplayMode,
        evacuate: Boolean,
    ) = teardown(sessionId, mode, evacuate, displayId = null)

    override suspend fun teardown(
        sessionId: String,
        mode: DisplayMode,
        evacuate: Boolean,
        displayId: Int?,
    ) {
        withContext(NonCancellable) {
            try {
                if (mode == DisplayMode.Virtual) {
                    val targetId = displayId ?: virtualDisplayController.displayId
                    if (targetId != null) {
                        withContext(Dispatchers.IO) {
                            runCatching { framePumpPool.stop(targetId) }
                        }
                        runCatching { virtualDisplayController.teardown(targetId, evacuate) }
                        runCatching { perception.resetBlackFrameCounter(targetId) }
                    }
                } else {
                    runCatching { serviceProvider()?.setSoftKeyboardHidden(false) }
                }
            } finally {
                if (mode == DisplayMode.Virtual) {
                    PhoneControlService.releaseVirtualSessionLock(sessionId)
                } else {
                    PhoneControlService.releaseSessionLock(sessionId)
                }
                if (virtualDisplayController.activeCount() == 0 && !PhoneControlService.hasActiveSessionLock()) {
                    withContext(Dispatchers.IO) {
                        runCatching { ShotRetention.clearAll(shotsDir) }
                    }
                }
            }
        }
    }
}

class DeviceControlSession internal constructor(
    private val backend: SessionBackend,
    private val settings: DeviceControlSettings,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val timings: SessionTimings = SessionTimings(),
    private val onMainSessionStart: () -> Unit = {},
    private val onMainSessionEnd: () -> Unit = {},
    private val onVirtualSessionStart: () -> Unit = {},
    private val onSessionEnd: () -> Unit = {},
    private val onTaskStoppedByUser: (String) -> Unit = {},
    private val onAllVirtualSessionsStoppedByUser: () -> Unit = {},
) : DeviceMcpDispatcher {
    constructor(
        backend: SessionBackend,
        settings: DeviceControlSettings,
        scope: CoroutineScope,
        onMainSessionStart: () -> Unit = {},
        onMainSessionEnd: () -> Unit = {},
        onVirtualSessionStart: () -> Unit = {},
        onSessionEnd: () -> Unit = {},
        onTaskStoppedByUser: (String) -> Unit = {},
        onAllVirtualSessionsStoppedByUser: () -> Unit = {},
    ) : this(
        backend = backend,
        settings = settings,
        scope = scope,
        nowMs = System::currentTimeMillis,
        timings = SessionTimings(),
        onMainSessionStart = onMainSessionStart,
        onMainSessionEnd = onMainSessionEnd,
        onVirtualSessionStart = onVirtualSessionStart,
        onSessionEnd = onSessionEnd,
        onTaskStoppedByUser = onTaskStoppedByUser,
        onAllVirtualSessionsStoppedByUser = onAllVirtualSessionsStoppedByUser,
    )

    private val stateLock = Any()
    private val lifecycleMutex = Mutex()
    private var generation = 0L
    private var paletteVersion = 0
    private val sessions = LinkedHashMap<String, ActiveSession>()
    private var focusedSessionId: String? = null
    private val terminatedOutcomes = LinkedHashMap<String, TerminatedWaitOutcome>()
    private val userStoppedSessionIds = LinkedHashSet<String>()
    private val userStoppedClientPids = LinkedHashMap<String, Long>()
    private val pendingTeardowns = ArrayDeque<Pair<ActiveSession, Boolean>>()

    val screenResults = kotlinx.coroutines.flow.MutableSharedFlow<ScreenResult>(extraBufferCapacity = 8)

    private val _sessionsState = MutableStateFlow(DeviceControlUiState(palette = settings.overlayPalette))
    val sessionsState: StateFlow<DeviceControlUiState> = _sessionsState.asStateFlow()

    private val _uiState = MutableStateFlow(DeviceSessionUiState(palette = settings.overlayPalette))
    val uiState: StateFlow<DeviceSessionUiState> = _uiState.asStateFlow()

    fun refreshPalette() {
        synchronized(stateLock) {
            val nextPalette = settings.overlayPalette
            val current = _sessionsState.value
            if (current.palette != nextPalette || nextPalette == OverlayPalette.Theme) {
                paletteVersion++
                publishUiLocked()
            }
        }
    }

    fun activeDisplayId(sessionId: String? = null): Int? =
        synchronized(stateLock) { resolveTargetSessionLocked(sessionId)?.displayId }

    fun displayIdForSession(sessionId: String): Int? =
        synchronized(stateLock) { sessions[sessionId]?.displayId }

    fun clearUserStopGuard() {
        synchronized(stateLock) {
            userStoppedClientPids.clear()
        }
    }

    fun hasActiveSession(): Boolean = synchronized(stateLock) { sessions.isNotEmpty() }

    fun focusSession(sessionId: String) {
        synchronized(stateLock) {
            if (sessions.containsKey(sessionId) && focusedSessionId != sessionId) {
                focusedSessionId = sessionId
                publishUiLocked()
            }
        }
    }

    internal fun hasActiveWaiter(): Boolean =
        synchronized(stateLock) { sessions.values.any { it.pendingWait?.activeWaiter == true } }

    override suspend fun start(
        clientPid: String,
        goal: String,
        requestedMode: DisplayMode,
    ): SessionReply =
        lifecycleMutex.withLock {
            if (backend.sdkInt < MIN_API_LEVEL) {
                return@withLock errorReply("unsupported_api", "Android 11 (API 30) or higher is required")
            }

            drainPendingTeardownsLocked()

            val blockedByRecentUserStop =
                synchronized(stateLock) {
                    val stoppedAt = userStoppedClientPids[clientPid]
                    if (stoppedAt == null) {
                        false
                    } else if (timings.userStopBlockMs > 0L && (nowMs() - stoppedAt).coerceAtLeast(0L) < timings.userStopBlockMs) {
                        true
                    } else {
                        userStoppedClientPids.remove(clientPid)
                        false
                    }
                }
            if (blockedByRecentUserStop) {
                return@withLock stoppedByUserReply()
            }

            if (!backend.isAccessibilityReady()) {
                return@withLock errorReply("accessibility_disabled", "accessibility service is not enabled")
            }

            val resolvedMode = resolveMode(requestedMode)
            if (resolvedMode is ModeResolution.Error) {
                return@withLock errorReply(resolvedMode.status, resolvedMode.detail)
            }
            var mode = (resolvedMode as ModeResolution.Selected).mode

            val lockedNow = backend.isScreenLocked()
            var resumedDisplayId: Int? = null
            var resumedPaused = false
            var clearedUnlockPause = false
            val resumedReply =
                synchronized(stateLock) {
                    if (mode != DisplayMode.Virtual) {
                        null
                    } else {
                        val heldCandidate =
                            sessions.values.firstOrNull {
                                it.heldForChat && !it.stopping && it.mode == DisplayMode.Virtual && it.clientPid == clientPid
                            } ?: sessions.values.singleOrNull {
                                deviceTaskId(clientPid) == null && deviceTaskId(it.clientPid) == null &&
                                    it.heldForChat && !it.stopping && it.mode == DisplayMode.Virtual
                            }?.takeIf { sessions.values.none { other -> other !== it && other.mode == DisplayMode.Virtual && !other.heldForChat } }
                        if (heldCandidate == null) {
                            null
                        } else {
                            heldCandidate.clientPid = clientPid
                            heldCandidate.heldForChat = false
                            heldCandidate.heldQuestion = ""
                            if (heldCandidate.pausedForUnlock && !lockedNow) {
                                heldCandidate.paused = false
                                heldCandidate.pausedForUnlock = false
                                clearedUnlockPause = true
                            }
                            heldCandidate.goal = goal
                            heldCandidate.steps = 0
                            heldCandidate.stuckCount = 0
                            heldCandidate.lastSwipeKey = null
                            heldCandidate.paymentClickedSinceObserve = false
                            heldCandidate.lastActivityMs = nowMs()
                            focusedSessionId = heldCandidate.id
                            resumedDisplayId = heldCandidate.displayId
                            resumedPaused = heldCandidate.paused
                            updateUiLocked(heldCandidate) {
                                copy(
                                    goal = goal,
                                    step = 0,
                                    heldForChat = false,
                                    heldQuestion = "",
                                    paused = heldCandidate.paused,
                                    pendingQuestion = if (clearedUnlockPause) null else pendingQuestion,
                                    actionKind = DeviceActionKind.Observing,
                                    actionTarget = "",
                                    phase = if (heldCandidate.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                                )
                            }
                            scheduleWatchdogLocked(heldCandidate)
                            buildStartReply(heldCandidate, resumed = true)
                        }
                    }
                }
            if (resumedReply != null) {
                if (clearedUnlockPause && resumedDisplayId != null) {
                    runCatching { backend.resetBlackFrameCounter(resumedDisplayId) }
                }
                if (!resumedPaused && resumedDisplayId != null) {
                    backend.setDisplayKeepAwake(resumedDisplayId, true)
                    if (lockedNow) {
                        backend.ensureDisplayAwake(resumedDisplayId)
                        backend.grantSelfDozeWhitelist()
                    }
                }
                return@withLock resumedReply
            }

            val staleDetached =
                synchronized(stateLock) {
                    if (mode == DisplayMode.Main) {
                        var detachedAny = false
                        val heldVirtuals =
                            sessions.values.filter {
                                it.mode == DisplayMode.Virtual && !it.stopping && it.heldForChat
                            }
                        for (held in heldVirtuals) {
                            detachForStopLocked(held, evacuate = false, recordWaitOutcome = false)
                            detachedAny = true
                        }
                        val existingMain = sessions.values.firstOrNull { it.mode == DisplayMode.Main && !it.stopping }
                        if (existingMain == null) {
                            detachedAny
                        } else {
                            val busyWait = existingMain.paused || existingMain.pendingWait != null
                            val idleElapsed = (nowMs() - existingMain.lastActivityMs).coerceAtLeast(0L)
                            if (busyWait || idleElapsed < timings.staleReclaimMs) {
                                return@withLock errorReply("busy", "another main display session is active")
                            }
                            detachForStopLocked(existingMain, evacuate = false, recordWaitOutcome = false)
                            true
                        }
                    } else {
                        val activeVirtual = sessions.values.filter { it.mode == DisplayMode.Virtual && !it.stopping }
                        if (activeVirtual.size < MAX_VIRTUAL_DISPLAYS) {
                            false
                        } else {
                            val reclaimable =
                                activeVirtual
                                    .filter { !it.paused && it.pendingWait == null }
                                    .minByOrNull { it.lastActivityMs }
                                    ?.takeIf { candidate ->
                                        candidate.heldForChat || (nowMs() - candidate.lastActivityMs).coerceAtLeast(0L) >= timings.staleReclaimMs
                                    }
                            if (reclaimable == null) {
                                return@withLock errorReply("busy", "maximum $MAX_VIRTUAL_DISPLAYS virtual display sessions are active")
                            }
                            detachForStopLocked(reclaimable, evacuate = false, recordWaitOutcome = false)
                            true
                        }
                    }
                }

            if (staleDetached) {
                drainPendingTeardownsLocked()
            }

            val newGen = synchronized(stateLock) { ++generation }
            val sessionId = "dc-$newGen-${UUID.randomUUID().toString().take(8)}"

            drainPendingTeardownsLocked()

            val lockedAtStart = backend.isScreenLocked()
            var startResult = backend.startSession(sessionId, mode)
            if (!startResult.ok && mode == DisplayMode.Virtual && requestedMode == DisplayMode.Auto && !lockedAtStart) {
                val mainBusy =
                    synchronized(stateLock) {
                        sessions.values.any { it.mode == DisplayMode.Main && !it.stopping }
                    }
                if (!mainBusy) {
                    mode = DisplayMode.Main
                    startResult = backend.startSession(sessionId, mode)
                }
            }
            if (!startResult.ok) {
                return@withLock errorReply("start_failed", startResult.error ?: "failed to start device control session")
            }

            val now = nowMs()
            val maxSteps = settings.maxSteps
            val screenW = startResult.screenWidth.coerceAtLeast(1)
            val screenH = startResult.screenHeight.coerceAtLeast(1)
            val initialUi =
                DeviceSessionUiState(
                    sessionId = sessionId,
                    taskId = deviceTaskId(clientPid),
                    displayId = startResult.displayId,
                    active = true,
                    mode = mode,
                    phase = OverlayPhase.Invocation,
                    step = 0,
                    maxSteps = maxSteps,
                    goal = goal,
                    thought = "",
                    currentPackage = "",
                    currentAppLabel = "",
                    screenContext = "",
                    actionKind = DeviceActionKind.Starting,
                    actionTarget = "",
                    heldForChat = false,
                    heldQuestion = "",
                    paused = false,
                    pendingApproval = null,
                    pendingQuestion = null,
                    lastTap = null,
                    lastSwipe = null,
                    palette = settings.overlayPalette,
                    paletteVersion = paletteVersion,
                )
            val session =
                ActiveSession(
                    id = sessionId,
                    generation = newGen,
                    clientPid = clientPid,
                    goal = goal,
                    mode = mode,
                    displayId = startResult.displayId,
                    maxSteps = maxSteps,
                    screenWidth = screenW,
                    screenHeight = screenH,
                    lastScale = ScreenScale.factor(screenW, screenH),
                    lastActivityMs = now,
                    uiState = initialUi,
                )

            synchronized(stateLock) {
                sessions[sessionId] = session
                focusedSessionId = sessionId
                publishUiLocked()
                scheduleWatchdogLocked(session)
            }

            if (mode == DisplayMode.Main) {
                runCatching { onMainSessionStart() }
            } else {
                if (backend.isScreenLocked()) {
                    backend.ensureDisplayAwake(startResult.displayId)
                    backend.grantSelfDozeWhitelist()
                }
                runCatching { onVirtualSessionStart() }
            }

            buildStartReply(session, resumed = false)
        }

    private fun buildStartReply(
        session: ActiveSession,
        resumed: Boolean,
    ): SessionReply {
        val appsArray = JSONArray()
        for (app in backend.listInstalledApps(MAX_INSTALLED_APPS)) {
            appsArray.put(
                JSONObject()
                    .put("label", app.label)
                    .put("package", app.packageName),
            )
        }
        val payload =
            JSONObject()
                .put("status", "ok")
                .put("session_id", session.id)
                .put("mode", session.mode.wireName())
                .put("resumed", resumed)
                .put(
                    "screen_size",
                    JSONObject()
                        .put("width", session.screenWidth)
                        .put("height", session.screenHeight),
                )
                .put("max_steps", session.maxSteps)
                .put("installed_apps", appsArray)
        if (session.displayId != null) {
            payload.put("display_id", session.displayId)
        }
        if (resumed && session.lastPackage.isNotBlank()) {
            payload.put("current_package", session.lastPackage)
        }
        return SessionReply(ok = true, jsonPayload = payload.toString())
    }

    override suspend fun observe(
        sessionId: String,
        forceGrid: Boolean,
    ): SessionReply {
        val session =
            when (val lookup = lookupSession(sessionId)) {
                is SessionLookup.Live -> lookup.session
                SessionLookup.StoppedByUser -> return stoppedByUserReply()
                SessionLookup.Unknown -> return unknownSessionReply()
            }
        return runIfNotPaused(session) {
            executeObserve(session, forceGrid)
        }
    }

    override suspend fun tap(
        sessionId: String,
        index: Int?,
        text: String?,
        x: Int?,
        y: Int?,
        reason: String?,
    ): SessionReply {
        val session =
            when (val lookup = lookupSession(sessionId)) {
                is SessionLookup.Live -> lookup.session
                SessionLookup.StoppedByUser -> return stoppedByUserReply()
                SessionLookup.Unknown -> return unknownSessionReply()
            }
        if (index == null && text.isNullOrBlank() && (x == null || y == null)) {
            return errorReply("invalid_arguments", "tap requires index, text, or x and y")
        }
        return runIfNotPaused(session) {
            prepareTap(session, index, text, x, y, reason)
        }
    }

    override suspend fun type(
        sessionId: String,
        text: String,
        index: Int?,
        submit: Boolean,
    ): SessionReply {
        val session =
            when (val lookup = lookupSession(sessionId)) {
                is SessionLookup.Live -> lookup.session
                SessionLookup.StoppedByUser -> return stoppedByUserReply()
                SessionLookup.Unknown -> return unknownSessionReply()
            }
        return runIfNotPaused(session) {
            prepareType(session, text, index, submit)
        }
    }

    override suspend fun swipe(
        sessionId: String,
        direction: String?,
        strength: String?,
        coords: IntArray?,
    ): SessionReply = swipe(sessionId, direction, strength, coords, count = 1)

    override suspend fun swipe(
        sessionId: String,
        direction: String?,
        strength: String?,
        coords: IntArray?,
        count: Int,
    ): SessionReply {
        val session =
            when (val lookup = lookupSession(sessionId)) {
                is SessionLookup.Live -> lookup.session
                SessionLookup.StoppedByUser -> return stoppedByUserReply()
                SessionLookup.Unknown -> return unknownSessionReply()
            }
        if (coords != null && coords.size != 4) {
            return errorReply("invalid_arguments", "swipe coords must contain 4 integers")
        }
        if (coords == null && direction.isNullOrBlank()) {
            return errorReply("invalid_arguments", "swipe requires direction or 4 coordinates")
        }
        val clampedCount = count.coerceIn(1, MAX_SWIPE_COUNT)
        return runIfNotPaused(session) {
            prepareSwipe(session, direction, strength, coords, clampedCount)
        }
    }

    override suspend fun key(
        sessionId: String,
        key: String,
    ): SessionReply {
        val session =
            when (val lookup = lookupSession(sessionId)) {
                is SessionLookup.Live -> lookup.session
                SessionLookup.StoppedByUser -> return stoppedByUserReply()
                SessionLookup.Unknown -> return unknownSessionReply()
            }
        if (key.isBlank()) {
            return errorReply("invalid_arguments", "key is required")
        }
        return runIfNotPaused(session) {
            executeKey(session, key)
        }
    }

    override suspend fun open(
        sessionId: String,
        app: String?,
        url: String?,
    ): SessionReply {
        val session =
            when (val lookup = lookupSession(sessionId)) {
                is SessionLookup.Live -> lookup.session
                SessionLookup.StoppedByUser -> return stoppedByUserReply()
                SessionLookup.Unknown -> return unknownSessionReply()
            }
        if (app.isNullOrBlank() && url.isNullOrBlank()) {
            return errorReply("invalid_arguments", "app or url is required")
        }
        return runIfNotPaused(session) {
            executeOpen(session, app, url)
        }
    }

    override suspend fun askUser(
        sessionId: String,
        question: String,
    ): SessionReply {
        val session =
            when (val lookup = lookupSession(sessionId)) {
                is SessionLookup.Live -> lookup.session
                SessionLookup.StoppedByUser -> return stoppedByUserReply()
                SessionLookup.Unknown -> return unknownSessionReply()
            }
        if (question.isBlank()) {
            return errorReply("invalid_arguments", "question is required")
        }
        return runIfNotPaused(session) {
            val pending =
                synchronized(stateLock) {
                    if (!isLiveLocked(session)) {
                        return@runIfNotPaused stoppedByUserReply()
                    }
                    session.pendingWait?.let { existing ->
                        return@runIfNotPaused waitingUserReply(session.id, existing.waitId, existing.reason)
                    }
                    val wait =
                        PendingWait(
                            waitId = nextWaitIdLocked(session),
                            reason = WaitReason.Question,
                            createdAtMs = nowMs(),
                        )
                    session.pendingWait = wait
                    session.lastActivityMs = nowMs()
                    updateUiLocked(session) {
                        copy(
                            phase = OverlayPhase.AwaitingUser,
                            pendingApproval = null,
                            pendingQuestion = PendingQuestion(wait.waitId, question),
                        )
                    }
                    wait
                }
            if (session.mode == DisplayMode.Virtual) {
                backend.setDisplayKeepAwake(session.displayId, false)
            }
            awaitWaitSlice(session, pending)
        }
    }

    override suspend fun waitForUser(
        sessionId: String,
        waitId: String,
    ): SessionReply {
        val outcomeFromEnded =
            synchronized(stateLock) {
                val terminated = terminatedOutcomes[sessionId]
                if (!sessions.containsKey(sessionId) &&
                    terminated != null &&
                    terminated.waitId == waitId
                ) {
                    terminatedOutcomes.remove(sessionId)
                    terminated.reply
                } else {
                    null
                }
            }
        if (outcomeFromEnded != null) {
            withContext(NonCancellable) {
                drainPendingTeardowns()
            }
            return outcomeFromEnded
        }

        val session =
            when (val lookup = lookupSession(sessionId)) {
                is SessionLookup.Live -> lookup.session
                SessionLookup.StoppedByUser -> return stoppedByUserReply()
                SessionLookup.Unknown -> return unknownSessionReply()
            }
        val pending =
            synchronized(stateLock) {
                session.lastActivityMs = nowMs()
                val current = session.pendingWait
                when {
                    current == null || current.waitId != waitId -> null
                    current.consumed -> return errorReply("wait_already_resolved", "wait '$waitId' has already been resolved")
                    current.activeWaiter -> return errorReply("wait_already_in_progress", "wait '$waitId' already has an active waiter")
                    else -> current
                }
            } ?: return errorReply("invalid_wait_id", "no pending wait with id '$waitId'")
        return awaitWaitSlice(session, pending)
    }

    override suspend fun hold(
        sessionId: String,
        reason: String?,
        question: String?,
    ): SessionReply {
        val session =
            when (val lookup = lookupSession(sessionId)) {
                is SessionLookup.Live -> lookup.session
                SessionLookup.StoppedByUser -> return stoppedByUserReply()
                SessionLookup.Unknown -> return unknownSessionReply()
            }
        if (session.mode != DisplayMode.Virtual) {
            return errorReply("not_supported_on_main", "device_hold is only supported on virtual display sessions")
        }
        return synchronized(stateLock) {
            if (!isLiveLocked(session)) {
                return@synchronized stoppedByUserReply()
            }
            session.pendingWait?.let { existing ->
                return@synchronized waitingUserReply(session.id, existing.waitId, existing.reason)
            }
            holdSessionForChatLocked(session, question?.trim().orEmpty().ifBlank { reason?.trim().orEmpty() }, keptAliveFlag = false)
        }
    }

    override suspend fun finish(
        sessionId: String,
        status: String,
        summary: String,
        keepAppOnMain: Boolean,
    ): SessionReply {
        val heldReply =
            synchronized(stateLock) {
                val current = sessions[sessionId]
                if (current == null || current.stopping) {
                    return if (sessionId in userStoppedSessionIds) stoppedByUserReply() else unknownSessionReply()
                }
                if (status == "needs_user" && !keepAppOnMain && current.mode == DisplayMode.Virtual) {
                    holdSessionForChatLocked(current, summary.trim(), keptAliveFlag = true)
                } else {
                    null
                }
            }
        if (heldReply != null) {
            return heldReply
        }

        val (evacuate, finalSteps) =
            synchronized(stateLock) {
                val current = sessions[sessionId]
                if (current == null || current.stopping) {
                    return if (sessionId in userStoppedSessionIds) stoppedByUserReply() else unknownSessionReply()
                }
                if (current.mode == DisplayMode.Virtual && status != "cancelled" && status != "needs_user") {
                    screenResults.tryEmit(ScreenResult(current.id, status == "done", summary))
                }
                val shouldEvacuate = current.mode == DisplayMode.Virtual && keepAppOnMain
                val stepsSnapshot = current.steps
                detachForStopLocked(current, evacuate = shouldEvacuate, recordWaitOutcome = false)
                shouldEvacuate to stepsSnapshot
            }

        withContext(NonCancellable) {
            drainPendingTeardowns()
        }
        val payload =
            JSONObject()
                .put("status", "ok")
                .put("session_id", sessionId)
                .put("final_status", status)
                .put("summary", summary)
                .put("evacuated", evacuate)
                .put("steps", finalSteps)
        return SessionReply(ok = true, jsonPayload = payload.toString())
    }

    override fun attachClientIfHeld(
        sessionId: String,
        clientPid: String,
    ) {
        var displayIdToWake: Int? = null
        synchronized(stateLock) {
            val current = sessions[sessionId] ?: return
            if (current.stopping || !current.heldForChat) return
            if (deviceTaskId(clientPid) != deviceTaskId(current.clientPid)) return
            current.clientPid = clientPid
            current.heldForChat = false
            current.heldQuestion = ""
            current.steps = 0
            current.lastActivityMs = nowMs()
            if (current.mode == DisplayMode.Virtual && !current.paused) {
                displayIdToWake = current.displayId
            }
            updateUiLocked(current) {
                copy(
                    step = 0,
                    heldForChat = false,
                    heldQuestion = "",
                    actionKind = DeviceActionKind.Observing,
                    actionTarget = "",
                    phase = if (current.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                )
            }
            scheduleWatchdogLocked(current)
        }
        displayIdToWake?.let { id ->
            scope.launch(Dispatchers.IO) {
                runCatching { backend.setDisplayKeepAwake(id, true) }
            }
        }
    }

    override suspend fun onClientClosed(clientPid: String) {
        val detached =
            synchronized(stateLock) {
                val owned = sessions.values.filter { it.clientPid == clientPid && (!it.heldForChat || deviceTaskId(clientPid) != null) && !it.stopping }
                if (owned.isEmpty()) return
                owned.forEach { detachForStopLocked(it, evacuate = false) }
                true
            }
        if (detached) {
            withContext(NonCancellable) {
                drainPendingTeardowns()
            }
        }
    }

    private fun holdSessionForChatLocked(
        session: ActiveSession,
        questionText: String,
        keptAliveFlag: Boolean,
    ): SessionReply {
        session.heldForChat = true
        session.heldQuestion = questionText
        session.lastActivityMs = nowMs()
        updateUiLocked(session) {
            copy(
                phase = OverlayPhase.AwaitingUser,
                heldForChat = true,
                heldQuestion = questionText,
                pendingApproval = null,
                pendingQuestion = null,
            )
        }
        scheduleWatchdogLocked(session)
        if (session.mode == DisplayMode.Virtual) {
            val id = session.displayId
            scope.launch(Dispatchers.IO) {
                runCatching { backend.setDisplayKeepAwake(id, false) }
            }
        }
        val payload =
            JSONObject()
                .put("status", "held")
                .put("session_id", session.id)
                .put("ttl_seconds", (timings.heldIdleTimeoutMs / 1000L).coerceAtLeast(1L))
        if (keptAliveFlag) {
            payload.put("kept_alive", true)
        }
        if (session.displayId != null) {
            payload.put("display_id", session.displayId)
        }
        if (session.lastPackage.isNotBlank()) {
            payload.put("package", session.lastPackage)
        }
        if (questionText.isNotEmpty()) {
            payload.put("question", questionText)
        }
        return SessionReply(ok = true, jsonPayload = payload.toString())
    }

    fun cancelActiveSession() {
        val detached =
            synchronized(stateLock) {
                val all = sessions.values.filter { !it.stopping }
                if (all.isEmpty()) return
                all.forEach {
                    recordUserStoppedSessionLocked(it.id)
                    detachForStopLocked(it, evacuate = false)
                }
                true
            }
        if (detached) {
            launchDrainPendingTeardowns()
        }
    }

    fun stopAllByUser(expectedIds: Set<String>) {
        val (taskIds, allVirtualStopped) =
            synchronized(stateLock) {
                val all = sessions.values.filter { !it.stopping }
                if (all.isEmpty() || all.size != expectedIds.size || all.any { it.id !in expectedIds }) return
                val hadVirtual = all.any { it.mode == DisplayMode.Virtual && deviceTaskId(it.clientPid) == null }
                val stoppedAt = nowMs()
                all.forEach {
                    recordUserStoppedSessionLocked(it.id)
                    recordUserStoppedClientPidLocked(it.clientPid, stoppedAt)
                    detachForStopLocked(it, evacuate = false)
                }
                val noVirtualRemaining = sessions.values.none { !it.stopping && it.mode == DisplayMode.Virtual }
                all.mapNotNull { deviceTaskId(it.clientPid) }.distinct() to (hadVirtual && noVirtualRemaining)
            }
        launchDrainPendingTeardowns()
        taskIds.forEach { id -> runCatching { onTaskStoppedByUser(id) } }
        if (allVirtualStopped) {
            runCatching { onAllVirtualSessionsStoppedByUser() }
        }
    }

    fun onUserPause(sessionId: String? = null) {
        val (modeToNotify, displayToSleep) =
            synchronized(stateLock) {
                val session = resolveTargetSessionLocked(sessionId) ?: return
                if (session.stopping || session.paused) return
                session.paused = true
                session.pausedForUnlock = false
                session.lastActivityMs = nowMs()
                updateUiLocked(session) {
                    copy(
                        paused = true,
                        phase = OverlayPhase.Manual,
                    )
                }
                session.mode to (if (session.mode == DisplayMode.Virtual) session.displayId else null)
            }
        runCatching { backend.onManualPauseChanged(modeToNotify, true) }
        displayToSleep?.let { id ->
            scope.launch(Dispatchers.IO) {
                runCatching { backend.setDisplayKeepAwake(id, false) }
            }
        }
    }

    fun onLockedSafetyPause(reason: String) {
        val toSleep = ArrayList<Int>()
        synchronized(stateLock) {
            val virtuals = sessions.values.filter { it.mode == DisplayMode.Virtual && !it.stopping && !it.paused }
            if (virtuals.isEmpty()) return
            for (session in virtuals) {
                session.paused = true
                session.pausedForUnlock = false
                session.lastActivityMs = nowMs()
                session.displayId?.let { toSleep += it }
                updateUiLocked(session) {
                    copy(
                        paused = true,
                        phase = OverlayPhase.Manual,
                        thought = reason,
                    )
                }
            }
        }
        for (id in toSleep) {
            scope.launch(Dispatchers.IO) {
                runCatching { backend.setDisplayKeepAwake(id, false) }
            }
        }
    }

    fun onUserResume(sessionId: String? = null) {
        var displayToResetBlack: Int? = null
        val (modeToNotify, displayToWake) =
            synchronized(stateLock) {
                val session = resolveTargetSessionLocked(sessionId) ?: return
                if (session.stopping || !session.paused) return
                session.paused = false
                session.pausedForUnlock = false
                session.userIntervened = true
                session.lastActivityMs = nowMs()
                val pending = session.pendingWait
                val nextPhase =
                    when {
                        pending == null ->
                            if (session.heldForChat) OverlayPhase.AwaitingUser else OverlayPhase.Processing
                        pending.reason == WaitReason.Paused -> {
                            completeWaitLocked(pending, WaitResolution.Resumed)
                            if (session.heldForChat) OverlayPhase.AwaitingUser else OverlayPhase.Processing
                        }
                        else -> OverlayPhase.AwaitingUser
                    }
                updateUiLocked(session) {
                    copy(
                        paused = false,
                        phase = nextPhase,
                        pendingQuestion = if (pending?.reason == WaitReason.Question) pendingQuestion else null,
                    )
                }
                if (session.mode == DisplayMode.Virtual) {
                    displayToResetBlack = session.displayId
                }
                val wakeId =
                    if (session.mode == DisplayMode.Virtual && nextPhase == OverlayPhase.Processing) {
                        session.displayId
                    } else {
                        null
                    }
                session.mode to wakeId
            }
        displayToResetBlack?.let { id ->
            runCatching { backend.resetBlackFrameCounter(id) }
        }
        runCatching { backend.onManualPauseChanged(modeToNotify, false) }
        displayToWake?.let { id ->
            scope.launch(Dispatchers.IO) {
                runCatching { backend.setDisplayKeepAwake(id, true) }
            }
        }
    }

    fun onUserUnlocked() {
        val displaysToWake = ArrayList<Int>()
        val displaysToResetBlack = ArrayList<Int>()
        synchronized(stateLock) {
            val targets = sessions.values.filter { !it.stopping && it.paused && it.pausedForUnlock }
            if (targets.isEmpty()) return
            for (session in targets) {
                session.paused = false
                session.pausedForUnlock = false
                session.lastActivityMs = nowMs()
                val pending = session.pendingWait
                val nextPhase =
                    when {
                        pending == null ->
                            if (session.heldForChat) OverlayPhase.AwaitingUser else OverlayPhase.Processing
                        pending.reason == WaitReason.Paused -> {
                            completeWaitLocked(pending, WaitResolution.Resumed)
                            if (session.heldForChat) OverlayPhase.AwaitingUser else OverlayPhase.Processing
                        }
                        else -> OverlayPhase.AwaitingUser
                    }
                updateUiLocked(session) {
                    copy(
                        paused = false,
                        phase = nextPhase,
                        pendingQuestion = if (pending?.reason == WaitReason.Question) pendingQuestion else null,
                    )
                }
                val displayId = session.displayId
                if (session.mode == DisplayMode.Virtual && displayId != null) {
                    displaysToResetBlack += displayId
                    if (nextPhase == OverlayPhase.Processing) {
                        displaysToWake += displayId
                    }
                }
            }
        }
        for (id in displaysToResetBlack) {
            runCatching { backend.resetBlackFrameCounter(id) }
        }
        for (id in displaysToWake) {
            scope.launch(Dispatchers.IO) {
                runCatching { backend.setDisplayKeepAwake(id, true) }
            }
        }
    }

    fun onUserStop(sessionId: String? = null) {
        val (taskId, allVirtualStopped) =
            synchronized(stateLock) {
                val current = resolveTargetSessionLocked(sessionId) ?: return
                val wasVirtual = current.mode == DisplayMode.Virtual
                recordUserStoppedSessionLocked(current.id)
                recordUserStoppedClientPidLocked(current.clientPid, nowMs())
                detachForStopLocked(current, evacuate = false)
                val noVirtualRemaining = sessions.values.none { !it.stopping && it.mode == DisplayMode.Virtual }
                deviceTaskId(current.clientPid) to (wasVirtual && noVirtualRemaining)
            }
        launchDrainPendingTeardowns()
        if (taskId != null) {
            runCatching { onTaskStoppedByUser(taskId) }
            return
        }
        if (allVirtualStopped) {
            runCatching { onAllVirtualSessionsStoppedByUser() }
        }
    }

    fun onUserHandOffToMain(sessionId: String? = null) {
        val detached = synchronized(stateLock) { detachHandOffToMainLocked(sessionId) }
        if (detached) {
            launchDrainPendingTeardowns()
        }
    }

    suspend fun handOffToMainAndAwait(sessionId: String? = null) {
        synchronized(stateLock) { detachHandOffToMainLocked(sessionId) }
        withContext(NonCancellable) {
            drainPendingTeardowns()
        }
    }

    private fun detachHandOffToMainLocked(sessionId: String? = null): Boolean {
        val current = resolveTargetSessionLocked(sessionId) ?: return false
        val evacuate = current.mode == DisplayMode.Virtual
        val pending = current.pendingWait
        if (pending != null &&
            pending.reason == WaitReason.Approval &&
            completeWaitLocked(pending, WaitResolution.Approval(ApprovalOutcome.HandOffToMain))
        ) {
            current.lastActivityMs = nowMs()
            recordTerminatedOutcomeLocked(
                TerminatedWaitOutcome(
                    sessionId = current.id,
                    waitId = pending.waitId,
                    reply = handedOffReply(current.id, evacuate),
                ),
            )
            current.uiState =
                current.uiState.copy(
                    phase = OverlayPhase.Exit,
                    paused = false,
                    pendingApproval = null,
                    pendingQuestion = null,
                )
            val wasOnlySession = sessions.size == 1 && sessions[current.id] === current
            if (wasOnlySession) {
                publishExitForLastSessionLocked(current)
            }
            sessions.remove(current.id)
            if (focusedSessionId == current.id) {
                focusedSessionId = null
            }
            current.stopping = true
            current.watchdogJob?.cancel()
            current.pendingWait = null
            if (!wasOnlySession) {
                publishUiLocked()
            }
            enqueueTeardownLocked(current, evacuate)
            return true
        }
        detachForStopLocked(
            session = current,
            evacuate = evacuate,
            waitResolution = WaitResolution.HandedOffToUser,
            terminatedReply = handedOffReply(current.id, evacuate),
        )
        return true
    }

    fun onUserApproval(
        decision: ApprovalOutcome,
        sessionId: String? = null,
    ) {
        var shouldLaunchTeardown = false
        var displayToWake: Int? = null
        synchronized(stateLock) {
            val session =
                resolveTargetSessionLocked(sessionId)?.takeIf { it.pendingWait?.reason == WaitReason.Approval }
                    ?: sessions.values.firstOrNull { it.pendingWait?.reason == WaitReason.Approval }
                    ?: return
            val pending = session.pendingWait ?: return
            if (!completeWaitLocked(pending, WaitResolution.Approval(decision))) return
            session.lastActivityMs = nowMs()
            if (decision == ApprovalOutcome.HandOffToMain) {
                val evacuate = session.mode == DisplayMode.Virtual
                recordTerminatedOutcomeLocked(
                    TerminatedWaitOutcome(
                        sessionId = session.id,
                        waitId = pending.waitId,
                        reply = handedOffReply(session.id, evacuate),
                    ),
                )
                session.uiState =
                    session.uiState.copy(
                        phase = OverlayPhase.Exit,
                        paused = false,
                        pendingApproval = null,
                        pendingQuestion = null,
                    )
                val wasOnlySession = sessions.size == 1 && sessions[session.id] === session
                if (wasOnlySession) {
                    publishExitForLastSessionLocked(session)
                }
                sessions.remove(session.id)
                if (focusedSessionId == session.id) {
                    focusedSessionId = null
                }
                session.stopping = true
                session.watchdogJob?.cancel()
                session.pendingWait = null
                if (!wasOnlySession) {
                    publishUiLocked()
                }
                enqueueTeardownLocked(session, evacuate)
                shouldLaunchTeardown = true
            } else {
                updateUiLocked(session) {
                    copy(
                        pendingApproval = null,
                        phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                    )
                }
                val wakeId = session.displayId
                if (!session.paused && session.mode == DisplayMode.Virtual && wakeId != null && wakeId > 0) {
                    displayToWake = wakeId
                }
            }
        }
        if (shouldLaunchTeardown) {
            launchDrainPendingTeardowns()
        }
        displayToWake?.let { id ->
            scope.launch(Dispatchers.IO) {
                runCatching { backend.setDisplayKeepAwake(id, true) }
            }
        }
    }

    fun onUserAnswer(
        answer: String?,
        sessionId: String? = null,
    ) {
        var displayToWake: Int? = null
        synchronized(stateLock) {
            val session =
                resolveTargetSessionLocked(sessionId)?.takeIf { it.pendingWait?.reason == WaitReason.Question }
                    ?: sessions.values.firstOrNull { it.pendingWait?.reason == WaitReason.Question }
                    ?: return
            val pending = session.pendingWait ?: return
            if (!completeWaitLocked(pending, WaitResolution.Answer(answer))) return
            session.lastActivityMs = nowMs()
            updateUiLocked(session) {
                copy(
                    pendingQuestion = null,
                    phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                )
            }
            val wakeId = session.displayId
            if (!session.paused && session.mode == DisplayMode.Virtual && wakeId != null && wakeId > 0) {
                displayToWake = wakeId
            }
        }
        displayToWake?.let { id ->
            scope.launch(Dispatchers.IO) {
                runCatching { backend.setDisplayKeepAwake(id, true) }
            }
        }
    }

    fun onScreenOff(stopVirtual: Boolean = false) {
        val detached =
            synchronized(stateLock) {
                val toStop =
                    sessions.values.filter {
                        !it.stopping && (it.mode == DisplayMode.Main || (stopVirtual && it.mode == DisplayMode.Virtual))
                    }
                if (toStop.isEmpty()) return
                toStop.forEach { detachForStopLocked(it, evacuate = false) }
                true
            }
        if (detached) {
            launchDrainPendingTeardowns()
        }
    }

    private suspend fun resolveMode(requestedMode: DisplayMode): ModeResolution {
        val locked = backend.isScreenLocked()
        if (requestedMode == DisplayMode.Main || settings.displayMode == DisplayMode.Main) {
            if (locked) {
                return ModeResolution.Error("screen_locked", "main display cannot be used while screen is locked")
            }
            return ModeResolution.Selected(DisplayMode.Main)
        }
        val requireVirtual = requestedMode == DisplayMode.Virtual || locked
        if (locked && !settings.allowLockedVirtualScreen) {
            return ModeResolution.Error("screen_locked", "virtual display on locked screen is disabled in settings")
        }
        if (requireVirtual) {
            if (backend.sdkInt < VIRTUAL_MIN_API_LEVEL) {
                return ModeResolution.Error("unsupported_api", "virtual display requires Android 13 (API 33) or higher")
            }
            if (!backend.isShizukuReady()) {
                return ModeResolution.Error("shizuku_unavailable", "Shizuku is not ready for virtual display")
            }
            return ModeResolution.Selected(DisplayMode.Virtual)
        }
        val canVirtual = backend.sdkInt >= VIRTUAL_MIN_API_LEVEL && backend.isShizukuReady()
        return ModeResolution.Selected(if (canVirtual) DisplayMode.Virtual else DisplayMode.Main)
    }

    private suspend fun executeObserve(
        session: ActiveSession,
        forceGrid: Boolean,
    ): SessionReply {
        val seq =
            synchronized(stateLock) {
                if (!isLiveLocked(session)) return stoppedByUserReply()
                session.lastActivityMs = nowMs()
                updateUiLocked(session) {
                    copy(
                        phase = OverlayPhase.Processing,
                        actionKind = DeviceActionKind.Observing,
                        actionTarget = "",
                    )
                }
                ++session.obsSeq
            }
        val obs =
            try {
                backend.observe(session.mode, forceGrid, seq, session.displayId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                return errorReply("observe_failed", t.message ?: "observe failed")
            }

        synchronized(stateLock) {
            if (!isLiveLocked(session)) return stoppedByUserReply()
            session.lastActivityMs = nowMs()
        }

        if (obs.error != null) {
            return errorReply("observe_failed", obs.error)
        }

        val lockedNow = backend.isScreenLocked()
        if (session.mode == DisplayMode.Virtual && obs.secureBlackFrame) {
            synchronized(stateLock) {
                if (obs.screenWidth > 0 && obs.screenHeight > 0) {
                    session.screenWidth = obs.screenWidth
                    session.screenHeight = obs.screenHeight
                }
                session.lastPackage = obs.packageName
                if (lockedNow) {
                    session.paused = true
                    session.pausedForUnlock = true
                    updateUiLocked(session) {
                        copy(
                            paused = true,
                            phase = OverlayPhase.AwaitingUser,
                            pendingQuestion = PendingQuestion(nextWaitIdLocked(session), LOCKED_SECURE_PROMPT),
                        )
                    }
                }
            }
            if (lockedNow) {
                backend.setDisplayKeepAwake(session.displayId, false)
            }
            val payload =
                JSONObject()
                    .put("status", "secure_black_frame")
                    .put("session_id", session.id)
                    .put("mode", session.mode.wireName())
                    .put("package", obs.packageName)
                    .put("consecutive_black_frames", obs.consecutiveBlackFrames)
                    .put("requires_unlock", lockedNow)
                    .put("detail", "virtual display rendered consecutive black frames (likely FLAG_SECURE)")
            return SessionReply(ok = false, jsonPayload = payload.toString())
        }

        if (session.mode == DisplayMode.Virtual && obs.authPromptVisible && lockedNow) {
            val waitId =
                synchronized(stateLock) {
                    session.lastPackage = obs.packageName
                    session.paused = true
                    session.pausedForUnlock = true
                    val id = nextWaitIdLocked(session)
                    updateUiLocked(session) {
                        copy(
                            paused = true,
                            phase = OverlayPhase.AwaitingUser,
                            pendingQuestion = PendingQuestion(id, LOCKED_AUTH_PROMPT),
                        )
                    }
                    id
                }
            backend.setDisplayKeepAwake(session.displayId, false)
            val payload =
                JSONObject()
                    .put("status", "auth_prompt_requires_unlock")
                    .put("session_id", session.id)
                    .put("wait_id", waitId)
                    .put("mode", session.mode.wireName())
                    .put("package", obs.packageName)
                    .put("requires_unlock", true)
                    .put("detail", "biometric or credential prompt requires user unlock")
            return SessionReply(ok = false, jsonPayload = payload.toString())
        }

        if (session.mode == DisplayMode.Virtual && lockedNow && obs.packageName.isNotBlank()) {
            backend.grantTempDozeWhitelist(obs.packageName)
        }

        val resolvedLabel = obs.packageName.takeIf { it.isNotBlank() }?.let { backend.resolveAppLabel(it) }.orEmpty()
        val extractedContext =
            obs.screenContext
                .takeIf { it.isNotBlank() && !it.equals(resolvedLabel, ignoreCase = true) }
                ?: ScreenContextExtractor.extract(obs.nodes.values, obs.screenHeight, resolvedLabel)
        val (screenChanged, lumaDelta, stuckCount, intervened, stepSnapshot) =
            synchronized(stateLock) {
                val prevHash = session.prevTreeHash
                val prevLuma = session.prevLuma
                val delta = if (prevLuma != null && obs.luma != null) prevLuma.distance(obs.luma) else null
                val firstObserve = prevHash == null && prevLuma == null
                val treeChanged = prevHash != null && obs.treeHash != prevHash
                val lumaChanged = delta != null && delta >= timings.lumaChangeThreshold
                val changed = firstObserve || treeChanged || lumaChanged
                if (changed) {
                    session.stuckCount = 0
                    session.lastSwipeKey = null
                    session.paymentClickedSinceObserve = false
                } else {
                    session.stuckCount++
                }
                session.prevTreeHash = obs.treeHash
                session.prevLuma = obs.luma
                session.lastNodes = obs.nodes
                session.lastScale = obs.scale
                session.lastBlindTree = obs.blindTree
                session.hasObserved = true
                session.lastPackage = obs.packageName
                if (resolvedLabel.isNotEmpty()) {
                    session.currentAppLabel = resolvedLabel
                }
                session.lastFocusedInput = obs.focusedInput
                if (obs.screenWidth > 0 && obs.screenHeight > 0) {
                    session.screenWidth = obs.screenWidth
                    session.screenHeight = obs.screenHeight
                }
                val wasIntervened = session.userIntervened
                session.userIntervened = false
                updateUiLocked(session) {
                    copy(
                        currentPackage = obs.packageName.ifBlank { currentPackage },
                        currentAppLabel = resolvedLabel.ifEmpty { currentAppLabel },
                        screenContext = extractedContext,
                    )
                }
                ObserveDelta(changed, delta ?: 0, session.stuckCount, wasIntervened, session.steps)
            }

        val imageBase64 = obs.imageBytes?.takeIf { it.isNotEmpty() }?.let { Base64.getEncoder().encodeToString(it) }
        val payload =
            JSONObject()
                .put("status", "ok")
                .put("session_id", session.id)
                .put("package", obs.packageName)
                .put("mode", session.mode.wireName())
                .put("scale", obs.scale.toDouble())
                .put("screen_size", JSONObject().put("width", obs.screenWidth).put("height", obs.screenHeight))
                .put("model_size", JSONObject().put("width", obs.modelWidth).put("height", obs.modelHeight))
                .put("blind_tree", obs.blindTree)
                .put("grid_drawn", obs.gridDrawn)
                .put("keyboard_visible", obs.keyboardVisible)
                .put("focused_input", obs.focusedInput ?: JSONObject.NULL)
                .put("screen_changed", screenChanged)
                .put("luma_delta", lumaDelta)
                .put("stuck_count", stuckCount)
                .put("stuck", stuckCount >= timings.stuckThreshold)
                .put("user_intervened", intervened)
                .put("screenshot_path", backend.guestScreenshotPath(obs.shotFile) ?: JSONObject.NULL)
                .put("nodes_text", obs.nodesText)
                .put("step", stepSnapshot)
                .put("max_steps", session.maxSteps)
        if (obs.a11yEmptyWhileLocked) {
            payload.put("a11y_empty_while_locked", true)
        }

        return SessionReply(
            ok = true,
            jsonPayload = payload.toString(),
            imageBase64 = imageBase64,
            imageMimeType = if (imageBase64 != null) "image/jpeg" else null,
        )
    }

    private suspend fun prepareTap(
        session: ActiveSession,
        index: Int?,
        text: String?,
        x: Int?,
        y: Int?,
        reason: String?,
    ): SessionReply {
        val snapshot =
            synchronized(stateLock) {
                if (!isLiveLocked(session)) return stoppedByUserReply()
                if (session.steps >= session.maxSteps) return maxStepsReply(session.maxSteps)
                if (index == null && text.isNullOrBlank() && x != null && y != null && !session.hasObserved) {
                    return errorReply("observe_required", "observe the screen before tapping by coordinates")
                }
                session.lastActivityMs = nowMs()
                TapSnapshot(
                    nodes = session.lastNodes,
                    scale = session.lastScale,
                    blindTree = session.lastBlindTree,
                    screenArea = session.screenArea(),
                    paymentClickedSinceObserve = session.paymentClickedSinceObserve,
                )
            }

        val guard =
            SensitiveActionGuard.checkTap(
                index = index,
                text = text,
                x = x,
                y = y,
                nodes = snapshot.nodes,
                scale = snapshot.scale,
                blindTree = snapshot.blindTree,
                screenArea = snapshot.screenArea,
            )

        val isPaymentTap = guard.isPayment || SensitiveActionGuard.isPaymentLabel(text)
        if (snapshot.paymentClickedSinceObserve && isPaymentTap) {
            return errorReply("repeated_payment_blocked", "payment action already tapped; observe a changed screen first")
        }

        if (guard.disallowedCoordOnLabeledScreen) {
            return errorReply("coordinate_tap_disallowed", "labeled screen: tap by index or text instead of raw coordinates")
        }

        if (settings.confirmSensitive && guard.blocked) {
            val label = guard.matchedLabel ?: text ?: "sensitive action"
            return awaitApproval(session, label) {
                executeTap(session, index, text, x, y, reason, isPaymentTap)
            }
        }

        return executeTap(session, index, text, x, y, reason, isPaymentTap)
    }

    private suspend fun executeTap(
        session: ActiveSession,
        index: Int?,
        text: String?,
        x: Int?,
        y: Int?,
        reason: String?,
        isPaymentTap: Boolean,
    ): SessionReply {
        val tapLabel: String
        val preTapPoint: Pair<Int, Int>?
        val (nodes, scale, w, h) =
            synchronized(stateLock) {
                if (!isLiveLocked(session)) return stoppedByUserReply()
                if (session.steps >= session.maxSteps) return maxStepsReply(session.maxSteps)
                if (isPaymentTap && session.paymentClickedSinceObserve) {
                    return errorReply("repeated_payment_blocked", "payment action already tapped; observe a changed screen first")
                }
                session.lastActivityMs = nowMs()
                val targetNode =
                    index?.let { session.lastNodes[it] }
                        ?: text?.takeIf { it.isNotBlank() }?.let { ElementResolver.resolve(it, session.lastNodes.values) }
                val targetIsPassword = targetNode?.isPassword == true
                val tapThought =
                    if (targetIsPassword) {
                        ""
                    } else {
                        reason?.takeIf { it.isNotBlank() }
                            ?: text?.takeIf { it.isNotBlank() }
                            ?: targetNode?.let { n ->
                                n.text?.takeIf { it.isNotBlank() } ?: n.desc
                            }
                            ?: ""
                    }
                tapLabel = tapThought.trim().take(28)
                preTapPoint =
                    targetNode?.bounds?.takeIf { !it.isEmpty }?.let { it.centerX to it.centerY }
                        ?: if (x != null && y != null) {
                            ScreenScale.toDevice(x, y, session.lastScale)
                        } else {
                            null
                        }
                val preIndicator =
                    preTapPoint?.let { (px, py) ->
                        TapIndicator(px, py, ++session.indicatorSeq, label = tapLabel)
                    }
                updateUiLocked(session) {
                    copy(
                        phase = OverlayPhase.Acting,
                        thought = tapThought.ifBlank { thought },
                        actionKind = DeviceActionKind.Tapping,
                        actionTarget = tapThought.trim().take(48),
                        lastTap = preIndicator ?: lastTap,
                    )
                }
                ActSnapshot(session.lastNodes, session.lastScale, session.screenWidth, session.screenHeight)
            }

        val result =
            try {
                backend.tap(session.mode, index, text, x, y, scale, nodes, w, h, settings.confirmSensitive, session.displayId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                restoreProcessing(session)
                return errorReply("action_failed", t.message ?: "tap failed")
            }

        val step =
            synchronized(stateLock) {
                session.steps++
                session.lastSwipeKey = null
                session.lastActivityMs = nowMs()
                if (result.ok && (result.paymentClicked || isPaymentTap)) {
                    session.paymentClickedSinceObserve = true
                }
                val tapIndicator =
                    if (preTapPoint == null) {
                        result.tappedAt?.let { (tx, ty) ->
                            TapIndicator(tx, ty, ++session.indicatorSeq, label = tapLabel)
                        }
                    } else {
                        null
                    }
                updateUiLocked(session) {
                    copy(
                        step = session.steps,
                        phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                        lastTap = tapIndicator ?: lastTap,
                    )
                }
                session.steps
            }
        return actionReply(result, session.id, step, session.maxSteps)
    }

    private suspend fun prepareType(
        session: ActiveSession,
        text: String,
        index: Int?,
        submit: Boolean,
    ): SessionReply {
        val guard =
            synchronized(stateLock) {
                if (!isLiveLocked(session)) return stoppedByUserReply()
                if (session.steps >= session.maxSteps) return maxStepsReply(session.maxSteps)
                session.lastActivityMs = nowMs()
                resolveTypeGuard(session, index)
            }

        if (settings.confirmSensitive && guard.blocked) {
            val label = guard.matchedLabel ?: "sensitive input"
            return awaitApproval(session, label) {
                executeType(session, text, index, submit)
            }
        }

        return executeType(session, text, index, submit)
    }

    private suspend fun executeType(
        session: ActiveSession,
        text: String,
        index: Int?,
        submit: Boolean,
    ): SessionReply {
        val preTypePoint: Pair<Int, Int>?
        val (nodes, _, w, h) =
            synchronized(stateLock) {
                if (!isLiveLocked(session)) return stoppedByUserReply()
                if (session.steps >= session.maxSteps) return maxStepsReply(session.maxSteps)
                session.lastActivityMs = nowMs()
                preTypePoint =
                    index?.let { idx ->
                        session.lastNodes[idx]?.bounds?.takeIf { !it.isEmpty }?.let { it.centerX to it.centerY }
                    }
                val preIndicator =
                    preTypePoint?.let { (px, py) ->
                        TapIndicator(px, py, ++session.indicatorSeq, label = "⌨", isTyping = true)
                    }
                val targetNode =
                    index?.let { session.lastNodes[it] }
                        ?: session.lastNodes.values.firstOrNull { it.editable }
                val isPasswordInput = targetNode?.isPassword == true || session.lastFocusedInput == "•••"
                val typeGuard = resolveTypeGuard(session, index)
                val sanitizedTyped =
                    DeviceActionSanitizer.sanitizeTypedText(
                        text = text,
                        isPassword = isPasswordInput,
                        isSensitiveField = typeGuard.blocked,
                    )
                updateUiLocked(session) {
                    copy(
                        phase = OverlayPhase.Acting,
                        actionKind = DeviceActionKind.Typing,
                        actionTarget = sanitizedTyped,
                        lastTap = preIndicator ?: lastTap,
                    )
                }
                ActSnapshot(session.lastNodes, session.lastScale, session.screenWidth, session.screenHeight)
            }

        val result =
            try {
                backend.type(session.mode, text, index, submit, nodes, w, h, session.displayId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                restoreProcessing(session)
                return errorReply("action_failed", t.message ?: "type failed")
            }

        val step =
            synchronized(stateLock) {
                session.steps++
                session.lastSwipeKey = null
                session.lastActivityMs = nowMs()
                val tapIndicator =
                    if (preTypePoint == null) {
                        result.tappedAt?.let { (tx, ty) ->
                            TapIndicator(tx, ty, ++session.indicatorSeq, label = "⌨", isTyping = true)
                        }
                    } else {
                        null
                    }
                updateUiLocked(session) {
                    copy(
                        step = session.steps,
                        phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                        lastTap = tapIndicator ?: lastTap,
                    )
                }
                session.steps
            }
        return actionReply(result, session.id, step, session.maxSteps)
    }

    private suspend fun prepareSwipe(
        session: ActiveSession,
        direction: String?,
        strength: String?,
        coords: IntArray?,
        count: Int = 1,
    ): SessionReply {
        val snapshot =
            synchronized(stateLock) {
                if (!isLiveLocked(session)) return stoppedByUserReply()
                if (session.steps >= session.maxSteps) return maxStepsReply(session.maxSteps)
                session.lastActivityMs = nowMs()
                SwipeSnapshot(
                    nodes = session.lastNodes,
                    scale = session.lastScale,
                    screenWidth = session.screenWidth,
                    screenHeight = session.screenHeight,
                    lastSwipeKey = session.lastSwipeKey,
                    paymentClickedSinceObserve = session.paymentClickedSinceObserve,
                )
            }

        val guard =
            if (coords != null) {
                SensitiveActionGuard.checkSwipe(
                    x1 = coords[0],
                    y1 = coords[1],
                    x2 = coords[2],
                    y2 = coords[3],
                    nodes = snapshot.nodes,
                    scale = snapshot.scale,
                )
            } else {
                val pts =
                    SwipeGeometry.directional(direction!!, strength, snapshot.screenWidth, snapshot.screenHeight)
                        ?: return errorReply("invalid_arguments", "invalid swipe direction '$direction'")
                SensitiveActionGuard.checkSwipe(
                    x1 = pts[0],
                    y1 = pts[1],
                    x2 = pts[2],
                    y2 = pts[3],
                    nodes = snapshot.nodes,
                    scale = 1f,
                )
            }

        if (snapshot.paymentClickedSinceObserve && guard.isPayment) {
            return errorReply("repeated_payment_blocked", "payment action already triggered; observe a changed screen first")
        }

        val swipeKey =
            if (coords != null) {
                "c:${coords[0]},${coords[1]},${coords[2]},${coords[3]}"
            } else {
                "d:${direction!!.trim().lowercase()}:${strength?.trim()?.lowercase().orEmpty()}"
            }
        val escalateScroll = snapshot.lastSwipeKey != null && snapshot.lastSwipeKey == swipeKey

        val safeCount = if (guard.isPayment) 1 else count.coerceIn(1, MAX_SWIPE_COUNT)
        if (settings.confirmSensitive && guard.blocked) {
            val label = guard.matchedLabel ?: "sensitive swipe"
            return awaitApproval(session, label) {
                executeSwipe(session, direction, strength, coords, swipeKey, escalateScroll, guard.isPayment, safeCount)
            }
        }

        return executeSwipe(session, direction, strength, coords, swipeKey, escalateScroll, guard.isPayment, safeCount)
    }

    private suspend fun executeSwipe(
        session: ActiveSession,
        direction: String?,
        strength: String?,
        coords: IntArray?,
        swipeKey: String,
        escalateScroll: Boolean,
        isPaymentSwipe: Boolean,
        count: Int = 1,
    ): SessionReply {
        val preSwipePoints: IntArray?
        val (_, scale, w, h) =
            synchronized(stateLock) {
                if (!isLiveLocked(session)) return stoppedByUserReply()
                if (session.steps >= session.maxSteps) return maxStepsReply(session.maxSteps)
                if (isPaymentSwipe && session.paymentClickedSinceObserve) {
                    return errorReply("repeated_payment_blocked", "payment action already triggered; observe a changed screen first")
                }
                session.lastActivityMs = nowMs()
                preSwipePoints =
                    when {
                        coords != null && coords.size == 4 -> {
                            val (dx1, dy1) = ScreenScale.toDevice(coords[0], coords[1], session.lastScale)
                            val (dx2, dy2) = ScreenScale.toDevice(coords[2], coords[3], session.lastScale)
                            intArrayOf(dx1, dy1, dx2, dy2)
                        }
                        !direction.isNullOrBlank() ->
                            SwipeGeometry.directional(direction, strength, session.screenWidth, session.screenHeight)
                        else -> null
                    }
                val preIndicator =
                    preSwipePoints?.let { pts ->
                        SwipeIndicator(pts[0], pts[1], pts[2], pts[3], ++session.indicatorSeq)
                    }
                val swipeDirTarget = DeviceActionSanitizer.normalizeSwipeDirection(direction, preSwipePoints ?: coords)
                updateUiLocked(session) {
                    copy(
                        phase = OverlayPhase.Acting,
                        actionKind = DeviceActionKind.Swiping,
                        actionTarget = swipeDirTarget,
                        lastSwipe = preIndicator ?: lastSwipe,
                    )
                }
                ActSnapshot(session.lastNodes, session.lastScale, session.screenWidth, session.screenHeight)
            }

        val targetCount = if (isPaymentSwipe) 1 else count.coerceIn(1, MAX_SWIPE_COUNT)
        var lastResult: ActResult? = null
        var performed = 0
        for (attempt in 0 until targetCount) {
            if (attempt > 0) {
                if (timings.repeatSwipeGapMs > 0L) {
                    delay(timings.repeatSwipeGapMs)
                }
                val canContinue =
                    synchronized(stateLock) {
                        if (!isLiveLocked(session) || session.paused) {
                            false
                        } else {
                            session.lastActivityMs = nowMs()
                            val nextIndicator =
                                preSwipePoints?.let { pts ->
                                    SwipeIndicator(pts[0], pts[1], pts[2], pts[3], ++session.indicatorSeq)
                                }
                            if (nextIndicator != null) {
                                updateUiLocked(session) { copy(lastSwipe = nextIndicator) }
                            }
                            true
                        }
                    }
                if (!canContinue) break
            }
            val attemptResult =
                try {
                    backend.swipe(session.mode, direction, strength, coords, scale, w, h, escalateScroll && attempt == 0, session.displayId)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    restoreProcessing(session)
                    return errorReply("action_failed", t.message ?: "swipe failed")
                }
            lastResult = attemptResult
            if (!attemptResult.ok) break
            performed++
        }

        val finalResult =
            lastResult ?: run {
                restoreProcessing(session)
                return stoppedByUserReply()
            }
        val effectiveResult =
            if (performed > 1 && finalResult.ok) {
                finalResult.copy(summary = "${finalResult.summary} (${performed}x)")
            } else {
                finalResult
            }

        val step =
            synchronized(stateLock) {
                session.steps++
                session.lastSwipeKey = swipeKey
                session.lastActivityMs = nowMs()
                if (effectiveResult.ok && (effectiveResult.paymentClicked || isPaymentSwipe)) {
                    session.paymentClickedSinceObserve = true
                }
                val indicator =
                    if (preSwipePoints == null) {
                        effectiveResult.swipePoints?.takeIf { it.size == 4 }?.let { pts ->
                            SwipeIndicator(pts[0], pts[1], pts[2], pts[3], ++session.indicatorSeq)
                        }
                    } else {
                        null
                    }
                updateUiLocked(session) {
                    copy(
                        step = session.steps,
                        phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                        lastSwipe = indicator ?: lastSwipe,
                    )
                }
                session.steps
            }
        return actionReply(
            result = effectiveResult,
            sessionId = session.id,
            step = step,
            maxSteps = session.maxSteps,
            escalatedScroll = escalateScroll,
            swipesPerformed = performed.takeIf { it > 1 },
        )
    }

    private suspend fun executeKey(
        session: ActiveSession,
        key: String,
    ): SessionReply {
        synchronized(stateLock) {
            if (!isLiveLocked(session)) return stoppedByUserReply()
            if (session.steps >= session.maxSteps) return maxStepsReply(session.maxSteps)
            session.lastActivityMs = nowMs()
            val keyToken = DeviceActionSanitizer.normalizeKeyToken(key)
            updateUiLocked(session) {
                copy(
                    phase = OverlayPhase.Acting,
                    actionKind = DeviceActionKind.KeyPress,
                    actionTarget = keyToken,
                )
            }
        }

        val result =
            try {
                backend.key(session.mode, key, session.displayId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                restoreProcessing(session)
                return errorReply("action_failed", t.message ?: "key failed")
            }

        val step =
            synchronized(stateLock) {
                session.steps++
                session.lastSwipeKey = null
                session.lastActivityMs = nowMs()
                updateUiLocked(session) {
                    copy(
                        step = session.steps,
                        phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                    )
                }
                session.steps
            }
        return actionReply(result, session.id, step, session.maxSteps)
    }

    private suspend fun executeOpen(
        session: ActiveSession,
        app: String?,
        url: String?,
    ): SessionReply {
        val openTarget = app?.takeIf { it.isNotBlank() } ?: url?.takeIf { it.isNotBlank() } ?: ""
        val openPackage = app?.trim()?.takeIf { it.contains('.') && !it.contains(' ') }
        val openLabel = app?.takeIf { it.isNotBlank() }?.let { backend.resolveAppLabel(it) } ?: openTarget
        val safeOpenTarget = DeviceActionSanitizer.sanitizeOpenTarget(openLabel, url)
        var packageConflict = false
        synchronized(stateLock) {
            if (!isLiveLocked(session)) return stoppedByUserReply()
            if (session.steps >= session.maxSteps) return maxStepsReply(session.maxSteps)
            if (session.mode == DisplayMode.Virtual && openPackage != null) {
                packageConflict =
                    sessions.values.any { other ->
                        other !== session &&
                            !other.stopping &&
                            other.mode == DisplayMode.Virtual &&
                            other.lastPackage.equals(openPackage, ignoreCase = true)
                    }
            }
            session.lastActivityMs = nowMs()
            updateUiLocked(session) {
                copy(
                    phase = OverlayPhase.Acting,
                    thought = openLabel.ifBlank { thought },
                    currentPackage = openPackage ?: currentPackage,
                    currentAppLabel = openLabel.takeIf { !app.isNullOrBlank() } ?: currentAppLabel,
                    screenContext = "",
                    actionKind = DeviceActionKind.Opening,
                    actionTarget = safeOpenTarget,
                )
            }
        }

        val result =
            try {
                backend.open(session.mode, app, url, session.displayId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                restoreProcessing(session)
                return errorReply("action_failed", t.message ?: "open failed")
            }

        val step =
            synchronized(stateLock) {
                session.steps++
                session.lastSwipeKey = null
                session.lastActivityMs = nowMs()
                if (result.ok && openPackage != null) {
                    session.lastPackage = openPackage
                }
                updateUiLocked(session) {
                    copy(
                        step = session.steps,
                        currentPackage = if (result.ok && openPackage != null) openPackage else currentPackage,
                        phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                    )
                }
                session.steps
            }
        return actionReply(
            result = result,
            sessionId = session.id,
            step = step,
            maxSteps = session.maxSteps,
            warning = if (packageConflict) "package_active_on_another_virtual_display" else null,
        )
    }

    private suspend fun runIfNotPaused(
        session: ActiveSession,
        block: suspend () -> SessionReply,
    ): SessionReply {
        val existingWait =
            synchronized(stateLock) {
                if (!isLiveLocked(session)) return stoppedByUserReply()
                session.pendingWait
            }
        if (existingWait != null) {
            return waitingUserReply(session.id, existingWait.waitId, existingWait.reason)
        }
        val pausedWait =
            synchronized(stateLock) {
                if (!isLiveLocked(session)) return stoppedByUserReply()
                if (!session.paused) {
                    null
                } else {
                    val wait =
                        PendingWait(
                            waitId = nextWaitIdLocked(session),
                            reason = WaitReason.Paused,
                            createdAtMs = nowMs(),
                            onResumedExecute = block,
                        )
                    session.pendingWait = wait
                    session.lastActivityMs = nowMs()
                    updateUiLocked(session) {
                        copy(
                            paused = true,
                            phase = OverlayPhase.Manual,
                        )
                    }
                    wait
                }
            }
        return if (pausedWait != null) {
            awaitWaitSlice(session, pausedWait)
        } else {
            block()
        }
    }

    private suspend fun awaitApproval(
        session: ActiveSession,
        label: String,
        onApproved: suspend () -> SessionReply,
    ): SessionReply {
        val pending =
            synchronized(stateLock) {
                if (!isLiveLocked(session)) return stoppedByUserReply()
                session.pendingWait?.let { existing ->
                    return waitingUserReply(session.id, existing.waitId, existing.reason)
                }
                val wait =
                    PendingWait(
                        waitId = nextWaitIdLocked(session),
                        reason = WaitReason.Approval,
                        createdAtMs = nowMs(),
                        onApprovedExecute = onApproved,
                    )
                session.pendingWait = wait
                session.lastActivityMs = nowMs()
                updateUiLocked(session) {
                    copy(
                        phase = OverlayPhase.AwaitingUser,
                        pendingApproval =
                            PendingApproval(
                                waitId = wait.waitId,
                                label = label,
                                appPackage = session.lastPackage,
                                isVirtual = session.mode == DisplayMode.Virtual,
                            ),
                        pendingQuestion = null,
                    )
                }
                wait
            }
        if (session.mode == DisplayMode.Virtual) {
            backend.setDisplayKeepAwake(session.displayId, false)
        }
        return awaitWaitSlice(session, pending)
    }

    private suspend fun awaitWaitSlice(
        session: ActiveSession,
        pending: PendingWait,
    ): SessionReply {
        val initialResolved: WaitResolution? =
            synchronized(stateLock) {
                if (pending.consumed) {
                    return errorReply("wait_already_resolved", "wait '${pending.waitId}' has already been resolved")
                }
                if (pending.activeWaiter) {
                    return errorReply("wait_already_in_progress", "wait '${pending.waitId}' already has an active waiter")
                }
                pending.activeWaiter = true
                pending.resolvedValue
            }

        val effectiveTimeoutMs =
            if (session.mode == DisplayMode.Virtual && backend.isScreenLocked()) {
                timings.lockedWaitTimeoutMs
            } else {
                timings.approvalTimeoutMs
            }

        try {
            if (initialResolved == null) {
                val elapsed = (nowMs() - pending.createdAtMs).coerceAtLeast(0L)
                val remainingTotal = (effectiveTimeoutMs - elapsed).coerceAtLeast(0L)
                if (remainingTotal > 0L) {
                    val sliceMs = minOf(timings.longPollMs, remainingTotal)
                    withTimeoutOrNull(sliceMs) { pending.deferred.await() }
                }
            }
        } finally {
            synchronized(stateLock) {
                pending.activeWaiter = false
            }
        }

        val resolution: WaitResolution =
            synchronized(stateLock) {
                if (pending.consumed) {
                    return errorReply("wait_already_resolved", "wait '${pending.waitId}' has already been resolved")
                }
                val resolved = pending.resolvedValue
                if (resolved != null) {
                    pending.consumed = true
                    if (session.pendingWait === pending) {
                        session.pendingWait = null
                    }
                    session.lastActivityMs = nowMs()
                    resolved
                } else {
                    val expired = (nowMs() - pending.createdAtMs).coerceAtLeast(0L) >= effectiveTimeoutMs
                    if (expired) {
                        pending.consumed = true
                        if (session.pendingWait === pending) {
                            session.pendingWait = null
                        }
                        session.lastActivityMs = nowMs()
                        updateUiLocked(session) {
                            copy(
                                pendingApproval = null,
                                pendingQuestion = null,
                                phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                            )
                        }
                        return errorReply("approval_timeout", "user did not respond within timeout")
                    }
                    session.lastActivityMs = nowMs()
                    return waitingUserReply(session.id, pending.waitId, pending.reason)
                }
            }

        return when (resolution) {
            WaitResolution.StoppedByUser -> {
                synchronized(stateLock) {
                    if (terminatedOutcomes[session.id]?.waitId == pending.waitId) {
                        terminatedOutcomes.remove(session.id)
                    }
                }
                stoppedByUserReply()
            }
            WaitResolution.HandedOffToUser -> {
                val evacuate = session.mode == DisplayMode.Virtual
                synchronized(stateLock) {
                    if (terminatedOutcomes[session.id]?.waitId == pending.waitId) {
                        terminatedOutcomes.remove(session.id)
                    }
                }
                withContext(NonCancellable) {
                    drainPendingTeardowns()
                }
                handedOffReply(session.id, evacuated = evacuate)
            }
            is WaitResolution.Approval -> {
                when (resolution.outcome) {
                    ApprovalOutcome.Allow -> {
                        synchronized(stateLock) {
                            updateUiLocked(session) {
                                copy(
                                    pendingApproval = null,
                                    phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                                )
                            }
                        }
                        pending.onApprovedExecute?.invoke()
                            ?: errorReply("action_failed", "missing approved action")
                    }
                    ApprovalOutcome.Deny -> {
                        synchronized(stateLock) {
                            updateUiLocked(session) {
                                copy(
                                    pendingApproval = null,
                                    phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                                )
                            }
                        }
                        val payload =
                            JSONObject()
                                .put("status", "approval_denied")
                                .put("session_id", session.id)
                        SessionReply(ok = true, jsonPayload = payload.toString())
                    }
                    ApprovalOutcome.HandOffToMain -> {
                        val evacuate = session.mode == DisplayMode.Virtual
                        synchronized(stateLock) {
                            if (terminatedOutcomes[session.id]?.waitId == pending.waitId) {
                                terminatedOutcomes.remove(session.id)
                            }
                        }
                        withContext(NonCancellable) {
                            drainPendingTeardowns()
                        }
                        handedOffReply(session.id, evacuated = evacuate)
                    }
                }
            }
            is WaitResolution.Answer -> {
                synchronized(stateLock) {
                    updateUiLocked(session) {
                        copy(
                            pendingQuestion = null,
                            phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing,
                        )
                    }
                }
                val payload =
                    if (resolution.answer != null) {
                        JSONObject()
                            .put("status", "ok")
                            .put("session_id", session.id)
                            .put("answered", true)
                            .put("answer", resolution.answer)
                    } else {
                        JSONObject()
                            .put("status", "question_dismissed")
                            .put("session_id", session.id)
                            .put("answered", false)
                    }
                SessionReply(ok = true, jsonPayload = payload.toString())
            }
            WaitResolution.Resumed -> {
                synchronized(stateLock) {
                    updateUiLocked(session) {
                        copy(
                            paused = false,
                            phase = OverlayPhase.Processing,
                        )
                    }
                }
                pending.onResumedExecute?.invoke()
                    ?: SessionReply(
                        ok = true,
                        jsonPayload =
                            JSONObject()
                                .put("status", "resumed")
                                .put("session_id", session.id)
                                .toString(),
                    )
            }
        }
    }

    private fun completeWaitLocked(
        pending: PendingWait,
        resolution: WaitResolution,
    ): Boolean {
        if (pending.consumed || pending.resolvedValue != null) return false
        pending.resolvedValue = resolution
        pending.deferred.complete(resolution)
        return true
    }

    private fun resolveTypeGuard(
        session: ActiveSession,
        index: Int?,
    ): GuardResult {
        if (index != null) {
            return SensitiveActionGuard.checkType(index = index, text = "", nodes = session.lastNodes)
        }
        val editableIndex = session.lastNodes.entries.firstOrNull { it.value.editable }?.key
        val focusedLabel = session.lastFocusedInput?.takeIf { it.isNotBlank() && it != "•••" }.orEmpty()
        return SensitiveActionGuard.checkType(index = editableIndex, text = focusedLabel, nodes = session.lastNodes)
    }

    private fun isLiveLocked(session: ActiveSession): Boolean =
        !session.stopping && sessions[session.id] === session

    private fun resolveTargetSessionLocked(sessionId: String?): ActiveSession? {
        if (!sessionId.isNullOrBlank()) {
            return sessions[sessionId]?.takeIf { !it.stopping }
        }
        focusedSessionId?.let { id ->
            sessions[id]?.takeIf { !it.stopping }?.let { return it }
        }
        return sessions.values.lastOrNull { !it.stopping }
    }

    private fun recordTerminatedOutcomeLocked(outcome: TerminatedWaitOutcome) {
        terminatedOutcomes[outcome.sessionId] = outcome
        while (terminatedOutcomes.size > MAX_TERMINATED_OUTCOMES) {
            val oldest = terminatedOutcomes.keys.firstOrNull() ?: break
            terminatedOutcomes.remove(oldest)
        }
    }

    private fun recordUserStoppedSessionLocked(sessionId: String) {
        userStoppedSessionIds.add(sessionId)
        while (userStoppedSessionIds.size > MAX_USER_STOPPED_SESSIONS) {
            val oldest = userStoppedSessionIds.firstOrNull() ?: break
            userStoppedSessionIds.remove(oldest)
        }
    }

    private fun recordUserStoppedClientPidLocked(
        clientPid: String,
        stoppedAtMs: Long,
    ) {
        if (clientPid.isBlank()) return
        userStoppedClientPids[clientPid] = stoppedAtMs
        while (userStoppedClientPids.size > MAX_USER_STOPPED_SESSIONS) {
            val oldest = userStoppedClientPids.keys.firstOrNull() ?: break
            userStoppedClientPids.remove(oldest)
        }
    }

    private fun lookupSession(sessionId: String): SessionLookup =
        synchronized(stateLock) {
            val current = sessions[sessionId]
            when {
                current != null && !current.stopping -> {
                    current.lastActivityMs = nowMs()
                    SessionLookup.Live(current)
                }
                sessionId in userStoppedSessionIds -> SessionLookup.StoppedByUser
                else -> SessionLookup.Unknown
            }
        }

    private fun detachForStopLocked(
        session: ActiveSession,
        evacuate: Boolean,
        recordWaitOutcome: Boolean = true,
        waitResolution: WaitResolution = WaitResolution.StoppedByUser,
        terminatedReply: SessionReply = stoppedByUserReply(),
    ): ActiveSession {
        session.uiState =
            session.uiState.copy(
                phase = OverlayPhase.Exit,
                paused = false,
                heldForChat = false,
                heldQuestion = "",
                pendingApproval = null,
                pendingQuestion = null,
            )
        val wasOnlySession = sessions.size == 1 && sessions[session.id] === session
        if (wasOnlySession && session.mode == DisplayMode.Main) {
            publishExitForLastSessionLocked(session)
        }
        sessions.remove(session.id)
        if (focusedSessionId == session.id) {
            focusedSessionId = null
        }
        session.stopping = true
        session.watchdogJob?.cancel()
        val pending = session.pendingWait
        session.pendingWait = null
        if (pending != null) {
            if (recordWaitOutcome) {
                recordTerminatedOutcomeLocked(
                    TerminatedWaitOutcome(
                        sessionId = session.id,
                        waitId = pending.waitId,
                        reply = terminatedReply,
                    ),
                )
            }
            completeWaitLocked(pending, waitResolution)
        }
        if (!wasOnlySession || session.mode != DisplayMode.Main) {
            publishUiLocked()
        }
        enqueueTeardownLocked(session, evacuate)
        return session
    }

    private fun publishExitForLastSessionLocked(session: ActiveSession) {
        val exiting = session.uiState.copy(palette = settings.overlayPalette, paletteVersion = paletteVersion)
        _sessionsState.value =
            DeviceControlUiState(
                sessions = listOf(exiting),
                focusedSessionId = session.id,
                palette = settings.overlayPalette,
                paletteVersion = paletteVersion,
            )
        _uiState.value = exiting
    }

    private fun publishUiLocked() {
        val activeList =
            sessions.values
                .filter { !it.stopping }
                .map { it.uiState.copy(palette = settings.overlayPalette, paletteVersion = paletteVersion) }
        if (activeList.isEmpty()) {
            focusedSessionId = null
            val empty =
                DeviceControlUiState(
                    sessions = emptyList(),
                    focusedSessionId = null,
                    palette = settings.overlayPalette,
                    paletteVersion = paletteVersion,
                )
            _sessionsState.value = empty
            _uiState.value = empty.focused
            return
        }
        val validFocus = focusedSessionId?.takeIf { id -> activeList.any { it.sessionId == id } }
        focusedSessionId =
            validFocus
                ?: activeList.firstOrNull { it.pendingApproval != null || it.pendingQuestion != null || it.heldForChat }?.sessionId
                ?: activeList.last().sessionId
        val nextState =
            DeviceControlUiState(
                sessions = activeList,
                focusedSessionId = focusedSessionId,
                palette = settings.overlayPalette,
                paletteVersion = paletteVersion,
            )
        _sessionsState.value = nextState
        _uiState.value = nextState.focused
    }

    private fun enqueueTeardownLocked(
        session: ActiveSession,
        evacuate: Boolean,
    ) {
        if (!session.teardownEnqueued && !session.tornDown) {
            session.teardownEnqueued = true
            pendingTeardowns.addLast(session to evacuate)
        }
    }

    private fun launchDrainPendingTeardowns() {
        scope.launch(Dispatchers.IO) {
            withContext(NonCancellable) {
                drainPendingTeardowns()
            }
        }
    }

    private suspend fun drainPendingTeardowns() {
        lifecycleMutex.withLock {
            drainPendingTeardownsLocked()
        }
    }

    private suspend fun drainPendingTeardownsLocked() {
        withContext(NonCancellable) {
            while (true) {
                val next = synchronized(stateLock) { pendingTeardowns.removeFirstOrNull() } ?: break
                teardownSessionLocked(next.first, evacuate = next.second)
            }
        }
    }

    private suspend fun teardownSessionLocked(
        session: ActiveSession,
        evacuate: Boolean,
    ) {
        val shouldRun =
            synchronized(stateLock) {
                if (session.tornDown) {
                    false
                } else {
                    session.tornDown = true
                    session.stopping = true
                    session.watchdogJob?.cancel()
                    true
                }
            }
        if (!shouldRun) return

        withContext(NonCancellable) {
            try {
                runCatching { backend.teardown(session.id, session.mode, evacuate, session.displayId) }
            } finally {
                synchronized(stateLock) {
                    sessions.remove(session.id)
                    publishUiLocked()
                }
                if (session.mode == DisplayMode.Main) {
                    runCatching { onMainSessionEnd() }
                }
                runCatching { onSessionEnd() }
            }
        }
    }

    private fun scheduleWatchdogLocked(session: ActiveSession) {
        session.watchdogJob?.cancel()
        val sessionId = session.id
        val expectedGen = session.generation
        val idleLimitMs = if (session.heldForChat) timings.heldIdleTimeoutMs else timings.idleTimeoutMs
        if (idleLimitMs <= 0L) return
        session.watchdogJob =
            scope.launch {
                while (isActive) {
                    val waitMs = computeWatchdogWaitMs(sessionId, expectedGen) ?: break
                    if (waitMs > 0L) {
                        delay(waitMs)
                    }
                    val expired = detachIfIdleExpired(sessionId, expectedGen)
                    if (expired) {
                        withContext(NonCancellable) {
                            drainPendingTeardowns()
                        }
                        break
                    }
                }
            }
    }

    private fun computeWatchdogWaitMs(
        sessionId: String,
        expectedGen: Long,
    ): Long? =
        synchronized(stateLock) {
            val current = sessions[sessionId]
            if (current == null || current.generation != expectedGen || current.stopping) {
                null
            } else {
                val limit = if (current.heldForChat) timings.heldIdleTimeoutMs else timings.idleTimeoutMs
                if (limit <= 0L) {
                    null
                } else {
                    val elapsed = (nowMs() - current.lastActivityMs).coerceAtLeast(0L)
                    (limit - elapsed).coerceAtLeast(1L)
                }
            }
        }

    private fun detachIfIdleExpired(
        sessionId: String,
        expectedGen: Long,
    ): Boolean =
        synchronized(stateLock) {
            val current = sessions[sessionId]
            if (current == null || current.generation != expectedGen || current.stopping) {
                false
            } else {
                val limit = if (current.heldForChat) timings.heldIdleTimeoutMs else timings.idleTimeoutMs
                if (limit <= 0L) {
                    false
                } else {
                    val elapsed = (nowMs() - current.lastActivityMs).coerceAtLeast(0L)
                    if (elapsed >= limit) {
                        detachForStopLocked(current, evacuate = false)
                        true
                    } else {
                        false
                    }
                }
            }
        }

    private fun restoreProcessing(session: ActiveSession) {
        synchronized(stateLock) {
            updateUiLocked(session) {
                copy(phase = if (session.paused) OverlayPhase.Manual else OverlayPhase.Processing)
            }
        }
    }

    private fun updateUiLocked(
        session: ActiveSession,
        transform: DeviceSessionUiState.() -> DeviceSessionUiState,
    ) {
        if (sessions[session.id] === session) {
            val updated = session.uiState.transform()
            session.uiState = updated
            if (updated.pendingApproval != null || updated.pendingQuestion != null || updated.heldForChat) {
                focusedSessionId = session.id
            }
            publishUiLocked()
        }
    }

    private fun nextWaitIdLocked(session: ActiveSession): String = "w-${session.generation}-${++session.waitSeq}"

    private fun actionReply(
        result: ActResult,
        sessionId: String,
        step: Int,
        maxSteps: Int,
        escalatedScroll: Boolean? = null,
        warning: String? = null,
        swipesPerformed: Int? = null,
    ): SessionReply {
        val payload =
            JSONObject()
                .put("status", if (result.ok) "ok" else "action_failed")
                .put("session_id", sessionId)
                .put("summary", result.summary)
                .put("step", step)
                .put("max_steps", maxSteps)
        if (escalatedScroll != null) {
            payload.put("escalated_scroll", escalatedScroll)
        }
        if (swipesPerformed != null) {
            payload.put("swipes_performed", swipesPerformed)
        }
        if (!warning.isNullOrBlank()) {
            payload.put("warning", warning)
        }
        return SessionReply(ok = result.ok, jsonPayload = payload.toString())
    }

    private fun waitingUserReply(
        sessionId: String,
        waitId: String,
        reason: WaitReason,
    ): SessionReply =
        SessionReply(
            ok = true,
            jsonPayload =
                JSONObject()
                    .put("status", "waiting_user")
                    .put("session_id", sessionId)
                    .put("wait_id", waitId)
                    .put("reason", reason.wireName)
                    .toString(),
        )

    private fun handedOffReply(
        sessionId: String,
        evacuated: Boolean,
    ): SessionReply =
        SessionReply(
            ok = true,
            jsonPayload =
                JSONObject()
                    .put("status", "handed_off_to_user")
                    .put("evacuated", evacuated)
                    .put("session_id", sessionId)
                    .toString(),
        )

    private fun unknownSessionReply(): SessionReply =
        errorReply("unknown_session", "unknown or expired session_id")

    private fun stoppedByUserReply(): SessionReply =
        errorReply("stopped_by_user", "session stopped by user")

    private fun maxStepsReply(maxSteps: Int): SessionReply =
        errorReply("max_steps_reached", "maximum steps ($maxSteps) reached")

    private fun errorReply(
        status: String,
        detail: String,
    ): SessionReply =
        SessionReply(
            ok = false,
            jsonPayload =
                JSONObject()
                    .put("status", status)
                    .put("error", detail)
                    .toString(),
        )

    private fun DisplayMode.wireName(): String =
        when (this) {
            DisplayMode.Virtual -> "virtual"
            DisplayMode.Main -> "main"
            DisplayMode.Auto -> "auto"
        }

    private sealed interface SessionLookup {
        data class Live(
            val session: ActiveSession,
        ) : SessionLookup

        data object StoppedByUser : SessionLookup

        data object Unknown : SessionLookup
    }

    private sealed interface ModeResolution {
        data class Selected(
            val mode: DisplayMode,
        ) : ModeResolution

        data class Error(
            val status: String,
            val detail: String,
        ) : ModeResolution
    }

    private sealed interface WaitResolution {
        data class Approval(
            val outcome: ApprovalOutcome,
        ) : WaitResolution

        data class Answer(
            val answer: String?,
        ) : WaitResolution

        data object Resumed : WaitResolution

        data object StoppedByUser : WaitResolution

        data object HandedOffToUser : WaitResolution
    }

    private enum class WaitReason(
        val wireName: String,
    ) {
        Approval("approval"),
        Question("question"),
        Paused("paused"),
    }

    private class PendingWait(
        val waitId: String,
        val reason: WaitReason,
        val createdAtMs: Long,
        val deferred: CompletableDeferred<WaitResolution> = CompletableDeferred(),
        val onApprovedExecute: (suspend () -> SessionReply)? = null,
        val onResumedExecute: (suspend () -> SessionReply)? = null,
        var activeWaiter: Boolean = false,
        var consumed: Boolean = false,
        var resolvedValue: WaitResolution? = null,
    )

    private data class TerminatedWaitOutcome(
        val sessionId: String,
        val waitId: String,
        val reply: SessionReply,
    )

    private data class ObserveDelta(
        val screenChanged: Boolean,
        val lumaDelta: Int,
        val stuckCount: Int,
        val userIntervened: Boolean,
        val steps: Int,
    )

    private data class TapSnapshot(
        val nodes: Map<Int, UiNode>,
        val scale: Float,
        val blindTree: Boolean,
        val screenArea: Long,
        val paymentClickedSinceObserve: Boolean,
    )

    private data class ActSnapshot(
        val nodes: Map<Int, UiNode>,
        val scale: Float,
        val screenWidth: Int,
        val screenHeight: Int,
    )

    private data class SwipeSnapshot(
        val nodes: Map<Int, UiNode>,
        val scale: Float,
        val screenWidth: Int,
        val screenHeight: Int,
        val lastSwipeKey: String?,
        val paymentClickedSinceObserve: Boolean,
    )

    private class ActiveSession(
        val id: String,
        val generation: Long,
        var clientPid: String,
        var goal: String,
        val mode: DisplayMode,
        val displayId: Int?,
        val maxSteps: Int,
        var screenWidth: Int,
        var screenHeight: Int,
        var lastScale: Float,
        var lastActivityMs: Long,
        var uiState: DeviceSessionUiState,
        var steps: Int = 0,
        var obsSeq: Int = 0,
        var waitSeq: Int = 0,
        var indicatorSeq: Int = 0,
        var paused: Boolean = false,
        var pausedForUnlock: Boolean = false,
        var heldForChat: Boolean = false,
        var heldQuestion: String = "",
        var currentAppLabel: String = "",
        var userIntervened: Boolean = false,
        var paymentClickedSinceObserve: Boolean = false,
        var prevTreeHash: String? = null,
        var prevLuma: LumaSignature? = null,
        var stuckCount: Int = 0,
        var lastSwipeKey: String? = null,
        var lastNodes: Map<Int, UiNode> = emptyMap(),
        var lastBlindTree: Boolean = true,
        var hasObserved: Boolean = false,
        var lastPackage: String = "",
        var lastFocusedInput: String? = null,
        var pendingWait: PendingWait? = null,
        var watchdogJob: Job? = null,
        var stopping: Boolean = false,
        var teardownEnqueued: Boolean = false,
        var tornDown: Boolean = false,
    ) {
        fun screenArea(): Long = screenWidth.toLong() * screenHeight.toLong()
    }

    companion object {
        const val LONG_POLL_MS = 25_000L
        const val APPROVAL_TIMEOUT_MS = 180_000L
        const val LOCKED_WAIT_TIMEOUT_MS = 600_000L
        const val IDLE_TIMEOUT_MS = 180_000L
        private const val LOCKED_SECURE_PROMPT = "unlock phone to continue protected screen"
        private const val LOCKED_AUTH_PROMPT = "unlock phone to confirm authentication"
        const val HELD_IDLE_TIMEOUT_MS = 600_000L
        const val STALE_RECLAIM_MS = 30_000L
        const val USER_STOP_BLOCK_MS = 15_000L
        const val STUCK_THRESHOLD = 3
        const val MAX_INSTALLED_APPS = 40
        const val LUMA_CHANGE_THRESHOLD = 5
        const val MIN_API_LEVEL = 30
        const val VIRTUAL_MIN_API_LEVEL = 33
        const val DEFAULT_SCREEN_WIDTH = 1080
        const val DEFAULT_SCREEN_HEIGHT = 2400
        const val MAX_VIRTUAL_DISPLAYS = MAX_VIRTUAL_SESSIONS
        const val REPEAT_SWIPE_GAP_MS = 280L
        const val MAX_SWIPE_COUNT = 5
        private const val MAX_TERMINATED_OUTCOMES = 8
        private const val MAX_USER_STOPPED_SESSIONS = 16
    }
}
