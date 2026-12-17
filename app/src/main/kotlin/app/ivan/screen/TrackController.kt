package app.ivan.screen

import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.Waypoint
import app.ivan.core.nav.NavState
import app.ivan.core.ridelog.RideLogFormat
import app.ivan.data.TrackData
import app.ivan.data.TrackDataLoader
import app.ivan.gpx.GpxRepository
import app.ivan.location.Navigation
import app.ivan.map.IvanMap
import app.ivan.map.MapLook
import app.ivan.map.TracksLayer
import app.ivan.settings.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The imported GPX files, which tracks are hidden, and the followed (active) track with its map data. */
@Stable
internal class TrackController(private val repo: GpxRepository) {
    var entries by mutableStateOf<List<GpxRepository.Entry>>(emptyList())
        private set
    var hidden by mutableStateOf(repo.hiddenKeys())
        private set
    var activeKey by mutableStateOf(repo.activeKey)
        private set
    var activeReversed by mutableStateOf(repo.activeReversed)
        private set
    /** Map/terrain data along the active track (fuel, surface, obstacles, elevation); null while it is analysed. */
    var trackData by mutableStateOf<TrackData?>(null)
        internal set

    val activeEntry: GpxRepository.Entry? by derivedStateOf {
        entries.firstOrNull { e -> e.gpx.tracks.indices.any { e.trackKey(it) == activeKey } }
    }
    val activeIndex: Int? by derivedStateOf {
        activeEntry?.let { e -> e.gpx.tracks.indices.first { e.trackKey(it) == activeKey } }
    }
    val activeTrack: Track? by derivedStateOf { activeIndex?.let { activeEntry?.gpx?.tracks?.get(it) } }

    /** At the end of a stage: key and track of the next one in the same file (ACT days, TET sections). */
    val nextStage: Pair<String, Track>? by derivedStateOf {
        val e = activeEntry ?: return@derivedStateOf null
        val i = activeIndex ?: return@derivedStateOf null
        val n = if (activeReversed) i - 1 else i + 1
        e.gpx.tracks.getOrNull(n)?.let { e.trackKey(n) to it }
    }

    /** Re-read the GPX files from disk (unchanged ones are kept, see [GpxRepository.loadAll]). */
    suspend fun reload() {
        val known = entries
        entries = withContext(Dispatchers.IO) { repo.loadAll(known) }
    }

    /** Follow a track (null = stop following). */
    fun follow(key: String?, reversed: Boolean = false) {
        activeKey = key; repo.activeKey = key
        activeReversed = reversed; repo.activeReversed = reversed
    }

    /** A replay is about to follow a ride's track: the track followed now is kept (once per replay) for [restoreAfterReplay]. */
    fun keepForReplay() {
        if (repo.beforeReplay == null) repo.beforeReplay = activeKey to activeReversed
    }

    /**
     * No replay runs (it ended, or Ivan died during one and started again): the track followed before it is followed
     * again through [follow] (the screen's follow, which also tells the navigation). Nothing kept = nothing happens.
     */
    fun restoreAfterReplay(follow: (key: String?, reversed: Boolean) -> Unit = ::follow) {
        val (key, reversed) = repo.beforeReplay ?: return
        repo.beforeReplay = null
        follow(key, reversed)
    }

    fun setVisible(keys: List<String>, visible: Boolean) {
        hidden = if (visible) hidden - keys.toSet() else hidden + keys
        repo.setHidden(hidden)
    }

    fun delete(entry: GpxRepository.Entry) {
        repo.delete(entry)
        entries = entries - entry
        hidden = repo.hiddenKeys()
        activeKey = repo.activeKey
    }

    /** Key of the track with this ride-log fingerprint, if it is in the list. */
    suspend fun keyOf(fingerprint: String): String? = withContext(Dispatchers.Default) {
        entries.firstNotNullOfOrNull { e ->
            e.gpx.tracks.indices.firstOrNull { RideLogFormat.fingerprint(e.gpx.tracks[it]) == fingerprint }?.let(e::trackKey)
        }
    }

    /** Adds a GPX file from Ivan's own storage to the list. */
    suspend fun add(file: java.io.File) {
        withContext(Dispatchers.IO) { repo.importFile(file) }
        reload()
    }

    /** Imports a GPX/ZIP file; returns the new entries. */
    suspend fun import(uri: Uri): Result<List<GpxRepository.Entry>> =
        withContext(Dispatchers.IO) { runCatching { repo.import(uri) } }.onSuccess {
            // Re-read from disk: the activity may have been recreated while the file picker was open,
            // and an initial load still running must not hide the new file
            reload()
        }
}

