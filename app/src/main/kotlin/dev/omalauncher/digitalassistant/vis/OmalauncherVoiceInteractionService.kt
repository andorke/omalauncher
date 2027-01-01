package dev.omalauncher.digitalassistant.vis

import android.os.Bundle
import dev.omalauncher.App
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import dev.omalauncher.voice.AssistantAsr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class OmalauncherVoiceInteractionService : VoiceInteractionService() {
    private val calls get() = (application as App).runtime.voiceCalls
    internal val callSession get() = calls.panel
    internal val activeCall get() = calls.current

    internal fun stopCall() {
        activeCall?.stop()
    }

    internal fun openLocalDeck() {
        val active = callSession
        if (active != null) active.endCall(openDeck = true)
        else {
            stopCall()
            runCatching { showSession(Bundle().apply { putBoolean(EXTRA_LOCAL_DECK, true) }, 0) }
        }
    }

    internal fun showCall(token: String? = null, fromWake: Boolean = false) = runCatching {
        showSession(Bundle().apply {
            putString(EXTRA_CALL, token.orEmpty())
            if (fromWake) putBoolean(EXTRA_WAKE_CALL, true)
        }, 0)
        true
    }.getOrDefault(false)

    internal fun restoreCall(token: String, request: Long) = runCatching {
        showSession(Bundle().apply { putString(EXTRA_CALL, token); putLong(EXTRA_RETURN, request) }, 0)
    }

    internal var deckSession: OmalauncherVoiceInteractionSession? = null

    override fun onReady() {
        super.onReady()
        readyState.value = this
        dev.omalauncher.voice.WakeListening.sync(this)
    }

    internal fun requestLauncherScreens(): Boolean = runCatching {
        showSession(Bundle().apply { putBoolean(EXTRA_LAUNCHER_SCREENS, true) }, 0)
        true
    }.onFailure { android.util.Log.w("ScreenGoose", "Cannot request voice session", it) }.getOrDefault(false)

    internal fun requestWake(id: Long): Boolean = runCatching {
        showSession(Bundle().apply { putLong(dev.omalauncher.voice.WakeListening.EXTRA, id) }, 0)
        true
    }.getOrDefault(false)

    override fun onLaunchVoiceAssistFromKeyguard() {
        if (calls.keyguardAllowed()) {
            val intent = android.content.Intent(this, PetrKeyguardActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_CALL, activeCall?.token)
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
        android.widget.Toast.makeText(this, dev.omalauncher.R.string.edge_unlock, android.widget.Toast.LENGTH_LONG).show()
    }

    override fun onShutdown() {
        disconnect()
        super.onShutdown()
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        stopCall()
        if (readyState.compareAndSet(this, null)) {
            AssistantAsr.clear()
            dev.omalauncher.voice.WakeListening.stop()
        }
    }

    internal fun requestCallScreen(id: String): Boolean = runCatching {
        val args = Bundle().apply {
            putBoolean(VisSessionLifecyclePolicy.EXTRA_RECAPTURE_CONTEXT, true)
            putString(EXTRA_CALL_OBSERVATION, id)
        }
        showSession(args, VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
        true
    }.getOrDefault(false)

    fun requestRecaptureScreenContext(): Boolean {
        val args = Bundle().apply {
            putBoolean(VisSessionLifecyclePolicy.EXTRA_RECAPTURE_CONTEXT, true)
        }
        return runCatching {
            showSession(
                args,
                VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT,
            )
            true
        }.getOrDefault(false)
    }

    companion object {
        internal const val EXTRA_CALL_OBSERVATION = "dev.omalauncher.extra.CALL_OBSERVATION"
        internal const val EXTRA_LOCAL_DECK = "dev.omalauncher.extra.LOCAL_DECK"
        internal const val EXTRA_CALL = "dev.omalauncher.extra.PETR_CALL"
        internal const val EXTRA_WAKE_CALL = "dev.omalauncher.extra.WAKE_CALL"
        internal const val EXTRA_RETURN = "dev.omalauncher.extra.PETR_RETURN"
        internal const val EXTRA_LAUNCHER_SCREENS = "dev.omalauncher.extra.LAUNCHER_SCREENS"

        private val readyState = MutableStateFlow<OmalauncherVoiceInteractionService?>(null)
        internal val ready = readyState.asStateFlow()

        fun current(): OmalauncherVoiceInteractionService? = readyState.value

        internal fun inCall() = current()?.activeCall != null
    }
}
