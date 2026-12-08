package dev.omalauncher.ui.home.openui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openui.annotations.OpenUIComponent
import com.openui.compose.LocalOpenUIIsStreaming
import com.openui.compose.OpenUIActionPlan
import com.openui.compose.OpenUIBinding
import com.openui.compose.OpenUIChildren
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import java.util.Locale
import kotlin.math.roundToInt

@OpenUIComponent
@Composable
fun ActionRow(
    children: OpenUIChildren,
    modifier: Modifier = Modifier,
) {
    if (children.isEmpty()) return
    val visible = children.take(3)
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        visible.forEach { child ->
            Box(Modifier.weight(1f)) {
                child.Content(Modifier.fillMaxWidth())
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@OpenUIComponent
@Composable
fun ChipGroup(
    options: List<String>,
    selected: OpenUIBinding<List<String>>,
    multi: Boolean = true,
    onChange: OpenUIActionPlan? = null,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val reduced = LocalOpenUiReducedMotion.current
    val haptic = LocalHapticFeedback.current
    val current = selected.value

    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        options.forEach { opt ->
            val isSelected = opt in current
            val interaction = remember { MutableInteractionSource() }
            val corner by animateDpAsState(
                targetValue = if (isSelected) 10.dp else 18.dp,
                animationSpec = DeckOpenUiMotion.spatialStandard(reduced),
                label = "chipRadius",
            )
            val bg by animateColorAsState(
                targetValue = if (isSelected) scheme.primary.copy(alpha = 0.22f) else scheme.onSurface.copy(alpha = 0.055f),
                animationSpec = DeckOpenUiMotion.effectsFast(reduced),
                label = "chipBg",
            )
            val borderCol by animateColorAsState(
                targetValue = if (isSelected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.48f),
                animationSpec = DeckOpenUiMotion.effectsFast(reduced),
                label = "chipBorder",
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
                animationSpec = DeckOpenUiMotion.effectsFast(reduced),
                label = "chipFg",
            )
            val shape = RoundedCornerShape(corner)
            Row(
                modifier =
                    Modifier
                        .heightIn(min = 36.dp)
                        .openUiPressable(interaction, enabled = !streaming)
                        .clip(shape)
                        .background(bg)
                        .border(1.dp, borderCol, shape)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            enabled = !streaming,
                        ) {
                            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                            val next =
                                if (multi) {
                                    if (isSelected) current.filterNot { it == opt } else current + opt
                                } else {
                                    listOf(opt)
                                }
                            if (next != current) {
                                selected.value = next
                                onChange?.invoke()
                            }
                        }
                        .padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                AnimatedVisibility(visible = isSelected) {
                    OpenUiCheckGlyph(progress = 1f, color = scheme.primary, size = 11.dp, strokeWidth = 2.dp)
                }
                BasicText(
                    text = opt,
                    style = Mono.copy(color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OpenUIComponent
@Composable
fun TextInput(
    label: String,
    value: OpenUIBinding<String>,
    placeholder: String? = null,
    error: String? = null,
    multiline: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val reduced = LocalOpenUiReducedMotion.current
    val text = value.value
    val hasError = !error.isNullOrBlank()
    var focused by remember { mutableStateOf(false) }
    val shakeX = remember { Animatable(0f) }
    val clearDesc = stringResource(R.string.deck_openui_clear)

    LaunchedEffect(error, reduced) {
        if (error.isNullOrBlank() || reduced) {
            shakeX.snapTo(0f)
            return@LaunchedEffect
        }
        val offsets = listOf(-6f, 6f, -4f, 3f, 0f)
        for (target in offsets) {
            shakeX.animateTo(target, tween(52))
        }
    }

    val borderCol by animateColorAsState(
        targetValue =
            when {
                hasError -> scheme.error
                focused -> scheme.primary
                else -> scheme.outlineVariant.copy(alpha = 0.48f)
            },
        animationSpec = DeckOpenUiMotion.effectsFast(reduced),
        label = "inputBorder",
    )
    val fillCol by animateColorAsState(
        targetValue =
            when {
                hasError -> scheme.error.copy(alpha = 0.10f)
                focused -> scheme.primary.copy(alpha = 0.10f)
                else -> scheme.onSurface.copy(alpha = 0.055f)
            },
        animationSpec = DeckOpenUiMotion.effectsFast(reduced),
        label = "inputFill",
    )
    val shape = RoundedCornerShape(11.dp)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (label.isNotBlank()) {
            BasicText(
                text = label,
                style = Mono.copy(color = if (hasError) scheme.error else scheme.onSurfaceVariant, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (multiline) 68.dp else 44.dp)
                    .graphicsLayer { translationX = shakeX.value.dp.toPx() }
                    .clip(shape)
                    .background(fillCol)
                    .border(1.4.dp, borderCol, shape)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = if (multiline) Alignment.Top else Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (text.isEmpty() && !placeholder.isNullOrBlank()) {
                    BasicText(
                        text = placeholder,
                        style = MonoCode.copy(color = scheme.onSurfaceVariant.copy(alpha = 0.65f), fontSize = 12.sp),
                        maxLines = if (multiline) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = text,
                    onValueChange = { if (!streaming) value.value = it },
                    enabled = !streaming,
                    singleLine = !multiline,
                    maxLines = if (multiline) 4 else 1,
                    textStyle = MonoCode.copy(color = scheme.onSurface, fontSize = 12.sp),
                    cursorBrush = SolidColor(scheme.primary),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focused = it.isFocused },
                )
            }
            if (text.isNotEmpty() && !streaming) {
                val clearInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier =
                        Modifier
                            .size(28.dp)
                            .openUiPressable(clearInteraction, pressedScale = 0.88f)
                            .clip(CircleShape)
                            .semantics { contentDescription = clearDesc }
                            .clickable(interactionSource = clearInteraction, indication = null) {
                                value.value = ""
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    OpenUiClearGlyph(color = scheme.onSurfaceVariant)
                }
            }
        }
        if (hasError) {
            BasicText(
                text = error.orEmpty(),
                style = Mono.copy(color = scheme.error, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OpenUIComponent
@Composable
fun Callout(
    tone: String,
    title: String,
    body: String? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val normalized = tone.lowercase(Locale.ROOT)
    val accent =
        when (normalized) {
            "ok", "success", "positive" -> scheme.tertiary
            "warn", "warning" -> openUiWarnColor()
            "err", "error", "danger" -> scheme.error
            else -> scheme.primary
        }
    val shape = RoundedCornerShape(11.dp)

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(accent.copy(alpha = 0.13f))
                .border(1.dp, accent.copy(alpha = 0.36f), shape)
                .drawBehind {
                    drawRect(color = accent, topLeft = Offset.Zero, size = Size(3.dp.toPx(), size.height))
                }
                .padding(start = 11.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        OpenUiToneIcon(tone = normalized, color = accent, modifier = Modifier.padding(top = 1.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                text = title,
                style = Mono.copy(color = scheme.onSurface, fontSize = 12.2.sp, fontWeight = FontWeight.Bold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!body.isNullOrBlank()) {
                BasicText(
                    text = body,
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.3.sp, lineHeight = 15.5.sp),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OpenUIComponent
@Composable
fun Sparkline(
    points: List<Double>,
    label: String? = null,
    value: String? = null,
    delta: String? = null,
    tone: String? = null,
    modifier: Modifier = Modifier,
) {
    if (points.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val reduced = LocalOpenUiReducedMotion.current
    val haptic = LocalHapticFeedback.current
    val lineColor = openUiToneColor(tone ?: "primary")
    val deltaColor = openUiToneColor(tone ?: "ok")
    val minV = points.minOrNull() ?: 0.0
    val maxV = points.maxOrNull() ?: 1.0
    val span = (maxV - minV).takeIf { it > 1e-6 } ?: 1.0
    var scrubIdx by remember(points) { mutableStateOf<Int?>(null) }
    val drawProgress = remember(points, reduced) { Animatable(if (reduced) 1f else 0f) }

    LaunchedEffect(points, reduced) {
        if (reduced) {
            drawProgress.snapTo(1f)
        } else {
            drawProgress.snapTo(0f)
            drawProgress.animateTo(1f, DeckOpenUiMotion.spatialStandard(false))
        }
    }

    val shownValue =
        when {
            scrubIdx != null -> formatOpenUiNumber(points[scrubIdx!!.coerceIn(0, points.lastIndex)])
            !value.isNullOrBlank() -> value
            else -> formatOpenUiNumber(points.last())
        }

    fun updateScrub(x: Float, width: Float) {
        if (points.size <= 1 || width <= 0f) return
        val next = ((x / width).coerceIn(0f, 1f) * points.lastIndex).roundToInt().coerceIn(0, points.lastIndex)
        if (scrubIdx != next) {
            scrubIdx = next
            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!label.isNullOrBlank()) {
                    BasicText(
                        text = label,
                        style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.2.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicText(
                    text = shownValue,
                    style = MonoCode.copy(color = scheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
            if (!delta.isNullOrBlank()) {
                Box(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(deltaColor.copy(alpha = 0.14f))
                            .border(1.dp, deltaColor.copy(alpha = 0.34f), CircleShape)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    BasicText(
                        text = delta,
                        style = MonoCode.copy(color = deltaColor, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                }
            }
        }

        val surfaceSub = scheme.onSurface.copy(alpha = 0.055f)
        val nodeBorder = scheme.surfaceContainerHigh
        Canvas(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(surfaceSub)
                    .pointerInput(points) {
                        detectTapGestures { offset -> updateScrub(offset.x, size.width.toFloat()) }
                    }
                    .pointerInput(points) {
                        detectHorizontalDragGestures(
                            onDragEnd = { scrubIdx = null },
                            onDragCancel = { scrubIdx = null },
                        ) { change, _ ->
                            updateScrub(change.position.x, size.width.toFloat())
                        }
                    },
        ) {
            val padX = 10.dp.toPx()
            val padY = 10.dp.toPx()
            val plotW = (size.width - padX * 2).coerceAtLeast(1f)
            val plotH = (size.height - padY * 2).coerceAtLeast(1f)
            val coords =
                points.mapIndexed { idx, p ->
                    val fx = if (points.size == 1) 0.5f else idx.toFloat() / points.lastIndex.toFloat()
                    val fy = ((p - minV) / span).toFloat().coerceIn(0f, 1f)
                    Offset(padX + fx * plotW, size.height - padY - fy * plotH)
                }

            val linePath = Path()
            coords.forEachIndexed { idx, c ->
                if (idx == 0) linePath.moveTo(c.x, c.y) else linePath.lineTo(c.x, c.y)
            }
            val areaPath =
                Path().apply {
                    addPath(linePath)
                    lineTo(coords.last().x, size.height)
                    lineTo(coords.first().x, size.height)
                    close()
                }
            drawPath(
                path = areaPath,
                brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.28f * drawProgress.value), Color.Transparent)),
            )

            val trimmed = Path()
            val measure = PathMeasure()
            measure.setPath(linePath, false)
            measure.getSegment(0f, measure.length * drawProgress.value, trimmed, true)
            drawPath(
                path = trimmed,
                color = lineColor,
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            val active = (scrubIdx ?: coords.lastIndex).coerceIn(0, coords.lastIndex)
            val pt = coords[active]
            drawLine(
                color = lineColor.copy(alpha = 0.42f),
                start = Offset(pt.x, 6.dp.toPx()),
                end = Offset(pt.x, size.height - 4.dp.toPx()),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
            )
            drawCircle(color = nodeBorder, radius = 5.5.dp.toPx(), center = pt)
            drawCircle(color = lineColor, radius = 3.8.dp.toPx(), center = pt)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(
                text = formatOpenUiNumber(minV),
                style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
                maxLines = 1,
            )
            BasicText(
                text = formatOpenUiNumber(maxV),
                style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
                maxLines = 1,
            )
        }
    }
}

@OpenUIComponent
@Composable
fun Accordion(
    title: String,
    expanded: OpenUIBinding<Boolean>,
    children: OpenUIChildren,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val reduced = LocalOpenUiReducedMotion.current
    val haptic = LocalHapticFeedback.current
    val isOpen = expanded.value
    val interaction = remember { MutableInteractionSource() }
    val surfaceSub = scheme.onSurface.copy(alpha = 0.055f)
    val hairline = scheme.outlineVariant.copy(alpha = 0.48f)
    val shape = RoundedCornerShape(11.dp)

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(surfaceSub)
                .border(1.dp, if (isOpen) scheme.primary.copy(alpha = 0.34f) else hairline, shape),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .openUiPressable(interaction, enabled = !streaming, pressedScale = 0.985f)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = !streaming,
                    ) {
                        runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                        expanded.value = !isOpen
                    }
                    .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                BasicText(
                    text = title,
                    style = Mono.copy(color = scheme.onSurface, fontSize = 12.2.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    BasicText(
                        text = subtitle,
                        style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            OpenUiChevronGlyph(
                expanded = isOpen,
                color = if (isOpen) scheme.primary else scheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(
            visible = isOpen,
            enter =
                expandVertically(DeckOpenUiMotion.sizeExpressive(reduced)) +
                    fadeIn(DeckOpenUiMotion.effectsStandard(reduced)),
            exit =
                shrinkVertically(DeckOpenUiMotion.sizeExpressive(reduced)) +
                    fadeOut(DeckOpenUiMotion.effectsFast(reduced)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(hairline))
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    children()
                }
            }
        }
    }
}

@OpenUIComponent
@Composable
fun TabPanel(
    tabs: List<String>,
    active: OpenUIBinding<Int>,
    children: OpenUIChildren,
    modifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) return
    val streaming = LocalOpenUIIsStreaming.current
    val reduced = LocalOpenUiReducedMotion.current
    val activeIdx = active.value.coerceIn(0, tabs.lastIndex)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OpenUiSlidingTabBar(
            options = tabs,
            selectedIndex = activeIdx,
            enabled = !streaming,
            onSelect = { idx ->
                if (active.value != idx) active.value = idx
            },
        )
        if (children.isNotEmpty()) {
            val safeChildIdx = activeIdx.coerceIn(0, children.lastIndex)
            AnimatedContent(
                targetState = safeChildIdx,
                transitionSpec = {
                    if (reduced) {
                        ContentTransform(
                            fadeIn(DeckOpenUiMotion.effectsFast(true)),
                            fadeOut(DeckOpenUiMotion.effectsFast(true)),
                        )
                    } else {
                        val dir = if (targetState >= initialState) 1 else -1
                        ContentTransform(
                            targetContentEnter =
                                slideInHorizontally(DeckOpenUiMotion.offsetStandard(false)) { w -> (w * 0.10f * dir).toInt() } +
                                    fadeIn(DeckOpenUiMotion.effectsFast(false)),
                            initialContentExit =
                                slideOutHorizontally(DeckOpenUiMotion.offsetStandard(false)) { w -> (-w * 0.10f * dir).toInt() } +
                                    fadeOut(DeckOpenUiMotion.effectsFast(false)),
                        )
                    }
                },
                label = "tabPanelBody",
            ) { idx ->
                children[idx.coerceIn(0, children.lastIndex)].Content(Modifier.fillMaxWidth())
            }
        }
    }
}

@OpenUIComponent
@Composable
fun OptionCard(
    title: String,
    selected: OpenUIBinding<String>,
    value: String,
    subtitle: String? = null,
    badge: String? = null,
    onChange: OpenUIActionPlan? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val reduced = LocalOpenUiReducedMotion.current
    val haptic = LocalHapticFeedback.current
    val isSelected = selected.value == value
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)

    val bg by animateColorAsState(
        targetValue = if (isSelected) scheme.primary.copy(alpha = 0.12f) else scheme.onSurface.copy(alpha = 0.055f),
        animationSpec = DeckOpenUiMotion.effectsFast(reduced),
        label = "optBg",
    )
    val borderCol by animateColorAsState(
        targetValue = if (isSelected) scheme.primary else Color.Transparent,
        animationSpec = DeckOpenUiMotion.effectsFast(reduced),
        label = "optBorder",
    )
    val dotScale by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        animationSpec = DeckOpenUiMotion.spatialSnappy(reduced),
        label = "optDot",
    )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .openUiPressable(interaction, enabled = !streaming)
                .clip(shape)
                .background(bg)
                .border(1.5.dp, borderCol, shape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = !streaming,
                ) {
                    if (!isSelected) {
                        runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                        selected.value = value
                        onChange?.invoke()
                    }
                }
                .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f).padding(end = if (badge != null) 8.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .border(1.6.dp, if (isSelected) scheme.primary else scheme.onSurfaceVariant, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(9.dp)
                            .graphicsLayer {
                                scaleX = dotScale
                                scaleY = dotScale
                            }
                            .clip(CircleShape)
                            .background(scheme.primary),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                BasicText(
                    text = title,
                    style = Mono.copy(color = scheme.onSurface, fontSize = 12.4.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    BasicText(
                        text = subtitle,
                        style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.2.sp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (!badge.isNullOrBlank()) {
            BasicText(
                text = badge,
                style = MonoCode.copy(color = if (isSelected) scheme.primary else scheme.onSurface, fontSize = 11.8.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
        }
    }
}

@OpenUIComponent
@Composable
fun ProgressStepper(
    steps: List<String>,
    activeIndex: Int,
    modifier: Modifier = Modifier,
) {
    if (steps.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val reduced = LocalOpenUiReducedMotion.current
    val hairline = scheme.outlineVariant.copy(alpha = 0.48f)
    val pulseScale =
        if (reduced) {
            1f
        } else {
            val inf = rememberInfiniteTransition(label = "stepPulse")
            val v by inf.animateFloat(
                initialValue = 0.84f,
                targetValue = 1.18f,
                animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
                label = "stepPulseScale",
            )
            v
        }

    Column(modifier = modifier.fillMaxWidth()) {
        steps.forEachIndexed { idx, label ->
            val isDone = idx < activeIndex
            val isActive = idx == activeIndex
            val hasNext = idx < steps.lastIndex
            val lineFill by animateFloatAsState(
                targetValue = if (isDone) 1f else 0f,
                animationSpec = DeckOpenUiMotion.spatialStandard(reduced),
                label = "stepLine",
            )
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.width(20.dp).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isDone -> scheme.tertiary
                                        isActive -> scheme.primary.copy(alpha = 0.22f)
                                        else -> scheme.onSurface.copy(alpha = 0.055f)
                                    },
                                )
                                .border(
                                    1.5.dp,
                                    when {
                                        isDone -> scheme.tertiary
                                        isActive -> scheme.primary
                                        else -> hairline
                                    },
                                    CircleShape,
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            isDone -> OpenUiCheckGlyph(progress = 1f, color = scheme.onPrimary, size = 10.dp)
                            isActive ->
                                Box(
                                    Modifier
                                        .size(7.dp)
                                        .graphicsLayer {
                                            scaleX = pulseScale
                                            scaleY = pulseScale
                                        }
                                        .clip(CircleShape)
                                        .background(scheme.primary),
                                )
                        }
                    }
                    if (hasNext) {
                        Box(
                            modifier =
                                Modifier
                                    .width(2.dp)
                                    .weight(1f)
                                    .heightIn(min = 14.dp)
                                    .padding(vertical = 3.dp)
                                    .clip(CircleShape)
                                    .background(hairline),
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight(lineFill)
                                        .background(scheme.tertiary),
                            )
                        }
                    }
                }
                BasicText(
                    text = label,
                    modifier =
                        Modifier
                            .weight(1f)
                            .padding(bottom = if (hasNext) 10.dp else 0.dp),
                    style =
                        Mono.copy(
                            color = if (isDone || isActive) scheme.onSurface else scheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
