package dev.omalauncher.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.remember
import kotlin.math.roundToInt
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.apps.spokenLabel
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.ui.tile

@Composable
fun ShortcutTile(
    shortcut: Shortcut,
    label: String,
    icon: ImageBitmap?,
    focused: Boolean,
    modifier: Modifier,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    onTapWithBounds: ((android.graphics.Rect?) -> Unit)? = null,
    paused: Boolean = false,
    clone: Boolean = false,
    dot: Boolean = false,
    labelAlpha: (() -> Float)? = null,
) {
    val mono = LauncherStyle.monochromeIcons
    val bare = LauncherStyle.bareAppIcons
    val name = spokenLabel(label, shortcut.profile, clone)
    val spoken = if (dot) stringResource(R.string.home_app_has_notifications, name) else name
    val view = LocalView.current
    val iconBoundsRef = remember { arrayOfNulls<android.graphics.Rect>(1) }
    val screenLoc = remember { IntArray(2) }
    val reusableRect = remember { android.graphics.Rect() }
    BoxWithConstraints(
        modifier
            .alpha(if (paused) PausedAlpha else 1f)
            .tileFrame(focused)
            .tactilePress(
                onTap = {
                    if (onTapWithBounds != null) onTapWithBounds(iconBoundsRef[0]) else onTap()
                },
                onLongPress = onLongPress,
                hapticOnTap = true,
            )
            .padding(4.dp),
    ) {
        val showLabel = showsLabel()
        val iconSize = tileIconSize(showLabel)
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            val bmp = icon
            val tint = LauncherStyle.iconTint
            val initialsFont = if (LauncherStyle.isNothing) LauncherStyle.displayFont else LauncherStyle.bodyFont
            Box(
                Modifier
                    .onGloballyPositioned { coords ->
                        val b = coords.boundsInRoot()
                        view.getLocationOnScreen(screenLoc)
                        reusableRect.set(
                            screenLoc[0] + b.left.roundToInt(),
                            screenLoc[1] + b.top.roundToInt(),
                            screenLoc[0] + b.right.roundToInt(),
                            screenLoc[1] + b.bottom.roundToInt(),
                        )
                        iconBoundsRef[0] = reusableRect
                    }
                    .notificationDot(dot),
            ) {
                when {
                    bare && (mono || bmp == null) ->
                        IconBadge(iconSize) {
                            if (bmp != null) {
                                Image(bmp, spoken, Modifier.size(iconSize * 0.72f), colorFilter = ColorFilter.tint(tint))
                            } else {
                                BasicText(initials(label), style = Mono.copy(fontFamily = initialsFont, color = tint, fontSize = (iconSize.value * 0.35f).sp))
                            }
                        }
                    bmp != null ->
                        Image(bmp, spoken, Modifier.size(iconSize), colorFilter = if (mono) ColorFilter.tint(tint) else null)
                    else ->
                        Box(Modifier.size(iconSize), contentAlignment = Alignment.Center) {
                            BasicText(initials(label), style = Mono.copy(fontFamily = initialsFont, color = tint, fontSize = (iconSize.value * 0.45f).sp))
                        }
                }
            }
            val resolvedLabelAlpha = labelAlpha ?: LocalFolderLabelAlpha.current
            if (showLabel) TileLabel(label, resolvedLabelAlpha)
        }
    }
}

@Composable
internal fun Modifier.notificationDot(show: Boolean): Modifier {
    if (!show) return this
    val nothing = LauncherStyle.isNothing
    val scheme = MaterialTheme.colorScheme
    val fill = if (nothing) scheme.primary else LauncherStyle.signalColor
    val ring = if (nothing) scheme.surface else Palette.background
    return drawWithContent {
        drawContent()
        val radius = size.width * 0.114f
        val center = Offset(size.width * 0.85f, size.width * 0.15f)
        drawCircle(ring, radius * 1.25f, center)
        drawCircle(fill, radius, center)
    }
}

internal fun BoxWithConstraintsScope.showsLabel() = maxHeight > 64.dp

internal fun BoxWithConstraintsScope.tileIconSize(
    label: Boolean,
    full: Boolean = LauncherStyle.bareAppIcons,
) = min(maxWidth, maxHeight - if (label) 18.dp else 0.dp) * if (full) 0.95f else 0.85f

internal const val PausedAlpha = 0.4f

@Composable
internal fun Modifier.tileFrame(focused: Boolean) =
    when {
        !LauncherStyle.bareAppIcons -> tile(focused)
        focused -> frame(LauncherStyle.focusWidth, LauncherStyle.focusBorder)
        else -> this
    }

@Composable
internal fun TileLabel(
    text: String,
    alphaProvider: () -> Float = { 1f },
) {
    val lightPlain = LauncherStyle.bareAppIcons && Palette.isLight && LauncherStyle.dotFieldActive
    BasicText(
        text,
        modifier =
            Modifier.graphicsLayer {
                alpha = alphaProvider().coerceIn(0f, 1f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        style =
            when {
                lightPlain -> Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center, color = Palette.foreground)
                LauncherStyle.bareAppIcons ->
                    Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center, color = Color.White, shadow = Shadow(Color.Black.copy(alpha = 0.7f), blurRadius = 6f))
                else -> Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center)
            },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun IconBadge(
    size: Dp,
    fill: Color = if (LauncherStyle.isNothing) MaterialTheme.colorScheme.surfaceContainer else Palette.surface,
    content: @Composable BoxScope.() -> Unit,
) {
    val nothing = LauncherStyle.isNothing
    val shape = if (nothing) LauncherStyle.iconShape.toShape(size) else LauncherStyle.shape(size / 2)
    val rim = if (nothing) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape) else Modifier
    Box(Modifier.size(size).clip(shape).background(fill).then(rim), contentAlignment = Alignment.Center, content = content)
}

private val NON_ALNUM = Regex("[^A-Za-z0-9]+")

internal fun initials(name: String): String {
    val words = name.split(NON_ALNUM).filter { it.isNotEmpty() }
    return when {
        words.size >= 2 -> "${words[0][0]}${words[1][0]}".uppercase()
        words.isNotEmpty() -> words[0].take(2).replaceFirstChar(Char::uppercase)
        else -> "?"
    }
}
