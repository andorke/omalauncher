package dev.omalauncher.digitalassistant.ui

import dev.omalauncher.ui.NothingSurfaceColors
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.util.lerp
import dev.omalauncher.digitalassistant.physics.PointF2
import dev.omalauncher.digitalassistant.physics.UnifiedDropGeometry
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import dev.omalauncher.digitalassistant.physics.CameraCatch
import dev.omalauncher.digitalassistant.physics.CameraJump
import dev.omalauncher.digitalassistant.physics.ContourOp
import dev.omalauncher.digitalassistant.physics.GooseLiquidGeometry
import dev.omalauncher.digitalassistant.physics.GooseMotionController
import dev.omalauncher.digitalassistant.physics.NeckPose
import dev.omalauncher.digitalassistant.physics.PerimeterSample
import dev.omalauncher.digitalassistant.physics.PerimeterWall
import dev.omalauncher.digitalassistant.state.PresentationMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

internal class SideLanding(
    val progress: Float,
    val root: PerimeterSample,
    val contour: (UnifiedDropGeometry) -> List<ContourOp>,
)

data class EmotionNeckChoreography(
    val headDx: Float,
    val headDy: Float,
    val pitchRad: Float,
    val midDx: Float,
    val midDy: Float,
)

enum class GooseEmotion {
    Wake,
    Listen,
    Speak,
    Work,
    Think,
    Suspicious,
    Done,
    Cool,
    Love,
    Rage,
    Error,
    Sleep,
    Shock,
    Party,
}

object GooseEmotionResolver {
    fun resolve(
        mode: PresentationMode,
        isSideDocked: Boolean,
        neckInFlight: Boolean,
        outwardDismissProg: Float,
        sleepMorph: Float,
        micDenied: Boolean,
        agentThinking: Boolean,
        wakeActive: Boolean,
        doneActive: Boolean,
        pokeActive: Boolean,
        pokeCombo: Int,
        inputRequested: Boolean,
    ): GooseEmotion {
        if (neckInFlight) {
            return if (outwardDismissProg >= 0.45f) GooseEmotion.Error else GooseEmotion.Shock
        }
        if (pokeActive) {
            return when (pokeCombo) {
                1 -> GooseEmotion.Shock
                2 -> GooseEmotion.Error
                3 -> GooseEmotion.Rage
                else -> GooseEmotion.Party
            }
        }
        if (micDenied && mode != PresentationMode.Working && mode != PresentationMode.Speaking) {
            return GooseEmotion.Error
        }
        if (mode == PresentationMode.Approval) return GooseEmotion.Suspicious
        if (mode == PresentationMode.Listening) return GooseEmotion.Listen
        if (mode == PresentationMode.Speaking) return GooseEmotion.Speak
        if (mode == PresentationMode.Working) {
            return if (agentThinking) GooseEmotion.Think else GooseEmotion.Work
        }
        if (doneActive) return GooseEmotion.Done
        if (wakeActive) return GooseEmotion.Wake
        if (isSideDocked && sleepMorph > 0.5f) return GooseEmotion.Sleep
        if (inputRequested || mode == PresentationMode.Dialog) return GooseEmotion.Cool
        return GooseEmotion.Cool
    }
}

internal class LedPoints(capacity: Int) {
    private var xy = FloatArray(capacity * 2)
    private var size = 0

    fun add(x: Float, y: Float) {
        if (size == xy.size) xy = xy.copyOf(size * 2)
        xy[size++] = x
        xy[size++] = y
    }

    fun clear() { size = 0 }

    fun draw(canvas: android.graphics.Canvas, paint: android.graphics.Paint, ink: Color, diameter: Float) {
        if (size == 0) return
        paint.color = ink.toArgb()
        paint.strokeWidth = diameter
        canvas.drawPoints(xy, 0, size, paint)
    }
}

class LedDotScratch {
    internal val buckets = Array(9) { LedPoints(64) }
    internal val glowBuckets = Array(9) { LedPoints(24) }
    internal val smallBuckets = Array(9) { LedPoints(12) }
    internal val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = android.graphics.Paint.Cap.ROUND
    }
    internal val liquid = LiquidOutline()
    val casingPath: Path = Path()
    internal val jumpPath = Path()
    internal val jumpBuckets = Array(9) { LedPoints(16) }

    fun clearDots() {
        for (list in buckets) list.clear()
        for (list in glowBuckets) list.clear()
        for (list in smallBuckets) list.clear()
    }
}

