package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import dev.omalauncher.linux.ComputerLink
import dev.omalauncher.ui.settings.LinkComputerScreen
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.Runtime
import dev.omalauncher.overlay.overlayWorkspaceTransform
import dev.omalauncher.theme.DotFieldCanvas
import dev.omalauncher.theme.DotFieldController
import dev.ai.elements.ui.voice.SpeechOutputState
import dev.ai.elements.ui.voice.rememberSpeechOutputState
import dev.omalauncher.theme.LocalDotField
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.widgets.HomeStore
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.checkSecretsCommand
import dev.omalauncher.widgets.editWidgetCommand
import dev.omalauncher.widgets.publishWidgetCommand
import dev.omalauncher.widgets.reviewSharedWidgetCommand
import dev.omalauncher.widgets.render.Backdrop
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.widgets.render.LocalBackdrop
import dev.omalauncher.widgets.render.LocalHomeCovered
import dev.omalauncher.widgets.render.LocalInputFocus
import dev.omalauncher.widgets.render.LocalMenuOpened
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.NothingSurface
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.PanelGap
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.keysRoot
import dev.omalauncher.ui.settings.SetupScreen
import dev.omalauncher.ui.store.ShareWidgetScreen
import dev.omalauncher.ui.store.SharedWidgetScreen
import dev.omalauncher.ui.wallpaperCrop

internal val LocalDeckSpeech = staticCompositionLocalOf<SpeechOutputState?> { null }

