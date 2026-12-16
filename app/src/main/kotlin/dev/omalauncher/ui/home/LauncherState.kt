package dev.omalauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.Dispatchers
import dev.omalauncher.Runtime
import dev.omalauncher.ui.settings.SettingsPage

class LauncherState {
    var drawerProgress by mutableFloatStateOf(0f)
        private set
    val drawerShown by derivedStateOf(structuralEqualityPolicy()) { drawerProgress > .01f }
    val drawerBarActive by derivedStateOf(structuralEqualityPolicy()) { drawerInputActive || drawerFullyOpen }
    val drawerFullyOpen by derivedStateOf(structuralEqualityPolicy()) { drawerProgress == 1f && !drawerDragging }
    var drawerDragging by mutableStateOf(false)
        private set
    var drawerInputActive by mutableStateOf(false)
        private set
    var drawerHeightPx by mutableFloatStateOf(1f)

    private var drawerTargetOpen = false
    private var drawerDragStartedOpen = false
    private var drawerAnimation: Job? = null
    private var drawerIme: DrawerIme? = null
    internal val drawerImeBottom get() = drawerIme?.viewportBottom ?: -1

    var onSettings: (SettingsPage, Int) -> Unit = { _, _ -> }

    fun show(page: SettingsPage = SettingsPage.Settings) = onSettings(page, currentPage)

    var sharing by mutableStateOf<dev.omalauncher.widgets.WidgetSpec?>(null)

    var shared by mutableStateOf<String?>(null)

    var homeMenuOpen by mutableStateOf(false)
    var nativeWidgetPicker by mutableStateOf<NativeWidgetPickerRequest?>(null)
    var homeReturnEpoch by mutableIntStateOf(0)
        private set

    fun triggerHomeReturn() {
        homeReturnEpoch++
    }

    var overlayProgress by mutableFloatStateOf(0f)
    var overlayOpen by mutableStateOf(false)
    var overlayAvailable by mutableStateOf(false)
    val overlayActive by derivedStateOf(structuralEqualityPolicy()) { overlayOpen || overlayProgress > 0.01f }

    var onOverlayScrollStart: () -> Unit = {}
    var onOverlayScroll: (Float) -> Unit = {}
    var onOverlayScrollEnd: (Float) -> Unit = {}
    var onOverlayClose: (Boolean) -> Unit = {}

    fun closeOverlay(animate: Boolean = true) = onOverlayClose(animate)

    val homeCovered by derivedStateOf(structuralEqualityPolicy()) {
        drawerProgress > 0.99f || overlayOpen || shared != null || sharing != null || nativeWidgetPicker != null
    }

    fun closeScreens() {
        homeMenuOpen = false
        nativeWidgetPicker = null
        shared = null
        sharing = null
    }

    var editing by mutableStateOf<String?>(null)

    val homeEntry = FocusRequester()

    val stripEntry = FocusRequester()

    fun focusHome() = drawerProgress == 0f && !overlayActive && pulled == null && !homeMenuOpen && nativeWidgetPicker == null && homeEntry.requestFocus()

    var wallpaperOffset by mutableFloatStateOf(0.5f)

    var barHeight by mutableIntStateOf(0)

    var faceShowing by mutableStateOf(false)

    var barShift by mutableStateOf<() -> Float>({ 0f })

    var homePageCount by mutableIntStateOf(1)

    var homePagePosition by mutableStateOf<() -> Float>({ 0f })

    var statusBarAway by mutableStateOf(false)

    val fullScreen: Boolean
        get() = statusBarAway && !drawerShown && !overlayActive && !homeMenuOpen && nativeWidgetPicker == null && shared == null && sharing == null

    var currentPage by mutableStateOf(1)

    var query by mutableStateOf("")

    var promptFocused by mutableStateOf(false)

    var agentDeckActive by mutableStateOf(false)

    internal var editWidgetName by mutableStateOf<String?>(null)

    var promptRequest by mutableStateOf<PromptRequest?>(null)

    internal var pageRequest by mutableStateOf<PinLocation?>(null)

    var requestedPage: Int?
        get() = pageRequest?.page
        set(value) { pageRequest = value?.let { PinLocation(it) } }

    var onHomeAgain: () -> Unit = {}

    internal val folders = FolderSession()

    internal val arrange = Arrange()

    fun cancelCarry() {
        val carry = arrange.carry ?: return
        arrange.drop()
        editing = null
        requestedPage = carry.from
    }


    internal val dockFolderBounds = HashMap<String, androidx.compose.ui.geometry.Rect>()

    internal val homeFolderBounds = HashMap<String, androidx.compose.ui.geometry.Rect>()

    internal var gridBridge: HomeGridBridge? = null

    internal var dockTargetFor: (androidx.compose.ui.geometry.Offset, dev.omalauncher.widgets.HomeItem) -> String? = { _, _ -> null }

    internal var dropIntoDock: (dev.omalauncher.widgets.Shortcut, CarrySource, String) -> Unit = { _, _, _ -> }

    internal var removeDockSource: (CarrySource.Dock) -> Boolean = { false }

    fun closeFolders() {
        folders.dismiss()
    }

    /** Compose animations need a composition's frame clock. */
    private var composeScope: CoroutineScope? = null
    private val scope get() = composeScope ?: CoroutineScope(Dispatchers.Main)

