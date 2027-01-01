package dev.omalauncher.assistant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

sealed class TaskCardAction {
    abstract val taskId: String
    abstract val taskRevision: Long

    data class OpenResult(
        override val taskId: String,
        override val taskRevision: Long,
    ) : TaskCardAction()

    data class OpenDecision(
        override val taskId: String,
        override val taskRevision: Long,
    ) : TaskCardAction()

    data class ContinueTask(
        override val taskId: String,
        override val taskRevision: Long,
    ) : TaskCardAction()

    data class ReviewCandidate(
        override val taskId: String,
        override val taskRevision: Long,
    ) : TaskCardAction()
}

sealed class CardActionOutcome {
    data class ResultOpened(
        val task: AssistantTask,
        val artifactTexts: Map<String, String>,
    ) : CardActionOutcome()

    data class ArtifactMissing(
        val task: AssistantTask,
        val missingPaths: List<String>,
    ) : CardActionOutcome()

    data class DecisionOpened(
        val task: AssistantTask,
    ) : CardActionOutcome()

    data class CandidateOpened(
        val task: AssistantTask,
    ) : CardActionOutcome()

    data class ReadyToContinue(
        val task: AssistantTask,
    ) : CardActionOutcome()

    data class StaleTask(
        val currentTask: AssistantTask,
        val reason: String,
    ) : CardActionOutcome()

    data class RequiresAcceptance(
        val task: AssistantTask,
    ) : CardActionOutcome()

    data class NotFound(
        val taskId: String,
    ) : CardActionOutcome()
}

sealed class ScheduledDispatchAction {
    data class DispatchNow(
        val task: AssistantTask,
    ) : ScheduledDispatchAction()

    data class NotifyWaitingUnlock(
        val task: AssistantTask,
    ) : ScheduledDispatchAction()
}

sealed class BackgroundTickOutcome {
    data class Executed(
        val taskId: String,
        val runId: String,
        val taskStatus: TaskStatus,
        val runStatus: TaskRunStatus,
        val notification: NotificationDecision,
    ) : BackgroundTickOutcome()

    data class Deferred(
        val reason: String,
        val blockReason: TaskBlockReason = TaskBlockReason.NONE,
    ) : BackgroundTickOutcome()
}