@Composable
fun LauncherRoot(
    runtime: Runtime,
    state: LauncherState,
) {
    state.bindScope()
    val ready = runtime.launcherReady
    val surfaces = LocalNothingSurfaceColors.current
    val nothingGlass = LauncherStyle.isNothing && LauncherStyle.nothingSurface == NothingSurface.Glass
    // With our live wallpaper active the window is transparent and Android draws the wallpaper behind it.
    val nothingSmoked = LauncherStyle.isNothing && (nothingGlass || (LauncherStyle.dotFieldActive && !runtime.themes.liveWallpaperActive && runtime.themes.wallpaper == null))
    val showOwnBackground = !ready || (!runtime.themes.liveWallpaperActive && runtime.themes.wallpaper == null && !nothingSmoked)
    val rootBg = if (LauncherStyle.isNothing) surfaces.backdrop else Palette.background
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { state.drawerHeightPx = it.height.toFloat() }
            .then(if (showOwnBackground && rootBg.alpha > 0f) Modifier.background(rootBg) else Modifier)
            .keysRoot(),
    ) {
        if (ready) {
            val speech = if (LauncherStyle.agentDeck) rememberSpeechOutputState() else null
            androidx.compose.runtime.LaunchedEffect(runtime.speaker.speaking) {
                if (runtime.speaker.speaking) speech?.stop()
            }
            val motion = remember { PromptMotion() }
            CompositionLocalProvider(LocalDeckSpeech provides speech, LocalPromptMotion provides motion) {
                DesktopScreen(runtime, state)
                PromptFlightOverlay(motion)
            }
        } else {
            SetupScreen(runtime)
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun DesktopScreen(
    runtime: Runtime,
    state: LauncherState,
) {
    val context = LocalContext.current
    val dockState = rememberDockFoldersState(context.filesDir)
    val folderLift = state.folders.visual.maxLift
    val haptics = LocalHapticFeedback.current
    val latestDockFolders by rememberUpdatedState(dockState.visibleSlots)
    val dockDropSlopPx = with(LocalDensity.current) { 6.dp.toPx() }
    val openDockFolder: (DockFolder, Rect?, Rect?) -> Boolean = { folder, visualRect, restRect ->
        if (folder.apps.isEmpty()) {
            android.widget.Toast.makeText(context, R.string.goose_dock_hint, android.widget.Toast.LENGTH_LONG).show()
            state.open()
            true
        } else if (!canOpenFolder(state)) {
            false
        } else {
            folderTapResultWithHaptic(
                state.folders,
                DockFolderRef(folder.index, folder.key),
                visualRect,
                folder.toHomeFolder(),
                restRect,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } == FolderTapResult.Opened
        }
    }
    SideEffect {
        state.dockTargetFor = { pos, item ->
            if (!dockFolderAccepts(item)) {
                null
            } else {
                latestDockFolders.firstOrNull { f -> state.dockFolderBounds[f.key]?.inflate(dockDropSlopPx)?.contains(pos) == true }?.key
            }
        }
        state.dropIntoDock = { app, source, folderKey ->
            val component = app.component
            val targetFolder = latestDockFolders.firstOrNull { it.key == folderKey }
            if (component != null && targetFolder != null) {
                when (source) {
                    is CarrySource.Home -> {
                        val key = dockAppKey(component, app.profile)
                        if (dockState.addApp(targetFolder.index, key, app.label)) {
                            runtime.widgets.layout.remove(app.key)
                            runtime.widgets.shortcuts.remove(app.key)
                        }
                    }
                    is CarrySource.Dock -> {
                        if (dockState.transfer(source.folderIndex, targetFolder.index, DockApp(source.appKey, source.label))) {
                            shiftDockBoundsAfterRemoval(state.dockFolderBounds, source.folderIndex)
                            state.folders.remapDockAfterRemoval(source.folderIndex)
                        }
                    }
                }
            }
        }
        state.removeDockSource = { source ->
            val removal = dockState.removeAppByKey(source.folderIndex, source.appKey)
            if (removal == DockRemoval.Folder) {
                shiftDockBoundsAfterRemoval(state.dockFolderBounds, source.folderIndex)
                state.folders.remapDockAfterRemoval(source.folderIndex)
            }
            removal != DockRemoval.Failed
        }
    }
    BackHandler {
        when {
            state.overlayActive -> state.closeOverlay(true)
            state.shared != null -> state.shared = null
            state.sharing != null -> state.sharing = null
            runtime.widgets.openScreen != null -> runtime.widgets.openScreen = null
            state.pulled != null -> state.closePull()
            else -> state.close()
        }
    }

    val dotController = remember { DotFieldController() }
    val reduceMotion = LocalReduceMotion.current
    val returnScale = remember { Animatable(1f) }
    val returnAlpha = remember { Animatable(1f) }
    LaunchedEffect(state.homeReturnEpoch, reduceMotion) {
        if (state.homeReturnEpoch == 0) return@LaunchedEffect
        if (reduceMotion) {
            returnScale.snapTo(1f)
            returnAlpha.snapTo(1f)
        } else {
            returnScale.snapTo(MotionSpecs.HomeReturnStartScale)
            returnAlpha.snapTo(MotionSpecs.HomeReturnStartAlpha)
            launch { returnAlpha.animateTo(1f, MotionSpecs.HomeReturnSpring) }
            returnScale.animateTo(1f, MotionSpecs.HomeReturnSpring)
        }
    }
    val forceDotField = LauncherStyle.style[Style.WALLPAPER_PATTERN] == "dots"
    val showDotField = !runtime.themes.liveWallpaperActive && (forceDotField || (LauncherStyle.dotFieldActive && runtime.themes.wallpaper == null))
    if (showDotField) {
        val smokedGlass = LauncherStyle.isNothing && LauncherStyle.nothingSurface == NothingSurface.Glass && !runtime.themes.liveWallpaperActive && runtime.themes.wallpaper == null
        DotFieldCanvas({ state.wallpaperOffset }, dotController, Modifier.fillMaxSize(), translucent = smokedGlass)
    } else if (!runtime.themes.liveWallpaperActive) {
        runtime.themes.wallpaper?.let { bmp ->
            Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                val src = wallpaperCrop(bmp.width, bmp.height, size.width.toInt(), size.height.toInt(), state.wallpaperOffset)
                drawImage(
                    bmp,
                    srcOffset = IntOffset(src.left, src.top),
                    srcSize = IntSize(src.width(), src.height()),
                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
    }
    if (!state.faceShowing) SystemBarFrames()
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = overlayWorkspaceTransform(state.overlayProgress, size.width).scrimAlpha
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .background(Palette.background)
            .focusProperties { canFocus = false },
    )
    val covered = remember(state) { { state.homeCovered || runtime.widgets.openScreen != null } }
    val backdrop = remember(runtime, state) { Backdrop({ if (LauncherStyle.style[Style.WALLPAPER_PATTERN] == "dots") null else runtime.themes.background }, { state.wallpaperOffset }) }
    CompositionLocalProvider(LocalHomeCovered provides covered, LocalBackdrop provides backdrop, LocalDotField provides dotController) {
        HomeScreen(
            runtime,
            state,
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = returnScale.value
                    scaleX = s
                    scaleY = s
                    alpha = returnAlpha.value
                }
                .semantics { if (state.folders.hasOpen) hideFromAccessibility() },
            folderLift = folderLift,
        )
    }

    fun launch(hit: AppHit) {
        state.query = ""
        state.closeNow()
        hit.open(runtime)
    }

    var closingAfterPin by remember { mutableStateOf(false) }
    val pinScope = rememberCoroutineScope()
    val handlers =
        remember(runtime, state, context) {
            AppHandlers(
                launch = ::launch,
                pin = { hit ->
                    var existing: PinLocation? = null
                    when (hit) {
                        is AppHit.Linux -> runtime.widgets.shortcuts.addLinux(hit.app, state.currentPage)
                        is AppHit.Android -> {
                            val app = hit.app
                            existing = findPinLocation(
                                runtime.widgets.shortcuts.onGrid(),
                                dockState.folders,
                                "app:" + app.key,
                                dockAppKey(app.component, app.profile),
                            )
                            if (existing == null) runtime.widgets.shortcuts.addAndroid(app, state.currentPage)
                        }
                        is AppHit.Shortcut -> runtime.widgets.shortcuts.addAndroidShortcut(hit.shortcut, state.currentPage)
                        is AppHit.Owl -> runtime.widgets.shortcuts.addOwl(hit.spec, state.currentPage)
                    }
                    closingAfterPin = true
                    val closing = state.close()
                    existing?.let { location ->
                        pinScope.launch {
                            closing.join()
                            if (!closing.isCancelled) state.pageRequest = location
                        }
                    }
                },
                info = { app ->
                    state.closeNow()
                    runtime.androidApps.openInfo(app)
                },
                uninstall = { app -> runtime.androidApps.uninstall(app) },
                remove = { shortcut ->
                    runtime.androidApps.remove(shortcut)
                    runtime.widgets.shortcuts.removeAndroidShortcut(shortcut)
                },
                shortcuts = { app -> shortcutMenu(runtime, app, page = { state.currentPage }, onOpen = state::closeNow, onPinned = state::close) },
                edit = { spec ->
                    state.closeNow()
                    state.withAgent(runtime, "Edit ${spec.name}") { editWidgetCommand(it, spec) }
                },
                voice = { spec ->
                    state.closeNow()
                    runtime.editByVoice(spec)
                },
                share = { spec ->
                    state.closeNow()
                    state.sharing = spec
                },
                removeOwl = { spec -> runtime.widgets.removeWidget(spec) },
            )
        }

    LaunchedEffect(handlers) { runtime.widgets.appHandlers = handlers }

    NativeWidgetPicker(runtime, state)

    val drawer = runtime.widgets.drawerPanel()
    val useOneSearch = LauncherStyle.isNothing && LauncherStyle.style[Style.SWIPE_UP] == WidgetEngine.DRAWER
    DrawerEffects(runtime, state, drawer, useOneSearch)

    val locked = runtime.terminals.locked
    val side = homeSide()
    if (side != null) {
        SideRailLayer(runtime, state, handlers, backdrop, side, locked)
    } else {
        val ime = WindowInsets.ime
        val imeTarget = WindowInsets.imeAnimationTarget
        val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        if ((!runtime.terminals.typing || runtime.terminals.keyboardLeaving) && LauncherStyle.recentApps) {
            val dockBottomPad = PromptBarHeight + HomeGap + EdgeGap
            Box(
                Modifier
                    .fillMaxSize()
                    .safePadding()
                    .padding(bottom = dockBottomPad)
                    .graphicsLayer {
                        translationY = -(state.barHeight - dockBottomPad.roundToPx()).coerceAtLeast(0).toFloat()
                    },
                contentAlignment = Alignment.BottomCenter,
            ) {
                CompositionLocalProvider(LocalBackdrop provides backdrop) {
                    val stripMod =
                        Modifier
                            .semantics { if (state.folders.hasOpen) hideFromAccessibility() }
                            .graphicsLayer {
                                val overlay = overlayWorkspaceTransform(state.overlayProgress, size.width)
                                if (!state.drawerShown && !state.drawerDragging) translationX = state.barShift() * size.width + overlay.translationX
                                alpha = overlay.alpha
                                val lift = folderLift.floatValue.coerceIn(0f, 1f)
                                val s = 1f - 0.025f * lift
                                scaleX = s
                                scaleY = s
                            }
                            .leavesWith(state)
                            .homeSwipe(runtime, state, enabled = !locked && !state.overlayActive)
                            .lockedTaps(locked)
                            .focusRequester(state.stripEntry)
                            .focusGroup()
                    if (LauncherStyle.isNothing || dockState.folders.isNotEmpty()) {
                        PixelDockStrip(
                            runtime = runtime,
                            folders = dockState.visibleSlots,
                            onOpenFolder = openDockFolder,
                            hiddenFolderKeys = { state.folders.hiddenKeys() },
                            visualDriver = state.folders.visual,
                            bounds = state.dockFolderBounds,
                            dropTarget = { state.arrange.dockTarget },
                            pageCount = state.homePageCount,
                            pagePosition = state.homePagePosition,
                            modifier = stripMod,
                        )
                    } else {
                        RecentStrip(
                            runtime,
                            stripMod,
                            home = state.homeEntry,
                        )
                    }
                }
            }
        }
        DrawerScrim(runtime, state, drawer)
        Column(
            Modifier
                .fillMaxSize()
                .safePadding(),
        ) {
            DrawerPanelHost(
                runtime = runtime,
                state = state,
                handlers = handlers,
                drawer = drawer,
                useOneSearch = useOneSearch,
                dotController = dotController,
                imeTarget = imeTarget,
                bars = bars,
                modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds().stableDrawerSize(state),
            )
            if (!runtime.terminals.typing || runtime.terminals.keyboardLeaving) {
                Column(
                    Modifier
                        .semantics { if (state.folders.hasOpen) hideFromAccessibility() }
                        .graphicsLayer {
                        val overlay = overlayWorkspaceTransform(state.overlayProgress, size.width)
                        if (!state.drawerShown && !state.drawerDragging) translationX = state.barShift() * size.width + overlay.translationX
                        alpha = overlay.alpha
                        translationY = -(ime.getBottom(this) - bars.getBottom(this)).coerceAtLeast(0).toFloat()
                        val lift = folderLift.floatValue.coerceIn(0f, 1f)
                        val s = 1f - 0.025f * lift
                        scaleX = s
                        scaleY = s
                    },
                ) {
                    CompositionLocalProvider(LocalBackdrop provides backdrop) {
                        PromptBar(runtime, state, modifier = Modifier.homeSwipe(runtime, state, enabled = !locked && !state.overlayActive).lockedTaps(locked))
                    }
                }
            }
        }
    }

    FolderLayer(
        runtime = runtime,
        state = state,
        dockState = dockState,
        folderLift = folderLift,
    )
    HomeMenu(runtime, state)
    PulledPanel(runtime, state)
    ThemesOverlay(runtime, state)
    BackHandler(enabled = state.arrange.carry != null) { state.cancelCarry() }
    if (closingAfterPin) {
        val timeout = androidx.compose.ui.platform.LocalViewConfiguration.current.doubleTapTimeoutMillis
        LaunchedEffect(Unit) {
            delay(timeout)
            closingAfterPin = false
        }
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } })
    }
    FileErrors(listOf(StyleStore.FILE to runtime.style.errors, HomeStore.FILE to runtime.widgets.home.errors) + runtime.gestureProblems())
}

