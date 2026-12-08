package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.gpx.GpxParser
import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrackMatcherTest {

    private fun build(vararg legs: Pair<Double, Double>) = buildTrack(*legs)

    /**
     * Rides the track (1 s steps, [speed] m/s), optionally with GPS noise, and checks the matching.
     * Criteria (realistic for tight switchbacks where hairpins are only 20–60 m apart):
     * - never falsely off track
     * - at least 99 % of fixes with an along-track error < [toleranceM]
     * - no error > [maxErrorM], no mismatch phase longer than [maxBadRun] fixes
     */
    private fun drive(
        track: Track, speed: Double = 12.0, noiseM: Double = 0.0, reversed: Boolean = false,
        toleranceM: Double = 30.0, maxErrorM: Double = 150.0, maxBadRun: Int = 5,
    ): String {
        val m = TrackMatcher(track, reversed)
        val heading = HeadingFilter()
        val rnd = Random(42)
        var d = if (reversed) track.lengthMeters else 0.0
        val step = if (reversed) -speed else speed
        var maxErr = 0.0; var worstAt = 0.0
        var total = 0; var bad = 0; var run = 0; var maxRun = 0
        while (d in 0.0..track.lengthMeters) {
            val pose = track.poseAt(d)
            val travel = if (reversed) (pose.bearingDeg + 180) % 360 else pose.bearingDeg
            val noisy = destination(GeoPoint(pose.lat, pose.lon), rnd.nextDouble(0.0, 360.0), rnd.nextDouble(0.0, noiseM))
            val h = heading.update(travel, speed)
            val r = m.update(noisy.lat, noisy.lon, h, speed)
            val err = kotlin.math.abs(r.alongM - d)
            if (err > maxErr) { maxErr = err; worstAt = d }
            total++
            if (err >= toleranceM) { bad++; run++; maxRun = maxOf(maxRun, run) } else run = 0
            assertFalse(r.offTrack, "${track.name}: unexpected off-track at ${d.toInt()} m")
            d += step
        }
        val stats = "${track.name}: fixes=$total bad=$bad (${"%.2f".format(100.0 * bad / total)} %) maxRun=$maxRun maxErr=${maxErr.toInt()} m at ${worstAt.toInt()} m"
        println(stats)
        assertTrue(bad <= total / 100, "too many mismatches – $stats")
        assertTrue(maxErr < maxErrorM, "error too large – $stats")
        assertTrue(maxRun <= maxBadRun, "mismatch lasts too long – $stats")
        return stats
    }

    @Test
    fun `straight track and remaining distance`() {
        val t = build(0.0 to 2000.0)
        val m = TrackMatcher(t)
        val p = t.poseAt(500.0)
        val r = m.update(p.lat, p.lon, 0.0, 10.0)
        assertEquals(500.0, r.alongM, 1.0)
        assertEquals(1500.0, r.remainingM, 1.0)
        assertEquals(0.0, r.trackBearingDeg, 1.0)
        assertTrue(r.distanceToTrackM < 1.0)
    }

    @Test
    fun `out and back on the same road is followed correctly`() {
        // 1 km north, an 800 m spur east and back, then on north
        val t = build(0.0 to 1000.0, 90.0 to 800.0, 270.0 to 800.0, 0.0 to 1000.0)
        drive(t, noiseM = 8.0)
    }

    @Test
    fun `figure eight crossing does not jump to the other branch`() {
        // square loop that crosses its own approach
        val t = build(0.0 to 1500.0, 90.0 to 600.0, 180.0 to 600.0, 270.0 to 1200.0, 0.0 to 600.0, 90.0 to 1200.0)
        drive(t, noiseM = 8.0)
    }

    @Test
    fun `reverse direction`() {
        val t = build(0.0 to 1000.0, 90.0 to 800.0, 270.0 to 800.0, 0.0 to 1000.0)
        drive(t, noiseM = 5.0, reversed = true)
        val m = TrackMatcher(t, reversed = true)
        val p = t.poseAt(500.0)
        val r = m.update(p.lat, p.lon, 180.0, 10.0)
        assertEquals(500.0, r.remainingM, 1.0)
        assertEquals(180.0, r.trackBearingDeg, 1.0)
    }

    @Test
    fun `clearly far away is off track from the first fix`() {
        val t = build(0.0 to 2000.0)
        val start = t.points.first()
        // Following a track 680 km away (e.g. at home): no "on track" guidance, not even for a few fixes
        val far = destination(GeoPoint(start.lat, start.lon), 315.0, 680_000.0)
        assertTrue(TrackMatcher(t).update(far.lat, far.lon, null, 0.0, accuracyM = 5.0).offTrack)
        // Also with a poor cold-start fix: 2 km away with 150 m accuracy is certainly not on the track
        val near = destination(GeoPoint(start.lat, start.lon), 270.0, 2_000.0)
        assertTrue(TrackMatcher(t).update(near.lat, near.lon, null, 0.0, accuracyM = 150.0).offTrack)
        // But a few hundred metres with a poor fix still waits for confirmation
        val close = destination(GeoPoint(start.lat, start.lon), 270.0, 300.0)
        assertFalse(TrackMatcher(t).update(close.lat, close.lon, null, 0.0, accuracyM = 150.0).offTrack)
    }

    @Test
    fun `off track needs several far fixes and clears with hysteresis`() {
        val t = build(0.0 to 3000.0)
        val m = TrackMatcher(t, offTrackEnterM = 50.0, offTrackExitM = 30.0, offTrackEnterFixes = 5)
        val base = t.poseAt(1000.0)
        val off = destination(GeoPoint(base.lat, base.lon), 90.0, 80.0)
        repeat(4) { assertFalse(m.update(off.lat, off.lon, 0.0, 5.0).offTrack) }
        val r = m.update(off.lat, off.lon, 0.0, 5.0)
        assertTrue(r.offTrack)
        assertEquals(80.0, r.distanceToTrackM, 2.0)
        assertEquals(270.0, r.bearingToTrackDeg, 2.0) // back to the west
        val near = destination(GeoPoint(base.lat, base.lon), 90.0, 40.0)
        assertTrue(m.update(near.lat, near.lon, 0.0, 5.0).offTrack) // 40 m: still off track (hysteresis)
        val on = destination(GeoPoint(base.lat, base.lon), 90.0, 10.0)
        assertFalse(m.update(on.lat, on.lon, 0.0, 5.0).offTrack)
    }

    @Test
    fun `recovers after long detour`() {
        val t = build(0.0 to 5000.0)
        val m = TrackMatcher(t)
        m.update(t.poseAt(100.0).lat, t.poseAt(100.0).lon, 0.0, 10.0)
        // detour: reappears at km 4
        val p = t.poseAt(4000.0)
        val r = m.update(p.lat, p.lon, 0.0, 10.0)
        assertEquals(4000.0, r.alongM, 5.0)
    }

    @Test
    fun `far away from track (approach) gives distance and direction`() {
        val t = build(0.0 to 2000.0)
        val m = TrackMatcher(t)
        val start = GeoPoint(t.points.first().lat, t.points.first().lon)
        val far = destination(start, 180.0, 120_000.0) // 120 km south
        val r = m.update(far.lat, far.lon, null, null)
        assertEquals(120_000.0, r.distanceToTrackM, 500.0)
        assertEquals(0.0, r.bearingToTrackDeg, 1.0)
        assertEquals(0.0, r.alongM, 1.0)
    }

    /** Real tracks from testdata (not in the repo): complete ride with GPS noise. */
    @Test
    fun `real TET and ACT tracks are followed end to end`() {
        val dir = File(System.getProperty("ivan.testdata") ?: return, "gpx")
        listOf("TETSLO.gpx", "ACTHR.gpx").map { File(dir, it) }.filter { it.exists() }.forEach { f ->
            val gpx = f.inputStream().buffered().use { GpxParser.parse(it) }
            gpx.tracks.forEach { track ->
                drive(track, speed = 11.0, noiseM = 8.0)
            }
        }
    }
}
