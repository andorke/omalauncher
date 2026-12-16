package dev.omalauncher.digitalassistant.physics

internal object PrilivMotion {
    private fun smooth(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    const val BOTTOM_RAIL_DP = 94f

    data class BottomPose(val headX: Float, val lift: Float, val cell: Float, val rootX: Float)

    data class KeyboardFrame(val offsetPx: Int, val progress: Float) {
        fun blend(rest: Float, typing: Float) = rest + (typing - rest) * progress
    }

    fun keyboardFrame(bottom: Int, source: Int, target: Int, navigation: Int): KeyboardFrame {
        val lift = (bottom - navigation).coerceAtLeast(0)
        val travel = (maxOf(source, target, bottom) - navigation).coerceAtLeast(1)
        return KeyboardFrame(-lift, lift.toFloat() / travel)
    }

    fun sideExtension(heightPx: Float, opened: Float, density: Float): Float =
        (heightPx * 0.5f - 62f * density).coerceAtLeast(0f) * 0.9f * opened.coerceIn(0f, 1f)

    fun sideRoot(opened: Float, extension: Float, floor: Float, density: Float): Float {
        val progress = opened.coerceIn(0f, 1f)
        val rest = (28f + progress * 7f) * density + (extension - 24f * density).coerceAtLeast(0f)
        val limit = maxOf(7f * density - extension, floor - 14f * density)
        return rest + (minOf(rest, limit) - rest) * smooth(progress)
    }

    fun sideHeightLimit(height: Float, top: Float, bottom: Float, density: Float): Float =
        minOf(480f * density, (height - top - bottom - 16f * density).coerceAtLeast(0f))

    fun sideCenter(
        fraction: Float,
        available: Float,
        keyboard: Float,
        top: Float,
        bottom: Float,
        panelHeight: Float,
        density: Float,
    ): Float {
        val margin = maxOf(90f * density, panelHeight * 0.5f + 8f * density)
        val minY = top + margin
        val maxY = available - bottom - margin
        if (minY > maxY) return (top + available - bottom) * 0.5f
        return (fraction * (available + keyboard)).coerceIn(minY, maxY)
    }

    private const val BOTTOM_CLEARANCE_DP = 40f

    fun bottomContentLimitDp(screenDp: Float, navDp: Float) =
        (screenDp * 0.62f - navDp - BOTTOM_CLEARANCE_DP).coerceIn(72f, 548f)

    fun bottomBodyDp(screenDp: Float, navDp: Float, contentDp: Float): Float {
        val opening = (screenDp * 0.22f).coerceIn(184f, 206f)
        val limit = bottomContentLimitDp(screenDp, navDp) + BOTTOM_CLEARANCE_DP
        return maxOf(opening, contentDp + BOTTOM_CLEARANCE_DP).coerceAtMost(limit)
    }

    fun bottomPose(widthDp: Float, bodyDp: Float, actionsBottomDp: Float, keyboard: KeyboardFrame): BottomPose {
        val room = minOf(bodyDp - 23f, actionsBottomDp).coerceAtLeast(0f)
        val fullness = smooth((room - 75f) / 126f)
        val cell = keyboard.blend(3.65f + 1.15f * fullness, 2.85f)
        val lift = (room - 7.8f * cell - 11f).coerceAtLeast(0f)
        return BottomPose(
            widthDp - keyboard.blend(41f - 3f * fullness, 40f),
            lift,
            cell,
            widthDp - keyboard.blend(30f + 7f * fullness, 24f),
        )
    }

    fun progress(age: Float) = smooth((age - 0.045f) / 0.335f)

    fun look(age: Float) = smooth(age / 0.064f) - smooth((age - 0.21f) / 0.20f)

    fun head(age: Float) =
        smooth((age - 0.038f) / 0.106f) -
            1.22f * smooth((age - 0.144f) / 0.115f) +
            0.22f * smooth((age - 0.259f) / 0.153f)
}
