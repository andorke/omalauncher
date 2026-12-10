package dev.omalauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Context
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.editWidgetCommand
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import dev.omalauncher.ui.BelowAnchorEnd
import dev.omalauncher.ui.ChoicePopup
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card

/** Kept in style.toml, so agents can set them too. */
class Gestures(
    internal val context: Context,
    private val style: StyleStore,
) {
    var swipeUp: String
        get() = LauncherStyle.style[Style.SWIPE_UP]
        set(choice) = style.update { it.with(Style.SWIPE_UP, choice) }

    var swipeDown: String
        get() = LauncherStyle.style[Style.SWIPE_DOWN]
        set(choice) = style.update { it.with(Style.SWIPE_DOWN, choice) }

    init {
        // Launchers before style.toml kept swipe up in preferences; moved over once, and left there for a downgrade.
        val prefs = LauncherData.prefs(context)
        if (!prefs.getBoolean(MOVED, false)) {
            if (prefs.getString(OLD_SWIPE_UP, null) == NONE) swipeUp = NONE
            prefs.edit().putBoolean(MOVED, true).apply()
        }
    }

    companion object {
        const val NONE = "none"
        const val NOTIFICATIONS = "notifications"
        private const val OLD_SWIPE_UP = "gesture_swipe_up"
        private const val MOVED = "gestures_in_style"
    }
}

sealed interface SwipeDownTarget {
    data object None : SwipeDownTarget

    data object Notifications : SwipeDownTarget

    data class Panel(
        val fileName: String,
    ) : SwipeDownTarget
}

internal fun Runtime.swipeDownTarget(): SwipeDownTarget =
    when (val choice = gestures.swipeDown) {
        Gestures.NONE -> SwipeDownTarget.None
        Gestures.NOTIFICATIONS -> SwipeDownTarget.Notifications
        else -> panelOf(choice)?.let(SwipeDownTarget::Panel) ?: SwipeDownTarget.None
    }

internal fun Runtime.panelOf(choice: String) =
    choice.takeIf { it != Gestures.NONE && it != Gestures.NOTIFICATIONS }?.takeIf { widgets.panelInstance(it) != null }

internal fun Runtime.gestureLabel(choice: String) =
    when (choice) {
        Gestures.NONE -> gestures.context.getString(R.string.gestures_nothing)
        Gestures.NOTIFICATIONS -> gestures.context.getString(R.string.gestures_notifications)
        else -> widgets.panels().firstOrNull { it.file.name == choice }?.name ?: choice.removeSuffix(".owl")
    }

internal fun Runtime.gestureProblems(): List<Pair<String, List<String>>> {
    val context = gestures.context
    val drawer =
        widgets.drawerPanel()?.let { if (it == WidgetEngine.STOCK_DRAWER) context.getString(R.string.gestures_stock_drawer) else gestureLabel(it) }
            ?: context.getString(R.string.gestures_nothing)
    val drawerShows = context.getString(R.string.gestures_drawer_shows, drawer)
    val meanwhile =
        linkedMapOf(gestures.swipeUp to drawerShows, WidgetEngine.DRAWER to drawerShows) +
            (gestures.swipeDown to context.getString(R.string.gestures_swipe_down_nothing))
    val panels =
        meanwhile.mapNotNull { (choice, what) ->
            val spec = widgets.panels().firstOrNull { it.file.name == choice && it.error != null } ?: return@mapNotNull null
            spec.file.name to listOf(context.getString(R.string.gestures_until_fixed, what, spec.error!!.lineSequence().first()))
        }
    val keys = widgets.specs.firstOrNull { it.file.name == WidgetEngine.KEYBAR && it.error != null }?.let { it.file.name to listOf(context.getString(R.string.gestures_keybar_until_fixed, it.error!!.lineSequence().first())) }
    val strip =
        widgets.specs.firstOrNull { it.file.name == WidgetEngine.STRIP && it.error != null && LauncherStyle.recentApps }
            ?.let { it.file.name to listOf(context.getString(R.string.gestures_strip_until_fixed, it.error!!.lineSequence().first())) }
    return panels + listOfNotNull(keys, strip)
}

