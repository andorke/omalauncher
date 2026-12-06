package dev.omalauncher.assistant

import dev.omalauncher.linux.PhoneBridge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantTasksBridgeTest {
    @Test
    fun listsAndShowsTasksWithinConnectedSourcesAndRejectsMutations() {
        val connected =
            TaskSource(
                sourceId = "chat:claude",
                type = TaskSourceType.CHAT_SESSION,
                enabled = true,
                revision = 1L,
                reference = "claude",
                label = "Claude",
            )
        val disconnected =
            TaskSource(
                sourceId = "file:private.md",
                type = TaskSourceType.FILE,
                enabled = false,
                revision = 1L,
                reference = "Documents/private.md",
                label = "private.md",
            )
        val visibleTask =
            AssistantTask(
                taskId = "t-visible",
                origin = TaskLifecycleOrigin.EXPLICIT_REQUEST,
                basisHash = "b1",
                sourceRefs = listOf(TaskSourceRef("chat:claude", "e1", "Find flights", 1000L, "fp1")),
                title = "Flights",
                goal = "Find flights to Tbilisi",
                criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "Flight found"),
                nextStep = "Check direct flights",
                status = TaskStatus.Waiting,
                scope = TaskScope(allowedSourceIds = setOf("chat:claude")),
                createdAtMs = 1000L,
                updatedAtMs = 1500L,
            )
        val hiddenTask =
            AssistantTask(
                taskId = "t-hidden",
                origin = TaskLifecycleOrigin.INFERRED_CANDIDATE,
                basisHash = "b2",
                sourceRefs = listOf(TaskSourceRef("file:private.md", "e2", "Secret", 1000L, "fp2")),
                title = "Secret",
                goal = "Secret file task",
                criterion = CompletionCriterion(CompletionCriterionKind.USER_CONFIRMATION, "Confirm"),
                nextStep = "Review",
                status = TaskStatus.Candidate,
                scope = TaskScope(allowedSourceIds = setOf("file:private.md")),
                createdAtMs = 1000L,
                updatedAtMs = 1500L,
            )
        val state =
            AssistantState(
                sources = mapOf(connected.sourceId to connected, disconnected.sourceId to disconnected),
                tasks = mapOf(visibleTask.taskId to visibleTask, hiddenTask.taskId to hiddenTask),
                settings = AssistantSettings(backgroundEnabled = false),
            )
        val bridge = AssistantTasksBridge(stateProvider = { state })

        val listAns = bridge.handle(listOf("list"))
        assertTrue(listAns is PhoneBridge.Answer.Ok)
        val listJson = JSONObject(listAns.text.substringAfter('\n'))
        assertTrue(listJson.getBoolean("readOnly"))
        assertFalse(listJson.getBoolean("backgroundEnabled"))
        val tasksArr = listJson.getJSONArray("tasks")
        assertEquals(1, tasksArr.length())
        assertEquals("t-visible", tasksArr.getJSONObject(0).getString("id"))

        val showOk = bridge.handle(listOf("show", "t-visible"))
        assertTrue(showOk is PhoneBridge.Answer.Ok)
        val showJson = JSONObject(showOk.text.substringAfter('\n'))
        assertEquals("Find flights to Tbilisi", showJson.getString("goal"))

        val showDenied = bridge.handle(listOf("show", "t-hidden"))
        assertTrue(showDenied is PhoneBridge.Answer.Denied)

        val showMissing = bridge.handle(listOf("show", "no-such-id"))
        assertTrue(showMissing is PhoneBridge.Answer.Error)

        for (mutating in listOf(listOf("create", "x"), listOf("delete", "t-visible"), listOf("enable-background"), listOf("pause", "t-visible"), emptyList())) {
            assertTrue("expected usage error for $mutating", bridge.handle(mutating) is PhoneBridge.Answer.Usage)
        }
    }

    @Test
    fun addSubcommandCreatesTaskWithoutEnablingBackground() {
        var createdGoal: String? = null
        var createdConstraints: List<String> = emptyList()
        val bridge =
            AssistantTasksBridge(
                stateProvider = { AssistantState(settings = AssistantSettings(backgroundEnabled = false)) },
                onCreateTask = { goal, constraints ->
                    createdGoal = goal
                    createdConstraints = constraints
                    AssistantTask(
                        taskId = "task-added",
                        origin = TaskLifecycleOrigin.MANUAL_CREATED,
                        basisHash = "bh-added",
                        sourceRefs = emptyList(),
                        title = goal.take(64),
                        goal = goal,
                        constraints = constraints,
                        criterion = CompletionCriterion(CompletionCriterionKind.USER_CONFIRMATION, goal),
                        nextStep = goal,
                        status = TaskStatus.Ready,
                        scope = TaskScope(allowBackground = false),
                        createdAtMs = 1000L,
                        updatedAtMs = 1000L,
                    )
                },
            )
        val ans = bridge.handle(listOf("add", "Find direct tickets", "direct, under 300 EUR"))
        assertTrue(ans is PhoneBridge.Answer.Ok)
        val json = JSONObject(ans.text.substringAfter('\n'))
        assertTrue(json.getBoolean("created"))
        assertEquals("task-added", json.getString("id"))
        assertFalse(json.getBoolean("allowBackground"))
        assertFalse(json.getBoolean("backgroundEnabled"))
        assertEquals("Find direct tickets", createdGoal)
        assertEquals(listOf("direct", "under 300 EUR"), createdConstraints)
    }
}
