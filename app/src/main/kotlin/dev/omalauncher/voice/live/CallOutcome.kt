package dev.omalauncher.voice.live

import android.content.Context
import dev.omalauncher.R
import org.json.JSONObject

internal enum class CallState(val wire: String) {
    Finished("finished"), Submitted("submitted"), Partial("partial"), Unconfirmed("unconfirmed"),
    Failed("failed"), Cancelled("cancelled"),
}

internal data class CallOutcome(
    val state: CallState,
    val detail: String? = null,
    val reason: String? = null,
    val content: CallText? = null,
    val readAloud: Boolean = content != null,
) {
    val finding get() = detail.takeIf { state == CallState.Finished || state == CallState.Submitted }

    fun message(id: String): JSONObject = JSONObject().put("task_id", id).put("status", state.wire).apply {
        when (state) {
            CallState.Finished, CallState.Submitted -> if (content != null) put("status", "text_ready")
                else if (finding != null) put("finding", finding)
                else put("details_withheld", true)
            CallState.Partial -> {
                put("partial", true)
                if (detail != null) put("step", detail)
                if (reason != null) put("reason", reason)
            }
            CallState.Failed -> put("blocker", detail ?: reason)
            CallState.Unconfirmed -> put("reason", detail ?: reason)
            CallState.Cancelled -> Unit
        }
    }

    fun receipt(context: Context): String = when (state) {
        CallState.Finished -> if (content != null) context.getString(R.string.petr_call_text_received)
            else detail ?: context.getString(R.string.petr_call_ready)
        CallState.Submitted -> detail ?: context.getString(R.string.petr_call_submitted)
        CallState.Failed -> detail ?: context.getString(R.string.petr_call_failed)
        CallState.Partial -> CallSummary.combine(listOf(detail.orEmpty(), context.getString(R.string.petr_call_partial)))
        CallState.Unconfirmed -> if (reason == "missing_text") context.getString(R.string.petr_call_text_missing)
            else detail ?: context.getString(R.string.petr_call_unknown)
        CallState.Cancelled -> context.getString(R.string.petr_task_stopped)
    }
}
