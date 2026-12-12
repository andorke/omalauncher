package dev.omalauncher.digitalassistant.physics

internal object PrilivMotion {
    private fun smooth(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    data class BottomPose(val headX: Float, val lift: Float, val cell: Float, val rootX: Float)

    fun bottomPose(bodyDp: Float, badgeBottomDp: Float, keyboard: Boolean): BottomPose {
        if (keyboard) return BottomPose(40f, 35f, 2.85f, 24f)
        val room = (bodyDp - 49f).coerceIn(0f, badgeBottomDp)
        val fullness = smooth((room - 75f) / 126f)
        val cell = 3.65f + 1.15f * fullness
        val lift = (room - 7.8f * cell - 11f).coerceAtLeast(0f)
        return BottomPose(41f - 3f * fullness, lift, cell, 30f + 7f * fullness)
    }

    fun progress(age: Float) = smooth((age - 0.045f) / 0.335f)

    fun look(age: Float) = smooth(age / 0.064f) - smooth((age - 0.21f) / 0.20f)

    fun head(age: Float) =
        smooth((age - 0.038f) / 0.106f) -
            1.22f * smooth((age - 0.144f) / 0.115f) +
            0.22f * smooth((age - 0.259f) / 0.153f)
}
