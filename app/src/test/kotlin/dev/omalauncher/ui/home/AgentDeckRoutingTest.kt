package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.ReasoningPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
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

    @Test fun resolveComposerOrbModeReplacesVoiceWithStopWhileDeckBusy() {
        assertEquals(ComposerOrbMode.Voice, resolveComposerOrbMode(hasSend = false, listening = false, deckBusy = false))
        assertEquals(ComposerOrbMode.Stop, resolveComposerOrbMode(hasSend = false, listening = false, deckBusy = true))
        assertEquals(ComposerOrbMode.Send, resolveComposerOrbMode(hasSend = true, listening = false, deckBusy = true))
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

    @Test fun folderItemRevealStaggersOpeningAndReversesClosing() {
        assertEquals(0f, folderItemReveal(0f, index = 0, total = 6, closing = false), 1e-4f)
        assertEquals(1f, folderItemReveal(1f, index = 5, total = 6, closing = false), 1e-4f)
        assertEquals(0.5f, folderItemReveal(0.5f, index = 0, total = 1, closing = false), 1e-4f)
        val openFirst = folderItemReveal(0.35f, index = 0, total = 6, closing = false)
        val openLast = folderItemReveal(0.35f, index = 5, total = 6, closing = false)
        assertTrue("expected earlier item ($openFirst) ahead of later ($openLast) on open", openFirst > openLast)
        val closeFirst = folderItemReveal(0.35f, index = 0, total = 6, closing = true)
        val closeLast = folderItemReveal(0.35f, index = 5, total = 6, closing = true)
        assertTrue("expected last item ($closeLast) ahead of first ($closeFirst) on close", closeLast > closeFirst)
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

    @Test fun folderPreviewSlotRectFitsInsideAnchorAndProgressStaggers() {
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
        assertEquals(0f, folderPreviewProgress(0f, index = 0, closing = false), 1e-4f)
        assertEquals(1f, folderPreviewProgress(1f, index = 3, closing = false), 1e-4f)
        assertTrue(folderPreviewProgress(0.3f, index = 0, closing = false) > folderPreviewProgress(0.3f, index = 3, closing = false))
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

    @Test fun assistantRepliesNeverMergeAcrossToolSteps() {
        val proj = AgentChatProjection(clock = { 1_000L })
        proj.onUserPrompt("Проверь заметки")
        proj.onText("Сверюсь с заметками.")
        proj.onStep(Act(Act.Verb.Read, "phone-setup.md"), "read phone-setup.md", sub = false)
        proj.onText("Готово, ")
        proj.onText("вот итог.")
        val assistants = proj.state.messages.filter { it.role == Role.ASSISTANT }
        assertEquals(2, assistants.size)
        assertEquals("Сверюсь с заметками.", assistants[0].text)
        assertEquals("Готово, вот итог.", assistants[1].text)
        assertEquals(1, assistants[1].parts.filterIsInstance<ToolPart>().size)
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

        val peak = sampleFootKnock(GooseEasterEgg.FootKnock, 0.45f)
        assertTrue(peak.thrustZ > 0.7f)
        assertNotNull(peak.printAgeSec)

        val lookLeft = GooseKingFrames.render(GooseState.Ready, timeSec = 0.2f, gazeX = -1f, gazeY = 0f)
        val lookRight = GooseKingFrames.render(GooseState.Ready, timeSec = 0.2f, gazeX = 1f, gazeY = 0f)
        assertFalse(lookLeft.contentEquals(lookRight))
        for (combo in 1..3) {
            assertEquals(GooseKingFrames.SIZE * GooseKingFrames.SIZE, GooseKingFrames.render(GooseState.Off, 0.5f, pokeElapsedSec = 0.2f, pokeCombo = combo).size)
        }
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

    @Test fun folderBounceStaysUnifiedWithoutIconEdgeOvershoot() {
        for (idx in 0 until 4) {
            assertEquals(1f, folderPreviewTravel(progress = 1.06f, index = idx, closing = false), 0.0001f)
            assertTrue(folderPreviewTravel(progress = 0.5f, index = idx, closing = false) in 0f..1f)
        }
        assertEquals(1f, folderContainerBounceScale(0.5f), 0.0001f)
        assertEquals(1f, folderContainerBounceScale(1.0f), 0.0001f)
        assertTrue(folderContainerBounceScale(1.06f) > 1.03f)
        assertTrue(folderContainerBounceScale(1.06f) < 1.12f)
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

        val flying = sampleThanosSnap(0.25f)
        assertTrue(flying.flyEase in 0.1f..0.95f)
        assertFalse(flying.snapped)

        val pinching = sampleThanosSnap(0.66f)
        assertTrue(pinching.pinch > 0.5f)
        assertFalse(pinching.snapped)

        val snapped = sampleThanosSnap(0.78f)
        assertTrue(snapped.snapped)
        assertTrue(snapped.snapWhip > 0f)
        assertTrue(snapped.flashAlpha > 0f)

        val dissolving = sampleThanosSnap(1.40f)
        assertTrue(dissolving.dustWave > 0.45f)
        assertFalse(dissolving.done)

        val finished = sampleThanosSnap(2.70f)
        assertTrue(finished.done)

        val plan = buildThanosAssemblyPlan(GooseKingFrames.render(GooseState.Edit, timeSec = 0.2f))
        assertTrue(plan.size > 40)
        assertTrue(plan.all { !it.isLanded(0.75f) })
        assertTrue(plan.any { it.isInFlight(1.45f) })
        assertTrue(plan.all { it.isLanded(2.55f) })

        val bag = GooseEasterEggBag()
        bag.markPlayed(GooseEasterEgg.FootKnock)
        assertNotEquals(GooseEasterEgg.FootKnock, bag.next())
    }
}
