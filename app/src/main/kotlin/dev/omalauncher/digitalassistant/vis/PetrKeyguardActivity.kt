package dev.omalauncher.digitalassistant.vis

import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.omalauncher.App
import dev.omalauncher.digitalassistant.ui.AssistantTheme
import dev.omalauncher.digitalassistant.ui.GooseStagePhysics
import dev.omalauncher.digitalassistant.ui.PetrCallScreen
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.voice.live.OpenAiVoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

internal class PetrKeyguardActivity : ComponentActivity() {
    private var token: String? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val runtime = (application as App).runtime
        val calls = runtime.voiceCalls
        val key = OmalauncherVoiceInteractionService.EXTRA_CALL
        val requested = savedInstanceState?.getString(key) ?: intent.getStringExtra(key)
        if (!calls.keyguardAllowed() || savedInstanceState != null && requested == null ||
            !AssistantRoleHelper.isDefaultAssistant(this)
        ) return finish()
        lifecycleScope.launch {
            val service = withTimeoutOrNull(2500) {
                OmalauncherVoiceInteractionService.ready.filterNotNull().first()
            } ?: return@launch finish()
            if (isFinishing || !calls.keyguardAllowed()) return@launch finish()
            if (requested == null && calls.current == null) {
                val configured = runtime.liveStore.configured.value || withContext(Dispatchers.IO) {
                    runCatching { runtime.liveStore.read().key.isNotBlank() }.getOrDefault(false)
                }
                if (!configured || isFinishing || !calls.keyguardAllowed() ||
                    OmalauncherVoiceInteractionService.current() !== service
                ) return@launch finish()
                runtime.start()
                runtime.speaker.stop()
                if (runtime.agents.loaded) runtime.agentHub.syncInstalled(runtime.voice.voiceAgents)
                calls.start(null, true, OpenAiVoice())
            }
            val call = calls.current ?: return@launch finish()
            if (requested != null && call.token != requested) return@launch finish()
            token = call.token
            setContent {
                if (calls.current !== call) {
                    LaunchedEffect(Unit) { finish() }
                } else {
                    AssistantTheme {
                        val physics = remember { GooseStagePhysics() }
                        val assistant = runtime.digitalAssistant.state.collectAsStateWithLifecycle()
                        PetrCallScreen(call, assistant.value.prefs.hapticsEnabled,
                            null, runtime, physics, onMinimize = { finish() })
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(OmalauncherVoiceInteractionService.EXTRA_CALL, token)
        super.onSaveInstanceState(outState)
    }
}
