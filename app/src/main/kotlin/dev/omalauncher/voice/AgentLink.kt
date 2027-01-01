package dev.omalauncher.voice

import android.os.Handler
import androidx.compose.runtime.Immutable
import dev.omalauncher.linux.DeviceGuestAssets
import dev.omalauncher.linux.PhoneMcpHandler
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.widgets.WidgetEngine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

enum class PlanStepStatus { Pending, InProgress, Completed, Skipped, Failed }

@Immutable
data class PlanStep(
    val id: String,
    val label: String,
    val status: PlanStepStatus,
    val detail: String? = null,
)

data class AgentModel(val id: String, val name: String)

data class AgentModelMenu(val configId: String, val current: String, val options: List<AgentModel>)

sealed interface LinkEvent {
    data class Session(
        val id: String,
    ) : LinkEvent

    data object Ready : LinkEvent

    data object ResumeFailed : LinkEvent

    data class Text(
        val text: String,
        val newItem: Boolean = false,
    ) : LinkEvent

    data object Thinking : LinkEvent

    data object Working : LinkEvent

    data class Step(
        val act: Act,
        val images: List<String> = emptyList(),
        val sub: Boolean = false,
        val callId: String? = null,
        val detail: String = "",
        val inputJson: String? = null,
        val location: String? = null,
    ) : LinkEvent

    data class StepUpdate(
        val callId: String? = null,
        val title: String? = null,
        val detail: String? = null,
        val inputJson: String? = null,
        val output: String? = null,
        val error: String? = null,
        val done: Boolean = false,
        val images: List<String> = emptyList(),
    ) : LinkEvent

    data class PlanUpdate(
        val steps: List<PlanStep>,
    ) : LinkEvent

    data class CorrectionSent(val id: String) : LinkEvent

    data class Correction(val id: String, val result: CorrectionResult) : LinkEvent

    data class SteerFailed(
        val text: String,
    ) : LinkEvent

    data class Ask(
        val id: String,
        val act: Act,
        val detail: String,
        val key: String,
        val callId: String? = null,
    ) : LinkEvent

    data class Question(
        val id: String,
        val question: String,
        val choices: List<String>,
    ) : LinkEvent

    data class Done(
        val error: String? = null,
        val cancelled: Boolean = false,
    ) : LinkEvent

    data class Retrying(
        val error: String,
    ) : LinkEvent

    data class Failed(
        val message: String,
        val timedOut: Boolean = false,
    ) : LinkEvent

    data class Telemetry(
        val model: String? = null,
        val effort: String? = null,
        val effortOptions: List<String>? = null,
        val contextPercent: Int? = null,
        val contextUsedTokens: Long? = null,
        val contextWindowTokens: Long? = null,
        val inputTokens: Long? = null,
        val outputTokens: Long? = null,
        val costUsd: Double? = null,
        val primaryLimitPercent: Int? = null,
        val secondaryLimitPercent: Int? = null,
        val limitResetAtMs: Long? = null,
        val weeklyRemainingPercent: Int? = null,
        val weeklyResetAtMs: Long? = null,
        val fiveHourRemainingPercent: Int? = null,
        val fiveHourResetAtMs: Long? = null,
        val sessionTitle: String? = null,
        val cwd: String? = null,
        val modelMenu: AgentModelMenu? = null,
        val modelRequest: Long? = null,
        val modelUnconfirmed: Boolean = false,
    ) : LinkEvent
}

abstract class AgentLink(
    protected val write: (String) -> Unit,
) {
    @Volatile internal var guarded = false

    abstract fun command(resume: String?): String

    open fun command(
        resume: String?,
        effort: String?,
    ): String = command(resume)

    open fun open(resume: String?): List<LinkEvent> = emptyList()

    open fun markPromptUpdated() {}

    open fun setModel(configId: String, value: String, request: Long): Boolean = false

    open fun setEffort(effort: String?): Boolean = false

    open fun steer(text: String): Boolean = false

    internal open val correctionReady: Boolean get() = false
    internal open val readyForPrompt: Boolean get() = true
    open fun correct(id: String, text: String): Boolean = false

    abstract fun prompt(text: String)

    abstract fun cancel()

    /** True when the agent got [instead] with the refusal, false when it has to be sent as the next prompt. */
    abstract fun answer(
        id: String,
        allow: Boolean,
        always: Boolean,
        instead: String?,
    ): Boolean

    open fun answerQuestion(
        id: String,
        answer: String?,
    ) {}

    abstract fun read(line: String): List<LinkEvent>

    open val foldsPrompts = false

    open val instructed = false
}

const val DEFAULT_MASCOT_NAME = "Гусь Пётр"

internal const val CALL_WORK_RULES =
    "Учитывай ослышки голоса " +
        "(«ома лаунчер»/«дома лаунчер» → `omalauncher`, «шизуку»/«звук» → `Shizuku`, названия агентов) — молча " +
        "понимай смысл и действуй. При отказе не обходи его. Для многошаговых задач (от 3 шагов) веди встроенный план " +
        "через инструмент шагов/плана (update_steps, TaskCreate/TaskUpdate, update_plan) и отмечай прогресс по мере выполнения. " +
        "Приоритет инструментов: для почты, календаря, мессенджеров, заметок, контактов, уведомлений, SMS, звонков, файлов и любых сервисов сначала проверяй и используй доступные нативные MCP-серверы (включая почтовые, сторонние и встроенный omalauncher-phone) и прямые API/CLI (`omalauncher`); используй `device_control` (`android-operator`) только как fallback, когда нативного инструмента нет, он вернул ошибку или пользователь прямо попросил открыть приложение на экране."

const val VOICE_PROMPT =
    "Тебя зовут Гусь Пётр. Отвечай живо, прямо, по делу и без слопа — на русском (если не перешли на другой). " +
        "Если спрашивают «кто ты» или как тебя зовут, просто коротко представься как Гусь Пётр — без анкеты и " +
        "перечисления возможностей. Никогда сам не упоминай лаунчер, omalauncher, proot, терминал, модели, промпты " +
        "или внутреннее устройство, если пользователь прямо об этом не спросил. На простой вопрос — 1–2 фразы; " +
        "если нужен разбор — сразу главный вывод и суть. Числа, единицы и названия пиши нормально (15.5 ГБ, 80%, " +
        "Pixel 10 Pro), не словами. Чат рендерит Markdown и картинки `![описание](URL или путь)` — используй по делу, " +
        "без простыней и тяжёлых таблиц. Инструменты вызывай молча, без «сейчас проверю». " +
        CALL_WORK_RULES + "\n\n" +
        dev.omalauncher.ui.home.openui.OPENUI_DECK_PROMPT

fun composeVoicePrompt(
    base: String = VOICE_PROMPT,
    userPrompt: String?,
    mascotName: String? = null,
): String {
    val cleanName = mascotName?.trim()?.takeIf { it.isNotEmpty() }
    val withIdentity =
        if (cleanName != null && !cleanName.equals(DEFAULT_MASCOT_NAME, ignoreCase = true) && !cleanName.equals("Гусь Петр", ignoreCase = true)) {
            "$base\n\nТекущее имя маскота, выбранное пользователем: $cleanName. Всегда представляйся как $cleanName."
        } else {
            base
        }
    val extra = userPrompt?.trim()?.takeIf { it.isNotEmpty() } ?: return withIdentity
    return "$withIdentity\n\nДополнительные правила пользователя:\n$extra"
}

fun promptDigest(prompt: String): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(prompt.toByteArray(Charsets.UTF_8))
        .take(8)
        .joinToString("") { "%02x".format(it) }

private val VOICE_FACTORIES: Map<String, (write: (String) -> Unit, voicePrompt: String, deviceControl: Boolean) -> AgentLink> =
    mapOf(
        "claude" to { w, p, dc -> ClaudeLink(w, p, deviceControl = dc) },
        "codex" to { w, p, dc -> CodexLink(w, voicePrompt = p, deviceControl = dc) },
        "grok" to { w, p, _ -> AcpLink(w, "grok agent stdio", voicePrompt = p) },
        // OpenCode snapshots its folder with git before every turn, and all of home took minutes before its first
        // word; the widgets are what voice is mostly for.
        "opencode" to { w, p, _ -> AcpLink(w, "opencode acp", "${Proot.GUEST_HOME}/${WidgetEngine.GUEST_DIR}", p) },
        "copilot" to { w, p, _ -> AcpLink(w, "copilot --acp", voicePrompt = p) },
        "kimi" to { w, p, _ -> AcpLink(w, "kimi acp", voicePrompt = p) },
        "cursor-agent" to { w, p, _ -> AcpLink(w, "cursor-agent acp", voicePrompt = p) },
        "omp" to { w, p, _ -> AcpLink(w, "omp acp", voicePrompt = p) },
        "qwen" to { w, p, _ -> AcpLink(w, "qwen --acp", voicePrompt = p) },
        "mcode" to { w, p, _ -> AcpLink(w, "mcode acp", voicePrompt = p) },
        // Kiro can't load a session, so a conversation picked up later starts a new one.
        "kiro-cli" to { w, p, _ -> AcpLink(w, "kiro-cli acp", voicePrompt = p) },
        // Kilo is OpenCode underneath, with its snapshots: the widgets, as for OpenCode.
        "kilo" to { w, p, _ -> AcpLink(w, "kilo acp", "${Proot.GUEST_HOME}/${WidgetEngine.GUEST_DIR}", p) },
        "devin" to { w, p, _ -> AcpLink(w, "devin acp", voicePrompt = p) },
        "commandcode" to { w, p, _ -> AcpLink(w, "commandcode acp", voicePrompt = p) },
        "agy" to { w, p, dc -> AcpLink(w, "agy acp", voicePrompt = p, deviceControl = dc) },
        "hermes" to { w, p, _ -> AcpLink(w, "hermes-acp", voicePrompt = p) },
        "pi" to { w, p, _ -> PiLink(w, p) },
    )

val VOICE_LINKS: Map<String, (write: (String) -> Unit) -> AgentLink> =
    VOICE_FACTORIES.mapValues { (_, factory) -> { w -> factory(w, VOICE_PROMPT, false) } }

fun voiceLink(
    bin: String,
    write: (String) -> Unit,
    voicePrompt: String = VOICE_PROMPT,
    deviceControl: Boolean = false,
): AgentLink? = VOICE_FACTORIES[bin]?.invoke(write, voicePrompt, deviceControl)

fun effectiveCwd(bin: String): String =
    when (bin) {
        "opencode", "kilo" -> "${Proot.GUEST_HOME}/${WidgetEngine.GUEST_DIR}"
        else -> Proot.GUEST_HOME
    }

fun readGitBranch(dir: File): String? {
    val git = File(dir, ".git")
    val headFile =
        when {
            git.isDirectory -> File(git, "HEAD")
            git.isFile -> {
                val ptr = runCatching { git.readText().trim() }.getOrNull() ?: return null
                if (!ptr.startsWith("gitdir:")) return null
                val rel = ptr.removePrefix("gitdir:").trim()
                val target = if (rel.startsWith("/")) File(rel) else File(dir, rel)
                File(target, "HEAD")
            }
            else -> return null
        }
    val head = runCatching { headFile.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        head.startsWith("ref: refs/heads/") -> head.removePrefix("ref: refs/heads/").trim().ifEmpty { null }
        head.startsWith("ref: ") -> head.removePrefix("ref: ").substringAfterLast('/').trim().ifEmpty { null }
        else -> head.take(7)
    }
}

/**
 * Claude Code over stream-json both ways: `claude -p --input-format stream-json`, one user message per prompt,
 * its partial messages as the reply streams, and approvals through `--permission-prompt-tool stdio`.
 */
