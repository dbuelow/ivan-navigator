package app.ivan.location

import app.ivan.core.nav.GpsFix
import app.ivan.module.ReplayStep
import app.ivan.testing.straightTrack
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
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
    fun `the slider jumps forwards and backwards, following the track of that point`() = runTest {
        val played = mutableListOf<Int>()
        val times = mutableListOf<Long>()
        val followed = mutableListOf<String?>()
        // Track A for fixes 0–4, track B for 5–9, one fix a second
        val steps = listOf<ReplayStep>(ReplayStep.Follow("A", null, false)) +
            (0..4).map { ReplayStep.Fix(fix(it), if (it == 0) 0 else 1000) } +
            ReplayStep.Follow("B", null, false) +
            (5..9).map { ReplayStep.Fix(fix(it), 1000) }
        val replay = RideReplay(steps, 1.0) { followed += it.fingerprint }
        val control = replay.control
        assertEquals(9000L, control.durationMs)
        val job = replay.start(this, { played += Math.round((it.lat - 46.0) / 0.001).toInt(); times += it.timeMillis }) {}
        advanceTimeBy(1500); runCurrent()
        assertEquals(listOf(0, 1), played)
        assertEquals(control, LocationHub.replayControl.value)
        control.seek(7000) // forwards into track B
        runCurrent()
        assertEquals(listOf(0, 1, 7), played)
        assertEquals(7000L, control.positionMs.value)
        control.seek(2500) // back into track A: the first fix from there
        job.join()
        assertEquals(listOf(0, 1, 7, 3, 4, 5, 6, 7, 8, 9), played)
        assertEquals(listOf<String?>("A", "B", "A", "B"), followed)
        assertTrue(times.zipWithNext().all { (a, b) -> b > a }, "fix times keep rising across jumps: $times")
        assertEquals(9000L, control.positionMs.value)
        assertEquals(null, LocationHub.replayControl.value)
    }

    @Test
    fun `the replay timeline shortens pauses and maps back to the ride's clock`() {
        val steps = listOf(ReplayStep.Fix(fix(0), 0), ReplayStep.Fix(fix(1), 1000), ReplayStep.Fix(fix(2), 3_600_000))
        val control = RideReplay(steps, 1.0) {}.control
        assertEquals(1000L + RideReplay.MAX_WAIT_MS, control.durationMs, "a one-hour pause counts 3 s")
        assertEquals(0, control.fixAt(0)); assertEquals(1, control.fixAt(1)); assertEquals(2, control.fixAt(1001)); assertEquals(2, control.fixAt(99_999))
        assertEquals(fix(1).timeMillis, control.clockAt(500))
        control.speed = 20.0
        assertEquals(20.0, control.speed)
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
