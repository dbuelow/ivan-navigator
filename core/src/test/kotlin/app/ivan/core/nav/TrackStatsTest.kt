package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackStatsTest {
    private val start = GeoPoint(46.0, 14.0)

    /** [n] points 100 m apart going [bearing]; elevation from [ele] (null = none in the file). */
    private fun track(n: Int, bearing: Double = 0.0, ele: (Int) -> Double? = { null }) =
        Track("t", List(n) { destination(start, bearing, it * 100.0).let { p -> TrackPoint(p.lat, p.lon, ele(it)) } })

    @Test
    fun `length, points, climb from the file and the distance from start to end`() {
        // 2 km north: up 100 m, then down 40 m
        val t = track(21) { if (it <= 10) 500.0 + it * 10 else 600.0 - (it - 10) * 4 }
        val s = TrackStats.of(t)
        assertEquals(2000.0, s.lengthM, 1.0)
        assertEquals(21, s.points)
        assertEquals(100.0, s.upM!!, 15.0)
        assertEquals(40.0, s.downM!!, 15.0)
        assertEquals(600.0, s.topM!!, 10.0)
        assertEquals(2000.0, s.startEndM!!, 1.0)
        assertFalse(s.loop)
    }

    @Test
    fun `no elevation in the file, a loop, and several tracks together`() {
        val flat = TrackStats.of(track(11))
        assertNull(flat.upM); assertNull(flat.downM); assertNull(flat.topM)

        val out = destination(start, 90.0, 1000.0)
        val loop = Track("loop", listOf(TrackPoint(start.lat, start.lon), TrackPoint(out.lat, out.lon), TrackPoint(start.lat + 0.001, start.lon)))
        assertTrue(TrackStats.of(loop).loop)

        val up = track(11) { 500.0 + it * 10 }
        val all = TrackStats.of(listOf(up, up))!!
        assertEquals(2000.0, all.lengthM, 1.0)
        assertEquals(22, all.points)
        assertEquals(2 * TrackStats.of(up).upM!!, all.upM!!, 0.01)
        assertNull(all.startEndM, "no single start and end")
        assertFalse(all.loop)
        // One track without elevation: no climb for the file
        assertNull(TrackStats.of(listOf(up, track(11)))!!.upM)
        assertEquals(1000.0, TrackStats.of(listOf(up))!!.startEndM!!, 1.0)
        assertNull(TrackStats.of(emptyList()))
    }
}
