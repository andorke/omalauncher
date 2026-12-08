package dev.omalauncher.system.devicecontrol

import android.graphics.Rect
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import dev.omalauncher.system.PhoneControlService
import java.security.MessageDigest

data class RawA11yNode(
    val packageName: String?,
    val className: String?,
    val text: String?,
    val desc: String?,
    val viewId: String?,
    val bounds: ScreenBounds,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean,
    val checked: Boolean?,
    val isPassword: Boolean,
    val visibleToUser: Boolean,
    val children: List<RawA11yNode> = emptyList(),
)

data class RawA11yWindow(
    val layer: Int,
    val root: RawA11yNode,
)

data class CapturedTree(
    val packageName: String,
    val nodes: Map<Int, UiNode>,
    val hasWebView: Boolean,
    val interactiveCount: Int,
    val largeContainerIds: Set<String>,
    val focusedInput: String?,
    val keyboardVisible: Boolean,
    val treeHash: String,
) {
    val blindTree: Boolean
        get() = hasWebView || nodes.size < BLIND_TREE_MIN_INTERACTIVE || interactiveCount < BLIND_TREE_MIN_INTERACTIVE

    companion object {
        const val BLIND_TREE_MIN_INTERACTIVE = 5
    }
}

object VdWindowTree {
    private const val PASSWORD_MASK = "•••"
    private const val MAX_NODES = 240
    private const val MAX_DEPTH = 32
    private const val MAX_TRAVERSAL_NODES = 2_000
    private const val MAX_TEXT_CHARS = 200

    fun captureVirtual(
        service: PhoneControlService,
        displayId: Int,
        screenWidth: Int,
        screenHeight: Int,
    ): CapturedTree {
        val layeredRoots = service.windowsWithLayersOnDisplay(displayId)
        val keyboardVisible = service.isKeyboardVisible(displayId)
        val focusedRaw = readFocused(service, displayId)
        return captureFromRoots(layeredRoots, screenWidth, screenHeight, keyboardVisible, focusedRaw)
    }

    fun captureMain(
        service: PhoneControlService,
        screenWidth: Int,
        screenHeight: Int,
    ): CapturedTree {
        val layeredRoots =
            service.windowsWithLayersOnDisplay(Display.DEFAULT_DISPLAY).ifEmpty {
                listOfNotNull(service.rootInActiveWindow?.let { 0 to it })
            }
        val keyboardVisible = service.isKeyboardVisible()
        val focusedRaw = readFocused(service, Display.DEFAULT_DISPLAY)
        return captureFromRoots(layeredRoots, screenWidth, screenHeight, keyboardVisible, focusedRaw)
    }

    private fun captureFromRoots(
        layeredRoots: List<Pair<Int, AccessibilityNodeInfo>>,
        screenWidth: Int,
        screenHeight: Int,
        keyboardVisible: Boolean,
        focusedRaw: RawA11yNode?,
    ): CapturedTree {
        val counter = IntArray(1)
        val windows =
            try {
                layeredRoots.map { (layer, root) ->
                    RawA11yWindow(layer = layer, root = readNodeTree(root, depth = 0, counter = counter))
                }
            } finally {
                layeredRoots.forEach { (_, root) -> safeRecycle(root) }
            }
        return build(
            windows = windows,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            keyboardVisible = keyboardVisible,
            focusedNode = focusedRaw,
        )
    }

