package dev.omalauncher.voice

private val separators = Regex("[^\\p{L}\\p{N}]+")

private fun words(text: String) = text.lowercase().replace('ё', 'е').replace(separators, " ").trim()

internal fun stopReadingOnly(text: String) = when (words(text)) {
    "стоп", "замолчи", "хватит", "помолчи", "тихо", "перестань читать", "прекрати озвучку", "останови озвучку",
    "stop", "stop reading", "stop speaking" -> true
    else -> false
}

internal class Readout(val reply: Boolean) {
    @Volatile private var spoken = ""

    fun append(text: String) {
        spoken = (spoken + " " + words(text)).takeLast(16000)
    }

    fun echoesWakeWord(word: String) = echoes(word) || spoken.splitToSequence(' ').any { WakeTemplates.sameWord(it, word) }

    fun echoes(text: String): Boolean {
        val phrase = words(text)
        val current = spoken
        return phrase.isEmpty() || phrase in current ||
            phrase.split(' ').all { it.length <= 1 || " $it " in "$current " }
    }
}

internal class BargeIn(private val reading: Readout) {
    @Volatile var interrupted = false
        private set

    fun accept(text: String, final: Boolean): Boolean {
        if (interrupted || !final && text.count(Char::isLetterOrDigit) < 3 || reading.echoes(text)) return false
        interrupted = true
        return true
    }
}

internal class SpeechPauses(rate: Int) {
    private val limit = rate * 180 / 1000
    private var quiet = 0

    fun trim(samples: FloatArray): FloatArray {
        var kept = 0
        for (sample in samples) {
            if (kotlin.math.abs(sample) < 0.0001f) {
                if (quiet >= limit) continue
                quiet++
            } else quiet = 0
            samples[kept++] = sample
        }
        return if (kept == samples.size) samples else samples.copyOf(kept)
    }
}
