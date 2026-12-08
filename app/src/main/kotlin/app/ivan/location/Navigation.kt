package app.ivan.location

import app.ivan.core.gpx.Track
import app.ivan.core.gpx.Waypoint
import app.ivan.core.nav.ElevationProfile
import app.ivan.core.nav.FuelStation
import app.ivan.core.nav.GpsFix
import app.ivan.core.nav.NavigationEngine
import app.ivan.core.nav.TrackExtras
import app.ivan.core.nav.TrackSurface
import app.ivan.modules.Modules
import java.util.concurrent.atomic.AtomicLong

/**
 * Process-wide navigation: NavService feeds every fix into the engine, so matching keeps running
 * while the app is not visible; the UI only sets the active track and observes [LocationHub].
 *
 * The expensive part of a track change is prepared on the caller's (background) thread; only the
 * swap happens under the lock that the GPS fixes (main thread) also take – no UI stalls.
 */
object Navigation {
    private val engine = NavigationEngine()
    /** Newest track request; an older preparation that finishes late is dropped. */
    private val generation = AtomicLong()
    /** Map data of the current track – applied again if it arrived before the track was swapped in. */
    @Volatile private var extras: TrackExtras? = null

    /** The track the engine follows now (null = none) and its direction. */
    @Volatile var followed: Pair<Track?, Boolean> = null to false
        private set

    fun setTrack(track: Track?, reversed: Boolean, waypoints: List<Waypoint>) {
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
        Modules.onFix(fix)
        val state = engine.update(fix)
        LocationHub.publish(state)
        Modules.onNavigation(state)
    }
}
