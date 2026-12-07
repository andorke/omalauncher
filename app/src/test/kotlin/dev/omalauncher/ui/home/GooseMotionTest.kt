package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import dev.omalauncher.voice.Act
import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.voice.PlanStepStatus
import dev.omalauncher.voice.goosePlanCompleted
import dev.omalauncher.voice.isReadingDiff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GooseMotionTest {
    @Test fun kickReboundsAtContactAndSettlesIntoTheRegularPose() {
        val pose = GooseKickPose()
        pose.at(0f)
        assertEquals(0f, pose.formation, 0f)
        assertEquals(0f, pose.foot, 0f)
        pose.at(GOOSE_KICK_CONTACT_MS)
        assertTrue(pose.foot > 0.99f)
        val contactRise = pose.rise
        val contactFoot = pose.foot
        pose.at(528f)
        assertTrue(pose.rise > contactRise)
        assertTrue(pose.foot in 0.8f..<contactFoot)
        pose.at(820f)
        assertEquals(1f, pose.formation, 0f)
        assertEquals(0f, pose.rise, 0f)
        assertEquals(0f, pose.foot, 0f)
    }

    @Test fun foldingEndsOnTheMatrixAndNeverUnfolds() {
        var previous = 1f
        for (ms in 0..GOOSE_FOLD_MS.toInt()) {
            val value = gooseFoldVolume(ms.toFloat())
            assertTrue(value in 0f..previous)
            previous = value
        }
        assertEquals(0f, previous, 0f)
        assertEquals(0f, gooseFoldVolume(GOOSE_FOLD_FLAT_MS), 0f)
        assertEquals(0f, gooseFoldVolume(800f), 0f)
    }

    @Test fun theFlatGooseLeavesTheSquareInBothDirectionsAndReturnsToTheGrid() {
        val frame = GooseKingFrames.render(GooseState.Ready, 0f)
        val n = GooseKingFrames.SIZE
        val center = (n - 1) * 0.5f
        fun isOutside(flight: GooseFlatFlight) = frame.indices.any { i ->
            if (frame[i] == GooseKingFrames.OFF) false else {
                val point = flight.project(i % n - center, i / n - center)
                point.x >= n * 0.5f || point.y <= -n * 0.5f
            }
        }
        val kick = GooseKickPose().apply { at(150f) }
        assertEquals(0f, kick.formation, 0f)
        assertTrue(isOutside(gooseFlatFlight(true, 150f)))
        assertEquals(0f, gooseFoldVolume(275f), 0f)
        assertTrue(isOutside(gooseFlatFlight(false, 275f)))
        assertEquals(Offset(3f, -6f), gooseFlatFlight(false, GOOSE_FOLD_MS.toFloat()).project(3f, -6f))
    }

    @Test fun aReversalStartsFromTheDisplayedFlatPose() {
        val before = gooseFlatFlight(false, 265f)
        val resumed = gooseFlatFlight(true, 0f, before, Offset(0.02f, -0.015f))
        assertEquals(before.x, resumed.x, 0.0001f)
        assertEquals(before.y, resumed.y, 0.0001f)
        assertEquals(gooseFlatFlight(true, GOOSE_LIFT_FLAT_MS), gooseFlatFlight(true, GOOSE_LIFT_FLAT_MS, before))
    }

    @Test fun turningBackWhileFlatHeadsStraightToTheGrid() {
        val from = gooseFlatFlight(true, 148f)
        var previousX = from.x
        for (ms in 0..GOOSE_FLAT_RETURN_MS.toInt()) {
            val flight = gooseFlatFlight(false, ms.toFloat(), from)
            assertTrue(flight.x in 0f..previousX)
            previousX = flight.x
        }
        assertEquals(0f, previousX, 0f)
    }

    @Test fun ongoingThreeDimensionalWorkKeepsMovingAndEventsCanSettle() {
        assertFalse(gooseHasContinuousPose(GooseState.Off, null))
        assertFalse(gooseHasContinuousPose(GooseState.Ready, null))
        assertFalse(gooseHasContinuousPose(GooseState.Done, null))
        assertTrue(gooseHasContinuousPose(GooseState.Thinking, null))
        assertTrue(gooseHasContinuousPose(GooseState.Working, MascotActivityKind.Coding))
        assertTrue(gooseHasContinuousPose(GooseState.Listening, null))
        assertEquals(1_400L, gooseMatrixActivityMs(GooseState.Thinking))
    }

    @Test fun activeClipsDrawDistinctFramesAndLeaveNoPixelsBehind() {
        val base = GooseKingFrames.render(GooseState.Ready, 0f)
        val drawings = GooseAction.entries.map { action ->
            val g = base.copyOf()
            paintGooseAction(g, action, 580f)
            assertFalse(base.contentEquals(g))
            val final = base.copyOf()
            paintGooseAction(final, action, action.durationMs.toFloat())
            assertTrue(base.contentEquals(final))
            g.toList()
        }
        assertEquals(GooseAction.entries.size, drawings.distinct().size)
    }

    @Test fun thePlanCueFiresOnlyWhenTheCurrentPlanFinishes() {
        val draft = listOf(PlanStep("0", "Validate", PlanStepStatus.InProgress))
        val done = listOf(draft[0].copy(status = PlanStepStatus.Completed))
        assertTrue(goosePlanCompleted(draft, done))
        assertFalse(goosePlanCompleted(done, done))
        assertFalse(goosePlanCompleted(draft, listOf(done[0].copy(label = "Publish"))))
        assertFalse(goosePlanCompleted(emptyList(), done))

        val withSkippedBefore =
            listOf(
                PlanStep("0", "Validate", PlanStepStatus.Completed),
                PlanStep("1", "Optional", PlanStepStatus.Pending),
            )
        val withSkippedAfter =
            listOf(
                PlanStep("0", "Validate", PlanStepStatus.Completed),
                PlanStep("1", "Optional", PlanStepStatus.Skipped),
            )
        assertTrue(goosePlanCompleted(withSkippedBefore, withSkippedAfter))
        assertFalse(goosePlanCompleted(draft, listOf(draft[0].copy(status = PlanStepStatus.Skipped))))
    }

    @Test fun theDiffCueUsesObservedReadsAndGitCommands() {
        assertTrue(isReadingDiff(LinkEvent.Step(Act(Act.Verb.Read, "changes.diff"))))
        assertTrue(isReadingDiff(LinkEvent.Step(Act(Act.Verb.Run, "git -C /src diff --cached"))))
        assertFalse(isReadingDiff(LinkEvent.Step(Act(Act.Verb.Run, "echo git diff"))))
        assertFalse(isReadingDiff(LinkEvent.Step(Act(Act.Verb.Read, "diff_engine.kt"))))
    }
}
