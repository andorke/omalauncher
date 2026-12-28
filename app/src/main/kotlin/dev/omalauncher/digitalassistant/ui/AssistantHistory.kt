package dev.omalauncher.digitalassistant.ui

import dev.omalauncher.ui.LocalNothingSurfaceColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.ui.home.ChatAction
import dev.omalauncher.ui.home.DeckTurnHeaderPill
import dev.omalauncher.ui.home.DeckInterimNoteCard
import dev.omalauncher.ui.home.ToolStepCard
import dev.ai.elements.core.model.Message
import dev.omalauncher.ui.home.TelegramMessageMenu
import dev.omalauncher.ui.home.bubbleLongPress
import dev.omalauncher.ui.home.BubbleParts
import dev.omalauncher.ui.home.ChatStyle
import dev.omalauncher.ui.home.startsGroup
import dev.omalauncher.ui.home.isAgentCard
import dev.omalauncher.ui.home.chatArrival
import dev.omalauncher.ui.home.LocalCompactChat
import dev.omalauncher.ui.home.DeckInlineImageCard
import dev.omalauncher.ui.home.DeckSystemNoteRow
import dev.omalauncher.ui.home.CallChat
import dev.omalauncher.ui.home.callAction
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
import androidx.compose.foundation.lazy.itemsIndexed
import dev.omalauncher.ui.home.agentShapeAt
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
import dev.omalauncher.Runtime
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.home.DeckBubbleShape
import dev.omalauncher.ui.home.DeckFeedItem
import dev.omalauncher.ui.home.DeckFeedProjector
import dev.omalauncher.ui.home.DeckFileAttachmentCard
import dev.omalauncher.ui.home.DeckGallerySession
import dev.omalauncher.ui.home.DeckImageItem
import dev.omalauncher.ui.home.DeckImagePeekCarousel
import dev.omalauncher.ui.home.DeckRenderBlock
import dev.omalauncher.ui.home.DeckWorkflowStepperCard
import dev.omalauncher.ui.home.DeckUserBubble
import dev.omalauncher.ui.home.clampGalleryIndex
import dev.omalauncher.ui.home.openui.DeckOpenUiBubble
import dev.omalauncher.ui.home.openui.LocalOpenUiRevealRegistry
import dev.omalauncher.ui.home.openui.LocalOpenUiSessionPool
import dev.omalauncher.ui.home.openui.OpenUiRevealRegistry
import dev.omalauncher.ui.home.openui.OpenUiSessionPool
import dev.omalauncher.ui.home.resolveDeckImageFile
import dev.omalauncher.ui.home.ReplyMarkdown
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.OpenUiBlockKey
import dev.omalauncher.voice.voiceUnlocked
import dev.omalauncher.voice.VoiceSession

internal fun DeckFeedProjector.assistantHistory(
    tab: AgentTab,
    expanded: Map<String, Boolean> = emptyMap(),
    tools: AssistantHistory? = null,
): List<DeckFeedItem> =
    project(
        state = tab.chat.state,
        tabBusy = tab.busy,
        hasPendingApprovalOrInput = tab.approvals.isNotEmpty() || tab.chat.state.inputRequests.isNotEmpty(),
        cwd = tab.activeCwd,
        durationForMessage = { tab.chat.messageDurationsMs[it] },
        planForMessage = { tab.chat.messagePlans[it] },
        chronologyForMessage = { tab.chat.messageChronology[it] },
        isSystemNote = { tab.chat.systemNoteMessageIds[it] == true },
        expandedToolGroups = tools?.groups.orEmpty(),
        showAllToolGroups = tools?.allSteps.orEmpty(),
        expandedToolCards = tools?.cards.orEmpty(),
        planExpandedOverrides = expanded,
        bubblesOnly = tools == null,
    ).items.filterNot { item ->
        when (item) {
            is DeckFeedItem.ErrorBanner, is DeckFeedItem.InputPrompt, DeckFeedItem.TrailingThinking -> true
            is DeckFeedItem.AssistantBubble -> item.renderBlocks.isEmpty() && item.docFiles.isEmpty()
            is DeckFeedItem.TurnHeader -> !item.toggleable
            else -> false
        }
    }

internal class AssistantHistory(tab: AgentTab?) {
    var callId by mutableStateOf<String?>(null)
    val epoch = tab?.chat?.epoch
    val tab = tab
    class Gallery(val session: DeckGallerySession, val cwd: String)

    val dictation = dev.omalauncher.voice.DictationEdit()

    var gallery by mutableStateOf<Gallery?>(null)
        private set

    fun openGallery(items: List<DeckImageItem>, index: Int) {
        if (tab == null || items.isEmpty() || gallery != null) return
        stopFollowing()
        gallery = Gallery(DeckGallerySession(items.toList(), clampGalleryIndex(index, items.size)), tab.activeCwd)
    }

    fun closeGallery() {
        gallery = null
    }

