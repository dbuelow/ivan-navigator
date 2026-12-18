package app.ivan.location

import app.ivan.core.gpx.Track
import app.ivan.core.gpx.TrackPoint
import app.ivan.core.nav.GpsFix
import app.ivan.testing.straightTrack
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** The navigation picks the shown track one rides on, by itself (no "Follow"). */
class NavigationPickTest {
    /** 2 km north. */
    private val a = straightTrack(n = 21, name = "A")
    /** Goes on north where [a] ends. */
    private val b = Track("B", List(21) { TrackPoint(46.0 + (2000.0 + it * 100.0) / 111_195.0, 14.0) })
    private var t = 0L

    @AfterTest fun clean() {
        Navigation.setShown(emptyList())
        Navigation.select(null, null, false, emptyList())
    }

    /** One fix a second, northwards at 10 m/s, [m] metres north of the start of [a]. */
    private fun ride(fromM: Double, toM: Double) {
        var m = fromM
        while (m <= toM) {
            t += 1000
            Navigation.onFix(GpsFix(46.0 + m / 111_195.0, 14.0, 10.0, 0.0, 5.0, t, receivedAtMs = t))
            m += 10.0
        }
    }

    private fun awaitFollowed(track: Track?) {
        val until = System.currentTimeMillis() + 5_000
        while (Navigation.followed.first !== track && System.currentTimeMillis() < until) Thread.sleep(10)
        assertSame(track, Navigation.followed.first)
    }

    @Test
    fun `picks the shown track ridden on, hands over at its end, lets go when it is hidden`() {
        Navigation.select(null, null, false, emptyList())
        Navigation.setShown(listOf(Navigation.Shown("a", a, emptyList()), Navigation.Shown("b", b, emptyList())))
        assertEquals(listOf("b"), Navigation.continuing("a", reversed = false))

        ride(100.0, 200.0)
        assertEquals(Navigation.Selection("a", false, auto = true), Navigation.selection.value)
        awaitFollowed(a)

        // On to b where a ends
        ride(210.0, 2400.0)
        assertEquals(Navigation.Selection("b", false, auto = true), Navigation.selection.value)
        awaitFollowed(b)

        // b hidden: no track any more
        Navigation.setShown(listOf(Navigation.Shown("a", a, emptyList())))
        ride(2410.0, 2420.0)
        assertEquals(Navigation.Selection(null, false, auto = true), Navigation.selection.value)
        awaitFollowed(null)

        // More than 1 km off the track ridden on: let go
        Navigation.setShown(listOf(Navigation.Shown("a", a, emptyList()), Navigation.Shown("b", b, emptyList())))
        Navigation.select("b", b, false, emptyList())
        ride(100.0, 140.0)
        assertEquals(Navigation.Selection(null, false, auto = true), Navigation.selection.value)
        awaitFollowed(null)
    }

    @Test
    fun `a replayed ride is not picked for, a track set from outside is kept, a file read again is followed anew`() {
        Navigation.setShown(listOf(Navigation.Shown("a", a, emptyList())))
        Navigation.select(null, null, false, emptyList())
        LocationHub.setReplayingRide(true)
        try {
            ride(100.0, 300.0)
            assertEquals(Navigation.Selection(null, false, auto = false), Navigation.selection.value)
        } finally {
            LocationHub.setReplayingRide(false)
        }

        Navigation.select("a", a, true, emptyList())
        assertEquals(Navigation.Selection("a", true, auto = false), Navigation.selection.value)
        assertSame(a, Navigation.followed.first)

        val again = straightTrack(n = 21, name = "A")
        Navigation.setShown(listOf(Navigation.Shown("a", again, emptyList())))
        assertSame(again, Navigation.followed.first)
        assertEquals(true, Navigation.followed.second)
    }

    @Test
    fun `overlapping updates of the shown tracks - the newest list wins, a hidden track is never picked`() {
        Navigation.select(null, null, false, emptyList())
        // A big file takes a while to index; it is hidden again while that still runs
        val big = straightTrack(n = 300_000, stepM = 0.02, name = "big")
        val small = Track("small", List(21) { TrackPoint(46.1 + it * 100.0 / 111_195.0, 14.0) })
        val slow = Thread { Navigation.setShown(listOf(Navigation.Shown("big", big, emptyList()), Navigation.Shown("small", small, emptyList()))) }
        slow.start()
        Thread.sleep(30)
        Navigation.setShown(listOf(Navigation.Shown("small", small, emptyList())))
        slow.join()

        ride(100.0, 300.0) // on big
        assertEquals(Navigation.Selection(null, false, auto = false), Navigation.selection.value)
        assertEquals(emptyList(), Navigation.continuing("big", reversed = false))
    }

    @Test
    fun `the selected track is let go at once when it is hidden - no fix needed, not during a replay`() {
        Navigation.setShown(listOf(Navigation.Shown("a", a, emptyList()), Navigation.Shown("b", b, emptyList())))
        Navigation.select("a", a, false, emptyList())

        // A replay may follow a hidden track
        LocationHub.setReplayingRide(true)
        try {
            Navigation.setShown(listOf(Navigation.Shown("b", b, emptyList())))
            assertEquals(Navigation.Selection("a", false, auto = false), Navigation.selection.value)
            assertSame(a, Navigation.followed.first)
        } finally {
            LocationHub.setReplayingRide(false)
        }

        Navigation.setShown(listOf(Navigation.Shown("a", a, emptyList()), Navigation.Shown("b", b, emptyList())))
        Navigation.setShown(listOf(Navigation.Shown("b", b, emptyList())))
        assertEquals(Navigation.Selection(null, false, auto = true), Navigation.selection.value)
        assertSame(null, Navigation.followed.first)
        // Still on a: the selector doesn't come back to it, and has nothing left to let go
        ride(100.0, 300.0)
        assertEquals(Navigation.Selection(null, false, auto = true), Navigation.selection.value)
    }
}
