package dev.omalauncher.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

object MailSourceAdapter {
    private const val MAX_MESSAGES = 100
    private const val DEFAULT_EXPIRY_MS = 14L * 24 * 60 * 60 * 1000
    private const val DEFAULT_STALE_MS = 7L * 24 * 60 * 60 * 1000
    private val emailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val subjectPrefix = Regex("""(?i)^(?:(?:re|fwd|fw|aw|sv|ответ|пересл)\s*:\s*)+""")
    private val noReplyRegex = Regex("""(?i)(?:no[-_.]?reply|mailer-daemon|postmaster|notifications?@|newsletter|bounce)""")
    private val confirmedSendStatuses = setOf("sent", "delivered", "confirmed", "replied")
    private val confirmedReceiptStatuses = setOf("confirmed", "sent", "completed", "succeeded", "applied")
    private val rejectedReceiptStatuses = setOf("failed", "rejected", "cancelled", "canceled")
    private val unconfirmedSendStatuses =
        setOf("failed", "unconfirmed", "unknown", "pending", "sending", "queued", "outbox", "unsent", "error", "rejected")

    fun parse(
        text: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ExternalAdapterResult.Rejected("empty_mail_source")
        val lower = reference.lowercase()
        return when {
            lower.endsWith(".mail.json") || trimmed.startsWith("{") -> parseJsonSnapshot(trimmed, previous, nowMs)
            lower.endsWith(".mbox") || trimmed.startsWith("From ") -> parseMbox(text, reference, previous, nowMs)
            else -> parseEml(text, reference, previous, nowMs)
        }
    }

