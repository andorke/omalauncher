package dev.omalauncher.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

object OpenClawSourceAdapter {
    private const val MAX_RUNS = 100
    private const val DEFAULT_STALE_AFTER_MS = 15L * 60 * 1000
    private const val DEFAULT_HEARTBEAT_TIMEOUT_MS = 5L * 60 * 1000
    private const val DEFAULT_EXPIRY_MS = 24L * 60 * 60 * 1000

    fun parse(
        text: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val doc = runCatching { JSONObject(text.trim()) }.getOrNull()
            ?: return ExternalAdapterResult.Rejected("invalid_openclaw_json")
        val account = doc.optString("account").ifBlank { doc.optString("owner") }.trim().lowercase()
        val instance = doc.optString("instance").ifBlank { doc.optString("instanceId") }.trim().lowercase()
        if (account.isEmpty() || instance.isEmpty()) {
            return ExternalAdapterResult.Rejected("missing_openclaw_identity")
        }
        val binding = AssistantHashing.sha256Hex("openclaw|$account|$instance")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val sequence = doc.optLong("sequence", 0L)
        if (sequence <= 0L) return ExternalAdapterResult.Rejected("invalid_openclaw_sequence")
        if (previous != null && sequence < previous.sequence) {
            return ExternalAdapterResult.Rejected("sequence_regression")
        }
        val collectedAt = doc.optLong("collectedAtMs", doc.optLong("collected_ms", nowMs))
        val staleAfter = doc.optLong("staleAfterMs", doc.optLong("stale_after_ms", DEFAULT_STALE_AFTER_MS)).coerceAtLeast(30_000L)
        val snapshotStale = collectedAt > 0L && nowMs - collectedAt > staleAfter
        val complete = doc.optBoolean("complete", !doc.optBoolean("hasMore", false))
        val inGlobalMaintenance = isInMaintenanceWindow(doc.optJSONObject("maintenance"), nowMs) ||
            doc.optLong("maintenanceUntilMs", 0L) > nowMs

        val runs = doc.optJSONArray("runs") ?: doc.optJSONArray("jobs") ?: JSONArray()
        if (runs.length() > MAX_RUNS) return ExternalAdapterResult.Rejected("openclaw_snapshot_too_large")

        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        val seen = HashSet<String>()
        val staleIds = HashSet<String>()
        var staleIgnored = 0
        var rejectedInjections = 0
        var anyUncertain = snapshotStale

        val latestByRun = LinkedHashMap<String, JSONObject>()
        for (i in 0 until runs.length()) {
            val row = runs.optJSONObject(i) ?: continue
            val rowInstance = row.optString("instance").ifBlank { row.optString("instanceId") }.trim().lowercase()
            if (rowInstance.isNotEmpty() && rowInstance != instance) continue
            val runId = ExternalTopicSanitizer.sanitizeIdentifier(row.optString("runId").ifBlank { row.optString("id") })
                ?: continue
            val attempt = row.optInt("attempt", 1).coerceAtLeast(1)
            val existing = latestByRun[runId]
            val existingAttempt = existing?.optInt("attempt", 1)?.coerceAtLeast(1) ?: 0
            if (existing == null || attempt >= existingAttempt) {
                latestByRun[runId] = row
            }
        }

        for ((runId, row) in latestByRun) {
            seen += runId
            val attempt = row.optInt("attempt", 1).coerceAtLeast(1)
            val revision = row.optLong("revision", row.optLong("updatedAtMs", sequence)).coerceAtLeast(1L)
            val prior = prevTracked[runId]
            if (prior != null && revision < prior.revision) {
                staleIgnored++
                staleIds += runId
                continue
            }

            val statusRaw = row.optString("status").trim().lowercase()
            val lastHeartbeat = row.optLong("lastHeartbeatMs", row.optLong("last_heartbeat_ms", 0L))
            val hbTimeout = row.optLong("heartbeatTimeoutMs", DEFAULT_HEARTBEAT_TIMEOUT_MS).coerceAtLeast(10_000L)
            val heartbeatMissed = lastHeartbeat > 0L && nowMs - lastHeartbeat > hbTimeout
            val artifactExpected = row.optBoolean("artifactExpected", false)
            val artifactVerified = row.optBoolean("artifactVerified", !artifactExpected)
            val runInMaintenance = inGlobalMaintenance || statusRaw == "maintenance" || row.optLong("maintenanceUntilMs", 0L) > nowMs

            val state =
                when {
                    runInMaintenance -> ExternalItemState.MAINTENANCE
                    statusRaw in setOf("cancelled", "canceled", "aborted") -> ExternalItemState.CANCELLED
                    statusRaw in setOf("completed", "succeeded", "done", "ok") ->
                        if (artifactExpected && !artifactVerified) ExternalItemState.STALE else ExternalItemState.RESOLVED
                    statusRaw in setOf("running", "queued", "in_progress") ->
                        if (heartbeatMissed) ExternalItemState.STALE else ExternalItemState.HEALTHY
                    statusRaw in setOf("unknown", "unconfirmed", "lost", "stale") -> ExternalItemState.STALE
                    statusRaw in setOf("waiting_input", "waiting_approval", "needs_input") -> ExternalItemState.NEEDS_REPLY
                    statusRaw in setOf("degraded", "warning") -> ExternalItemState.DEGRADED
                    statusRaw in setOf("failed", "error", "crashed", "timeout") -> ExternalItemState.FAILED
                    else -> ExternalItemState.STALE
                }

            if (state == ExternalItemState.STALE) anyUncertain = true

            if (state.isSuppressed) {
                nextTracked[runId] =
                    TrackedEvidenceItem(
                        id = runId,
                        revision = revision,
                        state = state,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$runId|$revision|${state.wire}").take(24),
                        observedAtMs = nowMs,
                        incidentKey = "$runId#a$attempt",
                        reopenCount = prior?.reopenCount ?: 0,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(runId, ExternalSourceDomain.OPENCLAW, prior?.state, state, revision)
                continue
            }

            val rawGoal = row.optString("goal").ifBlank { row.optString("topic") }.ifBlank { row.optString("label") }.trim()
            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(rawGoal)) rejectedInjections++
            val cleanGoal = ExternalTopicSanitizer.sanitizeTopic(rawGoal, 180)
            if (cleanGoal == null) {
                rejectedInjections++
                continue
            }

            val incidentKey = "$runId#a$attempt|${state.wire}"
            val reopened = prior != null && prior.state.isTerminal && revision > prior.revision
            val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
            val key = AssistantHashing.sha256Hex("$binding|$incidentKey|r$reopenCount")
            val explicitExpiresMs =
                when {
                    row.has("expiresMs") && !row.isNull("expiresMs") -> row.optLong("expiresMs")
                    row.has("expires_ms") && !row.isNull("expires_ms") -> row.optLong("expires_ms")
                    else -> null
                }
            val sameSignal = prior != null && prior.state.isActiveSignal && revision == prior.revision && prior.fingerprint == key.take(24)
            val expiresAt =
                explicitExpiresMs
                    ?: ExternalSourceAdapters.resolveDefaultExpiry(previous, prior, key, sameSignal, nowMs, DEFAULT_EXPIRY_MS)

            nextTracked[runId] =
                TrackedEvidenceItem(
                    id = runId,
                    revision = revision,
                    state = state,
                    fingerprint = key.take(24),
                    observedAtMs = nowMs,
                    incidentKey = incidentKey,
                    reopenCount = reopenCount,
                    expiresAtMs = expiresAt,
                ).withStableObservation(prior)
            transitions +=
                ExternalItemTransition(
                    id = runId,
                    domain = ExternalSourceDomain.OPENCLAW,
                    previousState = prior?.state,
                    currentState = state,
                    revision = revision,
                    detail = if (heartbeatMissed) "heartbeat_missed" else "attempt_$attempt",
                )
            if (!snapshotStale && expiresAt > nowMs) {
                evidence += FollowEvidence(key = key, topic = cleanGoal, expiresAt = expiresAt, verify = true)
            }
        }

        if (complete && !snapshotStale) {
            ExternalSourceAdapters.markMissingActiveItems(
                prevTracked = prevTracked,
                nextTracked = nextTracked,
                seenIds = seen,
                binding = binding,
                domain = ExternalSourceDomain.OPENCLAW,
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
                val objId = r.optString("object_id").ifBlank { r.optString("runId") }.trim()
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
                partial = !complete || anyUncertain,
                evidence = evidence,
                domain = ExternalSourceDomain.OPENCLAW.wire,
                tracked = EvidencePage.pruneTracked(nextTracked),
                checkedAtMs = nowMs,
                gapReason = when {
                    snapshotStale -> "openclaw_snapshot_stale"
                    anyUncertain -> "openclaw_signal_uncertain"
                    !complete -> "partial_openclaw_page"
                    staleIgnored > 0 -> "stale_revision_ignored"
                    else -> null
                },
                sourceMode = EvidencePage.MODE_DATED_SNAPSHOT,
                receipts = EvidencePage.pruneReceipts(receipts),
            )
        return ExternalAdapterResult.Parsed(page, transitions, staleIgnored, rejectedInjections)
    }

    private fun isInMaintenanceWindow(obj: JSONObject?, nowMs: Long): Boolean {
        if (obj == null) return false
        if (obj.optBoolean("active", false)) return true
        val start = obj.optLong("startMs", obj.optLong("start_ms", 0L))
        val end = obj.optLong("endMs", obj.optLong("end_ms", 0L))
        return start > 0L && end > start && nowMs in start..end
    }
}

object VpsSourceAdapter {
    private const val MAX_ITEMS = 100
    private const val DEFAULT_STALE_AFTER_MS = 10L * 60 * 1000
    private const val DEFAULT_EXPIRY_MS = 12L * 60 * 60 * 1000

