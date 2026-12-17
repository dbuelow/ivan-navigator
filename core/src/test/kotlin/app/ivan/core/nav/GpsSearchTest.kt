package app.ivan.core.nav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The GPS search display: calm while the receiver's reports jump around. */
class GpsSearchTest {

    private fun r(found: Int, cn0: Double, ready: Int = 0) = SatelliteReport(found, ready, cn0)

    /** Feeds one report a second from [startS]; returns what was shown after each. */
    private fun GpsSearch.feed(startS: Int, reports: List<SatelliteReport>) =
        reports.mapIndexed { i, rep -> update((startS + i) * 1000L, rep) }

    @Test
    fun `report from satellites - only those with a signal count, mean of the 4 strongest`() {
        val rep = SatelliteReport.of(
            listOf(0.0, 41.0, 38.0, 20.0, 35.0, 30.0, 0.0),
            listOf(true, true, false, true, true, false, true),
        )
        assertEquals(5, rep.found)
        assertEquals(3, rep.ready) // the one without signal does not count
        assertEquals((41.0 + 38.0 + 35.0 + 30.0) / 4, rep.bestCn0, 1e-9)
        assertEquals(SatelliteReport(0, 0, 0.0), SatelliteReport.of(emptyList(), emptyList()))
    }

    @Test
    fun `nothing heard - plain searching`() {
        val s = GpsSearch()
        assertEquals(GpsSearchView.SEARCHING, s.update(0, SatelliteReport.NONE))
        assertEquals(GpsSearchView.SEARCHING, s.update(1000, SatelliteReport.NONE))
    }

    @Test
    fun `first satellites show at once, no orbit data reported - count and bars`() {
        val v = GpsSearch().update(0, r(7, 36.0))
        assertEquals(7, v.found)
        assertNull(v.ready)
        assertEquals(3, v.bars)
        assertFalse(v.weak)
    }

    @Test
    fun `jumping count shows the highest of the last seconds and changes at most every 2,5 s`() {
        val s = GpsSearch()
        val shown = s.feed(0, listOf(r(10, 36.0), r(11, 36.0), r(9, 36.0), r(12, 36.0), r(10, 36.0), r(11, 36.0)))
        // t=0: 10; t=1,2: still 10 (too soon); t=3: 12 (highest in the window); t=4,5: still 12
        assertEquals(listOf(10, 10, 10, 12, 12, 12), shown.map { it.found })
    }

    @Test
    fun `signal at a threshold does not flip the bars`() {
        val s = GpsSearch(windowMs = 0, minChangeMs = 0)
        // Around 35 dB-Hz (2 ↔ 3 bars): within ±1 dB nothing changes
        val bars = listOf(34.5, 35.4, 34.2, 35.8, 34.6).mapIndexed { i, c -> s.update(i * 1000L, r(8, c)).bars }
        assertEquals(listOf(2, 2, 2, 2, 2), bars)
        assertEquals(3, s.update(5000, r(8, 36.2)).bars)
        assertEquals(3, s.update(6000, r(8, 34.3)).bars)
        assertEquals(2, s.update(7000, r(8, 33.8)).bars)
    }

    @Test
    fun `weak hint below 28, stays at least 10 s, goes only above 32`() {
        val s = GpsSearch(windowMs = 0, minChangeMs = 0)
        assertFalse(s.update(0, r(5, 29.0)).weak)
        assertTrue(s.update(1000, r(5, 27.5)).weak)
        assertTrue(s.update(2000, r(5, 33.0)).weak) // better again, but not yet 10 s
        assertTrue(s.update(12_000, r(5, 31.0)).weak) // 10 s over, still below 32
        assertFalse(s.update(13_000, r(5, 33.0)).weak)
    }

    @Test
    fun `orbit data - x of 4 ready only grows, capped at 4, and the device is remembered`() {
        val s = GpsSearch(windowMs = 0, minChangeMs = 0)
        // Some of 9 ready: the flags mean something – believed from the third such report
        assertNull(s.update(0, r(9, 36.0, ready = 1)).ready)
        assertNull(s.update(1000, r(9, 36.0, ready = 1)).ready)
        assertEquals(1, s.update(2000, r(9, 36.0, ready = 1)).ready)
        assertEquals(3, s.update(3000, r(9, 36.0, ready = 3)).ready)
        assertEquals(3, s.update(4000, r(9, 36.0, ready = 2)).ready) // drop ignored
        assertEquals(4, s.update(5000, r(11, 36.0, ready = 6)).ready)
        // A report without orbit data from a device that sent it before: still the ready display
        assertEquals(4, s.update(6000, r(11, 36.0, ready = 0)).ready)
        s.reset()
        assertEquals(0, s.update(7000, r(6, 36.0, ready = 0)).ready)
    }

    @Test
    fun `one odd report of a driver that marks every satellite as ready switches nothing`() {
        val s = GpsSearch(windowMs = 0, minChangeMs = 0)
        s.update(0, r(11, 33.0, ready = 11))
        assertNull(s.update(1000, r(11, 33.0, ready = 10)).ready) // once: one satellite without the flag
        repeat(5) { i -> assertNull(s.update(2000L + i * 1000, r(11, 33.0, ready = 11)).ready) }
    }

    @Test
    fun `ready counts only from trusted reports, not the all-ready ones before`() {
        val s = GpsSearch(windowMs = 0, minChangeMs = 0)
        s.update(0, r(10, 36.0, ready = 10)) // before: meaningless
        repeat(2) { i -> s.update(1000L + i * 1000, r(10, 36.0, ready = 1)) }
        assertEquals(1, s.update(3000, r(10, 36.0, ready = 1)).ready)
    }

    @Test
    fun `driver that marks every satellite as ready - count and signal instead`() {
        val s = GpsSearch(windowMs = 0, minChangeMs = 0)
        repeat(5) { i -> assertNull(s.update(i * 1000L, r(7 + i, 33.0, ready = 7 + i)).ready) }
        assertEquals(11, s.update(5000, r(11, 33.0, ready = 11)).found)
    }

    @Test
    fun `satellites briefly gone - keeps the display, plain searching only after 10 s`() {
        val s = GpsSearch(windowMs = 0, minChangeMs = 0)
        s.update(0, r(8, 36.0))
        assertEquals(8, s.update(1000, SatelliteReport.NONE).found)
        assertEquals(8, s.update(10_000, SatelliteReport.NONE).found)
        assertEquals(GpsSearchView.SEARCHING, s.update(10_001, SatelliteReport.NONE))
    }

    @Test
    fun `reset after a position - next search starts plain and shows its first satellites at once`() {
        val s = GpsSearch()
        s.feed(0, listOf(r(10, 38.0), r(11, 38.0)))
        s.reset()
        assertEquals(GpsSearchView.SEARCHING, s.update(5000, SatelliteReport.NONE))
        assertEquals(4, s.update(6000, r(4, 31.0)).found)
    }

    @Test
    fun `bar levels`() {
        assertEquals(listOf(1, 2, 3, 4), listOf(20.0, 30.0, 35.0, 40.0).map(GpsSearch::barsFor))
        assertEquals(1, GpsSearch.barsFor(29.99))
    }
}