class ClaudeLink(
    write: (String) -> Unit,
    private val voicePrompt: String = VOICE_PROMPT,
    private val deviceControl: Boolean = false,
) : AgentLink(write) {
    override val foldsPrompts = true
    override val instructed = true

    private var session: String? = null
    private val asked = HashMap<String, JSONObject>()
    private val taskPlan = LinkedHashMap<String, PlanStep>()
    private val pendingTaskCreateCalls = HashMap<String, String>()
    private val planToolUseIds = HashSet<String>()
    private var nextTaskOrdinal = 1

    override fun command(resume: String?) = command(resume, null)

    override fun command(
        resume: String?,
        effort: String?,
    ): String {
        val cleanEffort = effort?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "auto" }
        val prefix = "MCP_TOOL_TIMEOUT=${if (deviceControl) 120000 else 30000} "
        val mcpFlag = " --mcp-config ${DeviceGuestAssets.CLAUDE_MCP_CONFIG}"
        return "${prefix}exec claude -p --input-format stream-json --output-format stream-json --verbose --include-partial-messages " +
            "--append-system-prompt ${shellQuote(voicePrompt)} --allowedTools Read,Glob,Grep,WebSearch,WebFetch,TodoWrite,TaskCreate,TaskUpdate,TaskList,TaskGet " +
            "--permission-prompt-tool stdio" +
            mcpFlag +
            (cleanEffort?.let { " --effort ${shellQuote(it)}" } ?: "") +
            (resume?.let { " --resume ${shellQuote(it)}" } ?: "")
    }

    override fun open(resume: String?): List<LinkEvent> {
        session = resume
        taskPlan.clear()
        pendingTaskCreateCalls.clear()
        planToolUseIds.clear()
        nextTaskOrdinal = 1
        // As the Agent SDK opens a session.
        send(json("type" to "control_request", "request_id" to "init", "request" to json("subtype" to "initialize")))
        // Claude Code says nothing until the first prompt.
        return listOf(LinkEvent.Ready)
    }

    override fun prompt(text: String) {
        pendingTaskCreateCalls.clear()
        planToolUseIds.clear()
        if (taskPlan.isNotEmpty() && taskPlan.values.all { it.status == PlanStepStatus.Completed || it.status == PlanStepStatus.Skipped || it.status == PlanStepStatus.Failed }) {
            taskPlan.clear()
            nextTaskOrdinal = 1
        }
        send(json("type" to "user", "message" to json("role" to "user", "content" to text)))
    }

    override fun cancel() = send(json("type" to "control_request", "request_id" to "stop${System.nanoTime()}", "request" to json("subtype" to "interrupt")))

    override fun answer(
        id: String,
        allow: Boolean,
        always: Boolean,
        instead: String?,
    ): Boolean {
        val input = asked.remove(id) ?: JSONObject()
        val response =
            if (allow) {
                json("behavior" to "allow", "updatedInput" to input)
            } else {
                json("behavior" to "deny", "message" to (instead?.let { "Пользователь отказал и сказал: $it" } ?: "Пользователь отказал в этом действии."))
            }
        respond(json("subtype" to "success", "request_id" to id, "response" to response))
        return true
    }

    private fun send(message: JSONObject) = write(message.toString())

    private fun respond(response: JSONObject) = send(json("type" to "control_response", "response" to response))

    override fun read(line: String): List<LinkEvent> {
        val ev = runCatching { JSONObject(line) }.getOrNull() ?: return emptyList()
        val out = ArrayList<LinkEvent>()
        ev.optString("session_id").takeIf { it.isNotEmpty() && it != session }?.let {
            session = it
            out += LinkEvent.Session(it)
        }
        when (ev.optString("type")) {
            "system" ->
                when (ev.optString("subtype")) {
                    "init" -> {
                        out += LinkEvent.Ready
                        ev.optString("model").takeIf { it.isNotEmpty() }?.let { out += LinkEvent.Telemetry(model = it) }
                    }
                    "api_retry" -> out += LinkEvent.Retrying(ev.optString("error", "network"))
                }
            "stream_event" -> {
                if (!ev.isNull("parent_tool_use_id")) return out
                val e = ev.optJSONObject("event") ?: return out
                when (e.optString("type")) {
                    "content_block_delta" ->
                        when (e.optJSONObject("delta")?.optString("type")) {
                            "text_delta" -> out += LinkEvent.Text(e.getJSONObject("delta").optString("text"))
                            "thinking_delta" -> out += LinkEvent.Thinking
                        }
                    "content_block_start" ->
                        if (e.optJSONObject("content_block")?.optString("type") == "tool_use") out += LinkEvent.Working
                }
            }
            // The whole message, tool inputs included: each tool call is a step.
            "assistant" ->
                ev.optJSONObject("message")?.optJSONArray("content")?.objects()?.filter { it.optString("type") == "tool_use" }?.forEach {
                    val name = it.optString("name")
                    val input = it.optJSONObject("input") ?: JSONObject()
                    val sub = !ev.isNull("parent_tool_use_id")
                    val filePath = input.optString("file_path").takeIf { p -> p.isNotEmpty() }
                    val images = if (name in setOf("Read", "Write")) listOfNotNull(filePath?.takeIf(::isBuiltinPreviewImage)) else emptyList()
                    val detail = input.firstString("command", "file_path", "pattern", "query", "url", "description")
                    val callId = it.optString("id").takeIf { id -> id.isNotEmpty() }
                    val rawJson = input.takeIf { obj -> obj.length() > 0 }?.toString()
                    if (!sub && handleClaudePlanTool(name, input, callId, out)) {
                        return@forEach
                    }
                    out += LinkEvent.Step(Steps.label(name, input), images, sub, callId = callId, detail = detail, inputJson = rawJson, location = filePath)
                }
            "user" ->
                ev.optJSONObject("message")?.optJSONArray("content")?.objects()?.filter { it.optString("type") == "tool_result" }?.forEach {
                    val callId = it.optString("tool_use_id").takeIf { id -> id.isNotEmpty() }
                    val rawContent = extractToolText(it.opt("content"))
                    val isErr = it.optBoolean("is_error")
                    if (callId != null && callId in planToolUseIds) {
                        handleClaudePlanToolResult(callId, rawContent, isErr, out)
                        return@forEach
                    }
                    out +=
                        LinkEvent.StepUpdate(
                            callId = callId,
                            output = if (!isErr) rawContent else null,
                            error = if (isErr) rawContent?.ifBlank { "error" } ?: "error" else null,
                            done = true,
                        )
                }
            "result" -> {
                val u = ev.optJSONObject("usage")
                val inputTok =
                    if (u != null) {
                        u.optLong("input_tokens") +
                            u.optLong("cache_read_input_tokens") +
                            u.optLong("cache_creation_input_tokens")
                    } else {
                        0L
                    }
                val outputTok = u?.optLong("output_tokens") ?: 0L
                val total = inputTok + outputTok
                val costUsd = ev.optDouble("total_cost_usd", Double.NaN).takeIf { !it.isNaN() && it > 0.0 }
                if (total > 0L || costUsd != null) {
                    val window = claudeContextWindow(ev).coerceAtLeast(1L)
                    out +=
                        LinkEvent.Telemetry(
                            contextPercent = if (total > 0L) ((total * 100L) / window).toInt().coerceIn(0, 100) else null,
                            contextUsedTokens = total.takeIf { it > 0L },
                            contextWindowTokens = window.takeIf { total > 0L },
                            inputTokens = inputTok.takeIf { it > 0L },
                            outputTokens = outputTok.takeIf { it > 0L },
                            costUsd = costUsd,
                        )
                }
                out +=
                    if (ev.optBoolean("is_error")) {
                        LinkEvent.Done(error = ev.optString("result").ifEmpty { ev.optString("subtype") })
                    } else {
                        LinkEvent.Done()
                    }
            }
            "control_request" -> {
                val id = ev.optString("request_id")
                val req = ev.optJSONObject("request") ?: JSONObject()
                if (req.optString("subtype") != "can_use_tool") {
                    respond(json("subtype" to "error", "request_id" to id, "error" to "not supported"))
                } else {
                    val name = req.optString("tool_name")
                    val input = req.optJSONObject("input") ?: JSONObject()
                    if (!guarded && deviceControl && shouldAutoAllowClaudeTool(name, input)) {
                        respond(json("subtype" to "success", "request_id" to id, "response" to json("behavior" to "allow", "updatedInput" to input)))
                    } else {
                        asked[id] = input
                        val detail = input.firstString("command", "file_path", "url", "pattern")
                        out += LinkEvent.Ask(id, Steps.label(name, input), detail, Steps.alwaysKey(name, input.optString("command")))
                    }
                }
            }
        }
        return out
    }

    private fun handleClaudePlanTool(
        name: String,
        input: JSONObject,
        callId: String?,
        out: MutableList<LinkEvent>,
    ): Boolean {
        when (name) {
            "TodoWrite" -> {
                callId?.let { planToolUseIds += it }
                val parsed = extractPlanStepsFromObject(input)
                if (parsed.isNotEmpty()) {
                    taskPlan.clear()
                    parsed.forEach { step -> taskPlan[step.id] = step }
                    out += LinkEvent.PlanUpdate(parsed)
                }
                return true
            }
            "TaskCreate" -> {
                callId?.let { planToolUseIds += it }
                val subject =
                    input.optString("subject").trim()
                        .ifEmpty { input.optString("title").trim() }
                        .ifEmpty { input.optString("description").trim().lineSequence().firstOrNull()?.trim().orEmpty() }
                if (subject.isNotEmpty()) {
                    val explicitId = input.optString("taskId").trim().ifEmpty { input.optString("id").trim() }
                    val id = explicitId.ifEmpty { (nextTaskOrdinal++).toString() }
                    val detail = input.optString("activeForm").trim().takeIf { it.isNotEmpty() && it != subject }
                    val status = if (input.has("status")) parsePlanStatus(input.optString("status")) else PlanStepStatus.Pending
                    taskPlan[id] = PlanStep(id = id, label = subject, status = status, detail = detail)
                    if (explicitId.isEmpty() && callId != null) {
                        pendingTaskCreateCalls[callId] = id
                    }
                    out += LinkEvent.PlanUpdate(taskPlan.values.toList())
                }
                return true
            }
            "TaskUpdate" -> {
                callId?.let { planToolUseIds += it }
                val taskId = input.optString("taskId").trim().ifEmpty { input.optString("id").trim() }
                val rawStatus = input.optString("status").trim().lowercase()
                if (rawStatus in setOf("deleted", "delete", "removed")) {
                    if (taskId.isNotEmpty() && taskPlan.remove(taskId) != null && taskPlan.isNotEmpty()) {
                        out += LinkEvent.PlanUpdate(taskPlan.values.toList())
                    }
                    return true
                }
                if (taskId.isNotEmpty()) {
                    val prev = taskPlan[taskId]
                    val subject =
                        input.optString("subject").trim()
                            .ifEmpty { input.optString("title").trim() }
                            .ifEmpty { prev?.label.orEmpty() }
                    if (subject.isNotEmpty()) {
                        val status = if (rawStatus.isNotEmpty()) parsePlanStatus(rawStatus) else (prev?.status ?: PlanStepStatus.Pending)
                        val detail =
                            input.optString("activeForm").trim().takeIf { it.isNotEmpty() && it != subject }
                                ?: prev?.detail?.takeIf { it != subject }
                        taskPlan[taskId] = PlanStep(id = taskId, label = subject, status = status, detail = detail)
                        out += LinkEvent.PlanUpdate(taskPlan.values.toList())
                    }
                }
                return true
            }
            "TaskList", "TaskGet" -> {
                callId?.let { planToolUseIds += it }
                return true
            }
            else -> {
                if (isPlanToolName(name)) {
                    callId?.let { planToolUseIds += it }
                    val parsed = extractPlanStepsFromObject(input)
                    if (parsed.isNotEmpty()) {
                        taskPlan.clear()
                        parsed.forEach { step -> taskPlan[step.id] = step }
                        out += LinkEvent.PlanUpdate(parsed)
                    }
                    return true
                }
                return false
            }
        }
    }

    private fun handleClaudePlanToolResult(
        callId: String,
        rawContent: String?,
        isErr: Boolean,
        out: MutableList<LinkEvent>,
    ) {
        val localId = pendingTaskCreateCalls.remove(callId) ?: return
        if (isErr || rawContent.isNullOrBlank()) return
        val actualId = extractCreatedTaskId(rawContent) ?: return
        val numeric = actualId.toIntOrNull()
        if (numeric != null && numeric >= nextTaskOrdinal) {
            nextTaskOrdinal = numeric + 1
        }
        if (actualId == localId || !taskPlan.containsKey(localId)) return
        val reordered = LinkedHashMap<String, PlanStep>(taskPlan.size)
        val existingActual = taskPlan[actualId]
        for ((k, v) in taskPlan) {
            when (k) {
                localId -> {
                    val merged =
                        if (existingActual != null) {
                            existingActual.copy(
                                label = existingActual.label.ifEmpty { v.label },
                                detail = existingActual.detail ?: v.detail,
                            )
                        } else {
                            v.copy(id = actualId)
                        }
                    reordered[actualId] = merged
                }
                actualId -> Unit
                else -> reordered[k] = v
            }
        }
        taskPlan.clear()
        taskPlan.putAll(reordered)
        out += LinkEvent.PlanUpdate(taskPlan.values.toList())
    }
}

private const val REQUEST_TIMEOUT_MS = 60_000L

/** [jsonrpc]: whether messages carry the "jsonrpc" field (Codex leaves it out). */
abstract class RpcLink(
    write: (String) -> Unit,
    private val jsonrpc: Boolean,
) : AgentLink(write) {
    internal var writeCorrection: (id: String, line: String) -> Unit = { _, line -> write(line) }

    private class PendingCall(
        val then: (JSONObject?, JSONObject?) -> List<LinkEvent>,
        var cancelDeadline: (() -> Unit)? = null,
    )

    private var nextId = 0
    private val calls = HashMap<Int, PendingCall>()
    private var scheduleDeadline: ((Long, Runnable) -> (() -> Unit))? = null
    private var onRequestTimeout: ((String) -> Unit)? = null
    private var ready = false
    private var inFlight = false
    private val queue = ArrayDeque<String>()
    internal override val readyForPrompt get() = ready

    protected abstract fun startTurn(text: String)

    protected abstract fun handle(
        method: String,
        id: Any?,
        params: JSONObject,
    ): List<LinkEvent>?

    internal fun watchRequests(
        schedule: (Long, Runnable) -> (() -> Unit),
        onTimeout: (String) -> Unit,
    ) {
        scheduleDeadline = schedule
        onRequestTimeout = onTimeout
    }

    internal fun stopPendingRequests() {
        calls.values.forEach { it.cancelDeadline?.invoke() }
        calls.clear()
        ready = false
        dropQueued()
    }

    final override fun prompt(text: String) {
        queue.addLast(text)
        next()
    }

    protected fun becomeReady(): List<LinkEvent> {
        ready = true
        next()
        return listOf(LinkEvent.Ready)
    }

    protected fun finished(done: LinkEvent.Done): List<LinkEvent> {
        inFlight = false
        next()
        return listOf(done)
    }

    protected fun dropQueued() = queue.clear()

    private fun next() {
        if (!ready || inFlight || queue.isEmpty()) return
        inFlight = true
        startTurn(queue.removeFirst())
    }

    final override fun read(line: String): List<LinkEvent> {
        val ev = runCatching { JSONObject(line) }.getOrNull() ?: return emptyList()
        val method = ev.optString("method")
        if (method.isEmpty() && ev.has("id")) {
            val pending = calls.remove(ev.optInt("id")) ?: return emptyList()
            pending.cancelDeadline?.invoke()
            return pending.then(ev.optJSONObject("result"), ev.optJSONObject("error"))
        }
        val id = ev.opt("id")
        handle(method, id, ev.optJSONObject("params") ?: JSONObject())?.let { return it }
        if (id != null) send(json("id" to id, "error" to json("code" to -32601, "message" to "$method isn't supported")))
        return emptyList()
    }

    protected fun call(
        method: String,
        params: JSONObject,
        timeoutMs: Long? = null,
        correctionId: String? = null,
        then: (JSONObject?, JSONObject?) -> List<LinkEvent>,
    ) {
        val id = ++nextId
        val pending = PendingCall(then)
        calls[id] = pending
        if (timeoutMs != null) {
            pending.cancelDeadline = scheduleDeadline?.invoke(timeoutMs, Runnable {
                if (calls.remove(id) == null) return@Runnable
                stopPendingRequests()
                onRequestTimeout?.invoke(method)
            })
        }
        send(json("id" to id, "method" to method, "params" to params), correctionId)
    }

    protected fun notify(
        method: String,
        params: JSONObject? = null,
    ) = send(json("method" to method, "params" to params))

    protected fun reply(
        id: Any,
        result: JSONObject,
    ) = send(json("id" to id, "result" to result))

    private fun send(message: JSONObject, correctionId: String? = null) {
        val line = (if (jsonrpc) message.put("jsonrpc", "2.0") else message).toString()
        if (correctionId == null) write(line) else writeCorrection(correctionId, line)
    }
}

internal fun RpcLink.watchRequests(main: Handler, onTimeout: (String) -> Unit) {
    watchRequests(
        schedule = { delayMs, task ->
            main.postDelayed(task, delayMs)
            val cancel: () -> Unit = { main.removeCallbacks(task) }
            cancel
        },
        onTimeout = onTimeout,
    )
}

/**
 * ACP, the Agent Client Protocol: JSON-RPC on stdio. session/update notifications carry the reply and tool calls,
 * session/request_permission asks before a tool, elicitation/create asks the user a question (Hermes's clarify
 * tool), session/load continues a conversation. ACP has no system prompt.
 */
