package dev.omalauncher.assistant

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.provider.CalendarContract
import dev.omalauncher.system.declares
import dev.omalauncher.system.hasPermission
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class AndroidCalendarDescriptor(
    val calendarId: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val visible: Boolean = true,
) {
    override fun toString() = "AndroidCalendarDescriptor(id=$calendarId, visible=$visible)"
}

data class AndroidCalendarRow(
    val eventId: Long,
    val calendarId: Long,
    val instanceId: String,
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val allDay: Boolean,
    val calendarName: String,
    val accountName: String = "",
    val location: String = "",
    val cancelled: Boolean = false,
    val declined: Boolean = false,
    val needsReply: Boolean = false,
) {
    override fun toString() = "AndroidCalendarRow(cal=$calendarId, cancelled=$cancelled)"
}

interface AndroidCalendarReader {
    fun listVisibleCalendars(): Result<List<AndroidCalendarDescriptor>>
    fun findCalendar(calendarId: Long): Result<AndroidCalendarDescriptor?>
    fun readCalendarInstances(calendarId: Long, fromMs: Long, toMs: Long, maxEvents: Int): Result<List<AndroidCalendarRow>>
}

internal class PlatformAndroidCalendarReader(
    private val context: Context,
    private val queryCalendars: (Array<String>, String?, Array<String>?, String?) -> Cursor? = { projection, selection, args, sort ->
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, projection, selection, args, sort)
    },
    private val queryInstances: (Long, Long, Array<String>, String?, Array<String>?, String?) -> Cursor? = { fromMs, toMs, projection, selection, args, sort ->
        val uri =
            CalendarContract.Instances.CONTENT_URI.buildUpon().also {
                ContentUris.appendId(it, fromMs)
                ContentUris.appendId(it, toMs)
            }.build()
        context.contentResolver.query(uri, projection, selection, args, sort)
    },
) : AndroidCalendarReader {
    override fun listVisibleCalendars(): Result<List<AndroidCalendarDescriptor>> =
        runCatching {
            val out = ArrayList<AndroidCalendarDescriptor>()
            val projection =
                arrayOf(
                    CalendarContract.Calendars._ID,
                    CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                    CalendarContract.Calendars.ACCOUNT_NAME,
                    CalendarContract.Calendars.ACCOUNT_TYPE,
                    CalendarContract.Calendars.VISIBLE,
                )
            val cursor =
                queryCalendars(
                    projection,
                    "${CalendarContract.Calendars.VISIBLE} = 1",
                    null,
                    "${CalendarContract.Calendars._ID} ASC",
                ) ?: error("calendar_provider_unavailable")
            cursor.use { c ->
                while (out.size < MAX_CALENDARS && c.moveToNext()) {
                    out +=
                        AndroidCalendarDescriptor(
                            calendarId = c.getLong(0),
                            displayName = c.getString(1).orEmpty(),
                            accountName = c.getString(2).orEmpty(),
                            accountType = c.getString(3).orEmpty(),
                            visible = c.getInt(4) != 0,
                        )
                }
            }
            out
        }

    override fun findCalendar(calendarId: Long): Result<AndroidCalendarDescriptor?> =
        runCatching {
            val projection =
                arrayOf(
                    CalendarContract.Calendars._ID,
                    CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                    CalendarContract.Calendars.ACCOUNT_NAME,
                    CalendarContract.Calendars.ACCOUNT_TYPE,
                    CalendarContract.Calendars.VISIBLE,
                )
            val cursor =
                queryCalendars(
                    projection,
                    "${CalendarContract.Calendars._ID} = ? AND ${CalendarContract.Calendars.VISIBLE} = 1",
                    arrayOf(calendarId.toString()),
                    null,
                ) ?: error("calendar_provider_unavailable")
            cursor.use { c ->
                if (!c.moveToFirst()) return@use null
                AndroidCalendarDescriptor(
                    calendarId = c.getLong(0),
                    displayName = c.getString(1).orEmpty(),
                    accountName = c.getString(2).orEmpty(),
                    accountType = c.getString(3).orEmpty(),
                    visible = c.getInt(4) != 0,
                )
            }
        }

    override fun readCalendarInstances(
        calendarId: Long,
        fromMs: Long,
        toMs: Long,
        maxEvents: Int,
    ): Result<List<AndroidCalendarRow>> =
        runCatching {
            val projection =
                arrayOf(
                    CalendarContract.Instances.EVENT_ID,
                    CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.END,
                    CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.EVENT_LOCATION,
                    CalendarContract.Instances.ALL_DAY,
                    CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
                    CalendarContract.Instances.STATUS,
                    CalendarContract.Instances.SELF_ATTENDEE_STATUS,
                )
            val rows = ArrayList<AndroidCalendarRow>()
            val cursor =
                queryInstances(
                    fromMs,
                    toMs,
                    projection,
                    "${CalendarContract.Instances.CALENDAR_ID} = ? AND ${CalendarContract.Instances.VISIBLE} = 1 AND ${CalendarContract.Events.DELETED} = 0",
                    arrayOf(calendarId.toString()),
                    "${CalendarContract.Instances.BEGIN} ASC",
                ) ?: error("calendar_instances_unavailable")
            cursor.use { c ->
                while (rows.size < maxEvents && c.moveToNext()) {
                    val eventId = c.getLong(0)
                    val begin = c.getLong(1)
                    val end = c.getLong(2)
                    val calName = c.getString(6).orEmpty()
                    val status = c.getInt(7)
                    val attendee = c.getInt(8)
                    rows +=
                        AndroidCalendarRow(
                            eventId = eventId,
                            calendarId = calendarId,
                            instanceId = "$eventId#$begin",
                            title = c.getString(3).orEmpty(),
                            startMs = begin,
                            endMs = end,
                            allDay = c.getInt(5) != 0,
                            calendarName = calName,
                            location = c.getString(4).orEmpty(),
                            cancelled = status == CalendarContract.Instances.STATUS_CANCELED,
                            declined = attendee == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
                            needsReply = attendee == CalendarContract.Attendees.ATTENDEE_STATUS_INVITED,
                        )
                }
            }
            rows
        }

    companion object {
        private const val MAX_CALENDARS = 64
    }
}

