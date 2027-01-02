package dev.omalauncher.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantTaskTest {
    private fun sampleTask(
        status: TaskStatus = TaskStatus.Candidate,
        criterion: CompletionCriterion =
            CompletionCriterion(
                kind = CompletionCriterionKind.ARTIFACT_FILE,
                description = "Draft saved as markdown with budget",
                requiredKeywords = listOf("budget"),
                requiredArtifactKinds = listOf(ArtifactKind.MARKDOWN),
            ),
    ): AssistantTask =
        AssistantTask(
            taskId = "task-1",
            origin = TaskLifecycleOrigin.INFERRED_CANDIDATE,
            basisHash = AssistantHashing.basisHash("chat:claude", "e1", "prepare draft"),
            sourceRefs =
                listOf(
                    TaskSourceRef(
                        sourceId = "chat:claude",
                        entryId = "e1",
                        quote = "Prepare a draft with budget",
                        observedAtMs = 1000L,
                        fingerprint = "fp1",
                    ),
                ),
            title = "Prepare draft",
            goal = "Prepare a draft with budget",
            constraints = listOf("keep under 500 words"),
            criterion = criterion,
            nextStep = "Draft the summary",
            questionForUser = if (status == TaskStatus.Candidate) "Should I prepare this draft?" else null,
            status = status,
            scope = TaskScope(allowedSourceIds = setOf("chat:claude")),
            createdAtMs = 1000L,
            updatedAtMs = 1000L,
        )

    @Test
    fun candidateCanBeAcceptedPausedResumedCancelledAndUserConfirmed() {
        val candidate = sampleTask(status = TaskStatus.Candidate)
        assertFalse(candidate.isAccepted)
        assertTrue(AssistantTaskLifecycle.canTransition(TaskStatus.Candidate, TaskStatus.Ready))
        assertFalse(AssistantTaskLifecycle.canTransition(TaskStatus.Candidate, TaskStatus.Completed))

        val accepted = AssistantTaskLifecycle.acceptCandidate(candidate, nowMs = 2000L)
        assertEquals(TaskStatus.Ready, accepted.status)
        assertNull(accepted.questionForUser)
        assertTrue(accepted.isAccepted)
        assertEquals(2L, accepted.revision)
        assertEquals(2L, accepted.permissionRevision)

        val paused = AssistantTaskLifecycle.pause(accepted, nowMs = 3000L)
        assertEquals(TaskStatus.Paused, paused.status)
        assertEquals(3L, paused.revision)
        assertEquals(3L, paused.permissionRevision)

        val resumed = AssistantTaskLifecycle.resume(paused, nowMs = 4000L)
        assertEquals(TaskStatus.Ready, resumed.status)

        val confirmed = AssistantTaskLifecycle.markCompletedByUser(resumed, nowMs = 5000L)
        assertEquals(TaskStatus.Completed, confirmed.status)
        assertTrue(confirmed.isTerminal)
        assertEquals(CompletionEvidenceKind.USER_CONFIRMED, confirmed.result?.completionEvidence?.kind)
        assertFalse(AssistantTaskLifecycle.canTransition(TaskStatus.Completed, TaskStatus.Ready))

        val cancelled = AssistantTaskLifecycle.cancel(accepted, nowMs = 6000L)
        assertEquals(TaskStatus.Cancelled, cancelled.status)
        assertTrue(cancelled.isTerminal)
        assertFalse(AssistantTaskLifecycle.canTransition(TaskStatus.Cancelled, TaskStatus.Ready))
    }

    @Test
    fun modelClaimingDoneWithoutVerifiedArtifactDoesNotCompleteTask() {
        val task = AssistantTaskLifecycle.acceptCandidate(sampleTask(), nowMs = 2000L)
        val run =
            TaskRun(
                runId = "run-1",
                taskId = task.taskId,
                origin = RunOrigin.USER_MANUAL,
                taskRevision = task.revision,
                conditionRevision = task.conditionRevision,
                permissionRevision = task.permissionRevision,
                ownerGeneration = 1L,
                status = TaskRunStatus.RUNNING,
                startedAtMs = 2500L,
            )
        val fakeDone =
            RunOutcomeCandidate(
                claimedComplete = true,
                summary = "All done!",
                artifacts = emptyList(),
            )
        val applied = AssistantTaskLifecycle.applyRunOutcome(task, run, 1L, fakeDone, nowMs = 3000L)
        assertNotNull(applied)
        val (updated, check) = applied!!
        assertFalse(check.verified)
        assertTrue("missing_required_artifact" in check.missingCriteria)
        assertEquals(TaskStatus.Waiting, updated.status)
        assertNull(updated.result?.completionEvidence)
        assertTrue(updated.result?.missingCriteria?.contains("missing_required_artifact") == true)
    }

    @Test
    fun verifiedArtifactSatisfyingCriterionCompletesTask() {
        val task = AssistantTaskLifecycle.acceptCandidate(sampleTask(), nowMs = 2000L)
        val run =
            TaskRun(
                runId = "run-2",
                taskId = task.taskId,
                origin = RunOrigin.USER_MANUAL,
                taskRevision = task.revision,
                conditionRevision = task.conditionRevision,
                permissionRevision = task.permissionRevision,
                ownerGeneration = 1L,
                status = TaskRunStatus.RUNNING,
                startedAtMs = 2500L,
            )
        val ref =
            TaskArtifactRef(
                artifactId = "art-1",
                runId = "run-2",
                relativePath = "task-1/run-2/draft.md",
                mimeType = ArtifactKind.MARKDOWN.mimeType,
                kind = ArtifactKind.MARKDOWN,
                sizeBytes = 64L,
                sha256 = "abc",
                createdAtMs = 2900L,
            )
        val outcome =
            RunOutcomeCandidate(
                claimedComplete = true,
                summary = "Saved draft",
                artifacts = listOf(ref),
            )
        val applied =
            AssistantTaskLifecycle.applyRunOutcome(task, run, 1L, outcome, nowMs = 3000L) {
                "# Plan\nEstimated budget is 1000 EUR."
            }
        assertNotNull(applied)
        val (updated, check) = applied!!
        assertTrue(check.verified)
        assertEquals(TaskStatus.Completed, updated.status)
        assertEquals(CompletionEvidenceKind.ARTIFACT_VERIFIED, updated.result?.completionEvidence?.kind)
        assertEquals("art-1", updated.result?.completionEvidence?.artifactId)
    }

    @Test
    fun observedFindingCriterionChecksRequiredConstraintAndFacts() {
        val task =
            AssistantTaskLifecycle.acceptCandidate(
                sampleTask(
                    criterion =
                        CompletionCriterion(
                            kind = CompletionCriterionKind.OBSERVED_FINDING,
                            description = "Find direct flight under 300 EUR",
                            requiredKeywords = listOf("direct", "280"),
                        ),
                ),
                nowMs = 2000L,
            )
        val run =
            TaskRun(
                runId = "run-3",
                taskId = task.taskId,
                origin = RunOrigin.BACKGROUND_FOLLOW_THROUGH,
                taskRevision = task.revision,
                conditionRevision = task.conditionRevision,
                permissionRevision = task.permissionRevision,
                ownerGeneration = 1L,
                status = TaskRunStatus.RUNNING,
                startedAtMs = 2500L,
            )
        val usefulButMissingConstraint =
            RunOutcomeCandidate(
                claimedComplete = true,
                summary = "Found 1-stop flight for 260 EUR",
                observedFacts = listOf("1-stop flight 260 EUR"),
            )
        val first = AssistantTaskLifecycle.applyRunOutcome(task, run, 1L, usefulButMissingConstraint, nowMs = 3000L)!!
        assertFalse(first.second.verified)
        assertEquals(TaskStatus.Waiting, first.first.status)

        val matched =
            RunOutcomeCandidate(
                claimedComplete = true,
                summary = "Found direct flight for 280 EUR",
                observedFacts = listOf("direct flight 280 EUR on May 10"),
            )
        assertFalse(CompletionVerifier.verify(task, matched.copy(observedFacts = listOf("fare 280")), 3400L).verified)
        val pending = matched.copy(claimedComplete = false, questionForUser = "Which airport?",
            observedFacts = listOf("direct lookup unavailable, only 1-stop for 280 EUR"))
        val waiting = AssistantTaskLifecycle.applyRunOutcome(task, run, 1L, pending, nowMs = 3500L)!!
        assertEquals(TaskStatus.NeedsInput, waiting.first.status)
        assertEquals(pending.questionForUser, waiting.first.questionForUser)
        assertFalse(waiting.second.verified)
        val second = AssistantTaskLifecycle.applyRunOutcome(task, run, 1L, matched, nowMs = 4000L)!!
        assertTrue(second.second.verified)
        assertEquals(TaskStatus.Completed, second.first.status)
    }

    @Test
    fun staleRunOrPausedTaskRejectsLateOutcome() {
        val accepted = AssistantTaskLifecycle.acceptCandidate(sampleTask(), nowMs = 2000L)
        val run =
            TaskRun(
                runId = "run-4",
                taskId = accepted.taskId,
                origin = RunOrigin.BACKGROUND_FOLLOW_THROUGH,
                taskRevision = accepted.revision,
                conditionRevision = accepted.conditionRevision,
                permissionRevision = accepted.permissionRevision,
                ownerGeneration = 1L,
                status = TaskRunStatus.RUNNING,
                startedAtMs = 2100L,
            )
        val paused = AssistantTaskLifecycle.pause(accepted, nowMs = 2200L)
        val outcome = RunOutcomeCandidate(claimedComplete = true, summary = "Late result")
        assertNull(AssistantTaskLifecycle.applyRunOutcome(paused, run, 1L, outcome, nowMs = 2300L))
        assertNull(AssistantTaskLifecycle.applyRunOutcome(accepted, run, 2L, outcome, nowMs = 2300L))
    }
}
