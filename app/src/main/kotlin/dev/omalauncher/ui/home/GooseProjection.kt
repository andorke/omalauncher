package dev.omalauncher.ui.home

import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color

internal class GooseGrid(width: Float, height: Float, private val colors: Array<Color>) {
    val cell = minOf(width, height) / GooseKingFrames.SIZE
    val dot = cell * 0.84f
    val center = Offset(width * 0.5f, height * 0.5f)
    private val left = (width - cell * GooseKingFrames.SIZE) * 0.5f
    private val top = (height - cell * GooseKingFrames.SIZE) * 0.5f
    val points = List(GooseKingFrames.SIZE * GooseKingFrames.SIZE) { i ->
        Offset(left + cell * (i % GooseKingFrames.SIZE + 0.5f), top + cell * (i / GooseKingFrames.SIZE + 0.5f))
    }

    fun color(code: Byte) = colors[code.toInt()]

    fun radius(code: Byte) = dot * if (code == GooseKingFrames.DIM) 0.45f else 0.5f
}

internal class GooseProjection {
    val stageDim = mutableFloatStateOf(0f)
    val stageActive = mutableStateOf(false)
    val clayTo3dActive = mutableStateOf(false)
    val clayTo3dV1Playing = mutableStateOf(false)
    val clayTo3dV2Playing = mutableStateOf(false)
    val clayTo3dElapsedMs = mutableFloatStateOf(0f)
    val clayTo3dFlatFrame = mutableStateOf<ByteArray?>(null)
    val clayTo3dColors = mutableStateOf<Array<Color>?>(null)
    val claySnapActive = mutableStateOf(false)
    val claySnapV3Visible = mutableStateOf(false)
    val claySnapV4Playing = mutableStateOf(false)
    val claySnapRewinding = mutableStateOf(false)

    fun finishStage() {
        stageDim.floatValue = 0f
        stageActive.value = false
        clayTo3dActive.value = false
        clayTo3dV1Playing.value = false
        clayTo3dV2Playing.value = false
        clayTo3dElapsedMs.floatValue = 0f
        clayTo3dFlatFrame.value = null
        clayTo3dColors.value = null
    }
}
