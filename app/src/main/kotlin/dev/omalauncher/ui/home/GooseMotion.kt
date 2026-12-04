package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

internal enum class GooseAction(val durationMs: Long) {
    QueuePickup(1_100L),
    Attachment(1_050L),
    ReadDiff(1_300L),
    PlanComplete(1_150L),
    RetryTimer(1_650L),
}

internal const val GOOSE_LIFT_MS = 820L
internal const val GOOSE_LIFT_FLAT_MS = 155f
internal const val GOOSE_FOLD_MS = 540L
internal const val GOOSE_FOLD_FLAT_MS = 178f
internal const val GOOSE_FLAT_RETURN_MS = 260f
internal const val GOOSE_KICK_CONTACT_MS = 484f

internal data class GooseFlatFlight(
    val x: Float,
    val y: Float,
    val angle: Float,
    val stretch: Float,
    val yaw: Float,
) {
    private val sinAngle = sin(angle)
    private val cosAngle = cos(angle)
    private val sinYaw = sin(yaw)
    private val cosYaw = cos(yaw)

    fun project(column: Float, row: Float): Offset {
        val dx = column * cosYaw
        val dy = row * stretch
        val depth = 1f + dx * sinYaw / 35f
        return Offset(x + (dx * cosAngle - dy * sinAngle) * depth, y + (dx * sinAngle + dy * cosAngle) * depth)
    }

    fun dotScale(column: Float) = 1f + column * cosYaw * sinYaw / 35f
}

internal fun gooseFlatFlight(
    to3d: Boolean,
    ms: Float,
    from: GooseFlatFlight? = null,
    velocity: Offset = Offset.Zero,
    chat: Boolean = false,
): GooseFlatFlight {
    fun sample(elapsed: Float): GooseFlatFlight =
        if (chat) chatFlatPose(to3d, elapsed) else sampleFlatFlight(to3d, elapsed)
    if (from == null) return sample(ms)
    val duration = if (to3d) {
        if (chat) GOOSE_CHAT_LIFT_FLAT_MS else GOOSE_LIFT_FLAT_MS
    } else GOOSE_FLAT_RETURN_MS
    val target = if (to3d) sample(maxOf(ms, duration)) else groundedFlight
    if (ms >= duration) return target

    val keep = 1f - gooseEase(ms, 0f, duration)
    val tail = 1f - ms / duration
    val carry = ms * tail * tail
    return GooseFlatFlight(
        target.x + (from.x - target.x) * keep + velocity.x * carry,
        target.y + (from.y - target.y) * keep + velocity.y * carry,
        target.angle + (from.angle - target.angle) * keep,
        target.stretch + (from.stretch - target.stretch) * keep,
        target.yaw + (from.yaw - target.yaw) * keep,
    )
}

private val groundedFlight = GooseFlatFlight(0f, 0f, 0f, 1f, 0f)

private fun chatFlatPose(to3d: Boolean, ms: Float): GooseFlatFlight {
    val p = if (to3d) gooseChatPhase(ms) else ms / GOOSE_CHAT_FOLD_MS
    val bank = if (to3d) {
        gooseEase(p, .061f, .18f) * (1f - gooseEase(p, .19f, .43f))
    } else {
        gooseEase(p, .37f, .64f) * (1f - gooseEase(p, .67f, .98f))
    }
    val crouch = if (to3d) gooseEase(p, 0f, .075f) * (1f - gooseEase(p, .079f, .194f)) else 0f
    return GooseFlatFlight(0f, crouch * 1.5f, bank * if (to3d) -.24f else .31f,
        1f + .12f * bank - .13f * crouch, .58f * bank)
}

private fun sampleFlatFlight(to3d: Boolean, ms: Float): GooseFlatFlight =
    if (to3d) {
        val out = gooseEase(ms, 58f, 148f) * (1f - gooseEase(ms, 208f, 344f))
        val crouch = gooseEase(ms, 0f, 68f) * (1f - gooseEase(ms, 70f, 136f))
        GooseFlatFlight(10.2f * out, -7.6f * out + 1.4f * crouch, 0.19f * out, 1f + 0.16f * out - 0.13f * crouch, 0.55f * out)
    } else {
        val out = gooseEase(ms, 48f, 283f) * (1f - gooseEase(ms, 302f, GOOSE_FOLD_MS.toFloat()))
        val turn = gooseEase(ms, 181f, 305f) * (1f - gooseEase(ms, 310f, 498f))
        GooseFlatFlight(10.2f * out, -5.7f * out, 0.23f * turn, 1f + 0.21f * turn, -0.58f * turn)
    }

