package dev.omalauncher.digitalassistant.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dev.omalauncher.voice.live.CallTurns
import kotlin.math.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class PetrPauseTest {
    @Test fun panelMovesByItsVisibleDepthEvenIfTheContourExtendsPastTheScreen() {
        for (width in listOf(390f, 960f)) for (depth in listOf(48f, 102f, 290f)) {
            val right = Rect(width - depth, 250f, width + 15f, 490f)
            val left = Rect(-15f, 250f, depth, 490f)
            var last = 0f
            for (ms in listOf(0, 90, 177, 251, 345, 385, 760)) {
                val a = sideRetreat(width, right, false, ms / 1000f)
                val b = sideRetreat(width, left, true, ms / 1000f)
                assertEquals(-a.shift, b.shift, .001f)
                assertTrue(a.shift in last..depth)
                when (ms) {
                    0 -> assertEquals(0f, a.shift, 0f)
                    177 -> assertTrue(a.shift / depth in .43f.. .52f)
                    385, 760 -> assertEquals(depth, a.shift, .001f)
                    else -> assertTrue(a.shift > 0f && a.shift < depth)
                }
                last = a.shift
            }
        }
    }

    @Test fun panelListensBetweenSamplesAndLetsTheAnswerSettle() {
        var time = 0L
        val pause = PetrPause(Random(5)) { time }
        assertFalse(pause.followAssistant(true, .02f, false))
        assertTrue(pause.followAssistant(true, .61f, false))
        time += 150
        assertTrue(pause.followAssistant(true, 0f, false))
        time += 70
        assertFalse(pause.followAssistant(true, 0f, false))
        pause.followAssistant(true, .4f, false)
        assertFalse(pause.followAssistant(false, .7f, true))
        assertFalse(pause.followAssistant(true, 0f, false))
        time += 3999
        repeat(130) { pause.step(.03f, true, false) }
        assertEquals(0f, pause.amount)
        time++
        pause.step(.03f, true, false)
        assertTrue(pause.amount > 0f)
    }

    @Test fun faceFollowsThePanelWithoutACall() {
        val face = PetrExpression()
        val pause = PetrPause()
        fun show(emotion: GooseEmotion, frames: Int) {
            repeat(frames) { face.step(emotion, .016f, false, false, false, 1f, pause = pause) }
        }
        show(GooseEmotion.Listen, 30)
        assertTrue(face.turn > .95f)
        show(GooseEmotion.Think, 25)
        assertTrue(face.thought > .90f && face.turn < .05f)
        show(GooseEmotion.Work, 20)
        assertTrue(face.sent > .8f)
        show(GooseEmotion.Done, 30)
        assertTrue(face.pride > .95f)
        show(GooseEmotion.Error, 30)
        assertTrue(face.alert > .95f && face.crownTilt > .6f)
    }

    @Test fun catchingAnIdlePoseKeepsTheHeadUnderTheFingerAsTheNeckUnfolds() {
        for (dir in listOf(-1f, 1f)) for (pose in PausePose.entries) {
            val pause = PetrPause().apply { width = 320f }
            pause.approach(pose, 2f)
            val root = if (dir > 0) 37f else 283f
            pause.moveHead(root, 90f, 4f, 0f, dir, 0f)
            val grab = Offset(pause.headX, pause.headY)
            repeat(45) { frame ->
                val x = grab.x - frame * dir
                val y = grab.y - frame
                pause.moveHead(x, y, 4f, 0f, dir, frame / 60f, held = true)
                assertEquals(x, pause.headX, .001f)
                assertEquals(y, pause.headY, .001f)
                if (frame == 0) {
                    assertEquals(root, pause.originX, .001f)
                    assertEquals(90f, pause.originY, .001f)
                }
                pause.step(1f / 60f, false, false)
            }
            assertEquals(0f, pause.amount, .001f)
        }
    }

    @Test fun listeningTurnsSmoothlyAndNodsOncePerUtterance() {
        for (hz in listOf(30, 60, 120)) {
            val face = PetrExpression()
            fun advance(seconds: Float, listening: Boolean, hearing: Boolean = false) {
                repeat((hz * seconds).roundToInt()) { face.listen(1f / hz, listening, hearing, false) }
            }
            advance(.1f, true)
            assertTrue(face.turn in .45f..0.75f)
            advance(.32f, true)
            assertTrue(face.turn > .97f)
            advance(.2f, true, true)
            assertTrue(face.listeningNod > .9f)
            advance(.62f, true, true)
            assertEquals(0f, face.listeningNod, 0f)
            advance(.4f, true, true)
            assertEquals(0f, face.listeningNod, 0f)
            advance(.07f, false)
            assertTrue(face.turn in .1f..0.8f)
            val interrupted = face.turn
            face.listen(0f, true, true, false)
            assertEquals(interrupted, face.turn, .0001f)
            advance(.2f, true, true)
            assertTrue(face.turn > .85f)
            assertEquals(face.turn, face.listeningNod, .01f)
            advance(.4f, false)
            assertTrue(face.turn < .01f)
            face.listen(0f, true, true, true)
            assertEquals(1f, face.turn, 0f)
            assertEquals(0f, face.listeningNod, 0f)
            face.listen(0f, false, false, true)
            assertEquals(0f, face.turn, 0f)
        }
    }

    @Test fun gesturesFollowTheHeadOnBothSidesInEveryPose() {
        for (dir in listOf(-1f, 1f)) {
            val pause = PetrPause().apply { width = 320f }
            for (pose in PausePose.entries) {
                pause.approach(pose, 2f)
                pause.moveHead(if (dir > 0) 37f else 283f, 90f, 4f, 0f, dir, 0f)
                with(pause) {
                    assertTrue(hit(headX + dir * 5f * headCell, headY, 1f))
                    assertFalse(hit(headX - dir * 12f * headCell, headY, 1f))
                }
            }
        }
    }

    @Test fun mutedInkIsNeutralAtEveryBrightnessAndCanReverseMidTransition() {
        val face = PetrExpression()
        val colors = listOf(0xFFFF7E29, 0xFFFFD04A, 0xFFF6F7FA, 0xFF6A7282, 0xFFE85D5D, 0xAA7CE38B)
            .map { androidx.compose.ui.graphics.Color(it.toInt()) }
        face.microphone(true, .09f, false)
        val middle = face.quietInk
        face.microphone(false, .02f, false)
        assertTrue(face.quietInk > 0f && face.quietInk < middle)
        repeat(24) { face.microphone(true, .01f, false) }
        assertEquals(1f, face.quietInk)
        for (color in colors) {
            val ink = face.ink(color)
            assertEquals(ink.green, ink.red)
            assertEquals(ink.blue, ink.red)
            assertEquals(ink.alpha, color.alpha)
        }
        face.microphone(false, 0f, true)
        for (color in colors) assertEquals(color, face.ink(color))
    }

    @Test fun welcomeUsesTheSpaceAtOnceAndYieldsToEitherSpeakerOnlyOnce() {
        for (frame in listOf(1, 8, 24, 58)) {
            val pause = PetrPause(Random(41))
            repeat(frame) { pause.step(1f / 60, true, false, welcome = true) }
            assertEquals(PausePose.Close, pause.target)
            val amount = pause.amount
            assertTrue(amount > 0f)
            if (frame >= 24) assertTrue(amount > .75f)
            pause.step(1f / 60, false, false)
            assertNull(pause.target)
            assertTrue(abs(amount - pause.amount) < .12f)
            repeat(28) { pause.step(1f / 60, true, false, welcome = true) }
            assertTrue(pause.amount < .005f)
            assertNull(pause.target)
        }
        val reduced = PetrPause()
        reduced.step(.2f, true, true, welcome = true)
        assertEquals(0f, reduced.amount)
    }

    @Test fun idleWaitsFourSecondsFromTheLastSpokenReplyAcrossPanelChanges() {
        var now = 100L
        val pause = PetrPause(Random(41)) { now }
        pause.step(.016f, true, false, welcome = true)
        assertEquals(PausePose.Close, pause.target)
        pause.step(.016f, false, false)
        pause.replyEnded()
        now += 3999
        pause.step(4f, true, false)
        assertNull(pause.target)
        now += 1
        pause.step(.016f, true, false)
        assertNotNull(pause.target)

        pause.step(.016f, false, false)
        pause.replyEnded()
        now += 2800
        pause.step(2.8f, true, false)
        assertNull(pause.target)
        pause.step(.016f, false, false)
        pause.replyEnded()
        pause.clearPose()
        now += 2000
        pause.step(2f, true, false)
        assertNull(pause.target)
        now += 1999
        pause.step(2f, true, false)
        assertNull(pause.target)
        now++
        pause.step(.016f, true, false)
        assertNotNull(pause.target)
    }

    @Test fun shuffleOnlyAfterSilenceAndNoRepeatsAcrossBags() {
        val pause = PetrPause(Random(41))
        val seen = mutableListOf<PausePose>()
        repeat(30) {
            repeat(80) { pause.step(1f / 60, true, false) }
            assertNull(pause.target)
            repeat(18) { pause.step(1f / 60, true, false) }
            seen += requireNotNull(pause.target)
            pause.step(.2f, false, false)
            assertNull(pause.target)
        }
        assertTrue(seen.zipWithNext().none { it.first == it.second })
        for (bag in seen.chunked(5)) assertEquals(PausePose.entries.toSet(), bag.toSet())
        repeat(1200) { pause.step(1f / 60, true, true) }
        assertNull(pause.target)
        assertEquals(0f, pause.amount, .001f)
        repeat(100) { pause.step(1f / 60, true, false) }
        val first = pause.target
        repeat(1200) { pause.step(1f / 60, true, false) }
        assertNotEquals(first, pause.target)
    }

    @Test fun retargetEveryPoseWithoutJumpingOrFreezingTheBill() {
        for (hz in listOf(60, 120)) for (from in PausePose.entries) for (to in PausePose.entries) {
            if (from == to) continue
            for (at in listOf(10, 50, 90)) {
                val pause = PetrPause()
                pause.width = 360f
                val dt = 1f / hz
                fun frame(target: PausePose?) {
                    pause.approach(target, dt)
                    pause.moveHead(315f, 85f, 4f, 0f, -1f, 0f)
                    assertTrue(pause.amount in 0f..1.001f)
                    assertTrue(pause.headX in 0f..360f)
                    assertTrue(pause.headCell in 3f..7f)
                }
                repeat(hz * 2) { frame(from) }
                repeat(hz * at / 100) { frame(to) }
                val start = pause.headX
                frame(null)
                assertTrue(abs(start - pause.headX) < 18f)
                repeat(hz / 2) { frame(null) }
                assertEquals(315f, pause.headX, .25f)
            }
        }
    }

    @Test fun dictationNeckFreezesBeforeTheNextActivationReusesTheDrawingBuffers() {
        val dots = LedPoints(3).apply { add(10f, 20f) }
        val pose = PetrPause().apply {
            neck = arrayOf(dots)
            neckCell = 4f
        }
        val exit = requireNotNull(pose.snapshot())
        dots.clear()
        pose.neckCell = 0f
        pose.neck = null
        assertNotSame(dots, exit.dots.single())
        assertEquals(4f, exit.cell, 0f)
        assertNull(pose.snapshot())
    }

    @Test fun sideBillReachesTheNearCornerFromBelowWithoutTurningIntoTheNeck() {
        val kind = CrownCatch.Bill
        for (height in listOf(160f, 600f)) for (left in listOf(false, true)) {
            val safe = androidx.compose.ui.geometry.Rect(18f, 12f, 298f, height - 20f)
            val edge = if (left) -1f else 1f
            for (inset in listOf(0f, 30f, 61f, 90f)) {
                val origin = Offset(if (left) safe.left + inset else safe.right - inset, safe.center.y)
                val site = crownSite(kind, true, left, origin, safe, 4.82f)
                assertEquals(edge, site.sign, 0f)
                val start = origin - site.at
                val launch = Offset(start.x * site.sign, start.y) / site.cell
                fun frame(t: Float) = crownFrame(kind, true, t, launch, .05f)
                val contact = frame(kind.contact)
                assertTrue(frame(1.1f).head.y > contact.head.y + 6f)
                assertTrue(contact.angle in .5f..1f)
                assertTrue(contact.head.y > contact.crown.y + 3f)
                assertTrue(contact.head.x > contact.crown.x + 4f)
                val a = contact.angle
                val tipHeight = .5f + .72f * contact.jaw
                val tip = contact.head + Offset(-6f * cos(a) + tipHeight * sin(a), -6f * sin(a) - tipHeight * cos(a))
                val rim = contact.crown + Offset(cos(contact.rotation), sin(contact.rotation)) * 2f
                assertTrue((rim - tip).getDistance() < .65f)
            }
        }
    }

    @Test fun fullHeadAndNeckAreVisibleBeforeBothCatchesEvenFromTheBottomCorner() {
        for (width in listOf(320f, 360f, 740f)) {
            val safe = androidx.compose.ui.geometry.Rect(12f, 44f, width - 18f, if (width > 400) 292f else 596f)
            for (kind in CrownCatch.entries) for (side in listOf(true, false)) for (left in listOf(true, false)) {
                for (start in listOf(Offset(3f, 8f), Offset(width - 1f, 620f), safe.center)) {
                    val site = crownSite(kind, side, left, start, safe, 5.16f)
                    val launch = start - site.at
                    for (step in 110..((kind.contact + .44f) * 100).roundToInt()) {
                        val f = crownFrame(kind, side, step / 100f,
                            Offset(launch.x * site.sign, launch.y) / site.cell, .05f, 100f)
                        val head = site.at + Offset(f.head.x * site.sign, f.head.y) * site.cell
                        val bill = head - Offset(cos(f.angle) * site.sign, sin(f.angle)) * (6f * site.cell)
                        assertTrue(safe.deflate(3.6f * site.cell).contains(head))
                        assertTrue(safe.deflate(1.2f * site.cell).contains(bill))
                        assertTrue(safe.bottom - head.y >= 6f * site.cell)
                    }
                }
            }
        }
    }

    @Test fun shorterFarewellKeepsBothPickupsAtNaturalSpeed() {
        assertEquals(2.52f, FAREWELL_SECONDS, .001f)
        assertEquals(0f, farewellTime(0f), .001f)
        for (i in 1..252) assertTrue(farewellTime(i / 100f) > farewellTime((i - 1) / 100f))
        for (kind in CrownCatch.entries) {
            val time = if (kind == CrownCatch.Head) 1.37f else 1.61f
            assertEquals(kind.contact, farewellTime(time), .001f)
            assertEquals(kind.contact + .4f, farewellTime(time + .4f), .001f)
        }
        assertEquals(2.86f, farewellTime(FAREWELL_SECONDS), .001f)
    }

    @Test fun crownFloatsNearReleaseAndClearsTheEdgeEvenFromFarAway() {
        val origin = Offset(.8f, .7f)
        for (kind in CrownCatch.entries) for (side in listOf(true, false)) {
            fun frame(t: Float) = crownFrame(kind, side, t, origin, .1f, 85f)
            assertEquals(origin, frame(0f).crown)
            for (step in 0..120) {
                val f = frame(kind.contact * step / 120f)
                assertTrue(f.crown.y <= origin.y + .001f)
                assertTrue((f.crown - origin).getDistance() <= 1.65f)
                assertTrue(abs(f.rotation) < .24f)
            }
            val end = frame(farewellTime(FAREWELL_SECONDS))
            assertTrue(if (side) end.crown.x > 90f else end.crown.y > 90f)
        }
    }

    @Test fun crownAttachesContinuouslyThenLeavesTheScreen() {
        for (kind in CrownCatch.entries) for (side in listOf(true, false)) {
            fun frame(t: Float) = crownFrame(kind, side, t, Offset(18f, -6f), .1f)
            val a = frame(kind.contact - .001f)
            val b = frame(kind.contact)
            assertTrue((a.crown - b.crown).getDistance() < .01f)
            assertTrue((b.head - a.head).getDistance() < .01f)
            assertEquals(sin(a.rotation), sin(b.rotation), .003f)
            assertEquals(if (kind == CrownCatch.Head) 3.437f else 8.119f, (b.head - b.crown).getDistance(), .01f)
            val end = frame(farewellTime(FAREWELL_SECONDS))
            assertTrue(if (side) end.crown.x > 25f else end.crown.y > 20f)
        }
    }

    @Test fun coilJoinsMatchTheVerticalNeckAndTailOnEveryEdge() {
        for (side in listOf(1f, -1f)) for (at in listOf(0f, 1f)) {
            val t = if (at == 0f) .0001f else .9999f
            assertEquals(0f, coilX(at), .0001f)
            assertEquals(CoilLayout.pitch * at, coilY(at), .001f)
            assertTrue(abs(side * (coilX(t) - coilX(at)) / (coilY(t) - coilY(at))) < .01f)
        }
    }

    @Test fun repeatedPollingDoesNotTakeTheFloor() {
        val turns = CallTurns()
        assertFalse(turns.firstStatus("a"))
        turns.speech(true)
        assertTrue(turns.committed())
        assertTrue(turns.firstStatus("a"))
        assertTrue(turns.firstStatus("b"))
        repeat(20) { assertFalse(turns.firstStatus("a")) }
        turns.speech(true)
        assertTrue(turns.committed())
        assertTrue(turns.firstStatus("a"))
        turns.background()
        assertFalse(turns.firstStatus("c"))
    }
}
