package dev.omalauncher.ui

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.theme.LocalDotField
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore

private data class SegmentOption(
    val id: String,
    @StringRes val labelRes: Int,
)

private val SURFACE_OPTIONS =
    listOf(
        SegmentOption(NothingSurface.Monet.id, R.string.style_surface_monet),
        SegmentOption(NothingSurface.Oled.id, R.string.style_surface_oled),
        SegmentOption(NothingSurface.Glass.id, R.string.style_surface_glass),
    )

private val THEME_MODE_OPTIONS =
    listOf(
        SegmentOption(ThemeMode.Auto.id, R.string.style_theme_mode_auto),
        SegmentOption(ThemeMode.Dark.id, R.string.style_theme_mode_dark),
        SegmentOption(ThemeMode.Light.id, R.string.style_theme_mode_light),
    )

@Composable
fun NothingLookPicker(
    styleStore: StyleStore,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val dotField = LocalDotField.current
    val nothing = LauncherStyle.isNothing
    val surfaceId = styleStore.style[Style.NOTHING_SURFACE]
    val modeId = styleStore.style[Style.THEME_MODE]

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
    ) {
        if (nothing) {
            SegmentedLookRow(
                titleRes = R.string.style_surface,
                options = SURFACE_OPTIONS,
                selectedId = surfaceId,
                compact = compact,
                onSelect = { id ->
                    if (id != surfaceId) {
                        styleStore.update { it.with(Style.NOTHING_SURFACE, id) }
                        dotField?.trigger(0.5f, 0.35f)
                    }
                },
            )
        }
        SegmentedLookRow(
            titleRes = R.string.style_theme_mode,
            options = THEME_MODE_OPTIONS,
            selectedId = modeId,
            compact = compact,
            onSelect = { id ->
                if (id != modeId) {
                    styleStore.update { it.with(Style.THEME_MODE, id) }
                    dotField?.trigger(0.5f, 0.35f)
                }
            },
        )
    }
}

@Composable
private fun SegmentedLookRow(
    @StringRes titleRes: Int,
    options: List<SegmentOption>,
    selectedId: String,
    compact: Boolean,
    onSelect: (String) -> Unit,
) {
    val nothing = LauncherStyle.isNothing
    val scheme = MaterialTheme.colorScheme
    val surfaces = LocalNothingSurfaceColors.current
    val reduceMotion = LocalReduceMotion.current
    val selectedIndex = options.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val selectedLabel = stringResource(options[selectedIndex].labelRes)
    val trackShape = RoundedCornerShape(NothingTokens.PillRadius)
    val trackHeight = if (compact) 32.dp else 38.dp
    val inset = 3.dp
    val trackBg = if (nothing) surfaces.cardFill else Palette.surface
    val trackBorder = if (nothing) surfaces.border else Palette.border
    val pillBg = if (nothing) surfaces.userBubbleFill else Palette.accent.copy(alpha = 0.24f)
    val pillBorder = if (nothing) surfaces.signal.copy(alpha = 0.35f) else Palette.accent
    val activeFg = if (nothing) surfaces.userBubbleFg else Palette.foreground
    val inactiveFg = if (nothing) scheme.onSurfaceVariant else Palette.muted

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 7.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                stringResource(titleRes),
                style =
                    Mono.copy(
                        color = inactiveFg,
                        fontSize = if (compact) TextSize.Micro else TextSize.Body,
                    ),
            )
            BasicText(
                selectedLabel,
                style =
                    (if (nothing) Display else Mono).copy(
                        color = if (nothing) surfaces.signal else LauncherStyle.signalColor,
                        fontSize = if (compact) 11.sp else TextSize.Small,
                    ),
            )
        }
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(trackShape)
                .background(trackBg, trackShape)
                .border(1.dp, trackBorder, trackShape)
                .padding(inset),
        ) {
            val count = options.size.coerceAtLeast(1)
            val slotW: Dp = maxWidth / count
            val pillOffset by animateDpAsState(
                targetValue = slotW * selectedIndex,
                animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.72f, stiffness = 520f),
                label = "lookPillOffset",
            )
            Box(
                Modifier
                    .offset(x = pillOffset)
                    .width(slotW)
                    .fillMaxHeight()
                    .clip(trackShape)
                    .background(pillBg, trackShape)
                    .border(1.dp, pillBorder, trackShape),
            )
            Row(Modifier.fillMaxWidth().fillMaxHeight()) {
                for (option in options) {
                    val isSelected = option.id == selectedId
                    val label = stringResource(option.labelRes)
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) activeFg else inactiveFg,
                        animationSpec = MotionSpecs.colorSpec(reduceMotion),
                        label = "lookSegFg",
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(trackShape)
                            .semantics {
                                role = Role.RadioButton
                                selected = isSelected
                            }
                            .tactilePress(
                                onTap = { onSelect(option.id) },
                                hapticOnTap = true,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(
                            label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style =
                                Mono.copy(
                                    color = textColor,
                                    fontSize = if (compact) 11.sp else TextSize.Small,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                        )
                    }
                }
            }
        }
    }
}
