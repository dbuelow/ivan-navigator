package app.ivan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ivan.core.nav.ObstacleKind
import app.ivan.core.nav.SurfaceClass
import app.ivan.gpx.GpxRepository
import app.ivan.map.MapStorage
import app.ivan.module.IvanModule
import app.ivan.settings.NightMode
import app.ivan.settings.Settings
import java.util.Locale
import kotlin.math.roundToInt

/** What the map and terrain data say about the followed track (tiles on the start page). */
class TrackSummary(
    /** Shares (0–1) of the known surface, paved → trail; null without a map. */
    val surface: List<Pair<SurfaceClass, Double>>?,
    val upM: Double?,
    val downM: Double?,
    val maxM: Double?,
    /** Elevation along the track in travel direction, a few dozen values for the small chart. */
    val profile: List<Double>?,
    val fuelCount: Int,
    /** Gates, barriers and fords on the track; null without a map. */
    val obstacles: Map<ObstacleKind, Int>?,
    /** Share of the track (0–1) on the opened maps. */
    val mapShare: Double = 1.0,
) {
    /** No map anywhere along the track: fuel stations and obstacles are unknown, not zero. */
    val noMap: Boolean get() = mapShare <= 0.0
}

/**
 * The hint when the maps don't cover the followed track: null when they do (98 % and more – a track may run along a
 * map's border), otherwise the title and what it means.
 */
internal fun mapCoverageHint(mapShare: Double): Pair<String, String>? = when {
    mapShare >= 0.98 -> null
    mapShare <= 0.0 -> "No map for this track" to "The track shows on an empty map. Fuel stations, surface and obstacles need a map of the area."
    else -> "The maps cover ${(mapShare * 100).toInt().coerceIn(1, 97)} % of the track" to
        "Beyond them the map is empty – no fuel stations, surface or obstacles there."
}

/** How the start page is laid out. */
internal enum class RootLayout {
    /** One column: title, track, figures, shortcuts, the sections as rows (portrait). */
    COLUMN,
    /** What is going on (left) beside the shortcuts and sections (right) – a phone in landscape. */
    TWO_COLUMNS,
    /** Beside the section list (≥ 840 dp): track, shortcuts, module cards and figures only. */
    PANE,
}

/** The start page ("Ride"): the track ridden on, its key figures, the shortcuts, the modules' cards – and the sections. */
@Composable
internal fun RootPage(
    entries: List<GpxRepository.Entry>,
    activeKey: String?,
    activeReversed: Boolean,
    continuing: List<String>?,
    tracks: TrackActions,
    summary: TrackSummary?,
    progress: TrackProgress?,
    maps: List<MapStorage.MapEntry>,
    settings: Settings,
    hasCompass: Boolean,
    modules: ModulesUi,
    onPage: (MenuPage) -> Unit,
    layout: RootLayout,
    onClose: () -> Unit,
) {
    val active = remember(entries, activeKey) { activeTrack(entries, activeKey) }
    val track: @Composable () -> Unit = {
        when {
            active != null -> {
                val (entry, index) = active
                HeroCard(entry, index, activeReversed, progress, continuing, compact = layout != RootLayout.COLUMN, onReverse = tracks.onReverse)
            }
            else -> NoTrackCard(entries.isEmpty()) { onPage(MenuPage.TRACKS) }
        }
        if (active != null) summary?.let { mapCoverageHint(it.mapShare) }?.let { (title, text) ->
            NoMapCard(title, text) { onPage(MenuPage.DOWNLOAD) }
        }
    }
    val cards: @Composable () -> Unit = { for (m in modules.enabled) key(m.id) { m.MenuCard(modules.host) } }
    val gap = Arrangement.spacedBy(10.dp)
    when (layout) {
        RootLayout.PANE -> BoxWithConstraints {
            val figureColumns = if (maxWidth >= 600.dp) 4 else 2
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = gap) {
                track()
                QuickSwitches(settings, hasCompass, narrow = false)
                cards()
                if (active != null) FigureTiles(summary, progress, figureColumns)
            }
        }
        RootLayout.TWO_COLUMNS -> Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) {
                Header(onAbout = { onPage(MenuPage.ABOUT) }, onClose = onClose)
                track(); cards()
                if (active != null) FigureTiles(summary, progress)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 4.dp), verticalArrangement = gap) {
                QuickSwitches(settings, hasCompass, narrow = true)
                Sections(entries, activeKey, progress, maps, settings, modules, selected = null, ride = false, onPage)
            }
        }
        RootLayout.COLUMN -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = gap) {
            Header(onAbout = { onPage(MenuPage.ABOUT) }, onClose = onClose)
            track(); cards()
            if (active != null) FigureTiles(summary, progress)
            QuickSwitches(settings, hasCompass, narrow = false)
            Sections(entries, activeKey, progress, maps, settings, modules, selected = null, ride = false, onPage)
        }
    }
}

