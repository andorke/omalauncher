package dev.omalauncher.linux

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.math.BigDecimal
import java.math.BigInteger

internal enum class QuickPhoneAction(val wire: String, val command: List<String>) {
    Battery("battery", listOf("battery")),
    Volume("volume", listOf("volume")),
    Tasks("tasks_list", listOf("tasks", "list")),
    TorchOn("torch_on", listOf("modes", "torch", "on")),
    TorchOff("torch_off", listOf("modes", "torch", "off")),
    Play("play", listOf("media", "play")),
    Pause("pause", listOf("media", "pause")),
    Next("next", listOf("media", "next")),
    Previous("previous", listOf("media", "prev"));

    companion object {
        val byName = entries.associateBy { it.wire }
        fun torch(setting: String) = byName["torch_$setting"]?.command ?: listOf("modes", "torch", setting)
        fun media(action: String) = byName[action]?.command?.takeIf { it.first() == "media" } ?: listOf("media", action)
    }
}

internal fun interface PhoneMcpCommandRunner {
    suspend fun run(args: List<String>): PhoneBridge.Answer
}

internal class PhoneMcpHandler(
    private val runner: PhoneMcpCommandRunner,
) {
    suspend fun handleLine(
        clientPid: String,
        rawJson: String,
        readOnly: Boolean,
    ): String? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null

        val first = trimmed[0]
        val looksLikeJson =
            first == '{' ||
                first == '[' ||
                first == '"' ||
                first == '-' ||
                first.isDigit() ||
                trimmed == "true" ||
                trimmed == "false" ||
                trimmed == "null"
        if (!looksLikeJson) {
            return errorResponse(JSONObject.NULL, CODE_PARSE_ERROR, "parse error")
        }

        val parsed: Any =
            try {
                val tokener = JSONTokener(trimmed)
                val value = tokener.nextValue()
                if (tokener.nextClean() != '\u0000') {
                    return errorResponse(JSONObject.NULL, CODE_PARSE_ERROR, "parse error")
                }
                value
            } catch (_: JSONException) {
                return errorResponse(JSONObject.NULL, CODE_PARSE_ERROR, "parse error")
            }

        val req = parsed as? JSONObject ?: return errorResponse(JSONObject.NULL, CODE_INVALID_REQUEST, "request must be a JSON object")

        val hasId = req.has("id")
        val method = req.opt("method") as? String
        if (!hasId) {
            if (method == null) {
                return errorResponse(JSONObject.NULL, CODE_INVALID_REQUEST, "missing method")
            }
            if (req.has("jsonrpc") && req.opt("jsonrpc") != JSONRPC_VERSION) {
                return errorResponse(JSONObject.NULL, CODE_INVALID_REQUEST, "unsupported jsonrpc version")
            }
            return null
        }

        val id: Any = normalizeId(req.get("id")) ?: return errorResponse(JSONObject.NULL, CODE_INVALID_REQUEST, "invalid id")

        if (req.has("jsonrpc") && req.opt("jsonrpc") != JSONRPC_VERSION) {
            return errorResponse(id, CODE_INVALID_REQUEST, "unsupported jsonrpc version")
        }

        if (method == null) {
            return errorResponse(id, CODE_INVALID_REQUEST, "missing method")
        }

        val rawParams = if (req.has("params") && !req.isNull("params")) req.get("params") else null
        return when (method) {
            "initialize" -> handleInitialize(id, rawParams)
            "ping" -> resultResponse(id, JSONObject())
            "tools/list" -> resultResponse(id, JSONObject().put("tools", buildToolsList()))
            "tools/call" -> handleToolCall(id, rawParams, readOnly)
            else -> errorResponse(id, CODE_METHOD_NOT_FOUND, "method not found: $method")
        }
    }

    private fun handleInitialize(
        id: Any,
        rawParams: Any?,
    ): String {
        val params =
            when (rawParams) {
                null -> null
                is JSONObject -> rawParams
                else -> return errorResponse(id, CODE_INVALID_PARAMS, "params must be an object")
            }
        val requested = params?.opt("protocolVersion") as? String
        val negotiated = if (requested in SUPPORTED_PROTOCOL_VERSIONS) requested!! else DEFAULT_PROTOCOL_VERSION
        val result =
            JSONObject()
                .put("protocolVersion", negotiated)
                .put("capabilities", JSONObject().put("tools", JSONObject()))
                .put(
                    "serverInfo",
                    JSONObject()
                        .put("name", SERVER_NAME)
                        .put("version", SERVER_VERSION),
                ).put("instructions", SERVER_INSTRUCTIONS)
        return resultResponse(id, result)
    }

    private suspend fun handleToolCall(
        id: Any,
        rawParams: Any?,
        readOnly: Boolean,
    ): String {
        val params = rawParams as? JSONObject ?: return errorResponse(id, CODE_INVALID_PARAMS, "params must be an object")
        val name = (params.opt("name") as? String)?.takeIf { it.isNotBlank() } ?: return errorResponse(id, CODE_INVALID_PARAMS, "missing tool name")

        if (name !in ALL_TOOLS) {
            return toolTextResponse(
                id,
                JSONObject().put("status", "unknown_tool").put("error", "unknown tool '$name'").toString(),
                isError = true,
            )
        }

        if (readOnly && name in MUTATING_TOOLS) {
            return toolTextResponse(
                id,
                JSONObject().put("status", "read_only_sandbox").put("error", "mutating phone tools are disabled in read-only mode").toString(),
                isError = true,
            )
        }

        val args: JSONObject =
            when {
                !params.has("arguments") || params.isNull("arguments") -> JSONObject()
                params.get("arguments") is JSONObject -> params.getJSONObject("arguments")
                else -> return invalidArgumentsResponse(id, "arguments must be an object")
            }

        return try {
            when (name) {
                TOOL_CALENDAR_LIST -> callCalendarList(id, args)
                TOOL_NOTIFICATIONS_LIST -> callNotificationsList(id, args)
                TOOL_SMS_LIST -> callSmsList(id, args)
                TOOL_CALLS_LIST -> callCallsList(id, args)
                TOOL_CONTACTS_SEARCH -> callContactsSearch(id, args)
                TOOL_CLIPBOARD_GET -> callNoArgs(id, args, listOf("clipboard", "get"))
                TOOL_DEVICE_STATUS -> callDeviceStatus(id, args)
                TOOL_APPS_LIST -> callNoArgs(id, args, listOf("apps"))
                TOOL_FILES_LIST -> callFilesList(id, args)
                TOOL_CALENDAR_ADD -> callCalendarAdd(id, args)
                TOOL_NOTIFICATIONS_MANAGE -> callNotificationsManage(id, args)
                TOOL_SMS_SEND -> callSmsSend(id, args)
                TOOL_CALL_DIAL -> callCallDial(id, args)
                TOOL_CLIPBOARD_SET -> callClipboardSet(id, args)
                TOOL_CONTROL -> callControl(id, args)
                TOOL_OPEN_URL -> callOpenUrl(id, args)
                TOOL_NOTIFY -> callNotify(id, args)
                TOOL_FILES_TRANSFER -> callFilesTransfer(id, args)
                else ->
                    toolTextResponse(
                        id,
                        JSONObject().put("status", "unknown_tool").put("error", "unknown tool '$name'").toString(),
                        isError = true,
                    )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            toolTextResponse(
                id,
                JSONObject().put("status", "error").put("error", detail).toString(),
                isError = true,
            )
        }
    }

    private suspend fun callNoArgs(
        id: Any,
        args: JSONObject,
        command: List<String>,
    ): String {
        rejectUnexpectedKeys(args, emptySet())?.let { return invalidArgumentsResponse(id, it) }
        return answerResponse(id, runner.run(command))
    }

    private suspend fun callCalendarList(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, DAYS_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val days = optionalInt(args, "days", min = 1, max = PhoneBridge.MAX_DAYS).unwrapOr { return invalidArgumentsResponse(id, it) }
        val cmd = if (days == null) listOf("calendar") else listOf("calendar", days.toString())
        return answerResponse(id, runner.run(cmd))
    }

    private suspend fun callNotificationsList(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, LIMIT_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val limit = optionalInt(args, "limit", min = 1, max = 200).unwrapOr { return invalidArgumentsResponse(id, it) }
        val cmd = if (limit == null) listOf("notifications") else listOf("notifications", limit.toString())
        return answerResponse(id, runner.run(cmd))
    }

    private suspend fun callSmsList(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, LIMIT_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val limit = optionalInt(args, "limit", min = 1, max = 200).unwrapOr { return invalidArgumentsResponse(id, it) }
        val cmd = if (limit == null) listOf("sms", "read") else listOf("sms", "read", limit.toString())
        return answerResponse(id, runner.run(cmd))
    }

    private suspend fun callCallsList(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, LIMIT_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val limit = optionalInt(args, "limit", min = 1, max = 200).unwrapOr { return invalidArgumentsResponse(id, it) }
        val cmd = if (limit == null) listOf("calls") else listOf("calls", limit.toString())
        return answerResponse(id, runner.run(cmd))
    }

    private suspend fun callContactsSearch(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, QUERY_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val query = optionalString(args, "query").unwrapOr { return invalidArgumentsResponse(id, it) }?.trim()
        val cmd = if (query.isNullOrEmpty()) listOf("contacts") else listOf("contacts", query)
        return answerResponse(id, runner.run(cmd))
    }

    private suspend fun callDeviceStatus(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, SECTION_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val section = optionalString(args, "section").unwrapOr { return invalidArgumentsResponse(id, it) } ?: "all"
        if (section !in STATUS_SECTIONS) {
            return invalidArgumentsResponse(id, "section must be one of: ${STATUS_SECTIONS_LIST.joinToString(", ")}")
        }
        if (section != "all") {
            return answerResponse(id, runner.run(listOf(section)))
        }
        val combined = JSONObject()
        for (part in FAST_STATUS_SECTIONS) {
            combined.put(part, answerToJsonValue(runner.run(listOf(part))))
        }
        return toolTextResponse(id, combined.toString(), isError = false)
    }

    private suspend fun callFilesList(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, FOLDER_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val folder = optionalString(args, "folder").unwrapOr { return invalidArgumentsResponse(id, it) }?.trim()
        val cmd = if (folder.isNullOrEmpty()) listOf("folders") else listOf("ls", folder)
        return answerResponse(id, runner.run(cmd))
    }

    private suspend fun callCalendarAdd(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, CALENDAR_ADD_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val title = requiredNonBlankString(args, "title").unwrapOr { return invalidArgumentsResponse(id, it) }
        val startSec = requiredLong(args, "start_sec", min = 1L).unwrapOr { return invalidArgumentsResponse(id, it) }
        val endSec = requiredLong(args, "end_sec", min = 1L).unwrapOr { return invalidArgumentsResponse(id, it) }
        if (endSec < startSec) {
            return invalidArgumentsResponse(id, "'end_sec' must be >= 'start_sec'")
        }
        val location = optionalNonBlankString(args, "location").unwrapOr { return invalidArgumentsResponse(id, it) }
        val cmd = buildList {
            add("calendar")
            add("add")
            add(title)
            add(startSec.toString())
            add(endSec.toString())
            if (location != null) add(location)
        }
        return answerResponse(id, runner.run(cmd))
    }

    private suspend fun callNotificationsManage(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, NOTIF_MANAGE_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val action = requiredNonBlankString(args, "action").unwrapOr { return invalidArgumentsResponse(id, it) }
        val key = optionalNonBlankString(args, "key").unwrapOr { return invalidArgumentsResponse(id, it) }
        return when (action) {
            "dismiss" -> {
                if (key == null) return invalidArgumentsResponse(id, "'key' is required when action is 'dismiss'")
                answerResponse(id, runner.run(listOf("notifications", "dismiss", key)))
            }
            "clear" -> {
                if (key != null) return invalidArgumentsResponse(id, "'key' must not be provided when action is 'clear'")
                answerResponse(id, runner.run(listOf("notifications", "clear")))
            }
            else -> invalidArgumentsResponse(id, "action must be one of: dismiss, clear")
        }
    }

    private suspend fun callSmsSend(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, SMS_SEND_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val to = requiredNonBlankString(args, "to").unwrapOr { return invalidArgumentsResponse(id, it) }
        val text = requiredNonBlankString(args, "text").unwrapOr { return invalidArgumentsResponse(id, it) }
        return answerResponse(id, runner.run(listOf("sms", "send", to, text)))
    }

    private suspend fun callCallDial(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, CALL_DIAL_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val number = requiredNonBlankString(args, "number").unwrapOr { return invalidArgumentsResponse(id, it) }
        return answerResponse(id, runner.run(listOf("calls", "dial", number)))
    }

    private suspend fun callClipboardSet(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, CLIPBOARD_SET_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val text = requiredNonBlankString(args, "text").unwrapOr { return invalidArgumentsResponse(id, it) }
        return answerResponse(id, runner.run(listOf("clipboard", "set", text)))
    }

    private suspend fun callControl(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, CONTROL_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val media = optionalNonBlankString(args, "media").unwrapOr { return invalidArgumentsResponse(id, it) }
        val stream = optionalNonBlankString(args, "volume_stream").unwrapOr { return invalidArgumentsResponse(id, it) }
        val level = optionalInt(args, "volume_level", min = 0, max = 100).unwrapOr { return invalidArgumentsResponse(id, it) }
        val dnd = optionalNonBlankString(args, "dnd").unwrapOr { return invalidArgumentsResponse(id, it) }
        val torch = optionalNonBlankString(args, "torch").unwrapOr { return invalidArgumentsResponse(id, it) }

        if ((stream == null) != (level == null)) {
            return invalidArgumentsResponse(id, "'volume_stream' and 'volume_level' must be provided together")
        }
        val actionCount = listOf(media != null, stream != null, dnd != null, torch != null).count { it }
        if (actionCount != 1) {
            return invalidArgumentsResponse(id, "provide exactly one control action: media, volume_stream+volume_level, dnd, or torch")
        }
        return when {
            media != null -> {
                if (media !in MEDIA_ACTIONS) {
                    return invalidArgumentsResponse(id, "media must be one of: ${MEDIA_ACTIONS_LIST.joinToString(", ")}")
                }
                answerResponse(id, runner.run(QuickPhoneAction.media(media)))
            }
            stream != null -> {
                if (stream.lowercase() !in VOLUME_STREAMS) {
                    return invalidArgumentsResponse(id, "volume_stream must be one of: ${VOLUME_STREAMS_LIST.joinToString(", ")}")
                }
                answerResponse(id, runner.run(listOf("volume", stream.lowercase(), level!!.toString())))
            }
            dnd != null -> {
                if (dnd !in DND_MODES) {
                    return invalidArgumentsResponse(id, "dnd must be one of: ${DND_MODES_LIST.joinToString(", ")}")
                }
                answerResponse(id, runner.run(listOf("modes", "dnd", dnd)))
            }
            else -> {
                val cleanTorch = torch!!.trim().lowercase()
                val validTorch = cleanTorch == "on" || cleanTorch == "off" || (cleanTorch.toIntOrNull()?.let { it in 1..100 } == true)
                if (!validTorch) {
                    return invalidArgumentsResponse(id, "torch must be on, off, or an integer 1..100")
                }
                answerResponse(id, runner.run(QuickPhoneAction.torch(cleanTorch)))
            }
        }
    }

    private suspend fun callOpenUrl(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, URL_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val url = requiredNonBlankString(args, "url").unwrapOr { return invalidArgumentsResponse(id, it) }
        return answerResponse(id, runner.run(listOf("url", url)))
    }

    private suspend fun callNotify(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, NOTIFY_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val title = requiredNonBlankString(args, "title").unwrapOr { return invalidArgumentsResponse(id, it) }
        val text = optionalNonBlankString(args, "text").unwrapOr { return invalidArgumentsResponse(id, it) }
        val cmd = if (text == null) listOf("notify", title) else listOf("notify", title, text)
        return answerResponse(id, runner.run(cmd))
    }

    private suspend fun callFilesTransfer(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, FILES_TRANSFER_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val action = requiredNonBlankString(args, "action").unwrapOr { return invalidArgumentsResponse(id, it) }
        if (action != "get" && action != "put") {
            return invalidArgumentsResponse(id, "action must be one of: get, put")
        }
        val src = requiredNonBlankString(args, "src").unwrapOr { return invalidArgumentsResponse(id, it) }
        val dst = requiredNonBlankString(args, "dst").unwrapOr { return invalidArgumentsResponse(id, it) }
        return answerResponse(id, runner.run(listOf(action, src, dst)))
    }

    private fun answerResponse(
        id: Any,
        answer: PhoneBridge.Answer,
    ): String {
        val raw = answer.text
        return when (answer) {
            is PhoneBridge.Answer.Ok, is PhoneBridge.Answer.Raw -> {
                val payload = raw.substringAfter('\n', "").ifEmpty { JSONObject().put("ok", true).toString() }
                toolTextResponse(id, payload, isError = false)
            }
            is PhoneBridge.Answer.Denied ->
                toolTextResponse(
                    id,
                    JSONObject().put("status", "denied").put("error", raw.removePrefix("denied: ")).toString(),
                    isError = true,
                )
            is PhoneBridge.Answer.Usage ->
                toolTextResponse(
                    id,
                    JSONObject().put("status", "invalid_arguments").put("error", raw.removePrefix("usage: ")).toString(),
                    isError = true,
                )
            is PhoneBridge.Answer.Error ->
                toolTextResponse(
                    id,
                    JSONObject().put("status", "error").put("error", raw.removePrefix("error: ")).toString(),
                    isError = true,
                )
        }
    }

    private fun answerToJsonValue(answer: PhoneBridge.Answer): Any {
        val raw = answer.text
        return when (answer) {
            is PhoneBridge.Answer.Ok, is PhoneBridge.Answer.Raw -> {
                val body = raw.substringAfter('\n', "")
                if (body.isEmpty()) {
                    JSONObject().put("ok", true)
                } else {
                    runCatching { JSONTokener(body).nextValue() }.getOrDefault(body)
                }
            }
            is PhoneBridge.Answer.Denied -> JSONObject().put("status", "denied").put("error", raw.removePrefix("denied: "))
            is PhoneBridge.Answer.Usage -> JSONObject().put("status", "invalid_arguments").put("error", raw.removePrefix("usage: "))
            is PhoneBridge.Answer.Error -> JSONObject().put("status", "error").put("error", raw.removePrefix("error: "))
        }
    }

    private fun toolTextResponse(
        id: Any,
        text: String,
        isError: Boolean,
    ): String {
        val content =
            JSONArray().put(
                JSONObject()
                    .put("type", "text")
                    .put("text", text),
            )
        return resultResponse(
            id,
            JSONObject()
                .put("content", content)
                .put("isError", isError),
        )
    }

    private fun invalidArgumentsResponse(
        id: Any,
        message: String,
    ): String =
        toolTextResponse(
            id,
            JSONObject().put("status", "invalid_arguments").put("error", message).toString(),
            isError = true,
        )

    private fun resultResponse(
        id: Any,
        result: JSONObject,
    ): String =
        JSONObject()
            .put("jsonrpc", JSONRPC_VERSION)
            .put("id", id)
            .put("result", result)
            .toString()

    private fun errorResponse(
        id: Any,
        code: Int,
        message: String,
    ): String =
        JSONObject()
            .put("jsonrpc", JSONRPC_VERSION)
            .put("id", id)
            .put(
                "error",
                JSONObject()
                    .put("code", code)
                    .put("message", message),
            ).toString()

    private sealed interface ArgResult<out T> {
        data class Ok<T>(
            val value: T,
        ) : ArgResult<T>

        data class Err(
            val message: String,
        ) : ArgResult<Nothing>
    }

    private inline fun <T> ArgResult<T>.unwrapOr(onErr: (String) -> Nothing): T =
        when (this) {
            is ArgResult.Ok -> value
            is ArgResult.Err -> onErr(message)
        }

    private fun rejectUnexpectedKeys(
        args: JSONObject,
        allowed: Set<String>,
    ): String? {
        val keys = args.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in allowed) return "unexpected argument '$key'"
        }
        return null
    }

    private fun requiredString(
        args: JSONObject,
        key: String,
    ): ArgResult<String> {
        if (!args.has(key) || args.isNull(key)) return ArgResult.Err("'$key' is required")
        val raw = args.get(key) as? String ?: return ArgResult.Err("'$key' must be a string")
        return ArgResult.Ok(raw)
    }

    private fun requiredNonBlankString(
        args: JSONObject,
        key: String,
    ): ArgResult<String> {
        val value =
            when (val res = requiredString(args, key)) {
                is ArgResult.Ok -> res.value
                is ArgResult.Err -> return res
            }
        if (value.isBlank()) return ArgResult.Err("'$key' must not be blank")
        return ArgResult.Ok(value)
    }

    private fun optionalString(
        args: JSONObject,
        key: String,
    ): ArgResult<String?> {
        if (!args.has(key) || args.isNull(key)) return ArgResult.Ok(null)
        val raw = args.get(key) as? String ?: return ArgResult.Err("'$key' must be a string")
        return ArgResult.Ok(raw)
    }

    private fun optionalNonBlankString(
        args: JSONObject,
        key: String,
    ): ArgResult<String?> {
        val value =
            when (val res = optionalString(args, key)) {
                is ArgResult.Ok -> res.value ?: return ArgResult.Ok(null)
                is ArgResult.Err -> return res
            }
        if (value.isBlank()) return ArgResult.Err("'$key' must not be blank")
        return ArgResult.Ok(value)
    }

    private fun optionalInt(
        args: JSONObject,
        key: String,
        min: Int? = null,
        max: Int? = null,
    ): ArgResult<Int?> {
        if (!args.has(key) || args.isNull(key)) return ArgResult.Ok(null)
        val raw = args.get(key)
        val value =
            when (raw) {
                is Int -> raw
                is Long ->
                    if (raw in Int.MIN_VALUE..Int.MAX_VALUE) {
                        raw.toInt()
                    } else {
                        return ArgResult.Err("'$key' out of integer range")
                    }
                is BigInteger ->
                    if (raw >= MIN_INT_BIG && raw <= MAX_INT_BIG) {
                        raw.toInt()
                    } else {
                        return ArgResult.Err("'$key' out of integer range")
                    }
                is Double -> {
                    val asLong = raw.toLong()
                    if (raw.isFinite() && raw == asLong.toDouble() && asLong in Int.MIN_VALUE..Int.MAX_VALUE) {
                        asLong.toInt()
                    } else {
                        return ArgResult.Err("'$key' must be an integer")
                    }
                }
                is BigDecimal ->
                    runCatching { raw.intValueExact() }.getOrElse {
                        return ArgResult.Err("'$key' must be an integer")
                    }
                else -> return ArgResult.Err("'$key' must be an integer")
            }
        if (min != null && value < min) return ArgResult.Err("'$key' must be >= $min")
        if (max != null && value > max) return ArgResult.Err("'$key' must be <= $max")
        return ArgResult.Ok(value)
    }

    private fun requiredLong(
        args: JSONObject,
        key: String,
        min: Long? = null,
    ): ArgResult<Long> {
        if (!args.has(key) || args.isNull(key)) return ArgResult.Err("'$key' is required")
        val raw = args.get(key)
        val value =
            when (raw) {
                is Int -> raw.toLong()
                is Long -> raw
                is BigInteger ->
                    if (raw >= MIN_LONG_BIG && raw <= MAX_LONG_BIG) {
                        raw.toLong()
                    } else {
                        return ArgResult.Err("'$key' out of integer range")
                    }
                is Double -> {
                    val asLong = raw.toLong()
                    if (raw.isFinite() && raw == asLong.toDouble()) {
                        asLong
                    } else {
                        return ArgResult.Err("'$key' must be an integer")
                    }
                }
                is BigDecimal ->
                    runCatching { raw.longValueExact() }.getOrElse {
                        return ArgResult.Err("'$key' must be an integer")
                    }
                else -> return ArgResult.Err("'$key' must be an integer")
            }
        if (min != null && value < min) return ArgResult.Err("'$key' must be >= $min")
        return ArgResult.Ok(value)
    }

    private fun buildToolsList(): JSONArray =
        JSONArray()
            .put(
                toolSpec(
                    name = TOOL_CALENDAR_LIST,
                    description = "Read upcoming Android calendar events natively without opening the calendar app.",
                    properties = JSONObject().put("days", intProp("Number of upcoming days (1..366, default 14).", minimum = 1, maximum = PhoneBridge.MAX_DAYS)),
                    required = emptyList(),
                ),
            ).put(
                toolSpec(
                    name = TOOL_NOTIFICATIONS_LIST,
                    description = "Read active Android status-bar notifications natively.",
                    properties = JSONObject().put("limit", intProp("Maximum notifications to return (1..200).", minimum = 1, maximum = 200)),
                    required = emptyList(),
                ),
            ).put(
                toolSpec(
                    name = TOOL_SMS_LIST,
                    description = "Read recent SMS messages natively without opening the SMS app.",
                    properties = JSONObject().put("limit", intProp("Maximum messages to return (1..200).", minimum = 1, maximum = 200)),
                    required = emptyList(),
                ),
            ).put(
                toolSpec(
                    name = TOOL_CALLS_LIST,
                    description = "Read recent call log entries natively.",
                    properties = JSONObject().put("limit", intProp("Maximum calls to return (1..200).", minimum = 1, maximum = 200)),
                    required = emptyList(),
                ),
            ).put(
                toolSpec(
                    name = TOOL_CONTACTS_SEARCH,
                    description = "Search Android contacts by name or phone number natively.",
                    properties = JSONObject().put("query", stringProp("Optional search substring for name or number.")),
                    required = emptyList(),
                ),
            ).put(
                toolSpec(
                    name = TOOL_CLIPBOARD_GET,
                    description = "Read current Android clipboard text natively.",
                    properties = JSONObject(),
                    required = emptyList(),
                ),
            ).put(
                toolSpec(
                    name = TOOL_DEVICE_STATUS,
                    description = "Read native phone status: system, battery, alarm, media, volume, modes, location, or airpods.",
                    properties = JSONObject().put("section", enumProp("Status section to read (default all fast sections).", STATUS_SECTIONS_LIST)),
                    required = emptyList(),
                ),
            ).put(
                toolSpec(
                    name = TOOL_APPS_LIST,
                    description = "List installed Android apps with package names and labels natively.",
                    properties = JSONObject(),
                    required = emptyList(),
                ),
            ).put(
                toolSpec(
                    name = TOOL_FILES_LIST,
                    description = "List granted Android phone folders or files inside a folder natively.",
                    properties = JSONObject().put("folder", stringProp("Optional folder or subpath to list; omit to list granted folders.")),
                    required = emptyList(),
                ),
            ).put(
                toolSpec(
                    name = TOOL_CALENDAR_ADD,
                    description = "Create a new event in the primary Android calendar natively.",
                    properties =
                        JSONObject()
                            .put("title", stringProp("Event title.", minLength = 1))
                            .put("start_sec", intProp("Start timestamp in Unix epoch seconds.", minimum = 1))
                            .put("end_sec", intProp("End timestamp in Unix epoch seconds (>= start_sec).", minimum = 1))
                            .put("location", stringProp("Optional event location.", minLength = 1)),
                    required = listOf("title", "start_sec", "end_sec"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_NOTIFICATIONS_MANAGE,
                    description = "Dismiss one notification by key or clear dismissible notifications natively.",
                    properties =
                        JSONObject()
                            .put("action", enumProp("Operation to perform.", listOf("dismiss", "clear")))
                            .put("key", stringProp("Notification key required when action is dismiss.", minLength = 1)),
                    required = listOf("action"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_SMS_SEND,
                    description = "Send an SMS message natively.",
                    properties =
                        JSONObject()
                            .put("to", stringProp("Recipient phone number.", minLength = 1))
                            .put("text", stringProp("SMS body text.", minLength = 1)),
                    required = listOf("to", "text"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_CALL_DIAL,
                    description = "Place or open a phone call to a number natively.",
                    properties = JSONObject().put("number", stringProp("Phone number to dial.", minLength = 1)),
                    required = listOf("number"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_CLIPBOARD_SET,
                    description = "Copy text into the Android clipboard natively.",
                    properties = JSONObject().put("text", stringProp("Text to place in clipboard.", minLength = 1)),
                    required = listOf("text"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_CONTROL,
                    description = "Control native phone playback, volume stream, do-not-disturb, or flashlight.",
                    properties =
                        JSONObject()
                            .put("media", enumProp("Media playback command.", MEDIA_ACTIONS_LIST))
                            .put("volume_stream", enumProp("Audio stream for volume_level.", VOLUME_STREAMS_LIST))
                            .put("volume_level", intProp("Volume level 0..100 (requires volume_stream).", minimum = 0, maximum = 100))
                            .put("dnd", enumProp("Do-not-disturb mode.", DND_MODES_LIST))
                            .put("torch", stringProp("Flashlight setting: on, off, or strength 1..100.", minLength = 1)),
                    required = emptyList(),
                ),
            ).put(
                toolSpec(
                    name = TOOL_OPEN_URL,
                    description = "Open an allowed URL or URI scheme (http, https, tel, mailto, geo, tg, sms) natively without UI automation.",
                    properties = JSONObject().put("url", stringProp("URL or URI to open.", minLength = 1)),
                    required = listOf("url"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_NOTIFY,
                    description = "Post a local Android notification to the user natively.",
                    properties =
                        JSONObject()
                            .put("title", stringProp("Notification title.", minLength = 1))
                            .put("text", stringProp("Optional notification body.", minLength = 1)),
                    required = listOf("title"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_FILES_TRANSFER,
                    description = "Copy files between granted Android phone folders and Linux paths natively.",
                    properties =
                        JSONObject()
                            .put("action", enumProp("get copies phone->Linux; put copies Linux->phone.", listOf("get", "put")))
                            .put("src", stringProp("Source path.", minLength = 1))
                            .put("dst", stringProp("Destination path.", minLength = 1)),
                    required = listOf("action", "src", "dst"),
                ),
            )

    private fun toolSpec(
        name: String,
        description: String,
        properties: JSONObject,
        required: List<String>,
    ): JSONObject =
        JSONObject()
            .put("name", name)
            .put("description", description)
            .put(
                "inputSchema",
                JSONObject()
                    .put("type", "object")
                    .put("additionalProperties", false)
                    .put("properties", properties)
                    .put("required", JSONArray(required)),
            )

    private fun stringProp(
        description: String,
        minLength: Int? = null,
    ): JSONObject =
        JSONObject()
            .put("type", "string")
            .put("description", description)
            .apply { if (minLength != null) put("minLength", minLength) }

    private fun enumProp(
        description: String,
        values: List<String>,
    ): JSONObject =
        JSONObject()
            .put("type", "string")
            .put("enum", JSONArray(values))
            .put("description", description)

    private fun intProp(
        description: String,
        minimum: Int? = null,
        maximum: Int? = null,
    ): JSONObject =
        JSONObject()
            .put("type", "integer")
            .put("description", description)
            .apply {
                if (minimum != null) put("minimum", minimum)
                if (maximum != null) put("maximum", maximum)
            }

    internal companion object {
        internal fun normalizeId(rawId: Any?): Any? =
            when (rawId) {
                is String -> rawId
                is Double -> if (rawId.isFinite()) rawId else null
                is Float -> if (rawId.isFinite()) rawId else null
                is BigDecimal -> if (rawId.toDouble().isFinite()) rawId else null
                is Number -> rawId
                JSONObject.NULL -> JSONObject.NULL
                else -> null
            }

        const val SERVER_NAME = "omalauncher-phone"
        const val SERVER_VERSION = "1.0.0"
        const val SERVER_INSTRUCTIONS =
            "Native Android phone data and controls (calendar, notifications, SMS, calls, contacts, clipboard, device status, installed apps, phone files, URLs). Always prefer these native tools and other configured MCP servers (mail, messaging, notes, etc.) before resorting to omalauncher-device UI automation."

        private const val JSONRPC_VERSION = "2.0"
        private const val DEFAULT_PROTOCOL_VERSION = "2024-11-05"
        private const val CODE_PARSE_ERROR = -32700
        private const val CODE_INVALID_REQUEST = -32600
        private const val CODE_METHOD_NOT_FOUND = -32601
        private const val CODE_INVALID_PARAMS = -32602

        const val TOOL_CALENDAR_LIST = "phone_calendar_list"
        const val TOOL_NOTIFICATIONS_LIST = "phone_notifications_list"
        const val TOOL_SMS_LIST = "phone_sms_list"
        const val TOOL_CALLS_LIST = "phone_calls_list"
        const val TOOL_CONTACTS_SEARCH = "phone_contacts_search"
        const val TOOL_CLIPBOARD_GET = "phone_clipboard_get"
        const val TOOL_DEVICE_STATUS = "phone_device_status"
        const val TOOL_APPS_LIST = "phone_apps_list"
        const val TOOL_FILES_LIST = "phone_files_list"

        const val TOOL_CALENDAR_ADD = "phone_calendar_add"
        const val TOOL_NOTIFICATIONS_MANAGE = "phone_notifications_manage"
        const val TOOL_SMS_SEND = "phone_sms_send"
        const val TOOL_CALL_DIAL = "phone_call_dial"
        const val TOOL_CLIPBOARD_SET = "phone_clipboard_set"
        const val TOOL_CONTROL = "phone_control"
        const val TOOL_OPEN_URL = "phone_open_url"
        const val TOOL_NOTIFY = "phone_notify"
        const val TOOL_FILES_TRANSFER = "phone_files_transfer"

        val READ_ONLY_TOOLS =
            setOf(
                TOOL_CALENDAR_LIST,
                TOOL_NOTIFICATIONS_LIST,
                TOOL_SMS_LIST,
                TOOL_CALLS_LIST,
                TOOL_CONTACTS_SEARCH,
                TOOL_CLIPBOARD_GET,
                TOOL_DEVICE_STATUS,
                TOOL_APPS_LIST,
                TOOL_FILES_LIST,
            )

        val MUTATING_TOOLS =
            setOf(
                TOOL_CALENDAR_ADD,
                TOOL_NOTIFICATIONS_MANAGE,
                TOOL_SMS_SEND,
                TOOL_CALL_DIAL,
                TOOL_CLIPBOARD_SET,
                TOOL_CONTROL,
                TOOL_OPEN_URL,
                TOOL_NOTIFY,
                TOOL_FILES_TRANSFER,
            )

        val ALL_TOOLS = READ_ONLY_TOOLS + MUTATING_TOOLS

        private val SUPPORTED_PROTOCOL_VERSIONS = setOf("2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25")
        private val FAST_STATUS_SECTIONS = listOf("system", "battery", "alarm", "media", "volume", "modes")
        private val STATUS_SECTIONS_LIST = listOf("all", "system", "battery", "location", "alarm", "media", "volume", "modes", "airpods")
        private val STATUS_SECTIONS = STATUS_SECTIONS_LIST.toSet()
        private val MEDIA_ACTIONS_LIST = listOf("play", "pause", "toggle", "next", "prev")
        private val MEDIA_ACTIONS = MEDIA_ACTIONS_LIST.toSet()
        private val VOLUME_STREAMS_LIST = listOf("media", "music", "ring", "alarm", "notification", "call")
        private val VOLUME_STREAMS = VOLUME_STREAMS_LIST.toSet()
        private val DND_MODES_LIST = listOf("on", "off", "priority", "alarms", "none")
        private val DND_MODES = DND_MODES_LIST.toSet()

        private val DAYS_KEYS = setOf("days")
        private val LIMIT_KEYS = setOf("limit")
        private val QUERY_KEYS = setOf("query")
        private val SECTION_KEYS = setOf("section")
        private val FOLDER_KEYS = setOf("folder")
        private val CALENDAR_ADD_KEYS = setOf("title", "start_sec", "end_sec", "location")
        private val NOTIF_MANAGE_KEYS = setOf("action", "key")
        private val SMS_SEND_KEYS = setOf("to", "text")
        private val CALL_DIAL_KEYS = setOf("number")
        private val CLIPBOARD_SET_KEYS = setOf("text")
        private val CONTROL_KEYS = setOf("media", "volume_stream", "volume_level", "dnd", "torch")
        private val URL_KEYS = setOf("url")
        private val NOTIFY_KEYS = setOf("title", "text")
        private val FILES_TRANSFER_KEYS = setOf("action", "src", "dst")

        private val MIN_INT_BIG: BigInteger = BigInteger.valueOf(Int.MIN_VALUE.toLong())
        private val MAX_INT_BIG: BigInteger = BigInteger.valueOf(Int.MAX_VALUE.toLong())
        private val MIN_LONG_BIG: BigInteger = BigInteger.valueOf(Long.MIN_VALUE)
        private val MAX_LONG_BIG: BigInteger = BigInteger.valueOf(Long.MAX_VALUE)
    }
}
