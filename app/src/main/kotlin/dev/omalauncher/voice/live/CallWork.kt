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
import java.security.MessageDigest
import java.util.UUID

internal enum class CallPartKind { Fact, Passage }

internal data class CallPart(
    val taskId: String,
    val version: Int,
    val index: Int,
    val kind: CallPartKind,
    val part: CallText,
    val last: Boolean,
)

internal enum class ReportIssue(val code: String) {
    Missing("missing"),
    Structure("structure"),
    Oversized("oversized"),
    EmptyOrEcho("empty"),
    BareReceipt("receipt"),
    MissingMaterial("material"),
    Privacy("privacy"),
}

internal sealed class CallTextResult {
    data object Accepted : CallTextResult()
    data object Duplicate : CallTextResult()
    data class OutOfOrder(val expected: Int) : CallTextResult()
    data class Rejected(val reason: String) : CallTextResult()
}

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
    private val finished = kotlinx.coroutines.CompletableDeferred<Unit>()
    suspend fun awaitChange() {
        kotlinx.coroutines.withTimeoutOrNull(200) { finished.await() }
    }

    private var sent = false
    private var revision = 0
    private var dispatchedVersion = -1
    private var dispatchedTask = ""
    private var dispatchedReadAloud = false
    private var dispatchedDelivered = false
    private var dispatchedHadAction = false
    private var dispatchedScreenStep: CallOutcome? = null
    private var priorOutput = ""
    private var pendingSteer: String? = null
    private var steeredVersion = -1
    private var next: String? = null
    private var followUp = false
    private var sequence: CallSequence? = null
    private val canWork get() = pending == null || sequence?.writing == true
    var onDecisions: ((List<TaskDecision>) -> Boolean)? = null
    private var inOperation = false
    var operations = 0
        private set
    private var screenStep: CallOutcome? = null
    var transfer: CallTransfer? = null
        private set
    private class AcceptedPart(
        val size: Int,
        val normalizedHash: ByteArray,
        val rawHash: ByteArray?,
        val last: Boolean,
    )
    private val acceptedParts = mutableListOf<AcceptedPart>()
    private var transferVersion = 0
    private var transferConflict = false
    val textKey get() = transfer?.key
    val returnedText get() = transfer?.text
    private val reading get() = transfer?.readAloud == true || returnedText != null
    var onPart: ((CallPart) -> Unit)? = null
    var onReportIssue: ((ReportIssue) -> Unit)? = null

    fun prepareDelivery(readAloud: Boolean) {
        transfer = CallTransfer(readAloud)
        transferVersion = revision
        acceptedParts.clear()
        transferConflict = false
    }

    internal fun deliverySnapshot(key: String): Pair<Int, Boolean>? {
        val target = transfer ?: return null
        if (!sent || !available() || inOperation || !canWork || sequence != null) return null
        if (key != target.key || transferVersion != revision) return null
        return revision to target.readAloud
    }

    internal fun rejectInvalidText(key: String, index: Int, expectedVersion: Int, expectedReadAloud: Boolean) {
        val target = transfer ?: return
        if (!sent || !available() || inOperation || !canWork || sequence != null) return
        if (key != target.key || transferVersion != revision || expectedVersion != revision || expectedReadAloud != target.readAloud) return
        if (index in acceptedParts.indices) transferConflict = true
    }

    internal fun submitText(
        key: String,
        text: CallText,
        index: Int = 0,
        last: Boolean = true,
        raw: String? = null,
        expectedVersion: Int? = null,
        expectedReadAloud: Boolean? = null,
    ): CallTextResult {
        val target = transfer ?: return CallTextResult.Rejected("inactive delivery")
        if (index < 0) return CallTextResult.Rejected("invalid part")
        if (!sent || !available() || inOperation || !canWork || sequence != null) {
            return CallTextResult.Rejected("inactive delivery")
        }
        if (key != target.key || transferVersion != revision) {
            return CallTextResult.Rejected("stale delivery")
        }
        if (expectedVersion != null && expectedVersion != revision) {
            return CallTextResult.Rejected("stale delivery")
        }
        if (expectedReadAloud != null && expectedReadAloud != target.readAloud) {
            return CallTextResult.Rejected("stale delivery")
        }
        if (transferConflict) return CallTextResult.Rejected("delivery conflict")
        val normalized = partText(text) ?: return CallTextResult.Rejected("invalid text")
        val normalizedHash = digest(normalized)
        val rawHash = raw?.let(::digest)
        if (index < acceptedParts.size) {
            val previous = acceptedParts[index]
            val sameBody = previous.size == text.size &&
                MessageDigest.isEqual(previous.normalizedHash, normalizedHash) &&
                (previous.rawHash == null || rawHash == null || MessageDigest.isEqual(previous.rawHash, rawHash))
            if (sameBody && previous.last == last) return CallTextResult.Duplicate
            transferConflict = true
            return CallTextResult.Rejected("delivery conflict")
        }
        if (target.complete) {
            transferConflict = true
            return CallTextResult.Rejected("delivery conflict")
        }
        if (index > acceptedParts.size) return CallTextResult.OutOfOrder(acceptedParts.size)
        if (!target.readAloud && !text.isBriefFinding(task)) {
            return CallTextResult.Rejected("invalid finding")
        }
        if (!beginOperation("call-text")) return CallTextResult.Rejected("operation limit")
        val accepted = try {
            target.append(text, index, last, task) != null
        } finally {
            endOperation()
        }
        if (!accepted) return CallTextResult.Rejected("oversized or invalid text")
        acceptedParts += AcceptedPart(text.size, normalizedHash, rawHash, last)
        val kind = if (target.readAloud) CallPartKind.Passage else CallPartKind.Fact
        onPart?.invoke(CallPart(id, revision, index, kind, text, last))
        return CallTextResult.Accepted
    }

    fun acceptText(key: String, text: CallText, index: Int = 0, last: Boolean = true): Boolean =
        submitText(key, text, index, last) is CallTextResult.Accepted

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
        if (tool != "call-text" && tool != CallInbox.READ_DECK) dispatchedHadAction = true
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

    fun control(op: String, text: String = "", readAloud: Boolean? = null): String {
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
                val wasDispatched = sent
                val hadDelivered = transfer?.complete == true
                val hadScreen = screenStep
                revision++
                val changedDelivery = reading || readAloud == true
                if (transfer != null || readAloud == true) prepareDelivery(readAloud ?: (transfer?.readAloud == true))
                screenStep = null
                task = text
                if (!wasDispatched) {
                    output.clear()
                    priorOutput = ""
                    "updated"
                } else {
                    if (hadDelivered) dispatchedDelivered = true
                    if (hadScreen != null) dispatchedScreenStep = hadScreen
                    if (!changedDelivery && !paused && pendingSteer == null) {
                        val candidate = correction()
                        if (handle?.sendSteer(candidate) == true) {
                            if (output.isNotBlank()) priorOutput = output.toString()
                            output.clear()
                            pendingSteer = candidate
                            steeredVersion = revision
                            "steering"
                        } else {
                            next = text
                            "queued_for_next_step"
                        }
                    } else {
                        pendingSteer = null
                        next = text
                        "queued_for_next_step"
                    }
                }
            }
            else -> "denied"
        }
    }

    private fun correction() = textKey?.let { key ->
        "Revised owner goal: " + JSONObject.quote(task) + "\nFor any early findings use only the replacement call-text key $key."
    } ?: task

    private var ready = false
    private fun dispatch() {
        val session = handle ?: return
        if (ended || paused || sent || !ready) return
        if (!valid()) return cancel()
        sent = true
        dispatchedVersion = revision
        dispatchedTask = task
        dispatchedReadAloud = transfer?.readAloud == true
        dispatchedDelivered = false
        dispatchedHadAction = false
        dispatchedScreenStep = null
        priorOutput = ""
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
            if (reporting && (
                event is LinkEvent.Step ||
                    event is LinkEvent.StepUpdate ||
                    event is LinkEvent.Working ||
                    event is LinkEvent.PlanUpdate ||
                    event is LinkEvent.Ask ||
                    event is LinkEvent.Question
                )
            ) {
                if (event is LinkEvent.Ask) connection.sendAnswer(event.id, false, false, null)
                if (event is LinkEvent.Question) connection.sendQuestionAnswer(event.id, null)
                progress?.invoke(TraceKind.ReportRejected)
                return cancel("report_rejected")
            }
            when (event) {
                is LinkEvent.Step -> {
                    if (sent && event.act.verb !in readOnlyVerbs) dispatchedHadAction = true
                    progress?.invoke(TraceKind.Step)
                    step = event.act.verb.name
                    onStep?.invoke(revision)
                    output.clear()
                    priorOutput = ""
                }
                is LinkEvent.SteerFailed -> if (pendingSteer == event.text || correction() == event.text) {
                    pendingSteer = null
                    next = task
                }
                is LinkEvent.Text -> if (sent) {
                    if (event.newItem) {
                        output.clear()
                        priorOutput = ""
                    }
                    output.append(event.text.take(CallSequence.MAX_OUTPUT + 1 - output.length))
                }
                is LinkEvent.Ask -> {
                    if (!permissions.add(event.id)) continue
                    output.clear()
                    priorOutput = ""
                    val allowed = sent && available() && canWork && event.id.isNotBlank() &&
                        (isolatedTools || event.act.verb in setOf(Act.Verb.Read, Act.Verb.Search, Act.Verb.SearchWeb)) &&
                        !event.key.startsWith("codex:input:") && ++operations <= operationLimit
                    if (allowed && event.act.verb !in readOnlyVerbs) dispatchedHadAction = true
                    connection.sendAnswer(event.id, allowed, false, null)
                    if (!allowed && next == null) return cancel("permission_unavailable")
                }
                is LinkEvent.Question -> {
                    output.clear()
                    priorOutput = ""
                    if (next != null || sequence != null) {
                        connection.sendQuestionAnswer(event.id, null)
                        continue
                    }
                    ask(CallQuestion(event.id, event.question, event.choices))
                }
                is LinkEvent.Done -> {
                    val ok = sent && canWork && event.error == null && !event.cancelled
                    if (ok && next != null) {
                        val blocker = deferredUpdateOutcome(output.toString().ifBlank { priorOutput })
                        if (blocker != null) return finish(blocker)
                        next = null
                        pendingSteer = null
                        sent = false
                        output.clear()
                        priorOutput = ""
                        if (!paused) dispatch()
                    } else {
                        if (!ok) {
                            progress?.invoke(TraceKind.AgentError)
                            return finish(reason = if (event.cancelled) "agent_cancelled" else "agent_failed")
                        }
                        if (pendingSteer != null) {
                            if (steeredVersion == revision) {
                                dispatchedVersion = revision
                                pendingSteer = null
                            } else {
                                pendingSteer = null
                                return finish(reason = "stale_revision")
                            }
                        }
                        if (dispatchedVersion != revision) {
                            return finish(reason = "stale_revision")
                        }
                        if (!reading && !reporting && sequenceReply(output.toString())) continue
                        if (transferConflict) {
                            progress?.invoke(TraceKind.ReportInvalid)
                            return finish(reason = "delivery_conflict")
                        }
                        val readAloud = transfer?.readAloud == true
                        val streamed = returnedText != null
                        val delivered = transfer?.complete == true
                        val parsed = parseReport(
                            raw = output.toString(),
                            task = task,
                            allowContent = readAloud || isolatedTools,
                            delivered = delivered,
                            readAloud = readAloud,
                            forbidQuestion = reporting,
                        )
                        val answer = (parsed as? ReportParse.Valid)?.report
                        if (streamed && !delivered) {
                            if (answer?.status == "question" && answer.text != null) {
                                followUp = true
                                output.clear()
                                ask(CallQuestion(UUID.randomUUID().toString(), answer.text))
                                continue
                            }
                            if (answer?.status == "failed") return finish(CallOutcome(CallState.Failed, answer.text))
                            if (answer?.status == "unconfirmed") {
                                progress?.invoke(TraceKind.AgentUnconfirmed)
                                return finish(CallOutcome(CallState.Unconfirmed, answer.text))
                            }
                            progress?.invoke(TraceKind.ReportInvalid)
                            onReportIssue?.invoke(ReportIssue.MissingMaterial)
                            return finish(reason = "missing_text")
                        }
                        if (answer == null) {
                            val issue = (parsed as ReportParse.Invalid).issue
                            if (reading || screenStep == null) {
                                progress?.invoke(if (issue == ReportIssue.Missing) TraceKind.ReportMissing else TraceKind.ReportInvalid)
                                onReportIssue?.invoke(issue)
                                if (!reporting && isolatedTools && !inOperation && available() && sequence == null && pending == null) {
                                    reporting = true
                                    reportSince = System.nanoTime()
                                    output.clear()
                                    if (connection.requestCallReport()) {
                                        progress?.invoke(TraceKind.ReportRequested)
                                        continue
                                    }
                                    reporting = false
                                    reportSince = 0L
                                }
                                return finish(reason = if (readAloud) "missing_text" else if (issue == ReportIssue.Missing) "missing_report" else "invalid_report")
                            }
                            return finish()
                        }
                        if (answer.status == "unconfirmed") progress?.invoke(TraceKind.AgentUnconfirmed)
                        if (answer.status == "question" && answer.text != null) {
                            followUp = true
                            output.clear()
                            ask(CallQuestion(UUID.randomUUID().toString(), answer.text))
                        } else {
                            finish(when (answer.status) {
                                "content" -> CallOutcome(CallState.Finished, content = returnedText ?: answer.content, readAloud = readAloud)
                                "done" -> if (delivered) CallOutcome(CallState.Finished, content = returnedText, readAloud = readAloud)
                                    else CallOutcome(CallState.Finished, answer.text)
                                "submitted" -> CallOutcome(CallState.Submitted, answer.text)
                                "failed" -> CallOutcome(CallState.Failed, answer.text)
                                "unconfirmed" -> if (reading || screenStep == null) CallOutcome(CallState.Unconfirmed, answer.text) else null
                                else -> null
                            })
                        }
                    }
                }
                is LinkEvent.Failed, LinkEvent.ResumeFailed -> cancel("agent_failed")
                is LinkEvent.Retrying -> {
                    output.clear()
                    priorOutput = ""
                }
                else -> Unit
            }
        }
    }

    private fun deferredUpdateOutcome(raw: String): CallOutcome? {
        if (raw.isBlank()) {
            if (!dispatchedHadAction && dispatchedScreenStep == null) return null
            progress?.invoke(TraceKind.ReportMissing)
            onReportIssue?.invoke(ReportIssue.Missing)
            return CallOutcome(CallState.Unconfirmed, dispatchedScreenStep?.detail, reason = "missing_report")
        }
        val trimmed = raw.trim()
        if (raw.length <= CallSequence.MAX_OUTPUT && trimmed.startsWith("{") && trimmed.endsWith("}")) {
            val data = runCatching { JSONObject(trimmed) }.getOrNull()
            if (data?.optString("status") == "sequence" && CallSequence { true }.load(data)) return null
        }
        val parsed = parseReport(
            raw = raw,
            task = dispatchedTask,
            allowContent = dispatchedReadAloud || isolatedTools,
            delivered = dispatchedDelivered,
            readAloud = false,
        )
        return when (parsed) {
            is ReportParse.Valid -> when (parsed.report.status) {
                "unconfirmed" -> {
                    progress?.invoke(TraceKind.AgentUnconfirmed)
                    CallOutcome(
                        CallState.Unconfirmed,
                        parsed.report.text,
                        reason = if (parsed.report.text == null) "previous_unconfirmed" else null,
                    )
                }
                "submitted" -> {
                    progress?.invoke(TraceKind.AgentUnconfirmed)
                    CallOutcome(CallState.Unconfirmed, parsed.report.text, reason = "previous_submitted")
                }
                else -> null
            }
            is ReportParse.Invalid -> {
                progress?.invoke(TraceKind.ReportInvalid)
                onReportIssue?.invoke(parsed.issue)
                CallOutcome(
                    CallState.Unconfirmed,
                    dispatchedScreenStep?.detail,
                    reason = if (dispatchedReadAloud) "missing_text" else "invalid_report",
                )
            }
        }
    }

    private fun sequenceReply(raw: String): Boolean {
        val batch = sequence
        if (batch?.writing == true) {
            val result = (parseReport(raw, task) as? ReportParse.Valid)?.report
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
            val final = (parseReport(raw, task) as? ReportParse.Valid)?.report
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
        if (ended || reporting || pending !== value) return false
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
        if (transfer?.readAloud == true) return false
        if (ended || paused || question == null || !valid()) return false
        val batch = sequence
        if (pending != null && batch?.hasDecisions != true) return false
        val betweenQuestions = pending != null
        batch?.detach()
        pending = null
        question = null
        observe = null
        onStep = null
        onPart = null
        onReportIssue = null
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
            else -> result ?: screenStep?.takeUnless { reading } ?: CallOutcome(CallState.Unconfirmed, reason = reason)
        }
        if (onFinish?.invoke(outcome) == false && !cancelled) outcome = CallOutcome(CallState.Unconfirmed)
        onFinish = null
        onPart = null
        onReportIssue = null
        onDecisions = null
        sequence = null
        screenStep = null
        transfer = null
        acceptedParts.clear()
        transferConflict = false
        pendingSteer = null
        next = null
        reporting = false
        reportSince = 0L
        dispatchedTask = ""
        dispatchedReadAloud = false
        dispatchedDelivered = false
        dispatchedHadAction = false
        dispatchedScreenStep = null
        priorOutput = ""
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
        finished.complete(Unit)
    }

    companion object {
        private val readOnlyVerbs = setOf(Act.Verb.Read, Act.Verb.Search, Act.Verb.SearchWeb, Act.Verb.Plan)
        private val quotedName = Regex("""«([\p{L}-]{1,28}(?: [\p{L}-]{1,28}){0,2})»""")

        private val acknowledgement = Regex("""(?iu)(?:о[кk]|ok(?:ay)?|done|checked|completed|success|(?:всё |все |успешно )?(?:готово|сделано|проверил[аи]?|проверено|выполнено|завершено)|(?:результат(?: проверки)?|итог) готов|проверка (?:завершена|выполнена))[\s.!…]*""")
        private val privateDetail = Regex("""(?iu)(?:\d[\s()+-]*){7}|https?://|парол|секрет|токен|код подтверждения|api.?key|password|token|secret|sk-""")
        private val receiptOnly = Regex("""(?iu)(?:(?:задача\s+)?выполнена|прочитано|прочитал[аи]?|готово|сделано|документ прочитан|текст прочитан|файл прочитан|done|completed|read)(?:[.!…,\s]+(?:прочитано|прочитал[аи]?|готово|done|read))*[.!…\s]*""")
        private data class Report(val status: String, val text: String?, val content: CallText? = null)
        private sealed class ReportParse {
            data class Valid(val report: Report) : ReportParse()
            data class Invalid(val issue: ReportIssue) : ReportParse()
        }
        private const val MAX_INLINE_CONTENT = 12_000
        private const val MAX_CONTENT_BYTES = 512 * 1024
        private const val stringValue = """"(?:[^"\\\x00-\x1F]++|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+""""
        private val envelope = Regex("""\{\s*"(?:status|summary)"\s*:\s*$stringValue\s*,\s*"(?:status|summary)"\s*:\s*$stringValue\s*\}""")
        private val fencedJson = Regex("""(?is)^```(?:json)?\r?\n(.*?)\r?\n```$""")

        private fun unwrapJson(text: String): String =
            fencedJson.matchEntire(text)?.groupValues?.get(1)?.trim() ?: text

        private fun digest(text: String): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

        private fun partText(text: CallText): String? {
            text.page("", 0, text.size)?.optString("text")?.let { return it }
            if (text.size <= 360) return text.next(0)
            val out = StringBuilder(text.size)
            var pos = 0
            while (pos < text.size) {
                val page = text.page("", pos, text.size - pos)?.optString("text")
                if (page != null) {
                    out.append(page)
                    break
                }
                val chunk = text.next(pos)
                if (chunk.isEmpty()) return null
                out.append(chunk[0])
                pos++
            }
            return out.toString()
        }

        private fun spoken(text: String, task: String) =
            CallSummary.safeSentence(quotedName.replace(text, "$1"), listOf(quotedName.replace(task, "$1")), agentResult = true)

        internal fun parseFinding(raw: String, task: String, status: String = "done"): String? =
            (parseReport(raw, task) as? ReportParse.Valid)?.report?.takeIf { it.status == status }?.text

        internal fun justReceipt(text: String) = acknowledgement.matches(text) || receiptOnly.matches(text)

        private fun parseReport(
            raw: String,
            task: String,
            allowContent: Boolean = false,
            delivered: Boolean = false,
            readAloud: Boolean = false,
            forbidQuestion: Boolean = false,
        ): ReportParse {
            if (raw.isBlank()) return ReportParse.Invalid(ReportIssue.Missing)
            if (raw.length > if (allowContent) CallSequence.MAX_OUTPUT else 2048) {
                return ReportParse.Invalid(ReportIssue.Oversized)
            }
            val json = unwrapJson(raw.trim())
            if (!envelope.matches(json)) return ReportParse.Invalid(ReportIssue.Structure)
            val obj = runCatching { JSONObject(json) }.getOrNull() ?: return ReportParse.Invalid(ReportIssue.Structure)
            val status = obj.opt("status") as? String ?: return ReportParse.Invalid(ReportIssue.Structure)
            if (status !in setOf("done", "submitted", "failed", "unconfirmed", "question") && !(allowContent && status == "content")) {
                return ReportParse.Invalid(ReportIssue.Structure)
            }
            if (forbidQuestion && status == "question") return ReportParse.Invalid(ReportIssue.Structure)
            val summary = (obj.opt("summary") as? String)?.trim().orEmpty()
            if (summary.isEmpty()) return ReportParse.Invalid(ReportIssue.EmptyOrEcho)
            if (summary.trimEnd('.', '!', '?').equals(task.trim().trimEnd('.', '!', '?'), ignoreCase = true)) {
                return ReportParse.Invalid(ReportIssue.EmptyOrEcho)
            }
            if (status == "content") {
                if (summary.length > MAX_INLINE_CONTENT || summary.toByteArray().size > MAX_CONTENT_BYTES) {
                    return ReportParse.Invalid(ReportIssue.Oversized)
                }
                if (!safeReading(summary)) return ReportParse.Invalid(ReportIssue.Privacy)
                if (summary.none(Char::isLetterOrDigit)) return ReportParse.Invalid(ReportIssue.EmptyOrEcho)
                val compact = summary.replace(Regex("""\s+"""), " ").trim()
                if (justReceipt(compact)) return ReportParse.Invalid(ReportIssue.BareReceipt)
                val content = CallText.create(summary) ?: return ReportParse.Invalid(ReportIssue.Structure)
                return ReportParse.Valid(Report(status, null, content))
            }
            if (raw.length > 2048) return ReportParse.Invalid(ReportIssue.Oversized)
            if (readAloud && !delivered && (status == "done" || status == "submitted")) {
                return ReportParse.Invalid(ReportIssue.MissingMaterial)
            }
            if (status == "done" && delivered) return ReportParse.Valid(Report(status, null))
            if (status == "done" && justReceipt(summary)) return ReportParse.Invalid(ReportIssue.BareReceipt)
            if (status == "question") {
                if (summary.length > 640) return ReportParse.Invalid(ReportIssue.Oversized)
                return if (CallSequence.safePhrase(summary, 640)) ReportParse.Valid(Report(status, summary))
                else ReportParse.Invalid(ReportIssue.Privacy)
            }
            val flat = summary.replace("\r\n", " ").replace('\n', ' ')
            val detail = spoken(flat, task)
            if (status == "done" && detail == null) {
                val normalized = quotedName.replace(flat, "$1").trim()
                if (normalized.length > 640) return ReportParse.Invalid(ReportIssue.Oversized)
                val clean = normalized.lowercase().trimEnd('.', '!', '?')
                val original = quotedName.replace(task, "$1").trim().lowercase().trimEnd('.', '!', '?')
                if (clean == original || original.length > 8 && clean.contains(original) || normalized.none(Char::isLetterOrDigit)) {
                    return ReportParse.Invalid(ReportIssue.EmptyOrEcho)
                }
                if (privateDetail.containsMatchIn(summary)) return ReportParse.Valid(Report(status, null))
                return ReportParse.Invalid(ReportIssue.Privacy)
            }
            return ReportParse.Valid(Report(status, detail))
        }
    }
}
