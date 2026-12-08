package app.ivan.location

import app.ivan.core.nav.GpsFix
import app.ivan.module.ReplayStep
import app.ivan.testing.straightTrack
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReplayTest {
    private fun fix(i: Int) = GpsFix(46.0 + i * 0.001, 14.0, 10.0, 0.0, 5.0, 1_000_000L + i * 1000L, receivedAtMs = 500L + i * 1000L)

    @Test
    fun `a ride log replay plays fixes in order, marked simulated, with its track changes`() = runTest {
        val fixes = mutableListOf<GpsFix>()
        val followed = mutableListOf<String?>()
        var finished = false
        var replayingDuring = false
        val steps = listOf(
            ReplayStep.Follow("fp1", null, false),
            ReplayStep.Fix(fix(0), 0), ReplayStep.Fix(fix(1), 1000), ReplayStep.Fix(fix(2), 60_000),
            ReplayStep.Follow(null, null, false),
        )
        RideReplay(steps, 5.0) { followed += it.fingerprint; replayingDuring = LocationHub.replayingRide.value }
            .start(this, { fixes += it }) { finished = true }.join()
        assertEquals(3, fixes.size)
        assertTrue(fixes.all { it.simulated })
        assertEquals(listOf(1000L, 1000L), fixes.zipWithNext { a, b -> b.timeMillis - a.timeMillis }, "original spacing kept")
        assertEquals(listOf("fp1", null), followed)
        assertTrue(replayingDuring); assertFalse(LocationHub.replayingRide.value)
        assertTrue(finished)
        // 1 s / 5 = 200 ms, the 60 s pause shortened to 3 s (the Android clock stands still in unit tests: ≤ 400 ms more)
        assertTrue(testScheduler.currentTime in 3200L..3400L, "took ${testScheduler.currentTime} ms")
    }

    @Test
    fun `a simulated ride follows the track once per second to its end`() = runTest {
        val track = straightTrack(n = 6, stepM = 100.0) // 500 m
        val fixes = mutableListOf<GpsFix>()
        var finished = false
        TrackReplay(track, baseSpeedKmh = 36.0).start(this, { fixes += it }) { finished = true }.join()
        assertTrue(finished)
        assertTrue(fixes.size in 40..60, "${fixes.size} fixes at about 10 m/s")
        assertTrue(fixes.all { it.simulated && it.bearingDeg!! < 1.0 })
        assertTrue(fixes.last().lat <= track.points.last().lat + 1e-9)
    }
}
