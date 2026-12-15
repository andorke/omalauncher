package dev.omalauncher.voice

import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.model.ChatStatus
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
    @Test fun liveReplyResumesAcrossSurfacesButHistoryAndOtherBlocksDoNotReplay() {
        var now = 1000L
        val chat = AgentChatProjection { now }
        chat.onUserPrompt("Сколько стоит?")
        chat.onText("Пётр нашёл")
        val id = chat.state.messages.last().id
        val cursor = checkNotNull(chat.replyCursor(id, "a-$id", 0))
        cursor.visible = "Пётр "
        now += 80L
        chat.onText(" комплект")
        chat.onDone(null, false)
        assertEquals("Пётр ", chat.replyCursor(id, "a-$id", 0)?.visible)
        assertNull(chat.replyCursor(id, "a-$id", 1)?.visible)
        assertNull(chat.replyCursor(id, "a-$id-p1", 0)?.visible)
        now += 3000L
        assertNull(chat.replyCursor(id, "a-$id", 0))
        chat.onUserPrompt("Дальше")
        chat.onText("Новый ответ")
        assertNull(chat.replyCursor(id, "a-$id", 0))
        val next = chat.state.messages.last().id
        chat.reset()
        assertNull(chat.replyCursor(next, "a-$next", 0))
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
        assertEquals(listOf("foss", "play"), AgentChatProjection.questionChoices(proj.state.inputRequests.single()))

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

    @Test
    fun keepsMultiStepTurnCohesiveAndMovesInterimNotesIntoChronology() {
        val proj = AgentChatProjection { 8000L }
        proj.onUserPrompt("Подбери лук по фоткам", now = 8000L)
        proj.onText("Сейчас посмотрю твои фото в галерее.", now = 8100L)
        proj.onStep(Act(Act.Verb.Read, "img1.jpg"), "read img1.jpg", sub = false, callId = "c1", now = 8200L)
        proj.onStepUpdate(callId = "c1", done = true, now = 8300L)
        proj.onText("Нашёл кроссовки, сверяю куртки.", now = 8400L)
        proj.onStep(Act(Act.Verb.Read, "img2.jpg"), "read img2.jpg", sub = false, callId = "c2", now = 8500L)
        proj.onStepUpdate(callId = "c2", done = true, now = 8600L)
        proj.onText("Вот итоговый лук из пяти фото.", now = 8700L)
        proj.onDone(error = null, cancelled = false, now = 8900L)

        assertEquals(2, proj.state.messages.size)
        val assistant = proj.state.messages[1]
        assertEquals("Вот итоговый лук из пяти фото.", assistant.text)
        val log = proj.messageChronology[assistant.id].orEmpty()
        assertEquals(4, log.size)
        assertEquals(DeckTurnLogEntry.InterimNote("Сейчас посмотрю твои фото в галерее."), log[0])
        assertTrue(log[1] is DeckTurnLogEntry.Step)
        assertEquals(DeckTurnLogEntry.InterimNote("Нашёл кроссовки, сверяю куртки."), log[2])
        assertTrue(log[3] is DeckTurnLogEntry.Step)
    }

    @Test
    fun restoresLastInterimNoteIfTurnFinishesWithoutFinalText() {
        val proj = AgentChatProjection { 9000L }
        proj.onUserPrompt("Проверь", now = 9000L)
        proj.onText("Готово, запускаю финальную проверку.", now = 9100L)
        proj.onStep(Act(Act.Verb.Run, "check"), "run check", sub = false, callId = "c1", now = 9200L)
        proj.onDone(error = null, cancelled = false, now = 9300L)

        val assistant = proj.state.messages[1]
        assertEquals("Готово, запускаю финальную проверку.", assistant.text)
        assertEquals(1, proj.messageChronology[assistant.id]?.size)
    }

    @Test
    fun marksSystemNotesSeparatelyAndGroupsHydratedUserAndAssistantBlocks() {
        val proj = AgentChatProjection { 10_000L }
        proj.onNote("Сессия переподключена", now = 10_000L)
        val liveNote = proj.state.messages.single()
        assertEquals("Сессия переподключена", liveNote.text)
        assertEquals(true, proj.systemNoteMessageIds[liveNote.id])

        proj.hydrateFromTranscript(
            listOf(
                VoiceSession.Entry("you-image", "/tmp/u1.jpg|/root/u1.jpg"),
                VoiceSession.Entry("you-file", "/tmp/spec.pdf|/root/spec.pdf|application/pdf|spec.pdf|1024"),
                VoiceSession.Entry("you", "Вот фотка и файл"),
                VoiceSession.Entry("note", "✓ read u1.jpg"),
                VoiceSession.Entry("image", "/tmp/out1.jpg|/root/out1.jpg"),
                VoiceSession.Entry("image", "/tmp/out2.jpg|/root/out2.jpg"),
                VoiceSession.Entry("agent", "Собрал обе картинки"),
                VoiceSession.Entry("note", "Ход отменён"),
                VoiceSession.Entry("you", "Второй вопрос"),
            ),
        )
        assertEquals(4, proj.state.messages.size)
        val user1 = proj.state.messages[0]
        assertEquals(Role.USER, user1.role)
        assertEquals("Вот фотка и файл", user1.text)
        assertEquals(2, user1.parts.filterIsInstance<dev.ai.elements.core.model.FilePart>().size)

        val assistant1 = proj.state.messages[1]
        assertEquals(Role.ASSISTANT, assistant1.role)
        assertEquals("Собрал обе картинки", assistant1.text)
        assertEquals(2, assistant1.parts.filterIsInstance<dev.ai.elements.core.model.FilePart>().size)
        assertEquals(1, proj.messageChronology[assistant1.id]?.size)

        val sysNote = proj.state.messages[2]
        assertEquals("Ход отменён", sysNote.text)
        assertEquals(true, proj.systemNoteMessageIds[sysNote.id])

        assertEquals("Второй вопрос", proj.state.messages[3].text)
    }

    @Test
    fun hydratesPersistedPlansAcrossRestarts() {
        val proj = AgentChatProjection { 8000L }
        val steps =
            listOf(
                PlanStep("step-0", "Read protocol", PlanStepStatus.Completed),
                PlanStep("step-1", "Skip legacy", PlanStepStatus.Skipped),
                PlanStep("step-2", "Verify on device", PlanStepStatus.Completed, "Testing live"),
            )
        proj.hydrateFromTranscript(
            listOf(
                VoiceSession.Entry("you", "Почини план"),
                VoiceSession.Entry("plan", encodePlanSteps(steps)),
                VoiceSession.Entry("agent", "Готово."),
            ),
        )
        assertEquals(2, proj.state.messages.size)
        val assistant = proj.state.messages[1]
        assertEquals("Готово.", assistant.text)
        assertEquals(steps, proj.messagePlans[assistant.id])
    }

    @Test
    fun autoApprovedAndDuplicateCallIdsDoNotInflateParallelSubagentStepCount() {
        val proj = AgentChatProjection { 9000L }
        proj.onUserPrompt("Открой Ozon и Лавку", now = 9000L)
        val assistantId = proj.state.messages.last().id

        proj.onStep(
            act = Act(Act.Verb.Tool, "device_open"),
            label = "device_open",
            sub = false,
            callId = "tc-1",
            detail = "",
            now = 9100L,
        )
        proj.onAutoApproved(
            act = Act(Act.Verb.Tool, "device_open"),
            label = "device_open",
            detail = "",
            callId = "tc-1",
            now = 9110L,
        )
        proj.onStep(
            act = Act(Act.Verb.Tool, "device_swipe"),
            label = "device_swipe",
            sub = false,
            callId = "tc-2",
            detail = "",
            now = 9200L,
        )
        proj.onStepUpdate(callId = "tc-2", done = true, now = 9250L)
        proj.onAutoApproved(
            act = Act(Act.Verb.Tool, "device_open"),
            label = "device_open",
            detail = "",
            callId = "tc-1",
            now = 9260L,
        )
        proj.onStep(
            act = Act(Act.Verb.Tool, "device_open"),
            label = "device_open",
            sub = false,
            callId = "tc-1",
            detail = "ru.ozon.app.android",
            now = 9270L,
        )

        val assistant = proj.state.messages.last()
        val toolParts = assistant.parts.filterIsInstance<ToolPart>()
        assertEquals(2, toolParts.size)
        assertEquals(2, proj.messageChronology[assistantId]?.size)
    }
}
