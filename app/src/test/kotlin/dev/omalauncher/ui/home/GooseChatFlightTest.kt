package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GooseChatFlightTest {
    private val stage = checkNotNull(gooseChatViewport(Rect(148f, 9f, 252f, 113f), Size(400f, 670f)))

    @Test fun leavingSettled3dUsesTheExistingSnapForEveryModeSettingChange() {
        assertEquals(GooseModeRoute.Snap, gooseModeRoute(true, false, false, false, true))
        assertEquals(GooseModeRoute.Morph, gooseModeRoute(false, true, false, false, true))
        assertEquals(GooseModeRoute.RewindSnap, gooseModeRoute(true, true, true, false, true))
        assertEquals(GooseModeRoute.Snap, gooseModeRoute(true, false, true, false, true))
        assertEquals(GooseModeRoute.Morph, gooseModeRoute(true, false, false, true, true))
        assertEquals(GooseModeRoute.Morph, gooseModeRoute(true, false, false, false, false))
    }

    @Test fun stageDimmingStartsAndEndsClearAndReversesFromTheVisibleAlpha() {
        assertEquals(0f, gooseFlightDim(0f, GOOSE_CHAT_LIFT_MS), 0f)
        assertEquals(.54f, gooseFlightDim(400f, GOOSE_CHAT_LIFT_MS), .001f)
        assertEquals(0f, gooseFlightDim(GOOSE_CHAT_LIFT_MS, GOOSE_CHAT_LIFT_MS), 0f)
        val current = gooseFlightDim(1_900f, GOOSE_CHAT_LIFT_MS)
        assertEquals(current, gooseFlightDim(0f, GOOSE_CHAT_REDIRECT_MS, current), 0f)
        for (frame in 0..200) {
            assertTrue(gooseFlightDim(frame * 12f, GOOSE_CHAT_LIFT_MS) in 0f..0.54f)
        }
    }

    @Test fun viewportChangeKeepsTheSameScreenPositionAndSize() {
        val current = gooseChatLayer(stage, 980f, true)
        val moved = checkNotNull(gooseChatViewport(Rect(132f, 49f, 220f, 137f), Size(400f, 510f)))
        val rebased = gooseRebaseLayer(current, stage, moved)
        assertEquals(stage.origin + current.offset, moved.origin + rebased.offset)
        assertEquals(current.scale * stage.tileSize, rebased.scale * moved.tileSize, .001f)
    }

    @Test
    fun chatKickBeginsAndLandsInTheTileAndContinuesTurningAfterContact() {
        val start = gooseChatLayer(stage, 0f, true)
        val ready = gooseChatLayer(stage, GOOSE_CHAT_LIFT_FLAT_MS, true)
        val impact = gooseChatLayer(stage, GOOSE_CHAT_KICK_CONTACT_MS, true)
        val end = gooseChatLayer(stage, GOOSE_CHAT_LIFT_MS, true)
        assertEquals(GooseChatLayer(Offset.Zero, 1f), start)
        assertTrue(ready.offset.x < 0f)
        assertTrue(ready.offset.y > 0f)
        assertTrue(abs(impact.offset.x - stage.target.x) < 30f)
        assertTrue(abs(impact.offset.y - stage.target.y) < 30f)
        assertTrue(impact.scale > 1.8f)
        assertEquals(GooseChatLayer(Offset.Zero, 1f), end)

        val kick = GooseKickPose()
        kick.at(GOOSE_CHAT_KICK_CONTACT_MS, chat = true)
        assertEquals(1f, kick.formation, .002f)
        assertEquals(1f, kick.foot, .002f)
        val contactAngle = kick.yaw
        kick.at(GOOSE_CHAT_KICK_CONTACT_MS + 180f, chat = true)
        assertTrue(kick.yaw > contactAngle)
        assertTrue(kick.foot < .95f)
    }

    @Test
    fun interruptedFlightStartsFromTheDisplayedLayerAndFoldNeverReappears() {
        val current = gooseChatLayer(stage, 1020f, true)
        assertEquals(current, gooseChatLayer(stage, 0f, false, current))
        assertEquals(GooseChatLayer(Offset.Zero, 1f), gooseChatLayer(stage, GOOSE_CHAT_REDIRECT_MS, false, current))
        val resumed = gooseChatLayer(stage, GOOSE_CHAT_LIFT_FLAT_MS, true, current, GOOSE_CHAT_LIFT_FLAT_MS)
        assertEquals(current.offset.x, resumed.offset.x, .001f)
        assertEquals(current.offset.y, resumed.offset.y, .001f)
        assertEquals(current.scale, resumed.scale, .001f)
        var previous = 1f
        for (frame in 0..100) {
            val volume = gooseChatFoldVolume(GOOSE_CHAT_FOLD_MS * frame / 100f, GOOSE_CHAT_FOLD_MS)
            assertTrue(volume <= previous)
            previous = volume
        }
        assertEquals(0f, previous, 0f)
    }

    @Test
    fun theSidePortalTransfersOneGooseAndTheSnapKeepsItsOwnTiming() {
        val square = Offset(200f, 61f)
        val focus = Offset(200f, 239f)
        val source = gooseSnapPortalPose(0f, square, focus, 400f)
        assertEquals(square, source.goose)
        assertEquals(1f, source.visibility, .001f)
        val pull = gooseSnapPortalPose(GOOSE_SNAP_PORTAL_TRANSFER_SEC - .01f, square, focus, 400f)
        assertTrue(pull.visibility < .01f)
        val transfer = gooseSnapPortalPose(GOOSE_SNAP_PORTAL_TRANSFER_SEC, square, focus, 400f)
        assertEquals(transfer.door, transfer.goose)
        assertTrue(transfer.door.x < square.x)
        assertEquals(0f, transfer.visibility, .001f)
        assertTrue(transfer.destinationOpen > 0f)
        val snap = gooseSnapPortalPose(GOOSE_SNAP_SCENE_CONTACT_SEC, square, focus, 400f)
        assertEquals(focus, snap.goose)
        assertEquals(1f, snap.illumination, .001f)
        assertTrue(snap.destinationOpen in 0.08f..0.5f)
        assertEquals(THANOS_SNAP_MOMENT_SEC, gooseSnapTime(GOOSE_SNAP_SCENE_CONTACT_SEC), .001f)
        assertEquals(THANOS_SNAP_DURATION_SEC, gooseSnapTime(GOOSE_SNAP_SCENE_DURATION_SEC), .001f)
    }

    @Test
    fun onlyWorking2dPosesNeedAnUnboundedClock() {
        for (state in listOf(GooseState.Thinking, GooseState.Working, GooseState.Read, GooseState.Tool, GooseState.Text)) {
            assertTrue(gooseMatrixHasContinuousPose(state))
        }
        for (state in listOf(GooseState.Off, GooseState.Ready, GooseState.Done, GooseState.Failed, GooseState.Ask)) {
            assertTrue(!gooseMatrixHasContinuousPose(state))
        }
    }
}
