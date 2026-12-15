package dev.omalauncher.digitalassistant.bridge

import dev.omalauncher.digitalassistant.state.AssistantFailure
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.OverlayPhase
import dev.omalauncher.system.devicecontrol.overlay.OverlayHostPlanner
import dev.omalauncher.ui.home.GooseState
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.VoiceSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DigitalAssistantBridgeTest {
    @Test
    fun assistantSubmissionDoesNotReplaceTheDesktopOrANewerDraft() {
        val tab = AgentTab("agy", "agy", "ACP", "/root")
        tab.draft = "дома"
        tab.assistantDraft = "у Петра"
        val draft = tab.assistantDraft
        tab.assistantDraft = "дописываю"
        tab.finishAssistantDraft(draft, draft, sent = true)
        assertEquals("дописываю", tab.assistantDraft)
        tab.finishAssistantDraft("дописываю", "дописываю", sent = true)
        assertEquals("", tab.assistantDraft)
        tab.finishAssistantDraft("", "повтор", sent = false)
        assertEquals("повтор", tab.assistantDraft)
        assertEquals("дома", tab.draft)
    }

    @org.junit.Test
    fun screenOffInvalidatesPriorRecognitionEvenAfterUnlock() {
        val options = dev.omalauncher.voice.VoiceOptions(protected = true)
        val attempt = dev.omalauncher.voice.VoiceAttempt(options, dev.omalauncher.voice.VoiceSource.Assistant)
        org.junit.Assert.assertFalse(attempt.accept(options.copy(screenEpoch = options.screenEpoch + 1), true, true))
    }
    @Test
    fun editingDictationKeepsTheDraftAndOnlyAppendsRecognizedWords() {
        assertEquals("набросок  ", AssistantBridgeMapper.editDictation("набросок  ", " "))
        assertEquals("подготовь встречу", AssistantBridgeMapper.editDictation("подготовь ", " встречу "))
        assertEquals("встреча", AssistantBridgeMapper.editDictation("", "встреча"))
    }

    @Test
    fun terminalFailureBelongsToTheCurrentTurnEvenWithAnOlderReply() {
        val tab = AgentTab("agy", "agy", "ACP", "/root")
        tab.chat.onUserPrompt("first")
        tab.chat.onText("one")
        tab.chat.onDone(null, false)
        tab.gooseState = GooseState.Done
        assertEquals(null, AssistantBridgeMapper.failureFor(tab))
        tab.chat.onUserPrompt("second")
        tab.chat.onDone(null, false)
        assertEquals(AssistantFailure.EmptyAnswer("agy"), AssistantBridgeMapper.failureFor(tab))
        tab.chat.onUserPrompt("third")
        tab.chat.onFailed("session/load timed out")
        tab.gooseState = GooseState.Failed
        assertEquals(AssistantFailure.TimedOut("agy"), AssistantBridgeMapper.failureFor(tab))
        tab.chat.onUserPrompt("fourth")
        tab.chat.onDone("rejected", false)
        assertEquals(AssistantFailure.Detail("rejected"), AssistantBridgeMapper.failureFor(tab))
        tab.chat.onUserPrompt("fifth")
        tab.chat.onText("five")
        tab.chat.onDone(null, false)
        tab.gooseState = GooseState.Done
        assertEquals(null, AssistantBridgeMapper.failureFor(tab))
    }

    @Test
    fun bridgeMapperResolvesModesAcrossAgentPhases() {
        assertEquals(
            PresentationMode.Listening,
            AssistantBridgeMapper.modeFor(VoiceSession.Phase.Approval, true, false, true, false, false),
        )
        assertEquals(PresentationMode.Dialog, AssistantBridgeMapper.modeFor(
            VoiceSession.Phase.Idle, false, false, false, true, true, PresentationMode.Dialog,
        ))
        assertEquals(PresentationMode.Speaking, AssistantBridgeMapper.modeFor(
            VoiceSession.Phase.Idle, false, true, false, true, false,
        ))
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
    fun readingKeepsTheSidePanelOpenAfterSpeechWithoutReopeningACollapsedPanel() {
        fun after(mode: PresentationMode, history: Boolean) = AssistantBridgeMapper.modeFor(
            VoiceSession.Phase.Idle, false, false, false, false, false, mode, history,
        )
        assertEquals(PresentationMode.Dialog, after(PresentationMode.Speaking, true))
        assertEquals(PresentationMode.Dialog, after(PresentationMode.Working, true))
        assertEquals(PresentationMode.Dialog, after(PresentationMode.Dialog, true))
        assertEquals(PresentationMode.Idle, after(PresentationMode.Idle, true))
        assertEquals(PresentationMode.Idle, after(PresentationMode.Listening, false))
    }

    @Test
    fun bridgeMapperExtractsCodeBlock() {
        val md = "Готово:\n```kotlin\nval x = 1\nval y = 2\n```"
        val block = AssistantBridgeMapper.extractCodeBlock(md)
        assertNotNull(block)
        assertEquals("kotlin", block!!.title)
        assertEquals(listOf("val x = 1", "val y = 2"), block.lines)
        assertEquals("Готово:", AssistantBridgeMapper.stripCodeBlocks(md))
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
    fun deviceOverlayPlannerIgnoresVirtualScreens() {
        val session = DeviceSessionUiState(active = true, mode = DisplayMode.Virtual, phase = OverlayPhase.Acting)
        val plan = OverlayHostPlanner().plan(dev.omalauncher.system.devicecontrol.DeviceControlUiState(listOf(session), session.sessionId))
        assertFalse(plan.mountMainEdge)
        assertFalse(plan.mountConfirm)
    }

    @Test
    fun bridgeMapperExtractsAndStripsOpenUiBlocks() {
        val md = "Вечерний план:\n```openui\nCard(title=\"19:00\")\n```\nГотово!"
        assertEquals("Card(title=\"19:00\")", AssistantBridgeMapper.extractOpenUiBlock(md))
        assertEquals("Вечерний план:\nГотово!", AssistantBridgeMapper.stripOpenUiBlocks(md))
    }
}