@Composable
private fun FileErrors(files: List<Pair<String, List<String>>>) {
    var hidden by remember { mutableStateOf(emptySet<String>()) }
    val shown = files.map { (name, errors) -> name to errors.filterNot { "$name: $it" in hidden } }.filter { it.second.isNotEmpty() }
    if (shown.isEmpty()) return
    val nothing = LauncherStyle.isNothing
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().safePadding().padding(PanelGap), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = ReadingWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(PanelGap)) {
            for ((name, errors) in shown) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .frame(
                            if (nothing) 1.dp else 2.dp,
                            if (nothing) scheme.error else Palette.red,
                            if (nothing) scheme.errorContainer else Palette.background,
                            radius = if (nothing) 22.dp else 12.dp,
                        ).clickable { hidden = hidden + errors.map { "$name: $it" } }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    BasicText(pluralStringResource(R.plurals.home_file_problems, errors.size, name, errors.size), style = Mono.copy(color = if (nothing) scheme.onErrorContainer else Palette.red))
                    for (line in errors.take(MAX_ERRORS)) BasicText(line, style = Mono.copy(color = if (nothing) scheme.onErrorContainer else Palette.foreground, fontSize = TextSize.Small))
                    val more = errors.size - MAX_ERRORS
                    BasicText(
                        if (more > 0) pluralStringResource(R.plurals.home_file_problems_more, more, more) else stringResource(R.string.home_file_problems_hide),
                        style = Mono.copy(color = if (nothing) scheme.onErrorContainer.copy(alpha = 0.72f) else Palette.muted, fontSize = TextSize.Small),
                    )
                }
            }
        }
    }
}

