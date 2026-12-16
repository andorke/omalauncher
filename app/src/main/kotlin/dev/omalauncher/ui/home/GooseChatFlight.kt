package dev.omalauncher.ui.home

internal enum class GooseModeRoute { Morph, Snap, RewindSnap }

internal fun GooseState.awakeForTransition() = if (this == GooseState.Off) GooseState.Ready else this

internal fun gooseModeRoute(from3d: Boolean, to3d: Boolean, snapping: Boolean, morphing: Boolean, animate: Boolean): GooseModeRoute {
    if (snapping) return if (to3d) GooseModeRoute.RewindSnap else GooseModeRoute.Snap
    return if (from3d && !to3d && animate && !morphing) GooseModeRoute.Snap else GooseModeRoute.Morph
}
