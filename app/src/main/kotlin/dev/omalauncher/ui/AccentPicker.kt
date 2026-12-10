package dev.omalauncher.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.theme.LocalDotField
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.SystemAccent

@StringRes
fun accentLabelRes(id: String): Int =
    when (id) {
        "system" -> R.string.style_accent_system
        "aqua" -> R.string.style_accent_aqua
        "violet" -> R.string.style_accent_violet
        "sage" -> R.string.style_accent_sage
        "sand" -> R.string.style_accent_sand
        "red" -> R.string.style_accent_red
        "blue" -> R.string.style_accent_blue
        "rose" -> R.string.style_accent_rose
        "theme" -> R.string.style_accent_theme
        else -> R.string.style_accent_system
    }

@Composable
fun AccentSwatchRow(
    styleStore: StyleStore,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    showLabel: Boolean = true,
    onPicked: (() -> Unit)? = null,
) {
    val current = styleStore.style[Style.ACCENT_SOURCE]
    val isLight = Palette.effectiveIsLight
    val dotField = LocalDotField.current
    val scheme = MaterialTheme.colorScheme
    val nothing = LauncherStyle.isNothing
    val swatchSize: Dp = if (compact) 24.dp else 30.dp
    val ringColor = if (nothing) scheme.onSurface else Palette.foreground
    val currentLabel = stringResource(accentLabelRes(current))
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
    ) {
        if (showLabel) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    stringResource(R.string.style_accent_source),
                    style =
                        Mono.copy(
                            color = if (nothing) scheme.onSurfaceVariant else Palette.muted,
                            fontSize = if (compact) TextSize.Micro else TextSize.Body,
                        ),
                )
                BasicText(
                    currentLabel,
                    style =
                        (if (nothing) Display else Mono).copy(
                            color = if (nothing) scheme.primary else LauncherStyle.signalColor,
                            fontSize = if (compact) 11.sp else TextSize.Small,
                        ),
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (id in SystemAccent.CHOICES) {
                val selected = current == id
                val color =
                    SystemAccent.swatchColor(
                        id = id,
                        isLight = isLight,
                        systemDark = Palette.systemAccentDark,
                        systemLight = Palette.systemAccentLight,
                        themeAccent = Palette.accent,
                    )
                val spoken = stringResource(accentLabelRes(id))
                AccentSwatchDot(
                    id = id,
                    color = color,
                    selected = selected,
                    ringColor = ringColor,
                    size = swatchSize,
                    spoken = spoken,
                    onClick = {
                        styleStore.update { it.with(Style.ACCENT_SOURCE, id) }
                        dotField?.trigger(0.5f, 0.35f)
                        onPicked?.invoke()
                    },
                )
            }
        }
    }
}

@Composable
private fun AccentSwatchDot(
    id: String,
    color: Color,
    selected: Boolean,
    ringColor: Color,
    size: Dp,
    spoken: String,
    onClick: () -> Unit,
) {
    val outer = size + 6.dp
    Box(
        Modifier
            .size(outer)
            .clip(CircleShape)
            .then(if (selected) Modifier.border(1.5.dp, ringColor, CircleShape) else Modifier)
            .semantics {
                contentDescription = spoken
                role = Role.RadioButton
                this.selected = selected
            }
            .tactilePress(onTap = onClick, hapticOnTap = true),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size)) {
            val r = this.size.minDimension * 0.5f
            val center = Offset(this.size.width * 0.5f, this.size.height * 0.5f)
            if (id == "system") {
                drawArc(
                    color = color,
                    startAngle = -135f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset.Zero,
                    size = Size(this.size.width, this.size.height),
                )
                drawArc(
                    color = color.copy(alpha = 0.42f),
                    startAngle = 45f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset.Zero,
                    size = Size(this.size.width, this.size.height),
                )
                drawCircle(color = color, radius = r - 1.dp.toPx(), center = center, style = Stroke(1.2.dp.toPx()))
            } else {
                drawCircle(color = color, radius = r, center = center)
                if (id == "theme") {
                    drawCircle(
                        color = if (color.luminance() > 0.45f) Color(0xAA111216) else Color(0xAAFFFFFF),
                        radius = r * 0.56f,
                        center = center,
                        style = Stroke(1.3.dp.toPx()),
                    )
                }
            }
            if (selected) {
                val mark = if (color.luminance() > 0.45f) Color(0xFF111216) else Color(0xFFF6F7FA)
                val u = this.size.width / 24f
                val stroke = 2.1f * u
                drawLine(mark, Offset(7.2f * u, 12.2f * u), Offset(10.6f * u, 15.6f * u), stroke, StrokeCap.Round)
                drawLine(mark, Offset(10.6f * u, 15.6f * u), Offset(17.2f * u, 8.8f * u), stroke, StrokeCap.Round)
            }
        }
    }
}
