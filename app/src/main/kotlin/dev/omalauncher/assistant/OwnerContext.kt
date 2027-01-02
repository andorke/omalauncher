package dev.omalauncher.assistant

import dev.omalauncher.voice.live.visibleText
import org.json.JSONArray
import org.json.JSONObject

internal fun AssistantState.searchContext(
    chats: List<Pair<String, ChatConversationSnapshot>>,
    query: String?,
    page: Int,
): String {
    val latest = runs.associateBy { it.taskId }
    val related = mutableSetOf<String>()
    val attempts = runs.associateBy { it.runId }
    val taskRows = linkedMapOf<String, JSONObject>()
    fun snippet(value: String, limit: Int = 330): String {
        val safe = visibleText(value.take(18000))
        val hit = query?.let { safe.indexOf(it, ignoreCase = true) } ?: -1
        val start = (hit - 80).coerceAtLeast(0)
        return safe.drop(start).dropWhile(Char::isLowSurrogate).take(limit).dropLastWhile(Char::isHighSurrogate)
    }
    fun matches(vararg values: String): Boolean = query.isNullOrBlank() || values.any { it.contains(query, true) }
    for (task in tasks.values.sortedByDescending { it.updatedAtMs }) {
        val id = task.taskId
        val run = latest[id]
        if (selectTask(id, run) == null || task.status == TaskStatus.Candidate) continue
        if (task.origin == TaskLifecycleOrigin.EXPLICIT_REQUEST && run == null && task.sourceRefs.isEmpty()) continue
        val goal = snippet(task.goal)
        if (goal.isBlank()) continue
        val status = when {
            task.status == TaskStatus.Cancelled -> "cancelled"
            task.status == TaskStatus.Paused -> "paused"
            task.status == TaskStatus.NeedsInput -> "needs_input"
            run?.isActive == true -> "running"
            task.result?.partial == true -> "partial"
            task.result?.completionEvidence?.kind == CompletionEvidenceKind.USER_CONFIRMED -> "owner_closed"
            task.status == TaskStatus.Completed && task.hasVerifiedResult -> "verified"
            task.status == TaskStatus.Completed -> "closed"
            task.isScheduledDispatch -> "scheduled"
            else -> task.status.name.lowercase()
        }
        val row = JSONObject().put("source", "task").put("task_id", id).put("goal", goal)
            .put("status", status).put("updated_at_ms", task.updatedAtMs)
        if (task.title.isNotBlank() && !goal.startsWith(task.title)) row.put("title", snippet(task.title, 120))
        task.result?.let { result ->
            row.put("result_at_ms", result.producedAtMs)
            snippet(result.summary).takeIf { it.isNotBlank() && it != goal }?.let { row.put("finding", it) }
        }
        (task.questionForUser ?: task.blockDetail)?.let { row.put("pending", snippet(it)) }
        taskRows[id] = row
    }
    val calls = mutableListOf<JSONObject>()
    val messages = mutableListOf<JSONObject>()
    val seenCalls = mutableSetOf<String>()
    var incomplete = false
    for ((bin, chat) in chats) {
        incomplete = incomplete || chat.incompleteCoverage
        var adjacent: JSONObject? = null
        for (entry in chat.entries.asReversed()) {
            val stamp = entry.call
            if (stamp != null) {
                adjacent = null
                if (!seenCalls.add(stamp.id)) continue
                val linked = stamp.tasks.map { it.id }.distinct()
                val accessible = linked.filter { it in taskRows }
                val canRead = linked.size == accessible.size
                if (!canRead) incomplete = true
                val summary = if (canRead) snippet(entry.text.substringAfter('\n', entry.text)) else ""
                val receipts = accessible.map(taskRows::getValue)
                for (row in receipts) {
                    if (!row.has("call_id")) row.put("call_id", stamp.id).put("agent", bin)
                }
                val excerpt = if (canRead && !query.isNullOrBlank() && !matches(summary)) {
                    stamp.journal.asReversed().firstOrNull {
                        (it.kind == "owner" || it.kind == "petr") && matches(snippet(it.text))
                    }
                } else null
                val duplicate = receipts.any { it.optString("finding") == summary }
                if (excerpt != null) related.addAll(accessible)
                if ((linked.isEmpty() && summary.isNotBlank() && matches(summary)) || excerpt != null) {
                    val call = JSONObject().put("source", "call").put("call_id", stamp.id).put("agent", bin)
                        .put("pending", stamp.pending)
                    if (summary.isNotBlank() && !duplicate) call.put("summary", summary)
                    if (excerpt != null) call.put(excerpt.kind, snippet(excerpt.text))
                    if (accessible.isNotEmpty()) call.put("task_ids", JSONArray(accessible))
                    calls.add(call)
                } else if (summary.isNotBlank() && matches(summary) && !duplicate) {
                    receipts.firstOrNull { it.optString("call_id") == stamp.id }?.put("call_context", summary)
                }
                continue
            }
            if (entry.who !in setOf("you", "agent")) {
                adjacent = null
                continue
            }
            val text = snippet(entry.text)
            if (entry.who == "agent") {
                adjacent = if (text.isBlank()) null else JSONObject().put("source", "chat").put("agent", bin).put("reply", text)
                adjacent?.let(messages::add)
            } else {
                val scheduled = entry.promptId?.let(attempts::get)?.takeIf { it.isScheduledRun }
                if (scheduled != null) {
                    adjacent?.let(messages::remove)
                    taskRows[scheduled.taskId]?.put("agent", bin)
                } else if (text.isNotBlank()) {
                    val row = adjacent ?: JSONObject().put("source", "chat").put("agent", bin).also(messages::add)
                    row.put("owner", text)
                }
                adjacent = null
            }
        }
    }
    val streams = listOf(
        taskRows.values.filter {
            it.optString("task_id") in related || matches(it.optString("goal"), it.optString("title"),
                it.optString("finding"), it.optString("pending"), it.optString("call_context"))
        },
        calls,
        messages.filter { matches(it.optString("owner"), it.optString("reply")) },
    )
    val count = streams.sumOf { it.size }
    val first = (page.toLong() * 6L).coerceIn(0L, count.toLong()).toInt()
    val rows = sequence {
        for (index in 0 until streams.maxOf { it.size }) {
            for (stream in streams) stream.getOrNull(index)?.let { yield(it) }
        }
    }.drop(first).take(6).toList()
    return JSONObject().put("status", if (rows.isEmpty()) "empty" else "available")
        .put("historical", true).put("message_times_known", false).put("coverage", if (incomplete) "partial" else "available_sources")
        .put("older", first + rows.size < count).put("items", JSONArray(rows)).toString()
}
