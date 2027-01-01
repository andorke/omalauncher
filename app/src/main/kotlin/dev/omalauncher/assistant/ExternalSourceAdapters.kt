package dev.omalauncher.assistant

import android.Manifest
import android.content.Context
import dev.omalauncher.system.declares
import dev.omalauncher.system.hasPermission
import org.json.JSONObject

data class ExternalItemTransition(
    val id: String,
    val domain: ExternalSourceDomain,
    val previousState: ExternalItemState?,
    val currentState: ExternalItemState,
    val revision: Long,
    val detail: String = "",
) {
    override fun toString() = "ExternalItemTransition(domain=$domain, state=$currentState, rev=$revision)"
}

sealed class ExternalAdapterResult {
    data class Parsed(
        val page: EvidencePage,
        val transitions: List<ExternalItemTransition> = emptyList(),
        val ignoredStaleCount: Int = 0,
        val rejectedInjectionCount: Int = 0,
    ) : ExternalAdapterResult()

    data class Rejected(
        val reason: String,
        val partial: Boolean = false,
    ) : ExternalAdapterResult()

    data object NotApplicable : ExternalAdapterResult()
}

internal object TaskSourceCatalog {
    const val ANDROID_CALENDAR_SOURCE_PREFIX = "calendar:android:"
    const val ANDROID_CALENDAR_REF_PREFIX = "android:calendar:"
    const val ANDROID_SMS_SOURCE_PREFIX = "messages:android-sms:"
    const val ANDROID_SMS_REF_PREFIX = "android:sms:"

    fun allSessionsSourceId(bin: String): String = "sessions:$bin"

    fun allSessionsReference(bin: String): String = "$bin:*"

    fun calendarBinding(accountType: String, accountName: String): String =
        AssistantHashing.sha256Hex("${accountType.trim().lowercase()}|${accountName.trim().lowercase()}").take(16)

    fun calendarSourceId(calendarId: Long, accountBinding: String): String =
        "$ANDROID_CALENDAR_SOURCE_PREFIX${AssistantHashing.sha256Hex("$calendarId|$accountBinding").take(16)}"

    fun calendarReference(calendarId: Long, accountBinding: String): String =
        "$ANDROID_CALENDAR_REF_PREFIX$calendarId:$accountBinding"

    fun smsBinding(address: String): String =
        AssistantHashing.sha256Hex(address.trim().lowercase()).take(16)

    fun smsSourceId(threadId: Long, threadBinding: String): String =
        "$ANDROID_SMS_SOURCE_PREFIX${AssistantHashing.sha256Hex("$threadId|$threadBinding").take(16)}"

    fun smsReference(threadId: Long, threadBinding: String): String =
        "$ANDROID_SMS_REF_PREFIX$threadId:$threadBinding"

    fun nativeSourceSpecs(context: Context): List<TaskSource> {
        if (!context.declares(Manifest.permission.READ_CALENDAR) || !context.hasPermission(Manifest.permission.READ_CALENDAR)) {
            return emptyList()
        }
        val metadata = PlatformAndroidCalendarReader(context).listVisibleCalendars().getOrNull().orEmpty()
        return calendarSourceSpecs(metadata)
    }

    internal fun calendarSourceSpecs(calendars: List<AndroidCalendarDescriptor>): List<TaskSource> =
        calendars.mapNotNull { cal ->
            if (!cal.visible || cal.calendarId <= 0L) return@mapNotNull null
            val binding = calendarBinding(cal.accountType, cal.accountName)
            TaskSource(
                sourceId = calendarSourceId(cal.calendarId, binding),
                type = TaskSourceType.FILE,
                enabled = false,
                revision = 1L,
                reference = calendarReference(cal.calendarId, binding),
                label = sanitizeCalendarLabel(cal.displayName),
            )
        }.distinctBy { it.sourceId }

    fun chatSessionSpecs(provider: AgentHubChatProvider): List<TaskSource> =
        provider.listSessions().map { desc ->
            TaskSource(
                sourceId = desc.sourceId,
                type = TaskSourceType.CHAT_SESSION,
                enabled = false,
                revision = 1L,
                reference = desc.reference,
                label = desc.label,
            )
        }

    internal fun sanitizeCalendarLabel(displayName: String): String {
        val trimmed = displayName.trim()
        if (trimmed.isEmpty() || '@' in trimmed) return "calendar"
        val safe = ExternalTopicSanitizer.sanitizeTopic(ExternalTopicSanitizer.redactPhoneNumbers(trimmed), 48)
        if (safe.isNullOrBlank() || '@' in safe || safe == "[redacted]") return "calendar"
        return safe
    }
}

