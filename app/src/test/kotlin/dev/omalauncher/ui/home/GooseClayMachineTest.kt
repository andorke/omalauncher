package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GooseClayMachineTest {
    @Test
    fun allWorkScenesAndEasterEggsMapToValidTileClips() {
        for (scene in Goose3DWorkScene.entries) {
            val clip = GooseClayCatalog.clipForWorkScene(scene)
            val spec = GooseClayCatalog.spec(clip)
            assertTrue(spec.frames > 0)
            assertFalse(spec.isTransient)
        }
        for (egg in GooseEasterEgg.entries) {
            val clip = GooseClayCatalog.clipForEasterEgg(egg)
            val spec = GooseClayCatalog.spec(clip)
            assertTrue(spec.frames > 0)
            assertFalse(spec.isTransient)
        }
        assertEquals(12, GooseClayCatalog.allSpecs().size)
    }

    @Test
    fun idleTransitionsToWorkViaDirectCrossfadeAndEntersLoop() {
        val machine = GooseClayMachine(GooseClayClipId.S00_IDLE)
        machine.request(GooseClayClipId.R01_CODE)

        val mid = machine.step(0.05f)
        assertEquals(GooseClayClipId.S00_IDLE, mid.primaryClip)
        assertEquals(GooseClayClipId.R01_CODE, mid.overlayClip)
        assertTrue(mid.overlayAlpha in 0.05f..0.99f)

        var state = mid
        repeat(40) { state = machine.step(0.04f) }
        assertEquals(GooseClayClipId.R01_CODE, state.primaryClip)
        assertEquals(GooseClayPhase.Loop, state.phase)
        assertNull(state.overlayClip)
        val spec = GooseClayCatalog.spec(GooseClayClipId.R01_CODE)
        assertTrue(state.primaryFrame in spec.loopStart..spec.loopEnd)
    }

    @Test
    fun workReactionPingPongsIndefinitelyUntilStateChanges() {
        val machine = GooseClayMachine(GooseClayClipId.S00_IDLE)
        machine.request(GooseClayClipId.R02_SEARCH, immediate = true)
        val spec = GooseClayCatalog.spec(GooseClayClipId.R02_SEARCH)

        var minLoop = Int.MAX_VALUE
        var maxLoop = Int.MIN_VALUE
        repeat(160) {
            val s = machine.step(0.04f)
            if (s.phase == GooseClayPhase.Loop) {
                minLoop = minOf(minLoop, s.primaryFrame)
                maxLoop = maxOf(maxLoop, s.primaryFrame)
            }
        }
        assertEquals(GooseClayClipId.R02_SEARCH, machine.currentClip)
        assertEquals(GooseClayPhase.Loop, machine.phase)
        assertTrue(minLoop >= spec.loopStart)
        assertTrue(maxLoop <= spec.loopEnd)
        assertTrue(maxLoop - minLoop >= 15)
    }

    @Test
    fun cancellingDuringIntroRewindsSmoothlyThroughReverseIntro() {
        val machine = GooseClayMachine(GooseClayClipId.S00_IDLE)
        machine.request(GooseClayClipId.R01_CODE, immediate = true)
        repeat(8) { machine.step(0.04f) }
        assertEquals(GooseClayPhase.Intro, machine.phase)

        machine.request(GooseClayClipId.R03_THINK)
        assertEquals(GooseClayPhase.ReverseIntro, machine.phase)

        var sawOverlap = false
        var last = machine.drawState()
        repeat(45) {
            last = machine.step(0.04f)
            if (last.overlayClip == GooseClayClipId.R03_THINK && last.overlayAlpha > 0f) {
                sawOverlap = true
            }
        }
        assertTrue(sawOverlap)
        assertEquals(GooseClayClipId.R03_THINK, last.primaryClip)
    }

    @Test
    fun switchingBetweenWorkReactionsUsesAcceleratedOutroAndOverlapCrossfade() {
        val machine = GooseClayMachine(GooseClayClipId.S00_IDLE)
        machine.request(GooseClayClipId.R02_SEARCH, immediate = true)
        repeat(35) { machine.step(0.04f) }
        assertEquals(GooseClayPhase.Loop, machine.phase)

        machine.request(GooseClayClipId.R01_CODE)
        assertEquals(GooseClayPhase.Outro, machine.phase)

        var sawOverlap = false
        var sawPop = false
        var last = machine.drawState()
        repeat(45) {
            last = machine.step(0.04f)
            if (last.primaryClip == GooseClayClipId.R02_SEARCH && last.overlayClip == GooseClayClipId.R01_CODE) {
                sawOverlap = true
            }
            if (last.primaryClip == GooseClayClipId.R01_CODE && (last.scaleX != 1f || last.scaleY != 1f)) {
                sawPop = true
            }
        }
        assertTrue(sawOverlap)
        assertTrue(sawPop)
        assertEquals(GooseClayClipId.R01_CODE, last.primaryClip)
    }

    @Test
    fun oneShotReactionReturnsToIdleCleanly() {
        val machine = GooseClayMachine(GooseClayClipId.S00_IDLE)
        machine.request(GooseClayClipId.R05_DONE, immediate = true)
        assertEquals(GooseClayPhase.OneShot, machine.phase)

        repeat(120) { machine.step(0.04f) }
        assertEquals(GooseClayClipId.S00_IDLE, machine.currentClip)
        assertEquals(GooseClayPhase.Loop, machine.phase)
    }

    @Test
    fun snapStaticJumpsToRepresentativeKeyFrameWithoutOverlay() {
        val machine = GooseClayMachine(GooseClayClipId.S00_IDLE)
        val state = machine.snapStatic(GooseClayClipId.R04_VOICE)
        assertEquals(GooseClayClipId.R04_VOICE, state.primaryClip)
        assertEquals(GooseClayCatalog.spec(GooseClayClipId.R04_VOICE).staticFrame, state.primaryFrame)
        assertNull(state.overlayClip)
        assertEquals(1f, state.primaryAlpha, 0.001f)
    }

    @Test
    fun to3dAndTo2dTimelinesAlignWithHapticSnapAndDustMoments() {
        val flight = sampleGooseClayTo3d(200f)
        assertTrue(flight.showLedFlight)
        assertFalse(flight.showV1)
        assertFalse(flight.showV2InTile)

        val handoff = sampleGooseClayTo3d(GOOSE_CLAY_TO3D_LED_ARRIVE_MS)
        assertTrue(handoff.showLedFlight)
        assertTrue(handoff.showV1)
        assertEquals(1f, handoff.ledFlightProgress, 0.001f)
        assertTrue(handoff.ledFlightAlpha in 0.1f..0.9f)
        assertTrue(handoff.v1Alpha in 0.2f..0.95f)

        val kick = sampleGooseClayTo3d(GOOSE_CLAY_TO3D_HAPTIC_MS + 60f)
        assertTrue(kick.showV1)
        assertNotNull(kick.impactProgress)
        assertTrue(kick.v1Frame in 30..36)

        val land = sampleGooseClayTo3d(GOOSE_CLAY_TO3D_TOTAL_MS)
        assertTrue(land.showV2InTile)
        assertEquals(47, land.v2Frame)
        assertEquals(0f, land.dimAlpha, 0.001f)

        val portalOut = sampleGooseClayTo2d(1.0f)
        assertTrue(portalOut.showV3InTile)
        assertFalse(portalOut.showV4)
        assertFalse(portalOut.snapped)

        val snap = sampleGooseClayTo2d(GOOSE_CLAY_TO2D_SNAP_SEC + 0.02f)
        assertTrue(snap.showV4)
        assertTrue(snap.snapped)
        assertEquals(37, snap.v4Frame)
        assertNull(snap.dustRelSec)

        val dust = sampleGooseClayTo2d(GOOSE_CLAY_TO2D_DUST_SEC + 0.5f)
        assertNotNull(dust.dustRelSec)
        assertEquals(0.5f, dust.dustRelSec ?: 0f, 0.001f)
        assertEquals(0f, gooseClayAssemblyTimeSec(GOOSE_CLAY_TO2D_SNAP_SEC), 0.001f)
        assertTrue(gooseClayAssemblyTimeSec(GOOSE_CLAY_TO2D_DURATION_SEC) >= 2.6f)
    }

    @Test
    fun videoSpecsProvideValidMp4TimingsAndVoiceModulation() {
        for (spec in GooseClayCatalog.allSpecs()) {
            assertTrue(spec.assetPath.endsWith(".mp4"))
            assertTrue(spec.videoDurationMs > 0)
            assertTrue(spec.videoLoopStartMs in 0..spec.videoLoopWrapMs)
            assertTrue(spec.videoLoopWrapMs <= spec.videoOutroStartMs)
            assertTrue(spec.videoOutroStartMs <= spec.videoDurationMs)
            assertTrue(spec.videoStaticMs in 0..spec.videoDurationMs)
        }
        val machine = GooseClayMachine(GooseClayClipId.S00_IDLE)
        machine.request(GooseClayClipId.R04_VOICE, immediate = true)
        repeat(35) { machine.step(0.04f, audioLevel = 0.9f, voiceReactive = true) }
        val loud = machine.step(0.05f, audioLevel = 1.0f, voiceReactive = true)
        assertEquals(GooseClayClipId.R04_VOICE, loud.primaryClip)
        assertTrue(loud.scaleY >= 1.0f)
    }
}
