package app.ivan.screen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** GPS state over time: searching, found (for 3 s), lost – and what a reopened screen or a GPS restart means. */
class GpsTrackerTest {

    @Test
    fun `search ends - position found for 3 s, then nothing`() {
        val t = GpsTracker(initiallyOk = false)
        assertEquals(GpsState(ok = false, lost = false, justFound = false), t.update(false, 0, 1_000, 2_000))
        assertEquals(GpsState(ok = true, lost = false, justFound = true), t.update(true, 5_000, 1_000, 5_000))
        assertTrue(t.update(true, 7_900, 1_000, 7_999).justFound)
        assertFalse(t.update(true, 8_000, 1_000, 8_000).justFound)
    }

    @Test
    fun `screen built while GPS already receives - no position found, ever (was stuck for good)`() {
        val t = GpsTracker(initiallyOk = true)
        for (now in listOf(10_000L, 11_000L, 60_000L, 3_600_000L)) {
            assertEquals(GpsState(ok = true, lost = false, justFound = false), t.update(true, now - 200, 1_000, now))
        }
    }

    @Test
    fun `after 10 s without a fix - lost, and found again after it`() {
        val t = GpsTracker(initiallyOk = false)
        t.update(true, 5_000, 1_000, 5_000)
        assertEquals(GpsState(ok = false, lost = true, justFound = false), t.update(true, 5_000, 1_000, 15_000))
        assertTrue(t.update(true, 20_000, 1_000, 20_000).justFound)
    }

    @Test
    fun `GPS restarted - the old position is a new search, and the session is new once`() {
        val t = GpsTracker(initiallyOk = false)
        t.update(true, 5_000, 1_000, 5_000)
        assertFalse(t.newSession)
        val st = t.update(true, 5_000, 30_000, 31_000)
        assertFalse(st.lost, "searching, not lost")
        assertTrue(t.newSession)
        t.update(true, 5_000, 30_000, 32_000)
        assertFalse(t.newSession)
    }
}
