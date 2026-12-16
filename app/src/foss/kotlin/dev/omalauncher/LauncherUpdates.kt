package dev.omalauncher

import android.content.Context
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest

@Suppress("UNUSED_PARAMETER")
class LauncherUpdates(context: Context) {
    val available = false
    val checking = false
    val failed = false
    val version: String? = null

    fun check(force: Boolean = false) = Unit

    fun start(launcher: ActivityResultLauncher<IntentSenderRequest>) = Unit

    fun onResult(resultCode: Int) = Unit
}
