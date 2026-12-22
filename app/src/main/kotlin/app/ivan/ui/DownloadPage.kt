package app.ivan.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import app.ivan.core.download.CatalogMap
import app.ivan.core.download.DemTiles
import app.ivan.core.download.OamCatalog
import app.ivan.download.DownloadJob
import app.ivan.download.DownloadRequest
import app.ivan.download.MapDownloads
import app.ivan.download.Phase
import app.ivan.map.MapStorage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Catalog folders loaded from the server – kept while the map screen lives. Loads run in [scope] (the map
 * screen's), not in the page's: leaving the page must not leave a folder "loading" for good.
 */
class CatalogState(
    private val scope: CoroutineScope,
    private val fetch: (folder: String) -> List<CatalogMap> = MapDownloads::fetchGroup,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    sealed class Group {
        data object Loading : Group()
        data class Loaded(val maps: List<CatalogMap>) : Group()
        data class Failed(val message: String) : Group()
    }
    val groups = mutableStateMapOf<String, Group>()
    /** Result of "Check for updates": newer maps found, the regions that couldn't be checked, and why. */
    data class UpdateCheck(val updates: Int, val failedRegions: List<String> = emptyList(), val error: String? = null)

    /** Result of the last "Check for updates" (null = not checked yet). */
    var lastCheck by mutableStateOf<UpdateCheck?>(null)
        private set
    /** "Check for updates" is running. */
    var checking by mutableStateOf(false)
        private set

    /** Loads a folder unless it is loaded or loading. */
    fun load(folder: String) {
        val g = groups[folder]
        if (g is Group.Loaded || g is Group.Loading) return
        groups[folder] = Group.Loading
        scope.launch {
            try {
                groups[folder] = withContext(io) {
                    runCatching { Group.Loaded(fetch(folder)) }.getOrElse { Group.Failed(connectionError(it)) }
                }
            } finally {
                // Cancelled before it finished: back to "not loaded", so it is loaded again when opened
                if (groups[folder] == Group.Loading) groups.remove(folder)
            }
        }
    }

    fun retry(folder: String) {
        groups.remove(folder)
        load(folder)
    }

    /** Updates only on request: loads all folders and counts the installed maps with a newer server version. */
    fun checkUpdates(installed: Map<String, Long>) {
        if (checking) return
        checking = true
        lastCheck = null
        scope.launch {
            try {
                val results = withContext(io) {
                    OamCatalog.ALL_GROUPS.map { (f, label) ->
                        label to runCatching { fetch(f) }.onSuccess { if (it.isNotEmpty()) groups[f] = Group.Loaded(it) }
                    }
                }
                lastCheck = UpdateCheck(
                    updates = results.flatMap { it.second.getOrNull().orEmpty() }.count { isUpdate(it, installed[catalogKey(it)]) },
                    failedRegions = results.filter { it.second.isFailure }.map { it.first },
                    error = results.firstNotNullOfOrNull { it.second.exceptionOrNull() }?.let(::connectionError),
                )
            } finally {
                checking = false
            }
        }
    }
}

/** "All maps up to date" only if every region could be asked. */
internal fun updateText(c: CatalogState.UpdateCheck): String {
    val found = "${c.updates} update${if (c.updates == 1) "" else "s"} available"
    val failed = c.failedRegions
    if (failed.isEmpty()) return if (c.updates == 0) "All maps up to date" else found
    if (failed.size == OamCatalog.ALL_GROUPS.size) return "Couldn't check. ${c.error}"
    val where = if (failed.size <= 3) failed.joinToString() else "${failed.size} regions"
    return (if (c.updates == 0) "No updates found" else found) + " – couldn't check $where"
}

/** Everything the download parts of the menu need. */
class DownloadUi(
    val jobs: List<DownloadJob>,
    val catalog: CatalogState,
    /** Installed maps by catalog key (zip name without ".zip", e.g. "Slovenia") → date of the installed version. */
    val installed: Map<String, Long>,
    /** Downloaded elevation tiles (e.g. "N46E013") → bytes. */
    val terrainSizes: Map<String, Long>,
    /** Partial map downloads (catalog key → bytes loaded) – e.g. after Ivan was closed by the system. */
    val partials: Map<String, Long>,
    val onDeletePartial: (String) -> Unit,
    val onDownload: (DownloadRequest) -> Unit,
    val onCancel: (String) -> Unit,
    val onClearFinished: () -> Unit,
    val onDeleteTerrain: () -> Unit,
    /** Deletes these downloaded elevation tiles (e.g. the ones no map uses). */
    val onDeleteTerrainTiles: (Set<String>) -> Unit,
    /** Installed overview files, the one in use first. */
    val overviews: List<MapStorage.OverviewEntry> = emptyList(),
    val onRemoveOverview: (MapStorage.OverviewEntry) -> Unit = {},
) {
    val terrainTiles: Set<String> get() = terrainSizes.keys
    val terrainBytes: Long get() = terrainSizes.values.sum()
    fun job(id: String) = jobs.firstOrNull { it.id == id }
}

/** Readable reason for a failed request – most often no internet or network access blocked for Ivan. */
fun connectionError(e: Throwable): String = when (e) {
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
        "No connection to the map server. Check WLAN – and that network access is allowed for Ivan (app settings → mobile data & Wi-Fi)."
    else -> "Couldn't load: ${e.message ?: e.javaClass.simpleName}"
}

fun catalogKey(map: CatalogMap) = map.url.substringAfterLast('/').removeSuffix(".zip").removeSuffix(".mbtiles")
fun catalogKey(mapFileName: String) = mapFileName.removeSuffix(".map").removeSuffix("_oam.osm").removeSuffix(".mbtiles")

/** A server version newer than the installed one by more than a day counts as an update. */
internal fun isUpdate(map: CatalogMap, installedMs: Long?) = installedMs != null && map.modifiedMs > installedMs + 86_400_000L

/** What the overview does – shown in its download group. */
internal const val OVERVIEW_ABOUT =
    "Optional: a picture map of the world, shown instead of your maps when zoomed far out – fast, north up. " +
        "Zoom 1–8 is enough for planning; larger files stay sharp further in. Michael Bechtold / OpenAndroMaps, CC BY-SA."

/** Credits for the overview (About, Maps page). */
internal const val OVERVIEW_CREDITS =
    "Overview: OpenAndroMaps world map by Michael Bechtold, CC BY-SA (openandromaps.org/en/downloads/general-maps) · " +
        "map data © OpenStreetMap contributors (ODbL) · based on OpenAndroMaps (CC BY-NC-ND 4.0) and Elevate (CC BY-NC-SA 4.0) · " +
        "low zooms: Natural Earth, OpenTopoMap (CC BY-SA), openstreetmap.de (CC BY-SA), GIScience Heidelberg, GEBCO."

internal fun mb(bytes: Long) = if (bytes >= 1_000_000_000) String.format(Locale.US, "%.1f GB", bytes / 1e9) else "${bytes / 1_000_000} MB"

/**
 * Download page: the world overview first, then OpenAndroMaps regions by continent; search, progress, updates on
 * request. [open]: groups expanded at first (e.g. the overview, coming from its card on the welcome screen).
 */
@Composable
internal fun DownloadPage(d: DownloadUi, open: Set<String> = emptySet(), onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    // All regions collapsed at first; a folder is loaded when opened (or when searching)
    var expanded by rememberSaveable { mutableStateOf(open) }
    val catalog = d.catalog
    LaunchedEffect(expanded) { expanded.forEach(catalog::load) }
    // Searching looks through all regions, so their lists are loaded then
    LaunchedEffect(query.isNotBlank()) { if (query.isNotBlank()) OamCatalog.ALL_GROUPS.forEach { catalog.load(it.first) } }

    PageHeader("Download maps", onBack)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hint("Maps by OpenAndroMaps (CC BY-NC-ND 4.0) – free for non-commercial use and financed by donations: openandromaps.org. Map data © OpenStreetMap contributors. Downloads continue in the background.")

        JobsCard(d)
        PartialsCard(d)

        // Nothing installed yet (welcome screen): nothing to update
        if (d.installed.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                enabled = !catalog.checking,
                onClick = { catalog.checkUpdates(d.installed) },
            ) { Text(if (catalog.checking) "Checking …" else "Check for updates") }
            d.catalog.lastCheck?.let { c ->
                Text(
                    updateText(c), style = MaterialTheme.typography.bodyMedium,
                    color = if (c.failedRegions.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }

        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            label = { Text("Search region") }, modifier = Modifier.fillMaxWidth(),
        )

        for ((folder, label) in OamCatalog.ALL_GROUPS) {
            val open = folder in expanded || query.isNotBlank() && d.catalog.groups[folder] is CatalogState.Group.Loaded
            val group = d.catalog.groups[folder]
            val maps = (group as? CatalogState.Group.Loaded)?.maps.orEmpty()
                .filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
            if (query.isNotBlank() && maps.isEmpty()) continue
            Card {
                Row(
                    Modifier.fillMaxWidth().clickable { expanded = if (folder in expanded) expanded - folder else expanded + folder }
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    when (group) {
                        is CatalogState.Group.Loaded -> Text("${group.maps.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        is CatalogState.Group.Loading -> Text("loading …", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else -> Unit
                    }
                    Icon(IvanIcons.Chevron, null, Modifier.padding(start = 8.dp).rotate(if (open) 90f else 0f))
                }
                if (open) {
                    if (group is CatalogState.Group.Failed) {
                        val context = LocalContext.current
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(group.message, color = MaterialTheme.colorScheme.error)
                            Row {
                                TextButton(onClick = { catalog.retry(folder) }) { Text("Retry") }
                                // e.g. LineageOS: per-app "Network access" switch in the app info
                                TextButton(onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                                        )
                                    }
                                }) { Text("App settings") }
                            }
                        }
                    }
                    if (folder == OamCatalog.WORLD) {
                        Divider()
                        Text(
                            OVERVIEW_ABOUT, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    maps.forEach { m ->
                        Divider()
                        CatalogRow(m, d)
                    }
                }
            }
        }
        Hint("Elevation data for hillshading and profiles: Maps & terrain → per map.")
    }
}

