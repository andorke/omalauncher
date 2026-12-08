package dev.omalauncher.system.devicecontrol.virtualscreen

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Process
import androidx.annotation.RequiresApi

class FakeShellContext(
    base: Context,
) : ContextWrapper(base) {
    override fun getPackageName(): String = SHELL_PACKAGE

    override fun getOpPackageName(): String = SHELL_PACKAGE

    override fun getApplicationContext(): Context = this

    @RequiresApi(Build.VERSION_CODES.S)
    override fun getAttributionSource(): AttributionSource =
        AttributionSource.Builder(Process.SHELL_UID)
            .setPackageName(SHELL_PACKAGE)
            .build()

    companion object {
        const val SHELL_PACKAGE = "com.android.shell"
    }
}