    private fun parseJsonSnapshot(
        raw: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val doc = runCatching { JSONObject(raw) }.getOrNull()
            ?: return ExternalAdapterResult.Rejected("invalid_mail_json")
        val account = normalizeEmailOrAccount(doc.optString("account").ifBlank { doc.optString("mailbox") })
            ?: return ExternalAdapterResult.Rejected("missing_mail_account")
        val binding = AssistantHashing.sha256Hex("mail|$account")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val sequence = doc.optLong("sequence", doc.optLong("historyId", 0L))
        if (sequence <= 0L) return ExternalAdapterResult.Rejected("invalid_mail_sequence")
        if (previous != null && sequence < previous.sequence) {
            return ExternalAdapterResult.Rejected("sequence_regression")
        }
        val collectedAt = doc.optLong("collectedAtMs", doc.optLong("collected_ms", nowMs))
        val staleAfter = doc.optLong("staleAfterMs", doc.optLong("stale_after_ms", DEFAULT_STALE_MS)).coerceAtLeast(60_000L)
        val snapshotStale = collectedAt > 0L && nowMs - collectedAt > staleAfter
        val complete = doc.optBoolean("complete", !doc.optBoolean("hasMore", false))
        val threads = doc.optJSONArray("threads") ?: JSONArray()
        if (threads.length() > MAX_MESSAGES) {
            return ExternalAdapterResult.Rejected("mail_snapshot_too_large")
        }

        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val receipts = parseReceipts(doc.optJSONArray("receipts"), binding, previous?.receipts.orEmpty(), nowMs)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        val seenIds = HashSet<String>()
        val staleIds = HashSet<String>()
        var staleIgnored = 0
        var rejectedInjections = 0

        for (i in 0 until threads.length()) {
            val row = threads.optJSONObject(i) ?: continue
            val id = ExternalTopicSanitizer.sanitizeIdentifier(row.optString("threadId").ifBlank { row.optString("id") })
                ?: continue
            if (!seenIds.add(id)) return ExternalAdapterResult.Rejected("duplicate_thread_id")
            val revision = row.optLong("revision", row.optLong("historyId", sequence)).coerceAtLeast(1L)
            val prior = prevTracked[id]
            if (prior != null && revision < prior.revision) {
                staleIgnored++
                staleIds += id
                continue
            }
            if (row.optBoolean("bulk", false) || row.optBoolean("automated", false)) continue

            val rawSubject = row.optString("subject").ifBlank { row.optString("topic") }.trim()
            val msgs = row.optJSONArray("messages")
            val resolvedStatus = resolveThreadStatus(row, msgs, account, id, receipts, binding)
            val deadlineMs =
                when {
                    row.has("deadlineMs") && !row.isNull("deadlineMs") -> row.optLong("deadlineMs")
                    row.has("deadline_ms") && !row.isNull("deadline_ms") -> row.optLong("deadline_ms")
                    else -> null
                }
            val explicitExpiresMs =
                when {
                    row.has("expiresMs") && !row.isNull("expiresMs") -> row.optLong("expiresMs")
                    row.has("expires_ms") && !row.isNull("expires_ms") -> row.optLong("expires_ms")
                    else -> null
                }

            if (resolvedStatus.isSuppressed) {
                val tracked =
                    TrackedEvidenceItem(
                        id = id,
                        revision = revision,
                        state = resolvedStatus,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$id|$revision|${resolvedStatus.wire}").take(24),
                        deadlineAtMs = deadlineMs ?: prior?.deadlineAtMs,
                        observedAtMs = nowMs,
                        reopenCount = prior?.reopenCount ?: 0,
                    ).withStableObservation(prior)
                nextTracked[id] = tracked
                transitions += ExternalItemTransition(id, ExternalSourceDomain.MAIL, prior?.state, resolvedStatus, revision)
                continue
            }

            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(rawSubject)) {
                rejectedInjections++
            }
            val topic = ExternalTopicSanitizer.sanitizeTopic(rawSubject, 220)
            if (topic == null) {
                rejectedInjections++
                continue
            }

            val reopened = prior != null && prior.state.isTerminal && revision > prior.revision
            val sameRevision = prior != null && revision == prior.revision && !prior.state.isTerminal
            val rescheduled =
                !reopened && prior != null && !prior.state.isTerminal &&
                    deadlineMs != null && prior.deadlineAtMs != null && deadlineMs != prior.deadlineAtMs
            val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
            val effectiveState =
                when {
                    resolvedStatus == ExternalItemState.FAILED -> ExternalItemState.FAILED
                    reopened -> ExternalItemState.REOPENED
                    rescheduled -> ExternalItemState.RESCHEDULED
                    sameRevision && prior != null && (prior.state == ExternalItemState.REOPENED || prior.state == ExternalItemState.RESCHEDULED) -> prior.state
                    else -> resolvedStatus
                }
            val key =
                if (deadlineMs != null) {
                    AssistantHashing.sha256Hex("$binding|$id|$revision|r$reopenCount|d$deadlineMs")
                } else {
                    AssistantHashing.sha256Hex("$binding|$id|$revision|r$reopenCount")
                }
            val sameSignal = prior != null && prior.state.isActiveSignal && revision == prior.revision && prior.fingerprint == key.take(24)
            val expiresMs =
                explicitExpiresMs
                    ?: deadlineMs
                    ?: ExternalSourceAdapters.resolveDefaultExpiry(previous, prior, key, sameSignal, nowMs, DEFAULT_EXPIRY_MS)
            nextTracked[id] =
                TrackedEvidenceItem(
                    id = id,
                    revision = revision,
                    state = effectiveState,
                    fingerprint = key.take(24),
                    deadlineAtMs = deadlineMs,
                    observedAtMs = nowMs,
                    reopenCount = reopenCount,
                    expiresAtMs = expiresMs,
                ).withStableObservation(prior)
            transitions += ExternalItemTransition(id, ExternalSourceDomain.MAIL, prior?.state, effectiveState, revision)
            if (!snapshotStale && expiresMs > nowMs) {
                evidence += FollowEvidence(key = key, topic = topic, expiresAt = expiresMs, verify = effectiveState == ExternalItemState.FAILED)
            }
        }

        if (complete && !snapshotStale) {
            ExternalSourceAdapters.markMissingActiveItems(
                prevTracked = prevTracked,
                nextTracked = nextTracked,
                seenIds = seenIds,
                binding = binding,
                domain = ExternalSourceDomain.MAIL,
                removedState = ExternalItemState.CLOSED,
                bumpRevision = false,
                nowMs = nowMs,
                transitions = transitions,
            )
        }

