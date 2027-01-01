package dev.omalauncher.voice.live

import dev.omalauncher.assistant.AssistantState
import dev.omalauncher.assistant.DecisionStage
import dev.omalauncher.assistant.FollowAttemptStage
import dev.omalauncher.assistant.TaskSourceAvailability
import dev.omalauncher.assistant.TaskBlockReason
import dev.omalauncher.assistant.TaskRunStatus
import dev.omalauncher.assistant.TaskStatus
import dev.omalauncher.voice.AgentTab
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

internal class CallSlots {
    private val slots = Semaphore(PARALLELISM)

    companion object {
        const val PARALLELISM = 2
    }

    suspend fun execute(work: CallWork, run: suspend () -> Unit) {
        work.queued = slots.availablePermits == 0
        try {
            slots.withPermit {
                work.queued = false
                if (!work.ended) run()
            }
        } finally {
            work.queued = false
        }
    }
}

enum class CallPlayback { Silent, Cut, Played, AfterCall }

data class CallTaskRef(
    val id: String,
    val outcome: String? = null,
    val playback: CallPlayback = CallPlayback.Silent,
)

internal data class DeliveryKey(val taskId: String, val version: Int, val index: Int)

internal enum class PartState { Available, Assigned, Played, Cut, Unconfirmed }

internal data class DeliveryBinding(
    val turn: Long,
    val serial: Int,
    val responseId: String? = null,
    val itemId: String? = null,
    val playbackGeneration: Long = 0L,
)

internal data class DeliveryPart(
    val key: DeliveryKey,
    val kind: CallPartKind,
    val phrase: String? = null,
    val outcome: CallOutcome? = null,
    val last: Boolean = false,
    val finalOutcome: Boolean = false,
    var state: PartState = PartState.Available,
    var retried: Boolean = false,
    var binding: DeliveryBinding? = null,
    var conversationItemId: String? = null,
    var toolDeliveredTurn: Long = -1L,
)

internal fun CallText.fullText(taskId: String): String =
    page(taskId, 0, maxOf(1, size))?.optString("text").orEmpty()

