package dev.omalauncher.linux

import org.junit.Assert.*
import org.junit.Test

class GooseLinuxTest {
    @Test fun onlyTheConfirmedGroupAndVersionsCanBeApplied() {
        val tool = ToolUpdate("Codex", "1", "2")
        val shown = PendingUpdates(listOf("bash 1 → 2", "vim 3 → 4"), listOf(tool), 1000)
        val fresh = shown.copy(checkedAt = 2000, packages = shown.packages.reversed())
        val newer = fresh.copy(tools = listOf(tool.copy(latest = "3")))
        val extra = fresh.copy(packages = fresh.packages + "nano 1 → 2")
        assertTrue(fresh.matchesConfirmation(UpdateGroup.Linux, shown, 2001))
        assertTrue(newer.matchesConfirmation(UpdateGroup.Linux, shown, 2001))
        assertFalse(newer.matchesConfirmation(UpdateGroup.Tools, shown, 2001))
        assertFalse(extra.matchesConfirmation(UpdateGroup.Linux, shown, 2001))
        assertTrue(extra.matchesConfirmation(UpdateGroup.Tools, shown, 2001))
        assertFalse(fresh.copy(toolsFailed = true).matchesConfirmation(UpdateGroup.Tools, shown, 2001))
        assertFalse(fresh.copy(error = 1).matchesConfirmation(UpdateGroup.Linux, shown, 2001))
        assertFalse(fresh.matchesConfirmation(UpdateGroup.Tools, shown, 86401000))
    }

