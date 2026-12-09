package dev.omalauncher.system.devicecontrol.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.TextView
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.OverlayPalette
import dev.omalauncher.system.devicecontrol.OverlayPhase
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

data class BubbleSnapResult(
    val left: Boolean,
    val y: Float,
    val x: Float,
    val yFraction: Float,
)

object BubbleSnap {
    fun compute(
        currentX: Float,
        currentY: Float,
        bubbleW: Int,
        bubbleH: Int,
        screenW: Int,
        screenH: Int,
        marginPx: Int,
        topInsetPx: Int = marginPx,
        bottomInsetPx: Int = marginPx,
    ): BubbleSnapResult {
        val safeW = bubbleW.coerceAtLeast(0)
        val safeH = bubbleH.coerceAtLeast(0)
        val safeScreenW = screenW.coerceAtLeast(safeW)
        val safeScreenH = screenH.coerceAtLeast(safeH)
        val margin = marginPx.coerceAtLeast(0)
        val centerX = currentX + safeW * 0.5f
        val snapLeft = centerX < safeScreenW * 0.5f
        val targetX =
            if (snapLeft) {
                margin.toFloat()
            } else {
                (safeScreenW - safeW - margin).coerceAtLeast(margin).toFloat()
            }
        val minY = topInsetPx.coerceAtLeast(0).toFloat()
        val maxY = (safeScreenH - safeH - bottomInsetPx.coerceAtLeast(0)).toFloat().coerceAtLeast(minY)
        val clampedY = currentY.coerceIn(minY, maxY)
        val span = maxY - minY
        val fraction = if (span > 0.5f) ((clampedY - minY) / span).coerceIn(0f, 1f) else 0f
        return BubbleSnapResult(
            left = snapLeft,
            y = clampedY,
            x = targetX,
            yFraction = fraction,
        )
    }

    fun positionFor(
        left: Boolean,
        yFraction: Float,
        bubbleW: Int,
        bubbleH: Int,
        screenW: Int,
        screenH: Int,
        marginPx: Int,
        topInsetPx: Int = marginPx,
        bottomInsetPx: Int = marginPx,
    ): Pair<Int, Int> {
        val safeW = bubbleW.coerceAtLeast(0)
        val safeH = bubbleH.coerceAtLeast(0)
        val safeScreenW = screenW.coerceAtLeast(safeW)
        val safeScreenH = screenH.coerceAtLeast(safeH)
        val margin = marginPx.coerceAtLeast(0)
        val x = if (left) margin else (safeScreenW - safeW - margin).coerceAtLeast(margin)
        val minY = topInsetPx.coerceAtLeast(0)
        val maxY = (safeScreenH - safeH - bottomInsetPx.coerceAtLeast(0)).coerceAtLeast(minY)
        val clampedFraction = if (yFraction.isFinite()) yFraction.coerceIn(0f, 1f) else 0.45f
        val y = (minY + (maxY - minY) * clampedFraction).roundToInt()
        return x to y
    }
}

