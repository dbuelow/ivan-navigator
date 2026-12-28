package app.ivan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ivan.core.download.DemTiles
import app.ivan.core.download.OamCatalog
import app.ivan.download.catalogKey
import app.ivan.map.MapStorage
import app.ivan.map.TerrainUsage
import app.ivan.module.ui.Card
import app.ivan.module.ui.DangerButton
import app.ivan.module.ui.Hint
import app.ivan.module.ui.IvanIcons
import app.ivan.module.ui.PageHeader
import app.ivan.module.ui.SectionTitle
import app.ivan.module.ui.fileSize
import app.ivan.settings.Settings

@Composable
internal fun MapsPage(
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
                    u.needed -> "${plural(u.have, "tile")} · ${fileSize(u.bytes)}"
                    else -> "${u.have} of ${u.needed} tiles · ${fileSize(u.bytes)}"
                },
                style = MaterialTheme.typography.bodySmall, color = note, modifier = Modifier.padding(start = 8.dp, end = 8.dp),
            )
        }
        if (usage.unused.isNotEmpty()) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Not used by any map", style = MaterialTheme.typography.bodyMedium)
                Text("${plural(usage.unused.size, "tile")} · ${fileSize(usage.unused.values.sum())}", style = MaterialTheme.typography.bodySmall, color = note)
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
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // On a phone, or with a large font, [extra] would leave the name no room ("Neth…"): it goes below
        val below = maxWidth / LocalDensity.current.fontScale < MAP_ROW_WIDE
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(IvanIcons.Map, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(
                    mapTitle(map),
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(fileSize(map.sizeBytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Moved left by its own padding, so that it starts where the name does
                if (below && !confirm) Box(Modifier.offset(x = (-10).dp)) { extra() }
            }
            if (confirm) {
                TextButton(onClick = { confirm = false }) { Text("Cancel") }
                DangerButton("Remove") { onRemove(map) }
            } else {
                if (!below) extra()
                IconButton(onClick = { confirm = true }) { Icon(IvanIcons.Delete, "Remove map", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

/** A map row at least this wide (at normal font size) has its terrain button beside the name. */
private val MAP_ROW_WIDE = 440.dp

@Composable
private fun OverviewRow(o: MapStorage.OverviewEntry, inUse: Boolean, onRemove: (MapStorage.OverviewEntry) -> Unit) {
    var confirm by remember(o.name) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(IvanIcons.Map, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(overviewTitle(o), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${fileSize(o.sizeBytes)} · " + if (inUse) "in use" else "not used (another one goes further in)",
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
