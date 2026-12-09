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
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
    val approval: PendingApproval? = null,
    val question: PendingQuestion? = null,
    val alertWaitId: String? = null,
)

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
        val approval = state.pendingApproval
        if (approval != null) {
            return VdNotificationPlan(
                active = true,
                kind = VdNotificationKind.Approval,
                step = state.step,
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
                question = question,
                alertWaitId = question.waitId,
            )
        }
        if (state.paused || state.phase == OverlayPhase.Manual) {
            return VdNotificationPlan(
                active = true,
                kind = VdNotificationKind.Paused,
                step = state.step,
            )
        }
        if (state.step > 0) {
            return VdNotificationPlan(
                active = true,
                kind = VdNotificationKind.Step,
                step = state.step,
            )
        }
        return VdNotificationPlan(
            active = true,
            kind = VdNotificationKind.Idle,
            step = 0,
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
        val progressChannel =
            NotificationChannel(
                CHANNEL_PROGRESS,
                getString(R.string.device_control_channel_ongoing),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.device_control_channel_ongoing_desc)
                setShowBadge(false)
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
        val title =
            when (plan.kind) {
                VdNotificationKind.Approval -> getString(R.string.device_control_notif_needs_confirmation)
                VdNotificationKind.Question -> getString(R.string.device_control_notif_needs_reply)
                VdNotificationKind.Step,
                VdNotificationKind.Paused,
                ->
                    if (plan.step > 0) {
                        getString(R.string.device_control_notif_title, plan.step)
                    } else {
                        getString(R.string.device_control_notif_title_idle)
                    }
                VdNotificationKind.Idle,
                VdNotificationKind.Inactive,
                -> getString(R.string.device_control_notif_title_idle)
            }
        val text =
            when (plan.kind) {
                VdNotificationKind.Paused -> getString(R.string.device_control_notif_paused)
                VdNotificationKind.Approval -> formatApprovalSummary(plan.approval)
                VdNotificationKind.Question -> plan.question?.question
                else -> null
            }
        val watchIntent = VdViewerActivity.pendingIntent(this)
        val stopIntent = stopPendingIntent(this)
        val builder =
            Notification
                .Builder(this, CHANNEL_PROGRESS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentIntent(watchIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(Notification.Action.Builder(null, getString(R.string.device_control_notif_watch), watchIntent).build())
                .addAction(Notification.Action.Builder(null, getString(R.string.device_control_stop), stopIntent).build())
        if (!text.isNullOrBlank()) {
            builder.setContentText(text)
        }
        return builder.build()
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
        const val CHANNEL_PROGRESS = "vd_session_progress"
        const val CHANNEL_ALERTS = "vd_session_alerts"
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
