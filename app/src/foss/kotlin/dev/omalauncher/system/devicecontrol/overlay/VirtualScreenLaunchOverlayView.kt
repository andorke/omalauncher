package dev.omalauncher.system.devicecontrol.overlay

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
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
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class VirtualLaunchSample(
    val phase: Int,
    val elapsedMs: Long,
    val edgeTraceProgress: Float,
    val edgeGlowAlpha: Float,
    val convergeProgress: Float,
    val orbScale: Float,
    val orbAlpha: Float,
    val haloScale: Float,
    val haloAlpha: Float,
    val ringAlpha: Float,
    val finished: Boolean,
)

object VirtualScreenLaunchTimeline {
    const val PHASE1_END_MS = 320L
    const val PHASE2_END_MS = 640L
    const val TOTAL_DURATION_MS = 840L

    fun sample(elapsedMs: Long): VirtualLaunchSample {
        val ms = elapsedMs.coerceAtLeast(0L)
        if (ms < PHASE1_END_MS) {
            val t = (ms / PHASE1_END_MS.toFloat()).coerceIn(0f, 1f)
            val eased = easeOutCubic(t)
            val spawnT = ((t - 0.62f) / 0.38f).coerceIn(0f, 1f)
            return VirtualLaunchSample(
                phase = 1,
                elapsedMs = ms,
                edgeTraceProgress = eased,
                edgeGlowAlpha = smoothstep(0f, 0.22f, t) * (1f - 0.25f * smoothstep(0.65f, 1f, t)),
                convergeProgress = easeInOutCubic(t),
                orbScale = lerp(0.18f, 0.56f, easeOutCubic(spawnT)),
                orbAlpha = smoothstep(0f, 0.6f, spawnT),
                haloScale = lerp(0.65f, 1.35f, easeOutCubic(spawnT)),
                haloAlpha = spawnT * 0.72f,
                ringAlpha = spawnT * 0.85f,
                finished = false,
            )
        }
        if (ms < PHASE2_END_MS) {
            val t = ((ms - PHASE1_END_MS) / (PHASE2_END_MS - PHASE1_END_MS).toFloat()).coerceIn(0f, 1f)
            val overshoot =
                if (t < 0.65f) {
                    val u = t / 0.65f
                    lerp(0.56f, 1.07f, easeOutCubic(u))
                } else {
                    val u = (t - 0.65f) / 0.35f
                    lerp(1.07f, 1.00f, easeInOutCubic(u))
                }
            return VirtualLaunchSample(
                phase = 2,
                elapsedMs = ms,
                edgeTraceProgress = 1f,
                edgeGlowAlpha = (0.75f * (1f - smoothstep(0f, 0.78f, t))).coerceAtLeast(0f),
                convergeProgress = 1f,
                orbScale = overshoot,
                orbAlpha = 1f,
                haloScale = lerp(1.35f, 2.25f, easeOutCubic(t)),
                haloAlpha = lerp(0.72f, 0.22f, easeInOutCubic(t)),
                ringAlpha = lerp(0.85f, 1.0f, easeOutCubic(t)),
                finished = false,
            )
        }
        val t = ((ms - PHASE2_END_MS) / (TOTAL_DURATION_MS - PHASE2_END_MS).toFloat()).coerceIn(0f, 1f)
        val finished = ms >= TOTAL_DURATION_MS
        return VirtualLaunchSample(
            phase = 3,
            elapsedMs = ms,
            edgeTraceProgress = 1f,
            edgeGlowAlpha = 0f,
            convergeProgress = 1f,
            orbScale = 1.0f,
            orbAlpha = if (finished) 0f else 1f,
            haloScale = lerp(2.25f, 2.55f, easeOutCubic(t)),
            haloAlpha = (0.22f * (1f - easeInCubic(t))).coerceAtLeast(0f),
            ringAlpha = if (finished) 0f else 1f,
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

    private var anchorCenterX = -1f
    private var anchorCenterY = -1f
    private var orbRadiusPx = 27f * density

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
    private val orbStarPath = Path()
    private var pathsBuiltW = 0
    private var pathsBuiltH = 0
    private var pathsDirty = true

    private var edgeGradient: SweepGradient? = null
    private var orbRingGradient: SweepGradient? = null
    private var gradientW = 0
    private var gradientH = 0
    private var gradientDirty = true
    private val gradientMatrix = Matrix()
    private val ringMatrix = Matrix()

    private val edgeHaloPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 11f * density
            maskFilter = BlurMaskFilter(11f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val edgeCrispPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2.4f * density
        }
    private val convergeArcPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 3.2f * density
            maskFilter = BlurMaskFilter(6f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val haloGlowPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    private val haloRingPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * density
            maskFilter = BlurMaskFilter(4.5f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val orbCorePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(240, 12, 16, 26)
        }
    private val orbRimPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * density
        }
    private val orbInnerSpecPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.0f * density
            color = Color.argb(80, 255, 255, 255)
        }
    private val orbSparkPaint =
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

    fun setOrbAnchor(
        centerX: Float,
        centerY: Float,
        radiusPx: Float,
    ) {
        anchorCenterX = centerX
        anchorCenterY = centerY
        orbRadiusPx = radiusPx.coerceAtLeast(18f * density)
        gradientDirty = true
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
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || currentSample.finished) return
        ensureGeometry(w, h)
        val cx = if (anchorCenterX > 0f) anchorCenterX else w - orbRadiusPx - 12f * density
        val cy = if (anchorCenterY > 0f) anchorCenterY else h * 0.40f
        ensureGradients(w, h, cx, cy)
        val gradient = edgeGradient ?: return
        val angleDeg = (currentSample.elapsedMs / 1200f) * 360f
        gradientMatrix.setRotate(angleDeg, w * 0.5f, h * 0.5f)
        gradient.setLocalMatrix(gradientMatrix)

        if (currentSample.edgeGlowAlpha > 0.01f && currentSample.edgeTraceProgress > 0.001f) {
            drawPerimeterTrace(canvas, gradient, currentSample)
            drawConvergingSparks(canvas, w.toFloat(), h.toFloat(), cx, cy, currentSample)
        }
        if (currentSample.haloAlpha > 0.01f || currentSample.orbAlpha > 0.01f) {
            drawOrbBirth(canvas, cx, cy, angleDeg, currentSample)
        }
    }

