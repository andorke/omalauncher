package dev.omalauncher.ui.home

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import dev.ai.elements.core.model.FilePart
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.Proot
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.voice.isImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

internal data class DeckImageItem(
    val source: String,
    val alt: String = "",
)

internal data class DeckGallerySession(
    val items: List<DeckImageItem>,
    val initialIndex: Int,
)

internal sealed interface DeckRenderBlock {
    data class Markdown(
        val text: String,
    ) : DeckRenderBlock

    data class Images(
        val items: List<DeckImageItem>,
    ) : DeckRenderBlock
}

internal fun groupDeckRenderBlocks(
    fileImages: List<DeckImageItem>,
    segments: List<DeckContentSegment>,
    canonicalKey: (String) -> String = { it.trim().removePrefix("file://") },
): List<DeckRenderBlock> {
    val textChunks = ArrayList<String>()
    val images = ArrayList<DeckImageItem>()
    val indexByKey = HashMap<String, Int>()

    fun addImg(item: DeckImageItem) {
        val cleanSource = item.source.trim()
        if (cleanSource.isEmpty()) return
        val key = canonicalKey(cleanSource).ifBlank { cleanSource }
        val existingIdx = indexByKey[key]
        if (existingIdx != null) {
            val existing = images[existingIdx]
            val incomingAlt = item.alt.trim()
            val existingAlt = existing.alt.trim()
            val existingIsFilename = existingAlt.isEmpty() || existingAlt == existing.source.substringAfterLast('/')
            val incomingIsBetter = incomingAlt.isNotEmpty() && incomingAlt != cleanSource.substringAfterLast('/')
            if (existingIsFilename && incomingIsBetter) {
                images[existingIdx] = existing.copy(alt = incomingAlt)
            }
            return
        }
        indexByKey[key] = images.size
        images += item.copy(source = cleanSource, alt = item.alt.trim())
    }

    for (img in fileImages) addImg(img)
    for (seg in segments) {
        when (seg) {
            is DeckContentSegment.Image -> addImg(DeckImageItem(seg.source, seg.alt))
            is DeckContentSegment.Markdown -> {
                val trimmed = seg.text.trim()
                if (trimmed.isNotEmpty()) textChunks += trimmed
            }
        }
    }
    val out = ArrayList<DeckRenderBlock>(2)
    if (textChunks.isNotEmpty()) {
        out += DeckRenderBlock.Markdown(textChunks.joinToString("\n\n"))
    }
    if (images.isNotEmpty()) {
        out += DeckRenderBlock.Images(images.toList())
    }
    return out
}

internal fun clampGalleryIndex(
    index: Int,
    size: Int,
): Int = if (size <= 0) 0 else index.coerceIn(0, size - 1)

internal fun canLightboxSwipePage(scale: Float): Boolean = scale <= 1.05f

internal sealed interface DeckContentSegment {
    data class Markdown(
        val text: String,
    ) : DeckContentSegment

    data class Image(
        val source: String,
        val alt: String = "",
    ) : DeckContentSegment
}

private val MARKDOWN_IMAGE_RX = Regex("""!\[([^\]\n]*)\]\(([^)\n]+)\)""")
private val BARE_IMAGE_URL_RX = Regex("""^(https?://\S+\.(?:png|jpe?g|webp|gif)(?:\?\S*)?)$""", RegexOption.IGNORE_CASE)
private val BARE_IMAGE_PATH_RX = Regex("""^((?:file://|/root/|~/|/sdcard/|/storage/|/tmp/)\S+\.(?:png|jpe?g|webp|gif))$""", RegexOption.IGNORE_CASE)
private val FENCE_RX = Regex("""^\s*(```|~~~)""")

