package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.angleDiff
import app.ivan.core.bearingDegrees
import app.ivan.core.destination
import app.ivan.core.distanceMeters
import app.ivan.core.normalizeDegrees
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.Waypoint
import kotlin.math.abs

/** One GPS fix as delivered by the location source. */
data class GpsFix(
    val lat: Double,
    val lon: Double,
    val speedMps: Double?,
    val bearingDeg: Double?,
    val accuracyM: Double?,
    val timeMillis: Long,
    val simulated: Boolean = false,
    val altitudeM: Double? = null,
    /** Monotonic receive time (e.g. SystemClock.elapsedRealtime) – independent of GPS/device clock. */
    val receivedAtMs: Long = timeMillis,
    /** Vertical accuracy of [altitudeM] (m), where the device reports one. */
    val verticalAccuracyM: Double? = null,
) {
    /**
     * The fix with impossible values removed – everything that enters Ivan goes through here (GPS, ride logs):
     * a speed, bearing, accuracy or altitude that is not finite (or a negative speed/accuracy) becomes unknown;
     * a position that is not finite or outside ±90°/±180° makes the whole fix unusable (null). Mock-location apps
     * and faulty GNSS drivers do deliver such values.
     */
    fun sanitized(): GpsFix? {
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val s = speedMps?.takeIf { it.isFinite() && it >= 0.0 }
        val b = bearingDeg?.takeIf { it.isFinite() }?.let(::normalizeDegrees)
        val a = accuracyM?.takeIf { it.isFinite() && it >= 0.0 }
        val alt = altitudeM?.takeIf { it.isFinite() }
        val va = verticalAccuracyM?.takeIf { it.isFinite() && it >= 0.0 }
        return if (s == speedMps && b == bearingDeg && a == accuracyM && alt == altitudeM && va == verticalAccuracyM) this
        else copy(speedMps = s, bearingDeg = b, accuracyM = a, altitudeM = alt, verticalAccuracyM = va)
    }
}

/** Where and how to draw the own position. */
data class DisplayPose(val lat: Double, val lon: Double, val headingDeg: Double?)

/** Next curve with the distance to its start. */
data class CurveAhead(val curve: Curve, val distanceM: Double)

/** A fuel station from the offline map. */
data class FuelStation(val lat: Double, val lon: Double, val name: String?)

/** Everything the UI needs after one fix. */
data class NavState(
    val fix: GpsFix,
    val speedMps: Double,
    /** Position/heading to show now: snapped to the track while riding on it, else raw GPS. */
    val display: DisplayPose,
    /** Expected display pose when the next fix is due (for smooth animation without lag). */
    val predicted: DisplayPose,
    val snapped: Boolean,
    val autoZoom: Int,
    val match: TrackMatch?,
    val nextCurve: CurveAhead?,
    val nextWaypoint: WaypointAhead?,
    val wrongDirection: Boolean,
    val reversed: Boolean,
    /** Next fuel station within reach of the track ahead (distance along the track + detour). */
    val nextFuel: Ahead<FuelStation>? = null,
    /** Next gate/barrier/ford on the track ahead. */
    val nextObstacle: Ahead<Obstacle>? = null,
    /** Surface at the current position (from the offline map), null if unknown/not computed. */
    val surface: SurfaceClass? = null,
    /** Remaining climb/descent to the end of the track (needs elevation data). */
    val climb: ClimbAhead? = null,
    /** Less than [NavigationEngine.END_M] left on the active track. */
    val nearEnd: Boolean = false,
    /** Time between fixes the receiver delivers (s): 1.0 for most phones, 0.1–0.2 for 5–10 Hz receivers. */
    val fixIntervalS: Double = 1.0,
    /** Smoothed GPS heading (not the track's), null while standing – for picking the track one rides on. */
    val gpsHeadingDeg: Double? = null,
    /** Height above sea level to show and record: the fix's, unless implausible (see [AltitudeFilter]). */
    val altitudeM: Double? = null,
)

