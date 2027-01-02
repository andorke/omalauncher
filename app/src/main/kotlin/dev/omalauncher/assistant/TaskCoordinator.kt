package dev.omalauncher.assistant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.min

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
    internal val sourceReader: TaskSourceReader,
    private val discovery: TaskDiscovery,
    internal val runner: TaskRunner,
    private val wakeScheduler: TaskWakeScheduler? = null,
    internal val sandboxBaseDir: File,
    internal val clock: () -> Long = { System.currentTimeMillis() },
    internal val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val canInspectSources: () -> Boolean = { true },
    private val ownsConversation: (String) -> Boolean = { false },
    private val onCallStopped: (String) -> Unit = {},
    private val onScheduledStopped: (String) -> Unit = {},
    contextChats: (AssistantState) -> List<Pair<String, ChatConversationSnapshot>> = { emptyList() },
    private val voiceReservationTtlMs: Long = VOICE_RESERVATION_TTL_MS,
) {
    internal var tracing: TaskTrace? = null
    private val runMutex = Mutex()
    private val scanMutex = Mutex()
    private val suggestions = ConcurrentHashMap<String, Pair<FollowContext, FollowUp>>()
    private val cancelledRuns = ConcurrentHashMap<String, String>()
    private val executing = ConcurrentHashMap<String, Job>()

    var uiState by mutableStateOf(store.load())
        private set

    var busyOperation by mutableStateOf(false)
        private set

    val tasksBridge: AssistantTasksBridge =
        AssistantTasksBridge(
            stateProvider = { store.snapshot() },
            contextChats = contextChats,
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
            preferences = { key, args -> preferences(args, key, allowDecide = false) { ownsConversation(key) } },
        )

    internal fun suggestion(context: FollowContext, allowed: () -> Boolean): FollowUp? {
        if (!allowed()) return null
        val now = clock()
        val zone = zoneIdProvider()
        val maxRounds = (store.snapshot().sources.size + 2).coerceAtMost(32)
        repeat(maxRounds) {
            if (!allowed()) return null
            val snap = store.snapshot().pruneExpiredReservation(now)
            val candidate = snap.nextFollowUp(context, now, zone) ?: return null
            val invalidReason = revalidateFollowUpSources(snap, candidate, now)
            if (invalidReason != null) {
                tracing?.mark(
                    TraceKind.Stale,
                    TraceRef(task = candidate.task, attempt = candidate.key, stream = candidate.sourceId, source = TraceSource.Deck),
                    reason = invalidReason,
                )
                return@repeat
            }
            var staleCandidate = false
            val result = store.update { current ->
                val cleaned = current.pruneExpiredReservation(now)
                if (!allowed()) return@update cleaned to null
                val currentCandidate = cleaned.nextFollowUp(context, now, zone)
                if (currentCandidate != candidate) {
                    staleCandidate = currentCandidate != null
                    return@update cleaned to null
                }
                cleaned.offer(context, now, zone)
            }
            syncUiState(result)
            val item = (result as? StoreUpdateResult.Applied)?.value
            if (item != null) {
                if (suggestions.size >= 24) suggestions.keys.firstOrNull()?.let { suggestions.remove(it) }
                suggestions[context.chat] = context to item
                tracing?.mark(TraceKind.Offered, TraceRef(task = item.task, attempt = item.key, stream = item.sourceId, source = TraceSource.Deck))
                return item
            }
            if (!staleCandidate) return null
        }
        return null
    }

    internal fun reserveVoice(context: FollowContext, allowed: () -> Boolean): FollowUp? {
        if (!allowed()) return null
        val now = clock()
        val zone = zoneIdProvider()
        val maxRounds = (store.snapshot().sources.size + 2).coerceAtMost(32)
        repeat(maxRounds) {
            if (!allowed()) return null
            val snap = store.snapshot().pruneExpiredReservation(now)
            val peekCandidate = snap.nextFollowUp(context, now, zone, voice = true)
            if (peekCandidate != null) {
                val invalidReason = revalidateFollowUpSources(snap, peekCandidate, now)
                if (invalidReason != null) {
                    tracing?.mark(
                        TraceKind.Stale,
                        TraceRef(task = peekCandidate.task, attempt = peekCandidate.key, stream = peekCandidate.sourceId, source = TraceSource.Voice),
                        reason = invalidReason,
                    )
                    return@repeat
                }
            }
            var failReason: TraceReason? = null
            var staleCandidate = false
            val result = store.update { current ->
                val cleaned = current.pruneExpiredReservation(now)
                if (!allowed()) return@update cleaned to null
                if (cleaned.followThrough.voiceReservation != null) {
                    failReason = TraceReason.ActiveReservation
                    return@update cleaned to null
                }
                if (TaskDelivery.isQuietHours(now, zone, cleaned.settings)) {
                    failReason = TraceReason.QuietHours
                    return@update cleaned to null
                }
                if (!cleaned.followThrough.allows(context.chat, "", now, zone)) {
                    failReason = TraceReason.RulePaused
                    return@update cleaned to null
                }
                if (!cleaned.followThrough.allowsVoice(context.chat, "", now, zone)) {
                    failReason = TraceReason.VoiceDisabled
                    return@update cleaned to null
                }
                val item = cleaned.nextFollowUp(context, now, zone, voice = true)
                if (item == null) {
                    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                    val since = today.atStartOfDay(zone).toInstant().toEpochMilli()
                    if (cleaned.followThrough.shown.values.count { it >= since } >= 2) {
                        failReason = TraceReason.DailyLimit
                    }
                    return@update cleaned to null
                }
                if (item != peekCandidate) {
                    staleCandidate = true
                    return@update cleaned to null
                }
                val reservation = VoiceReservation(
                    key = item.key,
                    chat = context.chat,
                    bin = context.bin,
                    version = item.version,
                    taskId = item.task,
                    reservedAtMs = now,
                    expiresAtMs = now + voiceReservationTtlMs.coerceAtLeast(1_000L),
                    ownerGeneration = cleaned.ownerGeneration,
                    sourceId = item.sourceId,
                )
                cleaned.copy(followThrough = cleaned.followThrough.copy(voiceReservation = reservation)) to item
            }
            syncUiState(result)
            val item = (result as? StoreUpdateResult.Applied)?.value
            if (item != null) {
                tracing?.mark(TraceKind.Reserved, TraceRef(task = item.task, attempt = item.key, stream = item.sourceId, source = TraceSource.Voice))
                return item
            }
            if (staleCandidate) return@repeat
            if (failReason != null) {
                tracing?.mark(TraceKind.Deferred, TraceRef(source = TraceSource.Voice), reason = failReason)
            }
            return null
        }
        return null
    }

    internal fun confirmVoice(context: FollowContext, item: FollowUp, allowed: () -> Boolean): Boolean {
        val now = clock()
        val zone = zoneIdProvider()
        val snap = store.snapshot()
        val preRes = snap.followThrough.voiceReservation
        val preMatches =
            preRes != null &&
                preRes.key == item.key &&
                preRes.chat == context.chat &&
                preRes.bin == context.bin &&
                preRes.version == item.version &&
                preRes.expiresAtMs > now &&
                preRes.ownerGeneration == snap.ownerGeneration
        if (preMatches && allowed()) {
            val invalidReason = revalidateFollowUpSources(snap, item, now)
            if (invalidReason != null) {
                val cleared = store.updateState { current ->
                    val r = current.followThrough.voiceReservation
                    if (r != null && r.key == item.key && r.chat == context.chat && r.bin == context.bin) {
                        current.copy(followThrough = current.followThrough.copy(voiceReservation = null))
                    } else {
                        current
                    }
                }
                syncUiState(cleared)
                tracing?.mark(
                    TraceKind.Stale,
                    TraceRef(task = item.task, attempt = item.key, stream = item.sourceId, source = TraceSource.Voice),
                    reason = invalidReason,
                )
                return false
            }
        }
        var failReason: TraceReason? = null
        val result = store.update { current ->
            val res = current.followThrough.voiceReservation
            val expired = res != null && (res.expiresAtMs <= now || res.ownerGeneration != current.ownerGeneration)
            val matches = res != null && res.key == item.key && res.chat == context.chat &&
                res.bin == context.bin && res.version == item.version
            if (res == null || !matches) {
                failReason = if (expired) TraceReason.ReservationExpired else TraceReason.StaleVersion
                val cleaned = if (expired) current.copy(followThrough = current.followThrough.copy(voiceReservation = null)) else current
                return@update cleaned to false
            }
            if (expired) {
                failReason = TraceReason.ReservationExpired
                return@update current.copy(followThrough = current.followThrough.copy(voiceReservation = null)) to false
            }
            if (!allowed()) {
                failReason = TraceReason.StaleVersion
                return@update current.copy(followThrough = current.followThrough.copy(voiceReservation = null)) to false
            }
            val fresh = current.nextFollowUp(context, now, zone, voice = true, reservedKey = item.key)
            if (fresh != item) {
                failReason = when {
                    TaskDelivery.isQuietHours(now, zone, current.settings) -> TraceReason.QuietHours
                    !current.followThrough.allowsVoice(context.chat, "", now, zone) -> TraceReason.VoiceDisabled
                    else -> TraceReason.StaleVersion
                }
                return@update current.copy(followThrough = current.followThrough.copy(voiceReservation = null)) to false
            }
            val updatedShown = ((current.followThrough.shown - item.key) + (item.key to now))
                .entries.toList().takeLast(512).associate { it.key to it.value }
            val nextPolicy = current.followThrough.copy(
                shown = updatedShown,
                deferred = current.followThrough.deferred - item.key,
                deferredLocal = current.followThrough.deferredLocal - item.key,
                voiceReservation = null,
            )
            current.copy(followThrough = nextPolicy) to true
        }
        syncUiState(result)
        val confirmed = result is StoreUpdateResult.Applied && result.value
        if (confirmed) {
            if (suggestions.size >= 24) suggestions.keys.firstOrNull()?.let { suggestions.remove(it) }
            suggestions[context.chat] = context to item
            tracing?.mark(TraceKind.Offered, TraceRef(task = item.task, attempt = item.key, stream = item.sourceId, source = TraceSource.Voice))
        } else {
            tracing?.mark(TraceKind.Stale, TraceRef(task = item.task, attempt = item.key, stream = item.sourceId, source = TraceSource.Voice), reason = failReason)
        }
        return confirmed
    }

    internal fun releaseVoice(context: FollowContext, item: FollowUp) {
        val now = clock()
        val result = store.update { current ->
            val res = current.followThrough.voiceReservation ?: return@update current to false
            val matches = res.key == item.key && res.chat == context.chat && res.bin == context.bin
            val expired = res.expiresAtMs <= now || res.ownerGeneration != current.ownerGeneration
            if (!matches && !expired) return@update current to false
            current.copy(followThrough = current.followThrough.copy(voiceReservation = null)) to matches
        }
        syncUiState(result)
        if (result is StoreUpdateResult.Applied && result.value) {
            tracing?.mark(TraceKind.Released, TraceRef(task = item.task, attempt = item.key, stream = item.sourceId, source = TraceSource.Voice))
        }
    }

    internal fun choose(context: FollowContext, item: FollowUp, choice: FollowChoice, allowed: () -> Boolean): Boolean {
        if (!allowed() || suggestions[context.chat]?.second != item) return false
        val now = clock()
        val invalidReason = revalidateFollowUpSources(store.snapshot(), item, now)
        if (invalidReason != null) {
            suggestions[context.chat]?.takeIf { it.second == item }?.let { suggestions.remove(context.chat, it) }
            tracing?.mark(
                TraceKind.Stale,
                TraceRef(task = item.task, attempt = item.key, stream = item.sourceId, source = TraceSource.Deck),
                reason = invalidReason,
            )
            return false
        }
        val result = store.update { current ->
            if (!allowed() || suggestions[context.chat]?.second != item || item.key in current.followThrough.attempts) current to false
            else current.resolve(context, item, choice, now, zoneIdProvider())
        }
        syncUiState(result)
        if (result !is StoreUpdateResult.Applied || !result.value) return false
        suggestions[context.chat]?.takeIf { it.second == item }?.let { suggestions.remove(context.chat, it) }
        tracing?.mark(TraceKind.Resolved, TraceRef(task = item.task, attempt = item.key, stream = item.sourceId, source = TraceSource.Deck))
        return true
    }

    internal suspend fun actOnSuggestion(
        context: FollowContext,
        item: FollowUp,
        choice: FollowChoice,
        allowed: () -> Boolean,
        launch: suspend (String, String) -> Boolean,
    ): Boolean {
        if (choice != FollowChoice.Open || item.kind == FollowKind.Result) {
            return choose(context, item, choice, allowed)
        }
        val prompt = item.prompt().trim()
        if (prompt.isEmpty()) return false
        val promptId = "follow-${item.key}"
        val now = clock()
        val zone = zoneIdProvider()
        val sourceCheckReason = revalidateFollowUpSources(store.snapshot(), item, now)
        if (sourceCheckReason != null) {
            suggestions[context.chat]?.takeIf { it.second == item }?.let { suggestions.remove(context.chat, it) }
            tracing?.mark(TraceKind.Stale, TraceRef(task = item.task, attempt = item.key, command = promptId, stream = item.sourceId, source = TraceSource.Deck), reason = sourceCheckReason)
            return false
        }
        var rejectReason: TraceReason? = null
        val claimed = store.update { current ->
            val existingAttempt = current.followThrough.attempts[item.key]
            if (existingAttempt != null) {
                rejectReason = when (existingAttempt.stage) {
                    FollowAttemptStage.InFlight -> TraceReason.InFlight
                    FollowAttemptStage.Unconfirmed -> TraceReason.UnconfirmedOutcome
                    FollowAttemptStage.Dispatched, FollowAttemptStage.Confirmed -> TraceReason.AlreadyDispatched
                }
                return@update current to null
            }
            if (!allowed() || suggestions[context.chat]?.second != item) {
                rejectReason = TraceReason.StaleVersion
                return@update current to null
            }
            if (item != current.nextFollowUp(context, now, zone, item.key)) {
                rejectReason = TraceReason.StaleVersion
                return@update current to null
            }
            val safeTopic = if (item.task == null) {
                dev.omalauncher.voice.live.safeData(item.subject, 140).trim().takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val attempt = FollowAttempt(
                key = item.key,
                promptId = promptId,
                chat = context.chat,
                bin = context.bin,
                kind = item.kind.name,
                taskId = item.task,
                sourceId = item.sourceId,
                stage = FollowAttemptStage.InFlight,
                ownerGeneration = current.ownerGeneration,
                startedAtMs = now,
                updatedAtMs = now,
                isVerification = item.operationId != null,
                topic = safeTopic,
                expectedBinding = item.evidenceBinding,
                expectedObjectId = item.evidenceObjectId,
                expectedRevision = item.evidenceRevision,
                expectedDomain = item.evidenceDomain,
            )
            val nextDeferred = ((current.followThrough.deferred - item.key) + (item.key to Long.MAX_VALUE))
                .entries.toList().takeLast(512).associate { it.key to it.value }
            val nextAttempts = (current.followThrough.attempts + (item.key to attempt))
                .entries.sortedBy { it.value.updatedAtMs }.takeLast(256).associate { it.key to it.value }
            current.copy(
                followThrough = current.followThrough.copy(
                    deferred = nextDeferred,
                    deferredLocal = current.followThrough.deferredLocal - item.key,
                    attempts = nextAttempts,
                ),
            ) to attempt
        }
        syncUiState(claimed)
        val inFlight = (claimed as? StoreUpdateResult.Applied)?.value
        if (inFlight == null) {
            val kind = if (rejectReason in setOf(TraceReason.InFlight, TraceReason.AlreadyDispatched, TraceReason.UnconfirmedOutcome)) {
                TraceKind.Duplicate
            } else {
                TraceKind.Stale
            }
            tracing?.mark(kind, TraceRef(task = item.task, attempt = item.key, command = promptId, source = TraceSource.Deck), reason = rejectReason)
            return false
        }
        suggestions[context.chat]?.takeIf { it.second == item }?.let { suggestions.remove(context.chat, it) }
        if (!allowed()) {
            rollbackPreSendAttempt(context, item, promptId)
            return false
        }
        val beforeSnapshot = store.snapshot()
        val priorTask = item.task?.let { beforeSnapshot.tasks[it] }
        val priorResultRevision = priorTask?.result?.resultRevision ?: 0L
        val priorStatus = priorTask?.status
        fun hasSettledOutcome(state: AssistantState): Boolean {
            val stage = state.followThrough.attempts[item.key]?.stage
            if (stage == FollowAttemptStage.Dispatched || stage == FollowAttemptStage.Confirmed) return true
            val t = item.task?.let { state.tasks[it] } ?: return false
            val newResult = (t.result?.resultRevision ?: 0L) > priorResultRevision
            val newlyCompleted = priorStatus != TaskStatus.Completed && t.status == TaskStatus.Completed
            return newResult || newlyCompleted
        }
        fun commitDispatched() {
            val finishedAt = clock()
            val committed = store.updateState { state ->
                val current = state.followThrough.attempts[item.key] ?: return@updateState state
                if (current.stage == FollowAttemptStage.Dispatched || current.stage == FollowAttemptStage.Confirmed) return@updateState state
                val history = (state.followThrough.history + FollowDecision(finishedAt, item.kind.name, FollowChoice.Open.name)).takeLast(20)
                state.copy(
                    followThrough = state.followThrough.copy(
                        attempts = state.followThrough.attempts + (item.key to current.copy(stage = FollowAttemptStage.Dispatched, updatedAtMs = finishedAt)),
                        history = history,
                    ),
                )
            }
            syncUiState(committed)
            tracing?.mark(TraceKind.Resolved, TraceRef(task = item.task, attempt = item.key, command = promptId, source = TraceSource.Deck))
        }
        val sent = try {
            launch(prompt, promptId)
        } catch (t: Throwable) {
            if (hasSettledOutcome(store.snapshot())) {
                commitDispatched()
                if (t is CancellationException) throw t
                return true
            }
            markUnconfirmedAttempt(item, promptId)
            if (t is CancellationException) throw t
            return false
        }
        if (sent || hasSettledOutcome(store.snapshot())) {
            commitDispatched()
            return true
        }
        rollbackPreSendAttempt(context, item, promptId)
        return false
    }

    internal fun reconcileUnconfirmedAttempt(
        promptId: String,
        confirmed: Boolean,
        evidence: String? = null,
        sourceId: String? = null,
    ): FollowAttempt? {
        val now = clock()
        val result = store.update { state ->
            val entry = state.followThrough.attempts.entries.firstOrNull { (_, a) ->
                a.promptId == promptId && a.stage == FollowAttemptStage.Unconfirmed
            } ?: return@update state to null
            val (key, attempt) = entry
            if (sourceId != null) {
                val src = state.sources[sourceId]
                if (src == null || !src.enabled || src.availability != TaskSourceAvailability.AVAILABLE) {
                    return@update state to null
                }
                if (attempt.expectedBinding != null && src.events != null && src.events.binding != attempt.expectedBinding) {
                    return@update state to null
                }
            }
            if (!confirmed) return@update state to attempt
            val cleanEvidence = evidence?.let { dev.omalauncher.voice.live.safeData(it, 240).trim().takeIf(String::isNotEmpty) }
            val updated = attempt.copy(
                stage = FollowAttemptStage.Confirmed,
                updatedAtMs = now,
                evidence = cleanEvidence ?: attempt.evidence,
            )
            val history = (state.followThrough.history + FollowDecision(now, attempt.kind, "Confirmed")).takeLast(20)
            state.copy(
                followThrough = state.followThrough.copy(
                    attempts = state.followThrough.attempts + (key to updated),
                    history = history,
                ),
            ) to updated
        }
        syncUiState(result)
        val settled = (result as? StoreUpdateResult.Applied)?.value
        if (settled != null && settled.stage == FollowAttemptStage.Confirmed) {
            tracing?.mark(TraceKind.Reconciled, TraceRef(task = settled.taskId, attempt = settled.key, command = settled.promptId, stream = sourceId))
        }
        return settled
    }

    internal fun verifyOperationFromSources(
        promptId: String,
        sourceId: String,
        expectedBinding: String? = null,
        expectedObjectId: String? = null,
        expectedRevision: Long? = null,
        expectedDomain: String? = null,
    ): OperationVerificationOutcome {
        val now = clock()
        val state = store.snapshot()
        val source = state.sources[sourceId]
        if (source == null || !source.enabled || source.availability != TaskSourceAvailability.AVAILABLE) {
            tracing?.mark(TraceKind.Unconfirmed, TraceRef(command = promptId, stream = sourceId), reason = TraceReason.SourceUnavailable)
            return OperationVerificationOutcome.Unconfirmed("source_unavailable")
        }
        val freshPage =
            when (val read = sourceReader.read(source, now, commit = false, cursor = state.committedSources[sourceId])) {
                is SourceReadOutcome.Available -> read.source.events ?: source.events
                is SourceReadOutcome.Unavailable -> {
                    tracing?.mark(TraceKind.Unconfirmed, TraceRef(command = promptId, stream = sourceId), reason = TraceReason.SourceUnavailable)
                    return OperationVerificationOutcome.Unconfirmed("source_unavailable:${read.reason}")
                }
                is SourceReadOutcome.NotPermitted -> {
                    tracing?.mark(TraceKind.Unconfirmed, TraceRef(command = promptId, stream = sourceId), reason = TraceReason.SourceRevoked)
                    return OperationVerificationOutcome.Unconfirmed("source_not_permitted")
                }
            } ?: return OperationVerificationOutcome.Unconfirmed("no_evidence_page")
        val attempt = state.followThrough.attempts.values.firstOrNull { it.promptId == promptId }
        val effectiveBinding = (attempt?.expectedBinding ?: expectedBinding)?.trim()?.takeIf { it.isNotEmpty() }
            ?: return OperationVerificationOutcome.Unconfirmed("missing_operation_reference")
        val effectiveObject = (attempt?.expectedObjectId ?: expectedObjectId)?.trim()?.takeIf { it.isNotEmpty() }
            ?: return OperationVerificationOutcome.Unconfirmed("missing_operation_reference")
        val effectiveRevision = attempt?.expectedRevision ?: expectedRevision
            ?: return OperationVerificationOutcome.Unconfirmed("missing_operation_reference")
        val effectiveDomain = (attempt?.expectedDomain ?: expectedDomain)?.trim()?.takeIf { it.isNotEmpty() }
        if (effectiveDomain != null && freshPage.domain != effectiveDomain) {
            tracing?.mark(TraceKind.Unconfirmed, TraceRef(command = promptId, stream = sourceId), reason = TraceReason.UnconfirmedOutcome)
            return OperationVerificationOutcome.Mismatch("domain_mismatch")
        }
        val outcome = freshPage.verifyOperation(promptId, effectiveBinding, effectiveObject, effectiveRevision)
        when (outcome) {
            is OperationVerificationOutcome.Confirmed -> {
                reconcileUnconfirmedAttempt(promptId, confirmed = true, evidence = outcome.receipt.status, sourceId = sourceId)
            }
            is OperationVerificationOutcome.Mismatch,
            is OperationVerificationOutcome.Unconfirmed,
            -> {
                tracing?.mark(TraceKind.Unconfirmed, TraceRef(command = promptId, stream = sourceId), reason = TraceReason.UnconfirmedOutcome)
            }
        }
        return outcome
    }

    private fun revalidateFollowUpSources(
        state: AssistantState,
        item: FollowUp,
        nowMs: Long,
    ): TraceReason? {
        val task = item.task?.let { state.tasks[it] }
        val referencedIds = LinkedHashSet<String>()
        item.sourceId?.let { referencedIds += it }
        task?.sourceRefs?.forEach { referencedIds += it.sourceId }
        if (referencedIds.isEmpty()) return null
        val isSignalItem = item.task == null && item.operationId == null
        for (sourceId in referencedIds) {
            val source = state.sources[sourceId] ?: return TraceReason.SourceRevoked
            if (!source.enabled || source.availability == TaskSourceAvailability.REVOKED) {
                return TraceReason.SourceRevoked
            }
            if (source.type == TaskSourceType.CHAT_SESSION && source.isAmbiguousLegacyChat) {
                return TraceReason.SourceRevoked
            }
            val readCursor = if (source.type == TaskSourceType.CHAT_SESSION) null else state.committedSources[sourceId]
            when (val read = sourceReader.read(source, nowMs, commit = false, cursor = readCursor)) {
                is SourceReadOutcome.NotPermitted -> {
                    recordSourceAccessLoss(source, "not_permitted", revoked = true, nowMs = nowMs)
                    return TraceReason.SourceRevoked
                }
                is SourceReadOutcome.Unavailable -> {
                    val permissionLost =
                        read.reason.contains("permission", ignoreCase = true) ||
                            read.reason.contains("denied", ignoreCase = true) ||
                            read.reason.contains("revoked", ignoreCase = true)
                    recordSourceAccessLoss(source, read.reason, revoked = false, nowMs = nowMs)
                    return if (permissionLost) TraceReason.SourceRevoked else TraceReason.SourceUnavailable
                }
                is SourceReadOutcome.Available -> {
                    val freshPage = read.source.events
                    if (freshPage != null) {
                        if (freshPage.partial) {
                            persistRevalidatedPage(source, read.source, keepLastSuccess = true, nowMs = nowMs)
                            return TraceReason.SourcePartial
                        }
                        if (item.evidenceBinding != null && freshPage.binding != item.evidenceBinding) {
                            persistRevalidatedPage(source, read.source, keepLastSuccess = true, nowMs = nowMs)
                            return TraceReason.StaleVersion
                        }
                        if (item.evidenceDomain != null && freshPage.domain != item.evidenceDomain) {
                            persistRevalidatedPage(source, read.source, keepLastSuccess = true, nowMs = nowMs)
                            return TraceReason.StaleVersion
                        }
                        val isLiveProvider = freshPage.sourceMode == EvidencePage.MODE_LIVE_PROVIDER
                        if (item.evidenceSequence != null) {
                            if (isLiveProvider) {
                                if (freshPage.sequence < item.evidenceSequence) {
                                    persistRevalidatedPage(source, read.source, keepLastSuccess = true, nowMs = nowMs)
                                    return TraceReason.StaleVersion
                                }
                            } else if (freshPage.sequence != item.evidenceSequence) {
                                persistRevalidatedPage(source, read.source, keepLastSuccess = false, nowMs = nowMs)
                                return TraceReason.StaleVersion
                            }
                        }
                        if (isSignalItem && sourceId == item.sourceId) {
                            val matchingSignal =
                                freshPage.evidence.firstOrNull { signal ->
                                    AssistantHashing.sha256Hex("event:${signal.key}").take(32) == item.key
                                }
                            if (matchingSignal == null || matchingSignal.expiresAt <= nowMs) {
                                persistRevalidatedPage(source, read.source, keepLastSuccess = false, nowMs = nowMs)
                                return TraceReason.StaleVersion
                            }
                            if (item.evidenceObjectId != null) {
                                val tracked = freshPage.tracked[item.evidenceObjectId]
                                if (tracked == null) {
                                    persistRevalidatedPage(source, read.source, keepLastSuccess = false, nowMs = nowMs)
                                    return TraceReason.StaleVersion
                                }
                                if (!tracked.state.isActiveSignal) {
                                    persistRevalidatedPage(source, read.source, keepLastSuccess = false, nowMs = nowMs)
                                    return TraceReason.AlreadyResolved
                                }
                                if (item.evidenceRevision != null && tracked.revision != item.evidenceRevision) {
                                    persistRevalidatedPage(source, read.source, keepLastSuccess = false, nowMs = nowMs)
                                    return TraceReason.StaleVersion
                                }
                            }
                        } else if (task != null && item.kind != FollowKind.Result) {
                            val matchingRefs = task.sourceRefs.filter { it.sourceId == sourceId }
                            for (ref in matchingRefs) {
                                val tracked = freshPage.tracked[ref.entryId]
                                val fpMatches = read.contentFingerprint == ref.fingerprint || tracked?.fingerprint == ref.fingerprint
                                if (!fpMatches || (tracked != null && !tracked.state.isActiveSignal)) {
                                    persistRevalidatedPage(source, read.source, keepLastSuccess = false, nowMs = nowMs)
                                    return TraceReason.StaleVersion
                                }
                            }
                        }
                    } else if (source.events != null) {
                        recordSourceAccessLoss(source, "missing_evidence_page", revoked = false, nowMs = nowMs)
                        return TraceReason.SourceUnavailable
                    } else if (source.type == TaskSourceType.FILE) {
                        if (task != null && item.kind != FollowKind.Result) {
                            val matchingRefs = task.sourceRefs.filter { it.sourceId == sourceId }
                            if (matchingRefs.any { it.fingerprint.isNotBlank() && it.fingerprint != read.contentFingerprint }) {
                                persistRevalidatedPage(source, read.source, keepLastSuccess = false, nowMs = nowMs)
                                return TraceReason.StaleVersion
                            }
                        }
                    } else if (source.type == TaskSourceType.CHAT_SESSION) {
                        if (task != null && item.kind != FollowKind.Result && !read.incompleteCoverage) {
                            val matchingRefs = task.sourceRefs.filter { it.sourceId == sourceId }
                            if (matchingRefs.any { it.fingerprint.isNotBlank() && it.fingerprint !in read.cursor.seenFingerprints }) {
                                return TraceReason.StaleVersion
                            }
                        }
                    }
                }
            }
        }
        return null
    }

    private fun recordSourceAccessLoss(
        source: TaskSource,
        reason: String,
        revoked: Boolean,
        nowMs: Long,
    ) {
        val res =
            store.update { state ->
                val cur = state.sources[source.sourceId] ?: return@update state to false
                if (cur.revision != source.revision || !cur.enabled || cur.availability == TaskSourceAvailability.REVOKED) {
                    return@update state to false
                }
                val updatedSource =
                    cur.copy(
                        enabled = if (revoked) false else cur.enabled,
                        availability = if (revoked) TaskSourceAvailability.REVOKED else TaskSourceAvailability.UNAVAILABLE,
                        incompleteCoverage = true,
                        contentFingerprint = null,
                        events = null,
                        lastCheckedAtMs = nowMs,
                        lastSuccessAtMs = cur.lastSuccessAtMs,
                        unavailableReason = reason,
                    )
                val updatedCommitted =
                    state.committedSources[source.sourceId]?.let { existingCursor ->
                        state.committedSources + (source.sourceId to existingCursor.copy(incompleteCoverage = true))
                    } ?: state.committedSources
                val nextBatch =
                    state.pendingScanBatch?.let { batch ->
                        val kept = batch.pages.filterNot { it.source.sourceId == source.sourceId }
                        if (kept.isEmpty()) null else batch.copy(pages = kept)
                    }
                val nextReservation =
                    state.followThrough.voiceReservation?.takeUnless { r ->
                        r.sourceId == source.sourceId ||
                            (r.taskId != null && state.tasks[r.taskId]?.sourceRefs?.any { it.sourceId == source.sourceId } == true)
                    }
                state.copy(
                    sources = state.sources + (source.sourceId to updatedSource),
                    committedSources = updatedCommitted,
                    pendingScanBatch = nextBatch,
                    followThrough = state.followThrough.copy(voiceReservation = nextReservation),
                ) to true
            }
        syncUiState(res)
        val latest = (res as? StoreUpdateResult.Applied)?.state ?: store.snapshot()
        evictSuggestionsForSource(source.sourceId, latest)
        val permissionLost =
            revoked ||
                reason.contains("permission", ignoreCase = true) ||
                reason.contains("denied", ignoreCase = true) ||
                reason.contains("revoked", ignoreCase = true)
        tracing?.mark(
            if (permissionLost) TraceKind.SourceRevoked else TraceKind.SourcePartial,
            TraceRef(stream = source.sourceId, source = TraceSource.Background),
            reason = if (permissionLost) TraceReason.SourceRevoked else TraceReason.SourceUnavailable,
        )
    }

    private fun persistRevalidatedPage(
        source: TaskSource,
        freshSource: TaskSource,
        keepLastSuccess: Boolean,
        nowMs: Long,
    ) {
        val res =
            store.update { state ->
                val cur = state.sources[source.sourceId] ?: return@update state to false
                if (cur.revision != source.revision || !cur.enabled || cur.availability == TaskSourceAvailability.REVOKED) {
                    return@update state to false
                }
                val updated =
                    freshSource.copy(
                        revision = cur.revision,
                        targetChat = cur.targetChat,
                        targetAgentBin = cur.targetAgentBin,
                        lastCheckedAtMs = nowMs,
                        lastSuccessAtMs = if (keepLastSuccess) cur.lastSuccessAtMs else nowMs,
                    )
                state.copy(sources = state.sources + (source.sourceId to updated)) to true
            }
        syncUiState(res)
    }

    private fun evictSuggestionsForSource(
        sourceId: String,
        latest: AssistantState,
        extraTaskIds: Set<String> = emptySet(),
        extraChat: String? = null,
    ) {
        suggestions.entries.removeIf { (chatKey, pair) ->
            val item = pair.second
            item.sourceId == sourceId ||
                (extraChat != null && chatKey == extraChat) ||
                (item.task != null && (item.task in extraTaskIds || latest.tasks[item.task] == null ||
                    latest.tasks[item.task]?.blockReason == TaskBlockReason.SOURCE_REVOKED))
        }
    }

    private fun collectVerifiedOperations(
        state: AssistantState,
        updatedSources: Map<String, TaskSource>,
        nowMs: Long,
    ): Pair<Map<String, FollowAttempt>, List<FollowDecision>> {
        val unconfirmed = state.followThrough.attempts.filterValues { it.stage == FollowAttemptStage.Unconfirmed }
        if (unconfirmed.isEmpty()) return emptyMap<String, FollowAttempt>() to emptyList()
        val confirmed = LinkedHashMap<String, FollowAttempt>()
        val history = ArrayList<FollowDecision>()
        for ((key, attempt) in unconfirmed) {
            val srcId = attempt.sourceId ?: continue
            val src = updatedSources[srcId] ?: continue
            if (!src.enabled || src.availability != TaskSourceAvailability.AVAILABLE) continue
            val page = src.events ?: continue
            val expectedBinding = attempt.expectedBinding?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val expectedObjectId = attempt.expectedObjectId?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val expectedRevision = attempt.expectedRevision ?: continue
            if (page.binding != expectedBinding) continue
            if (attempt.expectedDomain != null && page.domain != attempt.expectedDomain) continue
            when (val res = page.verifyOperation(attempt.promptId, expectedBinding, expectedObjectId, expectedRevision)) {
                is OperationVerificationOutcome.Confirmed -> {
                    val settled = attempt.copy(
                        stage = FollowAttemptStage.Confirmed,
                        updatedAtMs = nowMs,
                        evidence = res.receipt.status,
                    )
                    confirmed[key] = settled
                    history += FollowDecision(nowMs, attempt.kind, "Confirmed")
                    tracing?.mark(TraceKind.Reconciled, TraceRef(task = attempt.taskId, attempt = attempt.key, command = attempt.promptId, stream = srcId))
                }
                is OperationVerificationOutcome.Mismatch -> {
                    tracing?.mark(TraceKind.Unconfirmed, TraceRef(task = attempt.taskId, attempt = attempt.key, command = attempt.promptId, stream = srcId), reason = TraceReason.UnconfirmedOutcome)
                }
                is OperationVerificationOutcome.Unconfirmed -> Unit
            }
        }
        return confirmed to history
    }

    internal fun pendingPublications(): List<PublicationIntent> =
        store.snapshot().publicationQueue.filter { it.status == PublicationStatus.PENDING }

    internal fun deliverPendingPublications(
        hasConversation: (chat: String?, bin: String?) -> Boolean,
        deliver: (PublicationIntent) -> String?,
    ): List<PublicationIntent> {
        val pending = pendingPublications()
        if (pending.isEmpty()) return emptyList()
        val settled = ArrayList<PublicationIntent>()
        for (intent in pending) {
            val now = clock()
            val snapshot = store.snapshot()
            val task = snapshot.tasks[intent.taskId]
            if (task == null || task.status == TaskStatus.Cancelled || task.blockReason == TaskBlockReason.SOURCE_REVOKED) {
                val updated = updatePublicationStatus(intent.publicationKey, PublicationStatus.SUPPRESSED, now, clearSummary = true)
                if (updated != null) {
                    settled += updated
                    tracing?.mark(
                        TraceKind.DeckSkipped,
                        TraceRef(task = intent.taskId, result = intent.resultRevision, source = TraceSource.Deck),
                        reason = if (task?.blockReason == TaskBlockReason.SOURCE_REVOKED) TraceReason.SourceRevoked else TraceReason.AlreadyResolved,
                    )
                }
                continue
            }
            val pres = snapshot.presentations[intent.taskId]
            if (pres != null && pres.seen && pres.resultRevision >= intent.resultRevision) {
                val updated = updatePublicationStatus(
                    intent.publicationKey,
                    PublicationStatus.PUBLISHED,
                    now,
                    receiptId = "seen:${intent.taskId}:r${intent.resultRevision}",
                )
                if (updated != null) settled += updated
                continue
            }
            if (intent.targetChat != null && !hasConversation(intent.targetChat, intent.targetAgentBin)) {
                val updated = updatePublicationStatus(intent.publicationKey, PublicationStatus.SKIPPED_DELETED_TARGET, now)
                if (updated != null) {
                    settled += updated
                    tracing?.mark(
                        TraceKind.DeckSkipped,
                        TraceRef(task = intent.taskId, result = intent.resultRevision, source = TraceSource.Deck),
                        reason = TraceReason.TargetDeleted,
                    )
                }
                continue
            }
            tracing?.mark(TraceKind.Publishing, TraceRef(task = intent.taskId, result = intent.resultRevision, source = TraceSource.Deck))
            val receipt = runCatching { deliver(intent) }.getOrNull()?.takeIf { it.isNotBlank() }
            if (receipt != null) {
                val updated = updatePublicationStatus(intent.publicationKey, PublicationStatus.PUBLISHED, clock(), receiptId = receipt)
                if (updated != null) {
                    settled += updated
                    tracing?.mark(TraceKind.DeckSaved, TraceRef(task = intent.taskId, result = intent.resultRevision, source = TraceSource.Deck))
                }
            } else {
                tracing?.mark(TraceKind.DeckWriteFailed, TraceRef(task = intent.taskId, result = intent.resultRevision, source = TraceSource.Deck))
            }
        }
        return settled
    }

    internal fun recordLateTaskResult(
        taskId: String,
        summary: String,
        nowMs: Long = clock(),
    ): Boolean {
        val cleanSummary = dev.omalauncher.voice.live.safeData(summary, 1200).trim()
        if (cleanSummary.isEmpty()) return false
        val res = store.update { state ->
            val task = state.tasks[taskId] ?: return@update state to false
            if (task.status != TaskStatus.Cancelled) return@update state to false
            val nextRev = (task.result?.resultRevision ?: 0L) + 1L
            val lateResult = TaskResult(
                resultRevision = nextRev,
                summary = cleanSummary,
                artifacts = task.result?.artifacts.orEmpty(),
                completionEvidence = null,
                missingCriteria = listOf("late_result_after_cancel"),
                producedAtMs = nowMs,
                partial = true,
            )
            val updatedTask = task.copy(result = lateResult, updatedAtMs = nowMs)
            val pubKey = "pub:${task.taskId}:r$nextRev"
            val suppressedIntent = PublicationIntent(
                publicationKey = pubKey,
                taskId = task.taskId,
                resultRevision = nextRev,
                targetChat = task.targetChat,
                targetAgentBin = task.targetAgentBin,
                summary = "",
                status = PublicationStatus.SUPPRESSED,
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
            )
            val history = (state.followThrough.history + FollowDecision(nowMs, "Result", "LateSuppressed")).takeLast(20)
            state.copy(
                tasks = state.tasks + (taskId to updatedTask),
                publicationQueue = (state.publicationQueue.filterNot { it.publicationKey == pubKey } + suppressedIntent).takeLast(256),
                followThrough = state.followThrough.copy(history = history),
            ) to true
        }
        syncUiState(res)
        val recorded = res is StoreUpdateResult.Applied && res.value
        if (recorded) {
            tracing?.mark(TraceKind.LateResult, TraceRef(task = taskId), reason = TraceReason.AlreadyResolved)
        }
        return recorded
    }

    private fun updatePublicationStatus(
        publicationKey: String,
        status: PublicationStatus,
        nowMs: Long,
        receiptId: String? = null,
        clearSummary: Boolean = false,
    ): PublicationIntent? {
        val res = store.update { state ->
            val idx = state.publicationQueue.indexOfFirst { it.publicationKey == publicationKey && it.status == PublicationStatus.PENDING }
            if (idx < 0) return@update state to null
            val current = state.publicationQueue[idx]
            val updated = current.copy(
                status = status,
                summary = if (clearSummary) "" else current.summary,
                updatedAtMs = nowMs,
                receiptId = receiptId ?: current.receiptId,
            )
            val nextQueue = state.publicationQueue.toMutableList().also { it[idx] = updated }
            state.copy(publicationQueue = nextQueue) to updated
        }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value
    }

    private fun rollbackPreSendAttempt(context: FollowContext, item: FollowUp, promptId: String) {
        val rolled = store.updateState { state ->
            val current = state.followThrough.attempts[item.key]
            if (current == null || current.stage != FollowAttemptStage.InFlight) return@updateState state
            val nextDeferred = if (state.followThrough.deferred[item.key] == Long.MAX_VALUE) {
                state.followThrough.deferred - item.key
            } else {
                state.followThrough.deferred
            }
            state.copy(
                followThrough = state.followThrough.copy(
                    deferred = nextDeferred,
                    attempts = state.followThrough.attempts - item.key,
                ),
            )
        }
        syncUiState(rolled)
        suggestions[context.chat] = context to item
        tracing?.mark(TraceKind.Declined, TraceRef(task = item.task, attempt = item.key, command = promptId, source = TraceSource.Deck))
    }

    private fun markUnconfirmedAttempt(item: FollowUp, promptId: String) {
        val now = clock()
        val marked = store.updateState { state ->
            val current = state.followThrough.attempts[item.key] ?: return@updateState state
            if (current.stage != FollowAttemptStage.InFlight) return@updateState state
            val history = (state.followThrough.history + FollowDecision(now, item.kind.name, "Unconfirmed")).takeLast(20)
            state.copy(
                followThrough = state.followThrough.copy(
                    attempts = state.followThrough.attempts + (item.key to current.copy(stage = FollowAttemptStage.Unconfirmed, updatedAtMs = now)),
                    history = history,
                ),
            )
        }
        syncUiState(marked)
        tracing?.mark(TraceKind.Unconfirmed, TraceRef(task = item.task, attempt = item.key, command = promptId, source = TraceSource.Deck), reason = TraceReason.UnconfirmedOutcome)
    }

    private fun AssistantState.pruneExpiredReservation(nowMs: Long): AssistantState {
        val res = followThrough.voiceReservation ?: return this
        return if (res.expiresAtMs <= nowMs || res.ownerGeneration != ownerGeneration) {
            copy(followThrough = followThrough.copy(voiceReservation = null))
        } else {
            this
        }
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

    internal fun preferences(args: org.json.JSONObject, chat: String?, allowed: () -> Boolean): String =
        preferences(args, chat, allowDecide = true, allowed = allowed)

    internal fun preferences(
        args: org.json.JSONObject,
        chat: String?,
        allowDecide: Boolean,
        allowed: () -> Boolean,
    ): String {
        if (!allowed()) return """{"status":"denied"}"""
        return runCatching {
            val boundChat = chat?.takeIf { it.isNotBlank() }
            val pending = boundChat?.let { suggestions[it] }?.takeIf { it.first.chat == boundChat }
            val op = args.optString("operation")
            if (op == "decide") {
                val choiceRaw = args.optString("choice")
                if (!allowDecide) {
                    if (choiceRaw !in setOf("open", "later", "dismiss", "done")) return """{"status":"invalid"}"""
                    tracing?.mark(
                        TraceKind.Declined,
                        TraceRef(attempt = args.optString("id").takeIf { it.isNotBlank() }, source = TraceSource.Deck),
                        reason = TraceReason.ConfirmationRequired,
                    )
                    return """{"status":"confirmation_required"}"""
                }
                val choice = when (choiceRaw) {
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
            val now = clock()
            val validPending =
                if (op == "read" && pending != null) {
                    val invalidReason = revalidateFollowUpSources(store.snapshot(), pending.second, now)
                    if (invalidReason != null) {
                        suggestions.remove(boundChat!!, pending)
                        null
                    } else {
                        pending
                    }
                } else {
                    null
                }
            val result = store.update { current ->
                if (!allowed()) return@update current to """{"status":"denied"}"""
                val (next, answer) = current.followThrough.command(args, boundChat, now, zoneIdProvider())
                if (validPending != null && answer.optString("status") == "ok" &&
                    validPending.second == current.nextFollowUp(validPending.first, now, zoneIdProvider(), validPending.second.key)
                ) {
                    answer.put("pending", if (allowDecide) validPending.second.preview() else validPending.second.hintPreview())
                }
                current.copy(followThrough = next) to answer.toString()
            }
            if (result is StoreUpdateResult.Applied) {
                uiState = store.snapshot()
                if (result.state.settings.backgroundEnabled && op in setOf("set", "undo", "reset")) {
                    wakeScheduler?.syncNextWake(result.state, linuxAvailable = true, reason = "preferences_changed", zoneId = zoneIdProvider())
                }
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
        val unconfirmedAttempts = ArrayList<FollowAttempt>()
        val result =
            store.update { state ->
                val nextGen = state.ownerGeneration + 1L
                var tasks = state.tasks
                var presentations = state.presentations
                var publications = state.publicationQueue
                val updatedRuns =
                    state.runs.map { run ->
                        if (!run.isActive) {
                            run
                        } else {
                            val task = tasks[run.taskId]
                            if (run.isScheduledRun && task != null && task.accepts(run, state.ownerGeneration)) {
                                val restored = if (run.status == TaskRunStatus.CLAIMED) {
                                    task.deferDispatch(TaskBlockReason.EXECUTOR_UNAVAILABLE, now)
                                } else {
                                    task.copy(status = TaskStatus.Blocked, blockReason = TaskBlockReason.EXECUTOR_UNVERIFIED, updatedAtMs = now)
                                }
                                tasks = tasks + (task.taskId to restored)
                            }
                            if (run.isCallTask && task != null && !task.isTerminal && task.status != TaskStatus.Paused) {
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
                                    if (check.verified) {
                                        publications = AssistantTaskStore.upsertPublicationIntent(
                                            state.copy(tasks = tasks, publicationQueue = publications),
                                            updatedTask,
                                            now,
                                        )
                                    }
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
                val nextAttempts =
                    state.followThrough.attempts.mapValues { (_, attempt) ->
                        if (attempt.stage == FollowAttemptStage.InFlight) {
                            attempt.copy(stage = FollowAttemptStage.Unconfirmed, updatedAtMs = now).also { unconfirmedAttempts += it }
                        } else {
                            attempt
                        }
                    }
                val nextFollowThrough = state.followThrough.copy(
                    voiceReservation = null,
                    attempts = nextAttempts,
                )
                state.copy(
                    tasks = tasks,
                    runs = updatedRuns,
                    presentations = presentations,
                    publicationQueue = publications,
                    followThrough = nextFollowThrough,
                    ownerGeneration = nextGen,
                ) to recovered
            }
        if (result is StoreUpdateResult.Applied) {
            recovered.forEach { tracing?.mark(TraceKind.Recovered, it.ref()) }
            unconfirmedAttempts.forEach { attempt ->
                tracing?.mark(
                    TraceKind.Unconfirmed,
                    TraceRef(task = attempt.taskId, attempt = attempt.key, command = attempt.promptId),
                    reason = TraceReason.UnconfirmedOutcome,
                )
            }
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
        targetChat: String? = null,
        targetAgentBin: String? = null,
    ): TaskSource {
        val now = clock()
        val cleanChat = targetChat?.trim()?.takeIf { it.isNotEmpty() }
        val cleanBin = targetAgentBin?.trim()?.takeIf { it.isNotEmpty() }
        val existingBefore = store.snapshot().sources[sourceId]
        if (existingBefore != null) {
            val nextChat = cleanChat ?: existingBefore.targetChat
            val nextBin = cleanBin ?: existingBefore.targetAgentBin
            val targetChanged = existingBefore.targetChat != nextChat || existingBefore.targetAgentBin != nextBin
            val refChanged = existingBefore.reference != reference
            if (targetChanged || refChanged) {
                val rebound = store.rebindSourceTarget(
                    sourceId = sourceId,
                    targetChat = nextChat,
                    targetAgentBin = nextBin,
                    nowMs = now,
                    reference = reference,
                    label = label,
                    enableIfRequested = enabled,
                )
                syncUiState(rebound)
                if (rebound is StoreUpdateResult.Applied) {
                    val (_, cancelled, affectedTasks) = rebound.value
                    cancelled.forEach { runId -> cancelledRuns[runId] = "source_rebound:$sourceId" }
                    sourceIndexStore.remove(sourceId)
                    evictSuggestionsForSource(sourceId, rebound.state, affectedTasks, existingBefore.targetChat)
                    tracing?.mark(TraceKind.Stale, TraceRef(stream = sourceId, source = TraceSource.Background), reason = TraceReason.StaleVersion)
                }
                return store.snapshot().sources.getValue(sourceId)
            }
        }
        val res =
            store.update { state ->
                val existing = state.sources[sourceId]
                val nextChat = cleanChat ?: existing?.targetChat
                val nextBin = cleanBin ?: existing?.targetAgentBin
                if (existing != null && existing.label == label && existing.reference == reference &&
                    existing.targetChat == nextChat && existing.targetAgentBin == nextBin &&
                    (!enabled || existing.enabled)) return@update state to existing
                val next =
                    if (existing != null) {
                        existing.copy(
                            reference = reference,
                            label = label,
                            enabled = existing.enabled || enabled,
                            availability = if (existing.availability == TaskSourceAvailability.REVOKED && !enabled) TaskSourceAvailability.REVOKED else TaskSourceAvailability.AVAILABLE,
                            targetChat = nextChat,
                            targetAgentBin = nextBin,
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
                            targetChat = cleanChat,
                            targetAgentBin = cleanBin,
                        )
                    }
                state.copy(sources = state.sources + (sourceId to next)) to next
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value ?: store.snapshot().sources.getValue(sourceId)
    }

    fun bindSourceTarget(
        sourceId: String,
        targetChat: String?,
        targetAgentBin: String?,
    ): Boolean {
        val now = clock()
        val previous = store.snapshot().sources[sourceId] ?: return false
        val cleanChat = targetChat?.trim()?.takeIf { it.isNotEmpty() }
        val cleanBin = targetAgentBin?.trim()?.takeIf { it.isNotEmpty() }
        if (previous.targetChat == cleanChat && previous.targetAgentBin == cleanBin) return true
        val res = store.rebindSourceTarget(sourceId, cleanChat, cleanBin, now)
        syncUiState(res)
        if (res is StoreUpdateResult.Applied && res.value.first) {
            val (_, cancelled, affectedTasks) = res.value
            cancelled.forEach { runId -> cancelledRuns[runId] = "source_rebound:$sourceId" }
            sourceIndexStore.remove(sourceId)
            evictSuggestionsForSource(sourceId, res.state, affectedTasks, previous.targetChat)
            tracing?.mark(TraceKind.Stale, TraceRef(stream = sourceId, source = TraceSource.Background), reason = TraceReason.StaleVersion)
            return true
        }
        return false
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
                sourceIndexStore.remove(sourceId)
                evictSuggestionsForSource(sourceId, revoked.state)
                tracing?.mark(TraceKind.SourceRevoked, TraceRef(stream = sourceId, source = TraceSource.Background), reason = TraceReason.SourceRevoked)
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
                        consecutiveFailures = 0,
                        backoffUntilMs = null,
                        revision = existing.revision + 1L,
                        lastCheckedAtMs = now,
                    )
                state.copy(sources = state.sources + (sourceId to updated)) to true
            }
        syncUiState(res)
        return (res as? StoreUpdateResult.Applied)?.value == true
    }

    internal fun beginCallTask(
        id: String, goal: String, bin: String, budget: RunBudget, attempt: CallAttempt? = null,
    ): TaskRun? {
        val now = clock()
        val result = store.update { state ->
            if (id in state.tasks || goal.isBlank() || bin !in setOf("agy", "codex")) return@update state to null
            if (attempt != null && !attempt.allowed(state)) return@update state to null
            val task = AssistantTask(
                taskId = id, origin = TaskLifecycleOrigin.EXPLICIT_REQUEST,
                basisHash = AssistantHashing.basisHash("voice", id, goal), sourceRefs = emptyList(),
                retryOf = attempt?.takeUnless { it.verify }?.source?.id,
                verificationOf = attempt?.takeIf { it.verify }?.source?.id,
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
        basis: TaskBasis? = null,
        material: String? = null,
    ): TaskRun? {
        val now = clock()
        val result = store.update { state ->
            val task = state.tasks[claimed.taskId] ?: return@update state to null
            val run = state.runs.find { it.runId == claimed.runId && it.isActive } ?: return@update state to null
            if ((!run.isCallTask && !run.isScheduledRun) || task.isTerminal || (run.isScheduledRun && task.status == TaskStatus.Paused) ||
                task.revision != claimed.taskRevision || task.conditionRevision != run.conditionRevision || run != claimed ||
                (run.isScheduledRun && (run.status != TaskRunStatus.RUNNING || goal != task.goal)) ||
                state.ownerGeneration != claimed.ownerGeneration || task.permissionRevision != claimed.permissionRevision
            ) return@update state to null
            if (decisions != null) {
                if (goal != task.goal || status != TaskStatus.Waiting || finding != null || outcome != null ||
                    blocker != null) return@update state to null
                val recorded = run.copy(decisions = decisions)
                return@update state.copy(runs = state.runs.map { if (it.runId == run.runId) recorded else it }) to recorded
            }
            val reported = when (status) {
                TaskStatus.Completed -> outcome ?: TaskRunStatus.SUCCEEDED
                TaskStatus.Blocked -> outcome ?: TaskRunStatus.INTERRUPTED
                TaskStatus.Cancelled -> TaskRunStatus.CANCELLED
                else -> TaskRunStatus.RUNNING
            }
            if (outcome != null && outcome != reported) return@update state to null
            if (status == TaskStatus.Blocked && reported !in setOf(TaskRunStatus.PARTIAL, TaskRunStatus.INTERRUPTED, TaskRunStatus.FAILED)) return@update state to null
            if (status == TaskStatus.Completed && reported !in setOf(TaskRunStatus.SUCCEEDED, TaskRunStatus.PARTIAL)) return@update state to null
            val hasResult = reported == TaskRunStatus.SUCCEEDED || reported == TaskRunStatus.PARTIAL
            if (if (hasResult) finding.isNullOrBlank() else finding != null) return@update state to null
            if (blocker != null && status != TaskStatus.Blocked) return@update state to null
            val changed = goal != task.goal
            if (hasResult && changed) return@update state to null
            if (material != null && !hasResult) return@update state to null
            val artifact = material?.let {
                val write = artifactStore.writeArtifact(task.taskId, run.runId, "result.txt", ArtifactKind.TEXT, it, now,
                    maxBytes = 512 * 1024, isPartial = reported == TaskRunStatus.PARTIAL)
                (write as? ArtifactWriteResult.Written)?.ref
            }
            val evidence = if (reported == TaskRunStatus.SUCCEEDED && (material == null || artifact != null)) {
                CompletionVerifier.verifyDelivery(task, basis, finding.orEmpty(), now)
            } else null
            val runStatus = if (reported == TaskRunStatus.SUCCEEDED && evidence == null) TaskRunStatus.PARTIAL else reported
            val finalStatus = if (runStatus == TaskRunStatus.PARTIAL) TaskStatus.Blocked else status
            val done = status == TaskStatus.Blocked || status == TaskStatus.Cancelled || finding != null
            val updated = task.copy(
                title = goal.take(64), goal = goal, nextStep = goal, status = finalStatus, updatedAtMs = now,
                revision = task.revision + 1, conditionRevision = task.conditionRevision + if (changed) 1 else 0,
                criterion = task.criterion.copy(description = goal),
                blockReason = if (finalStatus == TaskStatus.Blocked) TaskBlockReason.EXECUTOR_UNVERIFIED else TaskBlockReason.NONE,
                blockDetail = blocker,
                result = finding?.let {
                    TaskResult(1L, material?.take(640)?.dropLastWhile(Char::isHighSurrogate) ?: it,
                        artifacts = listOfNotNull(artifact), completionEvidence = evidence,
                        producedAtMs = now, partial = runStatus == TaskRunStatus.PARTIAL)
                },
            )
            val updatedRun = run.copy(
                taskRevision = updated.revision, conditionRevision = updated.conditionRevision,
                accounting = RunAccounting((now - run.startedAtMs).coerceAtLeast(0L), operations),
                status = runStatus,
                artifactIds = listOfNotNull(artifact?.artifactId),
                verificationPassed = evidence != null,
                verificationDetail = evidence?.summary,
                decisions = when {
                    done -> run.decisions.interrupted(status == TaskStatus.Cancelled)
                    else -> run.decisions
                },
                finishedAtMs = now.takeIf { done },
            )
            state.copy(
                tasks = state.tasks + (task.taskId to updated),
                runs = state.runs.map { if (it.runId == run.runId) updatedRun else it },
                presentations = updatePresentationForTask(state.presentations, updated, now),
                publicationQueue = if (evidence != null) AssistantTaskStore.upsertPublicationIntent(state, updated, now) else state.publicationQueue,
            ) to updatedRun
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

    fun addFileSource(
        relativePath: String,
        targetChat: String? = null,
        targetAgentBin: String? = null,
    ): TaskSource? {
        val normalized = relativePath.trim().trimStart('/')
        if (normalized.isEmpty() ||
            ".." in normalized.split('/') ||
            normalized.startsWith("android:", ignoreCase = true) ||
            normalized.startsWith("content:", ignoreCase = true) ||
            normalized.startsWith("file:", ignoreCase = true) ||
            normalized.any { it.isISOControl() }
        ) return null
        val sourceId = "file:$normalized"
        val label = normalized.substringAfterLast('/').ifBlank { normalized }
        return registerSource(
            sourceId = sourceId,
            type = TaskSourceType.FILE,
            reference = normalized,
            label = label,
            enabled = true,
            targetChat = targetChat,
            targetAgentBin = targetAgentBin,
        )
    }

    fun sourceCoverage(): List<SourceCoverageSnapshot> {
        val state = store.snapshot()
        val stagedCounts = state.pendingScanBatch?.pages?.associate { it.source.sourceId to it.records.size }.orEmpty()
        return state.sources.values.sortedBy { it.sourceId }.map { src ->
            SourceCoverageSnapshot(
                sourceId = src.sourceId,
                label = src.label,
                enabled = src.enabled,
                availability = src.availability,
                incompleteCoverage = src.incompleteCoverage || (state.committedSources[src.sourceId]?.incompleteCoverage == true),
                lastCheckedAtMs = src.lastCheckedAtMs,
                lastSuccessAtMs = src.lastSuccessAtMs,
                backoffUntilMs = src.backoffUntilMs,
                unavailableReason = src.unavailableReason,
                pendingRecords = stagedCounts[src.sourceId] ?: 0,
            )
        }
    }

    suspend fun previewPermittedSources(
        sourceIds: Set<String>? = null,
        allowModelAnalysis: Boolean = true,
    ): ManualPreviewReport = scanMutex.withLock {
        val now = clock()
        val zone = zoneIdProvider()
        val state = store.snapshot()
        val targets =
            state.sources.values
                .filter { src ->
                    src.enabled &&
                        src.availability != TaskSourceAvailability.REVOKED &&
                        (sourceIds == null || src.sourceId in sourceIds)
                }
                .sortedWith(
                    compareBy<TaskSource>(
                        { state.committedSources[it.sourceId]?.lastIndexedAtMs ?: 0L },
                        { it.lastCheckedAtMs ?: 0L },
                        { it.sourceId },
                    ),
                )
        val coverage = ArrayList<SourceCoverageSnapshot>()
        val skipped = ArrayList<String>()
        val availablePages = ArrayList<SourceReadOutcome.Available>()
        for (src in targets) {
            when (val read = sourceReader.read(src, now, commit = false, cursor = state.committedSources[src.sourceId])) {
                is SourceReadOutcome.Available -> {
                    availablePages += read
                    coverage += SourceCoverageSnapshot(
                        sourceId = src.sourceId,
                        label = src.label,
                        enabled = true,
                        availability = TaskSourceAvailability.AVAILABLE,
                        incompleteCoverage = read.incompleteCoverage || read.cursor.incompleteCoverage,
                        lastCheckedAtMs = now,
                        lastSuccessAtMs = now,
                        backoffUntilMs = null,
                        unavailableReason = null,
                        pendingRecords = read.newRecords.size,
                    )
                }
                is SourceReadOutcome.Unavailable -> {
                    skipped += "unavailable:${src.sourceId}:${read.reason}"
                    coverage += SourceCoverageSnapshot(
                        sourceId = src.sourceId,
                        label = src.label,
                        enabled = true,
                        availability = TaskSourceAvailability.UNAVAILABLE,
                        incompleteCoverage = true,
                        lastCheckedAtMs = now,
                        lastSuccessAtMs = src.lastSuccessAtMs,
                        backoffUntilMs = src.backoffUntilMs,
                        unavailableReason = read.reason,
                        pendingRecords = 0,
                    )
                }
                is SourceReadOutcome.NotPermitted -> {
                    skipped += "not_permitted:${src.sourceId}"
                }
            }
        }
        val (dedupedPages, _) = deduplicateSessionPages(availablePages)
        val interleaved = interleavePageRecords(dedupedPages)
        val permitted = interleaved.filter { row -> isRecordPermitted(state, row, now, zone) }
        if (permitted.isEmpty()) {
            tracing?.mark(TraceKind.SourceChecked, TraceRef(source = TraceSource.Background), 0L, reason = TraceReason.DryRun)
            return@withLock ManualPreviewReport(emptyList(), skipped, coverage, RunAccounting(), now, modelAnalyzed = false)
        }
        if (!allowModelAnalysis) {
            skipped += "model_analysis_disabled"
            tracing?.mark(TraceKind.SourcePartial, TraceRef(source = TraceSource.Background), permitted.size.toLong(), reason = TraceReason.DryRun)
            return@withLock ManualPreviewReport(emptyList(), skipped, coverage, RunAccounting(), now, modelAnalyzed = false)
        }
        val updatedSources = state.sources + availablePages.associate { it.source.sourceId to it.source }
        val outcome = discovery.discover(state.copy(sources = updatedSources), permitted, now)
        tracing?.mark(
            if (coverage.any { it.availability != TaskSourceAvailability.AVAILABLE || it.incompleteCoverage }) TraceKind.SourcePartial else TraceKind.SourceChecked,
            TraceRef(source = TraceSource.Background),
            outcome.processed.size.toLong(),
            reason = TraceReason.DryRun,
        )
        ManualPreviewReport(
            proposedTasks = outcome.acceptedOrUpdatedTasks,
            skippedReasons = skipped + outcome.rejectedReasons,
            coverage = coverage,
            accounting = outcome.accounting,
            inspectedAtMs = now,
            modelAnalyzed = true,
        )
    }

    internal fun nextWakeAtMs(nowMs: Long = clock()): Long? {
        val state = store.snapshot()
        if (!state.settings.backgroundEnabled) return null
        val zone = zoneIdProvider()
        val recent = TaskSchedulePolicy.pruneRollingTimestamps(state.backgroundRunTimestampsMs, nowMs)
        val budgetReadyAt =
            if (recent.size >= TaskSchedulePolicy.MAX_BACKGROUND_RUNS_PER_24H) {
                (recent.minOrNull() ?: nowMs) + TaskSchedulePolicy.ROLLING_WINDOW_MS
            } else {
                nowMs
            }
        val candidates = ArrayList<Long>()
        if (state.pendingScanBatch != null) {
            candidates += TaskDelivery.nextAllowedAfterQuietHours(maxOf(nowMs, budgetReadyAt), zone, state.settings)
        }
        for (task in state.tasks.values) {
            if (task.isTerminal || task.status == TaskStatus.Candidate || task.status == TaskStatus.Paused || task.isScheduledDispatch) continue
            if (!task.scope.allowBackground) continue
            if (task.noProgressCount >= TaskSchedulePolicy.MAX_NO_PROGRESS_BEFORE_PAUSE) continue
            if (task.status == TaskStatus.Blocked && task.blockReason in setOf(
                    TaskBlockReason.SOURCE_REVOKED, TaskBlockReason.PERMISSION_DENIED, TaskBlockReason.NO_PROGRESS_LIMIT,
                )
            ) continue
            val retry = TaskSchedulePolicy.pendingRetry(task)
            val due = retry?.atMs ?: task.nextCheckAtMs ?: task.deadlineAtMs ?: nowMs
            candidates += maxOf(due, budgetReadyAt)
        }
        for (src in state.sources.values) {
            if (!src.enabled || src.availability == TaskSourceAvailability.REVOKED) continue
            val due = when {
                src.backoffUntilMs != null && src.backoffUntilMs > nowMs -> src.backoffUntilMs
                src.lastCheckedAtMs == null -> nowMs
                else -> src.lastCheckedAtMs + TaskSchedulePolicy.PERIODIC_INTERVAL_MS
            }
            candidates += TaskDelivery.nextAllowedAfterQuietHours(maxOf(due, nowMs), zone, state.settings)
        }
        for (key in state.followThrough.deferred.keys) {
            val until = state.followThrough.effectiveDeferredUntil(key, zone) ?: continue
            if (until != Long.MAX_VALUE && until > nowMs) {
                candidates += TaskDelivery.nextAllowedAfterQuietHours(until, zone, state.settings)
            }
        }
        return candidates.minOrNull()
    }

    suspend fun scanPermittedSources(
        sourceIds: Set<String>? = null,
        background: Boolean = false,
        allowModel: Boolean = true,
    ): DiscoveryOutcome = scanMutex.withLock {
        busyOperation = true
        try {
            val now = clock()
            val zone = zoneIdProvider()
            val initial = store.snapshot()
            val stagedReplay = initial.pendingScanBatch?.takeIf { allowModel }?.takeIf { batch ->
                sourceIds == null || batch.pages.any { it.source.sourceId in sourceIds }
            }

            val workingState: AssistantState
            val activeBatch: PendingScanBatch?
            val unavailableUpdates = mutableMapOf<String, TaskSource>()
            val recoveredBatch: Boolean

            if (stagedReplay != null) {
                val revalidatedPages = ArrayList<StagedSourcePage>()
                val replayUnavailable = mutableMapOf<String, TaskSource>()
                var batchModified = false
                for (page in stagedReplay.pages) {
                    val srcId = page.source.sourceId
                    val currentSource = initial.sources[srcId]
                    val metaValid =
                        currentSource != null &&
                            currentSource.enabled &&
                            currentSource.availability != TaskSourceAvailability.REVOKED &&
                            currentSource.revision == page.source.revision &&
                            currentSource.reference == page.source.reference &&
                            currentSource.targetChat == page.source.targetChat &&
                            currentSource.targetAgentBin == page.source.targetAgentBin
                    if (!metaValid || currentSource == null) {
                        batchModified = true
                        continue
                    }
                    when (val read = sourceReader.read(currentSource, now, commit = false, cursor = initial.committedSources[srcId])) {
                        is SourceReadOutcome.NotPermitted -> {
                            batchModified = true
                            tracing?.mark(
                                TraceKind.SourceRevoked,
                                TraceRef(stream = srcId, source = TraceSource.Background),
                                reason = TraceReason.SourceRevoked,
                            )
                        }
                        is SourceReadOutcome.Unavailable -> {
                            batchModified = true
                            val failures = currentSource.consecutiveFailures + 1
                            val backoffUntil = computeSourceBackoffUntil(srcId, failures, read.reason, now)
                            replayUnavailable[srcId] =
                                read.source.copy(
                                    events = null,
                                    contentFingerprint = null,
                                    incompleteCoverage = true,
                                    lastSuccessAtMs = currentSource.lastSuccessAtMs,
                                    consecutiveFailures = failures,
                                    backoffUntilMs = backoffUntil,
                                )
                            tracing?.mark(
                                TraceKind.SourcePartial,
                                TraceRef(stream = srcId, source = TraceSource.Background),
                                failures.toLong(),
                                reason = TraceReason.SourceUnavailable,
                            )
                        }
                        is SourceReadOutcome.Available -> {
                            val expectedBinding = page.source.events?.binding
                            val freshBinding = read.source.events?.binding
                            if (expectedBinding != null && freshBinding != expectedBinding) {
                                batchModified = true
                                continue
                            }
                            if (page.source.events != null) {
                                if (read.source.events == null) {
                                    batchModified = true
                                    continue
                                }
                                val updatedEventSource =
                                    read.source.copy(
                                        lastSuccessAtMs = now,
                                        consecutiveFailures = 0,
                                        backoffUntilMs = null,
                                    )
                                revalidatedPages += page.copy(source = updatedEventSource, nextCursor = read.cursor)
                                batchModified = true
                            } else if (currentSource.type == TaskSourceType.FILE &&
                                read.contentFingerprint != page.source.contentFingerprint
                            ) {
                                val prior = initial.committedSources[srcId]
                                val rebuilt = buildStagedPage(initial, read, prior, now, zone)
                                batchModified = true
                                if (rebuilt.records.isNotEmpty()) {
                                    revalidatedPages += rebuilt
                                }
                            } else if (page.records.isNotEmpty()) {
                                val filteredRecords =
                                    page.records.filter { row ->
                                        isRecordPermitted(initial, row, now, zone) &&
                                            (currentSource.type != TaskSourceType.CHAT_SESSION ||
                                                read.incompleteCoverage ||
                                                row.fingerprint in read.cursor.seenFingerprints)
                                    }
                                if (filteredRecords.size != page.records.size) {
                                    batchModified = true
                                }
                                if (filteredRecords.isNotEmpty()) {
                                    revalidatedPages += page.copy(records = filteredRecords)
                                } else {
                                    batchModified = true
                                }
                            } else {
                                revalidatedPages += page
                            }
                        }
                    }
                }
                if (batchModified || replayUnavailable.isNotEmpty()) {
                    val scrubbedBatch = revalidatedPages.takeIf { it.isNotEmpty() }?.let { stagedReplay.copy(pages = it) }
                    val cleaned =
                        store.updateState { s ->
                            if (s.pendingScanBatch != stagedReplay || s.ownerGeneration != initial.ownerGeneration ||
                                s.followThrough.version != initial.followThrough.version
                            ) return@updateState s
                            val nextBatch = scrubbedBatch
                            val nextSources =
                                if (replayUnavailable.isEmpty()) {
                                    s.sources
                                } else {
                                    val updated = s.sources.toMutableMap()
                                    for ((id, u) in replayUnavailable) {
                                        val cur = updated[id]
                                        if (cur != null && cur.revision == u.revision && cur.enabled && cur.availability != TaskSourceAvailability.REVOKED) {
                                            updated[id] = u
                                        }
                                    }
                                    updated
                                }
                            val nextCommitted =
                                if (replayUnavailable.isEmpty()) {
                                    s.committedSources
                                } else {
                                    val updated = s.committedSources.toMutableMap()
                                    for (id in replayUnavailable.keys) {
                                        updated[id]?.let { updated[id] = it.copy(incompleteCoverage = true) }
                                    }
                                    updated
                                }
                            s.copy(
                                sources = nextSources,
                                committedSources = nextCommitted,
                                pendingScanBatch = nextBatch,
                            )
                        }
                    syncUiState(cleaned)
                }
                if (revalidatedPages.isEmpty()) {
                    return@withLock DiscoveryOutcome(
                        emptyList(),
                        replayUnavailable.keys.map { "unavailable:$it" },
                        RunAccounting(),
                    )
                }
                recoveredBatch = true
                workingState = store.snapshot()
                activeBatch = stagedReplay.copy(pages = revalidatedPages)
                if (workingState.pendingScanBatch != activeBatch ||
                    workingState.ownerGeneration != initial.ownerGeneration ||
                    workingState.followThrough.version != initial.followThrough.version
                ) return@withLock DiscoveryOutcome(emptyList(), listOf("stale_scan"), RunAccounting())
            } else {
                recoveredBatch = false
                val freshState = store.snapshot()
                val targets =
                    freshState.sources.values
                        .filter { src ->
                            src.enabled &&
                                src.availability != TaskSourceAvailability.REVOKED &&
                                (sourceIds == null || src.sourceId in sourceIds) &&
                                (!background || src.backoffUntilMs == null || now >= src.backoffUntilMs)
                        }
                        .sortedWith(
                            compareBy<TaskSource>(
                                { freshState.committedSources[it.sourceId]?.lastIndexedAtMs ?: 0L },
                                { it.lastCheckedAtMs ?: 0L },
                                { it.sourceId },
                            ),
                        )
                val availablePages = ArrayList<SourceReadOutcome.Available>()
                for (src in targets) {
                    when (val read = sourceReader.read(src, now, commit = false, cursor = freshState.committedSources[src.sourceId])) {
                        is SourceReadOutcome.Available -> availablePages += read
                        is SourceReadOutcome.Unavailable -> {
                            val failures = src.consecutiveFailures + 1
                            val backoffUntil = computeSourceBackoffUntil(src.sourceId, failures, read.reason, now)
                            unavailableUpdates[src.sourceId] = read.source.copy(
                                lastSuccessAtMs = src.lastSuccessAtMs,
                                consecutiveFailures = failures,
                                backoffUntilMs = backoffUntil,
                            )
                            tracing?.mark(
                                TraceKind.SourcePartial,
                                TraceRef(stream = src.sourceId, source = TraceSource.Background),
                                failures.toLong(),
                                reason = TraceReason.SourceUnavailable,
                            )
                        }
                        is SourceReadOutcome.NotPermitted -> Unit
                    }
                }
                val (dedupedPages, _) = deduplicateSessionPages(availablePages)
                val stagedPages =
                    dedupedPages.map { page ->
                        val prior = freshState.committedSources[page.source.sourceId]
                        buildStagedPage(freshState, page, prior, now, zone)
                    }
                val permitted = interleaveStagedRecords(stagedPages)
                if (permitted.isEmpty() || !allowModel) {
                    val updates = mutableMapOf<String, TaskSource>()
                    updates += unavailableUpdates
                    val cursors = mutableMapOf<String, SourceIndexEntry>()
                    for (page in stagedPages) {
                        val id = page.source.sourceId
                        val pendingAllowed = if (!allowModel) page.records else emptyList()
                        val hasUnprocessed = pendingAllowed.isNotEmpty() || page.hasTailOverflow
                        updates[id] = if (hasUnprocessed) page.source.copy(incompleteCoverage = true) else page.source
                        cursors[id] = page.nextCursor.copy(
                            seenFingerprints = (page.nextCursor.seenFingerprints - pendingAllowed.map { it.fingerprint }.toSet()).toList().takeLast(2048).toSet(),
                            lastIndexedAtMs = if (hasUnprocessed) freshState.committedSources[id]?.lastIndexedAtMs ?: 0L else now,
                            lastFileFingerprint = if (hasUnprocessed) freshState.committedSources[id]?.lastFileFingerprint else page.nextCursor.lastFileFingerprint,
                            incompleteCoverage = hasUnprocessed || page.nextCursor.incompleteCoverage,
                        )
                    }
                    if (updates.isEmpty() && cursors.isEmpty()) {
                        return@withLock DiscoveryOutcome(emptyList(), emptyList(), RunAccounting())
                    }
                    if (!canInspectSources()) {
                        return@withLock DiscoveryOutcome(emptyList(), listOf("stale_scan"), RunAccounting())
                    }
                    val (reconciled, reconciledHistory) = collectVerifiedOperations(freshState, updates, now)
                    val saved = store.commitScan(
                        expected = freshState,
                        updates = updates,
                        cursors = cursors,
                        tasks = emptyList(),
                        now = now,
                        accounting = null,
                        updateBackgroundScanTimestamp = background,
                        reconciledAttempts = reconciled,
                        reconciledHistory = reconciledHistory,
                    )
                    syncUiState(saved)
                    val committed = saved is StoreUpdateResult.Applied && saved.value
                    if (committed) {
                        cursors.values.forEach { sourceIndexStore.record(it) }
                    }
                    tracing?.mark(
                        when {
                            !committed -> TraceKind.Stale
                            updates.values.any { it.availability != TaskSourceAvailability.AVAILABLE || it.incompleteCoverage } -> TraceKind.SourcePartial
                            else -> TraceKind.SourceChecked
                        },
                        TraceRef(source = TraceSource.Background),
                        0L,
                        reason = if (!allowModel && permitted.isNotEmpty()) TraceReason.ModelSkipped else TraceReason.NoChanges,
                    )
                    return@withLock DiscoveryOutcome(
                        emptyList(),
                        if (committed) emptyList() else listOf("stale_scan"),
                        RunAccounting(),
                    )
                }
                val batch = PendingScanBatch(
                    batchId = "batch-${UUID.randomUUID().toString().take(8)}",
                    ownerGeneration = freshState.ownerGeneration,
                    followThroughVersion = freshState.followThrough.version,
                    background = background,
                    createdAtMs = now,
                    pages = stagedPages,
                )
                val staged = store.stageScanBatch(freshState, batch, unavailableUpdates)
                syncUiState(staged)
                if (staged !is StoreUpdateResult.Applied || !staged.value) {
                    return@withLock DiscoveryOutcome(emptyList(), listOf("stale_scan"), RunAccounting())
                }
                tracing?.mark(TraceKind.BatchStaged, TraceRef(attempt = batch.batchId, source = TraceSource.Background))
                workingState = staged.state
                activeBatch = staged.state.pendingScanBatch ?: batch
            }

            val batch = activeBatch ?: return@withLock DiscoveryOutcome(emptyList(), emptyList(), RunAccounting())
            val interleaved = interleaveStagedRecords(batch.pages)
            val permitted = interleaved.filter { row -> isRecordPermitted(workingState, row, now, zone) }
            val excluded = interleaved.toSet() - permitted.toSet()
            val pageSourceIds = batch.pages.map { it.source.sourceId }.toSet()

            val expectedForCommit = if (permitted.isNotEmpty()) {
                val checked = store.update { current ->
                    val timestamps = TaskSchedulePolicy.pruneRollingTimestamps(current.backgroundRunTimestampsMs, now)
                    val valid = canInspectSources() && current.pendingScanBatch == batch &&
                        workingState.ownerGeneration == current.ownerGeneration &&
                        pageSourceIds.all { id ->
                            val cur = current.sources[id]
                            cur != null && cur.enabled && cur.availability != TaskSourceAvailability.REVOKED &&
                                cur == workingState.sources[id] &&
                                current.committedSources[id] == workingState.committedSources[id]
                        } &&
                        current.followThrough.version == workingState.followThrough.version &&
                        (!background || current.settings.backgroundEnabled && timestamps.size < TaskSchedulePolicy.MAX_BACKGROUND_RUNS_PER_24H)
                    if (!valid || !background) current to valid
                    else current.copy(backgroundRunTimestampsMs = timestamps + now) to true
                }
                syncUiState(checked)
                if (checked !is StoreUpdateResult.Applied || !checked.value) {
                    return@withLock DiscoveryOutcome(emptyList(), listOf("stale_scan"), RunAccounting())
                }
                checked.state
            } else workingState
            val updates = batch.pages.associate { it.source.sourceId to it.source }.toMutableMap()
            val outcome =
                if (permitted.isEmpty()) {
                    DiscoveryOutcome(emptyList(), emptyList(), RunAccounting())
                } else {
                    discovery.discover(expectedForCommit.copy(sources = expectedForCommit.sources + updates), permitted, now)
                }
            val discoveryFailed =
                permitted.isNotEmpty() &&
                    outcome.processed.isEmpty() &&
                    outcome.rejectedReasons.any { it in setOf("backend_unavailable", "invalid_response", "invalid_proposal") }
            if (discoveryFailed) {
                tracing?.mark(
                    TraceKind.SourcePartial,
                    TraceRef(attempt = batch.batchId, source = TraceSource.Background),
                    0L,
                    reason = TraceReason.ModelSkipped,
                )
                if (batch.pages.all { it.records.isNotEmpty() }) return@withLock outcome
            }
            val cursors = mutableMapOf<String, SourceIndexEntry>()
            val remainingPages = ArrayList<StagedSourcePage>()
            for (page in batch.pages) {
                val id = page.source.sourceId
                val remaining = page.records.filterNot { it in excluded || "$id|${it.fingerprint}" in outcome.processed }
                val partial = remaining.isNotEmpty() || page.cursorExpired || page.hasTailOverflow
                val consumed = page.records.size - remaining.size
                if (partial) updates[id] = page.source.copy(incompleteCoverage = true)
                cursors[id] = page.nextCursor.copy(
                    seenFingerprints = (page.nextCursor.seenFingerprints - remaining.map { it.fingerprint }.toSet()).toList().takeLast(2048).toSet(),
                    lastIndexedAtMs = if ((remaining.isNotEmpty() || page.hasTailOverflow) && consumed == 0) expectedForCommit.committedSources[id]?.lastIndexedAtMs ?: 0L else now,
                    lastFileFingerprint = if (remaining.isNotEmpty() || page.hasTailOverflow) expectedForCommit.committedSources[id]?.lastFileFingerprint else page.nextCursor.lastFileFingerprint,
                    incompleteCoverage = partial || page.nextCursor.incompleteCoverage,
                )
                if (remaining.isNotEmpty()) {
                    remainingPages += page.copy(records = remaining)
                }
            }
            val acceptedTasks = outcome.acceptedOrUpdatedTasks.filter { t ->
                t.sourceRefs.all { "${it.sourceId}|${it.fingerprint}" in outcome.processed }
            }
            if (!canInspectSources()) {
                return@withLock DiscoveryOutcome(emptyList(), listOf("stale_scan"), outcome.accounting)
            }
            val nextBatch = remainingPages.takeIf { it.isNotEmpty() }?.let { batch.copy(pages = it) }
            val (reconciled, reconciledHistory) = collectVerifiedOperations(expectedForCommit, updates, now)
            val saved = store.commitScan(
                expected = expectedForCommit,
                updates = updates,
                cursors = cursors,
                tasks = acceptedTasks,
                now = now,
                accounting = if (background) outcome.accounting else null,
                clearPendingBatchId = batch.batchId,
                remainingBatch = nextBatch,
                updateBackgroundScanTimestamp = background,
                reconciledAttempts = reconciled,
                reconciledHistory = reconciledHistory,
            )
            syncUiState(saved)
            val committed = saved is StoreUpdateResult.Applied && saved.value
            if (committed) {
                cursors.values.forEach { sourceIndexStore.record(it) }
            }
            tracing?.mark(
                when {
                    !committed -> TraceKind.Stale
                    updates.values.any { it.availability != TaskSourceAvailability.AVAILABLE || it.incompleteCoverage } -> TraceKind.SourcePartial
                    else -> TraceKind.BatchCommitted
                },
                TraceRef(attempt = batch.batchId, source = TraceSource.Background),
                outcome.processed.size.toLong(),
                reason = if (recoveredBatch) TraceReason.RecoveredBatch else null,
            )
            if (committed) outcome.copy(acceptedOrUpdatedTasks = acceptedTasks)
            else DiscoveryOutcome(emptyList(), listOf("stale_scan"), outcome.accounting)
        } finally {
            busyOperation = false
        }
    }

    private fun buildStagedPage(
        state: AssistantState,
        page: SourceReadOutcome.Available,
        prior: SourceIndexEntry?,
        now: Long,
        zone: ZoneId,
    ): StagedSourcePage {
        val cursorExpired = page.incompleteCoverage || page.cursor.incompleteCoverage ||
            (prior != null && prior.seenFingerprints.isNotEmpty() &&
                page.cursor.seenFingerprints.none { it in prior.seenFingerprints })
        val window = page.newRecords.take(MAX_STAGED_RECORDS_PER_SOURCE)
        val tailOverflow = page.newRecords.drop(MAX_STAGED_RECORDS_PER_SOURCE)
        val hasTailOverflow = tailOverflow.isNotEmpty()
        val tailFingerprints = tailOverflow.mapTo(HashSet()) { it.fingerprint }
        val permittedWindow = window.filter { row -> isRecordPermitted(state, row, now, zone) }
        val windowSeen = (page.cursor.seenFingerprints - tailFingerprints).toList().takeLast(2048).toSet()
        val partial = page.source.incompleteCoverage || cursorExpired || hasTailOverflow
        val cleanSource = page.source.copy(
            lastSuccessAtMs = now,
            consecutiveFailures = 0,
            backoffUntilMs = null,
            incompleteCoverage = partial,
        )
        if (cursorExpired) {
            tracing?.mark(
                TraceKind.CoverageGap,
                TraceRef(stream = page.source.sourceId, source = TraceSource.Background),
                reason = TraceReason.CursorExpired,
            )
        }
        val stagedCursor = page.cursor.copy(
            seenFingerprints = windowSeen,
            lastFileFingerprint = if (hasTailOverflow) prior?.lastFileFingerprint else page.cursor.lastFileFingerprint,
            incompleteCoverage = page.cursor.incompleteCoverage || cursorExpired || hasTailOverflow,
        )
        return StagedSourcePage(
            source = cleanSource,
            priorCursor = prior,
            nextCursor = stagedCursor,
            records = permittedWindow,
            cursorExpired = cursorExpired,
            hasTailOverflow = hasTailOverflow,
        )
    }

    private fun isRecordPermitted(state: AssistantState, row: SourceRecord, now: Long, zone: ZoneId): Boolean {
        val chat =
            row.conversationId?.takeIf { it.isNotBlank() }
                ?: row.entryId.substringBefore('/', "").takeIf { '/' in row.entryId && it.isNotBlank() }
                ?: state.sources[row.sourceId]?.targetChat.orEmpty()
        if (row.text.any { (it.isISOControl() && it != '\n' && it != '\t') || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }) {
            return false
        }
        return state.followThrough.allows(chat, row.text, now, zone) &&
            dev.omalauncher.voice.live.safeReading(row.text) &&
            dev.omalauncher.voice.live.safeData(row.text, row.text.length) == row.text.trim()
    }

    private fun deduplicateSessionPages(
        pages: List<SourceReadOutcome.Available>,
    ): Pair<List<SourceReadOutcome.Available>, Int> {
        val sessionBins = HashMap<String, MutableSet<String>>()
        for (page in pages) {
            if (page.source.type == TaskSourceType.CHAT_SESSION && page.source.reference.endsWith(":*")) {
                val bin = page.source.reference.substringBefore(':')
                val seen = sessionBins.getOrPut(bin) { HashSet() }
                for (rec in page.newRecords) {
                    val chatPrefix = rec.entryId.substringBefore('/', "")
                    seen += "$chatPrefix|${rec.role}|${rec.text.trim()}"
                }
            }
        }
        if (sessionBins.isEmpty()) return pages to 0
        var dropped = 0
        val result = pages.map { page ->
            if (page.source.type == TaskSourceType.CHAT_SESSION && !page.source.reference.endsWith(":*")) {
                val bin = page.source.reference.substringBefore(':')
                val covered = sessionBins[bin]
                if (covered != null) {
                    val filtered = page.newRecords.filterNot { rec ->
                        val key = "${rec.entryId.substringBefore('/', "")}|${rec.role}|${rec.text.trim()}"
                        (key in covered).also { if (it) dropped++ }
                    }
                    page.copy(newRecords = filtered)
                } else {
                    page
                }
            } else {
                page
            }
        }
        return result to dropped
    }

    private fun interleavePageRecords(pages: List<SourceReadOutcome.Available>): List<SourceRecord> {
        val queues = pages.map { ArrayDeque(it.newRecords) }
        val result = ArrayList<SourceRecord>()
        var progress = true
        while (progress) {
            progress = false
            for (q in queues) {
                if (q.isNotEmpty()) {
                    result += q.removeFirst()
                    progress = true
                }
            }
        }
        return result
    }

    private fun interleaveStagedRecords(pages: List<StagedSourcePage>): List<SourceRecord> {
        val queues = pages.map { ArrayDeque(it.records) }
        val result = ArrayList<SourceRecord>()
        var progress = true
        while (progress) {
            progress = false
            for (q in queues) {
                if (q.isNotEmpty()) {
                    result += q.removeFirst()
                    progress = true
                }
            }
        }
        return result
    }

    private fun computeSourceBackoffUntil(
        sourceId: String,
        consecutiveFailures: Int,
        reason: String,
        nowMs: Long,
    ): Long {
        val retryAfterSec = RETRY_AFTER_REGEX.find(reason)?.groupValues?.getOrNull(1)?.toLongOrNull()
        if (retryAfterSec != null && retryAfterSec > 0L) {
            val boundedMs = (retryAfterSec * 1_000L).coerceIn(5_000L, MAX_SOURCE_BACKOFF_MS)
            return nowMs + boundedMs
        }
        val shift = (consecutiveFailures - 1).coerceIn(0, 8)
        val base = min(BASE_SOURCE_BACKOFF_MS shl shift, MAX_SOURCE_BACKOFF_MS)
        val jitterBucket = abs("$sourceId|$consecutiveFailures".hashCode()) % 10
        val jitterMs = (base * jitterBucket) / 100L
        return nowMs + min(base + jitterMs, MAX_SOURCE_BACKOFF_MS)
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

    fun pauseTask(taskId: String, expected: TaskSelection? = null): AssistantTask? {
        val now = clock()
        val res =
            store.update { state ->
                if (expected != null && (expected.id != taskId || !expected.current(state))) return@update state to null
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

    fun resumeTask(taskId: String, expected: TaskSelection? = null): AssistantTask? {
        val now = clock()
        val res =
            store.update { state ->
                if (expected != null && (expected.id != taskId || !expected.current(state))) return@update state to null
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

    internal fun cancelSelected(expected: TaskSelection) = cancelTask(expected.id, callOnly = false, expected)

    internal fun stopCallTask(taskId: String) {
        cancelTask(taskId, callOnly = true)
    }

    private fun cancelTask(taskId: String, callOnly: Boolean, expected: TaskSelection? = null): AssistantTask? {
        val now = clock()
        val res =
            store.update { state ->
                if (expected != null && (expected.id != taskId || !expected.current(state))) return@update state to null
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
                val nextQueue =
                    state.publicationQueue.map { intent ->
                        if (intent.taskId == taskId && intent.status == PublicationStatus.PENDING) {
                            intent.copy(status = PublicationStatus.SUPPRESSED, summary = "", updatedAtMs = now)
                        } else {
                            intent
                        }
                    }
                state.copy(
                    tasks = state.tasks + (taskId to cancelledTask),
                    runs = nextRuns,
                    publicationQueue = nextQueue,
                ) to (cancelledTask to call)
            }
        syncUiState(res)
        val (task, call) = (res as? StoreUpdateResult.Applied)?.value ?: return null
        if (!callOnly) wakeScheduler?.cancelOneShot(taskId)
        if (call) onCallStopped(taskId)
        return task
    }

    fun markAlreadyDone(taskId: String, expected: TaskSelection? = null): AssistantTask? {
        val now = clock()
        val res =
            store.update { state ->
                if (expected != null && (expected.id != taskId || !expected.current(state))) return@update state to null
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
                val nextQueue =
                    state.publicationQueue.map { intent ->
                        if (intent.taskId == taskId && intent.status == PublicationStatus.PENDING) {
                            intent.copy(status = PublicationStatus.PUBLISHED, updatedAtMs = now, receiptId = "user_done:$taskId")
                        } else {
                            intent
                        }
                    }
                state.copy(
                    tasks = state.tasks + (taskId to done),
                    runs = nextRuns,
                    presentations = nextPres,
                    publicationQueue = nextQueue,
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

    fun resyncScheduledWakes(force: Boolean = false) {
        val now = clock()
        store.snapshot().tasks.values
            .filter { !it.isTerminal && it.status != TaskStatus.Paused && it.isScheduledDispatch }
            .forEach { task ->
                val triggerAt = task.scheduledAtMs ?: return@forEach
                if (triggerAt > now && !task.waitingForUnlock) {
                    wakeScheduler?.scheduleOneShot(task.taskId, triggerAt, force)
                }
            }
    }

    private fun AssistantTask.claimScheduled(now: Long, owner: Long): Pair<AssistantTask, TaskRun> {
        val task = copy(
            status = TaskStatus.Waiting, revision = revision + 1, updatedAtMs = now,
            waitingForUnlock = false, nextCheckAtMs = null, scheduledAtMs = null,
            criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, goal),
            scope = scope.copy(allowBackground = false), dispatchToAgent = false,
            blockReason = TaskBlockReason.NONE, blockDetail = null,
        )
        return task to TaskRun(
            "scheduled-${UUID.randomUUID()}", taskId, RunOrigin.USER_MANUAL, task.revision, conditionRevision,
            permissionRevision, owner, targetAgentBin, TaskRunStatus.CLAIMED, startedAtMs = now,
        )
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
                val runs = state.runs.toMutableList()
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
                    if (runs.any { it.taskId == task.taskId && it.isActive }) continue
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
                        val (dispatched, run) = task.claimScheduled(now, state.ownerGeneration)
                        runs += run
                        updatedTasks = updatedTasks + (task.taskId to dispatched)
                        actions += ScheduledDispatchAction.DispatchNow(dispatched)
                    }
                }
                state.copy(tasks = updatedTasks, runs = runs) to actions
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

    private fun AssistantTask.accepts(run: TaskRun, owner: Long) =
        run.taskId == taskId && run.isActive && run.ownerGeneration == owner && !isTerminal && status != TaskStatus.Paused &&
            revision == run.taskRevision && conditionRevision == run.conditionRevision && permissionRevision == run.permissionRevision

    private fun AssistantTask.deferDispatch(reason: TaskBlockReason, now: Long): AssistantTask {
        val retryAt = if (transientErrorCount < 3 && reason != TaskBlockReason.PERMISSION_DENIED)
            now + 60_000L * (1L shl transientErrorCount.coerceAtLeast(0)) else null
        return copy(
            status = if (retryAt != null) TaskStatus.Waiting else TaskStatus.Blocked,
            scheduledAtMs = retryAt, nextCheckAtMs = retryAt, dispatchToAgent = retryAt != null,
            blockReason = reason, transientErrorCount = transientErrorCount + 1, updatedAtMs = now, revision = revision + 1,
        )
    }

    internal fun scheduledClaim(task: AssistantTask): TaskRun? {
        val state = uiState
        return state.runs.singleOrNull { it.isScheduledRun && it.status == TaskRunStatus.CLAIMED && task.accepts(it, state.ownerGeneration) }
    }

    internal fun scheduledCurrent(run: TaskRun): Boolean {
        val state = uiState
        return state.tasks[run.taskId]?.accepts(run, state.ownerGeneration) == true && run in state.runs
    }

    internal fun prepareDispatch(claim: TaskRun, bin: String): TaskRun? {
        val result = store.update { state ->
            val task = state.tasks[claim.taskId] ?: return@update state to null
            if (!claim.isScheduledRun || claim.status != TaskRunStatus.CLAIMED || claim !in state.runs ||
                !task.accepts(claim, state.ownerGeneration) || bin.isBlank() ||
                (task.targetAgentBin != null && task.targetAgentBin != bin)
            ) return@update state to null
            val running = claim.copy(agentBin = bin, status = TaskRunStatus.RUNNING)
            state.copy(
                tasks = state.tasks + (task.taskId to task.copy(targetAgentBin = bin)),
                runs = state.runs.map { if (it == claim) running else it },
            ) to running
        }
        syncUiState(result)
        return (result as? StoreUpdateResult.Applied)?.value
    }

    internal fun dispatchNotSent(run: TaskRun, reason: TaskBlockReason) {
        val now = clock()
        val result = store.update { state ->
            val task = state.tasks[run.taskId] ?: return@update state to null
            if (!run.isScheduledRun || run !in state.runs || !task.accepts(run, state.ownerGeneration)) return@update state to null
            val deferred = task.deferDispatch(reason, now)
            val ended = run.copy(status = TaskRunStatus.FAILED, finishedAtMs = now, verificationDetail = reason.name)
            state.copy(
                tasks = state.tasks + (task.taskId to deferred),
                runs = state.runs.map { if (it == run) ended else it },
            ) to deferred
        }
        syncUiState(result)
        (result as? StoreUpdateResult.Applied)?.value?.scheduledAtMs?.let { wakeScheduler?.scheduleOneShot(run.taskId, it) }
    }

    fun claimScheduledTaskNow(taskId: String): AssistantTask? {
        val now = clock()
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to null
                if (task.isTerminal || !task.isScheduledDispatch) return@update state to null
                if (task.status == TaskStatus.Paused || state.runs.any { it.taskId == taskId && it.isActive }) return@update state to null
                val (dispatched, run) = task.claimScheduled(now, state.ownerGeneration)
                state.copy(tasks = state.tasks + (taskId to dispatched), runs = state.runs + run) to dispatched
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
            if (enabled && linuxAvailable) {
                res.state.tasks.values.forEach(scheduler::scheduleRetry)
                scheduler.syncNextWake(res.state, linuxAvailable = true, reason = "background_enabled", zoneId = zoneIdProvider(), force = true)
            }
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
        val now = clock()
        val res =
            store.update { state ->
                val existing = state.presentations[taskId] ?: TaskPresentation(taskId = taskId)
                val updated =
                    existing.copy(
                        seen = true,
                        resultRevision = maxOf(existing.resultRevision, resultRevision),
                    )
                val nextQueue =
                    state.publicationQueue.map { intent ->
                        if (intent.taskId == taskId &&
                            intent.status == PublicationStatus.PENDING &&
                            intent.resultRevision <= resultRevision
                        ) {
                            intent.copy(
                                status = PublicationStatus.PUBLISHED,
                                updatedAtMs = now,
                                receiptId = "seen:$taskId:r$resultRevision",
                            )
                        } else {
                            intent
                        }
                    }
                state.copy(
                    presentations = state.presentations + (taskId to updated),
                    publicationQueue = nextQueue,
                ) to Unit
            }
        syncUiState(res)
    }

    fun claimRun(
        taskId: String,
        origin: RunOrigin,
        agentBin: String?,
        expectedRevision: Long? = null,
        expected: TaskSelection? = null,
    ): TaskRun? {
        val now = clock()
        val res =
            store.update { state ->
                val task = state.tasks[taskId] ?: return@update state to null
                if (expected != null && (expected.id != taskId || !expected.current(state))) return@update state to null
                if (expectedRevision != null && task.revision != expectedRevision) return@update state to null
                if (task.isScheduledDispatch) return@update state to null
                if (task.isTerminal || task.status == TaskStatus.Paused || task.blockReason == TaskBlockReason.SOURCE_REVOKED) return@update state to null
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
                    lastBackgroundTaskAtMs = if (origin == RunOrigin.BACKGROUND_FOLLOW_THROUGH) now else state.lastBackgroundTaskAtMs,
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
        expected: TaskSelection? = null,
        onClaim: (TaskRun) -> Unit = {},
    ): TaskRunExecutionOutcome =
        runMutex.withLock {
            val state = store.snapshot()
            val task =
                state.tasks[taskId]
                    ?: return@withLock TaskRunExecutionOutcome.Cancelled("task_not_found", RunAccounting())
            if (task.isTerminal || task.status == TaskStatus.Paused || task.status == TaskStatus.Candidate) {
                return@withLock TaskRunExecutionOutcome.Cancelled("task_not_runnable:${task.status.name}", RunAccounting())
            }
            if (task.blockReason == TaskBlockReason.SOURCE_REVOKED) {
                return@withLock TaskRunExecutionOutcome.Cancelled("source_revoked", RunAccounting())
            }
            val claimed =
                claimRun(taskId, RunOrigin.USER_MANUAL, agentBin, expected = expected)
                    ?: return@withLock TaskRunExecutionOutcome.Cancelled("already_running", RunAccounting())
            onClaim(claimed)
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
                    val reason = when (selection.reason) {
                    "user_agent_busy" -> TraceReason.UserBusy
                    "task_already_running", "active_background_limit" -> TraceReason.InFlight
                    "rolling_24h_budget_exhausted" -> TraceReason.BudgetExhausted
                    "background_disabled" -> TraceReason.BackgroundDisabled
                    "network_unavailable" -> TraceReason.Offline
                    "linux_unavailable" -> TraceReason.LinuxUnavailable
                    else -> null
                }
                tracing?.mark(selection.traceKind(state.settings.backgroundEnabled), attempt, reason = reason)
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
                    val zone = zoneIdProvider()
                    if (retry == null && canRunBackgroundSourceScan(state, env, now, zone) && hasReadyPermittedSource(state, now)) {
                        val canUseModel = env.canAnalyzeSnapshot && TaskSchedulePolicy.evaluateGlobalGate(state, env, now) == null
                        scanPermittedSources(background = true, allowModel = canUseModel)
                    }
                    BackgroundTickOutcome.Deferred(selection.reason, selection.blockReason)
                }

                is BackgroundEligibility.Eligible -> {
                    val zone = zoneIdProvider()
                    val task = selection.task
                    val urgentDeadline = task.deadlineAtMs != null && task.deadlineAtMs <= now + TaskSchedulePolicy.PERIODIC_INTERVAL_MS
                    if (retry == null &&
                        !urgentDeadline &&
                        canRunBackgroundSourceScan(state, env, now, zone) &&
                        hasOverduePermittedSource(state, now) &&
                        (state.pendingScanBatch != null || state.lastBackgroundTaskAtMs > state.lastBackgroundScanAtMs)
                    ) {
                        val canUseModel = env.canAnalyzeSnapshot && TaskSchedulePolicy.evaluateGlobalGate(state, env, now) == null
                        scanPermittedSources(background = true, allowModel = canUseModel)
                        return@withLock BackgroundTickOutcome.Deferred("source_scan_fairness")
                    }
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
                        val delivered = runCatching { onNotify(decision) }.isSuccess
                        if (delivered) {
                            recordNotificationSent(decision.taskId, decision.resultRevision, clock())
                        }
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
                coroutineScope {
                    val runId = claimed.runId
                    executing[runId] = coroutineContext.job
                    fun valid(): Boolean {
                        val current = store.snapshot()
                        val task = current.tasks[initialTask.taskId] ?: return false
                        return AssistantTaskLifecycle.isRunStillValid(task, claimed, current.ownerGeneration) &&
                            current.runs.any { it.runId == runId && it.isActive }
                    }
                    if (!valid()) return@coroutineScope TaskRunExecutionOutcome.Cancelled("stale_run", RunAccounting())
                    runner.run(
                        request = request,
                        isStillValid = ::valid,
                        cancelSignal = { cancelledRuns[runId] },
                    )
                }
            } catch (e: CancellationException) {
                val stopped = TaskRunExecutionOutcome.Cancelled(cancelledRuns[claimed.runId] ?: "worker_stopped", RunAccounting())
                commitRunOutcome(claimed, stopped)
                currentCoroutineContext().ensureActive()
                return stopped
            } finally {
                executing.remove(claimed.runId)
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
                                        status = when {
                                            check.verified -> TaskRunStatus.SUCCEEDED
                                            outcome.runStatus == TaskRunStatus.SUCCEEDED -> TaskRunStatus.PARTIAL
                                            else -> outcome.runStatus
                                        },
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
                        val nextPublications =
                            if (check.verified) {
                                AssistantTaskStore.upsertPublicationIntent(state, updatedTask, now)
                            } else {
                                state.publicationQueue
                            }
                        state.copy(
                            tasks = state.tasks + (updatedTask.taskId to updatedTask),
                            runs = nextRuns,
                            presentations = nextPresentations,
                            publicationQueue = nextPublications,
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
                    val safeQuote = dev.omalauncher.voice.live.safeData(ref.quote, 4096).trim()
                    if (safeQuote.isNotEmpty()) {
                        appendLine("[${src.label} / ${ref.entryId}]")
                        appendLine(safeQuote)
                    }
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

    private fun TaskRun.ref() = TraceRef(task = taskId, run = runId, version = taskRevision, owner = ownerGeneration,
        attempt = runId.takeIf { isScheduledRun })

    private fun syncUiState(result: StoreUpdateResult<*>) {
        if (result is StoreUpdateResult.Applied && result.state.runs !== uiState.runs) {
            for (run in uiState.runs) {
                if (run.isScheduledRun && run.isActive && result.state.runs.none { it.runId == run.runId && it.isActive }) {
                    cancelledRuns.remove(run.runId)
                    onScheduledStopped(run.runId)
                }
            }
        }
        if (result is StoreUpdateResult.Applied && executing.isNotEmpty()) {
            for ((id, job) in executing) {
                if (cancelledRuns.containsKey(id) && result.state.runs.none { it.runId == id && it.isActive }) job.cancel()
            }
        }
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
                    if (run.isScheduledRun && previous?.status == TaskRunStatus.CLAIMED && run.status == TaskRunStatus.RUNNING) {
                        trace.mark(TraceKind.Preparing, ref.copy(attempt = run.runId))
                    }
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
                    val reason = when {
                        run.verificationPassed && (run.isScheduledRun || run.isCallTask) -> when (run.verificationDetail) {
                            TaskBasis.ToolResult.name -> TraceReason.ToolResult
                            TaskBasis.DeliveredText.name -> TraceReason.DeliveredText
                            TaskBasis.ConfirmedAction.name -> TraceReason.ConfirmedAction
                            else -> null
                        }
                        run.verificationPassed && task?.result?.completionEvidence?.kind == CompletionEvidenceKind.ARTIFACT_VERIFIED ->
                            TraceReason.VerifiedArtifact
                        run.verificationPassed -> TraceReason.VerifiedObservation
                        run.status == TaskRunStatus.PARTIAL -> TraceReason.MissingMaterial
                        else -> null
                    }
                    trace.mark(kind, ref, reason = reason)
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

    private fun canRunBackgroundSourceScan(
        state: AssistantState,
        env: EnvironmentAvailability,
        nowMs: Long,
        zone: ZoneId,
    ): Boolean =
        state.settings.backgroundEnabled &&
            !env.userAgentBusy &&
            canInspectSources() &&
            !TaskDelivery.isQuietHours(nowMs, zone, state.settings) &&
            state.followThrough.allows("", "", nowMs, zone)

    private fun hasReadyPermittedSource(state: AssistantState, nowMs: Long): Boolean =
        state.pendingScanBatch != null ||
            state.sources.values.any { src ->
                src.enabled &&
                    src.availability != TaskSourceAvailability.REVOKED &&
                    (src.backoffUntilMs == null || nowMs >= src.backoffUntilMs)
            }

    private fun hasOverduePermittedSource(state: AssistantState, nowMs: Long): Boolean =
        state.pendingScanBatch != null ||
            state.sources.values.any { src ->
                src.enabled &&
                    src.availability != TaskSourceAvailability.REVOKED &&
                    (src.backoffUntilMs == null || nowMs >= src.backoffUntilMs) &&
                    ((state.committedSources[src.sourceId]?.lastIndexedAtMs ?: 0L) == 0L ||
                        src.lastCheckedAtMs == null ||
                        (nowMs - src.lastCheckedAtMs) >= SOURCE_SCAN_FAIRNESS_INTERVAL_MS)
            }

    companion object {
        const val VOICE_RESERVATION_TTL_MS = 120_000L
        const val BASE_SOURCE_BACKOFF_MS = 60_000L
        const val MAX_SOURCE_BACKOFF_MS = 6L * 60L * 60L * 1000L
        const val SOURCE_SCAN_FAIRNESS_INTERVAL_MS = 30L * 60L * 1000L
        private const val MAX_STAGED_RECORDS_PER_SOURCE = 128
        private val RETRY_AFTER_REGEX = Regex("""retry[_-]after[:=]\s*(\d+)""", RegexOption.IGNORE_CASE)
    }
}
