package dev.omalauncher.ui

import android.app.Activity
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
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

@Immutable
data class NothingSurfaceColors(
    val backdrop: Color,
    val deckFill: Color,
    val cardFill: Color,
    val headerPillFill: Color,
    val promptBarFill: Color,
    val folderFill: Color,
    val menuFill: Color,
    val drawerBg: Color,
    val userBubbleFill: Color,
    val userBubbleFg: Color,
    val border: Color,
    val borderStrong: Color,
    val signal: Color,
    val onSignal: Color,
    val dotTint: Color,
    val dotBg: Color,
    val isLight: Boolean,
    val surface: NothingSurface,
)

private val DefaultDarkSurfaceColors =
    NothingSurfaceColors(
        backdrop = Color.Black,
        deckFill = Color(0xFF111113),
        cardFill = Color(0xFF19191C),
        headerPillFill = Color(0xFF232428),
        promptBarFill = Color(0xFF1E1F23),
        folderFill = Color(0xFF17181B),
        menuFill = Color(0xFF191A1E),
        drawerBg = Color(0xFF0A0A0C),
        userBubbleFill = Color(0xFF2B2C31),
        userBubbleFg = Color(0xFFF6F7FA),
        border = Color(0x24FFFFFF),
        borderStrong = Color(0x3DFFFFFF),
        signal = Color(0xFFD71921),
        onSignal = Color.White,
        dotTint = Color(0xFFD0D0D6),
        dotBg = Color.Black,
        isLight = false,
        surface = NothingSurface.Monet,
    )

val LocalNothingSurfaceColors = compositionLocalOf { DefaultDarkSurfaceColors }

