package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.assistant.FollowChoice
import dev.omalauncher.assistant.FollowContext
import dev.omalauncher.assistant.FollowKind
import dev.omalauncher.assistant.FollowUp
import dev.omalauncher.assistant.nextFollowUp
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.voiceUnlocked
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DeckSuggestion(val item: FollowUp, val act: (FollowChoice) -> Unit, val failed: Boolean, val opened: Boolean)

@Composable
internal fun deckSuggestion(runtime: Runtime?, hub: AgentHub, tab: AgentTab, scroll: DeckScrollController): DeckSuggestion? {
    if (runtime == null || hub.activeTab !== tab) return null
    val window = LocalWindowInfo.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tasks = runtime.assistantTasks
    val state = tasks.uiState
    val chat = tab.followKey
    var offered by remember(chat) { mutableStateOf<FollowUp?>(null) }
    var finished by remember(chat, window.isWindowFocused) { mutableStateOf(false) }
    var failed by remember(chat) { mutableStateOf(false) }
    var opened by remember(chat) { mutableStateOf(false) }
    var submitting by remember(chat) { mutableStateOf(false) }
    fun available() = hub.activeTab === tab && tab.followKey == chat && window.isWindowFocused &&
        !tab.busy && !tab.guarded && tab.approvals.isEmpty() && tab.chat.state.inputRequests.isEmpty() &&
        tab.queue.isEmpty() && tab.draft.isBlank() && tab.attachmentStore?.items.isNullOrEmpty() &&
        (tab.attachmentStore?.loadingCount ?: 0) == 0 && runtime.voiceCalls.current == null
    fun snapshot() = FollowContext(chat, tab.bin, tab.transcript.mapIndexedNotNull { i, entry ->
        when {
            entry.call != null -> entry.copy(text = "", call = entry.call.copy(journal = emptyList(), interrupted = ""))
            i == tab.transcript.lastIndex && entry.who == "you" -> entry
            else -> null
        }
    }, tab.chat.state.error != null && tab.transcript.lastOrNull()?.who == "you")
    val quiet = available()
    val canOffer = quiet && !finished && !submitting && offered == null && scroll.isFollowing && !scroll.listState.isScrollInProgress
    LaunchedEffect(chat, canOffer, state.tasks, state.sources, state.followThrough.version, tab.transcript.size) {
        if (!canOffer) return@LaunchedEffect
        delay(1500)
        if (!available() || !context.voiceUnlocked()) return@LaunchedEffect
        val current = snapshot()
        val found = withContext(Dispatchers.IO) {
            tasks.suggestion(current) { available() && context.voiceUnlocked() }
        }
        if (found != null) {
            offered = found
            finished = true
            failed = false
            opened = false
        }
    }
    val item = offered ?: return null
    if (!quiet || !context.voiceUnlocked()) return null
    val current = snapshot()
    if (!opened && !submitting && item != state.nextFollowUp(current, System.currentTimeMillis(), ZoneId.systemDefault(), item.key)) {
        LaunchedEffect(item) { offered = null }
        return null
    }
    return DeckSuggestion(item, act@{ choice ->
        if (submitting || !available() || !context.voiceUnlocked()) return@act
        if (opened) {
            offered = null
            return@act
        }
        val run = choice == FollowChoice.Open && item.kind != FollowKind.Result
        if (run && !runtime.linuxRunning) {
            failed = true
            return@act
        }
        submitting = true
        scope.launch {
            try {
                val accepted = withContext(Dispatchers.IO) {
                    tasks.choose(current, item, choice) { available() && context.voiceUnlocked() }
                }
                if (accepted && choice == FollowChoice.Open && item.kind == FollowKind.Result) opened = true
                else {
                    if (accepted && run) {
                        val sent = available() && context.voiceUnlocked() &&
                            hub.sendPrompt(item.prompt(), speakReplies = false, bin = tab.bin, displayText = item.subject,
                                promptId = "follow-${item.key}", admission = { hub.activeTab === tab && tab.followKey == chat && context.voiceUnlocked() })
                        if (!sent) {
                            withContext(Dispatchers.IO) { tasks.declined(current, item) }
                            failed = true
                            return@launch
                        }
                    }
                    offered = null
                }
            } finally {
                submitting = false
            }
        }
    }, failed, opened)
}

@Composable
internal fun DeckFollowCard(suggestion: DeckSuggestion, modifier: Modifier) {
    val item = suggestion.item
    val scheme = MaterialTheme.colorScheme
    val (heading, primary) = when (item.kind) {
        FollowKind.Check -> R.string.deck_follow_check to R.string.assistant_tasks_action_check_now
        FollowKind.Draft -> R.string.deck_follow_draft to R.string.deck_follow_prepare
        FollowKind.Result -> R.string.deck_follow_result to R.string.assistant_tasks_action_open_result
        FollowKind.Suggest -> R.string.deck_follow_suggest to R.string.deck_follow_do
    }
    ChatCard(RoundedCornerShape(18.dp), modifier.padding(vertical = 6.dp, horizontal = 10.dp).widthIn(max = 336.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicText(stringResource(heading), style = ChatStyle.caption.copy(color = scheme.primary))
            BasicText(item.subject, style = ChatStyle.body)
            if (item.detail.isNotBlank() && (suggestion.opened || item.kind != FollowKind.Result)) {
                BasicText(item.detail, style = if (suggestion.opened) ChatStyle.body else ChatStyle.caption)
            }
            if (suggestion.failed) BasicText(stringResource(R.string.deck_follow_unavailable), style = ChatStyle.caption)
            if (suggestion.opened) {
                ChatAction(stringResource(R.string.deck_error_dismiss), { suggestion.act(FollowChoice.Dismiss) })
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ChatAction(stringResource(primary), { suggestion.act(FollowChoice.Open) })
                    ChatAction(stringResource(R.string.assistant_tasks_action_later), { suggestion.act(FollowChoice.Later) }, scheme.onSurface, false)
                    if (item.kind != FollowKind.Result) {
                        ChatAction(stringResource(R.string.assistant_tasks_action_done), { suggestion.act(FollowChoice.Done) }, scheme.onSurface, false)
                    }
                    ChatAction(stringResource(R.string.deck_follow_dismiss), { suggestion.act(FollowChoice.Dismiss) }, scheme.onSurfaceVariant, false)
                }
            }
        }
    }
}
