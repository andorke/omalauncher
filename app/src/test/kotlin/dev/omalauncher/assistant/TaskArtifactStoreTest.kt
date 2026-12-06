package dev.omalauncher.assistant

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.io.path.createTempDirectory

class TaskArtifactStoreTest {
    private lateinit var tempDir: File
    private lateinit var store: TaskArtifactStore

    @Before
    fun setUp() {
        tempDir = createTempDirectory("task-artifact-test").toFile()
        store = TaskArtifactStore(tempDir)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun writesAndReadsMarkdownTextAndJsonOutsideRootfs() {
        val md = store.writeArtifact("task-1", "run-1", "Summary Draft", ArtifactKind.MARKDOWN, "# Hello\nWorld", nowMs = 1000L)
        assertTrue(md is ArtifactWriteResult.Written)
        val mdRef = (md as ArtifactWriteResult.Written).ref
        assertEquals("task-1/run-1/Summary-Draft.md", mdRef.relativePath)
        assertEquals("text/markdown", mdRef.mimeType)
        assertEquals("# Hello\nWorld", store.readArtifactText(mdRef))

        val txt = store.writeArtifact("task-1", "run-1", "notes.txt", ArtifactKind.TEXT, "plain text", nowMs = 1001L)
        assertTrue(txt is ArtifactWriteResult.Written)
        assertEquals("plain text", store.readArtifactText((txt as ArtifactWriteResult.Written).ref))

        val json = store.writeArtifact("task-1", "run-1", "data.json", ArtifactKind.JSON, "{\"ok\":true}", nowMs = 1002L)
        assertTrue(json is ArtifactWriteResult.Written)
        assertEquals("{\"ok\":true}", store.readArtifactText((json as ArtifactWriteResult.Written).ref))

        val badJson = store.writeArtifact("task-1", "run-1", "bad.json", ArtifactKind.JSON, "{broken", nowMs = 1003L)
        assertTrue(badJson is ArtifactWriteResult.Rejected)

        val fakeRootfs = File(tempDir, "arch").apply { mkdirs() }
        fakeRootfs.deleteRecursively()
        assertEquals("# Hello\nWorld", store.readArtifactText(mdRef))
    }

    @Test
    fun rejectsTraversalSymlinksAndOversizedPayloads() {
        val traversal1 = store.writeArtifact("task-1", "run-1", "../../etc/passwd", ArtifactKind.TEXT, "x", nowMs = 1000L)
        assertTrue(traversal1 is ArtifactWriteResult.Rejected)

        val traversal2 = store.writeArtifact("../escape", "run-1", "a.txt", ArtifactKind.TEXT, "x", nowMs = 1000L)
        assertTrue(traversal2 is ArtifactWriteResult.Rejected)

        val oversized =
            store.writeArtifact(
                "task-1",
                "run-1",
                "big.txt",
                ArtifactKind.TEXT,
                "a".repeat(RunBudget.DEFAULT_MAX_ARTIFACT_BYTES + 1),
                nowMs = 1000L,
            )
        assertTrue(oversized is ArtifactWriteResult.Rejected)

        val externalTarget = File(tempDir, "source-original.txt").apply { writeText("original") }
        val runDir = File(File(store.resultsRoot, "task-sym"), "run-1").apply { mkdirs() }
        val linkFile = File(runDir, "draft.txt")
        Files.createSymbolicLink(linkFile.toPath(), externalTarget.toPath())

        val symWrite = store.writeArtifact("task-sym", "run-1", "draft.txt", ArtifactKind.TEXT, "overwrite", nowMs = 1000L)
        assertTrue(symWrite is ArtifactWriteResult.Rejected)
        assertEquals("original", externalTarget.readText())

        val fakeRef =
            TaskArtifactRef(
                artifactId = "x",
                runId = "run-1",
                relativePath = "task-sym/run-1/draft.txt",
                mimeType = "text/plain",
                kind = ArtifactKind.TEXT,
                sizeBytes = 8L,
                sha256 = "x",
                createdAtMs = 1000L,
            )
        assertNull(store.readArtifactText(fakeRef))

        store.deleteTaskArtifacts("task-sym")
        assertTrue("deleting symlinked task dir must never delete external source", externalTarget.exists())
        assertEquals("original", externalTarget.readText())
    }

    @Test
    fun scansArtifactsForCrashRecovery() {
        val res = store.writeArtifact("task-rec", "run-9", "report.md", ArtifactKind.MARKDOWN, "Report body", nowMs = 1000L)
        assertTrue(res is ArtifactWriteResult.Written)
        val scanned = store.scanRunArtifacts("task-rec", "run-9")
        assertEquals(1, scanned.size)
        assertNotNull(store.resolveSafe(scanned.single()))
        assertEquals("task-rec/run-9/report.md", scanned.single().relativePath)
        assertFalse(scanned.single().sha256.isBlank())
    }
}