internal fun parseDeckMarkdownSegments(markdown: String): List<DeckContentSegment> {
    if (markdown.isBlank()) return emptyList()
    val out = ArrayList<DeckContentSegment>()
    val buf = StringBuilder()
    var inFence = false

    fun flushText() {
        val text = buf.toString().trim()
        buf.setLength(0)
        if (text.isNotEmpty()) out += DeckContentSegment.Markdown(text)
    }

    val lines = markdown.lines()
    for (line in lines) {
        val trimmed = line.trim()
        if (FENCE_RX.containsMatchIn(line)) {
            inFence = !inFence
            if (buf.isNotEmpty()) buf.append('\n')
            buf.append(line)
            continue
        }
        if (inFence) {
            if (buf.isNotEmpty()) buf.append('\n')
            buf.append(line)
            continue
        }
        val bareUrl = BARE_IMAGE_URL_RX.matchEntire(trimmed)
        if (bareUrl != null) {
            flushText()
            out += DeckContentSegment.Image(source = bareUrl.groupValues[1], alt = "")
            continue
        }
        val barePath = BARE_IMAGE_PATH_RX.matchEntire(trimmed)
        if (barePath != null) {
            flushText()
            val path = barePath.groupValues[1]
            out += DeckContentSegment.Image(source = path, alt = path.substringAfterLast('/'))
            continue
        }
        val matches = MARKDOWN_IMAGE_RX.findAll(line).toList()
        if (matches.isEmpty()) {
            if (buf.isNotEmpty()) buf.append('\n')
            buf.append(line)
            continue
        }
        var cursor = 0
        for (m in matches) {
            val before = line.substring(cursor, m.range.first)
            if (before.isNotBlank()) {
                if (buf.isNotEmpty()) buf.append('\n')
                buf.append(before.trimEnd())
            }
            flushText()
            val alt = m.groupValues[1].trim()
            val src = m.groupValues[2].trim().substringBefore(" \"").trim().removeSurrounding("<", ">")
            if (src.isNotEmpty()) {
                out += DeckContentSegment.Image(source = src, alt = alt)
            }
            cursor = m.range.last + 1
        }
        val tail = line.substring(cursor)
        if (tail.isNotBlank()) {
            if (buf.isNotEmpty()) buf.append('\n')
            buf.append(tail.trimStart())
        }
    }
    flushText()
    return out
}

internal fun firstToolInputPreview(inputJson: String?): String? {
    val raw = inputJson?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (!raw.startsWith("{")) return raw.lineSequence().firstOrNull()?.trim()?.take(180)
    val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return raw.take(180)
    val preferred = arrayOf("command", "cmd", "file_path", "path", "target", "pattern", "query", "url", "cwd", "description")
    for (k in preferred) {
        if (obj.has(k) && !obj.isNull(k)) {
            val v = obj.opt(k)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            if (v != null) return v.take(180)
        }
    }
    val it = obj.keys()
    while (it.hasNext()) {
        val k = it.next()
        if (!obj.isNull(k)) {
            val v = obj.opt(k)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            if (v != null) return v.take(180)
        }
    }
    return null
}

