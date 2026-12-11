package dev.omalauncher.digitalassistant.physics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DigitalAssistantPhysicsTest {
    @Test
    fun springOvershootsAndSettlesToParkClock() {
        val sp = Spring1D(value = 0f, stiffness = 210f, damping = 15.5f)
        var peak = 0f
        repeat(240) {
            val v = sp.step(1f, 1f / 60f)
            if (v > peak) peak = v
        }
        assertTrue(peak > 1.02f)
        assertTrue(sp.isSettled(1f))
        assertEquals(1f, sp.value, 0.01f)
    }

    @Test
    fun activationRippleTravelsAllFourEdgesAndStops() {
        val w = 360f
        val h = 760f
        val p = PerimeterTrack.length(w, h)
        val ripple = ActivationRipple()
        val originBottom = w + h + w * 0.5f
        ripple.trigger(originS = originBottom, amplitudePx = 14f, durationSec = 0.56f)

        var sawTop = false
        var sawLeft = false
        var sawRight = false
        var sawBottom = false
        repeat(60) {
            if (ripple.active) {
                if (ripple.displacementAt(w * 0.5f, p) > 1f) sawTop = true
                if (ripple.displacementAt(w + h * 0.5f, p) > 1f) sawRight = true
                if (ripple.displacementAt(w + h + w * 0.5f, p) > 1f) sawBottom = true
                if (ripple.displacementAt(2f * w + h + h * 0.5f, p) > 1f) sawLeft = true
                val bands = GooseLiquidGeometry.buildActivationPerimeterBands(w, h, ripple)
                assertEquals(4, bands.size)
            }
            ripple.step(1f / 60f)
        }
        assertTrue(sawTop && sawRight && sawBottom && sawLeft)
        assertFalse(ripple.active)
        assertEquals(0f, ripple.displacementAt(originBottom, p), 0.0001f)
    }

    @Test
    fun perimeterHysteresisStretchesSideToFortyPercentBeforeRolling() {
        val w = 400f
        val h = 800f
        assertEquals(
            PerimeterWall.Right,
            PerimeterTrack.resolveAnchorWall(
                hx = w - w * 0.39f,
                hy = 200f,
                width = w,
                height = h,
                currentWall = PerimeterWall.Right,
            ),
        )
        assertEquals(
            PerimeterWall.Top,
            PerimeterTrack.resolveAnchorWall(
                hx = w - w * 0.42f,
                hy = 200f,
                width = w,
                height = h,
                currentWall = PerimeterWall.Right,
            ),
        )
        assertEquals(
            PerimeterWall.Bottom,
            PerimeterTrack.resolveAnchorWall(
                hx = w - w * 0.42f,
                hy = 600f,
                width = w,
                height = h,
                currentWall = PerimeterWall.Right,
            ),
        )
    }

    @Test
    fun bottomDragSnapsToNearestSideAndSideDropSnapsToBottom() {
        val w = 360f
        val h = 760f
        val snapY = h - 145f
        assertEquals(
            PerimeterWall.Bottom,
            PerimeterTrack.resolveAnchorWall(180f, h - 60f, w, h, PerimeterWall.Bottom, PerimeterWall.Bottom, snapY),
        )
        assertEquals(
            PerimeterWall.Right,
            PerimeterTrack.resolveAnchorWall(210f, snapY - 10f, w, h, PerimeterWall.Bottom, PerimeterWall.Bottom, snapY),
        )
        assertEquals(
            PerimeterWall.Left,
            PerimeterTrack.resolveAnchorWall(120f, snapY - 10f, w, h, PerimeterWall.Bottom, PerimeterWall.Bottom, snapY),
        )
        assertEquals(
            PerimeterWall.Bottom,
            PerimeterTrack.resolveAnchorWall(220f, h * 0.82f, w, h, PerimeterWall.Right),
        )
    }

    @Test
    fun shortestPerimDeltaWrapsAcrossZeroWithoutJump() {
        val p = PerimeterTrack.length(360f, 760f)
        val delta = PerimeterTrack.shortestPerimDelta(fromS = p - 15f, toS = 20f, perimLen = p)
        assertEquals(35f, delta, 0.001f)
    }

    @Test
    fun sideAndBottomWavesHaveZeroStepAtEndpoints() {
        assertEquals(0f, GooseLiquidGeometry.raisedCosineSquared(-1f), 1e-6f)
        assertEquals(0f, GooseLiquidGeometry.raisedCosineSquared(1f), 1e-6f)
        assertEquals(1f, GooseLiquidGeometry.raisedCosineSquared(0f), 1e-6f)
        val slopeNearEnd = GooseLiquidGeometry.raisedCosineSquared(0.999f) / 0.001f
        assertTrue(slopeNearEnd < 0.01f)

        val rightWave = GooseLiquidGeometry.buildSmoothSideWave(
            width = 360f,
            side = PerimeterWall.Right,
            centerY = 300f,
            depth = 32f,
            halfSpan = 80f,
            timeSec = 1.2f,
            active = true,
            impactWave = 6f,
        )
        val firstWavePoint = (rightWave[2] as ContourOp.Line).p
        val lastWavePoint = (rightWave[rightWave.size - 3] as ContourOp.Line).p
        assertEquals(360.2f, firstWavePoint.x, 0.01f)
        assertEquals(360.2f, lastWavePoint.x, 0.01f)

        val bottomWave = GooseLiquidGeometry.buildSmoothBottomWave(
            height = 760f,
            centerX = 180f,
            depth = 36f,
            halfSpan = 84f,
            timeSec = 0.5f,
            active = true,
            impactWave = 5f,
        )
        val firstBottomPoint = (bottomWave[2] as ContourOp.Line).p
        val lastBottomPoint = (bottomWave[bottomWave.size - 3] as ContourOp.Line).p
        assertEquals(760.2f, firstBottomPoint.y, 0.01f)
        assertEquals(760.2f, lastBottomPoint.y, 0.01f)
    }

    @Test
    fun unifiedSidePocketHasSingleClosedTangentContour() {
        val ops = GooseLiquidGeometry.buildUnifiedSidePocket(
            width = 360f,
            side = PerimeterWall.Right,
            centerY = 300f,
            pocketWidth = 236f,
            pocketHeight = 70f,
            fillet = 44f,
        )
        assertTrue(ops.first() is ContourOp.Move)
        assertTrue(ops.last() === ContourOp.Close)
        val bounds = GooseLiquidGeometry.contourBounds(ops)
        assertEquals(124f, bounds.left, 1f)
        assertTrue(bounds.right >= 360f)
        assertTrue(abs((bounds.top + bounds.bottom) * 0.5f - 300f) < 1f)
    }

    @Test
    fun gestureClassifierCoversBottomToEdgeAndBack() {
        val snapFromBottom = DragSnapshot(
            pointerId = 1L,
            originWall = PerimeterWall.Bottom,
            startX = 180f,
            startY = 740f,
            startTimeMs = 1000L,
            width = 360f,
            height = 760f,
            density = 1f,
        )
        val strongPull = GooseGestureClassifier.classifyRelease(
            snapshot = snapFromBottom,
            endX = 210f,
            endY = 560f,
            endTimeMs = 1280L,
            kbOpen = false,
            kbTopY = 760f,
            lastSideEdge = PerimeterWall.Right,
        )
        assertTrue(strongPull is GestureOutcome.SnapToSide && strongPull.edge == PerimeterWall.Right)

        val quickFlickUp = GooseGestureClassifier.classifyRelease(
            snapshot = snapFromBottom,
            endX = 180f,
            endY = 670f,
            endTimeMs = 1120L,
            kbOpen = false,
            kbTopY = 760f,
            lastSideEdge = PerimeterWall.Left,
        )
        assertTrue(quickFlickUp is GestureOutcome.SnapToSide && quickFlickUp.edge == PerimeterWall.Left)

        val shortSlowPull = GooseGestureClassifier.classifyRelease(
            snapshot = snapFromBottom,
            endX = 180f,
            endY = 675f,
            endTimeMs = 1400L,
            kbOpen = false,
            kbTopY = 760f,
            lastSideEdge = PerimeterWall.Right,
        )
        assertEquals(GestureOutcome.OpenBottomDialog, shortSlowPull)

        val tap = GooseGestureClassifier.classifyRelease(
            snapshot = snapFromBottom,
            endX = 182f,
            endY = 738f,
            endTimeMs = 1090L,
            kbOpen = false,
            kbTopY = 760f,
            lastSideEdge = PerimeterWall.Right,
        )
        assertEquals(GestureOutcome.TapToggle, tap)

        val snapFromRight = DragSnapshot(
            pointerId = 2L,
            originWall = PerimeterWall.Right,
            startX = 340f,
            startY = 300f,
            startTimeMs = 2000L,
            width = 360f,
            height = 760f,
            density = 1f,
        )
        val dropDown = GooseGestureClassifier.classifyRelease(
            snapshot = snapFromRight,
            endX = 180f,
            endY = 620f,
            endTimeMs = 2320L,
            kbOpen = false,
            kbTopY = 760f,
            lastSideEdge = PerimeterWall.Right,
        )
        assertEquals(GestureOutcome.SnapToBottom, dropDown)

        val blockedByKb = GooseGestureClassifier.classifyRelease(
            snapshot = snapFromRight,
            endX = 280f,
            endY = 620f,
            endTimeMs = 2320L,
            kbOpen = true,
            kbTopY = 480f,
            lastSideEdge = PerimeterWall.Right,
        )
        assertTrue(blockedByKb is GestureOutcome.StayOnSide && blockedByKb.targetY <= 436f)
    }
}
