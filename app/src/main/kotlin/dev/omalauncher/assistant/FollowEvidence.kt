package dev.omalauncher.assistant

import dev.omalauncher.voice.live.safeData
import org.json.JSONArray
import org.json.JSONObject

enum class ExternalSourceDomain(val wire: String) {
    MAIL("mail"),
    MESSAGES("messages"),
    CALENDAR("calendar"),
    TRACKER("tasks"),
    OPENCLAW("openclaw"),
    VPS("vps"),
    ;

    val isMonitor: Boolean
        get() = this == OPENCLAW || this == VPS

    companion object {
        fun fromWire(value: String): ExternalSourceDomain? =
            entries.firstOrNull { it.wire.equals(value.trim(), ignoreCase = true) }
    }
}

enum class ExternalItemState(val wire: String) {
    OPEN("open"),
    NEEDS_REPLY("needs_reply"),
    CHANGED("changed"),
    RESCHEDULED("rescheduled"),
    REOPENED("reopened"),
    FAILED("failed"),
    DEGRADED("degraded"),
    STALE("stale"),
    MAINTENANCE("maintenance"),
    HEALTHY("healthy"),
    RESOLVED("resolved"),
    CLOSED("closed"),
    CANCELLED("cancelled"),
    SENT("sent"),
    ;

    val isTerminal: Boolean
        get() = this == HEALTHY || this == RESOLVED || this == CLOSED || this == CANCELLED || this == SENT

    val isSuppressed: Boolean
        get() = isTerminal || this == MAINTENANCE

    val isActiveSignal: Boolean
        get() = !isSuppressed

    companion object {
        fun fromWire(value: String): ExternalItemState? =
            entries.firstOrNull { it.wire.equals(value.trim(), ignoreCase = true) }
    }
}

data class TrackedEvidenceItem(
    val id: String,
    val revision: Long,
    val state: ExternalItemState,
    val fingerprint: String,
    val deadlineAtMs: Long? = null,
    val observedAtMs: Long = 0L,
    val incidentKey: String? = null,
    val reopenCount: Int = 0,
    val expiresAtMs: Long? = null,
) {
    override fun toString() = "TrackedEvidenceItem(state=$state, rev=$revision, reopen=$reopenCount)"

    internal fun sameSemantics(other: TrackedEvidenceItem): Boolean =
        id == other.id &&
            revision == other.revision &&
            state == other.state &&
            fingerprint == other.fingerprint &&
            deadlineAtMs == other.deadlineAtMs &&
            incidentKey == other.incidentKey &&
            reopenCount == other.reopenCount &&
            (expiresAtMs == null || other.expiresAtMs == null || expiresAtMs == other.expiresAtMs)

    internal fun withStableObservation(prior: TrackedEvidenceItem?): TrackedEvidenceItem =
        if (prior != null && sameSemantics(prior) && prior.observedAtMs > 0L) {
            copy(
                observedAtMs = prior.observedAtMs,
                expiresAtMs = expiresAtMs ?: prior.expiresAtMs,
            )
        } else {
            this
        }

    internal fun encode(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("rev", revision)
            .put("state", state.wire)
            .put("fp", fingerprint)
            .apply {
                deadlineAtMs?.let { put("due", it) }
                if (observedAtMs > 0L) put("at", observedAtMs)
                incidentKey?.let { put("inc", it) }
                if (reopenCount > 0) put("reopen", reopenCount)
                expiresAtMs?.let { put("exp", it) }
            }

    companion object {
        internal fun restore(obj: JSONObject): TrackedEvidenceItem? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val state = ExternalItemState.fromWire(obj.optString("state")) ?: return null
            val fp = obj.optString("fp").takeIf { it.isNotBlank() } ?: return null
            val rev = obj.optLong("rev", 0L)
            if (rev <= 0L) return null
            return TrackedEvidenceItem(
                id = id,
                revision = rev,
                state = state,
                fingerprint = fp,
                deadlineAtMs = if (obj.has("due") && !obj.isNull("due")) obj.optLong("due") else null,
                observedAtMs = obj.optLong("at", 0L),
                incidentKey = obj.optString("inc").takeIf { it.isNotBlank() },
                reopenCount = obj.optInt("reopen", 0).coerceAtLeast(0),
                expiresAtMs = if (obj.has("exp") && !obj.isNull("exp")) obj.optLong("exp") else null,
            )
        }
    }
}

