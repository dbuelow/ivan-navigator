package app.ivan.core.nav

import app.ivan.core.gpx.Track
import app.ivan.core.gpx.Waypoint

/** Next waypoint ahead in travel direction and the distance to it along the track. */
data class WaypointAhead(val waypoint: Waypoint, val distanceM: Double)

/** Waypoints of the GPX file close to the track (≤ [maxOffsetM]), sorted along the track. */
class WaypointIndex(track: Track, waypoints: List<Waypoint>, maxOffsetM: Double = 300.0) {
    private val index = AlongTrackIndex(track, waypoints, maxOffsetM, { it.lat }, { it.lon })
    val onTrack get() = index.onTrack

    fun nextAhead(alongM: Double, reversed: Boolean): WaypointAhead? =
        index.nextAhead(alongM, reversed)?.let { WaypointAhead(it.item, it.distanceM) }
}
