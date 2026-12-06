package dev.omalauncher.ui.home

import android.content.ComponentName
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntRect
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Shortcut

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

internal data class OpenFolder(
    val ref: FolderRef,
    val anchor: Rect?,
    val phase: FolderPhase,
    val id: Any = Any(),
    val snapshot: Folder? = null,
    val removedEmpty: Boolean = false,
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

    val hasOpen: Boolean
        get() = active != null

    val hasVisible: Boolean
        get() = active != null || closing.isNotEmpty()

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
                    phase = FolderPhase.Opening,
                    snapshot = snapshot ?: match.snapshot,
                )
        } else {
            active =
                OpenFolder(
                    ref = ref,
                    anchor = anchor,
                    phase = FolderPhase.Opening,
                    snapshot = snapshot,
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
        closing = (closing.filterNot { it.id === cur.id } + nextClosing).takeLast(1)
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
            val nextClosing =
                cur.copy(
                    phase = FolderPhase.Closing,
                    snapshot = snapshot ?: cur.snapshot,
                    removedEmpty = true,
                )
            closing = (closing.filterNot { it.id === cur.id } + nextClosing).takeLast(1)
        }
    }

    fun closeAfterLaunch(liftProgress: androidx.compose.runtime.MutableFloatState? = null) {
        liftProgress?.floatValue = 0f
        naming = false
        selectedKey = null
        selectedBounds = null
        actionBarRect = null
        holding = false
        active = null
        closing = emptyList()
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
        closing = closing.filterNot { it.id === id }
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
}

internal fun folderTapResultWithHaptic(
    session: FolderSession,
    ref: FolderRef,
    anchor: Rect?,
    snapshot: Folder? = null,
    onHaptic: () -> Unit,
): FolderTapResult {
    val result = session.tap(ref, anchor, snapshot)
    if (result == FolderTapResult.Opened) onHaptic()
    return result
}
