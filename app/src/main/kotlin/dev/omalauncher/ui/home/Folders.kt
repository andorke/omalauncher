package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.omalauncher.R
import dev.omalauncher.ui.Display
import dev.omalauncher.ui.ExpressiveIconShape
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.NothingTokens
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.folderPressGesture
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val LocalFolderLabelAlpha = compositionLocalOf<() -> Float> { { 1f } }

internal val LocalFolderIconBadgeAlpha = compositionLocalOf<() -> Float> { { 1f } }

internal val LocalFolderBadgeBounds = compositionLocalOf<MutableMap<String, Rect>?> { null }

internal val LocalFolderVisualDriver = compositionLocalOf<FolderVisualDriver?> { null }

internal val LocalFolderLiftPivot = compositionLocalOf<() -> Offset?> { { null } }

internal val LocalHiddenFolderKeys = compositionLocalOf<() -> Set<String>> { { emptySet() } }

internal enum class FolderPhase { Opening, Open, Closing }

private val FOLDER_SLOT_SPRING = spring<IntOffset>(dampingRatio = 0.92f, stiffness = 500f)
private val FOLDER_DOT_SPRING = spring<Dp>(dampingRatio = 0.78f, stiffness = 520f)

internal class FolderPagerHandle(
    val currentPage: () -> Int,
    val scrollToPage: (Int) -> Unit,
)

private data class MorphRoundRectShape(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val topRadius: Float,
    val bottomRadius: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val w = (right - left).coerceAtLeast(1f)
        val h = (bottom - top).coerceAtLeast(1f)
        val maxR = minOf(w, h) * 0.5f
        val tr = topRadius.coerceIn(0f, maxR)
        val br = bottomRadius.coerceIn(0f, maxR)
        val topCorner = CornerRadius(tr, tr)
        val bottomCorner = CornerRadius(br, br)
        return Outline.Rounded(
            RoundRect(
                left = left,
                top = top,
                right = left + w,
                bottom = top + h,
                topLeftCornerRadius = topCorner,
                topRightCornerRadius = topCorner,
                bottomRightCornerRadius = bottomCorner,
                bottomLeftCornerRadius = bottomCorner,
            ),
        )
    }
}

private fun lerpFloat(
    start: Float,
    stop: Float,
    fraction: Float,
): Float = start + (stop - start) * fraction

