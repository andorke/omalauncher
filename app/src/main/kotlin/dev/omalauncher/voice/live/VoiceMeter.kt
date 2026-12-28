package dev.omalauncher.voice.live

import kotlin.math.sqrt

internal data class VoiceBands(val low: Float, val mid: Float, val high: Float) {
    companion object {
        val Quiet = VoiceBands(0f, 0f, 0f)
    }
}

internal class VoiceMeter {
    @Volatile var bands = VoiceBands.Quiet
        private set
    private var dc = 0f
    private var low = 0f
    private var body = 0f

    fun clear() {
        bands = VoiceBands.Quiet
        dc = 0f
        low = 0f
        body = 0f
    }

    fun accept(pcm: ByteArray) {
        if (pcm.isEmpty() || pcm.size % 2 != 0) return
        var bass = 0f
        var voice = 0f
        var treble = 0f
        for (i in pcm.indices step 2) {
            val x = (pcm[i].toInt() and 255) or (pcm[i + 1].toInt() shl 8)
            dc += .017f * (x - dc)
            val signal = x - dc
            low += .079f * (signal - low)
            body += .376f * (signal - body)
            val mid = body - low
            val high = signal - body
            bass += low * low
            voice += mid * mid
            treble += high * high
        }
        fun level(sum: Float): Float {
            val rms = (sqrt(sum * 2f / pcm.size) - 42f).coerceAtLeast(0f)
            return rms / (rms + 410f)
        }
        bands = if (bass + voice + treble < pcm.size * 850f) VoiceBands.Quiet
            else VoiceBands(level(bass), level(voice), level(treble))
    }
}
