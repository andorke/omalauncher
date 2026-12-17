package dev.omalauncher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.linux.LinuxState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal enum class ServiceStatus { Off, Starting, Running, Restricted }

internal class LinuxServiceState {
    var status by mutableStateOf(ServiceStatus.Off)
        private set
    private var wanted = false
    private var pending = false

    fun request(on: Boolean): Boolean {
        wanted = on
        if (!on) {
            status = ServiceStatus.Off
            return !pending
        }
        if (status == ServiceStatus.Running) return false
        status = ServiceStatus.Starting
        if (pending) return false
        pending = true
        return true
    }

    fun started(success: Boolean): Boolean {
        pending = false
        status = when {
            !wanted -> ServiceStatus.Off
            success -> ServiceStatus.Running
            else -> ServiceStatus.Restricted
        }
        return wanted && success
    }

    fun destroyed() {
        if (!pending) status = if (wanted) ServiceStatus.Restricted else ServiceStatus.Off
    }
}

class LinuxService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun getResources(): Resources = application?.resources ?: super.getResources()

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val nm = getSystemService(NotificationManager::class.java)
        val state = (application as App).runtime.bootstrap.state
        val started = runCatching {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.linux_notification_channel), NotificationManager.IMPORTANCE_LOW))
            val foreground = notification(state.value)
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, foreground, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(1, foreground)
        }.onFailure { Log.w("LinuxService", "Cannot enter foreground", it) }
        if (!lifecycle.started(started.isSuccess)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (watch == null) {
            watch =
                scope.launch {
                    state.map(::text).distinctUntilChanged().collect {
                        runCatching { nm.notify(1, build(it)) }.onFailure { error ->
                            Log.w("LinuxService", "Cannot update notification", error)
                        }
                    }
                }
        }
        // Android 12+ may refuse startForeground() in a restart from the background.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        lifecycle.destroyed()
        super.onDestroy()
    }

    private fun notification(state: LinuxState) = build(text(state))

    private fun text(state: LinuxState): String =
        when (state) {
            is LinuxState.Installing ->
                state.progress?.let { getString(R.string.linux_notification_installing_percent, (it * 100).toInt(), getString(state.stage.label)) }
                    ?: getString(R.string.linux_notification_installing, getString(state.stage.label))
            is LinuxState.Failed -> getString(R.string.linux_notification_failed)
            LinuxState.Removing -> getString(R.string.linux_notification_removing)
            else -> getString(R.string.linux_notification_running)
        }

    private fun build(text: String): Notification =
        Notification
            .Builder(this, CHANNEL)
            .setContentTitle(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    companion object {
        private const val CHANNEL = "session"

        // Main thread only, like onStartCommand.
        private val lifecycle = LinuxServiceState()
        internal val status get() = lifecycle.status

        /** Android kills the app when a service started with startForegroundService() is stopped before it calls startForeground(). */
        fun set(
            context: Context,
            on: Boolean,
        ) {
            if (!lifecycle.request(on)) return
            val intent = Intent(context, LinuxService::class.java)
            if (on) {
                runCatching { context.startForegroundService(intent) }
                    .onFailure { Log.w("LinuxService", "Cannot start service", it) }
                    .getOrNull() ?: lifecycle.started(false)
            } else {
                context.stopService(intent)
            }
        }
    }
}
