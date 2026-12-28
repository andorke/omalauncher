package dev.omalauncher.voice.live

internal class PlaybackOverlap(private val now: () -> Long) {
    private class Input(val time: Long, val duringPlayback: Boolean) {
        var transcript: String? = null
    }

    enum class Decision { Owner, Echo, Unclear }

    private val pending = linkedMapOf<String, Input>()
    private var candidate: String? = null
    private var duringPlayback = false
    private var lastEnd = -1L
    private var reference = ""

    fun listen(id: String, playing: Boolean) {
        duringPlayback = playing
        val tail = lastEnd >= 0 && now() - lastEnd < 500L
        candidate = id.takeIf { it.isNotEmpty() && (playing || tail) }
    }

    fun finished(text: String) {
        lastEnd = now()
        reference = words(text)
    }

    fun matches(id: String) = candidate == id

    fun claimSpeech() {
        candidate = null
    }

    fun distinctFrom(output: String): Boolean {
        if (output.isBlank() || pending.isEmpty()) return false
        val spoken = words(output)
        if (spoken.isEmpty()) return false
        return pending.values.any { input ->
            val heard = words(input.transcript.orEmpty())
            input.duringPlayback && heard.isNotEmpty() && " $heard " !in " $spoken "
        }
    }

    fun hold(id: String) {
        candidate = null
        pending[id] = Input(now(), duringPlayback)
    }

    fun transcribed(id: String, text: String) {
        pending[id]?.let { if (it.transcript == null) it.transcript = text.take(4096) }
    }

    fun drain(release: (String, Decision, String) -> Unit): Boolean {
        while (pending.isNotEmpty()) {
            val (id, input) = pending.entries.first()
            val text = input.transcript
            if (text == null && now() - maxOf(lastEnd, input.time) < 1600L) return false
            val heard = words(text.orEmpty())
            val decision = when {
                heard.isEmpty() && input.duringPlayback -> Decision.Unclear
                heard.isNotEmpty() && (heard == reference ||
                    ' ' in heard && " $heard " in " $reference ") -> Decision.Echo
                else -> Decision.Owner
            }
            pending.remove(id)
            release(id, decision, text.orEmpty())
        }
        return true
    }

    fun clear(discard: (String) -> Unit) {
        candidate = null
        pending.keys.forEach(discard)
        pending.clear()
        reference = ""
        lastEnd = -1
    }

    private fun words(text: String) = separators.replace(text.lowercase().replace('\u0451', '\u0435'), " ").trim()

    private companion object {
        val separators = Regex("""[^\p{L}\p{N}]+""")
    }
}
