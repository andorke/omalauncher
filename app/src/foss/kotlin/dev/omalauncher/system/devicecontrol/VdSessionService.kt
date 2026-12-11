package dev.omalauncher.system.devicecontrol

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Icon
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.omalauncher.MainActivity
import dev.omalauncher.R
import dev.omalauncher.system.declares
import dev.omalauncher.system.devicecontrol.virtualscreen.DisplaySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

internal interface VdSessionBridge {
    val state: StateFlow<DeviceSessionUiState>
    val sessionsState: StateFlow<DeviceControlUiState>
        get() = MutableStateFlow(DeviceControlUiState()).asStateFlow()
    val bubbleHiddenInShade: StateFlow<Boolean>
        get() = MutableStateFlow(true).asStateFlow()
    val screenLocked: StateFlow<Boolean>
        get() = MutableStateFlow(false).asStateFlow()
    val frames: StateFlow<Bitmap?>

    fun framesFlow(sessionId: String? = null): StateFlow<Bitmap?> = frames

    fun displaySpec(): DisplaySpec?

    fun displaySpec(sessionId: String? = null): DisplaySpec? = displaySpec()

    fun onPause()

    fun onPause(sessionId: String?) {
        onPause()
    }

    fun onResume()

    fun onResume(sessionId: String?) {
        onResume()
    }

    fun onStop()

    fun onStop(sessionId: String?) {
        onStop()
    }

    fun onStopAll() {
        onStop()
    }

    suspend fun handOffToMainAndAwait()

    suspend fun handOffToMainAndAwait(sessionId: String?) {
        handOffToMainAndAwait()
    }

    fun onApproval(outcome: ApprovalOutcome)

    fun onApproval(
        outcome: ApprovalOutcome,
        sessionId: String?,
    ) {
        onApproval(outcome)
    }

    fun onAnswer(answer: String?)

    fun onAnswer(
        answer: String?,
        sessionId: String?,
    ) {
        onAnswer(answer)
    }

    fun focusSession(sessionId: String) {}

    fun showBubble() {}

    suspend fun manualTap(
        x: Int,
        y: Int,
    ): Boolean

    suspend fun manualTap(
        sessionId: String?,
        x: Int,
        y: Int,
    ): Boolean = manualTap(x, y)

    suspend fun manualSwipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ): Boolean

    suspend fun manualSwipe(
        sessionId: String?,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ): Boolean = manualSwipe(x1, y1, x2, y2, durationMs)

    suspend fun manualPasteText(text: String): Boolean

    suspend fun manualPasteText(
        sessionId: String?,
        text: String,
    ): Boolean = manualPasteText(text)

    suspend fun manualKey(keyCode: Int): Boolean

    suspend fun manualKey(
        sessionId: String?,
        keyCode: Int,
    ): Boolean = manualKey(keyCode)

    fun setViewerVisible(visible: Boolean)

    fun openChat()

    fun themeAccentRgb(): FloatArray

    fun onLockedSafetyPause(reason: String) {}

    fun refreshLockedBackgroundPower(activePackages: List<String>) {}

    fun requestHandoffAfterUnlock(sessionId: String? = null) {}
}

internal object VdSessionBridgeHolder {
    private val ref = AtomicReference<VdSessionBridge?>(null)

    val current: VdSessionBridge?
        get() = ref.get()

    fun set(bridge: VdSessionBridge) {
        ref.set(bridge)
    }

    fun clear(bridge: VdSessionBridge) {
        ref.compareAndSet(bridge, null)
    }
}

enum class VdNotificationKind {
    Inactive,
    Idle,
    Step,
    Paused,
    WaitingInChat,
    Approval,
    Question,
}

data class VdNotificationPlan(
    val active: Boolean,
    val kind: VdNotificationKind,
    val sessionId: String = "",
    val activeCount: Int = 1,
    val otherApps: List<String> = emptyList(),
    val step: Int = 0,
    val maxSteps: Int = 20,
    val goal: String = "",
    val thought: String = "",
    val currentPackage: String = "",
    val currentAppLabel: String = "",
    val screenContext: String = "",
    val actionKind: DeviceActionKind = DeviceActionKind.Starting,
    val actionTarget: String = "",
    val heldQuestion: String = "",
    val palette: OverlayPalette = OverlayPalette.Aurora,
    val paletteVersion: Int = 0,
    val approval: PendingApproval? = null,
    val question: PendingQuestion? = null,
    val alertWaitId: String? = null,
    val screenLocked: Boolean = false,
)

enum class LockedPowerGuardDecision {
    Allow,
    HardCapExceeded,
    ThermalSevere,
    BatteryCritical,
}

object LockedSessionPowerPolicy {
    fun isActivelyExecuting(state: DeviceSessionUiState): Boolean =
        state.active &&
            state.mode == DisplayMode.Virtual &&
            !state.paused &&
            !state.heldForChat &&
            state.pendingApproval == null &&
            state.pendingQuestion == null &&
            (
                state.phase == OverlayPhase.Invocation ||
                    state.phase == OverlayPhase.Processing ||
                    state.phase == OverlayPhase.Acting
            )

    fun shouldHoldCpuWakeLock(
        ui: DeviceControlUiState,
        screenLocked: Boolean,
    ): Boolean = screenLocked && ui.virtualSessions.any(::isActivelyExecuting)

    fun activeTargetPackages(ui: DeviceControlUiState): List<String> =
        ui.virtualSessions
            .filter(::isActivelyExecuting)
            .mapNotNull { it.currentPackage.trim().takeIf { pkg -> pkg.isNotEmpty() } }
            .distinct()

    fun progressFingerprint(ui: DeviceControlUiState): String =
        ui.virtualSessions
            .filter(::isActivelyExecuting)
            .joinToString("|") { s ->
                "${s.sessionId}:${s.step}:${s.currentPackage}:${s.screenContext}:${s.actionKind}:${s.actionTarget}"
            }
}

