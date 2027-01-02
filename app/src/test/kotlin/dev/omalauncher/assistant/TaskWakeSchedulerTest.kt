package dev.omalauncher.assistant

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlin.io.path.createTempDirectory

class TaskWakeSchedulerTest {
    private lateinit var tempDir: File
    private var nowMs: Long = 1_000_000L

    private class FakeWakeBackend : TaskWakeBackend {
        var periodicCalls = 0
        var lastIntervalMs = 0L
        val coalescedReasons = ArrayList<String>()
        var cancelCalls = 0
        val retries = linkedSetOf<BackgroundRetry>()

        override fun scheduleRetry(retry: BackgroundRetry) {
            retries.add(retry)
        }

        var oneShotRequests = 0
        val oneShotSchedules = linkedMapOf<String, Long>()
        val cancelledOneShots = ArrayList<String>()
        val nextWakes = ArrayList<Pair<Long, String>>()
        var cancelNextWakeCalls = 0

        override fun schedulePeriodic(intervalMs: Long) {
            periodicCalls++
            lastIntervalMs = intervalMs
        }

        override fun requestCoalescedEvaluation(reason: String) {
            coalescedReasons += reason
        }

        var healthy = true
        override fun oneShotHealthy(taskId: String) = healthy

        override fun scheduleOneShotAt(
            taskId: String,
            triggerAtMs: Long,
        ) {
            oneShotRequests++
            oneShotSchedules[taskId] = triggerAtMs
        }

        override fun cancelOneShot(taskId: String) {
            cancelledOneShots += taskId
        }

        override fun scheduleNextWakeAt(
            triggerAtMs: Long,
            reason: String,
        ) {
            nextWakes += triggerAtMs to reason
        }

        override fun cancelNextWake() {
            cancelNextWakeCalls++
        }

        override fun cancelAll() {
            cancelCalls++
            retries.clear()
        }
    }

