package dev.omalauncher.system.devicecontrol.overlay

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Choreographer
import android.view.RoundedCorner
import android.view.View
import android.view.WindowInsets
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.OverlayPalette
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class VirtualLaunchSample(
    val phase: Int,
    val elapsedMs: Long,
    val edgeTraceProgress: Float,
    val edgeGlowAlpha: Float,
    val sweepYFraction: Float,
    val sweepAlpha: Float,
    val twinVisible: Boolean,
    val twinScale: Float,
    val twinAlpha: Float,
    val twinRotationY: Float,
    val twinRotationZ: Float,
    val twinShiftXFraction: Float,
    val twinShiftYFraction: Float,
    val tapPulseProgress: Float,
    val tapVisible: Boolean,
    val captionAlpha: Float,
    val captionOffsetFraction: Float,
    val captionScale: Float,
    val finished: Boolean,
)

object VirtualScreenLaunchTimeline {
    const val PHASE1_END_MS = 550L
    const val PHASE2_END_MS = 1100L
    const val PHASE3_END_MS = 2250L
    const val TOTAL_DURATION_MS = 2700L
    const val CAPTION_ENTER_START_MS = 260L
    const val CAPTION_ENTER_END_MS = 680L

    fun sample(elapsedMs: Long): VirtualLaunchSample {
        val ms = elapsedMs.coerceAtLeast(0L)
        val (captionAlpha, captionOffsetFraction, captionScale) = sampleCaption(ms)
        if (ms < PHASE1_END_MS) {
            val t = (ms / PHASE1_END_MS.toFloat()).coerceIn(0f, 1f)
            val eased = easeOutCubic(t)
            return VirtualLaunchSample(
                phase = 1,
                elapsedMs = ms,
                edgeTraceProgress = eased,
                edgeGlowAlpha = smoothstep(0f, 0.18f, t),
                sweepYFraction = 1f - eased * 0.62f,
                sweepAlpha = sin(t * PI).toFloat() * 0.55f,
                twinVisible = false,
                twinScale = 1f,
                twinAlpha = 0f,
                twinRotationY = 0f,
                twinRotationZ = 0f,
                twinShiftXFraction = 0f,
                twinShiftYFraction = 0f,
                tapPulseProgress = 0f,
                tapVisible = false,
                captionAlpha = captionAlpha,
                captionOffsetFraction = captionOffsetFraction,
                captionScale = captionScale,
                finished = false,
            )
        }
        if (ms < PHASE2_END_MS) {
            val t = ((ms - PHASE1_END_MS) / (PHASE2_END_MS - PHASE1_END_MS).toFloat()).coerceIn(0f, 1f)
            val eased = easeInOutCubic(t)
            return VirtualLaunchSample(
                phase = 2,
                elapsedMs = ms,
                edgeTraceProgress = 1f,
                edgeGlowAlpha = (1f - t * 0.72f).coerceAtLeast(0f),
                sweepYFraction = 0.38f,
                sweepAlpha = 0f,
                twinVisible = true,
                twinScale = lerp(1.0f, 0.30f, eased),
                twinAlpha = smoothstep(0f, 0.22f, t),
                twinRotationY = lerp(0f, -16f, eased),
                twinRotationZ = lerp(0f, 3f, eased),
                twinShiftXFraction = lerp(0f, 0.24f, eased),
                twinShiftYFraction = lerp(0f, -0.22f, eased),
                tapPulseProgress = 0f,
                tapVisible = false,
                captionAlpha = captionAlpha,
                captionOffsetFraction = captionOffsetFraction,
                captionScale = captionScale,
                finished = false,
            )
        }
        if (ms < PHASE3_END_MS) {
            val t = ((ms - PHASE2_END_MS) / (PHASE3_END_MS - PHASE2_END_MS).toFloat()).coerceIn(0f, 1f)
            val hover = sin(t * PI).toFloat() * 0.012f
            return VirtualLaunchSample(
                phase = 3,
                elapsedMs = ms,
                edgeTraceProgress = 1f,
                edgeGlowAlpha = (0.28f * (1f - t)).coerceAtLeast(0f),
                sweepYFraction = 0.38f,
                sweepAlpha = 0f,
                twinVisible = true,
                twinScale = 0.30f,
                twinAlpha = 1f,
                twinRotationY = -16f,
                twinRotationZ = 3f,
                twinShiftXFraction = 0.24f,
                twinShiftYFraction = -0.22f - hover,
                tapPulseProgress = t,
                tapVisible = true,
                captionAlpha = captionAlpha,
                captionOffsetFraction = captionOffsetFraction,
                captionScale = captionScale,
                finished = false,
            )
        }
        val t = ((ms - PHASE3_END_MS) / (TOTAL_DURATION_MS - PHASE3_END_MS).toFloat()).coerceIn(0f, 1f)
        val eased = easeInCubic(t)
        val finished = ms >= TOTAL_DURATION_MS
        return VirtualLaunchSample(
            phase = 4,
            elapsedMs = ms,
            edgeTraceProgress = 1f,
            edgeGlowAlpha = 0f,
            sweepYFraction = 0.38f,
            sweepAlpha = 0f,
            twinVisible = !finished,
            twinScale = lerp(0.30f, 0.16f, eased),
            twinAlpha = (1f - eased).coerceIn(0f, 1f),
            twinRotationY = lerp(-16f, -8f, eased),
            twinRotationZ = lerp(3f, 0f, eased),
            twinShiftXFraction = lerp(0.24f, 0.28f, eased),
            twinShiftYFraction = lerp(-0.22f, -0.44f, eased),
            tapPulseProgress = 1f,
            tapVisible = false,
            captionAlpha = captionAlpha,
            captionOffsetFraction = captionOffsetFraction,
            captionScale = captionScale,
            finished = finished,
        )
    }

