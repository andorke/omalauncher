package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderLayoutMathTest {
    @Test
    fun previewItemTransformMatchesStartAndEndToSubPixelAndMovesLinearly() {
        val density = Density(density = 3f, fontScale = 1.25f)
        val anchor = Rect(140f, 2020f, 284f, 2164f)
        val geo =
            FolderGeometry(
                width = 1080,
                height = 2400,
                cellW = 220f,
                cellH = 260f,
                gap = 18,
                count = 6,
                density = density,
                anchor = anchor.center,
                safeTop = 110,
                safeBottom = 260,
            )

        for (medallion in listOf(true, false)) {
            for (monoBadge in listOf(false, true)) {
                for (i in 0 until 4) {
                    val slot = folderPreviewSlotRect(anchor, i, previewCount = 4, medallion = medallion)
                    val cell = geo.app(i)
                    val openIcon = shortcutIconRectInCell(cell, density, bareIcons = true, monochromeBadge = monoBadge)
                    val tileCenterX = cell.left + cell.width * 0.5f
                    val tileCenterY = cell.top + cell.height * 0.5f
                    val iconDeltaX = openIcon.center.x - tileCenterX
                    val iconDeltaY = openIcon.center.y - tileCenterY

                    val t0 = folderPreviewItemTransform(slot, openIcon, cell, progress = 0f)
                    val cx0 = tileCenterX + iconDeltaX * t0.scale + t0.translationX
                    val cy0 = tileCenterY + iconDeltaY * t0.scale + t0.translationY
                    val size0 = openIcon.width * t0.scale
                    assertEquals(slot.center.x, cx0, 1e-3f)
                    assertEquals(slot.center.y, cy0, 1e-3f)
                    assertEquals(slot.width, size0, 1e-3f)

                    val tHalf = folderPreviewItemTransform(slot, openIcon, cell, progress = 0.5f)
                    val cxHalf = tileCenterX + iconDeltaX * tHalf.scale + tHalf.translationX
                    val cyHalf = tileCenterY + iconDeltaY * tHalf.scale + tHalf.translationY
                    assertEquals((slot.center.x + openIcon.center.x) * 0.5f, cxHalf, 1e-3f)
                    assertEquals((slot.center.y + openIcon.center.y) * 0.5f, cyHalf, 1e-3f)

                    val t1 = folderPreviewItemTransform(slot, openIcon, cell, progress = 1f)
                    assertEquals(1f, t1.scale, 1e-4f)
                    assertEquals(0f, t1.translationX, 1e-3f)
                    assertEquals(0f, t1.translationY, 1e-3f)
                }
            }
        }
    }

    @Test
    fun previewSlotsMatchMedallionAndClassicStylesInsideBadge() {
        val badge = Rect(100f, 400f, 244f, 544f)
        for (count in 1..4) {
            for (i in 0 until count) {
                val m = folderPreviewSlotRect(badge, i, count, medallion = true)
                assertTrue(m.left >= badge.left - 0.01f)
                assertTrue(m.right <= badge.right + 0.01f)
                assertTrue(m.top >= badge.top - 0.01f)
                assertTrue(m.bottom <= badge.bottom + 0.01f)
            }
        }
        val med0 = folderPreviewSlotRect(badge, 0, 4, medallion = true)
        val classic0 = folderPreviewSlotRect(badge, 0, 4, medallion = false)
        assertTrue(classic0.width > med0.width)
        assertEquals(badge.left, classic0.left, 1e-3f)
        assertEquals(badge.top, classic0.top, 1e-3f)
    }

    @Test
    fun largeLabelsStayInsideShortLandscapeCells() {
        for (scale in listOf(1f, 1.8f, 2f)) {
            val density = Density(1f, fontScale = scale)
            val cell = IntRect(0, 0, 210, 120)
            val pad = with(density) { TILE_CONTENT_PAD.toPx() }
            val gap = with(density) { TILE_ICON_LABEL_SPACING.toPx() }
            for (bare in listOf(true, false)) {
                val icon = shortcutIconRectInCell(cell, density, bareIcons = bare)
                assertTrue(icon.top >= pad)
                assertTrue(icon.bottom + gap + tileLabelHeightPx(density) <= cell.bottom - pad)
            }
        }
    }

    @Test
    fun labelThresholdAccountsForTilePadding() {
        val density = Density(2f)
        assertFalse(tileShowsLabelPx(cellHeightPx = 140f, density = density))
        assertTrue(tileShowsLabelPx(cellHeightPx = 146f, density = density))

        val normalIcon = shortcutIconRectInCell(IntRect(0, 0, 180, 200), density, bareIcons = true)
        val scaledDensity = Density(2f, fontScale = 1.4f)
        val scaledIcon = shortcutIconRectInCell(IntRect(0, 0, 180, 200), scaledDensity, bareIcons = true)
        assertTrue(scaledIcon.center.y < normalIcon.center.y)
    }

    @Test
    fun unscaleRectAroundCenterRecoversOriginalAnchor() {
        val pivot = Offset(540f, 1200f)
        val rest = Rect(100f, 1900f, 244f, 2044f)
        val scale = 0.975f
        val scaled =
            Rect(
                left = pivot.x + (rest.left - pivot.x) * scale,
                top = pivot.y + (rest.top - pivot.y) * scale,
                right = pivot.x + (rest.right - pivot.x) * scale,
                bottom = pivot.y + (rest.bottom - pivot.y) * scale,
            )
        val recovered = unscaleRectAroundCenter(scaled, pivot, scale)
        assertEquals(rest.left, recovered.left, 1e-3f)
        assertEquals(rest.top, recovered.top, 1e-3f)
        assertEquals(rest.right, recovered.right, 1e-3f)
        assertEquals(rest.bottom, recovered.bottom, 1e-3f)
    }

    @Test
    fun paginationChooses4x4StandardAnd3x3CompactWithBottomFooter() {
        val density = Density(2f)
        val standard =
            FolderGeometry(
                width = 1080,
                height = 2400,
                cellW = 200f,
                cellH = 220f,
                gap = 16,
                count = 20,
                density = density,
                safeTop = 90,
                safeBottom = 220,
            )
        assertEquals(4, standard.cols)
        assertEquals(4, standard.rows)
        assertEquals(2, standard.pageCount)
        assertEquals(16, standard.perPage)
        assertEquals(0, standard.pageOf(15))
        assertEquals(1, standard.pageOf(16))
        assertTrue(standard.footer.top >= standard.indicator.bottom)
        assertTrue(standard.indicator.top >= standard.gridBounds.bottom)
        assertEquals(standard.panel.bottom, standard.footer.bottom)

        val compact =
            FolderGeometry(
                width = 1080,
                height = 2400,
                cellW = 200f,
                cellH = 220f,
                gap = 16,
                count = 12,
                density = density,
                safeTop = 90,
                safeBottom = 220,
                compactGrid = true,
            )
        assertEquals(3, compact.cols)
        assertEquals(3, compact.rows)
        assertEquals(2, compact.pageCount)
        assertEquals(9, compact.perPage)

        val singleFour =
            FolderGeometry(
                width = 1080,
                height = 2400,
                cellW = 200f,
                cellH = 220f,
                gap = 16,
                count = 4,
                density = density,
                safeTop = 90,
                safeBottom = 220,
            )
        assertEquals(2, singleFour.cols)
        assertEquals(2, singleFour.rows)
        assertEquals(1, singleFour.pageCount)
        assertEquals(0, singleFour.indicator.height)
    }

    @Test
    fun landscapeSafeInsetsAvoidSideRailAndCutout() {
        val density = Density(2f)
        val geo =
            FolderGeometry(
                width = 2400,
                height = 1080,
                cellW = 180f,
                cellH = 190f,
                gap = 14,
                count = 8,
                density = density,
                anchor = Offset(100f, 540f),
                safeLeft = 320,
                safeTop = 48,
                safeRight = 96,
                safeBottom = 48,
            )
        assertTrue(geo.panel.left >= 320)
        assertTrue(geo.panel.right <= 2400 - 96)
        assertTrue(geo.panel.top >= 48)
        assertTrue(geo.panel.bottom <= 1080 - 48)
    }

    @Test
    fun imeLiftClampsToSafeTopAndTracksSmoothlyToZero() {
        val lifted =
            computeFolderImeLift(
                panelTop = 900,
                panelBottom = 1700,
                screenHeight = 2400,
                imeBottomPx = 900,
                safeTop = 100,
                clearancePx = 32,
                topMarginPx = 28,
            )
        assertEquals(-232f, lifted, 1e-3f)

        val clamped =
            computeFolderImeLift(
                panelTop = 200,
                panelBottom = 1800,
                screenHeight = 2400,
                imeBottomPx = 1100,
                safeTop = 100,
                clearancePx = 32,
                topMarginPx = 28,
            )
        assertEquals(-72f, clamped, 1e-3f)
        assertTrue(200 + clamped >= 128f)

        assertEquals(0f, computeFolderImeLift(900, 1700, 2400, 0, 100, 32, 28), 1e-3f)
    }

    @Test
    fun predictiveBackAndPhaseAlphasAreMonotonic() {
        val b0 = computeFolderPredictiveBackTransform(0f, edgeLeft = true, maxShiftPx = 28f)
        val bHalf = computeFolderPredictiveBackTransform(0.5f, edgeLeft = true, maxShiftPx = 28f)
        val b1 = computeFolderPredictiveBackTransform(1f, edgeLeft = true, maxShiftPx = 28f)
        assertEquals(1f, b0.scale, 1e-4f)
        assertEquals(0f, b0.translationX, 1e-4f)
        assertTrue(bHalf.scale in b1.scale..b0.scale)
        assertEquals(0.90f, b1.scale, 1e-4f)
        assertEquals(28f, b1.translationX, 1e-3f)
        assertEquals(0.72f, b1.scrimFactor, 1e-4f)

        val bRight = computeFolderPredictiveBackTransform(1f, edgeLeft = false, maxShiftPx = 28f)
        assertEquals(-28f, bRight.translationX, 1e-3f)

        assertEquals(1f, folderGridLabelAlpha(0f), 1e-4f)
        assertEquals(0f, folderGridLabelAlpha(0.25f), 1e-4f)
        assertEquals(0f, folderSecondaryItemAlpha(0.5f, closing = true), 1e-4f)
        assertEquals(1f, folderSecondaryItemAlpha(1f, closing = false), 1e-4f)
        assertEquals(0f, folderLabelAlpha(0.6f, closing = true), 1e-4f)
        assertEquals(0f, folderFooterAlpha(0.6f, closing = true), 1e-4f)
        assertEquals(0f, folderNonZeroPageAlpha(0.5f, closing = true), 1e-4f)
        assertEquals(1f, folderNonZeroPageAlpha(0.5f, closing = false), 1e-4f)
    }
}
