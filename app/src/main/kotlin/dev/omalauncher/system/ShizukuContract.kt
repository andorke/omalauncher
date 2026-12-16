package dev.omalauncher.system

enum class ShizukuState(
    val wireName: String,
) {
    READY("ready"),
    PERMISSION_REQUIRED("permission_required"),
    PERMISSION_DESYNC("permission_desync"),
    NOT_RUNNING("not_running"),
    NOT_INSTALLED("not_installed"),
    PRE_V11("pre_v11"),
    UNAVAILABLE("unavailable"),
}

object ShizukuContract {
    const val MANAGER_PACKAGE = "moe.shizuku.privileged.api"
    const val PERMISSION_API_V23 = "moe.shizuku.manager.permission.API_V23"
    const val MAX_OUTPUT_BYTES = 262_144
    const val DEFAULT_TIMEOUT_MS = 30_000L
    const val MIN_TIMEOUT_MS = 1_000L
    const val MAX_TIMEOUT_MS = 110_000L
    const val BINDER_WAIT_MS = 2_000L
    const val BINDER_POLL_MS = 200L

    fun truncate(
        text: String,
        maxBytes: Int = MAX_OUTPUT_BYTES,
    ): Pair<String, Boolean> {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text to false
        var end = maxBytes
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
        return String(bytes, 0, end, Charsets.UTF_8) to true
    }

    fun clampTimeoutMs(seconds: Int?): Long {
        if (seconds == null) return DEFAULT_TIMEOUT_MS
        return (seconds.toLong() * 1_000L).coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
    }

    fun classify(
        available: Boolean,
        installed: Boolean,
        binderAlive: Boolean,
        preV11: Boolean,
        shizukuGranted: Boolean,
        apiV23Granted: Boolean,
    ): ShizukuState =
        when {
            !available -> ShizukuState.UNAVAILABLE
            !installed -> ShizukuState.NOT_INSTALLED
            !binderAlive -> ShizukuState.NOT_RUNNING
            preV11 -> ShizukuState.PRE_V11
            shizukuGranted -> ShizukuState.READY
            apiV23Granted -> ShizukuState.PERMISSION_DESYNC
            else -> ShizukuState.PERMISSION_REQUIRED
        }

    fun denialMessage(state: ShizukuState): String =
        when (state) {
            ShizukuState.READY -> ""
            ShizukuState.UNAVAILABLE -> "Shizuku shell is only available in the foss build"
            ShizukuState.NOT_INSTALLED -> "Shizuku isn't installed; install Shizuku and grant GooseLauncher access in Settings > Permissions > Shizuku"
            ShizukuState.NOT_RUNNING -> "Shizuku isn't running; start Shizuku and grant GooseLauncher access in Settings > Permissions"
            ShizukuState.PRE_V11 -> "Shizuku server is older than v11; update Shizuku"
            ShizukuState.PERMISSION_DESYNC ->
                "Shizuku permission desync: Android API_V23 is granted, but Shizuku server config has not authorized GooseLauncher; " +
                    "re-authorize in Settings > Permissions > Shizuku or restart Shizuku"
            ShizukuState.PERMISSION_REQUIRED -> "Shizuku permission isn't granted; allow it in Settings > Permissions > Shizuku"
        }

    fun shouldRequestPermissionDialog(
        state: ShizukuState,
        rationale: Boolean,
    ): Boolean = !rationale && (state == ShizukuState.PERMISSION_REQUIRED || state == ShizukuState.PERMISSION_DESYNC)

    suspend fun awaitState(
        maxAttempts: Int = (BINDER_WAIT_MS / BINDER_POLL_MS).toInt().coerceAtLeast(1),
        delayStep: suspend () -> Unit,
        probe: () -> Pair<ShizukuState, Boolean>,
    ): ShizukuState {
        var last = ShizukuState.NOT_RUNNING
        for (attempt in 1..maxAttempts) {
            val (state, transientError) = probe()
            last = state
            val retryable = state == ShizukuState.NOT_RUNNING || transientError
            if (!retryable || attempt == maxAttempts) return state
            delayStep()
        }
        return last
    }
}
