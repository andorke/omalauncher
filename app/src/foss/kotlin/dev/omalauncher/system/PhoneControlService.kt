package dev.omalauncher.system

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.omalauncher.system.devicecontrol.MultiSessionLock
import dev.omalauncher.system.devicecontrol.SessionLock
import dev.omalauncher.system.devicecontrol.SwipeGeometry
import dev.omalauncher.system.devicecontrol.WindowFilter
import dev.omalauncher.system.devicecontrol.WindowSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicReference

class PhoneControlService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        current.set(this)
        connectedService.value = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (current.compareAndSet(this, null)) connectedService.value = null
        super.onDestroy()
    }

    fun acquireSessionLock(owner: String): Boolean = sessionLock.acquire(owner)

    fun releaseSessionLock(owner: String) {
        sessionLock.release(owner)
    }

    fun hasActiveSessionLock(): Boolean = sessionLock.isLocked()

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun captureScreenshot(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val result = CompletableDeferred<Bitmap?>()
        val callback =
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val copy =
                        runCatching {
                            val buffer = screenshot.hardwareBuffer
                            try {
                                val hw = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                try {
                                    hw?.copy(Bitmap.Config.ARGB_8888, true)
                                } finally {
                                    hw?.recycle()
                                }
                            } finally {
                                buffer.close()
                            }
                        }.getOrNull()
                    if (!result.complete(copy)) {
                        copy?.recycle()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    result.complete(null)
                }
            }
        val started =
            runCatching {
                takeScreenshot(Display.DEFAULT_DISPLAY, Dispatchers.IO.asExecutor(), callback)
                true
            }.getOrDefault(false)
        if (!started) return null
        return try {
            val bitmap = withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) { result.await() }
            if (bitmap == null) {
                result.cancel()
                if (!result.isCancelled && result.isCompleted) {
                    runCatching { result.getCompleted()?.recycle() }
                }
            }
            bitmap
        } catch (t: Throwable) {
            result.cancel()
            if (!result.isCancelled && result.isCompleted) {
                runCatching { result.getCompleted()?.recycle() }
            }
            throw t
        }
    }

    fun setSoftKeyboardHidden(hidden: Boolean) {
        runCatching {
            softKeyboardController.showMode = if (hidden) SHOW_MODE_HIDDEN else SHOW_MODE_AUTO
        }
    }

    fun isKeyboardVisible(): Boolean = isKeyboardVisible(Display.DEFAULT_DISPLAY)

    fun isKeyboardVisible(displayId: Int): Boolean =
        runCatching {
            displayWindows(displayId).any { window ->
                if (window.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) return@any false
                val rect = Rect()
                window.getBoundsInScreen(rect)
                !rect.isEmpty
            }
        }.getOrDefault(false)

    fun focusedInput(): AccessibilityNodeInfo? = focusedInput(Display.DEFAULT_DISPLAY)

    fun focusedInput(displayId: Int): AccessibilityNodeInfo? =
        runCatching {
            if (displayId == Display.DEFAULT_DISPLAY) {
                val direct = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (direct != null) {
                    if (direct.isEditable) return@runCatching direct
                    safeRecycle(direct)
                }
                val root = rootInActiveWindow ?: return@runCatching null
                var keepRoot = false
                try {
                    val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    if (focused != null) {
                        if (focused.isEditable) {
                            if (focused === root) keepRoot = true
                            return@runCatching focused
                        }
                        if (focused !== root) safeRecycle(focused)
                    }
                    null
                } finally {
                    if (!keepRoot) safeRecycle(root)
                }
            } else {
                val roots = windowsOnDisplay(displayId)
                var found: AccessibilityNodeInfo? = null
                try {
                    for (root in roots) {
                        val candidate = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                        if (candidate != null) {
                            if (candidate.isEditable) {
                                found = candidate
                                break
                            }
                            if (candidate !== root) safeRecycle(candidate)
                        }
                    }
                    found
                } finally {
                    for (root in roots) {
                        if (root !== found) safeRecycle(root)
                    }
                }
            }
        }.getOrNull()

    fun windowsOnDisplay(displayId: Int): List<AccessibilityNodeInfo> =
        windowSnapshotsOnDisplay(displayId).map { it.root }

    internal fun windowSnapshotsOnDisplay(displayId: Int): List<WindowSnapshot> =
        runCatching {
            displayWindows(displayId)
                .asSequence()
                .filter { WindowFilter.shouldIncludeWindow(it.type, it.isActive, it.isFocused) }
                .mapNotNull { window ->
                    window.root?.let { root ->
                        WindowSnapshot(
                            layer = window.layer,
                            type = window.type,
                            isActive = window.isActive,
                            isFocused = window.isFocused,
                            root = root,
                        )
                    }
                }
                .toList()
        }.getOrDefault(emptyList())

    private fun displayWindows(displayId: Int): List<AccessibilityWindowInfo> {
        val raw =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowsOnAllDisplays.get(displayId)
                    ?: if (displayId == Display.DEFAULT_DISPLAY) windows else emptyList()
            } else if (displayId == Display.DEFAULT_DISPLAY) {
                windows
            } else {
                emptyList()
            }
        return raw.sortedByDescending { it.layer }
    }

    fun captureTree(): Pair<String, Pair<List<UiNodeSnapshot>, Boolean>> {
        val root = rootInActiveWindow ?: return "" to (emptyList<UiNodeSnapshot>() to false)
        val pkg = root.packageName?.toString().orEmpty()
        val nodes = ArrayList<UiNodeSnapshot>()
        val limit = PhoneControlContract.MAX_NODES + 1
        collectNodes(root, nodes, limit, depth = 0)
        return pkg to PhoneControlContract.capNodes(nodes)
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<UiNodeSnapshot>,
        limit: Int,
        depth: Int,
    ) {
        if (out.size >= limit || depth > 24) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val text = node.text?.toString().orEmpty()
        val desc = node.contentDescription?.toString().orEmpty()
        val id = node.viewIdResourceName.orEmpty().substringAfterLast('/')
        val cls = node.className?.toString().orEmpty().substringAfterLast('.')
        val interesting = text.isNotEmpty() || desc.isNotEmpty() || id.isNotEmpty() || node.isClickable || node.isEditable || node.isScrollable
        if (interesting && !rect.isEmpty) {
            out +=
                UiNodeSnapshot(
                    text = text.take(200),
                    desc = desc.take(200),
                    id = id,
                    cls = cls,
                    bounds = listOf(rect.left, rect.top, rect.right, rect.bottom),
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                )
        }
        for (i in 0 until node.childCount) {
            if (out.size >= limit) break
            val child = node.getChild(i) ?: continue
            collectNodes(child, out, limit, depth + 1)
        }
    }

    suspend fun performTap(
        x: Float,
        y: Float,
    ): Boolean = performSwipe(x, y, x, y, 50L)

    suspend fun performSwipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long,
    ): Boolean {
        val sx = x1.coerceAtLeast(0f)
        val sy = y1.coerceAtLeast(0f)
        val ex = x2.coerceAtLeast(0f)
        val ey = y2.coerceAtLeast(0f)
        val path =
            Path().apply {
                moveTo(sx, sy)
                if (sx != ex || sy != ey) lineTo(ex, ey)
            }
        return dispatchPath(path, durationMs)
    }

    suspend fun performCurvedSwipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long,
    ): Boolean {
        val sx = x1.coerceAtLeast(0f)
        val sy = y1.coerceAtLeast(0f)
        val ex = x2.coerceAtLeast(0f)
        val ey = y2.coerceAtLeast(0f)
        val path =
            Path().apply {
                moveTo(sx, sy)
                if (sx != ex || sy != ey) {
                    val (cx, cy) = SwipeGeometry.curvedControlPoint(sx, sy, ex, ey)
                    quadTo(cx, cy, ex, ey)
                }
            }
        return dispatchPath(path, durationMs)
    }

    private suspend fun dispatchPath(
        path: Path,
        durationMs: Long,
    ): Boolean =
        withContext(Dispatchers.Main) {
            val safeDuration = durationMs.coerceAtLeast(1L)
            val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val result = CompletableDeferred<Boolean>()
            val accepted =
                runCatching {
                    dispatchGesture(
                        gesture,
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                result.complete(true)
                            }

                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                result.complete(false)
                            }
                        },
                        null,
                    )
                }.getOrDefault(false)
            if (!accepted) return@withContext false
            withTimeoutOrNull(safeDuration + 2_000L) { result.await() } == true
        }

    suspend fun performClickByQuery(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findMatching(root, query.lowercase(), depth = 0) ?: return false
        var clickable: AccessibilityNodeInfo? = target
        while (clickable != null && !clickable.isClickable) clickable = clickable.parent
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val rect = Rect()
        target.getBoundsInScreen(rect)
        return !rect.isEmpty && performTap(rect.exactCenterX(), rect.exactCenterY())
    }

    fun performSetText(value: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
        val target = focused ?: findEditable(root, depth = 0) ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun performKey(name: String): Boolean {
        val action =
            when (name) {
                "back" -> GLOBAL_ACTION_BACK
                "home" -> GLOBAL_ACTION_HOME
                "recents" -> GLOBAL_ACTION_RECENTS
                "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
                "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
                else -> return false
            }
        return performGlobalAction(action)
    }

    suspend fun performWait(
        query: String,
        timeoutMs: Long,
    ): Boolean {
        val needle = query.lowercase()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() <= deadline) {
            val root = rootInActiveWindow
            if (root != null && findMatching(root, needle, depth = 0) != null) return true
            delay(250L)
        }
        return false
    }

    private fun findMatching(
        node: AccessibilityNodeInfo,
        needle: String,
        depth: Int,
    ): AccessibilityNodeInfo? {
        if (depth > 24) return null
        val text = node.text?.toString().orEmpty().lowercase()
        val desc = node.contentDescription?.toString().orEmpty().lowercase()
        val id = node.viewIdResourceName.orEmpty().lowercase()
        if (needle in text || needle in desc || needle in id) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findMatching(child, needle, depth + 1)?.let { return it }
        }
        return null
    }

    private fun findEditable(
        node: AccessibilityNodeInfo,
        depth: Int,
    ): AccessibilityNodeInfo? {
        if (depth > 24) return null
        if (node.isEditable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findEditable(child, depth + 1)?.let { return it }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun safeRecycle(node: AccessibilityNodeInfo?) {
        runCatching { node?.recycle() }
    }

    companion object {
        internal val current = AtomicReference<PhoneControlService?>(null)
        private val connectedService = MutableStateFlow<PhoneControlService?>(null)
        internal val connected = connectedService.asStateFlow()
        val sessionLock = SessionLock()
        val virtualSessionLock = MultiSessionLock(MultiSessionLock.DEFAULT_MAX_CONCURRENT)
        private const val SCREENSHOT_TIMEOUT_MS = 5_000L

        fun acquireSessionLock(owner: String): Boolean = sessionLock.acquire(owner)

        fun releaseSessionLock(owner: String) {
            sessionLock.release(owner)
        }

        fun acquireVirtualSessionLock(owner: String): Boolean = virtualSessionLock.acquire(owner)

        fun releaseVirtualSessionLock(owner: String) {
            virtualSessionLock.release(owner)
        }

        fun hasActiveSessionLock(): Boolean = sessionLock.isLocked() || virtualSessionLock.isLocked()
    }
}
