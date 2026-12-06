package dev.omalauncher.ui.home

import android.os.SystemClock
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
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
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.app
import dev.omalauncher.widgets.editWidgetCommand
import kotlin.math.roundToInt

private const val FOLDER_REORDER_MS = 250L
private const val FOLDER_DRAG_EXIT_MS = 400L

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
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val mono = LauncherStyle.monochromeIcons
    val scrimMaxAlpha = if (Palette.isLight) 0.22f else 0.36f
    val ime = WindowInsets.ime
    val safeTop = WindowInsets.statusBars.union(WindowInsets.displayCutout).getTop(density)
    val safeBottom = WindowInsets.navigationBars.getBottom(density) + with(density) { (PromptBarHeight + EdgeGap).roundToPx() }

    BackHandler(enabled = session.hasOpen && !session.naming && !state.homeMenuOpen) {
        if (session.selectedKey != null) session.selectedKey = null else session.dismiss()
    }

    val panelProgress = remember { HashMap<Any, Float>() }
    val maxLift = remember { mutableFloatStateOf(0f) }

    fun reportProgress(
        id: Any,
        value: Float,
    ) {
        if (value <= 0.001f) {
            panelProgress.remove(id)
        } else {
            panelProgress[id] = value
        }
        val m = (panelProgress.values.maxOrNull() ?: 0f).coerceIn(0f, 1f)
        maxLift.floatValue = m
        folderLift.floatValue = m
    }

    DisposableEffect(Unit) {
        onDispose {
            panelProgress.clear()
            maxLift.floatValue = 0f
            folderLift.floatValue = 0f
        }
    }

    fun resolveDockFolder(ref: DockFolderRef): DockFolder? =
        dockState.folders.firstOrNull { it.key == ref.key }

    fun resolveFolder(entry: OpenFolder): Folder? {
        if (entry.phase == FolderPhase.Closing && entry.snapshot != null) return entry.snapshot
        return when (val ref = entry.ref) {
            is HomeFolderRef ->
                (runtime.widgets.shortcuts.onGrid().firstOrNull { it.key == ref.key } as? Folder) ?: entry.snapshot
            is DockFolderRef ->
                resolveDockFolder(ref)?.toHomeFolder() ?: entry.snapshot
        }
    }

    fun resolveAnchor(entry: OpenFolder): Rect? =
        when (val ref = entry.ref) {
            is HomeFolderRef -> state.homeFolderBounds[ref.key] ?: state.gridBridge?.folderAnchor?.invoke(ref.key) ?: entry.anchor
            is DockFolderRef -> state.dockFolderBounds[ref.key] ?: entry.anchor
        }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .zIndex(8f),
    ) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val defaultGap = with(density) { HomeGap.roundToPx() }
        val defaultEdge = with(density) { EdgeGap.roundToPx() }
        val saved = runtime.widgets.layout.geometry
        val cellW = saved?.first?.takeIf { it > 0f } ?: ((width - defaultEdge * 2).coerceAtLeast(1) / 4f)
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
                safeTop = safeTop,
                safeBottom = safeBottom,
            )

        val activeNow by rememberUpdatedState(session.active)
        val dockFoldersNow by rememberUpdatedState(dockState.folders)
        val geometrySizeNow by rememberUpdatedState(Triple(width, height, Triple(cellW, cellH, gap)))
        val draggingFromFolder = remember { androidx.compose.runtime.mutableStateOf(false) }

        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val a = scrimMaxAlpha * maxLift.floatValue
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
                        var moved = false
                        var position = start
                        var sorting = true
                        var aim = -1
                        var aimSince = 0L
                        var outSince = 0L
                        draggingFromFolder.value = true
                        try {
                        while (true) {
                            val waiting = aimSince > 0L || outSince > 0L || state.gridBridge?.waitingAtEdge?.invoke() == true
                            val event = withTimeoutOrNull(if (waiting) 50L else Long.MAX_VALUE) { awaitPointerEvent(PointerEventPass.Initial) }
                            if (event != null) {
                                val c = event.changes.firstOrNull { it.id == downId } ?: break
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
                            val now = SystemClock.uptimeMillis()
                            if (sorting) {
                                arrange.finger = position
                                if (fg.panel.has(position)) {
                                    outSince = 0L
                                    val live = resolveFolder(entry) ?: continue
                                    val to = live.apps.indices.minByOrNull { (fg.app(it).center.toOffset() - position).getDistanceSquared() } ?: continue
                                    val curIdx =
                                        when (source) {
                                            is CarrySource.Home -> live.apps.indexOfFirst { it.key == tapped.key }
                                            is CarrySource.Dock ->
                                                dockFoldersNow.firstOrNull { it.key == entry.ref.key }?.apps
                                                    ?.indexOfFirst { normalizeDockAppKey(it.key) == normalizeDockAppKey(source.appKey) }
                                                    ?: -1
                                        }
                                    when {
                                        to == curIdx -> aimSince = 0L
                                        to != aim || aimSince == 0L -> aimSince = now
                                        now - aimSince > FOLDER_REORDER_MS -> {
                                            when (source) {
                                                is CarrySource.Home ->
                                                    runtime.widgets.shortcuts.moveBefore(tapped.key, live.apps.filter { it.key != tapped.key }.getOrNull(to)?.key)
                                                is CarrySource.Dock ->
                                                    dockState.moveAppByKey(source.folderIndex, source.appKey, to)
                                            }
                                            aimSince = 0L
                                        }
                                    }
                                    aim = to
                                    continue
                                }
                                aimSince = 0L
                                if (outSince == 0L) outSince = now
                                if (now - outSince <= FOLDER_DRAG_EXIT_MS) continue
                                session.dismiss(resolveFolder(entry))
                                sorting = false
                                outSince = 0L
                            }
                            state.gridBridge?.updateCarry(position, now)
                        }
                        if (sorting) {
                            arrange.drop()
                        } else {
                            state.gridBridge?.commitCarry(moved)
                        }
                        return moved
                        } finally {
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
                        val anchor = resolveAnchor(entry)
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
                                safeTop = safeTop,
                                safeBottom = safeBottom,
                            )
                        val imeBottom = if (session.naming) ime.getBottom(this) else 0
                        val renameLift =
                            if (imeBottom > 0) {
                                (fg.panel.bottom + 16.dp.roundToPx() - (hNow - imeBottom)).coerceAtLeast(0)
                            } else {
                                0
                            }
                        val visiblePanel = IntRect(fg.panel.left, fg.panel.top - renameLift, fg.panel.right, fg.panel.bottom - renameLift)

                        if (!visiblePanel.has(start) && session.actionBarRect?.has(start) != true) {
                            down.consume()
                            var drifted = false
                            val released =
                                trackUntilUp(down.id) { position ->
                                    if ((position - start).getDistance() > viewConfiguration.touchSlop) drifted = true
                                }
                            if (released != null && !drifted) {
                                session.dismiss(folder)
                            }
                            return@awaitEachGesture
                        }

                        if (session.naming) return@awaitEachGesture
                        if (fg.header.has(start)) return@awaitEachGesture

                        val hit = folder.apps.indices.firstOrNull { fg.app(it).has(start) }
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

                        if (hit == null) {
                            down.consume()
                            trackUntilUp(down.id)
                            return@awaitEachGesture
                        }

                        if (!awaitLongPress(down.id, start)) return@awaitEachGesture
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        val appRect = fg.app(hit)
                        val loc = IntArray(2)
                        view.getLocationOnScreen(loc)
                        session.selectedBounds =
                            android.graphics.Rect(
                                loc[0] + appRect.left,
                                loc[1] + appRect.top,
                                loc[0] + appRect.right,
                                loc[1] + appRect.bottom,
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
                if (folder == null) {
                    if (entry.phase == FolderPhase.Closing) {
                        session.markClosed(entry.id)
                    } else {
                        session.dismiss()
                    }
                    continue
                }
                val isCurrentActive = session.active?.id === entry.id
                val anchor = resolveAnchor(entry)
                val geometry =
                    remember(folder.key, folder.apps.size, width, height, cellW, cellH, gap, anchor, safeTop, safeBottom) {
                        geometryFor(folder, anchor)
                    }
                key(entry.id) {
                    FolderPanel(
                        folder = folder,
                        geometry = geometry,
                        render = { item, placed, focused ->
                            val shortcut = item as Shortcut
                            val label = remember(shortcut.key, runtime.androidApps.labels) { runtime.shortcutLabel(shortcut) }
                            val icon = runtime.shortcutIcon(shortcut, mono)
                            ShortcutTile(
                                shortcut = shortcut,
                                label = label,
                                icon = icon,
                                focused = focused,
                                modifier = placed,
                                onTap = {},
                                onTapWithBounds = { bounds ->
                                    if (!isCurrentActive || entry.phase == FolderPhase.Closing) return@ShortcutTile
                                    if (session.selectedKey != null) {
                                        session.selectedKey = null
                                    } else {
                                        runtime.open(shortcut, anchorView = view, sourceBounds = bounds)
                                        session.closeAfterLaunch(folderLift)
                                    }
                                },
                                paused = runtime.androidApps.paused(shortcut.profile),
                                clone = runtime.androidApps.cloned(shortcut.profile),
                                dot = runtime.hasDot(shortcut),
                            )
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
                                            onOpen = { session.closeAfterLaunch(folderLift) },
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
                                                            session.dismiss(folder)
                                                            runtime.androidApps.openInfo(app)
                                                        }
                                                    }
                                                    if (dockFolder != null && appIdx >= 0) {
                                                        EditAction(stringResource(R.string.home_remove), Palette.red) {
                                                            session.selectedKey = null
                                                            val becameEmpty = dockState.removeApp(dockFolder.index, appIdx)
                                                            if (becameEmpty) session.closeEmpty(ref.key, folder)
                                                        }
                                                    }
                                                }
                                                is HomeFolderRef -> {
                                                    val spec = shortcut?.owl?.let(runtime.widgets.specs::app)
                                                    if (spec != null) {
                                                        EditAction(stringResource(R.string.home_edit)) {
                                                            session.closeAfterLaunch(folderLift)
                                                            state.withAgent(runtime, "Edit ${spec.name}") { editWidgetCommand(it, spec) }
                                                        }
                                                    }
                                                    if (spec != null && runtime.voice.canTalk) {
                                                        VoiceEditAction {
                                                            session.closeAfterLaunch(folderLift)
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
                                                            session.dismiss(folder)
                                                            runtime.androidApps.openInfo(app)
                                                        }
                                                    }
                                                    EditAction(stringResource(R.string.home_remove), Palette.red) {
                                                        session.selectedKey = null
                                                        runtime.widgets.shortcuts.remove(item.key)
                                                        val stillExists = runtime.widgets.shortcuts.onGrid().any { it.key == ref.key }
                                                        if (!stillExists) session.closeEmpty(ref.key, folder)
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
                        anchorRect = anchor,
                        phase = entry.phase,
                        drawScrim = false,
                        onProgress = { reportProgress(entry.id, it) },
                        onOpened = { session.markOpened(entry.id) },
                        onClosed = {
                            reportProgress(entry.id, 0f)
                            session.markClosed(entry.id)
                        },
                    )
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
