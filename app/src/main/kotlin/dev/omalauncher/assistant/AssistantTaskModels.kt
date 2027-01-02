package dev.omalauncher.assistant

import java.security.MessageDigest

enum class TaskSourceType {
    CHAT_SESSION,
    FILE,
}

enum class TaskSourceAvailability {
    AVAILABLE,
    UNAVAILABLE,
    REVOKED,
}

data class TaskSource(
    val sourceId: String,
    val type: TaskSourceType,
    val enabled: Boolean,
    val revision: Long,
    val reference: String,
    val label: String,
    val availability: TaskSourceAvailability = TaskSourceAvailability.AVAILABLE,
    val incompleteCoverage: Boolean = false,
    val contentFingerprint: String? = null,
    val lastCheckedAtMs: Long? = null,
    val unavailableReason: String? = null,
    val events: EvidencePage? = null,
    val targetChat: String? = null,
    val targetAgentBin: String? = null,
    val lastSuccessAtMs: Long? = null,
    val consecutiveFailures: Int = 0,
    val backoffUntilMs: Long? = null,
) {
    val isAmbiguousLegacyChat: Boolean
        get() = type == TaskSourceType.CHAT_SESSION && reference.substringAfter(':', "").isBlank()
}

data class TaskSourceRef(
    val sourceId: String,
    val entryId: String,
    val quote: String,
    val observedAtMs: Long,
    val fingerprint: String,
)

enum class TaskStatus {
    Candidate,
    Ready,
    Waiting,
    NeedsInput,
    Blocked,
    Paused,
    Completed,
    Cancelled,
}

enum class TaskBlockReason {
    NONE,
    SOURCE_UNAVAILABLE,
    SOURCE_REVOKED,
    EXECUTOR_UNAVAILABLE,
    EXECUTOR_UNVERIFIED,
    PERMISSION_DENIED,
    LIMIT_EXCEEDED,
    NO_PROGRESS_LIMIT,
    LINUX_UNAVAILABLE,
    NETWORK_UNAVAILABLE,
}

enum class CompletionCriterionKind {
    ARTIFACT_FILE,
    OBSERVED_FINDING,
    USER_CONFIRMATION,
}

enum class ArtifactKind(
    val mimeType: String,
    val extension: String,
) {
    MARKDOWN("text/markdown", "md"),
    TEXT("text/plain", "txt"),
    JSON("application/json", "json"),
}

data class CompletionCriterion(
    val kind: CompletionCriterionKind,
    val description: String,
    val requiredKeywords: List<String> = emptyList(),
    val requiredArtifactKinds: List<ArtifactKind> = emptyList(),
)

enum class CompletionEvidenceKind {
    ARTIFACT_VERIFIED,
    OBSERVATION_VERIFIED,
    USER_CONFIRMED,
}

data class CompletionEvidence(
    val kind: CompletionEvidenceKind,
    val summary: String,
    val artifactId: String? = null,
    val verifiedAtMs: Long,
)

data class TaskArtifactRef(
    val artifactId: String,
    val runId: String,
    val relativePath: String,
    val mimeType: String,
    val kind: ArtifactKind,
    val sizeBytes: Long,
    val sha256: String,
    val createdAtMs: Long,
    val isPartial: Boolean = false,
)

data class TaskResult(
    val resultRevision: Long,
    val summary: String,
    val artifacts: List<TaskArtifactRef> = emptyList(),
    val completionEvidence: CompletionEvidence? = null,
    val missingCriteria: List<String> = emptyList(),
    val producedAtMs: Long,
    val partial: Boolean = false,
)

data class TaskScope(
    val allowedSourceIds: Set<String> = emptySet(),
    val allowWebResearch: Boolean = false,
    val allowDraftCreation: Boolean = true,
    val allowBackground: Boolean = false,
)

enum class TaskLifecycleOrigin {
    EXPLICIT_REQUEST,
    INFERRED_CANDIDATE,
    MANUAL_CREATED,
}