    @Before
    fun setUp() {
        tempDir = createTempDirectory("task-wake-test").toFile()
        nowMs = 1_000_000L
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun periodicScheduleDeduplicatesAndCoalescesEventBurstsAndNeverRunsWhenOff() {
        val backend = FakeWakeBackend()
        val scheduler = TaskWakeScheduler(backend, clock = { nowMs }, minCoalesceGapMs = 10_000L)

        assertFalse(scheduler.notifyEvent("foreground", backgroundEnabled = false, linuxAvailable = true))
        assertEquals(0, backend.coalescedReasons.size)

        scheduler.syncSchedule(backgroundEnabled = true, linuxAvailable = true)
        scheduler.syncSchedule(backgroundEnabled = true, linuxAvailable = true)
        assertEquals(1, backend.periodicCalls)
        assertEquals(TaskSchedulePolicy.PERIODIC_INTERVAL_MS, backend.lastIntervalMs)

        assertTrue(scheduler.notifyEvent("source_changed", backgroundEnabled = true, linuxAvailable = true))
        nowMs += 2_000L
        assertFalse(scheduler.notifyEvent("foreground", backgroundEnabled = true, linuxAvailable = true))
        nowMs += 11_000L
        assertTrue(scheduler.notifyEvent("turn_done", backgroundEnabled = true, linuxAvailable = true))
        assertEquals(listOf("source_changed", "turn_done"), backend.coalescedReasons)

        scheduler.syncSchedule(backgroundEnabled = false, linuxAvailable = true)
        assertEquals(1, backend.cancelCalls)
    }

    private fun backgroundCoordinator(backend: FakeWakeBackend, transport: TaskExecutionTransport): TaskCoordinator {
        val index = SourceIndexStore(tempDir)
        val artifacts = TaskArtifactStore(tempDir)
        return TaskCoordinator(
            store = AssistantTaskStore(tempDir),
            sourceIndexStore = index,
            artifactStore = artifacts,
            sourceReader = TaskSourceReader(index, { emptyList() }, { _, _ -> Result.success("") }),
            discovery = TaskDiscovery { DiscoveryModelResponse("""{"proposals":[]}""") },
            runner = TaskRunner(artifacts, transport, clock = { nowMs }),
            wakeScheduler = TaskWakeScheduler(backend, clock = { nowMs }),
            sandboxBaseDir = tempDir,
            clock = { nowMs },
        ).also { it.setBackgroundEnabled(true) }
    }

    @Test fun onlyASureRefusalRetriesAndOnlyTheAdmittedTurnCanResolve() {
        val backend = FakeWakeBackend()
        val coordinator = backgroundCoordinator(backend) { _, _, _, _ -> error("no executor") }
        val goal = "check status"
        val task = coordinator.scheduleTask(goal, nowMs + 5000, false, "agy")!!
        val claimed = coordinator.scheduledClaim(coordinator.claimScheduledTaskNow(task.taskId)!!)!!
        assertNull(coordinator.prepareDispatch(claimed, "codex"))
        coordinator.dispatchNotSent(claimed, TaskBlockReason.NETWORK_UNAVAILABLE)
        val deferred = coordinator.uiState.tasks.getValue(task.taskId)
        assertFalse(deferred.isTerminal)
        assertEquals(TaskBlockReason.NETWORK_UNAVAILABLE, deferred.blockReason)
        assertEquals(deferred.scheduledAtMs, backend.oneShotSchedules[task.taskId])
        assertNull(coordinator.prepareDispatch(claimed, "agy"))
        nowMs = deferred.scheduledAtMs!!
        val next = (coordinator.claimDueScheduledTasks(false).single() as ScheduledDispatchAction.DispatchNow).task
        val run = coordinator.prepareDispatch(coordinator.scheduledClaim(next)!!, "agy")!!
        assertFalse(coordinator.scheduledCurrent(claimed))
        assertTrue(coordinator.scheduledCurrent(run))
        val answer = "Заявка на согласовании у охраны."
        val finished = coordinator.updateCallTask(run, goal, TaskStatus.Completed, 1, answer, basis = TaskBasis.ToolResult)!!
        assertTrue(finished.verificationPassed)
        assertEquals(answer, coordinator.uiState.tasks.getValue(task.taskId).result?.summary)
        assertNull(coordinator.updateCallTask(run, goal, TaskStatus.Completed, 1, answer, basis = TaskBasis.ToolResult))
        assertTrue(coordinator.claimDueScheduledTasks(false).isEmpty())
    }

    @Test fun recoveryDefersOnlyUnsentAndIgnoresLateRepliesAfterCrashOrStop() {
        val backend = FakeWakeBackend()
        fun coordinator() = backgroundCoordinator(backend) { _, _, _, _ -> error("no executor") }
        val first = coordinator()
        fun claim(label: String): TaskRun {
            val task = first.scheduleTask(label, nowMs + 5000, false)!!
            return first.scheduledClaim(first.claimScheduledTaskNow(task.taskId)!!)!!
        }
        val before = claim("before")
        val after = first.prepareDispatch(claim("after"), "agy")!!
        val cancelled = first.prepareDispatch(claim("cancel"), "agy")!!
        first.cancelTask(cancelled.taskId)
        assertNull(first.updateCallTask(cancelled, "cancel", TaskStatus.Completed, 1, "late", basis = TaskBasis.ToolResult))
        val restored = coordinator()
        restored.recoverAfterCrash()
        val tasks = restored.uiState.tasks
        assertTrue(tasks.getValue(before.taskId).isScheduledDispatch)
        assertFalse(tasks.getValue(after.taskId).isScheduledDispatch)
        assertEquals(TaskBlockReason.EXECUTOR_UNVERIFIED, tasks.getValue(after.taskId).blockReason)
        assertEquals(TaskStatus.Cancelled, tasks.getValue(cancelled.taskId).status)
        assertNull(restored.updateCallTask(after, "after", TaskStatus.Completed, 1, "late", basis = TaskBasis.ToolResult))
        nowMs += 600_000
        val due = restored.claimDueScheduledTasks(false).single() as ScheduledDispatchAction.DispatchNow
        assertEquals(before.taskId, due.task.taskId)
    }

    @Test fun scheduledDispatchClaimsWorkBeforePublishingAnything() {
        val backend = FakeWakeBackend()
        val coordinator = backgroundCoordinator(backend) { _, _, _, _ -> error("no executor") }
        val timer = coordinator.scheduleTask("check status", nowMs + 5000, false)!!
        val manual = coordinator.scheduleTask("prepare summary", nowMs + 60000, false)!!
        assertNull(coordinator.claimRun(manual.taskId, RunOrigin.USER_MANUAL, "agy"))
        nowMs += 6000
        val due = (coordinator.claimDueScheduledTasks(false).single() as ScheduledDispatchAction.DispatchNow).task
        val immediate = coordinator.claimScheduledTaskNow(manual.taskId)!!
        assertEquals(timer.taskId, due.taskId)
        for (task in listOf(due, immediate)) {
            assertFalse(task.isTerminal)
            assertNull(task.result)
            assertEquals(1, coordinator.uiState.runs.count { it.taskId == task.taskId && it.isActive })
            assertNull(coordinator.claimScheduledTaskNow(task.taskId))
        }
        assertTrue(coordinator.claimDueScheduledTasks(false).isEmpty())
    }

    @Test fun foregroundSyncDoesNotReinstallTheSameWake() {
        val backend = FakeWakeBackend()
        val coordinator = backgroundCoordinator(backend) { _, _, _, _ -> error("no executor") }
        coordinator.scheduleTask("later", nowMs + 50000, false)!!
        repeat(5) { coordinator.resyncScheduledWakes() }
        assertEquals(1, backend.oneShotRequests)
        backend.healthy = false
        coordinator.resyncScheduledWakes()
        backend.healthy = true
        coordinator.resyncScheduledWakes()
        assertEquals(2, backend.oneShotRequests)
        coordinator.resyncScheduledWakes(force = true)
        assertEquals(3, backend.oneShotRequests)
    }

    private val ready = EnvironmentAvailability(true, true, false, "claude", "1.2.0")

    @Test
    fun lostAgentOutputIsRetriedWithShortBackoffAndRecoveryClearsTheFailure() = runBlocking {
        val backend = FakeWakeBackend()
        var calls = 0
        val coordinator = backgroundCoordinator(backend) { _, _, _, _ ->
            if (++calls < 3) TaskTransportResult("", error = "agent output closed")
            else TaskTransportResult("""{"summary":"Still looking","claimedComplete":false,"noProgress":true}""")
        }
        val id = coordinator.createManualTask("Find", "Check", allowBackground = true)!!.taskId
        assertTrue(coordinator.evaluateBackgroundTick(ready, false) is BackgroundTickOutcome.Executed)
        for (delay in listOf(30_000L, 60_000L)) {
            val waiting = coordinator.store.snapshot().tasks.getValue(id)
            val retry = backend.retries.last()
            assertEquals(BackgroundRetry(id, waiting.revision, nowMs + delay), retry)
            assertEquals(retry.atMs, waiting.nextCheckAtMs)
            assertEquals(TaskBlockReason.NETWORK_UNAVAILABLE, waiting.blockReason)
            assertEquals(0, waiting.noProgressCount)
            nowMs += delay - 1
            assertTrue(coordinator.evaluateBackgroundTick(ready, false, retry) is BackgroundTickOutcome.Deferred)
            nowMs++
            assertTrue(coordinator.evaluateBackgroundTick(ready.copy(networkAvailable = false), false, retry) is BackgroundTickOutcome.Deferred)
            assertTrue(coordinator.evaluateBackgroundTick(ready, false, retry) is BackgroundTickOutcome.Executed)
            assertEquals(BackgroundTickOutcome.Deferred("stale_retry"), coordinator.evaluateBackgroundTick(ready, false, retry))
        }
        val recovered = coordinator.store.snapshot().tasks.getValue(id)
        assertEquals(TaskBlockReason.NONE, recovered.blockReason)
        assertNull(recovered.blockDetail)
        assertEquals(0, recovered.transientErrorCount)
        assertEquals(3, calls)
        assertEquals(2, backend.retries.size)
        assertEquals(3, coordinator.store.snapshot().backgroundRunTimestampsMs.size)
    }

    @Test
    fun retriesAreBoundToOneRevisionAndCannotRunOtherTasksAfterPauseOrDisable() = runBlocking {
        val backend = FakeWakeBackend()
        var calls = 0
        val coordinator = backgroundCoordinator(backend) { _, _, _, _ ->
            calls++
            TaskTransportResult("", error = "proxy_unavailable:no network for proxy daemon")
        }
        val id = coordinator.createManualTask("First", "Check", allowBackground = true)!!.taskId
        coordinator.evaluateBackgroundTick(ready, false)
        val retry = backend.retries.single()
        nowMs = retry.atMs
        coordinator.createManualTask("Second", "Other check", allowBackground = true)
        coordinator.setBackgroundEnabled(false)
        assertTrue(backend.retries.isEmpty())
        assertTrue(coordinator.evaluateBackgroundTick(ready, false, retry) is BackgroundTickOutcome.Deferred)
        coordinator.setBackgroundEnabled(true)
        assertEquals(retry, backend.retries.single())
        assertTrue(coordinator.evaluateBackgroundTick(ready.copy(userAgentBusy = true), false, retry) is BackgroundTickOutcome.Deferred)
        coordinator.pauseTask(id)
        assertEquals(BackgroundTickOutcome.Deferred("stale_retry"), coordinator.evaluateBackgroundTick(ready, false, retry))
        assertEquals(1, calls)
    }

    @Test
    fun retriesLinkTheActualWorkerToAdmissionWithoutRelaunchingTheGoal() = runBlocking {
        val backend = FakeWakeBackend()
        var calls = 0
        val coordinator = backgroundCoordinator(backend) { _, _, _, _ ->
            calls++
            TaskTransportResult("", error = "agent output closed")
        }
        val log = TaskTrace(tempDir) { nowMs }
        coordinator.tracing = log
        val id = coordinator.createManualTask("Find", "Check", allowBackground = true)!!.taskId
        coordinator.evaluateBackgroundTick(ready, true, wakeId = "first")
        val retry = backend.retries.last()
        nowMs = retry.atMs
        coordinator.evaluateBackgroundTick(ready.copy(networkAvailable = false), true, retry, wakeId = "network")
        val rows = log.read(task = id).rows
        assertTrue(rows.any { it.kind == TraceKind.Registered })
        assertTrue(rows.any { it.kind == TraceKind.Retry })
        assertEquals(rows.last { it.kind == TraceKind.Wake }.ref.attempt,
            rows.last { it.kind == TraceKind.NoNetwork }.ref.attempt)
        assertEquals(1, calls)
        assertEquals(TraceKind.Disabled, BackgroundEligibility.Deferred("off").traceKind(false))
        assertEquals(TraceKind.Limited, BackgroundEligibility.Deferred("user_agent_busy").traceKind(true))
        assertEquals(TraceKind.Coalesced, BackgroundEligibility.Deferred("task_already_running").traceKind(true))
        assertEquals(TraceKind.NoLinux,
            BackgroundEligibility.Deferred("offline", TaskBlockReason.LINUX_UNAVAILABLE).traceKind(true))
    }

    @Test
    fun permissionFailureAndManualDisconnectDoNotScheduleTransportRetries() = runBlocking {
        val backend = FakeWakeBackend()
        var reason = "permission denied"
        val coordinator = backgroundCoordinator(backend) { _, _, _, _ -> TaskTransportResult("", error = reason) }
        val id = coordinator.createManualTask("Check", "Query", allowBackground = true)!!.taskId
        coordinator.evaluateBackgroundTick(ready, false)
        assertEquals(nowMs + TaskSchedulePolicy.BASE_TRANSIENT_ERROR_DELAY_MS, coordinator.store.snapshot().tasks.getValue(id).nextCheckAtMs)
        reason = "agent output closed"
        coordinator.continueTaskManually(id, "claude", "1.2.0")
        assertTrue(backend.retries.isEmpty())
        assertFalse(TaskTransportResult("", error = reason, cancelled = true).isTransportInterruption())
        assertEquals(nowMs + 4 * TaskSchedulePolicy.BASE_TRANSIENT_ERROR_DELAY_MS, TaskSchedulePolicy.nextCheckAfterTransientError(3, nowMs, true))
    }

    @Test
    fun gatingEnforcesBusyUser24hCapThreeNoProgressBackoffAndOfflineHonesty() =
        runBlocking {
            val backend = FakeWakeBackend()
            val scheduler = TaskWakeScheduler(backend, clock = { nowMs })
            val store = AssistantTaskStore(tempDir)
            val index = SourceIndexStore(tempDir)
            val artifacts = TaskArtifactStore(tempDir)
            val reader = TaskSourceReader(index, { emptyList() }, { _, _ -> Result.success("") })
            val discovery = TaskDiscovery { DiscoveryModelResponse("{\"proposals\":[]}") }
            var runCalls = 0
            val runner =
                TaskRunner(
                    artifactStore = artifacts,
                    transport = { _, _, _, _ ->
                        runCalls++
                        TaskTransportResult("""{"summary":"No direct flights yet","claimedComplete":false,"noProgress":true}""")
                    },
                    clock = { nowMs },
                )
            val coordinator =
                TaskCoordinator(
                    store = store,
                    sourceIndexStore = index,
                    artifactStore = artifacts,
                    sourceReader = reader,
                    discovery = discovery,
                    runner = runner,
                    wakeScheduler = scheduler,
                    sandboxBaseDir = tempDir,
                    clock = { nowMs },
                )

            val task =
                coordinator.createManualTask(
                    title = "Tickets",
                    goal = "Find direct tickets under 300 EUR",
                    criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "Direct ticket", requiredKeywords = listOf("direct")),
                    allowWebResearch = true,
                    allowBackground = true,
                )!!
            coordinator.setBackgroundEnabled(true, linuxAvailable = true)

            val busyEnv = EnvironmentAvailability(linuxReady = true, networkAvailable = true, userAgentBusy = true, verifiedBackgroundBin = "claude", verifiedBackgroundVersion = "1.2.0")
            val busyTick = coordinator.evaluateBackgroundTick(busyEnv, systemNotificationsAllowed = false)
            assertTrue(busyTick is BackgroundTickOutcome.Deferred)
            assertEquals("user_agent_busy", (busyTick as BackgroundTickOutcome.Deferred).reason)
            assertEquals(0, runCalls)

            val offlineEnv = EnvironmentAvailability(linuxReady = true, networkAvailable = false, userAgentBusy = false, verifiedBackgroundBin = "claude", verifiedBackgroundVersion = "1.2.0")
            val offlineTick = coordinator.evaluateBackgroundTick(offlineEnv, systemNotificationsAllowed = false)
            assertTrue(offlineTick is BackgroundTickOutcome.Deferred)
            assertEquals(TaskBlockReason.NETWORK_UNAVAILABLE, (offlineTick as BackgroundTickOutcome.Deferred).blockReason)
            assertEquals(0, runCalls)

            val readyEnv = EnvironmentAvailability(linuxReady = true, networkAvailable = true, userAgentBusy = false, verifiedBackgroundBin = "claude", verifiedBackgroundVersion = "1.2.0")
            val first = coordinator.evaluateBackgroundTick(readyEnv, systemNotificationsAllowed = false)
            assertTrue(first is BackgroundTickOutcome.Executed)
            assertEquals(1, runCalls)
            val after1 = coordinator.store.snapshot().tasks.getValue(task.taskId)
            assertEquals(1, after1.noProgressCount)
            assertEquals(nowMs + TaskSchedulePolicy.FIRST_NO_PROGRESS_DELAY_MS, after1.nextCheckAtMs)

            nowMs += 30L * 60_000L
            val tooEarly = coordinator.evaluateBackgroundTick(readyEnv, systemNotificationsAllowed = false)
            assertTrue(tooEarly is BackgroundTickOutcome.Deferred)
            assertEquals(1, runCalls)

            nowMs += 31L * 60_000L
            val second = coordinator.evaluateBackgroundTick(readyEnv, systemNotificationsAllowed = false)
            assertTrue(second is BackgroundTickOutcome.Executed)
            val after2 = coordinator.store.snapshot().tasks.getValue(task.taskId)
            assertEquals(2, after2.noProgressCount)
            assertEquals(nowMs + TaskSchedulePolicy.SECOND_NO_PROGRESS_DELAY_MS, after2.nextCheckAtMs)

            nowMs += TaskSchedulePolicy.SECOND_NO_PROGRESS_DELAY_MS + 1000L
            val third = coordinator.evaluateBackgroundTick(readyEnv, systemNotificationsAllowed = false)
            assertTrue(third is BackgroundTickOutcome.Executed)
            val after3 = coordinator.store.snapshot().tasks.getValue(task.taskId)
            assertEquals(3, after3.noProgressCount)
            assertEquals(TaskBlockReason.NO_PROGRESS_LIMIT, after3.blockReason)
            assertNull(after3.nextCheckAtMs)

            nowMs += 10L * 60L * 60_000L
            val afterLimit = coordinator.evaluateBackgroundTick(readyEnv, systemNotificationsAllowed = false)
            assertTrue(afterLimit is BackgroundTickOutcome.Deferred)
            assertEquals(3, runCalls)

            val task2 = coordinator.createManualTask("Task 2", "Second task", allowBackground = true)!!
            val capReached = coordinator.evaluateBackgroundTick(readyEnv, systemNotificationsAllowed = false)
            assertTrue(capReached is BackgroundTickOutcome.Deferred)
            assertEquals("rolling_24h_budget_exhausted", (capReached as BackgroundTickOutcome.Deferred).reason)
            assertEquals(3, runCalls)

            nowMs += TaskSchedulePolicy.ROLLING_WINDOW_MS + 1000L
            val noLinux = EnvironmentAvailability(linuxReady = false, networkAvailable = true, userAgentBusy = false, verifiedBackgroundBin = "claude", verifiedBackgroundVersion = "1.2.0")
            val linuxDown = coordinator.evaluateBackgroundTick(noLinux, systemNotificationsAllowed = false)
            assertTrue(linuxDown is BackgroundTickOutcome.Deferred)
            assertEquals(TaskBlockReason.LINUX_UNAVAILABLE, (linuxDown as BackgroundTickOutcome.Deferred).blockReason)
            assertEquals(TaskStatus.Blocked, coordinator.store.snapshot().tasks[task2.taskId]?.status)
        }

