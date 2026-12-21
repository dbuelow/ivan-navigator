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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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

internal enum class TrackFilter(val label: String) { ALL("All"), SHOWN("On map"), HIDDEN("Off map") }

@Composable
internal fun TracksPage(
    entries: List<GpxRepository.Entry>,
    hidden: Set<String>,
    activeKey: String?,
    actions: TrackActions,
    onBack: (() -> Unit)?,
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
        fileMatches(e.title, e.gpx.tracks.map { it.name }, e.gpx.tracks.indices.map { e.trackKey(it) }, hidden, query, filter)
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
    var info by rememberSaveable(stateSaver = InfoTargetSaver) { mutableStateOf<InfoTarget?>(null) }
    BoxWithConstraints {
        // Narrow (a phone in portrait): the two buttons get a line of their own under the name
        val narrow = maxWidth < NARROW_LIST
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(shownEntries, key = { it.file.name }) { entry ->
                FileCard(entry, hidden, activeKey, query.trim(), narrow, actions) { index -> info = InfoTarget(entry.file.name, index) }
            }
            item { Hint(if (shownEntries.isEmpty()) "No track matches." else "Tracks on the map are the ones Ivan picks from: ride onto one and it follows it. Long-press a file to delete it.") }
        }
    }
    info?.let { target ->
        val entry = entries.firstOrNull { it.file.name == target.file }
        if (entry == null || (target.index != null && target.index !in entry.gpx.tracks.indices)) info = null
        else TrackInfoDialog(entry, target.index, hidden, actions) { info = null }
    }
}

/** Below this list width the buttons of a row go under its name. */
private val NARROW_LIST = 520.dp

/** Width of the On map and Info buttons – the same on every row, so they line up. */
private val MAP_BUTTON = 156.dp
private val INFO_BUTTON = 104.dp

private val InfoTargetSaver = androidx.compose.runtime.saveable.Saver<InfoTarget?, List<Any?>>(
    save = { t -> t?.let { listOf(it.file, it.index ?: -1) } ?: emptyList() },
    restore = { l -> if (l.size == 2) InfoTarget(l[0] as String, (l[1] as Int).takeIf { it >= 0 }) else null },
)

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
 * several tracks (e.g. ACT days, TET sections) are collapsed (chevron on the left), their On map button switches all
 * of their tracks. Every row has On map and Info at the same place. Tracks on the map are the ones Ivan picks from;
 * the one ridden on is highlighted. Long press: delete.
 */
