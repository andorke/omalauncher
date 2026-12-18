package dev.omalauncher.digitalassistant.state

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DigitalAssistantStateTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    @Test
    fun endingCaptureDuringDismissDoesNotReplaceTheListeningPanel() {
        val controller = AssistantController(AssistantPrefsStore(tmp.newFile()))
        controller.onDockChanged(DockEdge.Bottom)
        controller.onSystemActivate()
        controller.updateVoiceInput(.8f, "Пётр")
        controller.onOutsideTouch()
        controller.endVoiceInput()
        controller.updateVoiceInput(.9f, "late")
        with(controller.state.value) {
            assertTrue(dismissRequested)
            assertEquals(0f, voiceAmplitude, 0f)
            assertTrue(content.liveTranscript.isEmpty())
            assertEquals(PresentationMode.Listening, presentation().mode)
            assertEquals("Пётр", presentation().content.liveTranscript)
            assertFalse(checkNotNull(dismissal).byGesture)
        }
        controller.onSystemActivate(micAvailable = false)
        assertFalse(controller.state.value.dismissRequested)
        assertEquals(PresentationMode.Dialog, controller.state.value.presentationMode)
    }

    @Test
    fun anOutwardDragClosesAnyDockOnlyOnceUntilTheNextActivation() {
        for (edge in DockEdge.entries) {
            val controller = AssistantController(AssistantPrefsStore(tmp.newFile()))
            controller.onDockChanged(edge)
            controller.onSystemActivate()
            controller.onDismissGesture()
            val exit = controller.state.value.dismissal
            controller.endVoiceInput()
            controller.onOutsideTouch()
            controller.onDismissGesture()
            assertTrue(checkNotNull(exit).byGesture)
            assertTrue(exit === controller.state.value.dismissal)
            controller.onSessionHidden()
            controller.onDismissGesture()
            assertNull(controller.state.value.dismissal)
            controller.onSystemActivate()
            assertFalse(controller.state.value.dismissRequested)
        }
    }

    @Test
    fun fullDeckNeedsAnotherHomeAndNeverMovesTheDock() {
        for (edge in listOf(DockEdge.Bottom, DockEdge.Left, DockEdge.Right)) {
            val controller = AssistantController(AssistantPrefsStore(tmp.newFile()))
            controller.onDockChanged(edge, .38f)
            controller.onSystemActivate(micAvailable = false)
            controller.updateInputText("draft")
            controller.requestTextInput(false)
            controller.expandDeck(otherHome = false)
            assertEquals(DeckStage.Compact, controller.state.value.deck)
            controller.expandDeck(otherHome = true)
            controller.expandDeck(otherHome = true)
            controller.onSystemActivate()
            assertEquals(DeckStage.Opening, controller.state.value.deck)
            controller.collapseDeck()
            controller.finishDeckTransition(DeckStage.Opening, true)
            assertEquals(DeckStage.Closing, controller.state.value.deck)
            controller.finishDeckTransition(DeckStage.Closing, false)
            assertEquals(DeckStage.Compact, controller.state.value.deck)
            assertEquals(edge, controller.state.value.dock)
            assertEquals("draft", controller.state.value.inputText)
            controller.expandDeck(true)
            controller.finishDeckTransition(DeckStage.Opening, false)
            assertEquals(DeckStage.Closing, controller.state.value.deck)
            controller.onSessionHidden()
            controller.finishDeckTransition(DeckStage.Opening, true)
            assertEquals(DeckStage.Compact, controller.state.value.deck)
        }
    }

    @Test fun typingOnlyBlocksExpansionAtTheBottomUntilTheImeDisconnects() {
        for (edge in listOf(DockEdge.Bottom, DockEdge.Left, DockEdge.Right)) {
            val controller = AssistantController(AssistantPrefsStore(tmp.newFile()))
            controller.onDockChanged(edge)
            controller.onSystemActivate(micAvailable = false)
            controller.updateInputText("draft")
            val bottom = edge == DockEdge.Bottom
            assertEquals(!bottom, controller.state.value.canExpandWhileTyping(keyboardConnected = false))
            assertEquals(!bottom, controller.state.value.canExpandWhileTyping(keyboardConnected = true))
            controller.expandDeck(true)
            if (bottom) {
                assertEquals(DeckStage.Compact, controller.state.value.deck)
                controller.requestTextInput(false)
                assertFalse(controller.state.value.canExpandWhileTyping(keyboardConnected = true))
                controller.expandDeck(otherHome = true, keyboardConnected = true)
                assertEquals(DeckStage.Compact, controller.state.value.deck)
                assertTrue(controller.state.value.canExpandWhileTyping(keyboardConnected = false))
                controller.expandDeck(true)
            }
            controller.finishDeckTransition(DeckStage.Opening, true)
            assertEquals(DeckStage.Full, controller.state.value.deck)
            controller.requestTextInput(true)
            controller.collapseDeck()
            controller.finishDeckTransition(DeckStage.Closing, false)
            assertTrue(controller.state.value.inputRequested)
            assertEquals(!bottom, controller.state.value.canExpandWhileTyping(keyboardConnected = true))
            assertEquals("draft", controller.state.value.inputText)
        }
    }

    @Test fun aHomeChangeDuringAnyPhaseDoesNotMoveTheDockOrRestoreAnOldWindow() {
        for (phase in DeckStage.entries) {
            val controller = AssistantController(AssistantPrefsStore(tmp.newFile()))
            controller.onDockChanged(DockEdge.Left)
            controller.onSystemActivate(micAvailable = false)
            controller.updateInputText("draft")
            if (phase != DeckStage.Compact) controller.expandDeck(true)
            if (phase == DeckStage.Full || phase == DeckStage.Closing) controller.finishDeckTransition(DeckStage.Opening, true)
            if (phase == DeckStage.Closing) controller.collapseDeck()
            assertEquals(phase, controller.state.value.deck)
            controller.collapseDeck()
            controller.finishDeckTransition(DeckStage.Opening, true)
            controller.finishDeckTransition(DeckStage.Closing, false)
            assertEquals(DeckStage.Compact, controller.state.value.deck)
            assertEquals(DockEdge.Left, controller.state.value.dock)
            assertEquals("draft", controller.state.value.inputText)
        }
    }

    @Test
    fun fullDeckSurvivesAReplyUntilNavigation() {
        val controller = AssistantController(AssistantPrefsStore(tmp.newFile()))
        controller.onDockChanged(DockEdge.Right)
        controller.onSystemActivate(micAvailable = false)
        controller.expandDeck(true)
        controller.finishDeckTransition(DeckStage.Opening, true)
        controller.setMode(PresentationMode.Idle)
        assertTrue(controller.state.value.showsSidePocket)
        controller.setMode(PresentationMode.Listening)
        controller.endVoiceInput()
        assertTrue(controller.state.value.showsSidePocket)
        assertTrue(controller.state.value.preserveInteraction)
        assertFalse(controller.state.value.canMoveForScreens)
        controller.onSystemNavigation()
        assertEquals(DeckStage.Compact, controller.state.value.deck)
    }

    @Test
    fun screensWaitForSpeechAndInputAndKeepTheConversationWhenMovingToTheSide() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "from-chat.json")))
        controller.onDockChanged(DockEdge.Left, .55f)
        controller.onDockChanged(DockEdge.Bottom)
        controller.onSystemActivate()
        controller.updateInputText("черновик")
        val listening = controller.state.value
        controller.onScreensStarted()
        assertEquals(listening, controller.state.value)
        controller.requestTextInput(true)
        val composing = controller.state.value
        controller.onScreensStarted()
        assertEquals(composing, controller.state.value)
        controller.requestTextInput(false)
        controller.setMode(PresentationMode.Working)
        val before = controller.state.value
        controller.onScreensStarted()
        controller.onScreensStarted()
        controller.onScreensFinished()
        assertEquals(before.copy(dock = DockEdge.Left), controller.state.value)
        controller.onSessionHidden()
        assertEquals(DockEdge.Bottom, controller.state.value.dock)
        controller.onScreensStarted()
        assertFalse(controller.isOverlayActive)
    }

    @Test
    fun hidingTheSystemWindowReleasesLocalScreenControls() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "surface.json")))
        controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        assertFalse(controller.windowDrawn.value)
        controller.windowDrawn.value = true
        controller.onSessionHidden()
        assertFalse(controller.windowDrawn.value)
    }

    @Test
    fun launcherScreensUseTheLastSideWithoutChangingTheNextAssistantCall() {
        val store = AssistantPrefsStore(File(tmp.root, "launcher.json"))
        val controller = AssistantController(store)
        controller.onDockChanged(DockEdge.Left, .62f)
        controller.onDockChanged(DockEdge.Bottom)
        controller.updateInputText("draft")
        controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        val first = controller.state.value
        assertTrue(first.visible)
        assertFalse(first.sideMinimized)
        assertTrue(first.screenCoilsOpen)
        assertTrue(first.showsSidePocket)
        assertEquals(DockEdge.Left, first.dock)
        assertEquals(.62f, first.dockYFraction)
        assertEquals(PresentationMode.Dialog, first.presentationMode)
        assertFalse(first.inputRequested)
        assertFalse(first.content.micDenied)
        assertEquals(DockEdge.Bottom, store.load().lastDock)
        controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        assertEquals(first, controller.state.value)
        controller.onScreensFinished()
        assertTrue(controller.state.value.dismissRequested)
        controller.onSessionHidden()
        controller.onSystemActivate()
        assertEquals(DockEdge.Bottom, controller.state.value.dock)
        assertEquals("draft", controller.state.value.inputText)
    }

    @Test fun openingScreensIsImmediateAndOutsideTouchKeepsThemMinimized() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "coils.json")))
        controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        controller.setMode(PresentationMode.Idle)
        assertTrue(controller.state.value.showsSidePocket && controller.state.value.screenCoilsOpen)
        controller.onOutsideTouch()
        controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        assertTrue(controller.state.value.sideMinimized)
        assertFalse(controller.state.value.screenCoilsOpen)
        controller.onScreensFinished()
        assertTrue(controller.state.value.dismissRequested)
    }

    @Test fun invokingDuringTypingKeepsTheSamePocketAndKeyboard() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "typing.json")))
        controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        controller.openSidePocket()
        controller.requestTextInput(true)
        controller.updateInputText("draft")
        val typing = controller.state.value
        controller.onSystemActivate()
        controller.onScreensFinished()
        assertTrue(controller.state.value.inputRequested)
        assertEquals(typing.inputText, controller.state.value.inputText)
        assertEquals(typing.dock, controller.state.value.dock)
        assertFalse(controller.state.value.dismissRequested)
    }

    @Test
    fun closingTheLastCoilOnlyDismissesAnAutomaticDock() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "coils.json")))
        controller.onSystemActivate(ActivationTrigger.LauncherScreens, micAvailable = false)
        assertFalse(controller.state.value.inputRequested)
        assertFalse(controller.state.value.content.micDenied)
        controller.openSidePocket()
        controller.onScreensFinished(coilsOpen = true)
        assertTrue(controller.state.value.dismissRequested)
        controller.onSessionHidden()
        controller.onDockChanged(DockEdge.Right)
        controller.onSystemActivate(micAvailable = false)
        controller.onOutsideTouch()
        controller.onScreensFinished()
        assertFalse(controller.state.value.dismissRequested)
    }

    @Test
    fun launcherScreensNeverReplaceAnOpenChatOrCloseItWithTheLastTask() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "open.json")))
        controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        assertEquals(DockEdge.Right, controller.state.value.dock)
        controller.openSidePocket()
        controller.requestTextInput(true)
        val chat = controller.state.value
        controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        controller.onScreensFinished()
        assertEquals(chat, controller.state.value)
        controller.onSessionHidden()
        controller.onSystemActivate(micAvailable = false)
        val manual = controller.state.value
        controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        controller.onScreensFinished()
        assertEquals(manual, controller.state.value)
    }

    @Test
    fun thinkingStaysInTheOpenChatThroughToolWorkUntilTheReplyArrives() {
        for (edge in listOf(DockEdge.Bottom, DockEdge.Left, DockEdge.Right)) {
            val state = AssistantOverlayState(dock = edge, mode = PresentationMode.Working, agentThinking = true)
            assertTrue(state.showsThinking)
            val working = state.copy(agentThinking = false, content = AssistantContent(planRunning = true))
            assertTrue(working.showsThinking)
            assertFalse(working.copy(content = working.content.copy(body = "ответ")).showsThinking)
            assertFalse(working.copy(content = working.content.copy(openUiSpec = "card")).showsThinking)
            assertFalse(working.copy(mode = PresentationMode.Approval).showsThinking)
            assertFalse(working.copy(mode = PresentationMode.Idle).showsThinking)
            if (edge != DockEdge.Bottom) assertFalse(working.copy(sideMinimized = true).showsThinking)
        }
    }

    @Test
    fun cancelVoiceLeavesNoLiveInputAndPreservesTheDraftOnBothSurfaces() {
        for (edge in DockEdge.entries) {
            val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "voice-$edge.json")))
            controller.onDockChanged(edge)
            controller.updateInputText("draft")
            controller.onSystemActivate(ActivationTrigger.VoiceWake)
            controller.updateVoiceInput(.76f, "first")
            assertEquals("first", controller.state.value.content.liveTranscript)
            assertEquals(.76f, controller.state.value.voiceAmplitude)
            controller.endVoiceInput()
            with(controller.state.value) {
                assertFalse(mode == PresentationMode.Listening)
                assertEquals(0f, voiceAmplitude)
                assertEquals("", content.liveTranscript)
                assertEquals("draft", inputText)
                assertEquals(edge, dock)
            }
            controller.updateVoiceInput(.85f, "late")
            assertEquals("", controller.state.value.content.liveTranscript)
            controller.onSystemActivate(ActivationTrigger.VoiceWake)
            assertEquals(PresentationMode.Listening, controller.state.value.mode)
            assertEquals("", controller.state.value.content.liveTranscript)
        }
    }

    @Test
    fun wakeReopensExistingConversationAndKeepsAgentWork() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "wake.json")))
        controller.onSystemActivate()
        controller.onDockChanged(DockEdge.Right)
        controller.updateInputText("draft")
        controller.setAgentThinking(true)
        controller.onOutsideTouch()
        controller.onSystemActivate(ActivationTrigger.VoiceWake)
        with(controller.state.value) {
            assertEquals(ActivationTrigger.VoiceWake, lastTrigger)
            assertFalse(sideMinimized)
            assertEquals("draft", inputText)
            assertTrue(agentThinking)
            assertEquals(DockEdge.Right, dock)
            assertEquals(PresentationMode.Listening, mode)
        }
        controller.setMode(PresentationMode.Listening)
        controller.endVoiceInput()
        assertTrue(controller.state.value.agentThinking)
        assertEquals(PresentationMode.Working, controller.state.value.mode)
    }

    @Test
    fun idleEdgeShowsTheCounterWithoutOpeningTheChat() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "idle-edge.json")))
        controller.onSystemActivate()
        controller.onDockChanged(DockEdge.Right, .6f)
        controller.setMode(PresentationMode.Idle)
        for (n in 1..6) {
            controller.updateDeviceControlBanner(DeviceControlBanner("step", true, n))
            assertFalse(controller.state.value.showsSidePocket)
            assertEquals(PresentationMode.Idle, controller.state.value.mode)
        }
    }

    @Test
    fun editorDoesNotReplaceWorkAndCanReopenOnEveryEdge() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "editing.json")))
        controller.onSystemActivate()
        controller.updateDeviceControlBanner(DeviceControlBanner("step", true, 3))
        for (edge in listOf(DockEdge.Bottom, DockEdge.Left, DockEdge.Right)) {
            controller.onDockChanged(edge)
            for (mode in listOf(PresentationMode.Working, PresentationMode.Approval, PresentationMode.Speaking)) {
                controller.setMode(mode)
                repeat(2) {
                    controller.requestTextInput(true)
                    assertTrue(controller.state.value.inputRequested)
                    assertEquals(mode, controller.state.value.mode)
                    controller.updateInputText("draft")
                    controller.onScreensStarted()
                    assertFalse(controller.state.value.screenCoilsOpen)
                    controller.requestTextInput(false)
                    assertEquals("draft", controller.state.value.inputText)
                    assertEquals(mode, controller.state.value.mode)
                }
            }
        }
    }

    @Test
    fun anExplicitScreenChoiceSurvivesPendingApprovalUntilTheUserReturns() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "inspect.json")))
        controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        controller.closeScreenCoils()
        controller.setMode(PresentationMode.Approval)
        controller.requestTextInput(true)
        controller.updateInputText("draft")
        controller.onScreensStarted()
        assertFalse(controller.state.value.screenCoilsOpen)
        controller.openScreenCoils()
        controller.setMode(PresentationMode.Approval)
        with(controller.state.value) {
            assertTrue(screenCoilsOpen)
            assertFalse(inputRequested)
            assertEquals(PresentationMode.Approval, mode)
            assertEquals("draft", inputText)
        }
        controller.onScreensFinished()
        assertFalse(controller.state.value.dismissRequested)
        assertFalse(controller.state.value.screenCoilsOpen)
        controller.setMode(PresentationMode.Listening)
        controller.openScreenCoils()
        assertFalse(controller.state.value.screenCoilsOpen)
    }

    @Test
    fun parallelScreensDoNotStealInputOrReactivateTheAssistant() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "screens.json")))
        controller.onSystemActivate()
        controller.onDockChanged(DockEdge.Left, .65f)
        controller.requestTextInput(true)
        controller.updateInputText("draft")
        val initial = controller.state.value
        for (n in 1..6) {
            controller.updateDeviceControlBanner(DeviceControlBanner("step", true, n))
            with(controller.state.value) {
                assertEquals(initial.mode, mode)
                assertEquals(initial.lastTrigger, lastTrigger)
                assertEquals(initial.activationSeq, activationSeq)
                assertEquals(initial.dockYFraction, dockYFraction)
                assertEquals("draft", inputText)
                assertTrue(inputRequested)
                assertEquals(n, content.deviceControlBanner?.screenCount)
            }
        }
        controller.onOutsideTouch()
        controller.updateDeviceControlBanner(DeviceControlBanner("other", true, 3))
        assertTrue(controller.state.value.sideMinimized)
        controller.updateDeviceControlBanner(null)
        assertFalse(controller.state.value.showsSidePocket)
        for (mode in listOf(PresentationMode.Listening, PresentationMode.Approval, PresentationMode.Speaking)) {
            controller.setMode(mode)
            controller.updateDeviceControlBanner(DeviceControlBanner("step", true, 1))
            assertEquals(mode, controller.state.value.mode)
            controller.updateDeviceControlBanner(null)
        }
    }

    @Test
    fun outsideTouchKeepsTheSideDraftAndBackgroundWorkUntilReopened() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "outside.json")))
        controller.onSystemActivate()
        controller.onDockChanged(DockEdge.Right, 0.8f)
        controller.requestTextInput(true)
        controller.updateInputText("draft")
        controller.requestTextInput(false)
        assertTrue(controller.state.value.showsSidePocket)
        controller.requestTextInput(true)
        controller.onOutsideTouch()
        controller.setMode(PresentationMode.Working)
        with(controller.state.value) {
            assertFalse(inputRequested)
            assertFalse(showsSidePocket)
            assertEquals(PresentationMode.Idle, presentationMode)
            assertEquals("draft", inputText)
            assertEquals(DockEdge.Right, dock)
        }
        controller.openSidePocket()
        assertTrue(controller.state.value.showsSidePocket)
        assertEquals(PresentationMode.Working, controller.state.value.presentationMode)
        controller.onDockChanged(DockEdge.Bottom)
        controller.onOutsideTouch()
        assertTrue(controller.state.value.dismissRequested)
        controller.onSystemActivate()
        assertFalse(controller.state.value.dismissRequested)
    }

    @Test
    fun prefsStoreUpgradesCleanlyAndProtectsFutureSchemaVersions() {
        val file = File(tmp.root, AssistantPrefsStore.FILE_NAME)
        val store = AssistantPrefsStore(file)
        val defaults = store.load()
        assertEquals(DockEdge.Right, defaults.lastDock)
        assertTrue(defaults.alwaysOn)
        assertFalse(store.readOnly)

        assertTrue(
            store.save(
                defaults.copy(
                    lastDock = DockEdge.Left,
                    lastSideEdge = DockEdge.Left,
                    dockYFraction = 0.35f,
                    attachScreenContext = false,
                ),
            ),
        )
        val reloaded = AssistantPrefsStore(file).load()
        assertEquals(DockEdge.Left, reloaded.lastDock)
        assertEquals(DockEdge.Left, reloaded.lastSideEdge)
        assertEquals(0.35f, reloaded.dockYFraction, 0.001f)
        assertFalse(reloaded.attachScreenContext)

        val futurePayload = """{"v":99,"data":{"alwaysOn":false}}"""
        file.writeText(futurePayload)
        val futureStore = AssistantPrefsStore(file)
        val fallback = futureStore.load()
        assertTrue(futureStore.readOnly)
        assertEquals(DockEdge.Right, fallback.lastDock)
        assertFalse(futureStore.save(fallback.copy(alwaysOn = false)))
        assertEquals(futurePayload, file.readText())
    }

    @Test
    fun firstCallStartsOnRightAndLaterCallsRespectAnExplicitDock() {
        val file = File(tmp.root, AssistantPrefsStore.FILE_NAME)
        val store = AssistantPrefsStore(file)
        for (dock in listOf(null, "unknown", "bottom", "left", "right")) {
            val data = if (dock == null) "{}" else """{"lastDock":"$dock"}"""
            file.writeText("""{"v":1,"data":$data}""")
            val expected = when (dock) {
                "bottom" -> DockEdge.Bottom
                "left" -> DockEdge.Left
                else -> DockEdge.Right
            }
            for (mic in listOf(true, false)) {
                val controller = AssistantController(store)
                assertEquals(expected, controller.state.value.dock)
                controller.onSystemActivate(micAvailable = mic)
                assertEquals(expected, controller.state.value.dock)
                controller.onSessionHidden()
                controller.onSystemActivate(ActivationTrigger.VoiceWake)
                assertEquals(expected, controller.state.value.dock)
            }
        }
    }

    @Test
    fun repeatedActivationPreservesCurrentDockEdgeAndTriggersRipple() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "prefs.json")))
        controller.onDockChanged(DockEdge.Right, 0.38f)

        controller.onSystemActivate(ActivationTrigger.SystemAssist, micAvailable = true)
        val first = controller.state.value
        assertTrue(first.visible)
        assertEquals(DockEdge.Right, first.dock)
        assertEquals(PresentationMode.Listening, first.mode)
        assertEquals(1L, first.activationSeq)

        controller.onSystemActivate(ActivationTrigger.SystemAssist, micAvailable = false)
        val second = controller.state.value
        assertEquals(DockEdge.Right, second.dock)
        assertEquals(PresentationMode.Dialog, second.mode)
        assertTrue(second.inputRequested)
        assertTrue(second.content.micDenied)
        assertEquals(2L, second.activationSeq)
    }

    @Test
    fun systemNavigationDismissesBottomEvenWhenAlwaysOnAndDoesNotReopenForHostIme() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "navigation.json")))
        controller.onDockChanged(DockEdge.Bottom)
        controller.onSystemActivate(micAvailable = false)
        controller.updateInputText("draft")
        controller.onSystemNavigation()
        controller.onSystemNavigation()
        controller.setMode(PresentationMode.Idle)
        controller.onHostImeChanged(true)
        with(controller.state.value) {
            assertTrue(dismissRequested)
            assertFalse(inputRequested)
            assertEquals(DockEdge.Bottom, dock)
            assertEquals("draft", inputText)
        }
        controller.onSessionHidden()
        controller.onSystemNavigation()
        assertFalse(controller.state.value.visible)
        assertFalse(controller.state.value.dismissRequested)
    }

    @Test
    fun systemNavigationMinimizesPinnedSidesWithoutLosingTheirTaskOrPosition() {
        for (edge in listOf(DockEdge.Left, DockEdge.Right)) {
            val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "$edge.json")))
            controller.onSystemActivate()
            controller.onDockChanged(edge, 0.71f)
            controller.requestTextInput(true)
            controller.updateInputText("draft")
            controller.setMode(PresentationMode.Working)
            controller.onSystemNavigation()
            controller.onSystemNavigation()
            with(controller.state.value) {
                assertTrue(visible)
                assertFalse(dismissRequested)
                assertFalse(inputRequested)
                assertFalse(showsSidePocket)
                assertEquals(PresentationMode.Idle, presentationMode)
                assertEquals(edge, dock)
                assertEquals(0.71f, dockYFraction, 0f)
            }
            controller.openSidePocket()
            assertEquals("draft", controller.state.value.inputText)
            assertEquals(PresentationMode.Working, controller.state.value.presentationMode)
            controller.updatePrefs { it.copy(alwaysOn = false) }
            controller.onSystemNavigation()
            assertTrue(controller.state.value.dismissRequested)
        }
    }

    @Test
    fun hostImeMovesBottomIdleToSideAndRestoresOnClose() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "prefs3.json")))
        controller.onDockChanged(DockEdge.Bottom)
        controller.onSystemActivate()
        controller.setMode(PresentationMode.Idle)

        controller.onHostImeChanged(true)
        assertEquals(DockEdge.Right, controller.state.value.dock)
        assertEquals(DockEdge.Bottom, controller.state.value.savedDockBeforeIme)

        controller.onHostImeChanged(false)
        assertEquals(DockEdge.Bottom, controller.state.value.dock)
        assertNull(controller.state.value.savedDockBeforeIme)
    }

    @Test
    fun fullscreenMediaShrinksSideIdleToStealthAndRestores() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "prefs4.json")))
        controller.onDockChanged(DockEdge.Left)
        controller.onSystemActivate()
        controller.setMode(PresentationMode.Idle)

        controller.onFullscreenMediaChanged(true)
        assertEquals(PresentationMode.Stealth, controller.state.value.mode)

        controller.onFullscreenMediaChanged(false)
        assertEquals(PresentationMode.Idle, controller.state.value.mode)
    }

    @Test
    fun bottomDockAlwaysShowsFullBlackSpaceAndFeedAppendsWithCap() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "prefs5.json")))
        controller.onDockChanged(DockEdge.Bottom)
        controller.onSystemActivate()
        controller.setMode(PresentationMode.Idle)
        assertTrue(controller.state.value.showsBottomBlackSpace)

        controller.appendFeed(AssistantFeedRole.User, "you", "run tests")
        controller.appendFeed(AssistantFeedRole.User, "you", "run tests")
        assertEquals(1, controller.state.value.content.feed.size)

        controller.setAgentThinking(true)
        assertTrue(controller.state.value.agentThinking)
        controller.markTurnDone()
        assertFalse(controller.state.value.agentThinking)
        assertEquals(1L, controller.state.value.turnDoneSeq)

        for (i in 1..40) {
            controller.appendFeed(AssistantFeedRole.Step, "step", "item $i")
        }
        assertEquals(AssistantController.MAX_FEED_ENTRIES, controller.state.value.content.feed.size)

        controller.onDockChanged(DockEdge.Right, 0.45f)
        assertFalse(controller.state.value.showsBottomBlackSpace)
    }

    @Test fun closingTheListAndMinimizingTheSideChatHaveDifferentDestinations() {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "pocket.json")))
        controller.onSystemActivate(ActivationTrigger.LauncherScreens)
        controller.closeScreenCoils()
        assertTrue(controller.state.value.showsSidePocket)
        assertFalse(controller.state.value.screenCoilsOpen)
        controller.onOutsideTouch()
        assertFalse(controller.state.value.showsSidePocket)
        controller.onScreensStarted()
        assertTrue(controller.state.value.screenCoilsOpen)
        assertTrue(controller.state.value.showsSidePocket)
        controller.onOutsideTouch()
        assertFalse(controller.state.value.dismissRequested)
        assertTrue(controller.state.value.sideMinimized)
    }

    @Test fun missingSideWindowIsRestoredOnlyWhileRequested() = runBlocking {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "lost-window.json")))
        val requests = Channel<Unit>(Channel.UNLIMITED)
        val watch = launch {
            controller.maintainScreenWindow {
                requests.trySend(Unit)
                controller.onSystemActivate(ActivationTrigger.LauncherScreens)
                controller.windowDrawn.value = true
                true
            }
        }
        withTimeout(3000) {
            requests.receive()
            controller.onOutsideTouch()
            assertTrue(controller.state.value.sideMinimized)
            controller.onSessionHidden()
            requests.receive()
        }
        assertTrue(controller.state.value.showsSidePocket)
        controller.screenGooseDismissed.value = true
        controller.onSessionHidden()
        withTimeout(2000) { watch.join() }
        assertTrue(requests.tryReceive().isFailure)
    }

    @Test fun logicalVisibilityDoesNotReplaceTheFirstFrameAndCancellationStopsRetries() = runBlocking {
        val controller = AssistantController(AssistantPrefsStore(File(tmp.root, "first-frame.json")))
        val requests = Channel<Unit>(Channel.UNLIMITED)
        val watch = launch {
            controller.maintainScreenWindow {
                controller.onSystemActivate(ActivationTrigger.LauncherScreens)
                requests.trySend(Unit)
                true
            }
        }
        withTimeout(4000) {
            requests.receive()
            requests.receive()
        }
        assertFalse(controller.windowDrawn.value)
        watch.cancelAndJoin()
        assertTrue(requests.tryReceive().isFailure)
    }
}