object GooseFacePainter {
    private const val OFF = 0
    private const val FG = 1
    private const val DIM = 2
    private const val SIGNAL = 3
    private const val ERROR = 4
    private const val CROWN = 5
    private const val BEAK = 6
    private const val CHEEK = 7
    private const val OK = 8

    private val ColorFg = Color(0xFFF6F7FA)
    private val ColorDim = Color(0xFF6A7282)
    private val ColorError = Color(0xFFE85D5D)
    private val ColorCrown = Color(0xFFFFD04A)
    private val ColorBeak = Color(0xFFFF7E29)
    private val ColorCheek = Color(0xFFE03A44)
    private val ColorOk = Color(0xFF7CE38B)

    private val drawOrder = intArrayOf(FG, DIM, OFF, SIGNAL, ERROR, CROWN, BEAK, CHEEK, OK)
    private val palette = listOf(Color.Black, ColorFg, ColorDim, Color.Unspecified, ColorError, ColorCrown, ColorBeak, ColorCheek, ColorOk)

    private val HeadRows = arrayOf(
        " WWWW ",
        "WWWWWW",
        "WWWWWW",
        "WWWWWW",
        " WWWW ",
    )

    private val NeckOffsets = floatArrayOf(-1.5f, -0.5f, 0.5f, 1.5f)
    private val JumpBody = arrayOf(
        "     WWWWWW",
        "    WWWWWWWW",
        "   WWWWWWWWWW",
        "  WWWWDDDDWWWW",
        " WWWWDDDDWWWWW",
        "WW  WWWWWWWWWW",
        "      WWWWWWW",
    )
    const val MAX_FORWARD_HEAD_EXCURSION_CELLS = 2.3f

