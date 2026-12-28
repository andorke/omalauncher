package dev.omalauncher.digitalassistant.ui

import androidx.compose.ui.graphics.lerp
import dev.omalauncher.ui.LocalNothingSurfaceColors
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.overlay.DeviceActionFormatter
import dev.omalauncher.ui.LocalReduceMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun coilX(t: Float): Float {
    val end = (minOf(t, 1f - t) * 7f).coerceIn(0f, 1f)
    return 30f * sin(3f * PI.toFloat() * t) * end * (2f - end)
}

internal fun coilY(t: Float) = CoilLayout.pitch * t + 1.8f * sin(2f * PI.toFloat() * t)

private class CoilDots(private val unit: Float, surface: Color, ink: Color) {
    private val colors = floatArrayOf(.41f, .68f, .89f, 1f, .46f, .76f).map { lerp(surface, ink, it).toArgb() }
    private val radius = kotlin.math.ceil(38f * unit).toInt()
    private val padding = kotlin.math.ceil(6f * unit).toInt()
    private fun layer() = android.graphics.Bitmap.createBitmap(
        2 * radius, kotlin.math.ceil(CoilLayout.pitch * unit).toInt() + 2 * padding, android.graphics.Bitmap.Config.ARGB_8888,
    )
    private val stem = layer()
    private val rear = layer()
    private val front = layer()
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val xs = FloatArray(51)
    private val ys = FloatArray(51)

    init {
        val neck = android.graphics.Canvas(stem)
        for (row in 0 until 19) {
            for (lane in 0 until 4) {
                paint.color = if (lane == 0) colors[1] else colors[3]
                neck.drawCircle(
                    radius + (lane - 1.5f) * 3.84f * unit,
                    padding + (row + .5f) * CoilLayout.pitch * unit / 19f,
                    1.72f * unit, paint,
                )
            }
        }
        var index = 0
        fun sample(start: Float, end: Float, count: Int, layer: android.graphics.Bitmap) {
            val canvas = android.graphics.Canvas(layer)
            canvas.translate(radius.toFloat(), padding.toFloat())
            fun x(t: Float) = coilX(t)
            fun y(t: Float) = coilY(t)
            val distances = FloatArray(45)
            fun time(i: Int) = start + (end - start) * i / 44
            for (i in 1..44) {
                val t = time(i)
                val p = time(i - 1)
                distances[i] = distances[i - 1] + kotlin.math.hypot(x(t) - x(p), y(t) - y(p))
            }
            var b = 1
            repeat(count) { j ->
                val distance = (j + .5f) * distances.last() / count
                while (b < 44 && distances[b] < distance) b++
                val length = (distances[b] - distances[b - 1]).coerceAtLeast(.001f)
                val t = time(b - 1) + (time(b) - time(b - 1)) * (distance - distances[b - 1]) / length
                val dx = (x(time(b)) - x(time(b - 1))) / length
                val dy = (y(time(b)) - y(time(b - 1))) / length
                val depth = ((cos(3f * PI.toFloat() * t) + .85f) / 1.85f).coerceIn(0f, 1f)
                val tone = when {
                    depth < .15f -> 0
                    depth < .36f -> 1
                    depth < .60f -> 2
                    else -> 3
                }
                xs[index] = x(t) * unit
                ys[index++] = y(t) * unit
                for (lane in 0..3) {
                    val offset = (lane - 1.5f) * 4.1f * unit
                    paint.color = if (lane != 0) colors[tone] else colors[if (depth < .45f) 4 else 5]
                    val dot = if (lane == 0) 1.52f else 1.72f * (.86f + .14f * depth)
                    canvas.drawCircle(xs[index - 1] - offset * dy, ys[index - 1] + offset * dx, dot * unit, paint)
                }
            }
        }
        sample(0f, .5f, 25, rear)
        sample(.5f, .84f, 17, front)
        sample(.84f, 1f, 9, rear)
    }