private const val MAX_ERRORS = 3

@Composable
private fun ThemesOverlay(
    runtime: Runtime,
    state: LauncherState,
) {
    runtime.widgets.screenInstance()?.let { (spec, inst) ->
        CompositionLocalProvider(LocalInputFocus provides true) {
            WidgetScreenPanel(spec, inst, onDismiss = { runtime.widgets.openScreen = null })
        }
    }
    state.shared?.let { link ->
        if (ComputerLink.Invite.isInvite(link)) {
            LinkComputerScreen(runtime, link, onDismiss = { state.shared = null })
            return@let
        }
        SharedWidgetScreen(
            runtime.widgets,
            link,
            state.currentPage,
            onReview = { path -> state.withAgent(runtime, "Review widget") { reviewSharedWidgetCommand(it, path) } },
            onDismiss = { state.shared = null },
        )
    }
    state.sharing?.let { spec ->
        ShareWidgetScreen(
            spec,
            // Only your own: a widget from the store or from someone else isn't yours to submit.
            onPublish =
                if (!runtime.widgets.isOwnWidget(spec)) {
                    null
                } else {
                    {
                        state.sharing = null
                        state.withAgent(runtime, "Publish ${spec.name}") { publishWidgetCommand(it, spec) }
                    }
                },
            onCheck = {
                state.sharing = null
                state.withAgent(runtime, "Check ${spec.name}") { checkSecretsCommand(it, spec) }
            },
            onDismiss = { state.sharing = null },
        )
    }
}

