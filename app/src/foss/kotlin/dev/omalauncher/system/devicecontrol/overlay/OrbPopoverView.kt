package dev.omalauncher.system.devicecontrol.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.ApprovalOutcome
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.OverlayPhase
import dev.omalauncher.system.devicecontrol.VdCoordinateMapper
import dev.omalauncher.system.devicecontrol.virtualscreen.DisplaySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@SuppressLint("ViewConstructor")
class OrbPopoverView(
    context: Context,
    private val onOpenViewer: () -> Unit,
    private val onPause: () -> Unit,
    private val onResume: () -> Unit,
    private val onHandOff: () -> Unit,
    private val onOpenChat: () -> Unit,
    private val onApprove: (ApprovalOutcome) -> Unit,
    private val onStop: () -> Unit,
    private val onDismissOutside: () -> Unit,
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoCollapseRunnable = Runnable { onDismissOutside() }

    private val cardRoot: LinearLayout
    private val cardBg: GradientDrawable
    private val previewContainer: FrameLayout
    private val previewFrameBg: GradientDrawable
    private val previewImage: ImageView
    private val previewIndicator: ActionIndicatorView
    private val previewPlaceholder: TextView
    private val appIconView: ImageView
    private val actionLineView: TextView
    private val subLineView: TextView
    private val progressBarView: GradientProgressBarView
    private val primaryButton: LinearLayout
    private val primaryButtonBg: GradientDrawable
    private val primaryButtonIcon: ImageView
    private val primaryButtonLabel: TextView
    private val handOffButton: ImageView
    private val stopButton: ImageView

    private var frameJob: Job? = null
    private var lastFrameRenderedMs = 0L
    private var frameW = 0
    private var frameH = 0
    private var lastTapSeq = -1
    private var lastSwipeSeq = -1
    private var latestState = DeviceSessionUiState()

    init {
        val pad = (11f * density).roundToInt()
        cardBg =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f * density
                setColor(Color.argb(242, 13, 16, 26))
                setStroke((1.1f * density).roundToInt().coerceAtLeast(1), Color.argb(46, 255, 255, 255))
            }
        cardRoot =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                elevation = 16f * density
                background = cardBg
            }

        previewFrameBg =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(Color.rgb(9, 12, 20))
                setStroke((1.5f * density).roundToInt().coerceAtLeast(1), Color.argb(150, 77, 142, 255))
            }
        previewContainer =
            FrameLayout(context).apply {
                background = previewFrameBg
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                setOnClickListener {
                    cancelAutoCollapse()
                    onOpenViewer()
                }
            }

        previewImage =
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
        previewContainer.addView(previewImage, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        previewPlaceholder =
            TextView(context).apply {
                text = context.getString(R.string.device_control_waiting_frame)
                setTextColor(Color.rgb(165, 178, 202))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                gravity = Gravity.CENTER
                val phPad = (10f * density).roundToInt()
                setPadding(phPad, phPad, phPad, phPad)
            }
        previewContainer.addView(previewPlaceholder, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        previewIndicator = ActionIndicatorView(context)
        previewContainer.addView(previewIndicator, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val expandPill =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val pH = (8f * density).roundToInt()
                val pV = (4f * density).roundToInt()
                setPadding(pH, pV, pH, pV)
                background =
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 999f
                        setColor(Color.argb(214, 10, 13, 22))
                        setStroke((1f * density).roundToInt().coerceAtLeast(1), Color.argb(54, 255, 255, 255))
                    }
            }
        val expandIcon =
            ImageView(context).apply {
                setImageResource(R.drawable.ic_vd_expand)
                setColorFilter(Color.WHITE)
            }
        val expandIconPx = (11f * density).roundToInt()
        expandPill.addView(
            expandIcon,
            LinearLayout.LayoutParams(expandIconPx, expandIconPx).apply {
                marginEnd = (4f * density).roundToInt()
            },
        )
        val expandLabel =
            TextView(context).apply {
                text = context.getString(R.string.device_control_bubble_fullscreen)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1
            }
        expandPill.addView(expandLabel)
        previewContainer.addView(
            expandPill,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.END
                val m = (7f * density).roundToInt()
                setMargins(m, m, m, m)
            },
        )

        cardRoot.addView(
            previewContainer,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, (176f * density).roundToInt()).apply {
                bottomMargin = (9f * density).roundToInt()
            },
        )

        val metaRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        val appIconPx = (26f * density).roundToInt()
        appIconView = ImageView(context)
        metaRow.addView(
            appIconView,
            LinearLayout.LayoutParams(appIconPx, appIconPx).apply {
                marginEnd = (8f * density).roundToInt()
            },
        )
        val textCol =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
        actionLineView =
            TextView(context).apply {
                setTextColor(Color.rgb(242, 245, 252))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
        subLineView =
            TextView(context).apply {
                setTextColor(Color.rgb(148, 163, 184))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        textCol.addView(actionLineView)
        textCol.addView(subLineView)
        metaRow.addView(textCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        cardRoot.addView(
            metaRow,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8f * density).roundToInt()
            },
        )

        progressBarView = GradientProgressBarView(context)
        cardRoot.addView(
            progressBarView,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, (3.5f * density).roundToInt().coerceAtLeast(3)).apply {
                bottomMargin = (10f * density).roundToInt()
            },
        )

        val btnRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        val btnHeight = (36f * density).roundToInt()
        primaryButtonBg =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(Color.rgb(77, 142, 255))
            }
        primaryButton =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                val pH = (10f * density).roundToInt()
                setPadding(pH, 0, pH, 0)
                background = primaryButtonBg
                setOnClickListener {
                    scheduleAutoCollapse()
                    handlePrimaryClick()
                }
            }
        val iconPx = (14f * density).roundToInt()
        primaryButtonIcon = ImageView(context)
        primaryButton.addView(
            primaryButtonIcon,
            LinearLayout.LayoutParams(iconPx, iconPx).apply {
                marginEnd = (5f * density).roundToInt()
            },
        )
        primaryButtonLabel =
            TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        primaryButton.addView(primaryButtonLabel)
        btnRow.addView(
            primaryButton,
            LinearLayout.LayoutParams(0, btnHeight, 1f).apply {
                marginEnd = (6f * density).roundToInt()
            },
        )

        handOffButton =
            buildIconButton(
                drawableRes = R.drawable.ic_vd_handoff,
                descRes = R.string.device_control_on_screen,
                fill = Color.argb(26, 255, 255, 255),
                stroke = Color.argb(44, 255, 255, 255),
                tint = Color.rgb(226, 232, 240),
            ) {
                cancelAutoCollapse()
                onHandOff()
            }
        btnRow.addView(
            handOffButton,
            LinearLayout.LayoutParams(btnHeight, btnHeight).apply {
                marginEnd = (6f * density).roundToInt()
            },
        )

        stopButton =
            buildIconButton(
                drawableRes = R.drawable.ic_vd_stop,
                descRes = R.string.device_control_stop,
                fill = Color.argb(48, 239, 68, 68),
                stroke = Color.argb(115, 239, 68, 68),
                tint = Color.rgb(252, 165, 165),
            ) {
                cancelAutoCollapse()
                onStop()
            }
        btnRow.addView(stopButton, LinearLayout.LayoutParams(btnHeight, btnHeight))
        cardRoot.addView(btnRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val cardWidth = (228f * density).roundToInt()
        addView(cardRoot, LayoutParams(cardWidth, LayoutParams.WRAP_CONTENT))
    }

    fun bindFrames(
        scope: CoroutineScope,
        framesFlow: StateFlow<Bitmap?>?,
    ) {
        frameJob?.cancel()
        frameJob = null
        if (framesFlow == null) return
        frameJob =
            scope.launch(Dispatchers.Main.immediate) {
                framesFlow.collect { bmp ->
                    if (!isAttachedToWindow) return@collect
                    val now = SystemClock.uptimeMillis()
                    if (bmp != null && !bmp.isRecycled && now - lastFrameRenderedMs >= FRAME_THROTTLE_MS) {
                        lastFrameRenderedMs = now
                        frameW = bmp.width
                        frameH = bmp.height
                        previewImage.setImageBitmap(bmp)
                        previewPlaceholder.visibility = GONE
                    }
                }
            }
    }

    fun render(
        state: DeviceSessionUiState,
        displaySpec: DisplaySpec?,
    ) {
        latestState = state
        val isVirtual = state.mode == DisplayMode.Virtual
        previewContainer.visibility = if (isVirtual) VISIBLE else GONE
        handOffButton.visibility = if (isVirtual) VISIBLE else GONE

        val isAmber = state.heldForChat || state.pendingApproval != null || state.pendingQuestion != null
        val isPaused = state.paused || state.phase == OverlayPhase.Manual
        val borderColor =
            when {
                isAmber -> Color.argb(185, 245, 158, 11)
                isPaused -> Color.argb(165, 34, 197, 94)
                else -> Color.argb(150, 77, 142, 255)
            }
        previewFrameBg.setStroke((1.5f * density).roundToInt().coerceAtLeast(1), borderColor)
        cardBg.setStroke(
            (1.1f * density).roundToInt().coerceAtLeast(1),
            if (isAmber) Color.argb(120, 245, 158, 11) else Color.argb(46, 255, 255, 255),
        )

        val iconPx = (26f * density).roundToInt()
        appIconView.setImageBitmap(OverlayAppVisuals.appSquircleBitmap(context, state.currentPackage, iconPx))
        actionLineView.text = OverlayAppVisuals.formatActionLine(context, state)
        subLineView.text = OverlayAppVisuals.formatSubLine(context, state)

        val safeMax = state.maxSteps.coerceAtLeast(1)
        val fraction = (state.step.toFloat() / safeMax.toFloat()).coerceIn(0.08f, 1f)
        progressBarView.update(
            fraction = fraction,
            tone =
                when {
                    isAmber -> GradientProgressBarView.Tone.Amber
                    isPaused -> GradientProgressBarView.Tone.Green
                    else -> GradientProgressBarView.Tone.Aurora
                },
        )

        when {
            state.pendingApproval != null -> {
                primaryButtonBg.setColor(Color.rgb(245, 158, 11))
                primaryButtonIcon.setImageResource(R.drawable.ic_vd_check)
                primaryButtonIcon.setColorFilter(Color.rgb(28, 16, 2))
                primaryButtonLabel.setTextColor(Color.rgb(28, 16, 2))
                primaryButtonLabel.text = context.getString(R.string.device_control_allow)
            }
            state.heldForChat -> {
                primaryButtonBg.setColor(Color.rgb(245, 158, 11))
                primaryButtonIcon.setImageResource(R.drawable.ic_vd_chat)
                primaryButtonIcon.setColorFilter(Color.rgb(28, 16, 2))
                primaryButtonLabel.setTextColor(Color.rgb(28, 16, 2))
                primaryButtonLabel.text = context.getString(R.string.device_control_notif_open_chat)
            }
            isPaused -> {
                primaryButtonBg.setColor(Color.rgb(34, 197, 94))
                primaryButtonIcon.setImageResource(R.drawable.ic_vd_play)
                primaryButtonIcon.setColorFilter(Color.rgb(4, 34, 17))
                primaryButtonLabel.setTextColor(Color.rgb(4, 34, 17))
                primaryButtonLabel.text = context.getString(R.string.device_control_resume)
            }
            else -> {
                primaryButtonBg.setColor(Color.rgb(77, 142, 255))
                primaryButtonIcon.setImageResource(R.drawable.ic_vd_pause)
                primaryButtonIcon.setColorFilter(Color.rgb(5, 17, 38))
                primaryButtonLabel.setTextColor(Color.rgb(5, 17, 38))
                primaryButtonLabel.text = context.getString(R.string.device_control_pause)
            }
        }

        if (isVirtual && previewContainer.width > 0 && previewContainer.height > 0) {
            val dw = frameW.takeIf { it > 0 } ?: displaySpec?.width ?: 1080
            val dh = frameH.takeIf { it > 0 } ?: displaySpec?.height ?: 2400
            val tap = state.lastTap
            if (tap != null && tap.seq != lastTapSeq) {
                lastTapSeq = tap.seq
                VdCoordinateMapper.toViewFitted(
                    displayX = tap.x.toFloat(),
                    displayY = tap.y.toFloat(),
                    viewW = previewContainer.width,
                    viewH = previewContainer.height,
                    displayW = dw,
                    displayH = dh,
                )?.let { (vx, vy) ->
                    previewIndicator.showTap(vx, vy, "", tap.isTyping)
                }
            }
            val swipe = state.lastSwipe
            if (swipe != null && swipe.seq != lastSwipeSeq) {
                lastSwipeSeq = swipe.seq
                val p1 =
                    VdCoordinateMapper.toViewFitted(
                        swipe.x1.toFloat(),
                        swipe.y1.toFloat(),
                        previewContainer.width,
                        previewContainer.height,
                        dw,
                        dh,
                    )
                val p2 =
                    VdCoordinateMapper.toViewFitted(
                        swipe.x2.toFloat(),
                        swipe.y2.toFloat(),
                        previewContainer.width,
                        previewContainer.height,
                        dw,
                        dh,
                    )
                if (p1 != null && p2 != null) {
                    previewIndicator.showSwipe(p1.first, p1.second, p2.first, p2.second)
                }
            }
        }
    }

    fun scheduleAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        mainHandler.postDelayed(autoCollapseRunnable, AUTO_COLLAPSE_MS)
    }

    fun cancelAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
    }

    fun release() {
        cancelAutoCollapse()
        frameJob?.cancel()
        frameJob = null
        previewIndicator.clear()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onDismissOutside()
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scheduleAutoCollapse()
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    private fun handlePrimaryClick() {
        val state = latestState
        when {
            state.pendingApproval != null -> onApprove(ApprovalOutcome.Allow)
            state.heldForChat -> {
                cancelAutoCollapse()
                onOpenChat()
            }
            state.paused || state.phase == OverlayPhase.Manual -> onResume()
            else -> onPause()
        }
    }

    private fun buildIconButton(
        drawableRes: Int,
        descRes: Int,
        fill: Int,
        stroke: Int,
        tint: Int,
        onClick: () -> Unit,
    ): ImageView {
        val pad = (9f * density).roundToInt()
        return ImageView(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, drawableRes)?.mutate())
            setColorFilter(tint)
            contentDescription = context.getString(descRes)
            setPadding(pad, pad, pad, pad)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 12f * density
                    setColor(fill)
                    setStroke((1f * density).roundToInt().coerceAtLeast(1), stroke)
                }
            setOnClickListener { onClick() }
        }
    }

    companion object {
        private const val FRAME_THROTTLE_MS = 85L
        private const val AUTO_COLLAPSE_MS = 9_000L
    }
}