/**
 * Import with feedback: on success the map shows the new tracks, otherwise a message says why not.
 * [onShown] is called before the map moves to them (pauses follow mode).
 */
@Composable
internal fun rememberGpxImport(tracks: TrackController, map: IvanMap, onShown: () -> Unit): (Uri) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return { uri ->
        scope.launch {
            tracks.import(uri).onSuccess { list ->
                onShown()
                list.mapNotNull { it.gpx.boundingBox }.reduceOrNull { a, b -> a.union(b) }?.let {
                    map.resetRotation(); map.zoomTo(it.minLat, it.minLon, it.maxLat, it.maxLon)
                }
                Toast.makeText(context, "Imported: ${list.joinToString { it.title }}", Toast.LENGTH_SHORT).show()
            }.onFailure { e ->
                Log.w("Ivan", "GPX import failed: $uri", e)
                Toast.makeText(context, "No valid GPX file: ${e.message?.take(80) ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            }
        }
    }
}

/**
 * What the map shows: the visible tracks – the followed one always – with stable colors (by file and track index),
 * and the waypoints of files with a visible track (or with no tracks at all: a waypoint-only file).
 */
internal fun mapContent(entries: List<GpxRepository.Entry>, hidden: Set<String>, activeKey: String?): Pair<List<TracksLayer.Item>, List<Waypoint>> {
    fun shown(e: GpxRepository.Entry, i: Int) = e.trackKey(i).let { it !in hidden || it == activeKey }
    val items = entries.flatMapIndexed { fi, e ->
        e.gpx.tracks.mapIndexedNotNull { ti, t -> if (shown(e, ti)) TracksLayer.Item(e.trackKey(ti), t, TracksLayer.colorFor(fi, ti)) else null }
    }
    val waypoints = entries.filter { e -> e.gpx.tracks.isEmpty() || e.gpx.tracks.indices.any { shown(e, it) } }.flatMap { it.gpx.waypoints }
    return items to waypoints
}

/** Keeps map layers and the navigation engine in line with the tracks, and loads the active track's map data. [paused]: map covered. */
@Composable
internal fun TrackSync(tracks: TrackController, map: IvanMap, look: MapLook, settings: Settings, nav: NavState?, paused: Boolean) {
    LaunchedEffect(Unit) { tracks.reload() }

    val entries = tracks.entries
    val hidden = tracks.hidden
    val activeKey = tracks.activeKey
    val activeReversed = tracks.activeReversed
    val activeTrack = tracks.activeTrack

    // Map layers: visible tracks with stable colors, active track, waypoints of visible files
    LaunchedEffect(entries, hidden, activeKey, activeReversed) {
        val (items, waypoints) = mapContent(entries, hidden, activeKey)
        map.tracks.setTracks(items, activeKey, activeReversed, waypoints)
    }
    // Navigation engine (runs in the service): set the followed track in the background
    LaunchedEffect(activeTrack, activeReversed) {
        withContext(Dispatchers.Default) { Navigation.setTrack(activeTrack, activeReversed, tracks.activeEntry?.gpx?.waypoints.orEmpty()) }
    }
    // Map/terrain data along the active track: fuel stations, surface, obstacles, elevation.
    // Once per track – it doesn't depend on the direction, so "Reverse" keeps it.
    LaunchedEffect(activeTrack) {
        if (tracks.trackData?.track !== activeTrack) tracks.trackData = null
        val t = activeTrack ?: return@LaunchedEffect
        if (tracks.trackData != null) return@LaunchedEffect
        val data = withContext(Dispatchers.IO) {
            TrackDataLoader.load(t, map.dataStore, look.dem, ensureActive = { ensureActive() })
        }
        withContext(Dispatchers.Default) { Navigation.setTrackData(t, data.fuel, data.surface, data.elevation) }
        tracks.trackData = data
    }
    LaunchedEffect(tracks.trackData, settings.colorBySurface) {
        val s = tracks.trackData?.surface
        map.tracks.setTrackData(if (settings.colorBySurface) s?.runs else null, s?.obstacles?.onTrack?.map { it.item }.orEmpty())
    }
    // Progress along the track and the off-track line – from the shown position (held while standing), not the raw fix.
    // Not while the map is covered (menu): brought up to date when it shows again
    LaunchedEffect(nav?.match, activeKey, paused) {
        if (paused) return@LaunchedEffect
        val match = nav?.match
        map.tracks.setProgress(match?.alongM)
        val shown = nav?.display
        if (match != null && match.offTrack && shown != null) map.tracks.setOffTrackLine(shown.lat, shown.lon, match.nearestLat, match.nearestLon)
        else map.tracks.clearOffTrackLine()
    }
}
