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

    @Test fun dockFolderHostSwitchesFoldersSmoothlyWithoutDroppingActive() {
        val host = DockFolderHost()
        val f1 = DockFolder(0, "dock:0", "Work", listOf(DockApp("a/.A", "A")))
        val f2 = DockFolder(1, "dock:1", "Media", listOf(DockApp("b/.B", "B")))
        val r1 = Rect(0f, 100f, 50f, 150f)
        val r2 = Rect(60f, 100f, 110f, 150f)

        host.open(f1, r1)
        host.markOpened(checkNotNull(host.active))
        assertEquals(setOf("dock:0"), host.hiddenFolderKeys())

        host.switchTo(f2, r2)
        assertEquals("dock:1", host.active?.folder?.key)
        assertEquals(FolderPhase.Opening, host.active?.phase)
        assertTrue(host.active?.handover == true)
        assertEquals("dock:0", host.exiting?.folder?.key)
        assertEquals(FolderPhase.Closing, host.exiting?.phase)
        assertEquals(setOf("dock:0", "dock:1"), host.hiddenFolderKeys())

        host.markClosed(checkNotNull(host.exiting))
        assertNull(host.exiting)
        assertEquals("dock:1", host.active?.folder?.key)
        assertEquals(setOf("dock:1"), host.hiddenFolderKeys())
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
        assertEquals(listOf("/root/out.png"), upd.images)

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
            DeckTurnHeaderMode.WorkingTools(3),
            resolveTurnHeaderMode(toolsCount = 3, isRunningTurn = true, hasRunningTools = true, durationMs = null, hasBubbleContent = false),
        )
        assertEquals(
            DeckTurnHeaderMode.Done(durationMs = 2_400L, toolsCount = 0),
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
        assertEquals(222f, computeImeViewportDeltaPx(1252, 1030), 0.01f)
        assertEquals(-222f, computeImeViewportDeltaPx(1030, 1252), 0.01f)
        assertEquals(0f, computeImeViewportDeltaPx(0, 1252), 0.01f)
    }

    @Test
    fun imageCarouselGroupingAndGalleryHelpersWork() {
        val fileImgs =
            listOf(
                DeckImageItem("file:///a.png", "A"),
                DeckImageItem("file:///b.png", "B"),
                DeckImageItem("file:///a.png", "Dup"),
            )
        val segs =
            parseDeckMarkdownSegments(
                "![C](https://img.test/c.png)\nТекст посередине\n![D](/root/d.png)\n![E](/root/e.png)",
            )
        val blocks = groupDeckRenderBlocks(fileImgs, segs)
        assertEquals(3, blocks.size)
        val firstImgs = (blocks[0] as DeckRenderBlock.Images).items
        assertEquals(listOf("file:///a.png", "file:///b.png", "https://img.test/c.png"), firstImgs.map { it.source })
        assertEquals(DeckRenderBlock.Markdown("Текст посередине"), blocks[1])
        val secondImgs = (blocks[2] as DeckRenderBlock.Images).items
        assertEquals(listOf("/root/d.png", "/root/e.png"), secondImgs.map { it.source })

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
}
