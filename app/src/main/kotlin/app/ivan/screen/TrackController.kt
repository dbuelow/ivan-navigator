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
import app.ivan.data.TrackDataCache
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The imported GPX files, which tracks are hidden, and the track ridden on (active) with its map data. Ivan picks the
 * active track itself from the shown ones ([Navigation.selection]); [follow] sets it (Reverse, a replay).
 */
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
    /** The files have been read once – before that, [entries] is empty only because nothing was read yet. */
    var loaded by mutableStateOf(false)
        private set

    val activeEntry: GpxRepository.Entry? by derivedStateOf {
        entries.firstOrNull { e -> e.gpx.tracks.indices.any { e.trackKey(it) == activeKey } }
    }
    val activeIndex: Int? by derivedStateOf {
        activeEntry?.let { e -> e.gpx.tracks.indices.first { e.trackKey(it) == activeKey } }
    }
    val activeTrack: Track? by derivedStateOf { activeIndex?.let { activeEntry?.gpx?.tracks?.get(it) } }

    /** Names of the shown tracks that continue at the end of the active one ("continues on …"); null while unknown. */
    var continuing by mutableStateOf<List<String>?>(null)
        internal set

    /** "Now on: …" after Ivan picked another track by itself – shown on the map for a moment, then null. */
    var notice by mutableStateOf<String?>(null)
        internal set

    /** A track set from outside ([follow]) – carried out by [TrackSync] in the background. */
    internal var request by mutableStateOf<Request?>(null)
        private set

    internal class Request(val key: String?, val reversed: Boolean)

    /** Display name of a track: "file · track" for files with several tracks. */
    fun nameOf(key: String): String? {
        val e = entries.firstOrNull { e -> e.gpx.tracks.indices.any { e.trackKey(it) == key } } ?: return null
        val i = e.gpx.tracks.indices.first { e.trackKey(it) == key }
        val t = e.gpx.tracks[i]
        return if (e.gpx.tracks.size > 1) t.name else e.title
    }

    /** Track and waypoints of a key, if it is in the list. */
    internal fun resolve(key: String?): Pair<Track, List<Waypoint>>? {
        key ?: return null
        val e = entries.firstOrNull { e -> e.gpx.tracks.indices.any { e.trackKey(it) == key } } ?: return null
        return e.gpx.tracks[e.gpx.tracks.indices.first { e.trackKey(it) == key }] to e.gpx.waypoints
    }

    /** The shown tracks, for the navigation to pick from. */
    internal fun shownTracks(): List<Navigation.Shown> = entries.flatMap { e ->
        e.gpx.tracks.indices.filter { e.trackKey(it) !in hidden }.map { Navigation.Shown(e.trackKey(it), e.gpx.tracks[it], e.gpx.waypoints) }
    }

    /** The navigation's choice changed: show and remember it. */
    internal fun onSelection(s: Navigation.Selection) {
        if (s.auto && s.key != null && s.key != activeKey) notice = nameOf(s.key)?.let { "Now on: $it" }
        if (s.key != activeKey) continuing = null
        activeKey = s.key; repo.activeKey = s.key
        activeReversed = s.reversed; repo.activeReversed = s.reversed
    }

    internal fun requestDone(r: Request) { if (request === r) request = null }

    /**
     * First load: the files and – on a fresh start – the track of the last session, if it is still shown. The shown
     * tracks go to the navigation through [TrackSync] (once the files are read), not from here as well.
     */
    internal suspend fun start() {
        reload()
        // Ivan lets go of the last session's track by itself when it is far away
        if (Navigation.selection.value == null) follow(lastSessionKey(), activeReversed)
    }

    /** The last session's track to follow again – only if it is still shown (hidden, it would stay without a fix). */
    internal fun lastSessionKey(): String? = activeKey?.takeIf { it !in hidden }

    /** At least one track is shown – Ivan may pick it, so GPS keeps running in the background. */
    val anyShown: Boolean by derivedStateOf { entries.any { e -> e.gpx.tracks.indices.any { e.trackKey(it) !in hidden } } }

    /**
     * Tells the navigation which tracks are shown (indexing big tracks takes a moment: in the background). Not before
     * the files are read: a recreated screen (map reload, font size, dark mode) would let go of the track ridden on.
     */
    internal suspend fun offerShown() {
        if (!loaded) return
        val shown = shownTracks()
        withContext(Dispatchers.Default) { Navigation.setShown(shown) }
    }

    /** Hands a track set from outside to the navigation; a track no longer in the list means none. */
    internal suspend fun carryOut(r: Request) {
        val found = resolve(r.key)
        withContext(Dispatchers.Default) { Navigation.select(r.key.takeIf { found != null }, found?.first, r.reversed, found?.second.orEmpty()) }
        requestDone(r)
    }

    /** The shown tracks that continue at the end of the active one. */
    internal suspend fun updateContinuing() {
        val key = activeKey ?: run { continuing = null; return }
        val keys = withContext(Dispatchers.Default) { Navigation.continuing(key, activeReversed) }
        continuing = keys.mapNotNull(::nameOf)
    }

    /** Re-read the GPX files from disk (unchanged ones are kept, see [GpxRepository.loadAll]). */
    suspend fun reload() = reading.withLock { // one after the other: the last one has the newest list
        do {
            val before = deletions
            val known = entries
            val read = withContext(Dispatchers.IO) { repo.loadAll(known) }
            // A file deleted meanwhile may still be in what was read
            if (before == deletions) entries = read
        } while (before != deletions)
        loaded = true
    }

    private val reading = Mutex()
    /** Files deleted so far ([reload] compares). */
    private var deletions = 0

    /** Ride on a track (null = none) – Reverse, a replay, the track of the last session; Ivan goes on picking by itself. */
    fun follow(key: String?, reversed: Boolean = false) {
        // Shown at once; the navigation confirms it through [onSelection]
        if (key != activeKey) continuing = null
        activeKey = key; repo.activeKey = key
        activeReversed = reversed; repo.activeReversed = reversed
        request = Request(key, reversed)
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
        deletions++
        entries = entries - entry
        hidden = repo.hiddenKeys()
        if (activeKey?.startsWith("${entry.file.name}#") == true) follow(null)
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

/**
 * Keeps map layers and the navigation engine in line with the tracks, and loads the active track's map data.
 * [sources]: what that data is read from ([TrackDataCache.sourcesKey]); [paused]: map covered.
 */
@Composable
internal fun TrackSync(tracks: TrackController, map: IvanMap, look: MapLook, sources: String, settings: Settings, nav: NavState?, paused: Boolean) {
    LaunchedEffect(Unit) {
        tracks.start()
        Navigation.selection.collect { s -> if (s != null) tracks.onSelection(s) }
    }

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
    // The navigation (runs in the service) picks from the shown tracks; a track set from outside goes to it too
    LaunchedEffect(entries, hidden, tracks.loaded) { tracks.offerShown() }
    val request = tracks.request
    LaunchedEffect(request) { request?.let { tracks.carryOut(it) } }
    // "Continues on …" at the end of the active track
    LaunchedEffect(activeKey, activeReversed, entries, hidden) { tracks.updateContinuing() }
    // Map/terrain data along the active track: fuel stations, surface, obstacles, elevation.
    // Once per track – it doesn't depend on the direction, so "Reverse" keeps it.
    // Kept for the process (TrackDataCache): a map reload or a recreated screen doesn't analyse the same track again.
    LaunchedEffect(activeTrack) {
        if (tracks.trackData?.track !== activeTrack) tracks.trackData = null
        val t = activeTrack ?: return@LaunchedEffect
        if (tracks.trackData != null) return@LaunchedEffect
        val data = withContext(Dispatchers.Default) { TrackDataCache.get(t, sources) } ?: withContext(Dispatchers.IO) {
            TrackDataLoader.load(t, map.dataStore, look.dem, ensureActive = { ensureActive() })
        }.also { TrackDataCache.put(it, sources) }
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