    private fun sampleCaption(ms: Long): Triple<Float, Float, Float> {
        if (ms <= CAPTION_ENTER_START_MS) {
            return Triple(0f, 1f, 0.94f)
        }
        if (ms < CAPTION_ENTER_END_MS) {
            val t = ((ms - CAPTION_ENTER_START_MS) / (CAPTION_ENTER_END_MS - CAPTION_ENTER_START_MS).toFloat()).coerceIn(0f, 1f)
            val eased = easeOutCubic(t)
            return Triple(
                smoothstep(0f, 1f, t),
                lerp(1f, 0f, eased),
                lerp(0.94f, 1f, eased),
            )
        }
        if (ms < PHASE3_END_MS) {
            return Triple(1f, 0f, 1f)
        }
        if (ms >= TOTAL_DURATION_MS) {
            return Triple(0f, -1.2f, 0.96f)
        }
        val t = ((ms - PHASE3_END_MS) / (TOTAL_DURATION_MS - PHASE3_END_MS).toFloat()).coerceIn(0f, 1f)
        val eased = easeInCubic(t)
        return Triple(
            (1f - eased).coerceIn(0f, 1f),
            lerp(0f, -1.2f, eased),
            lerp(1f, 0.96f, eased),
        )
    }

    private fun lerp(
        a: Float,
        b: Float,
        t: Float,
    ): Float = a + (b - a) * t

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t
        return 1f - inv * inv * inv
    }

    private fun easeInCubic(t: Float): Float = t * t * t

    private fun easeInOutCubic(t: Float): Float =
        if (t < 0.5f) {
            4f * t * t * t
        } else {
            val f = -2f * t + 2f
            1f - (f * f * f) * 0.5f
        }

    private fun smoothstep(
        edge0: Float,
        edge1: Float,
        x: Float,
    ): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

class VirtualScreenLaunchOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private var cornerRadiusPx = 36f * density
    private val launchLabel = context.getString(R.string.device_control_virtual_screen_launch)
    private val launchHint = context.getString(R.string.device_control_virtual_screen_launch_hint)
    private var goalText = ""
    private var captionLayoutWidth = 0
    private var captionGoalLayout: StaticLayout? = null
    private var captionHintLayout: StaticLayout? = null
    private var captionLayoutDirty = true

    private var palette = OverlayPalette.Aurora
    private var themeAccentRgb = floatArrayOf(0.478f, 0.635f, 0.969f)
    private var paletteStops = GeminiEdgeShaders.resolvePalette(palette, themeAccentRgb)

    private var running = false
    private var completed = false
    private var startNs = 0L
    private var currentSample = VirtualScreenLaunchTimeline.sample(0L)
    private var onCompleteCallback: (() -> Unit)? = null

    private val leftHalfPath = Path()
    private val rightHalfPath = Path()
    private val leftSegmentPath = Path()
    private val rightSegmentPath = Path()
    private val leftMeasure = PathMeasure()
    private val rightMeasure = PathMeasure()
    private val pathRect = RectF()
    private var pathsBuiltW = 0
    private var pathsBuiltH = 0
    private var pathsBuiltR = -1f

    private var edgeGradient: SweepGradient? = null
    private var sweepGradient: LinearGradient? = null
    private var gradientW = 0
    private var gradientH = 0
    private var gradientDirty = true
    private val gradientMatrix = Matrix()
    private val sweepMatrix = Matrix()

    private val edgeHaloPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 20f * density
            maskFilter = BlurMaskFilter(18f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val edgeCrispPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 4.2f * density
        }
    private val sweepPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    private val sweepPath = Path()

    private val camera = Camera()
    private val cameraMatrix = Matrix()
    private val twinRect = RectF()
    private val skeletonRect = RectF()

    private val twinFillPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(218, 18, 22, 34)
        }
    private val twinSheenPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    private val twinBorderHaloPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 14f * density
            maskFilter = BlurMaskFilter(12f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val twinBorderCrispPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.2f * density
        }
    private val skeletonBarPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(68, 238, 240, 246)
        }
    private val skeletonAccentPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(95, 77, 142, 255)
        }
    private val labelPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210, 238, 240, 246)
            textSize = 24f * density
            textAlign = Paint.Align.CENTER
        }
    private val tapRingPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4.5f * density
            color = Color.rgb(77, 142, 255)
        }
    private val tapDotPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }

    private val captionRect = RectF()
    private val sparklePath = Path()
    private val captionSheenMatrix = Matrix()
    private val captionSheenShader =
        LinearGradient(
            0f,
            0f,
            0f,
            1f,
            Color.WHITE,
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
    private val captionHaloPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 10f * density
            maskFilter = BlurMaskFilter(14f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val captionFillPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(232, 14, 18, 30)
        }
    private val captionSheenPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = captionSheenShader
        }
    private val captionBorderPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * density
        }
    private val captionSparklePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    private val captionEyebrowPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12.5f, resources.displayMetrics)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.05f
            textAlign = Paint.Align.LEFT
        }
    private val captionGoalPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(245, 248, 255)
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16.5f, resources.displayMetrics)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    private val captionHintPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(174, 188, 214)
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12.5f, resources.displayMetrics)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }

    private val frameCallback =
        object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!running) return
                if (startNs == 0L) {
                    startNs = frameTimeNanos
                }
                val elapsedMs = ((frameTimeNanos - startNs) / 1_000_000L).coerceAtLeast(0L)
                currentSample = VirtualScreenLaunchTimeline.sample(elapsedMs)
                invalidate()
                if (currentSample.finished) {
                    finishNow()
                } else {
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }
        }

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setGoal(goal: String) {
        val normalized = normalizeLaunchGoal(goal)
        if (goalText == normalized) return
        goalText = normalized
        captionLayoutDirty = true
        invalidate()
    }

    fun setPalette(
        palette: OverlayPalette,
        themeAccentRgb: FloatArray,
    ) {
        if (this.palette == palette && this.themeAccentRgb.contentEquals(themeAccentRgb)) return
        this.palette = palette
        this.themeAccentRgb = themeAccentRgb.copyOf()
        paletteStops = GeminiEdgeShaders.resolvePalette(palette, this.themeAccentRgb)
        gradientDirty = true
        invalidate()
    }

    fun start(onComplete: () -> Unit) {
        stopImmediately()
        completed = false
        onCompleteCallback = onComplete
        if (isAnimatorDisabled()) {
            Handler(Looper.getMainLooper()).post { finishNow() }
            return
        }
        startNs = 0L
        currentSample = VirtualScreenLaunchTimeline.sample(0L)
        running = true
        if (isAttachedToWindow) {
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
        invalidate()
    }

    fun stopImmediately() {
        running = false
        startNs = 0L
        onCompleteCallback = null
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        updateCornerRadius(insets)
        return super.onApplyWindowInsets(insets)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        rootWindowInsets?.let(::updateCornerRadius)
        if (running) {
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun onDetachedFromWindow() {
        running = false
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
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
        pathsBuiltW = 0
        captionLayoutDirty = true
        if (w > 0 && h > 0) {
            twinSheenPaint.shader =
                LinearGradient(
                    0f,
                    0f,
                    w.toFloat(),
                    h * 0.65f,
                    Color.argb(46, 255, 255, 255),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || currentSample.finished) return
        ensureGeometry(w, h)
        ensureGradient(w, h)
        val gradient = edgeGradient ?: return
        val angleDeg = (currentSample.elapsedMs / 1600f) * 360f
        gradientMatrix.setRotate(angleDeg, w * 0.5f, h * 0.5f)
        gradient.setLocalMatrix(gradientMatrix)

        if (currentSample.sweepAlpha > 0.01f) {
            drawUpwardSweep(canvas, w.toFloat(), h.toFloat(), currentSample)
        }
        if (currentSample.edgeGlowAlpha > 0.01f && currentSample.edgeTraceProgress > 0.001f) {
            drawPerimeterTrace(canvas, gradient, currentSample)
        }
        if (currentSample.twinVisible && currentSample.twinAlpha > 0.01f) {
            drawMiniatureTwin(canvas, w.toFloat(), h.toFloat(), gradient, currentSample)
        }
        if (currentSample.captionAlpha > 0.01f) {
            drawLaunchCaption(canvas, w.toFloat(), h.toFloat(), gradient, currentSample)
        }
    }

    private fun drawLaunchCaption(
        canvas: Canvas,
        w: Float,
        h: Float,
        gradient: SweepGradient,
        sample: VirtualLaunchSample,
    ) {
        val alphaFactor = sample.captionAlpha.coerceIn(0f, 1f)
        val cardW = min(w * 0.84f, 344f * density).coerceAtLeast(160f * density)
        val padH = 20f * density
        val padV = 15f * density
        val contentW = (cardW - padH * 2f).roundToInt().coerceAtLeast(1)
        ensureCaptionLayouts(contentW)

        val eyebrowMetrics = captionEyebrowPaint.fontMetrics
        val eyebrowH = (eyebrowMetrics.descent - eyebrowMetrics.ascent).coerceAtLeast(1f)
        val goalLayout = captionGoalLayout
        val hintLayout = captionHintLayout
        val gapAfterEyebrow = if (goalLayout != null) 7f * density else 6f * density
        val gapAfterGoal = if (goalLayout != null && hintLayout != null) 6f * density else 0f
        val contentH =
            eyebrowH +
                (if (goalLayout != null) gapAfterEyebrow + goalLayout.height else 0f) +
                (if (hintLayout != null) (if (goalLayout != null) gapAfterGoal else gapAfterEyebrow) + hintLayout.height else 0f)
        val cardH = contentH + padV * 2f

        val cx = w * 0.5f
        val cy = h * 0.60f + sample.captionOffsetFraction * 26f * density
        val left = cx - cardW * 0.5f
        val top = cy - cardH * 0.5f
        val radius = 24f * density
        captionRect.set(left, top, left + cardW, top + cardH)

        canvas.save()
        canvas.scale(sample.captionScale, sample.captionScale, cx, cy)

        captionHaloPaint.shader = gradient
        captionHaloPaint.alpha = (alphaFactor * 115f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(captionRect, radius, radius, captionHaloPaint)

        captionFillPaint.alpha = (alphaFactor * 234f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(captionRect, radius, radius, captionFillPaint)

        captionSheenMatrix.setScale(1f, (cardH * 0.7f).coerceAtLeast(1f))
        captionSheenMatrix.postTranslate(left, top)
        captionSheenShader.setLocalMatrix(captionSheenMatrix)
        captionSheenPaint.alpha = (alphaFactor * 30f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(captionRect, radius, radius, captionSheenPaint)

        captionBorderPaint.shader = gradient
        captionBorderPaint.alpha = (alphaFactor * 238f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(captionRect, radius, radius, captionBorderPaint)

        val accentColor = blendWithWhite(paletteStops.c2, 0.35f)
        captionSparklePaint.color = accentColor
        captionSparklePaint.alpha = (alphaFactor * 255f).roundToInt().coerceIn(0, 255)
        captionEyebrowPaint.color = accentColor
        captionEyebrowPaint.alpha = (alphaFactor * 250f).roundToInt().coerceIn(0, 255)

        val sparkleRadius = 6f * density
        val sparkleGap = 7f * density
        val eyebrowTextW = captionEyebrowPaint.measureText(launchLabel)
        val rowW = sparkleRadius * 2f + sparkleGap + eyebrowTextW
        val rowStartX = cx - rowW * 0.5f
        val eyebrowTop = top + padV
        drawSparkle(canvas, rowStartX + sparkleRadius, eyebrowTop + eyebrowH * 0.5f, sparkleRadius)
        canvas.drawText(
            launchLabel,
            rowStartX + sparkleRadius * 2f + sparkleGap,
            eyebrowTop - eyebrowMetrics.ascent,
            captionEyebrowPaint,
        )

        var nextY = eyebrowTop + eyebrowH + gapAfterEyebrow
        if (goalLayout != null) {
            captionGoalPaint.alpha = (alphaFactor * 255f).roundToInt().coerceIn(0, 255)
            canvas.save()
            canvas.translate(left + padH, nextY)
            goalLayout.draw(canvas)
            canvas.restore()
            nextY += goalLayout.height + gapAfterGoal
        }
        if (hintLayout != null) {
            captionHintPaint.alpha = (alphaFactor * 225f).roundToInt().coerceIn(0, 255)
            canvas.save()
            canvas.translate(left + padH, nextY)
            hintLayout.draw(canvas)
            canvas.restore()
        }

        canvas.restore()
    }

    private fun ensureCaptionLayouts(contentW: Int) {
        if (!captionLayoutDirty && captionLayoutWidth == contentW) return
        captionLayoutWidth = contentW
        captionLayoutDirty = false
        captionGoalLayout =
            if (goalText.isNotEmpty()) {
                StaticLayout.Builder
                    .obtain(goalText, 0, goalText.length, captionGoalPaint, contentW)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(0f, 1.18f)
                    .setIncludePad(false)
                    .setMaxLines(2)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build()
            } else {
                null
            }
        captionHintLayout =
            if (launchHint.isNotBlank()) {
                StaticLayout.Builder
                    .obtain(launchHint, 0, launchHint.length, captionHintPaint, contentW)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setIncludePad(false)
                    .setMaxLines(1)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build()
            } else {
                null
            }
    }

    private fun drawSparkle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
    ) {
        val inner = radius * 0.28f
        sparklePath.reset()
        sparklePath.moveTo(cx, cy - radius)
        sparklePath.quadTo(cx + inner * 0.35f, cy - inner * 0.35f, cx + radius, cy)
        sparklePath.quadTo(cx + inner * 0.35f, cy + inner * 0.35f, cx, cy + radius)
        sparklePath.quadTo(cx - inner * 0.35f, cy + inner * 0.35f, cx - radius, cy)
        sparklePath.quadTo(cx - inner * 0.35f, cy - inner * 0.35f, cx, cy - radius)
        sparklePath.close()
        canvas.drawPath(sparklePath, captionSparklePaint)
    }

    private fun blendWithWhite(
        rgb: FloatArray,
        amount: Float,
    ): Int {
        val r = (rgb.getOrElse(0) { 0.4f } * (1f - amount) + amount).coerceIn(0f, 1f)
        val g = (rgb.getOrElse(1) { 0.7f } * (1f - amount) + amount).coerceIn(0f, 1f)
        val b = (rgb.getOrElse(2) { 1f } * (1f - amount) + amount).coerceIn(0f, 1f)
        return Color.rgb((r * 255f).roundToInt(), (g * 255f).roundToInt(), (b * 255f).roundToInt())
    }

    companion object {
        fun normalizeLaunchGoal(goal: String): String =
            goal.trim().replace(Regex("\\s+"), " ")
    }

    private fun drawUpwardSweep(
        canvas: Canvas,
        w: Float,
        h: Float,
        sample: VirtualLaunchSample,
    ) {
        val shader = sweepGradient ?: return
        val yApex = h * sample.sweepYFraction
        val yEdge = (yApex + h * 0.14f).coerceAtMost(h)
        sweepPath.reset()
        sweepPath.moveTo(0f, h)
        sweepPath.lineTo(0f, yEdge)
        sweepPath.quadTo(w * 0.5f, yApex - h * 0.08f, w, yEdge)
        sweepPath.lineTo(w, h)
        sweepPath.close()

        val span = (h - yApex).coerceAtLeast(1f)
        sweepMatrix.setScale(1f, span)
        sweepMatrix.postTranslate(0f, yApex)
        shader.setLocalMatrix(sweepMatrix)
        sweepPaint.shader = shader
        sweepPaint.alpha = (sample.sweepAlpha * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(sweepPath, sweepPaint)
    }

    private fun drawPerimeterTrace(
        canvas: Canvas,
        gradient: SweepGradient,
        sample: VirtualLaunchSample,
    ) {
        leftSegmentPath.reset()
        rightSegmentPath.reset()
        leftMeasure.getSegment(0f, leftMeasure.length * sample.edgeTraceProgress, leftSegmentPath, true)
        rightMeasure.getSegment(0f, rightMeasure.length * sample.edgeTraceProgress, rightSegmentPath, true)

        edgeHaloPaint.shader = gradient
        edgeHaloPaint.alpha = (sample.edgeGlowAlpha * 175f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(leftSegmentPath, edgeHaloPaint)
        canvas.drawPath(rightSegmentPath, edgeHaloPaint)

        edgeCrispPaint.shader = gradient
        edgeCrispPaint.alpha = (sample.edgeGlowAlpha * 245f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(leftSegmentPath, edgeCrispPaint)
        canvas.drawPath(rightSegmentPath, edgeCrispPaint)
    }

    private fun drawMiniatureTwin(
        canvas: Canvas,
        w: Float,
        h: Float,
        gradient: SweepGradient,
        sample: VirtualLaunchSample,
    ) {
        val cx = w * 0.5f
        val cy = h * 0.5f
        val radius = min(cornerRadiusPx, min(w, h) * 0.5f)
        val alphaFactor = sample.twinAlpha.coerceIn(0f, 1f)

        canvas.save()
        canvas.translate(w * sample.twinShiftXFraction, h * sample.twinShiftYFraction)

        camera.save()
        camera.setLocation(0f, 0f, -12f * density)
        camera.rotateY(sample.twinRotationY)
        camera.rotateZ(sample.twinRotationZ)
        camera.getMatrix(cameraMatrix)
        camera.restore()

        cameraMatrix.preTranslate(-cx, -cy)
        cameraMatrix.postTranslate(cx, cy)
        canvas.concat(cameraMatrix)
        canvas.scale(sample.twinScale, sample.twinScale, cx, cy)

        twinRect.set(0f, 0f, w, h)
        twinFillPaint.alpha = (alphaFactor * 224f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(twinRect, radius, radius, twinFillPaint)

        twinSheenPaint.alpha = (alphaFactor * 200f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(twinRect, radius, radius, twinSheenPaint)

        drawSkeletonInsideTwin(canvas, w, h, alphaFactor)

        if (sample.tapVisible) {
            drawTwinTapIndicator(canvas, w * 0.62f, h * 0.52f, sample.tapPulseProgress, alphaFactor)
        }

        twinBorderHaloPaint.shader = gradient
        twinBorderHaloPaint.alpha = (alphaFactor * 185f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(twinRect, radius, radius, twinBorderHaloPaint)

        twinBorderCrispPaint.shader = gradient
        twinBorderCrispPaint.alpha = (alphaFactor * 250f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(twinRect, radius, radius, twinBorderCrispPaint)

        canvas.restore()
    }

    private fun drawSkeletonInsideTwin(
        canvas: Canvas,
        w: Float,
        h: Float,
        alphaFactor: Float,
    ) {
        val padX = w * 0.08f
        val barAlpha = (alphaFactor * 74f).roundToInt().coerceIn(0, 255)
        val accentAlpha = (alphaFactor * 115f).roundToInt().coerceIn(0, 255)

        skeletonBarPaint.alpha = barAlpha
        skeletonAccentPaint.alpha = accentAlpha
        labelPaint.alpha = (alphaFactor * 220f).roundToInt().coerceIn(0, 255)

        skeletonRect.set(w * 0.34f, h * 0.06f, w * 0.66f, h * 0.075f)
        canvas.drawRoundRect(skeletonRect, h * 0.01f, h * 0.01f, skeletonBarPaint)

        skeletonRect.set(padX, h * 0.13f, w - padX, h * 0.21f)
        canvas.drawRoundRect(skeletonRect, w * 0.04f, w * 0.04f, skeletonBarPaint)

        val midGap = w * 0.03f
        val colW = (w - padX * 2f - midGap) * 0.5f
        skeletonRect.set(padX, h * 0.25f, padX + colW, h * 0.44f)
        canvas.drawRoundRect(skeletonRect, w * 0.04f, w * 0.04f, skeletonBarPaint)

        skeletonRect.set(padX + colW + midGap, h * 0.25f, w - padX, h * 0.44f)
        canvas.drawRoundRect(skeletonRect, w * 0.04f, w * 0.04f, skeletonAccentPaint)

        skeletonRect.set(padX, h * 0.48f, w - padX, h * 0.60f)
        canvas.drawRoundRect(skeletonRect, w * 0.04f, w * 0.04f, skeletonBarPaint)

        skeletonRect.set(padX, h * 0.64f, w * 0.74f, h * 0.675f)
        canvas.drawRoundRect(skeletonRect, w * 0.02f, w * 0.02f, skeletonBarPaint)

        skeletonRect.set(padX, h * 0.70f, w * 0.58f, h * 0.735f)
        canvas.drawRoundRect(skeletonRect, w * 0.02f, w * 0.02f, skeletonBarPaint)

        canvas.drawText(launchLabel, w * 0.5f, h * 0.88f, labelPaint)
    }

    private fun drawTwinTapIndicator(
        canvas: Canvas,
        x: Float,
        y: Float,
        progress: Float,
        alphaFactor: Float,
    ) {
        val p = progress.coerceIn(0f, 1f)
        val ease = 1f - (1f - p) * (1f - p) * (1f - p)
        val ringAlpha = ((1f - p) * alphaFactor * 240f).roundToInt().coerceIn(0, 255)
        val ringRadius = (18f + 78f * ease) * density
        tapRingPaint.color = GeminiEdgeShaders.rgbToColor(paletteStops.c2, alpha = ringAlpha / 255f)
        canvas.drawCircle(x, y, ringRadius, tapRingPaint)

        val dotAlpha = ((1f - p * 0.65f) * alphaFactor * 255f).roundToInt().coerceIn(0, 255)
        tapDotPaint.alpha = dotAlpha
        canvas.drawCircle(x, y, (14f * (1f - p * 0.35f)) * density, tapDotPaint)
    }

    private fun ensureGeometry(
        w: Int,
        h: Int,
    ) {
        val r = min(cornerRadiusPx, min(w, h) * 0.5f)
        if (pathsBuiltW == w && pathsBuiltH == h && pathsBuiltR == r) return
        pathsBuiltW = w
        pathsBuiltH = h
        pathsBuiltR = r

        val wf = w.toFloat()
        val hf = h.toFloat()
        val midX = wf * 0.5f

        leftHalfPath.reset()
        leftHalfPath.moveTo(midX, hf)
        leftHalfPath.lineTo(r, hf)
        pathRect.set(0f, hf - 2f * r, 2f * r, hf)
        leftHalfPath.arcTo(pathRect, 90f, 90f, false)
        leftHalfPath.lineTo(0f, r)
        pathRect.set(0f, 0f, 2f * r, 2f * r)
        leftHalfPath.arcTo(pathRect, 180f, 90f, false)
        leftHalfPath.lineTo(midX, 0f)
        leftMeasure.setPath(leftHalfPath, false)

        rightHalfPath.reset()
        rightHalfPath.moveTo(midX, hf)
        rightHalfPath.lineTo(wf - r, hf)
        pathRect.set(wf - 2f * r, hf - 2f * r, wf, hf)
        rightHalfPath.arcTo(pathRect, 90f, -90f, false)
        rightHalfPath.lineTo(wf, r)
        pathRect.set(wf - 2f * r, 0f, wf, 2f * r)
        rightHalfPath.arcTo(pathRect, 0f, -90f, false)
        rightHalfPath.lineTo(midX, 0f)
        rightMeasure.setPath(rightHalfPath, false)
    }

    private fun ensureGradient(
        w: Int,
        h: Int,
    ) {
        if (edgeGradient != null && sweepGradient != null && !gradientDirty && gradientW == w && gradientH == h) return
        val c1 = GeminiEdgeShaders.rgbToColor(paletteStops.c1)
        val c2 = GeminiEdgeShaders.rgbToColor(paletteStops.c2)
        val c3 = GeminiEdgeShaders.rgbToColor(paletteStops.c3)
        val c4 = GeminiEdgeShaders.rgbToColor(paletteStops.c4)
        edgeGradient = SweepGradient(w * 0.5f, h * 0.5f, intArrayOf(c1, c2, c3, c4, c1), null)
        val sweepC1 = GeminiEdgeShaders.rgbToColor(paletteStops.c1, alpha = 0.60f)
        val sweepC2 = GeminiEdgeShaders.rgbToColor(paletteStops.c2, alpha = 0.35f)
        sweepGradient =
            LinearGradient(
                0f,
                0f,
                0f,
                1f,
                intArrayOf(Color.TRANSPARENT, sweepC2, sweepC1),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        gradientW = w
        gradientH = h
        gradientDirty = false
    }

    private fun updateCornerRadius(insets: WindowInsets) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val detected =
                listOf(
                    RoundedCorner.POSITION_TOP_LEFT,
                    RoundedCorner.POSITION_TOP_RIGHT,
                    RoundedCorner.POSITION_BOTTOM_LEFT,
                    RoundedCorner.POSITION_BOTTOM_RIGHT,
                ).mapNotNull { pos -> insets.getRoundedCorner(pos)?.radius?.takeIf { it > 0 } }
                    .maxOrNull()
                    ?.toFloat()
            if (detected != null) {
                cornerRadiusPx = detected
                pathsBuiltW = 0
            }
        }
    }

    private fun isAnimatorDisabled(): Boolean =
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)

    private fun finishNow() {
        if (completed) return
        completed = true
        running = false
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
        val cb = onCompleteCallback
        onCompleteCallback = null
        cb?.invoke()
    }
}
