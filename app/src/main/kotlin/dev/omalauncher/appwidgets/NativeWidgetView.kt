package dev.omalauncher.appwidgets

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.AbsListView

class NativeWidgetView(val hostContext: Context) : AppWidgetHostView(NativeWidgetContext(hostContext)) {
    var onEdit: (() -> Unit)? = null
    var editing = false
        set(value) {
            if (value && !field) cancelGesture()
            field = value
        }
    var reportedSize: Pair<Int, Int>? = null
    private val touch = NativeWidgetTouch(ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var refreshRowsOnShow = false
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
        if (editing || event.actionMasked != MotionEvent.ACTION_MOVE || touch.target != NativeWidgetTouchTarget.Undecided) return
        touch.move(event.rawX, event.rawY)
        when (touch.target) {
            NativeWidgetTouchTarget.Pages -> cancelGesture()
            NativeWidgetTouchTarget.Widget -> {
                removeCallbacks(hold)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            else -> Unit
        }
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        super.requestDisallowInterceptTouchEvent(disallowIntercept && touch.target == NativeWidgetTouchTarget.Widget)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (editing) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelGesture()
                touch.down(event.rawX, event.rawY)
                downTime = event.downTime
                downX = event.x
                downY = event.y
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> observeTouch(event)
            MotionEvent.ACTION_POINTER_DOWN -> cancelGesture()
        }
        if (touch.target != NativeWidgetTouchTarget.Cancelled && touch.target != NativeWidgetTouchTarget.Editing) {
            super.dispatchTouchEvent(event)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) finishGesture()
        return true
    }

    private fun cancelGesture() {
        if (touch.target == NativeWidgetTouchTarget.Cancelled) return
        if (touch.target != NativeWidgetTouchTarget.Editing) cancelChild()
        finishGesture()
    }

    private fun finishGesture() {
        removeCallbacks(hold)
        touch.cancel()
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun cancelChild() {
        val cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, downX, downY, 0)
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) {
            refreshRowsOnShow = true
            cancelGesture()
        } else if (refreshRowsOnShow) {
            refreshRowsOnShow = false
            rebindRows()
        }
    }

    private fun ViewGroup.rebindRows() {
        for (index in 0 until childCount) {
            when (val child = getChildAt(index)) {
                is AbsListView -> if (child.childCount > 0) child.invalidateViews()
                is ViewGroup -> child.rebindRows()
            }
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) cancelGesture()
    }

    override fun onDetachedFromWindow() {
        refreshRowsOnShow = true
        cancelGesture()
        super.onDetachedFromWindow()
    }
}
