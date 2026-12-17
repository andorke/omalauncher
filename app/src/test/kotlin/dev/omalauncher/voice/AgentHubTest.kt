package dev.omalauncher.voice

import dev.omalauncher.linux.ProxyReadiness
import dev.omalauncher.ui.home.GooseState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentHubTest {
    private class FakeSession(
        val bin: String,
    ) : AgentSessionHandle {
        val models = mutableListOf<Pair<String, Long>>()
        override fun sendModel(configId: String, value: String, request: Long): Boolean {
            models += value to request
            return true
        }

        val prompts = mutableListOf<String>()
        val answers = mutableListOf<Triple<String, Boolean, Boolean>>()
        val questionAnswers = mutableListOf<Pair<String, String?>>()
        var cancelled = 0
        var closed = false
        lateinit var emit: (List<LinkEvent>) -> Unit

        override fun sendPrompt(text: String) {
            prompts += text
        }

        override fun sendAnswer(
            id: String,
            allow: Boolean,
            always: Boolean,
            instead: String?,
        ): Boolean {
            answers += Triple(id, allow, always)
            return true
        }

        override fun sendQuestionAnswer(
            id: String,
            answer: String?,
        ) {
            questionAnswers += id to answer
        }

        override fun sendCancel() {
            cancelled++
        }

        val steered = mutableListOf<String>()
        var steerAccepts = false

        override fun sendSteer(text: String): Boolean {
            if (steerAccepts) steered += text
            return steerAccepts
        }

        override fun close() {
            closed = true
        }
    }

    @Test fun savedAgentWinsOnStartupAndAfterInstallUntilUserSelectsATab() {
        val installed = dev.omalauncher.linux.AGENTS.filter { it.bin in setOf("agy", "codex", "claude") }
        val hub = AgentHub(initialSpecs = AgentHub.specsFor(installed), launcher = { _, _, _ -> null }, preferredBin = { "claude" })
        assertEquals("claude", hub.activeBin)
        hub.syncInstalled(installed.filter { it.bin != "claude" })
        assertEquals("agy", hub.activeBin)
        hub.syncInstalled(installed)
        assertEquals("claude", hub.activeBin)
        hub.selectTab("codex")
        hub.syncInstalled(installed)
        assertEquals("codex", hub.activeBin)
    }

    @Test fun assistantBindsOnlyToTheVisibleInstalledSessionAfterStartup() {
        val agents = dev.omalauncher.linux.AGENTS.filter { it.bin in setOf("agy", "codex") }
        val hub = AgentHub(initialSpecs = AgentHub.specsFor(emptyList()), launcher = { _, _, _ -> null })
        val cold = VoiceSession.AssistantTarget(hub.activeTab!!)
        assertNull(cold.resolve(hub, emptyList()))
        hub.syncInstalled(agents)
        assertEquals("agy", cold.resolve(hub, agents)?.bin)
        hub.selectTab("codex")
        assertNull(cold.resolve(hub, agents))
        val selected = VoiceSession.AssistantTarget(hub.activeTab!!)
        assertEquals("codex", selected.resolve(hub, agents)?.bin)
        selected.tab.approvals += VoiceSession.Approval("a", Act(Act.Verb.Read, "a"), "a", "", "", "a")
        assertNull(selected.resolve(hub, agents))
        val answering = VoiceSession.AssistantTarget(selected.tab)
        assertEquals("codex", answering.resolve(hub, agents)?.bin)
        selected.tab.approvals.clear()
        assertNull(answering.resolve(hub, agents))
        selected.tab.chat.reset()
        assertNull(selected.resolve(hub, agents))
    }

    @Test fun switchingTabsKeepsBackgroundSessionsAliveAndRoutesEventsToGooseState() {
        val sessions = LinkedHashMap<String, FakeSession>()
        val hub =
            AgentHub(
                initialSpecs =
                    listOf(
                        AgentTabSpec("agy", "Antigravity", "ACP", "/root"),
                        AgentTabSpec("codex", "Codex", "APP-SRV", "/root"),
                        AgentTabSpec("opencode", "OpenCode", "ACP", "/root/.config/omalauncher/widgets"),
                        AgentTabSpec("claude", "Claude", "STREAM", "/root"),
                    ),
                launcher = { spec, _, onEvents ->
                    val fake = FakeSession(spec.bin).also { it.emit = onEvents }
                    sessions[spec.bin] = fake
                    onEvents(listOf(LinkEvent.Ready))
                    fake
                },
                branchReader = { "custom-design" },
                postMain = { it() },
            )

        assertEquals(listOf("agy", "codex", "opencode", "claude"), hub.tabs.map { it.bin })
        assertEquals("agy", hub.activeBin)

        hub.sendPrompt("check tests", speakReplies = false)
        val agySession = sessions["agy"]!!
        val agyTab = hub.tab("agy")!!
        assertEquals(listOf("check tests"), agySession.prompts)
        assertEquals(GooseState.Thinking, agyTab.gooseState)
        val deadline = System.nanoTime() + 500_000_000L
        while (agyTab.gitBranch == null && System.nanoTime() < deadline) Thread.sleep(10L)
        assertEquals("custom-design", agyTab.gitBranch)

        agySession.emit(listOf(LinkEvent.Telemetry(model = "gemini-2.5-pro", contextPercent = 42)))
        assertEquals("gemini-2.5-pro", agyTab.model)
        assertEquals(42, agyTab.contextPercent)

        agySession.emit(listOf(LinkEvent.Step(Act(Act.Verb.Run, "./gradlew :owl:test"))))
        assertEquals(GooseState.Run, agyTab.gooseState)
        assertEquals("./gradlew :owl:test", agyTab.statusDetail)

        hub.selectTab("codex")
        assertEquals("codex", hub.activeBin)
        assertFalse("switching away from agy must keep its background session alive", agySession.closed)

        hub.sendPrompt("fix lint", speakReplies = false)
        val codexSession = sessions["codex"]!!
        val codexTab = hub.tab("codex")!!
        assertNotNull(codexSession)

        hub.setApprovalMode(ApprovalMode.Ask)
        agySession.emit(listOf(LinkEvent.Ask("r1", Act(Act.Verb.Run, "rm build"), "rm -rf build", "Bash:rm")))
        assertEquals(GooseState.Ask, agyTab.gooseState)
        assertEquals(1, agyTab.approvals.size)

        hub.selectTab("agy")
        hub.approve("r1", allow = true, always = false)
        assertTrue(agyTab.approvals.isEmpty())
        assertEquals(listOf(Triple("r1", true, false)), agySession.answers)

        agySession.emit(listOf(LinkEvent.Text("All green."), LinkEvent.Done()))
        assertEquals(GooseState.Done, agyTab.gooseState)
        assertFalse(agyTab.busy)
        assertTrue(agyTab.transcript.any { it.who == "agent" && it.text.contains("All green.") })

        assertTrue(hub.release("agy"))
        assertTrue(agySession.closed)
        assertEquals(VoiceSession.Phase.Off, agyTab.phase)
        assertEquals(GooseState.Off, agyTab.gooseState)

        hub.closeAll()
        assertTrue(codexSession.closed)
        assertEquals(VoiceSession.Phase.Off, codexTab.phase)
    }

    @Test fun staleExitFromClosedSessionDoesNotKillReplacement() {
        val spawned = mutableListOf<FakeSession>()
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("agy", "Antigravity", "ACP", "/root")),
                launcher = { spec, _, onEvents ->
                    val fake = FakeSession(spec.bin).also { it.emit = onEvents }
                    spawned += fake
                    onEvents(listOf(LinkEvent.Ready))
                    fake
                },
                postMain = { it() },
            )

        hub.ensureStarted("agy")
        val first = spawned[0]
        val tab = hub.tab("agy")!!
        assertEquals(VoiceSession.Phase.Idle, tab.phase)

        hub.newSession("agy")
        assertTrue(first.closed)
        hub.ensureStarted("agy")
        val second = spawned[1]
        assertFalse(second.closed)
        assertEquals(VoiceSession.Phase.Idle, tab.phase)

        first.emit(listOf(LinkEvent.Failed("exited 137")))
        assertFalse("stale exit must not close replacement session", second.closed)
        assertEquals(VoiceSession.Phase.Idle, tab.phase)
        assertEquals(GooseState.Ready, tab.gooseState)
        assertEquals(null, tab.notice)

        second.emit(listOf(LinkEvent.Text("Alive!")))
        assertEquals("Alive!", tab.reply)
    }

    @Test fun openingHistoryDoesNotStartAnUnavailableAgentOrRetryAnOldPrompt() {
        var online = false
        val sessions = mutableListOf<FakeSession>()
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("agy", "Antigravity", "ACP", "/root")),
            canLaunch = { online },
            launcher = { spec, _, events ->
                FakeSession(spec.bin).also { it.emit = events; sessions += it }
            },
        )
        val tab = hub.activeTab!!
        tab.draft = "later"
        assertNull(hub.ensureStarted())
        assertFalse(hub.sendPrompt(tab.draft))
        assertTrue(sessions.isEmpty())
        assertEquals("later", tab.draft)
        online = true
        assertTrue(hub.sendPrompt(tab.draft))
        val session = sessions.single()
        session.emit(listOf(LinkEvent.Text("answer"), LinkEvent.Done()))
        val history = tab.chat.state.messages
        session.emit(listOf(LinkEvent.Failed("EPIPE")))
        assertTrue(session.closed)
        assertEquals("EPIPE", tab.notice)
        assertEquals(history, tab.chat.state.messages)
        assertNull(tab.chat.state.error)
        assertTrue(hub.sendPrompt("retry"))
        sessions.last().emit(listOf(LinkEvent.Failed("interrupted")))
        assertNotNull(tab.chat.state.error)
        assertEquals(listOf("retry"), sessions.last().prompts)
    }

    @Test fun newProxyResumesQueuedPromptWithoutInterruptingTheCurrentAnswer() {
        var revision = 0L
        val sessions = mutableListOf<Pair<String?, FakeSession>>()
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("codex", "Codex", "APP-SRV", "/root")),
                launcher = { spec, resume, emit ->
                    FakeSession(spec.bin).also { it.emit = emit; sessions += resume to it }
                },
                proxyRevision = { revision },
            )
        assertTrue(hub.sendPrompt("first"))
        val first = sessions.single().second
        first.emit(listOf(LinkEvent.Session("saved-thread"), LinkEvent.Ready))
        revision++
        assertTrue(hub.sendPrompt("second"))
        hub.ensureStarted()
        assertFalse(first.closed)
        assertEquals(listOf("first"), first.prompts)
        first.emit(listOf(LinkEvent.Text("answer"), LinkEvent.Done()))
        assertTrue(first.closed)
        assertEquals("saved-thread", sessions.last().first)
        val second = sessions.last().second
        first.emit(listOf(LinkEvent.Failed("late error")))
        second.emit(listOf(LinkEvent.Done()))
        assertTrue(hub.sendPrompt("third"))
        assertEquals(listOf("second", "third"), second.prompts)
        assertEquals(2, sessions.size)
    }

    @Test fun proxyChangeWhileWaitingForNetworkStartsOnlyOneNewProcess() = runBlocking {
        var revision = 0L
        var ready = false
        val gate = CompletableDeferred<ProxyReadiness>()
        val sessions = mutableListOf<FakeSession>()
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("agy", "AGY", "acp", "/root")),
                launcher = { spec, _, emit -> FakeSession(spec.bin).also { it.emit = emit; sessions += it } },
                proxyRevision = { revision },
                proxyFastReady = { ready },
                awaitProxyReady = { gate.await() },
                proxyScope = this,
            )
        assertNull(hub.ensureStarted())
        assertTrue(sessions.isEmpty())
        ready = true
        val tab = hub.ensureStarted()!!
        ready = false
        assertTrue(hub.sendPrompt("question"))
        revision += 2
        gate.complete(ProxyReadiness.Ready)
        yield()
        assertEquals(2, sessions.size)
        assertTrue(sessions.first().closed)
        assertTrue(sessions.first().prompts.isEmpty())
        assertEquals(listOf("question"), sessions.last().prompts)
        assertTrue(tab.busy)
        sessions.last().emit(listOf(LinkEvent.Done()))
        assertFalse(tab.busy)
    }

    @Test fun connectionFailureKeepsTheQuestionAndResumesTheSameSession() {
        val sessions = mutableListOf<Pair<String?, FakeSession>>()
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("codex", "Codex", "APP-SRV", "/root")),
                launcher = { spec, resume, onEvents ->
                    FakeSession(spec.bin).also { session ->
                        session.emit = onEvents
                        sessions += resume to session
                    }
                },
            )

        val tab = hub.ensureStarted("codex")!!
        val first = sessions.single().second
        first.emit(listOf(LinkEvent.Session("saved-thread"), LinkEvent.Ready))
        assertTrue(hub.sendPrompt("question"))
        assertTrue(hub.sendPrompt("next question"))

        first.emit(listOf(LinkEvent.Failed("thread/resume timed out")))

        assertFalse(tab.busy)
        assertTrue(first.closed)
        assertEquals("thread/resume timed out", tab.notice)
        assertTrue(tab.transcript.any { it.who == "you" && it.text == "question" })
        assertEquals(listOf("next question"), tab.queue.map { it.text })
        hub.ensureStarted("codex")
        assertEquals("saved-thread", sessions.last().first)
        assertTrue(sessions.last().second.prompts.isEmpty())
    }

    @Test fun defaultTabPrefersAgyEvenBeforeInstallScanCompletes() {
        val fallbackSpecs = AgentHub.specsFor(emptyList())
        assertEquals("agy", fallbackSpecs.first().bin)

        val claudeOnly = listOf(AgentTabSpec("claude", "claude", "STREAM", "/root"))
        val hub =
            AgentHub(
                initialSpecs = claudeOnly,
                launcher = { _, _, _ -> null },
                postMain = { it() },
            )
        assertEquals("claude", hub.activeBin)

        val installed = dev.omalauncher.linux.AGENTS.filter { it.bin in setOf("claude", "codex", "agy") }
        hub.syncInstalled(installed)
        assertEquals("agy", hub.activeBin)

        hub.selectTab("codex")
        hub.syncInstalled(installed)
        assertEquals("codex", hub.activeBin)
    }

    @Test fun approvalModeDefaultsToAutoPersistsAndSweepsPendingApprovals() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = LinkedHashMap<String, FakeSession>()
            val hub =
                AgentHub(
                    initialSpecs = listOf(AgentTabSpec("agy", "Antigravity", "ACP", "/root")),
                    launcher = { spec, _, onEvents ->
                        FakeSession(spec.bin).also {
                            it.emit = onEvents
                            sessions[spec.bin] = it
                            onEvents(listOf(LinkEvent.Ready))
                        }
                    },
                    postMain = { it() },
                    storageDir = dir,
                )
            assertEquals(ApprovalMode.Auto, hub.approvalMode)
            assertTrue(hub.approveAll)

            hub.sendPrompt("check disk", speakReplies = false)
            val s = sessions["agy"]!!
            val tab = hub.tab("agy")!!
            s.emit(listOf(LinkEvent.Ask("a1", Act(Act.Verb.Run, "df -h"), "df -h", "Bash:df")))
            assertTrue(tab.approvals.isEmpty())
            assertEquals(listOf(Triple("a1", true, false)), s.answers)

            hub.setApprovalMode(ApprovalMode.Safe)
            s.emit(listOf(LinkEvent.Ask("a2", Act(Act.Verb.Read, "notes.md"), "/root/notes.md", "Read")))
            assertTrue(tab.approvals.isEmpty())
            assertEquals(2, s.answers.size)

            s.emit(listOf(LinkEvent.Ask("a3", Act(Act.Verb.Run, "rm tmp"), "rm -rf tmp", "Bash:rm")))
            assertEquals(1, tab.approvals.size)

            hub.setApprovalMode(ApprovalMode.Auto)
            assertTrue(tab.approvals.isEmpty())
            assertEquals(Triple("a3", true, false), s.answers.last())

            hub.setApprovalMode(ApprovalMode.Ask)
            Thread.sleep(100L)
            val hub2 =
                AgentHub(
                    initialSpecs = listOf(AgentTabSpec("agy", "Antigravity", "ACP", "/root")),
                    launcher = { _, _, _ -> null },
                    postMain = { it() },
                    storageDir = dir,
                )
            assertEquals(ApprovalMode.Ask, hub2.approvalMode)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun guestImagesFromToolStepsAttachDirectlyWithoutVoiceListener() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val guestImg = java.io.File(dir, "preview.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        try {
            val sessions = LinkedHashMap<String, FakeSession>()
            val hub =
                AgentHub(
                    initialSpecs = listOf(AgentTabSpec("agy", "Antigravity", "ACP", "/root")),
                    launcher = { spec, _, onEvents ->
                        FakeSession(spec.bin).also {
                            it.emit = onEvents
                            sessions[spec.bin] = it
                            onEvents(listOf(LinkEvent.Ready))
                        }
                    },
                    postMain = { it() },
                    storageDir = java.io.File(dir, "voice"),
                    guestFileResolver = { path -> if (path == "/root/preview.png") guestImg else null },
                )
            hub.sendPrompt("render preview", speakReplies = false)
            sessions["agy"]!!.emit(
                listOf(
                    LinkEvent.Step(
                        act = Act(Act.Verb.Read, "preview.png"),
                        images = listOf("/root/preview.png"),
                    ),
                ),
            )
            Thread.sleep(150L)
            val tab = hub.tab("agy")!!
            assertTrue(tab.transcript.any { it.who == "image" && it.text.endsWith("|/root/preview.png") })
            assertTrue(tab.chat.state.messages.any { m -> m.parts.any { it is dev.ai.elements.core.model.FilePart } })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sendsPromptWithAttachmentsEvenWhenTextIsBlank() {
        val dir = kotlin.io.path.createTempDirectory("hub-attach-test").toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub =
                AgentHub(
                    initialSpecs = listOf(AgentTabSpec("agy", "Antigravity", "ACP", "/root")),
                    launcher = { spec, _, onEvents ->
                        FakeSession(spec.bin).also {
                            it.emit = onEvents
                            sessions[spec.bin] = it
                            onEvents(listOf(LinkEvent.Ready))
                        }
                    },
                    postMain = { it() },
                    storageDir = java.io.File(dir, "voice"),
                )
            val att =
                DeckAttachment.Image(
                    id = "img-1",
                    hostFile = java.io.File(dir, "shot.png"),
                    guestPath = "/root/.cache/omalauncher/attachments/shot.png",
                    displayName = "shot.png",
                    mime = "image/png",
                    sizeBytes = 2048L,
                )
            assertTrue(hub.sendPrompt("", speakReplies = false, attachments = listOf(att)))
            val sent = sessions["agy"]!!.prompts.single()
            assertTrue(sent.contains(att.guestPath))
            val tab = hub.tab("agy")!!
            assertTrue(tab.transcript.any { it.who == "you-image" && it.text.contains(att.guestPath) })
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun queueHub(
        dir: java.io.File,
        sessions: MutableMap<String, FakeSession>,
    ) = AgentHub(
        initialSpecs = listOf(AgentTabSpec("agy", "Antigravity", "ACP", "/root")),
        launcher = { spec, _, onEvents ->
            FakeSession(spec.bin).also {
                it.emit = onEvents
                sessions[spec.bin] = it
                onEvents(listOf(LinkEvent.Ready))
            }
        },
        postMain = { it() },
        storageDir = dir,
    )

    @Test fun modelBoundaryDefersQueueAndIgnoresStaleResults() {
        lateinit var timeout: () -> Unit
        lateinit var session: FakeSession
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("agy", "Antigravity", "ACP", "/root")),
            launcher = { spec, _, callback ->
                FakeSession(spec.bin).also {
                    session = it
                    it.emit = callback
                    callback(listOf(LinkEvent.Ready))
                }
            },
            scheduleMainDelayed = { _, action -> timeout = action; { } },
        )
        val tab = hub.activeTab!!
        val menu = AgentModelMenu("model", "a", listOf(AgentModel("a", "Alpha"), AgentModel("b", "Beta")))
        hub.ensureStarted()
        session.emit(listOf(LinkEvent.Telemetry(model = "Alpha", modelMenu = menu)))
        tab.draft = "next"
        assertTrue(hub.sendPrompt("one"))
        val first = tab.chat.state.messages.last().id
        hub.chooseModel(tab, "b")
        assertEquals(ModelStage.Waiting, tab.modelChange?.stage)
        hub.chooseModel(tab, "a")
        assertNull(tab.modelChange)
        hub.chooseModel(tab, "b")
        hub.sendPrompt("two")
        hub.sendQueuedNow(tab.queue.single().id)
        assertTrue(session.models.isEmpty())
        assertEquals(0, session.cancelled)
        session.emit(listOf(LinkEvent.Text("first"), LinkEvent.Done()))
        val request = session.models.single().second
        hub.chooseModel(tab, "b")
        assertEquals(1, session.models.size)
        assertEquals(listOf("one"), session.prompts)
        timeout()
        assertEquals(ModelStage.Uncertain, tab.modelChange?.stage)
        hub.chooseModel(tab, "b")
        val accepted = LinkEvent.Telemetry(model = "Beta", modelMenu = menu.copy(current = "b"), modelRequest = request)
        session.emit(listOf(accepted))
        assertEquals("Alpha", tab.model)
        assertEquals(1, tab.queue.size)
        session.emit(listOf(accepted.copy(modelRequest = session.models.last().second)))
        assertEquals("Beta", tab.model)
        assertEquals(listOf("one", "two"), session.prompts)
        assertEquals("Alpha", tab.chat.messageModels[first])
        assertEquals("Beta", tab.chat.messageModels[tab.chat.state.messages.last().id])
        assertEquals("next", tab.draft)
        session.emit(listOf(LinkEvent.Done()))
        hub.chooseModel(tab, "a")
        hub.sendPrompt("three")
        val denied = LinkEvent.Telemetry(modelRequest = session.models.last().second)
        session.emit(listOf(denied))
        assertEquals(ModelStage.Rejected, tab.modelChange?.stage)
        assertEquals(listOf("one", "two"), session.prompts)
        hub.chooseModel(tab, "b")
        assertEquals(listOf("one", "two", "three"), session.prompts)
        hub.newSession()
        session.emit(listOf(accepted, denied))
        assertNull(tab.modelMenu)
        assertNull(tab.modelChange)
    }

    @Test fun protectedVoiceSurvivesQueueAutoAndRepeatedApprovals() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            assertTrue(hub.sendPrompt("typed"))
            assertTrue(hub.sendPrompt("spoken", guarded = true))
            val s = sessions.getValue("agy")
            val tab = hub.tab("agy")!!
            s.emit(listOf(LinkEvent.Done()))
            assertTrue(tab.guarded)
            val ask = LinkEvent.Ask("a", Act(Act.Verb.Run, "sample"), "sample", "Bash:sample")
            s.emit(listOf(ask, ask.copy(id = "b")))
            hub.setApprovalMode(ApprovalMode.Ask)
            hub.setApprovalMode(ApprovalMode.Auto)
            assertTrue(s.answers.isEmpty())
            assertEquals(2, tab.approvals.size)
            hub.approve("a", allow = true, always = true)
            assertEquals(listOf(Triple("a", true, false)), s.answers)
            assertEquals("b", tab.approvals.single().id)
            hub.approve("b", allow = false)
            s.emit(listOf(LinkEvent.Done()))
            assertTrue(hub.sendPrompt("typed"))
            s.emit(listOf(ask))
            assertEquals(Triple("a", true, false), s.answers.last())
            assertTrue(tab.approvals.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun queuesPromptWhileBusyAndDrainsOnDone() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            assertTrue(hub.sendPrompt("A"))
            assertTrue(hub.sendPrompt("B"))
            val s = sessions["agy"]!!
            val tab = hub.tab("agy")!!
            assertEquals(listOf("A"), s.prompts)
            assertEquals(listOf("B"), tab.queue.map { it.text })
            assertFalse(tab.chat.state.messages.any { m -> m.text == "B" })
            s.emit(listOf(LinkEvent.Text("ответ на A"), LinkEvent.Done()))
            assertEquals(listOf("A", "B"), s.prompts)
            assertTrue(tab.queue.isEmpty())
            val texts = tab.chat.state.messages.map { it.text }
            assertTrue(texts.indexOf("ответ на A") < texts.indexOf("B"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun mutingCurrentReplyKeepsStreamingAndPreservesSpeechForQueuedTurn() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            hub.sendPrompt("A", speakReplies = true)
            hub.sendPrompt("B", speakReplies = true)
            val session = sessions.getValue("agy")
            val tab = hub.tab("agy")!!
            session.emit(listOf(LinkEvent.Text("начало ")))
            assertTrue(tab.speakReplies)
            tab.muteCurrentReply()
            session.emit(listOf(LinkEvent.Text("конец")))
            assertFalse(tab.speakReplies)
            assertEquals(0, session.cancelled)
            session.emit(listOf(LinkEvent.Done()))
            assertTrue(tab.chat.state.messages.any { it.text.contains("конец") })
            assertEquals(listOf("A", "B"), session.prompts)
            assertTrue(tab.speakReplies)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun cancelKeepsQueueAndStartsNextAfterDone() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            hub.sendPrompt("A")
            hub.sendPrompt("B")
            hub.sendPrompt("C")
            val s = sessions["agy"]!!
            val tab = hub.tab("agy")!!
            hub.cancel()
            assertEquals(1, s.cancelled)
            s.emit(listOf(LinkEvent.Done(cancelled = true)))
            assertEquals(listOf("A", "B"), s.prompts)
            assertEquals(listOf("C"), tab.queue.map { it.text })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun loginRetryReopensAgentWithoutDuplicatingTheQuestionOrDrainingTheQueue() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            val tab = hub.tab("agy")!!
            hub.sendPrompt("A")
            hub.sendPrompt("B")
            val first = sessions.getValue("agy")
            first.emit(listOf(LinkEvent.Done(error = "Please sign in")))
            hub.retryFailedPrompt(tab)
            val retry = sessions.getValue("agy")
            assertTrue(first.closed)
            assertEquals(listOf("A"), retry.prompts)
            first.emit(listOf(LinkEvent.Done(error = "late failure")))
            hub.retryFailedPrompt(tab)
            assertEquals(listOf("A"), retry.prompts)
            assertNull(tab.chat.state.error)
            assertTrue(tab.queuePaused)
            assertEquals(listOf("B"), tab.queue.map { it.text })
            assertEquals(1, tab.chat.state.messages.count { it.text == "A" })
            assertEquals(1, tab.transcript.count { it.who == "you" && it.text == "A" })
            retry.emit(listOf(LinkEvent.Done(error = "Please sign in")))
            hub.sendPrompt("A")
            assertEquals(2, tab.chat.state.messages.count { it.text == "A" })
            assertEquals(2, tab.transcript.count { it.who == "you" && it.text == "A" })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun errorPausesQueueUntilResume() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            hub.sendPrompt("A")
            hub.sendPrompt("B")
            val s = sessions["agy"]!!
            val tab = hub.tab("agy")!!
            s.emit(listOf(LinkEvent.Done(error = "quota")))
            assertTrue(tab.queuePaused)
            assertEquals(1, s.prompts.size)
            hub.resumeQueue()
            assertFalse(tab.queuePaused)
            assertEquals(listOf("A", "B"), s.prompts)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun pendingApprovalBlocksDrain() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            hub.setApprovalMode(ApprovalMode.Ask)
            hub.sendPrompt("A")
            val s = sessions["agy"]!!
            val tab = hub.tab("agy")!!
            s.emit(listOf(LinkEvent.Ask("p1", Act(Act.Verb.Run, "rm x"), "rm x", "Bash:rm")))
            hub.sendPrompt("B")
            s.emit(listOf(LinkEvent.Done()))
            assertEquals(listOf("A"), s.prompts)
            assertEquals(listOf("B"), tab.queue.map { it.text })
            hub.approve("p1", allow = true)
            assertEquals(listOf("A", "B"), s.prompts)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun queueSurvivesRestartPausedAndNewSessionClearsIt() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            hub.sendPrompt("A")
            hub.sendPrompt("B")
            hub.sendPrompt("C")
            Thread.sleep(150L)
            val sessions2 = mutableMapOf<String, FakeSession>()
            val hub2 = queueHub(dir, sessions2)
            hub2.ensureStarted("agy")
            val tab2 = hub2.tab("agy")!!
            assertEquals(listOf("B", "C"), tab2.queue.map { it.text })
            assertTrue(tab2.queuePaused)
            hub2.newSession("agy")
            assertTrue(tab2.queue.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun sendNowSteersWhenSupportedOtherwiseCancelsAndJumpsQueue() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            hub.sendPrompt("A")
            hub.sendPrompt("B")
            hub.sendPrompt("C")
            val s = sessions["agy"]!!
            val tab = hub.tab("agy")!!
            val cId = tab.queue.first { it.text == "C" }.id
            hub.sendQueuedNow(cId)
            assertEquals(1, s.cancelled)
            assertEquals(listOf("C", "B"), tab.queue.map { it.text })
            s.emit(listOf(LinkEvent.Done(cancelled = true)))
            assertEquals(listOf("A", "C"), s.prompts)

            s.steerAccepts = true
            val bId = tab.queue.first { it.text == "B" }.id
            hub.sendQueuedNow(bId)
            assertEquals(listOf("B"), s.steered)
            assertTrue(tab.queue.isEmpty())
            assertEquals(1, tab.turns)
            assertTrue(tab.chat.state.messages.any { it.text == "B" })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun removeAndEditQueuedPrompts() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            hub.sendPrompt("A")
            hub.sendPrompt("B")
            hub.sendPrompt("C")
            val tab = hub.tab("agy")!!
            hub.removeQueued(tab.queue.first { it.text == "B" }.id)
            assertEquals(listOf("C"), tab.queue.map { it.text })
            val edited = hub.takeQueuedForEdit(tab.queue.first().id)
            assertEquals("C", edited?.text)
            assertTrue(tab.queue.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun steerFailedAfterIdleDrainsInsteadOfDeadlocking() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            hub.sendPrompt("A")
            hub.sendPrompt("B")
            val s = sessions["agy"]!!
            val tab = hub.tab("agy")!!
            s.steerAccepts = true
            hub.sendQueuedNow(tab.queue.first().id)
            assertTrue(tab.queue.isEmpty())
            s.emit(listOf(LinkEvent.Done()))
            assertFalse(tab.busy)
            s.emit(listOf(LinkEvent.SteerFailed("B")))
            assertEquals(listOf("A", "B"), s.prompts)
            assertTrue(tab.queue.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun waitsForProxyBeforeStartingAgentAndSendsPromptWhenReady() = runBlocking {
        val gate = CompletableDeferred<ProxyReadiness>()
        val sessions = mutableMapOf<String, FakeSession>()
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("agy", "AGY", "acp", "/root")),
                launcher = { spec, _, onEvents -> FakeSession(spec.bin).also { it.emit = onEvents; sessions[spec.bin] = it } },
                proxyFastReady = { false },
                awaitProxyReady = { gate.await() },
                proxyScope = this,
            )
        assertNull(hub.ensureStarted("agy"))
        assertTrue(hub.sendPrompt("check outfit", bin = "agy"))
        val tab = hub.tab("agy")!!
        assertTrue(tab.busy)
        assertEquals(VoiceSession.Phase.Starting, tab.phase)
        assertNull(sessions["agy"])

        gate.complete(ProxyReadiness.Ready)
        yield()
        val session = sessions["agy"]
        assertNotNull(session)
        assertEquals(listOf("check outfit"), session!!.prompts)
        assertEquals(VoiceSession.Phase.Thinking, tab.phase)
    }

    @Test fun waitsForProxyReconnectOnRunningAgentAndQueuesSecondPrompt() = runBlocking {
        var fastReady = true
        val gate = CompletableDeferred<ProxyReadiness>()
        val sessions = mutableMapOf<String, FakeSession>()
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("agy", "AGY", "acp", "/root")),
                launcher = { spec, _, onEvents -> FakeSession(spec.bin).also { it.emit = onEvents; sessions[spec.bin] = it } },
                proxyFastReady = { fastReady },
                awaitProxyReady = { gate.await() },
                proxyScope = this,
            )
        hub.sendPrompt("first", bin = "agy")
        val session = sessions["agy"]!!
        session.emit(listOf(LinkEvent.Done()))

        fastReady = false
        assertTrue(hub.sendPrompt("second", bin = "agy"))
        assertTrue(hub.sendPrompt("third", bin = "agy"))
        val tab = hub.tab("agy")!!
        assertEquals(listOf("first"), session.prompts)
        assertEquals(listOf("third"), tab.queue.map { it.text })

        fastReady = true
        gate.complete(ProxyReadiness.Ready)
        yield()
        assertEquals(listOf("first", "second"), session.prompts)
        session.emit(listOf(LinkEvent.Done()))
        assertEquals(listOf("first", "second", "third"), session.prompts)
        assertTrue(tab.queue.isEmpty())
    }

    @Test fun cancellingWhileWaitingForProxyAbortsPendingStart() = runBlocking {
        val gate = CompletableDeferred<ProxyReadiness>()
        val sessions = mutableMapOf<String, FakeSession>()
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("agy", "AGY", "acp", "/root")),
                launcher = { spec, _, onEvents -> FakeSession(spec.bin).also { it.emit = onEvents; sessions[spec.bin] = it } },
                proxyFastReady = { false },
                awaitProxyReady = { gate.await() },
                proxyScope = this,
            )
        hub.sendPrompt("cancelled turn", bin = "agy")
        val tab = hub.tab("agy")!!
        hub.cancel("agy")
        assertFalse(tab.busy)
        assertEquals(VoiceSession.Phase.Off, tab.phase)

        gate.complete(ProxyReadiness.Ready)
        yield()
        assertNull(sessions["agy"])
        assertFalse(tab.busy)
    }

    @Test fun proxyUnavailableFailsTurnPreservingTranscriptAndQueue() = runBlocking {
        val gate = CompletableDeferred<ProxyReadiness>()
        val sessions = mutableMapOf<String, FakeSession>()
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("agy", "AGY", "acp", "/root")),
                launcher = { spec, _, onEvents -> FakeSession(spec.bin).also { it.emit = onEvents; sessions[spec.bin] = it } },
                proxyFastReady = { false },
                awaitProxyReady = { gate.await() },
                proxyScope = this,
            )
        hub.sendPrompt("first", bin = "agy")
        hub.sendPrompt("queued", bin = "agy")
        gate.complete(ProxyReadiness.Unavailable("no network for proxy codex-agy"))
        yield()

        val tab = hub.tab("agy")!!
        assertNull(sessions["agy"])
        assertFalse(tab.busy)
        assertEquals(GooseState.Failed, tab.gooseState)
        assertTrue(tab.notice.orEmpty().contains("no network"))
        assertTrue(tab.transcript.any { it.who == "you" && it.text == "first" })
        assertEquals(listOf("queued"), tab.queue.map { it.text })
        assertTrue(tab.queuePaused)
    }

    @Test fun preservesReferencedImageCopiesAcrossManyNewImagesAndDropsStaleTurnCopy() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val guestDir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val savedSrc = java.io.File(guestDir, "saved.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val extraSrc = java.io.File(guestDir, "extra.png").apply { writeBytes(byteArrayOf(4, 5, 6)) }
            val imagesDir = java.io.File(dir, "images").apply { mkdirs() }
            val keptCopy = java.io.File(imagesDir, "000001.png").apply { writeBytes(byteArrayOf(9, 9, 9)) }
            for (i in 1..45) {
                java.io.File(imagesDir, "0001%02d.png".format(i)).writeBytes(byteArrayOf(i.toByte()))
            }

            val sessions = mutableMapOf<String, FakeSession>()
            val hub =
                AgentHub(
                    initialSpecs = listOf(AgentTabSpec("agy", "AGY", "acp", "/root")),
                    launcher = { spec, _, onEvents -> FakeSession(spec.bin).also { it.emit = onEvents; sessions[spec.bin] = it } },
                    storageDir = dir,
                    guestFileResolver = { path ->
                        when (path) {
                            "/root/saved.png" -> savedSrc
                            "/root/extra.png" -> extraSrc
                            else -> null
                        }
                    },
                )
            hub.appendImage("agy", keptCopy.path, "/root/saved.png")
            hub.sendPrompt("preview", bin = "agy")
            sessions["agy"]!!.emit(
                listOf(
                    LinkEvent.Step(
                        act = Act(Act.Verb.Read, "extra.png"),
                        images = listOf("/root/extra.png"),
                    ),
                ),
            )
            Thread.sleep(200)
            assertTrue(keptCopy.isFile)
            assertTrue(hub.tab("agy")!!.transcript.any { it.who == "image" && it.text.startsWith(keptCopy.path) })
        } finally {
            dir.deleteRecursively()
            guestDir.deleteRecursively()
        }
    }

    @Test fun cancelIfDeviceControlOnlyCancelsDeviceOnlyTurnAndPreservesMixedTurn() {
        val sessions = mutableMapOf<String, FakeSession>()
        var deviceCancelCalls = 0
        var promptStartCalls = 0
        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("agy", "AGY", "acp", "/root")),
                launcher = { spec, _, onEvents -> FakeSession(spec.bin).also { it.emit = onEvents; sessions[spec.bin] = it } },
                onCancelDeviceControl = { deviceCancelCalls++ },
                onUserPromptStarted = { promptStartCalls++ },
            )

        hub.sendPrompt("купи молоко в самокате", bin = "agy")
        assertEquals(1, promptStartCalls)
        val agy = sessions["agy"]!!
        agy.emit(
            listOf(
                LinkEvent.Step(
                    act = Act(Act.Verb.Run, "omalauncher shell PhoneControlService"),
                    inputJson = """{"command":"omalauncher shell 'settings get secure enabled_accessibility_services'"}""",
                ),
                LinkEvent.Step(
                    act = Act(Act.Verb.Subtask, "android-operator"),
                    detail = "Buy milk in Samokat",
                ),
                LinkEvent.Step(
                    act = Act(Act.Verb.Tool, "device_tap"),
                    sub = true,
                ),
            ),
        )
        assertTrue(hub.tab("agy")!!.busy)
        assertTrue(hub.cancelIfDeviceControlOnly())
        assertEquals(1, agy.cancelled)
        assertEquals(0, deviceCancelCalls)
        assertFalse(hub.tab("agy")!!.busy)

        hub.sendPrompt("почини баг и проверь в приложении", bin = "agy")
        assertEquals(2, promptStartCalls)
        agy.emit(
            listOf(
                LinkEvent.Step(act = Act(Act.Verb.Edit, "MainActivity.kt"), location = "app/src/MainActivity.kt"),
                LinkEvent.Step(act = Act(Act.Verb.Subtask, "android-operator")),
            ),
        )
        assertFalse(hub.cancelIfDeviceControlOnly())
        assertEquals(1, agy.cancelled)
        assertTrue(hub.tab("agy")!!.busy)
    }
}
