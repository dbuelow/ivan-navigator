package app.ivan.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.ivan.download.CatalogState
import app.ivan.download.DownloadHub
import app.ivan.download.DownloadService
import app.ivan.download.MapDownloads
import app.ivan.download.catalogKey
import app.ivan.map.MapStorage
import app.ivan.map.Terrain
import app.ivan.ui.DownloadUi
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Download state and actions for the menu (and the welcome screen, WelcomeScreen.kt). A finished download reloads the
 * map screen (new map file / hillshading).
 */
@Composable
internal fun rememberDownloadUi(storage: MapStorage, maps: List<MapStorage.MapEntry>, reload: () -> Unit): DownloadUi {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val jobs by DownloadHub.jobs.collectAsState()
    val catalog = remember { CatalogState(scope) }
    val mapDownloads = remember { MapDownloads(context) }
    val installedCount by DownloadHub.installed.collectAsState()
    val installedAtStart = remember { DownloadHub.installed.value }
    // Reload once everything queued is done – not after each map (the list would jump under the finger)
    val anyActive = jobs.any { it.active }
    LaunchedEffect(installedCount, anyActive) { if (installedCount > installedAtStart && !anyActive) reload() }
    var terrainVersion by remember { mutableIntStateOf(0) }
    val terrain by produceState(emptyMap<String, Long>(), installedCount, terrainVersion) {
        value = withContext(Dispatchers.IO) { Terrain.downloaded(context).mapValues { it.value.length() } }
    }
    // Partial downloads – refreshed whenever the job list changes (cancel/finish) or something was deleted
    var partialsVersion by remember { mutableIntStateOf(0) }
    val partials by produceState(emptyMap<String, Long>(), jobs, partialsVersion) {
        value = withContext(Dispatchers.IO) {
            DownloadService.cleanUpOldPartials(context)
            DownloadService.partials(context)
        }
    }
    val overviews by produceState(emptyList<MapStorage.OverviewEntry>(), installedCount) {
        value = withContext(Dispatchers.IO) { storage.overviews() }
    }
    val installedMaps = remember(maps, overviews) {
        val records = mapDownloads.installed().associateBy { it.fileName }
        (maps.filter { it.uri == null }.map { it.name } + overviews.map { it.name }).associate { name ->
            catalogKey(name) to (records[name]?.modifiedMs ?: File(storage.mapsDir, name).lastModified())
        }
    }
    return DownloadUi(
        jobs = jobs, catalog = catalog, installed = installedMaps,
        terrainSizes = terrain,
        partials = partials,
        onDeletePartial = { key -> scope.launch { withContext(Dispatchers.IO) { DownloadService.deletePartial(context, key) }; partialsVersion++ } },
        onDownload = { DownloadService.enqueue(context, it) },
        onCancel = { DownloadService.cancel(context, it) },
        onClearFinished = { DownloadHub.clearFinished() },
        onDeleteTerrain = {
            scope.launch {
                withContext(Dispatchers.IO) { Terrain.downloadDir(context).listFiles()?.forEach { it.delete() } }
                terrainVersion++
                reload()
            }
        },
        overviews = overviews,
        onRemoveOverview = { o ->
            scope.launch {
                withContext(Dispatchers.IO) { storage.removeOverview(o); mapDownloads.forget(o.name) }
                reload()
            }
        },
        onDeleteTerrainTiles = { names ->
            scope.launch {
                withContext(Dispatchers.IO) { Terrain.downloaded(context).filterKeys { it in names }.values.forEach { it.delete() } }
                terrainVersion++
                reload()
            }
        },
    )
}
