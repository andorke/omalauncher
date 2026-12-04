package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.io.path.createTempDirectory

class DeckAttachmentStoreTest {
    @Test
    fun formatsPromptWithAttachmentsEvenWhenUserTextIsEmpty() {
        val img =
            DeckAttachment.Image(
                id = "a1",
                hostFile = File("/tmp/photo.jpg"),
                guestPath = "/root/.cache/omalauncher/attachments/photo.jpg",
                displayName = "photo.jpg",
                mime = "image/jpeg",
                sizeBytes = 120_000L,
            )
        val doc =
            DeckAttachment.FileItem(
                id = "a2",
                hostFile = File("/tmp/report.pdf"),
                guestPath = "/root/.cache/omalauncher/attachments/report.pdf",
                displayName = "report.pdf",
                mime = "application/pdf",
                sizeBytes = 420_000L,
            )

        val onlyImage = formatPromptWithAttachments("", listOf(img))
        assertTrue(onlyImage.contains(img.guestPath))

        val combined = formatPromptWithAttachments("разбери оба файла", listOf(doc, img))
        assertTrue(combined.contains("разбери оба файла"))
        assertTrue(combined.contains(doc.guestPath))
        assertTrue(combined.contains(img.guestPath))
        assertTrue(combined.contains("report.pdf"))
    }

    @Test
    fun enforcesSizeLimitPrunesCacheAndListsRecentGuestFiles() {
        val dir = createTempDirectory("deck-attach-test").toFile()
        try {
            val okOut = File(dir, "small.bin")
            val ok = copyStreamBounded(ByteArrayInputStream(ByteArray(128)), okOut, maxBytes = 256L)
            assertTrue(ok is AttachmentCopyResult.Saved && ok.bytes == 128L)
            assertTrue(okOut.isFile)

            val bigOut = File(dir, "big.bin")
            val big = copyStreamBounded(ByteArrayInputStream(ByteArray(512)), bigOut, maxBytes = 256L)
            assertEquals(AttachmentCopyResult.TooLarge, big)
            assertFalse(bigOut.exists())

            val cache = File(dir, "cache").apply { mkdirs() }
            for (i in 1..5) {
                val f = File(cache, "f$i.dat").apply { writeBytes(byteArrayOf(i.toByte())) }
                f.setLastModified(1000L * i)
            }
            pruneOldAttachmentFiles(cache, maxFiles = 3)
            val kept = cache.listFiles()?.map { it.name }?.sorted().orEmpty()
            assertEquals(listOf("f3.dat", "f4.dat", "f5.dat"), kept)

            val home = File(dir, "home").apply { mkdirs() }
            File(home, ".hidden").writeText("skip")
            val oldFile = File(home, "old.txt").apply { writeText("old"); setLastModified(1000L) }
            val dl = File(home, "Downloads").apply { mkdirs() }
            val newFile = File(dl, "fresh.pdf").apply { writeText("new"); setLastModified(5000L) }
            val recent = listRecentGuestFiles(home, limit = 10)
            assertEquals(listOf(newFile, oldFile), recent)
        } finally {
            dir.deleteRecursively()
        }
    }
}
