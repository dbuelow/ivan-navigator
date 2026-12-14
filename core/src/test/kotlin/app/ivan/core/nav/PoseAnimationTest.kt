package app.ivan.core.nav

import app.ivan.core.GeoPoint
import app.ivan.core.destination
import app.ivan.core.distanceMeters
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** The map's movement between fixes (review 9 A1/A2): even at 1 Hz, at 10 Hz and in fast replays. */
class PoseAnimationTest {

    private val start = GeoPoint(46.0, 14.5)
    private val speed = 14.0 // m/s

    private fun at(seconds: Double): DisplayPose = destination(start, 30.0, speed * seconds).let { DisplayPose(it.lat, it.lon, 30.0) }

    /**
     * Frames at 60 Hz, map updated every 2nd frame (~30 fps). Fixes every [fixMs] of ride time, arriving every
     * [arrivalMs] of real time (a replay is faster), each with the pose predicted for the next fix.
     * Returns the distance moved per update.
     */
    private fun ride(fixMs: Long, arrivalMs: Long, seconds: Double): List<Double> {
        val anim = PoseAnimation()
        val frameNs = 16_666_667L
        val moves = ArrayList<Double>()
        var nextFix = 0L
        var fix = 0
        var last: DisplayPose? = null
        var frame = 0L
        while (frame * frameNs < seconds * 1e9) {
            val t = frame * frameNs
            while (nextFix * 1_000_000L <= t) {
                val rideS = fix * fixMs / 1000.0
                anim.newLeg(at(rideS), at(rideS + fixMs / 1000.0), nextFix * 1_000_000L, arrivalMs)
                fix++; nextFix += arrivalMs
            }
            if (frame % 2 == 0L) {
                val p = anim.at(t)
                last?.let { moves += distanceMeters(GeoPoint(it.lat, it.lon), GeoPoint(p.lat, p.lon)) }
                last = p
            }
            frame++
        }
        return moves.drop(10)
    }

    private fun assertEven(moves: List<Double>, expected: Double, what: String) {
        val bad = moves.filter { abs(it - expected) > expected * 0.15 }
        assertTrue(bad.isEmpty(), "$what: ${bad.size} of ${moves.size} updates off the even ${"%.2f".format(expected)} m: ${bad.take(5)}")
    }

    @Test
    fun `1 Hz moves evenly`() = assertEven(ride(1000, 1000, 10.0), speed / 30, "1 Hz")

    @Test
    fun `10 Hz moves as evenly as 1 Hz`() = assertEven(ride(100, 100, 10.0), speed / 30, "10 Hz")

    @Test
    fun `a 10 Hz ride replayed at 20x moves on every update`() {
        // A fix every 5 ms of real time – faster than the frames
        val moves = ride(100, 5, 3.0)
        assertTrue(moves.all { it > 0.0 }, "standing still in ${moves.count { it == 0.0 }} updates")
        assertEven(moves, speed * 20 / 30, "20×")
    }

    @Test
    fun `a new fix continues from where the map is`() {
        val anim = PoseAnimation()
        anim.newLeg(at(0.0), at(1.0), 0L, 1000)
        val before = anim.at(400_000_000L)
        // The next fix is late and the rider slowed down: no jump back or forward
        anim.newLeg(at(0.3), at(0.9), 400_000_000L, 1000)
        val after = anim.at(400_000_000L)
        assertTrue(distanceMeters(GeoPoint(before.lat, before.lon), GeoPoint(after.lat, after.lon)) < 0.01)
    }

    @Test
    fun `after forget the next fix starts from its own pose`() {
        val anim = PoseAnimation()
        anim.newLeg(at(0.0), at(1.0), 0L, 1000)
        anim.at(500_000_000L)
        anim.forget()
        val own = DisplayPose(46.1, 14.6, null)
        anim.newLeg(own, own, 600_000_000L, 1000)
        val p = anim.at(600_000_000L)
        assertTrue(p == own, "starts at $p")
    }

    @Test
    fun `a pose differs on a real move, a turn or a heading that appears or goes`() {
        val p = DisplayPose(46.0, 14.0, 90.0)
        assertTrue(!p.differs(p.copy(lat = 46.0 + 1e-8)), "jitter below a centimetre")
        assertTrue(p.differs(p.copy(lat = 46.00001)))
        assertTrue(p.differs(p.copy(headingDeg = 91.0)))
        assertTrue(!p.differs(p.copy(headingDeg = 90.1)))
        assertTrue(p.differs(p.copy(headingDeg = null)), "arrow → dot")
        assertTrue(p.copy(headingDeg = null).differs(p), "dot → arrow")
        assertTrue(!p.copy(headingDeg = null).differs(p.copy(headingDeg = null)))
    }
}