    private data class MaintenanceWindow(
        val node: String?,
        val service: String?,
        val startMs: Long,
        val endMs: Long,
    ) {
        fun covers(targetNode: String, targetService: String, nowMs: Long): Boolean {
            if (nowMs !in startMs..endMs) return false
            val nodeOk = node == null || node == "*" || node.equals(targetNode, ignoreCase = true)
            val svcOk = service == null || service == "*" || service.equals(targetService, ignoreCase = true)
            return nodeOk && svcOk
        }
    }

    fun parse(
        text: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val doc = runCatching { JSONObject(text.trim()) }.getOrNull()
            ?: return ExternalAdapterResult.Rejected("invalid_vps_json")
        val account = doc.optString("account").ifBlank { doc.optString("owner") }.trim().lowercase()
        val inventory = doc.optString("inventory").ifBlank { doc.optString("cluster") }.ifBlank { "default" }.trim().lowercase()
        if (account.isEmpty()) return ExternalAdapterResult.Rejected("missing_vps_account")
        val binding = AssistantHashing.sha256Hex("vps|$account|$inventory")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val sequence = doc.optLong("sequence", 0L)
        if (sequence <= 0L) return ExternalAdapterResult.Rejected("invalid_vps_sequence")
        if (previous != null && sequence < previous.sequence) {
            return ExternalAdapterResult.Rejected("sequence_regression")
        }
        val collectedAt = doc.optLong("collectedAtMs", doc.optLong("collected_ms", nowMs))
        val staleAfter = doc.optLong("staleAfterMs", doc.optLong("stale_after_ms", DEFAULT_STALE_AFTER_MS)).coerceAtLeast(30_000L)
        val snapshotStale = collectedAt > 0L && nowMs - collectedAt > staleAfter
        val complete = doc.optBoolean("complete", !doc.optBoolean("hasMore", false))

        val allowedNodes = parseAllowedNodes(doc.optJSONArray("allowedNodes") ?: doc.optJSONArray("allowed_nodes"))
        val maintenanceWindows = parseMaintenanceWindows(doc.optJSONArray("maintenanceWindows") ?: doc.optJSONArray("maintenance_windows"))

        if (doc.has("alerts") && doc.optJSONArray("alerts") != null && !doc.has("nodes") && !doc.has("services")) {
            return parseAlertmanagerSnapshot(doc, binding, sequence, snapshotStale, complete, allowedNodes, maintenanceWindows, previous, nowMs)
        }

        val items = collectServiceRows(doc)
        if (items.size > MAX_ITEMS) return ExternalAdapterResult.Rejected("vps_snapshot_too_large")

        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        val seen = HashSet<String>()
        val preserveIds = HashSet<String>()
        var staleIgnored = 0
        var rejectedInjections = 0
        var monitorUnreachable = snapshotStale

        for (row in items) {
            val node = ExternalTopicSanitizer.sanitizeIdentifier(row.optString("node").ifBlank { row.optString("host") }, 64)?.lowercase()
                ?: continue
            if (allowedNodes != null && node !in allowedNodes) continue
            val service = ExternalTopicSanitizer.sanitizeIdentifier(row.optString("service").ifBlank { row.optString("unit") }.ifBlank { "host" }, 64)?.lowercase()
                ?: continue
            val id = "$node/$service"
            if (!seen.add(id)) continue

            val revision = row.optLong("revision", row.optLong("observedAtMs", sequence)).coerceAtLeast(1L)
            val prior = prevTracked[id]
            if (prior != null && revision < prior.revision) {
                staleIgnored++
                preserveIds += id
                continue
            }

            val scrapeStatus = row.optString("scrapeStatus").ifBlank { row.optString("scrape_status") }.trim().lowercase()
            val statusRaw = row.optString("status").trim().lowercase()
            val inMaint =
                statusRaw == "maintenance" ||
                    row.optBoolean("inMaintenance", false) ||
                    row.optLong("maintenanceUntilMs", 0L) > nowMs ||
                    maintenanceWindows.any { it.covers(node, service, nowMs) }

            if (inMaint) {
                nextTracked[id] =
                    TrackedEvidenceItem(
                        id = id,
                        revision = revision,
                        state = ExternalItemState.MAINTENANCE,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$id|$revision|maintenance").take(24),
                        observedAtMs = nowMs,
                        incidentKey = prior?.incidentKey,
                        reopenCount = prior?.reopenCount ?: 0,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(id, ExternalSourceDomain.VPS, prior?.state, ExternalItemState.MAINTENANCE, revision, "maintenance")
                continue
            }

            val observedAt = row.optLong("observedAtMs", row.optLong("observed_ms", collectedAt))
            val itemStale = observedAt > 0L && nowMs - observedAt > staleAfter
            if (scrapeStatus in setOf("unreachable", "timeout", "auth_error", "collector_down") ||
                statusRaw in setOf("unreachable", "unknown") ||
                itemStale
            ) {
                monitorUnreachable = true
                if (prior != null && prior.state in setOf(ExternalItemState.FAILED, ExternalItemState.DEGRADED)) {
                    preserveIds += id
                }
                nextTracked[id] =
                    TrackedEvidenceItem(
                        id = id,
                        revision = revision,
                        state = ExternalItemState.STALE,
                        fingerprint = prior?.fingerprint ?: AssistantHashing.sha256Hex("$binding|$id|stale").take(24),
                        observedAtMs = nowMs,
                        incidentKey = prior?.incidentKey,
                        reopenCount = prior?.reopenCount ?: 0,
                        expiresAtMs = prior?.expiresAtMs,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(id, ExternalSourceDomain.VPS, prior?.state, ExternalItemState.STALE, revision, "monitoring_uncertain")
                continue
            }

            val evaluated = evaluateMetricsAndStatus(row, statusRaw)
            val minFailures = row.optInt("minConsecutiveFailures", row.optJSONObject("metrics")?.optInt("minFailures", 1) ?: 1).coerceAtLeast(1)
            val consecutiveFailures = row.optInt("consecutiveFailures", row.optJSONObject("metrics")?.optInt("consecutiveFailures", minFailures) ?: minFailures)
            val minRecovery = row.optInt("minRecoverySamples", 1).coerceAtLeast(1)
            val consecutiveHealthy = row.optInt("consecutiveHealthy", minRecovery)

            if (evaluated == ExternalItemState.HEALTHY) {
                if (prior != null && prior.state in setOf(ExternalItemState.FAILED, ExternalItemState.DEGRADED) && consecutiveHealthy < minRecovery) {
                    preserveIds += id
                    continue
                }
                nextTracked[id] =
                    TrackedEvidenceItem(
                        id = id,
                        revision = revision,
                        state = ExternalItemState.HEALTHY,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$id|$revision|healthy").take(24),
                        observedAtMs = nowMs,
                        incidentKey = null,
                        reopenCount = prior?.reopenCount ?: 0,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(id, ExternalSourceDomain.VPS, prior?.state, ExternalItemState.HEALTHY, revision, "recovered")
                continue
            }

            if (consecutiveFailures < minFailures) {
                transitions += ExternalItemTransition(id, ExternalSourceDomain.VPS, prior?.state, ExternalItemState.HEALTHY, revision, "flap_suppressed")
                continue
            }

            val faultClass = row.optString("incidentId").ifBlank { row.optString("faultClass") }.ifBlank { "service_fault" }.trim().lowercase()
            val incidentKey = "$node|$service|$faultClass"
            val ongoingSameIncident =
                prior != null &&
                    prior.state in setOf(ExternalItemState.FAILED, ExternalItemState.DEGRADED) &&
                    prior.incidentKey == incidentKey
            val reopened = prior != null && prior.state.isTerminal && revision > prior.revision
            val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
            val key = AssistantHashing.sha256Hex("$binding|$incidentKey|r$reopenCount")
            val rawSummary =
                row.optString("summary").ifBlank { row.optString("topic") }.ifBlank {
                    "$node $service ${evaluated.wire}"
                }
            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(rawSummary)) rejectedInjections++
            val topic = ExternalTopicSanitizer.sanitizeTopic(rawSummary, 200)
            if (topic == null) {
                rejectedInjections++
                continue
            }
            val explicitExpiresMs =
                when {
                    row.has("expiresMs") && !row.isNull("expiresMs") -> row.optLong("expiresMs")
                    row.has("expires_ms") && !row.isNull("expires_ms") -> row.optLong("expires_ms")
                    else -> null
                }
            val sameSignal = prior != null && prior.state.isActiveSignal && revision == prior.revision && prior.fingerprint == key.take(24)
            val expiresAt =
                explicitExpiresMs
                    ?: ExternalSourceAdapters.resolveDefaultExpiry(previous, prior, key, sameSignal, nowMs, DEFAULT_EXPIRY_MS)

            nextTracked[id] =
                TrackedEvidenceItem(
                    id = id,
                    revision = revision,
                    state = evaluated,
                    fingerprint = key.take(24),
                    observedAtMs = nowMs,
                    incidentKey = incidentKey,
                    reopenCount = reopenCount,
                    expiresAtMs = expiresAt,
                ).withStableObservation(prior)
            transitions +=
                ExternalItemTransition(
                    id = id,
                    domain = ExternalSourceDomain.VPS,
                    previousState = prior?.state,
                    currentState = evaluated,
                    revision = revision,
                    detail = if (ongoingSameIncident) "incident_deduplicated" else faultClass,
                )
            if (!snapshotStale && expiresAt > nowMs) {
                evidence += FollowEvidence(key = key, topic = topic, expiresAt = expiresAt, verify = true)
            }
        }

        if (complete && !snapshotStale && !monitorUnreachable) {
            ExternalSourceAdapters.markMissingActiveItems(
                prevTracked = prevTracked,
                nextTracked = nextTracked,
                seenIds = seen,
                binding = binding,
                domain = ExternalSourceDomain.VPS,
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
            preserveIds = preserveIds,
            retainMissingOnPartial = !complete,
            seenIds = seen,
            nowMs = nowMs,
        )

        val page =
            EvidencePage(
                binding = binding,
                sequence = sequence,
                partial = !complete || monitorUnreachable,
                evidence = evidence,
                domain = ExternalSourceDomain.VPS.wire,
                tracked = EvidencePage.pruneTracked(nextTracked),
                checkedAtMs = nowMs,
                gapReason = when {
                    snapshotStale -> "vps_monitoring_stale"
                    monitorUnreachable -> "vps_monitor_unreachable"
                    !complete -> "partial_vps_page"
                    staleIgnored > 0 -> "stale_revision_ignored"
                    else -> null
                },
                sourceMode = EvidencePage.MODE_DATED_SNAPSHOT,
                receipts = previous?.receipts.orEmpty(),
            )
        return ExternalAdapterResult.Parsed(page, transitions, staleIgnored, rejectedInjections)
    }

    private fun parseAlertmanagerSnapshot(
        doc: JSONObject,
        binding: String,
        sequence: Long,
        snapshotStale: Boolean,
        complete: Boolean,
        allowedNodes: Set<String>?,
        maintenanceWindows: List<MaintenanceWindow>,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val alerts = doc.getJSONArray("alerts")
        if (alerts.length() > MAX_ITEMS) return ExternalAdapterResult.Rejected("vps_alerts_too_large")
        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        val seen = HashSet<String>()
        val staleIds = HashSet<String>()
        var staleIgnored = 0
        var rejectedInjections = 0

        for (i in 0 until alerts.length()) {
            val alert = alerts.optJSONObject(i) ?: continue
            val labels = alert.optJSONObject("labels") ?: JSONObject()
            val annotations = alert.optJSONObject("annotations") ?: JSONObject()
            val node = labels.optString("node").ifBlank { labels.optString("instance") }.substringBefore(':').trim().lowercase()
            if (node.isNotEmpty() && allowedNodes != null && node !in allowedNodes) continue
            val service = labels.optString("service").ifBlank { labels.optString("job") }.ifBlank { labels.optString("alertname") }.trim().lowercase()
            val fp = ExternalTopicSanitizer.sanitizeIdentifier(alert.optString("fingerprint").ifBlank { "$node|$service|${labels.optString("alertname")}" }, 80)
                ?: continue
            if (!seen.add(fp)) continue
            val rev = alert.optLong("revision", sequence).coerceAtLeast(1L)
            val prior = prevTracked[fp]
            if (prior != null && rev < prior.revision) {
                staleIgnored++
                staleIds += fp
                continue
            }

            val alertStatus = alert.optString("status").trim().lowercase()
            if (maintenanceWindows.any { it.covers(node.ifEmpty { "*" }, service.ifEmpty { "*" }, nowMs) }) {
                nextTracked[fp] =
                    TrackedEvidenceItem(
                        id = fp,
                        revision = rev,
                        state = ExternalItemState.MAINTENANCE,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$fp|$rev|maint").take(24),
                        observedAtMs = nowMs,
                        incidentKey = fp,
                        reopenCount = prior?.reopenCount ?: 0,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(fp, ExternalSourceDomain.VPS, prior?.state, ExternalItemState.MAINTENANCE, rev)
                continue
            }

            if (alertStatus == "resolved" || alertStatus == "healthy") {
                nextTracked[fp] =
                    TrackedEvidenceItem(
                        id = fp,
                        revision = rev,
                        state = ExternalItemState.RESOLVED,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$fp|$rev|resolved").take(24),
                        observedAtMs = nowMs,
                        incidentKey = null,
                        reopenCount = prior?.reopenCount ?: 0,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(fp, ExternalSourceDomain.VPS, prior?.state, ExternalItemState.RESOLVED, rev)
                continue
            }

            val severity = labels.optString("severity").lowercase()
            val state = if (severity == "warning") ExternalItemState.DEGRADED else ExternalItemState.FAILED
            val reopened = prior != null && prior.state.isTerminal && rev > prior.revision
            val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
            val key = AssistantHashing.sha256Hex("$binding|$fp|r$reopenCount")
            val rawSummary =
                annotations.optString("summary")
                    .ifBlank { labels.optString("alertname") }
                    .ifBlank { "$node $service alert" }
            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(rawSummary)) rejectedInjections++
            val topic = ExternalTopicSanitizer.sanitizeTopic(rawSummary, 200)
            if (topic == null) {
                rejectedInjections++
                continue
            }
            val parsedEndsAt =
                alert.optString("endsAt")
                    .takeIf { it.isNotBlank() }
                    ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
                    ?.takeIf { it > 0L }
            val sameSignal = prior != null && prior.state.isActiveSignal && rev == prior.revision && prior.fingerprint == key.take(24)
            val endsAt =
                parsedEndsAt
                    ?: ExternalSourceAdapters.resolveDefaultExpiry(previous, prior, key, sameSignal, nowMs, DEFAULT_EXPIRY_MS)

            nextTracked[fp] =
                TrackedEvidenceItem(
                    id = fp,
                    revision = rev,
                    state = state,
                    fingerprint = key.take(24),
                    observedAtMs = nowMs,
                    incidentKey = fp,
                    reopenCount = reopenCount,
                    expiresAtMs = endsAt,
                ).withStableObservation(prior)
            transitions += ExternalItemTransition(fp, ExternalSourceDomain.VPS, prior?.state, state, rev)
            if (!snapshotStale && endsAt > nowMs) {
                evidence += FollowEvidence(key = key, topic = topic, expiresAt = endsAt, verify = true)
            }
        }

        if (complete && !snapshotStale) {
            ExternalSourceAdapters.markMissingActiveItems(
                prevTracked = prevTracked,
                nextTracked = nextTracked,
                seenIds = seen,
                binding = binding,
                domain = ExternalSourceDomain.VPS,
                removedState = ExternalItemState.RESOLVED,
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
                domain = ExternalSourceDomain.VPS.wire,
                tracked = EvidencePage.pruneTracked(nextTracked),
                checkedAtMs = nowMs,
                gapReason = when {
                    snapshotStale -> "vps_monitoring_stale"
                    !complete -> "partial_vps_page"
                    staleIgnored > 0 -> "stale_revision_ignored"
                    else -> null
                },
                sourceMode = EvidencePage.MODE_DATED_SNAPSHOT,
                receipts = previous?.receipts.orEmpty(),
            )
        return ExternalAdapterResult.Parsed(page, transitions, staleIgnored, rejectedInjections)
    }

    private fun collectServiceRows(doc: JSONObject): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        doc.optJSONArray("services")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out += it }
        }
        doc.optJSONArray("nodes")?.let { nodes ->
            for (i in 0 until nodes.length()) {
                val nodeObj = nodes.optJSONObject(i) ?: continue
                val nodeName = nodeObj.optString("node").ifBlank { nodeObj.optString("host") }.trim()
                val nested = nodeObj.optJSONArray("services")
                if (nested != null && nested.length() > 0) {
                    for (j in 0 until nested.length()) {
                        val svc = nested.optJSONObject(j) ?: continue
                        val copy = JSONObject(svc.toString())
                        if (!copy.has("node") && nodeName.isNotEmpty()) copy.put("node", nodeName)
                        if (!copy.has("scrapeStatus") && nodeObj.has("scrapeStatus")) copy.put("scrapeStatus", nodeObj.optString("scrapeStatus"))
                        if (!copy.has("observedAtMs") && nodeObj.has("observedAtMs")) copy.put("observedAtMs", nodeObj.optLong("observedAtMs"))
                        out += copy
                    }
                } else {
                    out += nodeObj
                }
            }
        }
        return out
    }

    private fun evaluateMetricsAndStatus(row: JSONObject, statusRaw: String): ExternalItemState {
        when (statusRaw) {
            "failed", "down", "critical", "firing", "crashed" -> return ExternalItemState.FAILED
            "degraded", "warning" -> return ExternalItemState.DEGRADED
        }
        val metrics = row.optJSONObject("metrics")
        if (metrics != null) {
            val cpu = metrics.optDouble("cpuPercent", -1.0)
            val cpuCrit = metrics.optDouble("cpuCrit", 95.0)
            val cpuWarn = metrics.optDouble("cpuWarn", 85.0)
            val mem = metrics.optDouble("memoryPercent", -1.0)
            val memCrit = metrics.optDouble("memoryCrit", 95.0)
            val memWarn = metrics.optDouble("memoryWarn", 85.0)
            val disk = metrics.optDouble("diskPercent", -1.0)
            val diskCrit = metrics.optDouble("diskCrit", 95.0)
            val diskWarn = metrics.optDouble("diskWarn", 85.0)
            val errRate = metrics.optDouble("errorRate", -1.0)
            val errCrit = metrics.optDouble("errorRateCrit", 5.0)
            val errWarn = metrics.optDouble("errorRateWarn", 1.0)
            if ((cpu >= 0.0 && cpu >= cpuCrit) ||
                (mem >= 0.0 && mem >= memCrit) ||
                (disk >= 0.0 && disk >= diskCrit) ||
                (errRate >= 0.0 && errRate >= errCrit)
            ) {
                return ExternalItemState.FAILED
            }
            if ((cpu >= 0.0 && cpu >= cpuWarn) ||
                (mem >= 0.0 && mem >= memWarn) ||
                (disk >= 0.0 && disk >= diskWarn) ||
                (errRate >= 0.0 && errRate >= errWarn)
            ) {
                return ExternalItemState.DEGRADED
            }
        }
        return ExternalItemState.HEALTHY
    }

    private fun parseAllowedNodes(arr: JSONArray?): Set<String>? {
        if (arr == null) return null
        val set = HashSet<String>()
        for (i in 0 until arr.length()) {
            val n = arr.optString(i).trim().lowercase()
            if (n.isNotEmpty()) set += n
        }
        return set
    }

    private fun parseMaintenanceWindows(arr: JSONArray?): List<MaintenanceWindow> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val start = obj.optLong("startMs", obj.optLong("start_ms", 0L))
                val end = obj.optLong("endMs", obj.optLong("end_ms", 0L))
                if (start <= 0L || end <= start) continue
                add(
                    MaintenanceWindow(
                        node = obj.optString("node").ifBlank { obj.optString("host") }.trim().takeIf { it.isNotEmpty() },
                        service = obj.optString("service").ifBlank { obj.optString("unit") }.trim().takeIf { it.isNotEmpty() },
                        startMs = start,
                        endMs = end,
                    ),
                )
            }
        }
    }
}