    @Test
    fun overdueSignalsCoalesceIntoSingleEvaluationAndDeadlinePreventsInfiniteRetries() =
        runBlocking {
            val store = AssistantTaskStore(tempDir)
            val index = SourceIndexStore(tempDir)
            val artifacts = TaskArtifactStore(tempDir)
            val reader = TaskSourceReader(index, { emptyList() }, { _, _ -> Result.success("") })
            val discovery = TaskDiscovery { DiscoveryModelResponse("{\"proposals\":[]}") }
            var calls = 0
            val runner =
                TaskRunner(
                    artifactStore = artifacts,
                    transport = { _, _, _, _ ->
                        calls++
                        TaskTransportResult("""{"summary":"Still checking","claimedComplete":false,"noProgress":true}""")
                    },
                    clock = { nowMs },
                )
            val coordinator =
                TaskCoordinator(
                    store = store,
                    sourceIndexStore = index,
                    artifactStore = artifacts,
                    sourceReader = reader,
                    discovery = discovery,
                    runner = runner,
                    sandboxBaseDir = tempDir,
                    clock = { nowMs },
                )
            coordinator.setBackgroundEnabled(true)
            val task =
                coordinator.createManualTask(
                    title = "Concert tickets",
                    goal = "Find tickets before Friday",
                    deadlineAtMs = nowMs + 10_000L,
                    allowBackground = true,
                )!!

            nowMs += 50_000L
            val env = EnvironmentAvailability(linuxReady = true, networkAvailable = true, userAgentBusy = false, verifiedBackgroundBin = "claude", verifiedBackgroundVersion = "1.2.0")
            val res = coordinator.evaluateBackgroundTick(env, systemNotificationsAllowed = false)
            assertTrue(res is BackgroundTickOutcome.Deferred)
            assertEquals(0, calls)
            assertEquals(TaskStatus.NeedsInput, coordinator.store.snapshot().tasks[task.taskId]?.status)
        }

