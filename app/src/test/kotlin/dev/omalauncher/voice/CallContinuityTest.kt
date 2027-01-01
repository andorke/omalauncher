package dev.omalauncher.voice

import dev.omalauncher.voice.live.*
import dev.omalauncher.assistant.AssistantState
import dev.omalauncher.assistant.AssistantTask
import dev.omalauncher.assistant.CompletionCriterion
import dev.omalauncher.assistant.CompletionCriterionKind
import dev.omalauncher.assistant.CompletionEvidence
import dev.omalauncher.assistant.CompletionEvidenceKind
import dev.omalauncher.assistant.DecisionStage
import dev.omalauncher.assistant.FollowAttempt
import dev.omalauncher.assistant.FollowAttemptStage
import dev.omalauncher.assistant.TaskSource
import dev.omalauncher.assistant.TaskSourceType
import dev.omalauncher.assistant.RunOrigin
import dev.omalauncher.assistant.TaskBlockReason
import dev.omalauncher.assistant.TaskDecision
import dev.omalauncher.assistant.TaskLifecycleOrigin
import dev.omalauncher.assistant.TaskResult
import dev.omalauncher.assistant.TaskRun
import dev.omalauncher.assistant.TaskRunStatus
import dev.omalauncher.assistant.TaskStatus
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

    @Test fun deliveryTracksPartsPerVersionAndMatchesUnambiguouslyWithoutDoublePlay() {
        val delivery = CallDelivery()
        val first = "task-first"
        val second = "task-second"
        delivery.accept(first, 0)
        delivery.accept(second, 0)
        val fact0 = requireNotNull(CallText.create("Открыты две задачи."))
        val fact1 = requireNotNull(CallText.create("Срок завтра."))
        assertNotNull(delivery.addPart(CallPart(first, 0, 0, CallPartKind.Fact, fact0, last = false), fact0))
        assertNull(delivery.addPart(CallPart(first, 0, 0, CallPartKind.Fact, fact0, last = false), fact0))
        assertNotNull(delivery.addPart(CallPart(second, 0, 0, CallPartKind.Fact, fact1, last = true), fact1))
        assertEquals(CallPlayback.Silent, delivery.snapshot().first { it.id == first }.playback)

        val snap = delivery.buildOwnerSnapshot(turn = 1L, runningIds = setOf(first, second))
        assertEquals(2, snap.newItems.length())
        assertTrue(snap.newItems.getJSONObject(0).getBoolean("remaining"))
        delivery.recordConversationItem(snap.newParts, "res-1")
        delivery.beginOwnerReply(turn = 1L, serial = 1, playbackGeneration = 1L, exposed = snap.exposedParts)
        val settledOwner = delivery.settlePlayback(
            serial = 1,
            turn = 1L,
            responseId = "r1",
            playbackGeneration = 1L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("item-1" to "Открыты две задачи."),
        )
        assertEquals(listOf(DeliveryKey(first, 0, 0)), settledOwner.confirmed.map { it.key })
        assertEquals(CallPlayback.Cut, delivery.snapshot().first { it.id == first }.playback)

        val snapAfter = delivery.buildOwnerSnapshot(turn = 2L, runningIds = setOf(first))
        assertEquals(0, snapAfter.newItems.length())
        assertEquals(listOf(DeliveryKey(second, 0, 0)), snapAfter.exposedParts.map { it.key })

        val doneFirst = delivery.complete(first, 0, CallOutcome(CallState.Finished, detail = "Открыты две задачи."))
        assertTrue(doneFirst.accepted)
        assertTrue(doneFirst.alreadyDelivered)
        assertNull(doneFirst.addedPart)
        assertEquals(CallPlayback.Played, delivery.snapshot().first { it.id == first }.playback)

        val plan = requireNotNull(delivery.selectProactiveReply(turn = 2L, serial = 2, playbackGeneration = 2L, runningIds = emptySet()))
        assertEquals(listOf(DeliveryKey(second, 0, 0)), plan.parts.map { it.key })
        assertEquals(0, plan.newItems.length())
        val settledSecond = delivery.settlePlayback(
            serial = 2,
            turn = 2L,
            responseId = "r2",
            playbackGeneration = 2L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("item-2" to "Срок завтра."),
        )
        assertEquals(1, settledSecond.confirmed.size)
        val doneSecond = delivery.complete(second, 0, CallOutcome(CallState.Finished, content = fact1, readAloud = false))
        assertTrue(doneSecond.alreadyDelivered)
        assertEquals(CallPlayback.Played, delivery.snapshot().first { it.id == second }.playback)
    }

    @Test fun deliveryRejectsDrainedPreambleParaphraseNegationAndAmbiguousDuplicates() {
        val delivery = CallDelivery()
        delivery.complete("a", 0, CallOutcome(CallState.Finished, "Две встречи."))
        delivery.complete("b", 0, CallOutcome(CallState.Finished, "Две встречи."))
        val plan1 = requireNotNull(delivery.selectProactiveReply(1L, 1, 1L, emptySet()))
        assertEquals(listOf("a"), plan1.parts.map { it.key.taskId })
        val drainedEmpty = delivery.settlePlayback(1, 1L, "r1", 1L, audioStarted = true, cut = false, completedItems = emptyList())
        assertTrue(drainedEmpty.confirmed.isEmpty())
        assertEquals(1, drainedEmpty.unconfirmed.size)
        assertEquals(CallPlayback.Silent, delivery.snapshot().first { it.id == "a" }.playback)

        val delivery2 = CallDelivery()
        delivery2.complete("x", 0, CallOutcome(CallState.Finished, "Две встречи."))
        delivery2.complete("y", 0, CallOutcome(CallState.Finished, "Заявка принята."))
        val batch = requireNotNull(delivery2.selectProactiveReply(1L, 1, 1L, emptySet()))
        assertEquals(listOf("x", "y"), batch.parts.map { it.key.taskId })
        val partial = delivery2.settlePlayback(1, 1L, "r1", 1L, audioStarted = true, cut = false, completedItems = listOf("i1" to "Две встречи. Пара слов о заявке."))
        assertEquals(listOf("x"), partial.confirmed.map { it.key.taskId })
        assertEquals(listOf("y"), partial.unconfirmed.map { it.key.taskId })
        assertEquals(CallPlayback.Played, delivery2.snapshot().first { it.id == "x" }.playback)
        assertEquals(CallPlayback.Silent, delivery2.snapshot().first { it.id == "y" }.playback)
        assertFalse(delivery2.hasProactiveReady())

        val delivery3 = CallDelivery()
        delivery3.complete("n1", 0, CallOutcome(CallState.Finished, "Две встречи."))
        delivery3.complete("n2", 0, CallOutcome(CallState.Finished, "Две встречи."))
        val snap = delivery3.buildOwnerSnapshot(1L, emptySet())
        delivery3.beginOwnerReply(1L, 1, 1L, snap.exposedParts)
        val negated = delivery3.settlePlayback(1, 1L, "r1", 1L, audioStarted = true, cut = false, completedItems = listOf("i1" to "Нет, две встречи."))
        assertTrue(negated.confirmed.isEmpty())

        delivery3.beginOwnerReply(2L, 2, 2L, snap.exposedParts)
        val singleForTwo = delivery3.settlePlayback(2, 2L, "r2", 2L, audioStarted = true, cut = false, completedItems = listOf("i2" to "Две встречи."))
        assertTrue(singleForTwo.confirmed.isEmpty())

        delivery3.beginOwnerReply(3L, 3, 3L, snap.exposedParts)
        val twoSpans = delivery3.settlePlayback(3, 3L, "r3", 3L, audioStarted = true, cut = false, completedItems = listOf("i3" to "По первому: две встречи. По второму: две встречи."))
        assertEquals(setOf("n1", "n2"), twoSpans.confirmed.map { it.key.taskId }.toSet())
    }

    @Test fun deliveryReviseAndEvictionDropOldPartsAndConversationLinks() {
        val delivery = CallDelivery()
        val oldFact = requireNotNull(CallText.create("Встреча во вторник."))
        val newFact = requireNotNull(CallText.create("Встреча в среду."))
        delivery.accept("t", 0)
        val p0 = requireNotNull(delivery.addPart(CallPart("t", 0, 0, CallPartKind.Fact, oldFact, last = false), oldFact))
        delivery.recordConversationItem(listOf(p0), "res-old")
        val deleted = delivery.revise("t", 1)
        assertEquals(listOf("res-old"), deleted)
        assertNull(delivery.addPart(CallPart("t", 0, 1, CallPartKind.Fact, oldFact, last = true), oldFact))
        assertFalse(delivery.complete("t", 0, CallOutcome(CallState.Finished, "Встреча во вторник.")).accepted)
        assertNotNull(delivery.addPart(CallPart("t", 1, 0, CallPartKind.Fact, newFact, last = true), newFact))
        assertEquals(1, delivery.facts("t", 1).size)

        val cap = CallDelivery()
        for (i in 0 until CallDelivery.MAX_STORED_RESULTS) {
            val text = requireNotNull(CallText.create("Результат номер $i."))
            val res = cap.complete("id-$i", 0, CallOutcome(CallState.Finished, content = text, readAloud = false))
            res.addedPart?.let { cap.recordConversationItem(listOf(it), "item-$i") }
        }
        val evict = cap.complete("id-extra", 0, CallOutcome(CallState.Finished, "Последний итог."))
        assertEquals("id-0", evict.evictedTaskId)
        assertEquals(listOf("item-0"), evict.deleteItemIds)
        assertNull(cap.outcome("id-0"))
        assertNull(cap.material("id-0", 0))
        assertTrue(cap.facts("id-0", 0).isEmpty())
    }

    @Test fun deliveryToolDeliveredPartIsNotRepeatedInOwnerSnapshotAndRetriedOnlyBeforeSound() {
        val delivery = CallDelivery()
        val id1 = "addressed"
        delivery.complete(id1, 0, CallOutcome(CallState.Finished, "Баланс 500 рублей."))
        delivery.markAddressed(id1, 0, turn = 1L, toolDelivered = true)
        val snap = delivery.buildOwnerSnapshot(turn = 1L, runningIds = emptySet())
        assertEquals(0, snap.newItems.length())
        delivery.beginOwnerReply(turn = 1L, serial = 1, playbackGeneration = 1L, exposed = snap.exposedParts)
        val silent1 = delivery.settlePlayback(1, 1L, "r1", 1L, audioStarted = false, cut = false, completedItems = emptyList())
        assertEquals(1, silent1.retried.size)
        assertTrue(delivery.hasProactiveReady())
        val retryPlan = requireNotNull(delivery.selectProactiveReply(1L, 2, 2L, emptySet()))
        assertTrue(retryPlan.retrying)
        val silent2 = delivery.settlePlayback(2, 1L, "r2", 2L, audioStarted = false, cut = false, completedItems = emptyList())
        assertTrue(silent2.retried.isEmpty())
        assertEquals(1, silent2.unconfirmed.size)
        assertFalse(delivery.hasProactiveReady())
    }

    @Test fun diagnosticsRecordVersionPartWaitReasonsReportIssuesAndFingerprintWithoutLeaks() = runBlocking {
        val root = kotlin.io.path.createTempDirectory("petr-diag-33").toFile()
        try {
            val apk = root.resolve("fake.apk").apply { writeBytes("apk-payload-v33".toByteArray()) }
            val digest = requireNotNull(CallDiagnostics.computeFingerprint(apk))
            assertTrue(digest.matches(Regex("[0-9a-f]{12}")))
            val trace = CallDiagnostics("call-33")
            trace.setFingerprint(digest)
            assertTrue(trace.record(10, "tool-args", 1, 1, 0, 0, false, false, CallSurface.Side))
            assertTrue(trace.record(20, "first-fact", 1, 1, 0, 0, false, false, CallSurface.Side, task = 1, value = 42, version = 2, part = 0))
            assertTrue(trace.record(30, "wait-speech", 1, 1, 0, 0, false, false, CallSurface.Side, task = 1, version = 2, part = 0))
            assertTrue(trace.record(40, "snapshot", 1, 2, 0, 0, false, false, CallSurface.Side, task = 1, value = 1, version = 2, part = 0))
            assertTrue(trace.record(50, "part-confirmed", 1, 2, 0, 120, false, false, CallSurface.Side, task = 1, version = 2, part = 0))
            assertTrue(trace.record(60, "reading-gap", 1, 3, 0, 0, false, false, CallSurface.Side, task = 1, value = 185, version = 2))
            for (issue in ReportIssue.values()) {
                assertTrue(CallDiagnostics.isAllowed("report-issue-" + issue.code))
                assertTrue(trace.record(70, "report-issue-" + issue.code, 1, 3, 0, 0, false, false, CallSurface.Side, task = 1, version = 2))
            }
            assertFalse(trace.record(80, "secret raw error /data/app", 1, 3, 0, 0, false, false, CallSurface.Side))
            val live = CallDiagnostics.snapshot(root, trace)
            assertEquals(digest, live.getJSONArray("calls").getJSONObject(0).getString("fingerprint"))
            trace.finish(root, "call-33", 99, 37, digest).join()

            val oldDir = root.resolve("call-diagnostics").apply { mkdirs() }
            val oldData = JSONObject().put("build", 41).put("sdk", 36).put("model", REALTIME_MODEL).put("dropped", 0)
                .put("events", org.json.JSONArray().put(
                    JSONObject().put("ms", 5).put("event", "start").put("turn", 0).put("reply", 0).put("step", 0)
                        .put("played_ms", 0).put("speaker", false).put("muted", false).put("surface", "Tide"),
                ))
            dev.omalauncher.upgrade.Versioned.writeFile(oldDir.resolve("old-call.json"), 1, oldData)

            val exportedNew = JSONObject(requireNotNull(CallDiagnostics.export(root, CallStamp("call-33", false, "x"), false)))
            assertEquals(digest, exportedNew.getString("fingerprint"))
            val events = exportedNew.getJSONArray("events")
            val factEvent = (0 until events.length()).map(events::getJSONObject).single { it.getString("event") == "first-fact" }
            assertEquals(2, factEvent.getInt("version"))
            assertEquals(0, factEvent.getInt("part"))
            assertFalse(exportedNew.toString().contains("fake.apk"))
            assertFalse(exportedNew.toString().contains("secret"))

            val exportedOld = JSONObject(requireNotNull(CallDiagnostics.export(root, CallStamp("old-call", false, "x"), false)))
            assertTrue(exportedOld.getBoolean("trace_available"))
            assertFalse(exportedOld.has("fingerprint"))
            assertFalse(exportedOld.getJSONArray("events").getJSONObject(0).has("version"))
            assertFalse(exportedOld.getJSONArray("events").getJSONObject(0).has("part"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun zeroPcmWithMatchingTranscriptNeverMarksPlayedBeforeAudioStarts() {
        val delivery = CallDelivery()
        delivery.complete("a", 0, CallOutcome(CallState.Finished, "Две встречи."))
        val plan1 = requireNotNull(delivery.selectProactiveReply(1L, 1, 1L, emptySet()))
        assertEquals(listOf("a"), plan1.parts.map { it.key.taskId })
        val silent1 = delivery.settlePlayback(
            serial = 1,
            turn = 1L,
            responseId = "r1",
            playbackGeneration = 1L,
            audioStarted = false,
            cut = false,
            completedItems = listOf("i1" to "Две встречи."),
        )
        assertTrue(silent1.confirmed.isEmpty())
        assertEquals(listOf("a"), silent1.retried.map { it.key.taskId })
        assertEquals(CallPlayback.Silent, delivery.snapshot().first { it.id == "a" }.playback)
        assertTrue(delivery.hasProactiveReady())

        val plan2 = requireNotNull(delivery.selectProactiveReply(1L, 2, 2L, emptySet()))
        assertTrue(plan2.retrying)
        val silent2 = delivery.settlePlayback(
            serial = 2,
            turn = 1L,
            responseId = "r2",
            playbackGeneration = 2L,
            audioStarted = false,
            cut = false,
            completedItems = listOf("i2" to "Две встречи."),
        )
        assertTrue(silent2.confirmed.isEmpty())
        assertTrue(silent2.retried.isEmpty())
        assertEquals(listOf("a"), silent2.unconfirmed.map { it.key.taskId })
        assertEquals(CallPlayback.Silent, delivery.snapshot().first { it.id == "a" }.playback)
        assertFalse(delivery.hasProactiveReady())

        val deliveryOwner = CallDelivery()
        deliveryOwner.complete("b", 0, CallOutcome(CallState.Finished, "Писем нет."))
        val snap = deliveryOwner.buildOwnerSnapshot(1L, emptySet())
        deliveryOwner.beginOwnerReply(1L, 1, 1L, snap.exposedParts)
        val silentOwner = deliveryOwner.settlePlayback(
            serial = 1,
            turn = 1L,
            responseId = "r3",
            playbackGeneration = 1L,
            audioStarted = false,
            cut = false,
            completedItems = listOf("i3" to "Писем нет."),
        )
        assertTrue(silentOwner.confirmed.isEmpty())
        assertEquals(CallPlayback.Silent, deliveryOwner.snapshot().first { it.id == "b" }.playback)

        deliveryOwner.beginOwnerReply(2L, 2, 2L, snap.exposedParts)
        val audibleOwner = deliveryOwner.settlePlayback(
            serial = 2,
            turn = 2L,
            responseId = "r4",
            playbackGeneration = 2L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i4" to "Писем нет."),
        )
        assertEquals(listOf("b"), audibleOwner.confirmed.map { it.key.taskId })
        assertEquals(CallPlayback.Played, deliveryOwner.snapshot().first { it.id == "b" }.playback)
    }

    @Test fun identicalFactsGroupWithoutFactorialSearchAndFailClosedOnAmbiguityAndBudget() {
        val delivery = CallDelivery()
        for (i in 0 until 12) {
            delivery.complete("dup-$i", 0, CallOutcome(CallState.Finished, "Две встречи."))
        }
        delivery.complete("unique", 0, CallOutcome(CallState.Finished, "Заявка принята."))
        val snap = delivery.buildOwnerSnapshot(1L, emptySet())
        delivery.beginOwnerReply(1L, 1, 1L, snap.exposedParts)
        val elevenRepeats = List(11) { "Две встречи." }.joinToString(" ") + " Заявка принята."
        val startMs = System.nanoTime() / 1_000_000L
        val settled = delivery.settlePlayback(
            serial = 1,
            turn = 1L,
            responseId = "r1",
            playbackGeneration = 1L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i1" to elevenRepeats),
        )
        val elapsedMs = System.nanoTime() / 1_000_000L - startMs
        assertTrue("Expected bounded search, took ${elapsedMs}ms", elapsedMs < 1_000L)
        assertEquals(listOf("unique"), settled.confirmed.map { it.key.taskId })
        for (i in 0 until 12) {
            assertEquals(CallPlayback.Silent, delivery.snapshot().first { it.id == "dup-$i" }.playback)
        }

        val snap2 = delivery.buildOwnerSnapshot(2L, emptySet())
        delivery.beginOwnerReply(2L, 2, 2L, snap2.exposedParts)
        val twelveRepeats = List(12) { "Две встречи." }.joinToString(" ")
        val settledAll = delivery.settlePlayback(
            serial = 2,
            turn = 2L,
            responseId = "r2",
            playbackGeneration = 2L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i2" to twelveRepeats),
        )
        assertEquals(12, settledAll.confirmed.size)
        for (i in 0 until 12) {
            assertEquals(CallPlayback.Played, delivery.snapshot().first { it.id == "dup-$i" }.playback)
        }

        var fakeClock = 0L
        val timeBounded = CallDelivery(
            nanoTime = { fakeClock += 2_000_000L; fakeClock },
            assignBudgetNs = 1_000_000L,
            maxAssignSteps = 100,
        )
        timeBounded.complete("p1", 0, CallOutcome(CallState.Finished, "Первое число."))
        timeBounded.complete("p2", 0, CallOutcome(CallState.Finished, "Второе число."))
        timeBounded.complete("p3", 0, CallOutcome(CallState.Finished, "Третье число."))
        val snapTime = timeBounded.buildOwnerSnapshot(1L, emptySet())
        timeBounded.beginOwnerReply(1L, 1, 1L, snapTime.exposedParts)
        val timedOut = timeBounded.settlePlayback(
            serial = 1,
            turn = 1L,
            responseId = "r3",
            playbackGeneration = 1L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i3" to "Один. Два. Три."),
            matcher = { _, spoken -> spoken.length <= 6 },
        )
        assertTrue(timedOut.confirmed.isEmpty())

        val stepBounded = CallDelivery(
            nanoTime = { 0L },
            assignBudgetNs = 5_000_000L,
            maxAssignSteps = 2,
        )
        stepBounded.complete("s1", 0, CallOutcome(CallState.Finished, "Первое число."))
        stepBounded.complete("s2", 0, CallOutcome(CallState.Finished, "Второе число."))
        stepBounded.complete("s3", 0, CallOutcome(CallState.Finished, "Третье число."))
        val snapStep = stepBounded.buildOwnerSnapshot(1L, emptySet())
        stepBounded.beginOwnerReply(1L, 1, 1L, snapStep.exposedParts)
        val stepLimited = stepBounded.settlePlayback(
            serial = 1,
            turn = 1L,
            responseId = "r4",
            playbackGeneration = 1L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i4" to "Один. Два. Три."),
            matcher = { _, spoken -> spoken.length <= 6 },
        )
        assertTrue(stepLimited.confirmed.isEmpty())
    }

    @Test fun trivialAndUnambiguousComponentsConfirmDespiteClockPauseWithoutWeakeningGuards() {
        var clock = 0L
        val delivery = CallDelivery(nanoTime = { clock += 50_000_000L; clock })
        delivery.complete("fast", 0, CallOutcome(CallState.Finished, "Две встречи."))
        delivery.complete("slow", 0, CallOutcome(CallState.Finished, "Писем нет."))
        val snap = delivery.buildOwnerSnapshot(1L, emptySet())
        delivery.beginOwnerReply(1L, 1, 1L, snap.exposedParts)
        val settled = delivery.settlePlayback(
            serial = 1,
            turn = 1L,
            responseId = "r1",
            playbackGeneration = 1L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i1" to "Две встречи."),
        )
        assertEquals(listOf("fast"), settled.confirmed.map { it.key.taskId })
        assertEquals(CallPlayback.Played, delivery.snapshot().first { it.id == "fast" }.playback)
        assertEquals(CallPlayback.Silent, delivery.snapshot().first { it.id == "slow" }.playback)
        assertEquals(0L, clock)

        val next = requireNotNull(delivery.selectProactiveReply(2L, 2, 2L, emptySet()))
        assertEquals(listOf("slow"), next.parts.map { it.key.taskId })
        val unconfirmed = delivery.settlePlayback(
            serial = 2,
            turn = 2L,
            responseId = "r2",
            playbackGeneration = 2L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i2" to "Другой ответ."),
        )
        assertTrue(unconfirmed.confirmed.isEmpty())
        assertEquals(CallPlayback.Silent, delivery.snapshot().first { it.id == "slow" }.playback)

        val chained = CallDelivery(nanoTime = { clock += 50_000_000L; clock })
        chained.complete("exact", 0, CallOutcome(CallState.Finished, "Две встречи."))
        chained.complete("other", 0, CallOutcome(CallState.Finished, "Писем нет."))
        val chainSnap = chained.buildOwnerSnapshot(1L, emptySet())
        chained.beginOwnerReply(1L, 1, 1L, chainSnap.exposedParts)
        val chainSettled = chained.settlePlayback(
            serial = 1,
            turn = 1L,
            responseId = "r3",
            playbackGeneration = 1L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i3" to "Две встречи. Писем нет."),
            matcher = { expected, spoken ->
                if (expected == "Две встречи.") spoken == "Две встречи."
                else spoken == "Две встречи." || spoken == "Писем нет."
            },
        )
        assertEquals(setOf("exact", "other"), chainSettled.confirmed.map { it.key.taskId }.toSet())
        assertEquals(0L, clock)

        val conflict = CallDelivery(nanoTime = { clock += 50_000_000L; clock })
        conflict.complete("c1", 0, CallOutcome(CallState.Finished, "По первому: две встречи."))
        conflict.complete("c2", 0, CallOutcome(CallState.Finished, "две встречи."))
        val conflictSnap = conflict.buildOwnerSnapshot(1L, emptySet())
        conflict.beginOwnerReply(1L, 1, 1L, conflictSnap.exposedParts)
        val conflictSettled = conflict.settlePlayback(
            serial = 1,
            turn = 1L,
            responseId = "r4",
            playbackGeneration = 1L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i4" to "По первому: две встречи."),
            matcher = { expected, spoken -> spoken == expected },
        )
        assertTrue(conflictSettled.confirmed.isEmpty())
        assertEquals(CallPlayback.Silent, conflict.snapshot().first { it.id == "c1" }.playback)
        assertEquals(CallPlayback.Silent, conflict.snapshot().first { it.id == "c2" }.playback)
        assertEquals(0L, clock)

        val branching = CallDelivery(nanoTime = { clock += 50_000_000L; clock })
        branching.complete("b1", 0, CallOutcome(CallState.Finished, "Первое."))
        branching.complete("b2", 0, CallOutcome(CallState.Finished, "Второе."))
        val branchSnap = branching.buildOwnerSnapshot(1L, emptySet())
        branching.beginOwnerReply(1L, 1, 1L, branchSnap.exposedParts)
        val branchSettled = branching.settlePlayback(
            serial = 1,
            turn = 1L,
            responseId = "r5",
            playbackGeneration = 1L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i5" to "Один. Два. Три."),
            matcher = { expected, spoken ->
                if (expected == "Первое.") spoken == "Один." || spoken == "Два."
                else spoken == "Два." || spoken == "Три."
            },
        )
        assertTrue(branchSettled.confirmed.isEmpty())
        assertTrue(clock > 0L)
    }

    @Test fun revisingOrCancellingOneTaskClearsSharedSnapshotForSiblingAndRevokesTaskOutputs() {
        val delivery = CallDelivery()
        val factA = requireNotNull(CallText.create("Встреча во вторник."))
        val factB = requireNotNull(CallText.create("Писем нет."))
        delivery.accept("a", 0)
        delivery.accept("b", 0)
        assertNotNull(delivery.addPart(CallPart("a", 0, 0, CallPartKind.Fact, factA, last = false), factA))
        assertNotNull(delivery.addPart(CallPart("b", 0, 0, CallPartKind.Fact, factB, last = true), factB))
        val snap1 = delivery.buildOwnerSnapshot(1L, setOf("a", "b"))
        assertEquals(2, snap1.newItems.length())
        delivery.recordConversationItem(snap1.newParts, "res-shared")
        delivery.recordTaskOutputItem("a", 0, "fn-a-status")
        delivery.recordTaskOutputItem("b", 0, "fn-b-status")
        assertEquals(0, delivery.buildOwnerSnapshot(2L, setOf("a", "b")).newItems.length())

        val revisedDeletes = delivery.revise("a", 1)
        assertEquals(setOf("res-shared", "fn-a-status"), revisedDeletes.toSet())

        val snapAfterRevise = delivery.buildOwnerSnapshot(2L, setOf("b"))
        assertEquals(1, snapAfterRevise.newItems.length())
        assertEquals(listOf("b"), snapAfterRevise.newParts.map { it.key.taskId })

        val proactive = requireNotNull(delivery.selectProactiveReply(2L, 1, 1L, emptySet()))
        assertEquals(listOf("b"), proactive.parts.map { it.key.taskId })
        assertEquals(1, proactive.newItems.length())
        delivery.recordConversationItem(proactive.newParts, "res-b-new")

        val lockDeletes = delivery.revokeConversationItems()
        assertEquals(setOf("res-b-new", "fn-b-status"), lockDeletes.toSet())

        val delivery2 = CallDelivery()
        val factC = requireNotNull(CallText.create("Задача отменена."))
        val factD = requireNotNull(CallText.create("Вторая готова."))
        delivery2.accept("c", 0)
        delivery2.accept("d", 0)
        assertNotNull(delivery2.addPart(CallPart("c", 0, 0, CallPartKind.Fact, factC, last = false), factC))
        assertNotNull(delivery2.addPart(CallPart("d", 0, 0, CallPartKind.Fact, factD, last = true), factD))
        val snapCD = delivery2.buildOwnerSnapshot(1L, setOf("c", "d"))
        delivery2.recordConversationItem(snapCD.newParts, "res-cd")
        delivery2.recordTaskOutputItem("c", 0, "fn-c-local")
        delivery2.remapConversationItem("fn-c-local", "fn-c-server")

        val cancelDeletes = delivery2.cancelStored("c")
        assertEquals(setOf("res-cd", "fn-c-server"), cancelDeletes.toSet())
        val snapD = delivery2.buildOwnerSnapshot(2L, setOf("d"))
        assertEquals(1, snapD.newItems.length())
        assertEquals(listOf("d"), snapD.newParts.map { it.key.taskId })
        delivery2.recordConversationItem(snapD.newParts, "res-d-2")
        delivery2.onConversationItemRemoved("res-d-2")
        assertEquals(1, delivery2.buildOwnerSnapshot(3L, setOf("d")).newItems.length())
    }

    @Test fun activePriorTasksFilterBeforeLimitAndExcludeCompletedAnswersAcrossBoundaries() {
        val activeOldId = "11111111-1111-4111-8111-111111111111"
        val doneIds = (1..4).map { "22222222-2222-4222-8222-22222222222$it" }
        val partialFailedId = "33333333-3333-4333-8333-333333333333"
        val missingDetailId = "44444444-4444-4444-8444-444444444444"
        val tab = AgentTab("agy", "AGY", "acp", "/root")
        val otherTab = AgentTab("codex", "Codex", "rpc", "/root")

        fun task(
            tid: String,
            goal: String,
            status: TaskStatus,
            summary: String? = null,
            blockReason: TaskBlockReason = TaskBlockReason.NONE,
            blockDetail: String? = null,
            partial: Boolean = false,
        ) = AssistantTask(
            taskId = tid,
            origin = TaskLifecycleOrigin.EXPLICIT_REQUEST,
            basisHash = "b-$tid",
            sourceRefs = emptyList(),
            title = goal.take(64),
            goal = goal,
            criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, goal),
            nextStep = goal,
            status = status,
            blockReason = blockReason,
            blockDetail = blockDetail,
            targetAgentBin = "agy",
            result = summary?.let { TaskResult(1L, it, producedAtMs = 2000L, partial = partial) },
            createdAtMs = 1000L,
            updatedAtMs = 2000L,
        )

        fun run(
            tid: String,
            status: TaskRunStatus,
            decisions: List<TaskDecision> = emptyList(),
        ) = TaskRun(
            runId = "voice-$tid",
            taskId = tid,
            origin = RunOrigin.USER_MANUAL,
            taskRevision = 1L,
            conditionRevision = 1L,
            permissionRevision = 1L,
            ownerGeneration = 1L,
            agentBin = "agy",
            status = status,
            startedAtMs = 1000L,
            decisions = decisions,
        )

        val tasksMap = linkedMapOf<String, AssistantTask>()
        val runsList = mutableListOf<TaskRun>()

        tasksMap[activeOldId] = task(activeOldId, "Долгое сравнение расписаний", TaskStatus.Waiting)
        runsList += run(activeOldId, TaskRunStatus.RUNNING)
        tab.transcript.add(VoiceSession.Entry("note", "00:10\nСравниваю расписания", call = CallStamp("c-old", true, "", listOf(CallTaskRef(activeOldId)))))

        tasksMap[partialFailedId] = task(
            partialFailedId,
            "Проверить три филиала",
            TaskStatus.Blocked,
            summary = "Проверил два филиала.",
            blockDetail = "Третий сайт недоступен.",
            partial = true,
        )
        runsList += run(partialFailedId, TaskRunStatus.FAILED)
        tab.transcript.add(VoiceSession.Entry("note", "00:11\nДва филиала", call = CallStamp("c-pf", false, "", listOf(CallTaskRef(partialFailedId, "failed")))))

        tasksMap[missingDetailId] = task(missingDetailId, "Тихая проверка", TaskStatus.Completed, summary = null)
        runsList += run(missingDetailId, TaskRunStatus.SUCCEEDED)
        tab.transcript.add(VoiceSession.Entry("note", "00:12\nПроверил", call = CallStamp("c-md", false, "", listOf(CallTaskRef(missingDetailId, "finished")))))

        for ((idx, tid) in doneIds.withIndex()) {
            tasksMap[tid] = task(tid, "Часы работы клуба $idx", TaskStatus.Completed, summary = "Вчера до восьми $idx.")
            runsList += run(
                tid,
                TaskRunStatus.SUCCEEDED,
                decisions = listOf(
                    TaskDecision("k1", "Пункт 1", "Оставить", DecisionStage.Verified),
                    TaskDecision("k2", "Пункт 2", "Удалить", DecisionStage.Queued),
                ),
            )
            tab.transcript.add(VoiceSession.Entry("note", "00:1$idx\nКлуб $idx до восьми.", call = CallStamp("c-$idx", false, "", listOf(CallTaskRef(tid, "finished", CallPlayback.Played)))))
            tab.chat.recordCall("call-$idx", "Итог звонка $idx", false)
        }

        val state = AssistantState(tasks = tasksMap, runs = runsList, ownerGeneration = 1L)
        val liveWork = CallWork(id = activeOldId, task = "Долгое сравнение расписаний", valid = { true }, question = {}, complete = {})
        val history = CallHistory(state, tab) { if (it == activeOldId) liveWork else null }

        val activeRefs = history.activeReferences(limit = 3)
        assertEquals(1, activeRefs.length())
        val activeRef = activeRefs.getJSONObject(0)
        assertEquals(activeOldId, activeRef.getString("task_id"))
        assertEquals("prior_call", activeRef.getString("source"))
        assertEquals("starting", activeRef.getString("status"))
        assertFalse(activeRef.has("finding"))
        assertFalse(activeRef.has("decisions"))

        val excluded = history.activeReferences(limit = 3, exclude = setOf(activeOldId))
        assertEquals(0, excluded.length())

        val executorContext = callTaskContext(tab, activeRefs)
        assertTrue(executorContext.contains("active_tasks"))
        assertTrue(executorContext.contains(activeOldId))
        assertFalse(executorContext.contains("prior_tasks"))
        assertFalse(executorContext.contains("Вчера до восьми"))

        val explicitPage = history.page(query = "клуба 2")
        assertEquals("available", explicitPage.getString("status"))
        val doneRow = explicitPage.getJSONArray("tasks").getJSONObject(0)
        assertEquals(doneIds[2], doneRow.getString("task_id"))
        assertEquals("Вчера до восьми 2.", doneRow.getString("finding"))
        assertEquals(2, doneRow.getInt("decisions"))
        assertEquals(1, doneRow.getInt("verified"))
        assertEquals(1, doneRow.getInt("queued"))

        val activeStatusLive = requireNotNull(history.status(activeOldId))
        assertEquals("starting", activeStatusLive.getString("status"))
        assertFalse(activeStatusLive.getBoolean("has_step_detail"))
        assertEquals(0, activeStatusLive.getInt("observed_steps"))
        assertTrue(activeStatusLive.getBoolean("remaining"))

        val activeStatusDetached = requireNotNull(CallHistory(state, tab) { null }.status(activeOldId))
        assertEquals("running", activeStatusDetached.getString("status"))
        assertFalse(activeStatusDetached.getBoolean("has_step_detail"))
        assertTrue(activeStatusDetached.getBoolean("remaining"))

        val failedPartial = requireNotNull(history.status(partialFailedId))
        assertEquals("failed", failedPartial.getString("status"))
        assertTrue(failedPartial.getBoolean("partial"))
        assertEquals("Проверил два филиала.", failedPartial.getString("achieved"))
        assertEquals("Третий сайт недоступен.", failedPartial.getString("blocker"))

        val missingDetail = requireNotNull(history.status(missingDetailId))
        assertEquals("unconfirmed", missingDetail.getString("status"))
        assertEquals("details_unavailable", missingDetail.getString("reason"))

        assertEquals(0, CallHistory(state, otherTab) { null }.activeReferences().length())
        assertNull(CallHistory(state, otherTab) { null }.status(activeOldId))
        assertEquals(0, CallHistory(state.copy(ownerGeneration = 2L), tab) { null }.activeReferences().length())
        assertNull(CallHistory(state.copy(ownerGeneration = 2L), tab) { null }.status(activeOldId))

        val reviewId = followSuggestionTaskId("prompt-1")
        val source = TaskSource("check-1", TaskSourceType.FILE, true, 1, "events.petr.json", "Events")
        val checked = task("checked", "Сверить запись", TaskStatus.Completed).copy(
            targetChat = tab.followKey,
            result = TaskResult(
                2, "Запись подтверждена", producedAtMs = 2000L,
                completionEvidence = CompletionEvidence(CompletionEvidenceKind.OBSERVATION_VERIFIED, "receipt", verifiedAtMs = 2000L),
            ),
        )
        val attempt = FollowAttempt(
            "check", "prompt-1", tab.followKey, tab.bin, "Check", checked.taskId, source.sourceId,
            FollowAttemptStage.Confirmed, 1L, 1000L, 2000L, reviewedRevision = 2L,
        )
        tab.transcript.add(VoiceSession.Entry("note", "Сверил", call = CallStamp("check", false, "", listOf(CallTaskRef(reviewId)))))
        val reviewed = state.copy(
            tasks = state.tasks + (checked.taskId to checked),
            sources = mapOf(source.sourceId to source),
            followThrough = state.followThrough.copy(attempts = mapOf(attempt.key to attempt)),
        )
        fun reviewStatus(snapshot: AssistantState) = CallHistory(snapshot, tab) { null }.status(reviewId)
        assertTrue(requireNotNull(reviewStatus(reviewed)).toString().contains("Запись подтверждена"))
        assertNull(reviewStatus(reviewed.copy(ownerGeneration = 2)))
        assertNull(reviewStatus(reviewed.copy(sources = mapOf(source.sourceId to source.copy(enabled = false)))))
        assertNull(reviewStatus(reviewed.copy(tasks = mapOf(checked.taskId to checked.copy(targetChat = otherTab.followKey)))))
        assertNull(reviewStatus(reviewed.copy(tasks = mapOf(checked.taskId to checked.copy(result = checked.result!!.copy(resultRevision = 3))))))

        val currentRef = activeCallTaskRef(
            id = "cur-1",
            version = 1,
            topic = "Сверить расписание\npassword=secret",
            status = "running",
            updateQueued = true,
            waitingForOwner = false,
        )
        assertEquals("cur-1", currentRef.getString("task_id"))
        assertEquals(1, currentRef.getInt("version"))
        assertEquals("current_call", currentRef.getString("source"))
        assertTrue(currentRef.getBoolean("update_queued"))
        assertFalse(currentRef.toString().contains("secret"))
    }

    @Test fun statusOnRunningTaskNeverLosesSubsequentFactOrFinalOutcome() {
        val delivery = CallDelivery()
        val runningId = "running-no-facts"
        delivery.accept(runningId, 0)
        delivery.markAddressed(runningId, 0, turn = 1L, toolDelivered = true)

        val completed = delivery.complete(runningId, 0, CallOutcome(CallState.Finished, "Сегодня до десяти."))
        assertTrue(completed.accepted)
        val snap = delivery.buildOwnerSnapshot(turn = 1L, runningIds = emptySet())
        assertEquals(1, snap.newItems.length())
        delivery.recordConversationItem(snap.newParts, "snap-1")
        delivery.beginOwnerReply(turn = 1L, serial = 1, playbackGeneration = 1L, exposed = snap.exposedParts)
        val settled = delivery.settlePlayback(
            serial = 1,
            turn = 1L,
            responseId = "r-status",
            playbackGeneration = 1L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i1" to "Ещё проверяю расписание."),
        )
        assertTrue(settled.confirmed.isEmpty())
        assertTrue(settled.unconfirmed.isEmpty())
        assertTrue(delivery.hasProactiveReady())
        val plan = requireNotNull(delivery.selectProactiveReply(turn = 1L, serial = 2, playbackGeneration = 2L, runningIds = emptySet()))
        assertEquals(listOf(runningId), plan.parts.map { it.key.taskId })

        val partialId = "running-with-fact"
        delivery.accept(partialId, 0)
        val fact0 = requireNotNull(CallText.create("Первый филиал до десяти."))
        assertNotNull(delivery.addPart(CallPart(partialId, 0, 0, CallPartKind.Fact, fact0, last = false), fact0))
        delivery.markAddressed(partialId, 0, turn = 2L, toolDelivered = true)
        val snap2 = delivery.buildOwnerSnapshot(turn = 2L, runningIds = setOf(partialId))
        assertEquals(0, snap2.newItems.length())
        assertEquals(1, snap2.exposedParts.size)
        delivery.beginOwnerReply(turn = 2L, serial = 3, playbackGeneration = 3L, exposed = snap2.exposedParts)
        val notSpoken = delivery.settlePlayback(
            serial = 3,
            turn = 2L,
            responseId = "r-status-2",
            playbackGeneration = 3L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i2" to "Работа ещё идёт."),
        )
        assertTrue(notSpoken.confirmed.isEmpty())
        assertTrue(notSpoken.unconfirmed.isEmpty())
        assertTrue(delivery.hasProactiveReady())

        val fact1 = requireNotNull(CallText.create("Второй филиал до девяти."))
        assertNotNull(delivery.addPart(CallPart(partialId, 0, 1, CallPartKind.Fact, fact1, last = true), fact0.followedBy(fact1)))
        val snap3 = delivery.buildOwnerSnapshot(turn = 3L, runningIds = emptySet())
        assertEquals(2, snap3.exposedParts.size)
        delivery.beginOwnerReply(turn = 3L, serial = 4, playbackGeneration = 4L, exposed = snap3.exposedParts)
        val spokenFirst = delivery.settlePlayback(
            serial = 4,
            turn = 3L,
            responseId = "r-status-3",
            playbackGeneration = 4L,
            audioStarted = true,
            cut = false,
            completedItems = listOf("i3" to "Первый филиал до десяти."),
        )
        assertEquals(listOf(DeliveryKey(partialId, 0, 0)), spokenFirst.confirmed.map { it.key })
        val nextProactive = requireNotNull(delivery.selectProactiveReply(turn = 3L, serial = 5, playbackGeneration = 5L, runningIds = emptySet()))
        assertEquals(listOf(DeliveryKey(partialId, 0, 1)), nextProactive.parts.map { it.key })
    }
}