class LockedPowerGuardTracker(
    private val hardCapMs: Long = DEFAULT_HARD_CAP_MS,
    private val minBatteryPct: Int = DEFAULT_MIN_BATTERY_PCT,
    private val clockMs: () -> Long = { SystemClock.uptimeMillis() },
) {
    private var lastProgressAtMs: Long = 0L
    private var lastFingerprint: String = ""

    fun reset() {
        lastProgressAtMs = 0L
        lastFingerprint = ""
    }

    fun evaluate(
        holdingWakeLock: Boolean,
        fingerprint: String,
        thermalStatus: Int,
        batteryPct: Int?,
        charging: Boolean,
    ): LockedPowerGuardDecision {
        if (!holdingWakeLock) {
            reset()
            return LockedPowerGuardDecision.Allow
        }
        if (thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
            return LockedPowerGuardDecision.ThermalSevere
        }
        if (batteryPct != null && batteryPct in 0..minBatteryPct && !charging) {
            return LockedPowerGuardDecision.BatteryCritical
        }
        val now = clockMs()
        if (lastProgressAtMs == 0L || fingerprint != lastFingerprint) {
            lastProgressAtMs = now
            lastFingerprint = fingerprint
            return LockedPowerGuardDecision.Allow
        }
        if ((now - lastProgressAtMs) >= hardCapMs) {
            return LockedPowerGuardDecision.HardCapExceeded
        }
        return LockedPowerGuardDecision.Allow
    }

    companion object {
        const val DEFAULT_HARD_CAP_MS = 15L * 60_000L
        const val DEFAULT_MIN_BATTERY_PCT = 5
    }
}

data class VdProgressSegment(
    val weight: Int,
    val colorArgb: Int,
)

data class VdProgressSpec(
    val indeterminate: Boolean,
    val progress: Int,
    val maxProgress: Int,
    val accentArgb: Int,
    val shortCriticalText: String,
    val segments: List<VdProgressSegment>,
    val milestonePositions: List<Int>,
    val milestoneColors: List<Int>,
)

object VdProgressModel {
    const val SEGMENT_COUNT = 8
    const val SEGMENT_WEIGHT = 10
    const val TOTAL_WEIGHT = SEGMENT_COUNT * SEGMENT_WEIGHT
    private const val MIN_VISIBLE_PROGRESS = 4

    private val AURORA_STOPS =
        intArrayOf(
            0xFF4D8EFF.toInt(),
            0xFF6376FF.toInt(),
            0xFF7C5CFF.toInt(),
            0xFFA855F7.toInt(),
            0xFFC850FF.toInt(),
            0xFF818CF8.toInt(),
            0xFF38BDF8.toInt(),
            0xFF22D3EE.toInt(),
        )

    private val AMBER_STOPS =
        intArrayOf(
            0xFFD97706.toInt(),
            0xFFE58609.toInt(),
            0xFFF59E0B.toInt(),
            0xFFF7AC14.toInt(),
            0xFFFBBF24.toInt(),
            0xFFF59E0B.toInt(),
            0xFFFBBF24.toInt(),
            0xFFFDE047.toInt(),
        )

    private val PAUSED_STOPS =
        intArrayOf(
            0xFF059669.toInt(),
            0xFF0D9488.toInt(),
            0xFF10B981.toInt(),
            0xFF22C55E.toInt(),
            0xFF34D399.toInt(),
            0xFF2DD4BF.toInt(),
            0xFF34D399.toInt(),
            0xFF6EE7B7.toInt(),
        )

    fun build(
        plan: VdNotificationPlan,
        themeAccentRgb: FloatArray,
    ): VdProgressSpec {
        val safeMax = plan.maxSteps.coerceAtLeast(1)
        val safeStep = plan.step.coerceIn(0, safeMax)
        val indeterminate =
            safeStep <= 0 &&
                (plan.kind == VdNotificationKind.Idle || plan.kind == VdNotificationKind.Step)
        val progress =
            when {
                indeterminate -> 0
                safeStep <= 0 && plan.kind == VdNotificationKind.WaitingInChat -> WAITING_MIN_PROGRESS
                safeStep <= 0 -> MIN_VISIBLE_PROGRESS
                else ->
                    ((safeStep.toFloat() / safeMax.toFloat()) * TOTAL_WEIGHT)
                        .roundToInt()
                        .coerceIn(MIN_VISIBLE_PROGRESS, TOTAL_WEIGHT)
            }
        val colors =
            when (plan.kind) {
                VdNotificationKind.Approval,
                VdNotificationKind.Question,
                VdNotificationKind.WaitingInChat,
                -> AMBER_STOPS
                VdNotificationKind.Paused -> PAUSED_STOPS
                else ->
                    if (plan.palette == OverlayPalette.Theme) {
                        buildThemeStops(themeAccentRgb)
                    } else {
                        AURORA_STOPS
                    }
            }
        val segments = List(SEGMENT_COUNT) { i -> VdProgressSegment(SEGMENT_WEIGHT, colors[i]) }
        val milestonePositions = listOf(20, 40, 60)
        val milestoneColors = listOf(colors[1], colors[4], colors[6])
        val accentArgb =
            when (plan.kind) {
                VdNotificationKind.Approval,
                VdNotificationKind.Question,
                VdNotificationKind.WaitingInChat,
                -> 0xFFF59E0B.toInt()
                VdNotificationKind.Paused -> 0xFF10B981.toInt()
                else -> colors[0]
            }
        val shortCriticalText = formatShortChip(plan.kind, plan.activeCount)
        return VdProgressSpec(
            indeterminate = indeterminate,
            progress = progress,
            maxProgress = TOTAL_WEIGHT,
            accentArgb = accentArgb,
            shortCriticalText = shortCriticalText,
            segments = segments,
            milestonePositions = milestonePositions,
            milestoneColors = milestoneColors,
        )
    }

