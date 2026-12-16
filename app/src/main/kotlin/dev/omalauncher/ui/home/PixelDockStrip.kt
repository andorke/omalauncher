package dev.omalauncher.ui.home

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.folderPressGesture
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

@Immutable
internal data class DockApp(
    val key: String,
    val label: String,
)

@Immutable
internal data class DockFolder(
    val index: Int,
    val key: String,
    val name: String,
    val apps: List<DockApp>,
    val single: Boolean = false,
)

internal fun parseDockFolders(json: String): List<DockFolder> {
    if (json.isBlank()) return emptyList()
    return runCatching {
        val root = JSONObject(json)
        if (!supportedDock(root)) return emptyList()
        val arr = root.optJSONArray("folders") ?: return emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim()
                val rawApps = obj.optJSONArray("apps") ?: continue
                val apps =
                    buildList {
                        for (j in 0 until rawApps.length()) {
                            val a = rawApps.optJSONObject(j) ?: continue
                            val key = (a.opt("key") as? String)?.trim() ?: continue
                            if (key.isEmpty()) continue
                            val label = a.optString("label", "").trim().ifEmpty { key.substringAfterLast('.') }
                            add(DockApp(key = key, label = label))
                        }
                    }
                if (apps.isNotEmpty()) {
                    add(DockFolder(index = i, key = "dock:$i", name = name, apps = apps, single = obj.optBoolean("direct") && apps.size == 1 && name.isBlank()))
                }
            }
        }
    }.getOrDefault(emptyList())
}

internal fun renameDockFolderJson(
    rawJson: String,
    folderIndex: Int,
    newName: String,
): String? {
    if (rawJson.isBlank() || folderIndex < 0) return null
    return runCatching {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("folders") ?: return null
        val obj = arr.optJSONObject(folderIndex) ?: return null
        obj.put("name", newName.trim())
        root.toString(2) + "\n"
    }.getOrNull()
}

internal fun addDockFolderAppJson(
    rawJson: String,
    folderIndex: Int,
    key: String,
    label: String,
): String? {
    if (rawJson.isBlank() || folderIndex < 0 || key.isBlank()) return null
    val normalized = normalizeDockAppKey(key)
    return runCatching {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("folders") ?: return null
        val obj = arr.optJSONObject(folderIndex) ?: return null
        val apps = obj.optJSONArray("apps") ?: return null
        for (i in 0 until apps.length()) {
            val existing = apps.optJSONObject(i)?.optString("key") ?: continue
            if (normalizeDockAppKey(existing) == normalized) return null
        }
        apps.put(JSONObject().put("key", normalized).put("label", label))
        root.toString(2) + "\n"
    }.getOrNull()
}

internal fun removeDockFolderAppJson(
    rawJson: String,
    folderIndex: Int,
    appIndex: Int,
): String? {
    if (rawJson.isBlank() || folderIndex < 0 || appIndex < 0) return null
    return runCatching {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("folders") ?: return null
        val obj = arr.optJSONObject(folderIndex) ?: return null
        val apps = obj.optJSONArray("apps") ?: return null
        if (appIndex >= apps.length()) return null
        val nextApps = org.json.JSONArray()
        for (i in 0 until apps.length()) {
            if (i != appIndex) nextApps.put(apps.get(i))
        }
        if (nextApps.length() == 0) {
            val nextFolders = org.json.JSONArray()
            for (i in 0 until arr.length()) {
                if (i != folderIndex) nextFolders.put(arr.get(i))
            }
            root.put("folders", nextFolders)
        } else {
            obj.put("apps", nextApps)
        }
        root.toString(2) + "\n"
    }.getOrNull()
}

