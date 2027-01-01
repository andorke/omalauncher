package dev.omalauncher.voice

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.ui.home.openui.CardInteraction
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.finishStreaming
import dev.ai.elements.core.chat.reduce
import dev.ai.elements.core.model.ApprovalAnswers
import dev.ai.elements.core.model.ChatStatus
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Part
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolKind
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

@Immutable
sealed interface DeckTurnLogEntry {
    @Immutable
    data class Step(val toolId: String) : DeckTurnLogEntry

    @Immutable
    data class InterimNote(val text: String) : DeckTurnLogEntry
}

@Immutable
data class OpenUiBlockKey(
    val messageId: String,
    val blockIndex: Int,
)

internal class DeckTarget(val messageId: String, val blockIndex: Int?, val epoch: Long)

internal class ReplyCursor {
    var visible: String? = null

    companion object {
        const val FRAME_MS = 40L
        const val MAX_FRAMES = 60
    }
}

@Stable
class AgentChatProjection(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var state by mutableStateOf(ChatState())
        private set

    val messageModels = mutableStateMapOf<String, String>()
    val messageDurationsMs = mutableStateMapOf<String, Long>()
    val messagePlans = mutableStateMapOf<String, List<PlanStep>>()
    val messageChronology = mutableStateMapOf<String, List<DeckTurnLogEntry>>()
    val systemNoteMessageIds = mutableStateMapOf<String, Boolean>()
    val openUiCollapsed = mutableStateMapOf<OpenUiBlockKey, String>()
    private val interactions = mutableStateMapOf<OpenUiBlockKey, CardInteraction>()
    internal var pinnedCard by mutableStateOf<OpenUiBlockKey?>(null)
    internal var handoff by mutableStateOf<DeckTarget?>(null)
    internal var epoch by mutableStateOf(0L)
        private set

    internal fun interaction(key: OpenUiBlockKey) = interactions.getOrPut(key) { CardInteraction() }

    internal fun clearConfirmations() {
        interactions.values.forEach { it.dismiss() }
    }

    private val replyCursors = mutableMapOf<Pair<String, Int>, ReplyCursor>()
    private var replyId: String? = null
    private var lastChunkAt = 0L

    internal fun replyCursor(messageId: String, key: String, index: Int): ReplyCursor? {
        if (messageId != replyId || clock() - lastChunkAt !in 0L..(ReplyCursor.FRAME_MS * ReplyCursor.MAX_FRAMES)) return null
        return replyCursors.getOrPut(key to index) { ReplyCursor() }
    }

    private fun resetReply() {
        replyId = null
        replyCursors.clear()
    }

    private fun resetCards() {
        resetReply()
        interactions.values.forEach { it.invalidate() }
        interactions.clear()
        openUiCollapsed.clear()
        messageModels.clear()
        pinnedCard = null
        handoff = null
        epoch++
    }

    private var seq = 0
    private var activeAssistantId: String? = null
    private var activeTextId: String? = null
    private var activeReasoningId: String? = null
    private var activeToolId: String? = null
    private val toolIdsByCallId = HashMap<String, String>()
    private val messageStartedAtMs = HashMap<String, Long>()

    fun hydrateFromTranscript(entries: List<VoiceSession.Entry>) {
        if (entries.isEmpty()) {
            reset()
            return
        }
        val built = ArrayList<Message>(entries.size)
        val pendingUserParts = ArrayList<Part>()
        var pendingUserHasText = false
        var pendingUserAt = 0L
        val pendingAssistantParts = ArrayList<Part>()
        val pendingAssistantChronology = ArrayList<DeckTurnLogEntry>()
        var pendingAssistantPlan: List<PlanStep> = emptyList()
        var pendingAssistantAt = 0L
        var knownModel: String? = null
        val models = HashMap<String, String>()
        val hydratedPlans = HashMap<String, List<PlanStep>>()
        val hydratedChronology = HashMap<String, List<DeckTurnLogEntry>>()
        val hydratedSystemNotes = HashMap<String, Boolean>()
        var t = clock() - entries.size * 1000L

        fun flushPendingUser() {
            if (pendingUserParts.isEmpty()) return
            built += Message(nextId("u"), Role.USER, pendingUserParts.toList(), createdAt = pendingUserAt)
            pendingUserParts.clear()
            pendingUserHasText = false
        }

        fun flushPendingAssistant() {
            if (pendingAssistantParts.isEmpty() && pendingAssistantPlan.isEmpty()) return
            val id = nextId("a")
            built += Message(id, Role.ASSISTANT, pendingAssistantParts.toList(), createdAt = pendingAssistantAt)
            knownModel?.let { models[id] = it }
            knownModel = null
            if (pendingAssistantPlan.isNotEmpty()) {
                hydratedPlans[id] = pendingAssistantPlan
            }
            if (pendingAssistantChronology.isNotEmpty()) {
                hydratedChronology[id] = pendingAssistantChronology.toList()
            }
            pendingAssistantParts.clear()
            pendingAssistantChronology.clear()
            pendingAssistantPlan = emptyList()
        }

        for (e in entries) {
            t += 1000L
            when (e.who) {
                "you" -> {
                    flushPendingAssistant()
                    if (pendingUserHasText) flushPendingUser()
                    if (pendingUserParts.isEmpty()) pendingUserAt = t
                    pendingUserParts += TextPart(nextId("p"), e.text)
                    pendingUserHasText = true
                }
                "you-image" -> {
                    flushPendingAssistant()
                    if (pendingUserHasText) flushPendingUser()
                    if (pendingUserParts.isEmpty()) pendingUserAt = t
                    val file = e.text.substringBefore('|')
                    pendingUserParts += FilePart(nextId("f"), "image/png", "file://$file", file.substringAfterLast('/'))
                }
                "you-file" -> {
                    flushPendingAssistant()
                    if (pendingUserHasText) flushPendingUser()
                    val segs = e.text.split('|')
                    val host = segs.getOrNull(0).orEmpty()
                    val mime = segs.getOrNull(2).orEmpty().ifBlank { "application/octet-stream" }
                    val name = segs.getOrNull(3).orEmpty().ifBlank { host.substringAfterLast('/') }
                    if (host.isNotEmpty()) {
                        if (pendingUserParts.isEmpty()) pendingUserAt = t
                        pendingUserParts += FilePart(nextId("f"), mime, "file://$host", name)
                    }
                }
                "image" -> {
                    flushPendingUser()
                    if (pendingAssistantParts.isEmpty() && pendingAssistantPlan.isEmpty()) pendingAssistantAt = t
                    val file = e.text.substringBefore('|')
                    val name = e.text.substringAfterLast('|').substringAfterLast('/')
                    pendingAssistantParts += FilePart(nextId("f"), "image/png", "file://$file", name)
                }
                "plan" -> {
                    val parsed = decodePlanSteps(e.text)
                    if (parsed.isNotEmpty()) {
                        flushPendingUser()
                        if (pendingAssistantParts.isEmpty() && pendingAssistantPlan.isEmpty()) pendingAssistantAt = t
                        pendingAssistantPlan = parsed
                    }
                }
                "note" -> {
                    val trimmed = e.text.trim()
                    if (trimmed.startsWith("✓ ") || trimmed.startsWith("✗ ")) {
                        flushPendingUser()
                        if (pendingAssistantParts.isEmpty() && pendingAssistantPlan.isEmpty()) pendingAssistantAt = t
                        val failed = trimmed.startsWith("✗ ")
                        val label = trimmed.substring(2).trim().ifEmpty { trimmed }
                        val id = nextId("tool")
                        val tmp =
                            Message(id, Role.ASSISTANT, emptyList(), createdAt = t)
                                .reduce(
                                    ChatEvent.ToolInputAvailable(
                                        id = id,
                                        name = "run",
                                        input = buildJsonObject { put("target", label) }.toString(),
                                        title = label,
                                    ),
                                    t,
                                )
                                .reduce(if (failed) ChatEvent.ToolError(id, label) else ChatEvent.ToolOutput(id, ""), t)
                        pendingAssistantParts += tmp.parts
                        pendingAssistantChronology += DeckTurnLogEntry.Step(id)
                    } else if (trimmed.isNotEmpty()) {
                        flushPendingUser()
                        flushPendingAssistant()
                        val noteId = e.call?.let { "petr-call-${it.id}" } ?: nextId("sys")
                        built += Message(noteId, Role.ASSISTANT, listOf(TextPart(nextId("p"), trimmed)), createdAt = t)
                        hydratedSystemNotes[noteId] = true
                    }
                }
                else -> {
                    if (e.text.isNotBlank()) {
                        flushPendingUser()
                        if (pendingAssistantParts.isEmpty() && pendingAssistantPlan.isEmpty()) pendingAssistantAt = t
                        if (e.model != null) knownModel = e.model
                        pendingAssistantParts += TextPart(nextId("p"), e.text)
                    }
                }
            }
        }
        flushPendingUser()
        flushPendingAssistant()
        activeAssistantId = null
        activeTextId = null
        activeReasoningId = null
        activeToolId = null
        toolIdsByCallId.clear()
        messageStartedAtMs.clear()
        messageDurationsMs.clear()
        messagePlans.clear()
        messagePlans.putAll(hydratedPlans)
        messageChronology.clear()
        messageChronology.putAll(hydratedChronology)
        systemNoteMessageIds.clear()
        systemNoteMessageIds.putAll(hydratedSystemNotes)
        resetCards()
        messageModels.putAll(models)
        state = ChatState(messages = built, status = ChatStatus.READY)
    }

    fun onUserPrompt(
        text: String,
        imagePaths: List<String> = emptyList(),
        attachments: List<DeckAttachment> = emptyList(),
        now: Long = clock(),
        model: String? = null,
        promptId: String? = null,
        correction: Boolean = false,
    ) {
        if (!correction) {
            clearConfirmations()
            resetReply()
            if (activeAssistantId != null) finishActive(now, error = null, markRunningAsError = false)
        }
        val seenUrls = HashSet<String>()
        val parts =
            buildList {
                for (att in attachments) {
                    when (att) {
                        is DeckAttachment.Image -> {
                            val url = "file://${att.hostFile.absolutePath}"
                            if (seenUrls.add(url)) add(FilePart(nextId("f"), att.mime, url, att.displayName))
                        }
                        is DeckAttachment.FileItem -> {
                            val url = "file://${att.hostFile.absolutePath}"
                            if (seenUrls.add(url)) add(FilePart(nextId("f"), att.mime, url, att.displayName))
                        }
                        is DeckAttachment.PastedText ->
                            if (att.text.isNotBlank()) add(TextPart(nextId("p"), att.text))
                    }
                }
                for (path in imagePaths) {
                    val url = "file://$path"
                    if (seenUrls.add(url)) add(FilePart(nextId("f"), "image/png", url, path.substringAfterLast('/')))
                }
                if (text.isNotBlank()) add(TextPart(nextId("p"), text))
            }
        val userMsg = Message(promptId ?: nextId("u"), Role.USER, parts, createdAt = now)
        if (correction) {
            state = state.copy(messages = state.messages + userMsg)
            return
        }
        val assistantId = nextId("a")
        if (model != null) messageModels[assistantId] = model
        val assistantMsg = Message(assistantId, Role.ASSISTANT, emptyList(), createdAt = now + 1)
        activeAssistantId = assistantId
        activeTextId = null
        activeReasoningId = null
        activeToolId = null
        toolIdsByCallId.clear()
        messageStartedAtMs[assistantId] = now
        state =
            state.copy(
                messages = state.messages + userMsg + assistantMsg,
                status = ChatStatus.SUBMITTED,
                error = null,
            )
    }

    fun onThinking(now: Long = clock()) {
        ensureActiveAssistant(now)
        if (activeReasoningId == null) {
            val id = nextId("r")
            activeReasoningId = id
            reduceActive(ChatEvent.ReasoningDelta(id, ""), now, nextStatus = ChatStatus.STREAMING)
        } else if (state.status != ChatStatus.STREAMING) {
            state = state.copy(status = ChatStatus.STREAMING)
        }
    }

    fun onPlanUpdate(
        steps: List<PlanStep>,
        now: Long = clock(),
    ) {
        if (steps.isEmpty()) return
        ensureActiveAssistant(now)
        val aid = activeAssistantId ?: return
        messagePlans[aid] = steps.toList()
        state = state.copy(status = ChatStatus.STREAMING)
    }

    fun onText(
        chunk: String,
        now: Long = clock(),
    ) {
        if (chunk.isEmpty()) return
        ensureActiveAssistant(now)
        if (replyId != activeAssistantId) {
            resetReply()
            replyId = activeAssistantId
        }
        lastChunkAt = now
        closeReasoning(now)
        completeRunningTool(now)
        val tid = activeTextId ?: nextId("t").also { activeTextId = it }
        reduceActive(
            event = ChatEvent.TextDelta(tid, chunk),
            now = now,
            nextStatus = ChatStatus.STREAMING,
            clearError = true,
        )
    }

    fun onStep(
        act: Act,
        label: String,
        sub: Boolean,
        callId: String? = null,
        detail: String = "",
        inputJson: String? = null,
        location: String? = null,
        now: Long = clock(),
    ) {
        ensureActiveAssistant(now)
        closeReasoning(now)
        closeText(now)
        val existingToolId = callId?.takeIf { it.isNotBlank() }?.let { toolIdsByCallId[it] }
        if (existingToolId != null) {
            val richTitle = detail.trim().takeIf { it.isNotEmpty() && it.length > label.length } ?: label
            onStepUpdate(
                callId = callId,
                title = richTitle,
                detail = detail.trim().takeIf { it.isNotEmpty() },
                inputJson = inputJson,
                now = now,
            )
            return
        }
        archiveActiveTextIntoChronology()
        completeRunningTool(now)
        val id = nextId("tool")
        activeToolId = id
        if (!callId.isNullOrBlank()) toolIdsByCallId[callId] = id
        val normalizedInput =
            inputJson?.takeIf { it.isNotBlank() }
                ?: buildJsonObject {
                    val primary = detail.trim().ifEmpty { act.what.trim() }
                    if (primary.isNotEmpty()) {
                        val field = if (act.verb == Act.Verb.Run) "command" else "target"
                        put(field, primary)
                    }
                    if (!location.isNullOrBlank() && location != primary) put("path", location)
                }.toString()
        val loc = location?.takeIf { it.isNotBlank() } ?: act.what.takeIf { it.isNotEmpty() && isFileVerb(act.verb) }
        val richTitle = detail.trim().takeIf { it.isNotEmpty() && it.length > label.length } ?: label
        reduceActive(
            ChatEvent.ToolInputAvailable(
                id = id,
                name = act.verb.name.lowercase(),
                input = normalizedInput,
                title = richTitle,
                kind = if (sub) ToolKind.Delegation(task = label) else ToolKind.Function,
                category = null,
                location = loc,
            ),
            now,
            nextStatus = ChatStatus.STREAMING,
        )
        activeAssistantId?.let { aid ->
            appendChronology(aid, DeckTurnLogEntry.Step(id))
        }
    }

    fun onStepUpdate(
        callId: String? = null,
        title: String? = null,
        detail: String? = null,
        inputJson: String? = null,
        output: String? = null,
        error: String? = null,
        done: Boolean = false,
        now: Long = clock(),
    ) {
        val targetId = callId?.let { toolIdsByCallId[it] } ?: activeToolId ?: return
        val msgs = state.messages.toMutableList()
        val msgIdx = msgs.indexOfLast { m -> m.parts.any { it.id == targetId } }
        if (msgIdx < 0) return
        val msg = msgs[msgIdx]
        val updatedParts =
            msg.parts.map { part ->
                if (part is ToolPart && part.id == targetId) {
                    val nextInput =
                        inputJson?.takeIf { it.isNotBlank() }
                            ?: detail?.takeIf { it.isNotBlank() }?.let { d ->
                                buildJsonObject { put("command", d) }.toString()
                            }
                            ?: part.input
                    val nextTitle = title?.takeIf { it.isNotBlank() } ?: part.title
                    val nextState =
                        when {
                            error != null -> ToolState.OUTPUT_ERROR
                            done || output != null -> ToolState.OUTPUT_AVAILABLE
                            else -> part.state
                        }
                    part.copy(
                        title = nextTitle,
                        input = nextInput,
                        state = nextState,
                        output = output ?: if (nextState == ToolState.OUTPUT_AVAILABLE) (part.output ?: "") else part.output,
                        errorText = error ?: part.errorText,
                    )
                } else {
                    part
                }
            }
        msgs[msgIdx] = msg.copy(parts = updatedParts)
        if (done && targetId == activeToolId) activeToolId = null
        state = state.copy(messages = msgs)
    }

    fun onAutoApproved(
        act: Act,
        label: String,
        detail: String,
        callId: String? = null,
        now: Long = clock(),
    ) {
        val trimmed = detail.trim()
        val existingId = callId?.takeIf { it.isNotBlank() }?.let { toolIdsByCallId[it] } ?: activeToolId
        if (existingId != null) {
            if (trimmed.isNotEmpty()) {
                onStepUpdate(callId = callId, detail = trimmed, now = now)
            }
            return
        }
        onStep(act = act, label = label, sub = false, callId = callId, detail = trimmed, now = now)
    }

    fun onAsk(
        approval: VoiceSession.Approval,
        now: Long = clock(),
    ) {
        ensureActiveAssistant(now)
        closeReasoning(now)
        closeText(now)
        completeRunningTool(now)
        val inputJson =
            buildJsonObject {
                if (approval.act.what.isNotEmpty()) put("target", approval.act.what)
                if (approval.detail.isNotEmpty()) put("command", approval.detail)
            }.toString()
        reduceActive(
            ChatEvent.ToolInputAvailable(
                id = approval.id,
                name = approval.act.verb.name.lowercase(),
                input = inputJson,
                title = approval.label,
                category = null,
                location = approval.act.what.takeIf { it.isNotEmpty() && isFileVerb(approval.act.verb) },
            ),
            now,
        )
        reduceActive(
            ChatEvent.ToolApprovalRequest(
                id = approval.id,
                answers = ApprovalAnswers(reason = true, editInput = false),
            ),
            now,
        )
        state = state.copy(status = ChatStatus.STREAMING)
    }

    fun onApprovalResolved(
        id: String,
        allow: Boolean,
        reason: String? = null,
        now: Long = clock(),
    ) {
        val event = if (allow) ChatEvent.ToolApproved(id) else ChatEvent.ToolDenied(id, reason)
        if (activeAssistantId != null) {
            reduceActive(event, now)
            if (allow) activeToolId = id
        } else {
            val msgs = state.messages.toMutableList()
            val idx = msgs.indexOfLast { m -> m.parts.any { it.id == id } }
            if (idx >= 0) {
                msgs[idx] = msgs[idx].reduce(event, now)
                state = state.copy(messages = msgs)
            }
        }
    }

    fun onQuestion(
        approval: VoiceSession.Approval,
        now: Long = clock(),
    ) {
        ensureActiveAssistant(now)
        closeReasoning(now)
        closeText(now)
        val choices = approval.choices.orEmpty()
        val schema =
            if (choices.isNotEmpty()) {
                buildJsonObject {
                    put("type", "object")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                QUESTION_FIELD,
                                buildJsonObject {
                                    put("type", "string")
                                    put("enum", JsonArray(choices.map { JsonPrimitive(it) }))
                                },
                            )
                        },
                    )
                    put("required", JsonArray(listOf(JsonPrimitive(QUESTION_FIELD))))
                }
            } else {
                null
            }
        val req = InputRequest(id = approval.id, message = approval.label, schema = schema)
        state = state.copy(inputRequests = state.inputRequests.filterNot { it.id == approval.id } + req)
    }

    fun onQuestionResolved(
        id: String,
        answer: String?,
        now: Long = clock(),
    ) {
        val remaining = state.inputRequests.filterNot { it.id == id }
        val msgs =
            if (!answer.isNullOrBlank()) {
                state.messages + Message(nextId("u"), Role.USER, listOf(TextPart(nextId("p"), answer)), createdAt = now)
            } else {
                state.messages
            }
        state = state.copy(messages = msgs, inputRequests = remaining)
    }

    fun onImage(
        localPath: String,
        guestPath: String,
        now: Long = clock(),
    ) {
        ensureActiveAssistant(now)
        val name = guestPath.substringAfterLast('/')
        reduceActive(ChatEvent.File(nextId("f"), "image/png", "file://$localPath"), now)
        if (name.isNotEmpty()) {
            val msgs = state.messages.toMutableList()
            val idx = msgs.indexOfLast { it.id == activeAssistantId }
            if (idx >= 0) {
                val m = msgs[idx]
                val last = m.parts.lastOrNull() as? FilePart
                if (last != null && last.filename == null) {
                    msgs[idx] = m.copy(parts = m.parts.dropLast(1) + last.copy(filename = name))
                    state = state.copy(messages = msgs)
                }
            }
        }
    }

    fun onUserMessage(
        text: String,
        now: Long = clock(),
    ) {
        if (text.isBlank()) return
        state = state.copy(messages = state.messages + Message(nextId("u"), Role.USER, listOf(TextPart(nextId("p"), text)), createdAt = now))
    }

    internal fun recordCall(callId: String, text: String, update: Boolean): Boolean {
        val id = "petr-call-$callId"
        val index = state.messages.indexOfFirst { it.id == id }
        if (update != (index >= 0)) return false
        val parts = listOf(TextPart("$id-body", text))
        val messages = state.messages.toMutableList()
        if (update) {
            messages[index] = messages[index].copy(parts = parts)
        } else {
            systemNoteMessageIds[id] = true
            messages += Message(id, Role.ASSISTANT, parts, createdAt = clock())
        }
        state = state.copy(messages = messages)
        return true
    }

    fun onNote(
        text: String,
        now: Long = clock(),
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val id = nextId("sys")
        systemNoteMessageIds[id] = true
        state = state.copy(messages = state.messages + Message(id, Role.ASSISTANT, listOf(TextPart(nextId("p"), trimmed)), createdAt = now))
    }

    fun onDone(
        error: String?,
        cancelled: Boolean,
        now: Long = clock(),
    ) {
        finishActive(now, error = error, markRunningAsError = error != null)
        if (cancelled) {
            state = state.copy(status = ChatStatus.READY, inputRequests = emptyList())
        }
    }

    fun onFailed(
        message: String,
        now: Long = clock(),
    ) {
        finishActive(now, error = message, markRunningAsError = true)
    }

    fun onDismissError() {
        state = state.copy(error = null, status = if (state.status == ChatStatus.ERROR) ChatStatus.READY else state.status)
    }

    fun reset() {
        activeAssistantId = null
        activeTextId = null
        activeReasoningId = null
        activeToolId = null
        toolIdsByCallId.clear()
        messageStartedAtMs.clear()
        messageDurationsMs.clear()
        messagePlans.clear()
        messageChronology.clear()
        systemNoteMessageIds.clear()
        resetCards()
        state = ChatState()
    }

    internal fun cardStateForCall(key: OpenUiBlockKey): String? = interactions[key]?.snapshot

    internal fun cardSelectionsForCall() = interactions.mapValues { it.value.snapshot }

    fun openUiState(key: OpenUiBlockKey): String? = interaction(key).snapshot

    fun saveOpenUiState(
        key: OpenUiBlockKey,
        json: String,
    ) {
        interaction(key).save(json)
    }

    fun collapseOpenUi(
        key: OpenUiBlockKey,
        summary: String,
    ) {
        interaction(key).dismiss()
        openUiCollapsed[key] = summary
    }

    fun expandOpenUi(key: OpenUiBlockKey) {
        openUiCollapsed.remove(key)
    }

    fun lastUserPrompt(): String? = state.messages.lastOrNull { it.role == Role.USER }?.text?.takeIf { it.isNotBlank() }

    private fun appendChronology(
        messageId: String,
        entry: DeckTurnLogEntry,
    ) {
        messageChronology[messageId] = messageChronology[messageId].orEmpty() + entry
    }

    private fun archiveActiveTextIntoChronology() {
        val aid = activeAssistantId ?: return
        val msgs = state.messages.toMutableList()
        val idx = msgs.indexOfLast { it.id == aid }
        if (idx < 0) return
        val msg = msgs[idx]
        val interimTexts = msg.parts.filterIsInstance<TextPart>().map { it.text.trim() }.filter { it.isNotEmpty() }
        if (interimTexts.isEmpty()) return
        val remainingParts = msg.parts.filterNot { it is TextPart }
        msgs[idx] = msg.copy(parts = remainingParts)
        val combined = interimTexts.joinToString("\n\n")
        appendChronology(aid, DeckTurnLogEntry.InterimNote(combined))
        state = state.copy(messages = msgs)
    }

    private fun ensureActiveAssistant(now: Long) {
        if (activeAssistantId != null) return
        val id = nextId("a")
        activeAssistantId = id
        messageStartedAtMs[id] = now
        state = state.copy(messages = state.messages + Message(id, Role.ASSISTANT, emptyList(), createdAt = now))
    }

    private fun recordMessageDuration(
        messageId: String,
        now: Long,
    ) {
        val started = messageStartedAtMs.remove(messageId) ?: return
        val elapsed = (now - started).coerceAtLeast(100L)
        messageDurationsMs[messageId] = elapsed
    }

    private fun closeReasoning(now: Long) {
        val rid = activeReasoningId ?: return
        activeReasoningId = null
        reduceActive(ChatEvent.ReasoningEnd(rid), now)
    }

    private fun closeText(now: Long) {
        val tid = activeTextId ?: return
        activeTextId = null
        reduceActive(ChatEvent.TextEnd(tid), now)
    }

    private fun completeRunningTool(
        now: Long,
        error: String? = null,
    ) {
        val id = activeToolId ?: return
        activeToolId = null
        val event = if (error != null) ChatEvent.ToolError(id, error) else ChatEvent.ToolOutput(id, "")
        reduceActive(event, now)
    }

    private fun finishActive(
        now: Long,
        error: String?,
        markRunningAsError: Boolean,
    ) {
        closeReasoning(now)
        closeText(now)
        completeRunningTool(now, error = if (markRunningAsError) error ?: "failed" else null)
        val aid = activeAssistantId
        val msgs = state.messages.toMutableList()
        if (aid != null) {
            val idx = msgs.indexOfLast { it.id == aid }
            if (idx >= 0) {
                var finished = msgs[idx].finishStreaming(now)
                finished =
                    finished.copy(
                        parts =
                            finished.parts.map { part ->
                                if (part is ToolPart && (part.state == ToolState.INPUT_AVAILABLE || part.state == ToolState.INPUT_STREAMING)) {
                                    if (markRunningAsError) {
                                        part.copy(state = ToolState.OUTPUT_ERROR, errorText = error ?: "failed")
                                    } else {
                                        part.copy(state = ToolState.OUTPUT_AVAILABLE, output = part.output ?: "")
                                    }
                                } else {
                                    part
                                }
                            },
                    )
                val hasFinalVisible =
                    finished.parts.any { p ->
                        (p is TextPart && p.text.isNotBlank()) ||
                            p is FilePart ||
                            (p is ToolPart && p.state == ToolState.APPROVAL_REQUESTED)
                    }
                if (!hasFinalVisible) {
                    val log = messageChronology[aid].orEmpty()
                    val lastNoteIdx = log.indexOfLast { it is DeckTurnLogEntry.InterimNote }
                    if (lastNoteIdx >= 0) {
                        val restored = (log[lastNoteIdx] as DeckTurnLogEntry.InterimNote).text
                        val updatedLog = log.toMutableList().apply { removeAt(lastNoteIdx) }
                        if (updatedLog.isEmpty()) messageChronology.remove(aid) else messageChronology[aid] = updatedLog
                        finished = finished.copy(parts = finished.parts + TextPart(nextId("p"), restored))
                    }
                }
                val existingPlan = messagePlans[aid]
                if (existingPlan != null && markRunningAsError) {
                    messagePlans[aid] =
                        existingPlan.map { step ->
                            if (step.status == PlanStepStatus.InProgress) step.copy(status = PlanStepStatus.Failed) else step
                        }
                }
                if (finished.parts.isEmpty() && existingPlan.isNullOrEmpty() && messageChronology[aid].isNullOrEmpty() && error == null) {
                    msgs.removeAt(idx)
                    messageStartedAtMs.remove(aid)
                } else {
                    msgs[idx] = finished
                    recordMessageDuration(aid, now)
                }
            }
        }
        activeAssistantId = null
        activeTextId = null
        activeReasoningId = null
        activeToolId = null
        toolIdsByCallId.clear()
        state =
            state.copy(
                messages = msgs,
                status = if (error != null) ChatStatus.ERROR else ChatStatus.READY,
                error = error,
            )
    }

    private fun reduceActive(
        event: ChatEvent,
        now: Long,
        nextStatus: ChatStatus? = null,
        clearError: Boolean = false,
    ) {
        val aid = activeAssistantId ?: return
        val msgs = state.messages.toMutableList()
        val idx = msgs.indexOfLast { it.id == aid }
        if (idx < 0) return
        msgs[idx] = msgs[idx].reduce(event, now)
        state =
            state.copy(
                messages = msgs,
                status = nextStatus ?: state.status,
                error = if (clearError) null else state.error,
            )
    }

    private fun nextId(prefix: String): String = "$prefix-${++seq}"

    companion object {
        const val QUESTION_FIELD = "answer"

        fun questionChoices(request: InputRequest): List<String> {
            val fields = request.schema?.get("properties") as? kotlinx.serialization.json.JsonObject
            val answer = fields?.get(QUESTION_FIELD) as? kotlinx.serialization.json.JsonObject
            val values = answer?.get("enum") as? JsonArray
            return values.orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }

        fun extractAnswer(response: InputResponse): String? =
            when (response) {
                is InputResponse.Accept -> response.content?.get(QUESTION_FIELD)?.jsonPrimitive?.contentOrNull
                InputResponse.Decline, InputResponse.Cancel -> null
            }

        private fun isFileVerb(verb: Act.Verb): Boolean =
            verb == Act.Verb.Read || verb == Act.Verb.Write || verb == Act.Verb.Edit || verb == Act.Verb.Delete
    }
}
