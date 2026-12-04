package dev.omalauncher.ui.home

import androidx.annotation.StringRes
import dev.omalauncher.R
import dev.omalauncher.voice.Act
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class GooseState {
    Off,
    Starting,
    Ready,
    Thinking,
    Working,
    Run,
    Read,
    Write,
    Edit,
    Delete,
    Search,
    SearchWeb,
    Subtask,
    Plan,
    Tool,
    Ask,
    Question,
    Text,
    Done,
    Cancelled,
    Retrying,
    Failed,
    Listening,
    Speaking,
    ;

    companion object {
        fun fromVerb(verb: Act.Verb): GooseState =
            when (verb) {
                Act.Verb.Run -> Run
                Act.Verb.Read -> Read
                Act.Verb.Write -> Write
                Act.Verb.Edit -> Edit
                Act.Verb.Delete -> Delete
                Act.Verb.Search -> Search
                Act.Verb.SearchWeb -> SearchWeb
                Act.Verb.Subtask -> Subtask
                Act.Verb.Plan -> Plan
                Act.Verb.Tool -> Tool
            }
    }
}

object GooseKingFrames {
    const val SIZE = 24
    const val OFF: Byte = 0
    const val FG: Byte = 1
    const val DIM: Byte = 2
    const val SIGNAL: Byte = 3
    const val ERROR: Byte = 4
    const val CROWN: Byte = 5
    const val BEAK: Byte = 6

    const val DONE_BURST_SEC = 2.8f
    const val CANCELLED_BURST_SEC = 1.6f
    const val FAILED_BURST_SEC = 2.2f
    const val STARTING_BURST_SEC = 1.4f

    fun isCalmPhase(
        state: GooseState,
        timeSec: Float,
    ): Boolean =
        when (state) {
            GooseState.Ready, GooseState.Off -> true
            GooseState.Starting -> timeSec >= STARTING_BURST_SEC
            GooseState.Done -> timeSec >= DONE_BURST_SEC
            GooseState.Cancelled -> timeSec >= CANCELLED_BURST_SEC
            GooseState.Failed -> timeSec >= FAILED_BURST_SEC
            else -> false
        }

