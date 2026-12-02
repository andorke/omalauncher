package dev.omalauncher.system

object ShizukuContract {
    const val MAX_OUTPUT_BYTES = 262_144
    const val DEFAULT_TIMEOUT_MS = 30_000L
    const val MIN_TIMEOUT_MS = 1_000L
    const val MAX_TIMEOUT_MS = 110_000L

    fun truncate(
        text: String,
        maxBytes: Int = MAX_OUTPUT_BYTES,
    ): Pair<String, Boolean> {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text to false
        var end = maxBytes
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
        return String(bytes, 0, end, Charsets.UTF_8) to true
    }

    fun clampTimeoutMs(seconds: Int?): Long {
        if (seconds == null) return DEFAULT_TIMEOUT_MS
        return (seconds.toLong() * 1_000L).coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
    }
}
