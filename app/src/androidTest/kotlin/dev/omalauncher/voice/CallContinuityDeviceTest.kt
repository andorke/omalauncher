package dev.omalauncher.voice

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.App
import dev.omalauncher.assistant.TaskRunStatus
import dev.omalauncher.voice.live.*
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class CallContinuityDeviceTest {
    private val runner get() = InstrumentationRegistry.getInstrumentation()
    private val args get() = InstrumentationRegistry.getArguments()
    private val app get() = runner.targetContext.applicationContext as App
    private val started = SystemClock.elapsedRealtime()
    private fun progress(step: String) {
        runner.sendStatus(0, Bundle().apply {
            putString("checkpoint", "${SystemClock.elapsedRealtime() - started}ms $step")
        })
    }

    private class RemoteSession(
        scope: CoroutineScope,
        private val config: CallAgentConfig,
        name: String,
        receive: (List<LinkEvent>) -> Unit,
    ) : AgentSessionHandle {
        private val socket = LocalSocket()
        private val outgoing = Channel<String>(Channel.UNLIMITED)
        private val link = config.link { outgoing.trySend(it) }.also { agent ->
            (agent as? RpcLink)?.watchRequests(android.os.Handler(android.os.Looper.getMainLooper())) {
                receive(listOf(LinkEvent.Failed("timeout", timedOut = true)))
            }
        }
        private val connection = scope.launch(Dispatchers.IO) {
            try {
                socket.connect(LocalSocketAddress(name))
                val writer = launch(Dispatchers.IO) {
                    val out = socket.outputStream.bufferedWriter()
                    for (line in outgoing) {
                        out.write(line)
                        out.newLine()
                        out.flush()
                    }
                }
                withContext(Dispatchers.Main) { receive(link.open(null)) }
                val input = socket.inputStream.bufferedReader()
                while (isActive) {
                    val line = input.readLine() ?: break
                    withContext(Dispatchers.Main) { receive(link.read(line)) }
                }
                writer.cancel()
            } finally {
                if (isActive) withContext(Dispatchers.Main) { receive(listOf(LinkEvent.Failed("transport closed"))) }
            }
        }

        override fun sendPrompt(text: String) = link.prompt(config.request(text))
        override fun sendCallReply(answer: String) = link.prompt(config.request(answer, true))
        override fun sendCallStep(step: String) = link.prompt(config.request(step, reply = true, sequence = true))
        override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) =
            link.answer(id, allow, always, instead)
        override fun sendQuestionAnswer(id: String, answer: String?) = link.answerQuestion(id, answer)
        override fun sendCancel() = link.cancel()
        override fun close() {
            (link as? RpcLink)?.stopPendingRequests()
            connection.cancel()
            outgoing.close()
            runCatching { socket.close() }
        }
    }

    private class AudioProbe(private val target: OpenAiVoice = OpenAiVoice()) : RealtimeVoiceEngine by target {
        val packets = AtomicInteger()
        val commits = AtomicInteger()
        val text = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val tools = java.util.concurrent.ConcurrentLinkedQueue<String>()
        @Volatile var error = ""
        override fun connect(profile: LiveProfile, home: File, event: (JSONObject) -> Unit, failure: () -> Unit) {
            target.connect(profile, home, { data ->
                when (data.optString("type")) {
                    "response.output_audio.delta" -> packets.incrementAndGet()
                    "input_audio_buffer.committed" -> commits.incrementAndGet()
                    "response.output_audio_transcript.done" -> text.add(data.optString("transcript"))
                    "response.function_call_arguments.done" -> tools.add(data.optString("name"))
                    "error" -> error = data.optJSONObject("error")?.optString("code").orEmpty().take(40)
                }
                event(data)
            }, failure)
        }
    }

    private fun host(scope: CoroutineScope, cwd: String, socket: String, engine: String = "agy") = object : CallHost {
            private val spec = when (engine) {
                "agy" -> AgentTabSpec("agy", "AGY", "acp", cwd)
                "codex" -> AgentTabSpec("codex", "Codex", "APP-SRV", cwd)
                else -> error("Unsupported test agent")
            }
            override val hub = AgentHub(listOf(spec), launcher = { spec, _, listener ->
                RemoteSession(scope, requireNotNull(spec.call), socket, listener)
            })
            override val loaded = true
            override val connected = true
            override fun sync() = Unit
            override fun unavailable(bin: String?) = if (bin == engine) null else "no_originating_agent"
            override suspend fun prepare(bin: String) = true
        }

    @Test fun twoWorkersDrainTheCorrectedQueueAfterDisconnect() = runBlocking {
        assumeTrue(Build.HARDWARE == "ranchu" && args.getString("petrAgy") == "true")
        val socket = requireNotNull(args.getString("petrSocket"))
        val cwd = requireNotNull(args.getString("petrWorkspace"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val agent = withContext(Dispatchers.Main) { host(scope, cwd, socket, args.getString("petrEngine") ?: "agy") }
        val runtime = withContext(Dispatchers.Main) { app.runtime.also { it.start() } }
        val activity = runner.startActivitySync(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        val agents = withContext(Dispatchers.Main) { CallAgent(app, runtime, agent) }
        val ids = List(4) { java.util.UUID.randomUUID().toString() }
        val tab = requireNotNull(agent.hub.activeTab)
        val session = withContext(Dispatchers.Main) { agents.Session(CallOrigin(tab), true, runtime.liveStore.revision) }
        val tasks = listOf(
            "Прочитай только Север.txt в рабочей папке. Сложи три числа и умножь сумму на два. Назови число цифрами.",
            "Прочитай только Юг.txt в рабочей папке. Какой там цвет и сколько минут? Сохрани число цифрами.",
            "Назови третье число из Север.txt.",
            "Не выполняй никаких действий.",
        )
        val ended = mutableMapOf<String, CallOutcome>()
        try {
            withContext(Dispatchers.Main) {
                val jobs = ids.mapIndexed { i, id ->
                    requireNotNull(session.start(tasks[i], {}, { ended[id] = it }, id))
                }
                delay(120)
                assertTrue(jobs[2].queued && jobs[3].queued)
                assertEquals("updated", jobs[2].control("update", "Прочитай Север.txt из рабочей папки. Верни произведение первого и второго числа цифрами."))
                assertEquals("cancelled", jobs[3].control("cancel"))
                jobs.take(3).forEach { work ->
                    assertTrue(work.detach { ended[work.id] = it })
                }
                session.close()
                progress("queued, revised, cancelled, detached")
                withTimeout(120000) {
                    while (ended.size < 4) delay(100)
                }
                progress("outcomes " + ids.map { ended[it]?.state.toString() + "/" + ended[it]?.reason })
                assertEquals(CallState.Cancelled, ended[ids[3]]?.state)
                assertTrue(ended[ids[0]]?.finding?.contains("48") == true)
                assertTrue(ended[ids[1]]?.finding?.contains("93") == true)
                assertTrue(ended[ids[2]]?.finding?.contains("56") == true)
                assertEquals(4, runtime.assistantTasks.uiState.runs.count { it.taskId in ids && !it.isActive })
                assertTrue(tab.transcript.isEmpty())
                withContext(Dispatchers.IO) {
                    for ((i, id) in ids.withIndex()) {
                        val report = runtime.taskTrace.read(task = id)
                        val stages = report.rows.map { it.kind.name }
                        assertEquals(stages.toString(), 1, stages.count { it == "Registered" })
                        if (i == 3) {
                            assertEquals(stages.toString(), 1, stages.count { it == "Cancelled" })
                            assertFalse("Sent" in stages)
                        } else {
                            for (stage in listOf("Slot", "Ready", "Sent", "FirstEvent", "Verified", "Saved"))
                                assertEquals(stages.toString(), 1, stages.count { it == stage })
                            assertTrue(stages.toString(), (if (i < 2) "Preparing" else "Reused") in stages)
                            assertTrue(report.summary().getBoolean("verified"))
                            assertTrue(report.summary().getBoolean("result_saved"))
                        }
                        if (i > 1) assertTrue(stages.toString(), "WaitingSlot" in stages)
                        if (i == 2) assertTrue(stages.toString(), "Correction" in stages)
                    }
                }
            }
        } finally {
            runner.runOnMainSync {
                ids.forEach(agents::stop)
                session.close()
                activity.finish()
            }
            scope.cancel()
        }
    }

    @Test fun liveParallelThenReadFromNextCall() = runBlocking {
        assumeTrue(Build.HARDWARE == "ranchu" && args.getString("petrRealWork") == "true")
        val socket = requireNotNull(args.getString("petrSocket"))
        val cwd = requireNotNull(args.getString("petrWorkspace"))
        val runtime = withContext(Dispatchers.Main) { app.runtime.also { it.start() } }
        val activity = runner.startActivitySync(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        val store = runtime.liveStore
        assumeTrue(store.read().key.isNotBlank())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val agent = withContext(Dispatchers.Main) { host(scope, cwd, socket) }
        val agents = withContext(Dispatchers.Main) { CallAgent(app, runtime, agent) }
        val tab = requireNotNull(agent.hub.activeTab)
        val before = runtime.assistantTasks.uiState.runs.map { it.runId }.toSet()
        fun runs() = runtime.assistantTasks.uiState.runs.filter { it.isCallTask && it.runId !in before }
        var active: PetrCall? = null
        var probe = AudioProbe()
        suspend fun until(name: String, timeout: Long = 30_000, test: () -> Boolean) {
            val passed = withTimeoutOrNull(timeout) {
                while (!test()) delay(60)
                true
            }
            progress("$name ok=$passed closed=${active?.closed} commits=${probe.commits} packets=${probe.packets} tools=${probe.tools} runs=${runs().map { it.status }} err=${probe.error} lengths=${probe.text.map { it.length }}")
            assertEquals(name, true, passed)
        }
        suspend fun launchCall(): PetrCall {
            val call = PetrCall(app, runtime, probe, agents = agents) {}
            active = call
            call.start()
            until("connected") { call.ready }
            call.audio.mute(true)
            call.input.mute(false)
            return call
        }
        suspend fun speak(call: PetrCall, n: Int) {
            val utterance = withContext(Dispatchers.IO) { File(app.cacheDir, "work$n.pcm").readBytes() }
            val bytes = utterance + ByteArray(115_200)
            val count = probe.commits.get()
            withContext(Dispatchers.Default) {
                val start = SystemClock.elapsedRealtime()
                for (i in bytes.indices step 960) {
                    if (i >= utterance.size && probe.commits.get() > count) break
                    call.input.offer(bytes.copyOfRange(i, minOf(i + 960, bytes.size)))
                    delay(start + i / 48 + 20 - SystemClock.elapsedRealtime())
                }
            }
            until("utterance-$n", 12_000) { probe.commits.get() > count }
            assertEquals(count + 1, probe.commits.get())
        }
        try {
            withContext(Dispatchers.Main) {
                val first = launchCall()
                speak(first, 1)
                until("started") { runs().size == 1 }
                speak(first, 2)
                until("parallel") { runs().size == 2 }
                assertTrue(runs().all { it.isActive })
                first.toggleMiniDeck()
                assertTrue(first.miniDeck && runs().all { it.isActive })
                until("first-finding", 90_000) { runs().any { it.status == TaskRunStatus.SUCCEEDED } }
                until("audible-result") { probe.packets.get() > 0 && first.audible }
                until("two-results", 90_000) { runs().none { it.isActive } }
                assertTrue(runs().all { it.status == TaskRunStatus.SUCCEEDED })
                until("both-reported", 75_000) {
                    val output = probe.text.joinToString(" ").lowercase()
                    ("48" in output || "сорок восемь" in output) && "син" in output && ("93" in output || "девяносто" in output)
                }
                until("drained", 60_000) { !first.audio.playing && !first.turns.responding }
                val count = probe.packets.get()
                delay(1800)
                assertEquals(count, probe.packets.get())
                speak(first, 4)
                until("new-work") { runs().size == 3 && runs().any { it.isActive } }
                val original = runs().map { it.taskId }
                assertTrue(runs().any { it.isActive })
                first.hangUp()
                assertTrue(tab.transcript.single().call?.pending == true)
                until("after-hangup", 100_000) { tab.transcript.single().call?.pending == false }
                assertTrue(runs().all { it.status == TaskRunStatus.SUCCEEDED })
                val refs = requireNotNull(tab.transcript.single().call).tasks
                progress("receipts " + refs.map { it.outcome to it.playback })
                assertEquals(original.toSet(), refs.map { it.id }.toSet())
                assertEquals(2, refs.count { it.playback == CallPlayback.Played })
                assertEquals(1, refs.count { it.playback == CallPlayback.Silent })
                val found = original.map { runtime.assistantTasks.uiState.tasks[it]?.result?.summary.orEmpty() }
                assertTrue(found.any { "48" in it })
                assertTrue(found.any { "93" in it && "син" in it.lowercase() })
                assertTrue(found.any { "56" in it })
                probe = AudioProbe()
                val next = launchCall()
                speak(next, 3)
                until("prior-result") { probe.text.any { it.isNotBlank() } && probe.packets.get() > 0 }
                assertTrue(probe.text.any { "56" in it || "пятьдесят шесть" in it.lowercase() })
                until("second-drained") { !next.audio.playing && !next.turns.responding }
                delay(1200)
                assertEquals(1, probe.text.size)
                assertEquals(original, runs().map { it.taskId })
                assertTrue(tab.transcript.all { it.call != null })
                progress("verified")
            }
        } finally {
            runner.runOnMainSync {
                active?.stop()
                runs().filter { it.isActive }.forEach { agents.stop(it.taskId) }
                activity.finish()
            }
            scope.cancel()
        }
    }
}