internal fun formatToolInputLines(inputJson: String?): List<Pair<String, String>> {
    val raw = inputJson?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
    val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return listOf("" to raw)
    if (obj.length() == 0) return emptyList()
    val preferred = listOf("command", "cmd", "file_path", "path", "target", "pattern", "query", "url", "cwd", "description")
    val seen = HashSet<String>()
    val result = ArrayList<Pair<String, String>>()
    fun appendKey(key: String) {
        if (!seen.add(key) || !obj.has(key) || obj.isNull(key)) return
        val value = obj.opt(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return
        result += key to value
    }
    for (k in preferred) appendKey(k)
    val rest = ArrayList<String>()
    val it = obj.keys()
    while (it.hasNext()) {
        val k = it.next()
        if (k !in seen) rest += k
    }
    rest.sort()
    for (k in rest) appendKey(k)
    return result
}

internal fun resolveDeckImageFile(
    runtime: Runtime,
    source: String,
): File? {
    val clean = source.trim().removeSurrounding("<", ">")
    if (clean.isEmpty()) return null
    if (clean.startsWith("file://")) {
        val path = runCatching { Uri.parse(clean).path }.getOrNull() ?: clean.removePrefix("file://")
        return File(path).takeIf { it.isFile } ?: runtime.proot.guestFile(path)?.takeIf { it.isFile }
    }
    if (clean.startsWith("~/")) {
        val guest = "${Proot.GUEST_HOME}/${clean.removePrefix("~/")}"
        return runtime.proot.guestFile(guest)?.takeIf { it.isFile }
    }
    if (clean.startsWith("/")) {
        File(clean).takeIf { it.isFile }?.let { return it }
        return runtime.proot.guestFile(clean)?.takeIf { it.isFile }
    }
    return runtime.proot.guestFile("${Proot.GUEST_HOME}/$clean")?.takeIf { it.isFile }
}

internal fun isImageFilePart(
    mediaType: String,
    url: String,
    filename: String?,
): Boolean = mediaType.startsWith("image/", ignoreCase = true) || isImage(filename) || isImage(url.substringBefore('?'))

private sealed interface DeckImageLoadState {
    data object Loading : DeckImageLoadState

    data class Ready(
        val bitmap: ImageBitmap,
    ) : DeckImageLoadState

    data object Failed : DeckImageLoadState
}

internal object DeckImageCache {
    private const val MAX_DIM = 1440
    private const val MAX_BYTES = 12 * 1024 * 1024
    private const val TIMEOUT_MS = 15_000

    private val memory = LruCache<String, ImageBitmap>(32)

    suspend fun load(
        context: Context,
        source: String,
        resolveLocalFile: (String) -> File?,
    ): ImageBitmap? {
        val key = source.trim()
        if (key.isEmpty()) return null
        memory.get(key)?.let { return it }
        val decoded =
            withContext(Dispatchers.IO) {
                when {
                    key.startsWith("http://", ignoreCase = true) || key.startsWith("https://", ignoreCase = true) ->
                        loadNetwork(context, key)
                    key.startsWith("content://", ignoreCase = true) ->
                        loadContentUri(context, key)
                    else ->
                        resolveLocalFile(key)?.let(::decodeFileSampled)
                }
            }
        if (decoded != null) memory.put(key, decoded)
        return decoded
    }

    private fun loadNetwork(
        context: Context,
        urlStr: String,
    ): ImageBitmap? {
        val cacheDir = File(context.cacheDir, "deck-images").apply { mkdirs() }
        val digest =
            MessageDigest
                .getInstance("SHA-256")
                .digest(urlStr.toByteArray(Charsets.UTF_8))
                .take(12)
                .joinToString("") { "%02x".format(it) }
        val cached = File(cacheDir, digest)
        if (cached.isFile && cached.length() > 0L) {
            decodeFileSampled(cached)?.let { return it }
            cached.delete()
        }
        val bytes = fetchBytes(urlStr) ?: return null
        val bmp = decodeBytesSampled(bytes) ?: return null
        runCatching {
            val tmp = File(cached.path + ".tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(cached)
        }
        return bmp
    }

    private fun fetchBytes(
        urlStr: String,
        depth: Int = 0,
    ): ByteArray? {
        if (depth > 4) return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("User-Agent", "Omalauncher/1.0")
                setRequestProperty("Accept", "image/*,*/*;q=0.8")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val next = conn.getHeaderField("Location") ?: return null
                val resolved = URL(URL(urlStr), next).toString()
                conn.disconnect()
                return fetchBytes(resolved, depth + 1)
            }
            if (code !in 200..299) return null
            conn.inputStream.use(::readBoundedBytes)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun readBoundedBytes(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > MAX_BYTES) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun loadContentUri(
        context: Context,
        uriStr: String,
    ): ImageBitmap? =
        runCatching {
            context.contentResolver.openInputStream(Uri.parse(uriStr))?.use(::readBoundedBytes)
        }.getOrNull()?.let(::decodeBytesSampled)

    private fun decodeFileSampled(file: File): ImageBitmap? =
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val opts = BitmapFactory.Options().apply { inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight) }
            BitmapFactory.decodeFile(file.path, opts)?.asImageBitmap()
        }.getOrNull()

    private fun decodeBytesSampled(bytes: ByteArray): ImageBitmap? =
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts = BitmapFactory.Options().apply { inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight) }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
        }.getOrNull()

    private fun computeSampleSize(
        w: Int,
        h: Int,
    ): Int {
        if (w <= 0 || h <= 0) return 1
        var sample = 1
        while (w / sample > MAX_DIM || h / sample > MAX_DIM) sample *= 2
        return sample
    }
}

