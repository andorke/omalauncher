package dev.omalauncher.ui.home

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
