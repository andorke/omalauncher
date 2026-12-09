package dev.omalauncher.linux

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.path.createTempDirectory

class GigaChatStoreTest {
    private fun testCipher(): SecretCipher {
        val key = KeyGenerator.getInstance("AES").apply { init(256, SecureRandom()) }.generateKey()
        return object : SecretCipher {
            override fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
                val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
                return iv to c.doFinal(plaintext)
            }

            override fun decrypt(
                iv: ByteArray,
                ciphertext: ByteArray,
            ): ByteArray {
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                return c.doFinal(ciphertext)
            }
        }
    }

    @Test
    fun defaultsDisabledWhenFilesAbsent() {
        val dir = createTempDirectory("gc-store-empty").toFile()
        try {
            val store = GigaChatStore(dir, testCipher())
            val settings = store.loadSettings()
            assertFalse(settings.enabled)
            assertEquals(GigaChatContour.PROD, settings.contour)
            assertEquals(GigaChatCatalog.DEFAULT_MODEL, settings.defaultModel)
            assertTrue(settings.setAsDefault)
            assertFalse(store.hasCredentials())
            assertNull(store.loadCredentials())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun settingsAndEncryptedCredentialsRoundTripWithoutPlaintextOnDisk() {
        val dir = createTempDirectory("gc-store-rt").toFile()
        try {
            val store = GigaChatStore(dir, testCipher())
            val savedSettings =
                GigaChatSettings(
                    enabled = true,
                    contour = GigaChatContour.IFT,
                    defaultModel = GigaChatCatalog.SMALL_MODEL,
                    setAsDefault = false,
                )
            store.saveSettings(savedSettings)
            store.saveCredentials(GigaChatCredentials("prompt_user_1", "s3cr3t_p@ss"))

            assertEquals(savedSettings, store.loadSettings())
            assertTrue(store.hasCredentials())
            assertEquals(GigaChatCredentials("prompt_user_1", "s3cr3t_p@ss"), store.loadCredentials())

            val rawAuth = File(dir, GigaChatStore.AUTH_FILE).readText()
            assertFalse(rawAuth.contains("prompt_user_1"))
            assertFalse(rawAuth.contains("s3cr3t_p@ss"))
            assertEquals(GigaChatStore.SCHEMA_VERSION, JSONObject(rawAuth).getInt("v"))

            store.clearCredentials()
            assertFalse(store.hasCredentials())
            assertNull(store.loadCredentials())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptedAuthFileReturnsNullSafely() {
        val dir = createTempDirectory("gc-store-corrupt").toFile()
        try {
            File(dir, GigaChatStore.AUTH_FILE).writeText("{not-json")
            val store = GigaChatStore(dir, testCipher())
            assertNull(store.loadCredentials())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun debugStagingImportsEncryptsAndDeletesStagingFile() {
        val storage = createTempDirectory("gc-ctrl-storage").toFile()
        val guestHome = createTempDirectory("gc-ctrl-home").toFile()
        try {
            val staging = File(storage, GigaChatController.DEBUG_STAGING_FILE)
            staging.writeText(
                JSONObject()
                    .put("login", "prompt_dbg")
                    .put("password", "dbg_pass_123")
                    .put("contour", "ift")
                    .put("defaultModel", GigaChatCatalog.DEFAULT_MODEL)
                    .put("enabled", true)
                    .toString(),
            )

            val releaseController =
                GigaChatController(
                    storageDir = storage,
                    guestHomeProvider = { guestHome },
                    isLinuxReady = { true },
                    rootCaPem = null,
                    debugImportEnabled = false,
                    cipher = testCipher(),
                )
            releaseController.load()
            assertTrue(staging.exists())
            assertFalse(releaseController.hasCredentials)

            val cipher = testCipher()
            val debugController =
                GigaChatController(
                    storageDir = storage,
                    guestHomeProvider = { guestHome },
                    isLinuxReady = { true },
                    rootCaPem = null,
                    debugImportEnabled = true,
                    cipher = cipher,
                )
            try {
                debugController.onLinuxReady()
                assertFalse(staging.exists())
                assertTrue(debugController.hasCredentials)
                assertEquals("prompt_dbg", debugController.savedLogin)
                assertTrue(debugController.settings.enabled)
                assertEquals(GigaChatContour.IFT, debugController.settings.contour)
                assertTrue(debugController.bridgeRunning)
                assertEquals(2, debugController.bridgeEnv().size)
                val synced = File(guestHome, OpenCodeConfigSync.REL_PATH)
                assertTrue(synced.isFile)
                assertNotNull(JSONObject(synced.readText()).getJSONObject("provider").optJSONObject("gigachat"))
            } finally {
                debugController.stop()
            }
        } finally {
            storage.deleteRecursively()
            guestHome.deleteRecursively()
        }
    }
}