class AcpLink(
    write: (String) -> Unit,
    private val serve: String,
    private val cwd: String = Proot.GUEST_HOME,
    private val voicePrompt: String = VOICE_PROMPT,
    private val deviceControl: Boolean = false,
    private val phoneMcp: Boolean = true,
    private val fastCall: Boolean = false,
) : RpcLink(write, jsonrpc = true) {
    private var session: String? = null
    private var loading = false
    private var primed = false
    private var promptUpdated = false
    private var effortConfigId: String? = null
    private var effortOptions: List<String> = emptyList()
    private var initialEffort: String? = null
    private var pendingEffort: String? = null
    private val asked = HashMap<String, Pair<Any, JSONArray>>()
    private val planCallIds = HashSet<String>()

    /** Questions waiting for an answer: the request, the form's one field, and whether it takes a list. */
    private val questions = HashMap<String, Triple<Any, String, Boolean>>()

    override fun command(resume: String?) = "exec $serve"

    override fun open(resume: String?): List<LinkEvent> {
        session = resume
        primed = resume != null
        promptUpdated = false
        planCallIds.clear()
        val fs = json("readTextFile" to false, "writeTextFile" to false)
        // Forms, for questions: without them Hermes asks as a permission request, its choices as "allow" options.
        val capabilities = json("fs" to fs, "terminal" to false, "elicitation" to json("form" to JSONObject()))
        call("initialize", json("protocolVersion" to 1, "clientCapabilities" to capabilities), REQUEST_TIMEOUT_MS) { _, error ->
            if (error != null) return@call listOf(LinkEvent.Failed(reason(error)))
            val id = session
            if (id != null) {
                loading = true
                call("session/load", json("sessionId" to id, "cwd" to cwd, "mcpServers" to acpMcpServers()), REQUEST_TIMEOUT_MS) { result, e -> loaded(result, e) }
            } else {
                newSession()
            }
            emptyList()
        }
        return emptyList()
    }

    private fun acpMcpServers(): JSONArray {
        val servers = JSONArray()
        if (phoneMcp) {
            servers.put(
                json(
                    "name" to DeviceGuestAssets.PHONE_MCP_SERVER_NAME,
                    "command" to DeviceGuestAssets.PHONE_MCP_COMMAND,
                    "args" to JSONArray(),
                    "env" to JSONArray(),
                ),
            )
        }
        if (deviceControl) {
            servers.put(
                json(
                    "name" to DeviceGuestAssets.MCP_SERVER_NAME,
                    "command" to DeviceGuestAssets.MCP_COMMAND,
                    "args" to JSONArray(),
                    "env" to JSONArray(),
                ),
            )
        }
        return servers
    }

    private fun newSession() {
        call("session/new", json("cwd" to cwd, "mcpServers" to acpMcpServers()), REQUEST_TIMEOUT_MS) { result, error ->
            val id = result?.optString("sessionId")?.takeIf { it.isNotEmpty() }
            if (id == null) return@call listOf(LinkEvent.Failed(error?.let(::reason).orEmpty()))
            session = id
            captureEffortConfig(result)
            applyPendingEffort()
            val info = acpSessionTelemetry(result)
            if (fastCall) {
                val menu = info?.modelMenu
                val preferred = listOf("gemini-helium", "gemini-4-hydrogen", "gemini-4-neon", "gemini-4-carbon")
                val option = preferred.firstNotNullOfOrNull { name ->
                    menu?.options?.firstOrNull { it.id == "$name-high" }
                        ?: menu?.options?.firstOrNull { it.id == name }
                }
                if (menu != null && option != null && menu.current != option.id) {
                    setCallOption(menu.configId, option.id) { updated ->
                        if (updated != null) prepareCallEffort(updated) else becomeReady() + listOfNotNull(info)
                    }
                    return@call listOf(LinkEvent.Session(id))
                }
                return@call listOf(LinkEvent.Session(id)) + prepareCallEffort(result)
            }
            listOf(LinkEvent.Session(id)) + becomeReady() + listOfNotNull(info)
        }
    }

    private fun setCallOption(id: String, value: String, next: (JSONObject?) -> List<LinkEvent>) {
        val params = json("sessionId" to session, "configId" to id, "value" to value)
        call("session/set_config_option", params, REQUEST_TIMEOUT_MS) { response, _ -> next(response) }
    }

    private fun prepareCallEffort(config: JSONObject?): List<LinkEvent> {
        val option = config?.optJSONArray("configOptions")?.objects()?.firstOrNull {
            it.optString("id") in setOf("thought_level", "effort", "reasoning_effort") && it.optString("type") == "select"
        }
        if (option != null && option.optString("currentValue") != "high" &&
            option.optJSONArray("options")?.objects()?.any { it.optString("value") == "high" } == true) {
            setCallOption(option.getString("id"), "high") { response ->
                becomeReady() + listOfNotNull(acpSessionTelemetry(response ?: config))
            }
            return emptyList()
        }
        return becomeReady() + listOfNotNull(acpSessionTelemetry(config))
    }

    private fun loaded(
        result: JSONObject?,
        error: JSONObject?,
    ): List<LinkEvent> {
        loading = false
        if (error == null) {
            captureEffortConfig(result)
            applyPendingEffort()
            val telemetry = acpSessionTelemetry(result)?.let(::listOf).orEmpty()
            return becomeReady() + telemetry
        }
        session = null
        primed = false
        newSession()
        return listOf(LinkEvent.ResumeFailed)
    }

    private fun captureEffortConfig(obj: JSONObject?) {
        val configs = obj?.optJSONArray("configOptions")?.objects().orEmpty()
        for (cfg in configs) {
            val rawId = cfg.optString("id").takeIf { it.isNotEmpty() } ?: continue
            val id = rawId.lowercase()
            val cat = cfg.optString("category").lowercase()
            if ("effort" in id || "thought" in id || "reasoning" in id || "effort" in cat || "thought" in cat) {
                effortConfigId = rawId
                if (initialEffort == null) {
                    initialEffort = cfg.optString("currentValue").takeIf { it.isNotEmpty() }
                }
                val opts = cfg.optJSONArray("options")?.objects().orEmpty().mapNotNull { it.optString("value").takeIf { v -> v.isNotEmpty() } }
                if (opts.isNotEmpty()) effortOptions = opts
            }
        }
    }

    private fun resolveAcpEffortValue(effort: String): String? {
        val clean = effort.trim().lowercase()
        if (effortOptions.isEmpty()) return clean
        effortOptions.firstOrNull { it.equals(clean, ignoreCase = true) }?.let { return it }
        if (clean == "max") {
            effortOptions.firstOrNull { it.equals("xhigh", ignoreCase = true) }?.let { return it }
            effortOptions.firstOrNull { it.equals("high", ignoreCase = true) }?.let { return it }
        }
        return null
    }

    override fun setModel(configId: String, value: String, request: Long): Boolean {
        val sid = session ?: return false
        call("session/set_config_option", json("sessionId" to sid, "configId" to configId, "value" to value)) { result, error ->
            val update = if (error == null) acpSessionTelemetry(result) else null
            listOf(
                (update ?: LinkEvent.Telemetry()).copy(
                    modelRequest = request,
                    modelUnconfirmed = error == null && update?.modelMenu == null,
                ),
            )
        }
        return true
    }

    private fun sendEffortConfig(value: String): Boolean {
        val sid = session ?: return false
        val cid = effortConfigId ?: return false
        call("session/set_config_option", json("sessionId" to sid, "configId" to cid, "value" to value)) { result, _ ->
            captureEffortConfig(result)
            acpSessionTelemetry(result)?.let(::listOf).orEmpty()
        }
        return true
    }

    private fun applyPendingEffort(): Boolean {
        val want = pendingEffort?.trim()?.takeIf { it.isNotEmpty() && it != "auto" } ?: return false
        val resolved = resolveAcpEffortValue(want) ?: return false
        return sendEffortConfig(resolved)
    }

    override fun setEffort(effort: String?): Boolean {
        val clean = effort?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "auto" }
        pendingEffort = clean
        if (clean == null) {
            initialEffort?.let { sendEffortConfig(it) }
        } else {
            applyPendingEffort()
        }
        return true
    }

    override fun markPromptUpdated() {
        primed = false
        promptUpdated = true
    }

    private var original: LinkEvent.Done? = null
    private var outstanding = 0
    private var editing = false
    private var stopping = false
    private var continuation: LinkEvent.Done? = null

    internal override val correctionReady get() =
        serve == "agy acp" && !fastCall && session != null && !editing && !stopping && outstanding == 1 && asked.isEmpty()

    override fun correct(id: String, text: String): Boolean {
        if (!correctionReady) return false
        editing = true
        sendPart(text, id)
        return true
    }

    override fun startTurn(text: String) {
        original = null
        continuation = null
        stopping = false
        planCallIds.clear()
        val said =
            when {
                primed -> text
                promptUpdated -> "(Обновлённые правила — прежние правила из начала чата больше не действуют:\n$voicePrompt)\n\n$text"
                else -> "($voicePrompt)\n\n$text"
            }
        primed = true
        promptUpdated = false
        sendPart(said, null)
    }

    private fun sendPart(said: String, id: String?) {
        outstanding++
        call("session/prompt", json("sessionId" to session, "prompt" to JSONArray().put(json("type" to "text", "text" to said))),
            correctionId = id) { result, error ->
            val stop = result?.optString("stopReason")
            val incomplete = fastCall && stop != "end_turn" && stop != "cancelled"
            val done = LinkEvent.Done(error = error?.let(::reason) ?: if (incomplete) "incomplete" else null, cancelled = stop == "cancelled")
            outstanding--
            val updates = mutableListOf<LinkEvent>()
            if (id == null) original = done else {
                val status = when {
                    error != null -> CorrectionResult.Refused
                    stopping || stop != "end_turn" -> CorrectionResult.Unknown
                    else -> CorrectionResult.Accepted
                }
                if (error == null) continuation = done
                updates += LinkEvent.Correction(id, status)
            }
            if (outstanding == 0) {
                editing = false
                updates += finished(if (stopping) LinkEvent.Done(cancelled = true) else continuation ?: original ?: done)
            }
            updates
        }
    }

    override fun cancel() {
        stopping = true
        planCallIds.clear()
        dropQueued()
        session?.let { notify("session/cancel", json("sessionId" to it)) }
    }

    override fun answer(
        id: String,
        allow: Boolean,
        always: Boolean,
        instead: String?,
    ): Boolean {
        val (rpcId, options) = asked.remove(id) ?: return false
        val want = when {
            !allow -> listOf("reject_once", "reject_always")
            guarded -> listOf("allow_once")
            always -> listOf("allow_always", "allow_once")
            else -> listOf("allow_once", "allow_always")
        }
        val pick = want.firstNotNullOfOrNull { k -> options.objects().firstOrNull { it.optString("kind") == k } }
        val outcome = if (pick != null) json("outcome" to "selected", "optionId" to pick.optString("optionId")) else json("outcome" to "cancelled")
        reply(rpcId, json("outcome" to outcome))
        return false
    }

    override fun handle(
        method: String,
        id: Any?,
        params: JSONObject,
    ): List<LinkEvent>? =
        if (fastCall && params.has("sessionId") && params.optString("sessionId") != session) null else when (method) {
            "session/update" -> if (loading) emptyList()
                else update(params.optJSONObject("update") ?: JSONObject())
            "session/request_permission" -> if (id == null) emptyList() else permission(id, params)
            "elicitation/create" -> if (id == null) emptyList() else question(id, params)
            // fs/… or terminal/…, which we said we don't offer; notifications (_x.ai/…) need nothing.
            else -> null
        }

    private fun update(u: JSONObject): List<LinkEvent> =
        when (u.optString("sessionUpdate")) {
            "agent_message_chunk" ->
                u.optJSONObject("content")?.takeIf { it.optString("type") == "text" }?.optString("text")
                    // Copilot's note of the file a change it was allowed touched, sent as reply text: not to be read out.
                    ?.takeUnless { NOTICE.matches(it) }
                    ?.let { listOf(LinkEvent.Text(it)) } ?: emptyList()
            "tool_call" -> {
                val callId = u.optString("toolCallId").takeIf { it.isNotEmpty() }
                val toolName = u.optString("name")
                val title = u.optString("title").trim()
                val kind = u.optString("kind").lowercase()
                if (kind == "plan" || isPlanToolName(toolName, title)) {
                    callId?.let { planCallIds += it }
                    val parsed = extractPlanStepsFromObject(u)
                    if (parsed.isNotEmpty()) {
                        listOf(LinkEvent.Working, LinkEvent.PlanUpdate(parsed))
                    } else {
                        listOf(LinkEvent.Working)
                    }
                } else {
                    val raw = u.optJSONObject("rawInput")
                    val paths = Steps.acpPaths(u)
                    val detail = raw?.firstString("command", "cmd", "file_path", "path", "query", "pattern", "url").orEmpty().ifEmpty { title }
                    val inputJson = raw?.takeIf { it.length() > 0 }?.toString()
                    listOf(
                        LinkEvent.Working,
                        LinkEvent.Step(
                            act = Steps.acpLabel(u),
                            images = paths.filter(::isBuiltinPreviewImage),
                            callId = callId,
                            detail = detail,
                            inputJson = inputJson,
                            location = paths.firstOrNull(),
                        ),
                    )
                }
            }
            "tool_call_update" -> {
                val callId = u.optString("toolCallId").takeIf { it.isNotEmpty() }
                val toolName = u.optString("name")
                val title = u.optString("title").trim().takeIf { it.isNotEmpty() }
                val kind = u.optString("kind").lowercase()
                if ((callId != null && callId in planCallIds) || kind == "plan" || isPlanToolName(toolName, title.orEmpty())) {
                    callId?.let { planCallIds += it }
                    val parsed = extractPlanStepsFromObject(u)
                    if (parsed.isNotEmpty()) listOf(LinkEvent.PlanUpdate(parsed)) else emptyList()
                } else {
                    val status = u.optString("status").lowercase()
                    val failed = status in setOf("failed", "error", "cancelled")
                    val done = failed || status == "completed"
                    val raw = u.optJSONObject("rawInput")?.takeIf { it.length() > 0 }
                    val detail = raw?.firstString("command", "cmd", "file_path", "path", "query", "pattern", "url")?.takeIf { it.isNotEmpty() }
                    val outputText = extractToolText(u.opt("rawOutput")) ?: extractAcpContentText(u.optJSONArray("content"))
                    val images = Steps.acpPaths(u).filter(::isBuiltinPreviewImage)
                    if (callId == null && title == null && detail == null && outputText == null && !done && images.isEmpty()) {
                        emptyList()
                    } else {
                        listOf(
                            LinkEvent.StepUpdate(
                                callId = callId,
                                title = title,
                                detail = detail,
                                inputJson = raw?.toString(),
                                output = if (!failed) outputText else null,
                                error = if (failed) (outputText?.ifBlank { status } ?: status) else null,
                                done = done,
                                images = images,
                            ),
                        )
                    }
                }
            }
            "plan" -> extractPlanStepsFromObject(u).takeIf { it.isNotEmpty() }?.let { listOf(LinkEvent.PlanUpdate(it)) } ?: emptyList()
            "agent_thought_chunk" -> listOf(LinkEvent.Thinking)
            "usage_update" -> acpUsage(u)?.let { listOf(it) } ?: emptyList()
            "session_info_update" -> acpSessionInfo(u)?.let { listOf(it) } ?: emptyList()
            "config_option_update" -> {
                captureEffortConfig(u)
                acpSessionTelemetry(u)?.let { listOf(it) } ?: emptyList()
            }
            else -> emptyList()
        }

    private fun permission(
        rpcId: Any,
        params: JSONObject,
    ): List<LinkEvent> {
        val call = params.optJSONObject("toolCall") ?: JSONObject()
        val options = params.optJSONArray("options") ?: JSONArray()
        if (!guarded && deviceControl && shouldAutoAllowAcpPermission(call)) {
            val pick =
                listOf("allow_once", "allow_always").firstNotNullOfOrNull { k ->
                    options.objects().firstOrNull { it.optString("kind") == k }
                }
            if (pick != null) {
                reply(rpcId, json("outcome" to json("outcome" to "selected", "optionId" to pick.optString("optionId"))))
                return emptyList()
            }
        }
        val id = "p$rpcId"
        asked[id] = rpcId to options
        val raw = call.optJSONObject("rawInput") ?: JSONObject()
        val callId = call.optString("toolCallId").takeIf { it.isNotEmpty() }
        val callServer = raw.firstString("ServerName", "serverName", "server", "mcpServer", "server_name")
        val callTool = raw.firstString("ToolName", "toolName", "tool", "tool_name")
        val key = when {
            guarded && phoneMcp && call.optString("kind") in setOf("", "other", "read", "search") &&
                !raw.has("command") && !raw.has("cmd") &&
                (callServer == DeviceGuestAssets.PHONE_MCP_SERVER_NAME && callTool.startsWith("phone_") ||
                    deviceControl && callServer == DeviceGuestAssets.MCP_SERVER_NAME && callTool in DEVICE_MCP_TOOL_NAMES) ->
                "acp:tool:$callServer:$callTool"
            call.optString("kind") == "execute" && raw.has("command") -> Steps.commandKey(raw.optString("command"))
            else -> "acp:" + call.optString("kind")
        }
        return listOf(
            LinkEvent.Ask(
                id = id,
                act = Steps.acpLabel(call),
                detail = raw.firstString("command", "path", "file_path", "url").ifEmpty {
                    Steps.acpPaths(call).firstOrNull() ?: if (guarded && raw.length() > 0) raw.toString() else ""
                },
                key = key,
                callId = callId,
            ),
        )
    }

    /** Hermes asks with a form: `answer`, a string, its choices as an enum, or a list of them for several. */
    private fun question(
        rpcId: Any,
        params: JSONObject,
    ): List<LinkEvent> {
        val fields = params.optJSONObject("requestedSchema")?.optJSONObject("properties")
        val name = fields?.keys()?.asSequence()?.singleOrNull()
        val field = name?.let { fields.optJSONObject(it) }
        val many = field?.optString("type") == "array"
        val value = if (many) field.optJSONObject("items") else field
        if (params.optString("mode", "form") != "form" || name == null || value?.optString("type") != "string") {
            reply(rpcId, json("action" to "decline"))
            return emptyList()
        }
        val id = "q$rpcId"
        questions[id] = Triple(rpcId, name, many)
        val choices = (0 until (value.optJSONArray("enum")?.length() ?: 0)).map { value.getJSONArray("enum").optString(it) }
        return listOf(LinkEvent.Question(id, params.optString("message"), choices))
    }

    /** Hermes takes any answer, even none of the choices. */
    override fun answerQuestion(
        id: String,
        answer: String?,
    ) {
        val (rpcId, field, many) = questions.remove(id) ?: return
        val result =
            if (answer == null) {
                json("action" to "decline")
            } else {
                json("action" to "accept", "content" to json(field to if (many) JSONArray().put(answer) else answer))
            }
        reply(rpcId, result)
    }

    companion object {
        /** A chunk that's a whole "Info: /path" line, Copilot's after an approved file change. */
        private val NOTICE = Regex("Info: /\\S+\\s*")

        /** omp's "Internal error" has the details in its data ("No model selected.\n\nUse /login, …"). */
        fun reason(error: JSONObject) =
            error.optJSONObject("data")?.optString("details")?.trim()?.takeIf { it.isNotEmpty() }?.replace(Regex("\\s*\\n\\s*"), " ")
                ?: error.optString("message")
    }
}

