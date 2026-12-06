package dev.omalauncher.appwidgets

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.widgets.Screen
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class NativeWidgetRecord(
    val key: String,
    val id: Int,
    val provider: String,
    val profile: Long,
    val label: String,
    val removing: Boolean = false,
)

enum class NativeWidgetStage { Allocated, Binding, Configuring, Placing }

data class NativeWidgetAttempt(
    val record: NativeWidgetRecord,
    val screen: Screen,
    val page: Int,
    val configure: Boolean,
    val stage: NativeWidgetStage = NativeWidgetStage.Allocated,
    val launched: Boolean = false,
    val reconfigure: Boolean = false,
    val replacing: String? = null,
    val requestCode: Int = 0,
)

class NativeWidgetStore(private val file: File) {
    private val saved = Versioned.readFile(file, 1)
    val canReconcile get() = saved == null && !file.exists() || saved?.optJSONArray("entries")?.length() == entries.size
    private var nextRequest = saved?.optInt("nextRequest", 1024) ?: 1024
    val entries = mutableStateListOf<NativeWidgetRecord>().apply {
        addAll(saved?.optJSONArray("entries")?.mapObjects(::record).orEmpty().distinctBy { it.key })
    }
    private var attempt by mutableStateOf(saved?.optJSONObject("pending")?.let { runCatching { pending(it) }.getOrNull() })
    var pending: NativeWidgetAttempt?
        get() = attempt
        set(value) {
            attempt = value
            save()
        }

    var onChanged: () -> Unit = {}

    fun requestCode(): Int {
        val code = nextRequest
        nextRequest = if (code >= 65534) 1024 else code + 1
        save()
        return code
    }

    fun put(record: NativeWidgetRecord) {
        require(record.key.startsWith("android-widget:") && record.id >= 0)
        require(record.id == 0 || entries.none { it.id == record.id && it.key != record.key })
        val index = entries.indexOfFirst { it.key == record.key }
        if (index < 0) entries += record else entries[index] = record
        save()
    }

    fun reference(key: String) {
        if (key.startsWith("android-widget:") && entries.none { it.key == key }) put(NativeWidgetRecord(key, 0, "", 0, ""))
    }

    fun markRemoving(key: String) {
        entries.firstOrNull { it.key == key }?.let { put(it.copy(removing = true)) }
    }

    fun remove(key: String) {
        if (entries.removeAll { it.key == key }) save()
    }

    private fun save() {
        val data = JSONObject().put("entries", JSONArray(entries.map(::json))).put("nextRequest", nextRequest)
        attempt?.let { p ->
            data.put("pending", JSONObject()
                .put("record", json(p.record)).put("screen", p.screen.name).put("page", p.page)
                .put("configure", p.configure).put("stage", p.stage.name).put("launched", p.launched)
                .put("reconfigure", p.reconfigure).putOpt("replacing", p.replacing).put("requestCode", p.requestCode))
        }
        Versioned.writeFile(file, 1, data)
        onChanged()
    }

    private fun json(record: NativeWidgetRecord) = JSONObject()
        .put("key", record.key).put("id", record.id).put("provider", record.provider)
        .put("profile", record.profile).put("label", record.label).put("removing", record.removing)

    private fun record(json: JSONObject): NativeWidgetRecord? {
        val key = json.getString("key")
        val id = json.getInt("id")
        val provider = json.getString("provider")
        if (!key.startsWith("android-widget:") || id < 0 || (id > 0 && '/' !in provider)) return null
        return NativeWidgetRecord(key, id, provider, json.getLong("profile"), json.optString("label"), json.optBoolean("removing"))
    }

    private fun pending(json: JSONObject) = NativeWidgetAttempt(
        requireNotNull(record(json.getJSONObject("record"))), Screen.valueOf(json.getString("screen")),
        json.getInt("page"), json.getBoolean("configure"), NativeWidgetStage.valueOf(json.getString("stage")),
        json.optBoolean("launched"), json.optBoolean("reconfigure"), json.optString("replacing").ifEmpty { null }, json.optInt("requestCode"),
    )
}