    private fun drawPerimeterTrace(
        canvas: Canvas,
        gradient: SweepGradient,
        sample: VirtualLaunchSample,
    ) {
        leftSegmentPath.reset()
        rightSegmentPath.reset()
        val endFrac = sample.edgeTraceProgress.coerceIn(0f, 1f)
        val startFrac = (sample.convergeProgress * 0.65f).coerceAtMost(endFrac)
        val leftStart = leftMeasure.length * startFrac
        val leftEnd = leftMeasure.length * endFrac
        val rightStart = rightMeasure.length * startFrac
        val rightEnd = rightMeasure.length * endFrac
        if (leftEnd > leftStart) {
            leftMeasure.getSegment(leftStart, leftEnd, leftSegmentPath, true)
        }
        if (rightEnd > rightStart) {
            rightMeasure.getSegment(rightStart, rightEnd, rightSegmentPath, true)
        }
        val baseAlpha = sample.edgeGlowAlpha.coerceIn(0f, 1f) * 0.52f
        edgeHaloPaint.shader = gradient
        edgeHaloPaint.alpha = (baseAlpha * 145f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(leftSegmentPath, edgeHaloPaint)
        canvas.drawPath(rightSegmentPath, edgeHaloPaint)

        edgeCrispPaint.shader = gradient
        edgeCrispPaint.alpha = (baseAlpha * 200f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(leftSegmentPath, edgeCrispPaint)
        canvas.drawPath(rightSegmentPath, edgeCrispPaint)
    }

    private fun drawConvergingSparks(
        canvas: Canvas,
        w: Float,
        h: Float,
        cx: Float,
        cy: Float,
        sample: VirtualLaunchSample,
    ) {
        val conv = sample.convergeProgress
        val alpha = (sin(conv * PI).toFloat() * sample.edgeGlowAlpha * 150f).roundToInt().coerceIn(0, 255)
        if (alpha <= 2) return
        val accentA = stopToArgb(paletteStops.c1, alpha)
        val accentB = stopToArgb(paletteStops.c2, alpha)
        val travelRadius = min(w, h) * 0.28f * (1f - conv)
        val baseAngle = conv * 2.4f
        convergeArcPaint.color = accentA
        for (i in 0..2) {
            val angle = baseAngle + i * (2f * PI.toFloat() / 3f)
            val px = cx + cos(angle) * travelRadius
            val py = cy + sin(angle) * travelRadius
            val tailAngle = angle - 0.35f
            val tx = cx + cos(tailAngle) * (travelRadius + 16f * density * (1f - conv))
            val ty = cy + sin(tailAngle) * (travelRadius + 16f * density * (1f - conv))
            convergeArcPaint.color = if (i % 2 == 0) accentA else accentB
            canvas.drawLine(tx, ty, px, py, convergeArcPaint)
        }
    }

    private fun drawOrbBirth(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        angleDeg: Float,
        sample: VirtualLaunchSample,
    ) {
        val r = orbRadiusPx * sample.orbScale
        val haloR = (orbRadiusPx * sample.haloScale).coerceAtLeast(1f)
        if (sample.haloAlpha > 0.01f) {
            val c1 = stopToArgb(paletteStops.c1, (sample.haloAlpha * 135f).roundToInt())
            val c2 = stopToArgb(paletteStops.c2, (sample.haloAlpha * 80f).roundToInt())
            haloGlowPaint.shader =
                RadialGradient(
                    cx,
                    cy,
                    haloR,
                    intArrayOf(c1, c2, Color.TRANSPARENT),
                    floatArrayOf(0.28f, 0.62f, 1f),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawCircle(cx, cy, haloR, haloGlowPaint)

            haloRingPaint.color = stopToArgb(paletteStops.c3, (sample.haloAlpha * 175f).roundToInt())
            canvas.drawCircle(cx, cy, haloR * 0.78f, haloRingPaint)
        }

        if (sample.orbAlpha > 0.01f && r > 1f) {
            val alphaByte = (sample.orbAlpha * 255f).roundToInt().coerceIn(0, 255)
            orbCorePaint.alpha = (sample.orbAlpha * 242f).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r, orbCorePaint)

            val ringShader = orbRingGradient
            if (ringShader != null) {
                ringMatrix.setRotate(angleDeg * 1.4f, cx, cy)
                ringShader.setLocalMatrix(ringMatrix)
                orbRimPaint.shader = ringShader
                orbRimPaint.alpha = (sample.ringAlpha * alphaByte).roundToInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, (r - 1.5f * density).coerceAtLeast(1f), orbRimPaint)
            }

            orbInnerSpecPaint.alpha = (sample.orbAlpha * 74f).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, (r - 4.2f * density).coerceAtLeast(1f), orbInnerSpecPaint)

            val starR = r * 0.34f
            val inner = starR * 0.28f
            orbStarPath.reset()
            orbStarPath.moveTo(cx, cy - starR)
            orbStarPath.quadTo(cx + inner * 0.35f, cy - inner * 0.35f, cx + starR, cy)
            orbStarPath.quadTo(cx + inner * 0.35f, cy + inner * 0.35f, cx, cy + starR)
            orbStarPath.quadTo(cx - inner * 0.35f, cy + inner * 0.35f, cx - starR, cy)
            orbStarPath.quadTo(cx - inner * 0.35f, cy - inner * 0.35f, cx, cy - starR)
            orbStarPath.close()
            orbSparkPaint.alpha = alphaByte
            canvas.drawPath(orbStarPath, orbSparkPaint)
        }
    }

