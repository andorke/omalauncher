package dev.omalauncher.system.devicecontrol.overlay

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Choreographer
import android.view.View
import dev.omalauncher.system.devicecontrol.SwipeGeometry
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class ActionIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val density = resources.displayMetrics.density

    private data class TapEffect(
        val x: Float,
        val y: Float,
        val label: String,
        val isTyping: Boolean,
        val startMs: Long,
    )

    private data class SwipeEffect(
        val x1: Float,
        val y1: Float,
        val cx: Float,
        val cy: Float,
        val x2: Float,
        val y2: Float,
        val label: String,
        val startMs: Long,
    )

    private val taps = mutableListOf<TapEffect>()
    private val swipes = mutableListOf<SwipeEffect>()
    private var running = false

    private val glowPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            maskFilter = BlurMaskFilter(18f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val ringPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.8f * density
        }
    private val ringHaloPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5.5f * density
            color = Color.rgb(12, 16, 28)
        }
    private val coreOutlinePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.rgb(12, 16, 28)
        }
    private val corePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
    private val labelBgPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.rgb(14, 18, 30)
        }
    private val labelBorderPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.25f * density
        }
    private val labelTextPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(245, 248, 255)
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    private val labelRect = RectF()

    private val swipeUnderPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 6.5f * density
            color = Color.rgb(10, 14, 24)
        }
    private val swipeArcPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 3.2f * density
            color = Color.rgb(56, 189, 248)
        }
    private val swipeArrowPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.rgb(56, 189, 248)
        }
    private val swipeTrailPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            maskFilter = BlurMaskFilter(7f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val swipeArcPath = Path()
    private val swipeArrowPath = Path()

    private val frameCallback =
        object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!running) return
                val now = SystemClock.uptimeMillis()
                taps.removeAll { now - it.startMs >= TAP_DURATION_MS }
                swipes.removeAll { now - it.startMs >= SWIPE_DURATION_MS }
                invalidate()
                if (taps.isEmpty() && swipes.isEmpty()) {
                    stopLoop()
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

    fun showTap(
        x: Float,
        y: Float,
        label: String = "",
        isTyping: Boolean = false,
    ) {
        val cleanLabel = sanitizeLabel(label)
        taps +=
            TapEffect(
                x = x,
                y = y,
                label = cleanLabel,
                isTyping = isTyping,
                startMs = SystemClock.uptimeMillis(),
            )
        if (taps.size > MAX_CONCURRENT_EFFECTS) {
            taps.removeAt(0)
        }
        ensureRunning()
        invalidate()
    }

    fun showSwipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        label: String = "",
    ) {
        val (cx, cy) = SwipeGeometry.curvedControlPoint(x1, y1, x2, y2)
        swipes +=
            SwipeEffect(
                x1 = x1,
                y1 = y1,
                cx = cx,
                cy = cy,
                x2 = x2,
                y2 = y2,
                label = sanitizeLabel(label),
                startMs = SystemClock.uptimeMillis(),
            )
        if (swipes.size > MAX_CONCURRENT_EFFECTS) {
            swipes.removeAt(0)
        }
        ensureRunning()
        invalidate()
    }

    fun clear() {
        taps.clear()
        swipes.clear()
        stopLoop()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (taps.isNotEmpty() || swipes.isNotEmpty()) {
            ensureRunning()
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        taps.clear()
        swipes.clear()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (taps.isEmpty() && swipes.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        for (tap in taps) {
            val dt = now - tap.startMs
            if (dt in 0 until TAP_DURATION_MS) {
                drawTap(canvas, tap, dt / TAP_DURATION_MS.toFloat())
            }
        }
        for (swipe in swipes) {
            val dt = now - swipe.startMs
            if (dt in 0 until SWIPE_DURATION_MS) {
                drawSwipe(canvas, swipe, dt / SWIPE_DURATION_MS.toFloat())
            }
        }
    }

    private fun drawTap(
        canvas: Canvas,
        tap: TapEffect,
        p: Float,
    ) {
        val inv = 1f - p
        val ease = 1f - inv * inv * inv
        val accent = if (tap.isTyping) Color.rgb(192, 132, 252) else Color.rgb(56, 189, 248)
        val glowAccent = if (tap.isTyping) Color.rgb(168, 85, 247) else Color.rgb(77, 142, 255)
        val alpha = (if (p < 0.12f) p / 0.12f else (1f - (p - 0.12f) / 0.88f)).coerceIn(0f, 1f)

        glowPaint.color = glowAccent
        glowPaint.alpha = (alpha * 120f).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(tap.x, tap.y, (16f + 26f * ease) * density, glowPaint)

        val ring1Radius = (11f + 38f * ease) * density
        ringHaloPaint.alpha = (alpha * 95f).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(tap.x, tap.y, ring1Radius, ringHaloPaint)
        ringPaint.color = accent
        ringPaint.strokeWidth = 2.8f * density
        ringPaint.alpha = (alpha * 235f).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(tap.x, tap.y, ring1Radius, ringPaint)

        if (p > 0.14f) {
            val p2 = ((p - 0.14f) / 0.86f).coerceIn(0f, 1f)
            val inv2 = 1f - p2
            val ease2 = 1f - inv2 * inv2 * inv2
            val ring2Radius = (10f + 46f * ease2) * density
            ringPaint.color = glowAccent
            ringPaint.strokeWidth = 2.0f * density
            ringPaint.alpha = (inv2 * 175f).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(tap.x, tap.y, ring2Radius, ringPaint)
        }

        val coreRadius = (8.5f * (1f - p * 0.35f)) * density
        coreOutlinePaint.alpha = (alpha * 200f).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(tap.x, tap.y, coreRadius + 2.4f * density, coreOutlinePaint)
        corePaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(tap.x, tap.y, coreRadius, corePaint)

        if (tap.label.isNotEmpty()) {
            drawLabelPill(canvas, tap.x, tap.y, tap.label, accent, alpha)
        }
    }

    private fun drawLabelPill(
        canvas: Canvas,
        anchorX: Float,
        anchorY: Float,
        label: String,
        accentColor: Int,
        alpha: Float,
    ) {
        if (width <= 0 || height <= 0) return
        val padH = 10f * density
        val padV = 5.5f * density
        val textW = labelTextPaint.measureText(label)
        val fm = labelTextPaint.fontMetrics
        val textH = (fm.descent - fm.ascent).coerceAtLeast(1f)
        val pillW = textW + padH * 2f
        val pillH = textH + padV * 2f
        val margin = 12f * density
        val left = (anchorX - pillW * 0.5f).coerceIn(margin, (width - pillW - margin).coerceAtLeast(margin))
        val preferAbove = anchorY > 88f * density
        val top =
            if (preferAbove) {
                (anchorY - 34f * density - pillH).coerceAtLeast(margin)
            } else {
                (anchorY + 34f * density).coerceAtMost((height - pillH - margin).coerceAtLeast(margin))
            }
        val radius = pillH * 0.5f
        labelRect.set(left, top, left + pillW, top + pillH)

        labelBgPaint.alpha = (alpha * 228f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(labelRect, radius, radius, labelBgPaint)

        labelBorderPaint.color = accentColor
        labelBorderPaint.alpha = (alpha * 215f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(labelRect, radius, radius, labelBorderPaint)

        labelTextPaint.alpha = (alpha * 250f).roundToInt().coerceIn(0, 255)
        canvas.drawText(label, left + padH, top + padV - fm.ascent, labelTextPaint)
    }

    private fun drawSwipe(
        canvas: Canvas,
        swipe: SwipeEffect,
        p: Float,
    ) {
        val travel = (p / 0.58f).coerceIn(0f, 1f)
        val fade = if (p > 0.58f) (1f - (p - 0.58f) / 0.42f).coerceIn(0f, 1f) else 1f
        val ease =
            if (travel < 0.5f) {
                2f * travel * travel
            } else {
                val f = -2f * travel + 2f
                1f - (f * f) * 0.5f
            }

        swipeArcPath.reset()
        swipeArcPath.moveTo(swipe.x1, swipe.y1)
        swipeArcPath.quadTo(swipe.cx, swipe.cy, swipe.x2, swipe.y2)

        swipeUnderPaint.alpha = (fade * 125f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(swipeArcPath, swipeUnderPaint)

        swipeArcPaint.alpha = (fade * 215f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(swipeArcPath, swipeArcPaint)

        coreOutlinePaint.alpha = (fade * 170f).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(swipe.x1, swipe.y1, 5.5f * density, coreOutlinePaint)
        corePaint.alpha = (fade * 220f).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(swipe.x1, swipe.y1, 3.4f * density, corePaint)

        drawArrowHead(canvas, swipe.cx, swipe.cy, swipe.x2, swipe.y2, fade)

        for (i in 4 downTo 0) {
            val u = (ease - i * 0.065f).coerceIn(0f, 1f)
            val inv = 1f - u
            val px = inv * inv * swipe.x1 + 2f * inv * u * swipe.cx + u * u * swipe.x2
            val py = inv * inv * swipe.y1 + 2f * inv * u * swipe.cy + u * u * swipe.y2
            val r = (if (i == 0) 9.0f else 6.8f - i * 1.1f) * density
            val a = fade * if (i == 0) 0.96f else (0.55f - i * 0.09f)
            swipeTrailPaint.color = if (i == 0) Color.WHITE else Color.rgb(56, 189, 248)
            swipeTrailPaint.alpha = (a * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(px, py, r, swipeTrailPaint)
        }
    }

    private fun drawArrowHead(
        canvas: Canvas,
        fromX: Float,
        fromY: Float,
        tipX: Float,
        tipY: Float,
        fade: Float,
    ) {
        val angle = atan2((tipY - fromY).toDouble(), (tipX - fromX).toDouble())
        val len = 11f * density
        val spread = 0.52
        val lx = (tipX - len * cos(angle - spread)).toFloat()
        val ly = (tipY - len * sin(angle - spread)).toFloat()
        val rx = (tipX - len * cos(angle + spread)).toFloat()
        val ry = (tipY - len * sin(angle + spread)).toFloat()
        swipeArrowPath.reset()
        swipeArrowPath.moveTo(tipX, tipY)
        swipeArrowPath.lineTo(lx, ly)
        swipeArrowPath.lineTo(rx, ry)
        swipeArrowPath.close()
        swipeArrowPaint.alpha = (fade * 225f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(swipeArrowPath, swipeArrowPaint)
    }

    private fun sanitizeLabel(raw: String): String {
        val normalized = raw.trim().replace(Regex("\\s+"), " ")
        if (normalized.isEmpty()) return ""
        return if (normalized.length <= MAX_LABEL_CHARS) normalized else normalized.take(MAX_LABEL_CHARS - 1) + "…"
    }

    private fun ensureRunning() {
        if (running || !isAttachedToWindow) return
        running = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopLoop() {
        running = false
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
    }

    companion object {
        const val TAP_DURATION_MS = 1350L
        const val SWIPE_DURATION_MS = 1350L
        private const val MAX_CONCURRENT_EFFECTS = 4
        private const val MAX_LABEL_CHARS = 28
    }
}