internal fun reorderDockFolderAppJson(
    rawJson: String,
    folderIndex: Int,
    fromIndex: Int,
    toIndex: Int,
): String? {
    if (rawJson.isBlank() || folderIndex < 0 || fromIndex < 0 || toIndex < 0) return null
    return runCatching {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("folders") ?: return null
        val obj = arr.optJSONObject(folderIndex) ?: return null
        val apps = obj.optJSONArray("apps") ?: return null
        val count = apps.length()
        if (fromIndex >= count || toIndex >= count || fromIndex == toIndex) return null
        val items = ArrayList<Any>(count)
        for (i in 0 until count) items.add(apps.get(i))
        val moved = items.removeAt(fromIndex)
        items.add(toIndex, moved)
        val nextApps = org.json.JSONArray()
        for (item in items) nextApps.put(item)
        obj.put("apps", nextApps)
        root.toString(2) + "\n"
    }.getOrNull()
}

internal fun DockFolder.toHomeFolder(): Folder {
    val counts = HashMap<String, Int>(apps.size)
    val shortcuts =
        apps.map { app ->
            val rawComp = app.key.substringBefore('|')
            val profile = app.key.substringAfter('|', "").toLongOrNull()
            val component = ComponentName.unflattenFromString(rawComp)
            val occ = counts.getOrDefault(app.key, 0)
            counts[app.key] = occ + 1
            val stableKey = if (occ == 0) "$key:${app.key}" else "$key:${app.key}#$occ"
            Shortcut(
                key = stableKey,
                page = 0,
                label = app.label,
                component = component,
                profile = profile,
                folder = key,
            )
        }
    return Folder(
        key = key,
        page = 0,
        apps = shortcuts,
        name = name.ifBlank { null },
    )
}

private fun supportedDock(root: JSONObject) = !root.has("version") || root.optInt("version", -1) == 1

internal fun appendDockSlot(raw: String, app: DockApp): String? {
    val root = JSONObject(raw)
    val rows = root.getJSONArray("folders")
    if (!supportedDock(root) || rows.length() >= 5 || app.key.isBlank()) return null
    if (parseDockFolders(raw).any { row -> row.apps.any { normalizeDockAppKey(it.key) == normalizeDockAppKey(app.key) } }) return null
    val item = JSONObject().put("key", normalizeDockAppKey(app.key)).put("label", app.label)
    rows.put(JSONObject().put("direct", true).put("apps", org.json.JSONArray().put(item)))
    return root.toString(2) + "\n"
}

private const val EMPTY_DOCK = """{"folders":[]}"""

private fun defaultDock(context: Context): String {
    val pm = context.packageManager
    val intents = listOf(
        Intent(Intent.ACTION_DIAL),
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org")),
        Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
    )
    return intents.fold(EMPTY_DOCK) { json, intent ->
        val name = intent.resolveActivity(pm)?.packageName ?: return@fold json
        val component = pm.getLaunchIntentForPackage(name)?.component ?: return@fold json
        val label = pm.getActivityInfo(component, 0).loadLabel(pm).toString()
        appendDockSlot(json, DockApp(dockAppKey(component, null), label)) ?: json
    }
}

internal fun writeDock(file: File, data: String): Boolean = runCatching {
    file.parentFile?.mkdirs()
    val tmp = File.createTempFile("dock", ".tmp", file.parentFile)
    try {
        tmp.outputStream().use { stream ->
            stream.write(data.toByteArray())
            stream.fd.sync()
        }
        tmp.renameTo(file)
    } finally {
        tmp.delete()
    }
}.getOrDefault(false)

internal enum class DockRemoval { Failed, App, Folder }

