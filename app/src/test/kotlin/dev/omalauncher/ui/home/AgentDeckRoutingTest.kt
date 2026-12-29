package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.omalauncher.assistant.AssistantTask
import dev.omalauncher.assistant.CompletionCriterion
import dev.omalauncher.assistant.CompletionCriterionKind
import dev.omalauncher.assistant.TaskLifecycleOrigin
import dev.omalauncher.assistant.TaskResult
import dev.omalauncher.assistant.TaskStatus
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.ui.ExpressiveIconShape
import dev.omalauncher.voice.AcpLink
import dev.omalauncher.voice.Act
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentSessionHandle
import dev.omalauncher.voice.AgentTabSpec
import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.voice.AgentChatProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.random.Random

class AgentDeckRoutingTest {
    @Test fun outgoingBubbleUsesTheFieldAndLandsOnTheMovingRow() {
        val field = Rect(42f, 600f, 310f, 654f)
        val bubble = Rect(214f, 500f, 376f, 544f)
        val viewport = Size(400f, 860f)
        fun position(t: Float, target: Rect = bubble, rtl: Boolean = false) =
            promptFlightPosition(field, target, viewport, rtl, t)
        assertEquals(Offset(42f, 605f), position(0f))
        assertEquals(Offset(148f, 605f), position(0f, rtl = true))
        assertEquals(Offset(171f, 552.5f), position(.5f))
        val moved = bubble.translate(Offset(0f, 158f))
        assertEquals(moved.top, position(.5f, moved).y)
        assertEquals(moved.topLeft, position(1f, moved))
        assertEquals(moved.topLeft, position(1f, moved, rtl = true))
        assertEquals(Offset(20f, 454f), position(0f, Rect(0f, 32f, 380f, 232f)))
        assertEquals(Offset.Zero, position(0f, Rect(0f, 0f, 400f, 800f)))
    }

    @Test fun messageReadoutSkipsUiSourceAndDistinguishesChatOwners() {
        val card = "```openui\nroot = Card()\n```"
        assertEquals("", messageReadText(card))
        assertEquals("Привет", messageReadText("Привет\n\n$card"))
        val selected = MessageReadKey("agy", 1, "1")
        assertNotEquals(selected, selected.copy(bin = "other"))
        assertNotEquals(selected, selected.copy(epoch = 2))
        assertNotEquals(selected, selected.copy(id = "2"))
    }

