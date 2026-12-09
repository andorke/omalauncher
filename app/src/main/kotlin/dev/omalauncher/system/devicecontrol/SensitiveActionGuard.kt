package dev.omalauncher.system.devicecontrol

object SensitiveActionGuard {
    private val SENSITIVE_SIGNALS =
        listOf(
            "куп",
            "оплат",
            "заказ",
            "оформ",
            "подтверд",
            "удал",
            "отправ",
            "установ",
            "разреш",
            "сброс",
            "перевод",
            "pay",
            "buy",
            "order",
            "checkout",
            "confirm",
            "delete",
            "send",
            "install",
            "allow",
            "grant",
            "factory",
            "transfer",
        )

    private val PAYMENT_SIGNALS =
        listOf(
            "оплат",
            "заказ",
            "оформ",
            "куп",
            "подтверд",
            "pay",
            "buy",
            "order",
            "checkout",
            "confirm",
        )

    private val CAMEL_SPLIT = Regex("(?<=[a-z0-9])(?=[A-Z])|[^A-Za-zА-Яа-яЁё0-9]+")

    fun isPaymentLabel(label: String?): Boolean {
        val lower = label?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        return PAYMENT_SIGNALS.any { it in lower }
    }

    fun isSensitiveLabel(label: String?): Boolean {
        val lower = label?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        return SENSITIVE_SIGNALS.any { it in lower }
    }

    fun checkTap(
        index: Int?,
        text: String?,
        x: Int?,
        y: Int?,
        nodes: Map<Int, UiNode>,
        scale: Float,
        blindTree: Boolean,
        screenArea: Long,
    ): GuardResult {
        if (index != null) {
            val node = nodes[index]
            val nodeMatch = node?.let(::matchNode)
            if (nodeMatch != null) {
                return GuardResult(
                    blocked = true,
                    isPayment = nodeMatch.isPayment,
                    matchedLabel = nodeMatch.label,
                )
            }
            if (text != null) {
                matchText(text)?.let { textMatch ->
                    return GuardResult(
                        blocked = true,
                        isPayment = textMatch.isPayment,
                        matchedLabel = textMatch.label,
                    )
                }
            }
            return GuardResult(blocked = false)
        }

        if (text != null) {
            matchText(text)?.let { textMatch ->
                return GuardResult(
                    blocked = true,
                    isPayment = textMatch.isPayment,
                    matchedLabel = textMatch.label,
                )
            }
            val resolved = ElementResolver.resolve(text, nodes.values)
            val resolvedMatch = resolved?.let(::matchNode)
            if (resolvedMatch != null) {
                return GuardResult(
                    blocked = true,
                    isPayment = resolvedMatch.isPayment,
                    matchedLabel = resolvedMatch.label,
                )
            }
            return GuardResult(blocked = false)
        }

        if (x != null && y != null) {
            val (dx, dy) = ScreenScale.toDevice(x, y, scale)
            val ranked = rankByDistance(dx, dy, nodes.values)
            val nearest = ranked.firstOrNull()?.node
            val disallowedCoord =
                !blindTree &&
                    nearest != null &&
                    !nearest.bounds.isEmpty &&
                    !ScreenScale.isLargeContainer(nearest.bounds, screenArea)

            val candidates =
                ranked
                    .filter { it.distSq == 0L }
                    .map { it.node }
                    .ifEmpty { listOfNotNull(nearest) }

            for (candidate in candidates) {
                val match = matchNode(candidate)
                if (match != null) {
                    return GuardResult(
                        blocked = true,
                        isPayment = match.isPayment,
                        matchedLabel = match.label,
                        disallowedCoordOnLabeledScreen = disallowedCoord,
                    )
                }
            }

            return GuardResult(
                blocked = false,
                disallowedCoordOnLabeledScreen = disallowedCoord,
            )
        }

        return GuardResult(blocked = false)
    }

    fun checkSwipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        nodes: Map<Int, UiNode>,
        scale: Float,
    ): GuardResult {
        val (dx1, dy1) = ScreenScale.toDevice(x1, y1, scale)
        val (dx2, dy2) = ScreenScale.toDevice(x2, y2, scale)
        val endpoints = listOf(dx1 to dy1, dx2 to dy2)

        for ((px, py) in endpoints) {
            val containing =
                rankByDistance(px, py, nodes.values)
                    .filter { it.distSq == 0L }
                    .map { it.node }
            for (node in containing) {
                val match = matchNode(node)
                if (match != null) {
                    return GuardResult(
                        blocked = true,
                        isPayment = match.isPayment,
                        matchedLabel = match.label,
                    )
                }
            }
        }
        return GuardResult(blocked = false)
    }

    fun checkType(
        index: Int?,
        text: String,
        nodes: Map<Int, UiNode>,
    ): GuardResult {
        if (index != null) {
            nodes[index]?.let(::matchNode)?.let { match ->
                return GuardResult(
                    blocked = true,
                    isPayment = match.isPayment,
                    matchedLabel = match.label,
                )
            }
        }
        matchText(text)?.let { match ->
            return GuardResult(
                blocked = true,
                isPayment = match.isPayment,
                matchedLabel = match.label,
            )
        }
        return GuardResult(blocked = false)
    }

    private data class SignalMatch(
        val isPayment: Boolean,
        val label: String,
    )

    private data class RankedNode(
        val node: UiNode,
        val distSq: Long,
        val area: Long,
    )

    private fun matchText(label: String?): SignalMatch? {
        val trimmed = label?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!isSensitiveLabel(trimmed)) return null
        return SignalMatch(isPayment = isPaymentLabel(trimmed), label = trimmed)
    }

    private fun matchNode(node: UiNode): SignalMatch? {
        if (!node.isPassword) {
            matchText(node.text)?.let { return it }
        }
        matchText(node.desc)?.let { return it }
        val shortId = node.viewId?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val tokens = shortId.split(CAMEL_SPLIT).filter { it.isNotEmpty() }.map { it.lowercase() }
        val paymentHit = tokens.any { token -> PAYMENT_SIGNALS.any { sig -> token.startsWith(sig) } }
        val sensitiveHit = paymentHit || tokens.any { token -> SENSITIVE_SIGNALS.any { sig -> token.startsWith(sig) } }
        if (!sensitiveHit) return null
        return SignalMatch(isPayment = paymentHit, label = node.desc ?: shortId)
    }

    private fun rankByDistance(
        px: Int,
        py: Int,
        nodes: Collection<UiNode>,
    ): List<RankedNode> =
        nodes
            .map { node ->
                RankedNode(
                    node = node,
                    distSq = distSqToBounds(px, py, node.bounds),
                    area = node.bounds.area,
                )
            }
            .sortedWith(compareBy<RankedNode> { it.distSq }.thenBy { it.area })

    private fun distSqToBounds(
        px: Int,
        py: Int,
        b: ScreenBounds,
    ): Long {
        val minX = minOf(b.x, b.x + b.w)
        val maxX = maxOf(b.x, b.x + b.w)
        val minY = minOf(b.y, b.y + b.h)
        val maxY = maxOf(b.y, b.y + b.h)
        val dx =
            when {
                px < minX -> (minX - px).toLong()
                px > maxX -> (px - maxX).toLong()
                else -> 0L
            }
        val dy =
            when {
                py < minY -> (minY - py).toLong()
                py > maxY -> (py - maxY).toLong()
                else -> 0L
            }
        return dx * dx + dy * dy
    }
}