@Composable
internal fun Modifier.drawerSwipe(state: LauncherState): Modifier {
    val fling = with(LocalDensity.current) { 420.dp.toPx() }
    return draggable(
        orientation = Orientation.Vertical,
        state = rememberDraggableState { dy -> state.dragDrawerBy(dy) },
        onDragStopped = { velocity -> state.settleDrawer(velocity, fling) },
    )
}

private sealed interface HomeDragState {
    data object Undecided : HomeDragState

    data object Drawer : HomeDragState

    data class PullPanel(
        val name: String,
    ) : HomeDragState

    data class NotificationShade(
        var distancePx: Float = 0f,
        var triggered: Boolean = false,
    ) : HomeDragState

    data object Ignored : HomeDragState
}

private class DragTrack {
    var state: HomeDragState = HomeDragState.Undecided
}

@Composable
internal fun Modifier.homeSwipe(
    runtime: Runtime,
    state: LauncherState,
    enabled: Boolean = true,
): Modifier {
    val gestures = runtime.gestures
    val haptics = LocalHapticFeedback.current
    val drags = gestures.swipeUp != Gestures.NONE || gestures.swipeDown != Gestures.NONE || state.drawerShown
    val density = LocalDensity.current
    val screenHeight = with(density) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val shadeDistancePx = with(density) { 44.dp.toPx() }
    val shadeFlingPx = with(density) { 850.dp.toPx() }
    val drawerFlingPx = with(density) { 420.dp.toPx() }
    val drag = remember { DragTrack() }
    // Compose drops a drag under way when its handler is replaced.
    return draggable(
        orientation = Orientation.Vertical,
        enabled = enabled && drags,
        state =
            rememberDraggableState { dy ->
                if (state.folders.hasOpen) {
                    drag.state = HomeDragState.Ignored
                    return@rememberDraggableState
                }
                if (drag.state == HomeDragState.Undecided && dy != 0f) {
                    drag.state =
                        when {
                            state.drawerProgress > 0f -> HomeDragState.Drawer
                            dy < 0f && gestures.swipeUp != Gestures.NONE -> HomeDragState.Drawer
                            dy > 0f ->
                                when (val target = runtime.swipeDownTarget()) {
                                    SwipeDownTarget.Notifications -> HomeDragState.NotificationShade()
                                    is SwipeDownTarget.Panel -> {
                                        state.pulled = target.fileName
                                        HomeDragState.PullPanel(target.fileName)
                                    }
                                    SwipeDownTarget.None -> HomeDragState.Ignored
                                }
                            else -> HomeDragState.Ignored
                        }
                }
                when (val current = drag.state) {
                    HomeDragState.Drawer -> state.dragDrawerBy(dy)
                    is HomeDragState.PullPanel -> state.pullBy(dy / screenHeight)
                    is HomeDragState.NotificationShade -> {
                        current.distancePx = (current.distancePx + dy).coerceAtLeast(0f)
                        if (!current.triggered && current.distancePx >= shadeDistancePx) {
                            current.triggered = true
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            runtime.expandNotificationShade()
                        }
                    }
                    HomeDragState.Undecided, HomeDragState.Ignored -> {}
                }
            },
        onDragStarted = {
            if (state.folders.hasOpen) {
                drag.state = HomeDragState.Ignored
            } else {
                drag.state = HomeDragState.Undecided
                state.startPull()
            }
        },
        onDragStopped = { velocity ->
            when (val current = drag.state) {
                HomeDragState.Drawer -> state.settleDrawer(velocity, drawerFlingPx)
                is HomeDragState.PullPanel -> state.settlePull(velocity)
                is HomeDragState.NotificationShade -> {
                    if (!current.triggered && velocity >= shadeFlingPx) {
                        current.triggered = true
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        runtime.expandNotificationShade()
                    }
                }
                HomeDragState.Undecided, HomeDragState.Ignored -> {}
            }
            drag.state = HomeDragState.Undecided
        },
    )
}

