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

@Immutable
data class AccentPreset(
    val id: String,
    val dark: SignalColors,
    val light: SignalColors,
)

object SystemAccent {
    val AQUA_DARK = SignalColors(Color(0xFF85CED1), Color(0xFF9AE0E3), Color(0x2485CED1))
    val AQUA_LIGHT = SignalColors(Color(0xFF3B9AA0), Color(0xFF2A7F85), Color(0x1F3B9AA0))

    val PRESETS: List<AccentPreset> =
        listOf(
            AccentPreset("aqua", AQUA_DARK, AQUA_LIGHT),
            AccentPreset(
                "violet",
                SignalColors(Color(0xFFB794F4), Color(0xFFD6BCFA), Color(0x26B794F4)),
                SignalColors(Color(0xFF6D42C7), Color(0xFF5530A8), Color(0x206D42C7)),
            ),
            AccentPreset(
                "sage",
                SignalColors(Color(0xFF8ED4A8), Color(0xFFB4E8C7), Color(0x268ED4A8)),
                SignalColors(Color(0xFF27734A), Color(0xFF1C5938), Color(0x2027734A)),
            ),
            AccentPreset(
                "sand",
                SignalColors(Color(0xFFE8C088), Color(0xFFF5D8AD), Color(0x26E8C088)),
                SignalColors(Color(0xFF9A6319), Color(0xFF7B4E11), Color(0x209A6319)),
            ),
            AccentPreset(
                "red",
                SignalColors(Color(0xFFFF5555), Color(0xFFFF8080), Color(0x26FF5555)),
                SignalColors(Color(0xFFD71921), Color(0xFFB2131A), Color(0x20D71921)),
            ),
            AccentPreset(
                "blue",
                SignalColors(Color(0xFF7AA8FF), Color(0xFFA6C5FF), Color(0x267AA8FF)),
                SignalColors(Color(0xFF2563EB), Color(0xFF1D4ED8), Color(0x202563EB)),
            ),
            AccentPreset(
                "rose",
                SignalColors(Color(0xFFF48FB1), Color(0xFFF8BBD0), Color(0x26F48FB1)),
                SignalColors(Color(0xFFC2185B), Color(0xFF9C1148), Color(0x20C2185B)),
            ),
        )

    private val PRESET_BY_ID: Map<String, AccentPreset> = PRESETS.associateBy { it.id }

    val CHOICES: List<String> = listOf("system") + PRESETS.map { it.id } + listOf("theme")

    fun presetOf(id: String): AccentPreset? = PRESET_BY_ID[id]

    fun swatchColor(
        id: String,
        isLight: Boolean,
        systemDark: SignalColors?,
        systemLight: SignalColors?,
        themeAccent: Color,
    ): Color =
        when (id) {
            "system" -> (if (isLight) systemLight else systemDark)?.signal ?: if (isLight) AQUA_LIGHT.signal else AQUA_DARK.signal
            "theme" -> themeAccent
            else -> presetOf(id)?.let { if (isLight) it.light.signal else it.dark.signal } ?: themeAccent
        }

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
        presetOf(source)?.let { preset ->
            return if (isLight) preset.light else preset.dark
        }
        if (!isNothing) return SignalColors(themeAccent, themeAccent, themeAccent.copy(alpha = 0.14f))
        val aqua = if (isLight) AQUA_LIGHT else AQUA_DARK
        return when (source) {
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
