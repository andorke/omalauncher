package dev.omalauncher.voice

import dev.omalauncher.digitalassistant.state.AssistantPrefsStore
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.voice.live.*
import dev.omalauncher.R
import dev.omalauncher.digitalassistant.ui.GooseEmotion
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PetrCallTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aMutedMicDoesNotConcealWhatPetrIsDoing() {
        fun face(work: Boolean = false, approval: Boolean = false, reply: Boolean = false, result: GooseEmotion? = null) =
            callEmotion(ready = true, muted = true, working = work, pending = approval, audible = reply,
                listening = false, responding = false, feedback = result)
        assertEquals(GooseEmotion.Sleep, face())
        assertEquals(GooseEmotion.Work, face(work = true))
        assertEquals(GooseEmotion.Suspicious, face(work = true, approval = true, reply = true))
        assertEquals(GooseEmotion.Speak, face(reply = true, work = true))
        assertEquals(GooseEmotion.Done, face(result = GooseEmotion.Done))
        assertEquals(GooseEmotion.Error, face(work = true, result = GooseEmotion.Error))
    }

    @Test fun statusUsesActualActivityAndPrioritizesOwnerInput() {
        val question = SpokenQuestion("task", CallQuestion("two", "private question"))
        assertEquals(0, callActivity(null, "", false, 0))
        assertEquals(R.string.petr_status_answer, callActivity(question, "", false, 0))
        assertEquals(R.string.petr_status_linux, callActivity(null, "linux", true, 0))
        assertEquals(R.string.petr_status_search, callActivity(null, "SearchWeb", true, 0))
        assertEquals(R.string.petr_status_app, callActivity(null, "device", true, 0))
        assertEquals(R.string.petr_status_progress, callActivity(null, "Other", true, 0))
        assertEquals(0, callActivity(null, "device", false, 0))
        assertEquals(R.string.petr_status_unverified, callActivity(null, "device", false, R.string.petr_status_unverified))
    }

    @Test fun requiresTheFullModelEvenIfTheServerReturnsAnAlias() {
        assertTrue(matchesLiveModel("gpt-realtime-2.1"))
        assertTrue(matchesLiveModel("gpt-realtime-2.1-2026-12-17"))
        assertFalse(matchesLiveModel("gpt-realtime-2.1-mini"))
        assertFalse(matchesLiveModel(""))
    }

    @Test fun oldProfilesNeverExpandTheirAudienceImplicitly() {
        val old = LiveProfile.decode("""{"v":1,"data":{"key":"test","facts":"11:00","shareDeck":true}}""")
        assertFalse(old.shareAgents)
        assertFalse(old.shareDeck)
        val withoutKey = old.copy(key = "", shareAgents = true)
        assertEquals(withoutKey, LiveProfile.decode(withoutKey.encode()))
        assertFalse(old.toString().contains("test"))
    }

    @Test fun personalBuildAlwaysReadsOriginWithoutSharingFactsWithOtherAgents() {
        val existing = """{"v":2,"data":{"key":"existing","facts":"11:00","shareDeck":false,"shareAgents":false}}"""
        assertFalse(LiveProfile.decode(existing).shareDeck)
        val allowed = LiveProfile.decode(existing, ownerOptIn = true)
        assertTrue(allowed.shareDeck)
        assertFalse(allowed.shareAgents)
        assertEquals("11:00", allowed.facts)
        val optOut = allowed.copy(shareDeck = false).encode()
        assertTrue(LiveProfile.decode(optOut, ownerOptIn = true).shareDeck)
        assertFalse(LiveProfile.decode(optOut).shareDeck)
        assertTrue(LiveProfile.decode(existing.replace("existing", ""), ownerOptIn = true).shareDeck)
        assertTrue(LiveProfile.decode("""{"v":1,"data":{"key":"existing"}}""", ownerOptIn = true).shareDeck)
        assertTrue(LiveProfile.decode(existing.replace("\"v\":2", "\"v\":3"), ownerOptIn = true).shareDeck)
    }

    @Test fun greetingUsesTheSameGateOnceAndYieldsToTheOwnerOrAReport() {
        var time = 0L
        fun opening() = CallTurns { time }.also { it.readyToGreet() }
        val call = opening()
        time = 449
        assertFalse(call.takeResponse(false))
        time++
        assertTrue(call.takeResponse(false))
        assertTrue(call.greeting && call.announcing)
        assertTrue(call.created("hello"))
        assertTrue(call.done("hello"))
        call.readyToGreet()
        time += 1500
        assertFalse(call.takeResponse(false))
        val early = opening()
        early.listen("user")
        early.dismissCandidate()
        val busy = opening()
        val muted = opening()
        muted.skipGreeting()
        time += 450
        assertFalse(early.takeResponse(false))
        assertFalse(muted.takeResponse(false))
        assertTrue(busy.takeResponse(false, notice = true))
        assertFalse(busy.greeting)
        val delayed = opening()
        time += 3000
        assertFalse(delayed.takeResponse(false))
    }

    @Test fun greetingYieldsBeforeAudioAndDoesNotCancelTheNextReport() {
        for (created in listOf(false, true)) {
            var time = 0L
            val call = CallTurns { time }
            call.readyToGreet()
            time = 450
            assertTrue(call.takeResponse(false))
            if (created) assertTrue(call.created("hello"))
            assertEquals(created, call.cancelGreeting())
            if (!created) assertTrue(call.created("hello"))
            assertFalse(call.accepts("hello"))
            assertFalse(call.cancelGreeting())
            assertTrue(call.done("hello"))
            time += 2500
            assertTrue(call.takeResponse(false, notice = true))
            assertTrue(call.created("report"))
            assertFalse(call.cancelGreeting())
            assertTrue(call.accepts("report"))
        }
    }

    @Test fun confirmedFactEditsDoNotReviveStaleValuesOrSilentlyEvictOtherFacts() {
        val first = LiveProfile().editFact("save", "coffee", null)
        val second = first.editFact("replace", "tea", "coffee")
        assertEquals("tea", second.facts)
        assertTrue(runCatching { second.editFact("forget", "", "coffee") }.isFailure)
        assertEquals("", second.editFact("forget", "", "tea").facts)
        assertNull(parseCallAction("n", "memory_save", JSONObject("""{"operation":"forget"}""")))
        assertNull(parseCallAction("n", "memory_save", JSONObject("""{"fact":"password=1234"}""")))
        assertTrue(runCatching { LiveProfile(facts = "x".repeat(1200)).editFact("save", "more", null) }.isFailure)
    }

    @Test fun defaultsToVoiceButRetainsPreviousSettingsAndAnExplicitOptOut() {
        val file = tmp.newFile()
        val store = AssistantPrefsStore(file)
        assertTrue(store.load().voiceCall)
        file.writeText("""{"v":1,"data":{"alwaysOn":false,"lastDock":"left","attachScreenContext":false}}""")
        val previous = store.load()
        assertTrue(previous.voiceCall)
        assertFalse(previous.usesVoiceCall(hasKey = false))
        assertTrue(previous.usesVoiceCall(hasKey = true))
        assertFalse(previous.alwaysOn)
        assertEquals(DockEdge.Left, previous.lastDock)
        assertFalse(previous.attachScreenContext)
        assertTrue(store.save(previous.copy(voiceCall = false)))
        assertFalse(AssistantPrefsStore(file).load().voiceCall)
        assertFalse(AssistantPrefsStore(file).load().usesVoiceCall(hasKey = true))
    }

    @Test fun onlyTypedCommandsReachThePhone() {
        fun action(value: String) = parseCallAction("id", "phone_action", JSONObject().put("action", value))
        assertEquals("battery", action("battery")?.value)
        assertNull(action("sms"))
        assertNull(action("volume media 100"))
        assertNull(action("battery\nlaunch"))
        assertNull(parseCallAction("id", "phone_action", JSONObject().put("action", "battery").put("other", "x")))
        assertNull(parseCallAction("id", "look_at_screen", JSONObject()))
        assertNull(parseCallAction("id", "delegate_task", JSONObject().put("task", "ok\u202eabc")))
        assertNull(parseCallAction("id", "memory_save", JSONObject().put("fact", "a".repeat(241))))
        assertNotNull(parseCallAction("id", "delegate_task", JSONObject().put("task", "Check tests")))
    }

    @Test fun flashlightUsesExplicitIdempotentActionsAdvertisedToTheModel() {
        val tools = liveConfiguration("", "now", phoneFallback = true).getJSONObject("session").getJSONArray("tools")
        val phone = (0 until tools.length()).map(tools::getJSONObject).single { it.getString("name") == "phone_action" }
        val options = phone.getJSONObject("parameters").getJSONObject("properties").getJSONObject("action").getJSONArray("enum")
        for (command in listOf("torch_on", "torch_off")) {
            assertTrue(command, (0 until options.length()).any { options.getString(it) == command })
            assertEquals(command, parseCallAction("a", "phone_action", JSONObject().put("action", command))?.value)
        }
        for (command in listOf("torch", "torch_toggle", "torch_on\ncall", "modes torch on")) {
            assertNull(parseCallAction("a", "phone_action", JSONObject().put("action", command)))
        }
        assertNull(parseCallAction("a", "phone_action", JSONObject().put("action", "torch_on").put("other", true)))
    }

    @Test fun launcherTasksStayPrivateAndSeparateFromAnyExternalSource() {
        val request = parseCallAction("one", "phone_action", JSONObject().put("action", "tasks_list"))
        assertEquals("tasks_list", request?.value)
        val data = """{"tasks":[{"id":"internal-id","title":"Проверить макет","status":"Waiting","nextStep":"private-step"},
            {"title":"password=12345678","status":"Waiting"}]}"""
        val response = callTaskList(data)
        assertTrue("Проверить макет" in response)
        for (hidden in listOf("private-step", "internal-id", "12345678")) assertFalse(hidden in response)
        assertEquals("Omalauncher", JSONObject(response).getString("source"))
        val config = liveConfiguration("", "now").getJSONObject("session").getString("instructions")
        assertFalse(config.contains("phone_action"))
        assertFalse(config.contains("com.microsoft.todos"))
        assertTrue(config.contains("delegate_task"))
        assertTrue(config.contains("first person"))
        assertTrue(config.contains("Never announce a handoff"))
        assertTrue(config.contains("never proves an external order was cancelled"))
        assertFalse(config.contains("not shared"))
    }

    @Test fun onlyAnExplicitNewObservationCanReadTheCurrentScreen() {
        fun read(args: String) = parseCallAction("abc", "delegate_task", JSONObject(args))
        assertTrue(read("""{"task":"Read the screen","current_screen":true}""")!!.currentScreen)
        assertFalse(read("""{"task":"Read my list"}""")!!.currentScreen)
        assertNull(read("""{"task":"Read the screen","current_screen":"yes"}"""))
        assertNull(read("""{"operation":"status","task_id":"x","current_screen":true}"""))
        val config = CallAgentConfig("agy", ".", tmp.root, tmp.root)
        config.observation = "VISIBLE_ONCE"
        assertTrue("VISIBLE_ONCE" in config.request("Read the screen"))
        assertFalse("VISIBLE_ONCE" in config.request("What next?"))
    }

    @Test fun sessionUsesPcmAndDelegatesEveryActionToTheOriginByDefault() {
        val session = liveConfiguration("a".repeat(1500), "12").getJSONObject("session")
        val audio = session.getJSONObject("audio")
        assertEquals("gpt-transcribe", audio.getJSONObject("input").getJSONObject("transcription").getString("model"))
        for (dir in listOf("input", "output")) {
            val format = audio.getJSONObject(dir).getJSONObject("format")
            assertEquals(24000, format.getInt("rate"))
            assertEquals("audio/pcm", format.getString("type"))
        }
        val detection = audio.getJSONObject("input").getJSONObject("turn_detection")
        assertFalse(detection.getBoolean("interrupt_response"))
        assertFalse(detection.getBoolean("create_response"))
        assertFalse(session.getString("instructions").contains("a".repeat(1201)))
        val tools = session.getJSONArray("tools")
        assertEquals(setOf("delegate_task", "memory_read", "memory_save", "wait_for_user"),
            (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }.toSet())
    }

    @Test fun aRecapMustNeverFallBackToQuotingTheConversation() {
        val summary = CallSummary()
        summary.topic("Private phrase that belongs only to the call")
        assertTrue(summary.text().isEmpty())
    }

    @Test fun aShortClickOrStaleAudioCannotCutPlayback() {
        val gate = CallInput {}
        val click = ByteArray(960).also { it[1] = 125 }
        val word = ByteArray(960) { if (it % 2 == 0) 0 else if (it < 480) 3 else -3 }
        repeat(30) { gate.offer(click) }
        assertFalse(gate.recentVoice(false))
        repeat(4) { gate.offer(word) }
        assertTrue(gate.recentVoice(false))
        assertFalse(gate.recentVoice(true))
        repeat(2) { gate.offer(word) }
        assertTrue(gate.recentVoice(true))
        repeat(25) { gate.offer(ByteArray(960)) }
        assertFalse(gate.recentVoice(false))
        repeat(6) { gate.offer(word) }
        gate.mute(true)
        gate.mute(false)
        assertFalse(gate.recentVoice(true))
    }

    @Test fun silenceHasNoAutomaticContinuationOrSecondTool() {
        val turns = CallTurns()
        assertTrue(turns.listen("noise"))
        assertFalse(turns.probe(false))
        assertFalse(turns.takeResponse(false, notice = true))
        turns.dismissCandidate()
        assertFalse(turns.committed("noise"))
        assertTrue(turns.listen("side"))
        assertTrue(turns.probe(true))
        assertTrue(turns.committed("side"))
        assertTrue(turns.takeResponse(false))
        assertTrue(turns.created("first"))
        assertNotNull(parseCallAction("call", "wait_for_user", JSONObject()))
        assertNull(parseCallAction("call", "wait_for_user", JSONObject().put("task", "bad")))
        turns.silent()
        assertFalse(turns.accepts("first"))
        turns.done("first")
        assertFalse(turns.takeResponse(false))
    }

    @Test fun inactiveInputHoldsOnlyTheLeadInAndMuteDiscardsIt() {
        val sent = mutableListOf<Int>()
        val gate = CallInput { sent.add(it.first().toInt()) }
        val quiet = ByteArray(960)
        repeat(30) {
            quiet[0] = it.toByte()
            gate.offer(quiet)
        }
        assertTrue(sent.isEmpty())
        val sound = ByteArray(960).also { it[0] = 100 }
        gate.offer(sound)
        assertEquals((20..29).toList() + 100, sent)
        gate.inSpeech = true
        repeat(120) { gate.offer(quiet) }
        assertEquals(131, sent.size)
        gate.inSpeech = false
        repeat(120) { gate.offer(quiet) }
        assertEquals(230, sent.size)
        gate.mute(true)
        gate.offer(sound)
        gate.mute(false)
        gate.offer(sound)
        assertEquals(231, sent.size)
    }

    @Test fun brokenProxySettingsCannotFallBackToDirect() {
        val home = tmp.newFolder()
        assertNull(liveProxy(home))
        val config = java.io.File(home, dev.omalauncher.linux.ProxyBridge.CONFIG_REL_PATH)
        requireNotNull(config.parentFile).mkdirs()
        config.writeText("""{"enabled":true,"wrappers":[]}""")
        assertTrue(runCatching { liveProxy(home) }.isFailure)
        config.writeText("""{"enabled":false}""")
        assertNull(liveProxy(home))
        config.writeText("{")
        assertTrue(runCatching { liveProxy(home) }.isFailure)
    }
}