    fun emotionNeckChoreography(
        emotion: GooseEmotion,
        timeSec: Float,
        cell: Float,
        dir: Float,
        voiceLevel: Float,
        compact: Boolean,
        inBlackBg: Boolean,
    ): EmotionNeckChoreography {
        if (!inBlackBg) return EmotionNeckChoreography(0f, 0f, 0f, 0f, 0f)
        val t = timeSec
        val cScale = if (compact) 0.48f else 1f
        val maxFwd = MAX_FORWARD_HEAD_EXCURSION_CELLS * cell
        fun clampFwd(dx: Float): Float =
            if (dx * dir > maxFwd) dir * maxFwd else dx

        return when (emotion) {
            GooseEmotion.Listen, GooseEmotion.Speak -> EmotionNeckChoreography(
                headDx = clampFwd(dir * (0.9f + voiceLevel * 0.65f) * cell * cScale),
                headDy = sin(t * 2.8f) * 0.65f * cell * cScale,
                pitchRad = (0.08f + voiceLevel * 0.07f) * cScale,
                midDx = dir * 1.2f * cell * cScale,
                midDy = 0f,
            )
            GooseEmotion.Work -> {
                val sw = sin(t * 4.6f)
                EmotionNeckChoreography(
                    headDx = clampFwd(sw * 1.5f * cell * cScale),
                    headDy = -abs(sw) * 0.7f * cell * cScale,
                    pitchRad = sw * dir * 0.14f * cScale,
                    midDx = -sw * 2.4f * cell * cScale,
                    midDy = 0f,
                )
            }
            GooseEmotion.Done -> {
                val hop = abs(sin(t * 6.0f))
                EmotionNeckChoreography(
                    headDx = clampFwd(dir * hop * 1.2f * cell * cScale),
                    headDy = -hop * 2.2f * cell * cScale,
                    pitchRad = -hop * 0.20f * cScale,
                    midDx = -dir * hop * 2.0f * cell * cScale,
                    midDy = hop * 1.4f * cell * cScale,
                )
            }
            GooseEmotion.Suspicious -> {
                val peek = 0.5f + 0.5f * sin(t * 2.0f)
                EmotionNeckChoreography(
                    headDx = clampFwd(dir * (0.4f + peek * 1.8f) * cell * cScale),
                    headDy = (1.0f - peek * 0.3f) * cell * cScale,
                    pitchRad = 0.12f * cScale,
                    midDx = -dir * (2.4f + peek) * cell * cScale,
                    midDy = 1.4f * cell * cScale,
                )
            }
            GooseEmotion.Think -> {
                val dr = sin(t * 1.8f)
                EmotionNeckChoreography(
                    headDx = clampFwd((-dir * 1.3f + dr * 0.8f) * cell * cScale),
                    headDy = (-1.3f + cos(t * 1.8f) * 0.55f) * cell * cScale,
                    pitchRad = (-0.22f + dr * 0.05f) * cScale,
                    midDx = dir * 2.6f * cell * cScale,
                    midDy = -0.7f * cell * cScale,
                )
            }
            GooseEmotion.Rage -> {
                val h = 0.5f + 0.5f * sin(t * 13f)
                EmotionNeckChoreography(
                    headDx = clampFwd(dir * (1.8f + h * 0.5f) * cell * cScale),
                    headDy = (0.3f + cos(t * 24f) * 0.3f) * cell * cScale,
                    pitchRad = 0.18f * cScale,
                    midDx = -dir * 2.0f * cell * cScale,
                    midDy = -1.8f * cell * cScale,
                )
            }
            GooseEmotion.Party -> {
                val b = t * 8.8f
                EmotionNeckChoreography(
                    headDx = clampFwd(sin(b) * 1.9f * cell * cScale),
                    headDy = -abs(cos(b)) * 1.8f * cell * cScale,
                    pitchRad = sin(b) * 0.26f * cScale,
                    midDx = sin(b - 1.5f) * 3.4f * cell * cScale,
                    midDy = 0f,
                )
            }
            GooseEmotion.Sleep -> {
                val br = sin(t * 1.4f)
                EmotionNeckChoreography(
                    headDx = clampFwd(dir * 0.3f * cell * cScale),
                    headDy = (1.1f + br * 0.35f) * cell * cScale,
                    pitchRad = (0.18f + br * 0.04f) * cScale,
                    midDx = -dir * 1.0f * cell * cScale,
                    midDy = 1.2f * cell * cScale,
                )
            }
            GooseEmotion.Cool -> EmotionNeckChoreography(
                headDx = clampFwd(-dir * 0.65f * cell * cScale),
                headDy = sin(t * 3.4f) * 0.42f * cell * cScale,
                pitchRad = -0.06f * cScale,
                midDx = dir * 0.8f * cell * cScale,
                midDy = 0f,
            )
            GooseEmotion.Love -> EmotionNeckChoreography(
                headDx = clampFwd(sin(t * 3.0f) * 0.8f * cell * cScale),
                headDy = cos(t * 3.0f) * 0.45f * cell * cScale,
                pitchRad = sin(t * 3.0f) * 0.09f * cScale,
                midDx = -sin(t * 3.0f) * 1.1f * cell * cScale,
                midDy = 0f,
            )
            else -> EmotionNeckChoreography(0f, 0f, 0f, 0f, 0f)
        }
    }

    fun fillPath(
        ops: List<ContourOp>,
        target: Path,
        evenOdd: Boolean = false,
    ) {
        target.reset()
        target.fillType = if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero
        for (op in ops) {
            when (op) {
                is ContourOp.Move -> target.moveTo(op.p.x, op.p.y)
                is ContourOp.Line -> target.lineTo(op.p.x, op.p.y)
                is ContourOp.Cubic -> target.cubicTo(op.c1.x, op.c1.y, op.c2.x, op.c2.y, op.end.x, op.end.y)
                ContourOp.Close -> target.close()
            }
        }
    }

    fun DrawScope.drawLiquidPanel(
        scratch: LedDotScratch,
        fill: Color,
        stretched: Boolean = false,
        body: Path = scratch.casingPath,
        contour: List<ContourOp>? = null,
    ) {
        drawPath(scratch.liquid.join(body, density, stretched, contour), fill)
    }

