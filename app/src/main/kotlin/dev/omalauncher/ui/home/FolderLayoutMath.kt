package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.TextSize
import kotlin.math.abs
import kotlin.math.roundToInt

internal val TILE_CONTENT_PAD = 4.dp
internal val TILE_LABEL_MIN_INNER_HEIGHT = 64.dp
internal val TILE_ICON_LABEL_SPACING = 4.dp
internal const val TILE_MONO_GLYPH_FRACTION = 0.72f

internal val DOCK_FOLDER_BADGE_SIZE = 48.dp
internal val DOCK_FOLDER_TOUCH_SIZE = 54.dp

internal const val FOLDER_PREVIEW_SINGLE_FRACTION = 0.62f
internal const val FOLDER_PREVIEW_PAIR_FRACTION = 0.40f
internal const val FOLDER_PREVIEW_PAIR_GAP_FRACTION = 0.04f
internal const val FOLDER_PREVIEW_TRI_FRACTION = 0.36f
internal const val FOLDER_PREVIEW_TRI_GAP_FRACTION = 0.03f
internal const val FOLDER_PREVIEW_MEDALLION_GRID_INNER = 0.75f
internal const val FOLDER_PREVIEW_GRID_GAP_FRACTION = 0.05f

internal val FOLDER_PANEL_PAD = 16.dp
internal val FOLDER_PANEL_BOTTOM_PAD = 10.dp
internal val FOLDER_PANEL_MARGIN = 14.dp
internal val FOLDER_FOOTER_HEIGHT = 44.dp
internal val FOLDER_INDICATOR_HEIGHT = 16.dp

internal data class FolderPageSpec(
    val cols: Int,
    val rows: Int,
    val maxCols: Int,
    val maxRows: Int,
    val pageCount: Int,
) {
    val perPage: Int get() = cols * rows
}

internal data class FolderPreviewTransform(
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
)

internal data class FolderPredictiveBackTransform(
    val scale: Float,
    val translationX: Float,
    val scrimFactor: Float,
)

internal fun tileLabelHeightPx(density: Density): Float =
    with(density) { (TextSize.Small.toPx() * 1.32f).coerceAtLeast(16.dp.toPx()) }

internal fun tileLabelReservePx(density: Density): Float =
    tileLabelHeightPx(density) + with(density) { TILE_ICON_LABEL_SPACING.toPx() }

internal fun tileShowsLabelPx(
    cellHeightPx: Float,
    density: Density,
): Boolean {
    val padPx = with(density) { TILE_CONTENT_PAD.toPx() }
    val innerH = (cellHeightPx - 2f * padPx).coerceAtLeast(0f)
    return innerH > with(density) { TILE_LABEL_MIN_INNER_HEIGHT.toPx() }
}

internal fun shortcutIconRectInCell(
    cell: IntRect,
    density: Density,
    bareIcons: Boolean,
    monochromeBadge: Boolean = false,
): Rect {
    val padPx = with(density) { TILE_CONTENT_PAD.toPx() }
    val innerW = (cell.width - 2f * padPx).coerceAtLeast(1f)
    val innerH = (cell.height - 2f * padPx).coerceAtLeast(1f)
    val showLabel = innerH > with(density) { TILE_LABEL_MIN_INNER_HEIGHT.toPx() }
    val reservePx = if (showLabel) tileLabelReservePx(density) else 0f
    val minIconPx = with(density) { 16.dp.toPx() }
    val iconBox = (minOf(innerW, innerH - reservePx) * if (bareIcons) 0.95f else 0.85f).coerceAtLeast(minIconPx)
    val spacingPx = if (showLabel) with(density) { TILE_ICON_LABEL_SPACING.toPx() } else 0f
    val labelH = if (showLabel) tileLabelHeightPx(density) else 0f
    val contentH = iconBox + spacingPx + labelH
    val contentTop = cell.top + padPx + (innerH - contentH) * 0.5f
    val cx = cell.left + cell.width * 0.5f
    val cy = contentTop + iconBox * 0.5f
    val visualSize = if (monochromeBadge) iconBox * TILE_MONO_GLYPH_FRACTION else iconBox
    return Rect(
        left = cx - visualSize * 0.5f,
        top = cy - visualSize * 0.5f,
        right = cx + visualSize * 0.5f,
        bottom = cy + visualSize * 0.5f,
    )
}

internal fun folderTileBadgeRectInCell(
    cell: IntRect,
    density: Density,
): Rect = shortcutIconRectInCell(cell = cell, density = density, bareIcons = true, monochromeBadge = false)

