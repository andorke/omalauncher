package dev.omalauncher.ui.home

import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.LocalNothingSurfaceColors
import androidx.compose.foundation.layout.heightIn
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainHeight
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
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Immutable
internal data class DeckImageItem(
    val source: String,
    val alt: String = "",
    val partId: String? = null,
) {
    val pageKey: String get() = if (partId != null) "part:$partId" else "source:$source"
}

@Immutable
internal data class DeckGallerySession(
    val items: List<DeckImageItem>,
    val initialIndex: Int,
)

@Immutable
internal sealed interface DeckRenderBlock {
    @Immutable
    data class Markdown(
        val text: String,
    ) : DeckRenderBlock

    @Immutable
    data class OpenUi(
        val source: String,
        val blockIndex: Int,
        val closed: Boolean,
    ) : DeckRenderBlock

    @Immutable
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

    val out = ArrayList<DeckRenderBlock>(3)
    var openUiIndex = 0
    fun flushMarkdown() {
        if (textChunks.isNotEmpty()) {
            out += DeckRenderBlock.Markdown(textChunks.joinToString("\n\n"))
            textChunks.clear()
        }
    }
    for (img in fileImages) addImg(img)
    for (seg in segments) {
        when (seg) {
            is DeckContentSegment.Image -> addImg(DeckImageItem(seg.source, seg.alt))
            is DeckContentSegment.Markdown -> {
                val trimmed = seg.text.trim()
                if (trimmed.isNotEmpty()) textChunks += trimmed
            }
            is DeckContentSegment.OpenUi -> {
                flushMarkdown()
                out += DeckRenderBlock.OpenUi(seg.source, openUiIndex++, seg.closed)
            }
        }
    }
    flushMarkdown()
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

    data class OpenUi(
        val source: String,
        val closed: Boolean,
    ) : DeckContentSegment

    data class Image(
        val source: String,
        val alt: String = "",
    ) : DeckContentSegment
}

private val MARKDOWN_IMAGE_RX = Regex("""!\[([^\]\n]*)\]\(([^)\n]+)\)""")
private val BARE_IMAGE_URL_RX = Regex("""^(https?://\S+\.(?:png|jpe?g|webp|gif)(?:\?\S*)?)$""", RegexOption.IGNORE_CASE)
private val BARE_IMAGE_PATH_RX = Regex("""^((?:file://|/root/|~/|/sdcard/|/storage/|/tmp/)\S+\.(?:png|jpe?g|webp|gif))$""", RegexOption.IGNORE_CASE)
private val OPEN_FENCE_RX = Regex("""^\s*(`{3,}|~{3,})(.*)$""")

private fun isOpenUiFenceInfo(info: String): Boolean {
    val lang = info.trim().substringBefore(' ').lowercase(Locale.ROOT)
    return lang == "openui" || lang == "openui-lang"
}

private fun isClosingFence(
    trimmed: String,
    markerChar: Char,
    markerLen: Int,
): Boolean = trimmed.length >= markerLen && trimmed.all { it == markerChar }

internal fun splitFrozenMarkdownPrefix(markdown: String): Pair<List<String>, String> {
    if (markdown.isEmpty()) return emptyList<String>() to ""
    val lines = markdown.lines()
    val completed = ArrayList<String>()
    val current = StringBuilder()
    var inFence = false
    var fenceChar = '`'
    var fenceLen = 3
    var sawBlankOutsideFence = false

    fun flushCurrentToCompleted() {
        val text = current.toString().trimEnd()
        current.setLength(0)
        if (text.isNotBlank()) completed += text
    }

    for ((idx, line) in lines.withIndex()) {
        val trimmed = line.trim()
        if (inFence) {
            if (current.isNotEmpty()) current.append('\n')
            current.append(line)
            if (isClosingFence(trimmed, fenceChar, fenceLen)) {
                inFence = false
            }
            continue
        }
        if (trimmed.isEmpty() && idx < lines.lastIndex) {
            if (current.isNotEmpty()) {
                flushCurrentToCompleted()
                sawBlankOutsideFence = true
            }
            continue
        }
        val match = OPEN_FENCE_RX.matchEntire(line)
        if (match != null) {
            val marker = match.groupValues[1]
            inFence = true
            fenceChar = marker[0]
            fenceLen = marker.length
        }
        if (current.isNotEmpty()) current.append('\n')
        current.append(line)
    }

    if (!sawBlankOutsideFence || completed.isEmpty()) {
        return emptyList<String>() to markdown
    }
    return completed to current.toString()
}

