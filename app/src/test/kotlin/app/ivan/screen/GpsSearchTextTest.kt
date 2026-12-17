package app.ivan.screen

import app.ivan.core.nav.GpsSearchView
import app.ivan.core.nav.SatelliteReport
import kotlin.test.Test
import kotlin.test.assertEquals

/** The GPS search line of the split guide (and its data): "searching" stays the message until there is a position. */
class GpsSearchTextTest {

    @Test
    fun `search line - searching, ready, found, weak`() {
        assertEquals("searching …", gpsSearchLine(lost = false, GpsSearchView.SEARCHING))
        assertEquals("searching · 2 of 4 ready", gpsSearchLine(false, GpsSearchView(11, 2, 3, false)))
        assertEquals("searching · 11 found", gpsSearchLine(false, GpsSearchView(11, null, 3, false)))
        assertEquals("searching · weak signal", gpsSearchLine(false, GpsSearchView(6, null, 1, true)))
        assertEquals("searching · weak signal", gpsSearchLine(false, GpsSearchView(6, 1, 1, true)), "weak wins: the rider can act")
    }

    @Test
    fun `search line - lost shows what is still found, never ready`() {
        assertEquals("lost", gpsSearchLine(lost = true, GpsSearchView.SEARCHING))
        assertEquals("lost · 3 found", gpsSearchLine(true, GpsSearchView(3, 2, 1, false)))
        assertEquals("lost · weak signal", gpsSearchLine(true, GpsSearchView(3, null, 1, true)))
    }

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
    fun `short forms for a narrow guide`() {
        assertEquals("GPS searching", gpsSearchShort(false, GpsSearchView.SEARCHING))
        assertEquals("GPS 2 of 4", gpsSearchShort(false, GpsSearchView(11, 2, 3, false)))
        assertEquals("GPS 11 found", gpsSearchShort(false, GpsSearchView(11, null, 3, false)))
        assertEquals("GPS weak", gpsSearchShort(false, GpsSearchView(6, 1, 1, true)))
        assertEquals("GPS lost", gpsSearchShort(true, GpsSearchView(3, 2, 1, true)))
        assertEquals("11 satellites found", satellitesFound(11, short = false))
        assertEquals("11 found", satellitesFound(11, short = true))
    }
}
