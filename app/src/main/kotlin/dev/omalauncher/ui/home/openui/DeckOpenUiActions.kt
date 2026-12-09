package dev.omalauncher.ui.home.openui

import com.openui.compose.OpenUIActionEvent
import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIObject
import dev.omalauncher.voice.ApprovalMode
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal enum class OpenUiPhoneDecision {
    Allow,
    RequireConfirm,
    Deny,
}

internal data class OpenUiContinueSubmission(
    val agentPrompt: String,
    val displayText: String,
)

internal sealed interface DeckOpenUiCustomAction {
    data class CollapseCard(val summary: String) : DeckOpenUiCustomAction

    data class RunPhoneCommand(val request: RunPhone) : DeckOpenUiCustomAction
}

internal object DeckOpenUiActions {
    private val ALLOWED_COMMANDS =
        setOf(
            "airpods",
            "volume",
            "modes",
            "proxy",
            "shizuku.reconnect",
            "share",
            "notify",
            "launch",
        )

    fun isAllowedUrl(url: String): Boolean {
        val trimmed = url.trim().lowercase(Locale.ROOT)
        return trimmed.startsWith("http://") || trimmed.startsWith("https://")
    }

    fun decodeCustomAction(event: OpenUIActionEvent.Custom): DeckOpenUiCustomAction? {
        val obj = event.params as? OpenUIObject ?: return null
        return when (event.name) {
            "Collapse" -> {
                val summary = obj["summary"]?.stringOrNull()?.trim().orEmpty()
                if (summary.isNotEmpty()) DeckOpenUiCustomAction.CollapseCard(summary) else null
            }
            "RunPhone" -> {
                val command = obj["command"]?.stringOrNull()?.trim().orEmpty()
                if (command.isEmpty()) return null
                val args = (obj["args"] as? OpenUIArray)?.items?.mapNotNull { it.stringOrNull() }.orEmpty()
                val confirm = obj["confirm"]?.boolOrNull() ?: false
                DeckOpenUiCustomAction.RunPhoneCommand(RunPhone(command, args, confirm))
            }
            else -> null
        }
    }

    fun isAllowedPhoneCommand(command: String): Boolean = command.trim().lowercase(Locale.ROOT) in ALLOWED_COMMANDS

    fun isReadOnlyPhoneCommand(
        command: String,
        args: List<String>,
    ): Boolean {
        val cmd = command.trim().lowercase(Locale.ROOT)
        val first = args.firstOrNull()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when (cmd) {
            "airpods", "volume", "modes" -> args.isEmpty()
            "proxy" -> first.isEmpty() || first == "status"
            else -> false
        }
    }

    fun evaluatePhoneCommand(
        command: String,
        args: List<String>,
        confirm: Boolean,
        approvalMode: ApprovalMode,
    ): OpenUiPhoneDecision {
        if (!isAllowedPhoneCommand(command)) return OpenUiPhoneDecision.Deny
        val readOnly = isReadOnlyPhoneCommand(command, args)
        return when (approvalMode) {
            ApprovalMode.Auto -> if (confirm) OpenUiPhoneDecision.RequireConfirm else OpenUiPhoneDecision.Allow
            ApprovalMode.Safe -> if (readOnly && !confirm) OpenUiPhoneDecision.Allow else OpenUiPhoneDecision.RequireConfirm
            ApprovalMode.Ask -> OpenUiPhoneDecision.RequireConfirm
        }
    }

    fun formatContinuePrompt(event: OpenUIActionEvent.ContinueConversation): String {
        val base = event.message.trim().ifEmpty { event.humanFriendlyMessage.trim() }
        val contextJson = event.context?.toJson()?.takeIf { it.isNotBlank() && it != "null" && it != "{}" }
        val formJson =
            event.formState
                ?.takeIf { it.value.keys.isNotEmpty() }
                ?.toJson()
                ?.takeIf { it.isNotBlank() && it != "{}" }
        val parts = ArrayList<String>(3)
        if (base.isNotEmpty()) parts += base
        if (contextJson != null) parts += contextJson
        if (formJson != null && formJson != contextJson) parts += formJson
        return parts.joinToString("\n")
    }

    fun formatContinueSubmission(event: OpenUIActionEvent.ContinueConversation): OpenUiContinueSubmission? {
        val agentPrompt = formatContinuePrompt(event)
        if (agentPrompt.isEmpty()) return null
        val human = stripTechnicalPayload(event.humanFriendlyMessage.trim())
        val messageClean = stripTechnicalPayload(event.message.trim())
        val display =
            human
                .ifEmpty { messageClean }
                .ifEmpty { summarizeHumanValues(event.formState?.toJson()) }
                .ifEmpty { summarizeHumanValues(event.context?.toJson()) }
                .ifEmpty { event.humanFriendlyMessage.trim().ifEmpty { event.message.trim() } }
        return OpenUiContinueSubmission(
            agentPrompt = agentPrompt,
            displayText = display,
        )
    }

    internal fun stripTechnicalPayload(raw: String): String {
        if (raw.isEmpty()) return ""
        val lines =
            raw.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !isJsonLiteral(it) }
                .toList()
        if (lines.isEmpty()) return ""
        val joined = lines.joinToString("\n")
        val lastBrace = joined.lastIndexOf('{')
        if (lastBrace > 0) {
            val tail = joined.substring(lastBrace).trim()
            if (isJsonLiteral(tail)) {
                val head = joined.substring(0, lastBrace).trimEnd(' ', '\t', '\n', ':', '-', '·', '|')
                if (head.isNotEmpty()) return head
            }
        }
        return joined
    }

    private fun isJsonLiteral(text: String): Boolean {
        if (text.length < 2) return false
        return when {
            text.startsWith("{") && text.endsWith("}") -> runCatching { JSONObject(text) }.isSuccess
            text.startsWith("[") && text.endsWith("]") -> runCatching { JSONArray(text) }.isSuccess
            else -> false
        }
    }

    private fun summarizeHumanValues(json: String?): String {
        val trimmed = json?.trim().orEmpty()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return ""
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return ""
        val values = ArrayList<String>(4)
        val keys = obj.keys()
        while (keys.hasNext() && values.size < 4) {
            val key = keys.next()
            if (obj.isNull(key)) continue
            val value = obj.get(key)
            if (value is String) {
                val clean = value.trim()
                if (clean.isNotEmpty() && !isJsonLiteral(clean)) {
                    values += clean
                }
            }
        }
        return values.joinToString(" · ").take(80)
    }
}
