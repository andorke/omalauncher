package dev.omalauncher.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.omalauncher.R
import dev.omalauncher.assistant.TaskTrace
import dev.omalauncher.assistant.TraceKind
import dev.omalauncher.assistant.TraceReport
import dev.omalauncher.assistant.TraceSource
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.voice.voiceUnlocked
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private fun TraceKind.label() = when (this) {
    TraceKind.Accepted, TraceKind.Registered, TraceKind.Command -> R.string.trace_taken
    TraceKind.Sent -> R.string.trace_work
    TraceKind.Read, TraceKind.Local, TraceKind.AnswerOnly -> R.string.trace_local
    TraceKind.Saved -> R.string.trace_result
    TraceKind.Recovered -> R.string.trace_recovered
    TraceKind.Detached, TraceKind.LateResult -> R.string.trace_after
    TraceKind.Drained -> R.string.trace_heard
    TraceKind.QuestionPlayed -> R.string.assistant_tasks_status_needs_input
    TraceKind.Interrupted, TraceKind.Disconnected -> R.string.trace_cut
    TraceKind.Published -> R.string.trace_published
    TraceKind.DeckSaved -> R.string.trace_saved
    TraceKind.WriteFailed, TraceKind.DeckWriteFailed -> R.string.trace_failed
    TraceKind.NoNetwork -> R.string.trace_network
    TraceKind.NoLinux -> R.string.petr_status_linux
    TraceKind.Declined, TraceKind.Refused, TraceKind.Invalid, TraceKind.VoiceRejected -> R.string.trace_declined
    TraceKind.WaitingSlot, TraceKind.Queued -> R.string.deck_wait
    TraceKind.Asked, TraceKind.WaitingOwner -> R.string.assistant_tasks_status_needs_input
    TraceKind.ScreenReady -> R.string.trace_open_screen
    TraceKind.ScreenClosed -> R.string.trace_close_screen
    TraceKind.ScreenBegin, TraceKind.ScreenAction, TraceKind.ScreenReturned -> R.string.trace_display
    TraceKind.Posted -> R.string.trace_posted
    TraceKind.NoDeadline -> R.string.trace_deadline_none
    TraceKind.Wake -> R.string.trace_trigger
    TraceKind.PermissionDenied, TraceKind.ChannelBlocked -> R.string.trace_disabled
    TraceKind.Cancelled -> R.string.assistant_tasks_status_cancelled
    TraceKind.AlarmFailed, TraceKind.ScheduleFailed, TraceKind.Limited, TraceKind.Disabled, TraceKind.Expired -> R.string.assistant_tasks_status_blocked
    TraceKind.Alarm, TraceKind.Scheduled, TraceKind.Retry, TraceKind.Deferred,
    TraceKind.WaitingPause -> R.string.assistant_tasks_status_waiting
    TraceKind.Failed, TraceKind.PostFailed, TraceKind.ScreenFailed -> R.string.petr_call_failed
    TraceKind.Unconfirmed, TraceKind.Silent, TraceKind.Unknown, TraceKind.Empty, TraceKind.Partial -> R.string.trace_missing
    TraceKind.Stale -> R.string.assistant_tasks_stale_notice
    TraceKind.VoiceClosed -> R.string.petr_call_ended
    TraceKind.Preparing, TraceKind.Slot, TraceKind.Step -> R.string.deck_tools_working
    else -> null
}

private fun TraceKind.expectedLabel() = when (this) {
    TraceKind.Slot -> R.string.trace_slot
    TraceKind.Ready, TraceKind.Sent -> R.string.assistant_tasks_status_ready
    TraceKind.FirstEvent, TraceKind.Answered -> R.string.trace_reply_wait
    TraceKind.Posted, TraceKind.Drained, TraceKind.DeckSaved -> R.string.trace_delivery_wait
    TraceKind.Wake -> R.string.assistant_tasks_status_waiting
    else -> R.string.trace_result_wait
}