    fun render(
        state: GooseState,
        timeSec: Float,
        pokeElapsedSec: Float? = null,
        audioLevel: Float = 0f,
        pokeCombo: Int = 1,
        gazeX: Float = 0f,
        gazeY: Float = 0f,
        reuse: ByteArray? = null,
        idlePose: GooseIdlePose? = null,
    ): ByteArray {
        val g = reuse ?: ByteArray(SIZE * SIZE)
        if (reuse != null) g.fill(OFF)
        if (pokeElapsedSec != null && pokeElapsedSec in 0f..0.85f) {
            drawPokeReaction(g, state, pokeElapsedSec, pokeCombo.coerceIn(1, 3))
            return g
        }

        val t = timeSec.coerceAtLeast(0f)
        val blink = (t % 3.8f) > 3.62f
        val lvl = audioLevel.coerceIn(0f, 1f)
        val hasGaze = abs(gazeX) > 0.08f || abs(gazeY) > 0.08f

        when (state) {
            GooseState.Off ->
                if (hasGaze) {
                    drawSleepGoose(g, t, gazeX = gazeX, gazeY = gazeY)
                } else {
                    drawSleepGoose(g, t)
                }
            GooseState.Starting -> {
                if (t >= STARTING_BURST_SEC) {
                    drawCalmIdle(g, t - STARTING_BURST_SEC, gazeX = gazeX, gazeY = gazeY)
                } else {
                    val u = min(1f, t / 0.95f)
                    val dropY =
                        if (u < 0.55f) {
                            val k = u / 0.55f
                            -6f * (1f - k * k)
                        } else {
                            -abs(sin((u - 0.55f) * 14f)) * 2f * (1f - u)
                        }
                    val squash = if (u in 0.52f..0.68f) 1f else 0f
                    drawGoose(
                        g = g,
                        by = squash * 0.5f,
                        headDy = squash,
                        beakOpen = u in 0.62f..0.9f,
                        wing = if (u > 0.58f) WingMode.Flap else WingMode.Rest,
                        crownDy = dropY,
                        glint = if (u > 0.62f) 1 else -1,
                        t = t,
                    )
                    if (u in 0.58f..0.95f) {
                        px(g, 7f, 3f, SIGNAL)
                        px(g, 17f, 3f, CROWN)
                        px(g, 12f, 1f, SIGNAL)
                    }
                }
            }
            GooseState.Ready -> {
                if (idlePose == null) drawCalmIdle(g, t, gazeX = gazeX, gazeY = gazeY)
                else drawGoose(
                    g,
                    bx = idlePose.bodyShift / 5f,
                    by = idlePose.bodyLift / 6f,
                    headDx = idlePose.headTilt * 5f,
                    headDy = -kotlin.math.abs(idlePose.headTilt) * 2f,
                    eye = if (idlePose.eyeOpen < .4f) EyeState.Blink else EyeState.Normal,
                    wing = if (idlePose.wing > .15f) WingMode.Puff else WingMode.Rest,
                    legL = -idlePose.leftFoot,
                    legR = -idlePose.rightFoot,
                    crownTilt = idlePose.headTilt * 3f,
                    gazeX = gazeX + if (hasGaze) 0f else idlePose.lookX,
                    gazeY = gazeY + if (hasGaze) 0f else idlePose.lookY,
                )
            }
            GooseState.Thinking -> {
                val scan = sin(t * 3.0f)
                val eye =
                    when {
                        scan > 0.35f -> EyeState.LookUp
                        scan < -0.35f -> EyeState.LookL
                        else -> EyeState.Normal
                    }
                drawGoose(
                    g = g,
                    headDx = -0.5f,
                    headDy = -0.5f,
                    eye = eye,
                    crownTilt = -0.8f,
                    glint = (t * 2f).toInt() % 3,
                    t = t,
                )
                for (i in 0 until 3) {
                    val a = t * 3.4f + i * (2f * PI.toFloat() / 3f)
                    px(g, 12f + cos(a) * 5.2f, 3.0f + sin(a) * 1.4f, if (i == 0) SIGNAL else DIM)
                }
            }
            GooseState.Working -> {
                drawCodingLaptopGoose(g, t, showProgressBar = true)
            }
            GooseState.Run -> drawSprintGoose(g, t)
            GooseState.Read -> {
                val scanRow = (t * 3.0f).toInt() % 4
                drawGoose(
                    g = g,
                    bx = -2f,
                    headDx = 0.5f,
                    headDy = 0.6f + scanRow * 0.35f,
                    eye = EyeState.Normal,
                    crownTilt = 0.5f,
                    t = t,
                )
                rect(g, 17, 6, 6, 10, DIM)
                rect(g, 18, 7, 4, 8, OFF)
                for (r in 0 until 4) {
                    val col = if (r == scanRow) SIGNAL else FG
                    val y = 8f + r * 2f
                    px(g, 18f, y, col)
                    px(g, 19f, y, col)
                    px(g, 20f, y, col)
                    if (r % 2 == 0) px(g, 21f, y, col)
                }
            }
            GooseState.Edit -> {
                drawCodingLaptopGoose(g, t, showProgressBar = false)
            }
            GooseState.Write -> {
                drawCodingLaptopGoose(g, t, showProgressBar = false, sparkOffset = 1)
            }
            GooseState.Delete -> {
                val chomp = sin(t * 14f) > 0f
                val shake = sin(t * 22f) * 0.7f
                drawGoose(
                    g = g,
                    bx = -1f,
                    headDx = 1f + shake,
                    headDy = 0.5f,
                    beakOpen = chomp,
                    wing = WingMode.Flap,
                    crownTilt = shake * 0.6f,
                    t = t,
                )
                val p = (t * 8f) % 4.5f
                if (p < 3.2f) {
                    px(g, 17f + p, 8f - p * 0.5f, FG)
                    px(g, 18f + p * 0.7f, 10f + p * 0.5f, SIGNAL)
                    px(g, 17f + p, 9f, DIM)
                    px(g, 19f + p * 0.5f, 7f - p * 0.3f, ERROR)
                }
            }
            GooseState.Search -> {
                val sweep = sin(t * 3.6f) * 2.2f
                drawGoose(
                    g = g,
                    bx = -2f,
                    headDx = 0.5f + sweep * 0.35f,
                    headDy = 1.2f,
                    crownTilt = 0.5f,
                    t = t,
                )
                val mx = 17.5f + sweep * 0.55f
                val my = 13.5f
                for (a in 0 until 12) {
                    val ang = a * (2f * PI.toFloat() / 12f)
                    px(g, mx + cos(ang) * 2.2f, my + sin(ang) * 2.2f, SIGNAL)
                }
                line(g, mx + 1.8f, my + 1.8f, mx + 3.2f, my + 3.4f, DIM)
                if (abs(sweep) < 0.75f) px(g, mx, my, FG)
            }
            GooseState.SearchWeb -> {
                drawGoose(
                    g = g,
                    by = 1f,
                    headDy = 0.5f,
                    glint = (t * 4f).toInt() % 3,
                    t = t,
                )
                val phase = (t * 3.2f) % 3f
                for (ring in 0..2) {
                    val r = 2f + ((phase + ring) % 3f) * 2.1f
                    val col = if (r < 4.5f) SIGNAL else DIM
                    var a = -2.35f
                    while (a <= -0.8f) {
                        px(g, 12f + cos(a) * r, 5.5f + sin(a) * r, col)
                        a += 0.24f
                    }
                }
            }
            GooseState.Subtask -> {
                val bob = sin(t * 5.5f) * 0.4f
                drawGoose(
                    g = g,
                    bx = -3f,
                    headDy = bob,
                    beakOpen = sin(t * 7f) > 0.35f,
                    glint = 1,
                    t = t,
                )
                val gx = 17.5f + sin(t * 6.5f) * 1.8f
                val gy = 17.5f + abs(sin(t * 13f)) * -1.2f
                px(g, gx - 1f, gy, FG)
                px(g, gx, gy, FG)
                px(g, gx + 1f, gy, FG)
                px(g, gx, gy - 1f, FG)
                px(g, gx + 1f, gy - 1f, FG)
                px(g, gx + 1f, gy - 2f, FG)
                px(g, gx + 2f, gy - 2f, BEAK)
                px(g, gx, gy + 1f, BEAK)
                px(g, gx + 1f, gy + 1f, BEAK)
                val u = (t * 2.2f) % 1f
                px(g, 12f + u * (gx - 12f), 9f + u * (gy - 11f) - sin(u * PI.toFloat()) * 3f, SIGNAL)
            }
            GooseState.Plan -> {
                val doneCount = (t * 1.8f).toInt() % 4
                val nod = if (sin(t * 5f) > 0.5f) 0.7f else 0f
                drawGoose(g = g, bx = -2f, headDy = nod, t = t)
                rect(g, 17, 5, 6, 13, DIM)
                rect(g, 18, 6, 4, 11, OFF)
                for (i in 0 until 3) {
                    val y = 8f + i * 3f
                    px(g, 18f, y, if (i < doneCount) SIGNAL else DIM)
                    px(g, 20f, y, FG)
                    px(g, 21f, y, FG)
                }
            }
            GooseState.Tool -> {
                val turn = sin(t * 11f)
                drawGoose(g = g, bx = -2f, headDy = turn * 0.4f, wing = WingMode.Flap, t = t)
                val wx = 18f
                val wy = 10f
                val a = t * 5.5f
                line(g, wx - cos(a) * 2.8f, wy - sin(a) * 2.8f, wx + cos(a) * 2.8f, wy + sin(a) * 2.8f, FG)
                px(g, wx + cos(a) * 3.3f, wy + sin(a) * 3.3f, SIGNAL)
                px(g, wx - cos(a) * 3.3f, wy - sin(a) * 3.3f, DIM)
                if (sin(t * 16f) > 0.4f) {
                    px(g, wx, wy - 4f, CROWN)
                    px(g, wx + 3f, wy - 2f, SIGNAL)
                }
            }
            GooseState.Ask -> {
                val tap = if (sin(t * 8f) > 0.3f) -1f else 0f
                drawGoose(
                    g = g,
                    bx = -1f,
                    legR = tap,
                    glint = (t * 3f).toInt() % 3,
                    t = t,
                )
                rect(g, 20, 3, 2, 5, SIGNAL)
                rect(g, 20, 10, 2, 2, SIGNAL)
            }
            GooseState.Question -> {
                val tilt = sin(t * 3.2f) * 0.6f
                drawGoose(
                    g = g,
                    bx = -1f,
                    headDx = tilt,
                    eye = if (blink) EyeState.Blink else EyeState.LookUp,
                    crownDx = 0.6f,
                    crownTilt = 0.9f,
                    t = t,
                )
                val qy = 2f + (sin(t * 3.8f) * 0.7f).roundToInt()
                px(g, 19f, qy + 1f, SIGNAL)
                px(g, 20f, qy, SIGNAL)
                px(g, 21f, qy, SIGNAL)
                px(g, 22f, qy + 1f, SIGNAL)
                px(g, 22f, qy + 2f, SIGNAL)
                px(g, 21f, qy + 3f, SIGNAL)
                px(g, 20f, qy + 4f, SIGNAL)
                px(g, 20f, qy + 6f, SIGNAL)
            }
            GooseState.Text -> {
                val honk = sin(t * 12f) > 0f
                val h = if (honk) 1f else 0f
                drawGoose(
                    g = g,
                    bx = -2f,
                    headDx = h * 0.6f,
                    headDy = -h * 0.5f,
                    beakOpen = honk,
                    crownDy = -h * 0.5f,
                    glint = if (honk) 1 else -1,
                    t = t,
                )
                val wp = (t * 4.5f) % 3f
                for (k in 0..1) {
                    val d = 1.2f + ((wp + k * 1.5f) % 3f) * 2.0f
                    val col = if (d < 3.4f) SIGNAL else FG
                    var a = -0.75f
                    while (a <= 0.75f) {
                        px(g, 16f + cos(a) * d, 7.5f + sin(a) * d, col)
                        a += 0.35f
                    }
                }
            }
            GooseState.Done -> {
                if (t >= DONE_BURST_SEC) {
                    drawCalmIdle(g, t - DONE_BURST_SEC, proud = true)
                } else {
                    val jump = abs(sin(t * 6.8f))
                    val crownLag = abs(sin(t * 6.8f - 0.5f))
                    val yOff = -jump * 2.0f
                    drawGoose(
                        g = g,
                        by = yOff,
                        beakOpen = jump > 0.35f,
                        eye = EyeState.Happy,
                        wing = WingMode.Up,
                        tailUp = 1,
                        crownDy = (jump - crownLag) * 2.2f - 0.6f,
                        glint = (t * 6f).toInt() % 3,
                        t = t,
                    )
                    val fw = (t * 8f).toInt() % 4
                    val stars = arrayOf(2 to 2, 21 to 2, 3 to 6, 21 to 6, 1 to 12, 22 to 12, 6 to 1, 18 to 1)
                    stars.forEachIndexed { idx, (sx, sy) ->
                        if ((idx + fw) % 2 == 0) px(g, sx.toFloat(), sy.toFloat(), if (idx % 2 == 0) SIGNAL else CROWN)
                    }
                }
            }
            GooseState.Cancelled -> {
                if (t >= CANCELLED_BURST_SEC) {
                    drawCalmIdle(g, t - CANCELLED_BURST_SEC)
                } else {
                    val sigh = sin(t * 3.0f) * 0.5f
                    drawGoose(
                        g = g,
                        headDx = 1f,
                        headDy = 1.2f + sigh,
                        eye = EyeState.Blink,
                        crownDx = 0.8f,
                        crownDy = 0.5f,
                        crownTilt = 1.1f,
                        t = t,
                    )
                }
            }
            GooseState.Retrying -> {
                val shake = sin(t * 20f) * 1.1f
                drawGoose(
                    g = g,
                    headDx = shake,
                    crownDx = -shake * 0.6f,
                    crownDy = -abs(shake) * 0.6f,
                    crownTilt = shake * 0.5f,
                    t = t,
                )
                val a0 = t * 6.8f
                for (i in 0 until 6) {
                    val a = a0 + i * 0.42f
                    px(g, 20f + cos(a) * 2.4f, 4.5f + sin(a) * 2.4f, if (i > 3) SIGNAL else DIM)
                }
            }
            GooseState.Failed -> {
                if (t >= FAILED_BURST_SEC) {
                    drawCalmIdle(g, t - FAILED_BURST_SEC, sheepish = true)
                    if (((t - FAILED_BURST_SEC) % 2.4f) < 0.8f) {
                        px(g, 21f, 3f, ERROR)
                        px(g, 21f, 4f, ERROR)
                        px(g, 21f, 6f, ERROR)
                    }
                } else {
                    val tremble = sin(t * 34f) * 0.7f
                    val crownHover = -2.2f + sin(t * 10f) * 0.6f
                    drawGoose(
                        g = g,
                        bx = tremble,
                        headDx = 1f + tremble,
                        beakOpen = true,
                        eye = EyeState.X,
                        wing = WingMode.Flap,
                        crownDy = crownHover,
                        crownTilt = sin(t * 14f) * 1.1f,
                        crownColor = ERROR,
                        t = t,
                    )
                    if (sin(t * 18f) > -0.2f) {
                        px(g, 1f, 1f, ERROR)
                        px(g, 2f, 2f, ERROR)
                        px(g, 22f, 1f, ERROR)
                        px(g, 21f, 2f, ERROR)
                        px(g, 1f, 22f, ERROR)
                        px(g, 22f, 22f, ERROR)
                        px(g, 21f, 8f, ERROR)
                        px(g, 22f, 10f, ERROR)
                    }
                }
            }
            GooseState.Listening -> {
                val lean = 0.5f + lvl * 1.0f
                drawGoose(
                    g = g,
                    bx = -2f,
                    headDx = lean,
                    headDy = -lvl * 0.8f,
                    eye = if (lvl > 0.2f) EyeState.LookUp else EyeState.Normal,
                    crownTilt = 0.4f,
                    glint = if (lvl > 0.25f) 1 else -1,
                    t = t,
                )
                val bars = intArrayOf(18, 20, 22)
                bars.forEachIndexed { idx, bxCol ->
                    val wave = abs(sin(t * (7f + idx * 2.2f) + idx))
                    val half = (1f + (lvl * 4.5f + wave * 1.6f)).roundToInt().coerceIn(1, 5)
                    for (dy in -half..half) {
                        px(g, bxCol.toFloat(), (9 + dy).toFloat(), if (abs(dy) <= 1 || lvl > 0.3f) SIGNAL else DIM)
                    }
                }
            }
            GooseState.Speaking -> {
                val active = if (lvl > 0.05f) lvl > 0.14f else sin(t * 13f) > 0f
                val h = if (active) 1f else 0f
                drawGoose(
                    g = g,
                    bx = -2f,
                    headDx = h * 0.6f,
                    headDy = -h * 0.5f,
                    beakOpen = active,
                    crownDy = -h * 0.5f,
                    glint = if (active) 1 else -1,
                    t = t,
                )
                val wp = (t * 5.0f) % 3f
                for (k in 0..1) {
                    val d = 1.2f + ((wp + k * 1.5f) % 3f) * (1.8f + lvl * 1.2f)
                    val col = if (d < 3.6f) SIGNAL else FG
                    var a = -0.8f
                    while (a <= 0.8f) {
                        px(g, 16f + cos(a) * d, 7.5f + sin(a) * d, col)
                        a += 0.35f
                    }
                }
            }
        }
        return g
    }

