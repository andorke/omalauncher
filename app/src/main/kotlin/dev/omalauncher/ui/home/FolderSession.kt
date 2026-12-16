package dev.omalauncher.ui.home

import android.content.ComponentName
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntRect
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Shortcut

internal const val MAX_CLOSING_FOLDERS = 3

internal enum class FolderTapResult { Opened, Dismissed }

internal sealed interface FolderRef {
    val key: String
}

internal data class HomeFolderRef(
    override val key: String,
) : FolderRef

internal data class DockFolderRef(
    val index: Int,
    override val key: String,
) : FolderRef

internal data class PinLocation(val page: Int?, val folder: FolderRef? = null, val index: Int = 0)

internal fun findPinLocation(
    grid: List<HomeItem>,
    dock: List<DockFolder>,
    shortcutKey: String,
    dockKey: String,
): PinLocation? {
    for (item in grid) {
        if (item is Shortcut && item.key == shortcutKey) return PinLocation(item.page)
        if (item is Folder) {
            val index = item.apps.indexOfFirst { it.key == shortcutKey }
            if (index >= 0) return PinLocation(item.page, HomeFolderRef(item.key), index)
        }
    }
    val normalized = normalizeDockAppKey(dockKey)
    for (folder in dock) {
        val index = folder.apps.indexOfFirst { normalizeDockAppKey(it.key) == normalized }
        if (index >= 0) return if (folder.single) PinLocation(null) else PinLocation(null, DockFolderRef(folder.index, folder.key), index)
    }
    return null
}

internal data class OpenFolder(
    val ref: FolderRef,
    val anchor: Rect?,
    val phase: FolderPhase,
    val id: Any = Any(),
    val snapshot: Folder? = null,
    val removedEmpty: Boolean = false,
    val restAnchor: Rect? = anchor,
    val initialIndex: Int = 0,
)

internal sealed interface CarrySource {
    data class Home(
        val shortcutKey: String,
    ) : CarrySource

    data class Dock(
        val folderIndex: Int,
        val appKey: String,
        val label: String,
    ) : CarrySource
}

internal fun dockAppKey(
    component: ComponentName,
    profile: Long?,
): String = component.flattenToShortString() + (profile?.let { "|$it" } ?: "")

internal fun normalizeDockAppKey(key: String): String {
    val rawComp = key.substringBefore('|').trim()
    val profile = key.substringAfter('|', "").trim().toLongOrNull()
    val slash = rawComp.indexOf('/')
    val normalizedComp =
        if (slash > 0 && slash < rawComp.lastIndex) {
            val pkg = rawComp.substring(0, slash)
            val cls = rawComp.substring(slash + 1)
            val shortCls = if (cls.startsWith("$pkg.")) cls.removePrefix(pkg) else cls
            "$pkg/$shortCls"
        } else {
            rawComp
        }
    return normalizedComp + (profile?.let { "|$it" } ?: "")
}

internal fun dockFolderAccepts(item: HomeItem): Boolean =
    item is Shortcut && item.component != null && item.linux == null && item.owl == null && item.androidShortcut == null

@Stable
internal class FolderVisualDriver {
    private class Slot {
        val progress = mutableFloatStateOf(0f)
        val badgeHidden = mutableStateOf(false)
    }

    private data class PanelTrack(
        val key: String,
        val progress: Float,
        val hideBadge: Boolean,
    )

    private val slots = HashMap<String, Slot>()
    private val panels = HashMap<Any, PanelTrack>()
    val maxLift: MutableFloatState = mutableFloatStateOf(0f)

    private fun slotFor(key: String): Slot = slots.getOrPut(key) { Slot() }

    fun progressOf(key: String): Float = slotFor(key).progress.floatValue

    fun isBadgeHidden(key: String): Boolean = slotFor(key).badgeHidden.value

    fun markRendered(
        id: Any,
        key: String,
        removedEmpty: Boolean = false,
    ) {
        val prev = panels[id]
        panels[id] = PanelTrack(key, prev?.progress ?: 0f, hideBadge = !removedEmpty)
        recomputeKey(key)
    }

