package dev.omalauncher.assistant

import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTabSpec
import dev.omalauncher.voice.VoiceSession
import dev.omalauncher.voice.live.CallLine
import dev.omalauncher.voice.live.CallPlayback
import dev.omalauncher.voice.live.CallStamp
import dev.omalauncher.voice.live.CallState
import dev.omalauncher.voice.live.CallTaskRef
import dev.omalauncher.voice.live.persisted
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class TaskSourceTest {
    private lateinit var tempDir: File
    private lateinit var indexStore: SourceIndexStore

    @Before
    fun setUp() {
        tempDir = createTempDirectory("task-source-test").toFile()
        indexStore = SourceIndexStore(tempDir)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun unselectedOrRevokedSourcesAreNeverRead() {
        var chatCalled = false
        var fileCalled = false
        val reader =
            TaskSourceReader(
                indexStore = indexStore,
                chatProvider = {
                    chatCalled = true
                    listOf(VoiceSession.Entry("you", "secret"))
                },
                fileProvider = { _, _ ->
                    fileCalled = true
                    Result.success("secret file")
                },
            )
        val disabledChat =
            TaskSource(
                sourceId = "chat:codex",
                type = TaskSourceType.CHAT_SESSION,
                enabled = false,
                revision = 1L,
                reference = "codex",
                label = "Codex",
            )
        val revokedFile =
            TaskSource(
                sourceId = "file:notes.md",
                type = TaskSourceType.FILE,
                enabled = true,
                revision = 2L,
                reference = "Documents/notes.md",
                label = "notes.md",
                availability = TaskSourceAvailability.REVOKED,
            )

        assertTrue(reader.read(disabledChat, nowMs = 1000L) is SourceReadOutcome.NotPermitted)
        assertTrue(reader.read(revokedFile, nowMs = 1000L) is SourceReadOutcome.NotPermitted)
        assertFalse(chatCalled)
        assertFalse(fileCalled)
    }

    @Test
    fun chatSourceDeduplicatesEntriesAndMarksLegacy200EntryCapAsIncompleteCoverage() {
        val entries = (1..200).map { i -> VoiceSession.Entry("you", "message $i") }
        val reader =
            TaskSourceReader(
                indexStore = indexStore,
                chatProvider = { entries },
                fileProvider = { _, _ -> Result.failure(IllegalStateException("unused")) },
            )
        val source =
            TaskSource(
                sourceId = "chat:claude",
                type = TaskSourceType.CHAT_SESSION,
                enabled = true,
                revision = 1L,
                reference = "claude",
                label = "Claude",
            )

        val first = reader.read(source, nowMs = 1000L)
        assertTrue(first is SourceReadOutcome.Available)
        val firstAvail = first as SourceReadOutcome.Available
        assertEquals(200, firstAvail.newRecords.size)
        assertTrue(firstAvail.incompleteCoverage)
        assertTrue(firstAvail.source.incompleteCoverage)

        val second = reader.read(firstAvail.source, nowMs = 2000L) as SourceReadOutcome.Available
        assertTrue(second.newRecords.isEmpty())
        assertTrue(second.incompleteCoverage)

        val reloadedIndex = SourceIndexStore(tempDir)
        assertTrue(reloadedIndex.get(source.sourceId)?.incompleteCoverage == true)
    }

    @Test
    fun fileSourceDetectsChangesAndReportsUnavailableSeparatelyFromEmpty() {
        var fileContent: Result<String> = Result.success("Prepare comparison of train vs flight")
        val reader =
            TaskSourceReader(
                indexStore = indexStore,
                chatProvider = { null },
                fileProvider = { _, _ -> fileContent },
            )
        val source =
            TaskSource(
                sourceId = "file:trip.md",
                type = TaskSourceType.FILE,
                enabled = true,
                revision = 1L,
                reference = "Documents/trip.md",
                label = "trip.md",
            )

        val first = reader.read(source, nowMs = 1000L) as SourceReadOutcome.Available
        assertEquals(1, first.newRecords.size)
        assertFalse(first.incompleteCoverage)

        val same = reader.read(first.source, nowMs = 2000L) as SourceReadOutcome.Available
        assertTrue(same.newRecords.isEmpty())

        fileContent = Result.success("Prepare comparison of train vs flight. Updated budget: 250 EUR.")
        val changed = reader.read(same.source, nowMs = 3000L) as SourceReadOutcome.Available
        assertEquals(1, changed.newRecords.size)

        fileContent = Result.failure(java.io.FileNotFoundException("missing"))
        val missing = reader.read(changed.source, nowMs = 4000L)
        assertTrue(missing is SourceReadOutcome.Unavailable)
        val unavail = missing as SourceReadOutcome.Unavailable
        assertEquals(TaskSourceAvailability.UNAVAILABLE, unavail.source.availability)
        assertEquals("missing", unavail.reason)
    }

    @Test
    fun trailingLambdaAndContextConstructorsStayCompatible() {
        val trailing = TaskSourceReader(indexStore, { emptyList() }) { _, _ -> Result.success("hello") }
        val withCtx = TaskSourceReader(indexStore, { emptyList() }, { _, _ -> Result.success("hello") }, null)
        val src = TaskSource("file:a.md", TaskSourceType.FILE, true, 1L, "a.md", "a.md")
        assertTrue(trailing.read(src, 1000L, commit = false) is SourceReadOutcome.Available)
        assertTrue(withCtx.read(src, 1000L, commit = false) is SourceReadOutcome.Available)
    }

    @Test
    fun readsTwoTabsAndArchivedSessionsSeparatelyWithoutFirstTabDependency() {
        val voiceDir = File(tempDir, "voice").apply { mkdirs() }
        val hub =
            AgentHub(
                listOf(
                    AgentTabSpec("agy", "AGY 1", "acp", "/root"),
                    AgentTabSpec("agy", "AGY 2", "acp", "/root"),
                    AgentTabSpec("codex", "Codex", "app-srv", "/root"),
                    AgentTabSpec("claude", "Claude", "stream", "/root"),
                    AgentTabSpec("opencode", "OpenCode", "acp", "/root"),
                ),
                launcher = { _, _, _ -> error("no launch expected") },
            )
        val agyFirst = hub.tabs[0]
        val agySecond = hub.tabs[1]
        agyFirst.sessionId = "s-live-1"
        agyFirst.resetFollowKey("s-live-1")
        agyFirst.transcript += VoiceSession.Entry("you", "Draft guide for mom")
        agySecond.sessionId = "s-live-2"
        agySecond.resetFollowKey("s-live-2")
        agySecond.transcript += VoiceSession.Entry("you", "Compare train tickets")

        File(voiceDir, "session-agy.json").writeText(JSONObject().put("id", "s-live-1").put("followKey", agyFirst.followKey).toString())
        File(voiceDir, "transcript-agy.json").writeText(JSONArray().put(VoiceSession.Entry("you", "Draft guide for mom").persisted()).toString())
        File(voiceDir, "previous-session-agy.json").writeText(JSONObject().put("id", "s-archived").put("followKey", "fk-archived-agy-0000000000000001").toString())
        File(voiceDir, "previous-transcript-agy.json").writeText(JSONArray().put(VoiceSession.Entry("you", "Old invoice review").persisted()).toString())

        val provider = AgentHubChatProvider({ hub }, voiceDir, includeSummaries = true)
        val reader = TaskSourceReader(indexStore, provider, { _, _ -> Result.failure(IllegalStateException("unused")) }, null)

        assertTrue(provider.hasUnselectedSessions("agy") >= 2)
        val legacy = reader.read(TaskSource("chat:agy", TaskSourceType.CHAT_SESSION, true, 1L, "agy", "AGY"), 1000L, commit = false) as SourceReadOutcome.Available
        assertEquals(listOf("Draft guide for mom"), legacy.newRecords.map { it.text })

        val secondTabOnly = reader.read(TaskSource("chat:agy:s-live-2", TaskSourceType.CHAT_SESSION, true, 1L, "agy:s-live-2", "AGY 2"), 1000L, commit = false) as SourceReadOutcome.Available
        assertEquals(listOf("Compare train tickets"), secondTabOnly.newRecords.map { it.text })
        assertTrue(secondTabOnly.newRecords.single().entryId.startsWith("${agySecond.followKey}/"))

        val archiveOnly = reader.read(TaskSource("chat:agy:previous", TaskSourceType.CHAT_SESSION, true, 1L, "agy:previous", "AGY prev"), 1000L, commit = false) as SourceReadOutcome.Available
        assertEquals(listOf("Old invoice review"), archiveOnly.newRecords.map { it.text })
        assertTrue(archiveOnly.newRecords.single().entryId.startsWith("fk-archived-agy-0000000000000001/"))

        val allSessions = reader.read(TaskSource("sessions:agy", TaskSourceType.CHAT_SESSION, true, 1L, "agy:*", "All AGY"), 1000L, commit = false) as SourceReadOutcome.Available
        assertEquals(setOf("Draft guide for mom", "Compare train tickets", "Old invoice review"), allSessions.newRecords.map { it.text }.toSet())
        assertEquals(3, allSessions.newRecords.size)
        assertEquals(3, allSessions.newRecords.map { it.conversationId }.toSet().size)

        val listed = provider.listSessions("agy")
        assertEquals(3, listed.size)
        assertTrue(listed.any { it.archived && it.sessionId == "s-archived" })

        File(voiceDir, "previous-transcript-agy.json").delete()
        val afterDelete = reader.read(TaskSource("chat:agy:previous", TaskSourceType.CHAT_SESSION, true, 1L, "agy:previous", "AGY prev"), 2000L, commit = false)
        assertTrue(afterDelete is SourceReadOutcome.Unavailable)
    }

    @Test
    fun verifiesTranscriptSha256MismatchAsIncompleteWithoutDisclosingEntries() {
        val voiceDir = File(tempDir, "voice-sha").apply { mkdirs() }
        val transcriptText = JSONArray().put(VoiceSession.Entry("you", "Sensitive draft from other chat").persisted()).toString()
        val realSha = AssistantHashing.sha256Hex(transcriptText)
        File(voiceDir, "transcript-codex.json").writeText(transcriptText)
        File(voiceDir, "session-codex.json").writeText(
            JSONObject().put("id", "sess-a").put("followKey", "fk-codex-a").put("transcriptSha256", "0".repeat(64)).toString(),
        )

        val provider = AgentHubChatProvider({ null }, voiceDir, includeSummaries = true)
        val reader = TaskSourceReader(indexStore, provider, { _, _ -> Result.failure(IllegalStateException("unused")) }, null)
        val src = TaskSource("chat:codex", TaskSourceType.CHAT_SESSION, true, 1L, "codex", "Codex")

        val mismatched = reader.read(src, 1000L, commit = false) as SourceReadOutcome.Available
        assertTrue(mismatched.incompleteCoverage)
        assertTrue(mismatched.newRecords.isEmpty())

        File(voiceDir, "session-codex.json").writeText(
            JSONObject().put("id", "sess-a").put("followKey", "fk-codex-a").put("transcriptSha256", realSha).toString(),
        )
        val matched = reader.read(src, 2000L, commit = false) as SourceReadOutcome.Available
        assertFalse(matched.incompleteCoverage)
        assertEquals(listOf("Sensitive draft from other chat"), matched.newRecords.map { it.text })
    }

    @Test
    fun callStampHandlesPendingInterruptedLateOutcomeUpdateWithSameTextAndStripsJournal() {
        val voiceDir = File(tempDir, "voice-calls").apply { mkdirs() }
        val taskId = "11111111-1111-1111-1111-111111111111"
        val pendingEntry =
            VoiceSession.Entry(
                "note",
                "00:10\nStill summarizing",
                call = CallStamp("call-pending", true, "Interrupted"),
            )
        val interruptedEntry =
            VoiceSession.Entry(
                "note",
                "00:12\nInterrupted",
                call = CallStamp("call-cut", false, "Interrupted"),
            )
        val initialCompleted =
            VoiceSession.Entry(
                "note",
                "00:15\nPromised guide for mom",
                call =
                    CallStamp(
                        id = "call-1",
                        pending = false,
                        interrupted = "Interrupted",
                        tasks = listOf(CallTaskRef(taskId, outcome = "submitted", playback = CallPlayback.Silent)),
                        journal = listOf(CallLine("owner", "Private raw transcript line")),
                    ),
            )

        File(voiceDir, "session-claude.json").writeText("""{"id":"sess-1","followKey":"fk-claude-1"}""")
        File(voiceDir, "transcript-claude.json").writeText(
            JSONArray()
                .put(pendingEntry.persisted())
                .put(interruptedEntry.persisted())
                .put(initialCompleted.persisted())
                .toString(),
        )

        val provider = AgentHubChatProvider({ null }, voiceDir, includeSummaries = true)
        val rawEntries = provider.readEntries("claude:sess-1")!!
        assertEquals(1, rawEntries.size)
        assertTrue(rawEntries.single().call!!.journal.isEmpty())

        val reader = TaskSourceReader(indexStore, provider, { _, _ -> Result.failure(IllegalStateException("unused")) }, null)
        val src = TaskSource("chat:claude", TaskSourceType.CHAT_SESSION, true, 1L, "claude", "Claude")
        val first = reader.read(src, 1000L, commit = true) as SourceReadOutcome.Available
        assertEquals(1, first.newRecords.size)
        val rec1 = first.newRecords.single()
        assertEquals("call_summary", rec1.role)
        assertEquals("Promised guide for mom", rec1.text)
        assertEquals(listOf(taskId), rec1.callTaskIds)
        assertEquals("submitted", rec1.callTaskOutcomes[taskId])
        assertFalse(rec1.toString().contains("Promised guide"))

        val updatedSameText =
            initialCompleted.copy(
                call = initialCompleted.call!!.copy(
                    tasks = listOf(CallTaskRef(taskId, outcome = CallState.Finished.wire, playback = CallPlayback.AfterCall)),
                ),
            )
        File(voiceDir, "transcript-claude.json").writeText(JSONArray().put(updatedSameText.persisted()).toString())

        val second = reader.read(first.source, 2000L, commit = true) as SourceReadOutcome.Available
        assertEquals(1, second.newRecords.size)
        val rec2 = second.newRecords.single()
        assertEquals(CallState.Finished.wire, rec2.callTaskOutcomes[taskId])
        assertNotEquals(rec1.fingerprint, rec2.fingerprint)

        val third = reader.read(second.source, 3000L, commit = true) as SourceReadOutcome.Available
        assertTrue(third.newRecords.isEmpty())
    }

    @Test
    fun rejectsForgedAndroidReferenceViaAddFileSourceAndUnscopedNativeRefs() {
        var fileReadCalled = false
        val reader =
            TaskSourceReader(
                indexStore = indexStore,
                chatProvider = { emptyList() },
                fileProvider = { _, _ ->
                    fileReadCalled = true
                    Result.success("should never be read")
                },
                context = null,
            )

        val forgedCal =
            TaskSource(
                sourceId = "file:android:calendar:7:0123456789abcdef",
                type = TaskSourceType.FILE,
                enabled = true,
                revision = 1L,
                reference = "android:calendar:7:0123456789abcdef",
                label = "calendar",
            )
        val forgedOutcome = reader.read(forgedCal, 1000L)
        assertTrue(forgedOutcome is SourceReadOutcome.Unavailable)
        assertEquals("forged_native_source", (forgedOutcome as SourceReadOutcome.Unavailable).reason)
        assertFalse(fileReadCalled)

        val unscopedCal =
            TaskSource(
                sourceId = "calendar:android:global",
                type = TaskSourceType.FILE,
                enabled = true,
                revision = 1L,
                reference = "android:calendar",
                label = "calendar",
            )
        val unscopedCalOutcome = reader.read(unscopedCal, 1000L)
        assertTrue(unscopedCalOutcome is SourceReadOutcome.Unavailable)
        assertEquals("calendar_scope_required", (unscopedCalOutcome as SourceReadOutcome.Unavailable).reason)

        val unscopedSms =
            TaskSource(
                sourceId = "messages:android-sms:global",
                type = TaskSourceType.FILE,
                enabled = true,
                revision = 1L,
                reference = "android:sms",
                label = "sms",
            )
        val unscopedSmsOutcome = reader.read(unscopedSms, 1000L)
        assertTrue(unscopedSmsOutcome is SourceReadOutcome.Unavailable)
        assertEquals("sms_scope_required", (unscopedSmsOutcome as SourceReadOutcome.Unavailable).reason)
        assertFalse(fileReadCalled)
        assertNotNull(forgedOutcome.source.lastCheckedAtMs)
        assertNull(forgedOutcome.source.events)
    }
}
