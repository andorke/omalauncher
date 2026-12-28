package dev.omalauncher.digitalassistant.vis

import androidx.compose.runtime.SideEffect
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.digitalassistant.ui.AssistantTheme
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.doOnPreDraw
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.voice.voiceUnlocked
import java.util.UUID

internal class DeckLaunch {
    private var pending: String? = null
    private var origin: DockEdge? = null
    private var activation = 0L

    fun begin(state: AssistantOverlayState): String? {
        if (pending != null) return null
        origin = state.dock
        activation = state.voiceSequence
        return UUID.randomUUID().toString().also { pending = it }
    }

    fun consume(id: String?, state: AssistantOverlayState): Boolean {
        if (id == null || id != pending) return false
        pending = null
        return origin == state.dock && activation == state.voiceSequence
    }

    fun cancel() {
        pending = null
    }
}

internal class AssistantDeckActivity : ComponentActivity() {
    @get:androidx.annotation.VisibleForTesting
    internal var owner: OmalauncherVoiceInteractionSession? = null
        private set
    private var panelClosed = false
    internal var editorReady by mutableStateOf(false)
        private set

    private var releaseFrame: (() -> Unit)? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val session = OmalauncherVoiceInteractionService.current()?.deckSession
        if (session == null || !session.attachDeck(this, intent.getStringExtra(EXTRA_LAUNCH))) {
            closeWindow()
            return
        }
        owner = session
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        setContent {
            AssistantTheme {
                val light = LocalNothingSurfaceColors.current.isLight
                SideEffect {
                    bars.isAppearanceLightStatusBars = light
                    bars.isAppearanceLightNavigationBars = light
                }
                session.DeckContent(this)
            }
        }
    }

    internal fun keepKeyboardOpen() {
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE,
        )
    }

    internal fun onPanelClosed() {
        panelClosed = true
        if (hasWindowFocus()) editorReady = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && panelClosed) editorReady = true
    }

    override fun onResume() {
        super.onResume()
        if (!voiceUnlocked() || !hasOtherHome() && owner?.directDeck != true) owner?.closeDeck(this)
    }

    override fun onStop() {
        if (!isChangingConfigurations) owner?.deckStopped(this)
        super.onStop()
    }

    override fun onDestroy() {
        releaseFrame?.invoke()
        owner?.closeDeck(this)
        owner = null
        super.onDestroy()
    }

    internal fun onFirstFrame(previous: View?, onReady: () -> Unit) {
        if (previous != null && previous.isAttachedToWindow) {
            val hold = ViewTreeObserver.OnPreDrawListener { false }
            previous.viewTreeObserver.addOnPreDrawListener(hold)
            releaseFrame = { previous.viewTreeObserver.removeOnPreDrawListener(hold) }
        }
        window.decorView.doOnPreDraw { target ->
            val ready = Runnable {
                releaseFrame?.invoke()
                releaseFrame = null
                if (!isFinishing && !isDestroyed) onReady()
            }
            if (target.isHardwareAccelerated) target.viewTreeObserver.registerFrameCommitCallback(ready)
            else target.post(ready)
        }
    }

    internal fun closeWindow() {
        if (isFinishing) return
        if (isTaskRoot) finishAndRemoveTask() else finish()
    }

    companion object {
        const val EXTRA_LAUNCH = "assistantDeckLaunch"
    }
}
