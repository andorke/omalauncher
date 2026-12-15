package dev.omalauncher.digitalassistant.state

internal class VoiceInputLevels {
    private val times = LongArray(12)
    private val levels = FloatArray(times.size)
    private var next = 0

    fun record(time: Long, level: Float) {
        times[next] = time
        levels[next] = level
        next = (next + 1) % times.size
    }

    inline fun after(previous: Long, sample: (Long, Float) -> Unit) {
        for (i in times.indices) {
            val index = (next + i) % times.size
            if (times[index] > previous) sample(times[index], levels[index])
        }
    }
}
