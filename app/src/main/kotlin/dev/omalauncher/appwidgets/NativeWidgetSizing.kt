package dev.omalauncher.appwidgets

import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FACE_PAGE
import kotlin.math.ceil

data class NativeWidgetGrid(
    val columns: Int,
    val rows: Int,
    val cellWidth: Float,
    val cellHeight: Float,
    val paddingWidth: Float = 0f,
    val paddingHeight: Float = 0f,
) {
    val valid get() = columns > 0 && rows > 0 && cellWidth > 0 && cellHeight > 0
}

data class NativeWidgetDimensions(
    val minWidth: Int,
    val minHeight: Int,
    val minResizeWidth: Int = 0,
    val minResizeHeight: Int = 0,
    val maxResizeWidth: Int = 0,
    val maxResizeHeight: Int = 0,
    val targetWidth: Int = 0,
    val targetHeight: Int = 0,
    val horizontal: Boolean = false,
    val vertical: Boolean = false,
) {
    fun initial(grid: NativeWidgetGrid): Pair<Int, Int>? {
        if (!grid.valid) return null
        val (minW, minH) = minimum(grid)
        if (minW > grid.columns || minH > grid.rows) return null
        val preferredW = if (targetWidth > 0) targetWidth else cells(minWidth, grid.paddingWidth, grid.cellWidth)
        val preferredH = if (targetHeight > 0) targetHeight else cells(minHeight, grid.paddingHeight, grid.cellHeight)
        val rawW = maxOf(minW, preferredW)
        val rawH = maxOf(minH, preferredH)
        val maxW = if (horizontal) maximum(maxResizeWidth, grid.paddingWidth, grid.cellWidth, minW, grid.columns) else grid.columns
        val maxH = if (vertical) maximum(maxResizeHeight, grid.paddingHeight, grid.cellHeight, minH, grid.rows) else grid.rows
        val width = if (horizontal) rawW.coerceIn(minW, maxW) else rawW
        val height = if (vertical) rawH.coerceIn(minH, maxH) else rawH
        return (width to height).takeIf { width <= grid.columns && height <= grid.rows }
    }

    fun minimum(grid: NativeWidgetGrid) =
        cells(if (horizontal && minResizeWidth > 0) minResizeWidth else minWidth, grid.paddingWidth, grid.cellWidth) to
            cells(if (vertical && minResizeHeight > 0) minResizeHeight else minHeight, grid.paddingHeight, grid.cellHeight)

    fun fits(cell: Cell, grid: NativeWidgetGrid): Boolean {
        if (!grid.valid) return false
        val (w, h) = minimum(grid)
        return cell.w >= w && cell.h >= h && cell.w <= grid.columns && cell.h <= grid.rows
    }

    fun resize(current: Cell, proposed: Cell, grid: NativeWidgetGrid): Cell {
        if (!grid.valid) return current
        val (minW, minH) = minimum(grid)
        if (minW > grid.columns || minH > grid.rows) return current
        val maxW = maximum(maxResizeWidth, grid.paddingWidth, grid.cellWidth, minW, grid.columns)
        val maxH = maximum(maxResizeHeight, grid.paddingHeight, grid.cellHeight, minH, grid.rows)
        val width = if (horizontal) proposed.w.coerceIn(minW, maxW) else current.w
        val height = if (vertical) proposed.h.coerceIn(minH, maxH) else current.h
        val x = if (horizontal && proposed.x != current.x) current.right - width else current.x
        val y = if (vertical && proposed.y != current.y) current.bottom - height else current.y
        return Cell(x.coerceIn(0, (grid.columns - width).coerceAtLeast(0)), y.coerceIn(0, (grid.rows - height).coerceAtLeast(0)), width, height)
    }

    private fun cells(dp: Int, padding: Float, cell: Float) = if (cell <= 0f) 1 else ceil((dp + padding) / cell).toInt().coerceAtLeast(1)

    private fun maximum(dp: Int, padding: Float, cell: Float, minimum: Int, available: Int): Int =
        if (dp <= 0 || cell <= 0f) available else ((dp + padding) / cell).toInt().coerceIn(minimum, available)
}

data class NativeWidgetPlacement(val page: Int, val cell: Cell)

fun nativeWidgetConflicts(native: List<Pair<String, Cell>>, occupied: List<Cell>): List<String> {
    val taken = occupied.toMutableList()
    return native.mapNotNull { (key, cell) ->
        if (taken.any(cell::overlaps)) key else null.also { taken += cell }
    }
}

fun nativeWidgetPlacement(
    source: Int,
    pages: List<Int>,
    size: Pair<Int, Int>,
    grid: NativeWidgetGrid,
    face: (Int) -> Boolean,
    occupied: (Int) -> List<Cell>,
    preferred: NativeWidgetPlacement? = null,
): NativeWidgetPlacement? {
    val (width, height) = size
    if (!grid.valid || width !in 1..grid.columns || height !in 1..grid.rows) return null
    val start = if (source in pages || (source <= FACE_PAGE && !face(source))) listOf(source) else emptyList()
    val after = pages.filter { it > source }.sorted()
    val ordered = (start + after).ifEmpty { pages.filter { it >= 1 }.sorted() }
    val last = maxOf(1, (pages.maxOrNull() ?: 0) + 1)
    for (page in (ordered + last).distinct()) {
        if (face(page)) continue
        val taken = if (page in pages) occupied(page) else emptyList()
        preferred?.takeIf {
            it.page == page && it.cell.x >= 0 && it.cell.y >= 0 && it.cell.right <= grid.columns && it.cell.bottom <= grid.rows && taken.none(it.cell::overlaps)
        }?.let { return it }
        for (y in 0..grid.rows - height) for (x in 0..grid.columns - width) {
            val cell = Cell(x, y, width, height)
            if (taken.none(cell::overlaps)) return NativeWidgetPlacement(page, cell)
        }
    }
    return null
}
