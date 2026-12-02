package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneBridgeHelpersTest {
    @Test
    fun urlSchemeFilterBlocksLocalFilesAndAllowsWebSchemes() {
        assertTrue(PhoneBridge.isAllowedUrlScheme("https://example.com"))
        assertTrue(PhoneBridge.isAllowedUrlScheme("http://example.com/a"))
        assertTrue(PhoneBridge.isAllowedUrlScheme("tg://resolve?domain=test"))
        assertTrue(PhoneBridge.isAllowedUrlScheme("tel:+79001234567"))
        assertTrue(PhoneBridge.isAllowedUrlScheme("mailto:test@example.com"))
        assertTrue(PhoneBridge.isAllowedUrlScheme("geo:55.75,37.61"))
        assertFalse(PhoneBridge.isAllowedUrlScheme("file:///etc/passwd"))
        assertFalse(PhoneBridge.isAllowedUrlScheme("content://sms/inbox"))
        assertFalse(PhoneBridge.isAllowedUrlScheme("javascript:alert(1)"))
        assertFalse(PhoneBridge.isAllowedUrlScheme("not-a-url"))
    }

    @Test
    fun calendarAddValidatesTimesAndLocation() {
        val req = PhoneBridge.parseCalendarAdd(listOf("add", "Синк", "1800000000", "1800003600", "Zoom"))
        assertEquals("Синк", req?.title)
        assertEquals(1800000000L, req?.startSec)
        assertEquals(1800003600L, req?.endSec)
        assertEquals("Zoom", req?.location)
        assertEquals(null, PhoneBridge.parseCalendarAdd(listOf("add", "", "100", "200")))
        assertEquals(null, PhoneBridge.parseCalendarAdd(listOf("add", "Bad", "200", "100")))
        assertEquals(null, PhoneBridge.parseCalendarAdd(listOf("add", "Bad", "0", "100")))
    }

    @Test
    fun volumeArgsValidateStreamAndRange() {
        assertEquals("media" to 50, PhoneBridge.parseVolumeArgs(listOf("music", "50")))
        assertEquals("media" to 0, PhoneBridge.parseVolumeArgs(listOf("media", "0")))
        assertEquals("alarm" to 100, PhoneBridge.parseVolumeArgs(listOf("alarm", "100")))
        assertEquals("call" to 70, PhoneBridge.parseVolumeArgs(listOf("call", "70")))
        assertEquals(null, PhoneBridge.parseVolumeArgs(listOf("music", "101")))
        assertEquals(null, PhoneBridge.parseVolumeArgs(listOf("music", "-1")))
        assertEquals(null, PhoneBridge.parseVolumeArgs(listOf("unknown", "10")))
    }

    @Test
    fun limitParserAcceptsRangeAndRejectsGarbage() {
        assertEquals(20, PhoneBridge.parseOptionalLimit("20"))
        assertEquals(null, PhoneBridge.parseOptionalLimit(null))
        assertEquals(-1, PhoneBridge.parseOptionalLimit("abc"))
        assertEquals(-1, PhoneBridge.parseOptionalLimit("0"))
        assertEquals(-1, PhoneBridge.parseOptionalLimit("201"))
    }
}
