package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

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

    @Test
    fun infinityDriftSpawnsAcrossFullSilhouetteFliesMultiDirectionallyAndConvergesToLedTargets() {
        var minBodyX = 1f
        var maxBodyX = 0f
        var minBodyY = 1f
        var maxBodyY = 0f
        for (i in 0 until V4_BODY_SILHOUETTE_XY.size step 2) {
            minBodyX = minOf(minBodyX, V4_BODY_SILHOUETTE_XY[i])
            maxBodyX = maxOf(maxBodyX, V4_BODY_SILHOUETTE_XY[i])
            minBodyY = minOf(minBodyY, V4_BODY_SILHOUETTE_XY[i + 1])
            maxBodyY = maxOf(maxBodyY, V4_BODY_SILHOUETTE_XY[i + 1])
        }
        assertTrue(maxBodyX - minBodyX >= 0.42f)
        assertTrue(maxBodyY - minBodyY >= 0.65f)

        val stage = Rect(56f, 158f, 304f, 406f)
        val sq = Rect(138f, 28f, 222f, 112f)
        val pad = 4f
        val cell = (sq.width - pad * 2f) / GooseKingFrames.SIZE
        val plan = buildThanosAssemblyPlan(GooseKingFrames.render(GooseState.Ready, timeSec = 0f))
        assertTrue(plan.size > 90)

        var minStartX = Float.MAX_VALUE
        var maxStartX = Float.MIN_VALUE
        var minStartY = Float.MAX_VALUE
        var maxStartY = Float.MIN_VALUE
        var midLeftCount = 0
        var midRightCount = 0
        val zonesSeen = HashSet<Int>()

        for (px in plan) {
            val tx = sq.left + pad + (px.gx + 0.5f) * cell
            val ty = sq.top + pad + (px.gy + 0.5f) * cell
            val start = evaluateInfinityDriftLedSample(px.gx, px.gy, px.code, 0f, 0.3f, stage, tx, ty, 1f)
            val mid = evaluateInfinityDriftLedSample(px.gx, px.gy, px.code, 0.45f, 0.85f, stage, tx, ty, 1f)
            val end = evaluateInfinityDriftLedSample(px.gx, px.gy, px.code, 1f, 1.55f, stage, tx, ty, 1f)

            assertFalse(start.x.isNaN() || start.y.isNaN())
            assertFalse(mid.x.isNaN() || mid.y.isNaN())
            assertFalse(end.x.isNaN() || end.y.isNaN())
            assertEquals(start.startX, start.x, 0.01f)
            assertEquals(start.startY, start.y, 0.01f)
            assertTrue(abs(end.x - tx) < 0.05f)
            assertTrue(abs(end.y - ty) < 0.05f)
            assertTrue(start.shardMix > 0.9f)
            assertTrue(end.shardMix < 0.01f)

            minStartX = minOf(minStartX, start.x)
            maxStartX = maxOf(maxStartX, start.x)
            minStartY = minOf(minStartY, start.y)
            maxStartY = maxOf(maxStartY, start.y)
            zonesSeen += start.zone
            if (mid.x < stage.center.x - 42f) midLeftCount++
            if (mid.x > stage.center.x + 42f) midRightCount++
        }

        assertTrue(zonesSeen.size >= 5)
        assertTrue(maxStartX - minStartX >= stage.width * 0.40f)
        assertTrue(maxStartY - minStartY >= stage.height * 0.58f)
        assertTrue(midLeftCount >= 18)
        assertTrue(midRightCount >= 18)

        assertEquals(0, countActiveThanosAshFlakes(0f, frontPass = true))
        assertTrue(countActiveThanosAshFlakes(0.75f, frontPass = false) >= 25)
        assertTrue(countActiveThanosAshFlakes(0.75f, frontPass = true) >= 55)
        assertEquals(0, countActiveThanosAshFlakes(2.15f, frontPass = true))
        assertEquals(0, countActiveThanosAshFlakes(2.15f, frontPass = false))
    }

    @Test
    fun fallbackCanvasDrawsUntilClayFrameIsConfirmedReadyAndVideoAlphaFollowsReadiness() {
        assertFalse(shouldSuppressFallbackCanvas(modeActive = false, mini = false, clayVideoFailed = false, clayFrameReady = false))
        assertTrue(shouldSuppressFallbackCanvas(modeActive = false, mini = false, clayVideoFailed = false, clayFrameReady = true))
        assertFalse(shouldSuppressFallbackCanvas(modeActive = false, mini = false, clayVideoFailed = true, clayFrameReady = true))
        assertFalse(shouldSuppressFallbackCanvas(modeActive = true, mini = false, clayVideoFailed = false, clayFrameReady = true))
        assertFalse(shouldSuppressFallbackCanvas(modeActive = false, mini = true, clayVideoFailed = false, clayFrameReady = true))

        assertFalse(shouldShowClayVideoLayer(clayFrameReady = false, hideForLedFlight = false, hideForAssembly = false))
        assertTrue(shouldShowClayVideoLayer(clayFrameReady = true, hideForLedFlight = false, hideForAssembly = false))
        assertFalse(shouldShowClayVideoLayer(clayFrameReady = true, hideForLedFlight = true, hideForAssembly = false))
        assertFalse(shouldShowClayVideoLayer(clayFrameReady = true, hideForLedFlight = false, hideForAssembly = true))
    }

    @Test
    fun clayVideoWatchdogRetriesOnceThenFailsAndUnblocksStalledCrossfade() {
        assertEquals(
            ClayWatchdogAction.None,
            evaluateClayVideoWatchdog(
                active = true,
                prewarming = false,
                hasFrame = false,
                openedAtMs = 1_000L,
                nowMs = 1_500L,
                retryCount = 0,
                crossfading = false,
                incomingHasFrame = false,
                crossfadeWaitStartMs = 0L,
            ),
        )
        assertEquals(
            ClayWatchdogAction.RetryOpen,
            evaluateClayVideoWatchdog(
                active = true,
                prewarming = false,
                hasFrame = false,
                openedAtMs = 1_000L,
                nowMs = 1_000L + CLAY_FIRST_FRAME_TIMEOUT_MS,
                retryCount = 0,
                crossfading = false,
                incomingHasFrame = false,
                crossfadeWaitStartMs = 0L,
            ),
        )
        assertEquals(
            ClayWatchdogAction.Fail,
            evaluateClayVideoWatchdog(
                active = true,
                prewarming = false,
                hasFrame = false,
                openedAtMs = 1_000L,
                nowMs = 1_000L + CLAY_FIRST_FRAME_TIMEOUT_MS,
                retryCount = CLAY_MAX_FRAME_RETRIES,
                crossfading = false,
                incomingHasFrame = false,
                crossfadeWaitStartMs = 0L,
            ),
        )
        assertEquals(
            ClayWatchdogAction.None,
            evaluateClayVideoWatchdog(
                active = true,
                prewarming = true,
                hasFrame = false,
                openedAtMs = 1_000L,
                nowMs = 5_000L,
                retryCount = 0,
                crossfading = false,
                incomingHasFrame = false,
                crossfadeWaitStartMs = 0L,
            ),
        )
        assertEquals(
            ClayWatchdogAction.CancelStalledCrossfade,
            evaluateClayVideoWatchdog(
                active = true,
                prewarming = false,
                hasFrame = true,
                openedAtMs = 1_000L,
                nowMs = 3_500L,
                retryCount = 0,
                crossfading = true,
                incomingHasFrame = false,
                crossfadeWaitStartMs = 2_000L,
            ),
        )
        assertEquals(
            ClayWatchdogAction.Fail,
            evaluateClayVideoWatchdog(
                active = true,
                prewarming = false,
                hasFrame = false,
                openedAtMs = 0L,
                nowMs = 3_500L,
                retryCount = 0,
                crossfading = true,
                incomingHasFrame = false,
                crossfadeWaitStartMs = 2_000L,
            ),
        )
    }

    @Test
    fun visibilityRecoveryKeyguardPollAndCrossfadeFallbackFollowBounds() {
        assertTrue(shouldRecoverClayVideoOnVisible(wasVisible = false, nowVisible = true, clayVideoFailed = true, recoveryAttempts = 0))
        assertTrue(shouldRecoverClayVideoOnVisible(wasVisible = false, nowVisible = true, clayVideoFailed = true, recoveryAttempts = 1))
        assertFalse(shouldRecoverClayVideoOnVisible(wasVisible = false, nowVisible = true, clayVideoFailed = true, recoveryAttempts = CLAY_MAX_VISIBILITY_RECOVERIES))
        assertFalse(shouldRecoverClayVideoOnVisible(wasVisible = true, nowVisible = true, clayVideoFailed = true, recoveryAttempts = 0))
        assertFalse(shouldRecoverClayVideoOnVisible(wasVisible = false, nowVisible = true, clayVideoFailed = false, recoveryAttempts = 0))

        assertTrue(shouldPollKeyguardUnlock(started = true, obscured = false, interactive = true, locked = true))
        assertFalse(shouldPollKeyguardUnlock(started = true, obscured = false, interactive = true, locked = false))
        assertFalse(shouldPollKeyguardUnlock(started = true, obscured = false, interactive = false, locked = true))
        assertFalse(shouldPollKeyguardUnlock(started = false, obscured = false, interactive = true, locked = true))
        assertFalse(shouldPollKeyguardUnlock(started = true, obscured = true, interactive = true, locked = true))

        assertTrue(shouldStartImmediatelyInsteadOfCrossfade(prevActive = false, activeHasPlayer = true, activeHasFrame = true))
        assertTrue(shouldStartImmediatelyInsteadOfCrossfade(prevActive = true, activeHasPlayer = false, activeHasFrame = true))
        assertTrue(shouldStartImmediatelyInsteadOfCrossfade(prevActive = true, activeHasPlayer = true, activeHasFrame = false))
        assertFalse(shouldStartImmediatelyInsteadOfCrossfade(prevActive = true, activeHasPlayer = true, activeHasFrame = true))
    }

    @Test
    fun clayCrossfadeCurveTransitionDurationsLoopMarginsAndStandbyReuseStaySmooth() {
        assertEquals(0f, smoothstepCrossfade(0L, 360L), 0.0001f)
        assertEquals(0.5f, smoothstepCrossfade(180L, 360L), 0.0001f)
        assertEquals(1f, smoothstepCrossfade(360L, 360L), 0.0001f)
        assertEquals(1f, smoothstepCrossfade(500L, 360L), 0.0001f)
        val early = smoothstepCrossfade(36L, 360L)
        val late = smoothstepCrossfade(324L, 360L)
        assertTrue(early < 0.1f)
        assertTrue(late > 0.9f)
        assertEquals(1f, early + late, 0.001f)

        assertEquals(360L, clayTransitionCrossfadeMs(GooseClayClipId.S00_IDLE, GooseClayClipId.R07_SLEEP))
        assertEquals(360L, clayTransitionCrossfadeMs(GooseClayClipId.R07_SLEEP, GooseClayClipId.S00_IDLE))
        assertEquals(320L, clayTransitionCrossfadeMs(GooseClayClipId.S00_IDLE, GooseClayClipId.R01_CODE))
        assertEquals(260L, clayTransitionCrossfadeMs(GooseClayClipId.R01_CODE, GooseClayClipId.R03_THINK))
        assertEquals(220L, clayTransitionCrossfadeMs(GooseClayClipId.R01_CODE, GooseClayClipId.R05_DONE))
        assertEquals(CLAY_LOOP_CROSSFADE_MS, clayTransitionCrossfadeMs(GooseClayClipId.R07_SLEEP, GooseClayClipId.R07_SLEEP))

        assertTrue(
            shouldDeferTargetChangeDuringCrossfade(
                crossfading = true,
                crossfadeStarted = true,
                incomingClip = GooseClayClipId.R07_SLEEP,
                nextTarget = GooseClayClipId.R03_THINK,
            ),
        )
        assertFalse(
            shouldDeferTargetChangeDuringCrossfade(
                crossfading = true,
                crossfadeStarted = false,
                incomingClip = GooseClayClipId.R07_SLEEP,
                nextTarget = GooseClayClipId.R03_THINK,
            ),
        )
        assertFalse(
            shouldDeferTargetChangeDuringCrossfade(
                crossfading = true,
                crossfadeStarted = true,
                incomingClip = GooseClayClipId.R07_SLEEP,
                nextTarget = GooseClayClipId.R07_SLEEP,
            ),
        )

        assertTrue(
            shouldReuseStandbyLoopSlot(
                exitingClip = GooseClayClipId.R07_SLEEP,
                promotedClip = GooseClayClipId.R07_SLEEP,
                desiredTarget = GooseClayClipId.R07_SLEEP,
                isLoopCrossfade = true,
            ),
        )
        assertFalse(
            shouldReuseStandbyLoopSlot(
                exitingClip = GooseClayClipId.S00_IDLE,
                promotedClip = GooseClayClipId.R07_SLEEP,
                desiredTarget = GooseClayClipId.R07_SLEEP,
                isLoopCrossfade = false,
            ),
        )
        assertFalse(
            shouldReuseStandbyLoopSlot(
                exitingClip = GooseClayClipId.R07_SLEEP,
                promotedClip = GooseClayClipId.R07_SLEEP,
                desiredTarget = GooseClayClipId.S00_IDLE,
                isLoopCrossfade = true,
            ),
        )

        for (spec in GooseClayCatalog.allSpecs().filter { it.pingPong }) {
            assertTrue("${spec.id} wrap must stay strictly before hard-cut outro", spec.videoLoopWrapMs < spec.videoOutroStartMs)
            assertTrue("${spec.id} loop window must exceed prewarm lead", spec.videoLoopWrapMs - spec.videoLoopStartMs > CLAY_LOOP_PREWARM_LEAD_MS)
        }
    }
}
