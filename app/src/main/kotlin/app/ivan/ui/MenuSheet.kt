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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import app.ivan.module.IvanModule
import app.ivan.module.ModuleHost
import app.ivan.BuildConfig
import app.ivan.R
import app.ivan.core.gpx.BoundingBox
import app.ivan.core.gpx.Track
import app.ivan.gpx.GpxRepository
import app.ivan.core.download.DemTiles
import app.ivan.map.MapStorage
import app.ivan.map.TerrainUsage
import app.ivan.settings.NightMode
import app.ivan.settings.Settings
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

/** Pages of the ☰ menu. An enum is saveable, so a map reload (activity recreate) keeps the page open. */
enum class MenuPage { ROOT, TRACKS, MAPS, DOWNLOAD, MAP_STYLE, COCKPIT, MODULES, MODULE, ABOUT }

/** The module list and the open module page ([openId]). */
class ModulesUi(
    val all: List<IvanModule>,
    val enabled: List<IvanModule>,
    val host: ModuleHost,
    val openId: String?,
    val onOpen: (String) -> Unit,
    val onToggle: (IvanModule, Boolean) -> Unit,
)

/** How far along the followed track the rider is, and the next fuel station ahead (from the navigation). */
class TrackProgress(val doneM: Double, val remainingM: Double, val nextFuelM: Double? = null, val nextFuelName: String? = null)

/** What the track page can do. */
class TrackActions(
    val onImport: () -> Unit,
    /** Show/hide tracks on the map (one track or all tracks of a file). */
    val onToggle: (keys: List<String>, visible: Boolean) -> Unit,
    val onZoomTo: (BoundingBox) -> Unit,
    val onDelete: (GpxRepository.Entry) -> Unit,
    val onFollow: (key: String?) -> Unit,
    /** Follow [key] again as before (undo of "Stop") – the menu stays open. */
    val onRestore: (key: String, reversed: Boolean) -> Unit,
    val onReverse: () -> Unit,
    /** Debug builds only: replay a track as a simulated ride. */
    val onSimulate: ((Track) -> Unit)?,
)

/**
 * The ☰ menu: a start page with the followed track, its figures, quick switches and five entries as tiles, each
 * opening a sub-page (tracks, maps & terrain, map style, cockpit, modules; "About" behind the title).
 * "Ivan Night" look: tiles of different sizes, large numbers, large touch targets (gloves).
 * It fills the whole screen in both orientations; landscape (bike mount) shows the start page in two columns.
 * ✕ on the start page or Back closes it; Back on a sub-page goes up one page.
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
    // "Stop" can be undone for a few seconds (a glove touches it easily)
    var stopped by remember { mutableStateOf<StoppedTrack?>(null) }
    LaunchedEffect(stopped) { if (stopped != null) { delay(UNDO_MS); stopped = null } }
    LaunchedEffect(activeKey) { if (activeKey != null) stopped = null }
    val context = LocalContext.current
    val hasCompass = remember { context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null }

    val pages: @Composable (wide: Boolean) -> Unit = { wide ->
        val back = { onPage(MenuPage.ROOT) }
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
                        entries, activeKey, activeReversed, tracks, summary, progress, maps, settings, hasCompass, modules, onPage, wide,
                        stopped = stopped, onStopped = { stopped = it }, onClose = onDismiss,
                    )
                    MenuPage.TRACKS -> TracksPage(entries, hidden, activeKey, tracks, back)
                    MenuPage.MAPS -> MapsPage(maps, onAddMaps, onRemoveMap, settings, onReload, onPickDem, downloads, { onPage(MenuPage.DOWNLOAD) }, back)
                    MenuPage.DOWNLOAD -> DownloadPage(downloads) { onPage(MenuPage.MAPS) }
                    MenuPage.MAP_STYLE -> MapStylePage(settings, onReload, back)
                    MenuPage.COCKPIT -> CockpitPage(settings, hasCompass, back)
                    MenuPage.MODULES -> ModulesPage(modules, back) { modules.onOpen(it); onPage(MenuPage.MODULE) }
                    MenuPage.MODULE -> ModulePage(modules) { onPage(MenuPage.MODULES) }
                    MenuPage.ABOUT -> AboutPage(back)
                }
            }
        }
    }

    // Colors: the "Ivan Night" theme around it (NavigationScreen: accent color, high contrast)
    BackHandler { if (page == MenuPage.ROOT) onDismiss() else onPage(menuParent(page)) }
    val window = LocalWindowInfo.current.containerSize
    val widthDp = with(LocalDensity.current) { window.width.toDp() }
    FullScreenMenu { pages(window.width > window.height && widthDp >= 600.dp) }
}

/** The track whose following was just stopped – for "Undo". */
class StoppedTrack(val key: String, val reversed: Boolean, val name: String)

