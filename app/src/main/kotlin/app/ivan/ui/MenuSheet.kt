package app.ivan.ui

import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ivan.module.IvanModule
import app.ivan.module.ModuleHost
import app.ivan.BuildConfig
import app.ivan.R
import app.ivan.core.gpx.BoundingBox
import app.ivan.core.gpx.Track
import app.ivan.gpx.GpxRepository
import app.ivan.core.download.DemTiles
import app.ivan.core.download.OamCatalog
import app.ivan.map.MapStorage
import app.ivan.map.TerrainUsage
import app.ivan.settings.NightMode
import app.ivan.settings.Settings
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pages of the ☰ menu: the start page ([ROOT], "Ride"), the sections, and the pages below them ([DOWNLOAD] below
 * Maps, [MODULE] – a module's own list page – below Modules). An enum is saveable, so a map reload (activity
 * recreate) keeps the page open.
 */
enum class MenuPage { ROOT, TRACKS, MAPS, DOWNLOAD, DISPLAY, MODULES, MODULE, ABOUT }

/** The module list, the open module page ([openId]) and whether the Developer section is expanded. */
class ModulesUi(
    val all: List<IvanModule>,
    val enabled: List<IvanModule>,
    val host: ModuleHost,
    val openId: String?,
    val onOpen: (String) -> Unit,
    val onToggle: (IvanModule, Boolean) -> Unit,
    val developer: MutableState<Boolean>,
)

/**
 * How far along the track ridden on the rider is, and the next fuel station ahead (from the navigation).
 * [offTrackM]: off the track by this much (the way back), null while on it.
 */
class TrackProgress(
    val doneM: Double, val remainingM: Double, val nextFuelM: Double? = null, val nextFuelName: String? = null,
    val offTrackM: Double? = null,
)

/** What the track page can do. */
class TrackActions(
    val onImport: () -> Unit,
    /** Show/hide tracks on the map (one track or all tracks of a file). */
    val onToggle: (keys: List<String>, visible: Boolean) -> Unit,
    val onZoomTo: (BoundingBox) -> Unit,
    val onDelete: (GpxRepository.Entry) -> Unit,
    /** Ride the active track the other way. */
    val onReverse: () -> Unit,
    /** Debug builds only: replay a track as a simulated ride. */
    val onSimulate: ((Track) -> Unit)?,
    /** Names of the tracks on the map that go on at the end of this one (Info); called in the background. */
    val continuing: (key: String) -> List<String> = { emptyList() },
)