        ExternalSourceAdapters.retainPreviousEvidence(
            previous = previous,
            nextTracked = nextTracked,
            evidence = evidence,
            preserveIds = staleIds,
            retainMissingOnPartial = !complete,
            seenIds = seenIds,
            nowMs = nowMs,
        )

        val partial = !complete || snapshotStale
        val gapReason =
            when {
                snapshotStale -> "stale_mail_snapshot"
                !complete -> "partial_mail_page"
                staleIgnored > 0 -> "stale_revision_ignored"
                else -> null
            }
        val page =
            EvidencePage(
                binding = binding,
                sequence = sequence,
                partial = partial,
                evidence = evidence,
                domain = ExternalSourceDomain.MAIL.wire,
                tracked = EvidencePage.pruneTracked(nextTracked),
                checkedAtMs = nowMs,
                gapReason = gapReason,
                sourceMode = EvidencePage.MODE_DATED_SNAPSHOT,
                receipts = EvidencePage.pruneReceipts(receipts),
            )
        return ExternalAdapterResult.Parsed(page, transitions, staleIgnored, rejectedInjections)
    }

    private data class ThreadMessageEntry(
        val index: Int,
        val id: String?,
        val ts: Long,
        val outbound: Boolean,
        val direction: String,
        val status: String,
        val draft: Boolean,
        val explicitConfirmed: Boolean?,
        val inReplyTo: String?,
        val references: Set<String>,
        val targetThreadId: String?,
        val operationId: String?,
    )

    private fun resolveThreadStatus(
        thread: JSONObject,
        messages: JSONArray?,
        account: String,
        threadId: String,
        receipts: Map<String, OperationReceipt>,
        binding: String,
    ): ExternalItemState {
        val explicit = thread.optString("status").trim().lowercase()
        when (explicit) {
            "resolved", "archived", "done" -> return ExternalItemState.RESOLVED
            "closed", "deleted", "spam" -> return ExternalItemState.CLOSED
            "cancelled", "canceled", "withdrawn" -> return ExternalItemState.CANCELLED
        }
        if (messages != null && messages.length() > 0) {
            return resolveMessagesStatus(messages, account, threadId, receipts, binding)
        }
        return when (explicit) {
            "sent", "replied", "delivered", "confirmed" -> ExternalItemState.SENT
            "failed", "unconfirmed", "unknown", "pending", "sending", "queued" -> ExternalItemState.FAILED
            "draft" -> ExternalItemState.NEEDS_REPLY
            "open" -> ExternalItemState.OPEN
            "changed" -> ExternalItemState.CHANGED
            else -> ExternalItemState.NEEDS_REPLY
        }
    }

    private fun resolveMessagesStatus(
        messages: JSONArray,
        account: String,
        threadId: String,
        receipts: Map<String, OperationReceipt>,
        binding: String,
    ): ExternalItemState {
        val parsed = ArrayList<ThreadMessageEntry>(messages.length())
        for (j in 0 until messages.length()) {
            val msg = messages.optJSONObject(j) ?: continue
            val ts = msg.optLong("dateMs", msg.optLong("timestampMs", j.toLong()))
            val direction = msg.optString("direction").trim().lowercase()
            val from = extractEmail(msg.optString("from")).orEmpty()
            val outbound =
                direction == "outbound" ||
                    direction == "sent" ||
                    (direction.isEmpty() && from.isNotEmpty() && from.equals(account, ignoreCase = true))
            val status = msg.optString("status").trim().lowercase()
            val draft = status == "draft" || msg.optBoolean("draft", false)
            val explicitConfirmed =
                if (msg.has("confirmed") && !msg.isNull("confirmed")) msg.optBoolean("confirmed", false) else null
            val msgId =
                msg.optString("messageId")
                    .ifBlank { msg.optString("message_id") }
                    .ifBlank { msg.optString("id") }
                    .trim()
                    .ifEmpty { null }
            val inReplyTo =
                msg.optString("inReplyTo")
                    .ifBlank { msg.optString("in_reply_to") }
                    .ifBlank { msg.optString("replyTo") }
                    .ifBlank { msg.optString("reply_to") }
                    .ifBlank { msg.optString("replyToMessageId") }
                    .ifBlank { msg.optString("reply_to_message_id") }
                    .trim()
                    .ifEmpty { null }
            val references = extractReferences(msg.opt("references"))
            val targetThreadId =
                msg.optString("threadId")
                    .ifBlank { msg.optString("thread_id") }
                    .trim()
                    .ifEmpty { null }
            val operationId =
                msg.optString("operationId")
                    .ifBlank { msg.optString("operation_id") }
                    .trim()
                    .ifEmpty { null }
            parsed +=
                ThreadMessageEntry(
                    index = j,
                    id = msgId,
                    ts = ts,
                    outbound = outbound,
                    direction = direction,
                    status = status,
                    draft = draft,
                    explicitConfirmed = explicitConfirmed,
                    inReplyTo = inReplyTo,
                    references = references,
                    targetThreadId = targetThreadId,
                    operationId = operationId,
                )
        }
        if (parsed.isEmpty()) return ExternalItemState.NEEDS_REPLY

        val ordered = parsed.sortedWith(compareBy<ThreadMessageEntry> { it.ts }.thenBy { it.index })
        val latestInbound =
            ordered.lastOrNull { m ->
                !m.outbound && (m.targetThreadId == null || m.targetThreadId == threadId)
            }
        if (latestInbound != null) {
            if (latestInbound.status in setOf("cancelled", "canceled", "retracted")) {
                return ExternalItemState.CANCELLED
            }
            if (latestInbound.status in setOf("resolved", "closed", "archived", "deleted")) {
                return ExternalItemState.RESOLVED
            }
            val subsequentOutbound =
                ordered.filter { m ->
                    m.outbound &&
                        (m.ts > latestInbound.ts || (m.ts == latestInbound.ts && m.index > latestInbound.index)) &&
                        isLinkedToMessage(m, latestInbound, threadId)
                }
            val lastConfirmed = subsequentOutbound.lastOrNull { isConfirmedOutbound(it, threadId, receipts, binding) }
            val unconfirmedAfterConfirmed =
                subsequentOutbound.any { m ->
                    isUnconfirmedOutbound(m, threadId, receipts, binding) &&
                        (lastConfirmed == null || m.ts > lastConfirmed.ts || (m.ts == lastConfirmed.ts && m.index > lastConfirmed.index))
                }
            if (unconfirmedAfterConfirmed) return ExternalItemState.FAILED
            if (lastConfirmed != null) return ExternalItemState.SENT
            return ExternalItemState.NEEDS_REPLY
        }

        val latest = ordered.last()
        return when {
            latest.status in setOf("cancelled", "canceled", "retracted") -> ExternalItemState.CANCELLED
            latest.status in setOf("resolved", "closed", "archived", "deleted") -> ExternalItemState.RESOLVED
            latest.outbound && isConfirmedOutbound(latest, threadId, receipts, binding) -> ExternalItemState.SENT
            latest.outbound && isUnconfirmedOutbound(latest, threadId, receipts, binding) -> ExternalItemState.FAILED
            else -> ExternalItemState.NEEDS_REPLY
        }
    }

    private fun isLinkedToMessage(
        outbound: ThreadMessageEntry,
        inbound: ThreadMessageEntry,
        threadId: String,
    ): Boolean {
        if (outbound.targetThreadId != null && outbound.targetThreadId != threadId) return false
        if (outbound.inReplyTo != null) {
            val inboundId = inbound.id ?: return false
            if (outbound.inReplyTo != inboundId) return false
        } else if (outbound.references.isNotEmpty()) {
            val inboundId = inbound.id ?: return false
            if (inboundId !in outbound.references) return false
        }
        return true
    }

    private fun isConfirmedOutbound(
        msg: ThreadMessageEntry,
        threadId: String,
        receipts: Map<String, OperationReceipt>,
        binding: String,
    ): Boolean {
        if (msg.targetThreadId != null && msg.targetThreadId != threadId) return false
        if (msg.draft || msg.explicitConfirmed == false) return false
        if (msg.status in setOf("cancelled", "canceled", "retracted", "deleted")) return false
        val receipt = msg.operationId?.let { receipts[it] }
        if (receipt != null) {
            val receiptMatchesTarget = receipt.binding == binding && receipt.objectId == threadId
            val receiptStatus = receipt.status.lowercase()
            if (!receiptMatchesTarget || receiptStatus in rejectedReceiptStatuses) return false
            if (receiptStatus in confirmedReceiptStatuses) return true
        }
        if (msg.status in unconfirmedSendStatuses) return false
        if (msg.status in confirmedSendStatuses) return true
        if (msg.status.isEmpty()) {
            return msg.direction == "sent" || msg.explicitConfirmed == true
        }
        return false
    }

    private fun isUnconfirmedOutbound(
        msg: ThreadMessageEntry,
        threadId: String,
        receipts: Map<String, OperationReceipt>,
        binding: String,
    ): Boolean {
        if (msg.targetThreadId != null && msg.targetThreadId != threadId) return false
        if (msg.draft) return false
        if (msg.status in setOf("cancelled", "canceled", "retracted", "deleted")) return false
        return !isConfirmedOutbound(msg, threadId, receipts, binding)
    }

    private fun extractReferences(raw: Any?): Set<String> =
        when (raw) {
            is String -> raw.split(Regex("\\s+")).map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            is JSONArray ->
                buildSet {
                    for (i in 0 until raw.length()) {
                        raw.optString(i).trim().takeIf { it.isNotEmpty() }?.let(::add)
                    }
                }
            else -> emptySet()
        }

    private data class ParsedRfcMessage(
        val headers: Map<String, String>,
        val body: String,
    )

    private fun parseEml(
        text: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult = buildFromRfcMessages(listOf(parseSingleRfcMessage(text)), reference, previous, nowMs, truncated = false)

    private fun parseMbox(
        text: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val rawBlocks = ArrayList<String>()
        val current = StringBuilder()
        for (line in text.lineSequence()) {
            if (line.startsWith("From ") && current.isNotEmpty()) {
                rawBlocks += current.toString()
                current.setLength(0)
                if (rawBlocks.size > MAX_MESSAGES) break
            } else if (!line.startsWith("From ") || current.isNotEmpty()) {
                current.append(line).append('\n')
            }
        }
        if (current.isNotEmpty() && rawBlocks.size <= MAX_MESSAGES) {
            rawBlocks += current.toString()
        }
        val truncated = rawBlocks.size > MAX_MESSAGES
        val bounded = rawBlocks.take(MAX_MESSAGES).map(::parseSingleRfcMessage)
        if (bounded.isEmpty()) return ExternalAdapterResult.Rejected("empty_mbox")
        return buildFromRfcMessages(bounded, reference, previous, nowMs, truncated)
    }

    private fun parseSingleRfcMessage(raw: String): ParsedRfcMessage {
        val normalized = raw.replace("\r\n", "\n")
        val split = normalized.indexOf("\n\n")
        val headerPart = if (split >= 0) normalized.substring(0, split) else normalized
        val bodyPart = if (split >= 0) normalized.substring(split + 2) else ""
        val unfolded = ArrayList<String>()
        for (line in headerPart.lineSequence()) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && unfolded.isNotEmpty()) {
                unfolded[unfolded.lastIndex] = unfolded.last() + " " + line.trim()
            } else if (line.isNotBlank()) {
                unfolded += line
            }
        }
        val headers = LinkedHashMap<String, String>()
        for (line in unfolded) {
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val key = line.substring(0, idx).trim().lowercase()
            val value = line.substring(idx + 1).trim()
            if (key.isNotEmpty()) headers[key] = value
        }
        return ParsedRfcMessage(headers, bodyPart.trim())
    }

    private fun buildFromRfcMessages(
        messages: List<ParsedRfcMessage>,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
        truncated: Boolean,
    ): ExternalAdapterResult {
        val explicitAccounts =
            messages.mapNotNull { m ->
                normalizeEmailOrAccount(m.headers["x-account"])
                    ?: normalizeEmailOrAccount(m.headers["delivered-to"])
            }.distinct()
        if (explicitAccounts.size > 1) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val detectedAccount =
            explicitAccounts.firstOrNull()
                ?: messages.firstNotNullOfOrNull { m -> extractEmail(m.headers["to"]) }
                ?: "file:${reference.lowercase()}"
        val binding = AssistantHashing.sha256Hex("mail|$detectedAccount")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        if ('@' in detectedAccount) {
            for (msg in messages) {
                val explicit =
                    normalizeEmailOrAccount(msg.headers["x-account"])
                        ?: normalizeEmailOrAccount(msg.headers["delivered-to"])
                if (explicit != null && !explicit.equals(detectedAccount, ignoreCase = true)) {
                    return ExternalAdapterResult.Rejected("account_mismatch")
                }
                val participants =
                    buildSet {
                        extractEmails(msg.headers["from"]).forEach(::add)
                        extractEmails(msg.headers["to"]).forEach(::add)
                        extractEmails(msg.headers["cc"]).forEach(::add)
                    }
                if (participants.isNotEmpty() && detectedAccount !in participants) {
                    return ExternalAdapterResult.Rejected("account_mismatch")
                }
            }
        }

        val grouped = LinkedHashMap<String, MutableList<ParsedRfcMessage>>()
        for (msg in messages) {
            val subject = msg.headers["subject"].orEmpty()
            val refs = msg.headers["references"].orEmpty().trim()
            val inReplyTo = msg.headers["in-reply-to"].orEmpty().trim()
            val messageId = msg.headers["message-id"].orEmpty().trim()
            val threadKey =
                refs.split(Regex("\\s+")).firstOrNull { it.isNotBlank() }
                    ?: inReplyTo.takeIf { it.isNotBlank() }
                    ?: messageId.takeIf { it.isNotBlank() }
                    ?: subjectPrefix.replace(subject, "").trim().lowercase().ifEmpty { AssistantHashing.sha256Hex(msg.body).take(16) }
            grouped.getOrPut(threadKey) { ArrayList() }.add(msg)
        }

        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        val seenIds = HashSet<String>()
        var rejectedInjections = 0

        for ((rawThreadKey, threadMsgs) in grouped) {
            val sorted = threadMsgs.sortedBy { parseRfcDateMs(it.headers["date"]) ?: 0L }
            val latest = sorted.last()
            val autoSubmitted = latest.headers["auto-submitted"].orEmpty().lowercase()
            val precedence = latest.headers["precedence"].orEmpty().lowercase()
            val fromEmail = extractEmail(latest.headers["from"]).orEmpty()
            if ((autoSubmitted.isNotEmpty() && autoSubmitted != "no") ||
                precedence in setOf("bulk", "list", "junk") ||
                latest.headers.containsKey("list-unsubscribe") ||
                noReplyRegex.containsMatchIn(fromEmail)
            ) {
                continue
            }

            val id = AssistantHashing.sha256Hex(rawThreadKey).take(24)
            seenIds += id
            val prior = prevTracked[id]
            val prevEv = prior?.let { p -> previous?.evidence?.firstOrNull { it.key.take(24) == p.fingerprint } }
            val msgCountRev = sorted.size.toLong()
            val parsedLatestTs = parseRfcDateMs(latest.headers["date"])
            val isFromOwner = fromEmail.isNotEmpty() && fromEmail.equals(detectedAccount, ignoreCase = true)
            val statusHeader = latest.headers["x-petr-status"].orEmpty().trim().lowercase()
            val state =
                when {
                    statusHeader in setOf("cancelled", "canceled") -> ExternalItemState.CANCELLED
                    statusHeader in setOf("resolved", "closed", "done") -> ExternalItemState.RESOLVED
                    statusHeader == "draft" -> ExternalItemState.NEEDS_REPLY
                    statusHeader in unconfirmedSendStatuses -> ExternalItemState.FAILED
                    isFromOwner -> ExternalItemState.SENT
                    else -> ExternalItemState.NEEDS_REPLY
                }
            val deadlineMs = latest.headers["x-petr-deadline"]?.let(::parseRfcDateMs)
            val subjectRaw = subjectPrefix.replace(latest.headers["subject"].orEmpty(), "").trim()

            if (state.isSuppressed) {
                val effectiveRev =
                    if (prior != null && state != prior.state) {
                        maxOf(prior.revision + 1L, msgCountRev)
                    } else {
                        maxOf(prior?.revision ?: 1L, msgCountRev)
                    }
                nextTracked[id] =
                    TrackedEvidenceItem(
                        id = id,
                        revision = effectiveRev,
                        state = state,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$id|$effectiveRev|${state.wire}").take(24),
                        deadlineAtMs = deadlineMs ?: prior?.deadlineAtMs,
                        observedAtMs = nowMs,
                        reopenCount = prior?.reopenCount ?: 0,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(id, ExternalSourceDomain.MAIL, prior?.state, state, effectiveRev)
                continue
            }

            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(subjectRaw) ||
                ExternalTopicSanitizer.looksLikeDirectiveInjection(latest.body)
            ) {
                rejectedInjections++
            }
            val topic = ExternalTopicSanitizer.sanitizeTopic(subjectRaw, 220)
            if (topic == null) {
                rejectedInjections++
                continue
            }
            val reopened = prior != null && prior.state.isTerminal
            val deadlineChanged = !reopened && prior != null && !prior.state.isTerminal && deadlineMs != prior.deadlineAtMs
            val rescheduled = deadlineChanged && deadlineMs != null && prior?.deadlineAtMs != null
            val topicChanged = !reopened && prevEv != null && prevEv.topic != topic
            val headerExpiry = deadlineMs ?: parsedLatestTs?.takeIf { it > 0L }?.let { it + DEFAULT_EXPIRY_MS }
            val timestampChanged =
                !reopened && prior != null && headerExpiry != null && prior.expiresAtMs != null && headerExpiry != prior.expiresAtMs
            val stickyReopened = !reopened && prior != null && prior.state == ExternalItemState.REOPENED && state != ExternalItemState.FAILED
            val stickyRescheduled = !reopened && !rescheduled && prior != null && prior.state == ExternalItemState.RESCHEDULED && state != ExternalItemState.FAILED
            val effectiveState =
                when {
                    state == ExternalItemState.FAILED -> ExternalItemState.FAILED
                    reopened -> ExternalItemState.REOPENED
                    rescheduled -> ExternalItemState.RESCHEDULED
                    stickyReopened -> ExternalItemState.REOPENED
                    stickyRescheduled -> ExternalItemState.RESCHEDULED
                    else -> state
                }
            val stateChanged = prior != null && effectiveState != prior.state
            val effectiveRev =
                if (prior != null && (reopened || stateChanged || deadlineChanged || topicChanged || timestampChanged)) {
                    maxOf(prior.revision + 1L, msgCountRev)
                } else {
                    maxOf(prior?.revision ?: 1L, msgCountRev)
                }
            val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
            val key =
                if (deadlineMs != null) {
                    AssistantHashing.sha256Hex("$binding|$id|$effectiveRev|r$reopenCount|d$deadlineMs")
                } else {
                    AssistantHashing.sha256Hex("$binding|$id|$effectiveRev|r$reopenCount")
                }
            val sameSignal = prior != null && prior.state.isActiveSignal && effectiveRev == prior.revision && prior.fingerprint == key.take(24)
            val expiresAt =
                headerExpiry
                    ?: ExternalSourceAdapters.resolveDefaultExpiry(previous, prior, key, sameSignal, nowMs, DEFAULT_EXPIRY_MS)
            nextTracked[id] =
                TrackedEvidenceItem(
                    id = id,
                    revision = effectiveRev,
                    state = effectiveState,
                    fingerprint = key.take(24),
                    deadlineAtMs = deadlineMs,
                    observedAtMs = nowMs,
                    reopenCount = reopenCount,
                    expiresAtMs = expiresAt,
                ).withStableObservation(prior)
            transitions += ExternalItemTransition(id, ExternalSourceDomain.MAIL, prior?.state, effectiveState, effectiveRev)
            if (expiresAt > nowMs) {
                evidence += FollowEvidence(key = key, topic = topic, expiresAt = expiresAt, verify = effectiveState == ExternalItemState.FAILED)
            }
        }

        if (!truncated) {
            ExternalSourceAdapters.markMissingActiveItems(
                prevTracked = prevTracked,
                nextTracked = nextTracked,
                seenIds = seenIds,
                binding = binding,
                domain = ExternalSourceDomain.MAIL,
                removedState = ExternalItemState.CLOSED,
                bumpRevision = true,
                nowMs = nowMs,
                transitions = transitions,
            )
        } else {
            ExternalSourceAdapters.retainPreviousEvidence(
                previous = previous,
                nextTracked = nextTracked,
                evidence = evidence,
                preserveIds = emptySet(),
                retainMissingOnPartial = true,
                seenIds = seenIds,
                nowMs = nowMs,
            )
        }

        val prunedTracked = EvidencePage.pruneTracked(nextTracked)
        val latestSequence = ExternalSourceAdapters.stableSequence(previous, evidence, prunedTracked, truncated)

        val page =
            EvidencePage(
                binding = binding,
                sequence = latestSequence,
                partial = truncated,
                evidence = evidence,
                domain = ExternalSourceDomain.MAIL.wire,
                tracked = prunedTracked,
                checkedAtMs = nowMs,
                gapReason = if (truncated) "mbox_message_limit" else null,
                sourceMode = EvidencePage.MODE_DATED_SNAPSHOT,
                receipts = previous?.receipts.orEmpty(),
            )
        return ExternalAdapterResult.Parsed(page, transitions, 0, rejectedInjections)
    }

    private fun parseReceipts(
        arr: JSONArray?,
        binding: String,
        existing: Map<String, OperationReceipt>,
        nowMs: Long,
    ): Map<String, OperationReceipt> {
        val out = LinkedHashMap<String, OperationReceipt>(existing)
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            val opId = row.optString("operation_id").ifBlank { row.optString("operationId") }.trim()
            val objId = row.optString("object_id").ifBlank { row.optString("threadId") }.trim()
            val rev = row.optLong("revision", 0L)
            val status = row.optString("status").trim()
            if (opId.isEmpty() || objId.isEmpty() || rev <= 0L || status.isEmpty()) continue
            val prev = out[opId]
            if (prev == null || rev >= prev.revision) {
                out[opId] = OperationReceipt(opId, binding, objId, rev, status, row.optLong("confirmed_ms", nowMs))
            }
        }
        return out
    }

    private fun normalizeEmailOrAccount(raw: String?): String? {
        val v = raw?.trim().orEmpty()
        if (v.isEmpty()) return null
        return extractEmail(v) ?: v.lowercase()
    }

    private fun extractEmail(raw: String?): String? {
        val v = raw?.trim().orEmpty()
        if (v.isEmpty()) return null
        return emailRegex.find(v)?.value?.lowercase()
    }

    private fun extractEmails(raw: String?): List<String> {
        val v = raw?.trim().orEmpty()
        if (v.isEmpty()) return emptyList()
        return emailRegex.findAll(v).map { it.value.lowercase() }.toList()
    }

    private fun parseRfcDateMs(raw: String?): Long? {
        val v = raw?.trim().orEmpty()
        if (v.isEmpty()) return null
        return runCatching { Instant.parse(v).toEpochMilli() }.getOrNull()
            ?: runCatching { ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDate.parse(v).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() - 1L }.getOrNull()
            ?: v.toLongOrNull()
    }
}
