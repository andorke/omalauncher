package dev.omalauncher.digitalassistant.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun AssistantScreenPreview(stage: AssistantStageState, reduced: Boolean) {
    val image = stage.preview ?: return
    val reveal = remember(image) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(image) {
        if (!reduced) reveal.animateTo(1f, tween(180))
        delay(1250L)
        if (!reduced) reveal.animateTo(0f, tween(200))
        if (stage.preview === image) stage.preview = null
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(18.dp), contentAlignment = Alignment.TopEnd) {
        val shape = RoundedCornerShape(10.dp)
        Image(image.asImageBitmap(), null, Modifier.graphicsLayer {
            alpha = reveal.value
            scaleX = .76f + .24f * reveal.value
            scaleY = scaleX
        }.size(44.dp, 66.dp).clip(shape).border(1.dp, Color.White.copy(alpha = .8f), shape),
            contentScale = ContentScale.Crop)
    }
}
