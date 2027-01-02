package dev.omalauncher.assistant

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.upgrade.strings
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

sealed class StoreUpdateResult<out T> {
    data class Applied<T>(
        val state: AssistantState,
        val value: T,
    ) : StoreUpdateResult<T>()

    data class ReadOnlyFutureVersion(
        val detectedVersion: Int,
        val state: AssistantState,
    ) : StoreUpdateResult<Nothing>()
}

class AssistantTaskStore(
    private val baseDir: File,
) {
    val stateFile: File = File(baseDir, STATE_FILE_NAME)

    private val lock = Any()
    private var cachedState: AssistantState? = null
    private var futureVersionDetected: Int? = null

    val isReadOnlyFutureVersion: Boolean
        get() = synchronized(lock) { ensureLoaded(); futureVersionDetected != null }

    val detectedFutureVersion: Int?
        get() = synchronized(lock) { ensureLoaded(); futureVersionDetected }

    fun load(): AssistantState =
        synchronized(lock) {
            cachedState = null
            futureVersionDetected = null
            ensureLoaded()
        }

    fun snapshot(): AssistantState = synchronized(lock) { ensureLoaded() }

    fun <T> update(block: (AssistantState) -> Pair<AssistantState, T>): StoreUpdateResult<T> =
        synchronized(lock) {
            val current = ensureLoaded()
            val future = futureVersionDetected
            if (future != null) {
                return StoreUpdateResult.ReadOnlyFutureVersion(future, current)
            }
            val (next, value) = block(current)
            if (next != current) {
                persistLocked(next)
                cachedState = next
            }
            StoreUpdateResult.Applied(next, value)
        }

    fun updateState(block: (AssistantState) -> AssistantState): StoreUpdateResult<Unit> =
        update { current -> block(current) to Unit }

    fun deleteTask(
        taskId: String,
        forgetSuppression: Boolean = false,
        deleteArtifacts: (String) -> Unit = {},
    ): StoreUpdateResult<Boolean> =
        update { state ->
            val existing = state.tasks[taskId] ?: return@update state to false
            deleteArtifacts(taskId)
            val nextSuppressed =
                if (forgetSuppression || existing.basisHash.isBlank()) {
                    state.suppressedBasisHashes
                } else {
                    state.suppressedBasisHashes + existing.basisHash
                }
            val nextAttempts =
                state.followThrough.attempts.mapNotNull { (k, a) ->
                    if (a.taskId != taskId) k to a
                    else if (a.stage == FollowAttemptStage.Unconfirmed) k to a.copy(taskId = null, topic = null)
                    else null
                }.toMap()
            val nextReservation = state.followThrough.voiceReservation?.takeUnless { it.taskId == taskId }
            val nextState =
                state.copy(
                    tasks = state.tasks - taskId,
                    runs = state.runs.filterNot { it.taskId == taskId },
                    presentations = state.presentations - taskId,
                    publicationQueue = state.publicationQueue.filterNot { it.taskId == taskId },
                    followThrough = state.followThrough.copy(voiceReservation = nextReservation, attempts = nextAttempts),
                    suppressedBasisHashes = nextSuppressed,
                )
            nextState to true
        }

    fun forgetSuppressedBasis(basisHash: String): StoreUpdateResult<Boolean> =
        update { state ->
            if (basisHash !in state.suppressedBasisHashes) {
                state to false
            } else {
                state.copy(suppressedBasisHashes = state.suppressedBasisHashes - basisHash) to true
            }
        }

    fun revokeSource(
        sourceId: String,
        nowMs: Long,
    ): StoreUpdateResult<List<String>> =
        update { state ->
            val existing = state.sources[sourceId] ?: return@update state to emptyList()
            val revokedSource =
                existing.copy(
                    enabled = false,
                    availability = TaskSourceAvailability.REVOKED,
                    revision = existing.revision + 1L,
                    contentFingerprint = null,
                    unavailableReason = "revoked",
                    events = null,
                    lastCheckedAtMs = nowMs,
                    consecutiveFailures = 0,
                    backoffUntilMs = null,
                )
            val affectedTaskIds = HashSet<String>()
            val removedCandidateIds = HashSet<String>()
            val nextTasks = LinkedHashMap<String, AssistantTask>()
            for ((taskId, task) in state.tasks) {
                val referencesSource =
                    task.sourceRefs.any { it.sourceId == sourceId } || sourceId in task.scope.allowedSourceIds
                if (!referencesSource) {
                    nextTasks[taskId] = task
                    continue
                }
                affectedTaskIds += taskId
                val strippedRefs = task.sourceRefs.filterNot { it.sourceId == sourceId }
                val strippedScope = task.scope.copy(allowedSourceIds = task.scope.allowedSourceIds - sourceId)
                if (task.status == TaskStatus.Candidate && strippedRefs.isEmpty() && strippedScope.allowedSourceIds.isEmpty()) {
                    removedCandidateIds += taskId
                    continue
                }
                nextTasks[taskId] =
                    if (task.isTerminal || task.status == TaskStatus.Paused) {
                        task.copy(
                            sourceRefs = strippedRefs,
                            scope = strippedScope,
                            revision = task.revision + 1L,
                            permissionRevision = task.permissionRevision + 1L,
                            updatedAtMs = nowMs,
                        )
                    } else {
                        task.copy(
                            sourceRefs = strippedRefs,
                            scope = strippedScope,
                            status = TaskStatus.Blocked,
                            blockReason = TaskBlockReason.SOURCE_REVOKED,
                            blockDetail = sourceId,
                            nextCheckAtMs = null,
                            revision = task.revision + 1L,
                            permissionRevision = task.permissionRevision + 1L,
                            updatedAtMs = nowMs,
                        )
                    }
            }
            val cancelledRunIds = ArrayList<String>()
            val nextRuns =
                state.runs.map { run ->
                    if (run.taskId in affectedTaskIds && run.isActive) {
                        cancelledRunIds += run.runId
                        run.copy(
                            status = TaskRunStatus.CANCELLED,
                            verificationDetail = "source_revoked:$sourceId",
                            finishedAtMs = nowMs,
                        )
                    } else {
                        run
                    }
                }
            val nextBatch =
                state.pendingScanBatch?.let { batch ->
                    val kept = batch.pages.filterNot { it.source.sourceId == sourceId }
                    if (kept.isEmpty()) null else batch.copy(pages = kept)
                }
            val nextQueue =
                state.publicationQueue.mapNotNull { intent ->
                    when {
                        intent.taskId in removedCandidateIds -> null
                        intent.taskId in affectedTaskIds && intent.status == PublicationStatus.PENDING ->
                            intent.copy(status = PublicationStatus.SUPPRESSED, summary = "", updatedAtMs = nowMs)
                        else -> intent
                    }
                }
            val nextAttempts =
                state.followThrough.attempts.mapNotNull { (k, a) ->
                    val affected = a.sourceId == sourceId || (a.taskId != null && a.taskId in affectedTaskIds)
                    if (!affected) k to a
                    else if (a.stage == FollowAttemptStage.Unconfirmed) {
                        k to a.copy(
                            sourceId = null,
                            topic = null,
                            expectedBinding = null,
                            expectedObjectId = null,
                            expectedRevision = null,
                            expectedDomain = null,
                        )
                    } else null
                }.toMap()
            val nextReservation =
                state.followThrough.voiceReservation?.takeUnless { res ->
                    res.sourceId == sourceId || (res.taskId != null && res.taskId in affectedTaskIds)
                }
            val nextState =
                state.copy(
                    sources = state.sources + (sourceId to revokedSource),
                    committedSources = state.committedSources - sourceId,
                    tasks = nextTasks,
                    runs = nextRuns,
                    presentations = state.presentations - removedCandidateIds,
                    pendingScanBatch = nextBatch,
                    publicationQueue = nextQueue,
                    followThrough = state.followThrough.copy(voiceReservation = nextReservation, attempts = nextAttempts),
                )
            nextState to cancelledRunIds
        }

    internal fun rebindSourceTarget(
        sourceId: String,
        targetChat: String?,
        targetAgentBin: String?,
        nowMs: Long,
        reference: String? = null,
        label: String? = null,
        enableIfRequested: Boolean = false,
    ): StoreUpdateResult<Triple<Boolean, List<String>, Set<String>>> =
        update { state ->
            val existing = state.sources[sourceId] ?: return@update state to Triple(false, emptyList(), emptySet())
            val cleanChat = targetChat?.trim()?.takeIf { it.isNotEmpty() }
            val cleanBin = targetAgentBin?.trim()?.takeIf { it.isNotEmpty() }
            val nextRef = reference ?: existing.reference
            val nextLabel = label ?: existing.label
            val targetChanged = existing.targetChat != cleanChat || existing.targetAgentBin != cleanBin
            val refChanged = existing.reference != nextRef
            if (!targetChanged && !refChanged && existing.label == nextLabel && (!enableIfRequested || existing.enabled)) {
                return@update state to Triple(true, emptyList(), emptySet())
            }
            val updatedSource =
                existing.copy(
                    reference = nextRef,
                    label = nextLabel,
                    enabled = existing.enabled || enableIfRequested,
                    availability =
                        if (existing.availability == TaskSourceAvailability.REVOKED && !enableIfRequested) {
                            TaskSourceAvailability.REVOKED
                        } else {
                            TaskSourceAvailability.AVAILABLE
                        },
                    targetChat = cleanChat,
                    targetAgentBin = cleanBin,
                    revision = existing.revision + 1L,
                    events = if (targetChanged || refChanged) null else existing.events,
                    contentFingerprint = if (targetChanged || refChanged) null else existing.contentFingerprint,
                    consecutiveFailures = if (targetChanged || refChanged) 0 else existing.consecutiveFailures,
                    backoffUntilMs = if (targetChanged || refChanged) null else existing.backoffUntilMs,
                    unavailableReason = if (targetChanged || refChanged) null else existing.unavailableReason,
                )
            if (!targetChanged && !refChanged) {
                return@update state.copy(sources = state.sources + (sourceId to updatedSource)) to Triple(true, emptyList(), emptySet())
            }
            val affectedTaskIds = HashSet<String>()
            val removedCandidateIds = HashSet<String>()
            val nextTasks = LinkedHashMap<String, AssistantTask>()
            for ((taskId, task) in state.tasks) {
                val referencesSource =
                    task.sourceRefs.any { it.sourceId == sourceId } || sourceId in task.scope.allowedSourceIds
                if (!referencesSource) {
                    nextTasks[taskId] = task
                    continue
                }
                affectedTaskIds += taskId
                val strippedRefs = task.sourceRefs.filterNot { it.sourceId == sourceId }
                val strippedScope = task.scope.copy(allowedSourceIds = task.scope.allowedSourceIds - sourceId)
                if (task.status == TaskStatus.Candidate && strippedRefs.isEmpty() && strippedScope.allowedSourceIds.isEmpty()) {
                    removedCandidateIds += taskId
                    continue
                }
                nextTasks[taskId] =
                    if (task.isTerminal || task.status == TaskStatus.Paused) {
                        task.copy(
                            sourceRefs = strippedRefs,
                            scope = strippedScope,
                            revision = task.revision + 1L,
                            permissionRevision = task.permissionRevision + 1L,
                            updatedAtMs = nowMs,
                        )
                    } else {
                        task.copy(
                            sourceRefs = strippedRefs,
                            scope = strippedScope,
                            status = TaskStatus.Blocked,
                            blockReason = TaskBlockReason.SOURCE_REVOKED,
                            blockDetail = "source_rebound:$sourceId",
                            nextCheckAtMs = null,
                            revision = task.revision + 1L,
                            permissionRevision = task.permissionRevision + 1L,
                            updatedAtMs = nowMs,
                        )
                    }
            }
            val cancelledRunIds = ArrayList<String>()
            val nextRuns =
                state.runs.map { run ->
                    if (run.taskId in affectedTaskIds && run.isActive) {
                        cancelledRunIds += run.runId
                        run.copy(
                            status = TaskRunStatus.CANCELLED,
                            verificationDetail = "source_rebound:$sourceId",
                            finishedAtMs = nowMs,
                        )
                    } else {
                        run
                    }
                }
            val nextBatch =
                state.pendingScanBatch?.let { batch ->
                    val kept = batch.pages.filterNot { it.source.sourceId == sourceId }
                    if (kept.isEmpty()) null else batch.copy(pages = kept)
                }
            val nextQueue =
                state.publicationQueue.mapNotNull { intent ->
                    when {
                        intent.taskId in removedCandidateIds -> null
                        intent.taskId in affectedTaskIds && intent.status == PublicationStatus.PENDING ->
                            intent.copy(status = PublicationStatus.SUPPRESSED, summary = "", updatedAtMs = nowMs)
                        else -> intent
                    }
                }
            val nextAttempts =
                state.followThrough.attempts.mapValues { (_, a) ->
                    val affected = a.sourceId == sourceId || (a.taskId != null && a.taskId in affectedTaskIds)
                    if (!affected) {
                        a
                    } else {
                        val nextStage = if (a.stage == FollowAttemptStage.InFlight) FollowAttemptStage.Unconfirmed else a.stage
                        a.copy(
                            stage = nextStage,
                            sourceId = null,
                            topic = null,
                            expectedBinding = null,
                            expectedObjectId = null,
                            expectedRevision = null,
                            expectedDomain = null,
                            updatedAtMs = nowMs,
                        )
                    }
                }
            val nextReservation =
                state.followThrough.voiceReservation?.takeUnless { res ->
                    res.sourceId == sourceId ||
                        (res.taskId != null && res.taskId in affectedTaskIds) ||
                        (existing.targetChat != null && res.chat == existing.targetChat)
                }
            val nextState =
                state.copy(
                    sources = state.sources + (sourceId to updatedSource),
                    committedSources = state.committedSources - sourceId,
                    tasks = nextTasks,
                    runs = nextRuns,
                    presentations = state.presentations - removedCandidateIds,
                    pendingScanBatch = nextBatch,
                    publicationQueue = nextQueue,
                    followThrough = state.followThrough.copy(voiceReservation = nextReservation, attempts = nextAttempts),
                )
            nextState to Triple(true, cancelledRunIds, affectedTaskIds)
        }

    fun upsertTaskFromBasis(
        incoming: AssistantTask,
        nowMs: Long,
    ): StoreUpdateResult<AssistantTask?> =
        update { state -> merge(state, incoming, nowMs) }

    internal fun stageScanBatch(
        expected: AssistantState,
        batch: PendingScanBatch,
        unavailableUpdates: Map<String, TaskSource> = emptyMap(),
    ): StoreUpdateResult<Boolean> = update { state ->
        val touchedIds = batch.pages.map { it.source.sourceId }.toSet() + unavailableUpdates.keys
        if (state.ownerGeneration != expected.ownerGeneration ||
            state.followThrough.version != expected.followThrough.version ||
            touchedIds.any { state.sources[it] != expected.sources[it] || state.committedSources[it] != expected.committedSources[it] } ||
            batch.pages.any { page ->
                val cur = state.sources[page.source.sourceId]
                cur == null || !cur.enabled || cur.availability == TaskSourceAvailability.REVOKED
            }
        ) return@update state to false
        val nextSources = if (unavailableUpdates.isEmpty()) state.sources else state.sources + unavailableUpdates
        val sanitizedPages =
            batch.pages.map { page ->
                page.copy(
                    records =
                        page.records.filter { r ->
                            dev.omalauncher.voice.live.safeReading(r.text) &&
                                dev.omalauncher.voice.live.safeData(r.text, r.text.length) == r.text.trim()
                        },
                )
            }
        state.copy(
            sources = nextSources,
            pendingScanBatch = batch.copy(pages = sanitizedPages),
        ) to true
    }

    internal fun commitScan(
        expected: AssistantState,
        updates: Map<String, TaskSource>,
        cursors: Map<String, SourceIndexEntry>,
        tasks: List<AssistantTask>,
        now: Long,
        accounting: RunAccounting? = null,
        clearPendingBatchId: String? = null,
        remainingBatch: PendingScanBatch? = null,
        updateBackgroundScanTimestamp: Boolean = false,
        reconciledAttempts: Map<String, FollowAttempt> = emptyMap(),
        reconciledHistory: List<FollowDecision> = emptyList(),
    ): StoreUpdateResult<Boolean> = update { state ->
        if (state.ownerGeneration != expected.ownerGeneration || state.followThrough.version != expected.followThrough.version ||
            accounting != null && !state.settings.backgroundEnabled ||
            updates.keys.any { state.sources[it] != expected.sources[it] || state.committedSources[it] != expected.committedSources[it] } ||
            tasks.any { state.tasks[it.taskId] != expected.tasks[it.taskId] || it.basisHash in state.suppressedBasisHashes } ||
            clearPendingBatchId != null && (state.pendingScanBatch?.batchId != clearPendingBatchId ||
                state.pendingScanBatch != expected.pendingScanBatch)
        ) return@update state to false
        val nextBatch =
            when {
                remainingBatch != null -> remainingBatch
                clearPendingBatchId != null -> null
                else -> state.pendingScanBatch
            }
        val nextFollowThrough =
            if (reconciledAttempts.isEmpty()) {
                state.followThrough
            } else {
                val mergedAttempts = state.followThrough.attempts.toMutableMap()
                for ((k, confirmed) in reconciledAttempts) {
                    if (mergedAttempts[k]?.stage == FollowAttemptStage.Unconfirmed) {
                        mergedAttempts[k] = confirmed
                    }
                }
                val mergedHistory = (state.followThrough.history + reconciledHistory).takeLast(20)
                state.followThrough.copy(attempts = mergedAttempts, history = mergedHistory)
            }
        val next = state.copy(
            sources = state.sources + updates,
            committedSources = state.committedSources + cursors,
            pendingScanBatch = nextBatch,
            followThrough = nextFollowThrough,
            totalBackgroundAccounting = accounting?.let { state.totalBackgroundAccounting + it } ?: state.totalBackgroundAccounting,
            lastBackgroundScanAtMs = if (updateBackgroundScanTimestamp) now else state.lastBackgroundScanAtMs,
        )
        tasks.fold(next) { acc, task ->
            val (mergedState, saved) = merge(acc, task, now)
            if (saved != null && saved.hasVerifiedResult && saved.result?.partial != true) {
                mergedState.copy(publicationQueue = upsertPublicationIntent(mergedState, saved, now))
            } else {
                mergedState
            }
        } to true
    }

    private fun merge(state: AssistantState, incoming: AssistantTask, nowMs: Long): Pair<AssistantState, AssistantTask?> {
        if (incoming.basisHash in state.suppressedBasisHashes) {
            return state to null
        }
        val incomingChat =
            incoming.targetChat ?: incoming.sourceRefs.firstNotNullOfOrNull { ref ->
                val src = state.sources[ref.sourceId]
                when (src?.type) {
                    TaskSourceType.FILE ->
                        src.targetChat?.takeIf { it.isNotBlank() && !src.targetAgentBin.isNullOrBlank() }
                    else ->
                        ref.entryId.substringBefore('/', "").takeIf { p -> '/' in ref.entryId && p.isNotBlank() }
                }
            }
        val incomingBin =
            incoming.targetAgentBin ?: incoming.sourceRefs.firstNotNullOfOrNull { ref ->
                val src = state.sources[ref.sourceId]
                when (src?.type) {
                    TaskSourceType.CHAT_SESSION -> src.reference.substringBefore(':').takeIf { it.isNotBlank() }
                    TaskSourceType.FILE -> src.targetAgentBin?.takeIf { it.isNotBlank() && !src.targetChat.isNullOrBlank() }
                    null -> null
                }
            }
        val normalizedIncoming =
            incoming.copy(
                targetChat = incomingChat,
                targetAgentBin = incomingBin,
            )
        val existing =
            state.tasks.values.firstOrNull { it.basisHash == normalizedIncoming.basisHash }
                ?: state.tasks.values.firstOrNull { candidate ->
                    incomingChat != null &&
                        candidate.targetChat == incomingChat &&
                        candidate.targetAgentBin == incomingBin &&
                        candidate.goal.trim().equals(normalizedIncoming.goal.trim(), ignoreCase = true) &&
                        normalizedIncoming.sourceRefs.isNotEmpty() &&
                        candidate.sourceRefs.any { prevRef ->
                            normalizedIncoming.sourceRefs.any { newRef ->
                                prevRef.quote.trim().equals(newRef.quote.trim(), ignoreCase = true) &&
                                    state.sources[prevRef.sourceId]?.type == TaskSourceType.CHAT_SESSION &&
                                    state.sources[newRef.sourceId]?.type == TaskSourceType.CHAT_SESSION
                            }
                        }
                }
        if (existing != null) {
            if (existing.isTerminal) {
                return state to existing
            }
            val mergedRefs = (existing.sourceRefs + normalizedIncoming.sourceRefs).distinctBy { "${it.sourceId}|${it.entryId}|${it.fingerprint}" }
            val mergedConstraints = (existing.constraints + normalizedIncoming.constraints).distinct()
            val mergedScope =
                existing.scope.copy(
                    allowedSourceIds = existing.scope.allowedSourceIds + normalizedIncoming.scope.allowedSourceIds,
                )
            val updated =
                existing.copy(
                    sourceRefs = mergedRefs,
                    constraints = mergedConstraints,
                    scope = mergedScope,
                    targetChat = existing.targetChat ?: normalizedIncoming.targetChat,
                    targetAgentBin = existing.targetAgentBin ?: normalizedIncoming.targetAgentBin,
                    updatedAtMs = nowMs,
                )
            return state.copy(tasks = state.tasks + (updated.taskId to updated)) to updated
        }
        val nextTasks = state.tasks + (normalizedIncoming.taskId to normalizedIncoming)
        val presentation =
            state.presentations[normalizedIncoming.taskId]
                ?: TaskPresentation(
                    taskId = normalizedIncoming.taskId,
                    resultRevision = normalizedIncoming.result?.resultRevision ?: 0L,
                    nextStepFingerprint = AssistantHashing.stepFingerprint(normalizedIncoming.nextStep, normalizedIncoming.questionForUser, normalizedIncoming.status),
                    savedAtMs = nowMs,
                )
        val nextState =
            state.copy(
                tasks = nextTasks,
                presentations = state.presentations + (normalizedIncoming.taskId to presentation),
            )
        return nextState to normalizedIncoming
    }

    private fun ensureLoaded(): AssistantState {
        cachedState?.let { return it }
        val loaded = readFromDisk()
        cachedState = loaded
        return loaded
    }

    private fun readFromDisk(): AssistantState {
        if (!stateFile.isFile) {
            futureVersionDetected = null
            return AssistantState()
        }
        val text = runCatching { stateFile.readText() }.getOrNull() ?: return AssistantState()
        if (text.isBlank()) return AssistantState()
        val rawVersion = detectRawVersion(text)
        if (rawVersion != null && rawVersion > CURRENT_VERSION) {
            futureVersionDetected = rawVersion
        } else {
            futureVersionDetected = null
        }
        val data = Versioned.read(text, CURRENT_VERSION) { from, d -> migrate(from, d) } as? JSONObject
            ?: return AssistantState()
        return parseState(data)
    }

    private fun detectRawVersion(text: String): Int? =
        runCatching {
            val root = JSONTokener(text).nextValue()
            if (root is JSONObject && root.has("v") && root.has("data")) root.getInt("v") else 0
        }.getOrNull()

    private fun migrate(
        from: Int,
        data: Any,
    ): Any =
        when (from) {
            0 -> data as? JSONObject ?: JSONObject()
            1, 2 -> data
            3 -> migrateV3ToV4(data as? JSONObject ?: JSONObject())
            4 -> data
            5 -> migrateV5ToV6(data as? JSONObject ?: JSONObject())
            else -> error("no migration from v$from")
        }

    private fun migrateV5ToV6(data: JSONObject): JSONObject {
        val tasks = data.optJSONArray("tasks") ?: return data
        val review = mutableSetOf<String>()
        for (i in 0 until tasks.length()) {
            val task = tasks.optJSONObject(i) ?: continue
            if (task.optString("status") != TaskStatus.Completed.name) continue
            val result = task.optJSONObject("result") ?: continue
            if (result.optJSONObject("completionEvidence") != null) continue
            val echo = task.optBoolean("dispatchToAgent") && result.optString("summary") == task.optString("goal") &&
                (result.optJSONArray("artifacts")?.length() ?: 0) == 0
            if (!echo && !result.optBoolean("partial")) continue
            review += task.getString("taskId")
            task.put("status", TaskStatus.Blocked.name)
                .put("blockReason", TaskBlockReason.EXECUTOR_UNVERIFIED.name)
                .put("dispatchToAgent", false).put("waitingForUnlock", false)
            task.optJSONObject("scope")?.put("allowBackground", false)
            task.remove("nextCheckAtMs")
            task.remove("scheduledAtMs")
            if (echo) task.remove("result")
        }
        for (key in listOf("publicationQueue", "presentations")) {
            val records = data.optJSONArray(key) ?: continue
            for (i in records.length() - 1 downTo 0) {
                if (records.optJSONObject(i)?.optString("taskId") in review) records.remove(i)
            }
        }
        return data
    }

    private fun migrateV3ToV4(data: JSONObject): JSONObject {
        val ambiguousIds = HashSet<String>()
        val sources = data.optJSONArray("sources")
        if (sources != null) {
            for (i in 0 until sources.length()) {
                val src = sources.optJSONObject(i) ?: continue
                val type = src.optString("type")
                val ref = src.optString("reference")
                if (type == TaskSourceType.CHAT_SESSION.name && ref.substringAfter(':', "").isBlank()) {
                    val id = src.optString("sourceId")
                    if (id.isNotBlank()) ambiguousIds += id
                    val wasEnabled = src.optBoolean("enabled", false)
                    src.put("enabled", false)
                    src.put("availability", TaskSourceAvailability.UNAVAILABLE.name)
                    src.put("incompleteCoverage", true)
                    src.put("unavailableReason", LEGACY_AMBIGUOUS_CHAT_REASON)
                    src.put("contentFingerprint", JSONObject.NULL)
                    src.put("events", JSONObject.NULL)
                    if (wasEnabled) {
                        src.put("revision", src.optLong("revision", 1L) + 1L)
                    }
                }
            }
        }
        if (ambiguousIds.isNotEmpty()) {
            val committed = data.optJSONArray("committedSources")
            if (committed != null) {
                for (i in 0 until committed.length()) {
                    val entry = committed.optJSONObject(i) ?: continue
                    if (entry.optString("source") in ambiguousIds) {
                        entry.put("partial", true)
                    }
                }
            }
        }
        return data
    }

    private fun persistLocked(state: AssistantState) {
        if (!baseDir.exists()) baseDir.mkdirs()
        Versioned.writeFile(stateFile, CURRENT_VERSION, encodeState(state))
    }

    private fun encodeState(state: AssistantState): JSONObject =
        JSONObject()
            .put("sources", JSONArray().apply { state.sources.values.sortedBy { it.sourceId }.forEach { put(encodeSource(it)) } })
            .put("tasks", JSONArray().apply { state.tasks.values.sortedBy { it.createdAtMs }.forEach { put(encodeTask(it)) } })
            .put("runs", JSONArray().apply { state.runs.forEach { put(encodeRun(it)) } })
            .put("presentations", JSONArray().apply { state.presentations.values.sortedBy { it.taskId }.forEach { put(encodePresentation(it)) } })
            .put("suppressedBasisHashes", JSONArray(state.suppressedBasisHashes.sorted()))
            .put("settings", encodeSettings(state.settings))
            .put("committedSources", JSONArray().apply {
                for (entry in state.committedSources.values) put(encodeSourceIndexEntry(entry))
            })
            .put("followThrough", state.followThrough.encode())
            .put("ownerGeneration", state.ownerGeneration)
            .put("backgroundRunTimestampsMs", JSONArray().apply { state.backgroundRunTimestampsMs.forEach { put(it) } })
            .put("totalBackgroundAccounting", encodeAccounting(state.totalBackgroundAccounting))
            .put("lastBackgroundScanAtMs", state.lastBackgroundScanAtMs)
            .put("lastBackgroundTaskAtMs", state.lastBackgroundTaskAtMs)
            .apply {
                state.pendingScanBatch?.let { put("pendingScanBatch", encodePendingScanBatch(it)) }
                if (state.publicationQueue.isNotEmpty()) {
                    put("publicationQueue", JSONArray().apply {
                        state.publicationQueue.forEach { put(encodePublicationIntent(it)) }
                    })
                }
            }

    private fun parseState(json: JSONObject): AssistantState {
        val sources =
            json.optJSONArray("sources")
                ?.mapObjects(::parseSource)
                .orEmpty()
                .associateBy { it.sourceId }
        val tasks =
            json.optJSONArray("tasks")
                ?.mapObjects(::parseTask)
                .orEmpty()
                .associateBy { it.taskId }
        val runs = json.optJSONArray("runs")?.mapObjects(::parseRun).orEmpty()
        val presentations =
            json.optJSONArray("presentations")
                ?.mapObjects(::parsePresentation)
                .orEmpty()
                .associateBy { it.taskId }
        val suppressed =
            runCatching { json.optJSONArray("suppressedBasisHashes")?.strings()?.toSet() }.getOrNull().orEmpty()
        val settings = json.optJSONObject("settings")?.let(::parseSettings) ?: AssistantSettings()
        val ownerGeneration = json.optLong("ownerGeneration", 1L).coerceAtLeast(1L)
        val timestamps =
            json.optJSONArray("backgroundRunTimestampsMs")?.let { arr ->
                (0 until arr.length()).mapNotNull { i -> runCatching { arr.getLong(i) }.getOrNull() }
            }.orEmpty()
        val accounting = json.optJSONObject("totalBackgroundAccounting")?.let(::parseAccounting) ?: RunAccounting()
        return AssistantState(
            sources = sources,
            tasks = tasks,
            runs = runs,
            presentations = presentations,
            suppressedBasisHashes = suppressed,
            settings = settings,
            committedSources = json.optJSONArray("committedSources")?.mapObjects(::parseSourceIndexEntry)
                .orEmpty().associateBy { it.sourceId },
            followThrough = FollowThrough.decode(json.optJSONObject("followThrough")),
            ownerGeneration = ownerGeneration,
            backgroundRunTimestampsMs = timestamps,
            totalBackgroundAccounting = accounting,
            pendingScanBatch = json.optJSONObject("pendingScanBatch")?.let(::parsePendingScanBatch),
            publicationQueue = json.optJSONArray("publicationQueue")?.mapObjects(::parsePublicationIntent).orEmpty(),
            lastBackgroundScanAtMs = json.optLong("lastBackgroundScanAtMs", 0L),
            lastBackgroundTaskAtMs = json.optLong("lastBackgroundTaskAtMs", 0L),
        )
    }

    private fun encodeSourceIndexEntry(entry: SourceIndexEntry): JSONObject =
        JSONObject()
            .put("source", entry.sourceId)
            .put("seen", JSONArray(entry.seenFingerprints.toList()))
            .put("file", entry.lastFileFingerprint)
            .put("partial", entry.incompleteCoverage)
            .put("at", entry.lastIndexedAtMs)

    private fun parseSourceIndexEntry(obj: JSONObject): SourceIndexEntry? {
        val id = obj.optString("source").takeIf { it.isNotBlank() } ?: return null
        val seen = runCatching { obj.optJSONArray("seen")?.strings()?.toSet() }.getOrNull().orEmpty()
        return SourceIndexEntry(
            sourceId = id,
            seenFingerprints = seen,
            lastFileFingerprint = obj.optNullableString("file")?.takeIf { it.isNotEmpty() },
            incompleteCoverage = obj.optBoolean("partial", false),
            lastIndexedAtMs = obj.optLong("at", 0L),
        )
    }

    private fun encodeSourceRecord(r: SourceRecord): JSONObject =
        JSONObject()
            .put("sourceId", r.sourceId)
            .put("entryId", r.entryId)
            .put("role", r.role)
            .put("text", r.text)
            .put("observedAtMs", r.observedAtMs)
            .put("fingerprint", r.fingerprint)
            .apply {
                r.conversationId?.let { put("conversationId", it) }
                if (r.callTaskIds.isNotEmpty()) put("callTaskIds", JSONArray(r.callTaskIds))
                if (r.callTaskOutcomes.isNotEmpty()) put("callTaskOutcomes", JSONObject(r.callTaskOutcomes))
                if (r.activeTurn) put("activeTurn", true)
                if (r.pendingQueueCount > 0) put("pendingQueueCount", r.pendingQueueCount)
            }

    private fun parseSourceRecord(o: JSONObject): SourceRecord? {
        val sourceId = o.optString("sourceId").takeIf { it.isNotBlank() } ?: return null
        val entryId = o.optString("entryId").takeIf { it.isNotBlank() } ?: return null
        val fp = o.optString("fingerprint").takeIf { it.isNotBlank() } ?: return null
        val callTaskIds = runCatching { o.optJSONArray("callTaskIds")?.strings() }.getOrNull().orEmpty()
        val callTaskOutcomes =
            o.optJSONObject("callTaskOutcomes")?.let { obj ->
                obj.keys().asSequence().associateWith { k -> obj.optString(k) }.filterValues { it.isNotBlank() }
            }.orEmpty()
        return SourceRecord(
            sourceId = sourceId,
            entryId = entryId,
            role = o.optString("role", ""),
            text = o.optString("text", ""),
            observedAtMs = o.optLong("observedAtMs", 0L),
            fingerprint = fp,
            conversationId = o.optNullableString("conversationId"),
            callTaskIds = callTaskIds,
            callTaskOutcomes = callTaskOutcomes,
            activeTurn = o.optBoolean("activeTurn", false),
            pendingQueueCount = o.optInt("pendingQueueCount", 0).coerceAtLeast(0),
        )
    }

    private fun encodePendingScanBatch(batch: PendingScanBatch): JSONObject =
        JSONObject()
            .put("batchId", batch.batchId)
            .put("ownerGeneration", batch.ownerGeneration)
            .put("followThroughVersion", batch.followThroughVersion)
            .put("background", batch.background)
            .put("createdAtMs", batch.createdAtMs)
            .put("pages", JSONArray().apply {
                for (p in batch.pages) {
                    put(
                        JSONObject()
                            .put("source", encodeSource(p.source))
                            .put("priorCursor", p.priorCursor?.let(::encodeSourceIndexEntry))
                            .put("nextCursor", encodeSourceIndexEntry(p.nextCursor))
                            .put("records", JSONArray().apply { p.records.forEach { put(encodeSourceRecord(it)) } })
                            .put("cursorExpired", p.cursorExpired)
                            .put("hasTailOverflow", p.hasTailOverflow),
                    )
                }
            })

    private fun parsePendingScanBatch(o: JSONObject): PendingScanBatch? {
        val batchId = o.optString("batchId").takeIf { it.isNotBlank() } ?: return null
        val pages =
            o.optJSONArray("pages")?.mapObjects { p ->
                val src = p.optJSONObject("source")?.let(::parseSource) ?: return@mapObjects null
                val nextCursor = p.optJSONObject("nextCursor")?.let(::parseSourceIndexEntry) ?: return@mapObjects null
                val priorCursor = p.optJSONObject("priorCursor")?.let(::parseSourceIndexEntry)
                val records = p.optJSONArray("records")?.mapObjects(::parseSourceRecord).orEmpty()
                StagedSourcePage(
                    source = src,
                    priorCursor = priorCursor,
                    nextCursor = nextCursor,
                    records = records,
                    cursorExpired = p.optBoolean("cursorExpired", false),
                    hasTailOverflow = p.optBoolean("hasTailOverflow", false),
                )
            }.orEmpty()
        if (pages.isEmpty()) return null
        return PendingScanBatch(
            batchId = batchId,
            ownerGeneration = o.optLong("ownerGeneration", 1L),
            followThroughVersion = o.optLong("followThroughVersion", 0L),
            background = o.optBoolean("background", false),
            createdAtMs = o.optLong("createdAtMs", 0L),
            pages = pages,
        )
    }

    private fun encodePublicationIntent(p: PublicationIntent): JSONObject =
        JSONObject()
            .put("publicationKey", p.publicationKey)
            .put("taskId", p.taskId)
            .put("resultRevision", p.resultRevision)
            .put("targetChat", p.targetChat)
            .put("targetAgentBin", p.targetAgentBin)
            .put("summary", p.summary)
            .put("status", p.status.name)
            .put("createdAtMs", p.createdAtMs)
            .put("updatedAtMs", p.updatedAtMs)
            .put("receiptId", p.receiptId)

    private fun parsePublicationIntent(o: JSONObject): PublicationIntent? {
        val key = o.optString("publicationKey").takeIf { it.isNotBlank() } ?: return null
        val taskId = o.optString("taskId").takeIf { it.isNotBlank() } ?: return null
        val status = enumOrNull<PublicationStatus>(o.optString("status")) ?: PublicationStatus.PENDING
        return PublicationIntent(
            publicationKey = key,
            taskId = taskId,
            resultRevision = o.optLong("resultRevision", 1L),
            targetChat = o.optNullableString("targetChat"),
            targetAgentBin = o.optNullableString("targetAgentBin"),
            summary = o.optString("summary", ""),
            status = status,
            createdAtMs = o.optLong("createdAtMs", 0L),
            updatedAtMs = o.optLong("updatedAtMs", 0L),
            receiptId = o.optNullableString("receiptId"),
        )
    }

    private fun encodeSource(source: TaskSource): JSONObject =
        JSONObject()
            .put("sourceId", source.sourceId)
            .put("type", source.type.name)
            .put("enabled", source.enabled)
            .put("revision", source.revision)
            .put("reference", source.reference)
            .put("label", source.label)
            .put("availability", source.availability.name)
            .put("incompleteCoverage", source.incompleteCoverage)
            .put("contentFingerprint", source.contentFingerprint)
            .put("lastCheckedAtMs", source.lastCheckedAtMs)
            .put("unavailableReason", source.unavailableReason)
            .put("events", source.events?.encode())
            .put("targetChat", source.targetChat)
            .put("targetAgentBin", source.targetAgentBin)
            .put("lastSuccessAtMs", source.lastSuccessAtMs)
            .put("consecutiveFailures", source.consecutiveFailures)
            .put("backoffUntilMs", source.backoffUntilMs)

    private fun parseSource(o: JSONObject): TaskSource? {
        val id = o.optString("sourceId").takeIf { it.isNotBlank() } ?: return null
        val type = enumOrNull<TaskSourceType>(o.optString("type")) ?: return null
        val ref = o.optString("reference").takeIf { it.isNotBlank() } ?: return null
        return TaskSource(
            sourceId = id,
            type = type,
            enabled = o.optBoolean("enabled", false),
            revision = o.optLong("revision", 1L),
            reference = ref,
            label = o.optString("label", ref),
            availability = enumOrNull<TaskSourceAvailability>(o.optString("availability")) ?: TaskSourceAvailability.AVAILABLE,
            incompleteCoverage = o.optBoolean("incompleteCoverage", false),
            contentFingerprint = o.optNullableString("contentFingerprint"),
            lastCheckedAtMs = o.optNullableLong("lastCheckedAtMs"),
            unavailableReason = o.optNullableString("unavailableReason"),
            events = o.optJSONObject("events")?.let(EvidencePage::restore),
            targetChat = o.optNullableString("targetChat"),
            targetAgentBin = o.optNullableString("targetAgentBin"),
            lastSuccessAtMs = o.optNullableLong("lastSuccessAtMs"),
            consecutiveFailures = o.optInt("consecutiveFailures", 0).coerceAtLeast(0),
            backoffUntilMs = o.optNullableLong("backoffUntilMs"),
        )
    }

    private fun encodeSourceRef(ref: TaskSourceRef): JSONObject =
        JSONObject()
            .put("sourceId", ref.sourceId)
            .put("entryId", ref.entryId)
            .put("quote", ref.quote)
            .put("observedAtMs", ref.observedAtMs)
            .put("fingerprint", ref.fingerprint)

    private fun parseSourceRef(o: JSONObject): TaskSourceRef? {
        val sourceId = o.optString("sourceId").takeIf { it.isNotBlank() } ?: return null
        val entryId = o.optString("entryId").takeIf { it.isNotBlank() } ?: return null
        return TaskSourceRef(
            sourceId = sourceId,
            entryId = entryId,
            quote = o.optString("quote", ""),
            observedAtMs = o.optLong("observedAtMs", 0L),
            fingerprint = o.optString("fingerprint", ""),
        )
    }

    private fun encodeCriterion(c: CompletionCriterion): JSONObject =
        JSONObject()
            .put("kind", c.kind.name)
            .put("description", c.description)
            .put("requiredKeywords", JSONArray(c.requiredKeywords))
            .put("requiredArtifactKinds", JSONArray(c.requiredArtifactKinds.map { it.name }))

    private fun parseCriterion(o: JSONObject): CompletionCriterion {
        val kind = enumOrNull<CompletionCriterionKind>(o.optString("kind")) ?: CompletionCriterionKind.USER_CONFIRMATION
        val keywords = runCatching { o.optJSONArray("requiredKeywords")?.strings() }.getOrNull().orEmpty()
        val artifactKinds =
            runCatching { o.optJSONArray("requiredArtifactKinds")?.strings() }
                .getOrNull()
                .orEmpty()
                .mapNotNull { enumOrNull<ArtifactKind>(it) }
        return CompletionCriterion(
            kind = kind,
            description = o.optString("description", ""),
            requiredKeywords = keywords,
            requiredArtifactKinds = artifactKinds,
        )
    }

    private fun encodeEvidence(e: CompletionEvidence): JSONObject =
        JSONObject()
            .put("kind", e.kind.name)
            .put("summary", e.summary)
            .put("artifactId", e.artifactId)
            .put("verifiedAtMs", e.verifiedAtMs)

    private fun parseEvidence(o: JSONObject): CompletionEvidence? {
        val kind = enumOrNull<CompletionEvidenceKind>(o.optString("kind")) ?: return null
        return CompletionEvidence(
            kind = kind,
            summary = o.optString("summary", ""),
            artifactId = o.optNullableString("artifactId"),
            verifiedAtMs = o.optLong("verifiedAtMs", 0L),
        )
    }

    private fun encodeArtifact(a: TaskArtifactRef): JSONObject =
        JSONObject()
            .put("artifactId", a.artifactId)
            .put("runId", a.runId)
            .put("relativePath", a.relativePath)
            .put("mimeType", a.mimeType)
            .put("kind", a.kind.name)
            .put("sizeBytes", a.sizeBytes)
            .put("sha256", a.sha256)
            .put("createdAtMs", a.createdAtMs)
            .put("isPartial", a.isPartial)

    private fun parseArtifact(o: JSONObject): TaskArtifactRef? {
        val id = o.optString("artifactId").takeIf { it.isNotBlank() } ?: return null
        val path = o.optString("relativePath").takeIf { it.isNotBlank() } ?: return null
        val kind = enumOrNull<ArtifactKind>(o.optString("kind")) ?: return null
        return TaskArtifactRef(
            artifactId = id,
            runId = o.optString("runId", ""),
            relativePath = path,
            mimeType = o.optString("mimeType", kind.mimeType),
            kind = kind,
            sizeBytes = o.optLong("sizeBytes", 0L),
            sha256 = o.optString("sha256", ""),
            createdAtMs = o.optLong("createdAtMs", 0L),
            isPartial = o.optBoolean("isPartial", false),
        )
    }

    private fun encodeResult(r: TaskResult): JSONObject =
        JSONObject()
            .put("resultRevision", r.resultRevision)
            .put("summary", r.summary)
            .put("artifacts", JSONArray().apply { r.artifacts.forEach { put(encodeArtifact(it)) } })
            .put("completionEvidence", r.completionEvidence?.let(::encodeEvidence))
            .put("missingCriteria", JSONArray(r.missingCriteria))
            .put("producedAtMs", r.producedAtMs)
            .put("partial", r.partial)

    private fun parseResult(o: JSONObject): TaskResult =
        TaskResult(
            resultRevision = o.optLong("resultRevision", 1L),
            summary = o.optString("summary", ""),
            artifacts = o.optJSONArray("artifacts")?.mapObjects(::parseArtifact).orEmpty(),
            completionEvidence = o.optJSONObject("completionEvidence")?.let(::parseEvidence),
            missingCriteria = runCatching { o.optJSONArray("missingCriteria")?.strings() }.getOrNull().orEmpty(),
            producedAtMs = o.optLong("producedAtMs", 0L),
            partial = o.optBoolean("partial", false),
        )

    private fun encodeScope(s: TaskScope): JSONObject =
        JSONObject()
            .put("allowedSourceIds", JSONArray(s.allowedSourceIds.sorted()))
            .put("allowWebResearch", s.allowWebResearch)
            .put("allowDraftCreation", s.allowDraftCreation)
            .put("allowBackground", s.allowBackground)

    private fun parseScope(o: JSONObject): TaskScope =
        TaskScope(
            allowedSourceIds = runCatching { o.optJSONArray("allowedSourceIds")?.strings()?.toSet() }.getOrNull().orEmpty(),
            allowWebResearch = o.optBoolean("allowWebResearch", false),
            allowDraftCreation = o.optBoolean("allowDraftCreation", true),
            allowBackground = o.optBoolean("allowBackground", false),
        )

    private fun encodeTask(t: AssistantTask): JSONObject =
        JSONObject()
            .put("taskId", t.taskId)
            .put("revision", t.revision)
            .put("conditionRevision", t.conditionRevision)
            .put("permissionRevision", t.permissionRevision)
            .put("origin", t.origin.name)
            .put("basisHash", t.basisHash)
            .put("sourceRefs", JSONArray().apply { t.sourceRefs.forEach { put(encodeSourceRef(it)) } })
            .put("title", t.title)
            .put("goal", t.goal)
            .put("constraints", JSONArray(t.constraints))
            .put("criterion", encodeCriterion(t.criterion))
            .put("nextStep", t.nextStep)
            .put("questionForUser", t.questionForUser)
            .put("status", t.status.name)
            .put("blockReason", t.blockReason.name)
            .put("blockDetail", t.blockDetail)
            .put("nextCheckAtMs", t.nextCheckAtMs)
            .put("deadlineAtMs", t.deadlineAtMs)
            .put("scheduledAtMs", t.scheduledAtMs)
            .put("oneShot", t.oneShot)
            .put("dispatchToAgent", t.dispatchToAgent)
            .put("requiresDevice", t.requiresDevice)
            .put("targetAgentBin", t.targetAgentBin)
            .put("waitingForUnlock", t.waitingForUnlock)
            .put("noProgressCount", t.noProgressCount)
            .put("transientErrorCount", t.transientErrorCount)
            .put("scope", encodeScope(t.scope))
            .put("result", t.result?.let(::encodeResult))
            .put("createdAtMs", t.createdAtMs)
            .put("updatedAtMs", t.updatedAtMs)
            .put("targetChat", t.targetChat)
            .put("retryOf", t.retryOf)
            .put("verificationOf", t.verificationOf)

    private fun parseTask(o: JSONObject): AssistantTask? {
        val taskId = o.optString("taskId").takeIf { it.isNotBlank() } ?: return null
        val status = enumOrNull<TaskStatus>(o.optString("status")) ?: return null
        val goal = o.optString("goal").takeIf { it.isNotBlank() } ?: return null
        return AssistantTask(
            taskId = taskId,
            revision = o.optLong("revision", 1L),
            conditionRevision = o.optLong("conditionRevision", 1L),
            permissionRevision = o.optLong("permissionRevision", 1L),
            origin = enumOrNull<TaskLifecycleOrigin>(o.optString("origin")) ?: TaskLifecycleOrigin.INFERRED_CANDIDATE,
            basisHash = o.optString("basisHash", AssistantHashing.sha256Hex(taskId)),
            sourceRefs = o.optJSONArray("sourceRefs")?.mapObjects(::parseSourceRef).orEmpty(),
            title = o.optString("title", goal.take(64)),
            goal = goal,
            constraints = runCatching { o.optJSONArray("constraints")?.strings() }.getOrNull().orEmpty(),
            criterion = o.optJSONObject("criterion")?.let(::parseCriterion) ?: CompletionCriterion(CompletionCriterionKind.USER_CONFIRMATION, ""),
            nextStep = o.optString("nextStep", ""),
            questionForUser = o.optNullableString("questionForUser"),
            status = status,
            blockReason = enumOrNull<TaskBlockReason>(o.optString("blockReason")) ?: TaskBlockReason.NONE,
            blockDetail = o.optNullableString("blockDetail"),
            nextCheckAtMs = o.optNullableLong("nextCheckAtMs"),
            deadlineAtMs = o.optNullableLong("deadlineAtMs"),
            scheduledAtMs = o.optNullableLong("scheduledAtMs"),
            oneShot = o.optBoolean("oneShot", false),
            dispatchToAgent = o.optBoolean("dispatchToAgent", false),
            requiresDevice = o.optBoolean("requiresDevice", false),
            targetAgentBin = o.optNullableString("targetAgentBin"),
            waitingForUnlock = o.optBoolean("waitingForUnlock", false),
            noProgressCount = o.optInt("noProgressCount", 0),
            transientErrorCount = o.optInt("transientErrorCount", 0),
            scope = o.optJSONObject("scope")?.let(::parseScope) ?: TaskScope(),
            result = o.optJSONObject("result")?.let(::parseResult),
            createdAtMs = o.optLong("createdAtMs", 0L),
            updatedAtMs = o.optLong("updatedAtMs", 0L),
            retryOf = o.optNullableString("retryOf"),
            verificationOf = o.optNullableString("verificationOf"),
            targetChat = o.optNullableString("targetChat"),
        )
    }

    private fun encodeBudget(b: RunBudget): JSONObject =
        JSONObject()
            .put("maxDurationMs", b.maxDurationMs)
            .put("maxOperations", b.maxOperations)
            .put("maxContextBytes", b.maxContextBytes)
            .put("maxOutputBytes", b.maxOutputBytes)
            .put("maxArtifactBytes", b.maxArtifactBytes)

    private fun parseBudget(o: JSONObject): RunBudget =
        RunBudget(
            maxDurationMs = o.optLong("maxDurationMs", RunBudget.DEFAULT_MAX_DURATION_MS),
            maxOperations = o.optInt("maxOperations", RunBudget.DEFAULT_MAX_OPERATIONS),
            maxContextBytes = o.optInt("maxContextBytes", RunBudget.DEFAULT_MAX_CONTEXT_BYTES),
            maxOutputBytes = o.optInt("maxOutputBytes", RunBudget.DEFAULT_MAX_OUTPUT_BYTES),
            maxArtifactBytes = o.optInt("maxArtifactBytes", RunBudget.DEFAULT_MAX_ARTIFACT_BYTES),
        )

    private fun encodeAccounting(a: RunAccounting): JSONObject =
        JSONObject()
            .put("elapsedMs", a.elapsedMs)
            .put("operationsUsed", a.operationsUsed)
            .put("contextBytes", a.contextBytes)
            .put("outputBytes", a.outputBytes)
            .put("providerInputTokens", a.providerInputTokens)
            .put("providerOutputTokens", a.providerOutputTokens)
            .put("providerCostUsd", a.providerCostUsd)

    private fun parseAccounting(o: JSONObject): RunAccounting =
        RunAccounting(
            elapsedMs = o.optLong("elapsedMs", 0L),
            operationsUsed = o.optInt("operationsUsed", 0),
            contextBytes = o.optInt("contextBytes", 0),
            outputBytes = o.optInt("outputBytes", 0),
            providerInputTokens = o.optNullableLong("providerInputTokens"),
            providerOutputTokens = o.optNullableLong("providerOutputTokens"),
            providerCostUsd = o.optNullableDouble("providerCostUsd"),
        )

    private fun encodeRun(r: TaskRun): JSONObject =
        JSONObject()
            .put("runId", r.runId)
            .put("taskId", r.taskId)
            .put("origin", r.origin.name)
            .put("taskRevision", r.taskRevision)
            .put("conditionRevision", r.conditionRevision)
            .put("permissionRevision", r.permissionRevision)
            .put("ownerGeneration", r.ownerGeneration)
            .put("agentBin", r.agentBin)
            .put("status", r.status.name)
            .put("budget", encodeBudget(r.budget))
            .put("accounting", encodeAccounting(r.accounting))
            .put("verificationPassed", r.verificationPassed)
            .put("verificationDetail", r.verificationDetail)
            .put("artifactIds", JSONArray(r.artifactIds))
            .put("startedAtMs", r.startedAtMs)
            .put("finishedAtMs", r.finishedAtMs)
            .apply {
                if (r.isCallTask && r.decisions.isNotEmpty()) put("decisions", JSONArray(r.decisions.map {
                    JSONObject().put("key", it.key).put("subject", it.subject).put("choice", it.choice)
                        .put("stage", it.stage.name).put("evidence", it.evidence)
                }))
            }

    private fun parseRun(o: JSONObject): TaskRun? {
        val runId = o.optString("runId").takeIf { it.isNotBlank() } ?: return null
        val taskId = o.optString("taskId").takeIf { it.isNotBlank() } ?: return null
        val status = enumOrNull<TaskRunStatus>(o.optString("status")) ?: return null
        return TaskRun(
            runId = runId,
            taskId = taskId,
            origin = enumOrNull<RunOrigin>(o.optString("origin")) ?: RunOrigin.USER_MANUAL,
            taskRevision = o.optLong("taskRevision", 1L),
            conditionRevision = o.optLong("conditionRevision", 1L),
            permissionRevision = o.optLong("permissionRevision", 1L),
            ownerGeneration = o.optLong("ownerGeneration", 1L),
            agentBin = o.optNullableString("agentBin"),
            status = status,
            budget = o.optJSONObject("budget")?.let(::parseBudget) ?: RunBudget(),
            accounting = o.optJSONObject("accounting")?.let(::parseAccounting) ?: RunAccounting(),
            verificationPassed = o.optBoolean("verificationPassed", false),
            verificationDetail = o.optNullableString("verificationDetail"),
            artifactIds = runCatching { o.optJSONArray("artifactIds")?.strings() }.getOrNull().orEmpty(),
            startedAtMs = o.optLong("startedAtMs", 0L),
            finishedAtMs = o.optNullableLong("finishedAtMs"),
            decisions = if (runId != "voice-$taskId") emptyList() else o.optJSONArray("decisions")?.mapObjects {
                TaskDecision(it.getString("key"), it.getString("subject"), it.getString("choice"),
                    enumOrNull<DecisionStage>(it.optString("stage")) ?: DecisionStage.Unconfirmed, it.optNullableString("evidence"))
            }.orEmpty(),
        )
    }

    private fun encodePresentation(p: TaskPresentation): JSONObject =
        JSONObject()
            .put("taskId", p.taskId)
            .put("resultRevision", p.resultRevision)
            .put("nextStepFingerprint", p.nextStepFingerprint)
            .put("seen", p.seen)
            .put("hidden", p.hidden)
            .put("hiddenForResultRevision", p.hiddenForResultRevision)
            .put("hiddenForNextStep", p.hiddenForNextStep)
            .put("snoozedUntilMs", p.snoozedUntilMs)
            .put("notifiedResultRevision", p.notifiedResultRevision)
            .put("notifiedAtMs", p.notifiedAtMs)
            .put("savedAtMs", p.savedAtMs)

    private fun parsePresentation(o: JSONObject): TaskPresentation? {
        val taskId = o.optString("taskId").takeIf { it.isNotBlank() } ?: return null
        return TaskPresentation(
            taskId = taskId,
            resultRevision = o.optLong("resultRevision", 0L),
            nextStepFingerprint = o.optString("nextStepFingerprint", ""),
            seen = o.optBoolean("seen", false),
            hidden = o.optBoolean("hidden", false),
            hiddenForResultRevision = o.optNullableLong("hiddenForResultRevision"),
            hiddenForNextStep = o.optNullableString("hiddenForNextStep"),
            snoozedUntilMs = o.optNullableLong("snoozedUntilMs"),
            notifiedResultRevision = o.optNullableLong("notifiedResultRevision"),
            notifiedAtMs = o.optNullableLong("notifiedAtMs"),
            savedAtMs = o.optNullableLong("savedAtMs"),
        )
    }

    private fun encodeSettings(s: AssistantSettings): JSONObject =
        JSONObject()
            .put("backgroundEnabled", s.backgroundEnabled)
            .put("notificationsEnabled", s.notificationsEnabled)
            .put("quietStartHour", s.quietStartHour)
            .put("quietEndHour", s.quietEndHour)

    private fun parseSettings(o: JSONObject): AssistantSettings =
        AssistantSettings(
            backgroundEnabled = o.optBoolean("backgroundEnabled", false),
            notificationsEnabled = o.optBoolean("notificationsEnabled", false),
            quietStartHour = o.optInt("quietStartHour", 22).coerceIn(0, 23),
            quietEndHour = o.optInt("quietEndHour", 9).coerceIn(0, 23),
        )

    private inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? =
        if (name.isNullOrBlank()) null else runCatching { enumValueOf<E>(name) }.getOrNull()

    private fun JSONObject.optNullableString(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key)

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (!has(key) || isNull(key)) null else runCatching { getLong(key) }.getOrNull()

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (!has(key) || isNull(key)) null else runCatching { getDouble(key) }.getOrNull()

    companion object {
        const val CURRENT_VERSION = 6
        const val STATE_FILE_NAME = "state.json"
        const val LEGACY_AMBIGUOUS_CHAT_REASON = "legacy_chat_scope_ambiguous"
        private const val MAX_PUBLICATION_QUEUE = 256

        internal fun upsertPublicationIntent(
            state: AssistantState,
            task: AssistantTask,
            nowMs: Long,
        ): List<PublicationIntent> {
            val result = task.result ?: return state.publicationQueue
            if (!task.hasVerifiedResult || result.partial) return state.publicationQueue
            val key = "pub:${task.taskId}:r${result.resultRevision}"
            if (state.publicationQueue.any { it.publicationKey == key }) return state.publicationQueue
            val targetChat =
                task.targetChat ?: task.sourceRefs.firstNotNullOfOrNull { ref ->
                    val src = state.sources[ref.sourceId]
                    when (src?.type) {
                        TaskSourceType.FILE ->
                            src.targetChat?.takeIf { it.isNotBlank() && !src.targetAgentBin.isNullOrBlank() }
                        else ->
                            ref.entryId.substringBefore('/', "").takeIf { '/' in ref.entryId && it.isNotBlank() }
                    }
                }
            val targetBin =
                task.targetAgentBin ?: task.sourceRefs.firstNotNullOfOrNull { ref ->
                    val src = state.sources[ref.sourceId]
                    when (src?.type) {
                        TaskSourceType.CHAT_SESSION -> src.reference.substringBefore(':').takeIf { it.isNotBlank() }
                        TaskSourceType.FILE -> src.targetAgentBin?.takeIf { it.isNotBlank() && !src.targetChat.isNullOrBlank() }
                        null -> null
                    }
                }
            val intent =
                PublicationIntent(
                    publicationKey = key,
                    taskId = task.taskId,
                    resultRevision = result.resultRevision,
                    targetChat = targetChat,
                    targetAgentBin = targetBin,
                    summary = result.summary,
                    status = PublicationStatus.PENDING,
                    createdAtMs = nowMs,
                    updatedAtMs = nowMs,
                )
            val combined = state.publicationQueue + intent
            if (combined.size <= MAX_PUBLICATION_QUEUE) return combined
            val pending = combined.filter { it.status == PublicationStatus.PENDING }
            val settled = combined.filterNot { it.status == PublicationStatus.PENDING }
            return (settled.takeLast((MAX_PUBLICATION_QUEUE - pending.size).coerceAtLeast(0)) + pending)
                .takeLast(MAX_PUBLICATION_QUEUE)
        }
    }
}
