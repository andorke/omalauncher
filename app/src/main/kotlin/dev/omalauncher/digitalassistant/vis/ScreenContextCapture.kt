package dev.omalauncher.digitalassistant.vis

import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

data class CapturedScreenContext(
    val packageName: String? = null,
    val title: String? = null,
    val webUri: String? = null,
    val textSnippet: String? = null,
    val screenshot: Bitmap? = null,
    val capturedAtUptimeMs: Long = 0L,
) {
    fun hasData(): Boolean =
        !packageName.isNullOrBlank() ||
            !title.isNullOrBlank() ||
            !webUri.isNullOrBlank() ||
            !textSnippet.isNullOrBlank() ||
            screenshot != null

    fun formatPromptNote(): String? {
        val parts = ArrayList<String>(4)
        packageName?.takeIf { it.isNotBlank() }?.let { parts.add("app=$it") }
        title?.takeIf { it.isNotBlank() }?.let { parts.add("title=$it") }
        webUri?.takeIf { it.isNotBlank() }?.let { parts.add("url=$it") }
        textSnippet?.takeIf { it.isNotBlank() }?.let {
            val trimmed = if (it.length > MAX_SNIPPET_CHARS) it.take(MAX_SNIPPET_CHARS) else it
            parts.add("screen:\n$trimmed")
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    companion object {
        const val MAX_SNIPPET_CHARS = 1200
    }
}

internal class ScreenRequest(expectAssist: Boolean, expectScreenshot: Boolean) {
    private val ready = CompletableDeferred<Unit>()
    private var waitingForAssist = expectAssist
    private var waitingForImage = expectScreenshot
    private var frame = CapturedScreenContext()
    private var cancelled = false

    fun assist(note: String?) {
        if (!waitingForAssist || ready.isCompleted) return
        frame = frame.copy(textSnippet = note)
        waitingForAssist = false
        if (!waitingForImage) ready.complete(Unit)
    }

    fun image(bitmap: Bitmap?) {
        if (!waitingForImage || ready.isCompleted) return
        frame = frame.copy(screenshot = bitmap?.takeUnless { it.isRecycled })
        waitingForImage = false
        if (!waitingForAssist) ready.complete(Unit)
    }

    fun discard() {
        cancelled = true
        frame = CapturedScreenContext()
        ready.complete(Unit)
    }

    suspend fun receive(timeoutMs: Long = 1600L): CapturedScreenContext? {
        withTimeoutOrNull(timeoutMs) { ready.await() }
        ready.complete(Unit)
        if (cancelled || waitingForAssist) return null
        return frame.takeIf { it.hasData() }
    }
}

class ScreenContextCapture(
    private val clockMs: () -> Long = { SystemClock.uptimeMillis() },
) {
    @Volatile
    var current: CapturedScreenContext? = null
        private set

    @Volatile
    private var pendingLaunchId: Long = 0L

    @Volatile
    private var surfaceShownForLaunchId: Long = 0L

    fun beginActivation(launchId: Long) {
        pendingLaunchId = launchId
        current = null
    }

    fun onSurfaceShown(launchId: Long) {
        surfaceShownForLaunchId = launchId
    }

    fun onAssistData(
        packageName: String?,
        title: String?,
        webUri: String?,
        textSnippet: String?,
    ) {
        val prev = current
        current = CapturedScreenContext(
            packageName = packageName ?: prev?.packageName,
            title = title ?: prev?.title,
            webUri = webUri ?: prev?.webUri,
            textSnippet = textSnippet ?: prev?.textSnippet,
            screenshot = prev?.screenshot,
            capturedAtUptimeMs = clockMs(),
        )
    }

    fun onScreenshot(bitmap: Bitmap?) {
        if (bitmap == null) return
        val prev = current
        current = (prev ?: CapturedScreenContext()).copy(
            screenshot = bitmap,
            capturedAtUptimeMs = clockMs(),
        )
    }

    fun checkWatchdog(launchId: Long): Boolean {
        if (pendingLaunchId != launchId) return false
        if (surfaceShownForLaunchId == launchId) return false
        clear()
        return true
    }

    fun clear() {
        current = null
    }

    companion object {
        const val CAPTURE_WAIT_MS = 700L
        const val LAUNCH_DEADLINE_MS = 1500L
    }
}

object VisSessionLifecyclePolicy {
    const val SELF_CLOSE_GUARD_MS = 350L
    const val EXTRA_RECAPTURE_CONTEXT = "dev.omalauncher.extra.RECAPTURE_CONTEXT"

    fun startsRuntime(launcherScreens: Boolean, recapture: Boolean, fresh: Boolean, preserve: Boolean) =
        !launcherScreens && !recapture && (fresh || !preserve)

    fun shouldHandleInvisible(focused: Boolean, hasActiveScreens: Boolean): Boolean =
        focused || !hasActiveScreens

    fun shouldHandleCloseDialogs(
        windowShown: Boolean,
        closing: Boolean,
        nowUptimeMs: Long,
        shownAtUptimeMs: Long,
    ): Boolean = windowShown && !closing && nowUptimeMs - shownAtUptimeMs >= SELF_CLOSE_GUARD_MS
}
