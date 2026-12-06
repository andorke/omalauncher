package dev.omalauncher.ui.home

import android.content.res.Resources
import android.graphics.BitmapFactory
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.omalauncher.R
import kotlin.math.PI

internal enum class GoosePawMark {
    Heart, Petya2d, Rip;

    val sourceOffset = IntOffset(ordinal * 256, 0)
}

internal fun goosePawMemoryAlpha(extension: Float, facing: Float, flat: Float): Float {
    if (flat >= .1f || facing <= 0f) return 0f
    return gooseEase(extension, .69f, .96f) * gooseEase(facing, 0f, .4f)
}

private var pawMemoryAtlas: ImageBitmap? = null
private val pawMemoryClip = Path()
private val pawMemoryTile = IntSize(256, 256)

internal fun loadGoosePawMemory(resources: Resources): ImageBitmap {
    if (pawMemoryAtlas == null) {
        pawMemoryAtlas = BitmapFactory.decodeResource(resources, R.drawable.goose_paw_memory_three_signs).asImageBitmap()
    }
    return checkNotNull(pawMemoryAtlas)
}

internal fun DrawScope.drawGoosePawMemory(p: ProjectedSphere, atlas: ImageBitmap) {
    val mark = p.pawMark ?: return
    val opacity = (p.pawAlpha * p.alpha * (1f - p.flat)).coerceIn(0f, 1f)
    if (opacity <= .01f || p.r <= 1f) return
    val half = p.r * .91f
    pawMemoryClip.reset()
    pawMemoryClip.addRoundRect(RoundRect(p.x - half, p.y - half, p.x + half, p.y + half, CornerRadius(half * .72f)))
    clipPath(pawMemoryClip) {
        withTransform({
            translate(p.x, p.y)
            rotate(p.pawAngle * 180f / PI.toFloat(), Offset.Zero)
            scale(p.r * 2.35f / 256f, p.r * 2.35f / 256f, Offset.Zero)
            translate(-128f, -128f)
        }) {
            drawImage(atlas, mark.sourceOffset, pawMemoryTile, IntOffset.Zero, pawMemoryTile, alpha = opacity)
        }
    }
}
