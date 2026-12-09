package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class Goose3DPart {
    Body,
    Neck,
    Head,
    Crown,
    BeakUpper,
    BeakLower,
    WingL,
    WingR,
    FootL,
    FootR,
}

internal enum class Goose3DColorRole {
    White,
    Wing,
    Crown,
    CrownTip,
    Beak,
    FootTip,
    Web,
    Gold,
}

internal enum class Goose3DWorkScene {
    Idle,
    CodeLaptop,
    Calendar,
    SearchLens,
    WebGlobe,
    BuildFlask,
    PlanBoard,
    WidgetGear,
    SubtaskMiniGoose,
    DeleteShred,
    ThinkOrbit,
    VoiceEq,
    ChatBubble,
    AskQuestion,
    DoneConfetti,
    ErrorSmoke,
    SleepZzz,
}

private val FLASK_PARTS =
    arrayOf(
        floatArrayOf(0f, -26f, 4.5f, 0f),
        floatArrayOf(0f, -18f, 4.8f, 0f),
        floatArrayOf(-10f, -6f, 5.8f, 1f),
        floatArrayOf(0f, -6f, 6.2f, 2f),
        floatArrayOf(10f, -6f, 5.8f, 1f),
        floatArrayOf(-16f, 6f, 6.4f, 2f),
        floatArrayOf(-5f, 8f, 6.6f, 1f),
        floatArrayOf(6f, 8f, 6.6f, 2f),
        floatArrayOf(16f, 6f, 6.4f, 1f),
    )

private val BABY_GOOSE_PARTS =
    arrayOf(
        floatArrayOf(0f, 12f, 11f, 0f),
        floatArrayOf(0f, -6f, 8.5f, 0f),
        floatArrayOf(9f, -4f, 5.5f, 1f),
        floatArrayOf(0f, -18f, 4.2f, 2f),
        floatArrayOf(-6f, 12f, 5.5f, 3f),
    )

private val CHAT_BUBBLE_OFFSETS =
    arrayOf(
        -14f to 0f,
        0f to 0f,
        14f to 0f,
        -14f to -12f,
        0f to -12f,
        14f to -12f,
        -14f to 10f,
    )

private val CHAT_DOT_XS = floatArrayOf(-10f, 0f, 10f)
private val ASK_Q_PTS = arrayOf(0f to -82f, 10f to -86f, 16f to -78f, 10f to -68f, 4f to -62f, 4f to -50f)
private val ERROR_X_OFFS = arrayOf(-4f to -4f, 0f to 0f, 4f to 4f, -4f to 4f, 4f to -4f)
private val DONE_EYE_PTS = arrayOf(-4f to 2f, 0f to -3f, 4f to 2f)
private val SLEEP_LID_DXS = floatArrayOf(-4f, 0f, 4f)
private val PLAN_LINE_XS = floatArrayOf(54f, 66f, 76f)
private val EYE_PAIR_13 = floatArrayOf(-13f, 13f)
private val EYE_PAIR_14 = floatArrayOf(-14f, 14f)
private val TOE_OFFSETS = arrayOf(Offset(-0.095f, -0.075f), Offset(0f, -0.105f), Offset(0.095f, -0.075f))

private val THANOS_PALM_SPECS =
    arrayOf(
        floatArrayOf(-10f, 26f, -4f, 8.2f, 0f),
        floatArrayOf(0f, 26f, -2f, 8.8f, 1f),
        floatArrayOf(10f, 26f, -4f, 8.2f, 0f),
        floatArrayOf(-9f, 14f, 0f, 9.2f, 1f),
        floatArrayOf(2f, 14f, 3f, 9.8f, 2f),
        floatArrayOf(12f, 13f, 0f, 8.8f, 1f),
        floatArrayOf(-7f, 2f, 2f, 8.6f, 2f),
        floatArrayOf(4f, 2f, 4f, 8.8f, 2f),
        floatArrayOf(13f, 2f, 1f, 8.0f, 1f),
    )

private val THANOS_STONE_COLS =
    arrayOf(
        Color(0xFFFBBF24),
        Color(0xFF38BDF8),
        Color(0xFFEF4444),
        Color(0xFFA855F7),
        Color(0xFF22C55E),
        Color(0xFFFB923C),
    )

private val THANOS_STONE_POS =
    arrayOf(
        floatArrayOf(-11f, 8f, 8f),
        floatArrayOf(-4f, 6f, 10f),
        floatArrayOf(3f, 6f, 10f),
        floatArrayOf(10f, 7f, 9f),
        floatArrayOf(1f, 15f, 11f),
        floatArrayOf(-14f, 16f, 8f),
    )

private val THANOS_INDEX_JOINTS =
    arrayOf(
        floatArrayOf(-4f, -10f, 4f, 5.2f),
        floatArrayOf(-5f, -20f, 4f, 4.9f),
        floatArrayOf(-6f, -29f, 5f, 4.8f),
    )

private val THANOS_CURLED_JOINTS =
    arrayOf(
        floatArrayOf(12f, -6f, 6f, 4.8f),
        floatArrayOf(15f, -13f, 7f, 4.5f),
        floatArrayOf(18f, 0f, 5f, 4.4f),
        floatArrayOf(21f, -5f, 6f, 4.1f),
    )

private val THANOS_RAY_ANGLES = floatArrayOf(-2.5f, -1.9f, -1.25f, -0.55f, 0.15f)

private val THANOS_WIND_COLORS =
    arrayOf(
        Color(0xFFFBBF24),
        Color(0xFFFDE68A),
        Color(0xFFFB923C),
        Color(0xFFA855F7),
        Color(0xFFEDF1F8),
    )

private val THANOS_MOTE_COLORS =
    arrayOf(
        Color(0xFFFBBF24),
        Color(0xFFFDE047),
        Color(0xFFA855F7),
        Color(0xFFFFFBEB),
    )

private val RIM_STROKE_CACHE = Array(24) { idx -> Stroke(width = 0.8f + idx * 0.35f) }

internal fun resolveGoose3DWorkScene(
    state: GooseState,
    activity: MascotActivityKind?,
    timeSec: Float = 0f,
): Goose3DWorkScene {
    if (state == GooseState.Delete) return Goose3DWorkScene.DeleteShred
    if (state == GooseState.Subtask || activity == MascotActivityKind.Subagent) return Goose3DWorkScene.SubtaskMiniGoose
    if (state == GooseState.Off) return Goose3DWorkScene.SleepZzz
    if (state == GooseState.Ready || state == GooseState.Starting) return Goose3DWorkScene.Idle
    if (state == GooseState.Failed || state == GooseState.Cancelled || activity == MascotActivityKind.Failed || activity == MascotActivityKind.Stopped) {
        val burst = if (state == GooseState.Cancelled || activity == MascotActivityKind.Stopped) GooseKingFrames.CANCELLED_BURST_SEC else GooseKingFrames.FAILED_BURST_SEC
        return if (timeSec >= burst) Goose3DWorkScene.Idle else Goose3DWorkScene.ErrorSmoke
    }
    if (state == GooseState.Done || activity == MascotActivityKind.Done) {
        return if (timeSec >= GooseKingFrames.DONE_BURST_SEC) Goose3DWorkScene.Idle else Goose3DWorkScene.DoneConfetti
    }
    if (state == GooseState.Ask || state == GooseState.Question || activity == MascotActivityKind.Approval || activity == MascotActivityKind.Question) {
        return Goose3DWorkScene.AskQuestion
    }
    if (state == GooseState.Listening || state == GooseState.Speaking || activity == MascotActivityKind.Listening || activity == MascotActivityKind.Speaking) {
        return Goose3DWorkScene.VoiceEq
    }
    if (state == GooseState.Thinking || state == GooseState.Retrying || activity == MascotActivityKind.Thinking) {
        return Goose3DWorkScene.ThinkOrbit
    }
    if (state == GooseState.Text) return Goose3DWorkScene.ChatBubble
    when (activity) {
        MascotActivityKind.Calendar -> return Goose3DWorkScene.Calendar
        MascotActivityKind.Widget, MascotActivityKind.Media -> return Goose3DWorkScene.WidgetGear
        MascotActivityKind.Testing -> return Goose3DWorkScene.BuildFlask
        MascotActivityKind.Messages -> return Goose3DWorkScene.ChatBubble
        MascotActivityKind.WebSearch -> return Goose3DWorkScene.WebGlobe
        MascotActivityKind.Planning -> return Goose3DWorkScene.PlanBoard
        MascotActivityKind.Coding, MascotActivityKind.Command, MascotActivityKind.Git, MascotActivityKind.Writing -> {
            return Goose3DWorkScene.CodeLaptop
        }
        MascotActivityKind.ReadingCode, MascotActivityKind.Notes, MascotActivityKind.Phone -> {
            return Goose3DWorkScene.SearchLens
        }
        else -> Unit
    }
    return when (state) {
        GooseState.SearchWeb -> Goose3DWorkScene.WebGlobe
        GooseState.Search, GooseState.Read -> Goose3DWorkScene.SearchLens
        GooseState.Plan -> Goose3DWorkScene.PlanBoard
        GooseState.Tool -> Goose3DWorkScene.WidgetGear
        GooseState.Edit, GooseState.Write, GooseState.Run, GooseState.Working -> Goose3DWorkScene.CodeLaptop
        GooseState.Off,
        GooseState.Starting,
        GooseState.Ready,
        GooseState.Thinking,
        GooseState.Delete,
        GooseState.Subtask,
        GooseState.Ask,
        GooseState.Question,
        GooseState.Text,
        GooseState.Done,
        GooseState.Cancelled,
        GooseState.Retrying,
        GooseState.Failed,
        GooseState.Listening,
        GooseState.Speaking,
        -> Goose3DWorkScene.Idle
    }
}

internal const val THANOS_SNAP_MOMENT_SEC = 0.74f
internal const val THANOS_SNAP_DURATION_SEC = 2.65f

internal data class ThanosSnapSample(
    val elapsedSec: Float,
    val flyEase: Float,
    val handRaise: Float,
    val pinch: Float,
    val snapWhip: Float,
    val snapped: Boolean,
    val flashAlpha: Float,
    val dustWave: Float,
    val dimAlpha: Float,
    val done: Boolean,
)

internal fun sampleThanosSnap(elapsedSec: Float): ThanosSnapSample {
    val e = elapsedSec.coerceAtLeast(0f)
    val flyP = (e / 0.48f).coerceIn(0f, 1f)
    val flyEase = 1f - (1f - flyP).pow(3)
    val handRaise = ((e - 0.14f) / 0.36f).coerceIn(0f, 1f)
    val snapped = e >= THANOS_SNAP_MOMENT_SEC
    val pinch =
        when {
            e < 0.48f -> 0f
            e < THANOS_SNAP_MOMENT_SEC -> ((e - 0.48f) / 0.26f).coerceIn(0f, 1f)
            else -> (1f - (e - THANOS_SNAP_MOMENT_SEC) / 0.08f).coerceIn(0f, 1f)
        }
    val snapWhip =
        if (!snapped) {
            0f
        } else {
            val w = ((e - THANOS_SNAP_MOMENT_SEC) / 0.16f).coerceIn(0f, 1f)
            1f - (1f - w).pow(2)
        }
    val flashAlpha =
        if (!snapped) {
            0f
        } else {
            ((1f - (e - THANOS_SNAP_MOMENT_SEC) / 0.34f).coerceIn(0f, 1f)).pow(2) * 0.46f
        }
    val dustWave = max(0f, (e - 0.80f) / 0.98f)
    val dimFade = if (e <= 2.10f) 1f else (1f - (e - 2.10f) / 0.55f).coerceIn(0f, 1f)
    val dimAlpha = flyEase * dimFade * 0.54f
    return ThanosSnapSample(
        elapsedSec = e,
        flyEase = flyEase,
        handRaise = handRaise,
        pinch = pinch,
        snapWhip = snapWhip,
        snapped = snapped,
        flashAlpha = flashAlpha,
        dustWave = dustWave,
        dimAlpha = dimAlpha,
        done = e >= THANOS_SNAP_DURATION_SEC,
    )
}

data class ThanosAssemblyPixel(
    val gx: Int,
    val gy: Int,
    val code: Byte,
    val fromX3: Float,
    val fromY3: Float,
    val fromZ3: Float,
    val launchSec: Float,
    val flightDur: Float,
    val swirlSign: Float,
    val swirlMag: Float,
    val moteColorIdx: Int,
) {
    val landSec: Float get() = launchSec + flightDur

    fun isInFlight(elapsedSec: Float): Boolean = elapsedSec >= launchSec && elapsedSec < landSec

    fun isLanded(elapsedSec: Float): Boolean = elapsedSec >= landSec

    fun flightFraction(elapsedSec: Float): Float = ((elapsedSec - launchSec) / flightDur).coerceIn(0f, 1f)

    fun flashProgress(elapsedSec: Float): Float = ((elapsedSec - landSec) / 0.28f).coerceIn(0f, 1f)
}

internal fun voxelDissolveThreshold(
    v: Goose3DVoxel,
    index: Int,
): Float {
    val depthOrd = (v.z3 + 65f) / 145f
    val diagOrd = ((v.x3 + 65f) * 0.55f + (-v.y3 + 100f) * 0.45f) / 140f
    val order = depthOrd * 0.55f + diagOrd * 0.45f
    val jitter = ((index * 37) % 19) / 90f
    return (1f - order * 0.78f + jitter).coerceIn(0.02f, 0.94f)
}