/**
 * Everything that depends on the followed track and its direction. Building it is the expensive part
 * (matcher grid, curves sampled every 10 m, waypoint projection) – done in the background with
 * [NavigationEngine.prepareTrack], then swapped in with [NavigationEngine.setTrack] in no time.
 */
class TrackSetup internal constructor(
    val track: Track?,
    val reversed: Boolean,
    internal val matcher: TrackMatcher?,
    internal val curves: CurveDetector?,
    internal val waypointIndex: WaypointIndex?,
)

/** Map-derived data of a track (direction independent), prepared in the background. */
class TrackExtras internal constructor(
    val track: Track,
    internal val fuelIndex: AlongTrackIndex<FuelStation>?,
    internal val surface: TrackSurface?,
    internal val elevation: ElevationProfile?,
)

/**
 * Navigation logic independent of Android: heading smoothing, auto-zoom, track matching,
 * snapping, curve guidance, next waypoint and wrong-direction detection.
 *
 * Works with any fix rate – detected from the fixes themselves: the position is computed and predicted for
 * every fix (5–10 Hz receivers: a smoother, more exact arrow), while the decisions that count fixes
 * (off-track, wrong direction) only take one fix about every second, so they behave the same at any rate.
 */
class NavigationEngine {

    private val headingFilter = HeadingFilter()
    private var autoZoom = AutoZoom()
    private var altitudes = AltitudeFilter()

    private var track: Track? = null
    /** The track followed now (tests). */
    internal val followedTrack: Track? get() = track
    private var reversed = false
    private var matcher: TrackMatcher? = null
    private var curves: CurveDetector? = null
    private var waypointIndex: WaypointIndex? = null
    private var fuelIndex: AlongTrackIndex<FuelStation>? = null
    private var surface: TrackSurface? = null
    private var elevation: ElevationProfile? = null
    private var lastFixTime: Long? = null
    /** Raw GPS courses of the last ~2 s while moving (receive time ms, course) – for the turn rate. */
    private val courses = ArrayDeque<Pair<Long, Double>>()
    /** Recent times between fixes (s) – the receiver's fix rate. */
    private val intervals = ArrayDeque<Double>()
    /** Receive time of the last fix that counted for the decisions (≈ one per second). */
    private var lastDecisionAt: Long? = null

    /** Position shown while standing – kept until a fix moves clearly beyond the GPS noise. */
    private var held: DisplayPose? = null

    // Wrong direction: progress along the track (in travel direction) over recent on-track fixes
    private val progress = ArrayDeque<Double>()
    private var wrongDirection = false

    /** Sets the track to follow (null = none). Convenience for tests; the app prepares in the background. */
    fun setTrack(track: Track?, reversed: Boolean, waypoints: List<Waypoint>) = setTrack(prepareTrack(track, reversed, waypoints))

    /**
     * Swaps in a prepared track. Map data ([TrackExtras]) is kept when only the direction changed –
     * it doesn't depend on the direction.
     */
    fun setTrack(setup: TrackSetup) {
        if (setup.track === track && setup.reversed == reversed) return
        if (setup.track !== track) { fuelIndex = null; surface = null; elevation = null }
        track = setup.track
        reversed = setup.reversed
        matcher = setup.matcher
        curves = setup.curves
        waypointIndex = setup.waypointIndex
        progress.clear(); wrongDirection = false
    }

    /**
     * Forgets everything learnt from earlier fixes (heading, zoom, position on the track, direction), keeping the
     * track and its data – as if the app had just started. For a replayed ride, which jumps to another place and time.
     */
    fun reset() {
        headingFilter.reset()
        autoZoom = AutoZoom()
        altitudes = AltitudeFilter()
        matcher?.reset()
        lastFixTime = null
        courses.clear()
        intervals.clear()
        lastDecisionAt = null
        held = null
        progress.clear(); wrongDirection = false
    }

