package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.distanceMeters
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Receivers with 5–10 fixes a second: smoother arrow, same decisions as at 1 Hz. */
class NavFixRateTest {

    private val start = GeoPoint(46.0, 14.5)

    /** Fixes every [stepMs] on a straight line (bearing 30°) at [speed] m/s. */
    private fun straight(stepMs: Long, speed: Double, n: Int) = (0 until n).map { i ->
        val p = destination(start, 30.0, speed * i * stepMs / 1000.0)
        GpsFix(p.lat, p.lon, speed, 30.0, 5.0, i * stepMs)
    }

    @Test
    fun `fix rate is detected from the fixes`() {
        for ((stepMs, expected) in listOf(1000L to 1.0, 200L to 0.2, 100L to 0.1)) {
            val e = NavigationEngine()
            val s = straight(stepMs, 10.0, 20).map(e::update).last()
            assertEquals(expected, s.fixIntervalS, 1e-9, "fixes every $stepMs ms")
        }
    }

    @Test
    fun `at 10 Hz the arrow is predicted to the next fix, not a second ahead`() {
        val fixes = straight(100L, 15.0, 30)
        val e = NavigationEngine()
        val states = fixes.map(e::update)
        for (i in 10 until fixes.size - 1) {
            val p = states[i].predicted
            val miss = distanceMeters(GeoPoint(p.lat, p.lon), GeoPoint(fixes[i + 1].lat, fixes[i + 1].lon))
            assertTrue(miss < 0.05, "fix $i: predicted ${"%.2f".format(miss)} m off the next position")
        }
    }

    @Test
    fun `at 10 Hz the predicted position follows a roundabout`() {
        val radius = 15.0; val speed = 5.5
        val stepDeg = Math.toDegrees(speed / radius) / 10.0
        val fixes = (0 until 60).map { i ->
            val a = i * stepDeg
            val p = destination(start, a, radius)
            GpsFix(p.lat, p.lon, speed, (a + 90.0) % 360.0, 5.0, i * 100L)
        }
        val e = NavigationEngine()
        val states = fixes.map(e::update)
        for (i in 10 until fixes.size - 1) {
            val p = states[i].predicted
            val miss = distanceMeters(GeoPoint(p.lat, p.lon), GeoPoint(fixes[i + 1].lat, fixes[i + 1].lon))
            assertTrue(miss < 0.05, "fix $i: predicted ${"%.2f".format(miss)} m off the next position")
        }
    }

    @Test
    fun `off-track at 10 Hz takes as long as at 1 Hz`() {
        val t = buildTrack(0.0 to 3000.0, start = start)
        fun firstOffTrackMs(stepMs: Long): Long? {
            val e = NavigationEngine().apply { setTrack(t, false, emptyList()) }
            var ms = 0L
            while (ms <= 10_000L) {
                val on = t.poseAt(1000.0 + 10.0 * ms / 1000.0)
                val p = destination(GeoPoint(on.lat, on.lon), 90.0, 70.0) // 70 m beside the track, riding along it
                if (assertNotNull(e.update(GpsFix(p.lat, p.lon, 10.0, 0.0, 5.0, ms)).match).offTrack) return ms
                ms += stepMs
            }
            return null
        }
        val oneHz = assertNotNull(firstOffTrackMs(1000L))
        val tenHz = assertNotNull(firstOffTrackMs(100L))
        assertEquals(4_000L, oneHz)
        assertTrue(tenHz in 3_900L..4_200L, "10 Hz: off-track after $tenHz ms")
    }

    @Test
    fun `wrong direction is detected at 10 Hz`() {
        val t = buildTrack(0.0 to 3000.0, start = start, step = 20.0)
        val e = NavigationEngine().apply { setTrack(t, false, emptyList()) }
        var s: NavState? = null
        for (i in 0..200) {
            s = e.update(GpsFix(t.poseAt(2500.0 - i * 1.0).lat, t.poseAt(2500.0 - i * 1.0).lon, 10.0, 180.0, 5.0, i * 100L))
            if (i == 50) assertFalse(s.wrongDirection) // 50 m back – not yet
        }
        assertTrue(s!!.wrongDirection)
    }

    @Test
    fun `heading turns as fast per second at 10 Hz as at 1 Hz`() {
        val once = HeadingFilter().apply { update(0.0, 10.0) }.update(90.0, 10.0, 1.0)!!
        val tenTimes = HeadingFilter().apply { update(0.0, 10.0) }.let { f -> (1..10).map { f.update(90.0, 10.0, 0.1)!! }.last() }
        assertEquals(once, tenTimes, 1e-9)
    }

