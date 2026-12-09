package dev.omalauncher.system.devicecontrol.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import dev.omalauncher.R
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
        val offset = 62f * density
        val y = (screenH - bottomInsetPx - 58f * density).coerceAtLeast(80f * density)
        return (cx - offset to y) to (cx + offset to y)
    }

    fun hitTest(
        orbCenterX: Float,
        orbCenterY: Float,
        screenW: Int,
        screenH: Int,
        density: Float,
        bottomInsetPx: Int,
    ): DismissTargetHit {
        if (screenW <= 0 || screenH <= 0) return DismissTargetHit(DismissTarget.None)
        val (hideCenter, stopCenter) = centers(screenW, screenH, density, bottomInsetPx)
        val captureRadius = 56f * density
        val distHide = hypot((orbCenterX - hideCenter.first).toDouble(), (orbCenterY - hideCenter.second).toDouble()).toFloat()
        val distStop = hypot((orbCenterX - stopCenter.first).toDouble(), (orbCenterY - stopCenter.second).toDouble()).toFloat()
        return when {
            distStop <= captureRadius && distStop <= distHide ->
                DismissTargetHit(DismissTarget.Stop, stopCenter.first, stopCenter.second)
            distHide <= captureRadius ->
                DismissTargetHit(DismissTarget.Hide, hideCenter.first, hideCenter.second)
            else -> DismissTargetHit(DismissTarget.None)
        }
    }
}

class BubbleDismissOverlayView(
    context: Context,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val hideLabel = context.getString(R.string.device_control_bubble_hide)
    private val stopLabel = context.getString(R.string.device_control_stop)
    private val hideIcon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_vd_hide)?.mutate()
    private val stopIcon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_vd_stop)?.mutate()

    private var bottomInsetPx = (24f * density).roundToInt()
    private var activeTarget = DismissTarget.None
    private var reveal = 0f
    private var revealAnimator: ValueAnimator? = null
    private var scrimShader: LinearGradient? = null
    private var scrimH = 0

    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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

    fun setActiveTarget(target: DismissTarget) {
        if (activeTarget == target) return
        activeTarget = target
        invalidate()
    }

    fun animateIn() {
        revealAnimator?.cancel()
        revealAnimator =
            ValueAnimator.ofFloat(reveal, 1f).apply {
                duration = 200L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    reveal = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    fun stopImmediately() {
        revealAnimator?.cancel()
        revealAnimator = null
    }

    override fun onDetachedFromWindow() {
        stopImmediately()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0 || reveal <= 0.01f) return
        if (scrimShader == null || scrimH != height) {
            scrimH = height
            scrimShader =
                LinearGradient(
                    0f,
                    height - 210f * density,
                    0f,
                    height.toFloat(),
                    Color.TRANSPARENT,
                    Color.argb(185, 6, 8, 14),
                    Shader.TileMode.CLAMP,
                )
        }
        scrimPaint.shader = scrimShader
        scrimPaint.alpha = (reveal * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawRect(0f, (height - 210f * density).coerceAtLeast(0f), width.toFloat(), height.toFloat(), scrimPaint)

        val (hideCenter, stopCenter) = DismissTargetZone.centers(width, height, density, bottomInsetPx)
        val slideOffset = (1f - reveal) * 44f * density

        drawZone(
            canvas = canvas,
            cx = hideCenter.first,
            cy = hideCenter.second + slideOffset,
            hot = activeTarget == DismissTarget.Hide,
            isStop = false,
            icon = hideIcon,
            label = hideLabel,
        )
        drawZone(
            canvas = canvas,
            cx = stopCenter.first,
            cy = stopCenter.second + slideOffset,
            hot = activeTarget == DismissTarget.Stop,
            isStop = true,
            icon = stopIcon,
            label = stopLabel,
        )
    }

    private fun drawZone(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        hot: Boolean,
        isStop: Boolean,
        icon: Drawable?,
        label: String,
    ) {
        val radius = (if (hot) 32f else 26f) * density
        fillPaint.color =
            when {
                isStop && hot -> Color.argb((reveal * 238f).roundToInt(), 239, 68, 68)
                hot -> Color.argb((reveal * 235f).roundToInt(), 58, 72, 98)
                else -> Color.argb((reveal * 228f).roundToInt(), 14, 18, 28)
            }
        canvas.drawCircle(cx, cy, radius, fillPaint)

        strokePaint.color =
            when {
                isStop && hot -> Color.argb((reveal * 255f).roundToInt(), 254, 202, 202)
                isStop -> Color.argb((reveal * 185f).roundToInt(), 239, 68, 68)
                hot -> Color.argb((reveal * 250f).roundToInt(), 226, 232, 240)
                else -> Color.argb((reveal * 95f).roundToInt(), 255, 255, 255)
            }
        canvas.drawCircle(cx, cy, radius, strokePaint)

        icon?.let { d ->
            val half = ((if (hot) 12f else 10.5f) * density).roundToInt()
            val tint =
                when {
                    hot -> Color.WHITE
                    isStop -> Color.rgb(252, 165, 165)
                    else -> Color.rgb(212, 220, 236)
                }
            d.setTint(tint)
            d.alpha = (reveal * 255f).roundToInt().coerceIn(0, 255)
            d.setBounds((cx - half).roundToInt(), (cy - half).roundToInt(), (cx + half).roundToInt(), (cy + half).roundToInt())
            d.draw(canvas)
        }

        labelPaint.alpha = (reveal * if (hot) 255f else 210f).roundToInt().coerceIn(0, 255)
        canvas.drawText(label, cx, cy + radius + 16f * density, labelPaint)
    }
}