    @Composable
    fun bindScope() {
        val s = rememberCoroutineScope()
        val view = LocalView.current
        val ime = remember(view) { DrawerIme(view) }
        SideEffect { composeScope = s }
        DisposableEffect(ime) {
            drawerIme = ime
            onDispose {
                ime.finish(false)
                if (drawerIme === ime) drawerIme = null
            }
        }
    }

    private fun slideDrawer(open: Boolean, initialVelocity: Float = 0f): Job {
        drawerAnimation?.cancel()
        if (open) folders.dismiss()
        drawerTargetOpen = open
        drawerDragging = false
        if (!open && drawerIme?.linked != true) drawerInputActive = false
        if (open && drawerProgress >= 0.72f) drawerInputActive = true
        val target = if (open) 1f else 0f
        val frameScope = composeScope
        return (frameScope ?: scope).launch {
            if (frameScope != null && drawerProgress != target) {
                animate(drawerProgress, target, initialVelocity,
                    spring(stiffness = if (open) Spring.StiffnessMediumLow else Spring.StiffnessMedium)) { progress, _ ->
                    moveDrawer(progress)
                    if (open && !drawerInputActive && progress >= 0.72f) drawerInputActive = true
                }
            }
            moveDrawer(target)
            drawerIme?.finish(open)
            drawerInputActive = open
        }.also { drawerAnimation = it }
    }

    fun open(): Job = slideDrawer(open = true)

    fun close(): Job = slideDrawer(open = false)

    /** Compose animations pause while the launcher is in the background, and could leave an invisible drawer catching touches. */
    fun closeNow(): Job {
        drawerAnimation?.cancel()
        drawerTargetOpen = false
        drawerDragging = false
        drawerProgress = 0f
        drawerIme?.finish(false)
        drawerInputActive = false
        folders.closeImmediately()
        if (composeScope == null && pulled == null && pull.value == 0f) return Job().apply { complete() }
        return scope.launch {
            if (pulled != null && pull.targetValue > 0.5f) {
                pull.snapTo(1f)
            } else {
                pull.snapTo(0f)
                pulled = null
            }
        }
    }

    fun toggle() = if (drawerTargetOpen) close() else open()

    fun dragDrawerBy(dy: Float) {
        val travel = drawerHeightPx.coerceAtLeast(1f)
        if (dy == 0f) return
        if (!drawerDragging) {
            if (dy < 0f && drawerProgress >= 1f || dy > 0f && drawerProgress <= 0f) return
            if (dy < 0f && folders.hasOpen) folders.dismiss()
            drawerAnimation?.cancel()
            drawerDragStartedOpen = drawerTargetOpen || drawerProgress > .7f
            drawerDragging = true
            if (drawerProgress > 0f && dy > 0f) drawerIme?.begin(drawerProgress, travel)
        }
        moveDrawer(drawerProgress - dy / travel)
    }

    private fun moveDrawer(progress: Float) {
        drawerProgress = progress.coerceIn(0f, 1f)
        drawerIme?.follow(drawerProgress)
    }

    fun settleDrawer(velocity: Float, flingThreshold: Float) {
        if (!drawerDragging) return
        val open = drawerSettlesOpen(drawerProgress, drawerDragStartedOpen, velocity, flingThreshold)
        slideDrawer(open, -velocity / drawerHeightPx.coerceAtLeast(1f))
    }

    val pull = Animatable(0f)

    var pulled by mutableStateOf<String?>(null)

    /** A finger lifting can turn a slow drag's last step the other way. */
    private var pullFromOpen = false

    fun startPull() {
        pullFromOpen = pull.targetValue > 0.5f
    }

    fun pullBy(fraction: Float) = scope.launch { pull.snapTo((pull.value + fraction).coerceIn(0f, 1f)) }

    fun settlePull(velocity: Float) {
        val open =
            when {
                velocity > 800f -> true
                velocity < -800f -> false
                pullFromOpen -> pull.value > 0.8f
                else -> pull.value > 0.2f
            }
        if (open) composeScope?.launch { pull.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow)) } else closePull()
    }

    fun openPull(name: String) {
        val compose = composeScope ?: return
        close()
        pulled = name
        compose.launch { pull.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow)) }
    }

    fun closePull() {
        // Read once: composition can start between launching and running, and animating outside it has no frame clock.
        val compose = composeScope
        (compose ?: CoroutineScope(Dispatchers.Main)).launch {
            if (compose != null) pull.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) else pull.snapTo(0f)
            pulled = null
        }
    }

}

internal fun drawerSettlesOpen(progress: Float, startedOpen: Boolean, velocity: Float, flingThreshold: Float): Boolean =
    when {
        velocity < -flingThreshold -> true
        velocity > flingThreshold -> false
        else -> progress >= if (startedOpen) .70f else .24f
    }

fun LauncherState.withAgent(
    runtime: Runtime,
    title: String,
    command: (bin: String) -> String,
) {
    val agent = runtime.agents.default ?: return show(SettingsPage.Agents)
    runtime.terminal(command(agent.bin), title, agent)
}

internal fun dockLeave(progress: Float): Float {
    val t = (progress / 0.45f).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
