package app.ivan.location

import app.ivan.core.gpx.Track
import app.ivan.core.gpx.Waypoint
import app.ivan.core.nav.ElevationProfile
import app.ivan.core.nav.FuelStation
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.NavState
import app.ivan.core.nav.NavigationEngine
import app.ivan.core.nav.TrackCandidate
import app.ivan.core.nav.TrackExtras
import app.ivan.core.nav.TrackSelector
import app.ivan.core.nav.TrackSurface
import app.ivan.modules.Modules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Process-wide navigation: NavService feeds every fix into the engine, so matching keeps running
 * while the app is not visible. It also picks the track one rides on from the shown tracks ([TrackSelector]) – the
 * UI tells it which tracks are shown and observes [selection] and [LocationHub].
 *
 * The expensive part of a track change is prepared on a background thread; only the swap happens under the lock
 * that the GPS fixes (main thread) also take – no UI stalls.
 */
object Navigation {
    private val engine = NavigationEngine()
    /** Newest track request; an older preparation that finishes late is dropped. */
    private val generation = AtomicLong()
    /** Newest list of shown tracks; an older one that finishes its indexes late is dropped. */
    private val shownGeneration = AtomicLong()
    /** Map data of the current track – applied again if it arrived before the track was swapped in. */
    @Volatile private var extras: TrackExtras? = null

    /** The track the engine follows now (null = none) and its direction. */
    @Volatile var followed: Pair<Track?, Boolean> = null to false
        private set

    /** A shown track: Ivan may pick it. */
    class Shown(val key: String, val track: Track, val waypoints: List<Waypoint>)

    /** The track ridden on (null = none); [auto]: Ivan picked it (else it was set: Reverse, a replay, the last session). */
    data class Selection(val key: String?, val reversed: Boolean, val auto: Boolean)

    private val _selection = MutableStateFlow<Selection?>(null)
    /** Null until the screen set the first one (fresh start) or Ivan picked one. */
    val selection: StateFlow<Selection?> = _selection.asStateFlow()

    private val selector = TrackSelector()
    @Volatile private var shown: Map<String, Pair<Shown, TrackCandidate>> = emptyMap()
    private val prep = Executors.newSingleThreadExecutor { Thread(it, "ivan-track").apply { isDaemon = true } }

    /**
     * The shown tracks changed. Call it on a background thread: a new track gets its index (a moment for big files).
     * A track read again (its file changed) is followed as the new object. The selected track, once hidden, is let go
     * at once (not only at the next fix – without GPS that would never come); not during a replay, which may follow a
     * hidden track. Calls may overlap (a big file still being indexed): only the newest list is taken.
     */
    fun setShown(list: List<Shown>) {
        val gen = shownGeneration.incrementAndGet()
        val old = shown
        val next = list.associate { s -> s.key to (s to (old[s.key]?.second?.takeIf { it.track === s.track } ?: TrackCandidate(s.key, s.track))) }
        val before: Map<String, Pair<Shown, TrackCandidate>>
        synchronized(this) {
            if (gen != shownGeneration.get()) return
            before = shown
            shown = next
            selector.setCandidates(next.values.map { it.second })
        }
        val sel = _selection.value ?: return
        val key = sel.key ?: return
        val now = next[key]?.first
        if (now == null) {
            if (LocationHub.replayingRide.value) return
            synchronized(this) { selector.setCurrent(null, false) }
            _selection.value = Selection(null, false, auto = true)
            setTrack(null, false, emptyList())
            return
        }
        val was = before[key]?.first ?: return
        if (now.track !== was.track) setTrack(now.track, sel.reversed, now.waypoints)
    }

    /** Ride on [key] (null = none): Reverse, a replay, the track of the last session. Call it on a background thread. */
    fun select(key: String?, track: Track?, reversed: Boolean, waypoints: List<Waypoint>) {
        synchronized(this) { selector.setCurrent(key, reversed) }
        _selection.value = Selection(key, reversed, auto = false)
        setTrack(track, reversed, waypoints)
    }

    /** The shown tracks that continue at the end of [key] ridden in [reversed] direction. */
    fun continuing(key: String, reversed: Boolean): List<String> = selector.continuing(key, reversed)

    internal fun setTrack(track: Track?, reversed: Boolean, waypoints: List<Waypoint>) {
        val gen = generation.incrementAndGet()
        val setup = NavigationEngine.prepareTrack(track, reversed, waypoints)
        synchronized(this) {
            if (gen != generation.get()) return
            engine.setTrack(setup)
            extras?.takeIf { it.track === track }?.let(engine::setTrackData)
            followed = track to reversed
            Modules.onTrack(track, reversed)
        }
    }

    fun setTrackData(track: Track, fuel: List<FuelStation>?, surface: TrackSurface?, elevation: ElevationProfile?) {
        val prepared = NavigationEngine.prepareExtras(track, fuel, surface, elevation)
        synchronized(this) {
            extras = prepared
            engine.setTrackData(prepared)
        }
    }

    /** Navigation starts afresh from the next fix (same track) – a replayed ride starts or ends elsewhere. */
    @Synchronized
    fun reset() = engine.reset()

    @Synchronized
    fun onFix(fix: GpsFix) {
        val state = engine.update(fix)
        // Modules (recording) get the plausible altitude only (an implausible one is dropped by the engine)
        Modules.onFix(if (state.altitudeM == fix.altitudeM) fix else fix.copy(altitudeM = state.altitudeM))
        LocationHub.publish(state)
        Modules.onNavigation(state)
        // A replayed ride follows the tracks followed then (its log says which)
        if (!LocationHub.replayingRide.value) pick(fix, state)
    }

    /** Lets the selector look at the fix; a new pick is prepared in the background. Holds the lock (see [onFix]). */
    private fun pick(fix: GpsFix, state: NavState) {
        val current = selector.currentKey?.let { shown[it]?.first }
        val (track, reversed) = followed
        // The match counts only once the engine follows the selected track (right after a pick it still has the old one)
        val match = state.match.takeIf { current != null && track === current.track && reversed == selector.currentReversed }
        when (val d = selector.update(fix.lat, fix.lon, state.gpsHeadingDeg, fix.accuracyM, fix.receivedAtMs, match)) {
            is TrackSelector.Decision.Pick -> {
                val s = shown[d.key]?.first ?: return
                _selection.value = Selection(d.key, d.reversed, auto = true)
                prep.execute { setTrack(s.track, d.reversed, s.waypoints) }
            }
            TrackSelector.Decision.Release -> {
                _selection.value = Selection(null, false, auto = true)
                prep.execute { setTrack(null, false, emptyList()) }
            }
            null -> Unit
        }
    }
}