    /** Data computed in the background (convenience for tests). */
    fun setTrackData(forTrack: Track, fuel: List<FuelStation>?, surface: TrackSurface?, elevation: ElevationProfile?) =
        setTrackData(prepareExtras(forTrack, fuel, surface, elevation))

    /** Swaps in prepared map data; ignored if another track is followed by now. */
    fun setTrackData(extras: TrackExtras) {
        if (extras.track !== track) return
        extras.fuelIndex?.let { fuelIndex = it }
        extras.surface?.let { surface = it }
        extras.elevation?.let { elevation = it }
    }

    /**
     * The navigation result for the next fix. Impossible speed/bearing/accuracy values are ignored here as well
     * ([GpsFix.sanitized]); sources drop fixes with an unusable position before (this throws for them).
     */
    fun update(input: GpsFix): NavState {
        val fix = requireNotNull(input.sanitized()) { "unusable position" }
        val now = fix.receivedAtMs
        val dt = lastFixTime?.let { (now - it) / 1000.0 }?.takeIf { it > 0 } ?: 1.0
        lastFixTime = now
        val interval = fixInterval(dt)
        // Decisions that count fixes take about one per second – every fix at 1 Hz, every 5th/10th at 5/10 Hz
        val decide = lastDecisionAt.let { it == null || now - it >= decisionSpacingMs(interval) }
        if (decide) lastDecisionAt = now
        val speed = fix.speedMps ?: 0.0
        val gpsHeading = headingFilter.update(fix.bearingDeg, fix.speedMps, dt)
        // Raw GPS course – only while moving (below that it is noise) and right after the previous fix
        val course = fix.bearingDeg?.takeIf { speed >= COURSE_MIN_MPS && dt <= 2.0 }
        val zoom = autoZoom.update(speed * 3.6, now)
        val altitude = altitudes.update(fix)
        // The pose is predicted to when the next fix is due: the camera reaches it just then
        val horizon = interval

        val t = track; val m = matcher
        val match = if (t != null && m != null) m.update(fix.lat, fix.lon, gpsHeading, fix.speedMps, dt, fix.accuracyM, decide) else null

        // Snap to the track while clearly riding on it: no GPS jitter, no heading lag in curves
        val snapped = t != null && match != null && !match.offTrack && match.distanceToTrackM < SNAP_M &&
            (fix.accuracyM ?: 0.0) < 30.0 && !wrongDirection
        val dir = if (reversed) -1.0 else 1.0
        var display: DisplayPose
        var predicted: DisplayPose
        if (snapped) {
            display = trackPose(t!!, match!!.alongM, dir, fallbackHeading = gpsHeading)
            predicted = trackPose(t, match.alongM + dir * speed * horizon, dir, fallbackHeading = gpsHeading)
        } else {
            display = DisplayPose(fix.lat, fix.lon, gpsHeading)
            predicted = when {
                // The smoothed heading turns the map calmly but lags in curves (roundabout: up to ~70°) – a position
                // predicted along it drifts out of the curve. Use the raw course and its turn rate instead: an arc.
                course != null && speed > 0.5 -> {
                    val turn = turnRate(now, course)
                    val w = Math.toRadians(abs(turn) * horizon)
                    val len = speed * horizon
                    val chord = if (w < 1e-6) len else len * 2 * kotlin.math.sin(w / 2) / w
                    destination(GeoPoint(fix.lat, fix.lon), course + turn * horizon / 2, chord).let { DisplayPose(it.lat, it.lon, gpsHeading) }
                }
                gpsHeading != null && speed > 0.5 ->
                    destination(GeoPoint(fix.lat, fix.lon), gpsHeading, speed * horizon).let { DisplayPose(it.lat, it.lon, gpsHeading) }
                else -> display
            }
        }
        if (course == null) courses.clear() else {
            courses.addLast(now to course)
            while (courses.size > 1 && now - courses.first().first > TURN_SPAN_MAX_MS) courses.removeFirst()
        }

        // Standing: GPS wanders a few metres per fix – keep the shown position (no redraw every second,
        // no "creeping" arrow) until the fix is clearly further away than its own noise
        val h = held
        if (speed < STANDING_MPS && h != null &&
            distanceMeters(GeoPoint(h.lat, h.lon), GeoPoint(display.lat, display.lon)) < maxOf(HOLD_M, fix.accuracyM ?: 0.0)
        ) {
            display = h.copy(headingDeg = display.headingDeg ?: h.headingDeg)
            predicted = display
        }
        held = display

        // Wrong direction: clearly moving backwards along the track for ~100 m (one entry per second)
        if (match == null || match.offTrack) {
            progress.clear()
            if (match == null) wrongDirection = false
        } else if (decide && speed > 3.0) {
            progress.addLast(match.doneM)
            while (progress.size > 12) progress.removeFirst()
            if (progress.size >= 6) {
                val p = progress.last() - progress.first()
                if (p < -80.0) wrongDirection = true
                if (p > 30.0) wrongDirection = false
            }
        }

        val onTrack = match != null && !match.offTrack && !wrongDirection
        val nextCurve = if (onTrack) curves?.nextCurve(match!!.doneM)?.let { CurveAhead(it, (it.startM - match.doneM).coerceAtLeast(0.0)) } else null
        val nextWaypoint = if (match != null) waypointIndex?.nextAhead(match.alongM, reversed) else null
        val nextFuel = if (match != null) fuelIndex?.nextAhead(match.alongM, reversed, minAheadM = 0.0) else null
        val nextObstacle = if (onTrack) surface?.obstacles?.nextAhead(match!!.alongM, reversed, minAheadM = 0.0)?.takeIf { it.distanceM <= OBSTACLE_RANGE_M } else null
        val surfaceNow = if (match != null && !match.offTrack) surface?.surfaceAt(match.alongM) else null
        val climb = if (match != null) elevation?.climbAhead(match.alongM, reversed) else null
        val nearEnd = match != null && !match.offTrack && !wrongDirection && match.remainingM < END_M

        return NavState(
            fix = fix, speedMps = speed, display = display, predicted = predicted, snapped = snapped,
            autoZoom = zoom, match = match, nextCurve = nextCurve, nextWaypoint = nextWaypoint,
            wrongDirection = wrongDirection, reversed = reversed,
            nextFuel = nextFuel, nextObstacle = nextObstacle, surface = surfaceNow, climb = climb, nearEnd = nearEnd,
            fixIntervalS = interval, gpsHeadingDeg = gpsHeading, altitudeM = altitude,
        )
    }

