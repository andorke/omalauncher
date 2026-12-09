package dev.omalauncher.linux

import dev.omalauncher.upgrade.writeAtomically
import org.json.JSONObject
import java.io.File

object OpenCodeConfigSync {
    const val REL_PATH = ".config/opencode/opencode.json"
    const val ENV_URL = "OMALAUNCHER_GIGACHAT_URL"
    const val ENV_TOKEN = "OMALAUNCHER_GIGACHAT_TOKEN"

    fun sync(
        home: File,
        settings: GigaChatSettings,
    ): Result<Boolean> =
        runCatching {
            val target = File(home, REL_PATH)
            if (!settings.enabled && !target.isFile) return@runCatching false
            val existingText = target.takeIf { it.isFile }?.readText(Charsets.UTF_8)
            val root =
                if (existingText.isNullOrBlank()) {
                    defaultBaseJson()
                } else {
                    JSONObject(existingText)
                }
            val before = root.toString()
            applyToJson(root, settings)
            val after = root.toString()
            if (existingText != null && before == after) return@runCatching false
            val formatted = root.toString(2) + "\n"
            writeAtomically(target, formatted.toByteArray(Charsets.UTF_8))
            true
        }

    internal fun applyToJson(
        root: JSONObject,
        settings: GigaChatSettings,
    ) {
        if (settings.enabled) {
            if (!root.has("\$schema")) root.put("\$schema", "https://opencode.ai/config.json")
            if (!root.has("theme")) root.put("theme", "system")
            if (!root.has("autoupdate")) root.put("autoupdate", false)
            val providers = root.optJSONObject("provider") ?: JSONObject().also { root.put("provider", it) }
            providers.put(GigaChatCatalog.PROVIDER_ID, buildProviderJson())
            if (settings.setAsDefault) {
                val modelId = GigaChatCatalog.normalizeModel(settings.defaultModel)
                root.put("model", "${GigaChatCatalog.PROVIDER_ID}/$modelId")
                root.put("small_model", "${GigaChatCatalog.PROVIDER_ID}/${GigaChatCatalog.SMALL_MODEL}")
            }
        } else {
            val providers = root.optJSONObject("provider")
            if (providers != null) {
                providers.remove(GigaChatCatalog.PROVIDER_ID)
                if (providers.length() == 0) root.remove("provider")
            }
            if (root.optString("model").startsWith("${GigaChatCatalog.PROVIDER_ID}/")) {
                root.remove("model")
            }
            if (root.optString("small_model").startsWith("${GigaChatCatalog.PROVIDER_ID}/")) {
                root.remove("small_model")
            }
        }
    }

    private fun buildProviderJson(): JSONObject {
        val options =
            JSONObject()
                .put("baseURL", "{env:$ENV_URL}")
                .put("apiKey", "{env:$ENV_TOKEN}")
        val models = JSONObject()
        for (spec in GigaChatCatalog.MODELS) {
            val entry =
                JSONObject()
                    .put("name", spec.displayName)
                    .put(
                        "limit",
                        JSONObject()
                            .put("context", spec.contextTokens)
                            .put("output", spec.outputTokens),
                    )
            if (spec.reasoning) {
                entry.put("reasoning", true)
            }
            if (spec.variants.isNotEmpty()) {
                val variants = JSONObject()
                for (variant in spec.variants) {
                    variants.put(variant, JSONObject().put("reasoningEffort", variant))
                }
                entry.put("variants", variants)
            }
            models.put(spec.id, entry)
        }
        return JSONObject()
            .put("npm", "@ai-sdk/openai-compatible")
            .put("name", "GigaChat")
            .put("options", options)
            .put("models", models)
    }

    private fun defaultBaseJson(): JSONObject =
        JSONObject()
            .put("\$schema", "https://opencode.ai/config.json")
            .put("theme", "system")
            .put("autoupdate", false)
}
