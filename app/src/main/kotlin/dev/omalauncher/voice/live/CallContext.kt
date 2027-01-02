package dev.omalauncher.voice.live

import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.model.ChatStatus
import dev.ai.elements.core.model.Role
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.ui.home.extractOpenUiSources
import dev.omalauncher.ui.home.stripOpenUiBlocks
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.OpenUiBlockKey
import dev.omalauncher.widgets.WidgetEngine
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val sensitiveLine = Regex("""(?iu)sk-[\w-]{8,}|(?:password|bearer|api[ _-]?key|authorization|cookie|secret|token|пароль|токен|ключ API|код подтверждения)(?![\p{L}\p{N}_])|-----BEGIN|[\w-]{48,}|https?://\S+[?&]\S+""")
private val quoted = Regex(""""([^"\n\\]{1,140})"""")
private val code = Regex("""(?s)```.*?(?:```|$)""")

internal fun safeReading(text: String) = !sensitiveLine.containsMatchIn(text) &&
    text.none { it == '\uFFFD' || (it.isISOControl() && it !in "\r\n\t") }

private fun safeLines(text: String): String = text.lineSequence()
    .filterNot(sensitiveLine::containsMatchIn)
    .joinToString("\n").filterNot { it.isISOControl() && it != '\n' }.trim()

internal fun safeData(text: String, limit: Int): String = safeLines(text.take(18000)).take(limit)

private fun ownerText(home: File) = safeLines(WidgetEngine.userPromptText(home).orEmpty())

private const val OWNER_PAGE_SIZE = 1800

internal fun ownerPreview(home: File, shared: Boolean): String {
    if (!shared) return ""
    return ownerText(home).take(OWNER_PAGE_SIZE).dropLastWhile(Char::isHighSurrogate)
}

internal suspend fun lookupOwner(home: File, shared: Boolean, request: CallAction): String =
    withContext(Dispatchers.IO) { readOwnerRules(home, shared, request) }

internal fun readOwnerRules(home: File, shared: Boolean, request: CallAction): String {
    fun status(value: String) = JSONObject().put("status", value).put("older", false).toString()
    if (!shared || request.value != "owner") return status("disabled")
    val source = ownerText(home)
    if (source.isEmpty()) return status("empty")
    fun normalize(text: String) = text.lowercase().replace('ё', 'е')
    val query = request.query?.let(::normalize)
    val text = if (query == null) source else source.lineSequence()
        .filter { normalize(it).contains(query) }.joinToString("\n")
    fun boundary(page: Long): Int {
        val n = (page * (OWNER_PAGE_SIZE - 1)).coerceIn(0, text.length.toLong()).toInt()
        return if (n in 1 until text.length && text[n].isLowSurrogate()) n - 1 else n
    }
    val start = boundary(request.page.toLong())
    if (start >= text.length) return status("no_match")
    val end = boundary(request.page + 1L)
    return JSONObject().put("status", "ok").put("text", text.substring(start, end))
        .put("page", request.page).put("older", end < text.length).toString()
}

internal data class CallDeckChange(
    val state: ChatState,
    val plans: Map<String, List<PlanStep>>,
    val pinned: OpenUiBlockKey?,
    val collapsed: Map<OpenUiBlockKey, String>,
    val choices: Map<OpenUiBlockKey, String?>,
    val queued: Int,
    val waiting: Int,
    val busy: Boolean,
)

internal fun AgentTab.callDeckChange() = CallDeckChange(
    chat.state, chat.messagePlans.toMap(), chat.pinnedCard, chat.openUiCollapsed.toMap(),
    chat.cardSelectionsForCall(), queue.size, approvals.size, busy,
)

private const val PAGE_SIZE = 6
private const val LIVE_ROWS = 48
private const val LIVE_TEXT_BUDGET = 18_000
private val blockedField = Regex("(?i)password|input|action|submit|command|https?://|runphone")

internal fun visibleText(raw: String): String = safeLines(code.replace(stripOpenUiBlocks(raw), ""))

private fun JSONObject.addText(text: String, offset: Int, limit: Int) {
    if (offset >= text.length) return
    var end = offset + minOf(limit, text.length - offset)
    if (end < text.length && text[end].isLowSurrogate()) end--
    put("text", text.substring(offset, end))
    if (end < text.length) put("next_offset", end)
}

private fun AgentTab.readable(id: String) = chat.systemNoteMessageIds[id] != true || id.startsWith("petr-call-")

internal fun callDeckMessage(tab: AgentTab, id: String, offset: Int): String {
    val message = tab.chat.state.messages.firstOrNull { it.id == id && tab.readable(it.id) }
        ?: return """{"status":"missing"}"""
    val text = visibleText(message.text)
    if (offset !in text.indices || text[offset].isLowSurrogate()) return """{"status":"end"}"""
    return JSONObject().apply {
        put("id", id)
        addText(text, offset, 2400)
    }.toString()
}

internal fun readCallDeck(tab: AgentTab, request: CallAction?): String {
    if (request == null) return callDeckContext(tab, live = true)
    val message = request.messageId
    return if (message == null) callDeckContext(tab, request.page, request.query, request.value == "calls")
    else callDeckMessage(tab, message, request.offset)
}

internal fun callDeckContext(
    tab: AgentTab, page: Int = 0, query: String? = null, calls: Boolean = false, live: Boolean = false,
): String {
    val limit = if (live) LIVE_ROWS else PAGE_SIZE
    var remaining = LIVE_TEXT_BUDGET
    var clipped = false
    val chat = tab.chat
    val entries = chat.state.messages
    val initial = page == 0 && query == null && !calls
    val window = entries.asReversed().asSequence().filter {
        tab.readable(it.id) && (it.parts.isNotEmpty() || !chat.messagePlans[it.id].isNullOrEmpty()) && (!calls || it.id.startsWith("petr-call-")) &&
            (query == null || it.text.contains(query, true) && visibleText(it.text).contains(query, true))
    }
        .drop((page.toLong() * PAGE_SIZE).coerceIn(0, entries.size.toLong()).toInt())
        .take(limit + 1).toList()
    val rows = JSONArray()
    val recent = window.take(limit)
    val pinned = chat.pinnedCard
    val messages = if (initial && pinned != null) {
        (recent + listOfNotNull(entries.lastOrNull { it.id == pinned.messageId && tab.readable(it.id) })).distinctBy { it.id }
    } else recent
    for (message in messages) {
        val raw = message.text
        val row = JSONObject().put("id", message.id).put("role", when {
            message.role == Role.USER -> "owner"
            message.id.startsWith("petr-call-") -> "call_summary"
            else -> "agent"
        })
        val text = visibleText(raw)
        var start = if (query == null) 0 else (text.indexOf(query, ignoreCase = true) - 160).coerceAtLeast(0)
        if (start > 0 && text[start].isLowSurrogate()) start--
        if (start > 0) row.put("offset", start)
        row.addText(text, start, if (live) minOf(10_000, remaining.coerceAtLeast(620)) else 620)
        if (live && row.has("next_offset")) {
            var tail = maxOf(row.getInt("next_offset"), text.length - 900)
            if (text[tail].isLowSurrogate()) tail--
            row.put("tail_offset", tail).put("tail", text.substring(tail))
        }
        val cards = JSONArray()
        for ((index, source) in extractOpenUiSources(raw.take(18000)).take(4).withIndex()) {
            val key = OpenUiBlockKey(message.id, index)
            val labels = source.lineSequence().filterNot { sensitiveLine.containsMatchIn(it) ||
                blockedField.containsMatchIn(it) }
                .flatMap { quoted.findAll(it).map { m -> m.groupValues[1] } }.take(24).toList()
            if (labels.isEmpty()) continue
            val selected = runCatching { JSONObject(chat.cardStateForCall(key).orEmpty()) }.getOrNull()
            val choices = selected?.keys()?.asSequence()?.mapNotNull { name ->
                (selected.opt(name) as? String)?.takeIf { it in labels }
            }?.take(6)?.toList().orEmpty()
            if (cards.toString().length > 1200 && key != pinned) continue
            cards.put(JSONObject().put("pinned", key == pinned).put("labels", JSONArray(labels))
                .put("selected", JSONArray(choices)).put("collapsed", key in chat.openUiCollapsed.keys))
        }
        if (cards.length() > 0) row.put("cards", cards)
        val plan = chat.messagePlans[message.id].orEmpty().take(6)
        if (plan.isNotEmpty()) row.put("plan", JSONArray(plan.map { it.status.name + " " + safeData(it.label, 100) }))
        if (row.length() <= 2) continue
        if (live) {
            var size = row.toString().length
            if (size > remaining && row.has("cards")) {
                row.remove("cards")
                row.put("cards_omitted", true)
                size = row.toString().length
            }
            if (size > remaining && rows.length() > 0) {
                clipped = true
                break
            }
            remaining -= size
        }
        rows.put(row)
    }
    val status = when {
        rows.length() > 0 -> "available"
        window.isNotEmpty() -> "no_readable_text"
        page == 0 -> "empty"
        else -> "end"
    }
    val result = JSONObject().put("status", status).put("agent", tab.bin).put("busy", tab.busy)
        .put("page", page).put("older", clipped || window.size > limit).put("newest_first", rows)
    if (live) {
        result.put("streaming", chat.state.status == ChatStatus.STREAMING)
        result.put("window", "live")
    }
    if (initial) {
        val dialogue = entries.asReversed().asSequence()
            .filter { tab.readable(it.id) && !it.id.startsWith("petr-call-") }
            .mapNotNull { message ->
                val text = visibleText(message.text)
                if (text.isBlank()) return@mapNotNull null
                message to text
            }
            .take(PAGE_SIZE)
            .filterNot { (message, _) -> messages.any { it.id == message.id } }
            .map { (message, text) ->
                JSONObject().put("id", message.id).put("role", if (message.role == Role.USER) "owner" else "agent")
                    .apply { addText(text, 0, 240) }
            }.toList()
        if (dialogue.isNotEmpty()) {
            result.put("prior_dialogue", JSONArray(dialogue))
            result.put("status", "available")
        }
        val summaries = entries.asReversed().asSequence().filter { it.id.startsWith("petr-call-") }
            .map { visibleText(it.text).take(240) }.filter { it.isNotBlank() }.take(3).toList()
        if (summaries.isNotEmpty()) result.put("recent_calls", JSONArray(summaries))
        result.put("queued", tab.queue.size).put("waiting", tab.approvals.size)
        val questions = tab.approvals.take(3).mapNotNull { item ->
            if (item.guarded) null else safeData(item.label, 150).takeIf { it.isNotBlank() }
        }
        if (questions.isNotEmpty()) result.put("questions", JSONArray(questions))
        if (tab.busy) result.put("step", safeData(tab.lastAct?.verb?.name.orEmpty(), 40))
    }
    return result.toString()
}

internal fun activeCallTaskRef(
    id: String,
    version: Int,
    topic: String,
    status: String,
    updateQueued: Boolean = false,
    readingStatus: String? = null,
    waitingForOwner: Boolean = false,
): JSONObject = JSONObject()
    .put("task_id", id)
    .put("version", version)
    .put("status", status)
    .put("source", "current_call")
    .apply {
        safeData(topic, 120).takeIf(String::isNotBlank)?.let { put("topic", it) }
        if (updateQueued) put("update_queued", true)
        if (readingStatus != null) put("reading", readingStatus)
        if (waitingForOwner) put("waiting_for_owner", true)
    }

internal fun callTaskContext(tab: AgentTab, activeTasks: JSONArray? = null): String {
    val data = JSONObject(callDeckContext(tab))
    val recent = data.getJSONArray("newest_first")
    data.optJSONArray("prior_dialogue")?.let { prior ->
        for (i in 0 until prior.length()) recent.put(prior.getJSONObject(i))
    }
    val rows = JSONArray()
    val calls = data.optJSONArray("recent_calls")
    if (calls != null) rows.put(JSONObject().put("recent_calls", calls))
    if (activeTasks != null && activeTasks.length() > 0) rows.put(JSONObject().put("active_tasks", activeTasks))
    var budget = 3600 - rows.toString().length
    for (i in 0 until recent.length()) {
        val row = recent.getJSONObject(i)
        if (row.optString("role") == "call_summary") continue
        row.remove("id")
        row.remove("next_offset")
        val size = row.toString().length + 1
        if (size > budget) continue
        rows.put(row)
        budget -= size
    }
    return if (rows.length() == 0) "" else rows.toString()
}

internal fun callTaskList(payload: String): String {
    val tasks = JSONObject(payload).getJSONArray("tasks")
    val rows = JSONArray()
    for (index in 0 until tasks.length()) {
        val task = tasks.getJSONObject(index)
        val title = safeData(task.getString("title"), 110)
        if (title.isBlank()) continue
        rows.put(JSONObject().put("title", title).put("status", safeData(task.getString("status"), 32)))
        if (rows.length() >= 24) break
    }
    return JSONObject().put("source", "Omalauncher").put("total", tasks.length())
        .put("partial", rows.length() != tasks.length()).put("tasks", rows).toString()
}
