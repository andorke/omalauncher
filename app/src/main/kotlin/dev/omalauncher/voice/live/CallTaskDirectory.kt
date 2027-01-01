package dev.omalauncher.voice.live

import dev.omalauncher.assistant.AssistantState
import dev.omalauncher.assistant.AssistantTask
import dev.omalauncher.assistant.TaskBlockReason
import dev.omalauncher.assistant.TaskDelivery
import dev.omalauncher.assistant.TaskRun
import dev.omalauncher.assistant.TaskRunStatus
import dev.omalauncher.assistant.TaskSelection
import dev.omalauncher.assistant.TaskStatus
import dev.omalauncher.assistant.selectTask
import org.json.JSONArray
import org.json.JSONObject

internal val taskFilters = listOf("open", "active", "attention", "finished", "all")
internal val taskCommands = listOf("list", "status", "stop", "stop_active", "pause", "resume", "done", "verify", "retry")

internal class CallTaskDirectory(private val live: (String) -> CallWork?) {
    private val selections = linkedMapOf<String, TaskSelection>()
    private val groups = linkedMapOf<String, List<TaskSelection>>()
    private var revision = 0L

    private fun <T> remember(map: MutableMap<String, T>, value: T, prefix: String, limit: Int): String {
        map.entries.firstOrNull { it.value == value }?.let { return it.key }
        if (map.size >= limit) map.remove(map.keys.first())
        val key = prefix + (++revision).toString(36)
        map[key] = value
        return key
    }

    fun selection(ref: String) = selections[ref]
    fun group(ref: String) = groups[ref]

    private fun AssistantTask.needsAttention() =
        status in setOf(TaskStatus.Blocked, TaskStatus.NeedsInput, TaskStatus.Candidate) || result?.partial == true

    private fun AssistantTask.open() = !isTerminal || status == TaskStatus.Completed && result?.partial == true

    private fun AssistantTask.visible(state: AssistantState, run: TaskRun?, now: Long, filter: String): Boolean {
        if (run?.isActive != true && status != TaskStatus.Cancelled &&
            !TaskDelivery.isCardVisible(this, state.presentations[taskId], now)) return false
        return when (filter) {
            "active" -> run?.isActive == true
            "attention" -> needsAttention()
            "finished" -> !open()
            "all" -> true
            else -> open()
        }
    }

    fun page(state: AssistantState, filter: String, query: String?, page: Int, now: Long): JSONObject {
        val runs = state.runs.associateBy { it.taskId }
        val replaced = state.tasks.values.mapNotNullTo(hashSetOf()) { it.retryOf }
        val rows = state.tasks.values.asSequence().filter { task ->
            val run = runs[task.taskId]
            task.visible(state, run, now, filter) &&
                (filter == "all" || run?.isActive == true || task.taskId !in replaced) &&
                (query == null || safeData(task.title, 128).contains(query, true) ||
                    safeData(task.goal, 640).contains(query, true) || safeData(task.result?.summary.orEmpty(), 320).contains(query, true))
        }.mapNotNull { state.selectTask(it.taskId, runs[it.taskId]) }.sortedWith(
            compareBy<TaskSelection>({ !it.active }, { !state.tasks.getValue(it.id).needsAttention() },
                { -state.tasks.getValue(it.id).updatedAtMs }, { it.id }),
        ).toList()
        val first = (page.toLong() * 6).coerceAtMost(rows.size.toLong()).toInt()
        val items = rows.drop(first).take(6).map { target ->
            describe(state.tasks.getValue(target.id), target, runs[target.id], false)
        }
        return JSONObject().put("status", if (items.isEmpty()) "empty" else "available")
            .put("total", rows.size).put("tasks", JSONArray(items)).apply {
                if (first + items.size < rows.size) put("next_page", page + 1)
                if (filter == "active" && query == null && rows.isNotEmpty()) {
                    put("active_group", remember(groups, rows, "g", 4))
                }
            }
    }

    fun status(state: AssistantState, target: TaskSelection): JSONObject? {
        if (!target.current(state)) return null
        return describe(state.tasks.getValue(target.id), target, state.runs.lastOrNull { it.taskId == target.id }, true)
    }

    private fun describe(task: AssistantTask, target: TaskSelection, run: TaskRun?, detail: Boolean): JSONObject {
        val worker = if (target.active) live(task.taskId)?.takeUnless { it.ended } else null
        val status = when {
            worker != null -> worker.currentStage()
            task.status == TaskStatus.Paused -> "paused"
            task.status == TaskStatus.NeedsInput -> "needs_input"
            target.active -> "running"
            task.status == TaskStatus.Cancelled -> "cancelled"
            task.result?.partial == true -> "partial"
            task.status == TaskStatus.Completed -> if (task.hasVerifiedResult) "verified" else "closed"
            task.status == TaskStatus.Blocked -> when (run?.status) {
                TaskRunStatus.FAILED -> "failed"
                TaskRunStatus.INTERRUPTED -> "unconfirmed"
                else -> "blocked"
            }
            task.waitingForUnlock -> "waiting_unlock"
            task.isScheduledDispatch -> "scheduled"
            else -> task.status.name.lowercase()
        }
        return JSONObject().put("ref", remember(selections, target, "t", 96))
            .put("topic", safeData(task.goal, if (detail) 640 else 150))
            .put("status", status).put("active", target.active).put("updated_at_ms", task.updatedAtMs)
            .put("kind", when {
                task.isScheduledDispatch -> "schedule"
                run?.isCallTask == true -> "call"
                else -> "assistant"
            }).apply {
                if (task.verificationOf != null) put("verification_only", true)
                if (task.retryOf != null) put("new_attempt", true)
                task.questionForUser?.let { put("question", safeData(it, 180)) }
                task.blockDetail?.let { put("blocker", safeData(it, 180)) }
                    ?: task.blockReason.takeUnless { it == TaskBlockReason.NONE }?.let { put("blocker", it.name.lowercase()) }
                task.result?.let { put("finding", safeData(it.summary, if (detail) 1200 else 170)) }
                task.scheduledAtMs?.let { put("scheduled_at_ms", it) }
                if (worker != null) {
                    put("progress", if (detail) runCatching { JSONObject(worker.control("status")) }.getOrNull()
                        ?: worker.stepSnapshot() else worker.stepSnapshot())
                } else if (detail && task.nextStep != task.goal && !task.isTerminal) {
                    put("next_step", safeData(task.nextStep, 240))
                }
            }
    }
}
