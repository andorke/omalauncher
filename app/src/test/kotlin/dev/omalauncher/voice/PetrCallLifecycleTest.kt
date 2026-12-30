package dev.omalauncher.voice

import dev.omalauncher.assistant.AgentHubChatProvider
import dev.omalauncher.voice.live.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PetrCallLifecycleTest {
    @get:Rule val folder = TemporaryFolder()

    private fun hub() = AgentHub(
        listOf(AgentTabSpec("agy", "AGY", "acp", "/root"), AgentTabSpec("codex", "Codex", "rpc", "/root")),
        launcher = { _, _, _ -> error("The interactive agent must be left alone") },
    )

    @Test fun voiceUsesDeckLauncherWithoutResumingOrReplacingTheInteractiveSession() {
        val spec = AgentTabSpec("agy", "AGY", "acp", "/work")
        val fake = Fake()
        val requests = mutableListOf<AgentTabSpec>()
        val deck = AgentHub(listOf(spec), launcher = { incoming, resume, _ ->
            assertNull(resume)
            requests += incoming
            fake
        })
        val tab = requireNotNull(deck.activeTab)
        val origin = CallOrigin(tab)
        val config = CallAgentConfig("agy", origin.cwd, folder.newFolder(), folder.newFolder())
        tab.model = "current chat"
        tab.preferredEffort = "high"
        assertSame(fake, deck.openCallAgent(origin, config) {})
        assertEquals(spec.copy(call = config), requests.single())
        assertTrue(tab.transcript.isEmpty())
        assertNull(tab.handle)
        assertNull(deck.openCallAgent(origin, CallAgentConfig("codex", origin.cwd, folder.newFolder())) {})
        assertEquals(1, requests.size)
    }

    @Test fun callSelectsAgyModelAndOnlyThenItsSupportedEffort() {
        val sent = mutableListOf<JSONObject>()
        val link = CallAgentConfig("agy", "/work", folder.newFolder(), folder.newFolder()).link { sent += JSONObject(it) }
        fun session(id: Int, model: String, effort: String) = link.read(
            """{"jsonrpc":"2.0","id":$id,"result":{"sessionId":"own","configOptions":[
                {"id":"model","type":"select","currentValue":"$model","options":[{"value":"gemini-4-neon","name":"Neon"},{"value":"gemini-helium","name":"Helium"}]},
                {"id":"thought_level","type":"select","currentValue":"$effort","options":[{"value":"low","name":"Low"},{"value":"high","name":"High"}]}]}}"""
        )
        link.open(null)
        link.read("""{"id":1,"result":{"protocolVersion":1}}""")
        assertFalse(LinkEvent.Ready in session(2, "gemini-4-neon", "high"))
        assertEquals("gemini-helium", sent.last().getJSONObject("params").getString("value"))
        assertFalse(LinkEvent.Ready in session(3, "gemini-helium", "low"))
        assertEquals("thought_level", sent.last().getJSONObject("params").getString("configId"))
        assertEquals("high", sent.last().getJSONObject("params").getString("value"))
        assertTrue(LinkEvent.Ready in session(4, "gemini-helium", "high"))
        assertEquals(2, sent.count { it.optString("method") == "session/set_config_option" })
    }

    @Test fun fastCodexUsesVisibleCatalogueAndDoesNotForceUnsupportedEffort() {
        for (model in listOf("gpt-6.2-sol", "gpt-6-luna", "")) {
            val sent = mutableListOf<JSONObject>()
            val link = CallAgentConfig("codex", "/work", folder.newFolder(), folder.newFolder()).link { sent += JSONObject(it) }
            link.open(null)
            link.read("""{"id":1,"result":{}}""")
            assertEquals("model/list", sent.last().getString("method"))
            val body = when (model) {
                "gpt-6.2-sol" -> """{"data":[{"model":"gpt-6.2-sol","supportedReasoningEfforts":[{"reasoningEffort":"low"},{"reasoningEffort":"medium"}]}]}"""
                "gpt-6-luna" -> """{"data":[{"model":"gpt-6.2-sol","hidden":true},{"model":"gpt-6-luna","supportedReasoningEfforts":[{"reasoningEffort":"low"}]}]}"""
                else -> "{}"
            }
            link.read("""{"id":2,"result":$body}""")
            assertEquals("thread/start", sent.last().getString("method"))
            assertEquals(model, sent.last().getJSONObject("params").optString("model"))
            assertTrue(LinkEvent.Ready in link.read("""{"id":3,"result":{"thread":{"id":"call"}}}"""))
            link.prompt("goal")
            assertEquals(if (model == "gpt-6.2-sol") "medium" else "", sent.last().getJSONObject("params").optString("effort"))
            val schema = sent.last().getJSONObject("params").getJSONObject("outputSchema")
            assertFalse(schema.getBoolean("additionalProperties"))
            val statuses = schema.getJSONObject("properties").getJSONObject("status").getJSONArray("enum")
            assertTrue("submitted" in statuses.toString() && "unconfirmed" in statuses.toString())
            assertEquals("summary", schema.getJSONArray("required").getString(1))
            assertEquals(1, sent.count { it.optString("method") == "turn/start" })
        }
    }

    @Test fun combinedHeliumHighPresetWinsEvenIfLowAppearsFirst() {
        val sent = mutableListOf<JSONObject>()
        val link = CallAgentConfig("agy", "/work", folder.newFolder(), folder.newFolder()).link { sent += JSONObject(it) }
        link.open(null)
        link.read("""{"id":1,"result":{"protocolVersion":1}}""")
        fun config(id: Int, level: String) = link.read(
            """{"id":$id,"result":{"sessionId":"own","configOptions":[{"id":"model","type":"select","currentValue":"gemini-helium-$level",
            "options":[{"value":"gemini-helium-low","name":"Low"},{"value":"gemini-helium-high","name":"High"}]}]}}"""
        )
        assertFalse(LinkEvent.Ready in config(2, "low"))
        assertEquals("gemini-helium-high", sent.last().getJSONObject("params").getString("value"))
        assertTrue(LinkEvent.Ready in config(3, "high"))
        assertEquals(1, sent.count { it.optString("method") == "session/set_config_option" })
    }

    @Test fun aVoiceCandidateCannotStopGenerationOrTheTailOfAnAnswer() {
        for (created in listOf(false, true)) {
            val turns = CallTurns()
            turns.request()
            assertTrue(turns.takeResponse(false))
            if (created) assertTrue(turns.created("first"))
            assertTrue(turns.listen("owner"))
            assertTrue(turns.probe(true))
            if (!created) assertTrue(turns.created("first"))
            assertTrue(turns.accepts("first"))
            assertTrue(turns.committed("owner"))
            assertFalse(turns.takeResponse(false))
            assertTrue(turns.done("first"))
            assertFalse(turns.takeResponse(true))
            assertTrue(turns.takeResponse(false))
            assertFalse(turns.announcing)
        }
    }

    @Test fun overlapWaitsForPlaybackAndKeepsTheOriginalOrderAcrossLateTranscripts() {
        var clock = 0L
        val gate = PlaybackOverlap { clock }
        val released = mutableListOf<String>()
        fun drain() = gate.drain { id, decision, _ -> released.add("$id $decision") }
        gate.listen("echo", true)
        gate.hold("echo")
        gate.listen("choice", true)
        gate.hold("choice")
        gate.transcribed("choice", "Второй")
        gate.transcribed("choice", "придёт в среду")
        clock = 3200L
        gate.finished("Он придёт в среду.")
        assertFalse(drain())
        assertTrue(released.isEmpty())
        gate.transcribed("echo", "Придет, В среду!")
        assertTrue(drain())
        assertEquals(listOf("echo Echo", "choice Owner"), released)
        gate.listen("tail", false)
        assertTrue(gate.matches("tail"))
        gate.hold("tail")
        gate.transcribed("tail", "Да")
        assertTrue(drain())
        assertEquals("tail Owner", released.last())
        clock += 501L
        gate.listen("normal", false)
        assertFalse(gate.matches("normal"))
    }

    @Test fun aWordOfTheCurrentReplyCannotStartAnotherTurnAfterPlaybackDrains() {
        val gate = PlaybackOverlap { 0 }
        gate.listen("fragment", true)
        gate.hold("fragment")
        gate.transcribed("fragment", "Среду!")
        val output = "Он придёт в среду."
        assertFalse(gate.distinctFrom(output))
        gate.finished(output)
        val decisions = mutableListOf<PlaybackOverlap.Decision>()
        assertTrue(gate.drain { _, choice, _ -> decisions.add(choice) })
        assertEquals(listOf(PlaybackOverlap.Decision.Echo), decisions)
    }

    @Test fun aPartialWordIsNotProofOfAnInterruptionButACorrectionStillIs() {
        val gate = PlaybackOverlap { 0 }
        gate.listen("fragment", true)
        gate.hold("fragment")
        gate.transcribed("fragment", "в среду")
        assertFalse(gate.distinctFrom("Он придёт в сре"))
        assertFalse(gate.distinctFrom("Он придёт в среду"))
        gate.listen("correction", true)
        gate.hold("correction")
        gate.transcribed("correction", "В пятницу")
        assertTrue(gate.distinctFrom("Он придёт в среду"))
    }

    @Test fun anIndependentShortAnswerAfterTheQuestionCanRepeatOneOfItsOptions() {
        val gate = PlaybackOverlap { 0 }
        gate.finished("Выбрать среду или пятницу?")
        gate.listen("answer", false)
        gate.hold("answer")
        gate.transcribed("answer", "Пятницу!")
        val decisions = mutableListOf<PlaybackOverlap.Decision>()
        assertTrue(gate.drain { _, choice, _ -> decisions.add(choice) })
        assertEquals(listOf(PlaybackOverlap.Decision.Owner), decisions)
    }

    @Test fun failedOrMissingOverlapDoesNotLoopOrHoldTheNextQuestionForever() {
        var clock = 0L
        val gate = PlaybackOverlap { clock }
        val released = mutableListOf<String>()
        fun drain() = gate.drain { id, decision, _ -> released.add("$id $decision") }
        for (id in listOf("failed", "missing", "new")) {
            gate.listen(id, true)
            gate.hold(id)
        }
        gate.transcribed("failed", "")
        gate.transcribed("new", "Останови задачу")
        gate.finished("Три встречи.")
        assertFalse(drain())
        clock += 1600
        assertTrue(drain())
        gate.transcribed("missing", "Поздно")
        assertTrue(drain())
        assertEquals(listOf("failed Unclear", "missing Unclear", "new Owner"), released)
    }

    @Test fun aLateWaitToolCannotRevokeANewerOwnerTurnOrCutStartedAudio() {
        val turns = CallTurns()
        turns.ownerTurn()
        assertTrue(turns.takeResponse(false))
        assertTrue(turns.created("first"))
        turns.ownerTurn()
        turns.silent()
        assertTrue(turns.acceptsAudio("first", started = true))
        assertFalse(turns.acceptsAudio("old", started = true))
        assertFalse(turns.accepts("first"))
        assertTrue(turns.done("first"))
        assertTrue(turns.takeResponse(false))
        assertTrue(turns.created("next"))
        assertTrue(turns.firstStatus("current"))
        assertTrue(turns.done("next"))
        assertFalse(turns.takeResponse(false))
    }

    @Test fun noCommitWithoutCurrentSpeechAndNoSecondCancellation() {
        var clock = 0L
        val turns = CallTurns { clock }
        assertFalse(turns.committed("phantom"))
        assertFalse(turns.takeResponse(false))
        turns.request()
        assertTrue(turns.takeResponse(false))
        assertTrue(turns.created("answer"))
        assertTrue(turns.speech(true, "new"))
        assertTrue(turns.accepts("answer"))
        assertTrue(turns.interruptResponse())
        assertFalse(turns.interruptResponse())
        assertFalse(turns.committed("other"))
        assertTrue(turns.speech(false, "new"))
        clock = 2200
        assertFalse(turns.committed("new"))
    }

    @Test fun aCheckMustCarryAnObservationAndCannotRepeatTheRequest() {
        fun outcome(text: String): CallOutcome {
            val job = CallWork(task = "Проверь задачу", valid = { true }, question = { fail() }, complete = {})
            job.attach(Fake())
            val data = json("status" to "done", "summary" to text)
            job.receive(listOf(LinkEvent.Ready, LinkEvent.Text(data.toString()), LinkEvent.Done()))
            return job.outcome
        }
        for (filler in listOf("ОК", "Готово!", "Проверил.", "Done", " ", "Проверь задачу", "Проверка завершена.")) {
            assertEquals(filler, CallState.Unconfirmed, outcome(filler).state)
        }
        val state = "Задача на проверке с 24.12.2026."
        assertEquals(state, outcome(state).finding)
        val hidden = outcome("Заказ №12345678 оформлен.")
        assertTrue(hidden.message("a").getBoolean("details_withheld"))
        assertNull(hidden.finding)
        assertFalse(hidden.message("a").toString().contains("12345678"))
    }

    @Test fun verifiedStageSurvivesRedactionAndTransportErrorsAreNotRejections() {
        fun outcome(text: String, end: LinkEvent = LinkEvent.Done()): CallOutcome {
            val reports = mutableListOf<CallOutcome>()
            val job = CallWork(task = "test", valid = { true }, question = { fail() }, complete = { reports += it })
            job.attach(Fake())
            job.receive(listOf(LinkEvent.Ready, LinkEvent.Text(text), end, LinkEvent.Done()))
            return reports.single()
        }
        val privateOrder = """{"status":"done","summary":"Заказ №12345678 оформлен."}"""
        val verified = outcome(privateOrder)
        assertEquals(CallState.Finished, verified.state)
        assertNull(verified.detail)
        assertFalse("12345678" in verified.message("1").toString())
        val pending = outcome("""{"status":"submitted","summary":"Заявка принята, ищут машину."}""")
        assertEquals("submitted", pending.message("2").getString("status"))
        assertEquals("Заявка принята, ищут машину.", pending.finding)
        assertEquals(CallState.Submitted, outcome(privateOrder.replace("done", "submitted")).state)
        assertEquals(CallState.Failed, outcome(privateOrder.replace("done", "failed")).state)
        for (text in listOf("ok", " ".repeat(2050) + privateOrder, privateOrder + " trailing",
            privateOrder.replace("done", "unconfirmed"), privateOrder.replace("done", "started"),
            """{"status":"failed","status":"done","summary":"OK"}""", """{"status":"done","summary":null}""",
            """{"status":"done","summary":" "}""", """{"status":"done","summary":"test"}""")) {
            assertEquals(CallState.Unconfirmed, outcome(text).state)
        }
        assertEquals(CallState.Unconfirmed, outcome(privateOrder, LinkEvent.Done(error = "timeout")).state)
        assertEquals(CallState.Unconfirmed, outcome(privateOrder, LinkEvent.Failed("lost")).state)
    }

    @Test fun onlyAConfirmedOwnedScreenStepCanOutliveALostAgentReply() {
        val payload = json("status" to "ok", "session_id" to "mine", "final_status" to "done", "summary" to "Заявка принята.")
        val item = json("type" to "text", "text" to payload.toString())
        val result = json("isError" to false, "content" to JSONArray().put(item))
        val data = json("id" to 7, "result" to result)
        fun screen() = callDeviceResult(7, "ok\n$data")
        assertNull(callDeviceResult(8, "ok\n$data"))
        result.put("isError", true)
        assertNull(screen())
        result.put("isError", false)
        for (mode in listOf("lost", "cancel", "revised", "foreign", "failed", "later", "invalidated", "private")) {
            val reports = mutableListOf<CallOutcome>()
            val job = CallWork(task = "test", valid = { true }, question = { fail() }, complete = { reports += it })
            job.attach(Fake())
            job.receive(listOf(LinkEvent.Ready))
            assertTrue(job.beginOperation("device_finish"))
            val info = requireNotNull(screen())
            if (mode == "failed") info.put("final_status", "failed")
            if (mode == "foreign") info.put("session_id", "foreign")
            if (mode == "private") info.put("summary", "Номер заказа 12345678.")
            job.screenFinished("mine", if (mode == "invalidated") -1 else 0, info)
            job.endOperation()
            when (mode) {
                "cancel" -> job.control("cancel")
                "revised" -> job.control("update", "different")
                "later" -> job.receive(listOf(LinkEvent.Text("""{"status":"submitted","summary":"Заявка принята."}"""), LinkEvent.Done()))
            }
            job.receive(listOf(LinkEvent.Failed("disconnected")))
            val report = reports.single()
            assertEquals(mode, when (mode) {
                "lost", "private" -> CallState.Partial
                "later" -> CallState.Submitted
                "cancel" -> CallState.Cancelled
                else -> CallState.Unconfirmed
            }, report.state)
            if (mode == "lost") assertEquals("Заявка принята.", report.message("1").getString("step"))
            if (mode == "private") assertNull(report.detail)
        }
    }

    @Test fun noWritesBeforeEndAndLateResultReplacesExactlyOneCardInOrigin() {
        val hub = hub()
        val tab = requireNotNull(hub.activeTab)
        tab.draft = "unfinished"
        tab.assistantDraft = "draft"
        hub.appendUser(tab.bin, "existing")
        val before = tab.chat.state.messages.toList()
        val receipt = CallReceipt(hub, CallOrigin(tab), "call1", "unknown")
        hub.selectTab("codex")
        receipt.complete("out of order")
        assertEquals(before, tab.chat.state.messages)
        receipt.end("00:13", "pending", true)
        val messageId = tab.chat.state.messages.last().id
        receipt.end("00:14", "duplicate", false)
        receipt.complete("verified")
        receipt.complete("replayed")
        assertEquals(listOf("existing", "00:13\nverified"), tab.transcript.map { it.text })
        assertEquals(before, tab.chat.state.messages.dropLast(1))
        assertEquals(messageId, tab.chat.state.messages.last().id)
        assertTrue(tab.chat.systemNoteMessageIds[messageId] == true)
        assertEquals("unfinished", tab.draft)
        assertEquals("draft", tab.assistantDraft)
        assertTrue(requireNotNull(hub.activeTab).transcript.isEmpty())
        assertEquals(listOf("existing"), AgentHubChatProvider({ hub }, null).readEntries("agy")!!.map { it.text })
    }

    @Test fun staleCallCannotBeWrittenAfterClearReplacementOrDeletion() {
        val hub = hub()
        val tab = requireNotNull(hub.activeTab)
        fun receipt() = CallReceipt(hub, CallOrigin(tab), "call1", "unknown")
        val first = receipt()
        hub.newSession(tab.bin)
        first.end("00:10", "old", false)
        val second = receipt()
        hub.setSessionId(tab.bin, "different")
        second.end("00:10", "old", false)
        assertTrue(tab.transcript.isEmpty())
        val pending = receipt()
        pending.end("00:05", "checking", true)
        hub.newSession(tab.bin)
        pending.complete("late")
        receipt().end("00:00", "", false)
        assertTrue(tab.transcript.isEmpty())
        assertTrue(tab.chat.state.messages.isEmpty())
    }

    @Test fun restoredCallsAreNotesWithoutActionOrPendingPromise() {
        val old = readEntry(JSONObject("""{"who":"agent","text":"old","model":"test"}"""))
        assertEquals(VoiceSession.Entry("agent", "old", "test"), old)
        val entry = VoiceSession.Entry("note", "00:42\nworking", call = CallStamp("a-1", true, "unknown"))
        val raw = entry.persisted()
        val restored = readEntry(JSONObject(raw.toString()))
        assertEquals("00:42\nunknown", restored.text)
        assertFalse(requireNotNull(restored.call).pending)
        val projection = AgentChatProjection()
        projection.hydrateFromTranscript(listOf(old, restored))
        assertEquals("petr-call-a-1", projection.state.messages.last().id)
        folder.root.resolve("transcript-agy.json").writeText(JSONArray().put(old.persisted()).put(raw).toString())
        assertEquals(listOf("old"), AgentHubChatProvider({ null }, folder.root).readEntries("agy")!!.map { it.text })
    }

    @Test fun localContextExpiresAndCannotBeQuotedOrInventANumber() {
        var time = 0L
        val summary = CallSummary { time }
        summary.topic("Private phrase")
        time += 90_001
        assertTrue(summary.takeContext().isEmpty())
        repeat(5) { summary.topic("Another phrase $it") }
        assertEquals(3, summary.takeContext().size)
        assertTrue(summary.takeContext().isEmpty())
        val input = listOf("сначала во вторник", "давай вернёмся к этой задаче в пятницу")
        assertNull(CallSummary.fromConversation("Вернёмся во вторник.", input))
        assertNull(CallSummary.fromConversation("Вернёмся к задаче 17 мая.", input))
        assertNull(CallSummary.fromConversation("Напоминание создано на пятницу.", input))
        assertNull(CallSummary.fromConversation("Вернёмся к задаче в пятницу.", listOf("не надо ничего в пятницу")))
        assertEquals("Вернёмся к задаче в пятницу.", CallSummary.fromConversation("Вернёмся к задаче в пятницу.", input))
        assertNull(CallSummary.safeSentence("Проверь код 12345678.", input))
        assertNull(CallSummary.safeSentence("Открой /tmp/secret.txt.", input))
    }

    @Test fun explicitDecisionSurvivesOnlyUntilCorrected() {
        val summary = CallSummary()
        summary.topic("Во вторник обсудим?")
        assertNull(summary.day)
        summary.topic("Давай вернёмся к задаче во вторник")
        assertEquals(java.time.DayOfWeek.TUESDAY, summary.day)
        summary.topic("Нет")
        assertNull(summary.day)
        summary.topic("Обсудим в пятницу")
        assertEquals(java.time.DayOfWeek.FRIDAY, summary.day)
        summary.topic("Вернёмся к теме в среду или в четверг")
        assertNull(summary.day)
        summary.topic("Не будем, но в пятницу обсудим")
        assertNull(summary.day)
    }

    @Test fun aLongUtteranceCannotEndTheCallOrBlockTheNextTurn() {
        val turns = CallTurns()
        turns.speech(true)
        turns.committed()
        assertTrue(turns.takeResponse(false))
        turns.created("story")
        assertTrue(fitsPlaybackBuffer(300_000L, 70_000L))
        assertTrue(fitsPlaybackBuffer(550_000L, 70_000L))
        assertTrue(fitsPlaybackBuffer(550_001L, 70_000L))
        assertTrue(fitsPlaybackBuffer(2_950_000L, 70_000L))
        assertFalse(fitsPlaybackBuffer(2_950_001L, 70_000L))
        assertFalse(turns.stopOutput("old"))
        assertTrue(turns.stopOutput("story"))
        assertFalse(turns.stopOutput("story"))
        assertFalse(turns.accepts("story"))
        turns.request()
        assertFalse(turns.takeResponse(false))
        turns.done("story")
        assertFalse(turns.takeResponse(true))
        assertTrue(turns.takeResponse(false))
        turns.created("next")
        assertTrue(turns.accepts("next"))
    }

    @Test fun taskResultCannotStartInTheGapBetweenVadStopAndCommit() {
        val turns = CallTurns()
        turns.speech(true)
        turns.background()
        turns.request()
        turns.speech(false)
        assertFalse(turns.takeResponse(false))
        turns.committed()
        assertTrue(turns.takeResponse(false))
        turns.created("owner")
        assertTrue(turns.accepts("owner"))
        assertFalse(turns.takeResponse(false))
    }

    @Test fun retiredResponseCannotResurrectOrReplaceAnActiveOne() {
        val turns = CallTurns()
        turns.speech(true)
        turns.committed()
        assertTrue(turns.takeResponse(false))
        turns.created("first")
        turns.done("first")
        turns.speech(true)
        turns.committed()
        assertTrue(turns.takeResponse(false))
        turns.created("second")
        turns.created("first")
        assertFalse(turns.accepts("first"))
        turns.done("first")
        assertTrue(turns.accepts("second"))
        turns.done("second")
        turns.created("second")
        assertFalse(turns.responding)
    }

    @Test fun noticesWaitForPlaybackAndSilenceButOwnerAndFunctionsDoNot() {
        var clock = 0L
        val turns = CallTurns { clock }
        turns.deferNotices()
        assertFalse(turns.takeResponse(false, notice = true))
        assertTrue(turns.speech(true, "owner"))
        assertTrue(turns.committed("owner"))
        assertTrue(turns.takeResponse(false, notice = true))
        assertFalse(turns.announcing)
        assertTrue(turns.created("first"))
        turns.request()
        assertTrue(turns.done("first"))
        assertTrue(turns.takeResponse(false, notice = true))
        assertFalse(turns.announcing)
        assertTrue(turns.created("reply"))
        assertTrue(turns.done("reply"))
        clock += 1100
        assertFalse(turns.takeResponse(true, notice = true))
        turns.deferNotices()
        clock += 200
        assertFalse(turns.takeResponse(false, notice = true))
        clock += 200
        assertTrue(turns.takeResponse(false, notice = true))
        assertTrue(turns.announcing)
        assertFalse(turns.created("first"))
        assertTrue(turns.created("notice"))
        assertFalse(turns.committed("owner"))
        assertFalse(turns.speech(true, "owner"))
        assertTrue(turns.accepts("notice"))
        turns.done("notice")
        clock += 900
        assertFalse(turns.takeResponse(false))
    }

    @Test fun muteAndLostCommitCannotPermanentlyBlockReports() {
        var clock = 10L
        val turns = CallTurns { clock }
        assertTrue(turns.speech(true, "a"))
        assertFalse(turns.speech(false, "old"))
        assertTrue(turns.speech(false, "a"))
        clock += 800
        assertFalse(turns.takeResponse(false, notice = true))
        turns.clearInput()
        assertFalse(turns.committed("a"))
        assertTrue(turns.speech(true, "b"))
        assertTrue(turns.speech(false, "b"))
        clock += 2500
        assertTrue(turns.takeResponse(false, notice = true))
        assertTrue(turns.speech(true, "c"))
        assertFalse(turns.speech(true, "c"))
        assertTrue(turns.created("late"))
        assertTrue(turns.accepts("late"))
        assertFalse(turns.committed("b"))
        assertTrue(turns.speaking)
        assertTrue(turns.committed("c"))
        turns.done("late")
        assertTrue(turns.takeResponse(false))
        assertFalse(turns.announcing)
    }

    @Test fun aSustainedIndependentVoiceCanInterruptButAnEchoClickOrOldWindowCannot() {
        val gate = CallInput {}
        val speech = ByteArray(960) { if (it % 2 == 0) 0 else (18 * kotlin.math.sin(it * .035)).toInt().toByte() }
        repeat(22) { gate.offer(speech, correlated = true) }
        assertTrue(gate.recentVoice(false))
        assertFalse(gate.recentVoice(true))
        assertFalse(gate.sustainedSpeech())
        repeat(8) { gate.offer(speech) }
        assertTrue(gate.recentVoice(true))
        assertFalse(gate.sustainedSpeech())
        gate.offer(speech)
        assertTrue(gate.sustainedSpeech())
        repeat(5) { gate.offer(ByteArray(960)) }
        assertFalse(gate.sustainedSpeech())
        repeat(14) { gate.offer(speech) }
        gate.mute(true)
        gate.mute(false)
        assertFalse(gate.sustainedSpeech())
        repeat(25) { gate.offer(ByteArray(960).also { it[1] = 126 }) }
        assertFalse(gate.sustainedSpeech())
    }

    @Test fun onlyTheCurrentIndependentUtteranceMayCutWhileAudioIsPlaying() {
        val gate = PlaybackOverlap { 0 }
        gate.listen("unlikely", true)
        gate.hold("unlikely")
        assertFalse(gate.distinctFrom("Ещё одна задача"))
        gate.transcribed("unlikely", "Еще одна")
        assertFalse(gate.distinctFrom("Ещё одна задача"))
        gate.listen("active", true)
        gate.claimSpeech()
        assertFalse(gate.matches("active"))
        gate.listen("correct", true)
        gate.hold("correct")
        gate.transcribed("correct", "Другая")
        assertFalse(gate.distinctFrom(""))
        assertTrue(gate.distinctFrom("Ещё одна задача"))
        gate.clear {}
        assertFalse(gate.distinctFrom("Ещё одна задача"))
    }

    @Test fun onlyMatchingPlayedAudioIsFilteredAndSoftSpeechSurvives() {
        val random = kotlin.random.Random(21)
        val echo = PlaybackEcho()
        val out = ShortArray(12480) { (random.nextInt(-1300, 1300) * 8).toShort() }
        val speech = ShortArray(480) { random.nextInt(-200, 200).toShort() }
        fun signal(sample: (Int) -> Int): ByteArray = ByteArray(960) { i ->
            (sample(i / 2) shr (i % 2 * 8)).toByte()
        }
        fun echoOnly() = signal { out[8731 + it] / 4 }
        for (i in out.indices step 480) echo.append(out.copyOfRange(i, i + 480), 480)
        val unheard = echoOnly()
        echo.filter(unheard, 8600)
        assertArrayEquals(echoOnly(), unheard)
        val playback = echoOnly()
        assertTrue(echo.filter(playback, 10730))
        assertArrayEquals(ByteArray(960), playback)
        val mixed = signal { out[8731 + it] / 4 + speech[it] }
        echo.filter(mixed, 10940)
        val actual = java.nio.ByteBuffer.wrap(mixed).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        assertTrue(speech.indices.all { kotlin.math.abs(actual[it] - speech[it]) < 32 })
        val newWords = signal { speech[it].toInt() }
        val independent = newWords.copyOf()
        assertFalse(echo.filter(independent, 11000))
        assertArrayEquals(newWords, independent)
        repeat(15) { echo.filter(ByteArray(960), 11000) }
        val expired = echoOnly()
        echo.filter(expired, 11000)
        assertArrayEquals(echoOnly(), expired)
        echo.clear()
        val stale = echoOnly()
        echo.filter(stale, 10730)
        assertArrayEquals(echoOnly(), stale)
    }

    @Test fun aSilentOrCancelledQuestionDoesNotClaimTheFloorForever() {
        val question = SpokenQuestion("task", CallQuestion("wire", "Куда?", listOf("Омск", "Тула")))
        assertNotNull(question.present())
        question.retryIfSilent()
        assertTrue(question.needsPresentation)
        assertNull(question.present())
        assertTrue(question.instructions().contains(question.question.text))
        repeat(5) {
            question.retryIfSilent()
            assertFalse(question.needsPresentation)
        }
        question.repeatQuestion()
        assertTrue(question.needsPresentation)
        question.present()
        question.heard(3)
        question.retryIfSilent()
        assertFalse(question.needsPresentation)
    }

    @Test fun personalReferencesAreAvailableThroughTheExistingTool() {
        val lookup = parseCallAction("owner", "memory_read", JSONObject("""{"scope":"owner","query":"\u0442\u0440\u0435\u043d\u0438\u0440"}"""))
        assertEquals("owner", lookup?.value)
        val session = liveConfiguration("", "now").getJSONObject("session")
        assertTrue("scope=owner" in session.getString("instructions"))
        assertTrue(session.getJSONArray("tools").toString().contains("\"owner\""))
    }

    @Test fun voiceAndTheCallWorkerReadCurrentOwnerRulesPastThePreviewWithoutSecrets() {
        val home = folder.newFolder()
        val rules = home.resolve(dev.omalauncher.widgets.WidgetEngine.GUEST_USER_PROMPT)
        rules.parentFile?.mkdirs()
        rules.writeText("# Правила\n<!-- скрытое -->\n" + "Строка для проверки длины.\n".repeat(780) +
            "Пароль тренировки скрыт\nДом — Условный проезд, 1\nТренировка — Тестовая, 12\nТренировка по пятницам — Другая, 9\n" +
            "Проект Ёж — учебный стенд\n")
        fun search(query: String, allowed: Boolean = true) = JSONObject(readOwnerRules(home, allowed,
            requireNotNull(parseCallAction("owner", "memory_read", JSONObject().put("scope", "owner").put("query", query)))))
        assertFalse(ownerPreview(home, true).contains("Тестовая"))
        assertTrue(ownerPreview(home, false).isEmpty())
        assertEquals("disabled", search("дом", false).getString("status"))
        val result = search("ТрЕнИрОв")
        assertTrue("Тестовая, 12" in result.toString() && "Другая, 9" in result.toString())
        assertFalse("Пароль" in result.toString())
        assertTrue("Условный" in search("дом").toString())
        assertTrue("стенд" in search("еж").toString())
        assertEquals("no_match", search("скрытое").getString("status"))
        rules.writeText("Тренировка теперь на Новой, 17")
        val fresh = search("тренир").toString()
        assertTrue("Новой" in fresh)
        assertFalse("Тестовая" in fresh)
        rules.delete()
        assertEquals("empty", search("тренир").getString("status"))
    }

    @Test fun ownerPagesAreBoundedAndNeverReadAnotherChatOrFacts() {
        val home = folder.newFolder()
        val rules = home.resolve(dev.omalauncher.widgets.WidgetEngine.GUEST_USER_PROMPT)
        rules.parentFile?.mkdirs()
        val full = "🪿 Открывать проект через каталог владельца. ".repeat(170).trim()
        rules.writeText(full)
        fun page(n: Int) = JSONObject(readOwnerRules(home, true, CallAction("id", "memory_read", "owner", page = n)))
        val text = StringBuilder()
        for (i in 0..15) {
            val part = page(i)
            val chunk = part.getString("text")
            assertTrue(chunk.length <= 1800)
            assertFalse(chunk.first().isLowSurrogate())
            assertFalse(chunk.last().isHighSurrogate())
            text.append(chunk)
            if (!part.getBoolean("older")) break
        }
        assertEquals(full, text.toString())
        assertEquals("no_match", page(Int.MAX_VALUE).getString("status"))
        assertNull(parseCallAction("bad", "memory_read", JSONObject("""{"scope":"owner","message_id":"x"}""")))
        assertNull(parseCallAction("bad", "memory_read", JSONObject("""{"scope":"owner","offset":4}""")))
    }

    @Test fun delayedSpeechWaitsForPlaybackAndNewVoiceAndIgnoresOldResponse() {
        val turns = CallTurns()
        turns.request()
        assertTrue(turns.takeResponse(false))
        assertFalse(turns.takeResponse(false))
        turns.created("old")
        turns.speech(true)
        assertTrue(turns.accepts("old"))
        turns.request()
        turns.done("old")
        assertFalse(turns.takeResponse(false))
        turns.speech(false)
        turns.committed()
        assertFalse(turns.takeResponse(true))
        assertTrue(turns.takeResponse(false))
        turns.created("new")
        turns.done("old")
        assertTrue(turns.accepts("new"))
        assertFalse(turns.accepts("old"))
    }

    @Test fun rawAgentOutputIsNeitherEchoedNorConsideredSuccessful() {
        val task = "Проверь размер папки"
        assertNull(CallWork.parseFinding("ok\nsecret", task))
        assertNull(CallWork.parseFinding("""{"status":"done","summary":"Проверь размер папки"}""", task))
        assertNull(CallWork.parseFinding("""{"status":"done","summary":"Итог готов.","raw":"details"}""", task))
        assertEquals("Нашли 7 ГБ дублей.", CallWork.parseFinding("""{"status":"done","summary":"Нашли 7 ГБ дублей."}""", task))
        val json = """{"status":"done","summary":"Нашли 7 ГБ дублей."}"""
        assertEquals("Нашли 7 ГБ дублей.", CallWork.parseFinding("```json\n$json\n```", task))
        assertNull(CallWork.parseFinding("```json\n$json\n```\nextra", task))
        assertNull(CallWork.parseFinding("$json trailing", task))
        val answer = """{"status":"done","summary":"На рейсах «Север» и «Восток» осталось 37 целых коробок."}"""
        assertEquals("На рейсах Север и Восток осталось 37 целых коробок.", CallWork.parseFinding(answer, task))
        assertNull(CallWork.parseFinding(answer.replace("Север", "пароль"), task))
        assertNull(CallWork.parseFinding(answer.replace("Север", "дословная цитата целого запроса пользователя"), task))
    }

    @Test fun aLongVerifiedFindingSurvivesTheShortCallSummary() {
        val detail = "В списке осталось семь задач. Две ждут ответа продавца. " +
            "По трём нужна дата, ещё по двум нужно уточнить ответственного. " +
            "Проверил также архив и последние изменения. Новых сообщений там нет."
        val raw = json("status" to "done", "summary" to detail).toString()
        assertTrue(detail.length > 180)
        assertEquals(detail, CallWork.parseFinding(raw, "inspect"))
        assertTrue(CallSummary.combine(listOf(detail)).length <= 180)
        assertNull(CallWork.parseFinding(raw.replace("архив", "пароль"), "inspect"))
        assertNull(CallWork.parseFinding(raw.replace("архив", "123456789"), "inspect"))
    }

    @Test fun sevenStepsAndAnUnreadableReportAskOnlyForTheFindingOnce() {
        val agent = Fake()
        val reports = mutableListOf<CallOutcome>()
        val stages = mutableListOf<String>()
        val work = CallWork(task = "inspect", valid = { true }, question = { fail() }, complete = reports::add)
        work.progress = { stages.add(it.name) }
        work.isolatedTools = true
        work.attach(agent)
        work.receive(listOf(LinkEvent.Ready))
        repeat(7) { work.receive(listOf(LinkEvent.Step(Act(Act.Verb.Read)))) }
        work.receive(listOf(LinkEvent.Text("plain text instead of the expected record"), LinkEvent.Done()))
        assertEquals(1, agent.reports)
        assertEquals(7, stages.count { it == "Step" })
        assertTrue(reports.isEmpty())
        assertFalse(work.beginOperation("phone"))
        assertEquals("busy", work.control("update", "different goal"))
        assertTrue(work.detach(reports::add))
        work.receive(listOf(LinkEvent.Text("""{"status":"done","summary":"Осталось четыре задачи."}"""),
            LinkEvent.Done(), LinkEvent.Done()))
        assertEquals(listOf("inspect"), agent.prompts)
        assertEquals("Осталось четыре задачи.", reports.single().finding)
        assertEquals(1, agent.reports)
    }

    @Test fun reportRecoveryDoesNotReplayWorkAfterFailureOrUncertainty() {
        for (finish in listOf(
            listOf(LinkEvent.Done(error = "network")),
            listOf(LinkEvent.Done(cancelled = true)),
            listOf(LinkEvent.Text("""{"status":"unconfirmed","summary":"Нет подтверждения изменения."}"""), LinkEvent.Done()),
            listOf(LinkEvent.Failed("connection lost")),
        )) {
            val agent = Fake()
            val work = CallWork(task = "check", valid = { true }, question = { fail() }, complete = {})
            work.isolatedTools = true
            work.attach(agent)
            work.receive(listOf(LinkEvent.Ready, LinkEvent.Step(Act(Act.Verb.Run))) + finish)
            assertTrue(work.ended)
            assertEquals(0, agent.reports)
            assertEquals(CallState.Unconfirmed, work.outcome.state)
            assertEquals(listOf("check"), agent.prompts)
        }
    }

    @Test fun theReportDeadlineClosesOnlyTheUnfinishedTask() {
        val agent = Fake()
        val work = CallWork(task = "inspect", valid = { true }, question = { fail() }, complete = {})
        work.isolatedTools = true
        work.attach(agent)
        work.receive(listOf(LinkEvent.Ready, LinkEvent.Done()))
        work.expireReport(System.nanoTime() + 16_000_000_000L)
        work.receive(listOf(LinkEvent.Text("""{"status":"done","summary":"Late answer."}"""), LinkEvent.Done()))
        assertTrue(agent.cancelled)
        assertEquals(1, agent.reports)
        assertEquals(CallState.Unconfirmed, work.outcome.state)
        assertEquals("report_timeout", work.outcome.reason)
    }

    @Test fun recoveryEndsOnSecondBadResultUnexpectedToolOrCancellation() {
        for (last in listOf(LinkEvent.Done(), LinkEvent.Step(Act(Act.Verb.Run)), null)) {
            val agent = Fake()
            val work = CallWork(task = "read", valid = { true }, question = { fail() }, complete = {})
            work.isolatedTools = true
            work.attach(agent)
            work.receive(listOf(LinkEvent.Ready, LinkEvent.Step(Act(Act.Verb.Read)), LinkEvent.Done()))
            assertEquals(1, agent.reports)
            if (last == null) work.control("cancel") else work.receive(listOf(last))
            assertTrue(work.ended)
            assertEquals(if (last == null) CallState.Cancelled else CallState.Unconfirmed, work.outcome.state)
            assertEquals(1, agent.reports)
            assertEquals(listOf("read"), agent.prompts)
        }
    }

    @Test fun twentyAgentStepsStaySilentUntilOneDetachedResult() {
        val reports = mutableListOf<CallOutcome>()
        val work = CallWork(task = "inspect", valid = { true }, question = { fail() }, complete = { fail() })
        val steps = mutableListOf<Int>()
        work.onStep = { steps += it }
        work.attach(Fake())
        work.receive(listOf(LinkEvent.Ready))
        repeat(20) {
            work.receive(listOf(LinkEvent.Step(Act(Act.Verb.Read))))
            assertEquals("running", JSONObject(work.control("status")).getString("status"))
        }
        assertEquals(List(20) { 0 }, steps)
        assertTrue(work.detach { reports += it })
        work.receive(listOf(LinkEvent.Step(Act(Act.Verb.Run)), LinkEvent.Text(
            """{"status":"done","summary":"В списке пять записей."}"""), LinkEvent.Done(), LinkEvent.Done()))
        assertEquals(20, steps.size)
        assertEquals("В списке пять записей.", reports.single().finding)
    }

    @Test fun oneShotPermissionsDoNotInterruptSpeechOrChangeTheOrdinaryChat() {
        val handle = Fake()
        val work = CallWork(task = "inspect", valid = { true }, question = { fail() }, complete = { fail() })
        work.isolatedTools = true
        work.attach(handle)
        val ask = LinkEvent.Ask("ask", Act(Act.Verb.Read), "file", "read")
        work.receive(listOf(LinkEvent.Ready, LinkEvent.Ready, ask, ask))
        assertTrue(handle.guarded)
        assertEquals(listOf("inspect"), handle.prompts)
        assertEquals(listOf("ask:true:false"), handle.answers)
        val late = mutableListOf<String?>()
        assertTrue(work.detach { late += it.finding })
        work.receive(listOf(LinkEvent.Text("""{"status":"done","summary":"В списке пять записей."}"""), LinkEvent.Done()))
        work.receive(listOf(LinkEvent.Failed("later")))
        assertTrue(handle.closed)
        assertEquals(listOf("В списке пять записей."), late)
    }

    @Test fun voiceAnswerBindsToTheAudibleQuestionAndOneSubsequentTurn() {
        val prompt = SpokenQuestion("task", CallQuestion("wire", "Куда?", listOf("Омск", "Тула")))
        val answer = JSONObject().put("operation", "answer").put("task_id", "task")
            .put("question_id", prompt.token).put("answer", "2")
        fun parse() = requireNotNull(parseCallAction("one", "delegate_task", answer))
        assertNull(prompt.resolve(parse(), 1))
        prompt.present()
        assertNull(prompt.resolve(parse(), 2))
        prompt.heard(2)
        assertNull(prompt.resolve(parse(), 2))
        answer.put("task_id", "wrong")
        assertNull(prompt.resolve(parse(), 3))
        answer.put("task_id", "task").put("question_id", "stale")
        assertNull(prompt.resolve(parse(), 3))
        answer.put("question_id", prompt.token).put("answer", "неизвестно")
        assertNull(prompt.resolve(parse(), 4))
        answer.put("answer", "2")
        assertEquals("Тула", prompt.resolve(parse(), 4))
        assertNull(prompt.resolve(parse(), 4))
        assertNull(parseCallAction("one", "delegate_task", answer.put("operation", "create")))
    }

    @Test fun agentCanAskByVoiceAndKeepItsSessionForTheAnswer() {
        val handle = Fake()
        val questions = mutableListOf<CallQuestion>()
        val finished = mutableListOf<String?>()
        val work = CallWork(task = "route", valid = { true }, question = { questions += it }, complete = { finished += it.finding })
        work.attach(handle)
        work.receive(listOf(LinkEvent.Ready, LinkEvent.Text("""{"status":"question","summary":"Какой город?"}"""), LinkEvent.Done()))
        assertTrue(work.waiting)
        assertFalse(work.detach { fail() })
        work.answer(questions.single(), "Воронеж")
        work.answer(questions.single(), "Самара")
        assertEquals(2, handle.prompts.size)
        assertTrue("Воронеж" in handle.prompts.last())
        work.receive(listOf(LinkEvent.Text("""{"status":"done","summary":"Выбран Воронеж."}"""), LinkEvent.Done()))
        assertEquals(listOf("Выбран Воронеж."), finished)
    }

    @Test fun hangupKeepsAcceptedWorkWhileConnectingOrPerformingOneOperation() {
        for (cold in listOf(true, false)) {
            val handle = Fake()
            val work = CallWork(task = "inspect", valid = { true }, question = { fail() }, complete = { fail() })
            val outcomes = mutableListOf<String?>()
            if (cold) assertTrue(work.detach { outcomes += it.finding })
            work.attach(handle)
            work.receive(listOf(LinkEvent.Ready))
            if (!cold) {
                assertTrue(work.beginOperation("phone_device_status"))
                assertTrue(work.detach { outcomes += it.finding })
                work.endOperation()
            }
            assertFalse(work.detach { fail() })
            work.receive(listOf(LinkEvent.Text("""{"status":"done","summary":"Заряд 83%."}"""), LinkEvent.Done()))
            assertEquals(listOf("inspect"), handle.prompts)
            assertEquals(listOf("Заряд 83%."), outcomes)
        }
    }

    @Test fun stoppingADetachedTaskBeforeConnectionDoesNotSendItAfterReady() {
        var running = true
        var stops = 0
        val reports = mutableListOf<CallState>()
        val work = CallWork(task = "inspect", valid = { running }, question = { fail() }, complete = { fail() })
        work.onStop = { stops++ }
        assertTrue(work.detach { reports += it.state })
        running = false
        assertEquals("cancelled", work.control("cancel"))
        assertEquals("inactive", work.control("cancel"))
        val late = Fake()
        work.attach(late)
        work.receive(listOf(LinkEvent.Ready, LinkEvent.Done()))
        assertTrue(late.prompts.isEmpty())
        assertEquals(1, stops)
        assertEquals(listOf(CallState.Cancelled), reports)
    }

    @Test fun hangupDoesNotAnswerQuestionsOnTheOwnersBehalf() {
        val handle = Fake()
        val work = CallWork(task = "inspect", valid = { true }, question = { fail() }, complete = { fail() })
        work.attach(handle)
        work.receive(listOf(LinkEvent.Ready))
        assertTrue(work.detach { assertNull(it.finding) })
        work.receive(listOf(LinkEvent.Question("q", "question", listOf("a", "b"))))
        assertTrue(work.ended)
        assertEquals(listOf("q:null"), handle.answers)
        assertTrue(handle.cancelled)
    }

    @Test fun unavailableAgentAndFailureAreNotUserCancellationOrSuccess() {
        for (start in listOf(false, true)) {
            val result = mutableListOf<String?>()
            val work = CallWork(task = "inspect", valid = { true }, question = { fail() }, complete = { result += it.finding })
            work.attach(if (start) Fake() else null)
            work.receive(listOf(LinkEvent.Ready, LinkEvent.Failed("private diagnostics")))
            work.cancel()
            assertFalse(work.cancelled)
            assertEquals(if (start) "agent_failed" else "agent_unavailable", work.outcome.reason)
            assertNull(result.single())
        }
    }

    @Test fun noElevatedActionsAndNoAutomaticRetry() {
        val handle = Fake()
        val work = CallWork(task = "inspect", valid = { true }, question = { fail() }, complete = { assertNull(it.finding) })
        work.attach(handle)
        work.receive(listOf(LinkEvent.Ready, LinkEvent.Retrying("timeout"), LinkEvent.Ask("x", Act(Act.Verb.Delete), "wipe", "write")))
        assertEquals(listOf("x:false:false"), handle.answers)
        assertEquals(1, handle.prompts.size)
        assertTrue(handle.cancelled)
    }

    @Test fun privateAgentWireStartsFreshWithNoPhoneMcp() {
        for (bin in listOf("agy", "codex")) {
            val messages = mutableListOf<JSONObject>()
            val link = CallAgentConfig(bin, "/work", folder.newFolder()).link { messages += JSONObject(it) }
            link.open(null)
            link.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
            val params = messages.last().getJSONObject("params")
            assertEquals("/work", params.getString("cwd"))
            assertTrue(link.guarded)
            if (bin == "agy") {
                assertEquals(0, params.getJSONArray("mcpServers").length())
                assertEquals("session/new", messages.last().getString("method"))
                assertTrue(link.command(null).contains("--sandbox"))
            } else {
                assertEquals("thread/start", messages.last().getString("method"))
                assertTrue(params.getBoolean("ephemeral"))
                assertEquals("read-only", params.getString("sandbox"))
            }
        }
    }

    @Test fun selectsOnlyAnExplicitSkillOfTheOriginWithoutFollowingLinks() {
        val home = folder.newFolder()
        fun skill(root: String, name: String, content: String) =
            home.resolve("$root/skills/$name/SKILL.md").apply { requireNotNull(parentFile).mkdirs(); writeText(content) }
        val codex = skill(".codex", "focus-list", "Codex checklist")
        skill(".gemini", "focus-list", "AGY checklist")
        skill(".agents", "new-skill", "Shared checklist")
        skill(".agents", "private-skill", "password=sensitive")
        val link = home.resolve(".agents/skills/shortcut")
        java.nio.file.Files.createSymbolicLink(link.toPath(), requireNotNull(codex.parentFile).toPath())
        fun read(goal: String, agent: String = "codex") = CallAgentConfig.selectedSkill(home, agent, goal)
        assertTrue(read("используй навык focus-list").contains("Codex checklist"))
        assertTrue(read("примени скилл focus-list", "agy").contains("AGY checklist"))
        assertTrue(read("skill new-skill").contains("Shared checklist"))
        assertTrue(read("read focus-list").isEmpty())
        assertTrue(read("skill private-skill").isEmpty())
        assertTrue(read("skill shortcut").isEmpty())
        assertTrue(read("skill ../../focus-list").isEmpty())
        assertTrue(read("skill focus-list and skill new-skill").isEmpty())
        val long = skill(".agents", "gtd-review", "---\ndescription: Getting Things Done, ZFG\n---\n" + "review\n".repeat(1400) + "finish")
        val alias = home.resolve(".gemini/skills/gtd-review")
        java.nio.file.Files.createSymbolicLink(alias.toPath(), long.parentFile.toPath())
        val catalog = CallAgentConfig.skillPage(home, "agy", null, 0)
        assertTrue("Getting Things Done" in catalog)
        assertFalse("sensitive" in catalog)
        for (bin in listOf("agy", "codex")) {
            val config = CallAgentConfig(bin, "/work", folder.newFolder(), folder.newFolder(), shareDeck = true)
            config.catalog = CallAgentConfig.skillPage(home, bin, null, 0)
            assertTrue("Getting Things Done" in config.request("Review the inbox with me"))
            assertFalse("Getting Things Done" in config.request("next", reply = true, sequence = true))
            assertFalse("Getting Things Done" in config.request("Review the rest"))
            config.catalog = config.catalog.replace("Getting Things Done", "New method")
            assertTrue("New method" in config.request("Review a new list"))
        }
        assertTrue("review" in read("skill gtd-review", "agy"))
        assertTrue("finish" in CallAgentConfig.skillPage(home, "agy", "gtd-review", 2))
        assertFalse("review" in CallAgentConfig.skillPage(home, "agy", "../gtd-review", 0))
        assertFalse("Codex checklist" in CallAgentConfig.skillPage(home, "agy", "shortcut", 0))
        assertFalse("sensitive" in CallAgentConfig.skillPage(home, "codex", "private-skill", 0))
    }

    @Test fun restoredDeckKeepsTheChosenChatInTheVeryFirstSessionUpdate() {
        val dir = folder.newFolder()
        fun reopen() = AgentHub(
            listOf(AgentTabSpec("agy", "AGY", "acp", "/root"), AgentTabSpec("codex", "Codex", "rpc", "/root")),
            launcher = { _, _, _ -> error("recall needs no agent process") }, storageDir = dir,
        )
        java.io.File(dir, "session-codex.json").writeText(JSONObject().put("at", System.currentTimeMillis()).put("id", "old").toString())
        java.io.File(dir, "transcript-codex.json").writeText(JSONArray().apply {
            put(VoiceSession.Entry("you", "Обсудим маршрут по Карелии").persisted())
            put(VoiceSession.Entry("agent", "До Сортавалы на поезде").persisted())
        }.toString())
        reopen().selectTab("codex")
        val end = System.nanoTime() + 2_000_000_000L
        while (!java.io.File(dir, "selected-tab.json").exists() && System.nanoTime() < end) Thread.sleep(10)
        val restored = reopen()
        val tab = requireNotNull(restored.activeTab)
        assertEquals("codex", tab.bin)
        restored.selectTab("agy")
        val config = liveConfiguration("", "now", callDeckContext(tab)).getJSONObject("session")
        assertTrue(config.getString("instructions").contains("Сортавалы"))
    }

    @Test fun chatAndCallsHaveIndependentBudgetsAndRecallDefaultsToTheCurrentChat() {
        val tab = requireNotNull(hub().activeTab)
        tab.chat.hydrateFromTranscript(listOf(
            VoiceSession.Entry("you", "Билеты в Казань"),
            VoiceSession.Entry("agent", "В пятницу есть поезд\npassword=nope"),
        ))
        repeat(9) { tab.chat.recordCall("summary$it", "Итог звонка $it", false) }
        val empty = requireNotNull(parseCallAction("one", "memory_read", JSONObject()))
        assertEquals("deck", empty.value)
        val context = readCallDeck(tab, empty)
        for (text in listOf(context, callTaskContext(tab))) {
            assertTrue(text.contains("Билеты в Казань"))
            assertTrue(text.contains("В пятницу есть поезд"))
            assertTrue(text.contains("Итог звонка 8"))
            assertFalse(text.contains("nope"))
        }
        assertEquals(6, JSONObject(context).getJSONArray("newest_first").length())
        val search = parseCallAction("two", "memory_read", JSONObject().put("query", "Казань"))
        assertTrue(readCallDeck(tab, requireNotNull(search)).contains("Билеты в Казань"))
        assertFalse(callDeckContext(tab, calls = true).contains("Казань"))
    }

    @Test fun shareOnlyVisibleOriginWithPlanAndChoiceWithoutSecrets() {
        val hub = hub()
        val tab = requireNotNull(hub.activeTab)
        tab.assistantDraft = "draftOnly"
        tab.chat.hydrateFromTranscript(listOf(
            VoiceSession.Entry("you", "choose a hotel"),
            VoiceSession.Entry("agent", "password=secretOnly\n```openui\na = OptionCard(\"North\", \$x, \"option1\")\nb = OptionCard(\"South\", \$x, \"option2\")\n```"),
            VoiceSession.Entry("note", "debugOnly"),
        ))
        val owner = CallOrigin(tab)
        val message = tab.chat.state.messages.first { it.text.contains("North") }
        val key = OpenUiBlockKey(message.id, 0)
        tab.chat.pinnedCard = key
        tab.chat.saveOpenUiState(key, """{"hotel":"option2","input":"unsentOnly"}""")
        tab.chat.messagePlans[message.id] = listOf(PlanStep("a", "compare hotels", PlanStepStatus.InProgress))
        hub.selectTab("codex")
        hub.appendUser("codex", "otherTabOnly")
        val data = callDeckContext(owner.tab)
        assertTrue(owner.current(hub))
        for (piece in listOf("choose a hotel", "South", "North", "compare hotels", "selected\":[\"option2")) assertTrue(piece, piece in data)
        for (piece in listOf("debugOnly", "secretOnly", "otherTabOnly", "draftOnly", "unsentOnly")) assertFalse(piece, piece in data)
        tab.chat.saveOpenUiState(key, """{"hotel":"option1"}""")
        assertNotEquals(data, callDeckContext(owner.tab))
        hub.newSession(tab.bin)
        assertFalse(owner.current(hub))
    }

    @Test fun voiceCanReadLongMessagesAndFollowTheOriginalChatWithoutSkippingHistory() {
        val hub = hub()
        val tab = requireNotNull(hub.activeTab)
        assertEquals("empty", JSONObject(callDeckContext(tab)).getString("status"))
        val long = "сначала " + "длинный ответ ".repeat(470) + "в конце"
        for (i in 1..13) tab.chat.onUserPrompt("вопрос номер $i")
        tab.chat.onText(long + "\npassword=hiddenOnly")
        tab.chat.onDone(null, false)
        val chats = mutableListOf<String>()
        var page = 0
        do {
            val result = JSONObject(callDeckContext(tab, page++))
            val messages = result.getJSONArray("newest_first")
            for (i in 0 until messages.length()) chats.add(messages.getJSONObject(i).optString("text"))
        } while (result.getBoolean("older") && page < 20)
        assertEquals((13 downTo 1).map { "вопрос номер $it" }, chats.drop(1))
        assertEquals("end", JSONObject(callDeckContext(tab, page)).getString("status"))
        val first = JSONObject(callDeckContext(tab)).getJSONArray("newest_first").getJSONObject(0)
        var offset = first.getInt("next_offset")
        val read = StringBuilder(first.getString("text"))
        while (offset > 0) {
            val chunk = JSONObject(callDeckMessage(tab, first.getString("id"), offset))
            read.append(chunk.getString("text"))
            offset = chunk.optInt("next_offset")
        }
        assertEquals(long, read.toString())
        assertEquals("missing", JSONObject(callDeckMessage(tab, "other", 0)).getString("status"))
        val before = callDeckContext(tab)
        tab.chat.onUserPrompt("свежее сообщение")
        assertNotEquals(before, callDeckContext(tab))
        assertTrue("свежее сообщение" in callDeckContext(tab))
        tab.chat.recordCall("one", "итог разговора", false)
        assertTrue("итог разговора" in callDeckContext(tab))
        fun parse(json: String) = parseCallAction("one", "memory_read", JSONObject(json))
        assertNotNull(parse("""{"scope":"deck","message_id":"abc","offset":10}"""))
        assertNull(parse("""{"scope":"facts","message_id":"abc"}"""))
        assertNull(parse("""{"scope":"deck","offset":100}"""))
        assertNull(parse("""{"scope":"deck","page":1,"message_id":"id"}"""))
    }

    @Test fun arbitraryTasksAreNotLimitedToKnownCommands() {
        fun parse(args: String) = parseCallAction("one", "delegate_task", JSONObject(args))
        assertEquals("create", parse("""{"task":"Use a newly installed skill to research trains"}""")?.operation)
        assertEquals("job", parse("""{"task_id":"job","operation":"update","task":"only trains after noon"}""")?.taskId)
        for (cmd in listOf("pause", "resume", "status", "cancel")) {
            assertEquals(cmd, parse("""{"operation":"$cmd","task_id":"job"}""")?.operation)
            assertNull(parse("""{"operation":"$cmd"}"""))
        }
        assertNull(parse("""{"operation":"create","task":"inspect files","sudo":true}"""))
        assertNull(parse("""{"operation":"update","task_id":"job"}"""))
        assertNull(parse("""{"operation":"cancel","task_id":"job","task":"edit"}"""))
    }

    @Test fun acpUpdatesWaitForStepAndCodexSteersWithoutDuplicating() {
        for (canSteer in listOf(true, false)) {
            val handle = Fake().apply { steering = canSteer }
            var completed = 0
            val job = CallWork(task = "inspect", valid = { true }, question = {}, complete = { completed++ })
            job.attach(handle)
            job.receive(listOf(LinkEvent.Ready))
            job.control("pause")
            assertFalse(job.available())
            job.control("resume")
            assertEquals(if (canSteer) "steering" else "queued_for_next_step", job.control("update", "filter tasks"))
            assertEquals(1, job.version)
            assertTrue(job.control("status").contains("running"))
            if (canSteer) job.receive(listOf(LinkEvent.SteerFailed("filter tasks")))
            job.receive(listOf(LinkEvent.Done()))
            assertEquals(listOf("inspect", "filter tasks"), handle.prompts)
            assertEquals(0, completed)
            job.control("cancel")
            job.receive(listOf(LinkEvent.Done()))
            assertEquals(1, completed)
            assertTrue(handle.cancelled)
        }
    }

    @Test fun staleAgentCannotActAndOnlyTheLastMessageCanReportAnOutcome() {
        val handle = Fake()
        val finished = mutableListOf<String?>()
        val job = CallWork(task = "original", valid = { true }, question = { fail() }, complete = { finished += it.finding })
        job.isolatedTools = true
        job.attach(handle)
        job.receive(listOf(LinkEvent.Ready))
        assertEquals("queued_for_next_step", job.control("update", "revised"))
        assertFalse(job.available())
        job.receive(listOf(LinkEvent.Ask("old", Act(Act.Verb.Read), "file", "read"), LinkEvent.Done()))
        assertEquals(listOf("old:false:false"), handle.answers)
        assertTrue(job.available())
        job.receive(listOf(LinkEvent.Text("collecting"), LinkEvent.Text("""{"status":"done","summary":"В списке пять записей."}""", newItem = true), LinkEvent.Done()))
        assertEquals("В списке пять записей.", finished.single())
    }

    @Test fun codexWaitsForOutstandingSteerBeforeReportingAnOldTurn() {
        val sent = mutableListOf<JSONObject>()
        val link = CodexLink({ sent += JSONObject(it) }, ephemeral = true)
        link.open(null)
        link.read("""{"id":1,"result":{}}""")
        link.read("""{"id":2,"result":{"thread":{"id":"call"}}}""")
        link.prompt("first")
        link.read("""{"id":3,"result":{"turn":{"id":"one"}}}""")
        assertTrue(link.steer("edit"))
        assertTrue(link.read("""{"method":"turn/completed","params":{"threadId":"call","turn":{"id":"one","status":"completed"}}}""").isEmpty())
        val done = link.read("""{"id":4,"error":{"message":"late"}}""")
        assertEquals(listOf(LinkEvent.SteerFailed("edit"), LinkEvent.Done()), done)
    }

    @Test fun completedCodexMessageReplacesPartialDeltasAfterReconnection() {
        val link = CodexLink({}, ephemeral = true, fastCall = true)
        val work = CallWork(task = "inspect", valid = { true }, question = { fail() }, complete = { assertEquals("Нашли 37 коробок.", it.finding) })
        work.attach(Fake())
        work.receive(listOf(LinkEvent.Ready, LinkEvent.Text("partial"), LinkEvent.Retrying("offline"), LinkEvent.Text("tail")))
        val item = json("type" to "agentMessage", "id" to "i", "text" to """{"status":"done","summary":"Нашли 37 коробок."}""")
        work.receive(link.read(json("method" to "item/completed", "params" to json("item" to item)).toString()))
        work.receive(listOf(LinkEvent.Done()))
        assertEquals("Нашли 37 коробок.", work.outcome.finding)
    }

    @Test fun onlyAnOwnedEmptyCodexToolFormCanDeferPermissionToAndroid() {
        val link = CodexLink({}, ephemeral = true, fastCall = true)
        val request = """{"id":9,"method":"mcpServer/elicitation/request","params":{"mode":"form","serverName":"omalauncher-phone","requestedSchema":{"type":"object","properties":{}},"_meta":{"codex_approval_kind":"mcp_tool_call","tool_name":"phone_device_status","tool_params":{"section":"battery"}}}}"""
        fun ask(line: String) = link.read(line).single() as LinkEvent.Ask
        assertEquals("codex:tool:omalauncher-phone:phone_device_status", ask(request).key)
        assertTrue("battery" in ask(request).detail)
        assertEquals("codex:mcp:other", ask(request.replace("omalauncher-phone", "other")).key)
        assertEquals("codex:input:omalauncher-phone", ask(request.replace("form", "url")).key)
        assertEquals("codex:input:omalauncher-phone", ask(request.replace("properties", "missing")).key)
    }

    @Test fun codexIgnoresAStaleFinalAnswerUntilTheCorrectionActuallyAppears() {
        for (consumed in listOf(false, true)) {
            val link = CodexLink({}, ephemeral = true)
            link.open(null)
            link.read("""{"id":1,"result":{}}""")
            link.read("""{"id":2,"result":{"thread":{"id":"call"}}}""")
            link.prompt("one")
            link.read("""{"id":3,"result":{"turn":{"id":"t"}}}""")
            assertTrue(link.steer("edit"))
            link.read("""{"id":4,"result":{"turnId":"t"}}""")
            val delta = """{"method":"item/agentMessage/delta","params":{"itemId":"i","delta":"answer"}}"""
            assertTrue(link.read(delta).isEmpty())
            if (consumed) {
                link.read("""{"method":"item/completed","params":{"item":{"type":"userMessage","content":[{"type":"text","text":"edit"}]}}}""")
                assertEquals(LinkEvent.Text("answer"), link.read(delta).single())
            }
            val done = link.read("""{"method":"turn/completed","params":{"turn":{"status":"completed"}}}""")
            assertEquals(!consumed, LinkEvent.SteerFailed("edit") in done)
            assertEquals(1, done.count { it is LinkEvent.Done })
        }
    }

    @Test fun verifiedAnswersShareOneShortReceiptAndBlockersStayFailures() {
        val summary = CallSummary()
        summary.result("Первый результат.")
        summary.result("Второй результат.")
        summary.result("Второй результат.")
        assertEquals("Первый результат. Второй результат.", summary.text())
        assertEquals("Завершено.", CallSummary.combine(listOf("x".repeat(178), "Завершено.")))
        val job = CallWork(task = "read", valid = { true }, question = { fail() }, complete = { assertNull(it.finding) })
        job.attach(Fake())
        job.receive(listOf(LinkEvent.Ready, LinkEvent.Text("""{"status":"failed","summary":"Сначала войдите в приложение."}"""), LinkEvent.Done()))
        assertEquals("Сначала войдите в приложение.", job.outcome.detail)
        assertNull(job.outcome.finding)
    }

    @Test fun agentChoosesToolsWithoutAnApprovalCardOrPublishingSteps() = kotlinx.coroutines.runBlocking {
        val handle = Fake()
        val finished = mutableListOf<String?>()
        val prompts = mutableListOf<CallQuestion>()
        lateinit var job: CallWork
        job = CallWork(task = "inspect", valid = { true }, question = {
            prompts += it
            job.answer(it, "once")
        }, complete = { finished += it.finding })
        job.isolatedTools = true
        job.attach(handle)
        job.receive(listOf(LinkEvent.Ready, LinkEvent.Text("working..."),
            LinkEvent.Ask("ask", Act(Act.Verb.Run), "omalauncher version", "shell")))
        assertEquals(listOf("ask:true:false"), handle.answers)
        val seen = mutableListOf<List<String>>()
        val tools = CallTools(job, null, { fail(); error("unexpected MCP") }, command = {
            seen += it
            dev.omalauncher.linux.PhoneBridge.Answer.Ok(null)
        })
        tools.handle(listOf("version"))
        tools.handle(listOf("device-mcp-close"))
        tools.handle(listOf("ui", "tap"))
        tools.handle(listOf("unregistered"))
        assertEquals(listOf(listOf("version")), seen)
        assertTrue(prompts.isEmpty())
        assertTrue(finished.isEmpty())
        job.receive(listOf(LinkEvent.Text("""{"status":"done","summary":"Версия проверена."}"""), LinkEvent.Done()))
        assertEquals(listOf("Версия проверена."), finished)
        tools.handle(listOf("version"))
        assertEquals(1, seen.size)
    }

    @Test fun noRetryDuringOperationOrAfterCancellation() = kotlinx.coroutines.runBlocking {
        val handle = Fake()
        lateinit var job: CallWork
        job = CallWork(task = "inspect", valid = { true }, question = { job.answer(it, "once") }, complete = {})
        job.attach(handle)
        job.receive(listOf(LinkEvent.Ready))
        assertTrue(job.beginOperation("phone_control"))
        assertEquals("busy", job.control("update", "different"))
        assertEquals("stopped_outcome_unknown", job.control("cancel"))
        assertFalse(job.beginOperation("phone_control"))
    }

    @Test fun scopedAgentGetsPhoneAndVirtualDisplayOnlyWhenAvailable() {
        for (allowed in listOf(true, false)) {
            val sent = mutableListOf<JSONObject>()
            val link = CallAgentConfig("agy", "/work", folder.newFolder(), folder.newFolder(), allowed).link { sent += JSONObject(it) }
            link.open(null)
            link.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
            val servers = sent.last().getJSONObject("params").getJSONArray("mcpServers")
            assertEquals(if (allowed) 2 else 1, servers.length())
            assertEquals("omalauncher-phone", servers.getJSONObject(0).getString("name"))
            if (allowed) assertEquals("omalauncher-device", servers.getJSONObject(1).getString("name"))
        }
    }

    @Test fun oneReadyAgentServesSeveralIndependentGoalsAndForgetsCancelledTurns() {
        val connection = Fake()
        var releases = 0
        val channel = CallChannel { releases++ }
        channel.connect(connection)
        channel.receive(listOf(LinkEvent.Ready))
        assertTrue(connection.prompts.isEmpty())
        val results = mutableListOf<String?>()
        fun work(goal: String) = CallWork(task = goal, valid = { true }, question = {}, complete = { results += it.finding })
        for (i in 1..3) {
            val current = work("Проверь $i")
            channel.assign(current)
            assertEquals(i, connection.prompts.size)
            assertEquals(current.goal, connection.prompts.last())
            channel.receive(listOf(LinkEvent.Text("""{"status":"done","summary":"Результат $i."}"""), LinkEvent.Done()))
            assertEquals("Результат $i.", results.last())
            assertFalse(connection.closed)
            assertFalse(current.available())
        }
        channel.assign(work("отмена").also { assertFalse(it.ended) })
        channel.close()
        channel.receive(listOf(LinkEvent.Done()))
        channel.close()
        assertTrue(connection.closed)
        assertEquals(1, releases)
        assertEquals(4, results.size)
        assertNull(results.last())
    }

    @Test fun timeoutAllowsOneNewHandshakeOnlyBeforeTheFirstPrompt() = kotlinx.coroutines.runBlocking {
        val stale = CallChannel {}
        val first = Fake()
        stale.connect(first)
        val ready = CallChannel {}
        val link = Fake()
        ready.connect(link)
        var opens = 0
        stale.receive(listOf(LinkEvent.Failed("early", timedOut = true)))
        ready.receive(listOf(LinkEvent.Ready))
        val pending = stale.awaitStartup { opens++; ready }
        assertTrue(first.closed)
        assertSame(ready, pending)
        val current = CallWork(task = "inspect", valid = { true }, question = {}, complete = {})
        ready.assign(current)
        assertEquals(1, opens)
        assertTrue(first.prompts.isEmpty())
        assertEquals(listOf("inspect"), link.prompts)
        ready.receive(listOf(LinkEvent.Failed("late", timedOut = true)))
        assertNull(ready.awaitStartup { opens++; null })
        assertEquals(1, opens)
        assertEquals(CallState.Unconfirmed, current.outcome.state)
        assertTrue(link.closed)
        val denied = CallChannel {}
        denied.receive(listOf(LinkEvent.Failed("access denied")))
        assertNull(denied.awaitStartup { opens++; null })
        assertEquals(1, opens)
        val again = CallChannel {}
        again.receive(listOf(LinkEvent.Failed("early", timedOut = true)))
        val alsoTimedOut = CallChannel {}
        alsoTimedOut.receive(listOf(LinkEvent.Failed("early", timedOut = true)))
        assertNull(again.awaitStartup { opens++; alsoTimedOut })
        assertEquals(2, opens)
    }

    @Test fun aCancelledTaskCannotPassLateRepliesToAnotherGoal() {
        val channel = CallChannel {}
        val handle = Fake()
        channel.connect(handle)
        channel.receive(listOf(LinkEvent.Ready))
        val job = CallWork(task = "inspect", valid = { true }, question = {}, complete = { assertNull(it.finding) })
        channel.assign(job)
        job.control("cancel")
        assertTrue(handle.closed)
        assertTrue(channel.closed)
        channel.receive(listOf(LinkEvent.Text("late"), LinkEvent.Done()))
        assertNull(job.outcome.finding)
    }

    @Test fun startSnapshotRecallsCallsBeyondRecentMessagesAndSearchUsesOnlyVisibleText() {
        val tab = requireNotNull(hub().activeTab)
        for (n in 1..4) tab.chat.recordCall("old$n", "Итог разговора $n", false)
        tab.chat.onUserPrompt("уточнение ".repeat(110) + "Северный рейс 37\npassword=hiddenOnly")
        repeat(15) { tab.chat.onUserPrompt("ещё $it") }
        val snapshot = JSONObject(callDeckContext(tab))
        assertEquals(6, snapshot.getJSONArray("newest_first").length())
        val calls = snapshot.getJSONArray("recent_calls")
        assertEquals(3, calls.length())
        assertEquals("Итог разговора 4", calls.getString(0))
        assertFalse("Итог разговора 1" in snapshot.toString())
        assertTrue("Итог разговора 4" in callTaskContext(tab))
        fun read(raw: String) = readCallDeck(tab, requireNotNull(parseCallAction("id", "memory_read", JSONObject(raw))))
        assertTrue("Северный рейс 37" in read("""{"scope":"deck","query":"северный"}"""))
        assertFalse("hiddenOnly" in read("""{"scope":"deck","query":"hiddenOnly"}"""))
        assertEquals(4, JSONObject(read("""{"scope":"calls"}""")).getJSONArray("newest_first").length())
        assertNull(parseCallAction("id", "memory_read", JSONObject("""{"scope":"facts","query":"abc"}""")))
        tab.chat.reset()
        assertFalse("Итог разговора" in callDeckContext(tab))
    }

    @Test fun agentResultsMayNameTheSubjectButTheTranscriptCannotBeReplayed() {
        val task = "Сколько стоят лента и кабель вместе без доставки?"
        val answer = "Лента и кабель вместе без доставки стоят 850 рублей."
        fun parse(summary: String, status: String = "done") = CallWork.parseFinding(
            json("status" to status, "summary" to summary).toString(), task, status,
        )
        assertEquals(answer, parse(answer))
        assertNull(CallSummary.safeSentence(answer, listOf(task)))
        assertNull(parse(task))
        assertNull(parse("Запрос $task"))
        assertNull(parse("Код подтверждения 1234."))
        assertEquals("Куда?", parse("Куда?", "question"))
        val question = "Что выбрать — ранний выезд или кратчайшую поездку?"
        val ask = json("status" to "question", "summary" to question).toString()
        assertEquals(question, CallWork.parseFinding(ask, "Спроси меня, что выбрать — ранний выезд или кратчайшую поездку, и дождись ответа.", "question"))
        assertNull(CallWork.parseFinding(ask, question, "question"))
        assertNull(parse("Пароль?", "question"))
        assertEquals("850", parse("850"))
    }

    @Test fun liveIdentityAndTaskRulesDoNotAdvertiseTheAssistant() {
        val config = liveConfiguration("", "now").getJSONObject("session")
        val voice = config.getString("instructions")
        assertTrue("only when explicitly asked" in voice)
        assertTrue("Never reintroduce" in voice)
        assertTrue("practical effect" in voice)
        assertTrue("full revised goal" in voice)
        assertFalse("a witty, warm goose talking on a phone" in voice)
        val delegation = config.getJSONArray("tools").let { entries ->
            (0 until entries.length()).map(entries::getJSONObject).single { it.getString("name") == "delegate_task" }
        }
        assertTrue("Recency alone is never a match" in voice)
        assertTrue("External status checks are new read-only goals" in delegation.getString("description"))
        assertEquals(640, delegation.getJSONObject("parameters").getJSONObject("properties").getJSONObject("task").getInt("maxLength"))
        assertEquals("df8c833770756d77", promptDigest(VOICE_PROMPT))
    }

    @Test fun multilineDelegationPreservesConstraintsAndRejectsAnUnsafeLine() {
        fun task(goal: String) = parseCallAction("a", "delegate_task", JSONObject().put("task", goal))?.value
        assertEquals("Read the list.\nDo not change anything.", task("Read the list.\r\nDo not change anything."))
        assertNull(task("Review\npassword=1234\nKeep"))
        assertNull(task("Review\n\u202eKeep"))
        assertNull(task("Review\n\u0000Keep"))
        assertNull(task("Review\n" + "я".repeat(640)))
    }

    @Test fun callKeepsToolsButExcludesDeckRendererAndProtectsUncertainty() {
        val sent = mutableListOf<JSONObject>()
        val link = CallAgentConfig("codex", "/work", folder.newFolder(), folder.newFolder()).link { sent += JSONObject(it) }
        link.open(null)
        link.read("""{"id":1,"result":{}}""")
        link.read("""{"id":2,"result":{"data":[]}}""")
        val text = sent.single { it.optString("method") == "thread/start" }.getJSONObject("params").getString("developerInstructions")
        assertFalse("OpenUI" in text)
        assertFalse("Чат рендерит" in text)
        assertTrue("device_control" in text)
        assertTrue("update_plan" in text)
        assertTrue("every requested outcome" in text)
        val handle = Fake()
        val finished = mutableListOf<CallOutcome>()
        val work = CallWork(task = "Проверь доставку", valid = { true }, question = {}, complete = finished::add)
        work.attach(handle)
        work.receive(listOf(LinkEvent.Ready, LinkEvent.Text("""{"status":"unconfirmed","summary":"Не вижу подтверждения заказа."}"""), LinkEvent.Done()))
        val report = finished.single()
        assertEquals(CallState.Unconfirmed, report.state)
        assertEquals("Не вижу подтверждения заказа.", report.message("t").getString("reason"))
        assertNull(report.finding)
    }

    @Test fun agentContextIsSentOnChangesIncludingRemoval() {
        val config = CallAgentConfig("agy", "/work", folder.newFolder(), folder.newFolder(), shareDeck = true)
        config.deck = "first excerpt"
        assertTrue(config.request("one").contains("first excerpt"))
        assertFalse(config.request("two").contains("first excerpt"))
        config.deck = "updated excerpt"
        assertTrue(config.request("three").contains("updated excerpt"))
        config.deck = ""
        assertTrue(config.request("four").contains("[]"))
        assertFalse(config.request("five").contains("[]"))
    }

    @Test fun callCodexRoutesQuestionsByTurnAndNeverSpeaksSecretForms() {
        val sent = mutableListOf<JSONObject>()
        val link = CodexLink({ sent += JSONObject(it) }, ephemeral = true, fastCall = true)
        link.open(null)
        link.read("""{"id":1,"result":{}}""")
        link.read("""{"id":2,"result":{"data":[]}}""")
        link.read("""{"id":3,"result":{"thread":{"id":"call"}}}""")
        link.prompt("destination")
        link.read("""{"id":4,"result":{"turn":{"id":"a"}}}""")
        val params = json("threadId" to "call", "turnId" to "a")
        fun read(id: Int, method: String) = link.read(json("method" to method, "id" to id, "params" to params).toString())
        val field = json("id" to "city", "question" to "Куда едем?", "options" to JSONArray().put(json("label" to "Тула")))
        params.put("questions", JSONArray().put(field))
        val method = "item/tool/requestUserInput"
        val q = read(30, method).single() as LinkEvent.Question
        assertEquals(listOf("Тула"), q.choices)
        link.answerQuestion(q.id, "Тула")
        assertEquals("Тула", sent.last().getJSONObject("result").getJSONObject("answers")
            .getJSONObject("city").getJSONArray("answers").getString(0))
        field.put("isSecret", true)
        assertTrue(read(31, method).isEmpty())
        assertEquals(0, sent.last().getJSONObject("result").getJSONObject("answers").length())
        params.put("threadId", "foreign")
        assertTrue(read(32, "item/commandExecution/requestApproval").isEmpty())
        assertEquals(32, sent.last().getInt("id"))
        assertFalse(sent.last().toString().contains("accept"))
        params.put("threadId", "call").put("turnId", "old")
        assertTrue(read(33, "item/fileChange/requestApproval").isEmpty())
        assertFalse(sent.last().toString().contains("accept"))
    }

    @Test fun taskWithoutAReplyCannotLeakPermissionsToNewSession() {
        val sent = mutableListOf<JSONObject>()
        val link = CallAgentConfig("agy", "/work", folder.newFolder(), folder.newFolder()).link { sent += JSONObject(it) }
        link.open(null)
        link.read("""{"id":1,"result":{"protocolVersion":1}}""")
        link.read("""{"id":2,"result":{"sessionId":"own"}}""")
        assertTrue(link.read("""{"id":7,"method":"session/request_permission","params":{"sessionId":"other","options":[],"toolCall":{"title":"write"}}}""").isEmpty())
        assertEquals(7, sent.last().getInt("id"))
        assertFalse(sent.last().toString().contains("selected"))
    }


    @Test fun anExtendedQuestionIsNotForcedThroughTheRecapFilter() {
        val subject = "Compare examples. " + "Keep this subject and the steps in the original order. ".repeat(5) + "Which one?"
        fun read(q: String) = CallWork.parseFinding(JSONObject().put("status", "question").put("summary", q).toString(), "compare", "question")
        assertEquals(subject, read(subject))
        assertNull(read("https://private.example/?id=12345678"))
        assertNull(read("a".repeat(641)))
    }

    private fun page(count: Int, more: Boolean = false) = JSONObject().put("status", "sequence")
        .put("more", more).put("guide", "One choice per item").put("items", JSONArray((1..count).map {
            JSONObject().put("key", "n$it").put("question", "Option $it, keep it?")
        })).toString()

    private fun CallWork.response(value: String) =
        receive(listOf(LinkEvent.Text(value), LinkEvent.Done()))

    @Test fun aSeriesQueuesWhileOnlyOneWriterRunsAndDrainsOnlyAnswersAfterHangup() {
        val events = mutableListOf<CallQuestion>()
        val link = Fake()
        val work = CallWork(task = "reviews", valid = { true }, question = { events += it }, complete = { fail() })
        work.attach(link)
        work.receive(listOf(LinkEvent.Ready))
        work.response(page(3))
        assertEquals(1, events.size)
        work.answer(events.first(), "keep")
        assertEquals(2, events.size)
        work.answer(events.first(), "duplicate")
        assertTrue(work.beginOperation("verify"))
        work.endOperation()
        work.answer(events.last(), "change")
        assertEquals(3, events.size)
        assertEquals(2, link.prompts.size)
        var stage: CallState? = null
        assertTrue(work.detach { stage = it.state })
        work.response("""{"status":"done","summary":"First unchanged."}""")
        assertTrue(link.prompts.last().contains("change"))
        assertEquals(3, link.prompts.size)
        work.response("""{"status":"done","summary":"Second updated."}""")
        assertEquals(CallState.Partial, stage)
        assertTrue(work.ended)
        assertEquals(3, link.prompts.size)
    }

    @Test fun voiceStopDoesNotDispatchTheRestOrTurnAnInterruptedWriteIntoSuccess() {
        val link = Fake()
        val events = mutableListOf<CallQuestion>()
        val work = CallWork(task = "compare", valid = { true }, question = { events += it }, complete = {})
        work.attach(link)
        work.receive(listOf(LinkEvent.Ready))
        work.response(page(2))
        work.answer(events.first(), "a")
        work.answer(events.last(), "b")
        assertEquals("stopped_outcome_unknown", work.control("cancel"))
        work.response("""{"status":"done","summary":"First result."}""")
        assertEquals(2, link.prompts.size)
        assertEquals(CallState.Cancelled, work.outcome.state)
    }

    private fun review(link: Fake, prompts: MutableList<CallQuestion>, count: Int = 3) =
        CallWork(task = "reviews", valid = { true }, question = { prompts += it }, complete = {}).apply {
            attach(link)
            receive(listOf(LinkEvent.Ready))
            response(page(count))
        }

    @Test fun noApprovalIsLostWhenTheOwnerHangsUpBetweenQuestions() {
        val link = Fake()
        val prompts = mutableListOf<CallQuestion>()
        val work = review(link, prompts)
        assertTrue(work.answer(prompts.first(), "keep"))
        work.response("""{"status":"done","summary":"First unchanged."}""")
        var result: CallOutcome? = null
        assertTrue(work.detach { result = it })
        assertEquals(CallOutcome(CallState.Partial, "First unchanged."), result)
        assertEquals(2, link.prompts.size)
    }

    @Test fun anUnverifiedWriteOutranksAnOptimisticFinalMessage() {
        val link = Fake()
        val prompts = mutableListOf<CallQuestion>()
        val work = review(link, prompts, 2)
        assertTrue(work.answer(prompts.first(), "keep"))
        assertTrue(work.answer(prompts.last(), "change"))
        work.response("""{"status":"done","summary":"First unchanged."}""")
        work.response("""{"status":"unconfirmed","summary":"No receipt."}""")
        work.response("""{"status":"done","summary":"All changes confirmed."}""")
        assertEquals(CallState.Partial, work.outcome.state)
        assertFalse(work.outcome.detail.orEmpty().contains("All changes confirmed"))
        assertTrue(work.outcome.detail.orEmpty().contains("First unchanged"))
    }

    @Test fun aFailedCheckpointMustLeaveTheSameQuestionOpenAndNeverStartWork() {
        val link = Fake()
        val prompts = mutableListOf<CallQuestion>()
        val work = review(link, prompts)
        work.onDecisions = { false }
        assertFalse(work.answer(prompts.first(), "keep"))
        assertEquals(1, prompts.size)
        assertEquals(1, link.prompts.size)
        work.onDecisions = { true }
        assertTrue(work.answer(prompts.first(), "keep"))
        assertEquals(2, link.prompts.size)
    }

    @Test fun aNewPageMustNotReuseAnEarlierKey() {
        val prompts = mutableListOf<CallQuestion>()
        val link = Fake()
        val work = CallWork(task = "review", valid = { true }, question = { prompts += it }, complete = {})
        work.attach(link)
        work.receive(listOf(LinkEvent.Ready))
        work.response(page(1, more = true))
        assertTrue(work.answer(prompts.first(), "keep"))
        work.response("""{"status":"done","summary":"Option unchanged."}""")
        assertEquals("next", JSONObject(link.prompts.last()).getString("step"))
        work.response(page(1))
        assertTrue(work.ended)
        assertNotEquals(CallState.Finished, work.outcome.state)
        assertEquals(1, prompts.size)
        assertEquals(3, link.prompts.size)
    }

    @Test fun correctionsAreOnlyForAnExactDecisionThatHasNotStarted() {
        val link = Fake()
        val prompts = mutableListOf<CallQuestion>()
        val work = review(link, prompts)
        val first = SpokenQuestion(work.id, prompts.first())
        assertTrue(work.answer(first.question, "keep"))
        val second = SpokenQuestion(work.id, prompts.last())
        assertTrue(work.answer(second.question, "Friday"))
        val third = SpokenQuestion(work.id, prompts.last())
        fun amend(q: SpokenQuestion, text: String): String {
            val args = JSONObject().put("operation", "amend").put("task_id", q.taskId)
                .put("question_id", q.token).put("answer", text)
            val action = requireNotNull(parseCallAction("amend", "delegate_task", args))
            assertEquals("amend", action.operation)
            return work.amend(requireNotNull(action.questionId), action.value)
        }
        assertEquals("already_started", amend(first, "change"))
        assertEquals("answer_not_matched", amend(third, "Tuesday"))
        work.onDecisions = { false }
        assertEquals("decision_not_saved", amend(second, "Tuesday"))
        work.onDecisions = { true }
        assertEquals("amended", amend(second, "Saturday"))
        assertEquals(2, link.prompts.size)
        assertTrue(work.waiting)
        work.response("""{"status":"done","summary":"First unchanged."}""")
        assertEquals("Saturday", JSONObject(link.prompts.last()).getString("choice"))
        assertEquals("already_started", amend(second, "Wednesday"))
        assertSame(third.question, prompts.last())
        assertEquals(3, link.prompts.size)
    }

    @Test fun questionTimeoutClosesInputAndDrainsOnlyAcceptedDecisions() {
        val link = Fake()
        val prompts = mutableListOf<CallQuestion>()
        val work = review(link, prompts)
        assertTrue(work.answer(prompts.first(), "keep"))
        assertTrue(work.answer(prompts.last(), "Friday"))
        work.expireQuestion()
        assertFalse(work.waiting)
        assertFalse(work.answer(prompts.last(), "late"))
        work.response("""{"status":"done","summary":"First unchanged."}""")
        work.response("""{"status":"done","summary":"Second updated."}""")
        assertEquals(3, link.prompts.size)
        assertEquals(CallState.Partial, work.outcome.state)
    }

    @Test fun aReadOnlyFollowupCannotReopenASealedPageOrEraseItsResults() {
        val link = Fake()
        val prompts = mutableListOf<CallQuestion>()
        val work = review(link, prompts, 1)
        assertTrue(work.answer(prompts.first(), "keep"))
        work.response("""{"status":"done","summary":"First unchanged."}""")
        assertEquals("finish", JSONObject(link.prompts.last()).getString("step"))
        work.response("""{"status":"question","summary":"Do you want any other changes?"}""")
        assertTrue(work.ended)
        assertEquals(CallState.Partial, work.outcome.state)
        assertEquals("First unchanged.", work.outcome.detail)
        assertEquals(1, prompts.size)
    }

    @Test fun readyBeforeAttachDoesNotDropOrDuplicateTheFirstPrompt() {
        val link = Fake()
        val work = CallWork(task = "inspect", valid = { true }, question = {}, complete = {})
        val recorded = mutableListOf<dev.omalauncher.assistant.TraceKind>()
        work.progress = { recorded += it }
        work.receive(listOf(LinkEvent.Ready))
        assertTrue(recorded.none { it == dev.omalauncher.assistant.TraceKind.Sent })
        work.attach(link)
        work.receive(listOf(LinkEvent.Ready))
        assertEquals(listOf("inspect"), link.prompts)
        assertEquals(1, recorded.count { it == dev.omalauncher.assistant.TraceKind.Sent })
    }

    private class Fake : AgentSessionHandle {
        var reports = 0
        override fun requestCallReport(): Boolean { reports++; return true }
        var steering = false
        override fun sendSteer(text: String) = steering
        var guarded = false
        var closed = false
        var cancelled = false
        val prompts = mutableListOf<String>()
        val answers = mutableListOf<String>()
        override fun guardVoiceTurn(on: Boolean) { guarded = on }
        override fun sendPrompt(text: String) { prompts += text }
        override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?): Boolean {
            answers += "$id:$allow:$always"
            return true
        }
        override fun sendQuestionAnswer(id: String, answer: String?) { answers += "$id:$answer" }
        override fun sendCancel() { cancelled = true }
        override fun close() { closed = true }
    }
}
