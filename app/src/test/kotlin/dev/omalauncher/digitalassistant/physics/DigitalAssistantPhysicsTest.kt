package dev.omalauncher.digitalassistant.physics

import androidx.compose.ui.geometry.Size
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.ui.deckRevealBounds
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.ui.GooseEmotion
import dev.omalauncher.digitalassistant.ui.GooseEmotionResolver
import dev.omalauncher.digitalassistant.ui.GooseFacePainter
import dev.omalauncher.digitalassistant.ui.PetrExpression
import dev.omalauncher.digitalassistant.ui.IdleExpression
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class DigitalAssistantPhysicsTest {
    @Test fun fiveCallFlightsCrossOncePerTapAndReturnToRestWithoutTouchingControls() {
        assertEquals(5, CallTrick.entries.size)
        val paths = CallTrick.entries.map { trick ->
            assertTrue(trick.seconds in 1.8f..2.3f)
            val samples = (0..100).map { trick.pose(it / 100f) }
            assertEquals(-1f, samples.first().side, .0001f)
            assertEquals(1f, samples.last().side, .0001f)
            for (end in listOf(samples.first(), samples.last())) {
                assertEquals(16f, end.drop, .0001f)
                assertEquals(0f, end.crownLift, .0001f)
                assertEquals(0f, end.neck.reach, 0f)
                assertEquals(0f, end.neck.drop, 0f)
            }
            assertTrue(samples.all { abs(it.side) <= 1.001f && it.drop in 12f..27f && it.crownLift in 0f..9f })
            assertTrue(samples.zipWithNext().all { (a,b) -> abs(a.side-b.side) < .13f && abs(a.drop-b.drop) < 2f })
            samples.map { it.side to it.drop }
        }
        assertEquals(5, paths.distinct().size)
        assertTrue(CallTrick.Roll.pose(.5f).roll > 3f)
        assertTrue(CallTrick.Crown.pose(.5f).crownLift > 6f)
    }

    @Test fun revealFromEveryEdgeReachesTheExactViewportWithoutReversing() {
        for (size in listOf(Size(310f, 600f), Size(840f, 360f))) {
            for (edge in listOf(DockEdge.Left, DockEdge.Right, DockEdge.Bottom)) {
                fun bounds(t: Float) = deckRevealBounds(size, t, edge, size.height / 2, 200f, 160f, 190f, 1f)
                var previous = bounds(0f)
                for (i in 1..100) {
                    val current = bounds(i / 100f)
                    assertTrue(current.top <= previous.top && current.bottom >= previous.bottom - .01f)
                    if (edge == DockEdge.Left) assertTrue(current.right >= previous.right)
                    if (edge == DockEdge.Right) assertTrue(current.left <= previous.left)
                    assertTrue(abs(current.top - previous.top) <= size.height / 100 + .01f)
                    previous = current
                }
                assertEquals(0f, previous.left, .001f)
                assertEquals(0f, previous.top, .001f)
                assertEquals(size, previous.size)
            }
        }
    }

    @Test
    fun neckEmergesFromTheEdgeAcrossAllCorners() {
        val corners = ScreenCornerRadii(25f, 48f, 40f, 36f)
        val points = (0..2480).map { PerimeterTrack.edgePoint(it.toFloat(), 400f, 840f, corners) }
        assertEquals(0f, points[200].y, .01f)
        assertEquals(400f, points[800].x, .01f)
        assertEquals(840f, points[1440].y, .01f)
        assertEquals(0f, points[2120].x, .01f)
        assertTrue(points.zipWithNext().all { (a, b) -> hypot(a.x - b.x, a.y - b.y) <= 3f })
        assertEquals(points.first(), points.last())
    }

    @Test
    fun wideCutoutsAndReducedMotionKeepTheBodyHidden() {
        for (lens in listOf(CameraCatch(200f, 27f, 65f, false, wide = true), CameraCatch(200f, 27f, 15f, true))) {
            for (frame in 0..100) {
                val s = frame * 4f
                lens.followEdge(s, 2480f, 3f, frame / 60f)
                assertNull(lens.jump)
                assertEquals(0f, lens.contact, 0f)
                assertEquals(0f, lens.flinch, 0f)
            }
        }
    }

    @Test
    fun crossingOppositeTheCameraNeverTriggersTheBodyOrFlinch() {
        val length = PerimeterTrack.length(400f, 840f)
        for (dir in listOf(1f, -1f)) {
            val camera = CameraCatch(200f, 27f, 15f, false)
            for (frame in 0..60) {
                val s = 200f + length / 2f + dir * (frame - 30) * 4f
                camera.followEdge(s, length, 3f, frame / 60f)
                assertNull(camera.jump)
                assertEquals(0f, camera.flinch, 0f)
                assertEquals(0f, camera.contact, 0f)
            }
        }
    }

    @Test
    fun upperThrowKeepsReleaseLengthAroundCornersAndAcrossTheMovingChest() {
        val w = 1080f
        val h = 2280f
        val length = PerimeterTrack.length(w, h)
        val corners = ScreenCornerRadii.uniform(84f)
        for (dir in listOf(-1f, 1f)) for (reach in listOf(248f, 436f, 621f)) {
            val camera = CameraCatch(540f, 86f, 41f, false)
            val glide = PerimeterGlide()
            val start = if (dir > 0) length - 285f else w + 285f
            val end = if (dir > 0) w + 342f else length - 342f
            glide.begin(start)
            val side = if (dir > 0f) PerimeterWall.Right else PerimeterWall.Left
            val origin = PerimeterTrack.edgePoint(start, w, h, corners)
            val flight = requireNotNull(UpperThrow.start(start, end, w, h, origin, null, origin.x + dir * reach, origin.y))
            var overCamera = false
            var reachedSide = false
            for (frame in 1..120) {
                val dt = 1f / 60f
                glide.advance(end, length, 2.75f, dt, camera)
                camera.followEdge(glide.tip, length, 8.66f, frame * dt)
                val root = PerimeterTrack.edgePoint(glide.tip, w, h, corners)
                val head = flight.head(root, camera.jump, w, h, 2.75f, frame * dt, side, glide.arrived(end, length, 2.75f))
                if (head == null) {
                    assertEquals(side, root.wall)
                    assertNull(camera.jump)
                    reachedSide = true
                    break
                }
                val base = PointF2(root.x, root.y)
                val anchor = camera.jump?.neckBase(base) ?: base
                assertEquals(reach, hypot(head.x - anchor.x, head.y - anchor.y), .1f)
                assertTrue(head.x in 65f..1015f && head.y >= 65f)
                if (camera.jump != null) overCamera = true
            }
            assertTrue(overCamera && reachedSide)
        }
    }

    @Test
    fun upperThrowLandsEvenWhenTheTargetIsInsideARoundedCorner() {
        val corners = ScreenCornerRadii.uniform(125f)
        val root = PerimeterTrack.edgePoint(220f, 400f, 820f, corners)
        val flight = requireNotNull(UpperThrow.start(220f, 485f, 400f, 820f, root, null, 220f, 270f))
        val end = PerimeterTrack.edgePoint(485f, 400f, 820f, corners)
        assertTrue(end.ny > 0f)
        assertNull(flight.head(end, null, 400f, 820f, 1f, .4f, PerimeterWall.Right, arrived = true))
    }

    @Test
    fun shortNeckNeverFoldsBackOverTheChest() {
        val camera = CameraCatch(540f, 86f, 41f, false)
        repeat(24) { camera.travel(540f, 8f, it / 60f) }
        val root = PerimeterTrack.samplePerimeter(540f, 1080f, 2280f)
        val drop = GooseLiquidGeometry.buildUnifiedObsidianDrop(
            root, 558f, 298f, 0f, -72f, 36f, 8f, camera = camera,
        )
        val dx = drop.p3.x - drop.p0.x
        val dy = drop.p3.y - drop.p0.y
        val points = listOf(drop.p0, drop.p1, drop.p2, drop.p3)
        assertTrue(points.zipWithNext().all { (a, b) -> (b.x - a.x) * dx + (b.y - a.y) * dy > 0f })
    }

    @Test
    fun throwsFollowBothTopCornersWithoutCuttingAcrossTheScreen() {
        val w = 400f
        val h = 840f
        val length = PerimeterTrack.length(w, h)
        for (dir in listOf(1f, -1f)) {
            val start = if (dir > 0) length - 210f else w + 210f
            val end = if (dir > 0) w + 200f else length - 200f
            val glide = PerimeterGlide()
            glide.begin(start)
            val walls = mutableListOf<PerimeterWall>()
            var previous = start
            repeat(120) {
                glide.advance(end, length, 1f, 1f / 60f, null)
                val step = PerimeterTrack.shortestPerimDelta(previous, glide.tip, length)
                assertTrue(step * dir >= -.01f && abs(step) < 44f)
                val sample = PerimeterTrack.samplePerimeter(glide.tip, w, h)
                if (walls.lastOrNull() != sample.wall) walls.add(sample.wall)
                previous = glide.tip
            }
            assertEquals(listOf(PerimeterWall.Left, PerimeterWall.Top, PerimeterWall.Right),
                if (dir > 0) walls else walls.reversed())
            assertTrue(glide.arrived(end, length, 1f))
            glide.advance(start, length, 1f, 1f / 60f, null)
            assertTrue(PerimeterTrack.shortestPerimDelta(previous, glide.tip, length) * dir < 0f)
        }
    }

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
    fun bodyComesOutOnApproachAndStaysVisibleUntilTheGooseMovesAway() {
        for (dir in listOf(1f, -1f)) {
            val camera = CameraCatch(540f, 86f, 41f, false)
            fun drag(gap: Float, t: Float) = camera.travel(camera.cx - dir * gap, 8f, t)
            drag(150f, 0f)
            drag(92f, .016f)
            assertNotNull(camera.jump)
            for (frame in 2..90) {
                drag((92f - frame * 2f).coerceAtLeast(18f), frame / 60f)
                assertEquals(dir, requireNotNull(camera.jump).direction, 0f)
            }
            val standing = requireNotNull(camera.jump)
            assertTrue(standing.y - standing.cell * 8f > camera.cy + camera.radius)
            drag(18f, 2f)
            assertEquals(standing.phase, requireNotNull(camera.jump).phase, .001f)
            for (i in 1..36) drag(18f + i * 4f, 2f + i / 60f)
            assertNull(camera.jump)
        }
    }

    @Test
    fun offsetCameraIsWithinReachFromTheSideAndFromBelow() {
        val lens = CameraCatch(84f, 83f, 41f, false)
        for (origin in PerimeterWall.entries) {
            val wall = PerimeterTrack.resolveAnchorWall(
                84f, 250f, 1080f, 2280f, origin, origin, topBand = 308f, sideMargin = 99f, camera = lens,
            )
            assertEquals(PerimeterWall.Top, wall)
        }
    }

    @Test
    fun firstSampleAtLensAndSlowMotionNeverMissTheBody() {
        val camera = CameraCatch(540f, 86f, 41f, false)
        for (frame in 0..40) {
            camera.travel(540f + frame * .04f, 8f, frame / 120f)
            assertNotNull(camera.jump)
        }
        assertTrue(requireNotNull(camera.jump).reveal > .99f)
    }

    @Test
    fun rowsStayWithTheHeadAsTheNeckGainsOrLosesALine() {
        val cell = 8f
        for (start in listOf(0f, .85f * cell, 2f * cell)) {
            fun dots(extra: Float): List<NeckSample> {
                val length = start + 40.5f * cell * .96f + extra
                return GooseLiquidGeometry.sampleCubicNeckFromHead(
                    PointF2(0f, length), PointF2(0f, length * 2f / 3f),
                    PointF2(0f, length / 3f), PointF2(0f, 0f), cell, start,
                )
            }
            val startRows = dots(0f)
            for (frame in 1..80) {
                val rows = dots(frame * .25f)
                for (i in 0..28) assertEquals("row $i", startRows[i].y, rows[i].y, .01f)
                assertTrue(rows.zipWithNext().all { (a, b) -> b.y - a.y in .85f * cell..1.05f * cell })
            }
            assertTrue(dots(20f).size > startRows.size)
        }
    }

    @Test
    fun missedFramesDoNotSlowTheMovingAnchorToASingleRefresh() {
        fun seconds(ms: Long) = GooseMotionController.travelSeconds(1L, 1L + ms * 1_000_000L)
        val one = PerimeterGlide()
        val three = PerimeterGlide()
        one.advance(1000f, 3000f, 1f, seconds(50), null)
        repeat(3) { three.advance(1000f, 3000f, 1f, 1f / 60f, null) }
        assertEquals(three.tip, one.tip, .01f)
        assertTrue(seconds(101) >= seconds(100))
        assertTrue(seconds(2000) in 0.05f..0.067f)
        assertEquals(1f / 60f, GooseMotionController.travelSeconds(0L, 2_000_000_000L), .0001f)
    }

    @Test
    fun stretchedNeckReachesPastEveryEdgeWithoutSkippingRows() {
        for ((w, h) in listOf(1080f to 2400f, 2400f to 1080f)) {
            for (s in listOf(w / 2f, w + h / 2f, w * 1.5f + h, w * 2f + h * 1.5f)) {
                val root = PerimeterTrack.edgePoint(s, w, h, ScreenCornerRadii.uniform(60f))
                val cell = 7f
                val depth = (if (root.nx == 0f) h else w) - 48f
                val drop = GooseLiquidGeometry.buildUnifiedObsidianDrop(
                    root, root.x + root.nx * depth, root.y + root.ny * depth, 0f, 0f, 0f, cell,
                )
                val dots = GooseLiquidGeometry.sampleCubicNeckFromHead(
                    drop.p0, drop.p1, drop.p2, drop.p3, cell, 2f * cell, drop.stretchNorm,
                )
                val last = dots.last()
                assertTrue((last.x - root.x) * root.nx + (last.y - root.y) * root.ny < -cell)
                assertEquals(drop.p0.x, last.x, .01f)
                assertEquals(drop.p0.y, last.y, .01f)
                assertTrue(dots.zipWithNext().all { (a, b) ->
                    hypot(a.x - b.x, a.y - b.y) in (cell * .85f)..(cell * 1.05f)
                })
            }
        }
    }

    @Test
    fun cameraRunEmergesAtTheNearEdgeAndFallsBehindTheFarEdge() {
        for (dir in listOf(1f, -1f)) {
            val camera = CameraCatch(540f, 86f, 41f, false)
            val poses = (0..60).mapNotNull { frame ->
                camera.travel(540f + dir * (frame - 30) * 4f, 8f, frame / 120f)
                camera.jump
            }
            assertTrue(poses.size > 20)
            val outside = PointF2(540f, -16f)
            for (pose in poses.filter { it.reveal > .34f }) {
                val root = pose.neckBase(outside)
                assertEquals(pose.x, root.x, .01f)
                assertEquals(pose.y, root.y, .01f)
            }
            assertTrue((poses.first().x - camera.cx) * dir < 0f)
            assertTrue((poses.last().x - camera.cx) * dir > 0f)
            assertTrue(poses.first().y < camera.cy && poses.last().y < camera.cy)
            assertTrue(poses.zipWithNext().all { (a, b) -> b.phase > a.phase })
            assertNull(camera.jump)
        }
    }

    @Test
    fun cameraReactionFiresOnceEvenWhenAFastThrowSkipsTheHole() {
        for (direction in listOf(-1f, 1f)) {
            val camera = CameraCatch(540f, 86f, 41f, reduceMotion = false)
            fun pass(offset: Float, time: Float) {
                camera.travel(540f + offset * direction, 8f, time)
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
    fun callListensLeansAndThinksWithoutSnappingWhenInterrupted() {
        for (fps in listOf(30, 60, 120)) {
            val face = PetrExpression()
            fun frame(emotion: GooseEmotion, hearing: Boolean = false, reduced: Boolean = false) =
                face.step(emotion, 1f / fps, false, reduced, false, 1f, attentive = hearing)
            repeat(fps) { frame(GooseEmotion.Listen) }
            val rest = face.neck.headDx
            repeat(fps) { frame(GooseEmotion.Listen, true) }
            assertTrue(face.neck.headDx > rest + .4f)
            val lean = face.neck.headDx
            frame(GooseEmotion.Think)
            assertTrue(face.neck.headDx > 0f && face.neck.headDx < lean)
            repeat(fps) { frame(GooseEmotion.Think) }
            assertTrue(face.neck.headDx < 0f && face.lookY < 0f && face.thought > .98f)
            frame(GooseEmotion.Speak)
            assertTrue(face.thought > .5f)
            for (state in GooseEmotion.entries) {
                frame(state, reduced = true)
                val frozen = face.neck
                repeat(5) { frame(state, reduced = true) }
                assertEquals(frozen.headDx, face.neck.headDx, .0001f)
                assertEquals(frozen.pitchRad, face.neck.pitchRad, .0001f)
            }
        }
    }

    @Test
    fun idleFacesCycleWithoutRepeatsAndGiveWayToRealWork() {
        val face = PetrExpression(kotlin.random.Random(42))
        val scenes = List(48) { face.startIdle() }
        assertEquals(12, IdleExpression.entries.size)
        assertTrue(scenes.chunked(12).all { it.toSet() == IdleExpression.entries.toSet() })
        assertTrue(scenes.zipWithNext().none { it.first == it.second })
        assertEquals(NeckTrick.entries.toSet(), scenes.mapNotNull { it.trick }.toSet())
        repeat(30) { face.step(GooseEmotion.Sleep, 1f / 60f, true, false, false, 1f) }
        assertNotNull(face.idle)
        face.step(GooseEmotion.Listen, .016f, false, false, false, 1f)
        assertNull(face.idle)
        assertEquals(GooseEmotion.Listen, face.emotion)
        face.startIdle()
        face.step(GooseEmotion.Work, .016f, true, true, false, 1f)
        assertNull(face.idle)
        assertTrue(face.openness < 1f)
    }

    @Test
    fun neckKeepsTheActionClearWithoutReservingSpaceForProps() {
        for (d in listOf(1f, 2.625f, 3f)) {
            for (height in listOf(92f, 124f, 165f, 248f, 480f)) {
                val lift = PrilivMotion.sideExtension(height * d, 1f, d)
                val floor = (height * .5f - if (height > 136f) 48f else 0f) * d
                val root = PrilivMotion.sideRoot(1f, lift, floor, d)
                assertTrue(root + lift >= 7f * d - .001f)
                assertTrue(root + 12f * d <= floor)
            }
        }
        assertEquals(28f, PrilivMotion.sideRoot(0f, 0f, 0f, 1f), .001f)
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
    fun diagonalThrowOnlyCrossesTheOffsetCameraOnce() {
        for (dir in listOf(1f, -1f)) {
            val width = 1080f
            val h = 2280f
            val len = PerimeterTrack.length(width, h)
            val camera = CameraCatch(if (dir > 0) 996f else 84f, 83f, 41f, false)
            val origin = if (dir > 0) PerimeterWall.Left else PerimeterWall.Right
            val glide = PerimeterGlide()
            glide.begin(if (dir > 0) len - 1098f else width + 1098f)
            var seen = 0
            var visible = false
            for (frame in 0..140) {
                val u = (frame / 81f).coerceAtMost(1f)
                val x = width * .5f + dir * (959f * u - 484f)
                val y = 1098f - 908f * u
                val side = PerimeterTrack.samplePerimeter(glide.tip, width, h).wall
                val wall = when {
                    frame <= 100 -> PerimeterTrack.resolveAnchorWall(
                        x, y, width, h, side, origin, topBand = 308f, sideMargin = 99f, camera = camera,
                    )
                    dir > 0f -> PerimeterWall.Right
                    else -> PerimeterWall.Left
                }
                val goal = PerimeterTrack.wallToPerimeterS(wall, x, y, width, h, 0f, 0f)
                glide.advance(goal, len, 2.75f, 1f / 60f, camera)
                camera.followEdge(glide.tip, len, 8.66f, frame / 60f)
                if (camera.jump != null && !visible) seen++
                visible = camera.jump != null
                if (frame == 100) assertTrue(visible)
            }
            assertEquals(1, seen)
            assertFalse(visible)
        }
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

    @Test fun holdingEitherBottomCornerCannotAlternateBetweenTwoAnchors() {
        for (edge in listOf(PerimeterWall.Left, PerimeterWall.Right)) {
            for (inset in 8..132) {
                val x = if (edge == PerimeterWall.Left) inset.toFloat() else 400f - inset
                var wall = edge
                val anchors = List(60) {
                    PerimeterTrack.resolveAnchorWall(x, 710f, 400f, 800f, wall, edge).also { wall = it }
                }
                assertEquals("edge=$edge inset=$inset", 1, anchors.distinct().size)
            }
        }
    }

    @Test fun aVerticalSlideAlongTheEdgeStaysThereEvenOnAFastRelease() {
        for (edge in listOf(PerimeterWall.Left, PerimeterWall.Right)) {
            val x = if (edge == PerimeterWall.Left) 46f else 354f
            val drag = DragSnapshot(3, edge, x, 410f, 0, 400f, 800f, 1f)
            fun release(end: Float, time: Long, keyboard: Boolean = false) =
                GooseGestureClassifier.classifyRelease(drag, end, 710f, time, keyboard, 640f, edge)
            for (duration in listOf(150L, 2200L)) {
                val side = release(x, duration)
                assertTrue(side is GestureOutcome.StayOnSide && side.edge == edge)
                assertEquals(GestureOutcome.SnapToBottom, release(200f, duration))
                assertTrue(release(200f, duration, keyboard = true) is GestureOutcome.StayOnSide)
            }
        }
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

    @Test fun bottomDockHasSeparateEntryAndExitAndUsesTheSameChoiceOnRelease() {
        for (edge in listOf(PerimeterWall.Left, PerimeterWall.Right)) {
            val left = edge == PerimeterWall.Left
            fun x(inset: Float) = if (left) inset else 400f - inset
            val drag = DragSnapshot(3L, edge, x(40f), 400f, 0L, 400f, 800f, 1f)
            var wall = edge
            for ((inset, expected) in listOf(75f to edge, 100f to PerimeterWall.Bottom,
                76f to PerimeterWall.Bottom, 68f to PerimeterWall.Bottom, 42f to edge)) {
                wall = PerimeterTrack.resolveAnchorWall(x(inset), 692f, 400f, 800f, wall, edge)
                assertEquals(expected, wall)
                val result = GooseGestureClassifier.classifyRelease(drag, x(inset), 692f, 750L, false, 800f, edge, wall)
                assertEquals(expected == PerimeterWall.Bottom, result == GestureOutcome.SnapToBottom)
            }
        }
    }

    @Test fun bottomMorphReversesInPlaceAcrossFrameRatesAndHasNoHardLastStep() {
        for (hz in listOf(30, 60, 90, 120)) {
            val morph = GooseMotionController.BottomMorph()
            val dt = 1f / hz
            for (step in 1..hz / 6) morph.step(true, dt)
            val midway = morph.progress
            assertTrue(midway in .33f.. .56f)
            morph.step(false, dt)
            assertTrue(midway - morph.progress in .001f..(7.2f * dt))
            repeat(hz / 2) {
                val previous = morph.progress
                morph.step(true, dt)
                assertTrue(morph.progress - previous in 0f..(4.5f * dt))
            }
            assertEquals(1f, morph.progress, 0f)
            repeat(hz / 4) {
                val previous = morph.progress
                morph.step(false, dt)
                assertTrue(previous - morph.progress in 0f..(7.2f * dt))
            }
            assertEquals(0f, morph.progress, 0f)
        }
    }

    @Test fun bottomMorphUsesOneClosedOutlineAndMatchesBothExistingShapes() {
        for (scale in listOf(1f, 2.75f)) {
            val w = 400f * scale
            val h = 860f * scale
            val root = PerimeterTrack.samplePerimeter(w + h + 40f * scale, w, h)
            val drop = GooseLiquidGeometry.buildUnifiedObsidianDrop(root, w - 40f * scale, h - 152f * scale,
                0f, 0f, 0f, 3.15f * scale)
            fun shape(progress: Float, source: UnifiedDropGeometry? = drop) =
                GooseLiquidGeometry.buildBottomBlackSpace(w, h, w - 40f * scale, 210f * scale, scale,
                    0f, 0f, false, fromDrop = source, arrival = progress)
            assertEquals(drop.ops, shape(0f))
            assertEquals(shape(1f, null), shape(1f))
            var lastTop = h
            for (frame in 1..24) {
                val ops = shape(frame / 24f)
                assertEquals(1, ops.count { it is ContourOp.Move })
                assertEquals(1, ops.count { it == ContourOp.Close })
                val rim = ops.filterIsInstance<ContourOp.Line>().map { it.p }
                assertTrue(rim.all { it.x.isFinite() && it.y.isFinite() })
                val top = rim.minOf { it.y }
                assertTrue(top <= lastTop + scale)
                assertTrue(top <= h - 174f * scale)
                lastTop = top
            }
        }
    }

    @Test
    fun landingWrapsBothEdgesAndKeepsTheNeckInsideOneContour() {
        for (right in listOf(false, true)) {
            val edge = if (right) PerimeterWall.Right else PerimeterWall.Left
            val dock = GooseLiquidGeometry.buildSeamlessSideMorph(400f, edge, 330f, 0f, 65f, 84f, 276f, 200f, 1f)
            val root = PerimeterTrack.samplePerimeter(if (right) 725f else 2075f, 400f, 800f)
            val drop = GooseLiquidGeometry.buildUnifiedObsidianDrop(root, if (right) 370f else 30f, 325f, 0f, 0f, 0f, 3.85f)
            fun land(progress: Float) = GooseLiquidGeometry.buildSeamlessSideMorph(
                400f, edge, 330f, 0f, 65f, 84f, 276f, 200f, 1f, fromDrop = drop, arrival = progress,
            )
            assertEquals(drop.ops, land(0f))
            assertEquals(dock, land(1f))
            for (frame in 1..19) {
                val path = land(frame / 20f)
                assertEquals(dock.size, path.size)
                assertEquals(ContourOp.Close, path.last())
                val points = path.filterIsInstance<ContourOp.Line>().map { it.p }
                assertTrue(points.first().y < 325f && points.last().y > 325f)
                val depth = points.maxOf { if (right) 400f - it.x else it.x }
                assertTrue(depth in 60f..68f)
            }
        }
        for (hz in listOf(30, 60, 90, 120)) {
            val samples = (0..hz).map { GooseMotionController.sideArrival(it.toFloat() / hz, 0f) }
            assertEquals(0f, samples.first(), 0f)
            assertEquals(1f, samples.last(), 0f)
            assertTrue(samples.zipWithNext().all { (a, b) -> b - a in 0f..(9f / hz) })
        }
        assertEquals(0f, GooseMotionController.sideArrival(1f, 84f), 0f)
    }

    @Test
    fun landingStartsAtRestAndHasNoSecondKick() {
        for (rate in listOf(30, 60, 90, 120)) {
            var previous = 1f
            var recovering = false
            for (i in 0..rate) {
                val (depth, span) = GooseMotionController.landingSquashScale(i.toFloat() / rate)
                assertTrue("depth=$depth at frame $i on $rate Hz", depth in .96f..1f)
                assertTrue(span in 1f..1.03f)
                if (depth > previous) recovering = true
                if (recovering) assertTrue(depth >= previous)
                previous = depth
            }
            assertTrue(recovering)
            assertEquals(1f, previous, 0f)
        }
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

        val track = (30..1050 step 5).map {
            GooseMotionController.dragHeadTarget(it.toFloat(), nearTopFingerY, snap, arcAtTop = true)
        }
        assertTrue(track.zipWithNext().all { (a, b) -> b.x >= a.x && hypot(b.x - a.x, b.y - a.y) < 10f })
        val gazeRight = GooseMotionController.computeGazeOffset(vx = 2000f, vy = -1500f, density = d)
        assertTrue(gazeRight.x > 0f && gazeRight.y < 0f)

        val (squashD, squashS) = GooseMotionController.landingSquashScale(0.05f)
        assertTrue(squashD < 1f && squashS > 1f)
        assertEquals(1f to 1f, GooseMotionController.landingSquashScale(0.5f))

        assertTrue(abs(GooseMotionController.headShakeOffsetX(0.035f, d)) > 1f)
        assertEquals(0f, GooseMotionController.headShakeOffsetX(0.35f, d), 0.001f)

        assertEquals(0f, GooseMotionController.dismissTravel(0f), 0f)
        assertEquals(1f, GooseMotionController.dismissTravel(1f), 0f)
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
            call: GooseEmotion? = null,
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
            call = call,
        )

        assertEquals(GooseEmotion.Shock, resolve(flight = true, call = GooseEmotion.Work))
        assertEquals(GooseEmotion.Error, resolve(flight = true, outward = 0.8f, call = GooseEmotion.Speak))
        assertEquals(GooseEmotion.Work, resolve(call = GooseEmotion.Work))
        assertEquals(GooseEmotion.Suspicious, resolve(call = GooseEmotion.Suspicious))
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
    fun dismissalKeepsTheNeckVisibleUntilTheFinalFrames() {
        assertEquals(1f, GooseMotionController.dismissOpacity(.75f), 0f)
        for (frames in listOf(1, 6, 11, 22)) {
            var opacity = GooseMotionController.dismissOpacity(0f)
            assertEquals(1f, opacity, 0f)
            for (frame in 1..frames + 3) {
                val alpha = GooseMotionController.dismissOpacity(frame.toFloat() / frames)
                assertTrue(alpha in 0f..opacity)
                if (frame >= frames) assertEquals(0f, alpha, 0f)
                opacity = alpha
            }
        }
    }

    @Test
    fun downwardDragKeepsTheBottomAnchorEvenInTheRightEdgeZone() {
        val drag = DragSnapshot(1L, PerimeterWall.Bottom, 342f, 600f, 0L, 400f, 800f, 1f)
        assertTrue(GooseGestureClassifier.pullingThroughBottom(drag, 345f, 617f))
        assertTrue(GooseGestureClassifier.pullingThroughBottom(drag, 350f, 738f))
        assertFalse(GooseGestureClassifier.pullingThroughBottom(drag, 340f, 560f))
        assertFalse(GooseGestureClassifier.pullingThroughBottom(drag, 380f, 610f))
        assertFalse(GooseGestureClassifier.pullingThroughBottom(drag.copy(originWall = PerimeterWall.Right), 342f, 730f))
    }

    @Test
    fun neckRetractsThroughItsOwnEdgeFromTheReleasePose() {
        val cell = 8f
        val corners = ScreenCornerRadii.uniform(80f)
        for (s in listOf(540f, 2000f, 3480f, 4020f, 5280f)) {
            val root = PerimeterTrack.edgePoint(s, 1080f, 2400f, corners)
            for (reach in listOf(6f, 50f, 150f)) {
                val x = root.x + root.nx * cell * reach
                val y = root.y + root.ny * cell * reach
                var previous = Float.MAX_VALUE
                for (i in 0..30) {
                    val frame = GooseMotionController.retract(root, x, y, cell, i / 30f)
                    val dx = frame.x - root.x
                    val dy = frame.y - root.y
                    val inside = dx * root.nx + dy * root.ny
                    assertTrue(inside <= previous + .001f)
                    previous = inside
                    assertTrue((frame.root.x - root.x) * root.nx + (frame.root.y - root.y) * root.ny <= .001f)
                    if (i == 0) {
                        assertEquals(root, frame.root)
                        assertEquals(x, frame.x, .001f)
                        assertEquals(y, frame.y, .001f)
                    }
                    if (i == 15) assertTrue(abs(dx * root.tx + dy * root.ty) > cell)
                    if (i == 30) assertTrue(inside < -10f * cell)
                }
            }
        }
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
    fun powerSaverKeepsTheWaveInPhaseAtLowerResolution() {
        fun wave(saving: Boolean) = GooseLiquidGeometry.computeLocalAnchorInsets(
            width = 360f, height = 760f, corners = ScreenCornerRadii.uniform(36f), focusU = .25f,
            intensity = .85f, pullEnergy = 1f, wavePhase = 1.7f, density = 1f, drag = 1f,
            steps = GooseLiquidGeometry.waveSteps(saving),
        )
        val normal = wave(false)
        val saving = wave(true)
        assertTrue(saving.size < normal.size)
        for (i in saving.indices step 2) {
            assertEquals(normal[i * normal.size / saving.size], saving[i], 2f)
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
