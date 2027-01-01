package dev.omalauncher.ui.home

import dev.omalauncher.voice.OpenUiBlockKey
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.dp
import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.omalauncher.linux.Proot
import dev.omalauncher.voice.DeckTurnLogEntry
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.voice.PlanStepStatus

@Immutable
internal sealed interface DeckFeedItem {
    val key: String
    val contentType: String

    @Immutable
    data class UserTurn(
        override val key: String,
        val message: Message,
        val imageItems: List<DeckImageItem>,
        val docFiles: List<FilePart>,
        val trimmedText: String,
        val topGap: Boolean,
        val connectTop: Boolean = false,
        val connectBottom: Boolean = false,
        val pending: dev.omalauncher.voice.QueuedPrompt? = null,
    ) : DeckFeedItem {
        override val contentType: String get() = "user"
    }

    @Immutable
    data class SystemNote(
        override val key: String,
        val text: String,
        val topGap: Boolean,
    ) : DeckFeedItem {
        override val contentType: String get() = "system-note"
    }

    @Immutable
    data class TurnHeader(
        override val key: String,
        val messageId: String,
        val mode: DeckTurnHeaderMode,
        val expanded: Boolean,
        val toggleable: Boolean,
    ) : DeckFeedItem {
        override val contentType: String get() = "tool-header"
    }

    sealed interface HistoryRow : DeckFeedItem {
        val messageId: String
    }

    @Immutable
    data class ToolsMore(
        override val key: String,
        override val messageId: String,
        val hiddenCount: Int,
    ) : HistoryRow {
        override val contentType: String get() = "tool-more"
    }

    @Immutable
    data class ToolsLess(
        override val key: String,
        override val messageId: String,
    ) : HistoryRow {
        override val contentType: String get() = "tool-more"
    }

    @Immutable
    data class ToolStep(
        override val key: String,
        override val messageId: String,
        val cardKey: String,
        val tool: ToolPart,
        val open: Boolean,
        val active: Boolean,
    ) : HistoryRow {
        override val contentType: String get() = "tool-step"
    }

    @Immutable
    data class InterimNote(
        override val key: String,
        override val messageId: String,
        val text: String,
    ) : HistoryRow {
        override val contentType: String get() = "interim-note"
    }

    @Immutable
    data class WorkflowPlan(
        override val key: String,
        val messageId: String,
        val steps: List<PlanStep>,
        val running: Boolean,
        val expanded: Boolean,
    ) : DeckFeedItem {
        override val contentType: String get() = "workflow-plan"
    }

    @Immutable
    data class AssistantBubble(
        override val key: String,
        val message: Message,
        val sources: List<SourcePart>,
        val docFiles: List<FilePart>,
        val approvalParts: List<ToolPart>,
        val renderBlocks: List<DeckRenderBlock>,
        val isStreaming: Boolean,
        val hasCopyableText: Boolean,
        val topGap: Boolean = false,
        val connectTop: Boolean = false,
        val connectBottom: Boolean = false,
    ) : DeckFeedItem {
        override val contentType: String get() = "assistant"
    }

    @Immutable
    data class OpenUiCard(
        override val key: String,
        val message: Message,
        val blockIndex: Int,
        val source: String,
        val isStreaming: Boolean,
        val hasCopyableText: Boolean,
        val topGap: Boolean = false,
        val connectTop: Boolean = false,
        val connectBottom: Boolean = false,
    ) : DeckFeedItem {
        override val contentType: String get() = "assistant-openui"
    }

    @Immutable
    data object TrailingThinking : DeckFeedItem {
        override val key: String = "tools-hdr-pending"
        override val contentType: String = "tool-header"
    }

    @Immutable
    data class InputPrompt(
        override val key: String,
        val request: InputRequest,
    ) : DeckFeedItem {
        override val contentType: String get() = "input-request"
    }

    @Immutable
    data class ErrorBanner(
        val message: String,
    ) : DeckFeedItem {
        override val key: String = "chat-error"
        override val contentType: String = "error"
    }
}

internal fun DeckFeedItem?.isAgentCard(): Boolean = when (this) {
    is DeckFeedItem.AssistantBubble, is DeckFeedItem.OpenUiCard, is DeckFeedItem.WorkflowPlan,
    is DeckFeedItem.InputPrompt, is DeckFeedItem.InterimNote, is DeckFeedItem.TurnHeader,
    is DeckFeedItem.ErrorBanner, DeckFeedItem.TrailingThinking -> true
    else -> false
}