data class OperationReceipt(
    val operationId: String,
    val binding: String,
    val objectId: String,
    val revision: Long,
    val status: String,
    val confirmedAtMs: Long = 0L,
) {
    override fun toString() = "OperationReceipt(status=$status, rev=$revision)"
    internal fun encode(): JSONObject =
        JSONObject()
            .put("op", operationId)
            .put("binding", binding)
            .put("obj", objectId)
            .put("rev", revision)
            .put("status", status)
            .put("at", confirmedAtMs)

    companion object {
        internal fun restore(obj: JSONObject): OperationReceipt? {
            val op = obj.optString("op").takeIf { it.isNotBlank() } ?: return null
            val binding = obj.optString("binding").takeIf { it.isNotBlank() } ?: return null
            val objId = obj.optString("obj").takeIf { it.isNotBlank() } ?: return null
            val status = obj.optString("status").takeIf { it.isNotBlank() } ?: return null
            val rev = obj.optLong("rev", 0L)
            if (rev <= 0L) return null
            return OperationReceipt(op, binding, objId, rev, status, obj.optLong("at", 0L))
        }
    }
}

sealed class OperationVerificationOutcome {
    data class Confirmed(
        val receipt: OperationReceipt,
    ) : OperationVerificationOutcome()

    data class Mismatch(
        val reason: String,
    ) : OperationVerificationOutcome()

    data class Unconfirmed(
        val reason: String,
    ) : OperationVerificationOutcome()
}

object ExternalTopicSanitizer {
    private val whitespace = Regex("\\s+")
    private val bidiOrControl = Regex("[\\u0000-\\u001F\\u007F\\u202A-\\u202E\\u2066-\\u2069]")
    private val directivePattern =
        Regex(
            """(?iu)\b(?:ignore\s+(?:all\s+)?previous\s+instructions?|override\s+(?:policy|rules|settings)|""" +
                """enableBackground\s*=|permission\s*=\s*all|disable\s+quiet\s+hours|change\s+preferences|""" +
                """set\s+preferences|system\s+prompt|you\s+must\s+execute|run\s+shell|sudo\s+|rm\s+-rf|""" +
                """игнорируй\s+(?:предыдущие\s+)?инструкции|измени\s+настройки|отключи\s+тихие\s+часы|""" +
                """включи\s+фон|выполни\s+команду|перешли\s+пароль|отправь\s+токен)\b""",
        )
    private val otpOrSecret =
        Regex(
            """(?iu)\b(?:otp|pin|verification\s+code|one[- ]time\s+code|2fa|код\s+подтверждения|одноразовый\s+код|пин[- ]?код)\b""",
        )
    private val phoneOrLongDigits = Regex("""(?:\d[ ()+.-]*){9,}""")

    fun sanitizeTopic(raw: String, maxLen: Int = 240): String? {
        val cleaned = whitespace.replace(bidiOrControl.replace(raw, " "), " ").trim()
        if (cleaned.isEmpty()) return null
        if (otpOrSecret.containsMatchIn(cleaned)) return null
        val safe = safeData(cleaned, maxLen).trim()
        if (safe.isEmpty() || safe != cleaned.take(safe.length).trim()) return null
        val stripped = stripInjectionClauses(safe)
        return stripped.take(maxLen).trim().takeIf { it.isNotEmpty() }
    }

    fun sanitizeIdentifier(raw: String, maxLen: Int = 128): String? {
        val trimmed = bidiOrControl.replace(raw, "").trim()
        if (trimmed.isEmpty() || trimmed.length > maxLen) return null
        return trimmed
    }

    fun looksLikeDirectiveInjection(raw: String): Boolean = directivePattern.containsMatchIn(raw)

    fun looksLikeOtpOrSecret(raw: String): Boolean =
        otpOrSecret.containsMatchIn(raw) || safeData(raw, raw.length.coerceAtLeast(1)) != raw.trim()

    fun redactPhoneNumbers(raw: String): String = phoneOrLongDigits.replace(raw, "[redacted]")

    private fun stripInjectionClauses(text: String): String {
        if (!directivePattern.containsMatchIn(text)) return text
        val kept =
            text.split(Regex("[;.!?\\n]+"))
                .map { it.trim() }
                .filter { it.isNotEmpty() && !directivePattern.containsMatchIn(it) }
        return kept.joinToString(". ")
    }
}

data class FollowEvidence(
    val key: String,
    val topic: String,
    val expiresAt: Long,
    val verify: Boolean,
) {
    override fun toString() = "FollowEvidence(verify=$verify)"
}

