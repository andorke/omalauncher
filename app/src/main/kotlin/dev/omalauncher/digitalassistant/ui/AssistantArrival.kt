package dev.omalauncher.digitalassistant.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.omalauncher.digitalassistant.physics.ScreenCornerRadii
import kotlinx.coroutines.delay

@Composable
internal fun AssistantArrival(
    stage: AssistantStageState,
    reduced: Boolean,
    corners: () -> ScreenCornerRadii,
) {
    val activation = stage.rim
    if (activation != 0L && reduced) {
        LaunchedEffect(activation) { if (stage.rim == activation) stage.rim = 0L }
    } else if (activation != 0L) {
        val travel = remember(activation) { Animatable(0f) }
        LaunchedEffect(activation) {
            travel.animateTo(1f, tween(1120, easing = androidx.compose.animation.core.LinearEasing))
            if (stage.rim == activation) stage.rim = 0L
        }
        Canvas(Modifier.fillMaxSize().drawWithCache {
            val radii = corners()
            val inset = 2.1.dp.toPx()
            val width = size.width
            val h = size.height - inset
            val limit = (minOf(width, h) * .5f - inset).coerceAtLeast(0f)
            fun half(left: Boolean): PathMeasure {
                val x = if (left) inset else width - inset
                val sign = if (left) 1f else -1f
                val bottom = ((if (left) radii.bottomLeft else radii.bottomRight) - inset).coerceIn(0f, limit)
                val top = ((if (left) radii.topLeft else radii.topRight) - inset).coerceIn(0f, limit)
                val path = Path().apply {
                    moveTo(width * .5f, h)
                    lineTo(x + sign * bottom, h)
                    cubicTo(x + sign * bottom * .448f, h, x, h - bottom * .448f, x, h - bottom)
                    lineTo(x, inset + top)
                    cubicTo(x, inset + top * .448f, x + sign * top * .448f, inset, x + sign * top, inset)
                    lineTo(width * .5f, inset)
                }
                return PathMeasure().apply { setPath(path, false) }
            }
            val edges = listOf(half(true), half(false))
            val segment = Path()
            val line = Stroke(2.8.dp.toPx(), cap = StrokeCap.Round)
            val halo = Stroke(7.dp.toPx(), cap = StrokeCap.Round)
            onDrawBehind {
                val t = travel.value
                val alpha = minOf(t * 11f, 1f, (1f - t) * 3.6f).coerceAtLeast(0f)
                val run = (t / .61f).coerceAtMost(1f)
                val reach = run * (1.7f - .7f * run)
                segment.reset()
                for (edge in edges) edge.getSegment(0f, edge.length * reach, segment)
                drawPath(segment, Color.Black, alpha = .17f * alpha, style = halo)
                drawPath(segment, Color.White, alpha = .96f * alpha, style = line)
            }
        }) {}
    }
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
