package dev.omalauncher.system.devicecontrol.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.OverlayPalette
import dev.omalauncher.system.devicecontrol.OverlayPhase
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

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
    private val onTapToggle: () -> Unit,
    private val onLongPressTogglePause: () -> Unit,
    private val onDragStateChanged: (dragging: Boolean, centerX: Float, centerY: Float) -> DismissTargetHit,
    private val onDragReleasedOnTarget: (DismissTarget) -> Unit,
    private val onMoveWindow: (x: Int, y: Int) -> Unit,
    private val onPositionCommitted: (left: Boolean, yFraction: Float) -> Unit,
    private val onMaskRectChanged: (Rect) -> Unit,
    private val screenBoundsProvider: () -> Rect,
    private val verticalInsetsProvider: () -> Pair<Int, Int>,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val orbOuterSizePx = (58f * density).roundToInt()
    private val marginPx = (8f * density).roundToInt()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var palette = OverlayPalette.Aurora
    private var themeAccentRgb = floatArrayOf(0.478f, 0.635f, 0.969f)
    private var stops = GeminiEdgeShaders.resolvePalette(palette, themeAccentRgb)
    private var state = DeviceSessionUiState()
    private var activeVirtualCount = 1
    private var iconBitmap: Bitmap = OverlayAppVisuals.appSquircleBitmap(context, "", (32f * density).roundToInt())
    private var loadedPackage: String? = null
    private var expanded = false
    private var idleDimmed = false

    private var windowX = 0
    private var windowY = 0
    private var dockedLeft = false
    private var initialYFraction = 0.45f
    private var hasDockedInitialLayout = false
    private var dragging = false
    private var longPressTriggered = false
    private var activeDismissTarget = DismissTarget.None
    private var downRawX = 0f
    private var downRawY = 0f
    private var startWindowX = 0
    private var startWindowY = 0
    private var snapAnimator: ValueAnimator? = null

    private var ringAngleDeg = 0f
    private var pulsePhase = 0f
    private var lastFrameNs = 0L
    private var animating = true

    private val bgPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(238, 13, 16, 26)
        }
    private val ringTrackPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * density
            color = Color.argb(36, 255, 255, 255)
        }
    private val ringPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.8f * density
            strokeCap = Paint.Cap.ROUND
        }
    private val badgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgeBorderPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
            color = Color.rgb(13, 16, 26)
        }
    private val badgeTextPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, resources.displayMetrics)
            typeface = Typeface.MONOSPACE
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ringRect = RectF()
    private val iconDestRect = RectF()
    private val gradientMatrix = Matrix()
    private var auroraShader: SweepGradient? = null
    private var shaderDirty = true
    private var shaderSize = 0

    private val longPressRunnable =
        Runnable {
            if (!dragging) {
                longPressTriggered = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onLongPressTogglePause()
            }
        }
    private val idleDimRunnable =
        Runnable {
            if (!expanded && !dragging && !needsAttention()) {
                idleDimmed = true
                animate().alpha(IDLE_ALPHA).setDuration(260L).start()
            }
        }

    private val frameCallback =
        object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!animating || !isAttachedToWindow) return
                val dt =
                    if (lastFrameNs == 0L) {
                        1f / 60f
                    } else {
                        ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    }
                lastFrameNs = frameTimeNanos
                ringAngleDeg = (ringAngleDeg + dt * 78f) % 360f
                pulsePhase = (pulsePhase + dt * 3.4f) % (Math.PI.toFloat() * 2f)
                invalidate()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

    init {
        setWillNotDraw(false)
        elevation = 12f * density
        contentDescription = context.getString(R.string.device_control_viewer_title)
    }

    val currentWindowX: Int
        get() = windowX

    val currentWindowY: Int
        get() = windowY

    val isDockedLeft: Boolean
        get() = dockedLeft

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
        if (this.palette == palette && this.themeAccentRgb.contentEquals(themeAccentRgb)) return
        this.palette = palette
        this.themeAccentRgb = themeAccentRgb.copyOf()
        stops = GeminiEdgeShaders.resolvePalette(palette, this.themeAccentRgb)
        shaderDirty = true
        invalidate()
    }

    fun setExpanded(isExpanded: Boolean) {
        if (expanded == isExpanded) return
        expanded = isExpanded
        wakeFromIdle()
        invalidate()
    }

    fun updateState(
        next: DeviceSessionUiState,
        virtualCount: Int = 1,
    ) {
        state = next
        activeVirtualCount = virtualCount.coerceAtLeast(1)
        val pkg = next.currentPackage.trim()
        if (loadedPackage != pkg) {
            loadedPackage = pkg
            iconBitmap = OverlayAppVisuals.appSquircleBitmap(context, pkg, (32f * density).roundToInt())
        }
        val shouldSpin = !next.paused && next.phase != OverlayPhase.Manual
        setRingAnimating(shouldSpin || needsAttention())
        if (needsAttention()) {
            wakeFromIdle()
        } else if (!expanded && !dragging && !idleDimmed) {
            scheduleIdleDim()
        }
        invalidate()
    }

    fun playMultiAddPulse() {
        wakeFromIdle()
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        animate().cancel()
        animate()
            .scaleX(1.18f)
            .scaleY(1.18f)
            .setDuration(140L)
            .withEndAction {
                animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(220L)
                    .start()
            }
            .start()
    }

    fun clampToVisibleBounds() {
        if (width <= 0 || height <= 0 || dragging || snapAnimator?.isRunning == true) return
        val screen = screenBoundsProvider()
        val (topInset, bottomInset) = verticalInsetsProvider()
        val minY = topInset.coerceAtLeast(marginPx)
        val maxY = (screen.height() - height - bottomInset.coerceAtLeast(marginPx)).coerceAtLeast(minY)
        val clampedY = windowY.coerceIn(minY, maxY)
        if (clampedY != windowY) {
            applyWindowPosition(windowX, clampedY)
        }
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        setMeasuredDimension(orbOuterSizePx, orbOuterSizePx)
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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animating) {
            lastFrameNs = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
        scheduleIdleDim()
    }

    override fun onDetachedFromWindow() {
        mainHandler.removeCallbacks(longPressRunnable)
        mainHandler.removeCallbacks(idleDimRunnable)
        snapAnimator?.cancel()
        snapAnimator = null
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        val orbRadius = 25f * density

        canvas.drawCircle(cx, cy, orbRadius, bgPaint)

        val ringInset = 2.2f * density
        val ringR = orbRadius - ringInset
        ringRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
        canvas.drawCircle(cx, cy, ringR, ringTrackPaint)

        val isAmber = needsAttention()
        val isPaused = state.paused || state.phase == OverlayPhase.Manual
        if (isAmber) {
            ringPaint.shader = null
            val pulse = 0.72f + 0.28f * (0.5f + 0.5f * sin(pulsePhase))
            ringPaint.color = Color.argb((pulse * 255f).roundToInt().coerceIn(0, 255), 245, 158, 11)
            canvas.drawCircle(cx, cy, ringR, ringPaint)
        } else if (isPaused) {
            ringPaint.shader = null
            ringPaint.color = Color.rgb(34, 197, 94)
            canvas.drawCircle(cx, cy, ringR, ringPaint)
        } else {
            ensureAuroraShader(width)
            auroraShader?.let { shader ->
                gradientMatrix.setRotate(ringAngleDeg, cx, cy)
                shader.setLocalMatrix(gradientMatrix)
                ringPaint.shader = shader
            }
            canvas.drawCircle(cx, cy, ringR, ringPaint)
        }

        val iconHalf = 15.5f * density
        iconDestRect.set(cx - iconHalf, cy - iconHalf, cx + iconHalf, cy + iconHalf)
        if (!iconBitmap.isRecycled) {
            canvas.drawBitmap(iconBitmap, null, iconDestRect, bitmapPaint)
        }

        val badgeText: String? =
            when {
                state.pendingApproval != null -> "!"
                state.pendingQuestion != null || state.heldForChat -> "?"
                isPaused -> "⏸"
                activeVirtualCount > 1 -> "$activeVirtualCount"
                else -> null
            }
        if (badgeText != null) {
            val badgeR = 9.2f * density
            val bx = cx + orbRadius * 0.68f
            val by = cy + orbRadius * 0.68f
            badgeFillPaint.color =
                when {
                    isAmber -> Color.rgb(245, 158, 11)
                    isPaused -> Color.rgb(34, 197, 94)
                    else -> Color.rgb(77, 142, 255)
                }
            canvas.drawCircle(bx, by, badgeR, badgeFillPaint)
            canvas.drawCircle(bx, by, badgeR, badgeBorderPaint)
            badgeTextPaint.color = if (isAmber || isPaused) Color.rgb(12, 16, 24) else Color.WHITE
            val fm = badgeTextPaint.fontMetrics
            val baseline = by - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(badgeText, bx, baseline, badgeTextPaint)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTapToggle()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                snapAnimator?.cancel()
                wakeFromIdle()
                dragging = false
                longPressTriggered = false
                activeDismissTarget = DismissTarget.None
                downRawX = event.rawX
                downRawY = event.rawY
                startWindowX = windowX
                startWindowY = windowY
                animate().scaleX(0.90f).scaleY(0.90f).setDuration(90L).start()
                mainHandler.removeCallbacks(longPressRunnable)
                mainHandler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && hypot(dx.toDouble(), dy.toDouble()).toFloat() > touchSlop) {
                    dragging = true
                    mainHandler.removeCallbacks(longPressRunnable)
                    animate().scaleX(1.04f).scaleY(1.04f).setDuration(110L).start()
                }
                if (dragging) {
                    val screen = screenBoundsProvider()
                    val (topInset, _) = verticalInsetsProvider()
                    val maxX = (screen.width() - width - marginPx).coerceAtLeast(marginPx)
                    val minY = topInset.coerceAtLeast(marginPx)
                    val maxY = (screen.height() - height - marginPx).coerceAtLeast(minY)
                    val rawNx = (startWindowX + dx).roundToInt().coerceIn(marginPx, maxX)
                    val rawNy = (startWindowY + dy).roundToInt().coerceIn(minY, maxY)
                    val hit = onDragStateChanged(true, rawNx + width * 0.5f, rawNy + height * 0.5f)
                    if (hit.target != activeDismissTarget) {
                        activeDismissTarget = hit.target
                        if (hit.target != DismissTarget.None) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    }
                    if (hit.target != DismissTarget.None) {
                        val magX = (hit.centerX - width * 0.5f).roundToInt().coerceIn(marginPx, maxX)
                        val magY = (hit.centerY - height * 0.5f).roundToInt().coerceIn(minY, maxY)
                        applyWindowPosition(magX, magY)
                    } else {
                        applyWindowPosition(rawNx, rawNy)
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressRunnable)
                animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                if (dragging) {
                    dragging = false
                    val finalTarget = activeDismissTarget
                    activeDismissTarget = DismissTarget.None
                    onDragStateChanged(false, 0f, 0f)
                    if (event.actionMasked == MotionEvent.ACTION_UP && finalTarget != DismissTarget.None) {
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        onDragReleasedOnTarget(finalTarget)
                        return true
                    }
                    snapToNearestEdge()
                    scheduleIdleDim()
                } else if (event.actionMasked == MotionEvent.ACTION_UP && !longPressTriggered) {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    performClick()
                } else {
                    scheduleIdleDim()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun needsAttention(): Boolean =
        state.heldForChat || state.pendingApproval != null || state.pendingQuestion != null

    private fun wakeFromIdle() {
        mainHandler.removeCallbacks(idleDimRunnable)
        if (idleDimmed || alpha < 0.99f) {
            idleDimmed = false
            animate().alpha(1f).setDuration(150L).start()
        }
    }

    private fun scheduleIdleDim() {
        mainHandler.removeCallbacks(idleDimRunnable)
        if (!expanded && !dragging && !needsAttention()) {
            mainHandler.postDelayed(idleDimRunnable, IDLE_DIM_DELAY_MS)
        }
    }

    private fun setRingAnimating(enabled: Boolean) {
        if (animating == enabled) return
        animating = enabled
        if (enabled && isAttachedToWindow) {
            lastFrameNs = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        } else {
            runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
        }
    }

    private fun ensureAuroraShader(size: Int) {
        if (auroraShader != null && !shaderDirty && shaderSize == size) return
        val half = size * 0.5f
        val c1 = GeminiEdgeShaders.rgbToColor(stops.c1)
        val c2 = GeminiEdgeShaders.rgbToColor(stops.c2)
        val c3 = GeminiEdgeShaders.rgbToColor(stops.c3)
        val c4 = GeminiEdgeShaders.rgbToColor(stops.c4)
        auroraShader = SweepGradient(half, half, intArrayOf(c1, c2, c3, c4, c1), null)
        shaderSize = size
        shaderDirty = false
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

    private object DampedSpringInterpolator : android.animation.TimeInterpolator {
        override fun getInterpolation(input: Float): Float {
            val t = input.coerceIn(0f, 1f)
            if (t >= 1f) return 1f
            return (1.0 - exp(-6.0 * t) * cos(10.0 * t)).toFloat()
        }
    }

    companion object {
        private const val SNAP_DURATION_MS = 320L
        private const val LONG_PRESS_MS = 380L
        private const val IDLE_DIM_DELAY_MS = 4_000L
        private const val IDLE_ALPHA = 0.80f
    }
}