    fun draw(canvas: android.graphics.Canvas, near: Boolean, scale: Float, glint: Float, accent: Int, open: Float) {
        val blend = (open * 3.6f).coerceIn(0f, 1f)
        if (!near && blend < 1f) {
            paint.alpha = ((1f - blend) * 255f).toInt()
            canvas.drawBitmap(stem, -radius.toFloat(), -padding.toFloat(), paint)
        }
        if (blend == 0f) return
        val layer = if (near) front else rear
        canvas.save()
        canvas.scale(scale, 1f)
        paint.alpha = (blend * 255f).toInt()
        canvas.drawBitmap(layer, -radius.toFloat(), -padding.toFloat(), paint)
        if (glint >= 0f) {
            val head = (glint * xs.lastIndex).toInt()
            paint.color = accent
            for (j in head - 2..head + 2) {
                if (j !in xs.indices || near != (j in 25..41)) continue
                paint.alpha = (blend * (255 - 78 * kotlin.math.abs(head - j))).toInt()
                canvas.drawCircle(xs[j], ys[j], unit * 1.66f, paint)
            }
        }
        canvas.restore()
    }
}

@Composable
private fun coilClock(enabled: Boolean) = if (enabled) {
    rememberInfiniteTransition(label = "screenClock").animateFloat(
        0f, 4f * PI.toFloat(), infiniteRepeatable(tween(12566, easing = LinearEasing)), label = "coilTime",
    )
} else null

@Composable
internal fun ScreenCounter(count: Int, waiting: Boolean, animated: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val clock = coilClock(animated)
    val tint = if (waiting) scheme.tertiary else scheme.primary
    Box(Modifier.size(30.dp), contentAlignment = Alignment.BottomStart) {
        Box(Modifier.align(Alignment.TopEnd).graphicsLayer {
            val lift = clock?.let { sin(it.value * 2f) } ?: 0f
            rotationZ = -4f - lift * 4f
            translationY = -2.dp.toPx() * lift
        }.padding(top = 2.dp).size(23.dp, 19.dp).border(2.dp, tint, RoundedCornerShape(6.dp)))
        Box(Modifier.padding(bottom = 2.dp).size(23.dp, 20.dp).background(tint, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
            val style = MaterialTheme.typography.labelMedium.copy(color = if (waiting) scheme.onTertiary else scheme.onPrimary)
            if (LocalReduceMotion.current) BasicText(count.toString(), style = style)
            else AnimatedContent(count, label = "screenCount") { n -> BasicText(n.toString(), style = style) }
        }
    }
}

@Composable
internal fun EdgeScreens(screens: List<DeviceSessionUiState>, waiting: Boolean, reduced: Boolean, open: () -> Unit, iconOnly: Boolean, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val colors = LocalNothingSurfaceColors.current
    val label = screensTitle(screens)
    if (iconOnly) {
        Box(
            modifier.clip(CircleShape).semantics { contentDescription = label }.clickable(role = Role.Button, onClick = open),
            contentAlignment = Alignment.Center,
        ) {
            ScreenBadge(screens, waiting, animated = !reduced)
        }
        return
    }
    androidx.compose.foundation.layout.Row(
        modifier.clip(RoundedCornerShape(18.dp)).background(colors.cardFill).border(1.dp, colors.border, RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClick = open).padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ScreenBadge(screens, waiting, animated = !reduced)
        val split = label.indexOf(' ')
        val text = buildAnnotatedString {
            if (split < 0) append(label) else {
                append(label.substring(0, split))
                append('\n')
                withStyle(SpanStyle(color = colors.signal)) { append(label.substring(split + 1)) }
            }
        }
        BasicText(text, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, color = scheme.onSurface))
    }
}