@Composable
private fun Modifier.safePadding() = windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))

@Composable
private fun SystemBarFrames() {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val status = WindowInsets.statusBars
    val nav = WindowInsets.navigationBars
    with(density) {
        val top = status.getTop(density).toDp()
        val bottom = nav.getBottom(density).toDp()
        // Three-button navigation stands at a side in a phone's landscape.
        val left = nav.getLeft(density, direction).toDp()
        val right = nav.getRight(density, direction).toDp()
        val status = Style.STATUS_BAR
        val navigation = Style.NAVIGATION_BAR
        Box(Modifier.fillMaxSize()) {
            fun Dp.band() = takeIf { it >= 8.dp }
            val across = Modifier.fillMaxWidth()
            top.band()?.let { Band(across.align(Alignment.TopCenter).height(it), status) { w -> Rect(0f, size.height - w, size.width, size.height) } }
            bottom.band()?.let { Band(across.align(Alignment.BottomCenter).height(it), navigation) { w -> Rect(0f, 0f, size.width, w) } }
            val between = Modifier.fillMaxSize().padding(top = top + EdgeGap, bottom = bottom + EdgeGap)
            left.band()?.let { Band(between.wrapContentWidth(AbsoluteAlignment.Left).width(it), navigation) { w -> Rect(size.width - w, 0f, size.width, size.height) } }
            right.band()?.let { Band(between.wrapContentWidth(AbsoluteAlignment.Right).width(it), navigation) { w -> Rect(0f, 0f, w, size.height) } }
        }
    }
}

@Composable
private fun Band(
    modifier: Modifier,
    bar: Style.Bar,
    line: DrawScope.(width: Float) -> Rect,
) {
    val fill = LauncherStyle.barFill(bar) ?: return
    val border = LauncherStyle.barLine(bar)
    val width = LauncherStyle.barLineWidth(bar)
    Box(
        modifier.background(fill).drawBehind {
            if (border == null || width == 0.dp) return@drawBehind
            val r = line(width.toPx())
            drawRect(border, r.topLeft, r.size)
        },
    )
}

private fun Modifier.drawerImeViewport(state: LauncherState, target: WindowInsets, bars: WindowInsets): Modifier =
    layout { measurable, constraints ->
        val bottom = if (state.drawerShown || state.drawerDragging) {
            val ime = state.drawerImeBottom.takeIf { it >= 0 } ?: target.getBottom(this)
            (ime - bars.getBottom(this)).coerceIn(0, constraints.maxHeight)
        } else 0
        val content = measurable.measure(constraints.offset(vertical = -bottom))
        layout(content.width, constraints.constrainHeight(content.height + bottom)) {
            content.place(0, 0)
        }
    }

