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
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.AttributeSet
import android.view.Choreographer
import android.view.Display
import android.view.RoundedCorner
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.RequiresApi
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
    const val PHASE1_END_MS = 500L
    const val PHASE2_END_MS = 1000L
    const val PHASE3_END_MS = 1850L
    const val TOTAL_DURATION_MS = 2250L

    fun sample(elapsedMs: Long): VirtualLaunchSample {
        val ms = elapsedMs.coerceAtLeast(0L)
        if (ms < PHASE1_END_MS) {
            val t = (ms / PHASE1_END_MS.toFloat()).coerceIn(0f, 1f)
            val eased = easeOutCubic(t)
            return VirtualLaunchSample(
                phase = 1,
                elapsedMs = ms,
                edgeTraceProgress = eased,
                edgeGlowAlpha = smoothstep(0f, 0.18f, t),
                sweepYFraction = 1f - eased * 0.60f,
                sweepAlpha = sin(t * PI).toFloat() * 0.36f,
                twinVisible = false,
                twinScale = 1f,
                twinAlpha = 0f,
                twinRotationY = 0f,
                twinRotationZ = 0f,
                twinShiftXFraction = 0f,
                twinShiftYFraction = 0f,
                tapPulseProgress = 0f,
                tapVisible = false,
                captionAlpha = 0f,
                captionOffsetFraction = 0f,
                captionScale = 1f,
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
                sweepYFraction = 0.40f,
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
                captionAlpha = 0f,
                captionOffsetFraction = 0f,
                captionScale = 1f,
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
                sweepYFraction = 0.40f,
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
                captionAlpha = 0f,
                captionOffsetFraction = 0f,
                captionScale = 1f,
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
            sweepYFraction = 0.40f,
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
            captionAlpha = 0f,
            captionOffsetFraction = 0f,
            captionScale = 1f,
            finished = finished,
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
    private val cornerRadiiPx = FloatArray(4) { 36f * density }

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
    private val twinPath = Path()
    private val pathRect = RectF()
    private var pathsBuiltW = 0
    private var pathsBuiltH = 0
    private var pathsDirty = true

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
            strokeWidth = 15f * density
            maskFilter = BlurMaskFilter(13f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val edgeCrispPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 3.2f * density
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
            color = Color.argb(214, 16, 20, 32)
        }
    private val twinSheenPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    private val twinBorderHaloPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 11f * density
            maskFilter = BlurMaskFilter(10f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val twinBorderCrispPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.8f * density
        }
    private val skeletonBarPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(64, 238, 240, 246)
        }
    private val skeletonAccentPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(92, 77, 142, 255)
        }
    private val tapRingPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4.0f * density
            color = Color.rgb(77, 142, 255)
        }
    private val tapDotPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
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
        refreshCornerRadii()
    }

    fun setGoal(goal: String) {
        normalizeLaunchGoal(goal)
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
        refreshCornerRadii(insets)
        return super.onApplyWindowInsets(insets)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshCornerRadii(rootWindowInsets)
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
        pathsDirty = true
        refreshCornerRadii(rootWindowInsets)
        if (w > 0 && h > 0) {
            twinSheenPaint.shader =
                LinearGradient(
                    0f,
                    0f,
                    w.toFloat(),
                    h * 0.65f,
                    Color.argb(40, 255, 255, 255),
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
        val angleDeg = (currentSample.elapsedMs / 1800f) * 360f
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
        edgeHaloPaint.alpha = (sample.edgeGlowAlpha * 125f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(leftSegmentPath, edgeHaloPaint)
        canvas.drawPath(rightSegmentPath, edgeHaloPaint)

        edgeCrispPaint.shader = gradient
        edgeCrispPaint.alpha = (sample.edgeGlowAlpha * 195f).roundToInt().coerceIn(0, 255)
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

        twinFillPaint.alpha = (alphaFactor * 214f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(twinPath, twinFillPaint)

        twinSheenPaint.alpha = (alphaFactor * 180f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(twinPath, twinSheenPaint)

        drawSkeletonInsideTwin(canvas, w, h, alphaFactor)

        if (sample.tapVisible) {
            drawTwinTapIndicator(canvas, w * 0.62f, h * 0.52f, sample.tapPulseProgress, alphaFactor)
        }

        twinBorderHaloPaint.shader = gradient
        twinBorderHaloPaint.alpha = (alphaFactor * 132f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(twinPath, twinBorderHaloPaint)

        twinBorderCrispPaint.shader = gradient
        twinBorderCrispPaint.alpha = (alphaFactor * 195f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(twinPath, twinBorderCrispPaint)

        canvas.restore()
    }

    private fun drawSkeletonInsideTwin(
        canvas: Canvas,
        w: Float,
        h: Float,
        alphaFactor: Float,
    ) {
        val padX = w * 0.08f
        skeletonBarPaint.alpha = (alphaFactor * 70f).roundToInt().coerceIn(0, 255)
        skeletonAccentPaint.alpha = (alphaFactor * 108f).roundToInt().coerceIn(0, 255)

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
        val ringAlpha = ((1f - p) * alphaFactor * 225f).roundToInt().coerceIn(0, 255)
        val ringRadius = (18f + 78f * ease) * density
        tapRingPaint.color = GeminiEdgeShaders.rgbToColor(paletteStops.c2, alpha = ringAlpha / 255f)
        canvas.drawCircle(x, y, ringRadius, tapRingPaint)

        val dotAlpha = ((1f - p * 0.65f) * alphaFactor * 240f).roundToInt().coerceIn(0, 255)
        tapDotPaint.alpha = dotAlpha
        canvas.drawCircle(x, y, (14f * (1f - p * 0.35f)) * density, tapDotPaint)
    }

    private fun ensureGeometry(
        w: Int,
        h: Int,
    ) {
        if (!pathsDirty && pathsBuiltW == w && pathsBuiltH == h) return
        pathsBuiltW = w
        pathsBuiltH = h
        pathsDirty = false

        val wf = w.toFloat()
        val hf = h.toFloat()
        val maxR = min(wf, hf) * 0.5f
        val tl = cornerRadiiPx[0].coerceIn(0f, maxR)
        val tr = cornerRadiiPx[1].coerceIn(0f, maxR)
        val br = cornerRadiiPx[2].coerceIn(0f, maxR)
        val bl = cornerRadiiPx[3].coerceIn(0f, maxR)
        val midX = wf * 0.5f

        leftHalfPath.reset()
        leftHalfPath.moveTo(midX, hf)
        leftHalfPath.lineTo(bl, hf)
        if (bl > 0f) {
            pathRect.set(0f, hf - 2f * bl, 2f * bl, hf)
            leftHalfPath.arcTo(pathRect, 90f, 90f, false)
        }
        leftHalfPath.lineTo(0f, tl)
        if (tl > 0f) {
            pathRect.set(0f, 0f, 2f * tl, 2f * tl)
            leftHalfPath.arcTo(pathRect, 180f, 90f, false)
        }
        leftHalfPath.lineTo(midX, 0f)
        leftMeasure.setPath(leftHalfPath, false)

        rightHalfPath.reset()
        rightHalfPath.moveTo(midX, hf)
        rightHalfPath.lineTo(wf - br, hf)
        if (br > 0f) {
            pathRect.set(wf - 2f * br, hf - 2f * br, wf, hf)
            rightHalfPath.arcTo(pathRect, 90f, -90f, false)
        }
        rightHalfPath.lineTo(wf, tr)
        if (tr > 0f) {
            pathRect.set(wf - 2f * tr, 0f, wf, 2f * tr)
            rightHalfPath.arcTo(pathRect, 0f, -90f, false)
        }
        rightHalfPath.lineTo(midX, 0f)
        rightMeasure.setPath(rightHalfPath, false)

        twinRect.set(0f, 0f, wf, hf)
        twinPath.reset()
        twinPath.addRoundRect(
            twinRect,
            floatArrayOf(tl, tl, tr, tr, br, br, bl, bl),
            Path.Direction.CW,
        )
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
        val sweepC1 = GeminiEdgeShaders.rgbToColor(paletteStops.c1, alpha = 0.45f)
        val sweepC2 = GeminiEdgeShaders.rgbToColor(paletteStops.c2, alpha = 0.25f)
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

    private fun refreshCornerRadii(insets: WindowInsets? = null) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val fromInsets = insets?.let(::readCornersFromInsets)
        val fromRoot = rootWindowInsets?.let(::readCornersFromInsets)
        val fromMetrics =
            runCatching {
                context.getSystemService(WindowManager::class.java)
                    ?.currentWindowMetrics
                    ?.windowInsets
                    ?.let(::readCornersFromInsets)
            }.getOrNull()
        val fromDisplay =
            runCatching {
                val activeDisplay: Display? = display ?: context.display
                activeDisplay?.let(::readCornersFromDisplay)
            }.getOrNull()
        val chosen =
            listOfNotNull(fromInsets, fromRoot, fromMetrics, fromDisplay)
                .firstOrNull { radii -> radii.any { it > 0f } }
                ?: return
        if (!cornerRadiiPx.contentEquals(chosen)) {
            chosen.copyInto(cornerRadiiPx)
            pathsDirty = true
            invalidate()
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun readCornersFromInsets(insets: WindowInsets): FloatArray =
        floatArrayOf(
            insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f,
            insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius?.toFloat() ?: 0f,
            insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius?.toFloat() ?: 0f,
            insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat() ?: 0f,
        )

    @RequiresApi(Build.VERSION_CODES.S)
    private fun readCornersFromDisplay(display: Display): FloatArray =
        floatArrayOf(
            display.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f,
            display.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius?.toFloat() ?: 0f,
            display.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius?.toFloat() ?: 0f,
            display.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat() ?: 0f,
        )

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

    companion object {
        fun normalizeLaunchGoal(goal: String): String =
            goal.trim().replace(Regex("\\s+"), " ")
    }
}
