package dev.omalauncher.overlay

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.RemoteException
import android.util.Log
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.libraries.launcherclient.ILauncherOverlay
import com.google.android.libraries.launcherclient.ILauncherOverlayCallback

const val OVERLAY_STATUS_ATTACHED = 1
private const val CLIENT_OPTIONS_ENABLE_OVERLAY = 1
private const val ACTIVITY_STATE_STARTED = 1
private const val ACTIVITY_STATE_RESUMED = 2
private const val OVERLAY_FLAG_ANIMATE = 1
private const val TAG = "OverlayClient"

sealed interface OverlayStatus {
    data object Disabled : OverlayStatus

    data object NoProvider : OverlayStatus

    data class Connecting(val provider: OverlayProvider) : OverlayStatus

    data class Connected(val provider: OverlayProvider) : OverlayStatus

    data class RejectedByProvider(val provider: OverlayProvider) : OverlayStatus
}

data class OverlayThemeHints(
    val backgroundColor: Int,
    val secondaryColor: Int,
    val dark: Boolean,
)

data class OverlayStateSnapshot(
    val status: OverlayStatus = OverlayStatus.Disabled,
    val progress: Float = 0f,
    val open: Boolean = false,
    val scrolling: Boolean = false,
    val everConnectedInSession: Boolean = false,
) {
    val canScroll: Boolean
        get() = status is OverlayStatus.Connected

    val googleFallback: Boolean
        get() = status is OverlayStatus.RejectedByProvider && isGoogleAppProvider(status.provider.packageName)

    fun opensGoogle(distance: Float) = googleFallback && distance >= 0.4f

    val active: Boolean
        get() = open || progress > 0.01f
}

sealed interface OverlayEvent {
    data object Disable : OverlayEvent

    data object NoProviderFound : OverlayEvent

    data class BindStarted(val provider: OverlayProvider) : OverlayEvent

    data class BindFailed(val provider: OverlayProvider) : OverlayEvent

    data class NullBinding(val provider: OverlayProvider) : OverlayEvent

    data class ServiceStatusChanged(val statusFlags: Int) : OverlayEvent

    data class ScrollUpdated(val progress: Float) : OverlayEvent

    data object LocalScrollStarted : OverlayEvent

    data class LocalScrollMoved(val progress: Float) : OverlayEvent

    data object LocalScrollEnded : OverlayEvent

    data object Disconnected : OverlayEvent

    data object RemoteError : OverlayEvent
}

fun reduceOverlayState(
    current: OverlayStateSnapshot,
    event: OverlayEvent,
): OverlayStateSnapshot =
    when (event) {
        OverlayEvent.Disable -> OverlayStateSnapshot(status = OverlayStatus.Disabled)
        OverlayEvent.NoProviderFound -> OverlayStateSnapshot(status = OverlayStatus.NoProvider)
        is OverlayEvent.BindStarted ->
            OverlayStateSnapshot(
                status = OverlayStatus.Connecting(event.provider),
                everConnectedInSession = false,
            )
        is OverlayEvent.BindFailed ->
            OverlayStateSnapshot(
                status = OverlayStatus.RejectedByProvider(event.provider),
                everConnectedInSession = false,
            )
        is OverlayEvent.NullBinding ->
            OverlayStateSnapshot(
                status = OverlayStatus.RejectedByProvider(event.provider),
                everConnectedInSession = false,
            )
        is OverlayEvent.ServiceStatusChanged -> {
            val provider = current.status.providerOrNull() ?: return current
            val attached = (event.statusFlags and OVERLAY_STATUS_ATTACHED) != 0
            if (attached) {
                current.copy(
                    status = OverlayStatus.Connected(provider),
                    everConnectedInSession = true,
                )
            } else {
                OverlayStateSnapshot(
                    status = OverlayStatus.RejectedByProvider(provider),
                    progress = 0f,
                    open = false,
                    scrolling = false,
                    everConnectedInSession = current.everConnectedInSession,
                )
            }
        }
        is OverlayEvent.ScrollUpdated -> {
            if (!current.canScroll) return current
            val clamped = event.progress.coerceIn(0f, 1f)
            val open =
                when {
                    clamped >= 1f -> true
                    clamped <= 0f -> false
                    else -> current.open
                }
            current.copy(progress = clamped, open = open)
        }
        OverlayEvent.LocalScrollStarted ->
            if (current.canScroll) current.copy(scrolling = true) else current
        is OverlayEvent.LocalScrollMoved -> {
            if (!current.canScroll) return current
            val clamped = event.progress.coerceIn(0f, 1f)
            current.copy(progress = clamped, scrolling = true)
        }
        OverlayEvent.LocalScrollEnded ->
            current.copy(scrolling = false)
        OverlayEvent.Disconnected, OverlayEvent.RemoteError -> {
            val provider = current.status.providerOrNull()
            val nextStatus =
                when {
                    provider == null -> current.status
                    !current.everConnectedInSession -> OverlayStatus.RejectedByProvider(provider)
                    else -> OverlayStatus.Connecting(provider)
                }
            OverlayStateSnapshot(
                status = nextStatus,
                progress = 0f,
                open = false,
                scrolling = false,
                everConnectedInSession = current.everConnectedInSession,
            )
        }
    }

