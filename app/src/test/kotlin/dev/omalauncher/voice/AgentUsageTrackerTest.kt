package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AgentUsageTrackerTest {
    @Test
    fun aggregatesSpendAndQuotaWindowsAcrossTurnsAndPersists() {
        var now = 1_764_720_000_000L
        val dir = Files.createTempDirectory("usage-tracker").toFile()
        try {
            val file = File(dir, "usage-daily.json")
            val tracker = AgentUsageTracker(file) { now }
            assertEquals(UsageQuotaState.Empty, tracker.snapshot("claude"))
            assertNull(AgentUsageTracker.formatCompactBadge(tracker.snapshot("claude")))

            tracker.recordTurn("claude")
            val spend =
                tracker.recordTelemetry(
                    "claude",
                    LinkEvent.Telemetry(inputTokens = 12_000L, outputTokens = 3_000L, costUsd = 0.14),
                )
            assertTrue(spend is UsageQuotaState.Spend)
            assertEquals("$0.14", AgentUsageTracker.formatCompactBadge(spend))

            val quota =
                tracker.recordTelemetry(
                    "codex",
                    LinkEvent.Telemetry(
                        inputTokens = 4_000L,
                        outputTokens = 1_200L,
                        primaryLimitPercent = 38,
                        secondaryLimitPercent = 52,
                        limitResetAtMs = now + 3_600_000L,
                    ),
                )
            assertTrue(quota is UsageQuotaState.QuotaWindow)
            assertEquals("38%", AgentUsageTracker.formatCompactBadge(quota))

            file.writeText(tracker.serializedPayload())
            val reloaded = AgentUsageTracker(file) { now }
            assertEquals("$0.14", AgentUsageTracker.formatCompactBadge(reloaded.snapshot("claude")))
            assertEquals("38%", AgentUsageTracker.formatCompactBadge(reloaded.snapshot("codex")))

            now += 26 * 3_600_000L
            assertEquals(UsageQuotaState.Empty, reloaded.snapshot("claude"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun claudeLinkParsesCostAndTokensAndCodexLinkParsesRateLimits() {
        val claude = ClaudeLink({})
        val claudeEvents =
            claude.read(
                """{"type":"result","total_cost_usd":0.23,"usage":{"input_tokens":8000,"output_tokens":1500,"cache_read_input_tokens":500,"cache_creation_input_tokens":0}}""",
            )
        val ct = claudeEvents.filterIsInstance<LinkEvent.Telemetry>().single()
        assertEquals(8500L, ct.inputTokens)
        assertEquals(1500L, ct.outputTokens)
        assertEquals(0.23, ct.costUsd ?: 0.0, 0.0001)

        val codex = CodexLink({})
        val limitEvents =
            codex.read(
                """{"method":"account/rateLimits/updated","params":{"rateLimits":{"primary":{"usedPercent":44,"resetsAt":1764730000},"secondary":{"usedPercent":61}}}}""",
            )
        val lt = limitEvents.filterIsInstance<LinkEvent.Telemetry>().single()
        assertEquals(44, lt.primaryLimitPercent)
        assertEquals(61, lt.secondaryLimitPercent)
        assertEquals(1_764_730_000_000L, lt.limitResetAtMs)
    }

    @Test
    fun parsesAgyUsageAndCodexWeeklyRemainingAndSessionMetadata() {
        val agyJson =
            """
            {
              "status": "SUCCESS",
              "command": {
                "name": "usage",
                "data": {
                  "groups": [
                    {
                      "name": "Gemini Models",
                      "buckets": [
                        {"id": "gemini-weekly", "window": "weekly", "remaining_fraction": 0.13598, "reset_time": "2026-12-08T06:51:47Z"},
                        {"id": "gemini-5h", "window": "5h", "remaining_fraction": 0.85242, "reset_time": "2026-12-03T23:02:42Z"}
                      ]
                    },
                    {
                      "name": "Claude and GPT models",
                      "buckets": [
                        {"id": "3p-weekly", "window": "weekly", "remaining_fraction": 0.7282, "reset_time": "2026-12-06T23:55:00Z"}
                      ]
                    }
                  ]
                }
              }
            }
            """.trimIndent()
        val gemini = AgentUsageTracker.parseAgyUsageJson(agyJson, "Gemini 4 Neon")
        assertEquals(14, gemini?.weeklyRemainingPercent)
        assertEquals(85, gemini?.fiveHourRemainingPercent)
        assertTrue((gemini?.weeklyResetAtMs ?: 0L) > 0L)

        val claudeGroup = AgentUsageTracker.parseAgyUsageJson(agyJson, "Claude Opus 5.5")
        assertEquals(73, claudeGroup?.weeklyRemainingPercent)

        val (agyModel, agyEffort) = AgentUsageTracker.parseAgySettingsJson("""{"model":"Gemini 4 Neon (XHigh)"}""")
        assertEquals("Gemini 4 Neon", agyModel)
        assertEquals("xhigh", agyEffort)

        val (codexModel, codexEffort) = AgentUsageTracker.parseCodexConfigToml("model = \"gpt-6.2-sol\"\nmodel_reasoning_effort = \"max\"\n[tui]\nfoo = 1\n")
        assertEquals("gpt-6.2-sol", codexModel)
        assertEquals("max", codexEffort)

        val codexLines =
            listOf(
                """{"type":"turn_context","payload":{"cwd":"/root/.config/omalauncher/widgets","model":"gpt-6.2-sol","collaboration_mode":{"settings":{"reasoning_effort":"high"}}}}""",
                """{"type":"event_msg","payload":{"type":"token_count","info":{"last_token_usage":{"total_tokens":50000},"model_context_window":500000},"rate_limits":{"primary":{"used_percent":94.0,"window_minutes":10080,"resets_at":1796791670}}}}""",
            )
        val codexTail = AgentUsageTracker.parseCodexSessionTail(codexLines)
        assertEquals("gpt-6.2-sol", codexTail?.model)
        assertEquals("high", codexTail?.effort)
        assertEquals("/root/.config/omalauncher/widgets", codexTail?.cwd)
        assertEquals(10, codexTail?.contextPercent)
        assertEquals(50_000L, codexTail?.contextUsedTokens)
        assertEquals(500_000L, codexTail?.contextWindowTokens)
        assertEquals(6, codexTail?.weeklyRemainingPercent)

        val tracker = AgentUsageTracker(null)
        val q = tracker.recordTelemetry("agy", gemini!!)
        assertEquals("14%", AgentUsageTracker.formatCompactBadge(q))
        assertEquals(14, AgentUsageTracker.compactRingPercent(q))
        assertTrue(AgentUsageTracker.isRemainingQuota(q))
    }
}
