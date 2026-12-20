package app.ivan.core.nav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GpsStartTest {
    @Test
    fun `the first fix, a gap of 10 s and a clock going back start the GPS anew, the first 20 s are settling`() {
        val g = GpsStart()
        assertTrue(g.update(5_000)); assertTrue(g.settling); assertEquals(0, g.sinceStartMs)
        assertFalse(g.update(14_900), "9.9 s later: same start")
        assertFalse(g.update(20_000))
        assertFalse(g.update(24_999)); assertTrue(g.settling, "19.999 s")
        assertFalse(g.update(25_000)); assertFalse(g.settling, "20 s"); assertEquals(20_000, g.sinceStartMs)
        assertTrue(g.update(35_000), "a gap of 10 s"); assertTrue(g.settling)
        assertFalse(g.update(44_000))
        assertTrue(g.update(40_000), "the clock went back"); assertEquals(0, g.sinceStartMs)
    }
}