    internal fun DrawScope.drawLedWhiteNeckPetr(
        root: PerimeterSample,
        headX: Float,
        headY: Float,
        cell: Float,
        dir: Float,
        timeSec: Float,
        emotion: GooseEmotion,
        expression: PetrExpression,
        colors: NothingSurfaceColors,
        inBlackBg: Boolean,
        compact: Boolean,
        voiceLevel: Float,
        beakOpenAmount: Float,
        crownYOffsetPx: Float,
        crownRotRad: Float,
        gazeX: Float,
        gazeY: Float,
        midLagX: Float,
        midLagY: Float,
        scratch: LedDotScratch,
        neckPose: NeckPose = NeckPose.Rest,
        coilJoin: Offset? = null,
        coilArrival: Float = 1f,
        worldRotRad: Float = 0f,
        edgeInsetPx: Float = 0f,
        camera: CameraCatch? = null,
        wave: BeakWave? = null,
        landing: SideLanding? = null,
        dismissProgress: Float = 0f,
    ) {
        if (cell <= 0.4f) return
        val t = timeSec
        val arrival = landing?.progress ?: 0f
        val choreo = emotionNeckChoreography(
            emotion = emotion,
            timeSec = t,
            cell = cell,
            dir = dir,
            voiceLevel = voiceLevel,
            compact = compact || landing != null,
            inBlackBg = inBlackBg || landing != null,
        )

        val range = if (compact) 0.48f else ((root.y - headY) / (cell * 26f)).coerceIn(0.35f, 1f)
        val accentNod = wave?.nod ?: 0f
        val stretch = wave?.stretch ?: 0f
        val posture = if (landing == null) 1f else arrival
        val reach = choreo.headDx * posture * dir / cell + neckPose.reach * range - accentNod + stretch * 1.35f
        val drop = choreo.headDy * posture / cell + neckPose.drop * range - .5f * accentNod - .85f * stretch
        val x = headX + reach.coerceIn(-3.4f, MAX_FORWARD_HEAD_EXCURSION_CELLS) * dir * cell
        val y = headY + drop.coerceAtLeast(-2.2f) * cell
        val retreat = if (dismissProgress > 0f) GooseMotionController.retract(root, x, y, cell, dismissProgress) else null
        val base = retreat?.root ?: root
        val hx = retreat?.x ?: x
        val hy = retreat?.y ?: y
        val rotation = choreo.pitchRad * posture + neckPose.pitch * range + expression.tilt
        val rotRad = worldRotRad + (rotation - accentNod * .085f - stretch * .05f + (retreat?.pitch ?: 0f)) * dir
        val cosR = cos(rotRad)
        val sinR = sin(rotRad)

        val bottom = inBlackBg && root.wall == PerimeterWall.Bottom && !compact
        val neckSamples = if (!inBlackBg) {
            val drop = GooseLiquidGeometry.buildUnifiedObsidianDrop(
                root = base,
                headX = hx,
                headY = hy,
                rotRad = rotRad,
                midLagX = midLagX,
                midLagY = midLagY,
                cell = cell,
                edgeInsetPx = edgeInsetPx,
                camera = camera,
            )
            val shape = landing?.contour?.invoke(drop) ?: drop.ops
            fillPath(shape, scratch.casingPath)
            val dock = landing?.let {
                GooseLiquidGeometry.neckControlPoints(
                    it.root, hx, hy, midLagX * .35f, midLagY * .35f, cell, dir, true, rotRad,
                    choreo.midDx, choreo.midDy,
                )
            }
            fun blend(p: PointF2, i: Int) = if (dock == null) p else p.toward(dock[i], arrival)
            GooseLiquidGeometry.sampleCubicNeckFromHead(
                p0 = blend(drop.p0, 0),
                p1 = blend(drop.p1, 1),
                p2 = blend(drop.p2, 2),
                p3 = blend(drop.p3, 3),
                cell = cell,
                startFromHeadPx = 2f * cell * (1f - arrival),
                stretchNorm = drop.stretchNorm * (1f - arrival),
                camera = camera,
                timeSec = timeSec,
            )
        } else {
            val cp = GooseLiquidGeometry.neckControlPoints(
                root = base,
                headX = hx,
                headY = hy,
                midLagX = midLagX,
                midLagY = midLagY,
                cell = cell,
                dir = dir,
                inBlackBg = true,
                rotRad = rotRad,
                eMidX = choreo.midDx,
                eMidY = choreo.midDy,
            )
            if (coilJoin != null) {
                val start = hy + cell
                for (i in cp.indices) {
                    val x = if (i < 2) coilJoin.x else hx
                    val y = lerp(coilJoin.y, start, i / 3f)
                    cp[i] = PointF2(lerp(cp[i].x, x, coilArrival), lerp(cp[i].y, y, coilArrival))
                }
            }
            GooseLiquidGeometry.sampleCubicNeckFromHead(
                p0 = cp[0],
                p1 = cp[1],
                p2 = cp[2],
                p3 = cp[3],
                cell = cell,
                startFromHeadPx = if (bottom) cell * 0.85f else 0f,
                pose = neckPose,
                wall = root.wall,
                motionScale = range,
            )
        }

        val jump = camera?.jump
        if (!inBlackBg) {
            if (jump != null) {
                val center = Offset(jump.x - 4.5f * jump.direction * jump.cell, jump.y)
                scratch.jumpPath.reset()
                scratch.jumpPath.addOval(Rect(center, 11.6f * jump.cell))
                scratch.casingPath.op(scratch.casingPath, scratch.jumpPath, PathOperation.Union)
            }
            drawLiquidPanel(scratch, colors.deckFill, stretched = true)
        }
        scratch.clearDots()
        fun addDot(x: Float, y: Float, code: Int, glow: Boolean = true, small: Boolean = false) {
            if (small) {
                scratch.smallBuckets[code].add(x, y)
            } else {
                scratch.buckets[code].add(x, y)
            }
            if (glow && code >= SIGNAL) {
                scratch.glowBuckets[code].add(x, y)
            }
        }

        fun put(gx: Float, gy: Float, code: Int, small: Boolean = false) {
            val lx = dir * gx * cell
            val ly = gy * cell
            val rx = lx * cosR - ly * sinR
            val ry = lx * sinR + ly * cosR
            addDot(hx + rx, hy + ry, code, glow = true, small = small)
        }

        val chest = if (bottom) ((size.height - headY) / cell * 0.36f).coerceIn(0f, 14f) else 0f
        for (s in neckSamples) {
            val row = (size.height - s.y) / cell
            if (chest >= 4f && row < chest) {
                val v = (1f - row / chest).coerceIn(0f, 1f)
                val width = (chest / 12f).coerceAtMost(1f)
                val back = (6f * width * sin(v * 1.65f)).roundToInt()
                val front = (4f * width * sin(v * 1.9f)).roundToInt()
                val fold = (-1f - (v - 0.54f) * (v - 0.54f) * 14f).roundToInt()
                for (col in -2 - back..1 + front) {
                    val offset = (col + 0.5f) * cell
                    val code = when {
                        col == front + 1 -> DIM
                        col == fold && v > 0.23f -> DIM
                        col < fold - 1 && (col + row.roundToInt()) % 4 == 0 -> DIM
                        else -> FG
                    }
                    val align = (v * 3f).coerceAtMost(1f)
                    addDot(
                        s.x + offset * (s.nx + (1f - s.nx) * align),
                        s.y + offset * s.ny * (1f - align),
                        code,
                        glow = false,
                    )
                }
            } else {
                for (idx in NeckOffsets.indices) {
                    val off = NeckOffsets[idx] * s.widthScale
                    val code = if (idx == 3 && s.u > 0.16f && s.u < 0.85f) DIM else FG
                    addDot(s.x + s.nx * off * cell, s.y + s.ny * off * cell, code, glow = false)
                }
            }
        }

        if (jump != null) {
            for (bucket in scratch.jumpBuckets) bucket.clear()
            drawJumpBody(camera, jump, scratch)
        }
        val flinch = camera?.flinch ?: 0f
        if (camera != null && camera.contact > 0f) {
            val rim = camera.radius + cell * 0.94f
            val half = (PI * rim / cell).roundToInt().coerceAtLeast(6)
            for (i in -half until half) {
                val angle = camera.angle + i * PI.toFloat() / half
                val center = Offset(camera.cx + sin(angle) * rim, camera.cy + cos(angle) * rim)
                val weight = (1f - 0.14f * abs(i)).coerceAtLeast(0.52f)
                drawCircle(
                    color = when (abs(i)) {
                        0 -> ColorFg
                        in 1..4 -> ColorCrown
                        else -> ColorDim
                    },
                    radius = cell * (0.49f + 0.13f * flinch) * weight,
                    center = center,
                    alpha = camera.contact * weight,
                )
            }
        }

        for (ry in HeadRows.indices) {
            val row = HeadRows[ry]
            for (rx in row.indices) {
                if (row[rx] == 'W') {
                    val code = if (ry == 4 && rx == 1) DIM else FG
                    put(rx - 3f, ry - 2f, code)
                }
            }
        }

        val openBill = maxOf(expression.beak, beakOpenAmount, accentNod * .5f, stretch * .86f).coerceIn(0f, 1f)
        if (wave != null) {
            val bx = 5.18f * dir * cell
            val by = openBill * .42f * cell
            wave.draw(
                this, hx + bx * cosR - by * sinR, hy + bx * sinR + by * cosR, dir, cell, cosR, sinR,
                ColorBeak, ColorCrown, colors.signal,
            )
        }
        for (i in 0..3) {
            put(3f + i, -.5f - openBill * i * .24f, BEAK)
            if (i < 3) put(3f + i, .5f + openBill * i * .66f, BEAK)
        }

        val cColor = when (emotion) {
            GooseEmotion.Error, GooseEmotion.Rage -> ERROR
            GooseEmotion.Party -> when (((t * 8f).toInt()) % 3) {
                0 -> CROWN
                1 -> OK
                else -> BEAK
            }
            else -> CROWN
        }
        val cTilt = when (emotion) {
            GooseEmotion.Error -> sin(t * 14f) * 1.1f
            GooseEmotion.Sleep -> 1.25f
            GooseEmotion.Cool -> -0.95f
            GooseEmotion.Think -> -0.85f
            GooseEmotion.Party -> sin(t * 13.6f) * 0.8f
            else -> crownRotRad * 2.2f + (wave?.crown ?: 0f) * .19f
        }
        val extraLift = when (emotion) {
            GooseEmotion.Shock -> -1.4f + sin(t * 12f) * 0.35f
            GooseEmotion.Error -> -1.1f + sin(t * 10f) * 0.35f
            GooseEmotion.Rage -> -0.7f + sin(t * 28f) * 0.3f
            GooseEmotion.Done -> -abs(sin(t * 7.2f - 0.45f)) * 1.2f
            else -> 0f
        }
        val glint = if (
            emotion == GooseEmotion.Cool ||
            emotion == GooseEmotion.Done ||
            emotion == GooseEmotion.Wake ||
            emotion == GooseEmotion.Work ||
            emotion == GooseEmotion.Love ||
            voiceLevel > 0.2f
        ) {
            ((t * 4.5f).toInt()) % 3
        } else {
            -1
        }
        val cBaseY = -3.4f + (crownYOffsetPx / max(1f, cell)) * 0.35f + extraLift - 1.65f * flinch - (wave?.crown ?: 0f)
        val spin = ((coilArrival - .28f) / .64f).coerceIn(0f, 1f)
        val angle = 6.2831855f * spin * spin * (3f - 2f * spin)
        val lift = if (spin > 0f && spin < 1f) 4.1f * sin(spin * 3.1415927f) else 0f
        val spinX = if (lift == 0f) 1f else cos(angle)
        val spinY = if (lift == 0f) 0f else sin(angle)
        fun crownDot(x: Int, y: Float, color: Int) {
            put(x * spinX - (y + 1f) * spinY - .5f, cBaseY - lift - 1f + x * spinY + (y + 1f) * spinX, color)
        }
        for (cx in -2..2) {
            val ty = (if (cx < 0) -0.45f else if (cx > 0) 0.45f else 0f) * cTilt
            crownDot(cx, ty, cColor)
            crownDot(cx, ty - 1f, cColor)
            if (cx == -2 || cx == 0 || cx == 2) {
                val tipIdx = (cx + 2) / 2
                crownDot(cx, ty - 2f, if (glint == tipIdx) FG else cColor)
            }
        }

        val dot = cell * 0.84f
        val canvas = drawContext.canvas.nativeCanvas
        val paint = scratch.paint
        if (colors.isLight) {
            val outline = colors.dotTint
            scratch.buckets[FG].draw(canvas, paint, outline, dot * 1.33f)
            if (jump != null) scratch.jumpBuckets[FG].draw(canvas, paint, outline, jump.cell * 1.12f)
        }
        if (jump != null) {
            for (code in drawOrder) {
                val color = if (code == SIGNAL) colors.signal else palette[code]
                scratch.jumpBuckets[code].draw(canvas, paint, color, jump.cell * 0.84f)
            }
        }
        for (code in drawOrder) {
            val color = if (code == SIGNAL) colors.signal else palette[code]
            val diameter = when (code) {
                DIM -> dot * 0.90f
                OFF -> dot * 1.08f
                else -> dot
            }
            scratch.glowBuckets[code].draw(canvas, paint, color.copy(alpha = 0.27f), dot * 1.44f)
            scratch.buckets[code].draw(canvas, paint, color, diameter)
            scratch.smallBuckets[code].draw(canvas, paint, color, dot * 0.72f)
        }
        withTransform({
            translate(hx, hy)
            rotate(rotRad * 180f / PI.toFloat(), Offset.Zero)
            scale(dir * cell, cell, Offset.Zero)
        }) {
            drawEye(expression, t, gazeX * dir, gazeY, max(flinch, max(accentNod, stretch * .62f)))
        }
    }

