package app.ivan.screen

import android.app.Application
import app.ivan.core.nav.GpsSearchView
import app.ivan.core.nav.SatelliteReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The GPS card's state over a search, a fix, a loss and a GPS restart – driven like the screen drives it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GpsRefreshTest {
    private var hasFix = false
    private var publishedAt = 0L
    private var startedAt = 1_000L
    private var sats: Pair<Long, SatelliteReport>? = null
    private val gps = GpsStatus(RuntimeEnvironment.getApplication())
    private val refresh = GpsRefresh(gps, { hasFix }, { publishedAt }, { startedAt }, { sats })

    @Test
    fun `searching shows satellites once a second, a fix ends the search, then lost, then a new search`() {
        assertFalse("no permission in a fresh Robolectric app", gps.hasPermission)
        // Searching: satellites heard
        for (t in 2_000L..8_000L step 1_000L) { sats = t to SatelliteReport(found = 5, ready = 0, bestCn0 = 30.0); refresh.update(t, tick = true) }
        assertFalse(gps.gpsOk); assertFalse(gps.lost)
        assertEquals(5, gps.search.found)
        // A new position between ticks: at once receiving, "position found"
        hasFix = true; publishedAt = 8_500L
        refresh.update(8_500L)
        assertTrue(gps.gpsOk); assertTrue(gps.justFound)
        refresh.update(12_000L, tick = true)
        assertFalse("found shows 3 s", gps.justFound)
        assertEquals("the search display is not updated while receiving", 5, gps.search.found)
        // No fix for 10 s: lost (not searching), the search starts again from "searching …"
        refresh.update(18_500L, tick = true)
        assertFalse(gps.gpsOk); assertTrue(gps.lost)
        sats = null
        refresh.update(19_500L, tick = true)
        assertEquals(GpsSearchView.SEARCHING, gps.search)
        // GPS restarted: the old position is no longer "lost" – a new search
        startedAt = 20_000L
        refresh.update(20_500L, tick = true)
        assertFalse(gps.lost)
    }

    @Test
    fun `stale satellite reports count as none`() {
        sats = 1_000L to SatelliteReport(found = 7, ready = 3, bestCn0 = 35.0)
        refresh.update(10_000L, tick = true)
        assertEquals(GpsSearchView.SEARCHING, gps.search)
    }

    @Test
    fun `by default it reads the GPS service's state - satellites heard while searching`() {
        val status = GpsStatus(RuntimeEnvironment.getApplication())
        val real = GpsRefresh(status)
        // A fix published by an earlier test in this JVM must be old: no GPS reception, still searching
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(11_000)) // GPS_TIMEOUT_MS + 1 s
        app.ivan.location.LocationHub.gpsStarted()
        app.ivan.location.LocationHub.publishSatellites(SatelliteReport(found = 7, ready = 2, bestCn0 = 31.0))
        try {
            val now = android.os.SystemClock.elapsedRealtime()
            real.update(now + 1_000, tick = true)
            real.update(now + 2_000, tick = true)
            assertEquals(7, status.search.found)
        } finally {
            app.ivan.location.LocationHub.publishSatellites(null)
        }
    }
}