    @Test
    fun scheduledTasksRespectLockScreenVariantASnoozeAndOneShotDeduplication() {
        val backend = FakeWakeBackend()
        val scheduler = TaskWakeScheduler(backend, clock = { nowMs })
        val store = AssistantTaskStore(tempDir)
        val index = SourceIndexStore(tempDir)
        val artifacts = TaskArtifactStore(tempDir)
        val reader = TaskSourceReader(index, { emptyList() }, { _, _ -> Result.success("") })
        val discovery = TaskDiscovery { DiscoveryModelResponse("{\"proposals\":[]}") }
        val runner =
            TaskRunner(
                artifactStore = artifacts,
                transport = { _, _, _, _ -> TaskTransportResult("""{"summary":"ok","claimedComplete":true}""") },
                clock = { nowMs },
            )
        val coordinator =
            TaskCoordinator(
                store = store,
                sourceIndexStore = index,
                artifactStore = artifacts,
                sourceReader = reader,
                discovery = discovery,
                runner = runner,
                wakeScheduler = scheduler,
                sandboxBaseDir = tempDir,
                clock = { nowMs },
            )

        val deviceTask =
            coordinator.scheduleTask(
                goal = "Заказать молоко в Самокате",
                scheduledAtMs = nowMs + 60_000L,
                requiresDevice = true,
                targetAgentBin = "claude",
            )!!
        val headlessTask =
            coordinator.scheduleTask(
                goal = "Проверить цены на билеты",
                scheduledAtMs = nowMs + 60_000L,
                requiresDevice = false,
            )!!
        assertEquals(nowMs + 60_000L, backend.oneShotSchedules[deviceTask.taskId])
        assertEquals(nowMs + 60_000L, backend.oneShotSchedules[headlessTask.taskId])

        assertTrue(coordinator.claimDueScheduledTasks(isDeviceLocked = false).isEmpty())

        nowMs += 65_000L
        val lockedActions = coordinator.claimDueScheduledTasks(isDeviceLocked = true)
        assertEquals(2, lockedActions.size)
        assertTrue(lockedActions.any { it is ScheduledDispatchAction.NotifyWaitingUnlock && it.task.taskId == deviceTask.taskId })
        assertTrue(lockedActions.any { it is ScheduledDispatchAction.DispatchNow && it.task.taskId == headlessTask.taskId })
        assertTrue(coordinator.hasTasksWaitingForUnlock())
        assertTrue(headlessTask.taskId in backend.cancelledOneShots)

        val duplicateLocked = coordinator.claimDueScheduledTasks(isDeviceLocked = true)
        assertTrue(duplicateLocked.isEmpty())

        val unlockedActions = coordinator.claimDueScheduledTasks(isDeviceLocked = false)
        assertEquals(1, unlockedActions.size)
        val dispatched = unlockedActions.single() as ScheduledDispatchAction.DispatchNow
        assertEquals(deviceTask.taskId, dispatched.task.taskId)
        assertFalse(coordinator.hasTasksWaitingForUnlock())
        assertTrue(coordinator.claimDueScheduledTasks(isDeviceLocked = false).isEmpty())

        val snoozeTask = coordinator.scheduleTask(goal = "Напомнить позже", scheduledAtMs = nowMs + 10_000L, requiresDevice = true)!!
        nowMs += 15_000L
        coordinator.claimDueScheduledTasks(isDeviceLocked = true)
        val snoozed = coordinator.snoozeScheduledTask(snoozeTask.taskId, delayMs = 15L * 60_000L)!!
        assertFalse(snoozed.waitingForUnlock)
        assertEquals(nowMs + 15L * 60_000L, snoozed.scheduledAtMs)

        val cancelled = coordinator.cancelTask(snoozeTask.taskId)!!
        assertEquals(TaskStatus.Cancelled, cancelled.status)
        assertTrue(snoozeTask.taskId in backend.cancelledOneShots)
    }

