package dev.omalauncher.digitalassistant.vis

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.digitalassistant.ui.petrInk
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.ContextCompat
import dev.omalauncher.R
import dev.omalauncher.system.declares
import dev.omalauncher.ui.home.GooseKingFrames
import dev.omalauncher.ui.home.GooseState
import dev.omalauncher.voice.live.PetrCall
import dev.omalauncher.voice.voiceUnlocked
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal enum class CallCommand {
    Open, End, Mute, Unmute, Dismiss;

    fun allowed(muted: Boolean, unlocked: Boolean, handsFree: Boolean = false) = when (this) {
        Open -> unlocked
        Mute -> !muted
        Unmute -> muted && (unlocked || handsFree)
        End, Dismiss -> true
    }
}

internal data class CallNoticeState(val text: Int, val microphone: CallCommand, val revision: Int = 0)

internal fun callNoticeState(ready: Boolean, muted: Boolean, waiting: Boolean, working: Boolean) =
    CallNoticeState(
        when {
            waiting -> R.string.petr_call_question
            muted -> R.string.petr_call_muted
            !ready -> R.string.petr_call_connecting
            working -> R.string.goose_quote_working
            else -> R.string.goose_quote_ready
        },
        if (muted) CallCommand.Unmute else CallCommand.Mute,
    )

private fun petrAvatar(muted: Boolean): Icon {
    val size = GooseKingFrames.SIZE
    val frame = GooseKingFrames.render(GooseState.Ready, .5f)
    val pixels = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(pixels)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = 0xFF0A0B0D.toInt()
    canvas.drawCircle(96f, 96f, 96f, paint)
    val step = pixels.width / (size + 2f)
    for (i in frame.indices) {
        paint.color = when (frame[i]) {
            GooseKingFrames.OFF -> continue
            GooseKingFrames.DIM -> 0xFF6A7282.toInt()
            GooseKingFrames.CROWN -> 0xFFFFD04A.toInt()
            GooseKingFrames.BEAK -> 0xFFFF7E29.toInt()
            else -> 0xFFF6F7FA.toInt()
        }
        if (muted) paint.color = petrInk(Color(paint.color), 1f).toArgb()
        canvas.drawCircle((i % size + 1.5f) * step, (i / size + 1.5f) * step, .43f * step, paint)
    }
    return Icon.createWithBitmap(pixels)
}

internal class CallCard(private val context: Context, token: String, started: Long) {
    val action = context.packageName + ".petr." + token
    private val whenStarted = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - started)
    private val liveAvatar by lazy { petrAvatar(false) }
    private val mutedAvatar by lazy { petrAvatar(true) }
    private val title = context.getString(R.string.petr_call_title)

    fun channel() = NotificationChannel(
        CHANNEL, context.getString(R.string.petr_call_channel), NotificationManager.IMPORTANCE_LOW,
    ).apply { setShowBadge(false) }

    private fun pending(command: CallCommand, revision: Int = 0) = PendingIntent.getBroadcast(
        context, revision * CallCommand.entries.size + command.ordinal,
        Intent(action).setPackage(context.packageName).putExtra(COMMAND, command.ordinal).putExtra(REVISION, revision),
        PendingIntent.FLAG_IMMUTABLE,
    )

    fun command(intent: Intent, revision: Int = 0): CallCommand? {
        if (intent.action != action) return null
        val command = CallCommand.entries.getOrNull(intent.getIntExtra(COMMAND, -1)) ?: return null
        if ((command == CallCommand.Mute || command == CallCommand.Unmute) &&
            intent.getIntExtra(REVISION, -1) != revision
        ) return null
        return command
    }

    fun build(state: CallNoticeState): Notification {
        val unmute = state.microphone == CallCommand.Unmute
        val avatar = if (unmute) mutedAvatar else liveAvatar
        val microphone = Notification.Action.Builder(
            Icon.createWithResource(context, R.drawable.ic_petr_mic),
            context.getString(if (unmute) R.string.petr_call_unmute else R.string.petr_call_mute),
            pending(state.microphone, state.revision),
        )
        val hangUp = pending(CallCommand.End)
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_petr_call)
            .setGroup(CHANNEL)
            .setCategory(Notification.CATEGORY_CALL)
            .setContentTitle(title)
            .setContentText(context.getString(state.text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setWhen(whenStarted)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(pending(CallCommand.Open))
            .setDeleteIntent(pending(CallCommand.Dismiss))
        if (Build.VERSION.SDK_INT >= 31) {
            val petr = Person.Builder().setName(title).setBot(true).setIcon(avatar).build()
            microphone.setAuthenticationRequired(unmute && !dev.omalauncher.voice.live.CallLockPolicy.installed.personal)
            builder.setStyle(Notification.CallStyle.forOngoingCall(petr, hangUp))
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(microphone.build())
        } else {
            builder.setLargeIcon(avatar)
                .addAction(microphone.build())
                .addAction(Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_petr_call),
                    context.getString(R.string.petr_call_end), hangUp,
                ).build())
        }
        return builder.build()
    }

    companion object {
        const val CHANNEL = "petr-conversation"
        const val ID = 5864
        private const val COMMAND = "command"
        private const val REVISION = "revision"
    }
}

