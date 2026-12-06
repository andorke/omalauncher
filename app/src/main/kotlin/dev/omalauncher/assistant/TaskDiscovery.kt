package dev.omalauncher.assistant

import org.json.JSONArray
import org.json.JSONObject

enum class DiscoveredProposalKind {
    EXPLICIT_REQUEST,
    CANDIDATE,
}

data class DiscoverySnapshotItem(
    val sourceId: String,
    val entryId: String,
    val role: String,
    val text: String,
    val observedAtMs: Long,
    val fingerprint: String,
)

data class DiscoverySnapshot(
    val items: List<DiscoverySnapshotItem>,
    val totalBytes: Int,
    val truncated: Boolean,
)

data class DiscoveryModelResponse(
    val rawJson: String,
    val accounting: RunAccounting = RunAccounting(),
)

fun interface DiscoveryModelClient {
    suspend fun analyze(snapshot: DiscoverySnapshot): DiscoveryModelResponse
}

data class DiscoveryProposal(
    val sourceId: String,
    val entryId: String,
    val quote: String,
    val title: String,
    val goal: String,
    val constraints: List<String>,
    val nextStep: String,
    val criterion: CompletionCriterion,
    val kind: DiscoveredProposalKind,
    val questionForUser: String?,
    val holdByUser: Boolean = false,
    val alreadyDoneByUser: Boolean = false,
)

data class DiscoveryOutcome(
    val acceptedOrUpdatedTasks: List<AssistantTask>,
    val rejectedReasons: List<String>,
    val accounting: RunAccounting,
)

