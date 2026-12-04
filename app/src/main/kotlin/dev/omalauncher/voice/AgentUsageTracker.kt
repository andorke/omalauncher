package dev.omalauncher.voice

import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

sealed interface UsageQuotaState {
    data object Empty : UsageQuotaState

    data class QuotaWindow(
        val primaryPercent: Int,
        val secondaryPercent: Int?,
        val resetAtMs: Long?,
        val costUsd: Double,
        val totalTokens: Long,
        val turnsToday: Int,
        val weeklyRemainingPercent: Int? = null,
        val weeklyResetAtMs: Long? = null,
        val fiveHourRemainingPercent: Int? = null,
        val fiveHourResetAtMs: Long? = null,
    ) : UsageQuotaState

    data class Spend(
        val costUsd: Double,
        val totalTokens: Long,
        val turnsToday: Int,
    ) : UsageQuotaState
}

data class AgentDailyUsage(
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val costUsd: Double = 0.0,
    val turns: Int = 0,
    val primaryLimitPercent: Int? = null,
    val secondaryLimitPercent: Int? = null,
    val limitResetAtMs: Long? = null,
    val weeklyRemainingPercent: Int? = null,
    val weeklyResetAtMs: Long? = null,
    val fiveHourRemainingPercent: Int? = null,
    val fiveHourResetAtMs: Long? = null,
) {
    val totalTokens: Long get() = inputTokens + outputTokens

    fun toQuotaState(): UsageQuotaState =
        when {
            weeklyRemainingPercent != null || fiveHourRemainingPercent != null || primaryLimitPercent != null ->
                UsageQuotaState.QuotaWindow(
                    primaryPercent = (primaryLimitPercent ?: weeklyRemainingPercent?.let { 100 - it } ?: fiveHourRemainingPercent?.let { 100 - it } ?: 0).coerceIn(0, 100),
                    secondaryPercent = secondaryLimitPercent?.coerceIn(0, 100),
                    resetAtMs = limitResetAtMs ?: weeklyResetAtMs ?: fiveHourResetAtMs,
                    costUsd = costUsd,
                    totalTokens = totalTokens,
                    turnsToday = turns,
                    weeklyRemainingPercent = weeklyRemainingPercent?.coerceIn(0, 100),
                    weeklyResetAtMs = weeklyResetAtMs,
                    fiveHourRemainingPercent = fiveHourRemainingPercent?.coerceIn(0, 100),
                    fiveHourResetAtMs = fiveHourResetAtMs,
                )
            costUsd > 0.0 || totalTokens > 0L || turns > 0 ->
                UsageQuotaState.Spend(
                    costUsd = costUsd,
                    totalTokens = totalTokens,
                    turnsToday = turns,
                )
            else -> UsageQuotaState.Empty
        }

    fun toJson(): JSONObject =
        JSONObject()
            .put("inputTokens", inputTokens)
            .put("outputTokens", outputTokens)
            .put("costUsd", costUsd)
            .put("turns", turns)
            .apply {
                primaryLimitPercent?.let { put("primaryLimitPercent", it) }
                secondaryLimitPercent?.let { put("secondaryLimitPercent", it) }
                limitResetAtMs?.let { put("limitResetAtMs", it) }
                weeklyRemainingPercent?.let { put("weeklyRemainingPercent", it) }
                weeklyResetAtMs?.let { put("weeklyResetAtMs", it) }
                fiveHourRemainingPercent?.let { put("fiveHourRemainingPercent", it) }
                fiveHourResetAtMs?.let { put("fiveHourResetAtMs", it) }
            }

    companion object {
        fun fromJson(obj: JSONObject): AgentDailyUsage =
            AgentDailyUsage(
                inputTokens = obj.optLong("inputTokens", 0L).coerceAtLeast(0L),
                outputTokens = obj.optLong("outputTokens", 0L).coerceAtLeast(0L),
                costUsd = obj.optDouble("costUsd", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0,
                turns = obj.optInt("turns", 0).coerceAtLeast(0),
                primaryLimitPercent = if (obj.has("primaryLimitPercent") && !obj.isNull("primaryLimitPercent")) obj.optInt("primaryLimitPercent").coerceIn(0, 100) else null,
                secondaryLimitPercent = if (obj.has("secondaryLimitPercent") && !obj.isNull("secondaryLimitPercent")) obj.optInt("secondaryLimitPercent").coerceIn(0, 100) else null,
                limitResetAtMs = if (obj.has("limitResetAtMs") && !obj.isNull("limitResetAtMs")) obj.optLong("limitResetAtMs") else null,
                weeklyRemainingPercent = if (obj.has("weeklyRemainingPercent") && !obj.isNull("weeklyRemainingPercent")) obj.optInt("weeklyRemainingPercent").coerceIn(0, 100) else null,
                weeklyResetAtMs = if (obj.has("weeklyResetAtMs") && !obj.isNull("weeklyResetAtMs")) obj.optLong("weeklyResetAtMs") else null,
                fiveHourRemainingPercent = if (obj.has("fiveHourRemainingPercent") && !obj.isNull("fiveHourRemainingPercent")) obj.optInt("fiveHourRemainingPercent").coerceIn(0, 100) else null,
                fiveHourResetAtMs = if (obj.has("fiveHourResetAtMs") && !obj.isNull("fiveHourResetAtMs")) obj.optLong("fiveHourResetAtMs") else null,
            )
    }
}

class AgentUsageTracker(
    private val file: File?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var dayKey: String = todayKey()
    private val byBin = LinkedHashMap<String, AgentDailyUsage>()

    init {
        load()
    }

    fun snapshot(bin: String): UsageQuotaState {
        rollDayIfNeeded()
        return (byBin[bin] ?: AgentDailyUsage()).toQuotaState()
    }

    fun allSnapshots(): Map<String, UsageQuotaState> {
        rollDayIfNeeded()
        return byBin.mapValues { it.value.toQuotaState() }
    }

    fun totalCostToday(): Double {
        rollDayIfNeeded()
        return byBin.values.sumOf { it.costUsd }
    }

    fun totalTokensToday(): Long {
        rollDayIfNeeded()
        return byBin.values.sumOf { it.totalTokens }
    }

    fun recordTurn(bin: String): UsageQuotaState {
        rollDayIfNeeded()
        val cur = byBin[bin] ?: AgentDailyUsage()
        val next = cur.copy(turns = cur.turns + 1)
        byBin[bin] = next
        return next.toQuotaState()
    }

    fun recordTelemetry(
        bin: String,
        telemetry: LinkEvent.Telemetry,
    ): UsageQuotaState {
        rollDayIfNeeded()
        val cur = byBin[bin] ?: AgentDailyUsage()
        val next =
            cur.copy(
                inputTokens = cur.inputTokens + (telemetry.inputTokens?.coerceAtLeast(0L) ?: 0L),
                outputTokens = cur.outputTokens + (telemetry.outputTokens?.coerceAtLeast(0L) ?: 0L),
                costUsd = cur.costUsd + (telemetry.costUsd?.takeIf { !it.isNaN() && it > 0.0 } ?: 0.0),
                primaryLimitPercent = telemetry.primaryLimitPercent?.coerceIn(0, 100) ?: cur.primaryLimitPercent,
                secondaryLimitPercent = telemetry.secondaryLimitPercent?.coerceIn(0, 100) ?: cur.secondaryLimitPercent,
                limitResetAtMs = telemetry.limitResetAtMs ?: cur.limitResetAtMs,
                weeklyRemainingPercent = telemetry.weeklyRemainingPercent?.coerceIn(0, 100) ?: cur.weeklyRemainingPercent,
                weeklyResetAtMs = telemetry.weeklyResetAtMs ?: cur.weeklyResetAtMs,
                fiveHourRemainingPercent = telemetry.fiveHourRemainingPercent?.coerceIn(0, 100) ?: cur.fiveHourRemainingPercent,
                fiveHourResetAtMs = telemetry.fiveHourResetAtMs ?: cur.fiveHourResetAtMs,
            )
        byBin[bin] = next
        return next.toQuotaState()
    }

    fun serializedPayload(): String {
        rollDayIfNeeded()
        val agents = JSONObject()
        for ((bin, u) in byBin) agents.put(bin, u.toJson())
        return JSONObject()
            .put("day", dayKey)
            .put("agents", agents)
            .toString()
    }

    fun load() {
        val f = file ?: return
        if (!f.isFile) return
        val parsed = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return
        val savedDay = parsed.optString("day")
        if (savedDay != todayKey()) return
        dayKey = savedDay
        byBin.clear()
        val agents = parsed.optJSONObject("agents") ?: return
        val keys = agents.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            agents.optJSONObject(k)?.let { byBin[k] = AgentDailyUsage.fromJson(it) }
        }
    }

    private fun rollDayIfNeeded() {
        val today = todayKey()
        if (today != dayKey) {
            dayKey = today
            byBin.clear()
        }
    }

    private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(clock()))

    companion object {
        fun formatCompactBadge(state: UsageQuotaState): String? =
            when (state) {
                UsageQuotaState.Empty -> null
                is UsageQuotaState.QuotaWindow -> {
                    val pct = state.weeklyRemainingPercent ?: state.fiveHourRemainingPercent ?: state.primaryPercent
                    "$pct%"
                }
                is UsageQuotaState.Spend ->
                    when {
                        state.costUsd >= 0.01 -> formatUsd(state.costUsd)
                        state.totalTokens > 0L -> formatTokens(state.totalTokens)
                        state.turnsToday > 0 -> "${state.turnsToday}"
                        else -> null
                    }
            }

        fun compactRingPercent(state: UsageQuotaState): Int? =
            when (state) {
                is UsageQuotaState.QuotaWindow -> state.weeklyRemainingPercent ?: state.fiveHourRemainingPercent ?: state.primaryPercent
                else -> null
            }

        fun isRemainingQuota(state: UsageQuotaState): Boolean =
            state is UsageQuotaState.QuotaWindow && (state.weeklyRemainingPercent != null || state.fiveHourRemainingPercent != null)

        fun formatResetShort(
            resetAtMs: Long?,
            nowMs: Long = System.currentTimeMillis(),
            locale: Locale = Locale.getDefault(),
        ): String? {
            if (resetAtMs == null || resetAtMs <= 86_400_000L) return null
            val target = Calendar.getInstance().apply { timeInMillis = resetAtMs }
            val now = Calendar.getInstance().apply { timeInMillis = nowMs }
            val sameDay =
                target.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
                    target.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
            val pattern = if (sameDay) "HH:mm" else "EE dd.MM HH:mm"
            return SimpleDateFormat(pattern, locale).format(Date(resetAtMs)).lowercase(locale)
        }

        fun formatUsd(usd: Double): String =
            if (usd >= 10.0) String.format(Locale.US, "$%.1f", usd) else String.format(Locale.US, "$%.2f", usd)

        fun formatTokens(tokens: Long): String =
            when {
                tokens >= 1_000_000L -> {
                    val raw = String.format(Locale.US, "%.1f", tokens / 1_000_000.0).removeSuffix(".0")
                    "${raw}M"
                }
                tokens >= 1_000L -> String.format(Locale.US, "%.0fk", tokens / 1_000.0)
                else -> tokens.toString()
            }

        fun parseAgyUsageJson(
            raw: String,
            modelHint: String? = null,
        ): LinkEvent.Telemetry? {
            val root =
                raw.lineSequence()
                    .map { it.trim() }
                    .filter { it.startsWith("{") && "\"groups\"" in it }
                    .mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
                    .firstOrNull()
                    ?: run {
                        val start = raw.indexOf('{')
                        val end = raw.lastIndexOf('}')
                        if (start < 0 || end <= start) return null
                        runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
                    }
                    ?: return null
            val groups = root.optJSONObject("command")?.optJSONObject("data")?.optJSONArray("groups") ?: return null
            val want3p = modelHint?.lowercase()?.let { "claude" in it || "gpt" in it } == true
            var chosen = groups.optJSONObject(0)
            for (i in 0 until groups.length()) {
                val g = groups.optJSONObject(i) ?: continue
                val name = g.optString("name").lowercase()
                val match = if (want3p) ("claude" in name || "gpt" in name || "3p" in name) else ("gemini" in name)
                if (match) {
                    chosen = g
                    break
                }
            }
            val buckets = chosen?.optJSONArray("buckets") ?: return null
            var weeklyRem: Int? = null
            var weeklyReset: Long? = null
            var fiveHourRem: Int? = null
            var fiveHourReset: Long? = null
            for (i in 0 until buckets.length()) {
                val b = buckets.optJSONObject(i) ?: continue
                val frac = b.optDouble("remaining_fraction", Double.NaN)
                if (frac.isNaN()) continue
                val pct = (frac * 100.0).roundToInt().coerceIn(0, 100)
                val resetMs = parseIsoMillis(b.optString("reset_time"))
                val win = b.optString("window").lowercase()
                val id = b.optString("id").lowercase()
                if (win == "weekly" || "week" in id || "7d" in id) {
                    weeklyRem = pct
                    weeklyReset = resetMs
                } else if (win == "5h" || "5h" in id || "five" in id) {
                    fiveHourRem = pct
                    fiveHourReset = resetMs
                }
            }
            if (weeklyRem == null && fiveHourRem == null) return null
            return LinkEvent.Telemetry(
                weeklyRemainingPercent = weeklyRem,
                weeklyResetAtMs = weeklyReset,
                fiveHourRemainingPercent = fiveHourRem,
                fiveHourResetAtMs = fiveHourReset,
            )
        }

        fun parseAgySettingsJson(raw: String): Pair<String?, String?> {
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null to null
            val model = obj.optString("model").takeIf { it.isNotEmpty() }
            val effort = obj.optString("effort").takeIf { it.isNotEmpty() }
            return parseModelAndEffort(model, effort)
        }

        fun parseCodexConfigToml(raw: String): Pair<String?, String?> {
            var model: String? = null
            var effort: String? = null
            for (line in raw.lineSequence()) {
                val trimmed = line.substringBefore('#').trim()
                if (trimmed.isEmpty() || trimmed.startsWith("[")) {
                    if (trimmed.startsWith("[")) break
                    continue
                }
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val key = trimmed.substring(0, eq).trim()
                val value = trimmed.substring(eq + 1).trim().trim('"', '\'')
                if (value.isEmpty()) continue
                when (key) {
                    "model" -> model = value
                    "model_reasoning_effort" -> effort = value.lowercase()
                }
            }
            return parseModelAndEffort(model, effort)
        }

        fun parseCodexSessionTitle(
            lines: List<String>,
            sessionId: String?,
        ): String? {
            var fallback: String? = null
            for (line in lines.asReversed()) {
                val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
                val name = obj.optString("thread_name").trim().takeIf { it.isNotEmpty() } ?: continue
                if (fallback == null) fallback = name
                if (sessionId != null && obj.optString("id") == sessionId) return name
            }
            return fallback
        }

        fun parseCodexSessionTail(lines: List<String>): LinkEvent.Telemetry? {
            var model: String? = null
            var effort: String? = null
            var cwd: String? = null
            var ctxPercent: Int? = null
            var ctxUsed: Long? = null
            var ctxWin: Long? = null
            var primaryPct: Int? = null
            var secondaryPct: Int? = null
            var resetMs: Long? = null
            var weeklyRem: Int? = null
            var weeklyReset: Long? = null
            var fiveHourRem: Int? = null
            var fiveHourReset: Long? = null

            for (line in lines.asReversed()) {
                if (line.isBlank() || line.first() != '{') continue
                val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
                when (obj.optString("type")) {
                    "turn_context" -> {
                        val p = obj.optJSONObject("payload") ?: continue
                        if (model == null) {
                            val m = p.optString("model").takeIf { it.isNotEmpty() }
                            val e =
                                p.optJSONObject("collaboration_mode")?.optJSONObject("settings")?.optString("reasoning_effort")?.takeIf { it.isNotEmpty() && it != "null" }
                                    ?: p.optString("reasoning_effort").takeIf { it.isNotEmpty() && it != "null" }
                            val parsed = parseModelAndEffort(m, e)
                            model = parsed.first
                            if (effort == null) effort = parsed.second
                        }
                        if (cwd == null) cwd = p.optString("cwd").trim().takeIf { it.isNotEmpty() }
                    }
                    "event_msg" -> {
                        val p = obj.optJSONObject("payload") ?: continue
                        if (p.optString("type") != "token_count") continue
                        if (ctxWin == null) {
                            val info = p.optJSONObject("info")
                            val last = info?.optJSONObject("last_token_usage")
                            val used = last?.optLong("total_tokens", 0L)?.takeIf { it > 0L }
                            val win = info?.optLong("model_context_window", 0L)?.takeIf { it > 0L }
                            if (used != null && win != null) {
                                ctxUsed = used
                                ctxWin = win
                                ctxPercent = ((used * 100L) / win).toInt().coerceIn(0, 100)
                            }
                        }
                        if (weeklyRem == null && fiveHourRem == null && primaryPct == null) {
                            val rl = codexRateLimits(p)
                            if (rl != null) {
                                primaryPct = rl.primaryLimitPercent
                                secondaryPct = rl.secondaryLimitPercent
                                resetMs = rl.limitResetAtMs
                                weeklyRem = rl.weeklyRemainingPercent
                                weeklyReset = rl.weeklyResetAtMs
                                fiveHourRem = rl.fiveHourRemainingPercent
                                fiveHourReset = rl.fiveHourResetAtMs
                            }
                        }
                    }
                }
                if (model != null && ctxWin != null && (weeklyRem != null || primaryPct != null)) break
            }
            if (model == null && effort == null && cwd == null && ctxWin == null && weeklyRem == null && fiveHourRem == null && primaryPct == null) {
                return null
            }
            return LinkEvent.Telemetry(
                model = model,
                effort = effort,
                contextPercent = ctxPercent,
                contextUsedTokens = ctxUsed,
                contextWindowTokens = ctxWin,
                primaryLimitPercent = primaryPct,
                secondaryLimitPercent = secondaryPct,
                limitResetAtMs = resetMs,
                weeklyRemainingPercent = weeklyRem,
                weeklyResetAtMs = weeklyReset,
                fiveHourRemainingPercent = fiveHourRem,
                fiveHourResetAtMs = fiveHourReset,
                cwd = cwd,
            )
        }

        private fun parseIsoMillis(iso: String?): Long? {
            val s = iso?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("1970-01-01") } ?: return null
            val core = s.substringBefore('.').removeSuffix("Z").substringBefore('+')
            val fmt =
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
            return runCatching { fmt.parse(core)?.time }.getOrNull()?.takeIf { it > 86_400_000L }
        }
    }
}
