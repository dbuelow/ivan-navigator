package app.ivan.core.nav

import kotlin.test.Test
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
}