class TaskDiscovery(
    private val modelClient: DiscoveryModelClient,
) {
    fun buildSnapshot(
        records: List<SourceRecord>,
        maxBytes: Int = RunBudget.DEFAULT_MAX_CONTEXT_BYTES,
    ): DiscoverySnapshot {
        val chosen = ArrayList<DiscoverySnapshotItem>()
        var used = 0
        var truncated = false
        for (rec in records) {
            val bytes = rec.text.toByteArray(Charsets.UTF_8).size
            if (used + bytes <= maxBytes) {
                chosen +=
                    DiscoverySnapshotItem(
                        sourceId = rec.sourceId,
                        entryId = rec.entryId,
                        role = rec.role,
                        text = rec.text,
                        observedAtMs = rec.observedAtMs,
                        fingerprint = rec.fingerprint,
                    )
                used += bytes
            } else {
                val remaining = (maxBytes - used).coerceAtLeast(0)
                if (remaining >= MIN_SLICE_BYTES) {
                    val clipped = clipUtf8(rec.text, remaining)
                    chosen +=
                        DiscoverySnapshotItem(
                            sourceId = rec.sourceId,
                            entryId = rec.entryId,
                            role = rec.role,
                            text = clipped,
                            observedAtMs = rec.observedAtMs,
                            fingerprint = rec.fingerprint,
                        )
                    used += clipped.toByteArray(Charsets.UTF_8).size
                }
                truncated = true
                break
            }
        }
        return DiscoverySnapshot(items = chosen, totalBytes = used, truncated = truncated)
    }

    suspend fun discover(
        state: AssistantState,
        records: List<SourceRecord>,
        nowMs: Long,
        maxContextBytes: Int = RunBudget.DEFAULT_MAX_CONTEXT_BYTES,
    ): DiscoveryOutcome {
        val permittedRecords =
            records.filter { rec ->
                val src = state.sources[rec.sourceId]
                src != null && src.enabled && src.availability == TaskSourceAvailability.AVAILABLE
            }
        if (permittedRecords.isEmpty()) {
            return DiscoveryOutcome(emptyList(), emptyList(), RunAccounting())
        }
        val snapshot = buildSnapshot(permittedRecords, maxContextBytes)
        val response = modelClient.analyze(snapshot)
        val proposals = parseProposals(response.rawJson)
        val recordByKey = snapshot.items.associateBy { "${it.sourceId}|${it.entryId}" }
        val produced = ArrayList<AssistantTask>()
        val rejected = ArrayList<String>()

        for (proposal in proposals) {
            val source = state.sources[proposal.sourceId]
            if (source == null || !source.enabled || source.availability != TaskSourceAvailability.AVAILABLE) {
                rejected += "source_not_permitted:${proposal.sourceId}"
                continue
            }
            val item = recordByKey["${proposal.sourceId}|${proposal.entryId}"]
            if (item == null) {
                rejected += "missing_source_ref:${proposal.sourceId}/${proposal.entryId}"
                continue
            }
            if (proposal.quote.isBlank() || !containsNormalized(item.text, proposal.quote)) {
                rejected += "unverified_quote:${proposal.sourceId}/${proposal.entryId}"
                continue
            }
            if (proposal.goal.isBlank()) {
                rejected += "empty_goal"
                continue
            }
            if (proposal.alreadyDoneByUser || looksAlreadyDone(item.text) || looksAlreadyDone(proposal.quote)) {
                rejected += "already_done:${proposal.entryId}"
                continue
            }
            val basis = AssistantHashing.basisHash(proposal.sourceId, proposal.entryId, proposal.goal)
            if (basis in state.suppressedBasisHashes) {
                rejected += "suppressed:$basis"
                continue
            }
            val existing = state.tasks.values.firstOrNull { it.basisHash == basis }
            if (existing != null && existing.isTerminal) {
                rejected += "already_terminal:${existing.taskId}"
                continue
            }
            val userHold = proposal.holdByUser || looksHoldInstruction(item.text) || looksHoldInstruction(proposal.quote)
            val constraints =
                buildList {
                    addAll(proposal.constraints.map { it.trim() }.filter { it.isNotEmpty() })
                    if (userHold && HOLD_CONSTRAINT !in this) add(HOLD_CONSTRAINT)
                }.distinct()

            val sourceRef =
                TaskSourceRef(
                    sourceId = item.sourceId,
                    entryId = item.entryId,
                    quote = proposal.quote.trim(),
                    observedAtMs = item.observedAtMs,
                    fingerprint = item.fingerprint,
                )

            val taskId = existing?.taskId ?: "task-${basis.take(12)}"
            val status =
                when {
                    existing?.status == TaskStatus.Paused -> TaskStatus.Paused
                    userHold -> TaskStatus.Paused
                    proposal.kind == DiscoveredProposalKind.EXPLICIT_REQUEST &&
                        proposal.nextStep.isNotBlank() &&
                        proposal.questionForUser.isNullOrBlank() -> TaskStatus.Ready
                    else -> TaskStatus.Candidate
                }
            val origin =
                if (proposal.kind == DiscoveredProposalKind.EXPLICIT_REQUEST) {
                    TaskLifecycleOrigin.EXPLICIT_REQUEST
                } else {
                    TaskLifecycleOrigin.INFERRED_CANDIDATE
                }
            val task =
                if (existing != null) {
                    existing.copy(
                        sourceRefs = (existing.sourceRefs + sourceRef).distinctBy { "${it.sourceId}|${it.entryId}|${it.fingerprint}" },
                        constraints = (existing.constraints + constraints).distinct(),
                        status = status,
                        updatedAtMs = nowMs,
                    )
                } else {
                    AssistantTask(
                        taskId = taskId,
                        origin = origin,
                        basisHash = basis,
                        sourceRefs = listOf(sourceRef),
                        title = proposal.title.ifBlank { proposal.goal.take(64) },
                        goal = proposal.goal.trim(),
                        constraints = constraints,
                        criterion = proposal.criterion,
                        nextStep = proposal.nextStep.trim(),
                        questionForUser = if (status == TaskStatus.Candidate) proposal.questionForUser?.takeIf { it.isNotBlank() } else null,
                        status = status,
                        scope =
                            TaskScope(
                                allowedSourceIds = setOf(source.sourceId),
                                allowWebResearch = false,
                                allowDraftCreation = true,
                                allowBackground = false,
                            ),
                        createdAtMs = nowMs,
                        updatedAtMs = nowMs,
                    )
                }
            produced += task
        }
        return DiscoveryOutcome(
            acceptedOrUpdatedTasks = produced,
            rejectedReasons = rejected,
            accounting = response.accounting.copy(contextBytes = snapshot.totalBytes),
        )
    }

    private fun parseProposals(rawJson: String): List<DiscoveryProposal> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("proposals") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val sourceId = o.optString("sourceId").trim()
            val entryId = o.optString("entryId").trim()
            val quote = o.optString("quote").trim()
            val goal = o.optString("goal").trim()
            if (sourceId.isEmpty() || entryId.isEmpty() || quote.isEmpty() || goal.isEmpty()) return@mapNotNull null
            val kind =
                when (o.optString("kind").uppercase()) {
                    "EXPLICIT_REQUEST" -> DiscoveredProposalKind.EXPLICIT_REQUEST
                    else -> DiscoveredProposalKind.CANDIDATE
                }
            val criterionObj = o.optJSONObject("criterion")
            val criterionKind =
                runCatching { CompletionCriterionKind.valueOf(criterionObj?.optString("kind").orEmpty()) }
                    .getOrDefault(CompletionCriterionKind.USER_CONFIRMATION)
            val keywords =
                criterionObj?.optJSONArray("requiredKeywords")?.let { ka ->
                    (0 until ka.length()).mapNotNull { j -> ka.optString(j).takeIf { it.isNotBlank() } }
                }.orEmpty()
            val artifactKinds =
                criterionObj?.optJSONArray("requiredArtifactKinds")?.let { aa ->
                    (0 until aa.length()).mapNotNull { j -> runCatching { ArtifactKind.valueOf(aa.optString(j)) }.getOrNull() }
                }.orEmpty()
            val constraints =
                o.optJSONArray("constraints")?.let { ca ->
                    (0 until ca.length()).mapNotNull { j -> ca.optString(j).takeIf { it.isNotBlank() } }
                }.orEmpty()
            DiscoveryProposal(
                sourceId = sourceId,
                entryId = entryId,
                quote = quote,
                title = o.optString("title", goal.take(64)).trim(),
                goal = goal,
                constraints = constraints,
                nextStep = o.optString("nextStep", "").trim(),
                criterion =
                    CompletionCriterion(
                        kind = criterionKind,
                        description = criterionObj?.optString("description", "").orEmpty(),
                        requiredKeywords = keywords,
                        requiredArtifactKinds = artifactKinds,
                    ),
                kind = kind,
                questionForUser = if (o.has("questionForUser") && !o.isNull("questionForUser")) o.optString("questionForUser") else null,
                holdByUser = o.optBoolean("holdByUser", false),
                alreadyDoneByUser = o.optBoolean("alreadyDoneByUser", false),
            )
        }
    }

    private fun containsNormalized(
        haystack: String,
        needle: String,
    ): Boolean {
        val normH = normalizeWhitespace(haystack).lowercase()
        val normN = normalizeWhitespace(needle).lowercase()
        return normN.isNotEmpty() && normN in normH
    }

    private fun normalizeWhitespace(value: String): String = value.trim().replace(Regex("\\s+"), " ")

    private fun looksHoldInstruction(text: String): Boolean {
        val lower = text.lowercase()
        return HOLD_PHRASES.any { it in lower }
    }

    private fun looksAlreadyDone(text: String): Boolean {
        val lower = text.lowercase()
        return DONE_PHRASES.any { it in lower }
    }

    private fun clipUtf8(
        text: String,
        maxBytes: Int,
    ): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text
        var end = maxBytes
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
        return String(bytes, 0, end, Charsets.UTF_8)
    }

    companion object {
        const val HOLD_CONSTRAINT = "user_requested_hold"
        private const val MIN_SLICE_BYTES = 64
        private val HOLD_PHRASES =
            listOf(
                "пока не делай",
                "пока не нужно",
                "не делай пока",
                "на паузу",
                "отложи пока",
                "don't do yet",
                "do not start yet",
                "hold off",
            )
        private val DONE_PHRASES =
            listOf(
                "уже сделал",
                "уже сделала",
                "уже готово",
                "вопрос закрыт",
                "already done",
                "already completed",
                "no longer needed",
            )
    }
}
