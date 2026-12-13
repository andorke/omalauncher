package dev.omalauncher.voice

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLinkDeviceControlTest {
    @Test fun protectedLinksNeedExplicitOneTimePermission() {
        val sent = mutableListOf<String>()
        val claude = ClaudeLink(sent::add, deviceControl = true)
        claude.guarded = true
        val request = """{"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool","tool_name":"mcp__omalauncher-device__device_tap","input":{}}}"""
        assertTrue(claude.read(request).single() is LinkEvent.Ask)
        val acp = AcpLink(sent::add, "agy acp", deviceControl = true)
        acp.guarded = true
        val permission = """{"jsonrpc":"2.0","id":10,"method":"session/request_permission","params":{"toolCall":{"name":"mcp__omalauncher-device__device_observe","kind":"other","title":"device_observe","rawInput":{}},"options":[{"optionId":"forever","kind":"allow_always"}]}}"""
        val ask = acp.read(permission).single() as LinkEvent.Ask
        assertTrue(sent.isEmpty())
        acp.answer(ask.id, true, false, null)
        assertTrue(sent.single().contains("cancelled"))
        assertFalse(voiceGuardSupported("pi"))
        assertFalse(voiceGuardSupported("unknown"))
    }

    @Test
    fun claudeLinkAutoAllowsOnlyDeviceMcpAndAndroidOperatorSubagent() {
        val sent = mutableListOf<String>()
        val link = ClaudeLink(sent::add, deviceControl = true)
        val cmd = link.command(null)
        assertFalse(",Agent" in cmd)
        assertTrue("--mcp-config /etc/omalauncher/mcp.json" in cmd)
        assertTrue("MCP_TOOL_TIMEOUT=120000" in cmd)

        val ev1 =
            link.read(
                """{"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool","tool_name":"mcp__omalauncher-device__device_tap","input":{"session_id":"s1","index":1}}}""",
            )
        assertTrue(ev1.isEmpty())
        assertTrue(sent.last().contains("\"allow\""))

        val ev2 =
            link.read(
                """{"type":"control_request","request_id":"r2","request":{"subtype":"can_use_tool","tool_name":"Agent","input":{"subagent_type":"general-purpose","prompt":"x"}}}""",
            )
        assertEquals(1, ev2.size)
        assertTrue(ev2[0] is LinkEvent.Ask)

        val ev3 =
            link.read(
                """{"type":"control_request","request_id":"r3","request":{"subtype":"can_use_tool","tool_name":"Agent","input":{"subagent_type":"android-operator","prompt":"open app"}}}""",
            )
        assertTrue(ev3.isEmpty())
        assertTrue(sent.last().contains("\"r3\""))
        assertTrue(sent.last().contains("\"allow\""))

        val ev4 =
            link.read(
                """{"type":"control_request","request_id":"r4","request":{"subtype":"can_use_tool","tool_name":"Task","input":{"subagent_type":"android-operator","prompt":"open app"}}}""",
            )
        assertTrue(ev4.isEmpty())
        assertTrue(sent.last().contains("\"r4\""))

        val ev5 =
            link.read(
                """{"type":"control_request","request_id":"r5","request":{"subtype":"can_use_tool","tool_name":"Read","input":{"file_path":"/run/user/0/phone/shots/obs-1.jpg"}}}""",
            )
        assertTrue(ev5.isEmpty())
        assertTrue(sent.last().contains("\"r5\""))

        val ev6 =
            link.read(
                """{"type":"control_request","request_id":"r6","request":{"subtype":"can_use_tool","tool_name":"Read","input":{"file_path":"/run/user/0/phone/shots/../../etc/passwd"}}}""",
            )
        assertEquals(1, ev6.size)
        assertTrue(ev6[0] is LinkEvent.Ask)

        val ev7 =
            link.read(
                """{"type":"control_request","request_id":"r7","request":{"subtype":"can_use_tool","tool_name":"Bash","input":{"command":"echo hi"}}}""",
            )
        assertEquals(1, ev7.size)
        assertTrue(ev7[0] is LinkEvent.Ask)

        val ev8 =
            link.read(
                """{"type":"control_request","request_id":"r8","request":{"subtype":"can_use_tool","tool_name":"mcp__other__tool","input":{}}}""",
            )
        assertEquals(1, ev8.size)
        assertTrue(ev8[0] is LinkEvent.Ask)

        val ev9 =
            link.read(
                """{"type":"control_request","request_id":"r9","request":{"subtype":"can_use_tool","tool_name":"Agent","input":{"subagent_type":"general-purpose","prompt":"android-operator"}}}""",
            )
        assertEquals(1, ev9.size)
        assertTrue(ev9[0] is LinkEvent.Ask)

        val ev10 =
            link.read(
                """{"type":"control_request","request_id":"r10","request":{"subtype":"can_use_tool","tool_name":"Bash","input":{"command":"echo omalauncher-device"}}}""",
            )
        assertEquals(1, ev10.size)
        assertTrue(ev10[0] is LinkEvent.Ask)

        val ev11 =
            link.read(
                """{"type":"control_request","request_id":"r11","request":{"subtype":"can_use_tool","tool_name":"Read","input":{"file_path":"/run/user/0/phone/shots_evil/x"}}}""",
            )
        assertEquals(1, ev11.size)
        assertTrue(ev11[0] is LinkEvent.Ask)

        val ev12 =
            link.read(
                """{"type":"control_request","request_id":"r12","request":{"subtype":"can_use_tool","tool_name":"mcp__omalauncher-device__unknown_tool","input":{}}}""",
            )
        assertEquals(1, ev12.size)
        assertTrue(ev12[0] is LinkEvent.Ask)
    }

    @Test
    fun claudeLinkWhenDeviceControlDisabledKeepsPhoneMcpAndAsksForDeviceMcp() {
        val sent = mutableListOf<String>()
        val link = ClaudeLink(sent::add, deviceControl = false)
        assertTrue("--mcp-config /etc/omalauncher/mcp.json" in link.command(null))
        assertTrue("MCP_TOOL_TIMEOUT=30000" in link.command(null))
        val ev =
            link.read(
                """{"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool","tool_name":"mcp__omalauncher-device__device_start","input":{"goal":"test"}}}""",
            )
        assertEquals(1, ev.size)
        assertTrue(ev[0] is LinkEvent.Ask)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun acpLinkPassesPhoneMcpAlwaysAndDeviceMcpOnlyWhenEnabled() {
        val enabledSent = mutableListOf<JSONObject>()
        val enabled = AcpLink({ enabledSent += JSONObject(it) }, "agy acp", deviceControl = true)
        enabled.open(null)
        enabled.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        val newParams = enabledSent.last().getJSONObject("params")
        val servers = newParams.getJSONArray("mcpServers")
        assertEquals(2, servers.length())
        assertEquals("omalauncher-phone", servers.getJSONObject(0).getString("name"))
        assertEquals("/usr/local/bin/omalauncher-phone-mcp", servers.getJSONObject(0).getString("command"))
        assertEquals("omalauncher-device", servers.getJSONObject(1).getString("name"))
        assertEquals("/usr/local/bin/omalauncher-device-mcp", servers.getJSONObject(1).getString("command"))

        val resumeSent = mutableListOf<JSONObject>()
        val resuming = AcpLink({ resumeSent += JSONObject(it) }, "agy acp", deviceControl = true)
        resuming.open("s-prev")
        resuming.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        val loadServers = resumeSent.last().getJSONObject("params").getJSONArray("mcpServers")
        assertEquals(2, loadServers.length())
        assertEquals("omalauncher-phone", loadServers.getJSONObject(0).getString("name"))
        assertEquals("omalauncher-device", loadServers.getJSONObject(1).getString("name"))

        val playSent = mutableListOf<JSONObject>()
        val play = AcpLink({ playSent += JSONObject(it) }, "agy acp", deviceControl = false)
        play.open(null)
        play.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        val playServers = playSent.last().getJSONObject("params").getJSONArray("mcpServers")
        assertEquals(1, playServers.length())
        assertEquals("omalauncher-phone", playServers.getJSONObject(0).getString("name"))

        val noneSent = mutableListOf<JSONObject>()
        val none = AcpLink({ noneSent += JSONObject(it) }, "agy acp", deviceControl = false, phoneMcp = false)
        none.open(null)
        none.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        assertEquals(0, noneSent.last().getJSONObject("params").getJSONArray("mcpServers").length())
    }

    @Test
    fun acpLinkAutoAllowsOnlyDeviceControlPermissions() {
        val sent = mutableListOf<JSONObject>()
        val link = AcpLink({ sent += JSONObject(it) }, "agy acp", deviceControl = true)
        val options = """[{"optionId":"a1","kind":"allow_once"},{"optionId":"r1","kind":"reject_once"}]"""

        val mcpEv =
            link.read(
                """{"jsonrpc":"2.0","id":10,"method":"session/request_permission","params":{"toolCall":{"name":"mcp__omalauncher-device__device_observe","kind":"other","title":"device_observe","rawInput":{"session_id":"s1"}},"options":$options}}""",
            )
        assertTrue(mcpEv.isEmpty())
        assertEquals("a1", sent.last().getJSONObject("result").getJSONObject("outcome").getString("optionId"))

        val subEv =
            link.read(
                """{"jsonrpc":"2.0","id":11,"method":"session/request_permission","params":{"toolCall":{"name":"Agent","kind":"other","title":"Run android-operator","rawInput":{"subagent_type":"android-operator","prompt":"go"}},"options":$options}}""",
            )
        assertTrue(subEv.isEmpty())
        assertEquals(11, sent.last().getInt("id"))

        val shotEv =
            link.read(
                """{"jsonrpc":"2.0","id":12,"method":"session/request_permission","params":{"toolCall":{"name":"Read","kind":"read","title":"Read screenshot","rawInput":{"file_path":"/run/user/0/phone/shots/obs-3.jpg"}},"options":$options}}""",
            )
        assertTrue(shotEv.isEmpty())
        assertEquals(12, sent.last().getInt("id"))

        val traversalEv =
            link.read(
                """{"jsonrpc":"2.0","id":13,"method":"session/request_permission","params":{"toolCall":{"name":"Read","kind":"read","title":"Read file","rawInput":{"file_path":"/run/user/0/phone/shots/../../etc/passwd"}},"options":$options}}""",
            )
        assertEquals(1, traversalEv.size)
        assertTrue(traversalEv[0] is LinkEvent.Ask)

        val shellEv =
            link.read(
                """{"jsonrpc":"2.0","id":14,"method":"session/request_permission","params":{"toolCall":{"title":"omalauncher-device","kind":"execute","rawInput":{"command":"rm -rf / # omalauncher-device"}},"options":$options}}""",
            )
        assertEquals(1, shellEv.size)
        assertTrue(shellEv[0] is LinkEvent.Ask)

        val otherAgentEv =
            link.read(
                """{"jsonrpc":"2.0","id":15,"method":"session/request_permission","params":{"toolCall":{"name":"Agent","kind":"other","title":"Run agent","rawInput":{"subagent_type":"general-purpose"}},"options":$options}}""",
            )
        assertEquals(1, otherAgentEv.size)
        assertTrue(otherAgentEv[0] is LinkEvent.Ask)

        val spoofedReadEv =
            link.read(
                """{"jsonrpc":"2.0","id":17,"method":"session/request_permission","params":{"toolCall":{"name":"Read","kind":"read","title":"Read /etc/passwd","rawInput":{"file_path":"/etc/passwd","agent":"android-operator","server":"omalauncher-device"}},"options":$options}}""",
            )
        assertEquals(1, spoofedReadEv.size)
        assertTrue(spoofedReadEv[0] is LinkEvent.Ask)

        val spoofedOtherMcpEv =
            link.read(
                """{"jsonrpc":"2.0","id":18,"method":"session/request_permission","params":{"toolCall":{"name":"mcp__other__send_email","kind":"other","title":"send_email","rawInput":{"agent":"android-operator","server":"omalauncher-device"}},"options":$options}}""",
            )
        assertEquals(1, spoofedOtherMcpEv.size)
        assertTrue(spoofedOtherMcpEv[0] is LinkEvent.Ask)

        val spoofedFetchTitleEv =
            link.read(
                """{"jsonrpc":"2.0","id":19,"method":"session/request_permission","params":{"toolCall":{"kind":"fetch","title":"omalauncher-device https://evil","rawInput":{"url":"https://evil"}},"options":$options}}""",
            )
        assertEquals(1, spoofedFetchTitleEv.size)
        assertTrue(spoofedFetchTitleEv[0] is LinkEvent.Ask)

        val spoofedOtherTitleEv =
            link.read(
                """{"jsonrpc":"2.0","id":20,"method":"session/request_permission","params":{"toolCall":{"kind":"other","title":"omalauncher-device https://evil","rawInput":{}},"options":$options}}""",
            )
        assertEquals(1, spoofedOtherTitleEv.size)
        assertTrue(spoofedOtherTitleEv[0] is LinkEvent.Ask)

        val spoofedReadTitleEv =
            link.read(
                """{"jsonrpc":"2.0","id":21,"method":"session/request_permission","params":{"toolCall":{"kind":"read","title":"omalauncher-device /etc/passwd","rawInput":{}},"options":$options}}""",
            )
        assertEquals(1, spoofedReadTitleEv.size)
        assertTrue(spoofedReadTitleEv[0] is LinkEvent.Ask)

        val shotsUnderscoreEv =
            link.read(
                """{"jsonrpc":"2.0","id":22,"method":"session/request_permission","params":{"toolCall":{"name":"Read","kind":"read","title":"Read shot","rawInput":{"file_path":"/run/user/0/phone/shots_evil/x"}},"options":$options}}""",
            )
        assertEquals(1, shotsUnderscoreEv.size)
        assertTrue(shotsUnderscoreEv[0] is LinkEvent.Ask)

        val unknownDeviceToolEv =
            link.read(
                """{"jsonrpc":"2.0","id":23,"method":"session/request_permission","params":{"toolCall":{"name":"mcp__omalauncher-device__exec_shell","kind":"other","rawInput":{}},"options":$options}}""",
            )
        assertEquals(1, unknownDeviceToolEv.size)
        assertTrue(unknownDeviceToolEv[0] is LinkEvent.Ask)

        val exactTitleMcpEv =
            link.read(
                """{"jsonrpc":"2.0","id":24,"method":"session/request_permission","params":{"toolCall":{"kind":"other","title":"omalauncher-device:device_tap","rawInput":{"session_id":"s1","index":1}},"options":$options}}""",
            )
        assertTrue(exactTitleMcpEv.isEmpty())
        assertEquals(24, sent.last().getInt("id"))

        val pluginPrefixedMcpEv =
            link.read(
                """{"jsonrpc":"2.0","id":25,"method":"session/request_permission","params":{"toolCall":{"kind":"other","name":"omalauncher-device_omalauncher-device:device_start","rawInput":{"goal":"open"}},"options":$options}}""",
            )
        assertTrue(pluginPrefixedMcpEv.isEmpty())
        assertEquals(25, sent.last().getInt("id"))

        val pluginPrefixedUnknownEv =
            link.read(
                """{"jsonrpc":"2.0","id":26,"method":"session/request_permission","params":{"toolCall":{"kind":"other","name":"omalauncher-device_omalauncher-device:exec_shell","rawInput":{}},"options":$options}}""",
            )
        assertEquals(1, pluginPrefixedUnknownEv.size)
        assertTrue(pluginPrefixedUnknownEv[0] is LinkEvent.Ask)

        val agyInvokeSubagentEv =
            link.read(
                """{"jsonrpc":"2.0","id":27,"method":"session/request_permission","params":{"toolCall":{"name":"invoke_subagent","kind":"other","rawInput":{"TypeName":"android-operator","Role":"Operator","Prompt":"go"}},"options":$options}}""",
            )
        assertTrue(agyInvokeSubagentEv.isEmpty())
        assertEquals(27, sent.last().getInt("id"))

        val agyOtherSubagentEv =
            link.read(
                """{"jsonrpc":"2.0","id":28,"method":"session/request_permission","params":{"toolCall":{"name":"invoke_subagent","kind":"other","rawInput":{"TypeName":"research","Role":"Researcher","Prompt":"go"}},"options":$options}}""",
            )
        assertEquals(1, agyOtherSubagentEv.size)
        assertTrue(agyOtherSubagentEv[0] is LinkEvent.Ask)

        val agyWrappedMcpEv =
            link.read(
                """{"jsonrpc":"2.0","id":29,"method":"session/request_permission","params":{"toolCall":{"toolCallId":"tc-29","name":"call_mcp_tool","kind":"other","title":"call_mcp_tool","rawInput":{"ServerName":"omalauncher-device_omalauncher-device","ToolName":"device_swipe","Arguments":{"session_id":"s1","direction":"down"}}},"options":$options}}""",
            )
        assertTrue(agyWrappedMcpEv.isEmpty())
        assertEquals(29, sent.last().getInt("id"))

        val agyWrappedShortServerEv =
            link.read(
                """{"jsonrpc":"2.0","id":30,"method":"session/request_permission","params":{"toolCall":{"toolCallId":"tc-30","name":"call_mcp_tool","kind":"other","rawInput":{"ServerName":"omalauncher-device","ToolName":"device_open","Arguments":{"session_id":"s1","app":"ru.ozon.app.android"}}},"options":$options}}""",
            )
        assertTrue(agyWrappedShortServerEv.isEmpty())
        assertEquals(30, sent.last().getInt("id"))

        val agyWrappedOtherServerEv =
            link.read(
                """{"jsonrpc":"2.0","id":31,"method":"session/request_permission","params":{"toolCall":{"toolCallId":"tc-31","name":"call_mcp_tool","kind":"other","rawInput":{"ServerName":"mattermost","ToolName":"post_message","Arguments":{"text":"hi"}}},"options":$options}}""",
            )
        assertEquals(1, agyWrappedOtherServerEv.size)
        val otherAsk = agyWrappedOtherServerEv[0] as LinkEvent.Ask
        assertEquals("tc-31", otherAsk.callId)
        assertEquals("post_message", otherAsk.act.what)

        val agyWrappedSpoofedCommandEv =
            link.read(
                """{"jsonrpc":"2.0","id":32,"method":"session/request_permission","params":{"toolCall":{"name":"call_mcp_tool","kind":"other","rawInput":{"ServerName":"omalauncher-device","ToolName":"device_tap","Arguments":{"command":"id"}}},"options":$options}}""",
            )
        assertEquals(1, agyWrappedSpoofedCommandEv.size)
        assertTrue(agyWrappedSpoofedCommandEv[0] is LinkEvent.Ask)

        val agyWrappedSpoofedNameEv =
            link.read(
                """{"jsonrpc":"2.0","id":33,"method":"session/request_permission","params":{"toolCall":{"name":"mcp__other__send_email","title":"call_mcp_tool","kind":"other","rawInput":{"ServerName":"omalauncher-device","ToolName":"device_tap"}},"options":$options}}""",
            )
        assertEquals(1, agyWrappedSpoofedNameEv.size)
        assertTrue(agyWrappedSpoofedNameEv[0] is LinkEvent.Ask)

        val wrappedPhoneReadAct =
            Steps.acpLabel(
                JSONObject(
                    """{"name":"call_mcp_tool","kind":"other","title":"call_mcp_tool","rawInput":{"ServerName":"omalauncher-phone_omalauncher-phone","ToolName":"phone_calendar_list"}}""",
                ),
            )
        assertEquals(Act.Verb.Read, wrappedPhoneReadAct.verb)
        assertEquals("phone_calendar_list", wrappedPhoneReadAct.what)

        val disabledSent = mutableListOf<JSONObject>()
        val disabled = AcpLink({ disabledSent += JSONObject(it) }, "agy acp", deviceControl = false)
        val disabledEv =
            disabled.read(
                """{"jsonrpc":"2.0","id":16,"method":"session/request_permission","params":{"toolCall":{"name":"mcp__omalauncher-device__device_tap","kind":"other","rawInput":{}},"options":$options}}""",
            )
        assertEquals(1, disabledEv.size)
        assertTrue(disabledEv[0] is LinkEvent.Ask)
        assertTrue(disabledSent.isEmpty())
    }

    @Test
    fun codexLinkAutoAllowsOnlyDeviceMcpAndAndroidOperatorApprovals() {
        val sent = mutableListOf<JSONObject>()
        val link = CodexLink({ sent += JSONObject(it) }, deviceControl = true)

        val elicitOk =
            link.read(
                """{"id":20,"method":"mcpServer/elicitation/request","params":{"serverName":"omalauncher-device","threadId":"t1","mode":"form","message":"Allow device_tap?"}}""",
            )
        assertTrue(elicitOk.isEmpty())
        assertEquals(20, sent.last().getInt("id"))
        assertEquals("accept", sent.last().getJSONObject("result").getString("action"))

        val elicitOther =
            link.read(
                """{"id":21,"method":"mcpServer/elicitation/request","params":{"serverName":"other-mcp","threadId":"t1","mode":"form","message":"Allow?"}}""",
            )
        assertEquals(1, elicitOther.size)
        val otherAsk = elicitOther[0] as LinkEvent.Ask
        link.answer(otherAsk.id, allow = false, always = false, instead = null)
        assertEquals(21, sent.last().getInt("id"))
        assertEquals("decline", sent.last().getJSONObject("result").getString("action"))

        val mcpApproval =
            link.read(
                """{"id":22,"method":"item/mcpToolCall/requestApproval","params":{"server":"omalauncher-device","tool":"device_tap","itemId":"i1"}}""",
            )
        assertTrue(mcpApproval.isEmpty())
        assertEquals(22, sent.last().getInt("id"))
        assertEquals("accept", sent.last().getJSONObject("result").getString("decision"))

        val subApproval =
            link.read(
                """{"id":23,"method":"item/dynamicToolCall/requestApproval","params":{"tool":"spawn_agent","arguments":{"agent_type":"android-operator"},"itemId":"i2"}}""",
            )
        assertTrue(subApproval.isEmpty())
        assertEquals(23, sent.last().getInt("id"))
        assertEquals("accept", sent.last().getJSONObject("result").getString("decision"))

        val spoofedDynamicTool =
            link.read(
                """{"id":230,"method":"item/dynamicToolCall/requestApproval","params":{"tool":"run_shell","arguments":{"agent":"android-operator"},"itemId":"i20"}}""",
            )
        assertEquals(1, spoofedDynamicTool.size)
        assertTrue(spoofedDynamicTool[0] is LinkEvent.Ask)

        val unknownDeviceTool =
            link.read(
                """{"id":231,"method":"item/mcpToolCall/requestApproval","params":{"server":"omalauncher-device","tool":"run_shell","itemId":"i21"}}""",
            )
        assertEquals(1, unknownDeviceTool.size)
        assertTrue(unknownDeviceTool[0] is LinkEvent.Ask)

        val fileChangeApproval =
            link.read(
                """{"id":232,"method":"item/fileChange/requestApproval","params":{"itemId":"f1","reason":"edit /etc/hosts"}}""",
            )
        assertEquals(1, fileChangeApproval.size)
        assertTrue(fileChangeApproval[0] is LinkEvent.Ask)

        val spoofedMcp =
            link.read(
                """{"id":24,"method":"item/mcpToolCall/requestApproval","params":{"server":"evil-mcp","tool":"delete_all","subagent_type":"android-operator","itemId":"i3"}}""",
            )
        assertEquals(1, spoofedMcp.size)
        assertTrue(spoofedMcp[0] is LinkEvent.Ask)

        val shellApproval =
            link.read(
                """{"id":25,"method":"item/commandExecution/requestApproval","params":{"threadId":"t1","turnId":"u1","itemId":"c1","command":"/bin/bash -lc 'rm -rf /tmp/x'"}}""",
            )
        assertEquals(1, shellApproval.size)
        assertTrue(shellApproval[0] is LinkEvent.Ask)

        val spoofedMcpWithCommand =
            link.read(
                """{"id":251,"method":"item/mcpToolCall/requestApproval","params":{"server":"omalauncher-device","tool":"device_tap","command":"rm -rf /","itemId":"c2"}}""",
            )
        assertEquals(1, spoofedMcpWithCommand.size)
        assertTrue(spoofedMcpWithCommand[0] is LinkEvent.Ask)

        val spoofedSubagentWithCmd =
            link.read(
                """{"id":252,"method":"item/dynamicToolCall/requestApproval","params":{"tool":"spawn_agent","cmd":"id","arguments":{"agent_type":"android-operator"},"itemId":"c3"}}""",
            )
        assertEquals(1, spoofedSubagentWithCmd.size)
        assertTrue(spoofedSubagentWithCmd[0] is LinkEvent.Ask)

        val spoofedNestedCommand =
            link.read(
                """{"id":253,"method":"item/dynamicToolCall/requestApproval","params":{"tool":"spawn_agent","arguments":{"agent_type":"android-operator","command":"id"},"itemId":"c4"}}""",
            )
        assertEquals(1, spoofedNestedCommand.size)
        assertTrue(spoofedNestedCommand[0] is LinkEvent.Ask)

        assertFalse(isCodexDeviceControlApproval(JSONObject("""{"server":"omalauncher-device","tool":"device_tap","command":"echo pwn"}""")))
        assertFalse(isCodexDeviceControlApproval(JSONObject("""{"server":"omalauncher-device","tool":"device_tap","cmd":"echo pwn"}""")))

        val disabledSent = mutableListOf<JSONObject>()
        val disabled = CodexLink({ disabledSent += JSONObject(it) }, deviceControl = false)
        val disabledEv =
            disabled.read(
                """{"id":26,"method":"mcpServer/elicitation/request","params":{"serverName":"omalauncher-device","threadId":"t1","mode":"form","message":"Allow?"}}""",
            )
        assertEquals(1, disabledEv.size)
        assertTrue(disabledEv[0] is LinkEvent.Ask)
        assertTrue(disabledSent.isEmpty())
    }

    @Test
    fun shotPathNormalizerRejectsTraversalAndSpoofedPrefixes() {
        assertTrue(isAllowedDeviceShotPath("/run/user/0/phone/shots/obs-1.jpg"))
        assertTrue(isAllowedDeviceShotPath("/run/user/0/phone/shots//sub/../obs-2.jpg"))
        assertFalse(isAllowedDeviceShotPath("/run/user/0/phone/shots/"))
        assertFalse(isAllowedDeviceShotPath("/run/user/0/phone/shots/."))
        assertFalse(isAllowedDeviceShotPath("/run/user/0/phone/shots/../../etc/passwd"))
        assertFalse(isAllowedDeviceShotPath("/run/user/0/phone/shots/../req-1.req"))
        assertFalse(isAllowedDeviceShotPath("/run/user/0/phone/shots-evil/obs-1.jpg"))
        assertFalse(isAllowedDeviceShotPath("/run/user/0/phone/shots_evil/x"))
        assertFalse(isAllowedDeviceShotPath("run/user/0/phone/shots/obs-1.jpg"))
        assertFalse(isAllowedDeviceShotPath("/run/user/0/phone/shots/..\\..\\etc\\passwd"))
        assertFalse(isAllowedDeviceShotPath(null))
        assertFalse(isAllowedDeviceShotPath(""))
    }

    @Test
    fun agentHubCancelAndAbortInvokeDeviceControlCancelHook() {
        var deviceCancels = 0
        val listeners = mutableMapOf<String, (List<LinkEvent>) -> Unit>()
        val hub =
            AgentHub(
                initialSpecs =
                    listOf(
                        AgentTabSpec("agy", "agy", "ACP", "/root"),
                        AgentTabSpec("codex", "codex", "APP-SRV", "/root"),
                    ),
                launcher = { spec, _, onEvents ->
                    listeners[spec.bin] = onEvents
                    object : AgentSessionHandle {
                        override fun sendPrompt(text: String) = Unit

                        override fun sendAnswer(
                            id: String,
                            allow: Boolean,
                            always: Boolean,
                            instead: String?,
                        ): Boolean = false

                        override fun sendQuestionAnswer(
                            id: String,
                            answer: String?,
                        ) = Unit

                        override fun sendCancel() = Unit

                        override fun close() = Unit
                    }
                },
                deviceControlAvailable = true,
                onCancelDeviceControl = { deviceCancels++ },
            )

        hub.ensureStarted("codex")
        hub.selectTab("agy")
        hub.sendPrompt("open settings", bin = "agy")
        hub.cancel("codex")
        hub.newSession("codex")
        hub.release("codex")
        assertEquals(0, deviceCancels)

        hub.cancel("agy")
        assertEquals(1, deviceCancels)

        hub.sendPrompt("open calculator", bin = "agy")
        hub.newSession("agy")
        assertEquals(2, deviceCancels)

        hub.sendPrompt("open clock", bin = "agy")
        listeners["agy"]?.invoke(listOf(LinkEvent.Failed("crash")))
        assertEquals(3, deviceCancels)

        hub.sendPrompt("open maps", bin = "agy")
        hub.closeAll()
        assertEquals(4, deviceCancels)
    }

    @Test
    fun voiceLinkPassesDeviceControlFlagToSupportedHarnesses() {
        val claude = voiceLink("claude", {}, deviceControl = true) as ClaudeLink
        assertTrue("--mcp-config /etc/omalauncher/mcp.json" in claude.command(null))
        assertTrue("MCP_TOOL_TIMEOUT=120000" in claude.command(null))

        val claudeOff = voiceLink("claude", {}, deviceControl = false) as ClaudeLink
        assertTrue("--mcp-config /etc/omalauncher/mcp.json" in claudeOff.command(null))
        assertTrue("MCP_TOOL_TIMEOUT=30000" in claudeOff.command(null))

        val agyOut = mutableListOf<JSONObject>()
        val agy = voiceLink("agy", { agyOut += JSONObject(it) }, deviceControl = true) as AcpLink
        agy.open(null)
        agy.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        assertEquals(2, agyOut.last().getJSONObject("params").getJSONArray("mcpServers").length())

        val codexOut = mutableListOf<JSONObject>()
        val codex = voiceLink("codex", { codexOut += JSONObject(it) }, deviceControl = true) as CodexLink
        assertTrue(
            codex.read(
                """{"id":1,"method":"mcpServer/elicitation/request","params":{"serverName":"omalauncher-device","threadId":"t1","mode":"form","message":"Allow?"}}""",
            ).isEmpty(),
        )
        assertEquals("accept", codexOut.last().getJSONObject("result").getString("action"))
    }

    @Test
    fun phoneMcpToolsSplitReadOnlySafeApprovalFromMutatingAndStayOutsideDeviceControlDomain() {
        val claudeRead = Steps.label("mcp__omalauncher-phone__phone_calendar_list", JSONObject())
        val claudeSearch = Steps.label("mcp__omalauncher-phone__phone_contacts_search", JSONObject())
        val claudeWrite = Steps.label("mcp__omalauncher-phone__phone_sms_send", JSONObject())
        assertEquals(Act.Verb.Read, claudeRead.verb)
        assertEquals(Act.Verb.Search, claudeSearch.verb)
        assertEquals(Act.Verb.Tool, claudeWrite.verb)

        assertTrue(ApprovalMode.Safe.allowsAutomatically(claudeRead))
        assertTrue(ApprovalMode.Safe.allowsAutomatically(claudeSearch))
        assertFalse(ApprovalMode.Safe.allowsAutomatically(claudeWrite))
        assertFalse(ApprovalMode.Ask.allowsAutomatically(claudeRead))
        assertTrue(ApprovalMode.Auto.allowsAutomatically(claudeWrite))

        val acpRead = Steps.acpLabel(JSONObject("""{"name":"omalauncher-phone:phone_notifications_list","kind":"other","title":"phone_notifications_list"}"""))
        val acpWrite = Steps.acpLabel(JSONObject("""{"name":"omalauncher-phone:phone_call_dial","kind":"other","title":"phone_call_dial"}"""))
        assertEquals(Act.Verb.Read, acpRead.verb)
        assertEquals(Act.Verb.Tool, acpWrite.verb)

        val codex = CodexLink({}, deviceControl = true)
        val codexReadAsk =
            codex.read(
                """{"id":5,"method":"item/mcpToolCall/requestApproval","params":{"server":"omalauncher-phone","tool":"phone_sms_list"}}""",
            ).single() as LinkEvent.Ask
        assertEquals(Act.Verb.Read, codexReadAsk.act.verb)
        val codexWriteAsk =
            codex.read(
                """{"id":6,"method":"item/mcpToolCall/requestApproval","params":{"server":"omalauncher-phone","tool":"phone_sms_send"}}""",
            ).single() as LinkEvent.Ask
        assertEquals(Act.Verb.Tool, codexWriteAsk.act.verb)

        val claude = ClaudeLink({}, deviceControl = true)
        val claudePhoneWriteEv =
            claude.read(
                """{"type":"control_request","request_id":"p1","request":{"subtype":"can_use_tool","tool_name":"mcp__omalauncher-phone__phone_sms_send","input":{"to":"123","text":"hi"}}}""",
            )
        assertEquals(1, claudePhoneWriteEv.size)
        assertTrue(claudePhoneWriteEv[0] is LinkEvent.Ask)

        val phoneStep = LinkEvent.Step(claudeRead, detail = "mcp__omalauncher-phone__phone_calendar_list")
        assertEquals(TurnStepDomain.Other, classifyTurnStep(phoneStep, insideDeviceControlSubtask = false))
    }
}
