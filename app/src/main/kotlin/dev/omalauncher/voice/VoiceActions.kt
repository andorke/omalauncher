package dev.omalauncher.voice

import android.content.Context
import android.text.format.DateFormat
import android.widget.Toast
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.PhoneBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.Date

internal fun matchApplication(name: String, apps: List<Pair<String, String>>): String? {
    val telegram = name in setOf("телегу", "телеграм", "телеграмм", "telegram")
    return apps.filter { (label, pkg) ->
        if (telegram) pkg in setOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram")
        else label.equals(name, ignoreCase = true)
    }.singleOrNull()?.second
}

internal suspend fun QuickAction.runCommand(
    apps: List<Pair<String, String>>,
    execute: suspend (List<String>) -> JSONObject,
): JSONObject? {
    val args = when (this) {
        QuickAction.Invalid -> return null
        is QuickAction.Open -> listOf("launch", matchApplication(label, apps) ?: return null)
        is QuickAction.Control -> args.toList()
        is QuickAction.Volume -> {
            val current = if (relative) execute(listOf("volume")).getInt("level") else 0
            listOf("volume", "media", target(current).toString())
        }
    }
    return execute(args)
}

internal fun Runtime.routeVoice(context: Context, scope: CoroutineScope, text: String, allowed: () -> Boolean = { true }): Boolean {
    if (!allowed() || !context.voiceUnlocked() || !EdgePrefs.enabled(context, "commands") || agentHub.activeTab?.approvals?.isNotEmpty() == true) return false
    val action = runCatching { VoiceGrammar.parse(text, native = true) }.getOrElse { QuickAction.Invalid } ?: return false
    val apps = if (action is QuickAction.Open) androidApps.apps.map { it.label to it.component.packageName } else emptyList()
    scope.launch {
        val message = runCatching {
            val result = withTimeout(4000) {
                withContext(Dispatchers.IO) {
                    action.runCommand(apps) { args ->
                        check(context.voiceUnlocked() && allowed())
                        val answer = phoneBridge.executeCommand(args)
                        check(answer is PhoneBridge.Answer.Ok)
                        JSONObject(answer.text.substringAfter('\n', "{}"))
                    }
                }
            }
            when {
                result == null -> context.getString(R.string.edge_clarify)
                action is QuickAction.Volume -> "♫ ${result.getInt("level")}%"
                action == QuickAction.Control.Anc -> {
                    check(result.optString("mode") == "anc")
                    "✓ ANC"
                }
                action == QuickAction.Control.Alarm -> if (result.optBoolean("set")) {
                    DateFormat.getTimeFormat(context).format(Date(result.getLong("time") * 1000))
                } else "⏰ —"
                action == QuickAction.Control.Proxy -> context.getString(if (result.getBoolean("running")) R.string.style_on else R.string.style_off)
                else -> "✓ $text"
            }
        }.getOrElse { context.getString(R.string.edge_failed) }
        val toast = Toast.makeText(context, message, Toast.LENGTH_SHORT)
        toast.show()
        try {
            delay(1200)
        } finally {
            toast.cancel()
        }
    }
    return true
}
