package dev.omalauncher.digitalassistant.physics

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

enum class PerimeterWall {
    Top,
    Right,
    Bottom,
    Left,
}

data class PerimeterSample(
    val x: Float,
    val y: Float,
    val nx: Float,
    val ny: Float,
    val tx: Float,
    val ty: Float,
    val wall: PerimeterWall,
)

object PerimeterTrack {
    const val SIDE_STRETCH_FRACTION = 0.40f
    const val SIDE_DOCK_CATCH_FRACTION = 0.25f
    const val BOTTOM_SIDE_ZONE_FRACTION = 0.22f
    const val DROP_TO_BOTTOM_Y_FRACTION = 0.78f
    const val DROP_TO_BOTTOM_X_MARGIN = 0.14f

    fun length(width: Float, height: Float): Float = 2f * (width + height)

    fun wrap(s: Float, perimLen: Float): Float {
        if (perimLen <= 0f) return 0f
        return ((s % perimLen) + perimLen) % perimLen
    }

    fun samplePerimeter(s: Float, width: Float, height: Float): PerimeterSample {
        val p = length(width, height)
        val w = wrap(s, p)
        return when {
            w < width -> PerimeterSample(
                x = w,
                y = 0f,
                nx = 0f,
                ny = 1f,
                tx = 1f,
                ty = 0f,
                wall = PerimeterWall.Top,
            )
            w < width + height -> PerimeterSample(
                x = width,
                y = w - width,
                nx = -1f,
                ny = 0f,
                tx = 0f,
                ty = 1f,
                wall = PerimeterWall.Right,
            )
            w < 2f * width + height -> PerimeterSample(
                x = width - (w - width - height),
                y = height,
                nx = 0f,
                ny = -1f,
                tx = -1f,
                ty = 0f,
                wall = PerimeterWall.Bottom,
            )
            else -> PerimeterSample(
                x = 0f,
                y = height - (w - 2f * width - height),
                nx = 1f,
                ny = 0f,
                tx = 0f,
                ty = -1f,
                wall = PerimeterWall.Left,
            )
        }
    }

    fun sampleSmoothRoot(
        s: Float,
        width: Float,
        height: Float,
        cornerRadiusPx: Float = 34f,
    ): PerimeterSample {
        val p0 = samplePerimeter(s, width, height)
        val pA = samplePerimeter(s - cornerRadiusPx * 0.65f, width, height)
        val pB = samplePerimeter(s + cornerRadiusPx * 0.65f, width, height)
        val x = p0.x * 0.5f + (pA.x + pB.x) * 0.25f
        val y = p0.y * 0.5f + (pA.y + pB.y) * 0.25f
        var nx = p0.nx * 0.5f + (pA.nx + pB.nx) * 0.25f
        var ny = p0.ny * 0.5f + (pA.ny + pB.ny) * 0.25f
        val len = hypot(nx.toDouble(), ny.toDouble()).toFloat().coerceAtLeast(1e-4f)
        nx /= len
        ny /= len
        return PerimeterSample(
            x = x,
            y = y,
            nx = nx,
            ny = ny,
            tx = -ny,
            ty = nx,
            wall = p0.wall,
        )
    }

    fun edgePoint(s: Float, width: Float, height: Float, corners: ScreenCornerRadii): PerimeterSample {
        val length = length(width, height)
        val k = wrap(s, length)
        val corner = when {
            k < width * .5f || k > length - height * .5f -> 0
            k < width + height * .5f -> 1
            k < width * 1.5f + height -> 2
            else -> 3
        }
        val radius = when (corner) {
            0 -> corners.topLeft
            1 -> corners.topRight
            2 -> corners.bottomRight
            else -> corners.bottomLeft
        }.coerceIn(0f, minOf(width, height) * .45f)
        val pivot = when (corner) {
            0 -> 0f
            1 -> width
            2 -> width + height
            else -> width * 2f + height
        }
        val dist = shortestPerimDelta(pivot, s, length)
        val point = samplePerimeter(s, width, height)
        val nx: Float
        val ny: Float
        val x: Float
        val y: Float
        if (abs(dist) < radius) {
            val theta = (corner - .5f + dist / (2f * radius)) * PI.toFloat() * .5f
            nx = -sin(theta)
            ny = cos(theta)
            val cx = if (corner == 1 || corner == 2) width - radius else radius
            val cy = if (corner >= 2) height - radius else radius
            x = cx - nx * radius
            y = cy - ny * radius
        } else {
            nx = point.nx
            ny = point.ny
            x = point.x
            y = point.y
        }
        return PerimeterSample(x, y, nx, ny, -ny, nx, point.wall)
    }

