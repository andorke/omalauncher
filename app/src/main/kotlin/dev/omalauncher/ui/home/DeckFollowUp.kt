package dev.omalauncher.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.assistant.AssistantState
import dev.omalauncher.assistant.EnvironmentAvailability
import dev.omalauncher.assistant.FollowChoice
import dev.omalauncher.assistant.FollowContext
import dev.omalauncher.assistant.FollowKind
import dev.omalauncher.assistant.FollowUp
import dev.omalauncher.assistant.TaskCoordinator
import dev.omalauncher.assistant.TaskSourceAvailability
import dev.omalauncher.assistant.TaskSourceType
import dev.omalauncher.assistant.nextFollowUp
import dev.omalauncher.assistant.reviewFollowUp
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.voiceUnlocked
import java.text.DateFormat
import java.time.ZoneId
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val detachedFollowScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

private fun isExternalFollowUp(state: AssistantState, item: FollowUp): Boolean {
    if (item.sourceId != null ||
        item.evidenceBinding != null ||
        item.evidenceObjectId != null ||
        item.evidenceDomain != null
    ) {
        val src = item.sourceId?.let { state.sources[it] }
        if (src == null || src.type != TaskSourceType.CHAT_SESSION) return true
    }
    val task = item.task?.let { state.tasks[it] }
    if (task != null && task.sourceRefs.any { ref ->
            val src = state.sources[ref.sourceId]
            src == null || src.type != TaskSourceType.CHAT_SESSION
        }
    ) {
        return true
    }
    return false
}

internal data class FollowBasis(
    val sourceIds: List<String>,
    val sourceLabels: List<String>,
    val fromCall: Boolean,
    val partial: Boolean,
    val lastCheckedAtMs: Long?,
)

internal class DeckSuggestion(
    val item: FollowUp,
    val act: (FollowChoice) -> Unit,
    val failed: Boolean,
    val opened: Boolean,
    val submitting: Boolean = false,
    val failedReason: Int? = null,
    val basis: FollowBasis? = null,
)

private fun resolveFollowBasis(
    state: AssistantState,
    item: FollowUp,
    context: FollowContext,
): FollowBasis? {
    val taskId = item.task
    if (taskId != null) {
        val task = state.tasks[taskId]
        val fromCall = context.entries.any { entry ->
            entry.call?.pending == false && entry.call.tasks.any { it.id == taskId }
        }
        val refs = task?.sourceRefs.orEmpty()
        val matched = refs.mapNotNull { ref ->
            state.sources[ref.sourceId]?.takeIf { it.enabled && it.availability != TaskSourceAvailability.REVOKED }
        }.distinctBy { it.sourceId }
        if (matched.isNotEmpty() || fromCall) {
            val partial = matched.any { src ->
                src.incompleteCoverage ||
                    src.events?.partial == true ||
                    state.committedSources[src.sourceId]?.incompleteCoverage == true
            }
            val checked = matched.mapNotNull { src ->
                maxOf(src.lastCheckedAtMs ?: 0L, state.committedSources[src.sourceId]?.lastIndexedAtMs ?: 0L)
                    .takeIf { it > 0L }
            }.maxOrNull()
            return FollowBasis(
                sourceIds = matched.map { it.sourceId },
                sourceLabels = matched.map { it.label },
                fromCall = fromCall,
                partial = partial,
                lastCheckedAtMs = checked,
            )
        }
    }
    val directSource =
        item.sourceId?.let { id ->
            state.sources[id]?.takeIf { it.enabled && it.availability != TaskSourceAvailability.REVOKED }
        }
    if (directSource != null) {
        val partial =
            directSource.incompleteCoverage ||
                directSource.events?.partial == true ||
                state.committedSources[directSource.sourceId]?.incompleteCoverage == true
        val checked =
            maxOf(directSource.lastCheckedAtMs ?: 0L, state.committedSources[directSource.sourceId]?.lastIndexedAtMs ?: 0L)
                .takeIf { it > 0L }
        return FollowBasis(
            sourceIds = listOf(directSource.sourceId),
            sourceLabels = listOf(directSource.label),
            fromCall = false,
            partial = partial,
            lastCheckedAtMs = checked,
        )
    }
    if (item.detail.isNotBlank()) {
        val matched = state.sources.values.firstOrNull { src ->
            src.enabled && src.availability != TaskSourceAvailability.REVOKED && src.label == item.detail
        }
        if (matched != null) {
            val partial =
                matched.incompleteCoverage ||
                    matched.events?.partial == true ||
                    state.committedSources[matched.sourceId]?.incompleteCoverage == true
            val checked =
                maxOf(matched.lastCheckedAtMs ?: 0L, state.committedSources[matched.sourceId]?.lastIndexedAtMs ?: 0L)
                    .takeIf { it > 0L }
            return FollowBasis(
                sourceIds = listOf(matched.sourceId),
                sourceLabels = listOf(matched.label),
                fromCall = false,
                partial = partial,
                lastCheckedAtMs = checked,
            )
        }
    }
    return null
}

