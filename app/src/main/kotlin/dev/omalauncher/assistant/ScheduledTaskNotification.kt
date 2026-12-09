package dev.omalauncher.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.omalauncher.App
import dev.omalauncher.MainActivity
import dev.omalauncher.R

object ScheduledTaskNotifier {
    const val CHANNEL_ID = "assistant_scheduled_tasks"
    const val ACTION_RUN_NOW = "dev.omalauncher.action.SCHED_TASK_RUN_NOW"
    const val ACTION_SNOOZE_15M = "dev.omalauncher.action.SCHED_TASK_SNOOZE_15M"
    const val ACTION_CANCEL = "dev.omalauncher.action.SCHED_TASK_CANCEL"
    const val EXTRA_TASK_ID = "task_id"
    private const val NOTIFICATION_BASE_ID = 3400

    fun postWaitingUnlock(
        context: Context,
        task: AssistantTask,
    ) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(context, nm)
        val notifId = notificationId(task.taskId)
        val openIntent =
            PendingIntent.getActivity(
                context,
                notifId,
                Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val runIntent = actionIntent(context, ACTION_RUN_NOW, task.taskId, notifId + 1)
        val snoozeIntent = actionIntent(context, ACTION_SNOOZE_15M, task.taskId, notifId + 2)
        val cancelIntent = actionIntent(context, ACTION_CANCEL, task.taskId, notifId + 3)
        val body =
            "${task.goal} · ${context.getString(R.string.device_control_sched_waiting_unlock)}"
        val notification =
            Notification
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.device_control_sched_ready_title))
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(
                    Notification.Action.Builder(
                        null,
                        context.getString(R.string.device_control_sched_run_now),
                        runIntent,
                    ).build(),
                )
                .addAction(
                    Notification.Action.Builder(
                        null,
                        context.getString(R.string.device_control_sched_snooze_15m),
                        snoozeIntent,
                    ).build(),
                )
                .addAction(
                    Notification.Action.Builder(
                        null,
                        context.getString(R.string.device_control_sched_cancel),
                        cancelIntent,
                    ).build(),
                )
                .build()
        runCatching { nm.notify(notifId, notification) }
    }

    fun cancel(
        context: Context,
        taskId: String,
    ) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.cancel(notificationId(taskId)) }
    }

    private fun ensureChannel(
        context: Context,
        nm: NotificationManager,
    ) {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.device_control_sched_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.device_control_sched_channel_desc)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        nm.createNotificationChannel(channel)
    }

    private fun actionIntent(
        context: Context,
        action: String,
        taskId: String,
        requestCode: Int,
    ): PendingIntent {
        val intent =
            Intent(context, ScheduledTaskActionReceiver::class.java).apply {
                this.action = action
                putExtra(EXTRA_TASK_ID, taskId)
            }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun notificationId(taskId: String): Int =
        NOTIFICATION_BASE_ID + (taskId.hashCode() and 0x1FFF)
}

class ScheduledTaskActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        val taskId = intent?.getStringExtra(ScheduledTaskNotifier.EXTRA_TASK_ID)?.takeIf { it.isNotBlank() } ?: return
        val runtime = (context.applicationContext as? App)?.runtime ?: return
        ScheduledTaskNotifier.cancel(context, taskId)
        when (intent.action) {
            ScheduledTaskNotifier.ACTION_RUN_NOW -> runtime.runScheduledTaskNow(taskId)
            ScheduledTaskNotifier.ACTION_SNOOZE_15M -> runtime.snoozeScheduledTask(taskId)
            ScheduledTaskNotifier.ACTION_CANCEL -> runtime.cancelScheduledTask(taskId)
        }
    }
}
