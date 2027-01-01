package dev.omalauncher.assistant

import android.Manifest
import android.content.Context
import android.provider.Telephony
import dev.omalauncher.system.declares
import dev.omalauncher.system.hasPermission
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

data class AndroidSmsRow(
    val id: Long,
    val threadId: Long,
    val address: String,
    val text: String,
    val timestampMs: Long,
    val outgoing: Boolean,
    val failed: Boolean,
    val confirmed: Boolean = true,
    val draft: Boolean = false,
) {
    override fun toString() = "AndroidSmsRow(thread=$threadId, outgoing=$outgoing, failed=$failed)"
}

fun interface AndroidSmsReader {
    fun readThread(threadId: Long, maxMessages: Int): Result<List<AndroidSmsRow>>
}

internal class PlatformAndroidSmsReader(
    private val context: Context,
) : AndroidSmsReader {
    fun recentThreads(): Result<List<TaskSource>> = runCatching {
        check(context.declares(Manifest.permission.READ_SMS) && context.hasPermission(Manifest.permission.READ_SMS))
        val threads = linkedMapOf<Long, TaskSource>()
        val sms = Telephony.Sms.CONTENT_URI
        val projection = arrayOf(Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS)
        val selection = "${Telephony.Sms.TYPE} IN (?, ?)"
        val args = arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), Telephony.Sms.MESSAGE_TYPE_SENT.toString())
        val cursor = context.contentResolver.query(sms, projection, selection, args, "${Telephony.Sms.DATE} DESC")
            ?: error("sms_provider_unavailable")
        cursor.use {
            while (threads.size < 100 && it.position < 1999 && it.moveToNext()) {
                val id = it.getLong(0)
                val address = it.getString(1)?.trim().orEmpty()
                if (id <= 0 || id in threads || address.isEmpty()) continue
                val binding = TaskSourceCatalog.smsBinding(address)
                threads[id] = TaskSource(
                    sourceId = TaskSourceCatalog.smsSourceId(id, binding),
                    type = TaskSourceType.FILE,
                    reference = TaskSourceCatalog.smsReference(id, binding),
                    label = "•••${address.filter(Char::isLetterOrDigit).takeLast(4)}",
                    enabled = false,
                    revision = 1L,
                )
            }
        }
        threads.values.toList()
    }

    override fun readThread(threadId: Long, maxMessages: Int): Result<List<AndroidSmsRow>> =
        runCatching {
            val out = ArrayList<AndroidSmsRow>()
            val cursor =
                context.contentResolver.query(
                    Telephony.Sms.CONTENT_URI,
                    arrayOf(
                        Telephony.Sms._ID,
                        Telephony.Sms.THREAD_ID,
                        Telephony.Sms.ADDRESS,
                        Telephony.Sms.BODY,
                        Telephony.Sms.DATE,
                        Telephony.Sms.TYPE,
                    ),
                    "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.TYPE} != ${Telephony.Sms.MESSAGE_TYPE_DRAFT}",
                    arrayOf(threadId.toString()),
                    "${Telephony.Sms.DATE} DESC",
                ) ?: error("sms_provider_unavailable")
            cursor.use { c ->
                while (out.size < maxMessages && c.moveToNext()) {
                    val type = c.getInt(5)
                    out +=
                        AndroidSmsRow(
                            id = c.getLong(0),
                            threadId = c.getLong(1),
                            address = c.getString(2).orEmpty(),
                            text = c.getString(3).orEmpty(),
                            timestampMs = c.getLong(4),
                            outgoing = type != Telephony.Sms.MESSAGE_TYPE_INBOX,
                            failed = type == Telephony.Sms.MESSAGE_TYPE_FAILED,
                            confirmed = type == Telephony.Sms.MESSAGE_TYPE_SENT,
                            draft = type == Telephony.Sms.MESSAGE_TYPE_DRAFT,
                        )
                }
            }
            out
        }
}

object MessagesSourceAdapter {
    private const val MAX_MESSAGES = 80
    private const val MAX_CHATS = 100
    private const val DEFAULT_EXPIRY_MS = 7L * 24 * 60 * 60 * 1000
    private const val DEFAULT_STALE_MS = 7L * 24 * 60 * 60 * 1000
    private val nativeRefRegex = Regex("^android:sms:(\\d{1,12}):([a-f0-9]{16})$")
    private val confirmedSendStatuses = setOf("sent", "delivered", "confirmed", "replied")
    private val confirmedReceiptStatuses = setOf("confirmed", "sent", "completed", "succeeded", "applied")
    private val rejectedReceiptStatuses = setOf("failed", "rejected", "cancelled", "canceled")
    private val unconfirmedSendStatuses =
        setOf("failed", "unconfirmed", "unknown", "pending", "sending", "queued", "outbox", "unsent", "error", "rejected")

