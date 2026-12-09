package dev.omalauncher.linux

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class OpenCodeConfigSyncTest {
    @Test
    fun mergesProviderWithoutTouchingExistingUserConfig() {
        val home = createTempDirectory("oc-sync-merge").toFile()
        try {
            val file = File(home, OpenCodeConfigSync.REL_PATH)
            file.parentFile?.mkdirs()
            file.writeText(
                """
                {
                  "theme": "custom",
                  "autoupdate": false,
                  "mcp": {
                    "mattermost": { "type": "local" }
                  },
                  "provider": {
                    "ollama": { "name": "Ollama" }
                  },
                  "model": "ollama/qwen"
                }
                """.trimIndent(),
            )

            val res = OpenCodeConfigSync.sync(home, GigaChatSettings(enabled = true, setAsDefault = true))
            assertTrue(res.isSuccess)
            assertTrue(res.getOrThrow())

            val parsed = JSONObject(file.readText())
            assertEquals("custom", parsed.getString("theme"))
            assertTrue(parsed.getJSONObject("mcp").has("mattermost"))
            assertTrue(parsed.getJSONObject("provider").has("ollama"))
            val gc = parsed.getJSONObject("provider").getJSONObject("gigachat")
            assertEquals("@ai-sdk/openai-compatible", gc.getString("npm"))
            assertEquals("{env:${OpenCodeConfigSync.ENV_URL}}", gc.getJSONObject("options").getString("baseURL"))
            assertEquals("{env:${OpenCodeConfigSync.ENV_TOKEN}}", gc.getJSONObject("options").getString("apiKey"))
            val m708 = gc.getJSONObject("models").getJSONObject(GigaChatCatalog.DEFAULT_MODEL)
            assertTrue(m708.getBoolean("reasoning"))
            assertEquals("off", m708.getJSONObject("variants").getJSONObject("off").getString("reasoningEffort"))
            assertEquals("gigachat/${GigaChatCatalog.DEFAULT_MODEL}", parsed.getString("model"))
            assertEquals("gigachat/${GigaChatCatalog.SMALL_MODEL}", parsed.getString("small_model"))

            val disable = OpenCodeConfigSync.sync(home, GigaChatSettings(enabled = false))
            assertTrue(disable.isSuccess)
            val afterDisable = JSONObject(file.readText())
            assertFalse(afterDisable.getJSONObject("provider").has("gigachat"))
            assertTrue(afterDisable.getJSONObject("provider").has("ollama"))
            assertFalse(afterDisable.has("model"))
            assertFalse(afterDisable.has("small_model"))
            assertTrue(afterDisable.getJSONObject("mcp").has("mattermost"))
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun preservesUserModelWhenSetAsDefaultIsFalse() {
        val home = createTempDirectory("oc-sync-nodef").toFile()
        try {
            val file = File(home, OpenCodeConfigSync.REL_PATH)
            file.parentFile?.mkdirs()
            file.writeText("""{"model":"anthropic/claude"}""")

            val res = OpenCodeConfigSync.sync(home, GigaChatSettings(enabled = true, setAsDefault = false))
            assertTrue(res.isSuccess)
            val parsed = JSONObject(file.readText())
            assertEquals("anthropic/claude", parsed.getString("model"))
            assertFalse(parsed.has("small_model"))
            assertTrue(parsed.getJSONObject("provider").has("gigachat"))

            OpenCodeConfigSync.sync(home, GigaChatSettings(enabled = false))
            val afterDisable = JSONObject(file.readText())
            assertEquals("anthropic/claude", afterDisable.getString("model"))
            assertFalse(afterDisable.has("provider"))
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun disabledWithoutExistingFileDoesNotCreateFileAndCorruptJsonIsNotOverwritten() {
        val home = createTempDirectory("oc-sync-guard").toFile()
        try {
            val target = File(home, OpenCodeConfigSync.REL_PATH)
            val noop = OpenCodeConfigSync.sync(home, GigaChatSettings(enabled = false))
            assertTrue(noop.isSuccess)
            assertFalse(noop.getOrThrow())
            assertFalse(target.exists())

            target.parentFile?.mkdirs()
            target.writeText("{corrupted")
            val failed = OpenCodeConfigSync.sync(home, GigaChatSettings(enabled = true))
            assertTrue(failed.isFailure)
            assertEquals("{corrupted", target.readText())
        } finally {
            home.deleteRecursively()
        }
    }
}