@Composable
internal fun TaskTraceView(task: String? = null, valid: () -> Boolean = { true }) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember(task) { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var selected by remember(task) { mutableStateOf<String?>(null) }
    val current by rememberUpdatedState(valid)
    val label = stringResource(if (task == null) R.string.deck_attempts else R.string.deck_explain)
    fun allowed() = context.voiceUnlocked() && current()
    fun close() { open = false; clear = false; selected = null }
    TextButton(onClick = { if (allowed()) open = true }) { Text(label) }
    if (!open) return
    val trace = remember { TaskTrace.open(context.noBackupFilesDir) }
    val choose = task == null && selected == null
    val report by key(task, selected) { produceState<TraceReport?>(null) {
        value = null
        val choice = selected
        if (!allowed()) return@produceState close()
        val snapshot = withContext(Dispatchers.IO) { trace.read(task = task, choice = choice) }
        if (allowed()) value = snapshot else close()
    } }
    val reduced = LocalReduceMotion.current
    val time = remember { DateFormat.getTimeInstance(DateFormat.MEDIUM) }
    val day = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM) }
    fun back() { if (selected == null) close() else selected = null }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = ::back,
        title = { Text(if (choose) label else stringResource(R.string.deck_explain)) },
        text = {
            val info = report
            if (info == null) CircularProgressIndicator()
            else key(selected) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .then(if (reduced) Modifier else Modifier.animateContentSize()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!choose && info.missing) Text(
                        stringResource(if (info.wakeMissing) R.string.trace_no_wake else R.string.deck_gap),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (choose) {
                        for (attempt in info.choices) {
                            TextButton(onClick = { if (allowed()) selected = attempt.key else close() },
                                modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth()) {
                                    val origin = when (attempt.source) {
                                        TraceSource.Voice -> R.string.petr_call_mode
                                        TraceSource.Deck -> R.string.trace_deck
                                        TraceSource.Background -> R.string.assistant_tasks_background_toggle
                                        TraceSource.Task -> R.string.assistant_tasks_title
                                    }
                                    Text(day.format(Date(attempt.time)))
                                    Text(stringResource(origin), style = MaterialTheme.typography.labelMedium)
                                    attempt.kind.label()?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
                                }
                            }
                        }
                    } else {
                        val timeline = info.rows.mapNotNull { r -> r.kind.label()?.let { r.time to it } }
                        (info.problem?.label() ?: info.last?.label() ?: timeline.lastOrNull()?.second)?.let {
                            Text(stringResource(it), style = MaterialTheme.typography.titleSmall)
                        }
                        if (info.audioPlayed) Text(stringResource(R.string.trace_uncertain),
                            style = MaterialTheme.typography.bodySmall)
                        info.next?.takeUnless { info.wakeMissing }?.let {
                            val step = info.dueAt?.let { due -> day.format(Date(due)) } ?: stringResource(it.expectedLabel())
                            Text(stringResource(R.string.assistant_tasks_next_step_label) + " · " + step,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        info.elapsedMs?.takeIf { it >= 1000L }?.let {
                            Text(stringResource(R.string.trace_elapsed) + " · " + android.text.format.DateUtils.formatElapsedTime(it / 1000L),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        var prev = -1
                        for ((at, key) in timeline.takeLast(48)) {
                            if (key == prev) continue
                            prev = key
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(time.format(Date(at)), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall)
                                Text(stringResource(key), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = ::back) { Text(stringResource(R.string.files_cancel)) } },
        dismissButton = {
            if (choose) TextButton(onClick = { clear = true }) { Text(stringResource(R.string.trace_clear)) }
            else if (report?.rows?.isNotEmpty() == true) CallExportButton(task = task, choice = selected, valid = ::allowed)
        },
    )
    if (clear) AlertDialog(
        onDismissRequest = { clear = false },
        title = { Text(stringResource(R.string.trace_clear)) },
        text = { Text(stringResource(R.string.files_delete_message)) },
        confirmButton = {
            TextButton(onClick = {
                if (allowed()) scope.launch { withContext(Dispatchers.IO) { trace.clear() } }
                close()
            }) { Text(stringResource(R.string.files_delete)) }
        },
        dismissButton = { TextButton(onClick = { clear = false }) { Text(stringResource(R.string.files_cancel)) } },
    )
}
