package app.ivan.screen

import android.app.Activity
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import app.ivan.core.isNight
import app.ivan.data.TrackDataCache
import app.ivan.gpx.GpxRepository
import app.ivan.location.LocationHub
import app.ivan.map.IvanMap
import app.ivan.map.MapLook
import app.ivan.map.MapStorage
import app.ivan.map.Terrain
import app.ivan.map.ThemeLoader
import app.ivan.module.launchPicker
import app.ivan.module.StatusChip
import app.ivan.module.ui.IvanDarkTheme
import app.ivan.modules.Modules
import app.ivan.settings.NightMode
import app.ivan.settings.Settings
import app.ivan.ui.SafetyNotice
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [open] on the IO dispatcher. Cancelled meanwhile (screen gone), nobody gets the result: it is closed here. */
internal suspend fun <T : Closeable> openOffMain(open: () -> T): T {
    var opened: T? = null
    try {
        return withContext(Dispatchers.IO) { open().also { opened = it } }
    } catch (e: CancellationException) {
        opened?.close()
        throw e
    }
}

/** Opens the map files; without any map it shows the welcome screen, otherwise the navigation screen. */
@Composable
internal fun MapScreen(incomingGpx: MutableState<Uri?>) {
    val context = LocalContext.current
    val storage = remember { MapStorage(context) }

    // Open the map files in the background (several GB, header reading takes a moment)
    var maps by remember { mutableStateOf<MapStorage.OpenMaps?>(null) }
    LaunchedEffect(Unit) { maps = openOffMain { storage.openAll() } }
    DisposableEffect(maps) { val m = maps; onDispose { m?.close() } }

    val scope = rememberCoroutineScope()
    // Add maps, then recreate the activity so the map is reloaded
    val pickMaps = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            // Opens every file: with a cloud provider that can take long
            val (ok, bad) = withContext(Dispatchers.IO) { storage.add(uris) }
            if (bad.isNotEmpty()) Toast.makeText(context, "Not usable as map (no Mapsforge file or no lasting access): ${bad.joinToString()}", Toast.LENGTH_LONG).show()
            if (ok.isNotEmpty()) (context as Activity).recreate()
        }
    }
    val addMaps: () -> Unit = { pickMaps.launchPicker(context, arrayOf("application/octet-stream", "*/*")) }

    val m = maps
    when {
        m == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Loading maps …", fontSize = 20.sp) }
        m.stores.isEmpty() -> {
            val ui = rememberDownloadUi(storage, emptyList()) { (context as Activity).recreate() }
            val settings = remember { Settings(context) }
            IvanDarkTheme(highContrast = settings.highContrast, accent = settings.accent) { WelcomeScreen(addMaps, ui) }
        }
        else -> NavigationScreen(m, storage, addMaps, incomingGpx)
    }
    val settings = remember { Settings(context) }
    if (m != null && !settings.safetyNoticeSeen) SafetyNotice { settings.safetyNoticeSeen = true }
}

/**
 * The map with everything on it. Composes the parts: camera ([MapCamera]), tracks ([TrackController]),
 * GPS ([GpsStatus]), modules, overlays, dialogs and the menu – each in its own file.
 */
@Composable
private fun NavigationScreen(maps: MapStorage.OpenMaps, storage: MapStorage, addMaps: () -> Unit, incomingGpx: MutableState<Uri?>) {
    val context = LocalContext.current
    val activity = context as Activity
    val settings = remember { Settings(context) }
    val look = remember { MapLook(settings.mapScale, settings.labelScale, Terrain.folder(context, settings.demFolder), settings.hidePois) }
    val map = remember(maps) { IvanMap(context, maps.stores, ThemeLoader.load(context), look, maps.overview) }
    // Start-up time to the first map tile ("Fully drawn" in logcat, TotalTime of `am start -W` stays the first frame)
    LaunchedEffect(map) { map.firstTile.await(); activity.reportFullyDrawn() }
    DisposableEffect(map) {
        onDispose {
            map.center.let { settings.saveLastPosition(it.latitude, it.longitude, map.zoomLevel) }
            map.destroy()
        }
    }
    val reload = { activity.recreate() }

    val camera = remember(map) { MapCamera(context, map) }
    val tracks = remember { TrackController(GpxRepository(context)) }
    val dock = remember { DockState() }
    val dialogs = remember { MapDialogs() }
    val menu = rememberMenuState()
    val nav by LocationHub.state.collectAsState()
    val simulating by LocationHub.simulating.collectAsState()

    /** Follow a track (null = stop); following one also brings the map back to the position. */
    fun follow(key: String?, reversed: Boolean) {
        tracks.follow(key, reversed)
        if (key != null) camera.resumeFollow()
    }

    // The menu covers the whole map: no map work behind it (the navigation itself keeps running in the service)
    val mapCovered = menu.isOpen
    MapCameraEffects(camera, map, settings, paused = mapCovered)
    val sources = remember(maps) {
        TrackDataCache.sourcesKey(maps.stores, settings.demFolder?.toString() ?: Terrain.downloaded(context).values.sortedBy { it.name }.joinToString(",") { "${it.name}:${it.length()}" })
    }
    TrackSync(tracks, map, look, sources, settings, nav, paused = mapCovered)
    val moduleChips = moduleSync(map, tracks, ::follow)
    val gps = rememberGpsStatus(map, camera, tracksNeedGps = tracks.activeKey != null || tracks.anyShown)
    NightModeSync(map, settings, gps)

    val importGpx = rememberGpxImport(tracks, map) { camera.follow = false }
    LaunchedEffect(incomingGpx.value) {
        incomingGpx.value?.let { importGpx(it); incomingGpx.value = null }
    }

    IvanDarkTheme(highContrast = settings.highContrast, accent = settings.accent) {
        MapOverlays(
            map, nav, gps, settings, camera, tracks, dock, moduleChips, simulating,
            onMenu = { menu.show() },
            onFollow = ::follow,
        )
        MapDialogsHost(dialogs, map, dock, nav, tracks)
        NavMenu(menu, tracks, camera, map, storage, settings, addMaps, reload, importGpx, onFollow = ::follow, nav = nav)
    }
}

