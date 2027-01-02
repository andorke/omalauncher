package dev.omalauncher.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.omalauncher.App
import dev.omalauncher.system.declares
import java.util.concurrent.TimeUnit

class WorkManagerTaskWakeBackend(
    private val context: Context,
) : TaskWakeBackend {
    private val trace by lazy { TaskTrace.open(context.noBackupFilesDir) }

    private fun observe(operation: androidx.work.Operation, ref: TraceRef) {
        val result = operation.result
        result.addListener({
            trace.mark(if (runCatching { result.get() }.isSuccess) TraceKind.Enqueued else TraceKind.ScheduleFailed, ref)
        }, java.util.concurrent.Executor { it.run() })
    }

    override fun schedulePeriodic(intervalMs: Long) {
        val minutes = (intervalMs / 60_000L).coerceAtLeast(15L)
        val request =
            PeriodicWorkRequestBuilder<AssistantWakeWorker>(minutes, TimeUnit.MINUTES)
                .build()
        val ref = TraceRef(source = TraceSource.Background, attempt = request.id.toString())
        trace.mark(TraceKind.Scheduled, ref, TimeUnit.MINUTES.toMillis(minutes))
        observe(WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        ), ref)
    }

    override fun requestCoalescedEvaluation(reason: String) {
        val request =
            OneTimeWorkRequestBuilder<AssistantWakeWorker>()
                .setInitialDelay(COALESCE_DELAY_SECONDS, TimeUnit.SECONDS)
                .build()
        val ref = TraceRef(source = TraceSource.Background, attempt = request.id.toString())
        trace.mark(TraceKind.Scheduled, ref, TimeUnit.SECONDS.toMillis(COALESCE_DELAY_SECONDS))
        observe(WorkManager.getInstance(context).enqueueUniqueWork(
            COALESCED_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        ), ref)
    }

    override fun scheduleRetry(retry: BackgroundRetry) {
        val data = Data.Builder()
            .putString(KEY_TASK_ID, retry.taskId)
            .putLong(KEY_REVISION, retry.revision)
            .putLong(KEY_RETRY_AT, retry.atMs)
            .build()
        val request = OneTimeWorkRequestBuilder<AssistantWakeWorker>()
            .setInputData(data)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay((retry.atMs - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            .addTag(RETRY_TAG)
            .build()
        val ref = TraceRef(source = TraceSource.Background, task = retry.taskId, version = retry.revision, attempt = request.id.toString())
        trace.mark(TraceKind.Retry, ref, retry.atMs - System.currentTimeMillis())
        observe(WorkManager.getInstance(context).enqueueUniqueWork(
            "${RETRY_TAG}_${retry.taskId}_${retry.revision}", ExistingWorkPolicy.KEEP, request,
        ), ref)
    }

    override fun scheduleOneShotAt(
        taskId: String,
        triggerAtMs: Long,
    ) {
        val delayMs = (triggerAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
        val input = Data.Builder().putString(KEY_TASK_ID, taskId).build()
        val request =
            OneTimeWorkRequestBuilder<ScheduledTaskWakeWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setInputData(input)
                .build()
        val ref = TraceRef(source = TraceSource.Background, task = taskId, attempt = request.id.toString())
        trace.mark(TraceKind.Scheduled, ref, delayMs)
        observe(WorkManager.getInstance(context).enqueueUniqueWork(
            oneShotWorkName(taskId),
            ExistingWorkPolicy.REPLACE,
            request,
        ), ref)
        runCatching {
            val am = checkNotNull(context.getSystemService(AlarmManager::class.java))
            am.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMs.coerceAtLeast(System.currentTimeMillis()),
                alarmPendingIntent(context, taskId, ref.attempt),
            )
            trace.mark(TraceKind.Alarm, ref)
        }.onFailure { trace.mark(TraceKind.AlarmFailed, ref) }
    }

    override fun oneShotHealthy(taskId: String) = runCatching {
        PendingIntent.getBroadcast(context, alarmRequestCode(taskId), alarmIntent(context, taskId),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) != null
    }.getOrDefault(false)

    override fun cancelOneShot(taskId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(oneShotWorkName(taskId))
        runCatching {
            val am = context.getSystemService(AlarmManager::class.java)
            val pi = alarmPendingIntent(context, taskId)
            am?.cancel(pi)
            pi.cancel()
        }
    }

    override fun scheduleNextWakeAt(
        triggerAtMs: Long,
        reason: String,
    ) {
        val delayMs = (triggerAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
        val data = Data.Builder().putString(KEY_WAKE_REASON, reason).build()
        val request =
            OneTimeWorkRequestBuilder<AssistantWakeWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setInputData(data)
                .build()
        val ref = TraceRef(source = TraceSource.Background, attempt = request.id.toString())
        trace.mark(TraceKind.Scheduled, ref, delayMs)
        observe(
            WorkManager.getInstance(context).enqueueUniqueWork(
                NEXT_WAKE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            ),
            ref,
        )
    }

    override fun cancelNextWake() {
        WorkManager.getInstance(context).cancelUniqueWork(NEXT_WAKE_WORK_NAME)
    }

    override fun cancelAll() {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(PERIODIC_WORK_NAME)
        wm.cancelUniqueWork(COALESCED_WORK_NAME)
        wm.cancelUniqueWork(NEXT_WAKE_WORK_NAME)
        wm.cancelAllWorkByTag(RETRY_TAG)
    }

    companion object {
        const val PERIODIC_WORK_NAME = "omalauncher_assistant_tasks_periodic"
        const val COALESCED_WORK_NAME = "omalauncher_assistant_tasks_coalesced"
        const val NEXT_WAKE_WORK_NAME = "omalauncher_assistant_tasks_next_wake"
        const val KEY_TASK_ID = "task_id"
        internal const val KEY_REVISION = "task_revision"
        internal const val KEY_RETRY_AT = "retry_at"
        internal const val KEY_WAKE_REASON = "wake_reason"
        private const val RETRY_TAG = "omalauncher_assistant_retry"
        const val ACTION_SCHEDULED_ALARM = "dev.omalauncher.action.SCHEDULED_TASK_ALARM"
        private const val SCHEDULED_WORK_PREFIX = "omalauncher_assistant_scheduled_"
        private const val COALESCE_DELAY_SECONDS = 10L
        private const val ALARM_REQUEST_BASE = 41_000

        fun oneShotWorkName(taskId: String): String = "$SCHEDULED_WORK_PREFIX$taskId"

        internal fun alarmRequestCode(taskId: String): Int = ALARM_REQUEST_BASE + (taskId.hashCode() and 0x7FFF)

        internal const val KEY_WAKE_ID = "task_wake_id"

        private fun alarmIntent(context: Context, taskId: String) =
            Intent(context, ScheduledAlarmReceiver::class.java).apply {
                action = ACTION_SCHEDULED_ALARM
                data = Uri.parse("omalauncher://scheduled-alarm/$taskId")
                putExtra(KEY_TASK_ID, taskId)
            }

        internal fun alarmPendingIntent(
            context: Context,
            taskId: String,
            wakeId: String? = null,
        ): PendingIntent {
            val intent = alarmIntent(context, taskId).putExtra(KEY_WAKE_ID, wakeId)
            return PendingIntent.getBroadcast(
                context,
                alarmRequestCode(taskId),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}

class ScheduledAlarmReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission", "WakelockTimeout")
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action != WorkManagerTaskWakeBackend.ACTION_SCHEDULED_ALARM) return
        val taskId = intent.getStringExtra(WorkManagerTaskWakeBackend.KEY_TASK_ID)
        val runtime = (context.applicationContext as? App)?.runtime ?: return
        val wakeId = intent.getStringExtra(WorkManagerTaskWakeBackend.KEY_WAKE_ID) ?: java.util.UUID.randomUUID().toString()
        val pending = goAsync()
        val wakeLock =
            if (context.declares(Manifest.permission.WAKE_LOCK)) {
                runCatching {
                    context.getSystemService(PowerManager::class.java)
                        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_TAG)
                        ?.apply {
                            setReferenceCounted(false)
                            acquire(ALARM_WAKE_TIMEOUT_MS)
                        }
                }.getOrNull()
            } else {
                null
            }
        runtime.onScheduledAlarmFired(taskId, wakeId) {
            runCatching {
                if (wakeLock?.isHeld == true) wakeLock.release()
            }
            pending.finish()
        }
    }

    companion object {
        private const val WAKE_TAG = "omalauncher:scheduled-alarm"
        private const val ALARM_WAKE_TIMEOUT_MS = 30_000L
    }
}

class AssistantWakeWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val runtime = (applicationContext as? App)?.runtime ?: return Result.success()
        val retry = inputData.getString(WorkManagerTaskWakeBackend.KEY_TASK_ID)?.let { taskId ->
            BackgroundRetry(
                taskId,
                inputData.getLong(WorkManagerTaskWakeBackend.KEY_REVISION, -1L),
                inputData.getLong(WorkManagerTaskWakeBackend.KEY_RETRY_AT, -1L),
            )
        }
        runtime.taskTrace.mark(TraceKind.WorkManager, TraceRef(source = TraceSource.Background, task = retry?.taskId, version = retry?.revision ?: 0L, attempt = id.toString()))
        val result = runtime.runAssistantBackgroundTick(retry, id.toString())
        if (retry != null && runAttemptCount < 2 && result is BackgroundTickOutcome.Deferred &&
            result.reason in setOf("network_unavailable", "linux_unavailable", "user_agent_busy", "active_background_limit", "next_check_not_due")
        ) return Result.retry()
        return Result.success()
    }
}

class ScheduledTaskWakeWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val runtime = (applicationContext as? App)?.runtime ?: return Result.success()
        val taskId = inputData.getString(WorkManagerTaskWakeBackend.KEY_TASK_ID)
        runtime.taskTrace.mark(TraceKind.WorkManager, TraceRef(source = TraceSource.Background, task = taskId, attempt = id.toString()))
        runtime.evaluateScheduledTasks(triggerTaskId = taskId, wakeId = id.toString())
        return Result.success()
    }
}
