package dev.omalauncher.system.devicecontrol

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.net.toUri
import dev.omalauncher.system.PhoneControlService
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayController
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayLauncher
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFramePump
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFramePumpPool
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

object SwipeGeometry {
    const val CURVED_SWIPE_ARC_FACTOR = 0.06f
    const val CURVED_SWIPE_DURATION_MS = 260L
    const val VD_SWIPE_DURATION_MS = 260L
    private const val HORIZONTAL_EDGE_MARGIN = 0.12f
    private const val VERTICAL_EDGE_MARGIN = 0.10f

    fun curvedControlPoint(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        arcFactor: Float = CURVED_SWIPE_ARC_FACTOR,
    ): Pair<Float, Float> {
        val mx = (x1 + x2) * 0.5f
        val my = (y1 + y2) * 0.5f
        val dx = x2 - x1
        val dy = y2 - y1
        val cx = (mx - dy * arcFactor).coerceAtLeast(0f)
        val cy = (my + dx * arcFactor).coerceAtLeast(0f)
        return cx to cy
    }

    fun directional(
        direction: String,
        strength: String?,
        screenWidth: Int,
        screenHeight: Int,
    ): IntArray? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        val span =
            when (strength?.trim()?.lowercase()) {
                "short", "small", "light" -> 0.25f
                "long", "large", "strong", "full" -> 0.70f
                else -> 0.50f
            }
        val cx = screenWidth / 2
        val cy = screenHeight / 2
        val halfH = (screenHeight * span * 0.5f).roundToInt()
        val halfW = (screenWidth * span * 0.5f).roundToInt()
        val minY = (screenHeight * VERTICAL_EDGE_MARGIN).roundToInt().coerceAtLeast(1)
        val maxY = (screenHeight * (1f - VERTICAL_EDGE_MARGIN)).roundToInt().coerceAtLeast(minY)
        val minX = (screenWidth * HORIZONTAL_EDGE_MARGIN).roundToInt().coerceAtLeast(1)
        val maxX = (screenWidth * (1f - HORIZONTAL_EDGE_MARGIN)).roundToInt().coerceAtLeast(minX)

        return when (direction.trim().lowercase()) {
            "down" ->
                intArrayOf(
                    cx,
                    (cy + halfH).coerceIn(minY, maxY),
                    cx,
                    (cy - halfH).coerceIn(minY, maxY),
                )
            "up" ->
                intArrayOf(
                    cx,
                    (cy - halfH).coerceIn(minY, maxY),
                    cx,
                    (cy + halfH).coerceIn(minY, maxY),
                )
            "left" ->
                intArrayOf(
                    (cx + halfW).coerceIn(minX, maxX),
                    cy,
                    (cx - halfW).coerceIn(minX, maxX),
                    cy,
                )
            "right" ->
                intArrayOf(
                    (cx - halfW).coerceIn(minX, maxX),
                    cy,
                    (cx + halfW).coerceIn(minX, maxX),
                    cy,
                )
            else -> null
        }
    }

    fun scrollActionFor(
        direction: String?,
        points: IntArray?,
    ): Int {
        when (direction?.trim()?.lowercase()) {
            "down", "left" -> return AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            "up", "right" -> return AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        if (points != null && points.size == 4) {
            val dx = points[2] - points[0]
            val dy = points[3] - points[1]
            return if (abs(dy) >= abs(dx)) {
                if (dy < 0) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            } else {
                if (dx < 0) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
        }
        return AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
    }
}

data class ActResult(
    val ok: Boolean,
    val summary: String,
    val tappedAt: Pair<Int, Int>? = null,
    val swipePoints: IntArray? = null,
    val paymentClicked: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ActResult) return false
        return ok == other.ok &&
            summary == other.summary &&
            tappedAt == other.tappedAt &&
            swipePoints.contentEquals(other.swipePoints) &&
            paymentClicked == other.paymentClicked
    }

    override fun hashCode(): Int {
        var result = ok.hashCode()
        result = 31 * result + summary.hashCode()
        result = 31 * result + (tappedAt?.hashCode() ?: 0)
        result = 31 * result + (swipePoints?.contentHashCode() ?: 0)
        result = 31 * result + paymentClicked.hashCode()
        return result
    }
}

data class FocusedTextState(
    val rawText: String?,
    val isPassword: Boolean,
    val length: Int,
)

internal interface ActuatorPlatform {
    fun forDisplay(displayId: Int?): ActuatorPlatform = this

    suspend fun pasteVirtualText(text: String): Boolean? = null

    suspend fun typeVirtualText(text: String): Boolean? = null

    fun captureLiveTree(
        mode: DisplayMode,
        screenWidth: Int,
        screenHeight: Int,
    ): CapturedTree

    suspend fun tapPoint(
        mode: DisplayMode,
        x: Int,
        y: Int,
    ): Boolean

    fun performActionClick(
        mode: DisplayMode,
        node: UiNode,
    ): Boolean

    fun focusEditableNode(
        mode: DisplayMode,
        target: UiNode?,
    ): Boolean

    fun performSetText(
        mode: DisplayMode,
        target: UiNode?,
        text: String,
    ): Boolean

    suspend fun setVirtualClipboard(text: String): Boolean

    fun performActionPaste(
        mode: DisplayMode,
        target: UiNode?,
    ): Boolean

    fun readFocusedText(
        mode: DisplayMode,
        target: UiNode?,
    ): FocusedTextState?

    fun performImeEnter(
        mode: DisplayMode,
        target: UiNode?,
    ): Boolean

    suspend fun sendKey(
        mode: DisplayMode,
        keyCode: Int,
    ): Boolean

    fun sendMainGlobalKey(name: String): Boolean

    fun setMainSoftKeyboardHidden(hidden: Boolean)

    fun isKeyboardVisible(mode: DisplayMode): Boolean

