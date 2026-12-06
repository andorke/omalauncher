package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeckLinksTest {
    @Test
    fun htmlLinksAcceptAbsoluteAndRelativePathsWithSpaces() {
        val links =
            mapOf(
                "file:///root/project/a%20b+.html" to "/root/project/a b+.html",
                "file://localhost/root/project/a%20b.HTM" to "/root/project/a b.HTM",
                "file:./a%20b.htm" to "./a b.htm",
                "./previews/a%20b.html" to "./previews/a b.html",
                "Release notes.html" to "Release notes.html",
            )
        for ((link, path) in links) {
            assertEquals(link, DeckLinkTarget.Local(path, null), classifyDeckLink(link))
        }
    }

    @Test
    fun htmlLinksKeepTheQueryAndFragmentSeparateFromTheFileName() {
        assertEquals(
            DeckLinkTarget.Local("report#1.html", null, "?draft=1#summary"),
            classifyDeckLink("report%231.html?draft=1#summary"),
        )
        assertEquals(DeckLinkTarget.Web("https://example.com/report.html"), classifyDeckLink("https://example.com/report.html"))
    }

    @Test
    fun relativeHtmlLinksTryTheAgentWorkingDirectoryBeforeGuestHome() {
        val cwd = "/root/workspace"
        assertEquals(listOf("$cwd/a b.html", "/root/a b.html"), DeckLinkTarget.Local("./a b.html", null).guestPaths(cwd))
        assertEquals(listOf("/root/a.html"), DeckLinkTarget.Local("~/a.html", null).guestPaths(cwd))
        assertEquals(listOf("/tmp/a.html"), DeckLinkTarget.Local("/tmp/a.html", null).guestPaths(cwd))
        assertEquals(listOf("/root/a.md"), DeckLinkTarget.Local("./a.md", null).guestPaths(cwd))
    }

    @Test
    fun detectsHtmlFromTheAttachmentNameOrMimeType() {
        assertTrue(isDeckHtmlFile("report.HTM", "application/octet-stream"))
        assertTrue(isDeckHtmlFile("report.html"))
        assertTrue(isDeckHtmlFile(null, "Text/HTML; charset=UTF-8"))
        assertFalse(isDeckHtmlFile("report.html.txt", "text/plain"))
    }

    @Test
    fun htmlAttachmentsStayOutOfTheImageGallery() {
        assertFalse(isImageFilePart("text/html", "file:///root/report", "report.png"))
        assertFalse(isImageFilePart("image/png", "file:///root/report.html", null))
        assertTrue(isImageFilePart("image/png", "file:///root/photo.png", null))
    }
}
