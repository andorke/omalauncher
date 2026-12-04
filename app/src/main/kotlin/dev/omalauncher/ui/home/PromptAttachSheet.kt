package dev.omalauncher.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.voice.AttachmentErrorKind
import dev.omalauncher.voice.DeckAttachment
import dev.omalauncher.voice.DeckAttachmentStore
import dev.omalauncher.voice.formatAttachmentSize
import dev.omalauncher.voice.listRecentGuestFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
internal fun ComposerAttachmentTray(
    items: List<DeckAttachment>,
    loadingCount: Int,
    error: AttachmentErrorKind?,
    onDismissError: () -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val itemPlacement = remember { spring<IntOffset>(dampingRatio = 0.84f, stiffness = 520f) }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AnimatedVisibility(
            visible = error != null,
            enter = fadeIn(tween(150)) + slideInVertically(tween(170)) { it / 2 },
            exit = fadeOut(tween(120)),
        ) {
            val errRes =
                when (error) {
                    AttachmentErrorKind.TooLarge -> R.string.deck_attach_too_large
                    AttachmentErrorKind.ClipboardEmpty -> R.string.deck_attach_clipboard_empty
                    else -> R.string.deck_attach_failed
                }
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(scheme.errorContainer)
                    .clickable(onClick = onDismissError)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BasicText(
                    stringResource(errRes),
                    style = Mono.copy(color = scheme.onErrorContainer, fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                )
            }
        }

        AnimatedVisibility(
            visible = items.isNotEmpty() || loadingCount > 0,
            enter = fadeIn(tween(150)) + slideInVertically(spring(dampingRatio = 0.82f, stiffness = 480f)) { it / 2 },
            exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { it / 2 },
        ) {
            LazyRow(
                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(items, key = { it.id }) { att ->
                    AttachmentTrayChip(
                        attachment = att,
                        onRemove = { onRemove(att.id) },
                        modifier =
                            Modifier.animateItem(
                                fadeInSpec = tween(150),
                                placementSpec = itemPlacement,
                                fadeOutSpec = tween(110),
                            ),
                    )
                }
                if (loadingCount > 0) {
                    item(key = "att-loading") {
                        Box(
                            Modifier
                                .height(58.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.20f))
                                .border(1.dp, scheme.primary.copy(alpha = 0.36f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(
                                stringResource(R.string.deck_attach_loading),
                                style = Mono.copy(color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentTrayChip(
    attachment: DeckAttachment,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)

    when (attachment) {
        is DeckAttachment.Image -> {
            val bmp by produceState<ImageBitmap?>(null, attachment.hostFile.absolutePath) {
                value = DeckImageCache.load(context, attachment.hostFile.absolutePath) { attachment.hostFile }
            }
            Box(
                modifier
                    .size(58.dp)
                    .clip(shape)
                    .background(scheme.surfaceContainerHigh)
                    .border(1.dp, scheme.primary.copy(alpha = 0.42f), shape),
            ) {
                bmp?.let { img ->
                    Image(
                        bitmap = img,
                        contentDescription = attachment.displayName,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                RemoveBadgeButton(
                    onClick = onRemove,
                    modifier = Modifier.align(Alignment.TopEnd).padding(3.dp),
                )
            }
        }
        is DeckAttachment.FileItem -> {
            val ext = attachment.displayName.substringAfterLast('.', "").uppercase(Locale.ROOT).take(4).ifEmpty { "FILE" }
            val extCol = attachmentExtColor(ext)
            Box(
                modifier
                    .height(58.dp)
                    .width(156.dp)
                    .clip(shape)
                    .background(lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.14f))
                    .border(1.dp, lerp(scheme.outlineVariant, scheme.primary, 0.34f), shape),
            ) {
                Row(
                    Modifier.fillMaxSize().padding(start = 8.dp, end = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(extCol.copy(alpha = 0.18f))
                            .border(1.dp, extCol.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(
                            ext,
                            style = MonoCode.copy(color = extCol, fontSize = 9.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BasicText(
                            attachment.displayName,
                            style = Mono.copy(color = scheme.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        BasicText(
                            formatAttachmentSize(attachment.sizeBytes),
                            style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 9.5.sp),
                            maxLines = 1,
                        )
                    }
                }
                RemoveBadgeButton(
                    onClick = onRemove,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                )
            }
        }
        is DeckAttachment.PastedText -> {
            Box(
                modifier
                    .height(58.dp)
                    .width(156.dp)
                    .clip(shape)
                    .background(lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.14f))
                    .border(1.dp, lerp(scheme.outlineVariant, scheme.primary, 0.34f), shape),
            ) {
                Column(
                    Modifier.fillMaxSize().padding(start = 10.dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    BasicText(
                        attachment.displayName,
                        style = Mono.copy(color = scheme.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    BasicText(
                        formatAttachmentSize(attachment.sizeBytes),
                        style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 9.5.sp),
                        maxLines = 1,
                    )
                }
                RemoveBadgeButton(
                    onClick = onRemove,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                )
            }
        }
    }
}

@Composable
private fun RemoveBadgeButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(Color(0xCC0D0F14))
            .border(0.8.dp, Color.White.copy(alpha = 0.28f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(8.dp)) {
            val w = size.width
            val h = size.height
            val s = 1.5.dp.toPx()
            drawLine(Color.White, Offset(w * 0.2f, h * 0.2f), Offset(w * 0.8f, h * 0.8f), s, StrokeCap.Round)
            drawLine(Color.White, Offset(w * 0.8f, h * 0.2f), Offset(w * 0.2f, h * 0.8f), s, StrokeCap.Round)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PromptAttachSheet(
    store: DeckAttachmentStore,
    prootHome: File,
    initialCaption: String,
    onCaptionChange: (String) -> Unit,
    onPickGallery: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickFiles: () -> Unit,
    onCaptureScreen: () -> Unit,
    onPasteClipboard: () -> Unit,
    onSendNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    var activeTab by remember { mutableIntStateOf(0) }
    var caption by remember(initialCaption) { mutableStateOf(initialCaption) }
    val recentFiles by produceState<List<File>>(emptyList(), prootHome) {
        value = withContext(Dispatchers.IO) { listRecentGuestFiles(prootHome, limit = 24) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        containerColor = lerp(scheme.surfaceContainerLow, scheme.primaryContainer, 0.08f),
        contentColor = scheme.onSurface,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(scheme.outlineVariant),
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    stringResource(R.string.deck_attach_title),
                    style = Mono.copy(color = scheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                )
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerHigh)
                        .border(1.dp, scheme.outlineVariant, CircleShape)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    SheetTabPill(
                        label = stringResource(R.string.deck_attach_tab_quick),
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                    )
                    SheetTabPill(
                        label = stringResource(R.string.deck_attach_tab_linux),
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                    )
                }
            }

            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    fadeIn(tween(170, easing = FastOutSlowInEasing)) togetherWith fadeOut(tween(120))
                },
                label = "attachSheetTab",
            ) { tab ->
                if (tab == 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TelegramActionCircle(
                                index = 0,
                                label = stringResource(R.string.deck_attach_gallery),
                                color = Color(0xFF3B82F6),
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onPickGallery()
                                },
                                icon = { GalleryIconGlyph(Color.White) },
                                modifier = Modifier.weight(1f),
                            )
                            TelegramActionCircle(
                                index = 1,
                                label = stringResource(R.string.deck_attach_camera),
                                color = Color(0xFFEC4899),
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onTakePhoto()
                                },
                                icon = { CameraIconGlyph(Color.White) },
                                modifier = Modifier.weight(1f),
                            )
                            TelegramActionCircle(
                                index = 2,
                                label = stringResource(R.string.deck_attach_files),
                                color = Color(0xFF8B5CF6),
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onPickFiles()
                                },
                                icon = { FileIconGlyph(Color.White) },
                                modifier = Modifier.weight(1f),
                            )
                            TelegramActionCircle(
                                index = 3,
                                label = stringResource(R.string.deck_attach_screen),
                                color = Color(0xFF10B981),
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onCaptureScreen()
                                },
                                icon = { ScreenIconGlyph(Color.White) },
                                modifier = Modifier.weight(1f),
                            )
                            TelegramActionCircle(
                                index = 4,
                                label = stringResource(R.string.deck_attach_clipboard),
                                color = Color(0xFFF59E0B),
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onPasteClipboard()
                                },
                                icon = { ClipboardIconGlyph(Color.White) },
                                modifier = Modifier.weight(1f),
                            )
                        }

                        if (recentFiles.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BasicText(
                                        stringResource(R.string.deck_attach_tab_linux),
                                        style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                    )
                                    if (recentFiles.size > 4) {
                                        BasicText(
                                            "+${recentFiles.size - 4}",
                                            Modifier.clickable { activeTab = 1 }.padding(horizontal = 6.dp, vertical = 2.dp),
                                            style = MonoCode.copy(color = scheme.primary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                                        )
                                    }
                                }
                                for (file in recentFiles.take(4)) {
                                    val selIdx = store.selectedIndexForFile(file)
                                    GuestFilePickerRow(
                                        file = file,
                                        selectedNumber = if (selIdx >= 0) selIdx + 1 else null,
                                        onToggle = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            store.toggleGuestFile(file)
                                        },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    if (recentFiles.isEmpty()) {
                        Box(
                            Modifier.fillMaxWidth().height(160.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(
                                stringResource(R.string.deck_attach_empty_linux),
                                style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 12.5.sp),
                            )
                        }
                    } else {
                        LazyColumn(
                            Modifier.fillMaxWidth().heightIn(max = 310.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(vertical = 2.dp),
                        ) {
                            items(recentFiles, key = { it.absolutePath }) { file ->
                                val selIdx = store.selectedIndexForFile(file)
                                GuestFilePickerRow(
                                    file = file,
                                    selectedNumber = if (selIdx >= 0) selIdx + 1 else null,
                                    onToggle = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        store.toggleGuestFile(file)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = store.items.isNotEmpty(),
                enter = fadeIn(tween(170)) + slideInVertically(spring(dampingRatio = 0.78f, stiffness = 460f)) { it / 2 },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { it / 2 },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ComposerAttachmentTray(
                        items = store.items.toList(),
                        loadingCount = store.loadingCount,
                        error = null,
                        onDismissError = {},
                        onRemove = { store.remove(it) },
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(scheme.surfaceContainerHigh)
                                .border(1.dp, lerp(scheme.outlineVariant, scheme.primary, 0.34f), RoundedCornerShape(22.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            BasicTextField(
                                value = caption,
                                onValueChange = {
                                    caption = it
                                    onCaptionChange(it)
                                },
                                maxLines = 3,
                                textStyle = Mono.copy(color = scheme.onSurface, fontSize = 14.sp),
                                cursorBrush = SolidColor(scheme.primary),
                                modifier = Modifier.fillMaxWidth(),
                                decorationBox = { inner ->
                                    if (caption.isEmpty()) {
                                        BasicText(
                                            stringResource(R.string.deck_attach_caption_hint),
                                            style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 14.sp),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    inner()
                                },
                            )
                        }
                        Box(
                            Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(scheme.primary)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSendNow()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            SheetSendArrowGlyph(scheme.onPrimary)
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 2.dp, y = (-2).dp)
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(scheme.surface)
                                    .border(1.2.dp, scheme.primary, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                BasicText(
                                    store.items.size.toString(),
                                    style = MonoCode.copy(color = scheme.primary, fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (selected) scheme.primary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        BasicText(
            label,
            style =
                Mono.copy(
                    color = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                ),
            maxLines = 1,
        )
    }
}

@Composable
private fun TelegramActionCircle(
    index: Int,
    label: String,
    color: Color,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(index * 28L)
        reveal.animateTo(1f, spring(dampingRatio = 0.64f, stiffness = 440f))
    }
    Column(
        modifier
            .graphicsLayer {
                val p = reveal.value
                alpha = p.coerceIn(0f, 1f)
                val s = 0.72f + 0.28f * p
                scaleX = s
                scaleY = s
                translationY = (1f - p) * 14.dp.toPx()
            }
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(color),
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        BasicText(
            label,
            style = Mono.copy(color = scheme.onSurface, fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GuestFilePickerRow(
    file: File,
    selectedNumber: Int?,
    onToggle: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val ext = file.extension.uppercase(Locale.ROOT).take(4).ifEmpty { "FILE" }
    val extCol = attachmentExtColor(ext)
    val selected = selectedNumber != null
    val checkScale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.88f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 500f),
        label = "fileCheckScale",
    )

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) scheme.primaryContainer.copy(alpha = 0.26f) else scheme.surfaceContainerHigh.copy(alpha = 0.68f))
            .border(1.dp, if (selected) scheme.primary.copy(alpha = 0.55f) else scheme.outlineVariant.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(extCol.copy(alpha = 0.18f))
                .border(1.dp, extCol.copy(alpha = 0.42f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                ext,
                style = MonoCode.copy(color = extCol, fontSize = 9.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                file.name,
                style = Mono.copy(color = scheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                "${file.parentFile?.name.orEmpty()} · ${formatAttachmentSize(file.length())}",
                style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .size(24.dp)
                .graphicsLayer {
                    scaleX = checkScale
                    scaleY = checkScale
                }
                .clip(CircleShape)
                .background(if (selected) scheme.primary else Color.Transparent)
                .border(1.5.dp, if (selected) scheme.primary else scheme.outlineVariant, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selectedNumber != null) {
                BasicText(
                    selectedNumber.toString(),
                    style = MonoCode.copy(color = scheme.onPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun AttachClipGlyph(
    color: Color,
    rotated: Boolean,
    count: Int,
) {
    val scheme = MaterialTheme.colorScheme
    val angle by animateFloatAsState(
        targetValue = if (rotated) -35f else 0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 460f),
        label = "clipRotate",
    )
    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier
                .size(18.dp)
                .graphicsLayer { rotationZ = angle },
        ) {
            val u = size.width / 18f
            val stroke = Stroke(width = 1.65f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val p =
                Path().apply {
                    moveTo(13.5f * u, 6.5f * u)
                    lineTo(7.2f * u, 12.8f * u)
                    cubicTo(5.6f * u, 14.4f * u, 3.0f * u, 14.4f * u, 1.8f * u, 12.8f * u)
                    cubicTo(0.8f * u, 11.4f * u, 1.0f * u, 9.2f * u, 2.4f * u, 7.8f * u)
                    lineTo(9.8f * u, 2.2f * u)
                    cubicTo(11.8f * u, 0.8f * u, 14.8f * u, 1.4f * u, 15.8f * u, 3.6f * u)
                    cubicTo(16.8f * u, 5.6f * u, 16.0f * u, 8.2f * u, 14.2f * u, 9.8f * u)
                    lineTo(8.2f * u, 15.2f * u)
                }
            drawPath(p, color, style = stroke)
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = count > 0,
            enter = scaleIn(spring(dampingRatio = 0.6f, stiffness = 540f)) + fadeIn(tween(120)),
            exit = scaleOut(tween(100)) + fadeOut(tween(100)),
            modifier = Modifier.align(Alignment.TopEnd),
        ) {
            Box(
                Modifier
                    .size(15.dp)
                    .clip(CircleShape)
                    .background(scheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    count.coerceAtMost(9).toString(),
                    style = MonoCode.copy(color = scheme.onPrimary, fontSize = 8.5.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun attachmentExtColor(ext: String): Color {
    val scheme = MaterialTheme.colorScheme
    return when (ext) {
        "PDF" -> scheme.error
        "ZIP", "TAR", "GZ" -> scheme.tertiary
        "PNG", "JPG", "JPEG", "WEBP" -> Color(0xFF3B82F6)
        "KT", "JAVA", "PY", "JS", "TS", "JSON", "HTML", "XML", "SH", "MD" -> scheme.primary
        else -> scheme.secondary
    }
}

@Composable
private fun GalleryIconGlyph(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 22f
        val st = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(color, Offset(2.5f * u, 3.5f * u), Size(17f * u, 15f * u), CornerRadius(3.5f * u), style = st)
        drawCircle(color, 1.6f * u, Offset(7.5f * u, 8.2f * u))
        val m =
            Path().apply {
                moveTo(3.5f * u, 15.8f * u)
                lineTo(8.2f * u, 11.4f * u)
                lineTo(11.6f * u, 14.4f * u)
                lineTo(15.2f * u, 10.6f * u)
                lineTo(18.5f * u, 15.8f * u)
            }
        drawPath(m, color, style = st)
    }
}

@Composable
private fun CameraIconGlyph(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 22f
        val st = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(color, Offset(2.5f * u, 6f * u), Size(17f * u, 12.5f * u), CornerRadius(3.2f * u), style = st)
        drawRoundRect(color, Offset(7.2f * u, 3.5f * u), Size(7.6f * u, 2.8f * u), CornerRadius(1.2f * u), style = st)
        drawCircle(color, 3.4f * u, Offset(11f * u, 12.2f * u), style = st)
    }
}

@Composable
private fun FileIconGlyph(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 22f
        val st = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p =
            Path().apply {
                moveTo(5.5f * u, 2.5f * u)
                lineTo(13f * u, 2.5f * u)
                lineTo(17f * u, 6.5f * u)
                lineTo(17f * u, 19.5f * u)
                lineTo(5.5f * u, 19.5f * u)
                close()
            }
        drawPath(p, color, style = st)
        drawLine(color, Offset(8.2f * u, 11f * u), Offset(14.2f * u, 11f * u), 1.6f * u, StrokeCap.Round)
        drawLine(color, Offset(8.2f * u, 14.8f * u), Offset(12.6f * u, 14.8f * u), 1.6f * u, StrokeCap.Round)
    }
}

@Composable
private fun ScreenIconGlyph(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 22f
        val st = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(color, Offset(5.5f * u, 2.2f * u), Size(11f * u, 17.6f * u), CornerRadius(2.6f * u), style = st)
        drawLine(color, Offset(9.2f * u, 17f * u), Offset(12.8f * u, 17f * u), 1.6f * u, StrokeCap.Round)
    }
}

@Composable
private fun ClipboardIconGlyph(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 22f
        val st = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(color, Offset(4.5f * u, 4.5f * u), Size(13f * u, 15f * u), CornerRadius(2.8f * u), style = st)
        drawRoundRect(color, Offset(8f * u, 2.5f * u), Size(6f * u, 3.2f * u), CornerRadius(1.2f * u), style = st)
        drawLine(color, Offset(7.8f * u, 10.5f * u), Offset(14.2f * u, 10.5f * u), 1.6f * u, StrokeCap.Round)
        drawLine(color, Offset(7.8f * u, 14.2f * u), Offset(12.4f * u, 14.2f * u), 1.6f * u, StrokeCap.Round)
    }
}

@Composable
private fun SheetSendArrowGlyph(color: Color) {
    Canvas(Modifier.size(20.dp)) {
        val u = size.width / 20f
        val st = 2.1f * u
        drawLine(color, Offset(10f * u, 15.5f * u), Offset(10f * u, 4.5f * u), st, StrokeCap.Round)
        drawLine(color, Offset(5.2f * u, 9.2f * u), Offset(10f * u, 4.5f * u), st, StrokeCap.Round)
        drawLine(color, Offset(14.8f * u, 9.2f * u), Offset(10f * u, 4.5f * u), st, StrokeCap.Round)
    }
}