@Stable
internal class DockFoldersState(
    private val filesDir: File,
) {
    var folders by mutableStateOf<List<DockFolder>>(emptyList())
        internal set

    @Volatile
    internal var lastStamp: Long = Long.MIN_VALUE

    val visibleSlots: List<DockFolder>
        get() = if (folders.size >= 5) folders.take(5) else folders + DockFolder(folders.size, "empty", "", emptyList())

    fun contains(key: String) = folders.any { f -> f.apps.any { normalizeDockAppKey(it.key) == normalizeDockAppKey(key) } }

    fun rename(
        folderIndex: Int,
        newName: String,
    ) {
        val trimmed = newName.trim()
        mutateDockJson { renameDockFolderJson(it, folderIndex, trimmed) }
    }

    fun addApp(
        folderIndex: Int,
        key: String,
        label: String,
    ): Boolean {
        if (contains(key)) return false
        return mutateDockJson {
            if (folderIndex == folders.size) appendDockSlot(it, DockApp(key, label))
            else addDockFolderAppJson(it, folderIndex, key, label)
        }
    }

    fun transfer(from: Int, to: Int, app: DockApp): Boolean {
        val src = folders.firstOrNull { it.index == from } ?: return false
        val pos = src.apps.indexOfFirst { normalizeDockAppKey(it.key) == normalizeDockAppKey(app.key) }
        if (from == to || pos < 0) return false
        return mutateDockJson {
            if (to == folders.size) {
                val removed = removeDockFolderAppJson(it, from, pos) ?: return@mutateDockJson null
                appendDockSlot(removed, app)
            } else {
                val added = addDockFolderAppJson(it, to, app.key, app.label) ?: return@mutateDockJson null
                removeDockFolderAppJson(added, from, pos)
            }
        } && src.apps.size == 1
    }

    fun removeApp(
        folderIndex: Int,
        appIndex: Int,
    ): DockRemoval {
        val target = folders.firstOrNull { it.index == folderIndex } ?: return DockRemoval.Failed
        if (appIndex !in target.apps.indices) return DockRemoval.Failed
        if (!mutateDockJson { removeDockFolderAppJson(it, folderIndex, appIndex) }) return DockRemoval.Failed
        return if (target.apps.size == 1) DockRemoval.Folder else DockRemoval.App
    }

    fun removeAppByKey(
        folderIndex: Int,
        appKey: String,
    ): DockRemoval {
        val target = folders.firstOrNull { it.index == folderIndex } ?: return DockRemoval.Failed
        val normalized = normalizeDockAppKey(appKey)
        val idx = target.apps.indexOfFirst { normalizeDockAppKey(it.key) == normalized }
        return removeApp(folderIndex, idx)
    }

    fun moveApp(
        folderIndex: Int,
        fromIndex: Int,
        toIndex: Int,
    ) {
        mutateDockJson { reorderDockFolderAppJson(it, folderIndex, fromIndex, toIndex) }
    }

    fun moveAppByKey(
        folderIndex: Int,
        appKey: String,
        toIndex: Int,
    ) {
        val target = folders.firstOrNull { it.index == folderIndex } ?: return
        val normalized = normalizeDockAppKey(appKey)
        val fromIndex = target.apps.indexOfFirst { normalizeDockAppKey(it.key) == normalized }
        if (fromIndex < 0 || fromIndex == toIndex || toIndex !in target.apps.indices) return
        moveApp(folderIndex, fromIndex, toIndex)
    }

    private fun mutateDockJson(transform: (String) -> String?): Boolean = runCatching {
        val file = File(filesDir, "home/dock.json")
        val raw = if (file.exists()) file.readText() else EMPTY_DOCK
        val root = JSONObject(raw)
        if (!supportedDock(root) || folders.size > 5 || parseDockFolders(raw) != folders) return false
        val rows = root.getJSONArray("folders")
        if (rows.length() != folders.size || folders.any { rows.getJSONObject(it.index).getJSONArray("apps").length() != it.apps.size }) return false
        val updated = transform(raw) ?: return false
        if (!writeDock(file, updated)) return false
        lastStamp = file.lastModified()
        folders = parseDockFolders(updated)
        true
    }.getOrDefault(false)
}

@Composable
internal fun rememberDockFoldersState(filesDir: File): DockFoldersState {
    val context = LocalContext.current
    val state = remember(filesDir) { DockFoldersState(filesDir) }
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumeTick++
        onPauseOrDispose {}
    }
    LaunchedEffect(filesDir, resumeTick) {
        val before = state.lastStamp
        val (stamp, parsed) =
            withContext(Dispatchers.IO) {
                val file = File(filesDir, "home/dock.json")
                if (!file.exists() && before == Long.MIN_VALUE) {
                    val defaults = runCatching { defaultDock(context) }.getOrDefault(EMPTY_DOCK)
                    if (!file.exists()) writeDock(file, defaults)
                }
                if (!file.isFile) {
                    -1L to emptyList()
                } else {
                    val mtime = file.lastModified()
                    if (mtime == state.lastStamp) {
                        mtime to null
                    } else {
                        val content = runCatching { file.readText() }.getOrDefault("")
                        mtime to parseDockFolders(content)
                    }
                }
            }
        if (parsed != null && state.lastStamp == before) {
            state.lastStamp = stamp
            state.folders = parsed
        }
    }
    return state
}

