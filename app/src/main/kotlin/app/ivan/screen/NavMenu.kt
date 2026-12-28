package app.ivan.screen

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import app.ivan.BuildConfig
import app.ivan.data.TrackData
import app.ivan.download.MapDownloads
import app.ivan.core.nav.NavState
import app.ivan.core.nav.SurfaceClass
import app.ivan.location.NavService
import app.ivan.location.Navigation
import app.ivan.map.IvanMap
import app.ivan.map.MapStorage
import app.ivan.module.launchPicker
import app.ivan.modules.Modules
import app.ivan.settings.Settings
import app.ivan.ui.MenuPage
import app.ivan.ui.MenuSheet
import app.ivan.ui.ModulesUi
import app.ivan.ui.TrackActions
import app.ivan.ui.TrackProgress
import app.ivan.ui.TrackSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Whether the ☰ menu is open, its page, the open module page and the Developer section. Saveable: options that reload the map
 * (add/remove map, map size …) recreate the activity – the menu stays open where it was.
 */
@Stable
internal class MenuState(
    open: MutableState<Boolean>, page: MutableState<MenuPage>, module: MutableState<String?>,
    /** Menu → Modules: the Developer section is expanded (collapsed at every app start). */
    val developer: MutableState<Boolean>,
) {
    var isOpen by open
        private set
    var page by page
    var openModule by module

    fun show() { page = MenuPage.ROOT; isOpen = true }
    fun close() { isOpen = false; page = MenuPage.ROOT }
}

@Composable
internal fun rememberMenuState(): MenuState {
    val open = rememberSaveable { mutableStateOf(false) }
    val page = rememberSaveable { mutableStateOf(MenuPage.ROOT) }
    val module = rememberSaveable { mutableStateOf<String?>(null) }
    val developer = rememberSaveable { mutableStateOf(false) }
    return remember { MenuState(open, page, module, developer) }
}

/** The ☰ menu wired to tracks, maps, downloads, settings and modules. */
@Composable
internal fun NavMenu(
    menu: MenuState,
    tracks: TrackController,
    camera: MapCamera,
    map: IvanMap,
    storage: MapStorage,
    settings: Settings,
    addMaps: () -> Unit,
    reload: () -> Unit,
    importGpx: (Uri) -> Unit,
    onFollow: (key: String?, reversed: Boolean) -> Unit,
    nav: NavState?,
) {
    val context = LocalContext.current
    val pickGpx = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(importGpx) }
    val pickDem = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // Some pickers don't offer lasting access – then the folder can't be used after a restart
            val ok = runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isSuccess
            if (ok) { settings.demFolder = uri; reload() }
            else Toast.makeText(context, "This folder can't be used permanently – please choose it via the system file picker", Toast.LENGTH_LONG).show()
        }
    }
    // Map list: queried from the content providers once in the background (adding or removing a map
    // recreates the screen anyway) – no "0 maps" flash when the menu opens
    val menuMaps by produceState(emptyList<MapStorage.MapEntry>()) {
        value = withContext(Dispatchers.IO) { storage.entries() }
    }
    val scope = rememberCoroutineScope()
    val downloadUi = rememberDownloadUi(storage, menuMaps, reload)
    val enabledModules by Modules.enabled.collectAsState()

    if (!menu.isOpen) return
    MenuSheet(
        page = menu.page,
        onPage = { menu.page = it },
        onDismiss = { menu.close() },
        entries = tracks.entries,
        hidden = tracks.hidden,
        activeKey = tracks.activeKey,
        activeReversed = tracks.activeReversed,
        continuing = tracks.continuing,
        tracks = TrackActions(
            onImport = { pickGpx.launchPicker(context, arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/zip", "application/octet-stream")) },
            onToggle = { keys, visible -> tracks.setVisible(keys, visible) },
            onZoomTo = { b ->
                camera.lookElsewhere()
                map.resetRotation()
                map.zoomTo(b.minLat, b.minLon, b.maxLat, b.maxLon)
                menu.close()
            },
            onDelete = { entry -> tracks.delete(entry) },
            onReverse = { onFollow(tracks.activeKey, !tracks.activeReversed) },
            continuing = { key -> Navigation.continuing(key, reversed = false).mapNotNull(tracks::nameOf) },
            onSimulate = if (BuildConfig.DEBUG) { track ->
                NavService.simulate(context, track)
                camera.resumeFollow()
                menu.close()
            } else null,
        ),
        summary = tracks.trackData?.takeIf { it.track === tracks.activeTrack }?.let { d ->
            remember(d, tracks.activeReversed) { summarize(d, tracks.activeReversed) }
        },
        // Progress only once the navigation follows this track (right after a change it still has the old one)
        progress = nav?.takeIf { tracks.activeKey != null && Navigation.followed == (tracks.activeTrack to tracks.activeReversed) }
            ?.let { n -> n.match?.let { TrackProgress(it.doneM, it.remainingM, n.nextFuel?.distanceM, n.nextFuel?.item?.name, it.distanceToTrackM.takeIf { _ -> it.offTrack }) } },
        maps = menuMaps,
        onAddMaps = addMaps,
        onRemoveMap = { entry ->
            scope.launch {
                withContext(Dispatchers.IO) { storage.remove(entry); MapDownloads(context).forget(entry.name) }
                reload()
            }
        },
        settings = settings,
        onReload = reload,
        onPickDem = { pickDem.launchPicker(context, null) },
        downloads = downloadUi,
        modules = ModulesUi(
            all = Modules.all,
            enabled = enabledModules,
            host = Modules.host,
            openId = menu.openModule,
            onOpen = { menu.openModule = it },
            onToggle = { m, on -> Modules.setEnabled(m, on) },
            developer = menu.developer,
        ),
    )
}

/** Figures of the followed track for the start page (direction of travel for the elevation chart). */
internal fun summarize(d: TrackData, reversed: Boolean): TrackSummary {
    val surface = d.surface?.let { s ->
        // Shares of the known surface (the unknown rest says nothing), tiny shares left out
        val known = s.summaryKm.filterKeys { it != SurfaceClass.UNKNOWN }
        val total = known.values.sum()
        if (total <= 0.0) emptyList()
        else SurfaceClass.entries.mapNotNull { c -> known[c]?.let { c to it / total }?.takeIf { it.second >= 0.01 } }
    }
    val e = d.elevation
    val profile = e?.elevations?.let { all ->
        val n = minOf(48, all.size)
        List(n) { i -> all[(i.toLong() * (all.size - 1) / (n - 1).coerceAtLeast(1)).toInt()] }.let { if (reversed) it.reversed() else it }
    }
    return TrackSummary(
        surface = surface,
        // The profile only holds plausible elevations; finite here also keeps the tile's rounding safe
        upM = e?.let { if (reversed) it.totalDownM else it.totalUpM }?.takeIf { it.isFinite() },
        downM = e?.let { if (reversed) it.totalUpM else it.totalDownM }?.takeIf { it.isFinite() },
        maxM = e?.maxM?.takeIf { it.isFinite() },
        profile = profile,
        fuelCount = d.fuel.size,
        obstacles = d.surface?.obstacles?.onTrack?.groupingBy { it.item.kind }?.eachCount(),
        mapShare = d.mapShare,
    )
}
