package app.ivan.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ivan.core.gpx.Track
import app.ivan.gpx.GpxRepository
import kotlin.math.cos
import kotlin.math.max

/** Search and filter appear from this many tracks on – a short list doesn't need them. */
private const val SEARCH_FROM_TRACKS = 6

private enum class TrackFilter(val label: String) { ALL("All"), SHOWN("Shown"), HIDDEN("Hidden") }

@Composable
internal fun TracksPage(
    entries: List<GpxRepository.Entry>,
    hidden: Set<String>,
    activeKey: String?,
    actions: TrackActions,
    onBack: () -> Unit,
) {
    PageHeader("Tracks", onBack) {
        Button(onClick = actions.onImport, modifier = Modifier.height(48.dp)) {
            Icon(IvanIcons.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text("Import")
        }
    }
    if (entries.isEmpty()) {
        Hint("No tracks yet. Import a GPX or ZIP file – or open one with “Ivan” from another app (e.g. a download or a messenger).")
        return
    }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(TrackFilter.ALL) }
    val trackCount = entries.sumOf { it.gpx.tracks.size }
    val searchable = trackCount >= SEARCH_FROM_TRACKS
    val shownEntries = if (!searchable) entries else entries.filter { e ->
        val keys = e.gpx.tracks.indices.map { e.trackKey(it) }
        val q = query.trim()
        val matches = q.isEmpty() || e.title.contains(q, ignoreCase = true) || e.gpx.tracks.any { it.name.contains(q, ignoreCase = true) }
        matches && when (filter) {
            TrackFilter.ALL -> true
            TrackFilter.SHOWN -> keys.any { it !in hidden }
            TrackFilter.HIDDEN -> keys.any { it in hidden }
        }
    }
    if (searchable) {
        SearchField(query) { query = it }
        Row(Modifier.padding(top = 10.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in TrackFilter.entries) {
                FilterChip(if (f == TrackFilter.ALL) "${f.label} $trackCount" else f.label, filter == f) { filter = f }
            }
        }
    }
    // The list keeps its scroll anchor when items are inserted above it, so a freshly
    // imported track could end up out of view – scroll to it instead
    val listState = rememberLazyListState()
    var knownFiles by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(entries) {
        val names = entries.map { it.file.name }
        val known = knownFiles
        knownFiles = names.toSet()
        if (known == null) return@LaunchedEffect
        val added = shownEntries.indexOfFirst { it.file.name !in known }
        if (added >= 0) listState.animateScrollToItem(added)
    }
    LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(shownEntries, key = { it.file.name }) { entry -> FileCard(entry, hidden, activeKey, query.trim(), actions) }
        item { Hint(if (shownEntries.isEmpty()) "No track matches." else "Long-press a file to delete it.") }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(IvanIcons.Search, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f).padding(start = 10.dp)) {
            if (query.isEmpty()) Text("Search tracks", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BasicTextField(
                query, onChange, singleLine = true, modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            )
        }
        if (query.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(IvanIcons.Close, "Clear search") }
    }
}

@Composable
private fun FilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = CircleShape, modifier = Modifier.height(40.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        border = if (selected) null else tileBorder(),
    ) {
        Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
        }
    }
}

/**
 * One GPX file: a card with a small picture of the route. A file with one track (most) is a single row; files with
 * several tracks (e.g. ACT days, TET sections) are collapsed, the eye shows/hides all of their tracks at once.
 * The followed track is highlighted. Long press: delete.
 */
@Composable
private fun FileCard(entry: GpxRepository.Entry, hidden: Set<String>, activeKey: String?, query: String, actions: TrackActions) {
    var confirmDelete by remember(entry.file.name) { mutableStateOf(false) }
    val tracks = entry.gpx.tracks
    val keys = remember(entry) { tracks.indices.map { entry.trackKey(it) } }
    val multi = tracks.size > 1
    var expanded by rememberSaveable(entry.file.name) { mutableStateOf(false) }
    // While searching, files open when the match is one of their tracks
    val matching = if (multi && query.isNotEmpty() && !entry.title.contains(query, ignoreCase = true)) {
        tracks.indices.filter { tracks[it].name.contains(query, ignoreCase = true) }
    } else null
    val open = expanded || matching != null
    val activeIndex = keys.indexOf(activeKey).takeIf { it >= 0 }
    val details = listOfNotNull(
        plural(tracks.size, "track").takeIf { multi },
        km(tracks.sumOf { it.lengthMeters }),
        plural(entry.gpx.waypoints.size, "waypoint").takeIf { entry.gpx.waypoints.isNotEmpty() },
    ).joinToString(" · ")
    val active = activeIndex != null
    Column(
        Modifier.fillMaxWidth().clip(TileShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (active) Modifier.background(Brush.horizontalGradient(listOf(accentColors.soft, Color.Transparent))) else Modifier)
            .border(if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) else tileBorder(), TileShape),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(
                    onClick = { if (multi) expanded = !expanded else entry.gpx.boundingBox?.let(actions.onZoomTo) },
                    onLongClick = { confirmDelete = true },
                )
                .padding(start = 10.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RouteThumb(tracks, if (active) MaterialTheme.colorScheme.primary else Color(0xFFCFE5EC))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                // Two lines for the name: on a phone the buttons leave little width
                Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                // Collapsed: still show which section is being followed
                if (multi && !open && activeIndex != null) {
                    Text(
                        "Following: ${tracks[activeIndex].name}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val shown = keys.count { it !in hidden }
            VisibilityButton(
                when (shown) { 0 -> ToggleableState.Off; keys.size -> ToggleableState.On; else -> ToggleableState.Indeterminate },
            ) { actions.onToggle(keys, shown < keys.size) }
            if (multi) {
                val turn by animateFloatAsState(if (open) 90f else 0f, label = "chevron")
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(IvanIcons.Chevron, if (open) "Collapse" else "Expand", Modifier.rotate(turn))
                }
            } else {
                actions.onSimulate?.let { simulate ->
                    IconButton(onClick = { simulate(tracks[0]) }) { Icon(IvanIcons.Play, "Simulate ride (test)") }
                }
                FollowButton(isActive = activeIndex == 0) { actions.onFollow(keys[0]) }
            }
        }
        AnimatedVisibility(confirmDelete) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Delete this file?", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
                DangerButton("Delete") { actions.onDelete(entry) }
            }
        }
        if (multi) {
            AnimatedVisibility(visible = open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                // Sections indented under the file, a line on the left ties them to it
                val line = MaterialTheme.colorScheme.outlineVariant
                Column(
                    Modifier.fillMaxWidth().padding(start = 33.dp, end = 8.dp, bottom = 10.dp)
                        .drawBehind { drawLine(line, Offset(0f, 0f), Offset(0f, size.height), 2.dp.toPx()) }
                        .padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (i in matching ?: tracks.indices) TrackRow(tracks[i], keys[i], hidden, keys[i] == activeKey, actions)
                }
            }
        }
    }
}

