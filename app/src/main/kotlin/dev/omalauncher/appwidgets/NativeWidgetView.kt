package dev.omalauncher.appwidgets

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration

class NativeWidgetView(val hostContext: Context) : AppWidgetHostView(NativeWidgetContext(hostContext)) {
    var onEdit: (() -> Unit)? = null
    var editing = false
    var reportedSize: Pair<Int, Int>? = null
    private val touch = NativeWidgetTouch(ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    init {
        (context as NativeWidgetContext).visible = { isShown && windowVisibility == VISIBLE }
        isFocusable = true
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        setOnLongClickListener { removeCallbacks(hold); onEdit?.invoke(); true }
    }
    private val hold = Runnable {
        if (!touch.hold()) return@Runnable
        cancelChild()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        parent?.requestDisallowInterceptTouchEvent(false)
        onEdit?.invoke()
    }

    fun observeTouch(event: MotionEvent) {
        if (editing) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touch.down(event.rawX, event.rawY)
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_MOVE -> {
                touch.move(event.rawX, event.rawY)
                if (touch.target != NativeWidgetTouchTarget.Undecided) removeCallbacks(hold)
                parent?.requestDisallowInterceptTouchEvent(touch.target == NativeWidgetTouchTarget.Widget)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(hold)
                touch.cancel()
                cancelChild()
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        super.requestDisallowInterceptTouchEvent(disallowIntercept && touch.target == NativeWidgetTouchTarget.Widget)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (editing) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downTime = event.downTime
                downX = event.x
                downY = event.y
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        val handled = if (touch.target == NativeWidgetTouchTarget.Editing || touch.target == NativeWidgetTouchTarget.Cancelled && event.actionMasked != MotionEvent.ACTION_CANCEL) true else super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) touch.cancel()
        return handled
    }

    private fun cancelChild() {
        val cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, downX, downY, 0)
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hold)
        touch.cancel()
        parent?.requestDisallowInterceptTouchEvent(false)
        super.onDetachedFromWindow()
    }
}