internal class GooseKickPose {
    var chat = false
        private set
    val contactMs: Float get() = if (chat) GOOSE_CHAT_KICK_CONTACT_MS else GOOSE_KICK_CONTACT_MS

    var formation = 1f
        private set
    var yaw = 0f
        private set
    var front = 0f
        private set
    var lean = 0f
        private set
    var rise = 0f
        private set
    var slide = 0f
        private set
    var knee = 0f
        private set
    var foot = 0f
        private set

    fun at(ms: Float, chat: Boolean = false) {
        this.chat = chat
        if (chat) {
            atChat(ms)
            return
        }
        val settle = 1f - gooseEase(ms, GOOSE_KICK_CONTACT_MS, GOOSE_LIFT_MS.toFloat())
        val recoil = gooseEase(ms, GOOSE_KICK_CONTACT_MS, 544f) * settle
        val spin = gooseEase(ms, 150f, GOOSE_KICK_CONTACT_MS)
        val crouch = gooseEase(ms, 0f, 115f) * (1f - gooseEase(ms, 120f, 230f))
        val fly = gooseEase(ms, 120f, 378f) * settle
        formation = gooseEase(ms, GOOSE_LIFT_FLAT_MS, 328f)
        yaw = if (ms < GOOSE_KICK_CONTACT_MS) spin * (2f * PI.toFloat()) else 0f
        front = gooseEase(ms, 338f, GOOSE_KICK_CONTACT_MS) * settle
        rise = 14f * crouch - 48f * fly + 9f * recoil
        slide = 33f * fly
        lean = -0.24f * fly + 0.13f * crouch
        knee = gooseEase(ms, 232f, 424f) * settle
        foot = gooseEase(ms, 360f, GOOSE_KICK_CONTACT_MS) * settle * (1f - 0.20f * recoil)
    }

    private fun atChat(ms: Float) {
        val p = gooseChatPhase(ms)
        val spin = ((p - .083f) / .897f).coerceIn(0f, 1f)
        val turn = 1f - (1f - spin).pow(2.53f)
        val release = gooseEase(p, .577f, .685f)
        val recoil = gooseEase(p, .57f, .6f) * (1f - gooseEase(p, .6f, .681f))
        val bank = sin(turn * 2f * PI.toFloat())
        formation = gooseEase(p, .275f, .53f)
        yaw = turn * 2f * PI.toFloat()
        front = gooseEase(p, .245f, .514f) * (1f - gooseEase(p, .65f, .958f))
        knee = gooseEase(p, .30f, .477f) * (1f - release)
        foot = gooseEase(p, .511f, .57f) * (1f - release)
        lean = -.26f * bank - .59f * knee * (1f - foot) - .43f * foot + .15f * recoil
        rise = -8f * knee * (1f - foot) + 4f * recoil
        slide = 0f
    }
}