/** One track of a file with several tracks. */
@Composable
private fun TrackRow(track: Track, key: String, hidden: Set<String>, isActive: Boolean, actions: TrackActions) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.035f))
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VisibilityButton(if (key in hidden) ToggleableState.Off else ToggleableState.On) { actions.onToggle(listOf(key), key in hidden) }
        Row(
            Modifier.weight(1f).combinedClickable(onClick = { actions.onZoomTo(track.boundingBox) }).padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                track.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                km(track.lengthMeters), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, modifier = Modifier.padding(start = 8.dp, end = 4.dp),
            )
        }
        actions.onSimulate?.let { simulate ->
            IconButton(onClick = { simulate(track) }) { Icon(IvanIcons.Play, "Simulate ride (test)") }
        }
        FollowButton(isActive) { actions.onFollow(key) }
    }
}

/** Small picture of the route(s) of a file. */
@Composable
private fun RouteThumb(tracks: List<Track>, color: Color) {
    val lines = remember(tracks) { thumbLines(tracks) }
    Box(
        Modifier.size(48.dp).background(IvanColors.Night, RoundedCornerShape(14.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
    ) {
        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
            for (line in lines) {
                val path = Path()
                for (i in line.indices step 2) {
                    val x = line[i] * size.width; val y = line[i + 1] * size.height
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color, style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/** Track shapes fitted into the unit square (x, y pairs; north up, aspect kept), at most ~60 points per track. */
internal fun thumbLines(tracks: List<Track>): List<FloatArray> {
    val pts = tracks.flatMap { it.points }
    if (pts.isEmpty()) return emptyList()
    val midLat = (pts.minOf { it.lat } + pts.maxOf { it.lat }) / 2
    val k = cos(Math.toRadians(midLat))
    val minX = pts.minOf { it.lon } * k; val maxX = pts.maxOf { it.lon } * k
    val minY = pts.minOf { it.lat }; val maxY = pts.maxOf { it.lat }
    val span = max(max(maxX - minX, maxY - minY), 1e-9)
    val ox = (1 - (maxX - minX) / span) / 2; val oy = (1 - (maxY - minY) / span) / 2
    return tracks.filter { it.points.size >= 2 }.map { t ->
        val step = max(1, t.points.size / 60)
        val idx = (t.points.indices step step).toMutableList().apply { if (last() != t.points.lastIndex) add(t.points.lastIndex) }
        FloatArray(idx.size * 2).also { a ->
            idx.forEachIndexed { j, i ->
                val p = t.points[i]
                a[2 * j] = (ox + (p.lon * k - minX) / span).toFloat()
                a[2 * j + 1] = (oy + (maxY - p.lat) / span).toFloat()
            }
        }
    }
}

/** Shown on the map (eye) or hidden (crossed-out eye); half-bright: only some tracks of the file are shown. */
@Composable
private fun VisibilityButton(state: ToggleableState, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            if (state == ToggleableState.Off) IvanIcons.Hidden else IvanIcons.Visible,
            if (state == ToggleableState.Off) "Show on the map" else "Hide on the map",
            tint = when (state) {
                ToggleableState.On -> MaterialTheme.colorScheme.primary
                ToggleableState.Indeterminate -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                ToggleableState.Off -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/** "Follow" – or, for the followed track, the badge "Following". */
@Composable
private fun FollowButton(isActive: Boolean, onFollow: () -> Unit) {
    if (isActive) {
        Row(
            Modifier.padding(horizontal = 4.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).background(MaterialTheme.colorScheme.onPrimary, CircleShape))
            Text(
                "Following", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp),
            )
        }
    } else {
        FilledTonalButton(
            onClick = onFollow, contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.height(44.dp),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceBright),
            border = BorderStroke(1.dp, IvanColors.MapCardLine),
        ) { Text("Follow") }
    }
}
