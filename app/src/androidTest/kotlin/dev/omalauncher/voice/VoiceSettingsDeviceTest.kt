package dev.omalauncher.voice

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.R
import dev.omalauncher.SettingsActivity
import dev.omalauncher.ui.settings.SettingsPage
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class VoiceSettingsDeviceTest {
    @Test fun bothScreensShowSelectionAndTests() {
        assumeTrue(EdgeNative.available)
        val instruments = InstrumentationRegistry.getInstrumentation()
        val context = instruments.targetContext
        val automation = instruments.uiAutomation
        fun contains(node: AccessibilityNodeInfo?, text: String): Boolean {
            if (node == null) return false
            if (node.text?.contains(text, ignoreCase = true) == true) return true
            return (0 until node.childCount).any { contains(node.getChild(it), text) }
        }
        for (page in listOf(SettingsPage.DigitalAssistant, SettingsPage.HomeVoice)) {
            val intent = SettingsActivity.intent(context, page, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val activity = instruments.startActivitySync(intent)
            try {
                instruments.waitForIdleSync()
                val labels = listOf(R.string.edge_listen, R.string.edge_speak, R.string.edge_test)
                for (id in labels) {
                    val text = activity.getString(id)
                    val until = SystemClock.uptimeMillis() + 5000
                    while (!contains(automation.rootInActiveWindow, text) && SystemClock.uptimeMillis() < until) {
                        SystemClock.sleep(200)
                    }
                    assertTrue("$page $text", contains(automation.rootInActiveWindow, text))
                }
            } finally {
                instruments.runOnMainSync { activity.finish() }
                instruments.waitForIdleSync()
            }
        }
    }
}