    @Test fun interruptedUpdateRestoresOnlyHealthChecks() {
        val dir = kotlin.io.path.createTempDirectory("verify").toFile()
        try {
            val file = java.io.File(dir, "check.json")
            assertNull(UpdateVerification.read(file))
            val before = PendingUpdates(listOf("pkg 1 → 2"), listOf(ToolUpdate("Codex", "1", "2")), 1000)
            UpdateVerification(UpdateGroup.Tools, listOf("codex", "missing", "hermes"), before).write(file)
            val tools = requireNotNull(UpdateVerification.read(file)).script()
            assertTrue(tools.contains("codex") && tools.contains("--version"))
            assertFalse("upgrade" in tools || "pacman" in tools || "missing" in tools || "hermes" in tools)
            UpdateVerification.forgetRemoved(file, "codex")
            val retry = requireNotNull(UpdateVerification.read(file))
            assertFalse("codex" in retry.script())
            assertEquals(before.tools, retry.before.tools)
            UpdateVerification(UpdateGroup.Linux, emptyList(), before).write(file)
            val restored = requireNotNull(UpdateVerification.read(file))
            val after = before.copy(packages = listOf("pkg 2 → 3"))
            assertTrue(after.confirms(restored.group, restored.before))
            assertFalse(before.confirms(restored.group, restored.before))
            val linux = requireNotNull(UpdateVerification.read(file)).script()
            assertTrue("pacman -Dk" in linux && "pacman -Q" in linux && "/bin/sh" in linux)
            assertFalse("-S" in linux || "mise" in linux)
            file.writeText("{}")
            assertNull(UpdateVerification.read(file))
            val recovery = UpdateVerification.recoveryScript(listOf("codex"))
            assertTrue("pacman -Dk" in recovery && "codex" in recovery)
            assertFalse("upgrade" in recovery || "-S" in recovery)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun proxyEndpoints() {
        for (text in listOf("localhost:1", "x.example:65535", "[::1]:8080", "127.0.0.1:80")) {
            val parsed = requireNotNull(LinuxProxy.parse(" $text "))
            assertEquals(text, parsed.endpoint)
            assertTrue("HTTPS_PROXY=http://$text" in parsed.environment)
        }
        for (text in listOf("", "host", ":443", "x:0", "x:65536", "127.00.0.1:88", "1.1.1:80", "[bad]:1",
                "x y:22", "http://host:80", "user:pass@host:80", "a\nb:80", "bad:12/x", "a.:1", "256.0.0.1:1")) {
            assertNull(text, LinuxProxy.parse(text))
        }
    }

    @Test fun manualProxyCannotBeReplacedByAnAddress() {
        val home = kotlin.io.path.createTempDirectory("manual-proxy").toFile()
        try {
            val file = java.io.File(home, ProxyBridge.CONFIG_REL_PATH)
            assertFalse(LinuxProxy.hasManualConfig(home))
            file.parentFile?.mkdirs()
            for (json in listOf("{}", "{broken", """{"enabled":true}""")) {
                file.writeText(json)
                assertTrue(LinuxProxy.hasManualConfig(home))
                assertEquals(json, file.readText())
            }
            file.writeText("""{"enabled":false}""")
            assertFalse(LinuxProxy.hasManualConfig(home))
        } finally {
            home.deleteRecursively()
        }
    }

    @Test fun incompletePackageChecksCannotConfirmAnUpgrade() {
        assertEquals(emptyList<String>(), parsePacman("\n"))
        val row = "bash 5.3-1 -> 5.3-2"
        assertEquals(listOf("bash 5.3-1 → 5.3-2 [ignored]"), parsePacman("$row [ignored]\n"))
        assertNull(parsePacman("bash 5.3-1 -> "))
        assertNull(parsePacman("$row\nerror: invalid database"))
        assertNull(parsePacman("error: database unavailable"))
    }

    @Test fun invalidReportsAreNotEmptyLists() {
        for (input in listOf("", "#mise-error", "[]", "{error:true}", "{node:{}}", "{node:{latest:4}}")) assertNull(parseMise(input))
        assertEquals(emptyList<ToolUpdate>(), parseMise("{}"))
        assertEquals("b", parseMise("""{"node":{"current":"a","latest":"b"}}""")!!.single().latest)
    }

    @Test fun toolsWithoutAnAgentNameKeepTheirOwnPackageName() {
        val tools = parseMise("""{"node":{"current":"1","latest":"2"},"jq":{"name":"","latest":"3"},"npm:claude":{"name":"claude","latest":"4"}}""")!!
        assertEquals(setOf("node", "jq", "Claude Code"), tools.map { it.name }.toSet())
        assertNull(parseMise("""{"":{"latest":"1"}}"""))
    }

    @Test fun partialMiseOutputCannotAuthorizeAnUpgrade() {
        val prefix = """{"codex":{"current":"1","latest":"2"}}"""
        assertNull(parseMise(prefix + "\n#mise-error"))
        assertNull(parseMise("{}\n#mise-error"))
        assertNull(parseMise(prefix + "\n{}"))
        assertEquals("Codex", parseMise(prefix + "\n ")!!.single().name)
    }

    @Test fun partialUpgradeChecksOnlyTheRequestedGroup() {
        val codex = ToolUpdate("Codex", "1", "2")
        val claude = ToolUpdate("Claude Code", "1", "2")
        val before = PendingUpdates(listOf("pkg 1 → 2"), listOf(codex, claude), 1000)
        val after = before.copy(checkedAt = 2000, tools = listOf(claude))
        assertFalse(after.confirms(UpdateGroup.Tools, before))
        assertFalse(after.confirms(UpdateGroup.Linux, before))
        assertFalse(after.copy(packages = listOf("pkg 1 → 3")).confirms(UpdateGroup.Linux, before))
        assertTrue(after.copy(packages = listOf("pkg 2 → 3")).confirms(UpdateGroup.Linux, before))
        assertTrue(after.copy(tools = emptyList()).confirms(UpdateGroup.Tools, before))
        assertTrue(after.copy(packages = emptyList(), toolsFailed = true).confirms(UpdateGroup.Linux, before))
        assertFalse(after.copy(tools = emptyList(), toolsFailed = true).confirms(UpdateGroup.Tools, before))
        assertFalse(after.copy(packages = emptyList(), error = 1).confirms(UpdateGroup.Linux, before))
        assertTrue(after.copy(tools = listOf(claude.copy(current = "2", latest = "3"))).confirms(UpdateGroup.Tools, before))
    }

    @Test fun scopeAndFreshness() {
        val tools = listOf(ToolUpdate("agent", "a", "b"))
        for (size in listOf(0, 9, 10, 11, 30)) {
            val data = PendingUpdates(List(size) { "pkg$it" }, tools, 1000)
            assertEquals(size != 0, data.canApply(UpdateGroup.Linux, 1001))
            assertTrue(data.canApply(UpdateGroup.Tools, 1001))
            assertFalse(data.copy(toolsFailed = true).canApply(UpdateGroup.Tools, 1001))
            for (group in UpdateGroup.entries) {
                assertFalse(data.canApply(group, 999))
                assertFalse(data.canApply(group, 86401000))
                assertFalse(data.copy(error = 1).canApply(group, 1001))
            }
        }
        assertFalse("mise" in SystemUpdates.LINUX_SCRIPT)
        assertFalse("pacman" in SystemUpdates.TOOLS_SCRIPT)
        assertTrue("--no-prune" in SystemUpdates.TOOLS_SCRIPT)
        assertFalse("-Sc" in SystemUpdates.LINUX_SCRIPT)
    }
}
