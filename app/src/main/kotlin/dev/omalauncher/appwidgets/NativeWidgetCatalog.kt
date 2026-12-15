package dev.omalauncher.appwidgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import android.os.UserManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

data class NativeWidgetProvider(
    val component: String,
    val profile: Long,
    val appName: String,
    val label: String,
    val dimensions: NativeWidgetDimensions,
    val configure: Boolean = false,
    val reconfigurable: Boolean = false,
    val visible: Boolean = true,
) {
    val packageName get() = component.substringBefore('/')
    val key get() = "$component@$profile"
}

fun nativeWidgetProviders(
    providers: List<NativeWidgetProvider>,
    query: String,
    packageName: String? = null,
    profile: Long? = null,
): List<NativeWidgetProvider> {
    val search = query.trim()
    return providers.filter {
        it.visible && (packageName == null || it.packageName == packageName) &&
            (profile == null || it.profile == profile) &&
            (search.isEmpty() || it.appName.contains(search, true) || it.label.contains(search, true))
    }.sortedWith(compareBy({ it.appName.lowercase() }, { it.profile }, { it.label.lowercase() }))
}

class NativeWidgetCatalog(private val context: Context) {
    private val manager = context.getSystemService(AppWidgetManager::class.java)
    private val users = context.getSystemService(UserManager::class.java)
    private var infos = emptyMap<String, AppWidgetProviderInfo>()
    var providers by mutableStateOf<List<NativeWidgetProvider>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    private var generation = 0
    internal var revision by mutableIntStateOf(0)
        private set

    suspend fun refresh() {
        val requested = ++generation
        val discovered = withContext(Dispatchers.IO) {
            val profiles = runCatching { users.userProfiles }.getOrDefault(listOf(Process.myUserHandle()))
            profiles.flatMap { profile ->
                runCatching {
                    val serial = users.getSerialNumberForUser(profile)
                    if (serial < 0 || users.isQuietModeEnabled(profile) || !users.isUserUnlocked(profile)) emptyList() else manager.getInstalledProvidersForProfile(profile).map { info ->
                        val density = context.resources.displayMetrics.density
                        fun dp(value: Int) = (value / density).roundToInt()
                        val component = info.provider.flattenToString()
                        val reconfigurable = info.configure != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
                        val optional = Build.VERSION.SDK_INT >= 31 && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
                        val appName = runCatching {
                            val app = context.getSystemService(LauncherApps::class.java).getApplicationInfo(info.provider.packageName, 0, profile)
                            app.loadLabel(context.packageManager).toString()
                        }.getOrDefault(info.provider.packageName)
                        val dimensions = NativeWidgetDimensions(
                            dp(info.minWidth), dp(info.minHeight), dp(info.minResizeWidth), dp(info.minResizeHeight),
                            if (Build.VERSION.SDK_INT >= 31) dp(info.maxResizeWidth) else 0,
                            if (Build.VERSION.SDK_INT >= 31) dp(info.maxResizeHeight) else 0,
                            if (Build.VERSION.SDK_INT >= 31) info.targetCellWidth else 0,
                            if (Build.VERSION.SDK_INT >= 31) info.targetCellHeight else 0,
                            info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0,
                            info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0,
                        )
                        NativeWidgetProvider(
                            component, serial, context.packageManager.getUserBadgedLabel(appName, profile).toString(), info.loadLabel(context.packageManager).toString(), dimensions,
                            info.configure != null && !(reconfigurable && optional), reconfigurable,
                            info.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 &&
                                info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0,
                        ) to info
                    }
                }.getOrDefault(emptyList())
            }
        }
        if (requested != generation) return
        infos = discovered.associate { it.first.key to it.second }
        providers = discovered.map { it.first }
        loaded = true
        revision = requested
    }

    fun find(component: String, profile: Long) = providers.firstOrNull { it.component == component && it.profile == profile }

    fun info(provider: NativeWidgetProvider) = infos[provider.key]

    fun has(packageName: String, profile: Long) = providers.any { it.visible && it.packageName == packageName && it.profile == profile }

    suspend fun preview(provider: NativeWidgetProvider): Pair<Bitmap?, Boolean> = withContext(Dispatchers.IO) {
        val info = info(provider)
        val preview = runCatching { info?.loadPreviewImage(context, context.resources.displayMetrics.densityDpi)?.toBitmap() }.getOrNull()
        if (preview != null) preview to true else runCatching { info?.loadIcon(context, context.resources.displayMetrics.densityDpi)?.toBitmap() }.getOrNull() to false
    }
}