internal fun List<DeckFeedItem>.startsGroup(index: Int): Boolean {
    val previous = getOrNull(index - 1) ?: return false
    val current = this[index]
    return when {
        current is DeckFeedItem.UserTurn -> previous !is DeckFeedItem.UserTurn
        previous is DeckFeedItem.UserTurn || previous is DeckFeedItem.SystemNote -> true
        else -> current is DeckFeedItem.SystemNote
    }
}

internal fun List<DeckFeedItem>.agentShapeAt(index: Int, continues: Boolean = false): RoundedCornerShape =
    DeckBubbleShape.shape(false, getOrNull(index - 1).isAgentCard(), getOrNull(index + 1).isAgentCard() || continues)

internal class BubbleParts(
    private val user: Boolean,
    private val top: Boolean,
    private val bottom: Boolean,
    private val count: Int,
) {
    private var next = 0

    fun nextShape(): RoundedCornerShape {
        val i = next++
        return DeckBubbleShape.shape(user, top || i > 0, bottom || i + 1 < count)
    }
}

@Immutable
internal data class DeckBubbleCorners(
    val topStartDp: Float,
    val topEndDp: Float,
    val bottomEndDp: Float,
    val bottomStartDp: Float,
) {
    fun toShape(): RoundedCornerShape =
        RoundedCornerShape(
            topStart = topStartDp.dp,
            topEnd = topEndDp.dp,
            bottomEnd = bottomEndDp.dp,
            bottomStart = bottomStartDp.dp,
        )
}

internal object DeckBubbleShape {
    const val OUTER_DP = 18f
    const val GROUPED_DP = 6f
    const val TAIL_DP = 5f

    fun corners(
        isUser: Boolean,
        connectTop: Boolean,
        connectBottom: Boolean,
    ): DeckBubbleCorners =
        if (isUser) {
            DeckBubbleCorners(
                topStartDp = OUTER_DP,
                topEndDp = if (connectTop) GROUPED_DP else OUTER_DP,
                bottomEndDp = if (connectBottom) GROUPED_DP else TAIL_DP,
                bottomStartDp = OUTER_DP,
            )
        } else {
            DeckBubbleCorners(
                topStartDp = if (connectTop) GROUPED_DP else OUTER_DP,
                topEndDp = OUTER_DP,
                bottomEndDp = OUTER_DP,
                bottomStartDp = if (connectBottom) GROUPED_DP else TAIL_DP,
            )
        }

    fun shape(
        isUser: Boolean,
        connectTop: Boolean,
        connectBottom: Boolean,
    ): RoundedCornerShape = corners(isUser, connectTop, connectBottom).toShape()
}

@Immutable
internal data class DeckFeedSnapshot(
    val items: List<DeckFeedItem>,
    val tailSignature: Long,
    val fixed: DeckFeedItem.OpenUiCard? = null,
)

internal fun normalizeDeckImageKey(
    source: String,
    cwd: String = Proot.GUEST_HOME,
): String {
    val clean = source.trim().removeSurrounding("<", ">").trim()
    if (clean.isEmpty()) return ""
    if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
        return clean
    }
    val rawPath =
        when {
            clean.startsWith("file://", ignoreCase = true) -> clean.substring(7)
            clean.startsWith("~/") -> "${Proot.GUEST_HOME}/${clean.substring(2)}"
            clean == "~" -> Proot.GUEST_HOME
            clean.startsWith("/") -> clean
            else -> {
                val base = cwd.trim().trimEnd('/').ifEmpty { Proot.GUEST_HOME }
                "$base/$clean"
            }
        }
    val normalized = normalizeUnixPath(rawPath)
    return normalized.ifEmpty { clean }
}

private fun normalizeUnixPath(path: String): String {
    val parts = ArrayList<String>(8)
    var i = 0
    val len = path.length
    while (i < len) {
        while (i < len && path[i] == '/') i++
        if (i >= len) break
        var j = i
        while (j < len && path[j] != '/') j++
        val seg = path.substring(i, j)
        when (seg) {
            "." -> Unit
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
            else -> parts += seg
        }
        i = j
    }
    return if (parts.isEmpty()) "/" else "/" + parts.joinToString("/")
}

