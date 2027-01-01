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
    @Test fun speechWhileConnectingDoesNotEscapeOrCompeteWithAnOpening() {
        val packets = mutableListOf<ByteArray>()
        val input = CallInput { packets.add(it) }
        val speech = ByteArray(960) { 40 }
        repeat(15) { input.observeOpening(speech) }
        assertTrue(input.recentVoice(false))
        assertTrue(packets.isEmpty())
        repeat(32) { input.offer(ByteArray(960)) }
        assertFalse(input.recentVoice(false))
        assertTrue(packets.isEmpty())
        input.mute(true)
        repeat(15) { input.observeOpening(speech) }
        assertFalse(input.recentVoice(false))
    }

    @get:Rule val tmp = TemporaryFolder()

    @Test fun lockRequiresAnActiveMicrophoneServiceAndExplicitPersonalAccess() {
        for (personal in listOf(false, true)) {
            val policy = CallLockPolicy(personal)
            for (foreground in listOf(false, true)) {
                assertTrue(policy.contextAllowed(unlocked = true, foreground = foreground))
                assertEquals(personal && foreground, policy.contextAllowed(unlocked = false, foreground = foreground))
                assertEquals(personal && foreground, policy.audioAllowed(false, foreground, recording = false))
                assertEquals(foreground, policy.audioAllowed(false, foreground, recording = true))
                assertEquals(personal && foreground, policy.keepIdleCall(false, foreground))
                assertFalse(policy.keepIdleCall(true, foreground))
            }
        }
    }

    @Test fun phaseAndItemOrderAreIndependentOfTranscriptArrival() {
        val reply = SpokenReply()
        fun part(id: String, value: String) = JSONObject().put("item_id", id).put("transcript", value)
        fun message(id: String, phase: String) = JSONObject().put("type", "message").put("id", id).put("phase", phase)
        reply.accept(part("b", "Found."), true)
        reply.accept(part("a", "Looking."), true)
        reply.accept(part("a", "Duplicate."), true)
        reply.finish(JSONObject().put("output", org.json.JSONArray().put(message("a", "commentary")).put(message("b", "final_answer"))))
        assertEquals("Looking. Found.", reply.text)
        assertFalse(reply.onlyPreamble)
        reply.clear()
        reply.accept(part("a", "Looking."), true)
        assertFalse(reply.onlyPreamble)
        reply.finish(JSONObject().put("output", org.json.JSONArray().put(message("a", "commentary"))))
        assertTrue(reply.onlyPreamble)
        val items = linkedMapOf("a" to 0L, "b" to 24000L)
        assertEquals(listOf("a" to 500L, "b" to 0L), unplayedAudio(items, 12000L, 72000L))
        assertEquals(listOf("b" to 250L), unplayedAudio(items, 30000L, 72000L))
        assertTrue(unplayedAudio(items, 72000L, 72000L).isEmpty())
    }

    @Test fun onlyUnlockedLiveToolsIncludeStandingPreferences() {
        fun session(enabled: Boolean) = liveConfiguration("", "now", preferences = enabled).getJSONObject("session")
        assertTrue(session(true).getJSONArray("tools").toString().contains("manage_preferences"))
        assertFalse(session(false).getJSONArray("tools").toString().contains("manage_preferences"))
        assertFalse(lockedCallConfiguration(true).getJSONObject("session").getJSONArray("tools").toString().contains("manage_preferences"))
        assertEquals("low", session(true).getJSONObject("reasoning").getString("effort"))
        assertNull(parseCallAction("a", "manage_preferences", JSONObject("""{"operation":"read","task":"send"}""")))
        assertNull(parseCallAction("a", "manage_preferences", JSONObject("""{"operation":"decide","choice":"later"}""")))
    }

    @Test fun voicePreferenceAndDecisionChoicesValidateStrictly() {
        val session = liveConfiguration("", "now", preferences = true).getJSONObject("session")
        val tools = session.getJSONArray("tools")
        val prefTool = (0 until tools.length()).map { tools.getJSONObject(it) }
            .single { it.getString("name") == "manage_preferences" }
        val props = prefTool.getJSONObject("parameters").getJSONObject("properties")
        assertEquals("boolean", props.getJSONObject("voice").getString("type"))
        val choices = props.getJSONObject("choice").getJSONArray("enum")
        assertEquals(listOf("open", "later", "done", "dismiss"), List(choices.length()) { choices.getString(it) })
        assertTrue(session.getString("instructions").contains("voice controls proactive suggestions"))
        assertNotNull(parseCallAction("v1", "manage_preferences", JSONObject("""{"operation":"set","version":0,"voice":true}""")))
        assertNotNull(parseCallAction("v2", "manage_preferences", JSONObject("""{"operation":"set","version":1,"scope":"chat","voice":false}""")))
        assertNull(parseCallAction("v3", "manage_preferences", JSONObject("""{"operation":"set","version":0,"voice":"true"}""")))
        for (choice in listOf("open", "later", "done", "dismiss")) {
            assertNotNull(parseCallAction("d-$choice", "manage_preferences", JSONObject("""{"operation":"decide","id":"abcdef123456","choice":"$choice"}""")))
        }
        assertNull(parseCallAction("d-bad", "manage_preferences", JSONObject("""{"operation":"decide","id":"abcdef123456","choice":"run"}""")))
    }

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

    @Test fun gooseGreetingAndWorkCueUseDifferentNonRepeatingSpeechWithoutPromisingCompletion() {
        val greetings = List(48) { PetrVoiceLines.greeting() }
        assertTrue(greetings.toSet().size >= 5)
        assertTrue(greetings.all { it.contains("га", ignoreCase = true) && "Пётр" !in it })
        assertTrue(greetings.zipWithNext().none { it.first == it.second })
        val cue = CallStartCue()
        cue.accept(4, "weather", 1_000)
        cue.accept(4, "hours", 1_100)
        assertFalse(cue.ready(4, 1_350) { true })
        assertTrue(cue.ready(4, 1_900) { it == "hours" })
        cue.consume()
        cue.accept(4, "more", 2_500)
        assertFalse(cue.ready(4, 3_400) { true })
        cue.accept(5, "old", 4_000)
        assertFalse(cue.ready(6, 5_000) { true })
        cue.accept(6, "cancelled", 6_000)
        assertFalse(cue.ready(6, 7_000) { false })
        cue.accept(7, "late", 7_000)
        assertFalse(cue.ready(7, 17_000) { true })
        val slow = CallTurns { 1_000L }
        assertFalse(slow.takeResponse(false))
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
        time += 1_400
        assertTrue(delayed.takeResponse(false))
        val stale = opening()
        time += 10_000
        assertFalse(stale.takeResponse(false))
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
        assertTrue(config.contains("no spoken preamble"))
        assertTrue(config.contains("Stay silent before every fresh check"))
        assertFalse(config.contains("Only for genuinely slow or multi-step work"))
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

    @Test fun aCloseMicrophoneUsesNearFieldProcessingAndTheLoudspeakerUsesFarField() {
        val audio = liveConfiguration("", "").getJSONObject("session").getJSONObject("audio")
        assertEquals("near_field", audio.getJSONObject("input").getJSONObject("noise_reduction").getString("type"))
        val patch = inputProcessing(true).getJSONObject("session")
        assertFalse(patch.has("tools") || patch.has("instructions"))
        val input = patch.getJSONObject("audio").getJSONObject("input")
        assertEquals("far_field", input.getJSONObject("noise_reduction").getString("type"))
        assertFalse(input.has("turn_detection"))
        val locked = lockedCallConfiguration(true).getJSONObject("session")
        assertEquals("wait_for_user", locked.getJSONArray("tools").getJSONObject(0).getString("name"))
        assertEquals(1, locked.getJSONArray("tools").length())
        assertEquals(24000, locked.getJSONObject("audio").getJSONObject("input").getJSONObject("format").getInt("rate"))
    }

    @Test fun automaticRoutingPreservesManualChoicesAndAvoidsAmbiguousHeadsets() {
        val sco = android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        val le = android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
        val cable = android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
        val usb = android.media.AudioDeviceInfo.TYPE_USB_HEADSET
        val speaker = android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val phone = android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        val music = android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        for (type in listOf(sco, le, cable, usb)) {
            assertEquals(2, headsetIndex(phone, listOf(speaker, music, type), false))
            assertNull(headsetIndex(speaker, listOf(type), true))
            assertNull(headsetIndex(type, listOf(sco, le, usb), false))
        }
        assertNull(headsetIndex(phone, listOf(music, speaker), false))
        assertNull(headsetIndex(phone, listOf(sco, le), false))
        assertNull(headsetIndex(phone, listOf(cable, cable), false))
    }

    @Test fun quietSpeechOnAHeadsetDoesNotLowerTheInterruptionThreshold() {
        var sent = 0
        val gate = CallInput { sent++ }
        val low = ByteArray(960).also { pcm ->
            for (i in 0 until 480) {
                val value = if (i % 120 < 60) 36 else -36
                pcm[i * 2] = value.toByte()
                pcm[i * 2 + 1] = (value shr 8).toByte()
            }
        }
        repeat(12) { gate.offer(low) }
        assertFalse(gate.recentVoice(false))
        gate.headset(true)
        repeat(12) { gate.offer(low) }
        assertEquals(12, sent)
        assertTrue(gate.recentVoice(false))
        assertFalse(gate.recentVoice(true))
        assertFalse(gate.sustainedSpeech())
        gate.headset(false)
        assertFalse(gate.recentVoice(false))
        gate.headset(true)
        repeat(16) { gate.offer(ByteArray(960)) }
        assertFalse(gate.recentVoice(false))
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

    @Test fun protocolIsolatesCreateAndTruncateErrorsFromNewResponses() {
        var clock = 100L
        val protocol = CallProtocol({ clock }, createTimeoutMs = 1000L, truncateTimeoutMs = 500L, deleteTimeoutMs = 500L, responseTimeoutMs = 2000L)
        val create1 = event("response.create")
        val id1 = protocol.beginCreate(create1, serial = 1)
        assertTrue(protocol.awaitingCreate)
        assertEquals(ProtocolErrorAction.CreateRejected(1), protocol.classifyError(JSONObject().put("event_id", id1).put("code", "invalid_request")))
        assertFalse(protocol.awaitingCreate)
        val create2 = event("response.create")
        val id2 = protocol.beginCreate(create2, serial = 2)
        protocol.onResponseCreated("resp-2")
        assertFalse(protocol.awaitingCreate)
        assertEquals(ProtocolErrorAction.StaleIgnored, protocol.classifyError(JSONObject().put("event_id", id1).put("code", "server_error")))
        assertEquals(ProtocolErrorAction.StaleIgnored, protocol.classifyError(JSONObject().put("event_id", id2).put("code", "server_error")))
        assertEquals(ProtocolErrorAction.Fatal, protocol.classifyError(JSONObject().put("event_id", "unknown-evt").put("code", "server_error")))
        assertEquals(ProtocolErrorAction.Fatal, protocol.classifyError(JSONObject().put("code", "server_error")))
        val cancel = event("response.cancel")
        val cancelId = protocol.track(cancel, OutgoingKind.Cancel, responseId = "resp-2", prefix = "cancel")
        assertEquals(ProtocolErrorAction.CancelIgnored, protocol.classifyError(JSONObject().put("event_id", cancelId).put("code", "response_cancel_not_active")))
        val del = event("conversation.item.delete")
        val delId = protocol.track(del, OutgoingKind.Delete, itemId = "noise", prefix = "discard")
        assertEquals(ProtocolErrorAction.AuxIgnored, protocol.classifyError(JSONObject().put("event_id", delId).put("code", "item_not_found")))
        assertEquals(ProtocolErrorAction.AuthFatal, protocol.classifyError(JSONObject().put("code", "invalid_api_key")))
        assertEquals(ProtocolErrorAction.SessionFatal, protocol.classifyError(JSONObject().put("code", "session_expired")))
        protocol.onResponseDone("resp-2")

        val trunc1 = event("conversation.item.truncate")
        val trunc1Id = protocol.beginTruncate(trunc1, "item-a")
        val trunc2 = event("conversation.item.truncate")
        protocol.beginTruncate(trunc2, "item-b")
        assertTrue(protocol.historyBlocked)
        assertTrue(protocol.onTruncated("item-b"))
        assertTrue(protocol.historyBlocked)
        assertEquals(ProtocolErrorAction.TruncateRejected("item-a"), protocol.classifyError(JSONObject().put("event_id", trunc1Id).put("code", "invalid_truncate")))
        val tdel = event("conversation.item.delete")
        val tdelId = protocol.beginTruncateDelete(tdel, "item-a")
        assertTrue(protocol.historyBlocked)
        assertTrue(protocol.onDeleted("item-a"))
        assertFalse(protocol.historyBlocked)
        assertEquals(ProtocolErrorAction.StaleIgnored, protocol.classifyError(JSONObject().put("event_id", tdelId).put("code", "item_not_found")))

        val truncFail = event("conversation.item.truncate")
        val tfId = protocol.beginTruncate(truncFail, "item-c")
        assertEquals(ProtocolErrorAction.TruncateRejected("item-c"), protocol.classifyError(JSONObject().put("event_id", tfId).put("code", "invalid_truncate")))
        val tdelFail = event("conversation.item.delete")
        val tdfId = protocol.beginTruncateDelete(tdelFail, "item-c")
        assertEquals(ProtocolErrorAction.HistoryFatal("history-error"), protocol.classifyError(JSONObject().put("event_id", tdfId).put("code", "server_error")))
        assertFalse(protocol.historyBlocked)
    }

    @Test fun protocolTimeoutsUseMonotonicClockAndDoNotReuseUnknownCreate() {
        var clock = 1000L
        val protocol = CallProtocol({ clock }, createTimeoutMs = 1000L, truncateTimeoutMs = 500L, deleteTimeoutMs = 500L, responseTimeoutMs = 2000L)
        protocol.beginCreate(event("response.create"), serial = 1)
        clock = 1999L
        assertNull(protocol.checkTimeout())
        clock = 2000L
        assertEquals("create-timeout", protocol.checkTimeout())
        assertTrue(protocol.awaitingCreate)
        protocol.clear()

        protocol.beginTruncate(event("conversation.item.truncate"), "item-x")
        clock = 2500L
        assertEquals("truncate-timeout", protocol.checkTimeout())
        protocol.clear()

        protocol.beginTruncateDelete(event("conversation.item.delete"), "item-y")
        clock = 3000L
        assertEquals("history-timeout", protocol.checkTimeout())
        protocol.clear()

        protocol.beginCreate(event("response.create"), serial = 2)
        protocol.onResponseCreated("r2")
        clock = 4500L
        protocol.touchResponse("r2")
        clock = 6499L
        assertNull(protocol.checkTimeout())
        clock = 6500L
        assertEquals("response-timeout", protocol.checkTimeout())
    }

    @Test fun turnsRejectCreateReleasesOnlyPendingSlotAndReportsWaitReasons() {
        var clock = 0L
        val turns = CallTurns { clock }
        turns.ownerTurn()
        assertTrue(turns.takeResponse(false))
        assertTrue(turns.awaitingCreated)
        assertEquals("wait-response", turns.waitReason(false, notice = true))
        assertTrue(turns.rejectCreate())
        assertFalse(turns.responding)
        assertFalse(turns.rejectCreate())
        assertFalse(turns.takeResponse(false))
        assertTrue(turns.takeResponse(false, notice = true))
        assertTrue(turns.created("r1"))
        assertFalse(turns.rejectCreate())
        assertTrue(turns.done("r1"))
        assertEquals("wait-pause", turns.waitReason(false, notice = true))
        clock += 320L
        assertEquals("wait-playback", turns.waitReason(true, notice = true))
        assertNull(turns.waitReason(false, notice = true))
        turns.listen("u1")
        assertEquals("wait-speech", turns.waitReason(false, notice = true))
    }

    @Test fun toolsRequireCurrentTurnAndExplicitCompletedOutputWithoutBreakingChat() {
        var clock = 0L
        val turns = CallTurns { clock }
        turns.ownerTurn()
        assertTrue(turns.takeResponse(false))
        assertTrue(turns.created("r1"))
        assertTrue(turns.acceptsTools("r1"))

        assertTrue(turns.listen("stop"))
        assertTrue(turns.probe(true))
        assertTrue(turns.speech(false, "stop"))
        assertTrue(turns.committed("stop"))
        assertFalse(turns.acceptsTools("r1"))
        assertTrue(turns.interruptResponse())
        assertFalse(turns.accepts("r1"))
        assertTrue(turns.done("r1"))

        assertTrue(turns.takeResponse(false))
        assertTrue(turns.created("r2"))
        assertTrue(turns.acceptsTools("r2"))
        assertTrue(turns.done("r2"))
        clock += 320L
        assertTrue(turns.takeResponse(false, notice = true))
        assertTrue(turns.created("r3"))
        assertFalse(turns.acceptsTools("r3"))

        val fnCompleted = event("function_call")
            .put("call_id", "c1").put("name", "delegate_task")
            .put("arguments", """{"task":"Check"}""").put("status", "completed")
        val fnNoStatus = event("function_call")
            .put("call_id", "c2").put("name", "delegate_task")
            .put("arguments", """{"task":"Check"}""")
        val fnInProgress = event("function_call")
            .put("call_id", "c3").put("name", "delegate_task")
            .put("arguments", """{"task":"Check"}""").put("status", "in_progress")
        val fnIncomplete = event("function_call")
            .put("call_id", "c4").put("name", "delegate_task")
            .put("arguments", """{"task":"Check"}""").put("status", "incomplete")
        val fnEmptyStatus = event("function_call")
            .put("call_id", "c5").put("name", "delegate_task")
            .put("arguments", """{"task":"Check"}""").put("status", "")
        val fnNullStatus = event("function_call")
            .put("call_id", "c6").put("name", "delegate_task")
            .put("arguments", """{"task":"Check"}""").put("status", JSONObject.NULL)
        val fnBadArgsNoStatus = event("function_call")
            .put("call_id", "c7").put("name", "delegate_task")
            .put("arguments", """{"task":""")
        val fnBlankNameNoStatus = event("function_call")
            .put("call_id", "c8").put("name", "")
            .put("arguments", """{"task":"Check"}""")

        val noStatusNoOutput = JSONObject().put("id", "r1")
        assertFalse(shouldRunTools(true, false, false, 1L, 1L, noStatusNoOutput))
        assertTrue(completedToolCalls(noStatusNoOutput).isEmpty())

        val completedNoOutput = JSONObject().put("id", "r1").put("status", "completed")
        assertFalse(shouldRunTools(true, false, false, 1L, 1L, completedNoOutput))
        assertTrue(completedToolCalls(completedNoOutput).isEmpty())

        val cancelledWithOutput = JSONObject().put("id", "r1").put("status", "cancelled")
            .put("output", org.json.JSONArray().put(fnCompleted).put(fnNoStatus))
        assertFalse(shouldRunTools(true, false, false, 1L, 1L, cancelledWithOutput))
        assertTrue(completedToolCalls(cancelledWithOutput).isEmpty())

        val missingResponseStatusWithOutput = JSONObject().put("id", "r1")
            .put("output", org.json.JSONArray().put(fnNoStatus))
        assertFalse(shouldRunTools(true, false, false, 1L, 1L, missingResponseStatusWithOutput))
        assertTrue(completedToolCalls(missingResponseStatusWithOutput).isEmpty())

        val validResponse = JSONObject().put("id", "r2").put("status", "completed")
            .put(
                "output",
                org.json.JSONArray()
                    .put(fnNoStatus)
                    .put(fnInProgress)
                    .put(fnIncomplete)
                    .put(fnEmptyStatus)
                    .put(fnCompleted)
                    .put(fnNullStatus)
                    .put(fnBadArgsNoStatus)
                    .put(fnBlankNameNoStatus),
            )
        assertFalse(shouldRunTools(true, false, false, 1L, 2L, validResponse))
        assertFalse(shouldRunTools(false, false, false, 2L, 2L, validResponse))
        assertFalse(shouldRunTools(true, true, false, 2L, 2L, validResponse))
        assertFalse(shouldRunTools(true, false, true, 2L, 2L, validResponse))
        assertTrue(shouldRunTools(true, false, false, 2L, 2L, validResponse))
        assertEquals(listOf("c2", "c1", "c6"), completedToolCalls(validResponse).map { it.getString("call_id") })
    }

    @Test fun createWithoutDeliveryAndBriefShareOneTurnOperationKey() {
        val omitted = requireNotNull(parseCallAction("c1", "delegate_task", JSONObject("""{"operation":"create","task":"Проверь почту"}""")))
        val implicit = requireNotNull(parseCallAction("c2", "delegate_task", JSONObject("""{"task":"Проверь почту"}""")))
        val brief = requireNotNull(parseCallAction("c3", "delegate_task", JSONObject("""{"operation":"create","task":"Проверь почту","delivery":"brief"}""")))
        val readAloud = requireNotNull(parseCallAction("c4", "delegate_task", JSONObject("""{"operation":"create","task":"Проверь почту","delivery":"read_aloud"}""")))
        val screen = requireNotNull(parseCallAction("c5", "delegate_task", JSONObject("""{"operation":"create","task":"Проверь почту","current_screen":true}""")))
        val rawNull = CallAction("raw", "delegate_task", "Проверь почту", operation = "create", readAloud = null)

        assertEquals(false, omitted.readAloud)
        assertEquals(false, implicit.readAloud)
        assertEquals(false, brief.readAloud)
        assertEquals(true, readAloud.readAloud)

        val keyOmitted = requireNotNull(turnOperationKey(omitted, "agy", 1L))
        assertEquals(keyOmitted, turnOperationKey(implicit, "agy", 1L))
        assertEquals(keyOmitted, turnOperationKey(brief, "agy", 1L))
        assertEquals(keyOmitted, turnOperationKey(rawNull, "agy", 1L))
        assertNotEquals(keyOmitted, turnOperationKey(readAloud, "agy", 1L))
        assertNotEquals(keyOmitted, turnOperationKey(screen, "agy", 1L))
        assertNotEquals(keyOmitted, turnOperationKey(brief, "codex", 1L))
        assertNotEquals(keyOmitted, turnOperationKey(brief, "agy", 2L))

        val updKeep = requireNotNull(parseCallAction("u1", "delegate_task", JSONObject("""{"operation":"update","task_id":"t1","task":"Уточни"}""")))
        val updBrief = requireNotNull(parseCallAction("u2", "delegate_task", JSONObject("""{"operation":"update","task_id":"t1","task":"Уточни","delivery":"brief"}""")))
        val updRead = requireNotNull(parseCallAction("u3", "delegate_task", JSONObject("""{"operation":"update","task_id":"t1","task":"Уточни","delivery":"read_aloud"}""")))
        assertNull(updKeep.readAloud)
        assertEquals(false, updBrief.readAloud)
        assertEquals(true, updRead.readAloud)
        assertNotEquals(turnOperationKey(updKeep, "agy", 1L), turnOperationKey(updBrief, "agy", 1L))
        assertNotEquals(turnOperationKey(updBrief, "agy", 1L), turnOperationKey(updRead, "agy", 1L))
    }

    @Test fun toolExecutionDefersDuringPendingOverlapAndResolvesSafelyForStopAndEcho() {
        var clock = 100L
        val turns = CallTurns { clock }
        val overlap = PlaybackOverlap { clock }
        val toolDone = JSONObject().put("id", "r1").put("status", "completed").put(
            "output",
            org.json.JSONArray().put(
                event("function_call").put("call_id", "c1").put("name", "delegate_task")
                    .put("arguments", """{"task":"Проверь задачи"}"""),
            ),
        )

        turns.ownerTurn()
        assertTrue(turns.takeResponse(false))
        assertTrue(turns.created("r1"))
        assertTrue(turns.listen("u-stop"))
        overlap.listen("u-stop", playing = true)
        assertTrue(turns.probe(true))
        assertTrue(turns.hasPendingInput)
        assertEquals(
            ToolExecutionGate.Defer,
            toolExecutionGate(turns.acceptsTools("r1"), turns.announcing, false, 1L, 1L, toolDone, overlap.hasPending, turns.hasPendingInput),
        )
        assertTrue(turns.speech(false, "u-stop"))
        assertTrue(turns.committed("u-stop", defer = true))
        overlap.hold("u-stop")
        assertFalse(turns.hasPendingInput)
        assertTrue(overlap.hasPending)
        assertEquals(
            ToolExecutionGate.Defer,
            toolExecutionGate(turns.acceptsTools("r1"), turns.announcing, false, 1L, 1L, toolDone, overlap.hasPending, turns.hasPendingInput),
        )
        overlap.transcribed("u-stop", "Стоп")
        assertTrue(overlap.distinctFrom("Посмотрю."))
        overlap.finished("Посмотрю.")
        val decisions = mutableListOf<PlaybackOverlap.Decision>()
        assertTrue(overlap.drain { _, decision, _ -> decisions += decision })
        assertEquals(listOf(PlaybackOverlap.Decision.Owner), decisions)
        turns.ownerTurn()
        assertEquals(
            ToolExecutionGate.Reject,
            toolExecutionGate(turns.acceptsTools("r1"), turns.announcing, false, 1L, 2L, toolDone, overlap.hasPending, turns.hasPendingInput),
        )
        assertTrue(turns.done("r1"))

        assertTrue(turns.takeResponse(false))
        assertTrue(turns.created("r2"))
        assertTrue(turns.listen("u-echo"))
        overlap.listen("u-echo", playing = true)
        assertTrue(turns.probe(true))
        assertTrue(turns.speech(false, "u-echo"))
        assertTrue(turns.committed("u-echo", defer = true))
        overlap.hold("u-echo")
        assertEquals(
            ToolExecutionGate.Defer,
            toolExecutionGate(turns.acceptsTools("r2"), turns.announcing, false, 2L, 2L, toolDone, overlap.hasPending, turns.hasPendingInput),
        )
        overlap.finished("Посмотрю.")
        overlap.transcribed("u-echo", "Посмотрю")
        decisions.clear()
        assertTrue(overlap.drain { _, decision, _ -> decisions += decision })
        assertEquals(listOf(PlaybackOverlap.Decision.Echo), decisions)
        assertFalse(overlap.hasPending)
        assertFalse(turns.hasPendingInput)
        assertEquals(
            ToolExecutionGate.Execute,
            toolExecutionGate(turns.acceptsTools("r2"), turns.announcing, false, 2L, 2L, toolDone, overlap.hasPending, turns.hasPendingInput),
        )

        assertTrue(turns.listen("noise"))
        assertTrue(turns.hasPendingInput)
        assertEquals(
            ToolExecutionGate.Defer,
            toolExecutionGate(turns.acceptsTools("r2"), turns.announcing, false, 2L, 2L, toolDone, overlap.hasPending, turns.hasPendingInput),
        )
        turns.dismissCandidate()
        assertFalse(turns.hasPendingInput)
        assertEquals(
            ToolExecutionGate.Execute,
            toolExecutionGate(turns.acceptsTools("r2"), turns.announcing, false, 2L, 2L, toolDone, overlap.hasPending, turns.hasPendingInput),
        )
    }

    @Test fun committedNonOverlapWithActiveHoldOrBufferedPacketInterruptsBeforeRelease() {
        assertEquals(
            CommitPlaybackAction.HoldOverlap,
            commitPlaybackAction(defer = true, holdActive = true, hasFirstPacket = true),
        )
        assertEquals(
            CommitPlaybackAction.HoldOverlap,
            commitPlaybackAction(defer = true, holdActive = false, hasFirstPacket = false),
        )
        assertEquals(
            CommitPlaybackAction.InterruptOutput,
            commitPlaybackAction(defer = false, holdActive = true, hasFirstPacket = true),
        )
        assertEquals(
            CommitPlaybackAction.InterruptOutput,
            commitPlaybackAction(defer = false, holdActive = false, hasFirstPacket = true),
        )
        assertEquals(
            CommitPlaybackAction.InterruptOutput,
            commitPlaybackAction(defer = false, holdActive = true, hasFirstPacket = false),
        )
        assertEquals(
            CommitPlaybackAction.Continue,
            commitPlaybackAction(defer = false, holdActive = false, hasFirstPacket = false),
        )
    }

    @Test fun protocolMatchesSessionUpdatesInOrderAndContentAndBlocksUntilLockedConfirmed() {
        var clock = 100L
        val protocol = CallProtocol({ clock }, sessionTimeoutMs = 1000L)
        val unlockedSession = liveConfiguration("secret fact", "now").getJSONObject("session")
        val farFieldUnlocked = JSONObject(unlockedSession.toString()).apply {
            getJSONObject("audio").getJSONObject("input").put("noise_reduction", event("far_field"))
        }
        val lockConfig = lockedCallConfiguration(false)
        val lockedSession = JSONObject(lockConfig.getJSONObject("session").toString()).put("model", REALTIME_MODEL)
        val lockedToolsUnlockedInstructions = JSONObject(lockedSession.toString())
            .put("instructions", unlockedSession.getString("instructions"))
        val unlockedToolsLockedInstructions = JSONObject(lockedSession.toString())
            .put("tools", unlockedSession.getJSONArray("tools"))

        val nrId = protocol.beginSessionUpdate(inputProcessing(true), OutgoingKind.SessionOptional, locked = false, prefix = "nr")
        assertFalse(protocol.sessionBlocked)
        val lockId = protocol.beginSessionUpdate(lockConfig, OutgoingKind.SessionCritical, locked = true, prefix = "sess")
        assertTrue(protocol.sessionBlocked)

        assertFalse(protocol.onSessionUpdated(unlockedSession))
        assertTrue(protocol.sessionBlocked)
        assertTrue(protocol.onSessionUpdated(farFieldUnlocked))
        assertTrue(protocol.sessionBlocked)
        assertFalse(protocol.onSessionUpdated(JSONObject().put("model", REALTIME_MODEL)))
        assertFalse(protocol.onSessionUpdated(farFieldUnlocked))
        assertFalse(protocol.onSessionUpdated(lockedToolsUnlockedInstructions))
        assertFalse(protocol.onSessionUpdated(unlockedToolsLockedInstructions))
        assertTrue(protocol.sessionBlocked)
        assertEquals(ProtocolErrorAction.StaleIgnored, protocol.classifyError(JSONObject().put("event_id", nrId).put("code", "invalid_request")))
        assertEquals(ProtocolErrorAction.Fatal, protocol.classifyError(JSONObject().put("event_id", lockId).put("code", "invalid_request")))
        assertFalse(protocol.sessionBlocked)

        val nrId2 = protocol.beginSessionUpdate(inputProcessing(true), OutgoingKind.SessionOptional, locked = false, prefix = "nr")
        val lockId2 = protocol.beginSessionUpdate(lockedCallConfiguration(false), OutgoingKind.SessionCritical, locked = true, prefix = "sess")
        assertTrue(protocol.sessionBlocked)
        assertTrue(protocol.onSessionUpdated(farFieldUnlocked))
        assertTrue(protocol.sessionBlocked)
        assertTrue(protocol.onSessionUpdated(lockedSession))
        assertFalse(protocol.sessionBlocked)
        assertEquals(ProtocolErrorAction.StaleIgnored, protocol.classifyError(JSONObject().put("event_id", nrId2).put("code", "server_error")))
        assertEquals(ProtocolErrorAction.StaleIgnored, protocol.classifyError(JSONObject().put("event_id", lockId2).put("code", "server_error")))

        val nrErrId = protocol.beginSessionUpdate(inputProcessing(true), OutgoingKind.SessionOptional, locked = false, prefix = "nr")
        protocol.beginSessionUpdate(lockedCallConfiguration(false), OutgoingKind.SessionCritical, locked = true, prefix = "sess")
        assertEquals(ProtocolErrorAction.AuxIgnored, protocol.classifyError(JSONObject().put("event_id", nrErrId).put("code", "invalid_request")))
        assertTrue(protocol.sessionBlocked)
        assertTrue(protocol.onSessionUpdated(lockedSession))
        assertFalse(protocol.sessionBlocked)

        protocol.beginSessionUpdate(lockedCallConfiguration(false), OutgoingKind.SessionCritical, locked = true, prefix = "sess")
        assertTrue(protocol.sessionBlocked)
        clock = 1099L
        assertNull(protocol.checkTimeout())
        clock = 1100L
        assertEquals("session-lost", protocol.checkTimeout())
    }

    @Test fun protocolBlocksGenerationDuringPrivateRevokeAndFailsClosedOnDeleteErrorOrTimeout() {
        var clock = 100L
        val protocol = CallProtocol({ clock }, deleteTimeoutMs = 500L)

        val noiseDel = event("conversation.item.delete").put("item_id", "noise")
        val noiseId = protocol.track(noiseDel, OutgoingKind.Delete, itemId = "noise", prefix = "discard")
        assertFalse(protocol.historyBlocked)
        assertEquals(ProtocolErrorAction.AuxIgnored, protocol.classifyError(JSONObject().put("event_id", noiseId).put("code", "item_not_found")))

        val scr = event("conversation.item.create")
        val scrId = protocol.track(scr, OutgoingKind.Screen, itemId = "scr-1", prefix = "screen")
        assertEquals(ProtocolErrorAction.ContextFailed("scr-1"), protocol.classifyError(JSONObject().put("event_id", scrId).put("code", "invalid_request")))

        val delFn = event("conversation.item.delete").put("item_id", "fn-1")
        val delFnId = protocol.beginRevokeDelete(delFn, "fn-1")
        val delSnap = event("conversation.item.delete").put("item_id", "res-1")
        protocol.beginRevokeDelete(delSnap, "res-1")
        assertTrue(protocol.historyBlocked)
        assertTrue(protocol.isDeleting("fn-1"))
        assertEquals(OutgoingKind.RevokeDelete, protocol.onDeletedKind("fn-1"))
        assertTrue(protocol.historyBlocked)
        assertEquals(OutgoingKind.RevokeDelete, protocol.onDeletedKind("res-1"))
        assertFalse(protocol.historyBlocked)
        assertEquals(ProtocolErrorAction.StaleIgnored, protocol.classifyError(JSONObject().put("event_id", delFnId).put("code", "item_not_found")))

        val failDel = event("conversation.item.delete").put("item_id", "res-2")
        val failDelId = protocol.beginRevokeDelete(failDel, "res-2")
        assertTrue(protocol.historyBlocked)
        assertEquals(
            ProtocolErrorAction.HistoryFatal("history-error"),
            protocol.classifyError(JSONObject().put("event_id", failDelId).put("code", "server_error")),
        )
        assertFalse(protocol.historyBlocked)

        protocol.beginRevokeDelete(event("conversation.item.delete").put("item_id", "fn-2"), "fn-2")
        clock = 599L
        assertNull(protocol.checkTimeout())
        clock = 600L
        assertEquals("history-timeout", protocol.checkTimeout())
    }

    @Test fun audibleSignalPerItemIsRequiredForConfirmationReadingAndQuestions() {
        val reply = SpokenReply()
        reply.accept(JSONObject().put("item_id", "preamble").put("transcript", "Секунду."), done = true)
        reply.accept(JSONObject().put("item_id", "fact").put("transcript", "Две встречи."), done = true)
        reply.finish(
            JSONObject().put("status", "completed").put(
                "output",
                org.json.JSONArray()
                    .put(JSONObject().put("type", "message").put("id", "preamble").put("phase", "commentary"))
                    .put(JSONObject().put("type", "message").put("id", "fact").put("phase", "final_answer")),
            ),
        )

        val zeroOnly = listOf(PlayedItem("fact", 0L, 24_000L, 24_000L, audible = false))
        assertTrue(audibleCompletedItems(false, false, false, emptySet(), zeroOnly, reply::finalText).isEmpty())
        assertTrue(audibleCompletedItems(true, false, false, emptySet(), zeroOnly, reply::finalText).isEmpty())
        assertFalse(isReadingComplete(true, false, zeroOnly, listOf("fact" to "Две встречи.")))
        assertFalse(isQuestionAudible(true, zeroOnly, emptySet()))

        val audiblePreambleZeroFact = listOf(
            PlayedItem("preamble", 0L, 12_000L, 12_000L, audible = true),
            PlayedItem("fact", 12_000L, 36_000L, 36_000L, audible = false),
        )
        assertTrue(audibleCompletedItems(true, false, false, emptySet(), audiblePreambleZeroFact, reply::finalText).isEmpty())
        assertFalse(isReadingComplete(true, false, audiblePreambleZeroFact, listOf("fact" to "Две встречи.")))
        assertFalse(isQuestionAudible(true, audiblePreambleZeroFact, setOf("preamble")))

        val audibleBoth = listOf(
            PlayedItem("preamble", 0L, 12_000L, 12_000L, audible = true),
            PlayedItem("fact", 12_000L, 36_000L, 36_000L, audible = true),
        )
        val completed = audibleCompletedItems(true, false, false, emptySet(), audibleBoth, reply::finalText)
        assertEquals(listOf("fact" to "Две встречи."), completed)
        assertTrue(isReadingComplete(true, false, audibleBoth, completed))
        assertTrue(isQuestionAudible(true, audibleBoth, setOf("preamble")))

        val partialQuestion = listOf(
            PlayedItem("preamble", 0L, 12_000L, 12_000L, audible = true),
            PlayedItem("fact", 12_000L, 36_000L, 18_000L, audible = true),
        )
        assertTrue(isQuestionAudible(true, partialQuestion, setOf("preamble")))
        assertFalse(isReadingComplete(true, false, partialQuestion, completed))

        val cutBeforeQuestion = listOf(
            PlayedItem("preamble", 0L, 12_000L, 12_000L, audible = true),
            PlayedItem("fact", 12_000L, 36_000L, 12_000L, audible = false),
        )
        assertFalse(isQuestionAudible(true, cutBeforeQuestion, setOf("preamble")))
    }

    @Test fun lateTranscriptAfterDoneIsAcceptedUntilPlaybackFinishesOrGenerationChanges() {
        val turns = CallTurns()
        val reply = SpokenReply()
        turns.ownerTurn()
        assertTrue(turns.takeResponse(false))
        assertTrue(turns.created("r1"))
        reply.finish(
            JSONObject().put("status", "completed").put(
                "output",
                org.json.JSONArray().put(
                    JSONObject().put("type", "message").put("id", "p1").put("phase", "final_answer"),
                ),
            ),
        )
        assertTrue(turns.done("r1", waitForSilence = false, keepPlayback = true, generation = 3L))
        assertFalse(turns.acceptsAudio("r1", started = true))
        assertTrue(turns.acceptsTranscript("r1", started = true, generation = 3L))
        assertFalse(turns.acceptsTranscript("other", started = true, generation = 3L))
        assertFalse(turns.acceptsTranscript("r1", started = true, generation = 4L))
        assertFalse(turns.acceptsTranscript("r1", started = false, generation = 3L))

        reply.accept(JSONObject().put("item_id", "p1").put("transcript", "Поздний абзац."), done = true)
        assertEquals("Поздний абзац.", reply.finalText("p1"))

        turns.finishPlayback()
        assertFalse(turns.acceptsTranscript("r1", started = true, generation = 3L))

        turns.ownerTurn()
        assertTrue(turns.takeResponse(false))
        assertTrue(turns.created("r2"))
        assertTrue(turns.done("r2", waitForSilence = false, keepPlayback = false, generation = 4L))
        assertFalse(turns.acceptsTranscript("r2", started = true, generation = 4L))
    }

    @Test fun realtimeAndExecutorInstructionsAlignOnFreshChecksStatusAndNoBrandHeuristics() = kotlinx.coroutines.runBlocking {
        val activeJson = """[{"task_id":"t-1","version":0,"topic":"Сравнить расписание","status":"running","source":"current_call"}]"""
        val config = liveConfiguration("", "16:30", deck = """{"status":"available","recent_calls":["Клуб N до восьми."]}""", activeTasks = activeJson)
        val session = config.getJSONObject("session")
        val instructions = session.getString("instructions")
        assertTrue(instructions.contains("Active tasks in this call"))
        assertTrue(instructions.contains("t-1"))
        assertTrue(instructions.contains("verify the live source in this task"))
        assertTrue(instructions.contains("Distinguish plan from verified facts"))
        assertTrue(instructions.contains("never invent a step, percentage, ETA or delay cause"))
        assertTrue(instructions.contains("Distinguish read_aloud playback status from task execution"))
        assertTrue(instructions.contains("active_prior_tasks"))
        assertFalse(instructions.contains("use prior_tasks"))
        assertFalse(instructions.contains("\"prior_tasks\""))
        val tools = session.getJSONArray("tools")
        val delegate = (0 until tools.length()).map(tools::getJSONObject).single { it.getString("name") == "delegate_task" }
        val memory = (0 until tools.length()).map(tools::getJSONObject).single { it.getString("name") == "memory_read" }
        assertTrue(delegate.getString("description").contains("never use status to answer a fresh external fact request"))
        assertTrue(delegate.getString("description").contains("External status checks are new read-only goals"))
        assertTrue(memory.getString("description").contains("Historical task or call records never replace checking a live source"))

        val locked = lockedCallConfiguration(true).getJSONObject("session").getString("instructions")
        assertFalse(locked.contains("t-1"))
        assertFalse(locked.contains("Клуб N"))

        for (bin in listOf("agy", "codex")) {
            val sent = mutableListOf<JSONObject>()
            val agentConfig = CallAgentConfig(bin, "/work", tmp.newFolder(), tmp.newFolder(), shareDeck = true)
            val req = agentConfig.request("Проверь часы работы на сегодня")
            val link = agentConfig.link { sent += JSONObject(it) }
            link.open(null)
            link.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
            if (bin == "codex") {
                link.read("""{"id":2,"result":{"data":[]}}""")
            } else {
                val session = sent.single { it.optString("method") == "session/new" }
                link.read(JSONObject().put("id", session.get("id")).put("result", JSONObject().put("sessionId", "a")).toString())
                link.prompt(req)
            }
            val wire = sent.joinToString("\n")
            assertTrue(bin, wire.contains("verify the requested live source in THIS task"))
            assertTrue(bin, wire.contains("without resubmitting or mutating it"))
            assertTrue(bin, wire.contains("keep your built-in plan updated"))
            assertTrue(bin, wire.contains("never treat a past recap or prior task result as a fresh live fact"))
            assertTrue(bin, req.contains("historical reference and active task links only"))
            val combined = (instructions + "\n" + delegate.getString("description") + "\n" + wire + "\n" + req).lowercase()
            for (brand in listOf("powerhouse", "gym", "фитнес", "тренажер")) {
                assertFalse("$bin:$brand", combined.contains(brand))
            }
        }

        val inbox = CallInbox(null, {
            dev.omalauncher.linux.PhoneBridge.Answer.Raw("""{"jsonrpc":"2.0","id":1,"result":{"tools":[]}}""")
        }, null, deck = true)
        val listed = inbox.handle(listOf("phone-mcp", "client", "0", """{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""))
        val deckDesc = JSONObject(listed.text.substringAfter('\n')).getJSONObject("result")
            .getJSONArray("tools").getJSONObject(0).getString("description")
        assertTrue(deckDesc.contains("Historical records help resolve references only, never substitute for checking a live source"))
    }
}
