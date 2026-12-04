package dev.omalauncher.voice

import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.model.ChatStatus
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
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
    fun outgoingAnchorChangesOnSendAndIgnoresIncomingImagesAndHistory() {
        val projection = AgentChatProjection { 1000L }
        projection.hydrateFromTranscript(listOf(VoiceSession.Entry("you", "Earlier prompt")))
        assertNull(projection.pendingOutgoingMessageId)

        projection.onUserPrompt("Make a gallery")
        val userId = projection.state.messages.last { it.role == Role.USER }.id
        assertEquals(userId, projection.pendingOutgoingMessageId)
        projection.onImage("/tmp/a.png", "/root/a.png")
        projection.onImage("/tmp/b.png", "/root/b.png")
        assertEquals(userId, projection.pendingOutgoingMessageId)
        assertEquals(2, projection.state.messages.last().parts.filterIsInstance<FilePart>().size)
        assertTrue(projection.consumeOutgoingMessage(userId))
        assertFalse(projection.consumeOutgoingMessage(userId))

        projection.onUserMessage("Another prompt")
        val nextId = projection.state.messages.last().id
        assertFalse(projection.consumeOutgoingMessage(userId))
        assertEquals(nextId, projection.pendingOutgoingMessageId)
        projection.reset()
        assertNull(projection.pendingOutgoingMessageId)
    }

    @Test
    fun hydrationKeepsImageGroupsWithinTranscriptBoundaries() {
        val projection = AgentChatProjection { 1000L }
        projection.hydrateFromTranscript(
            listOf(
                VoiceSession.Entry("image", "/tmp/a.png|/root/a.png"),
                VoiceSession.Entry("image", "/tmp/b.png|/root/b.png"),
                VoiceSession.Entry("note", "✓ run"),
                VoiceSession.Entry("image", "/tmp/c.png|/root/c.png"),
                VoiceSession.Entry("you", "Next turn"),
                VoiceSession.Entry("image", "/tmp/d.png|/root/d.png"),
            ),
        )
        assertEquals(
            listOf(listOf("file:///tmp/a.png", "file:///tmp/b.png"), listOf("file:///tmp/c.png"), listOf("file:///tmp/d.png")),
            projection.state.messages.filter { it.role == Role.ASSISTANT }.map { m -> m.parts.filterIsInstance<FilePart>().map { it.url } },
        )
        assertTrue(projection.state.messages[1].parts.first() is ToolPart)
    }

    @Test
    fun regeneratedImageKeepsItsMessageAndPageIdentity() {
        val projection = AgentChatProjection { 1000L }
        projection.onUserPrompt("Make a gallery")
        projection.onImage("/tmp/a.png", "/root/a.png")
        projection.onImage("/tmp/b.png", "/root/b.png")
        projection.onDone(error = null, cancelled = false)
        val message = projection.state.messages.last()
        val pages = message.parts.filterIsInstance<FilePart>()

        projection.onImage("/tmp/new-b.png", "/root/b.png", replacingLocalPath = "/tmp/b.png")

        assertEquals(2, projection.state.messages.size)
        val updated = projection.state.messages.last()
        assertEquals(message.id, updated.id)
        assertEquals(listOf(pages[0], pages[1].copy(url = "file:///tmp/new-b.png")), updated.parts.filterIsInstance<FilePart>())
    }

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
        assertNull(running.category)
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
        assertNull(tp.category)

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

        proj.hydrateFromTranscript(
            listOf(
                VoiceSession.Entry("you", "disk?"),
                VoiceSession.Entry("note", "✓ df -h"),
                VoiceSession.Entry("note", "✗ bad cmd"),
                VoiceSession.Entry("agent", "**14 GB** free"),
            ),
        )
        assertEquals(2, proj.state.messages.size)
        val assistant = proj.state.messages[1]
        val tools = assistant.parts.filterIsInstance<dev.ai.elements.core.model.ToolPart>()
        assertEquals(2, tools.size)
        assertEquals(ToolState.OUTPUT_AVAILABLE, tools[0].state)
        assertEquals(ToolState.OUTPUT_ERROR, tools[1].state)
        assertEquals("**14 GB** free", assistant.text)
    }

    @Test
    fun collapsedDeckIdMigratesToSplit() {
        assertEquals(AgentDeckMode.Split, AgentDeckMode.fromId("collapsed"))
        assertEquals(AgentDeckMode.Split, AgentDeckMode.fromId("split"))
        assertEquals(AgentDeckMode.Split, AgentDeckMode.fromId(null))
        assertEquals(AgentDeckMode.Full, AgentDeckMode.fromId("full"))
    }

    @Test
    fun tracksToolCallDetailsAndStepUpdates() {
        val proj = AgentChatProjection { 4000L }
        proj.onUserPrompt("check status")
        proj.onStep(
            act = Act(Act.Verb.Run, "git status"),
            label = "run git status",
            sub = false,
            callId = "call-1",
            detail = "git status -sb",
            inputJson = """{"command":"git status -sb","cwd":"/root"}""",
            location = "/root",
            now = 4100L,
        )
        proj.onStepUpdate(
            callId = "call-1",
            output = "## main\n M app/build.gradle.kts",
            done = true,
            now = 4200L,
        )
        val assistant = proj.state.messages.last()
        val tool = assistant.parts.filterIsInstance<ToolPart>().single()
        assertEquals(ToolState.OUTPUT_AVAILABLE, tool.state)
        assertTrue(tool.input?.contains("git status -sb") == true)
        assertEquals("## main\n M app/build.gradle.kts", tool.output)

        proj.onDone(error = null, cancelled = false, now = 6400L)
        assertEquals(2400L, proj.messageDurationsMs[assistant.id])
    }

    @Test
    fun tracksWorkflowPlanUpdatesAndMarksInProgressFailedOnError() {
        val proj = AgentChatProjection { 5000L }
        proj.onUserPrompt("deploy release")
        val assistantId = proj.state.messages.last().id
        proj.onPlanUpdate(
            listOf(
                PlanStep("1", "Build", PlanStepStatus.InProgress),
                PlanStep("2", "Verify", PlanStepStatus.Pending),
            ),
            now = 5100L,
        )
        assertEquals(2, proj.messagePlans[assistantId]?.size)
        proj.onPlanUpdate(
            listOf(
                PlanStep("1", "Build", PlanStepStatus.Completed),
                PlanStep("2", "Verify", PlanStepStatus.InProgress),
            ),
            now = 5300L,
        )
        assertEquals(PlanStepStatus.Completed, proj.messagePlans[assistantId]?.get(0)?.status)
        proj.onDone(error = "build failed", cancelled = false, now = 5600L)
        assertEquals(PlanStepStatus.Completed, proj.messagePlans[assistantId]?.get(0)?.status)
        assertEquals(PlanStepStatus.Failed, proj.messagePlans[assistantId]?.get(1)?.status)
    }

    @Test
    fun hydratesYouFileAndAcceptsAttachmentOnlyUserPrompt() {
        val proj = AgentChatProjection { 7000L }
        proj.hydrateFromTranscript(
            listOf(
                VoiceSession.Entry("you-file", "/tmp/report.pdf|/root/report.pdf|application/pdf|report.pdf|42000"),
                VoiceSession.Entry("agent", "Прочитал отчёт."),
            ),
        )
        val user = proj.state.messages.first()
        val fp = user.parts.filterIsInstance<dev.ai.elements.core.model.FilePart>().single()
        assertEquals("application/pdf", fp.mediaType)
        assertEquals("report.pdf", fp.filename)

        proj.onUserPrompt(
            text = "",
            attachments =
                listOf(
                    DeckAttachment.FileItem(
                        id = "d1",
                        hostFile = java.io.File("/tmp/spec.txt"),
                        guestPath = "/root/spec.txt",
                        displayName = "spec.txt",
                        mime = "text/plain",
                        sizeBytes = 120L,
                    ),
                ),
            now = 7100L,
        )
        val lastUser = proj.state.messages[proj.state.messages.size - 2]
        assertEquals(1, lastUser.parts.filterIsInstance<dev.ai.elements.core.model.FilePart>().size)
    }
}
