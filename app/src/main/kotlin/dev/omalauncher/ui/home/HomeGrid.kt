package dev.omalauncher.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.CompositionLocalProvider
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.widgets.render.LocalHomeCovered
import dev.omalauncher.widgets.render.LocalLongPressClaim
import dev.omalauncher.widgets.render.LongPressClaim
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.foundation.pager.PagerState
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.zIndex
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.isFacePage
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.NativeWidgetItem
import dev.omalauncher.widgets.WidgetLayout
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import androidx.compose.ui.unit.toOffset
import kotlinx.coroutines.launch
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.frame

@Immutable
private class Grid(
    val width: Int,
    height: Int,
    val gap: Int,
    val pad: GridPad,
    val cols: Int,
    val turned: Boolean = false,
    portraitRows: Int? = null,
    used: Int = 0,
    val per: Int = 1,
) {
    val height = height

    private val across = width - pad.left - pad.right + gap
    private val down = height - pad.top - pad.bottom + gap

    val rows = maxOf(if (turned) portraitRows ?: squareRows(down, across, cols) else squareRows(across, down, cols), used)

    val cellW = across / (if (turned) rows else cols).toFloat()
    val cellH = down / (if (turned) cols else rows).toFloat()

    fun rect(c: Cell) =
        if (turned) {
            rect(c.y, c.x, c.bottom, c.right)
        } else {
            rect(c.x, c.y, c.right, c.bottom)
        }

    fun rect(
        item: HomeItem,
        c: Cell,
    ) = if (item.isFace) IntRect(0, 0, width, height) else rect(c)

    private fun rect(
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
    ) = IntRect(
        (pad.left + x0 * cellW).roundToInt(),
        (pad.top + y0 * cellH).roundToInt(),
        (pad.left + x1 * cellW - gap).roundToInt(),
        (pad.top + y1 * cellH - gap).roundToInt(),
    )

    fun fit(
        c: Cell,
        item: HomeItem,
    ): Cell {
        val w = if (item.resizable || item is NativeWidgetItem) c.w.coerceIn(1, cols) else 1
        val h = if (item.resizable || item is NativeWidgetItem) c.h.coerceIn(1, rows) else 1
        return Cell(c.x.coerceIn(0, cols - w), c.y.coerceIn(0, rows - h), w, h)
    }

    fun colLine(p: Offset) = (if (turned) line(p.y, pad.top, cellH) else line(p.x, pad.left, cellW)).coerceIn(0, cols)

    fun rowLine(p: Offset) = (if (turned) line(p.x, pad.left, cellW) else line(p.y, pad.top, cellH)).coerceIn(0, rows)

    private fun line(
        px: Float,
        start: Int,
        cell: Float,
    ) = ((px - start + gap / 2f) / cell).roundToInt()

    fun edges(e: Edges) = if (turned) Edges(left = e.top, top = e.left, right = e.bottom, bottom = e.right) else e

    fun side(p: Offset) = (p.x / width).toInt().coerceIn(0, per - 1)

    fun local(
        p: Offset,
        side: Int,
    ) = p - Offset((side * width).toFloat(), 0f)

    fun screen(
        r: IntRect,
        side: Int,
    ) = r.translate(side * width, 0)
}

private fun squareRows(
    short: Int,
    long: Int,
    cols: Int,
) = if (short <= 0) 1 else (long / (short / cols.toFloat())).toInt().coerceIn(1, MAX_CELL_ASPECT * cols)

private const val MAX_CELL_ASPECT = 4

private fun WidgetLayout.placed(
    items: List<HomeItem>,
    g: Grid,
): List<Pair<HomeItem, Cell>> {
    val owner = owner(items)?.key
    return items.mapNotNull { item -> if (item.key == owner) item to Cell(0, 0, g.cols, g.rows) else cell(item.key)?.let { item to g.fit(it, item) } }
}

