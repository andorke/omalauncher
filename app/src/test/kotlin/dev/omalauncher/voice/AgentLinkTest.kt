package dev.omalauncher.voice

import dev.omalauncher.linux.Proot
import dev.omalauncher.widgets.WidgetEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class AgentLinkTest {
    private val written = ArrayList<JSONObject>()
    private val write: (String) -> Unit = { written += JSONObject(it) }

    @Test fun claudeStreamsATurn() {
        val link = ClaudeLink(write)
        link.open(null)
        assertEquals("initialize", written.single().getJSONObject("request").getString("subtype"))
        link.prompt("hi")
        assertEquals("hi", written.last().getJSONObject("message").getString("content"))
        val events =
            listOf(
                """{"type":"system","subtype":"init","session_id":"s1"}""",
                """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Two plus"}},"session_id":"s1","parent_tool_use_id":null}""",
                """{"type":"stream_event","event":{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","name":"Read"}},"session_id":"s1","parent_tool_use_id":null}""",
                """{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Read","input":{"file_path":"/root/.config/omalauncher/widgets/.preview/a.owl.png"}}]},"session_id":"s1","parent_tool_use_id":null}""",
                """{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"nope"}},"session_id":"s1","parent_tool_use_id":"t9"}""",
                """{"type":"result","subtype":"success","is_error":false,"session_id":"s1"}""",
            ).flatMap(link::read)
        assertEquals(
            listOf(
                LinkEvent.Session("s1"),
                LinkEvent.Ready,
                LinkEvent.Text("Two plus"),
                LinkEvent.Working,
                LinkEvent.Step(
                    Act(Act.Verb.Read, "a.owl.png"),
                    listOf("/root/.config/omalauncher/widgets/.preview/a.owl.png"),
                    detail = "/root/.config/omalauncher/widgets/.preview/a.owl.png",
                    inputJson = """{"file_path":"/root/.config/omalauncher/widgets/.preview/a.owl.png"}""",
                    location = "/root/.config/omalauncher/widgets/.preview/a.owl.png",
                ),
                LinkEvent.Done(),
            ),
            events,
        )
        assertTrue(link.command("s1").endsWith("--resume 's1'"))
    }

    @Test fun claudeAsksAndIsAnswered() {
        val link = ClaudeLink(write)
        val ask =
            link.read(
                """{"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool","tool_name":"Bash","input":{"command":"cd w && rm -rf build","description":"Clean"}}}""",
            ).single() as LinkEvent.Ask
        assertEquals(LinkEvent.Ask("r1", Act(Act.Verb.Run, "Clean"), "cd w && rm -rf build", "Bash:cd rm"), ask)
        assertTrue(link.answer("r1", false, false, "keep it"))
        val resp = written.last().getJSONObject("response")
        assertEquals("r1", resp.getString("request_id"))
        assertEquals("deny", resp.getJSONObject("response").getString("behavior"))
        assertTrue(resp.getJSONObject("response").getString("message").endsWith("keep it"))
        link.read("""{"type":"control_request","request_id":"r2","request":{"subtype":"can_use_tool","tool_name":"Read","input":{"file_path":"/a"}}}""")
        link.answer("r2", true, false, null)
        val allow = written.last().getJSONObject("response").getJSONObject("response")
        assertEquals("/a", allow.getJSONObject("updatedInput").getString("file_path"))
    }

    @Test fun claudeFailedTurn() {
        val link = ClaudeLink(write)
        assertEquals(
            listOf(LinkEvent.Done(error = "Not logged in · Please run /login")),
            link.read("""{"type":"result","subtype":"success","is_error":true,"result":"Not logged in · Please run /login"}"""),
        )
    }

    @Test fun acpModelChangeRequiresAnExplicitSelectAndConfirmation() {
        val link = AcpLink(write, "agy acp")
        val plain = acpSessionTelemetry(JSONObject("""{"model":"Alpha"}"""))!!
        assertEquals("Alpha", plain.model)
        assertNull(plain.modelMenu)
        val options = """{"type":"select","id":"engine","category":"model","currentValue":"a","options":[{"value":"a","name":"Alpha"},{"value":"b","name":"Beta"}]}"""
        val result = """{"sessionId":"sid","configOptions":[$options,{"id":"effort","currentValue":"low"}]}"""
        assertNull(acpSessionTelemetry(JSONObject(result.replace("select", "text")))!!.modelMenu)
        assertNull(acpSessionTelemetry(JSONObject(result.replace("name", "missing")))!!.modelMenu)
        link.open(null)
        link.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        val info = link.read("""{"jsonrpc":"2.0","id":2,"result":$result}""").filterIsInstance<LinkEvent.Telemetry>().single()
        assertEquals(listOf("Alpha", "Beta"), info.modelMenu!!.options.map { it.name })
        assertEquals("low", info.effort)
        assertTrue(link.setModel("engine", "b", 34L))
        val request = written.last()
        assertEquals("session/set_config_option", request.getString("method"))
        assertEquals("engine", request.getJSONObject("params").getString("configId"))
        assertEquals("b", request.getJSONObject("params").getString("value"))
        val denied = link.read("""{"jsonrpc":"2.0","id":${request.getInt("id")},"error":{"message":"unavailable"}}""")
        assertEquals(listOf(LinkEvent.Telemetry(modelRequest = 34L)), denied)
        assertTrue(link.setModel("engine", "b", 35L))
        val update = result.replace(""""currentValue":"a"""", """"currentValue":"b"""")
        val reply = link.read("""{"jsonrpc":"2.0","id":${written.last().getInt("id")},"result":$update}""").single() as LinkEvent.Telemetry
        assertEquals("Beta", reply.model)
        assertEquals(35L, reply.modelRequest)
        assertEquals("low", reply.effort)
    }

    @Test fun acpOpensPromptsAndAsks() {
        val link = AcpLink(write, "grok agent stdio")
        link.open(null)
        assertEquals("initialize", written.last().getString("method"))
        link.prompt("build it")
        assertEquals(1, written.size)
        assertTrue(link.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""").isEmpty())
        assertEquals("session/new", written.last().getString("method"))
        assertEquals(listOf(LinkEvent.Session("g1"), LinkEvent.Ready), link.read("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"g1"}}"""))
        val prompt = written.last()
        assertEquals("session/prompt", prompt.getString("method"))
        val text = prompt.getJSONObject("params").getJSONArray("prompt").getJSONObject(0).getString("text")
        assertTrue("the first prompt says how to talk", text.startsWith("($VOICE_PROMPT)") && text.endsWith("build it"))
        link.prompt("and again")
        assertEquals(prompt.toString(), written.last().toString())

        assertEquals(
            listOf(LinkEvent.Text("On it.")),
            link.read("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"g1","update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"On it."}}}}"""),
        )
        assertEquals(
            listOf(
                LinkEvent.Working,
                LinkEvent.Step(
                    Act(Act.Verb.Read, "p.png"),
                    emptyList(),
                    callId = "t1",
                    detail = "Read p.png",
                    location = "/root/p.png",
                ),
            ),
            link.read("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"g1","update":{"sessionUpdate":"tool_call","toolCallId":"t1","title":"Read p.png","kind":"read","locations":[{"path":"/root/p.png"}]}}}"""),
        )
        val ask =
            link.read(
                """{"jsonrpc":"2.0","id":7,"method":"session/request_permission","params":{"sessionId":"g1","toolCall":{"title":"rm","kind":"execute","rawInput":{"command":"rm -rf b"}},"options":[{"optionId":"a1","kind":"allow_once"},{"optionId":"a2","kind":"allow_always"},{"optionId":"r1","kind":"reject_once"}]}}""",
            ).single() as LinkEvent.Ask
        assertEquals(LinkEvent.Ask("p7", Act(Act.Verb.Run, "rm"), "rm -rf b", "Bash:rm"), ask)
        assertFalse("ACP can't take words with a refusal", link.answer("p7", true, true, null))
        assertEquals(7, written.last().getInt("id"))
        assertEquals("a2", written.last().getJSONObject("result").getJSONObject("outcome").getString("optionId"))

        link.read("""{"jsonrpc":"2.0","id":8,"method":"fs/read_text_file","params":{}}""")
        assertEquals(-32601, written.last().getJSONObject("error").getInt("code"))

        assertEquals(listOf(LinkEvent.Done()), link.read("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"end_turn"}}"""))
        assertEquals("and again", written.last().getJSONObject("params").getJSONArray("prompt").getJSONObject(0).getString("text"))
    }

    @Test fun thinkingIsWork() {
        assertEquals(
            listOf(LinkEvent.Thinking),
            AcpLink(write, "grok agent stdio").read(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"g1","update":{"sessionUpdate":"agent_thought_chunk","content":{"type":"text","text":"Hmm"}}}}""",
            ),
        )
        assertEquals(
            listOf(LinkEvent.Thinking),
            ClaudeLink(write).read(
                """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Hmm"}},"parent_tool_use_id":null}""",
            ),
        )
    }

    @Test fun acpAsksAboutAnEditNamedInItsDiff() {
        val link = AcpLink(write, "hermes-acp")
        // Hermes 0.23.1: no locations, the path in rawInput.arguments and in the diff, and a title of its own.
        val ask =
            link.read(
                """{"jsonrpc":"2.0","id":0,"method":"session/request_permission","params":{"options":[{"kind":"allow_once","name":"Allow once","optionId":"allow_once"},{"kind":"reject_once","name":"Deny","optionId":"deny"}],"sessionId":"h1","toolCall":{"content":[{"newText":"hello\n","path":"/tmp/eval/AGENTS.md","type":"diff"}],"kind":"edit","rawInput":{"tool":"write_file","arguments":{"path":"/tmp/eval/AGENTS.md","content":"hello\n"}},"status":"pending","title":"Approve edit: /tmp/eval/AGENTS.md","toolCallId":"edit-approval-1"}}}""",
            ).single() as LinkEvent.Ask
        assertEquals(LinkEvent.Ask("p0", Act(Act.Verb.Edit, "AGENTS.md"), "/tmp/eval/AGENTS.md", "acp:edit", callId = "edit-approval-1"), ask)
    }

    @Test fun acpAsksTheUserAQuestion() {
        val link = AcpLink(write, "hermes-acp")
        link.open(null)
        // Forms are offered: without them Hermes asks as a permission request with its choices as "allow" options.
        assertTrue(written.last().getJSONObject("params").getJSONObject("clientCapabilities").getJSONObject("elicitation").has("form"))
        // Hermes's clarify tool (acp_adapter/elicitation.py build_clarify_elicitation).
        val question =
            link.read(
                """{"jsonrpc":"2.0","id":4,"method":"elicitation/create","params":{"sessionId":"h1","mode":"form","message":"Which theme?","requestedSchema":{"type":"object","properties":{"answer":{"type":"string","enum":["Nord (Recommended)","Gruvbox"]}},"required":["answer"]}}}""",
            )
        assertEquals(listOf(LinkEvent.Question("q4", "Which theme?", listOf("Nord (Recommended)", "Gruvbox"))), question)
        link.answerQuestion("q4", "the dark one")
        assertEquals(4, written.last().getInt("id"))
        val result = written.last().getJSONObject("result")
        assertEquals("accept", result.getString("action"))
        assertEquals("the dark one", result.getJSONObject("content").getString("answer"))

        link.read(
            """{"jsonrpc":"2.0","id":5,"method":"elicitation/create","params":{"sessionId":"h1","mode":"form","message":"Which?","requestedSchema":{"type":"object","properties":{"answer":{"type":"array","items":{"type":"string","enum":["a","b"]}}}}}}""",
        )
        link.answerQuestion("q5", "a")
        assertEquals("a", written.last().getJSONObject("result").getJSONObject("content").getJSONArray("answer").getString(0))
        assertEquals(listOf(LinkEvent.Question("q6", "Name?", emptyList())), link.read("""{"jsonrpc":"2.0","id":6,"method":"elicitation/create","params":{"message":"Name?","requestedSchema":{"properties":{"name":{"type":"string"}}}}}"""))
        link.answerQuestion("q6", null)
        assertEquals("decline", written.last().getJSONObject("result").getString("action"))

        assertTrue(
            link.read("""{"jsonrpc":"2.0","id":7,"method":"elicitation/create","params":{"message":"Sign up","requestedSchema":{"properties":{"a":{"type":"string"},"b":{"type":"string"}}}}}""").isEmpty(),
        )
        assertEquals(7, written.last().getInt("id"))
        assertEquals("decline", written.last().getJSONObject("result").getString("action"))
    }

    @Test fun acpDropsCopilotsFileNotice() {
        val link = AcpLink(write, "copilot --acp")
        fun chunk(text: String) = link.read(JSONObject().put("jsonrpc", "2.0").put("method", "session/update").put("params", JSONObject().put("update", JSONObject().put("sessionUpdate", "agent_message_chunk").put("content", JSONObject().put("type", "text").put("text", text)))).toString())
        assertTrue(chunk("Info: /root/work/voicetest.txt").isEmpty())
        assertEquals(listOf(LinkEvent.Text("Info: the file is ready.")), chunk("Info: the file is ready."))
        assertEquals(listOf(LinkEvent.Text("I created it.")), chunk("I created it."))
    }

    @Test fun acpStartupDeadlineReleasesQueuedQuestionsButNeverExpiresAnActiveTurn() {
        for (resume in listOf(null, "prior")) {
            val link = AcpLink(write, "agy --acp")
            val deadlines = RequestDeadlines(link)
            link.open(resume)
            link.prompt("queued")
            assertEquals(1, deadlines.pending.size)
            link.read("""{"id":1,"result":{}}""")
            deadlines.expire()
            assertEquals(listOf(if (resume == null) "session/new" else "session/load"), deadlines.timedOut)
            assertTrue(link.read("""{"id":2,"result":{"sessionId":"late"}}""").isEmpty())
            assertFalse(written.any { it.getString("method") == "session/prompt" })
        }
        val link = AcpLink(write, "agy --acp")
        val deadlines = RequestDeadlines(link)
        link.open(null)
        link.prompt("long running")
        link.read("""{"id":1,"result":{}}""")
        link.read("""{"id":2,"result":{"sessionId":"ok"}}""")
        assertTrue(deadlines.pending.isEmpty())
        assertEquals("session/prompt", written.last().getString("method"))
    }

    @Test fun acpInitializeCanTimeOutOrBeClosed() {
        val link = AcpLink(write, "agy --acp")
        val deadlines = RequestDeadlines(link)
        link.open(null)
        deadlines.expire()
        assertEquals(listOf("initialize"), deadlines.timedOut)
        link.open(null)
        link.stopPendingRequests()
        assertTrue(deadlines.pending.isEmpty())
    }

    @Test fun acpResumesOrStartsOver() {
        val link = AcpLink(write, "grok agent stdio")
        link.open("old")
        link.read("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        assertEquals("session/load", written.last().getString("method"))
        assertTrue(
            link.read("""{"jsonrpc":"2.0","method":"session/update","params":{"update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"old"}}}}""").isEmpty(),
        )
        assertEquals(listOf(LinkEvent.ResumeFailed), link.read("""{"jsonrpc":"2.0","id":2,"error":{"code":-32002,"message":"not found"}}"""))
        assertEquals("session/new", written.last().getString("method"))
    }

    @Test fun codexStreamsATurnAndAsks() {
        val link = CodexLink(write)
        link.open(null)
        assertEquals("initialize", written.last().getString("method"))
        assertFalse(written.last().has("jsonrpc"))
        link.read("""{"id":1,"result":{"userAgent":"codex"}}""")
        assertEquals("initialized", written[written.size - 2].getString("method"))
        val start = written.last()
        assertEquals("thread/start", start.getString("method"))
        assertEquals("untrusted", start.getJSONObject("params").getString("approvalPolicy"))
        assertEquals(VOICE_PROMPT, start.getJSONObject("params").getString("developerInstructions"))
        link.prompt("hi")
        assertEquals("thread/start", written.last().getString("method"))
        assertEquals(listOf(LinkEvent.Session("t1"), LinkEvent.Ready), link.read("""{"id":2,"result":{"thread":{"id":"t1"}}}"""))
        val turn = written.last()
        assertEquals("turn/start", turn.getString("method"))
        assertEquals("hi", turn.getJSONObject("params").getJSONArray("input").getJSONObject(0).getString("text"))
        link.read("""{"id":3,"result":{"turn":{"id":"u1","status":"inProgress"}}}""")

        val events =
            listOf(
                """{"method":"item/agentMessage/delta","params":{"threadId":"t1","turnId":"u1","itemId":"m1","delta":"Looking."}}""",
                """{"method":"item/started","params":{"threadId":"t1","turnId":"u1","item":{"type":"commandExecution","id":"c1","command":"/bin/bash -lc 'cat notes.md'","commandActions":[{"type":"read","command":"cat notes.md","name":"notes.md","path":"/root/notes.md"}]}}}""",
                """{"method":"item/started","params":{"threadId":"t1","turnId":"u1","item":{"type":"reasoning","id":"r1"}}}""",
                """{"method":"item/started","params":{"threadId":"t1","turnId":"u1","item":{"type":"commandExecution","id":"c2","command":"/bin/bash -lc 'rm -rf build && make'","commandActions":[{"type":"unknown","command":"rm -rf build && make"}]}}}""",
                """{"id":0,"method":"item/commandExecution/requestApproval","params":{"threadId":"t1","turnId":"u1","itemId":"c2","command":"/bin/bash -lc 'rm -rf build && make'"}}""",
                """{"method":"item/agentMessage/delta","params":{"threadId":"t1","turnId":"u1","itemId":"m2","delta":"Done."}}""",
            ).flatMap(link::read)
        assertEquals(
            listOf(
                LinkEvent.Text("Looking."),
                LinkEvent.Working,
                LinkEvent.Step(
                    Act(Act.Verb.Read, "notes.md"),
                    callId = "c1",
                    detail = "cat notes.md",
                    inputJson = """{"command":"cat notes.md"}""",
                    location = "/root/notes.md",
                ),
                LinkEvent.Working,
                LinkEvent.Step(
                    Act(Act.Verb.Run, "rm -rf build && make"),
                    callId = "c2",
                    detail = "rm -rf build && make",
                    inputJson = """{"command":"rm -rf build && make"}""",
                ),
                LinkEvent.Ask("c0", Act(Act.Verb.Run, "rm -rf build && make"), "rm -rf build && make", Steps.commandKey("rm -rf build && make")),
                LinkEvent.Text("\n\nDone."),
            ),
            events,
        )
        assertFalse(link.answer("c0", allow = true, always = true, instead = null))
        assertEquals(0, written.last().getInt("id"))
        assertEquals("acceptForSession", written.last().getJSONObject("result").getString("decision"))
        link.read("""{"id":1,"method":"item/tool/requestUserInput","params":{}}""")
        assertEquals(-32601, written.last().getJSONObject("error").getInt("code"))

        link.prompt("again")
        assertEquals("item/tool/requestUserInput isn't supported", written.last().getJSONObject("error").getString("message"))
        link.cancel()
        assertEquals("turn/interrupt", written.last().getString("method"))
        assertEquals("u1", written.last().getJSONObject("params").getString("turnId"))
        assertEquals(
            listOf(LinkEvent.Done(cancelled = true)),
            link.read("""{"method":"turn/completed","params":{"threadId":"t1","turn":{"id":"u1","status":"interrupted","error":null}}}"""),
        )
        assertEquals("turn/interrupt", written.last().getString("method"))
    }

    @Test fun codexResumesWithoutDownloadingTurns() {
        val link = CodexLink(write)
        link.open("saved-thread")
        link.prompt("continue here")
        link.read("""{"id":1,"result":{}}""")

        val resume = written.last()
        assertEquals("thread/resume", resume.getString("method"))
        assertEquals("saved-thread", resume.getJSONObject("params").getString("threadId"))
        assertTrue("resume must exclude turn history", resume.getJSONObject("params").optBoolean("excludeTurns"))

        assertEquals(listOf(LinkEvent.Ready), link.read("""{"id":2,"result":{"thread":{"id":"saved-thread","turns":[]}}}"""))
        val turn = written.last()
        assertEquals("turn/start", turn.getString("method"))
        assertEquals("saved-thread", turn.getJSONObject("params").getString("threadId"))
        assertEquals("continue here", turn.getJSONObject("params").getJSONArray("input").getJSONObject(0).getString("text"))
    }

    @Test fun codexExpiresUnansweredResumeAndIgnoresLateResponse() {
        val link = CodexLink(write)
        val deadlines = RequestDeadlines(link)
        link.open("saved-thread")
        assertEquals(1, deadlines.pending.size)
        val initialize = deadlines.pending.single()

        link.read("""{"id":1,"result":{}}""")
        assertEquals(1, deadlines.pending.size)
        assertFalse(initialize in deadlines.pending)
        link.prompt("continue here")
        deadlines.expire()

        assertEquals(listOf("thread/resume"), deadlines.timedOut)
        assertTrue(link.read("""{"id":2,"result":{"thread":{"id":"saved-thread"}}}""").isEmpty())
        assertEquals("thread/resume", written.last().getString("method"))
    }

    @Test fun codexCancelsDeadlineWhenTurnIsAccepted() {
        val link = CodexLink(write)
        val deadlines = RequestDeadlines(link)
        link.open(null)
        link.read("""{"id":1,"result":{}}""")
        link.read("""{"id":2,"result":{"thread":{"id":"t1"}}}""")
        assertTrue(deadlines.pending.isEmpty())

        link.prompt("take your time")
        assertEquals(1, deadlines.pending.size)
        val turnStart = deadlines.pending.single()
        link.read("""{"id":3,"result":{"turn":{"id":"u1"}}}""")

        assertTrue(deadlines.pending.isEmpty())
        turnStart.run()
        assertTrue(deadlines.timedOut.isEmpty())
    }

    private class RequestDeadlines(link: RpcLink) {
        val pending = mutableSetOf<Runnable>()
        val timedOut = mutableListOf<String>()

        init {
            link.watchRequests(
                schedule = { delay, task ->
                    assertEquals(60_000L, delay)
                    pending.add(task)
                    val cancel: () -> Unit = { pending.remove(task) }
                    cancel
                },
                onTimeout = { timedOut += it },
            )
        }

        fun expire() {
            val task = pending.single()
            pending.remove(task)
            task.run()
        }
    }

    @Test fun codexFailsResumesAndRetries() {
        val link = CodexLink(write)
        link.open("old")
        link.read("""{"id":1,"result":{}}""")
        assertEquals("thread/resume", written.last().getString("method"))
        assertEquals("old", written.last().getJSONObject("params").getString("threadId"))
        assertEquals(listOf(LinkEvent.ResumeFailed), link.read("""{"id":2,"error":{"code":-32600,"message":"no rollout found"}}"""))
        assertEquals("thread/start", written.last().getString("method"))
        link.read("""{"id":3,"result":{"thread":{"id":"t2"}}}""")
        link.prompt("hi")
        link.read("""{"id":4,"result":{"turn":{"id":"u1"}}}""")
        assertEquals(
            listOf(LinkEvent.Retrying("stream disconnected")),
            link.read("""{"method":"error","params":{"error":{"message":"stream disconnected"},"willRetry":true,"threadId":"t2","turnId":"u1"}}"""),
        )
        assertTrue(link.read("""{"method":"error","params":{"error":{"message":"401"},"willRetry":false,"threadId":"t2","turnId":"u1"}}""").isEmpty())
        assertEquals(
            listOf(LinkEvent.Done(error = "Not logged in")),
            link.read("""{"method":"turn/completed","params":{"threadId":"t2","turn":{"id":"u1","status":"failed","error":{"message":"Not logged in"}}}}"""),
        )
        assertEquals("ls -la", CodexLink.unwrap("/bin/bash -lc 'ls -la'"))
        assertEquals("echo \"a b\"", CodexLink.unwrap("bash -c 'echo \"a b\"'"))
        assertEquals("git status", CodexLink.unwrap("git status"))
    }

    @Test fun ompsErrorDetailsAndCommandTitle() {
        val link = AcpLink(write, "omp acp")
        link.open(null)
        link.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        link.read("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"s1"}}""")
        link.prompt("hi")
        val call = """{"kind":"execute","title":"${'$'} ls -la","rawInput":{"command":"ls -la","cwd":"/root"}}"""
        val evs = link.read("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"tool_call",${call.drop(1)}}}""")
        assertEquals(2, evs.size)
        assertEquals(LinkEvent.Working, evs[0])
        val step = evs[1] as LinkEvent.Step
        assertEquals(Act(Act.Verb.Run, "ls -la"), step.act)
        assertEquals("ls -la", step.detail)
        val raw = JSONObject(step.inputJson!!)
        assertEquals("ls -la", raw.getString("command"))
        assertEquals("/root", raw.getString("cwd"))
        assertEquals(
            listOf(LinkEvent.Done(error = "No model selected. Use /login, set an API key environment variable.")),
            link.read(
                """{"jsonrpc":"2.0","id":3,"error":{"code":-32603,"message":"Internal error","data":{"details":"No model selected.\n\nUse /login, set an API key environment variable."}}}""",
            ),
        )
    }

    @Test fun piStreamsATurnOneAtATime() {
        val link = PiLink(write)
        assertEquals(listOf(LinkEvent.Ready), link.open(null))
        link.prompt("list files")
        link.prompt("and then?")
        // The second waits: Pi refuses a prompt while it works.
        assertEquals(listOf("prompt"), written.map { it.getString("type") })
        assertEquals("list files", written.last().getString("message"))
        val events =
            listOf(
                """{"id":"v1","type":"response","command":"prompt","success":true,"data":{"disposition":"started"}}""",
                """{"type":"message_update","assistantMessageEvent":{"type":"thinking_delta","contentIndex":0,"delta":"hmm"}}""",
                """{"type":"tool_execution_start","toolCallId":"c1","toolName":"bash","args":{"command":"ls"}}""",
                """{"type":"tool_execution_start","toolCallId":"c2","toolName":"read","args":{"path":"w/a.png"}}""",
                """{"type":"message_update","assistantMessageEvent":{"type":"text_delta","contentIndex":1,"delta":"One file."}}""",
                """{"type":"message_end","message":{"role":"assistant","content":[],"stopReason":"stop"}}""",
                """{"type":"agent_settled","aborted":false}""",
            ).flatMap(link::read)
        assertEquals(
            listOf(
                LinkEvent.Working,
                LinkEvent.Step(
                    Act(Act.Verb.Run, "ls"),
                    callId = "c1",
                    detail = "ls",
                    inputJson = """{"command":"ls"}""",
                ),
                LinkEvent.Working,
                LinkEvent.Step(
                    Act(Act.Verb.Read, "a.png"),
                    emptyList(),
                    callId = "c2",
                    detail = "w/a.png",
                    inputJson = """{"path":"w/a.png"}""",
                    location = "/root/w/a.png",
                ),
                LinkEvent.Text("One file."),
                LinkEvent.Done(),
            ),
            events,
        )
        assertEquals(listOf("get_state", "prompt"), written.drop(1).map { it.getString("type") })
        assertEquals("and then?", written.last().getString("message"))
        assertEquals(
            listOf(LinkEvent.Session("/root/.pi/agent/sessions/x/s.jsonl")),
            link.read("""{"id":"v2","type":"response","command":"get_state","success":true,"data":{"sessionFile":"/root/.pi/agent/sessions/x/s.jsonl","messageCount":4}}"""),
        )
        link.cancel()
        assertEquals("abort", written.last().getString("type"))
        assertEquals(listOf(LinkEvent.Done(cancelled = true)), link.read("""{"type":"agent_settled","aborted":true}"""))
        link.read("""{"type":"extension_ui_request","id":"u1","method":"confirm","title":"Sure?"}""")
        assertTrue(written.last().getBoolean("cancelled"))
        assertFalse(link.answer("x", true, false, null))
    }

    @Test fun piFailsAndResumes() {
        val link = PiLink(write)
        link.open(null)
        link.prompt("hi")
        assertEquals(
            listOf(LinkEvent.Done(error = "No API key found for the selected model.")),
            link.read("""{"id":"v1","type":"response","command":"prompt","success":false,"error":"No API key found for the selected model.\n\nUse /login to log into a provider."}"""),
        )
        link.prompt("again")
        link.read("""{"id":"v3","type":"response","command":"prompt","success":true,"data":{"disposition":"started"}}""")
        link.read("""{"type":"message_end","message":{"role":"assistant","content":[],"stopReason":"error","errorMessage":"404: model not found"}}""")
        assertEquals(listOf(LinkEvent.Retrying("529 overloaded")), link.read("""{"type":"auto_retry_start","attempt":1,"errorMessage":"529 overloaded"}"""))
        assertEquals(listOf(LinkEvent.Done(error = "404: model not found")), link.read("""{"type":"agent_settled","aborted":false}"""))

        written.clear()
        val resumed = PiLink(write)
        assertTrue(resumed.open("/s/old.jsonl").isEmpty())
        assertEquals("/s/old.jsonl", written.single().getString("sessionPath"))
        assertTrue(resumed.read("""{"id":"v1","type":"response","command":"switch_session","success":true,"data":{"cancelled":false}}""").isEmpty())
        assertEquals(
            listOf(LinkEvent.ResumeFailed, LinkEvent.Ready),
            resumed.read("""{"id":"v2","type":"response","command":"get_state","success":true,"data":{"messageCount":0}}"""),
        )
        val failed = PiLink(write)
        failed.open("/nope/x.jsonl")
        assertEquals(
            listOf(LinkEvent.ResumeFailed, LinkEvent.Ready),
            failed.read("""{"id":"v1","type":"response","command":"switch_session","success":false,"error":"ENOENT"}"""),
        )
    }

    @Test fun alwaysCoversEachProgram() {
        val always = setOf(Steps.alwaysKey("Bash", "cd ~/w && curl -s x | head -c 3; echo"))
        assertEquals(setOf("cd", "curl", "head", "echo"), Steps.programs("cd ~/w && curl -s x | head -c 3; echo"))
        assertTrue(Steps.covered(Steps.alwaysKey("Bash", "curl y | head"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "cd w && rm -rf build"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "FOO=1 cd x; echo $(whoami)"), always))
    }

    @Test fun composeVoicePromptAppendsNonBlankUserRulesAndReachesAgy() {
        assertEquals(VOICE_PROMPT, composeVoicePrompt(VOICE_PROMPT, null))
        assertEquals(VOICE_PROMPT, composeVoicePrompt(VOICE_PROMPT, "   "))
        val combined = composeVoicePrompt(VOICE_PROMPT, "Отвечай на ты.")
        assertEquals("$VOICE_PROMPT\n\nДополнительные правила пользователя:\nОтвечай на ты.", combined)
        assertTrue(VOICE_PROMPT.contains("ома лаунчер"))
        assertTrue(VOICE_PROMPT.contains("без слопа"))
        assertFalse(VOICE_PROMPT.contains("проговаривай числа"))

        val agy = voiceLink("agy", write, combined)!!
        agy.open(null)
        agy.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        agy.read("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"s-agy"}}""")
        written.clear()
        agy.prompt("проверь батарею")
        val sentText = written.single().getJSONObject("params").getJSONArray("prompt").getJSONObject(0).getString("text")
        assertTrue(sentText.startsWith("($combined)\n\nпроверь батарею"))
    }

    @Test fun claudeCodexAndAcpEmitTelemetryOnlyWhenPresent() {
        val claude = ClaudeLink(write)
        val initEvs = claude.read("""{"type":"system","subtype":"init","model":"claude-opus-4-6"}""")
        assertTrue(initEvs.any { it is LinkEvent.Telemetry && it.model == "claude-opus-4-6" })
        val resEvs = claude.read("""{"type":"result","subtype":"success","is_error":false,"usage":{"input_tokens":40000,"output_tokens":10000}}""")
        assertTrue(resEvs.any { it is LinkEvent.Telemetry && it.contextPercent == 25 })

        val acp = AcpLink(write, "agy acp")
        acp.open(null)
        acp.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        val newEvs = acp.read("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"s1","models":{"currentModelId":"gemini-2.5-pro"}}}""")
        assertTrue(newEvs.any { it is LinkEvent.Telemetry && it.model == "gemini-2.5-pro" })
        val usageEvs = acp.read("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"usage_update","used":64000,"size":100000}}}""")
        assertEquals(listOf(LinkEvent.Telemetry(contextPercent = 64, contextUsedTokens = 64_000L, contextWindowTokens = 100_000L)), usageEvs)

        val infoEvs = acp.read("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"session_info_update","title":"Проверка Репозитория"}}}""")
        assertEquals(listOf(LinkEvent.Telemetry(sessionTitle = "Проверка Репозитория")), infoEvs)

        val codex = CodexLink(write)
        codex.open(null)
        codex.read("""{"id":1,"result":{}}""")
        val startEvs = codex.read("""{"id":2,"result":{"thread":{"id":"t1","model":"gpt-5.4"}}}""")
        assertTrue(startEvs.any { it is LinkEvent.Telemetry && it.model == "gpt-5.4" })
        val tokEvs = codex.read("""{"method":"thread/tokenUsage/updated","params":{"tokenUsage":{"total":{"totalTokens":80000},"modelContextWindow":200000}}}""")
        assertEquals(listOf(LinkEvent.Telemetry(contextPercent = 40, contextUsedTokens = 80_000L, contextWindowTokens = 200_000L)), tokEvs)

        assertEquals("${Proot.GUEST_HOME}/${WidgetEngine.GUEST_DIR}", effectiveCwd("opencode"))
        assertEquals(Proot.GUEST_HOME, effectiveCwd("agy"))
    }

    @Test fun readGitBranchParsesSymbolicAndDetachedHead() {
        val dir = createTempDirectory().toFile()
        try {
            assertNull(readGitBranch(dir))
            File(dir, ".git").mkdirs()
            File(dir, ".git/HEAD").writeText("ref: refs/heads/custom-design\n")
            assertEquals("custom-design", readGitBranch(dir))
            File(dir, ".git/HEAD").writeText("248ac183deadbeef\n")
            assertEquals("248ac18", readGitBranch(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun parsesPlanUpdatesFromAcpClaudeAndCodex() {
        val acp = AcpLink(write = {}, serve = "agy acp")
        val acpPlan =
            acp.read(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"plan","entries":[{"content":"Scan files","status":"completed"},{"content":"Build APK","status":"in_progress"},{"content":"Install","status":"pending"}]}}}""",
            ).filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(3, acpPlan.steps.size)
        assertEquals(PlanStepStatus.Completed, acpPlan.steps[0].status)
        assertEquals(PlanStepStatus.InProgress, acpPlan.steps[1].status)
        assertEquals(PlanStepStatus.Pending, acpPlan.steps[2].status)

        val claude = ClaudeLink(write = {})
        val claudePlan =
            claude.read(
                """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"tu-1","name":"TodoWrite","input":{"todos":[{"content":"Parse plan","status":"completed"},{"content":"Render stepper","status":"in_progress","activeForm":"Rendering stepper"}]}}]}}""",
            ).filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(2, claudePlan.steps.size)
        assertEquals("Render stepper", claudePlan.steps[1].label)
        assertEquals("Rendering stepper", claudePlan.steps[1].detail)

        val codex = CodexLink(write = {})
        val codexPlan =
            codex.read(
                """{"method":"turn/plan/updated","params":{"plan":[{"step":"Check logs","status":"completed"},{"step":"Patch bug","status":"inProgress"}]}}""",
            ).filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(2, codexPlan.steps.size)
        assertEquals(PlanStepStatus.Completed, codexPlan.steps[0].status)
        assertEquals(PlanStepStatus.InProgress, codexPlan.steps[1].status)
    }

    @Test fun agyDrainsBothRequestsExactlyOnceEvenWhenTheCorrectionFails() {
        for (first in listOf(true, false)) for (reject in listOf(true, false)) {
            val link = AcpLink(write, "agy acp")
            val corrections = mutableListOf<String>()
            link.writeCorrection = { id, line -> corrections += id; write(line) }
            link.open(null)
            link.read("""{"id":1,"result":{"protocolVersion":1}}""")
            link.read("""{"id":2,"result":{"sessionId":"sid"}}""")
            link.prompt("task")
            val a = written.last().getInt("id")
            assertTrue(link.correctionReady)
            assertTrue(link.correct("q", "LIME"))
            assertFalse(link.correctionReady)
            assertFalse(link.correct("q2", "BLUE"))
            assertEquals(listOf("q"), corrections)
            assertEquals("sid", written.last().getJSONObject("params").getString("sessionId"))
            val b = written.last().getInt("id")
            val ok = """"result":{"stopReason":"end_turn"}"""
            val edit = if (reject) """"error":{"message":"no"}""" else ok
            val replies = listOf("""{"id":$a,$ok}""", """{"id":$b,$edit}""")
            val early = link.read(replies[if (first) 0 else 1])
            assertTrue(early.none { it is LinkEvent.Done })
            val all = early + link.read(replies[if (first) 1 else 0])
            assertEquals(LinkEvent.Done(), all.filterIsInstance<LinkEvent.Done>().single())
            assertEquals(LinkEvent.Correction("q", if (reject) CorrectionResult.Refused else CorrectionResult.Accepted),
                all.filterIsInstance<LinkEvent.Correction>().single())
        }
    }

    @Test fun codexCorrectionRequiresTheRightTurnAndBothConfirmationsInEitherOrder() {
        for (echoFirst in listOf(false, true)) {
            val out = mutableListOf<String>()
            val link = CodexLink({ out += it })
            link.open(null)
            link.read("""{"id":1,"result":{}}""")
            link.read("""{"id":2,"result":{"thread":{"id":"t"}}}""")
            link.prompt("first")
            fun requestId() = org.json.JSONObject(out.last()).getInt("id")
        assertFalse(link.correctionReady)
            link.read("""{"id":${requestId()},"result":{"turn":{"id":"live"}}}""")
        assertTrue(link.correctionReady)
            val corrections = mutableListOf<String>()
            link.writeCorrection = { id, line -> corrections += id; out += line }
            assertTrue(link.correct("q1", "second"))
            assertFalse(link.correct("q2", "second"))
            assertEquals(listOf("q1"), corrections)
            val ack = """{"id":${requestId()},"result":{"turnId":"live"}}"""
            fun echo(turn: String) = """{"method":"item/completed","params":{"threadId":"t","turnId":"$turn","item":{"type":"userMessage","content":[{"type":"text","text":"second"}]}}}"""
            assertTrue(link.read(echo("old")).none { it is LinkEvent.Correction })
            val (a, b) = if (echoFirst) echo("live") to ack else ack to echo("live")
            assertTrue(link.read(a).none { it is LinkEvent.Correction })
            assertEquals(listOf(LinkEvent.Correction("q1", CorrectionResult.Accepted)), link.read(b).filterIsInstance<LinkEvent.Correction>())
            assertTrue(link.read(echo("live")).none { it is LinkEvent.Correction })
            assertFalse(out.any { "turn/interrupt" in it })
        }
    }

    @Test fun missingCorrectionReceiptCannotKeepTheNextCodexTurnWaiting() {
        val out = mutableListOf<String>()
        val link = CodexLink({ out += it })
        fun lastId() = org.json.JSONObject(out.last()).getInt("id")
        link.open(null)
        link.read("""{"id":1,"result":{}}""")
        link.read("""{"id":2,"result":{"thread":{"id":"t"}}}""")
        link.prompt("first")
        link.read("""{"id":${lastId()},"result":{"turn":{"id":"a"}}}""")
        assertTrue(link.correct("one", "second"))
        val late = lastId()
        val end = link.read("""{"method":"turn/completed","params":{"threadId":"t","turn":{"id":"a","status":"completed"}}}""")
        assertEquals(LinkEvent.Correction("one", CorrectionResult.Unknown), end.first())
        assertTrue(end.last() is LinkEvent.Done)
        link.prompt("next")
        assertEquals("turn/start", org.json.JSONObject(out.last()).getString("method"))
        link.read("""{"id":${lastId()},"result":{"turn":{"id":"b"}}}""")
        assertTrue(link.correct("two", "second"))
        assertTrue(link.read("""{"id":$late,"result":{"turnId":"a"}}""").isEmpty())
        assertFalse(link.correct("three", "third"))
    }

    @Test fun codexSteersActiveTurnAndClaudeAcpDecline() {
        val out = mutableListOf<String>()
        val codex = CodexLink({ out += it })
        codex.open(null)
        codex.read("""{"id":1,"result":{}}""")
        codex.read("""{"id":2,"result":{"thread":{"id":"t1"}}}""")
        assertFalse(codex.steer("уточни"))
        codex.prompt("сделай")
        val startId = org.json.JSONObject(out.last()).getInt("id")
        codex.read("""{"id":$startId,"result":{"turn":{"id":"tu-1"}}}""")
        assertTrue(codex.steer("уточни"))
        val steer = org.json.JSONObject(out.last())
        assertEquals("turn/steer", steer.getString("method"))
        assertEquals("tu-1", steer.getJSONObject("params").getString("expectedTurnId"))
        assertEquals("t1", steer.getJSONObject("params").getString("threadId"))
        val failed = codex.read("""{"id":${steer.getInt("id")},"error":{"message":"no"}}""")
        assertEquals(listOf(LinkEvent.SteerFailed("уточни")), failed)

        assertFalse(AcpLink(write = {}, serve = "agy acp").steer("x"))
        assertFalse(ClaudeLink(write = {}).steer("x"))
    }

    @Test fun filtersWorkingToolPhotosInAcpAndCodexWhileKeepingBuiltinPreview() {
        val acp = AcpLink(write = {}, serve = "agy acp")
        val emittedImages = mutableListOf<String>()
        for (i in 1..45) {
            val path = "/sdcard/DCIM/Camera/IMG_$i.jpg"
            val start =
                acp.read(
                    """{"method":"session/update","params":{"update":{"sessionUpdate":"tool_call","toolCallId":"c$i","kind":"read","title":"Read IMG_$i.jpg","rawInput":{"file_path":"$path"}}}}""",
                )
            val update =
                acp.read(
                    """{"method":"session/update","params":{"update":{"sessionUpdate":"tool_call_update","toolCallId":"c$i","status":"completed","locations":[{"path":"$path"}]}}}""",
                )
            emittedImages += start.filterIsInstance<LinkEvent.Step>().flatMap { it.images }
            emittedImages += update.filterIsInstance<LinkEvent.StepUpdate>().flatMap { it.images }
        }
        assertTrue(emittedImages.isEmpty())

        val previewPath = "/root/.config/omalauncher/widgets/.preview/50-memory.owl.png"
        val previewStep =
            acp.read(
                """{"method":"session/update","params":{"update":{"sessionUpdate":"tool_call","toolCallId":"prev","kind":"read","title":"Read preview","rawInput":{"file_path":"$previewPath"}}}}""",
            ).filterIsInstance<LinkEvent.Step>().single()
        assertEquals(listOf(previewPath), previewStep.images)

        val codex = CodexLink(write = {})
        val codexPhoto =
            codex.read(
                """{"method":"item/started","params":{"item":{"id":"iv1","type":"imageView","path":"/sdcard/DCIM/Camera/sneakers.jpg"}}}""",
            ).filterIsInstance<LinkEvent.Step>().single()
        assertTrue(codexPhoto.images.isEmpty())

        val codexPreview =
            codex.read(
                """{"method":"item/started","params":{"item":{"id":"iv2","type":"imageView","path":"$previewPath"}}}""",
            ).filterIsInstance<LinkEvent.Step>().single()
        assertEquals(listOf(previewPath), codexPreview.images)
    }

    @Test fun parsesAgyUpdateStepsToolCallWithoutNoisySteps() {
        val acp = AcpLink(write = {}, serve = "agy acp")
        val started =
            acp.read(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"tool_call","toolCallId":"call_1","name":"update_steps","kind":"other","title":"Run update_steps","rawInput":{"steps":[{"title":"Read code","status":"done"},{"title":"Patch parser","status":"in_progress"},{"title":"Skip lint","status":"skipped"},{"title":"Deploy","status":"pending"}]}}}}""",
            )
        assertTrue(started.filterIsInstance<LinkEvent.Step>().isEmpty())
        val plan1 = started.filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(
            listOf(
                PlanStep("step-0", "Read code", PlanStepStatus.Completed),
                PlanStep("step-1", "Patch parser", PlanStepStatus.InProgress),
                PlanStep("step-2", "Skip lint", PlanStepStatus.Skipped),
                PlanStep("step-3", "Deploy", PlanStepStatus.Pending),
            ),
            plan1.steps,
        )

        val completed =
            acp.read(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"tool_call_update","toolCallId":"call_1","status":"completed"}}}""",
            )
        assertTrue(completed.isEmpty())

        val streamedStart =
            acp.read(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"tool_call","toolCallId":"call_2","name":"update_steps","title":"Run update_steps","rawInput":{}}}}""",
            )
        assertEquals(listOf(LinkEvent.Working), streamedStart)
        val streamedUpdate =
            acp.read(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"tool_call_update","toolCallId":"call_2","status":"completed","args":{"steps":[{"title":"Read code","status":"done"},{"title":"Patch parser","status":"failed"}]}}}}""",
            )
        assertTrue(streamedUpdate.filterIsInstance<LinkEvent.StepUpdate>().isEmpty())
        val plan2 = streamedUpdate.filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(PlanStepStatus.Failed, plan2.steps[1].status)

        val nonPlanTool =
            acp.read(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"tool_call","toolCallId":"call_3","name":"read_file","kind":"read","title":"Read plan.md","rawInput":{"path":"/root/plan.md","items":[{"title":"Not a plan","status":"done"}]}}}}""",
            )
        assertTrue(nonPlanTool.filterIsInstance<LinkEvent.PlanUpdate>().isEmpty())
        assertEquals(1, nonPlanTool.filterIsInstance<LinkEvent.Step>().size)

        val perm =
            acp.read(
                """{"jsonrpc":"2.0","id":7,"method":"session/request_permission","params":{"toolCall":{"name":"update_steps","kind":"other","title":"Run update_steps","rawInput":{}},"options":[{"optionId":"a","kind":"allow_once"}]}}""",
            ).filterIsInstance<LinkEvent.Ask>().single()
        assertEquals(Act.Verb.Plan, perm.act.verb)
    }

    @Test fun tracksClaudeTaskCreateRekeyUpdateDeleteAndAllowedTools() {
        val claude = ClaudeLink(write = {})
        val cmd = claude.command(null)
        for (tool in listOf("TodoWrite", "TaskCreate", "TaskUpdate", "TaskList", "TaskGet")) {
            assertTrue("expected $tool in $cmd", cmd.contains(tool))
        }

        val createEvents =
            claude.read(
                """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"tu-c1","name":"TaskCreate","input":{"subject":"Inspect protocol","activeForm":"Inspecting protocol"}}]}}""",
            )
        assertTrue(createEvents.filterIsInstance<LinkEvent.Step>().isEmpty())
        val createdPlan = createEvents.filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(listOf(PlanStep("1", "Inspect protocol", PlanStepStatus.Pending, "Inspecting protocol")), createdPlan.steps)

        val rekeyEvents =
            claude.read(
                """{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"tu-c1","content":"Task #42 created successfully: Inspect protocol"}]}}""",
            )
        assertTrue(rekeyEvents.filterIsInstance<LinkEvent.StepUpdate>().isEmpty())
        val rekeyedPlan = rekeyEvents.filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals("42", rekeyedPlan.steps.single().id)

        val secondCreate =
            claude.read(
                """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"tu-c2","name":"TaskCreate","input":{"subject":"Run tests"}}]}}""",
            ).filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(listOf("42", "43"), secondCreate.steps.map { it.id })

        val jsonRekey =
            claude.read(
                """{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"tu-c2","content":"{\"id\":\"99\"}"}]}}""",
            ).filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(listOf("42", "99"), jsonRekey.steps.map { it.id })

        val updated =
            claude.read(
                """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"tu-u1","name":"TaskUpdate","input":{"taskId":"42","status":"in_progress"}}]}}""",
            )
        assertTrue(updated.filterIsInstance<LinkEvent.Step>().isEmpty())
        assertEquals(PlanStepStatus.InProgress, updated.filterIsInstance<LinkEvent.PlanUpdate>().single().steps[0].status)

        val deleted =
            claude.read(
                """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"tu-u2","name":"TaskUpdate","input":{"taskId":"99","status":"deleted"}}]}}""",
            ).filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(listOf("42"), deleted.steps.map { it.id })

        val done =
            claude.read(
                """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"tu-u3","name":"TaskUpdate","input":{"taskId":"42","status":"completed"}}]}}""",
            ).filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(PlanStepStatus.Completed, done.steps.single().status)

        assertTrue(
            claude.read(
                """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"tu-list","name":"TaskList","input":{}}]}}""",
            ).isEmpty(),
        )
        assertTrue(
            claude.read(
                """{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"tu-list","content":"[]"}]}}""",
            ).isEmpty(),
        )

        claude.prompt("next task")
        val fresh =
            claude.read(
                """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"tu-c3","name":"TaskCreate","input":{"subject":"Fresh step"}}]}}""",
            ).filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(listOf(PlanStep("1", "Fresh step", PlanStepStatus.Pending)), fresh.steps)
    }

    @Test fun parsesCodexPlanEventsMarkdownAndToolCalls() {
        val codex = CodexLink(write = {})
        val withExplanation =
            codex.read(
                """{"method":"turn/plan/updated","params":{"explanation":"Checking build output","plan":[{"step":"Compile","status":"completed"},{"step":"Run unit tests","status":"inProgress"}]}}""",
            ).filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals("Checking build output", withExplanation.steps[1].detail)

        val legacyEvent =
            codex.read(
                """{"method":"codex/event/plan_update","params":{"msg":{"explanation":"Legacy format","plan":[{"step":"One","status":"completed"},{"step":"Two","status":"pending"}]}}}""",
            ).filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(2, legacyEvent.steps.size)
        assertEquals("Legacy format", legacyEvent.steps[0].detail)

        val mdCompleted =
            codex.read(
                """{"method":"item/completed","params":{"item":{"id":"plan-1","type":"plan","text":"- [x] Read logs\n- [ ] Fix crash\n- [-] Skip old path"}}}""",
            )
        assertTrue(mdCompleted.filterIsInstance<LinkEvent.StepUpdate>().isEmpty())
        val mdPlan = mdCompleted.filterIsInstance<LinkEvent.PlanUpdate>().single()
        assertEquals(
            listOf(
                PlanStep("step-0", "Read logs", PlanStepStatus.Completed),
                PlanStep("step-1", "Fix crash", PlanStepStatus.Pending),
                PlanStep("step-2", "Skip old path", PlanStepStatus.Skipped),
            ),
            mdPlan.steps,
        )

        val dynStart =
            codex.read(
                """{"method":"item/started","params":{"item":{"id":"dyn-1","type":"dynamicToolCall","tool":"update_plan","arguments":{"explanation":"Via tool","plan":[{"step":"A","status":"in_progress"}]}}}}""",
            )
        assertTrue(dynStart.filterIsInstance<LinkEvent.Step>().isEmpty())
        assertEquals("Via tool", dynStart.filterIsInstance<LinkEvent.PlanUpdate>().single().steps.single().detail)
        val dynEnd =
            codex.read(
                """{"method":"item/completed","params":{"item":{"id":"dyn-1","type":"dynamicToolCall","tool":"update_plan","status":"completed"}}}""",
            )
        assertTrue(dynEnd.filterIsInstance<LinkEvent.StepUpdate>().isEmpty())
    }
}
