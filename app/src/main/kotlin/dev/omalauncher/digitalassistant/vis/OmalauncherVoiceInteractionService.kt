package dev.omalauncher.digitalassistant.vis

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import java.lang.ref.WeakReference

class OmalauncherVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        activeService = WeakReference(this)
    }

    override fun onShutdown() {
        if (activeService.get() === this) activeService.clear()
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
        @Volatile
        private var activeService = WeakReference<OmalauncherVoiceInteractionService>(null)

        fun current(): OmalauncherVoiceInteractionService? = activeService.get()
    }
}
