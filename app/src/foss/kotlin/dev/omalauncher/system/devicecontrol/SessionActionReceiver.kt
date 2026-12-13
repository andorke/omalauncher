package dev.omalauncher.system.devicecontrol

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.omalauncher.R

internal enum class SessionAction(private val label: Int) {
    Pause(R.string.device_control_pause),
    Resume(R.string.device_control_resume),
    Stop(R.string.device_control_stop),
    ;

    fun pending(context: Context, id: String): PendingIntent {
        val intent = Intent(context, SessionActionReceiver::class.java).apply {
            action = name
            data = Uri.fromParts("oma-session", id, null)
        }
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    fun button(context: Context, id: String): Notification.Action =
        Notification.Action.Builder(null, context.getString(label), pending(context, id)).build()
}

class SessionActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val bridge = VdSessionBridgeHolder.current ?: return
        val id = bridge.sessionsState.value.actionTarget(intent.data?.schemeSpecificPart)?.sessionId ?: return
        when (intent.action) {
            SessionAction.Pause.name -> bridge.onPause(id)
            SessionAction.Resume.name -> bridge.onResume(id)
            SessionAction.Stop.name -> bridge.onStop(id)
        }
    }
}

internal class MainSessionNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val channel = "main_screen_control"
    private val notificationId = 7134
    private var current: Triple<String, String, Boolean>? = null

    fun clear() {
        current = null
        manager?.cancel(notificationId)
    }

    @SuppressLint("MissingPermission")
    fun update(session: DeviceSessionUiState?) {
        val nm = manager ?: return
        if (session == null) {
            if (current != null) clear()
            return
        }
        if (!nm.areNotificationsEnabled()) return
        val id = session.sessionId
        val paused = session.paused || session.phase == OverlayPhase.Manual
        val step = session.actionTarget.ifBlank { session.currentAppLabel }.ifBlank { session.goal }
        val key = Triple(id, step, paused)
        if (current == key) return
        val title = context.getString(R.string.device_control_settings_title)
        if (current == null) nm.createNotificationChannel(NotificationChannel(channel, title, NotificationManager.IMPORTANCE_LOW))
        val control = if (paused) SessionAction.Resume else SessionAction.Pause
        val notification = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentTitle(title)
            .setContentText(if (paused) context.getString(R.string.device_control_paused_short) else step)
            .addAction(control.button(context, id))
            .addAction(SessionAction.Stop.button(context, id))
            .build()
        nm.notify(notificationId, notification)
        current = key
    }
}
