package dev.omalauncher.ui.home

import android.Manifest
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.assistant.AssistantState
import dev.omalauncher.assistant.AssistantTask
import dev.omalauncher.assistant.CardActionOutcome
import dev.omalauncher.assistant.PlatformAndroidSmsReader
import dev.omalauncher.assistant.ReadyHelpSummary
import dev.omalauncher.assistant.ScheduledTimeParser
import dev.omalauncher.assistant.TaskCardAction
import dev.omalauncher.assistant.TaskCoordinator
import dev.omalauncher.assistant.TaskDelivery
import dev.omalauncher.assistant.TaskSource
import dev.omalauncher.assistant.TaskSourceAvailability
import dev.omalauncher.assistant.TaskSourceType
import dev.omalauncher.assistant.TaskBlockReason
import dev.omalauncher.assistant.TaskStatus
import dev.omalauncher.system.declares
import dev.omalauncher.system.hasPermission
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.appDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AssistantSourceTarget(
    val chat: String,
    val agentBin: String,
    val label: String,
)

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

internal fun AssistantState.runningCalls(): Set<String> =
    runs.asSequence().filter { it.isCallTask && it.isActive && it.taskId in tasks }.map { it.taskId }.toSet()

@Composable
fun AssistantTaskSheet(
    coordinator: TaskCoordinator,
    device: DeviceControlHost,
    linuxAvailable: Boolean,
    onContinueTask: (String) -> Boolean,
    manualTaskIds: Set<String>,
    onEnableBackgroundAndCheck: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isQueued: (String) -> Boolean = { false },
    callActivity: (String) -> Int = { 0 },
    syncSources: () -> Unit = {},
    scanSources: () -> Unit = {},
    onSourceChanged: () -> Unit = {},
    originTarget: AssistantSourceTarget? = null,
) {
    val lockedOrigin = remember { originTarget }
    val state = coordinator.uiState
    val scheme = MaterialTheme.colorScheme
    val nowMs = remember(state) { System.currentTimeMillis() }
    val running = remember(state, manualTaskIds) {
        state.runs.filter { it.isActive }.mapTo(mutableSetOf()) { it.taskId } +
            manualTaskIds.filter { state.tasks[it]?.isTerminal == false }
    }
    val calls = remember(state) { state.runs.filter { it.isCallTask }.mapTo(hashSetOf()) { it.taskId } }
    val sessions by device.sessionsState.collectAsState()
    val visibleTasks =
        remember(state, nowMs) {
            state.tasks.values
                .filter {
                    it.taskId in running || TaskDelivery.isCardVisible(it, state.presentations[it.taskId], nowMs)
                }
                .sortedWith(compareBy<AssistantTask>(
                    { it.taskId !in running }, { it.isTerminal }, { it.status == TaskStatus.Paused }, { -it.updatedAtMs },
                ))
        }
    var page by remember { mutableStateOf<TaskPage?>(null) }
    val scroll = rememberLazyListState()
    fun back() {
        if (page == null) onDismiss() else page = null
    }
    BackHandler { back() }
    val selected = (page as? TaskPage.Detail)?.id
    val current = selected?.let { id -> visibleTasks.firstOrNull { it.taskId == id } }
    LaunchedEffect(selected, current == null) {
        if (selected != null && current == null) page = null
    }
    val motion = if (LocalReduceMotion.current) 0 else 190
    val heading = stringResource(R.string.assistant_tasks_title)
    val settings = stringResource(R.string.assistant_tasks_settings_heading)
    val backLabel = stringResource(R.string.device_control_back)
    fun watch(id: String, screen: DeviceSessionUiState) {
        val target = device.sessionsState.value.actionTarget(screen.sessionId)
        if (target != null && target.taskId == id && id in coordinator.uiState.runningCalls()) {
            device.openViewer(target.sessionId)
        }
    }
    AnimatedContent(
        targetState = page,
        modifier = modifier.fillMaxSize().semantics { paneTitle = heading },
        transitionSpec = {
            val direction = if (targetState == null) -1 else 1
            (fadeIn(tween(motion)) + slideInHorizontally(tween(motion)) { direction * it / 10 }) togetherWith
                (fadeOut(tween(motion / 2)) + slideOutHorizontally(tween(motion)) { -direction * it / 10 })
        },
        label = "taskPage",
    ) { target ->
        Column(Modifier.fillMaxSize()) {
            when (target) {
                null -> {
                    DeckDetailBar(heading, stringResource(R.string.assistant_tasks_close_cd), onDismiss) {
                        IconButton(
                            onClick = { page = TaskPage.Settings },
                            modifier = Modifier.size(48.dp).semantics { contentDescription = settings },
                        ) {
                            DetailGlyph(DetailMark.Settings, scheme.onSurface, Modifier.size(20.dp))
                        }
                    }
                    if (visibleTasks.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                            BasicText(stringResource(R.string.assistant_tasks_empty), style = TaskCaption)
                        }
                    } else {
                        LazyColumn(
                            state = scroll, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 10.dp),
                        ) {
                            itemsIndexed(visibleTasks, key = { _, task -> task.taskId }) { index, task ->
                                val id = task.taskId
                                val active = id in running
                                val screen = if (active) sessions.virtualSessions.firstOrNull { it.taskId == id } else null
                                val working = active && !isQueued(id) && task.status != TaskStatus.NeedsInput
                                TaskRow(
                                    task, working, if (working) callActivity(id) else 0, screen,
                                    onOpen = {
                                        val latest = coordinator.uiState
                                        latest.tasks[id]?.let { selectedTask ->
                                            val result = selectedTask.result
                                            val seen = latest.presentations[id]
                                            if (result != null && result.artifacts.isEmpty() &&
                                                (seen == null || !seen.seen || seen.resultRevision < result.resultRevision)
                                            ) {
                                                coordinator.markSeen(id, result.resultRevision)
                                            }
                                            page = TaskPage.Detail(id)
                                        }
                                    },
                                    onWatch = { if (screen != null) watch(id, screen) },
                                )
                                if (index < visibleTasks.lastIndex) {
                                    HorizontalDivider(
                                        Modifier.padding(start = 58.dp, end = 16.dp), thickness = 0.5.dp,
                                        color = LocalNothingSurfaceColors.current.border,
                                    )
                                }
                            }
                        }
                    }
                }
                TaskPage.Settings -> {
                    LaunchedEffect(coordinator) { withContext(Dispatchers.IO) { syncSources() } }
                    DeckDetailBar(settings, backLabel, ::back)
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        SettingToggleRow(
                            title = stringResource(R.string.assistant_tasks_background_toggle),
                            hint = stringResource(R.string.assistant_tasks_background_hint),
                            checked = state.settings.backgroundEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) onEnableBackgroundAndCheck() else coordinator.setBackgroundEnabled(false, linuxAvailable)
                            },
                        )
                        if (state.settings.backgroundEnabled) BackgroundBatterySetting()
                        SettingToggleRow(
                            title = stringResource(R.string.assistant_tasks_notifications_toggle),
                            hint = stringResource(R.string.assistant_tasks_notifications_hint),
                            checked = state.settings.notificationsEnabled,
                            onCheckedChange = { coordinator.setNotificationsEnabled(it) },
                        )
                        if (!linuxAvailable) {
                            BasicText(stringResource(R.string.assistant_tasks_linux_unavailable), style = TaskCaption)
                        }
                        FollowSettings(coordinator, scanSources, onSourceChanged, lockedOrigin)
                    }
                }
                is TaskPage.Detail -> {
                    val id = target.id
                    val task = visibleTasks.firstOrNull { it.taskId == id } ?: return@Column
                    val active = id in running
                    val screen = if (active) sessions.virtualSessions.firstOrNull { it.taskId == id } else null
                    val working = active && !isQueued(id) && task.status != TaskStatus.NeedsInput
                    DeckDetailBar(heading, backLabel, ::back)
                    TaskDetails(
                        task, coordinator, active, working, id in calls, if (working) callActivity(id) else 0,
                        screen, linuxAvailable, onContinueTask, onWatch = { if (screen != null) watch(id, screen) },
                        onReturn = { page = null },
                    )
                }
            }
        }
    }
}