private class GradientProgressBarView(
    context: Context,
) : View(context) {
    enum class Tone {
        Aurora,
        Amber,
        Green,
    }

    private var fraction = 0.2f
    private var tone = Tone.Aurora
    private val trackPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(28, 255, 255, 255)
        }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clipPath = Path()
    private var shaderW = 0
    private var shaderTone: Tone? = null

    fun update(
        fraction: Float,
        tone: Tone,
    ) {
        val clamped = fraction.coerceIn(0.05f, 1f)
        if (this.fraction == clamped && this.tone == tone) return
        this.fraction = clamped
        this.tone = tone
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h * 0.5f
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, trackPaint)

        if (shaderW != width || shaderTone != tone) {
            shaderW = width
            shaderTone = tone
            val colors =
                when (tone) {
                    Tone.Aurora -> intArrayOf(0xFF4D8EFF.toInt(), 0xFF22D3EE.toInt(), 0xFFA855F7.toInt())
                    Tone.Amber -> intArrayOf(0xFFD97706.toInt(), 0xFFF59E0B.toInt(), 0xFFFBBF24.toInt())
                    Tone.Green -> intArrayOf(0xFF16A34A.toInt(), 0xFF22C55E.toInt(), 0xFF4ADE80.toInt())
                }
            fillPaint.shader = LinearGradient(0f, 0f, w, 0f, colors, null, Shader.TileMode.CLAMP)
        }
        val fillW = (w * fraction).coerceAtLeast(h)
        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        rect.set(0f, 0f, fillW, h)
        canvas.drawRoundRect(rect, r, r, fillPaint)
        canvas.restore()
    }
}
