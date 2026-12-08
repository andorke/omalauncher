package dev.omalauncher.ui.home

import android.util.SparseIntArray
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

internal class GooseGrid(width: Float, height: Float, private val colors: Array<Color>) {
    val cell = minOf(width, height) / GooseKingFrames.SIZE
    val dot = cell * 0.84f
    val center = Offset(width * 0.5f, height * 0.5f)
    private val left = (width - cell * GooseKingFrames.SIZE) * 0.5f
    private val top = (height - cell * GooseKingFrames.SIZE) * 0.5f
    val points = List(GooseKingFrames.SIZE * GooseKingFrames.SIZE) { i ->
        Offset(left + cell * (i % GooseKingFrames.SIZE + 0.5f), top + cell * (i / GooseKingFrames.SIZE + 0.5f))
    }

    fun color(code: Byte) = colors[code.toInt()]

    fun radius(code: Byte) = dot * if (code == GooseKingFrames.DIM) 0.45f else 0.5f

    fun flightPoint(index: Int, flight: GooseFlatFlight?): Offset {
        val point = points[index]
        if (flight == null) return point
        val delta = (point - center) / cell
        return center + flight.project(delta.x, delta.y) * cell
    }

    fun flightRadius(index: Int, code: Byte, flight: GooseFlatFlight?): Float {
        val column = (points[index].x - center.x) / cell
        return radius(code) * (flight?.dotScale(column) ?: 1f)
    }
}

internal class GooseSnapSeed(val points: List<ProjectedSphere>) {
    private val byKey = SparseIntArray(points.size)

    init {
        for (i in points.indices) byKey.put(points[i].key, i)
    }

    fun point(key: Int): ProjectedSphere? {
        val i = byKey.get(key, -1)
        return if (i < 0) null else points[i]
    }
}

internal class GooseProjection {
    val stageDim = mutableFloatStateOf(0f)
    val stageActive = mutableStateOf(false)
    val returnPortal = mutableStateOf<GooseReturnPortalPose?>(null)
    val clayTo3dActive = mutableStateOf(false)
    val clayTo3dV1Playing = mutableStateOf(false)
    val clayTo3dV2Playing = mutableStateOf(false)
    val clayTo3dElapsedMs = mutableFloatStateOf(0f)
    val clayTo3dFlatFrame = mutableStateOf<ByteArray?>(null)
    val clayTo3dColors = mutableStateOf<Array<Color>?>(null)
    val claySnapActive = mutableStateOf(false)
    val claySnapV3Visible = mutableStateOf(false)
    val claySnapV4Playing = mutableStateOf(false)
    val claySnapRewinding = mutableStateOf(false)
    val pool = ArrayList<ProjectedSphere>()
    private val source = ArrayList<ProjectedSphere>()
    private val byKey = SparseIntArray()
    private val seats = SparseIntArray()
    private val targetKeys = SparseIntArray()
    private val claimed = BooleanArray(GooseKingFrames.SIZE * GooseKingFrames.SIZE)
    private val looseDots = ByteArray(claimed.size)
    private val looseAlpha = FloatArray(claimed.size)
    private val sourceDots = ByteArray(claimed.size)
    private val sourceAlpha = FloatArray(claimed.size)
    private var hasLooseDots = false
    private var hadLooseDots = false
    private var looseFlight: GooseFlatFlight? = null
    private var sourceFlight: GooseFlatFlight? = null
    private var count = 0
    private var previousGrid: GooseGrid? = null
    private var originGrid: GooseGrid? = null
    private var lastDrawNanos = 0L
    private var key: Any? = null
    private var sourceCount = 0
    private var lastFlatNanos = 0L
    var flatFlight: GooseFlatFlight? = null
        private set
    var flatVelocity = Offset.Zero
        private set

    private var impact = Offset.Unspecified
    private var glow: Brush? = null
    private var glowColor = Color.Unspecified
    private var glowCenter = Offset.Zero
    private var glowRadius = 0f
    private val lastX = FloatArray(288)
    private val lastY = FloatArray(288)
    private val drawnAt = LongArray(288)

    fun spotlight(color: Color, x: Float, y: Float, radius: Float): Brush {
        val center = Offset(x, y)
        if (glow == null || color != glowColor || center != glowCenter || radius != glowRadius) {
            glowColor = color
            glowCenter = center
            glowRadius = radius
            glow = Brush.radialGradient(0f to color.copy(alpha = 0.24f), 1f to Color.Transparent, center = center, radius = radius)
        }
        return checkNotNull(glow)
    }

    fun impactAt(point: Offset): Offset {
        if (impact == Offset.Unspecified) impact = point
        return impact
    }

    val hasVolume get() = count != 0

    fun hideVolume() {
        for (i in 0 until count) pool[i].alpha = 0f
    }

    fun finishStage() {
        returnPortal.value = null
        stageDim.floatValue = 0f
        stageActive.value = false
        clayTo3dActive.value = false
        clayTo3dV1Playing.value = false
        clayTo3dV2Playing.value = false
        clayTo3dElapsedMs.floatValue = 0f
        clayTo3dFlatFrame.value = null
        clayTo3dColors.value = null
    }