    private fun drawJumpBody(camera: CameraCatch, jump: CameraJump, scratch: LedDotScratch) {
        val beat = sin(jump.phase * PI.toFloat() * 4f)
        val flap = sin(jump.phase * PI.toFloat())
        val tilt = 0.14f * beat
        val clearance = camera.radius + .64f * jump.cell
        fun dot(x: Float, y: Float, code: Int): Boolean {
            val point = Offset(
                jump.x + (x - y * tilt) * jump.direction * jump.cell,
                jump.y + (y + x * tilt) * jump.cell,
            )
            if (point.y < 0f) return false
            val dx = point.x - camera.cx
            val dy = point.y - camera.cy
            if (dx * dx + dy * dy < clearance * clearance) return false
            scratch.jumpBuckets[code].add(point.x, point.y)
            return true
        }
        for ((row, line) in JumpBody.withIndex()) {
            for (col in line.indices) {
                val pixel = line[col]
                val tail = (3 - col).coerceAtLeast(0) * 0.31f * beat
                if (pixel != ' ') dot(col - 11.5f, row - 3f + tail, if (pixel == 'D') DIM else FG)
            }
        }
        legs@ for (leg in -1..1 step 2) {
            val x = -4f + leg * 2.1f
            val kick = beat * leg
            val stride = leg * (0.32f + cos(jump.phase * PI.toFloat() * 4f) * .54f)
            for (i in 1..3) {
                if (!dot(x + stride * i, -3f - i * (0.87f + kick * 0.21f), BEAK)) continue@legs
            }
            val footX = x + stride * 3f
            val footY = -6.5f - kick * 0.72f
            for (toe in 0..2) {
                if (!dot(footX + toe * 0.92f, footY + toe * kick * 0.24f, BEAK)) break
            }
        }
        for (i in 0..5) {
            val feather = 2.4f + i * flap * 0.66f
            val x = -5.5f - i + i * flap * 0.16f
            dot(x, feather, if (i < 4) DIM else FG)
            dot(x, feather + 1f, FG)
            if (i in 1..4) dot(x, feather + 2f, FG)
        }
    }

