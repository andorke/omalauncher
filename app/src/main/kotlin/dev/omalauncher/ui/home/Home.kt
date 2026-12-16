package dev.omalauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import android.app.WallpaperManager
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import dev.omalauncher.widgets.FACE_PAGE
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.NativeWidgetItem
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.app
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemBars
import dev.omalauncher.theme.Style
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.LinuxState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import dev.omalauncher.widgets.render.LocalHomeTiles
import dev.omalauncher.widgets.editWidgetCommand
import dev.omalauncher.widgets.fixDependenciesCommand
import dev.omalauncher.widgets.newOwlCommand
import dev.omalauncher.overlay.overlayWorkspaceTransform
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.ExtraKeys
import dev.omalauncher.ui.ExtraKeysHeight
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.KeyboardSink
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.MenuItems
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.extraKeysWanted
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.ui.keyActivated

@Composable
fun HomeScreen(
    runtime: Runtime,
    state: LauncherState,
    modifier: Modifier = Modifier,
    folderLift: MutableFloatState? = null,
) {
    val engine = runtime.widgets
    val linuxState = linuxPhase(runtime)
    val context = androidx.compose.ui.platform.LocalContext.current
    fun takeFromDock(source: CarrySource.Dock, app: Shortcut, page: Int): Shortcut? {
        val created = engine.shortcuts.takeFromDock(app, page) { state.removeDockSource(source) }
        if (created == null) android.widget.Toast.makeText(context, R.string.home_dock_transfer_failed, android.widget.Toast.LENGTH_LONG).show()
        return created
    }
    val arrange = state.arrange
    val haptics = LocalHapticFeedback.current
    val screen =
        when {
            coverScreen() -> Screen.COVER
            unfoldedScreen() -> Screen.UNFOLDED
            else -> Screen.MAIN
        }
    SideEffect { engine.show(screen) }
    val per = if (showsTwoPages(windowSize())) 2 else 1
    fun faceOn(page: Int?) = page?.let { engine.layout.owner(engine.itemsOn(it)) as? WidgetItem }?.takeIf { it.isFace }
    val pageNumbers =
        pagerPages(
            engine.pages,
            lastEmpty = engine.itemsOn(engine.pages.last()).isEmpty(),
            // Compose's pager: a page added before the one on screen would shift it under the finger.
            emptyPageLeft = LauncherStyle.emptyPageLeft,
            emptyPageRight = LauncherStyle.emptyPageRight || arrange.carry != null,
            firstIsFace = faceOn(engine.pages.first()) != null,
        )
    fun full(page: Int?) = page != null && faceOn(page) != null
    val slots = if (engine.loaded) slotsOf(pageNumbers, per, ::full) else emptyList()
    fun slotOf(page: Int) = slots.indexOfFirst { page in it }
    fun homePage() = homePageIn(engine.pages, LauncherStyle.homePage)
    val pager = key(engine.loaded) { rememberPagerState(initialPage = slotOf(homePage()).coerceAtLeast(0)) { slots.size } }
    var showPage by remember { mutableStateOf<Int?>(null) }
    val currentSlots by rememberUpdatedState(slots)
    LaunchedEffect(showPage) {
        val page = showPage ?: return@LaunchedEffect
        try {
            withTimeoutOrNull(2_000) { snapshotFlow { currentSlots.indexOfFirst { page in it } }.first { it >= 0 } }?.let { pager.scrollToPage(it) }
        } finally {
            if (showPage == page) showPage = null
        }
    }

    LaunchedEffect(runtime.nativeWidgets.added) {
        runtime.nativeWidgets.added?.let { (on, page, _) ->
            runtime.nativeWidgets.consumeAdded()
            if (on == screen) showPage = page
            state.nativeWidgetPicker = null
        }
    }
    val terminals = runtime.terminals
    LaunchedEffect(terminals, state) {
        snapshotFlow { state.editing != null || state.folders.hasOpen }
            .distinctUntilChanged()
            .collect { terminals.editing = it }
    }
    // A BackHandler composed later takes Back first.
    BackHandler(enabled = terminals.locked) { terminals.unlock() }
    BackHandler(enabled = terminals.typing) { terminals.deactivate() }
    val page = terminals.browser
    BackHandler(enabled = page != null && page.canGoBack) { page?.back() }
    BackHandler(enabled = state.homeMenuOpen) { state.homeMenuOpen = false }
    BackHandler(enabled = state.editing != null && !state.homeMenuOpen) { state.editing = null }
    BackHandler(enabled = state.overlayActive) { state.closeOverlay(true) }
    LaunchedEffect(engine) {
        engine.launcherAction = { action ->
            when (action) {
                // "themes" from before the screen was style; widgets still send it.
                "style", "themes" -> state.show(SettingsPage.Style)
                "agents" -> state.show(SettingsPage.Agents)
                "store" -> state.show(SettingsPage.Store)
                "store:apps" -> state.show(SettingsPage.AppStore)
                "linux" -> state.show(SettingsPage.Linux)
                "drawer" -> state.open()
                "settings" -> state.show()
                else ->
                    action.removePrefix("page:").takeIf { it != action }?.toIntOrNull()?.let {
                        state.close()
                        state.closePull()
                        state.closeScreens()
                        engine.openScreen = null
                        state.requestedPage = it
                    }
            }
        }
    }
    var shownPer by remember { mutableIntStateOf(per) }
    LaunchedEffect(per) {
        if (per == shownPer) return@LaunchedEffect
        val i = slotOf(engine.activePage)
        shownPer = per
        if (i >= 0) pager.scrollToPage(i)
    }
    val lastPage = remember { HashMap<Screen, Int>() }
    var shownScreen by remember { mutableStateOf(screen) }
    LaunchedEffect(screen) {
        if (screen == shownScreen) return@LaunchedEffect
        shownScreen = screen
        state.editing = null
        state.folders.closeImmediately()
        arrange.drop()
        showPage = lastPage[screen] ?: homePage()
    }
    val listed = remember { arrayOf(slots) }
    val settledPage = pager.settledPage
    LaunchedEffect(settledPage, slots, engine.loaded) {
        if (!engine.loaded) return@LaunchedEffect
        if (slots != listed[0]) {
            if (listed[0].isEmpty()) engine.activePage = slots.getOrNull(settledPage)?.first() ?: 1
            listed[0] = slots
            val i = slotOf(engine.activePage)
            if (showPage == null && i >= 0 && i != pager.currentPage) {
                pager.scrollToPage(i)
                return@LaunchedEffect
            }
        }
        engine.activePage = slots.getOrNull(settledPage)?.first() ?: 1
        if (engine.layout.screen == shownScreen && showPage == null) lastPage[shownScreen] = engine.activePage
        state.currentPage = engine.activePage.takeIf { !full(it) } ?: homePage().takeIf { !full(it) } ?: 1
    }
    val shown = slots.getOrElse(settledPage) { listOf(1) }
    val faceTyping = shown.mapNotNull(::faceOn).any { f -> engine.instance(f.spec)?.let(terminals::typingIn) == true }
    val faceShowing = shown.all(::full)
    val statusBarAway = shown.all { faceOn(it)?.let { f -> engine.instance(f.spec) }?.showsStatusBar() == false }
    LaunchedEffect(engine, shown) {
        snapshotFlow {
            val showing = shown.flatMap(engine::itemsOn).filterIsInstance<WidgetItem>().mapNotNullTo(HashSet()) { engine.instance(it.spec) }
            showing to showing.filterTo(HashSet()) { it.holdsHome() }
        }.collect { (showing, holding) -> terminals.holdWidgets(showing, holding) }
    }
    val fullSlots = slots.map { it.all(::full) }
    val homePageNum = homePage()
    val deckActive =
        isAgentDeckActive(
            deckEnabled = LauncherStyle.agentDeck,
            faceShowing = faceShowing,
            activePage = engine.activePage,
            homePage = homePageNum,
            panelShown = false,
        )
    var deckMode by remember { mutableStateOf(AgentDeckMode.fromId(LauncherStyle.agentDeckMode)) }
    LaunchedEffect(LauncherStyle.agentDeckMode) { deckMode = AgentDeckMode.fromId(LauncherStyle.agentDeckMode) }
    LaunchedEffect(runtime.agents.installed, runtime.agents.default?.bin) {
        runtime.agentHub.syncInstalled(runtime.agents.installed)
    }
    LaunchedEffect(deckActive, state.homeCovered) { runtime.glance.setVisible(deckActive && !state.homeCovered) }
    BackHandler(enabled = deckActive && deckMode == AgentDeckMode.Full) {
        if (state.drawerShown) state.close() else deckMode = AgentDeckMode.Split
    }
    SideEffect {
        state.faceShowing = faceShowing
        state.agentDeckActive = deckActive
        state.statusBarAway = statusBarAway
        state.homePageCount = pager.pageCount
        state.homePagePosition = { pager.currentPage + pager.currentPageOffsetFraction }
        state.barShift = { barShift(fullSlots, pager.currentPage + pager.currentPageOffsetFraction) }
    }
    // Android passes the wallpaper offsets on to our live wallpaper.
    val view = LocalView.current
    DisposableEffect(engine, view) {
        engine.view = view
        onDispose { if (engine.view === view) engine.view = null }
    }
    LaunchedEffect(pager, view) {
        val wallpapers = WallpaperManager.getInstance(view.context)
        var lastSentOffset = Float.NaN
        var lastSentMs = 0L
        var lastSteps = -1
        snapshotFlow {
            val last = pager.pageCount - 1
            val offset = if (last <= 0) 0.5f else ((pager.currentPage + pager.currentPageOffsetFraction) / last).coerceIn(0f, 1f)
            // A live wallpaper just picked starts out centered.
            Triple(offset, runtime.themes.liveWallpaperActive, pager.isScrollInProgress)
        }.collect { (offset, live, scrolling) ->
            state.wallpaperOffset = offset
            if (live) {
                val nowMs = android.os.SystemClock.uptimeMillis()
                if (shouldSendWallpaperOffset(offset, lastSentOffset, nowMs, lastSentMs, scrolling)) {
                    view.windowToken?.let {
                        val pages = pager.pageCount
                        if (pages != lastSteps) {
                            wallpapers.setWallpaperOffsetSteps(if (pages > 1) 1f / (pages - 1) else 1f, 1f)
                            lastSteps = pages
                        }
                        wallpapers.setWallpaperOffsets(it, offset, 0.5f)
                        lastSentOffset = offset
                        lastSentMs = nowMs
                    }
                }
            }
        }
    }
    LaunchedEffect(settledPage) { terminals.deactivate() }
    val typing = terminals.active != null
    LaunchedEffect(typing) { if (!typing) terminals.keyboard?.hide() }
    DisposableEffect(state) {
        state.onHomeAgain = { if (state.folders.hasOpen) state.folders.dismiss() else state.requestedPage = homePage() }
        onDispose { state.onHomeAgain = {} }
    }
    val request = state.pageRequest
    LaunchedEffect(request) {
        if (request == null) return@LaunchedEffect
        try {
            request.page?.let { page ->
                val slot = slotOf(page)
                if (slot < 0) return@LaunchedEffect
                pager.animateScrollToPage(slot)
                if (page !in currentSlots.getOrNull(pager.settledPage).orEmpty()) return@LaunchedEffect
            }
            val ref = request.folder ?: return@LaunchedEffect
            if (state.pageRequest !== request || !canOpenFolder(state) || state.folders.hasOpen) return@LaunchedEffect
            val anchor = when (ref) {
                is HomeFolderRef -> state.homeFolderBounds[ref.key] ?: state.gridBridge?.folderAnchor?.invoke(ref.key)
                is DockFolderRef -> state.dockFolderBounds[ref.key]
            }
            state.folders.tap(ref, anchor, initialIndex = request.index)
        } finally {
            if (state.pageRequest === request) state.pageRequest = null
        }
    }

    fun remove(item: HomeItem) {
        state.editing = null
        when (item) {
            is WidgetItem -> engine.removeWidget(item.spec)
            is NativeWidgetItem -> runtime.nativeWidgets.flow.remove(item.key)
            is Shortcut, is Folder -> engine.shortcuts.remove(item.key)
        }
        engine.layout.remove(item.key)
    }

    fun edit(spec: WidgetSpec) {
        state.editing = null
        state.withAgent(runtime, "Edit ${spec.name}") { editWidgetCommand(it, spec) }
    }

    fun editByVoice(spec: WidgetSpec) {
        state.editing = null
        runtime.editByVoice(spec)
    }

    val density = LocalDensity.current
    val ime = WindowInsets.ime
    @OptIn(ExperimentalLayoutApi::class)
    val imeTarget = WindowInsets.imeAnimationTarget
    @OptIn(ExperimentalLayoutApi::class)
    val imeSource = WindowInsets.imeAnimationSource
    val deckMeasureIme = remember(ime, imeSource, imeTarget, density) {
        derivedStateOf(structuralEqualityPolicy()) {
            deckMeasuredImeBottom(ime.getBottom(density), imeSource.getBottom(density), imeTarget.getBottom(density))
        }
    }
    val statusBar = WindowInsets.statusBars.union(WindowInsets.displayCutout)
    // Android: Back with the soft keyboard up only reaches the keyboard app, which closes itself. Hiding it again while a
    // back swipe still drives its animation leaves home taking no touches.
    LaunchedEffect(terminals) {
        snapshotFlow { ime.getBottom(density) > 0 }.collect { shown ->
            if (!shown && (terminals.keyboard?.wanted == true || terminals.field != null)) terminals.deactivate()
        }
    }
    LaunchedEffect(terminals) {
        snapshotFlow { imeTarget.getBottom(density) == 0 && (terminals.keyboard?.wanted == true || terminals.field != null) }
            .collect { terminals.keyboardLeaving = it }
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val extraKeys = terminals.active != null && extraKeysWanted()
    val side = homeSide()
    val focusManager = LocalFocusManager.current
    val turned = homeTurned()
    LaunchedEffect(pager, engine.loaded, turned, per, homePageNum, LauncherStyle.agentDeck) {
        if (!engine.loaded) return@LaunchedEffect
        snapshotFlow { runtime.agentHub.activeTab?.chat?.handoff }.collect { destination ->
            if (destination == null) return@collect
            if (LauncherStyle.agentDeck && !turned && per == 1) {
                if (state.folders.hasOpen) state.folders.closeImmediately()
                if (homePageNum !in currentSlots.getOrNull(pager.currentPage).orEmpty() || pager.currentPageOffsetFraction != 0f) {
                    showPage = homePageNum
                }
            } else {
                runtime.agentHub.activeTab?.chat?.handoff = null
            }
        }
    }
    val sideRoom = sideWidth(runtime)
    val barRoom = with(density) {
        if (deckActive || state.barHeight == 0) PromptBarHeight + HomeGap + EdgeGap else state.barHeight.toDp()
    }
    LaunchedEffect(extraKeys) { if (!extraKeys) terminals.extraKeys = null }
    Box(
        modifier
            .onGloballyPositioned { origin = it.positionInWindow() }
            .pointerInput(terminals) {
                awaitEachGesture { terminals.pressAt(origin + awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position) }
            },
    ) {
        AndroidView(
            factory = { KeyboardSink(it, runtime.keyboard).also { sink -> terminals.keyboard = sink } },
            onRelease = { if (terminals.keyboard === it) terminals.keyboard = null },
            modifier = Modifier.size(1.dp),
        )
    CompositionLocalProvider(LocalHomeTiles provides terminals) {
    Column(
        Modifier
            .fillMaxSize()
            .homeSwipe(runtime, state, enabled = !terminals.typing && state.editing == null && !terminals.locked && !state.overlayActive)
            .graphicsLayer {
                val overlay = overlayWorkspaceTransform(state.overlayProgress, size.width)
                translationX = overlay.translationX
                alpha = overlay.alpha
                if (terminals.active == null) {
                    translationY = 0f
                    return@graphicsLayer
                }
                val keys = if (extraKeys) terminals.extraKeysHeight.takeIf { it > 0f } ?: ExtraKeysHeight.toPx() else 0f
                translationY =
                    -terminals.liftFor(
                        imeHeight = ime.getBottom(density),
                        imeTarget = imeTarget.getBottom(density),
                        windowHeight = view.height,
                        margin = 8.dp.toPx() + keys,
                        top = statusBar.getTop(density) + EdgeGap.toPx(),
                        minHeight = 64.dp.toPx(),
                    )
            }
            .drawWithContent {
                // Reading the keyboard's inset would draw this again on each frame it slides.
                val keyboard = if (!terminals.typing || faceTyping) 0 else ime.getBottom(density)
                if (keyboard == 0) {
                    drawContent()
                } else {
                    val keys = if (extraKeys) terminals.extraKeysHeight.takeIf { it > 0f } ?: ExtraKeysHeight.toPx() else 0f
                    val lift = terminals.lift - origin.y
                    clipRect(
                        top = statusBar.getTop(density) + lift,
                        bottom = view.height - keyboard - keys - 8.dp.toPx() + lift,
                    ) { this@drawWithContent.drawContent() }
                }
            }
    ) {
        @OptIn(ExperimentalLayoutApi::class)
        val bars = (if (LauncherStyle.style[Style.STATUS_BAR_SHOWN]) WindowInsets.systemBarsIgnoringVisibility else WindowInsets.systemBars).union(WindowInsets.displayCutout)
        val direction = LocalLayoutDirection.current
        val keepClear =
            with(density) {
                GridPad(
                    left = bars.getLeft(density, direction) + if (side == HomeSide.Left) sideRoom.roundToPx() else 0,
                    top = bars.getTop(density),
                    right = bars.getRight(density, direction) + if (side == HomeSide.Right) sideRoom.roundToPx() else 0,
                    bottom = bars.getBottom(density) + if (side != null) 0 else barRoom.roundToPx(),
                )
            }
        LeftToRight {
        HomeGrid(
            pager = pager,
            keepClear = keepClear,
            slots = slots,
            full = ::full,
            itemsOn = engine::itemsOn,
            layout = engine.layout,
            arrange = arrange,
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // Compose's focus search passes over the recent apps going Down out of the tiles.
                    .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) state.stripEntry.requestFocus() } }
                    .then(
                        if (side == null) {
                            Modifier
                        } else {
                            Modifier.onKeyEvent { e ->
                                val direction =
                                    when (e.key) {
                                        Key.DirectionDown -> FocusDirection.Down
                                        Key.DirectionLeft -> FocusDirection.Left.takeIf { side == HomeSide.Left }
                                        Key.DirectionRight -> FocusDirection.Right.takeIf { side == HomeSide.Right }
                                        else -> null
                                    } ?: return@onKeyEvent false
                                e.type == KeyEventType.KeyDown && (focusManager.moveFocus(direction) || state.stripEntry.requestFocus())
                            }
                        },
                    )
                    .focusRequester(state.homeEntry)
                    .focusGroup(),
            selected = state.editing,
            locked = terminals.locked,
            onSelect = { state.editing = it },
            actions = { item ->
                val app = (item as? Shortcut)?.component?.let { runtime.androidApps.pinned(it, item.profile) }
                val (menu, offered) =
                    offeredShortcuts(item.key) {
                        app?.let { shortcutMenu(runtime, it, page = { item.page }, onOpen = { state.folders.dismiss() }) }
                    }
                if (offered != null) LauncherDirection { Column {
                    if (menu != null && offered.isNotEmpty()) {
                        MenuItems(emptyList(), { state.editing = null }, minWidth = 160.dp, itemPadding = 12.dp) {
                            ShortcutRows(offered, menu, { state.editing = null }, TextSize.Item, rule = false)
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    EditBar {
                        NativeWidgetAppAction(runtime, app) { selected ->
                            state.pickNativeWidgets(runtime, selected.component.packageName, runtime.nativeWidgets.profile(selected.profile))
                        }
                        if (item is NativeWidgetItem && runtime.nativeWidgets.catalog.find(item.record.provider, item.record.profile)?.reconfigurable == true) {
                            EditAction(stringResource(R.string.native_widget_configure)) {
                                state.editing = null
                                runtime.nativeWidgets.flow.reconfigure(item.key, screen, item.page)
                            }
                        }
                        val spec = if (item is WidgetItem) item.spec else (item as? Shortcut)?.owl?.let(engine.specs::app)
                        if (spec != null) EditAction(stringResource(R.string.home_edit)) { edit(spec) }
                        if (spec != null && (!dev.omalauncher.voice.VOICE_MODE_ENABLED || runtime.voice.canTalk)) VoiceEditAction { editByVoice(spec) }
                        if (spec != null && !engine.isAgentWidget(spec)) {
                            EditAction(stringResource(R.string.home_share)) {
                                state.editing = null
                                state.sharing = spec
                            }
                        }
                        EditAction(stringResource(R.string.home_remove), Palette.red) { remove(item) }
                    }
                } }
            },
            // Compose skips a function of its own when its tile didn't change; a lambda's body here would run for every tile.
            render = { item, placed, selected -> HomeTile(item, placed, selected, runtime, state, arrange, turned, linuxState) },
            room = if (LauncherStyle.recentApps && side == null) stripRoom(runtime, vertical = false) else 0.dp,
            turned = turned,
            side = side,
            per = per,
            deckPage = homePageNum.takeIf { LauncherStyle.agentDeck && !turned && per == 1 },
            deckMode = deckMode,
            imeBottomPx = { if (deckActive && !state.drawerShown && !terminals.typing) ime.getBottom(density) else 0 },
            measureImeBottomPx = { if (deckActive && !state.drawerShown && !terminals.typing) deckMeasureIme.value else 0 },
            promptBarPx = with(density) { barRoom.roundToPx() },
            currentPromptBarPx = { if (deckActive && side == null) state.barHeight else 0 },
            deckSlot = { deckMod, deckImeOverlap ->
                LauncherDirection {
                    AgentDeckView(
                        runtime = runtime,
                        hub = runtime.agentHub,
                        glance = runtime.glance,
                        mode = deckMode,
                        onModeChange = { deckMode = it },
                        onOpenAgents = { state.show(if (runtime.bootstrap.isInstalled && !runtime.linuxStopped) SettingsPage.Agents else SettingsPage.Linux) },
                        onOpenApps = { state.open() },
                        onSwipeDownShade = {
                            if (runtime.swipeDownTarget() is SwipeDownTarget.Notifications) {
                                runtime.expandNotificationShade()
                            }
                        },
                        modifier = deckMod,
                        imeOverlapPx = deckImeOverlap,
                    )
                }
            },
            onLongPressEmpty = { state.homeMenuOpen = true },
            invite = {
                val agent = runtime.agents.default?.name
                LauncherDirection {
                PageInvite(
                    stringResource(R.string.home_widget_invite_title),
                    agent?.let { stringResource(R.string.home_widget_invite_text, it) } ?: stringResource(R.string.home_widget_invite_text_no_agent),
                    agent,
                    onBrowse = { state.show(SettingsPage.Store) },
                ) {
                    if (linuxState == LinuxPhase.Installed) {
                        state.withAgent(runtime, "New widget") { newOwlCommand(it, OwlKind.Widget) }
                    } else {
                        state.show(SettingsPage.Linux)
                    }
                }
                }
            },
            onNoRoom = { item ->
                val turn = engine.placedOnPhone(item)
                val page = engine.moveToFreePage(item)
                if (turn) showPage = page
            },
            onMove = { item, page ->
                engine.moveToPage(item, page)
                showPage = page
            },
            onGroup = { app, target -> engine.shortcuts.group(app, target) },
            onGeometry = { if (ime.getBottom(density) == 0) runtime.nativeWidgets.captureGrid() },
            homeFolderBounds = state.homeFolderBounds,
            hiddenFolderKeys = { state.folders.hiddenKeys() },
            folderVisual = state.folders.visual,
            folderOpen = { state.folders.hasOpen },
            dockTargetAt = { position, item -> state.dockTargetFor(position, item) },
            onDockDrop = { app, source, folderKey -> state.dropIntoDock(app, source, folderKey) },
            onDockDropHomeCell = { source, app, page, drop ->
                takeFromDock(source, app, page)?.let { created ->
                    engine.layout.set(created.key, drop)
                    showPage = page
                }
            },
            onDockDropHomeGroup = { source, app, page, target ->
                takeFromDock(source, app, page)?.let { created ->
                    engine.shortcuts.group(created, target)
                    showPage = page
                }
            },
            onBridge = { state.gridBridge = it },
            folderLift = folderLift,
            overlayAvailable =
                state.overlayAvailable &&
                    !terminals.typing &&
                    !terminals.locked &&
                    state.editing == null &&
                    !state.drawerShown &&
                    !state.homeMenuOpen &&
                    state.pulled == null &&
                    state.nativeWidgetPicker == null &&
                    runtime.widgets.openScreen == null,
            overlayActive = state.overlayActive,
            onOverlayScrollStart = state.onOverlayScrollStart,
            onOverlayScroll = state.onOverlayScroll,
            onOverlayScrollEnd = state.onOverlayScrollEnd,
        )
        }
    }
    }

    // Over the pages, so a widget that covers the tile area can't cover the way out.
    if (terminals.locked) {
        LockCue(
            face = faceShowing,
            onUnlock = terminals::unlock,
        )
    }

    if (extraKeys) {
        ExtraKeys(
            runtime,
            Modifier
                .align(Alignment.BottomCenter)
                .imePadding()
                .onGloballyPositioned {
                    terminals.extraKeys = it.boundsInWindow()
                    terminals.extraKeysHeight = it.size.height.toFloat()
                },
        )
    }

    }
}