internal fun List<DeckFeedItem>.indexOfResult(target: dev.omalauncher.voice.DeckTarget): Int =
    indexOfLast {
        when (it) {
            is DeckFeedItem.OpenUiCard -> it.message.id == target.messageId && it.blockIndex == target.blockIndex
            is DeckFeedItem.AssistantBubble -> target.blockIndex == null && it.message.id == target.messageId
            else -> false
        }
    }

internal class DeckFeedProjector {
    private class CachedSlice(
        val msg: Message,
        val topGap: Boolean,
        val isSystemNote: Boolean,
        val isLastAssistant: Boolean,
        val effectiveRunning: Boolean,
        val durationMs: Long?,
        val plan: List<PlanStep>,
        val chronology: List<DeckTurnLogEntry>,
        val groupOpen: Boolean,
        val showAll: Boolean,
        val planExpandedOverride: Boolean?,
        val openToolCardStates: List<Boolean>,
        val cwd: String,
        val items: List<DeckFeedItem>,
    )

    private class LinkedEntry(
        val base: DeckFeedItem,
        val topGap: Boolean,
        val connectTop: Boolean,
        val connectBottom: Boolean,
        val linked: DeckFeedItem,
    )

    private val sliceCache = HashMap<String, CachedSlice>()
    private val linkedCache = HashMap<String, LinkedEntry>()
    private var cachedInputRequests: List<InputRequest> = emptyList()
    private var cachedInputItems: List<DeckFeedItem.InputPrompt> = emptyList()
    private var cachedError: String? = null
    private var cachedErrorItem: DeckFeedItem.ErrorBanner? = null

    var lastCacheHits: Int = 0
        private set

    var lastCacheMisses: Int = 0
        private set