internal class CallDelivery(
    private val nanoTime: () -> Long = System::nanoTime,
    private val assignBudgetNs: Long = DEFAULT_ASSIGN_BUDGET_NS,
    private val maxAssignSteps: Int = MAX_ASSIGN_STEPS,
) {
    private class TaskRecord(val id: String, var version: Int = 0) {
        var outcome: CallOutcome? = null
        var outcomeWire: String? = null
        var material: CallText? = null
        var finalized = false
        var afterCall = false
        var lastPartReceived = false
        var nextIndex = 0
        var legacyPlayback = CallPlayback.Silent
        var legacyRetried = false
        var evicted = false
        var evictedRef: CallTaskRef? = null
        var readingReceiptItemId: String? = null
        val outputItemIds = linkedSetOf<String>()
        val parts = linkedMapOf<Int, DeliveryPart>()
    }

    internal data class CompleteResult(
        val accepted: Boolean,
        val evictedTaskId: String? = null,
        val deleteItemIds: List<String> = emptyList(),
        val addedPart: DeliveryPart? = null,
        val alreadyDelivered: Boolean = false,
    )

    internal data class SnapshotPlan(
        val newItems: JSONArray,
        val newParts: List<DeliveryPart>,
        val exposedParts: List<DeliveryPart>,
    )

    internal data class ProactivePlan(
        val parts: List<DeliveryPart>,
        val newItems: JSONArray,
        val newParts: List<DeliveryPart>,
        val retrying: Boolean,
    )

    internal data class Settlement(
        val confirmed: List<DeliveryPart> = emptyList(),
        val retried: List<DeliveryPart> = emptyList(),
        val cutParts: List<DeliveryPart> = emptyList(),
        val unconfirmed: List<DeliveryPart> = emptyList(),
    )

    private data class SpanMatch(val itemId: String, val range: IntRange) {
        fun overlaps(other: SpanMatch) = itemId == other.itemId &&
            range.first <= other.range.last && other.range.first <= range.last
    }

    private val records = linkedMapOf<String, TaskRecord>()
    private val completedOrder = ArrayDeque<String>()
    private val addressedParts = linkedSetOf<DeliveryKey>()
    private val activeAssigned = linkedMapOf<DeliveryKey, Pair<DeliveryPart, PartState>>()
    private val activeExposed = mutableListOf<DeliveryPart>()
    private var activeSerial = -1

    fun accept(id: String, version: Int = 0) {
        records.putIfAbsent(id, TaskRecord(id, version))
    }

    fun currentVersion(id: String): Int = records[id]?.version ?: 0

    fun isCurrentVersion(id: String, version: Int): Boolean =
        records[id]?.let { it.version == version } ?: (version == 0)

    fun outcome(id: String): CallOutcome? = records[id]?.takeUnless { it.evicted }?.outcome

    fun hasTask(id: String): Boolean = records[id]?.let { !it.evicted && (it.outcome != null || it.parts.isNotEmpty()) } == true

    fun cancelStored(id: String): List<String> {
        val record = records[id] ?: return emptyList()
        val deleteIds = linkedSetOf<String>()
        record.readingReceiptItemId?.let { deleteIds.add(it); record.readingReceiptItemId = null }
        deleteIds.addAll(record.outputItemIds)
        record.outputItemIds.clear()
        for (part in record.parts.values) {
            if (part.state != PartState.Played) {
                part.state = PartState.Unconfirmed
                part.conversationItemId?.let(deleteIds::add)
                part.conversationItemId = null
                part.binding = null
                activeAssigned.remove(part.key)
                activeExposed.remove(part)
            }
        }
        clearConversationItems(deleteIds)
        addressedParts.removeAll { it.taskId == id }
        record.outcome = CallOutcome(CallState.Cancelled)
        record.outcomeWire = CallState.Cancelled.wire
        record.material = null
        return deleteIds.toList()
    }

    fun material(id: String, version: Int = currentVersion(id)): CallText? =
        records[id]?.takeIf { !it.evicted && it.version == version }?.material

    fun facts(id: String, version: Int = currentVersion(id)): List<DeliveryPart> =
        records[id]?.takeIf { !it.evicted && it.version == version }?.parts?.values
            ?.filter { it.kind == CallPartKind.Fact }.orEmpty()

    fun hasPassages(id: String, version: Int = currentVersion(id)): Boolean =
        records[id]?.takeIf { !it.evicted && it.version == version }?.parts?.values
            ?.any { it.kind == CallPartKind.Passage } == true

    fun hasActiveAssigned(): Boolean = activeAssigned.isNotEmpty()

    fun primaryActivePart(): DeliveryPart? = activeAssigned.values.firstOrNull()?.first

    fun isTaskInActiveReply(id: String, version: Int): Boolean =
        activeAssigned.values.any { (part, _) -> part.key.taskId == id && part.key.version == version }

    fun firstWaitingPart(): DeliveryPart? =
        availableFacts(retryingOnly = true).firstOrNull() ?: availableFacts(retryingOnly = false).firstOrNull()

    fun hasProactiveReady(): Boolean = firstWaitingPart() != null

    fun revise(id: String, newVersion: Int): List<String> {
        val record = records.getOrPut(id) { TaskRecord(id, newVersion) }
        if (newVersion <= record.version) return emptyList()
        val deleteIds = linkedSetOf<String>()
        record.readingReceiptItemId?.let { deleteIds.add(it); record.readingReceiptItemId = null }
        deleteIds.addAll(record.outputItemIds)
        record.outputItemIds.clear()
        for (part in record.parts.values) {
            part.conversationItemId?.let(deleteIds::add)
            activeAssigned.remove(part.key)
            activeExposed.remove(part)
        }
        clearConversationItems(deleteIds)
        addressedParts.removeAll { it.taskId == id }
        record.parts.clear()
        record.version = newVersion
        record.outcome = null
        record.material = null
        record.finalized = false
        record.lastPartReceived = false
        record.nextIndex = 0
        record.evicted = false
        record.evictedRef = null
        return deleteIds.toList()
    }

    fun addPart(part: CallPart, accumulated: CallText? = null): DeliveryPart? {
        accept(part.taskId, part.version)
        val record = records.getValue(part.taskId)
        if (record.evicted || record.finalized || part.version != record.version) return null
        if (part.index in record.parts) return null
        val key = DeliveryKey(part.taskId, part.version, part.index)
        val phrase = if (part.kind == CallPartKind.Fact) part.part.fullText(part.taskId).takeIf(String::isNotBlank) else null
        record.material = accumulated ?: part.part
        record.nextIndex = maxOf(record.nextIndex, part.index + 1)
        if (part.last) record.lastPartReceived = true
        val entry = DeliveryPart(key = key, kind = part.kind, phrase = phrase, last = part.last, finalOutcome = false)
        record.parts[part.index] = entry
        return entry
    }

    fun complete(
        id: String,
        version: Int,
        outcome: CallOutcome,
        afterCall: Boolean = false,
        matcher: (String, String) -> Boolean = { a, b -> ReadingPart("", a).matches(b) },
    ): CompleteResult {
        accept(id, version)
        val record = records.getValue(id)
        if (record.evicted || record.finalized || version != record.version) return CompleteResult(false)
        val deleteIds = linkedSetOf<String>()
        var evictedId: String? = null
        if (!afterCall && completedOrder.size >= MAX_STORED_RESULTS) {
            val oldest = completedOrder.removeFirst()
            evictedId = oldest
            records[oldest]?.let { old ->
                old.evictedRef = projectRef(old)
                old.evicted = true
                old.readingReceiptItemId?.let { deleteIds.add(it); old.readingReceiptItemId = null }
                deleteIds.addAll(old.outputItemIds)
                old.outputItemIds.clear()
                for (part in old.parts.values) {
                    part.conversationItemId?.let(deleteIds::add)
                    activeAssigned.remove(part.key)
                    activeExposed.remove(part)
                }
                addressedParts.removeAll { it.taskId == oldest }
                old.parts.clear()
                old.outcome = null
                old.material = null
            }
            clearConversationItems(deleteIds)
        }
        record.outcome = outcome
        record.outcomeWire = outcome.state.wire
        record.finalized = true
        record.afterCall = afterCall
        if (outcome.content != null) record.material = outcome.content
        if (!afterCall) completedOrder.addLast(id)
        if (afterCall) return CompleteResult(true, evictedId, deleteIds.toList())
        if (outcome.state == CallState.Cancelled) {
            record.readingReceiptItemId?.let { deleteIds.add(it); record.readingReceiptItemId = null }
            deleteIds.addAll(record.outputItemIds)
            record.outputItemIds.clear()
            for (part in record.parts.values) {
                if (part.state != PartState.Played) {
                    part.state = PartState.Unconfirmed
                    part.conversationItemId?.let(deleteIds::add)
                    part.conversationItemId = null
                    part.binding = null
                    activeAssigned.remove(part.key)
                    activeExposed.remove(part)
                }
            }
            clearConversationItems(deleteIds)
            addressedParts.removeAll { it.taskId == id }
            return CompleteResult(true, evictedId, deleteIds.toList())
        }
        if (outcome.content != null && outcome.readAloud) {
            if (record.parts.values.none { it.kind == CallPartKind.Passage }) {
                val index = record.nextIndex++
                val key = DeliveryKey(id, version, index)
                record.parts[index] = DeliveryPart(
                    key = key,
                    kind = CallPartKind.Passage,
                    outcome = outcome,
                    last = true,
                    finalOutcome = true,
                )
            }
            val done = record.parts.values.all { it.state == PartState.Played }
            return CompleteResult(true, evictedId, deleteIds.toList(), alreadyDelivered = done)
        }
        val facts = record.parts.values.filter { it.kind == CallPartKind.Fact }
        val coveredByParts = facts.isNotEmpty() && outcome.state == CallState.Finished && (
            outcome.detail == null && record.lastPartReceived ||
                outcome.detail != null && facts.any { p -> p.phrase != null && matcher(p.phrase, outcome.detail) }
            )
        if (coveredByParts) {
            val done = facts.all { it.state == PartState.Played }
            return CompleteResult(true, evictedId, deleteIds.toList(), alreadyDelivered = done)
        }
        val phrase = when {
            outcome.detail != null -> outcome.detail
            outcome.content != null && outcome.content.size <= 360 -> outcome.content.fullText(id).takeIf(String::isNotBlank)
            else -> null
        }
        val index = record.nextIndex++
        val key = DeliveryKey(id, version, index)
        val entry = DeliveryPart(
            key = key,
            kind = CallPartKind.Fact,
            phrase = phrase,
            outcome = outcome,
            last = true,
            finalOutcome = true,
        )
        record.parts[index] = entry
        return CompleteResult(true, evictedId, deleteIds.toList(), addedPart = entry)
    }

    fun result(id: String, state: CallState, afterCall: Boolean = false) {
        accept(id)
        val record = records.getValue(id)
        record.outcomeWire = state.wire
        if (afterCall) {
            record.afterCall = true
            record.finalized = true
            record.legacyPlayback = CallPlayback.AfterCall
        }
    }

    fun played(id: String, heard: Boolean, cut: Boolean): Boolean {
        val record = records[id] ?: return false
        if (record.afterCall) return false
        if (record.parts.isNotEmpty()) {
            val passages = record.parts.values.filter { it.kind == CallPartKind.Passage }
            if (passages.isNotEmpty()) {
                for (p in passages) {
                    if (p.state != PartState.Played && heard) {
                        p.state = if (cut) PartState.Cut else PartState.Played
                    }
                }
            }
            return false
        }
        if (record.legacyPlayback == CallPlayback.Played || record.legacyPlayback == CallPlayback.AfterCall) return false
        if (!heard) {
            if (record.legacyPlayback != CallPlayback.Silent || record.legacyRetried) return false
            record.legacyRetried = true
            return true
        }
        record.legacyPlayback = if (cut) CallPlayback.Cut else CallPlayback.Played
        return false
    }

    fun markReadingFinished(id: String, version: Int) {
        val record = records[id]?.takeIf { !it.evicted && it.version == version } ?: return
        for (part in record.parts.values) {
            if (part.kind == CallPartKind.Passage) part.state = PartState.Played
        }
    }

    fun markReadingCut(id: String, version: Int) {
        val record = records[id]?.takeIf { !it.evicted && it.version == version } ?: return
        for (part in record.parts.values) {
            if (part.kind == CallPartKind.Passage && part.state != PartState.Played) part.state = PartState.Cut
        }
    }

    fun markAddressed(id: String, version: Int, turn: Long, toolDelivered: Boolean) {
        val record = records[id]?.takeIf { !it.evicted && it.version == version } ?: return
        for (part in record.parts.values) {
            if (part.kind != CallPartKind.Fact || part.state == PartState.Played) continue
            if (record.finalized) addressedParts.add(part.key)
            if (toolDelivered) part.toolDeliveredTurn = turn
        }
    }

    fun clearTurnAddressed() {
        addressedParts.clear()
    }

    private fun availableFacts(retryingOnly: Boolean): List<DeliveryPart> = buildList {
        for (record in records.values) {
            if (record.evicted || record.afterCall || record.outcome?.state == CallState.Cancelled) continue
            for (part in record.parts.values) {
                if (part.kind == CallPartKind.Fact && part.state == PartState.Available && part.retried == retryingOnly) {
                    add(part)
                }
            }
        }
    }

    private fun serializePart(part: DeliveryPart, running: Boolean, remainingBudget: Int): JSONObject {
        val id = part.key.taskId
        val payload = when {
            part.outcome != null -> {
                val content = part.outcome.content
                if (content != null && !part.outcome.readAloud) {
                    content.page(id, 0, maxOf(256, remainingBudget)) ?: part.outcome.message(id)
                } else {
                    part.outcome.message(id)
                }
            }
            else -> JSONObject().put("task_id", id).put("status", "fact").put("finding", part.phrase.orEmpty())
        }
        return payload.put("version", part.key.version).put("part", part.key.index).put("remaining", running)
    }

    fun buildOwnerSnapshot(turn: Long, runningIds: Set<String>, budget: Int = 16_384): SnapshotPlan {
        val newItems = JSONArray()
        val newParts = mutableListOf<DeliveryPart>()
        val exposed = mutableListOf<DeliveryPart>()
        var remaining = budget
        for (record in records.values) {
            if (record.evicted || record.afterCall || record.outcome?.state == CallState.Cancelled) continue
            for (part in record.parts.values) {
                if (part.kind != CallPartKind.Fact || part.state != PartState.Available) continue
                exposed.add(part)
                if (part.toolDeliveredTurn == turn || part.conversationItemId != null) continue
                val estimated = part.outcome?.content?.size ?: (part.phrase?.length?.plus(120) ?: 240)
                if (estimated > remaining && newParts.isNotEmpty()) continue
                val row = serializePart(part, part.key.taskId in runningIds, remaining)
                val size = row.toString().length + 2
                if (size > remaining && newParts.isNotEmpty()) continue
                remaining = (remaining - size).coerceAtLeast(0)
                newItems.put(row)
                newParts.add(part)
            }
        }
        return SnapshotPlan(newItems, newParts, exposed)
    }

    fun beginOwnerReply(turn: Long, serial: Int, playbackGeneration: Long, exposed: List<DeliveryPart>) {
        activeAssigned.clear()
        activeExposed.clear()
        activeSerial = serial
        for (key in addressedParts) {
            val record = records[key.taskId]?.takeIf { !it.evicted && it.version == key.version } ?: continue
            val part = record.parts[key.index] ?: continue
            if (part.kind != CallPartKind.Fact || part.state == PartState.Played) continue
            activeAssigned[part.key] = part to part.state
            part.state = PartState.Assigned
            part.binding = DeliveryBinding(turn, serial, playbackGeneration = playbackGeneration)
        }
        addressedParts.clear()
        for (part in exposed) {
            if (part.key !in activeAssigned && part.state == PartState.Available) activeExposed.add(part)
        }
    }

    fun selectProactiveReply(
        turn: Long,
        serial: Int,
        playbackGeneration: Long,
        runningIds: Set<String>,
        budget: Int = 16_384,
    ): ProactivePlan? {
        val retryPool = availableFacts(retryingOnly = true)
        val retrying = retryPool.isNotEmpty()
        val pool = if (retrying) retryPool else availableFacts(retryingOnly = false)
        if (pool.isEmpty()) return null
        val picked = mutableListOf<DeliveryPart>()
        val newItems = JSONArray()
        val newParts = mutableListOf<DeliveryPart>()
        val seenPhrases = mutableSetOf<String>()
        var remaining = budget
        for (part in pool) {
            val norm = part.phrase?.let(::phraseKey)
            if (norm != null && norm in seenPhrases) continue
            val needsItem = part.conversationItemId == null
            val estimated = part.outcome?.content?.size ?: (part.phrase?.length?.plus(120) ?: 240)
            if (needsItem && estimated > remaining && picked.isNotEmpty()) break
            val row = if (needsItem) serializePart(part, part.key.taskId in runningIds, remaining) else null
            val length = row?.toString()?.length ?: estimated
            if (length > remaining && picked.isNotEmpty()) break
            remaining = (remaining - length).coerceAtLeast(0)
            if (norm != null) seenPhrases.add(norm)
            picked.add(part)
            if (row != null) {
                newItems.put(row)
                newParts.add(part)
            }
        }
        if (picked.isEmpty()) return null
        activeAssigned.clear()
        activeExposed.clear()
        activeSerial = serial
        for (part in picked) {
            activeAssigned[part.key] = part to part.state
            part.state = PartState.Assigned
            part.binding = DeliveryBinding(turn, serial, playbackGeneration = playbackGeneration)
        }
        return ProactivePlan(picked, newItems, newParts, retrying)
    }

    fun recordConversationItem(parts: List<DeliveryPart>, itemId: String) {
        for (part in parts) part.conversationItemId = itemId
    }

    fun recordReadingReceiptItem(taskId: String, itemId: String) {
        records[taskId]?.let { it.readingReceiptItemId = itemId }
    }

    fun recordTaskOutputItem(taskId: String, version: Int, itemId: String) {
        if (itemId.isBlank()) return
        records[taskId]?.takeIf { !it.evicted && it.version == version }?.outputItemIds?.add(itemId)
    }

    fun remapConversationItem(oldItemId: String, newItemId: String) {
        if (oldItemId.isBlank() || newItemId.isBlank() || oldItemId == newItemId) return
        for (record in records.values) {
            if (record.readingReceiptItemId == oldItemId) record.readingReceiptItemId = newItemId
            if (record.outputItemIds.remove(oldItemId)) record.outputItemIds.add(newItemId)
            for (part in record.parts.values) {
                if (part.conversationItemId == oldItemId) part.conversationItemId = newItemId
            }
        }
    }

    fun clearConversationItems(itemIds: Collection<String>) {
        if (itemIds.isEmpty()) return
        val targets = if (itemIds is Set<String>) itemIds else itemIds.toSet()
        for (record in records.values) {
            if (record.readingReceiptItemId in targets) record.readingReceiptItemId = null
            record.outputItemIds.removeAll(targets)
            for (part in record.parts.values) {
                if (part.conversationItemId in targets) part.conversationItemId = null
            }
        }
    }

    fun onConversationItemRemoved(itemId: String) {
        if (itemId.isBlank()) return
        clearConversationItems(setOf(itemId))
    }

    fun onConversationItemFailed(itemId: String) = onConversationItemRemoved(itemId)

    fun bindResponseId(serial: Int, responseId: String) {
        if (serial != activeSerial) return
        for ((part, _) in activeAssigned.values) {
            part.binding = part.binding?.copy(responseId = responseId)
        }
    }

    fun rejectPendingReply(serial: Int) {
        if (serial != activeSerial) return
        for ((part, previous) in activeAssigned.values) {
            if (part.state == PartState.Assigned) {
                part.state = previous
                part.binding = null
            }
        }
        activeAssigned.clear()
        activeExposed.clear()
        activeSerial = -1
    }

    fun settlePlayback(
        serial: Int,
        turn: Long,
        responseId: String?,
        playbackGeneration: Long,
        audioStarted: Boolean,
        cut: Boolean,
        completedItems: List<Pair<String, String>>,
        matcher: (String, String) -> Boolean = { expected, spoken -> ReadingPart("", expected).matches(spoken) },
    ): Settlement {
        val assigned = if (serial == activeSerial) activeAssigned.values.map { it.first } else emptyList()
        val exposed = if (serial == activeSerial) activeExposed.toList() else emptyList()
        activeAssigned.clear()
        activeExposed.clear()
        activeSerial = -1
        if (assigned.isEmpty() && exposed.isEmpty()) return Settlement()
        val consumed = mutableListOf<SpanMatch>()
        val confirmed = mutableListOf<DeliveryPart>()
        val retried = mutableListOf<DeliveryPart>()
        val cutParts = mutableListOf<DeliveryPart>()
        val unconfirmed = mutableListOf<DeliveryPart>()
        val remainingBudgetNs = longArrayOf(assignBudgetNs)
        val steps = intArrayOf(0)
        val matchCache = hashMapOf<String, List<SpanMatch>>()

        fun matchTier(tier: List<DeliveryPart>): Map<DeliveryKey, SpanMatch> {
            val withPhrase = tier.filter { !it.phrase.isNullOrBlank() }
            if (withPhrase.isEmpty() || completedItems.isEmpty()) return emptyMap()
            val groupsBySpans = linkedMapOf<List<SpanMatch>, MutableList<DeliveryKey>>()
            for (part in withPhrase) {
                val phrase = requireNotNull(part.phrase)
                val rawHits = matchCache.getOrPut(phrase) { findMatches(phrase, completedItems, matcher) }
                val hits = canonicalSpans(rawHits.filter { hit -> consumed.none { it.overlaps(hit) } })
                if (hits.isNotEmpty()) {
                    groupsBySpans.getOrPut(hits) { mutableListOf() }.add(part.key)
                }
            }
            if (groupsBySpans.isEmpty()) return emptyMap()
            val groupList = groupsBySpans.entries.map { (spans, keys) -> keys.toList() to spans }
            val visited = BooleanArray(groupList.size)
            val matched = linkedMapOf<DeliveryKey, SpanMatch>()
            for (start in groupList.indices) {
                if (visited[start]) continue
                visited[start] = true
                val component = mutableListOf(groupList[start])
                var cursor = 0
                while (cursor < component.size) {
                    val currentSpans = component[cursor++].second
                    for (other in groupList.indices) {
                        if (visited[other]) continue
                        val otherSpans = groupList[other].second
                        if (currentSpans.any { a -> otherSpans.any { b -> a.overlaps(b) } }) {
                            visited[other] = true
                            component.add(groupList[other])
                        }
                    }
                }
                val assignment = assignDistinct(component, remainingBudgetNs, steps)
                if (assignment != null) {
                    for ((key, span) in assignment) {
                        matched[key] = span
                        consumed.add(span)
                    }
                }
            }
            return matched
        }

        val assignedMatches = if (audioStarted) matchTier(assigned) else emptyMap()
        for (part in assigned) {
            val span = assignedMatches[part.key]
            if (span != null) {
                part.state = PartState.Played
                part.binding = DeliveryBinding(turn, serial, responseId, span.itemId, playbackGeneration)
                confirmed.add(part)
            } else if (!audioStarted) {
                if (!part.retried) {
                    part.retried = true
                    part.state = PartState.Available
                    part.binding = null
                    retried.add(part)
                } else {
                    part.state = PartState.Unconfirmed
                    unconfirmed.add(part)
                }
            } else if (cut) {
                part.state = PartState.Cut
                cutParts.add(part)
            } else {
                part.state = PartState.Unconfirmed
                unconfirmed.add(part)
            }
        }

        val exposedMatches = if (audioStarted) matchTier(exposed) else emptyMap()
        for (part in exposed) {
            val span = exposedMatches[part.key] ?: continue
            part.state = PartState.Played
            part.binding = DeliveryBinding(turn, serial, responseId, span.itemId, playbackGeneration)
            confirmed.add(part)
        }

        return Settlement(confirmed, retried, cutParts, unconfirmed)
    }

    fun revokeConversationItems(): List<String> {
        val ids = linkedSetOf<String>()
        for (record in records.values) {
            record.readingReceiptItemId?.let { ids.add(it); record.readingReceiptItemId = null }
            ids.addAll(record.outputItemIds)
            record.outputItemIds.clear()
            for (part in record.parts.values) {
                part.conversationItemId?.let { ids.add(it); part.conversationItemId = null }
            }
        }
        return ids.toList()
    }

    fun pendingCount(): List<String> = records.values
        .filter { !it.evicted && !it.afterCall && it.parts.values.any { p -> p.kind == CallPartKind.Fact && p.state == PartState.Available } }
        .map { it.id }

    fun clearMaterials() {
        for (record in records.values) {
            if (!record.evicted) record.evictedRef = projectRef(record)
            record.evicted = true
            record.outcome = null
            record.material = null
            record.readingReceiptItemId = null
            record.outputItemIds.clear()
            record.parts.clear()
        }
        completedOrder.clear()
        addressedParts.clear()
        activeAssigned.clear()
        activeExposed.clear()
        activeSerial = -1
    }

    private fun projectRef(record: TaskRecord): CallTaskRef {
        if (record.evicted) {
            val base = record.evictedRef ?: CallTaskRef(record.id, record.outcomeWire, record.legacyPlayback)
            return if (record.afterCall) base.copy(outcome = record.outcomeWire, playback = CallPlayback.AfterCall) else base
        }
        val playback = when {
            record.afterCall -> CallPlayback.AfterCall
            record.parts.isEmpty() -> record.legacyPlayback
            !record.finalized -> {
                val values = record.parts.values
                if (values.any { it.state == PartState.Cut || it.state == PartState.Played }) CallPlayback.Cut
                else CallPlayback.Silent
            }
            record.outcome?.state == CallState.Cancelled -> CallPlayback.Silent
            else -> {
                val values = record.parts.values
                when {
                    values.all { it.state == PartState.Played } -> CallPlayback.Played
                    values.any { it.state == PartState.Cut || it.state == PartState.Played } -> CallPlayback.Cut
                    else -> CallPlayback.Silent
                }
            }
        }
        return CallTaskRef(record.id, record.outcomeWire, playback)
    }

    fun isPlayed(id: String): Boolean = records[id]?.let { projectRef(it).playback == CallPlayback.Played } == true

    fun snapshot(): List<CallTaskRef> = records.values.map(::projectRef)

    private fun canonicalSpans(spans: List<SpanMatch>): List<SpanMatch> =
        if (spans.size <= 1) spans
        else spans.distinct().sortedWith(compareBy<SpanMatch>({ it.itemId }, { it.range.first }, { it.range.last }))

    private fun maxDisjointCount(spans: List<SpanMatch>): Int {
        if (spans.isEmpty()) return 0
        val ordered = spans.sortedWith(compareBy<SpanMatch>({ it.itemId }, { it.range.last }, { it.range.first }))
        var count = 0
        var lastItem: String? = null
        var lastEnd = Int.MIN_VALUE
        for (span in ordered) {
            if (span.itemId != lastItem || span.range.first > lastEnd) {
                count++
                lastItem = span.itemId
                lastEnd = span.range.last
            }
        }
        return count
    }

    private fun assignDistinct(
        component: List<Pair<List<DeliveryKey>, List<SpanMatch>>>,
        remainingBudgetNs: LongArray,
        steps: IntArray,
    ): Map<DeliveryKey, SpanMatch>? {
        if (component.size == 1) {
            val (keys, spans) = component[0]
            if (keys.size == 1) {
                val span = spans.firstOrNull() ?: return null
                return mapOf(keys[0] to span)
            }
        }
        var forced: MutableMap<DeliveryKey, SpanMatch>? = null
        val reduced: List<Pair<List<DeliveryKey>, List<SpanMatch>>>
        if (component.size > 1) {
            var hasForced = false
            for (i in component.indices) {
                val (keys, spans) = component[i]
                if (spans.size < keys.size) return null
                if (keys.size == 1 && spans.size == 1) hasForced = true
            }
            if (hasForced) {
                val resolvedMap = linkedMapOf<DeliveryKey, SpanMatch>()
                val remainingSpans = Array(component.size) { component[it].second.toMutableList() }
                val resolved = BooleanArray(component.size)
                val queued = BooleanArray(component.size)
                val queue = ArrayDeque<Int>()
                for (i in component.indices) {
                    if (component[i].first.size == 1 && remainingSpans[i].size == 1) {
                        queued[i] = true
                        queue.addLast(i)
                    }
                }
                var unresolved = component.size
                while (queue.isNotEmpty()) {
                    val idx = queue.removeFirst()
                    if (resolved[idx]) continue
                    val spans = remainingSpans[idx]
                    if (spans.isEmpty()) return null
                    val span = spans[0]
                    resolved[idx] = true
                    unresolved--
                    resolvedMap[component[idx].first[0]] = span
                    for (j in component.indices) {
                        if (resolved[j]) continue
                        val otherSpans = remainingSpans[j]
                        var w = 0
                        for (r in otherSpans.indices) {
                            val candidate = otherSpans[r]
                            if (!candidate.overlaps(span)) otherSpans[w++] = candidate
                        }
                        while (otherSpans.size > w) otherSpans.removeAt(otherSpans.lastIndex)
                        val otherKeys = component[j].first
                        if (otherSpans.size < otherKeys.size) return null
                        if (otherKeys.size == 1 && otherSpans.size == 1 && !queued[j]) {
                            queued[j] = true
                            queue.addLast(j)
                        }
                    }
                }
                if (unresolved == 0) return resolvedMap
                if (unresolved == 1) {
                    var lastIdx = -1
                    for (i in resolved.indices) {
                        if (!resolved[i]) {
                            lastIdx = i
                            break
                        }
                    }
                    val lastKeys = component[lastIdx].first
                    if (lastKeys.size == 1) {
                        val span = remainingSpans[lastIdx].firstOrNull() ?: return null
                        resolvedMap[lastKeys[0]] = span
                        return resolvedMap
                    }
                }
                forced = resolvedMap
                val next = ArrayList<Pair<List<DeliveryKey>, List<SpanMatch>>>(unresolved)
                for (i in component.indices) {
                    if (!resolved[i]) next.add(component[i].first to remainingSpans[i])
                }
                reduced = next
            } else {
                reduced = component
            }
        } else {
            reduced = component
        }
        var totalKeys = 0
        val union = linkedSetOf<SpanMatch>()
        for ((keys, spans) in reduced) {
            if (keys.size > maxDisjointCount(spans)) return null
            totalKeys += keys.size
            union.addAll(spans)
        }
        if (totalKeys > maxDisjointCount(union.toList())) return null
        val groups = reduced.sortedWith(compareBy({ it.second.size - it.first.size }, { it.second.size }))
        val budgetNs = remainingBudgetNs[0]
        if (steps[0] >= maxAssignSteps || budgetNs <= 0L) return null
        val chosen = linkedMapOf<DeliveryKey, SpanMatch>()
        val chosenList = mutableListOf<SpanMatch>()
        val startNs = nanoTime()

        fun budgetExceeded() = steps[0] >= maxAssignSteps || nanoTime() - startNs >= budgetNs

        fun searchGroup(groupIdx: Int, memberIdx: Int, startSpanIdx: Int): Boolean {
            if (groupIdx == groups.size) return true
            if (budgetExceeded()) return false
            steps[0]++
            val (keys, spans) = groups[groupIdx]
            if (memberIdx == keys.size) {
                for (next in groupIdx + 1 until groups.size) {
                    val (nextKeys, nextSpans) = groups[next]
                    var available = 0
                    for (s in nextSpans) {
                        if (chosenList.none { it.overlaps(s) }) available++
                    }
                    if (available < nextKeys.size) return false
                }
                return searchGroup(groupIdx + 1, 0, 0)
            }
            val remainingInGroup = keys.size - memberIdx
            val limit = spans.size - remainingInGroup
            if (startSpanIdx > limit) return false
            val key = keys[memberIdx]
            for (i in startSpanIdx..limit) {
                val span = spans[i]
                if (chosenList.any { it.overlaps(span) }) continue
                chosen[key] = span
                chosenList.add(span)
                if (searchGroup(groupIdx, memberIdx + 1, i + 1)) return true
                chosenList.removeAt(chosenList.lastIndex)
                chosen.remove(key)
                if (budgetExceeded()) return false
            }
            return false
        }

        val found = searchGroup(0, 0, 0)
        remainingBudgetNs[0] = (budgetNs - (nanoTime() - startNs).coerceAtLeast(0L)).coerceAtLeast(0L)
        if (!found) return null
        val prefix = forced ?: return chosen
        prefix.putAll(chosen)
        return prefix
    }

    private fun findMatches(
        expected: String,
        completedItems: List<Pair<String, String>>,
        matcher: (String, String) -> Boolean,
    ): List<SpanMatch> {
        val out = mutableListOf<SpanMatch>()
        val expectedSentences = splitRanges(expected.trim(), sentenceBreak).size.coerceAtLeast(1)
        for ((itemId, text) in completedItems) {
            if (text.isBlank()) continue
            if (matcher(expected, text)) {
                out.add(SpanMatch(itemId, text.indices))
                continue
            }
            val sentences = splitRanges(text, sentenceBreak)
            var i = 0
            while (i < sentences.size) {
                var matched = false
                if (expectedSentences > 1 && i + expectedSentences - 1 < sentences.size) {
                    val range = sentences[i].first..sentences[i + expectedSentences - 1].last
                    if (matcher(expected, text.substring(range))) {
                        out.add(SpanMatch(itemId, range))
                        i += expectedSentences
                        matched = true
                    }
                }
                if (!matched) {
                    val range = sentences[i]
                    val sentence = text.substring(range)
                    if (matcher(expected, sentence)) {
                        out.add(SpanMatch(itemId, range))
                        i++
                        matched = true
                    } else if (expectedSentences == 1) {
                        val clauses = splitRanges(sentence, clauseBreak)
                        if (clauses.size > 1) {
                            var c = 0
                            while (c < clauses.size) {
                                var clauseMatched = false
                                val prefix = sentence.substring(0, clauses[c].first)
                                if (!negationWord.containsMatchIn(prefix)) {
                                    for (end in clauses.size - 1 downTo c) {
                                        if (c == 0 && end == clauses.size - 1) continue
                                        val tail = sentence.substring(clauses[end].last + 1)
                                        if (retractionStart.containsMatchIn(tail)) continue
                                        val localRange = clauses[c].first..clauses[end].last
                                        if (matcher(expected, sentence.substring(localRange))) {
                                            out.add(SpanMatch(itemId, (range.first + localRange.first)..(range.first + localRange.last)))
                                            c = end + 1
                                            clauseMatched = true
                                            break
                                        }
                                    }
                                }
                                if (!clauseMatched) c++
                            }
                        }
                        i++
                    } else {
                        i++
                    }
                }
            }
        }
        return out
    }

    private fun splitRanges(text: String, separator: Regex): List<IntRange> {
        if (text.isBlank()) return emptyList()
        val result = mutableListOf<IntRange>()
        var start = 0
        for (match in separator.findAll(text)) {
            addTrimmedRange(result, text, start, match.range.first)
            start = match.range.last + 1
        }
        addTrimmedRange(result, text, start, text.length)
        return result
    }

    private fun addTrimmedRange(target: MutableList<IntRange>, text: String, from: Int, to: Int) {
        var left = from
        var right = to - 1
        while (left <= right && text[left].isWhitespace()) left++
        while (right >= left && text[right].isWhitespace()) right--
        if (left <= right) target.add(left..right)
    }

    private fun phraseKey(text: String) =
        text.filter(Char::isLetterOrDigit).lowercase().replace('\u0451', '\u0435')

    companion object {
        const val MAX_STORED_RESULTS = 32
        const val MAX_ASSIGN_STEPS = 4_096
        const val DEFAULT_ASSIGN_BUDGET_NS = 5_000_000L
        private val sentenceBreak = Regex("""(?<=[.!?…;\n])\s+|\n+""")
        private val clauseBreak = Regex("""(?:\s+[—–-]\s+|:\s*|,\s+)""")
        private val negationWord = Regex("""(?iu)(?<!\p{L})(?:не|нет|ни|без|неправда|отмена|not|no|never|without)(?!\p{L})""")
        private val retractionStart = Regex("""(?iu)^\s*[,:;—–-]?\s*(?:нет|неправда|ошибка|отмена|no|never)(?!\p{L})""")
    }
}

