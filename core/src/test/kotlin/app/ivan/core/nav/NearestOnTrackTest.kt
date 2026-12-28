package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.METERS_PER_DEGREE
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Off the track, distance and arrow lead to the nearest point – compared with a search over every segment. */
class NearestOnTrackTest {
    private fun bruteForce(t: Track, lat: Double, lon: Double): Double {
        val kx = METERS_PER_DEGREE * cos(Math.toRadians(lat))
        return t.points.zipWithNext().minOf { (a, b) ->
            val ax = (a.lon - lon) * kx; val ay = (a.lat - lat) * METERS_PER_DEGREE
            val dx = (b.lon - lon) * kx - ax; val dy = (b.lat - lat) * METERS_PER_DEGREE - ay
            val l = dx * dx + dy * dy
            val u = if (l == 0.0) 0.0 else ((-ax * dx - ay * dy) / l).coerceIn(0.0, 1.0)
            hypot(ax + u * dx, ay + u * dy)
        }
    }

    @Test
    fun `a fresh match is the nearest point at every latitude`() {
        val rnd = Random(3)
        for (lat0 in listOf(46.0, 60.0, 68.0)) repeat(10) {
            val legs = List(12) { rnd.nextDouble(0.0, 360.0) to rnd.nextDouble(300.0, 1500.0) }
            val t = buildTrack(*legs.toTypedArray(), start = GeoPoint(lat0, 14.0), step = 60.0)
            val b = t.boundingBox
            repeat(50) {
                val lat = rnd.nextDouble(b.minLat - 0.01, b.maxLat + 0.01); val lon = rnd.nextDouble(b.minLon - 0.02, b.maxLon + 0.02)
                val shown = TrackMatcher(t).update(lat, lon, null, null).distanceToTrackM
                // A fresh match prefers the start of the track by up to 25 m (loops)
                assertTrue(shown - bruteForce(t, lat, lon) <= 25.5, "at latitude $lat0: $shown m, nearest ${bruteForce(t, lat, lon)} m")
            }
        }
    }

    @Test
    fun `far away from the track every segment is searched`() {
        val t = buildTrack(0.0 to 2000.0, 90.0 to 2000.0, start = GeoPoint(46.0, 14.0), step = 100.0)
        for ((lat, lon) in listOf(46.5 to 14.0, 46.0 to 15.0, 45.0 to 13.0, 46.03 to 14.1)) {
            assertEquals(bruteForce(t, lat, lon), TrackMatcher(t).update(lat, lon, null, null).distanceToTrackM, 26.0)
        }
        // Coming back the match follows at once, also against the direction of the track
        val m = TrackMatcher(t); m.update(46.5, 14.0, null, null)
        assertTrue(m.update(46.01, 14.0, 180.0, 10.0).distanceToTrackM < 1.0)
    }

    @Test
    fun `a long gap in the heights is bridged evenly`() {
        val n = 2001
        val points = List(n) { TrackPoint(46.0 + it * 0.0001, 14.0) }
        val heights = DoubleArray(n) { if (it in 801..1199) Double.NaN else it / 2.0 }
        val p = ElevationProfile.of(Track("gap", points), heights)!!
        for (i in listOf(100, 850, 1000, 1150, 1900)) assertEquals(i / 2.0, p.elevationAt(i * 0.0001 * METERS_PER_DEGREE), 3.0)
        val ends = DoubleArray(n) { if (it < 150 || it > 1850) Double.NaN else 500.0 }
        assertEquals(500.0, ElevationProfile.of(Track("ends", points), ends)!!.elevationAt(0.0), 1e-9)
        assertEquals(500.0, ElevationProfile.of(Track("ends", points), ends)!!.elevationAt(2000 * 0.0001 * METERS_PER_DEGREE), 1e-9)
    }
}
