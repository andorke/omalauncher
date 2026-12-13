package dev.omalauncher.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.App
import dev.omalauncher.digitalassistant.bridge.AssistantAgentBridge
import dev.omalauncher.digitalassistant.state.ActivationTrigger
import dev.omalauncher.digitalassistant.state.AssistantController
import dev.omalauncher.digitalassistant.state.AssistantPrefsStore
import dev.omalauncher.digitalassistant.vis.ScreenContextCapture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class OwnerAccessDeviceTest {
    @Test fun noProfileNoRecaptureNoCommandsOnGestureOrWake() {
        val instruments = InstrumentationRegistry.getInstrumentation()
        val app = instruments.targetContext.applicationContext as App
        assumeTrue(EdgeNative.available)
        assumeTrue(app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        val prefs = app.getSharedPreferences("assistant-voice", Context.MODE_PRIVATE)
        val before = prefs.getString("settings", null)
        val file = File.createTempFile("voice-check", ".json", app.cacheDir)
        try {
            instruments.runOnMainSync {
                app.runtime.start()
                val controller = AssistantController(AssistantPrefsStore(file))
                val capture = ScreenContextCapture()
                var recaptures = 0
                val bridge = AssistantAgentBridge(app, app.runtime, controller, capture) { recaptures++; true }
                val voice = app.runtime.voice
                val tab = app.runtime.agentHub.activeTab
                val beforeTurns = voice.turns
                val beforeQueue = tab?.queue?.size
                val volume = app.getSystemService(AudioManager::class.java)
                val beforeLevel = volume.getStreamVolume(AudioManager.STREAM_MUSIC)
                try {
                    for (scope in OwnerScope.entries) {
                        val config = VoiceOptions(assistant = Engines(InputEngine.GigaAM), protected = true, scope = scope)
                        assertTrue(AssistantVoice.save(app, config))
                        val options = AssistantVoice.options(app)
                        controller.onSystemActivate(ActivationTrigger.SystemAssist)
                        bridge.attach()
                        assertTrue(bridge.locked)
                        assertFalse(bridge.acceptsContext)
                        capture.onAssistData("test", null, null, "private")
                        bridge.startVoiceCapture()
                        assertNull(capture.current)
                        assertTrue(bridge.locked)
                        assertFalse(bridge.isListening)
                        assertFalse(bridge.acceptsContext)
                        bridge.submitPrompt("test")
                        controller.onSystemActivate(ActivationTrigger.VoiceWake)
                        val request = WakeHandoff(42, options, app)
                        assertTrue(request.current())
                        var dismissed = false
                        bridge.fromWake(request) { dismissed = true }
                        request.finish("тише на двадцать", null)
                        assertTrue(request.denied)
                        assertTrue(dismissed)
                        assertTrue(bridge.locked)
                        assertEquals(0, recaptures)
                        assertEquals(beforeTurns, voice.turns)
                        assertEquals(beforeQueue, tab?.queue?.size)
                        assertEquals(beforeLevel, volume.getStreamVolume(AudioManager.STREAM_MUSIC))
                        bridge.onSessionHidden()
                        controller.onSessionHidden()
                    }
                } finally {
                    bridge.detach()
                }
            }
        } finally {
            prefs.edit().putString("settings", before).commit()
            file.delete()
        }
    }
}
