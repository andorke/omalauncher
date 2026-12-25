package dev.omalauncher.appwidgets

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.MotionEvent.ACTION_CANCEL
import android.view.MotionEvent.ACTION_DOWN
import android.view.MotionEvent.ACTION_MOVE
import android.view.MotionEvent.ACTION_UP
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ListView
import android.widget.RemoteViews
import androidx.test.filters.SdkSuppress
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

    @Test fun remoteViewsActionSurvivesCancellationAndFiresOnceOnFirstTap() = withActions { host, action, calls ->
        val context = instrumentation.targetContext
        val pending = PendingIntent.getBroadcast(
            context, 0, action.putExtra("row", 42),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        try {
            instrumentation.runOnMainSync {
                host.updateAppWidget(RemoteViews(context.packageName, android.R.layout.simple_list_item_1).apply {
                    setOnClickPendingIntent(android.R.id.text1, pending)
                })
            }
            deliver(host, android.R.id.text1, cancel = true)
            deliver(host, android.R.id.text1)
            assertEquals(42, calls.poll(3, TimeUnit.SECONDS))
        } finally {
            pending.cancel()
        }
    }

    @SdkSuppress(minSdkVersion = 31)
    @Test fun collectionRoutesRowAndButtonOnceAndRecoversFromCancelledTemplate() = withActions { host, action, calls ->
        val context = instrumentation.targetContext
        fun template() = PendingIntent.getBroadcast(
            context, 1, action, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun render(pending: PendingIntent, vararg ids: Int) = instrumentation.runOnMainSync {
            val rows = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true)
            for (id in ids) {
                rows.addItem(id.toLong(), RemoteViews(context.packageName, android.R.layout.activity_list_item).apply {
                    setTextViewText(android.R.id.text1, id.toString())
                    setOnClickFillInIntent(android.R.id.text1, Intent().putExtra("row", id))
                    setOnClickFillInIntent(android.R.id.icon, Intent().putExtra("row", -id))
                })
            }
            host.updateAppWidget(RemoteViews(context.packageName, android.R.layout.list_content).apply {
                setPendingIntentTemplate(android.R.id.list, pending)
                setRemoteAdapter(android.R.id.list, rows.build())
            })
        }
        var pending = template()
        try {
            render(pending, 17, 29)
            deliver(host, android.R.id.text1, index = 1)
            assertEquals(29, calls.poll(3, TimeUnit.SECONDS))
            deliver(host, android.R.id.icon, index = 0)
            assertEquals(-17, calls.poll(3, TimeUnit.SECONDS))
            pending.cancel()
            deliver(host, android.R.id.text1, index = 0)
            pending = template()
            render(pending, 29, 45)
            deliver(host, android.R.id.text1, index = 0)
            assertEquals(29, calls.poll(3, TimeUnit.SECONDS))
        } finally {
            pending.cancel()
        }
    }

    @SdkSuppress(minSdkVersion = 31)
    @Test fun firstTapAfterShowingOrReattachingRebindsTheVisibleRowWithoutScrolling() = withActions { host, action, calls ->
        val context = instrumentation.targetContext
        val pending = PendingIntent.getBroadcast(
            context, 2, action, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        try {
            val layout = android.R.layout.simple_list_item_1
            val title = android.R.id.text1
            val rows = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true)
            repeat(80) { id ->
                rows.addItem(id.toLong(), RemoteViews(context.packageName, layout).apply {
                    setTextViewText(title, id.toString())
                    setOnClickFillInIntent(title, Intent().putExtra("row", id))
                })
            }
            lateinit var list: ListView
            instrumentation.runOnMainSync {
                host.updateAppWidget(RemoteViews(context.packageName, android.R.layout.list_content).apply {
                    setPendingIntentTemplate(android.R.id.list, pending)
                    setRemoteAdapter(android.R.id.list, rows.build())
                })
                list = host.findViewById(android.R.id.list)
                list.setSelectionFromTop(17, -7)
            }
            instrumentation.waitForIdleSync()
            val offset = list.getChildAt(0).top
            assertEquals(17, list.firstVisiblePosition)
            deliver(host, title, index = 1)
            assertEquals(18, calls.poll(3, TimeUnit.SECONDS))

            for (detach in listOf(false, true)) {
                instrumentation.runOnMainSync {
                    val parent = host.parent as ViewGroup
                    if (detach) parent.removeView(host) else host.visibility = View.INVISIBLE
                    val text = list.getChildAt(1).findViewById<View>(title)
                    RemoteViews(context.packageName, layout).apply {
                        setOnClickPendingIntent(title, null)
                    }.reapply(context, text)
                    text.isClickable = false
                    if (detach) parent.addView(host) else host.visibility = View.VISIBLE
                }
                instrumentation.waitForIdleSync()
                assertEquals(17, list.firstVisiblePosition)
                assertEquals(offset, list.getChildAt(0).top)
                deliver(host, title, index = 1)
                assertEquals("detach=$detach", 18, calls.poll(3, TimeUnit.SECONDS))
            }
        } finally {
            pending.cancel()
        }
    }

    @Test fun hidingWhilePressedCancelsTheGestureBeforeReturning() = withActions { host, _, _ ->
        val events = mutableListOf<Int>()
        instrumentation.runOnMainSync {
            host.addView(View(host.context).apply {
                setOnTouchListener { _, event -> events.add(event.actionMasked) }
            })
        }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, ACTION_DOWN, 30f, 30f, 0)
            try {
                host.dispatchTouchEvent(down)
                host.visibility = View.INVISIBLE
                host.visibility = View.VISIBLE
            } finally {
                down.recycle()
            }
        }
        assertEquals(listOf(ACTION_DOWN, ACTION_CANCEL), events)
    }

    private fun deliver(host: NativeWidgetView, id: Int, index: Int? = null, cancel: Boolean = false) {
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            val row = if (index == null) host else checkNotNull(host.findViewById<ListView>(android.R.id.list).getChildAt(index))
            val child = checkNotNull(row.findViewById<View>(id))
            val rect = Rect()
            child.getDrawingRect(rect)
            host.offsetDescendantRectToMyCoords(child, rect)
            val start = SystemClock.uptimeMillis()
            for (eventType in intArrayOf(ACTION_DOWN, if (cancel) ACTION_CANCEL else ACTION_UP)) {
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), eventType, rect.exactCenterX(), rect.exactCenterY(), 0)
                try {
                    host.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
        }
        instrumentation.waitForIdleSync()
    }

    private fun withActions(block: (NativeWidgetView, Intent, LinkedBlockingQueue<Int>) -> Unit) {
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
        try {
            lateinit var host: NativeWidgetView
            instrumentation.runOnMainSync {
                host = NativeWidgetView(activity)
                activity.setContentView(host)
            }
            block(host, Intent(action).setPackage(context.packageName), calls)
            instrumentation.waitForIdleSync()
            assertEquals(0, calls.size)
        } finally {
            context.unregisterReceiver(receiver)
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
