package dev.omalauncher.system.devicecontrol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.math.BigDecimal
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap

class DeviceMcpHandler(
    private val session: DeviceMcpDispatcher,
    private val actionObserveSettleMs: Long = ACTION_OBSERVE_SETTLE_MS,
    private val openObserveSettleMs: Long = OPEN_OBSERVE_SETTLE_MS,
) {
    private val sessionFallbackReasons = ConcurrentHashMap<String, String>()
    private val clientSessions = ConcurrentHashMap<String, MutableSet<String>>()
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

        val rawId = req.get("id")
        val id: Any = normalizeId(rawId) ?: return errorResponse(JSONObject.NULL, CODE_INVALID_REQUEST, "invalid id")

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
            "tools/call" -> handleToolCall(id, clientPid, rawParams, readOnly)
            else -> errorResponse(id, CODE_METHOD_NOT_FOUND, "method not found: $method")
        }
    }

    suspend fun handleClose(clientPid: String) {
        clientSessions.remove(clientPid)?.forEach { sessionFallbackReasons.remove(it) }
        session.onClientClosed(clientPid)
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
        clientPid: String,
        rawParams: Any?,
        readOnly: Boolean,
    ): String {
        val params = rawParams as? JSONObject ?: return errorResponse(id, CODE_INVALID_PARAMS, "params must be an object")
        val name = (params.opt("name") as? String)?.takeIf { it.isNotBlank() } ?: return errorResponse(id, CODE_INVALID_PARAMS, "missing tool name")

        if (readOnly) {
            val payload =
                JSONObject()
                    .put("status", "error")
                    .put("error", "read_only_sandbox")
                    .toString()
            return toolTextResponse(id, payload, isError = true)
        }

        val args: JSONObject =
            when {
                !params.has("arguments") || params.isNull("arguments") -> JSONObject()
                params.get("arguments") is JSONObject -> params.getJSONObject("arguments")
                else -> return invalidArgumentsResponse(id, "arguments must be an object")
            }

        return try {
            when (name) {
                TOOL_START -> callStart(id, clientPid, args)
                TOOL_OBSERVE -> callObserve(id, clientPid, args)
                TOOL_TAP -> callTap(id, clientPid, args)
                TOOL_TYPE -> callType(id, clientPid, args)
                TOOL_SWIPE -> callSwipe(id, clientPid, args)
                TOOL_KEY -> callKey(id, clientPid, args)
                TOOL_OPEN -> callOpen(id, clientPid, args)
                TOOL_ASK_USER -> callAskUser(id, clientPid, args)
                TOOL_WAIT -> callWait(id, clientPid, args)
                TOOL_HOLD -> callHold(id, args)
                TOOL_FINISH -> callFinish(id, args)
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

    private suspend fun callStart(
        id: Any,
        clientPid: String,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, START_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val goal = requiredNonBlankString(args, "goal").unwrapOr { return invalidArgumentsResponse(id, it) }
        val modeWire = optionalString(args, "mode").unwrapOr { return invalidArgumentsResponse(id, it) }
        val mode =
            when (modeWire) {
                null, "auto" -> DisplayMode.Auto
                "virtual" -> DisplayMode.Virtual
                "main" -> DisplayMode.Main
                else -> return invalidArgumentsResponse(id, "mode must be one of: auto, virtual, main")
            }
        val fallbackReason = optionalNonBlankString(args, "fallback_reason").unwrapOr { return invalidArgumentsResponse(id, it) }
        if (fallbackReason != null && fallbackReason !in FALLBACK_REASONS) {
            return invalidArgumentsResponse(id, "fallback_reason must be one of: ${FALLBACK_REASONS_LIST.joinToString(", ")}")
        }
        optionalNonBlankString(args, "fallback_detail").unwrapOr { return invalidArgumentsResponse(id, it) }
        val reply = session.start(clientPid, goal, mode)
        if (reply.ok) {
            val startedSessionId = extractSessionId(reply.jsonPayload)
            if (startedSessionId != null) {
                clientSessions.computeIfAbsent(clientPid) { ConcurrentHashMap.newKeySet() }.add(startedSessionId)
                if (fallbackReason != null) {
                    sessionFallbackReasons[startedSessionId] = fallbackReason
                }
            }
        }
        return sessionReplyResponse(id, reply, includeImage = false)
    }

    private suspend fun callObserve(
        id: Any,
        clientPid: String,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, OBSERVE_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val sessionId = requiredNonBlankString(args, "session_id").unwrapOr { return invalidArgumentsResponse(id, it) }
        val grid = optionalBoolean(args, "grid", default = false).unwrapOr { return invalidArgumentsResponse(id, it) }
        session.attachClientIfHeld(sessionId, clientPid)
        return sessionReplyResponse(id, session.observe(sessionId, grid), includeImage = true)
    }

    private suspend fun callTap(
        id: Any,
        clientPid: String,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, TAP_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val sessionId = requiredNonBlankString(args, "session_id").unwrapOr { return invalidArgumentsResponse(id, it) }
        val index = optionalInt(args, "index", min = 1).unwrapOr { return invalidArgumentsResponse(id, it) }
        val text = optionalNonBlankString(args, "text").unwrapOr { return invalidArgumentsResponse(id, it) }
        val x = optionalInt(args, "x", min = 0).unwrapOr { return invalidArgumentsResponse(id, it) }
        val y = optionalInt(args, "y", min = 0).unwrapOr { return invalidArgumentsResponse(id, it) }
        val reason = optionalString(args, "reason").unwrapOr { return invalidArgumentsResponse(id, it) }
        val observe = optionalBoolean(args, "observe", default = false).unwrapOr { return invalidArgumentsResponse(id, it) }
        if ((x == null) != (y == null)) {
            return invalidArgumentsResponse(id, "x and y must be provided together")
        }
        if (index == null && text == null && x == null) {
            return invalidArgumentsResponse(id, "device_tap requires index, text, or x and y")
        }
        session.attachClientIfHeld(sessionId, clientPid)
        val reply = session.tap(sessionId, index, text, x, y, reason)
        return finalizeActionReply(id, sessionId, reply, observe, actionObserveSettleMs)
    }

    private suspend fun callType(
        id: Any,
        clientPid: String,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, TYPE_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val sessionId = requiredNonBlankString(args, "session_id").unwrapOr { return invalidArgumentsResponse(id, it) }
        val text = requiredString(args, "text").unwrapOr { return invalidArgumentsResponse(id, it) }
        val index = optionalInt(args, "index", min = 1).unwrapOr { return invalidArgumentsResponse(id, it) }
        val submit = optionalBoolean(args, "submit", default = false).unwrapOr { return invalidArgumentsResponse(id, it) }
        val observe = optionalBoolean(args, "observe", default = false).unwrapOr { return invalidArgumentsResponse(id, it) }
        session.attachClientIfHeld(sessionId, clientPid)
        val reply = session.type(sessionId, text, index, submit)
        return finalizeActionReply(id, sessionId, reply, observe, actionObserveSettleMs)
    }

    private suspend fun callSwipe(
        id: Any,
        clientPid: String,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, SWIPE_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val sessionId = requiredNonBlankString(args, "session_id").unwrapOr { return invalidArgumentsResponse(id, it) }
        val direction = optionalString(args, "direction").unwrapOr { return invalidArgumentsResponse(id, it) }
        val strength = optionalString(args, "strength").unwrapOr { return invalidArgumentsResponse(id, it) }
        val x1 = optionalInt(args, "x1", min = 0).unwrapOr { return invalidArgumentsResponse(id, it) }
        val y1 = optionalInt(args, "y1", min = 0).unwrapOr { return invalidArgumentsResponse(id, it) }
        val x2 = optionalInt(args, "x2", min = 0).unwrapOr { return invalidArgumentsResponse(id, it) }
        val y2 = optionalInt(args, "y2", min = 0).unwrapOr { return invalidArgumentsResponse(id, it) }
        val count = optionalInt(args, "count", min = 1).unwrapOr { return invalidArgumentsResponse(id, it) } ?: 1
        val observe = optionalBoolean(args, "observe", default = false).unwrapOr { return invalidArgumentsResponse(id, it) }

        if (count > MAX_SWIPE_COUNT) {
            return invalidArgumentsResponse(id, "'count' must be <= $MAX_SWIPE_COUNT")
        }
        if (direction != null && direction !in SWIPE_DIRECTIONS) {
            return invalidArgumentsResponse(id, "direction must be one of: up, down, left, right")
        }
        if (strength != null && strength !in SWIPE_STRENGTHS) {
            return invalidArgumentsResponse(id, "strength must be one of: short, medium, long")
        }

        val coordValues = listOf(x1, y1, x2, y2)
        val coordCount = coordValues.count { it != null }
        if (coordCount in 1..3) {
            return invalidArgumentsResponse(id, "x1, y1, x2, and y2 must all be provided together")
        }
        if (coordCount == 4 && (direction != null || strength != null)) {
            return invalidArgumentsResponse(id, "provide either direction/strength or x1, y1, x2, y2")
        }
        if (coordCount == 0 && direction == null) {
            return invalidArgumentsResponse(id, "device_swipe requires direction or x1, y1, x2, y2")
        }
        val coords = if (coordCount == 4) intArrayOf(x1!!, y1!!, x2!!, y2!!) else null
        session.attachClientIfHeld(sessionId, clientPid)
        val reply =
            if (count == 1) {
                session.swipe(sessionId, direction, strength, coords)
            } else {
                session.swipe(sessionId, direction, strength, coords, count)
            }
        return finalizeActionReply(id, sessionId, reply, observe, actionObserveSettleMs)
    }

    private suspend fun callKey(
        id: Any,
        clientPid: String,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, KEY_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val sessionId = requiredNonBlankString(args, "session_id").unwrapOr { return invalidArgumentsResponse(id, it) }
        val key = requiredNonBlankString(args, "key").unwrapOr { return invalidArgumentsResponse(id, it) }
        val observe = optionalBoolean(args, "observe", default = false).unwrapOr { return invalidArgumentsResponse(id, it) }
        if (key !in KEY_NAMES) {
            return invalidArgumentsResponse(id, "key must be one of: back, home, recents, enter, hide_keyboard")
        }
        session.attachClientIfHeld(sessionId, clientPid)
        val reply = session.key(sessionId, key)
        return finalizeActionReply(id, sessionId, reply, observe, actionObserveSettleMs)
    }

    private suspend fun callOpen(
        id: Any,
        clientPid: String,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, OPEN_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val sessionId = requiredNonBlankString(args, "session_id").unwrapOr { return invalidArgumentsResponse(id, it) }
        val app = optionalNonBlankString(args, "app").unwrapOr { return invalidArgumentsResponse(id, it) }
        val url = optionalNonBlankString(args, "url").unwrapOr { return invalidArgumentsResponse(id, it) }
        val observe = optionalBoolean(args, "observe", default = false).unwrapOr { return invalidArgumentsResponse(id, it) }
        if (app == null && url == null) {
            return invalidArgumentsResponse(id, "device_open requires app or url")
        }
        val fallbackReason = optionalNonBlankString(args, "fallback_reason").unwrapOr { return invalidArgumentsResponse(id, it) }
        if (fallbackReason != null && fallbackReason !in FALLBACK_REASONS) {
            return invalidArgumentsResponse(id, "fallback_reason must be one of: ${FALLBACK_REASONS_LIST.joinToString(", ")}")
        }
        optionalNonBlankString(args, "fallback_detail").unwrapOr { return invalidArgumentsResponse(id, it) }
        if (fallbackReason != null) {
            sessionFallbackReasons[sessionId] = fallbackReason
        }
        if (app != null && sessionFallbackReasons[sessionId] == null) {
            val nativeMatch = matchNativeAlternative(app)
            if (nativeMatch != null) {
                val payload =
                    JSONObject()
                        .put("status", "use_native_tool_first")
                        .put("category", nativeMatch.category)
                        .put("app", app)
                        .put("suggested_native_tools", JSONArray(nativeMatch.suggestedTools))
                        .put("hint", nativeMatch.hint)
                        .toString()
                return toolTextResponse(id, payload, isError = false)
            }
        }
        session.attachClientIfHeld(sessionId, clientPid)
        val reply = session.open(sessionId, app, url)
        return finalizeActionReply(id, sessionId, reply, observe, openObserveSettleMs)
    }

    private suspend fun finalizeActionReply(
        id: Any,
        sessionId: String,
        actionReply: SessionReply,
        observe: Boolean,
        settleMs: Long,
    ): String {
        if (!observe || !actionReply.ok) {
            return sessionReplyResponse(id, actionReply, includeImage = false)
        }
        val actionJson = runCatching { JSONObject(actionReply.jsonPayload) }.getOrNull()
        if (actionJson == null || actionJson.optString("status") != "ok") {
            return sessionReplyResponse(id, actionReply, includeImage = false)
        }
        if (settleMs > 0L) {
            delay(settleMs)
        }
        val obsReply = session.observe(sessionId, forceGrid = false)
        if (!obsReply.ok) {
            return sessionReplyResponse(id, obsReply, includeImage = true)
        }
        val obsJson = runCatching { JSONObject(obsReply.jsonPayload) }.getOrNull()
            ?: return sessionReplyResponse(id, obsReply, includeImage = true)
        actionJson.optString("summary").takeIf { it.isNotBlank() }?.let { obsJson.put("action_summary", it) }
        if (actionJson.has("swipes_performed")) {
            obsJson.put("swipes_performed", actionJson.optInt("swipes_performed"))
        }
        if (actionJson.has("escalated_scroll")) {
            obsJson.put("escalated_scroll", actionJson.optBoolean("escalated_scroll"))
        }
        val merged = obsReply.copy(jsonPayload = obsJson.toString())
        return sessionReplyResponse(id, merged, includeImage = true)
    }

    private suspend fun callAskUser(
        id: Any,
        clientPid: String,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, ASK_USER_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val sessionId = requiredNonBlankString(args, "session_id").unwrapOr { return invalidArgumentsResponse(id, it) }
        val question = requiredNonBlankString(args, "question").unwrapOr { return invalidArgumentsResponse(id, it) }
        session.attachClientIfHeld(sessionId, clientPid)
        return sessionReplyResponse(id, session.askUser(sessionId, question), includeImage = false)
    }

    private suspend fun callWait(
        id: Any,
        clientPid: String,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, WAIT_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val sessionId = requiredNonBlankString(args, "session_id").unwrapOr { return invalidArgumentsResponse(id, it) }
        val waitId = requiredNonBlankString(args, "wait_id").unwrapOr { return invalidArgumentsResponse(id, it) }
        session.attachClientIfHeld(sessionId, clientPid)
        return sessionReplyResponse(id, session.waitForUser(sessionId, waitId), includeImage = false)
    }

    private suspend fun callHold(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, HOLD_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val sessionId = requiredNonBlankString(args, "session_id").unwrapOr { return invalidArgumentsResponse(id, it) }
        val reason = optionalString(args, "reason").unwrapOr { return invalidArgumentsResponse(id, it) }
        val question = optionalString(args, "question").unwrapOr { return invalidArgumentsResponse(id, it) }
        return sessionReplyResponse(id, session.hold(sessionId, reason, question), includeImage = false)
    }

    private suspend fun callFinish(
        id: Any,
        args: JSONObject,
    ): String {
        rejectUnexpectedKeys(args, FINISH_KEYS)?.let { return invalidArgumentsResponse(id, it) }
        val sessionId = requiredNonBlankString(args, "session_id").unwrapOr { return invalidArgumentsResponse(id, it) }
        val status = requiredNonBlankString(args, "status").unwrapOr { return invalidArgumentsResponse(id, it) }
        if (status !in FINISH_STATUSES) {
            return invalidArgumentsResponse(
                id,
                "status must be one of: ${FINISH_STATUSES.joinToString(", ")}",
            )
        }
        val summary = requiredNonBlankString(args, "summary").unwrapOr { return invalidArgumentsResponse(id, it) }
        val keepAppOnMain =
            optionalBoolean(args, "keep_app_on_main", default = false).unwrapOr { return invalidArgumentsResponse(id, it) }
        val reply = session.finish(sessionId, status, summary, keepAppOnMain)
        sessionFallbackReasons.remove(sessionId)
        clientSessions.values.forEach { it.remove(sessionId) }
        return sessionReplyResponse(id, reply, includeImage = false)
    }

    private fun sessionReplyResponse(
        id: Any,
        reply: SessionReply,
        includeImage: Boolean,
    ): String {
        val content = JSONArray()
        if (includeImage && !reply.imageBase64.isNullOrEmpty()) {
            content.put(
                JSONObject()
                    .put("type", "image")
                    .put("data", reply.imageBase64)
                    .put("mimeType", reply.imageMimeType ?: DEFAULT_IMAGE_MIME),
            )
        }
        content.put(
            JSONObject()
                .put("type", "text")
                .put("text", reply.jsonPayload),
        )
        val result =
            JSONObject()
                .put("content", content)
                .put("isError", !reply.ok)
        return resultResponse(id, result)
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
            )
            .toString()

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

    private fun optionalBoolean(
        args: JSONObject,
        key: String,
        default: Boolean,
    ): ArgResult<Boolean> {
        if (!args.has(key) || args.isNull(key)) return ArgResult.Ok(default)
        val raw = args.get(key) as? Boolean ?: return ArgResult.Err("'$key' must be a boolean")
        return ArgResult.Ok(raw)
    }

    private fun optionalInt(
        args: JSONObject,
        key: String,
        min: Int? = null,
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
        return ArgResult.Ok(value)
    }

    private fun buildToolsList(): JSONArray =
        JSONArray()
            .put(
                toolSpec(
                    name = TOOL_START,
                    description = "UI fallback only: start an Android UI control session when no native MCP server (mail, Telegram, omalauncher-phone, etc.), API, or CLI covers the task, or when the user explicitly asked for app UI. Returns session_id, display mode, screen size, and installed apps.",
                    properties =
                        JSONObject()
                            .put("goal", stringProp("Short task goal shown to the user.", minLength = 1))
                            .put("mode", enumProp("Display mode: auto (default), virtual, or main.", listOf("auto", "virtual", "main")))
                            .put("fallback_reason", enumProp("Why UI fallback is used instead of a native MCP/API/CLI tool.", FALLBACK_REASONS_LIST))
                            .put("fallback_detail", stringProp("Optional short note on why the native tool was unavailable or failed.", minLength = 1)),
                    required = listOf("goal"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_OBSERVE,
                    description = "Capture the current screen as a JPEG image and indexed UI tree with screenshot_path and change telemetry.",
                    properties =
                        JSONObject()
                            .put("session_id", sessionIdProp())
                            .put("grid", boolProp("Overlay a coordinate grid on the screenshot.")),
                    required = listOf("session_id"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_TAP,
                    description = "Tap an element by 1-based index, visible text, or model-space coordinates (x, y). Pass observe=true to return the updated screenshot and UI tree in the same call.",
                    properties =
                        JSONObject()
                            .put("session_id", sessionIdProp())
                            .put("index", intProp("1-based element index from the latest observation.", minimum = 1))
                            .put("text", stringProp("Visible text or content description to tap.", minLength = 1))
                            .put("x", intProp("Model-space X coordinate (requires y).", minimum = 0))
                            .put("y", intProp("Model-space Y coordinate (requires x).", minimum = 0))
                            .put("reason", stringProp("Short reason describing the tap target."))
                            .put("observe", boolProp("Capture and return the updated screenshot and UI tree right after tapping.")),
                    required = listOf("session_id"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_TYPE,
                    description = "Enter text into the focused or indexed input field, optionally submitting. Pass observe=true to return the updated screenshot and UI tree in the same call.",
                    properties =
                        JSONObject()
                            .put("session_id", sessionIdProp())
                            .put("text", stringProp("Text to enter into the input field."))
                            .put("index", intProp("Optional 1-based element index of the input field.", minimum = 1))
                            .put("submit", boolProp("Submit the input after typing."))
                            .put("observe", boolProp("Capture and return the updated screenshot and UI tree right after typing.")),
                    required = listOf("session_id", "text"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_SWIPE,
                    description = "Swipe by direction and strength, or by explicit model-space coordinates (x1, y1, x2, y2). Supports repeating up to 5 swipes via count and returning the updated screenshot/tree via observe=true.",
                    properties =
                        JSONObject()
                            .put("session_id", sessionIdProp())
                            .put("direction", enumProp("Scroll direction.", listOf("up", "down", "left", "right")))
                            .put("strength", enumProp("Swipe distance: short, medium (default), or long.", listOf("short", "medium", "long")))
                            .put("x1", intProp("Start X in model coordinates.", minimum = 0))
                            .put("y1", intProp("Start Y in model coordinates.", minimum = 0))
                            .put("x2", intProp("End X in model coordinates.", minimum = 0))
                            .put("y2", intProp("End Y in model coordinates.", minimum = 0))
                            .put("count", intProp("Repeat this swipe N times (1..5) in one step.", minimum = 1, maximum = MAX_SWIPE_COUNT))
                            .put("observe", boolProp("Capture and return the updated screenshot and UI tree after swiping.")),
                    required = listOf("session_id"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_KEY,
                    description = "Send a system navigation or keyboard key action. Pass observe=true to return the updated screenshot and UI tree in the same call.",
                    properties =
                        JSONObject()
                            .put("session_id", sessionIdProp())
                            .put("key", enumProp("Key action to perform.", listOf("back", "home", "recents", "enter", "hide_keyboard")))
                            .put("observe", boolProp("Capture and return the updated screenshot and UI tree right after the key press.")),
                    required = listOf("session_id", "key"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_OPEN,
                    description = "UI fallback: launch an Android app by package or label, or open a URL/deep link. Pass observe=true to return the initial screenshot and UI tree right after launch. Apps with common native MCP/CLI alternatives (mail, Telegram, calendar, SMS, contacts, calls) require fallback_reason if not already set in device_start.",
                    properties =
                        JSONObject()
                            .put("session_id", sessionIdProp())
                            .put("app", stringProp("Android package name or app label.", minLength = 1))
                            .put("url", stringProp("URL or deep link to open.", minLength = 1))
                            .put("fallback_reason", enumProp("Why UI fallback is used for this app instead of a native MCP/API/CLI tool.", FALLBACK_REASONS_LIST))
                            .put("fallback_detail", stringProp("Optional short note on why the native tool was unavailable or failed.", minLength = 1))
                            .put("observe", boolProp("Capture and return the screenshot and UI tree right after opening.")),
                    required = listOf("session_id"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_ASK_USER,
                    description = "Ask the user a concise question and wait up to 25 seconds for a reply.",
                    properties =
                        JSONObject()
                            .put("session_id", sessionIdProp())
                            .put("question", stringProp("Concise question to display to the user.", minLength = 1)),
                    required = listOf("session_id", "question"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_WAIT,
                    description = "Continue waiting up to 25 seconds for a pending user approval, question reply, or pause resume.",
                    properties =
                        JSONObject()
                            .put("session_id", sessionIdProp())
                            .put("wait_id", stringProp("Wait identifier from a waiting_user response.", minLength = 1)),
                    required = listOf("session_id", "wait_id"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_HOLD,
                    description = "Keep the active virtual display session alive while returning to the chat to ask the user a question or confirmation; the next device_start resumes the exact same app state.",
                    properties =
                        JSONObject()
                            .put("session_id", sessionIdProp())
                            .put("reason", stringProp("Short reason why the session is waiting for the user."))
                            .put("question", stringProp("Concise question or prompt waiting for the user in chat.")),
                    required = listOf("session_id"),
                ),
            ).put(
                toolSpec(
                    name = TOOL_FINISH,
                    description = "End the device control session, clean up the display/overlay, and return a final summary.",
                    properties =
                        JSONObject()
                            .put("session_id", sessionIdProp())
                            .put("status", enumProp("Final task outcome.", FINISH_STATUSES_LIST))
                            .put("summary", stringProp("Short user-facing summary of the outcome.", minLength = 1))
                            .put("keep_app_on_main", boolProp("Move the app to the main screen when finishing a virtual session.")),
                    required = listOf("session_id", "status", "summary"),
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

    private fun sessionIdProp(): JSONObject = stringProp("Active session id returned by device_start.", minLength = 1)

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

    private fun boolProp(description: String): JSONObject =
        JSONObject()
            .put("type", "boolean")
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

        private const val JSONRPC_VERSION = "2.0"
        private const val DEFAULT_PROTOCOL_VERSION = "2024-11-05"
        private const val SERVER_NAME = "omalauncher-device"
        private const val SERVER_VERSION = "1.0.0"
        private const val SERVER_INSTRUCTIONS =
            "UI automation fallback only. Always check and use configured native MCP servers (mail, messaging/Telegram, calendar, notes, omalauncher-phone, etc.), direct APIs, and omalauncher CLI before starting a UI session. Only use omalauncher-device when no native tool exists, the native tool failed or lacks the action, or the user explicitly asked to open or act in the app UI."
        private const val DEFAULT_IMAGE_MIME = "image/jpeg"

        private const val CODE_PARSE_ERROR = -32700
        private const val CODE_INVALID_REQUEST = -32600
        private const val CODE_METHOD_NOT_FOUND = -32601
        private const val CODE_INVALID_PARAMS = -32602

        private const val TOOL_START = "device_start"
        private const val TOOL_OBSERVE = "device_observe"
        private const val TOOL_TAP = "device_tap"
        private const val TOOL_TYPE = "device_type"
        private const val TOOL_SWIPE = "device_swipe"
        private const val TOOL_KEY = "device_key"
        private const val TOOL_OPEN = "device_open"
        private const val TOOL_ASK_USER = "device_ask_user"
        private const val TOOL_WAIT = "device_wait"
        private const val TOOL_HOLD = "device_hold"
        private const val TOOL_FINISH = "device_finish"

        private val SUPPORTED_PROTOCOL_VERSIONS = setOf("2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25")
        private val SWIPE_DIRECTIONS = setOf("up", "down", "left", "right")
        private val SWIPE_STRENGTHS = setOf("short", "medium", "long")
        private val KEY_NAMES = setOf("back", "home", "recents", "enter", "hide_keyboard")
        private val FINISH_STATUSES_LIST = listOf("done", "failed", "cancelled", "blocked", "needs_user", "timeout", "limit")
        private val FINISH_STATUSES = FINISH_STATUSES_LIST.toSet()
        private val FALLBACK_REASONS_LIST = listOf("no_native_tool", "native_tool_failed", "user_requested_ui")
        private val FALLBACK_REASONS = FALLBACK_REASONS_LIST.toSet()

        private const val ACTION_OBSERVE_SETTLE_MS = 350L
        private const val OPEN_OBSERVE_SETTLE_MS = 800L
        private const val MAX_SWIPE_COUNT = 5

        private val START_KEYS = setOf("goal", "mode", "fallback_reason", "fallback_detail")
        private val OBSERVE_KEYS = setOf("session_id", "grid")
        private val TAP_KEYS = setOf("session_id", "index", "text", "x", "y", "reason", "observe")
        private val TYPE_KEYS = setOf("session_id", "text", "index", "submit", "observe")
        private val SWIPE_KEYS = setOf("session_id", "direction", "strength", "x1", "y1", "x2", "y2", "count", "observe")
        private val KEY_KEYS = setOf("session_id", "key", "observe")
        private val OPEN_KEYS = setOf("session_id", "app", "url", "fallback_reason", "fallback_detail", "observe")
        private val ASK_USER_KEYS = setOf("session_id", "question")
        private val WAIT_KEYS = setOf("session_id", "wait_id")
        private val HOLD_KEYS = setOf("session_id", "reason", "question")
        private val FINISH_KEYS = setOf("session_id", "status", "summary", "keep_app_on_main")

        private data class NativeAlternativeMatch(
            val category: String,
            val suggestedTools: List<String>,
            val hint: String,
        )

        private const val FALLBACK_RETRY_HINT =
            "Check configured native MCP servers, APIs, or omalauncher-phone first. If no native tool is available, it failed, or the user explicitly asked to open this app on screen, retry device_open (or device_start) with fallback_reason set to no_native_tool, native_tool_failed, or user_requested_ui."

        private val MAIL_TARGETS =
            setOf(
                "com.google.android.gm",
                "ru.yandex.mail",
                "com.microsoft.office.outlook",
                "com.fsck.k9",
                "com.samsung.android.email.provider",
                "me.proton.android.mail",
                "ch.protonmail.android",
                "ru.mail.mailapp",
                "com.yahoo.mobile.client.android.mail",
                "com.readdle.spark",
                "net.thunderbird.android",
                "gmail",
                "mail",
                "email",
                "outlook",
                "proton mail",
                "protonmail",
                "spark",
                "thunderbird",
                "k-9 mail",
                "почта",
                "яндекс почта",
                "яндекс.почта",
            )

        private val TELEGRAM_TARGETS =
            setOf(
                "org.telegram.messenger",
                "org.telegram.messenger.web",
                "org.thunderdog.challegram",
                "tw.nekomimi.nekogram",
                "app.nicegram",
                "uz.unnarsx.cherrygram",
                "org.telegram.plus",
                "com.ayugram.android",
                "com.radolyn.ayugram",
                "telegram",
                "telegram x",
                "nekogram",
                "nicegram",
                "cherrygram",
                "ayugram",
                "телеграм",
                "телеграмм",
            )

        private val CALENDAR_TARGETS =
            setOf(
                "com.google.android.calendar",
                "com.samsung.android.calendar",
                "ru.yandex.calendar",
                "com.android.calendar",
                "org.sufficientlysecure.calendar",
                "calendar",
                "google calendar",
                "календарь",
                "яндекс календарь",
            )

        private val SMS_TARGETS =
            setOf(
                "com.google.android.apps.messaging",
                "com.samsung.android.messaging",
                "com.android.mms",
                "messages",
                "sms",
                "сообщения",
                "смс",
            )

        private val CONTACTS_TARGETS =
            setOf(
                "com.google.android.contacts",
                "com.samsung.android.app.contacts",
                "com.android.contacts",
                "contacts",
                "контакты",
            )

        private val CALLS_TARGETS =
            setOf(
                "com.google.android.dialer",
                "com.samsung.android.dialer",
                "com.android.dialer",
                "phone",
                "dialer",
                "телефон",
                "звонки",
            )

        private fun matchNativeAlternative(rawApp: String): NativeAlternativeMatch? {
            val normalized = rawApp.trim().lowercase()
            return when (normalized) {
                in MAIL_TARGETS ->
                    NativeAlternativeMatch(
                        category = "mail",
                        suggestedTools = listOf("configured mail/Gmail/IMAP MCP server", "direct mail API"),
                        hint = FALLBACK_RETRY_HINT,
                    )
                in TELEGRAM_TARGETS ->
                    NativeAlternativeMatch(
                        category = "telegram",
                        suggestedTools = listOf("configured Telegram MCP server", "Telegram Bot/MTProto API"),
                        hint = FALLBACK_RETRY_HINT,
                    )
                in CALENDAR_TARGETS ->
                    NativeAlternativeMatch(
                        category = "calendar",
                        suggestedTools = listOf("omalauncher-phone:phone_calendar_list", "omalauncher-phone:phone_calendar_add", "configured Calendar MCP server"),
                        hint = FALLBACK_RETRY_HINT,
                    )
                in SMS_TARGETS ->
                    NativeAlternativeMatch(
                        category = "sms",
                        suggestedTools = listOf("omalauncher-phone:phone_sms_list", "omalauncher-phone:phone_sms_send"),
                        hint = FALLBACK_RETRY_HINT,
                    )
                in CONTACTS_TARGETS ->
                    NativeAlternativeMatch(
                        category = "contacts",
                        suggestedTools = listOf("omalauncher-phone:phone_contacts_search"),
                        hint = FALLBACK_RETRY_HINT,
                    )
                in CALLS_TARGETS ->
                    NativeAlternativeMatch(
                        category = "calls",
                        suggestedTools = listOf("omalauncher-phone:phone_calls_list", "omalauncher-phone:phone_call_dial"),
                        hint = FALLBACK_RETRY_HINT,
                    )
                else -> null
            }
        }

        private fun extractSessionId(jsonPayload: String): String? =
            runCatching { JSONObject(jsonPayload).optString("session_id").takeIf { it.isNotBlank() } }.getOrNull()

        private val MIN_INT_BIG: BigInteger = BigInteger.valueOf(Int.MIN_VALUE.toLong())
        private val MAX_INT_BIG: BigInteger = BigInteger.valueOf(Int.MAX_VALUE.toLong())
    }
}
