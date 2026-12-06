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
    fun chatKickBeginsAndLandsInTheTileAndRetractsAfterOneContact() {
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
        kick.at(GOOSE_KICK_READ_END_MS + 180f, chat = true)
        assertEquals(contactAngle, kick.yaw, .001f)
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

    @Test fun tattooReadingWindowKeepsTheWholeLayerStill() {
        val start = GOOSE_KICK_READ_START_MS
        val end = GOOSE_KICK_READ_END_MS
        val contact = gooseChatLayer(stage, start, true)
        for (ms in start.toInt()..end.toInt() step 10) assertEquals(contact, gooseChatLayer(stage, ms.toFloat(), true))
        assertEquals(1100L, gooseTattooReadWaitMs(start))
        assertEquals(0L, gooseTattooReadWaitMs(GOOSE_CHAT_KICK_CONTACT_MS))
        assertEquals(0L, gooseTattooReadWaitMs(end))
        assertEquals(0L, gooseTattooReadWaitMs(end - 300f, retargetedAt = end - 400f))
        assertEquals(100L, gooseTattooReadWaitMs(end - 100f, retargetedAt = end - 500f))
    }

    @Test fun returnUsesOneGooseBetweenTwoGates() {
        val start = checkNotNull(gooseReturnPortalPose(GOOSE_CHAT_RETURN_START_MS, stage))
        assertEquals(GooseReturnPhase.Enter, start.phase)
        assertEquals(1f, start.visibility, 0f)
        val hidden = checkNotNull(gooseReturnPortalPose(GOOSE_CHAT_RETURN_START_MS + .51f * GOOSE_CHAT_RETURN_MS, stage))
        assertEquals(GooseReturnPhase.Hidden, hidden.phase)
        assertEquals(0f, hidden.visibility, 0f)
        assertTrue(hidden.exitGate.open > 0f)
        val exit = checkNotNull(gooseReturnPortalPose(GOOSE_CHAT_RETURN_START_MS + .65f * GOOSE_CHAT_RETURN_MS, stage))
        assertEquals(GooseReturnPhase.Exit, exit.phase)
        assertEquals(1f, exit.visibility, 0f)
        assertEquals(0f, start.opacity(start.entryGate.center - start.entryGate.normal * 100f, 4f, 0f), 0f)
        assertEquals(1f, start.opacity(start.entryGate.center + start.entryGate.normal * 100f, 4f, 0f), 0f)
    }

    @Test fun gooseCrossesTheMouthOfTheEntryGateAndEmergesFromTheTile() {
        val compact = checkNotNull(gooseChatViewport(Rect(118f, 4f, 190f, 76f), Size(308f, 322f)))
        for (viewport in listOf(stage, compact)) {
            val nearPlane = (180..430).map { tick ->
                checkNotNull(gooseReturnPortalPose(GOOSE_CHAT_RETURN_START_MS + GOOSE_CHAT_RETURN_MS * tick / 1000f, viewport))
            }.minBy { abs(it.distance(viewport.origin + it.layer.offset)) }
            assertTrue((viewport.origin + nearPlane.layer.offset - nearPlane.entryGate.center).getDistance() < 1f)
            assertTrue(nearPlane.entryGate.open > .9f)
            val exit = checkNotNull(gooseReturnPortalPose(GOOSE_CHAT_RETURN_START_MS + GOOSE_CHAT_RETURN_MS * .60f, viewport))
            assertEquals(viewport.origin, exit.exitGate.center)
            assertEquals(exit.exitGate.center, viewport.origin + exit.layer.offset)
        }
    }

    @Test fun aSleepingAgentUsesTheAwakeMascotDuringEitherTransition() {
        assertEquals(GooseState.Ready, GooseState.Off.awakeForTransition())
        assertEquals(Goose3DWorkScene.Idle, resolveGoose3DWorkScene(GooseState.Off.awakeForTransition(), null))
        assertEquals(GooseState.Working, GooseState.Working.awakeForTransition())
    }

    @Test fun returnEndsExactlyInTheTileAfterTheOldFlightWouldHaveEnded() {
        assertEquals(5720f, GOOSE_CHAT_LIFT_MS, 0f)
        assertTrue(gooseChatLayer(stage, 2125f, true).scale > 1.5f)
        val before = gooseChatLayer(stage, GOOSE_CHAT_RETURN_START_MS - .01f, true)
        val start = checkNotNull(gooseReturnPortalPose(GOOSE_CHAT_RETURN_START_MS, stage))
        assertEquals(before.offset.x, start.layer.offset.x, .01f)
        assertEquals(before.offset.y, start.layer.offset.y, .01f)
        val end = checkNotNull(gooseReturnPortalPose(GOOSE_CHAT_LIFT_MS, stage))
        assertEquals(GooseChatLayer(Offset.Zero, 1f), end.layer)
        assertEquals(0f, end.entryGate.open, 0f)
        assertEquals(0f, end.exitGate.open, 0f)
        assertEquals(0f, end.dim, 0f)
        assertEquals(null, gooseReturnPortalPose(GOOSE_CHAT_LIFT_MS + 1f, stage))
    }

    @Test fun returnRebasesWithTheViewport() {
        val old = checkNotNull(gooseReturnPortalPose(3850f, stage))
        val moved = checkNotNull(gooseChatViewport(Rect(132f, 49f, 220f, 137f), Size(400f, 510f)))
        val next = checkNotNull(gooseReturnPortalPose(3850f, moved))
        val layer = gooseRebaseLayer(old.layer, stage, moved)
        val rebased = gooseRebaseReturnPortal(old, next, layer, 1f)
        assertEquals(stage.origin + old.layer.offset, moved.origin + rebased.layer.offset)
        assertEquals(old.entryGate, rebased.entryGate)
        assertEquals(old.exitGate, rebased.exitGate)
        assertEquals(old.layer.scale * stage.tileSize, rebased.layer.scale * moved.tileSize, .001f)
    }

    @Test fun finishingTheStageClearsEveryTemporaryLayer() {
        val projection = GooseProjection()
        projection.stageActive.value = true
        projection.stageDim.floatValue = .54f
        projection.returnPortal.value = gooseReturnPortalPose(3850f, stage)
        projection.finishStage()
        assertEquals(false, projection.stageActive.value)
        assertEquals(0f, projection.stageDim.floatValue, 0f)
        assertEquals(null, projection.returnPortal.value)
    }
}
