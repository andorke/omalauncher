package dev.omalauncher.assistant

import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object ScheduledTimeParser {
    private val DURATION_TOKEN = Regex("""(\d+)\s*([smhd]|sec|min|hr|day|с|м|мин|ч|д)""", RegexOption.IGNORE_CASE)
    private val HHMM = Regex("""^(\d{1,2}):(\d{2})$""")

    fun parseDelayMs(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        text.toLongOrNull()?.let { plainMinutes ->
            return if (plainMinutes > 0L) plainMinutes * 60_000L else null
        }
        val matches = DURATION_TOKEN.findAll(text).toList()
        if (matches.isEmpty()) return null
        var totalMs = 0L
        for (m in matches) {
            val amount = m.groupValues[1].toLongOrNull() ?: return null
            val unit = m.groupValues[2].lowercase()
            val factor =
                when (unit) {
                    "s", "sec", "с" -> 1_000L
                    "m", "min", "м", "мин" -> 60_000L
                    "h", "hr", "ч" -> 3_600_000L
                    "d", "day", "д" -> 86_400_000L
                    else -> return null
                }
            totalMs += amount * factor
        }
        return totalMs.takeIf { it > 0L }
    }

    fun parseTriggerAtMs(
        raw: String,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        text.toLongOrNull()?.let { epoch ->
            return when {
                epoch >= 1_000_000_000_000L -> epoch
                epoch >= 1_000_000_000L -> epoch * 1000L
                else -> null
            }
        }
        runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()?.let { return it }
        runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
        runCatching { LocalDateTime.parse(text).atZone(zoneId).toInstant().toEpochMilli() }.getOrNull()?.let { return it }

        val lower = text.lowercase()
        val forceTomorrow = lower.startsWith("tomorrow ") || lower.startsWith("завтра ")
        val timePart =
            when {
                lower.startsWith("tomorrow ") -> text.substringAfter(' ').trim()
                lower.startsWith("завтра ") -> text.substringAfter(' ').trim()
                else -> text
            }
        val match = HHMM.matchEntire(timePart) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        var target = nowZdt.toLocalDate().atTime(LocalTime.of(hour, minute)).atZone(zoneId)
        if (forceTomorrow || !target.toInstant().toEpochMilli().let { it > nowMs }) {
            target = target.plusDays(1)
        }
        return target.toInstant().toEpochMilli()
    }

    fun formatLocalTime(
        epochMs: Long,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val nowDate = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val target = Instant.ofEpochMilli(epochMs).atZone(zoneId)
        val pattern = if (target.toLocalDate() == nowDate) "HH:mm" else "dd.MM HH:mm"
        return target.format(DateTimeFormatter.ofPattern(pattern))
    }
}

