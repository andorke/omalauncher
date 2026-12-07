package dev.omalauncher.assistant

import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentSessionHandle
import dev.omalauncher.voice.AgentTabSpec
import dev.omalauncher.voice.ApprovalMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class TaskRunnerTest {
    private lateinit var tempDir: File
    private var nowMs: Long = 100_000L

    @Before
    fun setUp() {
        tempDir = createTempDirectory("task-runner-test").toFile()
        nowMs = 100_000L
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun makeCoordinator(transport: TaskExecutionTransport): TaskCoordinator {
        val store = AssistantTaskStore(tempDir)
        val index = SourceIndexStore(tempDir)
        val artifacts = TaskArtifactStore(tempDir)
        val reader = TaskSourceReader(index, { emptyList() }, { _, _ -> Result.success("") })
        val discovery = TaskDiscovery { DiscoveryModelResponse("{\"proposals\":[]}") }
        val runner = TaskRunner(artifacts, transport, clock = { nowMs })
        return TaskCoordinator(
            store = store,
            sourceIndexStore = index,
            artifactStore = artifacts,
            sourceReader = reader,
            discovery = discovery,
            runner = runner,
            sandboxBaseDir = tempDir,
            clock = { nowMs },
        )
    }

    @Test
    fun isolatedBackgroundRunDoesNotTouchAgentHubTabsQueueOrUserTurns() =
        runBlocking {
            val hub =
                AgentHub(
                    initialSpecs =
                        listOf(
                            AgentTabSpec("agy", "agy", "ACP", "/root"),
                            AgentTabSpec("claude", "claude", "STREAM", "/root"),
                        ),
                    launcher = { _, _, _ ->
                        object : AgentSessionHandle {
                            override fun sendPrompt(text: String) = Unit
                            override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = true
                            override fun sendQuestionAnswer(id: String, answer: String?) = Unit
                            override fun sendCancel() = Unit
                            override fun close() = Unit
                        }
                    },
                )
            hub.setApprovalMode(ApprovalMode.Auto)
            assertEquals("agy", hub.activeBin)
            val initialTurns = hub.tabs.associate { it.bin to it.totalTurns }

            val coordinator =
                makeCoordinator { _, _, _, cb ->
                    cb.onTelemetry(120L, 80L, 0.01)
                    TaskTransportResult(
                        """{"summary":"Draft created","claimedComplete":true,"artifacts":[{"name":"plan.md","kind":"MARKDOWN","content":"# Plan\nBudget ready"}]}""",
                    )
                }
            coordinator.setBackgroundEnabled(true)
            val task =
                coordinator.createManualTask(
                    title = "Plan",
                    goal = "Create plan markdown",
                    criterion = CompletionCriterion(CompletionCriterionKind.ARTIFACT_FILE, "Plan file", requiredKeywords = listOf("Budget")),
                    allowBackground = true,
                )!!

            val env =
                EnvironmentAvailability(
                    linuxReady = true,
                    networkAvailable = true,
                    userAgentBusy = hub.hasActiveUserInteraction(),
                    verifiedBackgroundBin = "claude",
                    verifiedBackgroundVersion = "1.2.0",
                )
            val tick = coordinator.evaluateBackgroundTick(env, systemNotificationsAllowed = false)
            assertTrue(tick is BackgroundTickOutcome.Executed)
            assertEquals(TaskStatus.Completed, (tick as BackgroundTickOutcome.Executed).taskStatus)

            assertEquals("agy", hub.activeBin)
            assertEquals(initialTurns, hub.tabs.associate { it.bin to it.totalTurns })
            assertTrue(hub.tabs.all { it.transcript.isEmpty() && it.queue.isEmpty() })
            assertEquals(120L, coordinator.store.snapshot().totalBackgroundAccounting.providerInputTokens)
            assertEquals(80L, coordinator.store.snapshot().totalBackgroundAccounting.providerOutputTokens)
        }

    @Test
    fun falseDoneFromModelWithoutArtifactDoesNotMarkTaskCompleted() =
        runBlocking {
            val coordinator =
                makeCoordinator { _, _, _, _ ->
                    TaskTransportResult("""{"summary":"Done, everything is ready!","claimedComplete":true,"artifacts":[]}""")
                }
            val task =
                coordinator.createManualTask(
                    title = "Report",
                    goal = "Save JSON report",
                    criterion = CompletionCriterion(CompletionCriterionKind.ARTIFACT_FILE, "JSON report", requiredArtifactKinds = listOf(ArtifactKind.JSON)),
                )!!
            val outcome = coordinator.continueTaskManually(task.taskId, "claude", "1.2.0")
            assertTrue(outcome is TaskRunExecutionOutcome.Finished)
            val saved = coordinator.store.snapshot().tasks.getValue(task.taskId)
            assertEquals(TaskStatus.Waiting, saved.status)
            assertTrue(saved.result?.completionEvidence == null)
            assertTrue(saved.result?.missingCriteria?.contains("missing_required_artifact") == true)
        }

    @Test
    fun pauseOrSourceRevocationMidRunCancelsOperationsAndSuppressesLateResult() =
        runBlocking {
            lateinit var coordinator: TaskCoordinator
            var deniedAfterRevoke = false
            coordinator =
                makeCoordinator { _, _, _, cb ->
                    coordinator.setSourceEnabled("file:notes.md", false)
                    val verdict = cb.onOperation(ProtocolToolRequest(toolName = "Read", targetPath = "/tmp/a"))
                    deniedAfterRevoke = verdict is PolicyVerdict.Deny
                    TaskTransportResult("""{"summary":"Late answer","claimedComplete":true,"observedFacts":["late"]}""")
                }
            coordinator.registerSource("file:notes.md", TaskSourceType.FILE, "Documents/notes.md", "notes.md", enabled = true)
            val task =
                coordinator.createManualTask(
                    title = "Read notes",
                    goal = "Summarize notes",
                    criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "Summary"),
                    sourceIds = setOf("file:notes.md"),
                )!!
            val res = coordinator.continueTaskManually(task.taskId, "claude", "1.2.0")
            assertTrue(deniedAfterRevoke)
            assertTrue(res is TaskRunExecutionOutcome.Cancelled)
            val saved = coordinator.store.snapshot().tasks.getValue(task.taskId)
            assertEquals(TaskStatus.Blocked, saved.status)
            assertEquals(TaskBlockReason.SOURCE_REVOKED, saved.blockReason)
            assertTrue(saved.result == null)
        }

    @Test
    fun exceedingOperationBudgetSavesPartialResultAndDoesNotRetryWithAnotherAgent() =
        runBlocking {
            var executions = 0
            val coordinator =
                makeCoordinator { _, _, _, cb ->
                    executions++
                    cb.onOutputChunk("Partial analysis so far")
                    repeat(RunBudget.DEFAULT_MAX_OPERATIONS + 2) {
                        cb.onOperation(ProtocolToolRequest(toolName = "WebSearch"))
                    }
                    TaskTransportResult("")
                }
            val task =
                coordinator.createManualTask(
                    title = "Research",
                    goal = "Deep comparison",
                    criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "Comparison"),
                    allowWebResearch = true,
                )!!
            val out = coordinator.continueTaskManually(task.taskId, "claude", "1.2.0", TaskExecutionProfile.RESTRICTED_RESEARCH)
            assertEquals(1, executions)
            assertTrue(out is TaskRunExecutionOutcome.Finished)
            val finished = out as TaskRunExecutionOutcome.Finished
            assertEquals(TaskRunStatus.PARTIAL, finished.runStatus)
            assertEquals("limit_exceeded:operations", finished.limitReason)
            val saved = coordinator.store.snapshot().tasks.getValue(task.taskId)
            assertEquals(TaskStatus.Blocked, saved.status)
            assertEquals(TaskBlockReason.LIMIT_EXCEEDED, saved.blockReason)
            assertFalse(saved.result?.artifacts.isNullOrEmpty())
            assertEquals(1, coordinator.store.snapshot().runs.size)
        }
}