    fun report(
        id: Any,
        key: String,
        progress: Float,
        removedEmpty: Boolean = false,
    ) {
        val clamped = progress.coerceIn(0f, 1f)
        val prevKey = panels[id]?.key
        if (clamped <= 0.0005f) {
            panels.remove(id)
        } else {
            panels[id] = PanelTrack(key, clamped, hideBadge = !removedEmpty)
        }
        if (prevKey != null && prevKey != key) recomputeKey(prevKey)
        recomputeKey(key)
        recomputeMax()
    }

    fun clearPanel(
        id: Any,
        key: String,
    ) {
        val prev = panels.remove(id)
        if (prev != null && prev.key != key) recomputeKey(prev.key)
        recomputeKey(key)
        recomputeMax()
    }

    fun remapDockAfterRemoval(removedIndex: Int) {
        val touched = HashSet<String>()
        for ((id, track) in panels.entries.toList()) {
            val idx = track.key.removePrefix("dock:").toIntOrNull() ?: continue
            if (idx == removedIndex) {
                panels[id] = track.copy(hideBadge = false)
                touched.add(track.key)
            } else if (idx > removedIndex) {
                val nextKey = "dock:${idx - 1}"
                panels[id] = track.copy(key = nextKey)
                touched.add(track.key)
                touched.add(nextKey)
            }
        }
        for (k in touched) recomputeKey(k)
        recomputeMax()
    }

    fun clearAll() {
        panels.clear()
        for (slot in slots.values) {
            slot.progress.floatValue = 0f
            slot.badgeHidden.value = false
        }
        maxLift.floatValue = 0f
    }

    private fun recomputeKey(key: String) {
        var best = 0f
        var hidden = false
        for (track in panels.values) {
            if (track.key == key) {
                if (track.progress > best) best = track.progress
                if (track.hideBadge) hidden = true
            }
        }
        val slot = slotFor(key)
        slot.progress.floatValue = best
        slot.badgeHidden.value = hidden
    }

    private fun recomputeMax() {
        var best = 0f
        for (track in panels.values) {
            if (track.progress > best) best = track.progress
        }
        maxLift.floatValue = best
    }
}

@Stable
internal class FolderSession {
    var active by mutableStateOf<OpenFolder?>(null)
        private set

    var closing by mutableStateOf<List<OpenFolder>>(emptyList())
        private set

    var naming by mutableStateOf(false)

    var selectedKey by mutableStateOf<String?>(null)

    var selectedBounds by mutableStateOf<android.graphics.Rect?>(null)

    var actionBarRect by mutableStateOf<IntRect?>(null)

    var holding by mutableStateOf(false)

    val visual = FolderVisualDriver()

    val hasOpen by derivedStateOf(structuralEqualityPolicy()) { active != null }

    val hasVisible by derivedStateOf(structuralEqualityPolicy()) { active != null || closing.isNotEmpty() }

    fun hiddenKeys(): Set<String> =
        buildSet {
            active?.takeUnless { it.removedEmpty }?.let { add(it.ref.key) }
            for (c in closing) {
                if (!c.removedEmpty) add(c.ref.key)
            }
        }

    fun tap(
        ref: FolderRef,
        anchor: Rect?,
        snapshot: Folder? = null,
        restAnchor: Rect? = anchor,
        initialIndex: Int = 0,
    ): FolderTapResult {
        if (active != null) {
            dismiss()
            return FolderTapResult.Dismissed
        }
        naming = false
        selectedKey = null
        selectedBounds = null
        actionBarRect = null
        val match = closing.lastOrNull { it.ref.key == ref.key && !it.removedEmpty }
        if (match != null) {
            closing = closing.filterNot { it.id === match.id }
            active =
                match.copy(
                    ref = ref,
                    anchor = anchor ?: match.anchor,
                    restAnchor = restAnchor ?: match.restAnchor ?: anchor ?: match.anchor,
                    phase = FolderPhase.Opening,
                    snapshot = snapshot ?: match.snapshot,
                    initialIndex = initialIndex,
                )
        } else {
            active =
                OpenFolder(
                    ref = ref,
                    anchor = anchor,
                    restAnchor = restAnchor ?: anchor,
                    phase = FolderPhase.Opening,
                    snapshot = snapshot,
                    initialIndex = initialIndex,
                )
        }
        return FolderTapResult.Opened
    }

