package dev.omalauncher.digitalassistant.physics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp

class ActivationRipple {
    var active: Boolean = false
        private set
    var elapsedSec: Float = 0f
        private set
    var durationSec: Float = DEFAULT_DURATION_SEC
        private set
    var originPerimS: Float = 0f
        private set
    var amplitudePx: Float = 0f
        private set

    fun trigger(
        originS: Float,
        amplitudePx: Float,
        durationSec: Float = DEFAULT_DURATION_SEC,
    ) {
        this.originPerimS = originS
        this.amplitudePx = amplitudePx.coerceAtLeast(0f)
        this.durationSec = durationSec.coerceAtLeast(0.12f)
        this.elapsedSec = 0f
        this.active = this.amplitudePx > 0.01f
    }

    fun stop() {
        active = false
        elapsedSec = durationSec
    }

    fun step(dtSec: Float): Boolean {
        if (!active) return false
        elapsedSec += dtSec.coerceIn(0f, Spring1D.MAX_DT_SEC)
        if (elapsedSec >= durationSec) {
            active = false
            elapsedSec = durationSec
        }
        return active
    }

    fun displacementAt(perimS: Float, perimLen: Float): Float {
        if (!active || perimLen <= 0f) return 0f
        val progress = (elapsedSec / durationSec).coerceIn(0f, 1f)
        val halfPerim = perimLen * 0.5f
        val front = progress * halfPerim * 1.18f
        val dist = abs(PerimeterTrack.shortestPerimDelta(originPerimS, perimS, perimLen))
        val band = (perimLen * 0.095f).coerceAtLeast(24f)
        val delta = (dist - front) / band
        val packet = exp(-(delta * delta))
        val secondary = 0.5f + 0.5f * cos(((dist - front) / band * PI * 1.35).toFloat())
        val envelope = (1f - progress) * (1f - progress * 0.35f)
        val edgeBreath = exp(-progress * 3.8f) * 0.28f * (0.5f + 0.5f * cos((progress * 3.0 * PI).toFloat()))
        val raw = amplitudePx * (packet * (0.68f + 0.32f * secondary) * envelope + edgeBreath)
        return raw.coerceAtLeast(0f)
    }

    companion object {
        const val DEFAULT_DURATION_SEC = 0.56f
    }
}
