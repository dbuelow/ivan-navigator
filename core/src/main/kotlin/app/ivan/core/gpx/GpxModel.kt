package app.ivan.core.gpx

import app.ivan.core.GeoPoint
import app.ivan.core.distanceMeters

data class TrackPoint(val lat: Double, val lon: Double, val ele: Double? = null) {
    fun toGeoPoint() = GeoPoint(lat, lon)

    companion object {
        /** Elevations outside this range (or not finite) are treated as unknown – Dead Sea to above Everest. */
        val PLAUSIBLE_ELEVATION_M = -500.0..9_000.0

        fun plausibleElevation(e: Double?): Double? = e?.takeIf { it.isFinite() && it in PLAUSIBLE_ELEVATION_M }
    }
}

data class Waypoint(val lat: Double, val lon: Double, val name: String?, val description: String?)

data class BoundingBox(val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double) {
    val centerLat get() = (minLat + maxLat) / 2
    val centerLon get() = (minLon + maxLon) / 2

    fun union(o: BoundingBox) = BoundingBox(minOf(minLat, o.minLat), minOf(minLon, o.minLon), maxOf(maxLat, o.maxLat), maxOf(maxLon, o.maxLon))

    companion object {
        fun of(points: Iterable<TrackPoint>): BoundingBox? {
            var minLat = Double.MAX_VALUE; var minLon = Double.MAX_VALUE
            var maxLat = -Double.MAX_VALUE; var maxLon = -Double.MAX_VALUE
            var any = false
            for (p in points) {
                any = true
                minLat = minOf(minLat, p.lat); maxLat = maxOf(maxLat, p.lat)
                minLon = minOf(minLon, p.lon); maxLon = maxOf(maxLon, p.lon)
            }
            return if (any) BoundingBox(minLat, minLon, maxLat, maxLon) else null
        }
    }
}

/**
 * One track = one <trk> (all <trkseg> concatenated) or one <rte>.
 * Tracks of a file are deliberately NOT concatenated: e.g. ACT contains parallel alternatives.
 */
class Track(
    val name: String,
    val points: List<TrackPoint>,
    /** False if the file gave no name and [name] was made up ("<file name> 1"). */
    val hasOwnName: Boolean = true,
    /** The track's <desc> (or <cmt>) from the file, if any. */
    val description: String? = null,
) {
    init {
        require(points.size >= 2) { "track '$name' needs at least 2 points" }
    }

    /** Cumulative distance in meters up to each point (odometer position along the track). */
    val cumulativeMeters: DoubleArray = DoubleArray(points.size).also { cum ->
        for (i in 1 until points.size) cum[i] = cum[i - 1] + distanceMeters(points[i - 1].toGeoPoint(), points[i].toGeoPoint())
    }

    val lengthMeters: Double get() = cumulativeMeters.last()
    val boundingBox: BoundingBox = BoundingBox.of(points)!!
}

/** [description]: the file's own <desc> (metadata, or the root element in GPX 1.0), if any. */
data class GpxFile(val name: String?, val tracks: List<Track>, val waypoints: List<Waypoint>, val description: String? = null) {
    val boundingBox: BoundingBox?
        get() = (tracks.map { it.boundingBox } + listOfNotNull(BoundingBox.of(waypoints.map { TrackPoint(it.lat, it.lon) })))
            .reduceOrNull(BoundingBox::union)
}
