package dev.omalauncher.ui.home

internal const val CLAY_FIRST_FRAME_TIMEOUT_MS = 900L
internal const val CLAY_CROSSFADE_WAIT_TIMEOUT_MS = 1_200L
internal const val CLAY_MAX_FRAME_RETRIES = 1
internal const val CLAY_MAX_VISIBILITY_RECOVERIES = 2
internal const val KEYGUARD_POLL_INTERVAL_MS = 200L
internal const val KEYGUARD_POLL_MAX_ATTEMPTS = 20
internal const val CLAY_LOOP_CROSSFADE_MS = 100L
internal const val CLAY_LOOP_HANDOFF_LEAD_MS = 110L
internal const val CLAY_LOOP_PREWARM_LEAD_MS = 450L
internal const val CLAY_LOOP_SEEK_FALLBACK_LEAD_MS = 55L
internal const val CLAY_ONESHOT_PREWARM_LEAD_MS = 520L
internal const val CLAY_ONESHOT_CROSSFADE_LEAD_MS = 300L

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

internal fun smoothstepCrossfade(
    elapsedMs: Long,
    durationMs: Long,
): Float {
    if (durationMs <= 0L) return 1f
    val t = (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun clayTransitionCrossfadeMs(
    from: GooseClayClipId?,
    to: GooseClayClipId,
): Long =
    when {
        from == to -> CLAY_LOOP_CROSSFADE_MS
        from == GooseClayClipId.R07_SLEEP || to == GooseClayClipId.R07_SLEEP -> 360L
        from == GooseClayClipId.S00_IDLE || to == GooseClayClipId.S00_IDLE -> 320L
        to == GooseClayClipId.R05_DONE || to == GooseClayClipId.R06_ERROR -> 220L
        else -> 260L
    }

internal fun shouldDeferTargetChangeDuringCrossfade(
    crossfading: Boolean,
    crossfadeStarted: Boolean,
    incomingClip: GooseClayClipId?,
    nextTarget: GooseClayClipId,
): Boolean = crossfading && crossfadeStarted && incomingClip != null && incomingClip != nextTarget

internal fun shouldReuseStandbyLoopSlot(
    exitingClip: GooseClayClipId?,
    promotedClip: GooseClayClipId?,
    desiredTarget: GooseClayClipId,
    isLoopCrossfade: Boolean,
): Boolean =
    isLoopCrossfade &&
        exitingClip != null &&
        exitingClip == promotedClip &&
        promotedClip == desiredTarget &&
        GooseClayCatalog.spec(promotedClip).pingPong
