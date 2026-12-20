package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AltitudeFilterTest {
    private val lat0 = 46.0
    private val lon0 = 14.0

    /** A fix [eastM] east of the start, received at [atMs]. */
    private fun fix(atMs: Long, alt: Double?, eastM: Double = 0.0, vacc: Double? = null): GpsFix {
        val p = destination(GeoPoint(lat0, lon0), 90.0, eastM)
        return GpsFix(p.lat, p.lon, 10.0, 90.0, 3.0, atMs, altitudeM = alt, receivedAtMs = atMs, verticalAccuracyM = vacc)
    }

    /** Feeds fixes every 200 ms from [fromMs] to [toMs] (exclusive) at [alt]; returns the last result. */
    private fun AltitudeFilter.ride(fromMs: Long, toMs: Long, alt: Double, eastM: Double = 0.0): Double? {
        var r: Double? = null
        var t = fromMs
        while (t < toMs) { r = update(fix(t, alt, eastM)); t += 200 }
        return r
    }

    @Test
    fun `no altitude for the first 20 s after the GPS starts`() {
        val f = AltitudeFilter()
        assertNull(f.ride(0, 20_000, 14.0))
        assertEquals(14.0, f.update(fix(20_000, 14.0)))
    }

    @Test
    fun `a gap of 10 s is a new start`() {
        val f = AltitudeFilter()
        assertEquals(14.0, f.ride(0, 30_000, 14.0))
        assertEquals(14.0, f.update(fix(39_700, 14.0))) // 9.9 s: same start
        assertNull(f.update(fix(49_800, 14.0))) // 10.1 s: settling again
        assertEquals(14.0, f.ride(49_800, 100_000, 14.0))
        // The clock went back – still 30 s after the last start, but a new start too
        assertNull(f.update(fix(80_000, 14.0)))
        assertEquals(14.0, f.ride(80_200, 100_200, 14.0))
    }

    @Test
    fun `the 4040 m after a pause at sea level are not taken (ride 2026-12-18)`() {
        val f = AltitudeFilter()
        assertEquals(10.0, f.ride(0, 60_000, 10.0))
        // 20 minutes pause, GPS off; restart at the same place with a far-off altitude for 40 s
        val restart = 60_000L + 20 * 60_000L
        assertNull(f.ride(restart, restart + 40_000, 4042.0))
        // Then it settles: taken at once
        assertEquals(12.0, f.update(fix(restart + 40_000, 12.0)))
    }

    @Test
    fun `climbing along the road is taken`() {
        val f = AltitudeFilter()
        f.ride(0, 20_200, 100.0)
        // 500 m ridden, 200 m higher: within 50 m + half the distance
        assertEquals(300.0, f.update(fix(20_400, 300.0, eastM = 500.0)))
        // Far ridden while the GPS was off (in the background): the height may differ a lot
        val later = 60 * 60_000L
        f.ride(later, later + 20_000, 1500.0, eastM = 20_000.0)
        assertEquals(1500.0, f.update(fix(later + 20_000, 1500.0, eastM = 20_000.0)))
        // Up there the next fixes compare with 1500 m, not with sea level
        assertEquals(1510.0, f.update(fix(later + 20_200, 1510.0, eastM = 20_000.0)))
    }

    @Test
    fun `a steady new height for a minute wins over a wrong earlier one`() {
        val f = AltitudeFilter()
        assertEquals(4040.0, f.ride(0, 20_200, 4040.0)) // wrong from the start: nothing to compare with
        // A real height, steady within a few metres (the spread counts, not the height itself)
        var t = 20_200L
        while (t < 80_200) { assertNull(f.update(fix(t, 300.0 + (t / 1000) % 3))); t += 200 }
        assertEquals(301.0, f.update(fix(80_200, 301.0)))
    }

    @Test
    fun `an unsteady height does not win`() {
        val f = AltitudeFilter()
        f.ride(0, 20_200, 10.0)
        var t = 20_200L
        var last: Double? = 0.0
        // Jumping between 500 and 600 m for two minutes: never steady within 30 m
        while (t < 140_000) { last = f.update(fix(t, if ((t / 1000) % 2 == 0L) 500.0 else 600.0)); assertNull(last); t += 200 }
        assertNull(last)
    }

    @Test
    fun `a poor reported vertical accuracy gives none, a missing altitude too`() {
        val f = AltitudeFilter()
        f.ride(0, 20_000, 10.0)
        assertNull(f.update(fix(20_000, 10.0, vacc = 60.0)))
        assertEquals(10.0, f.update(fix(20_200, 10.0, vacc = 24.0)))
        assertNull(f.update(fix(20_400, null)))
        assertEquals(11.0, f.update(fix(20_600, 11.0)))
    }

    @Test
    fun `the engine shows the plausible altitude and forgets it on reset`() {
        val e = NavigationEngine()
        var s = e.update(fix(0, 10.0))
        assertNull(s.altitudeM); assertEquals(10.0, s.fix.altitudeM) // the fix keeps the raw one (ride log)
        for (t in 200L..20_000L step 200) s = e.update(fix(t, 10.0))
        assertEquals(10.0, s.altitudeM)
        e.reset()
        assertNull(e.update(fix(20_200, 10.0)).altitudeM)
    }
}
