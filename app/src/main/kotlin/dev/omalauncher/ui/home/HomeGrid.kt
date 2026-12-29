package dev.omalauncher.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.CompositionLocalProvider
import dev.omalauncher.ui.LocalReduceMotion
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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.zIndex
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FACE_PAGE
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
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.ui.unit.toRect
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.layout.boundsInRoot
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
import dev.omalauncher.overlay.OverlayDragAction
import dev.omalauncher.overlay.OverlayDragPhase
import dev.omalauncher.overlay.OverlayDragTracker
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
    val reservation: Cell? = null,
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
    val fitted = items.mapNotNull { item -> if (item.key == owner) item to Cell(0, 0, g.cols, g.rows) else cell(item.key)?.let { item to g.fit(it, item) } }
    return if (g.reservation != null && owner == null) fitSplitDeck(fitted, g.cols, g.rows, g.reservation) else fitted
}

internal fun fitSplitDeck(
    fitted: List<Pair<HomeItem, Cell>>,
    cols: Int,
    rows: Int,
    reserved: Cell? = null,
): List<Pair<HomeItem, Cell>> {
    val result = mutableListOf<Pair<HomeItem, Cell>>()
    fun free(cell: Cell) = reserved?.overlaps(cell) != true && result.none { (_, used) -> used.overlaps(cell) }
    val (icons, widgets) = fitted.partition { (item, _) -> item is Folder || item is Shortcut }
    for (group in if (reserved == null) listOf(icons, widgets) else listOf(widgets.sortedByDescending { it.second.w * it.second.h }, icons)) {
        val displaced = mutableListOf<Pair<HomeItem, Cell>>()
        for (entry in group) {
            if (free(entry.second)) result += entry else displaced += entry
        }
        for ((item, cell) in displaced) {
            outer@ for (y in 0..rows - cell.h) {
                for (x in 0..cols - cell.w) {
                    val slot = cell.copy(x = x, y = y)
                    if (free(slot)) {
                        result += item to slot
                        break@outer
                    }
                }
            }
        }
    }
    return result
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
    val source: CarrySource,
    val widthPx: Int,
    val heightPx: Int,
)

internal class HomeGridBridge(
    val currentPage: () -> Int,
    val tileSize: () -> IntSize,
    val beginCarry: (HomeItem, CarrySource, Int, Cell, Offset, Int, Int) -> Unit,
    val updateCarry: (Offset, Long) -> Unit,
    val commitCarry: (Boolean) -> Unit,
    val folderAnchor: (String) -> Rect?,
    val waitingAtEdge: () -> Boolean,
    val pagerScrolling: () -> Boolean = { false },
)

@Stable
internal class Arrange {
    var carry by mutableStateOf<Carry?>(null)

    var finger by mutableStateOf(Offset.Zero)

    var page by mutableStateOf(0)
    var preview by mutableStateOf<Cell?>(null)
    var swapWith by mutableStateOf<String?>(null)

    var grouping by mutableStateOf(false)

    var dockTarget by mutableStateOf<String?>(null)

    var bar by mutableStateOf<IntRect?>(null)

    var holding by mutableStateOf(false)

