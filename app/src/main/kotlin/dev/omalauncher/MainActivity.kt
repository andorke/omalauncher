package dev.omalauncher

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.role.RoleManager
import android.content.Intent
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.toArgb
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.ui.BrowserPages
import dev.omalauncher.ui.ImagePicker
import dev.omalauncher.ui.WidgetAsks
import dev.omalauncher.ui.Palette
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.KeyIndicated
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.keyPressed
import dev.omalauncher.ui.keysFocused
import dev.omalauncher.ui.keysStartAgain
import dev.omalauncher.ui.movesFocus
import dev.omalauncher.ui.home.panelOf
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.SystemBarsEffect
import dev.omalauncher.ui.applySystemBars
import dev.omalauncher.ui.isAnimatorScaleZero
import dev.omalauncher.ui.showStatusBar
import dev.omalauncher.ui.home.LauncherRoot
import dev.omalauncher.ui.home.LauncherState
import dev.omalauncher.ui.home.PromptRequest
import dev.omalauncher.widgets.market.Share
import dev.omalauncher.overlay.OverlayClient
import dev.omalauncher.overlay.OverlayThemeHints
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.system.AppLanguage

class MainActivity : ComponentActivity() {
    private val runtime get() = (application as App).runtime
    private val state = LauncherState()
    private val imagePicker = ImagePicker(this) { runtime }
    private val asks = WidgetAsks(this)
    private var overlayClient: OverlayClient? = null
    private var reduceMotion by mutableStateOf(false)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // While a backup or device transfer runs, Android gives the process a plain Application, and Home starts this activity in it anyway.
        if (application !is App) {
            finish()
            return
        }
        Palette.refreshSystemConfig(this)
        reduceMotion = isAnimatorScaleZero(this)
        applySystemBars(this, Palette.effectiveIsLight)
        runtime.start()
        intent.getStringExtra("dev.omalauncher.DECK_TRANSFER")?.let { runtime.agentHub.acceptDeckTransfer(it) }
        runtime.nativeWidgets.recover(savedInstanceState != null)
        val client =
            OverlayClient(this, runtime.overlay, BuildConfig.DEBUG) { snap ->
                state.overlayProgress = snap.progress
                state.overlayOpen = snap.open
                state.overlayAvailable = snap.canScroll
            }
        overlayClient = client
        state.onOverlayScrollStart = client::startScroll
        state.onOverlayScroll = client::onScroll
        state.onOverlayScrollEnd = client::endScroll
        state.onOverlayClose = client::closeOverlay
        state.onSettings = { page, homePage ->
            overlayClient?.closeOverlay(animate = false)
            runtime.openSettings(page, homePage)
        }
        setContent {
            CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                KeyIndicated { LauncherDirection { LauncherRoot(runtime, state) } }
            }
            val leftFeed = LauncherStyle.leftFeed
            LaunchedEffect(leftFeed) { overlayClient?.configure(leftFeed) }
            val effectiveLight = Palette.effectiveIsLight
            val isNothing = LauncherStyle.isNothing
            LaunchedEffect(isNothing, effectiveLight, runtime.themes.loaded) {
                if (isNothing && runtime.themes.loaded) runtime.themes.syncNothingPolarity(effectiveLight)
            }
            val overlayTheme = OverlayThemeHints(Palette.background.toArgb(), Palette.surface.toArgb(), !effectiveLight)
            LaunchedEffect(overlayTheme, Palette.systemPaletteEpoch) { overlayClient?.updateTheme(overlayTheme) }
            val nativeAttempt = runtime.widgets.nativeStore.pending
            val nativeCatalog = runtime.nativeWidgets.catalog
            LaunchedEffect(runtime.androidApps.apps.toList(), runtime.androidApps.pausedProfiles) { nativeCatalog.refresh() }
            val nativeRecords = runtime.widgets.nativeStore.entries.toList()
            LaunchedEffect(nativeRecords, nativeCatalog.revision) {
                runtime.nativeWidgets.refreshBindings(nativeRecords)
            }
            val nativeGrid = nativeAttempt?.let { runtime.nativeWidgets.grid(it.screen, it.record.provider) }
            LaunchedEffect(nativeAttempt, nativeCatalog.loaded, nativeCatalog.providers, runtime.widgets.loaded, nativeGrid, runtime.nativeWidgets.geometryReady) {
                runtime.nativeWidgets.launch(this@MainActivity)
            }
            SystemBarsEffect(this@MainActivity)
            val fullScreen by remember { derivedStateOf { state.fullScreen && runtime.widgets.openScreen == null } }
            val statusBar = LauncherStyle.style[Style.STATUS_BAR_SHOWN] && !fullScreen
            LaunchedEffect(statusBar) { showStatusBar(this@MainActivity, statusBar) }
        }
        handleDebugExec(intent)
        handleSharedWidget(intent)
        handleHomePrompt(intent)
        lifecycleScope.launch {
            snapshotFlow { runtime.launcherReady }.first { it }
            withResumed { requestHomeRole() }
        }
    }

    private fun requestHomeRole() {
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)) return
        val prefs = LauncherData.prefs(this)
        if (prefs.getBoolean("home_role_asked", false)) return
        prefs.edit().putBoolean("home_role_asked", true).apply()
        @Suppress("DEPRECATION")
        startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
    }

    /** Debug builds: `--es exec foot`, or `--es theme kanagawa` (scripts/collage-captures.sh). */
    private fun handleDebugExec(intent: Intent) {
        if (!BuildConfig.DEBUG) return
        if (intent.getBooleanExtra("sync_gigachat", false)) {
            lifecycleScope.launch(Dispatchers.IO) { runtime.gigaChat.applyDebugImportNow() }
        }
        intent.getStringExtra("exec")?.let(runtime::launchApp)
        intent.getStringExtra("theme")?.let { name ->
            lifecycleScope.launch {
                snapshotFlow { runtime.themes.loaded }.first { it }
                runtime.themes.themes.firstOrNull { it.name == name }?.let { runtime.themes.apply(it) }
                    ?: Log.w("debug", "no theme $name")
            }
        }
    }

    /** The store page's "open in Omalauncher" button can't keep a widget link's fragment: it passes the data as the `widget` extra. */
    private fun handleHomePrompt(intent: Intent) {
        val request = runtime.takeHomePrompt(intent) ?: return
        state.closeNow()
        state.editWidgetName = request.widget
        state.promptRequest = if (request.widget == null) PromptRequest.Type else PromptRequest.Listen
    }

    private fun handleSharedWidget(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        val data = intent.data
        val link =
            intent.getStringExtra("widget")
                ?: data?.takeIf { it.host == Share.HOST && it.path.orEmpty().startsWith(Share.PATH) }?.toString()
                ?: return
        state.shared = link
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        overlayClient?.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        overlayClient?.onDetachedFromWindow()
        super.onDetachedFromWindow()
    }

    override fun onWindowAttributesChanged(params: WindowManager.LayoutParams?) {
        super.onWindowAttributesChanged(params)
        overlayClient?.onWindowAttributesChanged(params)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Palette.refreshSystemConfig(this)
        reduceMotion = isAnimatorScaleZero(this)
        overlayClient?.closeOverlay(animate = false)
        overlayClient?.onWindowAttributesChanged(window?.attributes)
    }

    override fun onResume() {
        super.onResume()
        dev.omalauncher.voice.WakeListening.homeVisible(this, true)
        val returningFromAway = away
        away = false
        Palette.refreshSystemConfig(this)
        reduceMotion = isAnimatorScaleZero(this)
        if (returningFromAway) state.triggerHomeReturn()
        overlayClient?.onResume()
        runtime.wm.focus(null)
        runtime.keyboard.imagePicker = imagePicker
        asks.resumed(runtime)
        removeStaleWindowTasks()
        // Android shows pinned shortcuts only to the default home app.
        runtime.androidApps.checkShortcutAccess()
        lifecycleScope.launch { runtime.themes.refreshLiveWallpaper() }
    }

    /** Android's task list goes through the system for each task, a few ms each. */
    private fun removeStaleWindowTasks() {
        lifecycleScope.launch {
            val windows =
                withContext(Dispatchers.IO) {
                    getSystemService(ActivityManager::class.java).appTasks.mapNotNull { task ->
                        val data = runCatching { task.taskInfo?.baseIntent?.data }.getOrNull() ?: return@mapNotNull null
                        if (data.scheme == "omarchy" && data.host == "window") task to data.lastPathSegment else null
                    }
                }
            val stale = windows.filter { (_, handle) -> runtime.wm.windowByHandle(handle) == null }.map { it.first }
            // Android throws on finishing a task that's already gone.
            if (stale.isNotEmpty()) withContext(Dispatchers.IO) { stale.forEach { runCatching { it.finishAndRemoveTask() } } }
        }
    }

    private var away = false

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("dev.omalauncher.DECK_TRANSFER")?.let { runtime.agentHub.acceptDeckTransfer(it) }
        val folderOpen = state.folders.hasVisible
        val overlayWasOpen = state.overlayActive
        val nothingOpen =
            state.drawerProgress == 0f && !overlayWasOpen && state.pulled == null && !state.homeMenuOpen && state.shared == null &&
                state.sharing == null && state.nativeWidgetPicker == null && runtime.widgets.openScreen == null && state.editing == null && !folderOpen
        if (!away && nothingOpen && intent.hasCategory(Intent.CATEGORY_HOME)) state.onHomeAgain()
        if (!away && folderOpen) state.closeFolders()
        if (overlayWasOpen) overlayClient?.closeOverlay(animate = true)
        state.close()
        if (!away) state.closePull()
        state.closeScreens()
        runtime.widgets.openScreen = null
        state.editing = null
        handleDebugExec(intent)
        handleSharedWidget(intent)
        handleHomePrompt(intent)
    }

    // Lint flags super.dispatchKeyEvent: ComponentActivity marks its override @RestrictTo, but Activity's is public API.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) keyPressed(window.decorView)
        if (event.isMetaPressed && event.action == KeyEvent.ACTION_DOWN && shortcut(event.keyCode)) return true
        if (event.keyCode != KeyEvent.KEYCODE_BACK && runtime.terminals.active != null && runtime.keyboard.handle(event)) return true
        if (movesFocus(event.keyCode) && event.action == KeyEvent.ACTION_DOWN) {
            if (keysStartAgain(window.decorView) || !keysFocused(window.decorView) && state.focusHome()) return true
        }
        return super.dispatchKeyEvent(event) || escapeAsBack(event)
    }

    override fun onStart() {
        super.onStart()
        overlayClient?.onStart()
        runtime.nativeWidgets.listening.started(this)
        lifecycleScope.launch { runtime.nativeWidgets.catalog.refresh() }
        runtime.widgets.homeStarted()
        runtime.screenStarted()
        BrowserPages.started(true)
    }

    /** Android sends the lift of keys held as home goes, like Super, elsewhere. */
    override fun onPause() {
        super.onPause()
        dev.omalauncher.voice.WakeListening.homeVisible(this, false)
        overlayClient?.onPause()
        runtime.keyboard.releaseHeld()
        if (runtime.keyboard.imagePicker === imagePicker) runtime.keyboard.imagePicker = null
        asks.paused(runtime)
    }

    override fun onStop() {
        super.onStop()
        overlayClient?.onStop()
        runtime.nativeWidgets.listening.stopped(this)
        away = true
        state.closeNow()
        runtime.usage.settle()
        runtime.widgets.homeStopped()
        runtime.screenStopped()
        BrowserPages.started(false)
    }

    override fun onDestroy() {
        if (application is App) runtime.nativeWidgets.listening.destroyed(this)
        overlayClient?.onDestroy()
        overlayClient = null
        super.onDestroy()
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (application is App && runtime.nativeWidgets.result(requestCode, resultCode, data)) return
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun shortcut(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_ESCAPE -> if (runtime.terminals.active != null) runtime.terminals.deactivate() else return false
            // Android keeps Super+Space (the Assistant on a Pixel) and Super+Enter (Home) for itself.
            KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_SPACE -> state.toggle()
            KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_ENTER -> runtime.terminal(null, "Terminal")
            KeyEvent.KEYCODE_DPAD_DOWN ->
                if (state.pulled != null) {
                    state.closePull()
                } else {
                    state.openPull(runtime.panelOf(runtime.gestures.swipeDown) ?: return false)
                }
            KeyEvent.KEYCODE_A -> state.promptRequest = PromptRequest.Type
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> state.requestedPage = keyCode - KeyEvent.KEYCODE_0
            else -> return false
        }
        return true
    }
}
