package dev.omalauncher.ui.home.openui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected as optionSelected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openui.annotations.OpenUIComponent
import com.openui.annotations.OpenUIModel
import com.openui.compose.LocalOpenUIIsStreaming
import com.openui.compose.OpenUIActionPlan
import com.openui.compose.OpenUIBinding
import com.openui.compose.OpenUIChildren
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import kotlinx.coroutines.delay
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal val LocalDeckOpenUiBusy = compositionLocalOf { false }

private val ActionButtonShape = RoundedCornerShape(11.dp)

@Composable
internal fun openUiWarnColor(): Color {
    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    return if (light) Color(0xFFB45309) else Color(0xFFF5B95B)
}

@Composable
internal fun openUiToneColor(tone: String?): Color {
    val scheme = MaterialTheme.colorScheme
    return when (tone?.lowercase(Locale.ROOT)) {
        "ok", "success", "positive" -> scheme.tertiary
        "warn", "warning" -> openUiWarnColor()
        "err", "error", "danger" -> scheme.error
        "accent", "primary", "info" -> scheme.primary
        "muted" -> scheme.onSurfaceVariant
        else -> scheme.onSurface
    }
}

internal fun formatOpenUiNumber(value: Double): String {
    val symbols =
        DecimalFormatSymbols(Locale.US).apply {
            groupingSeparator = ' '
            decimalSeparator = '.'
        }
    val rounded = value.roundToInt().toDouble()
    val fmt =
        if (abs(value - rounded) < 0.005) {
            DecimalFormat("#,##0", symbols)
        } else {
            DecimalFormat("#,##0.##", symbols)
        }
    return fmt.format(value)
}

internal fun formatOpenUiTimer(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

@OpenUIComponent
@Composable
fun Stack(
    children: OpenUIChildren,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        children()
    }
}

@OpenUIComponent
@Composable
fun ListRow(
    title: String,
    subtitle: String? = null,
    value: String? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = if (value != null) 8.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                title,
                style = Mono.copy(color = scheme.onSurface, fontSize = 12.6.sp, fontWeight = FontWeight.Medium),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                BasicText(
                    subtitle,
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.2.sp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!value.isNullOrBlank()) {
            BasicText(
                value,
                style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.8.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
        }
    }
}