    @StringRes
    fun quoteRes(state: GooseState): Int =
        when (state) {
            GooseState.Off -> R.string.goose_quote_off
            GooseState.Starting -> R.string.goose_quote_starting
            GooseState.Ready -> R.string.goose_quote_ready
            GooseState.Thinking -> R.string.goose_quote_thinking
            GooseState.Working -> R.string.goose_quote_working
            GooseState.Run -> R.string.goose_quote_run
            GooseState.Read -> R.string.goose_quote_read
            GooseState.Write -> R.string.goose_quote_write
            GooseState.Edit -> R.string.goose_quote_edit
            GooseState.Delete -> R.string.goose_quote_delete
            GooseState.Search -> R.string.goose_quote_search
            GooseState.SearchWeb -> R.string.goose_quote_searchweb
            GooseState.Subtask -> R.string.goose_quote_subtask
            GooseState.Plan -> R.string.goose_quote_plan
            GooseState.Tool -> R.string.goose_quote_tool
            GooseState.Ask -> R.string.goose_quote_ask
            GooseState.Question -> R.string.goose_quote_question
            GooseState.Text -> R.string.goose_quote_text
            GooseState.Done -> R.string.goose_quote_done
            GooseState.Cancelled -> R.string.goose_quote_cancelled
            GooseState.Retrying -> R.string.goose_quote_retrying
            GooseState.Failed -> R.string.goose_quote_failed
            GooseState.Listening -> R.string.goose_quote_listening
            GooseState.Speaking -> R.string.goose_quote_speaking
        }

