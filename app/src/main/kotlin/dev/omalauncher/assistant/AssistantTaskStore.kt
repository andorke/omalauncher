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
            val nextState =
                state.copy(
                    tasks = state.tasks - taskId,
                    runs = state.runs.filterNot { it.taskId == taskId },
                    presentations = state.presentations - taskId,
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
                )
            val affectedTaskIds = HashSet<String>()
            val nextTasks =
                state.tasks.mapValues { (taskId, task) ->
                    val referencesSource =
                        task.sourceRefs.any { it.sourceId == sourceId } || sourceId in task.scope.allowedSourceIds
                    if (!referencesSource) {
                        task
                    } else {
                        affectedTaskIds += taskId
                        val strippedRefs = task.sourceRefs.filterNot { it.sourceId == sourceId }
                        val strippedScope = task.scope.copy(allowedSourceIds = task.scope.allowedSourceIds - sourceId)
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
            val nextState =
                state.copy(
                    sources = state.sources + (sourceId to revokedSource),
                    committedSources = state.committedSources - sourceId,
                    tasks = nextTasks,
                    runs = nextRuns,
                )
            nextState to cancelledRunIds
        }

    fun upsertTaskFromBasis(
        incoming: AssistantTask,
        nowMs: Long,
    ): StoreUpdateResult<AssistantTask?> =
        update { state -> merge(state, incoming, nowMs) }

    internal fun commitScan(
        expected: AssistantState,
        updates: Map<String, TaskSource>,
        cursors: Map<String, SourceIndexEntry>,
        tasks: List<AssistantTask>,
        now: Long,
        accounting: RunAccounting? = null,
    ): StoreUpdateResult<Boolean> = update { state ->
        if (state.ownerGeneration != expected.ownerGeneration || state.followThrough.version != expected.followThrough.version ||
            accounting != null && !state.settings.backgroundEnabled ||
            updates.keys.any { state.sources[it] != expected.sources[it] || state.committedSources[it] != expected.committedSources[it] } ||
            tasks.any { state.tasks[it.taskId] != expected.tasks[it.taskId] || it.basisHash in state.suppressedBasisHashes }
        ) return@update state to false
        val next = state.copy(sources = state.sources + updates, committedSources = state.committedSources + cursors,
            totalBackgroundAccounting = accounting?.let { state.totalBackgroundAccounting + it } ?: state.totalBackgroundAccounting,
        )
        tasks.fold(next) { acc, task -> merge(acc, task, now).first } to true
    }

    private fun merge(state: AssistantState, incoming: AssistantTask, nowMs: Long): Pair<AssistantState, AssistantTask?> {
        if (incoming.basisHash in state.suppressedBasisHashes) {
            return state to null
        }
        val existing = state.tasks.values.firstOrNull { it.basisHash == incoming.basisHash }
        if (existing != null) {
            if (existing.isTerminal) {
                return state to existing
            }
            val mergedRefs = (existing.sourceRefs + incoming.sourceRefs).distinctBy { "${it.sourceId}|${it.entryId}|${it.fingerprint}" }
            val mergedConstraints = (existing.constraints + incoming.constraints).distinct()
            val updated =
                existing.copy(
                    sourceRefs = mergedRefs,
                    constraints = mergedConstraints,
                    updatedAtMs = nowMs,
                )
            return state.copy(tasks = state.tasks + (updated.taskId to updated)) to updated
        }
        val nextTasks = state.tasks + (incoming.taskId to incoming)
        val presentation =
            state.presentations[incoming.taskId]
                ?: TaskPresentation(
                    taskId = incoming.taskId,
                    resultRevision = incoming.result?.resultRevision ?: 0L,
                    nextStepFingerprint = AssistantHashing.stepFingerprint(incoming.nextStep, incoming.questionForUser, incoming.status),
                    savedAtMs = nowMs,
                )
        val nextState =
            state.copy(
                tasks = nextTasks,
                presentations = state.presentations + (incoming.taskId to presentation),
            )
        return nextState to incoming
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
            else -> error("no migration from v$from")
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
                for (entry in state.committedSources.values) put(JSONObject().put("source", entry.sourceId)
                    .put("seen", JSONArray(entry.seenFingerprints.toList())).put("file", entry.lastFileFingerprint)
                    .put("partial", entry.incompleteCoverage).put("at", entry.lastIndexedAtMs))
            })
            .put("followThrough", state.followThrough.encode())
            .put("ownerGeneration", state.ownerGeneration)
            .put("backgroundRunTimestampsMs", JSONArray().apply { state.backgroundRunTimestampsMs.forEach { put(it) } })
            .put("totalBackgroundAccounting", encodeAccounting(state.totalBackgroundAccounting))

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
            committedSources = json.optJSONArray("committedSources")?.mapObjects { obj ->
                SourceIndexEntry(obj.getString("source"), obj.getJSONArray("seen").strings().toSet(),
                    obj.optString("file").takeIf { it.isNotEmpty() }, obj.optBoolean("partial"), obj.optLong("at"))
            }.orEmpty().associateBy { it.sourceId },
            followThrough = FollowThrough.decode(json.optJSONObject("followThrough")),
            ownerGeneration = ownerGeneration,
            backgroundRunTimestampsMs = timestamps,
            totalBackgroundAccounting = accounting,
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
        const val CURRENT_VERSION = 3
        const val STATE_FILE_NAME = "state.json"
    }
}
