package dev.omalauncher.appwidgets

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.os.UserManager
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.NativeWidgetItem
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.WidgetEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class NativeWidgetHost(private val context: Context, private val engine: () -> WidgetEngine) : NativeWidgetGateway {
    val catalog = NativeWidgetCatalog(context)
    private val manager = context.getSystemService(AppWidgetManager::class.java)
    private val users = context.getSystemService(UserManager::class.java)
    private val host = object : AppWidgetHost(context, 0x4f4d41) {
        fun clearBindings() = clearViews()
        override fun onCreateView(context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo) = NativeWidgetView(context)
    }
    private val views = HashMap<Int, NativeWidgetView>()
    private val geometries = mutableStateMapOf<Screen, Pair<NativeWidgetGrid, Boolean>>()
    val geometryReady get() = geometries.isNotEmpty()
    private val store get() = engine().nativeStore
    val flow by lazy { NativeWidgetFlow(store, this) }
    private var addedToken = 0
    var added by mutableStateOf<Triple<Screen, Int, Int>?>(null)
        private set

    fun consumeAdded() {
        added = null
    }

    fun profile(serial: Long?) = serial ?: users.getSerialNumberForUser(Process.myUserHandle())

    fun captureGrid() {
        val layout = engine().layout
        val geometry = layout.geometry ?: return
        val size = layout.grid ?: return
        val density = context.resources.displayMetrics.density
        val (w, h) = if (layout.turned) geometry.second to geometry.first else geometry.first to geometry.second
        val grid = NativeWidgetGrid(size.first, size.second, w / density, h / density, geometry.third / density, geometry.third / density)
        val next = grid to layout.turned
        if (geometries[layout.screen] != next) geometries[layout.screen] = next
    }

    fun grid(screen: Screen, component: String): NativeWidgetGrid? {
        val (base, turned) = geometries[screen] ?: return null
        val name = ComponentName.unflattenFromString(component) ?: return base
        val padding = AppWidgetHostView.getDefaultPaddingForWidget(context, name, null)
        val density = context.resources.displayMetrics.density
        val (x, y) = if (turned) padding.top + padding.bottom to padding.left + padding.right else padding.left + padding.right to padding.top + padding.bottom
        return base.copy(paddingWidth = base.paddingWidth + x / density, paddingHeight = base.paddingHeight + y / density)
    }

    fun dimensions(provider: NativeWidgetProvider, screen: Screen): NativeWidgetDimensions {
        val d = provider.dimensions
        if (geometries[screen]?.second != true) return d
        return NativeWidgetDimensions(d.minHeight, d.minWidth, d.minResizeHeight, d.minResizeWidth, d.maxResizeHeight, d.maxResizeWidth, d.targetHeight, d.targetWidth, d.vertical, d.horizontal)
    }

    fun item(record: NativeWidgetRecord, screen: Screen): NativeWidgetItem {
        val layout = engine().layout
        val provider = catalog.find(record.provider, record.profile)
        val grid = grid(screen, record.provider)
        val dimensions = provider?.let { dimensions(it, screen) }
        val cell = layout.cell(record.key, screen)
        val placeholder = minOf(2, layout.columnsOf(screen).coerceAtLeast(1)) to minOf(2, grid?.rows?.coerceAtLeast(1) ?: 2)
        val size = cell?.let { it.w to it.h } ?: grid?.let { dimensions?.initial(it) } ?: placeholder
        return NativeWidgetItem(record, layout.pageOn(record.key, 1, screen), size, dimensions, grid)
    }

    internal var bindings by mutableStateOf<Map<NativeWidgetRecord, AppWidgetProviderInfo?>>(emptyMap())
        private set

    internal suspend fun refreshBindings(records: List<NativeWidgetRecord>) {
        bindings = withContext(Dispatchers.IO) {
            val active = records.filterNot { it.removing }
            if (active.isEmpty()) return@withContext emptyMap()
            val ids = runCatching { host.appWidgetIds.toSet() }.getOrDefault(emptySet())
            val profiles = active.map { it.profile }.distinct().associateWith { serial ->
                runCatching {
                    users.getUserForSerialNumber(serial)?.takeIf { !users.isQuietModeEnabled(it) && users.isUserUnlocked(it) }
                }.getOrNull()
            }
            active.associateWith { record ->
                val user = profiles[record.profile] ?: return@associateWith null
                if (record.id !in ids) return@associateWith null
                runCatching { providerInfo(record)?.takeIf { it.profile == user } }.getOrNull()
            }
        }
    }

    internal val listening = NativeWidgetListening<Activity>(
        start = host::startListening,
        stop = host::stopListening,
        clearViews = {
            host.clearBindings()
            views.clear()
        },
        unavailable = { flow.error = NativeWidgetError.Unavailable },
    )

    fun recover(restoreResult: Boolean) {
        flow.recover(restoreResult, readyToPlace = false)
        if (!store.canReconcile) return
        val known = store.entries.map { it.id }.toSet() + listOfNotNull(store.pending?.record?.id)
        runCatching { host.appWidgetIds }.getOrNull()?.filter { it !in known }?.forEach { runCatching { host.deleteAppWidgetId(it) } }
    }

    override fun allocate() = host.allocateAppWidgetId()

    override fun bind(record: NativeWidgetRecord): Boolean {
        val component = requireNotNull(ComponentName.unflattenFromString(record.provider))
        val user = requireNotNull(users.getUserForSerialNumber(record.profile))
        return manager.bindAppWidgetIdIfAllowed(record.id, user, component, Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
        })
    }

    private fun providerInfo(record: NativeWidgetRecord) =
        manager.getAppWidgetInfo(record.id)?.takeIf { it.provider.flattenToString() == record.provider }

    override fun matches(record: NativeWidgetRecord): Boolean {
        if (record.id <= 0 || record.id !in host.appWidgetIds) return false
        val info = providerInfo(record) ?: return false
        return users.getSerialNumberForUser(info.profile) == record.profile
    }

    override fun place(attempt: NativeWidgetAttempt): Boolean {
        val engine = engine()
        val provider = catalog.find(attempt.record.provider, attempt.record.profile) ?: return false
        val grid = grid(attempt.screen, provider.component) ?: return false
        val size = dimensions(provider, attempt.screen).initial(grid) ?: return false
        val pages = engine.itemsByPageOn(attempt.screen)
        val previous = attempt.replacing?.let { engine.layout.cell(it, attempt.screen) }
        val previousPage = attempt.replacing?.let { engine.layout.chosenPage(it, attempt.screen) }
        val preferred = previous?.takeIf { dimensions(provider, attempt.screen).fits(it, grid) }
            ?.let { cell -> previousPage?.let { NativeWidgetPlacement(it, cell) } }
        val placement = nativeWidgetPlacement(attempt.page, pages.keys.toList().ifEmpty { listOf(1) }, size, grid,
            { page -> pages[page].orEmpty().any { it.isFace } },
            { page -> pages[page].orEmpty().filter { it.key != attempt.replacing && it.key != attempt.record.key }.mapNotNull { engine.layout.cell(it.key, attempt.screen) } + if (engine.layout.screen == attempt.screen) engine.layout.nativeReserved[page].orEmpty() else emptyList() },
            preferred,
        ) ?: return false
        engine.layout.setPage(attempt.record.key, placement.page, attempt.screen)
        engine.layout.set(attempt.record.key, placement.cell, attempt.screen)
        engine.layout.save()
        added = Triple(attempt.screen, placement.page, ++addedToken)
        return true
    }

    override fun delete(record: NativeWidgetRecord) {
        if (record.id > 0) {
            if (record.id in host.appWidgetIds) host.deleteAppWidgetId(record.id)
            views.remove(record.id)
        }
        engine().layout.remove(record.key)
    }

    fun focus(record: NativeWidgetRecord) { views[record.id]?.requestFocus() }

    internal fun view(activityContext: Context, record: NativeWidgetRecord, info: AppWidgetProviderInfo): NativeWidgetView {
        val view = views[record.id]?.takeIf { it.hostContext === activityContext }
            ?: (host.createView(activityContext, record.id, info) as NativeWidgetView).also { views[record.id] = it }
        (view.parent as? ViewGroup)?.removeView(view)
        return view
    }

    fun launch(activity: Activity) {
        if (store.pending?.stage == NativeWidgetStage.Placing) {
            val pending = store.pending ?: return
            if (engine().loaded && catalog.loaded && geometryReady) {
                if (grid(pending.screen, pending.record.provider) != null) flow.recover(true)
                else flow.cancel(NativeWidgetError.Unavailable)
            }
            return
        }
        val pending = store.pending?.takeUnless { it.launched } ?: return
        if (pending.stage != NativeWidgetStage.Binding && pending.stage != NativeWidgetStage.Configuring) return
        flow.launched()
        try {
            if (pending.stage == NativeWidgetStage.Binding) {
                val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending.record.id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, ComponentName.unflattenFromString(pending.record.provider))
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, users.getUserForSerialNumber(pending.record.profile))
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, Bundle().apply {
                        putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
                    })
                @Suppress("DEPRECATION")
                activity.startActivityForResult(intent, pending.requestCode)
            } else host.startAppWidgetConfigureActivityForResult(activity, pending.record.id, 0, pending.requestCode, null)
        } catch (_: Exception) {
            flow.cancel(NativeWidgetError.Unavailable)
        }
    }

    fun result(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        val pending = store.pending ?: return false
        if (requestCode != pending.requestCode) return false
        val id = data?.takeIf { it.hasExtra(AppWidgetManager.EXTRA_APPWIDGET_ID) }?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
        flow.result(pending.stage, id, resultCode == Activity.RESULT_OK)
        return true
    }
}
