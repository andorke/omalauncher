package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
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
    modifier: Modifier = Modifier,
) {
    if (steps.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val (done, total) = remember(steps) { summarizePlanProgress(steps) }
    val hasFailed = steps.any { it.status == PlanStepStatus.Failed }
    val allDone = total > 0 && done == total && !running && !hasFailed
    val activeStep = remember(steps) { steps.firstOrNull { it.status == PlanStepStatus.InProgress } }
    val progressTarget = if (total > 0) done.toFloat() / total.toFloat() else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = progressTarget,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
        label = "planProgress",
    )
    val accentCol =
        when {
            hasFailed -> scheme.error
            allDone -> scheme.tertiary
            else -> scheme.primary
        }
    val shape = RoundedCornerShape(15.dp)
    val bg = lerp(scheme.surfaceContainerLow, scheme.primaryContainer, if (running) 0.14f else 0.08f)
    val borderCol = lerp(scheme.outlineVariant, accentCol, if (running || hasFailed) 0.48f else 0.30f)

    Column(
        modifier
            .widthIn(max = 324.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(1.dp, borderCol, shape),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 11.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (running) {
                        PlanPulseDot(accentCol)
                    } else {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(accentCol))
                    }
                    BasicText(
                        stringResource(if (allDone) R.string.deck_plan_done else R.string.deck_plan_title),
                        style = Mono.copy(color = scheme.onSurface, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                    )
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
            if (!expanded && running && activeStep != null) {
                BasicText(
                    activeStep.detail?.takeIf { it.isNotBlank() } ?: activeStep.label,
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(scheme.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(animatedProgress.coerceIn(0.02f, 1f))
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(accentCol),
                )
            }
        }

        if (expanded) {
            val reveal = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                reveal.animateTo(1f, tween(150, easing = FastOutSlowInEasing))
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val p = reveal.value
                        alpha = p
                        translationY = (1f - p) * -4.dp.toPx()
                    }
                    .padding(start = 11.dp, end = 11.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                for ((idx, step) in steps.withIndex()) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PlanStepBadge(index = idx + 1, status = step.status)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            val labelColor =
                                when (step.status) {
                                    PlanStepStatus.Completed -> scheme.onSurfaceVariant
                                    PlanStepStatus.Skipped -> scheme.onSurfaceVariant.copy(alpha = 0.60f)
                                    PlanStepStatus.InProgress -> scheme.onSurface
                                    PlanStepStatus.Failed -> scheme.error
                                    PlanStepStatus.Pending -> scheme.onSurfaceVariant.copy(alpha = 0.78f)
                                }
                            BasicText(
                                step.label,
                                style =
                                    Mono.copy(
                                        color = labelColor,
                                        fontSize = 11.5.sp,
                                        lineHeight = 15.5.sp,
                                        fontWeight = if (step.status == PlanStepStatus.InProgress) FontWeight.SemiBold else FontWeight.Normal,
                                        textDecoration = if (step.status == PlanStepStatus.Skipped) TextDecoration.LineThrough else TextDecoration.None,
                                    ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val detail = step.detail
                            if (step.status == PlanStepStatus.InProgress && !detail.isNullOrBlank()) {
                                BasicText(
                                    detail,
                                    style = MonoCode.copy(color = scheme.primary, fontSize = 10.sp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanStepBadge(
    index: Int,
    status: PlanStepStatus,
) {
    val scheme = MaterialTheme.colorScheme
    when (status) {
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
                PlanPulseDot(scheme.primary)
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

@Composable
private fun PlanPulseDot(color: Color) {
    val infinite = rememberInfiniteTransition(label = "planDot")
    val pulse =
        infinite.animateFloat(
            initialValue = 0.32f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(680, easing = LinearEasing), RepeatMode.Reverse),
            label = "planDotPulse",
        )
    Canvas(Modifier.size(6.dp)) {
        val p = pulse.value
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
    Canvas(Modifier.size(10.dp)) {
        val u = size.width / 10f
        val s = 1.6f * u
        if (flipped) {
            drawLine(color, Offset(2f * u, 6.5f * u), Offset(5f * u, 3.5f * u), s, StrokeCap.Round)
            drawLine(color, Offset(5f * u, 3.5f * u), Offset(8f * u, 6.5f * u), s, StrokeCap.Round)
        } else {
            drawLine(color, Offset(2f * u, 3.5f * u), Offset(5f * u, 6.5f * u), s, StrokeCap.Round)
            drawLine(color, Offset(5f * u, 6.5f * u), Offset(8f * u, 3.5f * u), s, StrokeCap.Round)
        }
    }
}