    fun project(
        state: ChatState,
        tabBusy: Boolean,
        hasPendingApprovalOrInput: Boolean,
        cwd: String,
        durationForMessage: (String) -> Long?,
        planForMessage: (String) -> List<PlanStep>?,
        chronologyForMessage: (String) -> List<DeckTurnLogEntry>?,
        isSystemNote: (String) -> Boolean,
        expandedToolGroups: Map<String, Boolean>,
        showAllToolGroups: Map<String, Boolean>,
        expandedToolCards: Map<String, Boolean>,
        planExpandedOverrides: Map<String, Boolean>,
        bubblesOnly: Boolean = false,
        pinned: OpenUiBlockKey? = null,
        pending: List<dev.omalauncher.voice.QueuedPrompt> = emptyList(),
    ): DeckFeedSnapshot {
        val messages = state.messages
        val lastMessage = messages.lastOrNull()
        val lastAssistantId = messages.lastOrNull { it.role == Role.ASSISTANT && !isSystemNote(it.id) }?.id
        val responding = tabBusy && state.error == null && state.inputRequests.isEmpty()
        val needsTrailingTyping =
            responding &&
                !hasPendingApprovalOrInput &&
                (lastMessage?.role != Role.ASSISTANT || isSystemNote(lastMessage.id))

        val out = ArrayList<DeckFeedItem>(messages.size * 2 + 4)
        val liveIds = HashSet<String>(messages.size * 2)
        var hits = 0
        var misses = 0

        val queued = if (pending.isEmpty()) emptyMap() else {
            val positions = messages.withIndex().associate { it.value.id to it.index }
            val lastUser = messages.indexOfLast { it.role == Role.USER }
            pending.filterNot { it.id in positions }.groupBy { p ->
                val anchor = positions[p.anchor] ?: messages.lastIndex
                if (p.delivery == dev.omalauncher.voice.QueueState.Queued) maxOf(anchor, lastUser) else anchor
            }
        }
        fun appendPending(items: List<dev.omalauncher.voice.QueuedPrompt>) {
            for (p in items) {
                val label = (p.displayText ?: p.text).trim().ifBlank { p.attachments.joinToString { it.displayName } }
                val msg = Message(p.id, Role.USER, listOf(TextPart(p.id, label)), createdAt = p.queuedAtMs)
                out += DeckFeedItem.UserTurn("u-${p.id}", msg, emptyList(), emptyList(), label, out.isNotEmpty(), pending = p)
            }
        }
        for (msgIndex in messages.indices) {
            if (msgIndex > 0) queued[msgIndex - 1]?.let(::appendPending)
            val msg = messages[msgIndex]
            liveIds += msg.id
            val topGap = msgIndex > 0
            val sysNote = msg.role != Role.USER && isSystemNote(msg.id)

            if (msg.role == Role.USER) {
                val prev = sliceCache[msg.id]
                if (prev != null && prev.msg === msg && prev.topGap == topGap) {
                    out.addAll(prev.items)
                    hits++
                } else {
                    val built = buildUserSlice(msg, topGap)
                    sliceCache[msg.id] =
                        CachedSlice(
                            msg = msg,
                            topGap = topGap,
                            isSystemNote = false,
                            isLastAssistant = false,
                            effectiveRunning = false,
                            durationMs = null,
                            plan = emptyList(),
                            chronology = emptyList(),
                            groupOpen = false,
                            showAll = false,
                            planExpandedOverride = null,
                            openToolCardStates = emptyList(),
                            cwd = cwd,
                            items = built,
                        )
                    out.addAll(built)
                    misses++
                }
            } else if (sysNote) {
                val prev = sliceCache[msg.id]
                if (prev != null && prev.msg === msg && prev.isSystemNote && prev.topGap == topGap) {
                    out.addAll(prev.items)
                    hits++
                } else {
                    val noteText = msg.text.trim()
                    val built =
                        if (noteText.isNotEmpty()) {
                            listOf(DeckFeedItem.SystemNote(key = "sys-${msg.id}", text = noteText, topGap = topGap))
                        } else {
                            emptyList()
                        }
                    sliceCache[msg.id] =
                        CachedSlice(
                            msg = msg,
                            topGap = topGap,
                            isSystemNote = true,
                            isLastAssistant = false,
                            effectiveRunning = false,
                            durationMs = null,
                            plan = emptyList(),
                            chronology = emptyList(),
                            groupOpen = false,
                            showAll = false,
                            planExpandedOverride = null,
                            openToolCardStates = emptyList(),
                            cwd = cwd,
                            items = built,
                        )
                    out.addAll(built)
                    misses++
                }
            } else {
                val isLastAssistant = msg.id == lastAssistantId && msg === lastMessage
                val effectiveRunning = isLastAssistant && responding && !hasPendingApprovalOrInput
                val durationMs = durationForMessage(msg.id)
                val plan = planForMessage(msg.id).orEmpty()
                val chronology = chronologyForMessage(msg.id).orEmpty()
                val groupOpen = expandedToolGroups[msg.id] == true
                val showAll = showAllToolGroups[msg.id] == true
                val planOverride = planExpandedOverrides[msg.id]

                val prev = sliceCache[msg.id]
                val openStates =
                    if (groupOpen) {
                        collectOpenToolStates(msg, chronology, showAll, expandedToolCards)
                    } else {
                        emptyList()
                    }
                val cacheValid =
                    prev != null &&
                        prev.msg === msg &&
                        !prev.isSystemNote &&
                        prev.isLastAssistant == isLastAssistant &&
                        prev.effectiveRunning == effectiveRunning &&
                        prev.durationMs == durationMs &&
                        (prev.plan === plan || prev.plan == plan) &&
                        (prev.chronology === chronology || prev.chronology == chronology) &&
                        prev.groupOpen == groupOpen &&
                        prev.showAll == showAll &&
                        prev.planExpandedOverride == planOverride &&
                        prev.openToolCardStates == openStates &&
                        prev.cwd == cwd

                if (cacheValid) {
                    out.addAll(prev.items)
                    hits++
                } else {
                    val built =
                        buildAssistantSlice(
                            msg = msg,
                            isLastAssistant = isLastAssistant,
                            tabBusy = responding,
                            hasPendingApprovalOrInput = hasPendingApprovalOrInput,
                            durationMs = durationMs,
                            msgPlan = plan,
                            chronology = chronology,
                            groupOpenRequested = groupOpen,
                            showAll = showAll,
                            expandedToolCards = expandedToolCards,
                            planExpandedOverride = planOverride,
                            cwd = cwd,
                        )
                    sliceCache[msg.id] =
                        CachedSlice(
                            msg = msg,
                            topGap = topGap,
                            isSystemNote = false,
                            isLastAssistant = isLastAssistant,
                            effectiveRunning = effectiveRunning,
                            durationMs = durationMs,
                            plan = plan,
                            chronology = chronology,
                            groupOpen = groupOpen,
                            showAll = showAll,
                            planExpandedOverride = planOverride,
                            openToolCardStates = openStates,
                            cwd = cwd,
                            items = built,
                        )
                    out.addAll(built)
                    misses++
                }
            }
        }

        queued[messages.lastIndex]?.let(::appendPending)
        if (sliceCache.size > liveIds.size) {
            val it = sliceCache.keys.iterator()
            while (it.hasNext()) {
                if (it.next() !in liveIds) it.remove()
            }
        }

        if (needsTrailingTyping) {
            out += DeckFeedItem.TrailingThinking
        }

        if (state.inputRequests.isNotEmpty()) {
            if (state.inputRequests !== cachedInputRequests && state.inputRequests != cachedInputRequests) {
                cachedInputRequests = state.inputRequests
                cachedInputItems = state.inputRequests.map { req -> DeckFeedItem.InputPrompt(key = "req-${req.id}", request = req) }
            }
            out.addAll(cachedInputItems)
        } else {
            cachedInputRequests = emptyList()
            cachedInputItems = emptyList()
        }

        val err = state.error
        if (err != null) {
            val banner =
                if (err == cachedError && cachedErrorItem != null) {
                    cachedErrorItem!!
                } else {
                    DeckFeedItem.ErrorBanner(err).also {
                        cachedError = err
                        cachedErrorItem = it
                    }
                }
            out += banner
        } else {
            cachedError = null
            cachedErrorItem = null
        }

        if (bubblesOnly) {
            out.removeAll { item ->
                when (item) {
                    is DeckFeedItem.UserTurn, is DeckFeedItem.SystemNote, is DeckFeedItem.OpenUiCard, is DeckFeedItem.WorkflowPlan -> false
                    is DeckFeedItem.AssistantBubble -> item.renderBlocks.isEmpty() && item.docFiles.isEmpty()
                    else -> true
                }
            }
        }
        val fixedIndex = if (pinned == null) -1 else out.indexOfFirst {
            it is DeckFeedItem.OpenUiCard && it.message.id == pinned.messageId && it.blockIndex == pinned.blockIndex
        }
        val fixed = if (fixedIndex < 0) null else out.removeAt(fixedIndex) as DeckFeedItem.OpenUiCard
        linkConsecutiveBubbles(out)

        lastCacheHits = hits
        lastCacheMisses = misses

        val lastPlan = lastAssistantId?.let { planForMessage(it) }
        val tailSig =
            computeTailSignature(
                lastMessageId = lastMessage?.id.orEmpty(),
                lastMessageTextLen = lastMessage?.text?.length ?: 0,
                lastMessagePartsCount = lastMessage?.parts?.size ?: 0,
                messageCount = messages.size,
                needsTrailingTyping = needsTrailingTyping,
                lastPlanSize = lastPlan?.size ?: 0,
                lastPlanDone = lastPlan?.count { it.status == PlanStepStatus.Completed || it.status == PlanStepStatus.Skipped } ?: 0,
                inputCount = state.inputRequests.size,
                error = err,
            )

        val tail = pending.fold(tailSig) { hash, entry -> 31L * hash + entry.id.hashCode() }
        return DeckFeedSnapshot(items = out, tailSignature = tail, fixed = fixed)
    }

