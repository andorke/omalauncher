package dev.omalauncher.system.devicecontrol

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.ui.ScreenGoosePanel
import dev.omalauncher.digitalassistant.vis.VisComposeHost
import dev.omalauncher.system.PhoneControlService
import dev.omalauncher.voice.voiceUnlocked
import kotlinx.coroutines.awaitCancellation

internal suspend fun showScreenGooseWindow(
    service: PhoneControlService,
    control: DeviceControlHost,
    state: AssistantOverlayState,
) {
    if (!service.voiceUnlocked()) return
    val wm = service.getSystemService(WindowManager::class.java) ?: return
    val content = VisComposeHost(service)
    val right = state.lastSideEdge == DockEdge.Right
    val expanded = mutableStateOf(false)
    val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or if (right) Gravity.RIGHT else Gravity.LEFT
        val metrics = service.resources.displayMetrics
        y = (metrics.heightPixels * state.dockYFraction - 45 * metrics.density).toInt().coerceAtLeast(0)
        title = "Omalauncher.ScreenGoose"
    }
    val view = content.createView {
        val config = LocalConfiguration.current
        ScreenGoosePanel(
            control, right, expanded.value, { expanded.value = !expanded.value },
            minOf(360.dp, config.screenWidthDp.dp), config.screenHeightDp.dp,
        )
    }
    view.setOnTouchListener { _, event ->
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) expanded.value = false
        false
    }
    try {
        try {
            wm.addView(view, params)
        } catch (error: RuntimeException) {
            android.util.Log.w("ScreenGoose", "Cannot attach screen controls", error)
            return
        }
        content.onShow()
        awaitCancellation()
    } finally {
        runCatching { wm.removeViewImmediate(view) }
        content.onDestroy()
    }
}
