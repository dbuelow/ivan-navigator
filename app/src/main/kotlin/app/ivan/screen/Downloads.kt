package app.ivan.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ivan.download.DownloadHub
import app.ivan.download.DownloadService
import app.ivan.download.MapDownloads
import app.ivan.map.MapStorage
import app.ivan.map.Terrain
import app.ivan.ui.CatalogState
import app.ivan.ui.DownloadSheet
import app.ivan.ui.DownloadUi
import app.ivan.ui.catalogKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Welcome screen without any map: download one or add a map file. */
@Composable
internal fun NoMapsHint(onAddMaps: () -> Unit, downloads: DownloadUi) {
    var showDownload by rememberSaveable { mutableStateOf(false) }
    if (showDownload) DownloadSheet(downloads) { showDownload = false }
    Column(
        modifier = Modifier.safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Welcome to Ivan", style = MaterialTheme.typography.headlineMedium)
        Text("The offline map needs at least one OpenAndroMaps map. Download a region here – or add a *.map file you already have.")
        Button(onClick = { showDownload = true }, modifier = Modifier.size(width = 280.dp, height = 64.dp)) { Text("Download maps", fontSize = 20.sp) }
        OutlinedButton(onClick = onAddMaps, modifier = Modifier.size(width = 280.dp, height = 56.dp)) { Text("Add map file", fontSize = 18.sp) }
        Text(
            "Map data © OpenStreetMap contributors · Maps OpenAndroMaps (CC BY-NC-ND 4.0) · Map theme Elevate by Tobias Kühn",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * Download state and actions for the menu (and the welcome screen). A finished download reloads the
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
    val installedMaps = remember(maps) {
        val records = mapDownloads.installed().associateBy { it.fileName }
        maps.filter { it.uri == null }.associate { m ->
            catalogKey(m.name) to (records[m.name]?.modifiedMs ?: File(storage.mapsDir, m.name).lastModified())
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
        onDeleteTerrainTiles = { names ->
            scope.launch {
                withContext(Dispatchers.IO) { Terrain.downloaded(context).filterKeys { it in names }.values.forEach { it.delete() } }
                terrainVersion++
                reload()
            }
        },
    )
}