    @Test
    fun scheduledDeviceTasksDispatchWhenLockedVirtualScreenAllowedAndWaitOnBfuOrDisabled() {
        val backend = FakeWakeBackend()
        val scheduler = TaskWakeScheduler(backend, clock = { nowMs })
        val store = AssistantTaskStore(tempDir)
        val index = SourceIndexStore(tempDir)
        val artifacts = TaskArtifactStore(tempDir)
        val reader = TaskSourceReader(index, { emptyList() }, { _, _ -> Result.success("") })
        val discovery = TaskDiscovery { DiscoveryModelResponse("{\"proposals\":[]}") }
        val runner =
            TaskRunner(
                artifactStore = artifacts,
                transport = { _, _, _, _ -> TaskTransportResult("""{"summary":"ok","claimedComplete":true}""") },
                clock = { nowMs },
            )
        val coordinator =
            TaskCoordinator(
                store = store,
                sourceIndexStore = index,
                artifactStore = artifacts,
                sourceReader = reader,
                discovery = discovery,
                runner = runner,
                wakeScheduler = scheduler,
                sandboxBaseDir = tempDir,
                clock = { nowMs },
            )

        val bfuBlocked =
            coordinator.scheduleTask(
                goal = "Открыть почту на виртуальном экране",
                scheduledAtMs = nowMs + 10_000L,
                requiresDevice = true,
            )!!
        assertFalse(coordinator.hasDueDeviceScheduledTasks())
        nowMs += 15_000L
        assertTrue(coordinator.hasDueDeviceScheduledTasks())
        assertTrue(coordinator.hasDueDeviceScheduledTasks(bfuBlocked.taskId))
        assertFalse(coordinator.hasDueDeviceScheduledTasks("other-id"))

        val waiting =
            coordinator.claimDueScheduledTasks(
                isDeviceLocked = true,
                canRunDeviceWhileLocked = false,
            )
        assertEquals(1, waiting.size)
        assertTrue(waiting.single() is ScheduledDispatchAction.NotifyWaitingUnlock)
        assertTrue(coordinator.hasTasksWaitingForUnlock())

        val afuTask =
            coordinator.scheduleTask(
                goal = "Проверить статус доставки",
                scheduledAtMs = nowMs + 5_000L,
                requiresDevice = true,
            )!!
        nowMs += 6_000L

        val dispatched =
            coordinator.claimDueScheduledTasks(
                isDeviceLocked = true,
                canRunDeviceWhileLocked = true,
            )
        assertEquals(2, dispatched.size)
        assertTrue(dispatched.all { it is ScheduledDispatchAction.DispatchNow })
        val ids = dispatched.map { (it as ScheduledDispatchAction.DispatchNow).task.taskId }.toSet()
        assertEquals(setOf(bfuBlocked.taskId, afuTask.taskId), ids)
        assertFalse(coordinator.hasTasksWaitingForUnlock())
        assertFalse(coordinator.hasDueDeviceScheduledTasks())
        assertTrue(bfuBlocked.taskId in backend.cancelledOneShots)
        assertTrue(afuTask.taskId in backend.cancelledOneShots)

        val duplicate =
            coordinator.claimDueScheduledTasks(
                isDeviceLocked = true,
                canRunDeviceWhileLocked = true,
            )
        assertTrue(duplicate.isEmpty())

        val reqA = WorkManagerTaskWakeBackend.alarmRequestCode(bfuBlocked.taskId)
        val reqB = WorkManagerTaskWakeBackend.alarmRequestCode(bfuBlocked.taskId)
        assertEquals(reqA, reqB)
        assertTrue(reqA >= 41_000)
    }

