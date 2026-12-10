package dev.omalauncher.ui

import android.content.Context
import android.content.res.Configuration
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import dev.omalauncher.widgets.render.frost
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import dev.omalauncher.system.AppLanguage
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.theme.ColorSpec
import dev.omalauncher.theme.SignalColors
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.SystemAccent

fun hexColor(hex: String?): Color? {
    val h = hex?.trim()?.removePrefix("#") ?: return null
    val v = h.toLongOrNull(16) ?: return null
    return when (h.length) {
        6 -> Color(0xFF000000 or v)
        8 -> Color(v)
        else -> null
    }
}

private fun contrast(
    a: Color,
    b: Color,
): Float {
    val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
    return (light + 0.05f) / (dark + 0.05f)
}

@Immutable
class ThemePalette(
    colors: Map<String, String>,
) {
    val named: Map<String, Color> = colors.mapNotNull { (k, v) -> hexColor(v)?.let { k to it } }.toMap()

    private fun color(
        key: String,
        fallback: Long,
    ) = named[key] ?: Color(fallback)

    val isLight = colors["mode"] == "light"
    val background = color("background", 0xFF1A1B26)
    val surface = color("lighter_background", 0xFF24283B)
    val overlay = background.copy(alpha = 0.9f)
    val foreground = color("foreground", 0xFFC0CAF5)
    val muted =
        color("dark_foreground", 0xFF565F89).let { m ->
            // Omarchy's White theme: its dark_foreground is its lighter_background too.
            if (contrast(m, surface) < 1.2f) lerp(foreground, background, 0.5f) else m
        }
    val accent = color("accent", 0xFF7AA2F7)
    val border = color("muted", 0xFF414868)
    val red = color("red", 0xFFF7768E)
    val green = color("green", 0xFF9ECE6A)
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = TextSize.Body, color = foreground)
}

/** The defaults above match Tokyo Night. */
object Palette {
    var current by mutableStateOf(ThemePalette(emptyMap()))
        private set

    fun apply(theme: Map<String, String>) {
        current = ThemePalette(theme)
    }

    fun restore(palette: ThemePalette) {
        current = palette
    }

    fun named(name: String): Color? = current.named[name]

    val isLight get() = current.isLight
    val background get() = current.background
    val surface get() = current.surface
    val surfaceElevated get() = lerp(current.surface, current.foreground, if (current.isLight) 0.045f else 0.055f)
    val overlay get() = current.overlay
    val foreground get() = current.foreground
    val muted get() = current.muted
    val accent get() = current.accent
    val border get() = current.border
    val red get() = current.red
    val green get() = current.green

    var systemAccentDark by mutableStateOf<SignalColors?>(null)
        private set

    var systemAccentLight by mutableStateOf<SignalColors?>(null)
        private set

    var systemPaletteEpoch by mutableIntStateOf(0)
        private set

    var systemDark by mutableStateOf(true)
        private set

    var liveWallpaperActive by mutableStateOf(false)

    val effectiveIsLight: Boolean
        get() =
            resolveEffectiveLight(
                appearance = LauncherStyle.appearance,
                themeMode = LauncherStyle.themeMode,
                paletteIsLight = current.isLight,
                systemDark = systemDark,
            )

    fun refreshSystemConfig(baseContext: Context) {
        val uiMode = baseContext.resources?.configuration?.uiMode ?: 0
        systemDark = (uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO
        val pair = SystemAccent.read(baseContext)
        systemAccentDark = pair?.first
        systemAccentLight = pair?.second
        systemPaletteEpoch++
    }

    fun refreshSystemAccent(baseContext: Context) {
        refreshSystemConfig(baseContext)
    }

    val glass get() = (if (LauncherStyle.isNothing) surface else background).copy(alpha = LauncherStyle.style[Style.TILE_OPACITY].toFloat())
}

fun resolveEffectiveLight(
    appearance: Appearance,
    themeMode: ThemeMode,
    paletteIsLight: Boolean,
    systemDark: Boolean,
): Boolean =
    when (themeMode) {
        ThemeMode.Dark -> false
        ThemeMode.Light -> true
        ThemeMode.Auto -> if (appearance == Appearance.Nothing) !systemDark else paletteIsLight
    }

enum class ThemeMode(val id: String) {
    Auto("auto"),
    Dark("dark"),
    Light("light"),
    ;

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Auto
    }
}

