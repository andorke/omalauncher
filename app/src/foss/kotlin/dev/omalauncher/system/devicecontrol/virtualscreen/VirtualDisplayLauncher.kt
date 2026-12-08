package dev.omalauncher.system.devicecontrol.virtualscreen

import android.content.Context
import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.system.ShizukuHost
import org.json.JSONObject

class VirtualDisplayLauncher(
    private val context: Context,
    private val shizuku: ShizukuHost,
) {
    suspend fun launchApp(
        packageName: String,
        displayId: Int,
    ): Result<String> {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) {
            return Result.failure(IllegalArgumentException("package name must not be blank"))
        }
        if (displayId < 0) {
            return Result.failure(IllegalArgumentException("invalid display id $displayId"))
        }
        val component =
            runCatching {
                context.packageManager.getLaunchIntentForPackage(pkg)?.component?.flattenToShortString()
            }.getOrNull()
        val cmd = buildLaunchAppCommand(pkg, component, displayId)
        return parseAnswer(shizuku.exec(cmd))
    }

    suspend fun launchUrl(
        url: String,
        displayId: Int,
    ): Result<String> {
        val target = url.trim()
        if (target.isEmpty() || !isAllowedLaunchUrl(target)) {
            return Result.failure(IllegalArgumentException("unsupported or empty url"))
        }
        if (displayId < 0) {
            return Result.failure(IllegalArgumentException("invalid display id $displayId"))
        }
        val cmd = buildLaunchUrlCommand(target, displayId)
        return parseAnswer(shizuku.exec(cmd))
    }

    companion object {
        private val DISALLOWED_SCHEMES = setOf("file", "content", "javascript", "data", "intent", "blob", "about")

        fun isAmError(
            exitCode: Int,
            output: String,
        ): Boolean {
            if (exitCode != 0) return true
            return output.lineSequence().any { raw ->
                val line = raw.trimStart().lowercase()
                line.startsWith("error:") ||
                    line.startsWith("error type ") ||
                    line.startsWith("exception occurred") ||
                    line.startsWith("android.util.androidexception") ||
                    line.startsWith("java.lang.")
            }
        }

        internal fun parseAnswer(answer: PhoneBridge.Answer): Result<String> {
            if (answer !is PhoneBridge.Answer.Ok) {
                return Result.failure(IllegalStateException(answer.text))
            }
            val jsonText = answer.text.substringAfter('\n', "")
            val obj =
                runCatching { JSONObject(jsonText) }.getOrElse {
                    return Result.failure(IllegalStateException("invalid shizuku response"))
                }
            val exitCode = obj.optInt("exitCode", -1)
            val stdout = obj.optString("stdout", "")
            val stderr = obj.optString("stderr", "")
            val combined = listOf(stdout, stderr).filter { it.isNotBlank() }.joinToString("\n")
            if (isAmError(exitCode, combined)) {
                return Result.failure(IllegalStateException(combined.ifBlank { "am start exited with $exitCode" }))
            }
            return Result.success(combined.ifBlank { "started" })
        }

        internal fun buildLaunchAppCommand(
            packageName: String,
            componentShortName: String?,
            displayId: Int,
        ): String =
            if (!componentShortName.isNullOrBlank()) {
                "am start --display $displayId -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n ${shellQuote(componentShortName)}"
            } else {
                "am start --display $displayId -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p ${shellQuote(packageName)}"
            }

        internal fun buildLaunchUrlCommand(
            url: String,
            displayId: Int,
        ): String = "am start --display $displayId -a android.intent.action.VIEW -d ${shellQuote(url)}"

        internal fun isAllowedLaunchUrl(url: String): Boolean {
            val idx = url.indexOf(':')
            if (idx <= 0) return false
            val scheme = url.substring(0, idx).lowercase()
            return scheme[0].isLetter() &&
                scheme.all { it.isLetterOrDigit() || it in "+.-" } &&
                scheme !in DISALLOWED_SCHEMES
        }
    }
}