    @Test
    fun computeNextWakeSelectsEarliestAcrossTasksSourcesDeferredAndQuietHours() {
        val utc = ZoneId.of("UTC")
        val daytime = Instant.parse("2026-12-30T12:00:00Z").toEpochMilli()
        val task =
            AssistantTask(
                taskId = "t1",
                origin = TaskLifecycleOrigin.MANUAL_CREATED,
                basisHash = "b1",
                sourceRefs = emptyList(),
                title = "Track",
                goal = "Track price",
                criterion = CompletionCriterion(CompletionCriterionKind.USER_CONFIRMATION, "Done"),
                nextStep = "Check",
                status = TaskStatus.Waiting,
                nextCheckAtMs = daytime + 20L * 60_000L,
                deadlineAtMs = daytime + 15L * 60_000L,
                scope = TaskScope(allowBackground = true),
                createdAtMs = daytime - 60_000L,
                updatedAtMs = daytime - 60_000L,
            )
        val checkedSource =
            TaskSource(
                sourceId = "file:notes.md",
                type = TaskSourceType.FILE,
                enabled = true,
                revision = 1L,
                reference = "notes.md",
                label = "notes.md",
                availability = TaskSourceAvailability.AVAILABLE,
                lastCheckedAtMs = daytime - 30L * 60_000L,
            )
        val offState =
            AssistantState(
                tasks = mapOf(task.taskId to task),
                sources = mapOf(checkedSource.sourceId to checkedSource),
                settings = AssistantSettings(backgroundEnabled = false),
            )
        assertNull(TaskSchedulePolicy.computeNextWakeAtMs(offState, daytime, utc))

        val deferredAt = daytime + 10L * 60_000L
        val onState =
            offState.copy(
                settings = AssistantSettings(backgroundEnabled = true, quietStartHour = 22, quietEndHour = 9),
                followThrough = FollowThrough(deferred = mapOf("k1" to deferredAt, "perm" to Long.MAX_VALUE)),
            )
        assertEquals(deferredAt, TaskSchedulePolicy.computeNextWakeAtMs(onState, daytime, utc))

        val quietNight = Instant.parse("2026-12-30T23:30:00Z").toEpochMilli()
        val expectedMorning = Instant.parse("2026-12-31T09:00:00Z").toEpochMilli()
        val nightState =
            AssistantState(
                sources = mapOf(checkedSource.sourceId to checkedSource.copy(lastCheckedAtMs = 0L)),
                settings = AssistantSettings(backgroundEnabled = true, quietStartHour = 22, quietEndHour = 9),
            )
        assertEquals(expectedMorning, TaskSchedulePolicy.computeNextWakeAtMs(nightState, quietNight, utc))

        val failingSource =
            TaskSource(
                sourceId = "file:broken.petr.json",
                type = TaskSourceType.FILE,
                enabled = true,
                revision = 1L,
                reference = "broken.petr.json",
                label = "broken",
                availability = TaskSourceAvailability.UNAVAILABLE,
                lastCheckedAtMs = daytime,
            )
        val healthyUnchecked =
            TaskSource(
                sourceId = "chat:agy",
                type = TaskSourceType.CHAT_SESSION,
                enabled = true,
                revision = 1L,
                reference = "agy",
                label = "AGY",
                availability = TaskSourceAvailability.AVAILABLE,
                lastCheckedAtMs = null,
            )
        val fairState =
            AssistantState(
                sources = mapOf(failingSource.sourceId to failingSource, healthyUnchecked.sourceId to healthyUnchecked),
                settings = AssistantSettings(backgroundEnabled = true, quietStartHour = 22, quietEndHour = 9),
            )
        assertEquals(daytime, TaskSchedulePolicy.computeNextWakeAtMs(fairState, daytime, utc))

        val failingOnly =
            fairState.copy(sources = mapOf(failingSource.sourceId to failingSource))
        assertEquals(daytime + TaskSchedulePolicy.SOURCE_UNAVAILABLE_BACKOFF_MS, TaskSchedulePolicy.computeNextWakeAtMs(failingOnly, daytime, utc))

        val explicitBackoff =
            failingSource.copy(backoffUntilMs = daytime + 45L * 60_000L)
        assertEquals(
            daytime + 45L * 60_000L,
            TaskSchedulePolicy.computeNextWakeAtMs(fairState.copy(sources = mapOf(explicitBackoff.sourceId to explicitBackoff)), daytime, utc),
        )

        val revokedOnly =
            fairState.copy(sources = mapOf(failingSource.sourceId to failingSource.copy(availability = TaskSourceAvailability.REVOKED)))
        assertNull(TaskSchedulePolicy.computeNextWakeAtMs(revokedOnly, daytime, utc))

        val oldestRun = daytime - 2L * 60L * 60_000L
        val cappedState =
            fairState.copy(
                backgroundRunTimestampsMs = listOf(oldestRun, daytime - 60L * 60_000L, daytime - 10L * 60_000L),
                settings = AssistantSettings(backgroundEnabled = true, quietStartHour = 0, quietEndHour = 0),
            )
        assertEquals(oldestRun + TaskSchedulePolicy.ROLLING_WINDOW_MS, TaskSchedulePolicy.computeNextWakeAtMs(cappedState, daytime, utc))
    }

