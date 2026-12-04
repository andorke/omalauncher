package dev.omalauncher.ui.home

import dev.omalauncher.R
import kotlin.math.PI

internal enum class GooseModel(val key: String, val title: Int) {
    LedSpheres("led-spheres", R.string.goose_model_led_spheres),
    PlushAgy("plush-agy", R.string.goose_model_plush_agy),
    ;

    companion object {
        fun fromKey(key: String) = entries.firstOrNull { it.key == key } ?: LedSpheres
    }
}

internal enum class GooseAction(val durationMs: Long) {
    QueuePickup(1_100L),
    Attachment(1_050L),
    ReadDiff(1_300L),
    PlanComplete(1_150L),
    RetryTimer(1_650L),
}

internal const val GOOSE_LIFT_MS = 820L
internal const val GOOSE_FOLD_MS = 320L
internal const val GOOSE_KICK_CONTACT_MS = 484f

internal class GooseKickPose {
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

    fun at(ms: Float) {
        val frame = if (ms in GOOSE_KICK_CONTACT_MS..528f) GOOSE_KICK_CONTACT_MS else ms
        val settle = 1f - gooseEase(frame, 528f, GOOSE_LIFT_MS.toFloat())
        val spin = gooseEase(frame, 124f, GOOSE_KICK_CONTACT_MS)
        val crouch = gooseEase(frame, 0f, 115f) * (1f - gooseEase(frame, 120f, 230f))
        val fly = gooseEase(frame, 120f, 378f) * settle
        formation = gooseEase(frame, 24f, 328f)
        yaw = if (frame < GOOSE_KICK_CONTACT_MS) spin * (2f * PI.toFloat()) else 0f
        front = gooseEase(frame, 338f, GOOSE_KICK_CONTACT_MS) * settle
        rise = 14f * crouch - 48f * fly
        slide = 33f * fly
        lean = -0.24f * fly + 0.13f * crouch
        knee = gooseEase(frame, 232f, 424f) * settle
        foot = gooseEase(frame, 360f, GOOSE_KICK_CONTACT_MS) * settle
    }
}

internal fun gooseEase(value: Float, start: Float, end: Float): Float {
    val t = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun gooseFoldVolume(ms: Float) = 1f - gooseEase(ms, 0f, GOOSE_FOLD_MS.toFloat())

internal fun gooseSceneBlendMs(state: GooseState, previous: GooseState, changedModel: Boolean): Long =
    when {
        changedModel -> 260L
        state == GooseState.Ask || state == GooseState.Question -> 230L
        state.isVoicePose() && previous.isVoicePose() -> 185L
        state == GooseState.Off || state == GooseState.Ready || state == GooseState.Failed || previous == GooseState.Off -> 310L
        else -> 255L
    }

private fun GooseState.isVoicePose() = this == GooseState.Listening || this == GooseState.Speaking

internal fun gooseActivityMs(state: GooseState): Long =
    when (state) {
        GooseState.Off, GooseState.Ready -> 0L
        GooseState.Starting -> (GooseKingFrames.STARTING_BURST_SEC * 1_000).toLong()
        GooseState.Done -> (GooseKingFrames.DONE_BURST_SEC * 1_000).toLong()
        GooseState.Cancelled -> (GooseKingFrames.CANCELLED_BURST_SEC * 1_000).toLong()
        GooseState.Failed -> (GooseKingFrames.FAILED_BURST_SEC * 1_000).toLong()
        else -> 1_400L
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
