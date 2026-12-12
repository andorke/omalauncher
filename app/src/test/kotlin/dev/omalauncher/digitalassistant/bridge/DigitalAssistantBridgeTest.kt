package dev.omalauncher.digitalassistant.bridge

import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.OverlayPhase
import dev.omalauncher.system.devicecontrol.overlay.OverlayHostPlanner
import dev.omalauncher.voice.VoiceSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DigitalAssistantBridgeTest {
    @Test
    fun bridgeMapperResolvesModesAcrossAgentPhases() {
        assertEquals(
            PresentationMode.Approval,
            AssistantBridgeMapper.modeFor(VoiceSession.Phase.Working, false, false, hasApproval = true, false, false),
        )
        assertEquals(
            PresentationMode.Listening,
            AssistantBridgeMapper.modeFor(VoiceSession.Phase.Idle, listening = true, false, false, false, false),
        )
        assertEquals(
            PresentationMode.Working,
            AssistantBridgeMapper.modeFor(VoiceSession.Phase.Thinking, false, false, false, false, false),
        )
        assertEquals(
            PresentationMode.Working,
            AssistantBridgeMapper.modeFor(VoiceSession.Phase.Idle, false, false, false, hasDeviceControl = true, false),
        )
        assertEquals(
            PresentationMode.Speaking,
            AssistantBridgeMapper.modeFor(VoiceSession.Phase.Idle, false, speaking = true, false, false, false),
        )
        assertEquals(
            PresentationMode.Dialog,
            AssistantBridgeMapper.modeFor(VoiceSession.Phase.Idle, false, false, false, false, inputRequested = true),
        )
        assertEquals(
            PresentationMode.Idle,
            AssistantBridgeMapper.modeFor(VoiceSession.Phase.Idle, false, false, false, false, false),
        )
    }

    @Test
    fun bridgeMapperSplitsKaraokeWordsAndExtractsCodeBlock() {
        val md = "Готово:\n```kotlin\nval x = 1\nval y = 2\n```"
        val block = AssistantBridgeMapper.extractCodeBlock(md)
        assertNotNull(block)
        assertEquals("kotlin", block!!.title)
        assertEquals(listOf("val x = 1", "val y = 2"), block.lines)
        assertEquals("Готово:", AssistantBridgeMapper.stripCodeBlocks(md))
        assertEquals(listOf("Тесты", "42/42", "зелёные"), AssistantBridgeMapper.splitSpokenWords("  Тесты   42/42 зелёные "))
    }

    @Test
    fun micDenialTrackerDetectsPermanentDenialAfterTwoFastDenials() {
        var now = 1000L
        val tracker = MicPermissionDenialTracker { now }

        tracker.onPermissionRequested()
        now += 150L
        tracker.onPermissionResult(granted = false)
        assertFalse(tracker.permanentlyDenied)

        tracker.onPermissionRequested()
        now += 120L
        tracker.onPermissionResult(granted = false)
        assertTrue(tracker.permanentlyDenied)

        tracker.onPermissionResult(granted = true)
        assertFalse(tracker.permanentlyDenied)
    }

    @Test
    fun deviceOverlayPlannerSuppressesCompetingBubbleWhenDigitalAssistantActive() {
        val planner = OverlayHostPlanner()
        val running = DeviceSessionUiState(
            active = true,
            mode = DisplayMode.Main,
            phase = OverlayPhase.Acting,
        )
        val withoutAssistant = planner.plan(running, suppressBubbleForAssistant = false)
        assertTrue(withoutAssistant.mountBubble)

        val withAssistant = planner.plan(running, suppressBubbleForAssistant = true)
        assertFalse(withAssistant.mountBubble)
    }

    @Test
    fun bridgeMapperExtractsAndStripsOpenUiBlocks() {
        val md = "Вечерний план:\n```openui\nCard(title=\"19:00\")\n```\nГотово!"
        assertEquals("Card(title=\"19:00\")", AssistantBridgeMapper.extractOpenUiBlock(md))
        assertEquals("Вечерний план:\nГотово!", AssistantBridgeMapper.stripOpenUiBlocks(md))
    }
}
