package dev.omalauncher.assistant

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TaskTraceTest {
    private val secret = "email@example.invalid /user/private?token=SECRET"

    @Test fun oneCallCanContainTwoTasksAndOneSharedInterruptedReply() = temp { dir ->
        val log = TaskTrace(dir)
        for (i in 1..2) {
            val x = TraceRef(call = secret, attempt = "turn$i", task = "id$i", run = "run$i", command = "cmd$i", version = 1)
            log.mark(TraceKind.Accepted, x)
            log.mark(TraceKind.Sent, x)
            log.mark(TraceKind.Verified, x)
            log.mark(TraceKind.Saved, x)
            log.mark(TraceKind.Grouped, x.copy(reply = 2))
        }
        log.mark(TraceKind.Interrupted, TraceRef(call = secret, reply = 2), 460)
        log.mark(TraceKind.Declined, TraceRef(call = "other", attempt = secret))
        val first = log.read(call = secret)
        assertEquals(2, first.rows.count { it.kind == TraceKind.Grouped })
        assertEquals(0, first.rows.count { it.kind == TraceKind.Declined })
        assertTrue(first.rows.last().value == 460L)
        val technical = first.export().toString()
        assertFalse(technical.contains("id1") || technical.contains("SECRET") || technical.contains("cmd2"))
        assertTrue(technical.contains("unknown"))
        assertEquals(technical, log.read(call = secret).export().toString())
        assertEquals(1, log.read(task = "id1").rows.count { it.kind == TraceKind.Grouped })
        assertEquals(TraceKind.Interrupted, log.read(task = "id1").rows.last().kind)
        assertTrue(log.read(task = "id3").rows.isEmpty())
        assertFalse(dir.resolve("task-trace.json").readText().contains("SECRET"))
    }

    @Test fun closeDoesNotConcludeExecutionOrRetryAndLateWritesSurviveRestart() = temp { dir ->
        val log = TaskTrace(dir)
        val ref = TraceRef(call = secret, task = secret, attempt = secret)
        log.mark(TraceKind.Detached, ref)
        assertFalse(log.read(call = secret).export().getBoolean("result_saved"))
        log.mark(TraceKind.Saved, ref.copy(version = 3))
        log.read(call = secret)
        val after = TaskTrace(dir)
        assertEquals(TraceKind.Saved, after.read(task = secret).rows.last().kind)
        after.mark(TraceKind.Stale, ref.copy(version = 2))
        assertTrue(after.read(task = secret).export().getBoolean("result_saved"))
        after.clear()
        assertTrue(after.read(call = secret).rows.isEmpty())
        assertTrue(TaskTrace(dir).read(task = secret).rows.isEmpty())
    }

    @Test fun taskExportHasOnlyItsOwnEventsAndThePublicationOfItsCall() = temp { dir ->
        val log = TaskTrace.open(dir)
        val ref = TraceRef(call = "call", task = secret, attempt = "one")
        log.mark(TraceKind.Accepted, ref)
        log.mark(TraceKind.Unknown, ref.copy(task = "other", attempt = "two"))
        log.mark(TraceKind.DeckSaved, TraceRef(call = "call"))
        val json = dev.omalauncher.voice.live.CallDiagnostics.exportTask(dir, secret, null)!!
        assertFalse("SECRET" in json || "Unknown" in json)
        assertFalse(JSONObject(json).getBoolean("journal_included"))
        assertTrue("DeckSaved" in json)
        assertNull(dev.omalauncher.voice.live.CallDiagnostics.exportTask(dir, null, null))
        assertNull(dev.omalauncher.voice.live.CallDiagnostics.exportTask(dir, "absent", null))
    }

    @Test fun aSuccessfulRetryResolvesOnlyItsOwnFailureAndKeepsTheOldTimeline() = temp { dir ->
        val log = TaskTrace(dir)
        val ref = TraceRef(task = secret, attempt = "attempt", version = 1)
        log.mark(TraceKind.Accepted, ref.copy(task = null))
        log.mark(TraceKind.NoNetwork, ref)
        log.mark(TraceKind.Interrupted, ref)
        log.mark(TraceKind.Sent, ref)
        assertEquals(TraceKind.Interrupted, log.read(task = secret).problem)
        log.mark(TraceKind.Drained, ref)
        val report = log.read(task = secret)
        assertNull(report.problem)
        assertEquals(TraceKind.Accepted, report.rows.first().kind)
        assertEquals(5, report.rows.size)
        assertEquals(1, report.choices.size)
    }

    @Test fun attemptsKeepTheOriginalSourceAndShowAFailureEvenAfterHangup() = temp { dir ->
        val trace = TaskTrace(dir)
        val a = TraceRef(call = "call", attempt = "voice")
        trace.mark(TraceKind.Accepted, a)
        trace.mark(TraceKind.Declined, a)
        trace.mark(TraceKind.VoiceClosed, a)
        trace.mark(TraceKind.Accepted, TraceRef(attempt = "chat", source = TraceSource.Deck))
        val choices = trace.read().choices
        assertEquals(listOf(TraceSource.Deck, TraceSource.Voice), choices.map { it.source })
        assertEquals(TraceKind.Declined, choices.last().kind)
        assertEquals(choices, TaskTrace(dir).read().choices)
        val file = File(dir, "task-trace.json")
        val earlier = JSONObject(file.readText()).put("v", 1)
        val events = earlier.getJSONObject("data").getJSONArray("events")
        for (i in 0 until events.length()) events.getJSONArray(i).remove(15)
        file.writeText(earlier.toString())
        assertEquals(TraceSource.Voice, TaskTrace(dir).read().choices.last().source)
    }

    @Test fun limitsLossRollbackExpiryAndFutureStorageAreExplicit() = temp { dir ->
        var time = 5000L
        val log = TaskTrace(dir) { time }
        val ref = TraceRef(attempt = "a", task = secret)
        log.mark(TraceKind.Accepted, ref)
        repeat(3800) { log.mark(TraceKind.Step, ref) }
        log.mark(TraceKind.WriteFailed, ref)
        val report = log.read(task = secret)
        assertTrue(report.gap)
        assertTrue(report.rows.any { it.kind == TraceKind.Accepted })
        assertEquals(TraceKind.WriteFailed, report.rows.last().kind)
        time -= 100
        assertTrue(log.read(task = secret).gap)
        time += 8L * 86400000
        assertTrue(log.read(task = secret).rows.isEmpty())
        val file = File(dir, "task-trace.json")
        val raw = JSONObject().put("v", 17).put("data", secret).toString()
        file.writeText(raw)
        val next = TaskTrace(dir)
        next.mark(TraceKind.Accepted, ref)
        assertTrue(next.read(task = secret).gap)
        assertEquals(raw, file.readText())
    }

    @Test fun laterRunNeverInheritsVerificationOrDeliveryFromThePreviousRun() = temp { dir ->
        val trace = TaskTrace(dir)
        val old = TraceRef(task = "task", run = "first", version = 1)
        for (event in listOf(TraceKind.Registered, TraceKind.Sent, TraceKind.Verified, TraceKind.Saved, TraceKind.Posted))
            trace.mark(event, old)
        val now = old.copy(run = "second")
        trace.mark(TraceKind.Registered, now)
        trace.mark(TraceKind.WaitingSlot, now)
        val pending = trace.read(task = "task").export()
        assertFalse(pending.getBoolean("verified"))
        assertFalse(pending.getBoolean("result_saved"))
        assertFalse(pending.getJSONArray("delivery").toString().contains("Posted"))
        trace.mark(TraceKind.Sent, now)
        trace.mark(TraceKind.Unconfirmed, now)
        trace.mark(TraceKind.DeckSaved, now)
        assertEquals(TraceKind.Unconfirmed, trace.read(task = "task").problem)
    }

    @Test fun aDisconnectedTurnIsNotProofThatThereWasNoCommand() = temp { dir ->
        val trace = TaskTrace(dir)
        val ref = TraceRef(call = "one", attempt = "a")
        trace.mark(TraceKind.Accepted, ref)
        trace.mark(TraceKind.Disconnected, ref)
        assertTrue(trace.read(call = "one").missing)
    }

    @Test fun timingIsScopedToOneProcessAndTheLatestActualDeadline() = temp { dir ->
        var now = 15_000L
        val log = TaskTrace(dir) { now }
        val ref = TraceRef(task = secret, attempt = "one", source = TraceSource.Background)
        log.mark(TraceKind.Scheduled, ref, 3000L)
        log.mark(TraceKind.AlarmFailed, ref)
        log.mark(TraceKind.Enqueued, ref)
        val report = log.read(task = secret)
        assertEquals(18_000L, report.dueAt)
        assertEquals(TraceKind.Wake, report.next)
        assertNull(report.problem)
        assertEquals(3000L, report.export().getLong("due_in_ms"))
        assertTrue(report.export().has("elapsed_ms"))
        log.mark(TraceKind.Scheduled, ref.copy(task = "elsewhere"))
        log.mark(TraceKind.ScheduleFailed, ref.copy(task = "elsewhere"))
        val rejected = log.read(task = "elsewhere")
        assertFalse(rejected.wakeMissing)
        assertNull(rejected.next)
        assertEquals(TraceKind.ScheduleFailed, rejected.problem)
        val next = TaskTrace(dir) { now }
        now += 3500L
        val overdue = next.read(task = secret)
        assertTrue(overdue.wakeMissing)
        assertTrue(overdue.missing)
        assertEquals(-500L, overdue.export().getLong("due_in_ms"))
        assertTrue(overdue.export().getJSONArray("gaps").toString().contains("wake_not_observed"))
        next.mark(TraceKind.Wake, ref)
        next.mark(TraceKind.NoNetwork, ref)
        next.mark(TraceKind.NoDeadline, ref)
        val stopped = next.read(task = secret)
        assertFalse(stopped.wakeMissing)
        assertNull(stopped.dueAt)
        assertNull(stopped.next)
        assertEquals(TraceKind.NoNetwork, stopped.problem)
        assertFalse(stopped.export().has("elapsed_ms"))
        assertFalse(stopped.export().has("next"))
    }

    @Test fun savingANewRevisionKeepsTheElapsedTimeOfItsRun() {
        val initial = TraceRef(task = "t", run = "r", version = 4)
        val report = TraceReport(listOf(
            TraceRow(1, 0, 100, 1, TraceKind.Registered, initial, 0),
            TraceRow(2, 0, 200, 1, TraceKind.Sent, initial, 0),
            TraceRow(3, 0, 3150, 1, TraceKind.Verified, initial.copy(version = 5), 0),
            TraceRow(4, 0, 3160, 1, TraceKind.Saved, initial.copy(version = 5), 0),
        ), false, 0)
        assertEquals(3060L, report.elapsedMs)
        assertEquals(3060L, report.summary().getLong("elapsed_ms"))
    }

    @Test fun failedStorageRetriesWhenWritableAndClearDropsPendingWrites() = temp { dir ->
        val blocked = dir.resolve("blocked").apply { writeText("busy") }
        val ref = TraceRef(task = secret)
        val log = TaskTrace(blocked)
        log.mark(TraceKind.Sent, ref)
        assertTrue(log.read(task = secret).gap)
        check(blocked.delete() && blocked.mkdir())
        log.read(task = secret)
        assertEquals(TraceKind.Sent, TaskTrace(blocked).read(task = secret).last)
        log.mark(TraceKind.Step, ref)
        log.clear()
        assertTrue(log.read().rows.isEmpty())
        assertTrue(TaskTrace(blocked).read().rows.isEmpty())
    }

    @Test fun onlyAnAnchorOfAnOldRunningTaskSurvivesExpiry() = temp { dir ->
        var now = 1L
        val trace = TaskTrace(dir) { now }
        val job = TraceRef(task = secret, run = "ongoing")
        trace.maintain(setOf(secret))
        trace.mark(TraceKind.Registered, job)
        trace.mark(TraceKind.Sent, job)
        trace.mark(TraceKind.Step, job)
        trace.mark(TraceKind.Saved, TraceRef(task = "finished"))
        now += 8L * 86400000
        assertEquals(listOf(TraceKind.Sent), trace.read().rows.map { it.kind })
        trace.maintain(emptySet())
        assertTrue(trace.read().rows.isEmpty())
    }

    @Test fun noToolIsKnownOnlyAfterAnObservedDecision() = temp { dir ->
        val log = TaskTrace(dir)
        for (kind in listOf(TraceKind.Declined, TraceKind.Local, TraceKind.Correction, TraceKind.Duplicate,
            TraceKind.Read, TraceKind.AnswerOnly, TraceKind.Invalid)) {
            val ref = TraceRef(call = kind.name, attempt = kind.name)
            log.mark(TraceKind.Accepted, ref)
            assertTrue(log.read(call = kind.name).missing)
            log.mark(kind, ref)
            assertFalse(log.read(call = kind.name).missing)
        }
    }

    @Test fun notificationPolicyIsSeparateFromPostingAndReading() = temp { dir ->
        assertEquals(TraceKind.NotificationSkipped, NotificationDecision.Suppress("quiet_hours").traceKind())
        assertEquals(TraceKind.PermissionDenied, NotificationDecision.Suppress("system_notifications_not_allowed").traceKind())
        val decision = NotificationDecision.Deliver(secret, 1, secret, secret, false)
        val log = TaskTrace(dir)
        val ref = TraceRef(task = secret)
        log.mark(decision.traceKind(), ref)
        assertEquals(TraceKind.Posted, log.read(task = secret).next)
        log.mark(TraceKind.ChannelBlocked, ref)
        assertEquals(TraceKind.ChannelBlocked, log.read(task = secret).problem)
        log.mark(TraceKind.Posted, ref)
        val notification = log.read(task = secret).export().getJSONArray("delivery").getJSONObject(2)
        assertTrue(notification.getBoolean("expected"))
        assertEquals("Posted", notification.getString("outcome"))
        assertFalse(notification.has("read"))
    }

    @Test fun explanationHasOneSnapshotAndAccessMustSurviveTheRead() = kotlinx.coroutines.runBlocking {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val trace = TaskTrace(dir)
            val ref = TraceRef(task = secret, run = secret, version = 1)
            trace.mark(TraceKind.Registered, ref)
            trace.mark(TraceKind.WaitingSlot, ref)
            var access = true
            var revoked = false
            var reads = 0
            suspend fun explain(id: String) = dev.omalauncher.voice.live.readTaskExplanation(id, { access }) {
                reads++
                if (revoked) access = false
                trace.read(task = secret)
            }
            assertEquals("unknown_task", explain(""))
            access = false
            assertEquals("unknown_task", explain("one"))
            assertEquals(0, reads)
            access = true
            val snapshot = trace.read(task = secret)
            val summary = JSONObject(explain("one"))
            assertEquals("observed", summary.remove("status"))
            assertEquals("one", summary.remove("task_id"))
            assertEquals(snapshot.next?.name, summary.getString("next"))
            assertEquals(snapshot.last?.name, summary.getString("last"))
            assertFalse(summary.has("events"))
            assertEquals(snapshot.summary().toString(), summary.toString())
            revoked = true
            assertEquals("unknown_task", explain("one"))
            assertEquals(snapshot.rows, trace.read(task = secret).rows)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun traceRecordsDecisionReasonsCoverageBoundariesAndHidesAllPrivateData() = temp { dir ->
        val trace = TaskTrace(dir)
        val stream = "file:/private/user@example.invalid/mail.petr.json?token=SECRET"
        val ref = TraceRef(task = secret, attempt = secret, command = secret, stream = stream, source = TraceSource.Background)
        trace.mark(TraceKind.BatchStaged, ref)
        trace.mark(TraceKind.SourcePartial, ref, 1L, reason = TraceReason.SourceUnavailable)
        trace.mark(TraceKind.CoverageGap, ref, reason = TraceReason.CursorExpired)
        trace.mark(TraceKind.BatchCommitted, ref, 2L, reason = TraceReason.RecoveredBatch)
        trace.mark(TraceKind.Reserved, ref.copy(source = TraceSource.Voice))
        trace.mark(TraceKind.Released, ref.copy(source = TraceSource.Voice), reason = TraceReason.ReservationExpired)
        trace.mark(TraceKind.Unconfirmed, ref, reason = TraceReason.UnconfirmedOutcome)
        trace.mark(TraceKind.Reconciled, ref)
        trace.mark(TraceKind.SourceRevoked, ref, reason = TraceReason.SourceRevoked)

        val first = trace.read()
        val reopened = TaskTrace(dir).read()
        assertEquals(first.rows.size, reopened.rows.size)
        val exported = reopened.export()
        val json = exported.toString()
        assertFalse("SECRET" in json)
        assertFalse("user@example.invalid" in json)
        assertFalse("mail.petr.json" in json)
        assertFalse("SECRET" in dir.resolve("task-trace.json").readText())
        val coverage = exported.getJSONObject("coverage")
        assertEquals(1, coverage.getInt("streams"))
        assertEquals(1, coverage.getInt("checked"))
        assertEquals(1, coverage.getInt("partial"))
        assertEquals(1, coverage.getInt("revoked"))
        assertEquals(1, coverage.getInt("gaps"))
        val events = exported.getJSONArray("events")
        assertTrue((0 until events.length()).any { events.getJSONObject(it).optString("reason") == TraceReason.SourceRevoked.name })
        val streamIds = (0 until events.length()).map { events.getJSONObject(it).getInt("stream") }.toSet()
        assertTrue(streamIds.single() > 0)
    }

    private fun temp(block: (File) -> Unit) {
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }
}