object CalendarSourceAdapter {
    private const val MAX_EVENTS = 100
    private const val LOOKBACK_MS = 24L * 60 * 60 * 1000
    private const val LOOKAHEAD_MS = 14L * 24 * 60 * 60 * 1000
    private const val DEFAULT_STALE_MS = 3L * 24 * 60 * 60 * 1000
    private val nativeRefRegex = Regex("^android:calendar:(\\d{1,12}):([a-f0-9]{16})$")
    private val basicDate = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val basicDateTime = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    fun readAndroid(
        sourceId: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
        context: Context?,
        reader: AndroidCalendarReader?,
    ): ExternalAdapterResult {
        val match = nativeRefRegex.matchEntire(reference)
            ?: return ExternalAdapterResult.Rejected("calendar_scope_required")
        val calendarId = match.groupValues[1].toLongOrNull()
            ?: return ExternalAdapterResult.Rejected("calendar_scope_required")
        val accountBinding = match.groupValues[2]
        val expectedSourceId = TaskSourceCatalog.calendarSourceId(calendarId, accountBinding)
        if (sourceId != expectedSourceId) {
            return ExternalAdapterResult.Rejected("forged_native_source")
        }
        if (context != null) {
            if (!context.declares(Manifest.permission.READ_CALENDAR)) {
                return ExternalAdapterResult.Rejected("calendar_not_supported")
            }
            if (!context.hasPermission(Manifest.permission.READ_CALENDAR)) {
                return ExternalAdapterResult.Rejected("calendar_permission_denied")
            }
        }
        val activeReader = reader ?: return ExternalAdapterResult.Rejected("calendar_provider_unavailable")
        val descriptor =
            activeReader.findCalendar(calendarId).getOrElse { err ->
                val reason = if (err is SecurityException) "calendar_permission_denied" else err.message ?: "calendar_read_failed"
                return ExternalAdapterResult.Rejected(reason)
            } ?: return ExternalAdapterResult.Rejected("calendar_unavailable")
        if (!descriptor.visible) {
            return ExternalAdapterResult.Rejected("calendar_unavailable")
        }
        val actualAccountBinding = TaskSourceCatalog.calendarBinding(descriptor.accountType, descriptor.accountName)
        if (actualAccountBinding != accountBinding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val binding = AssistantHashing.sha256Hex("calendar|android|$calendarId|$accountBinding")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val rows =
            activeReader.readCalendarInstances(calendarId, nowMs - LOOKBACK_MS, nowMs + LOOKAHEAD_MS, MAX_EVENTS + 1).getOrElse { err ->
                val reason = if (err is SecurityException) "calendar_permission_denied" else err.message ?: "calendar_read_failed"
                return ExternalAdapterResult.Rejected(reason)
            }
        val truncated = rows.size > MAX_EVENTS
        val bounded = rows.take(MAX_EVENTS).filter { it.calendarId == calendarId }
        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        val seenIds = HashSet<String>()
        var rejectedInjections = 0

        for (row in bounded) {
            val id = row.instanceId.ifBlank { "${row.eventId}#${row.startMs}" }
            seenIds += id
            val prior = prevTracked[id]
            val prevEv = prior?.let { p -> previous?.evidence?.firstOrNull { it.key.take(24) == p.fingerprint } }
            val cancelled = row.cancelled || row.declined
            if (cancelled) {
                val rev =
                    when {
                        prior == null -> 1L
                        prior.state != ExternalItemState.CANCELLED -> prior.revision + 1L
                        else -> prior.revision
                    }
                nextTracked[id] =
                    TrackedEvidenceItem(
                        id = id,
                        revision = rev,
                        state = ExternalItemState.CANCELLED,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$id|$rev|cancelled").take(24),
                        deadlineAtMs = row.startMs,
                        observedAtMs = nowMs,
                        reopenCount = prior?.reopenCount ?: 0,
                        expiresAtMs = row.endMs,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(id, ExternalSourceDomain.CALENDAR, prior?.state, ExternalItemState.CANCELLED, rev)
                continue
            }
            if (row.endMs <= nowMs) {
                if (prior != null && prior.state.isActiveSignal) {
                    val rev = prior.revision + 1L
                    nextTracked[id] =
                        TrackedEvidenceItem(
                            id = id,
                            revision = rev,
                            state = ExternalItemState.CLOSED,
                            fingerprint = AssistantHashing.sha256Hex("$binding|$id|$rev|closed").take(24),
                            deadlineAtMs = row.startMs,
                            observedAtMs = nowMs,
                            reopenCount = prior.reopenCount,
                            expiresAtMs = row.endMs,
                        ).withStableObservation(prior)
                    transitions += ExternalItemTransition(id, ExternalSourceDomain.CALENDAR, prior.state, ExternalItemState.CLOSED, rev, "ended")
                }
                continue
            }

            val rawTitle = row.title.trim()
            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(rawTitle)) rejectedInjections++
            val topic = ExternalTopicSanitizer.sanitizeTopic(rawTitle, 220)
            if (topic == null) {
                rejectedInjections++
                continue
            }
            val reopened = prior != null && prior.state.isTerminal
            val moved = !reopened && prior != null && prior.deadlineAtMs != null && prior.deadlineAtMs != row.startMs
            val endChanged =
                !reopened && prior != null &&
                    ((prior.expiresAtMs != null && prior.expiresAtMs != row.endMs) || (prevEv != null && prevEv.expiresAt != row.endMs))
            val topicChanged = !reopened && prevEv != null && prevEv.topic != topic
            val effectiveState =
                when {
                    reopened -> ExternalItemState.REOPENED
                    moved -> ExternalItemState.RESCHEDULED
                    prior != null && (prior.state == ExternalItemState.REOPENED || prior.state == ExternalItemState.RESCHEDULED) -> prior.state
                    row.needsReply -> ExternalItemState.NEEDS_REPLY
                    else -> ExternalItemState.OPEN
                }
            val rev =
                when {
                    prior == null -> 1L
                    reopened || moved || endChanged || topicChanged || effectiveState != prior.state -> prior.revision + 1L
                    else -> prior.revision
                }
            val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
            val key = AssistantHashing.sha256Hex("$binding|$id|$rev|${row.startMs}|${row.endMs}|r$reopenCount")
            nextTracked[id] =
                TrackedEvidenceItem(
                    id = id,
                    revision = rev,
                    state = effectiveState,
                    fingerprint = key.take(24),
                    deadlineAtMs = row.startMs,
                    observedAtMs = nowMs,
                    reopenCount = reopenCount,
                    expiresAtMs = row.endMs,
                ).withStableObservation(prior)
            transitions +=
                ExternalItemTransition(
                    id = id,
                    domain = ExternalSourceDomain.CALENDAR,
                    previousState = prior?.state,
                    currentState = effectiveState,
                    revision = rev,
                    detail = if (moved) "rescheduled" else "",
                )
            evidence += FollowEvidence(key = key, topic = topic, expiresAt = row.endMs, verify = false)
        }

        if (!truncated) {
            ExternalSourceAdapters.markMissingActiveItems(
                prevTracked = prevTracked,
                nextTracked = nextTracked,
                seenIds = seenIds,
                binding = binding,
                domain = ExternalSourceDomain.CALENDAR,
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
                domain = ExternalSourceDomain.CALENDAR.wire,
                tracked = prunedTracked,
                checkedAtMs = nowMs,
                gapReason = if (truncated) "calendar_event_limit" else null,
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
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ExternalAdapterResult.Rejected("empty_calendar_source")
        val lower = reference.lowercase()
        return if (lower.endsWith(".calendar.json") || trimmed.startsWith("{")) {
            parseJsonSnapshot(trimmed, previous, nowMs)
        } else {
            parseIcs(text, reference, previous, nowMs)
        }
    }

    private fun parseIcs(
        raw: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val unfolded = unfoldIcsLines(raw)
        if (unfolded.none { it.equals("BEGIN:VCALENDAR", ignoreCase = true) }) {
            return ExternalAdapterResult.Rejected("invalid_ics_calendar")
        }
        var calAccount = ""
        val events = ArrayList<Map<String, String>>()
        var currentEvent: MutableMap<String, String>? = null
        var attendeePartStat: String? = null
        var truncated = false

        for (line in unfolded) {
            when {
                line.equals("BEGIN:VEVENT", ignoreCase = true) -> {
                    if (events.size >= MAX_EVENTS) {
                        truncated = true
                        currentEvent = null
                    } else {
                        currentEvent = LinkedHashMap()
                        attendeePartStat = null
                    }
                }
                line.equals("END:VEVENT", ignoreCase = true) -> {
                    currentEvent?.let { ev ->
                        attendeePartStat?.let { ev["PARTSTAT"] = it }
                        events += ev
                    }
                    currentEvent = null
                }
                currentEvent != null -> {
                    val colon = line.indexOf(':')
                    if (colon <= 0) continue
                    val left = line.substring(0, colon)
                    val value = line.substring(colon + 1).trim()
                    val name = left.substringBefore(';').uppercase()
                    val params = left.substringAfter(';', "")
                    when (name) {
                        "DTSTART", "DTEND", "RECURRENCE-ID" -> {
                            currentEvent[name] = value
                            if (params.isNotEmpty()) currentEvent["$name#PARAMS"] = params
                        }
                        "ATTENDEE" -> {
                            val ps = extractParam(params, "PARTSTAT")?.uppercase()
                            if (ps != null && (calAccount.isEmpty() || value.contains(calAccount, ignoreCase = true) || attendeePartStat == null)) {
                                attendeePartStat = ps
                            }
                        }
                        else -> currentEvent[name] = value
                    }
                }
                else -> {
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).substringBefore(';').uppercase()
                        val value = line.substring(colon + 1).trim()
                        if (key == "X-PETR-ACCOUNT" || (key == "X-WR-CALNAME" && calAccount.isEmpty())) {
                            calAccount = value
                        }
                    }
                }
            }
        }

        val normalizedAccount = calAccount.trim().lowercase().ifEmpty { "ics:${reference.lowercase()}" }
        val binding = AssistantHashing.sha256Hex("calendar|$normalizedAccount")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }

        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        val seenIds = HashSet<String>()
        val staleIds = HashSet<String>()
        var staleIgnored = 0
        var rejectedInjections = 0

        for (ev in events) {
            val uid = ExternalTopicSanitizer.sanitizeIdentifier(ev["UID"].orEmpty()) ?: continue
            val recurrenceId = ev["RECURRENCE-ID"]?.trim()?.takeIf { it.isNotEmpty() }
            val instanceId = if (recurrenceId != null) "$uid#$recurrenceId" else uid
            seenIds += instanceId
            val sequence = (ev["SEQUENCE"]?.toLongOrNull() ?: 0L) + 1L
            val lastMod = ev["LAST-MODIFIED"]?.let { parseIcsTimestamp(it, "") }
            val revision = maxOf(sequence, lastMod?.div(1000L) ?: 0L, 1L)
            val prior = prevTracked[instanceId]
            if (prior != null && revision < prior.revision) {
                staleIgnored++
                staleIds += instanceId
                continue
            }

            val startMs = parseIcsTimestamp(ev["DTSTART"].orEmpty(), ev["DTSTART#PARAMS"].orEmpty()) ?: continue
            val endMs =
                ev["DTEND"]?.let { parseIcsTimestamp(it, ev["DTEND#PARAMS"].orEmpty()) }
                    ?: ev["DURATION"]?.let { parseIcsDurationMs(it)?.let { dur -> startMs + dur } }
                    ?: (startMs + 3_600_000L)

            val icsStatus = ev["STATUS"].orEmpty().uppercase()
            val partStat = ev["PARTSTAT"].orEmpty().uppercase()
            val moved = prior != null && prior.deadlineAtMs != null && prior.deadlineAtMs != startMs
            val state =
                when {
                    icsStatus == "CANCELLED" || partStat == "DECLINED" -> ExternalItemState.CANCELLED
                    moved -> ExternalItemState.RESCHEDULED
                    partStat == "NEEDS-ACTION" -> ExternalItemState.NEEDS_REPLY
                    else -> ExternalItemState.OPEN
                }

            if (state.isSuppressed) {
                nextTracked[instanceId] =
                    TrackedEvidenceItem(
                        id = instanceId,
                        revision = revision,
                        state = state,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$instanceId|$revision|cancelled").take(24),
                        deadlineAtMs = startMs,
                        observedAtMs = nowMs,
                        reopenCount = prior?.reopenCount ?: 0,
                        expiresAtMs = endMs,
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(instanceId, ExternalSourceDomain.CALENDAR, prior?.state, state, revision)
                continue
            }

            if (endMs <= nowMs) {
                if (prior != null && prior.state.isActiveSignal) {
                    val closedRev = maxOf(revision, prior.revision)
                    nextTracked[instanceId] =
                        TrackedEvidenceItem(
                            id = instanceId,
                            revision = closedRev,
                            state = ExternalItemState.CLOSED,
                            fingerprint = AssistantHashing.sha256Hex("$binding|$instanceId|$closedRev|closed").take(24),
                            deadlineAtMs = startMs,
                            observedAtMs = nowMs,
                            reopenCount = prior.reopenCount,
                            expiresAtMs = endMs,
                        ).withStableObservation(prior)
                    transitions += ExternalItemTransition(instanceId, ExternalSourceDomain.CALENDAR, prior.state, ExternalItemState.CLOSED, closedRev, "ended")
                }
                continue
            }
            val rawSummary = unescapeIcsText(ev["SUMMARY"].orEmpty())
            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(rawSummary)) rejectedInjections++
            val topic = ExternalTopicSanitizer.sanitizeTopic(rawSummary, 220)
            if (topic == null) {
                rejectedInjections++
                continue
            }
            val reopened = prior != null && prior.state.isTerminal && revision > prior.revision
            val sameRevision = prior != null && revision == prior.revision && !prior.state.isTerminal
            val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
            val effectiveState =
                when {
                    reopened -> ExternalItemState.REOPENED
                    moved -> ExternalItemState.RESCHEDULED
                    sameRevision && prior != null && (prior.state == ExternalItemState.REOPENED || prior.state == ExternalItemState.RESCHEDULED) -> prior.state
                    else -> state
                }
            val key = AssistantHashing.sha256Hex("$binding|$instanceId|$revision|$startMs|$endMs|r$reopenCount")
            nextTracked[instanceId] =
                TrackedEvidenceItem(
                    id = instanceId,
                    revision = revision,
                    state = effectiveState,
                    fingerprint = key.take(24),
                    deadlineAtMs = startMs,
                    observedAtMs = nowMs,
                    reopenCount = reopenCount,
                    expiresAtMs = endMs,
                ).withStableObservation(prior)
            transitions +=
                ExternalItemTransition(
                    id = instanceId,
                    domain = ExternalSourceDomain.CALENDAR,
                    previousState = prior?.state,
                    currentState = effectiveState,
                    revision = revision,
                    detail = if (moved) "rescheduled" else "",
                )
            evidence += FollowEvidence(key = key, topic = topic, expiresAt = endMs, verify = false)
        }

        if (!truncated) {
            ExternalSourceAdapters.markMissingActiveItems(
                prevTracked = prevTracked,
                nextTracked = nextTracked,
                seenIds = seenIds,
                binding = binding,
                domain = ExternalSourceDomain.CALENDAR,
                removedState = ExternalItemState.CANCELLED,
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
            retainMissingOnPartial = truncated,
            seenIds = seenIds,
            nowMs = nowMs,
        )

        val prunedTracked = EvidencePage.pruneTracked(nextTracked)
        val seq = ExternalSourceAdapters.stableSequence(previous, evidence, prunedTracked, truncated)
        val page =
            EvidencePage(
                binding = binding,
                sequence = seq,
                partial = truncated,
                evidence = evidence,
                domain = ExternalSourceDomain.CALENDAR.wire,
                tracked = prunedTracked,
                checkedAtMs = nowMs,
                gapReason = when {
                    truncated -> "ics_event_limit"
                    staleIgnored > 0 -> "stale_revision_ignored"
                    else -> null
                },
                sourceMode = EvidencePage.MODE_DATED_SNAPSHOT,
                receipts = previous?.receipts.orEmpty(),
            )
        return ExternalAdapterResult.Parsed(page, transitions, staleIgnored, rejectedInjections)
    }

    private fun parseJsonSnapshot(
        raw: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val doc = runCatching { JSONObject(raw) }.getOrNull()
            ?: return ExternalAdapterResult.Rejected("invalid_calendar_json")
        val account = doc.optString("account").ifBlank { doc.optString("calendarId") }.trim().lowercase()
        if (account.isEmpty()) return ExternalAdapterResult.Rejected("missing_calendar_account")
        val binding = AssistantHashing.sha256Hex("calendar|$account")
        if (previous != null && previous.binding != binding) {
            return ExternalAdapterResult.Rejected("account_mismatch")
        }
        val sequence = doc.optLong("sequence", 0L)
        if (sequence <= 0L) return ExternalAdapterResult.Rejected("invalid_calendar_sequence")
        if (previous != null && sequence < previous.sequence) {
            return ExternalAdapterResult.Rejected("sequence_regression")
        }
        val collectedAt = doc.optLong("collectedAtMs", doc.optLong("collected_ms", nowMs))
        val staleAfter = doc.optLong("staleAfterMs", DEFAULT_STALE_MS).coerceAtLeast(60_000L)
        val snapshotStale = collectedAt > 0L && nowMs - collectedAt > staleAfter
        val complete = doc.optBoolean("complete", !doc.optBoolean("hasMore", false))
        val events = doc.optJSONArray("events") ?: JSONArray()
        if (events.length() > MAX_EVENTS) return ExternalAdapterResult.Rejected("calendar_snapshot_too_large")

        val prevTracked = previous?.tracked.orEmpty()
        val nextTracked = LinkedHashMap<String, TrackedEvidenceItem>(prevTracked)
        val transitions = ArrayList<ExternalItemTransition>()
        val evidence = ArrayList<FollowEvidence>()
        val seen = HashSet<String>()
        val staleIds = HashSet<String>()
        var staleIgnored = 0
        var rejectedInjections = 0

        for (i in 0 until events.length()) {
            val row = events.optJSONObject(i) ?: continue
            val baseId = ExternalTopicSanitizer.sanitizeIdentifier(row.optString("id").ifBlank { row.optString("uid") }) ?: continue
            val recurrenceId = row.optString("recurrenceId").ifBlank { row.optString("recurrence_id") }.trim()
            val instanceId = if (recurrenceId.isNotEmpty()) "$baseId#$recurrenceId" else baseId
            if (!seen.add(instanceId)) return ExternalAdapterResult.Rejected("duplicate_calendar_instance")
            val revision = row.optLong("revision", row.optLong("sequence", sequence)).coerceAtLeast(1L)
            val prior = prevTracked[instanceId]
            if (prior != null && revision < prior.revision) {
                staleIgnored++
                staleIds += instanceId
                continue
            }

            val startMs = row.optLong("startMs", row.optLong("start_ms", 0L))
            val endMs = row.optLong("endMs", row.optLong("end_ms", if (startMs > 0L) startMs + 3_600_000L else 0L))
            val statusStr = row.optString("status").lowercase()
            val responseStr = row.optString("responseStatus").ifBlank { row.optString("partstat") }.lowercase()
            val moved = prior != null && prior.deadlineAtMs != null && startMs > 0L && prior.deadlineAtMs != startMs
            val state =
                when {
                    statusStr in setOf("cancelled", "canceled", "deleted") || responseStr == "declined" -> ExternalItemState.CANCELLED
                    moved || statusStr == "rescheduled" || statusStr == "changed" -> ExternalItemState.RESCHEDULED
                    responseStr in setOf("needs_action", "needs-action", "invited") || statusStr == "needs_reply" -> ExternalItemState.NEEDS_REPLY
                    else -> ExternalItemState.OPEN
                }
            if (state.isSuppressed) {
                nextTracked[instanceId] =
                    TrackedEvidenceItem(
                        id = instanceId,
                        revision = revision,
                        state = state,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$instanceId|$revision|cancelled").take(24),
                        deadlineAtMs = startMs.takeIf { it > 0L } ?: prior?.deadlineAtMs,
                        observedAtMs = nowMs,
                        reopenCount = prior?.reopenCount ?: 0,
                        expiresAtMs = endMs.takeIf { it > 0L },
                    ).withStableObservation(prior)
                transitions += ExternalItemTransition(instanceId, ExternalSourceDomain.CALENDAR, prior?.state, state, revision)
                continue
            }
            val expiresAt =
                if (row.has("expiresMs") && !row.isNull("expiresMs")) row.optLong("expiresMs")
                else if (row.has("expires_ms") && !row.isNull("expires_ms")) row.optLong("expires_ms")
                else endMs
            if (expiresAt <= nowMs) {
                if (prior != null && prior.state.isActiveSignal && !snapshotStale) {
                    val closedRev = maxOf(revision, prior.revision)
                    nextTracked[instanceId] =
                        TrackedEvidenceItem(
                            id = instanceId,
                            revision = closedRev,
                            state = ExternalItemState.CLOSED,
                            fingerprint = AssistantHashing.sha256Hex("$binding|$instanceId|$closedRev|closed").take(24),
                            deadlineAtMs = startMs.takeIf { it > 0L } ?: prior.deadlineAtMs,
                            observedAtMs = nowMs,
                            reopenCount = prior.reopenCount,
                            expiresAtMs = expiresAt,
                        ).withStableObservation(prior)
                    transitions += ExternalItemTransition(instanceId, ExternalSourceDomain.CALENDAR, prior.state, ExternalItemState.CLOSED, closedRev, "ended")
                }
                continue
            }

            val rawTitle = row.optString("title").ifBlank { row.optString("summary") }.trim()
            if (ExternalTopicSanitizer.looksLikeDirectiveInjection(rawTitle)) rejectedInjections++
            val topic = ExternalTopicSanitizer.sanitizeTopic(rawTitle, 220)
            if (topic == null) {
                rejectedInjections++
                continue
            }
            val reopened = prior != null && prior.state.isTerminal && revision > prior.revision
            val sameRevision = prior != null && revision == prior.revision && !prior.state.isTerminal
            val reopenCount = (prior?.reopenCount ?: 0) + if (reopened) 1 else 0
            val effectiveState =
                when {
                    reopened -> ExternalItemState.REOPENED
                    moved -> ExternalItemState.RESCHEDULED
                    sameRevision && prior != null && (prior.state == ExternalItemState.REOPENED || prior.state == ExternalItemState.RESCHEDULED) -> prior.state
                    else -> state
                }
            val key = AssistantHashing.sha256Hex("$binding|$instanceId|$revision|$startMs|$endMs|r$reopenCount")
            nextTracked[instanceId] =
                TrackedEvidenceItem(
                    id = instanceId,
                    revision = revision,
                    state = effectiveState,
                    fingerprint = key.take(24),
                    deadlineAtMs = startMs.takeIf { it > 0L },
                    observedAtMs = nowMs,
                    reopenCount = reopenCount,
                    expiresAtMs = expiresAt,
                ).withStableObservation(prior)
            transitions +=
                ExternalItemTransition(
                    id = instanceId,
                    domain = ExternalSourceDomain.CALENDAR,
                    previousState = prior?.state,
                    currentState = effectiveState,
                    revision = revision,
                    detail = if (moved) "rescheduled" else "",
                )
            if (!snapshotStale) {
                evidence += FollowEvidence(key = key, topic = topic, expiresAt = expiresAt, verify = false)
            }
        }

        if (complete && !snapshotStale) {
            ExternalSourceAdapters.markMissingActiveItems(
                prevTracked = prevTracked,
                nextTracked = nextTracked,
                seenIds = seen,
                binding = binding,
                domain = ExternalSourceDomain.CALENDAR,
                removedState = ExternalItemState.CANCELLED,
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
                domain = ExternalSourceDomain.CALENDAR.wire,
                tracked = EvidencePage.pruneTracked(nextTracked),
                checkedAtMs = nowMs,
                gapReason = when {
                    snapshotStale -> "stale_calendar_snapshot"
                    !complete -> "partial_calendar_page"
                    staleIgnored > 0 -> "stale_revision_ignored"
                    else -> null
                },
                sourceMode = EvidencePage.MODE_DATED_SNAPSHOT,
                receipts = previous?.receipts.orEmpty(),
            )
        return ExternalAdapterResult.Parsed(page, transitions, staleIgnored, rejectedInjections)
    }

    private fun unfoldIcsLines(raw: String): List<String> {
        val out = ArrayList<String>()
        for (line in raw.replace("\r\n", "\n").lineSequence()) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && out.isNotEmpty()) {
                out[out.lastIndex] = out.last() + line.substring(1)
            } else if (line.isNotEmpty()) {
                out += line
            }
        }
        return out
    }