internal fun shiftDockBoundsAfterRemoval(
    bounds: MutableMap<String, Rect>,
    removedIndex: Int,
) {
    val entries =
        bounds.entries
            .mapNotNull { (k, v) ->
                val idx = k.removePrefix("dock:").toIntOrNull() ?: return@mapNotNull null
                idx to v
            }
            .sortedBy { it.first }
    bounds.clear()
    for ((idx, rect) in entries) {
        when {
            idx < removedIndex -> bounds["dock:$idx"] = rect
            idx > removedIndex -> bounds["dock:${idx - 1}"] = rect
        }
    }
}

internal fun dockSlotCentersPx(
    widthPx: Int,
    edgePx: Int,
    gapPx: Int,
    slots: Int,
): List<Int> {
    val cell = (widthPx - 2 * edgePx - (slots - 1) * gapPx).toFloat() / slots
    return (0 until slots).map { i -> (edgePx + i * (cell + gapPx) + cell / 2f).roundToInt() }
}

internal fun pageIndicatorDotWidthDp(
    index: Int,
    position: Float,
): Float {
    val active = (1f - abs(position - index)).coerceIn(0f, 1f)
    return 4f + 10f * active
}

@Composable
internal fun PixelDockStrip(
    runtime: Runtime,
    folders: List<DockFolder>,
    onOpenFolder: (DockFolder, Rect?, Rect?) -> Boolean,
    hiddenFolderKey: () -> String? = { null },
    hiddenFolderKeys: () -> Set<String> = { emptySet() },
    visualDriver: FolderVisualDriver? = null,
    bounds: MutableMap<String, Rect>? = null,
    dropTarget: () -> String? = { null },
    pageCount: Int = 1,
    pagePosition: () -> Float = { 0f },
    modifier: Modifier = Modifier,
) {
    val surfaces = LocalNothingSurfaceColors.current
    val visible = remember(folders) { folders.take(5) }
    val stripPivotRef = remember { arrayOfNulls<Offset>(1) }
    Column(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                stripPivotRef[0] = coords.boundsInRoot().center
            }
            .onSizeChanged { runtime.widgets.stripMeasured(false, it.height) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (LauncherStyle.isNothing) {
            if (pageCount > 1) {
                val activeColor = surfaces.signal
                val inactiveColor = surfaces.borderStrong
                val position by remember(pagePosition) { derivedStateOf(pagePosition) }
                val activeIndex by remember(pageCount, pagePosition) {
                    derivedStateOf { position.roundToInt().coerceIn(0, pageCount - 1) + 1 }
                }
                val widths = remember(pageCount) { FloatArray(pageCount) }
                val desc = stringResource(R.string.home_page_indicator_desc, activeIndex, pageCount)
                Canvas(
                    Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .semantics { contentDescription = desc },
                ) {
                    val pos = position.coerceIn(0f, (pageCount - 1).toFloat())
                    val dotH = 4.dp.toPx()
                    val gap = 5.dp.toPx()
                    val radius = CornerRadius(dotH * 0.5f, dotH * 0.5f)
                    var totalW = (pageCount - 1) * gap
                    for (i in widths.indices) {
                        widths[i] = pageIndicatorDotWidthDp(i, pos).dp.toPx()
                        totalW += widths[i]
                    }
                    var x = (size.width - totalW) * 0.5f
                    val y = (size.height - dotH) * 0.5f
                    for (i in 0 until pageCount) {
                        val w = widths[i]
                        val weight = (1f - abs(pos - i)).coerceIn(0f, 1f)
                        val color = lerp(inactiveColor, activeColor, weight)
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(x, y),
                            size = Size(w, dotH),
                            cornerRadius = radius,
                        )
                        x += w + gap
                    }
                }
            } else {
                Spacer(Modifier.height(4.dp))
            }
        }
        val density = LocalDensity.current
        val edgePx = with(density) { EdgeGap.roundToPx() }
        val gapPx = with(density) { HomeGap.roundToPx() }
        Layout(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            content = {
                for (folder in visible) {
                    key(folder.key) {
                        DockFolderCircle(
                            runtime = runtime,
                            folder = folder,
                            hiddenFolderKey = hiddenFolderKey,
                            hiddenFolderKeys = hiddenFolderKeys,
                            visualDriver = visualDriver,
                            stripPivot = { stripPivotRef[0] },
                            bounds = bounds,
                            dropTarget = dropTarget,
                            onOpen = { visualRect, restRect -> onOpenFolder(folder, visualRect, restRect) },
                        )
                    }
                }
            },
        ) { measurables, constraints ->
            val placeables = measurables.map { it.measure(Constraints()) }
            val width =
                if (constraints.hasBoundedWidth) {
                    constraints.maxWidth
                } else {
                    (2 * edgePx + placeables.sumOf { it.width } + (placeables.size - 1).coerceAtLeast(0) * gapPx)
                        .coerceIn(constraints.minWidth, constraints.maxWidth)
                }
            val height =
                if (constraints.hasBoundedHeight) {
                    constraints.maxHeight
                } else {
                    (placeables.maxOfOrNull { it.height } ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
                }
            val centers = dockSlotCentersPx(width, edgePx, gapPx, 5)
            layout(width, height) {
                placeables.forEachIndexed { i, p ->
                    p.placeRelative(centers[i] - p.width / 2, (height - p.height) / 2)
                }
            }
        }
    }
}

