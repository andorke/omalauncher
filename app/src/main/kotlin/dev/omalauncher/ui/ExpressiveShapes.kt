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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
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
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class ExpressiveIconShape(
    val id: String,
    @StringRes val labelRes: Int,
) {
    Circle("circle", R.string.style_shape_circle),
    Square("square", R.string.style_shape_square),
    Cookie4("cookie4", R.string.style_shape_cookie4),
    Cookie7("cookie7", R.string.style_shape_cookie7),
    Arch("arch", R.string.style_shape_arch),
    ;

    fun toShape(size: Dp): Shape =
        when (this) {
            Circle -> CircleShape
            Square -> RoundedCornerShape(size * 0.28f)
            Cookie4 -> COOKIE_4_SHAPE
            Cookie7 -> COOKIE_7_SHAPE
            Arch -> RoundedCornerShape(topStart = size * 0.5f, topEnd = size * 0.5f, bottomStart = size * 0.18f, bottomEnd = size * 0.18f)
        }

    fun startRadiusFraction(): Float =
        when (this) {
            Circle -> 0.50f
            Square -> 0.28f
            Cookie4 -> 0.40f
            Cookie7 -> 0.44f
            Arch -> 0.36f
        }

    companion object {
        val CHOICES: List<String> = entries.map { it.id }

        fun of(id: String?): ExpressiveIconShape = entries.firstOrNull { it.id == id } ?: Circle

        private fun cookiePath(
            size: Size,
            lobes: Int,
            depth: Float,
            phase: Float,
        ): Path {
            val path = Path()
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val maxR = minOf(cx, cy)
            val baseR = maxR * (1f - depth)
            val amp = maxR * depth
            val steps = lobes * 18
            for (i in 0..steps) {
                val theta = (2.0 * PI * i / steps).toFloat()
                val r = baseR + amp * cos(lobes * theta + phase)
                val x = cx + r * cos(theta)
                val y = cy + r * sin(theta)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            return path
        }

        private val COOKIE_4_SHAPE: Shape =
            GenericShape { size, _ ->
                addPath(cookiePath(size, lobes = 4, depth = 0.095f, phase = 0f))
            }

        private val COOKIE_7_SHAPE: Shape =
            GenericShape { size, _ ->
                addPath(cookiePath(size, lobes = 7, depth = 0.075f, phase = -PI.toFloat() * 0.5f))
            }
    }
}

@Composable
fun IconShapePickerRow(
    styleStore: StyleStore,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val current = ExpressiveIconShape.of(styleStore.style[Style.ICON_SHAPE])
    val scheme = MaterialTheme.colorScheme
    val nothing = LauncherStyle.isNothing
    val boxSize = if (compact) 28.dp else 34.dp
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                stringResource(R.string.style_icon_shape),
                style =
                    Mono.copy(
                        color = if (nothing) scheme.onSurfaceVariant else Palette.muted,
                        fontSize = if (compact) TextSize.Micro else TextSize.Body,
                    ),
            )
            BasicText(
                stringResource(current.labelRes),
                style =
                    (if (nothing) Display else Mono).copy(
                        color = if (nothing) scheme.primary else LauncherStyle.signalColor,
                        fontSize = if (compact) 11.sp else TextSize.Small,
                    ),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (shape in ExpressiveIconShape.entries) {
                val selected = shape == current
                val label = stringResource(shape.labelRes)
                val outline = shape.toShape(boxSize)
                val fill =
                    if (selected) {
                        if (nothing) scheme.primaryContainer else Palette.accent.copy(alpha = 0.25f)
                    } else {
                        if (nothing) scheme.surfaceContainerHigh else Palette.surface
                    }
                val stroke =
                    if (selected) {
                        if (nothing) scheme.primary else Palette.accent
                    } else {
                        if (nothing) scheme.outlineVariant else Palette.border
                    }
                Box(
                    Modifier
                        .size(boxSize)
                        .clip(outline)
                        .background(fill)
                        .border(if (selected) 1.6.dp else 1.dp, stroke, outline)
                        .semantics {
                            contentDescription = label
                            role = Role.RadioButton
                            this.selected = selected
                        }
                        .tactilePress(
                            onTap = { styleStore.update { it.with(Style.ICON_SHAPE, shape.id) } },
                            hapticOnTap = true,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Canvas(Modifier.size(6.dp)) {
                            drawCircle(stroke)
                        }
                    }
                }
            }
        }
    }
}
