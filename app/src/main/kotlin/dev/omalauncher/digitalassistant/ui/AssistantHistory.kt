package dev.omalauncher.digitalassistant.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.ai.elements.ui.markdown.MarkdownContent
import dev.omalauncher.Runtime
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.home.DeckBubbleShape
import dev.omalauncher.ui.home.DeckFeedItem
import dev.omalauncher.ui.home.DeckFeedProjector
import dev.omalauncher.ui.home.DeckFileAttachmentCard
import dev.omalauncher.ui.home.DeckImagePeekCarousel
import dev.omalauncher.ui.home.DeckRenderBlock
import dev.omalauncher.ui.home.DeckUserBubble
import dev.omalauncher.ui.home.openui.DeckOpenUiBubble
import dev.omalauncher.ui.home.openui.LocalOpenUiRevealRegistry
import dev.omalauncher.ui.home.openui.LocalOpenUiSessionPool
import dev.omalauncher.ui.home.openui.OpenUiRevealRegistry
import dev.omalauncher.ui.home.openui.OpenUiSessionPool
import dev.omalauncher.ui.home.resolveDeckImageFile
import dev.omalauncher.ui.home.splitFrozenMarkdownPrefix
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.OpenUiBlockKey

internal fun DeckFeedProjector.assistantHistory(tab: AgentTab): List<DeckFeedItem> =
    project(
        state = tab.chat.state,
        tabBusy = tab.busy,
        hasPendingApprovalOrInput = false,
        cwd = tab.activeCwd,
        durationForMessage = { null },
        planForMessage = { null },
        chronologyForMessage = { null },
        isSystemNote = { tab.chat.systemNoteMessageIds[it] == true },
        expandedToolGroups = emptyMap(),
        showAllToolGroups = emptyMap(),
        expandedToolCards = emptyMap(),
        planExpandedOverrides = emptyMap(),
        bubblesOnly = true,
    ).items

internal class AssistantHistory(val tab: AgentTab?) {
    private val projector = DeckFeedProjector()
    val entries by derivedStateOf { if (tab == null) emptyList() else projector.assistantHistory(tab) }
    private val hasEntries by derivedStateOf { entries.isNotEmpty() }

    fun showSideHistory(state: AssistantOverlayState): Boolean =
        state.showsSidePocket && state.mode != PresentationMode.Listening && state.mode != PresentationMode.Approval &&
            state.content.approval == null &&
            (hasEntries || state.content.body.isNotBlank() || state.mode == PresentationMode.Working)

    private val lastQuestion by derivedStateOf { entries.indexOfLast { it is DeckFeedItem.UserTurn } }
    val turnStart by derivedStateOf {
        var index = lastQuestion
        while (index > 0 && entries[index - 1] is DeckFeedItem.UserTurn) index--
        index
    }
    private var readingQuestion by mutableStateOf<String?>(null)
    val replyAnchor by derivedStateOf {
        val question = lastQuestion
        if (entries.getOrNull(question)?.key == readingQuestion) null
        else (question + 1).coerceAtMost(entries.lastIndex).coerceAtLeast(0)
    }
    val scroll by lazy(LazyThreadSafetyMode.NONE) {
        LazyListState(firstVisibleItemIndex = replyAnchor ?: 0)
    }

