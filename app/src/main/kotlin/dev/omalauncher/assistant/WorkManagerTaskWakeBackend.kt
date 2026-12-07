package dev.omalauncher.assistant

import android.content.Context
import androidx.work.CoroutineWorker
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

    override fun cancelAll() {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(PERIODIC_WORK_NAME)
        wm.cancelUniqueWork(COALESCED_WORK_NAME)
    }

    companion object {
        const val PERIODIC_WORK_NAME = "omalauncher_assistant_tasks_periodic"
        const val COALESCED_WORK_NAME = "omalauncher_assistant_tasks_coalesced"
        private const val COALESCE_DELAY_SECONDS = 10L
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
