package dev.omalauncher.ui.home

import dev.omalauncher.voice.OpenUiBlockKey
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.digitalassistant.ui.assistantHistory
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.unit.IntSize
import dev.omalauncher.voice.Act
import dev.omalauncher.voice.AgentChatProjection
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentSessionHandle
import dev.omalauncher.voice.AgentTabSpec
import dev.omalauncher.voice.DeckTurnLogEntry
import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.voice.PlanStepStatus
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private object FeedTestFrameClock : MonotonicFrameClock {
    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R = onFrame(System.nanoTime())
}

private class FeedNoopApplier : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) = Unit

    override fun insertBottomUp(index: Int, instance: Unit) = Unit

    override fun remove(index: Int, count: Int) = Unit

    override fun move(from: Int, to: Int, count: Int) = Unit

    override fun onClear() = Unit
}

@Composable
private fun FeedProbeList(
    items: List<DeckFeedItem>,
    counts: MutableMap<String, Int>,
) {
    for (item in items) {
        key(item.key) {
            FeedProbeRow(item = item, counts = counts)
        }
    }
}

@Composable
private fun FeedProbeRow(
    item: DeckFeedItem,
    counts: MutableMap<String, Int>,
) {
    counts[item.key] = (counts[item.key] ?: 0) + 1
}

class DeckFeedStabilityTest {
    private class ManualScheduler {
        private val pending = ArrayList<Pair<Long, () -> Unit>>()
        var scheduledCount: Int = 0
            private set

        val schedule: (Long, () -> Unit) -> () -> Unit = { delayMs, action ->
            scheduledCount++
            val entry = delayMs to action
            pending += entry
            val cancel: () -> Unit = { pending.remove(entry) }
            cancel
        }

        val pendingCount: Int
            get() = pending.size

        fun runAll() {
            val copy = pending.toList()
            pending.clear()
            for ((_, action) in copy) action()
        }
    }

    private class FakeHandle : AgentSessionHandle {
        lateinit var emit: (List<LinkEvent>) -> Unit

        override fun sendPrompt(text: String) = Unit

        override fun sendAnswer(
            id: String,
            allow: Boolean,
            always: Boolean,
            instead: String?,
        ): Boolean = true

        override fun sendQuestionAnswer(
            id: String,
            answer: String?,
        ) = Unit

        override fun sendCancel() = Unit

        override fun close() = Unit
    }

    private fun fakeLayoutInfo(
        totalItemsCount: Int,
        viewportEndOffset: Int,
        afterContentPadding: Int,
        lastVisibleIndex: Int,
        lastVisibleOffset: Int,
        lastVisibleSize: Int,
        reverseLayout: Boolean = false,
    ): LazyListLayoutInfo =
        object : LazyListLayoutInfo {
            override val visibleItemsInfo: List<LazyListItemInfo> =
                if (lastVisibleIndex < 0) {
                    emptyList()
                } else {
                    listOf(
                        object : LazyListItemInfo {
                            override val index: Int = lastVisibleIndex
                            override val key: Any = "k-$lastVisibleIndex"
                            override val offset: Int = lastVisibleOffset
                            override val size: Int = lastVisibleSize
                        },
                    )
                }
            override val viewportStartOffset: Int = 0
            override val viewportEndOffset: Int = viewportEndOffset
            override val totalItemsCount: Int = totalItemsCount
            override val viewportSize: IntSize = IntSize(1080, viewportEndOffset)
            override val afterContentPadding: Int = afterContentPadding
            override val reverseLayout: Boolean = reverseLayout
        }