internal fun gooseEase(value: Float, start: Float, end: Float): Float {
    val t = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun gooseFoldVolume(ms: Float) = 1f - gooseEase(ms, 0f, GOOSE_FOLD_FLAT_MS)

internal fun gooseSceneBlendMs(state: GooseState, previous: GooseState): Long =
    when {
        state == GooseState.Ask || state == GooseState.Question -> 230L
        state.isVoicePose() && previous.isVoicePose() -> 185L
        state == GooseState.Off || state == GooseState.Ready || state == GooseState.Failed || previous == GooseState.Off -> 310L
        else -> 255L
    }

private fun GooseState.isVoicePose() = this == GooseState.Listening || this == GooseState.Speaking

internal fun gooseMatrixActivityMs(state: GooseState): Long =
    when (state) {
        GooseState.Off, GooseState.Ready -> 0L
        GooseState.Starting -> (GooseKingFrames.STARTING_BURST_SEC * 1_000).toLong()
        GooseState.Done -> (GooseKingFrames.DONE_BURST_SEC * 1_000).toLong()
        GooseState.Cancelled -> (GooseKingFrames.CANCELLED_BURST_SEC * 1_000).toLong()
        GooseState.Failed -> (GooseKingFrames.FAILED_BURST_SEC * 1_000).toLong()
        else -> 1_400L
    }

internal fun gooseMatrixHasContinuousPose(state: GooseState): Boolean =
    when (state) {
        GooseState.Thinking, GooseState.Working, GooseState.Run, GooseState.Read, GooseState.Write,
        GooseState.Edit, GooseState.Delete, GooseState.Search, GooseState.SearchWeb, GooseState.Subtask,
        GooseState.Plan, GooseState.Tool, GooseState.Text, GooseState.Retrying, GooseState.Listening,
        GooseState.Speaking,
        -> true
        else -> false
    }

internal fun gooseHasContinuousPose(state: GooseState, activity: MascotActivityKind?): Boolean =
    when (resolveGoose3DWorkScene(state, activity)) {
        Goose3DWorkScene.Idle, Goose3DWorkScene.SleepZzz, Goose3DWorkScene.DoneConfetti, Goose3DWorkScene.ErrorSmoke -> false
        else -> true
    }

internal fun gooseSettleMs(state: GooseState, activity: MascotActivityKind?): Long? =
    when (resolveGoose3DWorkScene(state, activity)) {
        Goose3DWorkScene.DoneConfetti -> (GooseKingFrames.DONE_BURST_SEC * 1_000).toLong()
        Goose3DWorkScene.ErrorSmoke -> {
            val seconds = if (state == GooseState.Cancelled || activity == MascotActivityKind.Stopped) {
                GooseKingFrames.CANCELLED_BURST_SEC
            } else {
                GooseKingFrames.FAILED_BURST_SEC
            }
            (seconds * 1_000).toLong()
        }
        else -> null
    }

internal fun paintGooseAction(frame: ByteArray, action: GooseAction, elapsedMs: Float) {
    if (elapsedMs >= action.durationMs) return
    val accent = GooseKingFrames.SIGNAL
    val paper = GooseKingFrames.FG
    val gold = GooseKingFrames.CROWN
    fun dot(x: Int, y: Int, color: Byte) {
        frame[y * GooseKingFrames.SIZE + x] = color
    }
    fun note(x: Int, y: Int, width: Int, rows: Int, tag: Byte) {
        for (row in 0 until rows) {
            for (column in 0 until width) {
                dot(x + column, y + row, if (row == 0 || column == 0 || column == width - 1 || row == rows - 1) paper else tag)
            }
        }
    }

    when (action) {
        GooseAction.QueuePickup -> {
            val catch = gooseEase(elapsedMs, 0f, 530f)
            note(20 - (catch * 5).toInt(), 8 + (catch * 6).toInt(), 4, 3, gold)
        }
        GooseAction.Attachment -> {
            note(18, 12, 4, 5, GooseKingFrames.DIM)
            val y = 9 + (gooseEase(elapsedMs, 100f, 490f) * 3f).toInt()
            dot(19, y, gold)
            dot(20, y, gold)
            dot(20, y + 1, gold)
            dot(20, y + 2, gold)
            dot(19, y + 2, gold)
        }
        GooseAction.ReadDiff -> {
            val inwards = (gooseEase(elapsedMs, 0f, 450f) * 2f).toInt()
            note(1 + inwards, 12, 5, 5, GooseKingFrames.DIM)
            note(18 - inwards, 12, 5, 5, GooseKingFrames.DIM)
            for (i in 0..2) {
                dot(2 + inwards + i, 14, GooseKingFrames.ERROR)
                dot(19 - inwards + i, 14, accent)
                dot(20 - inwards, 13 + i, accent)
            }
        }
        GooseAction.PlanComplete -> {
            val fold = gooseEase(elapsedMs, 640f, 1_035f)
            val rows = 6 - (fold * 4f).toInt()
            note(17, 10 + (fold * 3f).toInt(), 5, rows, GooseKingFrames.DIM)
            if (fold < 0.32f) {
                dot(18, 13, accent)
                dot(19, 14, accent)
                dot(20, 13, accent)
                if (elapsedMs > 300f) dot(21, 12, accent)
            } else {
                dot(19, 13, gold)
            }
        }
        GooseAction.RetryTimer -> {
            val lit = (elapsedMs / 300f).toInt().coerceIn(0, 3)
            for (i in 0..3) {
                dot(18 + i, 17, if (i <= lit) gold else GooseKingFrames.DIM)
                dot(18 + i, 20, paper)
            }
            dot(18, 18, paper)
            dot(18, 19, paper)
            dot(21, 18, paper)
            dot(21, 19, paper)
            dot(19 + lit.coerceAtMost(2), 18, accent)
        }
    }
}
