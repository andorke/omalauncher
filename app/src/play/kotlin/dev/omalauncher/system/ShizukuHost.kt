package dev.omalauncher.system

import android.content.Context
import dev.omalauncher.linux.PhoneBridge

class ShizukuHost(
    @Suppress("UNUSED_PARAMETER") context: Context,
) {
    val available: Boolean = false

    fun ready(): Boolean = false

    fun requestPermission() {}

    internal suspend fun exec(
        command: String,
        timeoutMs: Long = ShizukuContract.DEFAULT_TIMEOUT_MS,
    ): PhoneBridge.Answer = PhoneBridge.Answer.Denied("Shizuku shell is only available in the foss build")
}
