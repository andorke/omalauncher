package dev.omalauncher.system.devicecontrol.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Choreographer
import android.view.View
import androidx.core.content.ContextCompat
import dev.omalauncher.R
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class DismissTarget {
    None,
    Hide,
    Stop,
}

data class DismissTargetHit(
    val target: DismissTarget,
    val centerX: Float = 0f,
    val centerY: Float = 0f,
)

object DismissTargetZone {
    fun centers(
        screenW: Int,
        screenH: Int,
        density: Float,
        bottomInsetPx: Int,
    ): Pair<Pair<Float, Float>, Pair<Float, Float>> {
        val cx = screenW * 0.5f
        val offset = 64f * density
        val y = (screenH - bottomInsetPx - 72f * density).coerceAtLeast(80f * density)
        return (cx - offset to y) to (cx + offset to y)
    }

    fun hitTest(
        orbCenterX: Float,
        orbCenterY: Float,
        screenW: Int,
        screenH: Int,
        density: Float,
        bottomInsetPx: Int,
    ): DismissTargetHit =
        hitTestWithHysteresis(
            orbCenterX = orbCenterX,
            orbCenterY = orbCenterY,
            currentTarget = DismissTarget.None,
            screenW = screenW,
            screenH = screenH,
            density = density,
            bottomInsetPx = bottomInsetPx,
        )

    fun hitTestWithHysteresis(
        orbCenterX: Float,
        orbCenterY: Float,
        currentTarget: DismissTarget,
        screenW: Int,
        screenH: Int,
        density: Float,
        bottomInsetPx: Int,
    ): DismissTargetHit {
        if (screenW <= 0 || screenH <= 0) return DismissTargetHit(DismissTarget.None)
        val (hideCenter, stopCenter) = centers(screenW, screenH, density, bottomInsetPx)
        val enterRadius = BubbleChoreography.DISMISS_ENTER_RADIUS_DP * density
        val escapeRadius = BubbleChoreography.DISMISS_ESCAPE_RADIUS_DP * density
        val distHide = hypot((orbCenterX - hideCenter.first).toDouble(), (orbCenterY - hideCenter.second).toDouble()).toFloat()
        val distStop = hypot((orbCenterX - stopCenter.first).toDouble(), (orbCenterY - stopCenter.second).toDouble()).toFloat()
        return when (currentTarget) {
            DismissTarget.Stop -> {
                when {
                    distHide <= enterRadius && distHide < distStop ->
                        DismissTargetHit(DismissTarget.Hide, hideCenter.first, hideCenter.second)
                    distStop <= escapeRadius ->
                        DismissTargetHit(DismissTarget.Stop, stopCenter.first, stopCenter.second)
                    else -> DismissTargetHit(DismissTarget.None)
                }
            }
            DismissTarget.Hide -> {
                when {
                    distStop <= enterRadius && distStop < distHide ->
                        DismissTargetHit(DismissTarget.Stop, stopCenter.first, stopCenter.second)
                    distHide <= escapeRadius ->
                        DismissTargetHit(DismissTarget.Hide, hideCenter.first, hideCenter.second)
                    else -> DismissTargetHit(DismissTarget.None)
                }
            }
            DismissTarget.None -> {
                when {
                    distStop <= enterRadius && distStop <= distHide ->
                        DismissTargetHit(DismissTarget.Stop, stopCenter.first, stopCenter.second)
                    distHide <= enterRadius ->
                        DismissTargetHit(DismissTarget.Hide, hideCenter.first, hideCenter.second)
                    else -> DismissTargetHit(DismissTarget.None)
                }
            }
        }
    }
}