enum class NothingSurface(val id: String) {
    Monet("monet"),
    Oled("oled"),
    Glass("glass"),
    ;

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Monet
    }
}

enum class Appearance(val id: String) {
    Omarchy("omarchy"),
    Nothing("nothing"),
    ;

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Omarchy
    }
}

enum class IconLook(val id: String) {
    Auto("auto"),
    Accent("accent"),
    Neutral("neutral"),
    Dots("dots"),
    ;

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Auto
    }
}

enum class WallpaperPattern(val id: String) {
    Auto("auto"),
    None("none"),
    Dots("dots"),
    ;

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Auto
    }
}

object LauncherStyle {
    var style by mutableStateOf(Style())

    var font by mutableStateOf<FontFamily>(FontFamily.Monospace)

    var dotFont by mutableStateOf<FontFamily>(FontFamily.Monospace)

    var nothingBodyFont by mutableStateOf<FontFamily>(FontFamily.SansSerif)

    val appearance get() = Appearance.of(style[Style.APPEARANCE])

    val isNothing get() = appearance == Appearance.Nothing

    val themeMode get() = ThemeMode.of(style[Style.THEME_MODE])

    val nothingSurface get() = NothingSurface.of(style[Style.NOTHING_SURFACE])

    val iconLook get() = IconLook.of(style[Style.ICON_LOOK])

    val iconShape get() = ExpressiveIconShape.of(style[Style.ICON_SHAPE])

    val resolvedIconLook
        get() =
            when (val l = iconLook) {
                IconLook.Auto -> if (isNothing) IconLook.Neutral else IconLook.Accent
                else -> l
            }

    val wallpaperPattern get() = WallpaperPattern.of(style[Style.WALLPAPER_PATTERN])

    val dotFieldActive
        get() =
            when (wallpaperPattern) {
                WallpaperPattern.Dots -> true
                WallpaperPattern.None -> false
                WallpaperPattern.Auto -> isNothing
            }

    val signalColors: SignalColors
        get() =
            SystemAccent.resolve(
                isNothing = isNothing,
                isLight = Palette.effectiveIsLight,
                source = style[Style.ACCENT_SOURCE],
                liveWallpaperActive = Palette.liveWallpaperActive,
                systemDark = Palette.systemAccentDark,
                systemLight = Palette.systemAccentLight,
                themeSignal = Palette.named("signal"),
                themeAccent = Palette.accent,
            )

    val signalColor get() = signalColors.signal

    val signalHiColor get() = signalColors.signalHi

    val signalSoftColor get() = signalColors.signalSoft

    val iconTint get() = if (resolvedIconLook == IconLook.Accent) signalColor else Palette.foreground

    val displayFont get() = if (isNothing) dotFont else font

    val bodyFont get() = if (isNothing && style[Style.FONT] == Style.SYSTEM_FONT) nothingBodyFont else font

    val monoFont get() = font

    val monochromeIcons get() = style[Style.MONOCHROME_ICONS]

    val bareAppIcons get() = !style[Style.APP_TILES]

    val recentApps get() = style[Style.RECENT_APPS]

    val emptyPageLeft get() = style[Style.EMPTY_PAGE_LEFT]

    val emptyPageRight get() = style[Style.EMPTY_PAGE_RIGHT]

    val leftFeed get() = style[Style.LEFT_FEED]

    val homePage get() = style[Style.HOME_PAGE]

    val forceSinglePage get() = style[Style.FORCE_SINGLE_PAGE]

    /** A foldable's cover screen's window is wider than tall while the phone stands upright. */
    val coverScreen get() = style[Style.COVER_SCREEN]

    val unfoldedLayout get() = style[Style.UNFOLDED_LAYOUT]

