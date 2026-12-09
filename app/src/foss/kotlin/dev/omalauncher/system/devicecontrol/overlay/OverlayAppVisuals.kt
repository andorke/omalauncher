package dev.omalauncher.system.devicecontrol.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.DeviceActionKind
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import java.util.LinkedHashMap

internal object OverlayAppVisuals {
    private const val MAX_ENTRIES = 24
    private val cacheLock = Any()
    private val iconCache =
        object : LinkedHashMap<String, Bitmap>(MAX_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > MAX_ENTRIES
        }
    private var fallbackBitmap: Bitmap? = null

    fun appSquircleBitmap(
        context: Context,
        packageName: String,
        sizePx: Int,
    ): Bitmap {
        val safeSize = sizePx.coerceIn(24, 192)
        val pkg = packageName.trim()
        if (pkg.isEmpty()) {
            return fallbackSquircle(safeSize)
        }
        val key = "$pkg@$safeSize"
        synchronized(cacheLock) {
            iconCache[key]?.takeIf { !it.isRecycled }?.let { return it }
        }
        val rendered =
            runCatching {
                val drawable = context.packageManager.getApplicationIcon(pkg)
                val out = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                val radius = safeSize * 0.28f
                val clip = Path().apply { addRoundRect(RectF(0f, 0f, safeSize.toFloat(), safeSize.toFloat()), radius, radius, Path.Direction.CW) }
                canvas.save()
                canvas.clipPath(clip)
                drawable.setBounds(0, 0, safeSize, safeSize)
                drawable.draw(canvas)
                canvas.restore()
                out
            }.getOrNull() ?: return fallbackSquircle(safeSize)
        synchronized(cacheLock) {
            iconCache[key] = rendered
        }
        return rendered
    }

    private fun fallbackSquircle(sizePx: Int): Bitmap {
        synchronized(cacheLock) {
            val cached = fallbackBitmap
            if (cached != null && !cached.isRecycled && cached.width == sizePx) {
                return cached
            }
        }
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val s = sizePx.toFloat()
        val rect = RectF(0f, 0f, s, s)
        val bgPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    LinearGradient(
                        0f,
                        0f,
                        s,
                        s,
                        intArrayOf(0xFF4D8EFF.toInt(), 0xFF7C5CFF.toInt(), 0xFF22D3EE.toInt()),
                        floatArrayOf(0f, 0.52f, 1f),
                        Shader.TileMode.CLAMP,
                    )
            }
        canvas.drawRoundRect(rect, s * 0.28f, s * 0.28f, bgPaint)

        val cx = s * 0.5f
        val cy = s * 0.5f
        val r = s * 0.28f
        val inner = r * 0.26f
        val star =
            Path().apply {
                moveTo(cx, cy - r)
                quadTo(cx + inner, cy - inner, cx + r, cy)
                quadTo(cx + inner, cy + inner, cx, cy + r)
                quadTo(cx - inner, cy + inner, cx - r, cy)
                quadTo(cx - inner, cy - inner, cx, cy - r)
                close()
            }
        val starPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
        canvas.drawPath(star, starPaint)
        synchronized(cacheLock) {
            fallbackBitmap = out
        }
        return out
    }

    fun formatActionLine(
        context: Context,
        state: DeviceSessionUiState,
    ): String {
        if (state.pendingApproval != null) {
            val app = state.currentAppLabel.trim().ifEmpty { state.pendingApproval.appPackage }
            return if (app.isNotEmpty()) {
                context.getString(R.string.device_control_confirm_action_in_app, app, state.pendingApproval.label)
            } else {
                context.getString(R.string.device_control_confirm_action, state.pendingApproval.label)
            }
        }
        if (state.pendingQuestion != null) {
            return state.pendingQuestion.question.ifBlank { context.getString(R.string.device_control_notif_needs_reply) }
        }
        if (state.heldForChat) {
            return state.heldQuestion.ifBlank { context.getString(R.string.device_control_notif_waiting_chat) }
        }
        if (state.paused) {
            return context.getString(R.string.device_control_notif_paused)
        }
        return when (state.actionKind) {
            DeviceActionKind.Starting -> context.getString(R.string.device_control_action_starting)
            DeviceActionKind.Opening ->
                if (state.actionTarget.isNotBlank()) {
                    context.getString(R.string.device_control_action_opening, state.actionTarget)
                } else {
                    context.getString(R.string.device_control_action_starting)
                }
            DeviceActionKind.Observing -> context.getString(R.string.device_control_action_observing)
            DeviceActionKind.Tapping ->
                if (state.actionTarget.isNotBlank()) {
                    context.getString(R.string.device_control_action_tapping, state.actionTarget)
                } else {
                    context.getString(R.string.device_control_action_tapping_generic)
                }
            DeviceActionKind.Typing -> context.getString(R.string.device_control_action_typing)
            DeviceActionKind.Swiping -> context.getString(R.string.device_control_action_swiping)
            DeviceActionKind.KeyPress -> context.getString(R.string.device_control_action_key)
        }
    }

    fun formatSubLine(
        context: Context,
        state: DeviceSessionUiState,
    ): String {
        val stepPart = context.getString(R.string.device_control_step_of, state.step, state.maxSteps)
        val app = state.currentAppLabel.trim()
        return if (app.isNotEmpty()) {
            context.getString(R.string.device_control_confirm_action_in_app, app, stepPart)
        } else if (state.heldForChat) {
            context.getString(R.string.device_control_notif_waiting_chat_desc)
        } else {
            context.getString(R.string.device_control_notif_title, state.step)
        }
    }
}