class TaskCoordinator(
    val store: AssistantTaskStore,
    val sourceIndexStore: SourceIndexStore,
    val artifactStore: TaskArtifactStore,
    private val sourceReader: TaskSourceReader,
    private val discovery: TaskDiscovery,
    private val runner: TaskRunner,
    private val wakeScheduler: TaskWakeScheduler? = null,
    private val sandboxBaseDir: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val canInspectSources: () -> Boolean = { true },
    private val ownsConversation: (String) -> Boolean = { false },
    private val onCallStopped: (String) -> Unit = {},
) {
    internal var tracing: TaskTrace? = null
    private val runMutex = Mutex()
    private val scanMutex = Mutex()
    private val suggestions = ConcurrentHashMap<String, Pair<FollowContext, FollowUp>>()
    private val cancelledRuns = ConcurrentHashMap<String, String>()

    var uiState by mutableStateOf(store.load())
        private set

    var busyOperation by mutableStateOf(false)
        private set

    val tasksBridge: AssistantTasksBridge =
        AssistantTasksBridge(
            stateProvider = { store.snapshot() },
            artifactReader = { ref -> artifactStore.readArtifactText(ref) },
            onWatch = { goal, constraints ->
                createManualTask(
                    title = goal.take(64),
                    goal = goal,
                    constraints = constraints,
                    criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, goal),
                    nextStep = goal,
                    allowWebResearch = true,
                    allowDraftCreation = true,
                    allowBackground = true,
                )?.also {
                    onEventTrigger("watch_added", linuxAvailable = true)
                }
            },
            onSchedule = { goal, scheduledAtMs, requiresDevice, targetAgentBin ->
                scheduleTask(
                    goal = goal,
                    scheduledAtMs = scheduledAtMs,
                    requiresDevice = requiresDevice,
                    targetAgentBin = targetAgentBin,
                )
            },
            onPause = { id -> pauseTask(id) },
            onResume = { id -> resumeTask(id) },
            onStop = { id -> cancelTask(id) },
            clock = clock,
            zoneIdProvider = zoneIdProvider,
            preferences = { key, args -> preferences(args, key) { ownsConversation(key) } },
        )

    internal fun suggestion(context: FollowContext, allowed: () -> Boolean): FollowUp? {
        val result = store.update { current ->
            if (!allowed()) current to null else current.offer(context, clock(), zoneIdProvider())
        }
        syncUiState(result)
        val item = (result as? StoreUpdateResult.Applied)?.value ?: return null
        if (suggestions.size >= 24) suggestions.keys.firstOrNull()?.let { suggestions.remove(it) }
        suggestions[context.chat] = context to item
        tracing?.mark(TraceKind.Offered, TraceRef(task = item.task, attempt = item.key, source = TraceSource.Deck))
        return item
    }

    internal fun choose(context: FollowContext, item: FollowUp, choice: FollowChoice, allowed: () -> Boolean): Boolean {
        val result = store.update { current ->
            if (!allowed() || suggestions[context.chat]?.second != item) current to false
            else current.resolve(context, item, choice, clock(), zoneIdProvider())
        }
        syncUiState(result)
        if (result !is StoreUpdateResult.Applied || !result.value) return false
        suggestions[context.chat]?.takeIf { it.second == item }?.let { suggestions.remove(context.chat, it) }
        tracing?.mark(TraceKind.Resolved, TraceRef(task = item.task, attempt = item.key, source = TraceSource.Deck))
        return true
    }

    internal fun declined(context: FollowContext, item: FollowUp) {
        val result = store.updateState { state ->
            val current = state.followThrough
            if (current.deferred[item.key] != Long.MAX_VALUE || current.version != item.version ||
                current.shown[item.key] == null) return@updateState state
            val history = (current.history + FollowDecision(clock(), item.kind.name, "Failed")).takeLast(20)
            state.copy(followThrough = current.copy(deferred = current.deferred - item.key, history = history))
        }
        syncUiState(result)
        suggestions[context.chat] = context to item
        tracing?.mark(TraceKind.Declined, TraceRef(task = item.task, attempt = item.key, source = TraceSource.Deck))
    }

    internal fun preferences(args: org.json.JSONObject, chat: String?, allowed: () -> Boolean): String {
        if (!allowed()) return """{"status":"denied"}"""
        return runCatching {
            val pending = chat?.let { suggestions[it] }
            if (args.optString("operation") == "decide") {
                val choice = when (args.optString("choice")) {
                    "later" -> FollowChoice.Later
                    "dismiss" -> FollowChoice.Dismiss
                    "done" -> FollowChoice.Done
                    else -> return """{"status":"invalid"}"""
                }
                if (pending == null || args.length() != 3 || pending.second.key != args.optString("id") ||
                    !choose(pending.first, pending.second, choice, allowed)
                ) return """{"status":"stale"}"""
                return """{"status":"applied"}"""
            }
            val result = store.update { current ->
                if (!allowed()) return@update current to """{"status":"denied"}"""
                val (next, answer) = current.followThrough.command(args, chat, clock(), zoneIdProvider())
                if (pending != null && answer.optString("status") == "ok" &&
                    pending.second == current.nextFollowUp(pending.first, clock(), zoneIdProvider(), pending.second.key)
                ) answer.put("pending", pending.second.preview())
                current.copy(followThrough = next) to answer.toString()
            }
            if (result is StoreUpdateResult.Applied) {
                uiState = store.snapshot()
                result.value
            } else """{"status":"unavailable"}"""
        }.getOrElse { """{"status":"unknown"}""" }
    }

    fun refreshState(): AssistantState {
        val current = store.snapshot()
        uiState = current
        return current
    }

    fun readyHelpSummary(): ReadyHelpSummary = TaskDelivery.readyHelpSummary(store.snapshot(), clock())

    fun recoverAfterCrash(): List<TaskRun> {
        val now = clock()
        val recovered = ArrayList<TaskRun>()
        val result =
            store.update { state ->
                val nextGen = state.ownerGeneration + 1L
                var tasks = state.tasks
                var presentations = state.presentations
                val updatedRuns =
                    state.runs.map { run ->
                        if (!run.isActive) {
                            run
                        } else {
                            val task = tasks[run.taskId]
                            if (run.isCallTask && task != null && !task.isTerminal) {
                                tasks = tasks + (task.taskId to task.copy(status = TaskStatus.Blocked,
                                    blockReason = TaskBlockReason.EXECUTOR_UNVERIFIED, updatedAtMs = now))
                            }
                            val foundArtifacts = artifactStore.scanRunArtifacts(run.taskId, run.runId)
                            if (task != null &&
                                !task.isTerminal &&
                                task.status != TaskStatus.Paused &&
                                run.taskRevision == task.revision &&
                                run.permissionRevision == task.permissionRevision &&
                                foundArtifacts.isNotEmpty()
                            ) {
                                val candidate =
                                    RunOutcomeCandidate(
                                        claimedComplete = true,
                                        summary = task.result?.summary?.ifBlank { foundArtifacts.first().relativePath } ?: foundArtifacts.first().relativePath,
                                        artifacts = foundArtifacts,
                                    )
                                val applied =
                                    AssistantTaskLifecycle.applyRunOutcome(
                                        task = task,
                                        run = run,
                                        currentOwnerGeneration = run.ownerGeneration,
                                        candidate = candidate,
                                        nowMs = now,
                                        readArtifactText = artifactStore::readArtifactText,
                                    )
                                if (applied != null) {
                                    val (updatedTask, check) = applied
                                    tasks = tasks + (updatedTask.taskId to updatedTask)
                                    presentations = updatePresentationForTask(presentations, updatedTask, now)
                                    val finishedRun =
                                        run.copy(
                                            status = if (check.verified) TaskRunStatus.SUCCEEDED else TaskRunStatus.PARTIAL,
                                            verificationPassed = check.verified,
                                            verificationDetail = if (check.verified) "recovered_verified_artifact" else check.missingCriteria.joinToString(","),
                                            artifactIds = foundArtifacts.map { it.artifactId },
                                            finishedAtMs = now,
                                        )
                                    recovered += finishedRun
                                    finishedRun
                                } else {
                                    val interrupted =
                                        run.copy(
                                            status = TaskRunStatus.INTERRUPTED,
                                            verificationDetail = "recovered_stale_run",
                                            decisions = run.decisions.interrupted(),
                                            finishedAtMs = now,
                                        )
                                    recovered += interrupted
                                    interrupted
                                }
                            } else {
                                val interrupted =
                                    run.copy(
                                        status = TaskRunStatus.INTERRUPTED,
                                        verificationDetail = "recovered_without_artifact",
                                        decisions = run.decisions.interrupted(),
                                        finishedAtMs = now,
                                    )
                                recovered += interrupted
                                interrupted
                            }
                        }
                    }
                state.copy(
                    tasks = tasks,
                    runs = updatedRuns,
                    presentations = presentations,
                    ownerGeneration = nextGen,
                ) to recovered
            }
        if (result is StoreUpdateResult.Applied) {
            recovered.forEach { tracing?.mark(TraceKind.Recovered, it.ref()) }
        }
        syncUiState(result)
        return recovered
    }

    fun registerSource(
        sourceId: String,
        type: TaskSourceType,
        reference: String,
        label: String,
        enabled: Boolean = false,
    ): TaskSource {
        val now = clock()
        val res =
            store.update { state ->
                val existing = state.sources[sourceId]
                if (existing != null && existing.label == label && existing.reference == reference &&
                    (!enabled || existing.enabled)) return@update state to existing
                val next =
                    if (existing != null) {
                        existing.copy(
                            reference = reference,
                            label = label,
                            enabled = existing.enabled || enabled,
                            availability = if (existing.availability == TaskSourceAvailability.REVOKED && !enabled) TaskSourceAvailability.REVOKED else TaskSourceAvailability.AVAILABLE,
                            revision = existing.revision + 1L,
                        )
                    } else {
                        TaskSource(
                            sourceId = sourceId,
                            type = type,
                            enabled = enabled,
                            revision = 1L,
                            reference = reference,
                            label = label,
                            availability = TaskSourceAvailability.AVAILABLE,
                            lastCheckedAtMs = now,
                        )
                    }
                state.copy(sources = state.sources + (sourceId to next)) to next
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value ?: store.snapshot().sources.getValue(sourceId)
    }

    fun setSourceEnabled(
        sourceId: String,
        enabled: Boolean,
    ): Boolean {
        val now = clock()
        if (!enabled) {
            val revoked = store.revokeSource(sourceId, now)
            syncUiState(revoked)
            if (revoked is StoreUpdateResult.Applied) {
                revoked.value.forEach { runId -> cancelledRuns[runId] = "source_revoked:$sourceId" }
                return true
            }
            return false
        }
        val res =
            store.update { state ->
                val existing = state.sources[sourceId] ?: return@update state to false
                val updated =
                    existing.copy(
                        enabled = true,
                        availability = TaskSourceAvailability.AVAILABLE,
                        unavailableReason = null,
                        revision = existing.revision + 1L,
                        lastCheckedAtMs = now,
                    )
                state.copy(sources = state.sources + (sourceId to updated)) to true
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value == true
    }

    internal fun beginCallTask(id: String, goal: String, bin: String, budget: RunBudget): TaskRun? {
        val now = clock()
        val result = store.update { state ->
            if (id in state.tasks || goal.isBlank() || bin !in setOf("agy", "codex")) return@update state to null
            val task = AssistantTask(
                taskId = id, origin = TaskLifecycleOrigin.EXPLICIT_REQUEST,
                basisHash = AssistantHashing.basisHash("voice", id, goal), sourceRefs = emptyList(),
                title = goal.take(64), goal = goal, criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, goal),
                nextStep = goal, status = TaskStatus.Waiting, targetAgentBin = bin, createdAtMs = now, updatedAtMs = now,
            )
            val run = TaskRun("voice-$id", id, RunOrigin.USER_MANUAL, task.revision, task.conditionRevision,
                task.permissionRevision, state.ownerGeneration, bin, TaskRunStatus.RUNNING, budget, startedAtMs = now)
            state.copy(tasks = state.tasks + (id to task), runs = state.runs + run) to run
        }
        syncUiState(result)
        return (result as? StoreUpdateResult.Applied)?.value
    }

    internal fun updateCallTask(
        claimed: TaskRun,
        goal: String,
        status: TaskStatus,
        operations: Int,
        finding: String? = null,
        outcome: TaskRunStatus? = null,
        blocker: String? = null,
        decisions: List<TaskDecision>? = null,
    ): TaskRun? {
        val now = clock()
        val result = store.update { state ->
            val task = state.tasks[claimed.taskId] ?: return@update state to null
            val run = state.runs.find { it.runId == claimed.runId && it.isActive } ?: return@update state to null
            if (!run.isCallTask || task.isTerminal || task.revision != claimed.taskRevision || run != claimed ||
                state.ownerGeneration != claimed.ownerGeneration || task.permissionRevision != claimed.permissionRevision
            ) return@update state to null
            if (decisions != null) {
                if (goal != task.goal || status != TaskStatus.Waiting || finding != null || outcome != null ||
                    blocker != null) return@update state to null
                val recorded = run.copy(decisions = decisions)
                return@update state.copy(runs = state.runs.map { if (it.runId == run.runId) recorded else it }) to recorded
            }
            val runStatus = when (status) {
                TaskStatus.Completed -> outcome ?: TaskRunStatus.SUCCEEDED
                TaskStatus.Blocked -> outcome ?: TaskRunStatus.INTERRUPTED
                TaskStatus.Cancelled -> TaskRunStatus.CANCELLED
                else -> TaskRunStatus.RUNNING
            }
            if (outcome != null && outcome != runStatus) return@update state to null
            if (status == TaskStatus.Blocked && runStatus !in setOf(TaskRunStatus.PARTIAL, TaskRunStatus.INTERRUPTED, TaskRunStatus.FAILED)) return@update state to null
            if (status == TaskStatus.Completed && runStatus !in setOf(TaskRunStatus.SUCCEEDED, TaskRunStatus.PARTIAL)) return@update state to null
            val hasResult = runStatus == TaskRunStatus.SUCCEEDED || runStatus == TaskRunStatus.PARTIAL
            if (if (hasResult) finding.isNullOrBlank() else finding != null) return@update state to null
            if (blocker != null && status != TaskStatus.Blocked) return@update state to null
            val evidence = if (runStatus == TaskRunStatus.SUCCEEDED) {
                val observation = finding ?: return@update state to null
                val candidate = RunOutcomeCandidate(true, observation, observedFacts = listOf(observation))
                CompletionVerifier.verify(task, candidate, now).evidence ?: return@update state to null
            } else null
            val changed = goal != task.goal
            val done = status == TaskStatus.Blocked || status == TaskStatus.Cancelled || finding != null
            val updated = task.copy(
                title = goal.take(64), goal = goal, nextStep = finding ?: goal, status = status, updatedAtMs = now,
                revision = task.revision + 1, conditionRevision = task.conditionRevision + if (changed) 1 else 0,
                criterion = task.criterion.copy(description = goal),
                blockReason = if (status == TaskStatus.Blocked) TaskBlockReason.EXECUTOR_UNVERIFIED else TaskBlockReason.NONE,
                blockDetail = blocker,
                result = finding?.let {
                    TaskResult(1L, it, completionEvidence = evidence, producedAtMs = now, partial = runStatus == TaskRunStatus.PARTIAL)
                },
            )
            val updatedRun = run.copy(
                taskRevision = updated.revision, conditionRevision = updated.conditionRevision,
                accounting = RunAccounting((now - run.startedAtMs).coerceAtLeast(0L), operations),
                status = runStatus,
                verificationPassed = evidence != null,
                decisions = when {
                    done -> run.decisions.interrupted(status == TaskStatus.Cancelled)
                    else -> run.decisions
                },
                finishedAtMs = now.takeIf { done },
            )
            state.copy(tasks = state.tasks + (task.taskId to updated),
                runs = state.runs.map { if (it.runId == run.runId) updatedRun else it },
                presentations = updatePresentationForTask(state.presentations, updated, now)) to updatedRun
        }
        syncUiState(result)
        val saved = (result as? StoreUpdateResult.Applied)?.value
        if (saved == null) tracing?.mark(TraceKind.Stale, claimed.ref())
        return saved
    }

    fun createManualTask(
        title: String,
        goal: String,
        constraints: List<String> = emptyList(),
        criterion: CompletionCriterion = CompletionCriterion(CompletionCriterionKind.USER_CONFIRMATION, goal),
        nextStep: String = goal,
        sourceIds: Set<String> = emptySet(),
        allowWebResearch: Boolean = false,
        allowDraftCreation: Boolean = true,
        allowBackground: Boolean = false,
        deadlineAtMs: Long? = null,
    ): AssistantTask? {
        val now = clock()
        val id = "task-${UUID.randomUUID().toString().take(8)}"
        val basis = AssistantHashing.basisHash("manual", "$id-$now", goal)
        val task =
            AssistantTask(
                taskId = id,
                origin = TaskLifecycleOrigin.MANUAL_CREATED,
                basisHash = basis,
                sourceRefs = emptyList(),
                title = title.trim().ifEmpty { goal.take(64) },
                goal = goal.trim(),
                constraints = constraints,
                criterion = criterion,
                nextStep = nextStep.trim(),
                status = TaskStatus.Ready,
                deadlineAtMs = deadlineAtMs,
                scope =
                    TaskScope(
                        allowedSourceIds = sourceIds,
                        allowWebResearch = allowWebResearch,
                        allowDraftCreation = allowDraftCreation,
                        allowBackground = allowBackground,
                    ),
                createdAtMs = now,
                updatedAtMs = now,
            )
        val res = store.upsertTaskFromBasis(task, now)
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value
    }

    fun addOrUpdateTask(task: AssistantTask): AssistantTask? {
        val res = store.upsertTaskFromBasis(task, clock())
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value
    }

    fun addFileSource(relativePath: String): TaskSource? {
        val normalized = relativePath.trim().trimStart('/')
        if (normalized.isEmpty() || ".." in normalized.split('/')) return null
        val sourceId = "file:$normalized"
        val label = normalized.substringAfterLast('/').ifBlank { normalized }
        return registerSource(
            sourceId = sourceId,
            type = TaskSourceType.FILE,
            reference = normalized,
            label = label,
            enabled = true,
        )
    }

    suspend fun scanPermittedSources(
        sourceIds: Set<String>? = null,
        background: Boolean = false,
    ): DiscoveryOutcome = scanMutex.withLock {
        busyOperation = true
        try {
            val now = clock()
            val state = store.snapshot()
            val targets =
                state.sources.values.filter { src ->
                    src.enabled &&
                        src.availability != TaskSourceAvailability.REVOKED &&
                        (sourceIds == null || src.sourceId in sourceIds)
                }
            val updates = mutableMapOf<String, TaskSource>()
            val pages = mutableListOf<SourceReadOutcome.Available>()
            for (src in targets.sortedBy { it.lastCheckedAtMs ?: 0L }) {
                when (val read = sourceReader.read(src, now, commit = false, cursor = state.committedSources[src.sourceId])) {
                    is SourceReadOutcome.Available -> {
                        updates[src.sourceId] = read.source
                        pages += read
                    }
                    is SourceReadOutcome.Unavailable -> updates[src.sourceId] = read.source
                    is SourceReadOutcome.NotPermitted -> Unit
                }
            }
            val records = pages.flatMap { it.newRecords }.sortedBy { row ->
                state.committedSources[row.sourceId]?.lastIndexedAtMs ?: 0L
            }
            val permitted = records.filter { row ->
                val chat = row.entryId.substringBefore('/', "")
                state.followThrough.allows(chat, row.text, now, zoneIdProvider()) &&
                    dev.omalauncher.voice.live.safeData(row.text, row.text.length) == row.text.trim()
            }
            val excluded = records.toSet() - permitted.toSet()
            if (permitted.isNotEmpty()) {
                val checked = store.update { current ->
                    val timestamps = TaskSchedulePolicy.pruneRollingTimestamps(current.backgroundRunTimestampsMs, now)
                    val valid = canInspectSources() && state.ownerGeneration == current.ownerGeneration &&
                        updates.keys.all { state.sources[it] == current.sources[it] } &&
                        current.followThrough.version == state.followThrough.version &&
                        (!background || current.settings.backgroundEnabled && timestamps.size < TaskSchedulePolicy.MAX_BACKGROUND_RUNS_PER_24H)
                    if (!valid || !background) current to valid
                    else current.copy(backgroundRunTimestampsMs = timestamps + now) to true
                }
                if (checked !is StoreUpdateResult.Applied || !checked.value) {
                    return@withLock DiscoveryOutcome(emptyList(), listOf("stale_scan"), RunAccounting())
                }
            }
            val outcome = discovery.discover(state.copy(sources = state.sources + updates), permitted, now)
            val cursors = mutableMapOf<String, SourceIndexEntry>()
            for (page in pages) {
                val id = page.source.sourceId
                val remaining = page.newRecords.filterNot { it in excluded || "$id|${it.fingerprint}" in outcome.processed }
                val partial = remaining.isNotEmpty()
                val consumed = page.newRecords.size - remaining.size
                if (partial) updates[id] = page.source.copy(incompleteCoverage = true)
                cursors[id] = page.cursor.copy(
                    seenFingerprints = (page.cursor.seenFingerprints - remaining.map { it.fingerprint }.toSet()).toList().takeLast(2048).toSet(),
                    lastIndexedAtMs = if (partial && consumed == 0) state.committedSources[id]?.lastIndexedAtMs ?: 0L else now,
                    lastFileFingerprint = if (partial) state.committedSources[id]?.lastFileFingerprint else page.cursor.lastFileFingerprint,
                    incompleteCoverage = partial || page.cursor.incompleteCoverage,
                )
            }
            val batch = outcome.acceptedOrUpdatedTasks.filter { t -> t.sourceRefs.all { "${it.sourceId}|${it.fingerprint}" in outcome.processed } }
            if (!canInspectSources()) return@withLock DiscoveryOutcome(emptyList(), listOf("stale_scan"), outcome.accounting)
            val saved = store.commitScan(state, updates, cursors, batch, now, if (background) outcome.accounting else null)
            syncUiState(saved)
            val committed = saved is StoreUpdateResult.Applied && saved.value
            tracing?.mark(when {
                !committed -> TraceKind.Stale
                updates.values.any { it.availability != TaskSourceAvailability.AVAILABLE || it.incompleteCoverage } -> TraceKind.SourcePartial
                else -> TraceKind.SourceChecked
            }, TraceRef(source = TraceSource.Background), outcome.processed.size.toLong())
            if (committed) outcome.copy(acceptedOrUpdatedTasks = batch)
            else DiscoveryOutcome(emptyList(), listOf("stale_scan"), outcome.accounting)
        } finally {
            busyOperation = false
        }
    }

    fun acceptCandidate(
        taskId: String,
        allowWebResearch: Boolean? = null,
        allowDraftCreation: Boolean? = null,
        allowBackground: Boolean = false,
    ): AssistantTask? {
        val now = clock()
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to null
                if (task.status != TaskStatus.Candidate && task.status != TaskStatus.NeedsInput) {
                    return@update state to task
                }
                val nextScope =
                    task.scope.copy(
                        allowWebResearch = allowWebResearch ?: task.scope.allowWebResearch,
                        allowDraftCreation = allowDraftCreation ?: task.scope.allowDraftCreation,
                        allowBackground = allowBackground,
                    )
                val accepted = AssistantTaskLifecycle.acceptCandidate(task, now, scope = nextScope)
                val nextPres = updatePresentationForTask(state.presentations, accepted, now)
                state.copy(
                    tasks = state.tasks + (taskId to accepted),
                    presentations = nextPres,
                ) to accepted
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value
    }

    fun pauseTask(taskId: String): AssistantTask? {
        val now = clock()
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to null
                val paused = AssistantTaskLifecycle.pause(task, now)
                val cancelled = ArrayList<String>()
                val nextRuns =
                    state.runs.map { run ->
                        if (run.taskId == taskId && run.isActive) {
                            cancelled += run.runId
                            run.copy(status = TaskRunStatus.CANCELLED, verificationDetail = "task_paused", finishedAtMs = now)
                        } else {
                            run
                        }
                    }
                cancelled.forEach { cancelledRuns[it] = "task_paused" }
                state.copy(
                    tasks = state.tasks + (taskId to paused),
                    runs = nextRuns,
                ) to paused
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value
    }

    fun resumeTask(taskId: String): AssistantTask? {
        val now = clock()
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to null
                if (task.status != TaskStatus.Paused && task.status != TaskStatus.Blocked) {
                    return@update state to task
                }
                val resumed = AssistantTaskLifecycle.resume(task, now)
                state.copy(tasks = state.tasks + (taskId to resumed)) to resumed
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value
    }

    fun cancelTask(taskId: String): AssistantTask? = cancelTask(taskId, callOnly = false)

    internal fun stopCallTask(taskId: String) {
        cancelTask(taskId, callOnly = true)
    }

    private fun cancelTask(taskId: String, callOnly: Boolean): AssistantTask? {
        if (!callOnly) wakeScheduler?.cancelOneShot(taskId)
        val now = clock()
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to null
                val call = state.runs.any { it.taskId == taskId && it.isActive && it.isCallTask }
                if (callOnly && !call) return@update state to null
                val cancelledTask = AssistantTaskLifecycle.cancel(task, now)
                val nextRuns =
                    state.runs.map { run ->
                        if (run.taskId == taskId && run.isActive) {
                            if (!run.isCallTask) cancelledRuns[run.runId] = "task_cancelled"
                            run.copy(status = TaskRunStatus.CANCELLED, verificationDetail = "task_cancelled",
                                decisions = run.decisions.interrupted(cancel = true), finishedAtMs = now)
                        } else {
                            run
                        }
                    }
                state.copy(
                    tasks = state.tasks + (taskId to cancelledTask),
                    runs = nextRuns,
                ) to (cancelledTask to call)
            }
        syncUiState(res)
        val (task, call) = (res as? StoreUpdateResult.Applied)?.value ?: return null
        if (call) onCallStopped(taskId)
        return task
    }

    fun markAlreadyDone(taskId: String): AssistantTask? {
        val now = clock()
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to null
                val done = AssistantTaskLifecycle.markCompletedByUser(task, now)
                val nextRuns =
                    state.runs.map { run ->
                        if (run.taskId == taskId && run.isActive) {
                            cancelledRuns[run.runId] = "user_marked_done"
                            run.copy(status = TaskRunStatus.CANCELLED, verificationDetail = "user_marked_done", finishedAtMs = now)
                        } else {
                            run
                        }
                    }
                val nextPres =
                    state.presentations + (
                        taskId to
                            (state.presentations[taskId] ?: TaskPresentation(taskId = taskId)).copy(
                                resultRevision = done.result?.resultRevision ?: 0L,
                                seen = true,
                                savedAtMs = now,
                            )
                    )
                state.copy(
                    tasks = state.tasks + (taskId to done),
                    runs = nextRuns,
                    presentations = nextPres,
                ) to done
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value
    }

    fun scheduleTask(
        goal: String,
        scheduledAtMs: Long,
        requiresDevice: Boolean = false,
        targetAgentBin: String? = null,
    ): AssistantTask? {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return null
        val now = clock()
        val id = "sched-${UUID.randomUUID().toString().take(8)}"
        val basis = AssistantHashing.basisHash("scheduled", "$id-$now", cleanGoal)
        val task =
            AssistantTask(
                taskId = id,
                origin = TaskLifecycleOrigin.MANUAL_CREATED,
                basisHash = basis,
                sourceRefs = emptyList(),
                title = cleanGoal.take(64),
                goal = cleanGoal,
                constraints = emptyList(),
                criterion = CompletionCriterion(CompletionCriterionKind.USER_CONFIRMATION, cleanGoal),
                nextStep = cleanGoal,
                status = TaskStatus.Waiting,
                nextCheckAtMs = scheduledAtMs,
                scheduledAtMs = scheduledAtMs,
                oneShot = true,
                dispatchToAgent = true,
                requiresDevice = requiresDevice,
                targetAgentBin = targetAgentBin?.trim()?.takeIf { it.isNotEmpty() },
                waitingForUnlock = false,
                scope =
                    TaskScope(
                        allowedSourceIds = emptySet(),
                        allowWebResearch = true,
                        allowDraftCreation = true,
                        allowBackground = true,
                    ),
                createdAtMs = now,
                updatedAtMs = now,
            )
        val res = store.upsertTaskFromBasis(task, now)
        syncUiState(res)
        val saved = (res as? StoreUpdateResult.Applied)?.value ?: return null
        wakeScheduler?.scheduleOneShot(saved.taskId, scheduledAtMs)
        return saved
    }

    fun hasTasksWaitingForUnlock(): Boolean =
        store.snapshot().tasks.values.any { !it.isTerminal && it.isScheduledDispatch && it.waitingForUnlock }

    fun hasDueDeviceScheduledTasks(targetTaskId: String? = null): Boolean {
        val now = clock()
        return store.snapshot().tasks.values.any { task ->
            !task.isTerminal &&
                task.status != TaskStatus.Paused &&
                task.isScheduledDispatch &&
                task.requiresDevice &&
                (targetTaskId == null || task.taskId == targetTaskId) &&
                (task.scheduledAtMs ?: Long.MAX_VALUE) <= now
        }
    }

    fun resyncScheduledWakes() {
        val now = clock()
        store.snapshot().tasks.values
            .filter { !it.isTerminal && it.status != TaskStatus.Paused && it.isScheduledDispatch }
            .forEach { task ->
                val triggerAt = task.scheduledAtMs ?: return@forEach
                if (triggerAt > now && !task.waitingForUnlock) {
                    wakeScheduler?.scheduleOneShot(task.taskId, triggerAt)
                }
            }
    }

    fun claimDueScheduledTasks(
        isDeviceLocked: Boolean,
        targetTaskId: String? = null,
        canRunDeviceWhileLocked: Boolean = false,
    ): List<ScheduledDispatchAction> {
        val now = clock()
        val res =
            store.update { state ->
                val actions = ArrayList<ScheduledDispatchAction>()
                var updatedTasks = state.tasks
                val candidates =
                    state.tasks.values
                        .filter { task ->
                            !task.isTerminal &&
                                task.status != TaskStatus.Paused &&
                                task.isScheduledDispatch &&
                                (targetTaskId == null || task.taskId == targetTaskId) &&
                                (task.scheduledAtMs ?: Long.MAX_VALUE) <= now
                        }
                        .sortedBy { it.scheduledAtMs ?: Long.MAX_VALUE }
                for (task in candidates) {
                    if (task.requiresDevice && isDeviceLocked && !canRunDeviceWhileLocked) {
                        if (!task.waitingForUnlock) {
                            val waiting =
                                task.copy(
                                    waitingForUnlock = true,
                                    revision = task.revision + 1L,
                                    updatedAtMs = now,
                                )
                            updatedTasks = updatedTasks + (task.taskId to waiting)
                            actions += ScheduledDispatchAction.NotifyWaitingUnlock(waiting)
                        } else if (targetTaskId != null) {
                            actions += ScheduledDispatchAction.NotifyWaitingUnlock(task)
                        }
                    } else {
                        val dispatched =
                            task.copy(
                                status = TaskStatus.Completed,
                                waitingForUnlock = false,
                                nextCheckAtMs = null,
                                revision = task.revision + 1L,
                                updatedAtMs = now,
                                result =
                                    TaskResult(
                                        resultRevision = (task.result?.resultRevision ?: 0L) + 1L,
                                        summary = task.goal,
                                        producedAtMs = now,
                                        partial = false,
                                    ),
                            )
                        updatedTasks = updatedTasks + (task.taskId to dispatched)
                        actions += ScheduledDispatchAction.DispatchNow(dispatched)
                    }
                }
                state.copy(tasks = updatedTasks) to actions
            }
        syncUiState(res)
        val actions = (res as? StoreUpdateResult.Applied)?.value.orEmpty()
        for (action in actions) {
            if (action is ScheduledDispatchAction.DispatchNow) {
                wakeScheduler?.cancelOneShot(action.task.taskId)
            }
        }
        return actions
    }

    fun claimScheduledTaskNow(taskId: String): AssistantTask? {
        val now = clock()
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to null
                if (task.isTerminal || !task.isScheduledDispatch) return@update state to null
                val dispatched =
                    task.copy(
                        status = TaskStatus.Completed,
                        waitingForUnlock = false,
                        nextCheckAtMs = null,
                        revision = task.revision + 1L,
                        updatedAtMs = now,
                        result =
                            TaskResult(
                                resultRevision = (task.result?.resultRevision ?: 0L) + 1L,
                                summary = task.goal,
                                producedAtMs = now,
                                partial = false,
                            ),
                    )
                state.copy(tasks = state.tasks + (taskId to dispatched)) to dispatched
            }
        syncUiState(res)
        val claimed = (res as? StoreUpdateResult.Applied)?.value
        if (claimed != null) {
            wakeScheduler?.cancelOneShot(taskId)
        }
        return claimed
    }

    fun snoozeScheduledTask(
        taskId: String,
        delayMs: Long = 15L * 60_000L,
    ): AssistantTask? {
        val now = clock()
        val triggerAt = now + delayMs.coerceAtLeast(60_000L)
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to null
                if (task.isTerminal || !task.isScheduledDispatch) return@update state to null
                val updated =
                    task.copy(
                        status = TaskStatus.Waiting,
                        scheduledAtMs = triggerAt,
                        nextCheckAtMs = triggerAt,
                        waitingForUnlock = false,
                        revision = task.revision + 1L,
                        updatedAtMs = now,
                    )
                state.copy(tasks = state.tasks + (taskId to updated)) to updated
            }
        syncUiState(res)
        val saved = (res as? StoreUpdateResult.Applied)?.value
        if (saved != null) {
            wakeScheduler?.scheduleOneShot(taskId, triggerAt)
        }
        return saved
    }

    fun deleteTask(
        taskId: String,
        forgetSuppression: Boolean = false,
    ): Boolean {
        wakeScheduler?.cancelOneShot(taskId)
        store.snapshot().runs.filter { it.taskId == taskId && it.isActive }.forEach {
            cancelledRuns[it.runId] = "task_deleted"
        }
        val res = store.deleteTask(taskId, forgetSuppression = forgetSuppression, deleteArtifacts = artifactStore::deleteTaskArtifacts)
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value == true
    }

    fun snoozeCard(
        taskId: String,
        durationMs: Long = 2L * 60L * 60L * 1000L,
    ): Boolean {
        val until = clock() + durationMs.coerceAtLeast(60_000L)
        val res =
            store.update { state ->
                if (taskId !in state.tasks) return@update state to false
                val current = state.presentations[taskId] ?: TaskPresentation(taskId = taskId)
                val next = current.copy(snoozedUntilMs = until)
                state.copy(presentations = state.presentations + (taskId to next)) to true
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value == true
    }

    fun hideCard(taskId: String): Boolean {
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to false
                val current = state.presentations[taskId] ?: TaskPresentation(taskId = taskId)
                val stepFp = AssistantHashing.stepFingerprint(task.nextStep, task.questionForUser, task.status)
                val resultRev = task.result?.resultRevision ?: 0L
                val next =
                    current.copy(
                        hidden = true,
                        hiddenForResultRevision = resultRev,
                        hiddenForNextStep = stepFp,
                    )
                state.copy(presentations = state.presentations + (taskId to next)) to true
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value == true
    }

    fun setBackgroundEnabled(
        enabled: Boolean,
        linuxAvailable: Boolean = true,
    ): Boolean {
        val now = clock()
        val res =
            store.update { state ->
                val nextSettings = state.settings.copy(backgroundEnabled = enabled)
                val nextRuns =
                    if (!enabled) {
                        state.runs.map { run ->
                            if (run.isActive && run.origin == RunOrigin.BACKGROUND_FOLLOW_THROUGH) {
                                cancelledRuns[run.runId] = "background_disabled"
                                run.copy(status = TaskRunStatus.CANCELLED, verificationDetail = "background_disabled", finishedAtMs = now)
                            } else {
                                run
                            }
                        }
                    } else {
                        state.runs
                    }
                state.copy(settings = nextSettings, runs = nextRuns) to true
            }
        syncUiState(res)
        if (res !is StoreUpdateResult.Applied) return false
        wakeScheduler?.let { scheduler ->
            scheduler.syncSchedule(backgroundEnabled = enabled, linuxAvailable = linuxAvailable)
            if (enabled && linuxAvailable) res.state.tasks.values.forEach(scheduler::scheduleRetry)
        }
        return res.value
    }

    fun setNotificationsEnabled(enabled: Boolean): Boolean {
        val res =
            store.update { state ->
                state.copy(settings = state.settings.copy(notificationsEnabled = enabled)) to true
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value == true
    }

    fun setTaskBackgroundAllowed(
        taskId: String,
        allowed: Boolean,
    ): Boolean {
        val now = clock()
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to false
                if (task.status == TaskStatus.Candidate || task.isTerminal) return@update state to false
                val updated =
                    task.copy(
                        scope = task.scope.copy(allowBackground = allowed),
                        permissionRevision = task.permissionRevision + 1L,
                        revision = task.revision + 1L,
                        updatedAtMs = now,
                    )
                state.copy(tasks = state.tasks + (taskId to updated)) to true
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value == true
    }

    fun onLinuxUnavailable() {
        val now = clock()
        val res =
            store.update { state ->
                val nextRuns =
                    state.runs.map { run ->
                        if (run.isActive) {
                            cancelledRuns[run.runId] = "linux_unavailable"
                            run.copy(status = TaskRunStatus.CANCELLED, verificationDetail = "linux_unavailable", finishedAtMs = now)
                        } else {
                            run
                        }
                    }
                state.copy(runs = nextRuns) to Unit
            }
        syncUiState(res)
        wakeScheduler?.cancelAll()
    }

    fun onEventTrigger(
        reason: String,
        linuxAvailable: Boolean,
    ): Boolean {
        val settings = store.snapshot().settings
        return wakeScheduler?.notifyEvent(reason, settings.backgroundEnabled, linuxAvailable) == true
    }

    fun handleCardAction(action: TaskCardAction): CardActionOutcome {
        val state = store.snapshot()
        val task = state.tasks[action.taskId] ?: return CardActionOutcome.NotFound(action.taskId)
        return when (action) {
            is TaskCardAction.OpenResult -> {
                val result = task.result
                if (result == null) {
                    return CardActionOutcome.DecisionOpened(task)
                }
                val texts = LinkedHashMap<String, String>()
                val missing = ArrayList<String>()
                for (artifact in result.artifacts) {
                    val content = artifactStore.readArtifactText(artifact)
                    if (content != null) {
                        texts[artifact.relativePath] = content
                    } else {
                        missing += artifact.relativePath
                    }
                }
                if (missing.isNotEmpty() && texts.isEmpty()) {
                    return CardActionOutcome.ArtifactMissing(task, missing)
                }
                markSeen(task.taskId, result.resultRevision)
                CardActionOutcome.ResultOpened(store.snapshot().tasks[task.taskId] ?: task, texts)
            }

            is TaskCardAction.OpenDecision -> {
                CardActionOutcome.DecisionOpened(task)
            }

            is TaskCardAction.ReviewCandidate -> {
                if (task.status != TaskStatus.Candidate) {
                    CardActionOutcome.StaleTask(task, "no_longer_candidate:${task.status.name}")
                } else {
                    CardActionOutcome.CandidateOpened(task)
                }
            }

            is TaskCardAction.ContinueTask -> {
                when {
                    task.isTerminal -> CardActionOutcome.StaleTask(task, "task_already_closed:${task.status.name}")
                    task.status == TaskStatus.Paused -> CardActionOutcome.StaleTask(task, "task_is_paused")
                    task.status == TaskStatus.Candidate -> CardActionOutcome.RequiresAcceptance(task)
                    task.revision != action.taskRevision -> CardActionOutcome.StaleTask(task, "stale_revision:${action.taskRevision}!=${task.revision}")
                    else -> CardActionOutcome.ReadyToContinue(task)
                }
            }
        }
    }

    fun markSeen(
        taskId: String,
        resultRevision: Long,
    ) {
        val res =
            store.update { state ->
                val existing = state.presentations[taskId] ?: TaskPresentation(taskId = taskId)
                val updated =
                    existing.copy(
                        seen = true,
                        resultRevision = maxOf(existing.resultRevision, resultRevision),
                    )
                state.copy(presentations = state.presentations + (taskId to updated)) to Unit
            }
        syncUiState(res)
    }

    fun claimRun(
        taskId: String,
        origin: RunOrigin,
        agentBin: String?,
        expectedRevision: Long? = null,
    ): TaskRun? {
        val now = clock()
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to null
                if (expectedRevision != null && task.revision != expectedRevision) return@update state to null
                if (task.isTerminal || task.status == TaskStatus.Paused) return@update state to null
                if (state.runs.any { it.taskId == taskId && it.isActive }) return@update state to null
                var timestamps = TaskSchedulePolicy.pruneRollingTimestamps(state.backgroundRunTimestampsMs, now)
                if (origin == RunOrigin.BACKGROUND_FOLLOW_THROUGH) {
                    if (!state.settings.backgroundEnabled) return@update state to null
                    if (state.runs.any { it.isActive && it.origin == RunOrigin.BACKGROUND_FOLLOW_THROUGH }) return@update state to null
                    if (timestamps.size >= TaskSchedulePolicy.MAX_BACKGROUND_RUNS_PER_24H) return@update state to null
                    timestamps = timestamps + now
                }
                val run =
                    TaskRun(
                        runId = "run-${UUID.randomUUID().toString().take(8)}",
                        taskId = taskId,
                        origin = origin,
                        taskRevision = task.revision,
                        conditionRevision = task.conditionRevision,
                        permissionRevision = task.permissionRevision,
                        ownerGeneration = state.ownerGeneration,
                        agentBin = agentBin,
                        status = TaskRunStatus.CLAIMED,
                        startedAtMs = now,
                    )
                state.copy(
                    runs = state.runs + run,
                    backgroundRunTimestampsMs = timestamps,
                ) to run
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value
    }

    suspend fun continueTaskManually(
        taskId: String,
        agentBin: String,
        agentVersion: String?,
        profile: TaskExecutionProfile = TaskExecutionProfile.SNAPSHOT_ONLY,
    ): TaskRunExecutionOutcome =
        runMutex.withLock {
            val state = store.snapshot()
            val task =
                state.tasks[taskId]
                    ?: return@withLock TaskRunExecutionOutcome.Cancelled("task_not_found", RunAccounting())
            if (task.isTerminal || task.status == TaskStatus.Paused || task.status == TaskStatus.Candidate) {
                return@withLock TaskRunExecutionOutcome.Cancelled("task_not_runnable:${task.status.name}", RunAccounting())
            }
            val claimed =
                claimRun(taskId, RunOrigin.USER_MANUAL, agentBin)
                    ?: return@withLock TaskRunExecutionOutcome.Cancelled("already_running", RunAccounting())
            executeClaimedRun(task, claimed, agentBin, agentVersion, profile)
        }

    suspend fun evaluateBackgroundTick(
        env: EnvironmentAvailability,
        systemNotificationsAllowed: Boolean,
        retry: BackgroundRetry? = null,
        wakeId: String? = null,
        onNotify: (NotificationDecision.Deliver) -> Unit = {},
    ): BackgroundTickOutcome =
        runMutex.withLock {
            val now = clock()
            val attempt = TraceRef(source = TraceSource.Background, attempt = wakeId ?: java.util.UUID.randomUUID().toString(), task = retry?.taskId, version = retry?.revision ?: 0L)
            tracing?.mark(TraceKind.Wake, attempt)
            markExpiredDeadlines(now)
            val state = store.snapshot()
            val selection = if (retry == null) {
                TaskSchedulePolicy.selectNextBackgroundTask(state, env, now)
            } else {
                val task = state.tasks[retry.taskId]
                if (task == null || TaskSchedulePolicy.pendingRetry(task) != retry) {
                    tracing?.mark(TraceKind.Stale, attempt)
                    return@withLock BackgroundTickOutcome.Deferred("stale_retry")
                }
                TaskSchedulePolicy.evaluateTask(state, task, env, now)
            }
            when (selection) {
                is BackgroundEligibility.Deferred -> {
                    tracing?.mark(selection.traceKind(state.settings.backgroundEnabled), attempt)
                    if (retry != null) {
                        val due = state.tasks[retry.taskId]?.nextCheckAtMs
                        if (due == null || due <= now) tracing?.mark(TraceKind.NoDeadline, attempt)
                        else tracing?.mark(TraceKind.Retry, attempt, due - now)
                    }
                    if (retry == null && selection.blockReason in setOf(
                            TaskBlockReason.LINUX_UNAVAILABLE, TaskBlockReason.NETWORK_UNAVAILABLE, TaskBlockReason.EXECUTOR_UNVERIFIED,
                        )
                    ) {
                        recordEnvironmentBlockForDueTasks(selection.blockReason, selection.reason, now)
                    }
                    if (retry == null && state.sources.values.any { it.enabled } && env.networkAvailable && canInspectSources() &&
                        TaskSchedulePolicy.evaluateGlobalGate(state, env, now) == null &&
                        !TaskDelivery.isQuietHours(now, zoneIdProvider(), state.settings) &&
                        state.followThrough.allows("", "", now, zoneIdProvider())
                    ) scanPermittedSources(background = true)
                    BackgroundTickOutcome.Deferred(selection.reason, selection.blockReason)
                }

                is BackgroundEligibility.Eligible -> {
                    val task = selection.task
                    val profile =
                        if (task.scope.allowWebResearch) {
                            TaskExecutionProfile.RESTRICTED_RESEARCH
                        } else {
                            TaskExecutionProfile.SNAPSHOT_ONLY
                        }
                    val claimed =
                        claimRun(task.taskId, RunOrigin.BACKGROUND_FOLLOW_THROUGH, selection.agentBin, task.revision)
                            ?: run {
                                tracing?.mark(TraceKind.Declined, attempt.copy(task = task.taskId, version = task.revision))
                                return@withLock BackgroundTickOutcome.Deferred("claim_failed")
                            }
                    tracing?.mark(TraceKind.Slot, claimed.ref().copy(attempt = attempt.attempt))
                    val exec = executeClaimedRun(task, claimed, selection.agentBin, selection.agentVersion, profile)
                    val updatedState = store.snapshot()
                    val updatedTask = updatedState.tasks[task.taskId] ?: task
                    val updatedPres = updatedState.presentations[task.taskId]
                    val decision =
                        TaskDelivery.evaluateNotification(
                            task = updatedTask,
                            presentation = updatedPres,
                            settings = updatedState.settings,
                            systemNotificationsAllowed = systemNotificationsAllowed,
                            nowMs = clock(),
                            zoneId = zoneIdProvider(),
                        )
                    tracing?.mark(decision.traceKind(), claimed.ref().copy(result = updatedTask.result?.resultRevision ?: 0L))
                    if (decision is NotificationDecision.Deliver) {
                        recordNotificationSent(decision.taskId, decision.resultRevision, clock())
                        onNotify(decision)
                    }
                    val finalRunStatus =
                        when (exec) {
                            is TaskRunExecutionOutcome.Finished -> exec.runStatus
                            is TaskRunExecutionOutcome.Cancelled -> TaskRunStatus.CANCELLED
                            is TaskRunExecutionOutcome.Blocked -> TaskRunStatus.FAILED
                        }
                    BackgroundTickOutcome.Executed(
                        taskId = task.taskId,
                        runId = claimed.runId,
                        taskStatus = updatedTask.status,
                        runStatus = finalRunStatus,
                        notification = decision,
                    )
                }
            }
        }

    fun evaluatePendingNotifications(
        systemNotificationsAllowed: Boolean,
        onNotify: (NotificationDecision.Deliver) -> Unit = {},
    ): List<NotificationDecision.Deliver> {
        val now = clock()
        val zone = zoneIdProvider()
        val state = store.snapshot()
        val delivered = ArrayList<NotificationDecision.Deliver>()
        for (task in state.tasks.values) {
            val pres = state.presentations[task.taskId]
            val decision =
                TaskDelivery.evaluateNotification(
                    task = task,
                    presentation = pres,
                    settings = state.settings,
                    systemNotificationsAllowed = systemNotificationsAllowed,
                    nowMs = now,
                    zoneId = zone,
                )
            if (decision is NotificationDecision.Deliver) {
                recordNotificationSent(decision.taskId, decision.resultRevision, now)
                onNotify(decision)
                delivered += decision
            }
        }
        return delivered
    }

    private suspend fun executeClaimedRun(
        initialTask: AssistantTask,
        claimed: TaskRun,
        agentBin: String,
        agentVersion: String?,
        profile: TaskExecutionProfile,
    ): TaskRunExecutionOutcome {
        tracing?.mark(TraceKind.Preparing, claimed.ref())
        markRunRunning(claimed.runId)
        val snapshotText = buildPermittedContextSnapshot(initialTask)
        val sandboxDir = File(File(sandboxBaseDir, "sandbox"), "${initialTask.taskId}-${claimed.runId}").apply { mkdirs() }
        val request =
            TaskExecutionRequest(
                task = initialTask,
                run = claimed,
                origin = claimed.origin,
                agentBin = agentBin,
                agentVersion = agentVersion,
                profile = profile,
                contextSnapshot = snapshotText,
                sandboxDir = sandboxDir.canonicalPath,
            )
        val outcome =
            try {
                runner.run(
                    request = request,
                    isStillValid = {
                        val s = store.snapshot()
                        val cur = s.tasks[initialTask.taskId]
                        cur != null && AssistantTaskLifecycle.isRunStillValid(cur, claimed, s.ownerGeneration)
                    },
                    cancelSignal = { cancelledRuns[claimed.runId] },
                )
            } catch (e: CancellationException) {
                commitRunOutcome(claimed, TaskRunExecutionOutcome.Cancelled("worker_stopped", RunAccounting()))
                throw e
            } finally {
                sandboxDir.deleteRecursively()
                cancelledRuns.remove(claimed.runId)
            }
        commitRunOutcome(claimed, outcome)
        return outcome
    }

    private fun markRunRunning(runId: String) {
        val res =
            store.updateState { state ->
                state.copy(
                    runs =
                        state.runs.map { r ->
                            if (r.runId == runId && r.status == TaskRunStatus.CLAIMED) r.copy(status = TaskRunStatus.RUNNING) else r
                        },
                )
            }
        syncUiState(res)
    }

    private fun commitRunOutcome(
        claimed: TaskRun,
        outcome: TaskRunExecutionOutcome,
    ) {
        val now = clock()
        val res =
            store.updateState { state ->
                val task = state.tasks[claimed.taskId] ?: return@updateState state
                if (state.runs.none { it.runId == claimed.runId && it.isActive }) return@updateState state
                val nextAccounting =
                    if (claimed.origin == RunOrigin.BACKGROUND_FOLLOW_THROUGH) {
                        state.totalBackgroundAccounting + outcomeAccounting(outcome)
                    } else {
                        state.totalBackgroundAccounting
                    }
                when (outcome) {
                    is TaskRunExecutionOutcome.Cancelled -> {
                        val nextRuns =
                            state.runs.map { r ->
                                if (r.runId == claimed.runId) {
                                    r.copy(
                                        status = TaskRunStatus.CANCELLED,
                                        accounting = outcome.accounting,
                                        verificationDetail = outcome.reason,
                                        finishedAtMs = now,
                                    )
                                } else {
                                    r
                                }
                            }
                        state.copy(runs = nextRuns, totalBackgroundAccounting = nextAccounting)
                    }

                    is TaskRunExecutionOutcome.Blocked -> {
                        val blockedTask =
                            if (AssistantTaskLifecycle.isRunStillValid(task, claimed, state.ownerGeneration)) {
                                AssistantTaskLifecycle.block(task, outcome.blockReason, outcome.detail, now)
                            } else {
                                task
                            }
                        val nextRuns =
                            state.runs.map { r ->
                                if (r.runId == claimed.runId) {
                                    r.copy(
                                        status = TaskRunStatus.FAILED,
                                        accounting = outcome.accounting,
                                        verificationDetail = outcome.detail,
                                        finishedAtMs = now,
                                    )
                                } else {
                                    r
                                }
                            }
                        state.copy(
                            tasks = state.tasks + (blockedTask.taskId to blockedTask),
                            runs = nextRuns,
                            totalBackgroundAccounting = nextAccounting,
                        )
                    }

                    is TaskRunExecutionOutcome.Finished -> {
                        if (!AssistantTaskLifecycle.isRunStillValid(task, claimed, state.ownerGeneration)) {
                            val nextRuns =
                                state.runs.map { r ->
                                    if (r.runId == claimed.runId) {
                                        r.copy(
                                            status = TaskRunStatus.CANCELLED,
                                            accounting = outcome.accounting,
                                            verificationDetail = "stale_at_commit",
                                            finishedAtMs = now,
                                        )
                                    } else {
                                        r
                                    }
                                }
                            return@updateState state.copy(runs = nextRuns, totalBackgroundAccounting = nextAccounting)
                        }
                        if (outcome.runStatus == TaskRunStatus.FAILED) {
                            val nextErrors = task.transientErrorCount + 1
                            val interrupted = outcome.transportInterrupted && claimed.origin == RunOrigin.BACKGROUND_FOLLOW_THROUGH &&
                                task.scope.allowBackground && !task.isScheduledDispatch
                            val nextCheck = TaskSchedulePolicy.nextCheckAfterTransientError(nextErrors, now, interrupted)
                            val updatedTask =
                                task.copy(
                                    status = TaskStatus.Waiting,
                                    transientErrorCount = nextErrors,
                                    blockReason = if (interrupted) TaskBlockReason.NETWORK_UNAVAILABLE else TaskBlockReason.NONE,
                                    nextCheckAtMs = nextCheck,
                                    blockDetail = outcome.candidate.missingDetails.firstOrNull(),
                                    revision = task.revision + 1L,
                                    updatedAtMs = now,
                                )
                            val nextRuns =
                                state.runs.map { r ->
                                    if (r.runId == claimed.runId) {
                                        r.copy(
                                            status = TaskRunStatus.FAILED,
                                            accounting = outcome.accounting,
                                            verificationDetail = outcome.candidate.missingDetails.joinToString(","),
                                            finishedAtMs = now,
                                        )
                                    } else {
                                        r
                                    }
                                }
                            return@updateState state.copy(
                                tasks = state.tasks + (updatedTask.taskId to updatedTask),
                                runs = nextRuns,
                                totalBackgroundAccounting = nextAccounting,
                            )
                        }

                        val adjustedCandidate =
                            if (outcome.candidate.noProgress) {
                                val nextCount = task.noProgressCount + 1
                                outcome.candidate.copy(
                                    nextCheckAtMs = TaskSchedulePolicy.nextCheckAfterNoProgress(nextCount, now),
                                )
                            } else {
                                outcome.candidate
                            }
                        val applied =
                            AssistantTaskLifecycle.applyRunOutcome(
                                task = task,
                                run = claimed,
                                currentOwnerGeneration = state.ownerGeneration,
                                candidate = adjustedCandidate,
                                nowMs = now,
                                readArtifactText = artifactStore::readArtifactText,
                            )
                        if (applied == null) {
                            return@updateState state
                        }
                        var (updatedTask, check) = applied
                        if (outcome.limitReason != null) {
                            updatedTask =
                                updatedTask.copy(
                                    status = TaskStatus.Blocked,
                                    blockReason = TaskBlockReason.LIMIT_EXCEEDED,
                                    blockDetail = outcome.limitReason,
                                    nextCheckAtMs = null,
                                )
                        } else if (!check.verified && updatedTask.noProgressCount >= TaskSchedulePolicy.MAX_NO_PROGRESS_BEFORE_PAUSE) {
                            updatedTask =
                                updatedTask.copy(
                                    status = TaskStatus.Waiting,
                                    blockReason = TaskBlockReason.NO_PROGRESS_LIMIT,
                                    blockDetail = "no_progress_after_${updatedTask.noProgressCount}_runs",
                                    nextCheckAtMs = null,
                                )
                        }
                        val nextRuns =
                            state.runs.map { r ->
                                if (r.runId == claimed.runId) {
                                    r.copy(
                                        status = if (check.verified) TaskRunStatus.SUCCEEDED else outcome.runStatus,
                                        accounting = outcome.accounting,
                                        verificationPassed = check.verified,
                                        verificationDetail = if (check.verified) check.evidence?.summary else check.missingCriteria.joinToString(","),
                                        artifactIds = outcome.candidate.artifacts.map { it.artifactId },
                                        finishedAtMs = now,
                                    )
                                } else {
                                    r
                                }
                            }
                        val nextPresentations = updatePresentationForTask(state.presentations, updatedTask, now)
                        state.copy(
                            tasks = state.tasks + (updatedTask.taskId to updatedTask),
                            runs = nextRuns,
                            presentations = nextPresentations,
                            totalBackgroundAccounting = nextAccounting,
                        )
                    }
                }
            }
        syncUiState(res)
        if (res is StoreUpdateResult.Applied && res.state.settings.backgroundEnabled &&
            claimed.origin == RunOrigin.BACKGROUND_FOLLOW_THROUGH &&
            outcome is TaskRunExecutionOutcome.Finished && outcome.transportInterrupted
        ) {
            res.state.tasks[claimed.taskId]?.let { wakeScheduler?.scheduleRetry(it) }
        }
    }

    private fun buildPermittedContextSnapshot(task: AssistantTask): String {
        val state = store.snapshot()
        return buildString {
            for (ref in task.sourceRefs) {
                val src = state.sources[ref.sourceId]
                if (src != null && src.enabled && src.availability == TaskSourceAvailability.AVAILABLE) {
                    appendLine("[${src.label} / ${ref.entryId}]")
                    appendLine(ref.quote)
                }
            }
        }.trim()
    }

    private fun markExpiredDeadlines(nowMs: Long) {
        val res =
            store.updateState { state ->
                var changed = false
                val nextTasks =
                    state.tasks.mapValues { (_, task) ->
                        if (!task.isTerminal &&
                            task.status != TaskStatus.Paused &&
                            task.status != TaskStatus.NeedsInput &&
                            task.deadlineAtMs != null &&
                            nowMs > task.deadlineAtMs
                        ) {
                            changed = true
                            task.copy(
                                status = TaskStatus.NeedsInput,
                                questionForUser = task.questionForUser ?: "Deadline passed; keep working or close this task?",
                                nextCheckAtMs = null,
                                revision = task.revision + 1L,
                                updatedAtMs = nowMs,
                            )
                        } else {
                            task
                        }
                    }
                if (changed) state.copy(tasks = nextTasks) else state
            }
        syncUiState(res)
    }

    private fun recordEnvironmentBlockForDueTasks(
        reason: TaskBlockReason,
        detail: String,
        nowMs: Long,
    ) {
        val res =
            store.updateState { state ->
                var changed = false
                val nextTasks =
                    state.tasks.mapValues { (_, task) ->
                        val due = task.nextCheckAtMs == null || nowMs >= task.nextCheckAtMs
                        if (task.isAccepted && task.scope.allowBackground && task.status != TaskStatus.Paused &&
                            due && TaskSchedulePolicy.pendingRetry(task) == null
                        ) {
                            changed = true
                            task.copy(
                                status = TaskStatus.Blocked,
                                blockReason = reason,
                                blockDetail = detail,
                                updatedAtMs = nowMs,
                            )
                        } else {
                            task
                        }
                    }
                if (changed) state.copy(tasks = nextTasks) else state
            }
        syncUiState(res)
    }

    private fun recordNotificationSent(
        taskId: String,
        resultRevision: Long,
        nowMs: Long,
    ) {
        val res =
            store.updateState { state ->
                val cur = state.presentations[taskId] ?: TaskPresentation(taskId = taskId)
                state.copy(
                    presentations =
                        state.presentations + (
                            taskId to
                                cur.copy(
                                    notifiedResultRevision = resultRevision,
                                    notifiedAtMs = nowMs,
                                )
                        ),
                )
            }
        syncUiState(res)
    }

    private fun updatePresentationForTask(
        presentations: Map<String, TaskPresentation>,
        task: AssistantTask,
        nowMs: Long,
    ): Map<String, TaskPresentation> {
        val cur = presentations[task.taskId] ?: TaskPresentation(taskId = task.taskId)
        val newResultRev = task.result?.resultRevision ?: 0L
        val newStepFp = AssistantHashing.stepFingerprint(task.nextStep, task.questionForUser, task.status)
        val hasNewMaterial = newResultRev > cur.resultRevision || newStepFp != cur.nextStepFingerprint
        val next =
            cur.copy(
                resultRevision = newResultRev,
                nextStepFingerprint = newStepFp,
                seen = if (newResultRev > cur.resultRevision) false else cur.seen,
                hidden = if (hasNewMaterial) false else cur.hidden,
                savedAtMs = nowMs,
            )
        return presentations + (task.taskId to next)
    }

    private fun outcomeAccounting(outcome: TaskRunExecutionOutcome): RunAccounting =
        when (outcome) {
            is TaskRunExecutionOutcome.Finished -> outcome.accounting
            is TaskRunExecutionOutcome.Cancelled -> outcome.accounting
            is TaskRunExecutionOutcome.Blocked -> outcome.accounting
        }

    private fun TaskRun.ref() = TraceRef(task = taskId, run = runId, version = taskRevision, owner = ownerGeneration)

    private fun syncUiState(result: StoreUpdateResult<*>) {
        val trace = tracing
        if (trace != null && result is StoreUpdateResult.Applied) {
            val next = result.state
            if (next.runs !== uiState.runs) {
                val prior = uiState.runs.associateBy { it.runId }
                for (run in next.runs) {
                    val previous = prior[run.runId]
                    if (previous == run) continue
                    val task = next.tasks[run.taskId]
                    val ref = run.ref().copy(result = task?.result?.resultRevision ?: 0L)
                    if (previous == null) trace.mark(TraceKind.Registered, ref)
                    if (run.isActive) {
                        if (task?.status == TaskStatus.NeedsInput) trace.mark(TraceKind.WaitingOwner, ref)
                        if (previous != null && previous.taskRevision != run.taskRevision) trace.mark(TraceKind.Correction, ref)
                        continue
                    }
                    val kind = when (run.status) {
                        TaskRunStatus.CANCELLED -> TraceKind.Cancelled
                        TaskRunStatus.PARTIAL -> TraceKind.Partial
                        TaskRunStatus.INTERRUPTED -> TraceKind.Unconfirmed
                        TaskRunStatus.FAILED -> TraceKind.Failed
                        else -> when {
                            run.verificationPassed -> TraceKind.Verified
                            task?.result == null -> TraceKind.Empty
                            else -> TraceKind.Unconfirmed
                        }
                    }
                    trace.mark(kind, ref)
                    if (task?.result != null && task.result != uiState.tasks[run.taskId]?.result) trace.mark(TraceKind.Saved, ref)
                }
                trace.maintain(next.runs.filter { it.isActive }.mapTo(mutableSetOf()) { it.taskId })
            }
            if (next.tasks !== uiState.tasks) for ((id, task) in next.tasks) {
                val old = uiState.tasks[id]
                if (old == task) continue
                val ref = TraceRef(task = id, version = task.revision)
                if (old == null) trace.mark(TraceKind.Accepted, ref.copy(attempt = id))
                if (task.nextCheckAtMs != old?.nextCheckAtMs) {
                    if (task.nextCheckAtMs != null) trace.mark(TraceKind.Retry, ref, task.nextCheckAtMs - clock())
                    else trace.mark(TraceKind.NoDeadline, ref)
                }
                if (task.blockReason != old?.blockReason) when (task.blockReason) {
                    TaskBlockReason.NETWORK_UNAVAILABLE -> trace.mark(TraceKind.NoNetwork, ref)
                    TaskBlockReason.LINUX_UNAVAILABLE -> trace.mark(TraceKind.NoLinux, ref)
                    TaskBlockReason.LIMIT_EXCEEDED -> trace.mark(TraceKind.Limited, ref)
                    else -> Unit
                }
            }
        }
        when (result) {
            is StoreUpdateResult.Applied, is StoreUpdateResult.ReadOnlyFutureVersion -> uiState = store.snapshot()
        }
    }
}
