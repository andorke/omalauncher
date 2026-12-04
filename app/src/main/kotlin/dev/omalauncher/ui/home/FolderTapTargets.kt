package dev.omalauncher.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

internal class FolderTapTargets {
    private data class Target(val owner: Any, val bounds: () -> Rect?, val open: () -> Unit)
    private val targets = LinkedHashMap<String, Target>()

    fun register(key: String, owner: Any, bounds: () -> Rect?, open: () -> Unit) {
        targets[key] = Target(owner, bounds, open)
    }

    fun remove(key: String, owner: Any) {
        if (targets[key]?.owner === owner) targets.remove(key)
    }

    fun openAt(point: Offset, minimumSize: Float, except: String? = null): Boolean {
        val target = targets.entries.asSequence()
            .filter { it.key != except }
            .mapNotNull { (_, target) ->
                val rect = target.bounds()?.takeIf { it.width > 0f && it.height > 0f } ?: return@mapNotNull null
                val halfWidth = maxOf(rect.width, minimumSize) / 2f
                val halfHeight = maxOf(rect.height, minimumSize) / 2f
                val hit = Rect(rect.center - Offset(halfWidth, halfHeight), rect.center + Offset(halfWidth, halfHeight))
                if (hit.contains(point)) target to (rect.center - point).getDistanceSquared() else null
            }
            .minByOrNull { it.second }?.first ?: return false
        target.open()
        return true
    }
}

internal val LocalFolderTapTargets = compositionLocalOf<FolderTapTargets?> { null }

@Composable
internal fun folderTapTarget(key: String, targets: FolderTapTargets?, open: () -> Unit): Modifier {
    val owner = remember(key, targets) { Any() }
    val coords = remember(owner) { arrayOfNulls<LayoutCoordinates>(1) }
    val latestOpen by rememberUpdatedState(open)
    DisposableEffect(key, owner, targets) {
        onDispose { targets?.remove(key, owner) }
    }
    return Modifier.onGloballyPositioned {
        coords[0] = it
        targets?.register(
            key, owner,
            bounds = { coords[0]?.takeIf { current -> current.isAttached }?.boundsInRoot() },
            open = { latestOpen() },
        )
    }
}
