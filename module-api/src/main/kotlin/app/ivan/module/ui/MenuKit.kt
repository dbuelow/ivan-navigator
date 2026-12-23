package app.ivan.module.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import kotlin.math.roundToInt

// Building blocks of Ivan's menu pages – shared by the app and the modules, so module pages look the same.

/** Corner radius of tiles and cards. */
val TileShape = RoundedCornerShape(24.dp)

/** Thin light outline of tiles. */
@Composable
fun tileBorder(): BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

/**
 * Round back button, the page title, an optional action (e.g. an "Import" button) on the right. Without [onBack] (a
 * section shown beside the menu's section list) there is no back button.
 */
@Composable
fun PageHeader(title: String, onBack: (() -> Unit)?, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) RoundButton(IvanIcons.Back, "Back", onBack)
        Text(
            title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = if (onBack != null) 14.dp else 6.dp, end = 8.dp),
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

/**
 * One on/off setting: the whole row (at least 72 dp high) is the switch, the switch sits at its end and takes effect at
 * once. [description]: one line on what it does.
 */
@Composable
fun SettingRow(
    title: String, description: String?, checked: Boolean, icon: ImageVector? = null, enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    val faded = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            Icon(it, null, Modifier.size(24.dp), tint = if (enabled) MaterialTheme.colorScheme.primary else faded)
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (enabled) MaterialTheme.colorScheme.onSurface else faded)
            description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** A row that opens a page (e.g. a module's list): title, one line, chevron; the whole row (64 dp) is the target. */
@Composable
fun LinkRow(title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(IvanIcons.Chevron, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

/** One choice of a few (map size, replay speed …): segmented buttons 52 dp high under a title, a note below. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Segments(title: String?, options: List<T>, selected: T, label: (T) -> String, note: String? = null, onSelect: (T) -> Unit) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
        title?.let { Text(it, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp)) }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, o ->
                SegmentedButton(
                    selected = o == selected,
                    onClick = { if (o != selected) onSelect(o) },
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.primary, activeContentColor = MaterialTheme.colorScheme.onPrimary,
                        activeBorderColor = MaterialTheme.colorScheme.primary,
                        inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        inactiveBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                    icon = {},
                    contentPadding = PaddingValues(horizontal = 2.dp), // room for the text on small screens with a large font
                    label = { Text(label(o), maxLines = 1, softWrap = false) },
                    modifier = Modifier.heightIn(min = 52.dp),
                )
            }
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)) }
    }
}

/**
 * Start/stop of something that records (ride recording, ride log) – the same in every module: idle [idleTitle], its
 * note and a green "Start"; running a red "● [activeTitle]", [activeNote] and a red "Stop".
 */
@Composable
fun RecordControl(
    running: Boolean, idleTitle: String, idleNote: String, activeTitle: String, activeNote: String,
    onStart: () -> Unit, onStop: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            if (running) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(IvanIcons.Record, null, tint = IvanColors.Record, modifier = Modifier.size(14.dp))
                    Text(
                        activeTitle, style = MaterialTheme.typography.titleMedium, color = IvanColors.Record, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                Text(activeNote, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(idleTitle, style = MaterialTheme.typography.titleMedium)
                Text(idleNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val color = if (running) IvanColors.Record else IvanColors.Good
        Button(
            onClick = if (running) onStop else onStart, modifier = Modifier.heightIn(min = 56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = IvanColors.Night),
        ) {
            Icon(if (running) IvanIcons.Stop else IvanIcons.Record, null, Modifier.size(if (running) 18.dp else 16.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (running) "Stop" else "Start")
        }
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

/** File size: "640 kB", "2.4 MB", "28 MB", "1.2 GB". */
fun fileSize(bytes: Long): String = when {
    bytes <= 0 -> "0 kB"
    bytes < 999_500 -> "${(bytes / 1e3).roundToInt().coerceAtLeast(1)} kB"
    bytes < 9_950_000 -> String.format(Locale.US, "%.1f MB", bytes / 1e6)
    bytes < 999_500_000 -> "${(bytes / 1e6).roundToInt()} MB"
    else -> String.format(Locale.US, "%.1f GB", bytes / 1e9)
}
