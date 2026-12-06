package dev.omalauncher.assistant

import dev.omalauncher.voice.VoiceSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
