package dev.omalauncher.ui.home

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

internal enum class GooseClayPhase {
    Intro,
    Loop,
    OneShot,
    ReverseIntro,
    Outro,
}

@Immutable
internal data class GooseClayDrawState(
    val primaryClip: GooseClayClipId,
    val primaryFrame: Int,
    val primaryAlpha: Float,
    val overlayClip: GooseClayClipId? = null,
    val overlayFrame: Int = 0,
    val overlayAlpha: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotationDeg: Float = 0f,
    val phase: GooseClayPhase = GooseClayPhase.Loop,
    val targetClip: GooseClayClipId = primaryClip,
)

internal data class GooseClayTo3dSample(
    val elapsedMs: Float,
    val dimAlpha: Float,
    val showLedFlight: Boolean,
    val ledFlightProgress: Float,
    val ledFlightAlpha: Float,
    val showV1: Boolean,
    val v1Frame: Int,
    val v1Alpha: Float,
    val impactProgress: Float?,
    val showV2InTile: Boolean,
    val v2Frame: Int,
    val portalRimActive: Boolean,
)

internal data class GooseClayTo2dSample(
    val elapsedSec: Float,
    val dimAlpha: Float,
    val showV3InTile: Boolean,
    val v3Frame: Int,
    val showV4: Boolean,
    val v4Frame: Int,
    val v4Alpha: Float,
    val snapped: Boolean,
    val snapAgeSec: Float,
    val dustRelSec: Float?,
    val portalRimActive: Boolean,
    val snapRimActive: Boolean,
)

internal fun sampleGooseClayTo3d(elapsedMs: Float): GooseClayTo3dSample {
    val t = elapsedMs.coerceIn(0f, GOOSE_CLAY_TO3D_TOTAL_MS)
    val dim = gooseEase(t, 0f, 380f) * (1f - gooseEase(t, 4_800f, 5_800f)) * 0.56f
    val showLed = t <= GOOSE_CLAY_TO3D_LED_FLIGHT_MS
    val uFly = (t / GOOSE_CLAY_TO3D_LED_ARRIVE_MS).coerceIn(0f, 1f)
    val ledFly = if (uFly < 0.5f) {
        4f * uFly * uFly * uFly
    } else {
        val k = -2f * uFly + 2f
        1f - (k * k * k) * 0.5f
    }
    val ledAlpha = 1f - gooseEase(t, 400f, GOOSE_CLAY_TO3D_LED_FLIGHT_MS)
    val showV1 = t in GOOSE_CLAY_TO3D_V1_START_MS..GOOSE_CLAY_TO3D_V1_END_MS
    val v1Frame = if (showV1) {
        (((t - GOOSE_CLAY_TO3D_V1_START_MS) / GOOSE_CLAY_TO3D_V1_DURATION_MS) * 60f).toInt().coerceIn(0, 59)
    } else 0
    val v1Alpha = if (showV1) {
        val fadeIn = gooseEase(t, GOOSE_CLAY_TO3D_V1_START_MS, GOOSE_CLAY_TO3D_V1_START_MS + 120f)
        val fadeOut = 1f - gooseEase(t, GOOSE_CLAY_TO3D_V1_END_MS - 180f, GOOSE_CLAY_TO3D_V1_END_MS)
        fadeIn * fadeOut
    } else 0f
    val impact = if (showV1 && t in GOOSE_CLAY_TO3D_HAPTIC_MS..(GOOSE_CLAY_TO3D_HAPTIC_MS + 320f)) {
        ((t - GOOSE_CLAY_TO3D_HAPTIC_MS) / 320f).coerceIn(0f, 1f)
    } else null
    val showV2 = t >= GOOSE_CLAY_TO3D_V2_START_MS
    val v2Frame = if (showV2) {
        val u = ((t - GOOSE_CLAY_TO3D_V2_START_MS) / GOOSE_CLAY_TO3D_V2_DURATION_MS).coerceIn(0f, 1f)
        (5 + (u * 43f).toInt()).coerceIn(5, 47)
    } else 0
    return GooseClayTo3dSample(
        elapsedMs = t,
        dimAlpha = dim,
        showLedFlight = showLed,
        ledFlightProgress = ledFly,
        ledFlightAlpha = ledAlpha,
        showV1 = showV1,
        v1Frame = v1Frame,
        v1Alpha = v1Alpha,
        impactProgress = impact,
        showV2InTile = showV2,
        v2Frame = v2Frame,
        portalRimActive = t in 4_500f..7_300f,
    )
}

