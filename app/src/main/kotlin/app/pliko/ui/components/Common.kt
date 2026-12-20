package app.pliko.ui.components

import app.pliko.ui.tv.plikoClickable
import app.pliko.ui.tv.focusRing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import app.pliko.R
import app.pliko.ui.theme.Pliko

@Composable
fun LargeTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.displaySmall,
        color = Pliko.colors.text,
        modifier = modifier.padding(start = 24.dp, top = 16.dp, bottom = 20.dp),
    )
}

@Composable
fun SearchPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(48.dp)
            // Remote focus: a ring in the pill's own shape (the default ring has smaller corners and was cut off).
            .then(Modifier.focusRing(RoundedCornerShape(24.dp)))
            .clip(RoundedCornerShape(24.dp))
            .background(Pliko.colors.search)
            .clickable(interactionSource = null, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Search, null, tint = Pliko.colors.textSecondary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.search), color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun SectionHeader(text: String) {
    Text(
        text,
        color = Pliko.colors.textSecondary,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(start = 28.dp, top = 20.dp, bottom = 10.dp),
    )
}

@Composable
fun CardGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Pliko.colors.card),
        content = content,
    )
}

@Composable
fun IconTile(icon: ImageVector, color: Color, size: Dp = 40.dp, iconSize: Dp = 24.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(iconSize))
    }
}

@Composable
fun ListRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = { Chevron() },
    showDivider: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
) {
    val click = if (onLongClick != null) {
        Modifier.plikoClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
    } else {
        Modifier.clickable(enabled = enabled, onClick = onClick)
    }
    Column(modifier.fillMaxWidth().then(click)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(16.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (enabled) Pliko.colors.text else Pliko.colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Pliko.colors.textSecondary, maxLines = 5)
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = if (leading != null) 76.dp else 20.dp, end = 20.dp),
                color = Pliko.colors.divider,
            )
        }
    }
}

@Composable
fun Chevron() {
    Icon(
        Icons.AutoMirrored.Filled.KeyboardArrowRight,
        null,
        tint = Pliko.colors.textSecondary,
    )
}

/** Folder glyph in the style of the original app, drawn in the accent colour. */
@Composable
fun FolderGlyph(color: Color, modifier: Modifier = Modifier, badge: (@Composable () -> Unit)? = null) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val top = h * 0.16f
            val bodyTop = top + h * 0.12f
            val r = w * 0.07f
            val tab = Path().apply {
                moveTo(w * 0.04f, bodyTop)
                lineTo(w * 0.04f, top + r)
                quadraticTo(w * 0.04f, top, w * 0.04f + r, top)
                lineTo(w * 0.36f, top)
                lineTo(w * 0.46f, bodyTop)
                close()
            }
            drawPath(tab, color.copy(alpha = 0.85f))
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.04f, bodyTop - h * 0.02f),
                size = Size(w * 0.92f, h * 0.84f - bodyTop + h * 0.02f),
                cornerRadius = CornerRadius(r, r),
            )
        }
        if (badge != null) Box(Modifier.padding(top = 6.dp)) { badge() }
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(text, color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodyLarge)
    }
}
