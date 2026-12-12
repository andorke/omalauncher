package dev.omalauncher.ui.home.openui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

internal val LocalOpenUiReducedMotion = compositionLocalOf { false }

@Stable
internal class OpenUiRevealRegistry {
    private val revealed = HashSet<String>()

    fun isRevealed(key: String): Boolean = key in revealed

    fun markRevealed(key: String) {
        revealed += key
    }

    fun retainMessageIds(liveMessageIds: Set<String>) {
        if (revealed.isEmpty()) return
        val it = revealed.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            val msgId = entry.substringBefore(':', "")
            if (msgId.isNotEmpty() && msgId !in liveMessageIds) it.remove()
        }
    }

    fun clear() {
        revealed.clear()
    }
}

internal val LocalOpenUiRevealRegistry = compositionLocalOf<OpenUiRevealRegistry?> { null }
internal val LocalOpenUiBlockKey = compositionLocalOf { "" }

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
    if (!enabled) {
        this
    } else {
        this.then(OpenUiPressElement(interactionSource, pressedScale))
    }

private data class OpenUiPressElement(
    val interactionSource: MutableInteractionSource,
    val pressedScale: Float,
) : ModifierNodeElement<OpenUiPressNode>() {
    override fun create(): OpenUiPressNode = OpenUiPressNode(interactionSource, pressedScale)

    override fun update(node: OpenUiPressNode) {
        node.update(interactionSource, pressedScale)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "openUiPressable"
        properties["pressedScale"] = pressedScale
    }
}

private class OpenUiPressNode(
    private var interactionSource: MutableInteractionSource,
    private var pressedScale: Float,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private var collectJob: Job? = null
    private var animJob: Job? = null
    private var scaleAnim: Animatable<Float, AnimationVector1D>? = null
    private var currentScale = 1f

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        animJob?.cancel()
        animJob = null
        currentScale = 1f
    }

    fun update(
        nextSource: MutableInteractionSource,
        nextPressedScale: Float,
    ) {
        pressedScale = nextPressedScale
        if (interactionSource !== nextSource) {
            interactionSource = nextSource
            if (isAttached) {
                currentScale = 1f
                scaleAnim = null
                invalidateDraw()
                startCollecting()
            }
        }
    }

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob =
            coroutineScope.launch {
                var pressCount = 0
                interactionSource.interactions.collect { interaction ->
                    val before = pressCount > 0
                    when (interaction) {
                        is PressInteraction.Press -> pressCount++
                        is PressInteraction.Release, is PressInteraction.Cancel -> pressCount = (pressCount - 1).coerceAtLeast(0)
                    }
                    val after = pressCount > 0
                    if (before != after) {
                        animateScale(if (after) pressedScale else 1f)
                    }
                }
            }
    }

    private fun animateScale(target: Float) {
        val reduced = currentValueOf(LocalOpenUiReducedMotion)
        animJob?.cancel()
        if (reduced) {
            currentScale = 1f
            invalidateDraw()
            return
        }
        val anim = scaleAnim ?: Animatable(currentScale).also { scaleAnim = it }
        animJob =
            coroutineScope.launch {
                anim.animateTo(target, DeckOpenUiMotion.spatialSnappy(false)) {
                    currentScale = value
                    invalidateDraw()
                }
            }
    }

    override fun ContentDrawScope.draw() {
        val s = currentScale
        if (s == 1f) {
            drawContent()
        } else {
            scale(scaleX = s, scaleY = s, pivot = center) {
                this@draw.drawContent()
            }
        }
    }
}

@Composable
internal fun rememberLazyAnimatedColor(
    target: Color,
    reduced: Boolean,
    spec: FiniteAnimationSpec<Color>,
): Color {
    if (reduced) return target
    val initial = remember { target }
    val engaged = remember { BooleanArray(1) }
    if (!engaged[0] && target != initial) engaged[0] = true
    if (!engaged[0]) return target
    val anim = remember { androidx.compose.animation.Animatable(initial) }
    LaunchedEffect(target, spec) {
        anim.animateTo(target, spec)
    }
    return anim.value
}

@Composable
internal fun rememberLazyAnimatedFloatState(
    target: Float,
    reduced: Boolean,
    spec: FiniteAnimationSpec<Float>,
): State<Float> {
    if (reduced) {
        val staticState = remember { mutableFloatStateOf(target) }
        if (staticState.floatValue != target) staticState.floatValue = target
        return staticState
    }
    val initial = remember { target }
    val engaged = remember { BooleanArray(1) }
    if (!engaged[0] && target != initial) engaged[0] = true
    if (!engaged[0]) {
        return remember {
            object : State<Float> {
                override val value: Float get() = initial
            }
        }
    }
    val anim = remember { Animatable(initial) }
    LaunchedEffect(target, spec) {
        anim.animateTo(target, spec)
    }
    return anim.asState()
}

@Composable
internal fun rememberLazyAnimatedFloat(
    target: Float,
    reduced: Boolean,
    spec: FiniteAnimationSpec<Float>,
): Float = rememberLazyAnimatedFloatState(target, reduced, spec).value

