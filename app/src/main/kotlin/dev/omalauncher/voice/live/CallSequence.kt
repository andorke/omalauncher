package dev.omalauncher.voice.live

import dev.omalauncher.assistant.DecisionStage
import dev.omalauncher.assistant.TaskDecision
import org.json.JSONObject
import java.util.UUID

internal class CallSequence(private val checkpoint: (List<TaskDecision>) -> Boolean) {
    private data class Item(val key: String, val question: CallQuestion)
    private var items = ArrayDeque<Item>()
    private var decisions = emptyList<TaskDecision>()
    private val answered = mutableMapOf<String, String>()
    private var more = false
    private var nextPage = false
    private var finalizing = false
    private var detached = false
    private val current get() = decisions.firstOrNull { it.stage == DecisionStage.Checking }
    val writing get() = current != null
    val hasBacklog get() = writing || decisions.any { it.stage == DecisionStage.Queued }
    val hasDecisions get() = decisions.isNotEmpty()
    val expectsPage get() = nextPage || decisions.isEmpty()
    val expectsSummary get() = finalizing
    val question get() = items.firstOrNull()?.question
    val incomplete get() = more || items.isNotEmpty() || decisions.any { it.stage != DecisionStage.Verified }

    fun load(data: JSONObject): Boolean {
        if (!expectsPage || detached || data.length() !in 3..4 || data.optString("status") != "sequence" ||
            data.keys().asSequence().any { it !in setOf("status", "items", "more", "guide") }) return false
        val rows = data.optJSONArray("items") ?: return false
        if (rows.length() !in 1..12 || decisions.size + rows.length() > MAX_ITEMS) return false
        val hasMore = data.opt("more") as? Boolean ?: return false
        val guide = if (data.has("guide")) data.opt("guide") as? String ?: return false else ""
        if (guide.isNotEmpty() && !safePhrase(guide, 600)) return false
        val used = decisions.mapTo(hashSetOf()) { it.key }
        val page = ArrayDeque<Item>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: return false
            val key = row.opt("key") as? String ?: return false
            val text = row.opt("question") as? String ?: return false
            if (row.length() != 2 || !localKey.matches(key) || !used.add(key) || !safePhrase(text, 640)) return false
            page.addLast(Item(key, CallQuestion(UUID.randomUUID().toString(), text, guide = guide)))
        }
        items = page
        more = hasMore
        nextPage = false
        return true
    }

    private fun save(values: List<TaskDecision>): Boolean {
        if (!runCatching { checkpoint(values) }.getOrDefault(false)) return false
        decisions = values
        return true
    }

    fun accept(subject: CallQuestion, answer: String): Boolean {
        val first = items.firstOrNull() ?: return false
        if (detached || subject !== first.question || !safePhrase(answer, 240)) return false
        val stage = if (writing) DecisionStage.Queued else DecisionStage.Checking
        if (!save(decisions + TaskDecision(first.key, subject.text, answer, stage))) return false
        answered[subject.token] = first.key
        items.removeFirst()
        return true
    }

    fun amend(token: String, answer: String): String {
        if (detached || !safePhrase(answer, 240)) return "answer_not_matched"
        val key = answered[token] ?: return "answer_not_matched"
        val item = decisions.singleOrNull { it.key == key } ?: return "answer_not_matched"
        if (item.stage != DecisionStage.Queued) return "already_started"
        val saved = save(decisions.map { if (it === item) it.copy(choice = answer) else it })
        return if (saved) "amended" else "decision_not_saved"
    }

    fun settle(stage: DecisionStage, detail: String?): Boolean {
        val item = current ?: return false
        val next = decisions.firstOrNull { it.stage == DecisionStage.Queued }
        return save(decisions.map {
            when {
                it === item -> it.copy(stage = stage, evidence = detail)
                it === next -> it.copy(stage = DecisionStage.Checking)
                else -> it
            }
        })
    }

    fun detach() { detached = true }

    fun step(): String? {
        val item = current
        val request = JSONObject()
        when {
            item != null -> request.put("step", "apply").put("key", item.key)
                .put("subject", item.subject).put("choice", item.choice)
            detached || items.isNotEmpty() || nextPage || finalizing -> return null
            more -> {
                nextPage = true
                request.put("step", "next")
            }
            else -> {
                finalizing = true
                request.put("step", "finish")
            }
        }
        return request.toString()
    }

    fun detachedResult(): CallOutcome? {
        if (!detached || hasBacklog || decisions.isEmpty()) return null
        return recordedResult()
    }

    fun recordedResult(): CallOutcome {
        val results = decisions.filter { it.stage == DecisionStage.Verified || it.stage == DecisionStage.Failed }
            .mapNotNull { it.evidence }
        val stage = if (incomplete) CallState.Partial else CallState.Finished
        return CallOutcome(stage, CallSummary.combine(results).ifBlank { null })
    }

    fun progress() = JSONObject().put("accepted", decisions.size)
        .put("verified", decisions.count { it.stage == DecisionStage.Verified })
        .put("in_progress", decisions.count { it.stage == DecisionStage.Checking })
        .put("queued", decisions.count { it.stage == DecisionStage.Queued })
        .put("unresolved", decisions.count { it.stage == DecisionStage.Unconfirmed || it.stage == DecisionStage.Failed })

    companion object {
        const val MAX_OUTPUT = 16384
        const val MAX_OPERATIONS = 512
        private const val MAX_ITEMS = 256
        private val localKey = Regex("[A-Za-z0-9_-]{1,24}")
        private val privateText = Regex("""(?iu)https?://|www\.|(?:\d[ ()+.-]*){7}|\S+@\S+|sk-|[\p{C}]|(?:pin|otp|пин|код из смс)\b""")
        fun safePhrase(text: String, limit: Int) = text.isNotBlank() && text.length <= limit &&
            !privateText.containsMatchIn(text) && safeData(text, limit) == text
    }
}
