package dev.omalauncher.system

import android.content.Context
import dev.omalauncher.linux.PhoneBridge

class ShizukuHost(
    @Suppress("UNUSED_PARAMETER") context: Context,
) {
    val available: Boolean = false

    fun state(): ShizukuState = ShizukuState.UNAVAILABLE

    fun ready(): Boolean = false

    suspend fun awaitState(
        @Suppress("UNUSED_PARAMETER") timeoutMs: Long = ShizukuContract.BINDER_WAIT_MS,
    ): ShizukuState = ShizukuState.UNAVAILABLE

    fun observe(
        @Suppress("UNUSED_PARAMETER") onChange: () -> Unit,
    ): () -> Unit = {}

    fun openManager() {}

    fun requestPermission() {}

    internal suspend fun exec(
        @Suppress("UNUSED_PARAMETER") command: String,
        @Suppress("UNUSED_PARAMETER") timeoutMs: Long = ShizukuContract.DEFAULT_TIMEOUT_MS,
    ): PhoneBridge.Answer = PhoneBridge.Answer.Denied(ShizukuContract.denialMessage(ShizukuState.UNAVAILABLE))
}