@SuppressLint("ViewConstructor")
class ControlBubbleView(
    context: Context,
    private val onPauseClick: () -> Unit,
    private val onResumeClick: () -> Unit,
    private val onStopClick: () -> Unit,
    private val onMoveWindow: (x: Int, y: Int) -> Unit,
    private val onPositionCommitted: (left: Boolean, yFraction: Float) -> Unit,
    private val onMaskRectChanged: (Rect) -> Unit,
    private val screenBoundsProvider: () -> Rect,
    private val verticalInsetsProvider: () -> Pair<Int, Int>,
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val marginPx = (8f * density).roundToInt()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val orbView: SpinningOrbView
    private val stepView: TextView
    private val pauseButton: TextView
    private val resumeButton: TextView
    private val stopButton: TextView

    private var windowX = 0
    private var windowY = 0
    private var dockedLeft = false
    private var initialYFraction = 0.45f
    private var hasDockedInitialLayout = false
    private var dragging = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var startWindowX = 0
    private var startWindowY = 0
    private var snapAnimator: ValueAnimator? = null
    private var manualMode = false

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val padH = (7f * density).roundToInt()
        val padV = (9f * density).roundToInt()
        setPadding(padH, padV, padH, padV)
        elevation = 10f * density
        background =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f * density
                setColor(Color.argb(235, 15, 17, 24))
                setStroke((1f * density).roundToInt().coerceAtLeast(1), Color.argb(48, 255, 255, 255))
            }

        orbView = SpinningOrbView(context)
        val orbSize = (26f * density).roundToInt()
        addView(
            orbView,
            LayoutParams(orbSize, orbSize).apply {
                bottomMargin = (6f * density).roundToInt()
            },
        )

        stepView =
            TextView(context).apply {
                typeface = Typeface.MONOSPACE
                setTextColor(Color.rgb(174, 183, 204))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                gravity = Gravity.CENTER
                maxLines = 2
                text = context.getString(R.string.device_control_step_n, 0)
            }
        addView(
            stepView,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (7f * density).roundToInt()
            },
        )

        pauseButton =
            buildCircleButton(
                glyph = "✋",
                descRes = R.string.device_control_pause,
                fillColor = Color.argb(26, 255, 255, 255),
                strokeColor = Color.argb(46, 255, 255, 255),
                textColor = Color.rgb(243, 244, 248),
                onClick = onPauseClick,
            )
        addView(
            pauseButton,
            buttonLayoutParams(bottomGapDp = 7f),
        )

        resumeButton =
            buildCircleButton(
                glyph = "▶",
                descRes = R.string.device_control_resume,
                fillColor = Color.argb(48, 77, 142, 255),
                strokeColor = Color.argb(120, 77, 142, 255),
                textColor = Color.WHITE,
                onClick = onResumeClick,
            ).apply {
                visibility = GONE
            }
        addView(
            resumeButton,
            buttonLayoutParams(bottomGapDp = 7f),
        )

        stopButton =
            buildCircleButton(
                glyph = "✕",
                descRes = R.string.device_control_stop,
                fillColor = Color.argb(58, 239, 68, 68),
                strokeColor = Color.argb(125, 239, 68, 68),
                textColor = Color.rgb(252, 165, 165),
                onClick = onStopClick,
            )
        addView(stopButton, buttonLayoutParams(bottomGapDp = 0f))
    }

    fun setWindowPosition(
        x: Int,
        y: Int,
        dockLeft: Boolean = false,
        yFraction: Float = 0.45f,
    ) {
        windowX = x
        windowY = y
        dockedLeft = dockLeft
        initialYFraction = yFraction
        hasDockedInitialLayout = false
        if (isAttachedToWindow) {
            reportMaskRect()
        }
    }

    fun setPalette(
        palette: OverlayPalette,
        themeAccentRgb: FloatArray,
    ) {
        orbView.setPalette(palette, themeAccentRgb)
    }

    fun updateState(
        step: Int,
        phase: OverlayPhase,
        paused: Boolean,
    ) {
        stepView.text = context.getString(R.string.device_control_step_n, step)
        val isManual = paused || phase == OverlayPhase.Manual
        if (manualMode != isManual) {
            manualMode = isManual
            orbView.visibility = if (isManual) GONE else VISIBLE
            stepView.visibility = if (isManual) GONE else VISIBLE
            pauseButton.visibility = if (isManual) GONE else VISIBLE
            resumeButton.visibility = if (isManual) VISIBLE else GONE
            orbView.setAnimating(!isManual)
            post {
                if (isAttachedToWindow) {
                    reportMaskRect()
                }
            }
        }
    }

    override fun onLayout(
        changed: Boolean,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
    ) {
        super.onLayout(changed, l, t, r, b)
        if (width <= 0 || height <= 0) return
        val shouldDockInitial = !hasDockedInitialLayout
        val shouldRedock = changed && !dragging && snapAnimator?.isRunning != true
        if (shouldDockInitial || shouldRedock) {
            hasDockedInitialLayout = true
            val screen = screenBoundsProvider()
            val (topInset, bottomInset) = verticalInsetsProvider()
            val minY = topInset.coerceAtLeast(marginPx)
            val maxY = (screen.height() - height - bottomInset.coerceAtLeast(marginPx)).coerceAtLeast(minY)
            val (nx, ny) =
                if (shouldDockInitial) {
                    BubbleSnap.positionFor(
                        left = dockedLeft,
                        yFraction = initialYFraction,
                        bubbleW = width,
                        bubbleH = height,
                        screenW = screen.width(),
                        screenH = screen.height(),
                        marginPx = marginPx,
                        topInsetPx = minY,
                        bottomInsetPx = bottomInset.coerceAtLeast(marginPx),
                    )
                } else {
                    val targetX =
                        if (dockedLeft) {
                            marginPx
                        } else {
                            (screen.width() - width - marginPx).coerceAtLeast(marginPx)
                        }
                    targetX to windowY.coerceIn(minY, maxY)
                }
            if (nx != windowX || ny != windowY) {
                windowX = nx
                windowY = ny
                post {
                    if (isAttachedToWindow && !dragging && snapAnimator?.isRunning != true) {
                        applyWindowPosition(nx, ny)
                    }
                }
                return
            }
        }
        if (isAttachedToWindow) {
            reportMaskRect()
        }
    }

    override fun onDetachedFromWindow() {
        snapAnimator?.cancel()
        snapAnimator = null
        orbView.setAnimating(false)
        super.onDetachedFromWindow()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                snapAnimator?.cancel()
                dragging = false
                downRawX = ev.rawX
                downRawY = ev.rawY
                startWindowX = windowX
                startWindowY = windowY
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                val dist = hypot((ev.rawX - downRawX).toDouble(), (ev.rawY - downRawY).toDouble()).toFloat()
                if (dist > touchSlop) {
                    dragging = true
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                snapAnimator?.cancel()
                dragging = false
                downRawX = event.rawX
                downRawY = event.rawY
                startWindowX = windowX
                startWindowY = windowY
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && hypot(dx.toDouble(), dy.toDouble()).toFloat() > touchSlop) {
                    dragging = true
                }
                if (dragging) {
                    val screen = screenBoundsProvider()
                    val (topInset, bottomInset) = verticalInsetsProvider()
                    val maxX = (screen.width() - width - marginPx).coerceAtLeast(marginPx)
                    val minY = topInset.coerceAtLeast(marginPx)
                    val maxY = (screen.height() - height - bottomInset.coerceAtLeast(marginPx)).coerceAtLeast(minY)
                    val nx = (startWindowX + dx).roundToInt().coerceIn(marginPx, maxX)
                    val ny = (startWindowY + dy).roundToInt().coerceIn(minY, maxY)
                    applyWindowPosition(nx, ny)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    snapToNearestEdge()
                } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                    performClick()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun snapToNearestEdge() {
        val screen = screenBoundsProvider()
        val (topInset, bottomInset) = verticalInsetsProvider()
        val snap =
            BubbleSnap.compute(
                currentX = windowX.toFloat(),
                currentY = windowY.toFloat(),
                bubbleW = width,
                bubbleH = height,
                screenW = screen.width(),
                screenH = screen.height(),
                marginPx = marginPx,
                topInsetPx = topInset.coerceAtLeast(marginPx),
                bottomInsetPx = bottomInset.coerceAtLeast(marginPx),
            )
        dockedLeft = snap.left
        onPositionCommitted(snap.left, snap.yFraction)

        val fromX = windowX.toFloat()
        val fromY = windowY.toFloat()
        val toX = snap.x
        val toY = snap.y
        if (abs(toX - fromX) < 1f && abs(toY - fromY) < 1f) {
            applyWindowPosition(toX.roundToInt(), toY.roundToInt())
            return
        }
        snapAnimator?.cancel()
        var cancelled = false
        snapAnimator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SNAP_DURATION_MS
                interpolator = DampedSpringInterpolator
                addUpdateListener { anim ->
                    if (!cancelled && isAttachedToWindow) {
                        val f = anim.animatedValue as Float
                        val nx = (fromX + (toX - fromX) * f).roundToInt()
                        val ny = (fromY + (toY - fromY) * f).roundToInt()
                        applyWindowPosition(nx, ny)
                    }
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationCancel(animation: Animator) {
                            cancelled = true
                        }

                        override fun onAnimationEnd(animation: Animator) {
                            if (!cancelled && isAttachedToWindow) {
                                applyWindowPosition(toX.roundToInt(), toY.roundToInt())
                            }
                        }
                    },
                )
                start()
            }
    }

    private fun applyWindowPosition(
        x: Int,
        y: Int,
    ) {
        windowX = x
        windowY = y
        onMoveWindow(x, y)
        reportMaskRect()
    }

    private fun reportMaskRect() {
        if (width <= 0 || height <= 0) return
        onMaskRectChanged(Rect(windowX, windowY, windowX + width, windowY + height))
    }

    private fun buildCircleButton(
        glyph: String,
        descRes: Int,
        fillColor: Int,
        strokeColor: Int,
        textColor: Int,
        onClick: () -> Unit,
    ): TextView =
        TextView(context).apply {
            text = glyph
            contentDescription = context.getString(descRes)
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(fillColor)
                    setStroke((1f * density).roundToInt().coerceAtLeast(1), strokeColor)
                }
            setOnClickListener { onClick() }
        }

    private fun buttonLayoutParams(bottomGapDp: Float): LayoutParams {
        val size = (38f * density).roundToInt()
        return LayoutParams(size, size).apply {
            bottomMargin = (bottomGapDp * density).roundToInt()
        }
    }

    private object DampedSpringInterpolator : android.animation.TimeInterpolator {
        override fun getInterpolation(input: Float): Float {
            if (input <= 0f) return 0f
            if (input >= 1f) return 1f
            return (1.0 - exp(-6.2 * input) * cos(7.5 * input)).toFloat()
        }
    }

    private class SpinningOrbView(
        context: Context,
    ) : View(context) {
        private var stops = GeminiEdgeShaders.resolvePalette(OverlayPalette.Aurora, floatArrayOf())
        private var sweep: SweepGradient? = null
        private var gradientDirty = true
        private val matrix = Matrix()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var angleDeg = 0f
        private var lastNs = 0L
        private var active = true
        private var running = false

        private val frameCallback =
            object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    if (!running) return
                    val dt =
                        if (lastNs == 0L) {
                            1f / 60f
                        } else {
                            ((frameTimeNanos - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                        }
                    lastNs = frameTimeNanos
                    angleDeg = (angleDeg + dt * 95f) % 360f
                    invalidate()
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }

        fun setPalette(
            palette: OverlayPalette,
            themeAccentRgb: FloatArray,
        ) {
            stops = GeminiEdgeShaders.resolvePalette(palette, themeAccentRgb)
            gradientDirty = true
            invalidate()
        }

        fun setAnimating(enabled: Boolean) {
            active = enabled
            if (enabled) ensureRunning() else stopLoop()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (active) ensureRunning()
        }

        override fun onDetachedFromWindow() {
            stopLoop()
            super.onDetachedFromWindow()
        }

        override fun onSizeChanged(
            w: Int,
            h: Int,
            oldw: Int,
            oldh: Int,
        ) {
            super.onSizeChanged(w, h, oldw, oldh)
            gradientDirty = true
        }

        override fun onDraw(canvas: Canvas) {
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return
            val cx = w * 0.5f
            val cy = h * 0.5f
            if (sweep == null || gradientDirty) {
                val c1 = GeminiEdgeShaders.rgbToColor(stops.c1)
                val c2 = GeminiEdgeShaders.rgbToColor(stops.c2)
                val c3 = GeminiEdgeShaders.rgbToColor(stops.c3)
                val c4 = GeminiEdgeShaders.rgbToColor(stops.c4)
                sweep = SweepGradient(cx, cy, intArrayOf(c1, c2, c3, c4, c1), null)
                paint.shader = sweep
                gradientDirty = false
            }
            matrix.setRotate(angleDeg, cx, cy)
            sweep?.setLocalMatrix(matrix)
            canvas.drawCircle(cx, cy, minOf(cx, cy), paint)
        }

        private fun ensureRunning() {
            if (running || !isAttachedToWindow) return
            running = true
            lastNs = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }

        private fun stopLoop() {
            running = false
            lastNs = 0L
            runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
        }
    }

    companion object {
        private const val SNAP_DURATION_MS = 280L
    }
}