    private fun linkConsecutiveBubbles(items: MutableList<DeckFeedItem>) {
        val liveKeys = HashSet<String>(items.size)
        for (i in items.indices) {
            val cur = items[i]
            val user = cur is DeckFeedItem.UserTurn
            if (!user && cur !is DeckFeedItem.AssistantBubble && cur !is DeckFeedItem.OpenUiCard) continue
            liveKeys += cur.key
            val prev = items.getOrNull(i - 1)
            val next = items.getOrNull(i + 1)
            val top = if (user) prev is DeckFeedItem.UserTurn else prev.isAgentCard()
            val bottom = if (user) next is DeckFeedItem.UserTurn else next.isAgentCard()
            val gap = items.startsGroup(i)
            val cached = linkedCache[cur.key]
            if (cached != null && cached.base === cur && cached.topGap == gap &&
                cached.connectTop == top && cached.connectBottom == bottom
            ) {
                items[i] = cached.linked
                continue
            }
            val linked = when (cur) {
                is DeckFeedItem.UserTurn -> cur.copy(topGap = gap, connectTop = top, connectBottom = bottom)
                is DeckFeedItem.AssistantBubble -> cur.copy(topGap = gap, connectTop = top, connectBottom = bottom)
                is DeckFeedItem.OpenUiCard -> cur.copy(topGap = gap, connectTop = top, connectBottom = bottom)
                else -> continue
            }
            linkedCache[cur.key] = LinkedEntry(cur, gap, top, bottom, linked)
            items[i] = linked
        }
        linkedCache.keys.retainAll(liveKeys)
    }