    fun build(
        windows: List<RawA11yWindow>,
        screenWidth: Int,
        screenHeight: Int,
        keyboardVisible: Boolean,
        focusedNode: RawA11yNode?,
    ): CapturedTree {
        val sorted = windows.sortedByDescending { it.layer }
        val screenArea = if (screenWidth > 0 && screenHeight > 0) screenWidth.toLong() * screenHeight.toLong() else 0L
        val collected = LinkedHashMap<Int, UiNode>()
        val largeIds = LinkedHashSet<String>()
        var hasWebView = false
        var packageName = ""
        var nextIndex = 1

        for ((windowIdx, window) in sorted.withIndex()) {
            if (packageName.isEmpty()) {
                packageName = findPackageName(window.root)
            }
            var nodeInWindow = 0
            fun visit(
                node: RawA11yNode,
                depth: Int,
            ) {
                if (depth > MAX_DEPTH) return
                if (node.className?.contains("webview", ignoreCase = true) == true) {
                    hasWebView = true
                }
                if (!node.visibleToUser) return
                if (collected.size < MAX_NODES) {
                    val clipped = clipBounds(node.bounds, screenWidth, screenHeight)
                    val cleanText = sanitize(node.text)
                    val cleanDesc = sanitize(node.desc)
                    val interesting =
                        node.clickable ||
                            node.editable ||
                            node.scrollable ||
                            node.checkable ||
                            cleanText != null ||
                            cleanDesc != null
                    if (interesting && !clipped.isEmpty) {
                        val nodeId = "w${windowIdx}_n_${nodeInWindow++}"
                        val shownText = if (node.isPassword) PASSWORD_MASK else cleanText
                        val shownDesc =
                            if (node.isPassword) {
                                if (cleanDesc != null) PASSWORD_MASK else null
                            } else {
                                cleanDesc
                            }
                        val role = node.className?.substringAfterLast('.')?.trim().orEmpty().ifEmpty { "View" }
                        val uiNode =
                            UiNode(
                                id = nodeId,
                                role = role,
                                text = shownText,
                                desc = shownDesc,
                                viewId = node.viewId?.trim()?.takeIf { it.isNotEmpty() },
                                bounds = clipped,
                                clickable = node.clickable,
                                editable = node.editable,
                                scrollable = node.scrollable,
                                isPassword = node.isPassword,
                                checked = if (node.checkable) node.checked else null,
                            )
                        collected[nextIndex++] = uiNode
                        if (isLargeContainer(clipped, screenArea)) {
                            largeIds += nodeId
                        }
                    }
                }
                for (child in node.children) {
                    visit(child, depth + 1)
                }
            }
            visit(window.root, depth = 0)
        }

        val interactiveCount = collected.values.count { it.clickable || it.editable || it.scrollable }
        val formattedFocus = formatFocusedInput(focusedNode)
        val hash = computeTreeHash(packageName, keyboardVisible, formattedFocus, collected)
        return CapturedTree(
            packageName = packageName,
            nodes = collected,
            hasWebView = hasWebView,
            interactiveCount = interactiveCount,
            largeContainerIds = largeIds,
            focusedInput = formattedFocus,
            keyboardVisible = keyboardVisible,
            treeHash = hash,
        )
    }

    fun isLargeContainer(
        bounds: ScreenBounds,
        screenArea: Long,
    ): Boolean = ScreenScale.isLargeContainer(bounds, screenArea)

    fun formatFocusedInput(focusedNode: RawA11yNode?): String? {
        if (focusedNode == null) return null
        if (focusedNode.isPassword) return PASSWORD_MASK
        return sanitize(focusedNode.text) ?: sanitize(focusedNode.desc) ?: ""
    }

    private fun readFocused(
        service: PhoneControlService,
        displayId: Int,
    ): RawA11yNode? {
        val node = service.focusedInput(displayId) ?: return null
        return try {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            RawA11yNode(
                packageName = node.packageName?.toString(),
                className = node.className?.toString(),
                text = node.text?.toString(),
                desc = node.contentDescription?.toString(),
                viewId = node.viewIdResourceName,
                bounds = ScreenBounds(rect.left, rect.top, rect.width(), rect.height()),
                clickable = node.isClickable,
                editable = node.isEditable,
                scrollable = node.isScrollable,
                checkable = node.isCheckable,
                checked = readChecked(node),
                isPassword = node.isPassword,
                visibleToUser = node.isVisibleToUser,
            )
        } finally {
            safeRecycle(node)
        }
    }