    @StringRes
    fun badgeRes(state: GooseState): Int =
        when (state) {
            GooseState.Off -> R.string.goose_badge_off
            GooseState.Starting -> R.string.goose_badge_starting
            GooseState.Ready -> R.string.goose_badge_ready
            GooseState.Thinking -> R.string.goose_badge_thinking
            GooseState.Working -> R.string.goose_badge_working
            GooseState.Run -> R.string.goose_badge_run
            GooseState.Read -> R.string.goose_badge_read
            GooseState.Write -> R.string.goose_badge_write
            GooseState.Edit -> R.string.goose_badge_edit
            GooseState.Delete -> R.string.goose_badge_delete
            GooseState.Search -> R.string.goose_badge_search
            GooseState.SearchWeb -> R.string.goose_badge_searchweb
            GooseState.Subtask -> R.string.goose_badge_subtask
            GooseState.Plan -> R.string.goose_badge_plan
            GooseState.Tool -> R.string.goose_badge_tool
            GooseState.Ask -> R.string.goose_badge_ask
            GooseState.Question -> R.string.goose_badge_question
            GooseState.Text -> R.string.goose_badge_text
            GooseState.Done -> R.string.goose_badge_done
            GooseState.Cancelled -> R.string.goose_badge_cancelled
            GooseState.Retrying -> R.string.goose_badge_retrying
            GooseState.Failed -> R.string.goose_badge_failed
            GooseState.Listening -> R.string.goose_badge_listening
            GooseState.Speaking -> R.string.goose_badge_speaking
        }