private sealed interface TaskPage {
    data object Settings : TaskPage
    data class Detail(val id: String) : TaskPage
}

private val TaskCaption: TextStyle
    @Composable get() = TextStyle(color = deckDetailSecondary, fontSize = 13.sp, lineHeight = 18.sp)

internal val AssistantTask.deckTitle: String
    get() = if (title.isBlank() || goal.startsWith(title)) goal.ifBlank { title } else title

@Composable
private fun AssistantTask.waitingReason(): String? {
    if (status != TaskStatus.Blocked && status != TaskStatus.Waiting) return null
    blockDetail?.takeIf { it.isNotBlank() }?.let { return it }
    return when (blockReason) {
        TaskBlockReason.NETWORK_UNAVAILABLE -> stringResource(R.string.trace_network)
        TaskBlockReason.LINUX_UNAVAILABLE -> stringResource(R.string.home_widget_linux_stopped)
        TaskBlockReason.EXECUTOR_UNAVAILABLE -> stringResource(R.string.deck_follow_unavailable)
        TaskBlockReason.EXECUTOR_UNVERIFIED -> if (result == null) stringResource(R.string.petr_call_unknown) else null
        else -> null
    }
}

internal fun AssistantTask.deckPreview(statusText: String, activity: String?, schedule: String?): String =
    when (status) {
        TaskStatus.NeedsInput -> questionForUser
        TaskStatus.Blocked -> blockDetail ?: result?.summary
        TaskStatus.Completed -> result?.summary
        TaskStatus.Paused, TaskStatus.Cancelled -> null
        else -> activity ?: schedule
    }?.takeIf { it.isNotBlank() && it != deckTitle } ?: statusText

