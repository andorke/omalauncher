package dev.omalauncher.assistant

import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value

class AssistantTasksBridge(
    private val stateProvider: () -> AssistantState,
    private val artifactReader: (TaskArtifactRef) -> String? = { null },
    private val onWatch: ((goal: String, constraints: List<String>) -> AssistantTask?)? = null,
    private val onPause: ((taskId: String) -> AssistantTask?)? = null,
    private val onResume: ((taskId: String) -> AssistantTask?)? = null,
    private val onStop: ((taskId: String) -> AssistantTask?)? = null,
) {
    internal fun handle(args: List<String>): PhoneBridge.Answer {
        if (args.isEmpty()) return PhoneBridge.Answer.Usage("tasks list | show <id> | watch <goal> [constraints] | pause <id> | resume <id> | stop <id>")
        return when (args[0]) {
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
            else -> PhoneBridge.Answer.Usage("tasks supports list, show <id>, watch <goal> [constraints], pause <id>, resume <id>, stop <id>")
        }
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

    private fun listTasks(): PhoneBridge.Answer {
        val state = stateProvider()
        val enabledSources = state.sources.values.filter { it.enabled && it.availability != TaskSourceAvailability.REVOKED }.map { it.sourceId }.toSet()
        val visible =
            state.tasks.values
                .filter { isVisibleWithinConnectedSources(it, enabledSources) }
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
        val enabledSources = state.sources.values.filter { it.enabled && it.availability != TaskSourceAvailability.REVOKED }.map { it.sourceId }.toSet()
        if (!isVisibleWithinConnectedSources(task, enabledSources)) {
            return PhoneBridge.Answer.Denied("task source is not connected")
        }
        val refs =
            task.sourceRefs.filter { it.sourceId in enabledSources }.map { ref ->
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
                        "verified" to Bool(r.completionEvidence != null),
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
                    "sourceRefs" to Lst(refs),
                    "result" to resultObj,
                ),
            )
        return PhoneBridge.Answer.Ok(payload)
    }

    private fun isVisibleWithinConnectedSources(
        task: AssistantTask,
        enabledSources: Set<String>,
    ): Boolean {
        if (task.origin == TaskLifecycleOrigin.MANUAL_CREATED && task.sourceRefs.isEmpty()) return true
        if (task.sourceRefs.isEmpty() && task.scope.allowedSourceIds.isEmpty()) return task.status == TaskStatus.Blocked
        return task.sourceRefs.any { it.sourceId in enabledSources } || task.scope.allowedSourceIds.any { it in enabledSources }
    }
}