private fun OverlayStatus.providerOrNull(): OverlayProvider? =
    when (this) {
        is OverlayStatus.Connecting -> provider
        is OverlayStatus.Connected -> provider
        is OverlayStatus.RejectedByProvider -> provider
        OverlayStatus.Disabled, OverlayStatus.NoProvider -> null
    }

class OverlayDiagnostics(private val debugBuild: Boolean) {
    var status by mutableStateOf<OverlayStatus>(OverlayStatus.Disabled)
        internal set

    var providers by mutableStateOf<List<OverlayProvider>>(emptyList())
        internal set

    fun refreshProviders(context: Context): List<OverlayProvider> {
        val found = queryOverlayProviders(context, debugBuild)
        providers = found
        return found
    }

    fun updateProviders(found: List<OverlayProvider>) {
        providers = found
    }
}

class OverlayClient(
    private val activity: Activity,
    private val diagnostics: OverlayDiagnostics,
    private val debugBuild: Boolean,
    private val onStateChanged: (OverlayStateSnapshot) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var snapshot = OverlayStateSnapshot()
    private var setting = LEFT_FEED_OFF
    private var activeProvider: OverlayProvider? = null
    private var themeHints = OverlayThemeHints(backgroundColor = 0xFF1A1B26.toInt(), secondaryColor = 0xFF24283B.toInt(), dark = true)
    private var windowAttrs: WindowManager.LayoutParams? = null
    private var activityState = 0
    private var overlay: ILauncherOverlay? = null
    private var bound = false
    private var destroyed = false
    private var unregisterPackages: (() -> Unit)? = null

    private val connectTimeout = Runnable {
        val pending = snapshot.status as? OverlayStatus.Connecting ?: return@Runnable
        if (!destroyed) dispatch(OverlayEvent.BindFailed(pending.provider))
    }
    private var googleSwipe = false

    private val callback =
        object : ILauncherOverlayCallback.Stub() {
            override fun overlayScrollChanged(progress: Float) {
                mainHandler.post {
                    if (!destroyed) dispatch(OverlayEvent.ScrollUpdated(progress))
                }
            }

            override fun overlayStatusChanged(status: Int) {
                mainHandler.post {
                    if (!destroyed) dispatch(OverlayEvent.ServiceStatusChanged(status))
                }
            }
        }

    private val connection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                service: IBinder?,
            ) {
                if (destroyed) return
                val remote = ILauncherOverlay.Stub.asInterface(service)
                if (remote == null) {
                    activeProvider?.let { dispatch(OverlayEvent.NullBinding(it)) }
                    return
                }
                overlay = remote
                attachWindowIfReady()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                overlay = null
                if (!destroyed) dispatch(OverlayEvent.Disconnected)
            }

            override fun onBindingDied(name: ComponentName?) {
                overlay = null
                unbindServiceLocked()
                if (!destroyed) dispatch(OverlayEvent.Disconnected)
            }

            override fun onNullBinding(name: ComponentName?) {
                overlay = null
                unbindServiceLocked()
                if (!destroyed) activeProvider?.let { dispatch(OverlayEvent.NullBinding(it)) }
            }
        }

    init {
        unregisterPackages =
            registerOverlayPackageChanges(activity) {
                mainHandler.post {
                    if (!destroyed) rebindIfNeeded(force = true)
                }
            }
    }

    val state: OverlayStateSnapshot
        get() = snapshot

    fun configure(nextSetting: String) {
        if (destroyed) return
        val changed = setting != nextSetting
        setting = nextSetting
        rebindIfNeeded(force = changed)
    }

    fun updateTheme(hints: OverlayThemeHints) {
        if (destroyed || themeHints == hints) return
        themeHints = hints
        attachWindowIfReady()
    }

    fun onAttachedToWindow() {
        if (destroyed) return
        windowAttrs = activity.window?.attributes
        attachWindowIfReady()
    }

    fun onDetachedFromWindow() {
        if (destroyed) return
        detachWindow(activity.isChangingConfigurations)
        windowAttrs = null
    }

    fun onWindowAttributesChanged(attrs: WindowManager.LayoutParams?) {
        if (destroyed) return
        windowAttrs = attrs
        attachWindowIfReady()
    }

    fun onStart() {
        if (destroyed) return
        activityState = activityState or ACTIVITY_STATE_STARTED
        pushActivityState()
        if (activeProvider != null && !bound && snapshot.status !is OverlayStatus.RejectedByProvider) {
            rebindIfNeeded(force = false)
        }
    }

    fun onResume() {
        if (destroyed) return
        activityState = activityState or ACTIVITY_STATE_RESUMED
        pushActivityState()
    }

    fun onPause() {
        if (destroyed) return
        activityState = activityState and ACTIVITY_STATE_RESUMED.inv()
        pushActivityState()
    }

    fun onStop() {
        if (destroyed) return
        activityState = activityState and ACTIVITY_STATE_STARTED.inv()
        pushActivityState()
    }

    fun onDestroy() {
        if (destroyed) return
        destroyed = true
        unregisterPackages?.invoke()
        unregisterPackages = null
        detachWindow(activity.isChangingConfigurations)
        unbindServiceLocked()
        overlay = null
        activeProvider = null
        dispatch(OverlayEvent.Disable)
    }

    fun startScroll() {
        googleSwipe = snapshot.googleFallback
        if (destroyed || !snapshot.canScroll) return
        dispatch(OverlayEvent.LocalScrollStarted)
        safeRemoteCall("startScroll") { it.startScroll() }
    }

    fun onScroll(progress: Float) {
        if (destroyed || !snapshot.canScroll) return
        val clamped = progress.coerceIn(0f, 1f)
        dispatch(OverlayEvent.LocalScrollMoved(clamped))
        safeRemoteCall("onScroll") { it.onScroll(clamped) }
    }

    fun endScroll(distance: Float) {
        if (!destroyed && googleSwipe && snapshot.opensGoogle(distance)) {
            googleSwipe = false
            val intent = activity.packageManager.getLaunchIntentForPackage(GOOGLE_APP_PACKAGE)
            if (intent == null || runCatching { activity.startActivity(intent) }.isFailure) {
                dispatch(OverlayEvent.NoProviderFound)
            }
            return
        }
        if (destroyed || !snapshot.canScroll) return
        dispatch(OverlayEvent.LocalScrollEnded)
        safeRemoteCall("endScroll") { it.endScroll() }
    }

    fun openOverlay(animate: Boolean = true) {
        if (destroyed || !snapshot.canScroll) return
        val flags = if (animate) OVERLAY_FLAG_ANIMATE else 0
        safeRemoteCall("openOverlay") { it.openOverlay(flags) }
    }

    fun closeOverlay(animate: Boolean = true) {
        if (destroyed || overlay == null) return
        val flags = if (animate) OVERLAY_FLAG_ANIMATE else 0
        safeRemoteCall("closeOverlay") { it.closeOverlay(flags) }
    }

    private fun rebindIfNeeded(force: Boolean) {
        val installed = diagnostics.refreshProviders(activity)
        val normalized = setting.trim()
        if (normalized.isEmpty() || normalized == LEFT_FEED_OFF) {
            disconnectCurrent()
            dispatch(OverlayEvent.Disable)
            return
        }
        val selected = selectOverlayProvider(normalized, installed, debugBuild)
        if (selected == null) {
            disconnectCurrent()
            dispatch(OverlayEvent.NoProviderFound)
            return
        }
        if (!force && activeProvider?.packageName == selected.packageName && bound) return
        disconnectCurrent()
        activeProvider = selected
        dispatch(OverlayEvent.BindStarted(selected))
        val intent =
            Intent(ACTION_WINDOW_OVERLAY)
                .setPackage(selected.packageName)
                .setData(Uri.parse(overlayBindUri(activity.packageName, Process.myUid())))
        val ok =
            runCatching {
                activity.bindService(intent, connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
            }.onFailure {
                Log.w(TAG, "bindService failed for ${selected.packageName}", it)
            }.getOrDefault(false)
        bound = ok
        if (!ok) {
            unbindServiceLocked()
            dispatch(OverlayEvent.BindFailed(selected))
        }
    }

    private fun disconnectCurrent() {
        detachWindow(isChangingConfigurations = false)
        unbindServiceLocked()
        overlay = null
        activeProvider = null
    }

    private fun unbindServiceLocked() {
        if (!bound) return
        bound = false
        runCatching { activity.unbindService(connection) }
    }

    private fun attachWindowIfReady() {
        val remote = overlay ?: return
        val attrs = windowAttrs ?: activity.window?.attributes ?: return
        windowAttrs = attrs
        val params =
            Bundle().apply {
                putParcelable("layout_params", attrs)
                putParcelable("configuration", activity.resources.configuration)
                putInt("client_options", CLIENT_OPTIONS_ENABLE_OVERLAY)
                putInt("background_color_hint", themeHints.backgroundColor)
                putInt("background_secondary_color_hint", themeHints.secondaryColor)
                putBoolean("is_background_dark", themeHints.dark)
                @Suppress("DEPRECATION")
                putInt(
                    "system_ui_visibility",
                    if (themeHints.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR,
                )
            }
        safeRemoteCall("windowAttached2") {
            try {
                it.windowAttached2(params, callback)
            } catch (_: AbstractMethodError) {
                it.windowAttached(attrs, callback, CLIENT_OPTIONS_ENABLE_OVERLAY)
            } catch (_: NoSuchMethodError) {
                it.windowAttached(attrs, callback, CLIENT_OPTIONS_ENABLE_OVERLAY)
            } catch (_: RemoteException) {
                it.windowAttached(attrs, callback, CLIENT_OPTIONS_ENABLE_OVERLAY)
            }
        }
        pushActivityState()
    }

    private fun detachWindow(isChangingConfigurations: Boolean) {
        val remote = overlay ?: return
        runCatching { remote.windowDetached(isChangingConfigurations) }
    }

    private fun pushActivityState() {
        val remote = overlay ?: return
        safeRemoteCall("setActivityState") {
            try {
                it.setActivityState(activityState)
            } catch (_: AbstractMethodError) {
                if ((activityState and ACTIVITY_STATE_RESUMED) != 0) it.onResume() else it.onPause()
            } catch (_: NoSuchMethodError) {
                if ((activityState and ACTIVITY_STATE_RESUMED) != 0) it.onResume() else it.onPause()
            }
        }
    }

    private fun safeRemoteCall(
        operation: String,
        call: (ILauncherOverlay) -> Unit,
    ) {
        val remote = overlay ?: return
        try {
            call(remote)
        } catch (e: DeadObjectException) {
            Log.w(TAG, "$operation failed: remote binder died", e)
            overlay = null
            dispatch(OverlayEvent.RemoteError)
        } catch (e: RemoteException) {
            Log.w(TAG, "$operation failed: remote exception", e)
            dispatch(OverlayEvent.RemoteError)
        } catch (e: SecurityException) {
            Log.w(TAG, "$operation failed: security exception", e)
            dispatch(OverlayEvent.RemoteError)
        } catch (e: RuntimeException) {
            Log.w(TAG, "$operation failed: runtime exception", e)
            dispatch(OverlayEvent.RemoteError)
        }
    }

    private fun dispatch(event: OverlayEvent) {
        val next = reduceOverlayState(snapshot, event)
        if (next.status != snapshot.status || event is OverlayEvent.BindStarted) {
            mainHandler.removeCallbacks(connectTimeout)
            if (next.status is OverlayStatus.Connecting) mainHandler.postDelayed(connectTimeout, 8_000L)
            googleSwipe = false
        }
        if (next == snapshot && diagnostics.status == next.status) return
        snapshot = next
        diagnostics.status = next.status
        onStateChanged(next)
    }
}
