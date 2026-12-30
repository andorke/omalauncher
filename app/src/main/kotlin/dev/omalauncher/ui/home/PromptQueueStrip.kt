package dev.omalauncher.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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

    fun send(p: QueuedPrompt) {
        if (!current(p)) return
        if (tab.queuePaused) hub.resumeQueue(tab.bin) else hub.sendQueuedNow(p.id, tab.bin)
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
    val opacity = animateFloatAsState(if (p == null) 1f else .68f, if (reduced) snap() else tween(200), label = "queue")
    Column(
        Modifier.fillMaxWidth().then(if (reduced) Modifier else Modifier.animateContentSize(tween(190))),
        horizontalAlignment = Alignment.End,
    ) {
        Box(Modifier.graphicsLayer { alpha = opacity.value }) {
            bubble { if (p == null) normal(it) else if (!p.delivery.inFlight) menu = true }
        }
        if (p == null) return@Column
        val tab = actions.tab
        val paused = tab.queuePaused
        val canSend = p.delivery == QueueState.Queued && (paused || tab.canCorrect && !p.guarded && tab.modelChange == null)
        val label = when (p.delivery) {
            QueueState.Waiting -> R.string.deck_waiting_to_send
            QueueState.Sending -> R.string.deck_sending
            QueueState.Sent -> R.string.deck_sent_waiting
            QueueState.Unknown -> R.string.deck_uncertain
            QueueState.Refused -> R.string.deck_rejected
            QueueState.Queued -> if (canSend) R.string.deck_wait else R.string.deck_then
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            Box(Modifier.weight(1f, fill = false)) {
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.clip(CircleShape).clickable(enabled = !p.delivery.inFlight,
                        role = Role.Button) { menu = true }.defaultMinSize(48.dp, 48.dp).wrapContentHeight().padding(horizontal = 10.dp))
                DropdownMenu(expanded = menu && !p.delivery.inFlight, onDismissRequest = { menu = false }) {
                    if (actions.canEdit(p)) DropdownMenuItem(text = { Text(stringResource(R.string.home_edit)) },
                        onClick = { menu = false; actions.edit(p) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.home_remove)) },
                        onClick = { menu = false; actions.remove(p) })
                }
            }
            if (canSend) {
                val hint = stringResource(if (paused) R.string.deck_queue_resume else R.string.deck_steer)
                Row(Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = hint) { actions.send(p) }
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (paused) R.string.deck_queue_resume else R.string.voice_send),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    if (!paused) QueueSendIcon(MaterialTheme.colorScheme.primary)
                }
            }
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
