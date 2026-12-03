package dev.omalauncher.system

import kotlinx.coroutines.runBlocking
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

    @Test
    fun classifiesShizukuStatesIncludingApiV23Desync() {
        assertEquals(
            ShizukuState.UNAVAILABLE,
            ShizukuContract.classify(available = false, installed = true, binderAlive = true, preV11 = false, shizukuGranted = true, apiV23Granted = true),
        )
        assertEquals(
            ShizukuState.NOT_INSTALLED,
            ShizukuContract.classify(available = true, installed = false, binderAlive = false, preV11 = false, shizukuGranted = false, apiV23Granted = false),
        )
        assertEquals(
            ShizukuState.NOT_RUNNING,
            ShizukuContract.classify(available = true, installed = true, binderAlive = false, preV11 = false, shizukuGranted = false, apiV23Granted = true),
        )
        assertEquals(
            ShizukuState.PRE_V11,
            ShizukuContract.classify(available = true, installed = true, binderAlive = true, preV11 = true, shizukuGranted = false, apiV23Granted = true),
        )
        assertEquals(
            ShizukuState.READY,
            ShizukuContract.classify(available = true, installed = true, binderAlive = true, preV11 = false, shizukuGranted = true, apiV23Granted = true),
        )
        assertEquals(
            ShizukuState.PERMISSION_DESYNC,
            ShizukuContract.classify(available = true, installed = true, binderAlive = true, preV11 = false, shizukuGranted = false, apiV23Granted = true),
        )
        assertEquals(
            ShizukuState.PERMISSION_REQUIRED,
            ShizukuContract.classify(available = true, installed = true, binderAlive = true, preV11 = false, shizukuGranted = false, apiV23Granted = false),
        )
    }

    @Test
    fun denialMessagesDistinguishDesyncFromNotRunningAndMissingPermission() {
        val desync = ShizukuContract.denialMessage(ShizukuState.PERMISSION_DESYNC)
        val missing = ShizukuContract.denialMessage(ShizukuState.PERMISSION_REQUIRED)
        val stopped = ShizukuContract.denialMessage(ShizukuState.NOT_RUNNING)
        val uninstalled = ShizukuContract.denialMessage(ShizukuState.NOT_INSTALLED)

        assertTrue(desync.contains("API_V23"))
        assertTrue(desync.contains("Shizuku"))
        assertTrue(missing.contains("Settings > Permissions > Shizuku"))
        assertTrue(stopped.contains("isn't running"))
        assertTrue(uninstalled.contains("isn't installed"))
    }

    @Test
    fun requestsPermissionDialogOnlyWhenBinderAliveAndNoRationale() {
        assertTrue(ShizukuContract.shouldRequestPermissionDialog(ShizukuState.PERMISSION_REQUIRED, rationale = false))
        assertTrue(ShizukuContract.shouldRequestPermissionDialog(ShizukuState.PERMISSION_DESYNC, rationale = false))
        assertFalse(ShizukuContract.shouldRequestPermissionDialog(ShizukuState.PERMISSION_REQUIRED, rationale = true))
        assertFalse(ShizukuContract.shouldRequestPermissionDialog(ShizukuState.PERMISSION_DESYNC, rationale = true))
        assertFalse(ShizukuContract.shouldRequestPermissionDialog(ShizukuState.NOT_RUNNING, rationale = false))
        assertFalse(ShizukuContract.shouldRequestPermissionDialog(ShizukuState.NOT_INSTALLED, rationale = false))
        assertFalse(ShizukuContract.shouldRequestPermissionDialog(ShizukuState.READY, rationale = false))
    }

    @Test
    fun awaitsStateRecoversFromColdStartBinderAndAttachRace() =
        runBlocking {
            var checks = 0
            val result =
                ShizukuContract.awaitState(
                    maxAttempts = 4,
                    delayStep = {},
                    probe = {
                        checks++
                        when (checks) {
                            1 -> ShizukuState.NOT_RUNNING to false
                            2 -> ShizukuState.PERMISSION_REQUIRED to true
                            else -> ShizukuState.READY to false
                        }
                    },
                )
            assertEquals(ShizukuState.READY, result)
            assertEquals(3, checks)
        }

    @Test
    fun awaitsStateStopsImmediatelyOnStablePermissionDenied() =
        runBlocking {
            var checks = 0
            val result =
                ShizukuContract.awaitState(
                    maxAttempts = 4,
                    delayStep = {},
                    probe = {
                        checks++
                        ShizukuState.PERMISSION_DESYNC to false
                    },
                )
            assertEquals(ShizukuState.PERMISSION_DESYNC, result)
            assertEquals(1, checks)
        }
}
