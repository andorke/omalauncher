package dev.omalauncher.ui.home

import android.os.SystemClock
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.zIndex
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.MenuItems
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.keyActivated
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.app
import dev.omalauncher.widgets.editWidgetCommand
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

private const val FOLDER_REORDER_MS = 220L
private const val FOLDER_DRAG_EXIT_MS = 360L
private const val FOLDER_PAGE_FLIP_MS = 420L

@Composable
internal fun FolderLayer(
    runtime: Runtime,
    state: LauncherState,
    dockState: DockFoldersState,
    folderLift: MutableFloatState,
) {
    val session = state.folders
    val arrange = state.arrange
    val shortcutCarry = arrange.carry?.takeIf { it.item is Shortcut }
    if (!session.hasVisible && shortcutCarry == null) return

    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val mono = LauncherStyle.monochromeIcons
    val scrimMaxAlpha = if (Palette.isLight) 0.22f else 0.36f
    val ime = WindowInsets.ime
    val side = homeSide()
    val sideRoomPx = with(density) { sideWidth(runtime).roundToPx() }
    val per = if (showsTwoPages(windowSize())) 2 else 1
    val compactGrid = per > 1 || coverScreen() || side != null
    val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val safeLeft = bars.getLeft(density, layoutDirection) + if (side == HomeSide.Left) sideRoomPx else 0
    val safeRight = bars.getRight(density, layoutDirection) + if (side == HomeSide.Right) sideRoomPx else 0
    val safeTop = WindowInsets.statusBars.union(WindowInsets.displayCutout).getTop(density)
    val safeBottom =
        WindowInsets.navigationBars.getBottom(density) +
            if (side != null) 0 else with(density) { (PromptBarHeight + EdgeGap).roundToPx() }

    val backProgress = remember { Animatable(0f) }
    val backEdgeLeft = remember { mutableStateOf(true) }
    val backCancelSeq = remember { mutableIntStateOf(0) }
    val pagerHandles = remember { HashMap<Any, FolderPagerHandle>() }

    fun resolveDockFolder(ref: DockFolderRef): DockFolder? =
        dockState.folders.firstOrNull { it.key == ref.key }

    fun resolveFolder(entry: OpenFolder): Folder? {
        if (entry.phase == FolderPhase.Closing && entry.snapshot != null) return entry.snapshot
        arrange.folderPreview?.takeIf { it.key == entry.ref.key }?.let { return it }
        return when (val ref = entry.ref) {
            is HomeFolderRef ->
                (runtime.widgets.shortcuts.onGrid().firstOrNull { it.key == ref.key } as? Folder) ?: entry.snapshot
            is DockFolderRef ->
                resolveDockFolder(ref)?.toHomeFolder() ?: entry.snapshot
        }
    }

    fun resolveRestAnchor(entry: OpenFolder): Rect? {
        if (entry.removedEmpty) return entry.restAnchor ?: entry.anchor
        if (entry.phase == FolderPhase.Closing) {
            return when (val ref = entry.ref) {
                is HomeFolderRef -> state.homeFolderBounds[ref.key] ?: entry.restAnchor ?: state.gridBridge?.folderAnchor?.invoke(ref.key) ?: entry.anchor
                is DockFolderRef -> state.dockFolderBounds[ref.key] ?: entry.restAnchor ?: entry.anchor
            }
        }
        return entry.restAnchor ?: when (val ref = entry.ref) {
            is HomeFolderRef -> state.homeFolderBounds[ref.key] ?: state.gridBridge?.folderAnchor?.invoke(ref.key) ?: entry.anchor
            is DockFolderRef -> state.dockFolderBounds[ref.key] ?: entry.anchor
        }
    }

    LaunchedEffect(backCancelSeq.intValue) {
        if (backCancelSeq.intValue > 0 && backProgress.value > 0f) {
            backProgress.animateTo(0f, MotionSpecs.FolderOpenSpring)
        }
    }

    BackHandler(enabled = session.hasOpen && arrange.carry == null && session.selectedKey != null && !session.naming && !state.homeMenuOpen) {
        session.selectedKey = null
    }

    PredictiveBackHandler(enabled = session.hasOpen && arrange.carry == null && session.selectedKey == null && !session.naming && !state.homeMenuOpen) { flow ->
        try {
            flow.collect { event ->
                backEdgeLeft.value = event.swipeEdge == BackEventCompat.EDGE_LEFT
                backProgress.snapTo(event.progress)
            }
            backProgress.snapTo(0f)
            session.dismiss(session.active?.let(::resolveFolder))
        } catch (_: CancellationException) {
            backCancelSeq.intValue++
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pagerHandles.clear()
            session.visual.clearAll()
            folderLift.floatValue = 0f
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .zIndex(8f),
    ) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val lastWindowSize = remember { arrayOf<IntSize?>(null) }
        LaunchedEffect(width, height) {
            val currentSize = IntSize(width, height)
            val prev = lastWindowSize[0]
            lastWindowSize[0] = currentSize
            if (prev != null && prev != currentSize && session.hasVisible) {
                session.closeImmediately(folderLift)
            }
        }

        val defaultGap = with(density) { HomeGap.roundToPx() }
        val defaultEdge = with(density) { EdgeGap.roundToPx() }
        val saved = runtime.widgets.layout.geometry
        val cellW = saved?.first?.takeIf { it > 0f } ?: ((width - safeLeft - safeRight - defaultEdge * 2).coerceAtLeast(1) / 4f)
        val cellH = saved?.second?.takeIf { it > 0f } ?: (cellW * 1.12f)
        val gap = saved?.third ?: defaultGap

        fun geometryFor(
            folder: Folder,
            anchor: Rect?,
        ): FolderGeometry =
            FolderGeometry(
                width = width,
                height = height,
                cellW = cellW,
                cellH = cellH,
                gap = gap,
                count = folder.apps.size,
                density = density,
                anchor = anchor?.center,
                safeLeft = safeLeft,
                safeTop = safeTop,
                safeRight = safeRight,
                safeBottom = safeBottom,
                compactGrid = compactGrid,
            )

        val activeNow by rememberUpdatedState(session.active)
        val dockFoldersNow by rememberUpdatedState(dockState.folders)
        val geometrySizeNow by rememberUpdatedState(Triple(width, height, Triple(cellW, cellH, gap)))
        val safeInsetsNow by rememberUpdatedState(IntRect(safeLeft, safeTop, safeRight, safeBottom))
        val compactNow by rememberUpdatedState(compactGrid)
        val draggingFromFolder = remember { mutableStateOf(false) }

        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val back = computeFolderPredictiveBackTransform(backProgress.value, backEdgeLeft.value, 0f)
                    val a = scrimMaxAlpha * session.visual.maxLift.floatValue * back.scrimFactor
                    if (a > 0.005f) drawRect(Color.Black.copy(alpha = a))
                }
                .then(
                    if (!session.hasOpen && !draggingFromFolder.value) {
                        Modifier
                    } else {
                        Modifier.pointerInput(Unit) {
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

                            suspend fun AwaitPointerEventScope.dragFolderItem(
                                downId: PointerId,
                                start: Offset,
                                entry: OpenFolder,
                                fg: FolderGeometry,
                                hitIndex: Int,
                                initialFolder: Folder,
                            ): Boolean {
                                val tapped = initialFolder.apps.getOrNull(hitIndex) ?: return false
                                val source =
                                    when (val ref = entry.ref) {
                                        is HomeFolderRef -> CarrySource.Home(tapped.key)
                                        is DockFolderRef -> {
                                            val dockApp = dockFoldersNow.firstOrNull { it.key == ref.key }?.apps?.getOrNull(hitIndex) ?: return false
                                            CarrySource.Dock(ref.index, dockApp.key, dockApp.label)
                                        }
                                    }
                                val origin = fg.app(hitIndex)
                                val hold = start - Offset(origin.left.toFloat(), origin.top.toFloat())
                                val edgeMarginPx = 26.dp.toPx()
                                var moved = false
                                var position = start
                                var sorting = true
                                var aim = -1
                                var aimSince = 0L
                                var outSince = 0L
                                var edgeSince = 0L
                                draggingFromFolder.value = true
                                try {
                                    while (true) {
                                        val waiting = aimSince > 0L || outSince > 0L || edgeSince > 0L || state.gridBridge?.waitingAtEdge?.invoke() == true
                                        val event = withTimeoutOrNull(if (waiting) 50L else Long.MAX_VALUE) { awaitPointerEvent(PointerEventPass.Initial) }
                                        if (sorting && session.active?.id != entry.id) return moved
                                        if (event != null) {
                                            val c = event.changes.firstOrNull { it.id == downId } ?: return moved
                                            if (!c.pressed && c.isConsumed) return moved
                                            c.consume()
                                            if (!c.pressed) break
                                            position = c.position
                                        }
                                        if (!moved && (position - start).getDistance() > viewConfiguration.touchSlop) {
                                            moved = true
                                            val bridge = state.gridBridge
                                            val fromPage = bridge?.currentPage?.invoke() ?: state.currentPage
                                            bridge?.beginCarry(tapped, source, fromPage, Cell(0, 0, 1, 1), hold, origin.width, origin.height)
                                        }
                                        if (!moved) continue
                                        if (arrange.carry == null) return true
                                        val now = SystemClock.uptimeMillis()
                                        if (sorting) {
                                            arrange.finger = position
                                            if (fg.panel.has(position)) {
                                                outSince = 0L
                                                val live = resolveFolder(entry) ?: continue
                                                val handle = pagerHandles[entry.id]
                                                val curPage = (handle?.currentPage?.invoke() ?: 0).coerceIn(0, (fg.pageCount - 1).coerceAtLeast(0))
                                                if (fg.pageCount > 1 && handle != null) {
                                                    val edgeDir =
                                                        when {
                                                            position.x < fg.panel.left + edgeMarginPx && curPage > 0 -> -1
                                                            position.x > fg.panel.right - edgeMarginPx && curPage < fg.pageCount - 1 -> 1
                                                            else -> 0
                                                        }
                                                    when {
                                                        edgeDir == 0 -> edgeSince = 0L
                                                        edgeSince == 0L -> edgeSince = now
                                                        now - edgeSince > FOLDER_PAGE_FLIP_MS -> {
                                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            handle.scrollToPage(curPage + edgeDir)
                                                            edgeSince = now + FOLDER_PAGE_FLIP_MS
                                                            aimSince = 0L
                                                            continue
                                                        }
                                                    }
                                                } else {
                                                    edgeSince = 0L
                                                }
                                                val pageStart = curPage * fg.perPage
                                                val pageEnd = (pageStart + fg.perPage).coerceAtMost(live.apps.size)
                                                val localCount = (pageEnd - pageStart).coerceAtLeast(1)
                                                val nearestSlot =
                                                    (0 until localCount.coerceAtMost(fg.perPage))
                                                        .minByOrNull { (fg.appInPage(it).center.toOffset() - position).getDistanceSquared() }
                                                        ?: continue
                                                val to = (pageStart + nearestSlot).coerceIn(0, (live.apps.size - 1).coerceAtLeast(0))
                                                val curIdx = live.apps.indexOfFirst { it.key == tapped.key }
                                                when {
                                                    to == curIdx -> aimSince = 0L
                                                    to != aim || aimSince == 0L -> aimSince = now
                                                    now - aimSince > FOLDER_REORDER_MS -> {
                                                        arrange.previewReorder(live, to)
                                                        aimSince = 0L
                                                    }
                                                }
                                                aim = to
                                                continue
                                            }
                                            aimSince = 0L
                                            edgeSince = 0L
                                            if (outSince == 0L) outSince = now
                                            if (now - outSince <= FOLDER_DRAG_EXIT_MS) continue
                                            arrange.folderPreview = null
                                            val live = resolveFolder(entry)
                                            val homeWillDissolve =
                                                entry.ref is HomeFolderRef && live != null && live.apps.size <= 2
                                            if (homeWillDissolve) {
                                                session.closeEmpty(
                                                    entry.ref.key,
                                                    live.copy(apps = live.apps.filterNot { it.key == tapped.key }),
                                                )
                                            } else {
                                                session.dismiss(live)
                                            }
                                            sorting = false
                                            outSince = 0L
                                        }
                                        state.gridBridge?.updateCarry(position, now)
                                    }
                                    if (sorting) {
                                        val preview = arrange.folderPreview?.apps
                                        val to = preview?.indexOfFirst { it.key == tapped.key } ?: -1
                                        if (preview != null && to >= 0 && to != hitIndex) {
                                            when (source) {
                                                is CarrySource.Home -> runtime.widgets.shortcuts.moveBefore(tapped.key, preview.getOrNull(to + 1)?.key)
                                                is CarrySource.Dock -> dockState.moveAppByKey(source.folderIndex, source.appKey, to)
                                            }
                                        }
                                    } else {
                                        state.gridBridge?.commitCarry(moved)
                                    }
                                    return moved
                                } finally {
                                    if (arrange.carry?.item?.key == tapped.key) arrange.drop()
                                    draggingFromFolder.value = false
                                }
                            }

                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                val entry = activeNow ?: return@awaitEachGesture
                                val start = down.position
                                val folder = resolveFolder(entry)
                                if (folder == null) {
                                    session.dismiss()
                                    return@awaitEachGesture
                                }
                                val (wNow, hNow, cellMeta) = geometrySizeNow
                                val safe = safeInsetsNow
                                val anchor = resolveRestAnchor(entry)
                                val fg =
                                    FolderGeometry(
                                        width = wNow,
                                        height = hNow,
                                        cellW = cellMeta.first,
                                        cellH = cellMeta.second,
                                        gap = cellMeta.third,
                                        count = folder.apps.size,
                                        density = this,
                                        anchor = anchor?.center,
                                        safeLeft = safe.left,
                                        safeTop = safe.top,
                                        safeRight = safe.right,
                                        safeBottom = safe.bottom,
                                        compactGrid = compactNow,
                                    )
                                val imeLiftPx =
                                    computeFolderImeLift(
                                        panelTop = fg.panel.top,
                                        panelBottom = fg.panel.bottom,
                                        screenHeight = hNow,
                                        imeBottomPx = ime.getBottom(this),
                                        safeTop = safe.top,
                                        clearancePx = 16.dp.roundToPx(),
                                        topMarginPx = FOLDER_PANEL_MARGIN.roundToPx(),
                                    ).roundToInt()
                                val visiblePanel =
                                    IntRect(
                                        fg.panel.left,
                                        fg.panel.top + imeLiftPx,
                                        fg.panel.right,
                                        fg.panel.bottom + imeLiftPx,
                                    )
                                val visibleFooter =
                                    IntRect(
                                        fg.footer.left,
                                        fg.footer.top + imeLiftPx,
                                        fg.footer.right,
                                        fg.footer.bottom + imeLiftPx,
                                    )
                                val visibleIndicator =
                                    IntRect(
                                        fg.indicator.left,
                                        fg.indicator.top + imeLiftPx,
                                        fg.indicator.right,
                                        fg.indicator.bottom + imeLiftPx,
                                    )

                                if (!visiblePanel.has(start) && session.actionBarRect?.has(start) != true) {
                                    down.consume()
                                    var drifted = false
                                    val released =
                                        trackUntilUp(down.id) { position ->
                                            if ((position - start).getDistance() > viewConfiguration.touchSlop) drifted = true
                                        }
                                    if (released != null && !drifted) {
                                        if (session.naming) {
                                            session.stopNaming()
                                        } else {
                                            session.dismiss(folder)
                                        }
                                    }
                                    return@awaitEachGesture
                                }

                                if (session.naming) return@awaitEachGesture
                                if (visibleFooter.has(start) || visibleIndicator.has(start)) return@awaitEachGesture

                                val curPage = (pagerHandles[entry.id]?.currentPage?.invoke() ?: 0).coerceIn(0, (fg.pageCount - 1).coerceAtLeast(0))
                                val pageStart = curPage * fg.perPage
                                val pageEnd = (pageStart + fg.perPage).coerceAtMost(folder.apps.size)
                                val hit =
                                    (pageStart until pageEnd).firstOrNull { idx ->
                                        val r = fg.appInPage(idx - pageStart)
                                        val shifted = IntRect(r.left, r.top + imeLiftPx, r.right, r.bottom + imeLiftPx)
                                        shifted.has(start)
                                    }
                                if (session.selectedKey != null) {
                                    if (session.actionBarRect?.has(start) == true) return@awaitEachGesture
                                    down.consume()
                                    if (hit != null && folder.apps[hit].key == session.selectedKey) {
                                        session.holding = true
                                        val moved =
                                            try {
                                                dragFolderItem(down.id, start, entry, fg, hit, folder)
                                            } finally {
                                                session.holding = false
                                            }
                                        if (moved) session.selectedKey = null
                                    } else {
                                        session.selectedKey = null
                                        trackUntilUp(down.id)
                                    }
                                    return@awaitEachGesture
                                }

                                if (hit == null) return@awaitEachGesture

                                if (!awaitLongPress(down.id, start)) return@awaitEachGesture
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                val appRect = fg.appInPage(hit - pageStart)
                                val loc = IntArray(2)
                                view.getLocationOnScreen(loc)
                                session.selectedBounds =
                                    android.graphics.Rect(
                                        loc[0] + appRect.left,
                                        loc[1] + appRect.top + imeLiftPx,
                                        loc[0] + appRect.right,
                                        loc[1] + appRect.bottom + imeLiftPx,
                                    )
                                session.holding = true
                                val moved =
                                    try {
                                        dragFolderItem(down.id, start, entry, fg, hit, folder)
                                    } finally {
                                        session.holding = false
                                    }
                                if (!moved) {
                                    session.selectedKey = folder.apps[hit].key
                                }
                            }
                        }
                    },
                ),
        ) {
            val panels = session.closing + listOfNotNull(session.active)
            for (entry in panels) {
                val folder = resolveFolder(entry)
                val isCurrentActive = session.active?.id === entry.id
                key(entry.id) {
                    LaunchedEffect(folder == null, entry.id, entry.phase) {
                        if (folder == null) {
                            if (entry.phase == FolderPhase.Closing) {
                                session.markClosed(entry.id)
                            } else {
                                session.closeEmpty(entry.ref.key, entry.snapshot)
                            }
                        }
                    }
                    if (folder != null) {
                        val restAnchor = resolveRestAnchor(entry)
                    val openAnchor = entry.anchor ?: restAnchor
                    val geometry =
                        remember(
                            folder.key,
                            folder.apps.size,
                            width,
                            height,
                            cellW,
                            cellH,
                            gap,
                            restAnchor,
                            safeLeft,
                            safeTop,
                            safeRight,
                            safeBottom,
                            compactGrid,
                        ) {
                            geometryFor(folder, restAnchor)
                        }
                    FolderPanel(
                        folder = folder,
                        geometry = geometry,
                        render = { item, placed, focused ->
                            val shortcut = item as Shortcut
                            val label = remember(shortcut.key, runtime.androidApps.labels) { runtime.shortcutLabel(shortcut) }
                            val icon = runtime.shortcutIcon(shortcut, mono)
                            var keyed by remember(shortcut.key) { mutableStateOf(false) }
                            val keyTile =
                                placed.keyActivated(
                                    onTap = {
                                        if (isCurrentActive && entry.phase != FolderPhase.Closing) {
                                            runtime.open(shortcut, anchorView = view)
                                            if (shortcut.owl != null) session.closeImmediately(folderLift)
                                        }
                                    },
                                    onLongPress = {
                                        if (isCurrentActive && entry.phase != FolderPhase.Closing) {
                                            session.selectedKey = shortcut.key
                                        }
                                    },
                                ) { keyed = it.hasFocus }
                            ShortcutTile(
                                shortcut = shortcut,
                                label = label,
                                icon = icon,
                                focused = focused || keyed,
                                modifier = keyTile,
                                onTap = {},
                                onTapWithBounds = { bounds ->
                                    if (!isCurrentActive || entry.phase == FolderPhase.Closing) return@ShortcutTile
                                    if (session.selectedKey != null) {
                                        session.selectedKey = null
                                    } else {
                                        runtime.open(shortcut, anchorView = view, sourceBounds = bounds)
                                        if (shortcut.owl != null) {
                                            session.closeImmediately(folderLift)
                                        }
                                    }
                                },
                                paused = runtime.androidApps.paused(shortcut.profile),
                                clone = runtime.androidApps.cloned(shortcut.profile),
                                dot = runtime.hasDot(shortcut),
                            )
                        },
                        previewGhost = { item, placed ->
                            val shortcut = item as Shortcut
                            val label = remember(shortcut.key, runtime.androidApps.labels) { runtime.shortcutLabel(shortcut) }
                            val icon = runtime.shortcutIcon(shortcut, mono)
                            FolderPreviewGhostTile(label = label, icon = icon, modifier = placed)
                        },
                        carried = arrange.carry?.item?.key?.takeIf { isCurrentActive },
                        selected = session.selectedKey.takeIf { isCurrentActive && !session.holding && entry.phase != FolderPhase.Closing },
                        actions = { item ->
                            val shortcut = item as? Shortcut
                            val app = shortcut?.component?.let { runtime.androidApps.pinned(it, shortcut.profile) }
                            val (menu, offered) =
                                offeredShortcuts(item.key) {
                                    app?.let {
                                        shortcutMenu(
                                            runtime,
                                            it,
                                            page = { state.currentPage },
                                            launchFrom = view,
                                            launchBounds = { session.selectedBounds },
                                            onOpen = { session.selectedKey = null },
                                        )
                                    }
                                }
                            if (offered != null) {
                                LauncherDirection {
                                    Column {
                                        if (menu != null && offered.isNotEmpty()) {
                                            MenuItems(emptyList(), { session.selectedKey = null }, minWidth = 160.dp, itemPadding = 12.dp) {
                                                ShortcutRows(offered, menu, { session.selectedKey = null }, TextSize.Item, rule = false)
                                            }
                                            Spacer(Modifier.height(6.dp))
                                        }
                                        EditBar {
                                            NativeWidgetAppAction(runtime, app) { selectedApp ->
                                                session.selectedKey = null
                                                session.dismiss(folder)
                                                state.pickNativeWidgets(runtime, selectedApp.component.packageName, runtime.nativeWidgets.profile(selectedApp.profile))
                                            }
                                            when (val ref = entry.ref) {
                                                is DockFolderRef -> {
                                                    val dockFolder = resolveDockFolder(ref)
                                                    val appIdx = folder.apps.indexOfFirst { it.key == item.key }
                                                    if (dockFolder != null && appIdx > 0) {
                                                        EditAction(stringResource(R.string.editor_key_left)) {
                                                            dockState.moveApp(dockFolder.index, appIdx, appIdx - 1)
                                                        }
                                                    }
                                                    if (dockFolder != null && appIdx in 0 until dockFolder.apps.lastIndex) {
                                                        EditAction(stringResource(R.string.editor_key_right)) {
                                                            dockState.moveApp(dockFolder.index, appIdx, appIdx + 1)
                                                        }
                                                    }
                                                    if (app != null) {
                                                        EditAction(stringResource(R.string.onesearch_action_info)) {
                                                            session.selectedKey = null
                                                            runtime.androidApps.openInfo(app)
                                                        }
                                                    }
                                                    if (dockFolder != null && appIdx >= 0) {
                                                        EditAction(stringResource(R.string.home_remove), Palette.red) {
                                                            session.selectedKey = null
                                                            val removal = dockState.removeApp(dockFolder.index, appIdx)
                                                            if (removal == DockRemoval.Folder) {
                                                                session.closeEmpty(ref.key, folder.copy(apps = emptyList()))
                                                                shiftDockBoundsAfterRemoval(state.dockFolderBounds, dockFolder.index)
                                                                session.remapDockAfterRemoval(dockFolder.index)
                                                            }
                                                        }
                                                    }
                                                }
                                                is HomeFolderRef -> {
                                                    val spec = shortcut?.owl?.let(runtime.widgets.specs::app)
                                                    if (spec != null) {
                                                        EditAction(stringResource(R.string.home_edit)) {
                                                            session.selectedKey = null
                                                            state.withAgent(runtime, "Edit ${spec.name}") { editWidgetCommand(it, spec) }
                                                        }
                                                    }
                                                    if (spec != null && (!dev.omalauncher.voice.VOICE_MODE_ENABLED || runtime.voice.canTalk)) {
                                                        VoiceEditAction {
                                                            session.selectedKey = null
                                                            runtime.editByVoice(spec)
                                                        }
                                                    }
                                                    if (spec != null && !runtime.widgets.isAgentWidget(spec)) {
                                                        EditAction(stringResource(R.string.home_share)) {
                                                            session.selectedKey = null
                                                            session.dismiss(folder)
                                                            state.sharing = spec
                                                        }
                                                    }
                                                    if (app != null) {
                                                        EditAction(stringResource(R.string.onesearch_action_info)) {
                                                            session.selectedKey = null
                                                            runtime.androidApps.openInfo(app)
                                                        }
                                                    }
                                                    EditAction(stringResource(R.string.home_remove), Palette.red) {
                                                        session.selectedKey = null
                                                        runtime.widgets.shortcuts.remove(item.key)
                                                        val stillExists = runtime.widgets.shortcuts.onGrid().any { it.key == ref.key }
                                                        if (!stillExists) {
                                                            session.closeEmpty(ref.key, folder.copy(apps = folder.apps.filterNot { it.key == item.key }))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        onBar = { if (isCurrentActive) session.actionBarRect = it },
                        naming = isCurrentActive && session.naming && entry.phase != FolderPhase.Closing,
                        onStartNaming = { if (isCurrentActive) session.startNaming() },
                        onName = { newName ->
                            when (val ref = entry.ref) {
                                is HomeFolderRef -> runtime.widgets.shortcuts.rename(ref.key, newName)
                                is DockFolderRef -> resolveDockFolder(ref)?.let { dockState.rename(it.index, newName) }
                            }
                        },
                        onNamed = session::stopNaming,
                        openStartRect = openAnchor,
                        closeTargetRect = restAnchor,
                        closing = entry.phase == FolderPhase.Closing,
                        isDock = entry.ref is DockFolderRef,
                        initialIndex = entry.initialIndex,
                        safeTop = safeTop,
                        backProgressProvider = { if (isCurrentActive) backProgress.value else 0f },
                        backEdgeLeftProvider = { backEdgeLeft.value },
                        onPagerHandle = { handle ->
                            if (handle == null) pagerHandles.remove(entry.id) else pagerHandles[entry.id] = handle
                        },
                        onRendered = {
                            session.visual.markRendered(entry.id, entry.ref.key, removedEmpty = entry.removedEmpty)
                        },
                        onProgress = { value ->
                            session.visual.report(entry.id, entry.ref.key, value, removedEmpty = entry.removedEmpty)
                            folderLift.floatValue = session.visual.maxLift.floatValue
                        },
                        onClosed = {
                            pagerHandles.remove(entry.id)
                            session.markClosed(entry.id)
                            folderLift.floatValue = session.visual.maxLift.floatValue
                        },
                    )
                    }
                }
            }
        }

        if (shortcutCarry != null) {
            val carriedShortcut = shortcutCarry.item as Shortcut
            val label = remember(carriedShortcut.key, runtime.androidApps.labels) { runtime.shortcutLabel(carriedShortcut) }
            val icon = runtime.shortcutIcon(carriedShortcut, mono)
            key(carriedShortcut.key) {
                ShortcutTile(
                    shortcut = carriedShortcut,
                    label = label,
                    icon = icon,
                    focused = true,
                    modifier =
                        Modifier
                            .offset {
                                val at = arrange.finger - shortcutCarry.grab
                                IntOffset(at.x.roundToInt(), at.y.roundToInt())
                            }
                            .size(with(density) { shortcutCarry.widthPx.toDp() }, with(density) { shortcutCarry.heightPx.toDp() })
                            .zIndex(6f)
                            .graphicsLayer {
                                scaleX = 0.96f
                                scaleY = 0.96f
                                alpha = 0.85f
                            },
                    onTap = {},
                    paused = runtime.androidApps.paused(carriedShortcut.profile),
                    clone = runtime.androidApps.cloned(carriedShortcut.profile),
                    dot = runtime.hasDot(carriedShortcut),
                )
            }
        }
    }
}
