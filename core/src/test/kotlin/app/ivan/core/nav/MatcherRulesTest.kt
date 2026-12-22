package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.distanceMeters
import app.ivan.core.gpx.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The limits of the off-track and matching rules, each checked just below and just above. */
class MatcherRulesTest {
    private val start = GeoPoint(46.0, 14.0)
    private val north = buildTrack(0.0 to 5_000.0)

    private fun beside(along: Double, side: Double) = destination(destination(start, 0.0, along), 90.0, side)

    private fun TrackMatcher.at(p: GeoPoint, heading: Double? = null, acc: Double? = 5.0, speed: Double? = 0.0, decide: Boolean = true) =
        update(p.lat, p.lon, heading, speed, accuracyM = acc, decide = decide)

    /** Number of equal fixes [side] m beside the track until off track (null = not within 12). */
    private fun fixesUntilOff(side: Double, acc: Double?): Int? {
        val m = TrackMatcher(north)
        return (1..12).firstOrNull { m.at(beside(1_000.0, side), acc = acc).offTrack }
    }

    @Test
    fun `off track needs five fixes beyond 50 m, or beyond one and a half times the accuracy`() {
        assertNull(fixesUntilOff(48.0, 5.0))
        assertEquals(5, fixesUntilOff(52.0, 5.0))
        assertEquals(5, fixesUntilOff(52.0, null))
        assertNull(fixesUntilOff(86.0, 60.0))
        assertEquals(5, fixesUntilOff(94.0, 60.0))
    }

    @Test
    fun `clearly away counts at once beyond 1 km, with a poor fix beyond three times its accuracy`() {
        assertEquals(5, fixesUntilOff(990.0, 5.0))
        assertEquals(1, fixesUntilOff(1_010.0, 5.0))
        assertNull(fixesUntilOff(1_450.0, 500.0))
        assertEquals(1, fixesUntilOff(1_550.0, 500.0))
    }

    @Test
    fun `fixes worse than 100 m decide nothing`() {
        assertNull(fixesUntilOff(400.0, 101.0))
        assertEquals(5, fixesUntilOff(400.0, 100.0))
        val m = TrackMatcher(north)
        assertTrue(m.at(beside(1_000.0, 1_100.0)).offTrack)
        assertTrue(m.at(beside(1_000.0, 0.0), acc = 101.0).offTrack, "a poor fix does not clear the state either")
        assertFalse(m.at(beside(1_000.0, 0.0), acc = 100.0).offTrack)
    }

    @Test
    fun `back on the track below 30 m or within the accuracy`() {
        fun backAt(side: Double, acc: Double): Boolean {
            val m = TrackMatcher(north)
            assertTrue(m.at(beside(1_000.0, 1_100.0)).offTrack)
            return !m.at(beside(1_000.0, side), acc = acc).offTrack
        }
        assertFalse(backAt(32.0, 5.0)); assertTrue(backAt(28.0, 5.0))
        assertFalse(backAt(47.0, 45.0)); assertTrue(backAt(43.0, 45.0))
    }

    @Test
    fun `riding away counts early only when growing by 2 m a fix, beyond 30 m and with a good fix`() {
        fun off(acc: Double, vararg sides: Double): Boolean {
            val m = TrackMatcher(north)
            return sides.map { m.at(beside(1_000.0, it), acc = acc).offTrack }.last()
        }
        assertTrue(off(5.0, 10.0, 18.0, 26.0, 34.0))
        assertFalse(off(5.0, 18.0, 26.0, 34.0), "three fixes are not enough")
        assertFalse(off(5.0, 2.0, 10.0, 18.0, 28.0), "still within 30 m")
        assertFalse(off(5.0, 30.0, 31.5, 33.0, 34.5), "distance hardly grows")
        assertFalse(off(5.0, 40.0, 35.0, 42.0, 48.0), "not growing all the time")
        assertTrue(off(24.0, 20.0, 27.0, 34.0, 41.0)); assertFalse(off(26.0, 20.0, 27.0, 34.0, 41.0))
        assertFalse(off(24.0, 14.0, 21.0, 28.0, 35.0), "within 1.5 times the accuracy")
    }

