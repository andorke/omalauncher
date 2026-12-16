package dev.omalauncher

import android.content.ContextWrapper
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class LauncherUpdatesTest {
    @Test fun openingSettingsAndForcingACheckKeepApkUpdatesOff() {
        val updates = LauncherUpdates(ContextWrapper(null))
        for (force in listOf(false, true)) {
            updates.check(force)
            assertFalse(updates.checking)
            assertFalse(updates.available)
            assertFalse(updates.failed)
            assertNull(updates.version)
        }
    }
}
