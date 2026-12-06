package dev.omalauncher.appwidgets

import kotlin.math.abs

internal enum class NativeWidgetTouchTarget { Undecided, Widget, Pages, Editing, Cancelled }

internal class NativeWidgetTouch(private val slop: Float) {
    var target = NativeWidgetTouchTarget.Cancelled
        private set
    private var downX = 0f
    private var downY = 0f

    fun down(x: Float, y: Float) {
        downX = x
        downY = y
        target = NativeWidgetTouchTarget.Undecided
    }

    fun move(x: Float, y: Float) {
        if (target != NativeWidgetTouchTarget.Undecided) return
        val dx = abs(x - downX)
        val dy = abs(y - downY)
        if (dx > slop || dy > slop) target = if (dx > dy) NativeWidgetTouchTarget.Pages else NativeWidgetTouchTarget.Widget
    }

    fun hold(): Boolean {
        if (target != NativeWidgetTouchTarget.Undecided) return false
        target = NativeWidgetTouchTarget.Editing
        return true
    }

    fun cancel() { target = NativeWidgetTouchTarget.Cancelled }
}
