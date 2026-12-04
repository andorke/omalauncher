package dev.omalauncher.ui.home

import android.content.ComponentName
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.MenuItems
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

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
)

internal fun parseDockFolders(json: String): List<DockFolder> {
    if (json.isBlank()) return emptyList()
    return runCatching {
        val root = JSONObject(json)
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
                            val key = a.optString("key", "").trim()
                            if (key.isEmpty()) continue
                            val label = a.optString("label", "").trim().ifEmpty { key.substringAfterLast('.') }
                            add(DockApp(key = key, label = label))
                        }
                    }
                if (apps.isNotEmpty()) {
                    add(DockFolder(index = i, key = "dock:$i", name = name, apps = apps))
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

internal data class DockFolderRequest(
    val folder: DockFolder,
    val anchorRect: Rect?,
    val phase: FolderPhase,
    val removedEmpty: Boolean = false,
)

@Stable
internal class DockFolderHost {
    var active by mutableStateOf<DockFolderRequest?>(null)
    var naming by mutableStateOf(false)

    fun open(
        folder: DockFolder,
        anchorRect: Rect?,
    ) {
        naming = false
        active = DockFolderRequest(folder = folder, anchorRect = anchorRect, phase = FolderPhase.Opening)
    }

    fun startNaming() {
        if (active != null && active?.phase != FolderPhase.Closing) {
            naming = true
        }
    }

    fun stopNaming() {
        naming = false
    }

    fun updateActiveName(newName: String) {
        val cur = active ?: return
        active = cur.copy(folder = cur.folder.copy(name = newName.trim()))
    }

    fun updateActiveApps(nextApps: List<DockApp>) {
        val cur = active ?: return
        if (nextApps.isEmpty()) {
            naming = false
            active = cur.copy(phase = FolderPhase.Closing, removedEmpty = true)
        } else {
            active = cur.copy(folder = cur.folder.copy(apps = nextApps))
        }
    }

    fun markOpened(key: String) {
        val cur = active
        if (cur != null && cur.folder.key == key && cur.phase == FolderPhase.Opening) {
            active = cur.copy(phase = FolderPhase.Open)
        }
    }

    fun dismiss() {
        naming = false
        val cur = active ?: return
        if (cur.phase != FolderPhase.Closing) {
            active = cur.copy(phase = FolderPhase.Closing)
        }
    }

    fun markClosed(key: String) {
        val cur = active
        if (cur != null && cur.folder.key == key && cur.phase == FolderPhase.Closing) {
            naming = false
            active = null
        }
    }
}

@Stable
internal class DockFoldersState(
    private val filesDir: File,
    private val scope: CoroutineScope,
) {
    var folders by mutableStateOf<List<DockFolder>>(emptyList())
        internal set

    @Volatile
    internal var lastStamp: Long = Long.MIN_VALUE

    private val writeMutex = Mutex()

    fun rename(
        folderIndex: Int,
        newName: String,
    ) {
        val trimmed = newName.trim()
        folders = folders.map { f -> if (f.index == folderIndex) f.copy(name = trimmed) else f }
        mutateDockJson { renameDockFolderJson(it, folderIndex, trimmed) }
    }

    fun removeApp(
        folderIndex: Int,
        appIndex: Int,
    ) {
        val target = folders.firstOrNull { it.index == folderIndex } ?: return
        val remaining = target.apps.filterIndexed { i, _ -> i != appIndex }
        folders =
            if (remaining.isEmpty()) {
                folders.mapNotNull { f ->
                    when {
                        f.index == folderIndex -> null
                        f.index > folderIndex -> f.copy(index = f.index - 1, key = "dock:${f.index - 1}")
                        else -> f
                    }
                }
            } else {
                folders.map { f -> if (f.index == folderIndex) f.copy(apps = remaining) else f }
            }
        mutateDockJson { removeDockFolderAppJson(it, folderIndex, appIndex) }
    }

    fun moveApp(
        folderIndex: Int,
        fromIndex: Int,
        toIndex: Int,
    ) {
        folders =
            folders.map { f ->
                if (f.index != folderIndex || fromIndex !in f.apps.indices || toIndex !in f.apps.indices || fromIndex == toIndex) {
                    f
                } else {
                    val next = f.apps.toMutableList()
                    val item = next.removeAt(fromIndex)
                    next.add(toIndex, item)
                    f.copy(apps = next)
                }
            }
        mutateDockJson { reorderDockFolderAppJson(it, folderIndex, fromIndex, toIndex) }
    }

    private fun mutateDockJson(transform: (String) -> String?) {
        scope.launch(Dispatchers.IO) {
            writeMutex.withLock {
                val file = File(filesDir, "home/dock.json")
                if (!file.isFile) return@withLock
                val raw = runCatching { file.readText() }.getOrNull() ?: return@withLock
                val updated = transform(raw) ?: return@withLock
                runCatching {
                    val tmp = File(file.path + ".tmp")
                    tmp.writeText(updated)
                    tmp.renameTo(file)
                    lastStamp = file.lastModified()
                }
            }
        }
    }
}

@Composable
internal fun rememberDockFoldersState(filesDir: File): DockFoldersState {
    val scope = rememberCoroutineScope()
    val state = remember(filesDir, scope) { DockFoldersState(filesDir, scope) }
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumeTick++
        onPauseOrDispose {}
    }
    LaunchedEffect(filesDir, resumeTick) {
        val (stamp, parsed) =
            withContext(Dispatchers.IO) {
                val file = File(filesDir, "home/dock.json")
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
        if (parsed != null) {
            state.lastStamp = stamp
            state.folders = parsed
        }
    }
    return state
}

@Composable
internal fun PixelDockStrip(
    runtime: Runtime,
    folders: List<DockFolder>,
    onOpenFolder: (DockFolder, Rect?) -> Unit,
    hiddenFolderKey: () -> String? = { null },
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val visible = remember(folders) { folders.take(5) }
    Column(
        modifier
            .fillMaxWidth()
            .onSizeChanged { runtime.widgets.stripMeasured(false, it.height) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (LauncherStyle.isNothing) {
            val dotColor = scheme.outlineVariant.copy(alpha = 0.72f)
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = EdgeGap + 12.dp)
                    .height(6.dp),
            ) {
                val step = 7.dp.toPx()
                val radius = 1.dp.toPx()
                val cy = size.height * 0.5f
                var x = step * 0.5f
                while (x < size.width) {
                    drawCircle(dotColor, radius, Offset(x, cy))
                    x += step
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = EdgeGap)
                .height(56.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (folder in visible) {
                DockFolderCircle(
                    runtime = runtime,
                    folder = folder,
                    hiddenFolderKey = hiddenFolderKey,
                    onOpen = { bounds -> onOpenFolder(folder, bounds) },
                )
            }
        }
    }
}

@Composable
private fun DockFolderCircle(
    runtime: Runtime,
    folder: DockFolder,
    hiddenFolderKey: () -> String?,
    onOpen: (Rect?) -> Unit,
) {
    val homeFolder = remember(folder) { folder.toHomeFolder() }
    val preview = remember(homeFolder) { homeFolder.apps.take(4) }
    val mono = LauncherStyle.monochromeIcons
    val icons = preview.map { runtime.shortcutIcon(it, mono) }
    val labels = remember(preview, runtime.androidApps.labels) { preview.map { runtime.shortcutLabel(it) } }
    val dot = homeFolder.apps.any(runtime::hasDot)
    val spoken =
        if (folder.name.isNotBlank()) {
            stringResource(R.string.home_folder_named, folder.name)
        } else {
            stringResource(R.string.home_folder)
        }
    val boundsRef = remember { arrayOfNulls<Rect>(1) }
    val badge = 48.dp
    val previewCount = labels.size.coerceAtMost(4)
    Box(
        Modifier
            .size(54.dp)
            .graphicsLayer {
                alpha = if (hiddenFolderKey() == folder.key) 0f else 1f
            }
            .clearAndSetSemantics { contentDescription = spoken }
            .tactilePress(onTap = { onOpen(boundsRef[0]) }, hapticOnTap = true),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .onGloballyPositioned { coords -> boundsRef[0] = coords.boundsInRoot() }
                .notificationDot(dot),
        ) {
            IconBadge(badge) {
                when (previewCount) {
                    0, 1 -> {
                        val single = badge * 0.62f
                        Box(Modifier.size(single), contentAlignment = Alignment.Center) {
                            labels.getOrNull(0)?.let { AppGlyph(it, icons.getOrNull(0), single) }
                        }
                    }
                    2 -> {
                        val pair = badge * 0.40f
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(badge * 0.04f),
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
                        val tri = badge * 0.36f
                        val gap = badge * 0.03f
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
                        val inner = badge * 0.75f
                        val gap = inner * 0.05f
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

@Composable
internal fun DockFolderOverlay(
    runtime: Runtime,
    host: DockFolderHost,
    onRenameFolder: (Int, String) -> Unit,
    onRemoveApp: (Int, Int) -> Unit = { _, _ -> },
    onMoveApp: (Int, Int, Int) -> Unit = { _, _, _ -> },
    liftProgress: MutableFloatState? = null,
) {
    val active = host.active ?: return
    val density = LocalDensity.current
    val safeTop = WindowInsets.statusBars.getTop(density)
    val safeBottom = WindowInsets.navigationBars.getBottom(density) + with(density) { (PromptBarHeight + EdgeGap).roundToPx() }
    var selectedKey by remember(active.folder.key) { mutableStateOf<String?>(null) }
    var actionBarRect by remember(active.folder.key) { mutableStateOf<IntRect?>(null) }
    BackHandler(enabled = active.phase != FolderPhase.Closing && !host.naming) {
        if (selectedKey != null) selectedKey = null else host.dismiss()
    }
    val homeFolder = remember(active.folder) { active.folder.toHomeFolder() }
    val localAnchor = active.anchorRect
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .zIndex(8f),
    ) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val defaultGap = with(density) { HomeGap.roundToPx() }
        val defaultEdge = with(density) { EdgeGap.roundToPx() }
        val saved = runtime.widgets.layout.geometry
        val cellW = saved?.first?.takeIf { it > 0f } ?: ((width - defaultEdge * 2).coerceAtLeast(1) / 4f)
        val cellH = saved?.second?.takeIf { it > 0f } ?: (cellW * 1.12f)
        val gap = saved?.third ?: defaultGap
        val geometry =
            remember(homeFolder.key, homeFolder.apps.size, width, height, cellW, cellH, gap, localAnchor, safeTop, safeBottom) {
                FolderGeometry(
                    width = width,
                    height = height,
                    cellW = cellW,
                    cellH = cellH,
                    gap = gap,
                    count = homeFolder.apps.size,
                    density = density,
                    anchor = localAnchor?.center,
                    safeTop = safeTop,
                    safeBottom = safeBottom,
                )
            }
        val imeBottom = WindowInsets.ime.getBottom(density)
        val panelLift = if (host.naming && imeBottom > 0) (geometry.panel.bottom + with(density) { 12.dp.roundToPx() } - (height - imeBottom)).coerceAtLeast(0) else 0
        val hitPanel =
            IntRect(
                geometry.panel.left,
                geometry.panel.top - panelLift,
                geometry.panel.right,
                geometry.panel.bottom - panelLift,
            )
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(homeFolder.key, hitPanel) {
                    detectTapGestures { pos ->
                        if (actionBarRect?.has(pos) == true) return@detectTapGestures
                        if (selectedKey != null) {
                            selectedKey = null
                            return@detectTapGestures
                        }
                        if (!hitPanel.has(pos)) {
                            if (host.naming) host.stopNaming() else host.dismiss()
                        }
                    }
                },
        ) {
            val view = LocalView.current
            FolderPanel(
                folder = homeFolder,
                geometry = geometry,
                render = { item, placed, focused ->
                    val shortcut = item as Shortcut
                    ShortcutTile(
                        shortcut = shortcut,
                        label = runtime.shortcutLabel(shortcut),
                        icon = runtime.shortcutIcon(shortcut, LauncherStyle.monochromeIcons),
                        focused = focused,
                        modifier = placed,
                        onTap = {
                            if (selectedKey != null) {
                                selectedKey = null
                            } else {
                                runtime.open(shortcut, anchorView = view)
                            }
                        },
                        onLongPress = { selectedKey = shortcut.key },
                        onTapWithBounds = { bounds ->
                            if (selectedKey != null) {
                                selectedKey = null
                            } else {
                                runtime.open(shortcut, anchorView = view, sourceBounds = bounds)
                            }
                        },
                        paused = runtime.androidApps.paused(shortcut.profile),
                        clone = runtime.androidApps.cloned(shortcut.profile),
                        dot = runtime.hasDot(shortcut),
                    )
                },
                selected = selectedKey.takeIf { active.phase != FolderPhase.Closing },
                actions = { item ->
                    val shortcut = item as? Shortcut
                    val app = shortcut?.component?.let { runtime.androidApps.pinned(it, shortcut.profile) }
                    val appIdx = homeFolder.apps.indexOfFirst { it.key == item.key }
                    val (menu, offered) =
                        offeredShortcuts(item.key) {
                            app?.let { shortcutMenu(runtime, it, page = { 1 }, onOpen = { host.dismiss() }) }
                        }
                    if (offered != null) {
                        LauncherDirection {
                            Column {
                                if (menu != null && offered.isNotEmpty()) {
                                    MenuItems(emptyList(), { selectedKey = null }, minWidth = 160.dp, itemPadding = 12.dp) {
                                        ShortcutRows(offered, menu, { selectedKey = null }, TextSize.Item, rule = false)
                                    }
                                    Spacer(Modifier.height(6.dp))
                                }
                                EditBar {
                                    if (appIdx > 0) {
                                        EditAction(stringResource(R.string.editor_key_left)) {
                                            val nextApps = active.folder.apps.toMutableList()
                                            val moved = nextApps.removeAt(appIdx)
                                            nextApps.add(appIdx - 1, moved)
                                            onMoveApp(active.folder.index, appIdx, appIdx - 1)
                                            host.updateActiveApps(nextApps)
                                        }
                                    }
                                    if (appIdx in 0 until active.folder.apps.lastIndex) {
                                        EditAction(stringResource(R.string.editor_key_right)) {
                                            val nextApps = active.folder.apps.toMutableList()
                                            val moved = nextApps.removeAt(appIdx)
                                            nextApps.add(appIdx + 1, moved)
                                            onMoveApp(active.folder.index, appIdx, appIdx + 1)
                                            host.updateActiveApps(nextApps)
                                        }
                                    }
                                    if (app != null) {
                                        EditAction(stringResource(R.string.onesearch_action_info)) {
                                            selectedKey = null
                                            host.dismiss()
                                            runtime.androidApps.openInfo(app)
                                        }
                                    }
                                    if (appIdx >= 0) {
                                        EditAction(stringResource(R.string.home_remove), Palette.red) {
                                            selectedKey = null
                                            val remaining = active.folder.apps.filterIndexed { i, _ -> i != appIdx }
                                            onRemoveApp(active.folder.index, appIdx)
                                            host.updateActiveApps(remaining)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                onBar = { actionBarRect = it },
                naming = host.naming && active.phase != FolderPhase.Closing,
                onStartNaming = {
                    selectedKey = null
                    host.startNaming()
                },
                onName = { newName ->
                    onRenameFolder(active.folder.index, newName)
                    host.updateActiveName(newName)
                },
                onNamed = { host.stopNaming() },
                anchorRect = localAnchor,
                phase = active.phase,
                liftProgress = liftProgress,
                onOpened = { host.markOpened(homeFolder.key) },
                onClosed = {
                    selectedKey = null
                    host.markClosed(homeFolder.key)
                },
            )
        }
    }
}
