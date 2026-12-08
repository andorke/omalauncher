package dev.omalauncher.ui.home.openui

import com.openui.compose.OpenUIActionEvent
import dev.omalauncher.voice.ApprovalMode
import java.util.Locale

internal enum class OpenUiPhoneDecision {
    Allow,
    RequireConfirm,
    Deny,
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
}
