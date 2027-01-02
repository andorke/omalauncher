package dev.omalauncher.voice

import dev.omalauncher.assistant.TaskBasis
import dev.omalauncher.assistant.TaskBlockReason
import org.json.JSONObject

internal class TurnEvidence {
    private val pending = mutableSetOf<String>()
    private var incompletePlan = false
    private var failed = false
    private var observed = false
    private val observations = ArrayDeque<String>()

    fun event(event: LinkEvent) {
        when (event) {
            is LinkEvent.Step -> if (event.act.verb != Act.Verb.Plan && !event.callId.isNullOrBlank()) {
                pending += event.callId
            }
            is LinkEvent.StepUpdate -> {
                val id = event.callId ?: return
                if ((event.done || event.error != null) && pending.remove(id)) {
                    observe(event.error == null, event.output, event.images.isNotEmpty())
                }
            }
            is LinkEvent.PlanUpdate -> incompletePlan = event.steps.any { it.status != PlanStepStatus.Completed }
            else -> Unit
        }
    }

    fun observe(success: Boolean, output: String?, image: Boolean = false) {
        if (!success) {
            failed = true
            observed = false
            observations.clear()
        } else if (image || !output.isNullOrBlank()) {
            failed = false
            observed = true
            if (output != null) {
                if (observations.size == 6) observations.removeFirst()
                observations.addLast(output.take(8192))
            }
        }
    }

    val incomplete get() = failed || incompletePlan || pending.isNotEmpty()

    fun confirms(facts: List<String>, snapshot: String): Boolean =
        !incomplete && facts.isNotEmpty() && facts.all { fact ->
            fact.isNotBlank() && (fact in snapshot || observations.any { fact in it })
        }

    fun basis(text: Boolean = false, quote: String? = null): TaskBasis? = when {
        incomplete -> null
        quote != null && (quote.isBlank() || observations.none { quote in it }) -> null
        observed -> TaskBasis.ToolResult
        text -> TaskBasis.DeliveredText
        else -> null
    }

    fun reset() {
        pending.clear()
        incompletePlan = false
        observed = false
        failed = false
        observations.clear()
    }
}

internal data class ScheduledReport(
    val summary: String? = null,
    val basis: TaskBasis? = null,
    val failure: TaskBlockReason? = null,
    val operations: Int = 0,
    val cancelled: Boolean = false,
)

class ScheduledTurn internal constructor(
    val id: String,
    private val goal: String,
    private val current: () -> Boolean,
    private val finish: (ScheduledReport) -> Unit,
) {
    private val evidence = TurnEvidence()
    private val text = StringBuilder()
    private var overflow = false
    private var operations = 0
    private var closed = false

    internal fun event(event: LinkEvent) {
        if (closed) return
        evidence.event(event)
        when (event) {
            is LinkEvent.Step, LinkEvent.Working, is LinkEvent.Retrying -> {
                if (event is LinkEvent.Step) operations++
                text.clear()
                overflow = false
            }
            is LinkEvent.Text -> {
                if (event.newItem) {
                    text.clear()
                    overflow = false
                }
                if (text.length + event.text.length > 16384) overflow = true
                if (!overflow) text.append(event.text)
            }
            else -> Unit
        }
    }

    internal fun end(
        done: LinkEvent.Done? = null,
        notSent: TaskBlockReason? = null,
        cancelled: Boolean = false,
    ): String? {
        if (closed) return null
        closed = true
        if (!current()) return null
        val report = when {
            notSent != null -> ScheduledReport(failure = notSent)
            cancelled || done?.cancelled == true -> ScheduledReport(cancelled = true)
            done == null || done.error != null || overflow -> ScheduledReport()
            else -> parse()
        }
        finish(report.copy(operations = operations))
        return report.summary
    }

    private fun parse(): ScheduledReport {
        val raw = text.toString().trim()
        val data = runCatching { JSONObject(raw) }.getOrNull()
        val summary = (if (data == null) raw.takeUnless { it.startsWith("{") } else data.opt("summary") as? String)
            ?.trim()?.takeIf { it.isNotBlank() && it.length <= 12000 && it != goal } ?: return ScheduledReport()
        val proof = when (data?.optString("status")) {
            "done" -> evidence.basis(quote = (data.opt("quote") as? String)?.trim().orEmpty())
            "content" -> if (operations == 0) evidence.basis(text = true) else null
            else -> null
        }
        return ScheduledReport(summary, proof)
    }

    companion object {
        const val CONTRACT = "Return only JSON with status and a concise user-facing summary in the user's language. " +
            "For a verified external result use status done and include quote, a short exact non-secret excerpt " +
            "from the successful tool result in this turn that proves the requested outcome. " +
            "Use content only for original self-contained text you wrote without tools, and include it in full. " +
            "For an application awaiting approval, pending steps or an unknown outcome use partial. Never repeat an action to check it."
    }
}
