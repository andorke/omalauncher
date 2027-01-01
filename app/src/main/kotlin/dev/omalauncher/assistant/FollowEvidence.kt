package dev.omalauncher.assistant

import dev.omalauncher.voice.live.safeData
import org.json.JSONArray
import org.json.JSONObject

data class FollowEvidence(
    val key: String,
    val topic: String,
    val expiresAt: Long,
    val verify: Boolean,
) {
    override fun toString() = "FollowEvidence(verify=$verify)"
}

data class EvidencePage(
    val binding: String,
    val sequence: Long,
    val partial: Boolean,
    val evidence: List<FollowEvidence>,
) {
    internal fun encode() = JSONObject().put("binding", binding).put("sequence", sequence).put("partial", partial)
        .put("entries", JSONArray().apply {
            for (item in evidence) put(JSONObject().put("key", item.key).put("topic", item.topic)
                .put("expires", item.expiresAt).put("verify", item.verify))
        })

    companion object {
        internal fun restore(obj: JSONObject): EvidencePage {
            val entries = obj.getJSONArray("entries")
            return EvidencePage(obj.getString("binding"), obj.getLong("sequence"), obj.getBoolean("partial"),
                List(entries.length()) { i ->
                    val row = entries.getJSONObject(i)
                    FollowEvidence(row.getString("key"), row.getString("topic"), row.getLong("expires"), row.getBoolean("verify"))
                })
        }

        internal fun read(text: String, previous: EvidencePage?, now: Long): EvidencePage {
            val doc = JSONObject(text)
            require(doc.getInt("petr_events") == 1)
            val kind = doc.getString("kind")
            val monitor = kind == "openclaw" || kind == "vps"
            require(monitor || kind in setOf("mail", "messages", "calendar", "tasks"))
            val account = doc.getString("account").trim()
            require(account.isNotEmpty())
            val binding = AssistantHashing.sha256Hex("$kind|$account")
            val sequence = doc.getLong("sequence")
            require(sequence > 0 && (previous == null || previous.binding == binding && sequence >= previous.sequence))
            val events = doc.getJSONArray("events")
            val seen = hashSetOf<String>()
            require(events.length() <= 100)
            val observations = buildList {
                for (i in 0 until events.length()) {
                    val event = events.getJSONObject(i)
                    val id = event.getString("id")
                    val revision = event.getLong("revision")
                    require(id.isNotBlank() && seen.add(id) && revision > 0)
                    val status = event.getString("status")
                    if (status in setOf("resolved", "cancelled", "sent", "maintenance", "healthy", "closed")) continue
                    require(if (monitor) status in setOf("failed", "degraded") else status in setOf("needs_reply", "open", "changed"))
                    val expires = event.getLong("expires_ms")
                    val topic = event.getString("topic").trim()
                    require(topic.isNotEmpty() && safeData(topic, 240) == topic)
                    val key = AssistantHashing.sha256Hex("$binding|$id|$revision")
                    add(FollowEvidence(key, topic, expires, monitor))
                }
            }
            val page = EvidencePage(binding, sequence, !doc.getBoolean("complete"), observations)
            if (previous != null && previous.sequence == sequence) require(page.evidence == previous.evidence)
            return if (observations.any { it.expiresAt <= now }) page.copy(partial = true) else page
        }
    }
}