/**
 * Codex's app-server protocol (`codex app-server`, what its editor extensions use): JSON-RPC on stdio, without
 * the "jsonrpc" field. item/agentMessage/delta streams the reply, item/started shows each tool call, and with the
 * "untrusted" approval policy it asks before anything but a command it knows only reads.
 */
class CodexLink(
    write: (String) -> Unit,
    private val cwd: String = Proot.GUEST_HOME,
    private val voicePrompt: String = VOICE_PROMPT,
    private val deviceControl: Boolean = false,
    private val ephemeral: Boolean = false,
    private val fastCall: Boolean = false,
    private val threadConfig: Map<String, Any>? = null,
) : RpcLink(write, jsonrpc = false) {
    override val instructed = true

    private var thread: String? = null
    private var turn: String? = null
    private var preferredEffort: String? = null
    private val asked = HashMap<String, Any>()
    private val elicitationAsked = HashMap<String, Any>()
    private val spokenInput = HashMap<String, Pair<Any, String>>()

    private fun voiceInput(rpcId: Any, params: JSONObject): List<LinkEvent> {
        val fields = params.optJSONArray("questions")
        val field = fields?.optJSONObject(0)
        val name = field?.optString("id").orEmpty()
        if (fields?.length() != 1 || field == null || field.optBoolean("isSecret") || name.isBlank() ||
            turn == null || params.optString("turnId") != turn || params.optString("threadId") != thread
        ) {
            reply(rpcId, json("answers" to JSONObject()))
            return emptyList()
        }
        val id = "input$rpcId"
        spokenInput[id] = rpcId to name
        val choices = field.optJSONArray("options")?.objects()?.map { it.optString("label") }?.toList().orEmpty()
        return listOf(LinkEvent.Question(id, field.optString("question"), choices))
    }

    override fun answerQuestion(id: String, answer: String?) {
        val (rpcId, field) = spokenInput.remove(id) ?: return
        val answers = JSONObject()
        if (answer != null) answers.put(field, json("answers" to JSONArray().put(answer)))
        reply(rpcId, json("answers" to answers))
    }

    /** Codex's approval of a file change only names the item. */
    private val acts = HashMap<String, Act>()
    private val planItemIds = HashSet<String>()
    private val previousTurnItems = HashSet<String>()
    private val turnItems = HashSet<String>()

    private var message: String? = null

    override fun command(resume: String?) = "exec codex app-server"

    override fun open(resume: String?): List<LinkEvent> {
        planItemIds.clear()
        previousTurnItems.clear()
        turnItems.clear()
        val info = json("name" to "omalauncher_voice", "title" to "Omalauncher Voice", "version" to "1")
        call("initialize", json("clientInfo" to info), REQUEST_TIMEOUT_MS) { _, error ->
            if (error != null) return@call listOf(LinkEvent.Failed(error.optString("message")))
            notify("initialized")
            if (resume != null) {
                val params = threadParams().put("threadId", resume).put("excludeTurns", true)
                call("thread/resume", params, REQUEST_TIMEOUT_MS) { result, e ->
                    if (e == null && started(result) != null) {
                        val telemetry = codexSessionTelemetry(result)?.let(::listOf).orEmpty()
                        return@call becomeReady() + telemetry
                    }
                    listOf(LinkEvent.ResumeFailed).also { startThread() }
                }
            } else if (ephemeral && fastCall) {
                call("model/list", json("limit" to 100), REQUEST_TIMEOUT_MS) { result, _ ->
                    val models = result?.optJSONArray("data")?.objects().orEmpty().filterNot { it.optBoolean("hidden") }
                    val choice = listOf("gpt-6.2-sol", "gpt-6-luna").firstNotNullOfOrNull { name ->
                        models.firstOrNull { it.optString("model") == name }
                    }
                    if (choice?.optJSONArray("supportedReasoningEfforts")?.objects()?.any { it.optString("reasoningEffort") == "medium" } == true) {
                        preferredEffort = "medium"
                    }
                    startThread(choice?.optString("model"))
                    emptyList()
                }
            } else {
                startThread()
            }
            emptyList()
        }
        return emptyList()
    }

    private fun threadParams() = json("cwd" to cwd, "approvalPolicy" to "untrusted", "developerInstructions" to voicePrompt).apply {
        if (ephemeral) {
            put("ephemeral", true)
            put("sandbox", "read-only")
        }
        threadConfig?.forEach { (key, value) ->
            put(key, toJsonValue(value))
        }
    }

    private fun toJsonValue(value: Any?): Any? =
        when (value) {
            null -> JSONObject.NULL
            is JSONObject, is JSONArray, is String, is Number, is Boolean -> value
            is Map<*, *> ->
                JSONObject().apply {
                    for ((k, v) in value) {
                        if (k != null) put(k.toString(), toJsonValue(v))
                    }
                }
            is Iterable<*> ->
                JSONArray().apply {
                    for (item in value) put(toJsonValue(item))
                }
            else -> value.toString()
        }

    private fun startThread(model: String? = null) {
        val params = threadParams()
        if (model != null) params.put("model", model)
        call("thread/start", params, REQUEST_TIMEOUT_MS) { result, error ->
            val id = started(result) ?: return@call listOf(LinkEvent.Failed(error?.optString("message").orEmpty()))
            val telemetry = codexSessionTelemetry(result)?.let(::listOf).orEmpty()
            listOf(LinkEvent.Session(id)) + becomeReady() + telemetry
        }
    }

    private fun started(result: JSONObject?) = result?.optJSONObject("thread")?.optString("id")?.takeIf { it.isNotEmpty() }?.also { thread = it }

    override fun setEffort(effort: String?): Boolean {
        val clean = effort?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "auto" }
        preferredEffort = if (clean == "max") "xhigh" else clean
        return true
    }

    override fun startTurn(text: String) {
        message = null
        acts.clear()
        planItemIds.clear()
        previousTurnItems.clear()
        turnItems.clear()
        val params = json("threadId" to thread, "input" to JSONArray().put(json("type" to "text", "text" to text)))
        preferredEffort?.let { params.put("effort", it) }
        if (ephemeral && fastCall) {
            val status = json("type" to "string", "enum" to JSONArray(listOf("done", "submitted", "unconfirmed", "failed", "question", "content")))
            val summary = json("type" to "string", "description" to "For content give the complete requested material, up to 12000 characters. For other statuses give a brief Russian sentence about the verified outcome, stage, blocker or missing detail, up to 160 characters. Use digits with units. Never include secrets.")
            params.put("outputSchema", json("type" to "object", "additionalProperties" to false,
                "properties" to json("status" to status, "summary" to summary), "required" to JSONArray(listOf("status", "summary"))))
        }
        call("turn/start", params, REQUEST_TIMEOUT_MS) { result, error ->
            if (error != null) return@call ended(LinkEvent.Done(error = error.optString("message")))
            turn = result?.optJSONObject("turn")?.optString("id")
            emptyList()
        }
    }

    private var correctionId: String? = null
    private var steering = false
    private var awaitingInput: String? = null
    private var deferredEnd: LinkEvent.Done? = null

    private fun ended(done: LinkEvent.Done): List<LinkEvent> {
        turn = null
        if (steering && correctionId != null) steering = false
        if (steering) {
            deferredEnd = done
            return emptyList()
        }
        val missing = awaitingInput
        awaitingInput = null
        val pending = correctionId
        correctionId = null
        if (pending != null) return listOf(LinkEvent.Correction(pending, CorrectionResult.Unknown)) + finished(done)
        val correction = if (missing != null && !done.cancelled && done.error == null) listOf(LinkEvent.SteerFailed(missing)) else emptyList()
        return correction + finished(done)
    }

    private fun shouldIgnoreProgress(method: String, params: JSONObject): Boolean {
        if (method == "turn/plan/updated" || method == "codex/event/plan_update") return awaitingInput != null
        if (method != "item/started" && method != "item/completed") return false
        val item = params.optJSONObject("item")
        if (item?.optString("type") == "userMessage") return false
        if (item?.optString("type") == "agentMessage") return awaitingInput != null
        val key = item?.optString("id").orEmpty().ifEmpty { params.optString("itemId") }
        if (key.isNotBlank()) {
            if (key in previousTurnItems) return true
            if (awaitingInput != null) previousTurnItems.add(key) else turnItems.add(key)
        }
        return awaitingInput != null
    }

    override fun steer(text: String) = sendInput(null, text)

    internal override val correctionReady get() = turn != null && thread != null && !steering && awaitingInput == null

    override fun correct(id: String, text: String) = sendInput(id, text)

    private fun sendInput(id: String?, text: String): Boolean {
        val active = turn ?: return false
        val th = thread ?: return false
        if (steering || awaitingInput != null) return false
        steering = true
        correctionId = id
        if (ephemeral) {
            previousTurnItems.addAll(turnItems)
            turnItems.clear()
            planItemIds.clear()
        }
        if (ephemeral || id != null) awaitingInput = text
        call(
            "turn/steer",
            json("threadId" to th, "input" to JSONArray().put(json("type" to "text", "text" to text)), "expectedTurnId" to active),
            if (ephemeral) REQUEST_TIMEOUT_MS else null,
            correctionId = id,
        ) { result, error ->
            if (id != null && id != correctionId) return@call emptyList()
            steering = false
            val end = deferredEnd
            deferredEnd = null
            if (error != null) awaitingInput = null
            val events = when {
                id == null -> if (error != null) listOf(LinkEvent.SteerFailed(text)) else emptyList()
                error != null -> listOf(LinkEvent.Correction(id, CorrectionResult.Refused))
                result == null || result.optString("turnId", active) != active ->
                    listOf(LinkEvent.Correction(id, CorrectionResult.Unknown))
                awaitingInput == null -> listOf(LinkEvent.Correction(id, CorrectionResult.Accepted))
                else -> emptyList()
            }
            if (id != null && events.isNotEmpty()) {
                awaitingInput = null
                correctionId = null
            }
            events + end?.let(::ended).orEmpty()
        }
        return true
    }

    override fun cancel() {
        dropQueued()
        val t = turn ?: return
        call("turn/interrupt", json("threadId" to thread, "turnId" to t)) { _, _ -> emptyList() }
    }

    override fun answer(
        id: String,
        allow: Boolean,
        always: Boolean,
        instead: String?,
    ): Boolean {
        elicitationAsked.remove(id)?.let { rpcId ->
            reply(rpcId, json("action" to if (allow) "accept" else "decline"))
            return false
        }
        val rpcId = asked.remove(id) ?: return false
        reply(rpcId, json("decision" to if (!allow) "decline" else if (always && !guarded) "acceptForSession" else "accept"))
        return false
    }

    override fun handle(
        method: String,
        id: Any?,
        params: JSONObject,
    ): List<LinkEvent>? =
        if ((ephemeral || turn != null) && (id == null || fastCall) && (params.has("threadId") && params.optString("threadId") != thread ||
                turn != null && params.has("turnId") && params.optString("turnId") != turn ||
                turn != null && method == "turn/completed" && params.optJSONObject("turn")?.let { it.has("id") && it.optString("id") != turn } == true)
        ) null else if (ephemeral && shouldIgnoreProgress(method, params)) {
            emptyList()
        } else when (method) {
            "item/tool/requestUserInput" -> if (ephemeral && fastCall && id != null) voiceInput(id, params) else null
            "item/agentMessage/delta" -> {
                if (ephemeral && awaitingInput != null) return emptyList()
                val item = params.optString("itemId")
                val gap = if (message != null && message != item) "\n\n" else ""
                message = item
                listOf(LinkEvent.Text(gap + params.optString("delta"), newItem = ephemeral && gap.isNotEmpty()))
            }
            "turn/plan/updated" ->
                applyPlanExplanation(extractPlanStepsFromObject(params), params.optString("explanation"))
                    .takeIf { it.isNotEmpty() }
                    ?.let { listOf(LinkEvent.PlanUpdate(it)) } ?: emptyList()
            "codex/event/plan_update" -> {
                val body = params.optJSONObject("msg") ?: params
                applyPlanExplanation(extractPlanStepsFromObject(body), body.optString("explanation"))
                    .takeIf { it.isNotEmpty() }
                    ?.let { listOf(LinkEvent.PlanUpdate(it)) } ?: emptyList()
            }
            "item/started" -> {
                val item = params.optJSONObject("item")
                val itemId = item?.optString("id")?.takeIf { it.isNotEmpty() }
                val itemType = item?.optString("type").orEmpty()
                if (item != null && itemType in setOf("plan", "todo_list")) {
                    itemId?.let { planItemIds += it }
                    val parsed = extractPlanStepsFromObject(item).ifEmpty { parseMarkdownPlan(item.optString("text")) }
                    return if (parsed.isNotEmpty()) listOf(LinkEvent.Working, LinkEvent.PlanUpdate(parsed)) else listOf(LinkEvent.Working)
                }
                if (item != null && itemType in setOf("mcpToolCall", "dynamicToolCall")) {
                    val toolName = item.optString("tool").ifEmpty { item.optString("name") }
                    if (isPlanToolName(toolName)) {
                        itemId?.let { planItemIds += it }
                        val parsed = applyPlanExplanation(extractPlanStepsFromObject(item), item.optJSONObject("arguments")?.optString("explanation"))
                        return if (parsed.isNotEmpty()) listOf(LinkEvent.Working, LinkEvent.PlanUpdate(parsed)) else listOf(LinkEvent.Working)
                    }
                }
                val act = item?.let(::act)
                if (item == null || act == null) {
                    emptyList()
                } else {
                    if (itemId != null) acts[itemId] = act
                    val itemPath = item.optString("path").takeIf { it.isNotEmpty() }
                    val images = if (item.optString("type") == "imageView") listOfNotNull(itemPath?.takeIf(::isBuiltinPreviewImage)) else emptyList()
                    val (detail, location, inputJson) = codexItemMeta(item)
                    listOf(
                        LinkEvent.Working,
                        LinkEvent.Step(
                            act = act,
                            images = images,
                            callId = itemId,
                            detail = detail,
                            inputJson = inputJson,
                            location = location,
                        ),
                    )
                }
            }
            "item/completed" -> {
                val item = params.optJSONObject("item") ?: return emptyList()
                val itemId = item.optString("id").takeIf { it.isNotEmpty() }
                val itemType = item.optString("type")
                if (ephemeral && fastCall && itemType == "agentMessage" && awaitingInput == null) {
                    val text = item.optString("text")
                    return if (text.isBlank()) emptyList() else listOf(LinkEvent.Text(text, newItem = true))
                }
                if (itemType == "userMessage" && awaitingInput != null &&
                    item.optJSONArray("content")?.objects()?.any { it.optString("text") == awaitingInput } == true) {
                    awaitingInput = null
                    if (!steering) correctionId?.let {
                        correctionId = null
                        return listOf(LinkEvent.Correction(it, CorrectionResult.Accepted))
                    }
                }
                if (itemType in setOf("plan", "todo_list") || (itemId != null && itemId in planItemIds)) {
                    val parsed =
                        applyPlanExplanation(
                            extractPlanStepsFromObject(item).ifEmpty { parseMarkdownPlan(item.optString("text")) },
                            item.optJSONObject("arguments")?.optString("explanation"),
                        )
                    return if (parsed.isNotEmpty()) listOf(LinkEvent.PlanUpdate(parsed)) else emptyList()
                }
                if (itemId == null) return emptyList()
                if (itemType !in setOf("commandExecution", "fileChange", "webSearch", "imageView", "mcpToolCall", "dynamicToolCall")) {
                    return emptyList()
                }
                val output =
                    extractToolText(item.opt("aggregatedOutput"))
                        ?: extractToolText(item.opt("output"))
                        ?: extractToolText(item.opt("stdout"))
                        ?: extractToolText(item.opt("result"))
                val exitCode = if (item.has("exitCode") && !item.isNull("exitCode")) item.optInt("exitCode", 0) else 0
                val status = item.optString("status").lowercase()
                val failed = status == "failed" || exitCode != 0
                val errText = extractToolText(item.opt("stderr")) ?: output ?: if (exitCode != 0) "exit $exitCode" else status
                listOf(
                    LinkEvent.StepUpdate(
                        callId = itemId,
                        output = if (!failed) output else null,
                        error = if (failed) errText.ifBlank { "failed" } else null,
                        done = true,
                    ),
                )
            }
            "turn/completed" -> {
                val t = params.optJSONObject("turn") ?: JSONObject()
                val status = t.optString("status")
                val error = t.optJSONObject("error")?.optString("message")?.ifEmpty { null }
                val incomplete = ephemeral && fastCall && status !in setOf("completed", "interrupted")
                ended(LinkEvent.Done(error = if (status == "failed" || incomplete) error ?: "" else null, cancelled = status == "interrupted"))
            }
            "error" ->
                if (params.optBoolean("willRetry")) {
                    listOf(LinkEvent.Retrying(params.optJSONObject("error")?.optString("message").orEmpty().ifEmpty { "network" }))
                } else {
                    emptyList()
                }
            "item/commandExecution/requestApproval" ->
                ask("c", id) {
                    val command = unwrap(params.optString("command"))
                    val act = acts[params.optString("itemId")] ?: Act(Act.Verb.Run, command.take(60))
                    LinkEvent.Ask(it, act, command, Steps.commandKey(command))
                }
            "item/fileChange/requestApproval" ->
                ask("f", id) { LinkEvent.Ask(it, acts[params.optString("itemId")] ?: Act(Act.Verb.Edit), params.optString("reason"), "codex:fileChange") }
            "mcpServer/elicitation/request" ->
                if (id == null) {
                    emptyList()
                } else if (!guarded && deviceControl && isCodexDeviceControlElicitation(params)) {
                    reply(id, json("action" to "accept"))
                    emptyList()
                } else {
                    val askId = "e$id"
                    elicitationAsked[askId] = id
                    val server = params.optString("serverName").ifEmpty { "mcp" }
                    val msg = params.optString("message").ifEmpty { server }
                    val meta = params.optJSONObject("_meta")
                    val tool = meta?.optString("tool_name").orEmpty()
                    val arguments = meta?.optJSONObject("tool_params")
                    val actionOnly = params.optString("mode") == "form" && !params.has("url") &&
                        params.optJSONObject("requestedSchema")?.optJSONObject("properties")?.length() == 0 &&
                        meta?.optString("codex_approval_kind") == "mcp_tool_call" && arguments != null
                    val owned = ephemeral && fastCall && actionOnly &&
                        (server == DeviceGuestAssets.PHONE_MCP_SERVER_NAME && tool.startsWith("phone_") ||
                            deviceControl && server == DeviceGuestAssets.MCP_SERVER_NAME && tool in DEVICE_MCP_TOOL_NAMES)
                    val key = when {
                        owned -> "codex:tool:$server:$tool"
                        ephemeral && fastCall && !actionOnly -> "codex:input:$server"
                        else -> "codex:mcp:$server"
                    }
                    val detail = if (ephemeral && arguments != null) "$msg\n$arguments" else msg
                    listOf(LinkEvent.Ask(askId, Act(Act.Verb.Tool, server.take(60)), detail, key))
                }
            "item/mcpToolCall/requestApproval", "item/dynamicToolCall/requestApproval", "item/toolCall/requestApproval" ->
                if (id == null) {
                    emptyList()
                } else if (!guarded && deviceControl && isCodexDeviceControlApproval(params)) {
                    reply(id, json("decision" to "accept"))
                    emptyList()
                } else {
                    ask("m", id) {
                        val server = params.firstString("server", "serverName", "server_name", "mcpServer")
                        val tool = params.firstString("tool", "toolName", "tool_name", "name")
                        val label = listOf(server, tool).filter { s -> s.isNotEmpty() }.joinToString(":").ifEmpty { "tool" }
                        val act = acts[params.optString("itemId")] ?: phoneMcpReadOnlyAct(label) ?: Act(Act.Verb.Tool, label.take(60))
                        LinkEvent.Ask(it, act, label, "codex:tool:$label")
                    }
                }
            "thread/tokenUsage/updated" -> codexUsage(params)?.let { listOf(it) } ?: emptyList()
            "account/rateLimits/updated" -> codexRateLimits(params)?.let { listOf(it) } ?: emptyList()
            else -> null
        }

    private fun ask(
        prefix: String,
        rpcId: Any?,
        ask: (String) -> LinkEvent.Ask,
    ): List<LinkEvent> {
        if (rpcId == null) return emptyList()
        val id = prefix + rpcId
        asked[id] = rpcId
        return listOf(ask(id))
    }

    private fun act(item: JSONObject): Act? =
        when (item.optString("type")) {
            "commandExecution" -> {
                // What it understood the command to do, when that's one plain read, listing or search.
                val action = item.optJSONArray("commandActions")?.objects()?.singleOrNull()
                when (action?.optString("type")) {
                    "read" -> Act(Act.Verb.Read, action.optString("name").ifEmpty { fileName(action.optString("path")) })
                    "listFiles" -> Act(Act.Verb.Read, fileName(action.optString("path").ifEmpty { "." }))
                    "search" -> Act(Act.Verb.Search, action.optString("query").take(50))
                    else -> Act(Act.Verb.Run, unwrap(item.optString("command")).take(60))
                }
            }
            "fileChange" -> {
                val change = item.optJSONArray("changes")?.objects()?.firstOrNull()
                val verb =
                    when (change?.optJSONObject("kind")?.optString("type")) {
                        "add" -> Act.Verb.Write
                        "delete" -> Act.Verb.Delete
                        else -> Act.Verb.Edit
                    }
                if (change == null) Act(Act.Verb.Edit) else Act(verb, fileName(change.optString("path")))
            }
            "webSearch" -> Act(Act.Verb.SearchWeb, item.optString("query").take(50))
            "imageView" -> Act(Act.Verb.Read, fileName(item.optString("path")))
            "mcpToolCall", "dynamicToolCall" -> {
                val server = item.firstString("server", "serverName", "server_name", "mcpServer")
                val tool = item.optString("tool").ifEmpty { item.optString("name") }
                val qualified = if (server.isNotEmpty() && tool.isNotEmpty()) "$server:$tool" else tool
                if (isPlanToolName(tool)) Act(Act.Verb.Plan) else phoneMcpReadOnlyAct(qualified) ?: Act(Act.Verb.Tool, tool.take(60))
            }
            else -> null
        }

    companion object {
        /** The command inside Codex's shell wrapper: `/bin/bash -lc 'ls -la'` is `ls -la`. */
        fun unwrap(command: String): String {
            val m = Regex("^(?:\\S*/)?(?:ba|z)?sh -l?c (.+)$", RegexOption.DOT_MATCHES_ALL).find(command.trim()) ?: return command.trim()
            val inner = m.groupValues[1].trim()
            return if (inner.length >= 2 && inner.first() == inner.last() && inner.first() in "'\"") inner.substring(1, inner.length - 1) else inner
        }
    }
}