private const val UNDO_MS = 8_000L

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
    onBack: () -> Unit,
) {
    PageHeader("Maps & terrain", onBack) {
        Button(onClick = onAddMaps) {
            Icon(IvanIcons.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text("Add map")
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MenuItem(IvanIcons.Map, "Download maps", "OpenAndroMaps regions · updates") { onDownloadPage() }
        JobsCard(downloads)
        Card {
            maps.forEachIndexed { i, map ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                MapRow(map, onRemoveMap) { TerrainAction(map, downloads) }
            }
        }
        Hint("Several maps are shown together. “Terrain” loads the elevation data of a map (hillshading, elevation profile).")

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

// ---------------------------------------------------------------- map style

@Composable
private fun MapStylePage(s: Settings, onReload: () -> Unit, onBack: () -> Unit) {
    PageHeader("Map style", onBack)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card {
            Segments("Map size", listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f), s.mapScale, ::percent) { s.mapScale = it; onReload() }
            Segments("Label size", listOf(0.85f, 1.0f, 1.2f, 1.4f), s.labelScale, ::percent) { s.labelScale = it; onReload() }
            Segments("Night mode", NightMode.entries, s.nightMode, ::nightLabel, note = "Auto switches at sunset and sunrise") { s.nightMode = it }
            Segments("Accent color", IvanAccent.available, s.accent, { it.label }, note = "Menu, buttons and the cards on the map") { s.accent = it }
            Spacer(Modifier.size(6.dp))
        }
        val toggles = listOf<@Composable (Modifier) -> Unit>(
            { m -> ToggleTile(IvanIcons.Contrast, "High contrast", "Stronger colors for bright sunlight", s.highContrast, m) { s.highContrast = it } },
            { m -> ToggleTile(IvanIcons.Layers, "Track by surface", "Paved · gravel · unpaved · trail", s.colorBySurface, m) { s.colorBySurface = it } },
            { m ->
                ToggleTile(IvanIcons.Hidden, "Hide POI symbols", "Fuel, parking, food … – roads, barriers and names stay", s.hidePois, m) {
                    s.hidePois = it; onReload()
                }
            },
        )
        TileGrid(toggles) { t, m -> t(m) }
    }
}

// ---------------------------------------------------------------- cockpit

@Composable
private fun CockpitPage(s: Settings, hasCompass: Boolean, onBack: () -> Unit) {
    PageHeader("Cockpit", onBack)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card {
            Segments(
                "Riding view", listOf(false, true), s.splitView, { if (it) "Split · guide + map" else "Full map" },
                note = if (s.splitView) "While a track is followed: the guide on the left in landscape, above the map in portrait – " +
                    "curve, off-track arrow, gates, fuel, waypoints, speed and status line move from the map into it"
                else "The map fills the screen; the cards sit on the map",
            ) { s.splitView = it }
            Spacer(Modifier.size(6.dp))
        }
        SectionTitle("While riding")
        val riding = listOf<@Composable (Modifier) -> Unit>(
            { m -> ToggleTile(IvanIcons.AutoZoom, "Auto-zoom", "Close when slow, wider when fast", s.autoZoom, m) { s.autoZoom = it } },
            { m ->
                ToggleTile(
                    IvanIcons.Compass, "Compass when standing",
                    if (hasCompass) "Track-up also while stopped" else "This device has no compass",
                    s.compassWhenStanding && hasCompass, m, enabled = hasCompass,
                ) { s.compassWhenStanding = it }
            },
        )
        TileGrid(riding) { t, m -> t(m) }
        SectionTitle("On the map")
        val shown = listOf<@Composable (Modifier) -> Unit>(
            { m -> ToggleTile(IvanIcons.Speed, "Speed", "Large, top left", s.showSpeed, m) { s.showSpeed = it } },
            { m -> ToggleTile(IvanIcons.Clock, "Status line", "Clock, battery, altitude", s.showStatusLine, m) { s.showStatusLine = it } },
            { m -> ToggleTile(IvanIcons.Chart, "Elevation", "Profile ahead, bottom left", s.elevationCard, m) { s.elevationCard = it } },
            { m -> ToggleTile(IvanIcons.Map, "Overview map", "Whole track, bottom left", s.overviewMap, m) { s.overviewMap = it } },
        )
        TileGrid(shown) { t, m -> t(m) }
    }
}

// ---------------------------------------------------------------- about

@Composable
private fun AboutPage(onBack: () -> Unit) {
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
 * Menu → Modules: one tile per module. A tap on the tile opens its page (also while off), the switch on the tile
 * switches it right there. Debug modules in their own section.
 */
@Composable
private fun ModulesPage(ui: ModulesUi, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val toggle = rememberModuleToggle(ui)
    PageHeader("Modules", onBack)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = moduleColumns(maxWidth.value)
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Hint("Extra features beyond navigation. A module that is off does nothing and shows nothing.")
            val (debug, features) = ui.all.partition { it.debug }
            ModuleGrid(features, columns, ui, toggle, onOpen)
            if (debug.isNotEmpty()) {
                // Title and hint as one text: one line on the X72 (the page fits without scrolling), wraps on phones
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)) { append("DEBUG") }
                        append("  for testing and field tests – not needed for riding")
                    },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 2.dp),
                )
                ModuleGrid(debug, columns, ui, toggle, onOpen)
            }
        }
    }
}

