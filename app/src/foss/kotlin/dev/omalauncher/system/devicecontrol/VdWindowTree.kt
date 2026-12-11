package dev.omalauncher.system.devicecontrol

import android.graphics.Rect
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.omalauncher.system.PhoneControlService
import java.security.MessageDigest

object WindowFilter {
    fun shouldIncludeWindow(
        type: Int,
        isActive: Boolean,
        isFocused: Boolean,
    ): Boolean =
        when (type) {
            AccessibilityWindowInfo.TYPE_APPLICATION -> true
            AccessibilityWindowInfo.TYPE_SYSTEM -> isActive || isFocused
            else -> false
        }
}

internal data class WindowSnapshot(
    val layer: Int,
    val type: Int,
    val isActive: Boolean,
    val isFocused: Boolean,
    val root: AccessibilityNodeInfo,
)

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
    val type: Int = AccessibilityWindowInfo.TYPE_APPLICATION,
    val isActive: Boolean = false,
    val isFocused: Boolean = false,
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
    val authPromptVisible: Boolean = false,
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
        val keyboardVisible = service.isKeyboardVisible(displayId)
        val focusedRaw = readFocused(service, displayId)
        val snapshots = service.windowSnapshotsOnDisplay(displayId)
        return captureFromSnapshots(snapshots, screenWidth, screenHeight, keyboardVisible, focusedRaw)
    }

    fun captureMain(
        service: PhoneControlService,
        screenWidth: Int,
        screenHeight: Int,
    ): CapturedTree {
        val keyboardVisible = service.isKeyboardVisible()
        val focusedRaw = readFocused(service, Display.DEFAULT_DISPLAY)
        val snapshots =
            service.windowSnapshotsOnDisplay(Display.DEFAULT_DISPLAY).ifEmpty {
                listOfNotNull(
                    service.rootInActiveWindow?.let { root ->
                        WindowSnapshot(
                            layer = 0,
                            type = AccessibilityWindowInfo.TYPE_APPLICATION,
                            isActive = true,
                            isFocused = true,
                            root = root,
                        )
                    },
                )
            }
        return captureFromSnapshots(snapshots, screenWidth, screenHeight, keyboardVisible, focusedRaw)
    }

    private fun captureFromSnapshots(
        snapshots: List<WindowSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
        keyboardVisible: Boolean,
        focusedRaw: RawA11yNode?,
    ): CapturedTree {
        val counter = IntArray(1)
        val windows =
            try {
                snapshots.map { snapshot ->
                    RawA11yWindow(
                        layer = snapshot.layer,
                        root = readNodeTree(snapshot.root, depth = 0, counter = counter),
                        type = snapshot.type,
                        isActive = snapshot.isActive,
                        isFocused = snapshot.isFocused,
                    )
                }
            } finally {
                snapshots.forEach { safeRecycle(it.root) }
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
        val sorted =
            windows
                .filter { WindowFilter.shouldIncludeWindow(it.type, it.isActive, it.isFocused) }
                .sortedByDescending { it.layer }
        val screenArea = if (screenWidth > 0 && screenHeight > 0) screenWidth.toLong() * screenHeight.toLong() else 0L
        val collected = LinkedHashMap<Int, UiNode>()
        val largeIds = LinkedHashSet<String>()
        var hasWebView = false
        var nextIndex = 1

        val packageName = resolvePackageName(sorted)

        for ((windowIdx, window) in sorted.withIndex()) {
            var nodeInWindow = 0
            fun visit(
                node: RawA11yNode,
                depth: Int,
            ) {
                if (depth > MAX_DEPTH) return
                if (!node.visibleToUser) return
                if (node.className?.contains("webview", ignoreCase = true) == true) {
                    hasWebView = true
                }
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
            authPromptVisible = isAuthOrBiometricPrompt(sorted),
        )
    }

    fun isAuthOrBiometricPrompt(windows: List<RawA11yWindow>): Boolean {
        for (window in windows) {
            if (nodeIndicatesAuthPrompt(window.root, depth = 0)) return true
        }
        return false
    }

    private fun nodeIndicatesAuthPrompt(
        node: RawA11yNode,
        depth: Int,
    ): Boolean {
        if (depth > 8 || !node.visibleToUser) return false
        val pkg = node.packageName?.lowercase().orEmpty()
        val cls = node.className?.lowercase().orEmpty()
        val viewId = node.viewId?.lowercase().orEmpty()
        if (AUTH_VIEW_ID_MARKERS.any { it in viewId }) return true
        if (pkg == "com.android.systemui" &&
            (AUTH_SYSTEMUI_MARKERS.any { it in viewId || it in cls })
        ) {
            return true
        }
        if ((pkg == "com.android.settings" || pkg == "com.android.vpndialogs") &&
            AUTH_SETTINGS_MARKERS.any { it in viewId || it in cls }
        ) {
            return true
        }
        for (child in node.children) {
            if (nodeIndicatesAuthPrompt(child, depth + 1)) return true
        }
        return false
    }

    private val AUTH_VIEW_ID_MARKERS =
        listOf(
            "biometric_prompt",
            "biometric_icon",
            "auth_credential",
            "confirm_device_credential",
            "keyguard_bouncer",
            "lockPattern",
        )

    private val AUTH_SYSTEMUI_MARKERS =
        listOf(
            "biometric",
            "authcontainer",
            "auth_container",
            "authcredential",
            "auth_credential",
            "bouncer",
            "credential",
        )

    private val AUTH_SETTINGS_MARKERS =
        listOf(
            "confirmlock",
            "confirmdevicecredential",
            "confirm_device_credential",
            "password_entry",
        )

    fun isLargeContainer(
        bounds: ScreenBounds,
        screenArea: Long,
    ): Boolean = ScreenScale.isLargeContainer(bounds, screenArea)

    fun formatFocusedInput(focusedNode: RawA11yNode?): String? {
        if (focusedNode == null || !focusedNode.editable) return null
        if (focusedNode.isPassword) return PASSWORD_MASK
        return sanitize(focusedNode.text) ?: sanitize(focusedNode.desc) ?: ""
    }

    private fun resolvePackageName(sorted: List<RawA11yWindow>): String {
        for (window in sorted) {
            if (window.isActive || window.isFocused) {
                val pkg = findPackageName(window.root)
                if (pkg.isNotEmpty()) return pkg
            }
        }
        for (window in sorted) {
            if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                val pkg = findPackageName(window.root)
                if (pkg.isNotEmpty()) return pkg
            }
        }
        for (window in sorted) {
            val pkg = findPackageName(window.root)
            if (pkg.isNotEmpty()) return pkg
        }
        return ""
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
