package dev.omalauncher.assistant

import java.time.Instant
import java.time.ZoneId
import kotlin.math.min

data class EnvironmentAvailability(
    val linuxReady: Boolean,
    val networkAvailable: Boolean,
    val userAgentBusy: Boolean,
    val verifiedBackgroundBin: String? = null,
    val verifiedBackgroundVersion: String? = null,
    val unverifiedReason: String? = null,
)

sealed class BackgroundEligibility {
    data class Eligible(
        val task: AssistantTask,
        val agentBin: String,
        val agentVersion: String?,
    ) : BackgroundEligibility()

    data class Deferred(
        val reason: String,
        val blockReason: TaskBlockReason = TaskBlockReason.NONE,
        val retryAfterMs: Long? = null,
    ) : BackgroundEligibility()
}

data class BackgroundRetry(val taskId: String, val revision: Long, val atMs: Long)

object TaskSchedulePolicy {
    const val PERIODIC_INTERVAL_MS = 60L * 60L * 1000L
    const val ROLLING_WINDOW_MS = 24L * 60L * 60L * 1000L
    const val MAX_BACKGROUND_RUNS_PER_24H = 3
    const val MAX_ACTIVE_BACKGROUND_RUNS = 1
    const val FIRST_NO_PROGRESS_DELAY_MS = 60L * 60L * 1000L
    const val SECOND_NO_PROGRESS_DELAY_MS = 6L * 60L * 60L * 1000L
    const val MAX_NO_PROGRESS_BEFORE_PAUSE = 3
    const val BASE_TRANSIENT_ERROR_DELAY_MS = 60L * 60L * 1000L
    const val MAX_TRANSIENT_ERROR_DELAY_MS = 24L * 60L * 60L * 1000L
    const val SOURCE_UNAVAILABLE_BACKOFF_MS = 30L * 60L * 1000L
    const val MIN_NEXT_WAKE_LEAD_MS = 5_000L
    const val NEXT_WAKE_EPSILON_MS = 1_000L

    fun nextAllowedWindowStartMs(
        atMs: Long,
        zoneId: ZoneId,
        settings: AssistantSettings,
    ): Long {
        if (!TaskDelivery.isQuietHours(atMs, zoneId, settings)) return atMs
        val start = settings.quietStartHour.coerceIn(0, 23)
        val end = settings.quietEndHour.coerceIn(0, 23)
        val local = Instant.ofEpochMilli(atMs).atZone(zoneId)
        val targetDate =
            if (start > end && local.hour >= start) local.toLocalDate().plusDays(1)
            else local.toLocalDate()
        var wake = targetDate.atTime(end, 0).atZone(zoneId).toInstant().toEpochMilli()
        if (wake <= atMs) wake = targetDate.plusDays(1).atTime(end, 0).atZone(zoneId).toInstant().toEpochMilli()
        return wake
    }

    fun computeNextWakeAtMs(
        state: AssistantState,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        if (!state.settings.backgroundEnabled) return null
        val recent = pruneRollingTimestamps(state.backgroundRunTimestampsMs, nowMs)
        val budgetFloor =
            if (recent.size >= MAX_BACKGROUND_RUNS_PER_24H) {
                (recent.minOrNull() ?: nowMs) + ROLLING_WINDOW_MS
            } else {
                null
            }
        val activeTaskIds = state.runs.filter { it.isActive }.mapTo(hashSetOf()) { it.taskId }
        var earliest: Long? = null
        fun consider(atMs: Long) {
            val prev = earliest
            if (prev == null || atMs < prev) earliest = atMs
        }
        for (task in state.tasks.values) {
            if (task.isTerminal || task.status == TaskStatus.Paused || task.isScheduledDispatch) continue
            if (task.status != TaskStatus.NeedsInput && task.deadlineAtMs != null && task.deadlineAtMs > nowMs) {
                consider(task.deadlineAtMs)
            }
            if (!task.isAccepted || task.status == TaskStatus.NeedsInput || !task.scope.allowBackground) continue
            if (task.nextStep.isBlank() || task.noProgressCount >= MAX_NO_PROGRESS_BEFORE_PAUSE) continue
            if (task.status == TaskStatus.Blocked &&
                task.blockReason in setOf(TaskBlockReason.SOURCE_REVOKED, TaskBlockReason.PERMISSION_DENIED, TaskBlockReason.NO_PROGRESS_LIMIT)
            ) continue
            if (task.taskId in activeTaskIds || pendingRetry(task) != null) continue
            if (task.deadlineAtMs != null && nowMs > task.deadlineAtMs) continue
            val requiredSources = task.scope.allowedSourceIds
            if (requiredSources.isNotEmpty()) {
                val anyAvailable =
                    requiredSources.any { sid ->
                        val src = state.sources[sid]
                        src != null && src.enabled && src.availability == TaskSourceAvailability.AVAILABLE
                    }
                if (!anyAvailable) continue
            }
            val due = (task.nextCheckAtMs ?: nowMs).coerceAtLeast(nowMs)
            consider(due)
        }
        if (state.pendingScanBatch != null && state.sources.values.any { it.enabled && it.availability != TaskSourceAvailability.REVOKED }) {
            consider(nowMs)
        }
        for (source in state.sources.values) {
            if (!source.enabled || source.availability == TaskSourceAvailability.REVOKED) continue
            val committed = state.committedSources[source.sourceId]
            val lastChecked = maxOf(source.lastCheckedAtMs ?: 0L, committed?.lastIndexedAtMs ?: 0L)
            val candidate =
                when {
                    source.backoffUntilMs != null && source.backoffUntilMs > nowMs -> source.backoffUntilMs
                    source.availability == TaskSourceAvailability.UNAVAILABLE ->
                        (if (lastChecked > 0L) lastChecked else nowMs) + SOURCE_UNAVAILABLE_BACKOFF_MS
                    lastChecked <= 0L -> nowMs
                    else -> lastChecked + PERIODIC_INTERVAL_MS
                }
            consider(candidate.coerceAtLeast(nowMs))
        }
        val globalRule = state.followThrough.rules["all"]
        if (globalRule?.enabled != false) {
            globalRule?.pauseUntil?.takeIf { it > nowMs }?.let(::consider)
            for (until in state.followThrough.deferred.values) {
                if (until > nowMs && until < Long.MAX_VALUE) consider(until)
            }
        }
        val raw = earliest ?: return null
        val bounded = if (budgetFloor != null) maxOf(raw, budgetFloor) else raw
        return nextAllowedWindowStartMs(bounded, zoneId, state.settings)
    }