    @Test
    fun timezoneChangeResyncMovesQuietHoursWakeWithoutBreakingManualOneShots() {
        val backend = FakeWakeBackend()
        nowMs = Instant.parse("2026-12-30T14:00:00Z").toEpochMilli()
        val scheduler = TaskWakeScheduler(backend, clock = { nowMs })
        val manualTrigger = nowMs + 90_000L
        scheduler.scheduleOneShot("sched-1", manualTrigger)

        val state =
            AssistantState(
                followThrough = FollowThrough(deferred = mapOf("k1" to nowMs + 10L * 60_000L)),
                settings = AssistantSettings(backgroundEnabled = true, quietStartHour = 22, quietEndHour = 9),
            )
        val utcWake = scheduler.resync(state, linuxAvailable = true, reason = "startup", zoneId = ZoneId.of("UTC"))
        assertEquals(nowMs + 10L * 60_000L, utcWake)

        val tokyoWake = scheduler.resync(state, linuxAvailable = true, reason = "timezone_changed", zoneId = ZoneId.of("Asia/Tokyo"))
        assertEquals(Instant.parse("2026-12-31T00:00:00Z").toEpochMilli(), tokyoWake)
        assertEquals(2, backend.nextWakes.size)
        assertEquals("timezone_changed", backend.nextWakes.last().second)

        scheduler.resync(state.copy(settings = state.settings.copy(backgroundEnabled = false)), linuxAvailable = true, reason = "disabled")
        assertEquals(1, backend.cancelCalls)
        assertTrue(backend.cancelledOneShots.isEmpty())
        assertEquals(manualTrigger, backend.oneShotSchedules["sched-1"])
    }

