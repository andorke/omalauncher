package dev.omalauncher.assistant

import android.content.ContentUris
import android.content.ContentValues
import android.os.Build
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import dev.omalauncher.voice.VoiceSession
import dev.omalauncher.voice.live.CallLine
import dev.omalauncher.voice.live.CallStamp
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

class FollowThroughDeviceTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = Instant.parse("2027-01-01T11:00:00Z").toEpochMilli()
    private val agents = listOf("agy", "codex", "claude", "opencode")
    private val observed = mutableListOf<DiscoverySnapshotItem>()
    private var scans = 0

    private fun coordinator(
        read: SelectedFileProvider = SelectedFileProvider { _, _ -> error("no file grant") },
        model: DiscoveryModelClient = DiscoveryModelClient { snapshot ->
            scans++
            observed += snapshot.items
            val proposals = JSONArray()
            for (record in snapshot.items.filter { it.role == "you" }) {
                proposals.put(JSONObject()
                    .put("sourceId", record.sourceId).put("entryId", record.entryId)
                    .put("kind", "CANDIDATE").put("quote", record.text)
                    .put("goal", record.text).put("nextStep", "Draft a plan"))
            }
            DiscoveryModelResponse(JSONObject().put("proposals", proposals).toString())
        },
    ): TaskCoordinator {
        val root = folder.root
        val index = SourceIndexStore(root)
        val artifacts = TaskArtifactStore(root)
        val reader = TaskSourceReader(index, AgentHubChatProvider({ null }, root, true), read)
        return TaskCoordinator(AssistantTaskStore(root), index, artifacts, reader, TaskDiscovery(model),
            TaskRunner(artifacts, TaskExecutionTransport { _, _, _, _ -> error("unexpected execution") }),
            sandboxBaseDir = root, clock = { now }, zoneIdProvider = { ZoneId.of("UTC") }, ownsConversation = { true })
    }

    private fun conversation(bin: String, previous: Boolean, pending: Boolean = false) {
        val prefix = if (previous) "previous-" else ""
        val id = if (previous) "saved" else "active"
        File(folder.root, "${prefix}session-$bin.json").writeText(JSONObject().put("id", id).toString())
        val question = VoiceSession.Entry("you", "Prepare a plan for $bin $id", promptId = "owner-$id")
        val note = VoiceSession.Entry("note", "Call\nSummary $bin $id", call = CallStamp("test-$id-$bin", pending,
            "Interrupted", journal = listOf(CallLine("owner", "private line"))))
        File(folder.root, "${prefix}transcript-$bin.json").writeText(JSONArray().put(question.persisted()).put(note.persisted()).toString())
    }

    @Test fun activeOnlyGrantsRemainNarrowAndPendingCallsWaitForTheirSummary() = runBlocking {
        val first = coordinator()
        for (bin in agents) {
            conversation(bin, true)
            conversation(bin, false, pending = true)
            first.registerSource("chat:$bin", TaskSourceType.CHAT_SESSION, bin, bin, true)
        }
        first.scanPermittedSources()
        assertEquals(agents.map { "Prepare a plan for $it active" }.sorted(), observed.map { it.text }.sorted())
        for (bin in agents) conversation(bin, false)
        val again = coordinator()
        again.scanPermittedSources()
        assertEquals(agents.map { "Summary $it active" }.sorted(), observed.filter { it.role == "call_summary" }.map { it.text }.sorted())
        val saved = coordinator()
        saved.scanPermittedSources()
        assertEquals(8, observed.size)
        assertTrue(saved.store.snapshot().runs.isEmpty())
    }

    @Test fun explicitHistoryGrantsFindEightOpenRequestsWithoutStartingAnyOfThem() = runBlocking {
        val first = coordinator()
        val expected = agents.flatMap { bin ->
            conversation(bin, true)
            conversation(bin, false)
            first.registerSource("sessions:$bin", TaskSourceType.CHAT_SESSION, "$bin:*", bin, true)
            listOf("Prepare a plan for $bin active", "Prepare a plan for $bin saved")
        }
        first.scanPermittedSources()
        val reopened = coordinator()
        reopened.scanPermittedSources()
        val state = reopened.store.snapshot()
        assertEquals(expected.sorted(), state.tasks.values.map { it.goal }.sorted())
        assertEquals(8, observed.count { it.role == "call_summary" })
        assertEquals(8, observed.count { it.role == "you" })
        assertFalse(observed.any { it.text.contains("private line") })
        assertTrue(state.tasks.values.all { it.status == TaskStatus.Candidate && !it.scope.allowBackground })
        assertTrue(state.runs.isEmpty())
        assertTrue(state.followThrough.shown.isEmpty())
        assertEquals(1, scans)
    }

    @Test fun anExternalReplyOrRevokedReadGrantInvalidatesThePendingDecision() = runBlocking {
        var received = false
        var reads = 0
        val files = SelectedFileProvider { _, _ ->
            reads++
            val status = if (received) "resolved" else "needs_reply"
            val revision = if (received) 2 else 1
            Result.success("""{"petr_events":1,"kind":"mail","account":"demo","sequence":$revision,"complete":true,
                "events":[{"id":"message","revision":$revision,"topic":"Trip plan","expires_ms":${now + 3600000},"status":"$status"}]}""")
        }
        val ctx = FollowContext("test", "codex", emptyList(), false)
        val c = coordinator(files)
        val source = c.addFileSource("inbox.petr.json", ctx.chat, ctx.bin)!!
        c.scanPermittedSources()
        assertNull(c.suggestion(ctx.copy(chat = "elsewhere")) { true })
        assertNull(c.suggestion(ctx.copy(bin = "opencode")) { true })
        val offer = requireNotNull(c.suggestion(ctx) { true })
        assertEquals(FollowKind.Draft, offer.kind)
        received = true
        c.scanPermittedSources()
        assertFalse(c.actOnSuggestion(ctx, offer, FollowChoice.Open, { true }) { _, _ -> error("already answered") })
        assertTrue(c.setSourceEnabled(source.sourceId, false))
        val before = reads
        val reopened = coordinator(files)
        reopened.scanPermittedSources()
        assertEquals(before, reads)
        assertNull(reopened.suggestion(ctx) { true })
        assertEquals(0, scans)
        assertTrue(reopened.store.snapshot().runs.isEmpty())
    }

    @Test fun revokedDuringAnalysisDoesNotPublishAndCannotGrantMoreAccessOnRestart() = runBlocking {
        lateinit var c: TaskCoordinator
        val notes = SelectedFileProvider { _, _ -> Result.success("Prepare a meeting agenda") }
        c = coordinator(notes, DiscoveryModelClient {
            assertTrue(c.setSourceEnabled("file:notes.md", false))
            DiscoveryModelResponse("""{"proposals":[]}""")
        })
        c.addFileSource("notes.md")
        c.scanPermittedSources()
        val next = coordinator()
        next.scanPermittedSources()
        val restored = next.store.snapshot()
        assertFalse(restored.sources.getValue("file:notes.md").enabled)
        assertTrue(restored.committedSources.isEmpty())
        assertTrue(restored.tasks.isEmpty())
        assertTrue(restored.followThrough.shown.isEmpty())
        assertEquals(0, scans)
    }

    @Test fun unheardVoiceOffersNeverChargeTheSharedBudgetAndCannotClaimTheChat() {
        val ctx = FollowContext("test", "agy", emptyList(), false)
        val rule = """{"operation":"set","version":0,"scope":"all","voice":true,"suggest":"Plan the next week"}"""
        val before = coordinator()
        assertEquals("applied", JSONObject(before.preferences(JSONObject(rule), ctx.chat) { true }).getString("status"))
        val c = coordinator()
        assertNull(c.reserveVoice(ctx) { false })
        val question = requireNotNull(c.reserveVoice(ctx) { true })
        assertNull(c.suggestion(ctx) { true })
        c.releaseVoice(ctx, question)
        assertFalse(c.confirmVoice(ctx, question) { true })
        assertTrue(c.store.snapshot().followThrough.shown.isEmpty())
        val visible = requireNotNull(c.suggestion(ctx) { true })
        assertEquals(question.key, visible.key)
        assertTrue(c.choose(ctx, visible, FollowChoice.Later) { true })
        assertNull(c.reserveVoice(ctx) { true })
        val next = coordinator()
        assertNull(next.reserveVoice(ctx) { true })
        assertEquals(1, next.store.snapshot().followThrough.history.size)
        assertTrue(next.store.snapshot().runs.isEmpty())
    }

    @Test fun workManagerKeepsTheEarliestReviewIndependentOfExplicitReminders() {
        org.junit.Assume.assumeTrue(Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("petrLive") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val backend = WorkManagerTaskWakeBackend(app)
        val wm = WorkManager.getInstance(app)
        val name = WorkManagerTaskWakeBackend.NEXT_WAKE_WORK_NAME
        fun active() = wm.getWorkInfosForUniqueWork(name).get(25, java.util.concurrent.TimeUnit.SECONDS)
            .filterNot { it.state.isFinished }
        org.junit.Assume.assumeTrue(active().isEmpty())
        val clock = System.currentTimeMillis()
        val manual = "android-test-${java.util.UUID.randomUUID()}"
        val explicit = WorkManagerTaskWakeBackend.oneShotWorkName(manual)
        fun reminders() = wm.getWorkInfosForUniqueWork(explicit).get(25, java.util.concurrent.TimeUnit.SECONDS)
            .filterNot { it.state.isFinished }
        try {
            backend.scheduleOneShotAt(manual, clock + 7_200_000L)
            val reminder = reminders().single().id
            backend.scheduleNextWakeAt(clock + 3_600_000L, "source")
            val first = active().single()
            backend.scheduleNextWakeAt(clock + 1_800_000L, "deadline")
            val nearer = active().single()
            assertNotEquals(first.id, nearer.id)
            assertTrue(nearer.nextScheduleTimeMillis < first.nextScheduleTimeMillis)
            backend.cancelNextWake()
            assertTrue(active().isEmpty())
            assertEquals(reminder, reminders().single().id)
        } finally {
            backend.cancelNextWake()
            backend.cancelOneShot(manual)
        }
    }

    @Test fun selectedSmsThreadNeedsItsGrantAndExcludesTheNeighbour() {
        org.junit.Assume.assumeTrue(Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("smsFixture") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val choices = PlatformAndroidSmsReader(app).recentThreads().getOrThrow()
        val selected = choices.first { it.label.endsWith("7341") }
        val other = choices.first { it.label.endsWith("7342") }
        assertNotEquals(selected.sourceId, other.sourceId)
        assertFalse(selected.label.contains("555000"))
        val reader = TaskSourceReader(SourceIndexStore(folder.root), { error("no chat") }, { _, _ -> error("no file") }, app)
        val nowMs = System.currentTimeMillis()
        assertTrue(reader.read(selected, nowMs) is SourceReadOutcome.NotPermitted)
        val enabled = selected.copy(enabled = true)
        val result = reader.read(enabled, nowMs, commit = false) as SourceReadOutcome.Available
        val events = requireNotNull(result.source.events).encode().toString()
        assertTrue(events.contains("Monday"))
        assertFalse(events.contains("Tuesday"))
        assertTrue(reader.read(other, nowMs) is SourceReadOutcome.NotPermitted)
        assertTrue(reader.read(enabled.copy(reference = other.reference), nowMs) is SourceReadOutcome.Unavailable)
    }

    @Test fun androidCalendarRequiresBothTheSelectedIdAndItsOriginalAccount() {
        org.junit.Assume.assumeTrue(Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("petrLive") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = app.contentResolver
        val account = "demo-${java.util.UUID.randomUUID()}"
        val local = CalendarContract.ACCOUNT_TYPE_LOCAL
        val uri = Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(Calendars.ACCOUNT_NAME, account)
            .appendQueryParameter(Calendars.ACCOUNT_TYPE, local).build()
        val ids = mutableListOf<Long>()
        val clock = System.currentTimeMillis()
        fun create(label: String): Long {
            val inserted = checkNotNull(resolver.insert(uri, ContentValues().apply {
                put(Calendars.ACCOUNT_NAME, account)
                put(Calendars.ACCOUNT_TYPE, local)
                put(Calendars.NAME, label)
                put(Calendars.CALENDAR_DISPLAY_NAME, label)
                put(Calendars.OWNER_ACCOUNT, account)
                put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
                put(Calendars.CALENDAR_TIME_ZONE, "UTC")
                put(Calendars.VISIBLE, 1)
                put(Calendars.SYNC_EVENTS, 1)
            }))
            val id = ContentUris.parseId(inserted)
            ids.add(id)
            checkNotNull(resolver.insert(Events.CONTENT_URI, ContentValues().apply {
                put(Events.CALENDAR_ID, id)
                put(Events.TITLE, label)
                put(Events.DTSTART, clock + 1_800_000L)
                put(Events.DTEND, clock + 3_600_000L)
                put(Events.EVENT_TIMEZONE, "UTC")
                put(Events.STATUS, Events.STATUS_CONFIRMED)
            }))
            return id
        }
        try {
            val selected = create("Project meeting")
            create("Private meeting")
            val binding = TaskSourceCatalog.calendarBinding(local, account)
            val ref = TaskSourceCatalog.calendarReference(selected, binding)
            val registered = TaskSourceCatalog.nativeSourceSpecs(app).single { it.reference == ref }
            val reader = TaskSourceReader(SourceIndexStore(folder.root), { error("no chat") },
                { _, _ -> error("no file") }, app)
            assertTrue(reader.read(registered, clock) is SourceReadOutcome.NotPermitted)
            val source = registered.copy(enabled = true)
            val allowed = reader.read(source, clock, commit = false)
            assertTrue("calendar read: ${(allowed as? SourceReadOutcome.Unavailable)?.reason}", allowed is SourceReadOutcome.Available)
            val page = requireNotNull((allowed as SourceReadOutcome.Available).source.events)
            assertEquals(1, page.evidence.size)
            assertTrue(page.evidence.single().topic.contains("Project meeting"))
            assertFalse(page.encode().toString().contains("Private meeting"))
            val other = TaskSourceCatalog.calendarBinding(local, "other")
            val stale = source.copy(sourceId = TaskSourceCatalog.calendarSourceId(selected, other),
                reference = TaskSourceCatalog.calendarReference(selected, other))
            assertTrue(reader.read(stale, clock) is SourceReadOutcome.Unavailable)
            resolver.delete(ContentUris.withAppendedId(uri, selected), null, null)
            assertTrue(reader.read(source, clock + 1) is SourceReadOutcome.Unavailable)
        } finally {
            ids.forEach { resolver.delete(ContentUris.withAppendedId(uri, it), null, null) }
        }
    }
}
