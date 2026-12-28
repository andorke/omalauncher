package dev.omalauncher.ui.home.openui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openui.annotations.OpenUIComponent
import com.openui.compose.LocalOpenUIIsStreaming
import dev.omalauncher.R
import dev.omalauncher.ui.Mono

internal fun sceneDrawable(kind: String): Int? =
    when (kind) {
        "kazan" -> R.drawable.petr_scene_kazan
        "kazan_dusk" -> R.drawable.petr_scene_kazan_dusk
        "meal" -> R.drawable.petr_scene_meal
        "meeting" -> R.drawable.petr_scene_meeting
        "delivery" -> R.drawable.petr_scene_delivery
        "hotel" -> R.drawable.petr_scene_hotel
        "hotel_dusk" -> R.drawable.petr_scene_hotel_dusk
        else -> null
    }

@OpenUIComponent
@Composable
fun Scene(kind: String, modifier: Modifier = Modifier) {
    val image = sceneDrawable(kind) ?: return
    Crossfade(
        targetState = image,
        modifier = modifier.fillMaxWidth().aspectRatio(2.24f).clip(RoundedCornerShape(13.dp)),
        animationSpec = DeckOpenUiMotion.effectsStandard(LocalOpenUiReducedMotion.current || LocalOpenUIIsStreaming.current),
        label = "scene",
    ) { res ->
        Image(painterResource(res), contentDescription = null, modifier = Modifier.fillMaxWidth(), contentScale = ContentScale.Crop)
    }
}

@OpenUIComponent
@Composable
fun Flight(
    from: String,
    to: String,
    departure: String,
    arrival: String,
    duration: String,
    modifier: Modifier = Modifier,
    price: String? = null,
    scene: String? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        if (scene != null) Scene(scene)
        OpenUiPair {
            BasicText(duration, style = Mono.copy(fontSize = 12.sp, color = scheme.onSurfaceVariant))
            if (!price.isNullOrBlank()) {
                BasicText(price, style = Mono.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = scheme.onSurface))
            }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant.copy(alpha = 0.45f)))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale
            if (maxWidth < (184 * scale).dp || departure.length > 6 || arrival.length > 6) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    FlightStop(departure, from)
                    FlightStop(arrival, to)
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlightStop(departure, from, Modifier.weight(1f))
                    FlightPath(Modifier.weight(0.7f).height((26 * scale).dp))
                    FlightStop(arrival, to, Modifier.weight(1f), end = true)
                }
            }
        }
    }
}

@Composable
private fun FlightStop(time: String, city: String, modifier: Modifier = Modifier, end: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
        BasicText(time, style = Mono.copy(color = scheme.onSurface, fontWeight = FontWeight.Medium, fontSize = 21.sp, letterSpacing = (-0.6).sp))
        BasicText(city, style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 12.sp, textAlign = if (end) TextAlign.End else TextAlign.Start))
    }
}

@Composable
private fun FlightPath(modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 4.dp.toPx()))
        for (dir in listOf(-1, 1)) {
            drawLine(
                ink.copy(alpha = 0.65f),
                Offset(center.x + dir * 11.dp.toPx(), center.y),
                Offset(center.x + dir * center.x, center.y),
                strokeWidth = 1.dp.toPx(), cap = StrokeCap.Round, pathEffect = dash,
            )
        }
        val scale = 1.dp.toPx()
        withTransform({
            translate(center.x, center.y)
            scale(scale, scale, Offset.Zero)
        }) {
            drawPath(Path().apply {
                moveTo(-8f, -3f)
                lineTo(-6f, -3f)
                lineTo(-4f, -1.2f)
                lineTo(-1f, -1.2f)
                lineTo(-4f, -8f)
                lineTo(-2f, -8f)
                lineTo(3f, -1.2f)
                lineTo(6f, -1.2f)
                quadraticTo(10f, 0f, 6f, 1.2f)
                lineTo(3f, 1.2f)
                lineTo(-2f, 8f)
                lineTo(-4f, 8f)
                lineTo(-1f, 1.2f)
                lineTo(-4f, 1.2f)
                lineTo(-6f, 3f)
                lineTo(-8f, 3f)
                lineTo(-7f, 0f)
                close()
            }, ink)
        }
    }
}

@OpenUIComponent
@Composable
fun Connection(label: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().background(scheme.primary.copy(alpha = 0.08f), RoundedCornerShape(11.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(14.dp)) {
            val stroke = 1.3.dp.toPx()
            drawCircle(scheme.primary, size.minDimension / 2 - stroke, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            drawLine(scheme.primary, center, center - Offset(0f, size.height * 0.23f), stroke, StrokeCap.Round)
            drawLine(scheme.primary, center, center + Offset(size.width * 0.17f, size.height * 0.08f), stroke, StrokeCap.Round)
        }
        BasicText(label, style = Mono.copy(color = scheme.onSurface, fontSize = 12.sp))
    }
}