    private fun formatShortChip(
        kind: VdNotificationKind,
        activeCount: Int,
    ): String =
        when (kind) {
            VdNotificationKind.Approval,
            VdNotificationKind.Question,
            -> "!"
            VdNotificationKind.WaitingInChat -> "?"
            VdNotificationKind.Paused -> "⏸"
            VdNotificationKind.Step,
            VdNotificationKind.Idle,
            VdNotificationKind.Inactive,
            -> if (activeCount > 1) "${activeCount}×" else "✦"
        }

    private const val WAITING_MIN_PROGRESS = 12

    private fun buildThemeStops(rgb: FloatArray): IntArray {
        val r = (rgb.getOrElse(0) { 0.52f }.coerceIn(0f, 1f) * 255f).roundToInt()
        val g = (rgb.getOrElse(1) { 0.81f }.coerceIn(0f, 1f) * 255f).roundToInt()
        val b = (rgb.getOrElse(2) { 0.82f }.coerceIn(0f, 1f) * 255f).roundToInt()
        val deepR = (r * 0.65f).roundToInt().coerceIn(0, 255)
        val deepG = (g * 0.65f).roundToInt().coerceIn(0, 255)
        val deepB = (b * 0.78f).roundToInt().coerceIn(0, 255)
        val brightR = (r + (255 - r) * 0.35f).roundToInt().coerceIn(0, 255)
        val brightG = (g + (255 - g) * 0.35f).roundToInt().coerceIn(0, 255)
        val brightB = (b + (255 - b) * 0.35f).roundToInt().coerceIn(0, 255)
        return IntArray(SEGMENT_COUNT) { i ->
            val t = i.toFloat() / (SEGMENT_COUNT - 1).toFloat()
            val cr =
                if (t < 0.5f) {
                    lerpInt(deepR, r, t * 2f)
                } else {
                    lerpInt(r, brightR, (t - 0.5f) * 2f)
                }
            val cg =
                if (t < 0.5f) {
                    lerpInt(deepG, g, t * 2f)
                } else {
                    lerpInt(g, brightG, (t - 0.5f) * 2f)
                }
            val cb =
                if (t < 0.5f) {
                    lerpInt(deepB, b, t * 2f)
                } else {
                    lerpInt(b, brightB, (t - 0.5f) * 2f)
                }
            (0xFF shl 24) or (cr shl 16) or (cg shl 8) or cb
        }
    }

    private fun lerpInt(
        a: Int,
        b: Int,
        t: Float,
    ): Int = (a + (b - a) * t).roundToInt().coerceIn(0, 255)
}

object VdNotificationPlanner {
    fun plan(
        ui: DeviceControlUiState,
        bubbleHiddenInShade: Boolean,
        overlayAvailable: Boolean = true,
        screenLocked: Boolean = false,
    ): VdNotificationPlan {
        val virtuals = ui.virtualSessions
        if (virtuals.isEmpty()) {
            return VdNotificationPlan(active = false, kind = VdNotificationKind.Inactive)
        }
        val primary =
            virtuals.firstOrNull { it.pendingApproval != null || it.pendingQuestion != null || it.heldForChat }
                ?: virtuals.firstOrNull { it.sessionId == ui.focusedSessionId }
                ?: virtuals.last()
        if (!screenLocked && !bubbleHiddenInShade && overlayAvailable) {
            return VdNotificationPlan(active = false, kind = VdNotificationKind.Inactive)
        }
        val others =
            virtuals
                .filter { it.sessionId != primary.sessionId }
                .mapNotNull { it.currentAppLabel.trim().ifEmpty { it.goal.trim().take(20) }.takeIf { s -> s.isNotEmpty() } }
        return plan(primary).copy(
            sessionId = primary.sessionId,
            activeCount = virtuals.size,
            otherApps = others,
            screenLocked = screenLocked,
        )
    }

