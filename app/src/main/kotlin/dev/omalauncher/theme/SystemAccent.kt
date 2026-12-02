package dev.omalauncher.theme

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class SignalColors(
    val signal: Color,
    val signalHi: Color,
    val signalSoft: Color,
)

object SystemAccent {
    val AQUA_DARK = SignalColors(Color(0xFF85CED1), Color(0xFF9AE0E3), Color(0x2485CED1))
    val AQUA_LIGHT = SignalColors(Color(0xFF3B9AA0), Color(0xFF2A7F85), Color(0x1F3B9AA0))

    fun resolve(
        isNothing: Boolean,
        isLight: Boolean,
        source: String,
        liveWallpaperActive: Boolean,
        systemDark: SignalColors?,
        systemLight: SignalColors?,
        themeSignal: Color?,
        themeAccent: Color,
    ): SignalColors {
        if (!isNothing) return SignalColors(themeAccent, themeAccent, themeAccent.copy(alpha = 0.14f))
        val aqua = if (isLight) AQUA_LIGHT else AQUA_DARK
        return when (source) {
            "aqua" -> aqua
            "theme" -> themeSignal?.let { SignalColors(it, it, it.copy(alpha = if (isLight) 0.12f else 0.14f)) } ?: aqua
            else -> {
                if (liveWallpaperActive) return aqua
                val picked = if (isLight) systemLight else systemDark
                picked ?: aqua
            }
        }
    }

    fun read(baseContext: Context): Pair<SignalColors, SignalColors>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching {
            val dMain = Color(baseContext.getColor(android.R.color.system_accent1_200))
            val dHi = Color(baseContext.getColor(android.R.color.system_accent1_100))
            val lMain = Color(baseContext.getColor(android.R.color.system_accent1_600))
            val lHi = Color(baseContext.getColor(android.R.color.system_accent1_700))
            SignalColors(dMain, dHi, dMain.copy(alpha = 0.14f)) to SignalColors(lMain, lHi, lMain.copy(alpha = 0.12f))
        }.getOrNull()
    }
}