    fun dismiss(snapshot: Folder? = null) {
        naming = false
        selectedKey = null
        selectedBounds = null
        actionBarRect = null
        val cur = active ?: return
        active = null
        val nextClosing = cur.copy(phase = FolderPhase.Closing, snapshot = snapshot ?: cur.snapshot)
        appendClosing(nextClosing)
    }

    fun closeEmpty(
        refKey: String,
        snapshot: Folder? = null,
    ) {
        val cur = active
        if (cur != null && cur.ref.key == refKey) {
            naming = false
            selectedKey = null
            selectedBounds = null
            actionBarRect = null
            active = null
            visual.report(cur.id, cur.ref.key, visual.progressOf(cur.ref.key), removedEmpty = true)
            val nextClosing =
                cur.copy(
                    phase = FolderPhase.Closing,
                    snapshot = snapshot ?: cur.snapshot,
                    removedEmpty = true,
                )
            appendClosing(nextClosing)
        }
    }

    fun closeImmediately(liftProgress: MutableFloatState? = null) {
        liftProgress?.floatValue = 0f
        visual.clearAll()
        naming = false
        selectedKey = null
        selectedBounds = null
        actionBarRect = null
        holding = false
        active = null
        closing = emptyList()
    }

    fun closeAfterLaunch(liftProgress: MutableFloatState? = null) {
        closeImmediately(liftProgress)
    }

    fun remapDockAfterRemoval(removedIndex: Int) {
        fun remap(entry: OpenFolder): OpenFolder {
            val ref = entry.ref as? DockFolderRef ?: return entry
            return when {
                ref.index == removedIndex -> entry.copy(removedEmpty = true)
                ref.index > removedIndex -> {
                    val nextIdx = ref.index - 1
                    entry.copy(ref = DockFolderRef(nextIdx, "dock:$nextIdx"))
                }
                else -> entry
            }
        }
        active = active?.let(::remap)
        closing = closing.map(::remap)
        visual.remapDockAfterRemoval(removedIndex)
    }

    fun startNaming() {
        if (active != null) {
            selectedKey = null
            naming = true
        }
    }

    fun stopNaming() {
        naming = false
    }

    fun markOpened(id: Any) {
        val cur = active
        if (cur != null && cur.id === id && cur.phase == FolderPhase.Opening) {
            active = cur.copy(phase = FolderPhase.Open)
        }
    }

    fun markClosed(id: Any) {
        val removed = closing.firstOrNull { it.id === id }
        closing = closing.filterNot { it.id === id }
        if (removed != null) visual.clearPanel(removed.id, removed.ref.key)
    }

    fun syncSnapshot(
        id: Any,
        folder: Folder,
    ) {
        val cur = active
        if (cur != null && cur.id === id) {
            if (cur.snapshot != folder) active = cur.copy(snapshot = folder)
            return
        }
    }

    private fun appendClosing(nextClosing: OpenFolder) {
        val combined = closing.filterNot { it.id === nextClosing.id } + nextClosing
        if (combined.size <= MAX_CLOSING_FOLDERS) {
            closing = combined
            return
        }
        val dropCount = combined.size - MAX_CLOSING_FOLDERS
        for (i in 0 until dropCount) {
            val dropped = combined[i]
            visual.clearPanel(dropped.id, dropped.ref.key)
        }
        closing = combined.subList(dropCount, combined.size)
    }
}

internal fun canOpenFolder(state: LauncherState): Boolean =
    state.folders.hasOpen ||
        (!state.overlayActive && !state.drawerDragging && !state.drawerShown && state.gridBridge?.pagerScrolling?.invoke() != true)

internal fun folderTapResultWithHaptic(
    session: FolderSession,
    ref: FolderRef,
    anchor: Rect?,
    snapshot: Folder? = null,
    restAnchor: Rect? = anchor,
    onHaptic: () -> Unit,
): FolderTapResult {
    val result = session.tap(ref, anchor, snapshot, restAnchor)
    if (result == FolderTapResult.Opened) onHaptic()
    return result
}