/** The track ridden on and its index in its file; null = none. */
private fun activeTrack(entries: List<GpxRepository.Entry>, activeKey: String?) =
    entries.firstNotNullOfOrNull { e -> e.gpx.tracks.indices.firstOrNull { e.trackKey(it) == activeKey }?.let { e to it } }

/** Beside the open section (≥ 840 dp): title with ⓘ and ✕, then the sections – the open one highlighted. */
@Composable
internal fun SectionList(
    entries: List<GpxRepository.Entry>,
    activeKey: String?,
    progress: TrackProgress?,
    maps: List<MapStorage.MapEntry>,
    settings: Settings,
    modules: ModulesUi,
    selected: MenuPage?,
    onPage: (MenuPage) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    Column(modifier.fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Header(onAbout = { onPage(MenuPage.ABOUT) }, onClose = onClose, short = true)
        Sections(entries, activeKey, progress, maps, settings, modules, selected, ride = true, onPage)
    }
}

/** The sections as rows: Ride ([ride], only beside the pages), Tracks, Maps & terrain, Display, Modules. */
@Composable
private fun Sections(
    entries: List<GpxRepository.Entry>,
    activeKey: String?,
    progress: TrackProgress?,
    maps: List<MapStorage.MapEntry>,
    settings: Settings,
    modules: ModulesUi,
    selected: MenuPage?,
    ride: Boolean,
    onPage: (MenuPage) -> Unit,
) {
    // In the list beside the pages the open one is highlighted; on the start page each row opens its page (chevron)
    val chevron = !ride
    val row = @Composable { page: MenuPage, icon: ImageVector, title: String, subtitle: String, trailing: @Composable () -> Unit ->
        SectionRow(icon, title, subtitle, selected == page, chevron, trailing) { onPage(page) }
    }
    if (ride) row(MenuPage.ROOT, IvanIcons.Cockpit, "Ride", rideSubtitle(activeTrack(entries, activeKey) != null, progress)) {}
    row(MenuPage.TRACKS, IvanIcons.Route, "Tracks", tracksSubtitle(entries.size, entries.sumOf { it.gpx.tracks.size })) {}
    row(MenuPage.MAPS, IvanIcons.Map, "Maps & terrain", mapsSubtitle(maps.size, settings.demFolder != null)) {}
    row(MenuPage.DISPLAY, IvanIcons.Style, "Display", displaySubtitle(settings.mapScale, settings.nightMode, settings.splitView)) {}
    row(MenuPage.MODULES, IvanIcons.Module, "Modules", modulesSubtitle(modules.enabled.size, modules.all.size)) {
        for (m in modules.enabled) key(m.id) { ModuleChip(m) }
    }
}

/** One section: icon, name, one line of what is in it, markers ([trailing]); 76 dp, the whole row is the target. */
@Composable
private fun SectionRow(
    icon: ImageVector, title: String, subtitle: String, selected: Boolean, chevron: Boolean, trailing: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp).semantics { this.selected = selected },
        shape = RoundedCornerShape(20.dp),
        color = if (selected) accentColors.soft else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) else tileBorder(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconSquare(icon, 44.dp)
            Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            trailing()
            if (chevron) Icon(IvanIcons.Chevron, null, Modifier.padding(start = 6.dp).size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "Ivan – the navigator" with the ⓘ button (the whole line opens "About") and ✕ to close the menu. */
@Composable
private fun Header(onAbout: () -> Unit, onClose: () -> Unit, short: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onAbout).padding(start = 2.dp, top = 2.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Ivan", style = MaterialTheme.typography.headlineMedium)
        if (short) Spacer(Modifier.weight(1f)) else Text(
            "– the navigator", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp, top = 4.dp),
        )
        RoundButton(IvanIcons.Info, "About Ivan", onAbout)
        Spacer(Modifier.width(10.dp))
        RoundButton(IvanIcons.Close, "Close menu", onClose)
    }
}

/**
 * The track ridden on (Ivan picked it): name, how far along (large), progress bar, the tracks that continue at its end,
 * and Reverse. Off the track it says how far back it is.
 */
