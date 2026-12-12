package dev.omalauncher.ui.home

import dev.omalauncher.appwidgets.NativeWidgetRecord
import dev.omalauncher.digitalassistant.physics.PrilivMotion
import dev.omalauncher.digitalassistant.vis.IntRectBounds
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.NativeWidgetItem
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.ui.home.openui.CardInteraction
import dev.omalauncher.ui.home.openui.RunPhone
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTabSpec
import dev.omalauncher.voice.DeckTarget
import dev.omalauncher.voice.OpenUiBlockKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrilivTest {
    @Test fun touchBoundsFollowTheExpandingPanelAndReleaseTheOldEdge() {
        val open = IntRectBounds(0, 1518, 1080, 2410)
        val closed = open.copy(top = 2340)
        val typing = open.copy(top = 1140, bottom = 1400)
        assertFalse(closed.near(open, 10f))
        assertTrue(open.near(open.copy(top = 1520), 10f))
        assertFalse(open.near(typing, 10f))
        assertFalse(open.near(closed, 10f))
        assertFalse(open.near(open.copy(left = 450), 10f))
    }

    @Test fun splitKeepsFoldersTappableAndNeverStacksWidgets() {
        val widget = NativeWidgetItem(NativeWidgetRecord("calendar", 1, "example/.Widget", 0, "Calendar"), 1, 2 to 2)
        val app = Shortcut("app", 1, "Example")
        val folder = Folder("folder", 1, listOf(app))
        val first = folder to Cell(0, 0, 1, 1)
        val last = app to Cell(3, 0, 1, 1)
        val crowded = listOf(widget to Cell(0, 0, 2, 2), first, last)
        val placed = fitSplitDeck(crowded, 4, 2)
        assertTrue(first in placed && last in placed)
        assertEquals(Cell(1, 0, 2, 2), placed.single { it.first == widget }.second)
        assertEquals(Cell(0, 0, 2, 2), crowded.first().second)
        val full = fitSplitDeck(listOf(widget to Cell(0, 0, 4, 2), first, last), 4, 2)
        assertEquals(listOf(first, last), full)
    }

    @Test fun identitiesSurvivePartialBlocksButNotReset() {
        val hub = AgentHub(
            initialSpecs = listOf("agy", "other").map { AgentTabSpec(it, it, "ACP", "/root") },
            launcher = { _, _, _ -> null },
        )
        val chat = hub.activeTab!!.chat
        val projector = DeckFeedProjector()
        val block = "```openui\nroot = Stack([])\n"
        fun cards() = projector.compactResult(chat.state.messages.last(), "/root", true)
            .filterIsInstance<DeckFeedItem.OpenUiCard>()
        chat.onUserPrompt("first")
        chat.onText(block)
        val partial = cards().single()
        assertTrue(partial.isStreaming)
        chat.onText("```\n\n$block```")
        chat.onDone(null, false)
        val first = cards()
        assertEquals(listOf(0, 1), first.map { it.blockIndex })
        assertEquals(partial.key, first.first().key)
        assertFalse(first.first().isStreaming)
        val original = OpenUiBlockKey(partial.message.id, 0)
        val selection = chat.interaction(original)
        selection.save("chosen")
        selection.save("chosen")
        assertEquals(1L, selection.revision)
        chat.collapseOpenUi(original, "summary")
        chat.onUserPrompt("second")
        chat.onText("$block```")
        val second = cards().single()
        assertFalse(second.key == partial.key)
        assertNull(chat.openUiState(OpenUiBlockKey(second.message.id, 0)))
        val all = first + second
        assertEquals(1, all.indexOfResult(DeckTarget(original.messageId, 1, chat.epoch)))
        val token = hub.prepareDeckTransfer(original.messageId, 1)
        assertFalse(hub.acceptDeckTransfer(null))
        assertTrue(hub.acceptDeckTransfer(token))
        assertFalse(hub.acceptDeckTransfer(token))
        val stale = hub.prepareDeckTransfer(original.messageId, 1)
        hub.selectTab("other")
        assertFalse(hub.acceptDeckTransfer(stale))
        hub.selectTab("agy")
        val old = hub.prepareDeckTransfer(original.messageId, 1)
        chat.reset()
        assertFalse(hub.acceptDeckTransfer(old))
        assertNull(chat.openUiState(original))
        assertFalse(selection.valid)
        assertTrue(chat.openUiCollapsed.isEmpty())
    }

    @Test fun confirmationIsConsumedOnceAcrossSurfaces() {
        val interaction = CardInteraction()
        val req = RunPhone("proxy", listOf("status"), true)
        val other = req.copy()
        interaction.ask(req)
        interaction.ask(other)
        assertFalse(interaction.begin(other, true))
        assertTrue(interaction.begin(req, true))
        assertFalse(interaction.begin(req, true))
        interaction.finish()
        assertFalse(interaction.begin(req, true))
        interaction.ask(other)
        interaction.deny(other)
        assertFalse(interaction.begin(other, true))
        interaction.ask(req)
        interaction.invalidate()
        assertFalse(interaction.begin(req, true))
        assertFalse(interaction.begin(req, false))
    }

    @Test fun gooseGrowsWithThePanelButKeepsItsCrownBelowTheLabelAndBillInsideTheRail() {
        var lastHeight = 0f
        for (height in 132..360) {
            val badge = maxOf(96f, height - 49f)
            val pose = PrilivMotion.bottomPose(height.toFloat(), badge, false)
            assertTrue(pose.lift >= lastHeight)
            assertTrue(pose.lift + pose.cell * 7.8f + 10f <= badge)
            assertTrue(pose.headX + pose.cell * 10.4f + 6f <= 94f)
            lastHeight = pose.lift
        }
        assertTrue(lastHeight > 240f)
        val compact = PrilivMotion.bottomPose(98f, 66f, true)
        assertTrue(compact.lift + compact.cell * 7.8f < 60f)
    }

    @Test fun gazeLeadsHeadAndWaveSettlesAtAnyRefreshRate() {
        assertTrue(PrilivMotion.look(.036f) > 0f)
        assertEquals(0f, PrilivMotion.head(.036f), .00001f)
        for (rate in listOf(60, 90, 120)) {
            var progress = 0f
            for (frame in 0..rate) {
                val age = frame.toFloat() / rate
                val next = PrilivMotion.progress(age)
                assertTrue(next >= progress && next - progress < .08f)
                progress = next
            }
            assertEquals(1f, progress, .00001f)
            assertEquals(0f, PrilivMotion.head(.45f), .00001f)
            assertEquals(0f, PrilivMotion.look(.45f), .00001f)
        }
    }
}
