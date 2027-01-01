package dev.omalauncher.voice

import dev.omalauncher.assistant.AssistantHashing
import dev.omalauncher.assistant.TaskTrace
import dev.omalauncher.assistant.TraceKind
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.voice.live.CallOrigin
import dev.omalauncher.voice.live.CallPlayback
import dev.omalauncher.voice.live.CallReceipt
import dev.omalauncher.voice.live.CallStamp
import dev.omalauncher.voice.live.CallTaskRef
import dev.omalauncher.voice.live.persisted
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AgentHubEventsTest {
    private class FakeSession(
        val bin: String,
    ) : AgentSessionHandle {
        val prompts = mutableListOf<String>()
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
        ): Boolean = true

        override fun sendQuestionAnswer(
            id: String,
            answer: String?,
        ) = Unit

        override fun sendCancel() = Unit

        override fun close() {
            closed = true
        }
    }

    private class ManualMainQueue {
        private val pending = ArrayDeque<() -> Unit>()

        @Synchronized
        fun post(action: () -> Unit) {
            pending.addLast(action)
        }

        @Synchronized
        fun size(): Int = pending.size

        fun drainAll() {
            while (true) {
                val next =
                    synchronized(this) {
                        if (pending.isEmpty()) null else pending.removeFirst()
                    } ?: return
                next()
            }
        }

        fun popFirst(): (() -> Unit)? =
            synchronized(this) {
                if (pending.isEmpty()) null else pending.removeFirst()
            }

        fun popLast(): (() -> Unit)? =
            synchronized(this) {
                if (pending.isEmpty()) null else pending.removeLast()
            }

        fun takeAll(): List<() -> Unit> =
            synchronized(this) {
                val out = pending.toList()
                pending.clear()
                out
            }
    }

    private class ManualDelayedScheduler {
        data class Scheduled(
            val delayMs: Long,
            val action: () -> Unit,
            var cancelled: Boolean = false,
            var fired: Boolean = false,
        )

        val entries = mutableListOf<Scheduled>()

        val schedule: (Long, () -> Unit) -> () -> Unit = { delayMs, action ->
            val item = Scheduled(delayMs, action)
            entries += item
            val cancel: () -> Unit = { item.cancelled = true }
            cancel
        }

        fun fireLastActive(): Boolean {
            val item = entries.lastOrNull { !it.cancelled && !it.fired } ?: return false
            item.fired = true
            item.action()
            return true
        }

        fun activeCount(): Int = entries.count { !it.cancelled && !it.fired }
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = kotlin.io.path.createTempDirectory("agent-hub-events").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun makeSpecs(): List<AgentTabSpec> =
        listOf(
            AgentTabSpec("agy", "AGY", "ACP", "/root"),
            AgentTabSpec("codex", "Codex", "APP-SRV", "/root"),
        )

    private fun blockPathAsDirectory(target: File) {
        if (target.isFile) target.delete()
        target.mkdirs()
        File(target, "keep").writeText("locked")
    }

    private fun settle(hub: AgentHub, queue: ManualMainQueue) {
        repeat(8) {
            queue.drainAll()
            hub.awaitStorageIdle()
            if (queue.size() == 0) return
        }
        queue.drainAll()
    }

    @Test
    fun transcriptSavedFiresOnlyAfterAtomicWriteAndOnMainThread() =
        withTempDir { dir ->
            val mainExec = Executors.newSingleThreadExecutor { Thread(it, "test-main-thread") }
            val queue = ManualMainQueue()
            try {
                val hub =
                    AgentHub(
                        initialSpecs = makeSpecs(),
                        launcher = { _, _, _ -> null },
                        postMain = { action -> queue.post(action) },
                        storageDir = dir,
                    )
                val observed = mutableListOf<Triple<String, String?, String>>()
                var diskTextAtCallback: String? = null
                hub.onTranscriptSaved = { bin, sessionId ->
                    observed += Triple(bin, sessionId, Thread.currentThread().name)
                    diskTextAtCallback = File(dir, "transcript-$bin.json").takeIf { it.isFile }?.readText()
                }

                hub.appendUser("agy", "check synthetic status")
                assertTrue(observed.isEmpty())

                hub.awaitStorageIdle()
                assertTrue(observed.isEmpty())
                assertEquals(1, queue.size())

                mainExec.submit { queue.drainAll() }.get(5, TimeUnit.SECONDS)

                assertEquals(1, observed.size)
                assertEquals("agy", observed.single().first)
                assertNull(observed.single().second)
                assertEquals("test-main-thread", observed.single().third)
                assertNotNull(diskTextAtCallback)
                val arr = JSONArray(requireNotNull(diskTextAtCallback))
                assertEquals(1, arr.length())
                assertEquals("check synthetic status", arr.getJSONObject(0).getString("text"))
            } finally {
                mainExec.shutdownNow()
            }
        }

    @Test
    fun pendingCallDoesNotNotifyAndFinalizationNotifiesAfterAtomicSave() =
        withTempDir { dir ->
            val queue = ManualMainQueue()
            val traceDir = File(dir, "trace").apply { mkdirs() }
            val trace = TaskTrace(traceDir)
            val hub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { _, _, _ -> null },
                    postMain = { queue.post(it) },
                    storageDir = dir,
                ).also { it.taskTrace = trace }
            val saved = mutableListOf<Pair<String, String?>>()
            val diskSnapshots = mutableListOf<String>()
            hub.onTranscriptSaved = { bin, sessionId ->
                saved += bin to sessionId
                diskSnapshots += File(dir, "transcript-$bin.json").readText()
            }

            val tab = requireNotNull(hub.tab("agy"))
            val pending1 = VoiceSession.Entry("note", "Call\nWaiting", call = CallStamp("c-1", pending = true, interrupted = "lost"))
            hub.recordCall(tab, pending1, update = false)
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())
            assertTrue(File(dir, "transcript-agy.json").isFile)
            assertTrue(TraceKind.DeckSaved in trace.read(call = "c-1").rows.map { it.kind })

            val pending2 = VoiceSession.Entry("note", "Call\nStill waiting", call = CallStamp("c-1", pending = true, interrupted = "lost"))
            hub.recordCall(tab, pending2, update = true)
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())

            val final1 = VoiceSession.Entry("note", "Call\nPrepared draft", call = CallStamp("c-1", pending = false, interrupted = "lost"))
            hub.recordCall(tab, final1, update = true)
            assertTrue(saved.isEmpty())
            hub.awaitStorageIdle()
            queue.drainAll()
            assertEquals(listOf("agy" to null), saved)
            assertTrue(diskSnapshots.single().contains("Prepared draft"))

            val duplicateFinal = VoiceSession.Entry("note", "Call\nDuplicate", call = CallStamp("c-1", pending = false, interrupted = "lost"))
            hub.recordCall(tab, duplicateFinal, update = true)
            hub.awaitStorageIdle()
            queue.drainAll()
            assertEquals(1, saved.size)

            hub.setSessionId("agy", "s-call", listOf(VoiceSession.Entry("you", "hello")))
            hub.awaitStorageIdle()
            queue.drainAll()
            assertEquals(listOf("agy" to null, "agy" to "s-call"), saved)

            val pendingOnActive = VoiceSession.Entry("note", "Call\nPending second", call = CallStamp("c-2", pending = true, interrupted = "lost"))
            hub.recordCall(tab, pendingOnActive, update = false)
            hub.awaitStorageIdle()
            queue.drainAll()
            assertEquals(2, saved.size)

            val finalOnActive = VoiceSession.Entry("note", "Call\nSecond finished", call = CallStamp("c-2", pending = false, interrupted = "lost"))
            hub.recordCall(tab, finalOnActive, update = true)
            hub.awaitStorageIdle()
            queue.drainAll()
            assertEquals(3, saved.size)
            assertEquals("agy" to "s-call", saved.last())

            val transcriptRaw = File(dir, "transcript-agy.json").readText()
            val sessionJson = JSONObject(File(dir, "session-agy.json").readText())
            assertEquals(AssistantHashing.sha256Hex(transcriptRaw), sessionJson.getString("transcriptSha256"))
        }

    @Test
    fun immediateFinalCallNotifiesAndInterruptedFallbackRequiresSummaryOrTasks() =
        withTempDir { dir ->
            val queue = ManualMainQueue()
            val hub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { _, _, _ -> null },
                    postMain = { queue.post(it) },
                    storageDir = dir,
                )
            val saved = mutableListOf<Pair<String, String?>>()
            hub.onTranscriptSaved = { bin, sid -> saved += bin to sid }

            val agy = requireNotNull(hub.tab("agy"))
            val interruptedOnly = VoiceSession.Entry("note", "Call\nlost", call = CallStamp("c-int", pending = false, interrupted = "lost"))
            hub.recordCall(agy, interruptedOnly, update = false)
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())

            val taskRefId = UUID.randomUUID().toString()
            val interruptedWithTask =
                VoiceSession.Entry(
                    "note",
                    "Call\nlost",
                    call = CallStamp("c-task", pending = false, interrupted = "lost", tasks = listOf(CallTaskRef(taskRefId, "submitted", CallPlayback.Silent))),
                )
            hub.recordCall(agy, interruptedWithTask, update = false)
            hub.awaitStorageIdle()
            queue.drainAll()
            assertEquals(listOf("agy" to null), saved)

            val codex = requireNotNull(hub.tab("codex"))
            val immediateFinal = VoiceSession.Entry("note", "Call\nReady summary", call = CallStamp("c-now", pending = false, interrupted = "lost"))
            hub.recordCall(codex, immediateFinal, update = false)
            hub.awaitStorageIdle()
            queue.drainAll()
            assertEquals(listOf("agy" to null, "codex" to null), saved)
        }

    @Test
    fun tabSwitchKeepsNotificationsWhileResetReplacementAbaAndRemovalDropStaleCallbacks() =
        withTempDir { dir ->
            val queue = ManualMainQueue()
            val sessions = LinkedHashMap<String, FakeSession>()
            val hub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { spec, _, onEvents ->
                        FakeSession(spec.bin).also {
                            it.emit = onEvents
                            sessions[spec.bin] = it
                        }
                    },
                    postMain = { queue.post(it) },
                    storageDir = dir,
                )
            val saved = mutableListOf<Pair<String, String?>>()
            hub.onTranscriptSaved = { bin, sid -> saved += bin to sid }

            val agy = requireNotNull(hub.tab("agy"))
            val receipt = CallReceipt(hub, CallOrigin(agy), "c-bg", "lost")
            hub.selectTab("codex")
            receipt.end("00:10", "working", true)
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())

            receipt.complete("completed on background tab")
            hub.awaitStorageIdle()
            queue.drainAll()
            assertEquals(listOf("agy" to null), saved)

            saved.clear()
            hub.appendUser("agy", "before clear")
            hub.awaitStorageIdle()
            assertTrue(queue.size() > 0)
            hub.newSession("agy")
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())
            assertEquals("[]", File(dir, "transcript-agy.json").readText())
            assertFalse(File(dir, "session-agy.json").exists())

            hub.setSessionId("agy", "s1", listOf(VoiceSession.Entry("you", "from s1")))
            hub.awaitStorageIdle()
            val staleS1Batch = queue.takeAll()
            assertTrue(staleS1Batch.isNotEmpty())
            hub.setSessionId("agy", "s2", listOf(VoiceSession.Entry("you", "from s2")))
            hub.awaitStorageIdle()
            hub.setSessionId("agy", "s1", listOf(VoiceSession.Entry("you", "reopened s1")))
            hub.awaitStorageIdle()

            staleS1Batch.forEach { it() }
            assertTrue(saved.isEmpty())
            queue.drainAll()
            assertEquals(listOf("agy" to "s1"), saved)

            saved.clear()
            hub.ensureStarted("agy")
            settle(hub, queue)
            hub.appendUser("agy", "during s1")
            hub.awaitStorageIdle()
            val staleBeforeSwitch = queue.takeAll()
            assertTrue(staleBeforeSwitch.isNotEmpty())
            sessions.getValue("agy").emit(listOf(LinkEvent.Session("s2")))
            settle(hub, queue)
            staleBeforeSwitch.forEach { it() }
            assertTrue(saved.isEmpty())
            val switchedSessionJson = JSONObject(File(dir, "session-agy.json").readText())
            assertEquals("s2", switchedSessionJson.getString("id"))
            assertFalse(switchedSessionJson.has("transcriptSha256"))

            saved.clear()
            hub.appendUser("agy", "before uninstall")
            hub.awaitStorageIdle()
            val onlyCodex = AGENTS.filter { it.bin == "codex" }
            val agyAndCodex = AGENTS.filter { it.bin in setOf("agy", "codex") }
            hub.syncInstalled(onlyCodex)
            hub.syncInstalled(agyAndCodex)
            settle(hub, queue)
            assertTrue(saved.isEmpty())
        }

    @Test
    fun initialSessionBindingPreservesFollowKeyAndPairsTranscriptSha256() =
        withTempDir { dir ->
            val queue = ManualMainQueue()
            val sessions = LinkedHashMap<String, FakeSession>()
            val hub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { spec, _, onEvents ->
                        FakeSession(spec.bin).also {
                            it.emit = onEvents
                            sessions[spec.bin] = it
                        }
                    },
                    postMain = { queue.post(it) },
                    storageDir = dir,
                )
            val saved = mutableListOf<Pair<String, String?>>()
            hub.onTranscriptSaved = { bin, sid -> saved += bin to sid }

            val tab = requireNotNull(hub.tab("agy"))
            val originalKey = tab.followKey
            assertTrue(hub.sendPrompt("initial prompt", bin = "agy"))
            hub.awaitStorageIdle()
            val preBindCallbacks = queue.takeAll()
            assertTrue(preBindCallbacks.isNotEmpty())
            assertTrue(saved.isEmpty())

            sessions.getValue("agy").emit(listOf(LinkEvent.Session("bound-session-1")))
            settle(hub, queue)
            preBindCallbacks.forEach { it() }

            assertEquals(originalKey, tab.followKey)
            assertEquals(listOf("agy" to "bound-session-1"), saved)
            val transcriptRaw = File(dir, "transcript-agy.json").readText()
            val sessionJson = JSONObject(File(dir, "session-agy.json").readText())
            assertEquals("bound-session-1", sessionJson.getString("id"))
            assertEquals(originalKey, sessionJson.getString("followKey"))
            assertEquals(AssistantHashing.sha256Hex(transcriptRaw), sessionJson.getString("transcriptSha256"))
        }

    @Test
    fun survivingCallbackSwapClearAndOutOfOrderMainDeliveryBehaveSafely() =
        withTempDir { dir ->
            val queue = ManualMainQueue()
            val hub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { _, _, _ -> null },
                    postMain = { queue.post(it) },
                    storageDir = dir,
                )

            val firstSink = mutableListOf<Pair<String, String?>>()
            hub.onTranscriptSaved = { bin, sid -> firstSink += bin to sid }
            hub.appendUser("agy", "one")
            hub.awaitStorageIdle()
            hub.onTranscriptSaved = null
            queue.drainAll()
            assertTrue(firstSink.isEmpty())

            val secondSink = mutableListOf<Pair<String, String?>>()
            hub.onTranscriptSaved = { bin, sid -> firstSink += bin to sid }
            hub.appendUser("agy", "two")
            hub.awaitStorageIdle()
            hub.onTranscriptSaved = { bin, sid -> secondSink += bin to sid }
            queue.drainAll()
            assertTrue(firstSink.isEmpty())
            assertEquals(listOf("agy" to null), secondSink)

            secondSink.clear()
            hub.appendUser("agy", "first")
            hub.awaitStorageIdle()
            hub.appendUser("agy", "second")
            hub.awaitStorageIdle()
            assertEquals(2, queue.size())
            val later = requireNotNull(queue.popLast())
            val earlier = requireNotNull(queue.popFirst())
            later()
            earlier()
            assertEquals(1, secondSink.size)
        }

    @Test
    fun writeFailureBlocksNotificationAndScheduledOrManualRetryRecovers() =
        withTempDir { dir ->
            val queue = ManualMainQueue()
            val scheduler = ManualDelayedScheduler()
            val trace = TaskTrace(File(dir, "trace").apply { mkdirs() })
            val hub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { _, _, _ -> null },
                    postMain = { queue.post(it) },
                    storageDir = dir,
                    scheduleMainDelayed = scheduler.schedule,
                    transcriptRetryDelayMs = 500L,
                ).also { it.taskTrace = trace }
            val saved = mutableListOf<Pair<String, String?>>()
            hub.onTranscriptSaved = { bin, sid -> saved += bin to sid }

            val agy = requireNotNull(hub.tab("agy"))
            val transcriptFile = File(dir, "transcript-agy.json")
            blockPathAsDirectory(transcriptFile)

            val finalCall = VoiceSession.Entry("note", "Call\nRetry me", call = CallStamp("c-retry", pending = false, interrupted = "lost"))
            hub.recordCall(agy, finalCall, update = false)
            hub.awaitStorageIdle()
            queue.drainAll()

            assertTrue(saved.isEmpty())
            assertFalse(File(dir, "transcript-agy.json.tmp").exists())
            assertEquals(listOf(TraceKind.Published, TraceKind.DeckWriteFailed), trace.read(call = "c-retry").rows.map { it.kind })
            assertEquals(1, scheduler.activeCount())
            assertEquals(500L, scheduler.entries.last().delayMs)

            assertTrue(scheduler.fireLastActive())
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())
            assertEquals(1000L, scheduler.entries.last().delayMs)

            transcriptFile.deleteRecursively()
            assertTrue(scheduler.fireLastActive())
            hub.awaitStorageIdle()
            queue.drainAll()

            assertEquals(listOf("agy" to null), saved)
            assertTrue(transcriptFile.isFile)
            assertTrue(transcriptFile.readText().contains("Retry me"))
            assertTrue(TraceKind.DeckSaved in trace.read(call = "c-retry").rows.map { it.kind })

            saved.clear()
            hub.setSessionId("agy", "s-pair", listOf(VoiceSession.Entry("you", "seed")))
            hub.awaitStorageIdle()
            queue.drainAll()
            assertEquals(1, saved.size)

            saved.clear()
            val sessionFile = File(dir, "session-agy.json")
            blockPathAsDirectory(sessionFile)
            hub.appendUser("agy", "needs pair")
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())

            sessionFile.deleteRecursively()
            assertTrue(hub.retryPendingTranscriptSave("agy"))
            hub.awaitStorageIdle()
            queue.drainAll()
            assertEquals(listOf("agy" to "s-pair"), saved)
            assertEquals(
                AssistantHashing.sha256Hex(transcriptFile.readText()),
                JSONObject(sessionFile.readText()).getString("transcriptSha256"),
            )

            saved.clear()
            blockPathAsDirectory(transcriptFile)
            hub.appendUser("agy", "will be cleared")
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())
            assertEquals(1, scheduler.activeCount())
            val cancelledScheduled = scheduler.entries.last()
            hub.newSession("agy")
            assertTrue(cancelledScheduled.cancelled)
            transcriptFile.deleteRecursively()
            cancelledScheduled.action()
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())

            val codex = requireNotNull(hub.tab("codex"))
            val codexTranscript = File(dir, "transcript-codex.json")
            blockPathAsDirectory(codexTranscript)
            val pendingFail = VoiceSession.Entry("note", "Call\nStill pending", call = CallStamp("c-pend-fail", pending = true, interrupted = "lost"))
            hub.recordCall(codex, pendingFail, update = false)
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())
            codexTranscript.deleteRecursively()
            assertTrue(hub.retryPendingTranscriptSave("codex"))
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())
            assertTrue(codexTranscript.isFile)
            assertTrue(TraceKind.DeckSaved in trace.read(call = "c-pend-fail").rows.map { it.kind })

            blockPathAsDirectory(codexTranscript)
            hub.appendUser("codex", "failed user write")
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())
            codexTranscript.deleteRecursively()
            val pendingRecovery = VoiceSession.Entry("note", "Call\nPending piggyback", call = CallStamp("c-piggy", pending = true, interrupted = "lost"))
            hub.recordCall(codex, pendingRecovery, update = false)
            hub.awaitStorageIdle()
            queue.drainAll()
            assertEquals(listOf("codex" to null), saved)
        }

    @Test
    fun missingStorageDirAndMissingUserContextDoNotTriggerSpuriousTranscriptSaved() =
        withTempDir { dir ->
            val sessionsNoDir = LinkedHashMap<String, FakeSession>()
            val noDirHub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { spec, _, onEvents ->
                        FakeSession(spec.bin).also {
                            it.emit = onEvents
                            sessionsNoDir[spec.bin] = it
                        }
                    },
                    storageDir = null,
                )
            val noDirTranscriptEvents = mutableListOf<Pair<String, String?>>()
            val noDirTurnEvents = mutableListOf<String>()
            noDirHub.onTranscriptSaved = { bin, sid -> noDirTranscriptEvents += bin to sid }
            noDirHub.onUserTurnCompleted = { bin -> noDirTurnEvents += bin }

            assertTrue(noDirHub.sendPrompt("in memory only", bin = "agy"))
            sessionsNoDir.getValue("agy").emit(listOf(LinkEvent.Text("reply"), LinkEvent.Done()))
            val noDirTab = requireNotNull(noDirHub.tab("agy"))
            noDirHub.recordCall(noDirTab, VoiceSession.Entry("note", "Call\nFinal", call = CallStamp("c-mem", pending = false, interrupted = "lost")), update = false)
            noDirHub.newSession("agy")
            assertFalse(noDirHub.retryPendingTranscriptSave("agy"))
            assertTrue(noDirTranscriptEvents.isEmpty())
            assertEquals(listOf("agy"), noDirTurnEvents)

            val queue = ManualMainQueue()
            val hub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { _, _, _ -> null },
                    postMain = { queue.post(it) },
                    storageDir = dir,
                )
            val saved = mutableListOf<Pair<String, String?>>()
            hub.onTranscriptSaved = { bin, sid -> saved += bin to sid }

            hub.appendNote("agy", "Allowing all...")
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())

            hub.removeLastNote("agy", "Allowing all...")
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())

            hub.newSession("agy")
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())

            hub.setSessionId("agy", "s-empty", emptyList())
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())

            hub.setSessionId("agy", "s-blank", listOf(VoiceSession.Entry("note", "sys"), VoiceSession.Entry("you", "   ")))
            hub.awaitStorageIdle()
            queue.drainAll()
            assertTrue(saved.isEmpty())
        }

    @Test
    fun userTurnCompletedOrdersAfterAtomicSaveHandlesFailuresAndDropsStaleOrUnsolicitedDone() =
        withTempDir { dir ->
            val queue = ManualMainQueue()
            val sessions = LinkedHashMap<String, FakeSession>()
            val hub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { spec, _, onEvents ->
                        FakeSession(spec.bin).also {
                            it.emit = onEvents
                            sessions[spec.bin] = it
                        }
                    },
                    postMain = { queue.post(it) },
                    storageDir = dir,
                )
            val timeline = mutableListOf<String>()
            hub.onTranscriptSaved = { bin, _ -> timeline += "saved:$bin" }
            hub.onUserTurnCompleted = { bin -> timeline += "turn:$bin" }

            hub.ensureStarted("agy")
            sessions.getValue("agy").emit(listOf(LinkEvent.Done()))
            settle(hub, queue)
            assertTrue(timeline.isEmpty())

            assertTrue(hub.sendPrompt("write plan", bin = "agy"))
            settle(hub, queue)
            assertEquals(listOf("saved:agy"), timeline)
            timeline.clear()

            sessions.getValue("agy").emit(listOf(LinkEvent.Text("plan ready"), LinkEvent.Done()))
            queue.drainAll()
            assertTrue(timeline == listOf("saved:agy", "turn:agy").take(timeline.size))
            settle(hub, queue)
            assertEquals(listOf("saved:agy", "turn:agy"), timeline)
            assertTrue(File(dir, "transcript-agy.json").readText().contains("plan ready"))

            timeline.clear()
            val transcriptFile = File(dir, "transcript-agy.json")
            assertTrue(hub.sendPrompt("second turn", bin = "agy"))
            settle(hub, queue)
            timeline.clear()

            blockPathAsDirectory(transcriptFile)
            sessions.getValue("agy").emit(listOf(LinkEvent.Text("deferred reply"), LinkEvent.Done()))
            settle(hub, queue)
            assertTrue(timeline.isEmpty())

            transcriptFile.deleteRecursively()
            assertTrue(hub.retryPendingTranscriptSave("agy"))
            settle(hub, queue)
            assertEquals(listOf("saved:agy", "turn:agy"), timeline)

            timeline.clear()
            hub.listener =
                object : AgentHubListener {
                    override fun onHubText(bin: String, chunk: String, speak: Boolean) = Unit
                    override fun onHubWorking(bin: String, speak: Boolean) = Unit
                    override fun onHubApproval(bin: String, approval: VoiceSession.Approval, speak: Boolean) = Unit
                    override fun onHubImage(bin: String, guestPath: String) = Unit
                    override fun onHubDone(
                        bin: String,
                        error: String?,
                        cancelled: Boolean,
                        hadReply: Boolean,
                        replySnapshot: String,
                        speak: Boolean,
                    ) {
                        hub.newSession(bin)
                    }
                }
            assertTrue(hub.sendPrompt("will reset in listener", bin = "agy"))
            settle(hub, queue)
            timeline.clear()
            sessions.getValue("agy").emit(listOf(LinkEvent.Text("discarded"), LinkEvent.Done()))
            settle(hub, queue)
            assertTrue(timeline.isEmpty())
        }

    @Test
    fun sessionAndTranscriptPairingPreservesFollowKeyAndLegacyCompatibility() =
        withTempDir { dir ->
            val queue = ManualMainQueue()
            val sessions = LinkedHashMap<String, FakeSession>()
            val hub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { spec, _, onEvents ->
                        FakeSession(spec.bin).also {
                            it.emit = onEvents
                            sessions[spec.bin] = it
                        }
                    },
                    postMain = { queue.post(it) },
                    storageDir = dir,
                )

            val preservedKey = "1234567890abcdef1234567890abcdef"
            hub.setSessionId("agy", "s-prev", listOf(VoiceSession.Entry("you", "restored line")), followKey = preservedKey)
            settle(hub, queue)

            val transcriptFile = File(dir, "transcript-agy.json")
            val sessionFile = File(dir, "session-agy.json")
            val transcriptRaw = transcriptFile.readText()
            assertEquals(1, JSONArray(transcriptRaw).length())
            val expectedHash = AssistantHashing.sha256Hex(transcriptRaw)
            val sessionJson = JSONObject(sessionFile.readText())
            assertEquals("s-prev", sessionJson.getString("id"))
            assertEquals(preservedKey, sessionJson.getString("followKey"))
            assertEquals(expectedHash, sessionJson.getString("transcriptSha256"))

            hub.ensureStarted("agy")
            sessions.getValue("agy").emit(listOf(LinkEvent.Telemetry(contextPercent = 55)))
            settle(hub, queue)
            val updatedSessionJson = JSONObject(sessionFile.readText())
            assertEquals(55, updatedSessionJson.getInt("contextPercent"))
            assertEquals(expectedHash, updatedSessionJson.getString("transcriptSha256"))

            val reloadedSessions = LinkedHashMap<String, FakeSession>()
            val reloaded =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { spec, _, onEvents ->
                        FakeSession(spec.bin).also {
                            it.emit = onEvents
                            reloadedSessions[spec.bin] = it
                        }
                    },
                    postMain = { queue.post(it) },
                    storageDir = dir,
                )
            assertEquals("s-prev", reloaded.tab("agy")?.sessionId)
            assertEquals(preservedKey, reloaded.tab("agy")?.followKey)
            reloaded.ensureStarted("agy")
            reloadedSessions.getValue("agy").emit(listOf(LinkEvent.Telemetry(contextPercent = 60)))
            settle(reloaded, queue)
            assertEquals(expectedHash, JSONObject(sessionFile.readText()).getString("transcriptSha256"))

            val legacyDir = File(dir, "legacy").apply { mkdirs() }
            File(legacyDir, "session-agy.json").writeText("""{"id":"legacy-1","at":${System.currentTimeMillis()},"busy":false}""")
            File(legacyDir, "transcript-agy.json").writeText(JSONArray().put(VoiceSession.Entry("you", "old").persisted()).toString())
            val legacyHub = AgentHub(initialSpecs = makeSpecs(), launcher = { _, _, _ -> null }, storageDir = legacyDir)
            assertEquals("legacy-1", legacyHub.tab("agy")?.sessionId)
            assertEquals(1, legacyHub.tab("agy")?.transcript?.size)

            val tornDir = File(dir, "torn").apply { mkdirs() }
            val fakeHash = "0".repeat(64)
            File(tornDir, "session-agy.json").writeText(
                """{"id":"torn-1","at":${System.currentTimeMillis()},"busy":false,"transcriptSha256":"$fakeHash"}""",
            )
            File(tornDir, "transcript-agy.json").writeText(JSONArray().put(VoiceSession.Entry("you", "different").persisted()).toString())
            val tornSessions = LinkedHashMap<String, FakeSession>()
            val tornHub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { spec, _, onEvents ->
                        FakeSession(spec.bin).also {
                            it.emit = onEvents
                            tornSessions[spec.bin] = it
                        }
                    },
                    storageDir = tornDir,
                )
            assertNull(tornHub.tab("agy")?.sessionId)
            assertTrue(tornHub.tab("agy")?.transcript.orEmpty().isEmpty())
            assertTrue(tornHub.tab("agy")?.transcriptIntegrityMismatch == true)
            val tornSnap = AgentSessionReader({ tornHub }, tornDir).readMatching("agy")!!.single()
            assertTrue(tornSnap.descriptor.incompleteCoverage)
            assertTrue(tornSnap.entries.isEmpty())
            tornHub.ensureStarted("agy")
            tornSessions.getValue("agy").emit(listOf(LinkEvent.Telemetry(contextPercent = 70)))
            tornHub.awaitStorageIdle()
            assertEquals(fakeHash, JSONObject(File(tornDir, "session-agy.json").readText()).getString("transcriptSha256"))
            tornSessions.getValue("agy").emit(listOf(LinkEvent.Session("fresh-2")))
            tornHub.awaitStorageIdle()
            val healedSession = JSONObject(File(tornDir, "session-agy.json").readText())
            assertEquals("fresh-2", healedSession.getString("id"))
            assertEquals(AssistantHashing.sha256Hex("[]"), healedSession.getString("transcriptSha256"))
            assertEquals("[]", File(tornDir, "transcript-agy.json").readText())
        }

    @Test
    fun hydratedSessionRejectsCrossSessionMismatchAndPreservesInterruptedSameSessionUpdate() =
        withTempDir { dir ->
            val fkA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
            val crossDir = File(dir, "cross").apply { mkdirs() }
            val sessionAText = JSONArray().put(VoiceSession.Entry("you", "session A task").persisted()).toString()
            val sessionBText = JSONArray().put(VoiceSession.Entry("you", "session B secret").persisted()).toString()
            File(crossDir, "session-agy.json").writeText(
                JSONObject()
                    .put("id", "s-a")
                    .put("at", System.currentTimeMillis())
                    .put("busy", false)
                    .put("followKey", fkA)
                    .put("title", "Session A")
                    .put("transcriptSha256", AssistantHashing.sha256Hex(sessionAText))
                    .toString(),
            )
            File(crossDir, "transcript-agy.json").writeText(sessionBText)
            val crossHub = AgentHub(initialSpecs = makeSpecs(), launcher = { _, _, _ -> null }, storageDir = crossDir)
            val crossTab = requireNotNull(crossHub.tab("agy"))
            assertNull(crossTab.sessionId)
            assertNotEquals(fkA, crossTab.followKey)
            assertNull(crossTab.sessionTitle)
            assertTrue(crossTab.transcript.isEmpty())
            assertTrue(crossTab.transcriptIntegrityMismatch)
            val crossReview = AgentSessionReader({ crossHub }, crossDir).readMatching("agy")!!.single()
            assertTrue(crossReview.descriptor.incompleteCoverage)
            assertTrue(crossReview.entries.isEmpty())

            val emptyPrefixDir = File(dir, "empty-prefix").apply { mkdirs() }
            File(emptyPrefixDir, "session-agy.json").writeText(
                JSONObject()
                    .put("id", "s-empty")
                    .put("at", System.currentTimeMillis())
                    .put("busy", false)
                    .put("transcriptSha256", AssistantHashing.sha256Hex("[]"))
                    .toString(),
            )
            File(emptyPrefixDir, "transcript-agy.json").writeText(sessionBText)
            val emptyPrefixHub = AgentHub(initialSpecs = makeSpecs(), launcher = { _, _, _ -> null }, storageDir = emptyPrefixDir)
            assertNull(emptyPrefixHub.tab("agy")?.sessionId)
            assertTrue(emptyPrefixHub.tab("agy")?.transcript.orEmpty().isEmpty())

            val appendDir = File(dir, "same-append").apply { mkdirs() }
            val e1 = VoiceSession.Entry("you", "first turn")
            val e2 = VoiceSession.Entry("agent", "second turn")
            val beforeAppend = JSONArray(listOf(e1.persisted())).toString()
            val afterAppend = JSONArray(listOf(e1.persisted(), e2.persisted())).toString()
            File(appendDir, "session-agy.json").writeText(
                JSONObject()
                    .put("id", "s-same")
                    .put("at", System.currentTimeMillis())
                    .put("busy", false)
                    .put("followKey", fkA)
                    .put("transcriptSha256", AssistantHashing.sha256Hex(beforeAppend))
                    .toString(),
            )
            File(appendDir, "transcript-agy.json").writeText(afterAppend)
            val appendHub = AgentHub(initialSpecs = makeSpecs(), launcher = { _, _, _ -> null }, storageDir = appendDir)
            assertEquals("s-same", appendHub.tab("agy")?.sessionId)
            assertEquals(fkA, appendHub.tab("agy")?.followKey)
            assertEquals(listOf("first turn", "second turn"), appendHub.tab("agy")?.transcript?.map { it.text })
            assertFalse(appendHub.tab("agy")?.transcriptIntegrityMismatch == true)
            val appendReview = AgentSessionReader({ null }, appendDir).readMatching("agy")!!.single()
            assertFalse(appendReview.descriptor.incompleteCoverage)
            assertEquals(listOf("first turn", "second turn"), appendReview.entries.map { it.text })

            val pendingDir = File(dir, "same-pending").apply { mkdirs() }
            val oldSnapshot = JSONArray(listOf(VoiceSession.Entry("you", "evicted oldest").persisted())).toString()
            val newSnapshot = JSONArray(listOf(VoiceSession.Entry("you", "updated in place").persisted())).toString()
            File(pendingDir, "session-agy.json").writeText(
                JSONObject()
                    .put("id", "s-pending")
                    .put("at", System.currentTimeMillis())
                    .put("busy", false)
                    .put("followKey", fkA)
                    .put("transcriptSha256", AssistantHashing.sha256Hex(oldSnapshot))
                    .put("pendingTranscriptSha256", AssistantHashing.sha256Hex(newSnapshot))
                    .toString(),
            )
            File(pendingDir, "transcript-agy.json").writeText(newSnapshot)
            val pendingHub = AgentHub(initialSpecs = makeSpecs(), launcher = { _, _, _ -> null }, storageDir = pendingDir)
            assertEquals("s-pending", pendingHub.tab("agy")?.sessionId)
            assertEquals(fkA, pendingHub.tab("agy")?.followKey)
            assertEquals(listOf("updated in place"), pendingHub.tab("agy")?.transcript?.map { it.text })
            val pendingReview = AgentSessionReader({ null }, pendingDir).readMatching("agy")!!.single()
            assertFalse(pendingReview.descriptor.incompleteCoverage)
            assertEquals(listOf("updated in place"), pendingReview.entries.map { it.text })
        }

    @Test
    fun voiceSessionResumePreviousVerifiesPairBeforeSetSessionId() =
        withTempDir { dir ->
            val queue = ManualMainQueue()
            val hub =
                AgentHub(
                    initialSpecs = makeSpecs(),
                    launcher = { _, _, _ -> null },
                    postMain = { queue.post(it) },
                    storageDir = dir,
                )
            val currentKey = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
            val prevKey = "cccccccccccccccccccccccccccccccc"
            hub.setSessionId("agy", "s-current", listOf(VoiceSession.Entry("you", "current work")), followKey = currentKey)
            settle(hub, queue)

            val prevAText = JSONArray(listOf(VoiceSession.Entry("you", "prev A").persisted())).toString()
            val foreignText = JSONArray(listOf(VoiceSession.Entry("you", "foreign session B").persisted())).toString()
            File(dir, "previous-session-agy.json").writeText(
                JSONObject()
                    .put("id", "s-prev-a")
                    .put("at", System.currentTimeMillis())
                    .put("followKey", prevKey)
                    .put("transcriptSha256", AssistantHashing.sha256Hex(prevAText))
                    .toString(),
            )
            File(dir, "previous-transcript-agy.json").writeText(foreignText)

            var verifiedCallbackInvoked = false
            assertNull(VoiceSession.readVerifiedPreviousSession(dir, "agy"))
            assertFalse(VoiceSession.resumePreviousIntoHub(dir, "agy", hub) { verifiedCallbackInvoked = true })
            assertFalse(verifiedCallbackInvoked)
            assertEquals("s-current", hub.tab("agy")?.sessionId)
            assertEquals(currentKey, hub.tab("agy")?.followKey)
            assertEquals(listOf("current work"), hub.tab("agy")?.transcript?.map { it.text })
            val prevReviewMismatch = AgentSessionReader({ hub }, dir).readMatching("agy:previous")!!.single()
            assertTrue(prevReviewMismatch.descriptor.incompleteCoverage)
            assertTrue(prevReviewMismatch.entries.isEmpty())

            val prevAppended =
                JSONArray(
                    listOf(
                        VoiceSession.Entry("you", "prev A").persisted(),
                        VoiceSession.Entry("agent", "prev A reply").persisted(),
                    ),
                ).toString()
            File(dir, "previous-transcript-agy.json").writeText(prevAppended)
            assertTrue(VoiceSession.resumePreviousIntoHub(dir, "agy", hub) { verifiedCallbackInvoked = true })
            settle(hub, queue)
            assertTrue(verifiedCallbackInvoked)
            assertEquals("s-prev-a", hub.tab("agy")?.sessionId)
            assertEquals(prevKey, hub.tab("agy")?.followKey)
            assertEquals(listOf("prev A", "prev A reply"), hub.tab("agy")?.transcript?.map { it.text })

            val legacyPrevDir = File(dir, "legacy-prev").apply { mkdirs() }
            File(legacyPrevDir, "previous-session-agy.json").writeText("""{"id":"s-legacy-prev","at":${System.currentTimeMillis()}}""")
            File(legacyPrevDir, "previous-transcript-agy.json").writeText(
                JSONArray(listOf(VoiceSession.Entry("you", "legacy previous line").persisted())).toString(),
            )
            val legacyHub = AgentHub(initialSpecs = makeSpecs(), launcher = { _, _, _ -> null }, postMain = { queue.post(it) }, storageDir = legacyPrevDir)
            assertTrue(VoiceSession.resumePreviousIntoHub(legacyPrevDir, "agy", legacyHub))
            settle(legacyHub, queue)
            assertEquals("s-legacy-prev", legacyHub.tab("agy")?.sessionId)
            assertEquals(listOf("legacy previous line"), legacyHub.tab("agy")?.transcript?.map { it.text })
        }
}
