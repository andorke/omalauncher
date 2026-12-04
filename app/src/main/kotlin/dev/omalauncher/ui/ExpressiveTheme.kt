package dev.omalauncher.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.ai.elements.ui.theme.AiElementsTheme
import dev.omalauncher.theme.Style

val LocalOmalauncherThemeApplied = staticCompositionLocalOf { false }

@Composable
fun OmalauncherExpressiveTheme(content: @Composable () -> Unit) {
    if (LocalOmalauncherThemeApplied.current) {
        content()
        return
    }
    val context = LocalContext.current
    val isNothing = LauncherStyle.isNothing
    val isLight = Palette.isLight
    val accentSource = LauncherStyle.style[Style.ACCENT_SOURCE]
    val useDynamic = isNothing && accentSource == "system" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val palette = Palette.current
    val signal = LauncherStyle.signalColor
    val signalHi = LauncherStyle.signalHiColor
    val cornerScale = if (isNothing) 1f else LauncherStyle.cornerScale.coerceIn(0f, 1f)

    val colorScheme =
        remember(useDynamic, isNothing, isLight, palette, signal, signalHi) {
            if (useDynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val base = if (isLight) dynamicLightColorScheme(context) else dynamicDarkColorScheme(context)
                if (isLight) {
                    base.copy(
                        background = lerp(base.background, palette.background, 0.35f),
                        surface = lerp(base.surface, palette.background, 0.35f),
                    )
                } else {
                    base.copy(
                        background = lerp(base.background, palette.background, 0.45f),
                        surface = lerp(base.surface, palette.background, 0.45f),
                    )
                }
            } else {
                buildPaletteColorScheme(palette, signal, signalHi, isLight)
            }
        }

    val shapes =
        remember(cornerScale) {
            Shapes(
                extraSmall = RoundedCornerShape(8.dp * cornerScale),
                small = RoundedCornerShape(12.dp * cornerScale),
                medium = RoundedCornerShape(18.dp * cornerScale),
                large = RoundedCornerShape(24.dp * cornerScale),
                extraLarge = RoundedCornerShape(28.dp * cornerScale),
            )
        }

    AiElementsTheme(
        darkTheme = !isLight,
        dynamicColor = useDynamic,
        fontFamily = LauncherStyle.bodyFont,
        codeFontFamily = LauncherStyle.monoFont,
        colorScheme = colorScheme,
        shapes = shapes,
        openLinksInCustomTabs = context is Activity,
    ) {
        CompositionLocalProvider(LocalOmalauncherThemeApplied provides true, content = content)
    }
}

private fun onColorFor(bg: Color): Color = if (bg.luminance() > 0.42f) Color(0xFF111216) else Color(0xFFF6F7FA)

private fun buildPaletteColorScheme(
    palette: ThemePalette,
    primary: Color,
    tertiary: Color,
    isLight: Boolean,
): ColorScheme {
    val baseBg = palette.background
    val fg = palette.foreground
    val surf = palette.surface
    val muted = palette.muted
    val border = palette.border
    val err = palette.red
    val bg = lerp(baseBg, primary, if (isLight) 0.03f else 0.025f)
    val primaryContainer = if (isLight) lerp(Color.White, primary, 0.22f) else lerp(surf, primary, 0.34f)
    val secondaryContainer = lerp(surf, primary, if (isLight) 0.12f else 0.16f)
    val tertiaryContainer = lerp(surf, tertiary, if (isLight) 0.18f else 0.28f)
    val errorContainer = lerp(surf, err, if (isLight) 0.16f else 0.26f)
    val lowest = if (isLight) Color.White else lerp(bg, Color.Black, 0.25f)
    val low = lerp(lerp(bg, surf, 0.72f), primary, if (isLight) 0.04f else 0.045f)
    val mid = lerp(surf, primary, if (isLight) 0.055f else 0.06f)
    val high = lerp(lerp(surf, fg, if (isLight) 0.045f else 0.065f), primary, if (isLight) 0.075f else 0.085f)
    val highest = lerp(lerp(surf, fg, if (isLight) 0.09f else 0.12f), primary, if (isLight) 0.10f else 0.11f)
    val tintedOutline = lerp(border, primary, 0.22f)
    val tintedOutlineVariant = lerp(border, primary, 0.18f).copy(alpha = if (isLight) 0.60f else 0.62f)

    return if (isLight) {
        lightColorScheme(
            primary = primary,
            onPrimary = onColorFor(primary),
            primaryContainer = primaryContainer,
            onPrimaryContainer = onColorFor(primaryContainer),
            secondary = muted,
            onSecondary = onColorFor(muted),
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = fg,
            tertiary = tertiary,
            onTertiary = onColorFor(tertiary),
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onColorFor(tertiaryContainer),
            background = bg,
            onBackground = fg,
            surface = bg,
            onSurface = fg,
            surfaceVariant = high,
            onSurfaceVariant = muted,
            surfaceContainerLowest = lowest,
            surfaceContainerLow = low,
            surfaceContainer = mid,
            surfaceContainerHigh = high,
            surfaceContainerHighest = highest,
            outline = tintedOutline,
            outlineVariant = tintedOutlineVariant,
            error = err,
            onError = onColorFor(err),
            errorContainer = errorContainer,
            onErrorContainer = onColorFor(errorContainer),
        )
    } else {
        darkColorScheme(
            primary = primary,
            onPrimary = onColorFor(primary),
            primaryContainer = primaryContainer,
            onPrimaryContainer = onColorFor(primaryContainer),
            secondary = muted,
            onSecondary = onColorFor(muted),
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = fg,
            tertiary = tertiary,
            onTertiary = onColorFor(tertiary),
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onColorFor(tertiaryContainer),
            background = bg,
            onBackground = fg,
            surface = bg,
            onSurface = fg,
            surfaceVariant = high,
            onSurfaceVariant = muted,
            surfaceContainerLowest = lowest,
            surfaceContainerLow = low,
            surfaceContainer = mid,
            surfaceContainerHigh = high,
            surfaceContainerHighest = highest,
            outline = tintedOutline,
            outlineVariant = tintedOutlineVariant,
            error = err,
            onError = onColorFor(err),
            errorContainer = errorContainer,
            onErrorContainer = onColorFor(errorContainer),
        )
    }
}
