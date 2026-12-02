package dev.omalauncher.voice

import dev.omalauncher.ui.home.GooseState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentHubTest {
    private class FakeSession(
        val bin: String,
    ) : AgentSessionHandle {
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

        override fun close() {
            closed = true
        }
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
}