    /**
     * The receiver's time between fixes: median of the last [INTERVALS] gaps (pauses and replay jumps over
     * 2 s left out), 1 s until known. Clamped to 0.05–1 s – longer gaps are lost fixes, not a slow receiver.
     */
    private fun fixInterval(dt: Double): Double {
        if (lastDecisionAt != null && dt <= 2.0) {
            intervals.addLast(dt)
            while (intervals.size > INTERVALS) intervals.removeFirst()
        }
        if (intervals.isEmpty()) return 1.0
        return intervals.sorted()[intervals.size / 2].coerceIn(0.05, 1.0)
    }

    /** At 1 Hz every fix decides; faster receivers: the first fix at least ~1 s after the last deciding one. */
    private fun decisionSpacingMs(interval: Double): Long =
        if (interval >= 0.7) 0L else (1000.0 - interval * 500.0).toLong()

    /**
     * Turn rate (°/s) of the raw course: against the course at least [TURN_SPAN_MIN_MS] earlier – the previous
     * fix at 1 Hz, about half a second back at 5–10 Hz (a single 0.1 s step is too noisy). 0 if none.
     */
    private fun turnRate(now: Long, course: Double): Double {
        val ref = courses.lastOrNull { now - it.first >= TURN_SPAN_MIN_MS } ?: return 0.0
        val span = (now - ref.first) / 1000.0
        if (span > 2.0) return 0.0
        return (angleDiff(ref.second, course) / span).coerceIn(-MAX_TURN_DEG_S, MAX_TURN_DEG_S)
    }

