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
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.vis.ScreenContextCapture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class OwnerAccessDeviceTest {
    @Test fun wakeStopDropsLateResultsAndAcceptsAnotherCall() {
        val instruments = InstrumentationRegistry.getInstrumentation()
        val app = instruments.targetContext.applicationContext as App
        val prefs = app.getSharedPreferences("assistant-voice", Context.MODE_PRIVATE)
        val before = prefs.getString("settings", null)
        val file = File.createTempFile("wake-check", ".json", app.cacheDir)
        try {
            instruments.runOnMainSync {
                app.runtime.start()
                assertTrue(AssistantVoice.save(app, VoiceOptions(assistant = Engines(InputEngine.GigaAM))))
                val options = AssistantVoice.options(app)
                val controller = AssistantController(AssistantPrefsStore(file))
                val bridge = AssistantAgentBridge(app, app.runtime, controller, ScreenContextCapture()) { false }
                val tab = app.runtime.agentHub.activeTab
                val turns = app.runtime.voice.turns
                val queue = tab?.queue?.size
                try {
                    bridge.attach()
                    controller.updateInputText("черновик")
                    val finish = java.util.concurrent.atomic.AtomicBoolean()
                    val first = WakeHandoff(40, options, app, finish)
                    assertTrue(first.current())
                    first.progress(.4f, "покажи")
                    var dismissed = false
                    bridge.fromWake(first) { dismissed = true }
                    assertTrue(bridge.isListening)
                    assertEquals(PresentationMode.Listening, controller.state.value.mode)
                    assertEquals("покажи", controller.state.value.content.liveTranscript)
                    bridge.fromWake(first) { dismissed = true }
                    assertFalse(dismissed)
                    first.progress(.7f, "покажи погоду")
                    assertEquals(.7f, controller.state.value.voiceAmplitude, .001f)
                    assertEquals("покажи погоду", controller.state.value.content.liveTranscript)
                    assertTrue(bridge.stopListening())
                    assertFalse(finish.get())
                    bridge.fromWake(first) { dismissed = true }
                    assertFalse(bridge.isListening)
                    assertFalse(dismissed)
                    assertFalse(controller.state.value.mode == PresentationMode.Listening)
                    assertEquals("черновик", controller.state.value.inputText)
                    assertEquals("", controller.state.value.content.liveTranscript)
                    assertEquals(0f, controller.state.value.voiceAmplitude, .001f)
                    val saved = tab?.assistantDraft
                    try {
                        val passive = WakeHandoff(43, options, app)
                        bridge.fromWake(passive) { dismissed = true }
                        passive.progress(.4f, "первая часть")
                        passive.finish("первая часть и продолжение", null)
                        val draft = tab?.assistantDraft ?: controller.state.value.inputText
                        assertTrue(draft.endsWith("первая часть и продолжение"))
                        assertEquals(turns, app.runtime.voice.turns)
                        assertEquals(queue, tab?.queue?.size)
                    } finally {
                        if (tab != null) tab.assistantDraft = saved.orEmpty()
                    }
                    val second = WakeHandoff(41, options, app, finish)
                    bridge.fromWake(second) { dismissed = true }
                    first.progress(.9f, "поздно")
                    first.finish("поздно", null)
                    assertTrue(bridge.isListening)
                    assertEquals("", controller.state.value.content.liveTranscript)
                    bridge.finishListening()
                    assertFalse(finish.get())
                    second.progress(.5f, "погода")
                    bridge.finishListening()
                    assertTrue(finish.get())
                    second.finish(null, null)
                    assertTrue(dismissed)
                    assertFalse(bridge.isListening)
                    assertEquals(turns, app.runtime.voice.turns)
                    assertEquals(queue, tab?.queue?.size)
                } finally {
                    bridge.detach()
                }
            }
        } finally {
            prefs.edit().putString("settings", before).commit()
            file.delete()
        }
    }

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
                        val cancelled = WakeHandoff(41, options, app)
                        bridge.fromWake(cancelled) { throw AssertionError("Cancelled call dismissed a new session") }
                        assertTrue(bridge.stopListening())
                        cancelled.finish("тише на двадцать", null)
                        assertTrue(bridge.locked)
                        assertFalse(bridge.isListening)
                        val request = WakeHandoff(42, options, app)
                        assertTrue(request.current())
                        var dismissed = false
                        bridge.fromWake(request) { dismissed = true }
                        request.progress(.6f, "тише на двадцать")
                        assertTrue(bridge.isListening)
                        assertEquals(.6f, controller.state.value.voiceAmplitude, .001f)
                        assertEquals("", controller.state.value.content.liveTranscript)
                        request.finish("тише на двадцать", null)
                        assertFalse(bridge.isListening)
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
