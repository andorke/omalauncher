package dev.omalauncher.voice

import androidx.compose.runtime.getValue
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

    private var seq = 0
    private var activeAssistantId: String? = null
    private var activeTextId: String? = null
    private var activeReasoningId: String? = null
    private var activeToolId: String? = null

    fun hydrateFromTranscript(entries: List<VoiceSession.Entry>) {
        if (entries.isEmpty()) {
            reset()
            return
        }
        val built = ArrayList<Message>(entries.size)
        var t = clock() - entries.size * 1000L
        for (e in entries) {
            t += 1000L
            when (e.who) {
                "you" -> {
                    built += Message(nextId("u"), Role.USER, listOf(TextPart(nextId("p"), e.text)), createdAt = t)
                }
                "you-image" -> {
                    val file = e.text.substringBefore('|')
                    built += Message(nextId("u"), Role.USER, listOf(FilePart(nextId("f"), "image/png", "file://$file", file.substringAfterLast('/'))), createdAt = t)
                }
                "image" -> {
                    val file = e.text.substringBefore('|')
                    val name = e.text.substringAfterLast('|').substringAfterLast('/')
                    built += Message(nextId("a"), Role.ASSISTANT, listOf(FilePart(nextId("f"), "image/png", "file://$file", name)), createdAt = t)
                }
                "note" -> {
                    built += Message(nextId("a"), Role.ASSISTANT, listOf(TextPart(nextId("p"), "> ${e.text}")), createdAt = t)
                }
                else -> {
                    if (e.text.isNotBlank()) {
                        built += Message(nextId("a"), Role.ASSISTANT, listOf(TextPart(nextId("p"), e.text)), createdAt = t)
                    }
                }
            }
        }
        activeAssistantId = null
        activeTextId = null
        activeReasoningId = null
        activeToolId = null
        state = ChatState(messages = built, status = ChatStatus.READY)
    }

    fun onUserPrompt(
        text: String,
        imagePaths: List<String> = emptyList(),
        now: Long = clock(),
    ) {
        if (activeAssistantId != null) finishActive(now, error = null, markRunningAsError = false)
        val parts =
            buildList {
                for (path in imagePaths) {
                    add(FilePart(nextId("f"), "image/png", "file://$path", path.substringAfterLast('/')))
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
            reduceActive(ChatEvent.ReasoningDelta(id, ""), now)
        }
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
        val inputJson =
            buildJsonObject {
                if (act.what.isNotEmpty()) put("target", act.what)
            }.toString()
        val loc = act.what.takeIf { it.isNotEmpty() && isFileVerb(act.verb) }
        reduceActive(
            ChatEvent.ToolInputAvailable(
                id = id,
                name = act.verb.name.lowercase(),
                input = inputJson,
                title = label,
                kind = if (sub) ToolKind.Delegation(task = label) else ToolKind.Function,
                category = null,
                location = loc,
            ),
            now,
        )
        state = state.copy(status = ChatStatus.STREAMING)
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
        activeAssistantId = null
        activeTextId = null
        activeReasoningId = null
        activeToolId = null
        state = ChatState()
    }

    fun lastUserPrompt(): String? = state.messages.lastOrNull { it.role == Role.USER }?.text?.takeIf { it.isNotBlank() }

    private fun activeAssistantHasVisibleText(): Boolean {
        val id = activeAssistantId ?: return false
        val msg = state.messages.lastOrNull { it.id == id } ?: return false
        return msg.parts.any { (it is TextPart && it.text.isNotBlank()) || it is FilePart }
    }

    private fun detachActiveAssistant(now: Long) {
        closeReasoning(now)
        closeText(now)
        completeRunningTool(now)
        activeAssistantId = null
    }

    private fun ensureActiveAssistant(now: Long) {
        if (activeAssistantId != null) return
        val id = nextId("a")
        activeAssistantId = id
        state = state.copy(messages = state.messages + Message(id, Role.ASSISTANT, emptyList(), createdAt = now))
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
                if (finished.parts.isEmpty() && error == null) {
                    msgs.removeAt(idx)
                } else {
                    msgs[idx] = finished
                }
            }
        }
        activeAssistantId = null
        activeTextId = null
        activeReasoningId = null
        activeToolId = null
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