    /** Pose on the track at [alongM]; heading looks a little ahead so curves rotate the map smoothly. */
    private fun trackPose(track: Track, alongM: Double, dir: Double, fallbackHeading: Double?): DisplayPose {
        val p = track.poseAt(alongM)
        val a = track.poseAt(alongM - dir * 10.0); val b = track.poseAt(alongM + dir * 25.0)
        val heading = if (a.lat == b.lat && a.lon == b.lon) fallbackHeading
        else bearingDegrees(GeoPoint(a.lat, a.lon), GeoPoint(b.lat, b.lon))
        return DisplayPose(p.lat, p.lon, heading)
    }

    companion object {
        /** Builds the track-dependent helpers (expensive for long tracks – call off the main thread). */
        fun prepareTrack(track: Track?, reversed: Boolean, waypoints: List<Waypoint>): TrackSetup = TrackSetup(
            track, reversed,
            matcher = track?.let { TrackMatcher(it, reversed) },
            curves = track?.let { CurveDetector(it, reversed) },
            waypointIndex = track?.let { WaypointIndex(it, waypoints) },
        )

        /** Projects the fuel stations onto the track (expensive – call off the main thread). */
        fun prepareExtras(track: Track, fuel: List<FuelStation>?, surface: TrackSurface?, elevation: ElevationProfile?) = TrackExtras(
            track,
            fuelIndex = fuel?.let { AlongTrackIndex(track, it, FUEL_OFFSET_M, { f -> f.lat }, { f -> f.lon }) },
            surface = surface, elevation = elevation,
        )

        private const val SNAP_M = 20.0
        /** Below this speed the GPS course is noise (as in [HeadingFilter]). */
        private const val COURSE_MIN_MPS = 2.0
        /** Highest turn rate used for the predicted position (tight hairpin at walking pace). */
        private const val MAX_TURN_DEG_S = 60.0
        /** The turn rate compares courses at least this far apart … */
        private const val TURN_SPAN_MIN_MS = 400L
        /** … and at most this far (older courses are dropped). */
        private const val TURN_SPAN_MAX_MS = 2_000L
        /** Gaps the fix rate is taken from. */
        private const val INTERVALS = 9
        /** Below this speed (≈ 3.6 km/h) the rider is standing. */
        const val STANDING_MPS = 1.0
        /** While standing, position changes smaller than this (or the GPS accuracy) are noise – two fixes ±4 m apart differ by up to 8 m. */
        const val HOLD_M = 8.0
        /** Fuel stations up to this far from the track count as "along the track". */
        const val FUEL_OFFSET_M = 2_000.0
        /** Obstacles are announced (visually) within this distance. */
        const val OBSTACLE_RANGE_M = 2_000.0
        const val END_M = 300.0
    }
}

/** Interpolates between two poses (t in 0..1), heading along the shortest arc. */
fun interpolate(a: DisplayPose, b: DisplayPose, t: Double): DisplayPose {
    val h = when {
        a.headingDeg == null -> b.headingDeg
        b.headingDeg == null -> a.headingDeg
        else -> (a.headingDeg + angleDiff(a.headingDeg, b.headingDeg) * t + 360.0) % 360.0
    }
    return DisplayPose(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t, h)
}

/** True if the two poses differ noticeably (used to skip redundant redraws). */
fun DisplayPose.differs(o: DisplayPose): Boolean =
    abs(lat - o.lat) > 1e-7 || abs(lon - o.lon) > 1e-7 || (headingDeg == null) != (o.headingDeg == null) ||
        (headingDeg != null && o.headingDeg != null && abs(angleDiff(headingDeg, o.headingDeg)) > 0.2)
