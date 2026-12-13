package dev.omalauncher.voice

import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.killTree
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class AgentConnectionFactory(
    private val proot: Proot,
    private val main: Handler = Handler(Looper.getMainLooper()),
    private val writer: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "agent-conn-write").apply { isDaemon = true } },
    private val killer: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "agent-conn-kill").apply { isDaemon = true } },
    private val dispatchOnMain: Boolean = true,
    private val deviceControlAvailable: Boolean = false,
) {
    fun open(
        bin: String,
        prompt: String,
        resume: String? = null,
        effort: String? = null,
        promptChanged: Boolean = false,
        commandOverride: String? = null,
        onEvents: (List<LinkEvent>) -> Unit,
    ): AgentSessionHandle? {
        val closed = AtomicBoolean(false)
        val processRef = AtomicReference<Process?>(null)
        fun deliver(events: List<LinkEvent>) {
            if (events.isEmpty() || closed.get()) return
            if (dispatchOnMain) {
                main.post { if (!closed.get()) onEvents(events) }
            } else {
                onEvents(events)
            }
        }
        fun connectionFailed(
            failed: Process?,
            reason: String,
        ) {
            val notify = {
                if (!closed.get() && (failed == null || processRef.get() === failed)) {
                    onEvents(listOf(LinkEvent.Failed(reason)))
                }
            }
            if (dispatchOnMain) main.post(notify) else notify()
        }

        val link =
            voiceLink(
                bin,
                { line ->
                    writer.execute {
                        if (closed.get()) return@execute
                        val p = processRef.get() ?: return@execute
                        runCatching {
                            p.outputStream.write((line + "\n").toByteArray())
                            p.outputStream.flush()
                        }.onFailure {
                            Log.w(TAG, "write failed for $bin", it)
                            connectionFailed(p, it.message ?: "agent input closed")
                        }
                    }
                },
                prompt,
                deviceControl = deviceControlAvailable,
            ) ?: return null
        val command = commandOverride ?: link.command(resume, effort)
        val processBuilder =
            runCatching { proot.process(command).redirectErrorStream(false) }
                .onFailure { Log.w(TAG, "prepare failed for $bin", it) }
                .getOrNull() ?: return null

        fun attachReaders(started: Process) {
            Thread({
                val read =
                    runCatching {
                        started.inputStream.bufferedReader().forEachLine { line ->
                            val handleLine = {
                                if (!closed.get() && processRef.get() === started) {
                                    val evs =
                                        runCatching { link.read(line) }
                                            .onFailure { Log.w(TAG, "read failed for $bin", it) }
                                            .getOrDefault(emptyList())
                                    if (evs.isNotEmpty()) onEvents(evs)
                                }
                            }
                            if (dispatchOnMain) main.post(handleLine) else handleLine()
                        }
                    }
                val code = runCatching { started.exitValue() }.getOrNull()
                connectionFailed(started, read.exceptionOrNull()?.message ?: code?.let { "exited $it" } ?: "agent output closed")
            }, "conn-read-$bin").apply { isDaemon = true }.start()
            Thread({
                runCatching {
                    started.errorStream.bufferedReader().forEachLine { line ->
                        Log.d(TAG, "$bin! ${line.take(200)}")
                    }
                }
            }, "conn-err-$bin").apply { isDaemon = true }.start()
        }

        if (dispatchOnMain) {
            writer.execute {
                if (closed.get()) return@execute
                val started =
                    runCatching { processBuilder.start() }
                        .onFailure { Log.w(TAG, "start failed for $bin", it) }
                        .getOrElse { err ->
                            connectionFailed(null, err.message ?: "failed to start $bin")
                            return@execute
                        }
                if (closed.get()) {
                    killer.execute { killTree(started) }
                    return@execute
                }
                processRef.set(started)
                attachReaders(started)
            }
        } else {
            val started =
                runCatching { processBuilder.start() }
                    .onFailure { Log.w(TAG, "start failed for $bin", it) }
                    .getOrNull() ?: return null
            processRef.set(started)
            attachReaders(started)
        }

        (link as? RpcLink)?.watchRequests(main) { method ->
            connectionFailed(processRef.get(), "$method timed out")
        }
        val opening = runCatching { link.open(resume) }.getOrElse {
            listOf(LinkEvent.Failed(it.message ?: "agent initialization failed"))
        }
        if (resume != null && promptChanged) {
            runCatching { link.markPromptUpdated() }
        }
        effort?.let { runCatching { link.setEffort(it) } }
        deliver(opening)

        return object : AgentSessionHandle {
            override fun guardVoiceTurn(on: Boolean) {
                link.guarded = on
            }

            override fun sendPrompt(text: String) {
                runCatching { link.prompt(text) }.onFailure {
                    connectionFailed(processRef.get(), it.message ?: "agent input failed")
                }
            }

            override fun sendAnswer(
                id: String,
                allow: Boolean,
                always: Boolean,
                instead: String?,
            ): Boolean = runCatching { link.answer(id, allow, always, instead) }.getOrDefault(false)

            override fun sendQuestionAnswer(
                id: String,
                answer: String?,
            ) {
                runCatching { link.answerQuestion(id, answer) }.onFailure { Log.w(TAG, "answer failed for $bin", it) }
            }

            override fun sendCancel() {
                runCatching { link.cancel() }.onFailure { Log.w(TAG, "cancel failed for $bin", it) }
            }

            override fun sendModel(configId: String, value: String, request: Long): Boolean =
                runCatching { link.setModel(configId, value, request) }.getOrDefault(false)

            override fun sendEffort(effort: String?): Boolean =
                runCatching { link.setEffort(effort) }.getOrDefault(false)

            override fun sendSteer(text: String): Boolean =
                runCatching { link.steer(text) }.getOrDefault(false)

            override fun close() {
                closed.set(true)
                val p = processRef.getAndSet(null)
                (link as? RpcLink)?.stopPendingRequests()
                if (p != null) killer.execute { killTree(p) }
            }
        }
    }

    private companion object {
        const val TAG = "agent-conn"
    }
}