    fun resolveAnchorWall(
        hx: Float,
        hy: Float,
        width: Float,
        height: Float,
        currentWall: PerimeterWall,
        dragOrigin: PerimeterWall? = null,
        pullSnapY: Float = height * 0.78f,
        topBand: Float = 0f,
        sideMargin: Float = width * SIDE_DOCK_CATCH_FRACTION,
        camera: CameraCatch? = null,
    ): PerimeterWall {
        if (hy <= topBand && camera != null && !camera.wide && abs(hx - camera.cx) <= camera.radius) return PerimeterWall.Top
        val followingTop = currentWall == PerimeterWall.Top && hy < height * .5f
        if ((hy <= topBand || followingTop) && hx in sideMargin..(width - sideMargin)) return PerimeterWall.Top
        if (dragOrigin == PerimeterWall.Bottom) {
            val sideEdgeZone = width * BOTTOM_SIDE_ZONE_FRACTION
            if (hy <= pullSnapY || hx <= sideEdgeZone || hx >= width - sideEdgeZone) {
                return if (hx < width * 0.5f) PerimeterWall.Left else PerimeterWall.Right
            }
            return PerimeterWall.Bottom
        }
        val stretchMax = width * SIDE_STRETCH_FRACTION
        val dockCatch = width * SIDE_DOCK_CATCH_FRACTION
        return when (currentWall) {
            PerimeterWall.Left -> {
                if (hy > height * DROP_TO_BOTTOM_Y_FRACTION && hx > width * DROP_TO_BOTTOM_X_MARGIN) {
                    PerimeterWall.Bottom
                } else if (hx <= stretchMax) {
                    PerimeterWall.Left
                } else if (hy < height * 0.5f) {
                    PerimeterWall.Top
                } else {
                    PerimeterWall.Bottom
                }
            }
            PerimeterWall.Right -> {
                if (hy > height * DROP_TO_BOTTOM_Y_FRACTION && hx < width * (1f - DROP_TO_BOTTOM_X_MARGIN)) {
                    PerimeterWall.Bottom
                } else if (hx >= width - stretchMax) {
                    PerimeterWall.Right
                } else if (hy < height * 0.5f) {
                    PerimeterWall.Top
                } else {
                    PerimeterWall.Bottom
                }
            }
            PerimeterWall.Top, PerimeterWall.Bottom -> {
                when {
                    hx <= dockCatch -> PerimeterWall.Left
                    hx >= width - dockCatch -> PerimeterWall.Right
                    hy < height * 0.5f -> PerimeterWall.Top
                    else -> PerimeterWall.Bottom
                }
            }
        }
    }

    fun wallToPerimeterS(
        wall: PerimeterWall,
        hx: Float,
        hy: Float,
        width: Float,
        height: Float,
        padX: Float = width * 0.15f,
        padY: Float = height * 0.11f,
    ): Float {
        val clampedY = hy.coerceIn(padY, (height - padY).coerceAtLeast(padY))
        val clampedX = hx.coerceIn(padX, (width - padX).coerceAtLeast(padX))
        return when (wall) {
            PerimeterWall.Top -> clampedX
            PerimeterWall.Right -> width + clampedY
            PerimeterWall.Bottom -> width + height + (width - clampedX)
            PerimeterWall.Left -> 2f * width + height + (height - clampedY)
        }
    }

    fun shortestPerimDelta(fromS: Float, toS: Float, perimLen: Float): Float {
        if (perimLen <= 0f) return 0f
        var d = ((toS - fromS) % perimLen + perimLen) % perimLen
        if (d > perimLen * 0.5f) d -= perimLen
        return d
    }
}

internal class UpperThrow private constructor(
    private val reach: Float,
    private val releaseAngle: Float,
) {
    companion object {
        fun start(
            s: Float, goal: Float, width: Float, height: Float, root: PerimeterSample,
            jump: CameraJump?, headX: Float, headY: Float,
        ): UpperThrow? {
            val perimeter = PerimeterTrack.length(width, height)
            val delta = PerimeterTrack.shortestPerimDelta(s, goal, perimeter)
            if (s > width && s + delta in width..perimeter) return null
            val base = attachment(root, jump)
            val dx = headX - base.x
            val dy = headY - base.y
            return UpperThrow(hypot(dx, dy).coerceAtLeast(1f), atan2(dx, dy))
        }

        private fun attachment(root: PerimeterSample, jump: CameraJump?): PointF2 {
            val edge = PointF2(root.x, root.y)
            return jump?.neckBase(edge) ?: edge
        }
    }

    fun head(
        root: PerimeterSample, jump: CameraJump?, width: Float, height: Float, density: Float, age: Float,
        destination: PerimeterWall, arrived: Boolean,
    ): PointF2? {
        if (arrived || (root.wall == destination && abs(root.ny) < .001f && jump == null)) return null
        val base = attachment(root, jump)
        val t = (age / .16f).coerceIn(0f, 1f)
        val swing = (.5f - base.x / width) * .96f
        val inset = minOf(32f * density, width * .45f, height * .45f)
        val maxAngle = acos(((inset - base.y) / reach).coerceIn(-1f, 1f))
        val angle = (releaseAngle + (swing - releaseAngle) * t * t * (3f - 2f * t)).coerceIn(-maxAngle, maxAngle)
        val x = (base.x + reach * sin(angle)).coerceIn(inset, width - inset)
        val dx = x - base.x
        val dy = sqrt((reach * reach - dx * dx).coerceAtLeast(0f))
        val y = if (cos(angle) < 0f) base.y - dy else base.y + dy
        return PointF2(x, y.coerceIn(inset, height - inset))
    }
}

internal class PerimeterGlide {
    var tip = 0f
        private set

    fun begin(s: Float) {
        tip = s
    }

    fun advance(target: Float, length: Float, density: Float, dt: Float, lens: CameraCatch?) {
        val delta = PerimeterTrack.shortestPerimDelta(tip, target, length)
        val speed = (delta * (1f - exp(-dt * 32f)) / dt).coerceIn(-2400f * density, 2400f * density)
        val step = if (lens == null) speed else {
            val gap = PerimeterTrack.shortestPerimDelta(lens.cx, tip, length)
            lens.rootSpeed(gap, speed, dt)
        }
        tip = PerimeterTrack.wrap(tip + step * dt, length)
    }

    fun arrived(target: Float, length: Float, density: Float) =
        abs(PerimeterTrack.shortestPerimDelta(tip, target, length)) < density
}