internal fun buildThanosAssemblyPlan(frame: ByteArray): List<ThanosAssemblyPixel> {
    val voxels = Goose3DModel.voxels
    if (voxels.isEmpty() || frame.size < GooseKingFrames.SIZE * GooseKingFrames.SIZE) return emptyList()
    val n = GooseKingFrames.SIZE
    val out = ArrayList<ThanosAssemblyPixel>(180)
    for (gy in 0 until n) {
        val row = gy * n
        for (gx in 0 until n) {
            val code = frame[row + gx]
            if (code == GooseKingFrames.OFF) continue
            var bestIdx = 0
            var bestDist = Float.MAX_VALUE
            for (i in voxels.indices) {
                val v = voxels[i]
                val dx = v.gx - gx
                val dy = v.gy - gy
                val d = dx * dx + dy * dy + (((i + gx * 3 + gy * 7) % 5) * 0.12f)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            val v = voxels[bestIdx]
            val thresh = voxelDissolveThreshold(v, bestIdx)
            val hash = ((gx * 31 + gy * 17 + bestIdx * 13) and 0x7FFF) / 32767f
            val wave = ((((n - 1 - gy).toFloat() / (n - 1)) * 0.62f + (gx.toFloat() / (n - 1)) * 0.38f)).coerceIn(0f, 1f)
            val flightDur = 0.68f + hash * 0.30f
            val rawLaunch = 0.80f + wave * 0.56f + thresh * 0.22f
            val launchSec = min(rawLaunch, 2.48f - flightDur).coerceAtLeast(0.82f)
            out +=
                ThanosAssemblyPixel(
                    gx = gx,
                    gy = gy,
                    code = code,
                    fromX3 = v.x3,
                    fromY3 = v.y3,
                    fromZ3 = v.z3,
                    launchSec = launchSec,
                    flightDur = flightDur,
                    swirlSign = if ((gx + gy) % 2 == 0) 1f else -1f,
                    swirlMag = 18f + hash * 48f,
                    moteColorIdx = (bestIdx + gx + gy) % 4,
                )
        }
    }
    return out
}

internal data class Goose3DVoxel(
    val part: Goose3DPart,
    val x3: Float,
    val y3: Float,
    val z3: Float,
    val r3: Float,
    val role: Goose3DColorRole,
    val gx: Float,
    val gy: Float,
    val lx: Float = 0f,
    val ly: Float = 0f,
    val lz: Float = 0f,
    val pawMark: GoosePawMark? = null,
)

internal class ProjectedSphere(
    var x: Float = 0f,
    var y: Float = 0f,
    var z: Float = 0f,
    var r: Float = 0f,
    var col: Color = Color.White,
    var hi: Color = Color.White,
    var rim: Color? = null,
    var alpha: Float = 1f,
    var isEye: Boolean = false,
    var isThinkEye: Boolean = false,
    var isAskEye: Boolean = false,
    var key: Int = 0,
    var seat: Int = -1,
    var stagger: Float = 0f,
    var plush: Float = 0f,
    var flat: Float = 0f,
    var vx: Float = 0f,
    var vy: Float = 0f,
    var pawMark: GoosePawMark? = null,
    var pawAlpha: Float = 0f,
    var pawAngle: Float = 0f,
) {
    fun copyFrom(other: ProjectedSphere) {
        x = other.x
        y = other.y
        z = other.z
        r = other.r
        col = other.col
        hi = other.hi
        rim = other.rim
        alpha = other.alpha
        isEye = other.isEye
        isThinkEye = other.isThinkEye
        isAskEye = other.isAskEye
        key = other.key
        seat = other.seat
        stagger = other.stagger
        plush = other.plush
        flat = other.flat
        vx = other.vx
        vy = other.vy
        pawMark = other.pawMark
        pawAlpha = other.pawAlpha
        pawAngle = other.pawAngle
    }
}

private val plushWhite = Color(0xFFFFF1E8)
private val plushWing = Color(0xFFFB7185)
private val plushCheek = Color(0xFFF9A8B5)
private const val FACE_KEY = 256

internal object Goose3DModel {
    val voxels by lazy { build() }

    private fun build(): List<Goose3DVoxel> {
        val out = ArrayList<Goose3DVoxel>(240)

        fun addCloud(
            part: Goose3DPart,
            cx: Float,
            cy: Float,
            cz: Float,
            rx: Float,
            ry: Float,
            rz: Float,
            step: Float,
            role: Goose3DColorRole,
            hgx: Float,
            hgy: Float,
        ) {
            val width = when (part) {
                Goose3DPart.Body -> 0.96f
                Goose3DPart.Head -> 1.04f
                else -> 1f
            }
            val radius = when (part) {
                Goose3DPart.Body -> 1.03f
                Goose3DPart.Head -> 1.07f
                Goose3DPart.WingL, Goose3DPart.WingR -> 1.10f
                else -> 1f
            }
            var y = -ry
            while (y <= ry + 0.01f) {
                var x = -rx
                while (x <= rx + 0.01f) {
                    val d = (x * x) / (rx * rx) + (y * y) / (ry * ry)
                    if (d <= 1f) {
                        val sz = sqrt(max(0f, 1f - d)) * rz
                        out +=
                            Goose3DVoxel(
                                part = part,
                                x3 = (cx + x) * width,
                                y3 = cy + y,
                                z3 = cz + sz,
                                r3 = step * 0.56f * radius,
                                role = role,
                                gx = (hgx + x / 10f).coerceIn(2f, 21f),
                                gy = (hgy + y / 10f).coerceIn(2f, 21f),
                            )
                        if (rz >= 12f) {
                            out +=
                                Goose3DVoxel(
                                    part = part,
                                    x3 = (cx + x) * width,
                                    y3 = cy + y,
                                    z3 = cz - sz * 0.5f,
                                    r3 = step * 0.54f * radius,
                                    role = role,
                                    gx = (hgx + x / 10f).coerceIn(2f, 21f),
                                    gy = (hgy + y / 10f).coerceIn(2f, 21f),
                                )
                        }
                    }
                    x += step
                }
                y += step
            }
        }

        addCloud(Goose3DPart.Body, 0f, 48f, -6f, 48f, 32f, 32f, 12.5f, Goose3DColorRole.White, 10f, 16f)
        addCloud(Goose3DPart.Neck, 0f, 8f, 5f, 19f, 24f, 18f, 11.5f, Goose3DColorRole.White, 12f, 11f)
        addCloud(Goose3DPart.Head, 0f, -28f, 18f, 34f, 29f, 28f, 11.5f, Goose3DColorRole.White, 13f, 7f)

        var dx = -22f
        while (dx <= 22.1f) {
            out += Goose3DVoxel(Goose3DPart.Crown, dx, -60f, 24f, 5.8f, Goose3DColorRole.Crown, 12f + dx / 10f, 4f)
            out += Goose3DVoxel(Goose3DPart.Crown, dx, -68f, 24f, 5.8f, Goose3DColorRole.Crown, 12f + dx / 10f, 3f)
            dx += 9f
        }
        for (px in floatArrayOf(-20f, 0f, 20f)) {
            out += Goose3DVoxel(Goose3DPart.Crown, px, -78f, 26f, 6.4f, Goose3DColorRole.CrownTip, 12f + px / 10f, 2f)
        }

        addCloud(Goose3DPart.BeakUpper, 0f, -18f, 50f, 21f, 5.5f, 15f, 8.6f, Goose3DColorRole.Beak, 17f, 7f)
        addCloud(Goose3DPart.BeakLower, 0f, -10f, 47f, 17f, 4.5f, 12f, 8.6f, Goose3DColorRole.Beak, 17f, 8f)
        addCloud(Goose3DPart.WingL, -50f, 40f, 4f, 14f, 22f, 14f, 11.5f, Goose3DColorRole.Wing, 7f, 15f)
        addCloud(Goose3DPart.WingR, 50f, 40f, 4f, 14f, 22f, 14f, 11.5f, Goose3DColorRole.Wing, 14f, 15f)

        fun addFoot(
            part: Goose3DPart,
            fx: Float,
        ) {
            val hgx = if (fx < 0f) 8f else 12f
            for (ly in intArrayOf(0, 9, 18)) {
                out += Goose3DVoxel(part, fx, 82f + ly, 10f, 5.8f, Goose3DColorRole.Beak, hgx, 19f, 0f, -18f + ly, 0f)
            }
            for (px in floatArrayOf(-11f, -3f, 5f, 11f)) {
                out += Goose3DVoxel(part, fx + px, 102f, 20f, 6.2f, Goose3DColorRole.Beak, hgx, 21f, px, 4f, 10f)
            }
            val toes = floatArrayOf(-16f, 0f, 16f)
            for (idx in toes.indices) {
                val tx = toes[idx]
                val len = if (idx == 1) 3 else 2
                for (s in 1..len) {
                    val role = if (s == len) Goose3DColorRole.FootTip else Goose3DColorRole.Beak
                    val rad = if (s == len) 6.9f else 6.0f
                    out +=
                        Goose3DVoxel(
                            part = part,
                            x3 = fx + tx * (0.7f + s * 0.2f),
                            y3 = 104f,
                            z3 = 22f + s * 9f,
                            r3 = rad,
                            role = role,
                            gx = hgx + s,
                            gy = 21f,
                            lx = tx * (0.72f + s * 0.24f),
                            ly = 8f + s * 3f,
                            lz = 12f + s * 11f,
                            pawMark = if (part == Goose3DPart.FootR && s == len) GoosePawMark.entries[idx] else null,
                        )
                }
            }
            for (wx in floatArrayOf(-8f, 8f)) {
                out += Goose3DVoxel(part, fx + wx, 104f, 32f, 5.5f, Goose3DColorRole.Web, hgx + 1f, 21f, wx, 10f, 22f)
            }
        }

        addFoot(Goose3DPart.FootL, -20f)
        addFoot(Goose3DPart.FootR, 20f)
        return out
    }
}

internal data class FootKnockSample(
    val side: Int,
    val lift: Float,
    val thrustZ: Float,
    val printAgeSec: Float?,
    val printSide: Int,
)

internal fun sampleFootKnock(
    egg: GooseEasterEgg?,
    eggElapsedSec: Float,
): FootKnockSample {
    if (egg != GooseEasterEgg.FootKnock && egg != GooseEasterEgg.GoldenLegend) {
        return FootKnockSample(0, 0f, 0f, null, 0)
    }
    val k1Start = 0.22f
    val k1Dur = 0.46f
    val k2Start = 0.72f
    val k2Dur = 0.46f

    fun eval(
        u: Float,
        side: Int,
    ): Triple<Int, Float, Float> {
        val lift: Float
        val thrust: Float
        when {
            u < 0.26f -> {
                val p = u / 0.26f
                lift = p
                thrust = -0.15f * p
            }
            u < 0.50f -> {
                val p = (u - 0.26f) / 0.24f
                lift = 1f
                thrust = 1f - (1f - p).pow(2.5f)
            }
            else -> {
                val p = (u - 0.50f) / 0.50f
                lift = max(0f, 1f - p * 1.2f)
                thrust = max(0f, 1f - p * 1.4f)
            }
        }
        return Triple(side, lift, thrust)
    }

    val u1 = (eggElapsedSec - k1Start) / k1Dur
    val u2 = if (egg == GooseEasterEgg.FootKnock) (eggElapsedSec - k2Start) / k2Dur else -1f
    val (side, lift, thrust) =
        when {
            u2 in 0f..1f -> eval(u2, -1)
            u1 in 0f..1f -> eval(u1, 1)
            else -> Triple(0, 0f, 0f)
        }
    val print1Hit = k1Start + k1Dur * 0.46f
    val print2Hit = k2Start + k2Dur * 0.46f
    val (printAge, printSide) =
        when {
            egg == GooseEasterEgg.FootKnock && eggElapsedSec >= print2Hit && eggElapsedSec - print2Hit < 1.05f ->
                (eggElapsedSec - print2Hit) to -1
            eggElapsedSec >= print1Hit && eggElapsedSec - print1Hit < 1.05f ->
                (eggElapsedSec - print1Hit) to 1
            else -> null to 0
        }
    return FootKnockSample(side, lift, thrust, printAge, printSide)
}

internal fun DrawScope.drawGoose3D(
    state: GooseState,
    timeSec: Float,
    expandProgress: Float,
    gazeX: Float,
    gazeY: Float,
    pokeElapsedSec: Float?,
    activeEgg: GooseEasterEgg?,
    eggElapsedSec: Float,
    accent: Color,
    projection: GooseProjection,
    grid: GooseGrid,
    sceneBlend: Float = 1f,
    kick: GooseKickPose? = null,
    kickMs: Float = 0f,
    flatFrame: ByteArray? = null,
    flight: GooseFlatFlight? = null,
    action: GooseAction? = null,
    actionMs: Float = 0f,
    activity: MascotActivityKind? = null,
    audioLevel: Float = 0f,
    hasRecentGaze: Boolean = false,
    idlePose: GooseIdlePose = GooseIdlePose.Rest,
    pawMemory: ImageBitmap? = null,
    projectOnly: Boolean = false,
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val cy = h * 0.52f
    val minDim = min(w, h)
    val pool = projection.pool
    val returnPortal = if (kick?.chat == true) projection.returnPortal.value else null
    if (returnPortal?.phase == GooseReturnPhase.Hidden) {
        projection.hideVolume()
        return
    }
    val egg = activeEgg
    val scene = if (egg == null) resolveGoose3DWorkScene(state, activity, timeSec) else Goose3DWorkScene.Idle
    val idle = if (scene == Goose3DWorkScene.Idle && egg == null && kick == null && action == null) idlePose else GooseIdlePose.Rest
    val idleHeadCos = cos(idle.headTilt)
    val idleHeadSin = sin(idle.headTilt)
    val isGold = egg == GooseEasterEgg.GoldenLegend
    val formation = kick?.formation ?: 1f
    val spotColor =
        when {
            isGold -> Color(0xFFFBBF24)
            scene == Goose3DWorkScene.CodeLaptop -> Color(0xFF38BDF8)
            scene == Goose3DWorkScene.BuildFlask -> Color(0xFF34D399)
            scene == Goose3DWorkScene.ErrorSmoke -> Color(0xFFEF4444)
            else -> accent
        }
    val glow = if (returnPortal == null) formation else formation * when (returnPortal.phase) {
        GooseReturnPhase.Enter -> 1f - gooseEase(returnPortal.elapsed, 0f, 550f)
        GooseReturnPhase.Land -> gooseEase(returnPortal.elapsed, GOOSE_CHAT_RETURN_MS * .85f, GOOSE_CHAT_RETURN_MS)
        else -> 0f
    }
    if (!projectOnly && glow > 0.05f) {
        drawCircle(projection.spotlight(spotColor, cx, cy, minDim * 0.61f), minDim * 0.61f, Offset(cx, cy), alpha = glow)
    }

    if (expandProgress > 0.35f && activeEgg != null) {
        when (activeEgg) {
            GooseEasterEgg.RaveMode -> {
                val barCount = 12
                val barW = (w * 0.78f) / barCount
                val startX = w * 0.11f
                for (i in 0 until barCount) {
                    val bh = h * (0.10f + abs(sin(timeSec * 7.5f + i * 0.7f)) * 0.34f)
                    drawRoundRect(
                        color = accent.copy(alpha = 0.40f * expandProgress),
                        topLeft = Offset(startX + i * barW, h - bh - h * 0.04f),
                        size = Size(barW * 0.65f, bh),
                        cornerRadius = CornerRadius(barW * 0.25f, barW * 0.25f),
                    )
                }
            }
            GooseEasterEgg.MatrixDodge -> {
                for (c in 0 until 9) {
                    val colX = w * (0.09f + c * 0.10f)
                    val dropY = ((timeSec * h * 0.9f + c * h * 0.23f) % (h * 1.1f)) - h * 0.08f
                    for (seg in 0..3) {
                        val sy = dropY - seg * (h * 0.07f)
                        if (sy in 0f..h) {
                            drawCircle(
                                color = accent.copy(alpha = (0.55f - seg * 0.12f) * expandProgress),
                                radius = minDim * 0.018f,
                                center = Offset(colX, sy),
                            )
                        }
                    }
                }
            }
            GooseEasterEgg.HackerTerminal -> {
                drawRoundRect(
                    color = Color(0xCC090B10),
                    topLeft = Offset(w * 0.08f, h * 0.07f),
                    size = Size(w * 0.84f, h * 0.16f),
                    cornerRadius = CornerRadius(minDim * 0.05f, minDim * 0.05f),
                )
                for (row in 0..1) {
                    val lineLen = w * (0.34f + ((sin(timeSec * 9f + row * 2f) + 1f) * 0.16f))
                    drawRoundRect(
                        color = (if (row == 0) accent else Color(0xFFE8ECF4)).copy(alpha = 0.85f * expandProgress),
                        topLeft = Offset(w * 0.13f, h * (0.11f + row * 0.055f)),
                        size = Size(lineLen, h * 0.022f),
                        cornerRadius = CornerRadius(4f, 4f),
                    )
                }
            }
            else -> Unit
        }
    }

    val knock = sampleFootKnock(activeEgg, eggElapsedSec)
    val isPoked = pokeElapsedSec != null && pokeElapsedSec in 0f..0.85f
    val pokeBounce = if (isPoked) -sin((pokeElapsedSec / 0.85f) * PI.toFloat()) * 11f else 0f
    val raveJump = if (egg == GooseEasterEgg.RaveMode) -abs(sin(timeSec * 7.2f)) * 16f else 0f
    val modelScale = minDim / 236f

    val isSleep = scene == Goose3DWorkScene.SleepZzz && !hasRecentGaze
    val isCode = scene == Goose3DWorkScene.CodeLaptop
    val isCal = scene == Goose3DWorkScene.Calendar
    val isSearch = scene == Goose3DWorkScene.SearchLens
    val isWeb = scene == Goose3DWorkScene.WebGlobe
    val isBuild = scene == Goose3DWorkScene.BuildFlask
    val isPlan = scene == Goose3DWorkScene.PlanBoard
    val isWidget = scene == Goose3DWorkScene.WidgetGear
    val isSubtask = scene == Goose3DWorkScene.SubtaskMiniGoose
    val isDelete = scene == Goose3DWorkScene.DeleteShred
    val isThink = scene == Goose3DWorkScene.ThinkOrbit
    val isVoice = scene == Goose3DWorkScene.VoiceEq
    val isChat = scene == Goose3DWorkScene.ChatBubble
    val isAsk = scene == Goose3DWorkScene.AskQuestion
    val isDone = scene == Goose3DWorkScene.DoneConfetti
    val isError = scene == Goose3DWorkScene.ErrorSmoke

    var rotY = gazeX * 0.50f + sin(timeSec * 0.85f) * 0.08f
    var rotX = -gazeY * 0.34f - knock.thrustZ * 0.14f
    var rotZ = 0f
    var bodyBob = sin(timeSec * 1.55f) * 1.25f + idle.bodyLift
    var bodyXShift = idle.bodyShift
    var bodyZShift = 0f

    when {
        isSleep -> {
            rotY = -0.24f + sin(timeSec * 0.7f) * 0.05f
            rotX = 0.24f + sin(timeSec * 1.1f) * 0.04f
            rotZ = -0.16f
            bodyBob = sin(timeSec * 1.2f) * 2.6f + 8f
        }
        isThink -> {
            rotY = 0.24f + sin(timeSec * 1.1f) * 0.14f
            rotX = -0.20f
            rotZ = 0.07f
        }
        isCode -> {
            rotY = gazeX * 0.25f + sin(timeSec * 3.8f) * 0.07f
            rotX = 0.15f
            bodyBob = sin(timeSec * 7.0f) * 1.4f
        }
        isCal -> {
            rotY = -0.16f + sin(timeSec * 2.2f) * 0.10f
            rotX = 0.08f + sin(timeSec * 3.5f) * 0.06f
            bodyXShift = -10f
        }
        isSearch -> {
            rotY = sin(timeSec * 2.4f) * 0.36f
            rotX = 0.08f
            bodyXShift = -8f
        }
        isWeb -> {
            rotY = sin(timeSec * 1.9f) * 0.28f
            rotX = -0.05f
            bodyXShift = -10f
        }
        isBuild -> {
            rotY = -0.14f + sin(timeSec * 5.0f) * 0.06f
            rotX = 0.08f
            bodyBob = sin(timeSec * 9.0f) * 1.6f
            bodyXShift = -12f
        }
        isPlan -> {
            rotY = -0.18f
            rotX = 0.06f + if (sin(timeSec * 4.2f) > 0.4f) 0.10f else 0f
            bodyXShift = -12f
        }
        isWidget -> {
            rotY = -0.15f + sin(timeSec * 4.0f) * 0.12f
            bodyBob = sin(timeSec * 6.0f) * 2.0f
            bodyXShift = -10f
        }
        isSubtask -> {
            rotY = 0.28f + sin(timeSec * 3.0f) * 0.10f
            bodyXShift = -22f
        }
        isDelete -> {
            rotY = sin(timeSec * 18f) * 0.16f
            rotX = 0.06f
            bodyBob = sin(timeSec * 14f) * 2.5f
        }
        isVoice -> {
            rotY = gazeX * 0.32f + sin(timeSec * 2.2f) * 0.12f
            rotX = -0.06f + sin(timeSec * 6.5f) * 0.05f
        }
        isChat -> {
            rotY = 0.18f + sin(timeSec * 2.4f) * 0.08f
            rotX = -0.04f
            bodyXShift = -12f
        }
        isAsk -> {
            rotY = gazeX * 0.32f + sin(timeSec * 2.8f) * 0.10f
            rotX = -0.10f
            rotZ = 0.11f * sin(timeSec * 2.2f)
            bodyZShift = 18f
            bodyBob = -abs(sin(timeSec * 3.4f)) * 5f
        }
        isDone -> {
            rotY = sin(timeSec * 3.2f) * 0.26f
            bodyBob = -abs(sin(timeSec * 5.2f)) * 12f
        }
        isError -> {
            rotY = sin(timeSec * 24f) * 0.06f
            rotX = 0.10f
            rotZ = sin(timeSec * 28f) * 0.04f - 0.08f
        }
    }

    if (egg == GooseEasterEgg.ZeroGFlip) {
        rotZ = PI.toFloat() + sin(timeSec * 2.4f) * 0.24f
    } else if (egg == GooseEasterEgg.MatrixDodge) {
        rotX = -0.35f
        rotZ = -0.25f
    }

    val actionReach = if (action == null) 0f else {
        gooseEase(actionMs, 0f, 290f) * (1f - gooseEase(actionMs, action.durationMs - 250f, action.durationMs.toFloat()))
    }
    val kickRig = kick?.takeIf { it.chat && kickMs < GOOSE_CHAT_RETURN_START_MS }?.rig
    val pawPressure = if (kickRig == null) 0f else goosePawPressure(kickMs)
    if (kick != null) {
        rotY = rotY * (1f - kick.front) + kick.yaw
        rotX = rotX * (1f - kick.front) - if (kick.chat) 0f else kick.front * 0.07f
        rotZ = rotZ * (1f - kick.front) + kick.lean
        bodyBob += kick.rise
        bodyXShift += kick.slide
    }
    rotY += actionReach * if (action == GooseAction.ReadDiff) sin(actionMs * 0.013f) * 0.2f else 0.19f
    if (returnPortal != null) {
        rotY = returnPortal.yaw
        rotX = returnPortal.pitch
        rotZ = returnPortal.roll
        bodyZShift += returnPortal.depth
    }

    val cosY = cos(rotY)
    val sinY = sin(rotY)
    val cosX = cos(rotX)
    val sinX = sin(rotX)
    val cosZ = cos(rotZ)
    val sinZ = sin(rotZ)

    val whiteCol = if (isGold) Color(0xFFF59E0B) else plushWhite
    val whiteHi = if (isGold) Color(0xFFFFFBEB) else Color.White
    val wingCol = if (isGold) Color(0xFFD97706) else plushWing
    val wingHi = if (isGold) Color(0xFFFEF08A) else Color.White
    val crownCol = Color(0xFFFBBF24)
    val crownHi = Color(0xFFFFF9C4)
    val crownTipCol = Color(0xFFFDE047)
    val beakCol = Color(0xFFFF7E29)
    val beakHi = Color(0xFFFFD8A8)
    val footTipCol = Color(0xFFFF6A1A)
    val webCol = Color(0xFFE86518)
    val goldCol = Color(0xFFFBBF24)
    val goldHi = Color(0xFFFFFBEB)

    val crownY =
        when {
            egg == GooseEasterEgg.CrownJuggle -> -abs(sin(timeSec * 5.0f)) * 38f
            isDone -> -abs(sin(timeSec * 5.2f)) * 16f
            isPoked && state == GooseState.Done -> -18f
            else -> 0f
        }
    val crownSpin =
        when {
            egg == GooseEasterEgg.CrownJuggle -> timeSec * 6.5f
            isDone -> timeSec * 3.0f
            else -> 0f
        }
    val crownTiltErr = if (isError) 0.36f else 0f
    val sxS = if (egg == GooseEasterEgg.GlassSmoosh) 1.24f else 1f
    val syS = if (egg == GooseEasterEgg.GlassSmoosh) 0.84f else 1f
    val lvl = audioLevel.coerceIn(0f, 1f)
    val beakOpen =
        when {
            isVoice -> if (lvl > 0.05f) lvl * 11f else max(0f, sin(timeSec * 11.5f)) * 9.5f
            isDelete -> if (sin(timeSec * 16f) > 0f) 11f else 1f
            isAsk -> 4.5f
            isDone -> 5.0f
            else -> 0f
        }
    val easeM = 1f
    val crownCos = cos(crownSpin)
    val crownSin = sin(crownSpin)
    val crownErrorCos = cos(crownTiltErr)
    val crownErrorSin = sin(crownTiltErr)
    val knockCos = cos(knock.lift * 1.28f)
    val knockSin = sin(knock.lift * 1.28f)
    var tipX = 0f
    var tipY = 0f
    var tipCount = 0
    var used = 0
    var emitKey = FACE_KEY
    fun nextItem(): ProjectedSphere {
        if (used >= pool.size) pool.add(ProjectedSphere())
        return pool[used++].also {
            it.isEye = false
            it.isThinkEye = false
            it.isAskEye = false
            it.seat = -1
            it.flat = 0f
            it.plush = 1f
            it.vx = 0f
            it.vy = 0f
            it.pawMark = null
            it.pawAlpha = 0f
            it.pawAngle = 0f
        }
    }

    fun emitProjected(
        px: Float,
        py: Float,
        pz: Float,
        r: Float,
        col: Color,
        hi: Color,
        rim: Color?,
        alpha: Float,
        zBias: Float = 0f,
        isEye: Boolean = false,
        isThinkEye: Boolean = false,
        isAskEye: Boolean = false,
        headDetail: Boolean = false,
    ) {
        val headY = py - 8f - bodyBob
        var detailX = if (headDetail) px * idleHeadCos - headY * idleHeadSin else px
        var detailY = if (headDetail) px * idleHeadSin + headY * idleHeadCos + 8f + bodyBob else py
        var detailZ = pz
        if (kickRig != null) {
            val point = kickRig.body(detailX, detailY, detailZ, headDetail || isEye)
            detailX = point.x
            detailY = point.y
            detailZ = point.z
        }
        val x0 = detailX + bodyXShift
        val x1 = x0 * cosY + detailZ * sinY
        val z1 = -x0 * sinY + detailZ * cosY
        val y2 = detailY * cosX - z1 * sinX
        val z2 = detailY * sinX + z1 * cosX + bodyZShift
        val x3 = x1 * cosZ - y2 * sinZ
        val y3 = x1 * sinZ + y2 * cosZ
        val k = (330f / max(78f, 330f - z2)) * modelScale
        val item = nextItem()
        item.x = cx + x3 * k
        item.y = cy + y3 * k
        item.z = z2 + zBias
        item.r = r * k
        item.col = col
        item.hi = hi
        item.rim = rim
        item.alpha = alpha
        item.isEye = isEye
        item.isThinkEye = isThinkEye
        item.isAskEye = isAskEye
        item.key = emitKey++
        item.stagger = if (item.key < 288) 0f else 0.26f
        if (isEye) item.plush = 0f
    }

    val voxels = Goose3DModel.voxels
    val ankleScreen = if (kickRig == null) Offset.Zero else {
        val ankle = kickRig.right.ankle
        val ax = (ankle.x + bodyXShift) * cosY + ankle.z * sinY
        val az = -(ankle.x + bodyXShift) * sinY + ankle.z * cosY
        val ay = ankle.y * cosX - az * sinX
        val depth = ankle.y * sinX + az * cosX + bodyZShift
        val k = 330f / max(78f, 330f - depth) * modelScale
        Offset(cx + (ax * cosZ - ay * sinZ) * k, cy + (ax * sinZ + ay * cosZ) * k)
    }
    var pawLeft: ProjectedSphere? = null
    var pawRight: ProjectedSphere? = null
    for (idx in voxels.indices) {
        val v = voxels[idx]
        var x = v.x3 * sxS
        var y = v.y3 * syS + pokeBounce + raveJump + bodyBob
        var z = v.z3

        if (v.part == Goose3DPart.Head || v.part == Goose3DPart.Neck || v.part == Goose3DPart.Crown ||
            v.part == Goose3DPart.BeakUpper || v.part == Goose3DPart.BeakLower) {
            val headY = y - 8f - bodyBob
            val headX = x * idleHeadCos - headY * idleHeadSin
            y = x * idleHeadSin + headY * idleHeadCos + 8f + bodyBob
            x = headX
        }
        if (v.part == Goose3DPart.WingL || v.part == Goose3DPart.WingR) {
            x *= 1f + idle.wing * .16f
            y -= idle.wing * 16f
            z += idle.wing * 8f
        }
        if (v.part == Goose3DPart.FootL) y -= idle.leftFoot * 9f
        if (v.part == Goose3DPart.FootR) y -= idle.rightFoot * 9f

        if (isCode && (v.part == Goose3DPart.WingL || v.part == Goose3DPart.WingR)) {
            val phase = if (v.part == Goose3DPart.WingL) 0f else PI.toFloat()
            val dir = if (v.part == Goose3DPart.WingL) 1f else -1f
            x = x * 0.56f + dir * 8f
            y = y - 10f + sin(timeSec * 19f + phase) * 5.2f
            z = z + 42f + cos(timeSec * 19f + phase) * 6f
        } else if (isDone && (v.part == Goose3DPart.WingL || v.part == Goose3DPart.WingR)) {
            val dir = if (v.part == Goose3DPart.WingL) -1f else 1f
            y -= 10f + sin(timeSec * 8f) * 6f
            x += dir * 6f
        } else if (isWidget && v.part == Goose3DPart.WingR) {
            y -= 14f + sin(timeSec * 10f) * 6f
            z += 24f
        }

        if (v.part == Goose3DPart.BeakLower && beakOpen > 0f) {
            y += beakOpen
        }

        if (v.part == Goose3DPart.Crown) {
            y += crownY
            if (crownTiltErr != 0f) {
                val rxT = x * crownErrorCos - (y + 64f) * crownErrorSin
                val ryT = x * crownErrorSin + (y + 64f) * crownErrorCos
                x = rxT + 8f
                y = ryT - 64f
            }
            if (crownSpin != 0f) {
                val rxC = x * crownCos + (z - 24f) * crownSin
                val rzC = -x * crownSin + (z - 24f) * crownCos
                x = rxC
                z = rzC + 24f
            }
        }

        val isKnockFoot =
            (v.part == Goose3DPart.FootR && knock.side > 0 && (knock.lift > 0.01f || knock.thrustZ > 0.01f)) ||
                (v.part == Goose3DPart.FootL && knock.side < 0 && (knock.lift > 0.01f || knock.thrustZ > 0.01f))
        if (isKnockFoot) {
            val bx = if (knock.side > 0) 28f else -28f
            val by = 88f - knock.lift * 84f
            val bz = 18f + knock.lift * 38f + knock.thrustZ * 182f
            val fy = v.ly * knockCos - v.lz * knockSin
            val fz = v.ly * knockSin + v.lz * knockCos
            val ex = 1f + knock.thrustZ * 0.42f
            x = bx + v.lx * ex
            y = by + fy * ex
            z = bz + fz * ex
        }

        if (actionReach > 0f && (v.part == Goose3DPart.WingR || action == GooseAction.ReadDiff && v.part == Goose3DPart.WingL)) {
            x *= 1f - actionReach * 0.22f
            y -= actionReach * (20f + if (action == GooseAction.Attachment) 7f else 0f)
            z += actionReach * 33f
        }

        if (kickRig != null) {
            val point = when (v.part) {
                Goose3DPart.FootR -> kickRig.scratch.also { kickRig.right.transform(v, it) }
                Goose3DPart.FootL -> kickRig.scratch.also { kickRig.left.transform(v, it) }
                else -> {
                    if (v.part == Goose3DPart.WingL || v.part == Goose3DPart.WingR) {
                        x *= 1f + kickRig.chamber * .18f
                        y -= 13f * kickRig.chamber
                    }
                    val head = v.part == Goose3DPart.Head || v.part == Goose3DPart.Crown ||
                        v.part == Goose3DPart.BeakUpper || v.part == Goose3DPart.BeakLower
                    kickRig.body(x, y, z, head, v.part == Goose3DPart.Neck)
                }
            }
            x = point.x
            y = point.y
            z = point.z
        } else if (kick != null && !kick.chat) {
            when (v.part) {
                Goose3DPart.FootR -> {
                    val lower = ((v.y3 - 79f) / 25f).coerceIn(0.1f, 1f)
                    x += (10f - bodyXShift - 20f - v.lx * 0.25f) * kick.foot * lower
                    y -= (45f * kick.knee + (9f + v.lz * 0.26f) * kick.foot) * lower
                    z += (31f * kick.knee + 160f * kick.foot) * lower
                }
                Goose3DPart.FootL -> y -= kick.rise * 0.39f
                Goose3DPart.WingL, Goose3DPart.WingR -> {
                    x *= 1f + kick.knee * 0.18f
                    y -= 13f * kick.knee
                }
                else -> Unit
            }
        }

        val x0 = x + bodyXShift
        val x1 = x0 * cosY + z * sinY
        val z1 = -x0 * sinY + z * cosY
        val y2 = y * cosX - z1 * sinX
        val z2 = y * sinX + z1 * cosX + bodyZShift
        val x3 = x1 * cosZ - y2 * sinZ
        val y3 = x1 * sinZ + y2 * cosZ
        val k = (330f / max(78f, 330f - z2)) * modelScale
        val sx3 = cx + x3 * k
        val sy3 = cy + y3 * k
        val r3d = v.r3 * k

        val col: Color
        val hi: Color
        when (v.role) {
            Goose3DColorRole.White -> {
                col = whiteCol
                hi = whiteHi
            }
            Goose3DColorRole.Wing -> {
                col = wingCol
                hi = wingHi
            }
            Goose3DColorRole.Crown -> {
                col = crownCol
                hi = crownHi
            }
            Goose3DColorRole.CrownTip -> {
                col = crownTipCol
                hi = Color.White
            }
            Goose3DColorRole.Beak -> {
                col = beakCol
                hi = beakHi
            }
            Goose3DColorRole.FootTip -> {
                col = footTipCol
                hi = Color(0xFFFFE3C2)
            }
            Goose3DColorRole.Web -> {
                col = webCol
                hi = Color(0xFFFFB980)
            }
            Goose3DColorRole.Gold -> {
                col = goldCol
                hi = goldHi
            }
        }
        val item = nextItem()
        item.x = sx3
        item.y = sy3
        item.z = z2
        item.r = r3d
        item.key = idx
        item.pawMark = v.pawMark
        item.pawAlpha = if (v.pawMark != null && kickRig != null) goosePawMemoryAlpha(kickRig.extension, kickRig.facing, 0f) else 0f
        item.seat = v.gy.toInt() * GooseKingFrames.SIZE + v.gx.toInt()
        item.stagger =
            when (v.part) {
                Goose3DPart.Head, Goose3DPart.BeakUpper, Goose3DPart.BeakLower -> 0.02f
                Goose3DPart.Neck -> 0.08f
                Goose3DPart.Body -> 0.15f
                Goose3DPart.Crown, Goose3DPart.WingL, Goose3DPart.WingR -> 0.22f
                Goose3DPart.FootL, Goose3DPart.FootR -> 0.33f
            }
        item.col = col
        item.hi = hi
        item.rim = accent
        item.alpha = ((z2 + 90f) / 125f).coerceIn(0.55f, 1f)
        if (kickRig != null && v.part == Goose3DPart.FootR && v.y3 > 100f) {
            projectGooseKickPaw(item, ankleScreen, kickRig.extension, pawPressure)
        }
        if (kick != null && v.part == Goose3DPart.FootR && (v.role == Goose3DColorRole.FootTip || v.role == Goose3DColorRole.Web)) {
            tipX += item.x
            tipY += item.y
            tipCount++
        }
        if (v.pawMark == GoosePawMark.Heart) pawLeft = item
        if (v.pawMark == GoosePawMark.Rip) pawRight = item
    }

    if (kickRig != null && pawLeft != null && pawRight != null) {
        val angle = atan2(pawRight.y - pawLeft.y, pawRight.x - pawLeft.x) - PI.toFloat() * .5f
        for (i in 0 until used) if (pool[i].pawMark != null) pool[i].pawAngle = angle
    }

    for (cheek in EYE_PAIR_13) {
        emitProjected(
            cheek * 1.92f, -15f + bodyBob + pokeBounce + raveJump, 43f, 5.2f,
            plushCheek, Color(0xFFFFE4E6), null, if (isGold) 0f else 0.84f, zBias = 4f, headDetail = true,
        )
    }

    val useVisor =
        egg == GooseEasterEgg.FaceScanner ||
            egg == GooseEasterEgg.RaveMode ||
            egg == GooseEasterEgg.MatrixDodge ||
            egg == GooseEasterEgg.HackerTerminal ||
            isCode
    when {
        useVisor -> {
            val scanIdx = ((timeSec * 9f).toInt() % 6 + 6) % 6
            var vx = -22f
            var vi = 0
            while (vx <= 22.1f) {
                val bright = vi == scanIdx
                emitProjected(
                    px = vx,
                    py = -28f + pokeBounce + raveJump + bodyBob,
                    pz = 45f,
                    r = (if (bright) 7.2f else 6.0f) * easeM,
                    col = if (isCode) (if (bright) Color(0xFFE0F2FE) else Color(0xFF38BDF8)) else accent,
                    hi = Color.White,
                    rim = accent,
                    alpha = 1f,
                    zBias = 6f,
                )
                vx += 8f
                vi++
            }
        }
        isBuild -> {
            for (exOff in EYE_PAIR_14) {
                emitProjected(
                    px = exOff,
                    py = -28f + bodyBob,
                    pz = 46f,
                    r = 9.2f * easeM,
                    col = Color(0xFF34D399),
                    hi = Color(0xFFECFDF5),
                    rim = Color(0xFF10B981),
                    alpha = 1f,
                    zBias = 7f,
                )
            }
            emitProjected(
                px = 0f,
                py = -28f + bodyBob,
                pz = 47f,
                r = 4.0f * easeM,
                col = Color(0xFF475569),
                hi = Color(0xFFCBD5E1),
                rim = null,
                alpha = 1f,
                zBias = 7f,
            )
        }
        isSleep -> {
            for (exOff in EYE_PAIR_13) {
                for (k in SLEEP_LID_DXS.indices) {
                    emitProjected(
                        px = exOff + SLEEP_LID_DXS[k],
                        py = -26f + (if (k == 1) 2.5f else 0f) + bodyBob,
                        pz = 45f,
                        r = 3.8f * easeM,
                        col = Color(0xFF94A3B8),
                        hi = Color(0xFFE2E8F0),
                        rim = null,
                        alpha = 1f,
                        zBias = 6f,
                    )
                }
            }
        }
        isError -> {
            for (exOff in EYE_PAIR_14) {
                for ((dxE, dyE) in ERROR_X_OFFS) {
                    emitProjected(
                        px = exOff + dxE,
                        py = -28f + dyE + bodyBob,
                        pz = 46f,
                        r = 3.4f * easeM,
                        col = Color(0xFFEF4444),
                        hi = Color(0xFFFECACA),
                        rim = Color(0xFFEF4444),
                        alpha = 1f,
                        zBias = 8f,
                    )
                }
            }
        }
        isDone -> {
            for (exOff in EYE_PAIR_14) {
                for ((dxE, dyE) in DONE_EYE_PTS) {
                    emitProjected(
                        px = exOff + dxE,
                        py = -29f + dyE + bodyBob,
                        pz = 46f,
                        r = 3.8f * easeM,
                        col = Color(0xFF0B0C10),
                        hi = Color.White,
                        rim = Color(0xFFFBBF24),
                        alpha = 1f,
                        zBias = 8f,
                    )
                }
            }
        }
        else -> {
            val isIdle = scene == Goose3DWorkScene.Idle && egg == null
            val idleBlink = isIdle && !isPoked && idle.eyeOpen < .24f
            val idleLookX = if (isIdle && !hasRecentGaze) idle.lookX * 5.8f else 0f
            if (idleBlink) {
                for (exOff in EYE_PAIR_13) {
                    for (k in SLEEP_LID_DXS.indices) {
                        emitProjected(
                            px = exOff + SLEEP_LID_DXS[k],
                            py = -28f + bodyBob,
                            pz = 45f,
                            r = 3.2f * easeM,
                            col = Color(0xFF0A0C12),
                            hi = Color(0xFF334155),
                            rim = null,
                            alpha = 1f,
                            zBias = 7f,
                            headDetail = true,
                        )
                    }
                }
            } else {
                val dart = if (isSearch || isCal || isChat) sin(timeSec * 5.2f) * 4.6f else 0f
                val eyeR = (if (isAsk) 8.4f else 7.2f) * (.35f + .65f * idle.eyeOpen)
                for (exOff in EYE_PAIR_13) {
                    emitProjected(
                        px = exOff + gazeX * 5.8f + dart + idleLookX,
                        py = -29f + (gazeY + idle.lookY) * 4.8f + pokeBounce + raveJump + bodyBob + (if (isThink) -2.5f else 0f),
                        pz = 45f,
                        r = eyeR * easeM,
                        col = Color(0xFF0A0C12),
                        hi = Color.White,
                        rim = null,
                        alpha = 1f,
                        zBias = 7f,
                        isEye = true,
                        isThinkEye = isThink,
                        isAskEye = isAsk,
                        headDetail = true,
                    )
                }
            }
        }
    }

    emitKey = 512 * (1 + scene.ordinal)
    if (egg == null && action == null) {
        when (scene) {
            Goose3DWorkScene.CodeLaptop -> {
                var kx = -36f
                while (kx <= 36.1f) {
                    var kz = 48f
                    while (kz <= 64.1f) {
                        val lit = (((timeSec * 14f).toInt() + abs(kx).toInt()) % 3) == 0
                        emitProjected(
                            px = kx,
                            py = 46f + bodyBob * 0.4f,
                            pz = kz,
                            r = 5.0f * easeM,
                            col = if (lit) Color(0xFF38BDF8) else Color(0xFF334155),
                            hi = if (lit) Color(0xFFE0F2FE) else Color(0xFF94A3B8),
                            rim = Color(0xFF38BDF8),
                            alpha = 0.96f,
                        )
                        kz += 10f
                    }
                    kx += 12f
                }
                var lx = -36f
                while (lx <= 36.1f) {
                    var ly = 8f
                    while (ly <= 40.1f) {
                        val tiltZ = 72f + ((40f - ly) / 32f) * 10f
                        val isLogo = abs(lx) <= 6f && ly in 18f..29f
                        val isRim = abs(lx) >= 34f || ly <= 9f
                        emitProjected(
                            px = lx,
                            py = ly + bodyBob * 0.4f,
                            pz = tiltZ,
                            r = (if (isLogo) 5.8f else 5.6f) * easeM,
                            col = if (isLogo) accent else (if (isRim) Color(0xFF475569) else Color(0xFF1E293B)),
                            hi = if (isLogo) Color.White else Color(0xFF94A3B8),
                            rim = if (isLogo) Color.White else Color(0xFF38BDF8),
                            alpha = 0.98f,
                        )
                        ly += 10.5f
                    }
                    lx += 12f
                }
                for (s in 0 until 4) {
                    val ph = (timeSec * 1.15f + s * 0.25f) % 1f
                    emitProjected(
                        px = -24f + s * 16f + sin(ph * 5f + s) * 5f,
                        py = 2f - ph * 34f,
                        pz = 66f,
                        r = 3.4f * easeM,
                        col = if (s % 2 == 0) Color(0xFF34D399) else Color(0xFF38BDF8),
                        hi = Color.White,
                        rim = Color(0xFF34D399),
                        alpha = sin(ph * PI.toFloat()) * 0.92f,
                        zBias = 2f,
                    )
                }
            }
            Goose3DWorkScene.Calendar -> {
                val activeRow = ((timeSec * 2.2f).toInt() % 3 + 3) % 3
                val floatY = sin(timeSec * 2f) * 3f
                var cx3 = 36f
                while (cx3 <= 76.1f) {
                    emitProjected(
                        px = cx3,
                        py = -34f + floatY,
                        pz = 46f,
                        r = 5.4f * easeM,
                        col = Color(0xFFEF4444),
                        hi = Color(0xFFFECACA),
                        rim = Color(0xFFEF4444),
                        alpha = 0.98f,
                        zBias = 6f,
                    )
                    for (row in 0 until 3) {
                        val isSlot = (row == activeRow && cx3 == 49f) || (row == 1 && cx3 == 62f)
                        emitProjected(
                            px = cx3,
                            py = -18f + row * 13f + floatY,
                            pz = 46f,
                            r = (if (isSlot) 5.4f else 4.5f) * easeM,
                            col = if (isSlot) Color(0xFFFBBF24) else Color(0xFFE2E8F0),
                            hi = Color.White,
                            rim = if (isSlot) Color(0xFFFDE047) else Color(0xFF94A3B8),
                            alpha = 0.96f,
                            zBias = 6f,
                        )
                    }
                    cx3 += 13f
                }
            }
            Goose3DWorkScene.SearchLens -> {
                val mx = 42f + sin(timeSec * 3.0f) * 16f
                val my = -8f + cos(timeSec * 2.5f) * 8f
                for (i in 0 until 10) {
                    val ang = (i * PI.toFloat() * 2f) / 10f
                    emitProjected(
                        px = mx + cos(ang) * 22f,
                        py = my + sin(ang) * 22f,
                        pz = 62f,
                        r = 4.8f * easeM,
                        col = Color(0xFF38BDF8),
                        hi = Color(0xFFE0F2FE),
                        rim = Color.White,
                        alpha = 0.98f,
                        zBias = 10f,
                    )
                }
                emitProjected(
                    px = mx - 6f,
                    py = my - 6f,
                    pz = 62f,
                    r = 10f * easeM,
                    col = Color(0x4838BDF8),
                    hi = Color.White,
                    rim = null,
                    alpha = 0.50f,
                    zBias = 9f,
                )
                for (hStep in 1..3) {
                    emitProjected(
                        px = mx + 14f + hStep * 8f,
                        py = my + 14f + hStep * 8f,
                        pz = 62f,
                        r = 5.0f * easeM,
                        col = Color(0xFF94A3B8),
                        hi = Color.White,
                        rim = Color(0xFF38BDF8),
                        alpha = 0.98f,
                        zBias = 10f,
                    )
                }
            }
            Goose3DWorkScene.WebGlobe -> {
                val gx0 = 52f
                val gy0 = -10f
                val gz0 = 46f
                for (i in 0 until 12) {
                    val lat = ((i % 3) - 1) * 0.65f
                    val lon = timeSec * 2.2f + (i * PI.toFloat() * 2f) / 6f
                    val rx = cos(lat) * cos(lon) * 24f
                    val ry = sin(lat) * 24f
                    val rz = cos(lat) * sin(lon) * 24f
                    emitProjected(
                        px = gx0 + rx,
                        py = gy0 + ry,
                        pz = gz0 + rz,
                        r = 4.8f * easeM,
                        col = if (i % 3 == 0) Color(0xFF34D399) else Color(0xFF38BDF8),
                        hi = Color.White,
                        rim = Color(0xFF38BDF8),
                        alpha = 0.96f,
                        zBias = 6f,
                    )
                }
                val ping = (timeSec * 2.4f) % 1f
                emitProjected(
                    px = gx0 + cos(timeSec * 4f) * 32f * ping,
                    py = gy0 - 26f - ping * 14f,
                    pz = gz0 + 10f,
                    r = 4.2f * easeM,
                    col = accent,
                    hi = Color.White,
                    rim = accent,
                    alpha = 1f - ping,
                    zBias = 10f,
                )
            }
            Goose3DWorkScene.BuildFlask -> {
                val fx0 = 52f
                val fy0 = 18f
                val fz0 = 48f
                for (fp in FLASK_PARTS) {
                    val c =
                        when (fp[3].toInt()) {
                            0 -> Color(0xFFCBD5E1)
                            1 -> Color(0xFF34D399)
                            else -> Color(0xFF10B981)
                        }
                    emitProjected(
                        px = fx0 + fp[0],
                        py = fy0 + fp[1],
                        pz = fz0,
                        r = fp[2] * easeM,
                        col = c,
                        hi = Color(0xFFECFDF5),
                        rim = Color(0xFF34D399),
                        alpha = 0.96f,
                        zBias = 8f,
                    )
                }
                for (b in 0 until 4) {
                    val ph = (timeSec * 1.4f + b * 0.25f) % 1f
                    emitProjected(
                        px = fx0 + sin(ph * 8f + b) * 9f,
                        py = fy0 - 28f - ph * 36f,
                        pz = fz0 + 4f,
                        r = (3.2f + (1f - ph) * 2.4f) * easeM,
                        col = if (b % 2 == 1) Color(0xFF34D399) else Color(0xFFFDE047),
                        hi = Color.White,
                        rim = Color(0xFF34D399),
                        alpha = sin(ph * PI.toFloat()),
                        zBias = 10f,
                    )
                }
            }
            Goose3DWorkScene.PlanBoard -> {
                val doneCount = ((timeSec * 1.6f).toInt() % 4 + 4) % 4
                for (r in 0 until 3) {
                    val ry = -28f + r * 20f
                    val lit = r < doneCount
                    emitProjected(
                        px = 40f,
                        py = ry,
                        pz = 46f,
                        r = 6.0f * easeM,
                        col = if (lit) Color(0xFF34D399) else Color(0xFF475569),
                        hi = Color.White,
                        rim = if (lit) Color(0xFF34D399) else null,
                        alpha = 0.98f,
                        zBias = 8f,
                    )
                    for (lx in PLAN_LINE_XS) {
                        emitProjected(
                            px = lx,
                            py = ry,
                            pz = 46f,
                            r = 4.2f * easeM,
                            col = if (lit) Color(0xFFE2E8F0) else Color(0xFF64748B),
                            hi = Color.White,
                            rim = null,
                            alpha = 0.92f,
                            zBias = 8f,
                        )
                    }
                }
            }
            Goose3DWorkScene.WidgetGear -> {
                val gx0 = 52f
                val gy0 = 2f
                val gz0 = 48f
                val ang0 = timeSec * 2.8f
                emitProjected(
                    px = gx0,
                    py = gy0,
                    pz = gz0,
                    r = 9.5f * easeM,
                    col = Color(0xFFF59E0B),
                    hi = Color(0xFFFFFBEB),
                    rim = Color(0xFFFDE047),
                    alpha = 0.98f,
                    zBias = 6f,
                )
                for (i in 0 until 8) {
                    val a = ang0 + (i * PI.toFloat() * 2f) / 8f
                    emitProjected(
                        px = gx0 + cos(a) * 20f,
                        py = gy0 + sin(a) * 20f,
                        pz = gz0 + sin(a) * 6f,
                        r = 5.6f * easeM,
                        col = if (i % 2 == 0) Color(0xFFFBBF24) else accent,
                        hi = Color.White,
                        rim = Color(0xFFFDE047),
                        alpha = 0.98f,
                        zBias = 8f,
                    )
                }
            }
            Goose3DWorkScene.SubtaskMiniGoose -> {
                val bx = 66f
                val by = 22f - abs(sin(timeSec * 5.2f)) * 8f
                val bz = 26f
                for (bp in BABY_GOOSE_PARTS) {
                    val c =
                        when (bp[3].toInt()) {
                            0 -> Color(0xFFEDF1F8)
                            1 -> Color(0xFFFF7E29)
                            2 -> Color(0xFFFBBF24)
                            else -> accent
                        }
                    emitProjected(
                        px = bx + bp[0],
                        py = by + bp[1],
                        pz = bz,
                        r = bp[2] * easeM,
                        col = c,
                        hi = Color.White,
                        rim = accent,
                        alpha = 0.98f,
                        zBias = 6f,
                    )
                }
                val u = (timeSec * 1.8f) % 1f
                emitProjected(
                    px = 16f + u * 44f,
                    py = -10f - sin(u * PI.toFloat()) * 32f + u * 16f,
                    pz = 38f,
                    r = 5.5f * easeM,
                    col = Color(0xFF38BDF8),
                    hi = Color.White,
                    rim = accent,
                    alpha = 1f,
                    zBias = 12f,
                )
            }
            Goose3DWorkScene.DeleteShred -> {
                for (i in 0 until 7) {
                    val ph = (timeSec * 1.9f + i * 0.14f) % 1f
                    emitProjected(
                        px = 28f + ph * 56f,
                        py = -12f + sin(i * 2.4f) * 26f + ph * 18f,
                        pz = 48f + cos(i.toFloat()) * 14f,
                        r = 5.2f * (1f - ph * 0.6f) * easeM,
                        col = if (i % 2 == 0) Color(0xFFEF4444) else Color(0xFF94A3B8),
                        hi = Color.White,
                        rim = Color(0xFFEF4444),
                        alpha = 1f - ph,
                        zBias = 10f,
                    )
                }
            }
            Goose3DWorkScene.ThinkOrbit -> {
                for (i in 0 until 5) {
                    val ang = timeSec * 2.6f + (i * PI.toFloat() * 2f) / 5f
                    val isLead = i % 2 == 0
                    emitProjected(
                        px = cos(ang) * 52f,
                        py = -64f + sin(ang * 2f + timeSec) * 7f,
                        pz = 18f + sin(ang) * 44f,
                        r = (if (isLead) 6.2f else 4.6f) * easeM,
                        col = if (isLead) Color(0xFF38BDF8) else Color(0xFFFBBF24),
                        hi = Color.White,
                        rim = accent,
                        alpha = 0.95f,
                    )
                }
            }
            Goose3DWorkScene.VoiceEq -> {
                for (i in 0 until 8) {
                    val side = if (i < 4) -1f else 1f
                    val idx = i % 4
                    val pulse = sin(timeSec * 9f - idx * 0.9f)
                    val amp = 1f + max(0f, pulse) * (0.42f + lvl * 0.35f)
                    emitProjected(
                        px = side * (48f + idx * 9f) * amp,
                        py = -22f + (idx - 1.5f) * 14f,
                        pz = 16f + cos(timeSec * 6f + idx) * 10f,
                        r = (4.2f + max(0f, pulse) * 3.0f) * easeM,
                        col = if (idx % 2 == 0) accent else Color(0xFF38BDF8),
                        hi = Color.White,
                        rim = accent,
                        alpha = 0.90f,
                    )
                }
            }
            Goose3DWorkScene.ChatBubble -> {
                val cx0 = 56f
                val cy0 = -36f + sin(timeSec * 3f) * 4f
                val cz0 = 44f
                for ((dxB, dyB) in CHAT_BUBBLE_OFFSETS) {
                    emitProjected(
                        px = cx0 + dxB,
                        py = cy0 + dyB,
                        pz = cz0,
                        r = 7.4f * easeM,
                        col = Color(0xFF1E293B),
                        hi = Color(0xFF475569),
                        rim = accent,
                        alpha = 0.94f,
                        zBias = 6f,
                    )
                }
                val activeDot = ((timeSec * 4.5f).toInt() % 3 + 3) % 3
                for (i in CHAT_DOT_XS.indices) {
                    emitProjected(
                        px = cx0 + CHAT_DOT_XS[i],
                        py = cy0 - 6f + if (i == activeDot) -3f else 0f,
                        pz = cz0 + 10f,
                        r = 3.8f * easeM,
                        col = if (i == activeDot) accent else Color(0xFFE2E8F0),
                        hi = Color.White,
                        rim = accent,
                        alpha = 1f,
                        zBias = 12f,
                    )
                }
            }
            Goose3DWorkScene.AskQuestion -> {
                val qBob = sin(timeSec * 5.2f) * 5f
                for (i in ASK_Q_PTS.indices) {
                    val (qx, qy) = ASK_Q_PTS[i]
                    emitProjected(
                        px = 42f + qx * 0.65f,
                        py = qy + qBob,
                        pz = 36f,
                        r = (if (i == 5) 5.2f else 4.8f) * easeM,
                        col = Color(0xFFFBBF24),
                        hi = Color(0xFFFFFBEB),
                        rim = Color(0xFFFDE047),
                        alpha = 0.98f,
                        zBias = 10f,
                    )
                }
            }
            Goose3DWorkScene.DoneConfetti -> {
                for (i in 0 until 8) {
                    val ph = (timeSec * 0.8f + i * 0.125f) % 1f
                    val ang = i * 1.15f + timeSec * 1.4f
                    val rad = 32f + ph * 46f
                    val c =
                        when (i % 5) {
                            0 -> Color(0xFFFBBF24)
                            1 -> accent
                            2 -> Color(0xFF34D399)
                            3 -> Color(0xFF38BDF8)
                            else -> Color(0xFFF472B6)
                        }
                    emitProjected(
                        px = cos(ang) * rad,
                        py = -38f - ph * 50f + ph * ph * 68f,
                        pz = 16f + sin(ang) * 38f,
                        r = 4.8f * (1f - ph * 0.35f) * easeM,
                        col = c,
                        hi = Color.White,
                        rim = null,
                        alpha = sin(ph * PI.toFloat()),
                    )
                }
            }
            Goose3DWorkScene.ErrorSmoke -> {
                for (i in 0 until 6) {
                    val ph = (timeSec * 0.75f + i * 0.17f) % 1f
                    emitProjected(
                        px = -10f + (i % 3) * 14f + sin(ph * 6f + i) * 9f,
                        py = -54f - ph * 52f,
                        pz = 16f + cos(ph * 4f + i) * 14f,
                        r = (4.5f + ph * 6.5f) * easeM,
                        col = if (i % 2 == 0) Color(0xFF64748B) else Color(0xFF991B1B),
                        hi = Color(0xFFCBD5E1),
                        rim = Color(0xFFEF4444),
                        alpha = (1f - ph) * 0.85f,
                    )
                }
            }
            Goose3DWorkScene.SleepZzz -> {
                if (isSleep) {
                    for (i in 0 until 3) {
                        val ph = (timeSec * 0.55f + i * 0.33f) % 1f
                        emitProjected(
                            px = 34f + ph * 22f + sin(ph * 5f) * 4f,
                            py = -42f - ph * 46f,
                            pz = 18f + cos(ph * 4f) * 14f,
                            r = (4.0f + (1f - i * 0.2f) * 3.0f) * (0.65f + ph * 0.5f) * easeM,
                            col = if (i == 0) Color(0xFF93C5FD) else accent,
                            hi = Color.White,
                            rim = accent,
                            alpha = sin(ph * PI.toFloat()) * 0.92f,
                        )
                    }
                }
            }
            Goose3DWorkScene.Idle -> Unit
        }
    }

    if (action != null && actionReach > 0f) {
        emitKey = 512 * (1 + Goose3DWorkScene.entries.size + action.ordinal)
        val paper = Color(0xFFFFF4E9)
        val bright = Color(0xFFFFD084)
        val pulse = sin(actionMs * 0.018f) * 1.5f
        fun block(x: Float, y: Float, radius: Float, color: Color, depth: Float = 76f) {
            emitProjected(x, y, depth, radius, color, Color.White, null, actionReach, zBias = 5f)
        }

        when (action) {
            GooseAction.QueuePickup -> {
                val x = 68f - actionReach * 35f
                val y = -24f + actionReach * 65f
                for (col in -1..1) for (row in 0..1) {
                    block(x + col * 8f, y + row * 8f, 5.3f, if (row == 0) bright else paper)
                }
                block(x, y + 4f, 3f, accent, 83f)
            }
            GooseAction.Attachment -> {
                for (row in 0..3) for (col in 0..2) {
                    block(29f + col * 7f, 3f + row * 7f, 4.5f, paper)
                }
                for (row in 0..3) {
                    val offset = (1f - gooseEase(actionMs, 190f, 490f)) * -18f
                    val x = if (row == 0 || row == 3) 42f else 40f
                    block(x, -2f + row * 4f + offset, 2.8f, bright, 84f)
                }
            }
            GooseAction.ReadDiff -> {
                for (side in -1..1 step 2) {
                    val x = side * (44f - actionReach * 9f)
                    val ink = if (side > 0) Color(0xFF86EFAC) else Color(0xFFFCA5A5)
                    for (row in 0..2) for (col in -1..1) {
                        block(x + col * 6f, 14f + row * 7f, 4.5f, if (row == 1) ink else paper)
                    }
                    if (side > 0) block(x, 21f + pulse, 2.5f, Color(0xFF166534), 83f)
                }
            }
            GooseAction.PlanComplete -> {
                val fold = gooseEase(actionMs, 650f, 955f)
                for (row in 0..3) for (col in 0..2) {
                    block(24f + col * 7f, 8f + row * 8f * (1f - fold), 4.4f, paper, 77f + row * fold * 4f)
                }
                for (check in 0..2) {
                    if (actionMs >= 255f + 140f * check) {
                        block(31f + check * 4f, 21f - check * 3f, 3.2f, Color(0xFF34D399), 89f)
                    }
                }
            }
            GooseAction.RetryTimer -> {
                for (tick in 0..7) {
                    val angle = tick * PI.toFloat() / 4f
                    val lit = tick <= 2 + ((actionMs - 320f) / 300f).toInt().coerceIn(0, 3) * 2
                    block(48f + cos(angle) * 13f, 63f + sin(angle) * 13f, 4.3f, if (lit) bright else paper)
                }
                val angle = -PI.toFloat() * 0.5f + ((actionMs - 320f) / 300f).toInt().coerceIn(0, 3) * 0.92f
                block(48f + cos(angle) * 7f, 63f + sin(angle) * 7f, 3.6f, accent, 84f)
            }
        }
    }

    if (projectOnly) {
        projection.noLooseDots()
        projection.record(used, grid)
        return
    }
    val displayed = if (kick != null && flatFrame != null) {
        projection.lift(used, formation, grid, flatFrame, flight)
    } else {
        projection.blendScene(used, sceneBlend, grid, lift = false)
    }
    if (kick != null && flatFrame != null) {
        with(projection) { drawUnpairedDots(grid, flatFrame, 1f - formation, flight, lifting = true) }
    } else {
        projection.noLooseDots()
    }
    if (returnPortal != null) {
        val layer = returnPortal.layer
        val center = returnPortal.viewport.origin + layer.offset
        for (i in 0 until displayed) {
            val point = pool[i]
            val world = center + Offset(point.x - w * .5f, point.y - h * .5f) * layer.scale
            val depth = point.z - if (point.isEye) 7f else 0f
            point.alpha *= returnPortal.opacity(world, point.r * layer.scale, depth)
            val light = returnPortal.light(world, depth) * .30f
            point.col = lerp(point.col, Color(0xFFAFD6F0), light)
            point.hi = lerp(point.hi, Color(0xFFDAEAFF), light)
        }
    }
    if (kick?.chat == true && tipCount > 0 && kickMs in kick.contactMs..<GOOSE_KICK_READ_START_MS) {
        val impact = projection.impactAt(Offset(tipX / tipCount, tipY / tipCount))
        drawGoosePawSlap(impact, minDim, (kickMs - kick.contactMs) / (GOOSE_KICK_READ_START_MS - kick.contactMs))
    }
    drawSortedSpheres(pool, displayed, gazeX, gazeY, modelScale, pawMemory)
    projection.record(displayed, grid)

    if (kick != null && !kick.chat && tipCount > 0 && kickMs - kick.contactMs in 0f..274f) {
        val elapsed = kickMs - kick.contactMs
        val origin = projection.impactAt(Offset(tipX / tipCount, tipY / tipCount))
        for (ring in 0..1) {
            val p = ((elapsed - ring * 37f) / 235f).coerceIn(0f, 1f)
            if (p <= 0f && ring > 0) continue
            val opacity = (1f - p) * if (ring == 0) 0.86f else 0.54f
            val radius = minDim * (0.075f + gooseEase(p, 0f, 1f) * 0.53f)
            drawCircle(
                color = (if (ring == 0) Color(0xFFFFEDCB) else accent).copy(alpha = opacity),
                radius = radius,
                center = origin,
                style = RIM_STROKE_CACHE[if (ring == 0) 4 else 2],
            )
        }
    }

    if (expandProgress > 0.45f && activeEgg == GooseEasterEgg.FaceScanner) {
        val sy = h * 0.08f + ((sin(timeSec * 4.2f) + 1f) * 0.5f) * (h * 0.84f)
        drawLine(accent.copy(alpha = 0.35f), Offset(w * 0.04f, sy), Offset(w * 0.96f, sy), strokeWidth = minDim * 0.055f)
        drawLine(accent, Offset(w * 0.04f, sy), Offset(w * 0.96f, sy), strokeWidth = minDim * 0.020f)
    }

    if (expandProgress > 0.45f && activeEgg == GooseEasterEgg.GlassSmoosh) {
        val fr = minDim * (0.30f + sin(timeSec * 3.2f) * 0.06f)
        drawCircle(
            brush =
                Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.40f),
                    1f to Color.Transparent,
                    center = Offset(cx, cy + minDim * 0.06f),
                    radius = fr,
                ),
            radius = fr,
            center = Offset(cx, cy + minDim * 0.06f),
        )
    }

    if (expandProgress > 0.45f && activeEgg == GooseEasterEgg.GoldenLegend) {
        for (i in 0 until 8) {
            val a = timeSec * 3.2f + i * (PI.toFloat() / 4f)
            val rad = minDim * (0.28f + ((timeSec * 0.5f + i * 0.13f) % 0.20f))
            drawCircle(
                color = if (i % 2 == 0) Color(0xFFFDE047) else Color.White,
                radius = minDim * 0.022f,
                center = Offset(cx + cos(a) * rad, cy + sin(a) * rad),
            )
        }
    }

    val printAge = knock.printAgeSec
    if (printAge != null) {
        val fx = cx + (if (knock.printSide > 0) minDim * 0.14f else -minDim * 0.14f)
        val fy = cy + minDim * 0.08f
        val fade = (1f - printAge / 1.05f).coerceIn(0f, 1f)
        if (printAge < 0.56f) {
            val p = printAge / 0.56f
            val ease = 1f - (1f - p).pow(3)
            drawCircle(
                color = Color.White.copy(alpha = (1f - p) * 0.90f),
                radius = minDim * (0.08f + ease * 0.46f),
                center = Offset(fx, fy),
                style = Stroke(width = (3.4f * (1f - p) + 0.8f) * density),
            )
            drawCircle(
                color = accent.copy(alpha = (1f - p) * 0.65f),
                radius = minDim * (0.04f + ease * 0.32f),
                center = Offset(fx, fy),
                style = Stroke(width = 1.8f * density),
            )
        }
        val printCol = Color(0xFFFF9F5A).copy(alpha = fade * 0.48f)
        val deg = if (knock.printSide > 0) -8f else 8f
        rotate(deg, pivot = Offset(fx, fy)) {
            drawOval(
                color = printCol,
                topLeft = Offset(fx - minDim * 0.10f, fy + minDim * 0.01f),
                size = Size(minDim * 0.20f, minDim * 0.13f),
            )
            for (tOff in TOE_OFFSETS) {
                drawOval(
                    color = printCol,
                    topLeft = Offset(fx + tOff.x * minDim - minDim * 0.04f, fy + tOff.y * minDim - minDim * 0.065f),
                    size = Size(minDim * 0.08f, minDim * 0.13f),
                )
            }
        }
    }
}

