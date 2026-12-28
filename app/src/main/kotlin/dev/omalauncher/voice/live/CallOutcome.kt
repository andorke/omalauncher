package dev.omalauncher.voice.live

import android.content.Context
import dev.omalauncher.R
import org.json.JSONObject

internal enum class CallState(val wire: String) {
    Finished("finished"), Submitted("submitted"), Partial("partial"), Unconfirmed("unconfirmed"),
    Failed("failed"), Cancelled("cancelled"),
}

internal data class CallOutcome(val state: CallState, val detail: String? = null, val reason: String? = null) {
    val finding get() = detail.takeIf { state == CallState.Finished || state == CallState.Submitted }

    fun message(id: String): JSONObject = JSONObject().put("task_id", id).put("status", state.wire).apply {
        when (state) {
            CallState.Finished, CallState.Submitted -> if (finding != null) put("finding", finding)
                else put("details_withheld", true)
            CallState.Partial -> put("step", detail)
            CallState.Failed -> put("blocker", detail)
            CallState.Unconfirmed -> put("reason", detail ?: reason)
            CallState.Cancelled -> Unit
        }
    }

    fun receipt(context: Context): String = when (state) {
        CallState.Finished -> detail ?: context.getString(R.string.petr_call_ready)
        CallState.Submitted -> detail ?: context.getString(R.string.petr_call_submitted)
        CallState.Failed -> detail ?: context.getString(R.string.petr_call_failed)
        CallState.Partial -> CallSummary.combine(listOf(detail.orEmpty(), context.getString(R.string.petr_call_partial)))
        CallState.Unconfirmed -> detail ?: context.getString(R.string.petr_call_unknown)
        CallState.Cancelled -> context.getString(R.string.petr_task_stopped)
    }
}
