package dev.omalauncher.ui.home

internal const val CLAY_FIRST_FRAME_TIMEOUT_MS = 900L
internal const val CLAY_CROSSFADE_WAIT_TIMEOUT_MS = 1_200L
internal const val CLAY_MAX_FRAME_RETRIES = 1
internal const val CLAY_MAX_VISIBILITY_RECOVERIES = 2
internal const val KEYGUARD_POLL_INTERVAL_MS = 200L
internal const val KEYGUARD_POLL_MAX_ATTEMPTS = 20

internal enum class ClayWatchdogAction {
    None,
    RetryOpen,
    CancelStalledCrossfade,
    Fail,
}

internal fun shouldSuppressFallbackCanvas(
    modeActive: Boolean,
    mini: Boolean,
    clayVideoFailed: Boolean,
    clayFrameReady: Boolean,
): Boolean = !modeActive && !mini && !clayVideoFailed && clayFrameReady

internal fun shouldShowClayVideoLayer(
    clayFrameReady: Boolean,
    hideForLedFlight: Boolean,
    hideForAssembly: Boolean,
): Boolean = clayFrameReady && !hideForLedFlight && !hideForAssembly

internal fun shouldRecoverClayVideoOnVisible(
    wasVisible: Boolean,
    nowVisible: Boolean,
    clayVideoFailed: Boolean,
    recoveryAttempts: Int,
    maxRecoveries: Int = CLAY_MAX_VISIBILITY_RECOVERIES,
): Boolean = !wasVisible && nowVisible && clayVideoFailed && recoveryAttempts < maxRecoveries

internal fun shouldPollKeyguardUnlock(
    started: Boolean,
    obscured: Boolean,
    interactive: Boolean,
    locked: Boolean,
): Boolean = started && !obscured && interactive && locked

internal fun shouldStartImmediatelyInsteadOfCrossfade(
    prevActive: Boolean,
    activeHasPlayer: Boolean,
    activeHasFrame: Boolean,
): Boolean = !prevActive || !activeHasPlayer || !activeHasFrame

internal fun evaluateClayVideoWatchdog(
    active: Boolean,
    prewarming: Boolean,
    hasFrame: Boolean,
    openedAtMs: Long,
    nowMs: Long,
    retryCount: Int,
    crossfading: Boolean,
    incomingHasFrame: Boolean,
    crossfadeWaitStartMs: Long,
): ClayWatchdogAction {
    if (!active) return ClayWatchdogAction.None
    if (!hasFrame && !prewarming && openedAtMs > 0L && nowMs - openedAtMs >= CLAY_FIRST_FRAME_TIMEOUT_MS) {
        return if (retryCount < CLAY_MAX_FRAME_RETRIES) ClayWatchdogAction.RetryOpen else ClayWatchdogAction.Fail
    }
    if (crossfading && !incomingHasFrame && crossfadeWaitStartMs > 0L && nowMs - crossfadeWaitStartMs >= CLAY_CROSSFADE_WAIT_TIMEOUT_MS) {
        return if (hasFrame) ClayWatchdogAction.CancelStalledCrossfade else ClayWatchdogAction.Fail
    }
    return ClayWatchdogAction.None
}