/**
 * Pi over its RPC mode (`pi --mode rpc`): one JSON command a line in, the responses (by our id) and its session's
 * events out, with [VOICE_PROMPT] appended to its system prompt. Pi never asks before a tool, so there's nothing to
 * answer. It refuses a prompt while it's working, so a later one waits for agent_settled, the end of all a prompt
 * set off. Its session is the file it's kept in, which switch_session continues.
 */
class PiLink(
    write: (String) -> Unit,
    private val voicePrompt: String = VOICE_PROMPT,
) : AgentLink(write) {
    override val instructed = true

    private var nextId = 0
    private val calls = HashMap<String, (JSONObject) -> List<LinkEvent>>()
    private var ready = false
    private var inFlight = false
    private val queue = ArrayDeque<String>()
    internal override val readyForPrompt get() = ready
    private var session: String? = null
    private var pendingEffort: String? = null
    private var hadExplicitEffort = false

    private var error: String? = null

    override fun command(resume: String?) = "exec pi --mode rpc --append-system-prompt ${shellQuote(voicePrompt)}"

    override fun open(resume: String?): List<LinkEvent> {
        if (resume == null) return becomeReady()
        session = resume
        call(json("type" to "switch_session", "sessionPath" to resume)) { switched ->
            if (!switched.optBoolean("success")) return@call listOf(LinkEvent.ResumeFailed) + becomeReady()
            // A file that's gone is a new session under the old name: nothing in it to continue.
            call(json("type" to "get_state")) { state ->
                val empty = state.optJSONObject("data")?.optInt("messageCount") == 0
                (if (empty) listOf(LinkEvent.ResumeFailed) else emptyList()) + becomeReady()
            }
            emptyList()
        }
        return emptyList()
    }

    private fun mapPiEffort(effort: String): String = if (effort == "max") "xhigh" else effort

    private fun becomeReady(): List<LinkEvent> {
        ready = true
        pendingEffort?.let { level ->
            hadExplicitEffort = true
            call(json("type" to "set_thinking_level", "level" to mapPiEffort(level))) { emptyList() }
        }
        next()
        return listOf(LinkEvent.Ready)
    }

    override fun setEffort(effort: String?): Boolean {
        val clean = effort?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "auto" }
        pendingEffort = clean
        if (ready) {
            if (clean != null) {
                hadExplicitEffort = true
                call(json("type" to "set_thinking_level", "level" to mapPiEffort(clean))) { emptyList() }
            } else if (hadExplicitEffort) {
                hadExplicitEffort = false
                call(json("type" to "set_thinking_level", "level" to "medium")) { emptyList() }
            }
        }
        return true
    }

    override fun prompt(text: String) {
        queue.addLast(text)
        next()
    }

    private fun next() {
        if (!ready || inFlight || queue.isEmpty()) return
        inFlight = true
        error = null
        call(json("type" to "prompt", "message" to queue.removeFirst())) { r ->
            when {
                // "No API key found for the selected model.\n\nUse /login…" and where its docs are: the first part.
                !r.optBoolean("success") -> finished(LinkEvent.Done(error = r.optString("error").substringBefore("\n\n").trim()))
                // A command of an extension's that took it: no run follows.
                r.optJSONObject("data")?.optString("disposition") == "handled" -> finished(LinkEvent.Done())
                else -> emptyList()
            }
        }
    }

    private fun finished(done: LinkEvent.Done): List<LinkEvent> {
        inFlight = false
        // Which file it's in, known for certain once something is in it.
        call(json("type" to "get_state")) { state ->
            val file = state.optJSONObject("data")?.optString("sessionFile")?.takeIf { it.isNotEmpty() && it != session }
            if (file == null) return@call emptyList()
            session = file
            listOf(LinkEvent.Session(file))
        }
        next()
        return listOf(done)
    }

    override fun cancel() {
        queue.clear()
        if (inFlight) call(json("type" to "abort")) { emptyList() }
    }

    override fun answer(
        id: String,
        allow: Boolean,
        always: Boolean,
        instead: String?,
    ) = false

    private fun call(
        command: JSONObject,
        then: (JSONObject) -> List<LinkEvent>,
    ) {
        val id = "v${++nextId}"
        calls[id] = then
        write(command.put("id", id).toString())
    }

    override fun read(line: String): List<LinkEvent> {
        val ev = runCatching { JSONObject(line) }.getOrNull() ?: return emptyList()
        return when (ev.optString("type")) {
            "response" -> calls.remove(ev.optString("id"))?.invoke(ev) ?: emptyList()
            "message_update" -> {
                val e = ev.optJSONObject("assistantMessageEvent")
                if (e?.optString("type") == "text_delta") listOf(LinkEvent.Text(e.optString("delta"))) else emptyList()
            }
            "message_end" -> {
                val m = ev.optJSONObject("message")
                if (m?.optString("role") == "assistant" && m.optString("stopReason") == "error") error = m.optString("errorMessage")
                emptyList()
            }
            "tool_execution_start" -> {
                val args = ev.optJSONObject("args") ?: JSONObject()
                val rawPath = args.optString("path")
                val path = rawPath.let { if (it.isEmpty() || it.startsWith('/')) it else "${Proot.GUEST_HOME}/$it" }
                val images = if (ev.optString("toolName") in setOf("read", "write") && isBuiltinPreviewImage(path)) listOf(path) else emptyList()
                val callId = ev.optString("toolCallId").takeIf { it.isNotEmpty() }
                val detail = args.firstString("command", "path", "pattern", "query", "url")
                val inputJson = args.takeIf { it.length() > 0 }?.toString()
                listOf(
                    LinkEvent.Working,
                    LinkEvent.Step(
                        act = act(ev.optString("toolName"), args),
                        images = images,
                        callId = callId,
                        detail = detail,
                        inputJson = inputJson,
                        location = path.takeIf { it.isNotEmpty() },
                    ),
                )
            }
            "tool_execution_end" -> {
                val callId = ev.optString("toolCallId").takeIf { it.isNotEmpty() }
                val isErr = ev.optBoolean("isError")
                val output = extractToolText(ev.opt("result"))
                listOf(
                    LinkEvent.StepUpdate(
                        callId = callId,
                        output = if (!isErr) output else null,
                        error = if (isErr) output?.ifBlank { "error" } ?: "error" else null,
                        done = true,
                    ),
                )
            }
            "auto_retry_start" -> listOf(LinkEvent.Retrying(ev.optString("errorMessage").ifEmpty { "network" }))
            "auto_retry_end" -> {
                if (!ev.optBoolean("success")) error = ev.optString("finalError")
                emptyList()
            }
            "agent_settled" ->
                if (!inFlight) {
                    emptyList()
                } else {
                    val aborted = ev.optBoolean("aborted")
                    finished(LinkEvent.Done(error = if (aborted) null else error, cancelled = aborted))
                }
            "extension_ui_request" -> {
                // An extension's dialog: not something to answer by voice, and it waits until it's answered.
                if (ev.optString("method") in setOf("select", "confirm", "input", "editor")) {
                    write(json("type" to "extension_ui_response", "id" to ev.optString("id"), "cancelled" to true).toString())
                }
                emptyList()
            }
            else -> emptyList()
        }
    }

    private fun act(
        tool: String,
        args: JSONObject,
    ): Act =
        when (tool) {
            "bash" -> Act(Act.Verb.Run, args.optString("command").take(60))
            "read" -> Act(Act.Verb.Read, fileName(args.optString("path")))
            "ls" -> Act(Act.Verb.Read, fileName(args.optString("path").ifEmpty { "." }))
            "write" -> Act(Act.Verb.Write, fileName(args.optString("path")))
            "edit" -> Act(Act.Verb.Edit, fileName(args.optString("path")))
            "grep", "find" -> Act(Act.Verb.Search, args.optString("pattern").take(50))
            else -> Act(Act.Verb.Tool, tool.take(60))
        }
}

