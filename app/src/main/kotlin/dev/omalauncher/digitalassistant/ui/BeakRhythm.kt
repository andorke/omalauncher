package dev.omalauncher.digitalassistant.ui

internal enum class BeakAccent { Single, Double, Sustained }

internal class BeakRhythm {
    private enum class Phase { Quiet, Ready, First, Between, Second }

    private var phase = Phase.Quiet
    private var quietSince = -1L
    private var onset = 0L
    private var firstOnset = 0L
    private var nextAllowed = 0L
    private var floor = 0f
    private var previous = 0f
    private var sustained = -1L
    var accent: BeakAccent? = null
        private set
    var firstAt = 0L
        private set
    var secondAt = 0L
        private set
    var fadeAt = 0L
        private set

    fun reset() {
        phase = Phase.Quiet
        quietSince = -1L
        nextAllowed = 0L
        floor = 0f
        previous = 0f
        accent = null
        sustained = -1L
    }

    private fun release(now: Long) {
        phase = Phase.Quiet
        nextAllowed = now + 1400L
    }

    fun sample(now: Long, raw: Float) {
        if (!raw.isFinite()) {
            reset()
            return
        }
        val value = raw.coerceIn(0f, 1f)
        if (value < .38f) {
            if (quietSince < 0L) quietSince = now
        } else if (quietSince >= 0L) {
            settle(now)
            quietSince = -1L
        }
        if (quietSince >= 0L) settle(now)
        if (phase == Phase.Between && now - firstOnset > 360L) {
            release(firstAt)
        }
        if (value >= .62f && previous < .62f && value - floor >= .25f) {
            when {
                phase == Phase.Ready -> {
                    firstOnset = now
                    onset = now
                    phase = Phase.First
                }
                phase == Phase.Between && now - firstOnset in 140L..360L -> {
                    onset = now
                    phase = Phase.Second
                    fadeAt = maxOf(fadeAt, now + 315L)
                }
            }
        }
        previous = value
        if (value < .62f) sustained = -1L else if (sustained < 0L) sustained = now
        if (phase == Phase.First && sustained >= 0L && now - sustained >= 420L) {
            firstAt = now
            fadeAt = now + 610L
            accent = BeakAccent.Sustained
            release(now)
        }
        if (phase == Phase.Second && now - onset > 260L && (quietSince < 0 || quietSince - onset > 260L)) {
            fadeAt = minOf(fadeAt, now)
            release(now)
        }
        if (accent == BeakAccent.Sustained && quietSince >= firstAt && quietSince >= 0L) {
            fadeAt = minOf(fadeAt, maxOf(firstAt + 265L, quietSince + 55L))
        }
        if (now >= fadeAt + 150L) accent = null
    }

    private fun settle(now: Long) {
        val quiet = now - quietSince
        if (quiet < 55L) return
        when (phase) {
            Phase.Quiet -> if (now >= nextAllowed && (nextAllowed == 0L || quiet >= 240L)) {
                floor = previous
                phase = Phase.Ready
            }
            Phase.First -> {
                if (quietSince - onset in 60L..260L) {
                    firstAt = quietSince + 55L
                    fadeAt = firstAt + 310L
                    accent = BeakAccent.Single
                    phase = Phase.Between
                } else {
                    phase = Phase.Ready
                }
            }
            Phase.Second -> {
                secondAt = quietSince + 55L
                if (quietSince - onset in 60L..260L) {
                    accent = BeakAccent.Double
                    fadeAt = secondAt + 325L
                } else {
                    fadeAt = minOf(fadeAt, maxOf(firstAt + 310L, now))
                }
                release(now)
            }
            else -> Unit
        }
    }
}