    fun readAndroid(
        sourceId: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
        context: Context?,
        reader: AndroidSmsReader?,
    ): ExternalAdapterResult {
        val match = nativeRefRegex.matchEntire(reference)
            ?: return ExternalAdapterResult.Rejected("sms_scope_required")
        val threadId = match.groupValues[1].toLongOrNull()
            ?: return ExternalAdapterResult.Rejected("sms_scope_required")
        val threadBinding = match.groupValues[2]
        if (sourceId != TaskSourceCatalog.smsSourceId(threadId, threadBinding)) {
            return ExternalAdapterResult.Rejected("forged_native_source")
        }
        if (context != null) {
            if (!context.declares(Manifest.permission.READ_SMS)) {
                return ExternalAdapterResult.Rejected("sms_not_supported")
            }
            if (!context.hasPermission(Manifest.permission.READ_SMS)) {
                return ExternalAdapterResult.Rejected("sms_permission_denied")
            }
        }
        val activeReader = reader ?: return ExternalAdapterResult.Rejected("sms_provider_unavailable")
        val binding = AssistantHashing.sha256Hex("messages|android-sms|$threadId|$threadBinding")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val rows =
            activeReader.readThread(threadId, MAX_MESSAGES + 1).getOrElse { err ->
                val reason = if (err is SecurityException) "sms_permission_denied" else err.message ?: "sms_read_failed"
                return ExternalAdapterResult.Rejected(reason)
            }
        val scopedRows = rows.filter { it.threadId == threadId }
        if (scopedRows.isEmpty()) {
            return ExternalAdapterResult.Rejected("sms_thread_unavailable")
        }
        if (scopedRows.any { it.address.isBlank() || TaskSourceCatalog.smsBinding(it.address) != threadBinding }) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val truncated = scopedRows.size > MAX_MESSAGES
        val bounded = scopedRows.take(MAX_MESSAGES)
        val nonDraft = bounded.filterNot { it.draft }
        val latest = nonDraft.maxByOrNull { it.timestampMs } ?: bounded.maxByOrNull { it.timestampMs } ?: return ExternalAdapterResult.Rejected("sms_thread_unavailable")
        val latestInbound = nonDraft.filterNot { it.outgoing }.maxByOrNull { it.timestampMs }
        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        var rejectedInjections = 0

        val id = "sms:$threadId"
        val prior = prevTracked[id]
        val rev = maxOf(latest.id, latest.timestampMs, 1L)
        if (prior == null || rev >= prior.revision) {
            val state =
                when {
                    latest.draft -> ExternalItemState.NEEDS_REPLY
                    latest.failed || (latest.outgoing && !latest.confirmed) -> ExternalItemState.FAILED
                    latest.outgoing -> ExternalItemState.SENT
                    else -> ExternalItemState.NEEDS_REPLY
                }
            val displayText = if (latest.outgoing && state == ExternalItemState.NEEDS_REPLY && latestInbound != null) latestInbound.text else latest.text
            if (state.isSuppressed) {
                nextTracked[id] =
                    TrackedEvidenceItem(
                        id = id,
                        revision = rev,
                        state = state,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$id|$rev|${state.wire}").take(24),
                        observedAtMs = nowMs,
                        reopenCount = prior?.reopenCount ?: 0,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(id, ExternalSourceDomain.MESSAGES, prior?.state, state, rev)
            } else if (!ExternalTopicSanitizer.looksLikeOtpOrSecret(displayText)) {
                if (ExternalTopicSanitizer.looksLikeDirectiveInjection(displayText)) rejectedInjections++
                val redacted = ExternalTopicSanitizer.redactPhoneNumbers(displayText)
                val topic = ExternalTopicSanitizer.sanitizeTopic(redacted, 200)
                if (topic != null) {
                    val reopened = prior != null && prior.state.isTerminal && rev > prior.revision
                    val sameRevision = prior != null && rev == prior.revision && !prior.state.isTerminal
                    val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
                    val effectiveState =
                        when {
                            reopened && state != ExternalItemState.FAILED -> ExternalItemState.REOPENED
                            sameRevision && prior != null && prior.state == ExternalItemState.REOPENED && state != ExternalItemState.FAILED -> ExternalItemState.REOPENED
                            else -> state
                        }
                    val key = AssistantHashing.sha256Hex("$binding|$id|$rev|r$reopenCount")
                    val sameSignal = prior != null && prior.state.isActiveSignal && rev == prior.revision && prior.fingerprint == key.take(24)
                    val expiresAt =
                        if (latest.timestampMs > 0L) {
                            latest.timestampMs + DEFAULT_EXPIRY_MS
                        } else {
                            ExternalSourceAdapters.resolveDefaultExpiry(previous, prior, key, sameSignal, nowMs, DEFAULT_EXPIRY_MS)
                        }
                    nextTracked[id] =
                        TrackedEvidenceItem(
                            id = id,
                            revision = rev,
                            state = effectiveState,
                            fingerprint = key.take(24),
                            observedAtMs = nowMs,
                            reopenCount = reopenCount,
                            expiresAtMs = expiresAt,
                        ).withStableObservation(prior)
                    transitions += ExternalItemTransition(id, ExternalSourceDomain.MESSAGES, prior?.state, effectiveState, rev)
                    if (expiresAt > nowMs) {
                        evidence += FollowEvidence(key = key, topic = topic, expiresAt = expiresAt, verify = state == ExternalItemState.FAILED)
                    }
                } else {
                    rejectedInjections++
                }
            }
        } else {
            ExternalSourceAdapters.retainPreviousEvidence(
                previous = previous,
                nextTracked = nextTracked,
                evidence = evidence,
                preserveIds = setOf(id),
                retainMissingOnPartial = false,
                seenIds = setOf(id),
                nowMs = nowMs,
            )
        }

        val prunedTracked = EvidencePage.pruneTracked(nextTracked)
        val seq = ExternalSourceAdapters.stableSequence(previous, evidence, prunedTracked, truncated)
        val page =
            EvidencePage(
                binding = binding,
                sequence = seq,
                partial = truncated,
                evidence = evidence,
                domain = ExternalSourceDomain.MESSAGES.wire,
                tracked = prunedTracked,
                checkedAtMs = nowMs,
                gapReason = if (truncated) "sms_message_limit" else null,
                sourceMode = EvidencePage.MODE_LIVE_PROVIDER,
                receipts = previous?.receipts.orEmpty(),
            )
        return ExternalAdapterResult.Parsed(page, transitions, 0, rejectedInjections)
    }

    fun parse(
        text: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val doc = runCatching { JSONObject(text.trim()) }.getOrNull()
            ?: return ExternalAdapterResult.Rejected("invalid_messages_json")
        return if (doc.has("chats")) {
            parseStructuredSnapshot(doc, previous, nowMs)
        } else if (doc.has("messages") && doc.optJSONArray("messages") != null) {
            parseTelegramExport(doc, reference, previous, nowMs)
        } else {
            ExternalAdapterResult.Rejected("unsupported_messages_format")
        }
    }

    private fun parseTelegramExport(
        doc: JSONObject,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val chatType = doc.optString("type").lowercase()
        if (chatType == "public_channel" || chatType == "private_channel") {
            return ExternalAdapterResult.Rejected("channel_not_direct_conversation")
        }
        val account = doc.optString("owner_id").ifBlank { doc.optString("owner") }.ifBlank { doc.optString("account") }.trim()
        if (account.isEmpty()) return ExternalAdapterResult.Rejected("missing_messages_owner")
        val chatId = doc.opt("id")?.toString()?.takeIf { it.isNotBlank() } ?: AssistantHashing.sha256Hex(reference).take(16)
        val binding = AssistantHashing.sha256Hex("messages|telegram|$account|$chatId")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val arr = doc.getJSONArray("messages")
        val truncated = arr.length() > MAX_CHATS
        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        var staleIgnored = 0
        var rejectedInjections = 0

        val parsedRows = ArrayList<TelegramMessageEntry>()
        val startIdx = (arr.length() - MAX_CHATS).coerceAtLeast(0)
        for (i in startIdx until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            if (row.optString("type", "message") != "message") continue
            val msgId = row.optLong("id", i.toLong() + 1L)
            val unixSec = row.optString("date_unixtime").toLongOrNull() ?: row.optLong("date_unixtime", 0L)
            val editSec = row.optString("edited_unixtime").toLongOrNull() ?: row.optLong("edited_unixtime", 0L)
            val isoDateMs = parseTelegramIsoMs(row.optString("date"))
            val isoEditMs = parseTelegramIsoMs(row.optString("edited"))
            val ts = maxOf(unixSec * 1000L, editSec * 1000L, isoDateMs ?: 0L, isoEditMs ?: 0L)
            val fromId = row.optString("from_id").ifBlank { row.optString("from") }.trim()
            val body = extractTelegramText(row.opt("text"))
            val status = row.optString("status").trim().lowercase()
            val draft = status == "draft" || row.optBoolean("draft", false)
            val explicitConfirmed =
                if (row.has("confirmed") && !row.isNull("confirmed")) row.optBoolean("confirmed", false) else null
            val replyToId =
                row.opt("reply_to_message_id")?.toString()?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
                    ?: row.optString("replyTo").ifBlank { row.optString("inReplyTo") }.trim().ifEmpty { null }
            parsedRows +=
                TelegramMessageEntry(
                    index = i,
                    id = msgId,
                    ts = ts,
                    fromOwner = fromId.equals(account, ignoreCase = true),
                    text = body,
                    status = status,
                    draft = draft,
                    explicitConfirmed = explicitConfirmed,
                    replyToId = replyToId,
                )
        }

        val ordered = parsedRows.sortedWith(compareBy<TelegramMessageEntry> { it.id }.thenBy { it.index })
        val latestAny = ordered.lastOrNull()
        val latestInbound = ordered.lastOrNull { !it.fromOwner }
        val latestId = latestAny?.id ?: 0L
        val latestTs = latestAny?.ts ?: 0L
        val itemId = "chat:$chatId"
        val prior = prevTracked[itemId]
        val revision = if (latestAny == null) (prior?.revision ?: 1L) else maxOf(latestId, latestTs / 1000L, 1L)
        val (state, latestText) =
            if (latestAny == null) {
                ExternalItemState.CANCELLED to ""
            } else if (latestInbound != null) {
                if (latestInbound.status in setOf("deleted", "cancelled", "retracted")) {
                    ExternalItemState.CANCELLED to latestInbound.text
                } else {
                    val subsequentOutbound =
                        ordered.filter { m ->
                            m.fromOwner &&
                                (m.id > latestInbound.id || (m.id == latestInbound.id && m.index > latestInbound.index)) &&
                                (m.replyToId == null || m.replyToId == latestInbound.id.toString())
                        }
                    val lastConfirmed = subsequentOutbound.lastOrNull { isConfirmedTelegramOutbound(it) }
                    val unconfirmedAfterConfirmed =
                        subsequentOutbound.any { m ->
                            !m.draft &&
                                m.status !in setOf("deleted", "cancelled", "retracted") &&
                                !isConfirmedTelegramOutbound(m) &&
                                (lastConfirmed == null || m.id > lastConfirmed.id || (m.id == lastConfirmed.id && m.index > lastConfirmed.index))
                        }
                    when {
                        unconfirmedAfterConfirmed -> ExternalItemState.FAILED to latestInbound.text
                        lastConfirmed != null -> ExternalItemState.SENT to lastConfirmed.text
                        else -> ExternalItemState.NEEDS_REPLY to latestInbound.text
                    }
                }
            } else {
                when {
                    latestAny.status in setOf("deleted", "cancelled", "retracted") -> ExternalItemState.CANCELLED to latestAny.text
                    latestAny.draft -> ExternalItemState.NEEDS_REPLY to latestAny.text
                    !isConfirmedTelegramOutbound(latestAny) -> ExternalItemState.FAILED to latestAny.text
                    else -> ExternalItemState.SENT to latestAny.text
                }
            }
        if (latestAny != null && prior != null && revision < prior.revision) {
            staleIgnored++
            ExternalSourceAdapters.retainPreviousEvidence(
                previous = previous,
                nextTracked = nextTracked,
                evidence = evidence,
                preserveIds = setOf(itemId),
                retainMissingOnPartial = false,
                seenIds = setOf(itemId),
                nowMs = nowMs,
            )
        } else if (state.isSuppressed) {
            nextTracked[itemId] =
                TrackedEvidenceItem(
                    id = itemId,
                    revision = revision,
                    state = state,
                    fingerprint = AssistantHashing.sha256Hex("$binding|$itemId|$revision|${state.wire}").take(24),
                    observedAtMs = nowMs,
                    reopenCount = prior?.reopenCount ?: 0,
                ).withStableObservation(prior)
            transitions += ExternalItemTransition(itemId, ExternalSourceDomain.MESSAGES, prior?.state, state, revision)
        } else if (!ExternalTopicSanitizer.looksLikeOtpOrSecret(latestText)) {
            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(latestText)) rejectedInjections++
            val chatTitle = doc.optString("name").trim()
            val candidateText = if (chatTitle.isNotEmpty()) "$chatTitle: $latestText" else latestText
            val topic = ExternalTopicSanitizer.sanitizeTopic(ExternalTopicSanitizer.redactPhoneNumbers(candidateText), 220)
            if (topic != null) {
                val reopened = prior != null && prior.state.isTerminal && revision > prior.revision
                val sameRevision = prior != null && revision == prior.revision && !prior.state.isTerminal
                val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
                val effectiveState =
                    when {
                        reopened && state != ExternalItemState.FAILED -> ExternalItemState.REOPENED
                        sameRevision && prior != null && prior.state == ExternalItemState.REOPENED && state != ExternalItemState.FAILED -> ExternalItemState.REOPENED
                        else -> state
                    }
                val key = AssistantHashing.sha256Hex("$binding|$itemId|$revision|r$reopenCount")
                val sameSignal = prior != null && prior.state.isActiveSignal && revision == prior.revision && prior.fingerprint == key.take(24)
                val expiresAt =
                    if (latestTs > 0L) {
                        latestTs + DEFAULT_EXPIRY_MS
                    } else {
                        ExternalSourceAdapters.resolveDefaultExpiry(previous, prior, key, sameSignal, nowMs, DEFAULT_EXPIRY_MS)
                    }
                nextTracked[itemId] =
                    TrackedEvidenceItem(
                        id = itemId,
                        revision = revision,
                        state = effectiveState,
                        fingerprint = key.take(24),
                        observedAtMs = nowMs,
                        reopenCount = reopenCount,
                        expiresAtMs = expiresAt,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(itemId, ExternalSourceDomain.MESSAGES, prior?.state, effectiveState, revision)
                if (expiresAt > nowMs) {
                    evidence += FollowEvidence(key = key, topic = topic, expiresAt = expiresAt, verify = state == ExternalItemState.FAILED)
                }
            } else {
                rejectedInjections++
            }
        }

        val prunedTracked = EvidencePage.pruneTracked(nextTracked)
        val seq = ExternalSourceAdapters.stableSequence(previous, evidence, prunedTracked, truncated)
        val page =
            EvidencePage(
                binding = binding,
                sequence = seq,
                partial = truncated,
                evidence = evidence,
                domain = ExternalSourceDomain.MESSAGES.wire,
                tracked = prunedTracked,
                checkedAtMs = nowMs,
                gapReason = when {
                    truncated -> "chat_export_truncated"
                    staleIgnored > 0 -> "stale_revision_ignored"
                    else -> null
                },
                sourceMode = EvidencePage.MODE_DATED_SNAPSHOT,
                receipts = previous?.receipts.orEmpty(),
            )
        return ExternalAdapterResult.Parsed(page, transitions, staleIgnored, rejectedInjections)
    }

    private fun parseStructuredSnapshot(
        doc: JSONObject,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val account = doc.optString("account").ifBlank { doc.optString("owner") }.trim()
        if (account.isEmpty()) return ExternalAdapterResult.Rejected("missing_messages_account")
        val provider = doc.optString("provider", doc.optString("messenger", "chat")).trim().lowercase()
        val binding = AssistantHashing.sha256Hex("messages|$provider|$account")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val sequence = doc.optLong("sequence", 0L)
        if (sequence <= 0L) return ExternalAdapterResult.Rejected("invalid_messages_sequence")
        if (previous != null && sequence < previous.sequence) {
            return ExternalAdapterResult.Rejected("sequence_regression")
        }
        val collectedAt = doc.optLong("collectedAtMs", doc.optLong("collected_ms", nowMs))
        val staleAfter = doc.optLong("staleAfterMs", DEFAULT_STALE_MS).coerceAtLeast(60_000L)
        val snapshotStale = collectedAt > 0L && nowMs - collectedAt > staleAfter
        val complete = doc.optBoolean("complete", !doc.optBoolean("hasMore", false))
        val chats = doc.optJSONArray("chats") ?: JSONArray()
        if (chats.length() > MAX_CHATS) return ExternalAdapterResult.Rejected("messages_snapshot_too_large")

        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val receipts = LinkedHashMap<String, OperationReceipt>(previous?.receipts.orEmpty())
        doc.optJSONArray("receipts")?.let { arr ->
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val opId = r.optString("operation_id").ifBlank { r.optString("operationId") }.trim()
                val objId = r.optString("object_id").ifBlank { r.optString("chatId") }.trim()
                val rev = r.optLong("revision", 0L)
                val st = r.optString("status").trim()
                if (opId.isNotEmpty() && objId.isNotEmpty() && rev > 0L && st.isNotEmpty()) {
                    val prev = receipts[opId]
                    if (prev == null || rev >= prev.revision) {
                        receipts[opId] = OperationReceipt(opId, binding, objId, rev, st, r.optLong("confirmed_ms", nowMs))
                    }
                }
            }
        }
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        val seen = HashSet<String>()
        val staleIds = HashSet<String>()
        var staleIgnored = 0
        var rejectedInjections = 0

        for (i in 0 until chats.length()) {
            val row = chats.optJSONObject(i) ?: continue
            val id = ExternalTopicSanitizer.sanitizeIdentifier(row.optString("chatId").ifBlank { row.optString("id") })
                ?: continue
            if (!seen.add(id)) return ExternalAdapterResult.Rejected("duplicate_chat_id")
            val revision = row.optLong("revision", sequence).coerceAtLeast(1L)
            val prior = prevTracked[id]
            if (prior != null && revision < prior.revision) {
                staleIgnored++
                staleIds += id
                continue
            }
            val state = resolveChatState(row, account, id, receipts, binding)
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

            if (state.isSuppressed) {
                nextTracked[id] =
                    TrackedEvidenceItem(
                        id = id,
                        revision = revision,
                        state = state,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$id|$revision|${state.wire}").take(24),
                        deadlineAtMs = deadlineMs ?: prior?.deadlineAtMs,
                        observedAtMs = nowMs,
                        reopenCount = prior?.reopenCount ?: 0,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(id, ExternalSourceDomain.MESSAGES, prior?.state, state, revision)
                continue
            }

            val rawTopic = row.optString("topic").ifBlank { row.optString("summary") }.ifBlank { row.optString("title") }.trim()
            if (ExternalTopicSanitizer.looksLikeOtpOrSecret(rawTopic)) continue
            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(rawTopic)) rejectedInjections++
            val topic = ExternalTopicSanitizer.sanitizeTopic(ExternalTopicSanitizer.redactPhoneNumbers(rawTopic), 220)
            if (topic == null) {
                rejectedInjections++
                continue
            }
            val reopened = prior != null && prior.state.isTerminal && revision > prior.revision
            val sameRevision = prior != null && revision == prior.revision && !prior.state.isTerminal
            val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
            val effectiveState =
                when {
                    reopened && state != ExternalItemState.FAILED -> ExternalItemState.REOPENED
                    sameRevision && prior != null && prior.state == ExternalItemState.REOPENED && state != ExternalItemState.FAILED -> ExternalItemState.REOPENED
                    else -> state
                }
            val key = AssistantHashing.sha256Hex("$binding|$id|$revision|r$reopenCount")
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
            transitions += ExternalItemTransition(id, ExternalSourceDomain.MESSAGES, prior?.state, effectiveState, revision)
            if (!snapshotStale && expiresMs > nowMs) {
                evidence += FollowEvidence(key = key, topic = topic, expiresAt = expiresMs, verify = state == ExternalItemState.FAILED)
            }
        }

        if (complete && !snapshotStale) {
            ExternalSourceAdapters.markMissingActiveItems(
                prevTracked = prevTracked,
                nextTracked = nextTracked,
                seenIds = seen,
                binding = binding,
                domain = ExternalSourceDomain.MESSAGES,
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
            seenIds = seen,
            nowMs = nowMs,
        )

        val page =
            EvidencePage(
                binding = binding,
                sequence = sequence,
                partial = !complete || snapshotStale,
                evidence = evidence,
                domain = ExternalSourceDomain.MESSAGES.wire,
                tracked = EvidencePage.pruneTracked(nextTracked),
                checkedAtMs = nowMs,
                gapReason = when {
                    snapshotStale -> "stale_messages_snapshot"
                    !complete -> "partial_messages_page"
                    staleIgnored > 0 -> "stale_revision_ignored"
                    else -> null
                },
                sourceMode = EvidencePage.MODE_DATED_SNAPSHOT,
                receipts = EvidencePage.pruneReceipts(receipts),
            )
        return ExternalAdapterResult.Parsed(page, transitions, staleIgnored, rejectedInjections)
    }

    private data class TelegramMessageEntry(
        val index: Int,
        val id: Long,
        val ts: Long,
        val fromOwner: Boolean,
        val text: String,
        val status: String,
        val draft: Boolean,
        val explicitConfirmed: Boolean?,
        val replyToId: String?,
    )

    private data class ChatMessageEntry(
        val index: Int,
        val id: String?,
        val ts: Long,
        val outbound: Boolean,
        val direction: String,
        val status: String,
        val draft: Boolean,
        val explicitConfirmed: Boolean?,
        val replyTo: String?,
        val targetChatId: String?,
        val operationId: String?,
    )

    private fun isConfirmedTelegramOutbound(msg: TelegramMessageEntry): Boolean {
        if (msg.draft || msg.explicitConfirmed == false) return false
        if (msg.status in setOf("deleted", "cancelled", "retracted")) return false
        if (msg.status in unconfirmedSendStatuses) return false
        return msg.status.isEmpty() || msg.status in confirmedSendStatuses
    }

    private fun resolveChatState(
        chat: JSONObject,
        account: String,
        chatId: String,
        receipts: Map<String, OperationReceipt>,
        binding: String,
    ): ExternalItemState {
        val status = chat.optString("status").trim().lowercase()
        when (status) {
            "resolved", "closed", "read", "done" -> return ExternalItemState.RESOLVED
            "cancelled", "canceled", "deleted", "retracted" -> return ExternalItemState.CANCELLED
        }
        val messages = chat.optJSONArray("messages")
        if (messages != null && messages.length() > 0) {
            return resolveChatMessages(messages, account, chatId, receipts, binding)
        }
        return when (status) {
            "sent", "replied", "delivered", "confirmed" -> ExternalItemState.SENT
            "failed", "unconfirmed", "unknown", "pending", "sending", "queued" -> ExternalItemState.FAILED
            "draft" -> ExternalItemState.NEEDS_REPLY
            "open" -> ExternalItemState.OPEN
            else -> ExternalItemState.NEEDS_REPLY
        }
    }

    private fun resolveChatMessages(
        messages: JSONArray,
        account: String,
        chatId: String,
        receipts: Map<String, OperationReceipt>,
        binding: String,
    ): ExternalItemState {
        val parsed = ArrayList<ChatMessageEntry>(messages.length())
        for (j in 0 until messages.length()) {
            val m = messages.optJSONObject(j) ?: continue
            val ts = m.optLong("timestampMs", m.optLong("dateMs", j.toLong()))
            val dir = m.optString("direction").trim().lowercase()
            val sender = m.optString("from").trim()
            val outbound =
                dir == "outbound" ||
                    dir == "sent" ||
                    (dir.isEmpty() && sender.equals(account, ignoreCase = true))
            val mst = m.optString("status").trim().lowercase()
            val draft = mst == "draft" || m.optBoolean("draft", false)
            val explicitConfirmed =
                if (m.has("confirmed") && !m.isNull("confirmed")) m.optBoolean("confirmed", false) else null
            val msgId =
                m.optString("messageId")
                    .ifBlank { m.optString("message_id") }
                    .ifBlank { m.optString("id") }
                    .trim()
                    .ifEmpty { null }
            val replyTo =
                m.optString("replyTo")
                    .ifBlank { m.optString("reply_to") }
                    .ifBlank { m.optString("inReplyTo") }
                    .ifBlank { m.optString("in_reply_to") }
                    .ifBlank { m.optString("replyToMessageId") }
                    .ifBlank { m.optString("reply_to_message_id") }
                    .trim()
                    .ifEmpty { null }
            val targetChatId =
                m.optString("chatId")
                    .ifBlank { m.optString("chat_id") }
                    .trim()
                    .ifEmpty { null }
            val operationId =
                m.optString("operationId")
                    .ifBlank { m.optString("operation_id") }
                    .trim()
                    .ifEmpty { null }
            parsed +=
                ChatMessageEntry(
                    index = j,
                    id = msgId,
                    ts = ts,
                    outbound = outbound,
                    direction = dir,
                    status = mst,
                    draft = draft,
                    explicitConfirmed = explicitConfirmed,
                    replyTo = replyTo,
                    targetChatId = targetChatId,
                    operationId = operationId,
                )
        }
        if (parsed.isEmpty()) return ExternalItemState.NEEDS_REPLY

        val ordered = parsed.sortedWith(compareBy<ChatMessageEntry> { it.ts }.thenBy { it.index })
        val latestInbound =
            ordered.lastOrNull { m ->
                !m.outbound && (m.targetChatId == null || m.targetChatId == chatId)
            }
        if (latestInbound != null) {
            if (latestInbound.status in setOf("deleted", "cancelled", "retracted")) {
                return ExternalItemState.CANCELLED
            }
            if (latestInbound.status in setOf("resolved", "closed", "read", "done")) {
                return ExternalItemState.RESOLVED
            }
            val subsequentOutbound =
                ordered.filter { m ->
                    m.outbound &&
                        (m.ts > latestInbound.ts || (m.ts == latestInbound.ts && m.index > latestInbound.index)) &&
                        isLinkedChatReply(m, latestInbound, chatId)
                }
            val lastConfirmed = subsequentOutbound.lastOrNull { isConfirmedChatOutbound(it, chatId, receipts, binding) }
            val unconfirmedAfterConfirmed =
                subsequentOutbound.any { m ->
                    isUnconfirmedChatOutbound(m, chatId, receipts, binding) &&
                        (lastConfirmed == null || m.ts > lastConfirmed.ts || (m.ts == lastConfirmed.ts && m.index > lastConfirmed.index))
                }
            if (unconfirmedAfterConfirmed) return ExternalItemState.FAILED
            if (lastConfirmed != null) return ExternalItemState.SENT
            return ExternalItemState.NEEDS_REPLY
        }

        val latest = ordered.last()
        return when {
            latest.status in setOf("deleted", "cancelled", "retracted") -> ExternalItemState.CANCELLED
            latest.status in setOf("resolved", "closed", "read", "done") -> ExternalItemState.RESOLVED
            latest.outbound && isConfirmedChatOutbound(latest, chatId, receipts, binding) -> ExternalItemState.SENT
            latest.outbound && isUnconfirmedChatOutbound(latest, chatId, receipts, binding) -> ExternalItemState.FAILED
            else -> ExternalItemState.NEEDS_REPLY
        }
    }

    private fun isLinkedChatReply(
        outbound: ChatMessageEntry,
        inbound: ChatMessageEntry,
        chatId: String,
    ): Boolean {
        if (outbound.targetChatId != null && outbound.targetChatId != chatId) return false
        if (outbound.replyTo != null) {
            val inboundId = inbound.id ?: return false
            if (outbound.replyTo != inboundId) return false
        }
        return true
    }

    private fun isConfirmedChatOutbound(
        msg: ChatMessageEntry,
        chatId: String,
        receipts: Map<String, OperationReceipt>,
        binding: String,
    ): Boolean {
        if (msg.targetChatId != null && msg.targetChatId != chatId) return false
        if (msg.draft || msg.explicitConfirmed == false) return false
        if (msg.status in setOf("deleted", "cancelled", "retracted")) return false
        val receipt = msg.operationId?.let { receipts[it] }
        if (receipt != null) {
            val receiptMatchesTarget = receipt.binding == binding && receipt.objectId == chatId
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

    private fun isUnconfirmedChatOutbound(
        msg: ChatMessageEntry,
        chatId: String,
        receipts: Map<String, OperationReceipt>,
        binding: String,
    ): Boolean {
        if (msg.targetChatId != null && msg.targetChatId != chatId) return false
        if (msg.draft) return false
        if (msg.status in setOf("deleted", "cancelled", "retracted")) return false
        return !isConfirmedChatOutbound(msg, chatId, receipts, binding)
    }

    private fun parseTelegramIsoMs(raw: String): Long? {
        val v = raw.trim()
        if (v.isEmpty()) return null
        return runCatching { Instant.parse(v).toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(v).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
    }

    private fun extractTelegramText(raw: Any?): String =
        when (raw) {
            is String -> raw.trim()
            is JSONArray ->
                buildString {
                    for (i in 0 until raw.length()) {
                        when (val part = raw.opt(i)) {
                            is String -> append(part)
                            is JSONObject -> append(part.optString("text"))
                        }
                    }
                }.trim()
            else -> ""
        }
}