    fun plan(state: DeviceSessionUiState): VdNotificationPlan {
        val running =
            state.active &&
                state.mode == DisplayMode.Virtual &&
                state.phase != OverlayPhase.Idle &&
                state.phase != OverlayPhase.Exit
        if (!running) {
            return VdNotificationPlan(active = false, kind = VdNotificationKind.Inactive)
        }
        val maxSteps = state.maxSteps.coerceAtLeast(1)
        val approval = state.pendingApproval
        if (approval != null) {
            return VdNotificationPlan(
                active = true,
                kind = VdNotificationKind.Approval,
                sessionId = state.sessionId,
                step = state.step,
                maxSteps = maxSteps,
                goal = state.goal,
                thought = state.thought,
                currentPackage = state.currentPackage,
                currentAppLabel = state.currentAppLabel,
                screenContext = state.screenContext,
                actionKind = state.actionKind,
                actionTarget = state.actionTarget,
                palette = state.palette,
                paletteVersion = state.paletteVersion,
                approval = approval,
                alertWaitId = approval.waitId,
            )
        }
        val question = state.pendingQuestion
        if (question != null) {
            return VdNotificationPlan(
                active = true,
                kind = VdNotificationKind.Question,
                sessionId = state.sessionId,
                step = state.step,
                maxSteps = maxSteps,
                goal = state.goal,
                thought = state.thought,
                currentPackage = state.currentPackage,
                currentAppLabel = state.currentAppLabel,
                screenContext = state.screenContext,
                actionKind = state.actionKind,
                actionTarget = state.actionTarget,
                palette = state.palette,
                paletteVersion = state.paletteVersion,
                question = question,
                alertWaitId = question.waitId,
            )
        }
        if (state.heldForChat) {
            return VdNotificationPlan(
                active = true,
                kind = VdNotificationKind.WaitingInChat,
                sessionId = state.sessionId,
                step = state.step,
                maxSteps = maxSteps,
                goal = state.goal,
                thought = state.thought,
                currentPackage = state.currentPackage,
                currentAppLabel = state.currentAppLabel,
                screenContext = state.screenContext,
                actionKind = state.actionKind,
                actionTarget = state.actionTarget,
                heldQuestion = state.heldQuestion,
                palette = state.palette,
                paletteVersion = state.paletteVersion,
            )
        }
        if (state.paused || state.phase == OverlayPhase.Manual) {
            return VdNotificationPlan(
                active = true,
                kind = VdNotificationKind.Paused,
                sessionId = state.sessionId,
                step = state.step,
                maxSteps = maxSteps,
                goal = state.goal,
                thought = state.thought,
                currentPackage = state.currentPackage,
                currentAppLabel = state.currentAppLabel,
                screenContext = state.screenContext,
                actionKind = state.actionKind,
                actionTarget = state.actionTarget,
                palette = state.palette,
                paletteVersion = state.paletteVersion,
            )
        }
        if (state.step > 0) {
            return VdNotificationPlan(
                active = true,
                kind = VdNotificationKind.Step,
                sessionId = state.sessionId,
                step = state.step,
                maxSteps = maxSteps,
                goal = state.goal,
                thought = state.thought,
                currentPackage = state.currentPackage,
                currentAppLabel = state.currentAppLabel,
                screenContext = state.screenContext,
                actionKind = state.actionKind,
                actionTarget = state.actionTarget,
                palette = state.palette,
                paletteVersion = state.paletteVersion,
            )
        }
        return VdNotificationPlan(
            active = true,
            kind = VdNotificationKind.Idle,
            sessionId = state.sessionId,
            step = 0,
            maxSteps = maxSteps,
            goal = state.goal,
            thought = state.thought,
            currentPackage = state.currentPackage,
            currentAppLabel = state.currentAppLabel,
            screenContext = state.screenContext,
            actionKind = state.actionKind,
            actionTarget = state.actionTarget,
            palette = state.palette,
            paletteVersion = state.paletteVersion,
        )
    }
}

internal data class VdNotificationOps(
    val notifyProgress: Boolean,
    val notifyAlert: Boolean,
    val cancelAlert: Boolean,
)

internal class VdNotificationSync {
    private var lastPlan: VdNotificationPlan? = null
    private var lastAlertWaitId: String? = null

    fun seedForeground(plan: VdNotificationPlan): VdNotificationOps {
        lastPlan = plan
        val waitId = plan.alertWaitId
        return if (waitId != null && waitId != lastAlertWaitId) {
            lastAlertWaitId = waitId
            VdNotificationOps(notifyProgress = false, notifyAlert = true, cancelAlert = false)
        } else {
            VdNotificationOps(notifyProgress = false, notifyAlert = false, cancelAlert = false)
        }
    }

    fun onPlan(plan: VdNotificationPlan): VdNotificationOps {
        val progressChanged = plan != lastPlan
        if (progressChanged) {
            lastPlan = plan
        }
        val waitId = plan.alertWaitId
        return if (waitId != null) {
            val alertChanged = waitId != lastAlertWaitId
            if (alertChanged) {
                lastAlertWaitId = waitId
            }
            VdNotificationOps(notifyProgress = progressChanged, notifyAlert = alertChanged, cancelAlert = false)
        } else {
            val hadAlert = lastAlertWaitId != null
            lastAlertWaitId = null
            VdNotificationOps(notifyProgress = progressChanged, notifyAlert = false, cancelAlert = hadAlert)
        }
    }

    fun reset(): Boolean {
        lastPlan = null
        val hadAlert = lastAlertWaitId != null
        lastAlertWaitId = null
        return hadAlert
    }
}

internal class VdPendingStopGuard {
    var wanted: Boolean = false
        private set
    var pending: Int = 0
        private set

    fun requestStart(): Boolean {
        wanted = true
        return true
    }

    fun recordForegroundStarted() {
        pending++
    }

    fun requestStop(): Boolean {
        wanted = false
        return pending == 0
    }

    fun onStartCommandConsumed(): Boolean {
        pending = (pending - 1).coerceAtLeast(0)
        return !wanted && pending == 0
    }

    fun onStopAction(): Boolean {
        wanted = false
        return pending == 0
    }

    fun canStopNow(): Boolean = pending == 0
}

class VdSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watchJob: Job? = null
    private val notificationSync = VdNotificationSync()
    private val powerGuard = LockedPowerGuardTracker()
    private var cpuWakeLock: PowerManager.WakeLock? = null
    @Volatile
    private var currentThermalStatus: Int = PowerManager.THERMAL_STATUS_NONE
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private var sessionStartedAtMs: Long = 0L
    private var cachedLargeIconKey: String? = null
    private var cachedLargeIcon: Icon? = null

    override fun onCreate() {
        super.onCreate()
        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            currentThermalStatus = runCatching { pm.currentThermalStatus }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
            val listener =
                PowerManager.OnThermalStatusChangedListener { status ->
                    currentThermalStatus = status
                    if (status >= PowerManager.THERMAL_STATUS_SEVERE) {
                        VdSessionBridgeHolder.current?.let { b ->
                            syncLockedPower(b, b.sessionsState.value, isDeviceLocked() || b.screenLocked.value)
                        }
                    }
                }
            if (runCatching { pm.addThermalStatusListener(listener); true }.getOrDefault(false)) {
                thermalListener = listener
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun getResources(): Resources = application?.resources ?: super.getResources()

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val action = intent?.action
        val isControlAction =
            action == ACTION_STOP ||
                action == ACTION_TOGGLE_PAUSE ||
                action == ACTION_HANDOFF ||
                action == ACTION_SHOW_ORB
        val nm = getSystemService(NotificationManager::class.java)
        if (nm == null) {
            if (!isControlAction) {
                stopGuard.onStartCommandConsumed()
            }
            stopSelf()
            return START_NOT_STICKY
        }
        ensureChannels(nm)

        if (action == ACTION_SHOW_ORB) {
            val shouldStop = stopGuard.onStopAction()
            VdSessionBridgeHolder.current?.showBubble()
            notificationSync.reset()
            nm.cancel(NOTIFICATION_ID_ALERT)
            if (shouldStop) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (action == ACTION_STOP) {
            val shouldStop = stopGuard.onStopAction()
            VdSessionBridgeHolder.current?.onStopAll()
            notificationSync.reset()
            nm.cancel(NOTIFICATION_ID_ALERT)
            if (shouldStop) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (action == ACTION_TOGGLE_PAUSE) {
            val bridge = VdSessionBridgeHolder.current
            if (bridge != null) {
                val state = bridge.state.value
                if (state.paused || state.phase == OverlayPhase.Manual) {
                    bridge.onResume()
                } else {
                    bridge.onPause()
                }
            }
            return START_NOT_STICKY
        }
        if (action == ACTION_HANDOFF) {
            val bridge = VdSessionBridgeHolder.current
            if (bridge != null) {
                if (isDeviceLocked()) {
                    bridge.requestHandoffAfterUnlock()
                } else {
                    scope.launch {
                        runCatching { bridge.handOffToMainAndAwait() }
                    }
                }
            }
            return START_NOT_STICKY
        }

        val bridge = VdSessionBridgeHolder.current
        val initialLocked = isDeviceLocked() || (bridge?.screenLocked?.value == true)
        val initialPlan =
            bridge?.let { b ->
                VdNotificationPlanner.plan(
                    ui = b.sessionsState.value,
                    bubbleHiddenInShade = b.bubbleHiddenInShade.value,
                    overlayAvailable = dev.omalauncher.system.PhoneControlService.current.get() != null,
                    screenLocked = initialLocked,
                )
            } ?: VdNotificationPlan(active = false, kind = VdNotificationKind.Inactive)
        if (sessionStartedAtMs == 0L) {
            sessionStartedAtMs = System.currentTimeMillis()
        }

        if (!startForegroundCompat(buildProgressNotification(initialPlan))) {
            stopGuard.onStartCommandConsumed()
            stopSelf()
            return START_NOT_STICKY
        }

        val shouldStopAfterConsume = stopGuard.onStartCommandConsumed()
        if (shouldStopAfterConsume || !stopGuard.wanted || bridge == null || !initialPlan.active) {
            releaseCpuWakeLock()
            powerGuard.reset()
            if (notificationSync.reset()) {
                nm.cancel(NOTIFICATION_ID_ALERT)
            }
            if (stopGuard.canStopNow()) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        syncLockedPower(bridge, bridge.sessionsState.value, initialLocked)
        applyOps(nm, initialPlan, notificationSync.seedForeground(initialPlan))
        if (watchJob == null) {
            watchJob =
                scope.launch {
                    combine(bridge.sessionsState, bridge.bubbleHiddenInShade, bridge.screenLocked) { ui, hidden, lockedFlow ->
                        val locked = lockedFlow || isDeviceLocked()
                        Triple(
                            ui,
                            locked,
                            VdNotificationPlanner.plan(
                                ui = ui,
                                bubbleHiddenInShade = hidden,
                                overlayAvailable = dev.omalauncher.system.PhoneControlService.current.get() != null,
                                screenLocked = locked,
                            ),
                        )
                    }.collect { (ui, locked, plan) ->
                        syncLockedPower(bridge, ui, locked)
                        if (!plan.active) {
                            sessionStartedAtMs = 0L
                            releaseCpuWakeLock()
                            powerGuard.reset()
                            if (notificationSync.reset()) {
                                nm.cancel(NOTIFICATION_ID_ALERT)
                            }
                            if (stopGuard.canStopNow()) {
                                ServiceCompat.stopForeground(this@VdSessionService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                                stopSelf()
                            }
                        } else {
                            applyOps(nm, plan, notificationSync.onPlan(plan))
                        }
                    }
                }
        }
        return START_NOT_STICKY
    }

    private fun syncLockedPower(
        bridge: VdSessionBridge,
        ui: DeviceControlUiState,
        locked: Boolean,
    ) {
        val wantHold = LockedSessionPowerPolicy.shouldHoldCpuWakeLock(ui, locked)
        if (!wantHold) {
            releaseCpuWakeLock()
            powerGuard.reset()
            return
        }
        val bm = getSystemService(BatteryManager::class.java)
        val batteryPct =
            runCatching { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }
                .getOrNull()
                ?.takeIf { it in 0..100 }
        val charging = runCatching { bm?.isCharging == true }.getOrDefault(false)
        val decision =
            powerGuard.evaluate(
                holdingWakeLock = true,
                fingerprint = LockedSessionPowerPolicy.progressFingerprint(ui),
                thermalStatus = currentThermalStatus,
                batteryPct = batteryPct,
                charging = charging,
            )
        if (decision != LockedPowerGuardDecision.Allow) {
            releaseCpuWakeLock()
            powerGuard.reset()
            bridge.onLockedSafetyPause(decision.name)
            return
        }
        acquireCpuWakeLockLease()
        bridge.refreshLockedBackgroundPower(LockedSessionPowerPolicy.activeTargetPackages(ui))
    }

    private fun acquireCpuWakeLockLease() {
        if (!declares(Manifest.permission.WAKE_LOCK)) return
        val wl =
            cpuWakeLock ?: run {
                val pm = getSystemService(PowerManager::class.java) ?: return
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, CPU_WAKELOCK_TAG).apply {
                    setReferenceCounted(false)
                    cpuWakeLock = this
                }
            }
        runCatching { wl.acquire(STEP_WAKE_LEASE_MS) }
    }

    private fun releaseCpuWakeLock() {
        val wl = cpuWakeLock ?: return
        runCatching {
            if (wl.isHeld) {
                wl.release()
            }
        }
    }

    private fun isDeviceLocked(): Boolean =
        runCatching {
            val km = getSystemService(android.app.KeyguardManager::class.java)
            km?.isKeyguardLocked == true
        }.getOrDefault(false)

    override fun onDestroy() {
        watchJob?.cancel()
        watchJob = null
        releaseCpuWakeLock()
        cpuWakeLock = null
        powerGuard.reset()
        val listener = thermalListener
        thermalListener = null
        if (listener != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { getSystemService(PowerManager::class.java)?.removeThermalStatusListener(listener) }
        }
        notificationSync.reset()
        cachedLargeIconKey = null
        cachedLargeIcon = null
        scope.cancel()
        getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID_ALERT)
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        val type =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID_PROGRESS, notification, type)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
    }

    private fun applyOps(
        nm: NotificationManager,
        plan: VdNotificationPlan,
        ops: VdNotificationOps,
    ) {
        if (ops.notifyProgress) {
            nm.notify(NOTIFICATION_ID_PROGRESS, buildProgressNotification(plan))
        }
        if (ops.notifyAlert) {
            nm.notify(NOTIFICATION_ID_ALERT, buildAlertNotification(plan))
        } else if (ops.cancelAlert) {
            nm.cancel(NOTIFICATION_ID_ALERT)
        }
    }

    private fun ensureChannels(nm: NotificationManager) {
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_PROGRESS) }
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_PROGRESS_V1) }
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_ALERTS) }
        val progressChannel =
            NotificationChannel(
                CHANNEL_PROGRESS,
                getString(R.string.device_control_channel_ongoing),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = getString(R.string.device_control_channel_ongoing_desc)
                setSound(null, null)
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 18L)
                enableLights(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        val alertChannel =
            NotificationChannel(
                CHANNEL_ALERTS,
                getString(R.string.device_control_channel_alert),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = getString(R.string.device_control_channel_alert_desc)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        nm.createNotificationChannel(progressChannel)
        nm.createNotificationChannel(alertChannel)
    }

    private fun buildProgressNotification(plan: VdNotificationPlan): Notification {
        val accentRgb =
            runCatching { VdSessionBridgeHolder.current?.themeAccentRgb() }
                .getOrNull()
                ?: floatArrayOf(0.52f, 0.81f, 0.82f)
        val model = VdProgressModel.build(plan, accentRgb)
        val locationTitle = formatLocationTitle(plan)
        val title =
            when (plan.kind) {
                VdNotificationKind.Approval -> getString(R.string.device_control_notif_needs_confirmation)
                VdNotificationKind.Question -> getString(R.string.device_control_notif_needs_reply)
                VdNotificationKind.WaitingInChat -> getString(R.string.device_control_notif_waiting_chat)
                else ->
                    if (plan.activeCount > 1) {
                        getString(R.string.device_control_notif_multi_title, plan.activeCount)
                    } else {
                        locationTitle.ifEmpty {
                            plan.goal.trim().ifEmpty { getString(R.string.device_control_notif_title_idle) }
                        }
                    }
            }
        val text = formatProgressContentText(plan)
        val subText = getString(R.string.device_control_viewer_title)
        val watchIntent = VdViewerActivity.pendingIntent(this)
        val chatIntent = openChatPendingIntent(this)
        val showOrbIntent = showOrbPendingIntent(this)
        val togglePauseIntent = togglePausePendingIntent(this)
        val stopIntent = stopPendingIntent(this)
        val contentIntent = if (plan.kind == VdNotificationKind.WaitingInChat) chatIntent else watchIntent
        val startedAt = sessionStartedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val builder =
            Notification
                .Builder(this, CHANNEL_PROGRESS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setSubText(subText)
                .setColor(model.accentArgb)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setWhen(startedAt)
                .setUsesChronometer(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_PROGRESS)
        resolveLargeIcon(plan.currentPackage, model.accentArgb)?.let(builder::setLargeIcon)
        when (plan.kind) {
            VdNotificationKind.WaitingInChat -> {
                builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_notif_open_chat), chatIntent).build())
                if (!plan.screenLocked) {
                    builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_notif_show_orb), showOrbIntent).build())
                }
                builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_stop), stopIntent).build())
            }
            VdNotificationKind.Approval -> {
                builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_notif_watch), watchIntent).build())
                if (!plan.screenLocked) {
                    builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_notif_show_orb), showOrbIntent).build())
                }
                builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_stop), stopIntent).build())
            }
            VdNotificationKind.Paused -> {
                builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_resume), togglePauseIntent).build())
                if (!plan.screenLocked) {
                    builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_notif_show_orb), showOrbIntent).build())
                }
                builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_stop), stopIntent).build())
            }
            else -> {
                if (!plan.screenLocked) {
                    builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_notif_show_orb), showOrbIntent).build())
                }
                builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_pause), togglePauseIntent).build())
                builder.addAction(Notification.Action.Builder(null, getString(R.string.device_control_stop), stopIntent).build())
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        if (!text.isNullOrBlank()) {
            builder.setContentText(text)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            buildLiveUpdateNotification(builder, plan.kind, model)
        } else {
            builder.setProgress(plan.maxSteps.coerceAtLeast(1), plan.step.coerceAtLeast(0), model.indeterminate)
            builder.build()
        }
    }

    private fun formatLocationTitle(plan: VdNotificationPlan): String {
        val app = plan.currentAppLabel.trim()
        val ctx = plan.screenContext.trim()
        return when {
            app.isNotEmpty() && ctx.isNotEmpty() && !ctx.equals(app, ignoreCase = true) -> "$app · $ctx"
            app.isNotEmpty() -> app
            ctx.isNotEmpty() -> ctx
            else -> ""
        }
    }

    private fun formatProgressContentText(plan: VdNotificationPlan): String {
        val detail =
            when (plan.kind) {
                VdNotificationKind.Paused -> getString(R.string.device_control_notif_paused)
                VdNotificationKind.Approval -> formatApprovalSummary(plan.approval)
                VdNotificationKind.Question -> plan.question?.question.orEmpty()
                VdNotificationKind.WaitingInChat ->
                    plan.heldQuestion.trim().ifEmpty { getString(R.string.device_control_notif_waiting_chat_desc) }
                VdNotificationKind.Step,
                VdNotificationKind.Idle,
                VdNotificationKind.Inactive,
                -> formatActionLine(plan.actionKind, plan.actionTarget)
            }
        if (plan.activeCount > 1) {
            val primaryLoc = formatLocationTitle(plan)
            val combined = (listOf(primaryLoc) + plan.otherApps).filter { it.isNotBlank() }.distinct()
            if (combined.isNotEmpty()) {
                return combined.joinToString(" · ")
            }
        }
        return detail
    }

    private fun formatActionLine(
        kind: DeviceActionKind,
        target: String,
    ): String =
        dev.omalauncher.system.devicecontrol.overlay.DeviceActionFormatter.formatActionOnly(
            context = this,
            kind = kind,
            target = target,
        )

    private fun resolveLargeIcon(
        packageName: String,
        accentArgb: Int,
    ): Icon? {
        val cleanPkg = packageName.trim()
        val key = if (cleanPkg.isNotEmpty()) "pkg:$cleanPkg" else "badge:$accentArgb"
        if (cachedLargeIconKey == key && cachedLargeIcon != null) {
            return cachedLargeIcon
        }
        val sizePx = (48f * resources.displayMetrics.density).roundToInt().coerceIn(72, 160)
        val bitmap =
            runCatching {
                if (cleanPkg.isNotEmpty()) {
                    renderAppSquircleBitmap(cleanPkg, sizePx)
                } else {
                    null
                }
            }.getOrNull() ?: renderDefaultBadgeBitmap(sizePx, accentArgb)
        val icon = Icon.createWithBitmap(bitmap)
        cachedLargeIconKey = key
        cachedLargeIcon = icon
        return icon
    }

    private fun renderAppSquircleBitmap(
        packageName: String,
        sizePx: Int,
    ): Bitmap? {
        val drawable = runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull() ?: return null
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val rect = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
        val radius = sizePx * 0.28f
        val clipPath = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
        val save = canvas.save()
        canvas.clipPath(clipPath)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        canvas.restoreToCount(save)
        val borderPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (sizePx * 0.03f).coerceAtLeast(1.5f)
                color = Color.argb(64, 255, 255, 255)
            }
        val inset = borderPaint.strokeWidth * 0.5f
        canvas.drawRoundRect(
            RectF(inset, inset, sizePx - inset, sizePx - inset),
            radius,
            radius,
            borderPaint,
        )
        return bmp
    }

    private fun renderDefaultBadgeBitmap(
        sizePx: Int,
        accentArgb: Int,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val s = sizePx.toFloat()
        val rect = RectF(0f, 0f, s, s)
        val radius = s * 0.28f
        val bgPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    LinearGradient(
                        0f,
                        0f,
                        s,
                        s,
                        intArrayOf(0xFF131B33.toInt(), 0xFF1D2A4E.toInt(), accentArgb),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP,
                    )
            }
        canvas.drawRoundRect(rect, radius, radius, bgPaint)

        val cx = s * 0.5f
        val cy = s * 0.5f
        val r = s * 0.30f
        val inner = r * 0.28f
        val star =
            Path().apply {
                moveTo(cx, cy - r)
                quadTo(cx + inner * 0.35f, cy - inner * 0.35f, cx + r, cy)
                quadTo(cx + inner * 0.35f, cy + inner * 0.35f, cx, cy + r)
                quadTo(cx - inner * 0.35f, cy + inner * 0.35f, cx - r, cy)
                quadTo(cx - inner * 0.35f, cy - inner * 0.35f, cx, cy - r)
                close()
            }
        val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawPath(star, starPaint)

        val borderPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (s * 0.03f).coerceAtLeast(1.5f)
                color = Color.argb(95, 190, 220, 255)
            }
        val inset = borderPaint.strokeWidth * 0.5f
        canvas.drawRoundRect(RectF(inset, inset, s - inset, s - inset), radius, radius, borderPaint)
        return bmp
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun buildLiveUpdateNotification(
        builder: Notification.Builder,
        kind: VdNotificationKind,
        model: VdProgressSpec,
    ): Notification {
        val trackerRes =
            when (kind) {
                VdNotificationKind.Paused -> R.drawable.ic_vd_tracker_paused
                VdNotificationKind.WaitingInChat,
                VdNotificationKind.Approval,
                VdNotificationKind.Question,
                -> R.drawable.ic_vd_tracker_waiting
                else -> R.drawable.ic_vd_tracker
            }
        val style =
            Notification.ProgressStyle()
                .setStyledByProgress(true)
                .setProgressSegments(
                    model.segments.map { seg ->
                        Notification.ProgressStyle.Segment(seg.weight).setColor(seg.colorArgb)
                    },
                )
                .setProgressPoints(
                    model.milestonePositions.zip(model.milestoneColors).map { (pos, color) ->
                        Notification.ProgressStyle.Point(pos).setColor(color)
                    },
                )
                .setProgressStartIcon(Icon.createWithResource(this, R.drawable.ic_vd_start))
                .setProgressTrackerIcon(Icon.createWithResource(this, trackerRes))
                .setProgressEndIcon(Icon.createWithResource(this, R.drawable.ic_vd_end))
        if (model.indeterminate) {
            style.setProgressIndeterminate(true)
        } else {
            style.setProgress(model.progress)
        }
        builder.setStyle(style)
        builder.setShortCriticalText(model.shortCriticalText)
        if (Build.VERSION.SDK_INT >= 37) {
            builder.setRequestPromotedOngoing(true)
        } else {
            builder.addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING_KEY, true) })
        }
        val notification = builder.build()
        if (Build.VERSION.SDK_INT < 37) {
            notification.flags = notification.flags or Notification.FLAG_PROMOTED_ONGOING
        }
        return notification
    }

    private fun buildAlertNotification(plan: VdNotificationPlan): Notification {
        val title =
            when (plan.kind) {
                VdNotificationKind.Approval -> getString(R.string.device_control_notif_needs_confirmation)
                VdNotificationKind.Question -> getString(R.string.device_control_notif_needs_reply)
                else -> getString(R.string.device_control_notif_title_idle)
            }
        val body =
            when (plan.kind) {
                VdNotificationKind.Approval -> formatApprovalSummary(plan.approval)
                VdNotificationKind.Question -> plan.question?.question.orEmpty()
                else -> ""
            }
        val watchIntent = VdViewerActivity.pendingIntent(this)
        val stopIntent = stopPendingIntent(this)
        val builder =
            Notification
                .Builder(this, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentIntent(watchIntent)
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_REMINDER)
                .addAction(Notification.Action.Builder(null, getString(R.string.device_control_notif_watch), watchIntent).build())
                .addAction(Notification.Action.Builder(null, getString(R.string.device_control_stop), stopIntent).build())
        if (body.isNotBlank()) {
            builder.setContentText(body)
            builder.setStyle(Notification.BigTextStyle().bigText(body))
        }
        return builder.build()
    }

    private fun formatApprovalSummary(approval: PendingApproval?): String {
        if (approval == null) return ""
        return if (approval.appPackage.isNotBlank()) {
            getString(R.string.device_control_confirm_action_in_app, approval.label, approval.appPackage)
        } else {
            getString(R.string.device_control_confirm_action, approval.label)
        }
    }

    companion object {
        const val CHANNEL_PROGRESS = "vd_session_live_progress_v2"
        private const val LEGACY_CHANNEL_PROGRESS = "vd_session_progress"
        private const val LEGACY_CHANNEL_PROGRESS_V1 = "vd_session_live_progress"
        private const val LEGACY_CHANNEL_ALERTS = "vd_session_alerts"
        const val CHANNEL_ALERTS = "vd_session_alerts_v2"
        private const val CPU_WAKELOCK_TAG = "omalauncher:vd_session_cpu"
        private const val STEP_WAKE_LEASE_MS = 180_000L
        private const val EXTRA_REQUEST_PROMOTED_ONGOING_KEY = "android.requestPromotedOngoing"
        private const val NOTIFICATION_ID_PROGRESS = 1001
        private const val NOTIFICATION_ID_ALERT = 1002
        private const val ACTION_STOP = "dev.omalauncher.action.VD_SESSION_STOP"
        private const val ACTION_TOGGLE_PAUSE = "dev.omalauncher.action.VD_SESSION_TOGGLE_PAUSE"
        private const val ACTION_HANDOFF = "dev.omalauncher.action.VD_SESSION_HANDOFF"
        private const val ACTION_SHOW_ORB = "dev.omalauncher.action.VD_SESSION_SHOW_ORB"
        private const val STOP_REQUEST_CODE = 1003
        private const val TOGGLE_PAUSE_REQUEST_CODE = 1005
        private const val HANDOFF_REQUEST_CODE = 1006
        private const val OPEN_CHAT_REQUEST_CODE = 1007
        private const val SHOW_ORB_REQUEST_CODE = 1008

        private val mainHandler = Handler(Looper.getMainLooper())
        private val stopGuard = VdPendingStopGuard()

        fun set(
            context: Context,
            on: Boolean,
        ) {
            val appContext = context.applicationContext ?: context
            if (Looper.myLooper() == Looper.getMainLooper()) {
                applySetOnMain(appContext, on)
            } else {
                mainHandler.post { applySetOnMain(appContext, on) }
            }
        }

        private fun applySetOnMain(
            context: Context,
            on: Boolean,
        ) {
            val intent = Intent(context, VdSessionService::class.java)
            if (on) {
                stopGuard.requestStart()
                val started =
                    runCatching {
                        ContextCompat.startForegroundService(context, intent)
                        true
                    }.getOrDefault(false)
                if (started) {
                    stopGuard.recordForegroundStarted()
                }
            } else if (stopGuard.requestStop()) {
                runCatching { context.stopService(intent) }
            }
        }

        private fun stopPendingIntent(context: Context): PendingIntent {
            val intent =
                Intent(context, VdSessionService::class.java).apply {
                    action = ACTION_STOP
                }
            return PendingIntent.getService(
                context,
                STOP_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun togglePausePendingIntent(context: Context): PendingIntent {
            val intent =
                Intent(context, VdSessionService::class.java).apply {
                    action = ACTION_TOGGLE_PAUSE
                }
            return PendingIntent.getService(
                context,
                TOGGLE_PAUSE_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun showOrbPendingIntent(context: Context): PendingIntent {
            val intent =
                Intent(context, VdSessionService::class.java).apply {
                    action = ACTION_SHOW_ORB
                }
            return PendingIntent.getService(
                context,
                SHOW_ORB_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun openChatPendingIntent(context: Context): PendingIntent {
            val intent =
                Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            return PendingIntent.getActivity(
                context,
                OPEN_CHAT_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