internal fun extractOpenUiSources(markdown: String): List<String> =
    parseDeckMarkdownSegments(markdown)
        .filterIsInstance<DeckContentSegment.OpenUi>()
        .map { it.source }
        .filter { it.isNotBlank() }

internal fun stripOpenUiBlocks(markdown: String): String {
    if (markdown.isBlank()) return ""
    val out = StringBuilder()
    var inOpenUi = false
    var inOtherFence = false
    var fenceChar = '`'
    var fenceLen = 3
    for (line in markdown.lines()) {
        val trimmed = line.trim()
        if (inOpenUi) {
            if (isClosingFence(trimmed, fenceChar, fenceLen)) inOpenUi = false
            continue
        }
        if (inOtherFence) {
            if (isClosingFence(trimmed, fenceChar, fenceLen)) inOtherFence = false
            if (out.isNotEmpty()) out.append('\n')
            out.append(line)
            continue
        }
        val match = OPEN_FENCE_RX.matchEntire(line)
        if (match != null) {
            val marker = match.groupValues[1]
            val info = match.groupValues[2]
            fenceChar = marker[0]
            fenceLen = marker.length
            if (isOpenUiFenceInfo(info)) {
                inOpenUi = true
                continue
            }
            inOtherFence = true
        }
        if (out.isNotEmpty()) out.append('\n')
        out.append(line)
    }
    return out.toString().replace(Regex("\n{3,}"), "\n\n").trim()
}