private fun DrawScope.drawGoosePawSlap(center: Offset, unit: Float, progress: Float) {
    val spread = gooseEase(progress, 0f, .86f)
    val fade = (1f - progress) * (1f - progress)
    val rx = unit * (.29f + .39f * spread)
    val ry = rx * .83f
    val warm = Color(0xFFFFDBA7)
    drawArc(warm.copy(alpha = .73f * fade), 188f, 142f, false,
        center - Offset(rx, ry), Size(rx * 2f, ry * 2f), style = RIM_STROKE_CACHE[8])
    drawArc(Color(0xFFFF9453).copy(alpha = .54f * fade), 12f, 136f, false,
        center - Offset(rx * .93f, ry * .93f), Size(rx * 1.86f, ry * 1.86f), style = RIM_STROKE_CACHE[5])
    for (i in 0 until 8) {
        val angle = i * (PI.toFloat() / 4f) + .27f
        val direction = Offset(cos(angle), sin(angle) * .83f)
        val start = center + direction * (rx * (1f + .08f * (i % 3)))
        drawLine(warm.copy(alpha = fade * .56f), start, start + direction * (unit * (.045f + .07f * spread)),
            strokeWidth = unit * .012f, cap = StrokeCap.Round)
    }
}

private fun sortSpheresInPlace(
    pool: ArrayList<ProjectedSphere>,
    low: Int,
    high: Int,
) {
    if (high - low <= 16) {
        for (i in low + 1..high) {
            val key = pool[i]
            val keyZ = key.z
            var j = i - 1
            while (j >= low && pool[j].z > keyZ) {
                pool[j + 1] = pool[j]
                j--
            }
            pool[j + 1] = key
        }
        return
    }
    val pivot = pool[(low + high) ushr 1].z
    var i = low
    var j = high
    while (i <= j) {
        while (pool[i].z < pivot) i++
        while (pool[j].z > pivot) j--
        if (i <= j) {
            val tmp = pool[i]
            pool[i] = pool[j]
            pool[j] = tmp
            i++
            j--
        }
    }
    if (low < j) sortSpheresInPlace(pool, low, j)
    if (i < high) sortSpheresInPlace(pool, i, high)
}

