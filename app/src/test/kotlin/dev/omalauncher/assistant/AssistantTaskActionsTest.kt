package dev.omalauncher.assistant

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class AssistantTaskActionsTest {
    private lateinit var tempDir: File
    private var nowMs: Long = 10_000L
    private var modelCalls: Int = 0
    private lateinit var coordinator: TaskCoordinator

    @Before
    fun setUp() {
        tempDir = createTempDirectory("assistant-actions-test").toFile()
        nowMs = 10_000L
        modelCalls = 0
        val store = AssistantTaskStore(tempDir)
        val indexStore = SourceIndexStore(tempDir)
        val artifacts = TaskArtifactStore(tempDir)
        val reader = TaskSourceReader(indexStore, { emptyList() }, { _, _ -> Result.success("") })
        val discovery = TaskDiscovery { DiscoveryModelResponse("{\"proposals\":[]}") }
        val runner =
            TaskRunner(
                artifactStore = artifacts,
                transport = { _, _, _, _ ->
                    modelCalls++
                    TaskTransportResult("{\"summary\":\"ok\",\"claimedComplete\":true,\"observedFacts\":[\"done\"]}")
                },
                clock = { nowMs },
            )
        coordinator =
            TaskCoordinator(
                store = store,
                sourceIndexStore = indexStore,
                artifactStore = artifacts,
                sourceReader = reader,
                discovery = discovery,
                runner = runner,
                sandboxBaseDir = tempDir,
                clock = { nowMs },
            )
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun selectingSourceDoesNotEnableBackgroundOrExpandTaskRights() {
        coordinator.registerSource("chat:claude", TaskSourceType.CHAT_SESSION, "claude", "Claude", enabled = false)
        assertTrue(coordinator.setSourceEnabled("chat:claude", true))
        val state = coordinator.store.snapshot()
        assertTrue(state.sources["chat:claude"]?.enabled == true)
        assertFalse(state.settings.backgroundEnabled)
        assertFalse(state.settings.notificationsEnabled)

        val candidate =
            AssistantTask(
                taskId = "cand-1",
                origin = TaskLifecycleOrigin.INFERRED_CANDIDATE,
                basisHash = "bh-cand-1",
                sourceRefs = listOf(TaskSourceRef("chat:claude", "e1", "Maybe compare plans", nowMs, "fp1")),
                title = "Compare plans",
                goal = "Compare two plans",
                criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "Comparison ready"),
                nextStep = "Collect pros and cons",
                questionForUser = "Should I compare these plans?",
                status = TaskStatus.Candidate,
                scope = TaskScope(allowedSourceIds = setOf("chat:claude")),
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
            )
        coordinator.addOrUpdateTask(candidate)

        val continueCand = coordinator.handleCardAction(TaskCardAction.ContinueTask("cand-1", candidate.revision))
        assertTrue(continueCand is CardActionOutcome.RequiresAcceptance)

        val accepted = coordinator.acceptCandidate("cand-1")
        assertNotNull(accepted)
        assertEquals(TaskStatus.Ready, accepted!!.status)
        assertFalse(accepted.scope.allowBackground)
    }

    @Test
    fun openResultReadsSavedArtifactWithoutCallingModelAndHandlesMissingFile() {
        val task = coordinator.createManualTask("Draft", "Write draft", criterion = CompletionCriterion(CompletionCriterionKind.ARTIFACT_FILE, "Markdown"))!!
        val written =
            coordinator.artifactStore.writeArtifact(
                taskId = task.taskId,
                runId = "r1",
                proposedName = "draft.md",
                kind = ArtifactKind.MARKDOWN,
                content = "# Saved draft content",
                nowMs = nowMs,
            ) as ArtifactWriteResult.Written
        coordinator.store.updateState { s ->
            val updated =
                task.copy(
                    status = TaskStatus.Completed,
                    result =
                        TaskResult(
                            resultRevision = 1L,
                            summary = "Draft ready",
                            artifacts = listOf(written.ref),
                            completionEvidence = CompletionEvidence(CompletionEvidenceKind.ARTIFACT_VERIFIED, "ok", written.ref.artifactId, nowMs),
                            producedAtMs = nowMs,
                        ),
                    revision = task.revision + 1L,
                )
            s.copy(tasks = s.tasks + (updated.taskId to updated))
        }
        coordinator.refreshState()

        val firstOpen = coordinator.handleCardAction(TaskCardAction.OpenResult(task.taskId, task.revision + 1L))
        assertTrue(firstOpen is CardActionOutcome.ResultOpened)
        assertEquals("# Saved draft content", (firstOpen as CardActionOutcome.ResultOpened).artifactTexts[written.ref.relativePath])
        assertEquals(0, modelCalls)
        assertTrue(coordinator.store.snapshot().presentations[task.taskId]?.seen == true)

        val secondOpen = coordinator.handleCardAction(TaskCardAction.OpenResult(task.taskId, task.revision + 1L))
        assertTrue(secondOpen is CardActionOutcome.ResultOpened)
        assertEquals(0, modelCalls)

        written.file.delete()
        val missingOpen = coordinator.handleCardAction(TaskCardAction.OpenResult(task.taskId, task.revision + 1L))
        assertTrue(missingOpen is CardActionOutcome.ArtifactMissing)
        assertEquals(0, modelCalls)
    }

    @Test
    fun staleClosedOrPausedCardNeverRestartsTask() =
        runBlocking {
            val task = coordinator.createManualTask("Compare", "Compare offers")!!
            val oldRev = task.revision

            coordinator.pauseTask(task.taskId)
            val pausedOutcome = coordinator.handleCardAction(TaskCardAction.ContinueTask(task.taskId, oldRev))
            assertTrue(pausedOutcome is CardActionOutcome.StaleTask)
            assertEquals(TaskStatus.Paused, (pausedOutcome as CardActionOutcome.StaleTask).currentTask.status)

            coordinator.resumeTask(task.taskId)
            val staleRevOutcome = coordinator.handleCardAction(TaskCardAction.ContinueTask(task.taskId, oldRev))
            assertTrue(staleRevOutcome is CardActionOutcome.StaleTask)

            coordinator.markAlreadyDone(task.taskId)
            val currentRev = coordinator.store.snapshot().tasks.getValue(task.taskId).revision
            val closedOutcome = coordinator.handleCardAction(TaskCardAction.ContinueTask(task.taskId, currentRev))
            assertTrue(closedOutcome is CardActionOutcome.StaleTask)
            assertEquals(TaskStatus.Completed, (closedOutcome as CardActionOutcome.StaleTask).currentTask.status)
            assertEquals(0, modelCalls)
        }

    @Test
    fun snoozeAndHideCardAreSeparateFromPauseAndReappearOnNewRevision() {
        val task = coordinator.createManualTask("Follow-up", "Check status")!!
        assertTrue(TaskDelivery.isCardVisible(task, coordinator.store.snapshot().presentations[task.taskId], nowMs))

        assertTrue(coordinator.snoozeCard(task.taskId, durationMs = 3_600_000L))
        val afterSnooze = coordinator.store.snapshot()
        assertEquals(TaskStatus.Ready, afterSnooze.tasks[task.taskId]?.status)
        assertFalse(TaskDelivery.isCardVisible(afterSnooze.tasks.getValue(task.taskId), afterSnooze.presentations[task.taskId], nowMs + 1000L))
        assertTrue(TaskDelivery.isCardVisible(afterSnooze.tasks.getValue(task.taskId), afterSnooze.presentations[task.taskId], nowMs + 3_600_001L))

        nowMs += 4_000_000L
        assertTrue(coordinator.hideCard(task.taskId))
        val afterHide = coordinator.store.snapshot()
        assertEquals(TaskStatus.Ready, afterHide.tasks[task.taskId]?.status)
        assertFalse(TaskDelivery.isCardVisible(afterHide.tasks.getValue(task.taskId), afterHide.presentations[task.taskId], nowMs))

        val withNewResult =
            afterHide.tasks.getValue(task.taskId).copy(
                result = TaskResult(resultRevision = 2L, summary = "Fresh finding", producedAtMs = nowMs),
                revision = afterHide.tasks.getValue(task.taskId).revision + 1L,
            )
        assertTrue(TaskDelivery.isCardVisible(withNewResult, afterHide.presentations[task.taskId], nowMs))

        coordinator.pauseTask(task.taskId)
        assertEquals(TaskStatus.Paused, coordinator.store.snapshot().tasks[task.taskId]?.status)
        coordinator.cancelTask(task.taskId)
        assertEquals(TaskStatus.Cancelled, coordinator.store.snapshot().tasks[task.taskId]?.status)
        assertTrue(coordinator.deleteTask(task.taskId))
        assertFalse(task.taskId in coordinator.store.snapshot().tasks)
    }

    @Test
    fun addFileSourceValidatesPathAndKeepsBackgroundOff() {
        assertTrue(coordinator.addFileSource("../etc/passwd") == null)
        assertTrue(coordinator.addFileSource("   ") == null)
        val added = coordinator.addFileSource("Documents/trip-plan.md")
        assertNotNull(added)
        assertEquals("file:Documents/trip-plan.md", added!!.sourceId)
        assertEquals("trip-plan.md", added.label)
        assertTrue(added.enabled)
        assertFalse(coordinator.store.snapshot().settings.backgroundEnabled)
    }
}
