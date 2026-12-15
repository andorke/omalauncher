package dev.omalauncher.voice

import kotlin.math.sqrt

internal class PlaybackEnvelope(rate: Int) {
    private val frames = (rate / 50).coerceAtLeast(1)
    private val levels = FloatArray(128)
    private var sum = 0f
    private var filled = 0
    @Volatile private var blocks = 0L

    fun append(pcm: FloatArray, start: Int, count: Int) {
        for (i in start until start + count) {
            sum += pcm[i] * pcm[i]
            if (++filled == frames) {
                val level = sqrt(sum / frames) * 7f
                levels[(blocks % levels.size).toInt()] = if (level.isFinite()) level.coerceAtMost(1f) else 0f
                blocks++
                filled = 0
                sum = 0f
            }
        }
    }

    fun at(head: Long): Float {
        val block = head / frames
        val end = blocks
        return if (head < 0L || block >= end || block < end - levels.size) 0f
        else levels[(block % levels.size).toInt()]
    }

    fun clear() {
        blocks = 0L
        filled = 0
        sum = 0f
    }
}