internal fun DrawScope.drawSortedSpheres(
    pool: ArrayList<ProjectedSphere>,
    used: Int,
    gazeX: Float,
    gazeY: Float,
    modelScale: Float,
    pawMemory: ImageBitmap? = null,
) {
    if (used > 1) sortSpheresInPlace(pool, 0, used - 1)
    for (i in 0 until used) {
        val p = pool[i]
        val r = p.r
        if (r <= 0.3f || p.alpha <= 0.01f) continue
        if (p.flat >= 0.98f) {
            drawCircle(p.col.copy(alpha = p.alpha), r, Offset(p.x, p.y))
            continue
        }
        if (p.plush > 0.01f && !p.isEye) {
            val half = r * (1f - p.plush * 0.09f)
            val corner = CornerRadius(half * (1f - p.plush * 0.28f))
            val tile = Size(half * 2f, half * 2f)
            if (r > 3f) {
                drawRoundRect(
                    Color(0xFF201423).copy(alpha = 0.28f * p.alpha * (1f - p.flat)),
                    Offset(p.x - half + r * 0.16f, p.y - half + r * 0.23f), tile, corner,
                )
            }
            drawRoundRect(p.col.copy(alpha = p.alpha), Offset(p.x - half, p.y - half), tile, corner)
            if (r > 2.5f) {
                drawRoundRect(
                    p.hi.copy(alpha = 0.56f * p.alpha * (1f - p.flat)),
                    Offset(p.x - half * 0.60f, p.y - half * 0.66f),
                    Size(half * 0.96f, half * 0.35f), CornerRadius(half * 0.18f),
                )
            }
            if (pawMemory != null) drawGoosePawMemory(p, pawMemory)
            continue
        }
        if (r > 3.2f && p.flat < 0.9f) {
            drawCircle(
                color = Color.Black.copy(alpha = 0.28f * p.alpha),
                radius = r * 1.04f,
                center = Offset(p.x + r * 0.18f, p.y + r * 0.24f),
            )
        }
        drawCircle(
            color = p.col.copy(alpha = p.alpha),
            radius = r,
            center = Offset(p.x, p.y),
        )
        if (r > 2.8f && p.rim != null && p.flat < 0.76f) {
            val strokeIdx = (((max(0.8f, r * 0.14f) - 0.8f) / 0.35f).toInt()).coerceIn(0, RIM_STROKE_CACHE.lastIndex)
            drawCircle(
                color = p.rim!!.copy(alpha = 0.28f * p.alpha),
                radius = r * 0.92f,
                center = Offset(p.x, p.y),
                style = RIM_STROKE_CACHE[strokeIdx],
            )
        }
        if (r > 1.7f && p.flat < 0.82f) {
            val hOffX = if (p.isEye) -r * 0.24f + gazeX * 1.4f * modelScale else -r * 0.30f
            val hOffY = if (p.isEye) -r * 0.24f + gazeY * 1.2f * modelScale else -r * 0.30f
            drawCircle(
                color = p.hi.copy(alpha = (if (p.isEye) 0.96f else 0.76f) * p.alpha),
                radius = r * (if (p.isEye) 0.36f else 0.38f),
                center = Offset(p.x + hOffX, p.y + hOffY),
            )
            if (p.isEye && p.isAskEye) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.92f * p.alpha),
                    radius = r * 0.18f,
                    center = Offset(p.x + r * 0.25f, p.y + r * 0.25f),
                )
            }
            if (p.isEye && p.isThinkEye) {
                drawRect(
                    color = Color(0xFFEDF1F8).copy(alpha = p.alpha),
                    topLeft = Offset(p.x - r, p.y - r * 1.05f),
                    size = Size(r * 2f, r * 0.55f),
                )
            }
        }
    }
}