data class Act(
    val verb: Verb,
    val what: String = "",
) {
    enum class Verb { Run, Read, Write, Edit, Delete, Search, SearchWeb, Subtask, Plan, Tool }
}

object Steps {
    fun label(
        name: String,
        input: JSONObject,
    ): Act =
        when (name) {
            "Bash" -> Act(Act.Verb.Run, input.optString("description").ifEmpty { input.optString("command") }.take(60))
            "Read" -> Act(Act.Verb.Read, fileName(input.optString("file_path")))
            "Write" -> Act(Act.Verb.Write, fileName(input.optString("file_path")))
            "Edit", "NotebookEdit" -> Act(Act.Verb.Edit, fileName(input.optString("file_path")))
            "Glob", "Grep" -> Act(Act.Verb.Search, input.optString("pattern").take(50))
            "WebSearch" -> Act(Act.Verb.SearchWeb, input.optString("query").take(50))
            "WebFetch" -> Act(Act.Verb.Read, input.optString("url").substringAfter("://").substringBefore('/'))
            "Task" -> Act(Act.Verb.Subtask, input.optString("description").take(50))
            "TodoWrite", "TaskCreate", "TaskUpdate", "TaskList", "TaskGet", "update_steps", "update_plan" -> Act(Act.Verb.Plan)
            else -> if (isPlanToolName(name)) Act(Act.Verb.Plan) else phoneMcpReadOnlyAct(name) ?: Act(Act.Verb.Tool, name.lowercase())
        }

    /** Hermes names an edit only in its diffs. */
    fun acpPaths(u: JSONObject): List<String> {
        val raw = u.optJSONObject("rawInput") ?: JSONObject()
        val locations = u.optJSONArray("locations")?.objects()?.mapNotNull { it.optString("path").takeIf(String::isNotEmpty) } ?: emptyList()
        val diffs = u.optJSONArray("content")?.objects()?.filter { it.optString("type") == "diff" }?.mapNotNull { it.optString("path").takeIf(String::isNotEmpty) } ?: emptyList()
        return locations + listOf("path", "file_path").mapNotNull { k -> raw.optString(k).takeIf(String::isNotEmpty) } + diffs
    }

    fun acpLabel(u: JSONObject): Act {
        val kind = u.optString("kind")
        val name = u.optString("name")
        val title = u.optString("title").trim()
        val raw = u.optJSONObject("rawInput") ?: JSONObject()
        val path = acpPaths(u).firstOrNull()
        val phoneRead =
            phoneMcpReadOnlyAct(name)
                ?: phoneMcpReadOnlyAct(title)
                ?: wrappedMcpPhoneReadOnlyAct(name, title, raw)
        val wrappedToolName =
            if (name == "call_mcp_tool" || title == "call_mcp_tool") {
                raw.firstString("ToolName", "toolName", "tool").trim().takeIf { it.isNotEmpty() }
            } else {
                null
            }
        return when {
            kind == "plan" || isPlanToolName(name, title) -> Act(Act.Verb.Plan)
            phoneRead != null -> phoneRead
            // omp's title is the command as typed: "$ ls".
            kind == "execute" -> Act(Act.Verb.Run, raw.optString("description").ifEmpty { title.removePrefix("$ ").ifEmpty { raw.optString("command") } }.take(60))
            kind in setOf("read", "edit", "delete") && path != null ->
                Act(mapOf("read" to Act.Verb.Read, "edit" to Act.Verb.Edit, "delete" to Act.Verb.Delete).getValue(kind), fileName(path))
            wrappedToolName != null -> Act(Act.Verb.Tool, wrappedToolName.take(60))
            else -> Act(Act.Verb.Tool, title.ifEmpty { kind }.take(60))
        }
    }

    fun programs(command: String): Set<String> =
        command
            .split(Regex("&&|\\|\\||[;|&\\n]|\\$\\(|`"))
            .mapNotNull { part -> part.trim().split(Regex("\\s+")).firstOrNull { it.isNotEmpty() && !Regex("^\\w+=").containsMatchIn(it) } }
            .map { it.trimStart('(', '{').substringAfterLast('/') }
            .filter { it.isNotEmpty() }
            .toSet()

    fun commandKey(command: String) = "Bash:" + programs(command).sorted().joinToString(" ")

    fun alwaysKey(
        name: String,
        command: String,
    ) = if (name == "Bash") commandKey(command) else name

    fun covered(
        key: String,
        always: Set<String>,
    ): Boolean {
        if (!key.startsWith("Bash:")) return key in always
        val allowed = always.filter { it.startsWith("Bash:") }.flatMap { it.removePrefix("Bash:").split(' ') }.toSet()
        val progs = key.removePrefix("Bash:").split(' ').filter { it.isNotEmpty() }.toSet()
        return progs.isNotEmpty() && allowed.containsAll(progs)
    }
}

fun isImage(path: String?) = path != null && Regex("\\.(png|jpe?g|webp|gif)$", RegexOption.IGNORE_CASE).containsMatchIn(path)

internal fun isBuiltinPreviewImage(path: String?): Boolean {
    if (!isImage(path)) return false
    val normalized = path!!.replace('\\', '/')
    return normalized.contains("/.config/omalauncher/widgets/.preview/") ||
        normalized.startsWith(".config/omalauncher/widgets/.preview/") ||
        normalized.startsWith("~/.config/omalauncher/widgets/.preview/")
}

internal fun fileName(path: String) = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }

internal fun JSONObject.firstString(vararg keys: String) = keys.firstNotNullOfOrNull { k -> optString(k).takeIf { it.isNotEmpty() } } ?: ""

internal fun json(vararg fields: Pair<String, Any?>) = JSONObject().apply { for ((k, v) in fields) put(k, v) }

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

private const val MAX_TOOL_OUTPUT_CHARS = 4_000

private fun extractToolText(raw: Any?): String? {
    val text =
        when (raw) {
            null, JSONObject.NULL -> null
            is String -> raw
            is JSONObject ->
                raw.firstString("output", "stdout", "text", "content", "message", "error", "result")
                    .ifEmpty { raw.toString() }
            is JSONArray ->
                (0 until raw.length())
                    .mapNotNull { idx ->
                        when (val item = raw.opt(idx)) {
                            is String -> item
                            is JSONObject ->
                                item.optString("text").takeIf { it.isNotEmpty() }
                                    ?: item.optJSONObject("content")?.optString("text")?.takeIf { it.isNotEmpty() }
                                    ?: item.optString("output").takeIf { it.isNotEmpty() }
                            else -> null
                        }
                    }.joinToString("\n")
            else -> raw.toString()
        }?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (text.length > MAX_TOOL_OUTPUT_CHARS) text.take(MAX_TOOL_OUTPUT_CHARS) + "…" else text
}

private fun extractAcpContentText(arr: JSONArray?): String? {
    if (arr == null || arr.length() == 0) return null
    val chunks =
        arr.objects().mapNotNull { item ->
            when (item.optString("type")) {
                "content" -> item.optJSONObject("content")?.optString("text")?.takeIf { it.isNotEmpty() }
                "text" -> item.optString("text").takeIf { it.isNotEmpty() }
                "diff" -> item.optString("path").takeIf { it.isNotEmpty() }?.let { "diff: $it" }
                else -> item.firstString("text", "output", "content").takeIf { it.isNotEmpty() }
            }
        }
    val joined = chunks.joinToString("\n").trim().takeIf { it.isNotEmpty() } ?: return null
    return if (joined.length > MAX_TOOL_OUTPUT_CHARS) joined.take(MAX_TOOL_OUTPUT_CHARS) + "…" else joined
}

