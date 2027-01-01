package dev.omalauncher.ui.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ai.elements.core.model.Message
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.ModelStage
import dev.omalauncher.voice.QueueState
import dev.omalauncher.voice.QueuedPrompt

internal class QueueActions(
    val tab: AgentTab,
    private val hub: AgentHub,
    private val runtime: Runtime?,
    private val window: DeckWindowActions?,
) {
    private fun current(p: QueuedPrompt) = hub.activeTab === tab && window?.canAct?.invoke(tab) != false &&
        p in tab.queue && !p.delivery.inFlight

    fun canEdit(p: QueuedPrompt): Boolean {
        if (!current(p) || runtime == null || p.guarded || p.admission != null) return false
        val draft = if (window == null) tab.draft else tab.assistantDraft
        val store = if (window == null) tab.attachmentStore else tab.assistantStore
        return draft.isBlank() && store?.items.isNullOrEmpty() && (store?.loadingCount ?: 0) == 0
    }

    fun edit(p: QueuedPrompt) {
        if (!canEdit(p) || runtime == null) return
        val item = hub.takeQueuedForEdit(p.id, tab.bin) ?: return
        if (window == null) {
            tab.draft = item.displayText ?: item.text
            runtime.deckAttachments(tab).items.addAll(item.attachments)
        } else {
            tab.assistantDraft = item.displayText ?: item.text
            runtime.assistantAttachments(tab).items.addAll(item.attachments)
        }
    }

    fun remove(p: QueuedPrompt) {
        if (current(p)) hub.removeQueued(p.id, tab.bin)
    }

    fun send(p: QueuedPrompt, resume: Boolean) {
        if (!current(p) || p.delivery != QueueState.Queued || tab.queuePaused != resume) return
        if (resume) {
            if (tab.queue.firstOrNull { it.delivery == QueueState.Queued } == p) hub.resumeQueue(tab.bin)
        } else if (tab.approvals.isEmpty()) hub.sendQueuedNow(p.id, tab.bin)
    }
}

@Composable
internal fun QueueBubble(
    item: DeckFeedItem.UserTurn,
    actions: QueueActions,
    normal: (Message) -> Unit,
    bubble: @Composable ((Message) -> Unit) -> Unit,
) {
    val p = item.pending
    val wasQueued = remember(item.key) { p != null }
    if (!wasQueued && p == null) {
        bubble(normal)
        return
    }
    val reduced = LocalReduceMotion.current
    var menu by remember(item.key) { mutableStateOf(false) }
    val opacity = animateFloatAsState(if (p == null) 1f else .84f, if (reduced) snap() else tween(210), label = "queue")
    Column(
        Modifier.fillMaxWidth().then(if (reduced) Modifier else Modifier.animateContentSize(tween(190))),
        horizontalAlignment = Alignment.End,
    ) {
        Box(Modifier.graphicsLayer { alpha = opacity.value }) {
            bubble { if (p == null) normal(it) else if (!p.delivery.inFlight) menu = true }
        }
        if (p == null) {
            if (!reduced) QueuePickup()
            return@Column
        }
        val tab = actions.tab
        val paused = tab.queuePaused
        val waiting = tab.queue.filter { it.delivery == QueueState.Queued }
        val position = waiting.indexOfFirst { it.id == p.id } + 1
        val blocked = tab.approvals.isNotEmpty()
        val model = tab.modelChange?.stage
        val canSend = position > 0 && !blocked && model == null &&
            (if (paused) position == 1 else tab.canCorrect && !p.guarded)
        val label = when (p.delivery) {
            QueueState.Waiting -> R.string.deck_waiting_to_send
            QueueState.Sending -> R.string.deck_sending
            QueueState.Sent -> R.string.deck_sent_waiting
            QueueState.Unknown -> R.string.deck_uncertain
            QueueState.Refused -> R.string.deck_rejected
            QueueState.Queued -> when {
                tab.connectingQueued == p.id -> R.string.petr_call_connecting
                blocked -> R.string.deck_queue_reply
                model == ModelStage.Uncertain || model == ModelStage.Rejected -> R.string.deck_queue_check_model
                model != null -> R.string.deck_queue_after_model
                paused -> R.string.assistant_tasks_status_paused
                else -> R.string.deck_then
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            Box(Modifier.weight(1f, fill = false)) {
                Row(
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }.clip(CircleShape)
                        .clickable(enabled = !p.delivery.inFlight, role = Role.Button) { menu = true }
                        .defaultMinSize(48.dp, 48.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (position > 0 && waiting.size > 1) {
                        Text(stringResource(R.string.deck_queue_position, position, waiting.size),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Crossfade(label, animationSpec = if (reduced) snap() else tween(145), label = "queueStatus") { status ->
                        Text(stringResource(status), style = MaterialTheme.typography.labelMedium,
                            color = if (status == R.string.deck_rejected) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                DropdownMenu(expanded = menu && !p.delivery.inFlight, onDismissRequest = { menu = false }) {
                    if (actions.canEdit(p)) DropdownMenuItem(text = { Text(stringResource(R.string.home_edit)) },
                        onClick = { menu = false; actions.edit(p) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.home_remove)) },
                        onClick = { menu = false; actions.remove(p) })
                }
            }
            if (canSend) {
                val hint = stringResource(if (paused) R.string.deck_queue_resume else R.string.deck_steer)
                Row(Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = hint) { actions.send(p, paused) }
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp).padding(vertical = 8.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = .11f), CircleShape)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (paused) R.string.deck_queue_resume else R.string.deck_queue_send_now),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    if (!paused) QueueSendIcon(MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun QueuePickup() {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(progress) { progress.animateTo(1f, tween(290)) }
    if (progress.isRunning || progress.value < 1f) {
        Box(Modifier.height(48.dp).padding(end = 14.dp).graphicsLayer {
            translationY = -size.height * .45f * progress.value
            alpha = 1f - progress.value
        }, contentAlignment = Alignment.Center) {
            QueueSendIcon(MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun QueueSendIcon(color: Color) {
    Canvas(Modifier.size(20.dp)) {
        val u = size.width / 20f
        val s = 2f * u
        drawLine(color, Offset(10f * u, 12.5f * u), Offset(10f * u, 3.5f * u), s, StrokeCap.Round)
        drawLine(color, Offset(5.6f * u, 7.6f * u), Offset(10f * u, 3.5f * u), s, StrokeCap.Round)
        drawLine(color, Offset(14.4f * u, 7.6f * u), Offset(10f * u, 3.5f * u), s, StrokeCap.Round)
        drawLine(color, Offset(4.5f * u, 16.5f * u), Offset(15.5f * u, 16.5f * u), s, StrokeCap.Round)
    }
}
