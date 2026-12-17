package app.ivan.core

import app.ivan.core.download.DemTiles
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import app.ivan.core.nav.CurveDetector
import app.ivan.core.nav.DisplayPose
import app.ivan.core.nav.ElevationProfile
import app.ivan.core.nav.GpsSearch
import app.ivan.core.nav.PoseAnimation
import app.ivan.core.nav.SatelliteReport
import app.ivan.core.nav.TrackMatcher
import app.ivan.core.nav.buildTrack
import app.ivan.core.nav.poseAt
import app.ivan.core.nav.simplifyIndices
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Small edge cases across core (Review 18: branch coverage) – each one a case real files or devices produce. */
class CoreEdgeCasesTest {

    @Test
    fun `positions outside the globe and tracks of one point are refused`() {
        for ((lat, lon) in listOf(-90.1 to 0.0, 90.1 to 0.0, 0.0 to -180.1, 0.0 to 180.1)) {
            assertFailsWith<IllegalArgumentException>("$lat/$lon") { GeoPoint(lat, lon) }
        }
        GeoPoint(-90.0, 180.0); GeoPoint(90.0, -180.0)
        assertFailsWith<IllegalArgumentException> { Track("one", listOf(TrackPoint(46.0, 14.0))) }
    }

    @Test
    fun `simplification of short, flat and doubled tracks`() {
        val two = listOf(TrackPoint(46.0, 14.0), TrackPoint(46.1, 14.0))
        assertContentEquals(intArrayOf(0, 1), simplifyIndices(two, 50.0))
        val three = two + TrackPoint(46.2, 14.0)
        assertContentEquals(intArrayOf(0, 1, 2), simplifyIndices(three, 0.0), "no tolerance: every point")
        assertContentEquals(intArrayOf(0, 2), simplifyIndices(three, 10.0), "a straight line: its ends")
        // A track that comes back to its start (first = last point: no line to measure against)
        val loop = listOf(TrackPoint(46.0, 14.0), TrackPoint(46.01, 14.0), TrackPoint(46.01, 14.01), TrackPoint(46.0, 14.0))
        assertTrue(simplifyIndices(loop, 10.0).size >= 3)
    }

    @Test
    fun `the matcher on a track with repeated points uses the next real segment's direction`() {
        val pts = listOf(TrackPoint(46.0, 14.0), TrackPoint(46.001, 14.0), TrackPoint(46.001, 14.0), TrackPoint(46.001, 14.0), TrackPoint(46.002, 14.0))
        val m = TrackMatcher(Track("r", pts))
        val r = m.update(46.001, 14.00001, 0.0, 10.0, 1.0, 5.0, true)
        assertEquals(111.2, r.alongM, 1.0)
        assertFalse(r.offTrack)
    }

    @Test
    fun `poses on tracks with repeated points`() {
        val t = Track("r", listOf(TrackPoint(46.0, 14.0), TrackPoint(46.0, 14.0), TrackPoint(46.001, 14.0), TrackPoint(46.001, 14.0)))
        val mid = t.poseAt(55.0)
        assertTrue(mid.lat > 46.0 && mid.lat < 46.001)
        assertEquals(0.0, t.poseAt(0.0).bearingDeg, 1.0, "heading north from the first real segment")
        assertEquals(46.001, t.poseAt(1e6).lat, 1e-12)
        assertEquals(0.0, t.poseAt(1e6).bearingDeg, 1.0, "at the end: the last real segment's direction")
        val still = Track("s", listOf(TrackPoint(46.0, 14.0), TrackPoint(46.0, 14.0)))
        assertEquals(46.0, still.poseAt(10.0).lat, 0.0)
        // No curves and no crash on a track that stands still
        assertEquals(0, CurveDetector(still, false).curves.size)
    }

