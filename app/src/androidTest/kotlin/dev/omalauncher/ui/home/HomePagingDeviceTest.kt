package dev.omalauncher.ui.home

import android.content.Intent
import android.os.SystemClock
import android.os.Trace
import android.view.MotionEvent
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.App
import dev.omalauncher.MainActivity
import dev.omalauncher.appwidgets.NativeWidgetView
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.Appearance
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.OmalauncherExpressiveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePagingDeviceTest {
    @Test fun widgetAndDockFollowSwipesInBothDirections() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val runtime = (context.applicationContext as App).runtime
        val savedStyle = LauncherStyle.style
        lateinit var pager: PagerState
        val clicks = mutableListOf<Int>()
        val positions = mutableListOf<Float>()
        val root = activity.window.decorView
        fun waitUntil(done: () -> Boolean) {
            val end = SystemClock.uptimeMillis() + 5000
            while (true) {
                var ready = false
                instrumentation.runOnMainSync { ready = done() }
                if (ready) return
                check(SystemClock.uptimeMillis() < end) { "Clicks $clicks, offsets ${positions.size}" }
                SystemClock.sleep(16)
            }
        }
        fun gesture(delta: Float) {
            val start = SystemClock.uptimeMillis()
            val steps = if (delta == 0f) 1 else 18
            for (step in 0..steps) {
                val action = when (step) {
                    0 -> MotionEvent.ACTION_DOWN
                    steps -> MotionEvent.ACTION_UP
                    else -> MotionEvent.ACTION_MOVE
                }
                instrumentation.runOnMainSync {
                    val x = root.width * (0.5f + delta * (step.toFloat() / steps - 0.5f))
                    val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, root.height * 0.45f, 0)
                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    try {
                        root.dispatchTouchEvent(event)
                    } finally {
                        event.recycle()
                    }
                }
                if (step != steps) SystemClock.sleep(16)
            }
        }
        try {
            instrumentation.runOnMainSync {
                LauncherStyle.style = savedStyle.with(Style.APPEARANCE, Appearance.Nothing.id)
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        val pages = rememberPagerState(initialPage = 1) { 3 }
                        pager = pages
                        Column {
                            HorizontalPager(pages, Modifier.weight(1f), beyondViewportPageCount = 1) { page ->
                                val host = remember {
                                    NativeWidgetView(activity).apply {
                                        addView(View(activity).apply { setOnClickListener { clicks.add(page) } })
                                    }
                                }
                                AndroidView({ host }, Modifier.fillMaxSize().motionEventSpy(host::observeTouch))
                            }
                            PixelDockStrip(runtime, emptyList(), { _, _, _ -> false }, pageCount = 3, pagePosition = {
                                (pages.currentPage + pages.currentPageOffsetFraction).also { positions.add(it) }
                            })
                        }
                    }
                }
            }
            waitUntil { positions.isNotEmpty() && pager.layoutInfo.pageSize > 0 }
            gesture(0f)
            waitUntil { clicks.size == 1 }
            for ((step, direction) in listOf(1, -1, -1, 1).withIndex()) {
                val destination = listOf(0, 1, 2, 1)[step]
                Trace.beginSection("homeWidgetSwipe")
                try {
                    gesture(0.74f * direction)
                    waitUntil { pager.settledPage == destination && !pager.isScrollInProgress }
                } finally {
                    Trace.endSection()
                }
                gesture(0f)
                waitUntil { clicks.size >= step + 2 }
            }
            instrumentation.runOnMainSync {
                assertEquals(listOf(1, 0, 1, 2, 1), clicks)
                val moving = positions.filter { it % 1f != 0f }
                assertTrue(moving.size > 4)
                val repeats = moving.zipWithNext().count { (a, b) -> a == b }
                android.util.Log.i("HomePagingTest", "Repeated offset reads $repeats of ${moving.size}")
                assertTrue("Repeated offset reads $repeats of ${moving.size}", repeats * 3 < moving.size)
            }
        } finally {
            instrumentation.runOnMainSync {
                LauncherStyle.style = savedStyle
                activity.finish()
            }
        }
    }
}
