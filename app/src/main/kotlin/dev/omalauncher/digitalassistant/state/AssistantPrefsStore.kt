package dev.omalauncher.digitalassistant.state

import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

class AssistantPrefsStore(
    private val file: File,
) {
    @Volatile
    var readOnly: Boolean = false
        private set

    fun load(): AssistantPrefs {
        if (!file.exists()) {
            readOnly = false
            return AssistantPrefs()
        }
        val text = runCatching { file.readText() }.getOrNull()
        if (text.isNullOrBlank()) {
            readOnly = false
            return AssistantPrefs()
        }
        val detectedVersion = detectSchemaVersion(text)
        if (detectedVersion != null && detectedVersion > CURRENT_VERSION) {
            readOnly = true
            return AssistantPrefs()
        }
        readOnly = false
        val json = Versioned.read(text, CURRENT_VERSION) { from, data ->
            when (from) {
                0 -> data
                1 -> (data as JSONObject).put("voiceCall", true)
                else -> error("Unsupported schema")
            }
        } as? JSONObject ?: return AssistantPrefs()
        val lastDock = DockEdge.fromId(json.optString(KEY_LAST_DOCK))
        val rawSide = DockEdge.fromId(json.optString(KEY_LAST_SIDE_EDGE, DockEdge.Right.id))
        val lastSide = if (rawSide == DockEdge.Left) DockEdge.Left else DockEdge.Right
        return AssistantPrefs(
            voiceCall = json.optBoolean("voiceCall", true),
            alwaysOn = json.optBoolean(KEY_ALWAYS_ON, true),
            lastDock = lastDock,
            lastSideEdge = lastSide,
            dockYFraction = json.optDouble(KEY_DOCK_Y_FRACTION, 0.42).toFloat().coerceIn(0.15f, 0.85f),
            attachScreenContext = json.optBoolean(KEY_ATTACH_SCREEN_CONTEXT, true),
            hapticsEnabled = json.optBoolean(KEY_HAPTICS_ENABLED, true),
            activationRipple = json.optBoolean(KEY_ACTIVATION_RIPPLE, true),
        )
    }

    fun save(prefs: AssistantPrefs): Boolean {
        if (readOnly) return false
        val data = JSONObject()
            .put("voiceCall", prefs.voiceCall)
            .put(KEY_ALWAYS_ON, prefs.alwaysOn)
            .put(KEY_LAST_DOCK, prefs.lastDock.id)
            .put(KEY_LAST_SIDE_EDGE, if (prefs.lastSideEdge == DockEdge.Left) DockEdge.Left.id else DockEdge.Right.id)
            .put(KEY_DOCK_Y_FRACTION, prefs.dockYFraction.coerceIn(0.15f, 0.85f).toDouble())
            .put(KEY_ATTACH_SCREEN_CONTEXT, prefs.attachScreenContext)
            .put(KEY_HAPTICS_ENABLED, prefs.hapticsEnabled)
            .put(KEY_ACTIVATION_RIPPLE, prefs.activationRipple)
        file.parentFile?.mkdirs()
        Versioned.writeFile(file, CURRENT_VERSION, data)
        return true
    }

    private fun detectSchemaVersion(text: String): Int? =
        runCatching {
            val root = JSONTokener(text).nextValue() as? JSONObject ?: return null
            if (root.has("v") && root.has("data")) root.getInt("v") else 0
        }.getOrNull()

    companion object {
        const val CURRENT_VERSION = 2
        const val FILE_NAME = "digital-assistant.json"

        private const val KEY_ALWAYS_ON = "alwaysOn"
        private const val KEY_LAST_DOCK = "lastDock"
        private const val KEY_LAST_SIDE_EDGE = "lastSideEdge"
        private const val KEY_DOCK_Y_FRACTION = "dockYFraction"
        private const val KEY_ATTACH_SCREEN_CONTEXT = "attachScreenContext"
        private const val KEY_HAPTICS_ENABLED = "hapticsEnabled"
        private const val KEY_ACTIVATION_RIPPLE = "activationRipple"
    }
}
