package dev.omalauncher.digitalassistant.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import dev.omalauncher.digitalassistant.physics.CameraCatch
import dev.omalauncher.digitalassistant.physics.CameraJump
import dev.omalauncher.digitalassistant.physics.ContourOp
import dev.omalauncher.digitalassistant.physics.GooseLiquidGeometry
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

class LedDotScratch {
    val buckets: Array<ArrayList<Offset>> = Array(9) { ArrayList(64) }
    val glowBuckets: Array<ArrayList<Offset>> = Array(9) { ArrayList(48) }
    val smallBuckets: Array<ArrayList<Offset>> = Array(9) { ArrayList(24) }
    internal val liquid = LiquidOutline()
    val casingPath: Path = Path()
    internal val jumpPath = Path()
    internal val jumpBuckets = Array(9) { ArrayList<Offset>() }
    var lastDotBottom = Float.NEGATIVE_INFINITY

    fun clearDots() {
        lastDotBottom = Float.NEGATIVE_INFINITY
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

    val ObsidianFill = Color(0xFF000000)
    private val ColorFg = Color(0xFFF6F7FA)
    private val ColorDim = Color(0xFF6A7282)
    private val ColorError = Color(0xFFE85D5D)
    private val ColorCrown = Color(0xFFFFD04A)
    private val ColorBeak = Color(0xFFFF7E29)
    private val ColorCheek = Color(0xFFE03A44)
    private val ColorOk = Color(0xFF7CE38B)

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

    fun DrawScope.drawObsidianPath(scratch: LedDotScratch, stretched: Boolean = false) {
        drawPath(scratch.liquid.join(scratch.casingPath, density, stretched), ObsidianFill)
    }

    fun DrawScope.drawLedWhiteNeckPetr(
        root: PerimeterSample,
        headX: Float,
        headY: Float,
        cell: Float,
        dir: Float,
        timeSec: Float,
        emotion: GooseEmotion,
        accentColor: Color,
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
        honkStrength: Float,
        scratch: LedDotScratch,
        neckPose: NeckPose = NeckPose.Rest,
        coilJoin: Offset? = null,
        coilArrival: Float = 1f,
        worldRotRad: Float = 0f,
        edgeInsetPx: Float = 0f,
        camera: CameraCatch? = null,
    ) {
        if (cell <= 0.4f) return
        val t = timeSec
        val choreo = emotionNeckChoreography(
            emotion = emotion,
            timeSec = t,
            cell = cell,
            dir = dir,
            voiceLevel = voiceLevel,
            compact = compact,
            inBlackBg = inBlackBg,
        )

        val range = if (compact) 0.48f else ((root.y - headY) / (cell * 26f)).coerceIn(0.35f, 1f)
        val reach = choreo.headDx * dir / cell + neckPose.reach * range
        val drop = choreo.headDy / cell + neckPose.drop * range
        val hx = headX + reach.coerceIn(-3.4f, MAX_FORWARD_HEAD_EXCURSION_CELLS) * dir * cell
        val hy = headY + drop.coerceAtLeast(-2.2f) * cell
        val rotRad = worldRotRad + (choreo.pitchRad + neckPose.pitch * range) * dir
        val cosR = cos(rotRad)
        val sinR = sin(rotRad)

        val bottom = inBlackBg && root.wall == PerimeterWall.Bottom && !compact
        val neckSamples = if (coilJoin != null) emptyList() else if (!inBlackBg) {
            val drop = GooseLiquidGeometry.buildUnifiedObsidianDrop(
                root = root,
                headX = hx,
                headY = hy,
                rotRad = rotRad,
                midLagX = midLagX,
                midLagY = midLagY,
                cell = cell,
                edgeInsetPx = edgeInsetPx,
            )
            fillPath(drop.ops, scratch.casingPath)
            GooseLiquidGeometry.sampleCubicNeckFromHead(
                p0 = drop.p0,
                p1 = drop.p1,
                p2 = drop.p2,
                p3 = drop.p3,
                cell = cell,
                startFromHeadPx = 2.0f * cell,
                stretchNorm = drop.stretchNorm,
                camera = camera,
                timeSec = timeSec,
            )
        } else {
            val cp = GooseLiquidGeometry.neckControlPoints(
                root = root,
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

        if (coilJoin != null) {
            val pitch = 3.84f * density
            val start = hy + cell
            val rows = ((coilJoin.y - start) / pitch).roundToInt().coerceAtLeast(1)
            for (row in 0 until rows) {
                val f = row.toFloat() / rows
                val x = hx + (coilJoin.x - hx) * f * f * (3f - 2f * f)
                for (lane in 0..3) {
                    drawCircle(if (lane == 0) Color(0xffa6a6b0) else Color.White, pitch * .44f,
                        Offset(x + (lane - 1.5f) * pitch, start + (coilJoin.y - start) * f))
                }
            }
        }
        val jump = camera?.jump
        if (!inBlackBg) {
            if (jump != null) {
                val center = Offset(jump.x - 4.5f * jump.direction * jump.cell, jump.y)
                scratch.jumpPath.reset()
                scratch.jumpPath.addOval(Rect(center, 11.6f * jump.cell))
                scratch.casingPath.op(scratch.casingPath, scratch.jumpPath, PathOperation.Union)
            }
            drawObsidianPath(scratch, stretched = true)
        }
        scratch.clearDots()
        fun addDot(x: Float, y: Float, code: Int, glow: Boolean = true, small: Boolean = false) {
            if (compact && inBlackBg) scratch.lastDotBottom = max(scratch.lastDotBottom, y + cell * 0.61f)
            val pt = Offset(x, y)
            if (small) {
                scratch.smallBuckets[code].add(pt)
            } else {
                scratch.buckets[code].add(pt)
            }
            if (glow && code >= SIGNAL) {
                scratch.glowBuckets[code].add(pt)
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
            if (jump != null && s.y < jump.y + 1.75f * jump.cell) continue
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

        when {
            emotion == GooseEmotion.Work -> {
                if (!compact) {
                    val sp = ((t * 5f).toInt()) % 3
                    put(4.5f, -2.5f - sp * 0.7f, SIGNAL)
                    put(5.8f, -3.5f - ((sp + 1) % 3) * 0.6f, CROWN)
                }
            }
            emotion == GooseEmotion.Cool -> {
                if (!compact) {
                    val tw = sin(t * 6f) > 0f
                    put(-4.2f, -3.5f, if (tw) CROWN else FG)
                    if (tw) {
                        put(-4.2f, -4.5f, CROWN, small = true)
                        put(-4.2f, -2.5f, CROWN, small = true)
                        put(-5.2f, -3.5f, CROWN, small = true)
                        put(-3.2f, -3.5f, CROWN, small = true)
                    }
                }
            }
            emotion == GooseEmotion.Party -> {
                val pal = intArrayOf(CROWN, BEAK, SIGNAL, ERROR, OK)
                val beat = (t * 11f).toInt()
                for (sx in -2..2) {
                    put(sx.toFloat(), -1f, pal[(beat + sx + 10) % pal.size])
                    if (sx != 0) put(sx.toFloat(), 0f, pal[(beat + sx + 12) % pal.size])
                }
                if (!compact) {
                    val pts = arrayOf(
                        -4.5f to -3.5f,
                        5.2f to -4.0f,
                        -4.8f to 0.5f,
                        5.8f to -1.5f,
                        0f to -6.5f,
                    )
                    for (idx in pts.indices) {
                        val (cx, cy) = pts[idx]
                        put(cx, cy + sin(t * 9f + idx * 1.7f) * 0.9f, pal[(beat + idx) % pal.size])
                    }
                }
            }
            emotion == GooseEmotion.Love -> {
                put(0f, -1f, ERROR)
                put(2f, -1f, ERROR)
                put(1f, 0f, ERROR)
                put(-1f, 1f, CHEEK, small = true)
                if (!compact) {
                    val rise = (t * 2.2f) % 3.5f
                    val hx2 = 4.6f + sin(t * 4f) * 0.5f
                    val hy2 = -2.2f - rise * 1.1f
                    put(hx2 - 0.8f, hy2, ERROR, small = true)
                    put(hx2 + 0.8f, hy2, ERROR, small = true)
                    put(hx2, hy2 + 0.8f, ERROR, small = true)
                    val rise2 = (t * 2.2f + 1.7f) % 3.5f
                    put(-4.2f, -1.8f - rise2, CHEEK, small = true)
                }
            }
            emotion == GooseEmotion.Suspicious -> {
                if (!compact && sin(t * 6.5f) > -0.45f) {
                    put(5.2f, -4.8f, SIGNAL)
                    put(5.2f, -3.8f, SIGNAL)
                    put(5.2f, -2.8f, SIGNAL)
                    put(5.2f, -1.4f, CROWN)
                }
            }
            emotion == GooseEmotion.Think -> {
                if (!compact) {
                    for (i in 0 until 3) {
                        val a = t * 3.6f + i * (2f * PI.toFloat() / 3f)
                        val col = when (i) {
                            0 -> SIGNAL
                            1 -> CROWN
                            else -> DIM
                        }
                        put(-0.4f + cos(a) * 4.4f, -5.6f + sin(a) * 1.1f, col, small = i != 0)
                    }
                }
            }
            emotion == GooseEmotion.Done -> {
                put(-1f, 1f, SIGNAL, small = true)
                if (!compact) {
                    val fw = ((t * 7f).toInt()) % 2
                    put(-4.6f, -3.2f + fw * 0.7f, CROWN)
                    put(5.0f, -4.2f - fw * 0.6f, OK)
                    put(-3.8f, -5.4f, SIGNAL)
                    put(5.8f, -2.0f, CROWN)
                    put(0.2f, -6.6f + fw * 0.4f, OK)
                }
            }
            emotion == GooseEmotion.Rage -> {
                put(0f, -1f, ERROR)
                put(1f, -1f, ERROR)
                put(1f, 0f, ERROR)
                put(0f, 0f, OFF)
                if (!compact) {
                    if (sin(t * 10f) > -0.25f) {
                        for (lx in 2..5) put(lx.toFloat(), 0f, if (lx % 2 == 0) ERROR else SIGNAL)
                    }
                    put(-4.2f, -3.2f, ERROR, small = true)
                    put(-3.4f, -4.0f, ERROR, small = true)
                    put(-4.2f, -4.0f, SIGNAL, small = true)
                    put(-3.4f, -3.2f, ERROR, small = true)
                }
            }
            emotion == GooseEmotion.Error -> {
                put(0f, -1f, ERROR)
                put(2f, -1f, ERROR)
                put(1f, 0f, ERROR)
                put(0f, 1f, ERROR)
                put(2f, 1f, ERROR)
                if (!compact && sin(t * 16f) > -0.25f) {
                    put(-4.6f, -4.0f, ERROR)
                    put(5.2f, -4.0f, ERROR)
                    put(-4.2f, 1.8f, ERROR)
                    put(5.6f, 1.6f, ERROR)
                }
            }
            emotion == GooseEmotion.Sleep -> {
                val zDrift = (t * 1.15f) % 2.4f
                val zx = if (compact) 1.5f + zDrift * 0.25f else 3.0f + zDrift * 0.35f
                val zy = if (compact) -2.9f - zDrift * 0.55f else -3.4f - zDrift * 0.80f
                put(zx, zy, DIM, small = true)
                put(zx + 0.8f, zy, DIM, small = true)
                put(zx + 0.4f, zy + 0.7f, SIGNAL, small = true)
                put(zx, zy + 1.4f, DIM, small = true)
                put(zx + 0.8f, zy + 1.4f, DIM, small = true)
            }
            emotion == GooseEmotion.Shock -> {
                if (!compact) {
                    val pulse = if (sin(t * 16f) > 0f) 0.4f else 0f
                    put(-4.4f - pulse, -3.0f, CROWN)
                    put(-4.8f - pulse, -1.6f, SIGNAL)
                    put(4.8f + pulse, -4.2f, CROWN)
                }
            }
            emotion == GooseEmotion.Wake && !compact -> {
                put(-4.2f, -3.6f, SIGNAL)
                put(4.8f, -3.8f, CROWN)
                put(0f, -6.5f, SIGNAL)
            }
        }

        val bx0 = 3f
        val beakOpen = emotion == GooseEmotion.Rage ||
            emotion == GooseEmotion.Error ||
            emotion == GooseEmotion.Shock ||
            (emotion == GooseEmotion.Done && sin(t * 7.2f) > 0.25f) ||
            (emotion == GooseEmotion.Party && sin(t * 13.6f) > 0.2f) ||
            beakOpenAmount > 0.22f

        if (beakOpen) {
            put(bx0, -0.5f, BEAK)
            put(bx0 + 1f, -1.5f, BEAK)
            put(bx0 + 2f, -1.5f, BEAK)
            put(bx0 + 3f, -1.5f, BEAK)
            put(bx0, 0.5f, BEAK)
            put(bx0 + 1f, 1.5f, BEAK)
            put(bx0 + 2f, 1.5f, BEAK)
        } else {
            for (k in 0..3) put(bx0 + k, -0.5f, BEAK)
            for (k in 0..2) put(bx0 + k, 0.5f, BEAK)
        }

        if (emotion == GooseEmotion.Listen && !compact) {
            val cols = floatArrayOf(7.2f, 8.3f)
            for (idx in cols.indices) {
                val wave = abs(sin(t * (7.8f + idx * 2.3f) + idx))
                val half = (0.4f + voiceLevel * 1.1f + wave * 0.8f).roundToInt().coerceIn(1, 2)
                for (dy in -half..half) {
                    put(cols[idx], -0.5f + dy, if (abs(dy) <= 1) SIGNAL else DIM, small = true)
                }
            }
        } else if ((emotion == GooseEmotion.Speak && beakOpen) || honkStrength > 0.25f) {
            val wp = (t * 5.2f) % 2.0f
            val dist = 0.7f + wp * 0.85f
            put(bx0 + 3.2f + dist * 0.7f, -1.6f, SIGNAL, small = true)
            put(bx0 + 3.5f + dist * 0.85f, 0f, CROWN)
            put(bx0 + 3.2f + dist * 0.7f, 1.6f, SIGNAL, small = true)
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
            else -> crownRotRad * 2.2f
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
        val cBaseY = -3.4f + (crownYOffsetPx / max(1f, cell)) * 0.35f + extraLift - 1.65f * flinch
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
        val palette = arrayOf(
            ObsidianFill,
            ColorFg,
            ColorDim,
            accentColor,
            ColorError,
            ColorCrown,
            ColorBeak,
            ColorCheek,
            ColorOk,
        )

        val drawOrder = intArrayOf(FG, DIM, OFF, SIGNAL, ERROR, CROWN, BEAK, CHEEK, OK)
        for (code in drawOrder) {
            val color = palette[code]
            if (jump != null && scratch.jumpBuckets[code].isNotEmpty()) {
                drawPoints(
                    points = scratch.jumpBuckets[code],
                    pointMode = PointMode.Points,
                    color = color,
                    strokeWidth = jump.cell * 0.84f,
                    cap = StrokeCap.Round,
                )
            }
            val glowPts = scratch.glowBuckets[code]
            if (glowPts.isNotEmpty()) {
                drawPoints(
                    points = glowPts,
                    pointMode = PointMode.Points,
                    color = color.copy(alpha = 0.27f),
                    strokeWidth = dot * 1.44f,
                    cap = StrokeCap.Round,
                )
            }
            val pts = scratch.buckets[code]
            if (pts.isNotEmpty()) {
                val diameter = when (code) {
                    DIM -> dot * 0.90f
                    OFF -> dot * 1.08f
                    else -> dot
                }
                drawPoints(
                    points = pts,
                    pointMode = PointMode.Points,
                    color = color,
                    strokeWidth = diameter,
                    cap = StrokeCap.Round,
                )
            }
            val smallPts = scratch.smallBuckets[code]
            if (smallPts.isNotEmpty()) {
                drawPoints(
                    points = smallPts,
                    pointMode = PointMode.Points,
                    color = color,
                    strokeWidth = dot * 0.72f,
                    cap = StrokeCap.Round,
                )
            }
        }
        when (emotion) {
            GooseEmotion.Party, GooseEmotion.Love, GooseEmotion.Rage, GooseEmotion.Error -> Unit
            else -> withTransform({
                translate(hx, hy)
                rotate(rotRad * 180f / PI.toFloat(), Offset.Zero)
                scale(dir * cell, cell, Offset.Zero)
            }) {
                drawEye(emotion, t, gazeX * dir, gazeY, flinch)
            }
        }
    }

    private fun drawJumpBody(camera: CameraCatch, jump: CameraJump, scratch: LedDotScratch) {
        val beat = sin(jump.phase * PI.toFloat() * 2f)
        val flap = sin(jump.phase * PI.toFloat())
        val tilt = 0.14f * beat
        val clearance = camera.radius + 1.85f * jump.cell
        fun dot(x: Float, y: Float, code: Int): Boolean {
            val point = Offset(
                jump.x + (x - y * tilt) * jump.direction * jump.cell,
                jump.y + (y + x * tilt) * jump.cell,
            )
            if (point.y < jump.edge + max(0f, -x - 1f) * 0.42f * jump.cell) return false
            val dx = point.x - camera.cx
            val dy = point.y - camera.cy
            if (dx * dx + dy * dy < clearance * clearance) return false
            scratch.jumpBuckets[code].add(point)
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
            val stride = leg * 0.28f + beat * 0.22f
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

    private fun DrawScope.drawEye(emotion: GooseEmotion, t: Float, gazeX: Float, gazeY: Float, flinch: Float) {
        val center = Offset(0.5f, -0.5f)
        val ink = Color(0xFF15131B)
        val open = eyeOpenness(emotion, t) * (1f - flinch)
        val look = when (emotion) {
            GooseEmotion.Think -> Offset(0.19f * sin(t * 2.6f), -0.17f)
            GooseEmotion.Work -> Offset(0.15f * sin(t * 3.2f), 0.18f)
            GooseEmotion.Listen -> Offset(0.1f, -0.12f)
            else -> Offset(gazeX.coerceIn(-1f, 1f) * 0.16f, gazeY.coerceIn(-1f, 1f) * 0.12f)
        }
        drawCircle(ColorFg, 1.15f, center)
        if (open < 0.22f || emotion == GooseEmotion.Done) {
            val sleeping = emotion == GooseEmotion.Sleep
            drawArc(
                color = ink,
                startAngle = if (sleeping) 25f else 205f,
                sweepAngle = 130f,
                useCenter = false,
                topLeft = center - Offset(0.7f, if (sleeping) 0.72f else 0.22f),
                size = Size(1.4f, 0.96f),
                style = Stroke(width = 0.39f, cap = StrokeCap.Round),
            )
        } else {
            val height = if (emotion == GooseEmotion.Suspicious) 1.02f else 1.48f
            val radius = Offset(0.52f, height * open / 2f)
            drawOval(ink, center + look - radius, Size(2f * radius.x, 2f * radius.y))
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
