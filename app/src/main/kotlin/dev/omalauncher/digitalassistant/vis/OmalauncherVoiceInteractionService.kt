package dev.omalauncher.digitalassistant.vis

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

class OmalauncherVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        activeService = WeakReference(this)
        readyState.value = true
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
        if (activeService.get() === this) {
            activeService.clear()
            readyState.value = false
            dev.omalauncher.voice.WakeListening.stop()
        }
        super.onShutdown()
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

        private val readyState = MutableStateFlow(false)
        internal val ready = readyState.asStateFlow()

        @Volatile
        private var activeService = WeakReference<OmalauncherVoiceInteractionService>(null)

        fun current(): OmalauncherVoiceInteractionService? = activeService.get()
    }
}
