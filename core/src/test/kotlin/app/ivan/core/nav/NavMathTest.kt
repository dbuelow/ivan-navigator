package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.angleDiff
import app.ivan.core.bearingDegrees
import app.ivan.core.destination
import app.ivan.core.distanceMeters
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NavMathTest {

    @Test
    fun `bearing and destination are consistent`() {
        val a = GeoPoint(46.0, 14.0)
        assertEquals(0.0, bearingDegrees(a, GeoPoint(46.1, 14.0)), 0.01)
        assertEquals(90.0, bearingDegrees(a, GeoPoint(46.0, 14.1)), 0.1)
        val b = destination(a, 45.0, 1000.0)
        assertEquals(1000.0, distanceMeters(a, b), 0.5)
        assertEquals(45.0, bearingDegrees(a, b), 0.1)
    }

    @Test
    fun `angle difference wraps around north`() {
        assertEquals(2.0, angleDiff(359.0, 1.0), 1e-9)
        assertEquals(-2.0, angleDiff(1.0, 359.0), 1e-9)
        assertEquals(180.0, angleDiff(0.0, 180.0), 1e-9)
    }

    private val track = Track(
        "L", listOf(
            TrackPoint(46.0, 14.0), TrackPoint(46.01, 14.0), // ~1112 m north
            TrackPoint(46.01, 14.0),                          // duplicate point
            TrackPoint(46.01, 14.0144),                       // ~1112 m east
        ),
    )

    @Test
    fun `pose interpolates along track`() {
        val p = track.poseAt(556.0)
        assertEquals(46.005, p.lat, 1e-4)
        assertEquals(0.0, p.bearingDeg, 0.5)
        val q = track.poseAt(track.lengthMeters - 100)
        assertEquals(90.0, q.bearingDeg, 0.5)
    }

    @Test
    fun `pose at duplicate point and bounds`() {
        val atCorner = track.poseAt(track.cumulativeMeters[1])
        assertEquals(46.01, atCorner.lat, 1e-6)
        assertEquals(track.points.first().lat, track.poseAt(-50.0).lat, 1e-9)
        assertEquals(track.points.last().lon, track.poseAt(1e9).lon, 1e-9)
    }

    @Test
    fun `heading filter ignores slow speed and smooths across north`() {
        val f = HeadingFilter(minSpeedMps = 2.0, alpha = 0.5)
        assertNull(f.update(90.0, 0.5))
        assertEquals(350.0, f.update(350.0, 10.0)!!, 1e-9)
        assertEquals(0.0, f.update(10.0, 10.0)!!, 1e-9) // midpoint between 350 and 10 is 0, not 180
        assertEquals(0.0, f.update(200.0, 1.0)!!, 1e-9) // slow → held
    }

    @Test
    fun `auto zoom follows speed with hysteresis`() {
        val z = AutoZoom(hysteresisKmh = 5.0)
        assertEquals(17, z.update(10.0))
        assertEquals(17, z.update(27.0)) // just above 25 → no switch yet
        assertEquals(16, z.update(31.0))
        assertEquals(16, z.update(22.0)) // just below 25 → stays
        assertEquals(17, z.update(19.0))
        assertEquals(14, z.update(120.0))
    }
}
