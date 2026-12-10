package dev.omalauncher.system.devicecontrol.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AccelerateInterpolator
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.OverlayPalette
import dev.omalauncher.system.devicecontrol.OverlayPhase
import kotlin.math.abs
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
    private val onDragStateChanged: (dragging: Boolean, centerX: Float, centerY: Float, currentTarget: DismissTarget) -> DismissTargetHit,
    private val onDragReleasedOnTarget: (DismissTarget) -> Unit,
    private val onMoveWindow: (x: Int, y: Int) -> Unit,
    private val onPositionCommitted: (left: Boolean, yFraction: Float) -> Unit,
    private val onMaskRectChanged: (Rect) -> Unit,
    private val screenBoundsProvider: () -> Rect,
    private val verticalInsetsProvider: () -> Pair<Int, Int>,
    private val onDockGuideChanged: (BubbleDockGuideState) -> Unit = {},
    private val onOrbVisualChanged: (windowX: Int, windowY: Int, dockLeft: Boolean, subtitleEligible: Boolean) -> Unit = { _, _, _, _ -> },
) : View(context) {
    private val density = resources.displayMetrics.density
    private val orbOuterSizePx = (BubbleChoreography.ORB_FRAME_DP * density).roundToInt()
    private val sphereRadiusPx = BubbleChoreography.ORB_RADIUS_DP * density
    private val edgeMarginPx = BubbleChoreography.EDGE_MARGIN_DP * density
    private val frameMarginPx =
        ((BubbleChoreography.EDGE_MARGIN_DP - (BubbleChoreography.ORB_FRAME_DP - BubbleChoreography.ORB_DIAMETER_DP) * 0.5f) * density)
            .roundToInt()
            .coerceAtLeast(0)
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
    private var dismissCollapsing = false

    private var windowX = 0
    private var windowY = 0
    private var restWindowX = 0
    private var restWindowY = 0
    private var dockedLeft = false
    private var initialYFraction = 0.45f
    private var hasDockedInitialLayout = false

    private var fingerDown = false
    private var dragging = false
    private var longPressTriggered = false
    private var wokeFromHiddenOnDown = false
    private var activeDismissTarget = DismissTarget.None
    private var activeDismissCenterX = 0f
    private var activeDismissCenterY = 0f
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastMoveRawX = 0f
    private var dragStartWindowX = 0f
    private var dragStartWindowY = 0f
    private var fingerWindowX = 0f
    private var fingerWindowY = 0f
    private val dragVelocity = BubbleDragVelocity()

    private val dockSpringX = BubbleSpring1D()
    private val dockSpringY = BubbleSpring1D()
    private var settling = false
    private var dockContactFired = false
    private var dockPressure = 0f
    private var lastGuideVisible = false

    private val pickupScaleSpring = BubbleSpring1D(value = 1f, target = 1f)
    private val leanSpring = BubbleSpring1D(value = 0f, target = 0f)
    private val magnetOffsetX = BubbleSpring1D(value = 0f, target = 0f)
    private val magnetOffsetY = BubbleSpring1D(value = 0f, target = 0f)

    private var idleMode = IdleMode.Rest
    private var idlePhaseStartMs = 0L
    private var idleWakeFrom = BubbleChoreography.IDLE_REST
    private var idlePose = BubbleChoreography.IDLE_REST
    private var reminderIndex = 0
    private var pendingImmediateTuck = false

    private var ringAngleDeg = 0f
    private var pulsePhase = 0f
    private var lastFrameNs = 0L
    private var ringSpinning = true
    private var loopRunning = false
    private var lastReportedSubtitleEligible: Boolean? = null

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
    private val meniscusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var meniscusShader: RadialGradient? = null
    private var meniscusDirty = true
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ringRect = RectF()
    private val iconDestRect = RectF()
    private val gradientMatrix = Matrix()
    private var auroraShader: SweepGradient? = null
    private var shaderDirty = true
    private var shaderSize = 0

    private val longPressRunnable =
        Runnable {
            if (!dragging && !dismissCollapsing && !isIdleHidden()) {
                longPressTriggered = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onLongPressTogglePause()
            }
        }

    private val idleHideRunnable =
        Runnable {
            if (canStartIdleHide()) {
                startIdleWithdraw()
            }
        }

    private val idleReminderRunnable =
        Runnable {
            if (idleMode == IdleMode.Hidden && !expanded && !dragging && !settling && !needsAttention() && !isAnimatorDisabled()) {
                idleMode = IdleMode.Reminding
                idlePhaseStartMs = SystemClock.uptimeMillis()
                ensureLoopRunning()
            }
        }

    private val frameCallback =
        object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!loopRunning || !isAttachedToWindow) return
                val dt =
                    if (lastFrameNs == 0L) {
                        1f / 60f
                    } else {
                        ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.04f)
                    }
                lastFrameNs = frameTimeNanos

                if (ringSpinning) {
                    ringAngleDeg = (ringAngleDeg + dt * 78f) % 360f
                    pulsePhase = (pulsePhase + dt * 3.4f) % (Math.PI.toFloat() * 2f)
                }

                val pickupSettled =
                    pickupScaleSpring.step(
                        dtSec = dt,
                        dampingRatio = BubbleChoreography.PICKUP_SPRING_DAMPING,
                        stiffness = BubbleChoreography.PICKUP_SPRING_STIFFNESS,
                    )
                val leanSettled =
                    leanSpring.step(
                        dtSec = dt,
                        dampingRatio = BubbleChoreography.DRAG_LEAN_DAMPING,
                        stiffness = BubbleChoreography.DRAG_LEAN_STIFFNESS,
                        positionEps = 0.05f,
                        velocityEps = 0.2f,
                    )

                if (dragging) {
                    val targetMagX =
                        if (activeDismissTarget != DismissTarget.None) {
                            (activeDismissCenterX - width * 0.5f) - fingerWindowX
                        } else {
                            0f
                        }
                    val targetMagY =
                        if (activeDismissTarget != DismissTarget.None) {
                            (activeDismissCenterY - height * 0.5f) - fingerWindowY
                        } else {
                            0f
                        }
                    magnetOffsetX.target = targetMagX
                    magnetOffsetY.target = targetMagY
                    magnetOffsetX.step(
                        dtSec = dt,
                        dampingRatio = BubbleChoreography.DISMISS_PULL_DAMPING,
                        stiffness = BubbleChoreography.DISMISS_PULL_STIFFNESS,
                        positionEps = 0.35f,
                        velocityEps = 1.5f,
                    )
                    magnetOffsetY.step(
                        dtSec = dt,
                        dampingRatio = BubbleChoreography.DISMISS_PULL_DAMPING,
                        stiffness = BubbleChoreography.DISMISS_PULL_STIFFNESS,
                        positionEps = 0.35f,
                        velocityEps = 1.5f,
                    )
                    val visualX = (fingerWindowX + magnetOffsetX.value).roundToInt()
                    val visualY = (fingerWindowY + magnetOffsetY.value).roundToInt()
                    if (visualX != windowX || visualY != windowY) {
                        applyWindowPosition(visualX, visualY, notifyVisual = false)
                    }
                    leanSpring.target = leanSpring.target * 0.85f
                }

                if (settling) {
                    stepDockSettling(dt)
                } else if (dockPressure > 0.001f) {
                    dockPressure = (dockPressure - dt * 5f).coerceAtLeast(0f)
                }

                stepIdleMotion()

                invalidate()

                val needsMoreFrames =
                    ringSpinning ||
                        !pickupSettled ||
                        !leanSettled ||
                        dragging ||
                        settling ||
                        dockPressure > 0.001f ||
                        idleMode == IdleMode.Withdrawing ||
                        idleMode == IdleMode.Reminding ||
                        idleMode == IdleMode.Waking
                if (!needsMoreFrames) {
                    stopLoop()
                    return
                }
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

    val isSubtitleEligible: Boolean
        get() = !expanded && !dragging && !settling && !dismissCollapsing && idleMode == IdleMode.Rest

    fun visibleOrbRect(): RectF {
        val pad = (orbOuterSizePx - (BubbleChoreography.ORB_DIAMETER_DP + 8f) * density) * 0.5f
        val left = windowX + pad
        val top = windowY + pad
        val size = (BubbleChoreography.ORB_DIAMETER_DP + 8f) * density
        return RectF(left, top, left + size, top + size)
    }

    fun setWindowPosition(
        x: Int,
        y: Int,
        dockLeft: Boolean = false,
        yFraction: Float = 0.45f,
    ) {
        windowX = x
        windowY = y
        restWindowX = x
        restWindowY = y
        dockedLeft = dockLeft
        initialYFraction = yFraction
        hasDockedInitialLayout = false
        if (isAttachedToWindow) {
            reportMaskRect()
            updateSystemGestureExclusion()
            notifyOrbVisualChanged()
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
        meniscusDirty = true
        invalidate()
    }

    fun setExpanded(isExpanded: Boolean) {
        if (expanded == isExpanded) return
        expanded = isExpanded
        if (isExpanded) {
            wakeFromIdle(immediate = true)
        } else {
            scheduleIdleHide()
        }
        notifyOrbVisualChanged(force = true)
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
            wakeFromIdle(immediate = false)
        } else if (canStartIdleHide() && idleMode == IdleMode.Rest) {
            scheduleIdleHideIfUnscheduled()
        }
        invalidate()
    }

    fun playMultiAddPulse() {
        wakeFromIdle(immediate = false)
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
        if (width <= 0 || height <= 0 || dragging || settling) return
        val screen = screenBoundsProvider()
        val (topInset, bottomInset) = verticalInsetsProvider()
        val minY = topInset.coerceAtLeast(frameMarginPx)
        val maxY = (screen.height() - height - bottomInset.coerceAtLeast(frameMarginPx)).coerceAtLeast(minY)
        val clampedY = restWindowY.coerceIn(minY, maxY)
        if (clampedY != restWindowY) {
            restWindowY = clampedY
            applyIdleWindowPosition()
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
        val shouldRedock = changed && !dragging && !settling
        if (shouldDockInitial || shouldRedock) {
            hasDockedInitialLayout = true
            val screen = screenBoundsProvider()
            val (topInset, bottomInset) = verticalInsetsProvider()
            val minY = topInset.coerceAtLeast(frameMarginPx)
            val (nx, ny) =
                if (shouldDockInitial) {
                    BubbleSnap.positionFor(
                        left = dockedLeft,
                        yFraction = initialYFraction,
                        bubbleW = width,
                        bubbleH = height,
                        screenW = screen.width(),
                        screenH = screen.height(),
                        marginPx = frameMarginPx,
                        topInsetPx = minY,
                        bottomInsetPx = bottomInset.coerceAtLeast(frameMarginPx),
                    )
                } else {
                    val targetX =
                        if (dockedLeft) {
                            frameMarginPx
                        } else {
                            (screen.width() - width - frameMarginPx).coerceAtLeast(frameMarginPx)
                        }
                    val maxY = (screen.height() - height - bottomInset.coerceAtLeast(frameMarginPx)).coerceAtLeast(minY)
                    targetX to restWindowY.coerceIn(minY, maxY)
                }
            restWindowX = nx
            restWindowY = ny
            val targetOutwardX = computeWindowXForIdlePose(nx, idlePose.outwardDp)
            if (targetOutwardX != windowX || ny != windowY) {
                windowX = targetOutwardX
                windowY = ny
                post {
                    if (isAttachedToWindow && !dragging && !settling) {
                        applyWindowPosition(targetOutwardX, ny, notifyVisual = true)
                    }
                }
                return
            }
        }
        if (isAttachedToWindow) {
            reportMaskRect()
            updateSystemGestureExclusion()
            notifyOrbVisualChanged()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (ringSpinning || loopRunning) {
            ensureLoopRunning()
        }
        updateSystemGestureExclusion()
        scheduleIdleHide()
        notifyOrbVisualChanged(force = true)
    }

    override fun onDetachedFromWindow() {
        mainHandler.removeCallbacks(longPressRunnable)
        mainHandler.removeCallbacks(idleHideRunnable)
        mainHandler.removeCallbacks(idleReminderRunnable)
        stopLoop()
        clearDockGuide()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val cx = width * 0.5f
        val cy = height * 0.5f

        val impactScaleX = 1f - BubbleChoreography.IMPACT_SQUASH_X * dockPressure
        val impactScaleY = 1f + BubbleChoreography.IMPACT_STRETCH_Y * dockPressure
        val impactShiftX = (if (dockedLeft) -1f else 1f) * BubbleChoreography.IMPACT_SHIFT_DP * density * dockPressure

        val combinedScaleX = pickupScaleSpring.value * impactScaleX * idlePose.scaleX
        val combinedScaleY = pickupScaleSpring.value * impactScaleY * idlePose.scaleY

        val save = canvas.save()
        canvas.translate(impactShiftX, 0f)
        canvas.scale(combinedScaleX, combinedScaleY, cx, cy)
        if (abs(leanSpring.value) > 0.05f) {
            canvas.rotate(leanSpring.value, cx, cy)
        }

        canvas.drawCircle(cx, cy, sphereRadiusPx, bgPaint)

        val ringInset = 2.2f * density
        val ringR = sphereRadiusPx - ringInset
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
            val bx = cx + sphereRadiusPx * 0.68f
            val by = cy + sphereRadiusPx * 0.68f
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

        if (idlePose.meniscus > 0.005f) {
            drawMeniscus(canvas)
        }

        canvas.restoreToCount(save)
    }

    private fun drawMeniscus(canvas: Canvas) {
        val chord =
            BubbleChoreography.meniscusChord(
                pose = idlePose,
                dockLeft = dockedLeft,
                frameWidthPx = width.toFloat(),
                sphereRadiusPx = sphereRadiusPx,
                edgeMarginPx = edgeMarginPx,
                density = density,
            ) ?: return
        ensureMeniscusShader()
        val glowHalfWidth = (BubbleChoreography.MENISCUS_GLOW_DP * density) / idlePose.scaleX.coerceAtLeast(0.2f)
        val save = canvas.save()
        canvas.translate(chord.edgeX, height * 0.5f)
        canvas.scale(glowHalfWidth, chord.halfHeight.coerceAtLeast(1f))
        meniscusPaint.shader = meniscusShader
        meniscusPaint.alpha = (idlePose.meniscus.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(0f, 0f, 1f, meniscusPaint)
        canvas.restoreToCount(save)
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTapToggle()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (dismissCollapsing) return true
        val now = event.eventTime
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mainHandler.removeCallbacks(idleHideRunnable)
                mainHandler.removeCallbacks(idleReminderRunnable)
                pendingImmediateTuck = false
                interruptDock()
                wokeFromHiddenOnDown = isIdleHidden()
                fingerDown = true
                dragging = false
                longPressTriggered = false
                activeDismissTarget = DismissTarget.None
                magnetOffsetX.snap(0f)
                magnetOffsetY.snap(0f)
                downRawX = event.rawX
                downRawY = event.rawY
                lastMoveRawX = event.rawX
                dragStartWindowX = windowX.toFloat()
                dragStartWindowY = windowY.toFloat()
                fingerWindowX = dragStartWindowX
                fingerWindowY = dragStartWindowY
                dragVelocity.reset(event.rawX, event.rawY, now)
                pickupScaleSpring.target = 1f - BubbleChoreography.PICKUP_COMPRESSION
                ensureLoopRunning()
                mainHandler.removeCallbacks(longPressRunnable)
                if (!wokeFromHiddenOnDown) {
                    mainHandler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && hypot(dx.toDouble(), dy.toDouble()).toFloat() > touchSlop) {
                    dragging = true
                    mainHandler.removeCallbacks(longPressRunnable)
                    takeOverIdleForDrag()
                    notifyOrbVisualChanged(force = true)
                }
                if (dragging) {
                    val stepDx = event.rawX - lastMoveRawX
                    lastMoveRawX = event.rawX
                    dragVelocity.addSample(event.rawX, event.rawY, now)
                    leanSpring.target = BubbleChoreography.dragLeanDegrees(stepDx, density)

                    val screen = screenBoundsProvider()
                    val (topInset, _) = verticalInsetsProvider()
                    val tuckAllowance = (BubbleChoreography.IDLE_DEPTH_DP * density).roundToInt()
                    val minX = frameMarginPx - tuckAllowance
                    val maxX = (screen.width() - width - frameMarginPx + tuckAllowance).coerceAtLeast(frameMarginPx)
                    val minY = topInset.coerceAtLeast(frameMarginPx)
                    val maxY = (screen.height() - height - frameMarginPx).coerceAtLeast(minY)

                    fingerWindowX = (dragStartWindowX + dx).coerceIn(minX.toFloat(), maxX.toFloat())
                    fingerWindowY = (dragStartWindowY + dy).coerceIn(minY.toFloat(), maxY.toFloat())

                    val orbCenterX = fingerWindowX + width * 0.5f
                    val orbCenterY = fingerWindowY + height * 0.5f
                    val hit = onDragStateChanged(true, orbCenterX, orbCenterY, activeDismissTarget)
                    if (hit.target != activeDismissTarget) {
                        activeDismissTarget = hit.target
                        if (hit.target != DismissTarget.None) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    }
                    if (hit.target != DismissTarget.None) {
                        activeDismissCenterX = hit.centerX
                        activeDismissCenterY = hit.centerY
                        clearDockGuide()
                    } else {
                        val (nearLeft, proximity) = BubbleChoreography.edgeGuideProximity(orbCenterX, screen.width(), density)
                        if (proximity > 0.01f) {
                            lastGuideVisible = true
                            onDockGuideChanged(
                                BubbleDockGuideState(
                                    visible = true,
                                    dockLeft = nearLeft,
                                    centerY = orbCenterY,
                                    proximity = proximity,
                                    impact = 0f,
                                ),
                            )
                        } else {
                            clearDockGuide()
                        }
                    }
                    ensureLoopRunning()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                fingerDown = false
                mainHandler.removeCallbacks(longPressRunnable)
                pickupScaleSpring.target = 1f
                leanSpring.target = 0f
                if (dragging) {
                    dragging = false
                    val finalTarget = activeDismissTarget
                    activeDismissTarget = DismissTarget.None
                    onDragStateChanged(false, 0f, 0f, DismissTarget.None)
                    if (event.actionMasked == MotionEvent.ACTION_UP && finalTarget != DismissTarget.None) {
                        clearDockGuide()
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        playDismissCollapse(finalTarget)
                        return true
                    }
                    val (vx, vy) =
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            dragVelocity.releaseVelocity(now)
                        } else {
                            0f to 0f
                        }
                    startThrowDock(vx, vy)
                } else if (event.actionMasked == MotionEvent.ACTION_UP && !longPressTriggered) {
                    if (wokeFromHiddenOnDown) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        wakeFromIdle(immediate = false)
                        scheduleIdleHide()
                    } else {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        performClick()
                    }
                } else {
                    scheduleIdleHide()
                }
                ensureLoopRunning()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun startThrowDock(
        vx: Float,
        vy: Float,
    ) {
        val screen = screenBoundsProvider()
        val (topInset, bottomInset) = verticalInsetsProvider()
        val plan =
            BubbleChoreography.planThrow(
                currentX = windowX.toFloat(),
                currentY = windowY.toFloat(),
                vxPxPerSec = vx,
                vyPxPerSec = vy,
                bubbleW = width,
                bubbleH = height,
                screenW = screen.width(),
                screenH = screen.height(),
                density = density,
                marginPx = frameMarginPx,
                topInsetPx = topInset.coerceAtLeast(frameMarginPx),
                bottomInsetPx = bottomInset.coerceAtLeast(frameMarginPx),
            )
        dockedLeft = plan.dockLeft
        restWindowX = plan.targetX.roundToInt()
        restWindowY = plan.targetY.roundToInt()
        pendingImmediateTuck = plan.immediateTuck && !needsAttention() && !expanded
        onPositionCommitted(plan.dockLeft, plan.yFraction)

        if (pendingImmediateTuck) {
            clearDockGuide()
            settling = false
            applyWindowPosition(windowX, restWindowY, notifyVisual = false)
            startIdleWithdraw()
            return
        }

        val maxVx = BubbleChoreography.MAX_THROW_SPEED_X_DP * density
        val maxVy = BubbleChoreography.MAX_THROW_SPEED_Y_DP * density
        dockSpringX.value = windowX.toFloat()
        dockSpringX.velocity = vx.coerceIn(-maxVx, maxVx)
        dockSpringX.target = plan.targetX
        dockSpringY.value = windowY.toFloat()
        dockSpringY.velocity = vy.coerceIn(-maxVy, maxVy)
        dockSpringY.target = plan.targetY
        settling = true
        dockContactFired = false
        dockPressure = 0f
        notifyOrbVisualChanged(force = true)
        ensureLoopRunning()
    }

    private fun stepDockSettling(dt: Float) {
        val doneX =
            dockSpringX.step(
                dtSec = dt,
                dampingRatio = BubbleChoreography.DOCK_SPRING_DAMPING,
                stiffness = BubbleChoreography.DOCK_SPRING_STIFFNESS,
                positionEps = 0.4f,
                velocityEps = 2.0f,
            )
        val doneY =
            dockSpringY.step(
                dtSec = dt,
                dampingRatio = BubbleChoreography.DOCK_SPRING_DAMPING,
                stiffness = BubbleChoreography.DOCK_SPRING_STIFFNESS,
                positionEps = 0.4f,
                velocityEps = 2.0f,
            )

        val pressure =
            BubbleChoreography.dockPressureFromOvershoot(
                currentX = dockSpringX.value,
                targetX = dockSpringX.target,
                dockLeft = dockedLeft,
                density = density,
            )
        dockPressure = pressure
        if (pressure > 0.04f && !dockContactFired) {
            dockContactFired = true
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }

        val screen = screenBoundsProvider()
        val clampedDrawX =
            if (dockedLeft) {
                dockSpringX.value.coerceAtLeast(dockSpringX.target - 3f * density)
            } else {
                dockSpringX.value.coerceAtMost(dockSpringX.target + 3f * density)
            }
        val (nearLeft, proximity) =
            BubbleChoreography.edgeGuideProximity(
                orbCenterX = clampedDrawX + width * 0.5f,
                screenW = screen.width(),
                density = density,
            )
        if (proximity > 0.01f || pressure > 0.01f) {
            lastGuideVisible = true
            onDockGuideChanged(
                BubbleDockGuideState(
                    visible = true,
                    dockLeft = if (pressure > 0.01f) dockedLeft else nearLeft,
                    centerY = dockSpringY.value + height * 0.5f,
                    proximity = proximity.coerceAtLeast(if (pressure > 0.01f) 1f else 0f),
                    impact = pressure,
                ),
            )
        }

        applyWindowPosition(clampedDrawX.roundToInt(), dockSpringY.value.roundToInt(), notifyVisual = false)

        if (doneX && doneY) {
            settling = false
            dockPressure = 0f
            restWindowX = dockSpringX.target.roundToInt()
            restWindowY = dockSpringY.target.roundToInt()
            applyWindowPosition(restWindowX, restWindowY, notifyVisual = true)
            clearDockGuide()
            scheduleIdleHide()
        }
    }

    private fun interruptDock() {
        if (!settling) return
        settling = false
        dockPressure = 0f
        clearDockGuide()
    }

    private fun playDismissCollapse(target: DismissTarget) {
        dismissCollapsing = true
        notifyOrbVisualChanged(force = true)
        animate().cancel()
        animate()
            .scaleX(0.22f)
            .scaleY(0.22f)
            .alpha(0f)
            .setDuration(BubbleChoreography.DISMISS_COLLAPSE_MS)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                onDragReleasedOnTarget(target)
            }
            .start()
    }

    private fun isIdleHidden(): Boolean =
        idleMode == IdleMode.Withdrawing || idleMode == IdleMode.Hidden || idleMode == IdleMode.Reminding

    private fun canStartIdleHide(): Boolean =
        isAttachedToWindow &&
            !expanded &&
            !dragging &&
            !settling &&
            !fingerDown &&
            !dismissCollapsing &&
            !needsAttention()

    private fun scheduleIdleHide() {
        mainHandler.removeCallbacks(idleHideRunnable)
        mainHandler.removeCallbacks(idleReminderRunnable)
        if (canStartIdleHide() && idleMode == IdleMode.Rest) {
            mainHandler.postDelayed(idleHideRunnable, BubbleChoreography.IDLE_AFTER_MS)
        }
    }

    private fun scheduleIdleHideIfUnscheduled() {
        if (!mainHandler.hasCallbacks(idleHideRunnable) && canStartIdleHide() && idleMode == IdleMode.Rest) {
            mainHandler.postDelayed(idleHideRunnable, BubbleChoreography.IDLE_AFTER_MS)
        }
    }

    private fun startIdleWithdraw() {
        mainHandler.removeCallbacks(idleHideRunnable)
        mainHandler.removeCallbacks(idleReminderRunnable)
        reminderIndex = 0
        if (isAnimatorDisabled()) {
            idleMode = IdleMode.Hidden
            idlePose = BubbleChoreography.IDLE_HIDDEN
            applyIdleWindowPosition()
            notifyOrbVisualChanged(force = true)
            invalidate()
            return
        }
        val currentOutwardPx = if (dockedLeft) (restWindowX - windowX) else (windowX - restWindowX)
        val currentOutwardDp = (currentOutwardPx / density).coerceIn(0f, BubbleChoreography.IDLE_DEPTH_DP)
        val initialElapsedMs = ((currentOutwardDp / BubbleChoreography.IDLE_DEPTH_DP) * 520f).toLong()
        idleMode = IdleMode.Withdrawing
        idlePhaseStartMs = SystemClock.uptimeMillis() - initialElapsedMs
        idlePose = BubbleChoreography.idleWithdrawPose(initialElapsedMs.toFloat())
        notifyOrbVisualChanged(force = true)
        ensureLoopRunning()
    }

    private fun wakeFromIdle(immediate: Boolean) {
        mainHandler.removeCallbacks(idleHideRunnable)
        mainHandler.removeCallbacks(idleReminderRunnable)
        if (idleMode == IdleMode.Rest) return
        if (immediate || isAnimatorDisabled()) {
            idleMode = IdleMode.Rest
            idlePose = BubbleChoreography.IDLE_REST
            applyIdleWindowPosition()
            notifyOrbVisualChanged(force = true)
            invalidate()
            return
        }
        idleWakeFrom = idlePose
        idleMode = IdleMode.Waking
        idlePhaseStartMs = SystemClock.uptimeMillis()
        ensureLoopRunning()
    }

    private fun takeOverIdleForDrag() {
        mainHandler.removeCallbacks(idleHideRunnable)
        mainHandler.removeCallbacks(idleReminderRunnable)
        if (idleMode == IdleMode.Rest) return
        val detachMeniscus =
            if (idlePose.outwardDp > BubbleChoreography.EDGE_MARGIN_DP) {
                BubbleChoreography.WAKE_FLASH
            } else {
                idlePose.meniscus
            }
        idleWakeFrom = idlePose.copy(outwardDp = 0f, meniscus = detachMeniscus)
        idleMode = IdleMode.Waking
        idlePhaseStartMs = SystemClock.uptimeMillis()
        dragStartWindowX = windowX.toFloat()
        dragStartWindowY = windowY.toFloat()
        fingerWindowX = dragStartWindowX
        fingerWindowY = dragStartWindowY
    }

    private fun stepIdleMotion() {
        val now = SystemClock.uptimeMillis()
        when (idleMode) {
            IdleMode.Rest, IdleMode.Hidden -> Unit
            IdleMode.Withdrawing -> {
                val elapsed = (now - idlePhaseStartMs).coerceAtLeast(0L).toFloat()
                idlePose = BubbleChoreography.idleWithdrawPose(elapsed)
                applyIdleWindowPosition()
                if (elapsed >= BubbleChoreography.IDLE_WITHDRAW_MS) {
                    idleMode = IdleMode.Hidden
                    idlePose = BubbleChoreography.IDLE_HIDDEN
                    applyIdleWindowPosition()
                    scheduleNextReminder()
                }
            }
            IdleMode.Reminding -> {
                val elapsed = (now - idlePhaseStartMs).coerceAtLeast(0L).toFloat()
                idlePose = BubbleChoreography.idleReminderPose(elapsed)
                applyIdleWindowPosition()
                if (elapsed >= BubbleChoreography.IDLE_REMINDER_MS) {
                    idleMode = IdleMode.Hidden
                    idlePose = BubbleChoreography.IDLE_HIDDEN
                    applyIdleWindowPosition()
                    scheduleNextReminder()
                }
            }
            IdleMode.Waking -> {
                val elapsed = (now - idlePhaseStartMs).coerceAtLeast(0L).toFloat()
                idlePose = BubbleChoreography.idleWakePose(idleWakeFrom, elapsed)
                if (!dragging && !settling) {
                    applyIdleWindowPosition()
                }
                if (elapsed >= BubbleChoreography.IDLE_WAKE_MS) {
                    idleMode = IdleMode.Rest
                    idlePose = BubbleChoreography.IDLE_REST
                    if (!dragging && !settling) {
                        applyIdleWindowPosition()
                        notifyOrbVisualChanged(force = true)
                        scheduleIdleHide()
                    }
                }
            }
        }
    }

    private fun scheduleNextReminder() {
        mainHandler.removeCallbacks(idleReminderRunnable)
        if (reminderIndex < BubbleChoreography.IDLE_REMINDER_PAUSES_MS.size) {
            val pause = BubbleChoreography.IDLE_REMINDER_PAUSES_MS[reminderIndex++]
            mainHandler.postDelayed(idleReminderRunnable, pause)
        }
    }

    private fun computeWindowXForIdlePose(
        baseX: Int,
        outwardDp: Float,
    ): Int {
        val dir = if (dockedLeft) -1f else 1f
        return (baseX + dir * outwardDp * density).roundToInt()
    }

    private fun applyIdleWindowPosition() {
        val nx = computeWindowXForIdlePose(restWindowX, idlePose.outwardDp)
        val ny = restWindowY
        if (nx != windowX || ny != windowY) {
            applyWindowPosition(nx, ny, notifyVisual = false)
        }
    }

    private fun clearDockGuide() {
        if (!lastGuideVisible) return
        lastGuideVisible = false
        onDockGuideChanged(BubbleDockGuideState(visible = false))
    }

    private fun needsAttention(): Boolean =
        state.heldForChat || state.pendingApproval != null || state.pendingQuestion != null

    private fun setRingAnimating(enabled: Boolean) {
        if (ringSpinning == enabled) return
        ringSpinning = enabled
        if (enabled && isAttachedToWindow) {
            ensureLoopRunning()
        }
    }

    private fun ensureLoopRunning() {
        if (loopRunning) return
        loopRunning = true
        lastFrameNs = 0L
        if (isAttachedToWindow) {
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    private fun stopLoop() {
        loopRunning = false
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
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

    private fun ensureMeniscusShader() {
        if (meniscusShader != null && !meniscusDirty) return
        val halo = GeminiEdgeShaders.rgbToColor(stops.c2)
        val haloSemi = Color.argb(153, Color.red(halo), Color.green(halo), Color.blue(halo))
        meniscusShader =
            RadialGradient(
                0f,
                0f,
                1f,
                intArrayOf(Color.WHITE, haloSemi, Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        meniscusDirty = false
    }

    private fun applyWindowPosition(
        x: Int,
        y: Int,
        notifyVisual: Boolean,
    ) {
        windowX = x
        windowY = y
        onMoveWindow(x, y)
        reportMaskRect()
        updateSystemGestureExclusion()
        if (notifyVisual) {
            notifyOrbVisualChanged(force = true)
        }
    }

    private fun updateSystemGestureExclusion() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && width > 0 && height > 0) {
            systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
        }
    }

    private fun notifyOrbVisualChanged(force: Boolean = false) {
        val eligible = isSubtitleEligible
        if (!force && lastReportedSubtitleEligible == eligible) return
        lastReportedSubtitleEligible = eligible
        onOrbVisualChanged(windowX, windowY, dockedLeft, eligible)
    }

    private fun reportMaskRect() {
        if (width <= 0 || height <= 0) return
        onMaskRectChanged(Rect(windowX, windowY, windowX + width, windowY + height))
    }

    private fun isAnimatorDisabled(): Boolean =
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)

    private enum class IdleMode {
        Rest,
        Withdrawing,
        Hidden,
        Reminding,
        Waking,
    }

    companion object {
        private const val LONG_PRESS_MS = 380L
    }
}