internal fun computeThanosTipPosition(
    deckWidth: Float,
    deckHeight: Float,
    squareBounds: Rect,
    density: Float,
    elapsedSec: Float,
): Offset {
    val snap = sampleThanosSnap(elapsedSec)
    val sqCX = if (squareBounds.width > 1f) squareBounds.center.x else deckWidth * 0.5f
    val sqCY = if (squareBounds.height > 1f) squareBounds.top + squareBounds.height * 0.52f else deckHeight * 0.16f
    val sqSize = if (squareBounds.width > 1f) squareBounds.width else deckWidth * 0.22f
    val padIn = 3f * density
    val innerS = max(1f, sqSize - padIn * 2f)
    val targetCY = (sqCY + min(deckHeight * 0.28f, sqSize * 2.15f)).coerceAtMost(deckHeight * 0.56f)
    val gooseCY = sqCY + (targetCY - sqCY) * snap.flyEase
    val baseScale = innerS / 236f
    val targetScale = (min(deckWidth * 0.46f, deckHeight * 0.46f) / 236f).coerceIn(baseScale * 1.6f, baseScale * 2.65f)
    val modelScale = baseScale + (targetScale - baseScale) * snap.flyEase
    val rotY = -0.22f + sin(elapsedSec * 1.8f) * 0.06f
    val rotX = -0.06f
    val rotZ = snap.handRaise * -0.07f
    val bodyBob = sin(elapsedSec * 3.0f) * 3f
    val cosY = cos(rotY)
    val sinY = sin(rotY)
    val cosX = cos(rotX)
    val sinX = sin(rotX)
    val cosZ = cos(rotZ)
    val sinZ = sin(rotZ)
    val hr = snap.handRaise
    val x = 58f * hr - 2f
    val y = -26f * hr + bodyBob - 15f
    val z = 98f * hr + 18f
    val x1 = x * cosY + z * sinY
    val z1 = -x * sinY + z * cosY
    val y2 = y * cosX - z1 * sinX
    val z2 = y * sinX + z1 * cosX
    val x3 = x1 * cosZ - y2 * sinZ
    val y3 = x1 * sinZ + y2 * cosZ
    val k = (330f / max(78f, 330f - z2)) * modelScale
    return Offset(sqCX + x3 * k, gooseCY + y3 * k)
}