    private fun ensureGeometry(
        w: Int,
        h: Int,
    ) {
        if (!pathsDirty && pathsBuiltW == w && pathsBuiltH == h) return
        pathsBuiltW = w
        pathsBuiltH = h
        pathsDirty = false

        val inset = 2.5f * density
        val maxR = min(w, h) * 0.45f
        val rTL = cornerRadiiPx[0].coerceIn(6f * density, maxR)
        val rTR = cornerRadiiPx[1].coerceIn(6f * density, maxR)
        val rBR = cornerRadiiPx[2].coerceIn(6f * density, maxR)
        val rBL = cornerRadiiPx[3].coerceIn(6f * density, maxR)
        val left = inset
        val top = inset
        val right = w - inset
        val bottom = h - inset
        val midX = w * 0.5f

        leftHalfPath.reset()
        leftHalfPath.moveTo(midX, bottom)
        leftHalfPath.lineTo(left + rBL, bottom)
        pathRect.set(left, bottom - rBL * 2f, left + rBL * 2f, bottom)
        leftHalfPath.arcTo(pathRect, 90f, 90f, false)
        leftHalfPath.lineTo(left, top + rTL)
        pathRect.set(left, top, left + rTL * 2f, top + rTL * 2f)
        leftHalfPath.arcTo(pathRect, 180f, 90f, false)
        leftHalfPath.lineTo(midX, top)

        rightHalfPath.reset()
        rightHalfPath.moveTo(midX, bottom)
        rightHalfPath.lineTo(right - rBR, bottom)
        pathRect.set(right - rBR * 2f, bottom - rBR * 2f, right, bottom)
        rightHalfPath.arcTo(pathRect, 90f, -90f, false)
        rightHalfPath.lineTo(right, top + rTR)
        pathRect.set(right - rTR * 2f, top, right, top + rTR * 2f)
        rightHalfPath.arcTo(pathRect, 0f, -90f, false)
        rightHalfPath.lineTo(midX, top)

        leftMeasure.setPath(leftHalfPath, false)
        rightMeasure.setPath(rightHalfPath, false)
    }