    suspend fun performCurvedSwipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long,
    ): Boolean

    suspend fun performVirtualSwipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ): Boolean

    fun performScrollAction(
        mode: DisplayMode,
        action: Int,
    ): Boolean

    suspend fun launchVirtualApp(packageName: String): Result<String>

    suspend fun launchVirtualUrl(url: String): Result<String>

    fun invalidateVirtualFramePump()

    fun launchMainApp(packageName: String): Result<String>

    fun launchMainUrl(url: String): Result<String>
}

class DeviceActuator internal constructor(
    private val platform: ActuatorPlatform,
    private val verifyDelayMs: Long = VERIFY_CLICK_DELAY_MS,
    private val typeSettleMs: Long = TYPE_SETTLE_DELAY_MS,
) {
    constructor(
        context: Context,
        serviceProvider: () -> PhoneControlService?,
        controllerProvider: () -> VirtualDisplayController? = { null },
        launcherProvider: () -> VirtualDisplayLauncher? = { null },
        framePumpProvider: () -> VirtualScreenFramePump? = { null },
        framePumpPoolProvider: () -> VirtualScreenFramePumpPool? = { null },
        resolveAppPackage: ((String) -> String?)? = null,
    ) : this(
        platform =
            AndroidActuatorPlatform(
                context = context,
                serviceProvider = serviceProvider,
                controllerProvider = controllerProvider,
                launcherProvider = launcherProvider,
                framePumpProvider = framePumpProvider,
                framePumpPoolProvider = framePumpPoolProvider,
                resolveAppPackage = resolveAppPackage,
            ),
    )

    suspend fun tap(
        mode: DisplayMode,
        index: Int?,
        text: String?,
        x: Int?,
        y: Int?,
        scale: Float,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
        confirmSensitive: Boolean = true,
        displayId: Int? = null,
    ): ActResult {
        val targetPlatform = platform.forDisplay(displayId)
        if (index == null && text.isNullOrBlank() && x != null && y != null) {
            val (rawX, rawY) = ScreenScale.toDevice(x, y, scale)
            val dx = clampCoord(rawX, screenWidth)
            val dy = clampCoord(rawY, screenHeight)
            val screenArea = screenWidth.toLong() * screenHeight.toLong()
            val liveTree = targetPlatform.captureLiveTree(mode, screenWidth, screenHeight)
            val cachedGuard =
                SensitiveActionGuard.checkTap(
                    index = null,
                    text = null,
                    x = x,
                    y = y,
                    nodes = cachedNodes,
                    scale = scale,
                    blindTree = true,
                    screenArea = screenArea,
                )
            val cachedContainingSensitive =
                cachedNodes.values.any { node ->
                    containsPoint(node.bounds, dx, dy) && isSensitiveNode(node)
                }
            val cachedContainingPayment =
                cachedNodes.values.any { node ->
                    containsPoint(node.bounds, dx, dy) && isPaymentNode(node)
                }
            val liveGuard =
                SensitiveActionGuard.checkTap(
                    index = null,
                    text = null,
                    x = dx,
                    y = dy,
                    nodes = liveTree.nodes,
                    scale = 1f,
                    blindTree = true,
                    screenArea = screenArea,
                )
            val liveContainingSensitive =
                liveTree.nodes.values.any { node ->
                    containsPoint(node.bounds, dx, dy) && isSensitiveNode(node)
                }
            val liveContainingPayment =
                liveTree.nodes.values.any { node ->
                    containsPoint(node.bounds, dx, dy) && isPaymentNode(node)
                }
            val cachedWasSensitive = cachedGuard.blocked || cachedContainingSensitive
            val cachedWasPayment = cachedGuard.isPayment || cachedContainingPayment
            val liveIsSensitive = liveGuard.blocked || liveContainingSensitive
            val liveIsPayment =
                liveGuard.isPayment ||
                    SensitiveActionGuard.isPaymentLabel(liveGuard.matchedLabel) ||
                    liveContainingPayment
            if (confirmSensitive && ((!cachedWasSensitive && liveIsSensitive) || (!cachedWasPayment && liveIsPayment))) {
                return ActResult(
                    ok = false,
                    summary = "blocked: sensitive element appeared at coordinates; re-observe",
                    tappedAt = null,
                    paymentClicked = false,
                )
            }
            val ok = targetPlatform.tapPoint(mode, dx, dy)
            return ActResult(
                ok = ok,
                summary = if (ok) "tapped ($dx, $dy)" else "tap failed at ($dx, $dy)",
                tappedAt = dx to dy,
                paymentClicked = ok && (cachedWasPayment || liveIsPayment),
            )
        }

        val liveTree = targetPlatform.captureLiveTree(mode, screenWidth, screenHeight)
        val preHash = liveTree.treeHash
        val cachedNode =
            when {
                index != null -> cachedNodes[index]
                !text.isNullOrBlank() -> ElementResolver.resolve(text, cachedNodes.values)
                else -> null
            }
        val liveNode =
            when {
                !text.isNullOrBlank() -> ElementResolver.resolve(text, liveTree.nodes.values)
                cachedNode != null -> resolveLiveEquivalent(cachedNode, liveTree.nodes.values)
                else -> null
            }

        val isPayment =
            SensitiveActionGuard.isPaymentLabel(text) ||
                isPaymentNode(liveNode) ||
                isPaymentNode(cachedNode)

        if (liveNode != null) {
            val newlySensitive =
                !isSensitiveNode(cachedNode) &&
                    !SensitiveActionGuard.isSensitiveLabel(text) &&
                    isSensitiveNode(liveNode)
            val escalatedToPayment =
                !isPaymentNode(cachedNode) &&
                    !SensitiveActionGuard.isPaymentLabel(text) &&
                    isPaymentNode(liveNode)
            if (confirmSensitive && (newlySensitive || escalatedToPayment)) {
                return ActResult(
                    ok = false,
                    summary = "blocked: element label changed to sensitive; re-observe",
                    tappedAt = null,
                    paymentClicked = false,
                )
            }
            val hasBounds = !liveNode.bounds.isEmpty
            val center =
                if (hasBounds) {
                    clampCoord(liveNode.bounds.centerX, screenWidth) to clampCoord(liveNode.bounds.centerY, screenHeight)
                } else {
                    null
                }
            if (center != null) {
                if (targetPlatform.tapPoint(mode, center.first, center.second)) {
                    return ActResult(
                        ok = true,
                        summary = "tapped ${describeNode(liveNode)} at (${center.first}, ${center.second})",
                        tappedAt = center,
                        paymentClicked = isPayment,
                    )
                }
            }

            val clicked = targetPlatform.performActionClick(mode, liveNode)
            if (clicked) {
                if (verifyDelayMs > 0L) delay(verifyDelayMs)
                val postTree = targetPlatform.captureLiveTree(mode, screenWidth, screenHeight)
                if (postTree.treeHash != preHash) {
                    return ActResult(
                        ok = true,
                        summary = "clicked ${describeNode(liveNode)} via accessibility",
                        tappedAt = center,
                        paymentClicked = isPayment,
                    )
                }
                if (isPayment) {
                    return ActResult(
                        ok = true,
                        summary = "clicked payment ${describeNode(liveNode)} via accessibility without retry",
                        tappedAt = center,
                        paymentClicked = true,
                    )
                }
                if (center != null) {
                    val retryOk = targetPlatform.tapPoint(mode, center.first, center.second)
                    return ActResult(
                        ok = retryOk,
                        summary = if (retryOk) "verified retry tap ${describeNode(liveNode)}" else "retry tap failed for ${describeNode(liveNode)}",
                        tappedAt = center,
                        paymentClicked = false,
                    )
                }
                return ActResult(
                    ok = true,
                    summary = "clicked ${describeNode(liveNode)} via accessibility",
                    tappedAt = null,
                    paymentClicked = false,
                )
            }

            return ActResult(
                ok = false,
                summary = "failed to tap ${describeNode(liveNode)}",
                tappedAt = center,
                paymentClicked = false,
            )
        }

        if (cachedNode != null && !cachedNode.bounds.isEmpty) {
            val cx = clampCoord(cachedNode.bounds.centerX, screenWidth)
            val cy = clampCoord(cachedNode.bounds.centerY, screenHeight)
            val screenArea = screenWidth.toLong() * screenHeight.toLong()
            val liveCoordGuard =
                SensitiveActionGuard.checkTap(
                    index = null,
                    text = null,
                    x = cx,
                    y = cy,
                    nodes = liveTree.nodes,
                    scale = 1f,
                    blindTree = true,
                    screenArea = screenArea,
                )
            val liveCoordIsPayment =
                liveCoordGuard.isPayment ||
                    SensitiveActionGuard.isPaymentLabel(liveCoordGuard.matchedLabel) ||
                    liveTree.nodes.values.any { node ->
                        containsPoint(node.bounds, cx, cy) && isPaymentNode(node)
                    }
            val liveCoordIsSensitive =
                liveCoordGuard.blocked ||
                    SensitiveActionGuard.isSensitiveLabel(liveCoordGuard.matchedLabel) ||
                    liveTree.nodes.values.any { node ->
                        containsPoint(node.bounds, cx, cy) && isSensitiveNode(node)
                    }
            if (isPayment || liveCoordIsPayment) {
                return ActResult(
                    ok = false,
                    summary = "refused stale tap on payment element ${describeNode(cachedNode)}",
                    tappedAt = null,
                    paymentClicked = false,
                )
            }
            if (confirmSensitive && liveCoordIsSensitive) {
                return ActResult(
                    ok = false,
                    summary = "refused stale tap on sensitive element at ($cx, $cy)",
                    tappedAt = null,
                    paymentClicked = false,
                )
            }
            val ok = targetPlatform.tapPoint(mode, cx, cy)
            return ActResult(
                ok = ok,
                summary = if (ok) "stale tapped ${describeNode(cachedNode)} at ($cx, $cy)" else "stale tap failed at ($cx, $cy)",
                tappedAt = cx to cy,
                paymentClicked = false,
            )
        }

        return ActResult(
            ok = false,
            summary = "tap target not found",
            tappedAt = null,
            paymentClicked = false,
        )
    }

    suspend fun type(
        mode: DisplayMode,
        text: String,
        index: Int?,
        submit: Boolean,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
        displayId: Int? = null,
    ): ActResult {
        val targetPlatform = platform.forDisplay(displayId)
        var liveTree = targetPlatform.captureLiveTree(mode, screenWidth, screenHeight)
        val cachedTarget = index?.let { cachedNodes[it] }
        var target =
            when {
                cachedTarget != null -> resolveLiveEquivalent(cachedTarget, liveTree.nodes.values) ?: cachedTarget
                else -> liveTree.nodes.values.firstOrNull { it.editable }
            }
        var editableTarget = target?.takeIf { it.editable }
        if (mode == DisplayMode.Virtual && editableTarget == null && typeSettleMs > 0L) {
            repeat(TYPE_TARGET_RETRIES) {
                delay(TYPE_TARGET_RETRY_DELAY_MS)
                liveTree = targetPlatform.captureLiveTree(mode, screenWidth, screenHeight)
                target =
                    when {
                        cachedTarget != null -> resolveLiveEquivalent(cachedTarget, liveTree.nodes.values) ?: cachedTarget
                        else -> liveTree.nodes.values.firstOrNull { it.editable }
                    }
                editableTarget = target?.takeIf { it.editable }
                if (editableTarget != null) return@repeat
            }
        }
        val tapCoords =
            target?.takeIf { !it.bounds.isEmpty }?.let {
                clampCoord(it.bounds.centerX, screenWidth) to clampCoord(it.bounds.centerY, screenHeight)
            }

        if (mode == DisplayMode.Main) {
            targetPlatform.setMainSoftKeyboardHidden(true)
            if (tapCoords != null) {
                targetPlatform.tapPoint(mode, tapCoords.first, tapCoords.second)
                if (typeSettleMs > 0L) delay(typeSettleMs)
            }
            targetPlatform.focusEditableNode(mode, editableTarget)
            val ok = targetPlatform.performSetText(mode, editableTarget, text)
            if (ok && submit) {
                submitInput(targetPlatform, mode, editableTarget)
            }
            return ActResult(
                ok = ok,
                summary = if (ok) "typed into main input" else "failed to set text on main display",
                tappedAt = tapCoords,
            )
        }

        if (tapCoords != null) {
            targetPlatform.tapPoint(mode, tapCoords.first, tapCoords.second)
        }
        targetPlatform.focusEditableNode(mode, editableTarget)
        if (typeSettleMs > 0L) delay(typeSettleMs)

        val setOk = targetPlatform.performSetText(mode, editableTarget, text)
        if (setOk) {
            if (typeSettleMs > 0L) delay(typeSettleMs)
            if (isTypedVerified(targetPlatform.readFocusedText(mode, editableTarget), text, actionSucceeded = true)) {
                if (submit) submitInput(targetPlatform, mode, editableTarget)
                return ActResult(ok = true, summary = "typed via ACTION_SET_TEXT", tappedAt = tapCoords)
            }
        }

        val atomicPasteOk = targetPlatform.pasteVirtualText(text)
        if (atomicPasteOk != null) {
            if (atomicPasteOk && typeSettleMs > 0L) delay(typeSettleMs)
            val verifiedAtomic = isTypedVerified(targetPlatform.readFocusedText(mode, editableTarget), text, actionSucceeded = atomicPasteOk)
            if (atomicPasteOk && verifiedAtomic) {
                if (submit) submitInput(targetPlatform, mode, editableTarget)
                return ActResult(ok = true, summary = "typed via KEYCODE_PASTE", tappedAt = tapCoords)
            }
        }

        val clipOk = targetPlatform.setVirtualClipboard(text)
        if (clipOk) {
            val pasteActionOk = targetPlatform.performActionPaste(mode, editableTarget)
            if (pasteActionOk) {
                if (typeSettleMs > 0L) delay(typeSettleMs)
                if (isTypedVerified(targetPlatform.readFocusedText(mode, editableTarget), text, actionSucceeded = true)) {
                    if (submit) submitInput(targetPlatform, mode, editableTarget)
                    return ActResult(ok = true, summary = "typed via clipboard ACTION_PASTE", tappedAt = tapCoords)
                }
            }
        }

        val directTypeOk = targetPlatform.typeVirtualText(text)
        if (directTypeOk != null) {
            if (directTypeOk && typeSettleMs > 0L) delay(typeSettleMs)
            val verifiedDirect = isTypedVerified(targetPlatform.readFocusedText(mode, editableTarget), text, actionSucceeded = directTypeOk)
            if (directTypeOk && verifiedDirect) {
                if (submit) submitInput(targetPlatform, mode, editableTarget)
                return ActResult(ok = true, summary = "typed via key events", tappedAt = tapCoords)
            }
        }

        val ensuredClip = if (clipOk) true else targetPlatform.setVirtualClipboard(text)
        val keyPasteOk = if (ensuredClip) targetPlatform.sendKey(mode, KeyEvent.KEYCODE_PASTE) else false
        if (keyPasteOk && typeSettleMs > 0L) delay(typeSettleMs)
        val verifiedKeyPaste = isTypedVerified(targetPlatform.readFocusedText(mode, editableTarget), text, actionSucceeded = keyPasteOk)
        val finalOk = keyPasteOk && verifiedKeyPaste
        if (finalOk && submit) {
            submitInput(targetPlatform, mode, editableTarget)
        }
        return ActResult(
            ok = finalOk,
            summary = if (finalOk) "typed via KEYCODE_PASTE" else "failed to type on virtual display",
            tappedAt = tapCoords,
        )
    }

    suspend fun swipe(
        mode: DisplayMode,
        direction: String?,
        strength: String?,
        coords: IntArray?,
        scale: Float,
        screenWidth: Int,
        screenHeight: Int,
        escalateScroll: Boolean = false,
        displayId: Int? = null,
    ): ActResult {
        val targetPlatform = platform.forDisplay(displayId)
        val points =
            when {
                coords != null && coords.size == 4 -> {
                    val (dx1, dy1) = ScreenScale.toDevice(coords[0], coords[1], scale)
                    val (dx2, dy2) = ScreenScale.toDevice(coords[2], coords[3], scale)
                    intArrayOf(
                        clampCoord(dx1, screenWidth),
                        clampCoord(dy1, screenHeight),
                        clampCoord(dx2, screenWidth),
                        clampCoord(dy2, screenHeight),
                    )
                }
                !direction.isNullOrBlank() -> SwipeGeometry.directional(direction, strength, screenWidth, screenHeight)
                else -> null
            } ?: return ActResult(ok = false, summary = "invalid swipe parameters")

        if (escalateScroll) {
            val action = SwipeGeometry.scrollActionFor(direction, points)
            if (targetPlatform.performScrollAction(mode, action)) {
                val label = if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) "ACTION_SCROLL_FORWARD" else "ACTION_SCROLL_BACKWARD"
                return ActResult(
                    ok = true,
                    summary = "escalated swipe to $label",
                    swipePoints = points,
                )
            }
        }

        val ok =
            if (mode == DisplayMode.Virtual) {
                targetPlatform.performVirtualSwipe(
                    points[0],
                    points[1],
                    points[2],
                    points[3],
                    SwipeGeometry.VD_SWIPE_DURATION_MS,
                )
            } else {
                targetPlatform.performCurvedSwipe(
                    points[0].toFloat(),
                    points[1].toFloat(),
                    points[2].toFloat(),
                    points[3].toFloat(),
                    SwipeGeometry.CURVED_SWIPE_DURATION_MS,
                )
            }
        return ActResult(
            ok = ok,
            summary = if (ok) "swiped (${points[0]},${points[1]})->(${points[2]},${points[3]})" else "swipe failed",
            swipePoints = points,
        )
    }

    suspend fun key(
        mode: DisplayMode,
        key: String,
        displayId: Int? = null,
    ): ActResult {
        val targetPlatform = platform.forDisplay(displayId)
        val normalized = key.trim().lowercase()
        val ok =
            when (normalized) {
                "back" ->
                    if (mode == DisplayMode.Virtual) targetPlatform.sendKey(mode, KeyEvent.KEYCODE_BACK)
                    else targetPlatform.sendMainGlobalKey("back")
                "home" ->
                    if (mode == DisplayMode.Virtual) targetPlatform.sendKey(mode, KeyEvent.KEYCODE_HOME)
                    else targetPlatform.sendMainGlobalKey("home")
                "recents" ->
                    if (mode == DisplayMode.Virtual) targetPlatform.sendKey(mode, KeyEvent.KEYCODE_APP_SWITCH)
                    else targetPlatform.sendMainGlobalKey("recents")
                "enter" -> {
                    val imeOk = targetPlatform.performImeEnter(mode, target = null)
                    if (imeOk) {
                        true
                    } else if (mode == DisplayMode.Virtual) {
                        targetPlatform.sendKey(mode, KeyEvent.KEYCODE_ENTER)
                    } else {
                        false
                    }
                }
                "hide_keyboard" -> {
                    if (mode == DisplayMode.Virtual) {
                        if (targetPlatform.isKeyboardVisible(mode)) targetPlatform.sendKey(mode, KeyEvent.KEYCODE_BACK) else true
                    } else {
                        targetPlatform.setMainSoftKeyboardHidden(true)
                        if (targetPlatform.isKeyboardVisible(mode)) targetPlatform.sendMainGlobalKey("back") else true
                    }
                }
                else -> return ActResult(ok = false, summary = "unsupported key '$key'")
            }
        return ActResult(ok = ok, summary = if (ok) "pressed $normalized" else "key '$normalized' failed")
    }

    suspend fun open(
        mode: DisplayMode,
        app: String?,
        url: String?,
        displayId: Int? = null,
    ): ActResult {
        val targetPlatform = platform.forDisplay(displayId)
        val cleanUrl = url?.trim()?.takeIf { it.isNotEmpty() }
        val cleanApp = app?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanUrl == null && cleanApp == null) {
            return ActResult(ok = false, summary = "app or url is required")
        }
        return if (mode == DisplayMode.Virtual) {
            val result =
                if (cleanUrl != null) {
                    targetPlatform.launchVirtualUrl(cleanUrl)
                } else {
                    targetPlatform.launchVirtualApp(cleanApp!!)
                }
            if (result.isSuccess) {
                targetPlatform.invalidateVirtualFramePump()
                ActResult(ok = true, summary = "opened ${cleanUrl ?: cleanApp} on virtual display")
            } else {
                ActResult(ok = false, summary = result.exceptionOrNull()?.message ?: "failed to open on virtual display")
            }
        } else {
            val result =
                if (cleanUrl != null) {
                    targetPlatform.launchMainUrl(cleanUrl)
                } else {
                    targetPlatform.launchMainApp(cleanApp!!)
                }
            if (result.isSuccess) {
                ActResult(ok = true, summary = "opened ${cleanUrl ?: cleanApp} on main display")
            } else {
                ActResult(ok = false, summary = result.exceptionOrNull()?.message ?: "failed to open on main display")
            }
        }
    }

    private suspend fun submitInput(
        targetPlatform: ActuatorPlatform,
        mode: DisplayMode,
        target: UiNode?,
    ) {
        if (!targetPlatform.performImeEnter(mode, target) && mode == DisplayMode.Virtual) {
            targetPlatform.sendKey(mode, KeyEvent.KEYCODE_ENTER)
        }
    }

    private fun isTypedVerified(
        state: FocusedTextState?,
        expected: String,
        actionSucceeded: Boolean,
    ): Boolean {
        if (!actionSucceeded) return false
        if (state == null) return true
        if (expected.isEmpty()) return state.rawText.isNullOrEmpty()
        if (state.isPassword) {
            return state.length >= expected.length || state.rawText == expected
        }
        val raw = state.rawText ?: return false
        return raw == expected || raw.contains(expected)
    }

    private fun resolveLiveEquivalent(
        cached: UiNode,
        liveNodes: Collection<UiNode>,
    ): UiNode? {
        if (liveNodes.isEmpty()) return null
        liveNodes.firstOrNull { it.id == cached.id && similarLabel(it, cached) }?.let { return it }
        val viewIdMatches =
            cached.viewId?.let { vid ->
                liveNodes.filter { it.viewId == vid && (cached.text == null || it.text == cached.text) }
            }.orEmpty()
        if (viewIdMatches.isNotEmpty()) {
            return viewIdMatches.minByOrNull { boundsDistanceSq(it.bounds, cached.bounds) }
        }
        val label = cached.text?.takeIf { !cached.isPassword && it.isNotBlank() } ?: cached.desc?.takeIf { it.isNotBlank() }
        if (label != null) {
            val exact =
                liveNodes.filter {
                    (!it.isPassword && it.text.equals(label, ignoreCase = true)) ||
                        it.desc.equals(label, ignoreCase = true)
                }
            if (exact.isNotEmpty()) {
                return exact.minByOrNull { boundsDistanceSq(it.bounds, cached.bounds) }
            }
        }
        return null
    }

    private fun containsPoint(
        bounds: ScreenBounds,
        px: Int,
        py: Int,
    ): Boolean =
        !bounds.isEmpty &&
            px >= bounds.x &&
            px <= bounds.x + bounds.w &&
            py >= bounds.y &&
            py <= bounds.y + bounds.h

    private fun similarLabel(
        a: UiNode,
        b: UiNode,
    ): Boolean = a.role == b.role && a.text == b.text && a.desc == b.desc && a.viewId == b.viewId

    private fun boundsDistanceSq(
        a: ScreenBounds,
        b: ScreenBounds,
    ): Long {
        val dx = (a.centerX - b.centerX).toLong()
        val dy = (a.centerY - b.centerY).toLong()
        return dx * dx + dy * dy
    }

    private fun isPaymentNode(node: UiNode?): Boolean {
        if (node == null) return false
        if (!node.isPassword && SensitiveActionGuard.isPaymentLabel(node.text)) return true
        if (SensitiveActionGuard.isPaymentLabel(node.desc)) return true
        val check =
            SensitiveActionGuard.checkTap(
                index = 1,
                text = null,
                x = null,
                y = null,
                nodes = mapOf(1 to node),
                scale = 1f,
                blindTree = true,
                screenArea = 1L,
            )
        return check.isPayment
    }

    private fun isSensitiveNode(node: UiNode?): Boolean {
        if (node == null) return false
        if (!node.isPassword && SensitiveActionGuard.isSensitiveLabel(node.text)) return true
        if (SensitiveActionGuard.isSensitiveLabel(node.desc)) return true
        val check =
            SensitiveActionGuard.checkTap(
                index = 1,
                text = null,
                x = null,
                y = null,
                nodes = mapOf(1 to node),
                scale = 1f,
                blindTree = true,
                screenArea = 1L,
            )
        return check.blocked
    }

    private fun describeNode(node: UiNode): String {
        val label = if (node.isPassword) "•••" else node.text ?: node.desc ?: node.viewId ?: node.role
        return "${node.role} '$label'"
    }

    private fun clampCoord(
        value: Int,
        maxExclusive: Int,
    ): Int = if (maxExclusive > 0) value.coerceIn(0, maxExclusive - 1) else value.coerceAtLeast(0)

    companion object {
        const val VERIFY_CLICK_DELAY_MS = 280L
        const val TYPE_SETTLE_DELAY_MS = 80L
        private const val TYPE_TARGET_RETRIES = 4
        private const val TYPE_TARGET_RETRY_DELAY_MS = 150L
    }
}