@Composable
fun FolderTile(
    folder: Folder,
    icons: List<ImageBitmap?>,
    labels: List<String>,
    focused: Boolean,
    modifier: Modifier,
    onTap: () -> Unit,
    dot: Boolean = false,
    groupingTarget: Boolean = false,
    onTapWithScale: ((Float) -> Boolean)? = null,
) {
    val spoken = folder.name?.let { stringResource(R.string.home_folder_named, it) } ?: stringResource(R.string.home_folder)
    val badgeBounds = LocalFolderBadgeBounds.current
    val visualDriver = LocalFolderVisualDriver.current
    val liftPivot = LocalFolderLiftPivot.current
    val hiddenFolderKeys = LocalHiddenFolderKeys.current
    val pressScale = remember(folder.key) { Animatable(1f) }
    val hoverScale =
        animateFloatAsState(
            targetValue = if (groupingTarget) 1.16f else 1f,
            animationSpec = MotionSpecs.FolderHoverSpring,
            label = "folderTileHover",
        )
    val badgeAlphaProvider =
        remember(visualDriver, folder.key) {
            { folderGridLabelAlpha(visualDriver?.progressOf(folder.key) ?: 0f) }
        }
    BoxWithConstraints(
        modifier
            .tileFrame(focused && !groupingTarget)
            .clearAndSetSemantics { contentDescription = spoken }
            .folderPressGesture(pressScale) { captured ->
                if (onTapWithScale != null) {
                    onTapWithScale(captured)
                } else {
                    onTap()
                    false
                }
            }
            .padding(TILE_CONTENT_PAD),
    ) {
        val density = LocalDensity.current
        val showLabel = showsLabel()
        val badge = tileIconSize(showLabel, full = true)
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TILE_ICON_LABEL_SPACING, Alignment.CenterVertically),
        ) {
            val medallion = LauncherStyle.isNothing && LauncherStyle.bareAppIcons
            val previewCount = labels.size.coerceAtMost(4)
            val grid = @Composable {
                when {
                    medallion && previewCount <= 1 -> {
                        val single = badge * FOLDER_PREVIEW_SINGLE_FRACTION
                        Box(Modifier.size(single), contentAlignment = Alignment.Center) {
                            labels.getOrNull(0)?.let { AppGlyph(it, icons.getOrNull(0), single) }
                        }
                    }
                    medallion && previewCount == 2 -> {
                        val pair = badge * FOLDER_PREVIEW_PAIR_FRACTION
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(badge * FOLDER_PREVIEW_PAIR_GAP_FRACTION),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (i in 0 until 2) {
                                Box(Modifier.size(pair), contentAlignment = Alignment.Center) {
                                    labels.getOrNull(i)?.let { AppGlyph(it, icons.getOrNull(i), pair) }
                                }
                            }
                        }
                    }
                    medallion && previewCount == 3 -> {
                        val tri = badge * FOLDER_PREVIEW_TRI_FRACTION
                        val gap = badge * FOLDER_PREVIEW_TRI_GAP_FRACTION
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            Box(Modifier.size(tri), contentAlignment = Alignment.Center) {
                                labels.getOrNull(0)?.let { AppGlyph(it, icons.getOrNull(0), tri) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                for (i in 1 until 3) {
                                    Box(Modifier.size(tri), contentAlignment = Alignment.Center) {
                                        labels.getOrNull(i)?.let { AppGlyph(it, icons.getOrNull(i), tri) }
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val inner = if (medallion) badge * FOLDER_PREVIEW_MEDALLION_GRID_INNER else badge
                        val gap = inner * FOLDER_PREVIEW_GRID_GAP_FRACTION
                        val mini = (inner - gap) / 2f
                        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                            for (row in 0 until 2) {
                                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                    for (col in 0 until 2) {
                                        val i = row * 2 + col
                                        Box(Modifier.size(mini), contentAlignment = Alignment.Center) {
                                            labels.getOrNull(i)?.let { AppGlyph(it, icons.getOrNull(i), mini) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Box(
                Modifier
                    .size(badge)
                    .onGloballyPositioned { coords ->
                        val raw = coords.boundsInRoot()
                        val lift = visualDriver?.maxLift?.floatValue?.coerceIn(0f, 1f) ?: 0f
                        val pivot = liftPivot()
                        val rest =
                            if (lift > 0.001f && pivot != null) {
                                unscaleRectAroundCenter(raw, pivot, 1f - 0.025f * lift)
                            } else {
                                raw
                            }
                        if (lift <= 0.001f || badgeBounds?.containsKey(folder.key) != true) {
                            badgeBounds?.set(folder.key, rest)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val hidden =
                                if (visualDriver != null) {
                                    visualDriver.isBadgeHidden(folder.key)
                                } else {
                                    folder.key in hiddenFolderKeys()
                                }
                            alpha = if (hidden) 0f else 1f
                            val s = pressScale.value * hoverScale.value
                            scaleX = s
                            scaleY = s
                        }
                        .notificationDot(dot, badgeAlphaProvider),
                    contentAlignment = Alignment.Center,
                ) {
                    if (medallion) IconBadge(badge) { grid() } else grid()
                }
            }
            if (showLabel) {
                Box(
                    Modifier.height(with(density) { tileLabelHeightPx(density).toDp() }),
                    contentAlignment = Alignment.Center,
                ) {
                    TileLabel(folder.name.orEmpty(), badgeAlphaProvider)
                }
            }
        }
    }
}

@Composable
internal fun AppGlyph(
    label: String,
    icon: ImageBitmap?,
    size: Dp,
) {
    val tint = LauncherStyle.iconTint
    if (icon != null) {
        val glyphModifier =
            if (LauncherStyle.isNothing) {
                val mask = LauncherStyle.iconShape.toShape(size)
                Modifier.size(size).padding(1.dp).clip(mask)
            } else {
                Modifier.size(size)
            }
        Image(icon, label, glyphModifier, colorFilter = if (LauncherStyle.monochromeIcons) ColorFilter.tint(tint) else null)
    } else {
        val initialsFont = if (LauncherStyle.isNothing) LauncherStyle.displayFont else LauncherStyle.bodyFont
        BasicText(initials(label), style = Mono.copy(fontFamily = initialsFont, color = tint, fontSize = (size.value * 0.45f).sp))
    }
}

@Composable
internal fun FolderPanel(
    folder: Folder,
    geometry: FolderGeometry,
    render: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    previewGhost: @Composable (HomeItem, Modifier) -> Unit = { item, mod -> render(item, mod, false) },
    carried: String? = null,
    selected: String? = null,
    actions: @Composable (HomeItem) -> Unit = {},
    onBar: (IntRect?) -> Unit = {},
    naming: Boolean = false,
    onStartNaming: (() -> Unit)? = null,
    onName: (String) -> Unit = {},
    onNamed: () -> Unit = {},
    openStartRect: Rect? = null,
    closeTargetRect: Rect? = null,
    closing: Boolean = false,
    isDock: Boolean = false,
    initialIndex: Int = 0,
    safeTop: Int = 0,
    backProgressProvider: () -> Float = { 0f },
    backEdgeLeftProvider: () -> Boolean = { true },
    onPagerHandle: (FolderPagerHandle?) -> Unit = {},
    onRendered: () -> Unit = {},
    onProgress: (Float) -> Unit = {},
    onClosed: () -> Unit = {},
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val ime = WindowInsets.ime
    val p = geometry.panel
    val progress = remember { Animatable(0f) }
    val onProgressNow by rememberUpdatedState(onProgress)
    val onClosedNow by rememberUpdatedState(onClosed)
    val onRenderedNow by rememberUpdatedState(onRendered)
    val renderedOnce = remember { booleanArrayOf(false) }

    SideEffect {
        if (!renderedOnce[0]) {
            renderedOnce[0] = true
            onRenderedNow()
        }
    }

    LaunchedEffect(closing) {
        if (!closing) {
            progress.animateTo(1f, MotionSpecs.FolderOpenSpring) {
                onProgressNow(value.coerceIn(0f, 1f))
            }
            onProgressNow(1f)
        } else {
            progress.animateTo(0f, MotionSpecs.FolderCloseSpring) {
                onProgressNow(value.coerceIn(0f, 1f))
            }
            onProgressNow(0f)
            onClosedNow()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onPagerHandle(null)
            onProgressNow(0f)
        }
    }

    BackHandler(enabled = naming) { onNamed() }

    val pageCount = geometry.pageCount.coerceAtLeast(1)
    val pagerState = rememberPagerState(initialPage = (initialIndex / geometry.perPage).coerceIn(0, pageCount - 1)) { pageCount }
    LaunchedEffect(pageCount) {
        if (pagerState.currentPage >= pageCount) {
            pagerState.scrollToPage((pageCount - 1).coerceAtLeast(0))
        }
    }
    DisposableEffect(pagerState, scope) {
        onPagerHandle(
            FolderPagerHandle(
                currentPage = { pagerState.currentPage },
                scrollToPage = { target ->
                    val clamped = target.coerceIn(0, (pagerState.pageCount - 1).coerceAtLeast(0))
                    if (clamped != pagerState.currentPage && !pagerState.isScrollInProgress) {
                        scope.launch { pagerState.animateScrollToPage(clamped) }
                    }
                },
            ),
        )
        onDispose { onPagerHandle(null) }
    }

    val nothing = LauncherStyle.isNothing
    val bareIcons = LauncherStyle.bareAppIcons
    val mono = LauncherStyle.monochromeIcons
    val medallion = isDock || (nothing && bareIcons)
    val scheme = MaterialTheme.colorScheme
    val surfaces = LocalNothingSurfaceColors.current
    val borderW = if (nothing) 1.dp else 2.dp
    val panelFill = if (nothing) surfaces.folderFill else Palette.background
    val panelBorder = if (nothing) surfaces.borderStrong else Palette.accent
    val badgeFill =
        when {
            medallion -> if (nothing) surfaces.cardFill else Palette.surface
            bareIcons -> panelFill.copy(alpha = 0f)
            else -> Palette.surface
        }
    val badgeBorder =
        when {
            medallion -> if (nothing) surfaces.border else Palette.accent
            bareIcons -> panelBorder.copy(alpha = 0f)
            else -> Palette.border
        }
    val panelRadPx = with(density) { (if (nothing) NothingTokens.CardRadius else 20.dp).toPx() }
    val shadowMaxPx = with(density) { (if (nothing) 18.dp else 14.dp).toPx() }
    val defaultBadgePx = with(density) { DOCK_FOLDER_BADGE_SIZE.toPx() }

    val animLeft = animateFloatAsState(p.left.toFloat(), MotionSpecs.FolderResizeSpring, label = "fpL")
    val animTop = animateFloatAsState(p.top.toFloat(), MotionSpecs.FolderResizeSpring, label = "fpT")
    val animRight = animateFloatAsState(p.right.toFloat(), MotionSpecs.FolderResizeSpring, label = "fpR")
    val animBottom = animateFloatAsState(p.bottom.toFloat(), MotionSpecs.FolderResizeSpring, label = "fpB")

    val fallbackRect =
        Rect(
            p.left + p.width * 0.5f - defaultBadgePx * 0.5f,
            p.top + p.height * 0.5f - defaultBadgePx * 0.5f,
            p.left + p.width * 0.5f + defaultBadgePx * 0.5f,
            p.top + p.height * 0.5f + defaultBadgePx * 0.5f,
        )
    val openRect = openStartRect ?: closeTargetRect ?: fallbackRect
    val closeRect = closeTargetRect ?: openStartRect ?: fallbackRect
    val activeAnchor = if (closing) closeRect else openRect
    val minAnchorDim = minOf(activeAnchor.width, activeAnchor.height).coerceAtLeast(1f)
    val startTopRadPx =
        when {
            medallion && nothing && LauncherStyle.iconShape == ExpressiveIconShape.Arch -> minAnchorDim * 0.50f
            medallion && nothing -> minAnchorDim * LauncherStyle.iconShape.startRadiusFraction()
            medallion -> minAnchorDim * 0.50f
            else -> with(density) { 12.dp.toPx() }.coerceAtMost(minAnchorDim * 0.5f)
        }
    val startBotRadPx =
        when {
            medallion && nothing && LauncherStyle.iconShape == ExpressiveIconShape.Arch -> minAnchorDim * 0.18f
            else -> startTopRadPx
        }

    val clearancePx = with(density) { 16.dp.toPx() }.roundToInt()
    val topMarginPx = with(density) { FOLDER_PANEL_MARGIN.toPx() }.roundToInt()
    val maxBackShiftPx = with(density) { 14.dp.toPx() }

    val closingNow by rememberUpdatedState(closing)
    val labelAlphaProvider = remember(progress) { { folderLabelAlpha(progress.value, closingNow) } }
    val iconBadgeAlphaProvider = remember(progress) { { folderIconBadgeAlpha(progress.value, closingNow) } }

    val panelTitle = folder.name?.let { stringResource(R.string.home_folder_named, it) } ?: stringResource(R.string.home_folder)
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(4f)
            .semantics {
                isTraversalGroup = true
                paneTitle = panelTitle
            }
            .holdsKeys(),
    ) {
        CompositionLocalProvider(
            LocalFolderLabelAlpha provides labelAlphaProvider,
            LocalFolderIconBadgeAlpha provides iconBadgeAlphaProvider,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val raw = progress.value.coerceAtLeast(0f)
                        val c = raw.coerceIn(0f, 1f)
                        val pl = animLeft.value
                        val pt = animTop.value
                        val pr = animRight.value
                        val pb = animBottom.value
                        val l = lerpFloat(activeAnchor.left, pl, raw)
                        val t = lerpFloat(activeAnchor.top, pt, raw)
                        val r = lerpFloat(activeAnchor.right, pr, raw)
                        val b = lerpFloat(activeAnchor.bottom, pb, raw)
                        val tr = lerpFloat(startTopRadPx, panelRadPx, c)
                        val br = lerpFloat(startBotRadPx, panelRadPx, c)
                        val imeLift =
                            computeFolderImeLift(
                                panelTop = pt.roundToInt(),
                                panelBottom = pb.roundToInt(),
                                screenHeight = size.height.roundToInt(),
                                imeBottomPx = ime.getBottom(density),
                                safeTop = safeTop,
                                clearancePx = clearancePx,
                                topMarginPx = topMarginPx,
                            )
                        val back = computeFolderPredictiveBackTransform(backProgressProvider(), backEdgeLeftProvider(), maxBackShiftPx)
                        translationX = back.translationX
                        translationY = imeLift
                        scaleX = back.scale
                        scaleY = back.scale
                        transformOrigin =
                            TransformOrigin(
                                (((pl + pr) * 0.5f) / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f),
                                (((pt + pb) * 0.5f) / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f),
                            )
                        shape = MorphRoundRectShape(l, t, r, b, tr, br)
                        clip = true
                        shadowElevation = shadowMaxPx * c
                    }
                    .drawBehind {
                        val raw = progress.value.coerceAtLeast(0f)
                        val c = raw.coerceIn(0f, 1f)
                        val l = lerpFloat(activeAnchor.left, animLeft.value, raw)
                        val t = lerpFloat(activeAnchor.top, animTop.value, raw)
                        val r = lerpFloat(activeAnchor.right, animRight.value, raw)
                        val b = lerpFloat(activeAnchor.bottom, animBottom.value, raw)
                        val w = (r - l).coerceAtLeast(1f)
                        val h = (b - t).coerceAtLeast(1f)
                        val rad = lerpFloat(startTopRadPx, panelRadPx, c).coerceAtMost(minOf(w, h) * 0.5f)
                        drawRoundRect(
                            color = lerp(badgeFill, panelFill, c),
                            topLeft = Offset(l, t),
                            size = Size(w, h),
                            cornerRadius = CornerRadius(rad, rad),
                        )
                    }
                    .drawWithContent {
                        drawContent()
                        val raw = progress.value.coerceAtLeast(0f)
                        val c = raw.coerceIn(0f, 1f)
                        val stroke = borderW.toPx()
                        if (stroke > 0f) {
                            val l = lerpFloat(activeAnchor.left, animLeft.value, raw)
                            val t = lerpFloat(activeAnchor.top, animTop.value, raw)
                            val r = lerpFloat(activeAnchor.right, animRight.value, raw)
                            val b = lerpFloat(activeAnchor.bottom, animBottom.value, raw)
                            val w = (r - l).coerceAtLeast(1f)
                            val h = (b - t).coerceAtLeast(1f)
                            val maxR = minOf(w, h) * 0.5f
                            val tr = lerpFloat(startTopRadPx, panelRadPx, c).coerceIn(0f, maxR)
                            val br = lerpFloat(startBotRadPx, panelRadPx, c).coerceIn(0f, maxR)
                            val half = stroke * 0.5f
                            val borderColor = lerp(badgeBorder, panelBorder, c)
                            if (borderColor.alpha > 0.005f) {
                                if (kotlin.math.abs(tr - br) < 0.5f) {
                                    drawRoundRect(
                                        color = borderColor,
                                        topLeft = Offset(l + half, t + half),
                                        size = Size((w - stroke).coerceAtLeast(1f), (h - stroke).coerceAtLeast(1f)),
                                        cornerRadius = CornerRadius((tr - half).coerceAtLeast(0f), (tr - half).coerceAtLeast(0f)),
                                        style = Stroke(stroke),
                                    )
                                } else {
                                    val tc = CornerRadius((tr - half).coerceAtLeast(0f))
                                    val bc = CornerRadius((br - half).coerceAtLeast(0f))
                                    drawOutline(
                                        outline =
                                            Outline.Rounded(
                                                RoundRect(
                                                    left = l + half,
                                                    top = t + half,
                                                    right = l + w - half,
                                                    bottom = t + h - half,
                                                    topLeftCornerRadius = tc,
                                                    topRightCornerRadius = tc,
                                                    bottomRightCornerRadius = bc,
                                                    bottomLeftCornerRadius = bc,
                                                ),
                                            ),
                                        color = borderColor,
                                        style = Stroke(stroke),
                                    )
                                }
                            }
                        }
                    },
            ) {
                val previewCount = folder.apps.size.coerceAtMost(4)
                val monochromeBadge = bareIcons && mono
                val panelCenterX = p.left + p.width * 0.5f
                val panelCenterY = p.top + p.height * 0.5f

                if (pageCount == 1) {
                    folder.apps.forEachIndexed { i, app ->
                        if (app.key == carried) return@forEachIndexed
                        val r = geometry.app(i)
                        key(app.key) {
                            val targetOffset = IntOffset(r.left, r.top)
                            val at = animateIntOffsetAsState(targetOffset, FOLDER_SLOT_SPRING, label = "folderItemSlot")
                            val previewSlot = if (i < 4) folderPreviewSlotRect(activeAnchor, i, previewCount, medallion = medallion) else null
                            val openIcon = remember(r, density, bareIcons, monochromeBadge) { shortcutIconRectInCell(r, density, bareIcons, monochromeBadge) }
                            render(
                                app,
                                Modifier
                                    .offset { at.value }
                                    .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                                    .graphicsLayer {
                                        if (previewSlot != null) {
                                            val tr = folderPreviewItemTransform(previewSlot, openIcon, r, progress.value)
                                            scaleX = tr.scale
                                            scaleY = tr.scale
                                            translationX = tr.translationX
                                            translationY = tr.translationY
                                            alpha = 1f
                                        } else {
                                            val rv = folderSecondaryItemAlpha(progress.value, closing)
                                            val s = lerpFloat(0.80f, 1f, rv)
                                            scaleX = s
                                            scaleY = s
                                            translationX = lerpFloat((panelCenterX - (r.left + r.width * 0.5f)) * 0.16f, 0f, rv)
                                            translationY = lerpFloat((panelCenterY - (r.top + r.height * 0.5f)) * 0.16f, 0f, rv)
                                            alpha = rv
                                        }
                                    },
                                app.key == selected && !closing,
                            )
                        }
                    }
                } else {
                    val gb = geometry.gridBounds
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = !closing && !naming && carried == null,
                        modifier =
                            Modifier
                                .offset { IntOffset(gb.left, gb.top) }
                                .size(with(density) { gb.width.toDp() }, with(density) { gb.height.toDp() })
                                .graphicsLayer {
                                    alpha =
                                        if (closing && pagerState.currentPage > 0) {
                                            folderNonZeroPageAlpha(progress.value, closing = true)
                                        } else {
                                            1f
                                        }
                                },
                    ) { page ->
                        val startIdx = page * geometry.perPage
                        val endIdx = (startIdx + geometry.perPage).coerceAtMost(folder.apps.size)
                        Box(Modifier.fillMaxSize()) {
                            for (i in startIdx until endIdx) {
                                val app = folder.apps[i]
                                if (app.key == carried) continue
                                val localSlot = i - startIdx
                                val rLocal = geometry.appLocalInPage(localSlot)
                                val rAbs = geometry.appInPage(localSlot)
                                key(app.key) {
                                    val targetOffset = IntOffset(rLocal.left, rLocal.top)
                                    val at = animateIntOffsetAsState(targetOffset, FOLDER_SLOT_SPRING, label = "folderPagedItem")
                                    render(
                                        app,
                                        Modifier
                                            .offset { at.value }
                                            .size(with(density) { rLocal.width.toDp() }, with(density) { rLocal.height.toDp() })
                                            .graphicsLayer {
                                                if (page == 0 && i < 4) {
                                                    val inFlight = closing || progress.value < 0.998f
                                                    alpha = if (inFlight) 0f else 1f
                                                } else if (page == 0) {
                                                    val rv = folderSecondaryItemAlpha(progress.value, closing)
                                                    val s = lerpFloat(0.80f, 1f, rv)
                                                    scaleX = s
                                                    scaleY = s
                                                    translationX = lerpFloat((panelCenterX - (rAbs.left + rAbs.width * 0.5f)) * 0.16f, 0f, rv)
                                                    translationY = lerpFloat((panelCenterY - (rAbs.top + rAbs.height * 0.5f)) * 0.16f, 0f, rv)
                                                    alpha = rv
                                                } else {
                                                    alpha = 1f
                                                }
                                            },
                                        app.key == selected && !closing,
                                    )
                                }
                            }
                        }
                    }

                    val previewItems = remember(folder.apps) { folder.apps.take(4) }
                    previewItems.forEachIndexed { i, app ->
                        if (app.key == carried) return@forEachIndexed
                        val rAbs = geometry.appInPage(i)
                        val previewSlot = folderPreviewSlotRect(activeAnchor, i, previewCount, medallion = medallion)
                        val openIcon = remember(rAbs, density, bareIcons, monochromeBadge) { shortcutIconRectInCell(rAbs, density, bareIcons, monochromeBadge) }
                        key("flight:${app.key}") {
                            previewGhost(
                                app,
                                Modifier
                                    .offset { IntOffset(rAbs.left, rAbs.top) }
                                    .size(with(density) { rAbs.width.toDp() }, with(density) { rAbs.height.toDp() })
                                    .graphicsLayer {
                                        val onZero = pagerState.currentPage == 0
                                        val inFlight = closing || progress.value < 0.998f
                                        if (!inFlight) {
                                            alpha = 0f
                                        } else {
                                            val tr = folderPreviewItemTransform(previewSlot, openIcon, rAbs, progress.value)
                                            scaleX = tr.scale
                                            scaleY = tr.scale
                                            translationX = tr.translationX
                                            translationY = tr.translationY
                                            alpha =
                                                if (onZero) {
                                                    1f
                                                } else {
                                                    1f - folderNonZeroPageAlpha(progress.value, closing = true)
                                                }
                                        }
                                    },
                            )
                        }
                    }

                    val ind = geometry.indicator
                    val pageLabel = stringResource(R.string.home_folder_page, pagerState.currentPage + 1, pageCount)
                    Row(
                        Modifier
                            .offset { IntOffset(ind.left, ind.top) }
                            .size(with(density) { ind.width.toDp() }, with(density) { ind.height.toDp() })
                            .graphicsLayer {
                                alpha = folderFooterAlpha(progress.value, closing)
                            }
                            .semantics(mergeDescendants = true) { contentDescription = pageLabel },
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (pageIndex in 0 until pageCount) {
                            val activeDot = pageIndex == pagerState.currentPage
                            val dotW = animateDpAsState(if (activeDot) 14.dp else 6.dp, FOLDER_DOT_SPRING, label = "folderDotW")
                            val dotColor =
                                if (activeDot) {
                                    if (nothing) scheme.primary else Palette.accent
                                } else {
                                    if (nothing) scheme.onSurfaceVariant.copy(alpha = 0.32f) else Palette.muted.copy(alpha = 0.45f)
                                }
                            Box(
                                Modifier
                                    .width(dotW.value)
                                    .height(6.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                                    .clickable {
                                        if (!closing && pageIndex != pagerState.currentPage) {
                                            scope.launch { pagerState.animateScrollToPage(pageIndex) }
                                        }
                                    },
                            )
                        }
                    }
                }

                val ft = geometry.footer
                Box(
                    Modifier
                        .offset { IntOffset(ft.left, ft.top) }
                        .size(with(density) { ft.width.toDp() }, with(density) { ft.height.toDp() })
                        .graphicsLayer {
                            val fa = folderFooterAlpha(progress.value, closing)
                            alpha = fa
                            translationY = (1f - fa) * 6.dp.toPx()
                        }
                        .padding(start = 14.dp, end = 14.dp, bottom = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    FolderNameFooter(
                        folderKey = folder.key,
                        name = folder.name,
                        naming = naming,
                        closing = closing,
                        nothing = nothing,
                        onStartNaming = onStartNaming,
                        onName = onName,
                        onNamed = onNamed,
                    )
                }
            }
        }

        val sel = folder.apps.indexOfFirst { it.key == selected }
        if (sel >= 0 && !closing) {
            val selPage = geometry.pageOf(sel)
            if (selPage == pagerState.currentPage) {
                val r = geometry.appInPage(geometry.slotInPage(sel))
                val barGap = with(density) { 8.dp.roundToPx() }
                fun at(size: IntSize) =
                    IntOffset(
                        r.left.coerceAtMost(p.right - size.width).coerceAtLeast(0),
                        (p.top - size.height - barGap).takeIf { it >= safeTop } ?: (p.bottom + barGap),
                    )
                DisposableEffect(Unit) { onDispose { onBar(null) } }
                Box(
                    Modifier
                        .zIndex(1f)
                        .layout { measurable, constraints ->
                            val bar = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                            layout(bar.width, bar.height) { bar.place(at(IntSize(bar.width, bar.height))) }
                        }
                        .onSizeChanged { onBar(IntRect(at(it), it)) },
                ) { actions(folder.apps[sel]) }
            }
        }
    }
}

@Composable
private fun FolderNameFooter(
    folderKey: String,
    name: String?,
    naming: Boolean,
    closing: Boolean,
    nothing: Boolean,
    onStartNaming: (() -> Unit)?,
    onName: (String) -> Unit,
    onNamed: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val style =
        if (nothing) {
            Display.copy(color = scheme.onSurface, fontSize = TextSize.Title, textAlign = TextAlign.Center)
        } else {
            Mono.copy(color = Palette.foreground, fontSize = TextSize.Item, textAlign = TextAlign.Center)
        }
    if (naming) {
        val density = LocalDensity.current
        val ime = WindowInsets.ime
        var text by remember(folderKey) { mutableStateOf(name.orEmpty().let { TextFieldValue(it, TextRange(0, it.length)) }) }
        val focus = remember { FocusRequester() }
        var focused by remember { mutableStateOf(false) }
        var imeSeen by remember(folderKey) { mutableStateOf(false) }
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(folderKey) {
            focus.requestFocus()
            keyboard?.show()
        }
        LaunchedEffect(folderKey, ime) {
            snapshotFlow { ime.getBottom(density) > 0 }.collect { shown ->
                if (shown) {
                    imeSeen = true
                } else if (imeSeen) {
                    onNamed()
                }
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                keyboard?.hide()
                onNamed()
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (nothing) scheme.surfaceContainerHighest else Palette.surface)
                .border(1.dp, if (nothing) scheme.primary else Palette.accent, RoundedCornerShape(14.dp))
                .padding(start = 12.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BasicTextField(
                value = text,
                onValueChange = {
                    if (it.text != text.text) onName(it.text)
                    text = it
                },
                singleLine = true,
                textStyle = style.copy(textAlign = TextAlign.Start),
                cursorBrush = SolidColor(if (nothing) scheme.primary else LauncherStyle.signalColor),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions =
                    KeyboardActions(
                        onDone = {
                            focusManager.clearFocus()
                            keyboard?.hide()
                            onNamed()
                        },
                    ),
                modifier =
                    Modifier
                        .weight(1f)
                        .focusRequester(focus)
                        .onFocusChanged {
                            if (focused && !it.isFocused) {
                                keyboard?.hide()
                                onNamed()
                            }
                            focused = it.isFocused
                        },
            )
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(if (nothing) scheme.primary else Palette.accent)
                    .tactilePress(
                        onTap = {
                            focusManager.clearFocus()
                            keyboard?.hide()
                            onNamed()
                        },
                        hapticOnTap = true,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                FolderCheckGlyph(if (nothing) scheme.onPrimary else Palette.background)
            }
        }
    } else {
        Row(
            Modifier
                .clip(CircleShape)
                .then(
                    if (onStartNaming != null) {
                        Modifier.tactilePress(onTap = { if (!closing) onStartNaming() }, hapticOnTap = true)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (nothing) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(scheme.primary))
            }
            BasicText(
                name ?: stringResource(R.string.home_folder_tap_to_name),
                style = if (name == null) style.copy(color = Palette.muted) else style,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onStartNaming != null) {
                FolderEditPencilGlyph(if (nothing) scheme.onSurfaceVariant.copy(alpha = 0.62f) else Palette.muted)
            }
        }
    }
}

@Composable
internal fun FolderPreviewGhostTile(
    label: String,
    icon: ImageBitmap?,
    modifier: Modifier,
) {
    val mono = LauncherStyle.monochromeIcons
    val bare = LauncherStyle.bareAppIcons
    val badgeAlpha = LocalFolderIconBadgeAlpha.current
    val labelAlpha = LocalFolderLabelAlpha.current
    BoxWithConstraints(
        modifier.padding(TILE_CONTENT_PAD),
    ) {
        val density = LocalDensity.current
        val showLabel = showsLabel()
        val iconSize = tileIconSize(showLabel)
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TILE_ICON_LABEL_SPACING, Alignment.CenterVertically),
        ) {
            val tint = LauncherStyle.iconTint
            val initialsFont = if (LauncherStyle.isNothing) LauncherStyle.displayFont else LauncherStyle.bodyFont
            when {
                bare && (mono || icon == null) ->
                    IconBadge(iconSize, backdropAlpha = badgeAlpha) {
                        if (icon != null) {
                            Image(icon, label, Modifier.size(iconSize * TILE_MONO_GLYPH_FRACTION), colorFilter = ColorFilter.tint(tint))
                        } else {
                            BasicText(initials(label), style = Mono.copy(fontFamily = initialsFont, color = tint, fontSize = (iconSize.value * 0.35f).sp))
                        }
                    }
                icon != null ->
                    Image(icon, label, Modifier.size(iconSize), colorFilter = if (mono) ColorFilter.tint(tint) else null)
                else ->
                    Box(Modifier.size(iconSize), contentAlignment = Alignment.Center) {
                        BasicText(initials(label), style = Mono.copy(fontFamily = initialsFont, color = tint, fontSize = (iconSize.value * 0.45f).sp))
                    }
            }
            if (showLabel) {
                Box(
                    Modifier.height(with(density) { tileLabelHeightPx(density).toDp() }),
                    contentAlignment = Alignment.Center,
                ) {
                    TileLabel(label, labelAlpha)
                }
            }
        }
    }
}

@Composable
private fun FolderEditPencilGlyph(color: Color) {
    Canvas(Modifier.size(12.dp)) {
        val u = size.width / 12f
        val stroke = Stroke(width = 1.35f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(color, Offset(2.5f * u, 9.5f * u), Offset(8.8f * u, 3.2f * u), stroke.width, StrokeCap.Round)
        drawLine(color, Offset(7.2f * u, 2.2f * u), Offset(9.8f * u, 4.8f * u), stroke.width, StrokeCap.Round)
        drawLine(color, Offset(2f * u, 10f * u), Offset(4.4f * u, 9.4f * u), stroke.width, StrokeCap.Round)
    }
}

@Composable
private fun FolderCheckGlyph(color: Color) {
    Canvas(Modifier.size(13.dp)) {
        val u = size.width / 13f
        val s = 1.9f * u
        drawLine(color, Offset(2.6f * u, 6.8f * u), Offset(5.3f * u, 9.6f * u), s, StrokeCap.Round)
        drawLine(color, Offset(5.3f * u, 9.6f * u), Offset(10.5f * u, 3.6f * u), s, StrokeCap.Round)
    }
}
