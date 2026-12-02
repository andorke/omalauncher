package dev.omalauncher.system

import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool

sealed interface UiAction {
    data object Tree : UiAction

    data class Tap(
        val x: Float,
        val y: Float,
    ) : UiAction

    data class Click(
        val query: String,
    ) : UiAction

    data class Text(
        val value: String,
    ) : UiAction

    data class Swipe(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val durationMs: Long,
    ) : UiAction

    data class Key(
        val name: String,
    ) : UiAction

    data class Wait(
        val query: String,
        val timeoutMs: Long,
    ) : UiAction
}

data class UiNodeSnapshot(
    val text: String,
    val desc: String,
    val id: String,
    val cls: String,
    val bounds: List<Int>,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
) {
    fun toValue(): Value =
        Obj(
            mapOf(
                "text" to Str(text),
                "desc" to Str(desc),
                "id" to Str(id),
                "cls" to Str(cls),
                "bounds" to Lst(bounds.map { Num(it.toDouble()) }),
                "clickable" to bool(clickable),
                "editable" to bool(editable),
                "scrollable" to bool(scrollable),
            ),
        )
}

object PhoneControlContract {
    const val MAX_NODES = 300
    const val DEFAULT_SWIPE_MS = 300L
    const val MIN_SWIPE_MS = 50L
    const val MAX_SWIPE_MS = 5_000L
    const val DEFAULT_WAIT_MS = 5_000L
    const val MIN_WAIT_MS = 250L
    const val MAX_WAIT_MS = 30_000L
    private val VALID_KEYS = setOf("back", "home", "recents", "notifications", "quick_settings")

    fun parse(args: List<String>): UiAction? =
        when (args.firstOrNull()) {
            "tree" -> if (args.size == 1) UiAction.Tree else null
            "tap" -> {
                val x = args.getOrNull(1)?.toFloatOrNull() ?: return null
                val y = args.getOrNull(2)?.toFloatOrNull() ?: return null
                if (args.size == 3 && x >= 0f && y >= 0f) UiAction.Tap(x, y) else null
            }
            "click" -> args.drop(1).joinToString(" ").trim().takeIf { it.isNotEmpty() }?.let(UiAction::Click)
            "text" -> args.drop(1).joinToString(" ").takeIf { it.isNotEmpty() }?.let(UiAction::Text)
            "swipe" -> {
                if (args.size !in 5..6) return null
                val x1 = args[1].toFloatOrNull() ?: return null
                val y1 = args[2].toFloatOrNull() ?: return null
                val x2 = args[3].toFloatOrNull() ?: return null
                val y2 = args[4].toFloatOrNull() ?: return null
                val ms = args.getOrNull(5)?.toLongOrNull() ?: DEFAULT_SWIPE_MS
                if (x1 < 0f || y1 < 0f || x2 < 0f || y2 < 0f) return null
                UiAction.Swipe(x1, y1, x2, y2, ms.coerceIn(MIN_SWIPE_MS, MAX_SWIPE_MS))
            }
            "key" -> {
                val name = args.getOrNull(1)?.lowercase()?.takeIf { args.size == 2 && it in VALID_KEYS } ?: return null
                UiAction.Key(name)
            }
            "wait" -> {
                if (args.size !in 2..3) return null
                val query = args[1].trim().takeIf { it.isNotEmpty() } ?: return null
                val ms = args.getOrNull(2)?.toLongOrNull() ?: DEFAULT_WAIT_MS
                UiAction.Wait(query, ms.coerceIn(MIN_WAIT_MS, MAX_WAIT_MS))
            }
            else -> null
        }

    fun capNodes(
        nodes: List<UiNodeSnapshot>,
        maxNodes: Int = MAX_NODES,
    ): Pair<List<UiNodeSnapshot>, Boolean> =
        if (nodes.size > maxNodes) nodes.take(maxNodes) to true else nodes to false
}
