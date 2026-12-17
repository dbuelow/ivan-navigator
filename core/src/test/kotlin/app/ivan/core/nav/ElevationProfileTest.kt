package app.ivan.core.nav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ElevationProfileTest {
    @Test
    fun `non-finite and implausible elevations count as unknown`() {
        val track = buildTrack(0.0 to 2_000.0)
        val e = DoubleArray(track.points.size) { 500.0 + it }
        e[5] = Double.POSITIVE_INFINITY; e[9] = Double.NaN; e[12] = 1e308; e[20] = -1e5; e[30] = Double.NEGATIVE_INFINITY
        val p = ElevationProfile.of(track, e)!!
        for (v in listOf(p.totalUpM, p.totalDownM, p.minM, p.maxM)) assertTrue(v.isFinite(), "$v")
        assertTrue(p.minM >= 500.0 && p.maxM <= 500.0 + track.points.size, "${p.minM}..${p.maxM}")
    }

    private val km = buildTrack(0.0 to 9_000.0, step = 1_000.0) // 10 points, 1 km apart
    private fun profile(vararg ele: Double) = ElevationProfile.of(km, ele)!!
    private val nan = Double.NaN

    @Test
    fun `resampled every 50 m, linear between points, missing values bridged by the nearest known ones`() {
        // Linear 0..900 m with two gaps in the middle: the gap is bridged linearly, the moving average keeps a line a line
        val p = profile(0.0, nan, nan, 300.0, 400.0, 500.0, 600.0, 700.0, 800.0, 900.0)
        assertEquals(181, p.elevations.size)
        for (i in listOf(10, 20, 30, 45, 100, 179)) assertEquals(i * 5.0, p.elevations[i], 0.05, "sample $i")
        assertEquals(375.0, p.elevationAt(3_750.0), 0.05)
        assertEquals(p.elevations[0], p.elevationAt(-500.0), "before the start: the first value")
        assertEquals(2.5, p.elevations[0], 0.05, "the edge sample averages over the samples it has (0 and 5 m)")
        assertEquals(p.elevations.last(), p.elevationAt(50_000.0), "after the end: the last value")
    }

    @Test
    fun `unknown at the start or end gives the nearest known value, not extrapolated`() {
        val start = profile(nan, 100.0, 200.0, 300.0, 400.0, 500.0, 600.0, 700.0, 800.0, 900.0)
        assertEquals(100.0, start.elevations[10], 0.05, "500 m: before the first known point")
        assertEquals(250.0, start.elevations[50], 0.05)
        val end = profile(0.0, 100.0, 200.0, 300.0, 400.0, 500.0, 600.0, 700.0, 800.0, nan)
        assertEquals(800.0, end.elevations[170], 0.05, "8.5 km: after the last known point")
        assertEquals(350.0, end.elevations[70], 0.05)
    }

    @Test
    fun `fewer than 80 percent known values give no profile`() {
        assertNull(ElevationProfile.of(km, doubleArrayOf(0.0, nan, nan, nan, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0)))
        assertTrue(ElevationProfile.of(km, doubleArrayOf(0.0, nan, nan, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0)) != null)
        assertNull(ElevationProfile.fromGpx(km), "a GPX without elevations")
    }

    @Test
    fun `climb and descent ahead in both directions, min and max`() {
        // Up 0 → 600 m over 6 km, then down to 300 m
        val p = profile(0.0, 100.0, 200.0, 300.0, 400.0, 500.0, 600.0, 500.0, 400.0, 300.0)
        assertEquals(2.5, p.minM, 0.05); assertTrue(p.maxM in 590.0..600.0, "${p.maxM}")
        // Counted with a 4 m hysteresis: up to 4 m at each end of a climb/descent can stay uncounted
        fun near(expected: Double, actual: Double, what: String) = assertTrue(actual in expected - 8.0..expected + 0.01, "$what: $actual, expected ~$expected")
        near(p.maxM - p.minM, p.totalUpM, "total up")
        near(p.maxM - p.elevations.last(), p.totalDownM, "total down")
        val fwd = p.climbAhead(2_000.0, reversed = false)
        near(p.maxM - p.elevationAt(2_000.0), fwd.upM, "up ahead"); assertEquals(p.totalDownM, fwd.downM, 0.01)
        // Riding back from 8 km: the former descent is a climb, the former climb a descent
        val back = p.climbAhead(8_000.0, reversed = true)
        near(p.maxM - p.elevationAt(8_000.0), back.upM, "up ahead, reversed"); near(p.maxM - p.minM, back.downM, "down ahead, reversed")
        assertEquals(ClimbAhead(0.0, 0.0), p.climbAhead(9_000.0, reversed = false))
    }

    @Test
    fun `small ups and downs below the hysteresis are not counted`() {
        val p = profile(100.0, 102.0, 100.0, 102.0, 100.0, 102.0, 100.0, 102.0, 100.0, 102.0)
        assertEquals(0.0, p.totalUpM); assertEquals(0.0, p.totalDownM)
    }

    @Test
    fun `samples ahead in travel direction`() {
        val p = profile(0.0, 100.0, 200.0, 300.0, 400.0, 500.0, 600.0, 700.0, 800.0, 900.0)
        val fwd = p.ahead(1_000.0, reversed = false, rangeM = 500.0)
        assertEquals(listOf(0.0, 50.0, 100.0, 150.0, 200.0, 250.0, 300.0, 350.0, 400.0, 450.0, 500.0), fwd.map { it.first })
        assertEquals(100.0, fwd.first().second, 0.05); assertEquals(150.0, fwd.last().second, 0.05)
        val back = p.ahead(1_000.0, reversed = true, rangeM = 5_000.0)
        assertEquals(21, back.size, "stops at the start")
        assertEquals(p.elevations[0], back.last().second, 0.05)
        assertEquals(1, p.ahead(9_000.0, reversed = false, rangeM = 1_000.0).size, "at the end only the position itself")
    }
}