@Composable
private fun PageInvite(
    title: String,
    text: String,
    agent: String?,
    onBrowse: () -> Unit,
    onCreate: () -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 360.dp)
                .frame(1.dp, Palette.border, Palette.background.copy(alpha = 0.85f))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText(title, style = Mono.copy(color = Palette.accent))
            BasicText(text, style = Mono)
            Column(Modifier.offset(x = (-8).dp)) {
                BracketAction(createWithLabel(agent), Palette.accent, onClick = onCreate)
                BracketAction(stringResource(R.string.home_browse_store), Palette.accent, onClick = onBrowse)
            }
        }
    }
}

@Composable
internal fun createWithLabel(agent: String?): String =
    agent?.let { stringResource(R.string.home_create_with, it.lowercase()) } ?: stringResource(R.string.home_create_with_an_agent)

internal fun pagerPages(
    pages: List<Int>,
    lastEmpty: Boolean,
    emptyPageLeft: Boolean,
    emptyPageRight: Boolean,
    firstIsFace: Boolean = false,
): List<Int> {
    val needLeft = emptyPageLeft && (pages.first() > FACE_PAGE || firstIsFace)
    val withLeft = if (needLeft) listOf(minOf(pages.first(), FACE_PAGE + 1) - 1) + pages else pages
    return if (!emptyPageRight || lastEmpty) withLeft else withLeft + (withLeft.last() + 1)
}

