package dev.omalauncher.voice.live

import kotlin.math.roundToInt

internal class PlaybackEcho {
    private val ring = ShortArray(8192)
    private val reference = ShortArray(6240)
    private val mic = ShortArray(480)
    private var written = 0L
    private var head = 0L
    private var still = 0

    @Synchronized
    fun append(samples: ShortArray, count: Int) {
        for (i in 0 until count) ring[(written++ % ring.size).toInt()] = samples[i]
    }

    @Synchronized
    fun clear() {
        written = 0
        head = 0
        still = 0
        ring.fill(0)
    }

    @Synchronized
    private fun copyPlayed(position: Long): Int {
        if (position == head) still = minOf(reference.size, still + mic.size)
        else still = 0
        head = position
        val end = minOf(written, position)
        val start = maxOf(0L, written - ring.size, end - reference.size + still)
        val count = (end - start).toInt()
        if (count < mic.size) return 0
        val index = (start % ring.size).toInt()
        val first = minOf(count, ring.size - index)
        ring.copyInto(reference, 0, index, index + first)
        if (count > first) ring.copyInto(reference, first, 0, count - first)
        return count
    }

    fun filter(pcm: ByteArray, played: Long): Boolean {
        if (pcm.size != mic.size * 2 || played < mic.size) return false
        val count = copyPlayed(played)
        if (count == 0) return false
        var energy = 0.0
        for (i in mic.indices) {
            val value = (pcm[i * 2].toInt() and 255) or (pcm[i * 2 + 1].toInt() shl 8)
            mic[i] = value.toShort()
            if (i % 12 == 0) energy += value * value
        }
        if (energy < 48.0 * 48 * mic.size / 12) return false
        var best = -1
        var score = energy * .30
        for (start in 0..count - mic.size) {
            var dot = 0.0
            var power = 0.0
            for (i in mic.indices step 12) {
                val sample = reference[start + i].toInt()
                dot += sample * mic[i]
                power += sample * sample
            }
            if (dot * dot > score * power) {
                score = dot * dot / power
                best = start
            }
        }
        if (best < 0) return false
        var dot = 0.0
        var power = 0.0
        energy = 0.0
        for (i in mic.indices) {
            val sample = reference[best + i].toInt()
            dot += sample * mic[i]
            power += sample * sample
            energy += mic[i] * mic[i]
        }
        if (power == 0.0 || dot * dot < .25 * power * energy) return false
        if (dot * dot < .81 * power * energy) return true
        val gain = dot / power
        for (i in mic.indices) {
            val clean = (mic[i] - reference[best + i] * gain).roundToInt().coerceIn(-32768, 32767)
            pcm[i * 2] = clean.toByte()
            pcm[i * 2 + 1] = (clean shr 8).toByte()
        }
        return true
    }
}