internal class AndroidActuatorPlatform(
    private val context: Context,
    private val serviceProvider: () -> PhoneControlService?,
    private val controllerProvider: () -> VirtualDisplayController?,
    private val launcherProvider: () -> VirtualDisplayLauncher?,
    private val framePumpProvider: () -> VirtualScreenFramePump?,
    private val framePumpPoolProvider: () -> VirtualScreenFramePumpPool? = { null },
    private val resolveAppPackage: ((String) -> String?)?,
    private val explicitDisplayId: Int? = null,
) : ActuatorPlatform {
    override fun forDisplay(displayId: Int?): ActuatorPlatform =
        if (displayId == null || displayId == explicitDisplayId) {
            this
        } else {
            AndroidActuatorPlatform(
                context = context,
                serviceProvider = serviceProvider,
                controllerProvider = controllerProvider,
                launcherProvider = launcherProvider,
                framePumpProvider = framePumpProvider,
                framePumpPoolProvider = framePumpPoolProvider,
                resolveAppPackage = resolveAppPackage,
                explicitDisplayId = displayId,
            )
        }

    private fun virtualDisplayId(): Int? = explicitDisplayId ?: controllerProvider()?.displayId

    override suspend fun pasteVirtualText(text: String): Boolean? {
        val id = virtualDisplayId() ?: return false
        return controllerProvider()?.pasteText(id, text) == true
    }

    override suspend fun typeVirtualText(text: String): Boolean? {
        val id = virtualDisplayId() ?: return false
        return controllerProvider()?.typeText(id, text) == true
    }

    override fun captureLiveTree(
        mode: DisplayMode,
        screenWidth: Int,
        screenHeight: Int,
    ): CapturedTree {
        val service =
            serviceProvider()
                ?: return VdWindowTree.build(emptyList(), screenWidth, screenHeight, keyboardVisible = false, focusedNode = null)
        return if (mode == DisplayMode.Virtual) {
            val displayId =
                virtualDisplayId()
                    ?: return VdWindowTree.build(emptyList(), screenWidth, screenHeight, keyboardVisible = false, focusedNode = null)
            VdWindowTree.captureVirtual(service, displayId, screenWidth, screenHeight)
        } else {
            VdWindowTree.captureMain(service, screenWidth, screenHeight)
        }
    }

    override suspend fun tapPoint(
        mode: DisplayMode,
        x: Int,
        y: Int,
    ): Boolean =
        if (mode == DisplayMode.Virtual) {
            val id = virtualDisplayId() ?: return false
            controllerProvider()?.tap(id, x, y) == true
        } else {
            serviceProvider()?.performTap(x.toFloat(), y.toFloat()) == true
        }

    override fun performActionClick(
        mode: DisplayMode,
        node: UiNode,
    ): Boolean =
        withMatchingNode(mode, node) { live ->
            clickNodeOrAncestor(live)
        } == true

    override fun focusEditableNode(
        mode: DisplayMode,
        target: UiNode?,
    ): Boolean =
        withEditableNode(mode, target, preferFocused = false) { live ->
            live.isFocused ||
                live.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
                live.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } == true

    override fun performSetText(
        mode: DisplayMode,
        target: UiNode?,
        text: String,
    ): Boolean =
        withEditableNode(mode, target) { live ->
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
            live.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } == true

    override suspend fun setVirtualClipboard(text: String): Boolean =
        controllerProvider()?.setClipboard(text) == true

    override fun performActionPaste(
        mode: DisplayMode,
        target: UiNode?,
    ): Boolean =
        withEditableNode(mode, target) { live ->
            live.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } == true

    override fun readFocusedText(
        mode: DisplayMode,
        target: UiNode?,
    ): FocusedTextState? =
        withEditableNode(mode, target) { live ->
            val raw = live.text?.toString()
            FocusedTextState(
                rawText = if (live.isPassword) null else raw,
                isPassword = live.isPassword,
                length = raw?.length ?: 0,
            )
        }

    override fun performImeEnter(
        mode: DisplayMode,
        target: UiNode?,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return withEditableNode(mode, target) { live ->
            live.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        } == true
    }

    override suspend fun sendKey(
        mode: DisplayMode,
        keyCode: Int,
    ): Boolean =
        if (mode == DisplayMode.Virtual) {
            val id = virtualDisplayId() ?: return false
            controllerProvider()?.key(id, keyCode) == true
        } else {
            false
        }

    override fun sendMainGlobalKey(name: String): Boolean =
        serviceProvider()?.performKey(name) == true

    override fun setMainSoftKeyboardHidden(hidden: Boolean) {
        serviceProvider()?.setSoftKeyboardHidden(hidden)
    }

    override fun isKeyboardVisible(mode: DisplayMode): Boolean {
        val service = serviceProvider() ?: return false
        return if (mode == DisplayMode.Virtual) {
            val id = virtualDisplayId() ?: return false
            service.isKeyboardVisible(id)
        } else {
            service.isKeyboardVisible()
        }
    }

    override suspend fun performCurvedSwipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long,
    ): Boolean = serviceProvider()?.performCurvedSwipe(x1, y1, x2, y2, durationMs) == true

    override suspend fun performVirtualSwipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ): Boolean {
        val id = virtualDisplayId() ?: return false
        return controllerProvider()?.swipe(id, x1, y1, x2, y2, durationMs) == true
    }

    override fun performScrollAction(
        mode: DisplayMode,
        action: Int,
    ): Boolean {
        val roots = liveRoots(mode)
        if (roots.isEmpty()) return false
        val candidates = ArrayList<Pair<Long, AccessibilityNodeInfo>>()
        try {
            for (root in roots) {
                collectScrollable(root, candidates, depth = 0)
            }
            candidates.sortByDescending { it.first }
            for ((_, node) in candidates) {
                if (node.performAction(action)) return true
            }
            return false
        } finally {
            candidates.forEach { (_, node) ->
                if (roots.none { it === node }) safeRecycle(node)
            }
            roots.forEach(::safeRecycle)
        }
    }

    override suspend fun launchVirtualApp(packageName: String): Result<String> {
        val displayId =
            virtualDisplayId()
                ?: return Result.failure(IllegalStateException("virtual display not active"))
        val launcher =
            launcherProvider()
                ?: return Result.failure(IllegalStateException("virtual display launcher unavailable"))
        val resolvedPkg = resolvePackageName(packageName)
        return launcher.launchApp(resolvedPkg, displayId)
    }

    override suspend fun launchVirtualUrl(url: String): Result<String> {
        val displayId =
            virtualDisplayId()
                ?: return Result.failure(IllegalStateException("virtual display not active"))
        val launcher =
            launcherProvider()
                ?: return Result.failure(IllegalStateException("virtual display launcher unavailable"))
        return launcher.launchUrl(url, displayId)
    }

    override fun invalidateVirtualFramePump() {
        val id = virtualDisplayId()
        val pool = framePumpPoolProvider()
        if (pool != null && id != null) {
            pool.invalidate(id)
        } else {
            framePumpProvider()?.invalidate()
        }
    }

    override fun launchMainApp(packageName: String): Result<String> {
        val resolvedPkg = resolvePackageName(packageName)
        val intent =
            runCatching {
                context.packageManager.getLaunchIntentForPackage(resolvedPkg)
            }.getOrNull() ?: return Result.failure(IllegalStateException("app '$packageName' not found"))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            "started"
        }
    }

    override fun launchMainUrl(url: String): Result<String> {
        val target = url.trim()
        if (target.isEmpty() || !VirtualDisplayLauncher.isAllowedLaunchUrl(target)) {
            return Result.failure(IllegalArgumentException("unsupported or empty url"))
        }
        val intent = Intent(Intent.ACTION_VIEW, target.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            "started"
        }
    }

    private fun resolvePackageName(query: String): String {
        val direct = query.trim()
        val hasLaunchIntent = runCatching { context.packageManager.getLaunchIntentForPackage(direct) != null }.getOrDefault(false)
        if (hasLaunchIntent) return direct
        return resolveAppPackage?.invoke(direct) ?: direct
    }

    private fun liveRoots(mode: DisplayMode): List<AccessibilityNodeInfo> {
        val service = serviceProvider() ?: return emptyList()
        return if (mode == DisplayMode.Virtual) {
            val id = virtualDisplayId() ?: return emptyList()
            service.windowsOnDisplay(id)
        } else {
            service.windowsOnDisplay(Display.DEFAULT_DISPLAY).ifEmpty {
                listOfNotNull(service.rootInActiveWindow)
            }
        }
    }

    private fun <T> withMatchingNode(
        mode: DisplayMode,
        target: UiNode,
        minScore: Int = 1,
        requireEditable: Boolean = false,
        block: (AccessibilityNodeInfo) -> T,
    ): T? {
        val roots = liveRoots(mode)
        if (roots.isEmpty()) return null
        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = minScore - 1
        try {
            for (root in roots) {
                val match = findBestMatchingNode(root, target, requireEditable = requireEditable, depth = 0)
                if (match != null && match.second > bestScore) {
                    if (bestNode != null && roots.none { it === bestNode }) safeRecycle(bestNode)
                    bestNode = match.first
                    bestScore = match.second
                } else if (match != null && roots.none { it === match.first }) {
                    safeRecycle(match.first)
                }
            }
            return bestNode?.let(block)
        } finally {
            if (bestNode != null && roots.none { it === bestNode }) safeRecycle(bestNode)
            roots.forEach(::safeRecycle)
        }
    }

    private fun <T> withEditableNode(
        mode: DisplayMode,
        target: UiNode?,
        preferFocused: Boolean = true,
        block: (AccessibilityNodeInfo) -> T,
    ): T? {
        val service = serviceProvider() ?: return null
        val displayId =
            if (mode == DisplayMode.Virtual) {
                virtualDisplayId() ?: return null
            } else {
                Display.DEFAULT_DISPLAY
            }
        if (preferFocused) {
            val focused = service.focusedInput(displayId)
            if (focused != null) {
                if (focused.isEditable) {
                    return try {
                        block(focused)
                    } finally {
                        safeRecycle(focused)
                    }
                }
                safeRecycle(focused)
            }
            if (target != null) {
                val matched = withMatchingNode(mode, target, minScore = 1, requireEditable = true, block = block)
                if (matched != null) return matched
            }
        } else {
            if (target != null) {
                val matched = withMatchingNode(mode, target, minScore = 1, requireEditable = true, block = block)
                if (matched != null) return matched
            }
            val focused = service.focusedInput(displayId)
            if (focused != null) {
                if (focused.isEditable) {
                    return try {
                        block(focused)
                    } finally {
                        safeRecycle(focused)
                    }
                }
                safeRecycle(focused)
            }
        }
        val roots = liveRoots(mode)
        var firstEditable: AccessibilityNodeInfo? = null
        try {
            for (root in roots) {
                val found = findFirstEditable(root, depth = 0)
                if (found != null) {
                    firstEditable = found
                    break
                }
            }
            return firstEditable?.let(block)
        } finally {
            if (firstEditable != null && roots.none { it === firstEditable }) safeRecycle(firstEditable)
            roots.forEach(::safeRecycle)
        }
    }

    private fun findBestMatchingNode(
        node: AccessibilityNodeInfo,
        target: UiNode,
        requireEditable: Boolean,
        depth: Int,
    ): Pair<AccessibilityNodeInfo, Int>? {
        if (depth > MAX_DEPTH) return null
        var best: Pair<AccessibilityNodeInfo, Int>? = null
        val score = scoreMatch(node, target, requireEditable)
        if (score > 0) {
            best = node to score
        }
        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            val childBest = findBestMatchingNode(child, target, requireEditable, depth + 1)
            if (childBest == null) {
                safeRecycle(child)
                continue
            }
            if (childBest.first !== child) {
                safeRecycle(child)
            }
            if (best == null || childBest.second > best.second) {
                if (best != null && best.first !== node) safeRecycle(best.first)
                best = childBest
            } else if (childBest.first !== node) {
                safeRecycle(childBest.first)
            }
        }
        return best
    }

    private fun scoreMatch(
        node: AccessibilityNodeInfo,
        target: UiNode,
        requireEditable: Boolean,
    ): Int {
        if (!node.isVisibleToUser) return 0
        if (requireEditable && !node.isEditable) return 0
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return NodeMatchScoring.score(
            visibleToUser = node.isVisibleToUser,
            editable = node.isEditable,
            bounds = ScreenBounds(rect.left, rect.top, rect.width(), rect.height()),
            viewId = node.viewIdResourceName,
            text = node.text?.toString(),
            desc = node.contentDescription?.toString(),
            role = node.className?.toString()?.substringAfterLast('.'),
            target = target,
            requireEditable = requireEditable,
        )
    }

    private fun findFirstEditable(
        node: AccessibilityNodeInfo,
        depth: Int,
    ): AccessibilityNodeInfo? {
        if (depth > MAX_DEPTH) return null
        if (node.isVisibleToUser && node.isEditable) return node
        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            val found = findFirstEditable(child, depth + 1)
            if (found != null) {
                if (found !== child) safeRecycle(child)
                return found
            }
            safeRecycle(child)
        }
        return null
    }

    private fun collectScrollable(
        node: AccessibilityNodeInfo,
        out: MutableList<Pair<Long, AccessibilityNodeInfo>>,
        depth: Int,
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_SCROLLABLES) return
        if (node.isVisibleToUser && node.isScrollable) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val area = rect.width().toLong().coerceAtLeast(0L) * rect.height().toLong().coerceAtLeast(0L)
            if (area > 0L) {
                out += area to node
            }
        }
        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            val before = out.size
            var kept = false
            try {
                collectScrollable(child, out, depth + 1)
                kept = out.size > before && out.any { it.second === child }
            } finally {
                if (!kept) {
                    safeRecycle(child)
                }
            }
        }
    }

    private fun clickNodeOrAncestor(target: AccessibilityNodeInfo): Boolean {
        if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        var current = target.parent
        var hops = 0
        while (current != null && hops < MAX_ANCESTOR_HOPS) {
            hops++
            val next = current.parent
            val clicked =
                try {
                    current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } finally {
                    safeRecycle(current)
                }
            if (clicked) {
                safeRecycle(next)
                return true
            }
            current = next
        }
        safeRecycle(current)
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    @Suppress("DEPRECATION")
    private fun safeRecycle(node: AccessibilityNodeInfo?) {
        runCatching { node?.recycle() }
    }

    private companion object {
        const val MAX_DEPTH = 32
        const val MAX_SCROLLABLES = 24
        const val MAX_ANCESTOR_HOPS = 8
    }
}

internal object NodeMatchScoring {
    fun score(
        visibleToUser: Boolean,
        editable: Boolean,
        bounds: ScreenBounds,
        viewId: String?,
        text: String?,
        desc: String?,
        role: String?,
        target: UiNode,
        requireEditable: Boolean,
    ): Int {
        if (!visibleToUser) return 0
        if (requireEditable && !editable) return 0
        var score = 0
        if (bounds == target.bounds) {
            score += 40
        }
        if (target.viewId != null && viewId == target.viewId) {
            score += 30
        }
        if (!target.isPassword && target.text != null && text?.trim() == target.text) {
            score += 25
        }
        if (!target.isPassword && target.desc != null && desc?.trim() == target.desc) {
            score += 20
        }
        if (role == target.role) {
            score += 5
        }
        if (score > 0 && editable && (requireEditable || target.editable)) {
            score += 35
        }
        return score
    }
}
