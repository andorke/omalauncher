package dev.omalauncher

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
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
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (BuildConfig.GIGA_EDITOR) dev.omalauncher.voice.DictationModel.clear()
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
        Palette.refreshSystemConfig(baseContext)
        super.onConfigurationChanged(newConfig)
    }
}
