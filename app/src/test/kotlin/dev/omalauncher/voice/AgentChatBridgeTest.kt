package dev.omalauncher.voice

import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.model.ChatStatus
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolKind
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.omalauncher.ui.home.AgentDeckMode
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentChatBridgeTest {
    @Test
    fun streamsUserAndAssistantMarkdownAndReasoningParts() {
        var now = 1000L
        val proj = AgentChatProjection { now }

        proj.onUserPrompt("Fix the 120 Hz lag", now = now)
        assertEquals(2, proj.state.messages.size)
        assertEquals(Role.USER, proj.state.messages[0].role)
        assertEquals("Fix the 120 Hz lag", proj.state.messages[0].text)
        assertEquals(ChatStatus.SUBMITTED, proj.state.status)

        now += 500L
        proj.onThinking(now = now)
        assertEquals(ChatStatus.STREAMING, proj.state.status)
        val reasoning0 = proj.state.messages[1].parts.single() as ReasoningPart
        assertTrue(reasoning0.isStreaming)

        now += 1500L
        proj.onText("## Done\n", now = now)
        proj.onText("Cached `DotField`.", now = now + 50L)

        val parts = proj.state.messages[1].parts
        assertEquals(2, parts.size)
        val reasoning1 = parts[0] as ReasoningPart
        assertFalse(reasoning1.isStreaming)
        assertEquals(1500L, reasoning1.durationMs)
        val text1 = parts[1] as TextPart
        assertEquals("## Done\nCached `DotField`.", text1.text)
        assertTrue(text1.isStreaming)

        proj.onDone(error = null, cancelled = false, now = now + 100L)
        assertEquals(ChatStatus.READY, proj.state.status)
        assertFalse((proj.state.messages[1].parts[1] as TextPart).isStreaming)
    }

    @Test
    fun mapsToolStepsAndSubtasksToToolParts() {
        val proj = AgentChatProjection { 1000L }
        proj.onUserPrompt("Check git")
        proj.onStep(Act(Act.Verb.Read, "App.kt"), "read App.kt", sub = false, now = 1100L)

        val running = proj.state.messages.last().parts.single() as ToolPart
        assertEquals(ToolState.INPUT_AVAILABLE, running.state)
        assertEquals(ToolCategory.READ, running.category)
        assertEquals("App.kt", running.location)
        assertEquals(ToolKind.Function, running.kind)

        proj.onStep(Act(Act.Verb.Subtask, "audit"), "subtask audit", sub = true, now = 1200L)
        val parts = proj.state.messages.last().parts
        assertEquals(2, parts.size)
        assertEquals(ToolState.OUTPUT_AVAILABLE, (parts[0] as ToolPart).state)
        val sub = parts[1] as ToolPart
        assertTrue(sub.kind is ToolKind.Delegation)
        assertEquals(ToolState.INPUT_AVAILABLE, sub.state)

        proj.onDone(error = null, cancelled = false, now = 1300L)
        assertEquals(ToolState.OUTPUT_AVAILABLE, (proj.state.messages.last().parts[1] as ToolPart).state)
    }

    @Test
    fun mapsApprovalAndQuestionIntoInteractiveRequests() {
        val proj = AgentChatProjection { 2000L }
        proj.onUserPrompt("Run tests")
        val approval = VoiceSession.Approval("ask-1", Act(Act.Verb.Run, "./gradlew test"), "run ./gradlew test", "run tests", "./gradlew test", "run:gradlew")
        proj.onAsk(approval, now = 2100L)

        val tp = proj.state.messages.last().parts.single() as ToolPart
        assertEquals("ask-1", tp.id)
        assertEquals(ToolState.APPROVAL_REQUESTED, tp.state)
        assertEquals(ToolCategory.EXECUTE, tp.category)

        proj.onApprovalResolved("ask-1", allow = true, now = 2200L)
        assertEquals(ToolState.INPUT_AVAILABLE, (proj.state.messages.last().parts.single() as ToolPart).state)

        val q = VoiceSession.Approval("q-1", Act(Act.Verb.Tool), "Which build?", "Which build?", "", "", listOf("foss", "play"))
        proj.onQuestion(q, now = 2300L)
        assertEquals(1, proj.state.inputRequests.size)
        assertEquals("q-1", proj.state.inputRequests.single().id)

        val extracted = AgentChatProjection.extractAnswer(InputResponse.Accept(buildJsonObject { put("answer", "foss") }))
        assertEquals("foss", extracted)
        assertNull(AgentChatProjection.extractAnswer(InputResponse.Decline))

        proj.onQuestionResolved("q-1", "foss", now = 2400L)
        assertTrue(proj.state.inputRequests.isEmpty())
        assertEquals("foss", proj.state.messages.last().text)
    }

    @Test
    fun handlesCancelFailureAndHydrationCleanly() {
        val proj = AgentChatProjection { 3000L }
        proj.onUserPrompt("Do stuff")
        proj.onStep(Act(Act.Verb.Run, "boom"), "run boom", sub = false, now = 3100L)
        proj.onFailed("exit 1", now = 3200L)

        assertEquals(ChatStatus.ERROR, proj.state.status)
        assertEquals("exit 1", proj.state.error)
        assertEquals(ToolState.OUTPUT_ERROR, (proj.state.messages.last().parts.single() as ToolPart).state)

        proj.onDismissError()
        assertEquals(ChatStatus.READY, proj.state.status)
        assertNull(proj.state.error)

        proj.hydrateFromTranscript(
            listOf(
                VoiceSession.Entry("you", "hi"),
                VoiceSession.Entry("agent", "hello **king**"),
            ),
        )
        assertEquals(2, proj.state.messages.size)
        assertEquals("hi", proj.state.messages[0].text)
        assertEquals("hello **king**", proj.state.messages[1].text)
        assertEquals("hi", proj.lastUserPrompt())
    }

    @Test
    fun collapsedDeckIdMigratesToSplit() {
        assertEquals(AgentDeckMode.Split, AgentDeckMode.fromId("collapsed"))
        assertEquals(AgentDeckMode.Split, AgentDeckMode.fromId("split"))
        assertEquals(AgentDeckMode.Split, AgentDeckMode.fromId(null))
        assertEquals(AgentDeckMode.Full, AgentDeckMode.fromId("full"))
    }
}
