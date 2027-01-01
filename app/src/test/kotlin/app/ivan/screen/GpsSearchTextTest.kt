package app.ivan.screen

import app.ivan.core.nav.SatelliteReport
import kotlin.test.Test
import kotlin.test.assertEquals

/** The GPS search line of the split guide (and its data): "searching" stays the message until there is a position. */
class GpsSearchTextTest {

    @Test
    fun `lost only for a position of this GPS session - after a restart it is a new search`() {
        assertEquals(true, gpsLost(hasFix = true, publishedAtMs = 5_000, gpsStartedAtMs = 1_000))
        assertEquals(false, gpsLost(hasFix = true, publishedAtMs = 5_000, gpsStartedAtMs = 9_000), "position from before the restart")
        assertEquals(false, gpsLost(hasFix = false, publishedAtMs = 0, gpsStartedAtMs = 0))
    }

    @Test
    fun `satellite report older than 5 s counts as none`() {
        val rep = SatelliteReport(8, 0, 36.0)
        assertEquals(rep, satelliteReport(1_000L to rep, nowMs = 5_999))
        assertEquals(SatelliteReport.NONE, satelliteReport(1_000L to rep, nowMs = 6_000))
        assertEquals(SatelliteReport.NONE, satelliteReport(null, nowMs = 6_000))
    }

    @Test
    fun `satellites found, shorter on a narrow panel`() {
        assertEquals("11 satellites found", satellitesFound(11, short = false))
        assertEquals("11 found", satellitesFound(11, short = true))
    }
}