internal fun Context.canShowCallNotice(allowNewChannel: Boolean = true): Boolean = runCatching {
    if (Build.VERSION.SDK_INT >= 33 &&
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
    ) return false
    val notifications = getSystemService(NotificationManager::class.java)
    if (!notifications.areNotificationsEnabled()) return false
    val channel = notifications.getNotificationChannel(CallCard.CHANNEL) ?: return allowNewChannel
    channel.importance > NotificationManager.IMPORTANCE_NONE
}.getOrDefault(false)

internal class CallNotice(
    private val service: PetrCallService,
    private val call: PetrCall,
    private val restore: () -> Unit,
) : BroadcastReceiver() {
    private val manager = service.getSystemService(NotificationManager::class.java)
    private val card = CallCard(service.withAssistantLanguage(), call.token, call.started)
    private var registered = false
    private var foreground = false
    private var updates: Job? = null

    override fun onReceive(context: Context, intent: Intent) {
        if (!foreground || call.closed) return
        val command = card.command(intent, call.microphoneRevision) ?: return
        if (command == CallCommand.Unmute && !available()) return lostNotice()
        if (!command.allowed(call.muted, context.voiceUnlocked(), call.handsFree)) return
        when (command) {
            CallCommand.Open -> restore()
            CallCommand.End -> call.hangUp()
            CallCommand.Mute -> call.mute()
            CallCommand.Unmute -> call.mute()
            CallCommand.Dismiss -> lostNotice()
        }
    }

    private fun state(): CallNoticeState {
        val state = callNoticeState(call.ready, call.muted, call.pending != null, call.working)
            .copy(revision = call.microphoneRevision)
        return if (!call.muted && call.ready && call.status != 0) state.copy(text = call.status) else state
    }

    fun available() = foreground && service.canShowCallNotice(allowNewChannel = false)

    private fun lostNotice() {
        service.release()
    }

    fun start(): Boolean {
        if (!service.declares(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE)) return false
        return runCatching {
            manager.createNotificationChannel(card.channel())
            if (!service.canShowCallNotice(allowNewChannel = false)) return false
            ContextCompat.registerReceiver(service, this, IntentFilter(card.action), ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
            var shown = state()
            val notification = card.build(shown)
            if (Build.VERSION.SDK_INT >= 30) {
                service.startForeground(CallCard.ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                service.startForeground(CallCard.ID, notification)
            }
            foreground = true
            updates = CoroutineScope(Dispatchers.Main.immediate).launch {
                snapshotFlow { state() }.collect { next ->
                    if (next == shown || !foreground || call.closed) return@collect
                    if (!available()) {
                        lostNotice()
                        return@collect
                    }
                    runCatching { manager.notify(CallCard.ID, card.build(next)) }
                        .onSuccess { shown = next }
                        .onFailure { lostNotice() }
                }
            }
            true
        }.getOrElse { close(); false }
    }

    fun close() {
        updates?.cancel()
        updates = null
        if (registered) service.unregisterReceiver(this)
        registered = false
        if (foreground) service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
        foreground = false
    }
}
