package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Edge cases of the engine's inputs and outputs (Review 18: branch coverage). */
class NavEngineCasesTest {
    private val t = buildTrack(0.0 to 5_000.0, step = 20.0)

    private fun on(along: Double, timeMs: Long, speed: Double? = 15.0, acc: Double? = 4.0, side: Double = 0.0) =
        t.poseAt(along).let { destination(GeoPoint(it.lat, it.lon), 90.0, side) }.let { GpsFix(it.lat, it.lon, speed, 0.0, acc, timeMs) }

    @Test
    fun `a clean fix is passed on as it is, each bad value is cleaned on its own`() {
        val clean = GpsFix(46.0, 14.0, 5.0, 90.0, 3.0, 0L, altitudeM = 500.0)
        assertSame(clean, clean.sanitized())
        assertNull(clean.copy(altitudeM = Double.NaN).sanitized()!!.altitudeM)
        assertEquals(10.0, clean.copy(bearingDeg = 370.0).sanitized()!!.bearingDeg!!, 1e-9)
        assertNull(clean.copy(speedMps = -1.0).sanitized()!!.speedMps)
        assertNull(clean.copy(accuracyM = -1.0).sanitized()!!.accuracyM)
        assertNull(clean.copy(lon = 181.0).sanitized())
        assertNull(clean.copy(lat = Double.NaN).sanitized())
        // The engine refuses what sources must have dropped before
        kotlin.test.assertFailsWith<IllegalArgumentException> { NavigationEngine().update(clean.copy(lat = 91.0)) }
    }

    @Test
    fun `obstacles ahead within 2 km, surface and climb while on the track`() {
        val gate = t.poseAt(3_000.0)
        val ways = listOf(MapWay(doubleArrayOf(t.points.first().lat, t.points.last().lat), doubleArrayOf(t.points.first().lon + 3e-5, t.points.last().lon + 3e-5), mapOf("highway" to "track", "tracktype" to "grade2")))
        val surface = TrackSurface(t, ways, listOf(MapNode(gate.lat, gate.lon, mapOf("barrier" to "gate"))))
        val elevation = ElevationProfile.of(t, DoubleArray(t.points.size) { it.toDouble() })!!
        val e = NavigationEngine().apply {
            setTrack(t, false, emptyList())
            setTrackData(t, listOf(FuelStation(gate.lat, gate.lon, "F")), surface, elevation)
            setTrackData(t, null, null, null) // nothing new: kept
            setTrackData(buildTrack(90.0 to 100.0), null, null, null) // another track's data: ignored
        }
        var s = e.update(on(500.0, 0L))
        assertNull(s.nextObstacle, "2.5 km ahead: not yet")
        assertEquals(SurfaceClass.GRAVEL, s.surface)
        assertNotNull(s.climb); assertNotNull(s.nextFuel)
        s = e.update(on(1_500.0, 100_000L))
        assertEquals(ObstacleKind.GATE, s.nextObstacle?.item?.kind)
        assertEquals(1_500.0, s.nextObstacle!!.distanceM, 30.0)
        // 150 m beside the track: off it – no obstacle, no surface, but fuel and climb still relate to the track
        repeat(8) { s = e.update(on(1_500.0, 101_000L + it * 1_000L, side = 150.0)) }
        assertTrue(s.match!!.offTrack)
        assertNull(s.nextObstacle); assertNull(s.surface); assertNotNull(s.climb)
    }

    @Test
    fun `inaccurate fixes are not snapped, the same time twice counts as a second`() {
        val e = NavigationEngine().apply { setTrack(t, false, emptyList()) }
        repeat(3) { e.update(on(1_000.0 + it * 15.0, it * 1_000L, side = 5.0)) }
        assertTrue(e.update(on(1_045.0, 3_000L, side = 5.0)).snapped)
        assertFalse(e.update(on(1_060.0, 4_000L, acc = 40.0, side = 5.0)).snapped, "40 m accuracy")
        val s = e.update(on(1_075.0, 4_000L, acc = null, side = 5.0))
        assertTrue(s.snapped, "unknown accuracy counts as fine")
        assertEquals(1.0, s.fixIntervalS, 1e-9)
    }

    @Test
    fun `standing without accuracy holds the position within 8 m`() {
        val e = NavigationEngine()
        val a = e.update(GpsFix(46.0, 14.0, 0.0, null, null, 0L))
        val b = e.update(GpsFix(46.00003, 14.0, 0.0, null, null, 1_000L)) // ~3 m
        assertEquals(a.display.lat, b.display.lat, 0.0)
        val c = e.update(GpsFix(46.0002, 14.0, 0.0, null, null, 2_000L)) // ~22 m
        assertEquals(46.0002, c.display.lat, 1e-9)
    }

