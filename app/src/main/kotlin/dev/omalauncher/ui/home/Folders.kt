package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import dev.omalauncher.ui.Display
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.tactilePress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys

internal val LocalFolderLabelAlpha = compositionLocalOf<() -> Float> { { 1f } }

internal val LocalFolderBadgeBounds = compositionLocalOf<MutableMap<String, Rect>?> { null }

internal val LocalHiddenFolderKey = compositionLocalOf<() -> String?> { { null } }

@Composable
fun FolderTile(
    folder: Folder,
    icons: List<ImageBitmap?>,
    labels: List<String>,
    focused: Boolean,
    modifier: Modifier,
    onTap: () -> Unit,
    dot: Boolean = false,
) {
    val spoken = folder.name?.let { stringResource(R.string.home_folder_named, it) } ?: stringResource(R.string.home_folder)
    val badgeBounds = LocalFolderBadgeBounds.current
    val hiddenFolderKey = LocalHiddenFolderKey.current
    BoxWithConstraints(
        modifier
            .then(folderTapTarget("grid:${folder.key}", LocalFolderTapTargets.current, onTap))
            .graphicsLayer {
                alpha = if (hiddenFolderKey() == folder.key) 0f else 1f
            }
            .tileFrame(focused)
            .clearAndSetSemantics { contentDescription = spoken }
            .tactilePress(onTap = onTap, hapticOnTap = true)
            .padding(4.dp),
    ) {
        val showLabel = showsLabel()
        val badge = tileIconSize(showLabel, full = true)
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            val medallion = LauncherStyle.isNothing && LauncherStyle.bareAppIcons
            val previewCount = labels.size.coerceAtMost(4)
            val grid = @Composable {
                when {
                    medallion && previewCount <= 1 -> {
                        val single = badge * 0.62f
                        Box(Modifier.size(single), contentAlignment = Alignment.Center) {
                            labels.getOrNull(0)?.let { AppGlyph(it, icons.getOrNull(0), single) }
                        }
                    }
                    medallion && previewCount == 2 -> {
                        val pair = badge * 0.40f
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(badge * 0.04f),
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
                        val tri = badge * 0.36f
                        val gap = badge * 0.03f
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
                        val inner = if (medallion) badge * 0.75f else badge
                        val gap = inner * 0.05f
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
                    .onGloballyPositioned { coords ->
                        badgeBounds?.set(folder.key, coords.boundsInRoot())
                    }
                    .notificationDot(dot),
            ) {
                if (medallion) IconBadge(badge) { grid() } else grid()
            }
            if (showLabel) TileLabel(folder.name.orEmpty())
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
        Image(icon, label, Modifier.size(size), colorFilter = if (LauncherStyle.monochromeIcons) ColorFilter.tint(tint) else null)
    } else {
        val initialsFont = if (LauncherStyle.isNothing) LauncherStyle.displayFont else LauncherStyle.bodyFont
        BasicText(initials(label), style = Mono.copy(fontFamily = initialsFont, color = tint, fontSize = (size.value * 0.45f).sp))
    }
}

internal class FolderGeometry(
    width: Int,
    height: Int,
    cellW: Float,
    cellH: Float,
    gap: Int,
    count: Int,
    density: Density,
    anchor: Offset? = null,
    safeTop: Int = 0,
    safeBottom: Int = 0,
) {
    val cols = ceil(sqrt(count.toFloat())).toInt().coerceIn(2, 4)
    private val rows = ((count + cols - 1) / cols).coerceAtLeast(1)
    private val pad = with(density) { 16.dp.roundToPx() }
    private val margin = with(density) { 14.dp.roundToPx() }
    private val head = with(density) { 44.dp.roundToPx() }
    private val availW = (width - 2 * margin - 2 * pad).coerceAtLeast(1)
    private val availH = (height - safeTop - safeBottom - 2 * margin - 2 * pad - head).coerceAtLeast(1)
    private val scale =
        minOf(
            1f,
            availW / (cols * cellW).coerceAtLeast(1f),
            availH / (rows * cellH).coerceAtLeast(1f),
        )
    private val w = cellW * scale
    private val h = cellH * scale
    private val gap = gap

    val panel: IntRect =
        run {
            val pw = (cols * w).roundToInt() + 2 * pad
            val ph = (rows * h).roundToInt() + 2 * pad + head
            val minLeft = margin
            val maxLeft = (width - margin - pw).coerceAtLeast(minLeft)
            val minTop = safeTop + margin
            val maxTop = (height - safeBottom - margin - ph).coerceAtLeast(minTop)
            val left =
                if (anchor != null) {
                    (anchor.x - pw / 2f).roundToInt().coerceIn(minLeft, maxLeft)
                } else {
                    ((width - pw) / 2).coerceIn(minLeft, maxLeft)
                }
            val top =
                if (anchor != null) {
                    val preferAbove = anchor.y > height * 0.48f
                    val rawTop =
                        if (preferAbove) {
                            (anchor.y - ph + cellH * 0.42f).roundToInt()
                        } else {
                            (anchor.y - cellH * 0.42f).roundToInt()
                        }
                    rawTop.coerceIn(minTop, maxTop)
                } else {
                    (safeTop + (height - safeTop - safeBottom - ph) / 2).coerceIn(minTop, maxTop)
                }
            IntRect(left, top, left + pw, top + ph)
        }

    val header: IntRect get() = IntRect(panel.left, panel.top, panel.right, panel.top + pad + head)

    fun app(i: Int): IntRect {
        val left = panel.left + pad + (i % cols) * w
        val top = panel.top + pad + head + (i / cols) * h
        return IntRect((left + gap / 2f).roundToInt(), (top + gap / 2f).roundToInt(), (left + w - gap / 2f).roundToInt(), (top + h - gap / 2f).roundToInt())
    }
}

internal enum class FolderPhase { Opening, Open, Closing }

internal sealed interface FolderOverlayState {
    data object Closed : FolderOverlayState

    data class Active(
        val folder: Folder,
        val geometry: FolderGeometry,
        val anchorRect: Rect?,
        val phase: FolderPhase,
        val handoverClose: Boolean = false,
        val handoverOpen: Boolean = false,
        val id: Any = Any(),
    ) : FolderOverlayState
}

internal fun folderPreviewSlotRect(
    anchor: Rect,
    index: Int,
    previewCount: Int,
): Rect {
    val badge = minOf(anchor.width, anchor.height).coerceAtLeast(1f)
    val cx = anchor.center.x
    val cy = anchor.center.y
    val clampedCount = previewCount.coerceIn(1, 4)
    return when (clampedCount) {
        1 -> {
            val s = badge * 0.62f
            Rect(cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f)
        }
        2 -> {
            val s = badge * 0.40f
            val gap = badge * 0.04f
            val totalW = s * 2f + gap
            val x = cx - totalW / 2f + index.coerceIn(0, 1) * (s + gap)
            Rect(x, cy - s / 2f, x + s, cy + s / 2f)
        }
        3 -> {
            val s = badge * 0.36f
            val gap = badge * 0.03f
            val totalH = s * 2f + gap
            val topY = cy - totalH / 2f
            if (index == 0) {
                Rect(cx - s / 2f, topY, cx + s / 2f, topY + s)
            } else {
                val totalW = s * 2f + gap
                val col = (index - 1).coerceIn(0, 1)
                val x = cx - totalW / 2f + col * (s + gap)
                val y = topY + s + gap
                Rect(x, y, x + s, y + s)
            }
        }
        else -> {
            val inner = badge * 0.75f
            val gap = inner * 0.05f
            val s = (inner - gap) / 2f
            val left0 = cx - inner / 2f
            val top0 = cy - inner / 2f
            val col = index % 2
            val row = (index / 2).coerceIn(0, 1)
            val x = left0 + col * (s + gap)
            val y = top0 + row * (s + gap)
            Rect(x, y, x + s, y + s)
        }
    }
}

internal fun folderContainerBounceScale(progress: Float): Float =
    if (progress > 1f) {
        1f + (progress - 1f).coerceIn(0f, 0.12f) * 0.75f
    } else {
        1f
    }

internal fun folderPreviewTravel(
    progress: Float,
    index: Int,
    closing: Boolean,
): Float {
    val clamped = progress.coerceIn(0f, 1f)
    if (clamped <= 0.001f) return 0f
    val order = if (closing) (3 - index).coerceIn(0, 3) else index.coerceIn(0, 3)
    val start = order * 0.015f
    return ((clamped - start) / (1f - start)).coerceIn(0f, 1f)
}

internal fun folderPreviewProgress(
    progress: Float,
    index: Int,
    closing: Boolean,
): Float = folderPreviewTravel(progress, index, closing)

internal fun folderItemReveal(
    progress: Float,
    index: Int,
    total: Int,
    closing: Boolean,
): Float {
    val clamped = progress.coerceIn(0f, 1f)
    if (total <= 1) return clamped
    val order = if (closing) (total - 1 - index).coerceAtLeast(0) else index.coerceAtLeast(0)
    val start = (order * 0.035f).coerceAtMost(0.24f)
    return ((clamped - start) / (1f - start)).coerceIn(0f, 1f)
}

private fun lerpFloat(
    start: Float,
    stop: Float,
    fraction: Float,
): Float = start + (stop - start) * fraction

@Composable
internal fun FolderPanel(
    folder: Folder,
    geometry: FolderGeometry,
    render: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    carried: String? = null,
    selected: String? = null,
    actions: @Composable (HomeItem) -> Unit = {},
    onBar: (IntRect?) -> Unit = {},
    naming: Boolean = false,
    onStartNaming: (() -> Unit)? = null,
    onName: (String) -> Unit = {},
    onNamed: () -> Unit = {},
    anchorRect: Rect? = null,
    phase: FolderPhase = FolderPhase.Opening,
    liftProgress: MutableFloatState? = null,
    onOpened: () -> Unit = {},
    onClosed: () -> Unit = {},
    drawScrim: Boolean = true,
    holdLiftAtOne: Boolean = false,
    fastClose: Boolean = false,
    resetLiftOnDispose: Boolean = true,
) {
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val p = geometry.panel
    val progress = remember(folder.key) { Animatable(0f) }
    val morphPath = remember { Path() }
    val liftProgressNow by rememberUpdatedState(liftProgress)
    val resetLiftOnDisposeNow by rememberUpdatedState(resetLiftOnDispose)
    val holdLiftNow by rememberUpdatedState(holdLiftAtOne)
    val fastCloseNow by rememberUpdatedState(fastClose)
    LaunchedEffect(folder.key, phase) {
        when (phase) {
            FolderPhase.Opening -> {
                if (holdLiftNow) liftProgressNow?.floatValue = 1f
                progress.animateTo(1f, MotionSpecs.FolderMorphSpring) {
                    liftProgressNow?.floatValue = if (holdLiftNow) 1f else value.coerceIn(0f, 1f)
                }
                liftProgressNow?.floatValue = 1f
                onOpened()
            }
            FolderPhase.Open -> {
                if (progress.value < 0.99f) {
                    progress.animateTo(1f, MotionSpecs.FolderMorphSpring) {
                        liftProgressNow?.floatValue = if (holdLiftNow) 1f else value.coerceIn(0f, 1f)
                    }
                }
                liftProgressNow?.floatValue = 1f
            }
            FolderPhase.Closing -> {
                val spec = if (fastCloseNow) MotionSpecs.FolderSwitchOutSpec else MotionSpecs.FolderCloseSpec
                progress.animateTo(0f, spec) {
                    liftProgressNow?.floatValue = value.coerceIn(0f, 1f)
                }
                liftProgressNow?.floatValue = 0f
                onClosed()
            }
        }
    }
    DisposableEffect(folder.key) {
        onDispose {
            if (resetLiftOnDisposeNow) liftProgressNow?.floatValue = 0f
        }
    }
    BackHandler(enabled = naming) { onNamed() }
    val nothing = LauncherStyle.isNothing
    val scheme = MaterialTheme.colorScheme
    val borderW = if (nothing) 1.dp else 2.dp
    val badgeFill = if (nothing) scheme.surfaceContainer else Palette.surface
    val badgeBorder = if (nothing) scheme.outlineVariant else Palette.accent
    val panelFill = if (nothing) lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.10f) else Palette.background
    val panelBorder = if (nothing) lerp(scheme.outlineVariant, scheme.primary, 0.34f) else Palette.accent
    val scrimColor = if (Palette.isLight) Color.Black else Color.Black
    val scrimMaxAlpha = if (Palette.isLight) 0.22f else 0.36f
    val panelRadius = if (nothing) 28.dp else 20.dp
    val closing = phase == FolderPhase.Closing
    val defaultBadgePx = with(density) { 48.dp.toPx() }
    val panelRect = Rect(p.left.toFloat(), p.top.toFloat(), p.right.toFloat(), p.bottom.toFloat())
    val startRect =
        anchorRect ?: Rect(
            panelRect.center.x - defaultBadgePx * 0.5f,
            panelRect.center.y - defaultBadgePx * 0.5f,
            panelRect.center.x + defaultBadgePx * 0.5f,
            panelRect.center.y + defaultBadgePx * 0.5f,
        )
    val startRadiusPx = minOf(startRect.width, startRect.height) * if (nothing) LauncherStyle.iconShape.startRadiusFraction() else 0.5f
    val labelAlphaProvider = remember(progress) { { ((progress.value - 0.42f) / 0.46f).coerceIn(0f, 1f) } }
    val modalMod =
        Modifier
            .fillMaxSize()
            .zIndex(4f)
            .drawBehind {
                val raw = progress.value.coerceAtLeast(0f)
                val c = raw.coerceIn(0f, 1f)
                val bounce = folderContainerBounceScale(raw)
                val scrimFactor = if (holdLiftAtOne && !closing) 1f else c
                val scrimA = scrimMaxAlpha * scrimFactor
                if (drawScrim && scrimA > 0.005f) drawRect(scrimColor.copy(alpha = scrimA))
                val imeBottom = if (naming) ime.getBottom(density) else 0
                val imeLift =
                    if (imeBottom > 0) {
                        val clearY = size.height - imeBottom - 16.dp.toPx()
                        (clearY - p.bottom).coerceAtMost(0f)
                    } else {
                        0f
                    }
                val baseL = lerpFloat(startRect.left, panelRect.left, c)
                val baseT = lerpFloat(startRect.top, panelRect.top, c) + imeLift
                val baseR = lerpFloat(startRect.right, panelRect.right, c)
                val baseB = lerpFloat(startRect.bottom, panelRect.bottom, c) + imeLift
                val cx = (baseL + baseR) * 0.5f
                val cy = (baseT + baseB) * 0.5f
                val halfW = ((baseR - baseL) * 0.5f * bounce).coerceAtLeast(0.5f)
                val halfH = ((baseB - baseT) * 0.5f * bounce).coerceAtLeast(0.5f)
                val l = cx - halfW
                val t = cy - halfH
                val w = halfW * 2f
                val h = halfH * 2f
                val rad = lerpFloat(startRadiusPx, panelRadius.toPx(), c).coerceAtMost(minOf(w, h) * 0.5f)
                val cr = CornerRadius(rad, rad)
                if (c > 0.08f) {
                    val spreadOuter = 6.dp.toPx() * c
                    val dyOuter = 12.dp.toPx() * c
                    drawRoundRect(
                        color = Color.Black.copy(alpha = (if (Palette.isLight) 0.11f else 0.24f) * c),
                        topLeft = Offset(l - spreadOuter * 0.5f, t + dyOuter),
                        size = Size(w + spreadOuter, h),
                        cornerRadius = CornerRadius(rad + spreadOuter * 0.35f, rad + spreadOuter * 0.35f),
                    )
                    val dyInner = 5.dp.toPx() * c
                    drawRoundRect(
                        color = Color.Black.copy(alpha = (if (Palette.isLight) 0.08f else 0.18f) * c),
                        topLeft = Offset(l, t + dyInner),
                        size = Size(w, h),
                        cornerRadius = cr,
                    )
                }
                drawRoundRect(
                    color = lerp(badgeFill, panelFill, c),
                    topLeft = Offset(l, t),
                    size = Size(w, h),
                    cornerRadius = cr,
                )
                val stroke = borderW.toPx()
                if (stroke > 0f) {
                    val half = stroke * 0.5f
                    drawRoundRect(
                        color = lerp(badgeBorder, panelBorder, c),
                        topLeft = Offset(l + half, t + half),
                        size = Size((w - stroke).coerceAtLeast(1f), (h - stroke).coerceAtLeast(1f)),
                        cornerRadius = CornerRadius((rad - half).coerceAtLeast(0f), (rad - half).coerceAtLeast(0f)),
                        style = Stroke(stroke),
                    )
                }
            }
            .holdsKeys()
    Box(modalMod) {
        CompositionLocalProvider(LocalFolderLabelAlpha provides labelAlphaProvider) {
            Box(
                Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val raw = progress.value.coerceAtLeast(0f)
                        val c = raw.coerceIn(0f, 1f)
                        val bounce = folderContainerBounceScale(raw)
                        val imeBottom = if (naming) ime.getBottom(density) else 0
                        val imeLift =
                            if (imeBottom > 0) {
                                val clearY = size.height - imeBottom - 16.dp.toPx()
                                (clearY - p.bottom).coerceAtMost(0f)
                            } else {
                                0f
                            }
                        val baseL = lerpFloat(startRect.left, panelRect.left, c)
                        val baseT = lerpFloat(startRect.top, panelRect.top, c) + imeLift
                        val baseR = lerpFloat(startRect.right, panelRect.right, c)
                        val baseB = lerpFloat(startRect.bottom, panelRect.bottom, c) + imeLift
                        val cx = (baseL + baseR) * 0.5f
                        val cy = (baseT + baseB) * 0.5f
                        val halfW = ((baseR - baseL) * 0.5f * bounce).coerceAtLeast(0.5f)
                        val halfH = ((baseB - baseT) * 0.5f * bounce).coerceAtLeast(0.5f)
                        val l = cx - halfW
                        val t = cy - halfH
                        val r = cx + halfW
                        val b = cy + halfH
                        val rad = lerpFloat(startRadiusPx, panelRadius.toPx(), c).coerceAtMost(minOf(halfW, halfH))
                        morphPath.rewind()
                        morphPath.addRoundRect(RoundRect(l, t, r, b, CornerRadius(rad, rad)))
                        clipPath(morphPath) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    .graphicsLayer {
                        val bounce = folderContainerBounceScale(progress.value)
                        val imeBottom = if (naming) ime.getBottom(density) else 0
                        val imeLift =
                            if (imeBottom > 0) {
                                val clearY = size.height - imeBottom - 16.dp.toPx()
                                (clearY - p.bottom).coerceAtMost(0f)
                            } else {
                                0f
                            }
                        translationY = imeLift
                        scaleX = bounce
                        scaleY = bounce
                        transformOrigin =
                            TransformOrigin(
                                (panelRect.center.x / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f),
                                (panelRect.center.y / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f),
                            )
                    },
            ) {
                val hd = geometry.header
                Box(
                    Modifier
                        .offset { IntOffset(hd.left, hd.top) }
                        .size(with(density) { hd.width.toDp() }, with(density) { hd.height.toDp() })
                        .graphicsLayer {
                            val c = progress.value.coerceIn(0f, 1f)
                            val ha = ((c - 0.18f) / 0.44f).coerceIn(0f, 1f)
                            alpha = ha
                            translationY = (1f - ha) * 8.dp.toPx()
                        }
                        .padding(start = 14.dp, end = 14.dp, top = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                val style =
                    if (nothing) {
                        Display.copy(color = scheme.onSurface, fontSize = TextSize.Title, textAlign = TextAlign.Center)
                    } else {
                        Mono.copy(color = Palette.foreground, fontSize = TextSize.Item, textAlign = TextAlign.Center)
                    }
                if (naming) {
                    var text by remember(folder.key) { mutableStateOf(folder.name.orEmpty().let { TextFieldValue(it, TextRange(0, it.length)) }) }
                    val focus = remember { FocusRequester() }
                    var focused by remember { mutableStateOf(false) }
                    val focusManager = LocalFocusManager.current
                    val keyboard = LocalSoftwareKeyboardController.current
                    LaunchedEffect(folder.key) {
                        focus.requestFocus()
                        keyboard?.show()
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
                            folder.name ?: stringResource(R.string.home_folder_tap_to_name),
                            style = if (folder.name == null) style.copy(color = Palette.muted) else style,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (onStartNaming != null) {
                            FolderEditPencilGlyph(if (nothing) scheme.onSurfaceVariant.copy(alpha = 0.62f) else Palette.muted)
                        }
                    }
                }
            }
            val totalItems = folder.apps.size
            val previewCount = totalItems.coerceAtMost(4)
            val bareIcons = LauncherStyle.bareAppIcons
            folder.apps.forEachIndexed { i, app ->
                if (app.key == carried) return@forEachIndexed
                val r = geometry.app(i)
                key(app.key) {
                    val targetOffset = IntOffset(r.left, r.top)
                    val at = animateIntOffsetAsState(targetOffset, label = "folderItemSlot")
                    val previewSlot = if (i < 4) folderPreviewSlotRect(startRect, i, previewCount) else null
                    render(
                        app,
                        Modifier
                            .offset { if (phase == FolderPhase.Open) at.value else targetOffset }
                            .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                            .graphicsLayer {
                                if (previewSlot != null) {
                                    val ip = folderPreviewTravel(progress.value, i, closing)
                                    val rW = r.width.toFloat()
                                    val rH = r.height.toFloat()
                                    val hasLbl = rH > 64.dp.toPx()
                                    val iconBox = (minOf(rW - 8.dp.toPx(), rH - 8.dp.toPx() - if (hasLbl) 18.dp.toPx() else 0f) * if (bareIcons) 0.95f else 0.85f).coerceAtLeast(16.dp.toPx())
                                    val tileCenterX = r.left + rW * 0.5f
                                    val tileCenterY = r.top + rH * 0.5f
                                    val iconOffsetY = if (hasLbl) -9.dp.toPx() else 0f
                                    val startScale = (previewSlot.width / iconBox).coerceIn(0.24f, 0.82f)
                                    val s = lerpFloat(startScale, 1f, ip).coerceAtLeast(0.18f)
                                    scaleX = s
                                    scaleY = s
                                    translationX = lerpFloat(previewSlot.center.x - tileCenterX, 0f, ip)
                                    translationY = lerpFloat(previewSlot.center.y - (tileCenterY + iconOffsetY * s), 0f, ip)
                                    alpha = 1f
                                } else {
                                    val rv = folderItemReveal(progress.value, i - 4, (totalItems - 4).coerceAtLeast(1), closing)
                                    val s = lerpFloat(0.72f, 1f, rv)
                                    scaleX = s
                                    scaleY = s
                                    translationX = lerpFloat((panelRect.center.x - (r.left + r.width * 0.5f)) * 0.28f, 0f, rv)
                                    translationY = lerpFloat((panelRect.center.y - (r.top + r.height * 0.5f)) * 0.28f, 0f, rv)
                                    alpha = ((rv - 0.12f) / 0.88f).coerceIn(0f, 1f)
                                }
                            },
                        app.key == selected && !closing,
                    )
                }
            }
            }
        }
        val sel = folder.apps.indexOfFirst { it.key == selected }
        if (sel >= 0) {
            val r = geometry.app(sel)
            val barGap = with(density) { 8.dp.roundToPx() }
            fun at(size: IntSize) =
                IntOffset(
                    r.left.coerceAtMost(p.right - size.width).coerceAtLeast(0),
                    (p.top - size.height - barGap).takeIf { it >= 0 } ?: (p.bottom + barGap),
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
