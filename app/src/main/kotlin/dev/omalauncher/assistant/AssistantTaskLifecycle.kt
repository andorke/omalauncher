package dev.omalauncher.assistant

data class CompletionCheckResult(
    val verified: Boolean,
    val evidence: CompletionEvidence? = null,
    val missingCriteria: List<String> = emptyList(),
)

data class RunOutcomeCandidate(
    val claimedComplete: Boolean,
    val summary: String,
    val artifacts: List<TaskArtifactRef> = emptyList(),
    val observedFacts: List<String> = emptyList(),
    val missingDetails: List<String> = emptyList(),
    val partial: Boolean = false,
    val noProgress: Boolean = false,
    val nextCheckAtMs: Long? = null,
    val questionForUser: String? = null,
    val nextStep: String? = null,
)

object CompletionVerifier {
    internal fun verifyDelivery(
        task: AssistantTask,
        basis: TaskBasis?,
        finding: String,
        nowMs: Long,
    ): CompletionEvidence? {
        if (basis == null || finding.isBlank() || finding.trim() == task.goal.trim()) return null
        if (task.criterion.kind != CompletionCriterionKind.OBSERVED_FINDING ||
            task.criterion.requiredKeywords.isNotEmpty()
        ) return null
        return CompletionEvidence(CompletionEvidenceKind.OBSERVATION_VERIFIED, basis.name, verifiedAtMs = nowMs)
    }

    fun verify(
        task: AssistantTask,
        candidate: RunOutcomeCandidate,
        nowMs: Long,
        readArtifactText: (TaskArtifactRef) -> String? = { null },
    ): CompletionCheckResult {
        if (!candidate.questionForUser.isNullOrBlank()) {
            return CompletionCheckResult(verified = false, missingCriteria = listOf("answer_required"))
        }
        val criterion = task.criterion
        return when (criterion.kind) {
            CompletionCriterionKind.USER_CONFIRMATION -> {
                val missing =
                    buildList {
                        add("user_confirmation_required")
                        addAll(candidate.missingDetails)
                    }.distinct()
                CompletionCheckResult(verified = false, evidence = null, missingCriteria = missing)
            }

            CompletionCriterionKind.ARTIFACT_FILE -> {
                val eligible =
                    candidate.artifacts.filter { ref ->
                        !ref.isPartial &&
                            (criterion.requiredArtifactKinds.isEmpty() || ref.kind in criterion.requiredArtifactKinds)
                    }
                if (eligible.isEmpty()) {
                    val missing =
                        buildList {
                            add("missing_required_artifact")
                            addAll(candidate.missingDetails)
                        }.distinct()
                    return CompletionCheckResult(verified = false, missingCriteria = missing)
                }
                val matchingArtifact =
                    eligible.firstOrNull { ref ->
                        val text = readArtifactText(ref)
                        if (text.isNullOrBlank()) {
                            false
                        } else {
                            criterion.requiredKeywords.all { kw -> text.contains(kw, ignoreCase = true) }
                        }
                    }
                if (matchingArtifact == null) {
                    val missingKeywords =
                        eligible.flatMap { ref ->
                            val text = readArtifactText(ref)
                            if (text.isNullOrBlank()) {
                                listOf("unreadable_artifact:${ref.relativePath}")
                            } else {
                                criterion.requiredKeywords.filter { kw -> !text.contains(kw, ignoreCase = true) }
                                    .map { "missing_keyword:$it" }
                            }
                        }.ifEmpty { listOf("artifact_verification_failed") }
                    return CompletionCheckResult(
                        verified = false,
                        missingCriteria = (missingKeywords + candidate.missingDetails).distinct(),
                    )
                }
                if (candidate.partial || candidate.noProgress || candidate.missingDetails.isNotEmpty()) {
                    return CompletionCheckResult(
                        verified = false,
                        missingCriteria = (listOf("result_marked_incomplete") + candidate.missingDetails).distinct(),
                    )
                }
                CompletionCheckResult(
                    verified = true,
                    evidence =
                        CompletionEvidence(
                            kind = CompletionEvidenceKind.ARTIFACT_VERIFIED,
                            summary = criterion.description.ifBlank { matchingArtifact.relativePath },
                            artifactId = matchingArtifact.artifactId,
                            verifiedAtMs = nowMs,
                        ),
                )
            }

            CompletionCriterionKind.OBSERVED_FINDING -> {
                val corpus = candidate.observedFacts.joinToString("\n")
                if (candidate.partial || candidate.noProgress || candidate.missingDetails.isNotEmpty()) {
                    val missing =
                        (candidate.missingDetails.ifEmpty { listOf("criterion_not_satisfied") }).distinct()
                    return CompletionCheckResult(verified = false, missingCriteria = missing)
                }
                if (!candidate.claimedComplete || candidate.summary.isBlank() || candidate.observedFacts.none { it.isNotBlank() }) {
                    return CompletionCheckResult(
                        verified = false,
                        missingCriteria = listOf("missing_observed_evidence"),
                    )
                }
                val missingKeywords =
                    criterion.requiredKeywords.filter { kw -> !corpus.contains(kw, ignoreCase = true) }
                        .map { "missing_keyword:$it" }
                if (missingKeywords.isNotEmpty()) {
                    return CompletionCheckResult(verified = false, missingCriteria = missingKeywords)
                }
                CompletionCheckResult(
                    verified = true,
                    evidence =
                        CompletionEvidence(
                            kind = CompletionEvidenceKind.OBSERVATION_VERIFIED,
                            summary = candidate.observedFacts.first(),
                            verifiedAtMs = nowMs,
                        ),
                )
            }
        }
    }
}