    @Test
    fun `far from a long track the whole track is searched only about once a second at 10 Hz`() {
        val t = buildTrack(0.0 to 3000.0, start = start)
        val m = TrackMatcher(t)
        val far = destination(start, 270.0, 20_000.0) // beyond the search grid: every segment is checked
        var match: TrackMatch? = null
        for (i in 0 until 100) { // 10 s at 10 Hz, every 10th fix decides
            val p = destination(far, 0.0, i * 1.0)
            match = m.update(p.lat, p.lon, 0.0, 10.0, 0.1, 5.0, decide = i % 10 == 0)
        }
        assertEquals(10, m.globalSearches)
        assertEquals(20_000.0, assertNotNull(match).distanceToTrackM, 50.0)

        // Back on the track somewhere else: found again within a second
        var i = 100
        var found: Int? = null
        while (found == null && i < 130) {
            val on = t.poseAt(2500.0 + (i - 100) * 1.0)
            if (abs(m.update(on.lat, on.lon, 0.0, 10.0, 0.1, 5.0, decide = i % 10 == 0).alongM - (2500.0 + (i - 100))) < 5.0) found = i
            i++
        }
        assertTrue(found != null && found - 100 <= 10, "found again after ${found?.minus(100)} fixes")
    }

    @Test
    fun `the fix rate is the median of recent gaps, pauses and lost fixes do not change it`() {
        val e = NavigationEngine()
        val fixes = straight(200L, 10.0, 12)
        assertEquals(1.0, e.update(fixes[0]).fixIntervalS, "unknown before the second fix")
        fixes.drop(1).forEach(e::update)
        // Five fixes after 10 s pauses each (a tunnel, a stop with GPS off): over 2 s, left out
        var t = fixes.last().receivedAtMs
        repeat(5) { t += 10_000; assertEquals(0.2, e.update(fixes.last().copy(receivedAtMs = t)).fixIntervalS, 1e-9) }
        // Single slow gaps (1.5 s, counted) are outvoted by the median
        t += 1_500; e.update(fixes.last().copy(receivedAtMs = t))
        t += 200; assertEquals(0.2, e.update(fixes.last().copy(receivedAtMs = t)).fixIntervalS, 1e-9)
        // Only the last 9 gaps count: after 9 at 1 s the rate is 1 Hz
        repeat(9) { t += 1_000; e.update(fixes.last().copy(receivedAtMs = t)) }
        assertEquals(1.0, e.update(fixes.last().copy(receivedAtMs = t + 1_000)).fixIntervalS, 1e-9)
    }

    @Test
    fun `the fix rate is clamped to 20 Hz and 1 Hz`() {
        val fast = NavigationEngine()
        assertEquals(0.05, straight(20L, 10.0, 15).map(fast::update).last().fixIntervalS, 1e-9)
        val slow = NavigationEngine()
        assertEquals(1.0, straight(1_800L, 10.0, 15).map(slow::update).last().fixIntervalS, 1e-9, "1.8 s gaps count, but read as 1 Hz")
        // After a reset (replay jump) the rate is learnt again
        slow.reset()
        assertEquals(1.0, slow.update(straight(200L, 10.0, 1)[0]).fixIntervalS)
    }

    @Test
    fun `wrong direction is detected at 5 Hz after about the same distance as at 1 Hz`() {
        val t = buildTrack(0.0 to 3000.0, start = start, step = 20.0)
        fun metresBackUntilWrong(stepMs: Long): Double? {
            val e = NavigationEngine().apply { setTrack(t, false, emptyList()) }
            var ms = 0L
            while (ms <= 60_000L) {
                val back = 10.0 * ms / 1000.0
                val p = t.poseAt(2500.0 - back)
                if (e.update(GpsFix(p.lat, p.lon, 10.0, 180.0, 5.0, ms)).wrongDirection) return back
                ms += stepMs
            }
            return null
        }
        val oneHz = assertNotNull(metresBackUntilWrong(1_000L))
        val fiveHz = assertNotNull(metresBackUntilWrong(200L))
        assertTrue(oneHz in 80.0..130.0, "1 Hz: $oneHz m")
        assertTrue(abs(fiveHz - oneHz) <= 15.0, "5 Hz: $fiveHz m, 1 Hz: $oneHz m")
    }
}
