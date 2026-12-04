package dev.omalauncher.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

class AgentChatProjection(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var state by mutableStateOf(ChatState())
        private set

    internal var pendingOutgoingMessageId by mutableStateOf<String?>(null)
        private set

    val messageDurationsMs = mutableStateMapOf<String, Long>()
    val messagePlans = mutableStateMapOf<String, List<PlanStep>>()

    private var seq = 0
    private var activeAssistantId: String? = null
    private var activeTextId: String? = null
    private var activeReasoningId: String? = null
    private var activeToolId: String? = null
    private val toolIdsByCallId = HashMap<String, String>()
    private val messageStartedAtMs = HashMap<String, Long>()

    fun hydrateFromTranscript(entries: List<VoiceSession.Entry>) {
        pendingOutgoingMessageId = null
        if (entries.isEmpty()) {
            reset()
            return
        }
        val built = ArrayList<Message>(entries.size)
        val pendingTools = ArrayList<Part>()
        var t = clock() - entries.size * 1000L
        fun flushPendingTools(at: Long) {
            if (pendingTools.isEmpty()) return
            built += Message(nextId("a"), Role.ASSISTANT, pendingTools.toList(), createdAt = at)
            pendingTools.clear()
        }
        for ((index, e) in entries.withIndex()) {
            t += 1000L
            when (e.who) {
                "you" -> {
                    flushPendingTools(t - 1L)
                    built += Message(nextId("u"), Role.USER, listOf(TextPart(nextId("p"), e.text)), createdAt = t)
                }
                "you-image" -> {
                    flushPendingTools(t - 1L)
                    val file = e.text.substringBefore('|')
                    built += Message(nextId("u"), Role.USER, listOf(FilePart(nextId("f"), "image/png", "file://$file", file.substringAfterLast('/'))), createdAt = t)
                }
                "you-file" -> {
                    flushPendingTools(t - 1L)
                    val segs = e.text.split('|')
                    val host = segs.getOrNull(0).orEmpty()
                    val mime = segs.getOrNull(2).orEmpty().ifBlank { "application/octet-stream" }
                    val name = segs.getOrNull(3).orEmpty().ifBlank { host.substringAfterLast('/') }
                    if (host.isNotEmpty()) {
                        built += Message(nextId("u"), Role.USER, listOf(FilePart(nextId("f"), mime, "file://$host", name)), createdAt = t)
                    }
                }
                "image" -> {
                    val file = e.text.substringBefore('|')
                    val name = e.text.substringAfterLast('|').substringAfterLast('/')
                    val image = FilePart(nextId("f"), "image/png", "file://$file", name)
                    if (entries.getOrNull(index - 1)?.who == "image") {
                        val message = built.last()
                        built[built.lastIndex] = message.copy(parts = message.parts + image)
                    } else {
                        val parts = pendingTools.toList() + image
                        pendingTools.clear()
                        built += Message(nextId("a"), Role.ASSISTANT, parts, createdAt = t)
                    }
                }
                "note" -> {
                    val trimmed = e.text.trim()
                    if (trimmed.startsWith("✓ ") || trimmed.startsWith("✗ ")) {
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
                        pendingTools += tmp.parts
                    } else {
                        flushPendingTools(t - 1L)
                        built += Message(nextId("a"), Role.ASSISTANT, listOf(TextPart(nextId("p"), "> ${e.text}")), createdAt = t)
                    }
                }
                else -> {
                    if (e.text.isNotBlank()) {
                        val parts = pendingTools.toList() + TextPart(nextId("p"), e.text)
                        pendingTools.clear()
                        built += Message(nextId("a"), Role.ASSISTANT, parts, createdAt = t)
                    }
                }
            }
        }
        flushPendingTools(t)
        activeAssistantId = null
        activeTextId = null
        activeReasoningId = null
        activeToolId = null
        toolIdsByCallId.clear()
        messageStartedAtMs.clear()
        messageDurationsMs.clear()
        messagePlans.clear()
        state = ChatState(messages = built, status = ChatStatus.READY)
    }

    fun onUserPrompt(
        text: String,
        imagePaths: List<String> = emptyList(),
        attachments: List<DeckAttachment> = emptyList(),
        now: Long = clock(),
    ) {
        if (activeAssistantId != null) finishActive(now, error = null, markRunningAsError = false)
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
        val userMsg = Message(nextId("u"), Role.USER, parts, createdAt = now)
        val assistantId = nextId("a")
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
        pendingOutgoingMessageId = userMsg.id
    }

    fun onThinking(now: Long = clock()) {
        ensureActiveAssistant(now)
        if (activeReasoningId == null) {
            val id = nextId("r")
            activeReasoningId = id
            reduceActive(ChatEvent.ReasoningDelta(id, ""), now)
        }
        state = state.copy(status = ChatStatus.STREAMING)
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
        if (activeTextId == null && activeAssistantHasVisibleText()) {
            detachActiveAssistant(now)
        }
        ensureActiveAssistant(now)
        closeReasoning(now)
        completeRunningTool(now)
        val tid = activeTextId ?: nextId("t").also { activeTextId = it }
        reduceActive(ChatEvent.TextDelta(tid, chunk), now)
        state = state.copy(status = ChatStatus.STREAMING, error = null)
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
        if (activeAssistantHasVisibleText()) {
            detachActiveAssistant(now)
        }
        ensureActiveAssistant(now)
        closeReasoning(now)
        closeText(now)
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
        )
        state = state.copy(status = ChatStatus.STREAMING)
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
        now: Long = clock(),
    ) {
        val trimmed = detail.trim()
        val existingId = activeToolId
        if (existingId != null && trimmed.isNotEmpty()) {
            onStepUpdate(callId = null, detail = trimmed, now = now)
            return
        }
        onStep(act = act, label = label, sub = false, detail = trimmed, now = now)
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
        replacingLocalPath: String? = null,
    ) {
        val name = guestPath.substringAfterLast('/')
        val source = "file://$localPath"
        if (replacingLocalPath != null) {
            val oldSource = "file://$replacingLocalPath"
            val index = state.messages.indexOfLast { message ->
                message.role == Role.ASSISTANT && message.parts.any { it is FilePart && it.url == oldSource }
            }
            if (index >= 0) {
                val messages = state.messages.toMutableList()
                val message = messages[index]
                messages[index] = message.copy(parts = message.parts.map { part ->
                    if (part is FilePart && part.url == oldSource) part.copy(url = source, filename = name.ifEmpty { part.filename }) else part
                })
                state = state.copy(messages = messages)
                return
            }
        }
        ensureActiveAssistant(now)
        reduceActive(ChatEvent.File(nextId("f"), "image/png", source), now)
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
        val message = Message(nextId("u"), Role.USER, listOf(TextPart(nextId("p"), text)), createdAt = now)
        state = state.copy(messages = state.messages + message)
        pendingOutgoingMessageId = message.id
    }

    internal fun consumeOutgoingMessage(id: String): Boolean {
        if (pendingOutgoingMessageId != id) return false
        pendingOutgoingMessageId = null
        return true
    }

    fun onNote(
        text: String,
        now: Long = clock(),
    ) {
        if (text.isBlank()) return
        state = state.copy(messages = state.messages + Message(nextId("a"), Role.ASSISTANT, listOf(TextPart(nextId("p"), "> $text")), createdAt = now))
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
        pendingOutgoingMessageId = null
        activeAssistantId = null
        activeTextId = null
        activeReasoningId = null
        activeToolId = null
        toolIdsByCallId.clear()
        messageStartedAtMs.clear()
        messageDurationsMs.clear()
        messagePlans.clear()
        state = ChatState()
    }

    fun lastUserPrompt(): String? = state.messages.lastOrNull { it.role == Role.USER }?.text?.takeIf { it.isNotBlank() }

    private fun activeAssistantHasVisibleText(): Boolean {
        val id = activeAssistantId ?: return false
        val msg = state.messages.lastOrNull { it.id == id } ?: return false
        return msg.parts.any { (it is TextPart && it.text.isNotBlank()) || it is FilePart }
    }

    private fun detachActiveAssistant(now: Long) {
        val prevId = activeAssistantId
        closeReasoning(now)
        closeText(now)
        completeRunningTool(now)
        if (prevId != null) recordMessageDuration(prevId, now)
        activeAssistantId = null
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
                val existingPlan = messagePlans[aid]
                if (existingPlan != null && markRunningAsError) {
                    messagePlans[aid] =
                        existingPlan.map { step ->
                            if (step.status == PlanStepStatus.InProgress) step.copy(status = PlanStepStatus.Failed) else step
                        }
                }
                if (finished.parts.isEmpty() && existingPlan.isNullOrEmpty() && error == null) {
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
    ) {
        val aid = activeAssistantId ?: return
        val msgs = state.messages.toMutableList()
        val idx = msgs.indexOfLast { it.id == aid }
        if (idx < 0) return
        msgs[idx] = msgs[idx].reduce(event, now)
        state = state.copy(messages = msgs)
    }

    private fun nextId(prefix: String): String = "$prefix-${++seq}"

    companion object {
        const val QUESTION_FIELD = "answer"

        fun extractAnswer(response: InputResponse): String? =
            when (response) {
                is InputResponse.Accept -> response.content?.get(QUESTION_FIELD)?.jsonPrimitive?.contentOrNull
                InputResponse.Decline, InputResponse.Cancel -> null
            }

        private fun isFileVerb(verb: Act.Verb): Boolean =
            verb == Act.Verb.Read || verb == Act.Verb.Write || verb == Act.Verb.Edit || verb == Act.Verb.Delete
    }
}