@Composable
private fun CatalogRow(m: CatalogMap, d: DownloadUi) {
    val job = d.job("map:" + m.url)
    val installedMs = d.installed[catalogKey(m)]
    val partial = d.partials[catalogKey(m)]
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(m.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (m.url.endsWith("/" + OamCatalog.WORLD_RECOMMENDED)) {
                Text("RECOMMENDED", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
            Text(
                "${mb(m.sizeBytes)} · ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(m.modifiedMs))}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when {
            job != null && job.active -> Text(
                if (job.phase == Phase.UNPACKING) "unpacking …" else if (job.total > 0) "${job.done * 100 / job.total} %" else "queued",
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
            )
            partial != null -> FilledTonalButton(onClick = { d.onDownload(DownloadRequest.OamMap(m)) }) { Text("Resume (${mb(partial)})") }
            isUpdate(m, installedMs) -> FilledTonalButton(onClick = { d.onDownload(DownloadRequest.OamMap(m)) }) { Text("Update") }
            installedMs != null -> Text("Installed", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> FilledTonalButton(onClick = { d.onDownload(DownloadRequest.OamMap(m)) }) { Text("Download") }
        }
    }
}

/** Downloads that stopped halfway (Ivan was closed meanwhile): resume via the region, or delete here. */
@Composable
private fun PartialsCard(d: DownloadUi) {
    val stray = d.partials.filterKeys { key -> d.jobs.none { it.active && it.id.substringAfterLast('/').let { n -> n == "$key.zip" || n == "$key.mbtiles" } } }
    if (stray.isEmpty()) return
    Card {
        Text(
            "Incomplete downloads – tap Resume at the region to continue",
            style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, top = 10.dp, end = 16.dp),
        )
        stray.forEach { (key, bytes) ->
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${key.replace('_', ' ')} · ${mb(bytes)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { d.onDeletePartial(key) }) { Text("Delete") }
            }
        }
    }
}

/** Running/finished downloads with progress and cancel. */
@Composable
internal fun JobsCard(d: DownloadUi) {
    if (d.jobs.isEmpty()) return
    Card {
        d.jobs.forEachIndexed { i, job ->
            if (i > 0) Divider()
            Column(Modifier.padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(job.request.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val isTerrain = job.request is DownloadRequest.Terrain
                        Text(
                            when (job.phase) {
                                Phase.QUEUED -> "waiting"
                                Phase.DOWNLOADING -> if (isTerrain) "tile ${job.done + 1} of ${job.total}" else "${mb(job.done)} of ${mb(job.total)}"
                                Phase.UNPACKING -> "unpacking and checking …"
                                Phase.DONE -> "installed"
                                Phase.FAILED -> if (job.error == "cancelled") "cancelled" else "failed: ${job.error}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (job.phase == Phase.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (job.active) IconButton(onClick = { d.onCancel(job.id) }) { Icon(IvanIcons.Close, "Cancel download") }
                }
                if (job.phase == Phase.DOWNLOADING && job.total > 0) {
                    LinearProgressIndicator(
                        progress = { (job.done.toFloat() / job.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, end = 10.dp),
                    )
                } else if (job.phase == Phase.UNPACKING || job.phase == Phase.QUEUED) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp, end = 10.dp))
                }
            }
        }
        if (d.jobs.none { it.active }) {
            TextButton(onClick = d.onClearFinished, modifier = Modifier.padding(start = 6.dp)) { Text("Clear list") }
        }
    }
}

/** Elevation download for one installed map (shown in its row on the Maps page). */
@Composable
internal fun TerrainAction(map: MapStorage.MapEntry, d: DownloadUi) {
    val b = map.bounds ?: return
    val tiles = DemTiles.tilesFor(b[0], b[1], b[2], b[3])
    if (tiles.isEmpty()) return
    val name = catalogKey(map.name).replace('_', ' ')
    val job = d.job("dem:$name")
    val missing = tiles.count { it !in d.terrainTiles }
    when {
        job != null && job.active -> Text(
            if (job.total > 0) "${job.done}/${job.total}" else "…",
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 8.dp),
        )
        missing == 0 -> Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(IvanIcons.Terrain, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(4.dp))
            Text("Terrain ✓", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        }
        else -> TextButton(onClick = { d.onDownload(DownloadRequest.Terrain(name, tiles)) }) {
            Icon(IvanIcons.Terrain, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
            Text("Terrain · ${mb(missing * 9_000_000L)}")
        }
    }
}