private fun Modifier.leavesWith(state: LauncherState): Modifier =
    graphicsLayer {
        val out = dockLeave(state.drawerProgress)
        alpha = 1f - out
        translationY = out * size.height * 0.5f
        val s = 1f - 0.04f * out
        scaleX = s
        scaleY = s
    }

@Composable
private fun DrawerEffects(
    runtime: Runtime,
    state: LauncherState,
    drawer: String?,
    useOneSearch: Boolean,
) {
    val panelShown = state.drawerShown || state.drawerDragging
    val drawerOpen = state.drawerFullyOpen
    LaunchedEffect(panelShown) { if (!panelShown) state.query = "" }
    LaunchedEffect(drawerOpen) { if (drawerOpen) runtime.refreshApps() }
    val shownPanels by remember(state, drawer, useOneSearch) {
        derivedStateOf { setOfNotNull(drawer?.takeIf { !useOneSearch && state.drawerShown }, state.pulled?.takeIf { state.pull.value > 0f }) }
    }
    LaunchedEffect(shownPanels) { runtime.widgets.shownPanels = shownPanels }
    LaunchedEffect(state) {
        runtime.widgets.panelCloses.collect { name ->
            if (name == state.pulled) state.closePull() else if (name == runtime.widgets.drawerPanel()) state.close()
        }
    }
}

@Composable
private fun DrawerScrim(
    runtime: Runtime,
    state: LauncherState,
    drawer: String?,
) {
    val surfaces = LocalNothingSurfaceColors.current
    val opacity = drawer?.let { runtime.widgets.panelInstance(it)?.second?.panelOpacity() } ?: 0.97f
    val scrimBg = if (LauncherStyle.isNothing) surfaces.drawerBg else Palette.background.copy(alpha = opacity)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = state.drawerProgress
                // A full-screen offscreen buffer each frame of the slide was most of a slow tablet's GPU time.
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .background(scrimBg)
            .focusProperties { canFocus = false },
    )
    DrawerScrimInput(state)
}

@Composable
private fun DrawerScrimInput(state: LauncherState) {
    if (!state.drawerShown && !state.drawerDragging) return
    val fling = with(LocalDensity.current) { 420.dp.toPx() }
    Box(
        Modifier
            .fillMaxSize()
            .focusProperties { canFocus = false }
            .pointerInput(state, fling) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var lastY = down.position.y
                    var dragged = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        tracker.addPosition(change.uptimeMillis, change.position)
                        val dy = change.position.y - lastY
                        lastY = change.position.y
                        if (!dragged && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            dragged = true
                        }
                        if (dragged) state.dragDrawerBy(dy)
                    }
                    if (dragged) {
                        state.settleDrawer(tracker.calculateVelocity().y, fling)
                    } else {
                        state.close()
                    }
                }
            },
    )
}

