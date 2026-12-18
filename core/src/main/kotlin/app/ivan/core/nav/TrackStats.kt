package app.ivan.core.nav

import app.ivan.core.distanceMeters
import app.ivan.core.gpx.Track

/**
 * What the file alone says about one track or several (no map data): length, points, climb from the file's elevations,
 * and how far its end is from its start – for the Info on the Tracks page.
 *
 * [upM], [downM], [topM] are null when the file has no (or too few) elevations; for several tracks, when one of them
 * has none. [startEndM] is null for several tracks.
 */
class TrackStats(
    val lengthM: Double,
    val points: Int,
    val upM: Double?,
    val downM: Double?,
    val topM: Double?,
    val startEndM: Double?,
) {
    /** Ends where it starts (within [LOOP_M]). */
    val loop: Boolean get() = startEndM != null && startEndM < LOOP_M

    companion object {
        const val LOOP_M = 500.0

        fun of(track: Track): TrackStats {
            val profile = ElevationProfile.of(track, DoubleArray(track.points.size) { track.points[it].ele ?: Double.NaN })
            val a = track.points.first(); val b = track.points.last()
            return TrackStats(
                track.lengthMeters, track.points.size, profile?.totalUpM, profile?.totalDownM, profile?.maxM,
                distanceMeters(a.toGeoPoint(), b.toGeoPoint()),
            )
        }

        /** All tracks of a file together; null for none. */
        fun of(tracks: List<Track>): TrackStats? {
            if (tracks.isEmpty()) return null
            val each = tracks.map(::of)
            // A profile gives all three; one track without elevation leaves the file without climb
            val ups = each.mapNotNull { it.upM }; val downs = each.mapNotNull { it.downM }; val tops = each.mapNotNull { it.topM }
            val climb = ups.size == each.size
            return TrackStats(
                each.sumOf { it.lengthM }, each.sumOf { it.points },
                if (climb) ups.sum() else null,
                if (climb) downs.sum() else null,
                if (climb) tops.max() else null,
                if (tracks.size == 1) each[0].startEndM else null,
            )
        }
    }
}
