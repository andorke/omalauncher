package dev.omalauncher.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.assistant.AssistantTask
import dev.omalauncher.assistant.CardActionOutcome
import dev.omalauncher.assistant.ReadyHelpSummary
import dev.omalauncher.assistant.ScheduledTimeParser
import dev.omalauncher.assistant.TaskBlockReason
import dev.omalauncher.assistant.TaskCardAction
import dev.omalauncher.assistant.TaskCoordinator
import dev.omalauncher.assistant.TaskDelivery
import dev.omalauncher.assistant.TaskStatus

private val SheetCardShape = RoundedCornerShape(18.dp)
private val SheetInnerShape = RoundedCornerShape(12.dp)
private val TaskCardShape = RoundedCornerShape(14.dp)

@Composable
fun ReadyHelpIndicatorChip(
    summary: ReadyHelpSummary,
    totalTasks: Int,
    needsBackgroundOptIn: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val count = if (summary.totalActionable > 0) summary.totalActionable else totalTasks
    val label =
        when {
            needsBackgroundOptIn -> stringResource(R.string.assistant_tasks_enable_bg_cta)
            count > 0 -> stringResource(R.string.assistant_tasks_badge, count)
            else -> stringResource(R.string.assistant_tasks_chip_idle)
        }
    val cd = stringResource(R.string.assistant_tasks_badge_cd)
    val highlight = summary.totalActionable > 0 || needsBackgroundOptIn
    val bg by animateColorAsState(
        targetValue = if (highlight) scheme.primaryContainer else scheme.surfaceContainerHigh,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "readyHelpChipBg",
    )
    val fg by animateColorAsState(
        targetValue = if (highlight) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "readyHelpChipFg",
    )
    Box(
        modifier =
            modifier
                .semantics { contentDescription = cd }
                .clip(CircleShape)
                .background(bg)
                .border(1.dp, scheme.outlineVariant, CircleShape)
                .clickable(onClick = onClick)
                .animateContentSize(animationSpec = spring(dampingRatio = 0.86f, stiffness = 480f))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = TextStyle(color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantTaskSheet(
    coordinator: TaskCoordinator,
    linuxAvailable: Boolean,
    onContinueTask: (String) -> Unit,
    onEnableBackgroundAndCheck: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = coordinator.uiState
    val scheme = MaterialTheme.colorScheme
    val nowMs = remember(state) { System.currentTimeMillis() }
    var openedResultText by remember { mutableStateOf<Pair<String, String>?>(null) }
    var noticeRes by remember { mutableStateOf<Int?>(null) }

    val visibleTasks =
        remember(state, nowMs) {
            state.tasks.values
                .filter { TaskDelivery.isCardVisible(it, state.presentations[it.taskId], nowMs) }
                .sortedWith(compareBy<AssistantTask>({ it.isTerminal }, { it.status == TaskStatus.Paused }, { -it.updatedAtMs }))
        }
    val needsBackgroundOptIn =
        remember(state) {
            !state.settings.backgroundEnabled &&
                state.tasks.values.any { !it.isTerminal && it.scope.allowBackground }
        }

    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(max = 500.dp),
        shape = SheetCardShape,
        color = scheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    text = stringResource(R.string.assistant_tasks_title),
                    style = TextStyle(color = scheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                )
                val closeCd = stringResource(R.string.assistant_tasks_close_cd)
                Box(
                    modifier =
                        Modifier
                            .semantics { contentDescription = closeCd }
                            .clip(CircleShape)
                            .background(scheme.surfaceContainerHighest)
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    BasicText(
                        text = stringResource(R.string.assistant_tasks_action_cancel),
                        style = TextStyle(color = scheme.onSurfaceVariant, fontSize = 12.sp),
                    )
                }
            }

            AnimatedVisibility(
                visible = needsBackgroundOptIn,
                enter = expandVertically(spring(dampingRatio = 0.86f, stiffness = 460f), expandFrom = Alignment.Top) + fadeIn(tween(150)),
                exit = shrinkVertically(spring(dampingRatio = 0.90f, stiffness = 500f), shrinkTowards = Alignment.Top) + fadeOut(tween(110)),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(SheetInnerShape)
                            .background(scheme.primaryContainer)
                            .clickable(onClick = onEnableBackgroundAndCheck)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BasicText(
                            text = stringResource(R.string.assistant_tasks_enable_bg_cta),
                            style = TextStyle(color = scheme.onPrimaryContainer, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        )
                        BasicText(
                            text = stringResource(R.string.assistant_tasks_background_hint),
                            style = TextStyle(color = scheme.onPrimaryContainer, fontSize = 11.sp),
                        )
                    }
                }
            }

            if (!linuxAvailable) {
                BasicText(
                    text = stringResource(R.string.assistant_tasks_linux_unavailable),
                    style = TextStyle(color = scheme.onSurfaceVariant, fontSize = 12.sp),
                )
            }

            AnimatedVisibility(
                visible = noticeRes != null,
                enter = expandVertically(spring(dampingRatio = 0.88f, stiffness = 480f), expandFrom = Alignment.Top) + fadeIn(tween(140)),
                exit = shrinkVertically(spring(dampingRatio = 0.90f, stiffness = 500f), shrinkTowards = Alignment.Top) + fadeOut(tween(100)),
            ) {
                noticeRes?.let { resId ->
                    BasicText(
                        text = stringResource(resId),
                        style = TextStyle(color = scheme.primary, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    )
                }
            }

            AnimatedVisibility(
                visible = openedResultText != null,
                enter = expandVertically(spring(dampingRatio = 0.86f, stiffness = 460f), expandFrom = Alignment.Top) + fadeIn(tween(150)),
                exit = shrinkVertically(spring(dampingRatio = 0.90f, stiffness = 500f), shrinkTowards = Alignment.Top) + fadeOut(tween(110)),
            ) {
                openedResultText?.let { (title, text) ->
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(SheetInnerShape)
                                .background(scheme.surfaceContainer)
                                .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BasicText(
                            text = title,
                            style = TextStyle(color = scheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        )
                        BasicText(
                            text = text,
                            style = TextStyle(color = scheme.onSurfaceVariant, fontSize = 12.sp),
                        )
                    }
                }
            }

            if (visibleTasks.isEmpty()) {
                BasicText(
                    text = stringResource(R.string.assistant_tasks_empty),
                    style = TextStyle(color = scheme.onSurfaceVariant, fontSize = 13.sp),
                )
            } else {
                for (task in visibleTasks) {
                    key(task.taskId) {
                        TaskItemCard(
                        task = task,
                        linuxAvailable = linuxAvailable,
                        onAccept = { coordinator.acceptCandidate(task.taskId, allowWebResearch = true, allowBackground = true) },
                        onOpenResult = {
                            when (val outcome = coordinator.handleCardAction(TaskCardAction.OpenResult(task.taskId, task.revision))) {
                                is CardActionOutcome.ResultOpened -> {
                                    noticeRes = null
                                    val body =
                                        if (outcome.artifactTexts.isNotEmpty()) {
                                            outcome.artifactTexts.entries.joinToString("\n\n") { (path, content) -> "$path\n$content" }
                                        } else {
                                            outcome.task.result?.summary.orEmpty()
                                        }
                                    openedResultText = outcome.task.title to body
                                }
                                is CardActionOutcome.ArtifactMissing -> {
                                    openedResultText = null
                                    noticeRes = R.string.assistant_tasks_result_missing
                                }
                                else -> Unit
                            }
                        },
                        onCheckNow = {
                            when (coordinator.handleCardAction(TaskCardAction.ContinueTask(task.taskId, task.revision))) {
                                is CardActionOutcome.ReadyToContinue -> {
                                    noticeRes = null
                                    if (linuxAvailable) onContinueTask(task.taskId)
                                }
                                is CardActionOutcome.StaleTask -> {
                                    noticeRes = R.string.assistant_tasks_stale_notice
                                }
                                else -> Unit
                            }
                        },
                        onPause = { coordinator.pauseTask(task.taskId) },
                        onResume = { coordinator.resumeTask(task.taskId) },
                        onDone = { coordinator.markAlreadyDone(task.taskId) },
                        onCancel = { coordinator.cancelTask(task.taskId) },
                        onDelete = { coordinator.deleteTask(task.taskId) },
                        onLater = { coordinator.snoozeCard(task.taskId) },
                        onHideCard = { coordinator.hideCard(task.taskId) },
                        )
                    }
                }
            }

            BasicText(
                text = stringResource(R.string.assistant_tasks_settings_heading),
                style = TextStyle(color = scheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            )
            SettingToggleRow(
                title = stringResource(R.string.assistant_tasks_background_toggle),
                hint = stringResource(R.string.assistant_tasks_background_hint),
                checked = state.settings.backgroundEnabled,
                onCheckedChange = { enabled ->
                    if (enabled) onEnableBackgroundAndCheck() else coordinator.setBackgroundEnabled(false, linuxAvailable)
                },
            )
            SettingToggleRow(
                title = stringResource(R.string.assistant_tasks_notifications_toggle),
                hint = stringResource(R.string.assistant_tasks_notifications_hint),
                checked = state.settings.notificationsEnabled,
                onCheckedChange = { enabled -> coordinator.setNotificationsEnabled(enabled) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskItemCard(
    task: AssistantTask,
    linuxAvailable: Boolean,
    onAccept: () -> Unit,
    onOpenResult: () -> Unit,
    onCheckNow: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onLater: () -> Unit,
    onHideCard: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(TaskCardShape)
                .background(scheme.surfaceContainer)
                .border(1.dp, scheme.outlineVariant, TaskCardShape)
                .animateContentSize(animationSpec = spring(dampingRatio = 0.86f, stiffness = 460f))
                .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                text = task.title,
                modifier = Modifier.weight(1f),
                style = TextStyle(color = scheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                text = stringResource(statusLabelRes(task.status)),
                style = TextStyle(color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Medium),
            )
        }
        task.scheduledAtMs?.let { triggerMs ->
            val nowMs = remember(triggerMs) { System.currentTimeMillis() }
            val formatted = remember(triggerMs, nowMs) { ScheduledTimeParser.formatLocalTime(triggerMs, nowMs) }
            BasicText(
                text =
                    if (task.waitingForUnlock) {
                        stringResource(R.string.device_control_sched_waiting_unlock)
                    } else {
                        stringResource(R.string.device_control_sched_badge, formatted)
                    },
                style = TextStyle(color = scheme.tertiary, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        task.result?.summary?.takeIf { it.isNotBlank() }?.let { summary ->
            BasicText(
                text = summary,
                style = TextStyle(color = scheme.onSurface, fontSize = 12.sp),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (task.status == TaskStatus.Blocked && task.blockReason != TaskBlockReason.NONE) {
            val detail = task.blockDetail?.takeIf { it.isNotBlank() } ?: task.blockReason.name
            BasicText(
                text = stringResource(R.string.assistant_tasks_blocked_reason, detail),
                style = TextStyle(color = scheme.error, fontSize = 11.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (task.status == TaskStatus.Candidate) {
                ActionPill(stringResource(R.string.assistant_tasks_action_accept), onAccept)
            }
            if (task.result != null) {
                ActionPill(stringResource(R.string.assistant_tasks_action_open_result), onOpenResult)
            }
            if (task.isAccepted && task.status != TaskStatus.Paused && linuxAvailable) {
                val runLabel =
                    if (task.isScheduledDispatch) {
                        stringResource(R.string.device_control_sched_run_now)
                    } else {
                        stringResource(R.string.assistant_tasks_action_check_now)
                    }
                ActionPill(runLabel, onCheckNow)
            }
            if (task.status == TaskStatus.Paused) {
                ActionPill(stringResource(R.string.assistant_tasks_action_resume), onResume)
            } else if (!task.isTerminal) {
                ActionPill(stringResource(R.string.assistant_tasks_action_pause), onPause)
            }
            if (!task.isTerminal) {
                ActionPill(stringResource(R.string.assistant_tasks_action_done), onDone)
                ActionPill(stringResource(R.string.assistant_tasks_action_later), onLater)
                ActionPill(stringResource(R.string.assistant_tasks_action_hide_card), onHideCard)
                ActionPill(stringResource(R.string.assistant_tasks_action_cancel), onCancel)
            }
            ActionPill(stringResource(R.string.assistant_tasks_action_delete), onDelete)
        }
    }
}

@Composable
private fun ActionPill(
    label: String,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier =
            Modifier
                .clip(CircleShape)
                .background(scheme.surfaceContainerHighest)
                .clickable(onClick = onClick)
                .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        BasicText(
            text = label,
            style = TextStyle(color = scheme.onSurface, fontSize = 11.sp, fontWeight = FontWeight.Medium),
        )
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                text = title,
                style = TextStyle(color = scheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium),
            )
            BasicText(
                text = hint,
                style = TextStyle(color = scheme.onSurfaceVariant, fontSize = 11.sp),
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun statusLabelRes(status: TaskStatus): Int =
    when (status) {
        TaskStatus.Candidate -> R.string.assistant_tasks_status_candidate
        TaskStatus.Ready -> R.string.assistant_tasks_status_ready
        TaskStatus.Waiting -> R.string.assistant_tasks_status_waiting
        TaskStatus.NeedsInput -> R.string.assistant_tasks_status_needs_input
        TaskStatus.Blocked -> R.string.assistant_tasks_status_blocked
        TaskStatus.Paused -> R.string.assistant_tasks_status_paused
        TaskStatus.Completed -> R.string.assistant_tasks_status_completed
        TaskStatus.Cancelled -> R.string.assistant_tasks_status_cancelled
    }
