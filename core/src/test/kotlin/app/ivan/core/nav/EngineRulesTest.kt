package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.angleDiff
import app.ivan.core.destination
import app.ivan.core.distanceMeters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The limits of the navigation rules (snapping, standing, wrong direction, reset), just below and just above. */
class EngineRulesTest {
    private val start = GeoPoint(46.0, 14.0)
    private val north = buildTrack(0.0 to 5_000.0)

    private fun fix(along: Double, t: Long, speed: Double? = 15.0, bearing: Double? = 0.0, acc: Double? = 4.0, side: Double = 0.0): GpsFix {
        val p = destination(destination(start, 0.0, along), 90.0, side)
        return GpsFix(p.lat, p.lon, speed, bearing, acc, t)
    }

    private fun engine(reversed: Boolean = false) = NavigationEngine().apply { setTrack(north, reversed, emptyList()) }
    private fun DisplayPose.point() = GeoPoint(lat, lon)

    @Test
    fun `values at the edge of what is possible are kept`() {
        for (f in listOf(GpsFix(90.0, 180.0, 0.0, 0.0, 0.0, 1, verticalAccuracyM = 0.0), GpsFix(-90.0, -180.0, 0.0, 0.0, 0.0, 1))) {
            assertEquals(f, f.sanitized())
        }
        for ((lat, lon) in listOf(90.1 to 0.0, -90.1 to 0.0, 0.0 to 180.1, 0.0 to -180.1)) {
            assertNull(GpsFix(lat, lon, null, null, null, 1).sanitized())
        }
    }

    @Test
    fun `snapped within 20 m with a fix better than 30 m`() {
        assertTrue(engine().update(fix(1_000.0, 0, side = 19.0)).snapped)
        assertFalse(engine().update(fix(1_000.0, 0, side = 21.0)).snapped)
        assertTrue(engine().update(fix(1_000.0, 0, acc = 29.0)).snapped)
        assertFalse(engine().update(fix(1_000.0, 0, acc = 30.0)).snapped)
    }

    @Test
    fun `snapped the prediction runs along the track in travel direction`() {
        for ((reversed, bearing, ahead) in listOf(Triple(false, 0.0, 1_015.0), Triple(true, 180.0, 985.0))) {
            val s = engine(reversed).update(fix(1_000.0, 0, bearing = bearing, side = 5.0))
            assertTrue(s.snapped); assertEquals(reversed, s.reversed)
            assertTrue(distanceMeters(s.display.point(), destination(start, 0.0, 1_000.0)) < 1.0)
            assertTrue(distanceMeters(s.predicted.point(), destination(start, 0.0, ahead)) < 1.0)
            assertEquals(0.0, angleDiff(bearing, s.display.headingDeg!!), 0.5)
        }
    }

    /** Rides [steps] m per second along the track (negative = backwards); returns the states. */
    private fun ride(e: NavigationEngine, from: Double, step: Double, n: Int, t0: Long, speed: Double = 10.0) =
        (0 until n).map { e.update(fix(from + it * step, t0 + it * 1_000L, speed, if (step < 0) 180.0 else 0.0)) }

    @Test
    fun `wrong direction after 80 m back, right again after 30 m forward`() {
        val e = engine()
        val back = ride(e, 3_000.0, -14.0, 12, 0)
        assertEquals(6, back.indexOfFirst { it.wrongDirection }, "98 m back with the seventh fix")
        assertFalse(back.last().snapped, "the arrow shows the real position")
        assertFalse(back.last().nearEnd)
        val forth = ride(e, 3_000.0 - 11 * 14.0, 14.0, 14, 12_000)
        val right = forth.indexOfFirst { !it.wrongDirection }
        assertTrue(right in 6..9, "after $right fixes")
        assertFalse(forth.last().wrongDirection)
    }

    @Test
    fun `slow or short backwards riding is not the wrong direction`() {
        assertFalse(ride(engine(), 3_000.0, -14.0, 12, 0, speed = 2.9).any { it.wrongDirection })
        assertFalse(ride(engine(), 3_000.0, -7.0, 40, 0).any { it.wrongDirection }, "77 m within twelve fixes")
        assertTrue(ride(engine(), 3_000.0, -7.5, 40, 0).any { it.wrongDirection }, "82 m within twelve fixes")
    }

