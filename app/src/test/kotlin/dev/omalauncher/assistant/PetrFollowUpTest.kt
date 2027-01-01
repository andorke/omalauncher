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
            val state = AssistantState(sources = mapOf("s" to src))
            assertEquals(if (monitor) FollowKind.Check else FollowKind.Draft, state.nextFollowUp(context(), now, zone)?.kind)
            assertNull(state.nextFollowUp(context(), now + 1001, zone))
            assertTrue(runCatching { EvidencePage.read(snapshot("other", 2, "resolved"), page, now) }.isFailure)
            val done = EvidencePage.read(snapshot("p", 2, if (monitor) "healthy" else "resolved"), page, now)
            assertTrue(done.evidence.isEmpty())
            assertTrue(runCatching { EvidencePage.read(raw, done, now) }.isFailure)
        }
    }
}
