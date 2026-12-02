package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ShizukuContractTest {
    @Test
    fun truncatesOversizedShellOutputAtLimit() {
        val big = "a".repeat(300_000)
        val (out, truncated) = ShizukuContract.truncate(big, maxBytes = 262_144)
        assertTrue(truncated)
        assertTrue(out.toByteArray().size <= 262_144)

        val small = "hello"
        val (same, notTruncated) = ShizukuContract.truncate(small, maxBytes = 262_144)
        assertFalse(notTruncated)
        assertEquals("hello", same)
    }

    @Test
    fun clampsTimeoutWithinScriptCeiling() {
        assertEquals(30_000L, ShizukuContract.clampTimeoutMs(null))
        assertEquals(1_000L, ShizukuContract.clampTimeoutMs(0))
        assertEquals(15_000L, ShizukuContract.clampTimeoutMs(15))
        assertEquals(110_000L, ShizukuContract.clampTimeoutMs(999))
    }

    @Test
    fun fossManifestProtectsShizukuProviderWithInteractAcrossUsersFull() {
        val manifest = File("src/foss/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("rikka.shizuku.ShizukuProvider"))
        assertTrue(manifest.contains("""android:permission="android.permission.INTERACT_ACROSS_USERS_FULL""""))
    }
}
