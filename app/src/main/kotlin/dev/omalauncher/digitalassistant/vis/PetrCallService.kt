package dev.omalauncher.digitalassistant.vis

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.App
import dev.omalauncher.Runtime
import dev.omalauncher.system.declares
import dev.omalauncher.voice.live.CallSurface
import dev.omalauncher.voice.live.PetrCall
import dev.omalauncher.voice.live.RealtimeVoiceEngine
import dev.omalauncher.voice.voiceUnlocked

internal class PetrCallOwner(private val context: Context, private val runtime: Runtime) {
    var current by mutableStateOf<PetrCall?>(null)
        private set
    var panel by mutableStateOf<OmalauncherVoiceInteractionSession?>(null)
        private set
    private var service: PetrCallService? = null

    @MainThread
    fun start(window: OmalauncherVoiceInteractionSession, expanded: Boolean, engine: RealtimeVoiceEngine) {
        if (current != null) {
            attach(window)
            return
        }
        val call = PetrCall(context.withAssistantLanguage(), runtime, engine, finish = ::finished)
        current = call
        attach(window)
        call.surface = if (expanded) CallSurface.Full else CallSurface.Tide
        if (context.declares(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE) && context.voiceUnlocked()) {
            val request = Intent(context, PetrCallService::class.java).setAction(call.token)
            if (runCatching { context.startForegroundService(request) }.getOrNull() != null) return
        }
        call.start(greet = true)
    }

    @MainThread
    fun attach(window: OmalauncherVoiceInteractionSession) {
        val call = current ?: return
        if (panel === window) return
        panel?.unbindCall()
        panel = window
        window.bindCall(call)
    }

    @MainThread
    fun detach(window: OmalauncherVoiceInteractionSession) {
        if (panel !== window) return
        panel = null
        window.unbindCall()
        current?.lostWindow()
    }

    @MainThread
    fun foreground(host: PetrCallService, token: String?): Boolean {
        val call = current?.takeIf { it.token == token && !it.closed } ?: return false
        if (service != null) return service === host
        val notice = CallNotice(host, call) {
            if (current === call) {
                panel?.restoreFromNotice(call) ?: OmalauncherVoiceInteractionService.current()?.showCall(call.token)
            }
        }
        val started = notice.start()
        if (started) {
            service = host
            host.notice = notice
            call.background = true
            call.backgroundAllowed = notice::available
        }
        call.start(greet = true)
        return started
    }

    @MainThread
    fun serviceLost(host: PetrCallService) {
        if (service !== host) return
        service = null
        current?.let { call ->
            call.backgroundAllowed = null
            call.background = false
            if (call.surface == CallSurface.Hidden || !context.voiceUnlocked()) call.stop()
        }
    }

    private fun finished(failed: Boolean) {
        val window = panel
        val host = service
        current = null
        panel = null
        service = null
        host?.release()
        window?.callFinished(failed)
    }
}

internal class PetrCallService : Service() {
    private val calls get() = (application as App).runtime.voiceCalls
    internal var notice: CallNotice? = null
    private var latest = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latest = startId
        if (!calls.foreground(this, intent?.action) && notice == null) stopSelfResult(startId)
        return START_NOT_STICKY
    }

    internal fun release() {
        notice?.close()
        notice = null
        stopSelfResult(latest)
    }

    override fun onDestroy() {
        notice?.close()
        notice = null
        calls.serviceLost(this)
        super.onDestroy()
    }
}
