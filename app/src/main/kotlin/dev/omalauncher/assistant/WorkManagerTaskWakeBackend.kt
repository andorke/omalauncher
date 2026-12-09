package dev.omalauncher.assistant

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.omalauncher.App
import java.util.concurrent.TimeUnit

class WorkManagerTaskWakeBackend(
    private val context: Context,
) : TaskWakeBackend {
    override fun schedulePeriodic(intervalMs: Long) {
        val minutes = (intervalMs / 60_000L).coerceAtLeast(15L)
        val request =
            PeriodicWorkRequestBuilder<AssistantWakeWorker>(minutes, TimeUnit.MINUTES)
                .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    override fun requestCoalescedEvaluation(reason: String) {
        val request =
            OneTimeWorkRequestBuilder<AssistantWakeWorker>()
                .setInitialDelay(COALESCE_DELAY_SECONDS, TimeUnit.SECONDS)
                .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            COALESCED_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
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
        WorkManager.getInstance(context).enqueueUniqueWork(
            oneShotWorkName(taskId),
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    override fun cancelOneShot(taskId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(oneShotWorkName(taskId))
    }

    override fun cancelAll() {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(PERIODIC_WORK_NAME)
        wm.cancelUniqueWork(COALESCED_WORK_NAME)
    }

    companion object {
        const val PERIODIC_WORK_NAME = "omalauncher_assistant_tasks_periodic"
        const val COALESCED_WORK_NAME = "omalauncher_assistant_tasks_coalesced"
        const val KEY_TASK_ID = "task_id"
        private const val SCHEDULED_WORK_PREFIX = "omalauncher_assistant_scheduled_"
        private const val COALESCE_DELAY_SECONDS = 10L

        fun oneShotWorkName(taskId: String): String = "$SCHEDULED_WORK_PREFIX$taskId"
    }
}

class AssistantWakeWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val runtime = (applicationContext as? App)?.runtime ?: return Result.success()
        runtime.runAssistantBackgroundTick()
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
        runtime.evaluateScheduledTasks(triggerTaskId = taskId)
        return Result.success()
    }
}