@Composable
internal fun Modifier.pullSwipe(state: LauncherState): Modifier {
    val screenHeight = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val pushToClose =
        remember(state, screenHeight) {
            object : NestedScrollConnection {
                override fun onPreScroll(
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput || available.y <= 0f || state.pull.value >= 1f) return Offset.Zero
                    state.pullBy(available.y / screenHeight)
                    return Offset(0f, available.y)
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput || available.y >= 0f) return Offset.Zero
                    if (state.pull.value >= 1f) state.startPull()
                    state.pullBy(available.y / screenHeight)
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (state.pull.value >= 1f) return Velocity.Zero
                    state.settlePull(available.y)
                    return available
                }
            }
        }
    return nestedScroll(pushToClose).draggable(
        orientation = Orientation.Vertical,
        state = rememberDraggableState { dy -> state.pullBy(dy / screenHeight) },
        onDragStarted = { state.startPull() },
        onDragStopped = { velocity -> state.settlePull(velocity) },
    )
}

@Composable
fun GesturesScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
) {
    val gestures = runtime.gestures
    val panels = runtime.widgets.panels().map { it.file.name to if (it.program == null) stringResource(R.string.gestures_has_errors, it.name) else it.name }
    val nothing = Gestures.NONE to stringResource(R.string.gestures_nothing)
    val notifications = Gestures.NOTIFICATIONS to stringResource(R.string.gestures_notifications)
    OverlayPanel(stringResource(R.string.gestures_title), onDismiss, contentWidth = ReadingWidth) {
        GestureRow(stringResource(R.string.gestures_swipe_up), panels + listOf(nothing), gestures.swipeUp) { gestures.swipeUp = it }
        EditPanel(runtime, gestures.swipeUp, onAgent)
        Spacer(Modifier.height(8.dp))
        GestureRow(stringResource(R.string.gestures_swipe_down), listOf(notifications, nothing) + panels, gestures.swipeDown) { gestures.swipeDown = it }
        EditPanel(runtime, gestures.swipeDown, onAgent)
        BasicText(
            stringResource(R.string.gestures_hint),
            Modifier.padding(top = 12.dp, start = 14.dp, end = 14.dp),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
    }
}

@Composable
private fun EditPanel(
    runtime: Runtime,
    choice: String,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
) {
    EditFile(runtime.widgets.panels().firstOrNull { it.file.name == choice } ?: return, onAgent)
}

@Composable
private fun EditFile(
    spec: WidgetSpec,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
) {
    Row(
        Modifier
            .padding(start = 6.dp, top = 2.dp)
            .fillMaxWidth()
            .clickable { onAgent("Edit ${spec.name}") { editWidgetCommand(it, spec) } }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText("[ ${stringResource(R.string.gestures_edit)} ]", Modifier.padding(end = 8.dp), style = Mono.copy(color = Palette.accent))
        BasicText(spec.file.name, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
}

@Composable
private fun GestureRow(
    label: String,
    choices: List<Pair<String, String>>,
    current: String,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val picked = choices.firstOrNull { it.first == current } ?: (current to stringResource(R.string.gestures_missing, current))
    Row(
        Modifier.card(onClick = { open = !open }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(label, Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText(picked.second, style = Mono.copy(color = Palette.accent, fontSize = TextSize.Item))
                Symbol(if (open) Glyph.ChevronUp else Glyph.ChevronDown, Palette.muted, Modifier.padding(start = 4.dp))
            }
            if (open) {
                ChoicePopup(choices, picked, BelowAnchorEnd, onDismiss = { open = false }, onPick = { onPick(it.first) }, label = { it.second })
            }
        }
    }
}

