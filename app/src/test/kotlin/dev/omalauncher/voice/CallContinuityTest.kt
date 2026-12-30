package dev.omalauncher.voice

import dev.omalauncher.voice.live.*
import dev.omalauncher.assistant.TaskTrace
import dev.omalauncher.assistant.TraceRef
import dev.omalauncher.assistant.TraceKind
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CallContinuityTest {
    private val id = "6082293e-309c-4bef-aebc-bfcd90593f74"
    private fun work(name: String) = CallWork(task = name, valid = { true }, question = {}, complete = {})

    @Test fun lateCompletionIsDistinctFromMissingPlaybackDuringTheCall() {
        val delivery = CallDelivery()
        delivery.accept(id)
        delivery.result(id, CallState.Finished, afterCall = true)
        assertFalse(delivery.played(id, true, false))
        val receipt = CallStamp(id, false, "ignored", delivery.snapshot())
        assertEquals(CallPlayback.AfterCall, CallStamp.decode(receipt.encode())!!.tasks.single().playback)
    }

    @Test fun snapshotLinksLateWorkAndKeepsUnrelatedTasksWithoutPrivateFields() = runBlocking {
        val root = kotlin.io.path.createTempDirectory("petr-snapshot").toFile()
        try {
            val empty = CallDiagnostics.snapshot(root)
            assertEquals(0, empty.getJSONArray("calls").length())
            assertEquals(0, empty.getJSONObject("task_diagnostics").getJSONArray("events").length())
            val trace = TaskTrace.open(root)
            val call = TraceRef(call = id, task = "private-task", run = "private-run")
            trace.mark(TraceKind.Sent, call)
            CallDiagnostics().apply {
                record(33, "end", 1, 0, 0, 0, false, false, CallSurface.Side)
                finish(root, id, 42, 37).join()
            }
            CallDiagnostics().finish(root, "other-call", 43, 37).join()
            root.resolve("call-diagnostics/bad.json").writeText("private error")
            trace.mark(TraceKind.Verified, call.copy(call = null))
            trace.mark(TraceKind.Saved, TraceRef(task = "private-other"))
            val snapshot = CallDiagnostics.snapshot(root)
            val calls = snapshot.getJSONArray("calls")
            assertEquals(2, calls.length())
            assertEquals(1, snapshot.getInt("unavailable_calls"))
            val number = (0 until calls.length()).map { calls.getJSONObject(it) }.single { it.getInt("build") == 42 }.getInt("call")
            val tasks = snapshot.getJSONObject("task_diagnostics").getJSONArray("events")
            assertEquals(3, tasks.length())
            assertEquals(number, tasks.getJSONObject(0).getInt("call"))
            assertEquals(tasks.getJSONObject(0).getInt("task"), tasks.getJSONObject(1).getInt("task"))
            assertEquals("Verified", tasks.getJSONObject(1).getString("event"))
            assertFalse(tasks.getJSONObject(2).has("call"))
            val active = CallDiagnostics("active-call")
            active.record(42, "connected", 1, 0, 0, 0, false, false, CallSurface.Side)
            val live = CallDiagnostics.snapshot(root, active)
            assertFalse(live.toString().contains("active-call"))
            val current = live.getJSONArray("calls").getJSONObject(0)
            assertTrue(current.getBoolean("active"))
            assertEquals("connected", current.getJSONArray("events").getJSONObject(0).getString("event"))
            assertFalse(snapshot.getBoolean("journal_included"))
            for (secret in listOf(id, "private", "other-call", "journal_available", "playback", "transcript")) {
                assertFalse(snapshot.toString().contains(secret))
            }
        } finally {
            root.deleteRecursively()
        }
        Unit
    }

    @Test fun exportOnlyContainsAllowedEventsAndExplicitlySelectedExcerpts() = runBlocking {
        val root = kotlin.io.path.createTempDirectory("petr-debug").toFile()
        try {
            val trace = CallDiagnostics()
            val stamp = CallStamp(id, false, "private fallback", listOf(CallTaskRef(id, "finished", CallPlayback.Cut)),
                listOf(CallLine("owner", "private sentence"), CallLine("petr", "https://example.org")))
            assertNull(CallDiagnostics.export(root, null, false))
            fun event(i: Int, cause: String) = trace.record(
                i.toLong(), cause, 1, 2, 0, 130, true, false, CallSurface.Side,
            )
            repeat(CallDiagnostics.LIMIT + 3) { event(it, "vad-start") }
            event(600, "private failure detail")
            event(700, "cancel-speech")
            val saving = trace.finish(root, id, 42, 37)
            event(701, "mute")
            saving.join()
            val json = requireNotNull(CallDiagnostics.export(root, stamp, false))
            assertFalse(json.contains("private"))
            assertFalse(json.contains(id))
            val report = JSONObject(json)
            assertFalse(report.has("journal"))
            assertEquals(4, report.getInt("dropped"))
            val events = report.getJSONArray("events")
            assertEquals(CallDiagnostics.LIMIT, events.length())
            assertEquals("cancel-speech", events.getJSONObject(events.length() - 1).getString("event"))
            assertEquals("Cut", report.getJSONArray("tasks").getJSONObject(0).getString("playback"))
            val shared = requireNotNull(CallDiagnostics.export(root, stamp, true))
            assertTrue(shared.contains("private sentence"))
            assertFalse(shared.contains("example.org"))
            assertFalse(requireNotNull(CallDiagnostics.export(root, null, true)).contains("private sentence"))
            val old = JSONObject(requireNotNull(CallDiagnostics.export(root, stamp.copy(id = "older"), false)))
            assertFalse(old.getBoolean("trace_available"))
            repeat(9) { i ->
                val failed = CallDiagnostics()
                failed.record(50, "transport-error", 0, 0, 0, 0, false, false, CallSurface.Tide)
                failed.finish(root, "later-$i", 42, 37).join()
            }
            assertEquals(8, root.resolve("call-diagnostics").listFiles()?.size)
            assertTrue(requireNotNull(CallDiagnostics.export(root, null, false)).contains("transport-error"))
            assertFalse(JSONObject(requireNotNull(CallDiagnostics.export(root, stamp, false))).getBoolean("trace_available"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun aRecapKeepsOnlyItsOwnSafeExcerptsInConversationOrder() {
        val log = CallJournal()
        log.reserve("u")
        log.reserve("p")
        log.spoken("p", "Посмотрю.")
        log.owner("u", "Как там поезд?")
        log.owner("u", "Повтор")
        log.action("key", "password=example")
        log.ended()
        log.ended()
        log.action("result", "Поезд в семь.")
        log.action("result", "Поезд в семь.")
        val stamp = CallStamp("a", false, "unknown", journal = log.snapshot())
        val entry = readEntry(VoiceSession.Entry("note", "00:12\nПоезд в семь.", call = stamp).persisted())
        assertEquals(stamp, entry.call)
        assertFalse(entry.text.contains("Как там"))
        assertEquals(listOf("Как там поезд?", "Посмотрю.", "", "Поезд в семь."), stamp.journal.map { it.text })
        assertEquals(listOf("owner", "petr", "end", "action"), stamp.journal.map { it.kind })
        assertTrue(CallStamp.decode("""{"v":2,"data":{"id":"b"}}""")!!.journal.isEmpty())
        repeat(110) { log.action(it.toString(), "Шаг $it") }
        assertTrue(log.snapshot().size <= 40)
        assertEquals(1, log.snapshot().count { it.kind == "end" })
    }

    @Test fun previousReceiptsRemainReadableAndDoNotGrantAccessByGuess() {
        val old = """{"v":1,"data":{"id":"a","pending":true,"interrupted":"lost"}}"""
        assertEquals(emptyList<CallTaskRef>(), CallStamp.decode(old)?.tasks)
        val stamp = CallStamp("a", true, "lost", listOf(CallTaskRef(id, "submitted", CallPlayback.Cut)))
        assertEquals(stamp, CallStamp.decode(stamp.encode()))
        val entry = readEntry(VoiceSession.Entry("note", "00:12\nwaiting", call = stamp).persisted())
        assertFalse(requireNotNull(entry.call).pending)
        assertEquals(stamp.tasks, entry.call?.tasks)
        val other = stamp.copy(tasks = listOf(CallTaskRef("bad")))
        assertTrue(CallStamp.decode(other.encode())!!.tasks.isEmpty())
        assertEquals("tasks", parseCallAction("a", "memory_read", JSONObject().put("scope", "tasks"))?.value)
        assertNull(parseCallAction("a", "memory_read", JSONObject().put("scope", "tasks").put("message_id", "x")))
    }

    @Test fun onlyCompletedPlaybackCountsAndSilentRetriesAreBounded() {
        val ledger = CallDelivery()
        ledger.accept(id)
        ledger.result(id, CallState.Submitted)
        assertTrue(ledger.played(id, heard = false, cut = false))
        assertFalse(ledger.played(id, heard = false, cut = false))
        assertEquals(CallPlayback.Silent, ledger.snapshot().single().playback)
        assertFalse(ledger.played(id, heard = true, cut = true))
        assertEquals(CallPlayback.Cut, ledger.snapshot().single().playback)
        assertFalse(ledger.played(id, heard = true, cut = false))
        assertEquals(CallTaskRef(id, "submitted", CallPlayback.Played), ledger.snapshot().single())
        assertFalse(ledger.played(id, heard = false, cut = true))
        assertEquals(CallPlayback.Played, ledger.snapshot().single().playback)
    }

    @Test fun queueExpiryReleasesPositionWithoutDispatchOrRetry() = runBlocking {
        val slots = CallSlots()
        val gate = CompletableDeferred<Unit>()
        val busy = List(2) { launch(start = CoroutineStart.UNDISPATCHED) { slots.execute(work("busy")) { gate.await() } } }
        val expired = work("expired")
        val result = withTimeoutOrNull(80) {
            slots.execute(expired) { fail("Expired request started while both workers were busy") }
        }
        assertNull(result)
        assertFalse(expired.queued)
        gate.complete(Unit)
        busy.joinAll()
        var starts = 0
        slots.execute(work("fresh")) { starts++ }
        assertEquals(1, starts)
    }

    @Test fun queueAdmitsTwoSkipsCancelledAndTakesLatestRevisionAfterHangup() = runBlocking {
        val slots = CallSlots()
        val gate = CompletableDeferred<Unit>()
        val entered = mutableListOf<String>()
        val jobs = List(5) { work("task$it") }
        val running = jobs.map { task ->
            launch(start = CoroutineStart.UNDISPATCHED) {
                slots.execute(task) { entered += task.goal; gate.await() }
            }
        }
        assertEquals(listOf("task0", "task1"), entered)
        assertEquals("queued", JSONObject(jobs[2].control("status")).getString("status"))
        jobs[2].control("cancel")
        assertEquals("updated", jobs[3].control("update", "revised"))
        assertTrue(jobs[3].detach {})
        gate.complete(Unit)
        running.joinAll()
        assertEquals(listOf("task0", "task1", "revised", "task4"), entered)
        assertFalse(jobs[3].queued)
    }
}