internal fun sampleGooseClayTo2d(elapsedSec: Float): GooseClayTo2dSample {
    val t = elapsedSec.coerceIn(0f, GOOSE_CLAY_TO2D_DURATION_SEC)
    val dim = gooseEase(t, 1.8f, 2.9f) * (1f - gooseEase(t, 7.2f, GOOSE_CLAY_TO2D_DURATION_SEC)) * 0.56f
    val showV3 = t < GOOSE_CLAY_TO2D_V3_DURATION_SEC
    val v3Frame = if (showV3) {
        ((t / GOOSE_CLAY_TO2D_V3_DURATION_SEC) * 48f).toInt().coerceIn(0, 47)
    } else 47
    val showV4 = t in GOOSE_CLAY_TO2D_V4_START_SEC..GOOSE_CLAY_TO2D_V4_END_SEC
    val v4Frame = if (showV4) {
        (((t - GOOSE_CLAY_TO2D_V4_START_SEC) / GOOSE_CLAY_TO2D_V4_DURATION_SEC) * 60f).toInt().coerceIn(0, 59)
    } else 0
    val v4Alpha = if (showV4) {
        val fadeIn = gooseEase(t, GOOSE_CLAY_TO2D_V4_START_SEC, GOOSE_CLAY_TO2D_V4_START_SEC + 0.09f)
        val fadeOut = 1f - gooseEase(t, 7.18f, GOOSE_CLAY_TO2D_V4_END_SEC)
        fadeIn * fadeOut
    } else 0f
    val snapped = t >= GOOSE_CLAY_TO2D_SNAP_SEC
    val snapAge = (t - GOOSE_CLAY_TO2D_SNAP_SEC).coerceAtLeast(0f)
    val dustRel = if (t >= GOOSE_CLAY_TO2D_DUST_SEC) t - GOOSE_CLAY_TO2D_DUST_SEC else null
    return GooseClayTo2dSample(
        elapsedSec = t,
        dimAlpha = dim,
        showV3InTile = showV3,
        v3Frame = v3Frame,
        showV4 = showV4,
        v4Frame = v4Frame,
        v4Alpha = v4Alpha,
        snapped = snapped,
        snapAgeSec = snapAge,
        dustRelSec = dustRel,
        portalRimActive = t in 0.20f..3.10f,
        snapRimActive = t in GOOSE_CLAY_TO2D_SNAP_SEC..7.70f,
    )
}

internal class GooseClayMachine(initialClip: GooseClayClipId = GooseClayClipId.S00_IDLE) {
    var currentClip: GooseClayClipId = initialClip
        private set
    var targetClip: GooseClayClipId = initialClip
        private set
    var phase: GooseClayPhase = initialPhaseFor(initialClip)
        private set

    private var frame: Float = 0f
    private var loopDirection: Float = 1f
    private var overlapClip: GooseClayClipId? = null
    private var overlapFrame: Float = 0f
    private var overlapAlpha: Float = 0f
    private var popMs: Float = 0f
    private var clockSec: Float = 0f

    fun request(next: GooseClayClipId, immediate: Boolean = false) {
        targetClip = next
        if (next == currentClip && (phase == GooseClayPhase.Intro || phase == GooseClayPhase.Loop)) {
            return
        }
        val curSpec = GooseClayCatalog.spec(currentClip)
        val nextSpec = GooseClayCatalog.spec(next)
        if (immediate || curSpec.kind == GooseClayClipKind.Center || nextSpec.kind == GooseClayClipKind.Center || next == GooseClayClipId.V2_IN) {
            startFresh(next, withPop = false)
            return
        }
        if (currentClip == GooseClayClipId.S00_IDLE) {
            overlapClip = next
            overlapFrame = 0f
            overlapAlpha = 0.01f
            phase = GooseClayPhase.Outro
            popMs = POP_DURATION_MS
            return
        }
        if (phase == GooseClayPhase.Intro && frame <= curSpec.introEnd.toFloat()) {
            phase = GooseClayPhase.ReverseIntro
            overlapClip = null
            overlapFrame = 0f
            overlapAlpha = 0f
            return
        }
        if (phase != GooseClayPhase.Outro) {
            phase = GooseClayPhase.Outro
            if (frame < curSpec.outroStart.toFloat()) {
                frame = curSpec.outroStart.toFloat()
            }
        }
    }

