package app.ivan.location

import app.ivan.core.nav.FuelStation
import app.ivan.core.nav.GpsFix
import app.ivan.testing.straightTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LocationTest {
    private val ms = 1_000_000L

    @Test
    fun `the arrival rate is the median gap, pauses left out`() {
        val r = ArrivalRate()
        assertEquals(1000, r.intervalMs)
        var t = 1L
        r.arrived(t)
        for (gap in listOf(100L, 100, 120, 5_000, 90, 100)) { t += gap * ms; r.arrived(t) }
        assertEquals(100, r.intervalMs, "the 5 s pause is no rate")
        repeat(20) { t += 1000 * ms; r.arrived(t) }
        assertEquals(1000, r.intervalMs, "only the last gaps count")
        r.reset()
        assertEquals(1000, r.intervalMs)
        r.arrived(t + 50 * ms)
        assertEquals(1000, r.intervalMs, "after a reset the first arrival has no gap")
    }

    @Test
    fun `navigation follows a track, keeps its map data and publishes every fix`() {
        val track = straightTrack(n = 21)
        Navigation.setTrack(track, false, emptyList())
        assertSame(track, Navigation.followed.first)
        val station = FuelStation(track.points[15].lat, 14.001, "Petrol")
        Navigation.setTrackData(track, listOf(station), null, null)

        fun fix(i: Int) = GpsFix(track.points[i].lat, 14.0, 10.0, 0.0, 5.0, 1000L * i, receivedAtMs = 1000L * i)
        Navigation.onFix(fix(2))
        val s = assertNotNull(LocationHub.state.value)
        assertEquals("Petrol", s.nextFuel?.item?.name)

        // Another track and back: the map data of the first one is applied again without being recomputed
        Navigation.setTrack(null, false, emptyList())
        Navigation.onFix(fix(3))
        assertNull(LocationHub.state.value!!.match)
        Navigation.setTrack(track, true, emptyList())
        assertEquals(track to true, Navigation.followed)
        Navigation.reset()
        Navigation.onFix(fix(10))
        assertTrue(LocationHub.state.value!!.reversed)
        assertNotNull(LocationHub.state.value!!.match)
        Navigation.setTrack(null, false, emptyList())
    }

    @Test
    fun `a replay counter survives overlapping replays`() {
        LocationHub.setReplayingRide(true)
        LocationHub.setReplayingRide(true)
        LocationHub.setReplayingRide(false)
        assertTrue(LocationHub.replayingRide.value, "the second replay is still running")
        LocationHub.setReplayingRide(false)
        assertEquals(false, LocationHub.replayingRide.value)
    }
}
