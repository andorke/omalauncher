package dev.omalauncher.ui.home

import androidx.compose.runtime.mutableFloatStateOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DockFolderHostTest {
    @Test fun launchClosesBothPanelsWithoutWaitingForAFrame() {
        val first = DockFolder(0, "first", "", emptyList())
        val second = DockFolder(1, "second", "", emptyList())
        val host = DockFolderHost()
        host.open(first, null)
        host.switchTo(second, null)
        host.startNaming()
        assertTrue(host.naming)
        assertTrue(host.hiddenFolderKeys().size == 2)

        val lift = mutableFloatStateOf(1f)
        host.closeAfterLaunch(lift)

        assertEquals(0f, lift.floatValue, 0f)

        assertNull(host.active)
        assertNull(host.exiting)
        assertFalse(host.naming)
        assertTrue(host.hiddenFolderKeys().isEmpty())
    }
}
