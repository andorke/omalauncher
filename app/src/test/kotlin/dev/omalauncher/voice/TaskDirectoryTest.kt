package dev.omalauncher.voice

import dev.omalauncher.assistant.*
import dev.omalauncher.voice.live.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TaskDirectoryTest {
    private val directory = CallTaskDirectory { null }

    private fun task(id: String, status: TaskStatus = TaskStatus.Waiting) = AssistantTask(
        taskId = id, origin = TaskLifecycleOrigin.EXPLICIT_REQUEST, basisHash = "case-$id", sourceRefs = emptyList(),
        title = id, goal = id, criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, id),
        nextStep = id, status = status, createdAtMs = 1L, updatedAtMs = 1L,
    )

    private fun runFor(id: String) = TaskRun("voice-$id", id, RunOrigin.USER_MANUAL, 1, 1, 1, 1, "agy",
        TaskRunStatus.RUNNING, startedAtMs = 1L)

    @Test fun openReturnsBlockedAndPartialWithoutLeakingHiddenRevokedOrForeignWork() {
        val tasks = listOf(
            task("Inbox", TaskStatus.Blocked), task("incomplete", TaskStatus.Completed)
                .copy(result = TaskResult(1, "half", producedAtMs = 1, partial = true)),
            task("hidden"), task("foreign"), task("revoked").copy(blockReason = TaskBlockReason.SOURCE_REVOKED),
            task("finished", TaskStatus.Completed), task("stopped", TaskStatus.Cancelled),
            task("source").copy(scope = TaskScope(allowedSourceIds = setOf("missing"))),
        )
        val state = AssistantState(tasks = tasks.associateBy { it.taskId },
            runs = listOf(runFor("foreign").copy(ownerGeneration = 3)),
            presentations = mapOf("hidden" to TaskPresentation("hidden", snoozedUntilMs = 100)))
        val rows = directory.page(state, "open", null, 0, 20).getJSONArray("tasks")
        assertEquals(2, rows.length())
        assertEquals(setOf("blocked", "partial"), (0..1).map { rows.getJSONObject(it).getString("status") }.toSet())
        assertEquals(1, directory.page(state, "attention", "inBOX", 0, 20).getInt("total"))
        assertEquals(2, directory.page(state, "finished", null, 0, 20).getInt("total"))
        assertEquals(4, directory.page(state, "all", null, 0, 20).getInt("total"))
    }

    @Test fun groupCoversAllPagesButNotLateArrivalsAndNeverRetargetsAnotherRun() {
        val tasks = (1..9).map { task("task-$it") }.associateBy { it.taskId }
        val state = AssistantState(tasks = tasks, runs = tasks.keys.map(::runFor))
        val page = directory.page(state, "active", null, 0, 0)
        val group = requireNotNull(directory.group(page.getString("active_group")))
        assertEquals(9, group.size)
        assertEquals(3, directory.page(state, "active", null, page.getInt("next_page"), 0).getJSONArray("tasks").length())
        assertFalse(directory.page(state, "active", "task", 0, 0).has("active_group"))
        val selected = requireNotNull(directory.selection(page.getJSONArray("tasks").getJSONObject(0).getString("ref")))
        assertNotNull(directory.status(state, selected))
        val later = state.copy(tasks = tasks + ("late" to task("late")),
            runs = state.runs + runFor("late") + runFor(selected.id).copy(runId = "replacement"))
        assertEquals(8, group.count { it.current(later) })
        assertNull(directory.status(later, selected))
        assertNull(directory.status(state.copy(ownerGeneration = 2L), selected))
        assertNull(directory.status(state.copy(tasks = tasks + (selected.id to task(selected.id).copy(permissionRevision = 2))), selected))
        assertNull(directory.selection("replacement"))
    }

    @Test fun scopedToolRequiresIssuedReferenceAndKeepsLocalAndExternalIntentDistinct() {
        val config = liveConfiguration("", "now", preferences = true).getJSONObject("session")
        val tools = config.getJSONArray("tools")
        val tool = (0 until tools.length()).map(tools::getJSONObject).single { it.getString("name") == "manage_tasks" }
        val parameters = tool.getJSONObject("parameters")
        assertFalse(parameters.getBoolean("additionalProperties"))
        assertTrue(config.getString("instructions").contains("For an external to-do app or a fresh fact"))
        assertFalse(liveConfiguration("", "now").toString().contains("manage_tasks"))
        assertFalse(lockedCallConfiguration(true).toString().contains("manage_tasks"))
        fun parse(fields: String) = parseCallAction("request", "manage_tasks", JSONObject(fields))
        assertEquals("open", parse("""{"operation":"list"}""")?.value)
        assertNull(parse("""{"operation":"list","page":-1}"""))
        assertNull(parse("""{"operation":"list","filter":"all","ref":"t1"}"""))
        assertNull(parse("""{"operation":"stop","ref":"g1"}"""))
        assertNull(parse("""{"operation":"stop_active","ref":"t2"}"""))
        assertNull(parse("""{"operation":"retry","ref":"t1","task":"untrusted"}"""))
        assertNotNull(parse("""{"operation":"stop_active","ref":"g2"}"""))
        assertNotNull(parse("""{"operation":"verify","ref":"t1"}"""))
        assertNull(parse("""{"operation":"done","task_id":"task-123"}"""))
    }
}