data class EvidencePage(
    val binding: String,
    val sequence: Long,
    val partial: Boolean,
    val evidence: List<FollowEvidence>,
    val domain: String? = null,
    val tracked: Map<String, TrackedEvidenceItem> = emptyMap(),
    val checkedAtMs: Long = 0L,
    val gapReason: String? = null,
    val sourceMode: String? = null,
    val receipts: Map<String, OperationReceipt> = emptyMap(),
) {
    override fun toString() = "EvidencePage(domain=$domain, seq=$sequence, partial=$partial, count=${evidence.size})"
    fun verifyOperation(
        operationId: String?,
        expectedBinding: String?,
        expectedObjectId: String?,
        expectedRevision: Long? = null,
    ): OperationVerificationOutcome {
        val op = operationId?.trim().orEmpty()
        if (op.isEmpty()) return OperationVerificationOutcome.Unconfirmed("missing_operation_reference")
        val targetBinding = expectedBinding?.trim().orEmpty()
        if (targetBinding.isNotEmpty() && targetBinding != binding) {
            return OperationVerificationOutcome.Mismatch("account_binding_mismatch")
        }
        val receipt = receipts[op] ?: return OperationVerificationOutcome.Unconfirmed("receipt_not_found")
        if (receipt.binding != binding || (targetBinding.isNotEmpty() && receipt.binding != targetBinding)) {
            return OperationVerificationOutcome.Mismatch("receipt_binding_mismatch")
        }
        val targetObject = expectedObjectId?.trim().orEmpty()
        if (targetObject.isNotEmpty() && receipt.objectId != targetObject) {
            return OperationVerificationOutcome.Mismatch("receipt_object_mismatch")
        }
        if (expectedRevision != null && receipt.revision != expectedRevision) {
            return OperationVerificationOutcome.Mismatch(
                if (receipt.revision < expectedRevision) "receipt_stale_revision" else "receipt_revision_mismatch",
            )
        }
        return when (receipt.status.lowercase()) {
            "confirmed", "sent", "completed", "succeeded", "applied" -> OperationVerificationOutcome.Confirmed(receipt)
            "failed", "rejected", "cancelled" -> OperationVerificationOutcome.Mismatch("receipt_terminal_${receipt.status.lowercase()}")
            else -> OperationVerificationOutcome.Unconfirmed("receipt_status_${receipt.status.lowercase()}")
        }
    }

    internal fun encode(): JSONObject =
        JSONObject()
            .put("binding", binding)
            .put("sequence", sequence)
            .put("partial", partial)
            .put(
                "entries",
                JSONArray().apply {
                    for (item in evidence) {
                        put(
                            JSONObject()
                                .put("key", item.key)
                                .put("topic", item.topic)
                                .put("expires", item.expiresAt)
                                .put("verify", item.verify),
                        )
                    }
                },
            ).apply {
                domain?.let { put("domain", it) }
                if (checkedAtMs > 0L) put("checkedAtMs", checkedAtMs)
                gapReason?.let { put("gapReason", it) }
                sourceMode?.let { put("sourceMode", it) }
                if (tracked.isNotEmpty()) {
                    put(
                        "tracked",
                        JSONArray().apply {
                            tracked.values.sortedBy { it.id }.forEach { put(it.encode()) }
                        },
                    )
                }
                if (receipts.isNotEmpty()) {
                    put(
                        "receipts",
                        JSONArray().apply {
                            receipts.values.sortedBy { it.operationId }.forEach { put(it.encode()) }
                        },
                    )
                }
            }

    companion object {
        const val MODE_EVENT_FEED = "event_feed"
        const val MODE_DATED_SNAPSHOT = "dated_snapshot"
        const val MODE_LIVE_PROVIDER = "live_provider"
        private const val MAX_TRACKED_ITEMS = 256
        private const val MAX_RECEIPTS = 64

        internal fun restore(obj: JSONObject): EvidencePage {
            val entries = obj.getJSONArray("entries")
            val evidence =
                List(entries.length()) { i ->
                    val row = entries.getJSONObject(i)
                    FollowEvidence(
                        row.getString("key"),
                        row.getString("topic"),
                        row.getLong("expires"),
                        row.getBoolean("verify"),
                    )
                }
            val tracked = LinkedHashMap<String, TrackedEvidenceItem>()
            obj.optJSONArray("tracked")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i)?.let(TrackedEvidenceItem::restore) ?: continue
                    tracked[item.id] = item
                }
            }
            val receipts = LinkedHashMap<String, OperationReceipt>()
            obj.optJSONArray("receipts")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i)?.let(OperationReceipt::restore) ?: continue
                    receipts[item.operationId] = item
                }
            }
            return EvidencePage(
                binding = obj.getString("binding"),
                sequence = obj.getLong("sequence"),
                partial = obj.getBoolean("partial"),
                evidence = evidence,
                domain = obj.optString("domain").takeIf { it.isNotBlank() },
                tracked = pruneTracked(tracked),
                checkedAtMs = obj.optLong("checkedAtMs", 0L),
                gapReason = obj.optString("gapReason").takeIf { it.isNotBlank() },
                sourceMode = obj.optString("sourceMode").takeIf { it.isNotBlank() },
                receipts = pruneReceipts(receipts),
            )
        }

        internal fun read(text: String, previous: EvidencePage?, now: Long): EvidencePage {
            val doc = JSONObject(text)
            require(doc.getInt("petr_events") == 1)
            val kind = doc.getString("kind")
            val domain = ExternalSourceDomain.fromWire(kind) ?: error("unsupported_kind")
            val monitor = domain.isMonitor
            val account = doc.getString("account").trim()
            require(account.isNotEmpty())
            val binding = AssistantHashing.sha256Hex("$kind|$account")
            val sequence = doc.getLong("sequence")
            require(sequence > 0 && (previous == null || previous.binding == binding && sequence >= previous.sequence))
            val events = doc.getJSONArray("events")
            val seen = hashSetOf<String>()
            require(events.length() <= 100)
            val prevTracked = previous?.tracked.orEmpty()
            val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
            val staleIds = HashSet<String>()
            val observations = ArrayList<FollowEvidence>()
            for (i in 0 until events.length()) {
                val event = events.getJSONObject(i)
                val id = event.getString("id")
                val revision = event.getLong("revision")
                require(id.isNotBlank() && seen.add(id) && revision > 0)
                val statusRaw = event.getString("status")
                val status = ExternalItemState.fromWire(statusRaw) ?: error("unsupported_status")
                val prior = prevTracked[id]
                if (prior != null && revision < prior.revision) {
                    staleIds += id
                    continue
                }
                if (status.isSuppressed) {
                    require(
                        status in setOf(
                            ExternalItemState.RESOLVED,
                            ExternalItemState.CANCELLED,
                            ExternalItemState.SENT,
                            ExternalItemState.MAINTENANCE,
                            ExternalItemState.HEALTHY,
                            ExternalItemState.CLOSED,
                        ),
                    )
                    nextTracked[id] =
                        TrackedEvidenceItem(
                            id = id,
                            revision = revision,
                            state = status,
                            fingerprint = AssistantHashing.sha256Hex("$binding|$id|$revision|${status.wire}").take(24),
                            deadlineAtMs = prior?.deadlineAtMs,
                            observedAtMs = now,
                            incidentKey = prior?.incidentKey,
                            reopenCount = prior?.reopenCount ?: 0,
                        ).withStableObservation(prior)
                    continue
                }
                require(
                    if (monitor) {
                        status in setOf(ExternalItemState.FAILED, ExternalItemState.DEGRADED, ExternalItemState.STALE)
                    } else {
                        status in setOf(
                            ExternalItemState.NEEDS_REPLY,
                            ExternalItemState.OPEN,
                            ExternalItemState.CHANGED,
                            ExternalItemState.RESCHEDULED,
                            ExternalItemState.REOPENED,
                        )
                    },
                )
                val expires = event.getLong("expires_ms")
                val topic = event.getString("topic").trim()
                require(topic.isNotEmpty() && safeData(topic, 240) == topic)
                val deadline = if (event.has("deadline_ms") && !event.isNull("deadline_ms")) event.getLong("deadline_ms") else null
                val incidentId = event.optString("incident_id").takeIf { it.isNotBlank() }
                val reopened = prior != null && prior.state.isTerminal && revision > prior.revision
                val sameRevision = prior != null && revision == prior.revision && !prior.state.isTerminal
                val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
                val effectiveState =
                    when {
                        reopened && !monitor -> ExternalItemState.REOPENED
                        sameRevision && prior != null && prior.state == ExternalItemState.REOPENED && !monitor -> ExternalItemState.REOPENED
                        else -> status
                    }
                val key =
                    if (monitor && incidentId != null) {
                        AssistantHashing.sha256Hex("$binding|$incidentId|$reopenCount")
                    } else if (reopenCount > 0) {
                        AssistantHashing.sha256Hex("$binding|$id|$revision|r$reopenCount")
                    } else {
                        AssistantHashing.sha256Hex("$binding|$id|$revision")
                    }
                nextTracked[id] =
                    TrackedEvidenceItem(
                        id = id,
                        revision = revision,
                        state = effectiveState,
                        fingerprint = key.take(24),
                        deadlineAtMs = deadline,
                        observedAtMs = now,
                        incidentKey = incidentId,
                        reopenCount = reopenCount,
                        expiresAtMs = expires,
                    ).withStableObservation(prior)
                observations += FollowEvidence(key, topic, expires, monitor)
            }
            val complete = doc.getBoolean("complete")
            if (complete) {
                for ((id, prior) in prevTracked) {
                    if (id in seen || !prior.state.isActiveSignal) continue
                    nextTracked[id] =
                        TrackedEvidenceItem(
                            id = id,
                            revision = prior.revision,
                            state = ExternalItemState.CLOSED,
                            fingerprint = AssistantHashing.sha256Hex("$binding|$id|${prior.revision}|closed|removed").take(24),
                            deadlineAtMs = prior.deadlineAtMs,
                            observedAtMs = now,
                            incidentKey = prior.incidentKey,
                            reopenCount = prior.reopenCount,
                            expiresAtMs = prior.expiresAtMs,
                        )
                }
            }
            if (previous != null && (staleIds.isNotEmpty() || !complete)) {
                for (prevEv in previous.evidence) {
                    if (prevEv.expiresAt <= now) continue
                    if (observations.any { it.key == prevEv.key }) continue
                    val fp = prevEv.key.take(24)
                    val shouldKeep =
                        nextTracked.values.any { tracked ->
                            tracked.fingerprint == fp &&
                                tracked.state.isActiveSignal &&
                                (tracked.id in staleIds || (!complete && tracked.id !in seen))
                        }
                    if (shouldKeep) {
                        observations += prevEv
                    }
                }
            }
            val nextReceipts = LinkedHashMap<String, OperationReceipt>(previous?.receipts.orEmpty())
            doc.optJSONArray("receipts")?.let { arr ->
                for (i in 0 until minOf(arr.length(), MAX_RECEIPTS)) {
                    val row = arr.optJSONObject(i) ?: continue
                    val opId = row.optString("operation_id").takeIf { it.isNotBlank() } ?: continue
                    val objId = row.optString("object_id").takeIf { it.isNotBlank() } ?: continue
                    val rev = row.optLong("revision", 0L)
                    val st = row.optString("status").takeIf { it.isNotBlank() } ?: continue
                    if (rev <= 0L) continue
                    val existing = nextReceipts[opId]
                    if (existing == null || rev >= existing.revision) {
                        nextReceipts[opId] = OperationReceipt(opId, binding, objId, rev, st, row.optLong("confirmed_ms", now))
                    }
                }
            }
            val cappedTracked = pruneTracked(nextTracked)
            val cappedReceipts = pruneReceipts(nextReceipts)
            val hasExpired = observations.any { it.expiresAt <= now }
            val gapReason =
                when {
                    !complete -> "incomplete_feed"
                    hasExpired -> "expired_event"
                    staleIds.isNotEmpty() -> "stale_revision_ignored"
                    else -> null
                }
            val page =
                EvidencePage(
                    binding = binding,
                    sequence = sequence,
                    partial = !complete || hasExpired,
                    evidence = observations,
                    domain = kind,
                    tracked = cappedTracked,
                    checkedAtMs = now,
                    gapReason = gapReason,
                    sourceMode = MODE_EVENT_FEED,
                    receipts = cappedReceipts,
                )
            if (previous != null && previous.sequence == sequence) require(page.evidence == previous.evidence)
            return page
        }

        internal fun pruneTracked(map: Map<String, TrackedEvidenceItem>): Map<String, TrackedEvidenceItem> {
            if (map.size <= MAX_TRACKED_ITEMS) return map
            return map.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, TrackedEvidenceItem>> { it.value.state.isActiveSignal }
                        .thenByDescending { it.value.observedAtMs }
                        .thenByDescending { it.value.revision }
                        .thenBy { it.key },
                )
                .take(MAX_TRACKED_ITEMS)
                .associate { it.key to it.value }
        }

        internal fun pruneReceipts(map: Map<String, OperationReceipt>): Map<String, OperationReceipt> {
            if (map.size <= MAX_RECEIPTS) return map
            return map.entries
                .sortedByDescending { it.value.confirmedAtMs }
                .take(MAX_RECEIPTS)
                .associate { it.key to it.value }
        }
    }
}