@Composable
private fun FileCard(
    entry: GpxRepository.Entry, hidden: Set<String>, activeKey: String?, query: String, narrow: Boolean, actions: TrackActions,
    onInfo: (index: Int?) -> Unit,
) {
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
    val shown = keys.count { it !in hidden }
    Column(
        Modifier.fillMaxWidth().clip(TileShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (active) Modifier.background(Brush.horizontalGradient(listOf(accentColors.soft, Color.Transparent))) else Modifier)
            .border(if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) else tileBorder(), TileShape),
    ) {
        val buttons: @Composable () -> Unit = {
            RowButtons(
                mapState(shown, keys.size), mapLabel(shown, keys.size), entry.title,
                simulate = actions.onSimulate?.let { sim -> if (multi) null else ({ sim(tracks[0]) }) }, debug = actions.onSimulate != null,
                onMap = { actions.onToggle(keys, shown < keys.size) }, onInfo = { onInfo(null) },
            )
        }
        Column(
            Modifier.fillMaxWidth()
                .combinedClickable(
                    onClickLabel = if (multi) (if (open) "Collapse" else "Expand") else "Show on the map",
                    onClick = { if (multi) expanded = !expanded else entry.gpx.boundingBox?.let(actions.onZoomTo) },
                    onLongClick = { confirmDelete = true },
                )
                .padding(start = 2.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // The chevron's place stays free on single-track files: pictures and names line up
                Box(Modifier.width(30.dp), contentAlignment = Alignment.Center) {
                    if (multi) {
                        val turn by animateFloatAsState(if (open) 90f else 0f, label = "chevron")
                        Icon(IvanIcons.Chevron, null, Modifier.size(22.dp).rotate(turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                RouteThumb(tracks, if (active) MaterialTheme.colorScheme.primary else Color(0xFFCFE5EC))
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    // Collapsed: still show which section is ridden on
                    if (multi && !open && activeIndex != null) {
                        Text(
                            "On track: ${tracks[activeIndex].name}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!narrow) buttons()
            }
            if (narrow) Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.CenterEnd) { buttons() }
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
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 10.dp)
                        .drawBehind { drawLine(line, Offset(0f, 0f), Offset(0f, size.height), 2.dp.toPx()) }
                        .padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (i in matching ?: tracks.indices) {
                        TrackRow(tracks[i], keys[i], hidden, keys[i] == activeKey, narrow, actions) { onInfo(i) }
                    }
                }
            }
        }
    }
}

/** One track of a file with several tracks; its buttons line up with the file's. */
@Composable
private fun TrackRow(track: Track, key: String, hidden: Set<String>, isActive: Boolean, narrow: Boolean, actions: TrackActions, onInfo: () -> Unit) {
    val shown = key !in hidden
    val buttons: @Composable () -> Unit = {
        RowButtons(
            if (shown) ToggleableState.On else ToggleableState.Off, if (shown) "On map" else "Off map", track.name,
            simulate = actions.onSimulate?.let { sim -> { sim(track) } }, debug = actions.onSimulate != null,
            onMap = { actions.onToggle(listOf(key), !shown) }, onInfo = onInfo,
        )
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (isActive) accentColors.soft else Color.White.copy(alpha = 0.035f))
            .combinedClickable(onClickLabel = "Show on the map", onClick = { actions.onZoomTo(track.boundingBox) })
            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            // Name and length take what the buttons leave; a long name is cut, the length stays
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    track.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    km(track.lengthMeters), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                )
            }
            if (!narrow) buttons()
        }
        if (narrow) Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.CenterEnd) { buttons() }
    }
}

/**
 * On map and Info, at fixed widths. Debug builds put "Simulate ride" before them – on every row the same room, kept
 * empty where there is nothing to simulate (a file with several tracks), so the buttons still line up.
 */
@Composable
private fun RowButtons(
    state: ToggleableState, label: String, name: String, simulate: (() -> Unit)?, debug: Boolean,
    onMap: () -> Unit, onInfo: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (debug) Box(Modifier.size(44.dp)) {
            if (simulate != null) IconButton(onClick = simulate) { Icon(IvanIcons.Play, "Simulate ride (test)") }
        }
        MapButton(state, label, Modifier.width(MAP_BUTTON), onMap)
        OutlinedButton(
            onClick = onInfo,
            modifier = Modifier.width(INFO_BUTTON).height(44.dp).semantics { contentDescription = "Info about $name" },
            contentPadding = PaddingValues(horizontal = 10.dp),
            colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurface),
            border = BorderStroke(1.dp, IvanColors.MapCardLine),
        ) {
            Icon(IvanIcons.Info, null, Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text("Info", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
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

/** What a screen reader says about [MapButton]. */
internal fun visibilityState(state: ToggleableState): String = when (state) {
    ToggleableState.On -> "shown"
    ToggleableState.Indeterminate -> "partly shown"
    ToggleableState.Off -> "hidden"
}

/**
 * On the map and used by Ivan (eye, lit) or not (crossed-out eye); half-lit: only some tracks of the file are on the
 * map. A tap switches it.
 */
@Composable
internal fun MapButton(state: ToggleableState, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val on = state != ToggleableState.Off
    val tint = when (state) {
        ToggleableState.On -> MaterialTheme.colorScheme.primary
        ToggleableState.Indeterminate -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
        ToggleableState.Off -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(44.dp).semantics { stateDescription = visibilityState(state) },
        contentPadding = PaddingValues(horizontal = 10.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (state == ToggleableState.On) accentColors.soft else Color.Transparent, contentColor = tint,
        ),
        border = BorderStroke(1.dp, if (on) tint.copy(alpha = 0.6f) else IvanColors.MapCardLine),
    ) {
        Icon(if (on) IvanIcons.Visible else IvanIcons.Hidden, null, Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