    private enum class EyeState { Normal, Happy, LookL, LookUp, Blink, X }

    private enum class WingMode { Rest, Puff, Flap, Up }

    private fun drawPokeReaction(
        g: ByteArray,
        state: GooseState,
        pe: Float,
        combo: Int,
    ) {
        val sh = sin(pe * 36f).roundToInt().toFloat()
        val hop = -sin((pe / 0.85f) * PI.toFloat()) * 1.6f
        when (state) {
            GooseState.Off, GooseState.Ready -> {
                when (combo) {
                    1 -> {
                        drawGoose(
                            g = g,
                            by = if (pe < 0.4f) -0.5f else 0f,
                            headDx = 0.6f,
                            eye = EyeState.Normal,
                            crownTilt = 0.6f,
                            t = pe,
                        )
                        px(g, 18f, 4f, SIGNAL)
                        px(g, 19f, 4f, SIGNAL)
                        px(g, 18f, 5f, SIGNAL)
                    }
                    2 -> {
                        drawGoose(
                            g = g,
                            bx = sh * 0.6f,
                            by = hop,
                            headDx = 1f,
                            headDy = -0.8f,
                            beakOpen = pe < 0.65f,
                            eye = EyeState.X,
                            wing = WingMode.Flap,
                            tailUp = 1,
                            crownDx = 1.5f,
                            crownDy = -1.5f,
                            crownTilt = 2.2f,
                            glint = 1,
                            t = pe,
                        )
                    }
                    else -> {
                        drawGoose(
                            g = g,
                            bx = sh * 0.4f,
                            by = hop,
                            headDx = 0.8f,
                            headDy = -1f,
                            beakOpen = true,
                            eye = EyeState.Normal,
                            wing = WingMode.Up,
                            tailUp = 1,
                            crownDy = -2.2f,
                            glint = 2,
                            t = pe,
                        )
                        for (lx in 14..23) px(g, lx.toFloat(), 6f + hop, SIGNAL)
                        px(g, 4f, 3f, CROWN)
                        px(g, 20f, 2f, SIGNAL)
                    }
                }
            }
            GooseState.Thinking, GooseState.Search, GooseState.SearchWeb, GooseState.Plan, GooseState.Read -> {
                drawGoose(
                    g = g,
                    by = hop * 0.6f,
                    headDx = 0.5f,
                    eye = EyeState.Happy,
                    wing = WingMode.Puff,
                    crownTilt = -0.7f,
                    glint = 1,
                    t = pe,
                )
                val speed = if (combo >= 2) 14f else 8f
                for (i in 0 until 4) {
                    val a = pe * speed + i * (PI.toFloat() / 2f)
                    px(g, 18f + cos(a) * 3.2f, 10f + sin(a) * 3.2f, if (i % 2 == 0) SIGNAL else CROWN)
                }
            }
            GooseState.Edit, GooseState.Write, GooseState.Run, GooseState.Delete, GooseState.Working, GooseState.Tool, GooseState.Subtask -> {
                drawGoose(
                    g = g,
                    bx = sh * 0.4f,
                    by = hop * 0.7f,
                    headDx = 0.6f,
                    wing = WingMode.Flap,
                    crownDy = -0.8f,
                    glint = 2,
                    t = pe,
                )
                for (vx in 10..15) px(g, vx.toFloat(), 7f + hop * 0.7f, SIGNAL)
                px(g, 20f, 12f + (sh * 1.5f), SIGNAL)
                px(g, 22f, 14f - (sh * 1.5f), CROWN)
            }
            GooseState.Ask, GooseState.Question -> {
                drawGoose(
                    g = g,
                    by = hop,
                    headDx = 1f,
                    beakOpen = true,
                    wing = WingMode.Up,
                    tailUp = 1,
                    t = pe,
                )
                val bellX = 20f + sh
                px(g, bellX, 9f, CROWN)
                px(g, bellX + 1f, 9f, CROWN)
                px(g, bellX, 10f, CROWN)
                px(g, bellX + 1f, 10f, CROWN)
                px(g, bellX, 11f, SIGNAL)
            }
            GooseState.Done -> {
                val toss = -sin((pe / 0.85f) * PI.toFloat()) * 4.8f
                drawGoose(
                    g = g,
                    by = hop * 0.8f,
                    eye = EyeState.Happy,
                    beakOpen = pe < 0.5f,
                    wing = WingMode.Up,
                    tailUp = 1,
                    crownDy = toss,
                    crownTilt = sh * 1.2f,
                    glint = 1,
                    t = pe,
                )
                px(g, 3f, 3f + sh, SIGNAL)
                px(g, 21f, 4f - sh, CROWN)
                px(g, 5f, 8f, CROWN)
                px(g, 20f, 9f, SIGNAL)
            }
            GooseState.Failed, GooseState.Cancelled -> {
                drawGoose(
                    g = g,
                    bx = sh * 0.5f,
                    by = hop * 0.5f,
                    eye = if (combo >= 2) EyeState.Normal else EyeState.X,
                    wing = WingMode.Puff,
                    crownColor = if (combo >= 2) SIGNAL else CROWN,
                    t = pe,
                )
                val rise = (pe * 6f)
                px(g, 19f, (6f - rise).coerceAtLeast(1f), ERROR)
                px(g, 21f, (5f - rise).coerceAtLeast(1f), DIM)
            }
            else -> {
                drawGoose(
                    g = g,
                    bx = sh * 0.5f,
                    by = hop,
                    headDx = 1f,
                    headDy = -1f,
                    beakOpen = pe < 0.55f,
                    eye = if (pe < 0.4f) EyeState.X else EyeState.Happy,
                    wing = WingMode.Flap,
                    tailUp = 1,
                    crownDy = -2f,
                    crownTilt = sh,
                    glint = 1,
                    t = pe,
                )
            }
        }
    }