internal fun parseDeckMarkdownSegments(markdown: String): List<DeckContentSegment> {
    if (markdown.isBlank()) return emptyList()
    val out = ArrayList<DeckContentSegment>()
    val buf = StringBuilder()
    val openUiBuf = StringBuilder()
    var inOpenUiFence = false
    var inOtherFence = false
    var fenceChar = '`'
    var fenceLen = 3

    fun flushText() {
        val text = buf.toString().trim()
        buf.setLength(0)
        if (text.isNotEmpty()) out += DeckContentSegment.Markdown(text)
    }

    fun flushOpenUi(closed: Boolean) {
        val src = openUiBuf.toString().trim()
        openUiBuf.setLength(0)
        if (src.isNotEmpty()) out += DeckContentSegment.OpenUi(source = src, closed = closed)
    }

    val lines = markdown.lines()
    for (line in lines) {
        val trimmed = line.trim()
        if (inOpenUiFence) {
            if (isClosingFence(trimmed, fenceChar, fenceLen)) {
                inOpenUiFence = false
                flushOpenUi(closed = true)
            } else {
                if (openUiBuf.isNotEmpty()) openUiBuf.append('\n')
                openUiBuf.append(line)
            }
            continue
        }
        if (inOtherFence) {
            if (isClosingFence(trimmed, fenceChar, fenceLen)) inOtherFence = false
            if (buf.isNotEmpty()) buf.append('\n')
            buf.append(line)
            continue
        }
        val fenceMatch = OPEN_FENCE_RX.matchEntire(line)
        if (fenceMatch != null) {
            val marker = fenceMatch.groupValues[1]
            val info = fenceMatch.groupValues[2]
            fenceChar = marker[0]
            fenceLen = marker.length
            if (isOpenUiFenceInfo(info)) {
                flushText()
                inOpenUiFence = true
            } else {
                inOtherFence = true
                if (buf.isNotEmpty()) buf.append('\n')
                buf.append(line)
            }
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
    if (inOpenUiFence) flushOpenUi(closed = false)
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
    cwd: String,
): File? {
    val clean = source.trim().removeSurrounding("<", ">")
    if (clean.isEmpty()) return null
    val link = classifyDeckLink(clean) as? DeckLinkTarget.Local
    if (link != null && isDeckHtmlFile(link.path)) return link.resolveFile(runtime, cwd, File::isFile)?.second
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
): Boolean =
    !isDeckHtmlFile(filename, mediaType) && !isDeckHtmlFile(url.substringBefore('?').substringBefore('#')) &&
        (mediaType.startsWith("image/", ignoreCase = true) || isImage(filename) || isImage(url.substringBefore('?')))

internal fun deckImageFrameAspect(size: IntSize?): Float =
    if (size != null && size.width > 0 && size.height > 0) size.width.toFloat() / size.height else 16f / 10.5f

internal fun deckImageFrameHeight(width: Int, aspect: Float, min: Int, max: Int): Int =
    (width / aspect).roundToInt().coerceIn(min, max)

private fun Modifier.deckImageFrame(aspect: Float): Modifier =
    fillMaxWidth().layout { measurable, constraints ->
        val height = constraints.constrainHeight(deckImageFrameHeight(constraints.maxWidth, aspect, 120.dp.roundToPx(), 300.dp.roundToPx()))
        val child = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
        layout(child.width, height) { child.placeRelative(0, 0) }
    }

private sealed interface DeckImageLoadState {
    data object Loading : DeckImageLoadState

    data class Ready(val bitmap: ImageBitmap, val cached: Boolean = false) : DeckImageLoadState

    data object Failed : DeckImageLoadState
}

@Composable
private fun rememberDeckImage(
    source: String,
    resolveLocalFile: (String) -> File?,
    retryTick: Int,
): DeckImageLoadState {
    val context = LocalContext.current
    val loadState = remember(source, retryTick) {
        val cached = DeckImageCache.peek(source)
        mutableStateOf<DeckImageLoadState>(if (cached != null) DeckImageLoadState.Ready(cached, cached = true) else DeckImageLoadState.Loading)
    }
    LaunchedEffect(loadState) {
        if (loadState.value == DeckImageLoadState.Loading) {
            val bitmap = DeckImageCache.load(context, source, resolveLocalFile)
            loadState.value = if (bitmap != null) DeckImageLoadState.Ready(bitmap) else DeckImageLoadState.Failed
        }
    }
    return loadState.value
}

@Composable
private fun DeckImageFrame(
    item: DeckImageItem,
    resolveLocalFile: (String) -> File?,
    onExpand: () -> Unit,
    modifier: Modifier,
    pageLabel: String? = null,
    shape: RoundedCornerShape = RoundedCornerShape(18.dp),
    borderColor: Color? = null,
) {
    val scheme = MaterialTheme.colorScheme
    var retryTick by remember(item.source) { mutableIntStateOf(0) }
    val state = rememberDeckImage(item.source, resolveLocalFile, retryTick)
    val card = if (state is DeckImageLoadState.Ready) modifier.clickable(onClick = onExpand) else modifier
    Surface(
        modifier = card,
        shape = shape,
        color = scheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, borderColor ?: LocalNothingSurfaceColors.current.border),
    ) {
        Box(Modifier.fillMaxSize()) {
            when (state) {
                DeckImageLoadState.Loading ->
                    Box(
                        Modifier.fillMaxSize().background(lerp(scheme.surfaceContainerLow, scheme.primaryContainer, 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(
                            stringResource(R.string.deck_image_loading),
                            style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.5.sp),
                        )
                    }
                is DeckImageLoadState.Ready -> {
                    val reduced = LocalReduceMotion.current
                    val reveal = remember(state.bitmap, reduced) { Animatable(if (state.cached || reduced) 1f else 0f) }
                    LaunchedEffect(reveal) {
                        if (reveal.value < 1f) reveal.animateTo(1f, tween(180))
                    }
                    Image(
                        bitmap = state.bitmap,
                        contentDescription = item.alt.ifBlank { null },
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = reveal.value },
                        contentScale = ContentScale.Fit,
                    )
                    if (pageLabel == null) {
                        DeckImageZoomBadge(Modifier.align(Alignment.TopEnd).padding(8.dp))
                        if (item.alt.isNotBlank()) {
                            BasicText(
                                item.alt,
                                Modifier.align(Alignment.BottomStart).padding(8.dp)
                                    .clip(CircleShape).background(Color(0xBB0C0D12)).padding(horizontal = 9.dp, vertical = 3.dp),
                                style = Mono.copy(color = Color(0xFFF3F4F8), fontSize = 10.5.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                DeckImageLoadState.Failed ->
                    Row(
                        Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            BasicText(
                                stringResource(R.string.deck_image_failed),
                                style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                            )
                            BasicText(
                                item.alt.ifBlank { item.source.substringAfterLast('/') },
                                style = MonoCode.copy(color = scheme.onSurfaceVariant.copy(alpha = 0.72f), fontSize = 10.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicText(
                            stringResource(R.string.deck_image_retry),
                            Modifier.clip(CircleShape).background(scheme.primaryContainer)
                                .clickable { retryTick++ }.padding(horizontal = 10.dp, vertical = 5.dp),
                            style = Mono.copy(color = scheme.onPrimaryContainer, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }
            }
            if (pageLabel != null) {
                BasicText(
                    pageLabel,
                    Modifier.align(Alignment.TopEnd).padding(8.dp).clip(CircleShape)
                        .background(Color(0xB80B0E12)).border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MonoCode.copy(color = Color(0xFFF3F6FA), fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                )
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0xCC090B0E)))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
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
                    if (state is DeckImageLoadState.Ready) DeckImageZoomBadge(Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun DeckImageZoomBadge(modifier: Modifier) {
    Box(
        modifier.size(26.dp).clip(CircleShape).background(Color(0xAA0C0D12))
            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        ZoomIconGlyph(Color.White)
    }
}

@Composable
internal fun DeckInlineImageCard(
    source: String,
    alt: String,
    resolveLocalFile: (String) -> File?,
    onExpand: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(18.dp),
    borderColor: Color? = null,
) {
    val aspect = rememberSaveable(source) { deckImageFrameAspect(DeckImageCache.dimensions(source)) }
    DeckImageFrame(
        item = DeckImageItem(source, alt),
        resolveLocalFile = resolveLocalFile,
        onExpand = { onExpand(source, alt) },
        modifier = modifier.deckImageFrame(aspect),
        shape = shape,
        borderColor = borderColor,
    )
}

@Composable
internal fun DeckImagePeekCarousel(
    items: List<DeckImageItem>,
    resolveLocalFile: (String) -> File?,
    onOpenGallery: (List<DeckImageItem>, Int) -> Unit,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(18.dp),
    borderColor: Color? = null,
) {
    val first = items.firstOrNull() ?: return
    val aspect = rememberSaveable(first.source) { deckImageFrameAspect(DeckImageCache.dimensions(first.source)) }
    val scheme = MaterialTheme.colorScheme
    val pagerState = rememberPagerState(pageCount = { items.size })
    val scope = rememberCoroutineScope()
    val multiple = items.size > 1
    val reduced = LocalReduceMotion.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(end = if (!multiple) 0.dp else if (LocalCompactChat.current) 24.dp else 44.dp),
            pageSpacing = 8.dp,
            beyondViewportPageCount = 1,
            key = { items[it].pageKey },
            userScrollEnabled = multiple,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            val item = items.getOrNull(page) ?: return@HorizontalPager
            DeckImageFrame(
                item = item,
                resolveLocalFile = resolveLocalFile,
                onExpand = { onOpenGallery(items, page) },
                modifier = Modifier.deckImageFrame(aspect).graphicsLayer {
                    val distance = if (reduced) 0f else abs(pagerState.getOffsetDistanceInPages(page)).coerceIn(0f, 1f)
                    val scale = 1f - 0.055f * distance
                    scaleX = scale
                    scaleY = scale
                    alpha = 1f - 0.22f * distance
                },
                pageLabel = if (multiple) "${page + 1} / ${items.size}" else null,
                shape = shape,
                borderColor = borderColor,
            )
        }
        Row(
            Modifier.fillMaxWidth().height(5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (multiple) {
                for (i in items.indices) {
                    val selected = pagerState.currentPage == i
                    val dotWidth by animateDpAsState(
                        targetValue = if (selected) 16.dp else 5.dp,
                        animationSpec = spring(dampingRatio = 0.78f, stiffness = 520f),
                        label = "carouselDotW",
                    )
                    Box(
                        Modifier
                            .height(5.dp)
                            .width(dotWidth.coerceAtLeast(0.dp))
                            .clip(CircleShape)
                            .background(if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.72f))
                            .clickable { scope.launch { if (reduced) pagerState.scrollToPage(i) else pagerState.animateScrollToPage(i) } },
                    )
                }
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
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        DeckImageGalleryContent(session, resolveLocalFile, onDismiss)
    }
}

private fun Modifier.galleryDismissGesture(
    enabled: Boolean,
    threshold: Float,
    onDrag: (Float) -> Unit,
    onDismiss: () -> Unit,
) = pointerInput(enabled, threshold, onDismiss) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(pass = PointerEventPass.Initial)
        var vertical = false
        try {
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                if (change.id != down.id || change.isConsumed) break
                val delta = change.position - down.position
                if (!vertical) {
                    if (!change.pressed) break
                    if (delta.getDistance() < viewConfiguration.touchSlop) continue
                    if (abs(delta.x) >= abs(delta.y)) break
                    vertical = true
                }
                change.consume()
                if (!change.pressed) {
                    if (abs(delta.y) > threshold) onDismiss()
                    break
                }
                onDrag(delta.y)
            }
        } finally {
            if (vertical) onDrag(0f)
        }
    }
}

@Composable
internal fun DeckImageGalleryContent(
    session: DeckGallerySession,
    resolveLocalFile: (String) -> File?,
    onDismiss: () -> Unit,
) {
    if (session.items.isEmpty()) return
    val reduced = LocalReduceMotion.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val startIdx = clampGalleryIndex(session.initialIndex, session.items.size)
    val pagerState = rememberPagerState(initialPage = startIdx, pageCount = { session.items.size })
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var dragDismissY by remember { mutableFloatStateOf(0f) }
    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    val selectedPage = clampGalleryIndex(pagerState.settledPage, session.items.size)
    LaunchedEffect(selectedPage) {
        scale = 1f
        offset = Offset.Zero
        dragDismissY = 0f
    }

    val currentItem = session.items[selectedPage]

    BackHandler(onBack = onDismiss)
    Box(
        Modifier.fillMaxSize()
            .drawBehind {
                val fade = (abs(dragDismissY) / (dismissThresholdPx * 2.4f)).coerceAtMost(0.55f)
                drawRect(Color(0xFF08090D), alpha = 0.94f - fade)
            }
            .pointerInput(onDismiss) { detectTapGestures(onTap = { onDismiss() }) },
    ) {
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = canLightboxSwipePage(scale),
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize().galleryDismissGesture(
                    enabled = canLightboxSwipePage(scale),
                    threshold = dismissThresholdPx,
                    onDrag = { dragDismissY = it },
                    onDismiss = onDismiss,
                ),
            ) { page ->
                val item = session.items.getOrNull(page) ?: return@HorizontalPager
                var retry by remember(item.source) { mutableIntStateOf(0) }
                val image = rememberDeckImage(item.source, resolveLocalFile, retry)
                val bmp = (image as? DeckImageLoadState.Ready)?.bitmap
                val transform = rememberTransformableState { zoom, pan, _ ->
                    scale = (scale * zoom).coerceIn(1f, 4.5f)
                    offset = if (canLightboxSwipePage(scale)) Offset.Zero else offset + pan
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(item.source, bmp != null) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (bmp == null) return@detectTapGestures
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
                        .transformable(
                            state = transform,
                            canPan = { !canLightboxSwipePage(scale) },
                            enabled = bmp != null,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (image == DeckImageLoadState.Failed) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            BasicText(stringResource(R.string.deck_image_failed), style = Mono.copy(color = Color.White))
                            BasicText(
                                stringResource(R.string.deck_image_retry),
                                Modifier.clip(CircleShape).clickable { retry++ }.padding(16.dp),
                                style = Mono.copy(color = Color.White, fontWeight = FontWeight.SemiBold),
                            )
                        }
                    } else if (image == DeckImageLoadState.Loading) {
                        BasicText(stringResource(R.string.deck_image_loading), style = Mono.copy(color = Color.White))
                    }
                    AnimatedVisibility(
                        visible = bmp != null,
                        enter = if (reduced) fadeIn(tween(0)) else fadeIn(tween(180)) +
                            scaleIn(spring(dampingRatio = 0.82f, stiffness = 420f), initialScale = 0.92f),
                        exit = if (reduced) fadeOut(tween(0)) else fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.94f),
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
                                "${selectedPage + 1} / ${session.items.size}",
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
                        val active = idx == selectedPage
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
                                .clickable { scope.launch { if (reduced) pagerState.scrollToPage(idx) else pagerState.animateScrollToPage(idx) } },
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
    shape: RoundedCornerShape = RoundedCornerShape(18.dp),
    borderColor: Color? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val failed = remember(file.url) { mutableStateOf(false) }
    val opening = remember(file.url) { mutableStateOf(false) }
    val displayName = file.filename?.takeIf { it.isNotBlank() } ?: file.url.substringAfterLast('/')
    val ext = displayName.substringAfterLast('.', "").uppercase(Locale.ROOT).take(5).ifEmpty { "FILE" }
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
            .clip(shape)
            .background(LocalNothingSurfaceColors.current.cardFill)
            .border(1.dp, if (failed.value) scheme.error.copy(.4f) else borderColor ?: LocalNothingSurfaceColors.current.border, shape)
            .clickable(enabled = !opening.value) {
                opening.value = true
                scope.launch {
                    try {
                        failed.value = !openDeckFileAttachment(context, file, resolveLocalFile)
                    } finally {
                        opening.value = false
                    }
                }
            }
            .heightIn(min = 48.dp)
            .padding(ChatStyle.padding),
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
                style = ChatStyle.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                if (failed.value) stringResource(R.string.deck_file_unavailable) else file.mediaType.ifBlank { displayName.substringAfterLast('.', "") },
                style = ChatStyle.caption.copy(color = if (failed.value) scheme.error else scheme.onSurfaceVariant),
                maxLines = if (failed.value) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicText(
            stringResource(if (failed.value) R.string.home_retry else R.string.deck_file_open),
            style = ChatStyle.caption.copy(color = scheme.primary, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            softWrap = false,
        )
    }
}

private suspend fun openDeckFileAttachment(
    context: Context,
    file: FilePart,
    resolveLocalFile: (String) -> File?,
): Boolean {
    val (target, mime) =
        withContext(Dispatchers.IO) {
            val local = resolveLocalFile(file.url)?.takeIf { it.isFile && it.canRead() } ?: return@withContext null
            val mime =
                if (isDeckHtmlFile(file.filename, file.mediaType) || isDeckHtmlFile(local.name)) DECK_HTML_MIME else file.mediaType.ifBlank { "*/*" }
            runCatching {
                val uri =
                    runCatching { FileProvider.getUriForFile(context, context.packageName + ".files", local) }.getOrElse {
                        val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
                        val copied = File(shareDir, local.name)
                        local.copyTo(copied, overwrite = true)
                        FileProvider.getUriForFile(context, context.packageName + ".files", copied)
                    }
                uri to mime
            }.getOrNull()
        } ?: return false
    return openDeckFileInAndroid(context, target, mime)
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