internal fun AgentTab.previousWork(): List<CallTaskRef> =
    transcript.asReversed().asSequence().mapNotNull { it.call }
        .flatMap { it.tasks.asReversed().asSequence() }.distinctBy { it.id }.toList()

internal class CallHistory(
    private val state: AssistantState,
    tab: AgentTab,
    private val live: (String) -> CallWork?,
) {
    private val runs = state.runs.asSequence().filter {
        it.isCallTask && it.ownerGeneration == state.ownerGeneration && it.agentBin == tab.bin
    }.associateBy { it.taskId }
    private val reviews = state.followThrough.attempts.values.mapNotNull { attempt ->
        if (attempt.ownerGeneration != state.ownerGeneration || attempt.chat != tab.followKey ||
            attempt.bin != tab.bin || attempt.reviewedRevision == null
        ) return@mapNotNull null
        val task = state.tasks[attempt.taskId] ?: return@mapNotNull null
        if (task.targetChat != tab.followKey || task.targetAgentBin != tab.bin ||
            task.blockReason == TaskBlockReason.SOURCE_REVOKED ||
            attempt.reviewedRevision != (task.result?.resultRevision ?: 0L)
        ) return@mapNotNull null
        val sourceIds = task.sourceRefs.map { it.sourceId } + listOfNotNull(attempt.sourceId)
        if (!sourceIds.all { id ->
                val source = state.sources[id]
                source != null && source.enabled && source.availability == TaskSourceAvailability.AVAILABLE &&
                    (source.targetChat == null || source.targetChat == tab.followKey) &&
                    (source.targetAgentBin == null || source.targetAgentBin == tab.bin)
            }
        ) return@mapNotNull null
        followSuggestionTaskId(attempt.promptId) to attempt
    }.toMap()
    private val refs = tab.previousWork().filter { it.id in reviews || it.id in runs && it.id in state.tasks }

    private fun taskOf(ref: CallTaskRef) = state.tasks.getValue(reviews[ref.id]?.taskId ?: ref.id)

    val ids get() = refs.mapTo(mutableSetOf()) { it.id }

    fun control(id: String, op: String): String {
        if (refs.none { it.id == id } || runs[id]?.isActive != true) return "unknown_task"
        return live(id)?.control(op) ?: "inactive"
    }

    fun activeReferences(limit: Int = 6, exclude: Set<String> = emptySet()): JSONArray {
        val rows = JSONArray()
        for (ref in refs) {
            if (rows.length() >= limit) break
            if (ref.id in exclude) continue
            val run = runs[ref.id] ?: continue
            if (!run.isActive) continue
            val work = live(ref.id)
            if (work?.ended == true) continue
            val task = state.tasks.getValue(ref.id)
            val stage = work?.currentStage() ?: when (task.status) {
                TaskStatus.Paused -> "paused"
                TaskStatus.NeedsInput -> "needs_input"
                else -> "running"
            }
            val version = work?.version ?: (task.revision - 1L).coerceAtLeast(0L).toInt()
            val row = JSONObject()
                .put("task_id", ref.id)
                .put("version", version)
                .put("topic", safeData(work?.goal ?: task.goal, 120))
                .put("status", stage)
                .put("source", "prior_call")
            if (work?.hasPendingUpdate == true) row.put("update_queued", true)
            if (work?.waiting == true) row.put("waiting_for_owner", true)
            rows.put(row)
        }
        return rows
    }

    fun status(id: String): JSONObject? = refs.firstOrNull { it.id == id }?.let(::row)

    private fun row(ref: CallTaskRef): JSONObject {
        val task = taskOf(ref)
        reviews[ref.id]?.let { attempt ->
            val summary = task.result?.summary?.let { safeData(it, 320) }?.takeIf(String::isNotBlank)
            val outcome = if (attempt.stage == FollowAttemptStage.Confirmed && summary != null &&
                task.hasVerifiedResult && task.result?.partial != true
            ) CallOutcome(CallState.Finished, detail = summary)
            else CallOutcome(CallState.Unconfirmed, reason = "no_verified_outcome")
            return outcome.message(ref.id).put("goal", safeData(task.goal, 180))
                .put("playback", ref.playback.name.lowercase()).put("updated_at_ms", attempt.updatedAtMs)
                .put("version", attempt.reviewedRevision).put("remaining", false)
        }
        val run = runs.getValue(ref.id)
        val observation = task.result?.summary?.let { safeData(it, 320) }?.takeIf { it.isNotBlank() }
        val blocker = task.blockDetail?.let { safeData(it, 240) }?.takeIf { it.isNotBlank() }
        val reasonText = task.blockDetail?.let { safeData(it, 640) }?.takeIf { it.isNotBlank() }
            ?: task.blockReason.takeIf { it != TaskBlockReason.NONE }?.name?.lowercase()
        val liveWork = if (run.isActive) live(ref.id)?.takeUnless { it.ended } else null
        val value = when {
            run.isActive -> liveWork?.let { work ->
                runCatching { JSONObject(work.control("status")) }.getOrNull()?.put("remaining", true)
            } ?: JSONObject().put("status", when (task.status) {
                TaskStatus.Paused -> "paused"
                TaskStatus.NeedsInput -> "needs_input"
                else -> "running"
            }).put("remaining", true).put("has_step_detail", false).apply {
                if (observation != null) {
                    put("achieved", observation)
                    put("partial", true)
                }
                if (reasonText != null) put("reason", reasonText)
            }
            run.status == TaskRunStatus.CANCELLED -> CallOutcome(CallState.Cancelled).message(ref.id)
            run.status == TaskRunStatus.SUCCEEDED && observation != null ->
                CallOutcome(CallState.Finished, observation).message(ref.id).apply {
                    if (task.result?.partial == true) put("partial", true)
                }
            run.status == TaskRunStatus.PARTIAL -> CallOutcome(
                if (ref.outcome == CallState.Submitted.wire) CallState.Submitted else CallState.Partial,
                observation,
                reason = if (observation == null) reasonText else null,
            ).message(ref.id).apply {
                if (ref.outcome != CallState.Submitted.wire) put("partial", true)
                if (blocker != null) put("blocker", blocker)
            }
            run.status == TaskRunStatus.FAILED -> CallOutcome(CallState.Failed, blocker ?: reasonText).message(ref.id).apply {
                if (observation != null) {
                    put("achieved", observation)
                    put("partial", true)
                }
            }
            else -> CallOutcome(
                CallState.Unconfirmed,
                reasonText ?: if (run.status == TaskRunStatus.SUCCEEDED) "details_unavailable" else null,
            ).message(ref.id).apply {
                if (observation != null) {
                    put("achieved", observation)
                    put("partial", true)
                }
            }
        }
        if (run.decisions.isNotEmpty()) {
            val outstanding = run.decisions.filter { it.stage == DecisionStage.Unconfirmed || it.stage == DecisionStage.Failed }
            value.put("decisions", run.decisions.size)
                .put("verified", run.decisions.count { it.stage == DecisionStage.Verified })
                .put("in_progress", run.decisions.count { it.stage == DecisionStage.Checking })
                .put("queued", run.decisions.count { it.stage == DecisionStage.Queued })
            if (!run.isActive) value.put("check_before_retry", JSONArray(outstanding.take(3).map {
                JSONObject().put("subject", safeData(it.subject, 180)).put("choice", safeData(it.choice, 120))
                    .put("stage", it.stage.name)
            }))
        }
        return value.put("task_id", ref.id).put("goal", safeData(task.goal, 180))
            .put("playback", ref.playback.name.lowercase()).put("updated_at_ms", task.updatedAtMs)
    }

    fun page(query: String? = null, page: Int = 0, limit: Int = 6): JSONObject {
        val rows = refs.asSequence().filter {
            val task = taskOf(it)
            query == null || safeData(task.goal, 640).contains(query, true) ||
                safeData(task.result?.summary.orEmpty(), 320).contains(query, true)
        }.drop((page.toLong() * limit).coerceIn(0L, refs.size.toLong()).toInt()).take(limit + 1).toList()
        return JSONObject().put("status", if (rows.isEmpty()) "empty" else "available")
            .put("older", rows.size > limit).put("tasks", JSONArray(rows.take(limit).map(::row)))
    }
}
