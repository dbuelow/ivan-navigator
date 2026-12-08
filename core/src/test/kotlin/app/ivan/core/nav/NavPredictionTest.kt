package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.distanceMeters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The predicted position the arrow moves to until the next fix (no track followed). */
class NavPredictionTest {

    /** Fixes once a second on a circle (roundabout) of [radius] m at [speed] m/s, clockwise, course = tangent. */
    private fun circleFixes(radius: Double, speed: Double, n: Int): List<GpsFix> {
        val centre = GeoPoint(46.0, 14.5)
        val stepDeg = Math.toDegrees(speed / radius)
        return (0 until n).map { i ->
            val a = i * stepDeg // angle from the centre, clockwise from north
            val p = destination(centre, a, radius)
            GpsFix(p.lat, p.lon, speed, (a + 90.0) % 360.0, 5.0, i * 1000L)
        }
    }

    @Test
    fun `predicted position follows a roundabout instead of leaving it straight`() {
        val fixes = circleFixes(radius = 15.0, speed = 5.5, n = 12) // ≈ 20 km/h, 21°/s
        val e = NavigationEngine()
        val states = fixes.map(e::update)
        for (i in 2 until fixes.size - 1) {
            val p = states[i].predicted
            val miss = distanceMeters(GeoPoint(p.lat, p.lon), GeoPoint(fixes[i + 1].lat, fixes[i + 1].lon))
            assertTrue(miss < 0.5, "fix $i: predicted ${"%.1f".format(miss)} m off the next position")
        }
    }

    @Test
    fun `predicted position on a straight road is one second ahead`() {
        val start = GeoPoint(46.0, 14.5)
        val e = NavigationEngine()
        var last: NavState? = null
        repeat(5) { i ->
            val p = destination(start, 30.0, i * 10.0)
            last = e.update(GpsFix(p.lat, p.lon, 10.0, 30.0, 5.0, i * 1000L))
        }
        val next = destination(start, 30.0, 50.0)
        val p = last!!.predicted
        assertEquals(0.0, distanceMeters(GeoPoint(p.lat, p.lon), next), 0.1)
    }
}
