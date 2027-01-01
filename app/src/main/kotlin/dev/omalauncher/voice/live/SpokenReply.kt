package dev.omalauncher.voice.live

import org.json.JSONObject

internal data class PlayedItem(
    val itemId: String,
    val startFrame: Long,
    val endFrame: Long,
    val playedFrame: Long,
    val audible: Boolean = false,
)

internal class SpokenReply {
    private val texts = linkedMapOf<String, StringBuilder>()
    private val finals = linkedMapOf<String, String>()
    private val phases = mutableMapOf<String, String>()
    private val completed = mutableSetOf<String>()
    private val substantive = mutableSetOf<String>()
    private var size = 0

    val text: String get() = texts.values.filter { it.isNotBlank() }.joinToString(" ")
    val onlyPreamble: Boolean get() = texts.isNotEmpty() && texts.keys.all { phases[it] == "commentary" }

    fun finalText(itemId: String): String? {
        if (itemId.isBlank() || itemId !in substantive) return null
        return finals[itemId]?.takeIf { it.isNotBlank() }
    }

    fun accept(event: JSONObject, done: Boolean) {
        val rawItemId = if (event.isNull("item_id")) "" else event.optString("item_id")
        val key = rawItemId.ifEmpty { event.optInt("output_index").toString() }
        if (key in completed || key !in texts && texts.size >= 24) return
        val part = texts.getOrPut(key) { StringBuilder() }
        if (done) {
            completed.add(key)
            if (event.isNull("transcript")) return
            size -= part.length
            part.clear()
        }
        val raw = if (done) event.optString("transcript") else if (event.isNull("delta")) "" else event.optString("delta")
        val value = raw.take((4096 - size).coerceAtLeast(0))
        part.append(value)
        size += value.length
        if (done && value.isNotBlank() && value.length == raw.length) {
            finals[key] = value
        }
    }

    fun finish(response: JSONObject) {
        substantive.clear()
        val output = response.optJSONArray("output") ?: return
        val responseStatus = if (response.isNull("status")) "completed" else response.optString("status").ifEmpty { "completed" }
        val responseCompleted = responseStatus == "completed"
        val responseFailed = responseStatus == "failed"
        val ordered = linkedMapOf<String, StringBuilder>()
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            if (item.optString("type") != "message") continue
            val itemId = if (item.isNull("id")) "" else item.optString("id")
            val indexKey = i.toString()
            val key = itemId.takeIf { it.isNotEmpty() && it in texts } ?: indexKey.takeIf { it in texts } ?: itemId.ifEmpty { indexKey }
            val phase = if (item.isNull("phase")) "" else item.optString("phase")
            phases[key] = phase
            if (itemId.isNotEmpty()) phases[itemId] = phase
            val itemStatus = if (item.isNull("status")) "" else item.optString("status")
            val itemCompleted = !responseFailed && (itemStatus == "completed" || responseCompleted && itemStatus.isEmpty())
            val extracted = if (itemCompleted) extractAudioTranscript(item) else null
            if (extracted != null) {
                val targetKey = itemId.ifEmpty { key }
                if (targetKey !in finals && finals.size < 24) finals[targetKey] = extracted
                if (key !in completed && (key in texts || texts.size < 24)) {
                    val existing = texts[key]
                    if (existing != null) {
                        size -= existing.length
                        existing.clear()
                    }
                    val clipped = extracted.take((4096 - size).coerceAtLeast(0))
                    if (clipped.isNotEmpty()) {
                        texts.getOrPut(key) { StringBuilder() }.append(clipped)
                        size += clipped.length
                        completed.add(key)
                    }
                }
            }
            if (itemId.isNotEmpty() && itemId !in finals && indexKey in finals && finals.size < 24) {
                finals[itemId] = finals.getValue(indexKey)
            }
            if (itemCompleted && phase != "commentary") {
                if (itemId.isNotEmpty()) substantive.add(itemId)
                substantive.add(key)
            }
            texts[key]?.let { ordered[key] = it }
        }
        if (ordered.isNotEmpty()) {
            ordered.putAll(texts)
            texts.clear()
            texts.putAll(ordered)
        }
    }

    fun clear() {
        phases.clear()
        completed.clear()
        substantive.clear()
        finals.clear()
        texts.clear()
        size = 0
    }

    private fun extractAudioTranscript(item: JSONObject): String? {
        val content = item.optJSONArray("content") ?: return null
        val parts = mutableListOf<String>()
        for (i in 0 until content.length()) {
            val part = content.optJSONObject(i) ?: continue
            val type = part.optString("type")
            if (type != "output_audio" && type != "audio") continue
            if (part.isNull("transcript")) continue
            val value = part.optString("transcript")
            if (value.isNotBlank()) parts += value
        }
        if (parts.isEmpty()) return null
        val combined = parts.joinToString(" ")
        return combined.takeIf { it.length <= 4096 }
    }
}

internal fun playedItems(
    starts: Map<String, Long>,
    heard: Long,
    end: Long,
    onsets: Map<String, Long> = emptyMap(),
): List<PlayedItem> {
    val items = starts.entries.toList()
    return items.mapIndexedNotNull { i, (id, start) ->
        val stop = items.getOrNull(i + 1)?.value ?: end
        if (stop <= start) null
        else {
            val played = heard.coerceIn(start, stop)
            val onset = onsets[id]
            PlayedItem(id, start, stop, played, onset != null && onset >= start && onset < played)
        }
    }
}

internal fun unplayedAudio(starts: Map<String, Long>, heard: Long, end: Long): List<Pair<String, Long>> {
    val items = starts.entries.toList()
    return items.mapIndexedNotNull { i, (id, start) ->
        val stop = items.getOrNull(i + 1)?.value ?: end
        if (heard >= stop) null else id to ((heard - start).coerceAtLeast(0) / 24)
    }
}