    private fun extractParam(params: String, name: String): String? {
        for (part in params.split(';')) {
            val eq = part.indexOf('=')
            if (eq > 0 && part.substring(0, eq).equals(name, ignoreCase = true)) {
                return part.substring(eq + 1).trim('"')
            }
        }
        return null
    }

    private fun parseIcsTimestamp(value: String, params: String): Long? {
        val v = value.trim()
        if (v.isEmpty()) return null
        return runCatching {
            when {
                v.endsWith("Z") && v.length == 16 ->
                    LocalDateTime.parse(v.dropLast(1), basicDateTime).toInstant(ZoneOffset.UTC).toEpochMilli()
                v.length == 8 && v.all(Char::isDigit) -> {
                    val zone = extractParam(params, "TZID")?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
                    LocalDate.parse(v, basicDate).atStartOfDay(zone).toInstant().toEpochMilli()
                }
                v.length == 15 && v[8] == 'T' -> {
                    val zone = extractParam(params, "TZID")?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
                    LocalDateTime.parse(v, basicDateTime).atZone(zone).toInstant().toEpochMilli()
                }
                else -> Instant.parse(v).toEpochMilli()
            }
        }.getOrNull()
    }

    private fun parseIcsDurationMs(value: String): Long? =
        runCatching { Duration.parse(value.trim()).toMillis() }.getOrNull()

    private fun unescapeIcsText(value: String): String =
        value
            .replace("\\n", " ")
            .replace("\\N", " ")
            .replace("\\,", ",")
            .replace("\\;", ";")
            .replace("\\\\", "\\")
            .trim()
}
