package dev.omalauncher.system.devicecontrol.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.DeviceActionKind
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.OverlayPhase
import kotlin.math.roundToInt

enum class OrbSubtitleTone {
    Active,
    Attention,
    Paused,
}

data class OrbSubtitleSnapshot(
    val text: String,
    val tone: OrbSubtitleTone,
    val holdUntilMs: Long = 0L,
)

object DeviceActionFormatter {
    fun format(
        context: Context,
        state: DeviceSessionUiState,
    ): String {
        val approval = state.pendingApproval
        if (approval != null) {
            return context.getString(R.string.device_control_confirm_action, approval.label)
        }
        if (state.pendingQuestion != null) {
            return state.pendingQuestion.question.ifBlank { context.getString(R.string.device_control_notif_needs_reply) }
        }
        if (state.heldForChat) {
            return state.heldQuestion.trim().ifEmpty { context.getString(R.string.device_control_notif_waiting_chat) }
        }
        if (state.paused || state.phase == OverlayPhase.Manual) {
            return context.getString(R.string.device_control_paused_short)
        }
        return formatActionOnly(
            context = context,
            kind = state.actionKind,
            target = state.actionTarget,
            screenContext = state.screenContext,
            appLabel = state.currentAppLabel,
        )
    }

    fun formatActionOnly(
        context: Context,
        kind: DeviceActionKind,
        target: String,
        screenContext: String = "",
        appLabel: String = "",
    ): String {
        val cleanTarget = target.trim()
        return when (kind) {
            DeviceActionKind.Starting -> context.getString(R.string.device_control_action_starting)
            DeviceActionKind.Opening ->
                if (cleanTarget.isNotEmpty()) {
                    context.getString(R.string.device_control_action_opening, cleanTarget)
                } else {
                    context.getString(R.string.device_control_action_starting)
                }
            DeviceActionKind.Observing -> {
                val contextLabel = screenContext.trim().ifEmpty { appLabel.trim() }
                if (contextLabel.isNotEmpty()) {
                    context.getString(R.string.device_control_action_observing_context, contextLabel)
                } else {
                    context.getString(R.string.device_control_action_observing)
                }
            }
            DeviceActionKind.Tapping ->
                if (cleanTarget.isNotEmpty()) {
                    context.getString(R.string.device_control_action_tapping, cleanTarget)
                } else {
                    context.getString(R.string.device_control_action_tapping_generic)
                }
            DeviceActionKind.Typing ->
                if (cleanTarget.isNotEmpty()) {
                    context.getString(R.string.device_control_action_typing_value, cleanTarget)
                } else {
                    context.getString(R.string.device_control_action_typing)
                }
            DeviceActionKind.Swiping ->
                when (cleanTarget.lowercase()) {
                    "down" -> context.getString(R.string.device_control_action_swiping_down)
                    "up" -> context.getString(R.string.device_control_action_swiping_up)
                    "left" -> context.getString(R.string.device_control_action_swiping_left)
                    "right" -> context.getString(R.string.device_control_action_swiping_right)
                    else -> context.getString(R.string.device_control_action_swiping)
                }
            DeviceActionKind.KeyPress ->
                when (cleanTarget.lowercase()) {
                    "back" -> context.getString(R.string.device_control_action_key_back)
                    "home" -> context.getString(R.string.device_control_action_key_home)
                    "enter" -> context.getString(R.string.device_control_action_key_enter)
                    "recents" -> context.getString(R.string.device_control_action_key_recents)
                    "hide_keyboard" -> context.getString(R.string.device_control_action_key_hide_keyboard)
                    else -> context.getString(R.string.device_control_action_key)
                }
        }
    }

    fun toneFor(state: DeviceSessionUiState): OrbSubtitleTone =
        when {
            state.pendingApproval != null || state.pendingQuestion != null || state.heldForChat -> OrbSubtitleTone.Attention
            state.paused || state.phase == OverlayPhase.Manual -> OrbSubtitleTone.Paused
            else -> OrbSubtitleTone.Active
        }
}

class OrbSubtitlePolicy(
    private val holdDurationMs: Long = CONCRETE_ACTION_HOLD_MS,
) {
    private var lastSessionId: String = ""
    private var lastConcreteText: String = ""
    private var lastConcreteExpiresAtMs: Long = 0L

    fun reset() {
        lastSessionId = ""
        lastConcreteText = ""
        lastConcreteExpiresAtMs = 0L
    }

    fun resolve(
        state: DeviceSessionUiState,
        formattedText: String,
        nowMs: Long,
    ): OrbSubtitleSnapshot {
        val tone = DeviceActionFormatter.toneFor(state)
        if (state.sessionId != lastSessionId) {
            lastSessionId = state.sessionId
            lastConcreteText = ""
            lastConcreteExpiresAtMs = 0L
        }
        val urgentOrPaused =
            state.pendingApproval != null ||
                state.pendingQuestion != null ||
                state.heldForChat ||
                state.paused ||
                state.phase == OverlayPhase.Manual
        if (urgentOrPaused) {
            lastConcreteText = ""
            lastConcreteExpiresAtMs = 0L
            return OrbSubtitleSnapshot(text = formattedText, tone = tone)
        }
        val isConcreteAction =
            state.actionKind != DeviceActionKind.Observing &&
                state.actionKind != DeviceActionKind.Starting
        if (isConcreteAction && formattedText.isNotBlank()) {
            lastConcreteText = formattedText
            lastConcreteExpiresAtMs = nowMs + holdDurationMs
            return OrbSubtitleSnapshot(text = formattedText, tone = tone, holdUntilMs = lastConcreteExpiresAtMs)
        }
        if (state.actionKind == DeviceActionKind.Observing &&
            lastConcreteText.isNotBlank() &&
            nowMs < lastConcreteExpiresAtMs
        ) {
            return OrbSubtitleSnapshot(
                text = lastConcreteText,
                tone = tone,
                holdUntilMs = lastConcreteExpiresAtMs,
            )
        }
        if (nowMs >= lastConcreteExpiresAtMs) {
            lastConcreteText = ""
            lastConcreteExpiresAtMs = 0L
        }
        return OrbSubtitleSnapshot(text = formattedText, tone = tone)
    }

    companion object {
        const val CONCRETE_ACTION_HOLD_MS = 1_200L
    }
}