    private fun drawCodingLaptopGoose(
        g: ByteArray,
        t: Float,
        showProgressBar: Boolean,
        sparkOffset: Int = 0,
    ) {
        val typing = sin(t * 16f)
        val headDy = 0.5f + if (typing > 0f) -0.35f else 0.35f
        drawGoose(
            g = g,
            bx = -2f,
            headDx = typing * 0.45f,
            headDy = headDy,
            crownDy = typing * 0.25f,
            glint = ((t * 3f).toInt() + sparkOffset) % 3,
            t = t,
        )
        val visorY = (7f + headDy).roundToInt().toFloat()
        for (vx in 9..13) px(g, vx.toFloat(), visorY, SIGNAL)
        for (ly in 11..17) px(g, 20f, ly.toFloat(), DIM)
        for (ly in 11..16) px(g, 19f, ly.toFloat(), SIGNAL)
        for (lx in 15..20) px(g, lx.toFloat(), 17f, DIM)
        val tapY = if (((t * 12f).toInt() + sparkOffset) % 2 == 0) 16f else 15f
        px(g, 14f, tapY, FG)
        px(g, 15f, tapY, FG)
        val spY = 9f - (((t * 5f).toInt() + sparkOffset) % 3)
        px(g, 19f, spY, SIGNAL)
        px(g, 21f, spY + 1f, CROWN)
        if (showProgressBar) {
            val prog = (t * 10f).toInt() % 16
            var i = 0
            while (i < 16) {
                px(g, 4f + i, 23f, if (i <= prog) SIGNAL else DIM)
                i += 2
            }
        }
    }

    private fun drawCalmIdle(
        g: ByteArray,
        t: Float,
        proud: Boolean = false,
        sheepish: Boolean = false,
        gazeX: Float = 0f,
        gazeY: Float = 0f,
    ) {
        val p = t % 14f
        val breathe = if (sin(t * 2.2f) > 0.55f) -0.45f else 0f
        var headDx = 0f
        var headDy = breathe
        var beakOpen = false
        var eye = if (proud && p in 0.4f..1.6f) EyeState.Happy else EyeState.Normal
        var wing = WingMode.Rest
        var tailUp = 0
        var legL = 0f
        var legR = 0f
        var crownDy = 0f
        var crownTilt = if (sheepish) 0.8f else 0f
        var glint = -1

        when {
            p in 0.6f..1.8f -> {
                glint = ((p - 0.6f) / 0.4f).toInt().coerceIn(0, 2)
            }
            p in 2.3f..2.55f || p in 10.6f..10.85f -> {
                eye = EyeState.Blink
            }
            p in 2.8f..4.7f -> {
                headDx = 1f
                headDy = -0.8f
                eye = EyeState.LookUp
                tailUp = if (((p * 3.5f).toInt() % 2) == 0) 1 else 0
            }
            p in 4.9f..6.7f -> {
                headDx = -0.6f
                wing = WingMode.Puff
                legR = if (p in 5.2f..6.2f) -1f else 0f
                tailUp = 1
            }
            p in 6.9f..8.1f -> {
                eye = EyeState.LookL
                crownTilt = -0.8f
            }
            p in 8.3f..9.5f -> {
                val honkNow = p in 8.55f..9.05f
                headDx = if (honkNow) 1f else 0.4f
                headDy = if (honkNow) -0.8f else 0f
                beakOpen = honkNow
                crownDy = if (honkNow) -0.8f else 0f
                glint = if (honkNow) 1 else -1
                if (honkNow) {
                    px(g, 21f, 6f, SIGNAL)
                    px(g, 22f, 5f, CROWN)
                }
            }
            p in 9.8f..11.8f -> {
                legL = if (p in 9.9f..10.5f) -1f else 0f
                legR = if (p in 11.0f..11.6f) -1f else 0f
                tailUp = if (p in 10.2f..10.6f) 1 else 0
            }
            p in 12.2f..13.4f -> {
                glint = ((p - 12.2f) / 0.4f).toInt().coerceIn(0, 2)
                if (proud) eye = EyeState.Happy
            }
        }

        drawGoose(
            g = g,
            by = if (breathe < -0.3f) -0.35f else 0f,
            headDx = headDx,
            headDy = headDy,
            beakOpen = beakOpen,
            eye = eye,
            wing = wing,
            tailUp = tailUp,
            legL = legL,
            legR = legR,
            crownDy = crownDy,
            crownTilt = crownTilt,
            glint = glint,
            t = t,
            gazeX = gazeX,
            gazeY = gazeY,
        )
    }

