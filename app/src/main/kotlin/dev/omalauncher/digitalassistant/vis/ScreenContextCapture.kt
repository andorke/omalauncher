package dev.omalauncher.digitalassistant.vis

import android.graphics.Bitmap
import android.os.SystemClock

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

enum class CloseDialogsAction {
    Ignore,
    CollapseInputOnly,
    HideSession,
}

object VisSessionLifecyclePolicy {
    const val SELF_CLOSE_GUARD_MS = 350L
    const val EXTRA_RECAPTURE_CONTEXT = "dev.omalauncher.extra.RECAPTURE_CONTEXT"

    fun decideCloseDialogs(
        windowShown: Boolean,
        closing: Boolean,
        nowUptimeMs: Long,
        shownAtUptimeMs: Long,
        alwaysOn: Boolean,
    ): CloseDialogsAction {
        if (!windowShown || closing) return CloseDialogsAction.Ignore
        if (nowUptimeMs - shownAtUptimeMs < SELF_CLOSE_GUARD_MS) return CloseDialogsAction.Ignore
        return if (alwaysOn) CloseDialogsAction.CollapseInputOnly else CloseDialogsAction.HideSession
    }
}