@Composable
private fun DrawerPanelHost(
    runtime: Runtime,
    state: LauncherState,
    handlers: AppHandlers,
    drawer: String?,
    useOneSearch: Boolean,
    dotController: DotFieldController,
    imeTarget: WindowInsets,
    bars: WindowInsets,
    modifier: Modifier = Modifier,
) {
    val slide =
        remember(state) {
            Modifier.graphicsLayer {
                val progress = state.drawerProgress
                val visible = progress > 0.001f
                alpha = if (visible) (progress * 1.5f).coerceAtMost(1f) else 0f
                // ModulateAlpha took a Galaxy Tab A8's slide from 40 ms a frame to 21.
                compositingStrategy = CompositingStrategy.ModulateAlpha
                translationY = if (visible) (1f - progress) * state.drawerHeightPx else size.height
            }
        }
    val release = remember(state) { { state.promptRequest = PromptRequest.Release } }
    // Composing and measuring the drawer's list on each opening held a Galaxy Tab A8's first frame for 120-220 ms.
    var drawerKept by remember(drawer, useOneSearch) { mutableStateOf(false) }
    LaunchedEffect(state, drawer, useOneSearch) {
        snapshotFlow { state.drawerShown || state.drawerDragging }.collect { shown ->
            if (shown) drawerKept = true
        }
    }
    LaunchedEffect(useOneSearch, drawer, runtime.androidApps.listed) {
        if (runtime.androidApps.listed && (useOneSearch || drawer != null)) {
            delay(320L)
            drawerKept = true
        }
    }
    val hidden = remember(state) { { !state.drawerShown && !state.drawerDragging } }
    val panel = remember(state, imeTarget, bars, slide) { Modifier.drawerImeViewport(state, imeTarget, bars).then(slide) }
    val onAskDeck =
        remember(runtime, state, dotController) {
            { q: String ->
                val targetBin = runtime.agentHub.activeTab?.bin
                if (targetBin != null && runtime.agents.installed.any { it.bin == targetBin }) {
                    dotController.trigger(0.5f, 0.55f)
                    runtime.agentHub.sendPrompt(q, speakReplies = false, bin = targetBin)
                } else {
                    state.query = q
                    state.show(SettingsPage.Agents)
                }
                Unit
            }
        }
    Box(
        modifier
            .focusProperties { canFocus = state.drawerShown || state.drawerDragging },
    ) {
        if (useOneSearch && drawerKept) {
            OneSearchDrawer(
                runtime = runtime,
                state = state,
                handlers = handlers,
                hidden = hidden,
                onAskDeck = onAskDeck,
                modifier = panel,
            )
        } else if (drawerKept && drawer != null) {
            CompositionLocalProvider(LocalMenuOpened provides release) {
                UpPanel(runtime, state, drawer, hidden, panel)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun SideRailLayer(
    runtime: Runtime,
    state: LauncherState,
    handlers: AppHandlers,
    backdrop: Backdrop,
    side: HomeSide,
    locked: Boolean,
    drawer: String? = runtime.widgets.drawerPanel(),
    useOneSearch: Boolean = LauncherStyle.isNothing && LauncherStyle.style[Style.SWIPE_UP] == WidgetEngine.DRAWER,
    dotController: DotFieldController = LocalDotField.current ?: remember { DotFieldController() },
) {
    val panelShown = state.drawerShown || state.drawerDragging
    if (!panelShown) {
        if (!runtime.terminals.typing) {
            CompositionLocalProvider(LocalBackdrop provides backdrop) {
                LeftToRight {
                    SideRail(
                        runtime,
                        state,
                        handlers,
                        side,
                        Modifier
                            .fillMaxSize()
                            .semantics { if (state.folders.hasOpen) hideFromAccessibility() }
                            .graphicsLayer {
                                val overlay = overlayWorkspaceTransform(state.overlayProgress, size.width)
                                translationX = state.barShift() * size.width + overlay.translationX
                                alpha = overlay.alpha
                            }
                            .safePadding()
                            .lockedTaps(locked),
                    )
                }
            }
        }
    } else {
        val ime = WindowInsets.ime
        val imeTarget = WindowInsets.imeAnimationTarget
        val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        DrawerScrim(runtime, state, drawer)
        Column(
            Modifier
                .fillMaxSize()
                .safePadding()
                .wrapContentWidth()
                .widthIn(max = ReadingWidth),
        ) {
            DrawerPanelHost(
                runtime = runtime,
                state = state,
                handlers = handlers,
                drawer = drawer,
                useOneSearch = useOneSearch,
                dotController = dotController,
                imeTarget = imeTarget,
                bars = bars,
                modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds().stableDrawerSize(state),
            )
            if (!runtime.terminals.typing || runtime.terminals.keyboardLeaving) {
                Column(
                    Modifier
                        .semantics { if (state.folders.hasOpen) hideFromAccessibility() }
                        .graphicsLayer {
                            translationY = -(ime.getBottom(this) - bars.getBottom(this)).coerceAtLeast(0).toFloat()
                        },
                ) {
                    CompositionLocalProvider(LocalBackdrop provides backdrop) {
                        PromptBar(runtime, state, modifier = Modifier.homeSwipe(runtime, state, enabled = !locked).lockedTaps(locked))
                    }
                }
            }
        }
    }
}

private fun Modifier.stableDrawerSize(state: LauncherState): Modifier = layout { measurable, constraints ->
    val reserve = (PromptBarHeight + HomeGap + EdgeGap).roundToPx()
    val extra = if (state.agentDeckActive && !state.drawerShown && !state.drawerDragging) {
        (state.barHeight - reserve).coerceAtLeast(0)
    } else 0
    val height = constraints.maxHeight + extra
    val panel = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(panel.width, constraints.maxHeight) { panel.place(0, 0) }
}
