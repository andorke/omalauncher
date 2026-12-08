package dev.omalauncher.ui.home.openui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.ui.Mono
import kotlinx.coroutines.launch
import java.util.Locale

internal val LocalOpenUiReducedMotion = compositionLocalOf { false }

internal object DeckOpenUiMotion {
    fun <T> spatialSnappy(reduced: Boolean): FiniteAnimationSpec<T> =
        if (reduced) snap() else spring(dampingRatio = 0.72f, stiffness = 700f)

    fun <T> spatialStandard(reduced: Boolean): FiniteAnimationSpec<T> =
        if (reduced) snap() else spring(dampingRatio = 0.78f, stiffness = 460f)

    fun <T> spatialExpressive(reduced: Boolean): FiniteAnimationSpec<T> =
        if (reduced) snap() else spring(dampingRatio = 0.68f, stiffness = 340f)

    fun <T> effectsFast(reduced: Boolean): FiniteAnimationSpec<T> =
        if (reduced) snap() else spring(dampingRatio = 1.0f, stiffness = 900f)

    fun <T> effectsStandard(reduced: Boolean): FiniteAnimationSpec<T> =
        if (reduced) snap() else spring(dampingRatio = 1.0f, stiffness = 480f)

    fun sizeExpressive(reduced: Boolean): FiniteAnimationSpec<IntSize> =
        if (reduced) snap() else spring(dampingRatio = 0.74f, stiffness = 360f)

    fun offsetStandard(reduced: Boolean): FiniteAnimationSpec<IntOffset> =
        if (reduced) snap() else spring(dampingRatio = 0.80f, stiffness = 460f)
}

internal fun isSystemReducedMotion(context: Context): Boolean =
    runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

internal fun Modifier.openUiPressable(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.965f,
): Modifier =
    composed {
        val reduced = LocalOpenUiReducedMotion.current
        val pressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (enabled && pressed && !reduced) pressedScale else 1f,
            animationSpec = DeckOpenUiMotion.spatialSnappy(reduced),
            label = "openUiPressScale",
        )
        graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    }

