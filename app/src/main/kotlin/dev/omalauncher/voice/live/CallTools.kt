package dev.omalauncher.voice.live

import dev.omalauncher.assistant.TraceKind

import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.linux.PhoneMcpHandler
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.system.devicecontrol.taskDeviceClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal fun callDeviceResult(requestId: Any?, reply: String): JSONObject? = runCatching {
    if (requestId !is Number && requestId !is String || !reply.startsWith("ok\n")) return null
    val response = JSONObject(reply.substringAfter('\n'))
    if (response.opt("id") != requestId || response.has("error")) return null
    val result = response.getJSONObject("result")
    if (result.opt("isError") != false) return null
    val item = result.getJSONArray("content").getJSONObject(0)
    if (item.opt("type") != "text") return null
    JSONObject(item.getString("text"))
}.getOrNull()

internal class CallTools(
    private val work: CallWork,
    private val device: DeviceControlHost?,
    private val phone: suspend (List<String>) -> PhoneBridge.Answer,
    private val command: (suspend (List<String>) -> PhoneBridge.Answer)? = null,
    private val deck: (suspend (CallAction) -> String)? = null,
) {
    private val client = taskDeviceClient(work.id)
    private val gate = Mutex()
    private var screen: String? = null
    private var screenVersion = 0
    private var stopped = false

    suspend fun handle(args: List<String>): PhoneBridge.Answer = gate.withLock {
        val server = args.firstOrNull()
        if (server == "call-text") {
            if (stopped || args.size !in setOf(3, 5)) {
                return@withLock PhoneBridge.Answer.Denied("inactive delivery")
            }
            val key = args[1]
            val snapshot = work.deliverySnapshot(key)
                ?: return@withLock PhoneBridge.Answer.Denied("inactive delivery")
            val (version, readAloud) = snapshot
            val index = if (args.size == 3) 0 else args[2].toIntOrNull()?.takeIf { it >= 0 }
                ?: return@withLock PhoneBridge.Answer.Denied("invalid part")
            if (args.size == 5 && args[3] !in setOf("more", "end")) {
                return@withLock PhoneBridge.Answer.Denied("invalid marker")
            }
            val last = args.size == 3 || args[3] == "end"
            val body = args.last()
            val text = if (body.length <= 360) CallText.create(body)
                else withContext(Dispatchers.Default) { CallText.create(body) }
            if (stopped) return@withLock PhoneBridge.Answer.Denied("inactive delivery")
            if (text == null) {
                work.rejectInvalidText(key, index, version, readAloud)
                return@withLock PhoneBridge.Answer.Denied("missing, unsafe, oversized or stale text")
            }
            return@withLock when (val result = work.submitText(key, text, index, last, raw = body, expectedVersion = version, expectedReadAloud = readAloud)) {
                CallTextResult.Accepted, CallTextResult.Duplicate -> PhoneBridge.Answer.Ok(null)
                is CallTextResult.OutOfOrder -> PhoneBridge.Answer.Denied("expected index ${result.expected}")
                is CallTextResult.Rejected -> PhoneBridge.Answer.Denied(result.reason)
            }
        }
        if (server == "device-mcp-close") return@withLock PhoneBridge.Answer.Ok(null)
        if (work.verificationOnly && server != "phone-mcp") return@withLock PhoneBridge.Answer.Denied("verification_only")
        if (!stopped && work.available() && server in PhoneBridge.COMMANDS && command != null) {
            if (server in setOf("ui", "launch", "url", "pick", "share", "devices")) {
                return@withLock PhoneBridge.Answer.Denied("use your task's virtual display")
            }
            val label = "omalauncher " + org.json.JSONArray(args).toString()
            if (label.length > 640 || safeData(label, 640) != label ||
                !work.beginOperation("command")
            ) return@withLock PhoneBridge.Answer.Denied("declined_or_expired")
            try {
                return@withLock withContext(Dispatchers.IO) { command.invoke(args) }
            } finally {
                work.endOperation()
            }
        }
        if (args.size != 4 || server !in setOf("device-mcp", "phone-mcp") || stopped || !work.available()) {
            return@withLock PhoneBridge.Answer.Denied("inactive voice task")
        }
        val display = server == "device-mcp"
        val data = runCatching { JSONObject(args.last()) }.getOrNull()
            ?: return@withLock PhoneBridge.Answer.Denied("invalid request")
        fun reject(reason: String) = PhoneBridge.Answer.Raw(
            JSONObject().put("jsonrpc", "2.0").put("id", data.opt("id"))
                .put("error", JSONObject().put("code", -32000).put("message", reason)).toString())
        if (display && device?.available != true) {
            if (data.optString("method") == "tools/call") work.progress?.invoke(TraceKind.ScreenFailed)
            return@withLock reject("virtual_display_unavailable")
        }
        val params = data.optJSONObject("params")
        val tool = params?.optString("name").orEmpty()
        val version = work.version
        if (work.verificationOnly && data.optString("method") == "tools/call" &&
            tool != CallInbox.READ_DECK && tool !in PhoneMcpHandler.READ_ONLY_TOOLS
        ) return@withLock reject("verification_only")
        if (data.optString("method") == "tools/call") {
            val input = params?.optJSONObject("arguments") ?: JSONObject()
            if (tool.isBlank() || PhoneBridge.parseReadOnlyFlag(args[2])) return@withLock reject("read_only_sandbox")
            if (display) {
                if (tool == "device_start") {
                    if (input.optString("mode") !in setOf("", "auto", "virtual") || screen != null) {
                        return@withLock reject("virtual_only")
                    }
                    input.put("mode", "virtual")
                    params?.put("arguments", input)
                } else if (screen == null || input.optString("session_id") != screen ||
                    input.optBoolean("keep_app_on_main") || tool == "device_hold") {
                    return@withLock reject("not_owned_or_unsupported")
                }
            }
            if (!work.beginOperation(tool)) return@withLock reject("task_inactive")
        }
        try {
            if (!work.available()) return@withLock reject("task_inactive")
            if (!display && data.optString("method") == "tools/call" && tool == CallInbox.READ_DECK) {
                val input = params?.optJSONObject("arguments") ?: return@withLock reject("invalid request")
                val query = if (input.optString("scope") == "skills") {
                    if (input.has("message_id") || input.has("offset")) return@withLock reject("denied")
                    parseCallAction("chat", "memory_read", input.put("scope", "owner"))?.copy(value = "skills")
                } else parseCallAction("chat", "memory_read", input)
                if (deck == null || query == null || query.value == "facts" || !data.has("id")) return@withLock reject("denied")
                val value = deck.invoke(query)
                val response = runCatching { JSONObject(value) }.getOrNull()
                work.toolResult(version, response != null && !response.has("error") &&
                    response.optString("status") !in setOf("denied", "unavailable", "failed", "error"), value)
                val item = event("text").put("text", value)
                val result = JSONObject().put("content", org.json.JSONArray().put(item))
                return@withLock PhoneBridge.Answer.Raw(JSONObject().put("jsonrpc", "2.0")
                    .put("id", data.get("id")).put("result", result).toString())
            }
            val request = listOf(client, if (work.verificationOnly) "1" else "0", data.toString())
            if (!display) {
                val reply = withContext(Dispatchers.IO) { phone(request) }
                if (data.optString("method") == "tools/call") {
                    val result = callDeviceResult(data.opt("id"), reply.text)
                    work.toolResult(version, result != null && result.optString("status") !in setOf("error", "failed", "denied"), result?.toString())
                }
                return@withLock reply
            }
            val reply = withContext(Dispatchers.IO) { PhoneBridge.handleDeviceMcp(device, request) }
            if (data.optString("method") == "tools/call") {
                val result = callDeviceResult(data.opt("id"), reply.text)
                val success = result != null && result.optString("status") !in setOf("error", "failed", "denied")
                if (tool != "device_start" && tool != "device_finish") work.toolResult(version, success, result?.toString())
                if (result == null || !success) {
                    work.progress?.invoke(TraceKind.ScreenFailed)
                } else if (tool == "device_start") {
                    screen = (result.opt("session_id") as? String)?.takeIf { it.isNotBlank() }
                    screenVersion = work.version
                    work.progress?.invoke(if (screen == null) TraceKind.ScreenFailed else TraceKind.ScreenReady)
                    if (screen == null) {
                        device?.handleMcpClose(client)
                        return@withLock reject("unknown_display")
                    }
                } else if (tool == "device_finish" && result.opt("status") == "ok" && result.opt("session_id") == screen) {
                    screen?.let { work.screenFinished(it, screenVersion, result) }
                    work.progress?.invoke(TraceKind.ScreenClosed)
                    screen = null
                } else if (tool == "device_finish") work.progress?.invoke(TraceKind.ScreenFailed)
                else work.progress?.invoke(TraceKind.ScreenReturned)
            }
            if (reply.text.contains("stopped_by_user")) stopped = true
            reply
        } finally {
            if (data.optString("method") == "tools/call") work.endOperation()
        }
    }

    fun pause(paused: Boolean) {
        screen?.let { if (paused) device?.pauseSession(it) else device?.resumeSession(it) }
    }

    suspend fun close() = gate.withLock {
        stopped = true
        device?.handleMcpClose(client)
        if (screen != null) work.progress?.invoke(TraceKind.ScreenClosed)
        screen = null
    }
}