    private fun ensureGradients(
        w: Int,
        h: Int,
        cx: Float,
        cy: Float,
    ) {
        if (!gradientDirty && gradientW == w && gradientH == h && edgeGradient != null && orbRingGradient != null) return
        gradientW = w
        gradientH = h
        gradientDirty = false
        val c1 = stopToArgb(paletteStops.c1, 255)
        val c2 = stopToArgb(paletteStops.c2, 255)
        val c3 = stopToArgb(paletteStops.c3, 255)
        val c4 = stopToArgb(paletteStops.c4, 255)
        val colors = intArrayOf(c1, c2, c3, c4, c1)
        val positions = floatArrayOf(0f, 0.25f, 0.50f, 0.75f, 1f)
        edgeGradient = SweepGradient(w * 0.5f, h * 0.5f, colors, positions)
        orbRingGradient = SweepGradient(cx, cy, colors, positions)
    }

    private fun stopToArgb(
        rgb: FloatArray,
        alpha: Int,
    ): Int {
        val r = (rgb.getOrElse(0) { 0.4f }.coerceIn(0f, 1f) * 255f).roundToInt()
        val g = (rgb.getOrElse(1) { 0.7f }.coerceIn(0f, 1f) * 255f).roundToInt()
        val b = (rgb.getOrElse(2) { 1f }.coerceIn(0f, 1f) * 255f).roundToInt()
        return Color.argb(alpha.coerceIn(0, 255), r, g, b)
    }

    private fun refreshCornerRadii(insets: WindowInsets? = null) {
        val fallback = 36f * density
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val fromInsets = insets?.let(::readInsetCorners)
            val fromDisplay = if (fromInsets == null) readDisplayCorners() else null
            val resolved = fromInsets ?: fromDisplay
            if (resolved != null) {
                var changed = false
                for (i in 0..3) {
                    val v = resolved[i].coerceAtLeast(8f * density)
                    if (cornerRadiiPx[i] != v) {
                        cornerRadiiPx[i] = v
                        changed = true
                    }
                }
                if (changed) pathsDirty = true
                return
            }
        }
        for (i in 0..3) {
            cornerRadiiPx[i] = fallback
        }
        pathsDirty = true
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun readInsetCorners(insets: WindowInsets): FloatArray? {
        val tl = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
        val tr = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius?.toFloat() ?: 0f
        val br = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius?.toFloat() ?: 0f
        val bl = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat() ?: 0f
        if (tl <= 0f && tr <= 0f && br <= 0f && bl <= 0f) return null
        val fallback = maxOf(tl, tr, br, bl)
        return floatArrayOf(
            if (tl > 0f) tl else fallback,
            if (tr > 0f) tr else fallback,
            if (br > 0f) br else fallback,
            if (bl > 0f) bl else fallback,
        )
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun readDisplayCorners(): FloatArray? {
        val display: Display =
            runCatching { context.display }.getOrNull()
                ?: runCatching { context.getSystemService(WindowManager::class.java)?.defaultDisplay }.getOrNull()
                ?: return null
        val tl = display.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
        val tr = display.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius?.toFloat() ?: 0f
        val br = display.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius?.toFloat() ?: 0f
        val bl = display.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat() ?: 0f
        if (tl <= 0f && tr <= 0f && br <= 0f && bl <= 0f) return null
        val fallback = maxOf(tl, tr, br, bl)
        return floatArrayOf(
            if (tl > 0f) tl else fallback,
            if (tr > 0f) tr else fallback,
            if (br > 0f) br else fallback,
            if (bl > 0f) bl else fallback,
        )
    }

    private fun isAnimatorDisabled(): Boolean =
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)

    private fun finishNow() {
        running = false
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
        if (completed) return
        completed = true
        val callback = onCompleteCallback
        onCompleteCallback = null
        callback?.invoke()
    }

    companion object {
        fun normalizeLaunchGoal(raw: String): String =
            raw.trim().replace(Regex("\\s+"), " ").take(48)
    }
}
