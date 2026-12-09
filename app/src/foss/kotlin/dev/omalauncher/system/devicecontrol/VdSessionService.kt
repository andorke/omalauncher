package dev.omalauncher.system.devicecontrol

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
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.virtualscreen.DisplaySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

internal interface VdSessionBridge {
    val state: StateFlow<DeviceSessionUiState>
    val frames: StateFlow<Bitmap?>

    fun displaySpec(): DisplaySpec?

    fun onPause()

    fun onResume()

    fun onStop()

    suspend fun handOffToMainAndAwait()

    fun onApproval(outcome: ApprovalOutcome)

    fun onAnswer(answer: String?)

    suspend fun manualTap(
        x: Int,
        y: Int,
    ): Boolean

    suspend fun manualSwipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ): Boolean

    suspend fun manualPasteText(text: String): Boolean

    suspend fun manualKey(keyCode: Int): Boolean

    fun themeAccentRgb(): FloatArray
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
    Approval,
    Question,
}

data class VdNotificationPlan(
    val active: Boolean,
    val kind: VdNotificationKind,
    val step: Int = 0,
    val maxSteps: Int = 20,
    val goal: String = "",
    val thought: String = "",
    val palette: OverlayPalette = OverlayPalette.Aurora,
    val paletteVersion: Int = 0,
    val approval: PendingApproval? = null,
    val question: PendingQuestion? = null,
    val alertWaitId: String? = null,
)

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
                -> 0xFFF59E0B.toInt()
                VdNotificationKind.Paused -> 0xFF10B981.toInt()
                else -> colors[0]
            }
        val shortCriticalText = formatShortChip(plan.kind, safeStep, safeMax)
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
        step: Int,
        maxSteps: Int,
    ): String {
        val ratio = "$step/$maxSteps"
        return when (kind) {
            VdNotificationKind.Approval,
            VdNotificationKind.Question,
            -> if (ratio.length <= 5) "! $ratio" else "!"
            VdNotificationKind.Paused -> if (ratio.length <= 5) "⏸ $ratio" else "⏸"
            VdNotificationKind.Step -> if (ratio.length <= 7) ratio else "$step"
            VdNotificationKind.Idle,
            VdNotificationKind.Inactive,
            -> "VD"
        }
    }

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
                step = state.step,
                maxSteps = maxSteps,
                goal = state.goal,
                thought = state.thought,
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
                step = state.step,
                maxSteps = maxSteps,
                goal = state.goal,
                thought = state.thought,
                palette = state.palette,
                paletteVersion = state.paletteVersion,
                question = question,
                alertWaitId = question.waitId,
            )
        }
        if (state.paused || state.phase == OverlayPhase.Manual) {
            return VdNotificationPlan(
                active = true,
                kind = VdNotificationKind.Paused,
                step = state.step,
                maxSteps = maxSteps,
                goal = state.goal,
                thought = state.thought,
                palette = state.palette,
                paletteVersion = state.paletteVersion,
            )
        }
        if (state.step > 0) {
            return VdNotificationPlan(
                active = true,
                kind = VdNotificationKind.Step,
                step = state.step,
                maxSteps = maxSteps,
                goal = state.goal,
                thought = state.thought,
                palette = state.palette,
                paletteVersion = state.paletteVersion,
            )
        }
        return VdNotificationPlan(
            active = true,
            kind = VdNotificationKind.Idle,
            step = 0,
            maxSteps = maxSteps,
            goal = state.goal,
            thought = state.thought,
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
    private var sessionStartedAtMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun getResources(): Resources = application?.resources ?: super.getResources()

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm == null) {
            if (intent?.action != ACTION_STOP) {
                stopGuard.onStartCommandConsumed()
            }
            stopSelf()
            return START_NOT_STICKY
        }
        ensureChannels(nm)

        if (intent?.action == ACTION_STOP) {
            val shouldStop = stopGuard.onStopAction()
            VdSessionBridgeHolder.current?.onStop()
            notificationSync.reset()
            nm.cancel(NOTIFICATION_ID_ALERT)
            if (shouldStop) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        val bridge = VdSessionBridgeHolder.current
        val initialPlan =
            bridge?.state?.value?.let(VdNotificationPlanner::plan)
                ?: VdNotificationPlan(active = false, kind = VdNotificationKind.Inactive)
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
            if (notificationSync.reset()) {
                nm.cancel(NOTIFICATION_ID_ALERT)
            }
            if (stopGuard.canStopNow()) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        applyOps(nm, initialPlan, notificationSync.seedForeground(initialPlan))
        if (watchJob == null) {
            watchJob =
                scope.launch {
                    bridge.state.collect { state ->
                        val plan = VdNotificationPlanner.plan(state)
                        if (!plan.active) {
                            sessionStartedAtMs = 0L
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

    override fun onDestroy() {
        watchJob?.cancel()
        watchJob = null
        notificationSync.reset()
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
        val progressChannel =
            NotificationChannel(
                CHANNEL_PROGRESS,
                getString(R.string.device_control_channel_ongoing),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = getString(R.string.device_control_channel_ongoing_desc)
                setSound(null, null)
                enableVibration(false)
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
        val title =
            when (plan.kind) {
                VdNotificationKind.Approval -> getString(R.string.device_control_notif_needs_confirmation)
                VdNotificationKind.Question -> getString(R.string.device_control_notif_needs_reply)
                else ->
                    plan.goal.trim().ifEmpty {
                        if (plan.step > 0) {
                            getString(R.string.device_control_notif_title, plan.step)
                        } else {
                            getString(R.string.device_control_notif_title_idle)
                        }
                    }
            }
        val text =
            when (plan.kind) {
                VdNotificationKind.Paused -> getString(R.string.device_control_notif_paused)
                VdNotificationKind.Approval -> formatApprovalSummary(plan.approval)
                VdNotificationKind.Question -> plan.question?.question
                VdNotificationKind.Step ->
                    plan.thought.trim().ifEmpty {
                        getString(R.string.device_control_notif_title, plan.step)
                    }
                VdNotificationKind.Idle,
                VdNotificationKind.Inactive,
                -> plan.thought.trim().ifEmpty { getString(R.string.device_control_waiting_frame) }
            }
        val subText = getString(R.string.device_control_step_of, plan.step.coerceAtLeast(0), plan.maxSteps.coerceAtLeast(1))
        val watchIntent = VdViewerActivity.pendingIntent(this)
        val stopIntent = stopPendingIntent(this)
        val startedAt = sessionStartedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val builder =
            Notification
                .Builder(this, CHANNEL_PROGRESS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setSubText(subText)
                .setColor(model.accentArgb)
                .setContentIntent(watchIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setWhen(startedAt)
                .setUsesChronometer(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .addAction(Notification.Action.Builder(null, getString(R.string.device_control_notif_watch), watchIntent).build())
                .addAction(Notification.Action.Builder(null, getString(R.string.device_control_stop), stopIntent).build())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        if (!text.isNullOrBlank()) {
            builder.setContentText(text)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            buildLiveUpdateNotification(builder, model)
        } else {
            builder.setProgress(plan.maxSteps.coerceAtLeast(1), plan.step.coerceAtLeast(0), model.indeterminate)
            builder.build()
        }
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun buildLiveUpdateNotification(
        builder: Notification.Builder,
        model: VdProgressSpec,
    ): Notification {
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
                .setProgressTrackerIcon(Icon.createWithResource(this, R.drawable.ic_vd_tracker))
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
        const val CHANNEL_PROGRESS = "vd_session_live_progress"
        private const val LEGACY_CHANNEL_PROGRESS = "vd_session_progress"
        const val CHANNEL_ALERTS = "vd_session_alerts"
        private const val EXTRA_REQUEST_PROMOTED_ONGOING_KEY = "android.requestPromotedOngoing"
        private const val NOTIFICATION_ID_PROGRESS = 1001
        private const val NOTIFICATION_ID_ALERT = 1002
        private const val ACTION_STOP = "dev.omalauncher.action.VD_SESSION_STOP"
        private const val STOP_REQUEST_CODE = 1003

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
    }
}