/** Modules on the map: their overlays, redraw requests, tracks they add, replayed rides. Returns their markers beside the clock. */
@Composable
private fun moduleSync(map: IvanMap, tracks: TrackController, follow: (key: String?, reversed: Boolean) -> Unit): List<StatusChip> {
    val enabled by Modules.enabled.collectAsState()
    LaunchedEffect(enabled) { map.tracks.setOverlays(enabled.mapNotNull { it.mapOverlay }) }
    DisposableEffect(map) {
        Modules.host.mapRedraw = { map.tracks.requestRedraw() }
        onDispose { Modules.host.mapRedraw = null }
    }
    val tracksAdded by Modules.host.tracksChanged.collectAsState()
    LaunchedEffect(tracksAdded) { if (tracksAdded > 0) tracks.reload() }
    ReplaySync(tracks, follow)
    val chips by Modules.statusChips.collectAsState(emptyList())
    return chips
}

/**
 * A replayed ride (ride log) follows the tracks that were followed on the road – taken from the track list
 * by their coordinates, or added from the log's copy. Afterwards the track followed before comes back – also at the
 * next start when Ivan died during the replay (no replay runs then, so the effect below restores it).
 */
@Composable
private fun ReplaySync(tracks: TrackController, follow: (key: String?, reversed: Boolean) -> Unit) {
    val context = LocalContext.current
    val host = Modules.host
    val request by host.followRequest.collectAsState()
    val replaying by LocationHub.replayingRide.collectAsState()
    LaunchedEffect(request) {
        val req = request ?: return@LaunchedEffect
        val step = req.step
        if (!replaying) return@LaunchedEffect
        tracks.keepForReplay()
        val fp = step.fingerprint
        if (fp == null) { follow(null, false); return@LaunchedEffect }
        var key = tracks.keyOf(fp)
        val gpx = step.gpx
        if (key == null && gpx != null && gpx.isFile) {
            runCatching { tracks.add(gpx) }.onFailure { Log.w("Ivan", "replay: adding track copy failed", it) }
            key = tracks.keyOf(fp)
        }
        if (key != null) follow(key, step.reversed)
        else {
            req.missing = true
            Toast.makeText(context, "Replay: the track of this ride is missing", Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(replaying) {
        if (replaying) return@LaunchedEffect
        host.replayEnded()
        tracks.restoreAfterReplay(follow)
    }
}

/** Night mode (on/off/automatic by sunrise-sunset at the current position) and high contrast – without recomposing the screen. */
@Composable
private fun NightModeSync(map: IvanMap, settings: Settings, gps: GpsStatus) {
    LaunchedEffect(map) {
        snapshotFlow {
            val night = when (settings.nightMode) {
                NightMode.ON -> true
                NightMode.OFF -> false
                NightMode.AUTO -> {
                    val now = gps.nowMs // re-checked every second
                    val fix = LocationHub.state.value?.fix
                    val (lat, lon) = fix?.let { it.lat to it.lon } ?: map.center.let { it.latitude to it.longitude }
                    isNight(lat, lon, now)
                }
            }
            night to settings.highContrast
        }.distinctUntilChanged().collect { (night, contrast) -> map.setLook(night, contrast) }
    }
}
