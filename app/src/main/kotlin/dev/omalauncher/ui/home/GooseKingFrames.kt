package dev.omalauncher.ui.home

import androidx.annotation.StringRes
import dev.omalauncher.R
import dev.omalauncher.voice.Act
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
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

    fun render(
        state: GooseState,
        timeSec: Float,
        pokeElapsedSec: Float? = null,
        audioLevel: Float = 0f,
    ): ByteArray {
        val g = ByteArray(SIZE * SIZE)
        if (pokeElapsedSec != null && pokeElapsedSec in 0f..0.75f) {
            val sh = sin(pokeElapsedSec * 40f).roundToInt().toFloat()
            drawKingBase(
                g,
                bx = 9f + sh,
                by = 16f,
                hx = 13f + sh,
                hy = 7f,
                beakOpen = true,
                eyeState = EyeState.X,
                wingMode = WingMode.Flap,
                crownDy = -3f,
                crownTilt = sh,
                t = pokeElapsedSec,
            )
            px(g, 19f, 5f, SIGNAL)
            px(g, 20f, 4f, SIGNAL)
            px(g, 20f, 7f, SIGNAL)
            return g
        }

        val t = timeSec.coerceAtLeast(0f)
        val blink = (t % 4.0f) > 3.85f
        val lvl = audioLevel.coerceIn(0f, 1f)

        when (state) {
            GooseState.Off -> {
                ell(g, 11f, 17f, 5.5f, 3.2f, FG)
                ell(g, 13f, 14f, 2.5f, 2.2f, FG)
                px(g, 11f, 14f, DIM)
                px(g, 12f, 14f, DIM)
                px(g, 9f, 15f, SIGNAL)
                drawCrown(g, 14f, 11f, tilt = 1f, glint = false, accent = SIGNAL)
                px(g, 17f, 8f, DIM)
                px(g, 18f, 8f, DIM)
                px(g, 17f, 9f, DIM)
                px(g, 20f, 5f, DIM)
            }
            GooseState.Starting -> {
                val u = min(1f, (t % 2.4f) / 0.85f)
                val dropY =
                    if (u < 0.6f) {
                        val k = u / 0.6f
                        -8f * (1f - k * k)
                    } else {
                        -abs(sin((u - 0.6f) * 14f)) * 2.5f * (1f - u)
                    }
                val squash = if (u in 0.55f..0.72f) 1f else 0f
                drawKingBase(
                    g,
                    bx = 9f,
                    by = 16f + squash * 0.5f,
                    hx = 12f,
                    hy = 8f + squash,
                    beakOpen = u in 0.65f..0.85f,
                    wingMode = if (u > 0.6f) WingMode.Flap else WingMode.Rest,
                    crownDy = dropY,
                    crownGlint = u > 0.65f,
                    t = t,
                )
                if (u in 0.58f..0.9f) {
                    px(g, 8f, 4f, SIGNAL)
                    px(g, 16f, 4f, FG)
                    px(g, 12f, 1f, SIGNAL)
                }
            }
            GooseState.Ready -> {
                drawKingBase(
                    g,
                    bx = 9f,
                    by = 16f,
                    hx = 12f,
                    hy = 7.5f,
                    blink = blink,
                    crownGlint = false,
                    t = t,
                )
            }
            GooseState.Thinking -> {
                val scan = sin(t * 3.4f)
                val eye =
                    when {
                        scan > 0.35f -> EyeState.LookR
                        scan < -0.35f -> EyeState.LookL
                        else -> EyeState.Normal
                    }
                drawKingBase(g, bx = 9f, by = 16f, hx = 11.5f, hy = 6.5f, eyeState = eye, crownTilt = -0.6f, t = t)
                for (i in 0 until 3) {
                    val a = t * 3.6f + i * (2f * PI.toFloat() / 3f)
                    px(g, 11.5f + cos(a) * 5.2f, 3.2f + sin(a) * 1.6f, if (i == 0) SIGNAL else DIM)
                }
            }
            GooseState.Working -> {
                val step = sin(t * 13f)
                drawKingBase(
                    g,
                    bx = 9f,
                    by = 15.5f + if (step > 0f) -0.5f else 0f,
                    hx = 13f,
                    hy = 7.5f + if (step > 0f) -0.5f else 0.5f,
                    legL = if (step > 0f) -1f else 0f,
                    legR = if (step < 0f) -1f else 0f,
                    wingMode = WingMode.Flap,
                    crownDy = if (step > 0f) -0.6f else 0.4f,
                    t = t,
                )
                val prog = (t * 10f).toInt() % 16
                var i = 0
                while (i < 16) {
                    px(g, 4f + i, 22f, if (i <= prog) SIGNAL else DIM)
                    i += 2
                }
            }
            GooseState.Run -> {
                val run = sin(t * 20f)
                val bob = abs(run) * -0.8f
                ell(g, 7f, 14f + bob, 4.8f, 2.7f, FG)
                px(g, 1f, 13f + bob, FG)
                px(g, 2f, 12f + bob, FG)
                line(g, 10f, 13f + bob, 16f, 11f + bob, FG)
                line(g, 10f, 14f + bob, 16f, 12f + bob, FG)
                disk(g, 17f, 11f + bob, 2.1f, FG)
                px(g, 17.5f, 10.2f + bob, OFF)
                px(g, 19f, 11f + bob, SIGNAL)
                px(g, 20f, 11f + bob, SIGNAL)
                px(g, 21f, 11f + bob, SIGNAL)
                px(g, 19f, 12f + bob, SIGNAL)
                px(g, 20f, 12f + bob, SIGNAL)
                val wr = if (sin(t * 26f) > 0f) 1f else 0f
                px(g, 21f, 13f + bob, FG)
                px(g, 22f, 13f + bob, FG)
                px(g, 21f, 14f + bob, DIM)
                px(g, 22f, 14f + bob + wr, SIGNAL)
                drawCrown(g, 16f, 8f + bob, tilt = -0.8f, glint = true, accent = SIGNAL)
                val s = run * 2.2f
                line(g, 6f, 17f, 6f + s, 20f, SIGNAL)
                px(g, 7f + s, 20f, SIGNAL)
                line(g, 8f, 17f, 8f - s, 20f, SIGNAL)
                px(g, 9f - s, 20f, SIGNAL)
                val d = (t * 14f).toInt() % 4
                px(g, 3f - d, 20f, DIM)
                px(g, 1f, 19f - (d % 2), DIM)
            }
            GooseState.Read -> {
                val scanRow = (t * 3.2f).toInt() % 4
                drawKingBase(g, bx = 7f, by = 16f, hx = 11.5f, hy = 9f + scanRow * 0.35f, eyeState = EyeState.LookR, crownTilt = 0.4f, t = t)
                rect(g, 16, 6, 6, 10, DIM)
                rect(g, 17, 7, 4, 8, OFF)
                for (r in 0 until 4) {
                    val col = if (r == scanRow) SIGNAL else FG
                    val y = 8f + r * 2f
                    px(g, 17f, y, col)
                    px(g, 18f, y, col)
                    px(g, 19f, y, col)
                    if (r % 2 == 0) px(g, 20f, y, col)
                }
            }
            GooseState.Edit -> {
                val scrib = sin(t * 18f)
                drawKingBase(g, bx = 7f, by = 16f, hx = 11f + scrib * 0.7f, hy = 9f + cos(t * 18f) * 0.6f, crownDy = scrib * 0.4f, t = t)
                line(g, 14f, 10f + scrib * 0.5f, 17f, 12f + scrib, SIGNAL)
                rect(g, 18, 8, 4, 1, FG)
                rect(g, 18, 10, 3, 1, DIM)
                rect(g, 18, 12, 2 + ((t * 8f).toInt() % 3), 1, SIGNAL)
                rect(g, 18, 14, 4, 1, FG)
                if (sin(t * 22f) > 0.2f) px(g, 17f, 9f, FG)
            }
            GooseState.Write -> {
                val lines = ((t * 3.5f).toInt() % 5) + 1
                drawKingBase(g, bx = 7f, by = 16f, hx = 11f, hy = min(11f, 6f + lines * 0.8f), crownGlint = true, t = t)
                rect(g, 16, 5, 7, 13, DIM)
                rect(g, 17, 6, 5, 11, OFF)
                for (i in 0 until lines) {
                    val w = if (i == lines - 1) 1 + ((t * 14f).toInt() % 4) else 4
                    for (c in 0 until w) {
                        px(g, 17f + c, 7f + i * 2f, if (i == lines - 1 && c == w - 1) SIGNAL else FG)
                    }
                }
            }
            GooseState.Delete -> {
                val chomp = sin(t * 16f) > 0f
                val shake = sin(t * 24f) * 0.8f
                drawKingBase(g, bx = 7f, by = 16f, hx = 12f + shake, hy = 9f, beakOpen = chomp, wingMode = WingMode.Flap, crownTilt = shake * 0.5f, t = t)
                val p = (t * 8f) % 5f
                if (p < 3.5f) {
                    px(g, 16f + p, 9f - p * 0.6f, FG)
                    px(g, 17f + p * 0.8f, 11f + p * 0.5f, SIGNAL)
                    px(g, 16f + p * 1.1f, 10f, DIM)
                    px(g, 18f + p * 0.5f, 8f - p * 0.4f, SIGNAL)
                }
            }
            GooseState.Search -> {
                val sweep = sin(t * 3.8f) * 2.5f
                drawKingBase(g, bx = 7f, by = 16f, hx = 12f + sweep * 0.4f, hy = 11f, eyeState = EyeState.LookR, crownTilt = 0.5f, t = t)
                val mx = 17f + sweep * 0.6f
                val my = 14f
                for (a in 0 until 12) {
                    val ang = a * (2f * PI.toFloat() / 12f)
                    px(g, mx + cos(ang) * 2.3f, my + sin(ang) * 2.3f, SIGNAL)
                }
                line(g, mx + 2f, my + 2f, mx + 3.5f, my + 4f, DIM)
                if (abs(sweep) < 0.8f) px(g, mx, my, FG)
            }
            GooseState.SearchWeb -> {
                drawKingBase(g, bx = 10f, by = 17f, hx = 12f, hy = 9f, crownGlint = true, t = t)
                val phase = (t * 3.2f) % 3f
                for (ring in 0..2) {
                    val r = 2f + ((phase + ring) % 3f) * 2.2f
                    val col = if (r < 4.5f) SIGNAL else DIM
                    var a = -2.3f
                    while (a <= -0.85f) {
                        px(g, 12f + cos(a) * r, 5f + sin(a) * r, col)
                        a += 0.25f
                    }
                }
            }
            GooseState.Subtask -> {
                val bob = sin(t * 6f) * 0.4f
                drawKingBase(g, bx = 6f, by = 16f, hx = 9f, hy = 8f + bob, beakOpen = sin(t * 8f) > 0.3f, crownGlint = true, t = t)
                val gx = 17f + sin(t * 7f) * 2.2f
                val gy = 17f + abs(sin(t * 14f)) * -1.4f
                disk(g, gx, gy, 1.8f, FG)
                disk(g, gx + 1f, gy - 2f, 1.1f, FG)
                px(g, gx + 2.5f, gy - 2f, SIGNAL)
                px(g, gx - 0.5f, gy + 2f, SIGNAL)
                px(g, gx + 1f, gy + 2f, SIGNAL)
                val u = (t * 2.4f) % 1f
                px(g, 12f + u * (gx - 12f), 10f + u * (gy - 12f) - sin(u * PI.toFloat()) * 3f, SIGNAL)
            }
            GooseState.Plan -> {
                val doneCount = (t * 1.8f).toInt() % 4
                val nod = if (sin(t * 5f) > 0.5f) 0.8f else 0f
                drawKingBase(g, bx = 7f, by = 16f, hx = 10.5f, hy = 8.5f + nod, t = t)
                rect(g, 16, 5, 7, 13, DIM)
                rect(g, 17, 6, 5, 11, OFF)
                for (i in 0 until 3) {
                    val y = 8f + i * 3f
                    px(g, 17f, y, if (i < doneCount) SIGNAL else DIM)
                    px(g, 19f, y, FG)
                    px(g, 20f, y, FG)
                    px(g, 21f, y, FG)
                }
            }
            GooseState.Tool -> {
                val turn = sin(t * 12f)
                drawKingBase(g, bx = 7f, by = 16f, hx = 11f, hy = 8.5f + turn * 0.4f, wingMode = WingMode.Flap, t = t)
                val wx = 17f
                val wy = 10f
                val a = t * 6f
                line(g, wx - cos(a) * 3f, wy - sin(a) * 3f, wx + cos(a) * 3f, wy + sin(a) * 3f, FG)
                px(g, wx + cos(a) * 3.5f, wy + sin(a) * 3.5f, SIGNAL)
                px(g, wx - cos(a) * 3.5f, wy - sin(a) * 3.5f, DIM)
                if (sin(t * 18f) > 0.4f) {
                    px(g, wx, wy - 4f, SIGNAL)
                    px(g, wx + 3f, wy - 2f, FG)
                }
            }
            GooseState.Ask -> {
                val tap = if (sin(t * 9f) > 0.3f) -1f else 0f
                drawKingBase(g, bx = 8f, by = 16f, hx = 11.5f, hy = 8f, legR = tap, crownGlint = true, t = t)
                rect(g, 15, 9, 3, 2, SIGNAL)
                px(g, 16f, 10f, FG)
                rect(g, 20, 3, 2, 5, SIGNAL)
                rect(g, 20, 10, 2, 2, SIGNAL)
            }
            GooseState.Question -> {
                val tilt = sin(t * 3.5f) * 0.7f
                drawKingBase(g, bx = 8f, by = 16f, hx = 11f + tilt, hy = 8.5f, crownDx = 1f, crownTilt = 1f, blink = blink, t = t)
                val qy = 2f + (sin(t * 4f) * 0.8f).roundToInt()
                px(g, 18f, qy + 1f, SIGNAL)
                px(g, 19f, qy, SIGNAL)
                px(g, 20f, qy, SIGNAL)
                px(g, 21f, qy + 1f, SIGNAL)
                px(g, 21f, qy + 2f, SIGNAL)
                px(g, 20f, qy + 3f, SIGNAL)
                px(g, 19f, qy + 4f, SIGNAL)
                px(g, 19f, qy + 6f, SIGNAL)
            }
            GooseState.Text -> {
                val honk = sin(t * 14f) > 0f
                val h = if (honk) 1f else 0f
                drawKingBase(g, bx = 7f, by = 16f, hx = 10.5f + h * 0.6f, hy = 8.5f - h * 0.5f, beakOpen = honk, crownDy = -h * 0.4f, t = t)
                val wp = (t * 4.5f) % 3f
                for (k in 0..1) {
                    val d = 1f + ((wp + k * 1.5f) % 3f) * 2.2f
                    val col = if (d < 3.5f) SIGNAL else FG
                    var a = -0.8f
                    while (a <= 0.8f) {
                        px(g, 14f + cos(a) * d, 8.5f + sin(a) * d, col)
                        a += 0.35f
                    }
                }
            }
            GooseState.Done -> {
                val jump = abs(sin(t * 7.2f))
                val crownLag = abs(sin(t * 7.2f - 0.55f))
                val yOff = -jump * 3.2f
                drawKingBase(
                    g,
                    bx = 11f,
                    by = 16f + yOff,
                    hx = 12f,
                    hy = 8.5f + yOff,
                    beakOpen = jump > 0.4f,
                    eyeState = EyeState.Happy,
                    wingMode = WingMode.Up,
                    crownDy = (jump - crownLag) * 3.2f - 0.5f,
                    crownGlint = true,
                    t = t,
                )
                val fw = (t * 8f).toInt() % 4
                val stars = arrayOf(2 to 2, 21 to 2, 3 to 6, 20 to 6, 1 to 12, 22 to 12, 6 to 1, 17 to 1)
                stars.forEachIndexed { idx, (sx, sy) ->
                    if ((idx + fw) % 2 == 0) px(g, sx.toFloat(), sy.toFloat(), if (idx % 2 == 0) SIGNAL else FG)
                }
            }
            GooseState.Cancelled -> {
                val sigh = sin(t * 2.2f) * 0.5f
                drawKingBase(g, bx = 10f, by = 16.5f, hx = 13.5f, hy = 11f + sigh, blink = true, crownDx = 1f, crownDy = 0.5f, crownTilt = 1.2f, t = t)
            }
            GooseState.Retrying -> {
                val shake = sin(t * 22f) * 1.4f
                drawKingBase(
                    g,
                    bx = 10f,
                    by = 16f,
                    hx = 12f + shake,
                    hy = 8.5f,
                    crownDx = -shake * 0.7f,
                    crownDy = -abs(shake) * 0.8f,
                    crownTilt = shake * 0.6f,
                    t = t,
                )
                val a0 = t * 7f
                for (i in 0 until 6) {
                    val a = a0 + i * 0.42f
                    px(g, 19f + cos(a) * 2.6f, 5f + sin(a) * 2.6f, if (i > 3) SIGNAL else DIM)
                }
            }
            GooseState.Failed -> {
                val tremble = sin(t * 36f) * 0.8f
                val crownHover = -3.5f + sin(t * 10f) * 0.8f
                drawKingBase(
                    g,
                    bx = 9f + tremble,
                    by = 16.5f,
                    hx = 13f + tremble,
                    hy = 9f,
                    beakOpen = true,
                    eyeState = EyeState.X,
                    wingMode = WingMode.Flap,
                    crownDy = crownHover,
                    crownTilt = sin(t * 14f) * 1.2f,
                    accent = ERROR,
                    t = t,
                )
                if (sin(t * 18f) > -0.2f) {
                    px(g, 1f, 1f, ERROR)
                    px(g, 2f, 2f, ERROR)
                    px(g, 22f, 1f, ERROR)
                    px(g, 21f, 2f, ERROR)
                    px(g, 1f, 22f, ERROR)
                    px(g, 22f, 22f, ERROR)
                    px(g, 19f, 8f, ERROR)
                    px(g, 21f, 7f, ERROR)
                    px(g, 20f, 10f, ERROR)
                }
            }
            GooseState.Listening -> {
                val lean = 0.6f + lvl * 1.1f
                drawKingBase(
                    g,
                    bx = 7f,
                    by = 16f,
                    hx = 10.5f + lean,
                    hy = 8f - lvl * 0.8f,
                    eyeState = EyeState.LookR,
                    crownTilt = 0.4f,
                    crownGlint = lvl > 0.25f,
                    t = t,
                )
                val bars = intArrayOf(17, 19, 21)
                bars.forEachIndexed { idx, bxCol ->
                    val wave = abs(sin(t * (7f + idx * 2.3f) + idx))
                    val half = (1f + (lvl * 4.5f + wave * 1.8f)).roundToInt().coerceIn(1, 5)
                    for (dy in -half..half) {
                        px(g, bxCol.toFloat(), (9 + dy).toFloat(), if (abs(dy) <= 1 || lvl > 0.3f) SIGNAL else DIM)
                    }
                }
            }
            GooseState.Speaking -> {
                val active = if (lvl > 0.05f) lvl > 0.14f else sin(t * 15f) > 0f
                val h = if (active) 1f else 0f
                drawKingBase(
                    g,
                    bx = 7f,
                    by = 16f,
                    hx = 10.5f + h * 0.6f,
                    hy = 8.2f - h * 0.5f,
                    beakOpen = active,
                    crownDy = -h * 0.45f,
                    crownGlint = active,
                    t = t,
                )
                val wp = (t * 5.2f) % 3f
                for (k in 0..1) {
                    val d = 1.2f + ((wp + k * 1.5f) % 3f) * (2.0f + lvl * 1.2f)
                    val col = if (d < 4.0f) SIGNAL else FG
                    var a = -0.85f
                    while (a <= 0.85f) {
                        px(g, 14.5f + cos(a) * d, 8.5f + sin(a) * d, col)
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

    private enum class EyeState { Normal, Happy, LookL, LookR, X }

    private enum class WingMode { Rest, Flap, Up }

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

    private fun disk(
        g: ByteArray,
        cx: Float,
        cy: Float,
        r: Float,
        c: Byte,
    ) {
        val r2 = r * r
        for (y in floor(cy - r).toInt()..ceil(cy + r).toInt()) {
            for (x in floor(cx - r).toInt()..ceil(cx + r).toInt()) {
                val dx = x - cx
                val dy = y - cy
                if (dx * dx + dy * dy <= r2) px(g, x.toFloat(), y.toFloat(), c)
            }
        }
    }

    private fun ell(
        g: ByteArray,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        c: Byte,
    ) {
        for (y in floor(cy - ry).toInt()..ceil(cy + ry).toInt()) {
            for (x in floor(cx - rx).toInt()..ceil(cx + rx).toInt()) {
                val dx = (x - cx) / rx
                val dy = (y - cy) / ry
                if (dx * dx + dy * dy <= 1f) px(g, x.toFloat(), y.toFloat(), c)
            }
        }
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

    private fun drawCrown(
        g: ByteArray,
        cx: Float,
        cy: Float,
        tilt: Float,
        glint: Boolean,
        accent: Byte,
    ) {
        val pts =
            arrayOf(
                -2 to 0, -1 to 0, 0 to 0, 1 to 0, 2 to 0,
                -2 to -1, 0 to -1, 2 to -1,
                -2 to -2, 0 to -2, 2 to -2,
            )
        for ((dx, dy) in pts) {
            val ty = dy + if (dx < 0) -tilt else if (dx > 0) tilt else 0f
            px(g, cx + dx, cy + ty, if (glint && dx == 0 && dy == -2) FG else accent)
        }
    }

    private fun drawKingBase(
        g: ByteArray,
        bx: Float = 8f,
        by: Float = 16f,
        hx: Float = 12f,
        hy: Float = 7f,
        beakOpen: Boolean = false,
        blink: Boolean = false,
        eyeState: EyeState = EyeState.Normal,
        legL: Float = 0f,
        legR: Float = 0f,
        wingMode: WingMode = WingMode.Rest,
        crownDx: Float = 0f,
        crownDy: Float = 0f,
        crownTilt: Float = 0f,
        crownGlint: Boolean = false,
        accent: Byte = SIGNAL,
        t: Float = 0f,
    ) {
        px(g, bx - 5f, by - 1f, FG)
        px(g, bx - 6f, by - 2f, FG)
        px(g, bx - 5f, by, DIM)

        ell(g, bx, by, 4.6f, 3.1f, FG)
        when (wingMode) {
            WingMode.Rest -> {
                line(g, bx - 2f, by, bx + 1f, by, DIM)
                line(g, bx - 3f, by + 1f, bx, by + 1f, DIM)
            }
            WingMode.Flap -> {
                val fy = if (sin(t * 18f) > 0f) -2f else 0f
                ell(g, bx - 1f, by - 2f + fy, 2.8f, 1.5f, FG)
                line(g, bx - 3f, by - 2f + fy, bx, by - 1f + fy, DIM)
            }
            WingMode.Up -> {
                line(g, bx - 3f, by - 1f, bx - 7f, by - 5f, FG)
                line(g, bx - 2f, by - 1f, bx - 6f, by - 4f, FG)
                line(g, bx - 3f, by, bx - 6f, by - 3f, DIM)
                line(g, bx + 3f, by - 1f, bx + 7f, by - 5f, FG)
                line(g, bx + 2f, by - 1f, bx + 6f, by - 4f, FG)
            }
        }

        val nx0 = bx + 2.4f
        val ny0 = by - 1.5f
        val mx = (nx0 + hx) * 0.5f + 0.6f
        val my = (ny0 + hy) * 0.5f + 0.8f
        for (i in 0..10) {
            val u = i / 10f
            val inv = 1f - u
            val cx = inv * inv * nx0 + 2f * inv * u * mx + u * u * hx
            val cy = inv * inv * ny0 + 2f * inv * u * my + u * u * hy
            disk(g, cx, cy, 1.25f, FG)
        }

        disk(g, hx, hy, 2.35f, FG)

        val bxStart = hx + 2f
        if (beakOpen) {
            px(g, bxStart, hy - 1f, accent)
            px(g, bxStart + 1f, hy - 1f, accent)
            px(g, bxStart + 2f, hy - 2f, accent)
            px(g, bxStart, hy + 1f, accent)
            px(g, bxStart + 1f, hy + 1f, accent)
            px(g, bxStart + 2f, hy + 1f, accent)
        } else {
            px(g, bxStart, hy, accent)
            px(g, bxStart + 1f, hy, accent)
            px(g, bxStart + 2f, hy, accent)
            px(g, bxStart, hy + 1f, accent)
            px(g, bxStart + 1f, hy + 1f, accent)
        }

        val ex = hx + when (eyeState) {
            EyeState.LookL -> -1f
            EyeState.LookR -> 1f
            else -> 0.6f
        }
        val ey = hy - 0.5f
        when {
            eyeState == EyeState.X -> {
                px(g, hx, hy, accent)
                px(g, hx + 1f, hy - 1f, accent)
                px(g, hx - 1f, hy - 1f, accent)
            }
            eyeState == EyeState.Happy -> {
                px(g, ex - 0.6f, ey, OFF)
                px(g, ex + 0.6f, ey, OFF)
                px(g, ex, ey - 1f, OFF)
            }
            blink -> {
                px(g, ex - 0.5f, ey, DIM)
                px(g, ex + 0.5f, ey, DIM)
            }
            else -> px(g, ex, ey, OFF)
        }

        val lx1 = bx - 1f
        val lx2 = bx + 2f
        val lyBase = by + 3f
        px(g, lx1, lyBase + legL, accent)
        px(g, lx1, lyBase + 1f + legL, accent)
        px(g, lx1 + 1f, lyBase + 1f + legL, accent)
        px(g, lx2, lyBase + legR, accent)
        px(g, lx2, lyBase + 1f + legR, accent)
        px(g, lx2 + 1f, lyBase + 1f + legR, accent)

        drawCrown(g, hx + crownDx, hy - 3f + crownDy, crownTilt, crownGlint, accent)
    }
}