class AssistantTasksBridge(
    private val stateProvider: () -> AssistantState,
    private val artifactReader: (TaskArtifactRef) -> String? = { null },
    private val onWatch: ((goal: String, constraints: List<String>) -> AssistantTask?)? = null,
    private val onSchedule: ((goal: String, scheduledAtMs: Long, requiresDevice: Boolean, targetAgentBin: String?) -> AssistantTask?)? = null,
    private val onPause: ((taskId: String) -> AssistantTask?)? = null,
    private val onResume: ((taskId: String) -> AssistantTask?)? = null,
    private val onStop: ((taskId: String) -> AssistantTask?)? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val preferences: ((String, org.json.JSONObject) -> String)? = null,
    private val contextChats: (AssistantState) -> List<Pair<String, ChatConversationSnapshot>> = { emptyList() },
) {
    internal fun handle(args: List<String>): PhoneBridge.Answer {
        if (args.isEmpty()) {
            return PhoneBridge.Answer.Usage(
                "tasks list | preferences <conversation> <json> | show <id> | watch <goal> [constraints] | schedule <goal> (--in <dur> | --at <time>) [--device] [--agent <bin>] | pause <id> | resume <id> | stop <id>",
            )
        }
        return when (args[0]) {
            "preferences" -> {
                if (args.size != 3 || args[2].length > 2048) return PhoneBridge.Answer.Usage("tasks preferences <conversation> <json>")
                val json = runCatching { org.json.JSONObject(args[2]) }.getOrNull()
                    ?: return PhoneBridge.Answer.Error("invalid JSON")
                val reply = preferences?.invoke(args[1], json) ?: return PhoneBridge.Answer.Error("unavailable")
                PhoneBridge.Answer.Raw(reply)
            }
            "context" -> {
                val page = args.getOrNull(1)?.toIntOrNull() ?: if (args.size == 1) 0 else -1
                val query = args.getOrNull(2)?.trim()
                if (page < 0 || args.size > 3 || (query != null && query.length !in 1..100))
                    return PhoneBridge.Answer.Usage("tasks context [page [query]]")
                PhoneBridge.Answer.Raw(contextPage(query, page))
            }
            "list" -> {
                if (args.size != 1) return PhoneBridge.Answer.Usage("tasks list")
                listTasks()
            }
            "show" -> {
                val id = args.getOrNull(1)?.trim().orEmpty()
                if (args.size != 2 || id.isEmpty()) return PhoneBridge.Answer.Usage("tasks show <id>")
                showTask(id)
            }
            "watch" -> {
                val goal = args.getOrNull(1)?.trim().orEmpty()
                if (args.size !in 2..3 || goal.isEmpty()) return PhoneBridge.Answer.Usage("tasks watch <goal> [constraints]")
                val constraints =
                    args.getOrNull(2)
                        ?.split(',', ';')
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        .orEmpty()
                watchTask(goal, constraints)
            }
            "schedule" -> scheduleTask(args.drop(1))
            "pause" -> {
                val id = args.getOrNull(1)?.trim().orEmpty()
                if (args.size != 2 || id.isEmpty()) return PhoneBridge.Answer.Usage("tasks pause <id>")
                mutateLifecycle(id, onPause)
            }
            "resume" -> {
                val id = args.getOrNull(1)?.trim().orEmpty()
                if (args.size != 2 || id.isEmpty()) return PhoneBridge.Answer.Usage("tasks resume <id>")
                mutateLifecycle(id, onResume)
            }
            "stop" -> {
                val id = args.getOrNull(1)?.trim().orEmpty()
                if (args.size != 2 || id.isEmpty()) return PhoneBridge.Answer.Usage("tasks stop <id>")
                mutateLifecycle(id, onStop)
            }
            else -> PhoneBridge.Answer.Usage("tasks supports list, show <id>, watch <goal> [constraints], schedule <goal> --in|--at, pause <id>, resume <id>, stop <id>")
        }
    }

    private fun scheduleTask(args: List<String>): PhoneBridge.Answer {
        val creator = onSchedule ?: return PhoneBridge.Answer.Denied("schedule unavailable")
        if (args.isEmpty()) {
            return PhoneBridge.Answer.Usage("tasks schedule <goal> (--in <dur> | --at <time>) [--device] [--agent <bin>]")
        }
        val goalParts = ArrayList<String>()
        var inSpec: String? = null
        var atSpec: String? = null
        var requiresDevice = false
        var agentBin: String? = null
        var i = 0
        while (i < args.size) {
            val token = args[i]
            when {
                token == "--in" -> {
                    inSpec = args.getOrNull(i + 1) ?: return PhoneBridge.Answer.Usage("missing value after --in")
                    i += 2
                }
                token.startsWith("--in=") -> {
                    inSpec = token.substringAfter('=')
                    i++
                }
                token == "--at" -> {
                    atSpec = args.getOrNull(i + 1) ?: return PhoneBridge.Answer.Usage("missing value after --at")
                    i += 2
                }
                token.startsWith("--at=") -> {
                    atSpec = token.substringAfter('=')
                    i++
                }
                token == "--device" -> {
                    requiresDevice = true
                    i++
                }
                token == "--agent" -> {
                    agentBin = args.getOrNull(i + 1)?.trim()?.takeIf { it.isNotEmpty() }
                        ?: return PhoneBridge.Answer.Usage("missing value after --agent")
                    i += 2
                }
                token.startsWith("--agent=") -> {
                    agentBin = token.substringAfter('=').trim().takeIf { it.isNotEmpty() }
                    i++
                }
                else -> {
                    goalParts += token
                    i++
                }
            }
        }
        val goal = goalParts.joinToString(" ").trim()
        if (goal.isEmpty()) {
            return PhoneBridge.Answer.Usage("tasks schedule <goal> (--in <dur> | --at <time>) [--device] [--agent <bin>]")
        }
        if (inSpec == null && atSpec == null) {
            return PhoneBridge.Answer.Usage("specify --in <duration> (e.g. 15m, 2h) or --at <HH:mm|ISO>")
        }
        val now = clock()
        val zone = zoneIdProvider()
        val triggerAtMs =
            when {
                inSpec != null -> {
                    val delay = ScheduledTimeParser.parseDelayMs(inSpec)
                        ?: return PhoneBridge.Answer.Error("invalid --in duration: $inSpec")
                    now + delay
                }
                else -> {
                    ScheduledTimeParser.parseTriggerAtMs(atSpec!!, now, zone)
                        ?: return PhoneBridge.Answer.Error("invalid --at time: $atSpec")
                }
            }
        val created = creator(goal, triggerAtMs, requiresDevice, agentBin)
            ?: return PhoneBridge.Answer.Error("cannot schedule task")
        val payload =
            Obj(
                linkedMapOf(
                    "scheduled" to Bool(true),
                    "id" to Str(created.taskId),
                    "title" to Str(created.title),
                    "goal" to Str(created.goal),
                    "status" to Str(created.status.name),
                    "scheduledAtMs" to Num(triggerAtMs.toDouble()),
                    "scheduledAtLocal" to Str(ScheduledTimeParser.formatLocalTime(triggerAtMs, now, zone)),
                    "requiresDevice" to Bool(created.requiresDevice),
                    "targetAgentBin" to (created.targetAgentBin?.let(::Str) ?: Null),
                ),
            )
        return PhoneBridge.Answer.Ok(payload)
    }

    private fun watchTask(
        goal: String,
        constraints: List<String>,
    ): PhoneBridge.Answer {
        val creator = onWatch ?: return PhoneBridge.Answer.Denied("watch unavailable")
        val created = creator(goal, constraints) ?: return PhoneBridge.Answer.Error("cannot create watch")
        val state = stateProvider()
        val payload =
            Obj(
                linkedMapOf(
                    "watching" to Bool(true),
                    "id" to Str(created.taskId),
                    "title" to Str(created.title),
                    "goal" to Str(created.goal),
                    "status" to Str(created.status.name),
                    "constraints" to Lst(created.constraints.map(::Str)),
                    "allowBackground" to Bool(created.scope.allowBackground),
                    "allowWebResearch" to Bool(created.scope.allowWebResearch),
                    "backgroundEnabled" to Bool(state.settings.backgroundEnabled),
                    "needsBackgroundToggle" to Bool(!state.settings.backgroundEnabled),
                ),
            )
        return PhoneBridge.Answer.Ok(payload)
    }

    private fun mutateLifecycle(
        taskId: String,
        action: ((String) -> AssistantTask?)?,
    ): PhoneBridge.Answer {
        val fn = action ?: return PhoneBridge.Answer.Denied("task control unavailable")
        val updated = fn(taskId) ?: return PhoneBridge.Answer.Error("task not found: $taskId")
        val payload =
            Obj(
                linkedMapOf(
                    "id" to Str(updated.taskId),
                    "title" to Str(updated.title),
                    "status" to Str(updated.status.name),
                ),
            )
        return PhoneBridge.Answer.Ok(payload)
    }

    internal fun contextPage(query: String?, page: Int): String {
        val initial = stateProvider()
        val chats = contextChats(initial)
        val state = stateProvider()
        if (initial.ownerGeneration != state.ownerGeneration || initial.sources != state.sources) {
            return """{"status":"unavailable"}"""
        }
        return state.searchContext(chats, query, page)
    }

    private fun listTasks(): PhoneBridge.Answer {
        val state = stateProvider()
        val latest = state.runs.associateBy { it.taskId }
        val visible =
            state.tasks.values
                .filter { state.isVisibleWithinConnectedSources(it, latest[it.taskId]) }
                .sortedWith(compareBy<AssistantTask>({ it.isTerminal }, { it.status == TaskStatus.Candidate }, { -it.updatedAtMs }))
        val items =
            visible.map { task ->
                Obj(
                    linkedMapOf<String, Value>(
                        "id" to Str(task.taskId),
                        "title" to Str(task.title),
                        "status" to Str(task.status.name),
                        "kind" to Str(if (task.status == TaskStatus.Candidate) "candidate" else "accepted"),
                        "nextStep" to Str(task.nextStep),
                        "needsDecision" to Bool(task.status == TaskStatus.Candidate || task.status == TaskStatus.NeedsInput),
                        "question" to (task.questionForUser?.let(::Str) ?: Null),
                        "blockReason" to Str(task.blockReason.name),
                        "hasResult" to Bool(task.hasVerifiedResult),
                        "scheduledAtMs" to (task.scheduledAtMs?.let { Num(it.toDouble()) } ?: Null),
                        "requiresDevice" to Bool(task.requiresDevice),
                        "waitingForUnlock" to Bool(task.waitingForUnlock),
                        "targetAgentBin" to (task.targetAgentBin?.let(::Str) ?: Null),
                        "revision" to Num(task.revision.toDouble()),
                        "updatedAtMs" to Num(task.updatedAtMs.toDouble()),
                    ),
                )
            }
        val payload =
            Obj(
                linkedMapOf(
                    "readOnly" to Bool(true),
                    "backgroundEnabled" to Bool(state.settings.backgroundEnabled),
                    "tasks" to Lst(items),
                ),
            )
        return PhoneBridge.Answer.Ok(payload)
    }

    private fun showTask(taskId: String): PhoneBridge.Answer {
        val state = stateProvider()
        val task = state.tasks[taskId] ?: return PhoneBridge.Answer.Error("task not found: $taskId")
        if (!state.isVisibleWithinConnectedSources(task, state.runs.lastOrNull { it.taskId == taskId })) {
            return PhoneBridge.Answer.Denied("task source is not connected")
        }
        val refs =
            task.sourceRefs.map { ref ->
                Obj(
                    linkedMapOf(
                        "sourceId" to Str(ref.sourceId),
                        "entryId" to Str(ref.entryId),
                        "quote" to Str(ref.quote),
                        "observedAtMs" to Num(ref.observedAtMs.toDouble()),
                    ),
                )
            }
        val resultObj: Value =
            task.result?.let { r ->
                val arts =
                    r.artifacts.map { a ->
                        val preview = artifactReader(a)?.take(2048)
                        Obj(
                            linkedMapOf(
                                "artifactId" to Str(a.artifactId),
                                "relativePath" to Str(a.relativePath),
                                "mimeType" to Str(a.mimeType),
                                "sizeBytes" to Num(a.sizeBytes.toDouble()),
                                "available" to Bool(preview != null),
                                "preview" to (preview?.let(::Str) ?: Null),
                            ),
                        )
                    }
                Obj(
                    linkedMapOf(
                        "resultRevision" to Num(r.resultRevision.toDouble()),
                        "summary" to Str(r.summary),
                        "partial" to Bool(r.partial),
                        "missingCriteria" to Lst(r.missingCriteria.map(::Str)),
                        "verified" to Bool(task.hasVerifiedResult),
                        "artifacts" to Lst(arts),
                    ),
                )
            } ?: Null
        val payload =
            Obj(
                linkedMapOf(
                    "readOnly" to Bool(true),
                    "id" to Str(task.taskId),
                    "revision" to Num(task.revision.toDouble()),
                    "title" to Str(task.title),
                    "goal" to Str(task.goal),
                    "status" to Str(task.status.name),
                    "kind" to Str(if (task.status == TaskStatus.Candidate) "candidate" else "accepted"),
                    "constraints" to Lst(task.constraints.map(::Str)),
                    "nextStep" to Str(task.nextStep),
                    "question" to (task.questionForUser?.let(::Str) ?: Null),
                    "blockReason" to Str(task.blockReason.name),
                    "blockDetail" to (task.blockDetail?.let(::Str) ?: Null),
                    "scheduledAtMs" to (task.scheduledAtMs?.let { Num(it.toDouble()) } ?: Null),
                    "requiresDevice" to Bool(task.requiresDevice),
                    "waitingForUnlock" to Bool(task.waitingForUnlock),
                    "targetAgentBin" to (task.targetAgentBin?.let(::Str) ?: Null),
                    "sourceRefs" to Lst(refs),
                    "result" to resultObj,
                ),
            )
        return PhoneBridge.Answer.Ok(payload)
    }

    private fun AssistantState.isVisibleWithinConnectedSources(
        task: AssistantTask,
        latest: TaskRun?,
    ): Boolean {
        if (selectTask(task.taskId, latest) == null) return false
        if (task.sourceRefs.isNotEmpty() || task.scope.allowedSourceIds.isNotEmpty()) return true
        return task.origin == TaskLifecycleOrigin.MANUAL_CREATED || task.status == TaskStatus.Blocked ||
            (latest?.isCallTask == true && task.origin == TaskLifecycleOrigin.EXPLICIT_REQUEST)
    }
}
