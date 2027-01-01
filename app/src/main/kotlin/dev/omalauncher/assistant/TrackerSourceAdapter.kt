package dev.omalauncher.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

object TrackerSourceAdapter {
    private const val MAX_ITEMS = 100
    private const val DEFAULT_EXPIRY_MS = 14L * 24 * 60 * 60 * 1000
    private const val DEFAULT_STALE_MS = 7L * 24 * 60 * 60 * 1000
    private val todoLineRegex = Regex("""^\s*[-*]\s+\[([ xX\-])]\s+(.+?)\s*$""")
    private val explicitIdRegex = Regex("""\[#([A-Za-z0-9._-]{1,48})]""")
    private val dueDateRegex = Regex("""(?i)(?:\(\s*due\s*:\s*(\d{4}-\d{2}-\d{2})\s*\)|@due\(\s*(\d{4}-\d{2}-\d{2})\s*\)|due\s*:\s*(\d{4}-\d{2}-\d{2}))""")

    fun parse(
        text: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ExternalAdapterResult.Rejected("empty_tracker_source")
        val lower = reference.lowercase()
        return if (lower.endsWith(".todo.md") || lower.endsWith(".tasks.md")) {
            parseMarkdownTodo(text, reference, previous, nowMs)
        } else {
            parseJsonSnapshot(trimmed, previous, nowMs)
        }
    }

