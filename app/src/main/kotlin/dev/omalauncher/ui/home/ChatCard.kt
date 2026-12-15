package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.Mono

internal val LocalCompactChat = staticCompositionLocalOf { false }

internal object ChatStyle {
    val gap = 3.dp
    val groupInset = 12.dp - gap
    private val regular = PaddingValues(horizontal = 13.dp, vertical = 10.dp)
    private val compact = PaddingValues(horizontal = 10.dp, vertical = 8.dp)

    val padding @Composable get() = if (LocalCompactChat.current) compact else regular
    val body @Composable get() = Mono.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 14.5.sp, lineHeight = 20.sp)
    val title @Composable get() = body.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp)
    val caption @Composable get() = with(MaterialTheme.colorScheme) {
        Mono.copy(color = lerp(onSurface, surface, .26f), fontSize = 12.sp, lineHeight = 16.sp)
    }
}

@Composable
internal fun ChatCard(
    shape: Shape,
    modifier: Modifier = Modifier,
    fill: Color = LocalNothingSurfaceColors.current.cardFill,
    border: Color = LocalNothingSurfaceColors.current.border,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = fill,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, border),
    ) {
        Box(Modifier.padding(ChatStyle.padding)) { content() }
    }
}

@Composable
internal fun ChatAction(
    label: String,
    onClick: () -> Unit,
    color: Color = MaterialTheme.colorScheme.primary,
    emphasized: Boolean = true,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduced = LocalReduceMotion.current
    val tint = color.copy(alpha = if (pressed) .22f else if (emphasized) .12f else .05f)
    val scheme = MaterialTheme.colorScheme
    val fill = LocalNothingSurfaceColors.current.cardFill
    val ink = remember(color, tint, fill, scheme) {
        val background = tint.compositeOver(fill.compositeOver(scheme.surface)).luminance()
        val foreground = color.luminance()
        if (maxOf(background, foreground) + .05f >= 4.5f * (minOf(background, foreground) + .05f)) color
        else lerp(color, scheme.onSurface, .72f)
    }
    val scale = animateFloatAsState(if (pressed && !reduced) .95f else 1f, tween(if (reduced) 0 else 100), label = "chatAction")
    Box(
        Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            modifier = Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }
                .clip(RoundedCornerShape(14.dp))
                .background(tint)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            style = ChatStyle.title.copy(color = ink),
        )
    }
}

@Composable
internal fun Modifier.chatArrival(key: String, animate: Boolean): Modifier {
    val reduced = LocalReduceMotion.current
    val progress = remember(key, reduced) { if (animate && !reduced) Animatable(0f) else null } ?: return this
    LaunchedEffect(progress) { progress.animateTo(1f, tween(160)) }
    return graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 4.dp.toPx()
    }
}
