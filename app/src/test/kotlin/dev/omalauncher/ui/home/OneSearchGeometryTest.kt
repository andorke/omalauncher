package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OneSearchGeometryTest {
    @Test fun computeLaunchRectCombinesWindowAndRootBounds() {
        val rect = computeLaunchRect(12.4f, 40.6f, 92.2f, 120.8f, windowOffsetX = 10, windowOffsetY = 24)
        assertEquals(22, rect.left)
        assertEquals(65, rect.top)
        assertEquals(102, rect.right)
        assertEquals(145, rect.bottom)
    }

    @Test fun wallpaperOffsetThrottleSkipsNoiseAndFlushesOnSettle() {
        assertTrue(shouldSendWallpaperOffset(0.5f, Float.NaN, nowMs = 100L, lastSentMs = 0L, scrolling = true))
        assertFalse(shouldSendWallpaperOffset(0.501f, 0.5f, nowMs = 120L, lastSentMs = 100L, scrolling = true))
        assertFalse(shouldSendWallpaperOffset(0.52f, 0.5f, nowMs = 108L, lastSentMs = 100L, scrolling = true))
        assertTrue(shouldSendWallpaperOffset(0.52f, 0.5f, nowMs = 120L, lastSentMs = 100L, scrolling = true))
        assertTrue(shouldSendWallpaperOffset(0.501f, 0.5f, nowMs = 105L, lastSentMs = 100L, scrolling = false))
        assertFalse(shouldSendWallpaperOffset(0.5001f, 0.5f, nowMs = 200L, lastSentMs = 100L, scrolling = false))
    }
}