@Composable
internal fun OpenUiOdometerText(
    text: String,
    direction: Int,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalOpenUiReducedMotion.current
    if (reduced) {
        BasicText(
            text = text,
            modifier = modifier,
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }
    AnimatedContent(
        targetState = text,
        modifier = modifier,
        transitionSpec = {
            val dir = if (direction >= 0) 1 else -1
            ContentTransform(
                targetContentEnter =
                    slideInVertically(DeckOpenUiMotion.offsetStandard(false)) { h -> (h * 0.65f * dir).toInt() } +
                        fadeIn(DeckOpenUiMotion.effectsFast(false)),
                initialContentExit =
                    slideOutVertically(DeckOpenUiMotion.offsetStandard(false)) { h -> (-h * 0.55f * dir).toInt() } +
                        fadeOut(DeckOpenUiMotion.effectsFast(false)),
            )
        },
        label = "openUiOdometer",
    ) { shown ->
        BasicText(
            text = shown,
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun OpenUiSlidingTabBar(
    options: List<String>,
    selectedIndex: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val reduced = LocalOpenUiReducedMotion.current
    val haptic = LocalHapticFeedback.current
    val surfaceSub = scheme.onSurface.copy(alpha = 0.055f)
    val hairline = scheme.outlineVariant.copy(alpha = 0.48f)
    val pillFill = scheme.primary.copy(alpha = 0.22f)
    val pillBorder = scheme.primary.copy(alpha = 0.38f)
    val outerShape = RoundedCornerShape(12.dp)
    val innerShape = RoundedCornerShape(9.dp)
    val activeIdx = selectedIndex.coerceIn(0, options.lastIndex)

    val slotBounds = remember(options.size) { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val pillX = remember { Animatable(0f) }
    val pillW = remember { Animatable(0f) }
    var initialized by remember(options.size) { mutableStateOf(false) }

    val target = slotBounds[activeIdx]
    LaunchedEffect(target, reduced) {
        if (target == null || target.second <= 0f) return@LaunchedEffect
        if (!initialized || reduced) {
            pillX.snapTo(target.first)
            pillW.snapTo(target.second)
            initialized = true
        } else {
            val spec = DeckOpenUiMotion.spatialStandard<Float>(false)
            launch { pillX.animateTo(target.first, spec) }
            launch { pillW.animateTo(target.second, spec) }
        }
    }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(outerShape)
                .background(surfaceSub)
                .border(1.dp, hairline, outerShape)
                .padding(3.dp)
                .drawBehind {
                    val w = pillW.value
                    if (w > 0f) {
                        val radius = CornerRadius(9.dp.toPx(), 9.dp.toPx())
                        val topLeft = Offset(pillX.value, 0f)
                        val sz = Size(w, size.height)
                        drawRoundRect(color = pillFill, topLeft = topLeft, size = sz, cornerRadius = radius)
                        drawRoundRect(
                            color = pillBorder,
                            topLeft = topLeft,
                            size = sz,
                            cornerRadius = radius,
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }
                },
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEachIndexed { idx, opt ->
            val isSelected = idx == activeIdx
            val interaction = remember { MutableInteractionSource() }
            val fg by animateColorAsState(
                targetValue = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
                animationSpec = DeckOpenUiMotion.effectsFast(reduced),
                label = "slideSegFg",
            )
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = 36.dp)
                        .onGloballyPositioned { coords ->
                            slotBounds[idx] = coords.positionInParent().x to coords.size.width.toFloat()
                        }
                        .openUiPressable(interaction, enabled = enabled)
                        .clip(innerShape)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            enabled = enabled,
                        ) {
                            if (idx != activeIdx) {
                                runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                onSelect(idx)
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = opt,
                    style = Mono.copy(color = fg, fontSize = 11.4.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun OpenUiCheckGlyph(
    progress: Float,
    color: Color,
    size: Dp = 11.dp,
    strokeWidth: Dp = 1.9.dp,
    modifier: Modifier = Modifier,
) {
    val clamped = progress.coerceIn(0f, 1f)
    Canvas(modifier = modifier.size(size)) {
        if (clamped <= 0.01f) return@Canvas
        val full =
            Path().apply {
                moveTo(this@Canvas.size.width * 0.16f, this@Canvas.size.height * 0.54f)
                lineTo(this@Canvas.size.width * 0.42f, this@Canvas.size.height * 0.78f)
                lineTo(this@Canvas.size.width * 0.86f, this@Canvas.size.height * 0.24f)
            }
        val segment = Path()
        val measure = PathMeasure()
        measure.setPath(full, false)
        measure.getSegment(0f, measure.length * clamped, segment, true)
        drawPath(
            path = segment,
            color = color,
            style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
internal fun OpenUiChevronGlyph(
    expanded: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalOpenUiReducedMotion.current
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = DeckOpenUiMotion.spatialStandard(reduced),
        label = "chevRot",
    )
    Canvas(
        modifier =
            modifier
                .size(16.dp)
                .graphicsLayer { rotationZ = rotation },
    ) {
        val path =
            Path().apply {
                moveTo(size.width * 0.22f, size.height * 0.36f)
                lineTo(size.width * 0.50f, size.height * 0.66f)
                lineTo(size.width * 0.78f, size.height * 0.36f)
            }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
internal fun OpenUiClearGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(14.dp)) {
        val pad = size.width * 0.25f
        val stroke = 1.7.dp.toPx()
        drawLine(color, Offset(pad, pad), Offset(size.width - pad, size.height - pad), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(size.width - pad, pad), Offset(pad, size.height - pad), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
internal fun OpenUiStatusShape(
    status: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val kind = status.lowercase(Locale.ROOT)
    Canvas(modifier = modifier.size(8.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        when (kind) {
            "warn", "warning" -> {
                val p =
                    Path().apply {
                        moveTo(cx, size.height * 0.08f)
                        lineTo(size.width * 0.92f, cy)
                        lineTo(cx, size.height * 0.92f)
                        lineTo(size.width * 0.08f, cy)
                        close()
                    }
                drawPath(p, color = color)
            }
            "err", "error", "danger" -> {
                val r = 1.8.dp.toPx()
                drawRoundRect(
                    color = color,
                    topLeft = Offset(size.width * 0.12f, size.height * 0.12f),
                    size = Size(size.width * 0.76f, size.height * 0.76f),
                    cornerRadius = CornerRadius(r, r),
                )
            }
            else -> {
                drawCircle(color = color, radius = size.minDimension * 0.42f, center = Offset(cx, cy))
            }
        }
    }
}

@Composable
internal fun OpenUiToneIcon(
    tone: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val kind = tone.lowercase(Locale.ROOT)
    Canvas(modifier = modifier.size(16.dp)) {
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val cx = size.width / 2f
        val cy = size.height / 2f
        when (kind) {
            "ok", "success", "positive" -> {
                drawCircle(color = color, radius = size.minDimension * 0.42f, center = Offset(cx, cy), style = stroke)
                val check =
                    Path().apply {
                        moveTo(size.width * 0.30f, size.height * 0.52f)
                        lineTo(size.width * 0.45f, size.height * 0.67f)
                        lineTo(size.width * 0.72f, size.height * 0.36f)
                    }
                drawPath(check, color = color, style = stroke)
            }
            "warn", "warning" -> {
                val tri =
                    Path().apply {
                        moveTo(cx, size.height * 0.12f)
                        lineTo(size.width * 0.90f, size.height * 0.86f)
                        lineTo(size.width * 0.10f, size.height * 0.86f)
                        close()
                    }
                drawPath(tri, color = color, style = stroke)
                drawLine(color, Offset(cx, size.height * 0.38f), Offset(cx, size.height * 0.60f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(color, radius = 1.dp.toPx(), center = Offset(cx, size.height * 0.74f))
            }
            "err", "error", "danger" -> {
                drawCircle(color = color, radius = size.minDimension * 0.42f, center = Offset(cx, cy), style = stroke)
                drawLine(color, Offset(cx, size.height * 0.30f), Offset(cx, size.height * 0.56f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(color, radius = 1.dp.toPx(), center = Offset(cx, size.height * 0.70f))
            }
            else -> {
                drawCircle(color = color, radius = size.minDimension * 0.42f, center = Offset(cx, cy), style = stroke)
                drawCircle(color, radius = 1.dp.toPx(), center = Offset(cx, size.height * 0.32f))
                drawLine(color, Offset(cx, size.height * 0.46f), Offset(cx, size.height * 0.70f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}