    fun nextCheckAfterNoProgress(
        noProgressCountAfterThisRun: Int,
        nowMs: Long,
    ): Long? =
        when {
            noProgressCountAfterThisRun <= 1 -> nowMs + FIRST_NO_PROGRESS_DELAY_MS
            noProgressCountAfterThisRun == 2 -> nowMs + SECOND_NO_PROGRESS_DELAY_MS
            else -> null
        }

    private val interruptionDelays = listOf(30_000L, 60_000L)

    fun pendingRetry(task: AssistantTask): BackgroundRetry? {
        if (task.status != TaskStatus.Waiting || task.blockReason != TaskBlockReason.NETWORK_UNAVAILABLE ||
            task.transientErrorCount !in 1..interruptionDelays.size || !task.scope.allowBackground ||
            task.isScheduledDispatch || task.nextCheckAtMs == null
        ) return null
        return BackgroundRetry(task.taskId, task.revision, task.nextCheckAtMs)
    }

    fun nextCheckAfterTransientError(
        errorCountAfterThisRun: Int,
        nowMs: Long,
        interrupted: Boolean = false,
    ): Long {
        if (interrupted) interruptionDelays.getOrNull(errorCountAfterThisRun - 1)?.let { return nowMs + it }
        val shift = (errorCountAfterThisRun - 1).coerceIn(0, 6)
        val delay = min(BASE_TRANSIENT_ERROR_DELAY_MS shl shift, MAX_TRANSIENT_ERROR_DELAY_MS)
        return nowMs + delay
    }

    fun pruneRollingTimestamps(
        timestampsMs: List<Long>,
        nowMs: Long,
    ): List<Long> = timestampsMs.filter { ts -> ts <= nowMs && (nowMs - ts) < ROLLING_WINDOW_MS }

    fun evaluateGlobalGate(
        state: AssistantState,
        env: EnvironmentAvailability,
        nowMs: Long,
    ): BackgroundEligibility.Deferred? {
        if (!state.settings.backgroundEnabled) {
            return BackgroundEligibility.Deferred("background_disabled")
        }
        if (env.userAgentBusy) {
            return BackgroundEligibility.Deferred("user_agent_busy")
        }
        val activeBackground = state.runs.count { it.isActive && it.origin == RunOrigin.BACKGROUND_FOLLOW_THROUGH }
        if (activeBackground >= MAX_ACTIVE_BACKGROUND_RUNS) {
            return BackgroundEligibility.Deferred("active_background_limit")
        }
        val recent = pruneRollingTimestamps(state.backgroundRunTimestampsMs, nowMs)
        if (recent.size >= MAX_BACKGROUND_RUNS_PER_24H) {
            val oldest = recent.minOrNull() ?: nowMs
            val retryIn = (oldest + ROLLING_WINDOW_MS - nowMs).coerceAtLeast(1000L)
            return BackgroundEligibility.Deferred(
                reason = "rolling_24h_budget_exhausted",
                blockReason = TaskBlockReason.LIMIT_EXCEEDED,
                retryAfterMs = retryIn,
            )
        }
        if (!env.linuxReady) {
            return BackgroundEligibility.Deferred(
                reason = "linux_unavailable",
                blockReason = TaskBlockReason.LINUX_UNAVAILABLE,
            )
        }
        if (env.verifiedBackgroundBin.isNullOrBlank()) {
            return BackgroundEligibility.Deferred(
                reason = env.unverifiedReason ?: "no_verified_background_executor",
                blockReason = TaskBlockReason.EXECUTOR_UNVERIFIED,
            )
        }
        return null
    }