/**
 * The ☰ menu: a start page ("Ride": the track ridden on, its figures, four shortcuts, the modules' cards) and four
 * sections – Tracks, Maps & terrain, Display, Modules; "About" behind ⓘ. "Ivan Night" look: large numbers, large
 * touch targets (gloves: rows 72–76 dp, the whole row is the target).
 * It fills the whole screen. From 840 dp wide (the bike tablet in landscape) it is list-detail: the sections on the
 * left, the open one on the right – no back navigation between sections. Narrower, the sections are rows on the start
 * page and open full screen with ←. ✕ or Back on the start page closes it; Back elsewhere goes up one page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuSheet(
    page: MenuPage,
    onPage: (MenuPage) -> Unit,
    onDismiss: () -> Unit,
    entries: List<GpxRepository.Entry>,
    hidden: Set<String>,
    activeKey: String?,
    activeReversed: Boolean,
    /** Names of the shown tracks that continue at the end of the active one; null while unknown. */
    continuing: List<String>?,
    tracks: TrackActions,
    summary: TrackSummary?,
    progress: TrackProgress?,
    maps: List<MapStorage.MapEntry>,
    onAddMaps: () -> Unit,
    onRemoveMap: (MapStorage.MapEntry) -> Unit,
    settings: Settings,
    onReload: () -> Unit,
    onPickDem: () -> Unit,
    downloads: DownloadUi,
    modules: ModulesUi,
) {
    val context = LocalContext.current
    val hasCompass = remember { context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null }

    val window = LocalWindowInfo.current.containerSize
    val widthDp = with(LocalDensity.current) { window.width.toDp() }
    val twoPane = widthDp >= TWO_PANE_FROM
    // A phone in landscape: the start page in two columns
    val wide = window.width > window.height && widthDp >= 600.dp

    val pages: @Composable () -> Unit = {
        // Beside the section list, a section has no back button
        val back: (() -> Unit)? = if (twoPane) null else ({ onPage(MenuPage.ROOT) })
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                val dir = if (targetState != MenuPage.ROOT) 1 else -1
                (slideInHorizontally(tween(240)) { dir * it / 4 } + fadeIn(tween(240))) togetherWith
                    (slideOutHorizontally(tween(200)) { -dir * it / 4 } + fadeOut(tween(160)))
            },
            label = "menuPage",
        ) { p ->
            Column(Modifier.fillMaxWidth()) {
                when (p) {
                    MenuPage.ROOT -> RootPage(
                        entries, activeKey, activeReversed, continuing, tracks, summary, progress, maps, settings, hasCompass, modules, onPage,
                        layout = when { twoPane -> RootLayout.PANE; wide -> RootLayout.TWO_COLUMNS; else -> RootLayout.COLUMN },
                        onClose = onDismiss,
                    )
                    MenuPage.TRACKS -> TracksPage(entries, hidden, activeKey, tracks, back)
                    MenuPage.MAPS -> MapsPage(maps, onAddMaps, onRemoveMap, settings, onReload, onPickDem, downloads, { onPage(MenuPage.DOWNLOAD) }, back)
                    MenuPage.DOWNLOAD -> DownloadPage(downloads) { onPage(MenuPage.MAPS) }
                    MenuPage.DISPLAY -> DisplayPage(settings, hasCompass, onReload, back)
                    MenuPage.MODULES -> ModulesPage(modules, back) { modules.onOpen(it); onPage(MenuPage.MODULE) }
                    MenuPage.MODULE -> ModulePage(modules) { onPage(MenuPage.MODULES) }
                    MenuPage.ABOUT -> AboutPage(back)
                }
            }
        }
    }

    // Colors: the "Ivan Night" theme around it (NavigationScreen: accent color, high contrast)
    BackHandler { if (page == MenuPage.ROOT) onDismiss() else onPage(menuParent(page)) }
    FullScreenMenu {
        if (twoPane) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SectionList(
                    entries, activeKey, progress, maps, settings, modules, selected = menuSection(page), onPage, onClose = onDismiss,
                    modifier = Modifier.width(SECTION_LIST_WIDTH),
                )
                Column(Modifier.weight(1f)) { pages() }
            }
        } else pages()
    }
}

/** From this window width the menu shows the section list beside the open section (Material 3: two panes ≥ 840 dp). */
internal val TWO_PANE_FROM = 840.dp
private val SECTION_LIST_WIDTH = 280.dp

/** The menu over the whole screen (no map beside or behind it), content width capped on large tablets. */
@Composable
private fun FullScreenMenu(content: @Composable () -> Unit) {
    val shown = remember { MutableTransitionState(false) }.apply { targetState = true }
    AnimatedVisibility(shown, enter = fadeIn(tween(160)) + slideInVertically(tween(220)) { it / 12 }) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 1100.dp).fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 12.dp)) { content() }
            }
        }
    }
}

/** Name of a track as shown: a file with one track goes by the file's title, otherwise by the track's own name. */
internal fun displayName(entry: GpxRepository.Entry, index: Int) =
    if (entry.gpx.tracks.size == 1) entry.title else entry.gpx.tracks[index].name