    @Test fun assistantDeckDispatchesOnlyToTheCurrentAuthorizedTabAndPreservesBothDrafts() {
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("agy", "agy", "ACP", "/root"), AgentTabSpec("claude", "claude", "STREAM", "/root")),
            launcher = { _, _, _ -> error("Window actions must use the assistant bridge") },
        )
        val tab = checkNotNull(hub.activeTab)
        tab.draft = "home"
        tab.assistantDraft = "draft"
        var allowed = false
        val sent = mutableListOf<Pair<String, String?>>()
        val window = DeckWindowActions(
            settings = {},
            canAct = { allowed && it === tab },
            submit = { _, prompt, display -> sent += prompt to display },
            menu = { _, _ -> },
            initialPosition = null,
        )
        sendDeckAction(hub, tab, window, "blocked")
        allowed = true
        sendDeckAction(hub, tab, window, "retry")
        sendDeckAction(hub, tab, window, "form", "display")
        hub.selectTab(hub.tabs.first { it !== tab }.bin)
        sendDeckAction(hub, tab, window, "stale")
        assertEquals(listOf("retry" to null, "form" to "display"), sent)
        assertEquals("home", tab.draft)
        assertEquals("draft", tab.assistantDraft)
    }

    @Test fun smoothTextPreservesMarkdownRenderingAndMixedScripts() {
        assertTrue(canRevealAsText("Пётр выбрал пиджак 🪿 за 2 300 ₽"))
        assertTrue(canRevealAsText("مرحبا, Пётр!"))
        for (markdown in listOf("**жирный**", "[ссылка](https://ya.ru)", "1. один", "код\nответ",
            "| № | День |", "~~отмена~~", "# заголовок", "   отступ", "user_name", "https://example.org")) {
            assertFalse(markdown, canRevealAsText(markdown))
        }
    }

    @Test fun liveReplyRevealsWordsAndFinishesTheEntireBacklog() {
        val typing = ReplyTyping()
        val first = typing.advance("", "Пётр выбрал пиджак", true)
        assertEquals("Пётр ", first)
        val target = "Пётр выбрал пиджак " + "для корпоратива 🪿 ".repeat(120)
        var visible = first
        repeat(65) {
            val next = typing.advance(visible, target, false)
            assertTrue(next.startsWith(visible))
            assertFalse(next.last().isHighSurrogate())
            visible = next
        }
        assertEquals(target, visible)
        assertEquals("Другой ответ", typing.advance(visible, "Другой ответ", true))
    }

    @Test fun deliveredResponseDoesNotFlashPastAndKeepsWordBoundaries() {
        val typing = ReplyTyping()
        val message = "Пётр выбрал пиджак и ботинки для корпоратива. ".repeat(9)
        var shown = ""
        repeat(10) {
            shown = typing.advance(shown, message, false)
            assertTrue(shown.endsWith(" "))
        }
        assertTrue(shown.length in 1 until message.length / 2)
        repeat(60) { shown = typing.advance(shown, message, false) }
        assertEquals(message, shown)
    }

    @Test fun singlePipeIsTextAndChunkUpdatesKeepThePrintedPrefix() {
        val typing = ReplyTyping()
        val first = typing.advance("", "Пётр | отвечает на вопрос", true)
        assertEquals("Пётр ", first)
        assertEquals("Пётр | ", typing.advance(first, "Пётр | отвечает на вопрос про 🪿", false))
    }

    @Test fun tableRowsAppearTogether() {
        val row = "| Рубашка | 990 ₽ |\n"
        assertEquals(row, ReplyTyping().advance("", row + "| Пиджак | 1500 ₽ |", true))
    }

    @Test fun deckTransitionUsesTheSameHeightForTheCardAndConversation() {
        val heights = (-1..11).map { deckTransitionHeightPx(1400, 1800, it / 10f) }
        assertEquals(listOf(1400) + (1400..1800 step 40) + 1800, heights)
        for (height in heights + heights.reversed()) {
            assertEquals(0, computeDeckImeOverlapPx(height, deckViewportHeight(height, 630, 1800, 0)))
            assertEquals(1270, deckViewportHeight(height, 630, 1350, 80))
        }
        assertEquals(630, deckTransitionHeightPx(630, 630, 0.6f))
    }

    @Test fun multilineBarOnlyConsumesSpaceThatWouldOverlapTheDeck() {
        assertEquals(500, deckViewportHeight(500, 140, 720, 78))
        assertEquals(422, deckViewportHeight(500, 140, 500, 78))
        assertEquals(140, deckViewportHeight(500, 140, 190, 100))
        assertEquals(500, deckViewportHeight(500, 140, 500, -30))
    }

    @Test fun agentDeckActiveExcludesFacePagesNonHomePagesAndOpenDrawer() {
        assertTrue(isAgentDeckActive(true, faceShowing = false, activePage = 1, homePage = 1, panelShown = false))
        assertFalse(isAgentDeckActive(false, faceShowing = false, activePage = 1, homePage = 1, panelShown = false))
        assertFalse(isAgentDeckActive(true, faceShowing = true, activePage = 0, homePage = 1, panelShown = false))
        assertFalse(isAgentDeckActive(true, faceShowing = false, activePage = 2, homePage = 1, panelShown = false))
        assertFalse(isAgentDeckActive(true, faceShowing = false, activePage = 1, homePage = 1, panelShown = true))
    }

    @Test fun formatStatusLabelCapitalizesFirstCharacter() {
        assertEquals("Читает Folders.kt", formatStatusLabel("читает Folders.kt", Locale("ru")))
        assertEquals("Read HomeGrid.kt", formatStatusLabel("  read HomeGrid.kt ", Locale.US))
        assertEquals("Готово", formatStatusLabel("Готово", Locale("ru")))
        assertEquals("", formatStatusLabel("   ", Locale.US))
    }

    @Test fun liveCallKeepsMessageActionsButNeverStartsDictation() {
        assertEquals(null, promptAction(ComposerOrbMode.Voice, false, false, true))
        assertEquals(InputAction.Mic, promptAction(ComposerOrbMode.Voice, false, false, false))
        assertEquals(InputAction.Send, promptAction(ComposerOrbMode.Send, false, true, true))
        assertEquals(InputAction.Queue, promptAction(ComposerOrbMode.Queue, false, true, true))
        assertEquals(InputAction.StopJob, promptAction(ComposerOrbMode.Stop, false, false, true))
        assertEquals(InputAction.Send, promptAction(ComposerOrbMode.Voice, true, false, false))
    }

    @Test fun resolveComposerOrbModeReplacesVoiceWithStopWhileDeckBusy() {
        assertEquals(ComposerOrbMode.Voice, resolveComposerOrbMode(hasSend = false, listening = false, deckBusy = false))
        assertEquals(ComposerOrbMode.Stop, resolveComposerOrbMode(hasSend = false, listening = false, deckBusy = true))
        assertEquals(ComposerOrbMode.Queue, resolveComposerOrbMode(hasSend = true, listening = false, deckBusy = true))
        assertEquals(ComposerOrbMode.Send, resolveComposerOrbMode(hasSend = true, listening = false, deckBusy = false))
        assertEquals(ComposerOrbMode.Voice, resolveComposerOrbMode(hasSend = false, listening = true, deckBusy = true))
    }

    @Test fun computeDeckHeightPxNeverJumpsDownWhenKeyboardAnimates() {
        val baseSplit = 1300
        val minDeck = 500
        val imeSteps = listOf(0, 1, 120, 400, 700, 860, 700, 400, 120, 1, 0)
        for (ime in imeSteps) {
            val ceiling = if (ime > 0) 2050 - ime else null
            val h = computeDeckHeightPx(baseSplit, ceiling, minDeck)
            assertTrue("height $h exceeded split base $baseSplit at ime=$ime", h <= baseSplit)
            assertTrue("height $h dropped below min at ime=$ime", h >= minDeck)
        }
        assertEquals(1300, computeDeckHeightPx(baseSplit, 2049, minDeck))
        assertEquals(1190, computeDeckHeightPx(baseSplit, 1190, minDeck))
        assertEquals(1300, computeDeckHeightPx(baseSplit, null, minDeck))
    }

    @Test fun folderSecondaryRevealFadesInInsideCardAndClearsEarlyOnClose() {
        assertEquals(0f, folderSecondaryItemAlpha(0f, closing = false), 1e-4f)
        assertEquals(1f, folderSecondaryItemAlpha(1f, closing = false), 1e-4f)
        assertTrue(folderSecondaryItemAlpha(0.5f, closing = false) in 0.1f..0.9f)
        assertEquals(0f, folderSecondaryItemAlpha(0.5f, closing = true), 1e-4f)
        assertTrue(folderSecondaryItemAlpha(0.85f, closing = true) > 0.5f)
    }

    @Test fun parseDockFoldersReadsValidJsonAndIgnoresInvalid() {
        val sample =
            """
            {
              "version": 1,
              "folders": [
                {
                  "name": "Photos",
                  "apps": [
                    { "key": "com.google.android.apps.photos/.home.HomeActivity", "label": "Photos" },
                    { "key": "com.example/.CameraActivity", "label": "" }
                  ]
                },
                {
                  "name": "Empty",
                  "apps": []
                }
              ]
            }
            """.trimIndent()
        val parsed = parseDockFolders(sample)
        assertEquals(1, parsed.size)
        assertEquals("Photos", parsed[0].name)
        assertEquals(2, parsed[0].apps.size)
        assertEquals("Photos", parsed[0].apps[0].label)
        assertEquals("CameraActivity", parsed[0].apps[1].label)
        assertTrue(parseDockFolders("not json").isEmpty())
        assertTrue(parseDockFolders("").isEmpty())
    }

    @Test fun visibleAssistantPartsHideReasoningAndExposeToolDisclosure() {
        assertFalse(isVisibleAssistantPart(ReasoningPart(id = "r1", text = "thinking")))
        assertFalse(isVisibleAssistantPart(TextPart(id = "t0", text = "   ")))
        assertTrue(isVisibleAssistantPart(TextPart(id = "t1", text = "Привет")))
        assertTrue(isVisibleAssistantPart(ToolPart(id = "p1", name = "run", state = ToolState.INPUT_AVAILABLE)))
        assertTrue(isVisibleAssistantPart(ToolPart(id = "p2", name = "run", state = ToolState.OUTPUT_AVAILABLE)))
        assertTrue(isVisibleAssistantPart(ToolPart(id = "p3", name = "run", state = ToolState.APPROVAL_REQUESTED)))
        assertTrue(isVisibleAssistantPart(FilePart(id = "f1", mediaType = "image/png", url = "file:///a.png")))
        assertEquals("~", formatCompactCwd("/root"))
        assertEquals("~/.config/omalauncher", formatCompactCwd("/root/.config/omalauncher/"))
    }

    @Test fun folderGeometryAnchorsNearOriginAndDockRenameUpdatesJson() {
        val density = Density(2f)
        val leftGeo =
            FolderGeometry(
                width = 1080,
                height = 2400,
                cellW = 200f,
                cellH = 220f,
                gap = 16,
                count = 4,
                density = density,
                anchor = Offset(120f, 1980f),
                safeTop = 100,
                safeBottom = 200,
            )
        val rightGeo =
            FolderGeometry(
                width = 1080,
                height = 2400,
                cellW = 200f,
                cellH = 220f,
                gap = 16,
                count = 4,
                density = density,
                anchor = Offset(960f, 1980f),
                safeTop = 100,
                safeBottom = 200,
            )
        assertTrue("left folder (${leftGeo.panel.left}) should open left of right folder (${rightGeo.panel.left})", leftGeo.panel.left < rightGeo.panel.left)
        assertTrue("bottom anchored folder (${leftGeo.panel.bottom}) should stay near bottom, not jump to top", leftGeo.panel.top > 900)
        assertTrue("panel must stay above safeBottom", leftGeo.panel.bottom <= 2400 - 200)

        val sample = """{"version":1,"folders":[{"name":"Док #3","apps":[{"key":"a/.B","label":"App"}]}]}"""
        val renamed = renameDockFolderJson(sample, 0, "Медиа")
        val reparsed = parseDockFolders(renamed.orEmpty())
        assertEquals(1, reparsed.size)
        assertEquals("Медиа", reparsed[0].name)
        assertEquals(0, reparsed[0].index)
    }

    @Test fun resolveAssistantSlotTransitionsTypingToContentInSameBubble() {
        val emptyAssistant = Message("a1", Role.ASSISTANT, emptyList(), createdAt = 1L)
        assertEquals(
            AssistantSlotKind.Typing,
            resolveAssistantSlot(emptyAssistant, isLastAssistant = true, tabBusy = true, hasPendingApprovalOrInput = false),
        )
        assertEquals(
            AssistantSlotKind.Hidden,
            resolveAssistantSlot(emptyAssistant, isLastAssistant = true, tabBusy = false, hasPendingApprovalOrInput = false),
        )
        assertEquals(
            AssistantSlotKind.Hidden,
            resolveAssistantSlot(emptyAssistant, isLastAssistant = true, tabBusy = true, hasPendingApprovalOrInput = true),
        )
        val streamingAssistant = emptyAssistant.copy(parts = listOf(TextPart("t1", "Готово", isStreaming = true)))
        assertEquals(
            AssistantSlotKind.Content,
            resolveAssistantSlot(streamingAssistant, isLastAssistant = true, tabBusy = true, hasPendingApprovalOrInput = false),
        )
    }

    @Test fun folderPreviewSlotRectFitsInsideAnchorAndFooterStaysAtBottom() {
        val anchor = Rect(100f, 500f, 196f, 596f)
        for (count in 1..4) {
            for (i in 0 until count) {
                val slot = folderPreviewSlotRect(anchor, i, count)
                assertTrue("slot $i/$count left out of anchor", slot.left >= anchor.left)
                assertTrue("slot $i/$count right out of anchor", slot.right <= anchor.right)
                assertTrue("slot $i/$count top out of anchor", slot.top >= anchor.top)
                assertTrue("slot $i/$count bottom out of anchor", slot.bottom <= anchor.bottom)
            }
        }
        val geo =
            FolderGeometry(
                width = 1080,
                height = 2400,
                cellW = 200f,
                cellH = 220f,
                gap = 16,
                count = 4,
                density = Density(2f),
                anchor = anchor.center,
            )
        assertTrue(geo.footer.top >= geo.gridBounds.bottom)
    }

    @Test fun oneSearchMathQsTilesAndMascotRenameWork() {
        assertEquals("1 261.5", evaluateSimpleMath("1450*0.87"))
        assertEquals("5", evaluateSimpleMath("(12 + 8) / 4"))
        assertNull(evaluateSimpleMath("42"))
        assertNull(evaluateSimpleMath("wifi"))

        assertTrue(QsTileKind.Wifi in matchQsTiles("wi"))
        assertTrue(QsTileKind.Torch in matchQsTiles("фон"))
        assertTrue(QsTileKind.Bluetooth in matchQsTiles("bt"))
        assertTrue(QsTileKind.Volume in matchQsTiles("звук"))

        assertEquals("Гусь Аркадий", extractMascotRename("назови маскота Гусь Аркадий"))
        assertEquals("Кеша", extractMascotRename("переименуй маскота в «Кеша»"))
        assertEquals("Борис", extractMascotRename("смени имя маскота на Борис!"))
        assertEquals("Goose Bob", extractMascotRename("rename mascot to Goose Bob"))
        assertNull(extractMascotRename("посмотри логи гуся"))
        assertNull(extractMascotRename("что у меня на компе есть вообще"))

        assertEquals("Гусь Петр", Style()[Style.MASCOT_NAME])
        assertFalse(Style()[Style.MASCOT_3D])
        val decoded3d = StyleFile.decode(mapOf(Style.MASCOT_3D.key to true))
        assertEquals(emptyList<String>(), decoded3d.problems)
        assertTrue(decoded3d.style[Style.MASCOT_3D])
        for (shape in ExpressiveIconShape.entries) {
            val decoded = StyleFile.decode(mapOf(Style.ICON_SHAPE.key to shape.id))
            assertEquals(emptyList<String>(), decoded.problems)
            assertEquals(shape.id, decoded.style[Style.ICON_SHAPE])
        }

        val withTorch = GlanceReducer.reduce(nowMs = 1000L, events = emptyList(), ongoing = emptyList(), nextAlarmMs = null, airpods = null, weather = null, torchOn = true)
        assertEquals(GlanceKind.Torch, withTorch.first().kind)
        assertTrue(withTorch.first().urgent)
        assertEquals("01:05", formatElapsedMmSs(65_000L))
    }

    @Test fun assistantRepliesStayCohesiveAcrossToolSteps() {
        val proj = AgentChatProjection(clock = { 1_000L })
        proj.onUserPrompt("Проверь заметки")
        proj.onText("Сверюсь с заметками.")
        proj.onStep(Act(Act.Verb.Read, "phone-setup.md"), "read phone-setup.md", sub = false)
        proj.onText("Готово, ")
        proj.onText("вот итог.")
        val assistants = proj.state.messages.filter { it.role == Role.ASSISTANT }
        assertEquals(1, assistants.size)
        assertEquals("Готово, вот итог.", assistants[0].text)
        assertEquals(1, assistants[0].parts.filterIsInstance<ToolPart>().size)
        val chronology = proj.messageChronology[assistants[0].id].orEmpty()
        assertEquals(2, chronology.size)
        assertEquals(dev.omalauncher.voice.DeckTurnLogEntry.InterimNote("Сверюсь с заметками."), chronology[0])
    }

    @Test fun mascotActivityClassifierMapsGeneralDomainsWithEmoji() {
        assertEquals(MascotActivityKind.Calendar, MascotActivityClassifier.classify(GooseState.Run, Act(Act.Verb.Run, "omalauncher calendar today")))
        assertEquals(MascotActivityKind.Coding, MascotActivityClassifier.classify(GooseState.Edit, Act(Act.Verb.Edit, "AgentDeckView.kt")))
        assertEquals(MascotActivityKind.ReadingCode, MascotActivityClassifier.classify(GooseState.Read, Act(Act.Verb.Read, "Home.kt")))
        assertEquals(MascotActivityKind.Widget, MascotActivityClassifier.classify(GooseState.Edit, Act(Act.Verb.Edit, "widgets/clock.owl")))
        assertEquals(MascotActivityKind.Testing, MascotActivityClassifier.classify(GooseState.Run, Act(Act.Verb.Run, "./gradlew :app:testFossDebugUnitTest")))
        assertEquals(MascotActivityKind.Git, MascotActivityClassifier.classify(GooseState.Run, Act(Act.Verb.Run, "git status")))
        assertEquals(MascotActivityKind.WebSearch, MascotActivityClassifier.classify(GooseState.SearchWeb, Act(Act.Verb.SearchWeb, "kotlin")))
        assertEquals(MascotActivityKind.Phone, MascotActivityClassifier.classify(GooseState.Run, Act(Act.Verb.Run, "omalauncher torch toggle")))
        assertEquals(MascotActivityKind.Messages, MascotActivityClassifier.classify(GooseState.Read, Act(Act.Verb.Read, "telegram inbox")))
        assertEquals(MascotActivityKind.Thinking, MascotActivityClassifier.classify(GooseState.Thinking, null))
    }

    @Test fun easterEggBagCoversAllTenWithoutImmediateRepeatsAndFootKnockPeaks() {
        val bag = GooseEasterEggBag(Random(42))
        assertEquals(GooseEasterEgg.FootKnock, bag.next())
        var prev = GooseEasterEgg.FootKnock
        repeat(29) {
            val next = bag.next()
            assertNotEquals(prev, next)
            prev = next
        }
        assertEquals(10, bag.discoveredCount)

        val lookLeft = GooseKingFrames.render(GooseState.Ready, timeSec = 0.2f, gazeX = -1f, gazeY = 0f)
        val lookRight = GooseKingFrames.render(GooseState.Ready, timeSec = 0.2f, gazeX = 1f, gazeY = 0f)
        assertFalse(lookLeft.contentEquals(lookRight))
        for (poke in GoosePoke.entries) {
            val frame = GooseKingFrames.render(GooseState.Off, 0.5f, pokeElapsedSec = 0.2f, poke = poke)
            assertEquals(GooseKingFrames.SIZE * GooseKingFrames.SIZE, frame.size)
        }
    }

    @Test fun dictationTraceFollowsLoudnessAndStopsInSilence() {
        val trace = dev.omalauncher.ui.VoiceTrace()
        assertEquals(0f, trace.sample(0f), 0f)
        repeat(5) { trace.push(1f, 20f) }
        assertTrue(trace.sample(0f) > .9f)
        assertEquals(0f, trace.sample(20f), 0f)
        repeat(10) { trace.push(0f, 20f) }
        assertTrue(trace.sample(9f) > trace.sample(0f))
        repeat(100) { trace.push(0f, 20f) }
        assertTrue((0..45).all { trace.sample(it.toFloat()) == 0f })
    }

    @Test fun promptDispatchesWhenRootfsIsReadyEvenDuringBootstrapCheck() {
        assertTrue(canDispatchLinuxPrompt(linuxInstalled = true, rootfsReady = false, linuxStopped = false))
        assertTrue(canDispatchLinuxPrompt(linuxInstalled = false, rootfsReady = true, linuxStopped = false))
        assertFalse(canDispatchLinuxPrompt(linuxInstalled = false, rootfsReady = false, linuxStopped = false))
        assertFalse(canDispatchLinuxPrompt(linuxInstalled = false, rootfsReady = true, linuxStopped = true))
    }

    @Test fun effortSelectionWiresAcrossAllAgentProtocolsAndHub() {
        val acpOut = ArrayList<String>()
        val acp = dev.omalauncher.voice.AcpLink(write = { acpOut += it }, serve = "agy acp")
        acp.open(null)
        acp.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        val evs =
            acp.read(
                """{"jsonrpc":"2.0","id":2,"result":{"sessionId":"s-acp","configOptions":[{"id":"thought_level","category":"thought","currentValue":"medium","options":[{"value":"low","name":"Low"},{"value":"medium","name":"Medium"},{"value":"high","name":"High"}]}]}}""",
            )
        val tele = evs.filterIsInstance<LinkEvent.Telemetry>().single()
        assertEquals(listOf("low", "medium", "high"), tele.effortOptions)
        assertTrue(acp.setEffort("high"))
        assertTrue(acpOut.last().contains("session/set_config_option"))
        assertTrue(acpOut.last().contains("thought_level"))
        assertTrue(acpOut.last().contains("\"high\""))

        val codexOut = ArrayList<String>()
        val codex = dev.omalauncher.voice.CodexLink(write = { codexOut += it })
        codex.open(null)
        codex.read("""{"id":1,"result":{}}""")
        codex.read("""{"id":2,"result":{"thread":{"id":"thr-1"}}}""")
        assertTrue(codex.setEffort("max"))
        codex.prompt("hello")
        assertTrue(codexOut.last().contains("turn/start"))
        assertTrue(codexOut.last().contains("\"effort\":\"xhigh\""))

        val claude = dev.omalauncher.voice.ClaudeLink(write = {})
        val cmd = claude.command(resume = "sess-42", effort = "high")
        assertTrue(cmd.contains("--effort"))
        assertTrue(cmd.contains("high"))
        assertTrue(cmd.contains("--resume"))

        val piOut = ArrayList<String>()
        val pi = dev.omalauncher.voice.PiLink(write = { piOut += it })
        pi.open(null)
        assertTrue(pi.setEffort("high"))
        assertTrue(piOut.last().contains("set_thinking_level"))
        assertTrue(piOut.last().contains("\"high\""))
        pi.setEffort("max")
        assertTrue(piOut.last().contains("\"xhigh\""))
        pi.setEffort(null)
        assertTrue(piOut.last().contains("\"medium\""))

        val acpPreOut = ArrayList<String>()
        val acpPre = AcpLink(write = { acpPreOut += it }, serve = "opencode acp")
        assertTrue(acpPre.setEffort("high"))
        val acpXhighOut = ArrayList<String>()
        val acpXhigh = AcpLink(write = { acpXhighOut += it }, serve = "agy acp")
        acpXhigh.open(null)
        acpXhigh.read("""{"jsonrpc":"2.0","id":1,"result":{"agentCapabilities":{}}}""")
        acpXhigh.read(
            """{"jsonrpc":"2.0","id":2,"result":{"sessionId":"s2","configOptions":[{"id":"reasoning_effort","currentValue":"medium","options":[{"value":"low"},{"value":"medium"},{"value":"high"},{"value":"xhigh"}]}]}}""",
        )
        assertTrue(acpXhigh.setEffort("max"))
        assertTrue(acpXhighOut.last().contains("\"xhigh\""))
        assertTrue(acpXhigh.setEffort(null))
        assertTrue(acpXhighOut.last().contains("\"medium\""))

        var claudeClosed = 0
        var claudeSink: ((List<LinkEvent>) -> Unit)? = null
        val claudeHub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("claude", "claude", "Claude", "/root")),
                launcher = { _, _, sink ->
                    claudeSink = sink
                    object : AgentSessionHandle {
                        override fun sendPrompt(text: String) = Unit

                        override fun sendAnswer(
                            id: String,
                            allow: Boolean,
                            always: Boolean,
                            instead: String?,
                        ) = false

                        override fun sendQuestionAnswer(
                            id: String,
                            answer: String?,
                        ) = Unit

                        override fun sendCancel() = Unit

                        override fun sendEffort(effort: String?): Boolean = false

                        override fun close() {
                            claudeClosed++
                        }
                    }
                },
                postMain = { it() },
            )
        claudeHub.sendPrompt("hello", bin = "claude")
        claudeHub.setEffort("max", "claude")
        assertEquals(0, claudeClosed)
        assertTrue(claudeHub.tab("claude")?.pendingEffortReconnect == true)
        claudeSink?.invoke(listOf(LinkEvent.Done()))
        assertEquals(1, claudeClosed)
        assertFalse(claudeHub.tab("claude")?.pendingEffortReconnect == true)

        val sentEfforts = ArrayList<String?>()
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("agy", "agy", "ACP", "/root")),
                launcher = { spec, _, _ ->
                    sentEfforts += spec.effort
                    object : AgentSessionHandle {
                        override fun sendPrompt(text: String) = Unit

                        override fun sendAnswer(
                            id: String,
                            allow: Boolean,
                            always: Boolean,
                            instead: String?,
                        ) = false

                        override fun sendQuestionAnswer(
                            id: String,
                            answer: String?,
                        ) = Unit

                        override fun sendCancel() = Unit

                        override fun sendEffort(effort: String?): Boolean {
                            sentEfforts += effort
                            return true
                        }

                        override fun close() = Unit
                    }
                },
                postMain = { it() },
            )
        hub.setEffort("high", "agy")
        assertEquals("high", hub.tab("agy")?.preferredEffort)
        assertEquals("high", hub.tab("agy")?.effort)
        hub.sendPrompt("test", bin = "agy")
        assertEquals(listOf("high"), sentEfforts.take(1))
        hub.setEffort("low", "agy")
        assertEquals("low", sentEfforts.last())
        assertEquals("low", hub.tab("agy")?.effort)
    }

    @Test fun folderPreviewTransformIsContinuousWithoutClampWall() {
        val density = Density(2f)
        val anchor = Rect(100f, 500f, 196f, 596f)
        val cell = androidx.compose.ui.unit.IntRect(200, 300, 400, 520)
        val openIcon = shortcutIconRectInCell(cell, density, bareIcons = true)
        for (idx in 0 until 4) {
            val slot = folderPreviewSlotRect(anchor, idx, 4)
            val atStart = folderPreviewItemTransform(slot, openIcon, cell, progress = 0f)
            val atMid = folderPreviewItemTransform(slot, openIcon, cell, progress = 0.5f)
            val atEnd = folderPreviewItemTransform(slot, openIcon, cell, progress = 1f)
            assertTrue(atMid.scale in atStart.scale..atEnd.scale)
            assertEquals(1f, atEnd.scale, 1e-4f)
            assertEquals(0f, atEnd.translationX, 1e-3f)
            assertEquals(0f, atEnd.translationY, 1e-3f)
        }
    }

    @Test fun dockFolderJsonSupportsAppRemovalAndReordering() {
        val raw =
            """
            {
              "folders": [
                {
                  "name": "Work",
                  "apps": [
                    {"key": "a/.A", "label": "Alpha"},
                    {"key": "b/.B", "label": "Beta"},
                    {"key": "c/.C", "label": "Gamma"}
                  ]
                }
              ]
            }
            """.trimIndent()
        val reordered = reorderDockFolderAppJson(raw, folderIndex = 0, fromIndex = 0, toIndex = 2)
        assertNotNull(reordered)
        val parsedReordered = parseDockFolders(reordered!!)
        assertEquals(listOf("Beta", "Gamma", "Alpha"), parsedReordered.single().apps.map { it.label })

        val removed = removeDockFolderAppJson(reordered, folderIndex = 0, appIndex = 1)
        assertNotNull(removed)
        val parsedRemoved = parseDockFolders(removed!!)
        assertEquals(listOf("Beta", "Alpha"), parsedRemoved.single().apps.map { it.label })

        val keysBefore = parsedReordered.single().toHomeFolder().apps.map { it.key }
        val keysAfter = parsedRemoved.single().toHomeFolder().apps.map { it.key }
        assertEquals(keysBefore[0], keysAfter[0])
        assertEquals(keysBefore[2], keysAfter[1])
    }

    @Test fun addingAnAppToADockFolderAppendsOnceAndKeepsTheRest() {
        val raw = """{"folders":[{"name":"A","apps":[{"key":"a/.A|","label":"Alpha"}]},{"name":"B","apps":[{"key":"b/.B|","label":"Beta"}]}]}"""
        val added = addDockFolderAppJson(raw, 1, "c/.C|5", "Gamma")
        assertNotNull(added)
        val parsed = parseDockFolders(added!!)
        assertEquals(listOf("Alpha"), parsed[0].apps.map { it.label })
        assertEquals(listOf("Beta", "Gamma"), parsed[1].apps.map { it.label })
        assertEquals("B", parsed[1].name)
        assertNull(addDockFolderAppJson(added, 1, "c/.C|5", "Gamma"))
        assertNull(addDockFolderAppJson(raw, 2, "c/.C|5", "Gamma"))
        assertNull(addDockFolderAppJson("", 0, "c/.C|5", "Gamma"))
    }

    @Test fun goose3DWorkScenesAndThanosCausalDustSnapTimeline() {
        assertEquals(Goose3DWorkScene.CodeLaptop, resolveGoose3DWorkScene(GooseState.Edit, MascotActivityKind.Coding))
        assertEquals(Goose3DWorkScene.Calendar, resolveGoose3DWorkScene(GooseState.Read, MascotActivityKind.Calendar))
        assertEquals(Goose3DWorkScene.SearchLens, resolveGoose3DWorkScene(GooseState.Search, MascotActivityKind.ReadingCode))
        assertEquals(Goose3DWorkScene.WebGlobe, resolveGoose3DWorkScene(GooseState.SearchWeb, MascotActivityKind.WebSearch))
        assertEquals(Goose3DWorkScene.BuildFlask, resolveGoose3DWorkScene(GooseState.Run, MascotActivityKind.Testing))
        assertEquals(Goose3DWorkScene.PlanBoard, resolveGoose3DWorkScene(GooseState.Plan, MascotActivityKind.Planning))
        assertEquals(Goose3DWorkScene.WidgetGear, resolveGoose3DWorkScene(GooseState.Edit, MascotActivityKind.Widget))
        assertEquals(Goose3DWorkScene.SubtaskMiniGoose, resolveGoose3DWorkScene(GooseState.Subtask, MascotActivityKind.Subagent))
        assertEquals(Goose3DWorkScene.DeleteShred, resolveGoose3DWorkScene(GooseState.Delete, MascotActivityKind.Coding))
        assertEquals(Goose3DWorkScene.ThinkOrbit, resolveGoose3DWorkScene(GooseState.Thinking, MascotActivityKind.Thinking))
        assertEquals(Goose3DWorkScene.VoiceEq, resolveGoose3DWorkScene(GooseState.Speaking, MascotActivityKind.Speaking))
        assertEquals(Goose3DWorkScene.ChatBubble, resolveGoose3DWorkScene(GooseState.Read, MascotActivityKind.Messages))
        assertEquals(Goose3DWorkScene.ChatBubble, resolveGoose3DWorkScene(GooseState.Text, MascotActivityKind.Writing))
        assertEquals(Goose3DWorkScene.AskQuestion, resolveGoose3DWorkScene(GooseState.Ask, MascotActivityKind.Approval))
        assertEquals(Goose3DWorkScene.DoneConfetti, resolveGoose3DWorkScene(GooseState.Done, MascotActivityKind.Done))
        assertEquals(Goose3DWorkScene.ErrorSmoke, resolveGoose3DWorkScene(GooseState.Failed, MascotActivityKind.Failed))
        assertEquals(Goose3DWorkScene.SleepZzz, resolveGoose3DWorkScene(GooseState.Off, null))

        val plan = buildThanosAssemblyPlan(GooseKingFrames.render(GooseState.Edit, timeSec = 0.2f))
        assertTrue(plan.size > 40)
        assertTrue(plan.all { !it.isLanded(0.75f) })
        assertTrue(plan.any { it.isInFlight(1.45f) })
        assertTrue(plan.all { it.isLanded(2.55f) })

        val bag = GooseEasterEggBag()
        bag.markPlayed(GooseEasterEgg.FootKnock)
        assertNotEquals(GooseEasterEgg.FootKnock, bag.next())
    }

    @Test fun acpReprimesResumedSessionWhenPromptDigestChanges() {
        assertTrue(dev.omalauncher.voice.VOICE_PROMPT.contains("Markdown"))
        val d1 = dev.omalauncher.voice.promptDigest("rules-v1")
        val d2 = dev.omalauncher.voice.promptDigest("rules-v2")
        assertEquals(d1, dev.omalauncher.voice.promptDigest("rules-v1"))
        assertNotEquals(d1, d2)

        val out = ArrayList<String>()
        val acp = AcpLink(write = { out += it }, serve = "agy acp", voicePrompt = "NEW_RULES_ONLY")
        acp.open("sess-old")
        acp.markPromptUpdated()
        acp.read("""{"jsonrpc":"2.0","id":1,"result":{"agentCapabilities":{"loadSession":true}}}""")
        acp.read("""{"jsonrpc":"2.0","id":2,"result":{}}""")
        acp.prompt("сколько места?")
        val firstPrompt = out.last()
        assertTrue(firstPrompt.contains("NEW_RULES_ONLY"))
        assertTrue(firstPrompt.contains("сколько места?"))
        acp.read("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"end_turn"}}""")
        acp.prompt("а ещё?")
        val secondPrompt = out.last()
        assertFalse(secondPrompt.contains("NEW_RULES_ONLY"))
        assertTrue(secondPrompt.contains("а ещё?"))

        val seenChanged = ArrayList<Boolean>()
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("agy", "agy", "ACP", "/root")),
                launcher = { spec, _, _ ->
                    seenChanged += spec.promptChanged
                    object : AgentSessionHandle {
                        override fun sendPrompt(text: String) = Unit

                        override fun sendAnswer(
                            id: String,
                            allow: Boolean,
                            always: Boolean,
                            instead: String?,
                        ) = false

                        override fun sendQuestionAnswer(
                            id: String,
                            answer: String?,
                        ) = Unit

                        override fun sendCancel() = Unit

                        override fun close() = Unit
                    }
                },
                postMain = { it() },
                promptHashProvider = { d2 },
            )
        val tab = hub.tab("agy")!!
        tab.sessionId = "sess-old"
        tab.promptHash = d1
        hub.sendPrompt("test", bin = "agy")
        assertEquals(listOf(true), seenChanged)
        assertEquals(d2, tab.promptHash)
    }

    @Test fun goosePetrPersonaToolDetailsAndInlineMarkdownImages() {
        assertTrue(dev.omalauncher.voice.VOICE_PROMPT.contains("Гусь Пётр"))
        val renamed = dev.omalauncher.voice.composeVoicePrompt(dev.omalauncher.voice.VOICE_PROMPT, null, mascotName = "Супер Гусь")
        assertTrue(renamed.contains("Супер Гусь"))

        val out = ArrayList<String>()
        val acp = AcpLink(write = { out += it }, serve = "agy acp")
        val callEvents =
            acp.read(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"tool_call","toolCallId":"tc-9","title":"Run df","kind":"execute","rawInput":{"command":"df -h /data"}}}}""",
            )
        val step = callEvents.filterIsInstance<dev.omalauncher.voice.LinkEvent.Step>().single()
        assertEquals("tc-9", step.callId)
        assertEquals("df -h /data", step.detail)
        assertTrue(step.inputJson?.contains("df -h /data") == true)

        val updateEvents =
            acp.read(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"tool_call_update","toolCallId":"tc-9","status":"completed","rawOutput":"14G free","locations":[{"path":"/root/out.png"}]}}}""",
            )
        val upd = updateEvents.filterIsInstance<dev.omalauncher.voice.LinkEvent.StepUpdate>().single()
        assertEquals("tc-9", upd.callId)
        assertEquals("14G free", upd.output)
        assertTrue(upd.done)
        assertTrue(upd.images.isEmpty())

        val parsed =
            parseDeckMarkdownSegments(
                "Вот график:\n![Котик](https://example.com/cat.png)\n```md\n![code](https://ignored.test/x.png)\n```\n![Превью](/root/p.png)\nГотово!",
            )
        assertEquals(5, parsed.size)
        assertEquals(DeckContentSegment.Markdown("Вот график:"), parsed[0])
        assertEquals(DeckContentSegment.Image("https://example.com/cat.png", "Котик"), parsed[1])
        assertTrue((parsed[2] as DeckContentSegment.Markdown).text.contains("![code](https://ignored.test/x.png)"))
        assertEquals(DeckContentSegment.Image("/root/p.png", "Превью"), parsed[3])
        assertEquals(DeckContentSegment.Markdown("Готово!"), parsed[4])

        val detailLines = formatToolInputLines("""{"command":"ls -la /sdcard","cwd":"/root"}""")
        assertTrue(detailLines.any { it.second.contains("ls -la /sdcard") })
        assertEquals("ls -la /sdcard", firstToolInputPreview("""{"cwd":"/root","command":"ls -la /sdcard"}"""))
        assertEquals("plain line", firstToolInputPreview("plain line\nsecond line"))

        assertEquals(Goose3DWorkScene.DoneConfetti, resolveGoose3DWorkScene(GooseState.Done, MascotActivityKind.Done, timeSec = 0.5f))
        assertEquals(Goose3DWorkScene.Idle, resolveGoose3DWorkScene(GooseState.Done, MascotActivityKind.Done, timeSec = 3.2f))
        assertEquals(Goose3DWorkScene.Idle, resolveGoose3DWorkScene(GooseState.Failed, MascotActivityKind.Failed, timeSec = 3.0f))

        assertEquals("2.4с", formatWorkDuration(2_400L, "с", "м"))
        assertEquals("14с", formatWorkDuration(14_200L, "с", "м"))
        assertEquals("1м 15с", formatWorkDuration(75_000L, "с", "м"))
    }

    @Test
    fun turnHeaderModeUnifiesProgressStepsAndDoneWithoutConflicts() {
        assertEquals(
            DeckTurnHeaderMode.Thinking,
            resolveTurnHeaderMode(toolsCount = 0, isRunningTurn = true, hasRunningTools = false, durationMs = null, hasBubbleContent = false),
        )
        assertEquals(
            DeckTurnHeaderMode.WorkingTools(3, activeLabel = "read App.kt"),
            resolveTurnHeaderMode(
                toolsCount = 3,
                isRunningTurn = true,
                hasRunningTools = true,
                durationMs = null,
                hasBubbleContent = false,
                activeToolLabel = "read App.kt",
            ),
        )
        assertEquals(
            DeckTurnHeaderMode.None,
            resolveTurnHeaderMode(toolsCount = 0, isRunningTurn = false, hasRunningTools = false, durationMs = 2_400L, hasBubbleContent = true),
        )
        assertEquals(
            DeckTurnHeaderMode.Done(durationMs = 38_000L, toolsCount = 4),
            resolveTurnHeaderMode(toolsCount = 4, isRunningTurn = false, hasRunningTools = false, durationMs = 38_000L, hasBubbleContent = true),
        )
        assertEquals(
            DeckTurnHeaderMode.None,
            resolveTurnHeaderMode(toolsCount = 0, isRunningTurn = false, hasRunningTools = false, durationMs = null, hasBubbleContent = true),
        )
        assertEquals(0 to 0, selectVisibleChronologyRange(totalCount = 6, showAll = false))
        assertEquals(37 to 37, selectVisibleChronologyRange(totalCount = 45, showAll = false))
        assertEquals(0 to 0, selectVisibleChronologyRange(totalCount = 45, showAll = true))
        assertEquals(222f, computeImeViewportDeltaPx(1252, 1030), 0.01f)
        assertEquals(-222f, computeImeViewportDeltaPx(1030, 1252), 0.01f)
        assertEquals(0f, computeImeViewportDeltaPx(0, 1252), 0.01f)
    }

    @Test
    fun imeOverlapGeometryTracksOpenMidEndReversalAndReadingHistory() {
        assertEquals(0, computeDeckImeOverlapPx(baseHeightPx = 1200, visualHeightPx = 1200))
        assertEquals(320, computeDeckImeOverlapPx(baseHeightPx = 1200, visualHeightPx = 880))
        assertEquals(0, computeDeckImeOverlapPx(baseHeightPx = 800, visualHeightPx = 900))

        assertEquals(180f, computeImeOverlapScrollDeltaPx(0, 180, followingBottom = true, canScrollForward = true), 0.01f)
        assertEquals(140f, computeImeOverlapScrollDeltaPx(180, 320, followingBottom = true, canScrollForward = true), 0.01f)
        assertEquals(-120f, computeImeOverlapScrollDeltaPx(320, 200, followingBottom = true, canScrollForward = true), 0.01f)
        assertEquals(0f, computeImeOverlapScrollDeltaPx(200, 0, followingBottom = true, canScrollForward = false), 0.01f)
        assertEquals(150f, computeImeOverlapScrollDeltaPx(200, 350, followingBottom = true, canScrollForward = false), 0.01f)

        assertEquals(0f, computeImeOverlapScrollDeltaPx(0, 320, followingBottom = false, canScrollForward = true), 0.01f)
        assertEquals(0f, computeImeOverlapScrollDeltaPx(320, 0, followingBottom = false, canScrollForward = true), 0.01f)

        assertEquals(0f, computeNextImeVisualShiftPx(currentShiftPx = 0f, overlapPx = 0f, followingBottom = true), 0.01f)
        assertEquals(320f, computeNextImeVisualShiftPx(currentShiftPx = 0f, overlapPx = 320f, followingBottom = true), 0.01f)
        assertEquals(200f, computeNextImeVisualShiftPx(currentShiftPx = 320f, overlapPx = 200f, followingBottom = true), 0.01f)
        assertEquals(0f, computeNextImeVisualShiftPx(currentShiftPx = 0f, overlapPx = 320f, followingBottom = false), 0.01f)
        assertEquals(320f, computeNextImeVisualShiftPx(currentShiftPx = 320f, overlapPx = 320f, followingBottom = false), 0.01f)
        assertEquals(180f, computeNextImeVisualShiftPx(currentShiftPx = 320f, overlapPx = 180f, followingBottom = false), 0.01f)
    }

    @Test
    fun imageCarouselGroupingAndGalleryHelpersWork() {
        val fileImgs =
            listOf(
                DeckImageItem("file:///root/look/a.png", "a.png"),
                DeckImageItem("file:///root/look/b.png", "Кроссовки"),
                DeckImageItem("file:///root/look/a.png", "a.png"),
            )
        val segs =
            parseDeckMarkdownSegments(
                "### Вариант 1\n![Куртка](/root/look/a.png)\nТекст посередине и [ссылка](https://img.test/ref.jpg)\n![Образ 2](/root/dir1/same.jpg)\nПодпись 2\n![Образ 3](/root/dir2/same.jpg)\n![Образ 4](https://img.test/d.png)",
            )
        val blocks = groupDeckRenderBlocks(fileImgs, segs)
        assertEquals(2, blocks.size)
        val markdown = (blocks[0] as DeckRenderBlock.Markdown).text
        assertTrue(markdown.contains("### Вариант 1"))
        assertTrue(markdown.contains("Текст посередине и [ссылка](https://img.test/ref.jpg)"))
        assertTrue(markdown.contains("Подпись 2"))
        val imgs = (blocks[1] as DeckRenderBlock.Images).items
        assertEquals(
            listOf(
                "file:///root/look/a.png",
                "file:///root/look/b.png",
                "/root/dir1/same.jpg",
                "/root/dir2/same.jpg",
                "https://img.test/d.png",
            ),
            imgs.map { it.source },
        )
        assertEquals("Куртка", imgs[0].alt)
        assertEquals("Кроссовки", imgs[1].alt)
        assertEquals("Образ 2", imgs[2].alt)
        assertEquals("Образ 3", imgs[3].alt)

        val single = groupDeckRenderBlocks(emptyList(), parseDeckMarkdownSegments("Итог\n![Только одно](/root/one.jpg)"))
        assertEquals(2, single.size)
        assertEquals(1, (single[1] as DeckRenderBlock.Images).items.size)

        val plainText = groupDeckRenderBlocks(emptyList(), parseDeckMarkdownSegments("Просто [файл](https://example.com/photo.jpg)"))
        assertEquals(1, plainText.size)
        assertTrue(plainText[0] is DeckRenderBlock.Markdown)

        assertEquals(0, clampGalleryIndex(-2, 4))
        assertEquals(3, clampGalleryIndex(9, 4))
        assertEquals(0, clampGalleryIndex(2, 0))
        assertTrue(canLightboxSwipePage(1f))
        assertTrue(canLightboxSwipePage(1.04f))
        assertFalse(canLightboxSwipePage(1.25f))
    }

    @Test
    fun workflowStepperProgressAndDefaultExpandBehaveCleanly() {
        val activeSteps =
            listOf(
                dev.omalauncher.voice.PlanStep("1", "Capture", dev.omalauncher.voice.PlanStepStatus.Completed),
                dev.omalauncher.voice.PlanStep("2", "Render", dev.omalauncher.voice.PlanStepStatus.InProgress),
                dev.omalauncher.voice.PlanStep("3", "Share", dev.omalauncher.voice.PlanStepStatus.Pending),
            )
        assertEquals(1 to 3, summarizePlanProgress(activeSteps))
        assertTrue(defaultPlanExpanded(running = true, steps = activeSteps))

        val doneSteps = activeSteps.map { it.copy(status = dev.omalauncher.voice.PlanStepStatus.Completed) }
        assertEquals(3 to 3, summarizePlanProgress(doneSteps))
        assertFalse(defaultPlanExpanded(running = false, steps = doneSteps))

        val skippedDone =
            listOf(
                dev.omalauncher.voice.PlanStep("1", "Capture", dev.omalauncher.voice.PlanStepStatus.Completed),
                dev.omalauncher.voice.PlanStep("2", "Optional", dev.omalauncher.voice.PlanStepStatus.Skipped),
            )
        assertEquals(2 to 2, summarizePlanProgress(skippedDone))
        assertFalse(defaultPlanExpanded(running = false, steps = skippedDone))

        assertTrue(resolvePromptCanSend("", attachmentCount = 1, listening = false, enterHint = "Send"))
        assertFalse(resolvePromptCanSend("", attachmentCount = 0, listening = false, enterHint = "Send"))
        assertFalse(resolvePromptCanSend("hello", attachmentCount = 1, listening = true, enterHint = "Send"))
    }

    @Test
    fun classifiesDeckLinksIntoWebAndLocalTargets() {
        assertEquals(DeckLinkTarget.Local("/sdcard/DCIM/a.jpg", null), classifyDeckLink("/sdcard/DCIM/a.jpg"))
        assertEquals(DeckLinkTarget.Local("/root/x/USER_PROMPT.md", 12), classifyDeckLink("/root/x/USER_PROMPT.md:12"))
        assertEquals(DeckLinkTarget.Local("/root/x/main.kt", 40), classifyDeckLink("/root/x/main.kt:40:7"))
        assertEquals(DeckLinkTarget.Local("/root/a b.png", null), classifyDeckLink("file:///root/a%20b.png"))
        assertEquals(DeckLinkTarget.Local("~/notes.md", 5), classifyDeckLink("~/notes.md#L5"))
        assertEquals(DeckLinkTarget.Local("/root/notes.md", null), classifyDeckLink(" </root/notes.md> "))
        assertEquals(DeckLinkTarget.Web("https://ya.ru/q?a=1"), classifyDeckLink("https://ya.ru/q?a=1"))
        assertEquals(DeckLinkTarget.Web("mailto:a@b.c"), classifyDeckLink("mailto:a@b.c"))
        assertEquals(DeckLinkTarget.Other("#section"), classifyDeckLink("#section"))
    }

    @Test
    fun dockSlotsLineUpWithGridColumns() {
        assertEquals(listOf(114, 327, 540, 753, 966), dockSlotCentersPx(widthPx = 1080, edgePx = 16, gapPx = 16, slots = 5))
    }

    @Test
    fun cleanConversationDoesNotDispatchScrollInsideMeasureCallback() {
        val candidates =
            listOf(
                java.io.File("src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt"),
                java.io.File("app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt"),
            )
        val source = candidates.first { it.isFile }.readText()
        assertFalse(
            "scroll mutation must never be called inside onSizeChanged (causes performMeasureAndLayout crash)",
            Regex("""\.onSizeChanged\s*\{[^}]*(?:dispatchRawDelta|scrollBy)""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(source),
        )
        assertEquals(0f, computeImeViewportDeltaPx(1030, 1252, canScrollForward = false), 0.01f)
        assertEquals(-222f, computeImeViewportDeltaPx(1030, 1252, canScrollForward = true), 0.01f)
        assertEquals(222f, computeImeViewportDeltaPx(1252, 1030, canScrollForward = false), 0.01f)
    }

    @Test
    fun readyHelpIndicatorPreservesActiveConversationQueueAndEmptyChatSuggestions() {
        val dir = kotlin.io.path.createTempDirectory("deck-ready-help").toFile()
        try {
            val store = dev.omalauncher.assistant.AssistantTaskStore(dir)
            val index = dev.omalauncher.assistant.SourceIndexStore(dir)
            val artifacts = dev.omalauncher.assistant.TaskArtifactStore(dir)
            val reader = dev.omalauncher.assistant.TaskSourceReader(index, { emptyList() }, { _, _ -> Result.success("") })
            val discovery = dev.omalauncher.assistant.TaskDiscovery { dev.omalauncher.assistant.DiscoveryModelResponse("{\"proposals\":[]}") }
            val runner = dev.omalauncher.assistant.TaskRunner(artifacts, { _, _, _, _ -> dev.omalauncher.assistant.TaskTransportResult("") })
            val coordinator = dev.omalauncher.assistant.TaskCoordinator(store, index, artifacts, reader, discovery, runner, sandboxBaseDir = dir, clock = { 1000L })

            val hub =
                dev.omalauncher.voice.AgentHub(
                    initialSpecs =
                        listOf(
                            dev.omalauncher.voice.AgentTabSpec("agy", "agy", "ACP", "/root"),
                            dev.omalauncher.voice.AgentTabSpec("claude", "claude", "STREAM", "/root"),
                        ),
                    launcher = { _, _, _ ->
                        object : dev.omalauncher.voice.AgentSessionHandle {
                            override fun sendPrompt(text: String) = Unit
                            override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = true
                            override fun sendQuestionAnswer(id: String, answer: String?) = Unit
                            override fun sendCancel() = Unit
                            override fun close() = Unit
                        }
                    },
                )
            hub.sendPrompt("First prompt", speakReplies = false, bin = "agy")
            hub.sendPrompt("Queued prompt", speakReplies = false, bin = "agy")
            assertEquals("agy", hub.activeBin)
            assertEquals(1, hub.tab("agy")?.queue?.size)

            val task = coordinator.createManualTask("Ready draft", "Draft summary")!!
            val written =
                artifacts.writeArtifact(task.taskId, "r1", "draft.md", dev.omalauncher.assistant.ArtifactKind.MARKDOWN, "# Draft", nowMs = 1000L) as
                    dev.omalauncher.assistant.ArtifactWriteResult.Written
            store.updateState { s ->
                val done =
                    task.copy(
                        status = dev.omalauncher.assistant.TaskStatus.Completed,
                        result =
                            dev.omalauncher.assistant.TaskResult(
                                resultRevision = 1L,
                                summary = "Draft ready",
                                artifacts = listOf(written.ref),
                                completionEvidence =
                                    dev.omalauncher.assistant.CompletionEvidence(
                                        dev.omalauncher.assistant.CompletionEvidenceKind.ARTIFACT_VERIFIED,
                                        "ok",
                                        written.ref.artifactId,
                                        1000L,
                                    ),
                                producedAtMs = 1000L,
                            ),
                    )
                s.copy(tasks = s.tasks + (done.taskId to done))
            }
            val summary = coordinator.readyHelpSummary()
            assertTrue(summary.visible)
            assertEquals(1, summary.readyCount)

            val opened = coordinator.handleCardAction(dev.omalauncher.assistant.TaskCardAction.OpenResult(task.taskId, task.revision))
            assertTrue(opened is dev.omalauncher.assistant.CardActionOutcome.ResultOpened)
            assertEquals("agy", hub.activeBin)
            assertEquals(1, hub.tab("agy")?.queue?.size)
            assertTrue(hub.tab("agy")?.busy == true)

            val deckSource = java.io.File("src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt").readText()
            assertTrue("QUICK_PROMPTS must stay intact", "private val QUICK_PROMPTS =" in deckSource)
            assertTrue("CleanEmptyStage must stay intact", "private fun CleanEmptyStage(" in deckSource)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun taskRowsUseTheFullVoiceGoalAndNeverPassOffAPartialResultAsSuccess() {
        val goal = "Check the opening hours of both branches on the day before the holiday"
        val task = AssistantTask(
            taskId = "a", origin = TaskLifecycleOrigin.EXPLICIT_REQUEST, basisHash = "ab", sourceRefs = emptyList(),
            title = goal.take(64), goal = goal, status = TaskStatus.Waiting, nextStep = goal, createdAtMs = 1, updatedAtMs = 2,
            criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, goal),
        )
        assertEquals(goal, task.deckTitle)
        assertEquals("Hours", task.copy(title = "Hours").deckTitle)
        assertEquals("Checking", task.deckPreview("Active", "Checking", "Tomorrow"))
        assertEquals("Tomorrow", task.deckPreview("Active", null, "Tomorrow"))
        val result = TaskResult(1L, "Open", producedAtMs = 2)
        val blocked = task.copy(status = TaskStatus.Blocked, result = result, blockDetail = "Not confirmed")
        assertEquals("Not confirmed", blocked.deckPreview("Blocked", "Checking", null))
        assertEquals("Which branch?", blocked.copy(status = TaskStatus.NeedsInput, questionForUser = "Which branch?")
            .deckPreview("Decision", null, null))
        val complete = task.copy(status = TaskStatus.Completed, result = result)
        assertEquals("Open", complete.deckPreview("Completed", null, null))
        val partial = complete.copy(result = result.copy(summary = "Submitted", partial = true))
        assertEquals(dev.omalauncher.R.string.petr_call_partial, partial.statusLabel(false))
        assertEquals("Submitted", partial.deckPreview("Partial", null, null))
    }

    @Test
    fun deckCountsDecisionsAndUnreadResultsBeforeOtherVisibleTasks() {
        val idle = DeckTasks(dev.omalauncher.assistant.ReadyHelpSummary(0, 0, 2, null), 8, false)
        assertEquals(8, idle.count)
        assertFalse(idle.attention)
        val running = idle.copy(running = 2)
        assertTrue(running.attention)
        assertEquals(2, running.count)
        assertTrue(idle.copy(needsBackground = true).attention)
        val ready = idle.copy(ready = idle.ready.copy(readyCount = 1, decisionCount = 2))
        assertEquals(3, ready.count)
        assertEquals(3, ready.copy(running = 2).count)
        assertTrue(ready.attention)
    }

    @Test
    fun perchedGooseHeaderGeometryLeavesCutoutClearanceAndMaximizesFeed() {
        assertTrue(DECK_CARD_TOP_OVERHANG.value > 0f)
        assertTrue(DECK_CARD_TOP_OVERHANG < DECK_GOOSE_REST_SIZE)
        assertTrue(DECK_GOOSE_REST_SIZE.value >= 80f)
        assertTrue(DECK_GOOSE_SHRUNK_SIZE < DECK_GOOSE_REST_SIZE)
        assertTrue(computeDeckHeaderCutoutDp(scrolledUnder = false) > DECK_GOOSE_REST_SIZE.value)
        assertTrue(computeDeckHeaderCutoutDp(scrolledUnder = true) > DECK_GOOSE_SHRUNK_SIZE.value)
        assertTrue(computeDeckHeaderCutoutDp(scrolledUnder = true) < computeDeckHeaderCutoutDp(scrolledUnder = false))
        val gooseInsideCard = DECK_GOOSE_REST_SIZE.value - DECK_CARD_TOP_OVERHANG.value
        assertTrue(DECK_FEED_TOP_PADDING.value > gooseInsideCard)
        assertEquals(120f, DECK_TOP_FADE_HEIGHT.value)
        assertEquals(80f, HOME_FEED_TOP.value)
        assertTrue(DECK_TOP_FADE_HEIGHT > DECK_FEED_TOP_PADDING)
        assertTrue(DECK_HEADER_HEIGHT.value > computeDeckHeaderCutoutDp(scrolledUnder = false))
        val homeHeader = HOME_FEED_TOP + HOME_CARD_TOP
        assertEquals(DECK_HEADER_HEIGHT - DECK_GOOSE_REST_SIZE, homeHeader - HOME_GOOSE_SIZE)
        assertTrue(homeHeader < DECK_HEADER_HEIGHT)
    }

    @Test
    fun animatedDpPaddingValuesAreNeverDrivenByUnclampedBouncySprings() {
        val uiDir =
            listOf(
                java.io.File("src/main/kotlin/dev/omalauncher/ui"),
                java.io.File("app/src/main/kotlin/dev/omalauncher/ui"),
            ).first { it.isDirectory }
        val bouncyDpDecl =
            Regex(
                """val\s+(\w+)\s+by\s+animateDpAsState\([\s\S]*?dampingRatio\s*=\s*0\.[0-9]+f[\s\S]*?\)""",
            )
        val violations = ArrayList<String>()
        uiDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            for (match in bouncyDpDecl.findAll(text)) {
                val varName = match.groupValues[1]
                val unclampedPad = Regex("""\.padding\([^)]*\b${Regex.escape(varName)}\b(?!\.coerceAtLeast)""")
                if (unclampedPad.containsMatchIn(text)) {
                    violations += "${file.name}:$varName"
                }
            }
        }
        assertTrue("Bouncy animateDpAsState passed unclamped into Modifier.padding(): $violations", violations.isEmpty())
    }
}
