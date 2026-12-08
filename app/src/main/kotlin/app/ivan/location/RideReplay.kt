package app.ivan.location

import android.os.SystemClock
import app.ivan.module.ReplayStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Where NavService gets positions from instead of GPS (testing). */
fun interface FixSource {
    fun start(scope: CoroutineScope, onFix: (app.ivan.core.nav.GpsFix) -> Unit, onFinished: () -> Unit): Job
}

/**
 * Plays a recorded ride (ride log): the fixes with their original time gaps divided by [speed] – long
 * pauses shortened to [MAX_WAIT_MS] – and the track changes as they happened. The gaps are kept on a clock (not
 * slept one after the other), so a busy main thread doesn't slow the replay down – a 10 Hz ride at 20× is 200
 * fixes a second ([follow] returns once Ivan
 * follows the track, or gave up). Fixes keep their original spacing in time, so the navigation sees the
 * ride as it was; they are marked simulated (not recorded, "SIM" on the speed card). [control] jumps to another
 * point of the ride and changes the speed while it plays.
 */
class RideReplay(
    private val steps: List<ReplayStep>,
    speed: Double,
    private val follow: suspend (ReplayStep.Follow) -> Unit,
) : FixSource {
    /** Step index of each fix. */
    private val fixSteps = steps.indices.filter { steps[it] is ReplayStep.Fix }.toIntArray()
    /** Fix number of each step (fixes only). */
    private val fixIndex = IntArray(steps.size).also { a -> fixSteps.forEachIndexed { n, i -> a[i] = n } }

    /** Position, seeking and speed – shown on the map while the replay runs. */
    val control = ReplayControl(
        LongArray(fixSteps.size).also { a ->
            var t = 0L
            fixSteps.forEachIndexed { n, i -> t += (steps[i] as ReplayStep.Fix).waitMs.coerceIn(0L, MAX_WAIT_MS); a[n] = t }
        },
        LongArray(fixSteps.size) { (steps[fixSteps[it]] as ReplayStep.Fix).fix.timeMillis },
        speed,
    )

    override fun start(scope: CoroutineScope, onFix: (app.ivan.core.nav.GpsFix) -> Unit, onFinished: () -> Unit): Job = scope.launch {
        LocationHub.setReplayingRide(true, control)
        // The ride starts somewhere else – and afterwards GPS continues from here: no state carried over
        Navigation.reset()
        try {
            // Fix times are moved to now – after a jump again, but never before the last fix played (at 5× or 20×
            // the ride's times run ahead of the clock): they keep rising
            var rxShift = 0L
            var tShift = 0L
            var lastRx = Long.MIN_VALUE
            var lastT = Long.MIN_VALUE
            fun shiftTo(f: app.ivan.core.nav.GpsFix?) {
                rxShift = maxOf(SystemClock.elapsedRealtime(), lastRx + 1) - (f?.receivedAtMs ?: 0L)
                tShift = maxOf(System.currentTimeMillis(), lastT + 1) - (f?.timeMillis ?: 0L)
            }
            shiftTo(fixSteps.firstOrNull()?.let { (steps[it] as ReplayStep.Fix).fix })
            // When the next fix is due (elapsed realtime)
            var due = SystemClock.elapsedRealtime()
            var i = 0
            var jumped = false
            while (i < steps.size) {
                when (val s = steps[i]) {
                    is ReplayStep.Follow -> { follow(s); due = SystemClock.elapsedRealtime() }
                    is ReplayStep.Fix -> {
                        if (!jumped) due += (s.waitMs / control.speed).toLong().coerceIn(0L, MAX_WAIT_MS)
                        jumped = false
                        val now = SystemClock.elapsedRealtime()
                        val seek = if (due > now) {
                            withTimeoutOrNull(due - now) { control.seekRequest.filterNotNull().first() }
                        } else {
                            // Behind: catch up without waiting – far behind (device too slow), go on slower instead
                            coroutineContext.ensureActive()
                            if (now - due > MAX_BEHIND_MS) due = now
                            control.seekRequest.value
                        }
                        if (seek != null) {
                            control.seekRequest.compareAndSet(seek, null)
                            i = jumpTo(seek)
                            shiftTo((steps[i] as ReplayStep.Fix).fix)
                            due = SystemClock.elapsedRealtime()
                            jumped = true
                            continue
                        }
                        val f = s.fix
                        lastT = f.timeMillis + tShift
                        lastRx = f.receivedAtMs + rxShift
                        onFix(f.copy(timeMillis = lastT, receivedAtMs = lastRx, simulated = true))
                        control.played(fixIndex[i])
                    }
                }
                i++
            }
        } finally {
            Navigation.reset()
            LocationHub.setReplayingRide(false, control)
        }
        onFinished()
    }

    /**
     * A jump on the timeline: the track followed at that point is followed (again), the navigation starts afresh
     * there (it would otherwise see a jump in place and time). Returns the step index of the fix to play next.
     */
    private suspend fun jumpTo(ms: Long): Int {
        val target = fixSteps[control.fixAt(ms)]
        (target downTo 0).firstNotNullOfOrNull { steps[it] as? ReplayStep.Follow }?.let { follow(it) }
        Navigation.reset()
        return target
    }

    companion object {
        const val MAX_WAIT_MS = 3_000L
        /** Further behind than this, the replay doesn't catch up (no long bursts of fixes). */
        const val MAX_BEHIND_MS = 500L
    }
}