object AssistantTaskLifecycle {
    private val allowedTransitions: Map<TaskStatus, Set<TaskStatus>> =
        mapOf(
            TaskStatus.Candidate to setOf(TaskStatus.Ready, TaskStatus.NeedsInput, TaskStatus.Paused, TaskStatus.Cancelled),
            TaskStatus.Ready to setOf(TaskStatus.Waiting, TaskStatus.NeedsInput, TaskStatus.Blocked, TaskStatus.Paused, TaskStatus.Completed, TaskStatus.Cancelled),
            TaskStatus.Waiting to setOf(TaskStatus.Ready, TaskStatus.NeedsInput, TaskStatus.Blocked, TaskStatus.Paused, TaskStatus.Completed, TaskStatus.Cancelled),
            TaskStatus.NeedsInput to setOf(TaskStatus.Ready, TaskStatus.Waiting, TaskStatus.Blocked, TaskStatus.Paused, TaskStatus.Completed, TaskStatus.Cancelled),
            TaskStatus.Blocked to setOf(TaskStatus.Ready, TaskStatus.Waiting, TaskStatus.NeedsInput, TaskStatus.Paused, TaskStatus.Completed, TaskStatus.Cancelled),
            TaskStatus.Paused to setOf(TaskStatus.Ready, TaskStatus.Waiting, TaskStatus.Completed, TaskStatus.Cancelled),
            TaskStatus.Completed to emptySet(),
            TaskStatus.Cancelled to emptySet(),
        )

    fun canTransition(
        from: TaskStatus,
        to: TaskStatus,
    ): Boolean = from == to || to in (allowedTransitions[from] ?: emptySet())

    fun acceptCandidate(
        task: AssistantTask,
        nowMs: Long,
        scope: TaskScope = task.scope,
        nextStep: String = task.nextStep,
        criterion: CompletionCriterion = task.criterion,
    ): AssistantTask {
        require(task.status == TaskStatus.Candidate || task.status == TaskStatus.NeedsInput) {
            "cannot accept task in status ${task.status}"
        }
        return task.copy(
            status = TaskStatus.Ready,
            scope = scope,
            nextStep = nextStep,
            criterion = criterion,
            questionForUser = null,
            blockReason = TaskBlockReason.NONE,
            blockDetail = null,
            revision = task.revision + 1L,
            permissionRevision = task.permissionRevision + 1L,
            updatedAtMs = nowMs,
        )
    }

    fun pause(
        task: AssistantTask,
        nowMs: Long,
    ): AssistantTask {
        if (task.isTerminal) return task
        return task.copy(
            status = TaskStatus.Paused,
            nextCheckAtMs = null,
            revision = task.revision + 1L,
            permissionRevision = task.permissionRevision + 1L,
            updatedAtMs = nowMs,
        )
    }

    fun resume(
        task: AssistantTask,
        nowMs: Long,
    ): AssistantTask {
        require(task.status == TaskStatus.Paused || task.status == TaskStatus.Blocked) {
            "cannot resume task in status ${task.status}"
        }
        return task.copy(
            status = TaskStatus.Ready,
            blockReason = TaskBlockReason.NONE,
            blockDetail = null,
            noProgressCount = 0,
            transientErrorCount = 0,
            revision = task.revision + 1L,
            conditionRevision = task.conditionRevision + 1L,
            permissionRevision = task.permissionRevision + 1L,
            updatedAtMs = nowMs,
        )
    }

    fun cancel(
        task: AssistantTask,
        nowMs: Long,
    ): AssistantTask {
        if (task.isTerminal) return task
        return task.copy(
            status = TaskStatus.Cancelled,
            nextCheckAtMs = null,
            blockReason = TaskBlockReason.NONE,
            blockDetail = null,
            revision = task.revision + 1L,
            permissionRevision = task.permissionRevision + 1L,
            updatedAtMs = nowMs,
        )
    }