    fun stopFollowing() {
        readingQuestion = entries.getOrNull(lastQuestion)?.key
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AssistantHistoryList(
    history: AssistantHistory,
    runtime: Runtime,
    onOpenFullDeck: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    pocket: Boolean = false,
    onSelection: () -> Unit = {},
    footer: (@Composable () -> Unit)? = null,
) {
    val tab = history.tab
    val entries = history.entries
    val scroll = history.scroll
    val pool = remember(history) { OpenUiSessionPool() }
    val reveals = remember(history) { OpenUiRevealRegistry() }
    DisposableEffect(pool) {
        onDispose {
            pool.clear()
            reveals.clear()
        }
    }
    LaunchedEffect(history) {
        snapshotFlow {
            val target = history.replyAnchor?.takeIf { scroll.canScrollForward && scroll.firstVisibleItemIndex < it }
            scroll.isScrollInProgress to target
        }.collect { (scrolling, target) ->
            if (scrolling) history.stopFollowing()
            else if (target != null) scroll.requestScrollToItem(target)
        }
    }
    LaunchedEffect(history, entries.size, tab?.chat?.state?.messages?.lastOrNull()?.id) {
        val live = tab?.chat?.state?.messages?.mapTo(hashSetOf()) { it.id }.orEmpty()
        pool.retainMessageIds(live)
        reveals.retainMessageIds(live)
    }
    CompositionLocalProvider(
        LocalOpenUiSessionPool provides pool,
        LocalOpenUiRevealRegistry provides reveals,
    ) {
        val fillWidth = !pocket || scroll.canScrollBackward || scroll.canScrollForward
        val spacing = 3.dp
        val inset = 5.dp
        val question = history.turnStart
        val compact = pocket && question >= 0 && history.replyAnchor != null
        val heights = remember(history, entries.getOrNull(question)?.key) { mutableStateMapOf<String, Int>() }
        val listModifier = modifier.fillMaxWidth()
        val bounds = if (compact) {
            val current = entries.subList(question, entries.size)
            val measured = current.all { it.key in heights } && (footer == null || "assistant-status" in heights)
            if (measured) {
                val count = current.size + if (footer == null) 0 else 1
                val height = with(LocalDensity.current) {
                    val body = current.sumOf { heights.getValue(it.key) }
                    val status = if (footer == null) 0 else heights.getValue("assistant-status")
                    (body + status + (count - 1) * spacing.roundToPx() + 2 * inset.roundToPx()).toDp()
                }
                listModifier.heightIn(max = height)
            } else {
                listModifier
            }
        } else {
            listModifier
        }
        LazyColumn(
            state = scroll,
            cacheWindow = remember { LazyLayoutCacheWindow(ahead = 240.dp, behind = 160.dp) },
            modifier = bounds.verticalFadeMask(16f),
            verticalArrangement = Arrangement.spacedBy(spacing, Alignment.Bottom),
            contentPadding = PaddingValues(vertical = inset),
        ) {
            if (tab != null) {
                items(entries, key = { it.key }, contentType = { it.contentType }) { entry ->
                    val newGroup = when (entry) {
                        is DeckFeedItem.UserTurn -> entry.topGap
                        is DeckFeedItem.AssistantBubble -> entry.topGap
                        is DeckFeedItem.OpenUiCard -> entry.topGap
                        else -> false
                    }
                    val measured = if (pocket) Modifier.onSizeChanged { heights[entry.key] = it.height } else Modifier
                    Box(if (newGroup) measured.padding(top = 5.dp) else measured) {
                        AssistantHistoryEntry(entry, tab, runtime, onOpenFullDeck, onOpenSettings, onSelection, fillWidth)
                    }
                }
            }
            if (footer != null) item(key = "assistant-status") {
                Box(if (pocket) Modifier.onSizeChanged { heights["assistant-status"] = it.height } else Modifier) {
                    footer()
                }
            }
        }
    }
}

@Composable
private fun AssistantHistoryEntry(
    entry: DeckFeedItem,
    tab: AgentTab,
    runtime: Runtime,
    onOpenFullDeck: () -> Unit,
    onOpenSettings: () -> Unit,
    onSelection: () -> Unit,
    fillWidth: Boolean,
) {
    val cwd = tab.activeCwd
    val resolveFile = remember(runtime, cwd) {
        { source: String -> resolveDeckImageFile(runtime, source, cwd) }
    }
    when (entry) {
        is DeckFeedItem.UserTurn -> DeckUserBubble(
            item = entry,
            resolveImageFile = resolveFile,
            onExpandGallery = { _, _ -> onOpenFullDeck() },
            onMessageLongPress = { onOpenFullDeck() },
        )
        is DeckFeedItem.AssistantBubble -> Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val slots = entry.docFiles.size + entry.renderBlocks.count { it !is DeckRenderBlock.OpenUi }
            var slot = 0
            fun nextShape(): RoundedCornerShape {
                val index = slot++
                return DeckBubbleShape.shape(
                    isUser = false,
                    connectTop = entry.connectTop || index > 0,
                    connectBottom = entry.connectBottom || index < slots - 1,
                )
            }
            for (file in entry.docFiles) {
                DeckFileAttachmentCard(file, resolveFile, shape = nextShape())
            }
            for (block in entry.renderBlocks) {
                when (block) {
                    is DeckRenderBlock.Markdown -> AssistantBubbleSurface(fillWidth, nextShape()) {
                        val (finished, tail) = remember(block.text) { splitFrozenMarkdownPrefix(block.text) }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (part in finished) {
                                MarkdownContent(markdown = part, citations = entry.sources)
                            }
                            if (tail.isNotBlank()) MarkdownContent(markdown = tail, citations = entry.sources)
                        }
                    }
                    is DeckRenderBlock.Images -> DeckImagePeekCarousel(
                        items = block.items,
                        shape = nextShape(),
                        resolveLocalFile = resolveFile,
                        onOpenGallery = { _, _ -> onOpenFullDeck() },
                    )
                    is DeckRenderBlock.OpenUi -> Unit
                }
            }
        }
        is DeckFeedItem.OpenUiCard -> {
            val reduced = LocalReduceMotion.current
            val key = OpenUiBlockKey(entry.message.id, entry.blockIndex)
            val interaction = tab.chat.interaction(key)
            key(tab.chat, key) {
                DeckOpenUiBubble(
                    blockKey = key,
                    interaction = interaction,
                    source = entry.source,
                    isStreaming = entry.isStreaming,
                    savedStateJson = interaction.snapshot,
                    collapsedSummary = tab.chat.openUiCollapsed[key],
                    approvalMode = runtime.agentHub.approvalMode,
                    bubbleShape = DeckBubbleShape.shape(false, entry.connectTop, entry.connectBottom),
                    bubbleFill = AssistantCardFill,
                    bubbleBorder = AssistantBorder,
                    onSaveState = { json ->
                        if (interaction.snapshot != json && !reduced) onSelection()
                        interaction.save(json)
                    },
                    onCollapse = { tab.chat.collapseOpenUi(key, it) },
                    onExpand = { tab.chat.expandOpenUi(key) },
                    onContinueConversation = { sub ->
                        if (runtime.agentHub.activeTab === tab && interaction.valid) {
                            val sent = runtime.agentHub.sendPrompt(
                                sub.agentPrompt.ifBlank { sub.displayText },
                                bin = tab.bin,
                                displayText = sub.displayText,
                            )
                            if (!sent) onOpenSettings()
                        }
                    },
                    onRunPhone = { command, args ->
                        runtime.agentHub.activeTab === tab && interaction.valid &&
                            runtime.phoneBridge.runOpenUiCommand(command, args) is dev.omalauncher.linux.PhoneBridge.Answer.Ok
                    },
                    modifier = Modifier.fillMaxWidth().clipToBounds(),
                )
            }
        }
        else -> Unit
    }
}