@Composable
private fun HeroCard(
    entry: GpxRepository.Entry,
    index: Int,
    reversed: Boolean,
    progress: TrackProgress?,
    continuing: List<String>?,
    compact: Boolean,
    onReverse: () -> Unit,
) {
    val track = entry.gpx.tracks[index]
    val accent = accentColors
    val white = Color.White
    val soft = Color.White.copy(alpha = 0.72f)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp))
            .drawBehind {
                drawRect(Brush.linearGradient(listOf(accent.heroTop, accent.heroBottom), Offset.Zero, Offset(size.width, size.height)))
                drawRect(Brush.radialGradient(listOf(accent.accent.copy(alpha = 0.20f), Color.Transparent), Offset(size.width, 0f), size.width * 0.8f))
            }
            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(30.dp))
            .padding(18.dp),
    ) {
        val off = progress?.offTrackM
        when {
            // No position on it yet (GPS off, searching, the last session's track): not "on track"
            progress == null -> Pill("Last track · waiting for GPS", soft)
            off != null -> Pill("Off track · ${distanceText(off)} back", IvanColors.Warn)
            else -> Pill(if (reversed) "On track · reversed" else "On track")
        }
        Text(
            displayName(entry, index), style = MaterialTheme.typography.titleLarge, color = white,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp),
        )
        val details = listOfNotNull(
            entry.title.takeIf { entry.gpx.tracks.size > 1 },
            km(track.lengthMeters),
            plural(entry.gpx.waypoints.size, "waypoint").takeIf { entry.gpx.waypoints.isNotEmpty() && entry.gpx.tracks.size == 1 },
        ).joinToString(" · ")
        Text(details, style = MaterialTheme.typography.bodyMedium, color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis)

        val big = if (compact) 38.sp else 50.sp
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
            if (progress != null) {
                Text(kmNumber(progress.doneM), style = MapNumber, fontSize = big, color = white, modifier = Modifier.alignByBaseline())
                Text(" km done", style = MaterialTheme.typography.titleSmall, color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alignByBaseline().weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text(km(progress.remainingM), style = MaterialTheme.typography.titleLarge, color = white, maxLines = 1)
                    val total = progress.doneM + progress.remainingM
                    Text("to go · ${(progress.doneM / total.coerceAtLeast(1.0) * 100).roundToInt()} %", style = MaterialTheme.typography.bodySmall, color = soft, maxLines = 1)
                }
            } else {
                Text(kmNumber(track.lengthMeters), style = MapNumber, fontSize = big, color = white, modifier = Modifier.alignByBaseline())
                // The unit never wraps; a long number (5 digits) takes the room from the hint instead
                Text(" km", style = MaterialTheme.typography.titleSmall, color = soft, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline())
                Text(
                    "Waiting for the\nposition on the track", style = MaterialTheme.typography.bodySmall, color = soft,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f),
                )
            }
        }
        progress?.let { ProgressBar((it.doneM / (it.doneM + it.remainingM).coerceAtLeast(1.0)).toFloat()) }
        continuing?.let { names ->
            Text(
                continuingText(names), style = MaterialTheme.typography.bodyMedium, color = soft,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HeroButton(IvanIcons.Swap, "Reverse", white, Modifier.weight(1f), onReverse)
        }
    }
}

/** "At the end, continues on D3.2 Hard, D3.2" – or that nothing does. */
internal fun continuingText(names: List<String>): String =
    if (names.isEmpty()) "No shown track continues at its end" else "At the end, continues on ${names.joinToString(", ")}"

/** "85 m", "1.2 km". */
internal fun distanceText(m: Double): String =
    if (m < 1000) "${(m / 5).roundToInt() * 5} m" else String.format(Locale.US, "%.1f km", m / 1000)

/** Label in a pill with a glowing dot ("ON TRACK"). */
@Composable
private fun Pill(text: String, color: Color = MaterialTheme.colorScheme.primary) {
    Row(
        Modifier.background(Color.White.copy(alpha = 0.10f), CircleShape).padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(
            text.uppercase(Locale.US), color = color, style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, modifier = Modifier.padding(start = 7.dp),
        )
    }
}

@Composable
private fun ProgressBar(fraction: Float) {
    val accent = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(22.dp)) {
        val h = 10.dp.toPx(); val top = (size.height - h) / 2; val r = CornerRadius(h / 2)
        val x = size.width * fraction.coerceIn(0f, 1f)
        drawRoundRect(Color.White.copy(alpha = 0.12f), Offset(0f, top), Size(size.width, h), r)
        if (x > 0f) drawRoundRect(
            Brush.horizontalGradient(listOf(accent.copy(alpha = 0.5f), accent), 0f, x),
            Offset(0f, top), Size(x.coerceAtLeast(h), h), r,
        )
        val knob = Offset(x.coerceIn(9.dp.toPx(), size.width - 9.dp.toPx()), size.height / 2)
        drawCircle(accent.copy(alpha = 0.25f), 11.dp.toPx(), knob)
        drawCircle(Color.White, 8.dp.toPx(), knob)
    }
}

