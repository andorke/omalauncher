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
import dev.omalauncher.voice.live.CallAgent
import dev.omalauncher.voice.live.CallLockPolicy
import dev.omalauncher.voice.live.CallOrigin
import dev.omalauncher.voice.live.CallSurface
import dev.omalauncher.voice.live.callAudioAllowed
import dev.omalauncher.voice.live.OpenAiVoice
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
    fun start(
        window: OmalauncherVoiceInteractionSession?,
        expanded: Boolean,
        engine: RealtimeVoiceEngine,
        agents: CallAgent = runtime.liveAgent,
        wakeCommand: String? = null,
    ) {
        if (current != null) {
            if (window != null) attach(window)
            return
        }
        if (window == null && !keyguardAllowed()) return
        val call = PetrCall(context.withAssistantLanguage(), runtime, engine, agents = agents,
            wakeCommand = wakeCommand, finish = ::finished)
        current = call
        dev.omalauncher.voice.WakeListening.pause()
        if (window != null) attach(window)
        call.surface = when {
            window == null -> CallSurface.Hidden
            expanded -> CallSurface.Full
            else -> CallSurface.Tide
        }
        if (context.declares(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE) && context.canShowCallNotice() &&
            (context.voiceUnlocked() || CallLockPolicy.installed.personal)
        ) {
            val request = Intent(context, PetrCallService::class.java).setAction(call.token)
            call.awaitingForeground = true
            if (runCatching { context.startForegroundService(request) }.getOrNull() != null) return
            call.awaitingForeground = false
        }
        if (call.surface == CallSurface.Hidden || !context.voiceUnlocked()) call.stop(true) else call.start(greet = true)
    }

    @MainThread
    fun fromWake(
        command: String?,
        origin: CallOrigin?,
        engine: RealtimeVoiceEngine = OpenAiVoice(),
        agents: CallAgent = runtime.liveAgent,
    ): Boolean {
        val service = OmalauncherVoiceInteractionService.current() ?: return false
        if (current != null || !keyguardAllowed() || !runtime.liveStore.configured.value) return false
        runtime.start()
        runtime.speaker.stop()
        if (runtime.agents.loaded) runtime.agentHub.syncInstalled(runtime.voice.voiceAgents)
        val hub = agents.host.hub
        if (origin != null && (!origin.canDelegate(hub) || hub.activeTab !== origin.tab)) return false
        if (origin == null && hub.activeTab != null) return false
        start(null, false, engine, agents, wakeCommand = command)
        val active = current ?: return false
        if (context.voiceUnlocked()) service.showCall(active.token, fromWake = true)
        return true
    }

    fun keyguardAllowed() = CallLockPolicy.installed.personal &&
        context.getSystemService(android.os.UserManager::class.java).isUserUnlocked &&
        context.declares(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE) && context.canShowCallNotice() && context.callAudioAllowed() &&
        runtime.digitalAssistant.state.value.prefs.voiceCall && !dev.omalauncher.voice.Speech.busy()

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
        call.awaitingForeground = false
        val started = notice.start()
        if (started) {
            service = host
            host.notice = notice
            call.background = true
            call.backgroundAllowed = notice::available
        }
        if (!started && (call.surface == CallSurface.Hidden || !context.voiceUnlocked())) call.stop(true)
        else call.start(greet = true)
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
