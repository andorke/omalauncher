package dev.omalauncher.ui.home.openui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun OpenUiPair(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier.fillMaxWidth()) { children, constraints ->
        val first = children.first()
        val second = children.getOrNull(1)
        val gap = 8.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val trailing = second?.measure(loose)
        val reserved = if (trailing == null) 0 else trailing.width + gap
        val stacked = trailing != null && first.maxIntrinsicWidth(Constraints.Infinity) > loose.maxWidth - reserved
        val available = if (stacked) loose.maxWidth else loose.maxWidth - reserved
        val leading = first.measure(loose.copy(maxWidth = available))
        val below = leading.height + 4.dp.roundToPx()
        val width = constraints.constrainWidth(if (stacked) maxOf(leading.width, trailing?.width ?: 0) else leading.width + reserved)
        val height = constraints.constrainHeight(if (stacked) below + checkNotNull(trailing).height else maxOf(leading.height, trailing?.height ?: 0))
        layout(width, height) {
            leading.placeRelative(0, if (stacked) 0 else (height - leading.height) / 2)
            if (trailing != null) {
                if (stacked) trailing.placeRelative(0, below)
                else trailing.placeRelative(width - trailing.width, (height - trailing.height) / 2)
            }
        }
    }
}

@Composable
internal fun OpenUiGrid(
    columns: Int,
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    indicatorPosition: () -> Float = { 0f },
    indicator: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            content()
            indicator?.invoke()
        },
    ) { children, constraints ->
        val cells = if (indicator == null) children else children.dropLast(1)
        if (cells.isEmpty()) return@Layout layout(constraints.minWidth, constraints.minHeight) {}
        val spacing = gap.roundToPx()
        val limit = columns.coerceIn(1, cells.size)
        val preferred = if (limit == 1 && constraints.hasBoundedWidth) 0 else {
            cells.maxOf { it.maxIntrinsicWidth(Constraints.Infinity) }
        }
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else {
            val barWidth = preferred.coerceIn(44.dp.roundToPx(), 128.dp.roundToPx())
            maxOf(constraints.minWidth, (barWidth + spacing) * limit - spacing)
        }
        val count = if (constraints.hasBoundedWidth) {
            ((width + spacing) / (preferred.coerceAtMost(width) + spacing).coerceAtLeast(1)).coerceIn(1, limit)
        } else limit
        val slot = (width - spacing * (count - 1)) / count
        val items = cells.map { it.measure(Constraints.fixedWidth(slot)) }
        val rows = (items.size + count - 1) / count
        val heights = IntArray(rows)
        items.forEachIndexed { index, item ->
            val row = index / count
            heights[row] = maxOf(heights[row], item.height)
        }
        val marker = if (indicator == null) null else {
            val tallest = heights.max()
            heights.fill(tallest)
            children.last().measure(Constraints.fixed(slot, tallest))
        }
        val height = heights.sum() + spacing * (rows - 1)
        layout(width, constraints.constrainHeight(height)) {
            if (marker != null) {
                val pos = indicatorPosition().coerceIn(0f, items.lastIndex.toFloat())
                val start = pos.toInt()
                val end = minOf(start + 1, items.lastIndex)
                fun interpolate(a: Int, b: Int, step: Int) = ((a + (b - a) * (pos - start)) * step).roundToInt()
                marker.placeRelative(
                    interpolate(start % count, end % count, slot + spacing),
                    interpolate(start / count, end / count, marker.height + spacing),
                )
            }
            var top = 0
            items.forEachIndexed { index, item ->
                item.placeRelative(index % count * (slot + spacing), top + (heights[index / count] - item.height) / 2)
                if (index % count == count - 1) top += heights[index / count] + spacing
            }
        }
    }
}