    private fun parseJsonSnapshot(
        raw: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val doc = runCatching { JSONObject(raw) }.getOrNull()
            ?: return ExternalAdapterResult.Rejected("invalid_tracker_json")
        val account = doc.optString("account").ifBlank { doc.optString("owner") }.trim().lowercase()
        if (account.isEmpty()) return ExternalAdapterResult.Rejected("missing_tracker_account")
        val provider = doc.optString("tracker").ifBlank { doc.optString("provider", "tracker") }.trim().lowercase()
        val project = doc.optString("project").ifBlank { doc.optString("repo") }.trim().lowercase()
        val binding = AssistantHashing.sha256Hex("tasks|$provider|$account|$project")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val sequence = doc.optLong("sequence", 0L)
        if (sequence <= 0L) return ExternalAdapterResult.Rejected("invalid_tracker_sequence")
        if (previous != null && sequence < previous.sequence) {
            return ExternalAdapterResult.Rejected("sequence_regression")
        }
        val collectedAt = doc.optLong("collectedAtMs", doc.optLong("collected_ms", nowMs))
        val staleAfter = doc.optLong("staleAfterMs", DEFAULT_STALE_MS).coerceAtLeast(60_000L)
        val snapshotStale = collectedAt > 0L && nowMs - collectedAt > staleAfter
        val complete = doc.optBoolean("complete", !doc.optBoolean("hasMore", false))

        val rows = collectItemRows(doc)
        if (rows.size > MAX_ITEMS) return ExternalAdapterResult.Rejected("tracker_snapshot_too_large")

        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        val seen = HashSet<String>()
        val staleIds = HashSet<String>()
        var staleIgnored = 0
        var rejectedInjections = 0

        for (row in rows) {
            val rawId = row.optString("id").ifBlank { row.optString("key") }.ifBlank { row.opt("number")?.toString().orEmpty() }
            val id = ExternalTopicSanitizer.sanitizeIdentifier(rawId) ?: continue
            if (!seen.add(id)) return ExternalAdapterResult.Rejected("duplicate_tracker_item")
            val revision =
                row.optLong("revision", row.optLong("version", row.optLong("updatedAtMs", sequence)))
                    .coerceAtLeast(1L)
            val prior = prevTracked[id]
            if (prior != null && revision < prior.revision) {
                staleIgnored++
                staleIds += id
                continue
            }

            val statusRaw = row.optString("status").ifBlank { row.optString("state") }.trim().lowercase()
            val parsedStatus = classifyTrackerStatus(statusRaw)
            val dueAtMs = parseDueMs(row)
            val explicitExpiresMs =
                when {
                    row.has("expiresMs") && !row.isNull("expiresMs") -> row.optLong("expiresMs")
                    row.has("expires_ms") && !row.isNull("expires_ms") -> row.optLong("expires_ms")
                    else -> null
                }

            if (parsedStatus.isSuppressed) {
                nextTracked[id] =
                    TrackedEvidenceItem(
                        id = id,
                        revision = revision,
                        state = parsedStatus,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$id|$revision|${parsedStatus.wire}").take(24),
                        deadlineAtMs = dueAtMs ?: prior?.deadlineAtMs,
                        observedAtMs = nowMs,
                        reopenCount = prior?.reopenCount ?: 0,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(id, ExternalSourceDomain.TRACKER, prior?.state, parsedStatus, revision)
                continue
            }

            val rawTitle = row.optString("title").ifBlank { row.optString("summary") }.trim()
            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(rawTitle)) rejectedInjections++
            val cleanTitle = ExternalTopicSanitizer.sanitizeTopic(rawTitle, 200)
            if (cleanTitle == null) {
                rejectedInjections++
                continue
            }
            val label =
                if (id.length <= 24 && !cleanTitle.startsWith(id, ignoreCase = true)) {
                    "$id: $cleanTitle".take(220)
                } else {
                    cleanTitle
                }

            val reopened = prior != null && prior.state.isTerminal && revision > prior.revision
            val sameRevision = prior != null && revision == prior.revision && !prior.state.isTerminal
            val rescheduled =
                !reopened && prior != null && !prior.state.isTerminal &&
                    dueAtMs != null && prior.deadlineAtMs != null && dueAtMs != prior.deadlineAtMs
            val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
            val effectiveState =
                when {
                    reopened -> ExternalItemState.REOPENED
                    rescheduled -> ExternalItemState.RESCHEDULED
                    sameRevision && prior != null && (prior.state == ExternalItemState.REOPENED || prior.state == ExternalItemState.RESCHEDULED) -> prior.state
                    else -> parsedStatus
                }
            val key = AssistantHashing.sha256Hex("$binding|$id|$revision|r$reopenCount|d${dueAtMs ?: 0L}")
            val sameSignal = prior != null && prior.state.isActiveSignal && revision == prior.revision && prior.fingerprint == key.take(24)
            val expiresAt =
                explicitExpiresMs
                    ?: dueAtMs
                    ?: ExternalSourceAdapters.resolveDefaultExpiry(previous, prior, key, sameSignal, nowMs, DEFAULT_EXPIRY_MS)
            nextTracked[id] =
                TrackedEvidenceItem(
                    id = id,
                    revision = revision,
                    state = effectiveState,
                    fingerprint = key.take(24),
                    deadlineAtMs = dueAtMs,
                    observedAtMs = nowMs,
                    reopenCount = reopenCount,
                    expiresAtMs = expiresAt,
                ).withStableObservation(prior)
            transitions +=
                ExternalItemTransition(
                    id = id,
                    domain = ExternalSourceDomain.TRACKER,
                    previousState = prior?.state,
                    currentState = effectiveState,
                    revision = revision,
                    detail = when {
                        reopened -> "reopened"
                        rescheduled -> "deadline_changed"
                        else -> ""
                    },
                )
            val verify = effectiveState == ExternalItemState.FAILED
            if (!snapshotStale && expiresAt > nowMs) {
                evidence += FollowEvidence(key = key, topic = label, expiresAt = expiresAt, verify = verify)
            }
        }

        if (complete && !snapshotStale) {
            ExternalSourceAdapters.markMissingActiveItems(
                prevTracked = prevTracked,
                nextTracked = nextTracked,
                seenIds = seen,
                binding = binding,
                domain = ExternalSourceDomain.TRACKER,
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

        val receipts = LinkedHashMap<String, OperationReceipt>(previous?.receipts.orEmpty())
        doc.optJSONArray("receipts")?.let { arr ->
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val opId = r.optString("operation_id").ifBlank { r.optString("operationId") }.trim()
                val objId = r.optString("object_id").ifBlank { r.optString("id") }.trim()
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

        val page =
            EvidencePage(
                binding = binding,
                sequence = sequence,
                partial = !complete || snapshotStale,
                evidence = evidence,
                domain = ExternalSourceDomain.TRACKER.wire,
                tracked = EvidencePage.pruneTracked(nextTracked),
                checkedAtMs = nowMs,
                gapReason = when {
                    snapshotStale -> "stale_tracker_snapshot"
                    !complete -> "partial_tracker_page"
                    staleIgnored > 0 -> "stale_revision_ignored"
                    else -> null
                },
                sourceMode = EvidencePage.MODE_DATED_SNAPSHOT,
                receipts = EvidencePage.pruneReceipts(receipts),
            )
        return ExternalAdapterResult.Parsed(page, transitions, staleIgnored, rejectedInjections)
    }

    private fun parseMarkdownTodo(
        raw: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        var declaredAccount = ""
        val parsedLines = ArrayList<Triple<Char, String, Long?>>()
        var truncated = false
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("account:", ignoreCase = true) || trimmed.startsWith("# account:", ignoreCase = true)) {
                val acc = trimmed.substringAfter(':').trim().lowercase()
                if (acc.isNotEmpty() && declaredAccount.isEmpty()) declaredAccount = acc
                continue
            }
            val match = todoLineRegex.matchEntire(line) ?: continue
            if (parsedLines.size >= MAX_ITEMS) {
                truncated = true
                break
            }
            val mark = match.groupValues[1][0]
            val body = match.groupValues[2].trim()
            val dueMatch = dueDateRegex.find(body)
            val dateStr = dueMatch?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
            val dueMs = dateStr?.let { parseIsoDateEndMs(it) }
            parsedLines += Triple(mark, body, dueMs)
        }

        val accountKey = declaredAccount.ifEmpty { "todo:${reference.lowercase()}" }
        val binding = AssistantHashing.sha256Hex("tasks|markdown|$accountKey")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }

        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        val seenIds = HashSet<String>()
        var rejectedInjections = 0

        for ((mark, rawBody, dueMs) in parsedLines) {
            val explicitId = explicitIdRegex.find(rawBody)?.groupValues?.get(1)
            val stem =
                dueDateRegex.replace(explicitIdRegex.replace(rawBody, ""), "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            if (stem.isEmpty()) continue
            val id = explicitId ?: AssistantHashing.sha256Hex(stem.lowercase()).take(16)
            seenIds += id
            val prior = prevTracked[id]
            val prevEv = prior?.let { p -> previous?.evidence?.firstOrNull { it.key.take(24) == p.fingerprint } }

            val state =
                when (mark) {
                    'x', 'X' -> ExternalItemState.CLOSED
                    '-' -> ExternalItemState.CANCELLED
                    else -> ExternalItemState.OPEN
                }
            if (state.isSuppressed) {
                val rev =
                    when {
                        prior == null -> 1L
                        state != prior.state -> prior.revision + 1L
                        else -> prior.revision
                    }
                nextTracked[id] =
                    TrackedEvidenceItem(
                        id = id,
                        revision = rev,
                        state = state,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$id|$rev|${state.wire}").take(24),
                        deadlineAtMs = dueMs ?: prior?.deadlineAtMs,
                        observedAtMs = nowMs,
                        reopenCount = prior?.reopenCount ?: 0,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(id, ExternalSourceDomain.TRACKER, prior?.state, state, rev)
                continue
            }

            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(stem)) rejectedInjections++
            val topic = ExternalTopicSanitizer.sanitizeTopic(stem, 220)
            if (topic == null) {
                rejectedInjections++
                continue
            }
            val reopened = prior != null && prior.state.isTerminal
            val deadlineChanged = !reopened && prior != null && !prior.state.isTerminal && dueMs != prior.deadlineAtMs
            val moved = deadlineChanged && dueMs != null && prior?.deadlineAtMs != null
            val topicChanged = !reopened && prevEv != null && prevEv.topic != topic
            val effectiveState =
                when {
                    reopened -> ExternalItemState.REOPENED
                    moved -> ExternalItemState.RESCHEDULED
                    !reopened && prior != null && (prior.state == ExternalItemState.REOPENED || prior.state == ExternalItemState.RESCHEDULED) -> prior.state
                    else -> state
                }
            val rev =
                when {
                    prior == null -> 1L
                    reopened || deadlineChanged || topicChanged || effectiveState != prior.state -> prior.revision + 1L
                    else -> prior.revision
                }
            val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
            val key = AssistantHashing.sha256Hex("$binding|$id|$rev|r$reopenCount|d${dueMs ?: 0L}")
            val sameSignal = prior != null && prior.state.isActiveSignal && rev == prior.revision && prior.fingerprint == key.take(24)
            val expiresAt =
                dueMs
                    ?: ExternalSourceAdapters.resolveDefaultExpiry(previous, prior, key, sameSignal, nowMs, DEFAULT_EXPIRY_MS)
            nextTracked[id] =
                TrackedEvidenceItem(
                    id = id,
                    revision = rev,
                    state = effectiveState,
                    fingerprint = key.take(24),
                    deadlineAtMs = dueMs,
                    observedAtMs = nowMs,
                    reopenCount = reopenCount,
                    expiresAtMs = expiresAt,
                ).withStableObservation(prior)
            transitions += ExternalItemTransition(id, ExternalSourceDomain.TRACKER, prior?.state, effectiveState, rev)
            if (expiresAt > nowMs) {
                evidence += FollowEvidence(key = key, topic = topic, expiresAt = expiresAt, verify = false)
            }
        }

        if (!truncated) {
            ExternalSourceAdapters.markMissingActiveItems(
                prevTracked = prevTracked,
                nextTracked = nextTracked,
                seenIds = seenIds,
                binding = binding,
                domain = ExternalSourceDomain.TRACKER,
                removedState = ExternalItemState.CANCELLED,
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
        val seq = ExternalSourceAdapters.stableSequence(previous, evidence, prunedTracked, truncated)
        val page =
            EvidencePage(
                binding = binding,
                sequence = seq,
                partial = truncated,
                evidence = evidence,
                domain = ExternalSourceDomain.TRACKER.wire,
                tracked = prunedTracked,
                checkedAtMs = nowMs,
                gapReason = if (truncated) "todo_item_limit" else null,
                sourceMode = EvidencePage.MODE_DATED_SNAPSHOT,
                receipts = previous?.receipts.orEmpty(),
            )
        return ExternalAdapterResult.Parsed(page, transitions, 0, rejectedInjections)
    }

    private fun collectItemRows(doc: JSONObject): List<JSONObject> {
        val keys = listOf("issues", "pull_requests", "prs", "todos", "items")
        val out = ArrayList<JSONObject>()
        for (k in keys) {
            val arr = doc.optJSONArray(k) ?: continue
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out += it }
            }
        }
        return out
    }

    private fun classifyTrackerStatus(status: String): ExternalItemState =
        when (status) {
            "closed", "done", "completed", "merged", "approved" -> ExternalItemState.CLOSED
            "resolved" -> ExternalItemState.RESOLVED
            "cancelled", "canceled", "wontfix", "rejected", "deleted" -> ExternalItemState.CANCELLED
            "ci_failed", "checks_failed", "merge_conflict", "blocked", "failed" -> ExternalItemState.FAILED
            "review_requested", "changes_requested", "needs_reply" -> ExternalItemState.NEEDS_REPLY
            "reopened" -> ExternalItemState.REOPENED
            "changed", "rescheduled" -> ExternalItemState.CHANGED
            else -> ExternalItemState.OPEN
        }

    private fun parseDueMs(row: JSONObject): Long? {
        for (k in listOf("dueAtMs", "deadlineMs", "due_ms", "deadline_ms")) {
            if (row.has(k) && !row.isNull(k)) {
                val v = row.optLong(k, 0L)
                if (v > 0L) return v
            }
        }
        val iso = row.optString("dueDate").ifBlank { row.optString("due_date") }.trim()
        if (iso.isEmpty()) return null
        return runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull() ?: parseIsoDateEndMs(iso)
    }

    private fun parseIsoDateEndMs(isoDate: String): Long? =
        runCatching {
            LocalDate.parse(isoDate).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() - 1L
        }.getOrNull()
}
