package dev.omalauncher.ui.home

import androidx.annotation.StringRes
import dev.omalauncher.R
import kotlin.random.Random

enum class GooseEasterEgg(
    val number: Int,
    val emoji: String,
    val durationMs: Long,
    @param:StringRes val quoteRes: Int,
) {
    FootKnock(1, "🦶", 1_750L, R.string.goose_egg_1),
    FaceScanner(2, "🔬", 1_950L, R.string.goose_egg_2),
    CrownJuggle(3, "👑", 1_900L, R.string.goose_egg_3),
    ZeroGFlip(4, "🪐", 1_950L, R.string.goose_egg_4),
    RaveMode(5, "🎧", 2_050L, R.string.goose_egg_5),
    MatrixDodge(6, "🕶️", 1_950L, R.string.goose_egg_6),
    GlassSmoosh(7, "😴", 2_050L, R.string.goose_egg_7),
    HackerTerminal(8, "💻", 2_050L, R.string.goose_egg_8),
    BubblePop(9, "🫧", 2_750L, R.string.goose_egg_9),
    GoldenLegend(10, "✨", 2_150L, R.string.goose_egg_10),
}

class GooseEasterEggBag(
    private val random: Random = Random.Default,
) {
    private val queue = ArrayDeque<GooseEasterEgg>()
    private var last: GooseEasterEgg? = null
    private var firstPick = true
    private val seen = LinkedHashSet<GooseEasterEgg>()

    val discoveredCount: Int get() = seen.size

    fun markPlayed(egg: GooseEasterEgg) {
        firstPick = false
        last = egg
        seen += egg
    }

    fun next(): GooseEasterEgg {
        val picked =
            if (firstPick) {
                firstPick = false
                GooseEasterEgg.FootKnock
            } else {
                if (queue.isEmpty()) refill()
                queue.removeFirst()
            }
        last = picked
        seen += picked
        return picked
    }

    private fun refill() {
        val pool = GooseEasterEgg.entries.toMutableList()
        pool.shuffle(random)
        if (pool.size > 1 && pool.first() == last) {
            val swap = pool.removeAt(0)
            pool.add(swap)
        }
        queue.addAll(pool)
    }
}

@StringRes
internal fun resolveGoosePokeQuoteRes(
    state: GooseState,
    combo: Int,
): Int {
    val tier = combo.coerceIn(1, 3)
    return when (state) {
        GooseState.Off, GooseState.Ready ->
            when (tier) {
                1 -> R.string.goose_poke_sleep_1
                2 -> R.string.goose_poke_sleep_2
                else -> R.string.goose_poke_sleep_3
            }
        GooseState.Thinking, GooseState.Search, GooseState.SearchWeb, GooseState.Plan, GooseState.Read ->
            when (tier) {
                1 -> R.string.goose_poke_think_1
                2 -> R.string.goose_poke_think_2
                else -> R.string.goose_poke_think_3
            }
        GooseState.Edit, GooseState.Write, GooseState.Run, GooseState.Delete, GooseState.Working, GooseState.Tool, GooseState.Subtask ->
            when (tier) {
                1 -> R.string.goose_poke_code_1
                2 -> R.string.goose_poke_code_2
                else -> R.string.goose_poke_code_3
            }
        GooseState.Ask, GooseState.Question ->
            when (tier) {
                1 -> R.string.goose_poke_ask_1
                2 -> R.string.goose_poke_ask_2
                else -> R.string.goose_poke_ask_3
            }
        GooseState.Done ->
            when (tier) {
                1 -> R.string.goose_poke_done_1
                2 -> R.string.goose_poke_done_2
                else -> R.string.goose_poke_done_3
            }
        GooseState.Failed, GooseState.Cancelled ->
            when (tier) {
                1 -> R.string.goose_poke_error_1
                2 -> R.string.goose_poke_error_2
                else -> R.string.goose_poke_error_3
            }
        else -> R.string.goose_quote_poke
    }
}
