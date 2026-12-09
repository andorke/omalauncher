package dev.omalauncher.system.devicecontrol.overlay

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import dev.omalauncher.system.devicecontrol.SwipeGeometry
import kotlin.math.roundToInt

class ActionIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val density = resources.displayMetrics.density

    private data class TapEffect(
        val x: Float,
        val y: Float,
        val startMs: Long,
    )

    private data class SwipeEffect(
        val x1: Float,
        val y1: Float,
        val cx: Float,
        val cy: Float,
        val x2: Float,
        val y2: Float,
        val startMs: Long,
    )

    private val taps = mutableListOf<TapEffect>()
    private val swipes = mutableListOf<SwipeEffect>()
    private var running = false

    private val glowPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.rgb(77, 142, 255)
            maskFilter = BlurMaskFilter(16f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val ringPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * density
            color = Color.rgb(77, 142, 255)
        }
    private val corePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
    private val swipeArcPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2.2f * density
            color = Color.rgb(0, 210, 255)
        }
    private val swipeTrailPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            maskFilter = BlurMaskFilter(8f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val swipeArcPath = Path()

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
    ) {
        taps += TapEffect(x = x, y = y, startMs = SystemClock.uptimeMillis())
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
    ) {
        val (cx, cy) = SwipeGeometry.curvedControlPoint(x1, y1, x2, y2)
        swipes += SwipeEffect(x1 = x1, y1 = y1, cx = cx, cy = cy, x2 = x2, y2 = y2, startMs = SystemClock.uptimeMillis())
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
        val alpha = inv * 0.92f

        glowPaint.alpha = (alpha * 115f).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(tap.x, tap.y, (14f + 22f * ease) * density, glowPaint)

        ringPaint.alpha = (alpha * 225f).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(tap.x, tap.y, (10f + 34f * ease) * density, ringPaint)

        corePaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(tap.x, tap.y, (8f * (1f - p * 0.45f)) * density, corePaint)
    }

    private fun drawSwipe(
        canvas: Canvas,
        swipe: SwipeEffect,
        p: Float,
    ) {
        val travel = (p / 0.56f).coerceIn(0f, 1f)
        val fade = if (p > 0.56f) (1f - (p - 0.56f) / 0.44f).coerceIn(0f, 1f) else 1f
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
        swipeArcPaint.alpha = (fade * 80f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(swipeArcPath, swipeArcPaint)

        for (i in 3 downTo 0) {
            val u = (ease - i * 0.08f).coerceIn(0f, 1f)
            val inv = 1f - u
            val px = inv * inv * swipe.x1 + 2f * inv * u * swipe.cx + u * u * swipe.x2
            val py = inv * inv * swipe.y1 + 2f * inv * u * swipe.cy + u * u * swipe.y2
            val r = (if (i == 0) 7.5f else 5.5f - i * 1.1f) * density
            val a = fade * if (i == 0) 0.94f else (0.45f - i * 0.10f)
            swipeTrailPaint.color = if (i == 0) Color.WHITE else Color.rgb(0, 210, 255)
            swipeTrailPaint.alpha = (a * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(px, py, r, swipeTrailPaint)
        }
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
        const val TAP_DURATION_MS = 800L
        const val SWIPE_DURATION_MS = 900L
        private const val MAX_CONCURRENT_EFFECTS = 4
    }
}