@Composable
private fun HeroButton(icon: ImageVector, text: String, iconColor: Color, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick, modifier = modifier.heightIn(min = 50.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color.White.copy(alpha = 0.13f), contentColor = Color.White),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = iconColor)
        Spacer(Modifier.width(8.dp))
        Text(text, maxLines = 1, style = MaterialTheme.typography.titleSmall)
    }
}

/** The maps don't cover the followed track: what it means and the way to the download. */
@Composable
private fun NoMapCard(title: String, text: String, onDownload: () -> Unit) {
    Tile(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconSquare(IvanIcons.Map)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = IvanColors.Warn)
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        FilledTonalButton(onClick = onDownload, modifier = Modifier.padding(top = 10.dp).height(48.dp)) { Text("Download maps") }
    }
}

/** Not on a track: the way to the track list. */
@Composable
private fun NoTrackCard(noTracks: Boolean, onTracks: () -> Unit) {
    Tile(Modifier.fillMaxWidth(), onClick = onTracks) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconSquare(IvanIcons.Route)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text("Not on a track", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (noTracks) "Import a GPX or ZIP file" else "Ivan picks a shown track up as soon as you ride onto it",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(IvanIcons.Open, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- figures of the followed track

/** Surface, climb, fuel and obstacles of the followed track as tiles (what the map knows). */
@Composable
private fun FigureTiles(summary: TrackSummary?, progress: TrackProgress?, columns: Int = 2) {
    if (summary == null) {
        Hint("Analysing the track …")
        return
    }
    val tiles = buildList<@Composable (Modifier) -> Unit> {
        summary.surface?.takeIf { it.isNotEmpty() }?.let { parts -> add { m -> SurfaceTile(parts, m) } }
        if (summary.upM != null) add { m -> ClimbTile(summary, m) }
        if (summary.noMap) {
            add { m -> UnknownTile(IvanIcons.Fuel, "Fuel", m) }
            add { m -> UnknownTile(IvanIcons.Gate, "On the track", m) }
        } else {
            add { m -> FuelTile(summary.fuelCount, progress, m) }
            summary.obstacles?.let { o -> add { m -> ObstacleTile(o, m) } }
        }
    }
    TileGrid(tiles, columns) { t, m -> t(m.heightIn(min = 104.dp)) }
}

@Composable
private fun FigureLabel(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun FigureValue(value: String, unit: String) {
    // One text on one line: as two texts in a row, a narrow tile put the unit on a line of its own. Too wide for
    // the tile, the figure gets smaller (Compose's auto-size is not used: the tile rows are sized by intrinsics,
    // which it does not report right).
    val unitStyle = MaterialTheme.typography.bodyMedium.toSpanStyle().copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    var size by remember(value, unit) { mutableStateOf(24.sp) }
    Text(
        buildAnnotatedString { append(value); withStyle(unitStyle) { append(" $unit") } },
        style = MapNumber, fontSize = size, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 6.dp),
        onTextLayout = { if (it.hasVisualOverflow && size.value > 16f) size = (size.value - 2f).sp },
    )
}

@Composable
private fun FigureNote(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
    )
}

internal fun surfaceColor(c: SurfaceClass) = when (c) {
    SurfaceClass.PAVED -> IvanColors.Paved
    SurfaceClass.GRAVEL -> IvanColors.Gravel
    SurfaceClass.UNPAVED -> IvanColors.Unpaved
    SurfaceClass.TRAIL -> IvanColors.Trail
    SurfaceClass.UNKNOWN -> Color.Gray
}

@Composable
private fun SurfaceTile(parts: List<Pair<SurfaceClass, Double>>, modifier: Modifier) {
    Tile(modifier) {
        FigureLabel(IvanIcons.Layers, "Surface")
        Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(10.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for ((c, share) in parts) Box(Modifier.weight(share.toFloat().coerceAtLeast(0.01f)).height(10.dp).background(surfaceColor(c)))
        }
        // Legend: the largest shares (the bar shows all)
        Column(Modifier.padding(top = 8.dp)) {
            for ((c, share) in parts.sortedByDescending { it.second }.take(3)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(surfaceColor(c), RoundedCornerShape(2.dp)))
                    Text(
                        "${c.name.lowercase()} ${(share * 100).roundToInt()} %", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ClimbTile(s: TrackSummary, modifier: Modifier) {
    Tile(modifier) {
        FigureLabel(IvanIcons.Terrain, "Climb")
        FigureValue("↑ ${s.upM!!.roundToInt()}", "m")
        s.profile?.takeIf { it.size >= 3 }?.let { Sparkline(it) }
        // Non-breaking spaces: a narrow tile wraps between the figures, not between a figure and its unit
        FigureNote(listOfNotNull(s.downM?.let { "↓\u00A0${it.roundToInt()}\u00A0m" }, s.maxM?.let { "top\u00A0${it.roundToInt()}\u00A0m" }).joinToString(" · "))
    }
}

@Composable
private fun Sparkline(values: List<Double>) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(24.dp).padding(top = 6.dp)) {
        val min = values.min(); val span = (values.max() - min).coerceAtLeast(50.0)
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1)
            val y = (size.height - (v - min) / span * size.height).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun FuelTile(count: Int, progress: TrackProgress?, modifier: Modifier) {
    Tile(modifier) {
        val next = progress?.nextFuelM
        FigureLabel(IvanIcons.Fuel, if (next != null) "Next fuel" else "Fuel")
        if (next != null) {
            FigureValue(kmNumber(next), "km")
            FigureNote(progress.nextFuelName ?: plural(count, "station") + " near the track")
        } else {
            FigureValue("$count", if (count == 1) "station" else "stations")
            FigureNote(if (count == 0) "None near the track" else "near the track")
        }
    }
}

/** A figure that needs a map, without one: unknown rather than 0. */
@Composable
private fun UnknownTile(icon: ImageVector, label: String, modifier: Modifier) {
    Tile(modifier) {
        FigureLabel(icon, label)
        FigureValue("?", "unknown")
        FigureNote("No map for the track")
    }
}

@Composable
private fun ObstacleTile(counts: Map<ObstacleKind, Int>, modifier: Modifier) {
    Tile(modifier) {
        FigureLabel(IvanIcons.Gate, "On the track")
        val figures = obstacleFigures(counts)
        if (figures == null) {
            FigureValue("0", "obstacles")
            FigureNote("No gates, barriers or fords on the map")
        } else {
            val (n, name, rest) = figures
            FigureValue("$n", name)
            FigureNote(rest)
        }
    }
}

// ---------------------------------------------------------------- shortcuts

/**
 * Shortcuts to the options changed while riding, one tap each: day/night map, auto-zoom, compass when standing, high
 * contrast (all also on the Display page).
 */
@Composable
private fun QuickSwitches(s: Settings, hasCompass: Boolean, narrow: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val m = Modifier.weight(1f)
        // Shows the mode in use: day → night → auto (sunset/sunrise) → day; lit unless it is the plain day map
        val dayIcon = when (s.nightMode) { NightMode.OFF -> IvanIcons.Day; NightMode.ON -> IvanIcons.Night; NightMode.AUTO -> IvanIcons.DayNight }
        QuickSwitch(dayIcon, nightLabel(s.nightMode), s.nightMode != NightMode.OFF, m) { s.nightMode = nextNightMode(s.nightMode) }
        QuickSwitch(IvanIcons.AutoZoom, if (narrow) "Zoom" else "Auto-zoom", s.autoZoom, m) { s.autoZoom = !s.autoZoom }
        QuickSwitch(IvanIcons.Compass, "Compass", s.compassWhenStanding && hasCompass, m, enabled = hasCompass) { s.compassWhenStanding = !s.compassWhenStanding }
        QuickSwitch(IvanIcons.Contrast, "Contrast", s.highContrast, m) { s.highContrast = !s.highContrast }
    }
}

@Composable
private fun QuickSwitch(icon: ImageVector, label: String, on: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        on -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        checked = on, onCheckedChange = { onClick() }, enabled = enabled, modifier = modifier.height(76.dp),
        shape = RoundedCornerShape(20.dp),
        color = if (on) accentColors.soft else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (on) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) else tileBorder(),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, null, Modifier.size(24.dp), tint = fg)
            Text(label, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun ModuleChip(m: IvanModule) {
    val chip by m.statusChip.collectAsState()
    chip?.let { c ->
        Text(
            c.text, color = c.color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 6.dp).background(c.color.copy(alpha = 0.16f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** Kilometers as a large number: one decimal below 10 km. */
internal fun kmNumber(m: Double): String = String.format(Locale.US, if (m < 10_000) "%.1f" else "%.0f", m / 1000)
