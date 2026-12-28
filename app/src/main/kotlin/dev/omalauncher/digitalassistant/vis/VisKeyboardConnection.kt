package dev.omalauncher.digitalassistant.vis

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

object VisKeyboardPolicy {
    const val HIDE_TIMEOUT_MILLIS = 600L

    fun layoutInset(bottom: Int, source: Int, target: Int): Int =
        if (bottom == target) bottom else maxOf(bottom, source, target)

    fun imeHidden(imeBottomPx: Int, targetBottomPx: Int): Boolean =
        imeBottomPx == 0 && targetBottomPx == 0
}

@OptIn(ExperimentalLayoutApi::class)
internal fun imeHidden(
    ime: WindowInsets,
    target: WindowInsets,
    density: Density,
): Boolean = VisKeyboardPolicy.imeHidden(ime.getBottom(density), target.getBottom(density))

@Composable
internal fun VisKeyboardConnection(
    requested: Boolean,
    connect: (Boolean) -> Unit,
    hide: () -> Unit,
    hidden: () -> Boolean,
    hideTimeoutMillis: Long = VisKeyboardPolicy.HIDE_TIMEOUT_MILLIS,
): Boolean {
    var connected by remember { mutableStateOf(false) }
    val currentConnect by rememberUpdatedState(connect)
    DisposableEffect(Unit) {
        onDispose {
            if (connected) currentConnect(false)
        }
    }
    LaunchedEffect(requested) {
        if (requested) {
            connect(true)
            connected = true
        } else if (connected) {
            hide()
            withTimeoutOrNull(hideTimeoutMillis) {
                snapshotFlow(hidden).first { it }
            }
            connect(false)
            connected = false
        }
    }
    return requested || connected
}