@Composable
internal fun deckSuggestion(
    runtime: Runtime?,
    hub: AgentHub,
    tab: AgentTab,
    scroll: DeckScrollController,
    coordinatorOverride: TaskCoordinator? = null,
    linuxAvailableOverride: (() -> Boolean)? = null,
    inCallOverride: (() -> Boolean)? = null,
    verifiedEnvironmentOverride: (suspend () -> EnvironmentAvailability)? = null,
): DeckSuggestion? {
    val tasks = coordinatorOverride ?: runtime?.assistantTasks ?: return null
    if (hub.activeTab !== tab) return null
    val window = LocalWindowInfo.current
    val context = LocalContext.current
    val state = tasks.uiState
    val chat = tab.followKey
    val isLinuxReady = linuxAvailableOverride ?: { runtime?.linuxRunning == true }
    val isInCall = inCallOverride ?: { runtime?.voiceCalls?.current != null }
    val resolveEnvironment: suspend () -> EnvironmentAvailability =
        verifiedEnvironmentOverride ?: {
            runtime?.verifiedAssistantEnvironment()
                ?: EnvironmentAvailability(linuxReady = isLinuxReady(), networkAvailable = false, userAgentBusy = false)
        }
    var offered by remember(chat) { mutableStateOf<FollowUp?>(null) }
    var finished by remember(chat, window.isWindowFocused) { mutableStateOf(false) }
    var failedReason by remember(chat) { mutableStateOf<Int?>(null) }
    var opened by remember(chat) { mutableStateOf(false) }
    var submitting by remember(chat) { mutableStateOf(false) }
    fun available() =
        hub.activeTab === tab &&
            tab.followKey == chat &&
            window.isWindowFocused &&
            !tab.busy &&
            !tab.guarded &&
            tab.approvals.isEmpty() &&
            tab.chat.state.inputRequests.isEmpty() &&
            tab.queue.isEmpty() &&
            tab.draft.isBlank() &&
            tab.attachmentStore?.items.isNullOrEmpty() &&
            (tab.attachmentStore?.loadingCount ?: 0) == 0 &&
            !isInCall()
    fun canShowNow() = available() && context.voiceUnlocked() && scroll.isFollowing && !scroll.listState.isScrollInProgress
    fun snapshot() =
        FollowContext(
            chat,
            tab.bin,
            tab.transcript.mapIndexedNotNull { i, entry ->
                when {
                    entry.call != null -> entry.copy(text = "", call = entry.call.copy(journal = emptyList(), interrupted = ""))
                    i == tab.transcript.lastIndex && entry.who == "you" -> entry
                    else -> null
                }
            },
            tab.chat.state.error != null && tab.transcript.lastOrNull()?.who == "you",
        )
    val quiet = available()
    val canOffer = quiet && !finished && !submitting && offered == null && scroll.isFollowing && !scroll.listState.isScrollInProgress
    LaunchedEffect(chat, canOffer, state.tasks, state.sources, state.followThrough.version, tab.transcript.size) {
        if (!canOffer) return@LaunchedEffect
        delay(1500)
        if (!canShowNow()) return@LaunchedEffect
        val current = snapshot()
        val found =
            withContext(Dispatchers.IO) {
                tasks.suggestion(current) { canShowNow() }
            }
        if (found != null) {
            offered = found
            finished = true
            failedReason = null
            opened = false
        }
    }
    val item = offered ?: return null
    if (!quiet || !context.voiceUnlocked()) return null
    val current = snapshot()
    if (!opened && !submitting && item != state.nextFollowUp(current, System.currentTimeMillis(), ZoneId.systemDefault(), item.key)) {
        LaunchedEffect(item, state) {
            offered = null
            failedReason = null
        }
        return null
    }
    val basis = remember(state, item, current.entries.size) { resolveFollowBasis(state, item, current) }
    return DeckSuggestion(
        item = item,
        act = act@{ choice ->
            if (submitting || !available() || !context.voiceUnlocked()) return@act
            if (opened) {
                offered = null
                failedReason = null
                return@act
            }
            val run = choice == FollowChoice.Open && item.kind != FollowKind.Result
            val isolatedReview = run && (item.kind == FollowKind.Draft || item.kind == FollowKind.Check)
            val needsLinux = run && item.kind != FollowKind.Check
            if (needsLinux && !isLinuxReady()) {
                failedReason = R.string.deck_follow_linux_unavailable
                return@act
            }
            val targetTab = tab
            val targetChat = chat
            val targetBin = tab.bin
            val appContext = context.applicationContext
            submitting = true
            failedReason = null
            val launchWork: (suspend () -> Unit) -> Unit = { block ->
                if (runtime != null) runtime.launchFollowUpAction(block) else detachedFollowScope.launch { block() }
            }
            launchWork {
                try {
                    var launched = false
                    var reviewFailureReason: Int? = null
                    val accepted =
                        withContext(Dispatchers.IO) {
                            tasks.actOnSuggestion(
                                current,
                                item,
                                choice,
                                { available() && appContext.voiceUnlocked() && (!needsLinux || isLinuxReady()) },
                            ) { prompt, promptId ->
                                launched = true
                                if (isolatedReview) {
                                    val env =
                                        if (item.kind == FollowKind.Draft) {
                                            resolveEnvironment()
                                        } else {
                                            EnvironmentAvailability(
                                                linuxReady = isLinuxReady(),
                                                networkAvailable = false,
                                                userAgentBusy = false,
                                            )
                                        }
                                    if (item.kind == FollowKind.Draft && !env.linuxReady) {
                                        reviewFailureReason = R.string.deck_follow_linux_unavailable
                                        false
                                    } else {
                                        val reviewText =
                                            tasks.reviewFollowUp(
                                                current,
                                                item,
                                                promptId,
                                                env,
                                            ) {
                                                hub.tab(targetBin) === targetTab &&
                                                    targetTab.followKey == targetChat &&
                                                    appContext.voiceUnlocked() &&
                                                    (!needsLinux || isLinuxReady()) &&
                                                    !isInCall()
                                            }
                                                ?.trim()
                                                .orEmpty()
                                        if (reviewText.isEmpty()) {
                                            reviewFailureReason =
                                                when {
                                                    item.kind == FollowKind.Draft && !isLinuxReady() -> R.string.deck_follow_linux_unavailable
                                                    item.kind == FollowKind.Draft && env.verifiedBackgroundBin.isNullOrBlank() -> R.string.deck_follow_backend_unavailable
                                                    else -> R.string.deck_follow_unavailable
                                                }
                                            false
                                        } else {
                                            val delivered =
                                                withContext(Dispatchers.Main.immediate + NonCancellable) {
                                                    if (hub.tab(targetBin) === targetTab &&
                                                        targetTab.followKey == targetChat &&
                                                        appContext.voiceUnlocked()
                                                    ) {
                                                        hub.appendNote(targetBin, reviewText)
                                                        true
                                                    } else {
                                                        false
                                                    }
                                                }
                                            if (delivered) {
                                                withContext(Dispatchers.IO + NonCancellable) {
                                                    val latest = tasks.store.snapshot()
                                                    val settledTaskId = latest.followThrough.attempts[item.key]?.taskId ?: item.task
                                                    val settledRev = settledTaskId?.let { latest.tasks[it]?.result?.resultRevision } ?: 0L
                                                    if (settledTaskId != null && settledRev > 0L) {
                                                        tasks.markSeen(settledTaskId, settledRev)
                                                    }
                                                }
                                            }
                                            true
                                        }
                                    }
                                } else {
                                    val latestState = tasks.store.snapshot()
                                    if (item.kind != FollowKind.Suggest ||
                                        item.task != null ||
                                        item.sourceId != null ||
                                        isExternalFollowUp(latestState, item)
                                    ) {
                                        reviewFailureReason = R.string.deck_follow_unavailable
                                        false
                                    } else {
                                        withContext(Dispatchers.Main.immediate) {
                                            available() &&
                                                appContext.voiceUnlocked() &&
                                                isLinuxReady() &&
                                                hub.tab(targetBin) === targetTab &&
                                                targetTab.followKey == targetChat &&
                                                hub.sendPrompt(
                                                    text = prompt,
                                                    speakReplies = false,
                                                    bin = targetBin,
                                                    displayText = item.subject,
                                                    promptId = promptId,
                                                    admission = {
                                                        hub.activeTab === targetTab &&
                                                            hub.tab(targetBin) === targetTab &&
                                                            targetTab.followKey == targetChat &&
                                                            appContext.voiceUnlocked() &&
                                                            isLinuxReady()
                                                    },
                                                )
                                        }
                                    }
                                }
                            }
                        }
                    if (accepted && choice == FollowChoice.Open && item.kind == FollowKind.Result) {
                        opened = true
                        failedReason = null
                    } else if (accepted) {
                        offered = null
                        failedReason = null
                    } else if (run) {
                        val stillValid =
                            tasks.uiState.nextFollowUp(snapshot(), System.currentTimeMillis(), ZoneId.systemDefault(), item.key) == item
                        if (stillValid) {
                            failedReason =
                                reviewFailureReason ?: if (needsLinux && !isLinuxReady()) {
                                    R.string.deck_follow_linux_unavailable
                                } else {
                                    R.string.deck_follow_unavailable
                                }
                        } else {
                            offered = null
                            failedReason = null
                        }
                    } else if (launched) {
                        failedReason = reviewFailureReason ?: R.string.deck_follow_unavailable
                    } else {
                        offered = null
                        failedReason = null
                    }
                } finally {
                    submitting = false
                }
            }
        },
        failed = failedReason != null,
        opened = opened,
        submitting = submitting,
        failedReason = failedReason,
        basis = basis,
    )
}