@Composable
internal fun DeckInlineImageCard(
    source: String,
    alt: String,
    resolveLocalFile: (String) -> File?,
    onExpand: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    var retryTick by remember(source) { mutableIntStateOf(0) }
    val state by produceState<DeckImageLoadState>(DeckImageLoadState.Loading, source, retryTick) {
        value = DeckImageLoadState.Loading
        val bmp = DeckImageCache.load(context, source, resolveLocalFile)
        value = if (bmp != null) DeckImageLoadState.Ready(bmp) else DeckImageLoadState.Failed
    }
    val shape = RoundedCornerShape(16.dp)
    val cardBorder = lerp(scheme.outlineVariant, scheme.primary, 0.30f)

    when (val s = state) {
        DeckImageLoadState.Loading -> {
            val shimmer = rememberInfiniteTransition(label = "deckImgShimmer")
            val shift by shimmer.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse),
                label = "deckImgShimmerShift",
            )
            Surface(
                modifier = modifier.fillMaxWidth().height(164.dp),
                shape = shape,
                color = scheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, cardBorder),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                colors =
                                    listOf(
                                        scheme.surfaceContainerLow,
                                        lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.22f + 0.14f * shift),
                                        scheme.surfaceContainerLow,
                                    ),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(scheme.surfaceContainerHigh.copy(alpha = 0.85f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BasicText(
                            stringResource(R.string.deck_image_loading),
                            style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.5.sp),
                        )
                    }
                }
            }
        }
        is DeckImageLoadState.Ready -> {
            var shown by remember(source) { mutableStateOf(false) }
            LaunchedEffect(s.bitmap) { shown = true }
            val reveal by animateFloatAsState(
                targetValue = if (shown) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                label = "deckImgReveal",
            )
            Surface(
                modifier =
                    modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val sc = 0.96f + 0.04f * reveal
                            scaleX = sc
                            scaleY = sc
                            alpha = reveal
                        }
                        .clip(shape)
                        .clickable { onExpand(source, alt) },
                shape = shape,
                color = scheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, cardBorder),
                shadowElevation = 4.dp,
            ) {
                Box(Modifier.fillMaxWidth()) {
                    Image(
                        bitmap = s.bitmap,
                        contentDescription = alt.ifBlank { null },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 300.dp),
                        contentScale = ContentScale.Fit,
                    )
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color(0xAA0C0D12))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        ZoomIconGlyph(Color.White)
                    }
                    if (alt.isNotBlank()) {
                        Box(
                            Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp)
                                .clip(CircleShape)
                                .background(Color(0xBB0C0D12))
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        ) {
                            BasicText(
                                alt,
                                style = Mono.copy(color = Color(0xFFF3F4F8), fontSize = 10.5.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        DeckImageLoadState.Failed -> {
            Surface(
                modifier = modifier.fillMaxWidth(),
                shape = shape,
                color = scheme.surfaceContainerLow,
                border = BorderStroke(1.dp, scheme.outlineVariant),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BasicText(
                            stringResource(R.string.deck_image_failed),
                            style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                        )
                        BasicText(
                            alt.ifBlank { source.substringAfterLast('/') },
                            style = MonoCode.copy(color = scheme.onSurfaceVariant.copy(alpha = 0.72f), fontSize = 10.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(scheme.primaryContainer)
                            .clickable { retryTick++ }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        BasicText(
                            stringResource(R.string.deck_image_retry),
                            style = Mono.copy(color = scheme.onPrimaryContainer, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DeckImagePeekCarousel(
    items: List<DeckImageItem>,
    resolveLocalFile: (String) -> File?,
    onOpenGallery: (List<DeckImageItem>, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    if (items.size == 1) {
        val single = items[0]
        DeckInlineImageCard(
            source = single.source,
            alt = single.alt,
            resolveLocalFile = resolveLocalFile,
            onExpand = { _, _ -> onOpenGallery(items, 0) },
            modifier = modifier,
        )
        return
    }
    val scheme = MaterialTheme.colorScheme
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { items.size })
    val scope = rememberCoroutineScope()
    val cardBorder = lerp(scheme.outlineVariant, scheme.primary, 0.36f)
    val cardShape = RoundedCornerShape(16.dp)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(end = 44.dp),
            pageSpacing = 8.dp,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            val item = items.getOrNull(page) ?: return@HorizontalPager
            val offsetFraction = abs(pagerState.getOffsetDistanceInPages(page)).coerceIn(0f, 1f)
            val context = LocalContext.current
            var retryTick by remember(item.source) { mutableIntStateOf(0) }
            val loadState by produceState<DeckImageLoadState>(DeckImageLoadState.Loading, item.source, retryTick) {
                value = DeckImageLoadState.Loading
                val bmp = DeckImageCache.load(context, item.source, resolveLocalFile)
                value = if (bmp != null) DeckImageLoadState.Ready(bmp) else DeckImageLoadState.Failed
            }

            Surface(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 10.5f)
                        .graphicsLayer {
                            val s = 1f - 0.055f * offsetFraction
                            scaleX = s
                            scaleY = s
                            alpha = 1f - 0.22f * offsetFraction
                        }
                        .clip(cardShape)
                        .clickable { onOpenGallery(items, page) },
                shape = cardShape,
                color = scheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, cardBorder),
                shadowElevation = 4.dp,
            ) {
                Box(Modifier.fillMaxSize()) {
                    when (val st = loadState) {
                        DeckImageLoadState.Loading ->
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(lerp(scheme.surfaceContainerLow, scheme.primaryContainer, 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                BasicText(
                                    stringResource(R.string.deck_image_loading),
                                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.sp),
                                )
                            }
                        is DeckImageLoadState.Ready ->
                            Image(
                                bitmap = st.bitmap,
                                contentDescription = item.alt.ifBlank { null },
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        DeckImageLoadState.Failed ->
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clickable { retryTick++ },
                                contentAlignment = Alignment.Center,
                            ) {
                                BasicText(
                                    stringResource(R.string.deck_image_retry),
                                    style = Mono.copy(color = scheme.primary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                )
                            }
                    }

                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .clip(CircleShape)
                            .background(Color(0xB80B0E12))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        BasicText(
                            "${page + 1} / ${items.size}",
                            style = MonoCode.copy(color = Color(0xFFF3F6FA), fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }

                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    1f to Color(0xCC090B0E),
                                ),
                            )
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            BasicText(
                                item.alt.ifBlank { item.source.substringAfterLast('/') },
                                Modifier.weight(1f, fill = false),
                                style = Mono.copy(color = Color(0xFFF3F6FA), fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(
                                Modifier
                                    .padding(start = 8.dp)
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x9912161E)),
                                contentAlignment = Alignment.Center,
                            ) {
                                ZoomIconGlyph(Color.White)
                            }
                        }
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (i in items.indices) {
                val selected = pagerState.currentPage == i
                val dotW by animateDpAsState(
                    targetValue = if (selected) 16.dp else 5.dp,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 520f),
                    label = "carouselDotW",
                )
                Box(
                    Modifier
                        .height(5.dp)
                        .width(dotW)
                        .clip(CircleShape)
                        .background(if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.72f))
                        .clickable { scope.launch { pagerState.animateScrollToPage(i) } },
                )
            }
        }
    }
}

@Composable
internal fun DeckImageGalleryLightbox(
    session: DeckGallerySession,
    resolveLocalFile: (String) -> File?,
    onDismiss: () -> Unit,
) {
    if (session.items.isEmpty()) return
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val startIdx = clampGalleryIndex(session.initialIndex, session.items.size)
    val pagerState = rememberPagerState(initialPage = startIdx, pageCount = { session.items.size })
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var dragDismissY by remember { mutableFloatStateOf(0f) }
    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    LaunchedEffect(pagerState.currentPage) {
        scale = 1f
        offset = Offset.Zero
        dragDismissY = 0f
    }

    val currentItem = session.items[clampGalleryIndex(pagerState.currentPage, session.items.size)]
    val bgAlpha = (0.94f - (abs(dragDismissY) / (dismissThresholdPx * 2.4f)).coerceIn(0f, 0.55f))

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BackHandler(onBack = onDismiss)
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF08090D).copy(alpha = bgAlpha)),
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = canLightboxSwipePage(scale),
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val item = session.items.getOrNull(page) ?: return@HorizontalPager
                val bmp by produceState<ImageBitmap?>(null, item.source) {
                    value = DeckImageCache.load(context, item.source, resolveLocalFile)
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(item.source) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.2f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.5f
                                    }
                                },
                                onTap = {
                                    if (canLightboxSwipePage(scale)) onDismiss()
                                },
                            )
                        }
                        .pointerInput(item.source) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 4.5f)
                                scale = nextScale
                                offset = if (nextScale <= 1.02f) Offset.Zero else offset + pan
                            }
                        }
                        .pointerInput(item.source, scale) {
                            if (!canLightboxSwipePage(scale)) return@pointerInput
                            detectVerticalDragGestures(
                                onDragEnd = {
                                    if (abs(dragDismissY) > dismissThresholdPx) onDismiss() else dragDismissY = 0f
                                },
                                onDragCancel = { dragDismissY = 0f },
                                onVerticalDrag = { _, dragAmount ->
                                    dragDismissY += dragAmount
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedVisibility(
                        visible = bmp != null,
                        enter = fadeIn(tween(180)) + scaleIn(spring(dampingRatio = 0.82f, stiffness = 420f), initialScale = 0.92f),
                        exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.94f),
                    ) {
                        bmp?.let { img ->
                            Image(
                                bitmap = img,
                                contentDescription = item.alt.ifBlank { null },
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 14.dp, vertical = 72.dp)
                                        .graphicsLayer {
                                            scaleX = scale
                                            scaleY = scale
                                            translationX = offset.x
                                            translationY = offset.y + dragDismissY
                                        },
                                contentScale = ContentScale.Fit,
                            )
                        }
                    }
                }
            }

            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (session.items.size > 1) {
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(Color(0xCC14161D))
                                .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            BasicText(
                                "${pagerState.currentPage + 1} / ${session.items.size}",
                                style = MonoCode.copy(color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }
                    val caption = currentItem.alt.ifBlank { currentItem.source.substringAfterLast('/') }
                    if (caption.isNotBlank()) {
                        Box(
                            Modifier
                                .weight(1f, fill = false)
                                .clip(CircleShape)
                                .background(Color(0xBB14161D))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            BasicText(
                                caption,
                                style = Mono.copy(color = Color(0xFFF5F6FA), fontSize = 12.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(Color(0xCC1B1E28))
                            .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                            .clickable {
                                scope.launch {
                                    shareDeckMedia(context, currentItem.source, resolveLocalFile)
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        BasicText(
                            stringResource(R.string.deck_gallery_share),
                            style = Mono.copy(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(Color(0xCC1B1E28))
                            .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        BasicText(
                            stringResource(R.string.deck_image_close),
                            style = Mono.copy(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
            }

            if (session.items.size > 1) {
                LazyRow(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(bottom = 18.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    itemsIndexed(session.items, key = { idx, it -> "${it.source}-$idx" }) { idx, item ->
                        val active = idx == pagerState.currentPage
                        val thumb by produceState<ImageBitmap?>(null, item.source) {
                            value = DeckImageCache.load(context, item.source, resolveLocalFile)
                        }
                        Box(
                            Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF151820))
                                .border(
                                    width = if (active) 2.dp else 1.dp,
                                    color = if (active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.20f),
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .graphicsLayer {
                                    alpha = if (active) 1f else 0.62f
                                    val s = if (active) 1.06f else 1f
                                    scaleX = s
                                    scaleY = s
                                }
                                .clickable { scope.launch { pagerState.animateScrollToPage(idx) } },
                            contentAlignment = Alignment.Center,
                        ) {
                            thumb?.let { bmp ->
                                Image(
                                    bitmap = bmp,
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun shareDeckMedia(
    context: Context,
    source: String,
    resolveLocalFile: (String) -> File?,
) {
    val file =
        withContext(Dispatchers.IO) {
            val local = resolveLocalFile(source)
            if (local != null && local.isFile) {
                val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
                val ext = local.extension.ifBlank { "png" }
                val target = File(shareDir, "deck-${System.currentTimeMillis()}.$ext")
                runCatching { local.copyTo(target, overwrite = true) }.getOrNull() ?: local
            } else if (source.startsWith("http://", ignoreCase = true) || source.startsWith("https://", ignoreCase = true)) {
                val cacheDir = File(context.cacheDir, "deck-images")
                val digest =
                    MessageDigest
                        .getInstance("SHA-256")
                        .digest(source.trim().toByteArray(Charsets.UTF_8))
                        .take(12)
                        .joinToString("") { "%02x".format(it) }
                val cached = File(cacheDir, digest)
                if (cached.isFile) {
                    val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
                    val target = File(shareDir, "deck-$digest.png")
                    runCatching { cached.copyTo(target, overwrite = true) }.getOrNull()
                } else {
                    null
                }
            } else {
                null
            }
        } ?: return
    runCatching {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
internal fun DeckFileAttachmentCard(
    file: FilePart,
    resolveLocalFile: (String) -> File?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val displayName = file.filename?.takeIf { it.isNotBlank() } ?: file.url.substringAfterLast('/')
    val ext = displayName.substringAfterLast('.', "").uppercase(Locale.ROOT).take(5).ifEmpty { "FILE" }
    val cardShape = RoundedCornerShape(14.dp)
    val badgeColor =
        when (ext) {
            "PDF" -> scheme.error
            "ZIP", "TAR", "GZ" -> scheme.tertiary
            "KT", "JAVA", "PY", "JS", "TS", "JSON", "HTML", "XML", "SH", "MD" -> scheme.primary
            else -> scheme.secondary
        }

    Row(
        modifier
            .widthIn(max = 300.dp)
            .clip(cardShape)
            .background(lerp(scheme.surfaceContainerLow, scheme.surfaceContainerHigh, 0.45f))
            .border(1.dp, lerp(scheme.outlineVariant, scheme.primary, 0.30f), cardShape)
            .clickable {
                scope.launch { openDeckFileAttachment(context, file.url, file.mediaType, resolveLocalFile) }
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(badgeColor.copy(alpha = 0.18f))
                .border(1.dp, badgeColor.copy(alpha = 0.42f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                ext,
                style = MonoCode.copy(color = badgeColor, fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                softWrap = false,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                displayName,
                style = Mono.copy(color = scheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                file.mediaType.ifBlank { stringResource(R.string.deck_file_open) },
                style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicText(
            stringResource(R.string.deck_file_open),
            style = MonoCode.copy(color = scheme.primary, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            softWrap = false,
        )
    }
}

private suspend fun openDeckFileAttachment(
    context: Context,
    source: String,
    mime: String,
    resolveLocalFile: (String) -> File?,
) {
    val target =
        withContext(Dispatchers.IO) {
            val local = resolveLocalFile(source) ?: return@withContext null
            runCatching {
                runCatching { FileProvider.getUriForFile(context, context.packageName + ".files", local) }.getOrElse {
                    val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
                    val copied = File(shareDir, local.name)
                    local.copyTo(copied, overwrite = true)
                    FileProvider.getUriForFile(context, context.packageName + ".files", copied)
                }
            }.getOrNull()
        } ?: return
    runCatching {
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(target, mime.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        context.startActivity(intent)
    }
}

@Composable
internal fun DeckImageLightbox(
    source: String,
    alt: String,
    resolveLocalFile: (String) -> File?,
    onDismiss: () -> Unit,
) {
    DeckImageGalleryLightbox(
        session = DeckGallerySession(listOf(DeckImageItem(source, alt)), 0),
        resolveLocalFile = resolveLocalFile,
        onDismiss = onDismiss,
    )
}

@Composable
private fun ZoomIconGlyph(color: Color) {
    Canvas(Modifier.size(13.dp)) {
        val u = size.width / 13f
        val s = 1.5f * u
        drawLine(color, Offset(2f * u, 5f * u), Offset(2f * u, 2f * u), s, StrokeCap.Round)
        drawLine(color, Offset(2f * u, 2f * u), Offset(5f * u, 2f * u), s, StrokeCap.Round)
        drawLine(color, Offset(11f * u, 8f * u), Offset(11f * u, 11f * u), s, StrokeCap.Round)
        drawLine(color, Offset(11f * u, 11f * u), Offset(8f * u, 11f * u), s, StrokeCap.Round)
    }
}
