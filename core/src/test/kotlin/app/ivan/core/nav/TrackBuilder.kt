package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint

/** Track from a route description: sequence of (bearing, meters), a point every [step] m. */
fun buildTrack(vararg legs: Pair<Double, Double>, start: GeoPoint = GeoPoint(46.0, 14.0), step: Double = 50.0): Track {
    var p = start
    val pts = mutableListOf(TrackPoint(p.lat, p.lon))
    for ((bearing, meters) in legs) {
        var done = 0.0
        while (done < meters - 1e-6) {
            val s = minOf(step, meters - done)
            p = destination(p, bearing, s)
            pts += TrackPoint(p.lat, p.lon)
            done += s
        }
    }
    return Track("t", pts)
}
