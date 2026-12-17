package dev.omalauncher

import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LauncherIconTest {
    @Test fun changingThemeKeepsTheSameLauncherEnabledAndDoesNotRepeat() {
        val default = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        val enabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        assertEquals(enabled, launcherIconState(default, dark = true))
        assertEquals(default, launcherIconState(enabled, dark = false))
        assertNull(launcherIconState(default, dark = false))
        assertNull(launcherIconState(enabled, dark = true))
    }

    @Test fun switchingThemeNeverReenablesADisabledLauncher() {
        for (state in listOf(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED,
        )) {
            assertNull(launcherIconState(state, dark = true))
            assertNull(launcherIconState(state, dark = false))
        }
    }
}
