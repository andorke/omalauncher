package dev.omalauncher.theme

import android.content.Context
import dev.omalauncher.ui.Appearance
import dev.omalauncher.ui.Palette
import org.json.JSONObject

data class AppearanceSnapshot(
    val theme: String?,
    val background: String?,
    val appTiles: Boolean,
    val cornerScale: Double,
    val tileBorderWidth: Double,
    val screenBorderWidth: Double,
    val monochromeIcons: Boolean,
    val iconLook: String,
    val wallpaperPattern: String,
    val accentSource: String,
    val themeMode: String = Style.THEME_MODE.default,
    val nothingSurface: String = Style.NOTHING_SURFACE.default,
) {
    fun toJson(): String =
        JSONObject()
            .put("theme", theme ?: JSONObject.NULL)
            .put("background", background ?: JSONObject.NULL)
            .put("appTiles", appTiles)
            .put("cornerScale", cornerScale)
            .put("tileBorderWidth", tileBorderWidth)
            .put("screenBorderWidth", screenBorderWidth)
            .put("monochromeIcons", monochromeIcons)
            .put("iconLook", iconLook)
            .put("wallpaperPattern", wallpaperPattern)
            .put("accentSource", accentSource)
            .put("themeMode", themeMode)
            .put("nothingSurface", nothingSurface)
            .toString()

    companion object {
        fun fromJson(raw: String?): AppearanceSnapshot? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val j = JSONObject(raw)
                AppearanceSnapshot(
                    theme = if (j.isNull("theme")) null else j.optString("theme").ifEmpty { null },
                    background = if (j.isNull("background")) null else j.optString("background").ifEmpty { null },
                    appTiles = j.optBoolean("appTiles", Style.APP_TILES.default),
                    cornerScale = j.optDouble("cornerScale", Style.CORNER_SCALE.default),
                    tileBorderWidth = j.optDouble("tileBorderWidth", Style.TILE_BORDER_WIDTH.default),
                    screenBorderWidth = j.optDouble("screenBorderWidth", Style.SCREEN_BORDER_WIDTH.default),
                    monochromeIcons = j.optBoolean("monochromeIcons", Style.MONOCHROME_ICONS.default),
                    iconLook = j.optString("iconLook", Style.ICON_LOOK.default),
                    wallpaperPattern = j.optString("wallpaperPattern", Style.WALLPAPER_PATTERN.default),
                    accentSource = j.optString("accentSource", Style.ACCENT_SOURCE.default),
                    themeMode = j.optString("themeMode", Style.THEME_MODE.default),
                    nothingSurface = j.optString("nothingSurface", Style.NOTHING_SURFACE.default),
                )
            }.getOrNull()
        }
    }
}

object AppearancePreset {
    private const val PREFS = "appearance_restore"
    private const val KEY = "snapshot"
    private val NOTHING_THEMES = setOf("nothing-dark", "nothing-light")

    fun toNothing(
        current: Style,
        isLight: Boolean,
    ): Pair<Style, AppearanceSnapshot> {
        val snap =
            AppearanceSnapshot(
                theme = current[Style.THEME],
                background = current[Style.BACKGROUND],
                appTiles = current[Style.APP_TILES],
                cornerScale = current[Style.CORNER_SCALE],
                tileBorderWidth = current[Style.TILE_BORDER_WIDTH],
                screenBorderWidth = current[Style.SCREEN_BORDER_WIDTH],
                monochromeIcons = current[Style.MONOCHROME_ICONS],
                iconLook = current[Style.ICON_LOOK],
                wallpaperPattern = current[Style.WALLPAPER_PATTERN],
                accentSource = current[Style.ACCENT_SOURCE],
                themeMode = current[Style.THEME_MODE],
                nothingSurface = current[Style.NOTHING_SURFACE],
            )
        val pickedTheme =
            current[Style.THEME]?.takeIf { it in NOTHING_THEMES }
                ?: if (isLight) "nothing-light" else "nothing-dark"
        val updated =
            current
                .with(Style.APPEARANCE, Appearance.Nothing.id)
                .with(Style.THEME, pickedTheme)
                .with(Style.THEME_MODE, Style.THEME_MODE.default)
                .with(Style.NOTHING_SURFACE, current[Style.NOTHING_SURFACE])
                .with(Style.BACKGROUND, null)
                .with(Style.APP_TILES, false)
                .with(Style.CORNER_SCALE, 1.0)
                .with(Style.TILE_BORDER_WIDTH, 1.0)
                .with(Style.SCREEN_BORDER_WIDTH, 1.0)
                .with(Style.MONOCHROME_ICONS, true)
                .with(Style.ICON_LOOK, "auto")
                .with(Style.WALLPAPER_PATTERN, "auto")
                .with(Style.ACCENT_SOURCE, "system")
        return updated to snap
    }

    fun toOmarchy(
        current: Style,
        snapshot: AppearanceSnapshot?,
    ): Style {
        val s = snapshot ?: return current.with(Style.APPEARANCE, Appearance.Omarchy.id)
        return current
            .with(Style.APPEARANCE, Appearance.Omarchy.id)
            .with(Style.THEME, s.theme)
            .with(Style.BACKGROUND, s.background)
            .with(Style.APP_TILES, s.appTiles)
            .with(Style.CORNER_SCALE, s.cornerScale)
            .with(Style.TILE_BORDER_WIDTH, s.tileBorderWidth)
            .with(Style.SCREEN_BORDER_WIDTH, s.screenBorderWidth)
            .with(Style.MONOCHROME_ICONS, s.monochromeIcons)
            .with(Style.ICON_LOOK, s.iconLook)
            .with(Style.WALLPAPER_PATTERN, s.wallpaperPattern)
            .with(Style.ACCENT_SOURCE, s.accentSource)
            .with(Style.THEME_MODE, s.themeMode)
            .with(Style.NOTHING_SURFACE, s.nothingSurface)
    }

    suspend fun switch(
        context: Context,
        styleStore: StyleStore,
        themes: ThemeStore,
        target: Appearance,
    ) {
        val current = styleStore.style
        if (Appearance.of(current[Style.APPEARANCE]) == target) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val next =
            when (target) {
                Appearance.Nothing -> {
                    val (updated, snap) = toNothing(current, Palette.effectiveIsLight)
                    prefs.edit().putString(KEY, snap.toJson()).apply()
                    updated
                }
                Appearance.Omarchy -> {
                    val snap = AppearanceSnapshot.fromJson(prefs.getString(KEY, null))
                    toOmarchy(current, snap)
                }
            }
        styleStore.update { next }
        themes.followStyle()
    }
}
