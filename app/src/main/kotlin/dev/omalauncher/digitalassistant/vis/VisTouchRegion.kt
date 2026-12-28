package dev.omalauncher.digitalassistant.vis

import android.graphics.Path
import android.graphics.Rect
import android.graphics.Region
import android.service.voice.VoiceInteractionSession
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.view.WindowInsetsCompat
import dev.omalauncher.digitalassistant.physics.ContourOp
import dev.omalauncher.digitalassistant.physics.GooseLiquidGeometry
import dev.omalauncher.digitalassistant.physics.PerimeterWall
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

data class IntRectBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val isEmpty: Boolean get() = left >= right || top >= bottom

    fun toAndroidRect(): Rect = Rect(left, top, right, bottom)

    internal fun near(other: IntRectBounds, tolerance: Float): Boolean =
        abs(left - other.left) <= tolerance && abs(top - other.top) <= tolerance &&
            abs(right - other.right) <= tolerance && abs(bottom - other.bottom) <= tolerance
}

object VisTouchPolicy {
    const val SESSION_WINDOW_FLAGS: Int =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH

    const val MAX_SIDE_EXCLUSION_HEIGHT_DP = 160f
    const val SIDE_EXCLUSION_WIDTH_DP = 56f

    fun sessionWindowFlags(
        hasRegion: Boolean,
        focusable: Boolean,
    ): Int {
        if (!hasRegion) return 0
        val input = if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        return WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or input
    }

    fun computeBackGestureEdges(
        width: Int,
        height: Int,
        leftInset: Int,
        rightInset: Int,
        focused: Boolean,
    ): List<IntRectBounds> {
        if (!focused || width <= 0 || height <= 0) return emptyList()
        val edges = ArrayList<IntRectBounds>(2)
        if (leftInset > 0) {
            edges.add(IntRectBounds(0, 0, min(leftInset, width), height))
        }
        if (rightInset > 0) {
            edges.add(IntRectBounds((width - rightInset).coerceAtLeast(0), 0, width, height))
        }
        return edges
    }

    fun computeSideExclusionRect(
        edge: PerimeterWall,
        centerY: Float,
        width: Int,
        height: Int,
        density: Float,
    ): IntRectBounds? {
        if (edge != PerimeterWall.Left && edge != PerimeterWall.Right) return null
        if (width <= 0 || height <= 0) return null
        val d = density.coerceAtLeast(1f)
        val halfH = (MAX_SIDE_EXCLUSION_HEIGHT_DP * 0.5f * d).roundToInt()
        val stripW = (SIDE_EXCLUSION_WIDTH_DP * d).roundToInt().coerceAtMost(width)
        val top = (centerY.roundToInt() - halfH).coerceIn(0, (height - 1).coerceAtLeast(0))
        val bottom = (centerY.roundToInt() + halfH).coerceIn(top + 1, height)
        return if (edge == PerimeterWall.Right) {
            IntRectBounds((width - stripW).coerceAtLeast(0), top, width, bottom)
        } else {
            IntRectBounds(0, top, stripW, bottom)
        }
    }
}

internal fun backGestureEdges(
    insets: WindowInsetsCompat,
    width: Int,
    height: Int,
    focused: Boolean,
): List<Rect> {
    val gesture = insets.getInsets(WindowInsetsCompat.Type.systemGestures())
    return VisTouchPolicy.computeBackGestureEdges(
        width = width,
        height = height,
        leftInset = gesture.left,
        rightInset = gesture.right,
        focused = focused,
    ).map { it.toAndroidRect() }
}

internal fun outsideTouchListener(onOutside: () -> Unit): View.OnTouchListener =
    View.OnTouchListener { _, event ->
        if (event.actionMasked != MotionEvent.ACTION_OUTSIDE) return@OnTouchListener false
        onOutside()
        true
    }

internal class VisTouchRegion(
    private val onChanged: (hasRegion: Boolean, focusable: Boolean) -> Unit,
) {
    private var region: Region? = null
    private var outside: Rect? = null

    fun watchOutside(bounds: Rect?) {
        if (outside == bounds) return
        outside = bounds
        if (region != null) onChanged(true, focusable)
    }

    fun outsidePanel(x: Int, y: Int) = outside?.contains(x, y) == true &&
        region?.let { !it.isEmpty && !it.contains(x, y) } == true
    private var published: IntRectBounds? = null
    private var publishedShape: List<ContourOp>? = null
    private var focusable: Boolean = false

    fun updateFromOps(
        ops: List<ContourOp>,
        width: Int,
        height: Int,
        marginPx: Float,
        focusable: Boolean,
        offsetY: Int = 0,
        trackShape: Boolean = false,
    ) {
        if (ops.isEmpty() || width <= 0 || height <= 0) {
            clear()
            return
        }
        val bounds = GooseLiquidGeometry.contourBounds(ops, marginPx)
        val next = IntRectBounds(
            floor(bounds.left).toInt().coerceIn(0, width),
            (floor(bounds.top).toInt() + offsetY).coerceIn(0, height),
            ceil(bounds.right).toInt().coerceIn(0, width),
            (ceil(bounds.bottom).toInt() + offsetY).coerceIn(0, height),
        )
        val padded = marginPx > 0.5f
        val shape = if (trackShape) ops else null
        if (padded && publishedShape === shape && focusable == this.focusable &&
            published?.near(next, marginPx * 0.4f) == true
        ) return
        val clip = Region(next.left, next.top, next.right, next.bottom)
        published = next.takeIf { padded }
        publishedShape = shape
        region = run {
            val path = Path()
            for (op in ops) {
                when (op) {
                    is ContourOp.Move -> path.moveTo(op.p.x, op.p.y)
                    is ContourOp.Line -> path.lineTo(op.p.x, op.p.y)
                    is ContourOp.Cubic -> path.cubicTo(op.c1.x, op.c1.y, op.c2.x, op.c2.y, op.end.x, op.end.y)
                    ContourOp.Close -> path.close()
                }
            }
            path.offset(0f, offsetY.toFloat())
            val touchable = Region()
            if (!touchable.setPath(path, clip)) clip else touchable
        }
        this.focusable = focusable
        onChanged(true, focusable)
    }

    fun callArea(bounds: Rect, keyboard: Boolean) {
        published = null
        publishedShape = null
        region = Region(bounds)
        focusable = keyboard
        onChanged(true, keyboard)
    }

    fun followHead(x: Float, y: Float, radius: Float) {
        published = null
        publishedShape = null
        region = Region((x - radius).toInt(), (y - radius).toInt(), (x + radius).toInt(), (y + radius).toInt())
        focusable = false
        onChanged(true, false)
    }

    fun expandFullScreen(
        width: Int,
        height: Int,
        focusable: Boolean,
    ) {
        if (width <= 0 || height <= 0) return
        published = null
        publishedShape = null
        region = Region(0, 0, width, height)
        this.focusable = focusable
        onChanged(true, focusable)
    }

    fun clear() {
        region = null
        published = null
        publishedShape = null
        focusable = false
        onChanged(false, false)
    }

    fun applyTo(
        outInsets: VoiceInteractionSession.Insets,
        backEdges: List<Rect> = emptyList(),
    ): Boolean {
        val touchable = region ?: return false
        outInsets.contentInsets.setEmpty()
        outInsets.touchableInsets = VoiceInteractionSession.Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(touchable)
        if (!touchable.isEmpty) outside?.let { outInsets.touchableRegion.op(it, Region.Op.UNION) }
        if (focusable && !touchable.isEmpty) {
            backEdges.forEach { outInsets.touchableRegion.op(it, Region.Op.UNION) }
        }
        return true
    }
}
