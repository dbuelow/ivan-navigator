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
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
 * Portrait: a sheet from the bottom. Landscape (bike mount): a panel on the left – the map and the navigation card
 * stay visible, the start page in two columns.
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
    val parent = { p: MenuPage -> when (p) { MenuPage.DOWNLOAD -> MenuPage.MAPS; MenuPage.MODULE -> MenuPage.MODULES; else -> MenuPage.ROOT } }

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
                        stopped = stopped, onStopped = { stopped = it },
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
    val window = LocalWindowInfo.current.containerSize
    if (window.width > window.height) {
        // Landscape: panel on the left; Back goes up one page, on the start page it closes the menu
        BackHandler { if (page == MenuPage.ROOT) onDismiss() else onPage(parent(page)) }
        val screenDp = with(LocalDensity.current) { window.width.toDp() }
        val width = (screenDp * 0.64f).coerceIn(420.dp, 680.dp).coerceAtMost(screenDp)
        SidePanel(width, onDismiss) { pages(width >= 540.dp) }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline) },
        ) {
            // Back on a sub-page returns to the page above instead of closing the menu
            BackHandler(enabled = page != MenuPage.ROOT) { onPage(parent(page)) }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) { pages(false) }
        }
    }
}

/** The track whose following was just stopped – for "Undo". */
class StoppedTrack(val key: String, val reversed: Boolean, val name: String)

private const val UNDO_MS = 8_000L

/** Landscape menu: full height on the left, the map stays visible on the right (a tap there closes the menu). */
@Composable
private fun SidePanel(width: Dp, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val shown = remember { MutableTransitionState(false) }.apply { targetState = true }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(shown, enter = fadeIn(tween(200))) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
            )
        }
        AnimatedVisibility(shown, enter = slideInHorizontally(tween(240)) { -it }) {
            Surface(
                Modifier.fillMaxHeight().width(width),
                shape = RoundedCornerShape(topEnd = 30.dp, bottomEnd = 30.dp),
                color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Column(
                    Modifier.fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
                        .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 12.dp),
                ) { content() }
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

@Composable
private fun ModulesPage(ui: ModulesUi, onBack: () -> Unit, onOpen: (String) -> Unit) {
    var confirm by remember { mutableStateOf<Pair<IvanModule, String>?>(null) }
    PageHeader("Modules", onBack)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hint("Extra features beyond navigation. A module that is off does nothing and shows nothing.")
        val (debug, features) = ui.all.partition { it.debug }
        for (m in features) ModuleCard(m, ui, onOpen) { confirm = it }
        if (debug.isNotEmpty()) {
            SectionTitle("Debug")
            Hint("For testing and field tests – they record data for analysis and are not needed for riding.")
            for (m in debug) ModuleCard(m, ui, onOpen) { confirm = it }
        }
    }
    confirm?.let { (m, text) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Switch off “${m.title}”?") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { confirm = null; ui.onToggle(m, false) }) { Text("Switch off") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

/** One module: its switch and, while on, the way to its page. [onConfirm]: ask before switching off. */
@Composable
private fun ModuleCard(m: IvanModule, ui: ModulesUi, onOpen: (String) -> Unit, onConfirm: (Pair<IvanModule, String>) -> Unit) {
    val on = m in ui.enabled
    Card {
        ToggleRow(m.title, m.description, on) { want ->
            val warning = if (!want) m.disableWarning() else null
            if (warning != null) onConfirm(m to warning) else ui.onToggle(m, want)
        }
        if (on) {
            Divider()
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(m.id) }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(m.icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Open", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(start = 12.dp))
                Icon(IvanIcons.Chevron, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ModulePage(ui: ModulesUi, onBack: () -> Unit) {
    val m = ui.enabled.firstOrNull { it.id == ui.openId }
    PageHeader(m?.title ?: "Modules", onBack)
    // Switched off meanwhile (or unknown after an update): nothing to show
    if (m == null) { Hint("This module is switched off."); return }
    m.Page(ui.host)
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
    "auto-zoom".takeIf { s.autoZoom },
    "compass".takeIf { s.compassWhenStanding },
    "speed".takeIf { s.showSpeed },
    "status line".takeIf { s.showStatusLine },
    "elevation".takeIf { s.elevationCard },
    "overview".takeIf { s.overviewMap },
).joinToString(" · ").replaceFirstChar(Char::uppercase).ifEmpty { "Map only – nothing extra shown" }
