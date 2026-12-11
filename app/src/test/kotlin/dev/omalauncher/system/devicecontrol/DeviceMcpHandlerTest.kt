package dev.omalauncher.system.devicecontrol

import dev.omalauncher.linux.PhoneBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class DeviceMcpHandlerTest {
    private class FakeDispatcher : DeviceMcpDispatcher {
        val calls = mutableListOf<String>()
        val closedPids = mutableListOf<String>()
        var lastStart: Triple<String, String, DisplayMode>? = null
        var lastObserve: Pair<String, Boolean>? = null
        var lastTap: TapCall? = null
        var lastType: TypeCall? = null
        var lastSwipe: SwipeCall? = null
        var lastKey: Pair<String, String>? = null
        var lastOpen: Triple<String, String?, String?>? = null
        var lastAskUser: Pair<String, String>? = null
        var lastWait: Pair<String, String>? = null
        var lastHold: Triple<String, String?, String?>? = null
        var lastFinish: FinishCall? = null
        val attachedHeld = mutableListOf<Pair<String, String>>()

        var nextObserveReply: SessionReply =
            SessionReply(
                ok = true,
                jsonPayload =
                    JSONObject()
                        .put("status", "ok")
                        .put("session_id", "s1")
                        .put("screenshot_path", "/run/user/0/phone/shots/obs-1.jpg")
                        .toString(),
                imageBase64 = "aGVsbG8=",
                imageMimeType = "image/jpeg",
            )
        var nextTapReply: SessionReply =
            SessionReply(ok = true, jsonPayload = JSONObject().put("status", "ok").toString())
        var nextAskReply: SessionReply =
            SessionReply(ok = true, jsonPayload = JSONObject().put("status", "ok").toString())
        var nextWaitReply: SessionReply =
            SessionReply(ok = true, jsonPayload = JSONObject().put("status", "ok").toString())

        data class TapCall(
            val sessionId: String,
            val index: Int?,
            val text: String?,
            val x: Int?,
            val y: Int?,
            val reason: String?,
        )

        data class TypeCall(
            val sessionId: String,
            val text: String,
            val index: Int?,
            val submit: Boolean,
        )

        data class SwipeCall(
            val sessionId: String,
            val direction: String?,
            val strength: String?,
            val coords: List<Int>?,
            val count: Int = 1,
        )

        data class FinishCall(
            val sessionId: String,
            val status: String,
            val summary: String,
            val keepAppOnMain: Boolean,
        )

        override suspend fun start(
            clientPid: String,
            goal: String,
            requestedMode: DisplayMode,
        ): SessionReply {
            calls += "start"
            lastStart = Triple(clientPid, goal, requestedMode)
            return SessionReply(
                ok = true,
                jsonPayload = JSONObject().put("status", "ok").put("session_id", "s1").toString(),
            )
        }

        override suspend fun observe(
            sessionId: String,
            forceGrid: Boolean,
        ): SessionReply {
            calls += "observe"
            lastObserve = sessionId to forceGrid
            return nextObserveReply
        }

        override suspend fun tap(
            sessionId: String,
            index: Int?,
            text: String?,
            x: Int?,
            y: Int?,
            reason: String?,
        ): SessionReply {
            calls += "tap"
            lastTap = TapCall(sessionId, index, text, x, y, reason)
            return nextTapReply
        }

        override suspend fun type(
            sessionId: String,
            text: String,
            index: Int?,
            submit: Boolean,
        ): SessionReply {
            calls += "type"
            lastType = TypeCall(sessionId, text, index, submit)
            return SessionReply(ok = true, jsonPayload = JSONObject().put("status", "ok").toString())
        }

        override suspend fun swipe(
            sessionId: String,
            direction: String?,
            strength: String?,
            coords: IntArray?,
        ): SessionReply {
            calls += "swipe"
            lastSwipe = SwipeCall(sessionId, direction, strength, coords?.toList(), 1)
            return SessionReply(ok = true, jsonPayload = JSONObject().put("status", "ok").put("summary", "swiped").toString())
        }

        override suspend fun swipe(
            sessionId: String,
            direction: String?,
            strength: String?,
            coords: IntArray?,
            count: Int,
        ): SessionReply {
            calls += "swipe"
            lastSwipe = SwipeCall(sessionId, direction, strength, coords?.toList(), count)
            return SessionReply(
                ok = true,
                jsonPayload =
                    JSONObject()
                        .put("status", "ok")
                        .put("summary", "swiped (${count}x)")
                        .put("swipes_performed", count)
                        .toString(),
            )
        }

        override suspend fun key(
            sessionId: String,
            key: String,
        ): SessionReply {
            calls += "key"
            lastKey = sessionId to key
            return SessionReply(ok = true, jsonPayload = JSONObject().put("status", "ok").toString())
        }

        override suspend fun open(
            sessionId: String,
            app: String?,
            url: String?,
        ): SessionReply {
            calls += "open"
            lastOpen = Triple(sessionId, app, url)
            return SessionReply(ok = true, jsonPayload = JSONObject().put("status", "ok").toString())
        }

        override suspend fun askUser(
            sessionId: String,
            question: String,
        ): SessionReply {
            calls += "askUser"
            lastAskUser = sessionId to question
            return nextAskReply
        }

        override suspend fun waitForUser(
            sessionId: String,
            waitId: String,
        ): SessionReply {
            calls += "waitForUser"
            lastWait = sessionId to waitId
            return nextWaitReply
        }

        override suspend fun hold(
            sessionId: String,
            reason: String?,
            question: String?,
        ): SessionReply {
            calls += "hold"
            lastHold = Triple(sessionId, reason, question)
            return SessionReply(ok = true, jsonPayload = JSONObject().put("status", "held").put("session_id", sessionId).toString())
        }

        override fun attachClientIfHeld(
            sessionId: String,
            clientPid: String,
        ) {
            attachedHeld += sessionId to clientPid
        }

        override suspend fun finish(
            sessionId: String,
            status: String,
            summary: String,
            keepAppOnMain: Boolean,
        ): SessionReply {
            calls += "finish"
            lastFinish = FinishCall(sessionId, status, summary, keepAppOnMain)
            return SessionReply(ok = true, jsonPayload = JSONObject().put("status", "ok").toString())
        }

        override suspend fun onClientClosed(clientPid: String) {
            closedPids += clientPid
        }
    }

    private class FakeControlHost(
        override val available: Boolean,
        private val handler: DeviceMcpHandler,
    ) : DeviceControlHost {
        override val state: StateFlow<DeviceSessionUiState> = MutableStateFlow(DeviceSessionUiState())
        val received = mutableListOf<Triple<String, String, Boolean>>()
        val closed = mutableListOf<String>()

        override suspend fun handleMcp(
            clientPid: String,
            rawJson: String,
            readOnly: Boolean,
        ): String? {
            received += Triple(clientPid, rawJson, readOnly)
            return handler.handleLine(clientPid, rawJson, readOnly)
        }

        override suspend fun handleMcpClose(clientPid: String) {
            closed += clientPid
            handler.handleClose(clientPid)
        }

        override fun cancelActiveSession() = Unit

        override fun openViewer() = Unit

        override suspend fun runDiagnostic(): DiagnosticResult = DiagnosticResult(true, "ok", "")
    }

    @Test
    fun initializeAndToolsListExposeExactTenStrictTools() =
        runBlocking {
            val handler = DeviceMcpHandler(FakeDispatcher())

            val initDefault =
                JSONObject(
                    handler.handleLine(
                        "10",
                        """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}""",
                        readOnly = false,
                    )!!,
                )
            assertEquals("2.0", initDefault.getString("jsonrpc"))
            assertEquals(1, initDefault.get("id"))
            val initResult = initDefault.getJSONObject("result")
            assertEquals("2024-11-05", initResult.getString("protocolVersion"))
            assertTrue(initResult.getJSONObject("capabilities").has("tools"))
            assertEquals("omalauncher-device", initResult.getJSONObject("serverInfo").getString("name"))
            assertEquals("1.0.0", initResult.getJSONObject("serverInfo").getString("version"))
            assertTrue(initResult.getString("instructions").contains("omalauncher-phone"))
            assertTrue(initResult.getString("instructions").contains("fallback"))

            val initSupported =
                JSONObject(
                    handler.handleLine(
                        "10",
                        """{"jsonrpc":"2.0","id":"init-2","method":"initialize","params":{"protocolVersion":"2025-03-26"}}""",
                        readOnly = false,
                    )!!,
                )
            assertEquals("init-2", initSupported.get("id"))
            assertEquals("2025-03-26", initSupported.getJSONObject("result").getString("protocolVersion"))

            val initUnsupported =
                JSONObject(
                    handler.handleLine(
                        "10",
                        """{"jsonrpc":"2.0","id":3,"method":"initialize","params":{"protocolVersion":"1999-01-01"}}""",
                        readOnly = false,
                    )!!,
                )
            assertEquals("2024-11-05", initUnsupported.getJSONObject("result").getString("protocolVersion"))

            val ping =
                JSONObject(
                    handler.handleLine("10", """{"jsonrpc":"2.0","id":4,"method":"ping"}""", readOnly = false)!!,
                )
            assertEquals(0, ping.getJSONObject("result").length())

            val listResp =
                JSONObject(
                    handler.handleLine("10", """{"jsonrpc":"2.0","id":2,"method":"tools/list"}""", readOnly = false)!!,
                )
            val tools = listResp.getJSONObject("result").getJSONArray("tools")
            assertEquals(11, tools.length())
            val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }
            assertEquals(
                listOf(
                    "device_start",
                    "device_observe",
                    "device_tap",
                    "device_type",
                    "device_swipe",
                    "device_key",
                    "device_open",
                    "device_ask_user",
                    "device_wait",
                    "device_hold",
                    "device_finish",
                ),
                names,
            )
            for (i in 0 until tools.length()) {
                val tool = tools.getJSONObject(i)
                assertTrue(tool.getString("description").isNotBlank())
                val schema = tool.getJSONObject("inputSchema")
                assertEquals("object", schema.getString("type"))
                assertFalse(schema.getBoolean("additionalProperties"))
                assertTrue(schema.getJSONObject("properties").length() >= 1)
                assertTrue(schema.getJSONArray("required").length() >= 1)
            }
        }

    @Test
    fun notificationsAndBlankLinesReturnNullAndIdsPreserveJsonType() =
        runBlocking {
            val handler = DeviceMcpHandler(FakeDispatcher())

            assertNull(handler.handleLine("10", "", readOnly = false))
            assertNull(handler.handleLine("10", "   \t  ", readOnly = false))
            assertNull(
                handler.handleLine("10", """{"jsonrpc":"2.0","method":"notifications/initialized"}""", readOnly = false),
            )
            assertNull(
                handler.handleLine(
                    "10",
                    """{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":5}}""",
                    readOnly = false,
                ),
            )

            val intIdResp = handler.handleLine("10", """{"jsonrpc":"2.0","id":42,"method":"ping"}""", readOnly = false)!!
            assertEquals(42, JSONObject(intIdResp).get("id"))

            val longIdResp =
                handler.handleLine("10", """{"jsonrpc":"2.0","id":9007199254740993,"method":"ping"}""", readOnly = false)!!
            assertEquals(9007199254740993L, JSONObject(longIdResp).get("id"))

            val strIdResp =
                handler.handleLine("10", """{"jsonrpc":"2.0","id":"req-99","method":"ping"}""", readOnly = false)!!
            assertEquals("req-99", JSONObject(strIdResp).get("id"))

            val nullIdResp =
                JSONObject(
                    handler.handleLine("10", """{"jsonrpc":"2.0","id":null,"method":"ping"}""", readOnly = false)!!,
                )
            assertTrue(nullIdResp.has("id"))
            assertTrue(nullIdResp.isNull("id"))
            assertEquals(0, nullIdResp.getJSONObject("result").length())
        }

    @Test
    fun malformedJsonAndUnknownMethodsReturnJsonRpcErrors() =
        runBlocking {
            val handler = DeviceMcpHandler(FakeDispatcher())

            val parseErr = JSONObject(handler.handleLine("10", "{bad json", readOnly = false)!!)
            assertEquals(-32700, parseErr.getJSONObject("error").getInt("code"))
            assertTrue(parseErr.isNull("id"))

            val trailingErr =
                JSONObject(handler.handleLine("10", """{"jsonrpc":"2.0","id":1,"method":"ping"} junk""", readOnly = false)!!)
            assertEquals(-32700, trailingErr.getJSONObject("error").getInt("code"))

            val nonObjErr = JSONObject(handler.handleLine("10", "[1,2,3]", readOnly = false)!!)
            assertEquals(-32600, nonObjErr.getJSONObject("error").getInt("code"))

            val missingMethod = JSONObject(handler.handleLine("10", """{"jsonrpc":"2.0","id":7}""", readOnly = false)!!)
            assertEquals(-32600, missingMethod.getJSONObject("error").getInt("code"))
            assertEquals(7, missingMethod.get("id"))

            val emptyObj = JSONObject(handler.handleLine("10", "{}", readOnly = false)!!)
            assertEquals(-32600, emptyObj.getJSONObject("error").getInt("code"))
            assertTrue(emptyObj.isNull("id"))

            val versionOnlyObj = JSONObject(handler.handleLine("10", """{"jsonrpc":"2.0"}""", readOnly = false)!!)
            assertEquals(-32600, versionOnlyObj.getJSONObject("error").getInt("code"))
            assertTrue(versionOnlyObj.isNull("id"))

            val overflowId = JSONObject(handler.handleLine("10", """{"jsonrpc":"2.0","id":1e400,"method":"ping"}""", readOnly = false)!!)
            assertEquals(-32600, overflowId.getJSONObject("error").getInt("code"))
            assertTrue(overflowId.isNull("id"))

            assertNull(DeviceMcpHandler.normalizeId(Double.NaN))
            assertNull(DeviceMcpHandler.normalizeId(Double.POSITIVE_INFINITY))
            assertNull(DeviceMcpHandler.normalizeId(Double.NEGATIVE_INFINITY))
            assertNull(DeviceMcpHandler.normalizeId(Float.NaN))
            assertNull(DeviceMcpHandler.normalizeId(Float.POSITIVE_INFINITY))
            assertNull(DeviceMcpHandler.normalizeId(true))
            assertEquals(1.5, DeviceMcpHandler.normalizeId(1.5))

            val unknownMethod =
                JSONObject(handler.handleLine("10", """{"jsonrpc":"2.0","id":"u1","method":"resources/list"}""", readOnly = false)!!)
            assertEquals(-32601, unknownMethod.getJSONObject("error").getInt("code"))
            assertEquals("u1", unknownMethod.get("id"))

            val badCallParams =
                JSONObject(handler.handleLine("10", """{"jsonrpc":"2.0","id":8,"method":"tools/call","params":"nope"}""", readOnly = false)!!)
            assertEquals(-32602, badCallParams.getJSONObject("error").getInt("code"))
        }

    @Test
    fun observeReturnsBothImageBlockAndScreenshotPathText() =
        runBlocking {
            val dispatcher = FakeDispatcher()
            val handler = DeviceMcpHandler(dispatcher)

            val resp =
                JSONObject(
                    handler.handleLine(
                        "10",
                        """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"device_observe","arguments":{"session_id":"s1","grid":true}}}""",
                        readOnly = false,
                    )!!,
                )
            assertEquals("s1" to true, dispatcher.lastObserve)
            val result = resp.getJSONObject("result")
            assertFalse(result.getBoolean("isError"))
            val content = result.getJSONArray("content")
            assertEquals(2, content.length())
            assertEquals("image", content.getJSONObject(0).getString("type"))
            assertEquals("image/jpeg", content.getJSONObject(0).getString("mimeType"))
            assertEquals("aGVsbG8=", content.getJSONObject(0).getString("data"))
            assertEquals("text", content.getJSONObject(1).getString("type"))
            assertTrue(content.getJSONObject(1).getString("text").contains("screenshot_path"))

            dispatcher.nextObserveReply =
                SessionReply(
                    ok = false,
                    jsonPayload = JSONObject().put("status", "secure_black_frame").toString(),
                    imageBase64 = null,
                    imageMimeType = null,
                )
            val blackFrame =
                JSONObject(
                    handler.handleLine(
                        "10",
                        """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"device_observe","arguments":{"session_id":"s1"}}}""",
                        readOnly = false,
                    )!!,
                )
            val blackResult = blackFrame.getJSONObject("result")
            assertTrue(blackResult.getBoolean("isError"))
            val blackContent = blackResult.getJSONArray("content")
            assertEquals(1, blackContent.length())
            assertEquals("text", blackContent.getJSONObject(0).getString("type"))
            assertTrue(blackContent.getJSONObject(0).getString("text").contains("secure_black_frame"))
        }

    @Test
    fun readOnlyFlagRefusesEveryToolCallWithoutInvokingSession() =
        runBlocking {
            val dispatcher = FakeDispatcher()
            val handler = DeviceMcpHandler(dispatcher)

            val initResp =
                JSONObject(
                    handler.handleLine(
                        "10",
                        """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}""",
                        readOnly = true,
                    )!!,
                )
            assertTrue(initResp.has("result"))

            val toolCalls =
                listOf(
                    "device_start" to JSONObject().put("goal", "open samokat"),
                    "device_observe" to JSONObject().put("session_id", "s1"),
                    "device_tap" to JSONObject().put("session_id", "s1").put("index", 1),
                    "device_type" to JSONObject().put("session_id", "s1").put("text", "milk"),
                    "device_swipe" to JSONObject().put("session_id", "s1").put("direction", "down"),
                    "device_key" to JSONObject().put("session_id", "s1").put("key", "back"),
                    "device_open" to JSONObject().put("session_id", "s1").put("app", "com.android.settings"),
                    "device_ask_user" to JSONObject().put("session_id", "s1").put("question", "which card?"),
                    "device_wait" to JSONObject().put("session_id", "s1").put("wait_id", "w-1-1"),
                    "device_finish" to JSONObject().put("session_id", "s1").put("status", "done").put("summary", "ok"),
                )
            toolCalls.forEachIndexed { idx, (name, args) ->
                val req =
                    JSONObject()
                        .put("jsonrpc", "2.0")
                        .put("id", idx + 10)
                        .put("method", "tools/call")
                        .put("params", JSONObject().put("name", name).put("arguments", args))
                val resp = JSONObject(handler.handleLine("10", req.toString(), readOnly = true)!!)
                val result = resp.getJSONObject("result")
                assertTrue(result.getBoolean("isError"))
                val payload = JSONObject(result.getJSONArray("content").getJSONObject(0).getString("text"))
                assertEquals("error", payload.getString("status"))
                assertEquals("read_only_sandbox", payload.getString("error"))
            }
            assertTrue(dispatcher.calls.isEmpty())
        }

    @Test
    fun allTenToolsDispatchAndWaitingUserIsNotAnError() =
        runBlocking {
            val dispatcher = FakeDispatcher()
            val handler = DeviceMcpHandler(dispatcher)

            suspend fun callTool(
                name: String,
                args: JSONObject,
                pid: String = "42",
            ): JSONObject {
                val req =
                    JSONObject()
                        .put("jsonrpc", "2.0")
                        .put("id", 1)
                        .put("method", "tools/call")
                        .put("params", JSONObject().put("name", name).put("arguments", args))
                return JSONObject(handler.handleLine(pid, req.toString(), readOnly = false)!!)
            }

            val startResp = callTool("device_start", JSONObject().put("goal", "открыть Самокат").put("mode", "virtual"), pid = "77")
            assertFalse(startResp.getJSONObject("result").getBoolean("isError"))
            assertEquals(Triple("77", "открыть Самокат", DisplayMode.Virtual), dispatcher.lastStart)

            callTool("device_start", JSONObject().put("goal", "check"))
            assertEquals(DisplayMode.Auto, dispatcher.lastStart?.third)

            callTool("device_start", JSONObject().put("goal", "check").put("mode", "main"))
            assertEquals(DisplayMode.Main, dispatcher.lastStart?.third)

            dispatcher.nextTapReply =
                SessionReply(
                    ok = true,
                    jsonPayload =
                        JSONObject()
                            .put("status", "waiting_user")
                            .put("session_id", "s1")
                            .put("wait_id", "w-1-1")
                            .put("reason", "approval")
                            .toString(),
                )
            val tapResp =
                callTool(
                    "device_tap",
                    JSONObject().put("session_id", "s1").put("text", "Оплатить").put("reason", "confirm order"),
                )
            assertFalse(tapResp.getJSONObject("result").getBoolean("isError"))
            assertEquals(FakeDispatcher.TapCall("s1", null, "Оплатить", null, null, "confirm order"), dispatcher.lastTap)
            val tapBody = JSONObject(tapResp.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text"))
            assertEquals("waiting_user", tapBody.getString("status"))

            callTool("device_tap", JSONObject().put("session_id", "s1").put("x", 120).put("y", 340))
            assertEquals(FakeDispatcher.TapCall("s1", null, null, 120, 340, null), dispatcher.lastTap)

            callTool("device_type", JSONObject().put("session_id", "s1").put("text", "молоко").put("index", 2).put("submit", true))
            assertEquals(FakeDispatcher.TypeCall("s1", "молоко", 2, true), dispatcher.lastType)

            callTool("device_type", JSONObject().put("session_id", "s1").put("text", ""))
            assertEquals(FakeDispatcher.TypeCall("s1", "", null, false), dispatcher.lastType)

            callTool("device_swipe", JSONObject().put("session_id", "s1").put("direction", "down").put("strength", "long"))
            assertEquals(FakeDispatcher.SwipeCall("s1", "down", "long", null), dispatcher.lastSwipe)

            callTool(
                "device_swipe",
                JSONObject().put("session_id", "s1").put("x1", 10).put("y1", 200).put("x2", 10).put("y2", 50),
            )
            assertEquals(FakeDispatcher.SwipeCall("s1", null, null, listOf(10, 200, 10, 50)), dispatcher.lastSwipe)

            callTool("device_key", JSONObject().put("session_id", "s1").put("key", "hide_keyboard"))
            assertEquals("s1" to "hide_keyboard", dispatcher.lastKey)

            callTool("device_open", JSONObject().put("session_id", "s1").put("app", "com.android.settings"))
            assertEquals(Triple("s1", "com.android.settings", null), dispatcher.lastOpen)

            callTool("device_open", JSONObject().put("session_id", "s1").put("url", "https://example.com"))
            assertEquals(Triple("s1", null, "https://example.com"), dispatcher.lastOpen)

            callTool("device_ask_user", JSONObject().put("session_id", "s1").put("question", "Какой адрес?"))
            assertEquals("s1" to "Какой адрес?", dispatcher.lastAskUser)

            callTool("device_wait", JSONObject().put("session_id", "s1").put("wait_id", "w-1-1"))
            assertEquals("s1" to "w-1-1", dispatcher.lastWait)

            callTool(
                "device_hold",
                JSONObject()
                    .put("session_id", "s1")
                    .put("reason", "clarify_choice")
                    .put("question", "Какое молоко взять?"),
            )
            assertEquals(Triple("s1", "clarify_choice", "Какое молоко взять?"), dispatcher.lastHold)

            callTool(
                "device_finish",
                JSONObject()
                    .put("session_id", "s1")
                    .put("status", "done")
                    .put("summary", "Товар в корзине")
                    .put("keep_app_on_main", true),
            )
            assertEquals(FakeDispatcher.FinishCall("s1", "done", "Товар в корзине", true), dispatcher.lastFinish)

            handler.handleClose("77")
            assertEquals(listOf("77"), dispatcher.closedPids)
        }

    @Test
    fun invalidArgumentsAndUnknownToolsReturnIsErrorWithoutCallingDispatcher() =
        runBlocking {
            val dispatcher = FakeDispatcher()
            val handler = DeviceMcpHandler(dispatcher)

            suspend fun assertToolError(
                name: String,
                arguments: Any?,
            ) {
                val params = JSONObject().put("name", name)
                if (arguments != null) params.put("arguments", arguments)
                val req = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call").put("params", params)
                val resp = JSONObject(handler.handleLine("10", req.toString(), readOnly = false)!!)
                val result = resp.getJSONObject("result")
                assertTrue("expected isError for $name($arguments)", result.getBoolean("isError"))
            }

            assertToolError("device_nope", JSONObject())
            assertToolError("device_start", "not-an-object")
            assertToolError("device_start", JSONObject())
            assertToolError("device_start", JSONObject().put("goal", "   "))
            assertToolError("device_start", JSONObject().put("goal", "ok").put("mode", "tablet"))
            assertToolError("device_start", JSONObject().put("goal", "ok").put("extra", 1))
            assertToolError("device_observe", JSONObject())
            assertToolError("device_observe", JSONObject().put("session_id", "s1").put("grid", "yes"))
            assertToolError("device_tap", JSONObject().put("session_id", "s1"))
            assertToolError("device_tap", JSONObject().put("session_id", "s1").put("index", 0))
            assertToolError("device_tap", JSONObject().put("session_id", "s1").put("index", "1"))
            assertToolError("device_tap", JSONObject().put("session_id", "s1").put("x", 10))
            assertToolError("device_tap", JSONObject().put("session_id", "s1").put("x", 10.5).put("y", 20))
            assertToolError("device_type", JSONObject().put("session_id", "s1"))
            assertToolError("device_type", JSONObject().put("session_id", "s1").put("text", 123))
            assertToolError("device_type", JSONObject().put("session_id", "s1").put("text", "a").put("submit", "yes"))
            assertToolError("device_swipe", JSONObject().put("session_id", "s1"))
            assertToolError("device_swipe", JSONObject().put("session_id", "s1").put("direction", "diagonal"))
            assertToolError("device_swipe", JSONObject().put("session_id", "s1").put("direction", "down").put("strength", "max"))
            assertToolError("device_swipe", JSONObject().put("session_id", "s1").put("x1", 1).put("y1", 2))
            assertToolError(
                "device_swipe",
                JSONObject()
                    .put("session_id", "s1")
                    .put("direction", "down")
                    .put("x1", 1)
                    .put("y1", 2)
                    .put("x2", 3)
                    .put("y2", 4),
            )
            assertToolError("device_key", JSONObject().put("session_id", "s1"))
            assertToolError("device_key", JSONObject().put("session_id", "s1").put("key", "power"))
            assertToolError("device_open", JSONObject().put("session_id", "s1"))
            assertToolError("device_ask_user", JSONObject().put("session_id", "s1").put("question", "  "))
            assertToolError("device_wait", JSONObject().put("session_id", "s1"))
            assertToolError("device_finish", JSONObject().put("session_id", "s1").put("status", "done"))
            assertToolError(
                "device_finish",
                JSONObject().put("session_id", "s1").put("status", "bogus").put("summary", "sum"),
            )

            assertTrue(dispatcher.calls.isEmpty())
        }

    @Test
    fun phoneBridgeDeviceMcpRoutingHandlesAvailabilityNotificationsRawJsonAndClose() =
        runBlocking {
            val dispatcher = FakeDispatcher()
            val handler = DeviceMcpHandler(dispatcher)
            val availableHost = FakeControlHost(available = true, handler = handler)
            val unavailableHost = FakeControlHost(available = false, handler = handler)

            assertFalse(PhoneBridge.shouldInstallDeviceMcp(null))
            assertFalse(PhoneBridge.shouldInstallDeviceMcp(unavailableHost))
            assertTrue(PhoneBridge.shouldInstallDeviceMcp(availableHost))

            assertTrue(
                PhoneBridge.handleDeviceMcp(null, listOf("10", "0", """{"jsonrpc":"2.0","id":1,"method":"ping"}""")) is PhoneBridge.Answer.Denied,
            )
            assertTrue(
                PhoneBridge.handleDeviceMcp(
                    unavailableHost,
                    listOf("10", "0", """{"jsonrpc":"2.0","id":1,"method":"ping"}"""),
                ) is PhoneBridge.Answer.Denied,
            )
            assertTrue(PhoneBridge.handleDeviceMcp(availableHost, listOf("10", "0")) is PhoneBridge.Answer.Usage)

            val pingAns =
                PhoneBridge.handleDeviceMcp(
                    availableHost,
                    listOf("10", "0", """{"jsonrpc":"2.0","id":1,"method":"ping"}"""),
                )
            assertTrue(pingAns.text.startsWith("ok\n"))
            val rawLine = pingAns.text.substringAfter('\n')
            assertEquals(1, JSONObject(rawLine).get("id"))
            assertTrue(JSONObject(rawLine).has("result"))

            val notifAns =
                PhoneBridge.handleDeviceMcp(
                    availableHost,
                    listOf("10", "0", """{"jsonrpc":"2.0","method":"notifications/initialized"}"""),
                )
            assertEquals("ok", notifAns.text)

            val readOnlyAns =
                PhoneBridge.handleDeviceMcp(
                    availableHost,
                    listOf(
                        "10",
                        "1",
                        """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"device_start","arguments":{"goal":"open"}}}""",
                    ),
                )
            val readOnlyJson = JSONObject(readOnlyAns.text.substringAfter('\n'))
            assertTrue(readOnlyJson.getJSONObject("result").getBoolean("isError"))
            assertTrue(dispatcher.calls.isEmpty())

            val closeAns = PhoneBridge.handleDeviceMcpClose(availableHost, listOf("10"))
            assertEquals("ok", closeAns.text)
            assertEquals(listOf("10"), availableHost.closed)
            assertEquals(listOf("10"), dispatcher.closedPids)

            val closeUnavailable = PhoneBridge.handleDeviceMcpClose(unavailableHost, listOf("10"))
            assertEquals("ok", closeUnavailable.text)
        }

    @Test
    fun bashShimBridgesJsonRpcSuppressesNotificationStdoutAndSendsSingleClose() {
        val script = File("src/main/assets/omalauncher-device-mcp.sh")
        assertTrue("missing script at ${script.absolutePath}", script.isFile)
        val inbox = Files.createTempDirectory("omalauncher-mcp-shim-test").toFile()
        val dispatcher = FakeDispatcher()
        val handler = DeviceMcpHandler(dispatcher)
        val host = FakeControlHost(available = true, handler = handler)
        val stop = AtomicBoolean(false)
        val seenRequests = CopyOnWriteArrayList<List<String>>()
        val bridgeThread =
            Thread {
                while (!stop.get()) {
                    val reqs = inbox.listFiles { _, name -> name.endsWith(".req") }.orEmpty().sortedBy { it.name }
                    for (req in reqs) {
                        val id = req.name.removeSuffix(".req")
                        val ack = File(inbox, "$id.ack")
                        ack.createNewFile()
                        val raw = runCatching { req.readText() }.getOrNull()
                        req.delete()
                        if (raw == null) continue
                        val parts = raw.removeSuffix("\u0000").split('\u0000')
                        seenRequests += parts
                        val ans =
                            runBlocking {
                                when (parts.firstOrNull()) {
                                    "device-mcp" -> PhoneBridge.handleDeviceMcp(host, parts.drop(1))
                                    "device-mcp-close" -> PhoneBridge.handleDeviceMcpClose(host, parts.drop(1))
                                    else -> PhoneBridge.Answer.Usage("unknown")
                                }
                            }
                        if (ack.exists()) {
                            val tmp = File(inbox, "$id.done.tmp")
                            tmp.writeText(ans.text + "\n")
                            tmp.renameTo(File(inbox, "$id.done"))
                        }
                    }
                    Thread.sleep(5)
                }
            }
        bridgeThread.isDaemon = true
        bridgeThread.start()
        try {
            val pb = ProcessBuilder("/bin/bash", script.absolutePath)
            pb.environment()["OMALAUNCHER_INBOX"] = inbox.absolutePath
            pb.environment()["OMALAUNCHER_DEVICE_READONLY"] = "0"
            val proc = pb.start()
            proc.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write("\n")
                writer.write("   \t  \n")
                writer.write("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}""" + "\n")
                writer.write("""{"jsonrpc":"2.0","method":"notifications/initialized"}""" + "\n")
                writer.write(
                    """{"jsonrpc":"2.0","id":"ru-1","method":"tools/call","params":{"name":"device_start","arguments":{"goal":"открыть Самокат"}}}""" + "\n",
                )
                writer.flush()
            }
            val stdout = proc.inputStream.bufferedReader(Charsets.UTF_8).readText()
            val stderr = proc.errorStream.bufferedReader(Charsets.UTF_8).readText()
            assertTrue("shim hung: stderr=$stderr", proc.waitFor(10, TimeUnit.SECONDS))
            assertEquals("stderr=$stderr", 0, proc.exitValue())
            val lines = stdout.lines().filter { it.isNotEmpty() }
            assertEquals("stdout=$stdout", 2, lines.size)
            assertEquals("omalauncher-device", JSONObject(lines[0]).getJSONObject("result").getJSONObject("serverInfo").getString("name"))
            val startJson = JSONObject(lines[1])
            assertEquals("ru-1", startJson.get("id"))
            assertFalse(startJson.getJSONObject("result").getBoolean("isError"))
            assertEquals("открыть Самокат", dispatcher.lastStart?.second)

            val closeCalls = seenRequests.filter { it.firstOrNull() == "device-mcp-close" }
            assertEquals("expected exactly one close call, got $closeCalls", 1, closeCalls.size)
            assertEquals(1, host.closed.size)
            assertEquals(closeCalls[0][1], host.closed[0])
        } finally {
            stop.set(true)
            bridgeThread.join(2_000)
            inbox.deleteRecursively()
        }
    }

    @Test
    fun bashShimPropagatesReadOnlyAndHandlesSigtermWithSingleClose() {
        val script = File("src/main/assets/omalauncher-device-mcp.sh")
        val inbox = Files.createTempDirectory("omalauncher-mcp-shim-term-test").toFile()
        val dispatcher = FakeDispatcher()
        val handler = DeviceMcpHandler(dispatcher)
        val host = FakeControlHost(available = true, handler = handler)
        val stop = AtomicBoolean(false)
        val seenRequests = CopyOnWriteArrayList<List<String>>()
        val bridgeThread =
            Thread {
                while (!stop.get()) {
                    val reqs = inbox.listFiles { _, name -> name.endsWith(".req") }.orEmpty().sortedBy { it.name }
                    for (req in reqs) {
                        val id = req.name.removeSuffix(".req")
                        val ack = File(inbox, "$id.ack")
                        ack.createNewFile()
                        val raw = runCatching { req.readText() }.getOrNull()
                        req.delete()
                        if (raw == null) continue
                        val parts = raw.removeSuffix("\u0000").split('\u0000')
                        seenRequests += parts
                        val ans =
                            runBlocking {
                                when (parts.firstOrNull()) {
                                    "device-mcp" -> PhoneBridge.handleDeviceMcp(host, parts.drop(1))
                                    "device-mcp-close" -> PhoneBridge.handleDeviceMcpClose(host, parts.drop(1))
                                    else -> PhoneBridge.Answer.Usage("unknown")
                                }
                            }
                        if (ack.exists()) {
                            val tmp = File(inbox, "$id.done.tmp")
                            tmp.writeText(ans.text + "\n")
                            tmp.renameTo(File(inbox, "$id.done"))
                        }
                    }
                    Thread.sleep(5)
                }
            }
        bridgeThread.isDaemon = true
        bridgeThread.start()
        try {
            val pb = ProcessBuilder("/bin/bash", script.absolutePath)
            pb.environment()["OMALAUNCHER_INBOX"] = inbox.absolutePath
            pb.environment()["OMALAUNCHER_DEVICE_READONLY"] = "1"
            val proc = pb.start()
            val writer = proc.outputStream.bufferedWriter(Charsets.UTF_8)
            val reader = proc.inputStream.bufferedReader(Charsets.UTF_8)
            writer.write(
                """{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"device_start","arguments":{"goal":"test"}}}""" + "\n",
            )
            writer.flush()
            val responseLine = reader.readLine()
            val resp = JSONObject(responseLine)
            assertEquals(9, resp.get("id"))
            assertTrue(resp.getJSONObject("result").getBoolean("isError"))
            assertTrue(resp.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text").contains("read_only_sandbox"))
            assertTrue(dispatcher.calls.isEmpty())

            assertEquals(0, ProcessBuilder("kill", "-TERM", proc.pid().toString()).start().waitFor())
            val trailingStdout = reader.readText()
            assertTrue(proc.waitFor(10, TimeUnit.SECONDS))
            assertEquals("", trailingStdout)
            runCatching { writer.close() }

            val closeCalls = seenRequests.filter { it.firstOrNull() == "device-mcp-close" }
            assertEquals("expected exactly one close call on SIGTERM, got $closeCalls", 1, closeCalls.size)
        } finally {
            stop.set(true)
            bridgeThread.join(2_000)
            inbox.deleteRecursively()
        }
    }

    @Test
    fun dispatcherExceptionMapsToToolErrorWhileCancellationRethrows() =
        runBlocking {
            val failing =
                object : DeviceMcpDispatcher by FakeDispatcher() {
                    override suspend fun key(
                        sessionId: String,
                        key: String,
                    ): SessionReply = throw IllegalStateException("boom")

                    override suspend fun waitForUser(
                        sessionId: String,
                        waitId: String,
                    ): SessionReply = throw CancellationException("cancelled")
                }
            val handler = DeviceMcpHandler(failing)
            val errResp =
                JSONObject(
                    handler.handleLine(
                        "10",
                        """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"device_key","arguments":{"session_id":"s1","key":"back"}}}""",
                        readOnly = false,
                    )!!,
                )
            assertTrue(errResp.getJSONObject("result").getBoolean("isError"))
            assertTrue(errResp.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text").contains("boom"))

            try {
                handler.handleLine(
                    "10",
                    """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"device_wait","arguments":{"session_id":"s1","wait_id":"w-1"}}}""",
                    readOnly = false,
                )
                fail("expected CancellationException to propagate")
            } catch (_: CancellationException) {
            }
        }

    @Test
    fun bashShimHandlesLargeObservePayloadBackslashesAndFailsFastOnBridgeError() {
        val script = File("src/main/assets/omalauncher-device-mcp.sh")
        val inbox = Files.createTempDirectory("omalauncher-mcp-shim-large-test").toFile()
        val largeBase64 = "A".repeat(280_000)
        val dispatcher = FakeDispatcher()
        dispatcher.nextObserveReply =
            SessionReply(
                ok = true,
                jsonPayload =
                    JSONObject()
                        .put("status", "ok")
                        .put("session_id", "s1")
                        .put("screenshot_path", "/run/user/0/phone/shots/obs-99.jpg")
                        .toString(),
                imageBase64 = largeBase64,
                imageMimeType = "image/jpeg",
            )
        val handler = DeviceMcpHandler(dispatcher)
        val host = FakeControlHost(available = true, handler = handler)
        val failNextBridgeCall = AtomicBoolean(false)
        val stop = AtomicBoolean(false)
        val seenRequests = CopyOnWriteArrayList<List<String>>()
        val bridgeThread =
            Thread {
                while (!stop.get()) {
                    val reqs = inbox.listFiles { _, name -> name.endsWith(".req") }.orEmpty().sortedBy { it.name }
                    for (req in reqs) {
                        val id = req.name.removeSuffix(".req")
                        val ack = File(inbox, "$id.ack")
                        ack.createNewFile()
                        val raw = runCatching { req.readText() }.getOrNull()
                        req.delete()
                        if (raw == null) continue
                        val parts = raw.removeSuffix("\u0000").split('\u0000')
                        seenRequests += parts
                        val ans =
                            runBlocking {
                                when (parts.firstOrNull()) {
                                    "device-mcp" ->
                                        if (failNextBridgeCall.get()) {
                                            PhoneBridge.Answer.Denied("bridge unavailable")
                                        } else {
                                            PhoneBridge.handleDeviceMcp(host, parts.drop(1))
                                        }
                                    "device-mcp-close" -> PhoneBridge.handleDeviceMcpClose(host, parts.drop(1))
                                    else -> PhoneBridge.Answer.Usage("unknown")
                                }
                            }
                        if (ack.exists()) {
                            val tmp = File(inbox, "$id.done.tmp")
                            tmp.writeText(ans.text + "\n")
                            tmp.renameTo(File(inbox, "$id.done"))
                        }
                    }
                    Thread.sleep(5)
                }
            }
        bridgeThread.isDaemon = true
        bridgeThread.start()
        try {
            val pb = ProcessBuilder("/bin/bash", script.absolutePath)
            pb.environment()["OMALAUNCHER_INBOX"] = inbox.absolutePath
            pb.environment()["OMALAUNCHER_DEVICE_READONLY"] = "0"
            val proc = pb.start()
            val writer = proc.outputStream.bufferedWriter(Charsets.UTF_8)
            val reader = proc.inputStream.bufferedReader(Charsets.UTF_8)

            writer.write(
                """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"device_observe","arguments":{"session_id":"s1"}}}""" + "\n",
            )
            writer.flush()
            val obsLine = reader.readLine()
            val obsJson = JSONObject(obsLine)
            val obsContent = obsJson.getJSONObject("result").getJSONArray("content")
            assertEquals("image", obsContent.getJSONObject(0).getString("type"))
            assertEquals(largeBase64, obsContent.getJSONObject(0).getString("data"))

            writer.write(
                """   {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"device_type","arguments":{"session_id":"s1","text":"C:\\Users\\test \"q\" \\n end"}}}""" + "\n",
            )
            writer.flush()
            val typeLine = reader.readLine()
            assertFalse(JSONObject(typeLine).getJSONObject("result").getBoolean("isError"))
            assertEquals("""C:\Users\test "q" \n end""", dispatcher.lastType?.text)

            failNextBridgeCall.set(true)
            writer.write("""{"jsonrpc":"2.0","id":3,"method":"ping"}""" + "\n")
            writer.flush()

            assertTrue("shim should fail fast on bridge error while stdin stays open", proc.waitFor(10, TimeUnit.SECONDS))
            assertTrue("expected non-zero exit code on bridge error", proc.exitValue() != 0)
            assertEquals("", reader.readText())
            val stderr = proc.errorStream.bufferedReader(Charsets.UTF_8).readText()
            assertTrue("expected bridge diagnostic on stderr, got: $stderr", stderr.contains("bridge unavailable"))
            runCatching { writer.close() }

            val closeCalls = seenRequests.filter { it.firstOrNull() == "device-mcp-close" }
            assertEquals("expected exactly one close call on fail-fast exit, got $closeCalls", 1, closeCalls.size)
            assertEquals(1, host.closed.size)
        } finally {
            stop.set(true)
            bridgeThread.join(2_000)
            inbox.deleteRecursively()
        }
    }

    @Test
    fun deviceOpenGuardrailSuggestsNativeToolsFirstUnlessFallbackReasonIsProvided() =
        runBlocking {
            val dispatcher = FakeDispatcher()
            val handler = DeviceMcpHandler(dispatcher)

            val startNoReason =
                JSONObject(
                    handler.handleLine(
                        "77",
                        """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"device_start","arguments":{"goal":"check inbox"}}}""",
                        readOnly = false,
                    )!!,
                )
            assertFalse(startNoReason.getJSONObject("result").getBoolean("isError"))

            val nativeApps =
                listOf(
                    "com.google.android.gm" to "mail",
                    "Яндекс Почта" to "mail",
                    "org.telegram.messenger" to "telegram",
                    "com.google.android.calendar" to "calendar",
                    "com.google.android.apps.messaging" to "sms",
                    "com.google.android.contacts" to "contacts",
                    "com.google.android.dialer" to "calls",
                )
            for ((index, pair) in nativeApps.withIndex()) {
                val (app, expectedCategory) = pair
                val resp =
                    JSONObject(
                        handler.handleLine(
                            "77",
                            """{"jsonrpc":"2.0","id":${10 + index},"method":"tools/call","params":{"name":"device_open","arguments":{"session_id":"s1","app":"$app"}}}""",
                            readOnly = false,
                        )!!,
                    ).getJSONObject("result")
                assertFalse(resp.getBoolean("isError"))
                val payload = JSONObject(resp.getJSONArray("content").getJSONObject(0).getString("text"))
                assertEquals("use_native_tool_first", payload.getString("status"))
                assertEquals(expectedCategory, payload.getString("category"))
                assertTrue(payload.getJSONArray("suggested_native_tools").length() >= 1)
                assertEquals(null, dispatcher.lastOpen)
            }

            val nonNativeOpen =
                JSONObject(
                    handler.handleLine(
                        "77",
                        """{"jsonrpc":"2.0","id":30,"method":"tools/call","params":{"name":"device_open","arguments":{"session_id":"s1","app":"ru.yandex.lavka"}}}""",
                        readOnly = false,
                    )!!,
                ).getJSONObject("result")
            assertFalse(nonNativeOpen.getBoolean("isError"))
            assertEquals("ru.yandex.lavka", dispatcher.lastOpen?.second)

            val badReason =
                JSONObject(
                    handler.handleLine(
                        "77",
                        """{"jsonrpc":"2.0","id":31,"method":"tools/call","params":{"name":"device_open","arguments":{"session_id":"s1","app":"com.google.android.gm","fallback_reason":"lazy"}}}""",
                        readOnly = false,
                    )!!,
                ).getJSONObject("result")
            assertTrue(badReason.getBoolean("isError"))
            assertTrue(badReason.getJSONArray("content").getJSONObject(0).getString("text").contains("invalid_arguments"))

            val withOpenReason =
                JSONObject(
                    handler.handleLine(
                        "77",
                        """{"jsonrpc":"2.0","id":32,"method":"tools/call","params":{"name":"device_open","arguments":{"session_id":"s1","app":"com.google.android.gm","fallback_reason":"native_tool_failed","fallback_detail":"gmail mcp auth expired"}}}""",
                        readOnly = false,
                    )!!,
                ).getJSONObject("result")
            assertFalse(withOpenReason.getBoolean("isError"))
            assertEquals("com.google.android.gm", dispatcher.lastOpen?.second)

            handler.handleLine(
                "77",
                """{"jsonrpc":"2.0","id":33,"method":"tools/call","params":{"name":"device_finish","arguments":{"session_id":"s1","status":"done","summary":"ok"}}}""",
                readOnly = false,
            )

            dispatcher.lastOpen = null
            val startWithReason =
                JSONObject(
                    handler.handleLine(
                        "78",
                        """{"jsonrpc":"2.0","id":40,"method":"tools/call","params":{"name":"device_start","arguments":{"goal":"show gmail on screen","fallback_reason":"user_requested_ui"}}}""",
                        readOnly = false,
                    )!!,
                ).getJSONObject("result")
            assertFalse(startWithReason.getBoolean("isError"))

            val openAfterStartReason =
                JSONObject(
                    handler.handleLine(
                        "78",
                        """{"jsonrpc":"2.0","id":41,"method":"tools/call","params":{"name":"device_open","arguments":{"session_id":"s1","app":"com.google.android.gm"}}}""",
                        readOnly = false,
                    )!!,
                ).getJSONObject("result")
            assertFalse(openAfterStartReason.getBoolean("isError"))
            assertEquals("com.google.android.gm", dispatcher.lastOpen?.second)

            val badStartReason =
                JSONObject(
                    handler.handleLine(
                        "79",
                        """{"jsonrpc":"2.0","id":42,"method":"tools/call","params":{"name":"device_start","arguments":{"goal":"open mail","fallback_reason":"invalid"}}}""",
                        readOnly = false,
                    )!!,
                ).getJSONObject("result")
            assertTrue(badStartReason.getBoolean("isError"))
            assertTrue(badStartReason.getJSONArray("content").getJSONObject(0).getString("text").contains("invalid_arguments"))
        }

    @Test
    fun actionsSupportInlineObserveAndSwipeCountValidation() =
        runBlocking {
            val dispatcher = FakeDispatcher()
            val handler = DeviceMcpHandler(dispatcher, actionObserveSettleMs = 0L, openObserveSettleMs = 0L)

            val swipeObserve =
                JSONObject(
                    handler.handleLine(
                        "90",
                        """{"jsonrpc":"2.0","id":50,"method":"tools/call","params":{"name":"device_swipe","arguments":{"session_id":"s1","direction":"down","strength":"long","count":3,"observe":true}}}""",
                        readOnly = false,
                    )!!,
                ).getJSONObject("result")
            assertFalse(swipeObserve.getBoolean("isError"))
            assertEquals(3, dispatcher.lastSwipe?.count)
            assertEquals(listOf("swipe", "observe"), dispatcher.calls)
            val content = swipeObserve.getJSONArray("content")
            assertEquals(2, content.length())
            assertEquals("image", content.getJSONObject(0).getString("type"))
            val merged = JSONObject(content.getJSONObject(1).getString("text"))
            assertEquals("ok", merged.getString("status"))
            assertEquals("swiped (3x)", merged.getString("action_summary"))
            assertEquals(3, merged.getInt("swipes_performed"))
            assertEquals("/run/user/0/phone/shots/obs-1.jpg", merged.getString("screenshot_path"))

            dispatcher.calls.clear()
            dispatcher.nextTapReply =
                SessionReply(
                    ok = true,
                    jsonPayload = JSONObject().put("status", "waiting_user").put("wait_id", "w-1").toString(),
                )
            val waitingTap =
                JSONObject(
                    handler.handleLine(
                        "90",
                        """{"jsonrpc":"2.0","id":51,"method":"tools/call","params":{"name":"device_tap","arguments":{"session_id":"s1","index":1,"observe":true}}}""",
                        readOnly = false,
                    )!!,
                ).getJSONObject("result")
            assertFalse(waitingTap.getBoolean("isError"))
            assertEquals(listOf("tap"), dispatcher.calls)
            assertEquals(1, waitingTap.getJSONArray("content").length())

            val badCount =
                JSONObject(
                    handler.handleLine(
                        "90",
                        """{"jsonrpc":"2.0","id":52,"method":"tools/call","params":{"name":"device_swipe","arguments":{"session_id":"s1","direction":"down","count":6}}}""",
                        readOnly = false,
                    )!!,
                ).getJSONObject("result")
            assertTrue(badCount.getBoolean("isError"))
            assertTrue(badCount.getJSONArray("content").getJSONObject(0).getString("text").contains("invalid_arguments"))
        }
}
