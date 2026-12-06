package dev.omalauncher.appwidgets

import android.app.ActivityOptions
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Bundle

internal class NativeWidgetContext(context: Context) : ContextWrapper(context) {
    var visible: () -> Boolean = { false }

    override fun startIntentSender(intent: IntentSender, fillInIntent: Intent?, flagsMask: Int, flagsValues: Int, extraFlags: Int) =
        startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, null)

    override fun startIntentSender(intent: IntentSender, fillInIntent: Intent?, flagsMask: Int, flagsValues: Int, extraFlags: Int, options: Bundle?) {
        val granted = if (Build.VERSION.SDK_INT >= 34 && visible()) launchOptions(options) else options
        super.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, granted)
    }

    @androidx.annotation.RequiresApi(34)
    @Suppress("DEPRECATION")
    private fun launchOptions(options: Bundle?): Bundle {
        val defaults = ActivityOptions.makeBasic().toBundle()
        val grant = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
            if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
        ).toBundle()
        for (key in defaults.keySet()) if (defaults.get(key) == grant.get(key)) grant.remove(key)
        return (options?.let(::Bundle) ?: Bundle()).apply { putAll(grant) }
    }
}
