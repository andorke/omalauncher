package dev.omalauncher.voice.live

import dev.omalauncher.assistant.TraceKind
import dev.omalauncher.assistant.TraceRef

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.VoiceSession
import org.json.JSONArray
import org.json.JSONObject

data class CallLine(val kind: String, val text: String) {
    override fun toString() = "CallLine($kind)"
}

internal class CallJournal {
    private val slots = linkedMapOf<String, CallLine?>()

    fun reserve(key: String) {
        if (key in slots) return
        if (slots.size >= LIMIT) slots.remove(slots.keys.first { it != "end" })
        slots[key] = null
    }

    private fun fill(key: String, kind: String, value: String) {
        if (slots[key] != null || key !in slots) return
        val text = excerpt(value)
        if (text.isNotBlank()) slots[key] = CallLine(kind, text)
    }

    fun owner(key: String, value: String) = fill(key, "owner", value)
    fun spoken(key: String, value: String) = fill(key, "petr", value)

    fun action(key: String, value: String) {
        reserve("action:$key")
        fill("action:$key", "action", value)
    }

    fun ended() {
        reserve("end")
        slots["end"] = CallLine("end", "")
    }

    fun snapshot() = slots.values.filterNotNull()

    companion object {
        const val LIMIT = 40
        private val whitespace = Regex("\\s+")
        private val protected = Regex("""(?iu)(?:\d[ ()+.-]*){7}|https?://|\S+@\S+|sk-|\b(?:pin|otp|пин|код из смс)\b""")

        private fun excerpt(value: String): String {
            val text = whitespace.replace(value, " ").trim()
            if (text.isBlank() || protected.containsMatchIn(text) || safeData(text, 4096) != text) return ""
            return if (text.length <= 220) text else text.take(219).dropLastWhile(Char::isHighSurrogate) + "…"
        }

        fun decode(rows: JSONArray): List<CallLine> = buildList {
            for (i in 0 until minOf(rows.length(), LIMIT)) {
                val row = rows.optJSONObject(i) ?: continue
                val kind = row.optString("kind")
                if (kind == "end" && none { it.kind == "end" }) add(CallLine(kind, ""))
                if (kind !in setOf("owner", "petr", "action")) continue
                val text = excerpt(row.optString("text"))
                if (text.isNotEmpty()) add(CallLine(kind, text))
            }
        }
    }
}

data class CallStamp(
    val id: String,
    val pending: Boolean,
    val interrupted: String,
    val tasks: List<CallTaskRef> = emptyList(),
    val journal: List<CallLine> = emptyList(),
) {
    internal fun encode() = Versioned.write(3, JSONObject().put("id", id).put("pending", pending)
        .put("interrupted", interrupted).put("tasks", JSONArray(tasks.map {
            JSONObject().put("id", it.id).put("outcome", it.outcome).put("playback", it.playback.name)
        })).put("journal", JSONArray(journal.takeLast(CallJournal.LIMIT).map {
            JSONObject().put("kind", it.kind).put("text", it.text)
        })))

    companion object {
        internal fun decode(value: String): CallStamp? {
            val obj = Versioned.read(value, 3) { from, data ->
                val prior = data as JSONObject
                when (from) {
                    1 -> prior.put("tasks", JSONArray())
                    2 -> prior.put("journal", JSONArray())
                    else -> error("Unknown call receipt version")
                }
            } as? JSONObject ?: return null
            val id = obj.optString("id").takeIf { it.matches(Regex("[a-zA-Z0-9-]{1,64}")) } ?: return null
            val list = obj.optJSONArray("tasks") ?: JSONArray()
            val refs = (0 until list.length()).mapNotNull { index ->
                val row = list.optJSONObject(index) ?: return@mapNotNull null
                val key = row.optString("id")
                if (runCatching { java.util.UUID.fromString(key).toString() }.getOrNull() != key) return@mapNotNull null
                val state = row.optString("outcome").takeIf { v -> CallState.entries.any { it.wire == v } }
                val played = CallPlayback.entries.firstOrNull { it.name == row.optString("playback") }
                CallTaskRef(key, state, played ?: CallPlayback.Silent)
            }.distinctBy { it.id }
            return CallStamp(id, obj.optBoolean("pending"), obj.optString("interrupted"), refs,
                CallJournal.decode(obj.optJSONArray("journal") ?: JSONArray()))
        }
    }
}

internal fun VoiceSession.Entry.persisted() = JSONObject().put("who", who).put("text", text).apply {
    model?.let { put("model", it) }
    call?.let { put("call", it.encode()) }
    promptId?.let { put("promptId", it) }
}

internal fun readEntry(json: JSONObject): VoiceSession.Entry {
    val text = json.optString("text")
    val who = json.optString("who")
    val stamp = if (who == "note" && json.has("call")) CallStamp.decode(json.optString("call")) else null
    if (stamp?.pending == true) {
        return VoiceSession.Entry("note", text.substringBefore('\n') + "\n" + stamp.interrupted, call = stamp.copy(pending = false))
    }
    return VoiceSession.Entry(who, text, json.optString("model").ifBlank { null }, stamp, json.optString("promptId").ifBlank { null })
}

internal class CallOrigin(val tab: AgentTab) {
    private val epoch = tab.chat.epoch
    private val session = tab.sessionId
    private val generation = tab.conversationGeneration
    val cwd = tab.activeCwd.ifBlank { tab.cwd }
    fun current(hub: AgentHub) = hub.tab(tab.bin) === tab && tab.chat.epoch == epoch &&
        generation == tab.conversationGeneration && (session == null || tab.sessionId == session)

    fun canDelegate(hub: AgentHub) = current(hub) && tab.activeCwd.ifBlank { tab.cwd } == cwd
}

internal class CallReceipt(
    private val hub: AgentHub,
    private val origin: CallOrigin?,
    private val id: String,
    private val interrupted: String,
    private val delivery: CallDelivery = CallDelivery(),
    private val journal: CallJournal = CallJournal(),
) {
    private var ended = false
    private var title = ""

    fun end(heading: String, summary: String, waiting: Boolean) {
        if (ended) return
        ended = true
        title = heading
        publish(summary, waiting, false)
    }

    fun complete(summary: String, waiting: Boolean = false) {
        if (ended) publish(summary, waiting, true)
    }

    private fun publish(summary: String, waiting: Boolean, update: Boolean) {
        hub.taskTrace?.mark(TraceKind.Publishing, TraceRef(call = id))
        if (summary.isBlank() || origin == null || !origin.current(hub)) {
            hub.taskTrace?.mark(TraceKind.DeckSkipped, TraceRef(call = id))
            return
        }
        val stamp = CallStamp(id, waiting, interrupted, delivery.snapshot(), journal.snapshot())
        hub.recordCall(origin.tab, VoiceSession.Entry("note", "$title\n${summary.take(180)}", call = stamp), update)
    }
}