@SuppressLint("ViewConstructor")
class OrbSubtitleView(
    context: Context,
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val dotView: View
    private val textView: TextView
    private val bgRect = RectF()
    private val fillPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(226, 13, 17, 29)
        }
    private val borderPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.1f * density
            color = Color.argb(64, 148, 196, 255)
        }
    private val dotPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.rgb(96, 165, 250)
        }

    private var currentText = ""
    private var currentTone = OrbSubtitleTone.Active
    private var shown = false
    private var dockLeft = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val hPad = (11f * density).roundToInt()
        val vPad = (7f * density).roundToInt()
        setPadding(hPad, vPad, hPad, vPad)
        alpha = 0f

        dotView =
            object : View(context) {
                override fun onDraw(canvas: Canvas) {
                    val r = (width.coerceAtMost(height) * 0.5f)
                    canvas.drawCircle(width * 0.5f, height * 0.5f, r, dotPaint)
                }
            }
        val dotSize = (6.5f * density).roundToInt()
        addView(
            dotView,
            LayoutParams(dotSize, dotSize).apply {
                marginEnd = (7f * density).roundToInt()
            },
        )

        textView =
            TextView(context).apply {
                setTextColor(Color.rgb(236, 243, 255))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = (MAX_TEXT_WIDTH_DP * density).roundToInt()
                includeFontPadding = false
                setLineSpacing(1.5f * density, 1f)
            }
        addView(textView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    fun setDockLeft(left: Boolean) {
        dockLeft = left
    }

    fun updateContent(
        text: String,
        tone: OrbSubtitleTone,
    ): Boolean {
        val trimmed = text.trim()
        val changed = trimmed != currentText || tone != currentTone
        if (!changed) return false
        val hadText = currentText.isNotEmpty()
        currentText = trimmed
        currentTone = tone
        applyTone(tone)
        textView.text = trimmed
        if (shown && hadText && trimmed.isNotEmpty()) {
            val shift = (if (dockLeft) -5f else 5f) * density
            textView.animate().cancel()
            textView.alpha = 0.45f
            textView.translationX = shift
            textView.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(140L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
        invalidate()
        return true
    }

    fun setPillVisible(
        visible: Boolean,
        immediate: Boolean = false,
    ) {
        val wantVisible = visible && currentText.isNotEmpty()
        if (shown == wantVisible && !immediate) return
        shown = wantVisible
        animate().cancel()
        val hiddenShift = (if (dockLeft) -8f else 8f) * density
        if (immediate) {
            alpha = if (wantVisible) 1f else 0f
            translationX = if (wantVisible) 0f else hiddenShift
            visibility = if (wantVisible) View.VISIBLE else View.INVISIBLE
            return
        }
        if (wantVisible) {
            visibility = View.VISIBLE
            if (alpha < 0.05f) {
                translationX = hiddenShift
            }
            animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(150L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            animate()
                .alpha(0f)
                .translationX(hiddenShift)
                .setDuration(115L)
                .withEndAction {
                    if (!shown) {
                        visibility = View.INVISIBLE
                    }
                }
                .start()
        }
    }

    fun stopImmediately() {
        animate().cancel()
        textView.animate().cancel()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val inset = borderPaint.strokeWidth * 0.5f
        bgRect.set(inset, inset, width - inset, height - inset)
        val radius = (15f * density).coerceAtMost(bgRect.height() * 0.5f)
        canvas.drawRoundRect(bgRect, radius, radius, fillPaint)
        canvas.drawRoundRect(bgRect, radius, radius, borderPaint)
    }

    private fun applyTone(tone: OrbSubtitleTone) {
        when (tone) {
            OrbSubtitleTone.Active -> {
                dotPaint.color = Color.rgb(96, 165, 250)
                borderPaint.color = Color.argb(66, 125, 185, 255)
                textView.setTextColor(Color.rgb(236, 243, 255))
            }
            OrbSubtitleTone.Attention -> {
                dotPaint.color = Color.rgb(245, 158, 11)
                borderPaint.color = Color.argb(128, 245, 158, 11)
                textView.setTextColor(Color.rgb(254, 243, 199))
            }
            OrbSubtitleTone.Paused -> {
                dotPaint.color = Color.rgb(34, 197, 94)
                borderPaint.color = Color.argb(98, 34, 197, 94)
                textView.setTextColor(Color.rgb(220, 252, 231))
            }
        }
        dotView.invalidate()
    }

    companion object {
        private const val MAX_TEXT_WIDTH_DP = 186f
    }
}