    @Test
    fun `without a course the prediction follows the smoothed heading, standing it stays`() {
        val e = NavigationEngine()
        e.update(GpsFix(46.0, 14.0, 10.0, 0.0, 4.0, 0L))
        val s = e.update(GpsFix(46.0001, 14.0, 10.0, 0.0, 4.0, 3_000L)) // 3 s gap: no course, but a heading
        assertTrue(s.predicted.lat > s.display.lat)
        val still = NavigationEngine().update(GpsFix(46.0, 14.0, 0.2, null, 4.0, 0L))
        assertEquals(still.display, still.predicted)
    }

    @Test
    fun `interpolation and redraw checks with and without headings`() {
        val a = DisplayPose(46.0, 14.0, null); val b = DisplayPose(46.001, 14.002, 90.0)
        assertEquals(90.0, interpolate(a, b, 0.5).headingDeg)
        assertEquals(90.0, interpolate(b, a, 0.5).headingDeg)
        assertNull(interpolate(a, a.copy(lat = 46.1), 0.5).headingDeg)
        assertEquals(0.0, interpolate(DisplayPose(0.0, 0.0, 350.0), DisplayPose(0.0, 0.0, 10.0), 0.5).headingDeg!!, 1e-9)
        assertEquals(46.0005, interpolate(a, b, 0.5).lat, 1e-12)

        assertFalse(b.differs(b))
        assertTrue(b.differs(b.copy(lat = b.lat + 1e-6)))
        assertTrue(b.differs(b.copy(lon = b.lon + 1e-6)))
        assertTrue(b.differs(b.copy(headingDeg = null)))
        assertTrue(a.differs(a.copy(headingDeg = 10.0)))
        assertFalse(a.differs(a.copy()), "both without heading")
        assertFalse(b.differs(b.copy(headingDeg = 90.1)))
        assertTrue(b.differs(b.copy(headingDeg = 91.0)))
    }

    @Test
    fun `a course from over 2 s ago gives no turn rate - the prediction goes straight`() {
        val e = NavigationEngine()
        val start = GeoPoint(46.0, 14.0)
        e.update(GpsFix(start.lat, start.lon, 10.0, 0.0, 4.0, 0L))
        val p1 = destination(start, 45.0, 20.0)
        e.update(GpsFix(p1.lat, p1.lon, 10.0, 90.0, 4.0, 2_000L))
        val p2 = destination(p1, 90.0, 1.0)
        val s = e.update(GpsFix(p2.lat, p2.lon, 10.0, 90.0, 4.0, 2_100L))
        // The only course far enough back is 2.1 s old: no arc from it, straight along 90°
        val dir = app.ivan.core.bearingDegrees(GeoPoint(s.display.lat, s.display.lon), GeoPoint(s.predicted.lat, s.predicted.lon))
        assertEquals(90.0, dir, 2.0)
    }

    @Test
    fun `gentle bends count as easy curves`() {
        assertEquals(CurveSeverity.EASY, Curve(0.0, 40.0, -35.0, emptyList()).severity)
        assertEquals(CurveSeverity.MEDIUM, Curve(0.0, 40.0, 60.0, emptyList()).severity)
        assertEquals(CurveSeverity.HARD, Curve(0.0, 40.0, -110.0, emptyList()).severity)
    }

    @Test
    fun `points recorded twice, exact north-south and east-west tracks keep their bearing`() {
        fun track(vararg p: Pair<Double, Double>) = app.ivan.core.gpx.Track("t", p.map { app.ivan.core.gpx.TrackPoint(it.first, it.second) })
        val cases = listOf(
            0.0 to track(46.0 to 14.0, 46.0 to 14.0, 46.01 to 14.0, 46.01 to 14.0),
            90.0 to track(0.0 to 14.0, 0.0 to 14.0, 0.0 to 14.01, 0.0 to 14.01),
        )
        for ((bearing, tr) in cases) {
            val e = NavigationEngine().apply { setTrack(tr, false, emptyList()) }
            assertSame(tr, e.followedTrack)
            for (d in listOf(0.0, tr.lengthMeters / 2, tr.lengthMeters)) {
                val p = tr.poseAt(d)
                val s = e.update(GpsFix(p.lat, p.lon, 10.0, bearing, 4.0, 1_000_000L + (d * 100).toLong()))
                assertFalse(s.match!!.offTrack)
                assertEquals(0.0, app.ivan.core.angleDiff(bearing, s.match!!.trackBearingDeg), 0.5)
            }
        }
        // All points in one place: nothing to head for, but no crash either
        val spot = track(46.0 to 14.0, 46.0 to 14.0, 46.0 to 14.0)
        val s = NavigationEngine().apply { setTrack(spot, false, emptyList()) }.update(GpsFix(46.0, 14.0, 10.0, 45.0, 4.0, 0L))
        assertNotNull(s.match)
    }
}