internal fun folderPreviewSlotRect(
    anchor: Rect,
    index: Int,
    previewCount: Int,
    medallion: Boolean = true,
): Rect {
    val badge = minOf(anchor.width, anchor.height).coerceAtLeast(1f)
    val cx = anchor.center.x
    val cy = anchor.center.y
    val clampedCount = previewCount.coerceIn(1, 4)
    if (!medallion) {
        val gap = badge * FOLDER_PREVIEW_GRID_GAP_FRACTION
        val s = (badge - gap) / 2f
        val left0 = cx - badge * 0.5f
        val top0 = cy - badge * 0.5f
        val col = index.coerceIn(0, 3) % 2
        val row = (index.coerceIn(0, 3) / 2).coerceIn(0, 1)
        val x = left0 + col * (s + gap)
        val y = top0 + row * (s + gap)
        return Rect(x, y, x + s, y + s)
    }
    return when (clampedCount) {
        1 -> {
            val s = badge * FOLDER_PREVIEW_SINGLE_FRACTION
            Rect(cx - s * 0.5f, cy - s * 0.5f, cx + s * 0.5f, cy + s * 0.5f)
        }
        2 -> {
            val s = badge * FOLDER_PREVIEW_PAIR_FRACTION
            val gap = badge * FOLDER_PREVIEW_PAIR_GAP_FRACTION
            val totalW = s * 2f + gap
            val x = cx - totalW * 0.5f + index.coerceIn(0, 1) * (s + gap)
            Rect(x, cy - s * 0.5f, x + s, cy + s * 0.5f)
        }
        3 -> {
            val s = badge * FOLDER_PREVIEW_TRI_FRACTION
            val gap = badge * FOLDER_PREVIEW_TRI_GAP_FRACTION
            val totalH = s * 2f + gap
            val topY = cy - totalH * 0.5f
            if (index == 0) {
                Rect(cx - s * 0.5f, topY, cx + s * 0.5f, topY + s)
            } else {
                val totalW = s * 2f + gap
                val col = (index - 1).coerceIn(0, 1)
                val x = cx - totalW * 0.5f + col * (s + gap)
                val y = topY + s + gap
                Rect(x, y, x + s, y + s)
            }
        }
        else -> {
            val inner = badge * FOLDER_PREVIEW_MEDALLION_GRID_INNER
            val gap = inner * FOLDER_PREVIEW_GRID_GAP_FRACTION
            val s = (inner - gap) / 2f
            val left0 = cx - inner * 0.5f
            val top0 = cy - inner * 0.5f
            val col = index.coerceIn(0, 3) % 2
            val row = (index.coerceIn(0, 3) / 2).coerceIn(0, 1)
            val x = left0 + col * (s + gap)
            val y = top0 + row * (s + gap)
            Rect(x, y, x + s, y + s)
        }
    }
}

internal fun folderPreviewItemTransform(
    previewSlot: Rect,
    openIconRect: Rect,
    tileCell: IntRect,
    progress: Float,
): FolderPreviewTransform {
    val t = progress.coerceAtLeast(0f)
    val openSize = openIconRect.width.coerceAtLeast(1f)
    val startScale = (previewSlot.width / openSize).coerceIn(0.15f, 1.35f)
    val scale = (startScale + (1f - startScale) * t).coerceAtLeast(0.12f)
    val tileCenterX = tileCell.left + tileCell.width * 0.5f
    val tileCenterY = tileCell.top + tileCell.height * 0.5f
    val iconDeltaX = openIconRect.center.x - tileCenterX
    val iconDeltaY = openIconRect.center.y - tileCenterY
    val desiredCenterX = previewSlot.center.x + (openIconRect.center.x - previewSlot.center.x) * t
    val desiredCenterY = previewSlot.center.y + (openIconRect.center.y - previewSlot.center.y) * t
    return FolderPreviewTransform(
        scale = scale,
        translationX = desiredCenterX - (tileCenterX + iconDeltaX * scale),
        translationY = desiredCenterY - (tileCenterY + iconDeltaY * scale),
    )
}

internal fun unscaleRectAroundCenter(
    rect: Rect,
    pivot: Offset,
    scale: Float,
): Rect {
    if (scale <= 0.01f || abs(scale - 1f) < 0.0005f) return rect
    val inv = 1f / scale
    return Rect(
        left = pivot.x + (rect.left - pivot.x) * inv,
        top = pivot.y + (rect.top - pivot.y) * inv,
        right = pivot.x + (rect.right - pivot.x) * inv,
        bottom = pivot.y + (rect.bottom - pivot.y) * inv,
    )
}

internal fun scaleRectAroundCenter(
    rect: Rect,
    scale: Float,
): Rect {
    if (scale <= 0.01f || abs(scale - 1f) < 0.0005f) return rect
    val cx = rect.center.x
    val cy = rect.center.y
    val hw = rect.width * 0.5f * scale
    val hh = rect.height * 0.5f * scale
    return Rect(cx - hw, cy - hh, cx + hw, cy + hh)
}