@Composable
internal fun localizedSourceLabel(sourceId: String, fallback: String): String {
    val clean = fallback.trim()
    val (prefix, generic) =
        when {
            sourceId.startsWith("calendar:android") -> stringResource(R.string.deck_follow_calendar) to "calendar"
            sourceId.startsWith("messages:android-sms") -> stringResource(R.string.deck_follow_sms) to "sms"
            else -> return clean
        }
    return when {
        clean.isEmpty() || clean.equals(generic, ignoreCase = true) || clean.equals(prefix, ignoreCase = true) -> prefix
        clean.startsWith("$prefix · ") -> clean
        else -> "$prefix · $clean"
    }
}

@Composable
internal fun DeckFollowCard(suggestion: DeckSuggestion, modifier: Modifier) {
    val item = suggestion.item
    val scheme = MaterialTheme.colorScheme
    val reduced = LocalReduceMotion.current
    val motion = if (reduced) 0 else 180
    var showBasis by remember(item.key) { mutableStateOf(false) }
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val (heading, primary) =
        when (item.kind) {
            FollowKind.Check -> R.string.deck_follow_check to R.string.assistant_tasks_action_check_now
            FollowKind.Draft -> R.string.deck_follow_draft to R.string.deck_follow_prepare
            FollowKind.Result -> R.string.deck_follow_result to R.string.assistant_tasks_action_open_result
            FollowKind.Suggest -> R.string.deck_follow_suggest to R.string.deck_follow_do
        }
    val basis = suggestion.basis
    val sourceNames =
        buildList {
            if (basis != null) {
                basis.sourceIds.forEachIndexed { index, id ->
                    val label = localizedSourceLabel(id, basis.sourceLabels.getOrElse(index) { "" })
                    if (label.isNotBlank()) add(label)
                }
                if (basis.fromCall) add(stringResource(R.string.petr_call_mode))
            }
        }.distinct()
    val detailText = item.detail.trim()
    val showDetailInBasis =
        detailText.isNotBlank() &&
            item.kind != FollowKind.Result &&
            sourceNames.none { it == detailText }
    val hasBasis = !suggestion.opened && (showDetailInBasis || sourceNames.isNotEmpty() || basis != null)
    val expandedState = stringResource(if (showBasis) R.string.deck_follow_expanded_cd else R.string.deck_follow_collapsed_cd)
    ChatCard(RoundedCornerShape(18.dp), modifier.padding(vertical = 6.dp, horizontal = 10.dp).widthIn(max = 336.dp)) {
        Column(
            modifier = if (reduced) Modifier else Modifier.animateContentSize(tween(motion)),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BasicText(
                stringResource(heading),
                modifier = Modifier.semantics { heading() },
                style = ChatStyle.title.copy(color = scheme.primary),
            )
            BasicText(item.subject, style = ChatStyle.body)
            if (suggestion.opened && detailText.isNotBlank()) {
                BasicText(detailText, style = ChatStyle.body)
            }
            if (hasBasis) {
                Box(
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .semantics { stateDescription = expandedState }
                        .clickable(role = Role.Button) { showBasis = !showBasis }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicText(
                        stringResource(if (showBasis) R.string.deck_follow_hide_why else R.string.deck_follow_why),
                        style = ChatStyle.caption.copy(color = scheme.primary),
                    )
                }
                AnimatedVisibility(
                    visible = showBasis,
                    enter = fadeIn(tween(motion)) + expandVertically(tween(motion)),
                    exit = fadeOut(tween(motion / 2)) + shrinkVertically(tween(motion)),
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(scheme.onSurface.copy(alpha = .055f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (showDetailInBasis) {
                            BasicText(detailText, style = ChatStyle.caption)
                        }
                        if (sourceNames.isNotEmpty()) {
                            BasicText(
                                stringResource(R.string.deck_follow_source_label, sourceNames.joinToString(", ")),
                                style = ChatStyle.caption,
                            )
                        }
                        if (basis != null && basis.sourceIds.isNotEmpty()) {
                            val coverage =
                                stringResource(
                                    if (basis.partial) R.string.deck_follow_partial else R.string.deck_follow_coverage_full,
                                )
                            val freshness =
                                basis.lastCheckedAtMs?.let { date.format(Date(it)) }
                                    ?: stringResource(R.string.deck_follow_never_checked)
                            BasicText("$coverage · $freshness", style = ChatStyle.caption)
                        }
                    }
                }
            }
            if (suggestion.failed) {
                BasicText(
                    stringResource(suggestion.failedReason ?: R.string.deck_follow_unavailable),
                    style = ChatStyle.caption.copy(color = scheme.error),
                )
            }
            if (suggestion.opened) {
                ChatAction(stringResource(R.string.deck_error_dismiss), { suggestion.act(FollowChoice.Dismiss) })
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ChatAction(stringResource(primary), { if (!suggestion.submitting) suggestion.act(FollowChoice.Open) })
                    ChatAction(
                        stringResource(R.string.assistant_tasks_action_later),
                        { if (!suggestion.submitting) suggestion.act(FollowChoice.Later) },
                        scheme.onSurface,
                        false,
                    )
                    if (item.kind != FollowKind.Result) {
                        ChatAction(
                            stringResource(R.string.assistant_tasks_action_done),
                            { if (!suggestion.submitting) suggestion.act(FollowChoice.Done) },
                            scheme.onSurface,
                            false,
                        )
                    }
                    ChatAction(
                        stringResource(R.string.deck_follow_dismiss),
                        { if (!suggestion.submitting) suggestion.act(FollowChoice.Dismiss) },
                        scheme.onSurfaceVariant,
                        false,
                    )
                }
            }
        }
    }
}
