package dev.omalauncher.ui.home.openui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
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

@Composable
private fun openUiWarnColor(): Color {
    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    return if (light) Color(0xFFB45309) else Color(0xFFF5B95B)
}

@Composable
private fun openUiToneColor(tone: String?): Color {
    val scheme = MaterialTheme.colorScheme
    return when (tone?.lowercase(Locale.ROOT)) {
        "ok", "success", "positive" -> scheme.tertiary
        "warn", "warning" -> openUiWarnColor()
        "err", "error", "danger" -> scheme.error
        "accent", "primary" -> scheme.primary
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
        verticalArrangement = Arrangement.spacedBy(9.dp),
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
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            BasicText(
                title,
                style = Mono.copy(color = scheme.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                BasicText(
                    subtitle,
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.sp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!value.isNullOrBlank()) {
            BasicText(
                value,
                style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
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
            style = MonoCode.copy(color = openUiToneColor(tone), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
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
    val dotColor = if (status.isNullOrBlank()) null else openUiToneColor(status)

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(surfaceSub)
                .border(1.dp, hairline, shape)
                .padding(horizontal = 9.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        BasicText(
            label.uppercase(Locale.ROOT),
            style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 9.5.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (dotColor != null) {
                Box(Modifier.size(6.5.dp).clip(CircleShape).background(dotColor))
            }
            BasicText(
                value,
                style = Mono.copy(color = scheme.onSurface, fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        var i = 0
        while (i < children.size) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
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
    val qty = value.value
    val surfaceSub = scheme.onSurface.copy(alpha = 0.055f)
    val hairline = scheme.outlineVariant.copy(alpha = 0.48f)
    val subText =
        when {
            unitPrice != null -> "${formatOpenUiNumber(unitPrice * qty)}${suffix.orEmpty()}"
            !suffix.isNullOrBlank() -> "$qty$suffix"
            else -> null
        }

    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            BasicText(
                title,
                style = Mono.copy(color = scheme.onSurface, fontSize = 12.2.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subText != null) {
                BasicText(
                    subText,
                    style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.8.sp),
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
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !streaming && qty > min) {
                            value.value = (qty - 1).coerceAtLeast(min)
                        },
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    "−",
                    style = Mono.copy(color = if (qty > min) scheme.onSurface else scheme.onSurfaceVariant.copy(alpha = 0.45f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                )
            }
            BasicText(
                qty.toString(),
                modifier = Modifier.widthIn(min = 18.dp),
                style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.2.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                maxLines = 1,
            )
            Box(
                modifier =
                    Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !streaming && qty < max) {
                            value.value = (qty + 1).coerceAtMost(max)
                        },
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    "+",
                    style = Mono.copy(color = if (qty < max) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.45f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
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
    val scheme = MaterialTheme.colorScheme
    val streaming = LocalOpenUIIsStreaming.current
    val current = selected.value
    val surfaceSub = scheme.onSurface.copy(alpha = 0.055f)
    val hairline = scheme.outlineVariant.copy(alpha = 0.48f)
    val outerShape = RoundedCornerShape(11.dp)
    val innerShape = RoundedCornerShape(8.dp)

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(outerShape)
                .background(surfaceSub)
                .border(1.dp, hairline, outerShape)
                .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (opt in options) {
            val isSelected = opt == current
            val bg by animateColorAsState(
                targetValue = if (isSelected) scheme.primary.copy(alpha = 0.22f) else Color.Transparent,
                animationSpec = tween(150),
                label = "segBg",
            )
            val borderCol by animateColorAsState(
                targetValue = if (isSelected) scheme.primary.copy(alpha = 0.38f) else Color.Transparent,
                animationSpec = tween(150),
                label = "segBorder",
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
                animationSpec = tween(150),
                label = "segFg",
            )
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(innerShape)
                        .background(bg)
                        .border(1.dp, borderCol, innerShape)
                        .clickable(enabled = !streaming) {
                            if (selected.value != opt) {
                                selected.value = opt
                                onChange?.invoke()
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    opt,
                    style = Mono.copy(color = fg, fontSize = 11.2.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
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
    val isOn = checked.value
    val trackColor by animateColorAsState(
        targetValue = if (isOn) scheme.primary else scheme.onSurface.copy(alpha = 0.22f),
        animationSpec = tween(160),
        label = "swTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (isOn) 14.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 520f),
        label = "swThumb",
    )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = !streaming) {
                    checked.value = !isOn
                    onChange?.invoke()
                }
                .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        BasicText(
            label,
            modifier = Modifier.weight(1f).padding(end = 10.dp),
            style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.8.sp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier =
                Modifier
                    .size(width = 33.dp, height = 19.dp)
                    .clip(CircleShape)
                    .background(trackColor)
                    .padding(3.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier =
                    Modifier
                        .offset(x = thumbOffset)
                        .size(13.dp)
                        .clip(CircleShape)
                        .background(if (isOn) scheme.onPrimary else Color.White),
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
    val isOn = checked.value
    val shape = RoundedCornerShape(10.dp)
    val rowBg by animateColorAsState(
        targetValue = if (isOn) scheme.primary.copy(alpha = 0.11f) else scheme.onSurface.copy(alpha = 0.055f),
        animationSpec = tween(140),
        label = "chkBg",
    )
    val rowBorder by animateColorAsState(
        targetValue = if (isOn) scheme.primary.copy(alpha = 0.38f) else Color.Transparent,
        animationSpec = tween(140),
        label = "chkBorder",
    )
    val boxShape = RoundedCornerShape(5.dp)

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(rowBg)
                .border(1.dp, rowBorder, shape)
                .clickable(enabled = !streaming) {
                    checked.value = !isOn
                    onChange?.invoke()
                }
                .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(16.dp)
                    .clip(boxShape)
                    .background(if (isOn) scheme.primary else Color.Transparent)
                    .border(1.4.dp, if (isOn) scheme.primary else scheme.onSurfaceVariant, boxShape),
            contentAlignment = Alignment.Center,
        ) {
            if (isOn) {
                BasicText(
                    "✓",
                    style = Mono.copy(color = scheme.onPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                )
            }
        }
        BasicText(
            label,
            modifier = Modifier.weight(1f),
            style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.2.sp),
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
    val safeMin = min.toFloat()
    val safeMax = max.toFloat().coerceAtLeast(safeMin + 1f)
    val bound = value.value.toFloat().coerceIn(safeMin, safeMax)
    var dragging by remember { mutableStateOf<Float?>(null) }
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
                style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.4.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                "${formatOpenUiNumber(shown.toDouble())}${suffix.orEmpty()}",
                style = MonoCode.copy(color = scheme.primary, fontSize = 11.4.sp, fontWeight = FontWeight.SemiBold),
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
            modifier = Modifier.fillMaxWidth().height(28.dp),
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
    val maxVal = bars.maxOfOrNull { it.value }?.takeIf { it > 0.0 } ?: 1.0
    val peakIndex = bars.indices.maxByOrNull { bars[it].value } ?: 0
    val activeIdx = (selected.value ?: peakIndex).coerceIn(0, bars.lastIndex)
    val surfaceSub = scheme.onSurface.copy(alpha = 0.055f)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(76.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            bars.forEachIndexed { idx, point ->
                val isSelected = idx == activeIdx
                val ratio = (point.value / maxVal).toFloat().coerceIn(0.12f, 1f)
                val targetHeight = (54f * ratio).dp
                val barHeight by animateDpAsState(
                    targetValue = targetHeight,
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                    label = "barH",
                )
                val barColor by animateColorAsState(
                    targetValue = if (isSelected) scheme.primary else scheme.primary.copy(alpha = 0.30f),
                    animationSpec = tween(150),
                    label = "barC",
                )
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = !streaming) {
                                if (selected.value != idx) selected.value = idx
                            },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Canvas(Modifier.fillMaxWidth().height(barHeight)) {
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset.Zero,
                            size = Size(size.width, size.height),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                        )
                    }
                    BasicText(
                        point.label,
                        style =
                            MonoCode.copy(
                                color = if (isSelected) scheme.onSurface else scheme.onSurfaceVariant,
                                fontSize = 9.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            ),
                        maxLines = 1,
                    )
                }
            }
        }

        val current = bars[activeIdx]
        val captionLeft =
            if (!current.detail.isNullOrBlank()) "${current.label} · ${current.detail}" else current.label
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(surfaceSub)
                    .padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(
                captionLeft,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.2.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                "${formatOpenUiNumber(current.value)}${suffix.orEmpty()}",
                style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.4.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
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
    val pct = fraction.toFloat().coerceIn(0f, 1f)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(
                label,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                style = Mono.copy(color = scheme.onSurface, fontSize = 11.2.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                valueLabel,
                style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.8.sp),
                maxLines = 1,
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(3.5.dp)
                    .clip(CircleShape)
                    .background(scheme.onSurface.copy(alpha = 0.08f)),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth(pct)
                        .height(3.5.dp)
                        .clip(CircleShape)
                        .background(scheme.primary.copy(alpha = 0.74f)),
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
    val isRunning = running.value
    val left = seconds.value
    val step = stepSeconds.coerceAtLeast(30)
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
                .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(
                formatOpenUiTimer(left),
                style = MonoCode.copy(color = scheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold),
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
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !streaming && left > step) {
                                seconds.value = (left - step).coerceAtLeast(60)
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText("−", style = Mono.copy(color = scheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
                }
                Box(
                    modifier =
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !streaming && left < 7200) {
                                seconds.value = (left + step).coerceAtMost(7200)
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText("+", style = Mono.copy(color = scheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
                }
            }
        }
        val btnShape = RoundedCornerShape(11.dp)
        val tonal = isRunning
        Box(
            modifier =
                Modifier
                    .clip(btnShape)
                    .background(if (tonal) scheme.primary.copy(alpha = 0.16f) else scheme.primary)
                    .border(if (tonal) 1.dp else 0.dp, if (tonal) scheme.primary.copy(alpha = 0.36f) else Color.Transparent, btnShape)
                    .clickable(enabled = !streaming) {
                        running.value = !isRunning
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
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
    val tonal = emphasis.equals("tonal", ignoreCase = true)
    val shape = RoundedCornerShape(11.dp)
    val enabled = !streaming && !busy && action != null

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .alpha(if (busy) 0.72f else 1f)
                .clip(shape)
                .background(if (tonal) scheme.primary.copy(alpha = 0.16f) else scheme.primary)
                .border(if (tonal) 1.dp else 0.dp, if (tonal) scheme.primary.copy(alpha = 0.36f) else Color.Transparent, shape)
                .clickable(enabled = enabled) { action?.invoke() }
                .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = Mono.copy(color = if (tonal) scheme.primary else scheme.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold),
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
    val hairline = scheme.outlineVariant.copy(alpha = 0.48f)
    val btnShape = RoundedCornerShape(11.dp)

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
                        style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp),
                        maxLines = 1,
                    )
                }
                BasicText(
                    value,
                    style = MonoCode.copy(color = scheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier =
                    Modifier
                        .alpha(if (busy) 0.72f else 1f)
                        .clip(btnShape)
                        .background(scheme.primary)
                        .clickable(enabled = !streaming && !busy && action != null) { action?.invoke() }
                        .padding(horizontal = 14.dp, vertical = 8.5.dp),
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