    fun capture(): GooseSnapSeed? =
        if (count == 0) null else GooseSnapSeed(List(count) { i -> ProjectedSphere().apply { copyFrom(pool[i]) } })

    fun clear() {
        flatFlight = null
        flatVelocity = Offset.Zero
        if (count == 0 && pool.isEmpty()) return
        pool.clear()
        source.clear()
        byKey.clear()
        seats.clear()
        previousGrid = null
        originGrid = null
        glow = null
        drawnAt.fill(0L)
        count = 0
        sourceCount = 0
        hasLooseDots = false
        hadLooseDots = false
        looseFlight = null
        sourceFlight = null
        key = null
    }

    fun recordFlat(flight: GooseFlatFlight) {
        val now = System.nanoTime()
        val interval = (now - lastFlatNanos) / 1_000_000f
        val previous = flatFlight
        flatVelocity = if (previous != null && interval in 1f..90f) {
            Offset(
                ((flight.x - previous.x) / interval).coerceIn(-0.15f, 0.15f),
                ((flight.y - previous.y) / interval).coerceIn(-0.15f, 0.15f),
            )
        } else Offset.Zero
        lastFlatNanos = now
        flatFlight = flight
        count = 0
        hasLooseDots = false
    }

    fun begin(next: Any?) {
        if (key === next) return
        key = next
        impact = Offset.Unspecified
        seats.clear()
        claimed.fill(false)
        byKey.clear()
        sourceCount = if (next != null) count else 0
        hadLooseDots = sourceCount != 0 && hasLooseDots
        sourceFlight = looseFlight.takeIf { hadLooseDots }
        if (hadLooseDots) {
            looseDots.copyInto(sourceDots)
            looseAlpha.copyInto(sourceAlpha)
        }
        originGrid = previousGrid
        val retainVelocity = System.nanoTime() - lastDrawNanos < 90_000_000L
        for (i in 0 until sourceCount) {
            if (i == source.size) source.add(ProjectedSphere())
            val before = pool[i]
            source[i].copyFrom(before)
            if (!retainVelocity) {
                source[i].vx = 0f
                source[i].vy = 0f
            }
            byKey.put(before.key, i)
        }
    }

    fun blendScene(used: Int, progress: Float, grid: GooseGrid, lift: Boolean): Int {
        if (progress >= 1f || sourceCount == 0) return used
        val scale = grid.cell / (originGrid?.cell ?: grid.cell)
        val keep = 1f - gooseEase(progress, 0.08f, 0.82f)
        val center = GooseKingFrames.SIZE * grid.cell * 0.5f
        var end = used
        targetKeys.clear()
        for (i in 0 until used) {
            val p = pool[i]
            targetKeys.put(p.key, i)
            val previousIndex = byKey.get(p.key, -1)
            if (previousIndex < 0) {
                val enter = gooseEase(progress, 0.16f, 0.94f)
                p.x += (center - p.x) * (1f - enter) * 0.18f
                p.y += grid.cell * (1f - enter) * 1.8f
                p.alpha *= enter
                p.r *= 0.64f + 0.36f * enter
                continue
            }
            val from = source[previousIndex]
            val t = if (lift) progress else gooseEase(progress, p.stagger, 1f)
            val momentum = progress * (1f - progress) * (1f - progress) * 3f
            p.x = blend(from.x * scale, p.x, t) + from.vx * momentum
            p.y = blend(from.y * scale, p.y, t) + from.vy * momentum
            p.z = blend(from.z, p.z, t)
            p.r = blend(from.r * scale, p.r, t)
            p.plush = blend(from.plush, p.plush, t)
            p.flat = from.flat * (1f - t)
            p.alpha = blend(from.alpha, p.alpha, t)
            p.col = blendGooseColor(from.col, p.col, t)
            p.hi = blendGooseColor(from.hi, p.hi, t)
            p.vx = p.x - from.x * scale
            p.vy = p.y - from.y * scale
        }

        for (i in 0 until sourceCount) {
            val from = source[i]
            if (targetKeys.get(from.key, -1) >= 0) continue
            if (keep <= 0f || end - used >= 64) break
            if (from.alpha <= 0.02f) continue
            if (end == pool.size) pool.add(ProjectedSphere())
            val p = pool[end++]
            p.copyFrom(from)
            p.x = from.x * scale + grid.cell * (1f - keep) * 2.2f
            p.y = from.y * scale - grid.cell * (1f - keep) * 1.4f
            p.r *= scale * (0.66f + 0.34f * keep)
            p.alpha *= keep
        }
        return end
    }

    fun lift(used: Int, formation: Float, grid: GooseGrid, frame: ByteArray, flight: GooseFlatFlight?): Int {
        if (sourceCount != 0) return blendScene(used, formation, grid, lift = true)
        if (formation >= 1f) return used
        for (i in 0 until used) {
            val p = pool[i]
            val t = gooseEase(formation, p.stagger * 0.55f, 1f)
            val index = seat(p, frame)
            if (index < 0) {
                p.alpha *= t
                p.r *= 0.5f + t * 0.5f
            } else {
                bind(p, frame[index], grid, index, 1f - t, flight)
            }
        }
        return used
    }

