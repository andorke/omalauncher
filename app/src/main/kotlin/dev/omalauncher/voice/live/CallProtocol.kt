package dev.omalauncher.voice.live

import org.json.JSONObject

internal enum class OutgoingKind {
    Create,
    Cancel,
    Truncate,
    TruncateDelete,
    RevokeDelete,
    Delete,
    Context,
    Screen,
    SessionCritical,
    SessionOptional,
    InputClear,
    FunctionOutput,
}

internal sealed class ProtocolErrorAction {
    data object AuthFatal : ProtocolErrorAction()
    data object SessionFatal : ProtocolErrorAction()
    data object CancelIgnored : ProtocolErrorAction()
    data object AuxIgnored : ProtocolErrorAction()
    data object StaleIgnored : ProtocolErrorAction()
    data class ContextFailed(val itemId: String?) : ProtocolErrorAction()
    data class CreateRejected(val serial: Int) : ProtocolErrorAction()
    data class TruncateRejected(val itemId: String) : ProtocolErrorAction()
    data class HistoryFatal(val reason: String) : ProtocolErrorAction()
    data object Fatal : ProtocolErrorAction()
}

internal class CallProtocol(
    private val now: () -> Long,
    private val createTimeoutMs: Long = CREATE_TIMEOUT_MS,
    private val truncateTimeoutMs: Long = TRUNCATE_TIMEOUT_MS,
    private val deleteTimeoutMs: Long = DELETE_TIMEOUT_MS,
    private val responseTimeoutMs: Long = RESPONSE_TIMEOUT_MS,
    private val sessionTimeoutMs: Long = SESSION_TIMEOUT_MS,
) {
    private data class TrackedEvent(
        val eventId: String,
        val kind: OutgoingKind,
        val serial: Int = 0,
        val itemId: String? = null,
        val responseId: String? = null,
    )

    private data class PendingCreate(
        val eventId: String,
        val serial: Int,
        val deadlineMs: Long,
    )

    private enum class HistoryStage { Truncating, Deleting }

    private data class HistoryWait(
        val itemId: String,
        val eventId: String,
        val stage: HistoryStage,
        val kind: OutgoingKind,
        val deadlineMs: Long,
    )

    private data class SessionWait(
        val eventId: String,
        val kind: OutgoingKind,
        val locked: Boolean,
        val expectedInstructions: String?,
        val expectedTools: List<String>?,
        val expectedNoiseReduction: String?,
        val deadlineMs: Long,
    )

    private var seq = 0L
    private val tracked = linkedMapOf<String, TrackedEvent>()
    private val retired = ArrayDeque<String>()
    private val retiredSet = mutableSetOf<String>()
    private var pendingCreate: PendingCreate? = null
    private var activeResponseId: String? = null
    private var responseDeadlineMs = 0L
    private val historyWaits = linkedMapOf<String, HistoryWait>()
    private val sessionWaits = ArrayDeque<SessionWait>()

    val historyBlocked get() = historyWaits.isNotEmpty()
    val sessionBlocked get() = sessionWaits.any { it.locked }
    val awaitingCreate get() = pendingCreate != null
    val pendingCreateSerial get() = pendingCreate?.serial

    fun nextEventId(prefix: String = "evt"): String = "$prefix-${++seq}"

    fun attachEventId(message: JSONObject, prefix: String = "evt"): String {
        val existing = message.optString("event_id")
        if (existing.isNotEmpty()) return existing
        val id = nextEventId(prefix)
        message.put("event_id", id)
        return id
    }

    private fun putTracked(entry: TrackedEvent) {
        if (tracked.size >= MAX_TRACKED) {
            val victim = tracked.values.firstOrNull { candidate ->
                candidate.eventId != pendingCreate?.eventId &&
                    historyWaits.values.none { it.eventId == candidate.eventId } &&
                    sessionWaits.none { it.eventId == candidate.eventId }
            }
            if (victim != null) tracked.remove(victim.eventId)
        }
        tracked[entry.eventId] = entry
    }

    private fun retire(eventId: String) {
        tracked.remove(eventId)
        if (eventId.isEmpty() || !retiredSet.add(eventId)) return
        if (retired.size >= MAX_RETIRED) retiredSet.remove(retired.removeFirst())
        retired.addLast(eventId)
    }

    private fun enqueueSessionWait(eventId: String, message: JSONObject, kind: OutgoingKind, locked: Boolean) {
        if (sessionWaits.size >= MAX_SESSION_WAITS) {
            val victim = sessionWaits.firstOrNull { it.kind == OutgoingKind.SessionOptional }
            if (victim != null) {
                sessionWaits.remove(victim)
                retire(victim.eventId)
            }
        }
        val session = message.optJSONObject("session")
        val expectedInstructions = session?.takeIf { !it.isNull("instructions") }
            ?.optString("instructions")?.trim()?.takeIf { it.isNotEmpty() }
        val expectedTools = session?.optJSONArray("tools")?.let { tools ->
            List(tools.length()) { index -> tools.optJSONObject(index)?.optString("name").orEmpty() }
        }
        val expectedNoiseReduction = session?.optJSONObject("audio")
            ?.optJSONObject("input")
            ?.optJSONObject("noise_reduction")
            ?.takeIf { !it.isNull("type") }
            ?.optString("type")?.takeIf { it.isNotEmpty() }
        sessionWaits.addLast(
            SessionWait(
                eventId = eventId,
                kind = kind,
                locked = locked,
                expectedInstructions = expectedInstructions,
                expectedTools = expectedTools,
                expectedNoiseReduction = expectedNoiseReduction,
                deadlineMs = now() + sessionTimeoutMs,
            ),
        )
    }

    private fun matchesSessionWait(wait: SessionWait, session: JSONObject?): Boolean {
        val actualInstructions = session?.takeIf { !it.isNull("instructions") }
            ?.optString("instructions")?.trim()?.takeIf { it.isNotEmpty() }
        val actualTools = session?.optJSONArray("tools")?.let { tools ->
            List(tools.length()) { index -> tools.optJSONObject(index)?.optString("name").orEmpty() }
        }
        val input = session?.optJSONObject("audio")?.optJSONObject("input")
        val hasNoiseReduction = input != null && input.has("noise_reduction")
        val actualNoiseReduction = input?.optJSONObject("noise_reduction")
            ?.takeIf { !it.isNull("type") }
            ?.optString("type")?.takeIf { it.isNotEmpty() }
        if (wait.locked) {
            if (wait.expectedTools == null || actualTools != wait.expectedTools) return false
            if (wait.expectedInstructions == null || actualInstructions != wait.expectedInstructions) return false
            if (wait.expectedNoiseReduction != null && hasNoiseReduction && actualNoiseReduction != wait.expectedNoiseReduction) {
                return false
            }
            return true
        }
        if (wait.expectedNoiseReduction != null && hasNoiseReduction && actualNoiseReduction != wait.expectedNoiseReduction) {
            return false
        }
        if (wait.expectedTools != null && actualTools != null && actualTools != wait.expectedTools) {
            return false
        }
        if (wait.expectedInstructions != null && actualInstructions != null && actualInstructions != wait.expectedInstructions) {
            return false
        }
        return true
    }

    fun track(
        message: JSONObject,
        kind: OutgoingKind,
        serial: Int = 0,
        itemId: String? = null,
        responseId: String? = null,
        prefix: String = "evt",
    ): String {
        val id = attachEventId(message, prefix)
        putTracked(TrackedEvent(id, kind, serial, itemId, responseId))
        if (kind == OutgoingKind.SessionCritical || kind == OutgoingKind.SessionOptional) {
            enqueueSessionWait(id, message, kind, locked = false)
        }
        return id
    }

    fun beginSessionUpdate(
        message: JSONObject,
        kind: OutgoingKind,
        locked: Boolean = false,
        prefix: String = "sess",
    ): String {
        require(kind == OutgoingKind.SessionCritical || kind == OutgoingKind.SessionOptional)
        val id = attachEventId(message, prefix)
        putTracked(TrackedEvent(id, kind))
        enqueueSessionWait(id, message, kind, locked)
        return id
    }

    fun beginCreate(message: JSONObject, serial: Int): String {
        val id = attachEventId(message, "create")
        val entry = TrackedEvent(id, OutgoingKind.Create, serial = serial)
        putTracked(entry)
        pendingCreate = PendingCreate(id, serial, now() + createTimeoutMs)
        return id
    }

    fun cancelLocalCreate(eventId: String) {
        if (pendingCreate?.eventId == eventId) pendingCreate = null
        retire(eventId)
    }

    fun onResponseCreated(responseId: String) {
        pendingCreate?.let { retire(it.eventId) }
        pendingCreate = null
        activeResponseId = responseId
        responseDeadlineMs = now() + responseTimeoutMs
    }

    fun touchResponse(responseId: String) {
        if (activeResponseId == responseId) responseDeadlineMs = now() + responseTimeoutMs
    }

    fun onResponseDone(responseId: String) {
        if (activeResponseId == responseId) {
            activeResponseId = null
            responseDeadlineMs = 0L
        }
        val cancelIds = tracked.values.filter { it.kind == OutgoingKind.Cancel && it.responseId == responseId }
            .map { it.eventId }
        cancelIds.forEach(::retire)
    }

    fun beginTruncate(message: JSONObject, itemId: String): String {
        val id = attachEventId(message, "trunc")
        putTracked(TrackedEvent(id, OutgoingKind.Truncate, itemId = itemId))
        historyWaits[itemId] = HistoryWait(itemId, id, HistoryStage.Truncating, OutgoingKind.Truncate, now() + truncateTimeoutMs)
        return id
    }

    fun beginTruncateDelete(message: JSONObject, itemId: String): String {
        val id = attachEventId(message, "tdel")
        putTracked(TrackedEvent(id, OutgoingKind.TruncateDelete, itemId = itemId))
        historyWaits[itemId] = HistoryWait(itemId, id, HistoryStage.Deleting, OutgoingKind.TruncateDelete, now() + deleteTimeoutMs)
        return id
    }

    fun isDeleting(itemId: String): Boolean = historyWaits[itemId]?.stage == HistoryStage.Deleting

    fun beginRevokeDelete(message: JSONObject, itemId: String): String {
        val id = attachEventId(message, "rdel")
        putTracked(TrackedEvent(id, OutgoingKind.RevokeDelete, itemId = itemId))
        historyWaits[itemId] = HistoryWait(itemId, id, HistoryStage.Deleting, OutgoingKind.RevokeDelete, now() + deleteTimeoutMs)
        return id
    }

    fun onTruncated(itemId: String): Boolean {
        val wait = historyWaits[itemId]
        if (wait != null && wait.stage == HistoryStage.Truncating) {
            historyWaits.remove(itemId)
            retire(wait.eventId)
            return true
        }
        return false
    }

    fun onDeletedKind(itemId: String): OutgoingKind? {
        val wait = historyWaits[itemId]
        if (wait != null && wait.stage == HistoryStage.Deleting) {
            historyWaits.remove(itemId)
            retire(wait.eventId)
            return wait.kind
        }
        val auxIds = tracked.values.filter { it.kind == OutgoingKind.Delete && it.itemId == itemId }.map { it.eventId }
        auxIds.forEach(::retire)
        return null
    }

    fun onDeleted(itemId: String): Boolean = onDeletedKind(itemId) != null

    fun onItemCreated(itemId: String) {
        val ids = tracked.values.filter {
            (it.kind == OutgoingKind.Context || it.kind == OutgoingKind.Screen || it.kind == OutgoingKind.FunctionOutput) &&
                it.itemId == itemId
        }.map { it.eventId }
        ids.forEach(::retire)
    }

    fun onSessionUpdated(session: JSONObject? = null): Boolean {
        val head = sessionWaits.firstOrNull() ?: return false
        if (!matchesSessionWait(head, session)) return false
        sessionWaits.removeFirst()
        retire(head.eventId)
        return true
    }

    fun onInputCleared() {
        val ids = tracked.values.filter { it.kind == OutgoingKind.InputClear }.map { it.eventId }
        ids.forEach(::retire)
    }

    fun classifyError(error: JSONObject?): ProtocolErrorAction {
        val code = error?.optString("code").orEmpty()
        val type = error?.optString("type").orEmpty()
        val eventId = error?.optString("event_id").orEmpty()
        if (code in authCodes || type == "authentication_error") return ProtocolErrorAction.AuthFatal
        if (code in sessionCodes) return ProtocolErrorAction.SessionFatal
        if (code == "response_cancel_not_active") {
            if (eventId.isNotEmpty()) retire(eventId)
            return ProtocolErrorAction.CancelIgnored
        }
        if (eventId.isEmpty()) return ProtocolErrorAction.Fatal
        val entry = tracked[eventId]
        if (entry == null) {
            if (eventId in retiredSet) return ProtocolErrorAction.StaleIgnored
            if (eventId.startsWith("discard-") || eventId.startsWith("screen-")) return ProtocolErrorAction.AuxIgnored
            return ProtocolErrorAction.Fatal
        }
        retire(eventId)
        return when (entry.kind) {
            OutgoingKind.Cancel -> ProtocolErrorAction.CancelIgnored
            OutgoingKind.Delete, OutgoingKind.InputClear -> ProtocolErrorAction.AuxIgnored
            OutgoingKind.SessionOptional -> {
                sessionWaits.removeAll { it.eventId == eventId }
                ProtocolErrorAction.AuxIgnored
            }
            OutgoingKind.Context, OutgoingKind.Screen, OutgoingKind.FunctionOutput ->
                ProtocolErrorAction.ContextFailed(entry.itemId)
            OutgoingKind.SessionCritical -> {
                sessionWaits.removeAll { it.eventId == eventId }
                ProtocolErrorAction.Fatal
            }
            OutgoingKind.Create -> {
                val pending = pendingCreate
                if (pending != null && pending.eventId == eventId) {
                    pendingCreate = null
                    ProtocolErrorAction.CreateRejected(entry.serial)
                } else {
                    ProtocolErrorAction.StaleIgnored
                }
            }
            OutgoingKind.Truncate -> {
                val wait = historyWaits[entry.itemId]
                if (wait != null && wait.eventId == eventId && wait.stage == HistoryStage.Truncating) {
                    ProtocolErrorAction.TruncateRejected(wait.itemId)
                } else {
                    ProtocolErrorAction.StaleIgnored
                }
            }
            OutgoingKind.TruncateDelete, OutgoingKind.RevokeDelete -> {
                val wait = historyWaits[entry.itemId]
                if (wait != null && wait.eventId == eventId && wait.stage == HistoryStage.Deleting) {
                    historyWaits.remove(wait.itemId)
                    ProtocolErrorAction.HistoryFatal("history-error")
                } else {
                    ProtocolErrorAction.StaleIgnored
                }
            }
        }
    }

    fun isAuthFailureCode(code: String) = code in authCodes
    fun isSessionFailureCode(code: String) = code in sessionCodes

    fun checkTimeout(): String? {
        val t = now()
        val lockedSession = sessionWaits.firstOrNull { it.locked && t >= it.deadlineMs }
        if (lockedSession != null) return "session-lost"
        val trunc = historyWaits.values.firstOrNull { t >= it.deadlineMs }
        if (trunc != null) {
            return if (trunc.stage == HistoryStage.Truncating) "truncate-timeout" else "history-timeout"
        }
        val create = pendingCreate
        if (create != null && t >= create.deadlineMs) return "create-timeout"
        if (activeResponseId != null && responseDeadlineMs > 0L && t >= responseDeadlineMs) return "response-timeout"
        return null
    }

    fun clear() {
        tracked.clear()
        retired.clear()
        retiredSet.clear()
        pendingCreate = null
        activeResponseId = null
        responseDeadlineMs = 0L
        historyWaits.clear()
        sessionWaits.clear()
    }

    companion object {
        const val MAX_TRACKED = 128
        const val MAX_RETIRED = 64
        const val MAX_SESSION_WAITS = 32
        const val CREATE_TIMEOUT_MS = 10_000L
        const val TRUNCATE_TIMEOUT_MS = 4_000L
        const val DELETE_TIMEOUT_MS = 4_000L
        const val SESSION_TIMEOUT_MS = 4_000L
        const val RESPONSE_TIMEOUT_MS = 45_000L

        private val authCodes = setOf(
            "invalid_api_key",
            "authentication_error",
            "insufficient_quota",
            "account_deactivated",
            "billing_hard_limit_reached",
        )
        private val sessionCodes = setOf(
            "session_expired",
            "session_not_found",
            "invalid_session",
        )
    }
}
