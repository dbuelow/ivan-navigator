package app.ivan.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale

// Building blocks of Ivan's menu pages – shared by the app and the modules, so module pages look the same.

/** Corner radius of tiles and cards. */
val TileShape = RoundedCornerShape(24.dp)

/** Thin light outline of tiles. */
@Composable
fun tileBorder(): BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

/** Round back button, the page title, an optional action (e.g. an "Import" button) on the right. */
@Composable
fun PageHeader(title: String, onBack: () -> Unit, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(IvanIcons.Back, "Back", onBack)
        Text(
            title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 14.dp, end = 8.dp),
        )
        action?.invoke()
    }
}

/** Round icon button on a raised background (back, info). */
@Composable
fun RoundButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest,
        border = tileBorder(), modifier = Modifier.size(52.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, description, Modifier.size(24.dp)) }
    }
}

/** A card holding rows (switches, list entries). */
@Composable
fun Card(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = TileShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, border = tileBorder(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(vertical = 4.dp), content = content)
    }
}

/** One tile of a grid: rounded, outlined, optionally clickable; [on] tints it (a switched-on option). */
@Composable
fun Tile(modifier: Modifier = Modifier, on: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val color = if (on) accentColors.soft else MaterialTheme.colorScheme.surfaceContainerHigh
    val border = if (on) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) else tileBorder()
    val inner: @Composable () -> Unit = { Column(Modifier.padding(14.dp), content = content) }
    if (onClick != null) Surface(onClick = onClick, modifier = modifier, shape = TileShape, color = color, border = border, content = inner)
    else Surface(modifier = modifier, shape = TileShape, color = color, border = border, content = inner)
}

/**
 * Tiles side by side in rows of [columns] with equal width and, per row, equal height; a short last row keeps the
 * width. [tile] gets the modifier for its tile.
 */
@Composable
fun <T> TileGrid(items: List<T>, columns: Int = 2, tile: @Composable RowScope.(item: T, modifier: Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in items.chunked(columns)) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (item in row) tile(item, Modifier.weight(1f).fillMaxHeight())
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Icon in a tinted rounded square (tiles, menu entries). */
@Composable
fun IconSquare(icon: ImageVector, size: Dp = 42.dp) {
    Box(
        Modifier.size(size).background(accentColors.soft, RoundedCornerShape(size * 0.33f)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(size * 0.55f)) }
}

/** A switch as a tile: icon and switch at the top, name and one line below; switched on = tinted. */
@Composable
fun ToggleTile(
    icon: ImageVector, title: String, description: String, checked: Boolean, modifier: Modifier = Modifier,
    enabled: Boolean = true, onChange: (Boolean) -> Unit,
) {
    val on = checked && enabled
    Surface(
        checked = checked, onCheckedChange = onChange, enabled = enabled, modifier = modifier.heightIn(min = 128.dp),
        shape = TileShape, color = if (on) accentColors.soft else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (on) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) else tileBorder(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                IconSquare(icon)
                Spacer(Modifier.weight(1f))
                Switch(checked = checked, onCheckedChange = null, enabled = enabled)
            }
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            Text(
                description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** Small upper-case label above a group. */
@Composable
fun SectionTitle(text: String) {
    Text(
        text.uppercase(Locale.US), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 2.dp),
    )
}

@Composable
fun Hint(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

@Composable
fun Divider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
fun ToggleRow(title: String, description: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
fun DangerButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = IvanColors.Danger, contentColor = IvanColors.Night),
    ) { Text(text) }
}

fun km(m: Double): String = String.format(Locale.US, if (m < 10_000) "%.1f km" else "%.0f km", m / 1000)
