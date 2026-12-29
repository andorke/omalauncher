package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.widgets.Cell
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

internal enum class DeckHandle { Left, Right, Bottom }

internal data class DeckLimits(val cols: Int, val rows: Int, val minWidth: Int, val minHeight: Int) {
    val maxHeight = (rows - 1).coerceAtLeast(minHeight)
    val auto = Cell(0, 0, cols, (rows - 2).coerceIn(minHeight, maxHeight))

    fun clamp(c: Cell): Cell {
        val w = c.w.coerceIn(minWidth, cols)
        return Cell(c.x.coerceIn(0, cols - w), 0, w, c.h.coerceIn(minHeight, maxHeight))
    }

    fun drag(c: Cell, edge: DeckHandle, count: Int, others: List<Cell>): Cell {
        var result = c
        val step = count.sign
        repeat(abs(count).coerceAtMost(maxOf(cols, rows))) {
            val next = when (edge) {
                DeckHandle.Left -> result.copy(x = result.x + step, w = result.w - step)
                DeckHandle.Right -> result.copy(w = result.w + step)
                DeckHandle.Bottom -> result.copy(h = result.h + step)
            }
            if (next != clamp(next) || others.any(next::overlaps)) return result
            result = next
        }
        return result
    }
}

internal fun DrawScope.selectionHandles(r: IntRect, handles: List<Offset>, ink: Color, fill: Color) {
    drawRect(ink, Offset(r.left.toFloat(), r.top.toFloat()),
        androidx.compose.ui.geometry.Size(r.width.toFloat(), r.height.toFloat()), style = Stroke(3.dp.toPx()))
    for (p in handles) {
        drawCircle(fill, 9.dp.toPx(), p)
        drawCircle(ink, 7.dp.toPx(), p)
    }
}

@Composable
internal fun DeckEditor(
    area: IntRect,
    limits: DeckLimits,
    normal: Cell,
    occupied: List<Cell>,
    cellW: Float,
    cellH: Float,
    preview: (Cell?) -> Unit,
    commit: (Cell?) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val current by rememberUpdatedState(commit)
    val neighbors by rememberUpdatedState(occupied)
    val label = stringResource(R.string.deck_resize)
    val reset = stringResource(R.string.deck_reset)
    fun close() { editing = false; preview(null) }
    BackHandler(editing) { close() }
    DisposableEffect(Unit) { onDispose { preview(null) } }
    val center = IntOffset(area.center.x, area.bottom)
    val range = with(density) { 24.dp.roundToPx() }
    if (!editing) {
        Box(Modifier.absoluteOffset { center - IntOffset(with(density) { 64.dp.roundToPx() }, range / 3) }
            .size(128.dp, 12.dp).semantics {
                contentDescription = label
                onLongClick(label) { editing = true; true }
            }.pointerInput(Unit) { detectTapGestures(onLongPress = { editing = true }) })
        return
    }
    val edges = DeckHandle.entries.filter { edge -> edge == DeckHandle.Bottom ||
        listOf(-1, 1).any { limits.drag(normal, edge, it, occupied) != normal } }
    fun position(edge: DeckHandle) = when (edge) {
        DeckHandle.Left -> IntOffset(area.left, area.center.y)
        DeckHandle.Right -> IntOffset(area.right, area.center.y)
        DeckHandle.Bottom -> center
    }
    val color = MaterialTheme.colorScheme.primary
    val fill = MaterialTheme.colorScheme.surface
    val active = edges.map { position(it).let { p -> Offset(p.x.toFloat(), p.y.toFloat()) } }
    val header = with(density) { 76.dp.roundToPx() }.coerceAtMost(area.height / 2)
    Box(Modifier.fillMaxSize().padding(top = with(density) { (area.top + header).toDp() })
        .pointerInput(Unit) { detectTapGestures { close() } })
    Canvas(Modifier.fillMaxSize()) {
        selectionHandles(area, active, color, fill)
    }
    val directions = listOf(-1, 1)
    fun move(edge: DeckHandle, step: Int) = limits.drag(normal, edge, step, occupied)
    for (edge in edges) key(edge) {
        val anchor = position(edge)
        Box(Modifier.absoluteOffset { anchor - IntOffset(range, range) }.size(48.dp)
            .systemGestureExclusion().semantics {
                contentDescription = label
                stateDescription = "${normal.w} × ${normal.h}"
                customActions = directions.mapNotNull { dir ->
                    val n = move(edge, dir)
                    if (n == normal) null else CustomAccessibilityAction("${n.w} × ${n.h}") { current(n); true }
                }
            }.pointerInput(edge, normal, limits, occupied) {
                var delta = 0f
                var candidate = normal
                var snapped = 0
                try {
                    detectDragGestures(
                        onDragStart = { delta = 0f; snapped = 0; candidate = normal },
                        onDragCancel = { preview(null) },
                        onDragEnd = {
                            if (candidate != normal && neighbors == occupied) current(candidate)
                            preview(null)
                        },
                    ) { change, distance ->
                        change.consume()
                        delta += if (edge == DeckHandle.Bottom) distance.y / cellH else distance.x / cellW
                        if (abs(delta - snapped) >= .58f) {
                            snapped = delta.roundToInt()
                            candidate = move(edge, snapped)
                            preview(candidate)
                        }
                    }
                } finally {
                    preview(null)
                }
            })
    }
    val room = occupied.none(limits.auto::overlaps)
    Surface(
        modifier = Modifier.absoluteOffset { IntOffset(area.left, area.top + header) }
            .width(with(density) { area.width.toDp() }).padding(8.dp),
        shape = MaterialTheme.shapes.extraLarge,
        tonalElevation = 6.dp,
    ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            for (step in directions) {
                val n = move(DeckHandle.Bottom, step)
                TextButton(onClick = { current(n) }, enabled = n != normal) {
                    Text(if (step > 0) "+" else "−", Modifier.semantics { contentDescription = "${n.w} × ${n.h}" })
                }
            }
            TextButton(onClick = { current(null); close() }, enabled = room) {
                Text(if (room) reset else stringResource(R.string.deck_blocked))
            }
        }
    }
}