    fun snapStatic(clip: GooseClayClipId): GooseClayDrawState {
        val spec = GooseClayCatalog.spec(clip)
        currentClip = clip
        targetClip = clip
        phase = initialPhaseFor(clip)
        frame = spec.staticFrame.toFloat()
        overlapClip = null
        overlapFrame = 0f
        overlapAlpha = 0f
        popMs = 0f
        return GooseClayDrawState(
            primaryClip = clip,
            primaryFrame = spec.staticFrame,
            primaryAlpha = 1f,
            phase = phase,
            targetClip = clip,
        )
    }

    fun step(dtSec: Float, audioLevel: Float = 0f, voiceReactive: Boolean = false): GooseClayDrawState {
        val dt = dtSec.coerceIn(0f, MAX_DT_SEC)
        clockSec += dt
        val spec = GooseClayCatalog.spec(currentClip)
        val baseFps = spec.fps
        if (popMs > 0f) {
            popMs = (popMs - dt * 1_000f).coerceAtLeast(0f)
        }
        val clampedAudio = audioLevel.coerceIn(0f, 1f)
        val tempo = if (currentClip == GooseClayClipId.R04_VOICE && phase == GooseClayPhase.Loop) {
            0.8f + clampedAudio * 0.8f
        } else 1f

        when (phase) {
            GooseClayPhase.Intro -> {
                frame += dt * baseFps * INTRO_SPEED
                if (frame >= spec.loopStart.toFloat()) {
                    frame = spec.loopStart.toFloat()
                    phase = GooseClayPhase.Loop
                    loopDirection = 1f
                }
            }
            GooseClayPhase.Loop -> {
                if (spec.kind == GooseClayClipKind.Idle) {
                    frame = (frame + dt * baseFps) % spec.frames.toFloat()
                } else if (spec.pingPong) {
                    frame += dt * baseFps * tempo * loopDirection
                    if (frame >= spec.loopEnd.toFloat()) {
                        frame = spec.loopEnd.toFloat()
                        loopDirection = -1f
                    } else if (frame <= spec.loopStart.toFloat()) {
                        frame = spec.loopStart.toFloat()
                        loopDirection = 1f
                    }
                } else {
                    frame += dt * baseFps
                    if (frame > spec.loopEnd.toFloat()) {
                        frame = spec.loopStart.toFloat()
                    }
                }
            }
            GooseClayPhase.OneShot -> {
                frame += dt * baseFps
                if (frame >= (spec.frames - 1).toFloat()) {
                    val next = if (targetClip != currentClip) targetClip else GooseClayClipId.S00_IDLE
                    targetClip = next
                    startFresh(next, withPop = false)
                }
            }
            GooseClayPhase.ReverseIntro -> {
                frame -= dt * baseFps * REVERSE_SPEED
                if (frame <= REVERSE_OVERLAP_FRAMES && targetClip != currentClip) {
                    overlapClip = targetClip
                    overlapFrame += dt * baseFps * 1.1f
                    overlapAlpha = ((REVERSE_OVERLAP_FRAMES - frame.coerceAtLeast(0f)) / REVERSE_OVERLAP_FRAMES).coerceIn(0f, 1f)
                }
                if (frame <= 0f) {
                    val next = targetClip
                    val carry = overlapFrame
                    startFresh(next, withPop = true)
                    frame = carry.coerceAtMost((GooseClayCatalog.spec(next).frames - 1).toFloat())
                }
            }
            GooseClayPhase.Outro -> {
                val activeOverlap = overlapClip
                if (currentClip == GooseClayClipId.S00_IDLE && activeOverlap != null) {
                    frame = (frame + dt * baseFps) % spec.frames.toFloat()
                    overlapFrame += dt * baseFps * 1.1f
                    overlapAlpha += dt * IDLE_CROSSFADE_RATE
                    if (overlapAlpha >= 1f) {
                        val carry = overlapFrame
                        startFresh(activeOverlap, withPop = false)
                        frame = carry.coerceAtMost((GooseClayCatalog.spec(activeOverlap).frames - 1).toFloat())
                    }
                } else {
                    frame += dt * baseFps * OUTRO_SPEED
                    val remaining = (spec.frames - 1).toFloat() - frame
                    if (remaining <= OUTRO_OVERLAP_FRAMES && targetClip != currentClip) {
                        overlapClip = targetClip
                        overlapFrame += dt * baseFps * INTRO_SPEED
                        overlapAlpha = ((OUTRO_OVERLAP_FRAMES - remaining.coerceAtLeast(0f)) / OUTRO_OVERLAP_FRAMES).coerceIn(0f, 1f)
                    }
                    if (frame >= (spec.frames - 1).toFloat()) {
                        val next = targetClip
                        val carry = overlapFrame
                        startFresh(next, withPop = true)
                        frame = carry.coerceAtMost((GooseClayCatalog.spec(next).frames - 1).toFloat())
                    }
                }
            }
        }
        return drawState(clampedAudio, voiceReactive)
    }

