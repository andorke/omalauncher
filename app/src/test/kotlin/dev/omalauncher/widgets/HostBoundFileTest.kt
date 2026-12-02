package dev.omalauncher.widgets

import dev.omalauncher.widgets.runtime.resolveHostBoundPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class HostBoundFileTest {
    @Test fun resolvesHostBoundConfigPathsWithoutLinuxAndRejectsUnboundPaths() {
        val homeDir = File("/tmp/host-home")
        val binds = mapOf("/root/.config/omalauncher/home" to homeDir)
        assertEquals(File(homeDir, "dock.json").canonicalFile, resolveHostBoundPath("~/.config/omalauncher/home/dock.json", binds)?.canonicalFile)
        assertNull(resolveHostBoundPath("~/projects/foo.json", binds))
        assertNull(resolveHostBoundPath("~/.config/omalauncher/home/../escape.json", binds))
        assertNull(resolveHostBoundPath("relative/dock.json", binds))
    }
}
