package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderTapTargetsTest {
    @Test fun resolvesBothSourcesUsingCurrentRootBounds() {
        val targets = FolderTapTargets()
        var root = Offset(30f, 90f)
        var opened = ""
        targets.register("grid:a", Any(), { Rect(root, root + Offset(100f, 100f)) }) { opened = "grid" }
        targets.register("dock:b", Any(), { Rect(300f, 500f, 450f, 650f) }) { opened = "dock" }
        assertTrue(targets.openAt(Offset(40f, 100f), 144f))
        assertEquals("grid", opened)
        root = Offset(100f, 200f)
        assertFalse(targets.openAt(Offset(40f, 100f), 144f))
        assertTrue(targets.openAt(Offset(400f, 550f), 144f))
        assertEquals("dock", opened)
    }

    @Test fun oldDisposalCannotRemoveRecreatedTargetAndCurrentFolderIsExcluded() {
        val targets = FolderTapTargets()
        val old = Any()
        val current = Any()
        val rect = Rect(0f, 0f, 54f, 54f)
        var opens = 0
        targets.register("dock:a", old, { rect }) { opens++ }
        targets.register("dock:a", current, { rect }) { opens++ }
        targets.remove("dock:a", old)
        assertFalse(targets.openAt(rect.center, 48f, "dock:a"))
        assertTrue(targets.openAt(rect.center, 48f))
        targets.remove("dock:a", current)
        assertFalse(targets.openAt(rect.center, 48f))
        assertEquals(1, opens)
    }

    @Test fun overlappingTouchTargetsChooseTheClosestVisibleFolder() {
        val targets = FolderTapTargets()
        var opened = ""
        targets.register("a", Any(), { Rect(0f, 0f, 20f, 20f) }) { opened = "a" }
        targets.register("b", Any(), { Rect(30f, 0f, 50f, 20f) }) { opened = "b" }
        targets.register("hidden", Any(), { Rect.Zero }) { opened = "hidden" }
        assertTrue(targets.openAt(Offset(28f, 10f), 48f))
        assertEquals("b", opened)
    }
}