@Composable
private fun ModuleGrid(
    modules: List<IvanModule>, columns: Int, ui: ModulesUi, toggle: (IvanModule, Boolean) -> Unit, onOpen: (String) -> Unit,
) = TileGrid(modules, columns) { m, mod ->
    ModuleTile(m, m in ui.enabled, row = columns == 1, mod, onOpen = { if (m.hasPage) onOpen(m.id) else toggle(m, m !in ui.enabled) }) {
        toggle(m, it)
    }
}

/**
 * Switching a module on or off from a tile or its page; asks first if switching off ends something
 * ([IvanModule.disableWarning]).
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
 * One module: icon, switch, name, what it does, its state. [row]: one full-width row (narrow screens) instead of a
 * tile. The switch is its own touch target; the rest of the tile opens the page.
 */
@Composable
private fun ModuleTile(m: IvanModule, on: Boolean, row: Boolean, modifier: Modifier, onOpen: () -> Unit, onSwitch: (Boolean) -> Unit) {
    val status by m.status.collectAsState()
    val switch = @Composable {
        Box(
            Modifier.size(width = 64.dp, height = 48.dp)
                .toggleable(value = on, role = Role.Switch, onValueChange = onSwitch)
                .semantics { contentDescription = m.title },
            contentAlignment = Alignment.Center,
        ) { Switch(checked = on, onCheckedChange = null) }
    }
    val state = @Composable {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                moduleStatus(on, status), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (m.hasPage) Icon(IvanIcons.Chevron, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Tile(modifier, on = on, onClick = onOpen) {
        if (row) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconSquare(m.icon)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(m.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        m.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    state()
                }
                switch()
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                IconSquare(m.icon)
                Spacer(Modifier.weight(1f))
                switch()
            }
            Text(m.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            Text(
                m.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            Spacer(Modifier.weight(1f))
            state()
        }
    }
}

/** A module's page: its switch in the header; while off, what it does and "Switch on" instead of its content. */
@Composable
private fun ModulePage(ui: ModulesUi, onBack: () -> Unit) {
    val m = ui.all.firstOrNull { it.id == ui.openId }
    if (m == null) { PageHeader("Modules", onBack); Hint("This module is not available."); return }
    val toggle = rememberModuleToggle(ui)
    val on = m in ui.enabled
    PageHeader(m.title, onBack) {
        Box(
            Modifier.size(width = 72.dp, height = 52.dp)
                .toggleable(value = on, role = Role.Switch, onValueChange = { toggle(m, it) })
                .semantics { contentDescription = m.title },
            contentAlignment = Alignment.CenterEnd,
        ) { Switch(checked = on, onCheckedChange = null) }
    }
    if (on) { m.Page(ui.host); return }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconSquare(m.icon, 64.dp)
            Text(
                "Module is off", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp),
            )
        }
        Text(m.details, style = MaterialTheme.typography.bodyLarge)
        Button(onClick = { toggle(m, true) }, modifier = Modifier.height(56.dp)) {
            Text("Switch on", style = MaterialTheme.typography.titleMedium)
        }
        Text(
            "Off, it does nothing and shows nothing.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------- building blocks

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Segments(title: String, options: List<T>, selected: T, label: (T) -> String, note: String? = null, onSelect: (T) -> Unit) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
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
                    label = { Text(label(o), maxLines = 1, softWrap = false) },
                )
            }
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)) }
    }
}

internal fun percent(f: Float) = "${(f * 100).roundToInt()} %"

internal fun nightLabel(m: NightMode) = when (m) {
    NightMode.OFF -> "Off"
    NightMode.ON -> "On"
    NightMode.AUTO -> "Auto"
}

internal fun plural(n: Int, word: String) = "$n $word" + if (n == 1) "" else "s"

internal fun cockpitSummary(s: Settings): String = listOfNotNull(
    "split view".takeIf { s.splitView },
    "auto-zoom".takeIf { s.autoZoom },
    "compass".takeIf { s.compassWhenStanding },
    "speed".takeIf { s.showSpeed },
    "status line".takeIf { s.showStatusLine },
    "elevation".takeIf { s.elevationCard },
    "overview".takeIf { s.overviewMap },
).joinToString(" · ").replaceFirstChar(Char::uppercase).ifEmpty { "Map only – nothing extra shown" }