    private fun readNodeTree(
        node: AccessibilityNodeInfo,
        depth: Int,
        counter: IntArray,
    ): RawA11yNode {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val children = ArrayList<RawA11yNode>()
        if (depth < MAX_DEPTH && counter[0] < MAX_TRAVERSAL_NODES) {
            val count = node.childCount
            for (i in 0 until count) {
                if (counter[0] >= MAX_TRAVERSAL_NODES) break
                val child = node.getChild(i) ?: continue
                try {
                    counter[0]++
                    children += readNodeTree(child, depth + 1, counter)
                } finally {
                    safeRecycle(child)
                }
            }
        }
        return RawA11yNode(
            packageName = node.packageName?.toString(),
            className = node.className?.toString(),
            text = node.text?.toString(),
            desc = node.contentDescription?.toString(),
            viewId = node.viewIdResourceName,
            bounds = ScreenBounds(rect.left, rect.top, rect.width(), rect.height()),
            clickable = node.isClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            checkable = node.isCheckable,
            checked = readChecked(node),
            isPassword = node.isPassword,
            visibleToUser = node.isVisibleToUser,
            children = children,
        )
    }

    private fun findPackageName(node: RawA11yNode): String {
        val direct = node.packageName?.trim().orEmpty()
        if (direct.isNotEmpty()) return direct
        for (child in node.children) {
            val nested = findPackageName(child)
            if (nested.isNotEmpty()) return nested
        }
        return ""
    }

    private fun clipBounds(
        bounds: ScreenBounds,
        screenWidth: Int,
        screenHeight: Int,
    ): ScreenBounds {
        if (bounds.isEmpty) return ScreenBounds(0, 0, 0, 0)
        if (screenWidth <= 0 || screenHeight <= 0) return bounds
        val left = bounds.x.coerceIn(0, screenWidth)
        val top = bounds.y.coerceIn(0, screenHeight)
        val right = (bounds.x + bounds.w).coerceIn(0, screenWidth)
        val bottom = (bounds.y + bounds.h).coerceIn(0, screenHeight)
        return ScreenBounds(left, top, (right - left).coerceAtLeast(0), (bottom - top).coerceAtLeast(0))
    }

    private fun sanitize(raw: String?): String? =
        raw
            ?.replace('\n', ' ')
            ?.replace('\r', ' ')
            ?.replace('\t', ' ')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(MAX_TEXT_CHARS)

    private fun computeTreeHash(
        packageName: String,
        keyboardVisible: Boolean,
        focusedInput: String?,
        nodes: Map<Int, UiNode>,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val sb = StringBuilder()
        sb.append(packageName).append('|').append(keyboardVisible).append('|').append(focusedInput.orEmpty()).append('\n')
        for ((index, node) in nodes) {
            sb
                .append(index)
                .append(':')
                .append(node.role)
                .append('|')
                .append(node.text.orEmpty())
                .append('|')
                .append(node.desc.orEmpty())
                .append('|')
                .append(node.viewId.orEmpty())
                .append('|')
                .append(node.bounds.x)
                .append(',')
                .append(node.bounds.y)
                .append(',')
                .append(node.bounds.w)
                .append(',')
                .append(node.bounds.h)
                .append('|')
                .append(node.clickable)
                .append(',')
                .append(node.editable)
                .append(',')
                .append(node.scrollable)
                .append(',')
                .append(node.checked)
                .append('\n')
        }
        return digest.digest(sb.toString().toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    @Suppress("DEPRECATION")
    private fun readChecked(node: AccessibilityNodeInfo): Boolean? = if (node.isCheckable) node.isChecked else null

    @Suppress("DEPRECATION")
    private fun safeRecycle(node: AccessibilityNodeInfo?) {
        runCatching { node?.recycle() }
    }
}