data class AssistantTask(
    val taskId: String,
    val revision: Long = 1L,
    val conditionRevision: Long = 1L,
    val permissionRevision: Long = 1L,
    val origin: TaskLifecycleOrigin,
    val basisHash: String,
    val sourceRefs: List<TaskSourceRef>,
    val title: String,
    val goal: String,
    val constraints: List<String> = emptyList(),
    val criterion: CompletionCriterion,
    val nextStep: String,
    val questionForUser: String? = null,
    val status: TaskStatus,
    val blockReason: TaskBlockReason = TaskBlockReason.NONE,
    val blockDetail: String? = null,
    val nextCheckAtMs: Long? = null,
    val deadlineAtMs: Long? = null,
    val scheduledAtMs: Long? = null,
    val oneShot: Boolean = false,
    val dispatchToAgent: Boolean = false,
    val requiresDevice: Boolean = false,
    val targetAgentBin: String? = null,
    val waitingForUnlock: Boolean = false,
    val noProgressCount: Int = 0,
    val transientErrorCount: Int = 0,
    val scope: TaskScope = TaskScope(),
    val result: TaskResult? = null,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val targetChat: String? = null,
    val retryOf: String? = null,
    val verificationOf: String? = null,
) {
    val isTerminal: Boolean
        get() = status == TaskStatus.Completed || status == TaskStatus.Cancelled

    val isAccepted: Boolean
        get() = status != TaskStatus.Candidate && !isTerminal

    val isScheduledDispatch: Boolean
        get() = scheduledAtMs != null && dispatchToAgent

    val hasVerifiedResult: Boolean
        get() = result != null && !result.partial && (result.completionEvidence != null || result.artifacts.any { !it.isPartial })
}

enum class RunOrigin {
    USER_MANUAL,
    DISCOVERY,
    BACKGROUND_FOLLOW_THROUGH,
}

internal enum class TaskBasis { ToolResult, DeliveredText, ConfirmedAction }

enum class TaskRunStatus {
    CLAIMED,
    RUNNING,
    SUCCEEDED,
    PARTIAL,
    NO_PROGRESS,
    FAILED,
    INTERRUPTED,
    CANCELLED,
}

data class RunBudget(
    val maxDurationMs: Long = DEFAULT_MAX_DURATION_MS,
    val maxOperations: Int = DEFAULT_MAX_OPERATIONS,
    val maxContextBytes: Int = DEFAULT_MAX_CONTEXT_BYTES,
    val maxOutputBytes: Int = DEFAULT_MAX_OUTPUT_BYTES,
    val maxArtifactBytes: Int = DEFAULT_MAX_ARTIFACT_BYTES,
) {
    companion object {
        const val DEFAULT_MAX_DURATION_MS = 180_000L
        const val DEFAULT_MAX_OPERATIONS = 16
        const val DEFAULT_MAX_CONTEXT_BYTES = 24 * 1024
        const val DEFAULT_MAX_OUTPUT_BYTES = 64 * 1024
        const val DEFAULT_MAX_ARTIFACT_BYTES = 256 * 1024
    }
}

data class RunAccounting(
    val elapsedMs: Long = 0L,
    val operationsUsed: Int = 0,
    val contextBytes: Int = 0,
    val outputBytes: Int = 0,
    val providerInputTokens: Long? = null,
    val providerOutputTokens: Long? = null,
    val providerCostUsd: Double? = null,
) {
    operator fun plus(other: RunAccounting): RunAccounting =
        RunAccounting(
            elapsedMs = elapsedMs + other.elapsedMs,
            operationsUsed = operationsUsed + other.operationsUsed,
            contextBytes = contextBytes + other.contextBytes,
            outputBytes = outputBytes + other.outputBytes,
            providerInputTokens = sumOptionalLong(providerInputTokens, other.providerInputTokens),
            providerOutputTokens = sumOptionalLong(providerOutputTokens, other.providerOutputTokens),
            providerCostUsd = sumOptionalDouble(providerCostUsd, other.providerCostUsd),
        )

    private fun sumOptionalLong(
        a: Long?,
        b: Long?,
    ): Long? =
        when {
            a == null && b == null -> null
            else -> (a ?: 0L) + (b ?: 0L)
        }

    private fun sumOptionalDouble(
        a: Double?,
        b: Double?,
    ): Double? =
        when {
            a == null && b == null -> null
            else -> (a ?: 0.0) + (b ?: 0.0)
        }
}

enum class DecisionStage { Queued, Checking, Verified, Unconfirmed, Cancelled, Failed }

data class TaskDecision(
    val key: String,
    val subject: String,
    val choice: String,
    val stage: DecisionStage,
    val evidence: String? = null,
) {
    override fun toString() = "TaskDecision($stage)"
}

internal fun List<TaskDecision>.interrupted(cancel: Boolean = false) = map {
    when (it.stage) {
        DecisionStage.Queued -> it.copy(stage = if (cancel) DecisionStage.Cancelled else DecisionStage.Unconfirmed)
        DecisionStage.Checking -> it.copy(stage = DecisionStage.Unconfirmed)
        else -> it
    }
}