    @Test
    fun `changing the direction and reset forget the earlier fixes`() {
        val sides = listOf(10.0, 18.0, 26.0)
        fun ridden() = TrackMatcher(north).also { m -> sides.forEach { m.at(beside(1_000.0, it)) } }
        assertTrue(ridden().at(beside(1_000.0, 34.0)).offTrack)
        assertFalse(ridden().also { it.reset() }.at(beside(1_000.0, 34.0)).offTrack)
        assertFalse(ridden().also { it.reversed = true }.at(beside(1_000.0, 34.0)).offTrack)
        assertTrue(ridden().also { it.reversed = false }.at(beside(1_000.0, 34.0)).offTrack, "same direction: nothing changes")

        val far = TrackMatcher(north); far.at(beside(1_000.0, 1_100.0)); far.reversed = true
        assertFalse(far.at(beside(1_000.0, 40.0)).offTrack)
        assertTrue(far.reversed)
    }

    @Test
    fun `figures and nearest point in both directions`() {
        val p = beside(1_000.0, 40.0)
        val f = TrackMatcher(north).at(p)
        val r = TrackMatcher(north, reversed = true).at(p)
        assertEquals(1_000.0, f.doneM, 2.0); assertEquals(4_000.0, f.remainingM, 2.0)
        assertEquals(4_000.0, r.doneM, 2.0); assertEquals(1_000.0, r.remainingM, 2.0)
        assertEquals(0.0, app.ivan.core.angleDiff(0.0, f.trackBearingDeg), 0.5); assertEquals(180.0, r.trackBearingDeg, 0.5)
        for (m in listOf(f, r)) {
            assertEquals(270.0, m.bearingToTrackDeg, 0.5)
            assertTrue(distanceMeters(GeoPoint(m.nearestLat, m.nearestLon), beside(1_000.0, 0.0)) < 1.0)
        }
    }

    @Test
    fun `on a spur ridden there and back the heading picks the leg`() {
        val spur = buildTrack(0.0 to 2_000.0, 180.0 to 2_000.0)
        val p = beside(500.0, 0.0)
        for ((heading, along) in listOf(0.0 to 500.0, 50.0 to 500.0, 180.0 to 3_500.0, 130.0 to 3_500.0)) {
            assertEquals(along, TrackMatcher(spur).at(p, heading).alongM, 5.0, "heading $heading")
        }
        // Reversed the legs swap
        assertEquals(3_500.0, TrackMatcher(spur, reversed = true).at(p, 0.0).alongM, 5.0)
        assertEquals(500.0, TrackMatcher(spur, reversed = true).at(p, 180.0).alongM, 5.0)
    }

    @Test
    fun `progress goes on at the expected place where the track passes twice`() {
        // Turning point at 2000 m: standing 100 m before it, the leg already ridden stays the matched one
        val spur = buildTrack(0.0 to 2_000.0, 180.0 to 2_000.0)
        for (reversed in listOf(false, true)) {
            val m = TrackMatcher(spur, reversed)
            val dir = if (reversed) 180.0 else 0.0
            fun along(d: Double) = if (reversed) 4_000.0 - d else d
            m.at(beside(1_500.0, 0.0), heading = 0.0)
            for (d in 1_520..1_900 step 20) {
                assertEquals(along(d.toDouble()), m.at(beside(d.toDouble(), 0.0), speed = 20.0).alongM, 5.0, "reversed $reversed ($dir)")
            }
        }
    }

    @Test
    fun `points recorded several times at a corner keep the bearing of the real segment`() {
        val pts = buildTrack(0.0 to 100.0, 90.0 to 100.0, step = 100.0).points
        val track = Track("t", listOf(pts[0], pts[0], pts[0], pts[1], pts[1], pts[1], pts[2], pts[2], pts[2]))
        val m = TrackMatcher(track)
        fun bearingAt(p: GeoPoint) = assertNotNull(m.nearest(p.lat, p.lon, 50.0)).bearingDeg
        assertEquals(0.0, app.ivan.core.angleDiff(0.0, bearingAt(destination(start, 180.0, 10.0))), 0.5)
        assertEquals(90.0, bearingAt(destination(pts[2].toGeoPoint(), 90.0, 10.0)), 0.5)
    }

    @Test
    fun `between deciding fixes the position goes on but the state does not change`() {
        val m = TrackMatcher(north)
        m.at(beside(1_000.0, 0.0))
        repeat(10) { assertFalse(m.at(beside(1_000.0, 2_000.0), decide = false).offTrack) }
        val searches = m.globalSearches
        assertEquals(2_000.0, m.at(beside(1_000.0, 2_000.0), decide = false).distanceToTrackM, 5.0)
        assertEquals(searches, m.globalSearches)
        assertTrue(m.at(beside(1_000.0, 2_000.0)).offTrack)
        assertEquals(searches + 1, m.globalSearches)
    }
}