    val groups = mutableStateMapOf<String, Boolean>()
    val allSteps = mutableStateMapOf<String, Boolean>()
    val cards = mutableStateMapOf<String, Boolean>()
    private val projector = DeckFeedProjector()
    private val expanded = mutableStateMapOf<String, Boolean>()
    val entries by derivedStateOf { if (tab == null) emptyList() else projector.assistantHistory(tab, expanded, this) }
    fun togglePlan(plan: DeckFeedItem.WorkflowPlan) {
        stopFollowing()
        expanded[plan.messageId] = !plan.expanded
    }

    private val hasEntries by derivedStateOf { entries.isNotEmpty() }

    fun showSideHistory(state: AssistantOverlayState): Boolean =
        state.showsSidePocket && state.mode != PresentationMode.Listening &&
            (hasEntries || state.content.body.isNotBlank() || state.mode == PresentationMode.Working ||
                state.content.approval != null || state.content.agentError != null || state.content.agentUnavailable)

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
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    pocket: Boolean = false,
    onSelection: () -> Unit = {},
    footerIsCard: Boolean = false,
    requestId: String? = null,
    footer: (@Composable (RoundedCornerShape) -> Unit)? = null,
) {
    val tab = history.tab
    var selected by remember(history, tab?.chat?.epoch) { mutableStateOf<Message?>(null) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    if (tab != null) selected?.let { message ->
        TelegramMessageMenu(
            runtime = runtime,
            tab = tab,
            message = message,
            assistant = true,
            onDismiss = { selected = null },
            onCopy = { text ->
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
                selected = null
            },
        )
    }
    val entries = history.entries
    val seen = remember(history) { entries.mapTo(hashSetOf()) { it.key } }
    val continues = footer != null && footerIsCard
    LaunchedEffect(history, requestId) {
        if (requestId != null && history.replyAnchor != null) history.scroll.requestScrollToItem(entries.size)
    }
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
        LocalCompactChat provides pocket,
        LocalOpenUiSessionPool provides pool,
        LocalOpenUiRevealRegistry provides reveals,
    ) {
        val fillWidth = !pocket || scroll.canScrollBackward || scroll.canScrollForward
        val spacing = ChatStyle.gap
        val inset = 5.dp
        val question = history.turnStart
        val compact = question >= 0 && history.replyAnchor != null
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
        Box(bounds) {
            LazyColumn(
                state = scroll,
                cacheWindow = remember { LazyLayoutCacheWindow(ahead = 240.dp, behind = 160.dp) },
                modifier = Modifier.fillMaxWidth().verticalFadeMask(16f),
                verticalArrangement = Arrangement.spacedBy(spacing, Alignment.Bottom),
                contentPadding = PaddingValues(vertical = inset),
            ) {
                if (tab != null) {
                    itemsIndexed(entries, key = { _, entry -> entry.key }, contentType = { _, entry -> entry.contentType }) { index, entry ->
                        val newGroup = entries.startsGroup(index)
                        val arrived = seen.add(entry.key)
                        val tail = continues && index == entries.lastIndex
                        val measured = if (compact) Modifier.onSizeChanged { heights[entry.key] = it.height } else Modifier
                        Box(measured.padding(top = if (newGroup) ChatStyle.groupInset else 0.dp)
                            .chatArrival(entry.key, arrived && entry !is DeckFeedItem.AssistantBubble)) {
                            if (entry is DeckFeedItem.WorkflowPlan) {
                                DeckWorkflowStepperCard(
                                    entry.steps, entry.running, entry.expanded, { history.togglePlan(entry) },
                                    shape = entries.agentShapeAt(index, tail),
                                    arrived = arrived && entry.messageId == tab.chat.state.messages.lastOrNull()?.id,
                                )
                            } else {
                                AssistantHistoryEntry(entry, tab, runtime, history, history::openGallery, onOpenSettings, onSelection, fillWidth, tail) {
                                    selected = it
                                }
                            }
                        }
                    }
                }
                if (footer != null) item(key = "assistant-status") {
                    val previous = entries.lastOrNull()
                    val gap = if (previous is DeckFeedItem.UserTurn || previous is DeckFeedItem.SystemNote) ChatStyle.groupInset else 0.dp
                    val measured = if (compact) Modifier.onSizeChanged { heights["assistant-status"] = it.height } else Modifier
                    Box(measured.padding(top = gap)) {
                        footer(DeckBubbleShape.shape(false, footerIsCard && previous.isAgentCard(), false))
                    }
                }
            }
            if (tab != null) {
                CallChat(tab, history.callId, Modifier.fillMaxWidth(), expand = true) { history.callId = null }
            }
        }
    }
}