    private fun buildUserSlice(
        msg: Message,
        topGap: Boolean,
    ): List<DeckFeedItem> {
        val files = msg.parts.filterIsInstance<FilePart>()
        val images =
            files
                .filter { isImageFilePart(it.mediaType, it.url, it.filename) }
                .map { DeckImageItem(it.url, it.filename.orEmpty()) }
        val docs = files.filterNot { isImageFilePart(it.mediaType, it.url, it.filename) }
        return listOf(
            DeckFeedItem.UserTurn(
                key = "u-${msg.id}",
                message = msg,
                imageItems = images,
                docFiles = docs,
                trimmedText = msg.text.trim(),
                topGap = topGap,
            ),
        )
    }

    private fun collectOpenToolStates(
        msg: Message,
        chronology: List<DeckTurnLogEntry>,
        showAll: Boolean,
        expandedToolCards: Map<String, Boolean>,
    ): List<Boolean> {
        val hiddenTools = msg.parts.filterIsInstance<ToolPart>().filter { it.state != ToolState.APPROVAL_REQUESTED }
        val logEntries = if (chronology.isNotEmpty()) chronology else hiddenTools.map { DeckTurnLogEntry.Step(it.id) }
        if (logEntries.isEmpty()) return emptyList()
        val (startIdx, _) = selectVisibleChronologyRange(logEntries.size, showAll)
        val singleTool = hiddenTools.size == 1 && logEntries.size == 1
        val out = ArrayList<Boolean>(logEntries.size - startIdx)
        for (absIdx in startIdx until logEntries.size) {
            val entry = logEntries[absIdx]
            if (entry is DeckTurnLogEntry.Step) {
                val cardKey = "${msg.id}:${entry.toolId}:$absIdx"
                out += (expandedToolCards[cardKey] ?: singleTool)
            }
        }
        return out
    }

    fun compactResult(msg: Message?, cwd: String, busy: Boolean): List<DeckFeedItem> {
        if (msg == null || msg.role != Role.ASSISTANT) return emptyList()
        return buildAssistantSlice(
            msg, true, busy, false, null, emptyList(), emptyList(), false, false, emptyMap(), null, cwd,
        )
    }

