package app.ivan.core.nav

import app.ivan.core.gpx.Track

/** An item projected onto the track. */
data class OnTrack<T>(val item: T, val alongM: Double, val offsetM: Double)

/** Next item ahead in travel direction, distance along the track and how far it is off the track. */
data class Ahead<T>(val item: T, val distanceM: Double, val offsetM: Double)

/**
 * Items (waypoints, fuel stations, obstacles …) close to the track (≤ [maxOffsetM]), sorted along it.
 * Gives the next one ahead in travel direction (like OsmAnd "show along the route").
 */
class AlongTrackIndex<T>(track: Track, items: List<T>, maxOffsetM: Double, lat: (T) -> Double, lon: (T) -> Double) {

    val onTrack: List<OnTrack<T>> = TrackMatcher(track).let { matcher ->
        items.mapNotNull { item ->
            matcher.projectNear(lat(item), lon(item), maxOffsetM)?.let { (dist, along) -> OnTrack(item, along, dist) }
        }.sortedBy { it.alongM }
    }

    fun nextAhead(alongM: Double, reversed: Boolean, minAheadM: Double = 10.0): Ahead<T>? =
        if (!reversed) onTrack.firstOrNull { it.alongM > alongM + minAheadM }?.let { Ahead(it.item, it.alongM - alongM, it.offsetM) }
        else onTrack.lastOrNull { it.alongM < alongM - minAheadM }?.let { Ahead(it.item, alongM - it.alongM, it.offsetM) }
}