    val agentDeck
        get() =
            when (style[Style.AGENT_DECK]) {
                "on" -> true
                "off" -> false
                else -> isNothing
            }

    val agentDeckMode get() = style[Style.AGENT_DECK_MODE]

    val agentDeckStatusTop get() = style[Style.AGENT_DECK_STATUS_POS] == "top"

    val mascotName get() = style[Style.MASCOT_NAME]

    val mascot3d get() = style[Style.MASCOT_3D]

    val tileBorder: Color get() = color(style[Style.TILE_BORDER], Palette.border)

    val focusBorder: Color get() = color(style[Style.TILE_BORDER_FOCUSED], LauncherStyle.signalColor)

    val borderWidth: Dp get() = style[Style.TILE_BORDER_WIDTH].toFloat().dp

    val panelBorderWidth: Dp get() = style[Style.SCREEN_BORDER_WIDTH].toFloat().dp

    val focusWidth: Dp get() = maxOf(borderWidth, 2.dp)

    val cornerScale get() = style[Style.CORNER_SCALE].toFloat()

    fun shape(radius: Dp = 16.dp): Shape = cornerScale.let { if (it == 0f) RectangleShape else RoundedCornerShape(radius * it) }

    fun barFill(bar: Style.Bar): Color? {
        if (!style[bar.framed]) return null
        return color(style[bar.background], Palette.background).copy(alpha = style[bar.opacity].toFloat())
    }

    fun barLineWidth(bar: Style.Bar): Dp = style[bar.borderWidth].toFloat().dp

    fun barLine(bar: Style.Bar): Color? =
        when (val spec = style[bar.border]) {
            ColorSpec.NONE -> null
            ColorSpec.THEME -> tileBorder
            else -> color(spec, Palette.border)
        }

    private fun color(
        spec: String,
        theme: Color,
    ): Color =
        when {
            spec == ColorSpec.THEME -> theme
            spec == "signal" -> signalColor
            spec.startsWith("#") -> hexColor(spec) ?: theme
            else -> Palette.named(spec) ?: theme
        }
}

enum class Corners(
    /** What launchers before style.toml saved. */
    val id: String,
    @StringRes val label: Int,
    val scale: Float,
) {
    Edge("edge", R.string.style_corners_edge, 0f),
    Soft("soft", R.string.style_corners_soft, 0.5f),
    Round("round", R.string.style_corners_round, 1f),
    ;

    companion object {
        /** Also takes the enum names ("Round") launchers before versioning saved. */
        fun of(id: String?) = entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: Edge
    }
}

fun Modifier.frame(
    width: Dp,
    color: Color,
    fill: Color = Color.Transparent,
    radius: Dp = 16.dp,
): Modifier {
    val shape = LauncherStyle.shape(radius)
    // 0.dp is Compose's hairline, which border() still draws.
    return clip(shape).background(fill, shape).then(if (width > 0.dp) Modifier.border(width, color, shape) else Modifier)
}

/** Omarchy's gaps, like Hyprland's gaps_in and gaps_out, from style.toml. */
val HomeGap: Dp get() = LauncherStyle.style[Style.GAPS_IN].toFloat().dp

val EdgeGap: Dp get() = LauncherStyle.style[Style.GAPS_OUT].toFloat().dp

val PanelGap: Dp get() = LauncherStyle.style[Style.SCREEN_GAPS_OUT].toFloat().dp

val ReadingWidth = 640.dp

@Composable
fun Modifier.tile(focused: Boolean = false): Modifier =
    frost(if (LauncherStyle.style[Style.TILE_FROST]) Style.TILE_FROST_DP else 0.0) { 16f * LauncherStyle.cornerScale }.frame(
        if (focused) LauncherStyle.focusWidth else LauncherStyle.borderWidth,
        if (focused) LauncherStyle.focusBorder else LauncherStyle.tileBorder,
        Palette.glass,
    )

/**
 * Where the launcher runs right to left, Compose would write all text right to left, and a file called .config would
 * show as "config.".
 */
