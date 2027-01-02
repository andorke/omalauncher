package dev.omalauncher.assistant

import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.VoiceSession
import dev.omalauncher.voice.live.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class TaskRecoveryTest {
    private lateinit var tempDir: File
    private var nowMs: Long = 50_000L

    @Before
    fun setUp() {
        tempDir = createTempDirectory("task-recovery-test").toFile()
        nowMs = 50_000L
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun newCoordinator(
        onCallStop: (String) -> Unit = {},
        onTransport: () -> Unit = {},
    ): TaskCoordinator {
        val store = AssistantTaskStore(tempDir)
        val index = SourceIndexStore(tempDir)
        val artifacts = TaskArtifactStore(tempDir)
        val reader = TaskSourceReader(index, { emptyList() }, { _, _ -> Result.success("") })
        val discovery = TaskDiscovery { DiscoveryModelResponse("{\"proposals\":[]}") }
        val runner =
            TaskRunner(
                artifactStore = artifacts,
                transport = { _, _, _, _ ->
                    onTransport()
                    TaskTransportResult("""{"summary":"ok","claimedComplete":true,"observedFacts":["done"]}""")
                },
                clock = { nowMs },
            )
        return TaskCoordinator(
            store = store,
            sourceIndexStore = index,
            artifactStore = artifacts,
            sourceReader = reader,
            discovery = discovery,
            runner = runner,
            sandboxBaseDir = tempDir,
            clock = { nowMs },
            onCallStopped = onCallStop,
        )
    }

    @Test fun interruptedDecisionsAreNeverReplayedOrReportedAsVerified() {
        val owner = newCoordinator()
        val job = owner.beginCallTask("batch", "compare", "agy", RunBudget())!!
        val list = listOf(DecisionStage.Verified, DecisionStage.Checking, DecisionStage.Queued).mapIndexed { i, stage ->
            TaskDecision("r$i", "Option $i", "keep", stage)
        }
        val claim = owner.updateCallTask(job, "compare", TaskStatus.Waiting, 1, decisions = list)!!
        assertNull(owner.updateCallTask(job, "compare", TaskStatus.Waiting, 2, decisions = emptyList()))
        val saved = AssistantTaskStore(tempDir).load().runs.single()
        assertEquals(claim, saved)
        assertEquals(job.taskRevision, saved.taskRevision)
        val restored = newCoordinator()
        val interrupted = restored.recoverAfterCrash().single()
        assertEquals(listOf(DecisionStage.Verified, DecisionStage.Unconfirmed, DecisionStage.Unconfirmed),
            interrupted.decisions.map { it.stage })
        assertNull(restored.updateCallTask(saved, "compare", TaskStatus.Completed, 1, "late"))
        val next = restored.beginCallTask("another", "review", "codex", RunBudget())!!
        restored.updateCallTask(next, "review", TaskStatus.Waiting, 0, decisions = list)
        restored.stopCallTask(next.taskId)
        val stopped = AssistantTaskStore(tempDir).load().runs.single { it.taskId == next.taskId }
        assertEquals(listOf(DecisionStage.Verified, DecisionStage.Unconfirmed, DecisionStage.Cancelled),
            stopped.decisions.map { it.stage })
    }

    @Test fun sharedContextResolvesReferencesWithoutAnActionOrASecondCopyOfTheResult() {
        val coordinator = newCoordinator(onTransport = { error("reference lookup cannot dispatch") })
        val run = coordinator.beginCallTask("order", "Проверить куртку", "agy", RunBudget())!!
        val stamp = CallStamp("previous", false, "", listOf(CallTaskRef("order", "submitted")),
            journal = listOf(dev.omalauncher.voice.live.CallLine("owner", "Вместо дома заберу в Сосновке")))
        val messages = ChatConversationSnapshot("thread", listOf(
            VoiceSession.Entry("you", "Куртка синяя размера M"),
            VoiceSession.Entry("agent", "Артикул JC-09"),
            VoiceSession.Entry("note", "Звонок\\nКуртка ещё на складе", call = stamp),
            VoiceSession.Entry("you", "password=hunter2"),
        ))
        val bridge = AssistantTasksBridge({ coordinator.uiState }, contextChats = { listOf("agy" to messages) })
        fun find(query: String): String = bridge.handle(listOf("context", "0", query)).text
        assertTrue(find("куртк").contains("running"))
        coordinator.updateCallTask(run, "Проверить куртку", TaskStatus.Completed, 1, "Отгружена вчера.", basis = TaskBasis.ToolResult)
        coordinator.createManualTask("Куртка", "Куртка в ремонт")
        val spoken = find("Сосновк")
        assertTrue("Сосновке" in spoken && "order" in spoken && "previous" in spoken && "Отгружена" in spoken)
        val past = find("куртк")
        assertTrue(past.contains("JC-09"))
        assertTrue(past.contains("previous"))
        assertTrue(past.contains("Куртка в ремонт"))
        assertEquals(1, Regex("Отгружена").findAll(past).count())
        assertFalse(find("hunter2").contains("hunter2"))
        assertEquals(1, coordinator.uiState.runs.size)
        val state = coordinator.uiState
        val foreign = AssistantTasksBridge({ state.copy(ownerGeneration = state.ownerGeneration + 1) },
            contextChats = { listOf("agy" to messages) })
        val hidden = foreign.handle(listOf("context")).text
        assertFalse("Отгружена" in hidden || "на складе" in hidden)
        assertFalse("Сосновке" in foreign.handle(listOf("context", "0", "Сосновк")).text)
        val many = messages.copy(entries = (1..9).map { VoiceSession.Entry("you", "Тема $it") })
        val paged = AssistantTasksBridge({ state }, contextChats = { listOf("agy" to many) })
        val first = paged.contextPage("Тема", 0)
        val next = paged.contextPage("Тема", 1)
        assertTrue("Тема 9" in first && "Тема 1" !in first && "\"older\":true" in first)
        assertTrue("Тема 1" in next && "Тема 9" !in next && "\"older\":false" in next)
        var calls = 0
        val switched = AssistantTasksBridge({ state.copy(ownerGeneration = (++calls).toLong()) },
            contextChats = { listOf("agy" to messages) })
        assertEquals("""{"status":"unavailable"}""", switched.contextPage("куртк", 0))
        assertTrue(bridge.handle(listOf("context", Int.MAX_VALUE.toString())).text.contains("empty"))
    }

    @Test fun reportCannotManufactureItsOwnEvidence() {
        val coordinator = newCoordinator()
        val run = coordinator.beginCallTask("receipt", "проверь доставку", "agy", RunBudget())!!
        val attempt = coordinator.updateCallTask(run, "проверь доставку", TaskStatus.Completed, 1,
            "Проверка началась, сведений об итоге пока нет.")!!
        assertFalse(attempt.verificationPassed)
        assertFalse(coordinator.uiState.tasks.getValue("receipt").isTerminal)
        assertTrue(coordinator.uiState.publicationQueue.isEmpty())
    }

    @Test fun ownerCanReadLiveAndCompletedVoiceTasksAfterRestart() {
        val coordinator = newCoordinator()
        val run = coordinator.beginCallTask("check", "Статус заявки", "agy", RunBudget())!!
        fun listed(state: AssistantState) = org.json.JSONObject(
            AssistantTasksBridge({ state }).handle(listOf("list")).text.substringAfter('\n')
        ).getJSONArray("tasks")
        assertEquals(1, listed(coordinator.uiState).length())
        val observation = "Заявка на согласовании у охраны."
        val end = coordinator.updateCallTask(run, "Статус заявки", TaskStatus.Completed, 1, observation, basis = TaskBasis.ToolResult)!!
        assertTrue(end.verificationPassed)
        val restored = newCoordinator()
        val state = restored.uiState
        assertTrue(listed(state).getJSONObject(0).getBoolean("hasResult"))
        val show = AssistantTasksBridge({ state }).handle(listOf("show", "check"))
        val result = org.json.JSONObject(show.text.substringAfter('\n')).getJSONObject("result")
        assertEquals(observation, result.getString("summary"))
        assertTrue(result.getBoolean("verified"))
        assertEquals(1, restored.readyHelpSummary().readyCount)
        val changedOwner = state.copy(ownerGeneration = state.ownerGeneration + 1)
        assertEquals(0, listed(changedOwner).length())
        val hidden = AssistantTasksBridge({ changedOwner }).handle(listOf("show", "check"))
        assertFalse(observation in hidden.text)
        assertEquals(0, listed(state.copy(runs = emptyList())).length())
    }

    @Test fun voiceHistoryFollowsOnlyTheReceiptsInThisConversationAndDoesNotRerunChecks() {
        val coordinator = newCoordinator(onTransport = { error("status must not dispatch") })
        val tab = AgentTab("agy", "AGY", "acp", "/root")
        val run = coordinator.beginCallTask("old", "Сверить заявку", "agy", RunBudget())!!
        fun history() = CallHistory(coordinator.uiState, tab) { null }
        assertNull(history().status("old"))
        val mark = CallStamp("previous", false, "", listOf(CallTaskRef("old", "submitted")))
        tab.transcript.add(VoiceSession.Entry("note", "summary", call = mark))
        assertEquals("running", history().status("old")!!.getString("status"))
        coordinator.updateCallTask(run, "Сверить заявку", TaskStatus.Completed, 1, "Жду подтверждения.", TaskRunStatus.PARTIAL)
        val state = newCoordinator().uiState
        assertFalse(state.tasks.getValue("old").isTerminal)
        val restored = CallHistory(state, tab) { null }
        val record = restored.page("заяв").getJSONArray("tasks").getJSONObject(0)
        assertEquals("submitted", record.getString("status"))
        assertEquals("Жду подтверждения.", record.getString("finding"))
        assertEquals("empty", restored.page("нет").getString("status"))
        assertNull(CallHistory(state.copy(ownerGeneration = state.ownerGeneration + 1), tab) { null }.status("old"))
        tab.transcript.clear()
        assertNull(history().status("old"))
    }

    @Test fun finishedCallTaskDoesNotStayInTheOwnersQuestions() {
        val coordinator = newCoordinator()
        val run = coordinator.beginCallTask("c", "read", "agy", RunBudget())!!
        val question = coordinator.updateCallTask(run, "read", TaskStatus.NeedsInput, 1)!!
        assertTrue(question.isActive)
        val done = coordinator.updateCallTask(question, "read", TaskStatus.Completed, 2, "Заряд 83%.", basis = TaskBasis.ToolResult)!!
        assertEquals(TaskRunStatus.SUCCEEDED, done.status)
        val task = coordinator.uiState.tasks.getValue("c")
        assertEquals(TaskStatus.Completed, task.status)
        assertEquals(false, task.result?.partial)
        coordinator.stopCallTask("c")
        assertEquals(TaskStatus.Completed, coordinator.uiState.tasks["c"]?.status)
        assertNull(coordinator.updateCallTask(done, "read", TaskStatus.Completed, 2, "повтор"))
    }

    @Test fun uncertainCallDoesNotRecordRejectionOrReplayOnRestart() {
        val coordinator = newCoordinator()
        for (state in listOf(TaskRunStatus.PARTIAL, TaskRunStatus.INTERRUPTED, TaskRunStatus.FAILED)) {
            val run = coordinator.beginCallTask(state.name, "test", "agy", RunBudget())!!
            val step = if (state == TaskRunStatus.PARTIAL) "Заявка принята." else null
            val blocker = if (step == null) "Не удалось получить ответ." else null
            val result = coordinator.updateCallTask(run, "test", TaskStatus.Blocked, 2, step, state, blocker)!!
            assertEquals(blocker, coordinator.uiState.tasks.getValue(state.name).blockDetail)
            assertEquals(state, result.status)
            assertFalse(result.isActive)
            assertFalse(result.verificationPassed)
            assertFalse(coordinator.uiState.tasks.getValue(state.name).hasVerifiedResult)
            if (step != null) assertEquals(true, coordinator.uiState.tasks.getValue(state.name).result?.partial)
            assertNull(coordinator.updateCallTask(run, "test", TaskStatus.Completed, 3, "late"))
        }
        assertTrue(newCoordinator().recoverAfterCrash().isEmpty())
    }

    @Test fun liveTasksRejectLateResultsAfterRevisionCancelAndRestart() {
        val stopped = mutableListOf<String>()
        val coordinator = newCoordinator(onCallStop = { stopped += it })
        val first = coordinator.beginCallTask("a", "initial", "agy", RunBudget())!!
        assertNull(coordinator.beginCallTask("a", "duplicate", "agy", RunBudget()))
        val changed = coordinator.updateCallTask(first, "updated", TaskStatus.Waiting, 1)!!
        assertNull(coordinator.updateCallTask(first, "initial", TaskStatus.NeedsInput, 1, "late"))
        val second = coordinator.beginCallTask("b", "parallel", "codex", RunBudget())!!
        coordinator.stopCallTask("b")
        coordinator.stopCallTask("b")
        assertEquals(listOf("b"), stopped)
        assertEquals(TaskStatus.Cancelled, coordinator.uiState.tasks["b"]?.status)
        assertTrue(coordinator.uiState.runs.single { it.taskId == "a" }.isActive)
        assertNull(coordinator.updateCallTask(second, "parallel", TaskStatus.NeedsInput, 1, "late"))
        val restored = newCoordinator()
        val interrupted = restored.recoverAfterCrash()
        assertEquals(changed.runId, interrupted.single().runId)
        assertEquals(TaskStatus.Blocked, restored.uiState.tasks["a"]?.status)
        assertEquals(TaskStatus.Cancelled, restored.uiState.tasks["b"]?.status)
    }

    @Test
    fun concurrentClaimsAllowOnlyOneActiveRunPerTaskAndAppWide() {
        val coordinator = newCoordinator()
        coordinator.setBackgroundEnabled(true)
        val task1 = coordinator.createManualTask("Task 1", "Goal 1", allowBackground = true)!!
        val task2 = coordinator.createManualTask("Task 2", "Goal 2", allowBackground = true)!!

        val claim1 = coordinator.claimRun(task1.taskId, RunOrigin.BACKGROUND_FOLLOW_THROUGH, "claude")
        assertNotNull(claim1)

        val dupSameTask = coordinator.claimRun(task1.taskId, RunOrigin.BACKGROUND_FOLLOW_THROUGH, "claude")
        assertNull(dupSameTask)

        val secondBgTask = coordinator.claimRun(task2.taskId, RunOrigin.BACKGROUND_FOLLOW_THROUGH, "claude")
        assertNull(secondBgTask)

        val manualOtherTask = coordinator.claimRun(task2.taskId, RunOrigin.USER_MANUAL, "claude")
        assertNotNull(manualOtherTask)
    }

    @Test
    fun crashBetweenArtifactWriteAndStateCommitReconcilesWithoutRerunningModel() =
        runBlocking {
            val firstInstance = newCoordinator()
            val task =
                firstInstance.createManualTask(
                    title = "Draft summary",
                    goal = "Write summary markdown",
                    criterion = CompletionCriterion(CompletionCriterionKind.ARTIFACT_FILE, "Summary with budget", requiredKeywords = listOf("budget")),
                )!!
            val claimed = firstInstance.claimRun(task.taskId, RunOrigin.USER_MANUAL, "claude")!!
            val written =
                firstInstance.artifactStore.writeArtifact(
                    taskId = task.taskId,
                    runId = claimed.runId,
                    proposedName = "summary.md",
                    kind = ArtifactKind.MARKDOWN,
                    content = "# Meeting summary\nAgreed budget: 400 EUR.",
                    nowMs = nowMs + 100L,
                )
            assertTrue(written is ArtifactWriteResult.Written)

            var modelCallsAfterRestart = 0
            val restarted = newCoordinator(onTransport = { modelCallsAfterRestart++ })
            val recovered = restarted.recoverAfterCrash()
            assertEquals(1, recovered.size)
            assertEquals(TaskRunStatus.SUCCEEDED, recovered.single().status)
            assertTrue(recovered.single().verificationPassed)
            assertEquals(0, modelCallsAfterRestart)

            val state = restarted.store.snapshot()
            assertEquals(TaskStatus.Completed, state.tasks[task.taskId]?.status)
            assertEquals(CompletionEvidenceKind.ARTIFACT_VERIFIED, state.tasks[task.taskId]?.result?.completionEvidence?.kind)
            assertTrue(state.ownerGeneration > claimed.ownerGeneration)
        }

    @Test
    fun crashWithoutArtifactMarksRunInterruptedAndRejectsLateAnswerAfterPauseOrDelete() {
        val firstInstance = newCoordinator()
        val task = firstInstance.createManualTask("Check", "Check flight prices")!!
        val claimed = firstInstance.claimRun(task.taskId, RunOrigin.USER_MANUAL, "claude")!!

        val restarted = newCoordinator()
        val recovered = restarted.recoverAfterCrash()
        assertEquals(1, recovered.size)
        assertEquals(TaskRunStatus.INTERRUPTED, recovered.single().status)
        assertEquals(TaskStatus.Ready, restarted.store.snapshot().tasks[task.taskId]?.status)

        val staleApply =
            AssistantTaskLifecycle.applyRunOutcome(
                task = restarted.store.snapshot().tasks.getValue(task.taskId),
                run = claimed,
                currentOwnerGeneration = restarted.store.snapshot().ownerGeneration,
                candidate = RunOutcomeCandidate(claimedComplete = true, summary = "Ghost reply"),
                nowMs = nowMs + 500L,
            )
        assertNull("stale owner generation must never commit late answer", staleApply)
    }
}
