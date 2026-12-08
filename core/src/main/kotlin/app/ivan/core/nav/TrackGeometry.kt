package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.bearingDegrees
import app.ivan.core.gpx.Track

/** Position + travel direction. */
data class Pose(val lat: Double, val lon: Double, val bearingDeg: Double)

/**
 * Position on the track at [distanceMeters] along it (linear interpolation between points).
 * Values outside [0, length] are clamped to start/end.
 */
fun Track.poseAt(distanceMeters: Double): Pose {
    val cum = cumulativeMeters
    val d = distanceMeters.coerceIn(0.0, lengthMeters)
    // segment i..i+1 with cum[i] <= d <= cum[i+1]
    var lo = 0; var hi = cum.size - 1
    while (hi - lo > 1) {
        val mid = (lo + hi) ushr 1
        if (cum[mid] <= d) lo = mid else hi = mid
    }
    // skip zero-length segments (duplicate points) so a direction exists
    var a = lo; var b = hi
    while (b < points.size - 1 && cum[b] - cum[a] == 0.0) b++
    while (a > 0 && cum[b] - cum[a] == 0.0) a--
    val segLen = cum[b] - cum[a]
    val t = if (segLen > 0) ((d - cum[a]) / segLen).coerceIn(0.0, 1.0) else 0.0
    val pa = points[a]; val pb = points[b]
    return Pose(
        lat = pa.lat + (pb.lat - pa.lat) * t,
        lon = pa.lon + (pb.lon - pa.lon) * t,
        bearingDeg = bearingDegrees(GeoPoint(pa.lat, pa.lon), GeoPoint(pb.lat, pb.lon)),
    )
}