internal class ExternalSourceAdapters(
    private val calendarReader: AndroidCalendarReader? = null,
    private val smsReader: AndroidSmsReader? = null,
) {
    fun readAndroidReference(
        sourceId: String,
        reference: String,
        previous: EvidencePage?,
        nowMs: Long,
        context: Context?,
    ): ExternalAdapterResult {
        if (!reference.startsWith("android:")) return ExternalAdapterResult.NotApplicable
        if (sourceId.startsWith("file:")) {
            return ExternalAdapterResult.Rejected("forged_native_source")
        }
        return when {
            reference.startsWith("android:calendar") ->
                CalendarSourceAdapter.readAndroid(
                    sourceId = sourceId,
                    reference = reference,
                    previous = previous,
                    nowMs = nowMs,
                    context = context,
                    reader = calendarReader ?: context?.let { PlatformAndroidCalendarReader(it) },
                )
            reference.startsWith("android:sms") ->
                MessagesSourceAdapter.readAndroid(
                    sourceId = sourceId,
                    reference = reference,
                    previous = previous,
                    nowMs = nowMs,
                    context = context,
                    reader = smsReader ?: context?.let { PlatformAndroidSmsReader(it) },
                )
            else -> ExternalAdapterResult.Rejected("unsupported_android_source")
        }
    }

    fun parseSelectedFile(
        reference: String,
        text: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val lower = reference.lowercase()
        val result =
            when {
                lower.endsWith(".petr.json") -> parsePetrFeed(text, previous, nowMs)
                lower.endsWith(".eml") || lower.endsWith(".mbox") || lower.endsWith(".mail.json") ->
                    MailSourceAdapter.parse(text, reference, previous, nowMs)
                lower.endsWith(".ics") || lower.endsWith(".calendar.json") ->
                    CalendarSourceAdapter.parse(text, reference, previous, nowMs)
                lower.endsWith(".chat.json") || lower.endsWith(".messages.json") ->
                    MessagesSourceAdapter.parse(text, reference, previous, nowMs)
                lower.endsWith(".tasks.json") ||
                    lower.endsWith(".issues.json") ||
                    lower.endsWith(".tracker.json") ||
                    lower.endsWith(".todo.md") ||
                    lower.endsWith(".tasks.md") ->
                    TrackerSourceAdapter.parse(text, reference, previous, nowMs)
                lower.endsWith(".openclaw.json") ->
                    OpenClawSourceAdapter.parse(text, reference, previous, nowMs)
                lower.endsWith(".vps.json") ||
                    lower.endsWith(".metrics.json") ||
                    lower.endsWith(".health.json") ||
                    lower.endsWith(".alerts.json") ->
                    VpsSourceAdapter.parse(text, reference, previous, nowMs)
                lower.endsWith(".json") -> dispatchGenericJson(reference, text, previous, nowMs)
                else -> ExternalAdapterResult.NotApplicable
            }
        if (result !is ExternalAdapterResult.NotApplicable || previous == null) {
            return result
        }
        return parseBoundPreviousDomain(reference, text, previous, nowMs)
    }

    private fun parseBoundPreviousDomain(
        reference: String,
        text: String,
        previous: EvidencePage,
        nowMs: Long,
    ): ExternalAdapterResult {
        if (previous.sourceMode == EvidencePage.MODE_EVENT_FEED) {
            return parsePetrFeed(text, previous, nowMs)
        }
        val boundDomain = previous.domain?.let(ExternalSourceDomain::fromWire)
            ?: return ExternalAdapterResult.Rejected("format_mismatch")
        return when (boundDomain) {
            ExternalSourceDomain.MAIL -> MailSourceAdapter.parse(text, reference, previous, nowMs)
            ExternalSourceDomain.MESSAGES -> MessagesSourceAdapter.parse(text, reference, previous, nowMs)
            ExternalSourceDomain.CALENDAR -> CalendarSourceAdapter.parse(text, reference, previous, nowMs)
            ExternalSourceDomain.TRACKER -> TrackerSourceAdapter.parse(text, reference, previous, nowMs)
            ExternalSourceDomain.OPENCLAW -> OpenClawSourceAdapter.parse(text, reference, previous, nowMs)
            ExternalSourceDomain.VPS -> VpsSourceAdapter.parse(text, reference, previous, nowMs)
        }
    }

    private fun parsePetrFeed(
        text: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val parsed = runCatching { EvidencePage.read(text, previous, nowMs) }
        return parsed.fold(
            onSuccess = { page -> ExternalAdapterResult.Parsed(page) },
            onFailure = { ExternalAdapterResult.Rejected("invalid_feed") },
        )
    }

    private fun dispatchGenericJson(
        reference: String,
        text: String,
        previous: EvidencePage?,
        nowMs: Long,
    ): ExternalAdapterResult {
        val doc = runCatching { JSONObject(text) }.getOrNull()
            ?: return if (previous != null) ExternalAdapterResult.Rejected("format_mismatch") else ExternalAdapterResult.NotApplicable
        return when {
            doc.has("petr_events") -> parsePetrFeed(text, previous, nowMs)
            doc.has("mail_snapshot") || doc.has("mailbox") || (doc.has("threads") && doc.optJSONArray("threads") != null) ->
                MailSourceAdapter.parse(text, reference, previous, nowMs)
            doc.has("calendar_snapshot") ->
                CalendarSourceAdapter.parse(text, reference, previous, nowMs)
            doc.has("messenger") || doc.has("chats") || (doc.has("type") && doc.has("messages") && doc.optJSONArray("messages") != null) ->
                MessagesSourceAdapter.parse(text, reference, previous, nowMs)
            doc.has("tracker") || doc.has("issues") || doc.has("pull_requests") || doc.has("todos") ->
                TrackerSourceAdapter.parse(text, reference, previous, nowMs)
            doc.has("openclaw") ->
                OpenClawSourceAdapter.parse(text, reference, previous, nowMs)
            doc.has("vps") || doc.has("nodes") || doc.has("services") || (doc.has("alerts") && doc.optJSONArray("alerts") != null) ->
                VpsSourceAdapter.parse(text, reference, previous, nowMs)
            previous != null -> parseBoundPreviousDomain(reference, text, previous, nowMs)
            else -> ExternalAdapterResult.NotApplicable
        }
    }

    companion object {
        fun forContext(context: Context?): ExternalSourceAdapters =
            ExternalSourceAdapters(
                calendarReader = context?.let { PlatformAndroidCalendarReader(it) },
                smsReader = context?.let { PlatformAndroidSmsReader(it) },
            )

        internal fun sameSemanticTracked(
            a: Map<String, TrackedEvidenceItem>,
            b: Map<String, TrackedEvidenceItem>,
        ): Boolean =
            a.size == b.size && a.all { (id, item) -> b[id]?.sameSemantics(item) == true }

        internal fun stableSequence(
            previous: EvidencePage?,
            evidence: List<FollowEvidence>,
            prunedTracked: Map<String, TrackedEvidenceItem>,
            partial: Boolean,
        ): Long =
            if (previous != null &&
                previous.partial == partial &&
                evidence == previous.evidence &&
                sameSemanticTracked(prunedTracked, previous.tracked)
            ) {
                previous.sequence
            } else {
                (previous?.sequence ?: 0L) + 1L
            }

        internal fun resolveDefaultExpiry(
            previous: EvidencePage?,
            prior: TrackedEvidenceItem?,
            key: String,
            sameSignal: Boolean,
            nowMs: Long,
            defaultExpiryMs: Long,
        ): Long {
            if (sameSignal) {
                previous?.evidence?.firstOrNull { it.key == key }?.expiresAt?.let { return it }
                prior?.expiresAtMs?.let { return it }
                prior?.observedAtMs?.takeIf { it > 0L }?.let { return it + defaultExpiryMs }
            }
            return nowMs + defaultExpiryMs
        }

        internal fun markMissingActiveItems(
            prevTracked: Map<String, TrackedEvidenceItem>,
            nextTracked: MutableMap<String, TrackedEvidenceItem>,
            seenIds: Set<String>,
            binding: String,
            domain: ExternalSourceDomain,
            removedState: ExternalItemState,
            bumpRevision: Boolean,
            nowMs: Long,
            transitions: MutableList<ExternalItemTransition>,
        ) {
            for ((id, prior) in prevTracked) {
                if (id in seenIds || !prior.state.isActiveSignal) continue
                val nextRev = if (bumpRevision) prior.revision + 1L else prior.revision
                nextTracked[id] =
                    TrackedEvidenceItem(
                        id = id,
                        revision = nextRev,
                        state = removedState,
                        fingerprint = AssistantHashing.sha256Hex("$binding|$id|$nextRev|${removedState.wire}|removed").take(24),
                        deadlineAtMs = prior.deadlineAtMs,
                        observedAtMs = nowMs,
                        incidentKey = prior.incidentKey,
                        reopenCount = prior.reopenCount,
                        expiresAtMs = prior.expiresAtMs,
                    )
                transitions += ExternalItemTransition(id, domain, prior.state, removedState, nextRev, "removed")
            }
        }

        internal fun retainPreviousEvidence(
            previous: EvidencePage?,
            nextTracked: Map<String, TrackedEvidenceItem>,
            evidence: MutableList<FollowEvidence>,
            preserveIds: Set<String>,
            retainMissingOnPartial: Boolean,
            seenIds: Set<String>,
            nowMs: Long,
        ) {
            if (previous == null) return
            for (prevEv in previous.evidence) {
                if (prevEv.expiresAt <= nowMs) continue
                if (evidence.any { it.key == prevEv.key }) continue
                val tracked = nextTracked.values.firstOrNull { it.fingerprint == prevEv.key.take(24) } ?: continue
                if (!tracked.state.isActiveSignal) continue
                val shouldKeep =
                    tracked.id in preserveIds ||
                        (retainMissingOnPartial && tracked.id !in seenIds)
                if (shouldKeep) {
                    evidence += prevEv
                }
            }
        }
    }
}
