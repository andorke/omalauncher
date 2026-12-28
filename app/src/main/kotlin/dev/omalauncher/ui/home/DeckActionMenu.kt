package dev.omalauncher.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.ui.LocalNothingSurfaceColors

@Composable
internal fun DeckActionMenu(
    expanded: Boolean,
    dismiss: () -> Unit,
    offset: DpOffset = DpOffset.Zero,
    content: @Composable ColumnScope.() -> Unit,
) {
    val surfaces = LocalNothingSurfaceColors.current
    DropdownMenu(
        expanded = expanded, onDismissRequest = dismiss, offset = offset,
        modifier = Modifier.width(250.dp), shape = RoundedCornerShape(22.dp),
        containerColor = surfaces.menuFill.copy(alpha = 1f),
        border = BorderStroke(1.dp, surfaces.border), shadowElevation = 9.dp,
        content = content,
    )
}

@Composable
internal fun DeckMenuRow(
    title: String,
    mark: DetailMark,
    hint: String? = null,
    value: String? = null,
    focus: Boolean = false,
    warn: Boolean = false,
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val highlighted = mark == DetailMark.Model
    val accent = if (warn) scheme.error else if (focus || highlighted) scheme.primary else deckDetailSecondary
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 7.dp).clip(RoundedCornerShape(15.dp))
            .then(if (highlighted) Modifier.background(scheme.primary.copy(alpha = .09f)) else Modifier)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onHold)
            .heightIn(min = 50.dp).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DetailGlyph(mark, accent, Modifier.size(19.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                title, style = TextStyle(
                    color = if (warn && hint == null) scheme.error else scheme.onSurface,
                    fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 19.sp,
                ),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (!hint.isNullOrBlank()) {
                BasicText(
                    hint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(color = if (warn) scheme.error else deckDetailSecondary, fontSize = 12.sp, lineHeight = 16.sp),
                )
            }
        }
        if (value != null) {
            BasicText(
                value,
                Modifier.background(accent.copy(alpha = .12f), CircleShape).padding(horizontal = 9.dp, vertical = 4.dp),
                style = TextStyle(color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
        } else if (highlighted) {
            DetailGlyph(DetailMark.Next, accent, Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun DeckMenuDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 17.dp, vertical = 4.dp), thickness = .5.dp, color = LocalNothingSurfaceColors.current.border)
}