@Composable
internal fun rememberLazyAnimatedDp(
    target: Dp,
    reduced: Boolean,
    spec: FiniteAnimationSpec<Dp>,
): Dp {
    if (reduced) return target
    val initial = remember { target }
    val engaged = remember { BooleanArray(1) }
    if (!engaged[0] && target != initial) engaged[0] = true
    if (!engaged[0]) return target
    val anim = remember { Animatable(initial, Dp.VectorConverter) }
    LaunchedEffect(target, spec) {
        anim.animateTo(target, spec)
    }
    return anim.value
}

internal fun canRollDigits(previous: String, next: String): Boolean =
    previous != next && next.length <= 12 && previous.length == next.length &&
        next.indices.all { i -> !next[i].isLetter() && (next[i] == previous[i] || (next[i].isDigit() && previous[i].isDigit())) }

@Composable
internal fun OpenUiOdometerText(
    text: String,
    direction: Int,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalOpenUiReducedMotion.current
    val tabular = style.copy(fontFeatureSettings = "tnum")
    var settled by remember { mutableStateOf(text) }
    if (reduced || !canRollDigits(settled, text) ||
        androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    ) {
        if (settled != text) SideEffect { settled = text }
        BasicText(text, modifier, style = tabular, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    val state = remember { MutableTransitionState(settled) }
    state.targetState = text
    val transition = rememberTransition(state, label = "priceDigits")
    if (state.isIdle && state.currentState == text) SideEffect { settled = text }
    Row(modifier.clearAndSetSemantics { contentDescription = text }) {
        text.forEachIndexed { index, symbol ->
            if (!symbol.isDigit()) {
                BasicText(symbol.toString(), style = tabular, maxLines = 1)
            } else {
                transition.AnimatedContent(
                    contentKey = { it[index] },
                    transitionSpec = {
                        val dir = if (direction >= 0) 1 else -1
                        ContentTransform(
                            targetContentEnter = slideInVertically(DeckOpenUiMotion.offsetStandard(false)) { it * dir } +
                                fadeIn(DeckOpenUiMotion.effectsFast(false)),
                            initialContentExit = slideOutVertically(DeckOpenUiMotion.offsetStandard(false)) { -it * dir } +
                                fadeOut(DeckOpenUiMotion.effectsFast(false)),
                            sizeTransform = null,
                        )
                    },
                ) { value ->
                    BasicText(value[index].toString(), style = tabular, maxLines = 1)
                }
            }
        }
    }
}

private val SlidingBarOuterShape = RoundedCornerShape(12.dp)
private val SlidingBarInnerShape = RoundedCornerShape(9.dp)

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
    val count = options.size
    val activeIdx = selectedIndex.coerceIn(0, options.lastIndex)
    val pillIndexState =
        rememberLazyAnimatedFloatState(
            target = activeIdx.toFloat(),
            reduced = reduced,
            spec = DeckOpenUiMotion.spatialStandard(false),
        )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(SlidingBarOuterShape)
                .background(surfaceSub)
                .border(1.dp, hairline, SlidingBarOuterShape)
                .padding(3.dp)
                .drawBehind {
                    val gapPx = 3.dp.toPx()
                    val slotW = ((size.width - gapPx * (count - 1)) / count).coerceAtLeast(0f)
                    if (slotW > 0f) {
                        val radius = CornerRadius(9.dp.toPx(), 9.dp.toPx())
                        val position = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) {
                        count - 1f - pillIndexState.value
                    } else pillIndexState.value
                    val topLeft = Offset(position * (slotW + gapPx), 0f)
                        val sz = Size(slotW, size.height)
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
            val fg =
                rememberLazyAnimatedColor(
                    target = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
                    reduced = reduced,
                    spec = DeckOpenUiMotion.effectsFast(false),
                )
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = 36.dp)
                        .openUiPressable(interaction, enabled = enabled)
                        .clip(SlidingBarInnerShape)
                        .semantics { selected = isSelected }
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
                    style = Mono.copy(color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, fontFeatureSettings = "tnum"),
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
    Spacer(
        modifier =
            modifier
                .size(size)
                .drawWithCache {
                    val full =
                        Path().apply {
                            moveTo(this@drawWithCache.size.width * 0.16f, this@drawWithCache.size.height * 0.54f)
                            lineTo(this@drawWithCache.size.width * 0.42f, this@drawWithCache.size.height * 0.78f)
                            lineTo(this@drawWithCache.size.width * 0.86f, this@drawWithCache.size.height * 0.24f)
                        }
                    val stroke = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val segment = Path()
                    var measure: PathMeasure? = null
                    onDrawBehind {
                        if (clamped <= 0.01f) return@onDrawBehind
                        if (clamped >= 0.999f) {
                            drawPath(path = full, color = color, style = stroke)
                            return@onDrawBehind
                        }
                        val pm = measure ?: PathMeasure().also { it.setPath(full, false); measure = it }
                        segment.reset()
                        pm.getSegment(0f, pm.length * clamped, segment, true)
                        drawPath(path = segment, color = color, style = stroke)
                    }
                },
    )
}

@Composable
internal fun OpenUiChevronGlyph(
    expanded: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalOpenUiReducedMotion.current
    val rotationState =
        rememberLazyAnimatedFloatState(
            target = if (expanded) 180f else 0f,
            reduced = reduced,
            spec = DeckOpenUiMotion.spatialStandard(false),
        )
    Spacer(
        modifier =
            modifier
                .size(16.dp)
                .graphicsLayer { rotationZ = rotationState.value }
                .drawWithCache {
                    val path =
                        Path().apply {
                            moveTo(size.width * 0.22f, size.height * 0.36f)
                            lineTo(size.width * 0.50f, size.height * 0.66f)
                            lineTo(size.width * 0.78f, size.height * 0.36f)
                        }
                    val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    onDrawBehind {
                        drawPath(path = path, color = color, style = stroke)
                    }
                },
    )
}

@Composable
internal fun OpenUiClearGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Spacer(
        modifier =
            modifier
                .size(14.dp)
                .drawBehind {
                    val pad = size.width * 0.25f
                    val stroke = 1.7.dp.toPx()
                    drawLine(color, Offset(pad, pad), Offset(size.width - pad, size.height - pad), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(color, Offset(size.width - pad, pad), Offset(pad, size.height - pad), strokeWidth = stroke, cap = StrokeCap.Round)
                },
    )
}

@Composable
internal fun OpenUiStatusShape(
    status: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val kind = status.lowercase(Locale.ROOT)
    Spacer(
        modifier =
            modifier
                .size(8.dp)
                .drawWithCache {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val diamond =
                        if (kind == "warn" || kind == "warning") {
                            Path().apply {
                                moveTo(cx, size.height * 0.08f)
                                lineTo(size.width * 0.92f, cy)
                                lineTo(cx, size.height * 0.92f)
                                lineTo(size.width * 0.08f, cy)
                                close()
                            }
                        } else {
                            null
                        }
                    val rectRadius = CornerRadius(1.8.dp.toPx(), 1.8.dp.toPx())
                    onDrawBehind {
                        when (kind) {
                            "warn", "warning" -> if (diamond != null) drawPath(diamond, color = color)
                            "err", "error", "danger" -> {
                                drawRoundRect(
                                    color = color,
                                    topLeft = Offset(size.width * 0.12f, size.height * 0.12f),
                                    size = Size(size.width * 0.76f, size.height * 0.76f),
                                    cornerRadius = rectRadius,
                                )
                            }
                            else -> drawCircle(color = color, radius = size.minDimension * 0.42f, center = Offset(cx, cy))
                        }
                    }
                },
    )
}

@Composable
internal fun OpenUiToneIcon(
    tone: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val kind = tone.lowercase(Locale.ROOT)
    Spacer(
        modifier =
            modifier
                .size(16.dp)
                .drawWithCache {
                    val strokeW = 1.6.dp.toPx()
                    val stroke = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val dotR = 1.dp.toPx()
                    val glyphPath =
                        when (kind) {
                            "ok", "success", "positive" ->
                                Path().apply {
                                    moveTo(size.width * 0.30f, size.height * 0.52f)
                                    lineTo(size.width * 0.45f, size.height * 0.67f)
                                    lineTo(size.width * 0.72f, size.height * 0.36f)
                                }
                            "warn", "warning" ->
                                Path().apply {
                                    moveTo(cx, size.height * 0.12f)
                                    lineTo(size.width * 0.90f, size.height * 0.86f)
                                    lineTo(size.width * 0.10f, size.height * 0.86f)
                                    close()
                                }
                            else -> null
                        }
                    onDrawBehind {
                        when (kind) {
                            "ok", "success", "positive" -> {
                                drawCircle(color = color, radius = size.minDimension * 0.42f, center = Offset(cx, cy), style = stroke)
                                if (glyphPath != null) drawPath(glyphPath, color = color, style = stroke)
                            }
                            "warn", "warning" -> {
                                if (glyphPath != null) drawPath(glyphPath, color = color, style = stroke)
                                drawLine(color, Offset(cx, size.height * 0.38f), Offset(cx, size.height * 0.60f), strokeWidth = strokeW, cap = StrokeCap.Round)
                                drawCircle(color, radius = dotR, center = Offset(cx, size.height * 0.74f))
                            }
                            "err", "error", "danger" -> {
                                drawCircle(color = color, radius = size.minDimension * 0.42f, center = Offset(cx, cy), style = stroke)
                                drawLine(color, Offset(cx, size.height * 0.30f), Offset(cx, size.height * 0.56f), strokeWidth = strokeW, cap = StrokeCap.Round)
                                drawCircle(color, radius = dotR, center = Offset(cx, size.height * 0.70f))
                            }
                            else -> {
                                drawCircle(color = color, radius = size.minDimension * 0.42f, center = Offset(cx, cy), style = stroke)
                                drawCircle(color, radius = dotR, center = Offset(cx, size.height * 0.32f))
                                drawLine(color, Offset(cx, size.height * 0.46f), Offset(cx, size.height * 0.70f), strokeWidth = strokeW, cap = StrokeCap.Round)
                            }
                        }
                    }
                },
    )
}
