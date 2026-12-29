package dev.omalauncher.ui.home

import dev.omalauncher.appwidgets.NativeWidgetRecord
import dev.omalauncher.digitalassistant.physics.PrilivMotion
import dev.omalauncher.digitalassistant.vis.IntRectBounds
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.ui.AssistantHistory
import dev.omalauncher.digitalassistant.ui.assistantHistory
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.NativeWidgetItem
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.ui.home.openui.CardInteraction
import dev.omalauncher.ui.home.openui.RunPhone
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.voice.PlanStepStatus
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
    @Test fun resizeStopsAtOccupiedCellsAndDoesNotMutateThePreferredFrame() {
        val rules = DeckLimits(6, 8, 4, 3)
        val start = rules.auto
        assertEquals(Cell(0, 0, 6, 6), start)
        val side = rules.drag(start, DeckHandle.Left, 5, emptyList())
        assertEquals(Cell(2, 0, 4, 6), side)
        assertEquals(side, rules.drag(side, DeckHandle.Left, -3, listOf(Cell(0, 0, 2, 2))))
        assertEquals(start, rules.drag(start, DeckHandle.Bottom, 5, listOf(Cell(5, 6, 1, 1))))
        assertEquals(7, rules.drag(start, DeckHandle.Bottom, 5, emptyList()).h)
        assertEquals(3, rules.drag(side, DeckHandle.Bottom, -5, emptyList()).h)
        assertEquals(Cell(0, 0, 6, 6), start)
    }

    @Test fun galleryKeepsTheTappedGroupAndDirectoryWhileTheAgentContinues() {
        val tab = AgentHub(listOf(AgentTabSpec("agy", "agy", "ACP", "/root")), { _, _, _ -> null }).activeTab!!
        tab.assistantDraft = "draft"
        tab.chat.onUserPrompt("first")
        tab.chat.onText("![one](one.png) ![two](two.png)")
        tab.chat.onDone(null, false)
        val history = AssistantHistory(tab)
        val photos = mutableListOf(DeckImageItem("one.png"), DeckImageItem("two.png"))
        history.openGallery(emptyList(), 0)
        assertNull(history.gallery)
        history.openGallery(photos, 1)
        photos.clear()
        tab.activeCwd = "/tmp"
        tab.chat.onUserPrompt("second")
        tab.chat.onText("another reply")
        val selected = checkNotNull(history.gallery)
        assertEquals("/root", selected.cwd)
        assertEquals(1, selected.session.initialIndex)
        assertEquals(listOf("one.png", "two.png"), selected.session.items.map { it.source })
        assertNull(tab.chat.handoff)
        history.closeGallery()
        assertNull(history.gallery)
        assertEquals("draft", tab.assistantDraft)
        history.openGallery(listOf(DeckImageItem("new.png")), 3)
        assertEquals(0, history.gallery?.session?.initialIndex)
        assertEquals("/tmp", history.gallery?.cwd)
    }

    @Test fun sidePanelKeepsItsAnchorUntilTheKeyboardWouldCoverTheInput() {
        for (inset in 0..340) {
            val center = PrilivMotion.sideCenter(0.55f, 840f - inset, inset.toFloat(), 24f, 0f, 248f, 1f)
            assertEquals(minOf(462f, 840f - inset - 132f), center, 0.01f)
            assertTrue(center + 124f <= 840f - inset)
        }
    }

    @Test fun sideChatHasRoomForTheWholeReplyAndStaysInsideTheVisibleScreen() {
        for (inset in listOf(0, 330, 420)) {
            val bottom = maxOf(24f, inset.toFloat())
            val height = PrilivMotion.sideHeightLimit(840f, 24f, bottom, 1f)
            if (inset == 0) assertTrue(height >= 440f)
            for (fraction in listOf(0.1f, 0.5f, 0.9f)) {
                val center = PrilivMotion.sideCenter(fraction, 840f - bottom, bottom, 24f, 0f, height, 1f)
                assertTrue(center - height / 2f >= 32f)
                assertTrue(center + height / 2f <= 840f - bottom - 8f)
            }
        }
    }

    @Test fun bottomPanelAndNeckRiseFromListeningToALongReply() {
        val keyboard = PrilivMotion.keyboardFrame(0, 0, 0, 64)
        val heights = listOf(0f, 163f, 184f, 205f, 310f, 420f, 600f, 1200f).map {
            PrilivMotion.bottomBodyDp(918f, 24f, it)
        }
        assertTrue(heights.first() >= 190f)
        assertTrue(heights[2] > heights[1] && heights[3] > heights[2])
        assertTrue(heights[5] > 420f)
        assertEquals(heights[6], heights[7], 0.01f)
        assertTrue(heights.last() + 24f <= 918f * 0.62f)
        for ((a, b) in heights.zipWithNext()) {
            val first = PrilivMotion.bottomPose(360f, a, a - 62f, keyboard)
            val second = PrilivMotion.bottomPose(360f, b, b - 62f, keyboard)
            assertTrue(first.lift + first.cell * 7.8f + 10f <= a - 62f)
            assertTrue(second.lift - first.lift >= (b - a) * 0.8f)
        }
        assertTrue(PrilivMotion.bottomBodyDp(360f, 24f, 800f) <= 360f * 0.62f - 24f)
    }

    @Test fun multilineDraftRaisesTheHeadWithoutMovingTheKeyboard() {
        val keyboard = PrilivMotion.keyboardFrame(800, 0, 800, 60)
        val short = PrilivMotion.bottomPose(360f, 112f, 80f, keyboard)
        val tall = PrilivMotion.bottomPose(360f, 196f, 164f, keyboard)
        assertEquals(84f, tall.lift - short.lift, 0.01f)
        assertEquals(short.cell, tall.cell, 0.01f)
    }

    @Test fun sideNeckFollowsThePanelOnlyWhileOpen() {
        assertEquals(0f, PrilivMotion.sideExtension(124f, 1f, 1f), 0.01f)
        assertEquals(0f, PrilivMotion.sideExtension(480f, 0f, 1f), 0.01f)
        val medium = PrilivMotion.sideExtension(248f, 1f, 1f)
        val tall = PrilivMotion.sideExtension(480f, 1f, 1f)
        assertTrue(medium > 40f && tall > medium * 2f)
        assertTrue(tall + 58f <= 240f)
        assertTrue(35f + tall - 24f < 240f - 46f)
        assertEquals(tall * 1.5f, PrilivMotion.sideExtension(1440f, 0.5f, 3f), 0.01f)
    }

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

    @Test fun followFirstReplyUntilTheReaderScrolls() {
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("agy", "agy", "ACP", "/root")),
            launcher = { _, _, _ -> null },
        )
        val tab = hub.activeTab!!
        val history = AssistantHistory(tab)
        tab.chat.onUserPrompt("first")
        assertEquals(0, history.replyAnchor)
        tab.chat.onText("**short**")
        assertEquals(1, history.replyAnchor)
        tab.chat.onText("\n\n```openui\nroot = Stack([])\n```\n\n_after_")
        assertEquals(1, history.replyAnchor)
        history.stopFollowing()
        tab.chat.onDone(null, false)
        assertNull(history.replyAnchor)
        tab.chat.onUserPrompt("second")
        assertEquals(4, history.replyAnchor)
        tab.chat.onText("stream")
        assertEquals(5, history.replyAnchor)
        tab.chat.onText("ing")
        assertEquals(5, history.replyAnchor)
        tab.chat.onDone(null, false)
        tab.chat.onUserPrompt("third")
        tab.chat.onUserPrompt("also")
        assertEquals(6, history.turnStart)
        val first = history.entries[6] as DeckFeedItem.UserTurn
        val last = history.entries[7] as DeckFeedItem.UserTurn
        assertTrue(first.topGap && !first.connectTop && first.connectBottom)
        assertTrue(!last.topGap && last.connectTop && !last.connectBottom)
        tab.chat.onText("answer")
        assertEquals(8, history.replyAnchor)
        assertEquals(6, history.turnStart)
    }

    @Test fun historyKeepsOnePlanAtTheEndOfItsOwnReplyEvenWithoutText() {
        val tab = AgentHub(
            initialSpecs = listOf(AgentTabSpec("agy", "agy", "ACP", "/root")),
            launcher = { _, _, _ -> null },
        ).activeTab!!
        val feed = DeckFeedProjector()
        val step = PlanStep("1", "Read", PlanStepStatus.InProgress)
        tab.chat.onUserPrompt("first")
        tab.chat.onPlanUpdate(listOf(step))
        val key = feed.assistantHistory(tab).filterIsInstance<DeckFeedItem.WorkflowPlan>().single().key
        tab.chat.onText("answer")
        tab.chat.onPlanUpdate(listOf(step.copy(status = PlanStepStatus.Completed)))
        tab.chat.onDone(null, false)
        val card = feed.assistantHistory(tab).last() as DeckFeedItem.WorkflowPlan
        assertEquals(key, card.key)
        assertEquals(PlanStepStatus.Completed, card.steps.single().status)
        tab.chat.onUserPrompt("next")
        tab.chat.onText("other")
        tab.chat.onDone(null, false)
        val items = feed.assistantHistory(tab)
        assertEquals(card.key, items.filterIsInstance<DeckFeedItem.WorkflowPlan>().single().key)
        assertTrue(items.last() is DeckFeedItem.AssistantBubble)
    }

    @Test fun assistantKeepsAllMarkdownBubblesAroundWidgetsThroughCompletion() {
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("agy", "agy", "ACP", "/root")),
            launcher = { _, _, _ -> null },
        )
        val tab = hub.activeTab!!
        val chat = tab.chat
        val projector = DeckFeedProjector()
        val longAnswer = "# Intro\n\n" + "paragraph\n\n".repeat(75) + "```kotlin\nval n = 1\n```"
        chat.onUserPrompt("first")
        chat.onText(longAnswer)
        chat.onDone(null, false)
        chat.onUserPrompt("second")
        chat.onText("**before**")
        val history = AssistantHistory(tab)
        val partial = projector.assistantHistory(tab)
        val side = AssistantOverlayState(dock = DockEdge.Left, mode = PresentationMode.Working)
        assertTrue(history.showSideHistory(side))
        assertEquals(3, history.scroll.firstVisibleItemIndex)
        assertEquals(listOf("user", "assistant", "user", "assistant"), partial.map { it.contentType })
        chat.onText("\n\n```openui\nroot = Stack([])\n```\n\n_after_")
        val speaking = projector.assistantHistory(tab)
        assertTrue(history.showSideHistory(side.copy(dock = DockEdge.Right, mode = PresentationMode.Speaking)))
        chat.onDone(null, false)
        val done = projector.assistantHistory(tab)
        assertTrue(history.showSideHistory(side.copy(mode = PresentationMode.Dialog)))
        assertFalse(history.showSideHistory(side.copy(mode = PresentationMode.Idle)))
        assertEquals(3, history.scroll.firstVisibleItemIndex)
        assertEquals(speaking.map { it.key }, done.map { it.key })
        assertEquals(partial.last().key, done[3].key)
        assertTrue(partial[1] === done[1])
        assertEquals(listOf("assistant", "assistant-openui", "assistant"), done.takeLast(3).map { it.contentType })
        val before = done[3] as DeckFeedItem.AssistantBubble
        val widget = done[4] as DeckFeedItem.OpenUiCard
        val after = done[5] as DeckFeedItem.AssistantBubble
        assertTrue(!before.connectTop && before.connectBottom)
        assertTrue(widget.connectTop && widget.connectBottom)
        assertTrue(after.connectTop && !after.connectBottom)
        val answers = done.filterIsInstance<DeckFeedItem.AssistantBubble>().flatMap { it.renderBlocks }
        assertEquals(listOf(longAnswer, "**before**", "_after_"), answers.map { (it as DeckRenderBlock.Markdown).text })
        chat.reset()
        assertTrue(projector.assistantHistory(tab).isEmpty())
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
            val pose = PrilivMotion.bottomPose(360f, height.toFloat(), badge, PrilivMotion.keyboardFrame(0, 0, 0, 60))
            assertTrue(pose.lift >= lastHeight)
            assertTrue(pose.lift + pose.cell * 7.8f + 10f <= badge)
            assertTrue(pose.headX - pose.cell * 10.4f - 6f >= 360f - PrilivMotion.BOTTOM_RAIL_DP)
            assertTrue(pose.rootX in 320f..360f)
            lastHeight = pose.lift
        }
        assertTrue(lastHeight > 240f)
        val compact = PrilivMotion.bottomPose(360f, 98f, 66f, PrilivMotion.keyboardFrame(740, 0, 740, 60))
        assertTrue(compact.lift + compact.cell * 7.8f < 60f)
        assertEquals(320f, compact.headX, .01f)
        assertEquals(336f, compact.rootX, .01f)
    }

    @Test fun composerFollowsKeyboardInsetsInBothDirectionsWithoutAddingNavigationTwice() {
        for (inset in 0..800 step 10) {
            val opening = PrilivMotion.keyboardFrame(inset, 0, 800, 60)
            val closing = PrilivMotion.keyboardFrame(inset, 800, 0, 60)
            assertEquals(opening, closing)
            assertEquals(maxOf(60, inset), 60 - opening.offsetPx)
            assertTrue(opening.progress in 0f..1f)
        }
        assertEquals(0f, PrilivMotion.keyboardFrame(0, 0, 0, 0).progress)
        assertEquals(0.5f, PrilivMotion.keyboardFrame(430, 0, 800, 60).progress)
        assertEquals(1f, PrilivMotion.keyboardFrame(800, 0, 0, 60).progress)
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