data class TaskRun(
    val runId: String,
    val taskId: String,
    val origin: RunOrigin,
    val taskRevision: Long,
    val conditionRevision: Long,
    val permissionRevision: Long,
    val ownerGeneration: Long,
    val agentBin: String? = null,
    val status: TaskRunStatus,
    val budget: RunBudget = RunBudget(),
    val accounting: RunAccounting = RunAccounting(),
    val verificationPassed: Boolean = false,
    val verificationDetail: String? = null,
    val artifactIds: List<String> = emptyList(),
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
    val decisions: List<TaskDecision> = emptyList(),
) {
    val isScheduledRun: Boolean get() = runId.startsWith("scheduled-")
    val isCallTask: Boolean get() = runId == "voice-$taskId"
    val isActive: Boolean
        get() = status == TaskRunStatus.CLAIMED || status == TaskRunStatus.RUNNING
}

data class TaskPresentation(
    val taskId: String,
    val resultRevision: Long = 0L,
    val nextStepFingerprint: String = "",
    val seen: Boolean = false,
    val hidden: Boolean = false,
    val hiddenForResultRevision: Long? = null,
    val hiddenForNextStep: String? = null,
    val snoozedUntilMs: Long? = null,
    val notifiedResultRevision: Long? = null,
    val notifiedAtMs: Long? = null,
    val savedAtMs: Long? = null,
)

data class AssistantSettings(
    val backgroundEnabled: Boolean = false,
    val notificationsEnabled: Boolean = false,
    val quietStartHour: Int = 22,
    val quietEndHour: Int = 9,
)

enum class PublicationStatus {
    PENDING,
    PUBLISHED,
    SKIPPED_DELETED_TARGET,
    SUPPRESSED,
}

data class PublicationIntent(
    val publicationKey: String,
    val taskId: String,
    val resultRevision: Long,
    val targetChat: String?,
    val targetAgentBin: String?,
    val summary: String,
    val status: PublicationStatus = PublicationStatus.PENDING,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val receiptId: String? = null,
) {
    override fun toString() = "PublicationIntent($status)"
}

data class StagedSourcePage(
    val source: TaskSource,
    val priorCursor: SourceIndexEntry?,
    val nextCursor: SourceIndexEntry,
    val records: List<SourceRecord>,
    val cursorExpired: Boolean = false,
    val hasTailOverflow: Boolean = false,
) {
    override fun toString() = "StagedSourcePage(records=${records.size},expired=$cursorExpired,overflow=$hasTailOverflow)"
}

data class PendingScanBatch(
    val batchId: String,
    val ownerGeneration: Long,
    val followThroughVersion: Long,
    val background: Boolean,
    val createdAtMs: Long,
    val pages: List<StagedSourcePage>,
) {
    override fun toString() = "PendingScanBatch(pages=${pages.size})"
}

data class SourceCoverageSnapshot(
    val sourceId: String,
    val label: String,
    val enabled: Boolean,
    val availability: TaskSourceAvailability,
    val incompleteCoverage: Boolean,
    val lastCheckedAtMs: Long?,
    val lastSuccessAtMs: Long?,
    val backoffUntilMs: Long?,
    val unavailableReason: String?,
    val pendingRecords: Int = 0,
)

data class ManualPreviewReport(
    val proposedTasks: List<AssistantTask>,
    val skippedReasons: List<String>,
    val coverage: List<SourceCoverageSnapshot>,
    val accounting: RunAccounting,
    val inspectedAtMs: Long,
    val modelAnalyzed: Boolean,
)

data class AssistantState(
    val sources: Map<String, TaskSource> = emptyMap(),
    val tasks: Map<String, AssistantTask> = emptyMap(),
    val runs: List<TaskRun> = emptyList(),
    val presentations: Map<String, TaskPresentation> = emptyMap(),
    val suppressedBasisHashes: Set<String> = emptySet(),
    val settings: AssistantSettings = AssistantSettings(),
    val ownerGeneration: Long = 1L,
    val backgroundRunTimestampsMs: List<Long> = emptyList(),
    val totalBackgroundAccounting: RunAccounting = RunAccounting(),
    val committedSources: Map<String, SourceIndexEntry> = emptyMap(),
    val followThrough: FollowThrough = FollowThrough(),
    val pendingScanBatch: PendingScanBatch? = null,
    val publicationQueue: List<PublicationIntent> = emptyList(),
    val lastBackgroundScanAtMs: Long = 0L,
    val lastBackgroundTaskAtMs: Long = 0L,
)

object AssistantHashing {
    fun sha256Hex(value: String): String = sha256Hex(value.toByteArray(Charsets.UTF_8))

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun basisHash(
        sourceId: String,
        entryId: String,
        normalizedGoal: String,
    ): String {
        val canonical = "${sourceId.trim()}|${entryId.trim()}|${normalizedGoal.trim().lowercase()}"
        return sha256Hex(canonical)
    }

    fun stepFingerprint(
        nextStep: String,
        questionForUser: String?,
        status: TaskStatus,
    ): String = sha256Hex("${status.name}|${nextStep.trim()}|${questionForUser.orEmpty().trim()}").take(16)
}
