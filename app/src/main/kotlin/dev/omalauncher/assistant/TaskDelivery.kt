package dev.omalauncher.assistant

import java.time.Instant
import java.time.ZoneId

sealed class NotificationDecision {
    data class Deliver(
        val taskId: String,
        val resultRevision: Long,
        val title: String,
        val summary: String,
        val requiresUserDecision: Boolean,
    ) : NotificationDecision()

    data class Suppress(
        val reason: String,
    ) : NotificationDecision()
}

data class ReadyHelpSummary(
    val readyCount: Int,
    val decisionCount: Int,
    val blockedCount: Int,
    val primaryTaskId: String?,
) {
    val totalActionable: Int get() = readyCount + decisionCount
    val visible: Boolean get() = totalActionable > 0
}

object TaskDelivery {
    fun isQuietHours(
        nowMs: Long,
        zoneId: ZoneId,
        settings: AssistantSettings,
    ): Boolean {
        val hour = Instant.ofEpochMilli(nowMs).atZone(zoneId).hour
        val start = settings.quietStartHour.coerceIn(0, 23)
        val end = settings.quietEndHour.coerceIn(0, 23)
        if (start == end) return false
        return if (start > end) {
            hour >= start || hour < end
        } else {
            hour in start until end
        }
    }

    fun nextAllowedAfterQuietHours(
        fromMs: Long,
        zoneId: ZoneId,
        settings: AssistantSettings,
    ): Long {
        if (!isQuietHours(fromMs, zoneId, settings)) return fromMs
        val start = settings.quietStartHour.coerceIn(0, 23)
        val end = settings.quietEndHour.coerceIn(0, 23)
        val zoned = Instant.ofEpochMilli(fromMs).atZone(zoneId)
        val targetDate =
            if (start > end && zoned.hour >= start) {
                zoned.toLocalDate().plusDays(1)
            } else {
                zoned.toLocalDate()
            }
        return targetDate.atTime(end, 0).atZone(zoneId).toInstant().toEpochMilli()
    }

    fun evaluateNotification(
        task: AssistantTask,
        presentation: TaskPresentation?,
        settings: AssistantSettings,
        systemNotificationsAllowed: Boolean,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): NotificationDecision {
        if (!settings.notificationsEnabled) {
            return NotificationDecision.Suppress("notifications_disabled_in_settings")
        }
        if (!systemNotificationsAllowed) {
            return NotificationDecision.Suppress("system_notifications_not_allowed")
        }
        if (task.status == TaskStatus.Paused || task.status == TaskStatus.Cancelled) {
            return NotificationDecision.Suppress("task_inactive:${task.status.name}")
        }
        if (task.status == TaskStatus.Blocked && task.blockReason == TaskBlockReason.SOURCE_REVOKED) {
            return NotificationDecision.Suppress("source_revoked")
        }
        val hasVerifiedOrArtifact = task.result != null && (task.result.completionEvidence != null || task.result.artifacts.isNotEmpty())
        val needsDecision = task.status == TaskStatus.NeedsInput
        if (!hasVerifiedOrArtifact && !needsDecision) {
            return NotificationDecision.Suppress("no_significant_update")
        }
        val currentRevision = task.result?.resultRevision ?: task.revision
        if (presentation?.seen == true && presentation.resultRevision >= currentRevision) {
            return NotificationDecision.Suppress("already_seen")
        }
        if (presentation?.notifiedResultRevision == currentRevision) {
            return NotificationDecision.Suppress("already_notified")
        }
        if (presentation?.snoozedUntilMs != null && nowMs < presentation.snoozedUntilMs) {
            return NotificationDecision.Suppress("snoozed")
        }
        if (isQuietHours(nowMs, zoneId, settings)) {
            return NotificationDecision.Suppress("quiet_hours")
        }
        val summary =
            when {
                needsDecision -> task.questionForUser ?: task.nextStep
                else -> task.result?.summary.orEmpty().ifBlank { task.nextStep }
            }
        return NotificationDecision.Deliver(
            taskId = task.taskId,
            resultRevision = currentRevision,
            title = task.title,
            summary = summary,
            requiresUserDecision = needsDecision,
        )
    }

    fun isCardVisible(
        task: AssistantTask,
        presentation: TaskPresentation?,
        nowMs: Long,
    ): Boolean {
        if (task.status == TaskStatus.Cancelled) return false
        val currentStepFp = AssistantHashing.stepFingerprint(task.nextStep, task.questionForUser, task.status)
        val currentResultRev = task.result?.resultRevision ?: 0L
        if (presentation != null) {
            if (presentation.snoozedUntilMs != null && nowMs < presentation.snoozedUntilMs) {
                return false
            }
            if (presentation.hidden) {
                val hiddenSameResult = presentation.hiddenForResultRevision == currentResultRev
                val hiddenSameStep = presentation.hiddenForNextStep == currentStepFp
                if (hiddenSameResult && hiddenSameStep) {
                    return false
                }
            }
        }
        return true
    }

    fun readyHelpSummary(
        state: AssistantState,
        nowMs: Long,
    ): ReadyHelpSummary {
        var readyCount = 0
        var decisionCount = 0
        var blockedCount = 0
        var primary: AssistantTask? = null
        val ordered = state.tasks.values.sortedByDescending { it.updatedAtMs }
        for (task in ordered) {
            val pres = state.presentations[task.taskId]
            if (!isCardVisible(task, pres, nowMs)) continue
            val isUnseenResult =
                task.hasVerifiedResult &&
                    (pres == null || !pres.seen || pres.resultRevision < (task.result?.resultRevision ?: 0L))
            val isDecision = task.status == TaskStatus.Candidate || task.status == TaskStatus.NeedsInput
            if (isUnseenResult) {
                readyCount++
                if (primary == null) primary = task
            } else if (isDecision) {
                decisionCount++
                if (primary == null) primary = task
            } else if (task.status == TaskStatus.Blocked) {
                blockedCount++
            }
        }
        return ReadyHelpSummary(
            readyCount = readyCount,
            decisionCount = decisionCount,
            blockedCount = blockedCount,
            primaryTaskId = primary?.taskId,
        )
    }
}
