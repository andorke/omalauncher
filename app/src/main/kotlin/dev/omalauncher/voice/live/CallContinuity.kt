package dev.omalauncher.voice.live

import dev.omalauncher.assistant.AssistantState
import dev.omalauncher.assistant.DecisionStage
import dev.omalauncher.assistant.TaskRunStatus
import dev.omalauncher.assistant.TaskStatus
import dev.omalauncher.voice.AgentTab
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

internal class CallSlots {
    private val slots = Semaphore(PARALLELISM)

    companion object {
        const val PARALLELISM = 2
    }

    suspend fun execute(work: CallWork, run: suspend () -> Unit) {
        work.queued = slots.availablePermits == 0
        try {
            slots.withPermit {
                work.queued = false
                if (!work.ended) run()
            }
        } finally {
            work.queued = false
        }
    }
}

enum class CallPlayback { Silent, Cut, Played, AfterCall }

data class CallTaskRef(
    val id: String,
    val outcome: String? = null,
    val playback: CallPlayback = CallPlayback.Silent,
)

internal class CallDelivery {
    private val records = linkedMapOf<String, CallTaskRef>()
    private val retried = mutableSetOf<String>()

    fun accept(id: String) {
        records.putIfAbsent(id, CallTaskRef(id))
    }

    fun result(id: String, state: CallState, afterCall: Boolean = false) {
        accept(id)
        val record = records.getValue(id)
        records[id] = record.copy(outcome = state.wire, playback = if (afterCall) CallPlayback.AfterCall else record.playback)
    }

    fun played(id: String, heard: Boolean, cut: Boolean): Boolean {
        val record = records[id] ?: return false
        if (record.playback == CallPlayback.Played || record.playback == CallPlayback.AfterCall) return false
        if (!heard) return record.playback == CallPlayback.Silent && retried.add(id)
        records[id] = record.copy(playback = if (cut) CallPlayback.Cut else CallPlayback.Played)
        return false
    }

    fun snapshot() = records.values.toList()
}

internal fun AgentTab.previousWork(): List<CallTaskRef> =
    transcript.asReversed().asSequence().mapNotNull { it.call }
        .flatMap { it.tasks.asReversed().asSequence() }.distinctBy { it.id }.toList()

internal class CallHistory(
    private val state: AssistantState,
    tab: AgentTab,
    private val live: (String) -> CallWork?,
) {
    private val runs = state.runs.asSequence().filter {
        it.isCallTask && it.ownerGeneration == state.ownerGeneration && it.agentBin == tab.bin
    }.associateBy { it.taskId }
    private val refs = tab.previousWork().filter { it.id in runs && it.id in state.tasks }

    val ids get() = refs.mapTo(mutableSetOf()) { it.id }

    fun control(id: String, op: String): String {
        if (refs.none { it.id == id } || runs[id]?.isActive != true) return "unknown_task"
        return live(id)?.control(op) ?: "inactive"
    }

    fun status(id: String): JSONObject? = refs.firstOrNull { it.id == id }?.let(::row)

    private fun row(ref: CallTaskRef): JSONObject {
        val run = runs.getValue(ref.id)
        val task = state.tasks.getValue(ref.id)
        val observation = task.result?.summary?.let { safeData(it, 320) }?.takeIf { it.isNotBlank() }
        val value = when {
            run.isActive -> live(ref.id)?.let { work ->
                runCatching { JSONObject(work.control("status")) }.getOrNull()
            } ?: JSONObject().put("status", when (task.status) {
                TaskStatus.Paused -> "paused"
                TaskStatus.NeedsInput -> "needs_input"
                else -> "running"
            })
            run.status == TaskRunStatus.CANCELLED -> CallOutcome(CallState.Cancelled).message(ref.id)
            run.status == TaskRunStatus.SUCCEEDED && observation != null ->
                CallOutcome(CallState.Finished, observation).message(ref.id)
            run.status == TaskRunStatus.PARTIAL -> CallOutcome(
                if (ref.outcome == CallState.Submitted.wire) CallState.Submitted else CallState.Partial, observation,
            ).message(ref.id)
            run.status == TaskRunStatus.FAILED -> CallOutcome(CallState.Failed, task.blockDetail?.let { safeData(it, 240) }).message(ref.id)
            else -> CallOutcome(CallState.Unconfirmed, task.blockDetail?.let { safeData(it, 640) }?.takeIf { it.isNotBlank() }).message(ref.id)
        }
        if (run.decisions.isNotEmpty()) {
            val outstanding = run.decisions.filter { it.stage == DecisionStage.Unconfirmed || it.stage == DecisionStage.Failed }
            value.put("decisions", run.decisions.size).put("verified", run.decisions.count { it.stage == DecisionStage.Verified })
            if (!run.isActive) value.put("check_before_retry", JSONArray(outstanding.take(3).map {
                JSONObject().put("subject", safeData(it.subject, 180)).put("choice", safeData(it.choice, 120))
                    .put("stage", it.stage.name)
            }))
        }
        return value.put("task_id", ref.id).put("goal", safeData(task.goal, 180))
            .put("playback", ref.playback.name.lowercase()).put("updated_at_ms", task.updatedAtMs)
    }

    fun page(query: String? = null, page: Int = 0, limit: Int = 6): JSONObject {
        val rows = refs.asSequence().filter {
            val task = state.tasks.getValue(it.id)
            query == null || safeData(task.goal, 640).contains(query, true) ||
                safeData(task.result?.summary.orEmpty(), 320).contains(query, true)
        }.drop((page.toLong() * limit).coerceIn(0L, refs.size.toLong()).toInt()).take(limit + 1).toList()
        return JSONObject().put("status", if (rows.isEmpty()) "empty" else "available")
            .put("older", rows.size > limit).put("tasks", JSONArray(rows.take(limit).map(::row)))
    }
}