internal fun homePageIn(
    pages: List<Int>,
    wanted: Int,
): Int = pages.firstOrNull { it >= wanted } ?: pages.last()

internal fun slotsOf(
    pages: List<Int>,
    per: Int,
    full: (Int) -> Boolean,
): List<List<Int>> {
    if (per == 1) return pages.map { listOf(it) }
    val slots = ArrayList<List<Int>>()
    var i = 0
    while (i < pages.size) {
        val page = pages[i]
        val next = pages.getOrNull(i + 1)
        slots +=
            when {
                full(page) -> listOf(page)
                page <= FACE_PAGE && (next == null || next > FACE_PAGE || full(next)) -> listOf(page)
                next == null -> listOf(page, page + 1)
                full(next) -> listOf(page)
                else -> listOf(page, next).also { i++ }
            }
        i++
    }
    return slots
}

internal fun barShift(
    full: List<Boolean>,
    position: Float,
): Float {
    val left = kotlin.math.floor(position).toInt()
    val f = position - left
    val leftFull = full.getOrElse(left) { false }
    val rightFull = full.getOrElse(left + 1) { leftFull }
    return when {
        !leftFull && !rightFull -> 0f
        !leftFull -> -f
        !rightFull -> 1f - f
        else -> 1f
    }
}

@Composable
private fun HomeTile(
    item: HomeItem,
    placed: Modifier,
    selected: Boolean,
    runtime: Runtime,
    state: LauncherState,
    arrange: Arrange,
    turned: Boolean,
    linuxState: LinuxPhase,
) {
    val engine = runtime.widgets
    val terminals = runtime.terminals
    val density = LocalDensity.current
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val open: () -> Unit =
        when (item) {
            is WidgetItem -> { -> engine.tap(item.spec) }
            is NativeWidgetItem -> { -> runtime.nativeWidgets.focus(item.record) }
            is Shortcut -> { ->
                runtime.open(item, anchorView = view)
            }
            is Folder -> { ->
                if (canOpenFolder(state)) {
                    val rest = state.homeFolderBounds[item.key] ?: state.gridBridge?.folderAnchor?.invoke(item.key)
                    if (
                        folderTapResultWithHaptic(state.folders, HomeFolderRef(item.key), rest, item, rest) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        } == FolderTapResult.Opened
                    ) {
                        state.editing = null
                    }
                }
            }
        }
    var keyed by remember(item.key) { mutableStateOf(false) }
    val inside = remember(item.key) { FocusRequester() }
    val keyOpen: () -> Unit = if (item is NativeWidgetItem || item is WidgetItem && item.spec.program?.onTap == null) { { inside.requestFocus() } } else open
    val tile = placed.passesKeys(state.homeEntry).keyActivated(keyOpen, { state.editing = item.key }, inside) { keyed = it.hasFocus }
    val highlighted = selected || keyed
    when (item) {
        is NativeWidgetItem -> NativeWidgetTile(item, runtime, state, selected, tile)
        is WidgetItem -> {
            val instance = engine.instance(item.spec)
            val typing = instance != null && terminals.typingIn(instance)
            WidgetTile(
                spec = item.spec,
                instance = engine.instance(item.spec),
                cells = (if (item.isFace) engine.layout.grid else engine.layout.cell(item.key)?.let { it.w to it.h })?.let { (w, h) -> if (turned) h to w else w to h },
                focused = highlighted || (typing && !item.isFace),
                keyboard = if (typing && item.isFace) terminals.cut else 0f,
                modifier =
                    if (typing && item.isFace) {
                        tile.onGloballyPositioned { terminals.tile = it.boundsInWindow().translate(0f, terminals.lift) }
                    } else if (typing) {
                        tile
                            .onGloballyPositioned { terminals.tile = it.boundsInWindow().translate(0f, terminals.lift) }
                            .padding(bottom = with(density) { terminals.cut.toDp() })
                    } else {
                        tile
                    },
                onTap = open,
                needs = engine.missing[item.spec.file.name].orEmpty(),
                install = engine.installs[item.spec.file.name],
                onInstall = { engine.installDependencies(item.spec) },
                waitsForLinux = if (engine.waitsForLinux(item.spec)) linuxState else null,
                onInstallLinux = { state.show(SettingsPage.Linux) },
                onFix = { log -> state.withAgent(runtime, "Fix ${item.spec.name}") { fixDependenciesCommand(it, item.spec, log) } },
            )
        }
        is Shortcut ->
            ShortcutTile(
                shortcut = item,
                label = runtime.shortcutLabel(item),
                icon = runtime.shortcutIcon(item, LauncherStyle.monochromeIcons),
                focused = highlighted,
                modifier = tile,
                onTap = open,
                onTapWithBounds = { bounds -> runtime.open(item, anchorView = view, sourceBounds = bounds) },
                paused = runtime.androidApps.paused(item.profile),
                clone = runtime.androidApps.cloned(item.profile),
                dot = runtime.hasDot(item),
                groupingTarget = arrange.grouping && arrange.swapWith == item.key,
            )
        is Folder -> {
            val mono = LauncherStyle.monochromeIcons
            val preview = remember(item.apps) { item.apps.take(4) }
            val icons = preview.map { runtime.shortcutIcon(it, mono) }
            val labels = remember(preview, runtime.androidApps.labels) { preview.map { runtime.shortcutLabel(it) } }
            FolderTile(
                folder = item,
                icons = icons,
                labels = labels,
                focused = highlighted,
                modifier = tile,
                onTap = open,
                dot = item.apps.any(runtime::hasDot),
                groupingTarget = arrange.grouping && arrange.swapWith == item.key,
                onTapWithScale = { pressScale ->
                    if (!canOpenFolder(state)) {
                        false
                    } else {
                        val rest = state.homeFolderBounds[item.key] ?: state.gridBridge?.folderAnchor?.invoke(item.key)
                        val visual = rest?.let { scaleRectAroundCenter(it, pressScale) }
                        val res =
                            folderTapResultWithHaptic(state.folders, HomeFolderRef(item.key), visual, item, rest) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        if (res == FolderTapResult.Opened) state.editing = null
                        res == FolderTapResult.Opened
                    }
                },
            )
        }
    }
}

