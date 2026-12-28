package dev.omalauncher.digitalassistant.vis

import dev.omalauncher.digitalassistant.ui.AssistantTheme
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.omalauncher.system.AppLanguage
import java.util.Locale

internal fun Context.withAssistantLanguage(language: String? = AppLanguage.language.value): Context {
    val locales = when {
        language != null -> LocaleList(AppLanguage.latinDigits(Locale.forLanguageTag(language)))
        Build.VERSION.SDK_INT >= 33 -> getSystemService(LocaleManager::class.java)?.applicationLocales
        else -> null
    }
    return if (locales == null || locales.isEmpty) this
    else createConfigurationContext(Configuration().apply { setLocales(locales) })
}

internal class VisComposeHost(
    private val context: Context,
) : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner, OnBackPressedDispatcherOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private var composeView: ComposeView? = null
    private var created = false

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore = ViewModelStore()
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry
    override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()

    fun createView(
        decorView: View? = null,
        content: @Composable () -> Unit,
    ): View {
        if (!created) {
            savedStateRegistryController.performRestore(null)
            created = true
        }
        decorView?.let(::attachViewTreeOwners)
        val view = ComposeView(context).apply {
            attachViewTreeOwners(this)
            setContent { LocalizedAssistant(content) }
        }
        composeView = view
        if (lifecycleRegistry.currentState == Lifecycle.State.INITIALIZED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }
        return view
    }

    fun attachViewTreeOwners(target: View) {
        target.setViewTreeLifecycleOwner(this)
        target.setViewTreeViewModelStoreOwner(this)
        target.setViewTreeSavedStateRegistryOwner(this)
        target.setViewTreeOnBackPressedDispatcherOwner(this)
    }

    fun setContent(content: @Composable () -> Unit) {
        composeView?.setContent { LocalizedAssistant(content) }
    }

    @Composable
    private fun LocalizedAssistant(content: @Composable () -> Unit) {
        val language = AppLanguage.language.collectAsState().value
        val configuration = LocalConfiguration.current
        val localized = remember(language, configuration) { context.withAssistantLanguage(language) }
        CompositionLocalProvider(
            LocalContext provides localized,
            LocalConfiguration provides localized.resources.configuration,
            LocalResources provides localized.resources,
        ) { AssistantTheme(content) }
    }

    fun onShow() {
        if (lifecycleRegistry.currentState == Lifecycle.State.CREATED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }
        if (lifecycleRegistry.currentState == Lifecycle.State.STARTED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
    }

    fun onHide() {
        if (lifecycleRegistry.currentState == Lifecycle.State.RESUMED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        if (lifecycleRegistry.currentState == Lifecycle.State.STARTED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
    }

    fun onDestroy() {
        onHide()
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        viewModelStore.clear()
        composeView = null
    }

    fun requestLayout() {
        composeView?.requestLayout()
    }
}
