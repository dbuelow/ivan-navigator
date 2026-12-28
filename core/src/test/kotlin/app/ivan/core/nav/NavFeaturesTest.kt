package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.gpx.TrackPoint
import app.ivan.core.gpx.Waypoint
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavFeaturesTest {

    // ---------- matcher robustness ----------

    @Test
    fun `distances are correct on a very long north-south track`() {
        // 58° → 71° north (like TET Norway), point every 500 m
        val t = buildTrack(0.0 to 1_450_000.0, start = GeoPoint(58.0, 10.0), step = 500.0)
        for (along in listOf(5_000.0, 700_000.0, 1_440_000.0)) {
            val p = t.poseAt(along)
            val off = destination(GeoPoint(p.lat, p.lon), 90.0, 50.0)
            val r = TrackMatcher(t).update(off.lat, off.lon, 0.0, 10.0)
            assertEquals(50.0, r.distanceToTrackM, 1.5, "at ${along / 1000} km")
            assertEquals(270.0, r.bearingToTrackDeg, 2.0)
        }
    }

    @Test
    fun `poor GPS accuracy widens the off-track threshold`() {
        val t = buildTrack(0.0 to 3000.0)
        val base = t.poseAt(1000.0)
        val off = destination(GeoPoint(base.lat, base.lon), 90.0, 70.0)
        val m = TrackMatcher(t)
        repeat(10) { assertFalse(m.update(off.lat, off.lon, 0.0, 5.0, accuracyM = 60.0).offTrack) } // threshold 90 m
        val m2 = TrackMatcher(t)
        repeat(10) { assertFalse(m2.update(off.lat, off.lon, 0.0, 5.0, accuracyM = 150.0).offTrack) } // unusable fix
        val m3 = TrackMatcher(t)
        repeat(5) { m3.update(off.lat, off.lon, 0.0, 5.0, accuracyM = 5.0) }
        assertTrue(m3.update(off.lat, off.lon, 0.0, 5.0, accuracyM = 5.0).offTrack)
    }

    @Test
    fun `riding away from the track triggers early`() {
        val t = buildTrack(0.0 to 3000.0)
        val m = TrackMatcher(t)
        val base = t.poseAt(1000.0)
        val results = listOf(10.0, 18.0, 26.0, 34.0).map { d ->
            val p = destination(GeoPoint(base.lat, base.lon), 90.0, d)
            m.update(p.lat, p.lon, 90.0, 5.0, accuracyM = 5.0).offTrack
        }
        assertEquals(listOf(false, false, false, true), results)
    }

    @Test
    fun `real time gap keeps progress after a tunnel`() {
        val t = buildTrack(0.0 to 1000.0, 90.0 to 400.0, 270.0 to 400.0, 0.0 to 3000.0) // spur at km 1
        val m = TrackMatcher(t)
        for (d in 0..900 step 10) t.poseAt(d.toDouble()).let { m.update(it.lat, it.lon, 0.0, 10.0) }
        // 100 s without GPS at 10 m/s, then reappear at 2.7 km (after the spur)
        val p = t.poseAt(2700.0)
        val r = m.update(p.lat, p.lon, 0.0, 10.0, dtSeconds = 100.0)
        assertEquals(2700.0, r.alongM, 5.0)
    }

    // ---------- simplification ----------

    @Test
    fun `simplify keeps corners and drops straight points`() {
        val t = buildTrack(0.0 to 1000.0, 90.0 to 1000.0)
        val idx = simplifyIndices(t.points, 5.0)
        assertEquals(3, idx.size)
        assertEquals(0, idx.first()); assertEquals(t.points.size - 1, idx.last())
        assertEquals(t.points.size, simplifyIndices(t.points, 0.0).size)
    }

    // ---------- curves ----------

    @Test
    fun `right angle corner is one medium right curve`() {
        val t = buildTrack(0.0 to 1000.0, 90.0 to 1000.0, step = 10.0)
        val c = CurveDetector(t, reversed = false).curves.single()
        assertEquals(90.0, c.angleDeg, 10.0)
        assertFalse(c.isLeft)
        assertEquals(CurveSeverity.MEDIUM, c.severity)
        assertTrue(c.startM in 940.0..1000.0, "start ${c.startM}")
    }

    @Test
    fun `hairpin is a hard curve and reversing flips the side`() {
        val t = buildTrack(0.0 to 500.0, 270.0 to 30.0, 180.0 to 500.0, step = 10.0)
        val fwd = CurveDetector(t, reversed = false).curves.single()
        assertTrue(fwd.isLeft); assertEquals(CurveSeverity.HARD, fwd.severity); assertEquals(-180.0, fwd.angleDeg, 15.0)
        val rev = CurveDetector(t, reversed = true).curves.single()
        assertFalse(rev.isLeft)
    }

    @Test
    fun `gentle bends and gps zig-zag are ignored, S-curve gives two curves`() {
        assertTrue(CurveDetector(buildTrack(0.0 to 1000.0, 20.0 to 1000.0, step = 10.0), false).curves.isEmpty())
        // straight line with ±3 m zig-zag every 15 m
        val base = buildTrack(0.0 to 2000.0, step = 15.0)
        val zig = base.points.mapIndexed { i, p ->
            destination(GeoPoint(p.lat, p.lon), 90.0, if (i % 2 == 0) 3.0 else -3.0).let { TrackPoint(it.lat, it.lon) }
        }
        assertTrue(CurveDetector(app.ivan.core.gpx.Track("z", zig), false).curves.isEmpty())
        val s = CurveDetector(buildTrack(0.0 to 500.0, 90.0 to 300.0, 0.0 to 500.0, step = 10.0), false).curves
        assertEquals(2, s.size)
        assertTrue(!s[0].isLeft && s[1].isLeft)
    }

    @Test
    fun `an S-bend is two curves with their full angles, also close together`() {
        for (deg in listOf(60.0, 90.0, 120.0, 150.0)) for (reversed in listOf(false, true)) {
            val c = CurveDetector(buildTrack(0.0 to 300.0, deg to 40.0, 0.0 to 300.0, step = 10.0), reversed).curves
            assertEquals(2, c.size, "$deg° reversed=$reversed")
            assertTrue(c[0].isLeft != c[1].isLeft)
            c.forEach { assertEquals(deg, abs(it.angleDeg), 2.0) }
        }
        // 30 m apart the smoothing takes some of the angle, but both are announced
        assertEquals(listOf(CurveSeverity.HARD, CurveSeverity.HARD),
            CurveDetector(buildTrack(0.0 to 300.0, 150.0 to 30.0, 0.0 to 300.0, step = 10.0), false).curves.map { it.severity })
    }

    @Test
    fun `a curve's shape holds every step of its angle, over a short straight part too`() {
        val single = CurveDetector(buildTrack(0.0 to 300.0, 90.0 to 300.0, step = 10.0), false).curves.single()
        assertEquals(single.angleDeg, single.shape.sum(), 1e-9)
        assertTrue(single.shape.first() >= CurveDetector.MIN_TURN_PER_STEP && single.shape.last() >= CurveDetector.MIN_TURN_PER_STEP)
        // Same side again after 60 m: one curve, after 100 m: two
        assertEquals(120.0, CurveDetector(buildTrack(0.0 to 300.0, 60.0 to 60.0, 120.0 to 300.0, step = 10.0), false).curves.single().angleDeg, 2.0)
        assertEquals(2, CurveDetector(buildTrack(0.0 to 300.0, 60.0 to 100.0, 120.0 to 300.0, step = 10.0), false).curves.size)
    }

    // ---------- waypoints ----------

    @Test
    fun `next waypoint ahead in both directions`() {
        val t = buildTrack(0.0 to 5000.0)
        val w1 = t.poseAt(1000.0).let { destination(GeoPoint(it.lat, it.lon), 90.0, 50.0) }
        val w2 = t.poseAt(4000.0).let { destination(GeoPoint(it.lat, it.lon), 90.0, 100.0) }
        val far = t.poseAt(2000.0).let { destination(GeoPoint(it.lat, it.lon), 90.0, 2000.0) }
        val idx = WaypointIndex(t, listOf(Waypoint(w1.lat, w1.lon, "A", null), Waypoint(w2.lat, w2.lon, "B", null), Waypoint(far.lat, far.lon, "far", null)))
        assertEquals(listOf("A", "B"), idx.onTrack.map { it.item.name })
        val ahead = idx.nextAhead(2500.0, reversed = false)!!
        assertEquals("B", ahead.waypoint.name); assertEquals(1500.0, ahead.distanceM, 5.0)
        assertEquals("A", idx.nextAhead(2500.0, reversed = true)!!.waypoint.name)
        assertNull(idx.nextAhead(4500.0, reversed = false))
    }

    // ---------- engine ----------

    private fun fix(p: Pose, speed: Double, bearing: Double, t: Long, acc: Double = 5.0) =
        GpsFix(p.lat, p.lon, speed, bearing, acc, t)

    @Test
    fun `engine snaps to the track, predicts ahead and reports the next curve`() {
        val t = buildTrack(0.0 to 2000.0, 90.0 to 1000.0, step = 20.0)
        val e = NavigationEngine().apply { setTrack(t, false, emptyList()) }
        var s: NavState? = null
        for (i in 0..50) {
            val d = i * 10.0
            val p = t.poseAt(d)
            val noisy = destination(GeoPoint(p.lat, p.lon), 90.0, 6.0) // 6 m beside the track
            s = e.update(GpsFix(noisy.lat, noisy.lon, 10.0, 0.0, 5.0, i * 1000L))
        }
        s!!
        assertTrue(s.snapped)
        assertEquals(t.poseAt(500.0).lon, s.display.lon, 1e-6) // snapped onto the line
        assertEquals(0.0, s.display.headingDeg!!, 1.0)
        assertTrue(s.predicted.lat > s.display.lat) // 1 s ahead (north)
        val c = assertNotNull(s.nextCurve)
        assertEquals(1500.0, c.distanceM, 80.0)
        assertFalse(c.curve.isLeft)
    }

    @Test
    fun `engine detects riding against the track direction`() {
        val t = buildTrack(0.0 to 3000.0, step = 20.0)
        val e = NavigationEngine().apply { setTrack(t, false, emptyList()) }
        var s: NavState? = null
        for (i in 0..20) s = e.update(fix(t.poseAt(2500.0 - i * 10.0), 10.0, 180.0, i * 1000L))
        assertTrue(s!!.wrongDirection)
        assertNull(s.nextCurve)
        // reversing the track clears it
        e.setTrack(t, true, emptyList())
        s = e.update(fix(t.poseAt(2280.0), 10.0, 180.0, 22_000L))
        assertFalse(s.wrongDirection)
    }

    @Test
    fun `interpolation takes the short way around north`() {
        val a = DisplayPose(46.0, 14.0, 350.0); val b = DisplayPose(46.0, 14.0, 10.0)
        assertEquals(0.0, interpolate(a, b, 0.5).headingDeg!!, 1e-9)
        assertTrue(abs(interpolate(a, b, 0.25).headingDeg!! - 355.0) < 1e-9)
    }
}

class RealTrackCurvesTest {
    /** Real tracks (not in the repo): curve density must be plausible, not noise driven. */
    @Test
    fun `curve statistics on real TET and ACT tracks`() {
        val dir = java.io.File(System.getProperty("ivan.testdata") ?: return, "gpx")
        listOf("TETSLO.gpx", "ACTHR.gpx").map { java.io.File(dir, it) }.filter { it.exists() }.forEach { f ->
            val gpx = f.inputStream().buffered().use { app.ivan.core.gpx.GpxParser.parse(it) }
            gpx.tracks.forEach { t ->
                val c = CurveDetector(t, false).curves
                val km = t.lengthMeters / 1000
                val bySev = c.groupingBy { it.severity }.eachCount()
                println("${t.name}: ${"%.0f".format(km)} km, ${c.size} curves (${"%.2f".format(c.size / km)}/km) $bySev")
                assertTrue(c.size / km < 4.0, "${t.name}: implausibly many curves")
            }
        }
    }
}