@Composable
private fun TaskBadge(task: AssistantTask, working: Boolean) {
    val light = LocalNothingSurfaceColors.current.isLight
    val scheme = MaterialTheme.colorScheme
    val (mark, tint) = when (if (working) TaskStatus.Waiting else task.status) {
        TaskStatus.NeedsInput, TaskStatus.Blocked ->
            DetailMark.Attention to if (light) Color(0xFF875100) else Color(0xFFFFC078)
        TaskStatus.Completed -> if (task.result?.partial == true) {
            DetailMark.Attention to scheme.primary
        } else {
            DetailMark.Done to if (light) Color(0xFF0F674F) else Color(0xFF8CDBBB)
        }
        TaskStatus.Paused -> DetailMark.Paused to scheme.onSurfaceVariant
        TaskStatus.Cancelled -> DetailMark.Cancelled to scheme.onSurfaceVariant
        else -> (if (working) DetailMark.Working else DetailMark.Waiting) to scheme.primary
    }
    Box(Modifier.size(32.dp).background(tint.copy(alpha = 0.11f), CircleShape), contentAlignment = Alignment.Center) {
        DetailGlyph(mark, tint, Modifier.size(17.dp))
    }
}

@Composable
private fun TaskRow(
    task: AssistantTask,
    working: Boolean,
    step: Int,
    screen: DeviceSessionUiState?,
    onOpen: () -> Unit,
    onWatch: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val label = stringResource(task.statusLabel(working))
    val activity = if (step != 0 && step != R.string.petr_status_progress) stringResource(step) else null
    val preview = if (working) activity ?: label else task.waitingReason() ?: task.deckPreview(label, activity, scheduleLabel(task))
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).heightIn(min = 73.dp)
            .padding(start = 15.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TaskBadge(task, working)
        Column(
            Modifier.weight(1f).padding(start = 11.dp, end = 5.dp, top = 12.dp, bottom = 12.dp).semantics {
                if (preview != label) stateDescription = label
            },
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            BasicText(
                task.deckTitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = scheme.onSurface, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
            )
            BasicText(preview, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TaskCaption)
        }
        if (screen == null) {
            DetailGlyph(DetailMark.Next, deckDetailSecondary.copy(alpha = .8f), Modifier.padding(horizontal = 10.dp).size(16.dp))
        } else {
            val labelWatch = watchLabel(screen)
            IconButton(onWatch, Modifier.size(48.dp).semantics { contentDescription = labelWatch }) {
                Box(Modifier.size(34.dp).background(scheme.primary.copy(alpha = .09f), CircleShape), contentAlignment = Alignment.Center) {
                    DetailGlyph(DetailMark.Screen, scheme.primary, Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun watchLabel(screen: DeviceSessionUiState): String {
    val label = stringResource(R.string.device_control_notif_watch)
    val app = screen.currentAppLabel.trim()
    return if (app.isEmpty()) label else "$label · $app"
}

@Composable
private fun scheduleLabel(task: AssistantTask): String? {
    val trigger = task.scheduledAtMs ?: return null
    if (task.waitingForUnlock) return stringResource(R.string.device_control_sched_waiting_unlock)
    val formatted = remember(trigger) { ScheduledTimeParser.formatLocalTime(trigger, System.currentTimeMillis()) }
    return stringResource(R.string.device_control_sched_badge, formatted)
}

@Composable
private fun TaskDetails(
    task: AssistantTask,
    coordinator: TaskCoordinator,
    active: Boolean,
    working: Boolean,
    fromCall: Boolean,
    step: Int,
    screen: DeviceSessionUiState?,
    linuxAvailable: Boolean,
    onContinueTask: (String) -> Boolean,
    onWatch: () -> Unit,
    onReturn: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val id = task.taskId
    var notice by remember(id, task.revision) { mutableStateOf<Int?>(null) }
    var opened by remember(id, task.result) { mutableStateOf<String?>(null) }
    var delete by remember(id, task.revision) { mutableStateOf(false) }
    var more by remember(id, task.status) { mutableStateOf(false) }
    fun guarded(action: () -> Any?) {
        if (coordinator.uiState.tasks[id]?.revision != task.revision) {
            notice = R.string.assistant_tasks_stale_notice
            return
        }
        val result = action()
        if (result == null || result == false) notice = R.string.petr_call_failed
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TaskBadge(task, working)
            val state = stringResource(task.statusLabel(working))
            BasicText(
                if (fromCall) state + " · " + stringResource(R.string.petr_call_mode) else state,
                style = TaskCaption,
            )
        }
        BasicText(task.deckTitle, style = TextStyle(
            color = scheme.onSurface, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
        ))
        if (task.goal.isNotBlank() && task.goal != task.deckTitle) BasicText(task.goal, style = TaskCaption)
        if (step != 0 && step != R.string.petr_status_progress) BasicText(stringResource(step), style = TaskCaption)
        scheduleLabel(task)?.let { BasicText(it, style = TaskCaption) }
        if (task.status == TaskStatus.NeedsInput) task.questionForUser?.let { BasicText(it, style = ChatStyle.body) }
        task.waitingReason()?.let { BasicText(it, style = TaskCaption) }
        notice?.let { BasicText(stringResource(it), style = TaskCaption.copy(color = scheme.error)) }
        val owner = coordinator.uiState.ownerGeneration
        key(id, owner, task.revision) {
            TaskTraceView(task = id) {
                coordinator.uiState.tasks[id]?.revision == task.revision && coordinator.uiState.ownerGeneration == owner
            }
        }
        if (active) {
            if (screen != null) TaskButton(watchLabel(screen), onClick = onWatch)
            TaskButton(stringResource(R.string.device_control_stop), stop = true) {
                val current = coordinator.uiState
                if (id in current.runningCalls()) coordinator.stopCallTask(id)
                else if (current.tasks[id]?.revision == task.revision && !task.isTerminal) coordinator.cancelTask(id)
                if (coordinator.uiState.tasks[id]?.status == TaskStatus.Cancelled) onReturn()
                else notice = R.string.assistant_tasks_stale_notice
            }
        } else {
            val result = task.result
            if (result != null) {
                BasicText(opened ?: result.summary, style = ChatStyle.body)
                if (opened == null && result.artifacts.isNotEmpty()) {
                    TaskButton(stringResource(R.string.assistant_tasks_action_open_result)) {
                        when (val outcome = coordinator.handleCardAction(TaskCardAction.OpenResult(id, task.revision))) {
                            is CardActionOutcome.ResultOpened -> {
                                notice = null
                                opened = outcome.artifactTexts.entries.joinToString("\n\n") { (path, content) -> "$path\n$content" }
                                    .ifBlank { outcome.task.result?.summary.orEmpty() }
                            }
                            is CardActionOutcome.ArtifactMissing -> notice = R.string.assistant_tasks_result_missing
                            else -> notice = R.string.assistant_tasks_stale_notice
                        }
                    }
                }
            }
            if (task.status == TaskStatus.Candidate) {
                TaskButton(stringResource(R.string.assistant_tasks_action_accept)) {
                    guarded { coordinator.acceptCandidate(id) }
                }
            } else if (task.status == TaskStatus.Paused) {
                TaskButton(stringResource(R.string.assistant_tasks_action_resume)) { guarded { coordinator.resumeTask(id) } }
            } else if (task.isAccepted && linuxAvailable) {
                val label = if (task.isScheduledDispatch) R.string.device_control_sched_run_now else R.string.assistant_tasks_action_check_now
                TaskButton(stringResource(label)) {
                    when (coordinator.handleCardAction(TaskCardAction.ContinueTask(id, task.revision))) {
                        is CardActionOutcome.ReadyToContinue -> {
                            if (onContinueTask(id)) onReturn() else notice = R.string.petr_call_failed
                        }
                        else -> notice = R.string.assistant_tasks_stale_notice
                    }
                }
            } else if (task.isAccepted) {
                BasicText(stringResource(R.string.assistant_tasks_linux_unavailable), style = TaskCaption)
            }
            if (task.isAccepted && !task.isScheduledDispatch) {
                SettingToggleRow(
                    title = stringResource(R.string.assistant_tasks_task_bg_toggle),
                    hint = stringResource(R.string.assistant_tasks_background_hint),
                    checked = task.scope.allowBackground,
                    onCheckedChange = { enabled -> guarded { coordinator.setTaskBackgroundAllowed(id, enabled) } },
                )
            }
            if (task.isTerminal) {
                TaskOption(R.string.assistant_tasks_action_delete, DetailMark.Trash, destructive = true) { delete = true }
            } else {
                if (task.status != TaskStatus.Paused) {
                    TaskOption(R.string.assistant_tasks_action_pause, DetailMark.Paused) { guarded { coordinator.pauseTask(id) } }
                }
                TaskOption(R.string.assistant_tasks_action_done, DetailMark.Done) { guarded { coordinator.markAlreadyDone(id) } }
                Box {
                    TaskOption(R.string.files_more, DetailMark.Next) { more = true }
                    DeckActionMenu(more, { more = false }) {
                        DeckMenuRow(stringResource(R.string.assistant_tasks_action_later), DetailMark.Waiting) {
                            more = false
                            guarded { coordinator.snoozeCard(id) }
                        }
                        DeckMenuRow(stringResource(R.string.assistant_tasks_action_hide_card), DetailMark.Hide) {
                            more = false
                            guarded { coordinator.hideCard(id) }
                        }
                        DeckMenuDivider()
                        DeckMenuRow(stringResource(R.string.assistant_tasks_action_cancel), DetailMark.Cancelled) {
                            more = false
                            guarded { coordinator.cancelTask(id) }
                        }
                        DeckMenuRow(stringResource(R.string.assistant_tasks_action_delete), DetailMark.Trash, warn = true) {
                            more = false
                            delete = true
                        }
                    }
                }
            }
        }
    }
    if (delete && !active) {
        AlertDialog(
            onDismissRequest = { delete = false },
            title = { Text(task.deckTitle, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            text = { Text(stringResource(R.string.files_delete_message)) },
            confirmButton = {
                TextButton(onClick = { guarded { coordinator.deleteTask(id) } }) {
                    Text(stringResource(R.string.assistant_tasks_action_delete), color = scheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { delete = false }) { Text(stringResource(R.string.files_cancel)) } },
        )
    }
}

@Composable
private fun SmsThreadPicker(registered: Set<String>, onChoose: (TaskSource) -> Unit) {
    val context = LocalContext.current
    if (!context.declares(Manifest.permission.READ_SMS) || !context.hasPermission(Manifest.permission.READ_SMS)) return
    var open by remember { mutableStateOf(false) }
    val title = stringResource(R.string.follow_review_add_sms)
    TextButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(title) }
    if (!open) return
    var threads by remember { mutableStateOf<List<TaskSource>?>(null) }
    LaunchedEffect(context) {
        threads = withContext(Dispatchers.IO) { PlatformAndroidSmsReader(context).recentThreads().getOrNull().orEmpty() }
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            val available = threads?.filterNot { it.sourceId in registered }
            when {
                available == null -> Text(stringResource(R.string.packages_loading))
                available.isEmpty() -> Text(stringResource(R.string.follow_review_no_sms))
                else -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    itemsIndexed(available, key = { _, src -> src.sourceId }) { _, source ->
                        TextButton(
                            onClick = {
                                if (open && context.hasPermission(Manifest.permission.READ_SMS)) onChoose(source)
                                open = false
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(localizedSourceLabel(source.sourceId, source.label)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.files_cancel)) } },
    )
}

@Composable
private fun FollowSettings(
    coordinator: TaskCoordinator,
    scanSources: () -> Unit,
    onSourceChanged: () -> Unit = {},
    originTarget: AssistantSourceTarget? = null,
) {
    val state = coordinator.uiState
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val date = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT) }
    var path by remember { mutableStateOf("") }
    Text(stringResource(R.string.assistant_tasks_sources_heading), style = MaterialTheme.typography.titleMedium)
    BasicText(stringResource(R.string.deck_follow_permission), style = TaskCaption)
    BasicText(stringResource(R.string.assistant_tasks_source_binding_hint), style = TaskCaption)
    val sortedSources =
        remember(state.sources) {
            state.sources.values
                .filterNot { src ->
                    src.isAmbiguousLegacyChat && !src.enabled
                }
                .sortedWith(
                    compareBy({ it.type.ordinal }, { it.sourceId.startsWith("sessions:") }, { it.label.lowercase() }),
                )
        }
    if (sortedSources.isEmpty()) {
        BasicText(stringResource(R.string.assistant_tasks_sources_empty), style = TaskCaption)
    }
    for (source in sortedSources) {
        val committed = state.committedSources[source.sourceId]
        val partial = source.incompleteCoverage || committed?.incompleteCoverage == true || source.events?.partial == true
        val status =
            when {
                !source.enabled && source.availability == TaskSourceAvailability.REVOKED -> R.string.assistant_tasks_source_revoked
                !source.enabled -> R.string.assistant_tasks_source_off
                source.availability == TaskSourceAvailability.UNAVAILABLE -> R.string.assistant_tasks_source_unavailable
                partial -> R.string.deck_follow_partial
                else -> R.string.assistant_tasks_source_on
            }
        val checked =
            (if (source.availability == TaskSourceAvailability.UNAVAILABLE) {
                source.lastSuccessAtMs ?: committed?.lastIndexedAtMs ?: source.lastCheckedAtMs
            } else {
                maxOf(source.lastSuccessAtMs ?: 0L, source.lastCheckedAtMs ?: 0L, committed?.lastIndexedAtMs ?: 0L)
            })?.takeIf { it > 0L }
        val freshness =
            when {
                checked != null -> date.format(java.util.Date(checked))
                source.enabled -> stringResource(R.string.deck_follow_never_checked)
                else -> null
            }
        val capNote =
            if (source.enabled && source.type == TaskSourceType.CHAT_SESSION && partial) {
                stringResource(R.string.assistant_tasks_source_incomplete)
            } else {
                null
            }
        val isExternal = source.type == TaskSourceType.FILE
        val isBound = !source.targetChat.isNullOrBlank() && !source.targetAgentBin.isNullOrBlank()
        val boundToCurrent =
            isExternal &&
                originTarget != null &&
                isBound &&
                source.targetChat == originTarget.chat &&
                source.targetAgentBin == originTarget.agentBin
        val bindingNote =
            if (isExternal) {
                when {
                    boundToCurrent -> stringResource(R.string.assistant_tasks_source_bound_current)
                    isBound -> stringResource(R.string.assistant_tasks_source_bound_other)
                    else -> stringResource(R.string.assistant_tasks_source_unbound)
                }
            } else {
                null
            }
        val hint = listOfNotNull(stringResource(status), bindingNote, capNote, freshness).joinToString(" · ")
        val title = localizedSourceLabel(source.sourceId, source.label)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SettingToggleRow(title, hint, source.enabled) { enabled ->
                val id = source.sourceId
                scope.launch {
                    val changed =
                        withContext(Dispatchers.IO + NonCancellable) {
                            coordinator.setSourceEnabled(id, enabled)
                        }
                    if (changed) onSourceChanged()
                }
            }
            if (isExternal && ((originTarget != null && !boundToCurrent) || source.targetChat != null || source.targetAgentBin != null)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (originTarget != null && !boundToCurrent) {
                        TextButton(
                            onClick = {
                                val id = source.sourceId
                                val target = originTarget
                                scope.launch {
                                    val changed =
                                        withContext(Dispatchers.IO + NonCancellable) {
                                            coordinator.bindSourceTarget(id, target.chat, target.agentBin)
                                        }
                                    if (changed) onSourceChanged()
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.assistant_tasks_action_bind_chat, originTarget.label))
                        }
                    }
                    if (source.targetChat != null || source.targetAgentBin != null) {
                        TextButton(
                            onClick = {
                                val id = source.sourceId
                                scope.launch {
                                    val changed =
                                        withContext(Dispatchers.IO + NonCancellable) {
                                            coordinator.bindSourceTarget(id, null, null)
                                        }
                                    if (changed) onSourceChanged()
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.assistant_tasks_action_unbind_chat))
                        }
                    }
                }
            }
        }
    }
    SmsThreadPicker(state.sources.keys) { source ->
        scope.launch {
            withContext(Dispatchers.IO + NonCancellable) {
                coordinator.registerSource(
                    source.sourceId, source.type, source.reference, source.label,
                    enabled = false,
                    targetChat = originTarget?.chat,
                    targetAgentBin = originTarget?.agentBin,
                )
            }
            onSourceChanged()
        }
    }
    if (originTarget != null) {
        BasicText(stringResource(R.string.assistant_tasks_bind_file_target, originTarget.label), style = TaskCaption)
    }
    androidx.compose.material3.OutlinedTextField(
        value = path,
        onValueChange = { path = it.take(256) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text(stringResource(R.string.assistant_tasks_add_file_hint)) },
    )
    TextButton(
        onClick = {
            val currentPath = path
            val target = originTarget
            scope.launch {
                val added =
                    withContext(Dispatchers.IO + NonCancellable) {
                        coordinator.addFileSource(
                            relativePath = currentPath,
                            targetChat = target?.chat,
                            targetAgentBin = target?.agentBin,
                        )
                    }
                if (added != null) {
                    if (path == currentPath) path = ""
                    onSourceChanged()
                }
            }
        },
        enabled = path.isNotBlank(),
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Text(stringResource(R.string.assistant_tasks_action_add_file))
    }
    TextButton(
        onClick = scanSources,
        enabled = !coordinator.busyOperation && state.sources.values.any { it.enabled },
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Text(stringResource(if (coordinator.busyOperation) R.string.assistant_tasks_scanning else R.string.assistant_tasks_action_scan))
    }
    val history = state.followThrough.history
    Text(stringResource(R.string.deck_follow_history), style = MaterialTheme.typography.titleMedium)
    if (history.isEmpty()) {
        BasicText(stringResource(R.string.deck_follow_history_empty), style = TaskCaption)
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in history.asReversed()) {
                val category =
                    when (row.category) {
                        "Check" -> R.string.deck_follow_kind_check
                        "Draft" -> R.string.deck_follow_kind_draft
                        "Result" -> R.string.deck_follow_kind_result
                        else -> R.string.deck_follow_kind_suggest
                    }
                val action =
                    when (row.action) {
                        "Later" -> R.string.assistant_tasks_action_later
                        "Done" -> R.string.assistant_tasks_action_done
                        "Dismiss" -> R.string.deck_follow_dismiss
                        "Failed" -> R.string.deck_follow_unavailable
                        else ->
                            when (row.category) {
                                "Check" -> R.string.assistant_tasks_action_check_now
                                "Draft" -> R.string.deck_follow_prepare
                                "Result" -> R.string.assistant_tasks_action_open_result
                                else -> R.string.deck_follow_do
                            }
                    }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(scheme.onSurface.copy(alpha = .045f))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BasicText(
                        "${stringResource(category)} · ${stringResource(action)}",
                        style = TextStyle(color = scheme.onSurface, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
                    )
                    BasicText(date.format(java.util.Date(row.time)), style = TaskCaption)
                }
            }
        }
    }
}

@Composable
private fun BackgroundBatterySetting() {
    val context = LocalContext.current
    fun unrestricted() = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName)
    var exempt by remember(context) { mutableStateOf(unrestricted()) }
    var unavailable by remember(context) { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        exempt = unrestricted()
        unavailable = false
        onPauseOrDispose {}
    }
    when {
        exempt == true -> BasicText(stringResource(R.string.assistant_tasks_battery_exempt), style = TaskCaption)
        exempt == null || unavailable -> BasicText(stringResource(R.string.assistant_tasks_battery_unavailable), style = TaskCaption)
        else -> TaskButton(stringResource(R.string.assistant_tasks_battery_settings)) {
            unavailable = runCatching {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.recoverCatching { context.startActivity(appDetails(context)) }.isFailure
        }
    }
}

@Composable
private fun TaskButton(label: String, stop: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (stop) scheme.errorContainer else scheme.primaryContainer)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = TextStyle(
                color = if (stop) scheme.onErrorContainer else scheme.onPrimaryContainer,
                fontSize = 15.sp, fontWeight = FontWeight.Medium,
            ),
        )
    }
}

