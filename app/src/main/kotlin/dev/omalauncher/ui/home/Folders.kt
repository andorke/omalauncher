package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import dev.omalauncher.theme.LocalDotField
import dev.omalauncher.ui.Display
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.tactilePress
import kotlinx.coroutines.delay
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
    BoxWithConstraints(
        modifier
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
            val inner = if (medallion) badge * 0.68f else badge
            val mini = inner * 0.47f
            val grid = @Composable {
                Column(verticalArrangement = Arrangement.spacedBy(inner * 0.06f)) {
                    for (row in 0 until 2) {
                        Row(horizontalArrangement = Arrangement.spacedBy(inner * 0.06f)) {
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
            Box(Modifier.notificationDot(dot)) {
                if (medallion) IconBadge(badge) { grid() } else grid()
            }
            if (showLabel) TileLabel(folder.name.orEmpty())
        }
    }
}

@Composable
private fun AppGlyph(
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
) {
    val cols = ceil(sqrt(count.toFloat())).toInt().coerceIn(2, 4)
    private val rows = ((count + cols - 1) / cols).coerceAtLeast(1)
    private val pad = with(density) { 16.dp.roundToPx() }
    private val margin = with(density) { 16.dp.roundToPx() }
    private val head = with(density) { 40.dp.roundToPx() }
    private val scale =
        minOf(
            1f,
            (width - 2 * margin - 2 * pad) / (cols * cellW),
            (height - 2 * margin - 2 * pad - head) / (rows * cellH),
        )
    private val w = cellW * scale
    private val h = cellH * scale
    private val gap = gap

    val panel: IntRect =
        run {
            val pw = (cols * w).roundToInt() + 2 * pad
            val ph = (rows * h).roundToInt() + 2 * pad + head
            val left = (width - pw) / 2
            val top = (height - ph) / 2
            IntRect(left, top, left + pw, top + ph)
        }

    val header: IntRect get() = IntRect(panel.left, panel.top, panel.right, panel.top + pad + head)

    fun app(i: Int): IntRect {
        val left = panel.left + pad + (i % cols) * w
        val top = panel.top + pad + head + (i / cols) * h
        return IntRect((left + gap / 2f).roundToInt(), (top + gap / 2f).roundToInt(), (left + w - gap / 2f).roundToInt(), (top + h - gap / 2f).roundToInt())
    }
}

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
    onName: (String) -> Unit = {},
    onNamed: () -> Unit = {},
    origin: Offset? = null,
) {
    val density = LocalDensity.current
    val p = geometry.panel
    val progress = remember(folder.key) { Animatable(0f) }
    val dotField = LocalDotField.current
    LaunchedEffect(folder.key) {
        if (origin != null && p.width > 0 && p.height > 0) {
            val w = (p.right + p.left).coerceAtLeast(1).toFloat()
            val h = (p.bottom + p.top).coerceAtLeast(1).toFloat()
            dotField?.trigger((origin.x / w).coerceIn(0f, 1f), (origin.y / h).coerceIn(0f, 1f))
        }
        progress.animateTo(1f, MotionSpecs.FolderMorphSpring)
    }
    val frac = progress.value.coerceIn(0f, 1.15f)
    val panelCenterX = (p.left + p.right) / 2f
    val panelCenterY = (p.top + p.bottom) / 2f
    val startDx = (origin?.x ?: panelCenterX) - panelCenterX
    val startDy = (origin?.y ?: panelCenterY) - panelCenterY
    val nothing = LauncherStyle.isNothing
    val scheme = MaterialTheme.colorScheme
    val borderW = if (nothing) 1.dp else 2.dp
    val borderCol = if (nothing) scheme.outlineVariant else Palette.accent
    val panelFill = if (nothing) scheme.surfaceContainerHigh else Palette.background
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(4f)
            .background(Palette.overlay.copy(alpha = (0.65f * frac).coerceIn(0f, 0.72f)))
            .holdsKeys(),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = 0.34f + 0.66f * frac
                    scaleX = s
                    scaleY = s
                    translationX = startDx * (1f - frac)
                    translationY = startDy * (1f - frac)
                    alpha = (frac * 1.4f).coerceIn(0f, 1f)
                },
        ) {
            Box(
                Modifier
                    .offset { IntOffset(p.left, p.top) }
                    .size(with(density) { p.width.toDp() }, with(density) { p.height.toDp() })
                    .frame(borderW, borderCol, panelFill, radius = if (nothing) 28.dp else 20.dp),
            )
            val hd = geometry.header
            Box(
                Modifier
                    .offset { IntOffset(hd.left, hd.top) }
                    .size(with(density) { hd.width.toDp() }, with(density) { hd.height.toDp() })
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val style =
                    if (nothing) {
                        Display.copy(color = scheme.onSurface, fontSize = TextSize.Title, textAlign = TextAlign.Center)
                    } else {
                        Mono.copy(color = Palette.foreground, fontSize = TextSize.Item, textAlign = TextAlign.Center)
                    }
                if (naming) {
                    var text by remember(folder.key) { mutableStateOf(folder.name.orEmpty().let { TextFieldValue(it, TextRange(it.length)) }) }
                    val focus = remember { FocusRequester() }
                    var focused by remember { mutableStateOf(false) }
                    val focusManager = LocalFocusManager.current
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    DisposableEffect(Unit) { onDispose(onNamed) }
                    BasicTextField(
                        value = text,
                        onValueChange = {
                            if (it.text != text.text) onName(it.text)
                            text = it
                        },
                        singleLine = true,
                        textStyle = style,
                        cursorBrush = SolidColor(LauncherStyle.signalColor),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .focusRequester(focus)
                                .onFocusChanged {
                                    if (focused && !it.isFocused) onNamed()
                                    focused = it.isFocused
                                },
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        if (nothing) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(LauncherStyle.signalColor))
                        }
                        BasicText(
                            folder.name ?: stringResource(R.string.home_folder_tap_to_name),
                            style = if (folder.name == null) style.copy(color = Palette.muted) else style,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            folder.apps.forEachIndexed { i, app ->
                if (app.key == carried) return@forEachIndexed
                val r = geometry.app(i)
                key(app.key) {
                    val at = animateIntOffsetAsState(IntOffset(r.left, r.top))
                    val itemReveal = remember(folder.key, app.key) { Animatable(0f) }
                    LaunchedEffect(folder.key, app.key) {
                        delay((i * 18L).coerceAtMost(160L))
                        itemReveal.animateTo(1f, MotionSpecs.CascadeSpring)
                    }
                    val rv = itemReveal.value
                    render(
                        app,
                        Modifier
                            .offset { at.value }
                            .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                            .graphicsLayer {
                                val s = 0.80f + 0.20f * rv
                                scaleX = s
                                scaleY = s
                                translationY = (1f - rv) * 10.dp.toPx()
                                alpha = rv.coerceIn(0f, 1f)
                            },
                        app.key == selected,
                    )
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
