package dev.omalauncher.digitalassistant.vis

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.provider.Settings

object AssistantRoleHelper {
    fun isDefaultAssistant(context: Context): Boolean {
        val roles = context.getSystemService(RoleManager::class.java)
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && roles.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
            return true
        }
        val configured = runCatching {
            Settings.Secure.getString(context.contentResolver, "assistant")
        }.getOrNull()
        return configured?.startsWith("${context.packageName}/") == true
    }

    fun voiceInputSettingsIntent(): Intent =
        Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun openAssistantSettings(context: Context) {
        val primary = voiceInputSettingsIntent()
        val opened = runCatching { context.startActivity(primary) }.isSuccess
        if (!opened) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}