class BubbleDismissOverlayView(
    context: Context,
    private val onIdleFullyHidden: () -> Unit = {},
) : View(context) {
    private val density = resources.displayMetrics.density
    private val hideLabel = context.getString(R.string.device_control_bubble_hide)
    private val stopLabel = context.getString(R.string.device_control_stop)
    private val hideIcon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_vd_hide)?.mutate()
    private val stopIcon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_vd_stop)?.mutate()

    private var bottomInsetPx = (24f * density).roundToInt()
    private var activeTarget = DismissTarget.None
    private var dismissTargetsWanted = false
    private var reveal = 0f
    private var hideHot = 0f
    private var stopHot = 0f

    private var guideState = BubbleDockGuideState()
    private var guideAlpha = 0f
    private var guideImpact = 0f
    private var accentRgb = floatArrayOf(0.478f, 0.635f, 0.969f)

    private var loopRunning = false
    private var lastFrameNs = 0L
    private var scrimShader: LinearGradient? = null
    private var scrimH = 0

    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * density
        }
    private val labelPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(236, 241, 250)
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11.5f, resources.displayMetrics)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val railRect = RectF()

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

                val targetReveal = if (dismissTargetsWanted) 1f else 0f
                val revealSpeed = if (dismissTargetsWanted) 6.5f else 8.0f
                reveal = moveToward(reveal, targetReveal, dt * revealSpeed)

                val targetHideHot = if (dismissTargetsWanted && activeTarget == DismissTarget.Hide) 1f else 0f
                val targetStopHot = if (dismissTargetsWanted && activeTarget == DismissTarget.Stop) 1f else 0f
                hideHot = moveToward(hideHot, targetHideHot, dt * 8.5f)
                stopHot = moveToward(stopHot, targetStopHot, dt * 8.5f)

                val targetGuideAlpha = if (guideState.visible) guideState.proximity.coerceIn(0f, 1f) else 0f
                val guideAlphaSpeed = if (targetGuideAlpha > guideAlpha) 9.0f else 5.2f
                guideAlpha = moveToward(guideAlpha, targetGuideAlpha, dt * guideAlphaSpeed)

                val targetImpact = if (guideState.visible) guideState.impact.coerceIn(0f, 1f) else 0f
                val impactSpeed = if (targetImpact > guideImpact) 18.0f else 4.2f
                guideImpact = moveToward(guideImpact, targetImpact, dt * impactSpeed)

                invalidate()

                val settled =
                    abs(reveal - targetReveal) < 0.004f &&
                        abs(hideHot - targetHideHot) < 0.004f &&
                        abs(stopHot - targetStopHot) < 0.004f &&
                        abs(guideAlpha - targetGuideAlpha) < 0.004f &&
                        abs(guideImpact - targetImpact) < 0.004f
                if (settled) {
                    reveal = targetReveal
                    hideHot = targetHideHot
                    stopHot = targetStopHot
                    guideAlpha = targetGuideAlpha
                    guideImpact = targetImpact
                    stopLoop()
                    if (!dismissTargetsWanted && !guideState.visible && reveal <= 0.005f && guideAlpha <= 0.005f) {
                        onIdleFullyHidden()
                    }
                    return
                }
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setBottomInset(insetPx: Int) {
        bottomInsetPx = insetPx.coerceAtLeast(0)
        invalidate()
    }

    fun setAccentRgb(rgb: FloatArray) {
        if (rgb.size >= 3) {
            accentRgb = floatArrayOf(rgb[0], rgb[1], rgb[2])
            invalidate()
        }
    }

    fun setActiveTarget(target: DismissTarget) {
        if (activeTarget == target) return
        activeTarget = target
        startLoop()
    }

    fun setDockGuide(state: BubbleDockGuideState) {
        guideState = state
        if (state.visible && state.impact > guideImpact) {
            guideImpact = state.impact
        }
        startLoop()
    }

    fun animateIn() {
        dismissTargetsWanted = true
        startLoop()
    }

    fun fadeOutDismissTargets() {
        dismissTargetsWanted = false
        activeTarget = DismissTarget.None
        startLoop()
    }

    fun stopImmediately() {
        stopLoop()
        dismissTargetsWanted = false
        guideState = BubbleDockGuideState()
        reveal = 0f
        hideHot = 0f
        stopHot = 0f
        guideAlpha = 0f
        guideImpact = 0f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (loopRunning) {
            lastFrameNs = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return

        if (guideAlpha > 0.01f) {
            drawDockGuide(canvas)
        }

        if (reveal <= 0.01f) return
        if (scrimShader == null || scrimH != height) {
            scrimH = height
            scrimShader =
                LinearGradient(
                    0f,
                    height - 230f * density,
                    0f,
                    height.toFloat(),
                    Color.TRANSPARENT,
                    Color.argb(195, 6, 8, 14),
                    Shader.TileMode.CLAMP,
                )
        }
        scrimPaint.shader = scrimShader
        scrimPaint.alpha = (reveal * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawRect(0f, (height - 230f * density).coerceAtLeast(0f), width.toFloat(), height.toFloat(), scrimPaint)

        val (hideCenter, stopCenter) = DismissTargetZone.centers(width, height, density, bottomInsetPx)
        val slideOffset = (1f - reveal) * 44f * density

        drawZone(
            canvas = canvas,
            cx = hideCenter.first,
            cy = hideCenter.second + slideOffset,
            hotProgress = hideHot,
            isStop = false,
            icon = hideIcon,
            label = hideLabel,
        )
        drawZone(
            canvas = canvas,
            cx = stopCenter.first,
            cy = stopCenter.second + slideOffset,
            hotProgress = stopHot,
            isStop = true,
            icon = stopIcon,
            label = stopLabel,
        )
    }

    private fun drawDockGuide(canvas: Canvas) {
        val alpha = guideAlpha.coerceIn(0f, 1f)
        val impact = guideImpact.coerceIn(0f, 1f)
        val cy = guideState.centerY.coerceIn(40f * density, (height - 40f * density).coerceAtLeast(40f * density))
        val edgeX = if (guideState.dockLeft) 0f else width.toFloat()

        val baseR = (accentRgb[0] * 255f).roundToInt().coerceIn(0, 255)
        val baseG = (accentRgb[1] * 255f).roundToInt().coerceIn(0, 255)
        val baseB = (accentRgb[2] * 255f).roundToInt().coerceIn(0, 255)
        val whiteMix = 0.6f * impact
        val mixR = (baseR + (255 - baseR) * whiteMix).roundToInt().coerceIn(0, 255)
        val mixG = (baseG + (255 - baseG) * whiteMix).roundToInt().coerceIn(0, 255)
        val mixB = (baseB + (255 - baseB) * whiteMix).roundToInt().coerceIn(0, 255)

        val haloRadius = (52f + 12f * impact) * density
        val haloAlpha = ((0.30f + 0.34f * impact) * alpha * 255f).roundToInt().coerceIn(0, 255)
        haloPaint.shader =
            RadialGradient(
                edgeX,
                cy,
                haloRadius.coerceAtLeast(1f),
                intArrayOf(
                    Color.argb(haloAlpha, mixR, mixG, mixB),
                    Color.argb((haloAlpha * 0.35f).roundToInt(), baseR, baseG, baseB),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        canvas.drawCircle(edgeX, cy, haloRadius, haloPaint)

        val railWidth = 3f * density
        val railHeight = (42f + 20f * alpha + 12f * impact) * density
        val left = if (guideState.dockLeft) 0f else (width - railWidth)
        railRect.set(left, cy - railHeight * 0.5f, left + railWidth, cy + railHeight * 0.5f)
        val railAlpha = ((0.55f + 0.45f * impact) * alpha * 255f).roundToInt().coerceIn(0, 255)
        railPaint.color = Color.argb(railAlpha, mixR, mixG, mixB)
        canvas.drawRoundRect(railRect, railWidth * 0.5f, railWidth * 0.5f, railPaint)
    }

    private fun drawZone(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        hotProgress: Float,
        isStop: Boolean,
        icon: Drawable?,
        label: String,
    ) {
        val baseRadius = 26f * density
        val radius = baseRadius * (1f + 0.18f * hotProgress)

        if (hotProgress > 0.02f) {
            val auraR = radius * 1.95f
            val auraAlpha = (reveal * hotProgress * (if (isStop) 128f else 92f)).roundToInt().coerceIn(0, 255)
            val auraColor =
                if (isStop) {
                    Color.argb(auraAlpha, 239, 68, 68)
                } else {
                    Color.argb(auraAlpha, 96, 165, 250)
                }
            haloPaint.shader =
                RadialGradient(
                    cx,
                    cy,
                    auraR.coerceAtLeast(1f),
                    intArrayOf(auraColor, Color.TRANSPARENT),
                    floatArrayOf(0.25f, 1f),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawCircle(cx, cy, auraR, haloPaint)
        }

        val fillR = lerpInt(14, if (isStop) 239 else 58, hotProgress)
        val fillG = lerpInt(18, if (isStop) 68 else 76, hotProgress)
        val fillB = lerpInt(28, if (isStop) 68 else 108, hotProgress)
        fillPaint.color = Color.argb((reveal * lerpFloat(228f, 240f, hotProgress)).roundToInt().coerceIn(0, 255), fillR, fillG, fillB)
        canvas.drawCircle(cx, cy, radius, fillPaint)

        val strokeColor =
            if (isStop) {
                Color.argb(
                    (reveal * lerpFloat(185f, 255f, hotProgress)).roundToInt().coerceIn(0, 255),
                    lerpInt(239, 254, hotProgress),
                    lerpInt(68, 202, hotProgress),
                    lerpInt(68, 202, hotProgress),
                )
            } else {
                Color.argb(
                    (reveal * lerpFloat(95f, 250f, hotProgress)).roundToInt().coerceIn(0, 255),
                    lerpInt(255, 226, hotProgress),
                    lerpInt(255, 232, hotProgress),
                    lerpInt(255, 240, hotProgress),
                )
            }
        strokePaint.color = strokeColor
        canvas.drawCircle(cx, cy, radius, strokePaint)

        icon?.let { d ->
            val half = ((11.5f * (1f - 0.20f * hotProgress)) * density).roundToInt()
            val tint =
                when {
                    hotProgress > 0.5f -> Color.WHITE
                    isStop -> Color.rgb(252, 165, 165)
                    else -> Color.rgb(212, 220, 236)
                }
            d.setTint(tint)
            d.alpha = (reveal * 255f).roundToInt().coerceIn(0, 255)
            d.setBounds((cx - half).roundToInt(), (cy - half).roundToInt(), (cx + half).roundToInt(), (cy + half).roundToInt())
            d.draw(canvas)
        }

        labelPaint.alpha = (reveal * lerpFloat(210f, 255f, hotProgress)).roundToInt().coerceIn(0, 255)
        canvas.drawText(label, cx, cy + radius + 16f * density, labelPaint)
    }

    private fun startLoop() {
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

    private fun moveToward(
        current: Float,
        target: Float,
        maxDelta: Float,
    ): Float =
        when {
            current < target -> (current + maxDelta).coerceAtMost(target)
            current > target -> (current - maxDelta).coerceAtLeast(target)
            else -> target
        }

    private fun lerpFloat(
        a: Float,
        b: Float,
        t: Float,
    ): Float = a + (b - a) * t

    private fun lerpInt(
        a: Int,
        b: Int,
        t: Float,
    ): Int = (a + (b - a) * t).roundToInt().coerceIn(0, 255)
}