    @Test
    fun earlierDeadlineMovesNextWakeForwardAndRespectsMinLeadWithoutBusySpin() {
        val backend = FakeWakeBackend()
        nowMs = Instant.parse("2026-12-30T12:00:00Z").toEpochMilli()
        val utc = ZoneId.of("UTC")
        val scheduler = TaskWakeScheduler(backend, clock = { nowMs })
        val baseSettings = AssistantSettings(backgroundEnabled = true, quietStartHour = 0, quietEndHour = 0)

        val laterState = AssistantState(followThrough = FollowThrough(deferred = mapOf("a" to nowMs + 30L * 60_000L)), settings = baseSettings)
        assertEquals(nowMs + 30L * 60_000L, scheduler.syncNextWake(laterState, linuxAvailable = true, reason = "first", zoneId = utc))
        assertEquals(1, backend.nextWakes.size)

        val evenLater = AssistantState(followThrough = FollowThrough(deferred = mapOf("a" to nowMs + 45L * 60_000L)), settings = baseSettings)
        assertEquals(nowMs + 30L * 60_000L, scheduler.syncNextWake(evenLater, linuxAvailable = true, reason = "later", zoneId = utc))
        assertEquals(1, backend.nextWakes.size)

        val earlier = AssistantState(followThrough = FollowThrough(deferred = mapOf("a" to nowMs + 5L * 60_000L)), settings = baseSettings)
        assertEquals(nowMs + 5L * 60_000L, scheduler.syncNextWake(earlier, linuxAvailable = true, reason = "earlier", zoneId = utc))
        assertEquals(2, backend.nextWakes.size)

        val dueNow =
            AssistantState(
                sources = mapOf("chat:agy" to TaskSource("chat:agy", TaskSourceType.CHAT_SESSION, true, 1L, "agy", "AGY")),
                settings = baseSettings,
            )
        assertEquals(nowMs + TaskSchedulePolicy.MIN_NEXT_WAKE_LEAD_MS, scheduler.syncNextWake(dueNow, linuxAvailable = true, reason = "due", zoneId = utc))
        assertEquals(3, backend.nextWakes.size)

        assertNull(scheduler.syncNextWake(dueNow, linuxAvailable = false, reason = "linux_off", zoneId = utc))
        assertEquals(1, backend.cancelNextWakeCalls)
    }

    @Test
    fun workManagerNextWakeNameStaysDistinctFromPeriodicCoalescedAndManualOneShots() {
        assertNotEquals(WorkManagerTaskWakeBackend.NEXT_WAKE_WORK_NAME, WorkManagerTaskWakeBackend.PERIODIC_WORK_NAME)
        assertNotEquals(WorkManagerTaskWakeBackend.NEXT_WAKE_WORK_NAME, WorkManagerTaskWakeBackend.COALESCED_WORK_NAME)
        assertNotEquals(WorkManagerTaskWakeBackend.NEXT_WAKE_WORK_NAME, WorkManagerTaskWakeBackend.oneShotWorkName("sched-1"))
    }

    @Test
    fun savedVoiceSessionDiscoveryAndNativeLabelFormattingStayIsolatedAndIdempotent() {
        File(tempDir, "session-agy.json").writeText("""{"id":"s1"}""")
        File(tempDir, "transcript-codex.json").writeText("[]")
        File(tempDir, "previous-session-claude.json").writeText("""{"id":"s0"}""")
        File(tempDir, "previous-transcript-opencode.json").writeText("[]")
        File(tempDir, "usage-daily.json").writeText("{}")
        File(tempDir, "session-bad name.json").writeText("{}")

        assertEquals(setOf("agy", "codex", "claude", "opencode"), dev.omalauncher.discoverSavedVoiceBins(tempDir))
        val sig1 = dev.omalauncher.voiceSessionSignature(tempDir)
        assertTrue(sig1.isNotBlank())
        File(tempDir, "transcript-codex.json").writeText("""[{"who":"you","text":"hi"}]""")
        val sig2 = dev.omalauncher.voiceSessionSignature(tempDir)
        assertNotEquals(sig1, sig2)

        assertEquals("Calendar · Work", dev.omalauncher.formatNativeSourceLabel("calendar:android:work", "Work", "Calendar", "SMS"))
        assertEquals("Calendar · Work", dev.omalauncher.formatNativeSourceLabel("calendar:android:work", "Calendar · Work", "Calendar", "SMS"))
        assertEquals("Calendar", dev.omalauncher.formatNativeSourceLabel("calendar:android", "calendar", "Calendar", "SMS"))
        assertEquals("SMS · Family", dev.omalauncher.formatNativeSourceLabel("messages:android-sms:t1", "Family", "Calendar", "SMS"))
        assertEquals("SMS", dev.omalauncher.formatNativeSourceLabel("messages:android-sms", "sms", "Calendar", "SMS"))
        assertEquals("AGY", dev.omalauncher.formatNativeSourceLabel("chat:agy", "AGY", "Calendar", "SMS"))
    }
}
