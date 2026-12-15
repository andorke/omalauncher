package dev.omalauncher.appwidgets

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.view.MotionEvent
import android.view.MotionEvent.ACTION_CANCEL
import android.view.MotionEvent.ACTION_DOWN
import android.view.MotionEvent.ACTION_MOVE
import android.view.MotionEvent.ACTION_UP
import android.view.View
import android.view.ViewConfiguration
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class NativeWidgetTouchDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private class Tile(val host: NativeWidgetView) {
        val actions = mutableListOf<Int>()
        val slop = ViewConfiguration.get(host.context).scaledTouchSlop.toFloat()
        private var start = 0L

        init {
            host.addView(View(host.context).apply {
                setOnTouchListener { _, event -> actions.add(event.actionMasked) }
            })
            val size = View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY)
            host.measure(size, size)
            host.layout(0, 0, 600, 600)
        }

        fun send(action: Int, dx: Float = 0f, dy: Float = 0f, spy: Boolean = false) {
            val now = SystemClock.uptimeMillis()
            if (action == MotionEvent.ACTION_DOWN) start = now
            val event = MotionEvent.obtain(start, now, action, 150f + dx, 150f + dy, 0)
            try {
                if (spy) host.observeTouch(event)
                host.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
    }

    private fun withTile(block: Tile.() -> Unit) {
        instrumentation.runOnMainSync {
            Tile(NativeWidgetView(instrumentation.targetContext)).apply(block)
        }
    }

    @Test fun firstTapAndTapAfterCancelReachChildWithoutObserver() = withTile {
        send(ACTION_DOWN)
        send(ACTION_UP)
        send(ACTION_DOWN)
        send(ACTION_CANCEL)
        send(ACTION_DOWN)
        send(ACTION_MOVE, slop / 2)
        send(ACTION_UP, slop / 2)
        assertEquals(listOf(ACTION_DOWN, ACTION_UP, ACTION_DOWN, ACTION_CANCEL, ACTION_DOWN, ACTION_MOVE, ACTION_UP), actions)
    }

    @Test fun horizontalDragCancelsButtonEvenAtPageBoundary() = withTile {
        send(ACTION_DOWN, spy = true)
        send(ACTION_MOVE, 2 * slop, spy = true)
        send(ACTION_UP, 2 * slop, spy = true)
        send(ACTION_DOWN, spy = true)
        send(ACTION_UP, spy = true)
        assertEquals(listOf(ACTION_DOWN, ACTION_CANCEL, ACTION_DOWN, ACTION_UP), actions)
    }

    @Test fun editModeCancelsChildAndLeavesNextTapIntact() = withTile {
        send(ACTION_DOWN, spy = true)
        host.editing = true
        assertEquals(listOf(ACTION_DOWN, ACTION_CANCEL), actions)
        send(ACTION_UP, spy = true)
        host.editing = false
        send(ACTION_DOWN, spy = true)
        send(ACTION_UP, spy = true)
        assertEquals(listOf(ACTION_DOWN, ACTION_CANCEL, ACTION_DOWN, ACTION_UP), actions)
    }

    @Test fun verticalScrollStaysWithWidgetEvenWhenFingerTurns() = withTile {
        send(ACTION_DOWN, spy = true)
        send(ACTION_MOVE, dy = slop * 2, spy = true)
        send(ACTION_MOVE, dx = slop * 3, dy = slop * 2, spy = true)
        send(ACTION_UP, dx = slop * 3, dy = slop * 2, spy = true)
        assertEquals(listOf(ACTION_DOWN, ACTION_MOVE, ACTION_MOVE, ACTION_UP), actions)
    }

    @Test fun remoteViewsActionSurvivesCancellationAndFiresOnceOnFirstTap() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val action = context.packageName + ".test.WIDGET_CLICK"
        val calls = LinkedBlockingQueue<Int>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                calls.add(intent.getIntExtra("row", -1))
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        val pending = PendingIntent.getBroadcast(
            context, 0, Intent(action).setPackage(context.packageName).putExtra("row", 42),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        try {
            lateinit var host: NativeWidgetView
            instrumentation.runOnMainSync {
                host = NativeWidgetView(activity)
                host.updateAppWidget(RemoteViews(context.packageName, android.R.layout.simple_list_item_1).apply {
                    setOnClickPendingIntent(android.R.id.text1, pending)
                })
                activity.setContentView(host)
            }
            instrumentation.waitForIdleSync()
            fun deliver(vararg actions: Int) = instrumentation.runOnMainSync {
                val row = checkNotNull(host.findViewById<View>(android.R.id.text1))
                val x = row.x + row.width / 2f
                val y = row.y + row.height / 2f
                val start = SystemClock.uptimeMillis()
                for (eventType in actions) {
                    val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), eventType, x, y, 0)
                    try {
                        host.dispatchTouchEvent(event)
                    } finally {
                        event.recycle()
                    }
                }
            }
            deliver(ACTION_DOWN, ACTION_CANCEL)
            instrumentation.waitForIdleSync()
            assertEquals(0, calls.size)
            deliver(ACTION_DOWN, ACTION_UP)
            assertEquals(42, calls.poll(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            assertEquals(0, calls.size)
        } finally {
            pending.cancel()
            context.unregisterReceiver(receiver)
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
