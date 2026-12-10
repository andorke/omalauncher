package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.FACE_PAGE
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.newOwlCommand
import kotlinx.coroutines.launch
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalContext
import dev.omalauncher.ui.AccentSwatchRow
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.IconShapePickerRow
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.NothingLookPicker
import dev.omalauncher.ui.NothingTokens
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.ui.settings.ThemeStrip
import dev.omalauncher.ui.tactilePress

@Composable
internal fun EditBar(content: @Composable () -> Unit) {
    Row(
        Modifier
            .frame(2.dp, Palette.accent, Palette.background)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
internal fun EditAction(
    label: String,
    color: androidx.compose.ui.graphics.Color = Palette.foreground,
    onClick: () -> Unit,
) {
    Box(Modifier.clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp)) {
        BasicText(label, style = Mono.copy(color = color, fontSize = TextSize.Body))
    }
}

@Composable
internal fun VoiceEditAction(onClick: () -> Unit) {
    val label = stringResource(R.string.home_edit_by_voice)
    Box(
        Modifier
            .clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) { VoiceIcon(Palette.foreground) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeMenu(
    runtime: Runtime,
    state: LauncherState,
) {
    val reduceMotion = LocalReduceMotion.current
    var mounted by remember { mutableStateOf(state.homeMenuOpen) }
    val progress = remember { Animatable(if (state.homeMenuOpen) 1f else 0f) }
    LaunchedEffect(state.homeMenuOpen, reduceMotion) {
        if (state.homeMenuOpen) {
            mounted = true
            if (reduceMotion) {
                progress.snapTo(1f)
            } else {
                progress.animateTo(1f, MotionSpecs.MenuRevealSpring)
            }
        } else if (mounted) {
            if (reduceMotion) {
                progress.snapTo(0f)
            } else {
                progress.animateTo(0f, tween(MotionSpecs.MenuScrimExitMs, easing = FastOutSlowInEasing))
            }
            mounted = false
        }
    }
    if (!mounted) return
    val engine = runtime.widgets
    val agent = runtime.agents.default
    val linux = linuxPhase(runtime) == LinuxPhase.Installed
    val scope = rememberCoroutineScope()

    fun pickTheme(theme: dev.omalauncher.theme.BundledTheme) {
        runtime.themes.pick(theme)
        scope.launch { if (runtime.themes.complete) runtime.themes.applyPicked() else runtime.themes.fetchPicked() }
    }
    Menu(progress = { progress.value }, onDismiss = { state.homeMenuOpen = false }) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp, top = 10.dp)) {
                BasicText(createWithLabel(agent?.name), style = Mono.copy(fontSize = TextSize.Item))
                FlowRow(Modifier.offset(x = (-8).dp)) {
                    val kinds: List<Triple<Int, String, (String) -> String>> =
                        listOf(
                            Triple(R.string.home_create_widget, "widget") { newOwlCommand(it, OwlKind.Widget, state.currentPage.takeIf { p -> p <= FACE_PAGE }) },
                            Triple(R.string.home_create_app, "app") { newOwlCommand(it, OwlKind.App) },
                            Triple(R.string.home_create_panel, "panel") { newOwlCommand(it, OwlKind.Panel) },
                        )
                    val actionColor = if (LauncherStyle.isNothing) MaterialTheme.colorScheme.primary else Palette.accent
                    for ((title, label, command) in kinds) {
                        BracketAction(stringResource(title), actionColor) {
                            state.homeMenuOpen = false
                            if (linux) state.withAgent(runtime, "New $label", command) else state.show(SettingsPage.Linux)
                        }
                    }
                }
            }
            SettingsButton(runtime) {
                state.homeMenuOpen = false
                state.show()
            }
        }
        MenuItem(stringResource(R.string.native_widgets_title)) { state.pickNativeWidgets(runtime) }
        MenuItem(stringResource(R.string.home_browse_store)) {
            state.homeMenuOpen = false
            state.show(SettingsPage.Store)
        }
        val context = LocalContext.current
        Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            NothingLookPicker(
                styleStore = runtime.style,
                compact = true,
            )
        }
        Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            AccentSwatchRow(
                styleStore = runtime.style,
                compact = true,
                showLabel = true,
            )
        }
        Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            IconShapePickerRow(
                styleStore = runtime.style,
                compact = true,
            )
        }
        if (!runtime.themes.liveWallpaperActive) {
            MenuItem(stringResource(R.string.home_sync_wallpaper)) {
                state.homeMenuOpen = false
                runCatching { context.startActivity(runtime.themes.liveWallpaperIntent()) }
            }
        }
        Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            ThemeStrip(
                runtime.themes,
                gutter = 20.dp,
                onPick = ::pickTheme,
                onBrowse = {
                    state.homeMenuOpen = false
                    state.show(SettingsPage.Themes)
                },
            )
        }
    }
}

@Composable
private fun Menu(
    progress: () -> Float,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val nothing = LauncherStyle.isNothing
    val surfaces = LocalNothingSurfaceColors.current
    val scrimColor =
        if (nothing) {
            Color.Black.copy(alpha = if (surfaces.isLight) 0.28f else 0.44f)
        } else {
            Palette.overlay
        }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = progress().coerceIn(0f, 1f) }
            .background(scrimColor)
            .focusProperties { canFocus = false }
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(min = 240.dp, max = 360.dp)
                .graphicsLayer {
                    val p = progress().coerceIn(0f, 1.05f)
                    val s = 0.92f + 0.08f * p
                    scaleX = s
                    scaleY = s
                    alpha = p.coerceIn(0f, 1f)
                }
                .frame(
                    if (nothing) 1.dp else 2.dp,
                    if (nothing) surfaces.borderStrong else Palette.accent,
                    if (nothing) surfaces.menuFill else Palette.background,
                    radius = if (nothing) NothingTokens.CardRadius else 20.dp,
                )
                .clickable(enabled = false) {}
                .holdsKeys()
                .padding(8.dp),
        ) { content() }
    }
}

@Composable
private fun MenuItem(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .tactilePress(onTap = onClick, hapticOnTap = true)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) { BasicText(label, style = Mono.copy(fontSize = TextSize.Item)) }
}