/** A menu entry as a row (e.g. "Download maps"). */
@Composable
private fun MenuItem(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Tile(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconSquare(icon)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(IvanIcons.Open, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- maps & terrain

@Composable
private fun MapsPage(
    maps: List<MapStorage.MapEntry>,
    onAddMaps: () -> Unit,
    onRemoveMap: (MapStorage.MapEntry) -> Unit,
    settings: Settings,
    onReload: () -> Unit,
    onPickDem: () -> Unit,
    downloads: DownloadUi,
    onDownloadPage: () -> Unit,
    onBack: (() -> Unit)?,
) {
    PageHeader("Maps & terrain", onBack) {
        Button(onClick = onAddMaps) {
            Icon(IvanIcons.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text("Add map")
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MenuItem(IvanIcons.Map, "Download maps", "World overview · OpenAndroMaps regions · updates") { onDownloadPage() }
        JobsCard(downloads)
        Card {
            maps.forEachIndexed { i, map ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                MapRow(map, onRemoveMap) { TerrainAction(map, downloads) }
            }
        }
        Hint("Several maps are shown together. “Terrain” loads the elevation data of a map (hillshading, elevation profile).")
        if (downloads.overviews.isNotEmpty()) {
            SectionTitle("World overview")
            Card {
                downloads.overviews.forEachIndexed { i, o ->
                    if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    OverviewRow(o, inUse = i == 0, downloads.onRemoveOverview)
                }
            }
            Hint("Zoomed out to the overview’s zoom, it is shown instead of the maps – fast, north up. $OVERVIEW_CREDITS")
        }

        SectionTitle("Terrain data")
        Card {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(IvanIcons.Terrain, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text("Hillshading & elevation", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            settings.demFolder != null -> "Own folder selected (used instead of downloaded data)"
                            downloads.terrainTiles.isNotEmpty() -> "Downloaded: ${downloads.terrainTiles.size} tiles · ${downloads.terrainBytes / 1_000_000} MB"
                            else -> "Download per map above, or choose a folder with *.hgt files"
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (settings.demFolder != null) TextButton(onClick = { settings.demFolder = null; onReload() }) { Text("Remove") }
                else if (downloads.terrainTiles.isNotEmpty()) {
                    var confirm by remember { mutableStateOf(false) }
                    if (confirm) DangerButton("Delete") { confirm = false; downloads.onDeleteTerrain() }
                    else TextButton(onClick = { confirm = true }) { Text("Delete") }
                }
                TextButton(onClick = onPickDem) { Text("Choose") }
            }
            if (settings.demFolder == null && downloads.terrainTiles.isNotEmpty()) TerrainByMap(maps, downloads)
        }
    }
}

/** Which map the downloaded elevation tiles belong to – and the ones no map uses any more (deletable). */
@Composable
private fun TerrainByMap(maps: List<MapStorage.MapEntry>, downloads: DownloadUi) {
    val usage = remember(maps, downloads.terrainSizes) {
        TerrainUsage(
            maps.mapNotNull { m -> m.bounds?.let { b -> mapTitle(m) to DemTiles.tilesFor(b[0], b[1], b[2], b[3]) } },
            downloads.terrainSizes,
        )
    }
    val note = MaterialTheme.colorScheme.onSurfaceVariant
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Column(Modifier.padding(start = 54.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
        for (u in usage.perMap) Row(Modifier.padding(vertical = 4.dp, horizontal = 0.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(u.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(
                when (u.have) {
                    0 -> "not downloaded"
                    u.needed -> "${plural(u.have, "tile")} · ${mb(u.bytes)}"
                    else -> "${u.have} of ${u.needed} tiles · ${mb(u.bytes)}"
                },
                style = MaterialTheme.typography.bodySmall, color = note, modifier = Modifier.padding(start = 8.dp, end = 8.dp),
            )
        }
        if (usage.unused.isNotEmpty()) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Not used by any map", style = MaterialTheme.typography.bodyMedium)
                Text("${plural(usage.unused.size, "tile")} · ${mb(usage.unused.values.sum())}", style = MaterialTheme.typography.bodySmall, color = note)
            }
            var confirm by remember { mutableStateOf(false) }
            if (confirm) DangerButton("Delete") { confirm = false; downloads.onDeleteTerrainTiles(usage.unused.keys) }
            else TextButton(onClick = { confirm = true }) { Text("Delete") }
        }
    }
}

private fun mapTitle(map: MapStorage.MapEntry) = map.name.removeSuffix(".map").removeSuffix("_oam.osm").replace('_', ' ')

@Composable
private fun MapRow(map: MapStorage.MapEntry, onRemove: (MapStorage.MapEntry) -> Unit, extra: @Composable () -> Unit = {}) {
    var confirm by remember(map.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(IvanIcons.Map, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                mapTitle(map),
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(String.format(Locale.US, "%.1f GB", map.sizeBytes / 1e9), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (confirm) {
            TextButton(onClick = { confirm = false }) { Text("Cancel") }
            DangerButton("Remove") { onRemove(map) }
        } else {
            extra()
            IconButton(onClick = { confirm = true }) { Icon(IvanIcons.Delete, "Remove map", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun OverviewRow(o: MapStorage.OverviewEntry, inUse: Boolean, onRemove: (MapStorage.OverviewEntry) -> Unit) {
    var confirm by remember(o.name) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(IvanIcons.Map, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(overviewTitle(o), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${mb(o.sizeBytes)} · " + if (inUse) "in use" else "not used (another one goes further in)",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (confirm) {
            TextButton(onClick = { confirm = false }) { Text("Cancel") }
            DangerButton("Remove") { onRemove(o) }
        } else {
            IconButton(onClick = { confirm = true }) { Icon(IvanIcons.Delete, "Remove overview", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** The download label ("World overview · zoom 1–8"), else the file name with its zooms (an overview added by hand). */
internal fun overviewTitle(o: MapStorage.OverviewEntry): String =
    OamCatalog.WORLD_FILES.firstOrNull { (file, _) -> catalogKey(file.removeSuffix(".zip")) == catalogKey(o.name) }?.second
        ?: "${catalogKey(o.name).replace('_', ' ')} · zoom ${o.minZoom}–${o.maxZoom}"

// ---------------------------------------------------------------- display

/**
 * How the map and the riding screen look, what the rider changes on tour first: "View & light", "While riding",
 * "On the map", then "Set up once" (sizes, POI, accent). Two columns when wide.
 */
@Composable
private fun DisplayPage(s: Settings, hasCompass: Boolean, onReload: () -> Unit, onBack: (() -> Unit)?) {
    PageHeader("Display", onBack)
    val view = @Composable {
        SectionTitle("View & light")
        Card {
            Segments(
                "Riding view", listOf(false, true), s.splitView, { if (it) "Split · guide + map" else "Full map" },
                note = if (s.splitView) "On a track: the guide beside the map in landscape, above it in portrait – curve, off-track " +
                    "arrow, gates, fuel, waypoints, speed and status line move into it"
                else "The map fills the screen; the cards sit on the map",
            ) { s.splitView = it }
        }
        Card {
            Segments("Day / night", NightMode.entries, s.nightMode, ::nightLabel, note = "Auto switches at sunset and sunrise") { s.nightMode = it }
            Divider()
            SettingRow("High contrast", "Stronger colors for bright sunlight", s.highContrast, IvanIcons.Contrast) { s.highContrast = it }
        }
    }
    val riding = @Composable {
        SectionTitle("While riding")
        Card {
            SettingRow("Auto-zoom", "Close when slow, wider when fast", s.autoZoom, IvanIcons.AutoZoom) { s.autoZoom = it }
            Divider()
            SettingRow(
                "Compass when standing", if (hasCompass) "Track-up also while stopped" else "This device has no compass",
                s.compassWhenStanding && hasCompass, IvanIcons.Compass, enabled = hasCompass,
            ) { s.compassWhenStanding = it }
        }
    }
    val onMap = @Composable {
        SectionTitle("On the map")
        Card {
            SettingRow("Speed", "Large, top left", s.showSpeed, IvanIcons.Speed) { s.showSpeed = it }
            Divider()
            SettingRow("Status line", "Clock, battery, altitude", s.showStatusLine, IvanIcons.Clock) { s.showStatusLine = it }
            Divider()
            SettingRow("Elevation", "Profile ahead, bottom left", s.elevationCard, IvanIcons.Chart) { s.elevationCard = it }
            Divider()
            SettingRow("Track by surface", "Paved · gravel · unpaved · trail", s.colorBySurface, IvanIcons.Layers) { s.colorBySurface = it }
        }
    }
    val setup = @Composable {
        SectionTitle("Set up once")
        Card {
            Segments("Map size", listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f), s.mapScale, ::percent) { s.mapScale = it; onReload() }
            Segments("Label size", listOf(0.85f, 1.0f, 1.2f, 1.4f), s.labelScale, ::percent) { s.labelScale = it; onReload() }
        }
        Card {
            SettingRow("Hide POI symbols", "Fuel, parking, food … – roads, barriers and names stay", s.hidePois, IvanIcons.Hidden) {
                s.hidePois = it; onReload()
            }
        }
        Card {
            Segments("Accent color", IvanAccent.available, s.accent, { it.label }, note = "Menu, buttons and the cards on the map") { s.accent = it }
        }
    }
    val gap = Arrangement.spacedBy(10.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 760.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) { view(); riding() }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) { onMap(); setup() }
            }
        } else {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = gap) { view(); riding(); onMap(); setup() }
        }
    }
}

// ---------------------------------------------------------------- about

@Composable
private fun AboutPage(onBack: (() -> Unit)?) {
    PageHeader("About", onBack)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.ivan_logo), "Ivan logo", Modifier.height(88.dp))
                    Column(Modifier.padding(start = 18.dp)) {
                        Text("Ivan – the navigator", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                        Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    "Off-road motorcycle navigation with offline maps and GPX tracks. Free software (GPL-3.0): github.com/dbuelow/ivan-navigator",
                    style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        Card {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Maps", style = MaterialTheme.typography.titleSmall)
                AboutText(
                    "Maps by OpenAndroMaps – free, made by volunteers and financed by donations. If you ride with them, " +
                        "please support the project: openandromaps.org/en/donate",
                )
                AboutText(
                    "Maps by OpenAndroMaps: CC BY-NC-ND 4.0 (creativecommons.org/licenses/by-nc-nd/4.0), " +
                        "openandromaps.org/en/license. Map data © OpenStreetMap contributors (ODbL).",
                )
                AboutText(
                    "Uses Elevate map theme by Tobias Kühn, openandromaps.org/en/legend/elevate-mountain-hike-theme – " +
                        "included unmodified and complete. Licenses: CC BY-NC-SA 4.0 (non-commercial), CC BY-ND 4.0 " +
                        "(commercial, unmodified): openandromaps.org/wp-content/users/tobias/licenses.txt",
                )
                AboutText("$OVERVIEW_CREDITS Optional, not part of Ivan – only downloaded when you choose it.")
                AboutText("Ivan is free and is never sold.")
            }
        }
        Card {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Other components", style = MaterialTheme.typography.titleSmall)
                AboutText(
                    "Map engine Mapsforge (LGPL-3.0) · Font Inter (SIL Open Font License 1.1) · Elevation data: " +
                        "Mapzen Terrain Tiles on AWS (SRTM, EU-DEM, GMTED and others)",
                )
            }
        }
    }
}

@Composable
private fun AboutText(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ---------------------------------------------------------------- modules

/**
 * Menu → Modules: one block per module. Its row is its switch – on, the feature works at once; what it needs while on
 * (start/stop, a permission, the way to its list) shows right below the row. Debug modules sit in the "Developer"
 * section, collapsed until opened.
 */
@Composable
private fun ModulesPage(ui: ModulesUi, onBack: (() -> Unit)?, onDetail: (String) -> Unit) {
    val toggle = rememberModuleToggle(ui)
    PageHeader("Modules", onBack)
    val (debug, features) = ui.all.partition { it.debug }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hint("Extra features beyond navigation. Off, a module does nothing and shows nothing.")
        for (m in features) key(m.id) { ModuleBlock(m, m in ui.enabled, ui.host, toggle, onDetail) }
        if (debug.isNotEmpty()) {
            var open by ui.developer
            DeveloperHeader(open, debug.count { it in ui.enabled }) { open = !open }
            if (open) for (m in debug) key(m.id) { ModuleBlock(m, m in ui.enabled, ui.host, toggle, onDetail) }
        }
    }
}

/** "Developer" with what it is for and how many of its modules are on; a tap opens or closes the section. */
@Composable
private fun DeveloperHeader(open: Boolean, on: Int, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = if (open) "Collapse" else "Expand", onClick = onToggle)
            .semantics { stateDescription = if (open) "expanded" else "collapsed" }
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Developer", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                developerSubtitle(on), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            IvanIcons.Chevron, null, Modifier.size(28.dp).rotate(if (open) -90f else 90f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Switching a module on or off; asks first if switching off ends something ([IvanModule.disableWarning]).
 */
@Composable
private fun rememberModuleToggle(ui: ModulesUi): (IvanModule, Boolean) -> Unit {
    var confirm by remember { mutableStateOf<Pair<IvanModule, String>?>(null) }
    confirm?.let { (m, text) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Switch off “${m.title}”?") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { confirm = null; ui.onToggle(m, false) }) { Text("Switch off") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
    return { m, want ->
        val warning = if (!want) m.disableWarning() else null
        if (warning != null) confirm = m to warning else ui.onToggle(m, want)
    }
}

/**
 * One module: its row (icon, name, what it does, switch – the whole row is the switch) and, while on, its own
 * controls below ([IvanModule.Inline]).
 */
@Composable
private fun ModuleBlock(m: IvanModule, on: Boolean, host: ModuleHost, toggle: (IvanModule, Boolean) -> Unit, onDetail: (String) -> Unit) {
    Surface(
        shape = TileShape, color = if (on) accentColors.soft else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (on) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) else tileBorder(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 76.dp)
                    .toggleable(value = on, role = Role.Switch, onValueChange = { toggle(m, it) })
                    .padding(start = 14.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconSquare(m.icon)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(m.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        m.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(checked = on, onCheckedChange = null)
            }
            if (on) {
                HorizontalDivider(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                m.Inline(host) { onDetail(m.id) }
            }
        }
    }
}

/** A module's own page (its list) – only while it is on. */
@Composable
private fun ModulePage(ui: ModulesUi, onBack: () -> Unit) {
    val m = ui.all.firstOrNull { it.id == ui.openId }
    val title = m?.detailTitle
    if (m == null || title == null || m !in ui.enabled) {
        PageHeader(m?.title ?: "Modules", onBack)
        Hint(if (m == null) "This module is not available." else "This module is off.")
        return
    }
    PageHeader(title, onBack)
    m.Detail(ui.host)
}

// ---------------------------------------------------------------- building blocks

internal fun percent(f: Float) = "${(f * 100).roundToInt()} %"

/** Day map, night map, or switched by the sun. */
internal fun nightLabel(m: NightMode) = when (m) {
    NightMode.OFF -> "Day"
    NightMode.ON -> "Night"
    NightMode.AUTO -> "Auto"
}

internal fun plural(n: Int, word: String) = "$n $word" + if (n == 1) "" else "s"
