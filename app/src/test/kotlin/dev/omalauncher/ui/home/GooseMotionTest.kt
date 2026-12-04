package dev.omalauncher.ui.home

import dev.omalauncher.theme.StyleFile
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
    @Test fun anExistingInstallKeepsItsModelAndCanSelectPlush() {
        val setting = StyleFile.ALL.single { it.key == "agent.mascot-model" }
        assertEquals("led-spheres", setting.default)
        assertEquals("plush-agy", setting.decode("plush-agy"))
    }

    @Test fun kickPlantHoldsAtContactAndSettlesIntoTheRegularPose() {
        val pose = GooseKickPose()
        pose.at(0f)
        assertEquals(0f, pose.formation, 0f)
        assertEquals(0f, pose.foot, 0f)
        pose.at(GOOSE_KICK_CONTACT_MS)
        assertTrue(pose.foot > 0.99f)
        val contactRise = pose.rise
        val contactFoot = pose.foot
        pose.at(528f)
        assertEquals(contactRise, pose.rise, 0f)
        assertEquals(contactFoot, pose.foot, 0f)
        pose.at(820f)
        assertEquals(1f, pose.formation, 0f)
        assertEquals(0f, pose.rise, 0f)
        assertEquals(0f, pose.foot, 0f)
    }

    @Test fun foldingEndsOnTheMatrixAndNeverUnfolds() {
        var previous = 1f
        for (ms in 0..320) {
            val value = gooseFoldVolume(ms.toFloat())
            assertTrue(value in 0f..previous)
            previous = value
        }
        assertEquals(0f, previous, 0f)
        assertEquals(0f, gooseFoldVolume(800f), 0f)
    }

    @Test fun quietScenesReachAFrameThatCanBeHeld() {
        assertEquals(0L, gooseActivityMs(GooseState.Off))
        assertEquals(0L, gooseActivityMs(GooseState.Ready))
        assertTrue(gooseActivityMs(GooseState.Thinking) in 1L..2_000L)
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
    }

    @Test fun theDiffCueUsesObservedReadsAndGitCommands() {
        assertTrue(isReadingDiff(LinkEvent.Step(Act(Act.Verb.Read, "changes.diff"))))
        assertTrue(isReadingDiff(LinkEvent.Step(Act(Act.Verb.Run, "git -C /src diff --cached"))))
        assertFalse(isReadingDiff(LinkEvent.Step(Act(Act.Verb.Run, "echo git diff"))))
        assertFalse(isReadingDiff(LinkEvent.Step(Act(Act.Verb.Read, "diff_engine.kt"))))
    }
}