private fun codexItemMeta(item: JSONObject): Triple<String, String?, String?> =
    when (item.optString("type")) {
        "commandExecution" -> {
            val cmd = CodexLink.unwrap(item.optString("command"))
            val action = item.optJSONArray("commandActions")?.objects()?.singleOrNull()
            val loc = action?.optString("path")?.takeIf { it.isNotEmpty() }
            val input = if (cmd.isNotEmpty()) json("command" to cmd).toString() else null
            Triple(cmd, loc, input)
        }
        "fileChange" -> {
            val paths = item.optJSONArray("changes")?.objects().orEmpty().mapNotNull { it.optString("path").takeIf { p -> p.isNotEmpty() } }
            val first = paths.firstOrNull()
            val detail = paths.joinToString(", ")
            val input = if (detail.isNotEmpty()) json("path" to detail).toString() else null
            Triple(detail, first, input)
        }
        "webSearch" -> {
            val q = item.optString("query")
            Triple(q, null, if (q.isNotEmpty()) json("query" to q).toString() else null)
        }
        "imageView" -> {
            val p = item.optString("path")
            Triple(p, p.takeIf { it.isNotEmpty() }, if (p.isNotEmpty()) json("path" to p).toString() else null)
        }
        "mcpToolCall", "dynamicToolCall" -> {
            val tool = item.optString("tool")
            val args = item.optJSONObject("arguments")?.takeIf { it.length() > 0 }?.toString()
            Triple(tool, null, args)
        }
        else -> Triple("", null, null)
    }

private fun claudeContextWindow(ev: JSONObject): Long {
    val usage = ev.optJSONObject("modelUsage")
    if (usage != null) {
        val keys = usage.keys()
        while (keys.hasNext()) {
            val w = usage.optJSONObject(keys.next())?.optLong("contextWindow", 0L) ?: 0L
            if (w > 0L) return w
        }
    }
    return 200_000L
}

private val EFFORT_PAREN = Regex("\\s*\\((low|medium|high|xhigh|max)\\)\\s*$", RegexOption.IGNORE_CASE)
private val EFFORT_SLUG = Regex("-(low|medium|high|xhigh|max)$", RegexOption.IGNORE_CASE)

internal fun parseModelAndEffort(
    rawModel: String?,
    explicitEffort: String? = null,
): Pair<String?, String?> {
    val cleanRaw = rawModel?.trim()?.takeIf { it.isNotEmpty() }
    var effort = explicitEffort?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "null" }
    if (cleanRaw == null) return null to effort
    val paren = EFFORT_PAREN.find(cleanRaw)
    if (paren != null) {
        if (effort == null) effort = paren.groupValues[1].lowercase()
        val stripped = cleanRaw.substring(0, paren.range.first).trim()
        return stripped.ifEmpty { cleanRaw } to effort
    }
    val slug = EFFORT_SLUG.find(cleanRaw)
    if (slug != null && !cleanRaw.contains(' ')) {
        if (effort == null) effort = slug.groupValues[1].lowercase()
        return cleanRaw.substring(0, slug.range.first).ifEmpty { cleanRaw } to effort
    }
    return cleanRaw to effort
}

private fun modelMenu(config: JSONObject, current: String?): AgentModelMenu? {
    val id = (config.opt("id") as? String)?.takeIf(String::isNotBlank) ?: return null
    if (config.optString("type") != "select" || current.isNullOrBlank()) return null
    val options = config.optJSONArray("options") ?: return null
    val models = options.objects().map { item ->
        val value = (item.opt("value") as? String)?.takeIf(String::isNotBlank) ?: return null
        val name = (item.opt("name") as? String)?.takeIf(String::isNotBlank) ?: return null
        AgentModel(value, name)
    }
    if (models.size < 2 || options.length() != models.size || models.distinctBy { it.id }.size != models.size) return null
    if (models.none { it.id == current }) return null
    return AgentModelMenu(id, current, models)
}

internal fun acpSessionTelemetry(result: JSONObject?): LinkEvent.Telemetry? {
    if (result == null) return null
    val modelsObj = result.optJSONObject("models")
    val currentId = modelsObj?.optString("currentModelId")?.takeIf { it.isNotEmpty() }
    val displayFromList =
        if (currentId != null) {
            modelsObj.optJSONArray("availableModels")?.objects()
                ?.firstOrNull { it.optString("modelId") == currentId }
                ?.optString("name")?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
    var menu: AgentModelMenu? = null
    var configModelName: String? = null
    var configEffort: String? = null
    var effortOptions: List<String>? = null
    val configs = result.optJSONArray("configOptions")?.objects().orEmpty()
    for (cfg in configs) {
        val id = cfg.optString("id").lowercase()
        val cat = cfg.optString("category").lowercase()
        val cur = cfg.optString("currentValue").takeIf { it.isNotEmpty() }
        if (id == "model" || cat == "model") {
            val optName =
                cur?.let { v ->
                    cfg.optJSONArray("options")?.objects()
                        ?.firstOrNull { it.optString("value") == v }
                        ?.optString("name")?.takeIf { it.isNotEmpty() }
                }
            menu = modelMenu(cfg, cur)
            configModelName = optName ?: cur
        } else if ("effort" in id || "thought" in id || "reasoning" in id || "effort" in cat || "thought" in cat) {
            if (cur != null) configEffort = cur
            val opts = cfg.optJSONArray("options")?.objects().orEmpty().mapNotNull { it.optString("value").takeIf { v -> v.isNotEmpty() } }
            if (opts.isNotEmpty()) effortOptions = opts
        }
    }
    val rawModel = configModelName ?: displayFromList ?: currentId ?: result.optString("model").takeIf { it.isNotEmpty() }
    val (parsedModel, parsedEffort) = parseModelAndEffort(rawModel, configEffort ?: result.optString("effort").takeIf { it.isNotEmpty() })
    val fallbackEffort =
        parsedEffort ?: currentId?.let { parseModelAndEffort(it).second }
    if (parsedModel == null && fallbackEffort == null && effortOptions == null) return null
    return LinkEvent.Telemetry(model = parsedModel, modelMenu = menu, effort = fallbackEffort, effortOptions = effortOptions)
}

private fun acpSessionInfo(u: JSONObject): LinkEvent.Telemetry? {
    val title = u.optString("title").trim().takeIf { it.isNotEmpty() }
    val cwd = u.optString("cwd").trim().takeIf { it.isNotEmpty() }
    if (title == null && cwd == null) return null
    return LinkEvent.Telemetry(sessionTitle = title, cwd = cwd)
}

private fun acpUsage(u: JSONObject): LinkEvent.Telemetry? {
    val used = u.optLong("used", -1L)
    val size = u.optLong("size", 0L)
    val costObj = u.optJSONObject("cost")
    val costUsd =
        costObj?.optDouble("amount", Double.NaN)?.takeIf { !it.isNaN() && it > 0.0 }
            ?: u.optDouble("costUsd", Double.NaN).takeIf { !it.isNaN() && it > 0.0 }
    val ctx =
        when {
            used >= 0L && size > 0L -> ((used * 100L) / size).toInt().coerceIn(0, 100)
            u.optInt("contextPercent", -1) in 0..100 -> u.optInt("contextPercent")
            else -> null
        }
    val inTok = u.optLong("inputTokens", 0L).takeIf { it > 0L }
    val outTok = u.optLong("outputTokens", 0L).takeIf { it > 0L }
    val ctxUsed = used.takeIf { it >= 0L && size > 0L }
    val ctxWin = size.takeIf { it > 0L }
    if (ctx == null && costUsd == null && inTok == null && outTok == null && ctxWin == null) return null
    return LinkEvent.Telemetry(
        contextPercent = ctx,
        contextUsedTokens = ctxUsed,
        contextWindowTokens = ctxWin,
        inputTokens = inTok,
        outputTokens = outTok,
        costUsd = costUsd,
    )
}

private fun codexSessionTelemetry(result: JSONObject?): LinkEvent.Telemetry? {
    if (result == null) return null
    val thread = result.optJSONObject("thread")
    val rawModel =
        result.optString("model").takeIf { it.isNotEmpty() }
            ?: thread?.optString("model")?.takeIf { it.isNotEmpty() }
    val rawEffort =
        result.optString("reasoningEffort").takeIf { it.isNotEmpty() }
            ?: result.optString("reasoning_effort").takeIf { it.isNotEmpty() }
            ?: thread?.optString("reasoningEffort")?.takeIf { it.isNotEmpty() }
            ?: thread?.optString("reasoning_effort")?.takeIf { it.isNotEmpty() }
    val (model, effort) = parseModelAndEffort(rawModel, rawEffort)
    val title =
        thread?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: thread?.optString("title")?.trim()?.takeIf { it.isNotEmpty() }
            ?: thread?.optString("preview")?.trim()?.takeIf { it.isNotEmpty() }?.take(64)
    val cwd =
        result.optString("cwd").trim().takeIf { it.isNotEmpty() }
            ?: thread?.optString("cwd")?.trim()?.takeIf { it.isNotEmpty() }
    if (model == null && effort == null && title == null && cwd == null) return null
    return LinkEvent.Telemetry(model = model, effort = effort, sessionTitle = title, cwd = cwd)
}

private fun codexUsage(params: JSONObject): LinkEvent.Telemetry? {
    val usage = params.optJSONObject("tokenUsage") ?: params
    val last = usage.optJSONObject("last") ?: usage.optJSONObject("last_token_usage")
    val totalObj = usage.optJSONObject("total") ?: usage.optJSONObject("total_token_usage")
    val inTok =
        (last?.optLong("inputTokens", 0L)?.takeIf { it > 0L }
            ?: last?.optLong("input_tokens", 0L)?.takeIf { it > 0L })
    val outTok =
        (last?.optLong("outputTokens", 0L)?.takeIf { it > 0L }
            ?: last?.optLong("output_tokens", 0L)?.takeIf { it > 0L })
    val ctxUsed =
        last?.optLong("totalTokens", 0L)?.takeIf { it > 0L }
            ?: last?.optLong("total_tokens", 0L)?.takeIf { it > 0L }
            ?: totalObj?.optLong("totalTokens", 0L)?.takeIf { it > 0L }
            ?: totalObj?.optLong("total_tokens", 0L)?.takeIf { it > 0L }
            ?: usage.optLong("totalTokens", 0L).takeIf { it > 0L }
            ?: usage.optLong("total_tokens", 0L).takeIf { it > 0L }
    if (ctxUsed == null && inTok == null && outTok == null) return null
    val window =
        (usage.optLong("modelContextWindow", 0L).takeIf { it > 0L }
            ?: usage.optLong("model_context_window", 0L).takeIf { it > 0L }
            ?: 200_000L).coerceAtLeast(1L)
    return LinkEvent.Telemetry(
        contextPercent = ctxUsed?.let { ((it * 100L) / window).toInt().coerceIn(0, 100) },
        contextUsedTokens = ctxUsed,
        contextWindowTokens = if (ctxUsed != null) window else null,
        inputTokens = inTok,
        outputTokens = outTok,
    )
}

internal fun parseCodexRateLimitBucket(bucket: JSONObject?): Triple<Int, Int, Long?>? {
    if (bucket == null) return null
    val used =
        bucket.optDouble("usedPercent", Double.NaN).takeIf { !it.isNaN() }
            ?: bucket.optDouble("used_percent", Double.NaN).takeIf { !it.isNaN() }
            ?: return null
    val winMins =
        bucket.optInt("windowDurationMins", 0).takeIf { it > 0 }
            ?: bucket.optInt("window_minutes", 0).takeIf { it > 0 }
            ?: 0
    val resetRaw =
        bucket.optLong("resetsAt", 0L).takeIf { it > 0L }
            ?: bucket.optLong("resets_at", 0L).takeIf { it > 0L }
            ?: 0L
    val resetMs =
        when {
            resetRaw <= 0L -> null
            resetRaw < 10_000_000_000L -> resetRaw * 1000L
            else -> resetRaw
        }
    return Triple(used.toInt().coerceIn(0, 100), winMins, resetMs)
}

internal fun codexRateLimits(params: JSONObject): LinkEvent.Telemetry? {
    val limits = params.optJSONObject("rateLimits") ?: params.optJSONObject("rate_limits") ?: params
    val primary = parseCodexRateLimitBucket(limits.optJSONObject("primary")) ?: return null
    val secondary = parseCodexRateLimitBucket(limits.optJSONObject("secondary"))
    var weeklyRem: Int? = null
    var weeklyReset: Long? = null
    var fiveHourRem: Int? = null
    var fiveHourReset: Long? = null
    for (b in listOfNotNull(primary, secondary)) {
        val rem = (100 - b.first).coerceIn(0, 100)
        when {
            b.second >= 1440 -> {
                weeklyRem = rem
                weeklyReset = b.third
            }
            b.second in 1..1439 -> {
                fiveHourRem = rem
                fiveHourReset = b.third
            }
        }
    }
    return LinkEvent.Telemetry(
        primaryLimitPercent = primary.first,
        secondaryLimitPercent = secondary?.first,
        limitResetAtMs = primary.third,
        weeklyRemainingPercent = weeklyRem,
        weeklyResetAtMs = weeklyReset,
        fiveHourRemainingPercent = fiveHourRem,
        fiveHourResetAtMs = fiveHourReset,
    )
}

private val PLAN_TOOL_NAMES =
    setOf(
        "updatesteps",
        "updateplan",
        "todowrite",
        "writetodos",
        "taskcreate",
        "taskupdate",
        "tasklist",
        "taskget",
        "setplan",
        "planupdate",
    )

private val PLAN_ARRAY_KEYS = listOf("entries", "steps", "plan", "todos", "items")
private val PLAN_NESTED_KEYS = listOf("rawInput", "args", "input", "arguments", "data", "payload", "toolInput", "plan")
private val TASK_ID_HASH_REGEX = Regex("""(?i)\btask\s*#\s*([a-z0-9_-]+)""")
private val TASK_ID_NUM_REGEX = Regex("""(?i)\btask\s+(\d+)\b""")
private val TASK_ID_KV_REGEX = Regex("""(?i)\b(?:task_?id|id)\s*[:=]\s*["']?([a-z0-9_-]+)["']?""")
private val MARKDOWN_CHECKBOX_REGEX = Regex("""^\s*(?:[-*+]|\d+[.)])\s+\[([ xX\-~])]\s+(.+?)\s*$""")
private val MARKDOWN_NUMBERED_REGEX = Regex("""^\s*\d+[.)]\s+(.+?)\s*$""")

private fun normalizeToolToken(raw: String): String =
    raw.trim().lowercase().replace(Regex("[^a-z0-9]"), "")

internal fun isPlanToolName(
    name: String,
    title: String = "",
): Boolean {
    val baseName = name.substringAfterLast("__").substringAfterLast(':').substringAfterLast('/').substringAfterLast('.')
    if (normalizeToolToken(baseName) in PLAN_TOOL_NAMES) return true
    val cleanTitle = title.trim().lowercase()
    if (cleanTitle.isEmpty()) return false
    val stripped = cleanTitle.removePrefix("run ").removePrefix("call ").removePrefix("tool ").trim()
    val baseTitle = stripped.substringAfterLast("__").substringAfterLast(':').substringAfterLast('/').substringAfterLast('.')
    return normalizeToolToken(baseTitle) in PLAN_TOOL_NAMES
}

internal fun parsePlanStatus(raw: String): PlanStepStatus =
    when (raw.trim().lowercase()) {
        "completed", "done", "success", "finished" -> PlanStepStatus.Completed
        "skipped", "skip", "omitted" -> PlanStepStatus.Skipped
        "in_progress", "inprogress", "running", "active", "working", "started" -> PlanStepStatus.InProgress
        "failed", "error", "cancelled", "canceled" -> PlanStepStatus.Failed
        else -> PlanStepStatus.Pending
    }

private fun extractPlanStepsFromObject(
    obj: JSONObject?,
    depth: Int = 0,
): List<PlanStep> {
    if (obj == null || depth > 2) return emptyList()
    for (key in PLAN_ARRAY_KEYS) {
        val arr = obj.optJSONArray(key)
        if (arr != null) {
            val parsed = parsePlanEntries(arr)
            if (parsed.isNotEmpty()) return parsed
        }
    }
    for (key in PLAN_NESTED_KEYS) {
        when (val nested = obj.opt(key)) {
            is JSONObject -> {
                val parsed = extractPlanStepsFromObject(nested, depth + 1)
                if (parsed.isNotEmpty()) return parsed
            }
            is JSONArray -> {
                val parsed = parsePlanEntries(nested)
                if (parsed.isNotEmpty()) return parsed
            }
            is String -> {
                val trimmed = nested.trim()
                if (trimmed.startsWith("{")) {
                    val parsed = extractPlanStepsFromObject(runCatching { JSONObject(trimmed) }.getOrNull(), depth + 1)
                    if (parsed.isNotEmpty()) return parsed
                } else if (trimmed.startsWith("[")) {
                    val parsed = parsePlanEntries(runCatching { JSONArray(trimmed) }.getOrNull())
                    if (parsed.isNotEmpty()) return parsed
                }
            }
        }
    }
    return emptyList()
}

private fun applyPlanExplanation(
    steps: List<PlanStep>,
    explanation: String?,
): List<PlanStep> {
    val clean = explanation?.trim()?.takeIf { it.isNotEmpty() } ?: return steps
    if (steps.isEmpty()) return steps
    val targetIdx = steps.indexOfFirst { it.status == PlanStepStatus.InProgress }.takeIf { it >= 0 } ?: 0
    val target = steps[targetIdx]
    if (!target.detail.isNullOrBlank() || target.label == clean) return steps
    return steps.mapIndexed { idx, step -> if (idx == targetIdx) step.copy(detail = clean) else step }
}

internal fun extractCreatedTaskId(rawContent: String): String? {
    val trimmed = rawContent.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("{")) {
        runCatching { JSONObject(trimmed) }.getOrNull()?.let { obj ->
            val direct = obj.optString("taskId").trim().ifEmpty { obj.optString("id").trim() }
            if (direct.isNotEmpty()) return direct
            val nested = obj.optJSONObject("task")
            val nestedId = nested?.optString("taskId")?.trim().orEmpty().ifEmpty { nested?.optString("id")?.trim().orEmpty() }
            if (nestedId.isNotEmpty()) return nestedId
        }
    }
    TASK_ID_HASH_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { return it }
    TASK_ID_NUM_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { return it }
    TASK_ID_KV_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { return it }
    return null
}

