package dev.omalauncher.digitalassistant.vis

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionService
import android.util.Log

class AssistantUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext
        val pending = goAsync()
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                refreshIfDisconnected(app)
            } catch (failure: RuntimeException) {
                Log.w("AssistantUpdate", "Unable to refresh voice service after update", failure)
            } finally {
                pending.finish()
            }
        }, BIND_GRACE_MS)
    }

    private fun refreshIfDisconnected(context: Context) {
        val component = ComponentName(context, OmalauncherVoiceInteractionService::class.java)
        val packages = context.packageManager
        val state = assistantRefreshState(
            selected = VoiceInteractionService.isActiveService(context, component),
            ready = OmalauncherVoiceInteractionService.current() != null,
            state = packages.getComponentEnabledSetting(component),
        ) ?: return
        packages.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
    }

    private companion object {
        const val BIND_GRACE_MS = 2_000L
    }
}

internal fun assistantRefreshState(selected: Boolean, ready: Boolean, state: Int): Int? {
    if (!selected || ready) return null
    return when (state) {
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        else -> null
    }
}
