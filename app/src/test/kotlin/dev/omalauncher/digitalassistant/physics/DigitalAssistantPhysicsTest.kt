package dev.omalauncher.digitalassistant.physics

import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.ui.GooseEmotion
import dev.omalauncher.digitalassistant.ui.GooseEmotionResolver
import dev.omalauncher.digitalassistant.ui.GooseFacePainter
import dev.omalauncher.digitalassistant.ui.SideProp
import dev.omalauncher.digitalassistant.ui.SidePropMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class DigitalAssistantPhysicsTest {
    @Test
    fun neckSlidesAroundTheActualCameraWithoutMovingTheHead() {
        val camera = CameraCatch(134f, 86f, 41f, reduceMotion = true)
        for (x in 34..234 step 2) {
            val px = x.toFloat()
            val raw = PointF2(px, -8f)
            val head = PointF2(px, 318f)
            val samples = GooseLiquidGeometry.sampleCubicNeckFromHead(
                raw, PointF2(px, 42f), PointF2(px, 200f), head, 8f,
                camera = camera, timeSec = x / 120f,
            )
            assertEquals(head.x, samples.first().x, 0.01f)
            assertEquals(head.y, samples.first().y, 0.01f)
            assertTrue(samples.zipWithNext().all { (a, b) -> a.y > b.y })
            for (p in samples) {
                assertTrue(hypot(p.x - 134f, p.y - 86f) >= 41f + 2.4f * 8f)
            }
            assertEquals(0f, camera.flinch, 0f)
            assertNull(camera.jump)
        }
    }

    @Test
    fun cameraLeavesDistantNecksUnchangedAndClearsTheLensAtAnAngle() {
        val camera = CameraCatch(540f, 86f, 41f, reduceMotion = false)
        fun neck(x: Float, dx: Float, lens: CameraCatch?) = GooseLiquidGeometry.sampleCubicNeckFromHead(
            PointF2(x, -6f), PointF2(x, 38f),
            PointF2(x + dx * 0.62f, 267f), PointF2(x + dx, 435f), 8f,
            camera = lens,
        )
        assertEquals(neck(220f, 90f, null), neck(220f, 90f, camera))
        for (dx in listOf(-280f, 280f)) {
            for (x in 400..680 step 4) {
                for (p in neck(x.toFloat(), dx, camera)) {
                    assertTrue("root=$x shift=$dx dot=$p", hypot(p.x - 540f, p.y - 86f) >= 41f + 2.4f * 8f)
                }
            }
        }
    }

    @Test
    fun cameraSlowsTheRootNearTheLensAndSoftensTheHeadSwitchAtTheTop() {
        val camera = CameraCatch(540f, 86f, 41f, reduceMotion = false)
        val reduced = CameraCatch(540f, 86f, 41f, reduceMotion = true)
        for (dt in listOf(1f / 30f, 1f / 60f, 1f / 120f)) {
            val speed = 6000f
            assertTrue(-110f + camera.rootSpeed(-110f, speed, dt) * dt < 0f)
            assertTrue(110f + camera.rootSpeed(110f, -speed, dt) * dt > 0f)
            assertEquals(speed, camera.rootSpeed(110f, speed, dt), 0f)
            assertEquals(speed, camera.rootSpeed(-400f, speed, dt), 0f)
            assertEquals(speed, reduced.rootSpeed(0f, speed, dt), 0f)
            assertEquals(20f, camera.headStep(20f, 337f, 3f, dt), 0.01f)
            assertEquals(-220f, camera.headStep(-220f, 650f, 3f, dt), 0.01f)
            assertEquals(-220f, reduced.headStep(-220f, 337f, 3f, dt), 0.01f)
            assertEquals(-1240f * 3f * dt, camera.headStep(-220f, 337f, 3f, dt), 0.01f)
        }
    }

    @Test
    fun bodyAppearsOnlyDuringACrossingAndTucksBackInEvenIfHeldOverTheLens() {
        val camera = CameraCatch(540f, 86f, 41f, reduceMotion = false)
        fun drag(x: Float, time: Float) {
            GooseLiquidGeometry.sampleCubicNeckFromHead(
                PointF2(x, 0f), PointF2(x, 80f), PointF2(x, 300f), PointF2(x, 424f), 8f,
                camera = camera, timeSec = time,
            )
        }
        drag(420f, 0f)
        drag(520f, 0.03f)
        drag(462f, 0.08f)
        assertNull(camera.jump)
        drag(530f, 0.14f)
        drag(555f, 0.18f)
        drag(568f, 0.25f)
        val jump = requireNotNull(camera.jump)
        assertEquals(1f, jump.direction, 0f)
        assertTrue(jump.y - jump.cell * 8f > 127f)
        assertTrue(jump.y + jump.cell * 8f < 424f - 10f * 8f)
        drag(568f, 0.7f)
        assertNull(camera.jump)
        drag(622f, 0.76f)
        drag(490f, 0.81f)
        drag(462f, 0.875f)
        assertEquals(-1f, requireNotNull(camera.jump).direction, 0f)
    }

    @Test
    fun cameraReactionFiresOnceEvenWhenAFastThrowSkipsTheHole() {
        for (direction in listOf(-1f, 1f)) {
            val camera = CameraCatch(540f, 86f, 41f, reduceMotion = false)
            fun pass(offset: Float, time: Float) {
                val x = 540f + offset * direction
                GooseLiquidGeometry.sampleCubicNeckFromHead(
                    PointF2(x, 0f), PointF2(x, 80f), PointF2(x, 300f), PointF2(x, 424f), 8f,
                    camera = camera, timeSec = time,
                )
            }
            pass(-110f, 0f)
            pass(110f, 0.032f)
            pass(5f, 0.095f)
            assertTrue(camera.flinch > 0.8f)
            pass(2f, 0.42f)
            pass(-2f, 0.47f)
            assertEquals(0f, camera.flinch, 0f)
            pass(-130f, 0.6f)
            pass(0f, 0.633f)
            pass(0f, 0.696f)
            assertTrue(camera.flinch > 0.8f)
        }
    }

    @Test
    fun sidePropsRetractBeforeSwitchingAndRespectReducedMotion() {
        val prop = SidePropMotion()
        prop.step(SideProp.Laptop, 0.3f, false)
        assertEquals(1f, prop.reveal)
        prop.step(SideProp.Lamp, 0.05f, false)
        assertEquals(SideProp.Laptop, prop.shown)
        assertTrue(prop.reveal in 0.01f..0.99f)
        prop.step(SideProp.Lamp, 0.12f, false)
        assertEquals(0f, prop.reveal)
        prop.step(SideProp.Lamp, 0.1f, false)
        assertEquals(SideProp.Lamp, prop.shown)
        prop.step(null, 0.01f, true)
        assertNull(prop.shown)
        assertEquals(0f, prop.reveal)
        assertEquals(SideProp.Laptop, SideProp.forState(PresentationMode.Working, false, false))
        assertEquals(SideProp.Lamp, SideProp.forState(PresentationMode.Working, true, false))
        assertEquals(SideProp.Microphone, SideProp.forState(PresentationMode.Listening, false, false))
        assertEquals(SideProp.Question, SideProp.forState(PresentationMode.Approval, false, false))
        assertEquals(SideProp.Envelope, SideProp.forState(PresentationMode.Dialog, false, true))
        assertNull(SideProp.forState(PresentationMode.Idle, false, true))
    }

    @Test
    fun propStaysBetweenTheLastDotAndTheSideActionEvenWhenRotated() {
        for (d in listOf(1f, 2.625f, 3f)) {
            for (height in listOf(92f, 124f, 165f, 248f, 480f)) {
                val lift = PrilivMotion.sideExtension(height * d, 1f, d)
                val floor = (height * 0.5f - if (height > 136f) 48f else 0f) * d
                val root = PrilivMotion.sideRoot(1f, lift, floor, 1f, d)
                assertTrue(root + lift >= 7f * d - 0.001f)
                val lastDot = root + 9f * d
                val slot = SidePropMotion.slot(lastDot, floor, d)
                assertTrue(slot.cell > 0f)
                assertTrue(slot.center - 10f * slot.cell >= lastDot + 4f * d)
                assertTrue(slot.center + 10f * slot.cell <= floor - 4f * d)
            }
        }
        assertEquals(0f, SidePropMotion.slot(30f, 29f, 1f).cell, 0f)
        assertEquals(28f, PrilivMotion.sideRoot(0f, 0f, 0f, 1f, 1f), 0.001f)
    }

    @Test
    fun idleNeckVariesWithoutInterruptingReactions() {
        val neck = GooseNeckMotion()
        neck.play(NeckTrick.DoubleTake)
        assertFalse(neck.playIdle())
        neck.step(2f, true)
        val poses = NeckTrick.entries.map {
            assertTrue(neck.playIdle())
            neck.step(0.35f, true)
            val pose = neck.pose
            neck.step(2f, true)
            assertEquals(NeckPose.Rest, neck.pose)
            pose
        }
        assertEquals(NeckTrick.entries.size, poses.distinct().size)
    }

    @Test
    fun idleWaveTravelsWithoutMovingTheBaseOfThePanel() {
        fun heights(time: Float) = GooseLiquidGeometry.buildBottomBlackSpace(
            390f, 850f, 38f, 180f, 1f, time, 0f, false,
        ).filterIsInstance<ContourOp.Line>().dropLast(1).map { it.p.y }
        val start = heights(0f)
        val next = heights(1.8f)
        assertTrue(start.zip(next).count { (a, b) -> abs(a - b) > 2f } >= 12)
        assertTrue((start + next).all { it in 654f..676f })
    }

    @Test
    fun fiveNeckTricksMoveTheSpineWithoutLosingItsEnds() {
        val root = PointF2(24f, 160f)
        val head = PointF2(24f, 0f)
        val shapes = NeckTrick.entries.map { trick ->
            assertEquals(NeckPose.Rest, trick.pose(0f))
            assertEquals(NeckPose.Rest, trick.pose(1f))
            (1..9).map { frame ->
                val pose = trick.pose(frame / 10f)
                val spine = GooseLiquidGeometry.sampleCubicNeckFromHead(
                    root, PointF2(24f, 104f), PointF2(24f, 48f), head,
                    cell = 4f, pose = pose,
                )
                assertEquals(head.x, spine.first().x, 0.001f)
                assertEquals(head.y, spine.first().y, 0.001f)
                assertTrue(hypot(root.x - spine.last().x, root.y - spine.last().y) <= 4f)
                assertTrue(spine.all { it.x >= 10f })
                assertTrue(spine.zipWithNext().all { (a, b) -> hypot(a.x - b.x, a.y - b.y) in 3.4f..3.9f })
                spine.maxOf { abs(it.x - root.x) }
            }.also { assertTrue(it.max() > 5f) }
        }
        assertEquals(5, shapes.distinct().size)
    }

    @Test
    fun neckCarriesItsPoseThroughInterruptionsAndParksWhenMotionIsDisabled() {
        val neck = GooseNeckMotion()
        neck.play(NeckTrick.Accordion)
        neck.step(0.25f, true)
        val compressed = neck.pose
        assertTrue(compressed.drop > 4f)
        neck.play(NeckTrick.Ripple)
        neck.step(0f, true)
        assertEquals(compressed, neck.pose)
        neck.step(0.016f, false)
        assertEquals(NeckPose.Rest, neck.pose)
        assertFalse(neck.active)
        for (rate in listOf(60, 90, 120)) {
            for (trick in NeckTrick.entries) {
                neck.play(trick)
                repeat((rate * trick.seconds).toInt() + 1) { neck.step(1f / rate, true) }
                assertEquals(NeckPose.Rest, neck.pose)
                assertFalse(neck.active)
            }
        }
    }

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
    fun roundedPerimeterMorphRespectsHardwareCornersAndEmptyWhenInactive() {
        val corners = ScreenCornerRadii(48f, 48f, 52f, 52f)
        assertTrue(GooseLiquidGeometry.buildRoundedPerimeterMorph(360f, 760f, corners, 0.5f, 0f, 1f).isEmpty())
        val ops = GooseLiquidGeometry.buildRoundedPerimeterMorph(360f, 760f, corners, 0.5f, 0.6f, 1f)
        assertTrue(ops.size > 100)
        assertTrue(ops.first() is ContourOp.Move)
        assertTrue(ops.last() === ContourOp.Close)
    }

    @Test
    fun cubicNeckRibbonSamplesUniformlyAndBuildsClosedCasing() {
        val root = PerimeterSample(x = 30f, y = 760f, nx = 0f, ny = -1f, tx = -1f, ty = 0f, wall = PerimeterWall.Bottom)
        val samples = GooseLiquidGeometry.sampleCubicNeckRibbon(
            root = root,
            headX = 180f,
            headY = 420f,
            midLagX = -12f,
            midLagY = 8f,
            cell = 3f,
            dir = 1f,
            inBlackBg = false,
        )
        assertTrue(samples.size >= 16)
        assertTrue(samples.first().u <= 0.01f)
        assertTrue(samples.last().u >= 0.99f)

        val casing = GooseLiquidGeometry.buildLedCasingContour(
            root = root,
            headX = 180f,
            headY = 420f,
            midLagX = -12f,
            midLagY = 8f,
            cell = 3f,
            dir = 1f,
        )
        assertTrue(casing.first() is ContourOp.Move)
        assertTrue(casing.last() === ContourOp.Close)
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
    fun coilPreviewOnlyExtendsTheSelectedPartOfTheNeck() {
        for (side in listOf(PerimeterWall.Left, PerimeterWall.Right)) {
            val ops = GooseLiquidGeometry.buildCoilPocket(400f, side, 400f, 340f, 562f, 110f, 258f, -72f, 1f)
            assertTrue(ops.first() is ContourOp.Move)
            assertTrue(ops.last() === ContourOp.Close)
            val bounds = GooseLiquidGeometry.contourBounds(ops)
            assertEquals(340f, if (side == PerimeterWall.Left) bounds.right else 400f - bounds.left, .01f)
            val points = ops.filterIsInstance<ContourOp.Cubic>().map { it.end }
            assertTrue(points.all {
                val depth = if (side == PerimeterWall.Left) it.x else 400f - it.x
                depth <= 110f || abs(it.y - 328f) <= 129f
            })
        }
    }

    @Test
    fun unifiedSidePocketHasSingleClosedTangentContour() {
        val ops = GooseLiquidGeometry.buildUnifiedSidePocket(
            width = 360f,
            side = PerimeterWall.Right,
            centerY = 300f,
            pocketWidth = 236f,
            pocketHeight = 96f,
            fillet = 34f,
        )
        assertTrue(ops.first() is ContourOp.Move)
        assertTrue(ops.last() === ContourOp.Close)
        val bounds = GooseLiquidGeometry.contourBounds(ops)
        assertEquals(124f, bounds.left, 1f)
        assertTrue(bounds.right >= 360f)
        assertTrue(abs((bounds.top + bounds.bottom) * 0.5f - 300f) < 1f)
    }

    @Test
    fun gestureClassifierCoversBottomToEdgeBackAndOutwardEdgeDismiss() {
        val snapFromBottom = DragSnapshot(
            pointerId = 1L,
            originWall = PerimeterWall.Bottom,
            startX = 180f,
            startY = 700f,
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
            endY = 630f,
            endTimeMs = 1120L,
            kbOpen = false,
            kbTopY = 760f,
            lastSideEdge = PerimeterWall.Left,
        )
        assertTrue(quickFlickUp is GestureOutcome.SnapToSide && quickFlickUp.edge == PerimeterWall.Left)

        val shortSlowPull = GooseGestureClassifier.classifyRelease(
            snapshot = snapFromBottom,
            endX = 180f,
            endY = 640f,
            endTimeMs = 1400L,
            kbOpen = false,
            kbTopY = 760f,
            lastSideEdge = PerimeterWall.Right,
        )
        assertEquals(GestureOutcome.OpenBottomDialog, shortSlowPull)

        val tap = GooseGestureClassifier.classifyRelease(
            snapshot = snapFromBottom,
            endX = 182f,
            endY = 698f,
            endTimeMs = 1090L,
            kbOpen = false,
            kbTopY = 760f,
            lastSideEdge = PerimeterWall.Right,
        )
        assertEquals(GestureOutcome.TapToggle, tap)

        val swipeDownFromBottom = GooseGestureClassifier.classifyRelease(
            snapshot = snapFromBottom,
            endX = 180f,
            endY = 750f,
            endTimeMs = 1220L,
            kbOpen = false,
            kbTopY = 760f,
            lastSideEdge = PerimeterWall.Right,
        )
        assertEquals(GestureOutcome.Dismiss, swipeDownFromBottom)

        val snapFromRight = DragSnapshot(
            pointerId = 2L,
            originWall = PerimeterWall.Right,
            startX = 330f,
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

        val pushOffRightEdge = GooseGestureClassifier.classifyRelease(
            snapshot = snapFromRight,
            endX = 356f,
            endY = 302f,
            endTimeMs = 2120L,
            kbOpen = false,
            kbTopY = 760f,
            lastSideEdge = PerimeterWall.Right,
        )
        assertEquals(GestureOutcome.Dismiss, pushOffRightEdge)
        assertTrue(GooseGestureClassifier.outwardDismissProgress(snapFromRight, 356f, 302f) > 0.5f)

        val snapFromLeft = snapFromRight.copy(originWall = PerimeterWall.Left, startX = 30f)
        val pushOffLeftEdge = GooseGestureClassifier.classifyRelease(
            snapshot = snapFromLeft,
            endX = 4f,
            endY = 302f,
            endTimeMs = 2120L,
            kbOpen = false,
            kbTopY = 760f,
            lastSideEdge = PerimeterWall.Left,
        )
        assertEquals(GestureOutcome.Dismiss, pushOffLeftEdge)
    }

    @Test
    fun motionControllerLiftsDragHeadAboveFingerAndComputesElasticEffects() {
        val d = 3f
        val topInset = 90f
        val midFingerY = 1200f
        val snap = DragSnapshot(1L, PerimeterWall.Bottom, 80f, 2000f, 0L, 1080f, 2410f, d, topInsetPx = topInset)
        val mid = GooseMotionController.dragHeadTarget(540f, midFingerY, snap)
        assertEquals(540f, mid.x, 0.5f)
        assertEquals(midFingerY - GooseMotionController.DRAG_ABOVE_FINGER_DP * d, mid.y, 0.5f)
        val start = GooseMotionController.dragHeadTarget(540f, midFingerY, snap, dragMovedPx = 0f)
        assertEquals(midFingerY, start.y, 0.5f)

        val nearTopFingerY = topInset + 40f * d
        for (fingerX in listOf(30f, 540f, 1050f)) {
            val head = GooseMotionController.dragHeadTarget(fingerX, nearTopFingerY, snap)
            assertTrue(head.y >= topInset + 34f * d)
            assertTrue(head.y <= nearTopFingerY)
            assertTrue(head.x in 36f * d..snap.width - 36f * d)
            assertTrue(hypot(head.x - fingerX, head.y - nearTopFingerY) >= 80f * d)
        }

        val gazeRight = GooseMotionController.computeGazeOffset(vx = 2000f, vy = -1500f, density = d)
        assertTrue(gazeRight.x > 0f && gazeRight.y < 0f)

        val (squashD, squashS) = GooseMotionController.landingSquashScale(0.05f)
        assertTrue(squashD < 1f && squashS > 1f)
        assertEquals(1f to 1f, GooseMotionController.landingSquashScale(0.5f))

        assertTrue(abs(GooseMotionController.headShakeOffsetX(0.035f, d)) > 1f)
        assertEquals(0f, GooseMotionController.headShakeOffsetX(0.35f, d), 0.001f)

        assertEquals(1f, GooseMotionController.dismissRetractScale(0f), 0.001f)
        assertEquals(0f, GooseMotionController.dismissRetractScale(1f), 0.001f)
    }

    @Test
    fun emotionResolverMapsAgentPhasesDragAndPokeCombos() {
        fun resolve(
            mode: PresentationMode = PresentationMode.Idle,
            side: Boolean = false,
            flight: Boolean = false,
            outward: Float = 0f,
            sleep: Float = 0f,
            micDenied: Boolean = false,
            thinking: Boolean = false,
            wake: Boolean = false,
            done: Boolean = false,
            poke: Boolean = false,
            combo: Int = 0,
        ): GooseEmotion = GooseEmotionResolver.resolve(
            mode = mode,
            isSideDocked = side,
            neckInFlight = flight,
            outwardDismissProg = outward,
            sleepMorph = sleep,
            micDenied = micDenied,
            agentThinking = thinking,
            wakeActive = wake,
            doneActive = done,
            pokeActive = poke,
            pokeCombo = combo,
            inputRequested = false,
        )

        assertEquals(GooseEmotion.Shock, resolve(flight = true, outward = 0f))
        assertEquals(GooseEmotion.Error, resolve(flight = true, outward = 0.7f))
        assertEquals(GooseEmotion.Think, resolve(mode = PresentationMode.Working, thinking = true))
        assertEquals(GooseEmotion.Work, resolve(mode = PresentationMode.Working, thinking = false))
        assertEquals(GooseEmotion.Suspicious, resolve(mode = PresentationMode.Approval))
        assertEquals(GooseEmotion.Listen, resolve(mode = PresentationMode.Listening))
        assertEquals(GooseEmotion.Speak, resolve(mode = PresentationMode.Speaking))
        assertEquals(GooseEmotion.Done, resolve(done = true))
        assertEquals(GooseEmotion.Wake, resolve(wake = true))
        assertEquals(GooseEmotion.Sleep, resolve(side = true, sleep = 0.8f))
        assertEquals(GooseEmotion.Cool, resolve(side = true, sleep = 0.1f))
        assertEquals(GooseEmotion.Error, resolve(micDenied = true))
        assertEquals(GooseEmotion.Rage, resolve(poke = true, combo = 3))
        assertEquals(GooseEmotion.Party, resolve(poke = true, combo = 4))
    }

    @Test
    fun seamlessSideMorphTransitionsContinuouslyWithoutThresholdJump() {
        val d = 3f
        val w = 360f * d
        val cy = 360f * d
        val idleOps = GooseLiquidGeometry.buildSeamlessSideMorph(
            width = w,
            side = PerimeterWall.Right,
            centerY = cy,
            morph = 0f,
            depthIdle = GooseLiquidGeometry.SIDE_IDLE_DEPTH_DP * d,
            spanIdle = GooseLiquidGeometry.SIDE_IDLE_SPAN_DP * d,
            pocketWidth = GooseLiquidGeometry.SIDE_POCKET_WIDTH_DP * d,
            pocketHeight = GooseLiquidGeometry.SIDE_POCKET_HEIGHT_DP * d,
            density = d,
        )
        val slightOps = GooseLiquidGeometry.buildSeamlessSideMorph(
            width = w,
            side = PerimeterWall.Right,
            centerY = cy,
            morph = 0.04f,
            depthIdle = GooseLiquidGeometry.SIDE_IDLE_DEPTH_DP * d,
            spanIdle = GooseLiquidGeometry.SIDE_IDLE_SPAN_DP * d,
            pocketWidth = GooseLiquidGeometry.SIDE_POCKET_WIDTH_DP * d,
            pocketHeight = GooseLiquidGeometry.SIDE_POCKET_HEIGHT_DP * d,
            density = d,
        )
        val fullOps = GooseLiquidGeometry.buildSeamlessSideMorph(
            width = w,
            side = PerimeterWall.Right,
            centerY = cy,
            morph = 1f,
            depthIdle = GooseLiquidGeometry.SIDE_IDLE_DEPTH_DP * d,
            spanIdle = GooseLiquidGeometry.SIDE_IDLE_SPAN_DP * d,
            pocketWidth = GooseLiquidGeometry.SIDE_POCKET_WIDTH_DP * d,
            pocketHeight = GooseLiquidGeometry.SIDE_POCKET_HEIGHT_DP * d,
            density = d,
        )
        val b0 = GooseLiquidGeometry.contourBounds(idleOps)
        val bSlight = GooseLiquidGeometry.contourBounds(slightOps)
        val bFull = GooseLiquidGeometry.contourBounds(fullOps)
        assertTrue(abs(bSlight.left - b0.left) < 16f * d)
        assertTrue(bFull.left < b0.left - 180f * d)
        assertTrue(bFull.height > GooseLiquidGeometry.SIDE_POCKET_HEIGHT_DP * d + 50f * d)
    }

    @Test
    fun sideIdle113ContainsCrownBeakAndSleepZWithMargin() {
        val depth = GooseLiquidGeometry.SIDE_IDLE_DEPTH_DP
        val span = GooseLiquidGeometry.SIDE_IDLE_SPAN_DP
        val reach = GooseLiquidGeometry.SIDE_IDLE_REACH_DP
        val cell = GooseLiquidGeometry.SIDE_IDLE_CELL_DP

        fun cushionDepthAtDy(dy: Float): Float = depth * GooseLiquidGeometry.sideCushionEnvelope(dy / span)

        val lift = GooseLiquidGeometry.SIDE_HEAD_LIFT_DP
        val beakTipFromEdge = reach + 6.0f * cell
        assertTrue(cushionDepthAtDy(-lift) - beakTipFromEdge >= 6f)

        val crownTopDy = -lift - 5.4f * cell
        val crownLeftFromEdge = reach + 2.5f * cell
        assertTrue(cushionDepthAtDy(crownTopDy) - crownLeftFromEdge >= 6f)

        val sleepZDy = -lift - 4.22f * cell
        val sleepZFromEdge = reach + 2.9f * cell
        assertTrue(cushionDepthAtDy(sleepZDy) - sleepZFromEdge >= 6f)
    }

    @Test
    fun unifiedDropAndMidlineNeckStayStrictlySynchronized() {
        val d = 3f
        val root = PerimeterSample(x = 360f * d, y = 340f * d, nx = -1f, ny = 0f, tx = 0f, ty = 1f, wall = PerimeterWall.Right)
        val cell = 3.15f * d
        val drop = GooseLiquidGeometry.buildUnifiedObsidianDrop(
            root = root,
            headX = 210f * d,
            headY = 280f * d,
            rotRad = -0.25f,
            midLagX = 12f * d,
            midLagY = -8f * d,
            cell = cell,
            edgeInsetPx = 4f * d,
        )
        assertTrue(drop.ops.size >= 7)
        val samples = GooseLiquidGeometry.sampleCubicNeckFromHead(
            p0 = drop.p0,
            p1 = drop.p1,
            p2 = drop.p2,
            p3 = drop.p3,
            cell = cell,
            startFromHeadPx = 2.0f * cell,
            stretchNorm = drop.stretchNorm,
        )
        assertTrue(samples.size >= 8)
        for (i in 1 until samples.size) {
            val dist = hypot((samples[i].x - samples[i - 1].x).toDouble(), (samples[i].y - samples[i - 1].y).toDouble()).toFloat()
            assertTrue(dist in (cell * 0.7f)..(cell * 1.25f))
        }
    }

    @Test
    fun draggingSendsSmallWavesAcrossTheTopAndBottomAndLargerCrestsAlongBothSides() {
        val insets = GooseLiquidGeometry.computeLocalAnchorInsets(
            width = 360f, height = 760f, corners = ScreenCornerRadii.uniform(36f), focusU = 0.25f,
            intensity = 0.85f, pullEnergy = 1f, wavePhase = 1.7f, density = 1f, drag = 1f, steps = 224,
        )
        for (start in listOf(0, 112)) {
            val horizontal = insets.slice(start + 3..start + 32)
            val vertical = insets.slice(start + 45..start + 103)
            assertTrue(horizontal.min() > 0.4f)
            assertTrue(horizontal.max() in 2f..5.5f)
            assertTrue(vertical.max() - vertical.min() > 9f)
            assertTrue(vertical.max() > horizontal.max() * 2f)
        }
    }

    @Test
    fun restingGooseRetreatsWithTheBackgroundAndStillLeavesRoomForTheBeak() {
        for (frame in 0..10) {
            val sleep = frame / 10f
            val reach = GooseLiquidGeometry.sideReach(sleep)
            assertTrue(reach >= 16f)
            assertTrue(GooseLiquidGeometry.sideDepth(sleep) - reach > 7f * GooseLiquidGeometry.SIDE_IDLE_CELL_DP)
        }
        assertTrue(GooseLiquidGeometry.sideDepth(1f) < GooseLiquidGeometry.SIDE_IDLE_DEPTH_DP - 10f)
    }

    @Test
    fun e01LocalLiquidAnchorStaysLocalizedSmoothAndMonotonic() {
        val d = 3f
        val w = 360f * d
        val h = 760f * d
        val corners = ScreenCornerRadii.uniform(36f * d)
        val insets = GooseLiquidGeometry.computeLocalAnchorInsets(
            width = w,
            height = h,
            corners = corners,
            focusU = 0.25f,
            intensity = 0.85f,
            pullEnergy = 0.7f,
            wavePhase = 2.1f,
            density = d,
            steps = 168,
        )
        val nearFocus = insets[(0.25f * 168).toInt()]
        val opposite = insets[(0.75f * 168).toInt()]
        assertTrue(nearFocus > 4f * d)
        assertTrue(opposite < 0.5f * d)

        val p1 = GooseMotionController.integrateWavePhase(1.0f, 0.016f, 0.2f)
        val p2 = GooseMotionController.integrateWavePhase(p1, 0.016f, 1.0f)
        val p3 = GooseMotionController.integrateWavePhase(p2, 0.016f, 0.0f)
        assertTrue(p1 > 1.0f && p2 > p1 && p3 > p2)
    }

    @Test
    fun eyeBlinksSmoothlyAndStaysClosedInSleep() {
        for (mood in listOf(GooseEmotion.Cool, GooseEmotion.Think, GooseEmotion.Work, GooseEmotion.Speak)) {
            assertEquals(1f, GooseFacePainter.eyeOpenness(mood, 0f), 0.001f)
            assertEquals(0.5f, GooseFacePainter.eyeOpenness(mood, 3.545f), 0.001f)
            assertEquals(0f, GooseFacePainter.eyeOpenness(mood, 3.6f), 0.001f)
            assertEquals(1f, GooseFacePainter.eyeOpenness(mood, 3.75f), 0.001f)
        }
        assertEquals(0f, GooseFacePainter.eyeOpenness(GooseEmotion.Sleep, 0f), 0.001f)
        assertEquals(1f, GooseFacePainter.eyeOpenness(GooseEmotion.Shock, 3.6f), 0.001f)
    }

    @Test
    fun dragHeadingSmoothsNearVerticalAndRageRespectsSafeZone() {
        val d = 3f
        val (sameFacing, nearVertRot) = GooseMotionController.computeDragHeading(
            dx = 2f * d,
            dy = -120f * d,
            vx = 0f,
            vy = -300f * d,
            currentFacing = 1f,
            density = d,
        )
        assertEquals(1f, sameFacing, 0.001f)
        assertTrue(abs(nearVertRot) < 0.05f)

        for (neckSide in listOf(-1f, 1f)) {
            val (facing, _) = GooseMotionController.computeDragHeading(
                dx = neckSide * 30f * d,
                dy = 0f,
                vx = neckSide * 600f * d,
                vy = 0f,
                currentFacing = neckSide,
                density = d,
                neckDx = neckSide * 160f * d,
                neckDy = 12f * d,
            )
            assertEquals(-neckSide, facing, 0.001f)
        }

        val cell = 3.22f * d
        val rage = GooseFacePainter.emotionNeckChoreography(
            emotion = GooseEmotion.Rage,
            timeSec = 0.12f,
            cell = cell,
            dir = 1f,
            voiceLevel = 0.8f,
            compact = false,
            inBlackBg = true,
        )
        assertTrue(rage.headDx <= GooseFacePainter.MAX_FORWARD_HEAD_EXCURSION_CELLS * cell + 0.01f)
    }
}