@Composable
private fun DockFolderCircle(
    runtime: Runtime,
    folder: DockFolder,
    hiddenFolderKey: () -> String?,
    hiddenFolderKeys: () -> Set<String>,
    visualDriver: FolderVisualDriver?,
    stripPivot: () -> Offset?,
    bounds: MutableMap<String, Rect>?,
    dropTarget: () -> String?,
    onOpen: (Rect?, Rect?) -> Boolean,
) {
    val homeFolder = remember(folder) { folder.toHomeFolder() }
    val preview = remember(homeFolder) { homeFolder.apps.take(4) }
    val mono = LauncherStyle.monochromeIcons
    val icons = preview.map { runtime.shortcutIcon(it, mono) }
    val labels = remember(preview, runtime.androidApps.labels) { preview.map { runtime.shortcutLabel(it) } }
    val dot = homeFolder.apps.any(runtime::hasDot)
    val spoken =
        if (folder.apps.isEmpty()) {
            stringResource(R.string.goose_dock_hint)
        } else if (folder.single) {
            labels.first()
        } else if (folder.name.isNotBlank()) {
            stringResource(R.string.home_folder_named, folder.name)
        } else {
            stringResource(R.string.home_folder)
        }
    val restBoundsRef = remember(folder.key) { arrayOfNulls<Rect>(1) }
    val pressScale = remember(folder.key) { Animatable(1f) }
    val hoverScale =
        animateFloatAsState(
            targetValue = if (dropTarget() == folder.key) 1.16f else 1f,
            animationSpec = MotionSpecs.FolderHoverSpring,
            label = "dockFolderHover",
        )
    val dotAlphaProvider =
        remember(visualDriver, folder.key) {
            { folderGridLabelAlpha(visualDriver?.progressOf(folder.key) ?: 0f) }
        }
    DisposableEffect(folder.key, bounds) { onDispose { bounds?.remove(folder.key) } }
    val badge = DOCK_FOLDER_BADGE_SIZE
    val previewCount = labels.size.coerceAtMost(4)
    Box(
        Modifier
            .size(DOCK_FOLDER_TOUCH_SIZE)
            .then(if (folder.single || folder.apps.isEmpty()) {
                Modifier.combinedClickable(
                    onLongClick = { onOpen(restBoundsRef[0], restBoundsRef[0]) },
                    onClick = {
                        if (folder.single) runtime.open(homeFolder.apps.first())
                        else onOpen(null, null)
                    },
                )
            } else Modifier.folderPressGesture(pressScale) { captured ->
                val rest = restBoundsRef[0] ?: bounds?.get(folder.key)
                val visual = rest?.let { scaleRectAroundCenter(it, captured) }
                onOpen(visual, rest)
            })
            .clearAndSetSemantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(badge)
                .onGloballyPositioned { coords ->
                    val raw = coords.boundsInRoot()
                    val lift = visualDriver?.maxLift?.floatValue?.coerceIn(0f, 1f) ?: 0f
                    val pivot = stripPivot()
                    val rest =
                        if (lift > 0.001f && pivot != null) {
                            unscaleRectAroundCenter(raw, pivot, 1f - 0.025f * lift)
                        } else {
                            raw
                        }
                    if (lift <= 0.001f || restBoundsRef[0] == null) {
                        restBoundsRef[0] = rest
                        bounds?.put(folder.key, rest)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val hidden =
                            if (visualDriver != null) {
                                visualDriver.isBadgeHidden(folder.key) || hiddenFolderKey() == folder.key
                            } else {
                                folder.key in hiddenFolderKeys() || hiddenFolderKey() == folder.key
                            }
                        alpha = if (hidden) 0f else 1f
                        val s = pressScale.value * hoverScale.value
                        scaleX = s
                        scaleY = s
                    }
                    .notificationDot(dot, dotAlphaProvider),
                contentAlignment = Alignment.Center,
            ) {
                if (folder.single) {
                    AppGlyph(labels.first(), icons.firstOrNull(), badge)
                } else if (previewCount == 0) {
                    Canvas(Modifier.size(badge)) {
                        val ink = androidx.compose.ui.graphics.Color.Gray
                        drawCircle(ink.copy(alpha = 0.14f))
                        drawLine(ink, center.copy(x = size.width * 0.35f), center.copy(x = size.width * 0.65f), 2.dp.toPx())
                        drawLine(ink, center.copy(y = size.height * 0.35f), center.copy(y = size.height * 0.65f), 2.dp.toPx())
                    }
                } else IconBadge(badge) {
                when (previewCount) {
                    0, 1 -> {
                        val single = badge * FOLDER_PREVIEW_SINGLE_FRACTION
                        Box(Modifier.size(single), contentAlignment = Alignment.Center) {
                            labels.getOrNull(0)?.let { AppGlyph(it, icons.getOrNull(0), single) }
                        }
                    }
                    2 -> {
                        val pair = badge * FOLDER_PREVIEW_PAIR_FRACTION
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(badge * FOLDER_PREVIEW_PAIR_GAP_FRACTION),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (i in 0 until 2) {
                                Box(Modifier.size(pair), contentAlignment = Alignment.Center) {
                                    labels.getOrNull(i)?.let { AppGlyph(it, icons.getOrNull(i), pair) }
                                }
                            }
                        }
                    }
                    3 -> {
                        val tri = badge * FOLDER_PREVIEW_TRI_FRACTION
                        val gap = badge * FOLDER_PREVIEW_TRI_GAP_FRACTION
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            Box(Modifier.size(tri), contentAlignment = Alignment.Center) {
                                labels.getOrNull(0)?.let { AppGlyph(it, icons.getOrNull(0), tri) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                for (i in 1 until 3) {
                                    Box(Modifier.size(tri), contentAlignment = Alignment.Center) {
                                        labels.getOrNull(i)?.let { AppGlyph(it, icons.getOrNull(i), tri) }
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val inner = badge * FOLDER_PREVIEW_MEDALLION_GRID_INNER
                        val gap = inner * FOLDER_PREVIEW_GRID_GAP_FRACTION
                        val mini = (inner - gap) / 2f
                        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                            for (row in 0 until 2) {
                                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                    for (col in 0 until 2) {
                                        val i = row * 2 + col
                                        Box(Modifier.size(mini), contentAlignment = Alignment.Center) {
                                            labels.getOrNull(i)?.let { AppGlyph(it, icons.getOrNull(i), mini) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}