internal fun folderPageSpec(
    count: Int,
    availW: Float,
    availH: Float,
    cellW: Float,
    cellH: Float,
    compactGrid: Boolean = false,
): FolderPageSpec {
    val fitsFourCols = !compactGrid && cellW > 0f && availW >= cellW * 4f * 0.88f
    val fitsFourRows = !compactGrid && cellH > 0f && availH >= cellH * 4f * 0.88f
    val maxCols = if (fitsFourCols) 4 else 3
    val maxRows = if (fitsFourRows) 4 else 3
    val maxPerPage = maxCols * maxRows
    val safeCount = count.coerceAtLeast(1)
    val pageCount = ((safeCount + maxPerPage - 1) / maxPerPage).coerceAtLeast(1)
    if (pageCount > 1) {
        return FolderPageSpec(
            cols = maxCols,
            rows = maxRows,
            maxCols = maxCols,
            maxRows = maxRows,
            pageCount = pageCount,
        )
    }
    val cols =
        when {
            safeCount <= 2 -> 2
            safeCount == 3 -> 3.coerceAtMost(maxCols)
            safeCount == 4 -> 2
            safeCount <= 9 -> 3.coerceAtMost(maxCols)
            else -> 4.coerceAtMost(maxCols)
        }
    val rows = ((safeCount + cols - 1) / cols).coerceIn(1, maxRows)
    return FolderPageSpec(
        cols = cols,
        rows = rows,
        maxCols = maxCols,
        maxRows = maxRows,
        pageCount = 1,
    )
}

internal class FolderGeometry(
    width: Int,
    height: Int,
    cellW: Float,
    cellH: Float,
    gap: Int,
    count: Int,
    density: Density,
    anchor: Offset? = null,
    safeLeft: Int = 0,
    safeTop: Int = 0,
    safeRight: Int = 0,
    safeBottom: Int = 0,
    compactGrid: Boolean = false,
) {
    private val pad = with(density) { FOLDER_PANEL_PAD.roundToPx() }
    private val padBottom = with(density) { FOLDER_PANEL_BOTTOM_PAD.roundToPx() }
    private val margin = with(density) { FOLDER_PANEL_MARGIN.roundToPx() }
    private val footerH = with(density) { FOLDER_FOOTER_HEIGHT.roundToPx() }
    private val indicatorRawH = with(density) { FOLDER_INDICATOR_HEIGHT.roundToPx() }
    private val availW = (width - safeLeft - safeRight - 2 * margin - 2 * pad).coerceAtLeast(1)
    private val availHNoDots = (height - safeTop - safeBottom - 2 * margin - pad - padBottom - footerH).coerceAtLeast(1)
    val pageSpec: FolderPageSpec =
        folderPageSpec(
            count = count,
            availW = availW.toFloat(),
            availH = (availHNoDots - indicatorRawH).coerceAtLeast(1).toFloat(),
            cellW = cellW,
            cellH = cellH,
            compactGrid = compactGrid,
        )
    val cols: Int get() = pageSpec.cols
    val rows: Int get() = pageSpec.rows
    val pageCount: Int get() = pageSpec.pageCount
    val perPage: Int get() = pageSpec.perPage
    private val indicatorH = if (pageCount > 1) indicatorRawH else 0
    private val availH = (height - safeTop - safeBottom - 2 * margin - pad - padBottom - footerH - indicatorH).coerceAtLeast(1)
    private val scale =
        minOf(
            1f,
            availW / (cols * cellW).coerceAtLeast(1f),
            availH / (rows * cellH).coerceAtLeast(1f),
        )
    private val w = cellW * scale
    private val h = cellH * scale
    private val gap = gap

    val panel: IntRect =
        run {
            val pw = (cols * w).roundToInt() + 2 * pad
            val ph = (rows * h).roundToInt() + pad + indicatorH + footerH + padBottom
            val minLeft = safeLeft + margin
            val maxLeft = (width - safeRight - margin - pw).coerceAtLeast(minLeft)
            val minTop = safeTop + margin
            val maxTop = (height - safeBottom - margin - ph).coerceAtLeast(minTop)
            val left =
                if (anchor != null) {
                    (anchor.x - pw * 0.5f).roundToInt().coerceIn(minLeft, maxLeft)
                } else {
                    (safeLeft + (width - safeLeft - safeRight - pw) / 2).coerceIn(minLeft, maxLeft)
                }
            val top =
                if (anchor != null) {
                    val preferAbove = anchor.y > height * 0.48f
                    val rawTop =
                        if (preferAbove) {
                            (anchor.y - ph + cellH * 0.42f).roundToInt()
                        } else {
                            (anchor.y - cellH * 0.42f).roundToInt()
                        }
                    rawTop.coerceIn(minTop, maxTop)
                } else {
                    (safeTop + (height - safeTop - safeBottom - ph) / 2).coerceIn(minTop, maxTop)
                }
            IntRect(left, top, left + pw, top + ph)
        }

    val gridBounds: IntRect
        get() = IntRect(panel.left + pad, panel.top + pad, panel.right - pad, panel.top + pad + (rows * h).roundToInt())

    val indicator: IntRect
        get() {
            val top = gridBounds.bottom
            return IntRect(panel.left + pad, top, panel.right - pad, top + indicatorH)
        }

    val footer: IntRect
        get() {
            val top = indicator.bottom
            return IntRect(panel.left, top, panel.right, panel.bottom)
        }

    fun pageOf(index: Int): Int = (index.coerceAtLeast(0) / perPage).coerceIn(0, (pageCount - 1).coerceAtLeast(0))

    fun slotInPage(index: Int): Int = index.coerceAtLeast(0) % perPage

    fun appInPage(slotInPage: Int): IntRect {
        val slot = slotInPage.coerceIn(0, perPage - 1)
        val left = panel.left + pad + (slot % cols) * w
        val top = panel.top + pad + (slot / cols) * h
        return IntRect(
            left = (left + gap * 0.5f).roundToInt(),
            top = (top + gap * 0.5f).roundToInt(),
            right = (left + w - gap * 0.5f).roundToInt(),
            bottom = (top + h - gap * 0.5f).roundToInt(),
        )
    }

    fun appLocalInPage(slotInPage: Int): IntRect {
        val abs = appInPage(slotInPage)
        val gb = gridBounds
        return IntRect(abs.left - gb.left, abs.top - gb.top, abs.right - gb.left, abs.bottom - gb.top)
    }

    fun app(i: Int): IntRect = appInPage(slotInPage(i))
}