@Immutable
internal data class GridPad(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

internal fun IntRect.has(p: Offset) = p.x >= left && p.x < right && p.y >= top && p.y < bottom

private data class Edges(
    val left: Boolean,
    val top: Boolean,
    val right: Boolean,
    val bottom: Boolean,
) {
    val any get() = left || top || right || bottom
}

/** Android's back gesture claims the outermost strip of the screen's side edges. */
private fun edgesAt(
    rect: IntRect,
    p: Offset,
    grab: Int,
    sideGrab: Int,
): Edges {
    val inY = p.y > rect.top - grab && p.y < rect.bottom + grab
    val inX = p.x > rect.left - grab && p.x < rect.right + grab
    val gx = minOf(sideGrab, rect.width / 3)
    val gy = minOf(grab, rect.height / 3)
    return Edges(
        left = inY && p.x > rect.left - grab && p.x < rect.left + gx,
        top = inX && p.y > rect.top - grab && p.y < rect.top + gy,
        right = inY && p.x < rect.right + grab && p.x > rect.right - gx,
        bottom = inX && p.y < rect.bottom + grab && p.y > rect.bottom - gy,
    )
}

internal class Carry(
    val item: HomeItem,
    val from: Int,
    val cell: Cell,
    val grab: Offset,
)

@Stable
internal class Arrange {
    var carry by mutableStateOf<Carry?>(null)

    var finger by mutableStateOf(Offset.Zero)

    var page by mutableStateOf(0)
    var preview by mutableStateOf<Cell?>(null)
    var swapWith by mutableStateOf<String?>(null)

    var grouping by mutableStateOf(false)

    var folder by mutableStateOf<String?>(null)

    var handoverClosing by mutableStateOf(false)

    var handoverOpening by mutableStateOf(false)

    var naming by mutableStateOf(false)

    var bar by mutableStateOf<IntRect?>(null)

    var holding by mutableStateOf(false)

    fun drop() {
        carry = null
        preview = null
        swapWith = null
        grouping = false
    }
}

internal fun computeDeckHeightPx(
    baseHeightPx: Int,
    maxAboveKeyboardPx: Int?,
    minDeckPx: Int,
): Int {
    val bounded = if (maxAboveKeyboardPx != null) minOf(baseHeightPx, maxAboveKeyboardPx) else baseHeightPx
    return bounded.coerceAtLeast(minDeckPx)
}

@Composable
internal fun HomeGrid(
    pager: PagerState,
    keepClear: GridPad,
    slots: List<List<Int>>,
    full: (Int) -> Boolean,
    itemsOn: (Int) -> List<HomeItem>,
    layout: WidgetLayout,
    arrange: Arrange,
    selected: String?,
    locked: Boolean,
    onSelect: (String?) -> Unit,
    render: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    actions: @Composable (HomeItem) -> Unit,
    onLongPressEmpty: () -> Unit,
    feed: @Composable (Int) -> Unit,
    invite: @Composable () -> Unit,
    onNoRoom: (HomeItem) -> Unit,
    onMove: (HomeItem, Int) -> Unit,
    onGroup: (Shortcut, HomeItem) -> Unit,
    onReorder: (Shortcut, String?) -> Unit,
    onRenameFolder: (Folder, String) -> Unit,
    onGeometry: () -> Unit = {},
    modifier: Modifier = Modifier,
    room: Dp = 0.dp,
    turned: Boolean = false,
    side: HomeSide? = null,
    per: Int = 1,
    deckPage: Int? = null,
    deckMode: AgentDeckMode = AgentDeckMode.Split,
    imeBottomPx: () -> Int = { 0 },
    promptBarPx: Int = 0,
    deckSlot: (@Composable (Modifier) -> Unit)? = null,
    folderLift: MutableFloatState? = null,
    folderTargets: FolderTapTargets? = null,
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val claims = remember { LongPressClaim() }
    val latestRender by rememberUpdatedState(render)
    val tiles = remember { HashMap<String, MovableTile>() }
    val tile: @Composable (HomeItem, Modifier, Boolean) -> Unit =
        remember {
            { item, modifier, selected ->
                // Moved, a tile whose page the pager set aside brought its deactivated nodes along, and Compose crashed
                // measuring or updating them (Play, 0.12.1).
                val held = tiles[item.key]?.takeUnless { it.setAside }
                val t = held ?: MovableTile { t, i, m, s -> latestRender(i, m.then(TileAttached(t)), s) }.also { tiles[item.key] = it }
                t.content(item, modifier, selected)
            }
        }
    val latestSlots by rememberUpdatedState(slots)
    val latestItemsOn by rememberUpdatedState(itemsOn)
    LaunchedEffect(tiles) {
        snapshotFlow { latestSlots.flatten().flatMap(latestItemsOn).flatMapTo(HashSet()) { listOf(it.key) + (it as? Folder)?.apps?.map { a -> a.key }.orEmpty() } }
            .collect { tiles.keys.retainAll(it) }
    }

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val gap = with(density) { HomeGap.roundToPx() }
        val outer = with(density) { EdgeGap.roundToPx() }
        val pad =
            GridPad(
                left = keepClear.left + if (side == HomeSide.Left) gap else outer,
                top = keepClear.top + outer,
                right = keepClear.right + if (side == HomeSide.Right) gap else outer,
                bottom = keepClear.bottom + with(density) { room.roundToPx() } + if (side == null) gap else outer,
            )
        val height = constraints.maxHeight
        val width = constraints.maxWidth / per
        val window = LocalWindowInfo.current.containerSize
        val windowSize = "${minOf(window.width, window.height)}x${maxOf(window.width, window.height)}"
        val used by remember(slots, itemsOn, layout) {
            derivedStateOf { slots.flatten().flatMap(itemsOn).maxOfOrNull { item -> layout.cell(item.key)?.let { if (item.resizable || item is NativeWidgetItem) it.bottom else it.y + 1 } ?: 0 } ?: 0 }
        }
        val cols = layout.columns
        val grid =
            remember(width, height, gap, pad, cols, turned, windowSize, used, per) {
                Grid(width, height, gap, pad, cols, turned, if (turned) layout.portraitRows(windowSize) else null, used, per)
            }
        val wide =
            remember(grid, constraints.maxWidth) {
                if (per == 1) grid else Grid(constraints.maxWidth, height, gap, pad, cols, turned, if (turned) layout.portraitRows(windowSize) else null, grid.rows)
            }
        val splitFolderRows = 2
        val minDeckPx = with(density) { 210.dp.roundToPx() }
        val splitFolderH = (splitFolderRows * (grid.cellW * 1.02f).roundToInt() + gap).coerceIn(1, ((height - pad.top - pad.bottom - minDeckPx).coerceAtLeast(1)))
        val splitGridTop = (height - pad.bottom - splitFolderH).coerceAtLeast(pad.top + minDeckPx + gap)
        val deckGridPad =
            when (deckMode) {
                AgentDeckMode.Split -> pad.copy(top = splitGridTop)
                AgentDeckMode.Full -> pad
            }
        val deckGrid =
            remember(width, height, gap, deckGridPad, cols, turned, windowSize, deckMode, per, deckPage) {
                if (deckPage == null || per != 1 || turned) {
                    null
                } else {
                    Grid(width, height, gap, deckGridPad, cols, false, null, if (deckMode == AgentDeckMode.Split) splitFolderRows else 0, per)
                }
            }
        val baseDeckHeight =
            when (deckMode) {
                AgentDeckMode.Split -> (splitGridTop - gap - pad.top).coerceAtLeast(minDeckPx)
                AgentDeckMode.Full -> (height - pad.bottom - pad.top).coerceAtLeast(minDeckPx)
            }
        val animatedBaseDeckHeight = animateFloatAsState(baseDeckHeight.toFloat(), MotionSpecs.DeckSheetSpring, label = "deckHeight")
        val navBottomPx = (keepClear.bottom - promptBarPx).coerceAtLeast(0)
        val deckHeightProvider: () -> Int = {
            val ime = imeBottomPx()
            val maxAboveKeyboardPx =
                if (ime > 0) {
                    (height - maxOf(navBottomPx, ime) - promptBarPx - gap - pad.top).coerceAtLeast(minDeckPx)
                } else {
                    null
                }
            computeDeckHeightPx(animatedBaseDeckHeight.value.roundToInt(), maxAboveKeyboardPx, minDeckPx)
        }
        val deckRectProvider: (() -> IntRect)? =
            if (deckPage != null && deckSlot != null && deckGrid != null) {
                { IntRect(pad.left, pad.top, (width - pad.right).coerceAtLeast(pad.left + 1), pad.top + deckHeightProvider()) }
            } else {
                null
            }
        val latestDeck by rememberUpdatedState(Triple(deckPage, deckGrid, deckRectProvider))
        if (!turned) SideEffect { layout.setPortraitRows(windowSize, grid.rows) }
        SideEffect {
            layout.geometry = Triple(grid.cellW, grid.cellH, gap)
            layout.pageSize = wide.width to wide.height
            layout.turned = turned
            layout.nativeReserved = if (deckPage != null && deckRectProvider != null) {
                val bottom = deckRectProvider().bottom
                val rows = kotlin.math.ceil((bottom - grid.pad.top) / grid.cellH).toInt().coerceIn(0, grid.rows)
                mapOf(deckPage to listOf(Cell(0, 0, grid.cols, rows)))
            } else emptyMap()
            onGeometry()
        }
        val grab = with(density) { 20.dp.roundToPx() }
        val sideGrab = with(density) { 36.dp.roundToPx() }
        val edge = with(density) { 28.dp.roundToPx() }
        val current by rememberUpdatedState(Triple(slots, grid to wide, selected))
        val latestSafe by rememberUpdatedState(keepClear.top to pad.bottom)
        val badgeBounds = remember { HashMap<String, Rect>() }
        val rootOriginRef = remember { arrayOf(Offset.Zero) }
        val hiddenFolderKey = remember { mutableStateOf<String?>(null) }
        // The gesture below outlives recomposition.
        val lockedNow by rememberUpdatedState(locked)

        fun placedOn(
            page: Int,
            g: Grid,
        ) = layout.placed(itemsOn(page), g)

        fun pagesAt(
            slot: Int,
            slots: List<List<Int>>,
        ) = slots.getOrElse(slot) { listOf(1) }

        fun gridFor(
            shown: List<Int>,
            grids: Pair<Grid, Grid>,
            dPage: Int? = deckPage,
            dGrid: Grid? = deckGrid,
        ) = when {
            shown.size == 1 && full(shown[0]) -> grids.second
            shown.size == 1 && dPage != null && dGrid != null && shown[0] == dPage -> dGrid
            else -> grids.first
        }

        fun sideOf(
            key: String?,
            shown: List<Int>,
        ) = if (key == null) -1 else shown.indexOfFirst { page -> itemsOn(page).any { it.key == key } }

        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { rootOriginRef[0] = it.positionInRoot() }
                .pointerInput(Unit) {
                    suspend fun AwaitPointerEventScope.moveDrag(
                        downId: PointerId,
                        start: Offset,
                        item: HomeItem,
                        cell: Cell,
                        from: Int,
                        origin: IntRect,
                        folder: FolderGeometry? = null,
                    ): Boolean {
                        val inFolder = (item as? Shortcut)?.folder != null
                        val hold = start - Offset(origin.left.toFloat(), origin.top.toFloat())
                        var moved = false
                        var position = start
                        var atEdgeSince = 0L
                        var sorting = folder
                        var aim = -1
                        var aimSince = 0L
                        var outSince = 0L
                        while (true) {
                            val waiting = atEdgeSince > 0 || aimSince > 0 || outSince > 0
                            val event = withTimeoutOrNull(if (waiting) 50L else Long.MAX_VALUE) { awaitPointerEvent(PointerEventPass.Initial) }
                            if (event != null) {
                                val c = event.changes.firstOrNull { it.id == downId } ?: break
                                c.consume()
                                if (!c.pressed) break
                                position = c.position
                            }
                            if (!moved && (position - start).getDistance() > viewConfiguration.touchSlop) {
                                moved = true
                                arrange.carry = Carry(item, from, cell, hold)
                            }
                            if (!moved) continue
                            arrange.finger = position
                            val now = SystemClock.uptimeMillis()
                            val fg = sorting
                            if (fg != null) {
                                if (fg.panel.has(position)) {
                                    outSince = 0L
                                    val apps = (itemsOn(from).firstOrNull { it.key == (item as Shortcut).folder } as? Folder)?.apps.orEmpty()
                                    val to = apps.indices.minByOrNull { (fg.app(it).center.toOffset() - position).getDistanceSquared() } ?: continue
                                    when {
                                        to == apps.indexOfFirst { it.key == item.key } -> aimSince = 0L
                                        to != aim || aimSince == 0L -> aimSince = now
                                        now - aimSince > REORDER_MS -> {
                                            onReorder(item as Shortcut, apps.filter { it.key != item.key }.getOrNull(to)?.key)
                                            aimSince = 0L
                                        }
                                    }
                                    aim = to
                                    continue
                                }
                                aimSince = 0L
                                if (outSince == 0L) outSince = now
                                if (now - outSince <= FOLDER_EXIT_MS) continue
                                arrange.folder = null
                                sorting = null
                                outSince = 0L
                            }
                            val edgeSide = if (position.x < edge) -1 else if (position.x > size.width - edge) 1 else 0
                            when {
                                edgeSide == 0 -> atEdgeSince = 0L
                                atEdgeSince == 0L -> atEdgeSince = now
                                now - atEdgeSince > PAGE_TURN_MS && !pager.isScrollInProgress -> {
                                    val next = pager.currentPage + edgeSide
                                    if (next in 0 until pager.pageCount) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        scope.launch { pager.animateScrollToPage(next) }
                                    }
                                    atEdgeSince = now + PAGE_TURN_MS
                                }
                            }
                            val (slots, grids) = current
                            val (dPage, dGrid, _) = latestDeck
                            val over = pagesAt(pager.targetPage, slots)
                            val g = if (item is NativeWidgetItem) gridFor(over, grids) else gridFor(over, grids, dPage, dGrid)
                            val side = g.side(position)
                            val at = g.local(position, side)
                            val page = over.getOrNull(side)
                            if (page == null) {
                                arrange.page = from
                                arrange.preview = null
                                arrange.swapWith = null
                                arrange.grouping = false
                                continue
                            }
                            arrange.page = page
                            val others = placedOn(page, g).filter { it.first.key != item.key }
                            val under = others.lastOrNull { (o, r) -> g.rect(o, r).has(at) }
                            val groups = item is Shortcut && (under?.first is Shortcut || under?.first is Folder)
                            val target = under?.takeIf { item !is NativeWidgetItem && it.first !is NativeWidgetItem && (groups || (!inFolder && !item.isFace && !it.first.isFace)) }
                            val onlyFaces = isFacePage(page) && !item.isFace
                            arrange.grouping = groups
                            arrange.swapWith = target?.first?.key
                            arrange.preview =
                                if (onlyFaces) {
                                    null
                                } else if (under != null) {
                                    target?.second
                                } else {
                                    val x = g.colLine(at - hold).coerceIn(0, (g.cols - cell.w).coerceAtLeast(0))
                                    val y = g.rowLine(at - hold).coerceIn(0, (g.rows - cell.h).coerceAtLeast(0))
                                    Cell(x, y, cell.w, cell.h).takeIf { n -> others.none { it.second.overlaps(n) } && (item !is NativeWidgetItem || layout.nativeReserved[page].orEmpty().none { it.overlaps(n) }) }
                                }
                        }
                        val page = arrange.page
                        val target = arrange.swapWith?.let { key -> itemsOn(page).firstOrNull { it.key == key } }
                        val drop = arrange.preview
                        val grouping = arrange.grouping
                        arrange.drop()
                        when {
                            target != null && grouping && moved -> onGroup(item as Shortcut, target)
                            target != null ->
                                layout.cell(target.key)?.let { other ->
                                    layout.set(target.key, cell)
                                    layout.set(item.key, other)
                                    if (page != from) {
                                        onMove(target, from)
                                        onMove(item, page)
                                    }
                                }
                            drop != null && moved -> {
                                if (!item.isFace) layout.set(item.key, drop)
                                if (page != from || inFolder) onMove(item, page)
                            }
                        }
                        layout.save()
                        return moved
                    }

                    suspend fun AwaitPointerEventScope.awaitLongPress(
                        downId: PointerId,
                        start: Offset,
                    ) = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == downId } ?: return@withTimeoutOrNull
                            if (!c.pressed || (c.position - start).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull
                        }
                    } == null

                    suspend fun AwaitPointerEventScope.trackUntilUp(
                        downId: PointerId,
                        onMove: (Offset) -> Unit = {},
                    ): Offset? {
                        while (true) {
                            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == downId } ?: return null
                            c.consume()
                            if (!c.pressed) return c.position
                            onMove(c.position)
                        }
                    }

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val start = down.position
                        if (lockedNow) return@awaitEachGesture
                        val (slots, grids, sel) = current
                        val (dPage, dGrid, dRectProvider) = latestDeck
                        val dRect = dRectProvider?.invoke()
                        val shown = pagesAt(pager.currentPage, slots)
                        val baseGrid = gridFor(shown, grids)
                        val baseSide = baseGrid.side(start)
                        val nativeHit = shown.getOrNull(baseSide)?.let { p -> placedOn(p, baseGrid).any { (i, c) -> i is NativeWidgetItem && baseGrid.rect(i, c).has(baseGrid.local(start, baseSide)) } } == true
                        val nativeSelected = shown.any { p -> itemsOn(p).any { it.key == sel && it is NativeWidgetItem } }
                        val g = if (nativeHit || nativeSelected) baseGrid else gridFor(shown, grids, dPage, dGrid)
                        val side = g.side(start)
                        val page = shown.getOrElse(side) { shown[0] }
                        val at = g.local(start, side)
                        val placed = if (side < shown.size) placedOn(page, g) else emptyList()

                        val folderSide = sideOf(arrange.folder, shown)
                        val folderPage = shown.getOrNull(folderSide)
                        val open = folderPage?.let { p -> itemsOn(p).firstOrNull { it.key == arrange.folder } as? Folder }
                        if (open == null) arrange.folder = null
                        if (open == null && sel == null && page == dPage && dRect != null && dRect.has(start)) return@awaitEachGesture
                        if (open != null && folderPage != null) {
                            val baseGrid = grids.first
                            val sourceGrid = if (folderPage == dPage && dGrid != null) dGrid else baseGrid
                            val folderOrigin =
                                badgeBounds[open.key]?.translate(-rootOriginRef[0].x, -rootOriginRef[0].y)?.center
                                    ?: layout.cell(open.key)?.let { cell ->
                                        val r = sourceGrid.screen(sourceGrid.rect(open, sourceGrid.fit(cell, open)), folderSide.coerceAtLeast(0))
                                        Offset((r.left + r.right) / 2f, (r.top + r.bottom) / 2f)
                                    }
                            val (safeTopNow, safeBottomNow) = latestSafe
                            val fg =
                                FolderGeometry(
                                    width = size.width,
                                    height = baseGrid.height,
                                    cellW = baseGrid.cellW,
                                    cellH = baseGrid.cellH,
                                    gap = baseGrid.gap,
                                    count = open.apps.size,
                                    density = this,
                                    anchor = folderOrigin,
                                    safeTop = safeTopNow,
                                    safeBottom = safeBottomNow,
                                )
                            val renameLift = if (arrange.naming && imeBottomPx() > 0) {
                                (fg.panel.bottom + 16.dp.roundToPx() - (size.height - imeBottomPx())).coerceAtLeast(0)
                            } else 0
                            val visiblePanel = IntRect(fg.panel.left, fg.panel.top - renameLift, fg.panel.right, fg.panel.bottom - renameLift)
                            if (!visiblePanel.has(start) && arrange.bar?.has(start) != true) {
                                down.consume()
                                var moved = false
                                val released = trackUntilUp(down.id) { position ->
                                    if ((position - start).getDistance() > viewConfiguration.touchSlop) moved = true
                                }
                                if (released != null && !moved) {
                                    arrange.naming = false
                                    onSelect(null)
                                    val rootPoint = start + rootOriginRef[0]
                                    val switched = folderTargets?.openAt(rootPoint, 48.dp.toPx(), "grid:${open.key}") == true
                                    if (!switched) arrange.folder = null
                                }
                                return@awaitEachGesture
                            }
                            if (arrange.naming) {
                                if (visiblePanel.has(start)) return@awaitEachGesture
                                down.consume()
                                arrange.naming = false
                                trackUntilUp(down.id)
                                return@awaitEachGesture
                            }
                            if (fg.header.has(start)) return@awaitEachGesture
                            val hit = open.apps.indices.firstOrNull { fg.app(it).has(start) }
                            if (open.apps.any { it.key == sel }) {
                                if (arrange.bar?.has(start) == true) return@awaitEachGesture
                                down.consume()
                                if (hit != null && open.apps[hit].key == sel) {
                                    arrange.holding = true
                                    val moved =
                                        try {
                                            moveDrag(down.id, start, open.apps[hit], Cell(0, 0, 1, 1), folderPage, fg.app(hit), fg)
                                        } finally {
                                            arrange.holding = false
                                        }
                                    if (moved) onSelect(null)
                                } else {
                                    onSelect(null)
                                    trackUntilUp(down.id)
                                }
                                return@awaitEachGesture
                            }
                            if (hit == null) {
                                down.consume()
                                if (!fg.panel.has(start)) arrange.folder = null
                                trackUntilUp(down.id)
                                return@awaitEachGesture
                            }
                            if (!awaitLongPress(down.id, start)) return@awaitEachGesture
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            arrange.holding = true
                            val moved =
                                try {
                                    moveDrag(down.id, start, open.apps[hit], Cell(0, 0, 1, 1), folderPage, fg.app(hit), fg)
                                } finally {
                                    arrange.holding = false
                                }
                            if (!moved) onSelect(open.apps[hit].key)
                            return@awaitEachGesture
                        }

                        val selSide = sideOf(sel, shown)
                        val selectedItem = shown.getOrNull(selSide)?.let { p -> placedOn(p, g).firstOrNull { it.first.key == sel } }
                        val selAt = g.local(start, selSide.coerceAtLeast(0))
                        if (selectedItem != null && arrange.bar?.has(selAt) == true) return@awaitEachGesture
                        if (selectedItem != null) {
                            down.consume()
                            val (item, cell) = selectedItem
                            arrange.holding = true
                            try {
                                val rect = g.rect(item, cell)
                                val edges = if (item.resizable) g.edges(edgesAt(rect, selAt, grab, sideGrab)) else Edges(false, false, false, false)
                                val allowedEdges = (item as? NativeWidgetItem)?.dimensions?.let { d ->
                                    Edges(edges.left && d.horizontal, edges.top && d.vertical, edges.right && d.horizontal, edges.bottom && d.vertical)
                                } ?: edges
                                when {
                                    allowedEdges.any -> {
                                        val others = placed.filter { it.first.key != item.key }.map { it.second } + if (item is NativeWidgetItem) layout.nativeReserved[shown[selSide]].orEmpty() else emptyList()
                                        trackUntilUp(down.id) { position ->
                                            val minW = item.minSize.first.coerceAtMost(g.cols)
                                            val minH = item.minSize.second
                                            val p = g.local(position, selSide)
                                            val x0 = if (allowedEdges.left) g.colLine(p).coerceAtMost(cell.right - minW) else cell.x
                                            val x1 = if (allowedEdges.right) g.colLine(p).coerceAtLeast(cell.x + minW) else cell.right
                                            val y0 = if (allowedEdges.top) g.rowLine(p).coerceAtMost(cell.bottom - minH) else cell.y
                                            val y1 = if (allowedEdges.bottom) g.rowLine(p).coerceAtLeast(cell.y + minH) else cell.bottom
                                            val proposed = Cell(x0, y0, x1 - x0, y1 - y0)
                                            val next = if (item is NativeWidgetItem && item.grid != null) item.dimensions?.resize(cell, proposed, item.grid) ?: cell else proposed
                                            if (others.none { it.overlaps(next) }) layout.set(item.key, next)
                                        }
                                        layout.save()
                                    }
                                    rect.has(selAt) -> moveDrag(down.id, start, item, cell, shown[selSide], g.screen(rect, selSide))
                                    else -> {
                                        onSelect(null)
                                        trackUntilUp(down.id)
                                    }
                                }
                            } finally {
                                arrange.holding = false
                            }
                            return@awaitEachGesture
                        }

                        val hit = placed.lastOrNull { (i, c) -> g.rect(i, c).has(at) }
                        if (hit?.first is NativeWidgetItem) return@awaitEachGesture
                        if (hit?.first?.isFace == true) {
                            if (!awaitLongPress(down.id, start)) return@awaitEachGesture
                            val held = SystemClock.uptimeMillis()
                            withTimeoutOrNull(CLAIM_MS) { while (true) awaitPointerEvent(PointerEventPass.Initial) }
                            if (claims.at < held - viewConfiguration.longPressTimeoutMillis) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongPressEmpty()
                            }
                            return@awaitEachGesture
                        }
                        if (!awaitLongPress(down.id, start)) return@awaitEachGesture
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (hit == null) {
                            onLongPressEmpty()
                            return@awaitEachGesture
                        }
                        onSelect(hit.first.key)
                        arrange.holding = true
                        val moved =
                            try {
                                moveDrag(down.id, start, hit.first, hit.second, page, g.screen(g.rect(hit.first, hit.second), side))
                            } finally {
                                arrange.holding = false
                            }
                        if (moved) onSelect(null)
                    }
                },
        ) {
            CompositionLocalProvider(
                LocalLongPressClaim provides claims,
                LocalFolderBadgeBounds provides badgeBounds,
                LocalFolderTapTargets provides folderTargets,
                LocalHiddenFolderKey provides { hiddenFolderKey.value },
            ) {
                // Composing the page beyond, a face's shaders drawn with it, as a swipe started held up its first frames.
                val homeCovered = LocalHomeCovered.current
                HorizontalPager(
                    pager,
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val lift = folderLift?.floatValue?.coerceIn(0f, 1f) ?: 0f
                            val s = 1f - 0.025f * lift
                            scaleX = s
                            scaleY = s
                        },
                    beyondViewportPageCount = 2,
                    key = { slots.getOrNull(it)?.first() ?: -it },
                    userScrollEnabled = !locked,
                ) { slot ->
                    val shown = pagesAt(slot, slots)
                    val g = gridFor(shown, grid to wide)
                    val covered = remember(homeCovered, pager, slot) { { homeCovered() || pager.layoutInfo.visiblePagesInfo.none { it.index == slot } } }
                    CompositionLocalProvider(LocalHomeCovered provides covered) {
                        // Compose sent the first arrow on home to the first page made, which needn't be the one showing.
                        Row(Modifier.fillMaxSize().focusProperties { onEnter = { if (slot != pager.currentPage) cancelFocusChange() } }.focusGroup()) {
                            for (page in shown) {
                                val isDeckHere = deckPage != null && deckSlot != null && deckGrid != null && page == deckPage && !full(page)
                                Box(Modifier.width(with(density) { g.width.toDp() }).fillMaxHeight()) {
                                    if (!isDeckHere || deckMode != AgentDeckMode.Full) {
                                        TiledPage(page, itemsOn(page), layout, g, arrange, selected, tile, actions, onNoRoom, feed, invite)
                                    }
                                    if (isDeckHere) {
                                        val deckW = (width - pad.left - pad.right).coerceAtLeast(1)
                                        Box(
                                            Modifier.layout { measurable, _ ->
                                                val h = deckHeightProvider().coerceAtLeast(1)
                                                val placeable = measurable.measure(Constraints.fixed(deckW, h))
                                                layout(deckW, h) { placeable.place(pad.left, pad.top) }
                                            },
                                        ) {
                                            deckSlot(Modifier.fillMaxSize())
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HomeFolderOverlay(
                arrange = arrange,
                pager = pager,
                slots = slots,
                itemsOn = itemsOn,
                layout = layout,
                width = width,
                per = per,
                grid = grid,
                deckGrid = deckGrid,
                deckPage = deckPage,
                deckMode = deckMode,
                gap = gap,
                safeTop = keepClear.top,
                safeBottom = pad.bottom,
                badgeBounds = badgeBounds,
                rootOrigin = { rootOriginRef[0] },
                onHiddenFolderChange = { hiddenFolderKey.value = it },
                folderLift = folderLift,
                tile = tile,
                selected = selected,
                actions = actions,
                onRenameFolder = onRenameFolder,
            )

            DragCarryOverlay(
                arrange = arrange,
                grid = grid,
                tile = tile,
            )
        }
    }
}

@Composable
private fun HomeFolderOverlay(
    arrange: Arrange,
    pager: PagerState,
    slots: List<List<Int>>,
    itemsOn: (Int) -> List<HomeItem>,
    layout: WidgetLayout,
    width: Int,
    per: Int,
    grid: Grid,
    deckGrid: Grid?,
    deckPage: Int?,
    deckMode: AgentDeckMode,
    gap: Int,
    safeTop: Int,
    safeBottom: Int,
    badgeBounds: Map<String, Rect>,
    rootOrigin: () -> Offset,
    onHiddenFolderChange: (String?) -> Unit,
    folderLift: MutableFloatState?,
    tile: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    selected: String?,
    actions: @Composable (HomeItem) -> Unit,
    onRenameFolder: (Folder, String) -> Unit,
) {
    val density = LocalDensity.current
    var folderOverlay by remember { mutableStateOf<FolderOverlayState>(FolderOverlayState.Closed) }
    var exitingOverlay by remember { mutableStateOf<FolderOverlayState.Active?>(null) }
    val shownOpen = slots.getOrElse(pager.currentPage) { listOf(1) }
    val openFolder = arrange.folder?.let { key -> shownOpen.firstNotNullOfOrNull { p -> itemsOn(p).firstOrNull { it.key == key } as? Folder } }
    val nextOverlayGeometry =
        remember(openFolder?.key, openFolder?.apps?.size, openFolder?.name, width, per, grid.height, grid.cellW, grid.cellH, gap, safeTop, safeBottom, deckMode) {
            openFolder?.let { f ->
                val openSide = shownOpen.indexOfFirst { page -> itemsOn(page).any { it.key == f.key } }.coerceAtLeast(0)
                val openPage = shownOpen.getOrNull(openSide)
                val sourceGrid = if (openPage != null && openPage == deckPage && deckGrid != null) deckGrid else grid
                val originOffset = rootOrigin()
                val fallbackBadgePx = with(density) { 48.dp.toPx() }
                val anchorRect =
                    badgeBounds[f.key]?.translate(-originOffset.x, -originOffset.y)
                        ?: layout.cell(f.key)?.let { cell ->
                            val r = sourceGrid.screen(sourceGrid.rect(f, sourceGrid.fit(cell, f)), openSide)
                            val cx = (r.left + r.right) / 2f
                            val cy = (r.top + r.bottom) / 2f
                            val side = minOf(r.width.toFloat(), r.height.toFloat(), fallbackBadgePx).coerceAtLeast(24f)
                            Rect(cx - side * 0.5f, cy - side * 0.5f, cx + side * 0.5f, cy + side * 0.5f)
                        }
                val fg =
                    FolderGeometry(
                        width = width * per,
                        height = grid.height,
                        cellW = grid.cellW,
                        cellH = grid.cellH,
                        gap = gap,
                        count = f.apps.size,
                        density = density,
                        anchor = anchorRect?.center,
                        safeTop = safeTop,
                        safeBottom = safeBottom,
                    )
                Triple(f, fg, anchorRect)
            }
        }
    LaunchedEffect(openFolder?.key, openFolder?.apps?.size, openFolder?.name) {
        val currentOverlay = folderOverlay
        if (nextOverlayGeometry != null) {
            arrange.handoverClosing = false
            val (f, fg, anchorRect) = nextOverlayGeometry
            val nextPhase =
                if (currentOverlay is FolderOverlayState.Active && currentOverlay.folder.key == f.key && currentOverlay.phase == FolderPhase.Open) {
                    FolderPhase.Open
                } else {
                    FolderPhase.Opening
                }
            onHiddenFolderChange(f.key)
            val previous = currentOverlay as? FolderOverlayState.Active
            val sameRequest = previous?.folder?.key == f.key && previous.phase != FolderPhase.Closing
            if (previous != null && previous.folder.key != f.key) {
                exitingOverlay = previous.copy(phase = FolderPhase.Closing, handoverClose = true)
            } else if (exitingOverlay?.folder?.key == f.key) {
                exitingOverlay = null
            }
            folderOverlay = FolderOverlayState.Active(
                f, fg, anchorRect, nextPhase,
                handoverOpen = arrange.handoverOpening || previous?.handoverOpen == true,
                id = if (sameRequest) checkNotNull(previous).id else Any(),
            )
            arrange.handoverOpening = false
        } else if (currentOverlay is FolderOverlayState.Active && currentOverlay.phase != FolderPhase.Closing) {
            val handover = arrange.handoverClosing
            arrange.handoverClosing = false
            folderOverlay = currentOverlay.copy(phase = FolderPhase.Closing, handoverClose = handover)
        }
    }
    DisposableEffect(Unit) {
        onDispose { onHiddenFolderChange(null) }
    }
    val activeOverlay = folderOverlay as? FolderOverlayState.Active
    val panels = listOfNotNull(exitingOverlay?.let { it to false }, activeOverlay?.let { it to true })
    for ((overlay, isActive) in panels) {
        androidx.compose.runtime.key(overlay.id) {
            val closingHandover = overlay.handoverClose || (isActive && arrange.handoverClosing)
            Box(Modifier.fillMaxSize().zIndex(if (isActive) 2f else 1f)) {
                FolderPanel(
                    overlay.folder,
                    overlay.geometry,
                    tile,
                    arrange.carry?.item?.key,
                    selected = selected.takeIf { isActive && !arrange.holding && overlay.phase != FolderPhase.Closing },
                    actions = { item -> if (isActive) actions(item) },
                    onBar = { if (isActive) arrange.bar = it },
                    naming = isActive && arrange.naming && overlay.phase != FolderPhase.Closing,
                    onStartNaming = { if (isActive) arrange.naming = true },
                    onName = { if (isActive) onRenameFolder(overlay.folder, it) },
                    onNamed = { if (isActive) arrange.naming = false },
                    anchorRect = overlay.anchorRect,
                    phase = overlay.phase,
                    liftProgress = folderLift.takeIf { isActive && !closingHandover },
                    onOpened = {
                        val current = folderOverlay as? FolderOverlayState.Active
                        if (current != null && current.id === overlay.id && current.phase == FolderPhase.Opening) {
                            folderOverlay = current.copy(phase = FolderPhase.Open)
                        }
                    },
                    onClosed = {
                        if (exitingOverlay?.id === overlay.id) exitingOverlay = null
                        val current = folderOverlay as? FolderOverlayState.Active
                        if (current != null && current.id === overlay.id && current.phase == FolderPhase.Closing) {
                            folderOverlay = FolderOverlayState.Closed
                            onHiddenFolderChange(null)
                        }
                    },
                    drawScrim = isActive && !closingHandover,
                    holdLiftAtOne = isActive && overlay.handoverOpen,
                    fastClose = !isActive || closingHandover,
                    resetLiftOnDispose = isActive && !closingHandover,
                )
            }
        }
    }
}

@Composable
private fun DragCarryOverlay(
    arrange: Arrange,
    grid: Grid,
    tile: @Composable (HomeItem, Modifier, Boolean) -> Unit,
) {
    val carry = arrange.carry ?: return
    val density = LocalDensity.current
    val r = grid.rect(carry.item, carry.cell)
    androidx.compose.runtime.key(carry.item.key) {
        tile(
            carry.item,
            Modifier
                .offset {
                    val at = arrange.finger - carry.grab
                    IntOffset(at.x.roundToInt(), at.y.roundToInt())
                }
                .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                .zIndex(5f)
                .graphicsLayer {
                    scaleX = 0.96f
                    scaleY = 0.96f
                    alpha = 0.85f
                },
            true,
        )
    }
}

@Composable
private fun DropPreview(
    page: Int,
    grid: Grid,
    arrange: Arrange,
) {
    if (arrange.page != page) return
    val cell = arrange.preview ?: return
    val density = LocalDensity.current
    val r = grid.rect(cell)
    Box(
        Modifier
            .offset { IntOffset(r.left, r.top) }
            .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
            .frame(2.dp, Palette.accent, Palette.accent.copy(alpha = if (arrange.grouping) 0.35f else 0.12f)),
    )
}

private const val CLAIM_MS = 100L

private const val PAGE_TURN_MS = 600L

/** Launcher3's REORDER_DELAY. */
private const val REORDER_MS = 250L

/** Launcher3's ON_EXIT_CLOSE_DELAY. */
private const val FOLDER_EXIT_MS = 400L

@Composable
private fun TiledPage(
    page: Int,
    items: List<HomeItem>,
    layout: WidgetLayout,
    grid: Grid,
    arrange: Arrange,
    selected: String?,
    render: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    actions: @Composable (HomeItem) -> Unit,
    onNoRoom: (HomeItem) -> Unit,
    feed: @Composable (Int) -> Unit,
    invite: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val carried = arrange.carry?.item?.key
    val unplaced = items.filter { layout.cell(it.key) == null }.map { it.key }
    LaunchedEffect(items.map { it.key }, unplaced, grid.cols, grid.rows) {
        layout.place(items, grid.cols, grid.rows).forEach(onNoRoom)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pageWidth = constraints.maxWidth
        val faceSelected = items.any { it.key == selected && it.isFace }
        if ((selected != null && !faceSelected) || (carried != null && arrange.folder == null)) {
            Canvas(Modifier.fillMaxSize()) {
                for (x in 0 until grid.cols) {
                    for (y in 0 until grid.rows) {
                        val r = grid.rect(Cell(x, y, 1, 1))
                        drawRect(
                            Palette.border.copy(alpha = 0.35f),
                            topLeft = Offset(r.left.toFloat(), r.top.toFloat()),
                            size = androidx.compose.ui.geometry.Size(r.width.toFloat(), r.height.toFloat()),
                            style = Stroke(1.dp.toPx()),
                        )
                    }
                }
            }
        }
        if (isFacePage(page) && carried == null && items.isEmpty()) {
            feed(page)
        } else if (items.none { it.key != carried } && (carried != null || LauncherStyle.emptyPageRight || page == 1)) {
            if (carried == null && !isFacePage(page)) {
                invite()
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    BasicText(
                        stringResource(if (isFacePage(page) && arrange.carry?.item?.isFace != true) R.string.home_drop_face_only else R.string.home_drop_here),
                        Modifier.background(Palette.background.copy(alpha = 0.8f)).padding(horizontal = 12.dp, vertical = 6.dp),
                        style = Mono,
                    )
                }
            }
        }
        if (carried != null) DropPreview(page, grid, arrange)
        val placed = layout.placed(items, grid)
        for ((item, cell) in placed) {
            if (item.key == carried) continue
            val rect = grid.rect(item, cell)
            androidx.compose.runtime.key(item.key) {
                render(
                    item,
                    Modifier
                        .offset { IntOffset(rect.left, rect.top) }
                        .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() }),
                    selected == item.key || arrange.swapWith == item.key,
                )
            }
        }
        val (sel, selCell) = placed.firstOrNull { it.first.key == selected } ?: (null to null)
        if (sel != null && selCell != null && carried == null) {
            val r = grid.rect(sel, selCell)
            val handle = with(density) { 14.dp.roundToPx() }
            if (sel.resizable) {
                Canvas(Modifier.fillMaxSize().zIndex(2f)) {
                    drawRect(
                        Palette.accent,
                        topLeft = Offset(r.left.toFloat(), r.top.toFloat()),
                        size = androidx.compose.ui.geometry.Size(r.width.toFloat(), r.height.toFloat()),
                        style = Stroke(3.dp.toPx()),
                    )
                    val native = sel as? NativeWidgetItem
                    val horizontal = native?.dimensions?.let { if (grid.turned) it.vertical else it.horizontal } ?: true
                    val vertical = native?.dimensions?.let { if (grid.turned) it.horizontal else it.vertical } ?: true
                    val handles = listOfNotNull(
                        if (vertical) Offset(r.center.x.toFloat(), r.top.toFloat()) else null,
                        if (vertical) Offset(r.center.x.toFloat(), r.bottom.toFloat()) else null,
                        if (horizontal) Offset(r.left.toFloat(), r.center.y.toFloat()) else null,
                        if (horizontal) Offset(r.right.toFloat(), r.center.y.toFloat()) else null,
                    )
                    for (p in handles) {
                        drawCircle(Palette.background, handle / 2f + 2.dp.toPx(), p)
                        drawCircle(Palette.accent, handle / 2f, p)
                    }
                }
                // Android honours at most 200dp of back gesture exclusion per edge.
                val zoneW = with(density) { 48.dp.roundToPx() }
                val zoneH = minOf(r.height, with(density) { 160.dp.roundToPx() })
                for (x in listOf(r.left, r.right)) {
                    Box(
                        Modifier
                            .offset { IntOffset(x - zoneW / 2, r.center.y - zoneH / 2) }
                            .size(with(density) { zoneW.toDp() }, with(density) { zoneH.toDp() })
                            .systemGestureExclusion(),
                    )
                }
            }
            if (!arrange.holding) {
                val barGap = with(density) { 8.dp.roundToPx() }
                val inset = with(density) { 28.dp.roundToPx() }
                fun at(size: IntSize): IntOffset {
                    val above = r.top - size.height - barGap
                    val below = r.bottom + barGap
                    return when {
                        above >= grid.pad.top -> IntOffset(r.left.coerceAtMost(pageWidth - grid.pad.right - size.width).coerceAtLeast(grid.pad.left), above)
                        below + size.height <= grid.height - grid.pad.bottom + grid.gap -> IntOffset(r.left.coerceAtMost(pageWidth - grid.pad.right - size.width).coerceAtLeast(grid.pad.left), below)
                        else -> IntOffset(r.center.x - size.width / 2, r.top + inset)
                    }
                }
                DisposableEffect(Unit) { onDispose { arrange.bar = null } }
                Box(
                    Modifier
                        .zIndex(3f)
                        .layout { measurable, constraints ->
                            val bar = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                            layout(bar.width, bar.height) { bar.place(at(IntSize(bar.width, bar.height))) }
                        }
                        .onSizeChanged { arrange.bar = IntRect(at(it), it) },
                ) { actions(sel) }
            }
        }
    }
}

/**
 * Compose's pager keeps pages it scrolled away from for reuse with their nodes deactivated, which detaches the tile's
 * modifier node.
 */
private class MovableTile(
    render: @Composable (MovableTile, HomeItem, Modifier, Boolean) -> Unit,
) {
    val content = movableContentOf { item: HomeItem, modifier: Modifier, selected: Boolean -> render(this, item, modifier, selected) }

    var node: Modifier.Node? = null

    val setAside get() = node?.isAttached == false
}

private class TileAttached(
    private val tile: MovableTile,
) : ModifierNodeElement<Modifier.Node>() {
    override fun create() = object : Modifier.Node() {}.also { tile.node = it }

    override fun update(node: Modifier.Node) {
        tile.node = node
    }

    override fun equals(other: Any?) = other is TileAttached && other.tile === tile

    override fun hashCode() = System.identityHashCode(tile)
}