    private fun buildAssistantSlice(
        msg: Message,
        isLastAssistant: Boolean,
        tabBusy: Boolean,
        hasPendingApprovalOrInput: Boolean,
        durationMs: Long?,
        msgPlan: List<PlanStep>,
        chronology: List<DeckTurnLogEntry>,
        groupOpenRequested: Boolean,
        showAll: Boolean,
        expandedToolCards: Map<String, Boolean>,
        planExpandedOverride: Boolean?,
        cwd: String,
    ): List<DeckFeedItem> {
        val slot =
            resolveAssistantSlot(
                msg = msg,
                isLastAssistant = isLastAssistant,
                tabBusy = tabBusy,
                hasPendingApprovalOrInput = hasPendingApprovalOrInput,
            )
        if (slot == AssistantSlotKind.Hidden && msgPlan.isEmpty() && chronology.isEmpty()) {
            return emptyList()
        }

        val out = ArrayList<DeckFeedItem>(4)
        val hiddenTools = msg.parts.filterIsInstance<ToolPart>().filter { it.state != ToolState.APPROVAL_REQUESTED }
        val logEntries = if (chronology.isNotEmpty()) chronology else hiddenTools.map { DeckTurnLogEntry.Step(it.id) }
        val isRunningTurn = tabBusy && isLastAssistant && !hasPendingApprovalOrInput
        val hasRealBubbleContent =
            msg.parts.any { p ->
                (p is TextPart && p.text.isNotBlank()) ||
                    p is FilePart ||
                    (p is ToolPart && p.state == ToolState.APPROVAL_REQUESTED)
            }
        val activeTool =
            hiddenTools.lastOrNull {
                it.state == ToolState.INPUT_AVAILABLE || it.state == ToolState.INPUT_STREAMING
            }
        val hasRunningTools = isRunningTurn && activeTool != null
        val activeToolLabel =
            activeTool?.let { t ->
                t.title?.takeIf { it.isNotBlank() }
                    ?: t.location?.takeIf { it.isNotBlank() }
                    ?: firstToolInputPreview(t.input)
                    ?: t.name
            }
        val headerMode =
            resolveTurnHeaderMode(
                toolsCount = hiddenTools.size,
                isRunningTurn = isRunningTurn,
                hasRunningTools = hasRunningTools,
                durationMs = durationMs,
                hasBubbleContent = hasRealBubbleContent,
                chronologyCount = logEntries.size,
                activeToolLabel = activeToolLabel,
            )

        if (headerMode != DeckTurnHeaderMode.None) {
            val hasToggleableLog = logEntries.isNotEmpty()
            val isGroupOpen = hasToggleableLog && groupOpenRequested
            out +=
                DeckFeedItem.TurnHeader(
                    key = "tools-hdr-${msg.id}",
                    messageId = msg.id,
                    mode = headerMode,
                    expanded = isGroupOpen,
                    toggleable = hasToggleableLog,
                )
            if (isGroupOpen) {
                val toolById = hiddenTools.associateBy { it.id }
                val activeIndex = if (hasRunningTools) logEntries.indexOfLast {
                    it is DeckTurnLogEntry.Step && it.toolId == activeTool?.id
                } else -1
                val (startIdx, hiddenOlderCount) = selectVisibleChronologyRange(logEntries.size, showAll)
                val singleTool = hiddenTools.size == 1 && logEntries.size == 1
                if (hiddenOlderCount > 0) {
                    out += DeckFeedItem.ToolsMore(key = "tools-more-${msg.id}", messageId = msg.id, hiddenCount = hiddenOlderCount)
                } else if (showAll && logEntries.size > 8) {
                    out += DeckFeedItem.ToolsLess(key = "tools-less-${msg.id}", messageId = msg.id)
                }
                for (absIdx in startIdx until logEntries.size) {
                    when (val entry = logEntries[absIdx]) {
                        is DeckTurnLogEntry.Step -> {
                            val tool = toolById[entry.toolId]
                            if (tool != null) {
                                val cardKey = "${msg.id}:${tool.id}:$absIdx"
                                val isOpen = expandedToolCards[cardKey] ?: singleTool
                                out +=
                                    DeckFeedItem.ToolStep(
                                        messageId = msg.id,
                                        key = "tool-${msg.id}-${entry.toolId}-$absIdx",
                                        cardKey = cardKey,
                                        tool = tool,
                                        open = isOpen,
                                        active = absIdx == activeIndex,
                                    )
                            }
                        }
                        is DeckTurnLogEntry.InterimNote -> {
                            out += DeckFeedItem.InterimNote(messageId = msg.id, key = "interim-${msg.id}-$absIdx", text = entry.text)
                        }
                    }
                }
            }
        }

        if (hasRealBubbleContent) {
            val sources = msg.parts.filterIsInstance<SourcePart>()
            val textParts = msg.parts.filterIsInstance<TextPart>().filter { it.text.isNotBlank() }
            val fileParts = msg.parts.filterIsInstance<FilePart>()
            val imageFileItems =
                fileParts
                    .filter { isImageFilePart(it.mediaType, it.url, it.filename) }
                    .map { DeckImageItem(it.url, it.filename.orEmpty()) }
            val docFiles = fileParts.filterNot { isImageFilePart(it.mediaType, it.url, it.filename) }
            val approvalParts = msg.parts.filterIsInstance<ToolPart>().filter { it.state == ToolState.APPROVAL_REQUESTED }
            val combinedSegments = textParts.flatMap { parseDeckMarkdownSegments(it.text) }
            val renderBlocks =
                groupDeckRenderBlocks(
                    fileImages = imageFileItems,
                    segments = combinedSegments,
                    canonicalKey = { src -> normalizeDeckImageKey(src, cwd) },
                )
            val isStreaming = textParts.any { it.isStreaming }
            val hasCopyableText = textParts.isNotEmpty()
            val hasOpenUi = renderBlocks.any { it is DeckRenderBlock.OpenUi }
            if (!hasOpenUi) {
                out +=
                    DeckFeedItem.AssistantBubble(
                        key = "a-${msg.id}",
                        message = msg,
                        sources = sources,
                        docFiles = docFiles,
                        approvalParts = approvalParts,
                        renderBlocks = renderBlocks,
                        isStreaming = isStreaming,
                        hasCopyableText = hasCopyableText,
                    )
            } else {
                var pendingBlocks = ArrayList<DeckRenderBlock>()
                var pendingDocs = docFiles
                var chunkIndex = 0
                val lastMdIndex = renderBlocks.indexOfLast { it is DeckRenderBlock.Markdown }

                fun flushChunk(
                    includeApprovals: Boolean,
                    chunkHasLastMd: Boolean,
                ) {
                    val approvals = if (includeApprovals) approvalParts else emptyList()
                    if (pendingBlocks.isEmpty() && pendingDocs.isEmpty() && approvals.isEmpty()) return
                    val chunkKey = if (chunkIndex == 0) "a-${msg.id}" else "a-${msg.id}-p$chunkIndex"
                    chunkIndex++
                    out +=
                        DeckFeedItem.AssistantBubble(
                            key = chunkKey,
                            message = msg,
                            sources = sources,
                            docFiles = pendingDocs,
                            approvalParts = approvals,
                            renderBlocks = pendingBlocks,
                            isStreaming = isStreaming && chunkHasLastMd,
                            hasCopyableText = hasCopyableText,
                        )
                    pendingBlocks = ArrayList()
                    pendingDocs = emptyList()
                }

                var chunkHasLastMd = false
                for ((idx, block) in renderBlocks.withIndex()) {
                    if (block is DeckRenderBlock.OpenUi) {
                        flushChunk(includeApprovals = false, chunkHasLastMd = chunkHasLastMd)
                        chunkHasLastMd = false
                        out +=
                            DeckFeedItem.OpenUiCard(
                                key = "oui-${msg.id}-${block.blockIndex}",
                                message = msg,
                                blockIndex = block.blockIndex,
                                source = block.source,
                                isStreaming = isStreaming && !block.closed,
                                hasCopyableText = hasCopyableText,
                            )
                    } else {
                        if (idx == lastMdIndex) chunkHasLastMd = true
                        pendingBlocks += block
                    }
                }
                flushChunk(includeApprovals = true, chunkHasLastMd = chunkHasLastMd)
            }
        }

        if (msgPlan.isNotEmpty()) {
            val planExpanded = planExpandedOverride ?: defaultPlanExpanded(isRunningTurn, msgPlan)
            out +=
                DeckFeedItem.WorkflowPlan(
                    key = "plan-${msg.id}",
                    messageId = msg.id,
                    steps = msgPlan,
                    running = isRunningTurn,
                    expanded = planExpanded,
                )
        }

        return out
    }

    private fun computeTailSignature(
        lastMessageId: String,
        lastMessageTextLen: Int,
        lastMessagePartsCount: Int,
        messageCount: Int,
        needsTrailingTyping: Boolean,
        lastPlanSize: Int,
        lastPlanDone: Int,
        inputCount: Int,
        error: String?,
    ): Long {
        var h = 1125899906842597L
        h = 31L * h + lastMessageId.hashCode()
        h = 31L * h + lastMessageTextLen
        h = 31L * h + lastMessagePartsCount
        h = 31L * h + messageCount
        h = 31L * h + if (needsTrailingTyping) 1L else 0L
        h = 31L * h + lastPlanSize
        h = 31L * h + lastPlanDone
        h = 31L * h + inputCount
        h = 31L * h + (error?.hashCode() ?: 0)
        return h
    }
}