    fun evaluateTask(
        state: AssistantState,
        task: AssistantTask,
        env: EnvironmentAvailability,
        nowMs: Long,
    ): BackgroundEligibility {
        evaluateGlobalGate(state, env, nowMs)?.let { return it }
        if (!task.isAccepted || task.status == TaskStatus.Paused || task.status == TaskStatus.NeedsInput) {
            return BackgroundEligibility.Deferred("task_not_runnable:${task.status.name}")
        }
        if (task.isScheduledDispatch) {
            return BackgroundEligibility.Deferred("scheduled_dispatch_task")
        }
        if (!task.scope.allowBackground) {
            return BackgroundEligibility.Deferred("task_background_not_permitted", TaskBlockReason.PERMISSION_DENIED)
        }
        if (task.nextStep.isBlank()) {
            return BackgroundEligibility.Deferred("no_next_step")
        }
        if (task.deadlineAtMs != null && nowMs > task.deadlineAtMs) {
            return BackgroundEligibility.Deferred("deadline_passed", TaskBlockReason.NONE)
        }
        if (task.noProgressCount >= MAX_NO_PROGRESS_BEFORE_PAUSE) {
            return BackgroundEligibility.Deferred("no_progress_limit_reached", TaskBlockReason.NO_PROGRESS_LIMIT)
        }
        if (task.status == TaskStatus.Blocked &&
            task.blockReason in setOf(TaskBlockReason.SOURCE_REVOKED, TaskBlockReason.PERMISSION_DENIED, TaskBlockReason.NO_PROGRESS_LIMIT)
        ) {
            return BackgroundEligibility.Deferred("task_blocked:${task.blockReason.name}", task.blockReason)
        }
        val activeForTask = state.runs.any { it.taskId == task.taskId && it.isActive }
        if (activeForTask) {
            return BackgroundEligibility.Deferred("task_already_running")
        }
        if (task.nextCheckAtMs != null && nowMs < task.nextCheckAtMs) {
            return BackgroundEligibility.Deferred("next_check_not_due", retryAfterMs = task.nextCheckAtMs - nowMs)
        }
        if (!env.networkAvailable && (task.scope.allowWebResearch || pendingRetry(task) != null)) {
            return BackgroundEligibility.Deferred("network_unavailable", TaskBlockReason.NETWORK_UNAVAILABLE)
        }
        val requiredSources = task.scope.allowedSourceIds
        if (requiredSources.isNotEmpty()) {
            val allRevokedOrMissing =
                requiredSources.all { sid ->
                    val src = state.sources[sid]
                    src == null || !src.enabled || src.availability != TaskSourceAvailability.AVAILABLE
                }
            if (allRevokedOrMissing) {
                return BackgroundEligibility.Deferred("sources_unavailable", TaskBlockReason.SOURCE_UNAVAILABLE)
            }
        }
        return BackgroundEligibility.Eligible(
            task = task,
            agentBin = env.verifiedBackgroundBin!!,
            agentVersion = env.verifiedBackgroundVersion,
        )
    }

    fun selectNextBackgroundTask(
        state: AssistantState,
        env: EnvironmentAvailability,
        nowMs: Long,
    ): BackgroundEligibility {
        evaluateGlobalGate(state, env, nowMs)?.let { return it }
        val candidates =
            state.tasks.values
                .filter { !it.isTerminal && it.status != TaskStatus.Candidate && it.status != TaskStatus.Paused }
                .sortedWith(
                    compareBy<AssistantTask>(
                        { it.deadlineAtMs ?: Long.MAX_VALUE },
                        { it.nextCheckAtMs ?: 0L },
                        { it.createdAtMs },
                    ),
                )
        var firstDeferred: BackgroundEligibility.Deferred? = null
        for (task in candidates) {
            when (val res = evaluateTask(state, task, env, nowMs)) {
                is BackgroundEligibility.Eligible -> return res
                is BackgroundEligibility.Deferred -> if (firstDeferred == null) firstDeferred = res
            }
        }
        return firstDeferred ?: BackgroundEligibility.Deferred("no_due_tasks")
    }
}

interface TaskWakeBackend {
    fun schedulePeriodic(intervalMs: Long)

    fun requestCoalescedEvaluation(reason: String)

    fun scheduleRetry(retry: BackgroundRetry)