@Composable
private fun TaskOption(label: Int, mark: DetailMark, destructive: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val ink = if (destructive) scheme.error else scheme.onSurface
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
            .background(ink.copy(alpha = .065f)).clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 50.dp).padding(horizontal = 15.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        DetailGlyph(mark, if (destructive) ink else deckDetailSecondary, Modifier.size(18.dp))
        BasicText(stringResource(label), Modifier.weight(1f), style = TextStyle(color = ink, fontSize = 15.sp))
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
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
            .background(scheme.onSurface.copy(alpha = .055f))
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                text = title,
                style = TextStyle(color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium),
            )
            BasicText(
                text = hint,
                style = TextStyle(color = deckDetailSecondary, fontSize = 13.sp, lineHeight = 18.sp),
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

internal fun AssistantTask.statusLabel(working: Boolean): Int =
    if (working) R.string.deck_tool_running else when (status) {
        TaskStatus.Candidate -> R.string.assistant_tasks_status_candidate
        TaskStatus.Ready -> R.string.assistant_tasks_status_ready
        TaskStatus.Waiting -> R.string.assistant_tasks_status_waiting
        TaskStatus.NeedsInput -> R.string.assistant_tasks_status_needs_input
        TaskStatus.Blocked -> if (result?.partial == true) R.string.petr_call_partial else R.string.assistant_tasks_status_blocked
        TaskStatus.Paused -> R.string.assistant_tasks_status_paused
        TaskStatus.Completed -> if (result?.partial == true) R.string.petr_call_partial else R.string.assistant_tasks_status_completed
        TaskStatus.Cancelled -> R.string.assistant_tasks_status_cancelled
    }
