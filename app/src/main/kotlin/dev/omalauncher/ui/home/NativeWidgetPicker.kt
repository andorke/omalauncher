package dev.omalauncher.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.appwidgets.NativeWidgetError
import dev.omalauncher.appwidgets.NativeWidgetProvider
import dev.omalauncher.appwidgets.nativeWidgetProviders
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.widgets.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class NativeWidgetPickerRequest(val screen: Screen, val page: Int, val packageName: String? = null, val profile: Long? = null, val replacing: String? = null)

internal fun LauncherState.pickNativeWidgets(runtime: Runtime, packageName: String? = null, profile: Long? = null, replacing: String? = null) {
    closeNow()
    closeFolders()
    editing = null
    homeMenuOpen = false
    runtime.nativeWidgets.flow.error = null
    nativeWidgetPicker = NativeWidgetPickerRequest(runtime.widgets.layout.screen, runtime.widgets.activePage, packageName, profile, replacing)
}

@Composable
internal fun NativeWidgetAppAction(runtime: Runtime, app: AndroidApp?, onClick: (AndroidApp) -> Unit) {
    if (app == null || !runtime.nativeWidgets.catalog.has(app.component.packageName, runtime.nativeWidgets.profile(app.profile))) return
    BracketAction(stringResource(R.string.native_widgets_title), Palette.accent) { onClick(app) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NativeWidgetPicker(runtime: Runtime, state: LauncherState) {
    val request = state.nativeWidgetPicker ?: return
    val catalog = runtime.nativeWidgets.catalog
    val flow = runtime.nativeWidgets.flow
    var query by remember(request) { mutableStateOf("") }
    val scheme = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(request) { keyboard?.hide(); catalog.refresh() }
    val providers = nativeWidgetProviders(catalog.providers, query, request.packageName, request.profile)
    ModalBottomSheet(
        onDismissRequest = { flow.cancel(); state.nativeWidgetPicker = null },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
        containerColor = scheme.surfaceContainer,
        contentColor = scheme.onSurface,
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(stringResource(R.string.native_widgets_title), Modifier.weight(1f), style = Mono.copy(color = scheme.onSurface))
                TextButton(onClick = { flow.cancel(); state.nativeWidgetPicker = null }) {
                    BasicText(stringResource(R.string.native_widgets_close), style = Mono.copy(color = scheme.primary))
                }
            }
            if (request.packageName != null) {
                TextButton(onClick = { state.nativeWidgetPicker = request.copy(packageName = null, profile = null) }) {
                    BasicText(stringResource(R.string.native_widgets_all), style = Mono.copy(color = scheme.primary))
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = Mono,
                label = { BasicText(stringResource(R.string.native_widgets_search), style = Mono.copy(color = scheme.onSurfaceVariant)) },
            )
            flow.error?.let { error ->
                BasicText(stringResource(if (error == NativeWidgetError.DoesNotFit) R.string.native_widget_does_not_fit else R.string.native_widget_failed), style = Mono.copy(color = scheme.error))
            }
            if (!catalog.loaded) CircularProgressIndicator()
            else if (providers.isEmpty()) BasicText(stringResource(R.string.native_widgets_empty), style = Mono.copy(color = scheme.onSurfaceVariant))
            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((group, widgets) in providers.groupBy { it.packageName to it.profile }) {
                    item(key = "group:${widgets.first().packageName}:${group.second}") {
                        BasicText(
                            widgets.first().appName,
                            style = Mono.copy(color = scheme.primary),
                        )
                    }
                    items(widgets, key = { it.key }) { provider -> NativeWidgetCard(provider, request, runtime) }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun NativeWidgetCard(provider: NativeWidgetProvider, request: NativeWidgetPickerRequest, runtime: Runtime) {
    val host = runtime.nativeWidgets
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val preview by produceState<Pair<ImageBitmap?, Boolean>>(null to false, provider.key) {
        value = withContext(Dispatchers.IO) {
            val loaded = host.catalog.preview(provider)
            loaded.first?.asImageBitmap() to loaded.second
        }
    }
    val grid = host.grid(request.screen, provider.component)
    val size = grid?.let { host.dimensions(provider, request.screen).initial(it) }
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        preview.first?.let { Image(it, provider.label, if (preview.second) Modifier.fillMaxWidth().heightIn(max = 130.dp) else Modifier.size(40.dp)) }
        BasicText(provider.label, style = Mono.copy(color = scheme.onSurface))
        if (size != null) BasicText(stringResource(R.string.native_widgets_size, size.first, size.second), style = Mono.copy(color = scheme.onSurfaceVariant))
        else BasicText(stringResource(R.string.native_widget_does_not_fit), style = Mono.copy(color = scheme.onSurfaceVariant))
        Button(
            enabled = runtime.widgets.loaded && runtime.widgets.nativeStore.pending == null && grid != null,
            onClick = {
                focus.clearFocus()
                keyboard?.hide()
                if (size == null) host.flow.error = NativeWidgetError.DoesNotFit
                else host.flow.begin(provider, request.screen, request.page, request.replacing)
            },
        ) {
            BasicText(stringResource(R.string.native_widgets_add), style = Mono.copy(color = scheme.onPrimary))
        }
    }
}
