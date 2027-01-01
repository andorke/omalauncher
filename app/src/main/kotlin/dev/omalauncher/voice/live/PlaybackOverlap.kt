package dev.omalauncher.voice.live

internal class PlaybackOverlap(private val now: () -> Long) {
    private class Input(val time: Long, val duringPlayback: Boolean) {
        var transcript: String? = null
    }

    enum class Decision { Owner, Echo, Unclear }

    private val pending = linkedMapOf<String, Input>()
    private val settled = mutableSetOf<String>()
    private var candidate: String? = null
    private var duringPlayback = false
    private var lastEnd = -1L
    private var reference = ""

    val hasPending get() = pending.isNotEmpty()

    fun listen(id: String, playing: Boolean) {
        duringPlayback = playing
        val tail = lastEnd >= 0 && now() - lastEnd < 500L
        candidate = id.takeIf { it.isNotEmpty() && it !in settled && it !in pending && (playing || tail) }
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
            input.duringPlayback && heard.isNotEmpty() && !isBackchannel(heard) &&
                !matchesPlayback(heard, spoken, streaming = true)
        }
    }

    fun hold(id: String) {
        candidate = null
        if (id.isEmpty() || id in settled || id in pending) return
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
                heard.isEmpty() -> Decision.Unclear
                input.duringPlayback && isBackchannel(heard) -> Decision.Unclear
                !input.duringPlayback && ' ' !in heard && heard != reference -> Decision.Owner
                matchesPlayback(heard, reference, streaming = false) -> Decision.Echo
                else -> Decision.Owner
            }
            pending.remove(id)
            settled.add(id)
            release(id, decision, text.orEmpty())
        }
        return true
    }

    fun clear(discard: (String) -> Unit) {
        candidate = null
        pending.keys.forEach(discard)
        pending.clear()
        settled.clear()
        reference = ""
        lastEnd = -1
    }

    private fun isBackchannel(heard: String) = heard in backchannels

    private fun matchesPlayback(heard: String, spoken: String, streaming: Boolean): Boolean {
        if (spoken.isEmpty()) return false
        if (" $heard " in " $spoken ") return true
        if (!streaming) return false
        var start = maxOf(0, spoken.length - heard.length + 1)
        while (start < spoken.length) {
            if ((start == 0 || spoken[start - 1] == ' ') && heard.regionMatches(0, spoken, start, spoken.length - start)) {
                return true
            }
            start++
        }
        return false
    }

    private fun words(text: String) = separators.replace(text.lowercase().replace('\u0451', '\u0435'), " ").trim()

    private companion object {
        val separators = Regex("""[^\p{L}\p{N}]+""")
        val backchannels = setOf(
            "угу", "ага", "мгм", "мм", "ммм", "гм", "хм",
            "uh huh", "mhm", "mm", "mmm", "hmm",
        )
    }
}