    @Test fun streamCoalescerBatchesTokensWithinWindowAndFlushesBeforeStructuralEvents() {
        val scheduler = ManualScheduler()
        lateinit var handle: FakeHandle
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("agy", "Antigravity", "ACP", "/root")),
                launcher = { _, _, onEvents ->
                    FakeHandle().also {
                        it.emit = onEvents
                        handle = it
                        onEvents(listOf(LinkEvent.Ready))
                    }
                },
                postMain = { it() },
                textCoalesceMs = 33L,
                scheduleMainDelayed = scheduler.schedule,
            )

        hub.sendPrompt("check stream", speakReplies = false)
        val tab = hub.tab("agy")!!

        val tokens = listOf("One", " ", "two", " ", "three", "!")
        for (tok in tokens) {
            handle.emit(listOf(LinkEvent.Text(tok)))
        }

        assertEquals(1, scheduler.scheduledCount)
        assertEquals(1, scheduler.pendingCount)
        assertEquals("", tab.chat.state.messages.last().text)
        assertEquals("", tab.reply)
        assertTrue(tab.hasReplyText())

        handle.emit(listOf(LinkEvent.Step(Act(Act.Verb.Read, "Main.kt"))))
        assertEquals(0, scheduler.pendingCount)
        assertEquals("", tab.reply)
        assertEquals("One two three!", tab.transcript.last().text)
        val aid = tab.chat.state.messages.last().id
        val logAfterStep = tab.chat.messageChronology[aid].orEmpty()
        assertEquals(2, logAfterStep.size)
        assertEquals(DeckTurnLogEntry.InterimNote("One two three!"), logAfterStep[0])
        assertTrue(logAfterStep[1] is DeckTurnLogEntry.Step)

        handle.emit(listOf(LinkEvent.Text("Final "), LinkEvent.Text("answer.")))
        assertEquals(1, scheduler.pendingCount)
        assertEquals("", tab.reply)
        scheduler.runAll()
        assertEquals("Final answer.", tab.reply)
        assertEquals("Final answer.", tab.chat.state.messages.last().text)

        handle.emit(listOf(LinkEvent.Text(" Done"), LinkEvent.Done()))
        assertEquals("Final answer. Done", tab.chat.state.messages.last().text)
        assertEquals("Final answer. Done", tab.transcript.last().text)
        assertEquals("", tab.reply)
        assertEquals(0, scheduler.pendingCount)
    }

    @Test fun agentChatProjectionOnTextCommitsStateAtomically() {
        val proj = AgentChatProjection(clock = { 1_000L })
        proj.onUserPrompt("hello")
        proj.onText("seed")

        var writes = 0
        val handle =
            Snapshot.registerGlobalWriteObserver {
                writes++
            }
        try {
            proj.onText(" more")
        } finally {
            handle.dispose()
        }

        assertEquals(1, writes)
        assertEquals("seed more", proj.state.messages.last().text)
    }

    @Test fun queuedBubblesMoveIntoHistoryOnceAndKeepFifoOrderAcrossTurns() {
        val chat = AgentChatProjection()
        val projector = DeckFeedProjector()
        val pending = mutableListOf<dev.omalauncher.voice.QueuedPrompt>()
        fun feed() = projector.project(
            chat.state, true, false, "/root", { null }, { null }, { null }, { false },
            emptyMap(), emptyMap(), emptyMap(), emptyMap(), pending = pending,
        )
        fun ids() = feed().items.filterIsInstance<DeckFeedItem.UserTurn>().map { it.key }
        chat.onUserPrompt("first", promptId = "a")
        val original = feed().tailSignature
        pending += dev.omalauncher.voice.QueuedPrompt("b", "second", queuedAtMs = 1L, anchor = "a")
        pending += dev.omalauncher.voice.QueuedPrompt("c", "third", queuedAtMs = 2L, anchor = "a")
        assertTrue(original != feed().tailSignature)
        val all = listOf("u-a", "u-b", "u-c")
        assertEquals(all, ids())
        chat.onText("first answer")
        chat.onDone(error = null, cancelled = false)
        chat.onUserPrompt("second", promptId = "b")
        assertEquals(all, ids())
        pending.removeAt(0)
        assertEquals(all, ids())
        assertEquals(listOf("c"), feed().items.filterIsInstance<DeckFeedItem.UserTurn>().mapNotNull { it.pending?.id })
    }

    @Test fun feedProjectorCachesHistoricalSlicesByIdentityDuringStreaming() {
        val proj = AgentChatProjection(clock = { 1_000L })
        repeat(19) { turn ->
            proj.onUserPrompt("Prompt $turn")
            proj.onStep(Act(Act.Verb.Read, "File$turn.kt"), "read File$turn.kt", sub = false)
            proj.onPlanUpdate(listOf(PlanStep("s1", "Step $turn", PlanStepStatus.Completed)))
            proj.onText("Answer $turn with ![img](/root/shot-$turn.png)")
            proj.onDone(error = null, cancelled = false)
        }
        proj.onUserPrompt("Live prompt")
        proj.onText("Start")

        val projector = DeckFeedProjector()
        val emptyGroups = emptyMap<String, Boolean>()
        val emptyCards = emptyMap<String, Boolean>()
        val emptyPlans = emptyMap<String, Boolean>()

        fun projectNow(): DeckFeedSnapshot =
            projector.project(
                state = proj.state,
                tabBusy = true,
                hasPendingApprovalOrInput = false,
                cwd = "/root",
                durationForMessage = { proj.messageDurationsMs[it] },
                planForMessage = { proj.messagePlans[it] },
                chronologyForMessage = { proj.messageChronology[it] },
                isSystemNote = { proj.systemNoteMessageIds[it] == true },
                expandedToolGroups = emptyGroups,
                showAllToolGroups = emptyGroups,
                expandedToolCards = emptyCards,
                planExpandedOverrides = emptyPlans,
            )

        val baseline = projectNow()
        val lastMsgId = proj.state.messages.last().id
        val historicalBaseline = baseline.items.filterNot { it.key.endsWith(lastMsgId) }
        assertTrue(historicalBaseline.size >= 50)

        repeat(50) { step ->
            proj.onText(" chunk-$step")
            val next = projectNow()
            assertEquals(proj.state.messages.size - 1, projector.lastCacheHits)
            assertEquals(1, projector.lastCacheMisses)

            val historicalNext = next.items.filterNot { it.key.endsWith(lastMsgId) }
            assertEquals(historicalBaseline.size, historicalNext.size)
            for (i in historicalBaseline.indices) {
                assertSame(historicalBaseline[i], historicalNext[i])
            }
        }

        assertEquals("/root/a.png", normalizeDeckImageKey("file:///root/a.png", "/root"))
        assertEquals("/root/a.png", normalizeDeckImageKey("~/a.png", "/root"))
        assertEquals("/root/a.png", normalizeDeckImageKey("sub/../a.png", "/root"))
        assertEquals("/root/a.png", normalizeDeckImageKey("/root/./a.png", "/root"))
        assertEquals("https://example.com/a.png", normalizeDeckImageKey("https://example.com/a.png", "/root"))
    }

    @Test fun scrollControllerFsmProtectsUserReadingAndTracksUnreadAndIme() {
        val controller = DeckScrollController()
        assertEquals(DeckScrollMode.PinnedToBottom, controller.mode)
        assertTrue(controller.isFollowing)
        assertFalse(controller.hasUnreadBelow)

        assertEquals(0f, controller.onUserDragDelta(dyPx = 28f, canScrollForward = false, canScrollBackward = true), 0.01f)
        assertEquals(DeckScrollMode.UserBrowsing, controller.mode)
        assertFalse(controller.isFollowing)
        assertTrue(controller.isUserScrolling)

        controller.onNewTailActivity(canScrollForward = true)
        assertTrue(controller.hasUnreadBelow)
        assertEquals(DeckScrollMode.UserBrowsing, controller.mode)

        controller.requestJumpToBottom()
        assertEquals(DeckScrollMode.ReturningToBottom, controller.mode)
        assertFalse(controller.hasUnreadBelow)

        controller.onUserDragDelta(dyPx = 14f, canScrollForward = true, canScrollBackward = true)
        assertEquals(DeckScrollMode.UserBrowsing, controller.mode)
        controller.onJumpCompleted(interruptedByUser = true)
        assertEquals(DeckScrollMode.UserBrowsing, controller.mode)

        controller.requestJumpToBottom()
        controller.onJumpCompleted(interruptedByUser = false)
        assertEquals(DeckScrollMode.PinnedToBottom, controller.mode)
        assertFalse(controller.hasUnreadBelow)

        controller.onUserDragDelta(dyPx = 20f, canScrollForward = false, canScrollBackward = true)
        controller.onNewTailActivity(canScrollForward = true)
        assertTrue(controller.hasUnreadBelow)
        controller.onUserPostScroll(availableY = -12f, canScrollForward = false)
        assertEquals(DeckScrollMode.PinnedToBottom, controller.mode)
        assertFalse(controller.hasUnreadBelow)

        controller.onUserDragDelta(dyPx = 20f, canScrollForward = true, canScrollBackward = true)
        controller.onNewTailActivity(canScrollForward = true)
        controller.onUserSubmittedPrompt()
        assertEquals(DeckScrollMode.PinnedToBottom, controller.mode)
        assertFalse(controller.hasUnreadBelow)

        assertEquals(320f, controller.computeImeShiftForDraw(320f), 0.01f)
        val revBeforeDrag = controller.imeShiftRevision
        val consumed = controller.onUserDragDelta(dyPx = 100f, canScrollForward = false, canScrollBackward = false)
        assertEquals(100f, consumed, 0.01f)
        assertEquals(220f, controller.imeVisualShiftPx, 0.01f)
        assertTrue(controller.imeShiftRevision > revBeforeDrag)
        assertEquals(DeckScrollMode.UserBrowsing, controller.mode)
        assertEquals(220f, controller.computeImeShiftForDraw(320f), 0.01f)
        assertEquals(0f, controller.computeImeShiftForDraw(0f), 0.01f)
        controller.onScrollSettled(canScrollForward = false)
        assertEquals(DeckScrollMode.PinnedToBottom, controller.mode)
        assertTrue(controller.reverseLayout)
        assertFalse(controller.isAwayFromBottomAnchor)

        assertEquals(
            0,
            computeRemainingBottomPx(
                fakeLayoutInfo(
                    totalItemsCount = 5,
                    viewportEndOffset = 1000,
                    afterContentPadding = 20,
                    lastVisibleIndex = 0,
                    lastVisibleOffset = 0,
                    lastVisibleSize = 0,
                    reverseLayout = true,
                ),
            ),
        )
        assertEquals(
            120,
            computeRemainingBottomPx(
                fakeLayoutInfo(
                    totalItemsCount = 5,
                    viewportEndOffset = 1000,
                    afterContentPadding = 20,
                    lastVisibleIndex = 0,
                    lastVisibleOffset = -120,
                    lastVisibleSize = 40,
                    reverseLayout = true,
                ),
            ),
        )
        assertEquals(
            Int.MAX_VALUE,
            computeRemainingBottomPx(
                fakeLayoutInfo(
                    totalItemsCount = 5,
                    viewportEndOffset = 1000,
                    afterContentPadding = 20,
                    lastVisibleIndex = 2,
                    lastVisibleOffset = 0,
                    lastVisibleSize = 200,
                    reverseLayout = true,
                ),
            ),
        )

        assertEquals(
            140,
            computeRemainingBottomPx(
                fakeLayoutInfo(
                    totalItemsCount = 5,
                    viewportEndOffset = 1000,
                    afterContentPadding = 20,
                    lastVisibleIndex = 4,
                    lastVisibleOffset = 720,
                    lastVisibleSize = 400,
                ),
            ),
        )
        assertEquals(
            0,
            computeRemainingBottomPx(
                fakeLayoutInfo(
                    totalItemsCount = 5,
                    viewportEndOffset = 1000,
                    afterContentPadding = 20,
                    lastVisibleIndex = 4,
                    lastVisibleOffset = 580,
                    lastVisibleSize = 400,
                ),
            ),
        )
        assertEquals(
            Int.MAX_VALUE,
            computeRemainingBottomPx(
                fakeLayoutInfo(
                    totalItemsCount = 5,
                    viewportEndOffset = 1000,
                    afterContentPadding = 20,
                    lastVisibleIndex = 3,
                    lastVisibleOffset = 600,
                    lastVisibleSize = 400,
                ),
            ),
        )
    }

    @Test fun splitFrozenMarkdownPrefixFreezesCompletedBlocksAndRespectsOpenFences() {
        val single = splitFrozenMarkdownPrefix("Just one paragraph")
        assertEquals(emptyList<String>(), single.first)
        assertEquals("Just one paragraph", single.second)

        val singleTrailingNl = splitFrozenMarkdownPrefix("Just one line\n")
        assertEquals(emptyList<String>(), singleTrailingNl.first)
        assertEquals("Just one line\n", singleTrailingNl.second)

        val multi = splitFrozenMarkdownPrefix("First paragraph\n\nSecond paragraph\n\nStreaming tail")
        assertEquals(listOf("First paragraph", "Second paragraph"), multi.first)
        assertEquals("Streaming tail", multi.second)

        val openFence =
            splitFrozenMarkdownPrefix(
                "Intro\n\n```kotlin\nfun a() = 1\n\nfun b() = 2",
            )
        assertEquals(listOf("Intro"), openFence.first)
        assertEquals("```kotlin\nfun a() = 1\n\nfun b() = 2", openFence.second)

        val closedFence =
            splitFrozenMarkdownPrefix(
                "Intro\n\n~~~python\ndef f():\n\n    return 1\n~~~\n\nAfter code",
            )
        assertEquals(listOf("Intro", "~~~python\ndef f():\n\n    return 1\n~~~"), closedFence.first)
        assertEquals("After code", closedFence.second)
    }

    @Test fun composeRecomposerSkipsHistoricalFeedItemsWhenTailStreams() =
        runBlocking {
            withContext(FeedTestFrameClock) {
                val proj = AgentChatProjection(clock = { 1_000L })
                repeat(19) { idx ->
                    proj.onUserPrompt("Question $idx")
                    proj.onText("Historical reply $idx")
                    proj.onDone(error = null, cancelled = false)
                }
                proj.onUserPrompt("Live question")
                proj.onText("Initial")

                val projector = DeckFeedProjector()
                val emptyMap = emptyMap<String, Boolean>()

                fun projectItems(): List<DeckFeedItem> =
                    projector.project(
                        state = proj.state,
                        tabBusy = true,
                        hasPendingApprovalOrInput = false,
                        cwd = "/root",
                        durationForMessage = { proj.messageDurationsMs[it] },
                        planForMessage = { proj.messagePlans[it] },
                        chronologyForMessage = { proj.messageChronology[it] },
                        isSystemNote = { proj.systemNoteMessageIds[it] == true },
                        expandedToolGroups = emptyMap,
                        showAllToolGroups = emptyMap,
                        expandedToolCards = emptyMap,
                        planExpandedOverrides = emptyMap,
                    ).items

                var currentItems by mutableStateOf(projectItems())
                val recompositions = LinkedHashMap<String, Int>()
                val recomposer = Recomposer(coroutineContext)
                val job = launch { recomposer.runRecomposeAndApplyChanges() }
                val composition = Composition(FeedNoopApplier(), recomposer)
                try {
                    composition.setContent {
                        FeedProbeList(items = currentItems, counts = recompositions)
                    }
                    yield()
                    Snapshot.sendApplyNotifications()
                    recomposer.awaitIdle()

                    val liveBubbleKey = "a-${proj.state.messages.last().id}"
                    assertEquals(1, recompositions[liveBubbleKey])

                    repeat(15) { i ->
                        proj.onText(" delta-$i")
                        currentItems = projectItems()
                        yield()
                        Snapshot.sendApplyNotifications()
                        recomposer.awaitIdle()
                    }

                    assertEquals(16, recompositions[liveBubbleKey])
                    for ((k, count) in recompositions) {
                        if (k != liveBubbleKey) {
                            assertEquals("Historical item $k unexpectedly recomposed", 1, count)
                        }
                    }
                } finally {
                    composition.dispose()
                    recomposer.cancel()
                    job.cancel()
                }
            }
        }

    @Test fun promptSendDefersFocusClearWhileDeckKeyboardIsOpen() {
        assertFalse(shouldClearPromptFocusImmediately(deckDirect = true, imeBottomPx = 860))
        assertTrue(shouldClearPromptFocusImmediately(deckDirect = true, imeBottomPx = 0))
        assertTrue(shouldClearPromptFocusImmediately(deckDirect = false, imeBottomPx = 860))
        assertTrue(shouldClearPromptFocusImmediately(deckDirect = false, imeBottomPx = 0))
    }

    @Test fun bubbleCornersFollowTelegramGroupRulesForUserAndAssistant() {
        assertEquals(DeckBubbleCorners(18f, 18f, 5f, 18f), DeckBubbleShape.corners(isUser = true, connectTop = false, connectBottom = false))
        assertEquals(DeckBubbleCorners(18f, 18f, 6f, 18f), DeckBubbleShape.corners(isUser = true, connectTop = false, connectBottom = true))
        assertEquals(DeckBubbleCorners(18f, 6f, 6f, 18f), DeckBubbleShape.corners(isUser = true, connectTop = true, connectBottom = true))
        assertEquals(DeckBubbleCorners(18f, 6f, 5f, 18f), DeckBubbleShape.corners(isUser = true, connectTop = true, connectBottom = false))

        assertEquals(DeckBubbleCorners(18f, 18f, 18f, 5f), DeckBubbleShape.corners(isUser = false, connectTop = false, connectBottom = false))
        assertEquals(DeckBubbleCorners(18f, 18f, 18f, 6f), DeckBubbleShape.corners(isUser = false, connectTop = false, connectBottom = true))
        assertEquals(DeckBubbleCorners(6f, 18f, 18f, 6f), DeckBubbleShape.corners(isUser = false, connectTop = true, connectBottom = true))
        assertEquals(DeckBubbleCorners(6f, 18f, 18f, 5f), DeckBubbleShape.corners(isUser = false, connectTop = true, connectBottom = false))
    }

    @Test fun onlyTheCurrentStepInExpandedHistoryPulses() {
        val proj = AgentChatProjection(clock = { 1_000L })
        proj.onUserPrompt("files")
        repeat(12) {
            proj.onStep(Act(Act.Verb.Read, "file$it"), "read $it", sub = false, callId = "id$it")
        }
        val id = proj.state.messages.last().id
        val projector = DeckFeedProjector()
        fun steps(open: Boolean, all: Boolean = false) =
            projector.project(
                state = proj.state, tabBusy = true, hasPendingApprovalOrInput = false, cwd = "/root",
                durationForMessage = { proj.messageDurationsMs[it] },
                planForMessage = { proj.messagePlans[it] },
                chronologyForMessage = { proj.messageChronology[it] },
                isSystemNote = { false },
                expandedToolGroups = mapOf(id to open), showAllToolGroups = mapOf(id to all),
                expandedToolCards = emptyMap(), planExpandedOverrides = emptyMap(),
            ).items.filterIsInstance<DeckFeedItem.ToolStep>()

        assertTrue(steps(false).isEmpty())
        val recent = steps(true)
        assertSame(recent.last(), recent.single { it.active })
        val all = steps(true, all = true)
        assertTrue(steps(false).isEmpty())
        assertEquals(recent.map { it.key }, steps(true).map { it.key })
        assertEquals(all.map { it.key }, steps(true, all = true).map { it.key })
        assertEquals(12, all.size)
        assertEquals(recent.last().key, all.single { it.active }.key)
        proj.onStepUpdate(callId = "id11", error = "cancelled", done = true)
        assertTrue(steps(true).none { it.active })
    }

    @Test fun nextPromptCannotRestartThePreviousAnswerOrDuplicateThinking() {
        val proj = AgentChatProjection(clock = { 1_000L })
        proj.onUserPrompt("first")
        proj.onText("done")
        proj.onDone(error = null, cancelled = false)
        proj.onUserPrompt("next")
        val projector = DeckFeedProjector()
        val emptyMap = emptyMap<String, Boolean>()
        fun projectNow(includeReply: Boolean = true): List<DeckFeedItem> =
            projector.project(
                state = if (includeReply) proj.state else proj.state.copy(messages = proj.state.messages.dropLast(1)),
                tabBusy = true,
                hasPendingApprovalOrInput = false,
                cwd = "/root",
                durationForMessage = { proj.messageDurationsMs[it] },
                planForMessage = { proj.messagePlans[it] },
                chronologyForMessage = { proj.messageChronology[it] },
                isSystemNote = { proj.systemNoteMessageIds[it] == true },
                expandedToolGroups = emptyMap,
                showAllToolGroups = emptyMap,
                expandedToolCards = emptyMap,
                planExpandedOverrides = emptyMap,
            ).items

        val pending = projectNow(includeReply = false)
        assertSame(DeckFeedItem.TrailingThinking, pending.last())
        assertFalse(pending.any { it is DeckFeedItem.TurnHeader && it.mode == DeckTurnHeaderMode.Thinking })
        assertEquals(1, projectNow().count { it is DeckFeedItem.TurnHeader && it.mode == DeckTurnHeaderMode.Thinking })
        proj.onText("answer")
        val response = projectNow()
        assertFalse(response.contains(DeckFeedItem.TrailingThinking))
        assertTrue(response.filterIsInstance<DeckFeedItem.AssistantBubble>().last().connectTop)
        proj.onQuestion(dev.omalauncher.voice.VoiceSession.Approval("q", Act(Act.Verb.Tool), "Which?", "", "", "", listOf("A", "B")))
        val question = projectNow()
        assertTrue(question.last() is DeckFeedItem.InputPrompt)
        assertFalse(question.any { it is DeckFeedItem.TurnHeader && it.mode == DeckTurnHeaderMode.Thinking })
        assertTrue(question.filterIsInstance<DeckFeedItem.AssistantBubble>().last().connectBottom)
    }

    @Test fun feedProjectorLinksConsecutiveSameSenderBubblesAndPreservesIdentity() {
        val proj = AgentChatProjection(clock = { 1_000L })
        proj.onUserPrompt("First user line")
        proj.onUserPrompt("Second user line")
        proj.onText("Assistant first")
        proj.onDone(error = null, cancelled = false)
        proj.onText("Assistant second")
        proj.onDone(error = null, cancelled = false)

        val projector = DeckFeedProjector()
        val emptyMap = emptyMap<String, Boolean>()
        fun projectNow(): List<DeckFeedItem> =
            projector.project(
                state = proj.state,
                tabBusy = false,
                hasPendingApprovalOrInput = false,
                cwd = "/root",
                durationForMessage = { proj.messageDurationsMs[it] },
                planForMessage = { proj.messagePlans[it] },
                chronologyForMessage = { proj.messageChronology[it] },
                isSystemNote = { proj.systemNoteMessageIds[it] == true },
                expandedToolGroups = emptyMap,
                showAllToolGroups = emptyMap,
                expandedToolCards = emptyMap,
                planExpandedOverrides = emptyMap,
            ).items

        val first = projectNow()
        val users = first.filterIsInstance<DeckFeedItem.UserTurn>()
        val assistants = first.filterIsInstance<DeckFeedItem.AssistantBubble>()
        assertEquals(2, users.size)
        assertEquals(2, assistants.size)

        assertFalse(users[0].connectTop)
        assertTrue(users[0].connectBottom)
        assertFalse(users[0].topGap)
        assertTrue(users[1].connectTop)
        assertFalse(users[1].connectBottom)
        assertFalse(users[1].topGap)

        assertTrue(assistants[0].topGap)
        assertFalse(assistants[0].connectTop)
        assertTrue(assistants[0].connectBottom)
        assertFalse(assistants[1].topGap)
        assertTrue(assistants[1].connectTop)
        assertFalse(assistants[1].connectBottom)

        val second = projectNow()
        for (i in first.indices) {
            assertSame("Linked item at $i should keep identity", first[i], second[i])
        }
    }

    @Test fun projectorSplitsOpenUiBlocksIntoDedicatedOpenUiCardItems() {
        val proj = AgentChatProjection(clock = { 1_000L })
        proj.onUserPrompt("show card")
        proj.onText(
            """
            Intro paragraph.

            ```openui
            root = Stack([a])
            a = KeyVal("Proxy", "14 ms", "ok")
            ```

            Outro paragraph.
            """.trimIndent(),
        )
        proj.onDone(error = null, cancelled = false)

        proj.onUserPrompt("plain text")
        proj.onText("Just plain markdown.")
        proj.onDone(error = null, cancelled = false)

        proj.onUserPrompt("only openui")
        proj.onText("```openui\nroot = Stack([a])\na = KeyVal(\"OK\", \"1\")\n```")
        proj.onDone(error = null, cancelled = false)

        val projector = DeckFeedProjector()
        val emptyMap = emptyMap<String, Boolean>()
        fun projectNow(pinned: OpenUiBlockKey? = null): DeckFeedSnapshot =
            projector.project(
                state = proj.state,
                tabBusy = false,
                hasPendingApprovalOrInput = false,
                cwd = "/root",
                durationForMessage = { proj.messageDurationsMs[it] },
                planForMessage = { proj.messagePlans[it] },
                chronologyForMessage = { proj.messageChronology[it] },
                isSystemNote = { proj.systemNoteMessageIds[it] == true },
                expandedToolGroups = emptyMap,
                showAllToolGroups = emptyMap,
                expandedToolCards = emptyMap,
                planExpandedOverrides = emptyMap,
                pinned = pinned,
            )

        val snap = projectNow()

        val assistantItems = snap.items.filter { it is DeckFeedItem.AssistantBubble || it is DeckFeedItem.OpenUiCard }
        assertEquals(5, assistantItems.size)

        val mixedIntro = assistantItems[0] as DeckFeedItem.AssistantBubble
        val mixedOpenUi = assistantItems[1] as DeckFeedItem.OpenUiCard
        val mixedOutro = assistantItems[2] as DeckFeedItem.AssistantBubble
        val plain = assistantItems[3] as DeckFeedItem.AssistantBubble
        val pureOpenUi = assistantItems[4] as DeckFeedItem.OpenUiCard

        assertEquals("assistant", mixedIntro.contentType)
        assertTrue(mixedIntro.topGap)
        assertFalse(mixedIntro.connectTop)
        assertTrue(mixedIntro.connectBottom)

        assertEquals("assistant-openui", mixedOpenUi.contentType)
        assertTrue(mixedOpenUi.key.startsWith("oui-"))
        assertEquals(0, mixedOpenUi.blockIndex)
        assertTrue(mixedOpenUi.source.contains("KeyVal"))
        assertFalse(mixedOpenUi.topGap)
        assertTrue(mixedOpenUi.connectTop)
        assertTrue(mixedOpenUi.connectBottom)

        assertEquals("assistant", mixedOutro.contentType)
        assertTrue(mixedOutro.key.endsWith("-p1"))
        assertFalse(mixedOutro.topGap)
        assertTrue(mixedOutro.connectTop)
        assertFalse(mixedOutro.connectBottom)

        assertEquals("assistant", plain.contentType)
        assertTrue(plain.key.startsWith("a-"))
        assertTrue(plain.topGap)
        assertFalse(plain.connectTop)
        assertFalse(plain.connectBottom)

        assertEquals("assistant-openui", pureOpenUi.contentType)
        assertTrue(pureOpenUi.key.startsWith("oui-"))
        assertTrue(pureOpenUi.topGap)
        assertFalse(pureOpenUi.connectTop)
        assertFalse(pureOpenUi.connectBottom)

        val second = projectNow()
        for (i in snap.items.indices) {
            assertSame("OpenUI linked item at $i should keep identity", snap.items[i], second.items[i])
        }

        val mixed = projectNow(OpenUiBlockKey(mixedOpenUi.message.id, mixedOpenUi.blockIndex))
        assertEquals(mixedOpenUi.key, mixed.fixed?.key)
        assertFalse(mixed.items.any { it.key == mixedOpenUi.key })
        assertTrue(mixed.items.filterIsInstance<DeckFeedItem.AssistantBubble>().first().connectBottom)
        val pure = projectNow(OpenUiBlockKey(pureOpenUi.message.id, pureOpenUi.blockIndex))
        assertFalse(pure.items.filterIsInstance<DeckFeedItem.UserTurn>().last().connectBottom)
        assertEquals(snap.items.map { it.key }, projectNow().items.map { it.key })
    }

    @Test fun assistantGroupsOnlyVisiblePartsAndRespectsSystemNotes() {
        val tab = AgentTab("ag", "Agent", "test", "/root")
        val chat = tab.chat
        chat.onUserPrompt("files")
        chat.onText("hello")
        repeat(5) { chat.onImage("/tmp/$it.png", "/root/$it.png") }
        chat.onDone(null, false)
        chat.onNote("new context")
        chat.onUserPrompt("next")
        chat.onText("result")
        chat.onFailed("offline")
        val items = DeckFeedProjector().assistantHistory(tab)
        val first = items.filterIsInstance<DeckFeedItem.AssistantBubble>().first()
        assertEquals(5, first.renderBlocks.filterIsInstance<DeckRenderBlock.Images>().single().items.size)
        assertFalse(first.connectBottom)
        val note = items.indexOfFirst { it is DeckFeedItem.SystemNote }
        assertTrue(note > 0)
        assertTrue(items.startsGroup(note))
        assertTrue(items.startsGroup(note + 1))
        assertTrue(items.startsGroup(items.lastIndex))
        assertFalse(items.filterIsInstance<DeckFeedItem.AssistantBubble>().last().connectBottom)
        val parts = BubbleParts(false, false, false, 3)
        assertEquals(DeckBubbleShape.shape(false, false, true), parts.nextShape())
        assertEquals(DeckBubbleShape.shape(false, true, true), parts.nextShape())
        assertEquals(DeckBubbleShape.shape(false, true, false), parts.nextShape())
    }
}