@OpenUIComponent
@Composable
fun KeyVal(
    label: String,
    value: String,
    tone: String? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        BasicText(
            label,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            style = Mono.copy(color = scheme.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        BasicText(
            value,
            style = MonoCode.copy(color = openUiToneColor(tone), fontSize = 11.8.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}

@OpenUIComponent
@Composable
fun MetricTile(
    label: String,
    value: String,
    status: String? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val surfaceSub = scheme.onSurface.copy(alpha = 0.055f)
    val hairline = scheme.outlineVariant.copy(alpha = 0.48f)
    val shape = RoundedCornerShape(11.dp)
    val statusTone = status?.takeIf { it.isNotBlank() }
    val indicatorColor = statusTone?.let { openUiToneColor(it) }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(surfaceSub)
                .border(1.dp, hairline, shape)
                .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        BasicText(
            label.uppercase(Locale.ROOT),
            style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (statusTone != null && indicatorColor != null) {
                OpenUiStatusShape(status = statusTone, color = indicatorColor)
            }
            OpenUiOdometerText(
                text = value,
                direction = 1,
                style = MonoCode.copy(color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold),
            )
        }
    }
}

@OpenUIComponent
@Composable
fun MetricGrid(
    children: OpenUIChildren,
    columns: Int = 2,
    modifier: Modifier = Modifier,
) {
    val cols = columns.coerceIn(1, 3)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        var i = 0
        while (i < children.size) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (c in 0 until cols) {
                    val idx = i + c
                    if (idx < children.size) {
                        Box(Modifier.weight(1f)) {
                            children[idx].Content(Modifier.fillMaxWidth())
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            i += cols
        }
    }
}

@OpenUIComponent
@Composable
fun StepperRow(
    title: String,
    value: OpenUIBinding<Int>,
    unitPrice: Double? = null,
    min: Int = 0,
    max: Int = 99,
    suffix: String? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val haptic = LocalHapticFeedback.current
    val qty = value.value
    var direction by remember { mutableIntStateOf(1) }
    val minusInteraction = remember { MutableInteractionSource() }
    val plusInteraction = remember { MutableInteractionSource() }
    val surfaceSub = scheme.onSurface.copy(alpha = 0.055f)
    val hairline = scheme.outlineVariant.copy(alpha = 0.48f)
    val subText =
        when {
            unitPrice != null -> "${formatOpenUiNumber(unitPrice * qty)}${suffix.orEmpty()}"
            !suffix.isNullOrBlank() -> "$qty$suffix"
            else -> null
        }

    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                title,
                style = Mono.copy(color = scheme.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subText != null) {
                BasicText(
                    subText,
                    style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 11.2.sp),
                    maxLines = 1,
                )
            }
        }
        Row(
            modifier =
                Modifier
                    .clip(CircleShape)
                    .background(surfaceSub)
                    .border(1.dp, hairline, CircleShape)
                    .padding(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(34.dp)
                        .openUiPressable(minusInteraction, enabled = !streaming && qty > min, pressedScale = 0.90f)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = minusInteraction,
                            indication = null,
                            enabled = !streaming && qty > min,
                        ) {
                            direction = -1
                            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                            value.value = (qty - 1).coerceAtLeast(min)
                        },
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    "−",
                    style = Mono.copy(color = if (qty > min) scheme.onSurface else scheme.onSurfaceVariant.copy(alpha = 0.45f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                )
            }
            OpenUiOdometerText(
                text = qty.toString(),
                direction = direction,
                modifier = Modifier.widthIn(min = 24.dp),
                style = MonoCode.copy(color = scheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
            )
            Box(
                modifier =
                    Modifier
                        .size(34.dp)
                        .openUiPressable(plusInteraction, enabled = !streaming && qty < max, pressedScale = 0.90f)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = plusInteraction,
                            indication = null,
                            enabled = !streaming && qty < max,
                        ) {
                            direction = 1
                            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                            value.value = (qty + 1).coerceAtMost(max)
                        },
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    "+",
                    style = Mono.copy(color = if (qty < max) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.45f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

@OpenUIComponent
@Composable
fun SegmentedControl(
    options: List<String>,
    selected: OpenUIBinding<String>,
    onChange: OpenUIActionPlan? = null,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    val streaming = LocalOpenUIIsStreaming.current
    val current = selected.value
    val activeIdx = options.indexOf(current).let { if (it >= 0) it else 0 }
    OpenUiSlidingTabBar(
        options = options,
        selectedIndex = activeIdx,
        enabled = !streaming,
        onSelect = { idx ->
            val opt = options[idx]
            if (selected.value != opt) {
                selected.value = opt
                onChange?.invoke()
            }
        },
        modifier = modifier,
    )
}

@OpenUIComponent
@Composable
fun SwitchRow(
    label: String,
    checked: OpenUIBinding<Boolean>,
    onChange: OpenUIActionPlan? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val reduced = LocalOpenUiReducedMotion.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val isOn = checked.value
    val isLight = scheme.surface.luminance() > 0.5f

    val trackColor =
        rememberLazyAnimatedColor(
            target = if (isOn) scheme.primary else scheme.onSurface.copy(alpha = if (isLight) 0.20f else 0.24f),
            reduced = reduced,
            spec = DeckOpenUiMotion.effectsFast(false),
        )
    val trackBorder =
        rememberLazyAnimatedColor(
            target = if (isOn) scheme.primary else scheme.outlineVariant.copy(alpha = 0.55f),
            reduced = reduced,
            spec = DeckOpenUiMotion.effectsFast(false),
        )
    val thumbOffset =
        rememberLazyAnimatedDp(
            target = if (isOn) 18.dp else 0.dp,
            reduced = reduced,
            spec = DeckOpenUiMotion.spatialSnappy(false),
        )
    val thumbColor =
        rememberLazyAnimatedColor(
            target = if (isOn) scheme.onPrimary else if (isLight) scheme.surface else scheme.onSurface,
            reduced = reduced,
            spec = DeckOpenUiMotion.effectsFast(false),
        )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = !streaming,
                ) {
                    runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    checked.value = !isOn
                    onChange?.invoke()
                }
                .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        BasicText(
            label,
            modifier = Modifier.weight(1f).padding(end = 10.dp),
            style = Mono.copy(color = scheme.onSurface, fontSize = 12.sp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier =
                Modifier
                    .size(width = 42.dp, height = 24.dp)
                    .openUiPressable(interaction, enabled = !streaming, pressedScale = 0.94f)
                    .clip(CircleShape)
                    .background(trackColor)
                    .border(1.dp, trackBorder, CircleShape)
                    .padding(3.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier =
                    Modifier
                        .offset(x = thumbOffset)
                        .size(width = 16.dp, height = 16.dp)
                        .clip(CircleShape)
                        .background(thumbColor),
            )
        }
    }
}

@OpenUIComponent
@Composable
fun CheckRow(
    label: String,
    checked: OpenUIBinding<Boolean>,
    onChange: OpenUIActionPlan? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val reduced = LocalOpenUiReducedMotion.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val isOn = checked.value
    val shape = RoundedCornerShape(11.dp)
    val rowBg =
        rememberLazyAnimatedColor(
            target = if (isOn) scheme.primary.copy(alpha = 0.12f) else scheme.onSurface.copy(alpha = 0.055f),
            reduced = reduced,
            spec = DeckOpenUiMotion.effectsFast(false),
        )
    val rowBorder =
        rememberLazyAnimatedColor(
            target = if (isOn) scheme.primary.copy(alpha = 0.38f) else Color.Transparent,
            reduced = reduced,
            spec = DeckOpenUiMotion.effectsFast(false),
        )
    val checkProgress =
        rememberLazyAnimatedFloat(
            target = if (isOn) 1f else 0f,
            reduced = reduced,
            spec = DeckOpenUiMotion.spatialSnappy(false),
        )
    val boxScale =
        rememberLazyAnimatedFloat(
            target = if (isOn) 1.04f else 1f,
            reduced = reduced,
            spec = DeckOpenUiMotion.spatialSnappy(false),
        )
    val boxShape = RoundedCornerShape(6.dp)

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .openUiPressable(interaction, enabled = !streaming)
                .clip(shape)
                .background(rowBg)
                .border(1.dp, rowBorder, shape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = !streaming,
                ) {
                    runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    checked.value = !isOn
                    onChange?.invoke()
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(18.dp)
                    .then(
                        if (boxScale != 1f) {
                            Modifier.graphicsLayer {
                                scaleX = boxScale
                                scaleY = boxScale
                            }
                        } else {
                            Modifier
                        },
                    )
                    .clip(boxShape)
                    .background(if (isOn) scheme.primary else Color.Transparent)
                    .border(1.5.dp, if (isOn) scheme.primary else scheme.onSurfaceVariant, boxShape),
            contentAlignment = Alignment.Center,
        ) {
            OpenUiCheckGlyph(progress = checkProgress, color = scheme.onPrimary)
        }
        BasicText(
            label,
            modifier = Modifier.weight(1f),
            style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.5.sp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OpenUIComponent
@Composable
fun SliderRow(
    label: String,
    min: Double,
    max: Double,
    value: OpenUIBinding<Double>,
    step: Double? = null,
    suffix: String? = null,
    onChange: OpenUIActionPlan? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val haptic = LocalHapticFeedback.current
    val safeMin = min.toFloat()
    val safeMax = max.toFloat().coerceAtLeast(safeMin + 1f)
    val bound = value.value.toFloat().coerceIn(safeMin, safeMax)
    var dragging by remember { mutableStateOf<Float?>(null) }
    var lastSnapped by remember { mutableStateOf(bound) }
    val shown = dragging ?: bound
    val stepsCount =
        if (step != null && step > 0.0) {
            (((safeMax - safeMin) / step.toFloat()).roundToInt() - 1).coerceIn(0, 100)
        } else {
            0
        }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(
                label,
                style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.6.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                "${formatOpenUiNumber(shown.toDouble())}${suffix.orEmpty()}",
                style = MonoCode.copy(color = scheme.primary, fontSize = 11.8.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
        }
        Slider(
            value = shown,
            onValueChange = { next ->
                val snapped =
                    if (step != null && step > 0.0) {
                        val s = step.toFloat()
                        (((next - safeMin) / s).roundToInt() * s + safeMin).coerceIn(safeMin, safeMax)
                    } else {
                        next.coerceIn(safeMin, safeMax)
                    }
                if (step != null && step > 0.0 && abs(snapped - lastSnapped) > 0.001f) {
                    lastSnapped = snapped
                    runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                }
                dragging = snapped
                value.value = snapped.toDouble()
            },
            onValueChangeFinished = {
                dragging = null
                onChange?.invoke()
            },
            valueRange = safeMin..safeMax,
            steps = stepsCount,
            enabled = !streaming,
            colors =
                SliderDefaults.colors(
                    thumbColor = scheme.primary,
                    activeTrackColor = scheme.primary,
                    inactiveTrackColor = scheme.onSurface.copy(alpha = 0.14f),
                ),
            modifier = Modifier.fillMaxWidth().height(34.dp),
        )
    }
}

@OpenUIModel
data class BarPoint(
    val label: String,
    val value: Double,
    val detail: String? = null,
)

@OpenUIComponent
@Composable
fun BarChart(
    bars: List<BarPoint>,
    selected: OpenUIBinding<Int?>,
    suffix: String? = null,
    modifier: Modifier = Modifier,
) {
    if (bars.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val reduced = LocalOpenUiReducedMotion.current
    val haptic = LocalHapticFeedback.current
    val maxVal = bars.maxOfOrNull { it.value }?.takeIf { it > 0.0 } ?: 1.0
    val peakIndex = bars.indices.maxByOrNull { bars[it].value } ?: 0
    val activeIdx = (selected.value ?: peakIndex).coerceIn(0, bars.lastIndex)
    val revealRegistry = LocalOpenUiRevealRegistry.current
    val revealKey = "${LocalOpenUiBlockKey.current}:bar:${bars.size}"
    val alreadyRevealed = reduced || (revealRegistry?.isRevealed(revealKey) == true)
    val revealProgress = remember(revealKey, alreadyRevealed) { Animatable(if (alreadyRevealed) 1f else 0f) }
    val surfaceSub = scheme.onSurface.copy(alpha = 0.055f)

    LaunchedEffect(revealKey, alreadyRevealed) {
        if (!alreadyRevealed) {
            revealRegistry?.markRevealed(revealKey)
            revealProgress.animateTo(1f, DeckOpenUiMotion.spatialStandard(false))
        }
    }

    val initialActiveIdx = remember { activeIdx }
    val captionAnimated = remember { BooleanArray(1) }
    if (!captionAnimated[0] && activeIdx != initialActiveIdx) captionAnimated[0] = true

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(84.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            val totalBars = bars.size.coerceAtLeast(1)
            bars.forEachIndexed { idx, point ->
                val isSelected = idx == activeIdx
                val ratio = (point.value / maxVal).toFloat().coerceIn(0.14f, 1f)
                val barColor =
                    rememberLazyAnimatedColor(
                        target = if (isSelected) scheme.primary else scheme.primary.copy(alpha = 0.28f),
                        reduced = reduced,
                        spec = DeckOpenUiMotion.effectsFast(false),
                    )
                val barScale =
                    rememberLazyAnimatedFloat(
                        target = if (isSelected && !reduced) 1.04f else 1f,
                        reduced = reduced,
                        spec = DeckOpenUiMotion.spatialSnappy(false),
                    )
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(7.dp))
                            .semantics { optionSelected = isSelected }
                            .clickable(enabled = !streaming) {
                                if (selected.value != idx) {
                                    runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                    selected.value = idx
                                }
                            },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Canvas(
                        Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .then(
                                if (barScale != 1f) {
                                    Modifier.graphicsLayer { scaleX = barScale }
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        val p = revealProgress.value
                        val staggered =
                            if (p >= 0.999f || totalBars <= 1) {
                                1f
                            } else {
                                val start = (idx.toFloat() / totalBars.toFloat()) * 0.45f
                                ((p - start) / (1f - start)).coerceIn(0f, 1f)
                            }
                        val minPx = 4.dp.toPx()
                        val targetPx = size.height * ratio
                        val barH = (minPx + (targetPx - minPx) * staggered).coerceIn(minPx, size.height)
                        val r = 7.dp.toPx()
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(0f, size.height - barH),
                            size = Size(size.width, barH),
                            cornerRadius = CornerRadius(r, r),
                        )
                    }
                    BasicText(
                        point.label,
                        style =
                            MonoCode.copy(
                                color = if (isSelected) scheme.onSurface else scheme.onSurfaceVariant,
                                fontSize = 10.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            ),
                        maxLines = 1,
                    )
                }
            }
        }

        @Composable
        fun RenderBarCaption(idx: Int) {
            val current = bars[idx.coerceIn(0, bars.lastIndex)]
            val captionLeft =
                if (!current.detail.isNullOrBlank()) "${current.label} · ${current.detail}" else current.label
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(surfaceSub)
                        .clickable(enabled = !streaming && bars.size > 1) {
                            selected.value = (activeIdx + 1) % bars.size
                            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                        }
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    captionLeft,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.5.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    "${formatOpenUiNumber(current.value)}${suffix.orEmpty()}",
                    style = MonoCode.copy(color = scheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
        }

        if (!captionAnimated[0] || reduced) {
            RenderBarCaption(activeIdx)
        } else {
            val transitionState = remember { MutableTransitionState(initialActiveIdx) }
            transitionState.targetState = activeIdx
            val transition = rememberTransition(transitionState, label = "barCapSlide")
            transition.AnimatedContent(
                transitionSpec = {
                    val dir = if (targetState >= initialState) 1 else -1
                    ContentTransform(
                        targetContentEnter =
                            slideInHorizontally(DeckOpenUiMotion.offsetStandard(false)) { w -> (w * 0.08f * dir).toInt() } +
                                fadeIn(DeckOpenUiMotion.effectsFast(false)),
                        initialContentExit =
                            slideOutHorizontally(DeckOpenUiMotion.offsetStandard(false)) { w -> (-w * 0.08f * dir).toInt() } +
                                fadeOut(DeckOpenUiMotion.effectsFast(false)),
                    )
                },
            ) { idx ->
                RenderBarCaption(idx)
            }
        }
    }
}

@OpenUIComponent
@Composable
fun ShareBar(
    label: String,
    valueLabel: String,
    fraction: Double,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduced = LocalOpenUiReducedMotion.current
    val pct =
        rememberLazyAnimatedFloat(
            target = fraction.toFloat().coerceIn(0f, 1f),
            reduced = reduced,
            spec = DeckOpenUiMotion.spatialStandard(false),
        )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(
                label,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                style = Mono.copy(color = scheme.onSurface, fontSize = 11.5.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                valueLabel,
                style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 11.2.sp),
                maxLines = 1,
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(scheme.onSurface.copy(alpha = 0.08f)),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth(pct)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(scheme.primary.copy(alpha = 0.78f)),
            )
        }
    }
}

@OpenUIComponent
@Composable
fun TimerRow(
    seconds: OpenUIBinding<Int>,
    running: OpenUIBinding<Boolean>,
    stepSeconds: Int = 300,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val haptic = LocalHapticFeedback.current
    val isRunning = running.value
    val left = seconds.value
    val step = stepSeconds.coerceAtLeast(30)
    val minusInteraction = remember { MutableInteractionSource() }
    val plusInteraction = remember { MutableInteractionSource() }
    val ctaInteraction = remember { MutableInteractionSource() }
    val surfaceSub = scheme.onSurface.copy(alpha = 0.055f)
    val hairline = scheme.outlineVariant.copy(alpha = 0.48f)

    LaunchedEffect(isRunning) {
        if (!isRunning) return@LaunchedEffect
        while (running.value && seconds.value > 0) {
            delay(1000L)
            val next = (seconds.value - 1).coerceAtLeast(0)
            seconds.value = next
            if (next == 0) running.value = false
        }
    }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(
                formatOpenUiTimer(left),
                style = MonoCode.copy(color = scheme.onSurface, fontSize = 16.5.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
            Row(
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .background(surfaceSub)
                        .border(1.dp, hairline, CircleShape)
                        .padding(2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(34.dp)
                            .openUiPressable(minusInteraction, enabled = !streaming && left > step, pressedScale = 0.90f)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = minusInteraction,
                                indication = null,
                                enabled = !streaming && left > step,
                            ) {
                                runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                seconds.value = (left - step).coerceAtLeast(60)
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText("−", style = Mono.copy(color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
                }
                Box(
                    modifier =
                        Modifier
                            .size(34.dp)
                            .openUiPressable(plusInteraction, enabled = !streaming && left < 7200, pressedScale = 0.90f)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = plusInteraction,
                                indication = null,
                                enabled = !streaming && left < 7200,
                            ) {
                                runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                seconds.value = (left + step).coerceAtMost(7200)
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText("+", style = Mono.copy(color = scheme.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
                }
            }
        }
        val btnShape = RoundedCornerShape(11.dp)
        val tonal = isRunning
        Box(
            modifier =
                Modifier
                    .heightIn(min = 40.dp)
                    .openUiPressable(ctaInteraction, enabled = !streaming)
                    .clip(btnShape)
                    .background(if (tonal) scheme.primary.copy(alpha = 0.16f) else scheme.primary)
                    .border(if (tonal) 1.dp else 0.dp, if (tonal) scheme.primary.copy(alpha = 0.36f) else Color.Transparent, btnShape)
                    .clickable(
                        interactionSource = ctaInteraction,
                        indication = null,
                        enabled = !streaming,
                    ) {
                        runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                        running.value = !isRunning
                    }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                stringResource(if (isRunning) R.string.deck_openui_pause else R.string.deck_openui_start),
                style = Mono.copy(color = if (tonal) scheme.primary else scheme.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
        }
    }
}

@OpenUIComponent
@Composable
fun ActionButton(
    label: String,
    action: OpenUIActionPlan? = null,
    emphasis: String? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val busy = LocalDeckOpenUiBusy.current
    val reduced = LocalOpenUiReducedMotion.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val kind = emphasis?.lowercase(Locale.ROOT)
    val enabled = !streaming && !busy && action != null
    val shape = ActionButtonShape
    val bg =
        when (kind) {
            "tonal" -> scheme.primary.copy(alpha = 0.16f)
            "ghost" -> scheme.onSurface.copy(alpha = 0.055f)
            "danger" -> scheme.error.copy(alpha = 0.14f)
            else -> scheme.primary
        }
    val borderColor =
        when (kind) {
            "tonal" -> scheme.primary.copy(alpha = 0.36f)
            "ghost" -> scheme.outlineVariant.copy(alpha = 0.48f)
            "danger" -> scheme.error.copy(alpha = 0.38f)
            else -> Color.Transparent
        }
    val fg =
        when (kind) {
            "tonal" -> scheme.primary
            "ghost" -> scheme.onSurface
            "danger" -> scheme.error
            else -> scheme.onPrimary
        }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .openUiPressable(interaction, enabled = enabled)
                .alpha(if (busy) 0.72f else 1f)
                .clip(shape)
                .background(bg)
                .border(if (borderColor != Color.Transparent) 1.dp else 0.dp, borderColor, shape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                ) {
                    runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                    action?.invoke()
                }
                .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = Mono.copy(color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OpenUIComponent
@Composable
fun ActionFooter(
    label: String,
    value: String,
    buttonLabel: String,
    action: OpenUIActionPlan? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val busy = LocalDeckOpenUiBusy.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val hairline = scheme.outlineVariant.copy(alpha = 0.48f)
    val btnShape = RoundedCornerShape(11.dp)
    val enabled = !streaming && !busy && action != null
    var lastValue by remember { mutableStateOf(value) }
    var rollDir by remember { mutableIntStateOf(1) }
    if (value != lastValue) {
        val prevNum = lastValue.filter { it.isDigit() || it == '.' || it == '-' }.toDoubleOrNull()
        val nextNum = value.filter { it.isDigit() || it == '.' || it == '-' }.toDoubleOrNull()
        rollDir = if (prevNum != null && nextNum != null && nextNum < prevNum) -1 else 1
        lastValue = value
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(hairline))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                if (label.isNotBlank()) {
                    BasicText(
                        label,
                        style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.sp),
                        maxLines = 1,
                    )
                }
                OpenUiOdometerText(
                    text = value,
                    direction = rollDir,
                    style = MonoCode.copy(color = scheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.Bold),
                )
            }
            Box(
                modifier =
                    Modifier
                        .heightIn(min = 40.dp)
                        .openUiPressable(interaction, enabled = enabled)
                        .alpha(if (busy) 0.72f else 1f)
                        .clip(btnShape)
                        .background(scheme.primary)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            enabled = enabled,
                        ) {
                            runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                            action?.invoke()
                        }
                        .padding(horizontal = 15.dp, vertical = 9.5.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    buttonLabel,
                    style = Mono.copy(color = scheme.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
        }
    }
}
