package dev.omalauncher.voice

import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.killTree
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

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
        var process: Process? = null
        fun deliver(events: List<LinkEvent>) {
            if (events.isEmpty()) return
            if (dispatchOnMain) main.post { onEvents(events) } else onEvents(events)
        }
        fun connectionFailed(
            failed: Process,
            reason: String,
        ) {
            val notify = {
                if (process === failed) onEvents(listOf(LinkEvent.Failed(reason)))
            }
            if (dispatchOnMain) main.post(notify) else notify()
        }

        val link =
            voiceLink(
                bin,
                { line ->
                    process?.let { p ->
                        writer.execute {
                            runCatching {
                                p.outputStream.write((line + "\n").toByteArray())
                                p.outputStream.flush()
                            }.onFailure {
                                Log.w(TAG, "write failed for $bin", it)
                                connectionFailed(p, it.message ?: "agent input closed")
                            }
                        }
                    }
                },
                prompt,
                deviceControl = deviceControlAvailable,
            ) ?: return null
        val command = commandOverride ?: link.command(resume, effort)
        val started =
            runCatching { proot.process(command).redirectErrorStream(false).start() }
                .onFailure { Log.w(TAG, "start failed for $bin", it) }
                .getOrNull() ?: return null
        process = started
        (link as? CodexLink)?.watchRequests(main) { method ->
            connectionFailed(started, "$method timed out")
        }
        val opening = runCatching { link.open(resume) }.getOrDefault(emptyList())
        if (resume != null && promptChanged) {
            runCatching { link.markPromptUpdated() }
        }
        effort?.let { runCatching { link.setEffort(it) } }
        deliver(opening)
        Thread({
            val read =
                runCatching {
                    started.inputStream.bufferedReader().forEachLine { line ->
                        val handleLine = {
                            if (process === started) {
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

        return object : AgentSessionHandle {
            override fun sendPrompt(text: String) {
                runCatching { link.prompt(text) }.onFailure { Log.w(TAG, "prompt failed for $bin", it) }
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

            override fun sendEffort(effort: String?): Boolean =
                runCatching { link.setEffort(effort) }.getOrDefault(false)

            override fun sendSteer(text: String): Boolean =
                runCatching { link.steer(text) }.getOrDefault(false)

            override fun close() {
                val p = process
                process = null
                (link as? RpcLink)?.stopPendingRequests()
                if (p != null) killer.execute { killTree(p) }
            }
        }
    }

    private companion object {
        const val TAG = "agent-conn"
    }
}
