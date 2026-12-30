package dev.omalauncher.voice

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal fun DeckAttachment.available() = when (this) {
    is DeckAttachment.Image -> hostFile.canRead()
    is DeckAttachment.FileItem -> hostFile.canRead()
    is DeckAttachment.PastedText -> true
}

enum class CorrectionResult { Accepted, Refused, Unknown }

enum class QueueState(val inFlight: Boolean = false) { Queued, Waiting, Sending(true), Sent(true), Refused, Unknown }

data class QueueTarget(val generation: Long, val conversation: Long, val session: String?, val turn: Long)

data class QueuedPrompt(
    val id: String,
    val text: String,
    val attachments: List<DeckAttachment> = emptyList(),
    val displayText: String? = null,
    val extraEntries: List<VoiceSession.Entry> = emptyList(),
    val speakReplies: Boolean = false,
    val queuedAtMs: Long,
    val guarded: Boolean = false,
    val replyVoice: Engines? = null,
    val admission: (() -> Boolean)? = null,
    val delivery: QueueState = QueueState.Queued,
    val target: QueueTarget? = null,
    val anchor: String? = null,
    val order: Long = 0L,
)

enum class QueueDispatch { SendNow, Enqueue }

internal fun resolveQueueDispatch(
    busy: Boolean,
    approvalsPending: Boolean,
    queueNonEmpty: Boolean,
): QueueDispatch = if (busy || approvalsPending || queueNonEmpty) QueueDispatch.Enqueue else QueueDispatch.SendNow

internal fun encodeQueue(items: List<QueuedPrompt>): String {
    val arr = JSONArray()
    for (item in items) {
        if (item.admission != null) continue
        val atts = JSONArray()
        for (att in item.attachments) {
            val o = JSONObject().put("id", att.id).put("name", att.displayName).put("size", att.sizeBytes)
            when (att) {
                is DeckAttachment.Image ->
                    o.put("kind", "image").put("host", att.hostFile.path).put("guest", att.guestPath).put("mime", att.mime).put("owned", att.ownedByStore)
                is DeckAttachment.FileItem ->
                    o.put("kind", "file").put("host", att.hostFile.path).put("guest", att.guestPath).put("mime", att.mime).put("owned", att.ownedByStore)
                is DeckAttachment.PastedText -> o.put("kind", "text").put("text", att.text)
            }
            atts.put(o)
        }
        val entries = JSONArray()
        for (e in item.extraEntries) entries.put(JSONObject().put("who", e.who).put("text", e.text))
        val o =
            JSONObject()
                .put("id", item.id)
                .put("text", item.text)
                .put("at", item.queuedAtMs)
                .put("speak", item.speakReplies)
                .put("attachments", atts)
                .put("entries", entries)
        item.replyVoice?.let { o.put("output", it.output.name).put("language", it.language) }
        if (item.guarded) o.put("voiceGuard", 1)
        item.displayText?.let { o.put("display", it) }
        o.put("delivery", if (item.delivery.inFlight) QueueState.Sending.name else item.delivery.name).put("anchor", item.anchor).put("order", item.order)
        item.target?.let { target ->
            o.put("target", JSONObject().put("generation", target.generation).put("conversation", target.conversation)
                .put("session", target.session).put("turn", target.turn))
        }
        arr.put(o)
    }
    return dev.omalauncher.upgrade.Versioned.write(1, arr)
}

internal fun decodeQueue(json: String): List<QueuedPrompt> {
    val arr = runCatching {
        dev.omalauncher.upgrade.Versioned.read(json, 1) { _, data -> data } as? JSONArray
    }.getOrNull() ?: return emptyList()
    val out = ArrayList<QueuedPrompt>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val atts = ArrayList<DeckAttachment>()
        val aArr = o.optJSONArray("attachments") ?: JSONArray()
        for (j in 0 until aArr.length()) {
            val a = aArr.optJSONObject(j) ?: continue
            val id = a.optString("id")
            val name = a.optString("name")
            val size = a.optLong("size")
            when (a.optString("kind")) {
                "image" -> atts += DeckAttachment.Image(id, File(a.optString("host")), a.optString("guest"), name, a.optString("mime"), size, a.optBoolean("owned", true))
                "file" -> atts += DeckAttachment.FileItem(id, File(a.optString("host")), a.optString("guest"), name, a.optString("mime"), size, a.optBoolean("owned", true))
                "text" -> atts += DeckAttachment.PastedText(id, a.optString("text"), name, size)
            }
        }
        val entries = ArrayList<VoiceSession.Entry>()
        val eArr = o.optJSONArray("entries") ?: JSONArray()
        for (j in 0 until eArr.length()) {
            val e = eArr.optJSONObject(j) ?: continue
            entries += VoiceSession.Entry(e.optString("who"), e.optString("text"))
        }
        val id = o.optString("id").ifEmpty { continue }
        out +=
            QueuedPrompt(
                id = id,
                delivery = when (o.optString("delivery")) {
                    "", "Queued" -> QueueState.Queued
                    "Waiting", "Refused" -> QueueState.Refused
                    else -> QueueState.Unknown
                },
                anchor = o.optString("anchor").ifBlank { null },
                order = o.optLong("order"),
                target = o.optJSONObject("target")?.let {
                    QueueTarget(it.optLong("generation"), it.optLong("conversation"),
                        it.optString("session").ifBlank { null }, it.optLong("turn"))
                },
                text = o.optString("text"),
                attachments = atts,
                displayText = if (o.has("display")) o.optString("display") else null,
                extraEntries = entries,
                speakReplies = o.optBoolean("speak"),
                queuedAtMs = o.optLong("at"),
                guarded = o.has("voiceGuard"),
                replyVoice = OutputEngine.entries.find { it.name == o.optString("output") }?.let {
                    Engines(output = it, language = o.optString("language"))
                },
            )
    }
    return out
}