internal fun DrawScope.drawThanosSnapOverlay(
    sceneElapsedSec: Float,
    squareBounds: Rect,
    assemblyPlan: List<ThanosAssemblyPixel>,
    accent: Color,
    pool: ArrayList<ProjectedSphere>,
    seed: GooseSnapSeed? = null,
    drawBackdrop: Boolean = true,
) {
    val elapsedSec = gooseSnapTime(sceneElapsedSec)
    val snap = sampleThanosSnap(elapsedSec)
    val w = size.width
    val h = size.height
    if (w <= 1f || h <= 1f) return

    val sqBounds =
        if (squareBounds.width > 1f && squareBounds.height > 1f) {
            squareBounds
        } else {
            val s = 78f * density
            Rect(Offset((w - s) * 0.5f, 10f * density), Size(s, s))
        }
    val padIn = 3f * density
    val sqSize = sqBounds.width
    val innerS = max(1f, sqSize - padIn * 2f)
    val sqCX = sqBounds.center.x
    val sqCY = sqBounds.top + sqBounds.height * 0.52f
    val targetCY = (sqCY + min(h * 0.28f, sqSize * 2.15f)).coerceAtMost(h * 0.56f)
    val squareCenter = Offset(sqCX, sqCY)
    val portal = if (sceneElapsedSec < GOOSE_SNAP_PORTAL_CLOSE_SEC) {
        gooseSnapPortalPose(sceneElapsedSec, squareCenter, Offset(sqCX, targetCY), w)
    } else null
    val gooseCX = portal?.goose?.x ?: sqCX
    val gooseCY = portal?.goose?.y ?: targetCY
    val baseScale = innerS / 236f
    val targetScale = (min(w * 0.46f, h * 0.46f) / 236f).coerceIn(baseScale * 1.6f, baseScale * 2.65f)
    val modelScale = (baseScale + (targetScale - baseScale) * (portal?.growth ?: 1f)) * (portal?.scale ?: 1f)

    val dim = max(snap.dimAlpha, if (portal != null) max(portal.sourceOpen, portal.destinationOpen) * .39f else 0f)
    if (drawBackdrop && dim > 0.01f) {
        drawRect(color = Color(0xFF06070B).copy(alpha = dim))
    }

    if (portal != null) {
        drawGoosePortal(squareCenter, sqSize * .61f, portal.sourceOpen, sceneElapsedSec, -12f)
        drawGoosePortal(portal.door, sqSize * 1.02f, portal.destinationOpen, sceneElapsedSec + .33f, -23f)
    }

    if (snap.dustWave < 0.88f && elapsedSec > .12f) {
        val auraA = ((1f - snap.dustWave / 0.88f).coerceIn(0f, 1f)) * 0.44f
        val auraR = 136f * modelScale
        drawCircle(
            brush =
                Brush.radialGradient(
                    0f to Color(0xFFFBBF24).copy(alpha = auraA),
                    0.55f to Color(0xFFA855F7).copy(alpha = auraA * 0.34f),
                    1f to Color.Transparent,
                    center = Offset(gooseCX, gooseCY),
                    radius = auraR,
                ),
            radius = auraR,
            center = Offset(gooseCX, gooseCY),
        )
    }

    val rotY = -0.22f + sin(elapsedSec * 1.8f) * 0.06f + (portal?.yaw ?: 0f)
    val rotX = -0.06f
    val rotZ = snap.handRaise * -0.07f + (portal?.roll ?: 0f)
    val bodyBob = sin(elapsedSec * 3.0f) * 3f
    val cosY = cos(rotY)
    val sinY = sin(rotY)
    val cosX = cos(rotX)
    val sinX = sin(rotX)
    val cosZ = cos(rotZ)
    val sinZ = sin(rotZ)

    var projX = 0f
    var projY = 0f
    var projZ = 0f
    var projK = 0f

    fun projectIntoScratch(
        x: Float,
        y: Float,
        z: Float,
    ) {
        val x1 = x * cosY + z * sinY
        val z1 = -x * sinY + z * cosY
        val y2 = y * cosX - z1 * sinX
        val z2 = y * sinX + z1 * cosX
        val x3 = x1 * cosZ - y2 * sinZ
        val y3 = x1 * sinZ + y2 * cosZ
        val k = (330f / max(78f, 330f - z2)) * modelScale
        projX = gooseCX + x3 * k
        projY = gooseCY + y3 * k
        projZ = z2
        projK = k
    }

    var used = 0
    var extraKey = FACE_KEY
    fun pushSphere(
        x: Float,
        y: Float,
        z: Float,
        r: Float,
        col: Color,
        hi: Color,
        rim: Color?,
        alpha: Float,
        zBias: Float = 0f,
        isEye: Boolean = false,
    ) {
        projectIntoScratch(x, y, z)
        if (used >= pool.size) pool.add(ProjectedSphere())
        val item = pool[used++]
        item.x = projX
        item.y = projY
        item.z = projZ + zBias
        item.r = r * projK
        item.col = col
        item.hi = hi
        item.rim = rim
        item.alpha = alpha
        item.isEye = isEye
        item.isThinkEye = false
        item.isAskEye = false
        item.key = extraKey++
        item.plush = if (isEye) 0f else 1f
        item.flat = 0f
    }

    val voxels = Goose3DModel.voxels
    val wingAlpha = 1f - gooseEase(snap.handRaise, .12f, .43f)
    for (idx in voxels.indices) {
        val v = voxels[idx]
        val replacesWing = v.part == Goose3DPart.WingR
        if (replacesWing && wingAlpha <= .01f) continue
        var dissolveAlpha = if (replacesWing) wingAlpha else 1f
        var dissolveScale = 1f
        if (snap.dustWave > 0f) {
            val thresh = voxelDissolveThreshold(v, idx)
            val local = (snap.dustWave - thresh) / 0.16f
            if (local >= 1f) continue
            if (local > 0f) {
                dissolveAlpha *= 1f - local
                dissolveScale = 1f - local * 0.48f
            }
        }

        var x = v.x3
        var y = v.y3 + bodyBob
        var z = v.z3
        if (v.part == Goose3DPart.WingR && snap.handRaise > 0.01f) {
            val hr = snap.handRaise
            x += hr * 18f
            y -= hr * 58f
            z += hr * 74f
        }
        val useGoldWing = v.part == Goose3DPart.WingR && snap.handRaise > 0.25f
        val col: Color
        val hi: Color
        if (useGoldWing) {
            col = Color(0xFFFBBF24)
            hi = Color(0xFFFFFBEB)
        } else {
            when (v.role) {
                Goose3DColorRole.White -> {
                    col = plushWhite
                    hi = Color.White
                }
                Goose3DColorRole.Wing -> {
                    col = plushWing
                    hi = Color.White
                }
                Goose3DColorRole.Crown -> {
                    col = Color(0xFFFBBF24)
                    hi = Color(0xFFFFF9C4)
                }
                Goose3DColorRole.CrownTip -> {
                    col = Color(0xFFFDE047)
                    hi = Color.White
                }
                Goose3DColorRole.Beak -> {
                    col = Color(0xFFFF7E29)
                    hi = Color(0xFFFFD8A8)
                }
                Goose3DColorRole.FootTip -> {
                    col = Color(0xFFFF6A1A)
                    hi = Color(0xFFFFE3C2)
                }
                Goose3DColorRole.Web -> {
                    col = Color(0xFFE86518)
                    hi = Color(0xFFFFB980)
                }
                Goose3DColorRole.Gold -> {
                    col = Color(0xFFFBBF24)
                    hi = Color(0xFFFFFBEB)
                }
            }
        }
        projectIntoScratch(x, y, z)
        val depthAlpha = ((projZ + 90f) / 125f).coerceIn(0.55f, 1f)
        if (used >= pool.size) pool.add(ProjectedSphere())
        val item = pool[used++]
        item.x = projX
        item.y = projY
        item.z = projZ
        item.r = v.r3 * dissolveScale * projK
        item.col = col
        item.hi = hi
        item.rim = if (snap.handRaise > 0.2f) Color(0xFFFBBF24) else accent
        item.alpha = depthAlpha * dissolveAlpha
        item.isEye = false
        item.isThinkEye = false
        item.isAskEye = false
        item.key = idx
        item.plush = 1f
        item.flat = 0f
    }

    val eyesAlpha = (1f - snap.dustWave * 2.2f).coerceIn(0f, 1f)
    if (eyesAlpha > 0.03f) {
        for (cheek in EYE_PAIR_13) {
            pushSphere(cheek * 1.92f, -15f + bodyBob, 43f, 5.2f, plushCheek, Color(0xFFFFE4E6), null, eyesAlpha * 0.84f)
        }
        for (exOff in EYE_PAIR_13) {
            pushSphere(
                x = exOff,
                y = -29f + bodyBob,
                z = 45f,
                r = 7.2f,
                col = Color(0xFF0A0C12),
                hi = Color.White,
                rim = null,
                alpha = eyesAlpha,
                zBias = 7f,
                isEye = true,
            )
        }
    }

    var tipX = gooseCX + 46f * modelScale
    var tipY = gooseCY - 22f * modelScale
    if (snap.handRaise > 0.12f && snap.dustWave < 0.40f) {
        val hr = snap.handRaise
        val snapFade = (1f - snap.dustWave / 0.40f).coerceIn(0f, 1f)
        val hbx = 58f * hr
        val hby = -26f * hr + bodyBob
        val hbz = 98f * hr
        val tPress = snap.pinch
        val snapWhip = snap.snapWhip

        for (ps in THANOS_PALM_SPECS) {
            val c =
                when (ps[4].toInt()) {
                    0 -> Color(0xFFD97706)
                    1 -> Color(0xFFF59E0B)
                    else -> Color(0xFFFBBF24)
                }
            pushSphere(hbx + ps[0], hby + ps[1], hbz + ps[2], ps[3] * hr, c, Color(0xFFFFFBEB), Color(0xFFFDE047), snapFade, zBias = 18f)
        }

        val gemDock = ((hr - 0.30f) / 0.65f).coerceIn(0f, 1f)
        for (i in THANOS_STONE_POS.indices) {
            val orbitAng = elapsedSec * 5.8f + (i * PI.toFloat() * 2f) / 6f
            val spread = (1f - gemDock) * 32f
            val sp = THANOS_STONE_POS[i]
            pushSphere(
                x = hbx + sp[0] + cos(orbitAng) * spread,
                y = hby + sp[1] + sin(orbitAng) * spread * 0.7f,
                z = hbz + sp[2] + (1f - gemDock) * 14f,
                r = (3.8f + if (snap.snapped) 0.6f else 0f) * hr,
                col = THANOS_STONE_COLS[i],
                hi = Color.White,
                rim = THANOS_STONE_COLS[i],
                alpha = snapFade,
                zBias = 25f,
            )
        }

        pushSphere(hbx - 16f + tPress * 5f - snapWhip * 6f, hby + 5f - tPress * 4f - snapWhip * 6f, hbz + 9f, 6.2f * hr, Color(0xFFFDE047), Color.White, Color(0xFFF59E0B), snapFade, zBias = 22f)
        pushSphere(hbx - 18f + tPress * 12f - snapWhip * 12f, hby - 6f - tPress * 5f - snapWhip * 12f, hbz + 13f, 5.8f * hr, Color(0xFFFDE047), Color.White, Color(0xFFF59E0B), snapFade, zBias = 22f)
        pushSphere(hbx - 14f + tPress * 15f - snapWhip * 15f, hby - 15f - tPress * 2f - snapWhip * 16f, hbz + 16f, 6.0f * hr, Color(0xFFFDE047), Color.White, Color(0xFFF59E0B), snapFade, zBias = 22f)

        pushSphere(hbx + 3f - tPress * 1f, hby - 9f + snapWhip * 6f, hbz + 8f, 5.8f * hr, Color(0xFFFBBF24), Color.White, Color(0xFFFDE047), snapFade, zBias = 23f)
        pushSphere(hbx + 4f - tPress * 4f - snapWhip * 5f, hby - 18f + tPress * 2f + snapWhip * 18f, hbz + 13f, 5.5f * hr, Color(0xFFFBBF24), Color.White, Color(0xFFFDE047), snapFade, zBias = 23f)
        pushSphere(hbx + 1f - tPress * 4f - snapWhip * 9f, hby - 24f + tPress * 8f + snapWhip * 30f, hbz + 17f, 5.8f * hr, Color(0xFFFBBF24), Color.White, Color(0xFFFDE047), snapFade, zBias = 23f)

        for (i in THANOS_INDEX_JOINTS.indices) {
            val ij = THANOS_INDEX_JOINTS[i]
            val yWhip = if (i == 2) -snapWhip * 4f else 0f
            pushSphere(hbx + ij[0], hby + ij[1] + yWhip, hbz + ij[2], ij[3] * hr, Color(0xFFF59E0B), Color(0xFFFFFBEB), Color(0xFFFBBF24), snapFade, zBias = 16f)
        }

        for (cj in THANOS_CURLED_JOINTS) {
            pushSphere(hbx + cj[0], hby + cj[1], hbz + cj[2], cj[3] * hr, Color(0xFFD97706), Color(0xFFFEF08A), Color(0xFFF59E0B), snapFade, zBias = 15f)
        }

        projectIntoScratch(hbx - 2f, hby - 15f, hbz + 18f)
        tipX = projX
        tipY = projY
    }

    if (seed != null && portal != null && sceneElapsedSec < GOOSE_SNAP_PORTAL_TRANSFER_SEC) {
        val t = gooseEase(sceneElapsedSec, .19f, GOOSE_SNAP_PORTAL_TRANSFER_SEC)
        val dx = sqBounds.left + padIn
        val dy = sqBounds.top + padIn
        val targetCount = used
        for (i in 0 until targetCount) {
            val p = pool[i]
            val previous = seed.point(p.key)
            if (previous == null) {
                p.alpha *= t
            } else {
                val previousX = gooseCX + (previous.x + dx - sqCX) * portal.scale
                val previousY = gooseCY + (previous.y + dy - sqCY) * portal.scale
                p.x += (previousX - p.x) * (1f - t)
                p.y += (previousY - p.y) * (1f - t)
                p.z += (previous.z - p.z) * (1f - t)
                p.r += (previous.r * portal.scale - p.r) * (1f - t)
                p.col = blendGooseColor(previous.col, p.col, t)
                p.hi = blendGooseColor(previous.hi, p.hi, t)
                p.alpha += (previous.alpha - p.alpha) * (1f - t)
            }
        }
        for (previous in seed.points) {
            if (previous.key < extraKey) continue
            if (used == pool.size) pool.add(ProjectedSphere())
            val extra = pool[used++]
            extra.copyFrom(previous)
            extra.x = gooseCX + (extra.x + dx - sqCX) * portal.scale
            extra.y = gooseCY + (extra.y + dy - sqCY) * portal.scale
            extra.r *= portal.scale
            extra.alpha *= 1f - t
        }
    }

    if (portal != null && portal.illumination < 1f) {
        for (i in 0 until used) {
            val point = pool[i]
            point.col = lerp(goosePortalShadow, point.col, portal.illumination)
            point.hi = lerp(goosePortalShadow, point.hi, portal.illumination)
            point.rim = point.rim?.let { lerp(goosePortalShadow, it, portal.illumination) }
            point.alpha *= portal.visibility
        }
    }
    drawSortedSpheres(pool, used, 0f, 0f, modelScale)

    if (portal != null && sceneElapsedSec in GOOSE_SNAP_PORTAL_TRANSFER_SEC..0.97f) {
        val mask = 1f - gooseEase(sceneElapsedSec, .77f, .97f)
        drawGoosePortal(portal.door, sqSize * 1.02f, portal.destinationOpen * mask, sceneElapsedSec + .33f, -23f, front = true)
    }

    if (snap.handRaise > 0.30f && snap.dustWave < 0.36f) {
        val flare =
            if (snap.snapped) {
                (1f - snap.dustWave / 0.32f).coerceIn(0f, 1f) * 1.75f
            } else {
                snap.pinch * 0.98f
            }
        if (flare > 0.05f) {
            val len = 28f * density * flare
            drawCircle(
                brush =
                    Brush.radialGradient(
                        0f to Color(0xFAFFFFFF),
                        0.38f to Color(0xE0FDE047),
                        1f to Color.Transparent,
                        center = Offset(tipX, tipY),
                        radius = len,
                    ),
                radius = len,
                center = Offset(tipX, tipY),
            )
            if (snap.snapped) {
                val rayA = (1f - snap.dustWave / 0.30f).coerceIn(0f, 1f)
                for (ri in THANOS_RAY_ANGLES.indices) {
                    val ang = THANOS_RAY_ANGLES[ri]
                    val r0 = (14f + (1f - rayA) * 14f) * density
                    val r1 = r0 + ((if (ri % 2 == 0) 30f else 21f) * rayA + 8f) * density
                    drawLine(
                        color = Color(0xFFFFFBEB).copy(alpha = rayA),
                        start = Offset(tipX + cos(ang) * r0, tipY + sin(ang) * r0),
                        end = Offset(tipX + cos(ang) * r1, tipY + sin(ang) * r1),
                        strokeWidth = (if (ri % 2 == 0) 3.4f else 2.2f) * density,
                        cap = StrokeCap.Round,
                    )
                }
                val arcR = 23f * density
                drawArc(
                    color = Color(0xFFFDE047).copy(alpha = rayA),
                    startAngle = -100f,
                    sweepAngle = 122f,
                    useCenter = false,
                    topLeft = Offset(tipX - 6f * density - arcR, tipY + 12f * density - arcR),
                    size = Size(arcR * 2f, arcR * 2f),
                    style = Stroke(width = 3.0f * density * rayA, cap = StrokeCap.Round),
                )
            }
            val starAlpha = flare.coerceIn(0f, 1f)
            rotate(degrees = (elapsedSec * 135f) % 360f, pivot = Offset(tipX, tipY)) {
                val starW = len * 2.5f
                val starH = max(1.4f * density, 5.2f * density * starAlpha)
                drawOval(
                    color = Color(0xFFFFFBEB).copy(alpha = starAlpha),
                    topLeft = Offset(tipX - starW * 0.5f, tipY - starH * 0.5f),
                    size = Size(starW, starH),
                )
                drawOval(
                    color = Color(0xFFFFFBEB).copy(alpha = starAlpha),
                    topLeft = Offset(tipX - starH * 0.5f, tipY - starW * 0.5f),
                    size = Size(starH, starW),
                )
            }
        }
    }

    if (snap.snapped) {
        val shockAge = elapsedSec - THANOS_SNAP_MOMENT_SEC
        if (shockAge in 0f..0.74f) {
            val p1 = shockAge / 0.74f
            val e1 = 1f - (1f - p1).pow(3)
            drawCircle(
                color = Color(0xFFFDE047).copy(alpha = (1f - p1) * 0.92f),
                radius = (12f + e1 * 185f) * density,
                center = Offset(tipX, tipY),
                style = Stroke(width = (3.4f * (1f - p1) + 0.8f) * density),
            )
        }
        if (shockAge in 0f..0.60f) {
            val p2 = shockAge / 0.60f
            val e2 = 1f - (1f - p2).pow(3)
            drawCircle(
                color = Color(0xFFA855F7).copy(alpha = (1f - p2) * 0.75f),
                radius = (8f + e2 * 125f) * density,
                center = Offset(tipX, tipY),
                style = Stroke(width = (2.6f * (1f - p2) + 0.7f) * density),
            )
        }
    }

    if (elapsedSec > 0.80f) {
        for (idx in voxels.indices) {
            val v = voxels[idx]
            val thresh = voxelDissolveThreshold(v, idx)
            val vLaunch = 0.80f + thresh * 0.98f
            val age = elapsedSec - vLaunch
            if (age <= 0f) continue
            projectIntoScratch(v.x3, v.y3 + bodyBob, v.z3)
            val sx0 = projX
            val sy0 = projY
            for (k in 0..1) {
                val hVal = ((idx * 41 + k * 73) % 100) / 100f
                val maxLife = 0.74f + hVal * 0.58f
                if (age >= maxLife) continue
                val p = age / maxLife
                val ang = -0.45f + (hVal - 0.5f) * 1.1f
                val spd = (44f + hVal * 88f) * density
                val dx = (cos(ang) * spd + 24f * density) * age + sin(age * 7f + idx) * 7f * density
                val dy = (sin(ang) * spd - (32f + hVal * 34f) * density) * age
                val r = max(1.1f * density, (2.2f + hVal * 2.1f) * density * (1f - p * 0.65f))
                val alpha = (1f - p).pow(1.25f) * 0.90f
                drawCircle(
                    color = THANOS_WIND_COLORS[(idx + k) % THANOS_WIND_COLORS.size].copy(alpha = alpha),
                    radius = r,
                    center = Offset(sx0 + dx, sy0 + dy),
                )
            }
        }
    }

    val cell = innerS / GooseKingFrames.SIZE
    val ox = sqBounds.left + padIn
    val oy = sqBounds.top + padIn
    val sparkStroke = RIM_STROKE_CACHE[1]

    for (pixel in assemblyPlan) {
        if (pixel.isInFlight(elapsedSec)) {
            val u = pixel.flightFraction(elapsedSec)
            val ease = if (u < 0.5f) 2f * u * u else 1f - (-2f * u + 2f).pow(2) * 0.5f
            projectIntoScratch(pixel.fromX3, pixel.fromY3 + bodyBob, pixel.fromZ3)
            val sx = projX
            val sy = projY
            val tx = ox + (pixel.gx + 0.5f) * cell
            val ty = oy + (pixel.gy + 0.5f) * cell
            val midX = (sx + tx) * 0.5f + pixel.swirlSign * pixel.swirlMag * density
            val midY = (sy + ty) * 0.5f - (14f + pixel.swirlMag * 0.35f) * density
            val inv = 1f - ease
            val px = inv * inv * sx + 2f * inv * ease * midX + ease * ease * tx
            val py = inv * inv * sy + 2f * inv * ease * midY + ease * ease * ty
            val moteCol = lerp(THANOS_MOTE_COLORS[pixel.moteColorIdx], Color(0xFFFFFBEB), ease * 0.45f)
            val rad = (1.6f + (1f - ease) * 1.9f) * density
            drawCircle(
                color = moteCol.copy(alpha = 0.28f),
                radius = rad * 2.1f,
                center = Offset(px, py),
            )
            drawCircle(
                color = moteCol.copy(alpha = 0.96f),
                radius = rad,
                center = Offset(px, py),
            )
        } else if (pixel.isLanded(elapsedSec)) {
            val sparkAge = elapsedSec - pixel.landSec
            if (sparkAge in 0f..0.22f) {
                val sp = sparkAge / 0.22f
                val tx = ox + (pixel.gx + 0.5f) * cell
                val ty = oy + (pixel.gy + 0.5f) * cell
                drawCircle(
                    color = Color(0xFFFDE047).copy(alpha = (1f - sp) * 0.90f),
                    radius = cell * (0.45f + sp * 1.25f),
                    center = Offset(tx, ty),
                    style = sparkStroke,
                )
            }
        }
    }

    if (snap.flashAlpha > 0.01f) {
        drawRect(color = Color(0xFFFFF7D6).copy(alpha = snap.flashAlpha))
    }
}
