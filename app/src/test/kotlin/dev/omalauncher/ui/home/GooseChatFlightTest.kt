package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GooseChatFlightTest {
    @Test fun leavingSettled3dUsesTheExistingSnapForEveryModeSettingChange() {
        assertEquals(GooseModeRoute.Snap, gooseModeRoute(true, false, false, false, true))
        assertEquals(GooseModeRoute.Morph, gooseModeRoute(false, true, false, false, true))
        assertEquals(GooseModeRoute.RewindSnap, gooseModeRoute(true, true, true, false, true))
        assertEquals(GooseModeRoute.Snap, gooseModeRoute(true, false, true, false, true))
        assertEquals(GooseModeRoute.Morph, gooseModeRoute(true, false, false, true, true))
        assertEquals(GooseModeRoute.Morph, gooseModeRoute(true, false, false, false, false))
    }

    @Test fun bothStagesStayBelowTheTileWithKeyboardAndDuringResize() {
        for (height in listOf(1f, 230f, 300f, 426f, 620f, 2000f)) {
            for (ratio in listOf(.45f, .48f)) {
                val stage = computeGooseClayStageRect(1080f, height, ratio, 235f)
                assertTrue(stage.top >= minOf(235f, height - 1f) - .01f)
                assertTrue(stage.bottom <= height + .01f && stage.width > 0f)
                assertEquals(540f, stage.center.x, .01f)
            }
        }
    }

    @Test fun onlyWorking2dPosesNeedAnUnboundedClock() {
        for (state in listOf(GooseState.Thinking, GooseState.Working, GooseState.Read, GooseState.Tool, GooseState.Text)) {
            assertTrue(gooseMatrixHasContinuousPose(state))
        }
        for (state in listOf(GooseState.Off, GooseState.Ready, GooseState.Done, GooseState.Failed, GooseState.Ask)) {
            assertTrue(!gooseMatrixHasContinuousPose(state))
        }
    }

    @Test fun aSleepingAgentUsesTheAwakeMascotDuringEitherTransition() {
        assertEquals(GooseState.Ready, GooseState.Off.awakeForTransition())
        assertEquals(Goose3DWorkScene.Idle, resolveGoose3DWorkScene(GooseState.Off.awakeForTransition(), null))
        assertEquals(GooseState.Working, GooseState.Working.awakeForTransition())
    }

    @Test fun finishingTheStageClearsEveryTemporaryLayer() {
        val projection = GooseProjection()
        projection.stageActive.value = true
        projection.stageDim.floatValue = .54f
        projection.clayTo3dActive.value = true
        projection.clayTo3dV1Playing.value = true
        projection.clayTo3dV2Playing.value = true
        projection.clayTo3dElapsedMs.floatValue = 1_200f
        projection.clayTo3dFlatFrame.value = ByteArray(1)
        projection.finishStage()
        assertEquals(false, projection.stageActive.value)
        assertEquals(0f, projection.stageDim.floatValue, 0f)
        assertEquals(false, projection.clayTo3dActive.value)
        assertEquals(false, projection.clayTo3dV1Playing.value)
        assertEquals(false, projection.clayTo3dV2Playing.value)
        assertEquals(0f, projection.clayTo3dElapsedMs.floatValue, 0f)
        assertNull(projection.clayTo3dFlatFrame.value)
    }
}
