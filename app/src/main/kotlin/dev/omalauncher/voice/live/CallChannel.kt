package dev.omalauncher.voice.live

import dev.omalauncher.voice.AgentSessionHandle
import dev.omalauncher.voice.LinkEvent
import kotlinx.coroutines.CompletableDeferred

internal class CallChannel(private val dispose: () -> Unit) {
    private val ready = CompletableDeferred<Boolean>()
    private var connection: AgentSessionHandle? = null
    private var current: CallWork? = null
    var used = false
        private set
    var closed = false
        private set

    fun connect(handle: AgentSessionHandle?) {
        if (handle == null) return close()
        if (closed) return handle.close()
        connection = handle
        handle.guardVoiceTurn(true)
    }

    private var startupTimedOut = false

    private suspend fun awaitReady() = ready.await() && !closed

    suspend fun awaitStartup(reopen: suspend () -> CallChannel?): CallChannel? {
        if (awaitReady()) return this
        if (!startupTimedOut) return null
        startupTimedOut = false
        val replacement = reopen() ?: return null
        return replacement.takeIf { it.awaitReady() }
    }

    fun assign(work: CallWork) {
        val link = checkNotNull(connection)
        check(!closed && ready.isCompleted && current == null && !work.ended)
        current = work
        used = true
        work.attach(object : AgentSessionHandle by link {
            override fun sendCancel() {
                if (current === work) {
                    current = null
                    link.sendCancel()
                    this@CallChannel.close()
                }
            }

            override fun close() {
                if (current === work) current = null
            }
        })
        work.receive(listOf(LinkEvent.Ready))
    }

    fun receive(events: List<LinkEvent>) {
        if (closed) return
        val work = current
        for (event in events) {
            if (closed) break
            when {
                event == LinkEvent.Ready -> ready.complete(true)
                event is LinkEvent.Failed -> {
                    startupTimedOut = event.timedOut && !ready.isCompleted
                    return close()
                }
                event == LinkEvent.ResumeFailed -> return close()
                work != null && current === work -> {
                    work.receive(listOf(event))
                    if (event is LinkEvent.Done && (event.error != null || event.cancelled)) return close()
                }
                event is LinkEvent.Ask || event is LinkEvent.Question -> return close()
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        ready.complete(false)
        val work = current
        current = null
        dispose()
        connection?.close()
        connection = null
        work?.cancel("agent_failed")
    }
}
