package dev.omalauncher.assistant

import dev.omalauncher.voice.VoiceSession
import dev.omalauncher.voice.live.CallLine
import dev.omalauncher.voice.live.CallPlayback
import dev.omalauncher.voice.live.CallStamp
import dev.omalauncher.voice.live.CallTaskRef
import dev.omalauncher.voice.live.persisted
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PetrFollowUpTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = Instant.parse("2026-12-30T10:00:00Z").toEpochMilli()
    private val zone = ZoneId.of("UTC")
    private fun context(chat: String = "chat", played: CallPlayback = CallPlayback.AfterCall) = FollowContext(chat, "agy",
        listOf(VoiceSession.Entry("note", "Receipt", call = CallStamp("a", false, "", listOf(CallTaskRef("job", playback = played))))), false)
    private fun task(status: TaskStatus = TaskStatus.Blocked) = AssistantTask(
        taskId = "job", origin = TaskLifecycleOrigin.EXPLICIT_REQUEST, basisHash = "goal1", sourceRefs = emptyList(),
        title = "Ticket", goal = "Check my ticket", nextStep = "Check the outcome", status = status, targetAgentBin = "agy",
        criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "proof"), createdAtMs = now, updatedAtMs = now,
    )
    private fun withTask(task: AssistantTask) = AssistantState(tasks = mapOf("job" to task))
    private fun coordinator(model: DiscoveryModelClient, read: ChatTranscriptProvider = ChatTranscriptProvider { emptyList() }): TaskCoordinator {
        val store = AssistantTaskStore(folder.root)
        val index = SourceIndexStore(folder.root)
        val artifacts = TaskArtifactStore(folder.root)
        val reader = TaskSourceReader(index, read) { _, _ -> Result.success("Prepare a draft") }
        val runner = TaskRunner(artifacts, TaskExecutionTransport { _, _, _, _ -> error("no job expected") })
        return TaskCoordinator(store, index, artifacts, reader, TaskDiscovery(model), runner, sandboxBaseDir = folder.root,
            clock = { now }, zoneIdProvider = { zone }, ownsConversation = { it == "chat" })
    }

    @Test fun aChatBridgeWriteIsVisibleToVoiceAndOneTimeTasksRemainSeparate() {
        val c = coordinator(DiscoveryModelClient { error("unexpected") })
        fun chat(id: String, raw: String) = JSONObject(c.tasksBridge.handle(listOf("preferences", id, raw)).text.substringAfter('\n'))
        assertEquals("denied", chat("another", """{"operation":"read"}""").getString("status"))
        assertEquals("applied", chat("chat", """{"operation":"set","enabled":false,"version":0}""").getString("status"))
        val voice = JSONObject(c.preferences(JSONObject("""{"operation":"read"}"""), "second") { true })
        assertFalse(voice.getJSONObject("all").getBoolean("enabled"))
        assertEquals("applied", JSONObject(c.preferences(JSONObject("""{"operation":"undo","version":1}"""), "second") { true }).getString("status"))
        assertTrue(chat("chat", """{"operation":"read"}""").getJSONObject("all").getBoolean("enabled"))
        assertEquals("invalid", chat("chat", """{"operation":"set","version":2,"task":"Remind once"}""").getString("status"))
        assertEquals(2L, c.store.snapshot().followThrough.version)
        assertTrue(c.store.snapshot().tasks.isEmpty())
    }

    @Test fun failedWorkCanOnlyBeCheckedOnceAndStaleAnswersHaveNoEffect() {
        val ctx = context()
        val state = withTask(task())
        val (offered, hint) = state.offer(ctx, now, zone)
        assertEquals(FollowKind.Check, hint!!.kind)
        assertTrue(hint.prompt().contains("read-only"))
        assertNull(offered.nextFollowUp(ctx, now, zone))
        val (resolved, ok) = offered.resolve(ctx, hint, FollowChoice.Done, now, zone)
        assertTrue(ok)
        assertEquals(TaskStatus.Completed, resolved.tasks.getValue("job").status)
        assertFalse(resolved.resolve(ctx, hint, FollowChoice.Open, now, zone).second)
        val changed = offered.copy(tasks = mapOf("job" to task().copy(status = TaskStatus.Waiting, revision = 2)))
        assertFalse(changed.resolve(ctx, hint, FollowChoice.Done, now, zone).second)
        assertNull(state.nextFollowUp(context(played = CallPlayback.Played), now, zone))
        assertNull(state.nextFollowUp(ctx.copy(bin = "codex"), now, zone))
        assertNull(state.nextFollowUp(ctx.copy(entries = emptyList()), now, zone))
        assertNull(state.nextFollowUp(ctx, now + 13 * 3600000, zone))
    }

    @Test fun verifiedResultIsNeverReplayedOrRerun() {
        val result = TaskResult(1, "Found it", completionEvidence = CompletionEvidence(
            CompletionEvidenceKind.OBSERVATION_VERIFIED, "Found it", verifiedAtMs = now), producedAtMs = now)
        val ctx = context()
        val (offered, item) = withTask(task(TaskStatus.Completed).copy(result = result)).offer(ctx, now, zone)
        assertEquals(FollowKind.Result, item!!.kind)
        assertTrue(item.prompt().isEmpty())
        val (resolved, ok) = offered.resolve(ctx, item, FollowChoice.Open, now, zone)
        assertTrue(ok)
        assertTrue(resolved.presentations.getValue("job").seen)
        assertTrue(resolved.runs.isEmpty())
        assertNull(resolved.nextFollowUp(ctx, now + 86400000, zone))
    }

    @Test fun ownerLimitSurvivesProcessRestartAndSnooze() {
        val ctx = context()
        val (first, hint) = withTask(task()).offer(ctx, now, zone)
        val state = first.resolve(ctx, hint!!, FollowChoice.Later, now, zone).first
        assertNull(state.nextFollowUp(ctx, now + 1000, zone))
        fun failed(id: String) = FollowContext(id, "codex", listOf(VoiceSession.Entry("you", "Check my order", promptId = id)), true)
        val (second, other) = state.offer(failed("b"), now, zone)
        assertNotNull(other)
        val store = AssistantTaskStore(folder.root)
        store.updateState { second }
        val recovered = AssistantTaskStore(folder.root).load()
        assertNull(recovered.nextFollowUp(failed("c"), now, zone))
        assertEquals(hint.key, recovered.nextFollowUp(ctx, now + 86400000, zone)?.key)
        assertEquals("Later", recovered.followThrough.history.single().action)
    }

    @Test fun aDecisionFromVoiceAndChatConsumesOneClaim() {
        val c = coordinator(DiscoveryModelClient { error("unexpected") })
        val ctx = context()
        c.store.updateState { withTask(task()) }
        val hint = c.suggestion(ctx) { true }!!
        val answer = JSONObject().put("operation", "decide").put("id", hint.key).put("choice", "later")
        assertFalse(c.choose(ctx, hint, FollowChoice.Open) { false })
        assertEquals("denied", JSONObject(c.preferences(answer, "chat") { false }).getString("status"))
        assertEquals("stale", JSONObject(c.preferences(answer, "other") { true }).getString("status"))
        assertEquals("applied", JSONObject(c.preferences(answer, "chat") { true }).getString("status"))
        assertFalse(c.choose(ctx, hint, FollowChoice.Open) { true })
        assertTrue(c.store.snapshot().runs.isEmpty())
    }

    @Test fun oneRecurringSuggestionAcrossAllAgentsCanBeDismissedWithoutDisablingOtherRules() {
        val ctx = context()
        val rule = FollowRule(suggest = "Review inbox", start = "09:00", end = "11:00", days = setOf(3, 4))
        val state = AssistantState(followThrough = FollowThrough(rules = mapOf("all" to rule)))
        val (offered, hint) = state.offer(ctx, now, zone)
        assertEquals("Review inbox", hint!!.prompt())
        assertNull(offered.nextFollowUp(context("second"), now, zone))
        assertNull(state.nextFollowUp(ctx, now + 7200000, zone))
        val (resolved, ok) = offered.resolve(ctx, hint, FollowChoice.Dismiss, now, zone)
        assertTrue(ok)
        assertNull(resolved.nextFollowUp(ctx, now + 86400000, zone))
        assertTrue(resolved.followThrough.rules.getValue("all").enabled)
    }

    @Test fun recoverableScanWithoutToolAuthority() = runBlocking {
        var count = 0
        fun next() = coordinator(DiscoveryModelClient { snapshot ->
            count++
            val record = snapshot.items.single()
            if (count == 1) DiscoveryModelResponse("not-json") else {
                val row = JSONObject().put("kind", "EXPLICIT_REQUEST").put("goal", "Open site").put("quote", record.text)
                    .put("sourceId", record.sourceId).put("entryId", record.entryId).put("nextStep", "Send")
                DiscoveryModelResponse(JSONObject().put("proposals", JSONArray().put(row)).toString())
            }
        })
        val coordinator = next()
        coordinator.addFileSource("notes.md")
        assertTrue(coordinator.scanPermittedSources().acceptedOrUpdatedTasks.isEmpty())
        val recovered = next()
        assertEquals(TaskStatus.Candidate, recovered.scanPermittedSources().acceptedOrUpdatedTasks.single().status)
        assertTrue(next().scanPermittedSources().acceptedOrUpdatedTasks.isEmpty())
        assertEquals(2, count)
        val state = next().store.snapshot()
        assertEquals(1, state.tasks.size)
        assertEquals(1, state.committedSources.size)
        assertTrue(state.runs.isEmpty())
    }

    @Test fun changingPermissionsWhileDiscoveringDoesNotAdvanceTheCursor() = runBlocking {
        lateinit var c: TaskCoordinator
        c = coordinator(DiscoveryModelClient {
            c.setSourceEnabled("file:notes.md", false)
            DiscoveryModelResponse("""{"proposals":[]}""")
        })
        c.addFileSource("notes.md")
        assertEquals(listOf("stale_scan"), c.scanPermittedSources().rejectedReasons)
        assertTrue(c.store.snapshot().committedSources.isEmpty())
        assertFalse(AssistantTaskStore(folder.root).load().sources.getValue("file:notes.md").enabled)
    }

    @Test fun fourRuntimesKeepSessionsSeparateAndOnlyExposeSummaries() {
        val reader = AgentHubChatProvider({ null }, folder.root, includeSummaries = true)
        for (bin in listOf("agy", "codex", "claude", "opencode")) {
            val session = File(folder.root, "session-$bin.json")
            val file = File(folder.root, "transcript-$bin.json")
            val receipt = VoiceSession.Entry("note", "Call\nShort summary", call = CallStamp("a", false, "Lost",
                journal = listOf(CallLine("owner", "private line"))))
            session.writeText("""{"id":"one"}""")
            file.writeText(JSONArray().put(receipt.persisted()).put(receipt.copy(call = receipt.call!!.copy(pending = true)).persisted()).toString())
            assertTrue(reader.readEntries("$bin:one")!!.single().call!!.journal.isEmpty())
            assertNull(reader.readEntries("$bin:two"))
            val a = reader.conversation(bin)
            session.writeText("""{"id":"two"}""")
            assertNotEquals(a, reader.conversation(bin))
            assertNull(reader.readEntries("$bin:one"))
            file.delete()
            assertNull(reader.readEntries("$bin:two"))
        }
        assertNull(reader.readEntries("../outside"))
    }

    @Test fun readOnlySignalsCannotRebindOrRepeatAfterResolution() {
        for (kind in listOf("mail", "messages", "tasks", "calendar", "openclaw", "vps")) {
            val monitor = kind == "openclaw" || kind == "vps"
            fun snapshot(account: String, sequence: Int, status: String) =
                """{"petr_events":1,"kind":"$kind","account":"$account","sequence":$sequence,"complete":true,"events":[{"id":"r","revision":$sequence,"topic":"Report","expires_ms":${now + 1000},"status":"$status"}]}"""
            val raw = snapshot("p", 1, if (monitor) "failed" else "open")
            val page = EvidencePage.read(raw, null, now)
            val src = TaskSource("s", TaskSourceType.FILE, true, 1, "s.petr.json", "s", events = page)
            val unbound = AssistantState(sources = mapOf("s" to src))
            assertNull(unbound.nextFollowUp(context(), now, zone))
            val state = AssistantState(sources = mapOf("s" to src.copy(targetChat = "chat", targetAgentBin = "agy")))
            assertNull(state.nextFollowUp(context("other"), now, zone))
            assertEquals(if (monitor) FollowKind.Check else FollowKind.Draft, state.nextFollowUp(context(), now, zone)?.kind)
            assertNull(state.nextFollowUp(context(), now + 1001, zone))
            assertTrue(runCatching { EvidencePage.read(snapshot("other", 2, "resolved"), page, now) }.isFailure)
            val done = EvidencePage.read(snapshot("p", 2, if (monitor) "healthy" else "resolved"), page, now)
            assertTrue(done.evidence.isEmpty())
            assertTrue(runCatching { EvidencePage.read(raw, done, now) }.isFailure)
        }
    }

    @Test fun voiceReservationCountsOnlyAfterConfirmRespectsTtlAndBlocksConcurrentOffers() {
        var clockMs = now
        val store = AssistantTaskStore(folder.root)
        val index = SourceIndexStore(folder.root)
        val artifacts = TaskArtifactStore(folder.root)
        val reader = TaskSourceReader(index, { emptyList() }) { _, _ -> Result.success("") }
        val runner = TaskRunner(artifacts, TaskExecutionTransport { _, _, _, _ -> error("no job") })
        val c = TaskCoordinator(store, index, artifacts, reader, TaskDiscovery { error("no model") }, runner,
            sandboxBaseDir = folder.root, clock = { clockMs }, zoneIdProvider = { zone }, ownsConversation = { true })
        val ctx = context()
        c.store.updateState { withTask(task()) }

        assertNull(c.reserveVoice(ctx) { true })
        assertEquals("applied", JSONObject(c.preferences(JSONObject("""{"operation":"set","version":0,"voice":true}"""), "chat") { true }).getString("status"))

        val reserved = c.reserveVoice(ctx) { true }!!
        assertTrue(c.store.snapshot().followThrough.shown.isEmpty())
        assertNull(c.reserveVoice(ctx) { true })
        assertNull(c.suggestion(ctx) { true })

        c.releaseVoice(context("other"), reserved)
        assertNotNull(c.store.snapshot().followThrough.voiceReservation)
        c.releaseVoice(ctx, reserved)
        assertNull(c.store.snapshot().followThrough.voiceReservation)
        assertTrue(c.store.snapshot().followThrough.shown.isEmpty())

        val second = c.reserveVoice(ctx) { true }!!
        clockMs += TaskCoordinator.VOICE_RESERVATION_TTL_MS
        assertFalse(c.confirmVoice(ctx, second) { true })
        assertTrue(c.store.snapshot().followThrough.shown.isEmpty())

        val third = c.reserveVoice(ctx) { true }!!
        assertFalse(c.confirmVoice(ctx, third) { false })
        assertTrue(c.store.snapshot().followThrough.shown.isEmpty())

        val fourth = c.reserveVoice(ctx) { true }!!
        assertTrue(c.confirmVoice(ctx, fourth) { true })
        assertEquals(1, c.store.snapshot().followThrough.shown.size)
        assertFalse(c.confirmVoice(ctx, fourth) { true })

        val decide = JSONObject().put("operation", "decide").put("id", fourth.key).put("choice", "later")
        assertEquals("applied", JSONObject(c.preferences(decide, "chat") { true }).getString("status"))
        assertFalse(c.choose(ctx, fourth, FollowChoice.Done) { true })

        val fifthCtx = FollowContext("chat2", "codex", listOf(VoiceSession.Entry("you", "Check delivery", promptId = "p2")), true)
        assertNotNull(c.reserveVoice(fifthCtx) { true })
        c.recoverAfterCrash()
        assertNull(c.store.snapshot().followThrough.voiceReservation)
        assertEquals(1, c.store.snapshot().followThrough.shown.size)
    }

    @Test fun actOnSuggestionEnforcesConsentPreSendRetryIdempotencyAndUnknownOutcome() = runBlocking {
        var clockMs = now
        val store = AssistantTaskStore(folder.root)
        val index = SourceIndexStore(folder.root)
        val artifacts = TaskArtifactStore(folder.root)
        val reader = TaskSourceReader(index, { emptyList() }) { _, _ -> Result.success("") }
        val runner = TaskRunner(artifacts, TaskExecutionTransport { _, _, _, _ -> error("no job") })
        val c = TaskCoordinator(store, index, artifacts, reader, TaskDiscovery { error("no model") }, runner,
            sandboxBaseDir = folder.root, clock = { clockMs }, zoneIdProvider = { zone }, ownsConversation = { true })

        val resultObj = TaskResult(1, "Verified output", completionEvidence = CompletionEvidence(
            CompletionEvidenceKind.OBSERVATION_VERIFIED, "Verified output", verifiedAtMs = clockMs), producedAtMs = clockMs)
        val ctx = context()
        c.store.updateState { withTask(task(TaskStatus.Completed).copy(result = resultObj)) }
        val resultItem = c.suggestion(ctx) { true }!!
        var launches = 0
        assertTrue(c.actOnSuggestion(ctx, resultItem, FollowChoice.Open, { true }) { _, _ -> launches++; true })
        assertEquals(0, launches)

        c.store.updateState { AssistantState(tasks = mapOf("job" to task(TaskStatus.Blocked))) }
        val item = c.suggestion(ctx) { true }!!
        val seenIds = mutableListOf<String>()
        assertFalse(c.actOnSuggestion(ctx, item, FollowChoice.Open, { true }) { prompt, promptId ->
            launches++
            seenIds += promptId
            assertTrue(prompt.contains("read-only"))
            assertEquals(FollowAttemptStage.InFlight, c.store.snapshot().followThrough.attempts[item.key]?.stage)
            false
        })
        assertEquals(1, launches)
        assertNull(c.store.snapshot().followThrough.attempts[item.key])
        assertFalse(c.actOnSuggestion(ctx, item, FollowChoice.Open, { false }) { _, _ -> launches++; true })
        assertEquals(1, launches)

        assertTrue(c.actOnSuggestion(ctx, item, FollowChoice.Open, { true }) { _, promptId ->
            launches++
            seenIds += promptId
            true
        })
        assertEquals(2, launches)
        assertEquals(seenIds[0], seenIds[1])
        assertEquals(FollowAttemptStage.Dispatched, AssistantTaskStore(folder.root).load().followThrough.attempts[item.key]?.stage)
        assertFalse(c.actOnSuggestion(ctx, item, FollowChoice.Open, { true }) { _, _ -> launches++; true })
        assertEquals(2, launches)

        c.store.updateState { AssistantState(tasks = mapOf("job" to task(TaskStatus.Ready))) }
        val failing = c.suggestion(ctx) { true }!!
        assertFalse(c.actOnSuggestion(ctx, failing, FollowChoice.Open, { true }) { _, _ ->
            launches++
            error("transport_drop")
        })
        assertEquals(3, launches)
        val unconfirmed = AssistantTaskStore(folder.root).load().followThrough.attempts[failing.key]!!
        assertEquals(FollowAttemptStage.Unconfirmed, unconfirmed.stage)
        assertFalse(c.actOnSuggestion(ctx, failing, FollowChoice.Open, { true }) { _, _ -> launches++; true })
        assertEquals(3, launches)

        val unrelatedTurnCtx = FollowContext("chat", "agy", listOf(
            VoiceSession.Entry("you", "Do draft", promptId = unconfirmed.promptId),
            VoiceSession.Entry("you", "Unrelated question", promptId = "other-turn"),
            VoiceSession.Entry("agent", "Answer to unrelated question"),
        ), false)
        val verifyOffer = c.store.snapshot().nextFollowUp(unrelatedTurnCtx, clockMs, zone)!!
        assertEquals(FollowKind.Check, verifyOffer.kind)
        assertEquals(unconfirmed.promptId, verifyOffer.operationId)
        assertTrue(verifyOffer.prompt().contains(unconfirmed.promptId))

        val answeredTurnCtx = FollowContext("chat", "agy", listOf(
            VoiceSession.Entry("you", "Do draft", promptId = unconfirmed.promptId),
            VoiceSession.Entry("agent", "Draft done"),
        ), false)
        assertNull(c.store.snapshot().nextFollowUp(answeredTurnCtx, clockMs, zone))

        val settled = c.reconcileUnconfirmedAttempt(unconfirmed.promptId, confirmed = true, evidence = "confirmed")
        assertEquals(FollowAttemptStage.Confirmed, settled?.stage)
        assertNull(c.reconcileUnconfirmedAttempt(unconfirmed.promptId, confirmed = true, evidence = "duplicate"))

        c.store.updateState { AssistantState(tasks = mapOf("job" to task(TaskStatus.Ready))) }
        val settledDuringLaunch = c.suggestion(ctx) { true }!!
        assertTrue(c.actOnSuggestion(ctx, settledDuringLaunch, FollowChoice.Open, { true }) { _, _ ->
            c.store.updateState { s ->
                val done = AssistantTaskLifecycle.markCompletedByUser(s.tasks.getValue("job"), clockMs)
                s.copy(tasks = s.tasks + ("job" to done))
            }
            false
        })
        assertEquals(FollowAttemptStage.Dispatched, c.store.snapshot().followThrough.attempts[settledDuringLaunch.key]?.stage)
    }

    @Test fun petrJsonRevalidatesVersionIsolatesAccountsAndReconcilesReceiptsInScan() = runBlocking {
        var clockMs = now
        var feedA = """{"petr_events":1,"kind":"mail","account":"owner-a","sequence":1,"complete":true,"events":[{"id":"req-1","revision":1,"status":"needs_reply","topic":"Submit invoice","expires_ms":${now + 60000}}]}"""
        var feedB = """{"petr_events":1,"kind":"mail","account":"owner-b","sequence":1,"complete":true,"events":[{"id":"req-2","revision":1,"status":"needs_reply","topic":"Submit invoice","expires_ms":${now + 60000}}]}"""
        val store = AssistantTaskStore(folder.root)
        val index = SourceIndexStore(folder.root)
        val artifacts = TaskArtifactStore(folder.root)
        val reader = TaskSourceReader(index, { emptyList() }) { ref, _ ->
            when (ref) {
                "mail-a.petr.json" -> Result.success(feedA)
                "mail-b.petr.json" -> Result.success(feedB)
                else -> Result.failure(IllegalArgumentException("missing"))
            }
        }
        val runner = TaskRunner(artifacts, TaskExecutionTransport { _, _, _, _ -> error("no job") })
        val c = TaskCoordinator(store, index, artifacts, reader, TaskDiscovery { DiscoveryModelResponse("""{"proposals":[]}""") }, runner,
            sandboxBaseDir = folder.root, clock = { clockMs }, zoneIdProvider = { zone }, ownsConversation = { true })

        assertNull(c.addFileSource("android:calendar"))
        assertNull(c.addFileSource("android:sms"))
        assertNull(c.addFileSource("content://calendar"))

        c.addFileSource("mail-a.petr.json", targetChat = "chat-a", targetAgentBin = "agy")!!
        c.addFileSource("mail-b.petr.json", targetChat = "chat-b", targetAgentBin = "codex")!!
        c.scanPermittedSources()

        val ctxA = FollowContext("chat-a", "agy", emptyList(), false)
        val ctxB = FollowContext("chat-b", "codex", emptyList(), false)
        val ctxWrongTab = FollowContext("chat-other", "agy", emptyList(), false)
        assertNull(c.store.snapshot().nextFollowUp(ctxWrongTab, clockMs, zone))

        val offerA = c.suggestion(ctxA) { true }!!
        val offerB = c.suggestion(ctxB) { true }!!
        assertEquals("file:mail-a.petr.json", offerA.sourceId)
        assertEquals("file:mail-b.petr.json", offerB.sourceId)
        assertEquals("req-1", offerA.evidenceObjectId)
        assertEquals(1L, offerA.evidenceSequence)

        feedB = """{"petr_events":1,"kind":"mail","account":"owner-b","sequence":2,"complete":false,"events":[{"id":"req-2","revision":1,"status":"needs_reply","topic":"Submit invoice","expires_ms":${now + 60000}}]}"""
        var launched = 0
        assertFalse(c.actOnSuggestion(ctxB, offerB, FollowChoice.Open, { true }) { _, _ -> launched++; true })
        assertEquals(0, launched)

        assertFalse(c.actOnSuggestion(ctxA, offerA, FollowChoice.Open, { true }) { _, _ -> error("lost_ack") })
        val unconfirmed = c.store.snapshot().followThrough.attempts[offerA.key]!!
        assertEquals(FollowAttemptStage.Unconfirmed, unconfirmed.stage)

        feedA = """{"petr_events":1,"kind":"mail","account":"owner-a","sequence":2,"complete":true,"events":[{"id":"req-1","revision":1,"status":"needs_reply","topic":"Submit invoice","expires_ms":${now + 60000}}],"receipts":[{"operation_id":"${unconfirmed.promptId}","object_id":"wrong-obj","revision":1,"status":"confirmed","confirmed_ms":${now + 100}}]}"""
        c.scanPermittedSources(setOf("file:mail-a.petr.json"))
        assertEquals(FollowAttemptStage.Unconfirmed, c.store.snapshot().followThrough.attempts[offerA.key]?.stage)

        feedA = """{"petr_events":1,"kind":"mail","account":"owner-a","sequence":3,"complete":true,"events":[{"id":"req-1","revision":2,"status":"resolved","topic":"Submit invoice","expires_ms":${now + 60000}}],"receipts":[{"operation_id":"${unconfirmed.promptId}","object_id":"req-1","revision":1,"status":"confirmed","confirmed_ms":${now + 200}}]}"""
        c.scanPermittedSources(setOf("file:mail-a.petr.json"))
        assertEquals(FollowAttemptStage.Confirmed, c.store.snapshot().followThrough.attempts[offerA.key]?.stage)
    }

    @Test fun pendingCallBlocksOfferAndTimezoneChangeRecalculatesLaterSnooze() {
        val pendingCtx = FollowContext("chat", "agy", listOf(
            VoiceSession.Entry("note", "Receipt", call = CallStamp("a", true, "", listOf(CallTaskRef("job", playback = CallPlayback.AfterCall)))),
        ), false)
        val src = TaskSource("chat:agy", TaskSourceType.CHAT_SESSION, true, 1, "agy", "AGY")
        val linked = task(TaskStatus.Ready).copy(
            sourceRefs = listOf(TaskSourceRef("chat:agy", "chat/entry-1", "Check ticket", now, "fp1")),
            scope = TaskScope(allowedSourceIds = setOf("chat:agy")),
        )
        assertNull(AssistantState(sources = mapOf("chat:agy" to src), tasks = mapOf("job" to linked)).nextFollowUp(pendingCtx, now, zone))

        val ctx = context()
        val (offered, hint) = withTask(task()).offer(ctx, now, zone)
        val (deferred, ok) = offered.resolve(ctx, hint!!, FollowChoice.Later, now, zone)
        assertTrue(ok)
        val tokyo = ZoneId.of("Asia/Tokyo")
        val newYork = ZoneId.of("America/New_York")
        val tokyoDueMs = Instant.parse("2026-12-31T01:00:00Z").toEpochMilli()
        assertNotNull(deferred.nextFollowUp(ctx, tokyoDueMs, tokyo))
        assertNull(deferred.nextFollowUp(ctx, tokyoDueMs, zone))
        val utcDueMs = Instant.parse("2026-12-31T10:00:00Z").toEpochMilli()
        assertNull(deferred.nextFollowUp(ctx, utcDueMs, newYork))
        assertNotNull(deferred.nextFollowUp(ctx, utcDueMs + 5 * 3600000L, newYork))
    }
}