    fun fold(volume: Float, grid: GooseGrid, frame: ByteArray, flight: GooseFlatFlight): Int {
        val scale = grid.cell / (originGrid?.cell ?: grid.cell)
        val momentum = (1f - volume) * volume * volume * 3f
        for (i in 0 until sourceCount) {
            val p = pool[i]
            p.copyFrom(source[i])
            p.x = p.x * scale + p.vx * momentum
            p.y = p.y * scale + p.vy * momentum
            p.r *= scale
            val index = seat(p, frame)
            if (index < 0) {
                p.alpha *= volume
                p.r *= 0.6f + volume * 0.4f
            } else {
                bind(p, frame[index], grid, index, 1f - volume, flight)
            }
        }
        return sourceCount
    }

    fun record(used: Int, grid: GooseGrid) {
        flatFlight = null
        flatVelocity = Offset.Zero
        val now = System.nanoTime()
        val limit = grid.cell * 0.9f
        for (i in 0 until used) {
            val p = pool[i]
            val id = p.key
            if (id !in drawnAt.indices) continue
            val prev = drawnAt[id]
            if (grid === previousGrid && now - prev in 1..90_000_000L) {
                p.vx = (p.x - lastX[id]).coerceIn(-limit, limit)
                p.vy = (p.y - lastY[id]).coerceIn(-limit, limit)
            } else {
                p.vx = 0f
                p.vy = 0f
            }
            lastX[id] = p.x
            lastY[id] = p.y
            drawnAt[id] = now
        }
        count = used
        previousGrid = grid
        lastDrawNanos = now
    }

    fun noLooseDots() {
        hasLooseDots = false
        looseFlight = null
    }

    fun DrawScope.drawUnpairedDots(
        grid: GooseGrid,
        frame: ByteArray,
        alpha: Float,
        flight: GooseFlatFlight?,
        lifting: Boolean = false,
    ) {
        hasLooseDots = false
        looseFlight = if (lifting && hadLooseDots) sourceFlight else flight
        if (lifting && alpha <= 0.01f) return
        val newScale = if (lifting && sourceCount != 0) 0f else alpha
        val oldScale = if (!hadLooseDots) 0f else if (lifting) alpha else 1f - alpha
        for (index in frame.indices) {
            val current = frame[index]
            val now = if (current != GooseKingFrames.OFF && !claimed[index]) newScale else 0f
            val before = if (oldScale > 0f) sourceAlpha[index] * oldScale else 0f
            val opacity = maxOf(now, before)
            looseAlpha[index] = opacity
            if (opacity <= 0.01f) continue
            val code = if (before > now) sourceDots[index] else current
            looseDots[index] = code
            hasLooseDots = true
            val point = grid.flightPoint(index, flight)
            val position = if (before == 0f) point else {
                val origin = grid.flightPoint(index, sourceFlight)
                origin + (point - origin) * (now / (now + before))
            }
            val radius = grid.flightRadius(index, code, looseFlight) * (0.6f + opacity * 0.4f)
            drawCircle(grid.color(code).copy(alpha = opacity), radius, position)
        }
    }

    private fun seat(p: ProjectedSphere, frame: ByteArray): Int {
        if (p.seat < 0) return -1
        val cached = seats.get(p.key, -2)
        if (cached != -2) return cached
        val n = GooseKingFrames.SIZE
        val x = p.seat % n
        val y = p.seat / n
        var index = -1
        var best = 121
        for (i in frame.indices) {
            if (frame[i] == GooseKingFrames.OFF || claimed[i]) continue
            val dx = i % n - x
            val dy = i / n - y
            val d = dx * dx + dy * dy
            if (d < best) {
                index = i
                best = d
            }
        }
        if (index >= 0) claimed[index] = true
        seats.put(p.key, index)
        return index
    }

    private fun bind(p: ProjectedSphere, code: Byte, grid: GooseGrid, index: Int, flat: Float, flight: GooseFlatFlight?) {
        val point = grid.flightPoint(index, flight)
        p.x = blend(p.x, point.x, flat)
        p.y = blend(p.y, point.y, flat)
        p.z *= 1f - flat
        p.r = blend(p.r, grid.flightRadius(index, code, flight), flat)
        p.col = blendGooseColor(p.col, grid.color(code), flat)
        p.plush *= 1f - flat
        p.flat = blend(p.flat, 1f, flat)
        p.alpha = blend(p.alpha, 1f, flat)
    }
}

private fun blend(a: Float, b: Float, t: Float) = a + (b - a) * t

internal fun blendGooseColor(a: Color, b: Color, t: Float): Color =
    when {
        a == b || t <= 0f -> a
        t >= 1f -> b
        else -> Color(blend(a.red, b.red, t), blend(a.green, b.green, t), blend(a.blue, b.blue, t))
    }
