package dev.omalauncher.digitalassistant.vis

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import dev.omalauncher.voice.AssistantAsr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class OmalauncherVoiceInteractionService : VoiceInteractionService() {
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
        if (readyState.compareAndSet(this, null)) {
            AssistantAsr.clear()
            dev.omalauncher.voice.WakeListening.stop()
        }
    }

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
        internal const val EXTRA_LAUNCHER_SCREENS = "dev.omalauncher.extra.LAUNCHER_SCREENS"

        private val readyState = MutableStateFlow<OmalauncherVoiceInteractionService?>(null)
        internal val ready = readyState.asStateFlow()

        fun current(): OmalauncherVoiceInteractionService? = readyState.value
    }
}
