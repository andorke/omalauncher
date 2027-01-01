package dev.omalauncher.assistant

data class TaskSelection internal constructor(
    val id: String,
    val owner: Long,
    val revision: Long,
    val permissions: Long,
    val run: String?,
    val active: Boolean,
) {
    internal fun current(state: AssistantState): Boolean = state.selectTask(id) == this
}

internal fun AssistantState.selectTask(
    id: String,
    latest: TaskRun? = runs.lastOrNull { it.taskId == id },
): TaskSelection? {
    val task = tasks[id] ?: return null
    if (latest != null && latest.ownerGeneration != ownerGeneration) return null
    if (task.blockReason == TaskBlockReason.SOURCE_REVOKED) return null
    val sourcesUsed = task.scope.allowedSourceIds + task.sourceRefs.map { it.sourceId }
    if (sourcesUsed.any { id ->
            val source = sources[id]
            source == null || !source.enabled || source.availability == TaskSourceAvailability.REVOKED
        }) return null
    return TaskSelection(id, ownerGeneration, task.revision, task.permissionRevision, latest?.runId, latest?.isActive == true)
}

internal data class CallAttempt(val source: TaskSelection, val verify: Boolean) {
    fun allowed(state: AssistantState): Boolean {
        if (source.active || !source.current(state)) return false
        val task = state.tasks.getValue(source.id)
        if (task.status == TaskStatus.Paused || task.status == TaskStatus.Candidate || task.isScheduledDispatch) return false
        if (task.sourceRefs.isNotEmpty() || task.scope.allowedSourceIds.isNotEmpty()) return false
        if (state.runs.none { it.isCallTask && it.taskId == source.id && it.runId == source.run }) return false
        if (state.tasks.values.any { it.retryOf == source.id }) return false
        return state.runs.none { it.isActive && state.tasks[it.taskId]?.verificationOf == source.id }
    }
}
