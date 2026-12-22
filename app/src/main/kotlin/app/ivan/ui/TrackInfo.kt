package app.ivan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.ivan.core.gpx.Track
import app.ivan.core.nav.TrackStats
import app.ivan.gpx.GpxRepository
import app.ivan.module.ui.IvanIcons
import app.ivan.module.ui.km
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the Info of the Tracks page shows: a file (index null) or one of its tracks. */
internal data class InfoTarget(val file: String, val index: Int?)

/** One figure in the Info: label above, value below; [wide] takes the whole row. */
internal class InfoFact(val label: String, val value: String, val wide: Boolean = false)

/** The On map button: "On map", "On map 7/10" (some tracks of the file), "Off map". */
internal fun mapLabel(shown: Int, total: Int): String = when (shown) {
    0 -> "Off map"
    total -> "On map"
    else -> "On map $shown/$total"
}

internal fun mapState(shown: Int, total: Int): ToggleableState = when (shown) {
    0 -> ToggleableState.Off
    total -> ToggleableState.On
    else -> ToggleableState.Indeterminate
}

/** "↑ 1907 m  ↓ 1816 m · top 791 m" – from the file's elevations. */
internal fun climbText(s: TrackStats): String {
    val up = s.upM; val down = s.downM; val top = s.topM
    return if (up == null || down == null || top == null) "No elevation in the file"
    else "↑ ${up.roundToInt()} m  ↓ ${down.roundToInt()} m · top ${top.roundToInt()} m"
}

/** "640 kB", "12.3 MB". */
internal fun sizeText(bytes: Long): String =
    if (bytes < 1_000_000) "${(bytes / 1000.0).roundToInt().coerceAtLeast(1)} kB" else String.format(Locale.US, "%.1f MB", bytes / 1e6)

/** "12 Dec 2026". */
internal fun dateText(ms: Long): String = SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(ms))

internal fun fileFacts(entry: GpxRepository.Entry, shown: Int, stats: TrackStats?, sizeBytes: Long, addedMs: Long): List<InfoFact> {
    val n = entry.gpx.tracks.size
    return buildList {
        add(InfoFact("Tracks", n.toString()))
        add(InfoFact("Length", stats?.let { km(it.lengthM) } ?: "–"))
        add(InfoFact("Waypoints", entry.gpx.waypoints.size.toString()))
        add(InfoFact("On map", if (n == 0) "–" else mapLabel(shown, n)))
        if (stats != null) {
            add(InfoFact("Climb", climbText(stats), wide = true))
            add(InfoFact("Track points", stats.points.toString()))
        }
        add(InfoFact("File size", sizeText(sizeBytes)))
        add(InfoFact("Added", dateText(addedMs)))
    }
}

/**
 * Facts of one track. [continuing]: names of the tracks on the map that go on at its end; null when the track itself
 * is not on the map (Ivan only knows the shown ones).
 */
internal fun trackFacts(stats: TrackStats, shown: Boolean, continuing: List<String>?): List<InfoFact> = listOf(
    InfoFact("Length", km(stats.lengthM)),
    InfoFact("Track points", stats.points.toString()),
    InfoFact("Climb", climbText(stats), wide = true),
    InfoFact("Start → end", if (stats.loop) "Loop" else "A → B · ${km(stats.startEndM ?: 0.0)}"),
    InfoFact("On map", if (shown) "On map" else "Off map"),
    InfoFact(
        "At the end continues on",
        when {
            continuing == null -> "– (not on the map)"
            continuing.isEmpty() -> "No track on the map"
            else -> continuing.joinToString(", ")
        },
        wide = true,
    ),
)

/**
 * Info of a GPX file or one of its tracks, over the Tracks page: a panel on the right on wide screens (landscape), a
 * sheet from below on narrow ones. Figures that take a moment for big files (climb) are worked out in the background.
 */
@Composable
internal fun TrackInfoDialog(
    entry: GpxRepository.Entry,
    index: Int?,
    hidden: Set<String>,
    actions: TrackActions,
    onDismiss: () -> Unit,
) {
    val tracks = entry.gpx.tracks
    val track: Track? = index?.let { tracks.getOrNull(it) }
    val keys = if (track != null) listOf(entry.trackKey(index)) else tracks.indices.map { entry.trackKey(it) }
    val shown = keys.count { it !in hidden }
    var stats by remember(entry, index) { mutableStateOf<TrackStats?>(null) }
    var file by remember(entry) { mutableStateOf<Pair<Long, Long>?>(null) }
    var continuing by remember(entry, index, hidden) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(entry, index) {
        withContext(Dispatchers.Default) {
            stats = if (track != null) TrackStats.of(track) else TrackStats.of(tracks)
            file = entry.file.length() to entry.file.lastModified()
        }
    }
    LaunchedEffect(entry, index, hidden) {
        continuing = if (track != null && shown > 0) withContext(Dispatchers.Default) { actions.continuing(keys[0]) } else null
    }
    val facts = stats?.let { s ->
        if (track != null) trackFacts(s, shown > 0, continuing)
        else file?.let { (size, added) -> fileFacts(entry, shown, s, size, added) }
    }
    val description = if (track != null) track.description else entry.gpx.description

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // The dimmed rest of the screen closes it (beside the panel, so the panel's buttons stay separate for screen readers)
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
                    .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close info", onClick = onDismiss),
            )
            val side = maxWidth >= 600.dp
            val shape = if (side) RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            Column(
                (if (side) Modifier.align(Alignment.CenterEnd).width(420.dp).fillMaxHeight()
                else Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight * 0.85f))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                    // Taps on the panel stay on it
                    .pointerInput(Unit) { detectTapGestures { } }
                    .safeDrawingPadding()
                    .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 16.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f).padding(top = 4.dp)) {
                        Text(
                            if (track != null) "TRACK" else "GPX FILE", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                        )
                        Text(
                            track?.name ?: entry.title, style = MaterialTheme.typography.titleLarge, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            if (track != null && tracks.size > 1) "Track ${index + 1} of ${tracks.size} in ${entry.title}" else entry.file.name,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onDismiss) { Icon(IvanIcons.Close, "Close") }
                }
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 12.dp, end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (facts == null) Text("…", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else FactGrid(facts)
                    if (description != null) {
                        Text(
                            "DESCRIPTION (FROM THE FILE)", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                        )
                        Text(description, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Box(Modifier.padding(top = 12.dp, end = 8.dp)) {
                    MapButton(mapState(shown, keys.size), mapLabel(shown, keys.size), Modifier.fillMaxWidth()) {
                        actions.onToggle(keys, shown < keys.size)
                    }
                }
            }
        }
    }
}

/** Facts two to a row; a wide one takes a row of its own. */
@Composable
private fun FactGrid(facts: List<InfoFact>) {
    val rows = buildList<List<InfoFact>> {
        var pending: InfoFact? = null
        for (f in facts) {
            if (f.wide) { pending?.let { add(listOf(it)) }; pending = null; add(listOf(f)) }
            else if (pending == null) pending = f
            else { add(listOf(pending, f)); pending = null }
        }
        pending?.let { add(listOf(it)) }
    }
    for (row in rows) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in row) FactTile(f, Modifier.weight(1f))
            if (row.size == 1 && !row[0].wide) Box(Modifier.weight(1f))
        }
    }
}

@Composable
private fun FactTile(f: InfoFact, modifier: Modifier) {
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(f.label.uppercase(Locale.US), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(f.value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
    }
}
