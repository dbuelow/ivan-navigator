package app.ivan.core.nav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Impossible values from the location source (mock-location apps, faulty drivers, edited ride logs). */
class GpsInputTest {
    private val good = GpsFix(46.0, 14.0, 10.0, 90.0, 5.0, 1000L, altitudeM = 300.0, verticalAccuracyM = 20.0)

    @Test
    fun `a sound fix stays as it is`() {
        assertSame(good, good.sanitized())
        assertEquals(GpsFix(-90.0, 180.0, 0.0, null, null, 0L), GpsFix(-90.0, 180.0, 0.0, null, null, 0L).sanitized())
    }

    @Test
    fun `impossible values become unknown`() {
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            val f = assertNotNull(good.copy(speedMps = bad, bearingDeg = bad, accuracyM = bad, altitudeM = bad, verticalAccuracyM = bad).sanitized())
            assertEquals(GpsFix(46.0, 14.0, null, null, null, 1000L), f)
        }
        val neg = assertNotNull(good.copy(speedMps = -1.0, accuracyM = -3.0, verticalAccuracyM = -2.0).sanitized())
        assertNull(neg.speedMps); assertNull(neg.accuracyM); assertNull(neg.verticalAccuracyM)
        assertNull(assertNotNull(good.copy(verticalAccuracyM = -2.0).sanitized()).verticalAccuracyM)
        assertEquals(10.0, assertNotNull(good.copy(bearingDeg = 370.0).sanitized()).bearingDeg!!, 1e-9)
        assertEquals(270.0, assertNotNull(good.copy(bearingDeg = -90.0).sanitized()).bearingDeg!!, 1e-9)
    }

    @Test
    fun `an impossible position drops the fix`() {
        for ((lat, lon) in listOf(95.0 to 14.0, -90.1 to 14.0, 46.0 to 180.5, 46.0 to -181.0, Double.NaN to 14.0, 46.0 to Double.POSITIVE_INFINITY)) {
            assertNull(good.copy(lat = lat, lon = lon).sanitized(), "$lat/$lon")
        }
    }

    @Test
    fun `the engine survives non-finite speed and bearing and keeps its zoom and heading`() {
        val t = buildTrack(0.0 to 2000.0)
        for (withTrack in listOf(false, true)) for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY)) {
            val e = NavigationEngine()
            if (withTrack) e.setTrack(t, false, emptyList())
            var last: NavState? = null
            for (i in 0 until 8) {
                val p = t.poseAt(i * 10.0)
                last = e.update(GpsFix(p.lat, p.lon, if (i == 4) bad else 10.0, if (i == 5) bad else 0.0, if (i == 6) bad else 5.0, 1000L * i))
            }
            val s = assertNotNull(last)
            assertEquals(16, s.autoZoom) // 36 km/h
            assertTrue(s.display.headingDeg?.isFinite() ?: true, "heading stays usable")
            assertTrue(s.speedMps.isFinite())
        }
    }

    @Test
    fun `auto zoom and heading filter ignore non-finite input`() {
        val z = AutoZoom(zoomOutAfterMs = 0)
        z.update(100.0, 0)
        assertEquals(14, z.update(Double.NaN, 1))
        assertEquals(14, z.update(Double.POSITIVE_INFINITY, 2))
        val h = HeadingFilter()
        h.update(90.0, 10.0)
        assertEquals(90.0, h.update(Double.NaN, 10.0)!!, 1e-9)
        assertEquals(90.0, h.update(180.0, Double.NaN)!!, 1e-9)
    }
}
