package dev.omalauncher.ui.home

import android.content.Intent
import android.os.SystemClock
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.App
import dev.omalauncher.MainActivity
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.OmalauncherExpressiveTheme
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTabSpec
import org.junit.Assert.assertTrue
import org.junit.Test

class GooseTransitionDeviceTest {
    @Test fun repeatedLongPressCanReverseAndRestartWithKeyboard() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val activity = inst.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val runtime = (context.applicationContext as App).runtime
        val original = runtime.style.style
        val density = context.resources.displayMetrics.density
        val overlap = mutableIntStateOf(0)
        var x = 0f
        var y = 0f
        fun videos(view: View): Int = when (view) {
            is TextureView -> if (view.isAvailable && view.width > 0) 1 else 0
            is ViewGroup -> (0 until view.childCount).sumOf { videos(view.getChildAt(it)) }
            else -> 0
        }
        fun await(label: String, timeout: Long = 4000, check: () -> Boolean) {
            val until = SystemClock.uptimeMillis() + timeout
            var done = false
            while (!done && SystemClock.uptimeMillis() < until) {
                inst.runOnMainSync { done = check() }
                if (!done) SystemClock.sleep(48)
            }
            var count = -1
            inst.runOnMainSync { count = videos(activity.window.decorView) }
            android.util.Log.i("GooseTest", "$label clay=${LauncherStyle.mascot3d} count=$count")
            assertTrue("$label clay=${LauncherStyle.mascot3d} count=$count", done)
        }
        fun hold() {
            val duration = android.view.ViewConfiguration.getLongPressTimeout() + 420
            val point = "${x.toInt()} ${y.toInt()}"
            val command = inst.uiAutomation.executeShellCommand("input swipe $point $point $duration")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
        }
        try {
            inst.runOnMainSync {
                runtime.style.update { it.with(Style.MASCOT_3D, false) }
                val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "acp", "/")), { _, _, _ -> null })
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        AgentDeckView(
                            runtime, hub, runtime.glance, AgentDeckMode.Split, {}, {}, {},
                            modifier = Modifier.fillMaxSize().onGloballyPositioned {
                                x = it.positionInWindow().x + it.size.width / 2f
                                y = it.positionInWindow().y + 55 * density
                                overlap.intValue = (it.size.height - 155 * density).toInt().coerceAtLeast(0)
                            },
                            imeOverlapPx = { overlap.intValue },
                        )
                    }
                }
            }
            val root = activity.window.decorView
            await("Deck layout") { x > 0f && activity.hasWindowFocus() }
            inst.waitForIdleSync()
            inst.uiAutomation.waitForIdle(350L, 4000L)
            hold()
            await("Long press should request 3D") { LauncherStyle.mascot3d }
            await("The stage and tile must start even with a compact viewport") { videos(root) >= 2 }
            hold()
            await("Interrupted lift must release both layers") { !LauncherStyle.mascot3d && videos(root) == 0 }
            hold()
            await("Fresh lift after interruption") { LauncherStyle.mascot3d && videos(root) >= 2 }
            await("Resting clay tile", 12000) { videos(root) == 1 }
            hold()
            await("Snap starts") { !LauncherStyle.mascot3d && videos(root) >= 2 }
            hold()
            await("A second hold rewinds the snap") { LauncherStyle.mascot3d && videos(root) == 1 }
            hold()
            await("New snap after rewind") { !LauncherStyle.mascot3d && videos(root) >= 2 }
            await("No stale layers in 2D", 12000) { videos(root) == 0 }
        } finally {
            inst.runOnMainSync {
                runtime.style.update { original }
                activity.finish()
            }
        }
    }
}
