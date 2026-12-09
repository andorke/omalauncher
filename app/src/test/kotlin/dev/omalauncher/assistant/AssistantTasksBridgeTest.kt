package dev.omalauncher.assistant

import dev.omalauncher.linux.PhoneBridge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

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

        for (invalid in listOf(listOf("create", "x"), listOf("delete", "t-visible"), listOf("enable-background"), emptyList())) {
            assertTrue("expected usage error for $invalid", bridge.handle(invalid) is PhoneBridge.Answer.Usage)
        }
    }

    @Test
    fun watchPauseResumeAndStopSubcommandsWorkWithoutEnablingGlobalBackground() {
        var currentStatus = TaskStatus.Ready
        val bridge =
            AssistantTasksBridge(
                stateProvider = { AssistantState(settings = AssistantSettings(backgroundEnabled = false)) },
                onWatch = { goal, constraints ->
                    AssistantTask(
                        taskId = "watch-1",
                        origin = TaskLifecycleOrigin.MANUAL_CREATED,
                        basisHash = "bh-watch-1",
                        sourceRefs = emptyList(),
                        title = goal.take(64),
                        goal = goal,
                        constraints = constraints,
                        criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, goal),
                        nextStep = goal,
                        status = TaskStatus.Ready,
                        scope = TaskScope(allowWebResearch = true, allowBackground = true),
                        createdAtMs = 1000L,
                        updatedAtMs = 1000L,
                    )
                },
                onPause = {
                    currentStatus = TaskStatus.Paused
                    AssistantTask(
                        taskId = it,
                        origin = TaskLifecycleOrigin.MANUAL_CREATED,
                        basisHash = "bh",
                        sourceRefs = emptyList(),
                        title = "Watch",
                        goal = "Watch",
                        criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "Watch"),
                        nextStep = "Watch",
                        status = currentStatus,
                        createdAtMs = 1000L,
                        updatedAtMs = 1000L,
                    )
                },
                onResume = {
                    currentStatus = TaskStatus.Ready
                    AssistantTask(
                        taskId = it,
                        origin = TaskLifecycleOrigin.MANUAL_CREATED,
                        basisHash = "bh",
                        sourceRefs = emptyList(),
                        title = "Watch",
                        goal = "Watch",
                        criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "Watch"),
                        nextStep = "Watch",
                        status = currentStatus,
                        createdAtMs = 1000L,
                        updatedAtMs = 1000L,
                    )
                },
                onStop = {
                    currentStatus = TaskStatus.Cancelled
                    AssistantTask(
                        taskId = it,
                        origin = TaskLifecycleOrigin.MANUAL_CREATED,
                        basisHash = "bh",
                        sourceRefs = emptyList(),
                        title = "Watch",
                        goal = "Watch",
                        criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "Watch"),
                        nextStep = "Watch",
                        status = currentStatus,
                        createdAtMs = 1000L,
                        updatedAtMs = 1000L,
                    )
                },
            )
        val watchAns = bridge.handle(listOf("watch", "Find direct tickets", "direct, under 300 EUR"))
        assertTrue(watchAns is PhoneBridge.Answer.Ok)
        val watchJson = JSONObject(watchAns.text.substringAfter('\n'))
        assertTrue(watchJson.getBoolean("watching"))
        assertTrue(watchJson.getBoolean("allowWebResearch"))
        assertTrue(watchJson.getBoolean("allowBackground"))
        assertFalse(watchJson.getBoolean("backgroundEnabled"))
        assertTrue(watchJson.getBoolean("needsBackgroundToggle"))

        assertEquals("Paused", JSONObject(bridge.handle(listOf("pause", "watch-1")).text.substringAfter('\n')).getString("status"))
        assertEquals("Ready", JSONObject(bridge.handle(listOf("resume", "watch-1")).text.substringAfter('\n')).getString("status"))
        assertEquals("Cancelled", JSONObject(bridge.handle(listOf("stop", "watch-1")).text.substringAfter('\n')).getString("status"))
    }

    @Test
    fun scheduleSubcommandParsesRelativeAbsoluteAndDeviceFlags() {
        val zone = ZoneId.of("Europe/Moscow")
        val now = ZonedDateTime.of(2026, 12, 9, 20, 0, 0, 0, zone).toInstant().toEpochMilli()

        assertEquals(900_000L, ScheduledTimeParser.parseDelayMs("15m"))
        assertEquals(5_400_000L, ScheduledTimeParser.parseDelayMs("1h30m"))
        assertEquals(45_000L, ScheduledTimeParser.parseDelayMs("45s"))
        assertEquals(7_200_000L, ScheduledTimeParser.parseDelayMs("2ч"))
        assertNull(ScheduledTimeParser.parseDelayMs("0m"))
        assertNull(ScheduledTimeParser.parseDelayMs("never"))

        val today2130 = ScheduledTimeParser.parseTriggerAtMs("21:30", now, zone)
        assertEquals(ZonedDateTime.of(2026, 12, 9, 21, 30, 0, 0, zone).toInstant().toEpochMilli(), today2130)

        val nextDay0900 = ScheduledTimeParser.parseTriggerAtMs("09:00", now, zone)
        assertEquals(ZonedDateTime.of(2026, 12, 10, 9, 0, 0, 0, zone).toInstant().toEpochMilli(), nextDay0900)

        val tomorrow1100 = ScheduledTimeParser.parseTriggerAtMs("завтра 11:00", now, zone)
        assertEquals(ZonedDateTime.of(2026, 12, 10, 11, 0, 0, 0, zone).toInstant().toEpochMilli(), tomorrow1100)

        var capturedGoal = ""
        var capturedTriggerAt = 0L
        var capturedDevice = false
        var capturedBin: String? = null
        val bridge =
            AssistantTasksBridge(
                stateProvider = { AssistantState() },
                onSchedule = { goal, triggerAt, requiresDevice, bin ->
                    capturedGoal = goal
                    capturedTriggerAt = triggerAt
                    capturedDevice = requiresDevice
                    capturedBin = bin
                    AssistantTask(
                        taskId = "sched-1",
                        origin = TaskLifecycleOrigin.MANUAL_CREATED,
                        basisHash = "bh-s1",
                        sourceRefs = emptyList(),
                        title = goal,
                        goal = goal,
                        criterion = CompletionCriterion(CompletionCriterionKind.USER_CONFIRMATION, goal),
                        nextStep = goal,
                        status = TaskStatus.Waiting,
                        scheduledAtMs = triggerAt,
                        oneShot = true,
                        dispatchToAgent = true,
                        requiresDevice = requiresDevice,
                        targetAgentBin = bin,
                        createdAtMs = now,
                        updatedAtMs = now,
                    )
                },
                clock = { now },
                zoneIdProvider = { zone },
            )

        val ans = bridge.handle(listOf("schedule", "Купи", "молоко", "--in", "15m", "--device", "--agent", "claude"))
        assertTrue(ans is PhoneBridge.Answer.Ok)
        val json = JSONObject(ans.text.substringAfter('\n'))
        assertTrue(json.getBoolean("scheduled"))
        assertEquals("sched-1", json.getString("id"))
        assertEquals("Купи молоко", capturedGoal)
        assertEquals(now + 900_000L, capturedTriggerAt)
        assertTrue(capturedDevice)
        assertEquals("claude", capturedBin)

        assertTrue(bridge.handle(listOf("schedule", "Без времени")) is PhoneBridge.Answer.Usage)
        assertTrue(bridge.handle(listOf("schedule", "Тест", "--in", "abc")) is PhoneBridge.Answer.Error)
    }
}
