package dev.omalauncher.voice

import dev.omalauncher.linux.ProxyReadiness
import dev.omalauncher.ui.home.GooseState
import dev.omalauncher.voice.live.persisted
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
        override var correctionReady = true
        override var readyForPrompt = true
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

    @Test fun scheduledReplyIsBoundToOneTurnAndDoesNotStealTheQueuedChat() {
        val sessions = linkedMapOf<String, FakeSession>()
        val hub = queueHub(null, sessions)
        val reports = mutableListOf<ScheduledReport>()
        val turn = ScheduledTurn("scheduled-1", "check", { true }, reports::add)
        assertTrue(hub.sendPrompt("check", promptId = turn.id, scheduled = turn))
        val session = sessions.getValue("agy")
        assertFalse(hub.sendPrompt("check again", scheduled = turn))
        assertTrue(hub.sendPrompt("ordinary"))
        assertEquals(listOf("check"), session.prompts)
        session.emit(listOf(
            LinkEvent.Step(Act(Act.Verb.Read), callId = "read"),
            LinkEvent.StepUpdate(callId = "read", done = true, output = "hours 09:00-20:00"),
            LinkEvent.Text("""{"status":"done","quote":"09:00-20:00","summary":"Открыто до 20:00."}"""),
            LinkEvent.Done(),
        ))
        assertEquals("Открыто до 20:00.", reports.single().summary)
        assertEquals(dev.omalauncher.assistant.TaskBasis.ToolResult, reports.single().basis)
        assertEquals(listOf("check", "ordinary"), session.prompts)
        session.emit(listOf(LinkEvent.Text("other"), LinkEvent.Done()))
        assertEquals(1, reports.size)
        val entries = hub.activeTab!!.transcript.map { it.text }
        assertTrue(entries.contains("other"))
        assertTrue(entries.contains("Открыто до 20:00."))
        assertFalse(entries.any { "quote" in it })
    }

    @Test fun aClaimWithoutAnObservationOrWithAnIncompletePlanCannotResolve() {
        fun attempt(events: List<LinkEvent>, current: Boolean = true): List<ScheduledReport> {
            val reports = mutableListOf<ScheduledReport>()
            val turn = ScheduledTurn("scheduled-1", "check", { current }, reports::add)
            events.forEach(turn::event)
            turn.event(LinkEvent.Text("""{"status":"done","quote":"ready","summary":"Проверил."}"""))
            turn.end(LinkEvent.Done())
            turn.end(LinkEvent.Done())
            return reports
        }
        val start = LinkEvent.Step(Act(Act.Verb.Read), callId = "a")
        val ok = LinkEvent.StepUpdate(callId = "a", output = "ready", done = true)
        val failed = LinkEvent.StepUpdate(callId = "a", error = "blocked", done = true)
        assertNull(attempt(emptyList()).single().basis)
        assertNull(attempt(listOf(ok)).single().basis)
        assertNull(attempt(listOf(start, ok.copy(output = "unrelated"))).single().basis)
        assertNull(attempt(listOf(start, failed)).single().basis)
        val plan = LinkEvent.PlanUpdate(listOf(PlanStep("second", "check", PlanStepStatus.Pending)))
        assertNull(attempt(listOf(start, ok, plan)).single().basis)
        assertTrue(attempt(listOf(start, ok), false).isEmpty())
        assertNotNull(attempt(listOf(start, failed, start.copy(callId = "b"), ok.copy(callId = "b"))).single().basis)
    }

    private fun queueHub(
        dir: java.io.File?,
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

    @Test fun queuedAttachmentWithoutTextCarriesItsDeliveryIdAndMissingFilesDoNotBlockTheQueue() {
        val sessions = mutableMapOf<String, FakeSession>()
        val hub = queueHub(null, sessions)
        val file = kotlin.io.path.createTempFile(suffix = ".txt").toFile()
        try {
            file.writeText("one")
            val attachment = DeckAttachment.FileItem("one", file, "/one.txt", "one.txt", "text/plain", 3)
            hub.sendPrompt("first")
            val tab = hub.activeTab!!
            val session = sessions.getValue("agy")
            assertTrue(hub.sendPrompt("", attachments = listOf(attachment)))
            val id = tab.queue.single().id
            session.emit(listOf(LinkEvent.Done()))
            val receipt = tab.transcript.single { it.who == "you-file" }
            assertEquals(id, receipt.promptId)
            assertEquals(id, receipt.persisted().getString("promptId"))
            assertTrue(hub.sendPrompt("", attachments = listOf(attachment)))
            hub.sendPrompt("last")
            assertTrue(file.delete())
            session.emit(listOf(LinkEvent.Done()))
            assertEquals(QueueState.Refused, tab.queue.single().delivery)
            assertEquals(3, session.prompts.size)
            assertEquals("last", session.prompts.last())
        } finally {
            file.delete()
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
            hub.sendPrompt("D")
            assertEquals(listOf("A"), s.prompts)
            s.emit(listOf(LinkEvent.Done(cancelled = true)))
            assertEquals(listOf("A", "B"), s.prompts)
            assertEquals(listOf("C", "D"), tab.queue.map { it.text })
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

    @Test fun refusalDoesNotCancelOrMoveUnrelatedWork() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            listOf("A", "B", "C").forEach { hub.sendPrompt(it) }
            val s = sessions.getValue("agy")
            val tab = hub.tab("agy")!!
            val c = tab.queue.last().id
            hub.sendQueuedNow(c)
            assertEquals(0, s.cancelled)
            assertEquals(listOf("B", "C"), tab.queue.map { it.text })
            assertFalse(tab.chat.state.messages.any { it.text == "C" })
            s.emit(listOf(LinkEvent.Done()))
            assertEquals(listOf("A", "B"), s.prompts)
            assertEquals(c, tab.queue.single().id)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun correctionWaitsUntilTheTransportKnowsTheActiveTurn() {
        lateinit var session: FakeSession
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("codex", "Codex", "rpc", "/root")),
            launcher = { spec, _, listener ->
                session = FakeSession(spec.bin).also {
                    it.correctionReady = false
                    it.steerAccepts = true
                    it.emit = listener
                }
                session
            },
            postMain = { it() },
        )
        hub.sendPrompt("one")
        val tab = hub.tab("codex")!!
        hub.sendPrompt("two")
        hub.sendQueuedNow(tab.queue.single().id)
        assertEquals(QueueState.Waiting, tab.queue.single().delivery)
        assertTrue(session.steered.isEmpty())
        session.correctionReady = true
        repeat(2) { session.emit(emptyList()) }
        assertEquals(listOf("two"), session.steered)
        assertEquals(0, session.cancelled)
    }

    @Test fun confirmedCorrectionKeepsItsMessageIdAndExplicitCancelIsNeverSent() {
        lateinit var fake: FakeSession
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("agy", "Antigravity", "ACP", "/root")),
            launcher = { spec, _, listener ->
                fake = FakeSession(spec.bin)
                fake.steerAccepts = true
                fake.emit = listener
                listener(listOf(LinkEvent.Ready))
                fake
            },
            postMain = { it() },
        )
        hub.sendPrompt("one")
        val tab = hub.tab("agy")!!
        hub.sendPrompt("two")
        val id = tab.queue.single().id
        hub.sendQueuedNow(id)
        hub.sendQueuedNow(id)
        assertEquals(listOf("two"), fake.steered)
        assertTrue(tab.chat.state.messages.none { it.text == "two" })
        val ack = LinkEvent.Correction(id, CorrectionResult.Accepted)
        fake.emit(listOf(ack, LinkEvent.CorrectionSent(id), ack))
        assertEquals(1, tab.transcript.count { it.promptId == id })
        assertTrue(tab.queue.isEmpty())
        assertEquals(0, fake.cancelled)
        assertEquals(1, tab.turns)
    }

    @Test fun lostReceiptAndLateAcceptanceDoNotReplayOrCancelEitherTurn() {
        for (bin in listOf("agy", "codex")) {
            lateinit var session: FakeSession
            val hub = AgentHub(
                initialSpecs = listOf(AgentTabSpec(bin, bin, "ACP", "/work")),
                launcher = { spec, _, listener ->
                    session = FakeSession(spec.bin)
                    session.steerAccepts = true
                    session.emit = listener
                    listener(listOf(LinkEvent.Ready))
                    session
                },
                postMain = { it() },
            )
            hub.sendPrompt("first")
            val tab = hub.tab(bin)!!
            val body = "цель ".repeat(1200)
            hub.sendPrompt(body)
            val id = tab.queue.single().id
            hub.sendQueuedNow(id)
            assertEquals(QueueState.Sending, tab.queue.single().delivery)
            session.emit(listOf(LinkEvent.CorrectionSent("other")))
            assertEquals(QueueState.Sending, tab.queue.single().delivery)
            session.emit(listOf(LinkEvent.CorrectionSent(id), LinkEvent.CorrectionSent(id)))
            assertEquals(QueueState.Sent, tab.queue.single().delivery)
            hub.removeQueued(id)
            assertNull(hub.takeQueuedForEdit(id))
            hub.sendQueuedNow(id)
            assertEquals(QueueState.Sent, tab.queue.single().delivery)
            hub.sendPrompt("next")
            session.emit(listOf(LinkEvent.Done()))
            session.emit(listOf(LinkEvent.CorrectionSent(id), LinkEvent.Correction(id, CorrectionResult.Accepted)))
            assertEquals(listOf(body.trim()), session.steered)
            assertEquals(listOf("first", "next"), session.prompts)
            assertEquals(QueueState.Unknown, tab.queue.single().delivery)
            assertEquals(0, session.cancelled)
            assertFalse(tab.transcript.any { it.promptId == id })
            hub.sendQueuedNow(id)
            assertEquals(1, session.steered.size)
        }
    }

    @Test fun revokedAdmissionRefusesCorrectionWhileOriginalWorkContinues() {
        lateinit var session: FakeSession
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("agy", "AGY", "ACP", "/work")),
            launcher = { spec, _, listener ->
                session = FakeSession(spec.bin)
                session.emit = listener
                session.steerAccepts = true
                listener(listOf(LinkEvent.Ready))
                session
            },
            postMain = { it() },
        )
        var allowed = true
        hub.sendPrompt("first")
        hub.sendPrompt("second", admission = { allowed })
        val tab = hub.activeTab!!
        allowed = false
        hub.sendQueuedNow(tab.queue.single().id)
        assertEquals(QueueState.Refused, tab.queue.single().delivery)
        assertTrue(session.steered.isEmpty())
        assertEquals(listOf("first"), session.prompts)
        assertEquals(0, session.cancelled)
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

    @Test fun receiptsBelongToAnIdAndOnlyTheOriginalTurn() {
        val sessions = mutableMapOf<String, FakeSession>()
        val hub = queueHub(null, sessions)
        listOf("A", "same", "same").forEach { hub.sendPrompt(it) }
        val s = sessions.getValue("agy")
        val tab = hub.tab("agy")!!
        val (a, b) = tab.queue.toList()
        s.steerAccepts = true
        for (id in listOf(a.id, a.id, b.id)) hub.sendQueuedNow(id)
        assertEquals(1, s.steered.size)
        assertEquals(2, tab.queue.size)
        assertNull(hub.takeQueuedForEdit(a.id))
        assertFalse(tab.chat.state.messages.any { it.text == "same" })
        s.emit(listOf(LinkEvent.Correction(a.id, CorrectionResult.Accepted)))
        assertEquals(2, s.steered.size)
        assertEquals(1, tab.turns)
        assertEquals(a.id, tab.chat.state.messages.single { it.text == "same" }.id)
        s.emit(listOf(LinkEvent.Done()))
        s.emit(listOf(LinkEvent.Correction(b.id, CorrectionResult.Accepted)))
        assertEquals(listOf("A"), s.prompts)
        assertEquals(QueueState.Unknown, tab.queue.single().delivery)
        assertEquals(1, tab.chat.state.messages.count { it.text == "same" })
        assertEquals(0, s.cancelled)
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

    @Test fun lostConnectionBetweenTurnsRetainsTheHeadUntilItCanBeSubmitted() = runBlocking {
        var online = true
        val gate = CompletableDeferred<ProxyReadiness>()
        val session = FakeSession("agy")
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("agy", "AGY", "acp", "/root")),
            launcher = { _, _, onEvents -> session.also { it.emit = onEvents } },
            proxyFastReady = { online },
            awaitProxyReady = { gate.await() },
            proxyScope = this,
        )
        val tab = hub.activeTab!!
        listOf("first", "second", "third").forEach { assertTrue(hub.sendPrompt(it)) }
        val ids = tab.queue.map { it.id }
        online = false
        session.emit(listOf(LinkEvent.Done()))
        gate.complete(ProxyReadiness.Unavailable("offline"))
        yield()
        assertEquals(ids, tab.queue.map { it.id })
        assertTrue(tab.queuePaused)
        assertEquals(listOf("first"), session.prompts)
        assertFalse(tab.transcript.any { it.text == "second" })
        online = true
        hub.resumeQueue()
        hub.resumeQueue()
        assertEquals(listOf("first", "second"), session.prompts)
        session.emit(listOf(LinkEvent.Done()))
        assertEquals(listOf("first", "second", "third"), session.prompts)
        assertEquals(ids, tab.transcript.mapNotNull { it.promptId })
        assertTrue(tab.queue.isEmpty())
    }

    @Test fun cancellationBeforeConnectionCannotStrandTheQueueOrDispatchTheCancelledPrompt() = runBlocking {
        var online = false
        val gate = CompletableDeferred<ProxyReadiness>()
        val session = FakeSession("codex")
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("codex", "Codex", "app-server", "/root")),
            launcher = { _, _, onEvents -> session.also { it.emit = onEvents } },
            proxyFastReady = { online },
            awaitProxyReady = { gate.await() },
            proxyScope = this,
        )
        hub.sendPrompt("first")
        hub.sendPrompt("second")
        yield()
        online = true
        hub.cancel()
        gate.complete(ProxyReadiness.Ready)
        yield()
        assertEquals(listOf("second"), session.prompts)
        assertTrue(hub.activeTab!!.queue.isEmpty())
    }

    @Test fun removingTheHeadWhileConnectingCannotSendItOrSkipTheNextMessage() = runBlocking {
        var online = true
        val gate = CompletableDeferred<ProxyReadiness>()
        val session = FakeSession("codex")
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("codex", "Codex", "rpc", "/root")),
            launcher = { _, _, onEvents -> session.also { it.emit = onEvents } },
            proxyFastReady = { online },
            awaitProxyReady = { gate.await() },
            proxyScope = this,
        )
        val tab = hub.activeTab!!
        listOf("first", "second", "third").forEach { hub.sendPrompt(it) }
        online = false
        session.emit(listOf(LinkEvent.Done()))
        yield()
        assertEquals(tab.queue.first().id, tab.connectingQueued)
        hub.removeQueued(tab.queue.first().id)
        hub.sendPrompt("fourth")
        gate.complete(ProxyReadiness.Ready)
        yield()
        assertEquals(listOf("first", "third"), session.prompts)
        assertEquals(listOf("fourth"), tab.queue.map { it.text })
        assertNull(tab.connectingQueued)
        assertFalse(tab.transcript.any { it.text == "second" })
    }

    @Test fun correctionBeforeAColdStartStaysOnTheSameTurn() = runBlocking {
        val gate = CompletableDeferred<ProxyReadiness>()
        val session = FakeSession("agy").apply { steerAccepts = true }
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("agy", "AGY", "acp", "/root")),
            launcher = { _, _, onEvents -> session.also { it.emit = onEvents } },
            proxyFastReady = { false },
            awaitProxyReady = { gate.await() },
            proxyScope = this,
        )
        val tab = hub.activeTab!!
        hub.sendPrompt("first")
        hub.sendPrompt("details", correction = tab.target)
        val item = tab.queue.single()
        assertEquals(QueueState.Waiting, item.delivery)
        gate.complete(ProxyReadiness.Ready)
        yield()
        assertEquals(listOf("first"), session.prompts)
        assertEquals(listOf("details"), session.steered)
        session.emit(listOf(LinkEvent.Correction(item.id, CorrectionResult.Accepted)))
        assertTrue(tab.queue.isEmpty())
    }

    @Test fun failedAgentHandshakeKeepsTheQueuedPromptOutOfHistoryUntilReady() {
        val sessions = mutableListOf<FakeSession>()
        val hub = AgentHub(
            initialSpecs = listOf(AgentTabSpec("codex", "Codex", "rpc", "/root")),
            launcher = { spec, _, listener ->
                FakeSession(spec.bin).also {
                    it.emit = listener
                    it.readyForPrompt = sessions.isEmpty()
                    sessions += it
                }
            },
        )
        val tab = hub.activeTab!!
        hub.sendPrompt("first")
        hub.sendPrompt("second")
        val id = tab.queue.single().id
        hub.closeAll()
        hub.resumeQueue()
        val failed = sessions.last()
        assertTrue(failed.prompts.isEmpty())
        assertEquals(id, tab.connectingQueued)
        failed.emit(listOf(LinkEvent.Failed("startup failed")))
        assertTrue(tab.queuePaused)
        assertEquals(id, tab.queue.single().id)
        assertFalse(tab.transcript.any { it.promptId == id })
        hub.resumeQueue()
        val ready = sessions.last()
        failed.emit(listOf(LinkEvent.Ready))
        assertTrue(ready.prompts.isEmpty())
        ready.readyForPrompt = true
        repeat(2) { ready.emit(listOf(LinkEvent.Ready)) }
        assertEquals(listOf("second"), ready.prompts)
        assertEquals(1, tab.transcript.count { it.promptId == id })
        assertTrue(tab.queue.isEmpty())
    }

    @Test fun closingAConnectionLeavesAnExplicitResumeInsteadOfAnIdleQueue() {
        val sessions = mutableMapOf<String, FakeSession>()
        val hub = queueHub(null, sessions)
        hub.sendPrompt("first")
        hub.sendPrompt("second")
        val old = sessions.getValue("agy")
        hub.closeAll()
        assertTrue(hub.activeTab!!.queuePaused)
        old.emit(listOf(LinkEvent.Done()))
        hub.sendPrompt("third")
        assertEquals(listOf("second", "third"), hub.activeTab!!.queue.map { it.text })
        hub.resumeQueue()
        val active = sessions.getValue("agy")
        assertEquals(listOf("second"), active.prompts)
        assertEquals("third", hub.activeTab!!.queue.single().text)
        active.emit(listOf(LinkEvent.Done()))
        assertEquals(listOf("second", "third"), active.prompts)
        assertTrue(hub.activeTab!!.queue.isEmpty())
    }

    @Test fun aRestoredQueueNeverReplaysTheHeadFromThePersistedTranscript() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val saved = QueuedPrompt("stable", "stale", queuedAtMs = 1L)
            java.io.File(dir, "queue-agy.json").writeText(encodeQueue(listOf(saved)))
            java.io.File(dir, "session-agy.json").writeText("""{"id":"chat","at":${System.currentTimeMillis()}}""")
            java.io.File(dir, "transcript-agy.json").writeText(
                org.json.JSONArray().put(VoiceSession.Entry("you", "stale", promptId = saved.id).persisted()).toString(),
            )
            val sessions = mutableMapOf<String, FakeSession>()
            val hub = queueHub(dir, sessions)
            hub.resumeQueue()
            assertTrue(hub.activeTab!!.queue.isEmpty())
            assertTrue(sessions.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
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