    private fun drawSleepGoose(
        g: ByteArray,
        t: Float,
        gazeX: Float = 0f,
        gazeY: Float = 0f,
    ) {
        val breathe = if (sin(t * 1.9f) > 0.35f) -1f else 0f
        val peeking = abs(gazeX) > 0.08f || abs(gazeY) > 0.08f
        drawRows(
            g,
            3f,
            14f + breathe * 0.5f,
            arrayOf(
                "WW          ",
                " WWWWWWWWWW ",
                "  WWDDDDWWWW",
                "  WWWDDDWWWW",
                "   WWWWWWWW ",
            ),
        )
        drawRows(
            g,
            11f,
            11f + breathe * 0.5f,
            arrayOf(
                " WWW ",
                "WWWWW",
                "WWWW ",
            ),
        )
        if (peeking) {
            val ex = (13.5f + gazeX * 1.2f).coerceIn(12f, 15f)
            val ey = (12f + breathe * 0.5f + gazeY * 0.8f).coerceIn(11f, 13f)
            px(g, ex, ey, OFF)
        } else {
            px(g, 13f, 12f + breathe * 0.5f, DIM)
            px(g, 14f, 12f + breathe * 0.5f, DIM)
        }
        for (dx in 0..3) px(g, 16f + dx, 12f + breathe * 0.5f, BEAK)
        for (dx in 0..2) px(g, 16f + dx, 13f + breathe * 0.5f, BEAK)
        drawCrown(g, 13f, 10f + breathe * 0.5f, tilt = 1f, glint = -1, color = CROWN)

        val zDrift = ((t * 1.4f) % 3f).toInt()
        drawRows(
            g,
            17f,
            (7 - zDrift).toFloat(),
            arrayOf(
                "DD ",
                " D ",
                " DD",
            ),
        )
        if (zDrift >= 1) {
            px(g, 21f, (4 - zDrift).toFloat(), SIGNAL)
            px(g, 22f, (4 - zDrift).toFloat(), SIGNAL)
            px(g, 22f, (5 - zDrift).toFloat(), SIGNAL)
        }
    }

    private fun drawSprintGoose(
        g: ByteArray,
        t: Float,
    ) {
        val run = sin(t * 18f)
        val bob = if (run > 0f) -1f else 0f
        drawRows(
            g,
            1f,
            12f + bob,
            arrayOf(
                "WW          ",
                " WWWWWWWWW  ",
                "  WWDDDDWWW ",
                "   WWDDDWWW ",
                "    WWWWWW  ",
            ),
        )
        for (x in 10..14) {
            px(g, x.toFloat(), 11f + bob, FG)
            px(g, x.toFloat(), 12f + bob, FG)
        }
        px(g, 11f, 13f + bob, FG)
        drawRows(
            g,
            14f,
            9f + bob,
            arrayOf(
                " WWW ",
                "WWWWW",
                "WWWWW",
                " WWW ",
            ),
        )
        px(g, 17f, 10f + bob, OFF)
        for (dx in 0..3) px(g, 19f + dx, 10f + bob, BEAK)
        for (dx in 0..2) px(g, 19f + dx, 11f + bob, BEAK)
        drawCrown(g, 16f, 8f + bob, tilt = -1f, glint = 1, color = CROWN)

        val s = (run * 2.1f).roundToInt().toFloat()
        px(g, 6f, 17f, BEAK)
        px(g, 6f + s, 18f, BEAK)
        px(g, 6f + s, 19f, BEAK)
        px(g, 7f + s, 19f, BEAK)
        px(g, 8f + s, 19f, BEAK)
        px(g, 9f, 17f, BEAK)
        px(g, 9f - s, 18f, BEAK)
        px(g, 9f - s, 19f, BEAK)
        px(g, 10f - s, 19f, BEAK)
        px(g, 11f - s, 19f, BEAK)

        val d = (t * 14f).toInt() % 4
        px(g, 3f - d, 20f, DIM)
        px(g, 1f, 19f - (d % 2), SIGNAL)
    }