val Mono: TextStyle
    get() {
        val palette = Palette.current
        val font = LauncherStyle.bodyFont
        val rtl = AppLanguage.rightToLeft
        monoCache?.let { if (it.palette === palette && it.font === font && it.rtl == rtl) return it.style }
        val style = if (rtl) palette.mono.copy(fontFamily = font, textDirection = TextDirection.Content, textAlign = TextAlign.Right) else palette.mono.copy(fontFamily = font)
        return style.also { monoCache = MonoCache(palette, font, rtl, it) }
    }

val MonoCode: TextStyle
    get() = Mono.copy(fontFamily = LauncherStyle.monoFont)

val MonoLtr: TextStyle get() = if (AppLanguage.rightToLeft) MonoCode.copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.Left) else MonoCode

val Display: TextStyle
    get() =
        Mono.copy(
            fontFamily = LauncherStyle.displayFont,
            fontSize = TextSize.Title,
            letterSpacing = if (LauncherStyle.isNothing) 0.6.sp else 0.sp,
        )

val TextAlignEnd: TextAlign get() = if (AppLanguage.rightToLeft) TextAlign.Left else TextAlign.End

private var monoCache: MonoCache? = null

private class MonoCache(
    val palette: ThemePalette,
    val font: FontFamily,
    val rtl: Boolean,
    val style: TextStyle,
)

object TextSize {
    val Micro = 11.sp

    val Small = 12.5.sp

    val Body = 14.5.sp

    val Item = 15.5.sp

    val Large = 16.5.sp

    val Title = 18.5.sp
}

object NothingTokens {
    val CardRadius = 24.dp
    val InnerRadius = 16.dp
    val BubbleRadius = 16.dp
    val ComposerRadius = 999.dp
    val PillRadius = 999.dp
    val MinTouch = 48.dp
}

/**
 * The few Nerd Font glyphs omarchy uses that Android lacks: weather (U+E300–E3E3, see
 * weatherIcon()) plus the launcher's own [Glyph]s. A subset of Symbols Nerd Font 3.5.1, made
 * with pyftsubset; Weather Icons by Erik Flowers, SIL OFL 1.1; Material Design Icons, Apache 2.0.
 */
val NerdSymbols = FontFamily(Font(R.font.nerd_symbols))

object Glyph {
    /** nf-md-check 󰄬 */
    const val Check = "\uDB80\uDD2C"

    /** nf-md-close 󰅖 */
    const val Close = "\uDB80\uDD56"

    /** nf-md-chevron_down 󰅀 */
    const val ChevronDown = "\uDB80\uDD40"

    /** nf-md-chevron_right 󰅂 */
    const val ChevronRight = "\uDB80\uDD42"

    /** nf-md-chevron_up 󰅃 */
    const val ChevronUp = "\uDB80\uDD43"
}

fun applySystemBars(
    activity: androidx.activity.ComponentActivity,
    light: Boolean,
) {
    val transparent = android.graphics.Color.TRANSPARENT
    val style =
        if (light) {
            androidx.activity.SystemBarStyle.light(transparent, transparent)
        } else {
            androidx.activity.SystemBarStyle.dark(transparent)
        }
    activity.enableEdgeToEdge(style, style)
}

/** A fold puts the bars back as the window had them at the start: white icons on a theme that had turned light since. */
@Composable
fun SystemBarsEffect(activity: androidx.activity.ComponentActivity) {
    val configuration = LocalConfiguration.current
    LaunchedEffect(Palette.effectiveIsLight, Palette.systemPaletteEpoch, configuration) {
        applySystemBars(activity, Palette.effectiveIsLight)
    }
}

/** A swipe down from the top edge still brings a hidden status bar back for a moment, and the shade. */
fun showStatusBar(
    activity: android.app.Activity,
    shown: Boolean,
) {
    val bars = androidx.core.view.WindowCompat.getInsetsController(activity.window, activity.window.decorView)
    val status = androidx.core.view.WindowInsetsCompat.Type.statusBars()
    if (shown) {
        bars.show(status)
    } else {
        bars.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(status)
    }
}
