package dev.omalauncher.ui.home

import android.graphics.Insets
import android.os.Build
import android.os.CancellationSignal
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsAnimationControlListener
import android.view.WindowInsetsAnimationController
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

internal class DrawerIme(private val view: View) {
    private class Drag(val start: Float, val travel: Float) {
        val signal = CancellationSignal()
        var control: WindowInsetsAnimationController? = null
        var initialBottom = 0
        var offset = 0f
    }

    private var drag: Drag? = null
    val linked get() = drag != null
    var viewportBottom by mutableIntStateOf(-1)
        private set

    fun begin(progress: Float, travel: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || drag != null) return
        val type = WindowInsets.Type.ime()
        val insets = view.rootWindowInsets ?: return
        val controller = view.windowInsetsController ?: return
        val bottom = insets.getInsets(type).bottom
        if (!insets.isVisible(type) || bottom <= 0) return

        val request = Drag(progress, travel)
        drag = request
        viewportBottom = bottom
        controller.controlWindowInsetsAnimation(type, -1L, null, request.signal, object : WindowInsetsAnimationControlListener {
            override fun onReady(controller: WindowInsetsAnimationController, types: Int) {
                if (drag !== request) return
                request.initialBottom = controller.currentInsets.bottom
                request.control = controller
                apply(request)
            }

            override fun onFinished(controller: WindowInsetsAnimationController) = unlink(request)

            override fun onCancelled(controller: WindowInsetsAnimationController?) = unlink(request)
        })
    }

    fun follow(progress: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val request = drag ?: return
        request.offset = (request.start - progress) * request.travel
        apply(request)
    }

    fun finish(shown: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val request = drag ?: return
        unlink(request)
        val control = request.control
        if (control?.isReady == true) control.finish(shown) else request.signal.cancel()
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun apply(request: Drag) {
        val control = request.control?.takeIf { it.isReady } ?: return
        val hidden = control.hiddenStateInsets.bottom
        val shown = control.shownStateInsets.bottom
        if (shown <= hidden) return
        val current = control.currentInsets
        val bottom = drawerImeBottom(request.initialBottom, request.offset, hidden, shown)
        if (bottom == current.bottom) return
        control.setInsetsAndAlpha(Insets.of(current.left, current.top, current.right, bottom), 1f, (bottom - hidden).toFloat() / (shown - hidden))
    }

    private fun unlink(request: Drag) {
        if (drag !== request) return
        drag = null
        viewportBottom = -1
    }
}

internal fun drawerImeBottom(start: Int, travel: Float, hidden: Int, shown: Int): Int =
    (start - travel.roundToInt()).coerceIn(hidden, shown)