    private fun drawGoose(
        g: ByteArray,
        bx: Float = 0f,
        by: Float = 0f,
        headDx: Float = 0f,
        headDy: Float = 0f,
        beakOpen: Boolean = false,
        eye: EyeState = EyeState.Normal,
        wing: WingMode = WingMode.Rest,
        tailUp: Int = 0,
        legL: Float = 0f,
        legR: Float = 0f,
        crownDx: Float = 0f,
        crownDy: Float = 0f,
        crownTilt: Float = 0f,
        glint: Int = -1,
        crownColor: Byte = CROWN,
        t: Float = 0f,
        gazeX: Float = 0f,
        gazeY: Float = 0f,
    ) {
        drawRows(
            g,
            4f + bx,
            14f + by,
            arrayOf(
                "WWWWWWWWWW",
                "WWDDDDWWWW",
                "WWWDDDDWWWW",
                " WWDDDDWWW ",
                "  WWWWWWW  ",
            ),
        )

        if (tailUp > 0) {
            drawRows(
                g,
                1f + bx,
                11f + by,
                arrayOf(
                    "WW   ",
                    " WWW ",
                    "  WWW",
                    "   WW",
                ),
            )
        } else {
            drawRows(
                g,
                2f + bx,
                12f + by,
                arrayOf(
                    "WW  ",
                    " WWW",
                    "  WW",
                ),
            )
        }

        when (wing) {
            WingMode.Rest -> Unit
            WingMode.Puff -> {
                drawRows(
                    g,
                    5f + bx,
                    13f + by,
                    arrayOf(
                        "WWWW ",
                        "WDDDW",
                        " DDDW",
                    ),
                )
            }
            WingMode.Flap -> {
                val fy = if (sin(t * 18f) > 0f) -1f else 0f
                drawRows(
                    g,
                    3f + bx,
                    10f + by + fy,
                    arrayOf(
                        "WWW   ",
                        " WWWW ",
                        "  WDDW",
                        "   DDW",
                    ),
                )
            }
            WingMode.Up -> {
                drawRows(
                    g,
                    1f + bx,
                    9f + by,
                    arrayOf(
                        "WW           ",
                        " WWW        W",
                        "  WWWD     WW",
                        "   WWDD   WW ",
                    ),
                )
            }
        }

        val hasGaze = abs(gazeX) > 0.08f || abs(gazeY) > 0.08f
        val hx = 12f + bx + headDx + if (hasGaze) gazeX * 0.9f else 0f
        val hy = 7f + by + headDy + if (hasGaze) gazeY * 0.6f else 0f
        val nx0 = 12.6f + bx
        val ny0 = 14.3f + by
        val mx = (nx0 + hx) * 0.5f - 1.3f
        val my = (ny0 + hy) * 0.5f + 0.3f
        for (i in 0..12) {
            val u = i / 12f
            val inv = 1f - u
            val cx = inv * inv * nx0 + 2f * inv * u * mx + u * u * (hx - 0.5f)
            val cy = inv * inv * ny0 + 2f * inv * u * my + u * u * (hy + 1.0f)
            px(g, cx, cy, FG)
            px(g, cx + 1f, cy, FG)
        }

        drawRows(
            g,
            hx - 2f,
            hy - 1f,
            arrayOf(
                " WWW ",
                "WWWWW",
                "WWWWW",
                " WWW ",
            ),
        )

        val ex = hx + 1f
        val ey = hy
        when (eye) {
            EyeState.Normal ->
                if (hasGaze) {
                    val gx = (ex + gazeX * 1.15f).coerceIn(hx - 1f, hx + 2f)
                    val gy = (ey + gazeY * 0.9f).coerceIn(hy - 1f, hy + 1f)
                    px(g, gx, gy, OFF)
                } else {
                    px(g, ex, ey, OFF)
                }
            EyeState.LookL -> px(g, hx - 1f, ey, OFF)
            EyeState.LookUp -> px(g, ex, ey - 1f, OFF)
            EyeState.Blink -> {
                px(g, ex - 1f, ey, DIM)
                px(g, ex, ey, DIM)
            }
            EyeState.Happy -> {
                px(g, ex - 1f, ey, OFF)
                px(g, ex, ey - 1f, OFF)
                px(g, ex + 1f, ey, OFF)
            }
            EyeState.X -> {
                px(g, ex, ey, ERROR)
                px(g, ex - 1f, ey - 1f, ERROR)
                px(g, ex + 1f, ey - 1f, ERROR)
            }
        }

        val bx0 = hx + 3f
        if (beakOpen) {
            px(g, bx0, hy, BEAK)
            px(g, bx0 + 1f, hy - 1f, BEAK)
            px(g, bx0 + 2f, hy - 1f, BEAK)
            px(g, bx0 + 3f, hy - 1f, BEAK)
            px(g, bx0, hy + 1f, BEAK)
            px(g, bx0 + 1f, hy + 2f, BEAK)
            px(g, bx0 + 2f, hy + 2f, BEAK)
        } else {
            for (dx in 0..3) px(g, bx0 + dx, hy, BEAK)
            for (dx in 0..2) px(g, bx0 + dx, hy + 1f, BEAK)
        }

        val ly = 19f + by
        drawLeg(g, 7f + bx, ly + legL)
        drawLeg(g, 11f + bx, ly + legR)

        drawCrown(g, hx + crownDx, hy - 2f + crownDy, crownTilt, glint, crownColor)
    }

    private fun drawLeg(
        g: ByteArray,
        x: Float,
        y: Float,
    ) {
        px(g, x, y, BEAK)
        px(g, x, y + 1f, BEAK)
        px(g, x, y + 2f, BEAK)
        px(g, x + 1f, y + 2f, BEAK)
        px(g, x + 2f, y + 2f, BEAK)
    }

    private fun drawCrown(
        g: ByteArray,
        cx: Float,
        cy: Float,
        tilt: Float,
        glint: Int,
        color: Byte,
    ) {
        val baseY = max(2f, cy)
        for (dx in -2..2) {
            val ty = (if (dx < 0) -0.5f else if (dx > 0) 0.5f else 0f) * tilt
            px(g, cx + dx, baseY + ty, color)
            px(g, cx + dx, baseY - 1f + ty, color)
            if (dx == -2 || dx == 0 || dx == 2) {
                val tipIdx = (dx + 2) / 2
                px(g, cx + dx, baseY - 2f + ty, if (glint == tipIdx) FG else color)
            }
        }
    }

    private fun drawRows(
        g: ByteArray,
        ox: Float,
        oy: Float,
        rows: Array<String>,
    ) {
        for (dy in rows.indices) {
            val row = rows[dy]
            for (dx in row.indices) {
                val c =
                    when (row[dx]) {
                        'W' -> FG
                        'D' -> DIM
                        'S' -> SIGNAL
                        'E' -> ERROR
                        'C' -> CROWN
                        'B' -> BEAK
                        else -> continue
                    }
                px(g, ox + dx, oy + dy, c)
            }
        }
    }

    private fun px(
        g: ByteArray,
        x: Float,
        y: Float,
        c: Byte,
    ) {
        val ix = x.roundToInt()
        val iy = y.roundToInt()
        if (ix in 0 until SIZE && iy in 0 until SIZE) g[iy * SIZE + ix] = c
    }

    private fun line(
        g: ByteArray,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        c: Byte,
    ) {
        val steps = max(max(abs(x1 - x0), abs(y1 - y0)), 1f).toInt() * 2
        for (i in 0..steps) {
            val u = i.toFloat() / steps
            px(g, x0 + (x1 - x0) * u, y0 + (y1 - y0) * u, c)
        }
    }

    private fun rect(
        g: ByteArray,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        c: Byte,
    ) {
        for (yy in y until y + h) {
            for (xx in x until x + w) {
                px(g, xx.toFloat(), yy.toFloat(), c)
            }
        }
    }
}
