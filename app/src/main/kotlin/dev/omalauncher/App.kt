package dev.omalauncher

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.util.Log
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.ui.Palette
import dev.omalauncher.widgets.lang.MeshKernels
import dev.omalauncher.widgets.render.NativeMeshKernel

class App : Application() {
    val runtime by lazy { Runtime(this) }

    override fun onCreate() {
        super.onCreate()
        MeshKernels.kernel = NativeMeshKernel
        dev.omalauncher.voice.AssistantVoice.observeLock(this)
        Palette.refreshSystemConfig(baseContext)
        refreshLauncherIcon()
    }

    private fun refreshLauncherIcon() {
        val component = ComponentName(this, MainActivity::class.java)
        try {
            val state = launcherIconState(packageManager.getComponentEnabledSetting(component), Palette.systemDark) ?: return
            packageManager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        } catch (e: SecurityException) {
            Log.w("GooseLauncher", "Cannot refresh launcher icon", e)
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        AppLanguage.load(this, base)
    }

    override fun getResources(): Resources {
        val base = super.getResources() ?: return Resources.getSystem()
        val ctx = baseContext ?: return base
        return runCatching { AppLanguage.resources(ctx, base) }.getOrDefault(base)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        // Android has set the default Locale back to the phone's.
        AppLanguage.clearCache()
        AppLanguage.applyDefault()
        val wasDark = Palette.systemDark
        Palette.refreshSystemConfig(baseContext)
        if (wasDark != Palette.systemDark) refreshLauncherIcon()
        super.onConfigurationChanged(newConfig)
    }
}

internal fun launcherIconState(state: Int, dark: Boolean): Int? =
    when (state) {
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> if (dark) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else null
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> if (!dark) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else null
        else -> null
    }
