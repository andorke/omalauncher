package dev.omalauncher.system

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

class PhoneControlService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        current.set(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        current.compareAndSet(this, null)
        super.onDestroy()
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
    ): Boolean =
        withContext(Dispatchers.Main) {
            val path = Path().apply {
                moveTo(x1, y1)
                if (x1 != x2 || y1 != y2) lineTo(x2, y2)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val result = CompletableDeferred<Boolean>()
            val accepted =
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
            if (!accepted) return@withContext false
            withTimeoutOrNull(durationMs + 2_000L) { result.await() } == true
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

    companion object {
        internal val current = AtomicReference<PhoneControlService?>(null)
    }
}