fun buildNothingSurfaceColors(
    scheme: ColorScheme,
    surface: NothingSurface,
    isLight: Boolean,
): NothingSurfaceColors =
    when (surface) {
        NothingSurface.Monet ->
            NothingSurfaceColors(
                backdrop = if (isLight) scheme.background else Color.Black,
                deckFill = scheme.surfaceContainerLow,
                cardFill = scheme.surfaceContainer,
                headerPillFill = scheme.surfaceContainerHigh,
                promptBarFill = scheme.surfaceContainerHigh,
                folderFill = scheme.surfaceContainer,
                menuFill = scheme.surfaceContainerHigh,
                drawerBg = scheme.surfaceContainerLowest,
                userBubbleFill = scheme.primaryContainer,
                userBubbleFg = scheme.onPrimaryContainer,
                border = scheme.outlineVariant.copy(alpha = if (isLight) 0.72f else 0.60f),
                borderStrong = scheme.outline.copy(alpha = if (isLight) 0.65f else 0.55f),
                signal = scheme.primary,
                onSignal = scheme.onPrimary,
                dotTint = lerp(scheme.onSurfaceVariant, scheme.primary, 0.25f),
                dotBg = if (isLight) scheme.background else Color.Black,
                isLight = isLight,
                surface = surface,
            )

        NothingSurface.Oled ->
            if (isLight) {
                NothingSurfaceColors(
                    backdrop = Color(0xFFF2F2EF),
                    deckFill = Color.White,
                    cardFill = Color(0xFFECECE8),
                    headerPillFill = Color(0xFFE4E4DF),
                    promptBarFill = Color.White,
                    folderFill = Color(0xFFF8F8F5),
                    menuFill = Color.White,
                    drawerBg = Color(0xFFF2F2EF),
                    userBubbleFill = scheme.primaryContainer,
                    userBubbleFg = scheme.onPrimaryContainer,
                    border = Color(0x1F000000),
                    borderStrong = Color(0x38000000),
                    signal = scheme.primary,
                    onSignal = scheme.onPrimary,
                    dotTint = Color(0xFF141416),
                    dotBg = Color(0xFFF2F2EF),
                    isLight = true,
                    surface = surface,
                )
            } else {
                NothingSurfaceColors(
                    backdrop = Color.Black,
                    deckFill = Color(0xFF0E0F12),
                    cardFill = Color(0xFF16171B),
                    headerPillFill = Color(0xFF1E2025),
                    promptBarFill = Color(0xFF16171B),
                    folderFill = Color(0xFF121316),
                    menuFill = Color(0xFF16171B),
                    drawerBg = Color.Black,
                    userBubbleFill = scheme.primaryContainer,
                    userBubbleFg = scheme.onPrimaryContainer,
                    border = Color(0x1FFFFFFF),
                    borderStrong = Color(0x38FFFFFF),
                    signal = scheme.primary,
                    onSignal = scheme.onPrimary,
                    dotTint = Color(0xFFE6E6EC),
                    dotBg = Color.Black,
                    isLight = false,
                    surface = surface,
                )
            }

        NothingSurface.Glass ->
            NothingSurfaceColors(
                backdrop = Color.Transparent,
                deckFill = scheme.surfaceContainerLow.copy(alpha = if (isLight) 0.80f else 0.74f),
                cardFill = scheme.surfaceContainer.copy(alpha = if (isLight) 0.82f else 0.76f),
                headerPillFill = scheme.surfaceContainerHigh.copy(alpha = if (isLight) 0.90f else 0.86f),
                promptBarFill = scheme.surfaceContainerHigh.copy(alpha = if (isLight) 0.86f else 0.82f),
                folderFill = scheme.surfaceContainer.copy(alpha = if (isLight) 0.86f else 0.82f),
                menuFill = scheme.surfaceContainerHigh.copy(alpha = if (isLight) 0.90f else 0.86f),
                drawerBg = scheme.surfaceContainerLowest.copy(alpha = if (isLight) 0.94f else 0.92f),
                userBubbleFill = scheme.primaryContainer.copy(alpha = 0.92f),
                userBubbleFg = scheme.onPrimaryContainer,
                border = if (isLight) Color(0x28000000) else Color(0x2BFFFFFF),
                borderStrong = if (isLight) Color(0x42000000) else Color(0x47FFFFFF),
                signal = scheme.primary,
                onSignal = scheme.onPrimary,
                dotTint = lerp(scheme.onSurface, scheme.primary, 0.22f),
                dotBg = (if (isLight) scheme.background else Color.Black).copy(alpha = if (isLight) 0.56f else 0.64f),
                isLight = isLight,
                surface = surface,
            )
    }

@Composable
private fun animateNothingSurfaceColors(
    target: NothingSurfaceColors,
    reduceMotion: Boolean,
): NothingSurfaceColors {
    if (reduceMotion) return target
    val spec = MotionSpecs.colorSpec(reduceMotion = false)
    val backdrop by animateColorAsState(target.backdrop, spec, label = "sBackdrop")
    val deckFill by animateColorAsState(target.deckFill, spec, label = "sDeckFill")
    val cardFill by animateColorAsState(target.cardFill, spec, label = "sCardFill")
    val headerPillFill by animateColorAsState(target.headerPillFill, spec, label = "sHeaderPill")
    val promptBarFill by animateColorAsState(target.promptBarFill, spec, label = "sPromptBar")
    val folderFill by animateColorAsState(target.folderFill, spec, label = "sFolderFill")
    val menuFill by animateColorAsState(target.menuFill, spec, label = "sMenuFill")
    val drawerBg by animateColorAsState(target.drawerBg, spec, label = "sDrawerBg")
    val userBubbleFill by animateColorAsState(target.userBubbleFill, spec, label = "sUserBubble")
    val userBubbleFg by animateColorAsState(target.userBubbleFg, spec, label = "sUserBubbleFg")
    val border by animateColorAsState(target.border, spec, label = "sBorder")
    val borderStrong by animateColorAsState(target.borderStrong, spec, label = "sBorderStrong")
    val signal by animateColorAsState(target.signal, spec, label = "sSignal")
    val onSignal by animateColorAsState(target.onSignal, spec, label = "sOnSignal")
    val dotTint by animateColorAsState(target.dotTint, spec, label = "sDotTint")
    val dotBg by animateColorAsState(target.dotBg, spec, label = "sDotBg")
    return target.copy(
        backdrop = backdrop,
        deckFill = deckFill,
        cardFill = cardFill,
        headerPillFill = headerPillFill,
        promptBarFill = promptBarFill,
        folderFill = folderFill,
        menuFill = menuFill,
        drawerBg = drawerBg,
        userBubbleFill = userBubbleFill,
        userBubbleFg = userBubbleFg,
        border = border,
        borderStrong = borderStrong,
        signal = signal,
        onSignal = onSignal,
        dotTint = dotTint,
        dotBg = dotBg,
    )
}