    fun drawState(audioLevel: Float = 0f, voiceReactive: Boolean = false): GooseClayDrawState {
        var sx = 1f
        var sy = 1f
        var rotDeg = 0f
        if (popMs > 0f) {
            val p = 1f - popMs / POP_DURATION_MS
            val s = sin(p * PI.toFloat())
            val bounce = sin(p * PI.toFloat() * 2f) * (1f - p)
            sx = 1f - 0.045f * bounce
            sy = 1f + 0.048f * bounce
            val sign = if (currentClip.ordinal % 2 == 0) 1f else -1f
            rotDeg = s * 1.85f * sign
        }
        if (voiceReactive && currentClip == GooseClayClipId.R04_VOICE) {
            val beat = abs(sin(clockSec * 7.14f)) * audioLevel.coerceIn(0f, 1f)
            sy *= (1f + beat * 0.035f)
            sx *= (1f - beat * 0.018f)
        } else if (currentClip == GooseClayClipId.S00_IDLE) {
            sy *= (1f + sin(clockSec * 1.11f) * 0.01f)
        }
        val curSpec = GooseClayCatalog.spec(currentClip)
        val ovClip = overlapClip
        val ovSpec = ovClip?.let(GooseClayCatalog::spec)
        val primaryAlpha = if (ovClip != null) (1f - overlapAlpha * 0.92f).coerceIn(0f, 1f) else 1f
        return GooseClayDrawState(
            primaryClip = currentClip,
            primaryFrame = curSpec.clampFrame(frame.toInt()),
            primaryAlpha = primaryAlpha,
            overlayClip = ovClip,
            overlayFrame = ovSpec?.clampFrame(overlapFrame.toInt()) ?: 0,
            overlayAlpha = if (ovClip != null) overlapAlpha.coerceIn(0f, 1f) else 0f,
            scaleX = sx,
            scaleY = sy,
            rotationDeg = rotDeg,
            phase = phase,
            targetClip = targetClip,
        )
    }

    fun activeClips(): Set<GooseClayClipId> = buildSet {
        add(currentClip)
        add(targetClip)
        overlapClip?.let(::add)
    }

    private fun startFresh(next: GooseClayClipId, withPop: Boolean) {
        val spec = GooseClayCatalog.spec(next)
        currentClip = next
        frame = if (next == GooseClayClipId.V2_IN) spec.loopStart.toFloat() else 0f
        loopDirection = 1f
        overlapClip = null
        overlapFrame = 0f
        overlapAlpha = 0f
        popMs = if (withPop) POP_DURATION_MS else 0f
        phase = initialPhaseFor(next)
    }

    private fun initialPhaseFor(clip: GooseClayClipId): GooseClayPhase = when (GooseClayCatalog.spec(clip).kind) {
        GooseClayClipKind.Idle -> GooseClayPhase.Loop
        GooseClayClipKind.Work, GooseClayClipKind.Voice -> GooseClayPhase.Intro
        GooseClayClipKind.OneShot, GooseClayClipKind.Portal, GooseClayClipKind.Center -> GooseClayPhase.OneShot
    }

    companion object {
        private const val MAX_DT_SEC = 0.05f
        private const val INTRO_SPEED = 1.15f
        private const val OUTRO_SPEED = 2.2f
        private const val REVERSE_SPEED = 2.1f
        private const val REVERSE_OVERLAP_FRAMES = 3.0f
        private const val OUTRO_OVERLAP_FRAMES = 3.5f
        private const val IDLE_CROSSFADE_RATE = 5.8f
        private const val POP_DURATION_MS = 200f
    }
}
