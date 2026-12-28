package dev.omalauncher.ui.home

import dev.omalauncher.ui.LocalReduceMotion
import androidx.compose.foundation.layout.heightIn
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.progressSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.voice.PlanStepStatus

internal fun summarizePlanProgress(steps: List<PlanStep>): Pair<Int, Int> {
    val done = steps.count { it.status == PlanStepStatus.Completed || it.status == PlanStepStatus.Skipped }
    return done to steps.size
}

internal fun defaultPlanExpanded(
    running: Boolean,
    steps: List<PlanStep>,
): Boolean {
    if (running) return true
    return steps.any { it.status == PlanStepStatus.Failed || it.status == PlanStepStatus.InProgress }
}

@Composable
internal fun DeckWorkflowStepperCard(
    steps: List<PlanStep>,
    running: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    shape: RoundedCornerShape,
    arrived: Boolean = false,
    modifier: Modifier = Modifier,
    fill: Color = LocalNothingSurfaceColors.current.cardFill,
    border: Color = LocalNothingSurfaceColors.current.border,
) {
    if (steps.isEmpty()) return
    val reduced = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val (done, total) = remember(steps) { summarizePlanProgress(steps) }
    val seenSteps = remember { if (arrived) hashSetOf() else steps.mapTo(hashSetOf()) { it.id } }
    val hasFailed = remember(steps) { steps.any { it.status == PlanStepStatus.Failed } }
    val allDone = done == total && !running && steps.any { it.status == PlanStepStatus.Completed }
    val activeStep = remember(steps) { steps.firstOrNull { it.status == PlanStepStatus.InProgress } }
    val progressTarget = if (total > 0) done.toFloat() / total.toFloat() else 0f
    val animatedProgressState =
        animateFloatAsState(
            targetValue = progressTarget,
            animationSpec = if (reduced) snap() else spring(dampingRatio = 0.84f, stiffness = 420f),
            label = "planProgress",
        )
    val accentTarget =
        when {
            hasFailed -> scheme.error
            allDone || !running -> ChatStyle.caption.color
            else -> scheme.primary
        }
    val accentCol by animateColorAsState(
        targetValue = accentTarget,
        animationSpec = tween(if (reduced) 0 else 160, easing = FastOutSlowInEasing),
        label = "planAccent",
    )
    val pulseState = rememberSharedPlanPulse(active = running && !reduced)

    Column(
        modifier
            .widthIn(max = 324.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(fill)
            .border(1.dp, border, shape),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .heightIn(min = 48.dp)
                .padding(ChatStyle.padding),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (running) PlanPulseDot(color = accentCol, pulseState = pulseState)
                    AnimatedContent(
                        targetState = allDone,
                        modifier = Modifier.weight(1f, fill = false),
                        transitionSpec = { fadeIn(tween(if (reduced) 0 else 120)) togetherWith fadeOut(tween(if (reduced) 0 else 120)) },
                        label = "planTitle",
                    ) { completed ->
                        BasicText(
                            stringResource(if (completed) R.string.deck_plan_done else R.string.deck_plan_title),
                            style = ChatStyle.title,
                        )
                    }
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(accentCol.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        BasicText(
                            "$done/$total",
                            style = MonoCode.copy(color = accentCol, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                    }
                }
                PlanChevronGlyph(color = scheme.onSurfaceVariant, flipped = expanded)
            }
            PlanProgressBar(
                progressState = animatedProgressState,
                trackColor = scheme.outlineVariant.copy(alpha = 0.45f),
                fillColor = accentCol,
            )
            AnimatedVisibility(
                visible = !expanded && running && activeStep != null,
                enter = if (reduced) EnterTransition.None else
                    expandVertically(
                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 480f),
                        expandFrom = Alignment.Top,
                    ) + fadeIn(tween(150, easing = FastOutSlowInEasing)),
                exit = if (reduced) ExitTransition.None else
                    shrinkVertically(
                        animationSpec = spring(dampingRatio = 0.90f, stiffness = 520f),
                        shrinkTowards = Alignment.Top,
                    ) + fadeOut(tween(100)),
            ) {
                val preview = activeStep?.detail?.takeIf { it.isNotBlank() } ?: activeStep?.label.orEmpty()
                if (preview.isNotEmpty()) {
                    BasicText(
                        typedReply(preview, seenSteps.add(activeStep?.id ?: steps.first().id)),
                        style = ChatStyle.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = if (reduced) EnterTransition.None else
                expandVertically(
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 440f),
                    expandFrom = Alignment.Top,
                ) + fadeIn(tween(160, easing = FastOutSlowInEasing)),
            exit = if (reduced) ExitTransition.None else
                shrinkVertically(
                    animationSpec = spring(dampingRatio = 0.90f, stiffness = 520f),
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(tween(110)),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 11.dp, end = 11.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                for ((idx, step) in steps.withIndex()) {
                    key(step.id, idx) {
                        PlanStepRow(
                            index = idx + 1,
                            step = step,
                            arrived = seenSteps.add(step.id),
                            pulseState = pulseState,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanStepRow(
    index: Int,
    step: PlanStep,
    arrived: Boolean,
    pulseState: State<Float>?,
) {
    val reduced = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    val labelTarget =
        when (step.status) {
            PlanStepStatus.Completed, PlanStepStatus.Skipped, PlanStepStatus.Pending -> ChatStyle.caption.color
            PlanStepStatus.InProgress -> scheme.onSurface
            PlanStepStatus.Failed -> scheme.error
        }
    val labelColor by animateColorAsState(
        targetValue = labelTarget,
        animationSpec = tween(if (reduced) 0 else 160, easing = FastOutSlowInEasing),
        label = "planStepLabel",
    )
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PlanStepBadge(index = index, status = step.status, pulseState = pulseState)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            BasicText(
                typedReply(step.label, arrived),
                style =
                    Mono.copy(
                        color = labelColor,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = if (step.status == PlanStepStatus.InProgress) FontWeight.SemiBold else FontWeight.Normal,
                        textDecoration = if (step.status == PlanStepStatus.Skipped) TextDecoration.LineThrough else TextDecoration.None,
                    ),
            )
            val detail = step.detail
            AnimatedVisibility(
                visible = step.status == PlanStepStatus.InProgress && !detail.isNullOrBlank(),
                enter = if (reduced) EnterTransition.None else
                    expandVertically(
                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 500f),
                        expandFrom = Alignment.Top,
                    ) + fadeIn(tween(140)),
                exit = if (reduced) ExitTransition.None else
                    shrinkVertically(
                        animationSpec = spring(dampingRatio = 0.90f, stiffness = 520f),
                        shrinkTowards = Alignment.Top,
                    ) + fadeOut(tween(100)),
            ) {
                if (!detail.isNullOrBlank()) {
                    BasicText(
                        typedReply(detail, arrived),
                        style = MonoCode.copy(color = scheme.primary, fontSize = 10.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanProgressBar(
    progressState: State<Float>,
    trackColor: Color,
    fillColor: Color,
) {
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(3.dp)
            .progressSemantics(progressState.value.coerceIn(0f, 1f)),
    ) {
        val radius = CornerRadius(size.height * 0.5f, size.height * 0.5f)
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = radius,
        )
        val fraction = progressState.value.coerceIn(0.02f, 1f)
        val fillW = (size.width * fraction).coerceAtLeast(size.height)
        drawRoundRect(
            color = fillColor,
            topLeft = Offset.Zero,
            size = Size(fillW, size.height),
            cornerRadius = radius,
        )
    }
}

@Composable
private fun rememberSharedPlanPulse(active: Boolean): State<Float>? {
    if (!active) return null
    val infinite = rememberInfiniteTransition(label = "planPulse")
    return infinite.animateFloat(
        initialValue = 0.34f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(680, easing = LinearEasing), RepeatMode.Reverse),
        label = "planPulseAlpha",
    )
}

@Composable
private fun PlanStepBadge(
    index: Int,
    status: PlanStepStatus,
    pulseState: State<Float>?,
) {
    val reduced = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    AnimatedContent(
        targetState = status,
        transitionSpec = {
            if (reduced) EnterTransition.None togetherWith ExitTransition.None
            else (fadeIn(tween(140, easing = FastOutSlowInEasing)) + scaleIn(tween(140, easing = FastOutSlowInEasing), initialScale = 0.78f)) togetherWith
                (fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.84f))
        },
        label = "planStepBadge",
    ) { current ->
        when (current) {
            PlanStepStatus.Completed ->
                Box(
                    Modifier
                        .padding(top = 1.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(scheme.tertiary.copy(alpha = 0.20f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(9.dp)) {
                        val w = size.width
                        val h = size.height
                        drawLine(scheme.tertiary, Offset(w * 0.14f, h * 0.54f), Offset(w * 0.42f, h * 0.80f), 1.7.dp.toPx(), StrokeCap.Round)
                        drawLine(scheme.tertiary, Offset(w * 0.42f, h * 0.80f), Offset(w * 0.88f, h * 0.22f), 1.7.dp.toPx(), StrokeCap.Round)
                    }
                }
            PlanStepStatus.Skipped ->
                Box(
                    Modifier
                        .padding(top = 1.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerHighest)
                        .border(0.8.dp, scheme.outlineVariant.copy(alpha = 0.7f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(8.dp)) {
                        val y = size.height * 0.5f
                        drawLine(
                            scheme.onSurfaceVariant.copy(alpha = 0.72f),
                            Offset(size.width * 0.16f, y),
                            Offset(size.width * 0.84f, y),
                            1.5.dp.toPx(),
                            StrokeCap.Round,
                        )
                    }
                }
            PlanStepStatus.InProgress ->
                Box(
                    Modifier
                        .padding(top = 1.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(scheme.primary.copy(alpha = 0.20f))
                        .border(1.dp, scheme.primary.copy(alpha = 0.55f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    PlanPulseDot(color = scheme.primary, pulseState = pulseState)
                }
            PlanStepStatus.Failed ->
                Box(
                    Modifier
                        .padding(top = 1.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(scheme.error.copy(alpha = 0.20f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(8.dp)) {
                        val w = size.width
                        val h = size.height
                        val s = 1.6.dp.toPx()
                        drawLine(scheme.error, Offset(w * 0.2f, h * 0.2f), Offset(w * 0.8f, h * 0.8f), s, StrokeCap.Round)
                        drawLine(scheme.error, Offset(w * 0.8f, h * 0.2f), Offset(w * 0.2f, h * 0.8f), s, StrokeCap.Round)
                    }
                }
            PlanStepStatus.Pending ->
                Box(
                    Modifier
                        .padding(top = 1.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerHighest)
                        .border(0.8.dp, scheme.outlineVariant, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        index.toString(),
                        style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 9.sp, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                    )
                }
        }
    }
}

@Composable
private fun PlanPulseDot(
    color: Color,
    pulseState: State<Float>?,
) {
    Canvas(Modifier.size(6.dp)) {
        val p = pulseState?.value ?: 1f
        val c = Offset(size.width * 0.5f, size.height * 0.5f)
        drawCircle(color = color.copy(alpha = 0.28f * p), radius = size.minDimension * 0.5f, center = c)
        drawCircle(color = color.copy(alpha = p), radius = size.minDimension * 0.32f, center = c)
    }
}

@Composable
private fun PlanChevronGlyph(
    color: Color,
    flipped: Boolean,
) {
    val rotationState =
        animateFloatAsState(
            targetValue = if (flipped) 180f else 0f,
            animationSpec = if (LocalReduceMotion.current) snap() else spring(dampingRatio = 0.82f, stiffness = 460f),
            label = "planChevron",
        )
    Canvas(
        Modifier
            .size(10.dp)
            .graphicsLayer { rotationZ = rotationState.value },
    ) {
        val u = size.width / 10f
        val s = 1.6f * u
        drawLine(color, Offset(2f * u, 3.5f * u), Offset(5f * u, 6.5f * u), s, StrokeCap.Round)
        drawLine(color, Offset(5f * u, 6.5f * u), Offset(8f * u, 3.5f * u), s, StrokeCap.Round)
    }
}
