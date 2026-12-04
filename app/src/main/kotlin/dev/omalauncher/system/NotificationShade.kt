package dev.omalauncher.system

import android.annotation.SuppressLint
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

sealed interface ShadeExpandResult {
    data object Accessibility : ShadeExpandResult

    data object StatusBar : ShadeExpandResult

    data object Shizuku : ShadeExpandResult

    data object Unavailable : ShadeExpandResult
}

class NotificationShadeOpener(
    private val context: Context,
    private val phoneControl: PhoneControlHost,
    private val shizuku: ShizukuHost,
    private val scope: CoroutineScope,
) {
    fun expand(): ShadeExpandResult {
        if (phoneControl.expandNotifications()) return ShadeExpandResult.Accessibility
        if (expandViaStatusBarManager()) return ShadeExpandResult.StatusBar
        if (shizuku.available) {
            scope.launch {
                if (shizuku.ready()) {
                    shizuku.exec("cmd statusbar expand-notifications")
                }
            }
            return ShadeExpandResult.Shizuku
        }
        return ShadeExpandResult.Unavailable
    }

    @SuppressLint("WrongConstant", "PrivateApi")
    private fun expandViaStatusBarManager(): Boolean {
        if (!context.declares(EXPAND_PERMISSION)) return false
        return runCatching {
            val service = context.getSystemService("statusbar") ?: return false
            val clazz = Class.forName("android.app.StatusBarManager")
            val method = clazz.getMethod("expandNotificationsPanel")
            method.invoke(service)
            true
        }.getOrDefault(false)
    }

    companion object {
        private const val EXPAND_PERMISSION = "android.permission.EXPAND_STATUS_BAR"
    }
}
