package dev.omalauncher.system.devicecontrol

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object ScreenScale {
    private const val LARGE_CONTAINER_RATIO = 0.60
    private const val PASSWORD_MASK = "•••"
    private const val MAX_LABEL_CHARS = 160

    fun factor(
        w: Int,
        h: Int,
        maxEdge: Int = 1568,
        maxMp: Double = 1.1,
    ): Float {
        if (w <= 0 || h <= 0 || maxEdge <= 0 || maxMp <= 0.0) return 1.0f
        val longEdge = max(w, h).toDouble()
        val edgeScale = min(1.0, maxEdge.toDouble() / longEdge)
        val totalPixels = w.toDouble() * h.toDouble()
        val maxPixels = maxMp * 1_000_000.0
        val mpScale = if (totalPixels > maxPixels) sqrt(maxPixels / totalPixels) else 1.0
        return min(edgeScale, mpScale).toFloat()
    }

    fun toDevice(
        x: Int,
        y: Int,
        scale: Float,
    ): Pair<Int, Int> {
        if (scale <= 0f || !scale.isFinite()) return x to y
        return (x / scale).roundToInt() to (y / scale).roundToInt()
    }

    internal fun isLargeContainer(
        bounds: ScreenBounds,
        screenArea: Long,
    ): Boolean = screenArea > 0L && !bounds.isEmpty && bounds.area.toDouble() / screenArea.toDouble() > LARGE_CONTAINER_RATIO

    fun formatTree(
        nodes: Map<Int, UiNode>,
        scale: Float,
        screenArea: Long,
    ): String {
        if (nodes.isEmpty()) return ""
        val effectiveScale = if (scale > 0f && scale.isFinite()) scale else 1.0f
        return nodes.entries
            .sortedBy { it.key }
            .joinToString("\n") { (index, node) ->
                formatNodeLine(index, node, effectiveScale, screenArea)
            }
    }

    private fun formatNodeLine(
        index: Int,
        node: UiNode,
        scale: Float,
        screenArea: Long,
    ): String {
        val sb = StringBuilder()
        sb.append('[').append(index).append("] ")
        sb.append(node.role.ifBlank { "View" })

        val shownText =
            if (node.isPassword) {
                PASSWORD_MASK
            } else {
                sanitizeLabel(node.text)
            }
        val shownDesc =
            sanitizeLabel(node.desc)?.takeIf { desc ->
                if (node.isPassword) desc != node.text else desc != shownText
            }
        if (shownText != null) sb.append(" \"").append(shownText).append('"')
        if (shownDesc != null) sb.append(" desc=\"").append(shownDesc).append('"')

        val shortId = node.viewId?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }
        if (shortId != null) sb.append(" #").append(shortId)

        val flags = buildList {
            if (node.clickable) add("click")
            if (node.editable) add("edit")
            if (node.scrollable) add("scroll")
            node.checked?.let { add("checked=$it") }
        }
        if (flags.isNotEmpty()) sb.append(" (").append(flags.joinToString(",")).append(')')

        val mx = (node.bounds.x * scale).roundToInt()
        val my = (node.bounds.y * scale).roundToInt()
        val mw = (node.bounds.w * scale).roundToInt()
        val mh = (node.bounds.h * scale).roundToInt()
        sb.append(" [").append(mx).append(',').append(my).append(',').append(mx + mw).append(',').append(my + mh).append(']')

        if (isLargeContainer(node.bounds, screenArea)) {
            sb.append(" ⚠ large container")
        }
        return sb.toString()
    }

    private fun sanitizeLabel(raw: String?): String? =
        raw?.replace('\n', ' ')?.replace('\r', ' ')?.replace('\t', ' ')?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_LABEL_CHARS)
}
