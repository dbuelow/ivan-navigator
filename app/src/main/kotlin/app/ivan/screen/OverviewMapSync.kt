package app.ivan.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.ivan.core.nav.NavState
import app.ivan.map.MapStorage
import app.ivan.map.OverviewMap
import app.ivan.map.ThemeLoader
import app.ivan.map.TracksLayer
import app.ivan.settings.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mapsforge.core.model.BoundingBox

/** Overview map (option): its own map files, fitted to the active track. Null while switched off. [paused]: covered by the menu. */
@Composable
internal fun rememberOverviewMap(settings: Settings, storage: MapStorage, tracks: TrackController, nav: NavState?, paused: Boolean): OverviewMap? {
    val context = LocalContext.current
    var overview by remember { mutableStateOf<OverviewMap?>(null) }
    fun OverviewMap.close() { destroy(); (view.tag as? MapStorage.OpenMaps)?.close() }

    LaunchedEffect(settings.overviewMap) {
        if (settings.overviewMap && overview == null) {
            // Switched off again (or the screen left) while the files were opened: close them, nobody else will
            var opened: MapStorage.OpenMaps? = null
            try {
                withContext(Dispatchers.IO) { opened = storage.openAll() }
                val stores = opened!!
                overview = OverviewMap(context, stores.stores, ThemeLoader.load(context)).also { ov -> ov.view.tag = stores }
                opened = null // the overview owns them now
            } finally {
                opened?.close()
            }
        } else if (!settings.overviewMap) {
            overview?.close()
            overview = null
        }
    }
    DisposableEffect(Unit) { onDispose { overview?.close() } }

    val activeTrack = tracks.activeTrack
    LaunchedEffect(overview, activeTrack, tracks.activeKey, tracks.activeReversed) {
        val ov = overview ?: return@LaunchedEffect
        val key = tracks.activeKey
        val items = if (activeTrack != null && key != null) listOf(TracksLayer.Item(key, activeTrack, TracksLayer.colorFor(0, 0))) else emptyList()
        ov.tracks.setTracks(items, key, tracks.activeReversed, emptyList())
    }
    // Once a second is enough for the small map (5–10 Hz receivers would redraw it with every fix)
    val lastUpdate = remember { longArrayOf(0L) }
    LaunchedEffect(overview, nav, paused) {
        val ov = overview ?: return@LaunchedEffect
        if (paused) return@LaunchedEffect
        val s = nav ?: return@LaunchedEffect
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastUpdate[0] < 900L) return@LaunchedEffect
        lastUpdate[0] = now
        ov.tracks.setProgress(s.match?.alongM)
        val box = activeTrack?.boundingBox?.let { BoundingBox(it.minLat, it.minLon, it.maxLat, it.maxLon) }
        ov.update(s.display.lat, s.display.lon, s.display.headingDeg, box)
    }
    return overview
}