    fun markCompletedByUser(
        task: AssistantTask,
        nowMs: Long,
        note: String = "confirmed_by_user",
    ): AssistantTask {
        if (task.status == TaskStatus.Completed) return task
        val nextResultRev = (task.result?.resultRevision ?: 0L) + 1L
        val evidence =
            CompletionEvidence(
                kind = CompletionEvidenceKind.USER_CONFIRMED,
                summary = note,
                verifiedAtMs = nowMs,
            )
        val mergedResult =
            (task.result ?: TaskResult(resultRevision = nextResultRev, summary = note, producedAtMs = nowMs))
                .copy(
                    resultRevision = nextResultRev,
                    completionEvidence = evidence,
                    missingCriteria = emptyList(),
                    partial = false,
                    producedAtMs = nowMs,
                )
        return task.copy(
            status = TaskStatus.Completed,
            blockReason = TaskBlockReason.NONE,
            blockDetail = null,
            nextCheckAtMs = null,
            questionForUser = null,
            result = mergedResult,
            revision = task.revision + 1L,
            permissionRevision = task.permissionRevision + 1L,
            updatedAtMs = nowMs,
        )
    }

    fun block(
        task: AssistantTask,
        reason: TaskBlockReason,
        detail: String?,
        nowMs: Long,
        nextCheckAtMs: Long? = null,
    ): AssistantTask {
        if (task.isTerminal || task.status == TaskStatus.Paused) return task
        return task.copy(
            status = TaskStatus.Blocked,
            blockReason = reason,
            blockDetail = detail,
            nextCheckAtMs = nextCheckAtMs,
            revision = task.revision + 1L,
            updatedAtMs = nowMs,
        )
    }

    fun isRunStillValid(
        task: AssistantTask,
        run: TaskRun,
        currentOwnerGeneration: Long,
    ): Boolean =
        !task.isTerminal &&
            task.status != TaskStatus.Paused &&
            run.taskRevision == task.revision &&
            run.conditionRevision == task.conditionRevision &&
            run.permissionRevision == task.permissionRevision &&
            run.ownerGeneration == currentOwnerGeneration

    fun applyRunOutcome(
        task: AssistantTask,
        run: TaskRun,
        currentOwnerGeneration: Long,
        candidate: RunOutcomeCandidate,
        nowMs: Long,
        readArtifactText: (TaskArtifactRef) -> String? = { null },
    ): Pair<AssistantTask, CompletionCheckResult>? {
        if (!isRunStillValid(task, run, currentOwnerGeneration)) return null
        val check = CompletionVerifier.verify(task, candidate, nowMs, readArtifactText)
        val nextResultRev = (task.result?.resultRevision ?: 0L) + 1L
        val mergedArtifacts = (task.result?.artifacts.orEmpty() + candidate.artifacts).distinctBy { it.artifactId }
        val updatedResult =
            TaskResult(
                resultRevision = nextResultRev,
                summary = candidate.summary.ifBlank { task.result?.summary.orEmpty() },
                artifacts = mergedArtifacts,
                completionEvidence = if (check.verified) check.evidence else null,
                missingCriteria = if (check.verified) emptyList() else check.missingCriteria,
                producedAtMs = nowMs,
                partial = !check.verified,
            )
        val nextStatus =
            when {
                check.verified -> TaskStatus.Completed
                !candidate.questionForUser.isNullOrBlank() -> TaskStatus.NeedsInput
                candidate.noProgress -> TaskStatus.Waiting
                candidate.partial || candidate.claimedComplete -> TaskStatus.Waiting
                else -> TaskStatus.Waiting
            }
        val nextNoProgress = if (candidate.noProgress) task.noProgressCount + 1 else 0
        val clearBlock = check.verified || task.blockReason == TaskBlockReason.NETWORK_UNAVAILABLE
        val updatedTask =
            task.copy(
                status = nextStatus,
                blockReason = if (clearBlock) TaskBlockReason.NONE else task.blockReason,
                blockDetail = if (clearBlock) null else task.blockDetail,
                questionForUser = if (check.verified) null else candidate.questionForUser,
                nextStep = candidate.nextStep ?: task.nextStep,
                nextCheckAtMs = if (check.verified) null else candidate.nextCheckAtMs,
                noProgressCount = nextNoProgress,
                transientErrorCount = 0,
                result = updatedResult,
                revision = task.revision + 1L,
                updatedAtMs = nowMs,
            )
        return updatedTask to check
    }
}