@Composable
private fun AssistantHistoryEntry(
    entry: DeckFeedItem,
    tab: AgentTab,
    runtime: Runtime,
    history: AssistantHistory,
    openGallery: (List<DeckImageItem>, Int) -> Unit,
    onOpenSettings: () -> Unit,
    onSelection: () -> Unit,
    fillWidth: Boolean,
    continues: Boolean,
    onMessageLongPress: (Message) -> Unit,
) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val cwd = tab.activeCwd
    val resolveFile = remember(runtime, cwd) {
        { source: String -> resolveDeckImageFile(runtime, source, cwd) }
    }
    when (entry) {
        is DeckFeedItem.TurnHeader -> DeckTurnHeaderPill(
            shape = DeckBubbleShape.shape(false, false, false),
            mode = entry.mode,
            expanded = entry.expanded,
            onToggle = {
                history.stopFollowing()
                history.groups[entry.messageId] = !entry.expanded
            },
        )
        is DeckFeedItem.ToolsMore -> ChatAction(
            stringResource(R.string.deck_tools_more, entry.hiddenCount),
            { history.allSteps[entry.messageId] = true }, MaterialTheme.colorScheme.onSurfaceVariant, false,
        )
        is DeckFeedItem.ToolsLess -> ChatAction(
            stringResource(R.string.deck_tools_show_less),
            { history.allSteps[entry.messageId] = false }, MaterialTheme.colorScheme.onSurfaceVariant, false,
        )
        is DeckFeedItem.ToolStep -> ToolStepCard(
            DeckBubbleShape.shape(false, false, false), entry.tool, entry.active, entry.open,
            { history.cards[entry.cardKey] = !entry.open },
            { clipboard.setText(androidx.compose.ui.text.AnnotatedString(it)) }, Modifier.fillMaxWidth(),
        )
        is DeckFeedItem.InterimNote -> DeckInterimNoteCard(
            DeckBubbleShape.shape(false, false, false), entry.text, false, Modifier.fillMaxWidth(),
        )
        is DeckFeedItem.SystemNote -> DeckSystemNoteRow(entry.text, onOpen = entry.callAction { history.callId = it })
        is DeckFeedItem.UserTurn -> DeckUserBubble(
            item = entry,
            resolveImageFile = resolveFile,
            onExpandGallery = openGallery,
            onMessageLongPress = onMessageLongPress,
        )
        is DeckFeedItem.AssistantBubble -> Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val slots = entry.docFiles.size + entry.renderBlocks.count { it !is DeckRenderBlock.OpenUi }
            val parts = BubbleParts(false, entry.connectTop, entry.connectBottom || continues, slots)
            for (file in entry.docFiles) {
                DeckFileAttachmentCard(file, resolveFile, shape = parts.nextShape())
            }
            val lastMarkdown = entry.renderBlocks.indexOfLast { it is DeckRenderBlock.Markdown }
            for ((index, block) in entry.renderBlocks.withIndex()) {
                when (block) {
                    is DeckRenderBlock.Markdown -> AssistantBubbleSurface(
                        fillWidth, parts.nextShape(),
                        Modifier.bubbleLongPress(entry.message.id) { onMessageLongPress(entry.message) },
                    ) {
                        key(entry.key, index) {
                            val cursor = remember(tab.chat, entry.key, index) {
                                tab.chat.replyCursor(entry.message.id, entry.key, index)
                            }
                            ReplyMarkdown(block.text, entry.sources, entry.isStreaming && index == lastMarkdown, cursor = cursor)
                        }
                    }
                    is DeckRenderBlock.Images -> {
                        val image = block.items.singleOrNull()
                        val shape = parts.nextShape()
                        if (image != null) {
                            DeckInlineImageCard(
                                source = image.source,
                                alt = image.alt,
                                shape = shape,
                                resolveLocalFile = resolveFile,
                                onExpand = { _, _ -> openGallery(block.items, 0) },
                            )
                        } else {
                            DeckImagePeekCarousel(
                                items = block.items,
                                shape = shape,
                                resolveLocalFile = resolveFile,
                                onOpenGallery = openGallery,
                            )
                        }
                    }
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
                    bubbleShape = DeckBubbleShape.shape(false, entry.connectTop, entry.connectBottom || continues),
                    bubbleFill = LocalNothingSurfaceColors.current.cardFill,
                    bubbleBorder = LocalNothingSurfaceColors.current.border,
                    onSaveState = { json ->
                        if (interaction.snapshot != json && !reduced) onSelection()
                        interaction.save(json)
                    },
                    onCollapse = { tab.chat.collapseOpenUi(key, it) },
                    onExpand = { tab.chat.expandOpenUi(key) },
                    onContinueConversation = { sub ->
                        val target = VoiceSession.AssistantTarget(tab)
                        if (context.voiceUnlocked() && interaction.valid && tab.approvals.isEmpty() &&
                            target.resolve(runtime.agentHub, runtime.voice.voiceAgents) != null
                        ) {
                            val sent = runtime.agentHub.sendPrompt(
                                sub.agentPrompt.ifBlank { sub.displayText },
                                bin = tab.bin,
                                displayText = sub.displayText,
                            )
                            if (!sent) onOpenSettings()
                        }
                    },
                    onRunPhone = { command, args ->
                        context.voiceUnlocked() && runtime.linuxRunning && runtime.agentHub.activeTab === tab && interaction.valid &&
                            runtime.phoneBridge.runOpenUiCommand(command, args) is dev.omalauncher.linux.PhoneBridge.Answer.Ok
                    },
                    modifier = Modifier.fillMaxWidth().clipToBounds(),
                )
            }
        }
        else -> Unit
    }
}