internal fun buildAssistantSurfaceColors(scheme: ColorScheme, surface: NothingSurface): NothingSurfaceColors =
    buildNothingSurfaceColors(scheme, surface, isLight = false).copy(
        backdrop = Color.Black,
        deckFill = Color.Black,
        dotBg = Color.Black,
    )

@Composable
fun OmalauncherExpressiveTheme(assistant: Boolean = false, content: @Composable () -> Unit) {
    if (LocalOmalauncherThemeApplied.current && !assistant) {
        content()
        return
    }
    val context = LocalContext.current
    val isNothing = LauncherStyle.isNothing
    val isLight = !assistant && Palette.effectiveIsLight
    val epoch = Palette.systemPaletteEpoch
    val surfaceMode = LauncherStyle.nothingSurface
    val accentSource = LauncherStyle.style[Style.ACCENT_SOURCE]
    val useDynamic = isNothing && accentSource == "system" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val palette = Palette.current
    val signal = LauncherStyle.signalColor
    val signalHi = LauncherStyle.signalHiColor
    val cornerScale = if (isNothing) 1f else LauncherStyle.cornerScale.coerceIn(0f, 1f)
    val reduceMotion = LocalReduceMotion.current

    val colorScheme =
        remember(useDynamic, isNothing, isLight, epoch, surfaceMode, palette, signal, signalHi, assistant) {
            if (useDynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val base = if (isLight) dynamicLightColorScheme(context) else dynamicDarkColorScheme(context)
                if (isLight) {
                    base
                } else {
                    base.copy(background = Color.Black, surface = base.surfaceContainerLowest)
                }
            } else {
                buildPaletteColorScheme(palette, signal, signalHi, isLight, isNothing || assistant)
            }
        }

    val targetSurfaceColors =
        remember(colorScheme, surfaceMode, isLight, assistant) {
            if (assistant) buildAssistantSurfaceColors(colorScheme, surfaceMode)
            else buildNothingSurfaceColors(colorScheme, surfaceMode, isLight)
        }
    val surfaceColors = animateNothingSurfaceColors(targetSurfaceColors, reduceMotion)

    val shapes =
        remember(cornerScale) {
            Shapes(
                extraSmall = RoundedCornerShape(8.dp * cornerScale),
                small = RoundedCornerShape(12.dp * cornerScale),
                medium = RoundedCornerShape(16.dp * cornerScale),
                large = RoundedCornerShape(24.dp * cornerScale),
                extraLarge = RoundedCornerShape(24.dp * cornerScale),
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
        CompositionLocalProvider(
            LocalOmalauncherThemeApplied provides true,
            LocalNothingSurfaceColors provides surfaceColors,
            content = content,
        )
    }
}

private fun onColorFor(bg: Color): Color = if (bg.luminance() > 0.42f) Color(0xFF111216) else Color(0xFFF6F7FA)

internal fun buildPaletteColorScheme(
    palette: ThemePalette,
    primary: Color,
    tertiary: Color,
    isLight: Boolean,
    isNothing: Boolean = true,
): ColorScheme {
    val err = palette.red
    if (isNothing) {
        val bg = if (isLight) Color(0xFFF2F2EF) else Color.Black
        val fg = if (isLight) Color(0xFF0A0A0C) else Color(0xFFF5F5F7)
        val muted = if (isLight) Color(0xFF5E5E66) else Color(0xFF98989F)
        val lowest = if (isLight) Color(0xFFF2F2EF) else Color(0xFF0A0A0C)
        val low = if (isLight) Color.White else Color(0xFF111113)
        val mid = if (isLight) Color(0xFFE9E9E6) else Color(0xFF19191C)
        val high = if (isLight) Color(0xFFDFDFDC) else Color(0xFF232428)
        val highest = if (isLight) Color(0xFFD4D4D0) else Color(0xFF2D2E33)
        val outline = if (isLight) Color(0x38000000) else Color(0x3DFFFFFF)
        val outlineVariant = if (isLight) Color(0x1F000000) else Color(0x24FFFFFF)
        val primaryContainer = if (isLight) lerp(Color.White, primary, 0.22f) else lerp(mid, primary, 0.30f)
        val secondaryContainer = high
        val tertiaryContainer = lerp(mid, tertiary, if (isLight) 0.16f else 0.24f)
        val errorContainer = lerp(mid, err, if (isLight) 0.16f else 0.26f)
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
                outline = outline,
                outlineVariant = outlineVariant,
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
                surface = lowest,
                onSurface = fg,
                surfaceVariant = high,
                onSurfaceVariant = muted,
                surfaceContainerLowest = lowest,
                surfaceContainerLow = low,
                surfaceContainer = mid,
                surfaceContainerHigh = high,
                surfaceContainerHighest = highest,
                outline = outline,
                outlineVariant = outlineVariant,
                error = err,
                onError = onColorFor(err),
                errorContainer = errorContainer,
                onErrorContainer = onColorFor(errorContainer),
            )
        }
    }

    val baseBg = palette.background
    val fg = palette.foreground
    val surf = palette.surface
    val muted = palette.muted
    val border = palette.border
    val primaryContainer = if (isLight) lerp(Color.White, primary, 0.22f) else lerp(surf, primary, 0.34f)
    val secondaryContainer = lerp(surf, primary, if (isLight) 0.12f else 0.16f)
    val tertiaryContainer = lerp(surf, tertiary, if (isLight) 0.18f else 0.28f)
    val errorContainer = lerp(surf, err, if (isLight) 0.16f else 0.26f)
    val lowest = if (isLight) Color.White else lerp(baseBg, Color.Black, 0.25f)
    val low = lerp(baseBg, surf, 0.72f)
    val mid = surf
    val high = lerp(surf, fg, if (isLight) 0.05f else 0.07f)
    val highest = lerp(surf, fg, if (isLight) 0.09f else 0.12f)
    val outlineVariant = border.copy(alpha = if (isLight) 0.55f else 0.60f)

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
            background = baseBg,
            onBackground = fg,
            surface = baseBg,
            onSurface = fg,
            surfaceVariant = high,
            onSurfaceVariant = muted,
            surfaceContainerLowest = lowest,
            surfaceContainerLow = low,
            surfaceContainer = mid,
            surfaceContainerHigh = high,
            surfaceContainerHighest = highest,
            outline = border,
            outlineVariant = outlineVariant,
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
            background = baseBg,
            onBackground = fg,
            surface = baseBg,
            onSurface = fg,
            surfaceVariant = high,
            onSurfaceVariant = muted,
            surfaceContainerLowest = lowest,
            surfaceContainerLow = low,
            surfaceContainer = mid,
            surfaceContainerHigh = high,
            surfaceContainerHighest = highest,
            outline = border,
            outlineVariant = outlineVariant,
            error = err,
            onError = onColorFor(err),
            errorContainer = errorContainer,
            onErrorContainer = onColorFor(errorContainer),
        )
    }
}