    @Test
    fun `standing the position is held within 8 m or the accuracy`() {
        fun moved(side: Double, acc: Double, speed: Double): Boolean {
            val e = NavigationEngine()
            val a = e.update(fix(0.0, 0, 0.0, null, acc)).display
            return e.update(fix(0.0, 1_000, speed, null, acc, side)).display.point() != a.point()
        }
        assertFalse(moved(7.5, 4.0, 0.9)); assertTrue(moved(8.5, 4.0, 0.9))
        assertFalse(moved(19.0, 20.0, 0.9)); assertTrue(moved(21.0, 20.0, 0.9))
        assertTrue(moved(7.5, 4.0, 1.0), "moving")
    }

    @Test
    fun `after a reset the engine behaves like a new one`() {
        val used = engine()
        for (i in 0 until 12) used.update(fix(4_000.0 - i * 14.0, i * 200L, 14.0, 180.0))
        used.reset()
        val fresh = engine()
        for (i in 0 until 8) {
            // Beside the track: display and prediction depend on heading and turn rate, not on the track
            val f = fix(1_000.0 + i * 10, 2_500L + i * 1_000L, 10.0, 40.0 + i * 10, side = 25.0)
            assertEquals(fresh.update(f), used.update(f), "fix $i")
        }
    }

    @Test
    fun `a reset forgets the far fixes counted for off track`() {
        val e = engine()
        for (i in 0 until 4) assertFalse(e.update(fix(1_000.0, i * 1_000L, side = 60.0)).match!!.offTrack)
        e.reset()
        assertFalse(e.update(fix(1_000.0, 5_000, side = 60.0)).match!!.offTrack)
    }

    @Test
    fun `leaving the track starts the direction check anew`() {
        val e = engine()
        assertFalse(ride(e, 3_000.0, -14.0, 5, 0).last().wrongDirection, "56 m back")
        assertTrue(e.update(fix(2_900.0, 5_000, 10.0, 180.0, side = 1_100.0)).match!!.offTrack)
        assertFalse(ride(e, 2_900.0, -14.0, 5, 6_000).last().wrongDirection)
    }

    @Test
    fun `setting the same track again keeps the state, another one forgets it`() {
        val e = engine()
        assertTrue(ride(e, 3_000.0, -14.0, 12, 0).last().wrongDirection)
        e.setTrack(north, false, emptyList())
        assertTrue(e.update(fix(2_840.0, 12_000, 10.0, 180.0)).wrongDirection)
        e.setTrack(north, true, emptyList())
        assertFalse(e.update(fix(2_830.0, 13_000, 10.0, 180.0)).wrongDirection)
    }

    @Test
    fun `map data belongs to its track and stays when only the direction changes`() {
        val e = engine()
        val station = destination(start, 0.0, 2_000.0).let { FuelStation(it.lat, it.lon, "A") }
        e.setTrackData(buildTrack(90.0 to 500.0), listOf(station), null, null)
        assertNull(e.update(fix(1_000.0, 0)).nextFuel, "data of another track")
        e.setTrackData(north, listOf(station), null, null)
        assertEquals(1_000.0, assertNotNull(e.update(fix(1_000.0, 1_000)).nextFuel).distanceM, 5.0)
        e.setTrack(north, true, emptyList())
        assertEquals(500.0, assertNotNull(e.update(fix(2_500.0, 2_000, bearing = 180.0)).nextFuel).distanceM, 5.0)
        e.setTrack(buildTrack(0.0 to 4_000.0), false, emptyList())
        assertNull(e.update(fix(1_000.0, 3_000)).nextFuel)
    }

    @Test
    fun `near the end within 300 m`() {
        assertFalse(engine().update(fix(4_690.0, 0)).nearEnd)
        assertTrue(engine().update(fix(4_710.0, 0)).nearEnd)
        assertFalse(engine().update(fix(4_990.0, 0, side = 1_100.0)).nearEnd, "off track")
    }

    @Test
    fun `redraw only for visible changes`() {
        val p = DisplayPose(46.0, 14.0, 10.0)
        assertFalse(p.differs(p.copy(lat = 46.0 + 0.5e-7, lon = 14.0 - 0.5e-7, headingDeg = 10.1)))
        assertTrue(p.differs(p.copy(lat = 46.0 - 2e-7)))
        assertTrue(p.differs(p.copy(lon = 14.0 + 2e-7)))
        assertTrue(p.differs(p.copy(headingDeg = 10.3)))
        assertTrue(p.differs(p.copy(headingDeg = null)))
    }
}