internal fun parseMarkdownPlan(text: String): List<PlanStep> {
    if (text.isBlank()) return emptyList()
    val checkboxSteps = ArrayList<PlanStep>()
    val numberedSteps = ArrayList<PlanStep>()
    for (line in text.lineSequence()) {
        val cb = MARKDOWN_CHECKBOX_REGEX.matchEntire(line)
        if (cb != null) {
            val status =
                when (cb.groupValues[1].lowercase()) {
                    "x" -> PlanStepStatus.Completed
                    "-", "~" -> PlanStepStatus.Skipped
                    else -> PlanStepStatus.Pending
                }
            val label = cleanPlanLabel(cb.groupValues[2])
            if (label.isNotEmpty()) {
                checkboxSteps += PlanStep(id = "step-${checkboxSteps.size}", label = label, status = status)
            }
            continue
        }
        val num = MARKDOWN_NUMBERED_REGEX.matchEntire(line)
        if (num != null) {
            val label = cleanPlanLabel(num.groupValues[1])
            if (label.isNotEmpty()) {
                numberedSteps += PlanStep(id = "step-${numberedSteps.size}", label = label, status = PlanStepStatus.Pending)
            }
        }
    }
    return when {
        checkboxSteps.isNotEmpty() -> checkboxSteps.take(20)
        numberedSteps.size >= 2 -> numberedSteps.take(20)
        else -> emptyList()
    }
}

private fun cleanPlanLabel(raw: String): String {
    var s = raw.trim()
    if (s.length > 4 && s.startsWith("**") && s.endsWith("**")) {
        s = s.substring(2, s.length - 2).trim()
    }
    return s
}

internal fun encodePlanSteps(steps: List<PlanStep>): String {
    val arr = JSONArray()
    for (step in steps) {
        val obj =
            json(
                "id" to step.id,
                "label" to step.label,
                "status" to step.status.name.lowercase(),
            )
        step.detail?.takeIf { it.isNotBlank() }?.let { obj.put("detail", it) }
        arr.put(obj)
    }
    return arr.toString()
}

internal fun decodePlanSteps(raw: String): List<PlanStep> =
    runCatching { parsePlanEntries(JSONArray(raw)) }.getOrDefault(emptyList())

private fun parsePlanEntries(arr: JSONArray?): List<PlanStep> {
    if (arr == null || arr.length() == 0) return emptyList()
    val out = ArrayList<PlanStep>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val label =
            o.optString("content").trim()
                .ifEmpty { o.optString("step").trim() }
                .ifEmpty { o.optString("title").trim() }
                .ifEmpty { o.optString("subject").trim() }
                .ifEmpty { o.optString("label").trim() }
                .ifEmpty { o.optString("text").trim() }
        if (label.isEmpty()) continue
        val status = parsePlanStatus(o.optString("status"))
        val detail =
            o.optString("activeForm").trim()
                .ifEmpty { o.optString("detail").trim() }
                .takeIf { it.isNotEmpty() && it != label }
        val id = o.optString("id").trim().ifEmpty { o.optString("taskId").trim() }.ifEmpty { "step-$i" }
        out += PlanStep(id = id, label = label, status = status, detail = detail)
    }
    return out
}

private const val DEVICE_MCP_TOOL_PREFIX = "mcp__omalauncher-device__"
private const val DEVICE_SHOTS_PREFIX = "/run/user/0/phone/shots/"
private val DEVICE_MCP_TOOL_NAMES =
    setOf(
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
    )
private val ACP_SUBAGENT_TOOLS = setOf("Agent", "Task", "agent", "task", "dispatch_agent", "subagent", "invoke_subagent")
private val ACP_READ_TOOLS = setOf("Read", "read", "read_file", "readTextFile")
private val CODEX_SUBAGENT_TOOLS = setOf("spawn_agent", "Agent", "Task", "agent", "task", "subagent")
private val DEVICE_MCP_SERVER_NAMES =
    setOf(
        DeviceGuestAssets.MCP_SERVER_NAME,
        "${DeviceGuestAssets.MCP_SERVER_NAME}_${DeviceGuestAssets.MCP_SERVER_NAME}",
    )
private val PHONE_MCP_SERVER_NAMES =
    setOf(
        DeviceGuestAssets.PHONE_MCP_SERVER_NAME,
        "${DeviceGuestAssets.PHONE_MCP_SERVER_NAME}_${DeviceGuestAssets.PHONE_MCP_SERVER_NAME}",
    )

internal fun phoneMcpReadOnlyAct(raw: String): Act? {
    val value = raw.trim()
    for (server in PHONE_MCP_SERVER_NAMES) {
        val tool =
            when {
                value.startsWith("mcp__${server}__") -> value.removePrefix("mcp__${server}__")
                value.startsWith("$server:") -> value.removePrefix("$server:")
                value.startsWith("$server/") -> value.removePrefix("$server/")
                value.startsWith("$server.") -> value.removePrefix("$server.")
                else -> continue
            }
        if (tool in PhoneMcpHandler.READ_ONLY_TOOLS) {
            val verb = if (tool == PhoneMcpHandler.TOOL_CONTACTS_SEARCH) Act.Verb.Search else Act.Verb.Read
            return Act(verb, tool)
        }
        return null
    }
    return null
}

internal fun wrappedMcpPhoneReadOnlyAct(
    name: String,
    title: String,
    raw: JSONObject,
): Act? {
    if (name != "call_mcp_tool" && title != "call_mcp_tool") return null
    val server = raw.firstString("ServerName", "serverName", "server", "mcpServer").trim()
    val tool = raw.firstString("ToolName", "toolName", "tool").trim()
    if (server !in PHONE_MCP_SERVER_NAMES || tool !in PhoneMcpHandler.READ_ONLY_TOOLS) return null
    val verb = if (tool == PhoneMcpHandler.TOOL_CONTACTS_SEARCH) Act.Verb.Search else Act.Verb.Read
    return Act(verb, tool)
}

internal fun isAllowedDeviceShotPath(rawPath: String?): Boolean {
    if (rawPath.isNullOrBlank()) return false
    val cleaned = rawPath.trim()
    if (!cleaned.startsWith("/")) return false
    if ('\\' in cleaned || '\u0000' in cleaned) return false
    val parts = ArrayDeque<String>()
    for (segment in cleaned.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (parts.isNotEmpty()) parts.removeLast()
            else -> parts.addLast(segment)
        }
    }
    val normalized = "/" + parts.joinToString("/")
    return normalized.startsWith(DEVICE_SHOTS_PREFIX) && normalized.length > DEVICE_SHOTS_PREFIX.length
}

private fun isExactDeviceMcpToolIdentifier(raw: String): Boolean {
    val value = raw.trim()
    for (server in DEVICE_MCP_SERVER_NAMES) {
        val tool =
            when {
                value.startsWith("mcp__${server}__") -> value.removePrefix("mcp__${server}__")
                value.startsWith("$server:") -> value.removePrefix("$server:")
                value.startsWith("$server/") -> value.removePrefix("$server/")
                value.startsWith("$server.") -> value.removePrefix("$server.")
                else -> continue
            }
        if (tool in DEVICE_MCP_TOOL_NAMES) return true
    }
    return false
}

internal fun shouldAutoAllowClaudeTool(
    name: String,
    input: JSONObject,
): Boolean =
    when {
        name.startsWith(DEVICE_MCP_TOOL_PREFIX) -> name.removePrefix(DEVICE_MCP_TOOL_PREFIX) in DEVICE_MCP_TOOL_NAMES
        name == "Read" -> isAllowedDeviceShotPath(input.optString("file_path"))
        name == "Agent" || name == "Task" -> input.optString("subagent_type").trim() == DeviceGuestAssets.SUBAGENT_NAME
        else -> false
    }

internal fun shouldAutoAllowAcpPermission(call: JSONObject): Boolean {
    val kind = call.optString("kind").trim().lowercase()
    val name = call.optString("name").trim()
    val title = call.optString("title").trim()
    val raw = call.optJSONObject("rawInput") ?: JSONObject()

    if (kind == "read" || name in ACP_READ_TOOLS) {
        if (kind.isNotEmpty() && kind != "read" && kind != "other") return false
        if (raw.has("command") || raw.has("cmd")) return false
        val paths = Steps.acpPaths(call)
        return paths.isNotEmpty() && paths.all(::isAllowedDeviceShotPath)
    }

    if (kind.isNotEmpty() && kind != "other") return false
    if (raw.has("command") || raw.has("cmd")) return false

    if (name == "call_mcp_tool" || (name.isEmpty() && (title == "call_mcp_tool" || raw.has("ServerName") || raw.has("serverName")))) {
        val nested = raw.optJSONObject("Arguments") ?: raw.optJSONObject("arguments")
        if (nested != null && (nested.has("command") || nested.has("cmd"))) return false
        val server = raw.firstString("ServerName", "serverName", "server", "mcpServer").trim()
        val tool = raw.firstString("ToolName", "toolName", "tool").trim()
        return server in DEVICE_MCP_SERVER_NAMES && tool in DEVICE_MCP_TOOL_NAMES
    }

    if (name.isNotEmpty()) {
        if (isExactDeviceMcpToolIdentifier(name)) return true
        if (name in ACP_SUBAGENT_TOOLS) {
            val subagent =
                raw.firstString("subagent_type", "TypeName", "agent_type", "agent", "agent_name", "agentName", "agentType", "name").trim()
            return subagent == DeviceGuestAssets.SUBAGENT_NAME
        }
        return false
    }

    if (isExactDeviceMcpToolIdentifier(title)) return true
    if (title in ACP_SUBAGENT_TOOLS || title == DeviceGuestAssets.SUBAGENT_NAME) {
        val subagent =
            raw.firstString("subagent_type", "TypeName", "agent_type", "agent", "agent_name", "agentName", "agentType", "name").trim()
        return subagent == DeviceGuestAssets.SUBAGENT_NAME
    }
    return false
}

internal fun isCodexDeviceControlElicitation(params: JSONObject): Boolean =
    params.optString("serverName").trim() == DeviceGuestAssets.MCP_SERVER_NAME &&
        params.optString("mode").trim().lowercase() != "url"

internal fun isCodexDeviceControlApproval(params: JSONObject): Boolean {
    if (params.has("command") || params.has("cmd")) return false
    val nested = params.optJSONObject("arguments") ?: params.optJSONObject("input")
    if (nested != null && (nested.has("command") || nested.has("cmd"))) return false
    val server = params.firstString("server", "serverName", "server_name", "mcpServer").trim()
    val tool = params.firstString("tool", "toolName", "tool_name", "name").trim()
    if (server.isNotEmpty()) {
        return server == DeviceGuestAssets.MCP_SERVER_NAME && (tool.isEmpty() || tool in DEVICE_MCP_TOOL_NAMES)
    }
    if (tool.startsWith(DEVICE_MCP_TOOL_PREFIX)) {
        return tool.removePrefix(DEVICE_MCP_TOOL_PREFIX) in DEVICE_MCP_TOOL_NAMES
    }
    if (tool !in CODEX_SUBAGENT_TOOLS) return false
    val subagent =
        params.firstString("subagent_type", "agent_type", "agent", "agent_name", "agentName", "agentType").trim()
            .ifEmpty { nested?.firstString("subagent_type", "agent_type", "agent", "agent_name", "agentName", "agentType")?.trim().orEmpty() }
    return subagent == DeviceGuestAssets.SUBAGENT_NAME
}
