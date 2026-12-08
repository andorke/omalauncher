package dev.omalauncher.system.devicecontrol

object ElementResolver {
    fun resolve(
        query: String,
        nodes: Collection<UiNode>,
    ): UiNode? {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return null
        var bestNode: UiNode? = null
        var bestTier = Int.MAX_VALUE
        var bestEmptyRank = Int.MAX_VALUE
        var bestInteractiveRank = Int.MAX_VALUE

        for (node in nodes) {
            val tier = matchTier(needle, node) ?: continue
            val emptyRank = if (node.bounds.isEmpty) 1 else 0
            val interactiveRank = if (node.clickable || node.editable) 0 else 1
            val isBetter =
                tier < bestTier ||
                    (tier == bestTier && emptyRank < bestEmptyRank) ||
                    (tier == bestTier && emptyRank == bestEmptyRank && interactiveRank < bestInteractiveRank)
            if (isBetter) {
                bestNode = node
                bestTier = tier
                bestEmptyRank = emptyRank
                bestInteractiveRank = interactiveRank
            }
        }
        return bestNode
    }

    private fun matchTier(
        needle: String,
        node: UiNode,
    ): Int? {
        val text = if (node.isPassword) null else node.text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val desc = node.desc?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val fullId = node.viewId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val shortId = fullId?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }

        if (text == needle || desc == needle) return 0
        if (fullId == needle || shortId == needle) return 1
        if (text?.startsWith(needle) == true || desc?.startsWith(needle) == true) return 2
        if (text?.contains(needle) == true || desc?.contains(needle) == true) return 3
        if (fullId?.contains(needle) == true || shortId?.contains(needle) == true) return 4
        return null
    }
}
