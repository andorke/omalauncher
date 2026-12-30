package dev.omalauncher.voice.live

import dev.omalauncher.assistant.TraceKind

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.assistant.DecisionStage
import dev.omalauncher.assistant.TaskDecision
import dev.omalauncher.voice.Act
import dev.omalauncher.voice.AgentSessionHandle
import dev.omalauncher.voice.LinkEvent
import org.json.JSONObject
import java.util.UUID

internal data class CallQuestion(
    val id: String,
    val text: String,
    val choices: List<String> = emptyList(),
    val guide: String = "",
) {
    val token: String = UUID.randomUUID().toString()
}

internal class CallWork(
    val id: String = UUID.randomUUID().toString(),
    private var task: String,
    private val valid: () -> Boolean,
    private var question: ((CallQuestion) -> Unit)?,
    private var complete: (CallOutcome) -> Unit,
) {
    private var handle: AgentSessionHandle? = null
    private var sent = false
    private var revision = 0
    private var next: String? = null
    private var followUp = false
    private var sequence: CallSequence? = null
    private val canWork get() = pending == null || sequence?.writing == true
    var onDecisions: ((List<TaskDecision>) -> Boolean)? = null
    private var inOperation = false
    var operations = 0
        private set
    private var screenStep: CallOutcome? = null
    var outcome = CallOutcome(CallState.Unconfirmed)
        private set
    var cancelled = false
        private set
    val goal get() = task
    val version get() = revision
    val waiting get() = pending != null
    val processing get() = sequence?.writing == true
    var isolatedTools = false
    var onRevision: ((String) -> Boolean)? = null
    var queued by mutableStateOf(false)
    var paused = false
        private set
    var progress: ((TraceKind) -> Unit)? = null
    private var observed = false
    private var reporting = false
    private var reportSince = 0L
    var onFinish: ((CallOutcome) -> Boolean)? = null
    var onStop: (() -> Unit)? = null
    var onPause: ((Boolean) -> Unit)? = null
    var onStep: ((Int) -> Unit)? = null
    var observe: (suspend () -> CallScreen?)? = null
    var step by mutableStateOf("starting")
        private set

    private val operationLimit get() = if (sequence == null) 100 else CallSequence.MAX_OPERATIONS

    fun available() = !ended && !paused && !reporting && next == null && valid()

    fun expireReport(now: Long = System.nanoTime()) {
        if (reporting && !ended && now - reportSince >= 15_000_000_000L) {
            progress?.invoke(TraceKind.ReportTimeout)
            cancel("report_timeout")
        }
    }

    fun beginOperation(tool: String): Boolean {
        if (!sent || !available() || inOperation || !canWork || ++operations > operationLimit) return false
        step = if (tool.startsWith("device_")) "device" else "phone"
        inOperation = true
        progress?.invoke(if (tool == "device_start") TraceKind.ScreenBegin else if (tool.startsWith("device_")) TraceKind.ScreenAction else TraceKind.Step)
        return true
    }

    fun endOperation() { inOperation = false }

    fun screenFinished(session: String, startedAtRevision: Int, result: JSONObject) {
        if (!available() || !inOperation || startedAtRevision != revision || result.opt("session_id") != session ||
            result.opt("status") != "ok" || result.opt("final_status") != "done") return
        val text = (result.opt("summary") as? String)?.takeIf { it.isNotBlank() } ?: return
        screenStep = CallOutcome(CallState.Partial, spoken(text, task))
    }

    fun control(op: String, text: String = ""): String {
        if (ended || (op != "cancel" && !valid())) return "inactive"
        if (op == "status") return JSONObject().put("status", when {
            paused -> "paused"
            pending != null -> "needs_input"
            queued -> "queued"
            !sent -> "starting"
            else -> "running"
        }).put("step", step).put("revision", revision).put("update_queued", next != null)
            .put("progress", sequence?.progress()).toString()
        if (op == "cancel") {
            cancelled = true
            val unknown = inOperation || processing
            cancel()
            return if (unknown) "stopped_outcome_unknown" else "cancelled"
        }
        if (reporting || inOperation || pending != null || sequence != null) return "busy"
        return when (op) {
            "pause" -> {
                paused = true
                onPause?.invoke(true)
                "paused_at_tool_boundary"
            }
            "resume" -> {
                paused = false
                onPause?.invoke(false)
                if (!sent && handle != null && ready) dispatch()
                "resumed"
            }
            "update" -> {
                if (text.isBlank() || next != null) return "busy"
                if (onRevision?.invoke(text) == false) return "inactive"
                revision++
                screenStep = null
                output.clear()
                task = text
                if (!sent) "updated" else if (!paused && handle?.sendSteer(text) == true) "steering" else {
                    next = text
                    "queued_for_next_step"
                }
            }
            else -> "denied"
        }
    }

    private var ready = false
    private fun dispatch() {
        val session = handle ?: return
        if (ended || paused || sent || !ready) return
        if (!valid()) return cancel()
        sent = true
        step = "running"
        output.clear()
        session.sendPrompt(task)
        progress?.invoke(TraceKind.Sent)
    }
    private val output = StringBuilder()
    private val seen = mutableSetOf<String>()
    private val permissions = mutableSetOf<String>()
    private var pending: CallQuestion? = null
    var ended = false
        private set

    fun attach(value: AgentSessionHandle?) {
        if (ended) {
            value?.close()
            return
        }
        if (value == null) return cancel("agent_unavailable")
        handle = value
        value.guardVoiceTurn(true)
        if (ready) dispatch()
    }

    fun receive(events: List<LinkEvent>) {
        for (event in events) {
            if (ended) return
            if (!valid()) return cancel()
            if (event == LinkEvent.Ready) {
                ready = true
                dispatch()
                continue
            }
            val connection = handle ?: return finish()
            if (sent && !observed && event !is LinkEvent.Failed) {
                observed = true
                progress?.invoke(TraceKind.FirstEvent)
            }
            if (reporting && (event is LinkEvent.Step || event is LinkEvent.Ask || event is LinkEvent.Question)) {
                if (event is LinkEvent.Ask) connection.sendAnswer(event.id, false, false, null)
                if (event is LinkEvent.Question) connection.sendQuestionAnswer(event.id, null)
                progress?.invoke(TraceKind.ReportRejected)
                return cancel("report_rejected")
            }
            when (event) {
                is LinkEvent.Step -> {
                    progress?.invoke(TraceKind.Step)
                    step = event.act.verb.name
                    onStep?.invoke(revision)
                    output.clear()
                }
                is LinkEvent.SteerFailed -> if (task == event.text) next = task
                is LinkEvent.Text -> if (sent) {
                    if (event.newItem) output.clear()
                    output.append(event.text.take(CallSequence.MAX_OUTPUT + 1 - output.length))
                }
                is LinkEvent.Ask -> {
                    if (!permissions.add(event.id)) continue
                    output.clear()
                    val allowed = sent && available() && canWork && event.id.isNotBlank() &&
                        (isolatedTools || event.act.verb in setOf(Act.Verb.Read, Act.Verb.Search, Act.Verb.SearchWeb)) &&
                        !event.key.startsWith("codex:input:") && ++operations <= operationLimit
                    connection.sendAnswer(event.id, allowed, false, null)
                    if (!allowed && next == null) return cancel("permission_unavailable")
                }
                is LinkEvent.Question -> {
                    output.clear()
                    if (next != null || sequence != null) {
                        connection.sendQuestionAnswer(event.id, null)
                        continue
                    }
                    ask(CallQuestion(event.id, event.question, event.choices))
                }
                is LinkEvent.Done -> {
                    val ok = sent && canWork && event.error == null && !event.cancelled
                    if (ok && !reporting && next == null && sequenceReply(output.toString())) continue
                    if (ok && next != null) {
                        next = null
                        sent = false
                        if (!paused) dispatch()
                    } else {
                        val answer = if (ok) parseReport(output.toString(), task) else null
                        if (!ok) {
                            progress?.invoke(TraceKind.AgentError)
                            return finish(reason = if (event.cancelled) "agent_cancelled" else "agent_failed")
                        }
                        if (answer == null && screenStep == null) {
                            val empty = output.isBlank()
                            progress?.invoke(if (empty) TraceKind.ReportMissing else TraceKind.ReportInvalid)
                            if (!reporting && isolatedTools && !inOperation && available() && sequence == null) {
                                reporting = true
                                reportSince = System.nanoTime()
                                output.clear()
                                if (connection.requestCallReport()) {
                                    progress?.invoke(TraceKind.ReportRequested)
                                    continue
                                }
                            }
                            return finish(reason = if (empty) "missing_report" else "invalid_report")
                        }
                        if (answer?.status == "unconfirmed") progress?.invoke(TraceKind.AgentUnconfirmed)
                        if (answer?.status == "question" && reporting) return finish(reason = "invalid_report")
                        if (answer?.status == "question" && answer.text != null) {
                            followUp = true
                            output.clear()
                            ask(CallQuestion(UUID.randomUUID().toString(), answer.text))
                        } else {
                            finish(when (answer?.status) {
                                "done" -> CallOutcome(CallState.Finished, answer.text)
                                "submitted" -> CallOutcome(CallState.Submitted, answer.text)
                                "failed" -> CallOutcome(CallState.Failed, answer.text)
                                "unconfirmed" -> if (screenStep == null) CallOutcome(CallState.Unconfirmed, answer.text) else null
                                else -> null
                            })
                        }
                    }
                }
                is LinkEvent.Failed, LinkEvent.ResumeFailed -> cancel("agent_failed")
                is LinkEvent.Retrying -> output.clear()
                else -> Unit
            }
        }
    }

    private fun sequenceReply(raw: String): Boolean {
        val batch = sequence
        if (batch?.writing == true) {
            val result = parseReport(raw, task)
            val stage = when {
                result?.status == "done" && result.text != null -> DecisionStage.Verified
                result?.status == "failed" -> DecisionStage.Failed
                else -> DecisionStage.Unconfirmed
            }
            if (!batch.settle(stage, result?.text?.takeUnless { result.status == "question" })) {
                finish(reason = "decision_not_saved")
            } else advance(batch)
            return true
        }
        if (batch?.expectsSummary == true) {
            val final = parseReport(raw, task)
            if (!batch.incomplete && final?.status in setOf("done", "failed", "unconfirmed", "submitted")) return false
            finish(batch.recordedResult().copy(state = CallState.Partial))
            return true
        }
        if (batch != null && !batch.expectsPage) return false
        val data = if (raw.length <= CallSequence.MAX_OUTPUT && raw.trim().let { it.startsWith("{") && it.endsWith("}") })
            runCatching { JSONObject(raw) }.getOrNull() else null
        if (data?.optString("status") != "sequence") {
            if (batch == null) return false
            finish(batch.recordedResult())
            return true
        }
        val prepared = batch ?: CallSequence { values -> onDecisions?.invoke(values) ?: !isolatedTools }
        if (!prepared.load(data)) {
            if (prepared.hasDecisions) finish(prepared.recordedResult())
            else finish(reason = "invalid_sequence")
        } else {
            output.clear()
            sequence = prepared
            ask(requireNotNull(prepared.question))
        }
        return true
    }

    private fun advance(batch: CallSequence) {
        if (ended || !valid()) return cancel()
        batch.detachedResult()?.let { return finish(it) }
        output.clear()
        batch.step()?.let {
            step = "running"
            handle?.sendCallStep(it)
        }
    }

    private fun ask(value: CallQuestion) {
        if (!seen.add(value.id)) return
        if (!sent || paused || question == null || pending != null || value.id.isBlank() || value.text.isBlank() ||
            value.text.length > 640 || value.choices.size > 8 || value.choices.any { it.isBlank() || it.length > 120 } ||
            (value.choices + value.text).any { part -> safeData(part, 640) != part || part.any { it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' } }
        ) {
            decline(value)
            cancel()
            return
        }
        pending = value
        progress?.invoke(TraceKind.Asked)
        question?.invoke(value)
    }

    fun answer(value: CallQuestion, answer: String?): Boolean {
        if (ended || pending !== value) return false
        if (answer.isNullOrBlank() || !valid() || (value.choices.isNotEmpty() && answer !in value.choices)) {
            cancel("declined")
            return false
        }
        progress?.invoke(TraceKind.Answered)
        val batch = sequence
        if (batch != null) {
            val readyToSend = !batch.writing
            if (!batch.accept(value, answer)) return false
            progress?.invoke(TraceKind.Applied)
            pending = null
            if (readyToSend) advance(batch)
            if (!ended) batch.question?.let(::ask)
        } else {
            pending = null
            if (followUp) {
                followUp = false
                step = "running"
                handle?.sendCallReply(answer.take(240))
            } else handle?.sendQuestionAnswer(value.id, answer.take(240))
        }
        return true
    }

    private fun decline(value: CallQuestion) {
        if (!followUp && sequence == null) handle?.sendQuestionAnswer(value.id, null)
    }

    fun amend(token: String, answer: String): String {
        if (!available()) return "inactive"
        return sequence?.amend(token, answer) ?: "answer_not_matched"
    }

    fun expireQuestion() {
        if (pending == null) return
        progress?.invoke(TraceKind.Expired)
        val batch = sequence
        if (batch == null || !batch.hasDecisions) return cancel("answer_timeout")
        pending = null
        batch.detach()
        batch.detachedResult()?.let { finish(it) }
    }

    fun detach(sink: (CallOutcome) -> Unit): Boolean {
        if (ended || paused || question == null || !valid()) return false
        val batch = sequence
        if (pending != null && batch?.hasDecisions != true) return false
        val betweenQuestions = pending != null
        batch?.detach()
        pending = null
        question = null
        observe = null
        onStep = null
        complete = sink
        if (betweenQuestions) batch?.detachedResult()?.let { finish(it) }
        return true
    }

    fun cancel(reason: String? = null) {
        if (ended) return
        when (reason) {
            "agent_failed" -> progress?.invoke(TraceKind.AgentDisconnected)
            "agent_unavailable" -> progress?.invoke(TraceKind.AgentUnavailable)
            "task_timeout" -> progress?.invoke(TraceKind.AgentTimeout)
        }
        pending?.let(::decline)
        handle?.sendCancel()
        finish(reason = reason)
    }

    private fun finish(result: CallOutcome? = null, reason: String? = null) {
        if (ended) return
        ended = true
        onPause = null
        onRevision = null
        outcome = when {
            cancelled -> CallOutcome(CallState.Cancelled)
            !valid() -> CallOutcome(CallState.Unconfirmed)
            else -> result ?: screenStep ?: CallOutcome(CallState.Unconfirmed, reason = reason)
        }
        if (onFinish?.invoke(outcome) == false && !cancelled) outcome = CallOutcome(CallState.Unconfirmed)
        onFinish = null
        onDecisions = null
        sequence = null
        screenStep = null
        pending = null
        question = null
        task = ""
        output.clear()
        handle?.close()
        handle = null
        val stop = onStop
        onStop = null
        if (cancelled) stop?.invoke()
        complete(outcome)
    }

    companion object {
        private val quotedName = Regex("""«([\p{L}-]{1,28}(?: [\p{L}-]{1,28}){0,2})»""")

        private val acknowledgement = Regex("""(?iu)(?:о[кk]|ok(?:ay)?|done|checked|completed|success|(?:всё |все |успешно )?(?:готово|сделано|проверил[аи]?|проверено|выполнено|завершено)|(?:результат(?: проверки)?|итог) готов|проверка (?:завершена|выполнена))[\s.!…]*""")
        private val privateDetail = Regex("""(?iu)(?:\d[\s()+-]*){7}|https?://|парол|секрет|токен|код подтверждения|api.?key|password|token|secret|sk-""")
        private data class Report(val status: String, val text: String?)
        private const val stringValue = """"(?:[^"\\\x00-\x1F]++|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+""""
        private val envelope = Regex("""\{\s*"(?:status|summary)"\s*:\s*$stringValue\s*,\s*"(?:status|summary)"\s*:\s*$stringValue\s*\}""")

        private fun spoken(text: String, task: String) =
            CallSummary.safeSentence(quotedName.replace(text, "$1"), listOf(quotedName.replace(task, "$1")), agentResult = true)

        internal fun parseFinding(raw: String, task: String, status: String = "done"): String? =
            parseReport(raw, task)?.takeIf { it.status == status }?.text

        private fun parseReport(raw: String, task: String): Report? {
            if (raw.length > 2048) return null
            val text = raw.trim()
            val json = if (text.startsWith("```json\n") && text.endsWith("\n```")) text.removePrefix("```json\n").removeSuffix("\n```") else text
            if (!envelope.matches(json)) return null
            val obj = runCatching { JSONObject(json) }.getOrNull() ?: return null
            val status = obj.opt("status") as? String ?: return null
            if (status !in setOf("done", "submitted", "failed", "unconfirmed", "question")) return null
            val summary = (obj.opt("summary") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (summary.trimEnd('.', '!', '?').equals(task.trim().trimEnd('.', '!', '?'), ignoreCase = true)) return null
            if (status == "done" && acknowledgement.matches(summary)) return null
            if (status == "question") return if (CallSequence.safePhrase(summary, 640)) Report(status, summary) else null
            val detail = spoken(summary.replace("\r\n", " ").replace('\n', ' '), task)
            if (status == "done" && detail == null && !privateDetail.containsMatchIn(summary)) return null
            return Report(status, detail)
        }
    }
}