    fun scheduleOneShotAt(
        taskId: String,
        triggerAtMs: Long,
    ) {}

    fun oneShotHealthy(taskId: String): Boolean = true

    fun cancelOneShot(taskId: String) {}

    fun scheduleNextWakeAt(
        triggerAtMs: Long,
        reason: String,
    ) {}

    fun cancelNextWake() {}

    fun cancelAll()
}

class TaskWakeScheduler(
    private val backend: TaskWakeBackend,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val minCoalesceGapMs: Long = 5_000L,
) {
    private val lock = Any()
    private val scheduledOneShots = mutableMapOf<String, Long>()
    private var periodicScheduled = false
    private var lastCoalescedRequestAtMs: Long? = null
    private var scheduledNextWakeAtMs: Long? = null

    fun syncSchedule(
        backgroundEnabled: Boolean,
        linuxAvailable: Boolean,
    ) = synchronized(lock) {
        if (backgroundEnabled && linuxAvailable) {
            if (!periodicScheduled) {
                backend.schedulePeriodic(TaskSchedulePolicy.PERIODIC_INTERVAL_MS)
                periodicScheduled = true
            }
        } else {
            backend.cancelAll()
            periodicScheduled = false
            lastCoalescedRequestAtMs = null
            scheduledNextWakeAtMs = null
        }
    }

    fun syncNextWake(
        state: AssistantState,
        linuxAvailable: Boolean,
        reason: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
        force: Boolean = false,
    ): Long? =
        synchronized(lock) {
            if (!state.settings.backgroundEnabled || !linuxAvailable) {
                if (scheduledNextWakeAtMs != null || force) {
                    backend.cancelNextWake()
                    scheduledNextWakeAtMs = null
                }
                return null
            }
            val now = clock()
            val raw = TaskSchedulePolicy.computeNextWakeAtMs(state, now, zoneId)
            if (raw == null) {
                if (scheduledNextWakeAtMs != null || force) {
                    backend.cancelNextWake()
                    scheduledNextWakeAtMs = null
                }
                return null
            }
            val effective = raw.coerceAtLeast(now + TaskSchedulePolicy.MIN_NEXT_WAKE_LEAD_MS)
            val existing = scheduledNextWakeAtMs
            if (force || existing == null || effective < existing - TaskSchedulePolicy.NEXT_WAKE_EPSILON_MS || existing <= now) {
                scheduledNextWakeAtMs = effective
                backend.scheduleNextWakeAt(effective, reason)
            }
            scheduledNextWakeAtMs
        }

    fun resync(
        state: AssistantState,
        linuxAvailable: Boolean,
        reason: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long? =
        synchronized(lock) {
            if (state.settings.backgroundEnabled && linuxAvailable) {
                backend.schedulePeriodic(TaskSchedulePolicy.PERIODIC_INTERVAL_MS)
                periodicScheduled = true
                state.tasks.values.forEach { task ->
                    TaskSchedulePolicy.pendingRetry(task)?.let(backend::scheduleRetry)
                }
                syncNextWake(state, linuxAvailable = true, reason = reason, zoneId = zoneId, force = true)
            } else {
                backend.cancelAll()
                periodicScheduled = false
                lastCoalescedRequestAtMs = null
                scheduledNextWakeAtMs = null
                null
            }
        }

    fun notifyEvent(
        reason: String,
        backgroundEnabled: Boolean,
        linuxAvailable: Boolean,
    ): Boolean =
        synchronized(lock) {
            if (!backgroundEnabled || !linuxAvailable) return false
            val now = clock()
            val last = lastCoalescedRequestAtMs
            if (last != null && (now - last) < minCoalesceGapMs) {
                return false
            }
            lastCoalescedRequestAtMs = now
            backend.requestCoalescedEvaluation(reason)
            true
        }

    fun scheduleRetry(task: AssistantTask) = synchronized(lock) {
        if (periodicScheduled) TaskSchedulePolicy.pendingRetry(task)?.let(backend::scheduleRetry)
    }

    fun scheduleOneShot(
        taskId: String,
        triggerAtMs: Long,
        force: Boolean = false,
    ) = synchronized(lock) {
        if (force || scheduledOneShots[taskId] != triggerAtMs || !backend.oneShotHealthy(taskId)) {
            backend.scheduleOneShotAt(taskId, triggerAtMs)
            scheduledOneShots[taskId] = triggerAtMs
        }
    }

    fun cancelOneShot(taskId: String) =
        synchronized(lock) {
            scheduledOneShots.remove(taskId)
            backend.cancelOneShot(taskId)
        }

    fun cancelAll() =
        synchronized(lock) {
            scheduledOneShots.clear()
            backend.cancelAll()
            periodicScheduled = false
            lastCoalescedRequestAtMs = null
            scheduledNextWakeAtMs = null
        }
}
