package dev.omalauncher.digitalassistant.vis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.pm.ServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.R
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class PetrCallNotificationDeviceTest {
    @Test fun ownCardUpdatesInPlaceAndActionsStayWithTheCall() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(Build.HARDWARE == "ranchu" && args.getString("petrNotice") == "true")
        val runner = InstrumentationRegistry.getInstrumentation()
        val app = runner.targetContext.withAssistantLanguage("ru")
        val nm = app.getSystemService(NotificationManager::class.java)
        assumeTrue(nm.areNotificationsEnabled() && nm.activeNotifications.isEmpty())
        val monitor = runner.addMonitor(AssistantDeckActivity::class.java.name, null, false)
        val host = try {
            runner.runOnMainSync { requireNotNull(OmalauncherVoiceInteractionService.current()).openLocalDeck() }
            runner.waitForMonitorWithTimeout(monitor, 16_000) as? AssistantDeckActivity
        } finally {
            runner.removeMonitor(monitor)
        }
        runner.waitForIdleSync()
        val service = requireNotNull(host?.owner).service
        val start = SystemClock.elapsedRealtime()
        val card = CallCard(app, UUID.randomUUID().toString(), start)
        val next = CallCard(app, UUID.randomUUID().toString(), start)
        val events = LinkedBlockingQueue<CallCommand>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                assertNull(next.command(intent))
                events.add(requireNotNull(card.command(intent)))
            }
        }
        fun checkIntent(pending: PendingIntent, expected: CallCommand) {
            pending.send()
            assertEquals(expected, events.poll(3, TimeUnit.SECONDS))
        }
        val channel = "session"
        ContextCompat.registerReceiver(app, receiver, IntentFilter(card.action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            nm.createNotificationChannel(card.channel())
            nm.createNotificationChannel(NotificationChannel(channel, app.getString(R.string.linux_notification_channel), NotificationManager.IMPORTANCE_LOW))
            nm.notify(1, Notification.Builder(app, channel).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(app.getString(R.string.linux_notification_running)).setOngoing(true).build())
            val hold = args.getString("holdMs")?.toLongOrNull()?.coerceIn(0, 10000) ?: 0L
            val active = card.build(callNoticeState(true, false, false, false))
            assertEquals(Notification.CATEGORY_CALL, active.category)
            assertNotEquals(channel, active.channelId)
            assertEquals(Notification.VISIBILITY_PRIVATE, active.visibility)
            assertTrue(active.flags and Notification.FLAG_ONGOING_EVENT != 0)
            if (Build.VERSION.SDK_INT >= 31) {
                assertEquals(Notification.CallStyle::class.java.name, active.extras.getString(Notification.EXTRA_TEMPLATE))
            }
            if (Build.VERSION.SDK_INT >= 30) {
                service.startForeground(CallCard.ID, active, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else service.startForeground(CallCard.ID, active)
            SystemClock.sleep(hold + 400)
            checkIntent(active.contentIntent, CallCommand.Open)
            val mute = active.actions.single { it.title == app.getString(R.string.petr_call_mute) }
            checkIntent(mute.actionIntent, CallCommand.Mute)
            val muted = card.build(callNoticeState(true, true, false, false))
            assertEquals(active.`when`, muted.`when`)
            nm.notify(CallCard.ID, muted)
            SystemClock.sleep(hold + 400)
            val displayed = nm.activeNotifications
            assertEquals(2, displayed.size)
            val ongoing = displayed.single { it.id == CallCard.ID }
            assertNotEquals(displayed.single { it.id == 1 }.groupKey, ongoing.groupKey)
            val unmute = muted.actions.single { it.title == app.getString(R.string.petr_call_unmute) }
            checkIntent(unmute.actionIntent, CallCommand.Unmute)
            checkIntent(muted.actions.single { it !== unmute }.actionIntent, CallCommand.End)
            val replacement = next.build(callNoticeState(true, false, false, false))
            assertNotEquals(replacement.contentIntent, active.contentIntent)
            service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
            SystemClock.sleep(350)
            assertEquals(1, nm.activeNotifications.single().id)
        } finally {
            app.unregisterReceiver(receiver)
            service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
            nm.cancel(1)
            runner.runOnMainSync { host?.finish() }
        }
    }
}