internal fun computeFolderImeLift(
    panelTop: Int,
    panelBottom: Int,
    screenHeight: Int,
    imeBottomPx: Int,
    safeTop: Int,
    clearancePx: Int,
    topMarginPx: Int,
): Float {
    if (imeBottomPx <= 0) return 0f
    val desiredClearY = screenHeight - imeBottomPx - clearancePx
    val rawLift = (desiredClearY - panelBottom).coerceAtMost(0)
    val maxUpwardLift = (safeTop + topMarginPx - panelTop).coerceAtMost(0)
    return rawLift.coerceAtLeast(maxUpwardLift).toFloat()
}

internal fun computeFolderPredictiveBackTransform(
    progress: Float,
    edgeLeft: Boolean,
    maxShiftPx: Float,
): FolderPredictiveBackTransform {
    val p = progress.coerceIn(0f, 1f)
    val eased = 1f - (1f - p) * (1f - p)
    return FolderPredictiveBackTransform(
        scale = 1f - 0.10f * eased,
        translationX = (if (edgeLeft) 1f else -1f) * maxShiftPx * eased,
        scrimFactor = 1f - 0.28f * eased,
    )
}

internal fun folderGridLabelAlpha(progress: Float): Float =
    1f - (progress.coerceIn(0f, 1f) / 0.22f).coerceIn(0f, 1f)

internal fun folderSecondaryItemAlpha(
    progress: Float,
    closing: Boolean,
): Float {
    val p = progress.coerceIn(0f, 1f)
    return if (closing) {
        ((p - 0.62f) / 0.38f).coerceIn(0f, 1f)
    } else {
        ((p - 0.18f) / 0.50f).coerceIn(0f, 1f)
    }
}

internal fun folderLabelAlpha(
    progress: Float,
    closing: Boolean,
): Float {
    val p = progress.coerceIn(0f, 1f)
    return if (closing) {
        ((p - 0.68f) / 0.32f).coerceIn(0f, 1f)
    } else {
        ((p - 0.48f) / 0.44f).coerceIn(0f, 1f)
    }
}

internal fun folderFooterAlpha(
    progress: Float,
    closing: Boolean,
): Float {
    val p = progress.coerceIn(0f, 1f)
    return if (closing) {
        ((p - 0.65f) / 0.35f).coerceIn(0f, 1f)
    } else {
        ((p - 0.35f) / 0.50f).coerceIn(0f, 1f)
    }
}

internal fun folderIconBadgeAlpha(
    progress: Float,
    closing: Boolean,
): Float {
    val p = progress.coerceIn(0f, 1f)
    return if (closing) {
        ((p - 0.45f) / 0.45f).coerceIn(0f, 1f)
    } else {
        ((p - 0.12f) / 0.43f).coerceIn(0f, 1f)
    }
}

internal fun folderNonZeroPageAlpha(
    progress: Float,
    closing: Boolean,
): Float {
    if (!closing) return 1f
    val p = progress.coerceIn(0f, 1f)
    return ((p - 0.52f) / 0.48f).coerceIn(0f, 1f)
}
