package dev.omalauncher.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.ui.LocalNothingSurfaceColors

internal val deckDetailSecondary: Color
    @Composable get() = lerp(MaterialTheme.colorScheme.onSurface, LocalNothingSurfaceColors.current.deckFill.copy(alpha = 1f), .22f)

@Composable
internal fun DeckDetailBar(
    title: String,
    backLabel: String,
    onBack: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onBack, Modifier.size(48.dp).semantics { contentDescription = backLabel }) {
            DetailGlyph(DetailMark.Back, ink, Modifier.size(22.dp))
        }
        BasicText(
            title, Modifier.weight(1f).padding(start = 4.dp, end = 8.dp).semantics { heading() },
            style = TextStyle(color = ink, fontWeight = FontWeight.SemiBold, fontSize = 18.sp),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        trailing()
    }
    HorizontalDivider(color = LocalNothingSurfaceColors.current.border, thickness = 0.5.dp)
}

internal enum class DetailMark {
    Back, Settings, Screen, Next, Call, Action, Update, Done, Attention, Paused, Cancelled, Working, Waiting,
    Tasks, Model, Meter, Cards, Trash, Hide, Download,
}

@Composable
internal fun DetailGlyph(mark: DetailMark, ink: Color, modifier: Modifier) {
    Canvas(modifier) {
        val pen = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val mirrored = layoutDirection == LayoutDirection.Rtl && (mark == DetailMark.Back || mark == DetailMark.Next)
        val factor = size.minDimension / 24f
        scale(if (mirrored) -factor else factor, factor, pivot = Offset.Zero) {
            if (mirrored) drawContext.transform.translate(-24f, 0f)
            fun line(x: Int, y: Int, x2: Int, y2: Int) = drawLine(
                ink, Offset(x.toFloat(), y.toFloat()), Offset(x2.toFloat(), y2.toFloat()), pen.width, StrokeCap.Round,
            )
            when (mark) {
                DetailMark.Tasks -> {
                    for (y in listOf(5, 12, 19)) {
                        line(10, y, 21, y)
                        line(2, y, 4, y + 2)
                        line(4, y + 2, 7, y - 2)
                    }
                }
                DetailMark.Model -> {
                    drawPath(Path().apply {
                        moveTo(2f, 8f)
                        lineTo(12f, 3f)
                        lineTo(22f, 8f)
                        lineTo(12f, 13f)
                        close()
                    }, ink, style = pen)
                    for (y in listOf(12, 16)) {
                        line(2, y, 12, y + 5)
                        line(12, y + 5, 22, y)
                    }
                }
                DetailMark.Meter -> {
                    drawArc(ink, 145f, 250f, false, Offset(2f, 3f), Size(20f, 20f), style = pen)
                    line(12, 13, 17, 8)
                    drawCircle(ink, 1.8f, Offset(12f, 13f))
                }
                DetailMark.Cards -> {
                    drawRoundRect(ink, Offset(3f, 6f), Size(18f, 15f), androidx.compose.ui.geometry.CornerRadius(3f), style = pen)
                    line(7, 2, 17, 2)
                    line(7, 11, 14, 11)
                    line(7, 16, 11, 16)
                }
                DetailMark.Trash -> {
                    line(4, 6, 20, 6)
                    line(10, 3, 14, 3)
                    line(6, 6, 7, 21)
                    line(18, 6, 17, 21)
                    line(7, 21, 17, 21)
                    line(10, 10, 10, 17)
                    line(14, 10, 14, 17)
                }
                DetailMark.Hide -> {
                    drawCircle(ink, 9f, Offset(12f, 12f), style = pen)
                    line(8, 12, 16, 12)
                }
                DetailMark.Download -> {
                    line(12, 3, 12, 15)
                    line(7, 10, 12, 15)
                    line(12, 15, 17, 10)
                    line(4, 16, 4, 20)
                    line(4, 20, 20, 20)
                    line(20, 16, 20, 20)
                }
                DetailMark.Back -> {
                    line(4, 12, 21, 12)
                    line(4, 12, 11, 5)
                    line(4, 12, 11, 19)
                }
                DetailMark.Next -> {
                    line(9, 6, 15, 12)
                    line(15, 12, 9, 18)
                }
                DetailMark.Settings -> {
                    line(3, 7, 13, 7)
                    line(18, 7, 21, 7)
                    line(3, 17, 6, 17)
                    line(11, 17, 21, 17)
                    drawCircle(ink, 2.5f, Offset(15.5f, 7f), style = pen)
                    drawCircle(ink, 2.5f, Offset(8.5f, 17f), style = pen)
                }
                DetailMark.Screen -> {
                    drawRoundRect(ink, Offset(2f, 4f), Size(20f, 13f), androidx.compose.ui.geometry.CornerRadius(2f), style = pen)
                    line(12, 17, 12, 20)
                    line(9, 20, 15, 20)
                }
                DetailMark.Call -> drawPath(
                    Path().apply {
                        moveTo(4f, 3f)
                        lineTo(8f, 3f)
                        lineTo(10f, 8f)
                        lineTo(8f, 10f)
                        quadraticTo(10f, 14f, 14f, 16f)
                        lineTo(16f, 14f)
                        lineTo(21f, 16f)
                        lineTo(21f, 20f)
                        quadraticTo(21f, 22f, 16f, 21f)
                        quadraticTo(5f, 18f, 3f, 7f)
                        quadraticTo(2f, 3f, 4f, 3f)
                    }, ink, style = pen,
                )
                DetailMark.Action -> {
                    drawCircle(ink, 7f, Offset(10f, 10f), style = pen)
                    line(15, 15, 21, 21)
                }
                DetailMark.Update -> {
                    line(5, 5, 5, 14)
                    line(5, 14, 19, 14)
                    line(14, 9, 19, 14)
                    line(14, 19, 19, 14)
                }
                DetailMark.Done -> {
                    line(5, 12, 10, 17)
                    line(10, 17, 19, 7)
                }
                DetailMark.Attention -> {
                    line(12, 5, 12, 13)
                    drawCircle(ink, 1.35f, Offset(12f, 18f))
                }
                DetailMark.Paused -> {
                    line(9, 6, 9, 18)
                    line(15, 6, 15, 18)
                }
                DetailMark.Cancelled -> {
                    line(6, 6, 18, 18)
                    line(6, 18, 18, 6)
                }
                DetailMark.Working -> drawArc(ink, -12f, 285f, false, Offset(3f, 3f), Size(18f, 18f), style = pen)
                DetailMark.Waiting -> {
                    drawCircle(ink, 9f, Offset(12f, 12f), style = pen)
                    line(12, 7, 12, 12)
                    line(12, 12, 15, 14)
                }
            }
        }
    }
}