enum class LinuxPhase {
    Checking,
    Installing,
    Installed,

    Stopped,

    Absent,
}

@Composable
fun linuxPhase(runtime: Runtime): LinuxPhase {
    val bootstrap = runtime.bootstrap
    val phases = remember(bootstrap) { bootstrap.state.phases() }
    val initial = remember(bootstrap) { linuxPhase(bootstrap.state.value) }
    return phases.collectAsState(initial).value.stopped(runtime.linuxStopped)
}

internal fun LinuxPhase.stopped(stopped: Boolean) = if (stopped && this == LinuxPhase.Installed) LinuxPhase.Stopped else this

internal fun Flow<LinuxState>.phases(): Flow<LinuxPhase> = map(::linuxPhase).distinctUntilChanged()

private fun linuxPhase(state: LinuxState) =
    when (state) {
        LinuxState.Checking -> LinuxPhase.Checking
        is LinuxState.Installing -> LinuxPhase.Installing
        LinuxState.Installed -> LinuxPhase.Installed
        LinuxState.NotInstalled, is LinuxState.Failed, LinuxState.Removing -> LinuxPhase.Absent
    }

internal fun shouldSendWallpaperOffset(
    offset: Float,
    lastSentOffset: Float,
    nowMs: Long,
    lastSentMs: Long,
    scrolling: Boolean,
): Boolean {
    if (lastSentOffset.isNaN()) return true
    val delta = kotlin.math.abs(offset - lastSentOffset)
    if (!scrolling) return delta >= 0.0005f
    return delta >= 0.002f && (nowMs - lastSentMs) >= 16L
}
