package dev.omalauncher.ui.home

import android.os.Build
import android.os.Bundle
import android.util.SizeF
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.appwidgets.NativeWidgetView
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.NativeWidgetItem

@Composable
internal fun NativeWidgetTile(item: NativeWidgetItem, runtime: Runtime, state: LauncherState, selected: Boolean, modifier: Modifier) {
    val host = runtime.nativeWidgets
    val label = item.record.label.ifEmpty { stringResource(R.string.native_widgets_title) }
    val fits = item.grid?.let { grid -> item.dimensions?.fits(Cell(0, 0, item.size.first, item.size.second), grid) } != false
    val bindings = host.bindings
    if (fits && item.record !in bindings) return
    val info = bindings[item.record]
    if (!fits || info == null || runtime.androidApps.paused(item.record.profile)) {
        Column(
            modifier.combinedClickable(onClick = { state.pickNativeWidgets(runtime, replacing = item.key) }, onLongClick = { state.editing = item.key }).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText(label, style = Mono)
            BasicText(stringResource(if (fits) R.string.native_widget_unavailable else R.string.native_widget_does_not_fit), style = Mono.copy(color = Palette.muted))
            BracketAction(stringResource(R.string.native_widget_add_again), Palette.accent) { state.pickNativeWidgets(runtime, replacing = item.key) }
        }
        return
    }
    val display = host.listening.display ?: return
    if (display.owner !== LocalActivity.current) return
    key(display, item.record.id) {
        BoxWithConstraints(modifier) {
            val touchView = remember(item.key) { arrayOfNulls<NativeWidgetView>(1) }
            val width = maxWidth.value.toInt().coerceAtLeast(1)
            val height = maxHeight.value.toInt().coerceAtLeast(1)
            AndroidView(
                factory = { context ->
                    host.view(context, item.record, info).also { touchView[0] = it }
                },
                modifier = Modifier.fillMaxSize().motionEventSpy { touchView[0]?.observeTouch(it) },
                update = { view ->
                    view.editing = selected
                    view.onEdit = { state.editing = item.key }
                    if (view.reportedSize != width to height) {
                        view.reportedSize = width to height
                        if (Build.VERSION.SDK_INT >= 31) view.updateAppWidgetSize(Bundle(), listOf(SizeF(width.toFloat(), height.toFloat())))
                        else view.updateAppWidgetSize(Bundle(), width, height, width, height)
                    }
                    view.contentDescription = label
                },
                onRelease = { view -> if (view.parent == null) view.onEdit = null },
            )
        }
    }
}