@Composable
internal fun ScreenCoils(
    screens: List<DeviceSessionUiState>,
    preview: DeviceSessionUiState?,
    right: Boolean,
    reduced: Boolean,
    onSelect: (String) -> Unit,
    onHint: (String?) -> Unit,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = LocalNothingSurfaceColors.current
    val scroll = rememberLazyListState()
    val clock = coilClock(!reduced && screens.any { !it.isPaused })
    val density = LocalDensity.current.density
    val dots = remember(density, scheme) { CoilDots(density, scheme.surface, scheme.onSurface) }
    val ids = screens.map { it.sessionId }
    val chosen = preview?.sessionId
    val appeared = remember { mutableSetOf<String>() }
    LaunchedEffect(ids) { appeared.retainAll(ids.toSet()) }
    LaunchedEffect(chosen) {
        val i = ids.indexOf(chosen)
        if (i >= 0 && scroll.layoutInfo.visibleItemsInfo.none { it.index == i }) {
            if (reduced) scroll.scrollToItem(i) else scroll.animateScrollToItem(i)
        }
    }
    LazyColumn(
        state = scroll,
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        itemsIndexed(screens, key = { _, screen -> screen.sessionId }) { index, screen ->
            val id = screen.sessionId
            val appear = remember(id) { Animatable(if (reduced || id in appeared) 1f else 0f) }
            val light = remember { Animatable(1f) }
            var held by remember { mutableStateOf(false) }
            LaunchedEffect(reduced) {
                if (!appeared.add(id) || reduced) appear.snapTo(1f)
                else appear.animateTo(1f, tween(360, index * 22, FastOutSlowInEasing))
            }
            LaunchedEffect(screen.step, screen.isPaused, screen.needsResponse, chosen == id, reduced) {
                if (!reduced && !screen.isPaused) {
                    light.snapTo(0f)
                    light.animateTo(1f, tween(490))
                } else light.snapTo(1f)
            }
            val label = screen.label(index + 1)
            val action = DeviceActionFormatter.format(LocalContext.current, screen)
            val description = listOf(label, screen.currentAppLabel, screen.goal, action).filter { it.isNotBlank() }.distinct().joinToString(", ")
            val active = chosen == id
            val latestSelect by androidx.compose.runtime.rememberUpdatedState(onSelect)
            val latestHint by androidx.compose.runtime.rememberUpdatedState(onHint)
            val sign = if (right == (index % 2 == 0)) 1f else -1f
            val icon = if (screen.mode == DisplayMode.Main) null else rememberScreenIcon(screen.currentPackage)
            val accent = if (screen.needsResponse) scheme.tertiary else icon?.color ?: colors.signal
            val paused = screen.isPaused
            val phase = if (reduced || paused) null else clock
            val emphasis = androidx.compose.animation.core.animateFloatAsState(
                if (held || active) 1.08f else 1f, tween(if (reduced) 0 else 175), label = "coilScale",
            )
            val helix = remember(dots, sign, index, phase, paused, active, accent, colors, scheme) {
                Modifier.drawWithCache {
                    val u = size.height / CoilLayout.pitch
                    val glow = Brush.radialGradient(listOf(accent.copy(.25f), Color.Transparent), center = Offset(size.width * .5f, size.height * .5f), radius = 36f * u)
                    val orbit = Stroke(1.9f * u, cap = StrokeCap.Round)
                    val tint = accent.toArgb()
                    onDrawWithContent {
                        val t = phase?.value ?: 0f
                        val shift = if (phase == null) 0f else sin(t * 2.5f - .92f * index)
                        val wave = if (phase == null) 0f else sin(t * 3f - .91f * index)
                        val open = appear.value
                        val bounce = sin(PI.toFloat() * open)
                        val width = sign * (.20f + .8f * open + .038f * shift + .16f * bounce)
                        val glint = when {
                            light.value < 1f -> 1f - light.value
                            phase != null -> (sin(t * 2f + index) + 1f) * .5f
                            else -> -1f
                        }
                        val canvas = drawContext.canvas.nativeCanvas
                        canvas.save()
                        canvas.translate(center.x, 0f)
                        dots.draw(canvas, false, width, glint, tint, open)
                        canvas.restore()
                        val scale = open * (1f + .033f * wave + .12f * bounce) * emphasis.value
                        val r = 21f * u * scale
                        if (r > .5f) {
                            drawCircle(glow, 36f * u * scale, alpha = if (paused) .22f else .78f + .13f * wave)
                            drawCircle(colors.deckFill, r * 1.07f)
                            drawCircle(if (active) colors.signal else if (paused) scheme.onSurfaceVariant else scheme.outline, r)
                            if (!paused) {
                                drawArc(accent, t * 85.94f - index * 62f, if (active) 126f else 60f, false,
                                    topLeft = center - Offset(r, r), size = Size(2f * r, 2f * r), style = orbit)
                            }
                        }
                        drawContent()
                        canvas.save()
                        canvas.translate(center.x, 0f)
                        dots.draw(canvas, true, width, glint, tint, open)
                        canvas.restore()
                    }
                }
            }
            Box(
                Modifier.size(88.dp, CoilLayout.pitch.dp)
                    .then(if (reduced) Modifier else Modifier.animateItem())
                    .graphicsLayer()
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = description
                        selected = active
                        onClick { latestSelect(id); true }
                    }
                    .pointerInput(id) {
                        detectTapGestures(
                            onPress = {
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    if (held) latestHint(null)
                                    held = false
                                }
                            },
                            onLongPress = {
                                held = true
                                latestHint(id)
                            },
                            onTap = { latestSelect(id) },
                        )
                    }
                    .then(helix),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(39.dp).graphicsLayer {
                        val open = appear.value
                        val bounce = sin(PI.toFloat() * open)
                        val wave = if (phase != null) sin(phase.value * 3f - .91f * index) else 0f
                        val zoom = open * (1f + .033f * wave + .12f * bounce) * emphasis.value
                        scaleX = zoom
                        scaleY = zoom
                        rotationZ = wave * 1.8f + bounce * 8f * sign
                        translationX = -sign * 18.dp.toPx() * (1f - open)
                        translationY = 9.dp.toPx() * (1f - open)
                    }.clip(CircleShape).background(colors.cardFill),
                    contentAlignment = Alignment.Center,
                ) {
                    if (screen.mode == DisplayMode.Main) {
                        PhoneGlyph(accent, Modifier.size(36.dp))
                    } else if (icon == null) {
                        BasicText((index + 1).toString(), style = MaterialTheme.typography.labelLarge.copy(color = colors.signal))
                    } else {
                        Image(icon.bitmap, null, Modifier.size(39.dp))
                    }
                }
                if (paused || screen.needsResponse) {
                    Canvas(Modifier.align(if (right) Alignment.TopEnd else Alignment.TopStart)
                        .graphicsLayer { alpha = appear.value }
                        .padding(horizontal = 17.dp, vertical = 10.dp).size(16.dp)) {
                        drawCircle(colors.deckFill, size.width * .61f)
                        drawCircle(scheme.tertiary)
                        val u = size.width / 16f
                        if (screen.needsResponse) {
                            drawArc(scheme.onTertiary, 185f, 260f, false, Offset(5f * u, 3f * u), Size(6f * u, 5f * u),
                                style = Stroke(1.8f * u, cap = StrokeCap.Round))
                            drawLine(scheme.onTertiary, center, center + Offset(0f, 1.5f * u), 1.8f * u, StrokeCap.Round)
                            drawCircle(scheme.onTertiary, 1.1f * u, center + Offset(0f, 4.5f * u))
                        } else {
                            for (side in -1..1 step 2) {
                                val x = center.x + side * 2f * u
                                drawLine(scheme.onTertiary, Offset(x, 5f * u), Offset(x, 11f * u), 1.8f * u, StrokeCap.Round)
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class ScreenIcon(val bitmap: ImageBitmap, val color: Color?)
private val icons = android.util.LruCache<String, ScreenIcon>(12)

@Composable
internal fun ScreenStack(screens: List<DeviceSessionUiState>, waiting: Boolean) {
    val colors = LocalNothingSurfaceColors.current
    val step = minOf(13f, 42f / (screens.size - 1).coerceAtLeast(1)).dp
    Box(Modifier.width(90.dp).height(30.dp)) {
        screens.forEachIndexed { index, screen ->
            key(screen.sessionId) {
                val icon = if (screen.mode == DisplayMode.Main) null else rememberScreenIcon(screen.currentPackage)
                val shift by androidx.compose.animation.core.animateDpAsState(
                    step * index, tween(if (LocalReduceMotion.current) 0 else 180), label = "stackIndex",
                )
                Box(
                    Modifier.offset(x = shift).size(28.dp).clip(CircleShape).background(colors.cardFill).padding(2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (screen.mode == DisplayMode.Main) {
                        PhoneGlyph(colors.signal, Modifier.size(23.dp))
                    } else if (icon == null) {
                        BasicText((index + 1).toString(), style = MaterialTheme.typography.labelSmall.copy(color = colors.signal))
                    } else {
                        Image(icon.bitmap, null, Modifier.size(24.dp).clip(CircleShape))
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.CenterEnd)) { ScreenCounter(screens.size, waiting) }
    }
}

private fun iconAccent(bitmap: android.graphics.Bitmap): Color? {
    var best: Color? = null
    var score = 0
    for (row in 1..8) for (col in 1..8) {
        val pixel = bitmap.getPixel(bitmap.width * col / 9, bitmap.height * row / 9)
        if (android.graphics.Color.alpha(pixel) < 225) continue
        val r = android.graphics.Color.red(pixel)
        val g = android.graphics.Color.green(pixel)
        val b = android.graphics.Color.blue(pixel)
        val chroma = maxOf(r, g, b) - minOf(r, g, b)
        if (chroma > score && maxOf(r, g, b) > 140) {
            score = chroma
            best = Color(pixel)
        }
    }
    return best
}

@Composable
private fun rememberScreenIcon(pkg: String): ScreenIcon? {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { 43.dp.roundToPx() }
    return key(pkg, px) {
        val cacheKey = "$px/$pkg"
        val icon by produceState(icons.get(cacheKey), pkg, px) {
            if (value == null && pkg.isNotEmpty()) value = withContext(Dispatchers.IO) {
                runCatching {
                    val bitmap = context.packageManager.getApplicationIcon(pkg).toBitmap(px, px)
                    ScreenIcon(bitmap.asImageBitmap(), iconAccent(bitmap))
                }.getOrNull()?.also { icons.put(cacheKey, it) }
            }
        }
        icon
    }
}

@Composable
internal fun ScreenBadge(screens: List<DeviceSessionUiState>, waiting: Boolean, animated: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    if (screens.singleOrNull()?.mode == DisplayMode.Main) {
        PhoneGlyph(if (waiting) scheme.tertiary else scheme.primary, Modifier.size(30.dp))
    } else {
        ScreenCounter(screens.size, waiting, animated)
    }
}

@Composable
private fun PhoneGlyph(ink: Color, modifier: Modifier) {
    Canvas(modifier) {
        val u = size.minDimension / 32f
        drawRoundRect(
            ink, Offset(7f * u, 2f * u), Size(18f * u, 28f * u), CornerRadius(4f * u),
            style = Stroke(width = 2.2f * u),
        )
        drawCircle(ink, 1.15f * u, Offset(16f * u, 5.7f * u))
        drawRoundRect(ink, Offset(12f * u, 25.5f * u), Size(8f * u, 1.9f * u), CornerRadius(u))
    }
}

internal object CoilLayout {
    fun top(
        dock: Float,
        upper: Float,
        lower: Float,
        expanded: Boolean = true,
        panelHeight: Float = 0f,
        expansion: Float = if (expanded) 1f else 0f,
    ): Float {
        val room = maxOf(panelHeight, compactHeight + (height(1, true) - compactHeight) * expansion)
        return (dock - 60f).coerceIn(upper, maxOf(upper, lower - room))
    }

    fun extension(height: Float) = height * .5f - 69f

    const val pitch = 74
    const val railWidth = 110
    const val head = 90
    const val tail = 28
    const val compactWidth = 172
    const val buttonHeight = 54
    const val buttonBottom = 16
    const val counterCenter = head + pitch / 2 + 2
    const val compactHeight = counterCenter + buttonHeight / 2 + buttonBottom

    fun counterTop(height: Float) = minOf(counterCenter - buttonHeight * .5f, height - buttonHeight - buttonBottom).coerceAtLeast(0f)
    fun rootOffset(height: Float) = height * .5f - (buttonBottom + buttonHeight + 28)

    fun height(count: Int, preview: Boolean): Int =
        maxOf(head + pitch * count + tail, if (preview) 278 else 0)

    fun stripHeight(count: Int, available: Float): Float =
        minOf(pitch * count.toFloat(), (available - head - tail).coerceAtLeast(0f))

    fun panelWidth(compact: Boolean, preview: Boolean, maxDp: Float): Float =
        when {
            compact -> minOf(maxDp, compactWidth.toFloat())
            preview -> maxDp
            else -> minOf(maxDp, railWidth.toFloat())
        }
}

@Composable
internal fun CoilPanel(
    host: DeviceControlHost,
    screens: List<DeviceSessionUiState>,
    preview: DeviceSessionUiState?,
    hint: DeviceSessionUiState?,
    error: String?,
    right: Boolean,
    reduced: Boolean,
    height: Float,
    cardOffsetPx: () -> Int,
    cardHeight: Float,
    onSelect: (String) -> Unit,
    onHint: (String?) -> Unit,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = LocalNothingSurfaceColors.current
    val railAlign = if (right) androidx.compose.ui.AbsoluteAlignment.TopRight else androidx.compose.ui.AbsoluteAlignment.TopLeft
    val stripHeight = CoilLayout.stripHeight(screens.size, height)
    val rail = CoilLayout.railWidth.dp
    Box(modifier) {
        Column(Modifier.align(railAlign).width(rail).padding(top = (CoilLayout.head - 6).dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ScreenCoils(screens, preview, right, reduced, onSelect, onHint, Modifier.width(88.dp).height((stripHeight + 12).dp))
            Canvas(Modifier.width(rail).height((CoilLayout.tail - 6).dp).offset(y = (-6).dp)) {
                val sign = if (right) 1f else -1f
                val u = 1.dp.toPx()
                var f = .044f
                while (f < .78f) {
                    val x = center.x + sign * (106f * f * f) * u
                    val y = (42f * f - 24f * f * f) * u
                    val dx = 212f * f * sign
                    val dy = 42f - 48f * f
                    val step = 4.1f / kotlin.math.hypot(dx, dy)
                    for (n in 0..3) {
                        val offset = (n - 1.5f) * step * u
                        drawCircle(if (n == 0) scheme.onSurfaceVariant else scheme.onSurface, 1.7f * u, Offset(x - dy * offset, y + dx * offset))
                    }
                    f += step
                }
            }
        }
        val subject = hint ?: preview
        if (subject != null || error != null) {
            val side = if (right) androidx.compose.ui.AbsoluteAlignment.CenterLeft else androidx.compose.ui.AbsoluteAlignment.CenterRight
            Box(Modifier.align(side).offset { IntOffset(0, cardOffsetPx()) }.then(
                if (right) Modifier.absolutePadding(left = 14.dp, right = rail) else Modifier.absolutePadding(left = rail, right = 14.dp)
            )) {
                if (error != null && hint == null) {
                    BasicText(
                        error,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            .background(colors.cardFill, RoundedCornerShape(18.dp)).padding(12.dp),
                        style = MaterialTheme.typography.bodySmall.copy(color = scheme.error),
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (subject != null) key(subject.sessionId) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = (minOf(height, cardHeight) - 22f).coerceAtLeast(1f).dp)
                            .clip(RoundedCornerShape(18.dp)).background(colors.cardFill).verticalScroll(rememberScrollState()).padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BasicText(subject.label(screens.indexOf(subject) + 1), style = MaterialTheme.typography.titleSmall.copy(color = scheme.onSurface),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (hint != null) {
                            BasicText(DeviceActionFormatter.format(LocalContext.current, subject), style = MaterialTheme.typography.bodySmall.copy(color = colors.signal))
                            if (subject.goal.isNotBlank()) BasicText(subject.goal, style = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurface), maxLines = 3)
                        } else if (subject.mode == DisplayMode.Main) {
                            PhoneControls(host, subject)
                        } else {
                            VirtualPreview(host, subject, screens.size)
                        }
                    }
                }
            }
        }
    }
}
