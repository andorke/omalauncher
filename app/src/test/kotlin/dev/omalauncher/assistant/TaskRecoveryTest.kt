package dev.omalauncher.assistant

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
        )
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