    private fun DrawScope.drawEye(face: PetrExpression, t: Float, gazeX: Float, gazeY: Float, flinch: Float) {
        val center = Offset(.5f, -.5f)
        val ink = Color(0xFF15131B)
        val blink = if (face.idle == null && face.emotion != GooseEmotion.Sleep) eyeOpenness(face.emotion, t) else 1f
        val open = face.openness * blink * (1f - flinch)
        val x = center.x + (face.lookX + gazeX * .13f).coerceIn(-.36f, .36f)
        val y = center.y + (face.lookY + gazeY * .13f).coerceIn(-.28f, .28f)
        drawCircle(ColorFg, 1.15f, center)
        if (open < .22f) {
            val happy = face.smile >= .32f
            drawArc(ink, if (happy) 205f else 25f, 130f, false,
                center - Offset(.72f, if (happy) .22f else .72f), Size(1.44f, .96f),
                style = Stroke(width = .36f, cap = StrokeCap.Round))
        } else {
            val h = .72f * open
            drawOval(ink, Offset(x - .49f, y - h), Size(.98f, h * 2f))
            val slope = face.brow
            if (abs(slope) > .04f) {
                drawLine(ink, Offset(x - .56f, y - h - slope), Offset(x + .52f, y - h + slope),
                    strokeWidth = .26f, cap = StrokeCap.Round)
            }
        }
    }

    internal fun eyeOpenness(emotion: GooseEmotion, seconds: Float): Float = when (emotion) {
        GooseEmotion.Sleep -> 0f
        GooseEmotion.Shock, GooseEmotion.Done -> 1f
        else -> {
            val u = (abs(seconds % 3.8f - 3.6f) / 0.11f).coerceIn(0f, 1f)
            u * u * (3f - 2f * u)
        }
    }
}