    @Test
    fun `elevation profiles of very short and doubled tracks`() {
        val short = Track("s", listOf(TrackPoint(46.0, 14.0), TrackPoint(46.0001, 14.0))) // ~11 m: one sample
        val p = ElevationProfile.of(short, doubleArrayOf(300.0, 320.0))!!
        assertEquals(1, p.elevations.size)
        assertEquals(300.0, p.elevationAt(5.0))
        assertNull(ElevationProfile.of(short, doubleArrayOf(300.0, Double.NaN)), "a single known value")
        val doubled = Track("d", listOf(TrackPoint(46.0, 14.0), TrackPoint(46.0, 14.0), TrackPoint(46.01, 14.0)))
        // From the doubled point on its own elevation counts: 200 m falling to 100 m over 1.1 km
        assertEquals(155.0, ElevationProfile.of(doubled, doubleArrayOf(100.0, 200.0, 100.0))!!.elevations[10], 1.0)
    }

    @Test
    fun `night and polar day and night`() {
        val june = java.time.ZonedDateTime.parse("2026-06-21T12:00:00Z").toInstant().toEpochMilli()
        assertFalse(isNight(46.05, 14.5, june), "noon")
        assertTrue(isNight(46.05, 14.5, june - 11 * 3_600_000L), "1 am")
        assertTrue(isNight(46.05, 14.5, june + 10 * 3_600_000L), "10 pm")
        assertFalse(isNight(78.0, 15.0, june - 11 * 3_600_000L), "midnight sun")
        assertTrue(isNight(-78.0, 15.0, june), "polar night")
    }

    @Test
    fun `pose animation before, during and after a leg`() {
        val a = PoseAnimation()
        assertFailsWith<IllegalStateException> { a.at(0L) }
        a.newLeg(DisplayPose(46.0, 14.0, 0.0), DisplayPose(46.001, 14.0, 0.0), 0L, 1_000L)
        assertFalse(a.arrived(500_000_000L))
        assertTrue(a.arrived(1_000_000_000L))
        assertEquals(46.0005, a.at(500_000_000L).lat, 1e-9)
    }

    @Test
    fun `satellite reports with missing orbit flags, the search window and empty reports`() {
        assertEquals(SatelliteReport(3, 1, 30.0), SatelliteReport.of(listOf(30.0, 30.0, 30.0, 0.0), listOf(true)))
        val s = GpsSearch()
        s.update(0L, SatelliteReport(8, 0, 30.0))
        // Long after: the old sample has left the window, nothing is heard any more
        assertEquals(0, s.update(120_000L, SatelliteReport.NONE).found)
    }

    @Test
    fun `elevation tiles at the date line and the poles`() {
        assertEquals(listOf("N59E179"), DemTiles.tilesFor(59.5, 179.5, 70.0, 181.0))
        assertEquals(listOf("S60W180"), DemTiles.tilesFor(-75.0, -181.0, -59.5, -179.5))
        assertEquals(listOf<String>(), DemTiles.tilesFor(46.0, 15.5, 46.5, 14.5), "an empty box (west edge east of the east edge)")
    }

    @Test
    fun `riding away from the track counts only with a precise fix, switching direction twice is one switch`() {
        val t = buildTrack(0.0 to 2_000.0)
        fun leaves(acc: Double, from: Double): Boolean {
            val m = TrackMatcher(t)
            m.reversed = false // unchanged: nothing reset
            val p = t.poseAt(500.0)
            m.update(p.lat, p.lon, 0.0, 10.0, 1.0, acc, true)
            m.reversed = true; m.reversed = true; m.reversed = false
            return (0..4).map { i ->
                val q = destination(GeoPoint(p.lat, p.lon), 90.0, from + i * 3.0) // growing by 3 m a fix
                m.update(q.lat, q.lon, 90.0, 10.0, 1.0, acc, true).offTrack
            }.last()
        }
        assertTrue(leaves(4.0, 31.0), "precise fixes moving away: off the track before 50 m")
        assertFalse(leaves(30.0, 31.0), "30 m accuracy: moving away is not trusted")
        assertFalse(leaves(30.0, 46.0), "… also beyond 1.5 × the accuracy, until 5 fixes are far away")
    }
}
