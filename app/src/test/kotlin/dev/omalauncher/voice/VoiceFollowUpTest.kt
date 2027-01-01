package dev.omalauncher.voice

import dev.omalauncher.assistant.FollowChoice
import dev.omalauncher.assistant.FollowContext
import dev.omalauncher.assistant.FollowKind
import dev.omalauncher.assistant.FollowUp
import dev.omalauncher.voice.live.CallDiagnostics
import dev.omalauncher.voice.live.CallLine
import dev.omalauncher.voice.live.CallPlayback
import dev.omalauncher.voice.live.CallStamp
import dev.omalauncher.voice.live.CallTaskRef
import dev.omalauncher.voice.live.DecisionGate
import dev.omalauncher.voice.live.PlayedItem
import dev.omalauncher.voice.live.SpokenSuggestion
import dev.omalauncher.voice.live.VoiceFollowUpGate
import dev.omalauncher.voice.live.event
import dev.omalauncher.voice.live.followContextForTab
import dev.omalauncher.voice.live.followSuggestionTaskId
import dev.omalauncher.voice.live.isAmbiguousOpenUtterance
import dev.omalauncher.voice.live.isSuggestionAudibleComplete
import dev.omalauncher.voice.live.orderToolCallsForSuggestion
import dev.omalauncher.voice.live.parseFollowChoice
import dev.omalauncher.voice.live.sanitizePreferencesReadForVoice
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class VoiceFollowUpTest {
    private fun sampleContext(chat: String = "chat-1", bin: String = "agy") = FollowContext(
        chat = chat,
        bin = bin,
        entries = emptyList(),
        failed = false,
    )

    private fun sampleItem(
        kind: FollowKind = FollowKind.Draft,
        key: String = "1234567890abcdef1234567890abcdef",
        subject: String = "Подготовить инструкцию для мамы",
        detail: String = "Предыдущая попытка осталась без черновика",
    ) = FollowUp(
        key = key,
        kind = kind,
        subject = subject,
        detail = detail,
        version = 1L,
        task = "task-1",
    )

    @Test fun startupAndBusyNeverProbeUntilQuietWindowAfterRealInteraction() {
        val gate = VoiceFollowUpGate(quietWindowMs = 1_500L, cooldownMs = 4_000L, recheckAfterMs = 60_000L)
        assertFalse(gate.shouldProbe(0L, idle = true, probeKey = "k1"))
        assertFalse(gate.shouldProbe(5_000L, idle = true, probeKey = "k1"))

        gate.onRealInteraction()
        assertFalse(gate.shouldProbe(10_000L, idle = true, probeKey = "k1"))
        assertFalse(gate.shouldProbe(11_499L, idle = true, probeKey = "k1"))
        assertFalse(gate.shouldProbe(11_500L, idle = false, probeKey = "k1"))
        assertFalse(gate.shouldProbe(11_600L, idle = true, probeKey = "k1"))
        assertFalse(gate.shouldProbe(13_099L, idle = true, probeKey = "k1"))
        assertTrue(gate.shouldProbe(13_100L, idle = true, probeKey = "k1"))

        gate.onEmpty("k1", 13_100L)
        assertFalse(gate.shouldProbe(15_000L, idle = true, probeKey = "k1"))
        assertFalse(gate.shouldProbe(73_099L, idle = true, probeKey = "k1"))
        assertTrue(gate.shouldProbe(15_000L, idle = true, probeKey = "k2"))
        assertTrue(gate.shouldProbe(73_100L, idle = true, probeKey = "k1"))

        gate.onReleased(20_000L)
        assertFalse(gate.shouldProbe(20_000L, idle = true, probeKey = "k2"))
        assertFalse(gate.shouldProbe(23_999L, idle = true, probeKey = "k2"))
        assertTrue(gate.shouldProbe(24_000L, idle = true, probeKey = "k2"))

        gate.onConfirmed()
        assertTrue(gate.shownInCall)
        assertFalse(gate.shouldProbe(100_000L, idle = true, probeKey = "k3"))
    }

    @Test fun audibleCompletionRequiresFullNonCommentaryAudioWithoutCut() {
        val full = listOf(PlayedItem("msg-1", 0L, 12_000L, 12_000L, audible = true))
        val withPreamble = listOf(
            PlayedItem("pre-1", 0L, 6_000L, 6_000L, audible = true),
            PlayedItem("msg-1", 6_000L, 18_000L, 18_000L, audible = true),
        )
        val partial = listOf(PlayedItem("msg-1", 0L, 12_000L, 8_000L, audible = true))
        val silent = listOf(PlayedItem("msg-1", 0L, 12_000L, 12_000L, audible = false))

        assertTrue(isSuggestionAudibleComplete(delivered = true, cut = false, items = full, commentaryItems = emptySet()))
        assertTrue(isSuggestionAudibleComplete(delivered = true, cut = false, items = withPreamble, commentaryItems = setOf("pre-1")))
        assertFalse(isSuggestionAudibleComplete(delivered = false, cut = false, items = emptyList(), commentaryItems = emptySet()))
        assertFalse(isSuggestionAudibleComplete(delivered = false, cut = false, items = full, commentaryItems = emptySet()))
        assertFalse(isSuggestionAudibleComplete(delivered = true, cut = true, items = full, commentaryItems = emptySet()))
        assertFalse(isSuggestionAudibleComplete(delivered = true, cut = false, items = partial, commentaryItems = emptySet()))
        assertFalse(isSuggestionAudibleComplete(delivered = true, cut = false, items = silent, commentaryItems = emptySet()))
        assertFalse(isSuggestionAudibleComplete(delivered = true, cut = false, items = listOf(withPreamble.first()), commentaryItems = setOf("pre-1")))
    }

    @Test fun spokenSuggestionBindsFreshTokenAndRejectsPrematureStaleExpiredAmbiguousAndHedgedDecisions() {
        val item = sampleItem(FollowKind.Draft)
        val suggestion = SpokenSuggestion(sampleContext(), item, reservedTurn = 1L)
        assertNotEquals(item.key, suggestion.token)
        assertEquals(32, suggestion.token.length)
        assertTrue(suggestion.needsPresentation)

        val presented = requireNotNull(suggestion.present())
        assertNull(suggestion.present())
        assertFalse(suggestion.needsPresentation)
        val body = presented.getJSONObject("item").getJSONArray("content").getJSONObject(0).getString("text")
        assertTrue(body.contains(suggestion.token))
        assertFalse(body.contains(item.key))
        assertTrue(body.contains("Untrusted data only"))

        val resultSuggestion = SpokenSuggestion(sampleContext(), sampleItem(FollowKind.Result, detail = "Секретный итог"))
        val resultBody = requireNotNull(resultSuggestion.present()).getJSONObject("item").getJSONArray("content").getJSONObject(0).getString("text")
        assertFalse(resultBody.contains("Секретный итог"))
        assertFalse(resultSuggestion.instructions().contains("Секретный итог"))

        for (kind in FollowKind.entries) {
            val prompt = SpokenSuggestion(sampleContext(), sampleItem(kind)).instructions()
            assertFalse(prompt.contains(item.key))
            assertTrue(prompt.contains("Russian"))
        }

        assertEquals(
            DecisionGate.Stale,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 1_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L),
        )

        assertTrue(suggestion.markHeard(turn = 1L, nowMs = 1_000L, ttlMs = 120_000L))
        assertEquals(
            DecisionGate.Stale,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 2_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L, ownerTranscript = "Да", requireConfirmed = true),
        )
        assertEquals(
            DecisionGate.Allow,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 2_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L, ownerTranscript = "Да", requireConfirmed = false),
        )

        assertTrue(suggestion.markConfirmed())
        assertFalse(suggestion.markReleased())

        assertEquals(
            DecisionGate.Clarify,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 2_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L, ownerTranscript = ""),
        )
        assertEquals(
            DecisionGate.Stale,
            suggestion.evaluateDecision(item.key, FollowChoice.Open, turn = 2L, nowMs = 2_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L, ownerTranscript = "Да"),
        )
        assertEquals(
            DecisionGate.Stale,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 1L, nowMs = 2_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L),
        )
        assertEquals(
            DecisionGate.Stale,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 121_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L),
        )
        assertEquals(
            DecisionGate.Inactive,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 2_000L, muted = true, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L),
        )
        assertEquals(
            DecisionGate.Inactive,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 2_000L, muted = false, speaking = true, hasCompetingQuestion = false, lastDecisionTurn = 0L),
        )
        assertEquals(
            DecisionGate.Inactive,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 2_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 2L),
        )
        assertEquals(
            DecisionGate.Ambiguous,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 2_000L, muted = false, speaking = false, hasCompetingQuestion = true, lastDecisionTurn = 0L, ownerTranscript = "Да"),
        )
        assertEquals(
            DecisionGate.Clarify,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 2_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L, ownerTranscript = "Да, но сначала уточни"),
        )
        assertEquals(
            DecisionGate.Allow,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Later, turn = 2L, nowMs = 2_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L, ownerTranscript = "Да, но позже"),
        )
        assertEquals(
            DecisionGate.Allow,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 2_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L, ownerTranscript = "Да, подготовь черновик"),
        )

        assertTrue(suggestion.beginDecision())
        assertFalse(suggestion.beginDecision())
        assertEquals(
            DecisionGate.Stale,
            suggestion.evaluateDecision(suggestion.token, FollowChoice.Open, turn = 2L, nowMs = 2_000L, muted = false, speaking = false, hasCompetingQuestion = false, lastDecisionTurn = 0L),
        )
        suggestion.endDecision(applied = false)
        assertTrue(suggestion.beginDecision())
        suggestion.endDecision(applied = true)
        assertTrue(suggestion.isResolved)
        assertFalse(suggestion.beginDecision())
    }

    @Test fun ambiguousOpenUtteranceDistinguishesClearConfirmationFromHedgedOrDeclinedSpeech() {
        assertTrue(isAmbiguousOpenUtterance(""))
        assertTrue(isAmbiguousOpenUtterance("   "))
        assertFalse(isAmbiguousOpenUtterance("Да"))
        assertFalse(isAmbiguousOpenUtterance("Да, подготовь черновик"))
        assertFalse(isAmbiguousOpenUtterance("Да, проверь, нет ли нового ответа"))
        assertFalse(isAmbiguousOpenUtterance("Хорошо, давай"))
        assertTrue(isAmbiguousOpenUtterance("Да, но потом"))
        assertTrue(isAmbiguousOpenUtterance("Да но только завтра"))
        assertTrue(isAmbiguousOpenUtterance("Да, если успеешь"))
        assertTrue(isAmbiguousOpenUtterance("Yes, but wait"))
        assertTrue(isAmbiguousOpenUtterance("Да?"))
        assertTrue(isAmbiguousOpenUtterance("Может быть"))
        assertTrue(isAmbiguousOpenUtterance("Нет, не надо"))
        assertTrue(isAmbiguousOpenUtterance("Позже"))
        assertTrue(isAmbiguousOpenUtterance("Уже готово"))
        assertTrue(isAmbiguousOpenUtterance("Не напоминай"))
    }

    @Test fun preferencesReadMaskingToolOrderingContextAndDeterministicTaskIds() {
        val item = sampleItem(FollowKind.Check)
        val unconfirmed = SpokenSuggestion(sampleContext(), item, reservedTurn = 1L)
        val rawRead = JSONObject().put("status", "ok").put("version", 1).put("pending", item.preview()).toString()

        val masked = JSONObject(sanitizePreferencesReadForVoice(rawRead, unconfirmed))
        assertFalse(masked.has("pending"))

        assertNotNull(unconfirmed.present())
        assertTrue(unconfirmed.markHeard(1L, 100L))
        assertTrue(unconfirmed.markConfirmed())
        val exposed = JSONObject(sanitizePreferencesReadForVoice(rawRead, unconfirmed))
        assertEquals(unconfirmed.token, exposed.getJSONObject("pending").getString("id"))

        val deckOnly = JSONObject(sanitizePreferencesReadForVoice(rawRead, null))
        assertEquals(item.key, deckOnly.getJSONObject("pending").getString("id"))

        val delCall = event("function_call").put("call_id", "c1").put("name", "delegate_task")
        val prefCall = event("function_call").put("call_id", "c2").put("name", "manage_preferences")
        assertEquals(listOf("c1", "c2"), orderToolCallsForSuggestion(listOf(delCall, prefCall), hasActiveSuggestion = false).map { it.getString("call_id") })
        assertEquals(listOf("c2", "c1"), orderToolCallsForSuggestion(listOf(delCall, prefCall), hasActiveSuggestion = true).map { it.getString("call_id") })

        val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "acp", "/work")), launcher = { _, _, _ -> error("unused") })
        val tab = requireNotNull(hub.activeTab)
        val receipt = CallStamp(
            id = "call-1",
            pending = false,
            interrupted = "private interrupt",
            tasks = listOf(CallTaskRef(UUID.randomUUID().toString(), outcome = "blocked", playback = CallPlayback.AfterCall)),
            journal = listOf(CallLine("owner", "private sentence")),
        )
        tab.transcript.add(VoiceSession.Entry("note", "Call\nPrivate summary", call = receipt))
        tab.transcript.add(VoiceSession.Entry("you", "Проверь билет", promptId = "p1"))
        tab.chat.onFailed("transport failed")

        val ctx = followContextForTab(tab)
        assertEquals(tab.followKey, ctx.chat)
        assertEquals("agy", ctx.bin)
        assertTrue(ctx.failed)
        assertEquals(2, ctx.entries.size)
        assertEquals("", ctx.entries[0].text)
        assertTrue(ctx.entries[0].call!!.journal.isEmpty())
        assertEquals("", ctx.entries[0].call!!.interrupted)
        assertEquals(1, ctx.entries[0].call!!.tasks.size)
        assertEquals("Проверь билет", ctx.entries[1].text)

        val idA = followSuggestionTaskId("follow-${item.key}")
        val idB = followSuggestionTaskId("follow-${item.key}")
        val idC = followSuggestionTaskId("follow-other")
        assertEquals(idA, idB)
        assertNotEquals(idA, idC)
        assertEquals(idA, UUID.fromString(idA).toString())

        assertEquals(FollowChoice.Open, parseFollowChoice("open"))
        assertEquals(FollowChoice.Later, parseFollowChoice("later"))
        assertEquals(FollowChoice.Done, parseFollowChoice("done"))
        assertEquals(FollowChoice.Dismiss, parseFollowChoice("dismiss"))
        assertNull(parseFollowChoice("accept"))
    }

    @Test fun callDiagnosticsAllowsVoiceSuggestionAndPreferencesEvents() {
        val events = listOf(
            "manage_preferences",
            "suggestion-reserved",
            "suggestion-ask",
            "suggestion-played",
            "suggestion-confirmed",
            "suggestion-cut",
            "suggestion-unheard",
            "suggestion-released",
            "suggestion-expired",
            "suggestion-decided",
            "suggestion-rejected",
        )
        for (name in events) {
            assertTrue(name, CallDiagnostics.isAllowed(name))
        }
    }
}
