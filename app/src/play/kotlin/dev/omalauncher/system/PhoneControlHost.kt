package dev.omalauncher.system

import android.content.Context
import dev.omalauncher.linux.PhoneBridge

class PhoneControlHost(
    @Suppress("UNUSED_PARAMETER") context: Context,
) {
    val available: Boolean = false

    fun enabled(): Boolean = false

    fun expandNotifications(): Boolean = false

    fun openSettings() {}

    internal suspend fun handle(args: List<String>): PhoneBridge.Answer =
        PhoneBridge.Answer.Denied("ui control is only available in the foss build")
}