    fun drop() {
        carry = null
        preview = null
        swapWith = null
        grouping = false
        dockTarget = null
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

internal fun deckTransitionHeightPx(split: Int, full: Int, progress: Float): Int =
    split + ((full - split) * progress.coerceIn(0f, 1f)).roundToInt()

internal fun computeDeckImeOverlapPx(
    baseHeightPx: Int,
    visualHeightPx: Int,
): Int = (baseHeightPx - visualHeightPx).coerceAtLeast(0)

internal fun deckMeasuredImeBottom(current: Int, source: Int, target: Int): Int =
    if (current == target) target else minOf(current, source, target)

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
    invite: @Composable () -> Unit,
    onNoRoom: (HomeItem) -> Unit,
    onMove: (HomeItem, Int) -> Unit,
    onGroup: (Shortcut, HomeItem) -> Unit,
    onGeometry: () -> Unit = {},
    homeFolderBounds: MutableMap<String, Rect>? = null,
    hiddenFolderKeys: () -> Set<String> = { emptySet() },
    folderVisual: FolderVisualDriver? = null,
    folderOpen: () -> Boolean = { false },
    dockTargetAt: (Offset, HomeItem) -> String? = { _, _ -> null },
    onDockDrop: (Shortcut, CarrySource, String) -> Unit = { _, _, _ -> },
    onDockDropHomeCell: (CarrySource.Dock, Shortcut, Int, Cell) -> Unit = { _, _, _, _ -> },
    onDockDropHomeGroup: (CarrySource.Dock, Shortcut, Int, HomeItem) -> Unit = { _, _, _, _ -> },
    onBridge: (HomeGridBridge?) -> Unit = {},
    modifier: Modifier = Modifier,
    room: Dp = 0.dp,
    turned: Boolean = false,
    side: HomeSide? = null,
    per: Int = 1,
    deckPage: Int? = null,
    deckMode: AgentDeckMode = AgentDeckMode.Split,
    imeBottomPx: () -> Int = { 0 },
    measureImeBottomPx: () -> Int = imeBottomPx,
    promptBarPx: Int = 0,
    currentPromptBarPx: () -> Int = { 0 },
    deckSlot: (@Composable (Modifier, () -> Int, () -> Int) -> Unit)? = null,
    folderLift: MutableFloatState? = null,
    overlayAvailable: Boolean = false,
    overlayActive: Boolean = false,
    onOverlayScrollStart: () -> Unit = {},
    onOverlayScroll: (Float) -> Unit = {},
    onOverlayScrollEnd: () -> Unit = {},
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
        val minDeckPx = with(density) { (210.dp * density.fontScale.coerceIn(1f, 1.4f)).roundToPx() }
        val minWidth = with(density) { (324.dp * density.fontScale.coerceIn(1f, 1.18f)).roundToPx() }
        val fullDeckHeight = (height - pad.bottom - pad.top).coerceAtLeast(minDeckPx)
        val limits = DeckLimits(cols, grid.rows,
            kotlin.math.ceil((minWidth + gap) / grid.cellW).toInt().coerceIn(1, cols),
            kotlin.math.ceil((minDeckPx + gap) / grid.cellH).toInt().coerceIn(1, grid.rows))
        val screen = layout.screen
        val preferred = limits.clamp(layout.deckSize ?: limits.auto)
        val neighbors = if (deckPage != null && !turned && per == 1) itemsOn(deckPage) else emptyList()
        val fitted = layout.placed(neighbors, grid)
        val normal = remember(limits, preferred, fitted) {
            var frame = preferred
            while (frame.h > limits.minHeight &&
                fitSplitDeck(fitted, cols, grid.rows, frame).size < fitted.size) frame = frame.copy(h = frame.h - 1)
            frame
        }
        val deckGrid = remember(grid, normal, deckPage, turned, per) {
            if (deckPage == null || per != 1 || turned) null
            else Grid(width, height, gap, pad, cols, false, null, grid.rows, per, reservation = normal)
        }
        val preview = remember(deckGrid, screen, deckMode, locked, fitted) { mutableStateOf<Cell?>(null) }
        val reduceMotion = LocalReduceMotion.current
        val animatedFrame by animateRectAsState(grid.rect(preview.value ?: normal).toRect(),
            if (reduceMotion) snap() else tween(175), label = "deckBounds")
        val resting = animatedFrame.roundToIntRect()
        val splitDeckHeight = resting.height.coerceAtLeast(minDeckPx)
        val deckExpandProgress =
            animateFloatAsState(
                targetValue = if (deckMode == AgentDeckMode.Full) 1f else 0f,
                animationSpec = MotionSpecs.floatSpec(MotionSpecs.DeckSheetSpring, reduceMotion),
                visibilityThreshold = 0.001f,
                label = "deckExpand",
            )
        val keepFullDeckBox by remember(deckMode) {
            derivedStateOf { deckMode == AgentDeckMode.Full || deckExpandProgress.value > 0f }
        }
        val measuredDeckHeight = if (keepFullDeckBox) fullDeckHeight else splitDeckHeight
        fun animatedDeckHeightPx(): Int =
            deckTransitionHeightPx(splitDeckHeight, fullDeckHeight, deckExpandProgress.value)
        val navBottomPx = (keepClear.bottom - promptBarPx).coerceAtLeast(0)
        fun deckHeightForIme(ime: Int): Int {
            val available = height - maxOf(navBottomPx, ime) - promptBarPx - gap - pad.top
            return deckViewportHeight(
                animatedDeckHeightPx(), minDeckPx, available, currentPromptBarPx() - promptBarPx,
            )
        }
        val deckHeightProvider = { deckHeightForIme(imeBottomPx()) }
        val deckImeOverlapPx = { computeDeckImeOverlapPx(animatedDeckHeightPx(), deckHeightProvider()) }
        val deckResizePx = { (measuredDeckHeight - animatedDeckHeightPx()).coerceAtLeast(0) }
        fun deckFrame(): IntRect {
            val p = deckExpandProgress.value.coerceIn(0f, 1f)
            val left = (resting.left + (pad.left - resting.left) * p).roundToInt()
            val right = (resting.right + (width - pad.right - resting.right) * p).roundToInt()
            return IntRect(left, pad.top, right.coerceAtLeast(left + 1), pad.top + deckHeightProvider())
        }
        val deckRectProvider: (() -> IntRect)? =
            if (deckPage != null && deckSlot != null && deckGrid != null) {
                { deckFrame() }
            } else {
                null
            }
        val latestDeck by rememberUpdatedState(Triple(deckPage, deckGrid, deckRectProvider))
        if (!turned) SideEffect { layout.setPortraitRows(windowSize, grid.rows) }
        SideEffect {
            layout.nativeReserved = if (deckPage != null && deckSlot != null && deckGrid != null)
                mapOf(deckPage to listOf(normal)) else emptyMap()
        }
        SideEffect {
            layout.geometry = Triple(grid.cellW, grid.cellH, gap)
            layout.pageSize = wide.width to wide.height
            layout.turned = turned
            onGeometry()
        }
        val grab = with(density) { 20.dp.roundToPx() }
        val sideGrab = with(density) { 36.dp.roundToPx() }
        val edge = with(density) { 28.dp.roundToPx() }
        val current by rememberUpdatedState(Triple(slots, grid to wide, selected))
        val badgeBounds = homeFolderBounds ?: remember { HashMap<String, Rect>() }
        val rootOriginRef = remember { arrayOf(Offset.Zero) }
        val pagerPivotRef = remember { arrayOfNulls<Offset>(1) }
        val gridWidthRef = remember { intArrayOf(constraints.maxWidth) }
        gridWidthRef[0] = constraints.maxWidth
        // The gesture below outlives recomposition.
        val lockedNow by rememberUpdatedState(locked)
        val dockTargetAtNow by rememberUpdatedState(dockTargetAt)
        val onDockDropNow by rememberUpdatedState(onDockDrop)
        val onDockDropHomeCellNow by rememberUpdatedState(onDockDropHomeCell)
        val onDockDropHomeGroupNow by rememberUpdatedState(onDockDropHomeGroup)
        val onGroupNow by rememberUpdatedState(onGroup)
        val onMoveNow by rememberUpdatedState(onMove)
        val folderOpenNow by rememberUpdatedState(folderOpen)
        val selectedNow by rememberUpdatedState(selected)
        val overlayAvailableNow by rememberUpdatedState(overlayAvailable)
        val onOverlayScrollStartNow by rememberUpdatedState(onOverlayScrollStart)
        val onOverlayScrollNow by rememberUpdatedState(onOverlayScroll)
        val onOverlayScrollEndNow by rememberUpdatedState(onOverlayScrollEnd)
        val atEdgeSinceRef = remember { LongArray(1) }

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

        val bridge =
            remember(pager, layout, arrange, haptics, scope) {
                HomeGridBridge(
                    currentPage = {
                        val (s, _, _) = current
                        pagesAt(pager.currentPage, s).firstOrNull() ?: 1
                    },
                    tileSize = {
                        val (_, grids, _) = current
                        IntSize(grids.first.cellW.roundToInt(), grids.first.cellH.roundToInt())
                    },
                    beginCarry = { item, source, from, cell, grab, w, h ->
                        atEdgeSinceRef[0] = 0L
                        arrange.carry = Carry(item, from, cell, grab, source, w, h)
                    },
                    updateCarry = { rootPos, now ->
                        val carry = arrange.carry
                        if (carry != null) {
                            val item = carry.item
                            val cell = carry.cell
                            val from = carry.from
                            val hold = carry.grab
                            val inFolder = carry.source is CarrySource.Dock || (item as? Shortcut)?.folder != null
                            arrange.finger = rootPos
                            val dockHit = dockTargetAtNow(rootPos, item)
                            arrange.dockTarget = dockHit
                            if (dockHit != null) {
                                atEdgeSinceRef[0] = 0L
                                arrange.page = from
                                arrange.preview = null
                                arrange.swapWith = null
                                arrange.grouping = false
                            } else {
                                val position = rootPos - rootOriginRef[0]
                                val edgeSide = if (position.x < edge) -1 else if (position.x > gridWidthRef[0] - edge) 1 else 0
                                when {
                                    edgeSide == 0 -> atEdgeSinceRef[0] = 0L
                                    atEdgeSinceRef[0] == 0L -> atEdgeSinceRef[0] = now
                                    now - atEdgeSinceRef[0] > PAGE_TURN_MS && !pager.isScrollInProgress -> {
                                        val next = pager.currentPage + edgeSide
                                        if (next in 0 until pager.pageCount) {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            scope.launch { pager.animateScrollToPage(next) }
                                        }
                                        atEdgeSinceRef[0] = now + PAGE_TURN_MS
                                    }
                                }
                                val (s, grids, _) = current
                                val (dPage, dGrid, _) = latestDeck
                                val over = pagesAt(pager.targetPage, s)
                                val g = gridFor(over, grids, dPage, dGrid)
                                val side = g.side(position)
                                val at = g.local(position, side)
                                val page = over.getOrNull(side)
                                if (page == null) {
                                    arrange.page = from
                                    arrange.preview = null
                                    arrange.swapWith = null
                                    arrange.grouping = false
                                } else {
                                    arrange.page = page
                                    val others = placedOn(page, g).filter { it.first.key != item.key }
                                    val under = others.lastOrNull { (o, r) -> g.rect(o, r).has(at) }
                                    val groups = item is Shortcut && (under?.first is Shortcut || under?.first is Folder)
                                    val target = under?.takeIf { item !is NativeWidgetItem && it.first !is NativeWidgetItem && (groups || (!inFolder && !item.isFace && !it.first.isFace)) }
                                    val pageItems = latestItemsOn(page).filter { it.key != item.key }
                                    val faceConflict = (pageItems.any { it.isFace } && !item.isFace) || (item.isFace && pageItems.any { !it.isFace })
                                    arrange.grouping = groups
                                    arrange.swapWith = if (faceConflict) null else target?.first?.key
                                    arrange.preview =
                                        if (faceConflict) {
                                            null
                                        } else if (under != null) {
                                            target?.second
                                        } else {
                                            val x = g.colLine(at - hold).coerceIn(0, (g.cols - cell.w).coerceAtLeast(0))
                                            val y = g.rowLine(at - hold).coerceIn(0, (g.rows - cell.h).coerceAtLeast(0))
                                            Cell(x, y, cell.w, cell.h).takeIf { n -> others.none { it.second.overlaps(n) } && layout.nativeReserved[page].orEmpty().none { it.overlaps(n) } }
                                        }
                                }
                            }
                        }
                    },
                    commitCarry = { moved ->
                        val carry = arrange.carry
                        val page = arrange.page
                        val target = arrange.swapWith?.let { key -> latestItemsOn(page).firstOrNull { it.key == key } }
                        val drop = arrange.preview
                        val grouping = arrange.grouping
                        val dockKey = arrange.dockTarget
                        arrange.drop()
                        atEdgeSinceRef[0] = 0L
                        if (carry != null) {
                            val item = carry.item
                            val cell = carry.cell
                            val from = carry.from
                            val inFolder = carry.source is CarrySource.Dock || (item as? Shortcut)?.folder != null
                            when {
                                dockKey != null && moved && item is Shortcut -> onDockDropNow(item, carry.source, dockKey)
                                target != null && grouping && moved && item is Shortcut ->
                                    when (val src = carry.source) {
                                        is CarrySource.Dock -> onDockDropHomeGroupNow(src, item, page, target)
                                        is CarrySource.Home -> onGroupNow(item, target)
                                    }
                                target != null && carry.source is CarrySource.Home ->
                                    layout.cell(target.key)?.let { other ->
                                        layout.set(target.key, cell)
                                        layout.set(item.key, other)
                                        if (page != from) {
                                            onMoveNow(target, from)
                                            onMoveNow(item, page)
                                        }
                                    }
                                drop != null && moved ->
                                    when (val src = carry.source) {
                                        is CarrySource.Dock -> if (item is Shortcut) onDockDropHomeCellNow(src, item, page, drop)
                                        is CarrySource.Home -> {
                                            if (!item.isFace) layout.set(item.key, drop)
                                            if (page != from || inFolder) onMoveNow(item, page)
                                        }
                                    }
                            }
                            layout.save()
                        }
                    },
                    folderAnchor = { key ->
                        badgeBounds[key] ?: run {
                            val (s, grids, _) = current
                            val (dPage, dGrid, _) = latestDeck
                            val shown = pagesAt(pager.currentPage, s)
                            val openSide = shown.indexOfFirst { p -> latestItemsOn(p).any { it.key == key } }.coerceAtLeast(0)
                            val openPage = shown.getOrNull(openSide)
                            val folder = openPage?.let { p -> latestItemsOn(p).firstOrNull { it.key == key } as? Folder }
                            val sourceGrid = if (openPage != null && openPage == dPage && dGrid != null) dGrid else grids.first
                            if (folder != null) {
                                layout.cell(key)?.let { cell ->
                                    val r = sourceGrid.screen(sourceGrid.rect(folder, sourceGrid.fit(cell, folder)), openSide)
                                    val origin = rootOriginRef[0]
                                    val badge = folderTileBadgeRectInCell(r, density)
                                    badge.translate(origin)
                                }
                            } else {
                                null
                            }
                        }
                    },
                    waitingAtEdge = { atEdgeSinceRef[0] > 0L },
                    pagerScrolling = { pager.isScrollInProgress || kotlin.math.abs(pager.currentPageOffsetFraction) > 0.002f },
                )
            }
        DisposableEffect(bridge) {
            onBridge(bridge)
            onDispose { onBridge(null) }
        }

        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { rootOriginRef[0] = it.positionInRoot() }
                .pointerInput(pager) {
                    val tracker = OverlayDragTracker(viewConfiguration.touchSlop)
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val eligible =
                            overlayAvailableNow &&
                                pager.currentPage == 0 &&
                                kotlin.math.abs(pager.currentPageOffsetFraction) < 0.001f &&
                                !lockedNow &&
                                selectedNow == null &&
                                !folderOpenNow() &&
                                arrange.carry == null &&
                                !arrange.holding &&
                                !pager.isScrollInProgress
                        if (!eligible) return@awaitEachGesture
                        tracker.down(down.position.x, down.position.y)
                        var started = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                val multiTouch = event.changes.count { it.pressed } > 1
                                if (change == null || !change.pressed || multiTouch || !overlayAvailableNow || folderOpenNow()) {
                                    if (started) change?.consume()
                                    break
                                }
                                val viewportWidth = gridWidthRef[0].toFloat().coerceAtLeast(1f)
                                when (val action = tracker.move(change.position.x, change.position.y, viewportWidth)) {
                                    OverlayDragAction.None -> {
                                        if (tracker.phase == OverlayDragPhase.Rejected) break
                                    }
                                    is OverlayDragAction.Started -> {
                                        started = true
                                        change.consume()
                                        onOverlayScrollStartNow()
                                        onOverlayScrollNow(action.progress)
                                    }
                                    is OverlayDragAction.Moved -> {
                                        change.consume()
                                        onOverlayScrollNow(action.progress)
                                    }
                                    OverlayDragAction.Ended -> break
                                }
                            }
                        } finally {
                            val endAction = tracker.cancel()
                            if (started || endAction == OverlayDragAction.Ended) {
                                onOverlayScrollEndNow()
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    suspend fun AwaitPointerEventScope.moveDrag(
                        downId: PointerId,
                        start: Offset,
                        item: HomeItem,
                        cell: Cell,
                        from: Int,
                        origin: IntRect,
                    ): Boolean {
                        val hold = start - Offset(origin.left.toFloat(), origin.top.toFloat())
                        var moved = false
                        var position = start
                        while (true) {
                            val waiting = bridge.waitingAtEdge()
                            val event = withTimeoutOrNull(if (waiting) 50L else Long.MAX_VALUE) { awaitPointerEvent(PointerEventPass.Initial) }
                            if (event != null) {
                                val c = event.changes.firstOrNull { it.id == downId } ?: break
                                c.consume()
                                if (!c.pressed) break
                                position = c.position
                            }
                            if (!moved && (position - start).getDistance() > viewConfiguration.touchSlop) {
                                moved = true
                                bridge.beginCarry(item, CarrySource.Home(item.key), from, cell, hold, origin.width, origin.height)
                            }
                            if (!moved) continue
                            bridge.updateCarry(rootOriginRef[0] + position, SystemClock.uptimeMillis())
                        }
                        bridge.commitCarry(moved)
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
                        val g = gridFor(shown, grids, dPage, dGrid)
                        val side = g.side(start)
                        val page = shown.getOrElse(side) { shown[0] }
                        val at = g.local(start, side)
                        val placed = if (side < shown.size) placedOn(page, g) else emptyList()
                        if (sel == null && page == dPage && dRect != null && dRect.has(start)) return@awaitEachGesture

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
                                        val others = placed.filter { it.first.key != item.key }.map { it.second } + layout.nativeReserved[shown[selSide]].orEmpty()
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
                LocalFolderVisualDriver provides folderVisual,
                LocalFolderLiftPivot provides { pagerPivotRef[0] },
                LocalHiddenFolderKeys provides hiddenFolderKeys,
            ) {
                // Composing the page beyond, a face's shaders drawn with it, as a swipe started held up its first frames.
                val homeCovered = LocalHomeCovered.current
                HorizontalPager(
                    pager,
                    Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coords ->
                            pagerPivotRef[0] = coords.boundsInRoot().center
                        }
                        .graphicsLayer {
                            val lift = folderLift?.floatValue?.coerceIn(0f, 1f) ?: 0f
                            val s = 1f - 0.025f * lift
                            scaleX = s
                            scaleY = s
                        },
                    beyondViewportPageCount = 1,
                    key = { slots.getOrNull(it)?.first() ?: -it },
                    userScrollEnabled = !locked && !overlayActive,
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
                                    val showFolderGrid by remember(isDeckHere) {
                                        derivedStateOf { !isDeckHere || deckExpandProgress.value < 1f }
                                    }
                                    if (showFolderGrid) {
                                        Box(
                                            Modifier
                                                .fillMaxSize()
                                                .then(if (isDeckHere && keepFullDeckBox) Modifier.clearAndSetSemantics {} else Modifier)
                                                .graphicsLayer {
                                                    if (isDeckHere) {
                                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                                        alpha = (1f - deckExpandProgress.value).coerceIn(0f, 1f)
                                                    }
                                                },
                                        ) {
                                            TiledPage(page, itemsOn(page), layout, g, arrange, folderOpen, selected, tile, actions, onNoRoom, invite, deckHere = isDeckHere)
                                        }
                                    }
                                    if (isDeckHere) {
                                        val frame = deckFrame()
                                        Box(
                                            Modifier.absoluteOffset { IntOffset(frame.left, pad.top) }
                                                .size(with(density) { frame.width.toDp() }, with(density) { measuredDeckHeight.toDp() }),
                                        ) {
                                            deckSlot(Modifier.fillMaxSize(), deckImeOverlapPx, deckResizePx)
                                        }
                                        if (!keepFullDeckBox && !locked && selected == null && !overlayActive &&
                                            slot == pager.currentPage && arrange.carry == null && imeBottomPx() == 0) {
                                            val placed = layout.placed(neighbors, g)
                                            if (placed.size == neighbors.size) androidx.compose.runtime.key(screen, page) {
                                                DeckEditor(frame, limits, normal, placed.map { it.second }, grid.cellW, grid.cellH,
                                                    preview = { preview.value = it }) { size ->
                                                    val target = size ?: limits.auto
                                                    val fresh = latestItemsOn(page)
                                                    if (fresh == neighbors && layout.placed(fresh, g) == placed &&
                                                        placed.none { it.second.overlaps(target) } && !lockedNow && slot == pager.currentPage) {
                                                        layout.resizeDeck(screen, size, placed)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            DragCarryOverlay(
                arrange = arrange,
                grid = grid,
                rootOrigin = { rootOriginRef[0] },
                tile = tile,
            )
        }
    }
}

@Composable
private fun DragCarryOverlay(
    arrange: Arrange,
    grid: Grid,
    rootOrigin: () -> Offset,
    tile: @Composable (HomeItem, Modifier, Boolean) -> Unit,
) {
    val carry = arrange.carry ?: return
    if (carry.item is Shortcut) return
    val density = LocalDensity.current
    val r = grid.rect(carry.item, carry.cell)
    androidx.compose.runtime.key(carry.item.key) {
        tile(
            carry.item,
            Modifier
                .offset {
                    val at = (arrange.finger - rootOrigin()) - carry.grab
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

internal fun shouldShowPageInvite(
    page: Int,
    hasVisibleItems: Boolean,
    carrying: Boolean,
    emptyPageRight: Boolean,
    deckHere: Boolean,
): Boolean = !hasVisibleItems && !carrying && !deckHere && page > FACE_PAGE && (emptyPageRight || page == 1)

@Composable
private fun TiledPage(
    page: Int,
    items: List<HomeItem>,
    layout: WidgetLayout,
    grid: Grid,
    arrange: Arrange,
    folderOpen: () -> Boolean,
    selected: String?,
    render: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    actions: @Composable (HomeItem) -> Unit,
    onNoRoom: (HomeItem) -> Unit,
    invite: @Composable () -> Unit,
    deckHere: Boolean = false,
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
        if ((selected != null && !faceSelected) || (carried != null && !folderOpen())) {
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
        if (items.none { it.key != carried }) {
            if (carried != null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    BasicText(
                        stringResource(R.string.home_drop_here),
                        Modifier.background(Palette.background.copy(alpha = 0.8f)).padding(horizontal = 12.dp, vertical = 6.dp),
                        style = Mono,
                    )
                }
            } else if (shouldShowPageInvite(page, hasVisibleItems = false, carrying = false, emptyPageRight = LauncherStyle.emptyPageRight, deckHere = deckHere)) {
                invite()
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
                    val native = sel as? NativeWidgetItem
                    val horizontal = native?.dimensions?.let { if (grid.turned) it.vertical else it.horizontal } ?: true
                    val vertical = native?.dimensions?.let { if (grid.turned) it.horizontal else it.vertical } ?: true
                    val handles = listOfNotNull(
                        if (vertical) Offset(r.center.x.toFloat(), r.top.toFloat()) else null,
                        if (vertical) Offset(r.center.x.toFloat(), r.bottom.toFloat()) else null,
                        if (horizontal) Offset(r.left.toFloat(), r.center.y.toFloat()) else null,
                        if (horizontal) Offset(r.right.toFloat(), r.center.y.toFloat()) else null,
                    )
                    selectionHandles(r, handles, Palette.accent, Palette.background)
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

internal fun deckViewportHeight(base: Int, minimum: Int, available: Int, growth: Int): Int =
    computeDeckHeightPx(base, (available - growth.coerceAtLeast(0)).coerceAtLeast(minimum), minimum)
