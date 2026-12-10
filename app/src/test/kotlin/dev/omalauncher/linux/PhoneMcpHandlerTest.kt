package dev.omalauncher.linux

import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class PhoneMcpHandlerTest {
    @Test
    fun initializeAndToolsListExposeServerInstructionsAndEighteenTools() =
        runBlocking {
            val handler = PhoneMcpHandler { PhoneBridge.Answer.Ok(null) }

            val init = JSONObject(handler.handleLine("1", """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""", readOnly = false)!!)
            val initResult = init.getJSONObject("result")
            assertEquals("2025-03-26", initResult.getString("protocolVersion"))
            assertEquals("omalauncher-phone", initResult.getJSONObject("serverInfo").getString("name"))
            assertTrue(initResult.getString("instructions").contains("omalauncher-device"))

            assertNull(handler.handleLine("1", """{"jsonrpc":"2.0","method":"notifications/initialized"}""", readOnly = false))

            val ping = JSONObject(handler.handleLine("1", """{"jsonrpc":"2.0","id":2,"method":"ping"}""", readOnly = false)!!)
            assertEquals(0, ping.getJSONObject("result").length())

            val list = JSONObject(handler.handleLine("1", """{"jsonrpc":"2.0","id":3,"method":"tools/list"}""", readOnly = false)!!)
            val tools = list.getJSONObject("result").getJSONArray("tools")
            val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }.toSet()
            assertEquals(18, names.size)
            assertEquals(PhoneMcpHandler.ALL_TOOLS, names)
        }

    @Test
    fun readOnlyToolsMapToExpectedPhoneBridgeCommandsAndAggregateStatus() =
        runBlocking {
            val seen = mutableListOf<List<String>>()
            val handler =
                PhoneMcpHandler { args ->
                    seen += args
                    when (args[0]) {
                        "calendar" -> PhoneBridge.Answer.Ok(Lst(listOf(Obj(mapOf("title" to Str("Standup"))))))
                        "notifications" -> PhoneBridge.Answer.Ok(Obj(mapOf("items" to Lst(emptyList()))))
                        "sms" -> PhoneBridge.Answer.Ok(Obj(mapOf("messages" to Lst(emptyList()))))
                        "calls" -> PhoneBridge.Answer.Ok(Obj(mapOf("calls" to Lst(emptyList()))))
                        "contacts" -> PhoneBridge.Answer.Ok(Lst(listOf(Obj(mapOf("name" to Str("Ivan"))))))
                        "clipboard" -> PhoneBridge.Answer.Ok(Obj(mapOf("text" to Str("hello"))))
                        "apps" -> PhoneBridge.Answer.Ok(Lst(emptyList()))
                        "folders" -> PhoneBridge.Answer.Ok(Lst(listOf(Obj(mapOf("name" to Str("Docs"))))))
                        "ls" -> PhoneBridge.Answer.Ok(Lst(emptyList()))
                        "battery" -> PhoneBridge.Answer.Ok(Obj(mapOf("level" to Num(85.0))))
                        "media" -> PhoneBridge.Answer.Denied("no notification access")
                        else -> PhoneBridge.Answer.Ok(Obj(mapOf("section" to Str(args[0]))))
                    }
                }

            val calls =
                listOf(
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_calendar_list","arguments":{"days":7}}}""",
                    """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"phone_notifications_list","arguments":{"limit":10}}}""",
                    """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"phone_sms_list","arguments":{"limit":5}}}""",
                    """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"phone_calls_list","arguments":{"limit":5}}}""",
                    """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"phone_contacts_search","arguments":{"query":"Ivan"}}}""",
                    """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"phone_clipboard_get"}}""",
                    """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"phone_apps_list"}}""",
                    """{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"phone_files_list"}}""",
                    """{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"phone_files_list","arguments":{"folder":"Docs"}}}""",
                )
            for (req in calls) {
                val resp = JSONObject(handler.handleLine("1", req, readOnly = true)!!)
                assertFalse(resp.getJSONObject("result").getBoolean("isError"))
            }

            assertEquals(
                listOf(
                    listOf("calendar", "7"),
                    listOf("notifications", "10"),
                    listOf("sms", "read", "5"),
                    listOf("calls", "5"),
                    listOf("contacts", "Ivan"),
                    listOf("clipboard", "get"),
                    listOf("apps"),
                    listOf("folders"),
                    listOf("ls", "Docs"),
                ),
                seen,
            )

            seen.clear()
            val statusAll = JSONObject(handler.handleLine("1", """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"phone_device_status"}}""", readOnly = true)!!)
            val statusResult = statusAll.getJSONObject("result")
            assertFalse(statusResult.getBoolean("isError"))
            val body = JSONObject(statusResult.getJSONArray("content").getJSONObject(0).getString("text"))
            assertEquals(85, body.getJSONObject("battery").getInt("level"))
            assertEquals("denied", body.getJSONObject("media").getString("status"))
            assertEquals(listOf(listOf("system"), listOf("battery"), listOf("alarm"), listOf("media"), listOf("volume"), listOf("modes")), seen)

            seen.clear()
            val locResp = JSONObject(handler.handleLine("1", """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"phone_device_status","arguments":{"section":"location"}}}""", readOnly = true)!!)
            assertFalse(locResp.getJSONObject("result").getBoolean("isError"))
            assertEquals(listOf(listOf("location")), seen)
        }

    @Test
    fun mutatingToolsExecuteWhenWritableAndBlockInReadOnlySandbox() =
        runBlocking {
            val seen = mutableListOf<List<String>>()
            val handler =
                PhoneMcpHandler { args ->
                    seen += args
                    PhoneBridge.Answer.Ok(Obj(mapOf("ok" to bool(true))))
                }

            val mutatingCalls =
                listOf(
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_calendar_add","arguments":{"title":"Sync","start_sec":1000,"end_sec":2000,"location":"Room 1"}}}""",
                    """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"phone_notifications_manage","arguments":{"action":"dismiss","key":"k1"}}}""",
                    """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"phone_notifications_manage","arguments":{"action":"clear"}}}""",
                    """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"phone_sms_send","arguments":{"to":"+79990000000","text":"Hi"}}}""",
                    """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"phone_call_dial","arguments":{"number":"+79990000000"}}}""",
                    """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"phone_clipboard_set","arguments":{"text":"copied"}}}""",
                    """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"phone_control","arguments":{"media":"pause"}}}""",
                    """{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"phone_control","arguments":{"volume_stream":"media","volume_level":40}}}""",
                    """{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"phone_control","arguments":{"dnd":"on"}}}""",
                    """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"phone_control","arguments":{"torch":"off"}}}""",
                    """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"phone_open_url","arguments":{"url":"https://example.com"}}}""",
                    """{"jsonrpc":"2.0","id":12,"method":"tools/call","params":{"name":"phone_notify","arguments":{"title":"Done","text":"All set"}}}""",
                    """{"jsonrpc":"2.0","id":13,"method":"tools/call","params":{"name":"phone_files_transfer","arguments":{"action":"get","src":"Docs/a.txt","dst":"/root/a.txt"}}}""",
                )

            for (req in mutatingCalls) {
                val blocked = JSONObject(handler.handleLine("1", req, readOnly = true)!!).getJSONObject("result")
                assertTrue(blocked.getBoolean("isError"))
                val payload = JSONObject(blocked.getJSONArray("content").getJSONObject(0).getString("text"))
                assertEquals("read_only_sandbox", payload.getString("status"))
            }
            assertTrue(seen.isEmpty())

            for (req in mutatingCalls) {
                val ok = JSONObject(handler.handleLine("1", req, readOnly = false)!!).getJSONObject("result")
                assertFalse(ok.getBoolean("isError"))
            }
            assertEquals(
                listOf(
                    listOf("calendar", "add", "Sync", "1000", "2000", "Room 1"),
                    listOf("notifications", "dismiss", "k1"),
                    listOf("notifications", "clear"),
                    listOf("sms", "send", "+79990000000", "Hi"),
                    listOf("calls", "dial", "+79990000000"),
                    listOf("clipboard", "set", "copied"),
                    listOf("media", "pause"),
                    listOf("volume", "media", "40"),
                    listOf("modes", "dnd", "on"),
                    listOf("modes", "torch", "off"),
                    listOf("url", "https://example.com"),
                    listOf("notify", "Done", "All set"),
                    listOf("get", "Docs/a.txt", "/root/a.txt"),
                ),
                seen,
            )
        }

    @Test
    fun invalidArgumentsAndDeniedAnswersReturnStructuredToolErrors() =
        runBlocking {
            val handler =
                PhoneMcpHandler { args ->
                    if (args[0] == "sms") PhoneBridge.Answer.Denied("sms read is only in the foss build")
                    else PhoneBridge.Answer.Ok(null)
                }

            val badCases =
                listOf(
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_calendar_list","arguments":{"extra":1}}}""",
                    """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"phone_calendar_add","arguments":{"title":"X","start_sec":200,"end_sec":100}}}""",
                    """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"phone_notifications_manage","arguments":{"action":"dismiss"}}}""",
                    """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"phone_control","arguments":{"media":"pause","dnd":"on"}}}""",
                    """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"phone_control","arguments":{"volume_stream":"media"}}}""",
                    """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"phone_files_transfer","arguments":{"action":"delete","src":"a","dst":"b"}}}""",
                )
            for (req in badCases) {
                val res = JSONObject(handler.handleLine("1", req, readOnly = false)!!).getJSONObject("result")
                assertTrue(res.getBoolean("isError"))
                val payload = JSONObject(res.getJSONArray("content").getJSONObject(0).getString("text"))
                assertEquals("invalid_arguments", payload.getString("status"))
            }

            val denied = JSONObject(handler.handleLine("1", """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"phone_sms_list"}}""", readOnly = false)!!).getJSONObject("result")
            assertTrue(denied.getBoolean("isError"))
            val deniedBody = JSONObject(denied.getJSONArray("content").getJSONObject(0).getString("text"))
            assertEquals("denied", deniedBody.getString("status"))
            assertTrue(deniedBody.getString("error").contains("foss"))
        }

    @Test
    fun shellScriptRelaysJsonRpcOverInboxAndRespectsReadOnlyEnv() {
        val script = File("src/main/assets/omalauncher-phone-mcp.sh")
        assertTrue(script.isFile)
        val inbox = Files.createTempDirectory("phone-mcp-inbox").toFile()
        val handler = PhoneMcpHandler { PhoneBridge.Answer.Ok(Obj(mapOf("ok" to bool(true)))) }
        val running = AtomicBoolean(true)
        val bridgeThread =
            thread(start = true) {
                while (running.get()) {
                    val reqs = inbox.listFiles { _, name -> name.endsWith(".req") }.orEmpty()
                    for (req in reqs) {
                        val id = req.name.removeSuffix(".req")
                        val raw = runCatching { req.readText() }.getOrNull() ?: continue
                        req.delete()
                        File(inbox, "$id.ack").createNewFile()
                        val parts = raw.removeSuffix("\u0000").split('\u0000')
                        val answer =
                            runBlocking {
                                if (parts.firstOrNull() == "phone-mcp") {
                                    PhoneBridge.handlePhoneMcp(handler, parts.drop(1))
                                } else {
                                    PhoneBridge.Answer.Usage("unexpected")
                                }
                            }
                        File(inbox, "$id.done").writeText(answer.text + "\n")
                    }
                    Thread.sleep(10)
                }
            }
        try {
            val proc =
                ProcessBuilder("bash", script.absolutePath)
                    .apply {
                        environment()["OMALAUNCHER_INBOX"] = inbox.absolutePath
                        environment()["OMALAUNCHER_DEVICE_READONLY"] = "1"
                    }.start()
            proc.outputStream.bufferedWriter().use { out ->
                out.write("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""" + "\n")
                out.write("""{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"phone_apps_list"}}""" + "\n")
                out.write("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"phone_sms_send","arguments":{"to":"123","text":"hi"}}}""" + "\n")
                out.flush()
            }
            assertTrue(proc.waitFor(10, TimeUnit.SECONDS))
            assertEquals(0, proc.exitValue())
            val lines = proc.inputStream.bufferedReader().readLines().filter { it.isNotBlank() }
            assertEquals(3, lines.size)
            assertEquals("omalauncher-phone", JSONObject(lines[0]).getJSONObject("result").getJSONObject("serverInfo").getString("name"))
            assertFalse(JSONObject(lines[1]).getJSONObject("result").getBoolean("isError"))
            val blocked = JSONObject(lines[2]).getJSONObject("result")
            assertTrue(blocked.getBoolean("isError"))
            assertNotNull(blocked.getJSONArray("content").getJSONObject(0).getString("text").takeIf { "read_only_sandbox" in it })
        } finally {
            running.set(false)
            bridgeThread.join(2000)
            inbox.deleteRecursively()
        }
    }
}
